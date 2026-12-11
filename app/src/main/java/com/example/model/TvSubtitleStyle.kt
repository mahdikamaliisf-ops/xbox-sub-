package com.example.model

enum class SubtitleVerticalPosition(val titleFa: String, val yPercent: Float) {
    TOP("بالای تصویر", 0.12f),
    CENTER("وسط تصویر", 0.50f),
    BOTTOM("پایین تصویر (استاندارد)", 0.85f),
    CUSTOM("موقعیت سفارشی", 0.82f)
}

enum class SubtitleTextColor(val titleFa: String, val colorHex: Long) {
    CINEMATIC_YELLOW("زرد سینمایی گیمینگ", 0xFFFFD600),
    PURE_WHITE("سفید کریستالی شفاف", 0xFFFFFFFF),
    XBOX_NEON_GREEN("سبز نئون اکس‌باکس", 0xFF00FF66),
    CYBER_CYAN("فیروزه‌ای سایبری", 0xFF00E5FF),
    ACTION_ORANGE("نارنجی پرکنتراست", 0xFFFF9100)
}

enum class SubtitleBackgroundStyle(val titleFa: String, val opacity: Float, val isFullWidth: Boolean) {
    NONE("بدون پس‌زمینه (فقط سایه حروف)", 0.0f, false),
    SUBTLE_PILL("کپسول ملایم ۳۰٪", 0.35f, false),
    BALANCED_PILL("کپسول تیره ۶۵٪ (پیش‌نهادی)", 0.65f, false),
    HEAVY_PILL("کپسول مشکی غلیظ ۸۵٪", 0.85f, false),
    FULL_BANNER("نوار سراسری عریض ۱۰۰٪", 1.0f, true)
}

data class TvSubtitleStyle(
    val fontSizeSp: Float = 30f,
    val verticalPosition: SubtitleVerticalPosition = SubtitleVerticalPosition.BOTTOM,
    val customYPercent: Float = 0.85f,
    val horizontalMarginPercent: Float = 0.08f,
    val textColor: SubtitleTextColor = SubtitleTextColor.CINEMATIC_YELLOW,
    val bgStyle: SubtitleBackgroundStyle = SubtitleBackgroundStyle.BALANCED_PILL,
    val hasTextStrokeOrShadow: Boolean = true,
    val smartHoldDurationSeconds: Int = 6, // Keeps subtitles longer if dialogues switch quickly
    val isOverlayServiceEnabled: Boolean = false,
    val tvIpAddress: String = "192.168.1.105",
    val phoneIpAddress: String = "192.168.1.100",
    val listeningPort: Int = 8088
) {
    val activeYPercent: Float
        get() = when (verticalPosition) {
            SubtitleVerticalPosition.CUSTOM -> customYPercent
            else -> verticalPosition.yPercent
        }
}

data class TvIncomingSubtitle(
    val id: String = java.util.UUID.randomUUID().toString(),
    val text: String,
    val originalText: String = "",
    val timestamp: Long = System.currentTimeMillis(),
    val holdDurationSeconds: Int = 6,
    val isTest: Boolean = false
)
