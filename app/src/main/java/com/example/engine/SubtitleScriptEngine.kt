package com.example.engine

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.example.model.ZoneGroup
import java.io.BufferedReader
import java.io.InputStreamReader
import java.nio.charset.StandardCharsets
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

enum class SubtitleScriptFormat(val titleFa: String) {
    ZIP_RAR_PACK("بسته بازی (ZIP / RAR)"),
    SRT("SRT"),
    ASS("ASS / SSA"),
    VTT("WebVTT"),
    JSON("JSON"),
    CSV_TSV("CSV / TSV"),
    XML("XML"),
    PO("PO / Gettext"),
    STRINGS("Strings"),
    SUB("MicroDVD SUB"),
    OXT("GTA OXT"),
    TXT("TXT"),
    UNKNOWN("نامشخص")
}

enum class SubtitleSyncMode(val titleFa: String) {
    NONE("غیرفعال"),
    BILINGUAL_OCR("همگام‌سازی هوشمند OCR دوزبانه (۰ms)"),
    TIMED_PLAYBACK("پخش زمان‌بندی‌شده فارسی (همراه با تشخیص مکث تصویر)")
}

data class SubtitleScriptCue(
    val index: Int,
    val startMs: Long = -1L,
    val endMs: Long = -1L,
    val sourceText: String = "",
    val translatedText: String = "",
    val groupHint: ZoneGroup = ZoneGroup.SUBTITLE,
    val normalizedSource: String = "",
    val sourceTokens: Set<String> = emptySet()
)

data class SubtitleScriptMatch(
    val cue: SubtitleScriptCue,
    val confidence: Float,
    val isInstantPackVerified: Boolean = false,
    val matchedRule: BilingualMatchRule = BilingualMatchRule.EXACT_NORMALIZED,
    val matchLatencyUs: Long = 0L
)

data class SubtitleScriptUiState(
    val isLoaded: Boolean = false,
    val isEnabled: Boolean = false,
    val activePackId: String = "",
    val activeGameName: String = "",
    val activeFolderName: String = "",
    val activeSectionsSummary: String = "",
    val fileName: String = "",
    val format: SubtitleScriptFormat = SubtitleScriptFormat.UNKNOWN,
    val mode: SubtitleSyncMode = SubtitleSyncMode.NONE,
    val totalFiles: Int = 0,
    val totalCues: Int = 0,
    val bilingualCues: Int = 0,
    val timedCues: Int = 0,
    val matchedCount: Int = 0,
    val currentCueIndex: Int = -1,
    val isTimedPlaying: Boolean = false,
    val isAutoPausedByScreen: Boolean = false,
    val playbackPositionMs: Long = 0L,
    val timeOffsetMs: Long = 0L,
    val isTimelineLocked: Boolean = false,
    val syncConfidencePercent: Int = 0,
    val autoLearnedCount: Int = 0,
    val lastMatchedRuleNumber: Int = 0,
    val lastMatchedRuleTitleFa: String = "",
    val lastMatchLatencyUs: Long = 0L,
    val smartRuleHits: Map<Int, Int> = emptyMap(),
    val activePreviewText: String = "",
    val statusMessageFa: String = "هیچ بسته یا فایل زیرنویس آماده‌ای بارگذاری نشده است."
)

/**
 * Console / PS5 / Jailbreak Ready-Made Subtitle Pack & Live Sync Engine.
 * Supports .zip, .rar, and ALL major subtitle/localization formats (.srt, .ass/.ssa, .vtt, .json,
 * .csv/.tsv, .xml, .po, .strings, .sub, .txt):
 *  - Dedicated per-game folder persistence via [GameSubtitlePackRepository]
 *  - O(1) exact HashMap + inverted token index for <2ms lookup across 30,000+ lines
 *  - Section-aware matching (SUBTITLE / GUIDE / OBJECTIVE / FREE) + rolling scene cursor
 *  - Timed Persian-only playback with ±0.5s/±2s nudge and visual activity awareness
 */
