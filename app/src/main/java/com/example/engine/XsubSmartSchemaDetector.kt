package com.example.engine

import com.example.model.ZoneGroup
import java.util.Locale

enum class XsubColumnRole(val id: String, val titleFa: String) {
    EN("en", "انگلیسی"),
    FA("fa", "فارسی"),
    TIME("time", "زمان"),
    END_TIME("end", "زمان پایان"),
    ZONE("zone", "محل نمایش"),
    SPEAKER("speaker", "گوینده"),
    SOURCE_FILE("file", "فایل منبع"),
    HASH_ID("id", "کد/هش"),
    NOTE("note", "یادداشت")
}

data class XsubDetectedSchema(
    val delimiter: Char,
    val hasHeaderRow: Boolean,
    val columnRoles: List<XsubColumnRole>,
    val sampleRowCount: Int,
    val confidencePercent: Int
) {
    fun roleIndex(role: XsubColumnRole): Int = columnRoles.indexOf(role)

    fun canonicalColumnIds(): List<String> = columnRoles.map { it.id }

    fun summaryFa(): String {
        if (columnRoles.isEmpty()) return ""
        return columnRoles.mapIndexedNotNull { idx, role ->
            if (role == XsubColumnRole.NOTE && idx >= 4) null
            else "${role.titleFa} (${idx + 1})"
        }.joinToString(" • ")
    }
}

/**
 * Intelligent delimiter, header, column-role, timestamp, and display-zone detector
 * for real-world game subtitle tables (e.g. `acultau.gxt2\t036FBC93\tEnglish\tفارسی`,
 * timed TSV/CSV exports, reversed `fa\ten` tables, and `#XSUB v1` files).
 */
object XsubSmartSchemaDetector {

    private val PERSIAN_CHAR_REGEX = Regex("[\\u0600-\\u06FF\\uFB50-\\uFDFF\\uFE70-\\uFEFF]")
    private val LATIN_WORD_REGEX = Regex("[A-Za-z]{2,}")
    private val HEX_HASH_REGEX = Regex("^(?:0x)?[0-9A-Fa-f]{6,16}$")
    private val GAME_KEY_REGEX = Regex("^[A-Z0-9][A-Z0-9_\\-]{2,40}$")
    private val PURE_INT_REGEX = Regex("^\\d{1,12}$")
    private val FILE_NAME_REGEX = Regex(
        "^[\\w\\-./\\\\]+\\.(?:gxt2|gxt|oxt|txt|csv|tsv|xml|json|srt|vtt|ass|ssa|str|loc|bin|dat|ysc|cfg|ini|po)$",
        RegexOption.IGNORE_CASE
    )
    private val TIME_RANGE_REGEX = Regex(
        "^\\s*(\\d{1,2}:\\d{2}(?::\\d{2})?(?:[.,]\\d{1,3})?)\\s*(?:-->|->|–|—|-|~)\\s*(\\d{1,2}:\\d{2}(?::\\d{2})?(?:[.,]\\d{1,3})?)\\s*$"
    )
    private val SINGLE_TIME_REGEX = Regex(
        "^\\s*(?:\\d{1,2}:\\d{2}(?::\\d{2})?(?:[.,]\\d{1,3})?|\\d+(?:\\.\\d+)?\\s*(?:ms|s|sec))\\s*$",
        RegexOption.IGNORE_CASE
    )
    private val INPUT_PROMPT_REGEX = Regex(
        "~INPUT_[A-Z0-9_]+~|~BLIP_[A-Z0-9_]+~|\\b(?:press|hold|tap)\\s+(?:\\[[A-Z0-9]+\\]|~|[A-Z]{1,2}|L[123]|R[123]|RT|LT|RB|LB|X|Y|A|B)\\b",
        RegexOption.IGNORE_CASE
    )
    private val OBJECTIVE_HINT_REGEX = Regex(
        "^(?:objective|mission|task|goal|from|to|subject):|\\b(?:go to the|return to the|eliminate the|destroy the|meet .+ at|reach the|escape the)\\b",
        RegexOption.IGNORE_CASE
    )

