package com.example.ui

import android.Manifest
import android.app.Application
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.camera.core.ImageProxy
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.AppDatabase
import com.example.data.GlossaryEntity
import com.example.data.HistoryRepository
import com.example.data.PreferencesRepository
import com.example.data.TranslationHistoryEntity
import com.example.engine.AdbCommandResult
import com.example.engine.AdbProtocolClient
import com.example.engine.ExportedApkResult
import com.example.engine.MlKitModelState
import com.example.engine.NetworkDiscoveryManager
import com.example.engine.OcrTextPipeline
import com.example.engine.OfflinePackInfo
import com.example.engine.PersianTtsManager
import com.example.engine.TextStabilityCoordinator
import com.example.engine.TranslationEngineManager
import com.example.engine.TranslationResult
import com.example.engine.TtsPlaybackResult
import com.example.engine.TtsRuntimeState
import com.example.engine.TvApkExporter
import com.example.engine.TvHttpClient
import com.example.engine.TvInstalledPackageInfo
import com.example.engine.TvPingInfo
import com.example.engine.VoicePackState
import com.example.engine.WifiSubnetSnapshot
import com.example.model.AdbConnectionState
import com.example.model.AppSettingsState
import com.example.model.CaptureMode
import com.example.model.DiscoveredTv
import com.example.model.DisplayDestination
import com.example.model.OperationStatus
import com.example.model.PermissionStatusSnapshot
import com.example.model.TargetLanguageOption
import com.example.model.VoiceGender
import com.example.model.ZoneConfig
import com.example.model.ZoneGroup
import com.example.service.FloatingOverlayService
import com.example.service.OverlayBridge
import com.example.service.OverlayUiPayload
import com.example.service.ScreenCaptureBridge
import com.example.service.ScreenCaptureService
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import javax.net.SocketFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

data class TvUpdatePopupState(
    val isVisible: Boolean = false,
    val isInstalled: Boolean = false,
    val isLatest: Boolean = false,
    val installedVersionCode: Int = 0,
    val installedVersionName: String = "",
    val bundledVersionCode: Int = TvApkExporter.FALLBACK_TV_VERSION_CODE,
    val bundledVersionName: String = TvApkExporter.FALLBACK_TV_VERSION_NAME,
    val messageFa: String = ""
)

data class TvManualInstallConfirmState(
    val isVisible: Boolean = false,
    val targetIp: String = "",
    val targetAdbPort: Int = 5555,
    val fullAutoSetup: Boolean = false,
    val messageFa: String = ""
)

data class TvHubUiState(
    val subnet: WifiSubnetSnapshot = WifiSubnetSnapshot(false, null, 24, null, null),
    val isScanning: Boolean = false,
    val scanProgressText: String = "",
    val discoveredTvs: List<DiscoveredTv> = emptyList(),
    val httpConnected: Boolean = false,
    val httpStatus: OperationStatus = OperationStatus.IDLE,
    val httpStatusMessage: String = "آماده بررسی ارتباط HTTP با تلویزیون",
    val tvVersionInfo: TvPingInfo? = null,
    val adbState: AdbConnectionState = AdbConnectionState.IDLE,
    val adbOutputMessage: String = "",
    val adbInstalledTvInfo: TvInstalledPackageInfo? = null,
    val isCheckingTvVersion: Boolean = false,
    val updatePopup: TvUpdatePopupState = TvUpdatePopupState(),
    val manualInstallConfirm: TvManualInstallConfirmState = TvManualInstallConfirmState(),
    val isInstallingApk: Boolean = false,
    val installStageText: String = "",
    val installProgressPercent: Int = 0,
    val autoActivateOverlayOnScan: Boolean = true,
    val isGrantingPermissions: Boolean = false,
    val bundledApkBytes: Long = 0L,
    val lastExportedApk: ExportedApkResult? = null,
    val apkActionError: String? = null
)

class MainViewModel(application: Application) : AndroidViewModel(application) {

    private val host = com.example.engine.XboxSubRuntimeHost.get(application)
    private val appContext: Context = host.appContext
    private val prefsRepo = host.prefsRepo
    private val historyRepo = host.historyRepo

    val translationManager = host.translationManager
    val ttsManager = host.ttsManager
    val tvHttpClient = host.tvHttpClient
    val networkDiscovery = host.networkDiscovery
    val adbClient = host.adbClient
    private val stability = host.stability

    val settings: StateFlow<AppSettingsState> = host.settings
    val zones: StateFlow<List<ZoneConfig>> = host.zones
    val gameProfiles: StateFlow<List<com.example.model.GameZoneProfile>> = host.gameProfiles
    val subtitleScriptState: StateFlow<com.example.engine.SubtitleScriptUiState> = host.subtitleScriptEngine.state
    val installedGamePacks: StateFlow<List<com.example.engine.GameSubtitlePackSummary>> = host.subtitleScriptEngine.installedPacks
    val activePackCues: StateFlow<List<com.example.engine.SubtitleScriptCue>> = host.subtitleScriptEngine.activeCues
    val xboxAccountState: StateFlow<com.example.engine.XboxAccountSessionState> = host.xboxAuthManager.state
    val remoteCatalogItems: StateFlow<List<com.example.engine.RemoteGamePackCatalogItem>> = host.remoteCatalogItems
    val isStoreBusy: StateFlow<Boolean> = host.isStoreBusy
    val storeStatusMessageFa: StateFlow<String> = host.storeStatusMessageFa

    private val _isImportingSubtitlePack = MutableStateFlow(false)
    val isImportingSubtitlePack: StateFlow<Boolean> = _isImportingSubtitlePack.asStateFlow()

    val historyEntries: StateFlow<List<TranslationHistoryEntity>> = historyRepo.allHistory
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val gameTitles: StateFlow<List<String>> = historyRepo.gameTitles
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val customGlossary: StateFlow<List<GlossaryEntity>> = historyRepo.customGlossary
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val offlinePackInfo: StateFlow<OfflinePackInfo> = translationManager.offlinePackInfo
    val mlKitModelState: StateFlow<MlKitModelState> = translationManager.mlKitModelState
    val maleVoicePackState: StateFlow<VoicePackState> = ttsManager.malePackState
    val femaleVoicePackState: StateFlow<VoicePackState> = ttsManager.femalePackState
    val isScreenCapturing: StateFlow<Boolean> = ScreenCaptureBridge.isCapturing
    val screenCaptureError: StateFlow<String?> = ScreenCaptureBridge.lastError
    val isFloatingOverlayRunning: StateFlow<Boolean> = OverlayBridge.isRunning

    val captureMode: StateFlow<CaptureMode> = host.captureMode

    private val _selectedZoneId = MutableStateFlow(1)
    val selectedZoneId: StateFlow<Int> = _selectedZoneId.asStateFlow()

    val isLiveOcrRunning: StateFlow<Boolean> = host.isLiveOcrRunning
    val operationStatus: StateFlow<OperationStatus> = host.operationStatus
    val statusBannerMessage: StateFlow<String> = host.statusBannerMessage
    val activeSubtitlesByGroup: StateFlow<Map<ZoneGroup, String>> = host.activeSubtitlesByGroup

