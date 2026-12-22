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
    val columns: List<String> = listOf("en", "fa")
)

data class XsubEntry(
    val en: String,
    val fa: String,
    val zone: ZoneGroup = ZoneGroup.SUBTITLE,
    val speaker: String = "",
    val note: String = ""
)

data class XsubDocument(
    val header: XsubHeader,
    val entries: List<XsubEntry>
) {
    val cueCount: Int get() = entries.size
    val hasSpeakerColumn: Boolean get() = entries.any { it.speaker.isNotBlank() }
    val hasNoteColumn: Boolean get() = entries.any { it.note.isNotBlank() }
    val hasNonDefaultZone: Boolean get() = entries.any { it.zone != ZoneGroup.SUBTITLE }

    fun toSubtitleScriptCues(): List<SubtitleScriptCue> = entries.mapIndexed { idx, entry ->
        val norm = SmartBilingualMatcher.normalizeForMatching(entry.en)
        SubtitleScriptCue(
            index = idx,
            startMs = -1L,
            endMs = -1L,
            sourceText = entry.en.trim(),
            translatedText = entry.fa.trim(),
            groupHint = entry.zone,
            normalizedSource = norm,
            sourceTokens = SmartBilingualMatcher.tokenizeNormalized(norm),
            speaker = entry.speaker.trim(),
            note = entry.note.trim()
        )
    }

    fun sectionBreakdownFa(): String {
        val counts = entries.groupingBy { it.zone }.eachCount()
        return ZoneGroup.entries.mapNotNull { g ->
            val c = counts[g] ?: 0
            if (c > 0) "${g.titleFa}: $c" else null
        }.joinToString(" • ").ifBlank { "خالی" }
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
    val fileSizeBytes: Long
)

/**
 * Pure UTF-8 `.xsub` (and plain `.tsv`) text codec.
 *
 * Format specification (`#XSUB v1`):
 * ```
 * #XSUB v1
 * #game_id: gta_v
 * #game_name: Grand Theft Auto V
 * #version: 1.0
 * #language: en->fa
 * #author: XboxSub
 * #updated: 2026-12-20
 * #columns: en	fa	zone	speaker	note
 * Watch your back!	حواست به پشت سرت باشه!	subtitle	Franklin	prologue
 * ```
 * - Required columns: `en` and `fa` separated by TAB (`\t`).
 * - Optional columns: `zone` (`subtitle`, `guide`, `objective`, `free`), `speaker`, `note`.
 * - Multiline subtitles use `\n` escaping inside the TSV cell.
 * - Plain headerless `.tsv` files are automatically upgraded with a generated `#XSUB v1` header.
 */
object XsubFormatCodec {

    const val MAGIC_HEADER = "#XSUB v1"
    const val FILE_EXTENSION = "xsub"
    const val TSV_EXTENSION = "tsv"

    private val NON_ID_CHARS = Regex("[^a-z0-9_]+")
    private val MULTI_UNDERSCORE = Regex("_+")
    private val KNOWN_COLUMNS = setOf("en", "fa", "zone", "speaker", "note")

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
     * Parses either a full `#XSUB v1` document or a plain headerless `.tsv` file.
     * Automatically upgrades plain `.tsv` input with generated metadata headers.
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
        val entries = mutableListOf<XsubEntry>()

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

            val parts = line.split('\t')
            if (parts.size < 2) continue

            // Skip optional plain TSV column header row (e.g. "en\tfa\tzone\tspeaker\tnote")
            val firstLower = parts[0].trim().lowercase(Locale.ROOT)
            val secondLower = parts[1].trim().lowercase(Locale.ROOT)
            if (entries.isEmpty() && firstLower in setOf("en", "english", "source") &&
                secondLower in setOf("fa", "persian", "farsi", "target", "translation")
            ) {
                if (declaredColumns == null) {
                    val inferred = parts.map { it.trim().lowercase(Locale.ROOT) }
                        .filter { it in KNOWN_COLUMNS }
                    if ("en" in inferred && "fa" in inferred) {
                        declaredColumns = inferred
                    }
                }
                continue
            }

            val cols = declaredColumns ?: listOf("en", "fa", "zone", "speaker", "note")
            var en = ""
            var fa = ""
            var zoneRaw = ""
            var speaker = ""
            var note = ""

            cols.forEachIndexed { idx, colName ->
                val cell = parts.getOrNull(idx) ?: return@forEachIndexed
                when (colName) {
                    "en" -> en = unescapeCell(cell).trim()
                    "fa" -> fa = unescapeCell(cell).trim()
                    "zone" -> zoneRaw = cell.trim()
                    "speaker" -> speaker = unescapeCell(cell).trim()
                    "note" -> note = unescapeCell(cell).trim()
                }
            }

            if (en.isBlank() || fa.isBlank()) continue
            entries.add(
                XsubEntry(
                    en = en,
                    fa = fa,
                    zone = parseZoneGroup(zoneRaw),
                    speaker = speaker,
                    note = note
                )
            )
        }

        if (entries.isEmpty()) {
            return Result.failure(
                IllegalArgumentException(
                    "هیچ خط دوزبانه معتبری (انگلیسی<TAB>فارسی) در فایل پیدا نشد. مطمئن شوید ستون‌ها با Tab از هم جدا شده‌اند."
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
                    columns = declaredColumns ?: activeCols
                ),
                entries = entries
            )
        )
    }

    /**
     * Parses only header metadata from the top of a `.xsub` file for fast library listing.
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

        for (line in cleanText.lineSequence()) {
            val trimmed = line.trim()
            if (trimmed.isEmpty()) continue
            if (trimmed.startsWith("#")) {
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
                                .filter { it in KNOWN_COLUMNS }
                            if ("en" in cols && "fa" in cols) declaredColumns = cols
                        }
                    }
                }
                continue
            }
            val tabIdx = line.indexOf('\t')
            if (tabIdx <= 0) continue
            val parts = line.split('\t')
            if (parts.size < 2 || parts[0].isBlank() || parts[1].isBlank()) continue
            val zoneColIdx = (declaredColumns ?: listOf("en", "fa", "zone", "speaker", "note")).indexOf("zone")
            val zone = if (zoneColIdx >= 0 && zoneColIdx < parts.size) {
                parseZoneGroup(parts[zoneColIdx])
            } else ZoneGroup.SUBTITLE
            zoneCounts[zone] = (zoneCounts[zone] ?: 0) + 1
            cueCount++
        }

        val resolvedName = gameName.ifBlank { cleanGameDisplayName(fileName) }
        val resolvedId = if (gameId.isBlank()) slugifyGameId(fileName) else slugifyGameId(gameId)
        val sections = ZoneGroup.entries.mapNotNull { g ->
            val c = zoneCounts[g] ?: 0
            if (c > 0) "${g.titleFa}: $c" else null
        }.joinToString(" • ").ifBlank { "خالی" }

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
            fileSizeBytes = fileSizeBytes
        )
    }

    /**
     * Serializes a document into canonical `#XSUB v1` UTF-8 text format.
     */
    fun serialize(doc: XsubDocument): String {
        val includeZone = doc.hasNonDefaultZone || "zone" in doc.header.columns
        val includeSpeaker = doc.hasSpeakerColumn || "speaker" in doc.header.columns
        val includeNote = doc.hasNoteColumn || "note" in doc.header.columns

        val cols = buildList {
            add("en")
            add("fa")
            if (includeZone) add("zone")
            if (includeSpeaker) add("speaker")
            if (includeNote) add("note")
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
                if (includeZone) {
                    append('\t').append(entry.zone.id)
                }
                if (includeSpeaker) {
                    append('\t').append(escapeCell(entry.speaker.trim()))
                }
                if (includeNote) {
                    append('\t').append(escapeCell(entry.note.trim()))
                }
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

        val cols = buildList {
            add("en")
            add("fa")
            if (includeZone) add("zone")
            if (includeSpeaker) add("speaker")
            if (includeNote) add("note")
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
                append('\n')
            }
        }
    }

    fun parseZoneGroup(raw: String): ZoneGroup = when (raw.trim().lowercase(Locale.ROOT)) {
        "guide", "tutorial", "tut", "hint", "راهنما" -> ZoneGroup.GUIDE
        "objective", "obj", "mission", "phone", "sms", "email", "note_box", "هدف" -> ZoneGroup.OBJECTIVE
        "free", "menu", "ui", "choice", "sign", "آزاد" -> ZoneGroup.FREE
        else -> ZoneGroup.SUBTITLE
    }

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
