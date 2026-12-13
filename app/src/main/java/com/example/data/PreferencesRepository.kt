package com.example.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.model.AppFontChoice
import com.example.model.AppSettingsState
import com.example.model.GameZoneProfile
import com.example.model.TranslationEngineType
import com.example.model.TtsEngineMode
import com.example.model.TtsQueueMode
import com.example.model.VoiceGender
import com.example.model.XboxThemePreset
import com.example.model.ZoneConfig
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import org.json.JSONArray

private val Context.xboxSubDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "xboxsub_settings"
)

class PreferencesRepository(private val context: Context) {

    private object Keys {
        val SOURCE_LANG = stringPreferencesKey("source_lang")
        val TARGET_LANG = stringPreferencesKey("target_lang")
        val TRANSLATION_ENGINE = stringPreferencesKey("translation_engine")
        val USER_API_KEY = stringPreferencesKey("user_api_key")
        val USER_API_ENDPOINT = stringPreferencesKey("user_api_endpoint")
        val USER_API_MODEL = stringPreferencesKey("user_api_model")
        val OFFLINE_PACK_URL = stringPreferencesKey("offline_pack_url")
        val GAMING_GLOSSARY_ENABLED = booleanPreferencesKey("gaming_glossary_enabled")
        val PRESERVE_NAMES = booleanPreferencesKey("preserve_names")
        val OCR_ENABLED = booleanPreferencesKey("ocr_enabled")
        val OCR_SCAN_INTERVAL_MS = longPreferencesKey("ocr_scan_interval_ms")
        val WHITE_SUBTITLE_BOOST = booleanPreferencesKey("white_subtitle_boost_enabled")
        val TRANSLATION_DELAY_MS = longPreferencesKey("translation_delay_ms")
        val TRANSIENT_HOLD_MS = longPreferencesKey("transient_hold_ms")
        val TTS_ENABLED = booleanPreferencesKey("tts_enabled")
        val VOICE_GENDER = stringPreferencesKey("voice_gender")
        val AUTO_CHARACTER_VOICE = booleanPreferencesKey("auto_character_voice_enabled")
        val TTS_ENGINE_MODE = stringPreferencesKey("tts_engine_mode_v2")
        val TTS_QUEUE_MODE = stringPreferencesKey("tts_queue_mode")
        val TTS_SPEED = floatPreferencesKey("tts_speed")
        val VOICE_SERVER_BASE_URL = stringPreferencesKey("voice_server_base_url")
        val MALE_VOICE_URL = stringPreferencesKey("male_voice_url")
        val FEMALE_VOICE_URL = stringPreferencesKey("female_voice_url")
        val SHOW_ON_PHONE = booleanPreferencesKey("show_on_phone")
        val PHONE_FONT = stringPreferencesKey("phone_font")
        val PHONE_FONT_SIZE = floatPreferencesKey("phone_font_size")
        val PHONE_TEXT_COLOR = longPreferencesKey("phone_text_color")
        val PHONE_BG_COLOR = longPreferencesKey("phone_bg_color")
        val PHONE_BG_OPACITY = floatPreferencesKey("phone_bg_opacity")
        val PHONE_X = floatPreferencesKey("phone_x")
        val PHONE_Y = floatPreferencesKey("phone_y")
        val SELECTED_THEME = stringPreferencesKey("selected_theme")
        val TV_AUTO_CONNECT = booleanPreferencesKey("tv_auto_connect")
        val TV_IP = stringPreferencesKey("tv_ip")
        val TV_HTTP_PORT = intPreferencesKey("tv_http_port")
        val TV_ADB_PORT = intPreferencesKey("tv_adb_port")
        val SAVE_RAW_HISTORY = booleanPreferencesKey("save_raw_history")
        val CURRENT_GAME_TITLE = stringPreferencesKey("current_game_title")
        val ACTIVE_GAME_PROFILE_ID = stringPreferencesKey("active_game_profile_id")
        val AUTO_DETECT_GAME = booleanPreferencesKey("auto_detect_game_enabled")
        val AUTO_LEARN_ENABLED = booleanPreferencesKey("auto_learn_enabled")
        val REMOTE_PACK_CATALOG_URL = stringPreferencesKey("remote_pack_catalog_url")
        val REMEMBER_LAST_TAB = booleanPreferencesKey("remember_last_tab")
        val LAST_SELECTED_TAB = intPreferencesKey("last_selected_tab")
        val ZONES_JSON = stringPreferencesKey("zones_json")
        val GAME_PROFILES_JSON = stringPreferencesKey("game_profiles_json")
    }