    private val _phoneBoxVisible = MutableStateFlow(true)
    val phoneBoxVisible: StateFlow<Boolean> = _phoneBoxVisible.asStateFlow()

    private val _permissionsSnapshot = MutableStateFlow(readPermissionsSnapshot())
    val permissionsSnapshot: StateFlow<PermissionStatusSnapshot> = _permissionsSnapshot.asStateFlow()

    private val _tvHubState = MutableStateFlow(
        TvHubUiState(bundledApkBytes = TvApkExporter.getBundledApkSize(appContext))
    )
    val tvHubState: StateFlow<TvHubUiState> = _tvHubState.asStateFlow()

    val ttsDiagnosticMessage: StateFlow<String> = host.ttsDiagnosticMessage
    val ttsRuntimeState: StateFlow<TtsRuntimeState> = ttsManager.runtimeState
    val localTtsStatus: StateFlow<com.example.engine.LocalTtsStatus> = ttsManager.localTtsStatus

    private var heartbeatJob: Job? = null
    private var offlinePackDownloadJob: Job? = null
    private var mlKitDownloadJob: Job? = null
    private var maleVoiceDownloadJob: Job? = null
    private var femaleVoiceDownloadJob: Job? = null
    private var autoConnectTriggered = false

    init {
        refreshPermissions()
        refreshWifiSubnet()

        viewModelScope.launch {
            delay(450L)
            if (!autoConnectTriggered) {
                autoConnectTriggered = true
                val initial = prefsRepo.settingsFlow.first()
                if (initial.tvAutoConnectEnabled) {
                    if (initial.tvIpAddress.isNotBlank()) {
                        pingTvAndStartHeartbeat()
                    } else if (networkDiscovery.inspectActiveWifiSubnet().isWifiConnected) {
                        scanWifiForTvs(autoConnectFirst = true)
                    }
                }
            }
        }
    }

    fun refreshPermissions() {
        val cam = ContextCompat.checkSelfPermission(appContext, Manifest.permission.CAMERA) ==
            PackageManager.PERMISSION_GRANTED
        val notif = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(appContext, Manifest.permission.POST_NOTIFICATIONS) ==
                PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
        val overlay = Settings.canDrawOverlays(appContext)
        _permissionsSnapshot.value = PermissionStatusSnapshot(
            hasCamera = cam,
            hasOverlay = overlay,
            hasNotification = notif,
            hasMediaProjection = isScreenCapturing.value,
            hasInternet = true,
            hasWifiState = networkDiscovery.inspectActiveWifiSubnet().isWifiConnected
        )
    }

    private fun readPermissionsSnapshot(): PermissionStatusSnapshot {
        val cam = ContextCompat.checkSelfPermission(appContext, Manifest.permission.CAMERA) ==
            PackageManager.PERMISSION_GRANTED
        val notif = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(appContext, Manifest.permission.POST_NOTIFICATIONS) ==
                PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
        return PermissionStatusSnapshot(
            hasCamera = cam,
            hasOverlay = Settings.canDrawOverlays(appContext),
            hasNotification = notif,
            hasMediaProjection = false
        )
    }

    fun setCaptureMode(mode: CaptureMode) = host.setCaptureMode(mode)

    fun selectZone(zoneId: Int) {
        _selectedZoneId.value = zoneId
    }

    fun updateSystemInsetFractions(topFraction: Float, bottomFraction: Float) =
        host.updateSystemInsetFractions(topFraction, bottomFraction)

    fun setLiveOcrRunning(running: Boolean) = host.setLiveOcrRunning(running)

    fun saveLastTab(index: Int) {
        if (settings.value.rememberLastTab) {
            viewModelScope.launch {
                prefsRepo.saveLastTab(index)
            }
        }
    }

    fun updateSettings(transform: (AppSettingsState) -> AppSettingsState) = host.updateSettings(transform)

    fun updateZone(zoneId: Int, transform: (ZoneConfig) -> ZoneConfig) = host.updateZone(zoneId, transform)

    fun resetZones() = host.resetZones()

    fun applyGameProfile(profileId: String) = host.applyGameProfile(profileId)

    fun saveCurrentLayoutAsGameProfile(name: String) = host.saveCurrentLayoutAsGameProfile(name)

    fun saveZonesToActiveGameProfile() = host.saveZonesToActiveGameProfile()

    fun deleteGameProfile(profileId: String) = host.deleteGameProfile(profileId)

    // ==================== EXPERIMENTAL PS5 / CONSOLE SUBTITLE PACKS (ZIP/RAR/ALL) ====================

    fun importSubtitleScriptFromUri(uri: Uri, preferredGameName: String? = null) {
        if (_isImportingSubtitlePack.value) return
        viewModelScope.launch {
            _isImportingSubtitlePack.value = true
            try {
                host.importGameSubtitlePack(uri, preferredGameName).fold(
                    onSuccess = { loaded ->
                        host.setStatusBannerMessage(
                            "مخزن «${loaded.summary.gameName}» (${loaded.summary.totalCues} خط در پوشه اختصاصی) آماده و فعال شد ✓"
                        )
                    },
                    onFailure = { err ->
                        host.setStatusBannerMessage(err.message ?: "خطا در وارد کردن بسته یا فایل زیرنویس")
                    }
                )
            } finally {
                _isImportingSubtitlePack.value = false
            }
        }
    }

    fun setProfilePackPolicy(profileId: String, policy: com.example.model.PackTranslationPolicy) =
        host.setProfilePackPolicy(profileId, policy)

    fun activateGameSubtitlePack(packId: String) {
        val linkedProfile = gameProfiles.value.firstOrNull { it.linkedPackId == packId }
        if (linkedProfile != null) {
            host.applyGameProfile(linkedProfile.id)
        } else {
            viewModelScope.launch {
                host.subtitleScriptEngine.loadPackById(appContext, packId).fold(
                    onSuccess = { loaded ->
                        host.setStatusBannerMessage("مخزن «${loaded.summary.gameName}» فعال شد.")
                    },
                    onFailure = { err ->
                        host.setStatusBannerMessage(err.message ?: "خطا در بارگذاری پوشه زیرنویس بازی")
                    }
                )
            }
        }
    }

    fun deleteGameSubtitlePack(packId: String) = host.deleteGameSubtitlePack(packId)

    fun listPackRawFiles(packId: String): List<com.example.engine.PackRawFileEntry> =
        com.example.engine.GameSubtitlePackRepository.listPackRawFiles(appContext, packId)

    fun readPackRawFile(packId: String, relativePath: String): String =
        com.example.engine.GameSubtitlePackRepository.readPackRawFile(appContext, packId, relativePath).orEmpty()

    suspend fun savePackRawFile(
        packId: String,
        relativePath: String,
        newContent: String
    ): Result<com.example.engine.LoadedGameSubtitlePack> =
        host.savePackRawFileAndReload(packId, relativePath, newContent)

    suspend fun deletePackRawFile(
        packId: String,
        relativePath: String
    ): Result<com.example.engine.LoadedGameSubtitlePack> =
        host.deletePackRawFileAndReload(packId, relativePath)