    private val EXACT_ZONE_KEYWORDS = setOf(
        "subtitle", "subtitles", "sub", "dialog", "dialogue", "cutscene", "speech", "زیرنویس",
        "guide", "tutorial", "tut", "hint", "help", "tip", "prompt", "hud_help", "راهنما",
        "objective", "obj", "mission", "task", "quest", "phone", "sms", "email", "mail", "note_box", "هدف",
        "free", "menu", "pause", "ui", "choice", "sign", "hud", "map", "shop", "store", "آزاد", "منو"
    )

    private val HEADER_ALIASES: Map<String, XsubColumnRole> = buildMap {
        listOf("en", "eng", "english", "source", "src", "orig", "original", "text", "text_en", "en_text", "dialogue", "dialog", "line_en", "انگلیسی", "متن اصلی")
            .forEach { put(it, XsubColumnRole.EN) }
        listOf("fa", "fas", "farsi", "persian", "target", "tgt", "trans", "translation", "tr", "text_fa", "fa_text", "line_fa", "فارسی", "ترجمه")
            .forEach { put(it, XsubColumnRole.FA) }
        listOf("time", "timestamp", "timecode", "tc", "start", "start_ms", "start_time", "in", "زمان", "تایم", "شروع", "زمان اجرا")
            .forEach { put(it, XsubColumnRole.TIME) }
        listOf("end", "end_ms", "end_time", "out", "stop", "پایان", "زمان پایان")
            .forEach { put(it, XsubColumnRole.END_TIME) }
        listOf("zone", "group", "place", "location", "display", "slot", "box", "category", "cat", "type", "section", "area", "محل", "محل نمایش", "کادر", "بخش", "دسته")
            .forEach { put(it, XsubColumnRole.ZONE) }
        listOf("speaker", "char", "character", "name", "actor", "voice", "گوینده", "شخصیت")
            .forEach { put(it, XsubColumnRole.SPEAKER) }
        listOf("file", "source_file", "filename", "table", "gxt", "gxt2", "oxt", "archive", "pack", "sheet", "فایل", "فایل منبع", "جدول")
            .forEach { put(it, XsubColumnRole.SOURCE_FILE) }
        listOf("id", "key", "hash", "crc", "label", "index", "idx", "code", "hex", "شناسه", "هش", "کد")
            .forEach { put(it, XsubColumnRole.HASH_ID) }
        listOf("note", "notes", "comment", "context", "desc", "description", "یادداشت", "توضیح")
            .forEach { put(it, XsubColumnRole.NOTE) }
    }

    fun matchHeaderRole(rawHeaderCell: String): XsubColumnRole? {
        val cleaned = rawHeaderCell.trim()
            .trim('"', '\'', '[', ']')
            .lowercase(Locale.ROOT)
            .replace(Regex("[\\s\\-]+"), "_")
        return HEADER_ALIASES[cleaned]
    }

    fun detectDelimiter(dataLines: List<String>): Char {
        val sample = dataLines.take(25)
        if (sample.isEmpty()) return '\t'
        val candidates = charArrayOf('\t', ';', '|', ',')
        var bestChar = '\t'
        var bestScore = -1.0
        for (delim in candidates) {
            val counts = sample.map { splitLine(it, delim).size }
            val multiColLines = counts.count { it >= 2 }
            if (multiColLines == 0) continue
            val avgCols = counts.average()
            val modeCount = counts.groupingBy { it }.eachCount().maxOf { it.value }
            val consistency = modeCount.toDouble() / sample.size
            // Prefer TAB strongly when present consistently (canonical format for TSV/GXT2 dumps)
            val tabBonus = if (delim == '\t') 1.6 else if (delim == '|') 0.25 else 0.0
            val commaPenalty = if (delim == ',' && avgCols > 6.5 && consistency < 0.7) -1.5 else 0.0
            val score = (multiColLines.toDouble() / sample.size) * 2.0 + consistency * 1.5 + tabBonus + commaPenalty
            if (score > bestScore) {
                bestScore = score
                bestChar = delim
            }
        }
        return bestChar
    }

