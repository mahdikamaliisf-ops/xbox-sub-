package com.aistudio.xboxsub.tv

import org.json.JSONObject

enum class TvGroupType(
    val id: String,
    val titleFa: String,
    val defaultY: Float,
    val defaultX: Float,
    val defaultW: Float,
    val defaultH: Float
) {
    SUBTITLE("SUBTITLE", "زیرنویس", 0.82f, 0.10f, 0.80f, 0.14f),
    GUIDE("GUIDE", "راهنما", 0.04f, 0.03f, 0.34f, 0.18f),
    OBJECTIVE("OBJECTIVE", "هدف", 0.04f, 0.63f, 0.34f, 0.18f),
    FREE("FREE", "آزاد", 0.44f, 0.20f, 0.60f, 0.20f);

    companion object {
        fun fromId(raw: String?): TvGroupType =
            entries.firstOrNull { it.id.equals(raw?.trim(), ignoreCase = true) } ?: SUBTITLE
    }
}

enum class TvFontChoice(val id: String, val titleFa: String) {
    VAZIRMATN("VAZIRMATN", "وزیرمتن (استاندارد فارسی)"),
    SPACE_GROTESK("SPACE_GROTESK", "اسپیس گروتسک (مدرن)"),
    JETBRAINS_MONO("JETBRAINS_MONO", "جت‌برینز مونو (فنی)"),
    SYSTEM("SYSTEM", "فونت سیستم");

    companion object {
        fun fromId(raw: String?): TvFontChoice =
            entries.firstOrNull { it.id.equals(raw?.trim(), ignoreCase = true) } ?: VAZIRMATN
    }
}

enum class TvDisplayLocation(val id: String, val titleFa: String, val xPercent: Float, val yPercent: Float) {
    BOTTOM("BOTTOM", "پایین وسط", 0.10f, 0.82f),
    TOP("TOP", "بالای صفحه", 0.10f, 0.04f),
    CENTER("CENTER", "وسط صفحه", 0.20f, 0.44f),
    TOP_LEFT("TOP_LEFT", "بالا چپ (راهنمای نقشه)", 0.02f, 0.03f),
    TOP_RIGHT("TOP_RIGHT", "بالا راست", 0.64f, 0.04f),
    BOTTOM_RIGHT("BOTTOM_RIGHT", "پایین راست (گوشی بازی)", 0.74f, 0.48f),
    BOTTOM_LEFT("BOTTOM_LEFT", "پایین چپ", 0.03f, 0.68f),
    CUSTOM("CUSTOM", "موقعیت آزاد / کالیبره", 0.10f, 0.80f);

    companion object {
        fun fromId(raw: String?): TvDisplayLocation =
            entries.firstOrNull { it.id.equals(raw?.trim(), ignoreCase = true) } ?: BOTTOM
    }
}

enum class TvLayoutPreset(val id: String, val titleFa: String) {
    STANDARD("STANDARD", "استاندارد عمومی"),
    GTA_V("GTA_V", "چیدمان GTA V (دیالوگ + نقشه + گوشی مایکل)"),
    STORY_CINEMATIC("STORY_CINEMATIC", "داستانی سینمایی (RDR2 / TLOU)");

