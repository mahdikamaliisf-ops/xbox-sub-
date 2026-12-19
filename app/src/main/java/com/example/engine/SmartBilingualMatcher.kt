package com.example.engine

import com.example.model.ZoneGroup
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * The 10 explicit intelligent rules used by [SmartBilingualMatcher] to recognize English OCR
 * text from a loaded bilingual (EN <-> FA) subtitle file and overlay its Persian equivalent
 * immediately—without calling any live translator and without scanning full lines unnecessarily.
 */
enum class BilingualMatchRule(
    val number: Int,
    val id: String,
    val titleFa: String,
    val shortSummaryFa: String
) {
    HOT_LRU_CACHE(
        number = 1,
        id = "hot_lru_cache",
        titleFa = "قانون ۱: حافظه داغ آنی (LRU)",
        shortSummaryFa = "تطبیق ۰ms فریم‌های تکراری و لرزش‌های خفیف بدون جستجوی مجدد"
    ),
    SEQUENTIAL_LOOKAHEAD(
        number = 2,
        id = "sequential_lookahead",
        titleFa = "قانون ۲: پیش‌بینی متوالی (۱ تا ۸ خط جلوتر)",
        shortSummaryFa = "پس از درک ترتیب صحنه، فقط با ۲-۳ کلمه ساده خط بعدی را می‌شناسد"
    ),
    HEAD_ANCHOR_PREFIX(
        number = 3,
        id = "head_anchor_prefix",
        titleFa = "قانون ۳: سرخط کوتاه ۲ و ۳ کلمه‌ای",
        shortSummaryFa = "اسکن سریع چند کلمه ابتدایی به‌جای بررسی کل جمله"
    ),
    RARE_KEYWORD_FINGERPRINT(
        number = 4,
        id = "rare_keyword_fingerprint",
        titleFa = "قانون ۴: اثرانگشت کلمات کمیاب (IDF)",
        shortSummaryFa = "شناسایی خط درست فقط از روی ۲-۴ کلمه خاص و غیرتکراری"
    ),
    EXACT_NORMALIZED(
        number = 5,
        id = "exact_normalized",
        titleFa = "قانون ۵: تطبیق مستقیم O(1)",
        shortSummaryFa = "جستجوی فوری هش‌شده پس از پاکسازی علائم و فاصله‌ها"
    ),
    OCR_CONFUSION_FOLDING(
        number = 6,
        id = "ocr_confusion_folding",
        titleFa = "قانون ۶: تصحیح خطای OCR و حذف گوینده",
        shortSummaryFa = "رفع اشتباهات حروف (rn↔m، vv↔w، 0↔o، 1↔l، 5↔s، 8↔b، cl↔d)"
    ),
    SLIDING_SUBSTRING(
        number = 7,
        id = "sliding_substring",
        titleFa = "قانون ۷: زیررشته لغزنده (متن بریده)",
        shortSummaryFa = "شناسایی دیالوگ حتی وقتی ابتدا یا انتهای متن بریده شده باشد"
    ),
    SCENE_CLUSTER_BRANCH(
        number = 8,
        id = "scene_cluster_branch",
        titleFa = "قانون ۸: خوشه صحنه و شاخه‌های دیالوگ",
        shortSummaryFa = "بررسی محدوده -۱۲..+۴۵ و اولویت نزدیک‌ترین تکرار در صحنه فعلی"
    ),
    TIME_RHYTHM_BIAS(
        number = 9,
        id = "time_rhythm_bias",
        titleFa = "قانون ۹: قفل زمانی و ریتم صحنه",
        shortSummaryFa = "اولویت‌دهی به خطوط نزدیک زمان فعلی (±۴۵ ثانیه)"
    ),
    ANTI_HIJACK_ZONE_GUARD(
        number = 10,
        id = "anti_hijack_zone_guard",
        titleFa = "قانون ۱۰: محافظ ضدربایش و ناحیه",
        shortSummaryFa = "جلوگیری از خطای جملات کوتاه، تطبیق ناحیه و آستانه تطبیقی طول"
    )
}

