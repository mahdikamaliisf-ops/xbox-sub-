package com.aistudio.xboxsub.tv

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap

object TvReceiverManager {
    private const val STALE_DISCONNECT_THRESHOLD_MS = 25_000L

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var watchdogJob: Job? = null
    private var prefsStore: TvPreferencesStore? = null

    private val _groupConfigs = MutableStateFlow(
        TvGroupType.entries.associateWith { TvGroupStyleConfig.defaultFor(it) }
    )
    val groupConfigs: StateFlow<Map<TvGroupType, TvGroupStyleConfig>> = _groupConfigs.asStateFlow()

    private val _activeSubtitles = MutableStateFlow<Map<TvGroupType, TvGroupSubtitleState>>(emptyMap())
    val activeSubtitles: StateFlow<Map<TvGroupType, TvGroupSubtitleState>> = _activeSubtitles.asStateFlow()

    private val _connectionState = MutableStateFlow(TvConnectionState.STANDBY)
    val connectionState: StateFlow<TvConnectionState> = _connectionState.asStateFlow()

    private val _receivedCount = MutableStateFlow(0)
    val receivedCount: StateFlow<Int> = _receivedCount.asStateFlow()

    private val _lastHeartbeatMs = MutableStateFlow(0L)
    val lastHeartbeatMs: StateFlow<Long> = _lastHeartbeatMs.asStateFlow()

    private val _isOverlayServiceRunning = MutableStateFlow(false)
    val isOverlayServiceRunning: StateFlow<Boolean> = _isOverlayServiceRunning.asStateFlow()

    private val _overlayStatusMessage = MutableStateFlow<String?>(null)
    val overlayStatusMessage: StateFlow<String?> = _overlayStatusMessage.asStateFlow()

    private val _themePreset = MutableStateFlow(TvThemePreset.XBOX_NEON)
    val themePreset: StateFlow<TvThemePreset> = _themePreset.asStateFlow()

    private val lastSequenceByGroup = ConcurrentHashMap<TvGroupType, Long>()
    private val effectiveExpiryByGroup = ConcurrentHashMap<TvGroupType, Long>()

    var onLaunchRequested: (() -> Unit)? = null
    var onForceOverlayStartRequested: (() -> Unit)? = null
    var onOverlayStopRequested: (() -> Unit)? = null

    @Synchronized
    fun initStore(context: Context) {
        if (prefsStore == null) {
            prefsStore = TvPreferencesStore(context.applicationContext)
            _groupConfigs.value = prefsStore!!.loadAllGroupConfigs()
            _themePreset.value = prefsStore!!.getThemePreset()
        }
    }

    fun setOverlayServiceRunning(running: Boolean) {
        _isOverlayServiceRunning.value = running
        if (running) {
            _overlayStatusMessage.value = null
        }
    }

    fun setOverlayStatusMessage(message: String?) {
        _overlayStatusMessage.value = message
    }

    fun setThemePreset(preset: TvThemePreset) {
        _themePreset.value = preset
        prefsStore?.setThemePreset(preset)
    }

    fun startServer(context: Context, port: Int? = null) {
        initStore(context)
        val actualPort = port ?: prefsStore?.getListeningPort() ?: TvPreferencesStore.DEFAULT_HTTP_PORT
        TvHttpServer.start(actualPort) { newState ->
            _connectionState.value = newState
        }
        startWatchdog()
    }

    private fun startWatchdog() {
        if (watchdogJob?.isActive == true) return
        watchdogJob = scope.launch {
            while (isActive) {
                delay(1000L)
                val now = System.currentTimeMillis()
                // 1. Check heartbeat disconnection (>25 seconds) - keep TV server ACTIVE/LISTENING unless manually stopped
                val lastHb = _lastHeartbeatMs.value
                if (lastHb > 0 && _connectionState.value == TvConnectionState.CONNECTED &&
                    (now - lastHb) > STALE_DISCONNECT_THRESHOLD_MS
                ) {
                    clearAllSubtitles()
                    _connectionState.value = TvConnectionState.LISTENING
                }

                // 2. Expire individual group subtitles whose display TTL passed (sticky Long.MAX_VALUE stays until changed/cleared)
                val current = _activeSubtitles.value
                if (current.isNotEmpty()) {
                    val filtered = current.filter { (group, sub) ->
                        val effectiveExpiry = effectiveExpiryByGroup[group] ?: sub.expiresAtMs
                        effectiveExpiry > now
                    }
                    if (filtered.size != current.size) {
                        current.keys.filterNot { it in filtered }.forEach { effectiveExpiryByGroup.remove(it) }
                        _activeSubtitles.value = filtered
                    }
                }
            }
        }
    }

    fun checkWatchdogNow(nowMs: Long = System.currentTimeMillis()): Boolean {
        val lastHb = _lastHeartbeatMs.value
        if (lastHb > 0 && (nowMs - lastHb) > STALE_DISCONNECT_THRESHOLD_MS) {
            clearAllSubtitles()
            _connectionState.value = TvConnectionState.STALE_CLEARED
            return true
        }
        return false
    }