    suspend fun saveEditedPackCues(
        packId: String,
        updatedCues: List<com.example.engine.SubtitleScriptCue>
    ): Result<com.example.engine.LoadedGameSubtitlePack> =
        host.saveEditedPackCues(packId, updatedCues)

    fun restoreDefaultGtaVPack() {
        viewModelScope.launch {
            host.restoreDefaultGtaVPack().onFailure { err ->
                host.setStatusBannerMessage(err.message ?: "خطا در بازیابی مخزن پیش‌فرض GTA V")
            }
        }
    }

    fun installBuiltInGamePack(packId: String, activateAfter: Boolean = true) {
        viewModelScope.launch {
            host.installBuiltInGamePack(packId, activateAfter)
        }
    }

    fun installAllBuiltInGamePacks() {
        viewModelScope.launch {
            host.installAllBuiltInGamePacks()
        }
    }

    fun fetchRemotePackCatalog(catalogUrl: String) {
        viewModelScope.launch {
            host.fetchRemotePackCatalog(catalogUrl)
        }
    }

    fun downloadAndInstallRemotePack(downloadUrl: String, preferredGameName: String = "") {
        viewModelScope.launch {
            host.downloadAndInstallRemotePack(downloadUrl, preferredGameName)
        }
    }

    fun setSubtitleScriptEnabled(enabled: Boolean) = host.subtitleScriptEngine.setEnabled(enabled)
    fun startTimedSubtitleScript() = host.subtitleScriptEngine.startOrResumeTimedPlayback()
    fun pauseTimedSubtitleScript() = host.subtitleScriptEngine.pauseTimedPlayback()
    fun stopTimedSubtitleScript() = host.subtitleScriptEngine.stopTimedPlayback(clearOutput = true)
    fun nudgeSubtitleScriptOffset(deltaMs: Long) = host.subtitleScriptEngine.nudgeTimeOffset(deltaMs)
    fun clearSubtitleScript() = host.subtitleScriptEngine.clearScript()

    // ==================== EXPERIMENTAL MICROSOFT DEVICE CODE & XBOX PLAYER ====================

    fun updateXboxClientId(clientId: String) = host.xboxAuthManager.updateClientId(clientId)
    fun startMicrosoftDeviceCodeLogin() = host.xboxAuthManager.startDeviceCodeLogin()
    fun cancelMicrosoftDeviceCodeLogin() = host.xboxAuthManager.cancelPendingLogin()
    fun signOutMicrosoftAccount() = host.xboxAuthManager.signOut()
    fun processExternalPlayerBitmap(bitmap: Bitmap) = host.processExternalPlayerBitmap(bitmap)

    fun setPhoneBoxVisible(visible: Boolean) {
        _phoneBoxVisible.value = visible
    }

    // ==================== OCR + TRANSLATION + TTS PIPELINE ====================

    fun analyzeCameraImageProxy(imageProxy: ImageProxy) = host.analyzeCameraImageProxy(imageProxy)

    suspend fun translateManualTestInput(englishInput: String) = host.translateManualTestInput(englishInput)

    // ==================== FLOATING OVERLAY & SCREEN CAPTURE ====================

    fun startFloatingOverlayService(): Boolean {
        refreshPermissions()
        return host.startFloatingOverlayService()
    }

    fun stopFloatingOverlayService() = host.stopFloatingOverlayService()

    fun startScreenCapture(resultCode: Int, data: Intent) = host.startScreenCapture(resultCode, data)

    fun stopScreenCapture() = host.stopScreenCapture()

    fun stopAllCaptureAndOverlays() = host.stopAllCaptureAndOverlays()

    fun openOverlayZoneEditor(): Boolean {
        refreshPermissions()
        return host.openOverlayZoneEditor()
    }

    // ==================== PACK DOWNLOADS (RESUMABLE) ====================

    fun downloadOfflineTranslationPack(url: String) {
        offlinePackDownloadJob?.cancel()
        offlinePackDownloadJob = viewModelScope.launch {
            updateSettings { it.copy(offlinePackModelUrl = url) }
            translationManager.downloadOfflinePack(url)
        }
    }

    fun importOfflineTranslationPackFromUri(uri: Uri) {
        viewModelScope.launch {
            val res = translationManager.importOfflinePackFromUri(uri)
            res.fold(
                onSuccess = { info ->
                    host.setStatusBannerMessage(
                        "بسته واژگان آفلاین با ${info.downloadedTermCount} واژه/عبارت وارد شد."
                    )
                },
                onFailure = { err ->
                    host.setStatusBannerMessage(err.message ?: "خطا در وارد کردن فایل JSON")
                }
            )
        }
    }

    fun downloadMlKitPersianModel(requireWifi: Boolean = false) {
        mlKitDownloadJob?.cancel()
        mlKitDownloadJob = viewModelScope.launch {
            val s = settings.value
            translationManager.downloadMlKitModel(s.sourceLanguage, s.targetLanguage, requireWifi)
        }
    }

    fun cancelMlKitModelDownload() {
        mlKitDownloadJob?.cancel()
        mlKitDownloadJob = null
        translationManager.cancelMlKitDownloadState()
    }

    fun deleteMlKitPersianModel() {
        mlKitDownloadJob?.cancel()
        mlKitDownloadJob = null
        viewModelScope.launch {
            translationManager.deleteMlKitPersianModel(settings.value.targetLanguage)
        }
    }

    fun pauseOfflineTranslationPackDownload() {
        offlinePackDownloadJob?.cancel()
    }

    fun deleteOfflineTranslationPack() {
        offlinePackDownloadJob?.cancel()
        translationManager.deleteOfflinePack()
    }

    fun downloadVoicePack(
        gender: VoiceGender,
        serverUrl: String = settings.value.voiceServerBaseUrl
    ) {
        val cleanBase = serverUrl.trim().ifEmpty { AppSettingsState.DEFAULT_VOICE_SERVER_URL }
        val (resolvedModelUrl, _) = PersianTtsManager.resolvePackDownloadUrls(gender, cleanBase)
        val job = viewModelScope.launch {
            updateSettings {
                it.copy(
                    voiceServerBaseUrl = cleanBase,
                    maleVoiceModelUrl = if (gender == VoiceGender.MALE) resolvedModelUrl else it.maleVoiceModelUrl,
                    femaleVoiceModelUrl = if (gender == VoiceGender.FEMALE) resolvedModelUrl else it.femaleVoiceModelUrl
                )
            }
            val result = ttsManager.downloadVoicePack(gender, cleanBase)
            result.fold(
                onSuccess = { state ->
                    host.setTtsDiagnosticMessage(state.messageFa)
                },
                onFailure = { err ->
                    host.setTtsDiagnosticMessage(err.message ?: "خطا در دانلود بسته صدای ${gender.titleFa}")
                }
            )
        }
        if (gender == VoiceGender.MALE) {
            maleVoiceDownloadJob?.cancel()
            maleVoiceDownloadJob = job
        } else {
            femaleVoiceDownloadJob?.cancel()
            femaleVoiceDownloadJob = job
        }
    }

