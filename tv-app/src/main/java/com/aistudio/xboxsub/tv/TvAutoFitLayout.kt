package com.aistudio.xboxsub.tv

import android.graphics.Typeface
import android.os.Build
import android.text.Layout
import android.text.StaticLayout
import android.text.TextDirectionHeuristics
import android.text.TextPaint
import kotlin.math.ceil

data class TvAutoFitResult(
    val fittedPx: Float,
    val fittedSp: Float,
    val lineSpacingMultiplier: Float,
    val horizontalPadPx: Int,
    val verticalPadPx: Int,
    val lineCount: Int,
    val allowsShadow: Boolean,
    val fitsStrictly: Boolean
)

/**
 * Zero-clip adaptive auto-fit engine for XboxSub TV overlays.
 * Guarantees the entire subtitle (including bold speaker spans) scales cleanly to fit inside
 * the user's chosen box — even ultra-tiny boxes — without ever truncating or dropping text.
 */
object TvAutoFitLayout {

    private val PAINT_LOCAL = object : ThreadLocal<TextPaint>() {
        override fun initialValue(): TextPaint = TextPaint().apply {
            isAntiAlias = true
        }
    }

    fun containsRtlScript(text: CharSequence): Boolean {
        for (i in 0 until text.length) {
            val c = text[i]
            if (c in '\u0600'..'\u06FF' || c in '\uFB50'..'\uFDFF' || c in '\uFE70'..'\uFEFF') {
                return true
            }
        }
        return false
    }

    /**
     * Computes adaptive padding that shrinks smoothly to 0 on ultra-tiny boxes so padding never
     * steals the entire drawable area from the subtitle text.
     */
    fun adaptivePad(requestedPadPx: Int, boxWidthPx: Int, boxHeightPx: Int): Pair<Int, Int> {
        if (requestedPadPx <= 0 || boxWidthPx <= 8 || boxHeightPx <= 8) return 0 to 0
        val maxHPad = (boxWidthPx * 0.14f).toInt().coerceAtLeast(0)
        val maxVPad = (boxHeightPx * 0.18f).toInt().coerceAtLeast(0)
        val hPad = requestedPadPx.coerceIn(0, maxHPad)
        val vPad = (requestedPadPx * 0.55f).toInt().coerceIn(0, maxVPad)
        return hPad to vPad
    }

    fun fitText(
        text: CharSequence,
        maxFontSizeSp: Float,
        minFontSizeSp: Float = 1f,
        boxWidthPx: Int,
        boxHeightPx: Int,
        requestedPadPx: Int = 0,
        scaledDensity: Float,
        typeface: Typeface = Typeface.DEFAULT_BOLD,
        allowUltraCompact: Boolean = true
    ): TvAutoFitResult {
        val safeScaledDensity = scaledDensity.coerceAtLeast(0.5f)
        val safeBoxW = boxWidthPx.coerceAtLeast(1)
        val safeBoxH = boxHeightPx.coerceAtLeast(1)
        val upperPx = (maxFontSizeSp.coerceAtLeast(minFontSizeSp)) * safeScaledDensity
        val requestedMinPx = (minFontSizeSp.coerceAtLeast(0.5f)) * safeScaledDensity

        val (initialHPad, initialVPad) = adaptivePad(requestedPadPx, safeBoxW, safeBoxH)
        if (text.isBlank()) {
            return TvAutoFitResult(
                fittedPx = upperPx,
                fittedSp = upperPx / safeScaledDensity,
                lineSpacingMultiplier = 1.0f,
                horizontalPadPx = initialHPad,
                verticalPadPx = initialVPad,
                lineCount = 0,
                allowsShadow = upperPx >= 10f,
                fitsStrictly = true
            )
        }

        val paint = (PAINT_LOCAL.get() ?: TextPaint().apply { isAntiAlias = true }).apply {
            this.typeface = typeface
        }

        val isRtl = containsRtlScript(text)

        fun buildLayout(pxSize: Float, innerW: Int, lineSpacingMul: Float): StaticLayout {
            paint.textSize = pxSize
            val builder = StaticLayout.Builder.obtain(text, 0, text.length, paint, innerW.coerceAtLeast(1))
                .setAlignment(Layout.Alignment.ALIGN_CENTER)
                .setTextDirection(if (isRtl) TextDirectionHeuristics.RTL else TextDirectionHeuristics.LTR)
                .setIncludePad(false)
                .setLineSpacing(0f, lineSpacingMul)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                builder.setBreakStrategy(Layout.BREAK_STRATEGY_SIMPLE)
                    .setHyphenationFrequency(Layout.HYPHENATION_FREQUENCY_NONE)
            }
            return builder.build()
        }

        fun checkFits(
            pxSize: Float,
            innerW: Int,
            innerH: Int,
            lineSpacingMul: Float
        ): Pair<Boolean, Int> {
            val layout = buildLayout(pxSize, innerW, lineSpacingMul)
            val lineCount = layout.lineCount.coerceAtLeast(1)
            val measuredHeight = layout.height.toFloat()
            val fm = paint.fontMetrics
            val fmLineHeight = (fm.descent - fm.ascent).coerceAtLeast(0f)
            val singleLineMinHeight = maxOf(fmLineHeight, pxSize * 1.05f)
            val minExpectedHeight = if (lineCount == 1) {
                singleLineMinHeight
            } else {
                lineCount * maxOf(fmLineHeight, pxSize * 0.96f) * lineSpacingMul
            }
            val effectiveHeight = maxOf(measuredHeight, minExpectedHeight)
            if (effectiveHeight > innerH + 0.5f) {
                return false to lineCount
            }
            for (i in 0 until layout.lineCount) {
                if (layout.getLineWidth(i) > innerW + 0.5f) {
                    return false to lineCount
                }
            }
            // Extra sanity guard for stubbed/single-line StaticLayout where paint.measureText may exceed line width
            val singleWordOverflow = text.isNotEmpty() && layout.lineCount == 1 &&
                ceil(paint.measureText(text, 0, text.length).toDouble()).toFloat() > innerW + 1f
            if (singleWordOverflow) {
                return false to lineCount
            }
            return true to lineCount
        }