internal data class SmartMatchResult(
    val cue: SubtitleScriptCue,
    val confidence: Float,
    val isInstantPackVerified: Boolean,
    val rule: BilingualMatchRule,
    val latencyUs: Long
)

/**
 * Cohesive, allocation-conscious 10-rule bilingual matching engine.
 * Designed so once a scene anchor or short line head is established, only a few simple words
 * need to be checked to immediately resolve the paired Persian translation offline.
 */
class SmartBilingualMatcher(
    private val maxHotCacheEntries: Int = 64
) {
    private val hotCacheLock = Any()
    private val hotLruCache = object : LinkedHashMap<String, Int>(maxHotCacheEntries + 1, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Int>?): Boolean =
            size > maxHotCacheEntries
    }

    @Volatile
    private var ruleHitCounts = IntArray(BilingualMatchRule.entries.size)

    fun clearRuntimeCaches() {
        synchronized(hotCacheLock) {
            hotLruCache.clear()
        }
        ruleHitCounts = IntArray(BilingualMatchRule.entries.size)
    }

    fun getRuleHitSnapshot(): Map<Int, Int> {
        val counts = ruleHitCounts
        val map = LinkedHashMap<Int, Int>(BilingualMatchRule.entries.size)
        for (rule in BilingualMatchRule.entries) {
            val c = counts.getOrNull(rule.ordinal) ?: 0
            if (c > 0) map[rule.number] = c
        }
        return map
    }

    private fun incrementRuleHit(rule: BilingualMatchRule) {
        val arr = ruleHitCounts
        if (rule.ordinal in arr.indices) {
            arr[rule.ordinal] += 1
        }
    }

    private fun cacheHotKey(key: String, cueIndex: Int) {
        synchronized(hotCacheLock) {
            hotLruCache[key] = cueIndex
        }
    }

    private fun hotCacheKey(normQuery: String, zoneGroupHint: ZoneGroup?): String =
        "${zoneGroupHint?.id ?: "*"}|$normQuery"

    /**
     * Read-only fast probe (<0.2ms) for instant pack verification without mutating anchor/stats.
     */
    fun peekInstantMatch(
        snapshot: List<SubtitleScriptCue>,
        predictedNextIndices: IntArray,
        exactSourceIndex: Map<String, List<Int>>,
        ocrText: String,
        zoneGroupHint: ZoneGroup?
    ): Boolean {
        if (snapshot.isEmpty()) return false
        val normQuery = normalizeForMatching(ocrText)
        if (normQuery.length < 3) return false
        val queryTokens = tokenizeNormalized(normQuery)
        if (queryTokens.isEmpty()) return false

        // Rule 1: Hot LRU check (read-only)
        val cachedIdx = synchronized(hotCacheLock) { hotLruCache[hotCacheKey(normQuery, zoneGroupHint)] }
        if (cachedIdx != null && snapshot.getOrNull(cachedIdx)?.translatedText?.isNotBlank() == true) {
            return true
        }
        // Rule 2: Sequential 1..8 lookahead fast-scan
        if (matchSequentialWindow(snapshot, predictedNextIndices, normQuery, queryTokens, zoneGroupHint, timelineHintMs = -1L) != null) {
            return true
        }
        // Rule 5: Exact normalized O(1) lookup
        val exactHits = exactSourceIndex[normQuery]
        if (!exactHits.isNullOrEmpty()) {
            return exactHits.any { idx -> snapshot.getOrNull(idx)?.translatedText?.isNotBlank() == true }
        }
        return false
    }

    internal fun match(
        snapshot: List<SubtitleScriptCue>,
        exactSourceIndex: Map<String, List<Int>>,
        prefix2Index: Map<String, IntArray>,
        prefix3Index: Map<String, IntArray>,
        invertedTokenIndex: Map<String, IntArray>,
        predictedNextIndices: IntArray,
        anchorIndex: Int,
        isTimelineLocked: Boolean,
        currentTimelineMs: Long,
        ocrText: String,
        zoneGroupHint: ZoneGroup?
    ): SmartMatchResult? {
        if (snapshot.isEmpty()) return null
        val startNs = System.nanoTime()

        val normQuery = normalizeForMatching(ocrText)
        if (normQuery.length < 3) return null
        val queryTokens = tokenizeNormalized(normQuery)
        if (queryTokens.isEmpty()) return null

        val hadConfusionOrSpeaker = hadOcrFoldingOrSpeakerStrip(ocrText, normQuery)
        val cacheKey = hotCacheKey(normQuery, zoneGroupHint)
        val timelineHintMs = if (isTimelineLocked) currentTimelineMs else -1L

        fun finalize(
            cue: SubtitleScriptCue,
            confidence: Float,
            instant: Boolean,
            rule: BilingualMatchRule
        ): SmartMatchResult {
            val latencyUs = ((System.nanoTime() - startNs) / 1000L).coerceAtLeast(1L)
            incrementRuleHit(rule)
            if (rule != BilingualMatchRule.HOT_LRU_CACHE) {
                cacheHotKey(cacheKey, cue.index)
            }
            return SmartMatchResult(
                cue = cue,
                confidence = confidence,
                isInstantPackVerified = instant,
                rule = rule,
                latencyUs = latencyUs
            )
        }

        // RULE 1: Hot LRU Cache (0ms frame-repeat / jitter recall)
        val cachedIdx = synchronized(hotCacheLock) { hotLruCache[cacheKey] }
        if (cachedIdx != null) {
            val cachedCue = snapshot.getOrNull(cachedIdx)
            if (cachedCue != null && cachedCue.translatedText.isNotEmpty() && !isHijackMatch(queryTokens, cachedCue.sourceTokens)) {
                return finalize(cachedCue, 1.0f, instant = true, rule = BilingualMatchRule.HOT_LRU_CACHE)
            }
        }

        // RULE 2: Sequential Lookahead Window (1..8 lines ahead using just 2-3 simple words!)
        val seqHit = matchSequentialWindow(snapshot, predictedNextIndices, normQuery, queryTokens, zoneGroupHint, timelineHintMs)
        if (seqHit != null) {
            val effectiveRule = if (seqHit.second == BilingualMatchRule.SLIDING_SUBSTRING) {
                BilingualMatchRule.SLIDING_SUBSTRING
            } else {
                BilingualMatchRule.SEQUENTIAL_LOOKAHEAD
            }
            return finalize(seqHit.first.cue, seqHit.first.confidence, instant = true, rule = effectiveRule)
        }

        // RULE 5: Exact Normalized O(1) Lookup (+ Rule 6 OCR confusion / speaker folding & Rule 9/10 tie-breaking)
        val exactHits = exactSourceIndex[normQuery]
        if (!exactHits.isNullOrEmpty()) {
            val bestExactIdx = exactHits.minByOrNull { idx ->
                val cue = snapshot[idx]
                val groupPenalty = if (zoneGroupHint != null && cue.groupHint != zoneGroupHint) 100_000 else 0
                val timePenalty = if (timelineHintMs >= 0L && cue.startMs >= 0L) {
                    (abs(cue.startMs - timelineHintMs) / 500L).toInt().coerceAtMost(50_000)
                } else 0
                val distPenalty = if (anchorIndex >= 0) abs(idx - anchorIndex) else idx
                groupPenalty + timePenalty + distPenalty
            }
            if (bestExactIdx != null) {
                val cue = snapshot[bestExactIdx]
                val chosenRule = when {
                    hadConfusionOrSpeaker && !ocrText.trim().equals(cue.sourceText, ignoreCase = true) ->
                        BilingualMatchRule.OCR_CONFUSION_FOLDING
                    exactHits.size > 1 && timelineHintMs >= 0L && cue.startMs >= 0L &&
                        abs(cue.startMs - timelineHintMs) <= TIME_BIAS_WINDOW_MS ->
                        BilingualMatchRule.TIME_RHYTHM_BIAS
                    exactHits.size > 1 && anchorIndex >= 0 ->
                        BilingualMatchRule.SCENE_CLUSTER_BRANCH
                    else -> BilingualMatchRule.EXACT_NORMALIZED
                }
                return finalize(cue, 1.0f, instant = true, rule = chosenRule)
            }
        }

        // RULE 3: Head-Anchor Prefix Index (only 2 or 3 leading simple words scanned!)
        val head3 = extractHeadPrefix(normQuery, 3)
        val head2 = extractHeadPrefix(normQuery, 2)
        val prefixCandidates = LinkedHashSet<Int>(64)
        if (head3.isNotEmpty()) prefix3Index[head3]?.forEach { prefixCandidates.add(it) }
        if (prefixCandidates.size < 40 && head2.isNotEmpty()) {
            prefix2Index[head2]?.forEach { prefixCandidates.add(it) }
        }
        if (prefixCandidates.isNotEmpty()) {
            val bestPrefix = scoreCandidates(
                snapshot = snapshot,
                candidateIndices = prefixCandidates.take(90),
                normQuery = normQuery,
                queryTokens = queryTokens,
                zoneGroupHint = zoneGroupHint,
                currentTimelineMs = timelineHintMs,
                anchorIndex = anchorIndex
            )
            val minThreshold = adaptiveThreshold(queryTokens.size, base = 0.72f)
            if (bestPrefix != null && bestPrefix.confidence >= minThreshold) {
                val prefixRule = if (bestPrefix.usedTimeBias) {
                    BilingualMatchRule.TIME_RHYTHM_BIAS
                } else {
                    BilingualMatchRule.HEAD_ANCHOR_PREFIX
                }
                return finalize(bestPrefix.cue, bestPrefix.confidence, instant = false, rule = prefixRule)
            }
        }

        // RULE 8: Scene Cluster & Dialogue Branch Window (-12..+45 around current anchor)
        if (anchorIndex >= 0) {
            val winStart = (anchorIndex - 12).coerceAtLeast(0)
            val winEnd = (anchorIndex + 45).coerceAtMost(snapshot.lastIndex)
            val localBest = scoreCandidates(
                snapshot = snapshot,
                candidateIndices = winStart..winEnd,
                normQuery = normQuery,
                queryTokens = queryTokens,
                zoneGroupHint = zoneGroupHint,
                currentTimelineMs = timelineHintMs,
                anchorIndex = anchorIndex
            )
            if (localBest != null && localBest.confidence >= adaptiveThreshold(queryTokens.size, base = 0.68f)) {
                val rule = when {
                    localBest.usedSlidingSubstring -> BilingualMatchRule.SLIDING_SUBSTRING
                    localBest.usedTimeBias -> BilingualMatchRule.TIME_RHYTHM_BIAS
                    hadConfusionOrSpeaker -> BilingualMatchRule.OCR_CONFUSION_FOLDING
                    else -> BilingualMatchRule.SCENE_CLUSTER_BRANCH
                }
                return finalize(localBest.cue, localBest.confidence, instant = false, rule = rule)
            }
        }

        // RULE 4: Rare Keyword IDF Fingerprint (just 2-4 rare non-stopword tokens pinpoint the line)
        val candidateScores = HashMap<Int, Double>(96)
        val rareTokens = queryTokens
            .filter { it.length >= 2 && it !in STOP_WORDS }
            .sortedBy { invertedTokenIndex[it]?.size ?: Int.MAX_VALUE }
        for (tok in rareTokens.take(6)) {
            val postings = invertedTokenIndex[tok] ?: continue
            if (postings.isEmpty()) continue
            val idfWeight = 1.0 / sqrt(postings.size.toDouble())
            for (cueIdx in postings) {
                candidateScores[cueIdx] = (candidateScores[cueIdx] ?: 0.0) + idfWeight
            }
        }
        if (candidateScores.isNotEmpty()) {
            val topCandidates = candidateScores.entries
                .sortedByDescending { it.value }
                .take(90)
                .map { it.key }
            val rareBest = scoreCandidates(
                snapshot = snapshot,
                candidateIndices = topCandidates,
                normQuery = normQuery,
                queryTokens = queryTokens,
                zoneGroupHint = zoneGroupHint,
                currentTimelineMs = timelineHintMs,
                anchorIndex = anchorIndex
            )
            if (rareBest != null && rareBest.confidence >= adaptiveThreshold(queryTokens.size, base = 0.72f)) {
                val rule = when {
                    rareBest.usedSlidingSubstring -> BilingualMatchRule.SLIDING_SUBSTRING
                    rareBest.usedTimeBias -> BilingualMatchRule.TIME_RHYTHM_BIAS
                    else -> BilingualMatchRule.RARE_KEYWORD_FINGERPRINT
                }
                return finalize(rareBest.cue, rareBest.confidence, instant = false, rule = rule)
            }
        }

        // Small-script safe scan (<= 2500 cues) for heavily corrupted / clipped OCR
        if (snapshot.size <= 2500) {
            val fallbackBest = scoreCandidates(
                snapshot = snapshot,
                candidateIndices = 0..snapshot.lastIndex,
                normQuery = normQuery,
                queryTokens = queryTokens,
                zoneGroupHint = zoneGroupHint,
                currentTimelineMs = timelineHintMs,
                anchorIndex = anchorIndex
            )
            if (fallbackBest != null && fallbackBest.confidence >= 0.74f) {
                val rule = when {
                    fallbackBest.usedSlidingSubstring -> BilingualMatchRule.SLIDING_SUBSTRING
                    hadConfusionOrSpeaker -> BilingualMatchRule.OCR_CONFUSION_FOLDING
                    else -> BilingualMatchRule.ANTI_HIJACK_ZONE_GUARD
                }
                return finalize(fallbackBest.cue, fallbackBest.confidence, instant = false, rule = rule)
            }
        }

        return null
    }

    /**
     * Rule 2 fast-path: once scene order is known, scanning only 2-3 simple words from the upcoming
     * 1..8 lines immediately resolves the matching Persian cue without full-sentence scoring.
     */
    private fun matchSequentialWindow(
        snapshot: List<SubtitleScriptCue>,
        predictedNextIndices: IntArray,
        normQuery: String,
        queryTokens: Set<String>,
        zoneGroupHint: ZoneGroup?,
        timelineHintMs: Long
    ): Pair<SubtitleScriptMatch, BilingualMatchRule>? {
        if (predictedNextIndices.isEmpty()) return null
        val qHead2 = extractHeadPrefix(normQuery, 2)
        val qContentTokens = queryTokens.filter { it.length >= 3 && it !in STOP_WORDS }

        var bestCue: SubtitleScriptCue? = null
        var bestScore = 0f
        var bestRule = BilingualMatchRule.SEQUENTIAL_LOOKAHEAD

        for (idx in predictedNextIndices) {
            val cue = snapshot.getOrNull(idx) ?: continue
            if (cue.normalizedSource.isEmpty() || cue.translatedText.isEmpty()) continue
            if (isHijackMatch(queryTokens, cue.sourceTokens)) continue
            // Rule 9 guard: never let lookahead grab a duplicate cue far outside a locked timeline clock
            if (timelineHintMs >= 0L && cue.startMs >= 0L && abs(cue.startMs - timelineHintMs) > TIME_BIAS_WINDOW_MS) {
                continue
            }

            val target = cue.normalizedSource
            val targetHead2 = extractHeadPrefix(target, 2)
            val shortHeadHit = qHead2.isNotEmpty() && targetHead2 == qHead2
            val prefixHit = (normQuery.startsWith(target) || target.startsWith(normQuery)) &&
                target.length >= max(12, normQuery.length / 2)
            val contentWordHits = if (qContentTokens.isNotEmpty()) {
                qContentTokens.count { it in cue.sourceTokens }
            } else 0
            val quickKeywordHit = contentWordHits >= 2 &&
                (contentWordHits.toFloat() / max(1, min(qContentTokens.size, 4))) >= 0.66f
            val slidingHit = normQuery.length >= 10 && target.length >= 12 &&
                (target.contains(normQuery) || normQuery.contains(target))
            val tri = if (shortHeadHit || prefixHit || quickKeywordHit) 0f else trigramDice(normQuery, target)

            if (!shortHeadHit && !prefixHit && !quickKeywordHit && !slidingHit && tri < PREDICTIVE_TRIGRAM_THRESHOLD) {
                continue
            }

            var score = when {
                normQuery == target -> 1.0f
                prefixHit -> 0.92f
                shortHeadHit -> 0.90f
                quickKeywordHit -> 0.86f
                slidingHit -> 0.85f
                else -> max(tri, computeSimilarity(normQuery, queryTokens, target, cue.sourceTokens))
            }
            if (zoneGroupHint != null && cue.groupHint == zoneGroupHint) {
                score = (score + 0.02f).coerceAtMost(1f)
            }
            if (score > bestScore) {
                bestScore = score
                bestCue = cue
                bestRule = if (slidingHit && !shortHeadHit && !prefixHit && !quickKeywordHit) {
                    BilingualMatchRule.SLIDING_SUBSTRING
                } else {
                    BilingualMatchRule.SEQUENTIAL_LOOKAHEAD
                }
            }
        }

        return bestCue?.let {
            SubtitleScriptMatch(it, bestScore, isInstantPackVerified = true, matchedRule = bestRule) to bestRule
        }
    }

    private data class ScoredCandidate(
        val cue: SubtitleScriptCue,
        val confidence: Float,
        val usedTimeBias: Boolean,
        val usedSlidingSubstring: Boolean
    )

    private fun scoreCandidates(
        snapshot: List<SubtitleScriptCue>,
        candidateIndices: Iterable<Int>,
        normQuery: String,
        queryTokens: Set<String>,
        zoneGroupHint: ZoneGroup?,
        currentTimelineMs: Long,
        anchorIndex: Int
    ): ScoredCandidate? {
        var best: ScoredCandidate? = null
        var bestEffective = 0f

        for (idx in candidateIndices) {
            val cue = snapshot.getOrNull(idx) ?: continue
            if (cue.normalizedSource.isEmpty() || cue.translatedText.isEmpty()) continue
            // Rule 10: Anti-hijack guard
            if (isHijackMatch(queryTokens, cue.sourceTokens)) continue

            val baseScore = computeSimilarity(normQuery, queryTokens, cue.normalizedSource, cue.sourceTokens)
            val usedSliding = normQuery.length >= 10 &&
                cue.normalizedSource.length >= 12 &&
                (cue.normalizedSource.contains(normQuery) || normQuery.contains(cue.normalizedSource))

            var score = baseScore
            // Rule 10: ZoneGroup affinity boost
            if (zoneGroupHint != null && cue.groupHint == zoneGroupHint) {
                score = (score + 0.03f).coerceAtMost(1f)
            }
            // Rule 9: Time rhythm bias (±45s)
            val timeHit = currentTimelineMs >= 0L && cue.startMs >= 0L &&
                abs(cue.startMs - currentTimelineMs) <= TIME_BIAS_WINDOW_MS
            if (timeHit) {
                score = (score + 0.04f).coerceAtMost(1f)
            }
            // Rule 8: Slight proximity preference for duplicate dialogue branches in same scene
            val distBonus = if (anchorIndex >= 0 && abs(idx - anchorIndex) <= 30) 0.015f else 0f
            val effective = (score + distBonus).coerceAtMost(1f)

            if (effective > bestEffective) {
                bestEffective = effective
                best = ScoredCandidate(
                    cue = cue,
                    confidence = score,
                    usedTimeBias = timeHit,
                    usedSlidingSubstring = usedSliding && normQuery != cue.normalizedSource
                )
                if (score >= 0.98f) break
            }
        }
        return best
    }

    companion object {
        const val PREDICTIVE_WINDOW_SIZE = 8
        const val MAX_TOKEN_POSTINGS = 600
        const val MAX_PREFIX_POSTINGS = 600
        private const val PREDICTIVE_TRIGRAM_THRESHOLD = 0.58f
        private const val TIME_BIAS_WINDOW_MS = 45_000L

        private val SPEAKER_PREFIX_REGEX = Regex("^[A-Za-z][A-Za-z0-9_.'\\- ]{1,20}:\\s*")
        private val NON_ALNUM_REGEX = Regex("[^a-z0-9\\s']")
        private val WHITESPACE_REGEX = Regex("\\s+")

        val STOP_WORDS: Set<String> = setOf(
            "the", "and", "you", "for", "are", "was", "that", "this", "with",
            "have", "your", "not", "but", "from", "they", "what", "just", "all", "its"
        )

        /**
         * Rule 10: Adaptive length-aware confidence threshold (stricter for tiny queries,
         * slightly more forgiving for long multi-word sentences with OCR noise).
         */
        fun adaptiveThreshold(tokenCount: Int, base: Float): Float = when {
            tokenCount <= 2 -> max(base, 0.86f)
            tokenCount <= 4 -> max(base, 0.74f)
            else -> base
        }

        fun isHijackMatch(queryTokens: Set<String>, targetTokens: Set<String>): Boolean =
            queryTokens.size >= 4 && targetTokens.size <= 2

        fun extractHeadPrefix(norm: String, wordCount: Int): String {
            if (norm.isEmpty()) return ""
            val parts = norm.split(' ').filter { it.isNotEmpty() }
            if (parts.size < wordCount) return ""
            return parts.take(wordCount).joinToString(" ")
        }

        private fun hadOcrFoldingOrSpeakerStrip(raw: String, foldedNorm: String): Boolean {
            if (SPEAKER_PREFIX_REGEX.containsMatchIn(raw.trim())) return true
            val lower = raw.lowercase(Locale.ROOT)
            return lower.contains("rn") || lower.contains("vv") ||
                lower.contains("cl") || lower.indexOf('0') >= 0 ||
                lower.indexOf('1') >= 0 || lower.indexOf('5') >= 0 ||
                lower.indexOf('8') >= 0 || foldedNorm.isEmpty()
        }

        fun normalizeForMatching(text: String): String {
            val withoutLines = text
                .replace("~n~", " ")
                .replace("~N~", " ")
                .replace('\n', ' ')
                .replace('\r', ' ')
                .trim()
            val withoutSpeaker = SPEAKER_PREFIX_REGEX.replace(withoutLines, "")
            val lower = withoutSpeaker.lowercase(Locale.ROOT)
                .replace(NON_ALNUM_REGEX, " ")
                .replace(WHITESPACE_REGEX, " ")
                .trim()
            return foldOcrConfusions(lower)
        }

        fun tokenizeNormalized(norm: String): Set<String> {
            if (norm.isEmpty()) return emptySet()
            return norm.split(' ').filter { it.length >= 2 || it == "i" || it == "a" }.toSet()
        }

        /**
         * Rule 6: OCR confusion folding for common gaming font misreads.
         */
        fun foldOcrConfusions(norm: String): String = norm
            .replace("rn", "m")
            .replace("vv", "w")
            .replace("cl", "d")
            .replace('0', 'o')
            .replace('1', 'l')
            .replace('5', 's')
            .replace('8', 'b')
            .replace("'", "")

        fun trigramDice(a: String, b: String): Float {
            if (a.length < 3 || b.length < 3) return 0f
            val gramsA = HashSet<String>(a.length)
            for (i in 0..a.length - 3) gramsA.add(a.substring(i, i + 3))
            val gramsB = HashSet<String>(b.length)
            for (i in 0..b.length - 3) gramsB.add(b.substring(i, i + 3))
            var common = 0
            for (g in gramsA) if (g in gramsB) common++
            return (2f * common) / (gramsA.size + gramsB.size).coerceAtLeast(1)
        }

        fun computeSimilarity(
            normA: String,
            tokensA: Set<String>,
            normB: String,
            tokensB: Set<String>
        ): Float {
            if (isHijackMatch(tokensA, tokensB)) return 0f
            if (normA == normB) return 1f
            val foldedA = foldOcrConfusions(normA)
            val foldedB = foldOcrConfusions(normB)
            if (foldedA == foldedB && foldedA.length >= 3) return 0.98f

            // Head-anchor containment boost
            if (foldedA.length >= 8 && foldedB.length >= max(16, foldedA.length / 2) &&
                (foldedA.startsWith(foldedB) || foldedB.startsWith(foldedA))
            ) {
                return 0.88f
            }

            // Rule 7: Sliding substring containment for clipped subtitles (including clipped middle fragments)
            if (foldedA.length >= 8 && (foldedB.contains(foldedA) || foldedA.contains(foldedB))) {
                val lenRatio = min(foldedA.length, foldedB.length).toFloat() / max(foldedA.length, foldedB.length).toFloat()
                val minLenRatio = if (foldedA.length >= 16 && tokensA.size >= 4 && foldedB.contains(foldedA)) 0.42f else 0.70f
                if (lenRatio >= minLenRatio && foldedB.length >= max(16, foldedA.length / 2)) {
                    return 0.86f + (lenRatio * 0.12f)
                }
            }
            if (tokensA.isEmpty() || tokensB.isEmpty()) return 0f
            val intersection = tokensA.count { it in tokensB }
            val union = tokensA.size + tokensB.size - intersection
            val jaccard = intersection.toFloat() / union.coerceAtLeast(1).toFloat()

            // Rule 4: Rare-keyword coverage boost when 3+ distinct meaningful tokens match a longer target line
            val rareQueryTokens = tokensA.filter { it.length >= 3 && it !in STOP_WORDS }
            if (rareQueryTokens.size >= 3) {
                val rareHits = rareQueryTokens.count { it in tokensB }
                val recall = rareHits.toFloat() / rareQueryTokens.size.toFloat()
                if (rareHits >= 3 && recall >= 0.75f && tokensB.size >= tokensA.size) {
                    return (0.76f + recall * 0.12f).coerceAtMost(0.90f)
                }
            }

            val tri = trigramDice(foldedA, foldedB)
            if (jaccard < 0.35f && tri < 0.58f) return max(jaccard, tri * 0.85f)

            val maxLen = max(foldedA.length, foldedB.length)
            if (abs(foldedA.length - foldedB.length) > maxLen * 0.42f) return max(jaccard, tri)
            val editDist = levenshteinBounded(foldedA, foldedB, (maxLen * 0.36f).toInt().coerceAtLeast(3))
            val charSim = if (editDist >= 0) 1f - (editDist.toFloat() / maxLen.coerceAtLeast(1).toFloat()) else tri
            return (jaccard * 0.32f + tri * 0.28f + charSim * 0.40f).coerceIn(0f, 1f)
        }

        private fun levenshteinBounded(a: String, b: String, maxDist: Int): Int {
            val n = a.length
            val m = b.length
            if (abs(n - m) > maxDist) return -1
            var prev = IntArray(m + 1) { it }
            var curr = IntArray(m + 1)
            for (i in 1..n) {
                curr[0] = i
                var rowMin = i
                val ca = a[i - 1]
                for (j in 1..m) {
                    val cost = if (ca == b[j - 1]) 0 else 1
                    val v = min(min(curr[j - 1] + 1, prev[j] + 1), prev[j - 1] + cost)
                    curr[j] = v
                    if (v < rowMin) rowMin = v
                }
                if (rowMin > maxDist) return -1
                val tmp = prev
                prev = curr
                curr = tmp
            }
            return if (prev[m] <= maxDist) prev[m] else -1
        }
    }
}
