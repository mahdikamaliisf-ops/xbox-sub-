package com.example.engine

import android.content.Context
import android.net.Uri
import com.example.model.ZoneGroup
import kotlin.math.abs
import kotlin.math.min
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext

data class SubtitleScriptCue(
    val index: Int,
    val startMs: Long = -1L,
    val endMs: Long = -1L,
    val sourceText: String = "",
    val translatedText: String = "",
    val groupHint: ZoneGroup = ZoneGroup.SUBTITLE,
    val normalizedSource: String = "",
    val sourceTokens: Set<String> = emptySet(),
    val speaker: String = "",
    val note: String = "",
    val sourceFile: String = "",
    val entryId: String = ""
) {
    /**
     * Formatted Persian display line: prefixes `speaker: ` when a speaker column exists and
     * isn't already included at the start of [translatedText], enabling SpeakerColorFormatter.
     */
    fun formattedDisplayText(): String {
        val fa = translatedText.trim()
        val sp = speaker.trim()
        if (sp.isEmpty() || fa.isEmpty()) return fa
        if (fa.startsWith("$sp:") || fa.startsWith("$sp：")) return fa
        return "$sp: $fa"
    }

    fun toXsubEntry(): XsubEntry = XsubEntry(
        en = sourceText.trim(),
        fa = translatedText.trim(),
        zone = groupHint,
        speaker = speaker.trim(),
        note = note.trim(),
        startMs = startMs,
        endMs = endMs,
        sourceFile = sourceFile.trim(),
        entryId = entryId.trim()
    )
}

data class SubtitleScriptMatch(
    val cue: SubtitleScriptCue,
    val confidence: Float,
    val isInstantPackVerified: Boolean = false,
    val matchedRule: BilingualMatchRule = BilingualMatchRule.EXACT_NORMALIZED,
    val matchLatencyUs: Long = 0L
)

data class XsubEngineUiState(
    val isLoaded: Boolean = false,
    val isEnabled: Boolean = false,
    val activeGameId: String = "",
    val activeGameName: String = "",
    val activeFileName: String = "",
    val activeVersion: String = "1.0",
    val activeAuthor: String = "",
    val activeUpdated: String = "",
    val activeSectionsSummary: String = "",
    val totalCues: Int = 0,
    val matchedCount: Int = 0,
    val currentCueIndex: Int = -1,
    val isTimelineLocked: Boolean = false,
    val syncConfidencePercent: Int = 0,
    val playbackPositionMs: Long = 0L,
    val lastMatchedRuleNumber: Int = 0,
    val lastMatchedRuleTitleFa: String = "",
    val lastMatchLatencyUs: Long = 0L,
    val smartRuleHits: Map<Int, Int> = emptyMap(),
    val activePreviewText: String = "",
    val statusMessageFa: String = "هیچ فایل .xsub فعالی انتخاب نشده است."
)

/**
 * Pure Offline `.xsub` / `.tsv` Bilingual Matching Engine.
 * Powered by the 10-rule [SmartBilingualMatcher] so OCR lines match instantly (0ms–<2ms)
 * without ever invoking a live translator.
 */
class SubtitleScriptEngine {

    private val _state = MutableStateFlow(XsubEngineUiState())
    val state: StateFlow<XsubEngineUiState> = _state.asStateFlow()

    private val _documents = MutableStateFlow<List<XsubDocumentSummary>>(emptyList())
    val documents: StateFlow<List<XsubDocumentSummary>> = _documents.asStateFlow()

    private val _activeDocument = MutableStateFlow<XsubDocument?>(null)
    val activeDocument: StateFlow<XsubDocument?> = _activeDocument.asStateFlow()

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
    private var lastMatchedIndex: Int = -1

    @Volatile
    private var predictedNextIndices: IntArray = IntArray(0)

    private val syncAnchorLock = Any()
    private val recentAnchorOriginsMs = ArrayDeque<Long>(6)

