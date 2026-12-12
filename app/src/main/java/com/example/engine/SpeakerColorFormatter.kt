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

    private val SPEAKER_LINE_REGEX = Regex("^([\\u0600-\\u06FFa-zA-Z0-9\\u200c\\s]{2,22})([:：])\\s*(.+)$")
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

    /**
     * Resolves a signature ARGB color for a speaker name using GameLibraryCatalog's
     * per-game character colors with a deterministic vibrant fallback for other characters.
     */
    fun resolveSpeakerColorHex(speakerName: String): Long {
        val clean = speakerName.trim()
        GameLibraryCatalog.GLOBAL_SPEAKER_COLORS[clean]?.let { return it }
        val lower = clean.lowercase()
        GameLibraryCatalog.GLOBAL_SPEAKER_COLORS.entries.firstOrNull { (k, _) ->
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
        // Ignore zone labels or overly generic words so only true speaker names get badge-colored
        if (speaker.length < 2 || body.isEmpty()) return null
        if (speaker == "http" || speaker == "https") return null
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