    fun resetVoiceServerUrl() {
        updateSettings { it.copy(voiceServerBaseUrl = AppSettingsState.DEFAULT_VOICE_SERVER_URL) }
    }

    fun pauseVoicePackDownload(gender: VoiceGender) {
        if (gender == VoiceGender.MALE) maleVoiceDownloadJob?.cancel() else femaleVoiceDownloadJob?.cancel()
    }

    fun deleteVoicePack(gender: VoiceGender) {
        pauseVoicePackDownload(gender)
        ttsManager.deleteVoicePack(gender)
    }

    fun stopTtsPlayback() {
        ttsManager.stopPlayback()
        host.setTtsDiagnosticMessage("پخش و صف صوتی متوقف و پاکسازی شد.")
    }

    fun dismissTtsError() = host.dismissTtsError()

    fun testSpeakSample(sample: String? = null) = host.testSpeakSample(sample)

    suspend fun testActiveTranslationEngine(): String {
        val s = settings.value
        return when (val res = translationManager.translate("Watch your back, soldier!", s, customGlossary.value)) {
            is TranslationResult.Success -> "تست موفق: «${res.translatedText}»"
            is TranslationResult.Error -> "خطا: ${res.reasonFa}"
        }
    }

    // ==================== GLOSSARY & HISTORY ====================

    fun addGlossaryTerm(sourceEn: String, targetFa: String, isCharacterOrLocation: Boolean) {
        viewModelScope.launch {
            historyRepo.addGlossaryEntry(sourceEn, targetFa, isCharacterOrLocation)
            translationManager.clearCache()
        }
    }

    fun deleteGlossaryTerm(id: Long) {
        viewModelScope.launch {
            historyRepo.deleteGlossaryEntry(id)
            translationManager.clearCache()
        }
    }

    fun deleteHistoryEntry(id: Long) {
        viewModelScope.launch { historyRepo.deleteEntry(id) }
    }

    fun deleteGameHistory(gameTitle: String) {
        viewModelScope.launch { historyRepo.deleteGameHistory(gameTitle) }
    }

    fun clearAllHistory() {
        viewModelScope.launch { historyRepo.clearAllHistory() }
    }

    // ==================== TV HUB (DISCOVERY / HTTP / ADB / APK) ====================

    fun refreshWifiSubnet() {
        val snap = networkDiscovery.inspectActiveWifiSubnet()
        _tvHubState.value = _tvHubState.value.copy(subnet = snap)
        refreshPermissions()
    }

    fun setAutoActivateOverlayOnScan(enabled: Boolean) {
        _tvHubState.value = _tvHubState.value.copy(autoActivateOverlayOnScan = enabled)
    }

    fun requestManualInstallConfirmation(
        ip: String = settings.value.tvIpAddress,
        adbPort: Int = settings.value.tvAdbPort,
        fullAutoSetup: Boolean = false,
        reasonFa: String = ""
    ) {
        val cleanIp = ip.trim()
        if (cleanIp.isEmpty()) {
            _tvHubState.value = _tvHubState.value.copy(
                adbOutputMessage = "ابتدا IP تلویزیون را انتخاب یا وارد کنید."
            )
            return
        }
        val msg = reasonFa.ifBlank {
            if (fullAutoSetup) {
                "آیا مطمئن هستید می‌خواهید برنامه XboxSub TV روی تلویزیون ($cleanIp) نصب/بروزرسانی و مجوزها تنظیم شوند؟ (تایید دستی)"
            } else {
                "آیا مایل به نصب یا بروزرسانی دستی فایل XboxSub-TV.apk روی تلویزیون ($cleanIp) هستید؟"
            }
        }
        _tvHubState.value = _tvHubState.value.copy(
            manualInstallConfirm = TvManualInstallConfirmState(
                isVisible = true,
                targetIp = cleanIp,
                targetAdbPort = adbPort,
                fullAutoSetup = fullAutoSetup,
                messageFa = msg
            )
        )
    }

    fun dismissManualInstallConfirmation() {
        _tvHubState.value = _tvHubState.value.copy(
            manualInstallConfirm = _tvHubState.value.manualInstallConfirm.copy(isVisible = false)
        )
    }

    fun confirmPendingManualInstall() {
        val pending = _tvHubState.value.manualInstallConfirm
        dismissManualInstallConfirmation()
        if (pending.targetIp.isBlank()) return
        if (pending.fullAutoSetup) {
            fullAutoProvisionTvViaAdb(overrideIp = pending.targetIp, overrideAdbPort = pending.targetAdbPort)
        } else {
            updateSettings { it.copy(tvIpAddress = pending.targetIp, tvAdbPort = pending.targetAdbPort) }
            installOrUpdateTvApkViaAdb()
        }
    }

    fun scanWifiForTvs(autoConnectFirst: Boolean = false, activateOverlayIfEnabled: Boolean = false) {
        viewModelScope.launch {
            refreshWifiSubnet()
            val s = settings.value
            _tvHubState.value = _tvHubState.value.copy(
                isScanning = true,
                scanProgressText = "در حال اسکن شبکه Wi-Fi و شناسایی هوشمند تلویزیون‌ها...",
                discoveredTvs = emptyList()
            )
            val res = networkDiscovery.discoverTvDevices(
                httpPort = s.tvHttpPort,
                adbPort = s.tvAdbPort
            ) { checked, total ->
                _tvHubState.value = _tvHubState.value.copy(
                    scanProgressText = "بررسی آدرس $checked از $total در رنج ${_tvHubState.value.subnet.cidrLabel}"
                )
            }
            res.fold(
                onSuccess = { list ->
                    _tvHubState.value = _tvHubState.value.copy(
                        isScanning = false,
                        discoveredTvs = list,
                        scanProgressText = if (list.isEmpty()) {
                            "هیچ تلویزیونی در رنج ${_tvHubState.value.subnet.cidrLabel} پیدا نشد. مطمئن شوید گوشی و تلویزیون به یک وای‌فای متصل هستند."
                        } else {
                            "${list.size} تلویزیون شناسایی شد (بدون نصب مجدد ناخواسته)."
                        }
                    )
                    if (list.isNotEmpty()) {
                        val best = list.firstOrNull { it.isHttpReachable }
                            ?: list.firstOrNull { it.isAdbPortOpen }
                            ?: list.first()
                        // NEVER auto-reinstall APK on scan! Always activate overlay first and connect.
                        if (autoConnectFirst || (activateOverlayIfEnabled && _tvHubState.value.autoActivateOverlayOnScan)) {
                            selectTvDevice(best)
                        }
                    }
                },
                onFailure = { err ->
                    _tvHubState.value = _tvHubState.value.copy(
                        isScanning = false,
                        scanProgressText = err.message ?: "خطا در اسکن شبکه"
                    )
                }
            )
        }
    }

    fun selectTvDevice(tv: DiscoveredTv) {
        updateSettings {
            it.copy(
                tvIpAddress = tv.ip,
                tvHttpPort = tv.httpPort,
                tvAdbPort = tv.adbPort
            )
        }
        activateTvOverlayAndConnect(
            ip = tv.ip,
            httpPort = tv.httpPort,
            adbPort = tv.adbPort,
            isHttpReachable = tv.isHttpReachable,
            isAdbPortOpen = tv.isAdbPortOpen
        )
    }