    fun refreshLibrary(context: Context) {
        _documents.value = XsubLibraryRepository.listDocuments(context)
    }

    suspend fun importFromUri(
        context: Context,
        uri: Uri,
        preferredGameName: String? = null
    ): Result<XsubDocument> = withContext(Dispatchers.IO) {
        val result = XsubLibraryRepository.importFromUri(context, uri, preferredGameName)
        result.onSuccess { doc ->
            _documents.value = XsubLibraryRepository.listDocuments(context)
            activateDocument(doc, enabled = true)
        }
        result
    }

    suspend fun createEmptyGame(
        context: Context,
        gameName: String,
        author: String = ""
    ): Result<XsubDocument> = withContext(Dispatchers.IO) {
        val result = XsubLibraryRepository.createEmptyDocument(context, gameName, author)
        result.onSuccess { doc ->
            _documents.value = XsubLibraryRepository.listDocuments(context)
            activateDocument(doc, enabled = true)
        }
        result
    }

    suspend fun loadGameById(
        context: Context,
        gameId: String,
        enabled: Boolean = true
    ): Result<XsubDocument> = withContext(Dispatchers.IO) {
        if (gameId.isBlank()) {
            clearActiveDocument()
            return@withContext Result.failure(IllegalArgumentException("شناسه بازی نامعتبر است."))
        }
        val currentDoc = _activeDocument.value
        if (currentDoc != null && currentDoc.header.gameId == gameId) {
            _state.value = _state.value.copy(isEnabled = enabled)
            return@withContext Result.success(currentDoc)
        }
        val loaded = XsubLibraryRepository.loadDocument(context, gameId)
            ?: return@withContext Result.failure(IllegalStateException("فایل .xsub این بازی پیدا نشد."))
        activateDocument(loaded, enabled = enabled)
        Result.success(loaded)
    }

    suspend fun saveDocument(
        context: Context,
        doc: XsubDocument,
        reactivateIfSame: Boolean = true
    ): Result<XsubDocument> = withContext(Dispatchers.IO) {
        val result = XsubLibraryRepository.saveDocument(context, doc)
        result.onSuccess { saved ->
            _documents.value = XsubLibraryRepository.listDocuments(context)
            if (reactivateIfSame && _state.value.activeGameId == saved.header.gameId) {
                activateDocument(saved, enabled = _state.value.isEnabled)
            }
        }
        result
    }

    suspend fun deleteDocument(context: Context, gameId: String): Boolean = withContext(Dispatchers.IO) {
        val deleted = XsubLibraryRepository.deleteDocument(context, gameId)
        _documents.value = XsubLibraryRepository.listDocuments(context)
        if (_state.value.activeGameId == gameId) {
            clearActiveDocument()
        }
        deleted
    }

    suspend fun exportToUri(context: Context, gameId: String, targetUri: Uri, asTsv: Boolean): Result<Int> =
        withContext(Dispatchers.IO) {
            XsubLibraryRepository.exportToUri(context, gameId, targetUri, asTsv)
        }

    fun activateDocument(doc: XsubDocument, enabled: Boolean = true) {
        val parsedCues = doc.toSubtitleScriptCues()
        _activeDocument.value = doc
        loadIndexedCues(
            gameId = doc.header.gameId,
            gameName = doc.header.gameName,
            fileName = "${doc.header.gameId}.${XsubFormatCodec.FILE_EXTENSION}",
            version = doc.header.version,
            author = doc.header.author,
            updated = doc.header.updated,
            sectionsSummary = doc.sectionBreakdownFa(),
            parsedCues = parsedCues,
            enabled = enabled
        )
    }

    fun setEnabled(enabled: Boolean) {
        _state.value = _state.value.copy(isEnabled = enabled)
    }

