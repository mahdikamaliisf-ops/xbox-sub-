package com.example.model

import org.json.JSONArray
import org.json.JSONObject

enum class CaptureMode(val titleFa: String, val subtitleFa: String) {
    CAMERA("دوربین گوشی", "خواندن متن زنده از تلویزیون یا مانیتور با فوکوس خودکار"),
    XBOX_REMOTE_PLAY("Xbox Remote Play", "اتصال مستقیم به پرتال رسمی Xbox.com/play با دکمه شناور"),
    PS_REMOTE_PLAY("PS Remote Play", "اجرای پرتال رسمی PlayStation یا برنامه PS Remote Play با دکمه شناور"),
    FREE_SCREEN_CAPTURE("انتخاب آزاد از صفحه", "ثبت تصویر صفحه اندروید (MediaProjection) روی هر بازی و مرورگر")
}

enum class ZoneGroup(val id: String, val titleFa: String, val defaultColorHex: Long) {
    SUBTITLE("SUBTITLE", "زیرنویس", 0xFF00D26A),
    GUIDE("GUIDE", "راهنما", 0xFF00E5FF),
    OBJECTIVE("OBJECTIVE", "هدف", 0xFFFFB300),
    FREE("FREE", "آزاد", 0xFFFF7043);

    companion object {
        fun fromId(raw: String?): ZoneGroup =
            entries.firstOrNull { it.id.equals(raw?.trim(), ignoreCase = true) } ?: SUBTITLE
    }
}

enum class DisplayDestination(val id: String, val titleFa: String) {
    BOTH("BOTH", "گوشی و تلویزیون"),
    TV_ONLY("TV_ONLY", "فقط تلویزیون"),
    PHONE_ONLY("PHONE_ONLY", "فقط گوشی");

    companion object {
        fun fromId(raw: String?): DisplayDestination =
            entries.firstOrNull { it.id.equals(raw?.trim(), ignoreCase = true) } ?: BOTH
    }
}

enum class AppFontChoice(val id: String, val titleFa: String) {
    VAZIRMATN("VAZIRMATN", "وزیرمتن (فارسی خوانا)"),
    SPACE_GROTESK("SPACE_GROTESK", "اسپیس گروتسک"),
    JETBRAINS_MONO("JETBRAINS_MONO", "جت‌برینز مونو"),
    SYSTEM("SYSTEM", "پیش‌فرض سیستم");

    companion object {
        fun fromId(raw: String?): AppFontChoice =
            entries.firstOrNull { it.id.equals(raw?.trim(), ignoreCase = true) } ?: VAZIRMATN
    }
}

enum class SourceLanguageOption(
    val id: String,
    val titleFa: String,
    val isoCode: String
) {
    ENGLISH("English", "انگلیسی", "en"),
    AUTO("Auto", "تشخیص خودکار", "auto"),
    JAPANESE("Japanese", "ژاپنی", "ja"),
    SPANISH("Spanish", "اسپانیایی", "es"),
    FRENCH("French", "فرانسوی", "fr"),
    GERMAN("German", "آلمانی", "de"),
    RUSSIAN("Russian", "روسی", "ru"),
    TURKISH("Turkish", "ترکی", "tr"),
    ARABIC("Arabic", "عربی", "ar");

    companion object {
        fun fromValue(raw: String?): SourceLanguageOption =
            entries.firstOrNull {
                it.id.equals(raw?.trim(), ignoreCase = true) ||
                    it.isoCode.equals(raw?.trim(), ignoreCase = true)
            } ?: ENGLISH
    }
}

