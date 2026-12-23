package com.example.engine

import com.example.model.ZoneConfig
import com.example.model.ZoneGroup
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

data class ZoneStabilityDecision(
    val zoneId: Int,
    val group: ZoneGroup,
    val sequenceNumber: Long,
    val normalizedText: String,
    val contentHash: String,
    val shouldTranslate: Boolean,
    val shouldSpeak: Boolean,
    val shouldClearOverlay: Boolean
)

/**
 * TranslaCat-inspired OCR stability & deduplication coordinator:
 * - Non-blocking backpressure guard for camera/screen capture frames
 * - Deterministic state-stable hashing (`contentHash`) across canonicalized OCR output
 * - Configurable debouncing (`debounceMs`) + 2-frame consensus to lock out transient flicker
 * - Suppresses identical/1-char jitter across frames so active translations never flicker or re-translate
 * - Transient hold (200ms..4000ms) so brief frame drops keep current subtitle alive
 * - Allows TTS on ZoneGroup.SUBTITLE and ZoneGroup.FREE while keeping GUIDE/OBJECTIVE silent
 */
class TextStabilityCoordinator {

    private data class ZoneTrackState(
        var activeContentHash: String? = null,
        var activeCanonicalText: String? = null,
        var activeRawText: String? = null,
        var missingSinceMs: Long? = null,
        var lastSequenceSent: Long = 0L,
        var pendingContentHash: String? = null,
        var pendingCanonicalText: String? = null,
        var pendingRawText: String? = null,
        var pendingFirstSeenMs: Long = 0L,
        var pendingCount: Int = 0
    )

    private val sequenceGenerator = AtomicLong(1L)
    private val isFrameBusy = AtomicBoolean(false)
    private val frameSlotAcquiredAtMs = AtomicLong(0L)
    private val frameSlotTokenGen = AtomicLong(0L)
    private val activeFrameSlotToken = AtomicLong(0L)
    private val zoneStates = ConcurrentHashMap<Int, ZoneTrackState>()

    fun isFrameSlotBusy(nowMs: Long = System.currentTimeMillis()): Boolean {
        if (!isFrameBusy.get()) return false
        val acquiredAt = frameSlotAcquiredAtMs.get()
        if (acquiredAt > 0L && (nowMs - acquiredAt) > STUCK_FRAME_SLOT_TIMEOUT_MS) {
            return false
        }
        return true
    }

    fun tryAcquireFrameSlot(nowMs: Long = System.currentTimeMillis()): Boolean =
        tryAcquireFrameSlotToken(nowMs) > 0L

    fun tryAcquireFrameSlotToken(nowMs: Long = System.currentTimeMillis()): Long {
        if (isFrameBusy.compareAndSet(false, true)) {
            val token = frameSlotTokenGen.incrementAndGet()
            activeFrameSlotToken.set(token)
            frameSlotAcquiredAtMs.set(nowMs)
            return token
        }
        val acquiredAt = frameSlotAcquiredAtMs.get()
        if (acquiredAt > 0L && (nowMs - acquiredAt) > STUCK_FRAME_SLOT_TIMEOUT_MS) {
            // Reclaim a stalled frame slot atomically so OCR pipeline can never freeze forever
            if (frameSlotAcquiredAtMs.compareAndSet(acquiredAt, nowMs)) {
                val token = frameSlotTokenGen.incrementAndGet()
                activeFrameSlotToken.set(token)
                isFrameBusy.set(true)
                return token
            }
        }
        return 0L
    }

    fun releaseFrameSlot(token: Long = 0L) {
        if (token > 0L && activeFrameSlotToken.get() != token) {
            return
        }
        activeFrameSlotToken.set(0L)
        frameSlotAcquiredAtMs.set(0L)
        isFrameBusy.set(false)
    }

    fun getActiveHash(zoneId: Int): String? = zoneStates[zoneId]?.activeContentHash

    fun getActiveText(zoneId: Int): String? = zoneStates[zoneId]?.activeRawText

    /**
     * Clears the committed active hash for a single zone (for example when a network/translation
     * error occurred) so the very next OCR frame automatically retries translating it.
     */
    fun invalidateZone(zoneId: Int) {
        zoneStates[zoneId]?.let { st ->
            st.activeContentHash = null
            st.activeCanonicalText = null
            st.activeRawText = null
            st.missingSinceMs = null
        }
    }

