package com.example.engine

import java.util.Locale

/**
 * Regex-based OCR artifact cleanup & smart repetition filter for the TTS pipeline.
 *
 * Responsibilities:
 * 1. Strips markup tags, UI button/controller brackets, URLs, isolated special characters
 *    (`? ! # *`), and nonsensical punctuation runs.
 * 2. Deduplicates repeated words, repeated short phrases (1–4 words), repeated comma clauses,
 *    and repeated sentences within an utterance so game exclamations like:
 *    - «آهای، آهای، آهای، آهای» -> «آهای»
 *    - «بنگ، بنگ، بنگ» -> «بنگ»
 *    - «زود باش، زود باش، زود باش!» -> «زود باش!»
 *    - «دشمن نزدیک است! دشمن نزدیک است!» -> «دشمن نزدیک است!»
 *    are spoken cleanly ONLY once.
 */
object TtsTextCleanup {

    private val HTML_TAG_REGEX = Regex("<[^>]*>")
    private val BRACKET_TAG_REGEX = Regex("\\[[^\\]]*]")
    private val PAREN_NOTE_REGEX = Regex("\\([^)]*\\)")
    private val URL_REGEX = Regex("https?://\\S+")
    private val ARTIFACT_SYMBOLS_REGEX =
        Regex("[*_~`#|\\\\/{}\\[\\]<>@$%^&+=•●◆▪▫✓✔✕✖✗✘★☆►◀▲▼←→↑↓]+")
    private val LATIN_WORD_REGEX = Regex("[A-Za-z]+(?:'[A-Za-z]+)*")
    private val ASCII_DIGITS_REGEX = Regex("[0-9]+(?:[.,:/-][0-9]+)*")
    private val NON_PERSIAN_LETTER_REGEX =
        Regex("[^\\u0600-\\u06FF\\uFB50-\\uFDFF\\uFE70-\\uFEFF\\u200C\\s،؛؟!.]+")
    private val ISOLATED_PUNCT_TOKEN_REGEX =
        Regex("(?<=^|\\s)[?!؟.,،؛:\\-—…\"'«»]+(?=\\s|$)")
    private val NONSENSICAL_PUNCT_SEQ_REGEX =
        Regex("[?!؟.,،؛:\\-—…]{2,}")
    private val MULTI_SPACE_REGEX = Regex("\\s{2,}")
    private val DEDUP_STRIP_REGEX = Regex("[!?.؟،؛:\"'«»()\\[\\]{}\\-—…]+")
    private val SENTENCE_SEGMENT_REGEX = Regex("[^.!؟?؛\\n]+[.!؟?؛]*")
    private val CLAUSE_SPLIT_REGEX = Regex("[،,]")

    fun sanitizeForSpeech(input: String, persianOnly: Boolean = true): String {
        if (input.isBlank()) return ""

        var cleaned = input
            .replace(HTML_TAG_REGEX, " ")
            .replace(BRACKET_TAG_REGEX, " ")
            .replace(PAREN_NOTE_REGEX, " ")
            .replace(URL_REGEX, " ")
            .replace(ARTIFACT_SYMBOLS_REGEX, " ")

        if (persianOnly) {
            cleaned = cleaned
                .replace(LATIN_WORD_REGEX, " ")
                .replace(ASCII_DIGITS_REGEX, " ")
                .replace(NON_PERSIAN_LETTER_REGEX, " ")
        }

        cleaned = cleaned
            .replace(ISOLATED_PUNCT_TOKEN_REGEX, " ")
            .replace(NONSENSICAL_PUNCT_SEQ_REGEX, "، ")
            .replace(ISOLATED_PUNCT_TOKEN_REGEX, " ")
            .replace(MULTI_SPACE_REGEX, " ")
            .trim()
            .trimStart('،', ',', '؛', ':', '-', '—', '…', '!', '?', '؟', '.', ' ')
            .trimEnd('،', ',', '؛', ':', '-', '—', '…', ' ')
            .trim()

        if (cleaned.isEmpty()) return ""

        // Collapse repeated sentences, comma-clauses, phrases (1-4 words), and repeated words
        cleaned = deduplicateRepeatedSpeech(cleaned)
            .replace(MULTI_SPACE_REGEX, " ")
            .trim()
            .trimStart('،', ',', '؛', ':', '-', '—', '…', '!', '?', '؟', '.', ' ')
            .trimEnd('،', ',', '؛', ':', '-', '—', '…', ' ')
            .trim()

        if (persianOnly) {
            val persianLetterCount = cleaned.count { ch ->
                ch in '\u0621'..'\u065F' ||
                    ch in '\u0670'..'\u06D3' ||
                    ch == '\u06D5' ||
                    ch in '\u06FB'..'\u06FF' ||
                    ch in '\uFB50'..'\uFDFF' ||
                    ch in '\uFE70'..'\uFEFF'
            }
            if (persianLetterCount < 2) return ""
            return cleaned
        }

        val hasSpeakableLetter = cleaned.any { ch ->
            ch in '\u0600'..'\u06FF' ||
                ch in 'A'..'Z' ||
                ch in 'a'..'z' ||
                ch in '\u0400'..'\u04FF' ||
                ch in '\u3040'..'\u30FF' ||
                ch in '\u4E00'..'\u9FFF'
        }
        if (!hasSpeakableLetter) return ""
        if (cleaned.length < 2) return ""
        return cleaned
    }

