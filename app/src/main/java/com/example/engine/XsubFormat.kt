package com.example.engine

import com.example.model.ZoneGroup
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class XsubHeader(
    val gameId: String,
    val gameName: String,
    val version: String = "1.0",
    val language: String = "en->fa",
    val author: String = "",
    val updated: String = XsubFormatCodec.todayIsoDate(),
    val columns: List<String> = listOf("en", "fa"),
    val detectedSchemaSummaryFa: String = ""
)

data class XsubEntry(
    val en: String,
    val fa: String,
    val zone: ZoneGroup = ZoneGroup.SUBTITLE,
    val speaker: String = "",
    val note: String = "",
    val startMs: Long = -1L,
    val endMs: Long = -1L,
    val sourceFile: String = "",
    val entryId: String = ""
)

data class XsubDocument(
    val header: XsubHeader,
    val entries: List<XsubEntry>
) {
    val cueCount: Int get() = entries.size
    val hasSpeakerColumn: Boolean get() = entries.any { it.speaker.isNotBlank() }
    val hasNoteColumn: Boolean get() = entries.any { it.note.isNotBlank() }
    val hasTimeColumn: Boolean get() = entries.any { it.startMs >= 0L }
    val hasEndTimeColumn: Boolean get() = entries.any { it.endMs >= 0L }
    val hasSourceFileColumn: Boolean get() = entries.any { it.sourceFile.isNotBlank() }
    val hasIdColumn: Boolean get() = entries.any { it.entryId.isNotBlank() }
    val hasNonDefaultZone: Boolean get() = entries.any { it.zone != ZoneGroup.SUBTITLE }

    fun toSubtitleScriptCues(): List<SubtitleScriptCue> = entries.mapIndexed { idx, entry ->
        val norm = SmartBilingualMatcher.normalizeForMatching(entry.en)
        SubtitleScriptCue(
            index = idx,
            startMs = entry.startMs,
            endMs = entry.endMs,
            sourceText = entry.en.trim(),
            translatedText = entry.fa.trim(),
            groupHint = entry.zone,
            normalizedSource = norm,
            sourceTokens = SmartBilingualMatcher.tokenizeNormalized(norm),
            speaker = entry.speaker.trim(),
            note = entry.note.trim(),
            sourceFile = entry.sourceFile.trim(),
            entryId = entry.entryId.trim()
        )
    }

    fun sectionBreakdownFa(): String {
        val counts = entries.groupingBy { it.zone }.eachCount()
        return ZoneGroup.entries.mapNotNull { g ->
            val c = counts[g] ?: 0
            if (c > 0) "${g.titleFa}: $c" else null
        }.joinToString(" • ").ifBlank { "خالی" }
    }

    fun sourceFileBreakdownFa(maxFiles: Int = 3): String {
        val files = entries.mapNotNull { it.sourceFile.takeIf(String::isNotBlank) }.distinct()
        if (files.isEmpty()) return ""
        return if (files.size <= maxFiles) {
            files.joinToString("، ")
        } else {
            "${files.take(maxFiles).joinToString("، ")} +${files.size - maxFiles}"
        }
    }
}

data class XsubDocumentSummary(
    val gameId: String,
    val gameName: String,
    val fileName: String,
    val version: String,
    val language: String,
    val author: String,
    val updated: String,
    val cueCount: Int,
    val sectionsSummaryFa: String,
    val fileSizeBytes: Long,
    val detectedSchemaSummaryFa: String = ""
)

/**
 * Pure UTF-8 `.xsub` (and smart `.tsv`/text table) codec.
 *
 * Supports:
 * - Canonical `#XSUB v1` files with explicit `#columns:` metadata
 * - Arbitrary real-world game tables in ANY column order, auto-detected by [XsubSmartSchemaDetector]:
 *   - `acultau.gxt2\t036FBC93\tSo you keep saying.\tحالا هی بگو.` (`file`, `id`, `en`, `fa`)
 *   - `00:01:23,450 --> 00:01:26,000\tHello!\tسلام!` (`time`, `en`, `fa`)
 *   - `00:01:23,450\t00:01:26,000\tHello!\tسلام!\tguide` (`time`, `end`, `en`, `fa`, `zone`)
 *   - `fa\ten` (reversed order), `en\tfa\tzone\tspeaker\tnote`, `;` / `|` / `,` delimited dumps
 */