    fun evaluateZoneObservation(
        zone: ZoneConfig,
        filteredText: String?,
        transientHoldMs: Long,
        globalTtsEnabled: Boolean,
        nowMs: Long = System.currentTimeMillis(),
        requireConsensus: Boolean = false,
        debounceMs: Long = DEFAULT_SETTLE_DELAY_MS,
        isInstantPackVerified: Boolean = false
    ): ZoneStabilityDecision? {
        val state = zoneStates.getOrPut(zone.id) { ZoneTrackState() }
        val clean = filteredText?.trim()?.takeIf { it.isNotEmpty() }

        if (clean == null) {
            state.pendingContentHash = null
            state.pendingCanonicalText = null
            state.pendingRawText = null
            state.pendingFirstSeenMs = 0L
            state.pendingCount = 0
            if (state.activeCanonicalText != null) {
                val startedMissing = state.missingSinceMs
                if (startedMissing == null) {
                    state.missingSinceMs = nowMs
                    return null
                }
                val holdWindow = transientHoldMs.coerceIn(200L, 4000L)
                if ((nowMs - startedMissing) >= holdWindow) {
                    state.activeContentHash = null
                    state.activeCanonicalText = null
                    state.activeRawText = null
                    state.missingSinceMs = null
                    val seq = sequenceGenerator.getAndIncrement()
                    state.lastSequenceSent = seq
                    return ZoneStabilityDecision(
                        zoneId = zone.id,
                        group = zone.group,
                        sequenceNumber = seq,
                        normalizedText = "",
                        contentHash = "",
                        shouldTranslate = false,
                        shouldSpeak = false,
                        shouldClearOverlay = true
                    )
                }
            }
            return null
        }

        // Text is present; cancel any transient disappearance timer
        state.missingSinceMs = null
        val canonical = canonicalizeForComparison(clean)
        val contentHash = computeContentHash(canonical)
        val prevHash = state.activeContentHash
        val prevCanonical = state.activeCanonicalText

        // At high scan rates (15-20 FPS), progressive typewriter/fade-in subtitles grow character-by-character
        // ("Hello" -> "Hello, how" -> "Hello, how are you?"). Coalesce strict prefix growth briefly (~110ms)
        // so we emit one clean final sentence instead of 5 partial bursts.
        val isProgressiveGrowth = prevCanonical != null &&
            prevCanonical.length >= 4 &&
            canonical.length > prevCanonical.length &&
            canonical.startsWith(prevCanonical)

        if (prevHash != null && prevCanonical != null) {
            // 1. Exact hash or near-identical OCR jitter
            if (prevHash == contentHash || isEquivalentText(prevCanonical, canonical)) {
                clearPending(state)
                return null
            }

            // 2. Fade-out Shrink Guard: if active subtitle fades out from the end
            // (activePrefix.length >= 8 && newPrefix.length >= 3 && activePrefix.startsWith(newPrefix)), suppress it.
            if (prevCanonical.length >= 8 && canonical.length >= 3 && prevCanonical.startsWith(canonical)) {
                clearPending(state)
                return null
            }

            // 3. Anti-Flicker Trigram & Broken-Artifact Jitter Guards (unless exact pack cue verified)
            if (!isInstantPackVerified) {
                if (!isProgressiveGrowth) {
                    val triSim = computeTrigramDice(prevCanonical, canonical)
                    if (triSim >= JITTER_TRIGRAM_SUPPRESS_THRESHOLD) {
                        clearPending(state)
                        return null
                    }
                }
                if (OcrTextPipeline.hasBrokenHyphenArtifact(clean) &&
                    computeSimilarity(prevCanonical, canonical) >= BROKEN_ARTIFACT_SIM_THRESHOLD
                ) {
                    clearPending(state)
                    return null
                }
            }
        }

        val clampedDebounce = debounceMs.coerceIn(0L, 2000L)
        val isTinyFragmentOverLongActive = prevCanonical != null &&
            prevCanonical.length >= 12 &&
            canonical.length <= 5 &&
            !canonical.contains(' ')

        // Hold-Until-Verified Stabilization:
        // NEVER trust OCR confidence == 1.0 to skip stabilization.
        // ONLY allow 0ms instant commit when `isInstantPackVerified == true`.
        val baseSettleMs = if (isInstantPackVerified) {
            0L
        } else {
            maxOf(clampedDebounce, MIN_HOLD_SETTLE_MS)
        }
        val effectiveDebounce = if (isInstantPackVerified) {
            0L
        } else if (isProgressiveGrowth) {
            maxOf(baseSettleMs, 110L)
        } else {
            baseSettleMs
        }
        val needsBuffering = !isInstantPackVerified && (requireConsensus || effectiveDebounce > 0L || isTinyFragmentOverLongActive)

        val committedRaw: String
        val committedCanonical: String
        val committedHash: String
        if (needsBuffering) {
            val prevPendingHash = state.pendingContentHash
            val prevPendingCanon = state.pendingCanonicalText
            val matchesPending = prevPendingHash != null && (
                prevPendingHash == contentHash ||
                    (prevPendingCanon != null && isEquivalentText(prevPendingCanon, canonical))
                )
            val isExtendingPending = prevPendingCanon != null &&
                prevPendingCanon.length >= 4 &&
                canonical.length > prevPendingCanon.length &&
                canonical.startsWith(prevPendingCanon)

            if (matchesPending) {
                state.pendingCount += 1
                state.pendingRawText = clean
                val consensusMet = !requireConsensus || state.pendingCount >= 2
                val debounceElapsed = (nowMs - state.pendingFirstSeenMs) >= effectiveDebounce
                if (!consensusMet || !debounceElapsed) {
                    return null
                }
                committedRaw = state.pendingRawText ?: clean
                committedCanonical = state.pendingCanonicalText ?: canonical
                committedHash = state.pendingContentHash ?: contentHash
            } else if (isExtendingPending) {
                // Still typing/fading in: advance pending buffer and wait briefly for sentence completion
                state.pendingContentHash = contentHash
                state.pendingCanonicalText = canonical
                state.pendingRawText = clean
                state.pendingFirstSeenMs = nowMs
                state.pendingCount = 1
                return null
            } else {
                state.pendingContentHash = contentHash
                state.pendingCanonicalText = canonical
                state.pendingRawText = clean
                state.pendingFirstSeenMs = nowMs
                state.pendingCount = 1
                return null
            }
        } else {
            committedRaw = clean
            committedCanonical = canonical
            committedHash = contentHash
        }

        clearPending(state)
        state.activeContentHash = committedHash
        state.activeCanonicalText = committedCanonical
        state.activeRawText = committedRaw
        val seq = sequenceGenerator.getAndIncrement()
        state.lastSequenceSent = seq

        // Allow TTS on SUBTITLE and FREE zones (keeps GUIDE / OBJECTIVE silent to prevent HUD chatter)
        val allowTts = globalTtsEnabled &&
            zone.ttsEnabled &&
            (zone.group == ZoneGroup.SUBTITLE || zone.group == ZoneGroup.FREE)

        return ZoneStabilityDecision(
            zoneId = zone.id,
            group = zone.group,
            sequenceNumber = seq,
            normalizedText = committedRaw,
            contentHash = committedHash,
            shouldTranslate = true,
            shouldSpeak = allowTts,
            shouldClearOverlay = false
        )
    }