enum class TargetLanguageOption(
    val id: String,
    val titleFa: String,
    val isoCode: String,
    val ttsLocaleTag: String,
    val isRtl: Boolean
) {
    PERSIAN("Persian", "فارسی", "fa", "fa-IR", true),
    ARABIC("Arabic", "عربی", "ar", "ar-SA", true),
    TURKISH("Turkish", "ترکی استانبولی", "tr", "tr-TR", false),
    ENGLISH("English", "انگلیسی", "en", "en-US", false),
    KURDISH("Kurdish", "کوردی سورانی", "ckb", "fa-IR", true),
    FRENCH("French", "فرانسوی", "fr", "fr-FR", false),
    GERMAN("German", "آلمانی", "de", "de-DE", false),
    SPANISH("Spanish", "اسپانیایی", "es", "es-ES", false),
    RUSSIAN("Russian", "روسی", "ru", "ru-RU", false);

    fun sampleTtsPhrase(): String = when (this) {
        PERSIAN -> "سلام گیمر! آماده شروع مأموریت جدید هستی؟"
        ARABIC -> "مرحباً أيها اللاعب! هل أنت مستعد للمهمة الجديدة؟"
        TURKISH -> "Merhaba oyuncu! Yeni göreve başlamaya hazır mısın?"
        ENGLISH -> "Hello gamer! Are you ready to start the new mission?"
        KURDISH -> "سڵاو یاریزان! ئامادەیت بۆ دەستپێکردنی ئەرکی نوێ؟"
        FRENCH -> "Bonjour joueur ! Es-tu prêt pour la nouvelle mission ?"
        GERMAN -> "Hallo Spieler! Bist du bereit für die neue Mission?"
        SPANISH -> "¡Hola jugador! ¿Estás listo para la nueva misión?"
        RUSSIAN -> "Привет, игрок! Готов начать новую миссию?"
    }

    companion object {
        fun fromValue(raw: String?): TargetLanguageOption =
            entries.firstOrNull {
                it.id.equals(raw?.trim(), ignoreCase = true) ||
                    it.isoCode.equals(raw?.trim(), ignoreCase = true) ||
                    (raw?.trim().equals("farsi", ignoreCase = true) && it == PERSIAN)
            } ?: PERSIAN
    }
}

enum class SubtitleZone(
    val defaultGroup: ZoneGroup,
    val defX: Float,
    val defY: Float,
    val defW: Float,
    val defH: Float,
    val defActive: Boolean
) {
    ZONE_1(ZoneGroup.SUBTITLE, 0.08f, 0.72f, 0.84f, 0.18f, true),
    ZONE_2(ZoneGroup.GUIDE, 0.04f, 0.08f, 0.42f, 0.18f, false),
    ZONE_3(ZoneGroup.OBJECTIVE, 0.54f, 0.08f, 0.42f, 0.18f, false),
    ZONE_4(ZoneGroup.FREE, 0.18f, 0.42f, 0.64f, 0.18f, false)
}

data class ZoneConfig(
    val id: Int,
    val group: ZoneGroup,
    val isActive: Boolean,
    val xPercent: Float,
    val yPercent: Float,
    val widthPercent: Float,
    val heightPercent: Float,
    val fontChoice: AppFontChoice = AppFontChoice.VAZIRMATN,
    val fontSizeSp: Float = if (group == ZoneGroup.SUBTITLE) 18f else 14f,
    val textColorHex: Long = if (group == ZoneGroup.SUBTITLE) 0xFFFFD600 else 0xFFFFFFFF,
    val bgColorHex: Long = 0xFF06090E,
    val bgOpacity: Float = 0.80f,
    val hasBorder: Boolean = true,
    val hasShadow: Boolean = true,
    val displayLocationFa: String = if (group == ZoneGroup.SUBTITLE) "پایین کادر" else "بالای کادر",
    val ttsEnabled: Boolean = (group == ZoneGroup.SUBTITLE || group == ZoneGroup.FREE),
    val destination: DisplayDestination = DisplayDestination.BOTH,
    val lastOriginalText: String = "",
    val lastTranslatedText: String = ""
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("group", group.id)
        put("isActive", isActive)
        put("xPercent", xPercent.toDouble())
        put("yPercent", yPercent.toDouble())
        put("widthPercent", widthPercent.toDouble())
        put("heightPercent", heightPercent.toDouble())
        put("fontChoice", fontChoice.id)
        put("fontSizeSp", fontSizeSp.toDouble())
        put("textColorHex", textColorHex)
        put("bgColorHex", bgColorHex)
        put("bgOpacity", bgOpacity.toDouble())
        put("hasBorder", hasBorder)
        put("hasShadow", hasShadow)
        put("displayLocationFa", displayLocationFa)
        put("ttsEnabled", ttsEnabled)
        put("destination", destination.id)
    }

    companion object {
        fun defaults(): List<ZoneConfig> = SubtitleZone.entries.mapIndexed { idx, sz ->
            ZoneConfig(
                id = idx + 1,
                group = sz.defaultGroup,
                isActive = sz.defActive,
                xPercent = sz.defX,
                yPercent = sz.defY,
                widthPercent = sz.defW,
                heightPercent = sz.defH
            )
        }

        fun fromJsonArray(raw: String): List<ZoneConfig> {
            val arr = JSONArray(raw)
            val defs = defaults()
            val out = mutableListOf<ZoneConfig>()
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val id = o.optInt("id", i + 1)
                val def = defs.firstOrNull { it.id == id } ?: defs[0]
                val group = ZoneGroup.fromId(o.optString("group", def.group.id))
                out.add(
                    ZoneConfig(
                        id = id,
                        group = group,
                        isActive = o.optBoolean("isActive", def.isActive),
                        xPercent = o.optDouble("xPercent", def.xPercent.toDouble()).toFloat().coerceIn(0f, 0.90f),
                        yPercent = o.optDouble("yPercent", def.yPercent.toDouble()).toFloat().coerceIn(0f, 0.90f),
                        widthPercent = o.optDouble("widthPercent", def.widthPercent.toDouble()).toFloat().coerceIn(0.12f, 0.98f),
                        heightPercent = o.optDouble("heightPercent", def.heightPercent.toDouble()).toFloat().coerceIn(0.08f, 0.65f),
                        fontChoice = AppFontChoice.fromId(o.optString("fontChoice", def.fontChoice.id)),
                        fontSizeSp = o.optDouble("fontSizeSp", def.fontSizeSp.toDouble()).toFloat().coerceIn(12f, 36f),
                        textColorHex = o.optLong("textColorHex", def.textColorHex),
                        bgColorHex = o.optLong("bgColorHex", def.bgColorHex),
                        bgOpacity = o.optDouble("bgOpacity", def.bgOpacity.toDouble()).toFloat().coerceIn(0f, 1f),
                        hasBorder = o.optBoolean("hasBorder", def.hasBorder),
                        hasShadow = o.optBoolean("hasShadow", def.hasShadow),
                        displayLocationFa = o.optString("displayLocationFa", def.displayLocationFa),
                        ttsEnabled = o.optBoolean("ttsEnabled", def.ttsEnabled) &&
                            (group == ZoneGroup.SUBTITLE || group == ZoneGroup.FREE),
                        destination = DisplayDestination.fromId(o.optString("destination", def.destination.id))
                    )
                )
            }
            return if (out.size == 4) out else defs
        }
    }
}