    /**
     * Collapses repeated sentences, repeated comma-separated exclamations/clauses, and
     * consecutive repeated 1–4 word phrases so TTS reads each repeated unit ONLY once.
     *
     * Examples:
     * - `"آهای، آهای، آهای، آهای!"` -> `"آهای!"`
     * - `"بنگ، بنگ، بنگ"` -> `"بنگ"`
     * - `"زود باش زود باش زود باش"` -> `"زود باش"`
     * - `"دشمن نزدیک است! دشمن نزدیک است! دشمن نزدیک است!"` -> `"دشمن نزدیک است!"`
     */
    fun deduplicateRepeatedSpeech(input: String): String {
        val trimmed = input.trim()
        if (trimmed.isEmpty()) return ""

        // Step 1: Sentence-level deduplication (keep only first occurrence of identical sentences)
        val rawSentences = splitSentences(trimmed)
        if (rawSentences.isEmpty()) return ""

        val seenSentences = LinkedHashSet<String>()
        val keptSentences = mutableListOf<String>()

        for (rawSentence in rawSentences) {
            val collapsedSentence = deduplicateInsideSentence(rawSentence)
            if (collapsedSentence.isBlank()) continue
            val normSentence = normalizeForSpeechDedup(collapsedSentence)
            if (normSentence.isEmpty()) continue
            if (seenSentences.add(normSentence)) {
                keptSentences.add(collapsedSentence)
            }
        }

        return keptSentences.joinToString(" ").replace(MULTI_SPACE_REGEX, " ").trim()
    }

    /**
     * Splits text into sentence segments while keeping each segment's trailing punctuation.
     */
    fun splitSentences(input: String): List<String> {
        if (input.isBlank()) return emptyList()
        val matches = SENTENCE_SEGMENT_REGEX.findAll(input)
            .map { it.value.trim() }
            .filter { it.isNotEmpty() }
            .toList()
        return matches.ifEmpty { listOf(input.trim()) }
    }

    private fun deduplicateInsideSentence(sentence: String): String {
        val trimmed = sentence.trim()
        if (trimmed.isEmpty()) return ""

        // Extract terminal punctuation so we can preserve exclamation/question tone after collapsing
        val trailingPunct = trimmed.takeLastWhile { it == '!' || it == '؟' || it == '?' || it == '.' || it == '؛' }
        val body = trimmed.dropLast(trailingPunct.length).trim()
        if (body.isEmpty()) return ""

        // Step A: Collapse repeated comma-separated clauses (e.g. "آهای، آهای، آهای، آهای")
        val hasPersianComma = body.contains('،')
        val commaJoiner = if (hasPersianComma) "، " else ", "
        val rawClauses = body.split(CLAUSE_SPLIT_REGEX)
            .map { it.trim() }
            .filter { it.isNotEmpty() }

        val keptClauses = mutableListOf<String>()
        val seenShortClauses = LinkedHashSet<String>()
        var prevClauseNorm = ""

        for (clause in rawClauses) {
            // Collapse repeated words/phrases inside each clause first
            val dedupedClause = collapseConsecutiveRepeatedNgrams(clause)
            val norm = normalizeForSpeechDedup(dedupedClause)
            if (norm.isEmpty()) continue

            val wordCount = norm.split(' ').count { it.isNotBlank() }
            // Skip if identical to immediately preceding clause OR a repeated short callout (<=3 words)
            if (norm == prevClauseNorm) continue
            if (wordCount <= 3 && !seenShortClauses.add(norm)) continue

            keptClauses.add(dedupedClause)
            prevClauseNorm = norm
        }

        if (keptClauses.isEmpty()) return ""

        // Step B: Rejoin clauses and run one final word/phrase pass across the whole sentence
        val rejoined = if (keptClauses.size == 1) {
            keptClauses.first()
        } else {
            collapseConsecutiveRepeatedNgrams(keptClauses.joinToString(commaJoiner))
        }

        val cleanedRejoined = rejoined
            .trim()
            .trimEnd('،', ',', '؛', ':', ' ')
            .trim()

        return if (cleanedRejoined.isEmpty()) "" else cleanedRejoined + trailingPunct
    }

