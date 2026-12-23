package com.example.engine

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.provider.Settings
import androidx.camera.core.ImageProxy
import androidx.core.content.ContextCompat
import com.example.data.AppDatabase
import com.example.data.GlossaryEntity
import com.example.data.HistoryRepository
import com.example.data.PreferencesRepository
import android.net.Uri
import com.example.model.AppSettingsState
import com.example.model.CaptureMode
import com.example.model.DisplayDestination
import com.example.model.GameZoneProfile
import com.example.model.OperationStatus
import com.example.model.TargetLanguageOption
import com.example.model.TvGroupLayoutSpec
import com.example.model.ZoneConfig
import com.example.model.ZoneGroup
import com.example.service.FloatingOverlayService
import com.example.service.OverlayBridge
import com.example.service.OverlayUiPayload
import com.example.service.OverlayXsubItem
import com.example.service.ScreenCaptureBridge
import com.example.service.ScreenCaptureService
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Process-scoped runtime host that keeps ScreenCapture OCR, translation, floating overlay bridges,
 * and storytelling TTS alive even when MainActivity is backgrounded or reclaimed by Android
 * (for example, while the user switches to a browser, Xbox Remote Play, or a fullscreen game).
 */
class XboxSubRuntimeHost private constructor(context: Context) {

    val appContext: Context = context.applicationContext
    private val runtimeExceptionHandler = CoroutineExceptionHandler { _, throwable ->
        CrashLogManager.recordNonFatal(appContext, "runtimeScope", throwable)
    }
    val runtimeScope = CoroutineScope(SupervisorJob() + Dispatchers.Default + runtimeExceptionHandler)

    val prefsRepo = PreferencesRepository(appContext)
    val db = AppDatabase.getInstance(appContext)
    val historyRepo = HistoryRepository(db)

    val translationManager = TranslationEngineManager(appContext)
    val ttsManager = PersianTtsManager(appContext)
    val tvHttpClient = TvHttpClient()
    val networkDiscovery = NetworkDiscoveryManager(appContext, tvHttpClient)
    val adbClient = AdbProtocolClient(appContext)
    val stability = TextStabilityCoordinator()
    val subtitleScriptEngine = SubtitleScriptEngine()
    val xboxAuthManager = MicrosoftXboxAuthManager(appContext, runtimeScope)

    val settings: StateFlow<AppSettingsState> = prefsRepo.settingsFlow
        .stateIn(runtimeScope, SharingStarted.Eagerly, AppSettingsState())

    val gameProfiles: StateFlow<List<GameZoneProfile>> = prefsRepo.gameProfilesFlow
        .stateIn(runtimeScope, SharingStarted.Eagerly, GameZoneProfile.builtInPresets())

    private val zoneStateLock = Any()
    private val _zones = MutableStateFlow(ZoneConfig.defaults())
    val zones: StateFlow<List<ZoneConfig>> = _zones.asStateFlow()
    private var zonePersistJob: Job? = null
    @Volatile
    private var hasMutatedZonesInMemory = false

    private val cachedGlossary: StateFlow<List<GlossaryEntity>> = historyRepo.customGlossary
        .stateIn(runtimeScope, SharingStarted.Eagerly, emptyList())

    private val _captureMode = MutableStateFlow(CaptureMode.CAMERA)
    val captureMode: StateFlow<CaptureMode> = _captureMode.asStateFlow()

    private val _isLiveOcrRunning = MutableStateFlow(false)
    val isLiveOcrRunning: StateFlow<Boolean> = _isLiveOcrRunning.asStateFlow()

    private val _operationStatus = MutableStateFlow(OperationStatus.IDLE)
    val operationStatus: StateFlow<OperationStatus> = _operationStatus.asStateFlow()

    private val _statusBannerMessage = MutableStateFlow("آماده ترجمه زنده")
    val statusBannerMessage: StateFlow<String> = _statusBannerMessage.asStateFlow()

    private val _activeSubtitlesByGroup = MutableStateFlow<Map<ZoneGroup, String>>(emptyMap())
    val activeSubtitlesByGroup: StateFlow<Map<ZoneGroup, String>> = _activeSubtitlesByGroup.asStateFlow()

    private val _ttsDiagnosticMessage = MutableStateFlow("")
    val ttsDiagnosticMessage: StateFlow<String> = _ttsDiagnosticMessage.asStateFlow()

    private data class FailedHashBackoff(
        val hash: String,
        val attempts: Int,
        val nextRetryAfterMs: Long
    )

    private val lastCameraFrameProcessedMs = AtomicLong(0L)
    private val lastTranslatedHashByZone = ConcurrentHashMap<Int, String>()
    private val failedHashBackoffByZone = ConcurrentHashMap<Int, FailedHashBackoff>()
    private val latestSequenceByZone = ConcurrentHashMap<Int, Long>()
    private val latestPublishedSeqByGroup = ConcurrentHashMap<ZoneGroup, Long>()
    private val currentlyDisplayedTextByGroup = ConcurrentHashMap<ZoneGroup, String>()
    private val lastDisplayedTouchMsByGroup = ConcurrentHashMap<ZoneGroup, Long>()
    private val lastZoneVisualFingerprint = ConcurrentHashMap<Int, Pair<Long, Long>>()
    private val zoneWorkJobs = ConcurrentHashMap<Int, Job>()
    private val lastActivityTimestampMs = AtomicLong(System.currentTimeMillis())

    private var liveOcrWakeLock: android.os.PowerManager.WakeLock? = null
    private var idleKeepaliveJob: Job? = null

    @Volatile
    private var cachedWifiNetwork: android.net.Network? = null

    @Volatile
    private var lastWifiLookupMs: Long = 0L

    @Volatile
    private var topInsetFraction: Float = 0f

    @Volatile
    private var bottomInsetFraction: Float = 0f

    @Volatile
    var isTvHttpConnected: Boolean = false