data class TvGroupLayoutSpec(
    val group: ZoneGroup,
    val enabled: Boolean = true,
    val xPercent: Float,
    val yPercent: Float,
    val widthPercent: Float,
    val heightPercent: Float,
    val fontSizeSp: Float = if (group == ZoneGroup.SUBTITLE) 30f else 20f
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("group", group.id)
        put("enabled", enabled)
        put("xPercent", xPercent.toDouble())
        put("yPercent", yPercent.toDouble())
        put("widthPercent", widthPercent.toDouble())
        put("heightPercent", heightPercent.toDouble())
        put("fontSizeSp", fontSizeSp.toDouble())
    }

    fun toTvSettingsJson(): JSONObject = JSONObject().apply {
        put("group", group.id)
        put("enabled", enabled)
        put("displayLocation", "CUSTOM")
        put("xPercent", xPercent.toDouble())
        put("yPercent", yPercent.toDouble())
        put("widthPercent", widthPercent.toDouble())
        put("heightPercent", heightPercent.toDouble())
        put("fontSizeSp", fontSizeSp.toDouble())
    }

    companion object {
        fun defaults(): List<TvGroupLayoutSpec> = listOf(
            TvGroupLayoutSpec(ZoneGroup.SUBTITLE, true, 0.10f, 0.82f, 0.80f, 0.14f, 30f),
            TvGroupLayoutSpec(ZoneGroup.GUIDE, true, 0.03f, 0.04f, 0.34f, 0.18f, 22f),
            TvGroupLayoutSpec(ZoneGroup.OBJECTIVE, true, 0.63f, 0.04f, 0.34f, 0.18f, 22f),
            TvGroupLayoutSpec(ZoneGroup.FREE, true, 0.20f, 0.44f, 0.60f, 0.20f, 22f)
        )

        fun fromJson(o: JSONObject): TvGroupLayoutSpec {
            val g = ZoneGroup.fromId(o.optString("group"))
            val def = defaults().firstOrNull { it.group == g } ?: defaults().first()
            return TvGroupLayoutSpec(
                group = g,
                enabled = o.optBoolean("enabled", def.enabled),
                xPercent = o.optDouble("xPercent", def.xPercent.toDouble()).toFloat().coerceIn(0f, 0.90f),
                yPercent = o.optDouble("yPercent", def.yPercent.toDouble()).toFloat().coerceIn(0f, 0.92f),
                widthPercent = o.optDouble("widthPercent", def.widthPercent.toDouble()).toFloat().coerceIn(0.12f, 0.98f),
                heightPercent = o.optDouble("heightPercent", def.heightPercent.toDouble()).toFloat().coerceIn(0.06f, 0.65f),
                fontSizeSp = o.optDouble("fontSizeSp", def.fontSizeSp.toDouble()).toFloat().coerceIn(14f, 68f)
            )
        }
    }
}