    fun updateGroupConfig(
        group: TvGroupType,
        persist: Boolean = true,
        isLocalUserEdit: Boolean = true,
        transform: (TvGroupStyleConfig) -> TvGroupStyleConfig
    ) {
        val updated = _groupConfigs.value.toMutableMap()
        val current = updated[group] ?: TvGroupStyleConfig.defaultFor(group)
        updated[group] = transform(current)
        _groupConfigs.value = updated
        if (persist) {
            prefsStore?.saveAllGroupConfigs(updated)
            if (isLocalUserEdit) {
                prefsStore?.setHasLocalStyleCustomization(true)
            }
        }
    }

    fun saveAllConfigs(markLocalCustomization: Boolean = true): Boolean {
        val store = prefsStore ?: return false
        store.saveAllGroupConfigs(_groupConfigs.value)
        if (markLocalCustomization) {
            store.setHasLocalStyleCustomization(true)
        }
        return true
    }

    fun resetGroup(group: TvGroupType) {
        val updated = _groupConfigs.value.toMutableMap()
        updated[group] = TvGroupStyleConfig.defaultFor(group)
        _groupConfigs.value = updated
        prefsStore?.saveAllGroupConfigs(updated)
    }

    fun resetAllGroups() {
        val def = TvGroupType.entries.associateWith { TvGroupStyleConfig.defaultFor(it) }
        _groupConfigs.value = def
        prefsStore?.saveAllGroupConfigs(def)
        prefsStore?.setHasLocalStyleCustomization(false)
    }

    fun applyLayoutPreset(preset: TvLayoutPreset) {
        val next = preset.buildConfigs(_groupConfigs.value)
        _groupConfigs.value = next
        prefsStore?.saveAllGroupConfigs(next)
        prefsStore?.setHasLocalStyleCustomization(true)
    }

    fun recordHeartbeat(nowMs: Long = System.currentTimeMillis()): JSONObject {
        _lastHeartbeatMs.value = nowMs
        _connectionState.value = TvConnectionState.CONNECTED
        return JSONObject().apply {
            put("ok", true)
            put("protocolVersion", 1)
            put("timestamp", nowMs)
            put("activeGroups", JSONArray(_activeSubtitles.value.keys.map { it.id }))
        }
    }

    fun handleIncomingOverlay(
        group: TvGroupType,
        text: String,
        sequence: Long,
        ttlMs: Long?,
        isTest: Boolean = false,
        nowMs: Long = System.currentTimeMillis()
    ): JSONObject {
        _lastHeartbeatMs.value = nowMs
        _connectionState.value = TvConnectionState.CONNECTED

        val prevSeq = lastSequenceByGroup[group] ?: -1L
        if (sequence > 0 && sequence <= prevSeq) {
            return JSONObject().apply {
                put("ok", false)
                put("ignored", true)
                put("reason", "stale_sequence")
                put("lastSequence", prevSeq)
                put("receivedSequence", sequence)
            }
        }
        if (sequence > 0) {
            lastSequenceByGroup[group] = sequence
        }

        val cleanText = text.trim()
        if (cleanText.isEmpty()) {
            clearGroup(group)
            return JSONObject().apply {
                put("ok", true)
                put("cleared", true)
                put("group", group.id)
            }
        }

        val groupCfg = _groupConfigs.value[group] ?: TvGroupStyleConfig.defaultFor(group)
        if (!groupCfg.enabled && !isTest) {
            return JSONObject().apply {
                put("ok", true)
                put("ignored", true)
                put("reason", "group_disabled")
                put("group", group.id)
            }
        }

        if (!_isOverlayServiceRunning.value && (prefsStore?.isAutoOverlayEnabled() != false || isTest)) {
            onLaunchRequested?.invoke()
        }

        val existing = _activeSubtitles.value[group]
        val incomingHash = TvSubtitleRenderCache.computeContentHash(cleanText)
        val isSticky = ttlMs != null && ttlMs <= 0L
        val expiresAtMs = if (isSticky) {
            Long.MAX_VALUE
        } else {
            val effectiveDurationMs = (ttlMs ?: groupCfg.displayDurationMs).coerceIn(200L, 45_000L)
            nowMs + effectiveDurationMs
        }

        // If identical underlying text content is already shown on TV, renew internal expiry
        // without mutating activeSubtitles StateFlow so the overlay stays rock-solid with zero flicker.
        val existingHash = existing?.contentHash?.ifBlank { TvSubtitleRenderCache.computeContentHash(existing.text) }
        if (existing != null && existingHash == incomingHash && !isTest) {
            effectiveExpiryByGroup[group] = expiresAtMs
            return JSONObject().apply {
                put("ok", true)
                put("group", group.id)
                put("sequence", sequence)
                put("unchanged", true)
                put("cached", true)
                put("contentHash", incomingHash)
                put("expiresAtMs", expiresAtMs)
            }
        }

        val item = TvGroupSubtitleState(
            group = group,
            text = cleanText,
            sequence = sequence,
            timestampMs = nowMs,
            expiresAtMs = expiresAtMs,
            isTest = isTest,
            contentHash = incomingHash
        )

        effectiveExpiryByGroup[group] = expiresAtMs
        val nextMap = _activeSubtitles.value.toMutableMap()
        nextMap[group] = item
        _activeSubtitles.value = nextMap
        _receivedCount.value += 1

        return JSONObject().apply {
            put("ok", true)
            put("group", group.id)
            put("sequence", sequence)
            put("contentHash", incomingHash)
            put("expiresAtMs", item.expiresAtMs)
        }
    }