    init {
        CrashLogManager.install(appContext)
        runtimeScope.launch(Dispatchers.IO) {
            subtitleScriptEngine.refreshLibrary(appContext)
            val s = settings.value
            if (s.activeXsubGameId.isNotBlank()) {
                subtitleScriptEngine.loadGameById(
                    context = appContext,
                    gameId = s.activeXsubGameId,
                    enabled = s.isXsubModeEnabled
                )
            } else {
                subtitleScriptEngine.setEnabled(s.isXsubModeEnabled)
            }
            if (!s.isXsubModeEnabled) {
                translationManager.refreshMlKitModelStatus(s.sourceLanguage, s.targetLanguage)
            }
            if (s.ttsEnabled) {
                ttsManager.warmUp(s.voiceGender, s.ttsEngineMode)
            }
        }

        runtimeScope.launch {
            settings.collectLatest { s ->
                ScreenCaptureBridge.minIntervalMs = s.ocrScanIntervalMs.coerceIn(40L, 500L)
                subtitleScriptEngine.setEnabled(s.isXsubModeEnabled)
                OverlayBridge.updatePayload {
                    it.copy(
                        settings = s,
                        activeGameProfileId = s.activeGameProfileId,
                        isXsubModeEnabled = s.isXsubModeEnabled,
                        activeXsubGameId = s.activeXsubGameId
                    )
                }
            }
        }

        runtimeScope.launch {
            subtitleScriptEngine.documents.collectLatest { docs ->
                val items = docs.map { doc ->
                    OverlayXsubItem(
                        gameId = doc.gameId,
                        gameName = doc.gameName,
                        cueCount = doc.cueCount
                    )
                }
                OverlayBridge.updatePayload { it.copy(xsubDocuments = items) }
            }
        }

        runtimeScope.launch {
            gameProfiles.collectLatest { profiles ->
                OverlayBridge.updatePayload { it.copy(gameProfiles = profiles) }
            }
        }

        runtimeScope.launch {
            combine(
                zones,
                _captureMode,
                OverlayBridge.isRunning,
                ScreenCaptureBridge.isCapturing,
                _isLiveOcrRunning
            ) { zList, mode, overlayOn, capturing, liveOcr ->
                OverlayUiPayload(
                    zones = zList,
                    settings = settings.value,
                    activeTexts = _activeSubtitlesByGroup.value,
                    showZoneFramesOnScreen = (mode != CaptureMode.CAMERA || capturing) && overlayOn,
                    isScreenCapturing = capturing,
                    isLiveOcrRunning = liveOcr,
                    gameProfiles = gameProfiles.value,
                    activeGameProfileId = settings.value.activeGameProfileId,
                    isXsubModeEnabled = settings.value.isXsubModeEnabled,
                    activeXsubGameId = settings.value.activeXsubGameId,
                    xsubDocuments = subtitleScriptEngine.documents.value.map { doc ->
                        OverlayXsubItem(doc.gameId, doc.gameName, doc.cueCount)
                    }
                )
            }.collectLatest { nextPayload ->
                OverlayBridge.updatePayload { current ->
                    nextPayload.copy(
                        settings = current.settings,
                        activeTexts = current.activeTexts,
                        isZoneEditMode = current.isZoneEditMode,
                        showZoneFramesOnScreen = nextPayload.showZoneFramesOnScreen || current.isZoneEditMode,
                        gameProfiles = gameProfiles.value,
                        activeGameProfileId = current.settings.activeGameProfileId,
                        isXsubModeEnabled = current.settings.isXsubModeEnabled,
                        activeXsubGameId = current.settings.activeXsubGameId,
                        xsubDocuments = current.xsubDocuments
                    )
                }
            }
        }

        runtimeScope.launch {
            prefsRepo.zonesFlow.collectLatest { persistedZones ->
                synchronized(zoneStateLock) {
                    if (!hasMutatedZonesInMemory) {
                        _zones.value = persistedZones
                    }
                }
            }
        }

        ScreenCaptureBridge.isFramePipelineBusy = { stability.isFrameSlotBusy() }
        ScreenCaptureBridge.onDisplayGeometryChanged = {
            lastZoneVisualFingerprint.clear()
        }
        ScreenCaptureBridge.onFrameCaptured = { bitmap ->
            if (settings.value.ocrEnabled && ScreenCaptureBridge.isCapturing.value && _isLiveOcrRunning.value) {
                processCapturedBitmapFrame(bitmap, recycleAfter = true)
            } else {
                bitmap.recycle()
            }
        }

        OverlayBridge.onToggleZone = { zoneId, enabled ->
            updateZone(zoneId) { it.copy(isActive = enabled) }
        }
        OverlayBridge.onZoneGeometryChanged = { zoneId, xPct, yPct, wPct, hPct ->
            updateZone(zoneId) {
                it.copy(
                    isActive = true,
                    xPercent = xPct,
                    yPercent = yPct,
                    widthPercent = wPct,
                    heightPercent = hPct
                )
            }
        }
        OverlayBridge.onTogglePhoneBox = { enabled ->
            updateSettings { it.copy(showTranslationOnPhone = enabled) }
        }
        OverlayBridge.onToggleTts = { enabled ->
            updateSettings { it.copy(ttsEnabled = enabled) }
        }
        OverlayBridge.onToggleLiveScan = {
            setLiveOcrRunning(!_isLiveOcrRunning.value)
        }
        OverlayBridge.onToggleXsubMode = { enabled ->
            setXsubModeEnabled(enabled)
        }
        OverlayBridge.onSelectXsubGame = { gameId ->
            selectXsubGame(gameId, enableMode = true)
        }
        OverlayBridge.onPhoneBoxMoved = { xPct, yPct ->
            updateSettings { it.copy(phoneBoxXPercent = xPct, phoneBoxYPercent = yPct) }
        }
        OverlayBridge.onSelectGameProfile = { profileId ->
            applyGameProfile(profileId)
        }
        OverlayBridge.onSaveCurrentProfileQuick = {
            val baseName = settings.value.currentGameTitle.trim().ifBlank { "بازی سفارشی" }
            saveCurrentLayoutAsGameProfile(baseName)
        }
        OverlayBridge.onStopAllRequested = {
            OverlayBridge.updatePayload { it.copy(isZoneEditMode = false) }
            stopAllCaptureAndOverlays()
        }
    }

    fun setCaptureMode(mode: CaptureMode) {
        _captureMode.value = mode
        OverlayBridge.updatePayload {
            it.copy(
                showZoneFramesOnScreen = (mode != CaptureMode.CAMERA || ScreenCaptureBridge.isCapturing.value) &&
                    OverlayBridge.isRunning.value
            )
        }
    }

    fun updateSystemInsetFractions(topFraction: Float, bottomFraction: Float) {
        topInsetFraction = topFraction.coerceIn(0f, 0.2f)
        bottomInsetFraction = bottomFraction.coerceIn(0f, 0.2f)
    }

    fun setStatusBanner(status: OperationStatus, message: String) {
        _operationStatus.value = status
        _statusBannerMessage.value = message
    }

    fun setStatusBannerMessage(message: String) {
        _statusBannerMessage.value = message
    }

    fun setTtsDiagnosticMessage(message: String) {
        _ttsDiagnosticMessage.value = message
    }

    fun dismissTtsError() {
        ttsManager.dismissTtsError()
        _ttsDiagnosticMessage.value = ""
    }

    private fun resolveCachedWifiNetwork(): android.net.Network? {
        val now = System.currentTimeMillis()
        if ((now - lastWifiLookupMs) > 5_000L) {
            cachedWifiNetwork = networkDiscovery.inspectActiveWifiSubnet().wifiNetwork
            lastWifiLookupMs = now
        }
        return cachedWifiNetwork
    }

    private fun acquireLiveOcrWakeLock() {
        runCatching {
            val pm = appContext.getSystemService(Context.POWER_SERVICE) as? android.os.PowerManager ?: return
            if (liveOcrWakeLock == null) {
                liveOcrWakeLock = pm.newWakeLock(
                    android.os.PowerManager.PARTIAL_WAKE_LOCK,
                    "XboxSub:LiveOcrWakeLock"
                ).apply {
                    setReferenceCounted(false)
                }
            }
            if (liveOcrWakeLock?.isHeld != true) {
                liveOcrWakeLock?.acquire(4 * 60 * 60 * 1000L)
            }
        }
    }

    private fun releaseLiveOcrWakeLock() {
        runCatching {
            if (liveOcrWakeLock?.isHeld == true) {
                liveOcrWakeLock?.release()
            }
        }
    }