enum class PackTranslationPolicy(
    val id: String,
    val titleFa: String,
    val shortTitleFa: String,
    val subtitleFa: String
) {
    PACK_ONLY(
        id = "PACK_ONLY",
        titleFa = "فقط مخزن بازی (تجربه کپی‌خور خالص)",
        shortTitleFa = "فقط مخزن",
        subtitleFa = "بدون ترجمه زنده؛ فقط از پوشه زیرنویس فارسی بازی می‌خواند (سریع، یکدست و طبیعی)."
    ),
    PACK_FIRST_THEN_LIVE(
        id = "PACK_FIRST_THEN_LIVE",
        titleFa = "مخزن بازی + پشتیبان زنده هوشمند",
        shortTitleFa = "مخزن + زنده",
        subtitleFa = "ابتدا در ۰ms از پوشه بازی می‌خواند و فقط اگر خط جدیدی بود زنده ترجمه می‌کند."
    ),
    LIVE_ONLY(
        id = "LIVE_ONLY",
        titleFa = "فقط ترجمه زنده گیمینگ",
        shortTitleFa = "فقط زنده",
        subtitleFa = "از مخزن بازی چشم‌پوشی کرده و تمام متن‌ها را زنده با لحن گیمینگ ترجمه می‌کند."
    );

    companion object {
        fun fromId(raw: String?): PackTranslationPolicy =
            entries.firstOrNull { it.id.equals(raw?.trim(), ignoreCase = true) } ?: PACK_FIRST_THEN_LIVE
    }
}

