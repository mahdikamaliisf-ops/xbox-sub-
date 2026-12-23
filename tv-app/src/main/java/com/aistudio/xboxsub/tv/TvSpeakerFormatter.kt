package com.aistudio.xboxsub.tv

import android.graphics.Typeface
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.text.style.StyleSpan
import kotlin.math.abs

/**
 * Lightweight speaker & choice prefix highlighter for Android TV overlays.
 * Uses a zero-allocation fast-path when subtitle lines contain no speaker colon or choice prefix.
 */
object TvSpeakerFormatter {
    private val TV_SPEAKER_REGEX = Regex("^([\\u0600-\\u06FFa-zA-Z][\\u0600-\\u06FFa-zA-Z0-9\\u200c\\s]{1,21})([:：])\\s+(.+)$")
    private val TV_CHOICE_PREFIX_REGEX = Regex("^((?:[1-9]|[\\u06F1-\\u06F9])\\s*[.)\\-]|\\[?[A-D]\\]?\\s*[.)\\-])\\s*(.+)$")
    private val CHOICE_COLOR_INT = 0xFF00E5FF.toInt()

    private val SPEAKER_COLORS = mapOf(
        "مایکل" to 0xFF38BDF8.toInt(), "فرانکلین" to 0xFF22C55E.toInt(), "ترور" to 0xFFFF6D00.toInt(),
        "لستر" to 0xFFC084FC.toInt(), "لامار" to 0xFFFACC15.toInt(), "نیکو" to 0xFF38BDF8.toInt(),
        "رومن" to 0xFFFACC15.toInt(), "آرتور" to 0xFFFFB300.toInt(), "داچ" to 0xFFEF4444.toInt(),
        "جان" to 0xFF38BDF8.toInt(), "سیدی" to 0xFFF472B6.toInt(), "هوزیا" to 0xFFA3E635.toInt(),
        "مایکا" to 0xFFFF6D00.toInt(), "لارا" to 0xFF38BDF8.toInt(), "راث" to 0xFFFFB300.toInt(),
        "جونا" to 0xFF22C55E.toInt(), "جیکوب" to 0xFFFFB300.toInt(), "کنستانتین" to 0xFFEF4444.toInt(),
        "اونوراتو" to 0xFFFFB300.toInt(), "ایتن" to 0xFF38BDF8.toInt(), "میا" to 0xFFF472B6.toInt(),
        "جک" to 0xFFEF4444.toInt(), "مارگریت" to 0xFFFFB300.toInt(), "لوکاس" to 0xFFA3E635.toInt(),
        "زویی" to 0xFF2DD4BF.toInt(), "اولین" to 0xFFC084FC.toInt(), "کریس" to 0xFF22C55E.toInt(),
        "دوک" to 0xFFFFB300.toInt(), "دیمیترسکو" to 0xFFEF4444.toInt(), "هایزنبرگ" to 0xFFFF6D00.toInt(),
        "میراندا" to 0xFFC084FC.toInt(), "کریتوس" to 0xFFEF4444.toInt(), "گرالت" to 0xFFFACC15.toInt()
    )

    private val FALLBACK_COLORS = intArrayOf(
        0xFF38BDF8.toInt(),
        0xFFFFB300.toInt(),
        0xFF22C55E.toInt(),
        0xFFF472B6.toInt(),
        0xFFC084FC.toInt(),
        0xFFFF6D00.toInt(),
        0xFF2DD4BF.toInt()
    )

    fun resolveSpeakerColor(speaker: String): Int {
        return SPEAKER_COLORS[speaker] ?: FALLBACK_COLORS[abs(speaker.hashCode()) % FALLBACK_COLORS.size]
    }

    fun hasSpecialMarkup(text: String): Boolean {
        for (i in text.indices) {
            val c = text[i]
            if (c == ':' || c == '：' || c == '.' || c == ')' || c == '[') return true
        }
        return false
    }

    fun format(rawText: String, defaultColorInt: Int): CharSequence {
        if (rawText.isBlank()) return ""
        // Fast path: plain dialogue without speaker labels or choice numbering avoids regex + Spannable allocations.
        if (!hasSpecialMarkup(rawText)) return rawText

        val lines = rawText.lines()
        val ssb = SpannableStringBuilder()
        var appliedAnySpan = false

        lines.forEachIndexed { idx, rawLine ->
            if (idx > 0) ssb.append('\n')
            val line = rawLine.trim()
            if (line.isEmpty()) return@forEachIndexed

            if (line[0] == '[' || line[0].isDigit()) {
                val choiceMatch = TV_CHOICE_PREFIX_REGEX.matchEntire(line)
                if (choiceMatch != null) {
                    val start = ssb.length
                    ssb.append(choiceMatch.groupValues[1]).append(' ')
                    ssb.setSpan(ForegroundColorSpan(CHOICE_COLOR_INT), start, ssb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    ssb.setSpan(StyleSpan(Typeface.BOLD), start, ssb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    ssb.append(choiceMatch.groupValues[2])
                    appliedAnySpan = true
                    return@forEachIndexed
                }
            }

            if (line.indexOf(':') in 2..24 || line.indexOf('：') in 2..24) {
                val speakerMatch = TV_SPEAKER_REGEX.matchEntire(line)
                if (speakerMatch != null) {
                    val speaker = speakerMatch.groupValues[1].trim()
                    val colon = speakerMatch.groupValues[2]
                    val body = speakerMatch.groupValues[3].trim()
                    val letterCount = speaker.count { it.isLetter() }
                    if (speaker.length >= 2 && letterCount >= 2 && body.isNotEmpty() &&
                        !speaker.equals("http", ignoreCase = true) &&
                        !speaker.equals("https", ignoreCase = true)
                    ) {
                        val colorInt = resolveSpeakerColor(speaker)
                        val start = ssb.length
                        ssb.append(speaker).append(colon).append(' ')
                        ssb.setSpan(ForegroundColorSpan(colorInt), start, ssb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                        ssb.setSpan(StyleSpan(Typeface.BOLD), start, ssb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                        val bodyStart = ssb.length
                        ssb.append(body)
                        ssb.setSpan(ForegroundColorSpan(defaultColorInt), bodyStart, ssb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                        appliedAnySpan = true
                        return@forEachIndexed
                    }
                }
            }
            ssb.append(line)
        }
        return if (appliedAnySpan) ssb else rawText
    }
}