    /**
     * Activates the TV overlay FIRST whenever a TV is discovered/selected, WITHOUT reinstalling the APK.
     * Only if ADB confirms XboxSub TV is NOT installed yet does it prompt the user for manual install confirmation.
     */
    private fun activateTvOverlayAndConnect(
        ip: String,
        httpPort: Int,
        adbPort: Int,
        isHttpReachable: Boolean,
        isAdbPortOpen: Boolean
    ) {
        viewModelScope.launch {
            val wifiSnap = networkDiscovery.inspectActiveWifiSubnet()
            val wifi = wifiSnap.wifiNetwork
            if (isHttpReachable) {
                _tvHubState.value = _tvHubState.value.copy(
                    httpStatus = OperationStatus.CONNECTING,
                    httpStatusMessage = "تلویزیون شناسایی شد؛ در حال فعال‌سازی اورلی روی $ip:$httpPort..."
                )
                tvHttpClient.requestLaunch(
                    ip = ip,
                    port = httpPort,
                    forceStartOverlay = true,
                    wifiNetwork = wifi
                )
                pingTvAndStartHeartbeat(overrideIp = ip, overridePort = httpPort)
                return@launch
            }

            if (isAdbPortOpen) {
                _tvHubState.value = _tvHubState.value.copy(
                    httpStatus = OperationStatus.CONNECTING,
                    httpStatusMessage = "در حال فعال‌سازی اورلی تلویزیون از طریق ADB (بدون نصب مجدد)..."
                )
                val sf = wifi?.socketFactory ?: SocketFactory.getDefault()
                var act = adbClient.startTvOverlayOnlyViaAdb(ip, adbPort, sf)
                if (act.state != AdbConnectionState.CONNECTED && sf !== SocketFactory.getDefault()) {
                    act = adbClient.startTvOverlayOnlyViaAdb(ip, adbPort, SocketFactory.getDefault())
                }
                _tvHubState.value = _tvHubState.value.copy(
                    adbState = act.state,
                    adbOutputMessage = act.errorMessage ?: act.messageFa
                )
                if (act.state == AdbConnectionState.CONNECTED && !act.isAppInstalled) {
                    requestManualInstallConfirmation(
                        ip = ip,
                        adbPort = adbPort,
                        fullAutoSetup = true,
                        reasonFa = "برنامه XboxSub TV روی تلویزیون ($ip) نصب نشده است. آیا مایل به نصب دستی آن با تمام مجوزها هستید؟"
                    )
                } else if (act.overlayStarted) {
                    delay(1100L)
                    pingTvAndStartHeartbeat(overrideIp = ip, overridePort = httpPort)
                } else {
                    pingTvAndStartHeartbeat(overrideIp = ip, overridePort = httpPort)
                }
            } else {
                pingTvAndStartHeartbeat(overrideIp = ip, overridePort = httpPort)
            }
        }
    }

    fun toggleTvAutoConnect() {
        val nextEnabled = !settings.value.tvAutoConnectEnabled
        updateSettings { it.copy(tvAutoConnectEnabled = nextEnabled) }
        if (nextEnabled) {
            if (settings.value.tvIpAddress.isNotBlank()) {
                pingTvAndStartHeartbeat()
            } else {
                scanWifiForTvs(autoConnectFirst = true)
            }
        } else {
            disconnectTvHttp()
        }
    }

    fun pingTvAndStartHeartbeat(overrideIp: String? = null, overridePort: Int? = null) {
        val s = settings.value
        val ip = (overrideIp ?: s.tvIpAddress).trim()
        val primaryPort = overridePort ?: s.tvHttpPort
        if (ip.isEmpty()) {
            host.isTvHttpConnected = false
            _tvHubState.value = _tvHubState.value.copy(
                httpConnected = false,
                httpStatus = OperationStatus.FAILED,
                httpStatusMessage = "ابتدا IP تلویزیون را انتخاب یا وارد کنید."
            )
            return
        }
        viewModelScope.launch {
            _tvHubState.value = _tvHubState.value.copy(
                httpStatus = OperationStatus.CONNECTING,
                httpStatusMessage = "در حال تست ارتباط با $ip:$primaryPort..."
            )
            val wifi = networkDiscovery.inspectActiveWifiSubnet().wifiNetwork
            val candidatePorts = listOf(primaryPort, 18088, 8088).distinct()
            var connectedPort = primaryPort
            var pingRes = Result.failure<TvPingInfo>(IllegalStateException("اتصال برقرار نشد"))

            for (port in candidatePorts) {
                val attempt = tvHttpClient.ping(ip, port, wifi, timeoutMs = 1800L)
                if (attempt.isSuccess) {
                    connectedPort = port
                    pingRes = attempt
                    break
                } else {
                    pingRes = attempt
                }
            }

            pingRes.fold(
                onSuccess = { info ->
                    if (connectedPort != settings.value.tvHttpPort) {
                        updateSettings { it.copy(tvHttpPort = connectedPort) }
                    }
                    val verRes = tvHttpClient.getVersion(ip, connectedPort, wifi)
                    host.isTvHttpConnected = true
                    _tvHubState.value = _tvHubState.value.copy(
                        httpConnected = true,
                        httpStatus = OperationStatus.SUCCESS,
                        httpStatusMessage = "متصل به ${info.deviceName}:$connectedPort (نسخه ${verRes.getOrNull()?.versionName ?: info.versionName})",
                        tvVersionInfo = verRes.getOrNull() ?: info
                    )
                    // First activate TV overlay on connect so subtitles are immediately ready!
                    tvHttpClient.requestLaunch(
                        ip = ip,
                        port = connectedPort,
                        wifiNetwork = wifi,
                        forceStartOverlay = true
                    )
                    // Sync ONLY theme preset on connect — preserve locally saved TV subtitle styles permanently!
                    tvHttpClient.pushThemeOnlyToTv(
                        ip = ip,
                        port = connectedPort,
                        themePresetId = settings.value.selectedTheme.id,
                        wifiNetwork = wifi
                    )
                    startHeartbeatLoop()
                },
                onFailure = { err ->
                    host.isTvHttpConnected = false
                    _tvHubState.value = _tvHubState.value.copy(
                        httpConnected = false,
                        httpStatus = OperationStatus.FAILED,
                        httpStatusMessage = err.message ?: "خطا در اتصال HTTP"
                    )
                }
            )
        }
    }

    fun disconnectTvHttp() {
        heartbeatJob?.cancel()
        host.isTvHttpConnected = false
        _tvHubState.value = _tvHubState.value.copy(
            httpConnected = false,
            httpStatus = OperationStatus.DISCONNECTED,
            httpStatusMessage = "اتصال زنده با تلویزیون متوقف شد."
        )
    }