data class GameZoneProfile(
    val id: String,
    val name: String,
    val subtitleFa: String = "",
    val isBuiltIn: Boolean = false,
    val phoneZones: List<ZoneConfig>,
    val tvLayouts: List<TvGroupLayoutSpec>,
    val linkedPackId: String = "",
    val packFolderName: String = "",
    val packCueCount: Int = 0,
    val packSectionsSummary: String = "",
    val packTranslationPolicy: PackTranslationPolicy = PackTranslationPolicy.PACK_FIRST_THEN_LIVE
) {
    val hasLinkedPack: Boolean
        get() = linkedPackId.isNotBlank()

    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("name", name)
        put("subtitleFa", subtitleFa)
        put("isBuiltIn", isBuiltIn)
        put("phoneZones", JSONArray().apply { phoneZones.forEach { put(it.toJson()) } })
        put("tvLayouts", JSONArray().apply { tvLayouts.forEach { put(it.toJson()) } })
        put("linkedPackId", linkedPackId)
        put("packFolderName", packFolderName)
        put("packCueCount", packCueCount)
        put("packSectionsSummary", packSectionsSummary)
        put("packTranslationPolicy", packTranslationPolicy.id)
    }

    companion object {
        const val ID_STANDARD = "STANDARD"
        const val ID_GTA_V = "GTA_V"
        const val ID_STORY_RDR2 = "STORY_RDR2"

        fun builtInPresets(): List<GameZoneProfile> = listOf(
            GameZoneProfile(
                id = ID_STANDARD,
                name = "عمومی استاندارد",
                subtitleFa = "زیرنویس پایین + راهنما و هدف بالا",
                isBuiltIn = true,
                phoneZones = ZoneConfig.defaults(),
                tvLayouts = TvGroupLayoutSpec.defaults()
            ),
            GameZoneProfile(
                id = ID_GTA_V,
                name = "GTA V (کامل)",
                subtitleFa = "مخزن فارسی پیش‌فرض GTA V • دیالوگ + راهنما + گوشی مایکل",
                isBuiltIn = true,
                phoneZones = listOf(
                    ZoneConfig(1, ZoneGroup.SUBTITLE, true, 0.10f, 0.78f, 0.80f, 0.16f),
                    ZoneConfig(2, ZoneGroup.GUIDE, true, 0.02f, 0.03f, 0.34f, 0.22f, ttsEnabled = false),
                    ZoneConfig(3, ZoneGroup.OBJECTIVE, true, 0.72f, 0.45f, 0.26f, 0.44f, ttsEnabled = false),
                    ZoneConfig(4, ZoneGroup.FREE, false, 0.64f, 0.04f, 0.34f, 0.18f)
                ),
                tvLayouts = listOf(
                    TvGroupLayoutSpec(ZoneGroup.SUBTITLE, true, 0.12f, 0.82f, 0.76f, 0.14f, 30f),
                    TvGroupLayoutSpec(ZoneGroup.GUIDE, true, 0.02f, 0.03f, 0.34f, 0.19f, 20f),
                    TvGroupLayoutSpec(ZoneGroup.OBJECTIVE, true, 0.74f, 0.46f, 0.23f, 0.42f, 19f),
                    TvGroupLayoutSpec(ZoneGroup.FREE, true, 0.66f, 0.04f, 0.31f, 0.16f, 20f)
                ),
                linkedPackId = com.example.engine.GameSubtitlePackRepository.DEFAULT_GTA_V_PACK_ID,
                packFolderName = "game_subtitle_packs/${com.example.engine.GameSubtitlePackRepository.DEFAULT_GTA_V_PACK_ID}",
                packCueCount = 250,
                packSectionsSummary = "دیالوگ • راهنما • گوشی/هدف • منو",
                packTranslationPolicy = PackTranslationPolicy.PACK_FIRST_THEN_LIVE
            ),
            GameZoneProfile(
                id = ID_STORY_RDR2,
                name = "داستانی / RDR2",
                subtitleFa = "زیرنویس عریض سینمایی + راهنمای گوشه بالا چپ",
                isBuiltIn = true,
                phoneZones = listOf(
                    ZoneConfig(1, ZoneGroup.SUBTITLE, true, 0.06f, 0.76f, 0.88f, 0.18f),
                    ZoneConfig(2, ZoneGroup.GUIDE, true, 0.02f, 0.04f, 0.38f, 0.18f, ttsEnabled = false),
                    ZoneConfig(3, ZoneGroup.OBJECTIVE, false, 0.60f, 0.04f, 0.38f, 0.18f, ttsEnabled = false),
                    ZoneConfig(4, ZoneGroup.FREE, false, 0.18f, 0.42f, 0.64f, 0.18f)
                ),
                tvLayouts = listOf(
                    TvGroupLayoutSpec(ZoneGroup.SUBTITLE, true, 0.08f, 0.80f, 0.84f, 0.16f, 32f),
                    TvGroupLayoutSpec(ZoneGroup.GUIDE, true, 0.03f, 0.05f, 0.36f, 0.16f, 21f),
                    TvGroupLayoutSpec(ZoneGroup.OBJECTIVE, true, 0.62f, 0.05f, 0.35f, 0.16f, 21f),
                    TvGroupLayoutSpec(ZoneGroup.FREE, false, 0.20f, 0.40f, 0.60f, 0.20f, 21f)
                )
            )
        )

        fun fromJsonArray(raw: String): List<GameZoneProfile> {
            val arr = JSONArray(raw)
            val parsed = mutableListOf<GameZoneProfile>()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val id = o.optString("id").trim()
                val name = o.optString("name").trim()
                if (id.isEmpty() || name.isEmpty()) continue
                val pZones = runCatching {
                    ZoneConfig.fromJsonArray(o.optJSONArray("phoneZones")?.toString() ?: "[]")
                }.getOrDefault(ZoneConfig.defaults())
                val tvArr = o.optJSONArray("tvLayouts")
                val tvList = mutableListOf<TvGroupLayoutSpec>()
                if (tvArr != null) {
                    for (j in 0 until tvArr.length()) {
                        tvArr.optJSONObject(j)?.let { tvList.add(TvGroupLayoutSpec.fromJson(it)) }
                    }
                }
                parsed.add(
                    GameZoneProfile(
                        id = id,
                        name = name,
                        subtitleFa = o.optString("subtitleFa", ""),
                        isBuiltIn = o.optBoolean("isBuiltIn", false),
                        phoneZones = pZones,
                        tvLayouts = if (tvList.size == 4) tvList else TvGroupLayoutSpec.defaults(),
                        linkedPackId = o.optString("linkedPackId", ""),
                        packFolderName = o.optString("packFolderName", ""),
                        packCueCount = o.optInt("packCueCount", 0),
                        packSectionsSummary = o.optString("packSectionsSummary", ""),
                        packTranslationPolicy = PackTranslationPolicy.fromId(o.optString("packTranslationPolicy"))
                    )
                )
            }
            val builtIns = builtInPresets()
            val byId = LinkedHashMap<String, GameZoneProfile>()
            builtIns.forEach { byId[it.id] = it }
            parsed.forEach { byId[it.id] = it }
            return byId.values.toList()
        }

        fun toJsonArray(profiles: List<GameZoneProfile>): String {
            val arr = JSONArray()
            profiles.forEach { arr.put(it.toJson()) }
            return arr.toString()
        }
    }
}