    /**
     * Keeps CPU wake-lock, DNS/TLS translation sockets, and circuit-breakers fresh during quiet
     * no-subtitle gameplay stretches so when new dialogues appear they translate immediately.
     */
    private fun startIdleKeepaliveLoop() {
        if (idleKeepaliveJob?.isActive == true) return
        idleKeepaliveJob = runtimeScope.launch(Dispatchers.IO) {
            var lastWarmupMs = 0L
            while (_isLiveOcrRunning.value) {
                kotlinx.coroutines.delay(10_000L)
                if (!_isLiveOcrRunning.value) break
                val now = System.currentTimeMillis()
                val idleMs = now - lastActivityTimestampMs.get()
                val cfg = settings.value
                val tvIp = cfg.tvIpAddress.trim()
                if (isTvHttpConnected && tvIp.isNotEmpty() && idleMs >= 9_000L) {
                    val wifi = resolveCachedWifiNetwork()
                    tvHttpClient.sendHeartbeat(tvIp, cfg.tvHttpPort, wifi)
                }
                if (idleMs >= 18_000L && (now - lastWarmupMs) >= 18_000L) {
                    lastWarmupMs = now
                    lastZoneVisualFingerprint.clear()
                    if (!cfg.isXsubModeEnabled) {
                        translationManager.resetTransientCooldowns()
                        translationManager.warmUpOnlineConnection()
                    }
                }
            }
        }
    }

    private fun stopIdleKeepaliveLoop() {
        idleKeepaliveJob?.cancel()
        idleKeepaliveJob = null
    }

    fun setLiveOcrRunning(running: Boolean) {
        _isLiveOcrRunning.value = running
        _operationStatus.value = if (running) OperationStatus.PREPARING else OperationStatus.IDLE
        _statusBannerMessage.value = if (running) {
            if (settings.value.isXsubModeEnabled) {
                "حالت آفلاین XSUB فعال است • مترجم خاموش • در حال تطبیق سریع OCR..."
            } else {
                "اسکن زنده OCR در حال پردازش فریم‌ها..."
            }
        } else {
            "اسکن زنده متوقف شد."
        }
        if (running) {
            lastActivityTimestampMs.set(System.currentTimeMillis())
            lastZoneVisualFingerprint.clear()
            acquireLiveOcrWakeLock()
            startIdleKeepaliveLoop()
            if (!settings.value.isXsubModeEnabled) {
                translationManager.resetTransientCooldowns()
                runtimeScope.launch(Dispatchers.IO) {
                    translationManager.warmUpAllFastPaths()
                }
            }
            if (settings.value.ttsEnabled) {
                ttsManager.warmUp(settings.value.voiceGender, settings.value.ttsEngineMode)
            }
        } else {
            stopIdleKeepaliveLoop()
            releaseLiveOcrWakeLock()
            zoneWorkJobs.values.forEach { it.cancel() }
            zoneWorkJobs.clear()
            latestSequenceByZone.clear()
            latestPublishedSeqByGroup.clear()
            currentlyDisplayedTextByGroup.clear()
            lastDisplayedTouchMsByGroup.clear()
            stability.resetAll()
            lastTranslatedHashByZone.clear()
            failedHashBackoffByZone.clear()
            lastZoneVisualFingerprint.clear()
        }
    }

    fun updateSettings(transform: (AppSettingsState) -> AppSettingsState) {
        val prev = settings.value
        val next = transform(prev)
        val languageChanged = prev.sourceLanguage != next.sourceLanguage || prev.targetLanguage != next.targetLanguage
        val engineChanged = prev.translationEngine != next.translationEngine
        val targetLanguageChanged = prev.targetLanguage != next.targetLanguage
        val ttsTurnedOn = !prev.ttsEnabled && next.ttsEnabled
        val ttsTurnedOff = prev.ttsEnabled && !next.ttsEnabled
        val voiceGenderChanged = prev.voiceGender != next.voiceGender
        val ttsEngineModeChanged = prev.ttsEngineMode != next.ttsEngineMode
        val themeChanged = prev.selectedTheme != next.selectedTheme

        runtimeScope.launch {
            prefsRepo.saveSettings(next)
            if (languageChanged || engineChanged) {
                translationManager.clearCache()
                lastTranslatedHashByZone.clear()
                failedHashBackoffByZone.clear()
                stability.resetAll()
            }
            if (languageChanged) {
                translationManager.refreshMlKitModelStatus(next.sourceLanguage, next.targetLanguage)
            }
            if (ttsTurnedOff) {
                ttsManager.stopPlayback()
            } else {
                if (voiceGenderChanged || ttsEngineModeChanged) {
                    ttsManager.stopPlayback()
                } else if (targetLanguageChanged) {
                    ttsManager.resetLastSpokenTracking()
                }
                if (next.ttsEnabled && (ttsTurnedOn || voiceGenderChanged || ttsEngineModeChanged)) {
                    ttsManager.warmUp(next.voiceGender, next.ttsEngineMode)
                }
            }
            // Only push theme preset to TV (never overwrite TV's locally saved text styles!)
            if (themeChanged && isTvHttpConnected && next.tvIpAddress.isNotBlank()) {
                val wifi = networkDiscovery.inspectActiveWifiSubnet().wifiNetwork
                tvHttpClient.pushThemeOnlyToTv(
                    ip = next.tvIpAddress.trim(),
                    port = next.tvHttpPort,
                    themePresetId = next.selectedTheme.id,
                    wifiNetwork = wifi
                )
            }
        }
    }

    fun updateZone(zoneId: Int, transform: (ZoneConfig) -> ZoneConfig) {
        lastZoneVisualFingerprint.remove(zoneId)
        val updated = synchronized(zoneStateLock) {
            hasMutatedZonesInMemory = true
            val next = _zones.value.map { if (it.id == zoneId) transform(it) else it }
            _zones.value = next
            next
        }
        zonePersistJob?.cancel()
        zonePersistJob = runtimeScope.launch(Dispatchers.IO) {
            kotlinx.coroutines.delay(90L)
            prefsRepo.saveZones(updated)
        }
    }

    fun resetZones() {
        lastZoneVisualFingerprint.clear()
        val defaults = ZoneConfig.defaults()
        synchronized(zoneStateLock) {
            hasMutatedZonesInMemory = true
            _zones.value = defaults
        }
        zonePersistJob?.cancel()
        zonePersistJob = runtimeScope.launch(Dispatchers.IO) {
            prefsRepo.saveZones(defaults)
        }
    }

    fun getActiveGameProfile(): GameZoneProfile? {
        val activeId = settings.value.activeGameProfileId
        return gameProfiles.value.firstOrNull { it.id == activeId }
    }

    // ==================== XSUB OFFLINE BILINGUAL LIBRARY ====================

    fun setXsubModeEnabled(enabled: Boolean) {
        val current = settings.value
        val activeGameId = current.activeXsubGameId
        lastTranslatedHashByZone.clear()
        failedHashBackoffByZone.clear()
        stability.resetAll()
        subtitleScriptEngine.setEnabled(enabled)
        updateSettings { it.copy(isXsubModeEnabled = enabled) }
        if (enabled) {
            if (activeGameId.isNotBlank() && !subtitleScriptEngine.state.value.isLoaded) {
                runtimeScope.launch(Dispatchers.IO) {
                    val res = subtitleScriptEngine.loadGameById(appContext, activeGameId, enabled = true)
                    val loaded = res.getOrNull()
                    _statusBannerMessage.value = if (loaded != null) {
                        "حالت آفلاین XSUB فعال شد • «${loaded.header.gameName}» (${loaded.entries.size} خط) • مترجم خاموش"
                    } else {
                        "حالت آفلاین XSUB فعال شد (مترجم خاموش) • یک فایل XSUB یا TSV انتخاب کنید."
                    }
                }
            } else {
                val activeName = subtitleScriptEngine.state.value.activeGameName
                val count = subtitleScriptEngine.state.value.totalCues
                _statusBannerMessage.value = if (activeName.isNotBlank() && count > 0) {
                    "حالت آفلاین XSUB فعال شد • «$activeName» ($count خط) • مترجم خاموش"
                } else {
                    "حالت آفلاین XSUB فعال شد (مترجم خاموش) • یک بازی XSUB وارد یا انتخاب کنید."
                }
            }
        } else {
            _statusBannerMessage.value = "حالت XSUB خاموش شد؛ مترجم آنلاین/زنده دوباره فعال است."
        }
    }

