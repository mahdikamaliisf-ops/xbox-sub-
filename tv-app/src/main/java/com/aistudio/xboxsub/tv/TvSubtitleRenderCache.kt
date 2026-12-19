package com.aistudio.xboxsub.tv

import java.security.MessageDigest

/**
 * Result of evaluating whether a TV overlay [android.widget.TextView] needs a visual update.
 */
sealed class TvOverlayRenderDecision {
    /** Cached text content hash & visual style match what is already on screen: skip all View work. */
    data object SkipUnchanged : TvOverlayRenderDecision()

    /** Overlay transitioned from visible/unknown to hidden/empty: set visibility = GONE. */
    data object Hide : TvOverlayRenderDecision()

    /** Content and/or styling actually changed and requires applying the updated fields to the View. */
    data class Render(
        val text: String,
        val contentHash: String,
        val geometrySignature: String,
        val textChanged: Boolean,
        val styleChanged: Boolean,
        val geometryChanged: Boolean,
        val cachedFittedFontSizeSp: Float?
    ) : TvOverlayRenderDecision()
}

data class TvRenderCacheEntry(
    val isVisible: Boolean = false,
    val contentHash: String = "",
    val renderedText: String = "",
    val styleSignature: String = "",
    val geometrySignature: String = "",
    val fittedFontSizeSp: Float? = null
)

data class TvRenderCacheStats(
    val cacheHits: Long = 0L,
    val rendersTriggered: Long = 0L,
    val hidesTriggered: Long = 0L,
    val fontSizeCacheHits: Long = 0L
)

/**
 * Thread-safe, per-group visual state and auto-fit typography cache for XboxSub TV overlays.
 * Prevents redundant View invalidations, StaticLayout passes, and Drawable allocations until
 * the underlying subtitle text content or visible style actually changes.
 */