enum class XboxThemePreset(
    val id: String,
    val titleFa: String,
    val subtitleFa: String,
    val bgHex: Long,
    val surfaceHex: Long,
    val cardHex: Long,
    val accentHex: Long,
    val secondaryHex: Long,
    val textPrimaryHex: Long,
    val overlayBgHex: Long
) {
    GTA_VI(
        id = "GTA_VI",
        titleFa = "جی‌تی‌ای ۶ (وایس‌سیتی نئون)",
        subtitleFa = "پالت وایس‌سیتی با غروب بنفش، سرخابی و فیروزه‌ای",
        bgHex = 0xFF0A0514,
        surfaceHex = 0xFF150B28,
        cardHex = 0xFF20113C,
        accentHex = 0xFFFF2E93,
        secondaryHex = 0xFF00F0FF,
        textPrimaryHex = 0xFFFFF5FA,
        overlayBgHex = 0xFF07030F
    ),
    XBOX_NEON(
        id = "XBOX_NEON",
        titleFa = "هیلو و ایکس‌باکس (نئون سبز)",
        subtitleFa = "فضای حلقه مداری و نئون سبز کلاسیک ایکس‌باکس",
        bgHex = 0xFF080B10,
        surfaceHex = 0xFF101622,
        cardHex = 0xFF161F2E,
        accentHex = 0xFF00D26A,
        secondaryHex = 0xFF00E5FF,
        textPrimaryHex = 0xFFF8FAFC,
        overlayBgHex = 0xFF04070B
    ),
    CYBER_EDGE(
        id = "CYBER_EDGE",
        titleFa = "سایبرپانک ۲۰۷۷ (نایت‌سیتی)",
        subtitleFa = "خیابان‌های بارانی نایت‌سیتی با نئون فیروزه‌ای و کهربایی",
        bgHex = 0xFF070912,
        surfaceHex = 0xFF0F1324,
        cardHex = 0xFF151C32,
        accentHex = 0xFF00E5FF,
        secondaryHex = 0xFFFFD600,
        textPrimaryHex = 0xFFF1F5F9,
        overlayBgHex = 0xFF060914
    ),
    CRIMSON_MYTH(
        id = "CRIMSON_MYTH",
        titleFa = "گاد آو وار و ردد (زرشکی و طلایی)",
        subtitleFa = "کوهستان آتشفشانی و اخگرهای طلایی اساطیری",
        bgHex = 0xFF10080A,
        surfaceHex = 0xFF1A0E11,
        cardHex = 0xFF241418,
        accentHex = 0xFFF59E0B,
        secondaryHex = 0xFFEF4444,
        textPrimaryHex = 0xFFFEF2F2,
        overlayBgHex = 0xFF0D0608
    ),
    HORIZON_ROYAL(
        id = "HORIZON_ROYAL",
        titleFa = "هورایزن و الدن رینگ (افق نیلگون)",
        subtitleFa = "ویرانه‌های درخشان شفق قطبی و نیلی با کنتراست بالا",
        bgHex = 0xFF080D18,
        surfaceHex = 0xFF0F1829,
        cardHex = 0xFF162238,
        accentHex = 0xFF38BDF8,
        secondaryHex = 0xFF22C55E,
        textPrimaryHex = 0xFFF8FAFC,
        overlayBgHex = 0xFF050A14
    ),
    STEALTH_OLED(
        id = "STEALTH_OLED",
        titleFa = "اسپلینتر سل (OLED مشکی خالص)",
        subtitleFa = "پس‌زمینه تمام مشکی و شبکه تاکتیکی کم‌مصرف",
        bgHex = 0xFF000000,
        surfaceHex = 0xFF0A0D10,
        cardHex = 0xFF12171D,
        accentHex = 0xFF10B981,
        secondaryHex = 0xFF38BDF8,
        textPrimaryHex = 0xFFFFFFFF,
        overlayBgHex = 0xFF000000
    );

    companion object {
        fun fromId(raw: String?): XboxThemePreset =
            entries.firstOrNull { it.id.equals(raw?.trim(), ignoreCase = true) } ?: XBOX_NEON
    }
}

enum class OperationStatus(val titleFa: String) {
    IDLE("آماده"),
    PREPARING("در حال آماده‌سازی"),
    DOWNLOADING("در حال دانلود"),
    CONNECTING("در حال اتصال"),
    SUCCESS("موفق"),
    FAILED("ناموفق"),
    PERMISSION_REQUIRED("نیازمند مجوز"),
    DEVICE_NOT_FOUND("دستگاه پیدا نشد"),
    DISCONNECTED("اتصال قطع شد"),
    PAIRING_REQUIRED("نیازمند Pairing"),
    DEVICE_REQUIRED("نیازمند دستگاه واقعی (DEVICE_REQUIRED)")
}