    fun selectXsubGame(gameId: String, enableMode: Boolean = true) {
        runtimeScope.launch(Dispatchers.IO) {
            lastTranslatedHashByZone.clear()
            failedHashBackoffByZone.clear()
            stability.resetAll()
            val res = subtitleScriptEngine.loadGameById(appContext, gameId, enabled = enableMode)
            res.onSuccess { doc ->
                updateSettings {
                    it.copy(
                        activeXsubGameId = doc.header.gameId,
                        isXsubModeEnabled = enableMode,
                        currentGameTitle = doc.header.gameName
                    )
                }
                _operationStatus.value = OperationStatus.SUCCESS
                _statusBannerMessage.value = if (enableMode) {
                    "آفلاین XSUB فعال • «${doc.header.gameName}» (${doc.entries.size} خط) • مترجم خاموش"
                } else {
                    "فایل XSUB «${doc.header.gameName}» (${doc.entries.size} خط) انتخاب شد."
                }
            }.onFailure { err ->
                _statusBannerMessage.value = err.message ?: "خطا در بارگذاری فایل XSUB"
            }
        }
    }

    fun clearActiveXsubDocument() {
        subtitleScriptEngine.clearActiveDocument()
        lastTranslatedHashByZone.clear()
        stability.resetAll()
        updateSettings { it.copy(activeXsubGameId = "", isXsubModeEnabled = false) }
        _statusBannerMessage.value = "فایل XSUB فعال بسته شد و مترجم زنده فعال گردید."
    }

    suspend fun importXsubFromUri(
        uri: Uri,
        preferredGameName: String? = null
    ): Result<XsubDocument> {
        val result = subtitleScriptEngine.importFromUri(appContext, uri, preferredGameName)
        result.onSuccess { doc ->
            lastTranslatedHashByZone.clear()
            stability.resetAll()
            updateSettings {
                it.copy(
                    activeXsubGameId = doc.header.gameId,
                    isXsubModeEnabled = true,
                    currentGameTitle = doc.header.gameName
                )
            }
            _operationStatus.value = OperationStatus.SUCCESS
            _statusBannerMessage.value =
                "فایل «${doc.header.gameName}.xsub» (${doc.entries.size} خط) وارد و حالت آفلاین فعال شد ✓"
        }.onFailure { err ->
            _statusBannerMessage.value = err.message ?: "خطا در وارد کردن فایل XSUB / TSV"
        }
        return result
    }

    suspend fun createEmptyXsubGame(
        gameName: String,
        author: String = ""
    ): Result<XsubDocument> {
        val result = subtitleScriptEngine.createEmptyGame(appContext, gameName, author)
        result.onSuccess { doc ->
            updateSettings {
                it.copy(
                    activeXsubGameId = doc.header.gameId,
                    isXsubModeEnabled = true,
                    currentGameTitle = doc.header.gameName
                )
            }
            _statusBannerMessage.value = "فایل جدید «${doc.header.gameName}.xsub» ساخته و فعال شد."
        }.onFailure { err ->
            _statusBannerMessage.value = err.message ?: "خطا در ساخت فایل XSUB"
        }
        return result
    }

    suspend fun saveXsubDocument(doc: XsubDocument): Result<XsubDocument> {
        val result = subtitleScriptEngine.saveDocument(appContext, doc, reactivateIfSame = true)
        result.onSuccess { saved ->
            lastTranslatedHashByZone.clear()
            stability.resetAll()
            if (settings.value.activeXsubGameId == saved.header.gameId) {
                updateSettings { it.copy(currentGameTitle = saved.header.gameName) }
            }
            _statusBannerMessage.value =
                "فایل «${saved.header.gameName}.xsub» (${saved.entries.size} خط) ذخیره شد ✓"
        }.onFailure { err ->
            _statusBannerMessage.value = err.message ?: "خطا در ذخیره فایل XSUB"
        }
        return result
    }

    fun deleteXsubDocument(gameId: String) {
        runtimeScope.launch(Dispatchers.IO) {
            subtitleScriptEngine.deleteDocument(appContext, gameId)
            if (settings.value.activeXsubGameId == gameId) {
                updateSettings { it.copy(activeXsubGameId = "", isXsubModeEnabled = false) }
            }
            _statusBannerMessage.value = "فایل XSUB حذف شد."
        }
    }

    suspend fun exportXsubToUri(
        gameId: String,
        targetUri: Uri,
        asTsv: Boolean
    ): Result<Int> {
        val res = subtitleScriptEngine.exportToUri(appContext, gameId, targetUri, asTsv)
        res.onSuccess { count ->
            val ext = if (asTsv) "tsv" else "xsub"
            _statusBannerMessage.value = "خروجی .$ext با $count خط دیالوگ ذخیره شد ✓"
        }.onFailure { err ->
            _statusBannerMessage.value = err.message ?: "خطا در ذخیره خروجی فایل"
        }
        return res
    }

    /**
     * Applies a saved Game Profile to BOTH Phone OCR zones and TV overlay box coordinates/sizes.
     */
    fun applyGameProfile(profileId: String) {
        val profile = gameProfiles.value.firstOrNull { it.id == profileId } ?: return
        lastZoneVisualFingerprint.clear()
        lastTranslatedHashByZone.clear()
        stability.resetAll()
        translationManager.clearCache()

        val nextZones = profile.phoneZones
        synchronized(zoneStateLock) {
            hasMutatedZonesInMemory = true
            _zones.value = nextZones
        }
        val resolvedTitle = when {
            profile.id == GameZoneProfile.ID_GTA_V -> "GTA V"
            profile.id == GameZoneProfile.ID_STORY_RDR2 -> "Story / RDR2"
            !profile.isBuiltIn -> profile.name
            else -> settings.value.currentGameTitle
        }
        updateSettings {
            it.copy(
                activeGameProfileId = profile.id,
                currentGameTitle = resolvedTitle
            )
        }
        runtimeScope.launch(Dispatchers.IO) {
            prefsRepo.saveZones(nextZones)
            _statusBannerMessage.value = "پروفایل «${profile.name}» روی کادرهای گوشی و تلویزیون اعمال شد."

            val s = settings.value
            val tvIp = s.tvIpAddress.trim()
            if (tvIp.isNotEmpty() && profile.tvLayouts.isNotEmpty()) {
                val wifi = resolveCachedWifiNetwork()
                tvHttpClient.pushProfileLayoutToTv(
                    ip = tvIp,
                    port = s.tvHttpPort,
                    tvLayouts = profile.tvLayouts,
                    themePresetId = s.selectedTheme.id,
                    wifiNetwork = wifi
                )
            }
        }
    }