    val settingsFlow: Flow<AppSettingsState> = context.xboxSubDataStore.data.map { prefs ->
        AppSettingsState(
            sourceLanguage = prefs[Keys.SOURCE_LANG] ?: "English",
            targetLanguage = prefs[Keys.TARGET_LANG] ?: "Persian",
            translationEngine = TranslationEngineType.fromId(prefs[Keys.TRANSLATION_ENGINE]),
            userApiKey = prefs[Keys.USER_API_KEY] ?: "",
            userApiEndpoint = prefs[Keys.USER_API_ENDPOINT] ?: "https://api.openai.com/v1/chat/completions",
            userApiModel = prefs[Keys.USER_API_MODEL] ?: "gpt-4o-mini",
            offlinePackModelUrl = prefs[Keys.OFFLINE_PACK_URL] ?: "",
            isGamingGlossaryEnabled = prefs[Keys.GAMING_GLOSSARY_ENABLED] ?: true,
            preserveCharacterAndLocationNames = prefs[Keys.PRESERVE_NAMES] ?: true,
            ocrEnabled = prefs[Keys.OCR_ENABLED] ?: true,
            ocrScanIntervalMs = prefs[Keys.OCR_SCAN_INTERVAL_MS] ?: 55L,
            whiteSubtitleBoostEnabled = prefs[Keys.WHITE_SUBTITLE_BOOST] ?: true,
            translationDelayMs = prefs[Keys.TRANSLATION_DELAY_MS] ?: 0L,
            transientHoldDurationMs = prefs[Keys.TRANSIENT_HOLD_MS] ?: 2600L,
            ttsEnabled = prefs[Keys.TTS_ENABLED] ?: false,
            voiceGender = VoiceGender.fromId(prefs[Keys.VOICE_GENDER]),
            autoCharacterVoiceEnabled = prefs[Keys.AUTO_CHARACTER_VOICE] ?: true,
            ttsEngineMode = prefs[Keys.TTS_ENGINE_MODE]?.let { TtsEngineMode.fromId(it) } ?: TtsEngineMode.ONLINE_HYBRID_FEEL,
            ttsQueueMode = TtsQueueMode.fromId(prefs[Keys.TTS_QUEUE_MODE]),
            ttsSpeechSpeed = prefs[Keys.TTS_SPEED] ?: 1.0f,
            voiceServerBaseUrl = prefs[Keys.VOICE_SERVER_BASE_URL]
                ?.trim()
                ?.takeIf { it.isNotEmpty() && !it.contains("rhasspy/piper-voices", ignoreCase = true) }
                ?: AppSettingsState.DEFAULT_VOICE_SERVER_URL,
            maleVoiceModelUrl = prefs[Keys.MALE_VOICE_URL] ?: "",
            femaleVoiceModelUrl = prefs[Keys.FEMALE_VOICE_URL] ?: "",
            showTranslationOnPhone = prefs[Keys.SHOW_ON_PHONE] ?: true,
            phoneBoxFont = AppFontChoice.fromId(prefs[Keys.PHONE_FONT]),
            phoneBoxFontSizeSp = prefs[Keys.PHONE_FONT_SIZE] ?: 16f,
            phoneBoxTextColorHex = prefs[Keys.PHONE_TEXT_COLOR] ?: 0xFFFFD600L,
            phoneBoxBgColorHex = prefs[Keys.PHONE_BG_COLOR] ?: 0xFF06090EL,
            phoneBoxBgOpacity = prefs[Keys.PHONE_BG_OPACITY] ?: 0.85f,
            phoneBoxXPercent = prefs[Keys.PHONE_X] ?: 0.06f,
            phoneBoxYPercent = prefs[Keys.PHONE_Y] ?: 0.56f,
            selectedTheme = XboxThemePreset.fromId(prefs[Keys.SELECTED_THEME]),
            tvAutoConnectEnabled = prefs[Keys.TV_AUTO_CONNECT] ?: true,
            tvIpAddress = prefs[Keys.TV_IP] ?: "",
            tvHttpPort = prefs[Keys.TV_HTTP_PORT] ?: 18088,
            tvAdbPort = prefs[Keys.TV_ADB_PORT] ?: 5555,
            saveRawTextInHistory = prefs[Keys.SAVE_RAW_HISTORY] ?: false,
            currentGameTitle = prefs[Keys.CURRENT_GAME_TITLE] ?: "بازی عمومی",
            activeGameProfileId = prefs[Keys.ACTIVE_GAME_PROFILE_ID] ?: GameZoneProfile.ID_STANDARD,
            autoDetectGameEnabled = prefs[Keys.AUTO_DETECT_GAME] ?: true,
            autoLearnEnabled = prefs[Keys.AUTO_LEARN_ENABLED] ?: true,
            remotePackCatalogUrl = prefs[Keys.REMOTE_PACK_CATALOG_URL] ?: "",
            rememberLastTab = prefs[Keys.REMEMBER_LAST_TAB] ?: true,
            lastSelectedTab = prefs[Keys.LAST_SELECTED_TAB] ?: 0
        )
    }

    val zonesFlow: Flow<List<ZoneConfig>> = context.xboxSubDataStore.data.map { prefs ->
        val raw = prefs[Keys.ZONES_JSON]
        if (raw.isNullOrBlank()) {
            ZoneConfig.defaults()
        } else {
            try {
                ZoneConfig.fromJsonArray(raw)
            } catch (_: Exception) {
                ZoneConfig.defaults()
            }
        }
    }