enum class AdbConnectionState(val titleFa: String) {
    IDLE("آماده اتصال ADB"),
    CONNECTING("در حال Handshake ADB..."),
    CONNECTED("متصل و احراز هویت شده"),
    UNAUTHORIZED("نیازمند تایید روی صفحه تلویزیون (Unauthorized)"),
    OFFLINE("دستگاه Offline است"),
    PAIRING_REQUIRED("نیازمند کد Pairing بی‌سیم"),
    PORT_UNAVAILABLE("پورت بسته یا در دسترس نیست"),
    TIMEOUT("زمان اتصال به پایان رسید (Timeout)"),
    AUTHENTICATION_FAILED("خطا در احراز هویت کلید یا کد Pairing")
}

enum class TranslationEngineType(val id: String, val titleFa: String, val descriptionFa: String) {
    SMART_AUTO("SMART_AUTO", "مترجم هوشمند فوری (آنلاین خودکار + آفلاین)", "الگوی TranslaCat: ترجمه عصبی روان بدون نیاز به کلید هنگام اتصال اینترنت + بازگشت خودکار به آفلاین"),
    OFFLINE_PACK("OFFLINE_PACK", "مترجم آفلاین (مدل ML Kit + واژه‌نامه)", "کاملاً آفلاین پس از دانلود مدل عصبی یا بسته JSON واژگان"),
    USER_OPENAI_API("USER_OPENAI_API", "API کاربر (OpenAI / OpenRouter / سفارشی)", "ترجمه عصبی کامل و روان دیالوگ‌ها با کلید API اختصاصی شما"),
    USER_GEMINI_API("USER_GEMINI_API", "Gemini API (کلید اختصاصی کاربر)", "ترجمه سریع و دقیق بومی‌سازی‌شده برای بازی‌ها با کلید Gemini");

    companion object {
        fun fromId(raw: String?): TranslationEngineType =
            entries.firstOrNull { it.id.equals(raw?.trim(), ignoreCase = true) } ?: SMART_AUTO
    }
}

enum class VoiceGender(
    val id: String,
    val titleFa: String,
    val speakerName: String,
    val geminiVoiceName: String,
    val fallbackVoiceNames: List<String>,
    val packPathSuffix: String,
    val fallbackPackPathSuffix: String? = null,
    val approxSizeMb: Int = 63
) {
    MALE(
        id = "MALE",
        titleFa = "صدای مرد",
        speakerName = "آرش (فارسی ایرانی • امیر)",
        geminiVoiceName = "Charon",
        fallbackVoiceNames = listOf("Fenrir", "Orus", "Puck"),
        packPathSuffix = "vits-piper-fa_IR-amir-medium.tar.bz2",
        fallbackPackPathSuffix = "vits-piper-fa_IR-ganji-medium.tar.bz2",
        approxSizeMb = 63
    ),
    FEMALE(
        id = "FEMALE",
        titleFa = "صدای زن",
        speakerName = "طنین (فارسی ایرانی • فرمنت زنانه)",
        geminiVoiceName = "Kore",
        fallbackVoiceNames = listOf("Sulafat", "Leda", "Zephyr", "Aoede"),
        packPathSuffix = "vits-piper-fa_IR-ganji_adabi-medium.tar.bz2",
        fallbackPackPathSuffix = "vits-piper-fa_IR-amir-medium.tar.bz2",
        approxSizeMb = 63
    );

    val candidateVoiceNames: List<String>
        get() = buildList {
            add(geminiVoiceName)
            addAll(fallbackVoiceNames)
        }

    companion object {
        fun fromId(raw: String?): VoiceGender =
            entries.firstOrNull { it.id.equals(raw?.trim(), ignoreCase = true) } ?: MALE
    }
}

enum class TtsEngineMode(
    val id: String,
    val titleFa: String,
    val badgeFa: String,
    val descriptionFa: String
) {
    OFFLINE_LOCAL(
        id = "OFFLINE_LOCAL",
        titleFa = "موتور عصبی آفلاین داخل برنامه (Sherpa-ONNX)",
        badgeFa = "آفلاین • بدون VPN",
        descriptionFa = "تولید واقعی صدای فارسی روی گوشی با مدل عصبی Piper VITS پس از یک‌بار دانلود بسته (~۶۳ مگابایت)؛ کاملاً بدون اینترنت و VPN و مستقل از TTS سیستم اندروید."
    ),
    ONLINE_HYBRID_FEEL(
        id = "ONLINE_HYBRID_FEEL",
        titleFa = "دوگانه کم‌مصرف (Sherpa-ONNX + حس آنلاین)",
        badgeFa = "کم‌مصرف",
        descriptionFa = "صدای فارسی با موتور عصبی آفلاین داخل برنامه تولید می‌شود و فقط لحن جمله‌های داستانی (~۲۰۰ بایت) آنلاین تحلیل می‌گردد؛ فوق‌العاده کم‌مصرف با پشتیبان آنی آفلاین."
    ),
    STORY_VOICE_AI(
        id = "STORY_VOICE_AI",
        titleFa = "گوینده داستانی ابری کامل (Gemini AI)",
        badgeFa = "صدای ابری",
        descriptionFa = "تولید کامل صدای انسانی و استوری‌وار روی سرور ابری (نیازمند اینترنت/VPN)؛ در صورت قطع شبکه خودکار با موتور آفلاین داخل برنامه می‌خواند."
    );

    companion object {
        fun fromId(raw: String?): TtsEngineMode =
            entries.firstOrNull { it.id.equals(raw?.trim(), ignoreCase = true) } ?: OFFLINE_LOCAL
    }
}