    private fun clearPending(state: ZoneTrackState) {
        state.pendingContentHash = null
        state.pendingCanonicalText = null
        state.pendingRawText = null
        state.pendingFirstSeenMs = 0L
        state.pendingCount = 0
    }

    fun resetAll() {
        zoneStates.clear()
        activeFrameSlotToken.set(0L)
        frameSlotAcquiredAtMs.set(0L)
        isFrameBusy.set(false)
    }

    fun nextManualSequence(): Long = sequenceGenerator.getAndIncrement()

    fun advanceSequencePast(minExclusive: Long) {
        while (true) {
            val current = sequenceGenerator.get()
            val target = minExclusive + 1L
            if (current >= target) return
            if (sequenceGenerator.compareAndSet(current, target)) return
        }
    }

    companion object {
        const val MIN_HOLD_SETTLE_MS = 60L
        const val DEFAULT_SETTLE_DELAY_MS = 70L
        const val MAX_HOLD_SETTLE_MS = 95L
        const val STUCK_FRAME_SLOT_TIMEOUT_MS = 5_000L
        const val JITTER_TRIGRAM_SUPPRESS_THRESHOLD = 0.72f
        const val BROKEN_ARTIFACT_SIM_THRESHOLD = 0.40f

        fun canonicalizeForComparison(text: String): String {
            return text.lowercase()
                .replace(Regex("[^\\p{L}\\p{Nd}\\s']"), " ")
                .replace(Regex("\\s{2,}"), " ")
                .trim()
        }

        fun computeContentHash(canonical: String): String {
            val normalized = stripLeadingSingleCharNoise(canonical)
            if (normalized.isEmpty()) return ""
            val md = MessageDigest.getInstance("SHA-256")
            return md.digest(normalized.toByteArray(Charsets.UTF_8))
                .take(8)
                .joinToString("") { "%02x".format(it) }
        }

        private fun stripLeadingSingleCharNoise(canonical: String): String {
            return canonical.replace(Regex("^[qo0cx]\\s+(?=[a-z0-9]{3,})"), "").trim()
        }

        fun computeTrigramDice(a: String, b: String): Float {
            if (a.length < 3 || b.length < 3) return 0f
            return SubtitleScriptEngine.computeTrigramDice(a, b)
        }

        /**
         * Computes `max(wordScore, trigramDice * 0.92f)` for strings >= 10 chars so 1-2 char OCR jitter
         * or merged words (`hatkid` vs `That kid`, `litie` vs `little`) score > 0.80 and never re-trigger translation.
         */
        fun computeSimilarity(a: String, b: String): Float {
            val normA = stripLeadingSingleCharNoise(a)
            val normB = stripLeadingSingleCharNoise(b)
            if (normA == normB && normA.isNotEmpty()) return 1f
            if (normA.isEmpty() || normB.isEmpty()) return 0f

            val wordsA = normA.split(' ').filter { it.isNotEmpty() }.toSet()
            val wordsB = normB.split(' ').filter { it.isNotEmpty() }.toSet()
            val commonWords = wordsA.count { it in wordsB }
            val unionWords = wordsA.size + wordsB.size - commonWords
            val wordScore = if (unionWords > 0) commonWords.toFloat() / unionWords.toFloat() else 0f

            return if (maxOf(normA.length, normB.length) >= 10) {
                val tri = computeTrigramDice(normA, normB)
                maxOf(wordScore, tri * 0.92f)
            } else {
                wordScore
            }
        }

        fun isEquivalentText(a: String, b: String): Boolean {
            if (a == b) return true
            if (a.isEmpty() || b.isEmpty()) return false
            val normA = stripLeadingSingleCharNoise(a)
            val normB = stripLeadingSingleCharNoise(b)
            if (normA == normB && normA.isNotEmpty()) return true
            if (maxOf(normA.length, normB.length) >= 10) {
                val sim = computeSimilarity(normA, normB)
                if (sim >= 0.80f) return true
            }
            val maxLen = maxOf(normA.length, normB.length)
            if (kotlin.math.abs(normA.length - normB.length) > 3) return false
            // Tolerate small 1-character OCR flicker on labels/sentences >= 5 chars
            if (maxLen >= 5) {
                val dist = boundedLevenshtein(normA, normB, limit = 2)
                return dist <= 1
            }
            return false
        }

        private fun boundedLevenshtein(s1: String, s2: String, limit: Int): Int {
            val n = s1.length
            val m = s2.length
            if (kotlin.math.abs(n - m) > limit) return limit + 1
            var prev = IntArray(m + 1) { it }
            var curr = IntArray(m + 1)
            for (i in 1..n) {
                curr[0] = i
                var rowMin = curr[0]
                for (j in 1..m) {
                    val cost = if (s1[i - 1] == s2[j - 1]) 0 else 1
                    curr[j] = minOf(prev[j] + 1, curr[j - 1] + 1, prev[j - 1] + cost)
                    if (curr[j] < rowMin) rowMin = curr[j]
                }
                if (rowMin > limit) return limit + 1
                val tmp = prev
                prev = curr
                curr = tmp
            }
            return prev[m]
        }
    }
}