    fun buildConfigs(existing: Map<TvGroupType, TvGroupStyleConfig>): Map<TvGroupType, TvGroupStyleConfig> {
        return when (this) {
            STANDARD -> TvGroupType.entries.associateWith { grp ->
                val base = existing[grp] ?: TvGroupStyleConfig.defaultFor(grp)
                base.copy(
                    enabled = true,
                    xPercent = grp.defaultX,
                    yPercent = grp.defaultY,
                    widthPercent = grp.defaultW,
                    heightPercent = grp.defaultH,
                    displayLocation = when (grp) {
                        TvGroupType.SUBTITLE -> TvDisplayLocation.BOTTOM
                        TvGroupType.GUIDE -> TvDisplayLocation.TOP_LEFT
                        TvGroupType.OBJECTIVE -> TvDisplayLocation.TOP_RIGHT
                        TvGroupType.FREE -> TvDisplayLocation.CENTER
                    }
                )
            }

            GTA_V -> mapOf(
                TvGroupType.SUBTITLE to (existing[TvGroupType.SUBTITLE] ?: TvGroupStyleConfig.defaultFor(TvGroupType.SUBTITLE)).copy(
                    enabled = true,
                    displayLocation = TvDisplayLocation.BOTTOM,
                    xPercent = 0.12f,
                    yPercent = 0.82f,
                    widthPercent = 0.76f,
                    heightPercent = 0.14f,
                    fontSizeSp = 30f
                ),
                TvGroupType.GUIDE to (existing[TvGroupType.GUIDE] ?: TvGroupStyleConfig.defaultFor(TvGroupType.GUIDE)).copy(
                    enabled = true,
                    displayLocation = TvDisplayLocation.TOP_LEFT,
                    xPercent = 0.02f,
                    yPercent = 0.03f,
                    widthPercent = 0.34f,
                    heightPercent = 0.19f,
                    fontSizeSp = 20f,
                    hasBorder = true
                ),
                TvGroupType.OBJECTIVE to (existing[TvGroupType.OBJECTIVE] ?: TvGroupStyleConfig.defaultFor(TvGroupType.OBJECTIVE)).copy(
                    enabled = true,
                    displayLocation = TvDisplayLocation.BOTTOM_RIGHT,
                    xPercent = 0.74f,
                    yPercent = 0.46f,
                    widthPercent = 0.23f,
                    heightPercent = 0.42f,
                    fontSizeSp = 19f,
                    hasBorder = true
                ),
                TvGroupType.FREE to (existing[TvGroupType.FREE] ?: TvGroupStyleConfig.defaultFor(TvGroupType.FREE)).copy(
                    enabled = true,
                    displayLocation = TvDisplayLocation.TOP_RIGHT,
                    xPercent = 0.66f,
                    yPercent = 0.04f,
                    widthPercent = 0.31f,
                    heightPercent = 0.16f,
                    fontSizeSp = 20f
                )
            )

            STORY_CINEMATIC -> mapOf(
                TvGroupType.SUBTITLE to (existing[TvGroupType.SUBTITLE] ?: TvGroupStyleConfig.defaultFor(TvGroupType.SUBTITLE)).copy(
                    enabled = true,
                    displayLocation = TvDisplayLocation.BOTTOM,
                    xPercent = 0.08f,
                    yPercent = 0.80f,
                    widthPercent = 0.84f,
                    heightPercent = 0.16f,
                    fontSizeSp = 32f
                ),
                TvGroupType.GUIDE to (existing[TvGroupType.GUIDE] ?: TvGroupStyleConfig.defaultFor(TvGroupType.GUIDE)).copy(
                    enabled = true,
                    displayLocation = TvDisplayLocation.TOP_LEFT,
                    xPercent = 0.03f,
                    yPercent = 0.05f,
                    widthPercent = 0.36f,
                    heightPercent = 0.16f
                ),
                TvGroupType.OBJECTIVE to (existing[TvGroupType.OBJECTIVE] ?: TvGroupStyleConfig.defaultFor(TvGroupType.OBJECTIVE)).copy(
                    enabled = true,
                    displayLocation = TvDisplayLocation.TOP_RIGHT,
                    xPercent = 0.62f,
                    yPercent = 0.05f,
                    widthPercent = 0.35f,
                    heightPercent = 0.16f
                ),
                TvGroupType.FREE to (existing[TvGroupType.FREE] ?: TvGroupStyleConfig.defaultFor(TvGroupType.FREE)).copy(
                    enabled = false,
                    displayLocation = TvDisplayLocation.CENTER,
                    xPercent = 0.20f,
                    yPercent = 0.40f,
                    widthPercent = 0.60f,
                    heightPercent = 0.20f
                )
            )
        }
    }
}