class TvSubtitleRenderCache(
    private val maxFontCacheEntries: Int = 48
) {
    private val entries = mutableMapOf<TvGroupType, TvRenderCacheEntry>()

    // LRU cache mapping "$contentHash|$geometrySignature" -> fitted font size in SP
    private val fittedFontSizeLru = object : LinkedHashMap<String, Float>(maxFontCacheEntries + 1, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Float>?): Boolean {
            return size > maxFontCacheEntries
        }
    }

    private var cacheHits: Long = 0L
    private var rendersTriggered: Long = 0L
    private var hidesTriggered: Long = 0L
    private var fontSizeCacheHits: Long = 0L

    @Synchronized
    fun evaluateGroup(
        group: TvGroupType,
        subtitle: TvGroupSubtitleState?,
        config: TvGroupStyleConfig,
        screenWidthPx: Int,
        screenHeightPx: Int,
        density: Float,
        scaledDensity: Float,
        actualViewVisible: Boolean = true
    ): TvOverlayRenderDecision {
        val prev = entries[group]

        if (!config.enabled || subtitle == null || subtitle.text.isBlank()) {
            val alreadyHidden = prev != null && !prev.isVisible && !actualViewVisible
            if (alreadyHidden) {
                cacheHits++
                return TvOverlayRenderDecision.SkipUnchanged
            }
            entries[group] = TvRenderCacheEntry(isVisible = false)
            hidesTriggered++
            return TvOverlayRenderDecision.Hide
        }

        val normalizedText = subtitle.text.trim()
        val incomingHash = subtitle.contentHash.ifBlank { computeContentHash(normalizedText) }
        val geometrySig = buildGeometrySignature(config, screenWidthPx, screenHeightPx, density, scaledDensity)
        val styleSig = buildStyleSignature(geometrySig, config)

        if (prev != null &&
            prev.isVisible &&
            actualViewVisible &&
            prev.contentHash == incomingHash &&
            prev.styleSignature == styleSig
        ) {
            cacheHits++
            return TvOverlayRenderDecision.SkipUnchanged
        }

        val textChanged = prev == null || prev.contentHash != incomingHash
        val styleChanged = prev == null || !prev.isVisible || !actualViewVisible || prev.styleSignature != styleSig
        val geometryChanged = prev == null || prev.geometrySignature != geometrySig

        val lruKey = fontCacheKey(incomingHash, geometrySig)
        val cachedFitted = if (!textChanged && !geometryChanged && prev?.fittedFontSizeSp != null) {
            fontSizeCacheHits++
            prev.fittedFontSizeSp
        } else {
            fittedFontSizeLru[lruKey]?.also { fontSizeCacheHits++ }
        }

        entries[group] = TvRenderCacheEntry(
            isVisible = true,
            contentHash = incomingHash,
            renderedText = normalizedText,
            styleSignature = styleSig,
            geometrySignature = geometrySig,
            fittedFontSizeSp = cachedFitted
        )
        rendersTriggered++

        return TvOverlayRenderDecision.Render(
            text = normalizedText,
            contentHash = incomingHash,
            geometrySignature = geometrySig,
            textChanged = textChanged,
            styleChanged = styleChanged,
            geometryChanged = geometryChanged,
            cachedFittedFontSizeSp = cachedFitted
        )
    }

    @Synchronized
    fun recordFittedFontSize(
        group: TvGroupType,
        contentHash: String,
        geometrySignature: String,
        fittedFontSizeSp: Float
    ) {
        fittedFontSizeLru[fontCacheKey(contentHash, geometrySignature)] = fittedFontSizeSp
        val current = entries[group]
        if (current != null && current.contentHash == contentHash && current.geometrySignature == geometrySignature) {
            entries[group] = current.copy(fittedFontSizeSp = fittedFontSizeSp)
        }
    }

    @Synchronized
    fun getCachedEntry(group: TvGroupType): TvRenderCacheEntry? = entries[group]

    @Synchronized
    fun getStats(): TvRenderCacheStats = TvRenderCacheStats(
        cacheHits = cacheHits,
        rendersTriggered = rendersTriggered,
        hidesTriggered = hidesTriggered,
        fontSizeCacheHits = fontSizeCacheHits
    )

    @Synchronized
    fun invalidateGroup(group: TvGroupType) {
        entries.remove(group)
    }

    @Synchronized
    fun invalidateAll() {
        entries.clear()
        fittedFontSizeLru.clear()
    }

    private fun fontCacheKey(contentHash: String, geometrySignature: String): String =
        "$contentHash|$geometrySignature"

    private fun buildGeometrySignature(
        cfg: TvGroupStyleConfig,
        screenWidthPx: Int,
        screenHeightPx: Int,
        density: Float,
        scaledDensity: Float
    ): String = buildString {
        append(screenWidthPx).append('x').append(screenHeightPx).append('|')
        append(density).append('|').append(scaledDensity).append('|')
        append(cfg.fontChoice.id).append('|')
        append(cfg.fontSizeSp).append('|')
        append(cfg.bgPaddingDp).append('|')
        append(cfg.xPercent).append('|')
        append(cfg.yPercent).append('|')
        append(cfg.widthPercent).append('|')
        append(cfg.heightPercent)
    }

    private fun buildStyleSignature(
        geometrySig: String,
        cfg: TvGroupStyleConfig
    ): String = buildString(geometrySig.length + 64) {
        append(geometrySig).append('|')
        append(cfg.textColorHex).append('|')
        append(cfg.bgColorHex).append('|')
        append(cfg.bgOpacity).append('|')
        append(cfg.hasBorder).append('|')
        append(cfg.borderColorHex).append('|')
        append(cfg.borderWidthDp).append('|')
        append(cfg.hasShadow).append('|')
        append(cfg.shadowRadiusDp)
    }

    companion object {
        private val WHITESPACE_RUN_REGEX = Regex("\\s+")
        private val INVISIBLE_NOISE_REGEX = Regex("[\u200B\u200E\u200F\uFEFF]+")
        private val SHA256_LOCAL = object : ThreadLocal<MessageDigest>() {
            override fun initialValue(): MessageDigest = MessageDigest.getInstance("SHA-256")
        }
        private val HEX_CHARS = "0123456789abcdef".toCharArray()

        /**
         * Normalizes subtitle text by collapsing whitespace runs and stripping invisible zero-width
         * control marks (while preserving Persian ZWNJ U+200C) with a fast-path for clean strings.
         */
        fun normalizeTextContent(raw: String): String {
            val trimmed = raw.trim()
            if (trimmed.isEmpty()) return ""
            var needsClean = false
            var prevSpace = false
            for (i in trimmed.indices) {
                val c = trimmed[i]
                if (c == '\u200B' || c == '\u200E' || c == '\u200F' || c == '\uFEFF' || c == '\n' || c == '\r' || c == '\t') {
                    needsClean = true
                    break
                }
                if (c == ' ') {
                    if (prevSpace) {
                        needsClean = true
                        break
                    }
                    prevSpace = true
                } else {
                    prevSpace = false
                }
            }
            if (!needsClean) return trimmed
            return trimmed
                .replace(INVISIBLE_NOISE_REGEX, "")
                .replace(WHITESPACE_RUN_REGEX, " ")
                .trim()
        }

        fun computeContentHash(raw: String): String {
            val normalized = normalizeTextContent(raw)
            if (normalized.isEmpty()) return ""
            val md = SHA256_LOCAL.get() ?: MessageDigest.getInstance("SHA-256")
            md.reset()
            val digest = md.digest(normalized.toByteArray(Charsets.UTF_8))
            val out = CharArray(32)
            for (i in 0 until 16) {
                val v = digest[i].toInt() and 0xFF
                out[i * 2] = HEX_CHARS[v ushr 4]
                out[i * 2 + 1] = HEX_CHARS[v and 0x0F]
            }
            return String(out)
        }
    }
}