    private fun startHeartbeatLoop() {
        heartbeatJob?.cancel()
        heartbeatJob = viewModelScope.launch {
            var consecutiveFailures = 0
            while (isActive) {
                delay(if (consecutiveFailures > 0) 2_500L else 7_000L)
                val s = settings.value
                val ip = s.tvIpAddress.trim()
                if (ip.isBlank()) break
                val wifi = networkDiscovery.inspectActiveWifiSubnet().wifiNetwork
                var activePort = s.tvHttpPort
                val res = tvHttpClient.sendHeartbeat(
                    ip = ip,
                    port = activePort,
                    wifiNetwork = wifi,
                    onPortRecovered = { recoveredPort ->
                        activePort = recoveredPort
                        if (recoveredPort != settings.value.tvHttpPort) {
                            updateSettings { it.copy(tvHttpPort = recoveredPort) }
                        }
                    }
                )
                if (res.isSuccess) {
                    consecutiveFailures = 0
                    host.isTvHttpConnected = true
                    _tvHubState.value = _tvHubState.value.copy(
                        httpConnected = true,
                        httpStatus = OperationStatus.SUCCESS,
                        httpStatusMessage = "متصل و پایدار به $ip:$activePort"
                    )
                } else {
                    consecutiveFailures += 1
                    // Tolerate brief Wi-Fi transitions (e.g., exiting TV app or switching HDMI input)
                    if (consecutiveFailures >= 3) {
                        host.isTvHttpConnected = false
                        _tvHubState.value = _tvHubState.value.copy(
                            httpConnected = false,
                            httpStatus = OperationStatus.DISCONNECTED,
                            httpStatusMessage = res.exceptionOrNull()?.message
                                ?: "ارتباط با تلویزیون قطع شد (در حال تلاش خودکار برای اتصال مجدد...)"
                        )
                    }
                }
            }
        }
    }

    fun send45SecondTestToTv() {
        val s = settings.value
        val ip = s.tvIpAddress.trim()
        if (ip.isEmpty()) {
            _tvHubState.value = _tvHubState.value.copy(
                httpStatus = OperationStatus.FAILED,
                httpStatusMessage = "IP تلویزیون خالی است."
            )
            return
        }
        viewModelScope.launch {
            val wifi = networkDiscovery.inspectActiveWifiSubnet().wifiNetwork
            val seq = stability.nextManualSequence()
            val res = tvHttpClient.sendOverlay(
                ip = ip,
                port = s.tvHttpPort,
                group = ZoneGroup.SUBTITLE,
                translatedText = "تست ۴۵ ثانیه‌ای واقعی از گوشی (#$seq): ارتباط شبکه و نمایش زیرنویس روی تلویزیون تایید شد.",
                sequence = seq,
                ttlMs = 45_000L,
                isTest = true,
                wifiNetwork = wifi
            )
            res.fold(
                onSuccess = {
                    host.isTvHttpConnected = true
                    _tvHubState.value = _tvHubState.value.copy(
                        httpConnected = true,
                        httpStatus = OperationStatus.SUCCESS,
                        httpStatusMessage = "زیرنویس تست ۴۵ ثانیه‌ای روی تلویزیون ارسال و تأیید شد (#$seq)."
                    )
                },
                onFailure = { err ->
                    host.isTvHttpConnected = false
                    _tvHubState.value = _tvHubState.value.copy(
                        httpConnected = false,
                        httpStatus = OperationStatus.FAILED,
                        httpStatusMessage = err.message ?: "ارسال تست ناموفق بود"
                    )
                }
            )
        }
    }

    fun pushPhoneZoneStylesToTv() {
        val s = settings.value
        if (s.tvIpAddress.isBlank()) return
        viewModelScope.launch {
            val wifi = networkDiscovery.inspectActiveWifiSubnet().wifiNetwork
            val res = tvHttpClient.pushZoneSettingsToTv(
                ip = s.tvIpAddress,
                port = s.tvHttpPort,
                zones = zones.value,
                themePresetId = s.selectedTheme.id,
                wifiNetwork = wifi
            )
            _tvHubState.value = _tvHubState.value.copy(
                httpStatusMessage = res.fold(
                    onSuccess = { "تنظیمات استایل و تم به تلویزیون ارسال شد." },
                    onFailure = { it.message ?: "خطا در ارسال تنظیمات" }
                )
            )
        }
    }

    fun connectAdbToTv() {
        val s = settings.value
        val ip = s.tvIpAddress.trim()
        viewModelScope.launch {
            _tvHubState.value = _tvHubState.value.copy(adbState = AdbConnectionState.CONNECTING, adbOutputMessage = "")
            val wifi = networkDiscovery.inspectActiveWifiSubnet()
            val sf = wifi.wifiNetwork?.socketFactory ?: javax.net.SocketFactory.getDefault()
            val res: AdbCommandResult = adbClient.testConnection(ip, s.tvAdbPort, sf)
            val pkgInfo = if (res.state == AdbConnectionState.CONNECTED) {
                adbClient.getInstalledTvAppInfo(ip, s.tvAdbPort, socketFactory = sf)
            } else {
                null
            }
            _tvHubState.value = _tvHubState.value.copy(
                adbState = res.state,
                adbOutputMessage = res.errorMessage ?: res.output,
                adbInstalledTvInfo = pkgInfo
            )
        }
    }

    fun checkTvUpdateViaAdb() {
        val s = settings.value
        val ip = s.tvIpAddress.trim()
        if (ip.isEmpty()) {
            _tvHubState.value = _tvHubState.value.copy(
                adbOutputMessage = "ابتدا IP تلویزیون را وارد یا از جستجوی خودکار انتخاب کنید."
            )
            return
        }
        viewModelScope.launch {
            _tvHubState.value = _tvHubState.value.copy(
                isCheckingTvVersion = true,
                adbState = AdbConnectionState.CONNECTING
            )
            val sf = networkDiscovery.inspectActiveWifiSubnet().wifiNetwork?.socketFactory
                ?: javax.net.SocketFactory.getDefault()
            val conn = adbClient.testConnection(ip, s.tvAdbPort, sf)
            if (conn.state != AdbConnectionState.CONNECTED) {
                _tvHubState.value = _tvHubState.value.copy(
                    isCheckingTvVersion = false,
                    adbState = conn.state,
                    adbOutputMessage = conn.errorMessage ?: conn.output
                )
                return@launch
            }

            val bundled = kotlinx.coroutines.withContext(Dispatchers.IO) {
                TvApkExporter.getBundledTvApkVersionInfo(appContext)
            }
            val pkgInfo = adbClient.getInstalledTvAppInfo(ip, s.tvAdbPort, socketFactory = sf)

            val popup = when {
                !pkgInfo.isInstalled -> TvUpdatePopupState(
                    isVisible = true,
                    isInstalled = false,
                    isLatest = false,
                    bundledVersionCode = bundled.versionCode,
                    bundledVersionName = bundled.versionName,
                    messageFa = "برنامه XboxSub TV هنوز روی تلویزیون نصب نشده است. نسخه آماده نصب: v${bundled.versionName} (کد ${bundled.versionCode})"
                )

                pkgInfo.versionCode >= bundled.versionCode -> TvUpdatePopupState(
                    isVisible = true,
                    isInstalled = true,
                    isLatest = true,
                    installedVersionCode = pkgInfo.versionCode,
                    installedVersionName = pkgInfo.versionName,
                    bundledVersionCode = bundled.versionCode,
                    bundledVersionName = bundled.versionName,
                    messageFa = "برنامه تلویزیون شما روی آخرین نسخه است (v${pkgInfo.versionName} - کد ${pkgInfo.versionCode}). نیازی به بروزرسانی نیست."
                )

                else -> TvUpdatePopupState(
                    isVisible = true,
                    isInstalled = true,
                    isLatest = false,
                    installedVersionCode = pkgInfo.versionCode,
                    installedVersionName = pkgInfo.versionName,
                    bundledVersionCode = bundled.versionCode,
                    bundledVersionName = bundled.versionName,
                    messageFa = "نسخه جدیدتر XboxSub TV موجود است! نسخه فعلی تلویزیون: v${pkgInfo.versionName} (کد ${pkgInfo.versionCode}) ← نسخه جدید: v${bundled.versionName} (کد ${bundled.versionCode})"
                )
            }

            _tvHubState.value = _tvHubState.value.copy(
                isCheckingTvVersion = false,
                adbState = AdbConnectionState.CONNECTED,
                adbInstalledTvInfo = pkgInfo,
                adbOutputMessage = popup.messageFa,
                updatePopup = popup
            )
        }
    }

