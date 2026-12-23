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
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap

object TvReceiverManager {
    private const val STALE_DISCONNECT_THRESHOLD_MS = 25_000L

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var watchdogJob: Job? = null
    private var persistJob: Job? = null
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

    private val _gameProfiles = MutableStateFlow<List<TvGameProfile>>(TvGameProfile.builtInProfiles())
    val gameProfiles: StateFlow<List<TvGameProfile>> = _gameProfiles.asStateFlow()

    private val _activeProfileId = MutableStateFlow<String?>(null)
    val activeProfileId: StateFlow<String?> = _activeProfileId.asStateFlow()

    private val lastSequenceByGroup = ConcurrentHashMap<TvGroupType, Long>()
    private val effectiveExpiryByGroup = ConcurrentHashMap<TvGroupType, Long>()

    var onLaunchRequested: (() -> Unit)? = null
    var onForceOverlayStartRequested: (() -> Unit)? = null
    var onOverlayStopRequested: (() -> Unit)? = null

    @Synchronized
    fun initStore(context: Context) {
        if (prefsStore == null) {
            val store = TvPreferencesStore(context.applicationContext)
            prefsStore = store
            _groupConfigs.value = store.loadAllGroupConfigs()
            _themePreset.value = store.getThemePreset()
            val loadedProfiles = store.loadGameProfiles()
            _gameProfiles.value = loadedProfiles
            val savedActive = store.getActiveProfileId()
            _activeProfileId.value = savedActive?.takeIf { id -> loadedProfiles.any { it.id == id } }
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

    internal fun computeWatchdogDelayMs(
        nowMs: Long,
        activeSubtitles: Map<TvGroupType, TvGroupSubtitleState>,
        connectionState: TvConnectionState,
        lastHeartbeatMs: Long
    ): Long {
        if (activeSubtitles.isEmpty() && connectionState != TvConnectionState.CONNECTED) {
            return 10_000L
        }
        var nextWakeMs = 10_000L
        for ((group, sub) in activeSubtitles) {
            val eff = effectiveExpiryByGroup[group] ?: sub.expiresAtMs
            if (eff < Long.MAX_VALUE) {
                val remaining = (eff - nowMs).coerceAtLeast(250L)
                if (remaining < nextWakeMs) nextWakeMs = remaining
            }
        }
        if (lastHeartbeatMs > 0L && connectionState == TvConnectionState.CONNECTED) {
            val hbRemaining = (STALE_DISCONNECT_THRESHOLD_MS - (nowMs - lastHeartbeatMs)).coerceAtLeast(500L)
            if (hbRemaining < nextWakeMs) nextWakeMs = hbRemaining
        }
        return nextWakeMs.coerceIn(250L, 10_000L)
    }

    private fun startWatchdog() {
        if (watchdogJob?.isActive == true) return
        watchdogJob = scope.launch {
            while (isActive) {
                val waitMs = computeWatchdogDelayMs(
                    nowMs = System.currentTimeMillis(),
                    activeSubtitles = _activeSubtitles.value,
                    connectionState = _connectionState.value,
                    lastHeartbeatMs = _lastHeartbeatMs.value
                )
                delay(waitMs)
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
                val expiredKeys = mutableListOf<TvGroupType>()
                _activeSubtitles.update { current ->
                    if (current.isEmpty()) return@update current
                    val filtered = current.filter { (group, sub) ->
                        val effectiveExpiry = effectiveExpiryByGroup[group] ?: sub.expiresAtMs
                        val keep = effectiveExpiry > now
                        if (!keep) expiredKeys.add(group)
                        keep
                    }
                    if (filtered.size == current.size) current else filtered
                }
                expiredKeys.forEach { group ->
                    val currentSub = _activeSubtitles.value[group]
                    if (currentSub == null) {
                        effectiveExpiryByGroup.remove(group)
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
        debouncePersist: Boolean = false,
        isLocalUserEdit: Boolean = true,
        transform: (TvGroupStyleConfig) -> TvGroupStyleConfig
    ) {
        val updated = _groupConfigs.value.toMutableMap()
        val current = updated[group] ?: TvGroupStyleConfig.defaultFor(group)
        updated[group] = transform(current)
        _groupConfigs.value = updated
        if (debouncePersist) {
            scheduleDebouncedSave(updated, markLocalCustomization = isLocalUserEdit)
        } else if (persist) {
            persistJob?.cancel()
            prefsStore?.saveAllGroupConfigs(updated, markLocalCustomization = if (isLocalUserEdit) true else null)
        }
    }

    private fun scheduleDebouncedSave(
        snapshot: Map<TvGroupType, TvGroupStyleConfig>,
        markLocalCustomization: Boolean
    ) {
        persistJob?.cancel()
        persistJob = scope.launch {
            delay(180L)
            prefsStore?.saveAllGroupConfigs(snapshot, markLocalCustomization = if (markLocalCustomization) true else null)
        }
    }

    fun saveAllConfigs(markLocalCustomization: Boolean = true): Boolean {
        persistJob?.cancel()
        val store = prefsStore ?: return false
        store.saveAllGroupConfigs(_groupConfigs.value, markLocalCustomization = if (markLocalCustomization) true else null)
        return true
    }

    fun resetGroup(group: TvGroupType) {
        persistJob?.cancel()
        val updated = _groupConfigs.value.toMutableMap()
        updated[group] = TvGroupStyleConfig.defaultFor(group)
        _groupConfigs.value = updated
        prefsStore?.saveAllGroupConfigs(updated)
    }

    fun resetAllGroups() {
        persistJob?.cancel()
        val def = TvGroupType.entries.associateWith { TvGroupStyleConfig.defaultFor(it) }
        _groupConfigs.value = def
        prefsStore?.saveAllGroupConfigs(def, markLocalCustomization = false)
    }

    fun applyLayoutPreset(preset: TvLayoutPreset) {
        persistJob?.cancel()
        val next = preset.buildConfigs(_groupConfigs.value)
        _groupConfigs.value = next
        prefsStore?.saveAllGroupConfigs(next, markLocalCustomization = true)
    }

    // --- Per-Game TV Profiles (Save / Restore / Update / Rename / Delete) ---

    fun getActiveProfile(): TvGameProfile? {
        val activeId = _activeProfileId.value ?: return null
        return _gameProfiles.value.firstOrNull { it.id == activeId }
    }

    fun saveCurrentAsProfile(
        name: String,
        note: String = "",
        pin: Boolean = false
    ): TvGameProfile? {
        val cleanName = name.trim()
        if (cleanName.isEmpty()) return null
        val id = "tv_prof_${System.currentTimeMillis()}_${cleanName.hashCode().ushr(16)}"
        val snapshot = _groupConfigs.value.mapValues { (_, cfg) -> cfg.copy() }
        val profile = TvGameProfile(
            id = id,
            name = cleanName,
            note = note.trim(),
            isBuiltIn = false,
            isPinned = pin,
            themePreset = _themePreset.value,
            groups = snapshot,
            updatedAtMs = System.currentTimeMillis()
        )
        val nextList = listOf(profile) + _gameProfiles.value
        _gameProfiles.value = nextList
        _activeProfileId.value = profile.id
        prefsStore?.saveGameProfiles(nextList, activeProfileId = profile.id)
        saveAllConfigs(markLocalCustomization = true)
        return profile
    }

    fun updateProfileWithCurrentSettings(profileId: String): TvGameProfile? {
        val currentList = _gameProfiles.value
        val existing = currentList.firstOrNull { it.id == profileId } ?: return null
        val snapshot = _groupConfigs.value.mapValues { (_, cfg) -> cfg.copy() }
        // If user updates a built-in profile, clone it into a custom profile or update in place?
        // Update in place preserves built-in IDs while allowing users to keep their favorite tuning per game;
        // built-in profiles stay marked as isBuiltIn=true so they cannot be accidentally deleted.
        val updated = existing.copy(
            themePreset = _themePreset.value,
            groups = snapshot,
            updatedAtMs = System.currentTimeMillis()
        )
        val nextList = currentList.map { if (it.id == profileId) updated else it }
        _gameProfiles.value = nextList
        _activeProfileId.value = updated.id
        prefsStore?.saveGameProfiles(nextList, activeProfileId = updated.id)
        saveAllConfigs(markLocalCustomization = true)
        return updated
    }

    fun applyProfile(profileId: String, includeTheme: Boolean = true): TvGameProfile? {
        val profile = _gameProfiles.value.firstOrNull { it.id == profileId } ?: return null
        persistJob?.cancel()
        val restored = TvGroupType.entries.associateWith { g ->
            profile.groups[g]?.copy() ?: TvGroupStyleConfig.defaultFor(g)
        }
        _groupConfigs.value = restored
        if (includeTheme) {
            _themePreset.value = profile.themePreset
            prefsStore?.setThemePreset(profile.themePreset)
        }
        _activeProfileId.value = profile.id
        prefsStore?.setActiveProfileId(profile.id)
        prefsStore?.saveAllGroupConfigs(restored, markLocalCustomization = true)
        return profile
    }

    fun restoreActiveProfile(): TvGameProfile? {
        val activeId = _activeProfileId.value ?: return null
        return applyProfile(activeId, includeTheme = true)
    }

    fun renameProfile(profileId: String, newName: String, newNote: String? = null): Boolean {
        val cleanName = newName.trim()
        if (cleanName.isEmpty()) return false
        val currentList = _gameProfiles.value
        val target = currentList.firstOrNull { it.id == profileId } ?: return false
        if (target.isBuiltIn) return false
        val nextList = currentList.map { p ->
            if (p.id == profileId) {
                p.copy(
                    name = cleanName,
                    note = newNote?.trim() ?: p.note,
                    updatedAtMs = System.currentTimeMillis()
                )
            } else p
        }
        _gameProfiles.value = nextList
        prefsStore?.saveGameProfiles(nextList)
        return true
    }

    fun deleteProfile(profileId: String): Boolean {
        val currentList = _gameProfiles.value
        val target = currentList.firstOrNull { it.id == profileId } ?: return false
        if (target.isBuiltIn) return false
        val nextList = currentList.filterNot { it.id == profileId }
        _gameProfiles.value = nextList
        val nextActive = if (_activeProfileId.value == profileId) null else _activeProfileId.value
        _activeProfileId.value = nextActive
        prefsStore?.saveGameProfiles(nextList, activeProfileId = nextActive ?: "")
        return true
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
        if (!isTest && sequence > 0 && sequence <= prevSeq) {
            return JSONObject().apply {
                put("ok", false)
                put("ignored", true)
                put("reason", "stale_sequence")
                put("lastSequence", prevSeq)
                put("receivedSequence", sequence)
            }
        }
        if (sequence > prevSeq && sequence > 0) {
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
        _activeSubtitles.update { current ->
            val nextMap = current.toMutableMap()
            nextMap[group] = item
            nextMap
        }
        _receivedCount.update { it + 1 }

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
        _activeSubtitles.update { current ->
            if (!current.containsKey(group)) current else current - group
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
        persistJob?.cancel()
        prefsStore?.setHasLocalStyleCustomization(false)
        prefsStore?.setActiveProfileId(null)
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
        _gameProfiles.value = TvGameProfile.builtInProfiles()
        _activeProfileId.value = null
        _groupConfigs.value = TvGroupType.entries.associateWith { TvGroupStyleConfig.defaultFor(it) }
    }

    fun stopServer() {
        watchdogJob?.cancel()
        TvHttpServer.stop()
        _connectionState.value = TvConnectionState.STANDBY
    }
}