data class TvGroupStyleConfig(
    val group: TvGroupType,
    val enabled: Boolean = true,
    val fontChoice: TvFontChoice = TvFontChoice.VAZIRMATN,
    val fontSizeSp: Float = if (group == TvGroupType.SUBTITLE) 30f else 22f,
    val textColorHex: Long = when (group) {
        TvGroupType.SUBTITLE -> 0xFFFFD600
        TvGroupType.GUIDE -> 0xFF00E5FF
        TvGroupType.OBJECTIVE -> 0xFF00FF66
        TvGroupType.FREE -> 0xFFFFFFFF
    },
    val bgColorHex: Long = 0xFF060A10,
    val bgOpacity: Float = 0.72f,
    val bgPaddingDp: Int = 14,
    val hasBorder: Boolean = group != TvGroupType.SUBTITLE,
    val borderColorHex: Long = when (group) {
        TvGroupType.SUBTITLE -> 0xFF00D26A
        TvGroupType.GUIDE -> 0xFF00E5FF
        TvGroupType.OBJECTIVE -> 0xFF00FF66
        TvGroupType.FREE -> 0xFFFFB300
    },
    val borderWidthDp: Float = 2f,
    val hasShadow: Boolean = true,
    val shadowRadiusDp: Float = 2.5f,
    val highContrast: Boolean = true,
    val displayLocation: TvDisplayLocation = when (group) {
        TvGroupType.SUBTITLE -> TvDisplayLocation.BOTTOM
        TvGroupType.GUIDE -> TvDisplayLocation.TOP_LEFT
        TvGroupType.OBJECTIVE -> TvDisplayLocation.TOP_RIGHT
        TvGroupType.FREE -> TvDisplayLocation.CENTER
    },
    val xPercent: Float = group.defaultX,
    val yPercent: Float = group.defaultY,
    val widthPercent: Float = group.defaultW,
    val heightPercent: Float = group.defaultH,
    val displayDurationMs: Long = if (group == TvGroupType.SUBTITLE) 3000L else 5000L
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("group", group.id)
        put("enabled", enabled)
        put("fontChoice", fontChoice.id)
        put("fontSizeSp", fontSizeSp.toDouble())
        put("textColorHex", textColorHex)
        put("bgColorHex", bgColorHex)
        put("bgOpacity", bgOpacity.toDouble())
        put("bgPaddingDp", bgPaddingDp)
        put("hasBorder", hasBorder)
        put("borderColorHex", borderColorHex)
        put("borderWidthDp", borderWidthDp.toDouble())
        put("hasShadow", hasShadow)
        put("shadowRadiusDp", shadowRadiusDp.toDouble())
        put("highContrast", highContrast)
        put("displayLocation", displayLocation.id)
        put("xPercent", xPercent.toDouble())
        put("yPercent", yPercent.toDouble())
        put("widthPercent", widthPercent.toDouble())
        put("heightPercent", heightPercent.toDouble())
        put("displayDurationMs", displayDurationMs)
    }

    companion object {
        const val MIN_WIDTH_PERCENT = 0.12f
        const val MAX_WIDTH_PERCENT = 0.98f
        const val MIN_HEIGHT_PERCENT = 0.06f
        const val MAX_HEIGHT_PERCENT = 0.65f

        fun defaultFor(group: TvGroupType): TvGroupStyleConfig = TvGroupStyleConfig(group = group)

        fun fromJson(obj: JSONObject, base: TvGroupStyleConfig? = null): TvGroupStyleConfig {
            val g = TvGroupType.fromId(obj.optString("group"))
            val def = base ?: defaultFor(g)
            val width = obj.optDouble("widthPercent", def.widthPercent.toDouble())
                .toFloat().coerceIn(MIN_WIDTH_PERCENT, MAX_WIDTH_PERCENT)
            val height = obj.optDouble("heightPercent", def.heightPercent.toDouble())
                .toFloat().coerceIn(MIN_HEIGHT_PERCENT, MAX_HEIGHT_PERCENT)
            val x = obj.optDouble("xPercent", def.xPercent.toDouble())
                .toFloat().coerceIn(0f, (1f - width).coerceAtLeast(0f))
            val y = obj.optDouble("yPercent", def.yPercent.toDouble())
                .toFloat().coerceIn(0f, (1f - height).coerceAtLeast(0f))
            return TvGroupStyleConfig(
                group = g,
                enabled = obj.optBoolean("enabled", def.enabled),
                fontChoice = TvFontChoice.fromId(obj.optString("fontChoice", def.fontChoice.id)),
                fontSizeSp = obj.optDouble("fontSizeSp", def.fontSizeSp.toDouble()).toFloat().coerceIn(14f, 68f),
                textColorHex = obj.optLong("textColorHex", def.textColorHex),
                bgColorHex = obj.optLong("bgColorHex", def.bgColorHex),
                bgOpacity = obj.optDouble("bgOpacity", def.bgOpacity.toDouble()).toFloat().coerceIn(0f, 1f),
                bgPaddingDp = obj.optInt("bgPaddingDp", def.bgPaddingDp).coerceIn(2, 36),
                hasBorder = obj.optBoolean("hasBorder", def.hasBorder),
                borderColorHex = obj.optLong("borderColorHex", def.borderColorHex),
                borderWidthDp = obj.optDouble("borderWidthDp", def.borderWidthDp.toDouble()).toFloat().coerceIn(0.5f, 6f),
                hasShadow = obj.optBoolean("hasShadow", def.hasShadow),
                shadowRadiusDp = obj.optDouble("shadowRadiusDp", def.shadowRadiusDp.toDouble()).toFloat().coerceIn(0f, 10f),
                highContrast = obj.optBoolean("highContrast", def.highContrast),
                displayLocation = TvDisplayLocation.fromId(obj.optString("displayLocation", def.displayLocation.id)),
                xPercent = x,
                yPercent = y,
                widthPercent = width,
                heightPercent = height,
                displayDurationMs = obj.optLong("displayDurationMs", def.displayDurationMs).coerceIn(200L, 15000L)
            )
        }
    }
}