    fun dismissTvUpdatePopup() {
        _tvHubState.value = _tvHubState.value.copy(
            updatePopup = _tvHubState.value.updatePopup.copy(isVisible = false)
        )
    }

    fun pairAdbWireless(pairingPort: Int, pairingCode: String) {
        val ip = settings.value.tvIpAddress.trim()
        viewModelScope.launch {
            _tvHubState.value = _tvHubState.value.copy(adbState = AdbConnectionState.CONNECTING)
            val sf = networkDiscovery.inspectActiveWifiSubnet().wifiNetwork?.socketFactory
                ?: javax.net.SocketFactory.getDefault()
            val res = adbClient.pairWirelessDebugging(ip, pairingPort, pairingCode, sf)
            _tvHubState.value = _tvHubState.value.copy(
                adbState = res.state,
                adbOutputMessage = res.errorMessage ?: res.output
            )
        }
    }

    fun installOrUpdateTvApkViaAdb() {
        val s = settings.value
        val ip = s.tvIpAddress.trim()
        viewModelScope.launch {
            _tvHubState.value = _tvHubState.value.copy(
                isInstallingApk = true,
                installStageText = "استخراج XboxSub-TV.apk...",
                installProgressPercent = 4,
                apkActionError = null
            )
            val apkRes = TvApkExporter.extractBundledTvApkToCache(appContext)
            val apkFile: File = apkRes.getOrElse { err ->
                _tvHubState.value = _tvHubState.value.copy(
                    isInstallingApk = false,
                    installStageText = "",
                    apkActionError = err.message
                )
                return@launch
            }

            val sf = networkDiscovery.inspectActiveWifiSubnet().wifiNetwork?.socketFactory
                ?: SocketFactory.getDefault()
            var res = adbClient.installApk(
                ip = ip,
                port = s.tvAdbPort,
                apkFile = apkFile,
                socketFactory = sf,
                enableWirelessDebugging = true,
                autoGrantPermissions = true
            ) { stage, pct ->
                _tvHubState.value = _tvHubState.value.copy(
                    installStageText = stage,
                    installProgressPercent = pct
                )
            }
            if (res.state != AdbConnectionState.CONNECTED && sf !== SocketFactory.getDefault()) {
                res = adbClient.installApk(
                    ip = ip,
                    port = s.tvAdbPort,
                    apkFile = apkFile,
                    socketFactory = SocketFactory.getDefault(),
                    enableWirelessDebugging = true,
                    autoGrantPermissions = true
                ) { stage, pct ->
                    _tvHubState.value = _tvHubState.value.copy(
                        installStageText = stage,
                        installProgressPercent = pct
                    )
                }
            }
            val pkgInfo = if (res.state == AdbConnectionState.CONNECTED && res.errorMessage == null) {
                adbClient.getInstalledTvAppInfo(ip, s.tvAdbPort, socketFactory = sf)
            } else {
                _tvHubState.value.adbInstalledTvInfo
            }
            _tvHubState.value = _tvHubState.value.copy(
                isInstallingApk = false,
                adbState = res.state,
                adbOutputMessage = res.errorMessage ?: "نصب و فعال‌سازی خودکار مجوزها با موفقیت انجام شد: ${res.output}",
                adbInstalledTvInfo = pkgInfo,
                apkActionError = res.errorMessage
            )
            if (res.state == AdbConnectionState.CONNECTED && res.errorMessage == null) {
                adbClient.launchTvApp(ip, s.tvAdbPort, sf)
                delay(1500L)
                pingTvAndStartHeartbeat(overrideIp = ip)
            }
        }
    }

    /**
     * Full 1-click ADB provisioning: connects over ADB (even probing alternate ports),
     * enables Wireless Debugging, installs/updates XboxSub TV, automatically grants ALL
     * TV permissions (Overlay, UID appops, Notifications, Battery Whitelist, Background, WakeLock),
     * launches XboxSub TV, and establishes live HTTP connection.
     */
    fun fullAutoProvisionTvViaAdb(overrideIp: String? = null, overrideAdbPort: Int? = null) {
        val s = settings.value
        val ip = (overrideIp ?: s.tvIpAddress).trim()
        val adbPort = overrideAdbPort ?: s.tvAdbPort
        if (ip.isEmpty()) {
            _tvHubState.value = _tvHubState.value.copy(
                adbOutputMessage = "ابتدا IP تلویزیون را با جستجوی خودکار پیدا کنید یا دستی وارد نمایید."
            )
            return
        }
        viewModelScope.launch {
            if (ip != s.tvIpAddress || adbPort != s.tvAdbPort) {
                updateSettings { it.copy(tvIpAddress = ip, tvAdbPort = adbPort) }
            }
            _tvHubState.value = _tvHubState.value.copy(
                isInstallingApk = true,
                adbState = AdbConnectionState.CONNECTING,
                installStageText = "آماده‌سازی راه‌اندازی خودکار برای $ip...",
                installProgressPercent = 3,
                apkActionError = null
            )
            val apkRes = TvApkExporter.extractBundledTvApkToCache(appContext)
            val apkFile: File = apkRes.getOrElse { err ->
                _tvHubState.value = _tvHubState.value.copy(
                    isInstallingApk = false,
                    installStageText = "",
                    apkActionError = err.message
                )
                return@launch
            }

            val sf = networkDiscovery.inspectActiveWifiSubnet().wifiNetwork?.socketFactory
                ?: SocketFactory.getDefault()
            val discoveredPorts = _tvHubState.value.discoveredTvs
                .filter { it.ip == ip }
                .map { it.adbPort }

            var prov = adbClient.fullAutoProvisionTv(
                ip = ip,
                preferredPort = adbPort,
                extraCandidatePorts = discoveredPorts,
                apkFile = apkFile,
                socketFactory = sf
            ) { stage, pct ->
                _tvHubState.value = _tvHubState.value.copy(
                    installStageText = stage,
                    installProgressPercent = pct
                )
            }
            if (prov.state != AdbConnectionState.CONNECTED && sf !== SocketFactory.getDefault()) {
                prov = adbClient.fullAutoProvisionTv(
                    ip = ip,
                    preferredPort = adbPort,
                    extraCandidatePorts = discoveredPorts,
                    apkFile = apkFile,
                    socketFactory = SocketFactory.getDefault()
                ) { stage, pct ->
                    _tvHubState.value = _tvHubState.value.copy(
                        installStageText = stage,
                        installProgressPercent = pct
                    )
                }
            }

            if (prov.state == AdbConnectionState.CONNECTED && prov.resolvedAdbPort != settings.value.tvAdbPort) {
                updateSettings { it.copy(tvAdbPort = prov.resolvedAdbPort) }
            }
            val pkgInfo = if (prov.state == AdbConnectionState.CONNECTED && prov.apkInstalled) {
                adbClient.getInstalledTvAppInfo(ip, prov.resolvedAdbPort, socketFactory = sf)
            } else {
                _tvHubState.value.adbInstalledTvInfo
            }

            _tvHubState.value = _tvHubState.value.copy(
                isInstallingApk = false,
                adbState = prov.state,
                adbOutputMessage = prov.errorMessage ?: prov.summaryFa,
                adbInstalledTvInfo = pkgInfo,
                apkActionError = prov.errorMessage
            )

            if (prov.state == AdbConnectionState.CONNECTED && prov.apkInstalled) {
                delay(1600L)
                pingTvAndStartHeartbeat(overrideIp = ip)
            }
        }
    }