    fun getEffectiveExpiryMs(group: TvGroupType): Long? =
        effectiveExpiryByGroup[group] ?: _activeSubtitles.value[group]?.expiresAtMs

    fun clearGroup(group: TvGroupType) {
        effectiveExpiryByGroup.remove(group)
        val nextMap = _activeSubtitles.value.toMutableMap()
        if (nextMap.remove(group) != null) {
            _activeSubtitles.value = nextMap
        }
    }

    fun clearAllSubtitles() {
        effectiveExpiryByGroup.clear()
        _activeSubtitles.value = emptyMap()
    }

    fun post45SecondTest(group: TvGroupType = TvGroupType.SUBTITLE) {
        val sample = when (group) {
            TvGroupType.SUBTITLE -> "تست زیرنویس ۴۵ ثانیه‌ای: این متن برای کالیبراسیون فونت، رنگ و محل قرارگیری کادر زیرنویس نمایش داده می‌شود."
            TvGroupType.GUIDE -> "تست کادر راهنما: کلید X را برای برداشتن مهمات نگه دارید."
            TvGroupType.OBJECTIVE -> "تست کادر هدف: به برج مراقبت شمالی نفوذ کنید."
            TvGroupType.FREE -> "تست کادر آزاد: کادر شناور مستقل فعال است."
        }
        val nextSeq = (lastSequenceByGroup[group] ?: 0L) + 1L
        handleIncomingOverlay(
            group = group,
            text = sample,
            sequence = nextSeq,
            ttlMs = 45_000L,
            isTest = true
        )
    }

    fun applyRemoteSettings(json: JSONObject): JSONObject {
        return try {
            val appliedGroups = mutableListOf<String>()
            var preservedLocalStyles = false
            if (json.has("themePreset")) {
                setThemePreset(TvThemePreset.fromId(json.optString("themePreset")))
            }
            val preserveLocalRequested = json.optBoolean("preserveTvLocalStyles", false)
            val applyProfileLayout = json.optBoolean("applyProfileLayout", false)
            val shouldSkipGroupOverwrite = !applyProfileLayout &&
                preserveLocalRequested &&
                (prefsStore?.hasLocalStyleCustomization() == true)

            if (shouldSkipGroupOverwrite) {
                preservedLocalStyles = true
            } else if (json.has("groups")) {
                val arr = json.getJSONArray("groups")
                for (i in 0 until arr.length()) {
                    val obj = arr.getJSONObject(i)
                    val g = TvGroupType.fromId(obj.optString("group"))
                    val cfg = TvGroupStyleConfig.fromJson(obj, _groupConfigs.value[g])
                    updateGroupConfig(cfg.group, persist = false, isLocalUserEdit = false) { cfg }
                    appliedGroups.add(cfg.group.id)
                }
            } else if (json.has("group")) {
                val g = TvGroupType.fromId(json.optString("group"))
                val cfg = TvGroupStyleConfig.fromJson(json, _groupConfigs.value[g])
                updateGroupConfig(cfg.group, persist = false, isLocalUserEdit = false) { cfg }
                appliedGroups.add(cfg.group.id)
            }
            if (appliedGroups.isNotEmpty()) {
                saveAllConfigs(markLocalCustomization = false)
            }
            JSONObject().apply {
                put("ok", true)
                put("themePreset", _themePreset.value.id)
                put("appliedGroups", JSONArray(appliedGroups))
                put("preservedLocalStyles", preservedLocalStyles)
                put("profileLayoutApplied", applyProfileLayout)
            }
        } catch (e: Exception) {
            JSONObject().apply {
                put("ok", false)
                put("error", e.message ?: "invalid_settings")
            }
        }
    }

    fun resetStateForTest() {
        prefsStore?.setHasLocalStyleCustomization(false)
        prefsStore = null
        lastSequenceByGroup.clear()
        effectiveExpiryByGroup.clear()
        _activeSubtitles.value = emptyMap()
        _receivedCount.value = 0
        _lastHeartbeatMs.value = 0L
        _connectionState.value = TvConnectionState.STANDBY
        _isOverlayServiceRunning.value = false
        _overlayStatusMessage.value = null
        _themePreset.value = TvThemePreset.XBOX_NEON
        _groupConfigs.value = TvGroupType.entries.associateWith { TvGroupStyleConfig.defaultFor(it) }
    }

    fun stopServer() {
        watchdogJob?.cancel()
        TvHttpServer.stop()
        _connectionState.value = TvConnectionState.STANDBY
    }
}