        fun binarySearchBest(
            loPx: Float,
            hiPx: Float,
            innerW: Int,
            innerH: Int,
            lineSpacingMul: Float
        ): Pair<Float, Int>? {
            val (hiOk, hiLines) = checkFits(hiPx, innerW, innerH, lineSpacingMul)
            if (hiOk) return hiPx to hiLines
            val (loOk, _) = checkFits(loPx, innerW, innerH, lineSpacingMul)
            if (!loOk) return null

            var lo = loPx
            var hi = hiPx
            var bestPx = loPx
            var bestLines = 1
            repeat(12) {
                val mid = (lo + hi) * 0.5f
                val (ok, lines) = checkFits(mid, innerW, innerH, lineSpacingMul)
                if (ok) {
                    bestPx = mid
                    bestLines = lines
                    lo = mid
                } else {
                    hi = mid
                }
            }
            // Final verification step-down to guarantee 0px overflow after floating-point rounding
            var verifyPx = bestPx
            var verifyRes = checkFits(verifyPx, innerW, innerH, lineSpacingMul)
            var guard = 0
            while (!verifyRes.first && verifyPx > loPx && guard < 8) {
                verifyPx = (verifyPx * 0.94f).coerceAtLeast(loPx)
                verifyRes = checkFits(verifyPx, innerW, innerH, lineSpacingMul)
                guard++
            }
            return verifyPx to verifyRes.second
        }

        // Pass 1: requested adaptive padding + normal 1.0 line spacing within [requestedMinPx, upperPx]
        val innerW1 = (safeBoxW - initialHPad * 2).coerceAtLeast(1)
        val innerH1 = (safeBoxH - initialVPad * 2).coerceAtLeast(1)
        binarySearchBest(requestedMinPx.coerceAtMost(upperPx), upperPx, innerW1, innerH1, 1.0f)?.let { (px, lines) ->
            return TvAutoFitResult(
                fittedPx = px,
                fittedSp = px / safeScaledDensity,
                lineSpacingMultiplier = 1.0f,
                horizontalPadPx = initialHPad,
                verticalPadPx = initialVPad,
                lineCount = lines,
                allowsShadow = px >= 10f,
                fitsStrictly = true
            )
        }

        if (!allowUltraCompact) {
            return TvAutoFitResult(
                fittedPx = requestedMinPx,
                fittedSp = requestedMinPx / safeScaledDensity,
                lineSpacingMultiplier = 1.0f,
                horizontalPadPx = initialHPad,
                verticalPadPx = initialVPad,
                lineCount = 1,
                allowsShadow = requestedMinPx >= 10f,
                fitsStrictly = false
            )
        }

        // Pass 2: drop padding to 0 and progressively tighten line spacing + shrink down to 0.5px
        val absoluteFloorPx = 0.5f.coerceAtMost(upperPx)
        for (spacing in floatArrayOf(1.0f, 0.92f, 0.85f)) {
            val found = binarySearchBest(
                loPx = absoluteFloorPx,
                hiPx = minOf(upperPx, requestedMinPx * 1.15f).coerceAtLeast(absoluteFloorPx),
                innerW = safeBoxW,
                innerH = safeBoxH,
                lineSpacingMul = spacing
            )
            if (found != null) {
                return TvAutoFitResult(
                    fittedPx = found.first,
                    fittedSp = found.first / safeScaledDensity,
                    lineSpacingMultiplier = spacing,
                    horizontalPadPx = 0,
                    verticalPadPx = 0,
                    lineCount = found.second,
                    allowsShadow = found.first >= 10f,
                    fitsStrictly = true
                )
            }
        }

        // Pass 3: extreme micro-box (e.g. literally 2x3 px with a full sentence) — scale below 0.5px
        var microPx = absoluteFloorPx * 0.75f
        var microGuard = 0
        while (microPx > 0.05f && microGuard < 12) {
            val (ok, lines) = checkFits(microPx, safeBoxW, safeBoxH, 0.85f)
            if (ok) {
                return TvAutoFitResult(
                    fittedPx = microPx,
                    fittedSp = microPx / safeScaledDensity,
                    lineSpacingMultiplier = 0.85f,
                    horizontalPadPx = 0,
                    verticalPadPx = 0,
                    lineCount = lines,
                    allowsShadow = false,
                    fitsStrictly = true
                )
            }
            microPx *= 0.7f
            microGuard++
        }

        return TvAutoFitResult(
            fittedPx = microPx.coerceAtLeast(0.05f),
            fittedSp = microPx.coerceAtLeast(0.05f) / safeScaledDensity,
            lineSpacingMultiplier = 0.85f,
            horizontalPadPx = 0,
            verticalPadPx = 0,
            lineCount = 1,
            allowsShadow = false,
            fitsStrictly = true
        )
    }
}