    fun clearActiveDocument() {
        cues = emptyList()
        _activeDocument.value = null
        _activeCues.value = emptyList()
        exactSourceIndex = HashMap()
        prefix2Index = HashMap()
        prefix3Index = HashMap()
        invertedTokenIndex = HashMap()
        lastMatchedIndex = -1
        predictedNextIndices = IntArray(0)
        smartMatcher.clearRuntimeCaches()
        synchronized(syncAnchorLock) {
            recentAnchorOriginsMs.clear()
        }
        _state.value = XsubEngineUiState()
    }

    /**
     * Test-friendly loader using [XsubFormatCodec] (accepts `#XSUB v1` or plain `.tsv`).
     */
    internal fun loadRawScriptForTest(fileName: String, rawText: String): XsubEngineUiState {
        val doc = XsubFormatCodec.parse(rawText, fallbackGameName = fileName).getOrThrow()
        activateDocument(doc, enabled = true)
        return _state.value
    }

    /**
     * Test-friendly loader for pre-built cues (e.g., testing Rule 9 timeline bias directly).
     */
    internal fun loadCuesForTest(gameName: String, testCues: List<SubtitleScriptCue>): XsubEngineUiState {
        val indexed = testCues.mapIndexed { idx, cue ->
            val norm = cue.normalizedSource.ifBlank { SmartBilingualMatcher.normalizeForMatching(cue.sourceText) }
            cue.copy(
                index = idx,
                normalizedSource = norm,
                sourceTokens = cue.sourceTokens.ifEmpty { SmartBilingualMatcher.tokenizeNormalized(norm) }
            )
        }
        _activeDocument.value = null
        loadIndexedCues(
            gameId = XsubFormatCodec.slugifyGameId(gameName),
            gameName = gameName,
            fileName = "$gameName.xsub",
            version = "1.0",
            author = "",
            updated = XsubFormatCodec.todayIsoDate(),
            sectionsSummary = "دیالوگ: ${indexed.size}",
            parsedCues = indexed,
            enabled = true
        )
        return _state.value
    }

    private fun loadIndexedCues(
        gameId: String,
        gameName: String,
        fileName: String,
        version: String,
        author: String,
        updated: String,
        sectionsSummary: String,
        parsedCues: List<SubtitleScriptCue>,
        enabled: Boolean
    ) {
        cues = parsedCues
        _activeCues.value = parsedCues
        rebuildFastLookupIndexes(parsedCues)
        lastMatchedIndex = -1
        _state.value = XsubEngineUiState(
            isLoaded = true,
            isEnabled = enabled,
            activeGameId = gameId,
            activeGameName = gameName,
            activeFileName = fileName,
            activeVersion = version,
            activeAuthor = author,
            activeUpdated = updated,
            activeSectionsSummary = sectionsSummary,
            totalCues = parsedCues.size,
            statusMessageFa = if (parsedCues.isEmpty()) {
                "فایل «$gameName» خالی است. خطوط دوزبانه را از ویرایشگر اضافه کنید."
            } else {
                "فایل XSUB «$gameName» (${parsedCues.size} خط) آماده است • تطبیق آنی آفلاین"
            }
        )
    }