    /**
     * Splits a line by [delimiter], supporting quoted CSV/TSV cells cleanly without external deps.
     */
    fun splitLine(line: String, delimiter: Char): List<String> {
        if (delimiter == '\t' && !line.contains('"')) {
            return line.split('\t')
        }
        val out = ArrayList<String>(6)
        val sb = StringBuilder(line.length)
        var inQuotes = false
        var i = 0
        while (i < line.length) {
            val ch = line[i]
            when {
                ch == '"' -> {
                    if (inQuotes && i + 1 < line.length && line[i + 1] == '"') {
                        sb.append('"')
                        i++
                    } else if (delimiter != '\t' || sb.isEmpty() || inQuotes) {
                        inQuotes = !inQuotes
                    } else {
                        sb.append(ch)
                    }
                }
                ch == delimiter && !inQuotes -> {
                    out.add(sb.toString())
                    sb.setLength(0)
                }
                else -> sb.append(ch)
            }
            i++
        }
        out.add(sb.toString())
        return out
    }

    fun detectSchema(rawDataLines: List<String>): XsubDetectedSchema {
        val sampleLines = rawDataLines.asSequence()
            .map { it.trimEnd('\r', '\n') }
            .filter { it.isNotBlank() && !it.trimStart().startsWith("#") }
            .take(80)
            .toList()

        if (sampleLines.isEmpty()) {
            return XsubDetectedSchema(
                delimiter = '\t',
                hasHeaderRow = false,
                columnRoles = listOf(XsubColumnRole.EN, XsubColumnRole.FA),
                sampleRowCount = 0,
                confidencePercent = 0
            )
        }

        val delimiter = detectDelimiter(sampleLines)
        val firstParts = splitLine(sampleLines.first(), delimiter)
        val firstRoles = firstParts.map { matchHeaderRole(it) }
        val knownHeaderHits = firstRoles.count { it != null }
        val hasHeaderRow = firstParts.size >= 2 &&
            knownHeaderHits >= 2 &&
            firstRoles.contains(XsubColumnRole.EN) &&
            firstRoles.contains(XsubColumnRole.FA)

        val rows = (if (hasHeaderRow) sampleLines.drop(1) else sampleLines)
            .map { splitLine(it, delimiter) }
            .filter { it.size >= 2 }

        val colCount = maxOf(
            if (hasHeaderRow) firstParts.size else 0,
            rows.maxOfOrNull { it.size } ?: 2
        )

        if (hasHeaderRow) {
            val resolved = MutableList(colCount) { idx ->
                firstRoles.getOrNull(idx) ?: XsubColumnRole.NOTE
            }
            return XsubDetectedSchema(
                delimiter = delimiter,
                hasHeaderRow = true,
                columnRoles = resolved,
                sampleRowCount = rows.size,
                confidencePercent = 98
            )
        }

        val stats = (0 until colCount).map { colIdx ->
            computeColumnStats(rows.mapNotNull { it.getOrNull(colIdx)?.trim()?.takeIf(String::isNotEmpty) })
        }

        val assigned = arrayOfNulls<XsubColumnRole>(colCount)
        val usedCols = mutableSetOf<Int>()

        fun pickBest(
            role: XsubColumnRole,
            minScore: Double,
            scorer: (ColumnStats) -> Double
        ): Int {
            var bestIdx = -1
            var bestVal = minScore
            for (idx in 0 until colCount) {
                if (idx in usedCols) continue
                val s = scorer(stats[idx])
                if (s > bestVal) {
                    bestVal = s
                    bestIdx = idx
                }
            }
            if (bestIdx >= 0) {
                assigned[bestIdx] = role
                usedCols.add(bestIdx)
            }
            return bestIdx
        }

        // 1. Identify unmistakable metadata columns first (source files, timestamps, hex/hash keys, explicit zones)
        pickBest(XsubColumnRole.SOURCE_FILE, 0.55) { it.fileNameRatio }

        val timeCols = mutableListOf<Int>()
        for (idx in 0 until colCount) {
            if (idx !in usedCols && stats[idx].timeRatio >= 0.55) {
                timeCols.add(idx)
            }
        }
        if (timeCols.isNotEmpty()) {
            assigned[timeCols[0]] = XsubColumnRole.TIME
            usedCols.add(timeCols[0])
            if (timeCols.size >= 2 && stats[timeCols[0]].timeRangeRatio < 0.35) {
                assigned[timeCols[1]] = XsubColumnRole.END_TIME
                usedCols.add(timeCols[1])
            }
        }

        pickBest(XsubColumnRole.ZONE, 0.55) { it.zoneKeywordRatio }
        pickBest(XsubColumnRole.HASH_ID, 0.55) { s ->
            val pureIdScore = s.hexHashRatio * 1.15 + s.gameKeyRatio * 0.85 + s.pureIntRatio * 0.8
            if (s.persianRatio > 0.25 || s.proseSentenceRatio > 0.45) 0.0 else pureIdScore
        }

        // 2. Identify Persian translation column (FA)
        val faIdx = pickBest(XsubColumnRole.FA, 0.15) { s ->
            s.persianRatio * 2.0 + s.avgWordCount * 0.05
        }

        // 3. Identify English dialogue/source column (EN) — strongly prefers natural multi-word prose over codes/names
        val enIdx = pickBest(XsubColumnRole.EN, 0.05) { s ->
            if (s.persianRatio > 0.65) return@pickBest -1.0
            val proseBonus = s.englishProseScore
            val penalty = s.fileNameRatio * 2.5 + s.hexHashRatio * 2.5 + s.timeRatio * 2.5 + s.pureIntRatio * 1.8
            proseBonus - penalty
        }

        // Fallbacks for ambiguous 2-column files
        if (enIdx < 0) {
            val fallbackEn = (0 until colCount).firstOrNull { it !in usedCols }
            if (fallbackEn != null) {
                assigned[fallbackEn] = XsubColumnRole.EN
                usedCols.add(fallbackEn)
            }
        }
        if (faIdx < 0) {
            val fallbackFa = (0 until colCount).firstOrNull { it !in usedCols }
            if (fallbackFa != null) {
                assigned[fallbackFa] = XsubColumnRole.FA
                usedCols.add(fallbackFa)
            }
        }

        // 4. Identify remaining optional columns (speaker, extra hash/id, extra zone, note)
        for (idx in 0 until colCount) {
            if (idx in usedCols) continue
            val s = stats[idx]
            assigned[idx] = when {
                s.count == 0 -> XsubColumnRole.NOTE
                s.fileNameRatio >= 0.4 -> XsubColumnRole.SOURCE_FILE
                s.timeRatio >= 0.4 -> if (XsubColumnRole.TIME in assigned) XsubColumnRole.END_TIME else XsubColumnRole.TIME
                s.zoneKeywordRatio >= 0.35 -> XsubColumnRole.ZONE
                s.hexHashRatio >= 0.4 || s.pureIntRatio >= 0.6 || s.gameKeyRatio >= 0.6 -> XsubColumnRole.HASH_ID
                s.looksLikeSpeaker && XsubColumnRole.SPEAKER !in assigned -> XsubColumnRole.SPEAKER
                else -> XsubColumnRole.NOTE
            }
            usedCols.add(idx)
        }

        val finalRoles = assigned.map { it ?: XsubColumnRole.NOTE }
        val confidence = buildConfidence(finalRoles, stats)

        return XsubDetectedSchema(
            delimiter = delimiter,
            hasHeaderRow = false,
            columnRoles = finalRoles,
            sampleRowCount = rows.size,
            confidencePercent = confidence
        )
    }