    val gameProfilesFlow: Flow<List<GameZoneProfile>> = context.xboxSubDataStore.data.map { prefs ->
        val raw = prefs[Keys.GAME_PROFILES_JSON]
        if (raw.isNullOrBlank()) {
            GameZoneProfile.builtInPresets()
        } else {
            runCatching { GameZoneProfile.fromJsonArray(raw) }
                .getOrDefault(GameZoneProfile.builtInPresets())
        }
    }

    suspend fun saveSettings(state: AppSettingsState) {
        context.xboxSubDataStore.edit { prefs ->
            prefs[Keys.SOURCE_LANG] = state.sourceLanguage
            prefs[Keys.TARGET_LANG] = state.targetLanguage
            prefs[Keys.TRANSLATION_ENGINE] = state.translationEngine.id
            prefs[Keys.USER_API_KEY] = state.userApiKey
            prefs[Keys.USER_API_ENDPOINT] = state.userApiEndpoint
            prefs[Keys.USER_API_MODEL] = state.userApiModel
            prefs[Keys.OFFLINE_PACK_URL] = state.offlinePackModelUrl
            prefs[Keys.GAMING_GLOSSARY_ENABLED] = state.isGamingGlossaryEnabled
            prefs[Keys.PRESERVE_NAMES] = state.preserveCharacterAndLocationNames
            prefs[Keys.OCR_ENABLED] = state.ocrEnabled
            prefs[Keys.OCR_SCAN_INTERVAL_MS] = state.ocrScanIntervalMs
            prefs[Keys.WHITE_SUBTITLE_BOOST] = state.whiteSubtitleBoostEnabled
            prefs[Keys.TRANSLATION_DELAY_MS] = state.translationDelayMs
            prefs[Keys.TRANSIENT_HOLD_MS] = state.transientHoldDurationMs
            prefs[Keys.TTS_ENABLED] = state.ttsEnabled
            prefs[Keys.VOICE_GENDER] = state.voiceGender.id
            prefs[Keys.AUTO_CHARACTER_VOICE] = state.autoCharacterVoiceEnabled
            prefs[Keys.TTS_ENGINE_MODE] = state.ttsEngineMode.id
            prefs[Keys.TTS_QUEUE_MODE] = state.ttsQueueMode.id
            prefs[Keys.TTS_SPEED] = state.ttsSpeechSpeed
            prefs[Keys.VOICE_SERVER_BASE_URL] = state.voiceServerBaseUrl
            prefs[Keys.MALE_VOICE_URL] = state.maleVoiceModelUrl
            prefs[Keys.FEMALE_VOICE_URL] = state.femaleVoiceModelUrl
            prefs[Keys.SHOW_ON_PHONE] = state.showTranslationOnPhone
            prefs[Keys.PHONE_FONT] = state.phoneBoxFont.id
            prefs[Keys.PHONE_FONT_SIZE] = state.phoneBoxFontSizeSp
            prefs[Keys.PHONE_TEXT_COLOR] = state.phoneBoxTextColorHex
            prefs[Keys.PHONE_BG_COLOR] = state.phoneBoxBgColorHex
            prefs[Keys.PHONE_BG_OPACITY] = state.phoneBoxBgOpacity
            prefs[Keys.PHONE_X] = state.phoneBoxXPercent
            prefs[Keys.PHONE_Y] = state.phoneBoxYPercent
            prefs[Keys.SELECTED_THEME] = state.selectedTheme.id
            prefs[Keys.TV_AUTO_CONNECT] = state.tvAutoConnectEnabled
            prefs[Keys.TV_IP] = state.tvIpAddress
            prefs[Keys.TV_HTTP_PORT] = state.tvHttpPort
            prefs[Keys.TV_ADB_PORT] = state.tvAdbPort
            prefs[Keys.SAVE_RAW_HISTORY] = state.saveRawTextInHistory
            prefs[Keys.CURRENT_GAME_TITLE] = state.currentGameTitle
            prefs[Keys.ACTIVE_GAME_PROFILE_ID] = state.activeGameProfileId
            prefs[Keys.AUTO_DETECT_GAME] = state.autoDetectGameEnabled
            prefs[Keys.AUTO_LEARN_ENABLED] = state.autoLearnEnabled
            prefs[Keys.REMOTE_PACK_CATALOG_URL] = state.remotePackCatalogUrl
            prefs[Keys.REMEMBER_LAST_TAB] = state.rememberLastTab
            prefs[Keys.LAST_SELECTED_TAB] = state.lastSelectedTab
        }
    }

    suspend fun saveLastTab(tabIndex: Int) {
        context.xboxSubDataStore.edit { prefs ->
            prefs[Keys.LAST_SELECTED_TAB] = tabIndex
        }
    }

    suspend fun saveZones(zones: List<ZoneConfig>) {
        val arr = JSONArray()
        zones.forEach { arr.put(it.toJson()) }
        context.xboxSubDataStore.edit { prefs ->
            prefs[Keys.ZONES_JSON] = arr.toString()
        }
    }

    suspend fun saveGameProfiles(profiles: List<GameZoneProfile>) {
        context.xboxSubDataStore.edit { prefs ->
            prefs[Keys.GAME_PROFILES_JSON] = GameZoneProfile.toJsonArray(profiles)
        }
    }
}