    private fun rebuildFastLookupIndexes(list: List<SubtitleScriptCue>) {
        val exact = HashMap<String, MutableList<Int>>(list.size)
        val p2Lists = HashMap<String, MutableList<Int>>(min(list.size, 65_536))
        val p3Lists = HashMap<String, MutableList<Int>>(min(list.size, 65_536))
        val invertedLists = HashMap<String, MutableList<Int>>(min(list.size * 2, 131_072))

        list.forEachIndexed { idx, cue ->
            if (cue.normalizedSource.isEmpty() || cue.translatedText.isEmpty()) return@forEachIndexed
            exact.getOrPut(cue.normalizedSource) { mutableListOf() }.add(idx)

            val head2 = SmartBilingualMatcher.extractHeadPrefix(cue.normalizedSource, 2)
            if (head2.isNotEmpty()) {
                val bucket = p2Lists.getOrPut(head2) { mutableListOf() }
                if (bucket.size < SmartBilingualMatcher.MAX_PREFIX_POSTINGS) bucket.add(idx)
            }
            val head3 = SmartBilingualMatcher.extractHeadPrefix(cue.normalizedSource, 3)
            if (head3.isNotEmpty()) {
                val bucket = p3Lists.getOrPut(head3) { mutableListOf() }
                if (bucket.size < SmartBilingualMatcher.MAX_PREFIX_POSTINGS) bucket.add(idx)
            }

            for (token in cue.sourceTokens) {
                if (token.length < 2 || token in SmartBilingualMatcher.STOP_WORDS) continue
                val bucket = invertedLists.getOrPut(token) { mutableListOf() }
                if (bucket.size < SmartBilingualMatcher.MAX_TOKEN_POSTINGS) {
                    bucket.add(idx)
                }
            }
        }

        exactSourceIndex = exact
        prefix2Index = p2Lists.mapValuesTo(HashMap(p2Lists.size)) { it.value.toIntArray() }
        prefix3Index = p3Lists.mapValuesTo(HashMap(p3Lists.size)) { it.value.toIntArray() }
        invertedTokenIndex = invertedLists.mapValuesTo(HashMap(invertedLists.size)) { it.value.toIntArray() }
        predictedNextIndices = IntArray(0)
        smartMatcher.clearRuntimeCaches()
        synchronized(syncAnchorLock) {
            recentAnchorOriginsMs.clear()
        }
    }

    /**
     * Read-only fast probe (<0.2ms) for Zero-Wait Verification without mutating anchor or stats.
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
     * Matches recognized OCR English text against the active `.xsub` document using the 10-rule
     * [SmartBilingualMatcher] — zero live translator calls required.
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
                    recentAnchorOriginsMs.clear()
                }
            }
            if (recentAnchorOriginsMs.size >= 5) {
                recentAnchorOriginsMs.removeFirst()
            }
            recentAnchorOriginsMs.addLast(observedOrigin)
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
            val end = min(matchedIdx + SmartBilingualMatcher.PREDICTIVE_WINDOW_SIZE, snapshot.lastIndex)
            val staged = IntArray(end - matchedIdx)
            for (k in 1..(end - matchedIdx)) {
                staged[k - 1] = matchedIdx + k
            }
            predictedNextIndices = staged
        } else {
            predictedNextIndices = IntArray(0)
        }
        val cur = _state.value
        val (locked, syncConf) = if (match.cue.startMs >= 0L) {
            recordTimedSyncAnchor(match.cue.startMs)
        } else {
            cur.isTimelineLocked to cur.syncConfidencePercent
        }
        val displayPreview = match.cue.formattedDisplayText()
        _state.value = cur.copy(
            matchedCount = cur.matchedCount + 1,
            currentCueIndex = matchedIdx,
            activePreviewText = displayPreview,
            playbackPositionMs = if (match.cue.startMs >= 0L) match.cue.startMs else cur.playbackPositionMs,
            isTimelineLocked = locked,
            syncConfidencePercent = syncConf,
            lastMatchedRuleNumber = match.matchedRule.number,
            lastMatchedRuleTitleFa = match.matchedRule.titleFa,
            lastMatchLatencyUs = match.matchLatencyUs,
            smartRuleHits = smartMatcher.getRuleHitSnapshot(),
            statusMessageFa = "XSUB #${matchedIdx + 1} (${match.cue.groupHint.titleFa} • ${(match.confidence * 100).toInt()}٪ • قانون ${match.matchedRule.number} • ${match.matchLatencyUs}µs)"
        )
    }

    companion object {
        fun normalizeForMatching(text: String): String =
            SmartBilingualMatcher.normalizeForMatching(text)

        fun tokenizeForIndex(norm: String): Set<String> =
            SmartBilingualMatcher.tokenizeNormalized(norm)

        fun computeTrigramDice(a: String, b: String): Float =
            SmartBilingualMatcher.trigramDice(a, b)
    }
}