data class TvGroupSubtitleState(
    val group: TvGroupType,
    val text: String,
    val sequence: Long,
    val timestampMs: Long,
    val expiresAtMs: Long,
    val isTest: Boolean = false,
    val contentHash: String = ""
)

enum class TvThemePreset(
    val id: String,
    val titleFa: String,
    val bgHex: Long,
    val surfaceHex: Long,
    val cardHex: Long,
    val accentHex: Long,
    val secondaryHex: Long,
    val textPrimaryHex: Long
) {
    XBOX_NEON("XBOX_NEON", "سبز نئون ایکس‌باکس", 0xFF080B10, 0xFF101622, 0xFF161F2E, 0xFF00D26A, 0xFF00E5FF, 0xFFF8FAFC),
    CYBER_EDGE("CYBER_EDGE", "سایبر نایت (فیروزه‌ای و کهربایی)", 0xFF070912, 0xFF0F1324, 0xFF151C32, 0xFF00E5FF, 0xFFFFD600, 0xFFF1F5F9),
    STEALTH_OLED("STEALTH_OLED", "مخفی‌کاری OLED مشکی خالص", 0xFF000000, 0xFF0A0D10, 0xFF12171D, 0xFF10B981, 0xFF38BDF8, 0xFFFFFFFF),
    CRIMSON_MYTH("CRIMSON_MYTH", "اسطوره نبرد (زرشکی و طلایی)", 0xFF10080A, 0xFF1A0E11, 0xFF241418, 0xFFF59E0B, 0xFFEF4444, 0xFFFEF2F2),
    HORIZON_ROYAL("HORIZON_ROYAL", "افق نیلگون (کنتراست بالا)", 0xFF080D18, 0xFF0F1829, 0xFF162238, 0xFF38BDF8, 0xFF22C55E, 0xFFF8FAFC),
    GTA_VI("GTA_VI", "جی‌تی‌ای ۶ (وایس‌سیتی نئون)", 0xFF0A0514, 0xFF160B28, 0xFF1F1138, 0xFFFF2E93, 0xFF00F0FF, 0xFFFDF2F8);

    companion object {
        fun fromId(raw: String?): TvThemePreset =
            entries.firstOrNull { it.id.equals(raw?.trim(), ignoreCase = true) } ?: XBOX_NEON
    }
}

enum class TvConnectionState(val titleFa: String, val isOnline: Boolean) {
    STANDBY("در انتظار اتصال گوشی", false),
    LISTENING("فعال و آماده دریافت (پورت ۱۸۰۸۸)", true),
    CONNECTED("متصل به گوشی (استریم فعال)", true),
    STALE_CLEARED("پاکسازی خودکار به دلیل قطع ارتباط (>۲۵ ثانیه)", false),
    ERROR("خطا در راه‌اندازی شبکه", false)
}

/**
 * Saved per-game Android TV layout & overlay style snapshot.
 * Allows instant one-click restoration of all 4 box coordinates/sizes, fonts, colors,
 * opacity, borders, shadows, durations, and TV theme whenever settings get messed up.
 */
