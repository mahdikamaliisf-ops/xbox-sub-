package com.example.engine

import android.graphics.Color as AndroidColor
import android.graphics.Typeface
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.text.style.StyleSpan
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import kotlin.math.abs

/**
 * GlossaSub-inspired Speaker Color-Coding & Dialogue Choice Formatter.
 *
 * Detects leading speaker prefixes (e.g., "آرتور: ...", "لارا: ...", "مایکل: ...")
 * and renders the character's name in a bold signature color while preserving crisp
 * multi-line numbered choices ("۱. ...\n۲. ...").
 */
object SpeakerColorFormatter {

    private val SPEAKER_LINE_REGEX = Regex("^([\\u0600-\\u06FFa-zA-Z][\\u0600-\\u06FFa-zA-Z0-9\\u200c\\s]{1,21})([:：])\\s+(.+)$")
    private val CHOICE_PREFIX_REGEX = Regex("^((?:[1-9]|[\\u06F1-\\u06F9])\\s*[.)\\-]|\\[?[A-D]\\]?\\s*[.)\\-])\\s*(.+)$")

    private val FALLBACK_PALETTE: List<Long> = listOf(
        0xFF38BDF8, // Sky Cyan
        0xFFFFB300, // Warm Amber
        0xFF22C55E, // Emerald Green
        0xFFF472B6, // Rose Pink
        0xFFC084FC, // Soft Purple
        0xFFFF6D00, // Vivid Orange
        0xFF2DD4BF, // Teal
        0xFFFACC15  // Bright Gold
    )

    private const val CHOICE_BADGE_COLOR = 0xFF00E5FFL

    private val SPEAKER_COLORS: Map<String, Long> = mapOf(
        // GTA V & IV
        "مایکل" to 0xFF38BDF8, "Michael" to 0xFF38BDF8,
        "فرانکلین" to 0xFF22C55E, "Franklin" to 0xFF22C55E,
        "ترور" to 0xFFFF6D00, "Trevor" to 0xFFFF6D00,
        "لستر" to 0xFFC084FC, "Lester" to 0xFFC084FC,
        "لامار" to 0xFFFACC15, "Lamar" to 0xFFFACC15,
        "آماندا" to 0xFFF472B6, "Amanda" to 0xFFF472B6,
        "نیکو" to 0xFF38BDF8, "Niko" to 0xFF38BDF8,
        "رومن" to 0xFFFACC15, "Roman" to 0xFFFACC15,
        "بروسی" to 0xFFFF6D00, "Brucie" to 0xFFFF6D00,
        "دیمیتری" to 0xFFEF4444, "Dimitri" to 0xFFEF4444,
        "لیتل جیکوب" to 0xFF22C55E, "Little Jacob" to 0xFF22C55E,
        // RDR2
        "آرتور" to 0xFFFFB300, "Arthur" to 0xFFFFB300,
        "داچ" to 0xFFEF4444, "Dutch" to 0xFFEF4444,
        "جان" to 0xFF38BDF8, "John" to 0xFF38BDF8,
        "سیدی" to 0xFFF472B6, "Sadie" to 0xFFF472B6,
        "هوزیا" to 0xFFA3E635, "Hosea" to 0xFFA3E635,
        "مایکا" to 0xFFFF6D00, "Micah" to 0xFFFF6D00,
        "چارلز" to 0xFF2DD4BF, "Charles" to 0xFF2DD4BF,
        // Tomb Raider
        "لارا" to 0xFF38BDF8, "Lara" to 0xFF38BDF8,
        "راث" to 0xFFFFB300, "Roth" to 0xFFFFB300,
        "سم" to 0xFFF472B6, "Sam" to 0xFFF472B6,
        "جونا" to 0xFF22C55E, "Jonah" to 0xFF22C55E,
        "ماتیاس" to 0xFFEF4444, "Mathias" to 0xFFEF4444,
        "جیکوب" to 0xFFFFB300, "Jacob" to 0xFFFFB300,
        "کنستانتین" to 0xFFEF4444, "Konstantin" to 0xFFEF4444,
        "آنا" to 0xFFC084FC, "Ana" to 0xFFC084FC,
        "اونوراتو" to 0xFFFFB300, "Unuratu" to 0xFFFFB300,
        "دومینگز" to 0xFFEF4444, "Dominguez" to 0xFFEF4444,
        "اتزلی" to 0xFF2DD4BF, "Etzli" to 0xFF2DD4BF,
        // Resident Evil
        "ایتن" to 0xFF38BDF8, "Ethan" to 0xFF38BDF8,
        "میا" to 0xFFF472B6, "Mia" to 0xFFF472B6,
        "جک" to 0xFFEF4444, "Jack" to 0xFFEF4444,
        "مارگریت" to 0xFFFFB300, "Marguerite" to 0xFFFFB300,
        "لوکاس" to 0xFFA3E635, "Lucas" to 0xFFA3E635,
        "زویی" to 0xFF2DD4BF, "Zoe" to 0xFF2DD4BF,
        "اولین" to 0xFFC084FC, "Eveline" to 0xFFC084FC,
        "کریس" to 0xFF22C55E, "Chris" to 0xFF22C55E,
        "دوک" to 0xFFFFB300, "Duke" to 0xFFFFB300,
        "دیمیترسکو" to 0xFFEF4444, "Dimitrescu" to 0xFFEF4444,
        "هایزنبرگ" to 0xFFFF6D00, "Heisenberg" to 0xFFFF6D00,
        "میراندا" to 0xFFC084FC, "Miranda" to 0xFFC084FC,
        // Other classics
        "کریتوس" to 0xFFEF4444, "آترئوس" to 0xFF38BDF8,
        "گرالت" to 0xFFFACC15, "جانی" to 0xFFFF6D00,
        "الی" to 0xFF22C55E, "جوئل" to 0xFFFFB300,
        "مستر چیف" to 0xFF22C55E, "کورتانا" to 0xFF00E5FF
    )