object XsubFormatCodec {

    const val MAGIC_HEADER = "#XSUB v1"
    const val FILE_EXTENSION = "xsub"
    const val TSV_EXTENSION = "tsv"

    private val NON_ID_CHARS = Regex("[^a-z0-9_]+")
    private val MULTI_UNDERSCORE = Regex("_+")
    private val KNOWN_COLUMNS = setOf(
        "en", "fa", "zone", "speaker", "note",
        "time", "start", "end", "file", "id"
    )

    fun todayIsoDate(): String =
        SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())

    fun slugifyGameId(rawName: String): String {
        val cleaned = rawName
            .substringBeforeLast('.')
            .lowercase(Locale.ROOT)
            .replace('-', '_')
            .replace(' ', '_')
            .replace(NON_ID_CHARS, "_")
            .replace(MULTI_UNDERSCORE, "_")
            .trim('_')
        return if (cleaned.length >= 2) {
            cleaned.take(48)
        } else {
            val hash = (rawName.hashCode().toLong() and 0xFFFFFFL).toString(16)
            "game_$hash"
        }
    }

    fun cleanGameDisplayName(rawFileNameOrTitle: String): String {
        val base = rawFileNameOrTitle
            .substringAfterLast('/')
            .substringBeforeLast('.')
            .replace('_', ' ')
            .replace(Regex("\\s{2,}"), " ")
            .trim()
        return base.ifBlank { "بازی بدون نام" }
    }

    fun decodeUtf8Smart(bytes: ByteArray): String {
        val text = if (bytes.size >= 2 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xFE.toByte()) {
            String(bytes, 2, bytes.size - 2, Charsets.UTF_16LE)
        } else if (bytes.size >= 2 && bytes[0] == 0xFE.toByte() && bytes[1] == 0xFF.toByte()) {
            String(bytes, 2, bytes.size - 2, Charsets.UTF_16BE)
        } else {
            String(bytes, Charsets.UTF_8)
        }
        return text.removePrefix("\uFEFF")
    }

    /**
     * Parses either a canonical `#XSUB v1` document or any real-world bilingual TSV/text table.
     * Automatically detects delimiter, header row, column roles (English, Persian, time,
     * source file, hash ID, zone, speaker, note), and display-zone category.
     */
    fun parse(
        rawText: String,
        fallbackGameName: String = "بازی بدون نام",
        preferredGameId: String? = null
    ): Result<XsubDocument> {
        val cleanText = rawText.removePrefix("\uFEFF")
            .replace("\r\n", "\n")
            .replace('\r', '\n')

        val rawLines = cleanText.lines()
        var gameId = ""
        var gameName = ""
        var version = "1.0"
        var language = "en->fa"
        var author = ""
        var updated = todayIsoDate()
        var declaredColumns: List<String>? = null
        val dataLines = ArrayList<String>()

        var headerEnded = false
        for (line in rawLines) {
            val trimmed = line.trim()
            if (trimmed.isEmpty()) continue

            if (!headerEnded && trimmed.startsWith("#")) {
                if (trimmed.startsWith("#XSUB", ignoreCase = true)) {
                    continue
                }
                val colonIdx = trimmed.indexOf(':')
                if (colonIdx > 1) {
                    val key = trimmed.substring(1, colonIdx).trim().lowercase(Locale.ROOT)
                    val value = trimmed.substring(colonIdx + 1).trim()
                    when (key) {
                        "game_id", "id" -> gameId = value
                        "game_name", "game", "title", "name" -> gameName = value
                        "version", "ver" -> if (value.isNotBlank()) version = value
                        "language", "lang" -> if (value.isNotBlank()) language = value
                        "author", "by" -> author = value
                        "updated", "date" -> if (value.isNotBlank()) updated = value
                        "columns", "cols" -> {
                            val cols = value.split('\t', ',', '|', ' ')
                                .map { it.trim().lowercase(Locale.ROOT) }
                                .map { if (it == "start") "time" else it }
                                .filter { it in KNOWN_COLUMNS }
                            if ("en" in cols && "fa" in cols) {
                                declaredColumns = cols
                            }
                        }
                    }
                }
                continue
            }

            if (trimmed.startsWith("#")) continue
            headerEnded = true
            dataLines.add(line)
        }

        if (dataLines.isEmpty()) {
            return Result.failure(
                IllegalArgumentException(
                    "هیچ خط دوزبانه معتبری در فایل پیدا نشد. مطمئن شوید فایل شامل متن انگلیسی و معادل فارسی است."
                )
            )
        }

        val delimiter: Char
        val colRoles: List<XsubColumnRole>
        val startRowIdx: Int
        val schemaSummaryFa: String

        if (declaredColumns != null) {
            delimiter = '\t'
            colRoles = declaredColumns!!.map { idToRole(it) }
            startRowIdx = 0
            schemaSummaryFa = colRoles.mapIndexed { idx, r -> "${r.titleFa} (${idx + 1})" }.joinToString(" • ")
        } else {
            val detected = XsubSmartSchemaDetector.detectSchema(dataLines)
            delimiter = detected.delimiter
            colRoles = detected.columnRoles
            startRowIdx = if (detected.hasHeaderRow) 1 else 0
            schemaSummaryFa = detected.summaryFa()
        }

        val entries = ArrayList<XsubEntry>(dataLines.size)
        for (rowIdx in startRowIdx until dataLines.size) {
            val parts = XsubSmartSchemaDetector.splitLine(dataLines[rowIdx], delimiter)
            if (parts.size < 2) continue

            var en = ""
            var fa = ""
            var zoneRaw = ""
            var speaker = ""
            var note = ""
            var timeRaw = ""
            var endRaw = ""
            var sourceFile = ""
            var entryId = ""

            colRoles.forEachIndexed { idx, role ->
                val cell = parts.getOrNull(idx) ?: return@forEachIndexed
                when (role) {
                    XsubColumnRole.EN -> en = unescapeCell(cell).trim()
                    XsubColumnRole.FA -> fa = unescapeCell(cell).trim()
                    XsubColumnRole.ZONE -> zoneRaw = cell.trim()
                    XsubColumnRole.SPEAKER -> speaker = unescapeCell(cell).trim()
                    XsubColumnRole.NOTE -> {
                        val cleaned = unescapeCell(cell).trim()
                        if (cleaned.isNotEmpty()) {
                            note = if (note.isEmpty()) cleaned else "$note | $cleaned"
                        }
                    }
                    XsubColumnRole.TIME -> timeRaw = cell.trim()
                    XsubColumnRole.END_TIME -> endRaw = cell.trim()
                    XsubColumnRole.SOURCE_FILE -> sourceFile = cell.trim()
                    XsubColumnRole.HASH_ID -> entryId = cell.trim()
                }
            }

            if (en.isBlank() || fa.isBlank()) continue
            val (startMs, endMs) = XsubSmartSchemaDetector.parseTimeRangeMs(timeRaw, endRaw)
            val resolvedZone = XsubSmartSchemaDetector.inferZoneGroup(zoneRaw, sourceFile, en)

            entries.add(
                XsubEntry(
                    en = en,
                    fa = fa,
                    zone = resolvedZone,
                    speaker = speaker,
                    note = note,
                    startMs = startMs,
                    endMs = endMs,
                    sourceFile = sourceFile,
                    entryId = entryId
                )
            )
        }

        if (entries.isEmpty()) {
            return Result.failure(
                IllegalArgumentException(
                    "هیچ خط دوزبانه معتبری (انگلیسی و فارسی) در فایل پیدا نشد. ساختار ستون‌ها را بررسی کنید."
                )
            )
        }

        val resolvedName = gameName.ifBlank { cleanGameDisplayName(fallbackGameName) }
        val resolvedId = (preferredGameId?.takeIf { it.isNotBlank() } ?: gameId)
            .let { if (it.isBlank()) slugifyGameId(resolvedName) else slugifyGameId(it) }

        val activeCols = buildList {
            add("en")
            add("fa")
            if (entries.any { it.zone != ZoneGroup.SUBTITLE }) add("zone")
            if (entries.any { it.speaker.isNotBlank() }) add("speaker")
            if (entries.any { it.note.isNotBlank() }) add("note")
            if (entries.any { it.startMs >= 0L }) add("time")
            if (entries.any { it.endMs >= 0L }) add("end")
            if (entries.any { it.sourceFile.isNotBlank() }) add("file")
            if (entries.any { it.entryId.isNotBlank() }) add("id")
        }

        return Result.success(
            XsubDocument(
                header = XsubHeader(
                    gameId = resolvedId,
                    gameName = resolvedName,
                    version = version.ifBlank { "1.0" },
                    language = language.ifBlank { "en->fa" },
                    author = author,
                    updated = updated.ifBlank { todayIsoDate() },
                    columns = declaredColumns ?: activeCols,
                    detectedSchemaSummaryFa = schemaSummaryFa
                ),
                entries = entries
            )
        )
    }

    /**
     * Parses header metadata and cue/zone breakdown for fast library listing.
     */
    fun parseSummary(fileName: String, fileSizeBytes: Long, rawText: String): XsubDocumentSummary {
        val cleanText = rawText.removePrefix("\uFEFF")
            .replace("\r\n", "\n")
            .replace('\r', '\n')
        var gameId = ""
        var gameName = ""
        var version = "1.0"
        var language = "en->fa"
        var author = ""
        var updated = todayIsoDate()
        var declaredColumns: List<String>? = null
        val zoneCounts = mutableMapOf<ZoneGroup, Int>()
        var cueCount = 0
        val sampleLines = ArrayList<String>(40)

        var headerEnded = false
        for (line in cleanText.lineSequence()) {
            val trimmed = line.trim()
            if (trimmed.isEmpty()) continue
            if (!headerEnded && trimmed.startsWith("#")) {
                if (trimmed.startsWith("#XSUB", ignoreCase = true)) continue
                val colonIdx = trimmed.indexOf(':')
                if (colonIdx > 1) {
                    val key = trimmed.substring(1, colonIdx).trim().lowercase(Locale.ROOT)
                    val value = trimmed.substring(colonIdx + 1).trim()
                    when (key) {
                        "game_id", "id" -> gameId = value
                        "game_name", "game", "title", "name" -> gameName = value
                        "version", "ver" -> if (value.isNotBlank()) version = value
                        "language", "lang" -> if (value.isNotBlank()) language = value
                        "author", "by" -> author = value
                        "updated", "date" -> if (value.isNotBlank()) updated = value
                        "columns", "cols" -> {
                            val cols = value.split('\t', ',', '|', ' ')
                                .map { it.trim().lowercase(Locale.ROOT) }
                                .map { if (it == "start") "time" else it }
                                .filter { it in KNOWN_COLUMNS }
                            if ("en" in cols && "fa" in cols) declaredColumns = cols
                        }
                    }
                }
                continue
            }
            if (trimmed.startsWith("#")) continue
            headerEnded = true
            if (sampleLines.size < 40) sampleLines.add(line)
        }

        val detected = if (declaredColumns == null && sampleLines.isNotEmpty()) {
            XsubSmartSchemaDetector.detectSchema(sampleLines)
        } else {
            null
        }
        val delim = detected?.delimiter ?: '\t'
        val roles = declaredColumns?.map { idToRole(it) } ?: detected?.columnRoles ?: listOf(XsubColumnRole.EN, XsubColumnRole.FA)
        val zoneIdx = roles.indexOf(XsubColumnRole.ZONE)
        val fileIdx = roles.indexOf(XsubColumnRole.SOURCE_FILE)
        val enIdx = roles.indexOf(XsubColumnRole.EN)
        val faIdx = roles.indexOf(XsubColumnRole.FA)
        val skipHeaderRow = detected?.hasHeaderRow == true

        var seenFirstData = false
        for (line in cleanText.lineSequence()) {
            val trimmed = line.trim()
            if (trimmed.isEmpty() || trimmed.startsWith("#")) continue
            if (skipHeaderRow && !seenFirstData) {
                seenFirstData = true
                continue
            }
            seenFirstData = true
            val parts = XsubSmartSchemaDetector.splitLine(line, delim)
            if (parts.size < 2) continue
            val enVal = parts.getOrNull(enIdx)?.trim().orEmpty()
            val faVal = parts.getOrNull(faIdx)?.trim().orEmpty()
            if (enVal.isBlank() || faVal.isBlank()) continue
            val zoneRaw = if (zoneIdx >= 0) parts.getOrNull(zoneIdx).orEmpty() else ""
            val fileRaw = if (fileIdx >= 0) parts.getOrNull(fileIdx).orEmpty() else ""
            val zone = XsubSmartSchemaDetector.inferZoneGroup(zoneRaw, fileRaw, enVal)
            zoneCounts[zone] = (zoneCounts[zone] ?: 0) + 1
            cueCount++
        }

        val resolvedName = gameName.ifBlank { cleanGameDisplayName(fileName) }
        val resolvedId = if (gameId.isBlank()) slugifyGameId(fileName) else slugifyGameId(gameId)
        val sections = ZoneGroup.entries.mapNotNull { g ->
            val c = zoneCounts[g] ?: 0
            if (c > 0) "${g.titleFa}: $c" else null
        }.joinToString(" • ").ifBlank { "خالی" }
        val schemaSummary = detected?.summaryFa()
            ?: roles.mapIndexed { idx, r -> "${r.titleFa} (${idx + 1})" }.joinToString(" • ")

        return XsubDocumentSummary(
            gameId = resolvedId,
            gameName = resolvedName,
            fileName = fileName,
            version = version,
            language = language,
            author = author,
            updated = updated,
            cueCount = cueCount,
            sectionsSummaryFa = sections,
            fileSizeBytes = fileSizeBytes,
            detectedSchemaSummaryFa = schemaSummary
        )
    }

    /**
     * Serializes a document into canonical `#XSUB v1` UTF-8 text format, preserving optional
     * metadata columns (`zone`, `speaker`, `note`, `time`, `end`, `file`, `id`).
     */
    fun serialize(doc: XsubDocument): String {
        val includeZone = doc.hasNonDefaultZone || "zone" in doc.header.columns
        val includeSpeaker = doc.hasSpeakerColumn || "speaker" in doc.header.columns
        val includeNote = doc.hasNoteColumn || "note" in doc.header.columns
        val includeTime = doc.hasTimeColumn || "time" in doc.header.columns
        val includeEnd = doc.hasEndTimeColumn || "end" in doc.header.columns
        val includeFile = doc.hasSourceFileColumn || "file" in doc.header.columns
        val includeId = doc.hasIdColumn || "id" in doc.header.columns

        val cols = buildList {
            add("en")
            add("fa")
            if (includeZone) add("zone")
            if (includeSpeaker) add("speaker")
            if (includeNote) add("note")
            if (includeTime) add("time")
            if (includeEnd) add("end")
            if (includeFile) add("file")
            if (includeId) add("id")
        }

        return buildString {
            append(MAGIC_HEADER).append('\n')
            append("#game_id: ").append(slugifyGameId(doc.header.gameId)).append('\n')
            append("#game_name: ").append(doc.header.gameName.trim().replace('\n', ' ')).append('\n')
            append("#version: ").append(doc.header.version.trim().ifBlank { "1.0" }).append('\n')
            append("#language: ").append(doc.header.language.trim().ifBlank { "en->fa" }).append('\n')
            if (doc.header.author.isNotBlank()) {
                append("#author: ").append(doc.header.author.trim().replace('\n', ' ')).append('\n')
            }
            append("#updated: ").append(doc.header.updated.trim().ifBlank { todayIsoDate() }).append('\n')
            append("#columns: ").append(cols.joinToString("\t")).append('\n')
            for (entry in doc.entries) {
                if (entry.en.isBlank() || entry.fa.isBlank()) continue
                append(escapeCell(entry.en.trim()))
                append('\t')
                append(escapeCell(entry.fa.trim()))
                if (includeZone) append('\t').append(entry.zone.id)
                if (includeSpeaker) append('\t').append(escapeCell(entry.speaker.trim()))
                if (includeNote) append('\t').append(escapeCell(entry.note.trim()))
                if (includeTime) append('\t').append(XsubSmartSchemaDetector.formatTimeMs(entry.startMs))
                if (includeEnd) append('\t').append(XsubSmartSchemaDetector.formatTimeMs(entry.endMs))
                if (includeFile) append('\t').append(escapeCell(entry.sourceFile.trim()))
                if (includeId) append('\t').append(escapeCell(entry.entryId.trim()))
                append('\n')
            }
        }
    }

    /**
     * Serializes entries into a clean plain `.tsv` file (for spreadsheet / external editor exchange).
     */
    fun serializeToTsv(doc: XsubDocument): String {
        val includeZone = doc.hasNonDefaultZone
        val includeSpeaker = doc.hasSpeakerColumn
        val includeNote = doc.hasNoteColumn
        val includeTime = doc.hasTimeColumn
        val includeEnd = doc.hasEndTimeColumn
        val includeFile = doc.hasSourceFileColumn
        val includeId = doc.hasIdColumn

        val cols = buildList {
            add("en")
            add("fa")
            if (includeZone) add("zone")
            if (includeSpeaker) add("speaker")
            if (includeNote) add("note")
            if (includeTime) add("time")
            if (includeEnd) add("end")
            if (includeFile) add("file")
            if (includeId) add("id")
        }

        return buildString {
            append(cols.joinToString("\t")).append('\n')
            for (entry in doc.entries) {
                if (entry.en.isBlank() || entry.fa.isBlank()) continue
                append(escapeCell(entry.en.trim()))
                append('\t')
                append(escapeCell(entry.fa.trim()))
                if (includeZone) append('\t').append(entry.zone.id)
                if (includeSpeaker) append('\t').append(escapeCell(entry.speaker.trim()))
                if (includeNote) append('\t').append(escapeCell(entry.note.trim()))
                if (includeTime) append('\t').append(XsubSmartSchemaDetector.formatTimeMs(entry.startMs))
                if (includeEnd) append('\t').append(XsubSmartSchemaDetector.formatTimeMs(entry.endMs))
                if (includeFile) append('\t').append(escapeCell(entry.sourceFile.trim()))
                if (includeId) append('\t').append(escapeCell(entry.entryId.trim()))
                append('\n')
            }
        }
    }

    private fun idToRole(id: String): XsubColumnRole = when (id.lowercase(Locale.ROOT)) {
        "en" -> XsubColumnRole.EN
        "fa" -> XsubColumnRole.FA
        "zone" -> XsubColumnRole.ZONE
        "speaker" -> XsubColumnRole.SPEAKER
        "time", "start" -> XsubColumnRole.TIME
        "end" -> XsubColumnRole.END_TIME
        "file" -> XsubColumnRole.SOURCE_FILE
        "id" -> XsubColumnRole.HASH_ID
        else -> XsubColumnRole.NOTE
    }

    fun parseZoneGroup(raw: String): ZoneGroup =
        XsubSmartSchemaDetector.inferZoneGroup(zoneRaw = raw, sourceFile = "", enText = "")

    fun escapeCell(value: String): String = value
        .replace("\\", "\\\\")
        .replace("\r\n", "\n")
        .replace('\r', '\n')
        .replace("\n", "\\n")
        .replace("\t", "\\t")

    fun unescapeCell(value: String): String {
        if (!value.contains('\\')) return value
        val sb = StringBuilder(value.length)
        var i = 0
        while (i < value.length) {
            val ch = value[i]
            if (ch == '\\' && i + 1 < value.length) {
                when (val next = value[i + 1]) {
                    'n' -> {
                        sb.append('\n')
                        i += 2
                    }
                    't' -> {
                        sb.append('\t')
                        i += 2
                    }
                    '\\' -> {
                        sb.append('\\')
                        i += 2
                    }
                    else -> {
                        sb.append(ch)
                        i += 1
                    }
                }
            } else {
                sb.append(ch)
                i += 1
            }
        }
        return sb.toString()
    }
}
