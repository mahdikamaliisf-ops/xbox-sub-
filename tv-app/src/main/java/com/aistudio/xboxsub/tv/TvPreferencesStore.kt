package com.aistudio.xboxsub.tv

import android.content.Context
import org.json.JSONObject

class TvPreferencesStore(context: Context) {

    private val prefs = context.applicationContext.getSharedPreferences(
        "xboxsub_tv_prefs",
        Context.MODE_PRIVATE
    )

    fun isWizardCompleted(): Boolean = prefs.getBoolean(KEY_WIZARD_DONE, false)

    fun setWizardCompleted(done: Boolean) {
        prefs.edit().putBoolean(KEY_WIZARD_DONE, done).apply()
    }

    fun getListeningPort(): Int = prefs.getInt(KEY_PORT, DEFAULT_HTTP_PORT)

    fun setListeningPort(port: Int) {
        prefs.edit().putInt(KEY_PORT, port.coerceIn(1024, 65535)).apply()
    }

    fun isWakeLockPreferred(): Boolean = prefs.getBoolean(KEY_WAKELOCK, true)

    fun setWakeLockPreferred(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_WAKELOCK, enabled).apply()
    }

    fun isAutoOverlayEnabled(): Boolean = prefs.getBoolean(KEY_AUTO_OVERLAY, true)

    fun setAutoOverlayEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_AUTO_OVERLAY, enabled).commit()
    }

    fun getThemePreset(): TvThemePreset =
        TvThemePreset.fromId(prefs.getString(KEY_THEME_PRESET, TvThemePreset.XBOX_NEON.id))

    fun setThemePreset(preset: TvThemePreset) {
        prefs.edit().putString(KEY_THEME_PRESET, preset.id).commit()
    }

    fun hasLocalStyleCustomization(): Boolean = prefs.getBoolean(KEY_LOCAL_STYLE_LOCK, false)

    fun setHasLocalStyleCustomization(customized: Boolean) {
        prefs.edit().putBoolean(KEY_LOCAL_STYLE_LOCK, customized).commit()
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

    fun saveAllGroupConfigs(configs: Map<TvGroupType, TvGroupStyleConfig>) {
        val root = JSONObject()
        configs.forEach { (group, cfg) ->
            root.put(group.id, cfg.toJson())
        }
        prefs.edit().putString(KEY_GROUPS_JSON, root.toString()).commit()
    }

    fun resetGroup(group: TvGroupType): Map<TvGroupType, TvGroupStyleConfig> {
        val current = loadAllGroupConfigs().toMutableMap()
        current[group] = TvGroupStyleConfig.defaultFor(group)
        saveAllGroupConfigs(current)
        return current
    }

    fun resetAll(): Map<TvGroupType, TvGroupStyleConfig> {
        val def = defaultMap()
        saveAllGroupConfigs(def)
        setHasLocalStyleCustomization(false)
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
    }
}