data class TvGameProfile(
    val id: String,
    val name: String,
    val note: String = "",
    val isBuiltIn: Boolean = false,
    val isPinned: Boolean = false,
    val themePreset: TvThemePreset = TvThemePreset.XBOX_NEON,
    val groups: Map<TvGroupType, TvGroupStyleConfig>,
    val updatedAtMs: Long = System.currentTimeMillis()
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("name", name)
        put("note", note)
        put("isBuiltIn", isBuiltIn)
        put("isPinned", isPinned)
        put("themePreset", themePreset.id)
        put("updatedAtMs", updatedAtMs)
        val groupsObj = JSONObject()
        TvGroupType.entries.forEach { g ->
            val cfg = groups[g] ?: TvGroupStyleConfig.defaultFor(g)
            groupsObj.put(g.id, cfg.toJson())
        }
        put("groups", groupsObj)
    }

    companion object {
        val QUICK_GAME_NAMES = listOf(
            "GTA V",
            "GTA IV",
            "Red Dead Redemption 2",
            "Tomb Raider",
            "Resident Evil Village",
            "Resident Evil 7",
            "Cyberpunk 2077",
            "God of War",
            "The Last of Us",
            "FC / FIFA"
        )

        fun fromJson(obj: JSONObject): TvGameProfile? {
            val id = obj.optString("id").trim()
            val name = obj.optString("name").trim()
            if (id.isEmpty() || name.isEmpty()) return null
            val groupsObj = obj.optJSONObject("groups")
            val groupsMap = TvGroupType.entries.associateWith { g ->
                val raw = groupsObj?.optJSONObject(g.id)
                if (raw != null) TvGroupStyleConfig.fromJson(raw)
                else TvGroupStyleConfig.defaultFor(g)
            }
            return TvGameProfile(
                id = id,
                name = name,
                note = obj.optString("note", "").trim(),
                isBuiltIn = obj.optBoolean("isBuiltIn", false),
                isPinned = obj.optBoolean("isPinned", false),
                themePreset = TvThemePreset.fromId(obj.optString("themePreset", TvThemePreset.XBOX_NEON.id)),
                groups = groupsMap,
                updatedAtMs = obj.optLong("updatedAtMs", 0L)
            )
        }

        fun builtInProfiles(): List<TvGameProfile> {
            val baseDefaults = TvGroupType.entries.associateWith { TvGroupStyleConfig.defaultFor(it) }
            return listOf(
                TvGameProfile(
                    id = "builtin_standard",
                    name = "استاندارد عمومی",
                    note = "چیدمان متعادل برای اغلب بازی‌های کنسولی",
                    isBuiltIn = true,
                    isPinned = true,
                    themePreset = TvThemePreset.XBOX_NEON,
                    groups = TvLayoutPreset.STANDARD.buildConfigs(baseDefaults)
                ),
                TvGameProfile(
                    id = "builtin_gtav",
                    name = "GTA V",
                    note = "دیالوگ پایین + راهنمای نقشه بالا چپ + گوشی مایکل پایین راست",
                    isBuiltIn = true,
                    isPinned = true,
                    themePreset = TvThemePreset.CYBER_EDGE,
                    groups = TvLayoutPreset.GTA_V.buildConfigs(baseDefaults)
                ),
                TvGameProfile(
                    id = "builtin_gtaiv",
                    name = "GTA IV",
                    note = "دیالوگ پایین وسط + راهنمای لیبرتی‌سیتی بالا چپ",
                    isBuiltIn = true,
                    themePreset = TvThemePreset.HORIZON_ROYAL,
                    groups = baseDefaults.mapValues { (g, cfg) ->
                        when (g) {
                            TvGroupType.SUBTITLE -> cfg.copy(
                                displayLocation = TvDisplayLocation.BOTTOM,
                                xPercent = 0.11f, yPercent = 0.81f, widthPercent = 0.78f, heightPercent = 0.15f,
                                fontSizeSp = 30f, textColorHex = 0xFFFFFFFFL, hasBorder = false, bgOpacity = 0.65f
                            )
                            TvGroupType.GUIDE -> cfg.copy(
                                displayLocation = TvDisplayLocation.TOP_LEFT,
                                xPercent = 0.02f, yPercent = 0.03f, widthPercent = 0.36f, heightPercent = 0.20f,
                                fontSizeSp = 20f, hasBorder = true
                            )
                            TvGroupType.OBJECTIVE -> cfg.copy(
                                displayLocation = TvDisplayLocation.BOTTOM_RIGHT,
                                xPercent = 0.73f, yPercent = 0.50f, widthPercent = 0.24f, heightPercent = 0.36f,
                                fontSizeSp = 19f, hasBorder = true
                            )
                            TvGroupType.FREE -> cfg.copy(enabled = false)
                        }
                    }
                ),
                TvGameProfile(
                    id = "builtin_rdr2",
                    name = "Red Dead Redemption 2",
                    note = "داستانی سینمایی، زیرنویس بزرگ و بدون کادر دور دیالوگ",
                    isBuiltIn = true,
                    isPinned = true,
                    themePreset = TvThemePreset.CRIMSON_MYTH,
                    groups = TvLayoutPreset.STORY_CINEMATIC.buildConfigs(baseDefaults).mapValues { (g, cfg) ->
                        if (g == TvGroupType.SUBTITLE) {
                            cfg.copy(
                                fontSizeSp = 32f,
                                textColorHex = 0xFFFFF8E1L,
                                bgOpacity = 0.52f,
                                hasBorder = false,
                                shadowRadiusDp = 3f
                            )
                        } else cfg
                    }
                ),
                TvGameProfile(
                    id = "builtin_tomb_raider",
                    name = "Tomb Raider",
                    note = "مناسب سه‌گانه Tomb Raider با کادر اسناد و یادداشت‌ها",
                    isBuiltIn = true,
                    themePreset = TvThemePreset.HORIZON_ROYAL,
                    groups = baseDefaults.mapValues { (g, cfg) ->
                        when (g) {
                            TvGroupType.SUBTITLE -> cfg.copy(
                                displayLocation = TvDisplayLocation.BOTTOM,
                                xPercent = 0.09f, yPercent = 0.81f, widthPercent = 0.82f, heightPercent = 0.15f,
                                fontSizeSp = 30f, textColorHex = 0xFFFFD600L, bgOpacity = 0.58f, hasBorder = false
                            )
                            TvGroupType.GUIDE -> cfg.copy(
                                displayLocation = TvDisplayLocation.TOP_LEFT,
                                xPercent = 0.03f, yPercent = 0.04f, widthPercent = 0.33f, heightPercent = 0.16f,
                                fontSizeSp = 20f, hasBorder = true
                            )
                            TvGroupType.OBJECTIVE -> cfg.copy(
                                displayLocation = TvDisplayLocation.TOP_RIGHT,
                                xPercent = 0.64f, yPercent = 0.04f, widthPercent = 0.33f, heightPercent = 0.18f,
                                fontSizeSp = 20f, hasBorder = true
                            )
                            TvGroupType.FREE -> cfg.copy(
                                displayLocation = TvDisplayLocation.CENTER,
                                xPercent = 0.18f, yPercent = 0.28f, widthPercent = 0.64f, heightPercent = 0.38f,
                                fontSizeSp = 22f, bgOpacity = 0.82f, hasBorder = true
                            )
                        }
                    }
                ),
                TvGameProfile(
                    id = "builtin_re_village",
                    name = "Resident Evil 7 / 8",
                    note = "مناسب بازی‌های ترسناک OLED با پس‌زمینه کم‌نور و خوانا",
                    isBuiltIn = true,
                    themePreset = TvThemePreset.STEALTH_OLED,
                    groups = baseDefaults.mapValues { (g, cfg) ->
                        when (g) {
                            TvGroupType.SUBTITLE -> cfg.copy(
                                displayLocation = TvDisplayLocation.BOTTOM,
                                xPercent = 0.10f, yPercent = 0.82f, widthPercent = 0.80f, heightPercent = 0.14f,
                                fontSizeSp = 30f, textColorHex = 0xFFE2E8F0L, bgColorHex = 0xFF000000L,
                                bgOpacity = 0.62f, hasBorder = false, shadowRadiusDp = 2.5f
                            )
                            TvGroupType.GUIDE -> cfg.copy(
                                displayLocation = TvDisplayLocation.TOP_LEFT,
                                xPercent = 0.03f, yPercent = 0.04f, widthPercent = 0.34f, heightPercent = 0.16f,
                                fontSizeSp = 20f, bgOpacity = 0.72f, hasBorder = true, borderColorHex = 0xFF94A3B8L
                            )
                            TvGroupType.OBJECTIVE -> cfg.copy(
                                displayLocation = TvDisplayLocation.TOP_RIGHT,
                                xPercent = 0.65f, yPercent = 0.04f, widthPercent = 0.32f, heightPercent = 0.16f,
                                fontSizeSp = 20f, bgOpacity = 0.72f, hasBorder = true, borderColorHex = 0xFFEF4444L
                            )
                            TvGroupType.FREE -> cfg.copy(
                                displayLocation = TvDisplayLocation.CENTER,
                                xPercent = 0.18f, yPercent = 0.25f, widthPercent = 0.64f, heightPercent = 0.42f,
                                fontSizeSp = 22f, bgColorHex = 0xFF0A0D10L, bgOpacity = 0.86f, hasBorder = true
                            )
                        }
                    }
                )
            )
        }
    }
}