class SubtitleScriptEngine(
    private val scope: CoroutineScope
) {
    private val _state = MutableStateFlow(SubtitleScriptUiState())
    val state: StateFlow<SubtitleScriptUiState> = _state.asStateFlow()

    private val _installedPacks = MutableStateFlow<List<GameSubtitlePackSummary>>(emptyList())
    val installedPacks: StateFlow<List<GameSubtitlePackSummary>> = _installedPacks.asStateFlow()

    private val _activeCues = MutableStateFlow<List<SubtitleScriptCue>>(emptyList())
    val activeCues: StateFlow<List<SubtitleScriptCue>> = _activeCues.asStateFlow()

    private val smartMatcher = SmartBilingualMatcher()

    @Volatile
    private var cues: List<SubtitleScriptCue> = emptyList()

    @Volatile
    private var exactSourceIndex: MutableMap<String, MutableList<Int>> = HashMap()

    @Volatile
    private var prefix2Index: MutableMap<String, IntArray> = HashMap()

    @Volatile
    private var prefix3Index: MutableMap<String, IntArray> = HashMap()

    @Volatile
    private var invertedTokenIndex: MutableMap<String, IntArray> = HashMap()

    @Volatile
    private var timedCueIndices: IntArray = IntArray(0)

    @Volatile
    private var lastMatchedIndex: Int = -1

    @Volatile
    private var predictedNextIndices: IntArray = IntArray(0)

    @Volatile
    private var lastVisualActivityMs: Long = System.currentTimeMillis()

    @Volatile
    private var hasReceivedVisualSignal: Boolean = false

    private val syncAnchorLock = Any()
    private val recentAnchorOriginsMs = ArrayDeque<Long>(6)
    private var lockedTimelineOriginMs: Long = -1L

    private var playbackJob: Job? = null
    private var activeTimedCueIndex: Int = -1

    var onTimedCueChanged: ((group: ZoneGroup, text: String?) -> Unit)? = null

    fun refreshInstalledPacks(context: Context) {
        _installedPacks.value = GameSubtitlePackRepository.listInstalledPacks(context)
    }

    suspend fun importPackFromUri(
        context: Context,
        uri: Uri,
        preferredGameName: String? = null
    ): Result<LoadedGameSubtitlePack> = withContext(Dispatchers.IO) {
        val result = GameSubtitlePackRepository.importPackFromUri(context, uri, preferredGameName)
        result.onSuccess { loaded ->
            _installedPacks.value = GameSubtitlePackRepository.listInstalledPacks(context)
            activateLoadedPack(loaded)
        }
        result
    }

    suspend fun importFromUri(context: Context, uri: Uri): Result<SubtitleScriptUiState> {
        return importPackFromUri(context, uri, preferredGameName = null).map { _state.value }
    }

    suspend fun loadPackById(context: Context, packId: String): Result<LoadedGameSubtitlePack> = withContext(Dispatchers.IO) {
        if (packId.isBlank()) {
            clearScript()
            return@withContext Result.failure(IllegalArgumentException("شناسه بسته نامعتبر است."))
        }
        if (_state.value.isLoaded && _state.value.activePackId == packId && cues.isNotEmpty()) {
            _state.value = _state.value.copy(isEnabled = true)
            val existing = _installedPacks.value.firstOrNull { it.packId == packId }
            if (existing != null) {
                return@withContext Result.success(LoadedGameSubtitlePack(existing, cues))
            }
        }
        val loaded = GameSubtitlePackRepository.loadPackById(context, packId)
            ?: return@withContext Result.failure(IllegalStateException("پوشه بسته زیرنویس بازی پیدا نشد."))
        activateLoadedPack(loaded)
        Result.success(loaded)
    }

    suspend fun seedDefaultGtaVPackIfNeeded(context: Context): LoadedGameSubtitlePack? = withContext(Dispatchers.IO) {
        val seeded = GameSubtitlePackRepository.seedDefaultGtaVPackIfNeeded(context)
        _installedPacks.value = GameSubtitlePackRepository.listInstalledPacks(context)
        seeded
    }

    suspend fun restoreDefaultGtaVPack(context: Context): Result<LoadedGameSubtitlePack> = withContext(Dispatchers.IO) {
        val result = GameSubtitlePackRepository.restoreDefaultGtaVPack(context)
        result.onSuccess { loaded ->
            _installedPacks.value = GameSubtitlePackRepository.listInstalledPacks(context)
            activateLoadedPack(loaded)
        }
        result
    }

    suspend fun saveEditedPackCues(
        context: Context,
        packId: String,
        updatedCues: List<SubtitleScriptCue>
    ): Result<LoadedGameSubtitlePack> = withContext(Dispatchers.IO) {
        val result = GameSubtitlePackRepository.saveEditedPackCues(context, packId, updatedCues)
        result.onSuccess { loaded ->
            _installedPacks.value = GameSubtitlePackRepository.listInstalledPacks(context)
            if (_state.value.activePackId == packId) {
                activateLoadedPack(loaded)
            }
        }
        result
    }

    suspend fun savePackRawFileAndReload(
        context: Context,
        packId: String,
        relativePath: String,
        newContent: String
    ): Result<LoadedGameSubtitlePack> = withContext(Dispatchers.IO) {
        val result = GameSubtitlePackRepository.savePackRawFileAndRecompile(context, packId, relativePath, newContent)
        result.onSuccess { loaded ->
            _installedPacks.value = GameSubtitlePackRepository.listInstalledPacks(context)
            if (_state.value.activePackId == packId) {
                activateLoadedPack(loaded)
            }
        }
        result
    }

    suspend fun deletePackRawFileAndReload(
        context: Context,
        packId: String,
        relativePath: String
    ): Result<LoadedGameSubtitlePack> = withContext(Dispatchers.IO) {
        val result = GameSubtitlePackRepository.deletePackRawFileAndRecompile(context, packId, relativePath)
        result.onSuccess { loaded ->
            _installedPacks.value = GameSubtitlePackRepository.listInstalledPacks(context)
            if (_state.value.activePackId == packId) {
                activateLoadedPack(loaded)
            }
        }
        result
    }

    suspend fun deletePack(context: Context, packId: String): Boolean = withContext(Dispatchers.IO) {
        val deleted = GameSubtitlePackRepository.deletePack(context, packId)
        _installedPacks.value = GameSubtitlePackRepository.listInstalledPacks(context)
        if (_state.value.activePackId == packId) {
            clearScript()
        }
        deleted
    }

    suspend fun activateLoadedPackAsync(loaded: LoadedGameSubtitlePack) = withContext(Dispatchers.Default) {
        activateLoadedPack(loaded)
    }

    fun activateLoadedPack(loaded: LoadedGameSubtitlePack) {
        val summary = loaded.summary
        val fmt = if (summary.totalFiles > 1 ||
            summary.archiveFileName.endsWith(".zip", true) ||
            summary.archiveFileName.endsWith(".rar", true)
        ) {
            SubtitleScriptFormat.ZIP_RAR_PACK
        } else {
            detectFormat(summary.archiveFileName, "")
        }
        loadParsedCues(
            fileName = summary.archiveFileName,
            format = fmt,
            parsedCues = loaded.cues,
            packId = summary.packId,
            gameName = summary.gameName,
            folderName = summary.folderName,
            totalFiles = summary.totalFiles,
            sectionsSummary = summary.buildSectionsSummaryFa()
        )
    }

    fun loadRawScriptForTest(fileName: String, rawText: String): SubtitleScriptUiState {
        val (format, parsedCues) = parseScriptContent(fileName, rawText)
        loadParsedCues(
            fileName = fileName,
            format = format,
            parsedCues = parsedCues,
            packId = "",
            gameName = fileName.substringBeforeLast('.'),
            folderName = "",
            totalFiles = 1,
            sectionsSummary = ""
        )
        return _state.value
    }

    private fun loadParsedCues(
        fileName: String,
        format: SubtitleScriptFormat,
        parsedCues: List<SubtitleScriptCue>,
        packId: String,
        gameName: String,
        folderName: String,
        totalFiles: Int,
        sectionsSummary: String
    ) {
        stopTimedPlayback(clearOutput = true)
        cues = parsedCues
        _activeCues.value = parsedCues
        rebuildFastLookupIndexes(parsedCues)
        lastMatchedIndex = -1
        val bilingualCount = parsedCues.count { it.sourceText.isNotBlank() && it.translatedText.isNotBlank() }
        val timedCount = parsedCues.count { it.startMs >= 0L && it.translatedText.isNotBlank() }
        val detectedMode = when {
            bilingualCount >= max(1, parsedCues.size / 5) -> SubtitleSyncMode.BILINGUAL_OCR
            timedCount > 0 -> SubtitleSyncMode.TIMED_PLAYBACK
            bilingualCount > 0 -> SubtitleSyncMode.BILINGUAL_OCR
            else -> SubtitleSyncMode.TIMED_PLAYBACK
        }
        val statusMsg = when (detectedMode) {
            SubtitleSyncMode.BILINGUAL_OCR ->
                "مخزن «$gameName» ($totalFiles فایل • ${parsedCues.size} خط) آماده شد. با دیدن متن روی صفحه، ترجمه فارسی بومی فوری (۰ms) نمایش داده می‌شود."
            SubtitleSyncMode.TIMED_PLAYBACK ->
                "مخزن «$gameName» ($timedCount زیرنویس زمان‌بندی‌شده) آماده است. هنگام شروع کات‌سین «شروع همگام‌سازی» را بزنید."
            SubtitleSyncMode.NONE -> "بسته بارگذاری شد."
        }
        _state.value = SubtitleScriptUiState(
            isLoaded = true,
            isEnabled = true,
            activePackId = packId,
            activeGameName = gameName,
            activeFolderName = folderName,
            activeSectionsSummary = sectionsSummary,
            fileName = fileName,
            format = format,
            mode = detectedMode,
            totalFiles = totalFiles,
            totalCues = parsedCues.size,
            bilingualCues = bilingualCount,
            timedCues = timedCount,
            matchedCount = 0,
            currentCueIndex = -1,
            isTimedPlaying = false,
            isAutoPausedByScreen = false,
            playbackPositionMs = 0L,
            timeOffsetMs = 0L,
            activePreviewText = "",
            statusMessageFa = statusMsg
        )
    }

    private fun rebuildFastLookupIndexes(list: List<SubtitleScriptCue>) {
        val exact = HashMap<String, MutableList<Int>>(list.size)
        val p2Lists = HashMap<String, MutableList<Int>>(min(list.size, 65_536))
        val p3Lists = HashMap<String, MutableList<Int>>(min(list.size, 65_536))
        val invertedLists = HashMap<String, MutableList<Int>>(min(list.size * 2, 131_072))
        val timedList = ArrayList<Int>(list.size / 2)
        list.forEachIndexed { idx, cue ->
            if (cue.startMs >= 0L && cue.translatedText.isNotEmpty()) {
                timedList.add(idx)
            }
            if (cue.normalizedSource.isEmpty() || cue.translatedText.isEmpty()) return@forEachIndexed
            exact.getOrPut(cue.normalizedSource) { mutableListOf() }.add(idx)

            val head2 = extractHeadPrefix(cue.normalizedSource, 2)
            if (head2.isNotEmpty()) {
                val bucket = p2Lists.getOrPut(head2) { mutableListOf() }
                if (bucket.size < MAX_PREFIX_POSTINGS) bucket.add(idx)
            }
            val head3 = extractHeadPrefix(cue.normalizedSource, 3)
            if (head3.isNotEmpty()) {
                val bucket = p3Lists.getOrPut(head3) { mutableListOf() }
                if (bucket.size < MAX_PREFIX_POSTINGS) bucket.add(idx)
            }

            for (token in cue.sourceTokens) {
                if (token.length < 2 || token in STOP_WORDS) continue
                val bucket = invertedLists.getOrPut(token) { mutableListOf() }
                if (bucket.size < MAX_TOKEN_POSTINGS) {
                    bucket.add(idx)
                }
            }
        }
        timedList.sortBy { list[it].startMs }
        exactSourceIndex = exact
        prefix2Index = p2Lists.mapValuesTo(HashMap(p2Lists.size)) { it.value.toIntArray() }
        prefix3Index = p3Lists.mapValuesTo(HashMap(p3Lists.size)) { it.value.toIntArray() }
        invertedTokenIndex = invertedLists.mapValuesTo(HashMap(invertedLists.size)) { it.value.toIntArray() }
        timedCueIndices = timedList.toIntArray()
        predictedNextIndices = IntArray(0)
        smartMatcher.clearRuntimeCaches()
        synchronized(syncAnchorLock) {
            recentAnchorOriginsMs.clear()
            lockedTimelineOriginMs = -1L
        }
        hasReceivedVisualSignal = false
    }

    /**
     * Live O(1) runtime cue injection used by Auto-Learning Per-Game Cache so every newly live-translated
     * line becomes an instant 0ms offline pack hit immediately without reloading the pack.
     * Blocks `GIST_*` heuristics and OCR sources containing suspicious/broken artifacts.
     */
    fun appendAutoLearnedCue(
        sourceText: String,
        translatedText: String,
        groupHint: ZoneGroup
    ): SubtitleScriptCue? {
        if (isDisallowedForAutoLearn(sourceText, translatedText)) return null
        val norm = normalizeForMatching(sourceText)
        if (norm.length < 3 || translatedText.isBlank()) return null
        if (exactSourceIndex[norm]?.any { idx -> cues.getOrNull(idx)?.groupHint == groupHint } == true) {
            return null
        }
        val tokens = tokenizeForIndex(norm)
        val newIndex = cues.size
        val cue = SubtitleScriptCue(
            index = newIndex,
            startMs = -1L,
            endMs = -1L,
            sourceText = sourceText.trim(),
            translatedText = translatedText.trim(),
            groupHint = groupHint,
            normalizedSource = norm,
            sourceTokens = tokens
        )
        val nextList = ArrayList<SubtitleScriptCue>(cues.size + 1).apply {
            addAll(cues)
            add(cue)
        }
        cues = nextList
        _activeCues.value = nextList
        synchronized(syncAnchorLock) {
            exactSourceIndex.getOrPut(norm) { mutableListOf() }.add(newIndex)
            val head2 = extractHeadPrefix(norm, 2)
            if (head2.isNotEmpty()) {
                val prev = prefix2Index[head2]
                if (prev == null) {
                    prefix2Index[head2] = intArrayOf(newIndex)
                } else if (prev.size < MAX_PREFIX_POSTINGS) {
                    val expanded = prev.copyOf(prev.size + 1)
                    expanded[prev.size] = newIndex
                    prefix2Index[head2] = expanded
                }
            }
            val head3 = extractHeadPrefix(norm, 3)
            if (head3.isNotEmpty()) {
                val prev = prefix3Index[head3]
                if (prev == null) {
                    prefix3Index[head3] = intArrayOf(newIndex)
                } else if (prev.size < MAX_PREFIX_POSTINGS) {
                    val expanded = prev.copyOf(prev.size + 1)
                    expanded[prev.size] = newIndex
                    prefix3Index[head3] = expanded
                }
            }
            for (tok in tokens) {
                if (tok.length < 2 || tok in STOP_WORDS) continue
                val prev = invertedTokenIndex[tok]
                if (prev == null) {
                    invertedTokenIndex[tok] = intArrayOf(newIndex)
                } else if (prev.size < MAX_TOKEN_POSTINGS) {
                    val expanded = prev.copyOf(prev.size + 1)
                    expanded[prev.size] = newIndex
                    invertedTokenIndex[tok] = expanded
                }
            }
        }
        val cur = _state.value
        _state.value = cur.copy(
            isLoaded = true,
            isEnabled = cur.isEnabled || !cur.isLoaded,
            totalCues = nextList.size,
            bilingualCues = cur.bilingualCues + 1,
            autoLearnedCount = cur.autoLearnedCount + 1
        )
        return cue
    }

    fun setEnabled(enabled: Boolean) {
        if (!enabled) {
            pauseTimedPlayback()
        }
        _state.value = _state.value.copy(isEnabled = enabled)
    }

    fun clearScript() {
        stopTimedPlayback(clearOutput = true)
        cues = emptyList()
        _activeCues.value = emptyList()
        exactSourceIndex = HashMap()
        prefix2Index = HashMap()
        prefix3Index = HashMap()
        invertedTokenIndex = HashMap()
        timedCueIndices = IntArray(0)
        lastMatchedIndex = -1
        predictedNextIndices = IntArray(0)
        smartMatcher.clearRuntimeCaches()
        synchronized(syncAnchorLock) {
            recentAnchorOriginsMs.clear()
            lockedTimelineOriginMs = -1L
        }
        hasReceivedVisualSignal = false
        _state.value = SubtitleScriptUiState()
    }

    /**
     * Called when OCR/frame pipeline detects screen motion or dialogue activity so timed playback
     * automatically distinguishes live cutscenes from a paused menu.
     */
    fun notifyVisualActivity(hasMotionOrText: Boolean) {
        hasReceivedVisualSignal = true
        if (hasMotionOrText) {
            lastVisualActivityMs = System.currentTimeMillis()
            if (_state.value.isAutoPausedByScreen && _state.value.isTimedPlaying) {
                _state.value = _state.value.copy(isAutoPausedByScreen = false)
            }
        }
    }

    /**
     * Read-only fast probe (<0.2ms) for Zero-Wait Pack Verification (`isInstantPackVerified`).
     * Never mutates `lastMatchedIndex` or stats.
     */
    fun peekInstantPackMatch(ocrText: String, zoneGroupHint: ZoneGroup? = null): Boolean {
        val current = _state.value
        if (!current.isLoaded || !current.isEnabled) return false
        return smartMatcher.peekInstantMatch(
            snapshot = cues,
            predictedNextIndices = predictedNextIndices,
            exactSourceIndex = exactSourceIndex,
            ocrText = ocrText,
            zoneGroupHint = zoneGroupHint
        )
    }

    /**
     * Matches recognized OCR English text against the loaded bilingual pack using the 10 explicit
     * intelligent rules in [SmartBilingualMatcher] — zero live translator calls required.
     */
    fun matchOcrText(ocrText: String, zoneGroupHint: ZoneGroup? = null): SubtitleScriptMatch? {
        val current = _state.value
        if (!current.isLoaded || !current.isEnabled) return null
        val result = smartMatcher.match(
            snapshot = cues,
            exactSourceIndex = exactSourceIndex,
            prefix2Index = prefix2Index,
            prefix3Index = prefix3Index,
            invertedTokenIndex = invertedTokenIndex,
            predictedNextIndices = predictedNextIndices,
            anchorIndex = lastMatchedIndex,
            isTimelineLocked = current.isTimelineLocked,
            currentTimelineMs = current.playbackPositionMs,
            ocrText = ocrText,
            zoneGroupHint = zoneGroupHint
        ) ?: return null

        val match = SubtitleScriptMatch(
            cue = result.cue,
            confidence = result.confidence,
            isInstantPackVerified = result.isInstantPackVerified,
            matchedRule = result.rule,
            matchLatencyUs = result.latencyUs
        )
        recordMatch(match)
        return match
    }

    /**
     * Adaptive Multi-Anchor Clock Lock (SyncEngine v2):
     * Computes median timeline origin across consecutive OCR-verified timed cues so drift & jitter
     * are smoothed out, cutscene skips re-lock instantly, and timed playback stays frame-accurate.
     */
    internal fun recordTimedSyncAnchor(cueStartMs: Long, wallNowMs: Long = System.currentTimeMillis()): Pair<Boolean, Int> {
        if (cueStartMs < 0L) {
            return _state.value.isTimelineLocked to _state.value.syncConfidencePercent
        }
        val observedOrigin = wallNowMs - cueStartMs
        synchronized(syncAnchorLock) {
            if (recentAnchorOriginsMs.isNotEmpty()) {
                val sorted = recentAnchorOriginsMs.sorted()
                val median = sorted[sorted.size / 2]
                if (abs(observedOrigin - median) > 4_500L) {
                    // Cutscene skip or new chapter detected -> reset anchor window cleanly
                    recentAnchorOriginsMs.clear()
                }
            }
            if (recentAnchorOriginsMs.size >= 5) {
                recentAnchorOriginsMs.removeFirst()
            }
            recentAnchorOriginsMs.addLast(observedOrigin)
            val sorted = recentAnchorOriginsMs.sorted()
            val medianOrigin = sorted[sorted.size / 2]
            lockedTimelineOriginMs = medianOrigin
            val isLocked = recentAnchorOriginsMs.size >= 2
            val confidence = when (recentAnchorOriginsMs.size) {
                1 -> 65
                2 -> 86
                3 -> 93
                4 -> 96
                else -> 99
            }
            return isLocked to confidence
        }
    }

    private fun recordMatch(match: SubtitleScriptMatch) {
        val matchedIdx = match.cue.index
        lastMatchedIndex = matchedIdx
        val snapshot = cues
        if (matchedIdx >= 0 && matchedIdx < snapshot.lastIndex) {
            val end = min(matchedIdx + PREDICTIVE_WINDOW_SIZE, snapshot.lastIndex)
            val staged = IntArray(end - matchedIdx)
            for (k in 1..(end - matchedIdx)) {
                staged[k - 1] = matchedIdx + k
            }
            predictedNextIndices = staged
        } else {
            predictedNextIndices = IntArray(0)
        }
        val nowMs = System.currentTimeMillis()
        val cur = _state.value
        val (locked, syncConf) = if (match.cue.startMs >= 0L) {
            recordTimedSyncAnchor(match.cue.startMs, nowMs)
        } else {
            cur.isTimelineLocked to cur.syncConfidencePercent
        }
        val lockBadge = if (locked) " • قفل زمان‌بندی $syncConf٪" else ""
        val fastBadge = if (match.isInstantPackVerified) " • تایید فوری" else ""
        _state.value = cur.copy(
            matchedCount = cur.matchedCount + 1,
            currentCueIndex = matchedIdx,
            activePreviewText = match.cue.translatedText,
            playbackPositionMs = if (match.cue.startMs >= 0L) match.cue.startMs else cur.playbackPositionMs,
            isTimelineLocked = locked,
            syncConfidencePercent = syncConf,
            lastMatchedRuleNumber = match.matchedRule.number,
            lastMatchedRuleTitleFa = match.matchedRule.titleFa,
            lastMatchLatencyUs = match.matchLatencyUs,
            smartRuleHits = smartMatcher.getRuleHitSnapshot(),
            statusMessageFa = "مخزن بازی #${matchedIdx + 1} (${match.cue.groupHint.titleFa} • ${(match.confidence * 100).toInt()}٪ • قانون ${match.matchedRule.number}$fastBadge$lockBadge)"
        )
    }

    /**
     * O(log N) binary search over pre-sorted timed cues — handles 100,000+ subtitle lines in <0.005ms.
     */
    internal fun findTimedCueAtBinary(effectiveMs: Long): SubtitleScriptCue? {
        val sortedIdx = timedCueIndices
        val list = cues
        if (sortedIdx.isEmpty() || list.isEmpty()) return null

        var lo = 0
        var hi = sortedIdx.lastIndex
        var candidatePos = -1
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            val start = list[sortedIdx[mid]].startMs
            if (start <= effectiveMs) {
                candidatePos = mid
                lo = mid + 1
            } else {
                hi = mid - 1
            }
        }
        if (candidatePos < 0) return null
        // Check candidatePos and up to 3 preceding overlapping cues
        var p = candidatePos
        val floor = (candidatePos - 3).coerceAtLeast(0)
        while (p >= floor) {
            val cue = list[sortedIdx[p]]
            val end = if (cue.endMs > cue.startMs) cue.endMs else cue.startMs + 4200L
            if (effectiveMs in cue.startMs..end) {
                return cue
            }
            p--
        }
        return null
    }

    fun startOrResumeTimedPlayback() {
        val cur = _state.value
        if (!cur.isLoaded || timedCueIndices.isEmpty()) return
        if (playbackJob?.isActive == true) return
        lastVisualActivityMs = System.currentTimeMillis()
        _state.value = cur.copy(
            isEnabled = true,
            isTimedPlaying = true,
            isAutoPausedByScreen = false,
            statusMessageFa = "پخش همگام زمان‌بندی (SyncEngine v2) فعال شد."
        )
        playbackJob = scope.launch(Dispatchers.Default) {
            var lastTick = System.currentTimeMillis()
            while (isActive && _state.value.isTimedPlaying) {
                delay(70L)
                val now = System.currentTimeMillis()
                val dt = (now - lastTick).coerceIn(0L, 500L)
                lastTick = now

                val stateNow = _state.value
                // Smart screen-pause detector: if visual OCR/motion has gone completely static > 5.5s
                // after receiving visual frames, pause clock until screen resumes.
                if (hasReceivedVisualSignal && (now - lastVisualActivityMs) > 5_500L) {
                    if (!stateNow.isAutoPausedByScreen) {
                        _state.value = stateNow.copy(
                            isAutoPausedByScreen = true,
                            statusMessageFa = "مکث خودکار زمان‌بندی (صفحه بازی ثابت/متوقف شده است)"
                        )
                    }
                    continue
                }

                val nextPos = stateNow.playbackPositionMs + dt
                val effectiveMs = (nextPos + stateNow.timeOffsetMs).coerceAtLeast(0L)
                val matched = findTimedCueAtBinary(effectiveMs)

                if (matched != null) {
                    if (activeTimedCueIndex != matched.index) {
                        activeTimedCueIndex = matched.index
                        onTimedCueChanged?.invoke(matched.groupHint, matched.translatedText)
                        _state.value = stateNow.copy(
                            playbackPositionMs = nextPos,
                            currentCueIndex = matched.index,
                            activePreviewText = matched.translatedText,
                            isAutoPausedByScreen = false
                        )
                    } else {
                        _state.value = stateNow.copy(playbackPositionMs = nextPos)
                    }
                } else {
                    if (activeTimedCueIndex != -1) {
                        val prevCue = cues.getOrNull(activeTimedCueIndex)
                        activeTimedCueIndex = -1
                        onTimedCueChanged?.invoke(prevCue?.groupHint ?: ZoneGroup.SUBTITLE, null)
                    }
                    _state.value = stateNow.copy(playbackPositionMs = nextPos, activePreviewText = "")
                }
            }
        }
    }

    fun pauseTimedPlayback() {
        playbackJob?.cancel()
        playbackJob = null
        _state.value = _state.value.copy(
            isTimedPlaying = false,
            statusMessageFa = "پخش زیرنویس آماده متوقف (مکث) شد."
        )
    }

    fun stopTimedPlayback(clearOutput: Boolean = true) {
        playbackJob?.cancel()
        playbackJob = null
        if (clearOutput && activeTimedCueIndex != -1) {
            val prevCue = cues.getOrNull(activeTimedCueIndex)
            onTimedCueChanged?.invoke(prevCue?.groupHint ?: ZoneGroup.SUBTITLE, null)
        }
        activeTimedCueIndex = -1
        _state.value = _state.value.copy(
            isTimedPlaying = false,
            playbackPositionMs = 0L,
            activePreviewText = ""
        )
    }

    fun nudgeTimeOffset(deltaMs: Long) {
        val nextOffset = (_state.value.timeOffsetMs + deltaMs).coerceIn(-600_000L, 600_000L)
        _state.value = _state.value.copy(
            timeOffsetMs = nextOffset,
            statusMessageFa = "تنظیم زمان‌بندی: ${formatOffsetSeconds(nextOffset)}"
        )
    }

    fun seekToCueIndex(index: Int) {
        val cue = cues.getOrNull(index) ?: return
        lastMatchedIndex = index
        val targetMs = cue.startMs.coerceAtLeast(0L)
        _state.value = _state.value.copy(
            currentCueIndex = index,
            playbackPositionMs = targetMs,
            activePreviewText = cue.translatedText
        )
        if (cue.translatedText.isNotBlank()) {
            onTimedCueChanged?.invoke(cue.groupHint, cue.translatedText)
        }
    }

    private fun formatOffsetSeconds(offsetMs: Long): String {
        val sign = if (offsetMs >= 0) "+" else ""
        return String.format(Locale.US, "%s%.1f ثانیه", sign, offsetMs / 1000f)
    }

    private fun resolveDisplayName(context: Context, uri: Uri): String {
        runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0) return c.getString(idx) ?: "subtitle"
                }
            }
        }
        return uri.lastPathSegment?.substringAfterLast('/') ?: "subtitle"
    }

    companion object {
        private val ASS_TAG_REGEX = Regex("\\{[^}]*\\}")
        private val HTML_TAG_REGEX = Regex("<[^>]+>")
        private val PERSIAN_CHAR_REGEX = Regex("[\\u0600-\\u06FF]")
        private val LATIN_CHAR_REGEX = Regex("[A-Za-z]")
        private val SRT_TIME_REGEX = Regex(
            "(\\d{1,2}):(\\d{2}):(\\d{2})[,.](\\d{1,3})\\s*-->\\s*(\\d{1,2}):(\\d{2}):(\\d{2})[,.](\\d{1,3})"
        )
        private val VTT_SHORT_TIME_REGEX = Regex(
            "(\\d{1,2}):(\\d{2})[,.](\\d{1,3})\\s*-->\\s*(\\d{1,2}):(\\d{2})[,.](\\d{1,3})"
        )
        private val ASS_POS_REGEX = Regex("\\\\pos\\((\\d+(?:\\.\\d+)?),(\\d+(?:\\.\\d+)?)\\)")
        private val ASS_AN_REGEX = Regex("\\\\an(\\d)")

        fun decodeTextSmart(bytes: ByteArray): String {
            if (bytes.size >= 2) {
                if (bytes[0] == 0xFF.toByte() && bytes[1] == 0xFE.toByte()) {
                    return String(bytes, 2, bytes.size - 2, StandardCharsets.UTF_16LE)
                }
                if (bytes[0] == 0xFE.toByte() && bytes[1] == 0xFF.toByte()) {
                    return String(bytes, 2, bytes.size - 2, StandardCharsets.UTF_16BE)
                }
            }
            val utf8 = String(bytes, StandardCharsets.UTF_8).removePrefix("\uFEFF")
            if (!utf8.contains('\uFFFD')) return utf8
            return runCatching { String(bytes, charset("windows-1256")) }.getOrDefault(utf8)
        }

        internal fun detectFormat(fileName: String, trimmed: String): SubtitleScriptFormat {
            val ext = fileName.substringAfterLast('.', "").lowercase(Locale.ROOT)
            return when {
                ext == "srt" -> SubtitleScriptFormat.SRT
                ext == "ass" || ext == "ssa" -> SubtitleScriptFormat.ASS
                ext == "vtt" -> SubtitleScriptFormat.VTT
                ext == "json" -> SubtitleScriptFormat.JSON
                ext == "csv" || ext == "tsv" -> SubtitleScriptFormat.CSV_TSV
                ext == "xml" -> SubtitleScriptFormat.XML
                ext == "po" -> SubtitleScriptFormat.PO
                ext == "strings" -> SubtitleScriptFormat.STRINGS
                ext == "sub" -> SubtitleScriptFormat.SUB
                ext == "oxt" -> SubtitleScriptFormat.OXT
                ext == "txt" -> SubtitleScriptFormat.TXT
                trimmed.startsWith("Version 2 ", ignoreCase = true) && trimmed.contains("{") -> SubtitleScriptFormat.OXT
                trimmed.startsWith("WEBVTT", ignoreCase = true) -> SubtitleScriptFormat.VTT
                trimmed.contains("[Events]", ignoreCase = true) && trimmed.contains("Dialogue:", ignoreCase = true) -> SubtitleScriptFormat.ASS
                trimmed.startsWith("{") || trimmed.startsWith("[") -> SubtitleScriptFormat.JSON
                trimmed.startsWith("<") -> SubtitleScriptFormat.XML
                trimmed.contains("msgid \"") && trimmed.contains("msgstr \"") -> SubtitleScriptFormat.PO
                SRT_TIME_REGEX.containsMatchIn(trimmed) -> SubtitleScriptFormat.SRT
                trimmed.lineSequence().take(10).count { it.contains('\t') || it.contains(',') } >= 3 -> SubtitleScriptFormat.CSV_TSV
                else -> SubtitleScriptFormat.TXT
            }
        }

        fun parseScriptContent(fileName: String, rawText: String): Pair<SubtitleScriptFormat, List<SubtitleScriptCue>> {
            val trimmed = rawText.trimStart('\uFEFF', ' ', '\n', '\r', '\t')
            val detected = detectFormat(fileName, trimmed)

            val cues = when (detected) {
                SubtitleScriptFormat.SRT -> parseSrtOrVtt(trimmed)
                SubtitleScriptFormat.VTT -> parseSrtOrVtt(trimmed)
                SubtitleScriptFormat.ASS -> parseAss(trimmed)
                SubtitleScriptFormat.JSON -> parseJson(trimmed)
                SubtitleScriptFormat.CSV_TSV -> parseCsvOrTsv(trimmed)
                SubtitleScriptFormat.XML -> parseXml(trimmed)
                SubtitleScriptFormat.PO -> parsePo(trimmed)
                SubtitleScriptFormat.STRINGS -> parseStringsFile(trimmed)
                SubtitleScriptFormat.SUB -> parseMicroDvdSub(trimmed)
                SubtitleScriptFormat.OXT -> parseGtaOxt(trimmed)
                SubtitleScriptFormat.TXT, SubtitleScriptFormat.ZIP_RAR_PACK, SubtitleScriptFormat.UNKNOWN -> parseGenericTxt(trimmed)
            }
            return detected to cues.mapIndexed { idx, cue -> cue.copy(index = idx) }
        }

        private val GTA_COLOR_TAG_REGEX = Regex("~[a-zA-Z0-9_]+~")

        private fun parseGtaOxt(content: String): List<SubtitleScriptCue> {
            val out = mutableListOf<SubtitleScriptCue>()
            content.replace("\r\n", "\n").lines().forEach { rawLine ->
                val line = rawLine.trim()
                if (line.isEmpty() || line.startsWith("//") || line.startsWith("Version ") || line == "{" || line == "}") {
                    return@forEach
                }
                val eqIdx = line.indexOf('=')
                if (eqIdx <= 0) return@forEach
                val rawValue = line.substring(eqIdx + 1)
                    .replace("~n~", " ")
                    .let { GTA_COLOR_TAG_REGEX.replace(it, "") }
                    .replace(Regex("\\s{2,}"), " ")
                    .trim()
                if (rawValue.isEmpty()) return@forEach
                val hasFa = PERSIAN_CHAR_REGEX.containsMatchIn(rawValue)
                val hasLat = LATIN_CHAR_REGEX.containsMatchIn(rawValue)
                val pair = when {
                    hasFa && !hasLat -> "" to rawValue
                    !hasFa && hasLat -> rawValue to ""
                    else -> {
                        val sep = when {
                            rawValue.contains("|||") -> "|||"
                            rawValue.contains("=>") -> "=>"
                            rawValue.contains("|") -> "|"
                            rawValue.contains("\t") -> "\t"
                            else -> null
                        }
                        if (sep != null) {
                            rawValue.substringBefore(sep).trim() to rawValue.substringAfter(sep).trim()
                        } else {
                            "" to rawValue
                        }
                    }
                }
                if (pair.first.isNotBlank() || pair.second.isNotBlank()) {
                    out.add(buildCue(out.size, -1L, -1L, pair.first, pair.second, ZoneGroup.SUBTITLE))
                }
            }
            return out
        }

        private val XML_ENTRY_REGEX = Regex(
            "<(?:string|entry|row|line|subtitle|item)[^>]*?(?:en|source|original|name|key)=[\"']([^\"']+)[\"'][^>]*>([\\s\\S]*?)</(?:string|entry|row|line|subtitle|item)>",
            RegexOption.IGNORE_CASE
        )
        private val PO_BLOCK_REGEX = Regex(
            "msgid\\s+\"([^\"]+)\"\\s+msgstr\\s+\"([^\"]+)\""
        )
        private val STRINGS_LINE_REGEX = Regex("^\"([^\"]+)\"\\s*=\\s*\"([^\"]+)\"\\s*;?$")
        private val MICRODVD_REGEX = Regex("^\\{(\\d+)\\}\\{(\\d+)\\}(.+)$")

        private fun parseXml(content: String): List<SubtitleScriptCue> {
            val out = mutableListOf<SubtitleScriptCue>()
            XML_ENTRY_REGEX.findAll(content).forEach { m ->
                val src = HTML_TAG_REGEX.replace(m.groupValues[1], "").trim()
                val fa = HTML_TAG_REGEX.replace(m.groupValues[2], "").trim()
                if (src.isNotBlank() && fa.isNotBlank()) {
                    out.add(buildCue(out.size, -1L, -1L, src, fa, ZoneGroup.SUBTITLE))
                }
            }
            return out
        }

        private fun parsePo(content: String): List<SubtitleScriptCue> {
            val out = mutableListOf<SubtitleScriptCue>()
            PO_BLOCK_REGEX.findAll(content.replace("\r\n", "\n")).forEach { m ->
                val src = m.groupValues[1].replace("\\n", " ").replace("\\\"", "\"").trim()
                val fa = m.groupValues[2].replace("\\n", "\n").replace("\\\"", "\"").trim()
                if (src.isNotBlank() && fa.isNotBlank()) {
                    out.add(buildCue(out.size, -1L, -1L, src, fa, ZoneGroup.SUBTITLE))
                }
            }
            return out
        }

        private fun parseStringsFile(content: String): List<SubtitleScriptCue> {
            val out = mutableListOf<SubtitleScriptCue>()
            content.replace("\r\n", "\n").lines().forEach { raw ->
                val match = STRINGS_LINE_REGEX.find(raw.trim()) ?: return@forEach
                val src = match.groupValues[1].replace("\\n", " ").trim()
                val fa = match.groupValues[2].replace("\\n", "\n").trim()
                if (src.isNotBlank() && fa.isNotBlank()) {
                    out.add(buildCue(out.size, -1L, -1L, src, fa, ZoneGroup.SUBTITLE))
                }
            }
            return out
        }

        private fun parseMicroDvdSub(content: String): List<SubtitleScriptCue> {
            val out = mutableListOf<SubtitleScriptCue>()
            val fps = 25.0
            content.replace("\r\n", "\n").lines().forEach { raw ->
                val m = MICRODVD_REGEX.find(raw.trim()) ?: return@forEach
                val sFrame = m.groupValues[1].toLongOrNull() ?: return@forEach
                val eFrame = m.groupValues[2].toLongOrNull() ?: return@forEach
                val textLines = m.groupValues[3].split('|').map { it.trim() }.filter { it.isNotEmpty() }
                if (textLines.isEmpty()) return@forEach
                val (src, fa) = splitBilingualLines(textLines)
                val startMs = ((sFrame / fps) * 1000.0).toLong()
                val endMs = ((eFrame / fps) * 1000.0).toLong()
                out.add(buildCue(out.size, startMs, endMs, src, fa, ZoneGroup.SUBTITLE))
            }
            return out
        }

        private fun parseSrtOrVtt(content: String): List<SubtitleScriptCue> {
            val blocks = content.replace("\r\n", "\n").replace('\r', '\n').split(Regex("\n\\s*\n"))
            val out = mutableListOf<SubtitleScriptCue>()
            for (block in blocks) {
                val lines = block.lines().map { it.trim() }.filter { it.isNotEmpty() }
                if (lines.isEmpty()) continue
                if (lines.first().startsWith("WEBVTT", ignoreCase = true) || lines.first().startsWith("NOTE")) continue

                val timeLineIdx = lines.indexOfFirst { it.contains("-->") }
                if (timeLineIdx < 0) continue
                val timeLine = lines[timeLineIdx]
                val (startMs, endMs) = parseTimestampRange(timeLine) ?: continue
                val textLines = lines.drop(timeLineIdx + 1)
                    .map { HTML_TAG_REGEX.replace(ASS_TAG_REGEX.replace(it, ""), "").trim() }
                    .filter { it.isNotEmpty() }
                if (textLines.isEmpty()) continue

                val (src, fa) = splitBilingualLines(textLines)
                out.add(buildCue(out.size, startMs, endMs, src, fa, ZoneGroup.SUBTITLE))
            }
            return out
        }

        private fun parseAss(content: String): List<SubtitleScriptCue> {
            val out = mutableListOf<SubtitleScriptCue>()
            var playResY = 1080f
            var playResX = 1920f
            val lines = content.replace("\r\n", "\n").replace('\r', '\n').lines()
            for (rawLine in lines) {
                val line = rawLine.trim()
                if (line.startsWith("PlayResY:", ignoreCase = true)) {
                    playResY = line.substringAfter(':').trim().toFloatOrNull() ?: 1080f
                } else if (line.startsWith("PlayResX:", ignoreCase = true)) {
                    playResX = line.substringAfter(':').trim().toFloatOrNull() ?: 1920f
                }
                if (!line.startsWith("Dialogue:", ignoreCase = true)) continue
                val payload = line.substringAfter(':').trim()
                val parts = payload.split(',', limit = 10)
                if (parts.size < 10) continue
                val startMs = parseAssTime(parts[1].trim())
                val endMs = parseAssTime(parts[2].trim())
                val rawText = parts[9]
                val groupHint = inferAssGroupHint(rawText, playResX, playResY)
                val cleanText = ASS_TAG_REGEX.replace(rawText, "")
                    .replace("\\N", "\n")
                    .replace("\\n", "\n")
                    .replace("\\h", " ")
                    .trim()
                val textLines = cleanText.lines().map { it.trim() }.filter { it.isNotEmpty() }
                if (textLines.isEmpty()) continue
                val (src, fa) = splitBilingualLines(textLines)
                out.add(buildCue(out.size, startMs, endMs, src, fa, groupHint))
            }
            return out
        }

        private fun inferAssGroupHint(rawAssText: String, playResX: Float, playResY: Float): ZoneGroup {
            val posMatch = ASS_POS_REGEX.find(rawAssText)
            if (posMatch != null) {
                val x = posMatch.groupValues[1].toFloatOrNull() ?: 0f
                val y = posMatch.groupValues[2].toFloatOrNull() ?: 0f
                val xPct = (x / playResX.coerceAtLeast(1f)).coerceIn(0f, 1f)
                val yPct = (y / playResY.coerceAtLeast(1f)).coerceIn(0f, 1f)
                return when {
                    yPct < 0.30f && xPct < 0.45f -> ZoneGroup.GUIDE
                    yPct < 0.30f && xPct >= 0.45f -> ZoneGroup.OBJECTIVE
                    yPct >= 0.30f && yPct < 0.72f -> ZoneGroup.FREE
                    else -> ZoneGroup.SUBTITLE
                }
            }
            val an = ASS_AN_REGEX.find(rawAssText)?.groupValues?.getOrNull(1)?.toIntOrNull()
            return when (an) {
                7 -> ZoneGroup.GUIDE
                8, 9 -> ZoneGroup.OBJECTIVE
                4, 5, 6 -> ZoneGroup.FREE
                else -> ZoneGroup.SUBTITLE
            }
        }

        private fun parseJson(content: String): List<SubtitleScriptCue> {
            val out = mutableListOf<SubtitleScriptCue>()
            val trimmed = content.trim()
            if (trimmed.startsWith("[")) {
                val arr = JSONArray(trimmed)
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val src = obj.optString("en", obj.optString("source", obj.optString("original", obj.optString("key", ""))))
                    val fa = obj.optString("fa", obj.optString("persian", obj.optString("translated", obj.optString("text", obj.optString("value", "")))))
                    val startMs = obj.optLong("startMs", obj.optLong("start", -1L))
                    val endMs = obj.optLong("endMs", obj.optLong("end", -1L))
                    val groupId = obj.optString("group", "subtitle")
                    if (src.isNotBlank() || fa.isNotBlank()) {
                        out.add(buildCue(out.size, startMs, endMs, src, fa.ifBlank { src }, ZoneGroup.fromId(groupId)))
                    }
                }
            } else if (trimmed.startsWith("{")) {
                val root = JSONObject(trimmed)
                val listArr = root.optJSONArray("subtitles")
                    ?: root.optJSONArray("cues")
                    ?: root.optJSONArray("entries")
                    ?: root.optJSONArray("lines")
                if (listArr != null) {
                    return parseJson(listArr.toString())
                }
                val keys = root.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    val v = root.opt(k)
                    if (v is String && v.isNotBlank()) {
                        out.add(buildCue(out.size, -1L, -1L, k, v, ZoneGroup.SUBTITLE))
                    }
                }
            }
            return out
        }

        private fun parseCsvOrTsv(content: String): List<SubtitleScriptCue> {
            val out = mutableListOf<SubtitleScriptCue>()
            val lines = content.removePrefix("\uFEFF")
                .replace("\r\n", "\n")
                .replace('\r', '\n')
                .lines()
            for (rawLine in lines) {
                val line = rawLine.trim()
                if (line.isEmpty() || line.startsWith("#")) continue
                val sep = if (line.contains('\t')) '\t' else ','
                val cols = splitDelimitedLine(line, sep)
                if (cols.size < 2) continue
                val c0 = cols[0].trim()
                val c1 = cols[1].trim()
                if (c0.equals("source", true) ||
                    c0.equals("en", true) ||
                    c0.equals("id", true) ||
                    c0.equals("tablename", true) ||
                    c0.equals("table", true)
                ) continue

                // 4-column Rockstar bilingual corpus TSV: TableName \t Hash \t EnglishText \t PersianText
                if (sep == '\t' && cols.size >= 4 && cols[0].toLongOrNull() == null) {
                    val enRaw = cols[2].trim()
                    val faRaw = cols[3].trim()
                    if (enRaw.isNotEmpty() && faRaw.isNotEmpty()) {
                        val cleanEn = enRaw.replace("~n~", " ").replace("~N~", " ").replace(Regex("\\s+"), " ").trim()
                        val cleanFa = faRaw.replace("~n~", "\n").replace("~N~", "\n").trim()
                        val groupHint = classifyGroupFromTableName(c0)
                        out.add(buildCue(out.size, -1L, -1L, cleanEn, cleanFa, groupHint))
                        continue
                    }
                }

                // Check if 3+ columns: start, end, text OR id, en, fa
                if (cols.size >= 3 && cols[0].toLongOrNull() != null && cols[1].toLongOrNull() != null) {
                    val startMs = cols[0].toLong()
                    val endMs = cols[1].toLong()
                    val src = if (cols.size >= 4) cols[2].trim().replace("~n~", " ") else ""
                    val fa = (if (cols.size >= 4) cols[3].trim() else cols[2].trim()).replace("~n~", "\n")
                    if (fa.isNotBlank()) out.add(buildCue(out.size, startMs, endMs, src, fa, ZoneGroup.SUBTITLE))
                } else if (cols.size >= 3 && (LATIN_CHAR_REGEX.containsMatchIn(cols[1]) && PERSIAN_CHAR_REGEX.containsMatchIn(cols[2]))) {
                    out.add(
                        buildCue(
                            out.size,
                            -1L,
                            -1L,
                            cols[1].trim().replace("~n~", " "),
                            cols[2].trim().replace("~n~", "\n"),
                            ZoneGroup.SUBTITLE
                        )
                    )
                } else {
                    out.add(
                        buildCue(
                            out.size,
                            -1L,
                            -1L,
                            c0.replace("~n~", " "),
                            c1.replace("~n~", "\n"),
                            ZoneGroup.SUBTITLE
                        )
                    )
                }
            }
            return out
        }

        private fun classifyGroupFromTableName(tableName: String): ZoneGroup {
            val lower = tableName.lowercase(Locale.ROOT)
            return when {
                lower.contains("help") || lower.contains("tut") || lower.contains("hint") || lower.contains("global") ->
                    ZoneGroup.GUIDE
                lower.contains("obj") || lower.contains("cell") || lower.contains("sms") ||
                    lower.contains("email") || lower.contains("phone") || lower.contains("web") ->
                    ZoneGroup.OBJECTIVE
                else -> ZoneGroup.SUBTITLE
            }
        }

        private fun parseGenericTxt(content: String): List<SubtitleScriptCue> {
            val out = mutableListOf<SubtitleScriptCue>()
            val lines = content.replace("\r\n", "\n").replace('\r', '\n').lines()
            for (rawLine in lines) {
                val line = rawLine.trim()
                if (line.isEmpty() || line.startsWith("#")) continue
                val sep = when {
                    line.contains("|||") -> "|||"
                    line.contains("=>") -> "=>"
                    line.contains(" -> ") -> " -> "
                    line.contains("\t") -> "\t"
                    line.contains("|") -> "|"
                    line.contains("=") && LATIN_CHAR_REGEX.containsMatchIn(line.substringBefore('=')) &&
                        PERSIAN_CHAR_REGEX.containsMatchIn(line.substringAfter('=')) -> "="
                    else -> null
                }
                if (sep != null) {
                    val left = line.substringBefore(sep).trim()
                    val right = line.substringAfter(sep).trim()
                    if (left.isNotEmpty() && right.isNotEmpty()) {
                        out.add(buildCue(out.size, -1L, -1L, left, right, ZoneGroup.SUBTITLE))
                    }
                } else if (PERSIAN_CHAR_REGEX.containsMatchIn(line)) {
                    val start = out.size * 4000L
                    out.add(buildCue(out.size, start, start + 3800L, "", line, ZoneGroup.SUBTITLE))
                }
            }
            return out
        }

        private fun splitDelimitedLine(line: String, delimiter: Char): List<String> {
            val cols = mutableListOf<String>()
            val sb = StringBuilder()
            var inQuotes = false
            var i = 0
            while (i < line.length) {
                val ch = line[i]
                when {
                    ch == '"' -> {
                        if (inQuotes && i + 1 < line.length && line[i + 1] == '"') {
                            sb.append('"')
                            i++
                        } else {
                            inQuotes = !inQuotes
                        }
                    }
                    ch == delimiter && !inQuotes -> {
                        cols.add(sb.toString())
                        sb.setLength(0)
                    }
                    else -> sb.append(ch)
                }
                i++
            }
            cols.add(sb.toString())
            return cols
        }

        private fun splitBilingualLines(lines: List<String>): Pair<String, String> {
            val faLines = lines.filter { PERSIAN_CHAR_REGEX.containsMatchIn(it) }
            val srcLines = lines.filter { !PERSIAN_CHAR_REGEX.containsMatchIn(it) && LATIN_CHAR_REGEX.containsMatchIn(it) }
            return if (faLines.isNotEmpty() && srcLines.isNotEmpty()) {
                srcLines.joinToString(" ") to faLines.joinToString("\n")
            } else if (faLines.isNotEmpty()) {
                "" to faLines.joinToString("\n")
            } else {
                "" to lines.joinToString("\n")
            }
        }

        private fun parseTimestampRange(line: String): Pair<Long, Long>? {
            val full = SRT_TIME_REGEX.find(line)
            if (full != null) {
                val s = toMs(
                    full.groupValues[1].toLong(),
                    full.groupValues[2].toLong(),
                    full.groupValues[3].toLong(),
                    padMs(full.groupValues[4])
                )
                val e = toMs(
                    full.groupValues[5].toLong(),
                    full.groupValues[6].toLong(),
                    full.groupValues[7].toLong(),
                    padMs(full.groupValues[8])
                )
                return s to e
            }
            val short = VTT_SHORT_TIME_REGEX.find(line)
            if (short != null) {
                val s = toMs(0L, short.groupValues[1].toLong(), short.groupValues[2].toLong(), padMs(short.groupValues[3]))
                val e = toMs(0L, short.groupValues[4].toLong(), short.groupValues[5].toLong(), padMs(short.groupValues[6]))
                return s to e
            }
            return null
        }

        private fun parseAssTime(token: String): Long {
            val parts = token.split(':', '.')
            if (parts.size < 4) return -1L
            val h = parts[0].toLongOrNull() ?: return -1L
            val m = parts[1].toLongOrNull() ?: return -1L
            val s = parts[2].toLongOrNull() ?: return -1L
            val cs = parts[3].toLongOrNull() ?: 0L
            return toMs(h, m, s, cs * 10L)
        }

        private fun padMs(raw: String): Long {
            return when (raw.length) {
                1 -> (raw.toLongOrNull() ?: 0L) * 100L
                2 -> (raw.toLongOrNull() ?: 0L) * 10L
                else -> raw.take(3).toLongOrNull() ?: 0L
            }
        }

        private fun toMs(h: Long, m: Long, s: Long, ms: Long): Long =
            ((h * 3600L) + (m * 60L) + s) * 1000L + ms

        private fun buildCue(
            index: Int,
            startMs: Long,
            endMs: Long,
            src: String,
            fa: String,
            groupHint: ZoneGroup
        ): SubtitleScriptCue {
            val normSrc = normalizeForMatching(src)
            return SubtitleScriptCue(
                index = index,
                startMs = startMs,
                endMs = endMs,
                sourceText = src.trim(),
                translatedText = fa.trim(),
                groupHint = groupHint,
                normalizedSource = normSrc,
                sourceTokens = tokenizeNormalized(normSrc)
            )
        }

        private const val MAX_TOKEN_POSTINGS = SmartBilingualMatcher.MAX_TOKEN_POSTINGS
        private const val MAX_PREFIX_POSTINGS = SmartBilingualMatcher.MAX_PREFIX_POSTINGS
        private const val PREDICTIVE_WINDOW_SIZE = SmartBilingualMatcher.PREDICTIVE_WINDOW_SIZE

        val STOP_WORDS: Set<String> = SmartBilingualMatcher.STOP_WORDS

        fun isDisallowedForAutoLearn(sourceText: String, translatedText: String): Boolean {
            val src = sourceText.trim()
            val fa = translatedText.trim()
            if (src.startsWith("GIST_", ignoreCase = true) || fa.startsWith("GIST_", ignoreCase = true)) {
                return true
            }
            if (src.contains("GIST_", ignoreCase = true) || fa.contains("GIST_", ignoreCase = true)) {
                return true
            }
            return OcrTextPipeline.hasSuspiciousOcrTokens(src)
        }

        private fun extractHeadPrefix(norm: String, wordCount: Int): String =
            SmartBilingualMatcher.extractHeadPrefix(norm, wordCount)

        fun normalizeForMatching(text: String): String =
            SmartBilingualMatcher.normalizeForMatching(text)

        fun tokenizeForIndex(norm: String): Set<String> =
            SmartBilingualMatcher.tokenizeNormalized(norm)

        private fun tokenizeNormalized(norm: String): Set<String> =
            SmartBilingualMatcher.tokenizeNormalized(norm)

        fun computeTrigramDice(a: String, b: String): Float =
            SmartBilingualMatcher.trigramDice(a, b)

        internal fun computeSimilarity(
            normA: String,
            tokensA: Set<String>,
            normB: String,
            tokensB: Set<String>
        ): Float = SmartBilingualMatcher.computeSimilarity(normA, tokensA, normB, tokensB)
    }
}