    private fun buildConfidence(roles: List<XsubColumnRole>, stats: List<ColumnStats>): Int {
        val enIdx = roles.indexOf(XsubColumnRole.EN)
        val faIdx = roles.indexOf(XsubColumnRole.FA)
        if (enIdx < 0 || faIdx < 0) return 20
        var score = 50
        if (stats[faIdx].persianRatio >= 0.5) score += 25
        if (stats[enIdx].englishProseScore >= 1.2) score += 15
        if (roles.any { it == XsubColumnRole.SOURCE_FILE || it == XsubColumnRole.HASH_ID || it == XsubColumnRole.TIME }) {
            score += 8
        }
        return score.coerceIn(20, 99)
    }

    private data class ColumnStats(
        val count: Int,
        val persianRatio: Double,
        val fileNameRatio: Double,
        val hexHashRatio: Double,
        val pureIntRatio: Double,
        val gameKeyRatio: Double,
        val timeRatio: Double,
        val timeRangeRatio: Double,
        val zoneKeywordRatio: Double,
        val proseSentenceRatio: Double,
        val avgWordCount: Double,
        val englishProseScore: Double,
        val looksLikeSpeaker: Boolean
    )

    private fun computeColumnStats(cells: List<String>): ColumnStats {
        if (cells.isEmpty()) {
            return ColumnStats(0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, false)
        }
        val n = cells.size.toDouble()
        var persian = 0
        var files = 0
        var hexes = 0
        var ints = 0
        var gameKeys = 0
        var times = 0
        var timeRanges = 0
        var zones = 0
        var prose = 0
        var totalWords = 0
        var latinWordRows = 0
        var lowercaseRows = 0
        var shortNameRows = 0

        for (cell in cells) {
            val lower = cell.lowercase(Locale.ROOT)
            if (PERSIAN_CHAR_REGEX.containsMatchIn(cell)) persian++
            if (FILE_NAME_REGEX.matches(cell)) files++
            if (HEX_HASH_REGEX.matches(cell)) hexes++
            if (PURE_INT_REGEX.matches(cell)) ints++
            if (GAME_KEY_REGEX.matches(cell) && (cell.contains('_') || cell.any { it.isDigit() })) gameKeys++
            val isRange = TIME_RANGE_REGEX.matches(cell)
            if (isRange) {
                timeRanges++
                times++
            } else if (SINGLE_TIME_REGEX.matches(cell)) {
                times++
            }
            if (lower in EXACT_ZONE_KEYWORDS) zones++

            val words = cell.split(' ', '\u00A0').count { it.isNotBlank() }
            totalWords += words
            if (LATIN_WORD_REGEX.containsMatchIn(cell)) latinWordRows++
            if (cell.any { it in 'a'..'z' }) lowercaseRows++
            val hasSentencePunct = cell.any { it == '.' || it == '!' || it == '?' || it == ',' || it == '\'' }
            if ((words >= 2 && hasSentencePunct) || words >= 3) prose++
            if (words in 1..3 && cell.length in 2..24 && !hasSentencePunct && !FILE_NAME_REGEX.matches(cell)) {
                shortNameRows++
            }
        }

        val avgWords = totalWords / n
        val uniqueRatio = cells.toSet().size / n
        val englishProse = (latinWordRows / n) * 1.4 +
            (lowercaseRows / n) * 0.9 +
            (prose / n) * 1.2 +
            avgWords.coerceAtMost(8.0) * 0.18

        // Repeated short names (e.g. Michael/Franklin/Arthur) indicate a speaker column
        val looksLikeSpeaker = (shortNameRows / n) >= 0.7 && uniqueRatio <= 0.75 && avgWords <= 2.5

        return ColumnStats(
            count = cells.size,
            persianRatio = persian / n,
            fileNameRatio = files / n,
            hexHashRatio = hexes / n,
            pureIntRatio = ints / n,
            gameKeyRatio = gameKeys / n,
            timeRatio = times / n,
            timeRangeRatio = timeRanges / n,
            zoneKeywordRatio = zones / n,
            proseSentenceRatio = prose / n,
            avgWordCount = avgWords,
            englishProseScore = englishProse,
            looksLikeSpeaker = looksLikeSpeaker
        )
    }