    /**
     * Resolves a signature ARGB color for a speaker name with a deterministic vibrant fallback.
     */
    fun resolveSpeakerColorHex(speakerName: String): Long {
        val clean = speakerName.trim()
        SPEAKER_COLORS[clean]?.let { return it }
        val lower = clean.lowercase()
        SPEAKER_COLORS.entries.firstOrNull { (k, _) ->
            k.equals(clean, ignoreCase = true) || lower.contains(k.lowercase())
        }?.let { return it.value }
        val idx = abs(clean.hashCode()) % FALLBACK_PALETTE.size
        return FALLBACK_PALETTE[idx]
    }

    /**
     * Extracts (speakerWithColon, body) if the line starts with a character speaker prefix.
     */
    fun parseSpeakerLine(line: String): Pair<String, String>? {
        val match = SPEAKER_LINE_REGEX.matchEntire(line.trim()) ?: return null
        val speaker = match.groupValues[1].trim()
        val colon = match.groupValues[2]
        val body = match.groupValues[3].trim()
        // Ignore zone labels, numeric times (12:30), or overly generic words so only true speaker names get badge-colored
        if (speaker.length < 2 || speaker.count { it.isLetter() } < 2 || body.isEmpty()) return null
        if (speaker.equals("http", ignoreCase = true) || speaker.equals("https", ignoreCase = true)) return null
        return "$speaker$colon " to body
    }

    /**
     * Android TextView Spannable formatter (used by FloatingOverlayService).
     */
    fun formatSpannable(text: String, defaultTextColorInt: Int = AndroidColor.WHITE): CharSequence {
        if (text.isBlank()) return ""
        val lines = text.lines()
        val ssb = SpannableStringBuilder()
        lines.forEachIndexed { index, rawLine ->
            if (index > 0) ssb.append('\n')
            val line = rawLine.trim()
            if (line.isEmpty()) return@forEachIndexed

            val choiceMatch = CHOICE_PREFIX_REGEX.matchEntire(line)
            if (choiceMatch != null) {
                val badge = "${choiceMatch.groupValues[1]} "
                val body = choiceMatch.groupValues[2]
                val start = ssb.length
                ssb.append(badge)
                ssb.setSpan(
                    ForegroundColorSpan(CHOICE_BADGE_COLOR.toInt()),
                    start,
                    ssb.length,
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
                )
                ssb.setSpan(
                    StyleSpan(Typeface.BOLD),
                    start,
                    ssb.length,
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
                )
                ssb.append(body)
                return@forEachIndexed
            }

            val parsedSpeaker = parseSpeakerLine(line)
            if (parsedSpeaker != null) {
                val (speakerLabel, body) = parsedSpeaker
                val speakerColor = resolveSpeakerColorHex(speakerLabel.trimEnd(':', '：', ' ')).toInt()
                val start = ssb.length
                ssb.append(speakerLabel)
                ssb.setSpan(
                    ForegroundColorSpan(speakerColor),
                    start,
                    ssb.length,
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
                )
                ssb.setSpan(
                    StyleSpan(Typeface.BOLD),
                    start,
                    ssb.length,
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
                )
                val bodyStart = ssb.length
                ssb.append(body)
                ssb.setSpan(
                    ForegroundColorSpan(defaultTextColorInt),
                    bodyStart,
                    ssb.length,
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
                )
            } else {
                ssb.append(line)
            }
        }
        return ssb
    }

    /**
     * Jetpack Compose AnnotatedString formatter (used by XboxStreamPlayerScreen & UI cards).
     */
    fun formatAnnotatedString(text: String): AnnotatedString = buildAnnotatedString {
        if (text.isBlank()) return@buildAnnotatedString
        val lines = text.lines()
        lines.forEachIndexed { index, rawLine ->
            if (index > 0) append('\n')
            val line = rawLine.trim()
            if (line.isEmpty()) return@forEachIndexed

            val choiceMatch = CHOICE_PREFIX_REGEX.matchEntire(line)
            if (choiceMatch != null) {
                val badge = "${choiceMatch.groupValues[1]} "
                val body = choiceMatch.groupValues[2]
                pushStyle(SpanStyle(color = Color(CHOICE_BADGE_COLOR), fontWeight = FontWeight.ExtraBold))
                append(badge)
                pop()
                append(body)
                return@forEachIndexed
            }

            val parsedSpeaker = parseSpeakerLine(line)
            if (parsedSpeaker != null) {
                val (speakerLabel, body) = parsedSpeaker
                val speakerColor = Color(resolveSpeakerColorHex(speakerLabel.trimEnd(':', '：', ' ')))
                pushStyle(SpanStyle(color = speakerColor, fontWeight = FontWeight.ExtraBold))
                append(speakerLabel)
                pop()
                append(body)
            } else {
                append(line)
            }
        }
    }
}