    /**
     * Collapses consecutive repeated 1–4 word sequences (e.g. `"بنگ بنگ بنگ"` -> `"بنگ"`,
     * `"زود باش زود باش زود باش"` -> `"زود باش"`).
     */
    private fun collapseConsecutiveRepeatedNgrams(text: String): String {
        val tokens = text.split(Regex("\\s+")).filter { it.isNotBlank() }.toMutableList()
        if (tokens.size < 2) return text.trim()

        var changed = true
        while (changed && tokens.size >= 2) {
            changed = false
            val maxN = minOf(4, tokens.size / 2)
            for (n in maxN downTo 1) {
                var i = 0
                while (i + 2 * n <= tokens.size) {
                    var matches = true
                    for (k in 0 until n) {
                        val leftNorm = normalizeForSpeechDedup(tokens[i + k])
                        val rightNorm = normalizeForSpeechDedup(tokens[i + n + k])
                        if (leftNorm.isEmpty() || leftNorm != rightNorm) {
                            matches = false
                            break
                        }
                    }
                    if (matches) {
                        // Preserve trailing comma/punctuation from dropped duplicate if kept tail lacks it
                        val keptEnd = tokens[i + n - 1]
                        val droppedEnd = tokens[i + 2 * n - 1]
                        if (droppedEnd.endsWith('!') && !keptEnd.endsWith('!')) {
                            tokens[i + n - 1] = keptEnd.trimEnd('،', ',') + "!"
                        } else if (droppedEnd.endsWith('؟') && !keptEnd.endsWith('؟')) {
                            tokens[i + n - 1] = keptEnd.trimEnd('،', ',') + "؟"
                        }
                        repeat(n) { tokens.removeAt(i + n) }
                        changed = true
                    } else {
                        i++
                    }
                }
            }
        }
        return tokens.joinToString(" ").trim()
    }

    fun normalizeForSpeechDedup(input: String): String {
        return input.lowercase(Locale.US)
            .replace("\u200C", "")
            .replace('ي', 'ی')
            .replace('ى', 'ی')
            .replace('ك', 'ک')
            .replace('ۀ', 'ه')
            .replace('ة', 'ه')
            .replace('أ', 'ا')
            .replace('إ', 'ا')
            .replace(DEDUP_STRIP_REGEX, " ")
            .replace(MULTI_SPACE_REGEX, " ")
            .trim()
    }

    fun splitTextForSpeech(text: String, maxChunkLength: Int = 220): List<String> {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return emptyList()
        if (trimmed.length <= maxChunkLength) return listOf(trimmed)

        val chunks = mutableListOf<String>()
        var remaining = trimmed
        while (remaining.length > maxChunkLength) {
            val window = remaining.substring(0, maxChunkLength)
            val sentenceCut = window.lastIndexOfAny(charArrayOf('.', '!', '?', '؟', '؛', '،'))
            val spaceCut = window.lastIndexOf(' ')
            val cutIndex = when {
                sentenceCut >= maxChunkLength / 3 -> sentenceCut + 1
                spaceCut >= maxChunkLength / 3 -> spaceCut
                else -> maxChunkLength
            }
            val part = remaining.substring(0, cutIndex).trim()
            if (part.isNotEmpty()) chunks.add(part)
            remaining = remaining.substring(cutIndex).trim()
        }
        if (remaining.isNotEmpty()) chunks.add(remaining)
        return chunks
    }
}