    fun grantTvPermissionsViaAdb() {
        val s = settings.value
        val ip = s.tvIpAddress.trim()
        if (ip.isEmpty()) {
            _tvHubState.value = _tvHubState.value.copy(
                adbOutputMessage = "ابتدا IP تلویزیون را وارد یا از جستجوی خودکار انتخاب کنید."
            )
            return
        }
        viewModelScope.launch {
            _tvHubState.value = _tvHubState.value.copy(
                isGrantingPermissions = true,
                adbState = AdbConnectionState.CONNECTING,
                adbOutputMessage = "در حال فعال‌سازی Wireless Debugging و تمام مجوزهای تلویزیون (Overlay، اعلان، باتری، پس‌زمینه)..."
            )
            val sf = networkDiscovery.inspectActiveWifiSubnet().wifiNetwork?.socketFactory
                ?: SocketFactory.getDefault()
            var res = adbClient.grantAllTvPermissions(
                ip = ip,
                port = s.tvAdbPort,
                enableWirelessDebugging = true,
                socketFactory = sf
            )
            if (res.state != AdbConnectionState.CONNECTED && sf !== SocketFactory.getDefault()) {
                res = adbClient.grantAllTvPermissions(
                    ip = ip,
                    port = s.tvAdbPort,
                    enableWirelessDebugging = true,
                    socketFactory = SocketFactory.getDefault()
                )
            }
            val msg = if (res.state == AdbConnectionState.CONNECTED && res.errorMessage == null) {
                val verified = AdbProtocolClient.parseOverlayAppOpsVerified(res.output)
                if (verified) {
                    "تمام مجوزهای تلویزیون (Overlay، اعلان، معافیت باتری، اجرای پس‌زمینه و Wireless Debugging) با موفقیت فعال و تایید شدند."
                } else {
                    "دستورات فعال‌سازی تمام مجوزهای تلویزیون و Wireless Debugging از طریق ADB ارسال شدند."
                }
            } else {
                res.errorMessage ?: "خطا در فعال‌سازی مجوزهای تلویزیون از طریق ADB"
            }
            _tvHubState.value = _tvHubState.value.copy(
                isGrantingPermissions = false,
                adbState = res.state,
                adbOutputMessage = msg
            )
        }
    }

    fun launchTvAppViaAdb() {
        val s = settings.value
        val ip = s.tvIpAddress.trim()
        viewModelScope.launch {
            val sf = networkDiscovery.inspectActiveWifiSubnet().wifiNetwork?.socketFactory
                ?: SocketFactory.getDefault()
            var res = adbClient.launchTvApp(ip, s.tvAdbPort, sf)
            if (res.state != AdbConnectionState.CONNECTED && sf !== SocketFactory.getDefault()) {
                res = adbClient.launchTvApp(ip, s.tvAdbPort, SocketFactory.getDefault())
            }
            _tvHubState.value = _tvHubState.value.copy(
                adbState = res.state,
                adbOutputMessage = res.errorMessage ?: "دستور اجرای XboxSub TV ارسال شد: ${res.output}"
            )
        }
    }

    fun launchTvAndReconnectHttp() {
        val s = settings.value
        val ip = s.tvIpAddress.trim()
        if (ip.isEmpty()) return
        viewModelScope.launch {
            _tvHubState.value = _tvHubState.value.copy(
                httpStatus = OperationStatus.CONNECTING,
                httpStatusMessage = "در حال اجرای XboxSub TV از طریق ADB و برقراری اتصال..."
            )
            val sf = networkDiscovery.inspectActiveWifiSubnet().wifiNetwork?.socketFactory
                ?: SocketFactory.getDefault()
            var res = adbClient.launchTvApp(ip, s.tvAdbPort, sf)
            if (res.state != AdbConnectionState.CONNECTED && sf !== SocketFactory.getDefault()) {
                res = adbClient.launchTvApp(ip, s.tvAdbPort, SocketFactory.getDefault())
            }
            _tvHubState.value = _tvHubState.value.copy(
                adbState = res.state,
                adbOutputMessage = res.errorMessage ?: "XboxSub TV اجرا شد؛ در حال اتصال HTTP..."
            )
            delay(1600L)
            pingTvAndStartHeartbeat()
        }
    }

    fun exportTvApkToDownloads() {
        viewModelScope.launch(Dispatchers.IO) {
            TvApkExporter.exportToDownloads(appContext).fold(
                onSuccess = { exported ->
                    _tvHubState.value = _tvHubState.value.copy(
                        lastExportedApk = exported,
                        apkActionError = null
                    )
                },
                onFailure = { err ->
                    _tvHubState.value = _tvHubState.value.copy(
                        apkActionError = err.message ?: "خطا در ذخیره فایل XboxSub-TV.apk"
                    )
                }
            )
        }
    }

    fun exportTvApkToUri(uri: Uri) {
        viewModelScope.launch(Dispatchers.IO) {
            TvApkExporter.exportToUri(appContext, uri).fold(
                onSuccess = { exported ->
                    _tvHubState.value = _tvHubState.value.copy(
                        lastExportedApk = exported,
                        apkActionError = null
                    )
                },
                onFailure = { err ->
                    _tvHubState.value = _tvHubState.value.copy(
                        apkActionError = err.message ?: "خطا در ذخیره فایل در مسیر انتخابی"
                    )
                }
            )
        }
    }

    override fun onCleared() {
        heartbeatJob?.cancel()
        // Do NOT release ttsManager or stop live capture here: XboxSubRuntimeHost keeps TTS and ScreenCapture alive in background!
        super.onCleared()
    }
}
