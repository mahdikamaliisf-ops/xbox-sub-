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
import com.example.model.PackTranslationPolicy
import com.example.model.TargetLanguageOption
import com.example.model.TvGroupLayoutSpec
import com.example.model.ZoneConfig
import com.example.model.ZoneGroup
import com.example.service.FloatingOverlayService
import com.example.service.OverlayBridge
import com.example.service.OverlayUiPayload
import com.example.service.ScreenCaptureBridge
import com.example.service.ScreenCaptureService
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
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
    val runtimeScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    val prefsRepo = PreferencesRepository(appContext)
    val db = AppDatabase.getInstance(appContext)
    val historyRepo = HistoryRepository(db)

    val translationManager = TranslationEngineManager(appContext)
    val ttsManager = PersianTtsManager(appContext)
    val tvHttpClient = TvHttpClient()
    val networkDiscovery = NetworkDiscoveryManager(appContext, tvHttpClient)
    val adbClient = AdbProtocolClient(appContext)
    val stability = TextStabilityCoordinator()
    val subtitleScriptEngine = SubtitleScriptEngine(runtimeScope)
    val gameAutoDetector = GameAutoDetector()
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

    private val _remoteCatalogItems = MutableStateFlow<List<RemoteGamePackCatalogItem>>(emptyList())
    val remoteCatalogItems: StateFlow<List<RemoteGamePackCatalogItem>> = _remoteCatalogItems.asStateFlow()

    private val _isStoreBusy = MutableStateFlow(false)
    val isStoreBusy: StateFlow<Boolean> = _isStoreBusy.asStateFlow()

    private val _storeStatusMessageFa = MutableStateFlow("")
    val storeStatusMessageFa: StateFlow<String> = _storeStatusMessageFa.asStateFlow()

    private val lastCameraFrameProcessedMs = AtomicLong(0L)
    private val lastTranslatedHashByZone = ConcurrentHashMap<Int, String>()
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
        runtimeScope.launch(Dispatchers.IO) {
            val defaultGtaPack = subtitleScriptEngine.seedDefaultGtaVPackIfNeeded(appContext)
            subtitleScriptEngine.refreshInstalledPacks(appContext)
            val s = settings.value
            translationManager.refreshMlKitModelStatus(s.sourceLanguage, s.targetLanguage)
            if (s.ttsEnabled) {
                ttsManager.warmUp(s.voiceGender, s.ttsEngineMode)
            } else {
                // Pre-warm local system TTS silently so enabling it or tapping Test is instantaneous
                ttsManager.warmUp(s.voiceGender, com.example.model.TtsEngineMode.OFFLINE_LOCAL)
            }
            // Restore active profile's dedicated game subtitle pack folder if linked;
            // if none is active yet and bundled GTA V starter pack is ready, activate it for immediate testing.
            val activeProf = gameProfiles.value.firstOrNull { it.id == s.activeGameProfileId }
            if (activeProf != null && activeProf.hasLinkedPack) {
                subtitleScriptEngine.loadPackById(appContext, activeProf.linkedPackId)
            } else if (defaultGtaPack != null && !subtitleScriptEngine.state.value.isLoaded) {
                subtitleScriptEngine.activateLoadedPack(defaultGtaPack)
            }
        }

        runtimeScope.launch {
            settings.collectLatest { s ->
                ScreenCaptureBridge.minIntervalMs = s.ocrScanIntervalMs.coerceIn(40L, 500L)
                OverlayBridge.updatePayload {
                    it.copy(
                        settings = s,
                        activeGameProfileId = s.activeGameProfileId
                    )
                }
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
                    activeGameProfileId = settings.value.activeGameProfileId
                )
            }.collectLatest { nextPayload ->
                OverlayBridge.updatePayload { current ->
                    nextPayload.copy(
                        settings = current.settings,
                        activeTexts = current.activeTexts,
                        isZoneEditMode = current.isZoneEditMode,
                        showZoneFramesOnScreen = nextPayload.showZoneFramesOnScreen || current.isZoneEditMode,
                        gameProfiles = gameProfiles.value,
                        activeGameProfileId = current.settings.activeGameProfileId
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

        subtitleScriptEngine.onTimedCueChanged = { group, persianText ->
            runtimeScope.launch {
                val cfg = settings.value
                val targetZone = zones.value.firstOrNull { it.group == group } ?: zones.value.first()
                if (persianText.isNullOrBlank()) {
                    clearZoneOutput(targetZone)
                } else {
                    val seq = stability.nextManualSequence()
                    deliverTranslatedSubtitle(
                        zone = targetZone,
                        cleanSource = "[اسکریپت زمان‌بندی‌شده]",
                        translatedText = persianText,
                        sequence = seq,
                        shouldSpeak = cfg.ttsEnabled && (group == ZoneGroup.SUBTITLE || group == ZoneGroup.FREE),
                        settingsSnapshot = cfg,
                        enforceLatestSequence = false
                    )
                }
            }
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
            while (_isLiveOcrRunning.value) {
                kotlinx.coroutines.delay(20_000L)
                if (!_isLiveOcrRunning.value) break
                val idleMs = System.currentTimeMillis() - lastActivityTimestampMs.get()
                if (idleMs >= 18_000L) {
                    translationManager.resetTransientCooldowns()
                    lastZoneVisualFingerprint.clear()
                    translationManager.warmUpOnlineConnection()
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
            "اسکن زنده OCR در حال پردازش فریم‌ها..."
        } else {
            "اسکن زنده متوقف شد."
        }
        if (running) {
            lastActivityTimestampMs.set(System.currentTimeMillis())
            lastZoneVisualFingerprint.clear()
            translationManager.resetTransientCooldowns()
            acquireLiveOcrWakeLock()
            startIdleKeepaliveLoop()
            runtimeScope.launch(Dispatchers.IO) {
                translationManager.warmUpOnlineConnection()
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

    /**
     * Imports a ZIP, RAR, or standalone console subtitle file into its own dedicated per-game folder,
     * automatically creates (or updates) a dedicated linked [GameZoneProfile] pointing to that folder,
     * and activates it immediately for a seamless console-mod experience.
     */
    suspend fun importGameSubtitlePack(
        uri: Uri,
        preferredGameName: String? = null
    ): Result<LoadedGameSubtitlePack> {
        val importResult = subtitleScriptEngine.importPackFromUri(appContext, uri, preferredGameName)
        importResult.onSuccess { loaded ->
            val summary = loaded.summary
            val currentSettings = settings.value
            val currentPhoneZones = zones.value
            val liveTvLayouts: List<TvGroupLayoutSpec> = if (currentSettings.tvIpAddress.isNotBlank()) {
                val wifi = resolveCachedWifiNetwork()
                tvHttpClient.fetchTvGroupLayouts(currentSettings.tvIpAddress.trim(), currentSettings.tvHttpPort, wifi)
                    .getOrNull()
                    ?.takeIf { it.isNotEmpty() }
                    ?: TvGroupLayoutSpec.defaults()
            } else {
                TvGroupLayoutSpec.defaults()
            }

            // If >=60% of lines in the imported pack are bilingual EN+FA, default to pure console-mod PACK_ONLY
            // (zero wasted live translation), otherwise default to PACK_FIRST_THEN_LIVE. User can flip with 1 tap!
            val bilingualRatio = if (summary.totalCues > 0) {
                summary.bilingualCues.toFloat() / summary.totalCues.toFloat()
            } else 0f
            val defaultPolicy = if (summary.bilingualCues >= 20 && bilingualRatio >= 0.60f) {
                PackTranslationPolicy.PACK_ONLY
            } else {
                PackTranslationPolicy.PACK_FIRST_THEN_LIVE
            }

            val profileId = "pack_${summary.packId}"
            val sectionsSummary = summary.buildSectionsSummaryFa()
            val linkedProfile = GameZoneProfile(
                id = profileId,
                name = summary.gameName,
                subtitleFa = "پوشه اختصاصی: $sectionsSummary • ${defaultPolicy.shortTitleFa}",
                isBuiltIn = false,
                phoneZones = currentPhoneZones,
                tvLayouts = liveTvLayouts,
                linkedPackId = summary.packId,
                packFolderName = summary.folderName,
                packCueCount = summary.totalCues,
                packSectionsSummary = sectionsSummary,
                packTranslationPolicy = defaultPolicy
            )
            val nextCustom = gameProfiles.value.filter { !it.isBuiltIn && it.id != profileId } + linkedProfile
            prefsRepo.saveGameProfiles(nextCustom)
            updateSettings {
                it.copy(
                    activeGameProfileId = profileId,
                    currentGameTitle = summary.gameName
                )
            }
            translationManager.clearCache()
            lastTranslatedHashByZone.clear()
            stability.resetAll()
            _operationStatus.value = OperationStatus.SUCCESS
            _statusBannerMessage.value =
                "بسته «${summary.gameName}» (${summary.totalCues} خط در پوشه جداگانه) وارد شد و پروفایل اختصاصی آن فعال گردید ✓"
        }
        return importResult
    }

    fun setProfilePackPolicy(profileId: String, policy: PackTranslationPolicy) {
        runtimeScope.launch(Dispatchers.IO) {
            val all = gameProfiles.value
            val target = all.firstOrNull { it.id == profileId } ?: return@launch
            if (target.isBuiltIn && !target.hasLinkedPack) return@launch
            val updated = target.copy(
                packTranslationPolicy = policy,
                subtitleFa = if (target.packSectionsSummary.isNotBlank()) {
                    "پوشه اختصاصی: ${target.packSectionsSummary} • ${policy.shortTitleFa}"
                } else {
                    policy.shortTitleFa
                }
            )
            // Persist custom profiles + any built-in linked profile override (e.g., GTA V default pack policy)
            val persistedList = all.filter { !it.isBuiltIn || it.id == profileId }
                .map { if (it.id == profileId) updated else it }
            prefsRepo.saveGameProfiles(persistedList)
            if (settings.value.activeGameProfileId == profileId) {
                subtitleScriptEngine.setEnabled(policy != PackTranslationPolicy.LIVE_ONLY)
                lastTranslatedHashByZone.clear()
                stability.resetAll()
            }
            _statusBannerMessage.value = "سیاست پروفایل «${target.name}» روی «${policy.titleFa}» تنظیم شد."
        }
    }

    suspend fun saveEditedPackCues(
        packId: String,
        updatedCues: List<SubtitleScriptCue>
    ): Result<LoadedGameSubtitlePack> {
        val result = subtitleScriptEngine.saveEditedPackCues(appContext, packId, updatedCues)
        result.onSuccess {
            lastTranslatedHashByZone.clear()
            stability.resetAll()
            _statusBannerMessage.value = "تغییرات مخزن زیرنویس (${it.summary.totalCues} خط) ذخیره و اعمال شد ✓"
        }
        return result
    }

    suspend fun savePackRawFileAndReload(
        packId: String,
        relativePath: String,
        newContent: String
    ): Result<LoadedGameSubtitlePack> {
        val result = subtitleScriptEngine.savePackRawFileAndReload(appContext, packId, relativePath, newContent)
        result.onSuccess {
            lastTranslatedHashByZone.clear()
            stability.resetAll()
            _statusBannerMessage.value = "فایل «$relativePath» ذخیره و مخزن بازسازی شد (${it.summary.totalCues} خط) ✓"
        }
        return result
    }

    suspend fun deletePackRawFileAndReload(
        packId: String,
        relativePath: String
    ): Result<LoadedGameSubtitlePack> {
        val result = subtitleScriptEngine.deletePackRawFileAndReload(appContext, packId, relativePath)
        result.onSuccess {
            lastTranslatedHashByZone.clear()
            stability.resetAll()
            _statusBannerMessage.value = "فایل «$relativePath» حذف و مخزن بازسازی شد."
        }
        return result
    }

    suspend fun restoreDefaultGtaVPack(): Result<LoadedGameSubtitlePack> {
        val res = subtitleScriptEngine.restoreDefaultGtaVPack(appContext)
        res.onSuccess { loaded ->
            applyGameProfile(GameZoneProfile.ID_GTA_V)
            _statusBannerMessage.value = "مخزن پیش‌فرض فارسی GTA V (${loaded.summary.totalCues} خط) بازیابی و فعال شد ✓"
        }
        return res
    }

    suspend fun installBuiltInGamePack(
        packId: String,
        activateAfter: Boolean = true
    ): Result<LoadedGameSubtitlePack> {
        val catalog = GameLibraryCatalog.findByPackId(packId)
            ?: return Result.failure(IllegalArgumentException("بازی داخلی با شناسه «$packId» یافت نشد."))
        _isStoreBusy.value = true
        return try {
            val res = withContext(Dispatchers.IO) {
                GamePackStoreRepository.installBuiltInGamePack(appContext, catalog)
            }
            res.onSuccess { loaded ->
                subtitleScriptEngine.refreshInstalledPacks(appContext)
                if (activateAfter) {
                    applyGameProfile(catalog.profileId)
                }
                _storeStatusMessageFa.value = "بسته «${loaded.summary.gameName}» (${loaded.summary.totalCues} خط در پوشه اختصاصی) نصب و آماده شد ✓"
                _statusBannerMessage.value = _storeStatusMessageFa.value
            }.onFailure { err ->
                _storeStatusMessageFa.value = "خطا در نصب بسته داخلی: ${err.message}"
            }
            res
        } finally {
            _isStoreBusy.value = false
        }
    }

    suspend fun installAllBuiltInGamePacks(): List<LoadedGameSubtitlePack> {
        _isStoreBusy.value = true
        return try {
            _storeStatusMessageFa.value = "در حال نصب و به‌روزرسانی هر ۸ بازی در پوشه‌های جداگانه..."
            val installed = withContext(Dispatchers.IO) {
                GamePackStoreRepository.installAllBuiltInPacks(appContext, overwriteExisting = true)
            }
            subtitleScriptEngine.refreshInstalledPacks(appContext)
            // Reload currently active pack if it was upgraded in place
            val activePackId = subtitleScriptEngine.state.value.activePackId
            if (activePackId.isNotBlank()) {
                subtitleScriptEngine.loadPackById(appContext, activePackId)
            }
            val totalLines = installed.sumOf { it.summary.totalCues }
            _storeStatusMessageFa.value =
                "هر ${installed.size} بازی در پوشه‌های مستقل نصب و به‌روز شدند ($totalLines خط کاربردی آماده) ✓"
            _statusBannerMessage.value = _storeStatusMessageFa.value
            installed
        } finally {
            _isStoreBusy.value = false
        }
    }

    suspend fun fetchRemotePackCatalog(catalogUrl: String): Result<List<RemoteGamePackCatalogItem>> {
        val cleanUrl = catalogUrl.trim()
        if (cleanUrl.isBlank()) {
            return Result.failure(IllegalArgumentException("آدرس کاتالوگ آنلاین خالی است."))
        }
        _isStoreBusy.value = true
        return try {
            updateSettings { it.copy(remotePackCatalogUrl = cleanUrl) }
            val res = GamePackStoreRepository.fetchRemoteCatalog(cleanUrl)
            res.onSuccess { items ->
                _remoteCatalogItems.value = items
                _storeStatusMessageFa.value = "${items.size} بسته زیرنویس از مخزن آنلاین بارگذاری شد ✓"
            }.onFailure { err ->
                _storeStatusMessageFa.value = err.message ?: "خطا در دریافت کاتالوگ آنلاین."
            }
            res
        } finally {
            _isStoreBusy.value = false
        }
    }

    suspend fun downloadAndInstallRemotePack(
        downloadUrl: String,
        preferredGameName: String = ""
    ): Result<LoadedGameSubtitlePack> {
        _isStoreBusy.value = true
        return try {
            _storeStatusMessageFa.value = "در حال دانلود و استخراج بسته زیرنویس..."
            val res = GamePackStoreRepository.downloadAndInstallPackFromUrl(
                context = appContext,
                downloadUrl = downloadUrl,
                preferredGameName = preferredGameName
            )
            res.onSuccess { loaded ->
                subtitleScriptEngine.activateLoadedPack(loaded)
                subtitleScriptEngine.refreshInstalledPacks(appContext)
                val summary = loaded.summary
                val sections = summary.buildSectionsSummaryFa()
                val profileId = "pack_${summary.packId}"
                val existingProfile = gameProfiles.value.firstOrNull { it.id == profileId || it.linkedPackId == summary.packId }
                val newProfile = (existingProfile ?: GameZoneProfile(
                    id = profileId,
                    name = summary.gameName,
                    isBuiltIn = false,
                    phoneZones = zones.value,
                    tvLayouts = TvGroupLayoutSpec.defaults()
                )).copy(
                    name = summary.gameName,
                    subtitleFa = "پوشه اختصاصی: $sections • دانلود آنلاین",
                    linkedPackId = summary.packId,
                    packFolderName = "game_subtitle_packs/${summary.packId}",
                    packCueCount = summary.totalCues,
                    packSectionsSummary = sections,
                    packTranslationPolicy = existingProfile?.packTranslationPolicy ?: PackTranslationPolicy.PACK_FIRST_THEN_LIVE
                )
                val customOnly = gameProfiles.value
                    .filterNot { it.isBuiltIn || it.id == newProfile.id } + newProfile
                prefsRepo.saveGameProfiles(customOnly)
                updateSettings {
                    it.copy(
                        activeGameProfileId = newProfile.id,
                        currentGameTitle = summary.gameName
                    )
                }
                lastTranslatedHashByZone.clear()
                stability.resetAll()
                _storeStatusMessageFa.value =
                    "بسته «${summary.gameName}» (${summary.totalCues} خط) دانلود و در پوشه اختصاصی فعال شد ✓"
                _statusBannerMessage.value = _storeStatusMessageFa.value
            }.onFailure { err ->
                _storeStatusMessageFa.value = err.message ?: "خطا در دانلود یا استخراج بسته."
            }
            res
        } finally {
            _isStoreBusy.value = false
        }
    }

    fun deleteGameSubtitlePack(packId: String) {
        runtimeScope.launch(Dispatchers.IO) {
            subtitleScriptEngine.deletePack(appContext, packId)
            val remainingCustom = gameProfiles.value.filter { !it.isBuiltIn && it.linkedPackId != packId }
            prefsRepo.saveGameProfiles(remainingCustom)
            val active = gameProfiles.value.firstOrNull { it.id == settings.value.activeGameProfileId }
            if (active?.linkedPackId == packId) {
                updateSettings {
                    it.copy(
                        activeGameProfileId = GameZoneProfile.ID_STANDARD,
                        currentGameTitle = "بازی عمومی"
                    )
                }
            }
            _statusBannerMessage.value = "پوشه مخزن زیرنویس بازی و پروفایل متصل آن حذف شد."
        }
    }

    /**
     * Applies a saved Game Profile to BOTH Phone OCR zones and TV overlay box coordinates/sizes,
     * AND automatically switches the active game subtitle pack folder & translation policy!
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
            profile.hasLinkedPack -> profile.name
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

            if (profile.hasLinkedPack) {
                var loadRes = subtitleScriptEngine.loadPackById(appContext, profile.linkedPackId)
                // If this is one of the 8 built-in catalog games and its isolated folder hasn't been extracted yet,
                // extract it seamlessly on-demand so switching to ANY of the 8 games works instantaneously!
                val catalogEntry = GameLibraryCatalog.findByPackId(profile.linkedPackId)
                if (loadRes.isFailure && catalogEntry != null) {
                    val seeded = GamePackStoreRepository.installBuiltInGamePack(
                        context = appContext,
                        entry = catalogEntry
                    )
                    if (seeded.isSuccess) {
                        subtitleScriptEngine.refreshInstalledPacks(appContext)
                        seeded.getOrNull()?.let { subtitleScriptEngine.activateLoadedPack(it) }
                        loadRes = seeded
                    }
                }
                subtitleScriptEngine.setEnabled(profile.packTranslationPolicy != PackTranslationPolicy.LIVE_ONLY)
                val loadedCount = loadRes.getOrNull()?.summary?.totalCues ?: profile.packCueCount
                _statusBannerMessage.value = if (loadRes.isSuccess) {
                    "پروفایل «${profile.name}» فعال شد • پوشه مخزن بازی ($loadedCount خط) • ${profile.packTranslationPolicy.shortTitleFa}"
                } else {
                    "پروفایل «${profile.name}» اعمال شد (پوشه مخزن بازی یافت نشد؛ حالت زنده فعال است)."
                }
            } else {
                // Switching to a standard/non-pack profile cleanly detaches any previously loaded game pack
                if (subtitleScriptEngine.state.value.activePackId.isNotBlank()) {
                    subtitleScriptEngine.clearScript()
                }
                _statusBannerMessage.value = "پروفایل «${profile.name}» روی کادرهای گوشی و تلویزیون اعمال شد."
            }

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
     * If a game subtitle pack is currently loaded, links it to the saved profile automatically.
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
                // Mirror current phone zone geometries if TV is currently offline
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

            val scriptSnap = subtitleScriptEngine.state.value
            val currentActive = getActiveGameProfile()
            val newId = "custom_${System.currentTimeMillis()}"
            val newProfile = GameZoneProfile(
                id = newId,
                name = cleanName,
                subtitleFa = if (scriptSnap.activePackId.isNotBlank()) {
                    "پوشه اختصاصی: ${scriptSnap.activeSectionsSummary}"
                } else "",
                phoneZones = currentPhoneZones,
                tvLayouts = liveTvLayouts,
                isBuiltIn = false,
                linkedPackId = scriptSnap.activePackId,
                packFolderName = scriptSnap.activeFolderName,
                packCueCount = if (scriptSnap.activePackId.isNotBlank()) scriptSnap.totalCues else 0,
                packSectionsSummary = scriptSnap.activeSectionsSummary,
                packTranslationPolicy = currentActive?.packTranslationPolicy ?: PackTranslationPolicy.PACK_FIRST_THEN_LIVE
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
        _statusBannerMessage.value = "ضبط زنده صفحه فعال است؛ در حال ترجمه و خوانش زیرنویس در پس‌زمینه..."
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
        if (!stability.tryAcquireFrameSlot()) {
            imageProxy.close()
            return
        }

        lastCameraFrameProcessedMs.set(now)
        runtimeScope.launch(Dispatchers.Default) {
            var fullBitmap: Bitmap? = null
            try {
                fullBitmap = OcrTextPipeline.imageProxyToUprightBitmap(imageProxy)
            } finally {
                imageProxy.close()
            }

            if (fullBitmap != null) {
                processBitmapInternal(fullBitmap, recycleSource = true)
            } else {
                stability.releaseFrameSlot()
            }
        }
    }

    private fun processCapturedBitmapFrame(bitmap: Bitmap, recycleAfter: Boolean) {
        if (!stability.tryAcquireFrameSlot()) {
            if (recycleAfter) bitmap.recycle()
            return
        }
        runtimeScope.launch(Dispatchers.Default) {
            processBitmapInternal(bitmap, recycleSource = recycleAfter)
        }
    }

    private suspend fun processBitmapInternal(sourceBitmap: Bitmap, recycleSource: Boolean) {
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
                        // High-efficiency skip: when pixels are 100% identical to the previous scan, skip redundant
                        // ML Kit work (up to 360ms while a subtitle is locked, or 220ms while idle).
                        // The VERY FIRST frame where any white/colored subtitle appears changes the fingerprint
                        // immediately and triggers OCR with zero delay!
                        val hasActiveSubtitle = stability.getActiveHash(zone.id) != null
                        val maxSkipWindowMs = if (hasActiveSubtitle) 360L else 220L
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
                        } catch (e: Exception) {
                            _operationStatus.value = OperationStatus.FAILED
                            _statusBannerMessage.value = "خطای OCR کادر ${zone.group.titleFa}: ${e.message}"
                            null
                        } finally {
                            cropped.recycle()
                        }
                        if (!text.isNullOrBlank()) {
                            subtitleScriptEngine.notifyVisualActivity(hasMotionOrText = true)
                        }
                        Triple(zone, text, false)
                    }
                }.awaitAll()
            }
        } finally {
            if (recycleSource && !sourceBitmap.isRecycled) {
                sourceBitmap.recycle()
            }
            stability.releaseFrameSlot()
        }

        val glossarySnap = cachedGlossary.value
        val delayMs = cfg.translationDelayMs.coerceIn(0L, 1200L)
        val settleDelayMs = delayMs.coerceAtLeast(TextStabilityCoordinator.DEFAULT_SETTLE_DELAY_MS)
        val needsConsensus = delayMs >= 200L
        val activeProfileForProbe = getActiveGameProfile()
        val packProbeEnabled = subtitleScriptEngine.state.value.isLoaded &&
            (activeProfileForProbe?.packTranslationPolicy ?: PackTranslationPolicy.PACK_FIRST_THEN_LIVE) != PackTranslationPolicy.LIVE_ONLY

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
                latestSequenceByZone[zone.id] = decision.sequenceNumber
                zoneWorkJobs.remove(zone.id)?.cancel()
                runtimeScope.launch { clearZoneOutput(zone) }
                continue
            }

            if (decision.shouldTranslate &&
                decision.contentHash.isNotEmpty() &&
                lastTranslatedHashByZone[zone.id] != decision.contentHash
            ) {
                lastActivityTimestampMs.set(System.currentTimeMillis())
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
        // 0. Automatic Game & Scene Detection across all 8 AAA titles:
        // If live OCR spots unmistakable signatures of another supported game (e.g. RDR2, RE Village, Tomb Raider),
        // seamlessly switch profile & extract/activate its dedicated subtitle pack BEFORE matching this line!
        if (settingsSnapshot.autoDetectGameEnabled) {
            val currentPackId = subtitleScriptEngine.state.value.activePackId
            val detected = gameAutoDetector.observeOcrText(
                rawText = cleanEnglish,
                currentActivePackId = currentPackId
            )
            if (detected != null && detected.entry.profileId != settingsSnapshot.activeGameProfileId) {
                val entry = detected.entry
                val existingLoaded = GameSubtitlePackRepository.loadPackById(appContext, entry.packId)
                    ?: GamePackStoreRepository.installBuiltInGamePack(appContext, entry).getOrNull()
                if (existingLoaded != null) {
                    subtitleScriptEngine.refreshInstalledPacks(appContext)
                    subtitleScriptEngine.activateLoadedPack(existingLoaded)
                }
                applyGameProfile(entry.profileId)
                _statusBannerMessage.value =
                    "🎮 بازی «${entry.titleFa}» خودکار شناسایی شد و مخزن زیرنویس آن فعال گردید ✓"
            }
        }

        val activeProfile = getActiveGameProfile()
        val packPolicy = if (activeProfile?.hasLinkedPack == true || subtitleScriptEngine.state.value.isLoaded) {
            activeProfile?.packTranslationPolicy ?: PackTranslationPolicy.PACK_FIRST_THEN_LIVE
        } else {
            PackTranslationPolicy.LIVE_ONLY
        }

        // 1. Game Subtitle Pack / Console Ready-Made Script Lookup (<2ms native Persian!)
        if (packPolicy != PackTranslationPolicy.LIVE_ONLY && subtitleScriptEngine.state.value.isLoaded) {
            val scriptMatch = subtitleScriptEngine.matchOcrText(cleanEnglish, zone.group)
            if (scriptMatch != null && scriptMatch.cue.translatedText.isNotBlank()) {
                if (enforceLatestSequence && latestSequenceByZone[zone.id] != sequence) return
                deliverTranslatedSubtitle(
                    zone = zone,
                    cleanSource = cleanEnglish,
                    translatedText = scriptMatch.cue.translatedText,
                    sequence = sequence,
                    shouldSpeak = shouldSpeak,
                    settingsSnapshot = settingsSnapshot,
                    enforceLatestSequence = enforceLatestSequence,
                    statusOverride = "مخزن بازی ${zone.group.titleFa} (${(scriptMatch.confidence * 100).toInt()}٪ • 0ms)"
                )
                return
            }
            if (packPolicy == PackTranslationPolicy.PACK_ONLY) {
                // Pure console-mod mode: never trigger live machine translation when line isn't in game pack
                _statusBannerMessage.value = "حالت فقط مخزن بازی فعال است (متن جدیدی در پوشه بازی تطبیق نخورد)."
                return
            }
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
                // Clear cached hash & stability lock for this zone so the very next OCR frame
                // automatically retries translating instead of permanently forgetting this sentence!
                if (contentHash.isNotEmpty() && lastTranslatedHashByZone[zone.id] == contentHash) {
                    lastTranslatedHashByZone.remove(zone.id)
                    stability.invalidateZone(zone.id)
                }
                _operationStatus.value = OperationStatus.FAILED
                _statusBannerMessage.value = result.reasonFa
            }
            is TranslationResult.Success -> {
                // GlossaSub-style Auto-Learning Cache:
                // Persist every successful live translation into the active game's isolated folder
                // and inject it live into SubtitleScriptEngine so repeats render in 0ms offline!
                val activePackId = subtitleScriptEngine.state.value.activePackId
                if (settingsSnapshot.autoLearnEnabled &&
                    activePackId.isNotBlank() &&
                    cleanEnglish.length >= 4 &&
                    result.translatedText.length >= 2 &&
                    !SubtitleScriptEngine.isDisallowedForAutoLearn(cleanEnglish, result.translatedText)
                ) {
                    val learnedCue = subtitleScriptEngine.appendAutoLearnedCue(
                        sourceText = cleanEnglish,
                        translatedText = result.translatedText,
                        groupHint = zone.group
                    )
                    if (learnedCue != null) {
                        runtimeScope.launch(Dispatchers.IO) {
                            GamePackStoreRepository.persistAutoLearnedCue(
                                baseFilesDir = appContext.filesDir,
                                packId = activePackId,
                                sourceEn = cleanEnglish,
                                translatedFa = result.translatedText,
                                group = zone.group
                            )
                        }
                    }
                }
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
        // If newDisplayText == currentlyDisplayedText, ONLY extend the hold timer —
        // do NOT re-render overlay UI, re-animate, re-record history, or re-push to TV.
        if (currentlyDisplayedTextByGroup[zone.group] == fa) {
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

        // Persist DB history and push ONLY subtitle text to TV overlay (never push /settings!)
        coroutineScope {
            launch(Dispatchers.IO) {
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
                launch(Dispatchers.IO) {
                    val wifiNet = resolveCachedWifiNetwork()
                    tvHttpClient.sendOverlay(
                        ip = tvIp,
                        port = settingsSnapshot.tvHttpPort,
                        group = zone.group,
                        translatedText = fa,
                        sequence = sequence,
                        ttlMs = 0L,
                        isTest = false,
                        wifiNetwork = wifiNet,
                        onPortRecovered = { recoveredPort ->
                            if (recoveredPort != settings.value.tvHttpPort) {
                                updateSettings { it.copy(tvHttpPort = recoveredPort) }
                            }
                        }
                    )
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
        ContextCompat.startForegroundService(appContext, FloatingOverlayService.createStartIntent(appContext))
        return true
    }

    fun stopFloatingOverlayService() {
        appContext.startService(FloatingOverlayService.createStopIntent(appContext))
    }

    fun startScreenCapture(resultCode: Int, data: Intent) {
        _isLiveOcrRunning.value = true
        _operationStatus.value = OperationStatus.PREPARING
        _statusBannerMessage.value = "ضبط زنده صفحه فعال شد؛ آماده خواندن متون بازی"
        lastZoneVisualFingerprint.clear()
        runtimeScope.launch(Dispatchers.IO) {
            translationManager.warmUpOnlineConnection()
        }
        if (settings.value.ttsEnabled) {
            ttsManager.warmUp(settings.value.voiceGender, settings.value.ttsEngineMode)
        }
        ContextCompat.startForegroundService(
            appContext,
            ScreenCaptureService.createStartIntent(appContext, resultCode, data)
        )
        startFloatingOverlayService()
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