enum class TtsQueueMode(val id: String, val titleFa: String) {
    QUEUE_ADD("QUEUE_ADD", "پخش نوبتی (صف متوالی)"),
    QUEUE_FLUSH("QUEUE_FLUSH", "پخش فوری (قطع قبلی)");

    companion object {
        fun fromId(raw: String?): TtsQueueMode =
            entries.firstOrNull { it.id.equals(raw?.trim(), ignoreCase = true) } ?: QUEUE_ADD
    }
}

data class DiscoveredTv(
    val ip: String,
    val name: String,
    val httpPort: Int = 18088,
    val adbPort: Int = 5555,
    val isHttpReachable: Boolean = false,
    val isAdbPortOpen: Boolean = false,
    val isAndroidTvDetected: Boolean = false,
    val tvVersionName: String? = null
)

data class AppSettingsState(
    val sourceLanguage: String = "English",
    val targetLanguage: String = "Persian",
    val translationEngine: TranslationEngineType = TranslationEngineType.SMART_AUTO,
    val userApiKey: String = "",
    val userApiEndpoint: String = "https://api.openai.com/v1/chat/completions",
    val userApiModel: String = "gpt-4o-mini",
    val offlinePackModelUrl: String = "",
    val isGamingGlossaryEnabled: Boolean = true,
    val preserveCharacterAndLocationNames: Boolean = true,
    val ocrEnabled: Boolean = true,
    val ocrScanIntervalMs: Long = 70L,
    val whiteSubtitleBoostEnabled: Boolean = true,
    val translationDelayMs: Long = 0L,
    val transientHoldDurationMs: Long = 2600L,
    val ttsEnabled: Boolean = false,
    val voiceGender: VoiceGender = VoiceGender.MALE,
    val ttsEngineMode: TtsEngineMode = TtsEngineMode.OFFLINE_LOCAL,
    val ttsQueueMode: TtsQueueMode = TtsQueueMode.QUEUE_ADD,
    val ttsSpeechSpeed: Float = 1.0f,
    val voiceServerBaseUrl: String = DEFAULT_VOICE_SERVER_URL,
    val maleVoiceModelUrl: String = "",
    val femaleVoiceModelUrl: String = "",
    val showTranslationOnPhone: Boolean = true,
    val phoneBoxFont: AppFontChoice = AppFontChoice.VAZIRMATN,
    val phoneBoxFontSizeSp: Float = 16f,
    val phoneBoxTextColorHex: Long = 0xFFFFD600,
    val phoneBoxBgColorHex: Long = 0xFF06090E,
    val phoneBoxBgOpacity: Float = 0.85f,
    val phoneBoxXPercent: Float = 0.06f,
    val phoneBoxYPercent: Float = 0.56f,
    val selectedTheme: XboxThemePreset = XboxThemePreset.XBOX_NEON,
    val tvAutoConnectEnabled: Boolean = true,
    val tvIpAddress: String = "",
    val tvHttpPort: Int = 18088,
    val tvAdbPort: Int = 5555,
    val saveRawTextInHistory: Boolean = false,
    val currentGameTitle: String = "بازی عمومی",
    val activeGameProfileId: String = GameZoneProfile.ID_STANDARD,
    val rememberLastTab: Boolean = true,
    val lastSelectedTab: Int = 0
) {
    companion object {
        const val DEFAULT_VOICE_SERVER_URL =
            "https://github.com/k2-fsa/sherpa-onnx/releases/download/tts-models"
    }
}

data class PermissionStatusSnapshot(
    val hasCamera: Boolean = false,
    val hasOverlay: Boolean = false,
    val hasNotification: Boolean = true,
    val hasMediaProjection: Boolean = false,
    val hasInternet: Boolean = true,
    val hasWifiState: Boolean = true
)