    /**
     * Saves current Phone 4 OCR zones + live TV 4 overlay box layouts (x, y, w, h) as a reusable Game Profile.
     */
    fun saveCurrentLayoutAsGameProfile(profileName: String) {
        val cleanName = profileName.trim().ifBlank { "پروفایل ${gameProfiles.value.size + 1}" }
        runtimeScope.launch(Dispatchers.IO) {
            val s = settings.value
            val currentPhoneZones = zones.value
            val liveTvLayouts: List<TvGroupLayoutSpec> = if (s.tvIpAddress.isNotBlank()) {
                val wifi = resolveCachedWifiNetwork()
                tvHttpClient.fetchTvGroupLayouts(s.tvIpAddress.trim(), s.tvHttpPort, wifi)
                    .getOrNull()
                    ?.takeIf { it.isNotEmpty() }
                    ?: TvGroupLayoutSpec.defaults()
            } else {
                currentPhoneZones.map { z ->
                    TvGroupLayoutSpec(
                        group = z.group,
                        enabled = z.isActive,
                        xPercent = z.xPercent.coerceIn(0f, 0.90f),
                        yPercent = z.yPercent.coerceIn(0f, 0.92f),
                        widthPercent = z.widthPercent.coerceIn(0.12f, 0.98f),
                        heightPercent = z.heightPercent.coerceIn(0.06f, 0.65f)
                    )
                }
            }

            val newId = "custom_${System.currentTimeMillis()}"
            val newProfile = GameZoneProfile(
                id = newId,
                name = cleanName,
                subtitleFa = "چیدمان ذخیره‌شده گوشی و تلویزیون",
                phoneZones = currentPhoneZones,
                tvLayouts = liveTvLayouts,
                isBuiltIn = false
            )
            val customOnly = gameProfiles.value.filterNot { it.isBuiltIn } + newProfile
            prefsRepo.saveGameProfiles(customOnly)
            updateSettings { it.copy(activeGameProfileId = newId, currentGameTitle = cleanName) }
            _statusBannerMessage.value = "پروفایل «$cleanName» (کادرهای گوشی + تلویزیون) ذخیره شد."
        }
    }

    /**
     * Updates the currently active Game Profile (built-in or custom) with the user's latest edited OCR zones
     * so changes made inside Xbox Play persist whenever that game profile is re-selected.
     */
    fun saveZonesToActiveGameProfile() {
        runtimeScope.launch(Dispatchers.IO) {
            val activeId = settings.value.activeGameProfileId
            val currentZones = zones.value
            prefsRepo.saveZones(currentZones)
            val all = gameProfiles.value
            val target = all.firstOrNull { it.id == activeId }
            if (target != null) {
                val updated = target.copy(phoneZones = currentZones)
                val persisted = all.filter { !it.isBuiltIn || it.id == activeId }
                    .map { if (it.id == activeId) updated else it }
                prefsRepo.saveGameProfiles(persisted)
                _statusBannerMessage.value = "چیدمان کادرهای OCR در پروفایل «${target.name}» ذخیره شد ✓"
            } else {
                _statusBannerMessage.value = "چیدمان کادرهای OCR ذخیره شد ✓"
            }
        }
    }

    fun deleteGameProfile(profileId: String) {
        runtimeScope.launch(Dispatchers.IO) {
            val remainingCustom = gameProfiles.value.filter { !it.isBuiltIn && it.id != profileId }
            prefsRepo.saveGameProfiles(remainingCustom)
            if (settings.value.activeGameProfileId == profileId) {
                updateSettings { it.copy(activeGameProfileId = GameZoneProfile.ID_STANDARD) }
            }
        }
    }

    /**
     * Direct frame-feed entry point for the Experimental Built-in Fullscreen Xbox Player
     * (bypasses MediaProjection popup while sharing the exact OCR, Profile, Script, and TV pipeline).
     */
    fun processExternalPlayerBitmap(bitmap: Bitmap) {
        if (!settings.value.ocrEnabled || !_isLiveOcrRunning.value) {
            bitmap.recycle()
            return
        }
        processCapturedBitmapFrame(bitmap, recycleAfter = true)
    }

    fun ensureScreenCaptureOcrActive() {
        _isLiveOcrRunning.value = true
        lastActivityTimestampMs.set(System.currentTimeMillis())
        lastZoneVisualFingerprint.clear()
        translationManager.resetTransientCooldowns()
        acquireLiveOcrWakeLock()
        startIdleKeepaliveLoop()
        _operationStatus.value = OperationStatus.PREPARING
        _statusBannerMessage.value = if (settings.value.isXsubModeEnabled) {
            "ضبط زنده صفحه فعال است • حالت آفلاین XSUB (مترجم خاموش)..."
        } else {
            "ضبط زنده صفحه فعال است؛ در حال ترجمه و خوانش زیرنویس در پس‌زمینه..."
        }
        if (!settings.value.isXsubModeEnabled) {
            runtimeScope.launch(Dispatchers.IO) {
                translationManager.warmUpAllFastPaths()
            }
        }
        if (settings.value.ttsEnabled) {
            ttsManager.warmUp(settings.value.voiceGender, settings.value.ttsEngineMode)
        }
    }

    fun openOverlayZoneEditor(): Boolean {
        val started = startFloatingOverlayService()
        if (started) {
            OverlayBridge.updatePayload {
                it.copy(
                    isZoneEditMode = true,
                    showZoneFramesOnScreen = true
                )
            }
        }
        return started
    }

    fun analyzeCameraImageProxy(imageProxy: ImageProxy) {
        if (!_isLiveOcrRunning.value || !settings.value.ocrEnabled) {
            imageProxy.close()
            return
        }
        val now = System.currentTimeMillis()
        val minInterval = settings.value.ocrScanIntervalMs.coerceIn(40L, 500L)
        if ((now - lastCameraFrameProcessedMs.get()) < minInterval) {
            imageProxy.close()
            return
        }
        val slotToken = stability.tryAcquireFrameSlotToken(now)
        if (slotToken <= 0L) {
            imageProxy.close()
            return
        }

        lastCameraFrameProcessedMs.set(now)
        runtimeScope.launch(Dispatchers.Default) {
            var fullBitmap: Bitmap? = null
            var handedOffToProcessor = false
            try {
                try {
                    fullBitmap = OcrTextPipeline.imageProxyToUprightBitmap(imageProxy)
                } finally {
                    imageProxy.close()
                }
                if (fullBitmap != null) {
                    handedOffToProcessor = true
                    processBitmapInternal(fullBitmap, recycleSource = true, slotToken = slotToken)
                }
            } finally {
                if (!handedOffToProcessor) {
                    stability.releaseFrameSlot(slotToken)
                }
            }
        }
    }

    private fun processCapturedBitmapFrame(bitmap: Bitmap, recycleAfter: Boolean) {
        val slotToken = stability.tryAcquireFrameSlotToken()
        if (slotToken <= 0L) {
            if (recycleAfter) bitmap.recycle()
            return
        }
        runtimeScope.launch(Dispatchers.Default) {
            processBitmapInternal(bitmap, recycleSource = recycleAfter, slotToken = slotToken)
        }
    }