    /**
     * Parses a single time value or range (e.g. `00:01:23,450 --> 00:01:26,000`, `01:23.4`, `12400ms`, `14.5s`).
     */
    fun parseTimeRangeMs(rawTime: String, rawEnd: String = ""): Pair<Long, Long> {
        val clean = rawTime.trim()
        if (clean.isEmpty()) return -1L to -1L
        val rangeMatch = TIME_RANGE_REGEX.matchEntire(clean)
        if (rangeMatch != null) {
            val s = parseSingleTimeMs(rangeMatch.groupValues[1])
            val e = parseSingleTimeMs(rangeMatch.groupValues[2])
            return s to if (e >= s) e else -1L
        }
        val startMs = parseSingleTimeMs(clean)
        val endMs = if (rawEnd.isNotBlank()) parseSingleTimeMs(rawEnd) else -1L
        return startMs to if (endMs >= startMs) endMs else -1L
    }

    fun parseSingleTimeMs(raw: String): Long {
        val clean = raw.trim().lowercase(Locale.ROOT)
        if (clean.isEmpty()) return -1L
        if (clean.endsWith("ms")) {
            return clean.removeSuffix("ms").trim().toLongOrNull() ?: -1L
        }
        if (clean.endsWith("sec")) {
            return clean.removeSuffix("sec").trim().toDoubleOrNull()?.let { (it * 1000.0).toLong() } ?: -1L
        }
        if (clean.endsWith("s")) {
            return clean.removeSuffix("s").trim().toDoubleOrNull()?.let { (it * 1000.0).toLong() } ?: -1L
        }
        if (clean.contains(':')) {
            val normalized = clean.replace(',', '.')
            val parts = normalized.split(':')
            return runCatching {
                when (parts.size) {
                    2 -> {
                        val min = parts[0].toLong()
                        val secMs = (parts[1].toDouble() * 1000.0).toLong()
                        min * 60_000L + secMs
                    }
                    3 -> {
                        val hr = parts[0].toLong()
                        val min = parts[1].toLong()
                        val secMs = (parts[2].toDouble() * 1000.0).toLong()
                        hr * 3_600_000L + min * 60_000L + secMs
                    }
                    else -> -1L
                }
            }.getOrDefault(-1L)
        }
        return clean.toLongOrNull() ?: -1L
    }

