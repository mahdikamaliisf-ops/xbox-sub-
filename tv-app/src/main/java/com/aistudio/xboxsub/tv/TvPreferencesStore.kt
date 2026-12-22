package com.aistudio.xboxsub.tv

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

class TvPreferencesStore(context: Context) {

    private val prefs = context.applicationContext.getSharedPreferences(
        "xboxsub_tv_prefs",
        Context.MODE_PRIVATE
    )

    @Volatile private var cachedAutoOverlay: Boolean? = null
    @Volatile private var cachedWakeLock: Boolean? = null
    @Volatile private var cachedLocalStyleLock: Boolean? = null
    @Volatile private var cachedThemePreset: TvThemePreset? = null

    fun isWizardCompleted(): Boolean = prefs.getBoolean(KEY_WIZARD_DONE, false)

    fun setWizardCompleted(done: Boolean) {
        prefs.edit().putBoolean(KEY_WIZARD_DONE, done).apply()
    }

    fun getListeningPort(): Int = prefs.getInt(KEY_PORT, DEFAULT_HTTP_PORT)

    fun setListeningPort(port: Int) {
        prefs.edit().putInt(KEY_PORT, port.coerceIn(1024, 65535)).apply()
    }

    fun isWakeLockPreferred(): Boolean =
        cachedWakeLock ?: prefs.getBoolean(KEY_WAKELOCK, true).also { cachedWakeLock = it }

    fun setWakeLockPreferred(enabled: Boolean) {
        cachedWakeLock = enabled
        prefs.edit().putBoolean(KEY_WAKELOCK, enabled).apply()
    }

    fun isAutoOverlayEnabled(): Boolean =
        cachedAutoOverlay ?: prefs.getBoolean(KEY_AUTO_OVERLAY, true).also { cachedAutoOverlay = it }

    fun setAutoOverlayEnabled(enabled: Boolean) {
        cachedAutoOverlay = enabled
        prefs.edit().putBoolean(KEY_AUTO_OVERLAY, enabled).apply()
    }

    fun getThemePreset(): TvThemePreset =
        cachedThemePreset ?: TvThemePreset.fromId(
            prefs.getString(KEY_THEME_PRESET, TvThemePreset.XBOX_NEON.id)
        ).also { cachedThemePreset = it }

    fun setThemePreset(preset: TvThemePreset) {
        cachedThemePreset = preset
        prefs.edit().putString(KEY_THEME_PRESET, preset.id).apply()
    }

    fun hasLocalStyleCustomization(): Boolean =
        cachedLocalStyleLock ?: prefs.getBoolean(KEY_LOCAL_STYLE_LOCK, false).also { cachedLocalStyleLock = it }

    fun setHasLocalStyleCustomization(customized: Boolean) {
        cachedLocalStyleLock = customized
        prefs.edit().putBoolean(KEY_LOCAL_STYLE_LOCK, customized).apply()
    }

    fun loadAllGroupConfigs(): Map<TvGroupType, TvGroupStyleConfig> {
        val raw = prefs.getString(KEY_GROUPS_JSON, null) ?: return defaultMap()
        return try {
            val root = JSONObject(raw)
            TvGroupType.entries.associateWith { group ->
                val obj = root.optJSONObject(group.id)
                if (obj != null) TvGroupStyleConfig.fromJson(obj)
                else TvGroupStyleConfig.defaultFor(group)
            }
        } catch (_: Exception) {
            defaultMap()
        }
    }

    fun saveAllGroupConfigs(configs: Map<TvGroupType, TvGroupStyleConfig>, markLocalCustomization: Boolean? = null) {
        val root = JSONObject()
        configs.forEach { (group, cfg) ->
            root.put(group.id, cfg.toJson())
        }
        val editor = prefs.edit().putString(KEY_GROUPS_JSON, root.toString())
        if (markLocalCustomization != null) {
            cachedLocalStyleLock = markLocalCustomization
            editor.putBoolean(KEY_LOCAL_STYLE_LOCK, markLocalCustomization)
        }
        editor.apply()
    }

    fun getActiveProfileId(): String? =
        prefs.getString(KEY_ACTIVE_PROFILE_ID, null)?.takeIf { it.isNotBlank() }

    fun setActiveProfileId(profileId: String?) {
        prefs.edit().apply {
            if (profileId.isNullOrBlank()) remove(KEY_ACTIVE_PROFILE_ID)
            else putString(KEY_ACTIVE_PROFILE_ID, profileId)
        }.apply()
    }

    fun loadGameProfiles(): List<TvGameProfile> {
        val builtIns = TvGameProfile.builtInProfiles()
        val raw = prefs.getString(KEY_PROFILES_JSON, null) ?: return builtIns
        return try {
            val arr = JSONArray(raw)
            val customList = mutableListOf<TvGameProfile>()
            val overriddenBuiltInIds = HashSet<String>()
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val profile = TvGameProfile.fromJson(obj) ?: continue
                if (profile.isBuiltIn) {
                    overriddenBuiltInIds.add(profile.id)
                }
                customList.add(profile)
            }
            val missingBuiltIns = builtIns.filter { it.id !in overriddenBuiltInIds }
            customList.filter { !it.isBuiltIn } + customList.filter { it.isBuiltIn } + missingBuiltIns
        } catch (_: Exception) {
            builtIns
        }
    }

    fun saveGameProfiles(profiles: List<TvGameProfile>, activeProfileId: String? = null) {
        val arr = JSONArray()
        profiles.forEach { p -> arr.put(p.toJson()) }
        val editor = prefs.edit().putString(KEY_PROFILES_JSON, arr.toString())
        if (activeProfileId != null) {
            if (activeProfileId.isBlank()) editor.remove(KEY_ACTIVE_PROFILE_ID)
            else editor.putString(KEY_ACTIVE_PROFILE_ID, activeProfileId)
        }
        editor.apply()
    }

    fun resetGroup(group: TvGroupType): Map<TvGroupType, TvGroupStyleConfig> {
        val current = loadAllGroupConfigs().toMutableMap()
        current[group] = TvGroupStyleConfig.defaultFor(group)
        saveAllGroupConfigs(current)
        return current
    }

    fun resetAll(): Map<TvGroupType, TvGroupStyleConfig> {
        val def = defaultMap()
        saveAllGroupConfigs(def, markLocalCustomization = false)
        return def
    }

    private fun defaultMap(): Map<TvGroupType, TvGroupStyleConfig> =
        TvGroupType.entries.associateWith { TvGroupStyleConfig.defaultFor(it) }

    companion object {
        const val DEFAULT_HTTP_PORT = 18088
        private const val KEY_WIZARD_DONE = "wizard_completed"
        private const val KEY_PORT = "http_port"
        private const val KEY_WAKELOCK = "wakelock_preferred"
        private const val KEY_AUTO_OVERLAY = "auto_overlay_enabled"
        private const val KEY_THEME_PRESET = "theme_preset"
        private const val KEY_GROUPS_JSON = "group_configs_json"
        private const val KEY_LOCAL_STYLE_LOCK = "local_style_customized"
        private const val KEY_PROFILES_JSON = "tv_game_profiles_json"
        private const val KEY_ACTIVE_PROFILE_ID = "active_tv_profile_id"
    }
}