    private suspend fun processBitmapInternal(
        sourceBitmap: Bitmap,
        recycleSource: Boolean,
        slotToken: Long
    ) {
        val cfg = settings.value
        val activeZones = zones.value.filter { it.isActive }
        val recognizedResults: List<Triple<ZoneConfig, String?, Boolean>> = try {
            if (activeZones.isEmpty()) {
                _statusBannerMessage.value = "هیچ کادر فعالی برای خواندن متن روشن نیست."
                return
            }

            val isCam = _captureMode.value == CaptureMode.CAMERA && !ScreenCaptureBridge.isCapturing.value
            val frameNowMs = System.currentTimeMillis()
            coroutineScope {
                activeZones.map { zone ->
                    async {
                        val cropped = OcrTextPipeline.cropBitmapForZone(
                            sourceBitmap = sourceBitmap,
                            zone = zone,
                            topInsetFraction = if (isCam) topInsetFraction else 0f,
                            bottomInsetFraction = if (isCam) bottomInsetFraction else 0f
                        ) ?: return@async Triple(zone, null as String?, false)

                        val fingerprint = OcrTextPipeline.computeZoneVisualFingerprint(cropped)
                        val prevFp = lastZoneVisualFingerprint[zone.id]
                        // High-efficiency skip: when pixels match the previous scan, skip redundant
                        // ML Kit work (up to 140ms while a subtitle is locked, or 85ms while idle) so rapid
                        // GTA V dialogue cuts are never missed.
                        val hasActiveSubtitle = stability.getActiveHash(zone.id) != null
                        val maxSkipWindowMs = if (hasActiveSubtitle) 140L else 85L
                        if (fingerprint != 0L &&
                            prevFp != null &&
                            prevFp.first == fingerprint &&
                            (frameNowMs - prevFp.second) < maxSkipWindowMs
                        ) {
                            cropped.recycle()
                            return@async Triple(zone, null as String?, true)
                        }
                        if (fingerprint != 0L) {
                            lastZoneVisualFingerprint[zone.id] = fingerprint to frameNowMs
                        }

                        val text = try {
                            OcrTextPipeline.recognizeBitmapText(
                                bitmap = cropped,
                                sourceLanguage = cfg.sourceLanguage,
                                targetLanguage = cfg.targetLanguage,
                                whiteSubtitleBoost = cfg.whiteSubtitleBoostEnabled
                            )
                        } catch (t: Throwable) {
                            CrashLogManager.recordNonFatal(appContext, "OCR", t)
                            _operationStatus.value = OperationStatus.FAILED
                            _statusBannerMessage.value = "خطای OCR کادر ${zone.group.titleFa}: ${t.message ?: t.javaClass.simpleName}"
                            null
                        } finally {
                            if (!cropped.isRecycled) cropped.recycle()
                        }
                        Triple(zone, text, false)
                    }
                }.awaitAll()
            }
        } finally {
            if (recycleSource && !sourceBitmap.isRecycled) {
                sourceBitmap.recycle()
            }
            stability.releaseFrameSlot(slotToken)
        }

        val glossarySnap = cachedGlossary.value
        val delayMs = cfg.translationDelayMs.coerceIn(0L, 1200L)
        val settleDelayMs = delayMs.coerceAtLeast(TextStabilityCoordinator.DEFAULT_SETTLE_DELAY_MS)
        val needsConsensus = delayMs >= 200L
        val packProbeEnabled = cfg.isXsubModeEnabled && subtitleScriptEngine.state.value.isLoaded

        for ((zone, filteredText, skippedUnchanged) in recognizedResults) {
            if (skippedUnchanged) continue
            val isInstantPackVerified = packProbeEnabled && !filteredText.isNullOrBlank() &&
                subtitleScriptEngine.peekInstantPackMatch(filteredText, zone.group)
            val decision = stability.evaluateZoneObservation(
                zone = zone,
                filteredText = filteredText,
                transientHoldMs = cfg.transientHoldDurationMs,
                globalTtsEnabled = cfg.ttsEnabled,
                requireConsensus = needsConsensus && !isInstantPackVerified,
                debounceMs = settleDelayMs,
                isInstantPackVerified = isInstantPackVerified
            ) ?: continue

            if (decision.shouldClearOverlay) {
                lastTranslatedHashByZone.remove(zone.id)
                failedHashBackoffByZone.remove(zone.id)
                latestSequenceByZone[zone.id] = decision.sequenceNumber
                zoneWorkJobs.remove(zone.id)?.cancel()
                runtimeScope.launch { clearZoneOutput(zone) }
                continue
            }

            if (decision.shouldTranslate &&
                decision.contentHash.isNotEmpty() &&
                lastTranslatedHashByZone[zone.id] != decision.contentHash
            ) {
                val nowMs = System.currentTimeMillis()
                val existingBackoff = failedHashBackoffByZone[zone.id]
                val isSameFailedHash = existingBackoff != null && existingBackoff.hash == decision.contentHash
                if (isSameFailedHash && nowMs < existingBackoff!!.nextRetryAfterMs) {
                    // Hold off hammering the same failing sentence every ~70ms; let next frame retry after backoff.
                    stability.invalidateZone(zone.id)
                    continue
                }
                if (existingBackoff != null && !isSameFailedHash) {
                    failedHashBackoffByZone.remove(zone.id)
                }
                if (!isSameFailedHash) {
                    // Only refresh idle timestamp on brand-new subtitles so idleKeepaliveLoop can recover persistent outages.
                    lastActivityTimestampMs.set(nowMs)
                }
                lastTranslatedHashByZone[zone.id] = decision.contentHash
                latestSequenceByZone[zone.id] = decision.sequenceNumber
                zoneWorkJobs.remove(zone.id)?.cancel()
                val job = runtimeScope.launch {
                    handleApprovedZoneText(
                        zone = zone,
                        cleanEnglish = decision.normalizedText,
                        contentHash = decision.contentHash,
                        sequence = decision.sequenceNumber,
                        shouldSpeak = decision.shouldSpeak,
                        settingsSnapshot = cfg,
                        glossarySnapshot = glossarySnap,
                        enforceLatestSequence = true
                    )
                }
                zoneWorkJobs[zone.id] = job
            }
        }
    }

    suspend fun translateManualTestInput(englishInput: String) {
        val clean = OcrTextPipeline.cleanAndFilterOcrText(englishInput, settings.value.sourceLanguage)
        if (clean == null) {
            _operationStatus.value = OperationStatus.FAILED
            _statusBannerMessage.value = "متن ورودی برای ترجمه معتبر نیست یا فقط عدد/نویسه اضافی است."
            return
        }
        val subtitleZone = zones.value.firstOrNull { it.group == ZoneGroup.SUBTITLE } ?: zones.value.first()
        val seq = stability.nextManualSequence()
        latestSequenceByZone[subtitleZone.id] = seq
        translationManager.resetTransientCooldowns()
        val glossarySnap = historyRepo.getGlossarySnapshot()
        handleApprovedZoneText(
            zone = subtitleZone,
            cleanEnglish = clean,
            contentHash = "",
            sequence = seq,
            shouldSpeak = settings.value.ttsEnabled &&
                (subtitleZone.group == ZoneGroup.SUBTITLE || subtitleZone.group == ZoneGroup.FREE),
            settingsSnapshot = settings.value,
            glossarySnapshot = glossarySnap,
            enforceLatestSequence = false
        )
    }