    fun formatTimeMs(ms: Long): String {
        if (ms < 0L) return ""
        val totalSec = ms / 1000L
        val remMs = ms % 1000L
        val hr = totalSec / 3600L
        val min = (totalSec % 3600L) / 60L
        val sec = totalSec % 60L
        return if (hr > 0L) {
            String.format(Locale.US, "%02d:%02d:%02d.%03d", hr, min, sec, remMs)
        } else {
            String.format(Locale.US, "%02d:%02d.%03d", min, sec, remMs)
        }
    }

    /**
     * Infers the best display [ZoneGroup] from:
     * 1. Explicit zone column text
     * 2. Game archive/table file name (e.g. `help_hud.gxt2`, `cellphone.gxt2`, `pause.oxt`, `acultau.gxt2`)
     * 3. Lightweight text pattern cues (`~INPUT_...~`, `Objective:`)
     */
    fun inferZoneGroup(zoneRaw: String, sourceFile: String, enText: String): ZoneGroup {
        val z = zoneRaw.trim().lowercase(Locale.ROOT)
        if (z.isNotEmpty()) {
            when {
                z in setOf("guide", "tutorial", "tut", "hint", "help", "tip", "prompt", "hud_help", "راهنما") ->
                    return ZoneGroup.GUIDE
                z in setOf("objective", "obj", "mission", "task", "quest", "phone", "sms", "email", "mail", "note_box", "هدف") ->
                    return ZoneGroup.OBJECTIVE
                z in setOf("free", "menu", "pause", "ui", "choice", "sign", "hud", "map", "shop", "store", "آزاد", "منو") ->
                    return ZoneGroup.FREE
                z in setOf("subtitle", "subtitles", "sub", "dialog", "dialogue", "cutscene", "speech", "زیرنویس") ->
                    return ZoneGroup.SUBTITLE
            }
        }

        val f = sourceFile.trim().lowercase(Locale.ROOT).substringAfterLast('/').substringAfterLast('\\')
        if (f.isNotEmpty()) {
            val stem = f.substringBeforeLast('.')
            when {
                stem.contains("help") || stem.contains("tut") || stem.contains("hint") ||
                    stem.contains("prompt") || stem.contains("tip") || stem.contains("guide") ||
                    stem.contains("train") -> return ZoneGroup.GUIDE
                stem.contains("cell") || stem.contains("phone") || stem.contains("email") ||
                    stem.contains("sms") || stem.contains("obj") || stem.contains("quest") ||
                    stem.contains("task") || stem.contains("brief") -> return ZoneGroup.OBJECTIVE
                stem.contains("menu") || stem.contains("pause") || stem.contains("hud") ||
                    stem.contains("shop") || stem.contains("store") || stem.contains("stat") ||
                    stem.contains("map") || stem.contains("blip") || stem.contains("fe_") ||
                    stem.contains("ui_") || stem == "ui" || stem == "common" -> return ZoneGroup.FREE
            }
        }

        if (enText.isNotEmpty()) {
            if (INPUT_PROMPT_REGEX.containsMatchIn(enText)) return ZoneGroup.GUIDE
            if (OBJECTIVE_HINT_REGEX.containsMatchIn(enText)) return ZoneGroup.OBJECTIVE
        }

        return ZoneGroup.SUBTITLE
    }
}