    private suspend fun handleApprovedZoneText(
        zone: ZoneConfig,
        cleanEnglish: String,
        contentHash: String,
        sequence: Long,
        shouldSpeak: Boolean,
        settingsSnapshot: AppSettingsState,
        glossarySnapshot: List<GlossaryEntity>,
        enforceLatestSequence: Boolean
    ) {
        // STRICT OFFLINE XSUB MODE:
        // When XSUB mode is ON, the live translator is COMPLETELY BYPASSED.
        // Only lines matched in the active game's .xsub file are displayed; unknown text is silently ignored.
        if (settingsSnapshot.isXsubModeEnabled) {
            if (!subtitleScriptEngine.state.value.isLoaded) {
                if (!enforceLatestSequence) {
                    _statusBannerMessage.value = "حالت آفلاین XSUB روشن است اما هنوز هیچ فایل XSUB انتخاب نشده است."
                }
                return
            }
            val scriptMatch = subtitleScriptEngine.matchOcrText(cleanEnglish, zone.group)
            if (scriptMatch != null && scriptMatch.cue.translatedText.isNotBlank()) {
                if (enforceLatestSequence && latestSequenceByZone[zone.id] != sequence) return
                deliverTranslatedSubtitle(
                    zone = zone,
                    cleanSource = cleanEnglish,
                    translatedText = scriptMatch.cue.formattedDisplayText(),
                    sequence = sequence,
                    shouldSpeak = shouldSpeak,
                    settingsSnapshot = settingsSnapshot,
                    enforceLatestSequence = enforceLatestSequence,
                    statusOverride = "XSUB آفلاین • قانون ${scriptMatch.matchedRule.number} (${scriptMatch.matchLatencyUs}µs)"
                )
            } else if (!enforceLatestSequence) {
                _statusBannerMessage.value = "این متن در فایل XSUB فعال پیدا نشد (مترجم خاموش است)."
            }
            return
        }

        val result = translationManager.translate(
            sourceText = cleanEnglish,
            settings = settingsSnapshot,
            customGlossary = glossarySnapshot,
            zoneGroup = zone.group
        )

        // CRITICAL ANTI-BURST GUARD:
        // If a newer subtitle superseded this sequence while network translation was in flight,
        // strictly discard this stale result so old translations NEVER burst 5-6 times in a row!
        if (enforceLatestSequence && latestSequenceByZone[zone.id] != sequence) {
            return
        }

        when (result) {
            is TranslationResult.Error -> {
                if (contentHash.isNotEmpty() && lastTranslatedHashByZone[zone.id] == contentHash) {
                    val prev = failedHashBackoffByZone[zone.id]
                    val attempts = if (prev != null && prev.hash == contentHash) prev.attempts + 1 else 1
                    val retryDelayMs = when (attempts) {
                        1 -> 1_200L
                        2 -> 2_500L
                        else -> 4_500L
                    }
                    failedHashBackoffByZone[zone.id] = FailedHashBackoff(
                        hash = contentHash,
                        attempts = attempts,
                        nextRetryAfterMs = System.currentTimeMillis() + retryDelayMs
                    )
                    lastTranslatedHashByZone.remove(zone.id)
                    stability.invalidateZone(zone.id)
                }
                _operationStatus.value = OperationStatus.FAILED
                _statusBannerMessage.value = result.reasonFa
            }
            is TranslationResult.Success -> {
                failedHashBackoffByZone.remove(zone.id)
                deliverTranslatedSubtitle(
                    zone = zone,
                    cleanSource = cleanEnglish,
                    translatedText = result.translatedText,
                    sequence = sequence,
                    shouldSpeak = shouldSpeak,
                    settingsSnapshot = settingsSnapshot,
                    enforceLatestSequence = enforceLatestSequence
                )
            }
        }
    }

    private suspend fun deliverTranslatedSubtitle(
        zone: ZoneConfig,
        cleanSource: String,
        translatedText: String,
        sequence: Long,
        shouldSpeak: Boolean,
        settingsSnapshot: AppSettingsState,
        enforceLatestSequence: Boolean,
        statusOverride: String? = null
    ) {
        val fa = translatedText
        val nowMs = System.currentTimeMillis()
        lastActivityTimestampMs.set(nowMs)

        // Monotonic sequenceId guard: discard any late/out-of-order result strictly older than latest published
        val prevPublishedSeq = latestPublishedSeqByGroup[zone.group] ?: 0L
        if (enforceLatestSequence && sequence < prevPublishedSeq) {
            return
        }

        // Zero-Flicker Idempotent Display:
        // If newDisplayText == currentlyDisplayedText within the last 12s, ONLY extend the hold timer —
        // do NOT re-render overlay UI, re-animate, re-record history, or re-push to TV.
        val lastTouchMs = lastDisplayedTouchMsByGroup[zone.group] ?: 0L
        if (enforceLatestSequence &&
            currentlyDisplayedTextByGroup[zone.group] == fa &&
            (nowMs - lastTouchMs) < 12_000L
        ) {
            lastDisplayedTouchMsByGroup[zone.group] = nowMs
            latestPublishedSeqByGroup[zone.group] = maxOf(prevPublishedSeq, sequence)
            return
        }

        latestPublishedSeqByGroup[zone.group] = maxOf(prevPublishedSeq, sequence)
        currentlyDisplayedTextByGroup[zone.group] = fa
        lastDisplayedTouchMsByGroup[zone.group] = nowMs

        _operationStatus.value = OperationStatus.SUCCESS
        _statusBannerMessage.value = statusOverride ?: "ترجمه ${zone.group.titleFa} به‌روزرسانی شد (#$sequence)"

        if (zone.destination != DisplayDestination.TV_ONLY && settingsSnapshot.showTranslationOnPhone) {
            val nextMap = _activeSubtitlesByGroup.value.toMutableMap()
            nextMap[zone.group] = fa
            _activeSubtitlesByGroup.value = nextMap
            OverlayBridge.updatePayload { it.copy(activeTexts = nextMap) }
        } else if (!enforceLatestSequence) {
            _statusBannerMessage.value = "ترجمه انجام شد اما نمایش روی گوشی غیرفعال است."
        }

        // Launch TTS immediately in parallel on process-scoped runtimeScope — works inside and outside app!
        if (shouldSpeak && (zone.group == ZoneGroup.SUBTITLE || zone.group == ZoneGroup.FREE)) {
            runtimeScope.launch {
                if (enforceLatestSequence && latestSequenceByZone[zone.id] != sequence) return@launch
                when (val ttsOut = ttsManager.speakSubtitle(fa, settingsSnapshot)) {
                    is TtsPlaybackResult.Spoken -> _ttsDiagnosticMessage.value = "خوانده شد: ${ttsOut.spokenText}"
                    is TtsPlaybackResult.Failed -> _ttsDiagnosticMessage.value = ttsOut.errorFa
                    is TtsPlaybackResult.Skipped -> Unit
                }
            }
        }

        // Persist DB history and push ONLY subtitle text to TV overlay without stalling the zone job!
        runtimeScope.launch(Dispatchers.IO) {
            historyRepo.recordApprovedTranslation(
                gameTitle = settingsSnapshot.currentGameTitle,
                groupId = zone.group.id,
                translatedText = fa,
                rawOriginalText = cleanSource,
                saveRaw = settingsSnapshot.saveRawTextInHistory,
                sequenceNumber = sequence
            )
        }
        val tvIp = settingsSnapshot.tvIpAddress.trim()
        if (tvIp.isNotEmpty() && zone.destination != DisplayDestination.PHONE_ONLY) {
            runtimeScope.launch(Dispatchers.IO) {
                val wifiNet = resolveCachedWifiNetwork()
                val tvRes = tvHttpClient.sendOverlay(
                    ip = tvIp,
                    port = settingsSnapshot.tvHttpPort,
                    group = zone.group,
                    translatedText = fa,
                    sequence = sequence,
                    ttlMs = 0L,
                    isTest = !enforceLatestSequence,
                    wifiNetwork = wifiNet,
                    onPortRecovered = { recoveredPort ->
                        if (recoveredPort != settings.value.tvHttpPort) {
                            updateSettings { it.copy(tvHttpPort = recoveredPort) }
                        }
                    },
                    onSequenceSynced = { syncedSeq ->
                        stability.advanceSequencePast(syncedSeq)
                    }
                )
                if (!enforceLatestSequence && tvRes.isFailure) {
                    _statusBannerMessage.value = tvRes.exceptionOrNull()?.message
                        ?: "ترجمه روی گوشی انجام شد اما ارسال به تلویزیون ناموفق بود."
                }
            }
        }
    }

    private suspend fun clearZoneOutput(zone: ZoneConfig) {
        currentlyDisplayedTextByGroup.remove(zone.group)
        lastDisplayedTouchMsByGroup.remove(zone.group)
        val nextMap = _activeSubtitlesByGroup.value.toMutableMap()
        if (nextMap.remove(zone.group) != null) {
            _activeSubtitlesByGroup.value = nextMap
            OverlayBridge.updatePayload { it.copy(activeTexts = nextMap) }
        }
        val tvIp = settings.value.tvIpAddress.trim()
        if (tvIp.isNotEmpty() && zone.destination != DisplayDestination.PHONE_ONLY) {
            val wifiNet = resolveCachedWifiNetwork()
            tvHttpClient.clearOverlay(tvIp, settings.value.tvHttpPort, zone.group, wifiNet)
        }
    }

    fun startFloatingOverlayService(): Boolean {
        if (!Settings.canDrawOverlays(appContext)) {
            _operationStatus.value = OperationStatus.PERMISSION_REQUIRED
            _statusBannerMessage.value = "برای دکمه شناور، مجوز «نمایش روی برنامه‌های دیگر» الزامی است."
            return false
        }
        return try {
            ContextCompat.startForegroundService(appContext, FloatingOverlayService.createStartIntent(appContext))
            true
        } catch (t: Throwable) {
            CrashLogManager.recordNonFatal(appContext, "startFloatingOverlay", t)
            _operationStatus.value = OperationStatus.FAILED
            _statusBannerMessage.value = "سیستم اجازه اجرای دکمه شناور در پس‌زمینه را نداد؛ در تنظیمات گوشی «نمایش پنجره بازشو» را روشن کنید."
            false
        }
    }

    fun stopFloatingOverlayService() {
        runCatching { appContext.startService(FloatingOverlayService.createStopIntent(appContext)) }
    }

    fun startScreenCapture(resultCode: Int, data: Intent) {
        _isLiveOcrRunning.value = true
        _operationStatus.value = OperationStatus.PREPARING
        _statusBannerMessage.value = if (settings.value.isXsubModeEnabled) {
            "ضبط زنده صفحه فعال شد • حالت آفلاین XSUB (مترجم خاموش)"
        } else {
            "ضبط زنده صفحه فعال شد؛ آماده خواندن متون بازی"
        }
        lastZoneVisualFingerprint.clear()
        if (!settings.value.isXsubModeEnabled) {
            runtimeScope.launch(Dispatchers.IO) {
                translationManager.warmUpAllFastPaths()
            }
        }
        if (settings.value.ttsEnabled) {
            ttsManager.warmUp(settings.value.voiceGender, settings.value.ttsEngineMode)
        }
        try {
            ContextCompat.startForegroundService(
                appContext,
                ScreenCaptureService.createStartIntent(appContext, resultCode, data)
            )
            startFloatingOverlayService()
        } catch (t: Throwable) {
            CrashLogManager.recordNonFatal(appContext, "startScreenCapture", t)
            _isLiveOcrRunning.value = false
            _operationStatus.value = OperationStatus.FAILED
            _statusBannerMessage.value = "شروع سرویس ضبط صفحه مسدود شد؛ محدودیت باتری گوشی را روی «بدون محدودیت» بگذارید."
        }
    }

    fun stopScreenCapture() {
        appContext.startService(ScreenCaptureService.createStopIntent(appContext))
    }

    fun stopAllCaptureAndOverlays() {
        _isLiveOcrRunning.value = false
        stopIdleKeepaliveLoop()
        releaseLiveOcrWakeLock()
        _operationStatus.value = OperationStatus.IDLE
        _statusBannerMessage.value = "توقف کامل انجام شد."
        _activeSubtitlesByGroup.value = emptyMap()
        zoneWorkJobs.values.forEach { it.cancel() }
        zoneWorkJobs.clear()
        latestSequenceByZone.clear()
        latestPublishedSeqByGroup.clear()
        currentlyDisplayedTextByGroup.clear()
        lastDisplayedTouchMsByGroup.clear()
        stability.resetAll()
        lastTranslatedHashByZone.clear()
        failedHashBackoffByZone.clear()
        ScreenCaptureBridge.updateCapturing(false, null)
        OverlayBridge.setRunning(false)
        OverlayBridge.updatePayload {
            it.copy(
                isZoneEditMode = false,
                activeTexts = emptyMap(),
                isLiveOcrRunning = false,
                isScreenCapturing = false,
                showZoneFramesOnScreen = false
            )
        }
        runCatching { stopScreenCapture() }
        runCatching { stopFloatingOverlayService() }
        runCatching { ttsManager.stopPlayback() }
        runtimeScope.launch(Dispatchers.IO) {
            val s = settings.value
            if (s.tvIpAddress.isNotBlank()) {
                val wifi = resolveCachedWifiNetwork()
                tvHttpClient.clearOverlay(s.tvIpAddress, s.tvHttpPort, null, wifi)
            }
        }
    }

    fun testSpeakSample(sample: String? = null) {
        val currentSettings = settings.value
        val targetLang = TargetLanguageOption.fromValue(currentSettings.targetLanguage)
        val phrase = sample ?: targetLang.sampleTtsPhrase()
        val modeLabel = currentSettings.ttsEngineMode.badgeFa
        _ttsDiagnosticMessage.value = "در حال آماده‌سازی پخش ($modeLabel • ${currentSettings.voiceGender.speakerName})..."
        runtimeScope.launch {
            when (val res = ttsManager.speakSubtitle(phrase, currentSettings, forceSpeak = true)) {
                is TtsPlaybackResult.Spoken -> {
                    val moodPart = res.prosodyMoodFa.takeIf { it.isNotBlank() }?.let { " • $it" }.orEmpty()
                    _ttsDiagnosticMessage.value =
                        "پخش صوتی فعال شد (${res.mode.badgeFa} • ${currentSettings.voiceGender.titleFa}$moodPart)."
                }
                is TtsPlaybackResult.Failed -> _ttsDiagnosticMessage.value = res.errorFa
                is TtsPlaybackResult.Skipped -> _ttsDiagnosticMessage.value = res.reasonFa
            }
        }
    }

    companion object {
        @Volatile
        private var instance: XboxSubRuntimeHost? = null

        fun get(context: Context): XboxSubRuntimeHost {
            return instance ?: synchronized(this) {
                instance ?: XboxSubRuntimeHost(context.applicationContext).also { instance = it }
            }
        }
    }
}
