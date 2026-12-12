package com.example.engine

import com.example.data.GlossaryEntity
import com.example.model.ZoneGroup

data class TranslationPromptSpec(
    val systemInstruction: String,
    val userMessage: String
)

/**
 * Centralized prompt builder and LLM response sanitizer shared across all AI translation engines
 * (Firebase AI Logic, User OpenAI-compatible API, and User Gemini API).
 *
 * Produces authentic, natural Persian video-game localization (matching pro Iranian game subtitle teams)
 * tailored to the active game title, screen zone role (dialogue vs guide vs mission/phone), and recent
 * rolling dialogue context, while strictly stripping English leaks and LLM preambles.
 */
object TranslationPromptEngine {

    const val SKIP_SENTINEL = "SKIP"

    private val SKIP_SENTINEL_REGEX = Regex(
        pattern = "^[\\[\\(\"'«\\s`]*(?:SKIP|NONE|EMPTY|NULL|N/A|NO_TEXT|UNTRANSLATABLE|رد)[\\]\\)\"'»\\s`.,!؟]*$",
        option = RegexOption.IGNORE_CASE
    )

    private val SUBTITLE_TAG_REGEX = Regex("(?is)</?\\s*(?:subtitle|translation|output|text)\\s*>")
    private val CODE_FENCE_OPEN_REGEX = Regex("(?m)^```[a-zA-Z0-9_-]*\\s*$")
    private val CODE_FENCE_CLOSE_REGEX = Regex("(?m)^```\\s*$")
    private val BOLD_WRAPPER_REGEX = Regex("\\*\\*(.+?)\\*\\*")
    private val ITALIC_WRAPPER_REGEX = Regex("(?<!\\*)\\*(?!\\*)(.+?)(?<!\\*)\\*(?!\\*)")
    private val LEADING_BULLET_REGEX = Regex("^[\\s>•●▪▫\\-–—]+")

    private val CONVERSATIONAL_PREFIX_PATTERNS = listOf(
        // Persian conversational preambles & labels
        Regex("^(?:بفرمایید|بفرما|البته|حتماً|حتما|با کمال میل|چشم|بله)[،,:!\\s-]+"),
        Regex("^(?:این هم|اینم|اینجا)?\\s*(?:ترجمه(?:[‌\\s]?ی)?\\s*(?:فارسی|روان|محاوره‌ای)?|متن\\s*(?:ترجمه[‌\\s]?شده|فارسی)|زیرنویس(?:\\s*فارسی)?|معادل(?:\\s*فارسی)?|پاسخ|خروجی|نتیجه)\\s*[:：\\-–—]\\s*"),
        // English conversational preambles & labels
        Regex("(?i)^(?:sure|of course|certainly|here(?:'s| is)(?: the)?(?: natural| conversational| concise)?(?: persian| farsi)?(?: subtitle)?(?: translation)?)[,:\\s!\\-]+"),
        Regex("(?i)^(?:persian\\s+translation|farsi\\s+translation|translated\\s+(?:subtitle|text)|translation|subtitle|output|result|answer)\\s*[:：\\-–—]\\s*")
    )

    private val TRAILING_NOTE_LINE_REGEX = Regex(
        pattern = "(?i)^(?:توضیح|توضیحات|نکته|توجه|یادداشت|معنی|پانویس|note|notes|explanation|literal|context|translator(?:'s)? note)\\s*[:：\\-–—].*$"
    )

    private val PARENTHETICAL_NOTE_REGEX = Regex(
        pattern = "(?i)\\s*[\\(（](?:توضیح|نکته|توجه|یادداشت|معنی|در بازی|اصطلاح|note|literal|lit\\.|translation|context|meaning)[^\\)）]{0,140}[\\)）]"
    )

    private val REFUSAL_OR_META_PATTERNS = listOf(
        Regex("متنی\\s+برای\\s+ترجمه"),
        Regex("قابل\\s+ترجمه\\s+نیست"),
        Regex("معنی\\s+(?:مشخصی|خاصی)\\s+ندارد"),
        Regex("متن\\s+(?:نامفهوم|بی[‌\\s]?معنی|ناقص)\\s+است"),
        Regex("(?:نمی[‌\\s]?توانم|قادر\\s+به\\s+ترجمه\\s+نیستم)"),
        Regex("لطف[ااً]\\s+متن"),
        Regex("(?i)\\b(?:i cannot|i can't|unable to translate|cannot be translated|no translatable|nothing to translate|no text to translate|please provide|not enough context|meaningless ocr)\\b")
    )

    fun buildBasePersianSystemInstruction(
        preservePlaceholderTokens: Boolean = false
    ): String = buildString {
        append(
            "You are a senior Iranian video-game localizer (like professional Persian subtitle teams for GTA, RDR2, God of War, and Cyberpunk) producing fluent, idiomatic, spoken Persian (Farsi) game subtitles. "
        )
        append(
            "MANDATORY RULES: " +
                "1) Output 100% pure Persian script ONLY. ZERO English or Latin letters anywhere. " +
                "2) Always write natural, fluent conversational Persian (Farsi) — NEVER translate word-for-word or in stiff bookish/robotic Persian (NEVER write literal machine phrases like 'پوشش بگیر', 'هدر رفته', 'چرخ سلاح', 'می‌نماید'). Instead use authentic, punchy Persian gaming & street/cinematic phrasing (e.g., Take cover -> سنگر بگیر، Wasted -> کشته شدی، Weapon Wheel -> منوی سلاح، Reload -> خشاب عوض کن، Hold RB -> دکمه آر‌بی رو نگه دار، What the hell are you doing? -> داری چه غلطی می‌کنی؟). " +
                "3) Input comes from live game OCR and may contain minor letter glitches (like 'l'/'I', '0'/'O', or split words); infer the obvious intended English game phrase and translate smoothly. " +
                "4) Transliterate EVERY proper noun, character name, city, gang, weapon, and controller button into natural Persian script (e.g., Michael->مایکل، Trevor->ترور، Los Santos->لوس سانتوس، Kratos->کریتوس، Press X->دکمه ایکس رو بزن). " +
                "5) Translate short menu labels, HUD items, and phone texts concisely (Continue->ادامه، Objective->هدف، Settings->تنظیمات). " +
                "6) NEVER output preambles, labels (like ترجمه: / بفرمایید:), quotes, markdown, or notes. Return ONLY the single final Persian subtitle line. " +
                "7) ONLY if the input is pure unreadable gibberish with zero translatable words, output exactly $SKIP_SENTINEL."
        )
        if (preservePlaceholderTokens) {
            append(" 8) Preserve any exact placeholder token formatted like __XSUBN0__ unchanged in its natural Persian position.")
        }
    }

    fun buildZoneToneHint(zoneGroup: ZoneGroup, gameTitle: String): String {
        val cleanGame = gameTitle.trim().takeIf { it.isNotBlank() && it != "بازی عمومی" }
        val catalogEntry = cleanGame?.let { GameLibraryCatalog.findByGameTitle(it) }
        val role = when (zoneGroup) {
            ZoneGroup.SUBTITLE -> "Spoken character dialogue (natural cinematic/colloquial Persian tone matching the speaker's emotion; keep speaker prefix like 'آرتور:' if present)"
            ZoneGroup.GUIDE -> "On-screen gameplay control/tutorial hint (short, punchy Persian gamer instruction)"
            ZoneGroup.OBJECTIVE -> "Mission objective, in-game letter/journal/document, or smartphone/SMS text (concise, fluent Persian)"
            ZoneGroup.FREE -> "In-game menu, numbered dialogue choices, sign, or UI notification (clean, crisp Persian; preserve separate lines for numbered choices)"
        }
        return buildString {
            if (cleanGame != null) {
                append("Game: ").append(cleanGame)
                if (catalogEntry != null) {
                    append(" | Style: ").append(catalogEntry.aiToneDirective)
                }
                append(" | Zone: ").append(role)
            } else {
                append("Zone: ").append(role)
            }
        }
    }

    fun buildPrompt(
        sourceText: String,
        sourceLanguage: String,
        targetLanguage: String,
        gamingGlossaryEnabled: Boolean,
        customGlossary: List<GlossaryEntity>,
        preservePlaceholderTokens: Boolean = false,
        gameTitle: String = "",
        zoneGroup: ZoneGroup = ZoneGroup.SUBTITLE,
        recentContext: List<Pair<String, String>> = emptyList()
    ): TranslationPromptSpec {
        val isPersian = TranslationEngineManager.isPersianLanguage(targetLanguage)
        val glossaryHints = buildGlossaryHints(
            isPersian = isPersian,
            gamingGlossaryEnabled = gamingGlossaryEnabled,
            customGlossary = customGlossary,
            gameTitle = gameTitle
        )

        val zoneHint = buildZoneToneHint(zoneGroup, gameTitle)
        val systemInstruction = if (isPersian) {
            buildString {
                append(buildBasePersianSystemInstruction(preservePlaceholderTokens))
                if (glossaryHints.isNotEmpty()) {
                    append(" ")
                    append(glossaryHints)
                }
                append(" Context: ")
                append(zoneHint)
                append(".")
            }
        } else {
            buildString {
                append(
                    "You are a senior video-game localizer translating from $sourceLanguage into natural, idiomatic, concise $targetLanguage suitable for live video-game subtitles. "
                )
                append(
                    "Translate dialogue, HUD hints, and menu labels with natural gaming tone (never robotic literal phrasing). " +
                        "Tolerate minor OCR typos. Output ONLY the final translated subtitle with zero preambles, quotes, markdown, or notes. " +
                        "ONLY if completely unreadable OCR noise, output exactly $SKIP_SENTINEL."
                )
                if (preservePlaceholderTokens) {
                    append(" Keep any placeholder token like __XSUBN0__ completely untouched.")
                }
                if (glossaryHints.isNotEmpty()) {
                    append(" ")
                    append(glossaryHints)
                }
                append(" Context: ")
                append(zoneHint)
                append(".")
            }
        }

        val userMessage = buildString {
            if (recentContext.isNotEmpty()) {
                append("Recent dialogue context (for pronoun/tone continuity only — do NOT re-translate):")
                recentContext.takeLast(2).forEach { (prevSrc, prevDst) ->
                    append("\n- $prevSrc => $prevDst")
                }
                append("\n")
            }
            append("<subtitle>\n")
            append(sourceText.trim())
            append("\n</subtitle>")
        }
        return TranslationPromptSpec(
            systemInstruction = systemInstruction,
            userMessage = userMessage
        )
    }

    fun buildGlossaryHints(
        isPersian: Boolean,
        gamingGlossaryEnabled: Boolean,
        customGlossary: List<GlossaryEntity>,
        gameTitle: String = ""
    ): String {
        if (!isPersian) return ""
        val parts = mutableListOf<String>()
        if (gamingGlossaryEnabled) {
            parts.add(
                "Gaming glossary: Quest=مأموریت، Objective=هدف مأموریت، Checkpoint=چک‌پوینت، Loot=غنائم، Stamina=استقامت، Shield=سپر، Inventory=کوله‌پشتی، Respawn=بازگشت، Continue=ادامه، Settings=تنظیمات."
            )
            val catalog = GameLibraryCatalog.findByGameTitle(gameTitle)
            if (catalog != null && catalog.gameGlossary.isNotEmpty()) {
                val loreTerms = catalog.gameGlossary.entries.take(16)
                    .joinToString("، ") { "${it.key}=${it.value}" }
                parts.add("${catalog.title} lore glossary: $loreTerms.")
            }
        }
        val persianEntries = customGlossary
            .filter { entry ->
                entry.sourceEn.isNotBlank() &&
                    entry.targetFa.any { ch -> ch in '\u0600'..'\u06FF' }
            }
            .take(20)
        if (persianEntries.isNotEmpty()) {
            val mapped = persianEntries.joinToString("، ") { "${it.sourceEn.trim()}=${it.targetFa.trim()}" }
            parts.add("Preferred Persian terms: $mapped.")
        }
        return parts.joinToString(" ")
    }

    private val CHOICE_OUTPUT_LINE_REGEX = Regex("^(?:[1-9]|[\\u06F1-\\u06F9])\\s*[.)\\-]\\s*\\S+.*")

    /**
     * Strips LLM conversational fillers, preambles, markdown wrappers, translator notes,
     * and detects skip sentinels or refusal apologies before final subtitle post-processing.
     * Preserves newlines for multi-line numbered dialogue choices.
     */
    fun sanitizeLlmOutput(rawOutput: String, targetLanguage: String): String {
        var text = rawOutput.trim()
        if (text.isEmpty()) return ""

        text = SUBTITLE_TAG_REGEX.replace(text, "")
            .replace(CODE_FENCE_OPEN_REGEX, "")
            .replace(CODE_FENCE_CLOSE_REGEX, "")
            .replace("`", "")
            .trim()

        if (text.isEmpty() || isSkipSentinel(text)) return ""

        // Keep meaningful subtitle lines while dropping trailing translator note lines
        val cleanedLines = text.lines()
            .map { it.trim() }
            .filter { it.isNotEmpty() && !TRAILING_NOTE_LINE_REGEX.matches(it) }
            .filterNot { it == "---" || it == "***" }

        if (cleanedLines.isEmpty()) return ""

        // If the first line is a standalone preamble like "ترجمه:" or "Here is the translation:", drop it
        val droppedStandaloneHeader = if (cleanedLines.size >= 2 && isStandaloneHeaderLine(cleanedLines.first())) {
            cleanedLines.drop(1)
        } else {
            cleanedLines
        }

        val isChoiceList = droppedStandaloneHeader.size >= 2 &&
            droppedStandaloneHeader.count { CHOICE_OUTPUT_LINE_REGEX.matches(it) } >= 2

        text = if (isChoiceList) {
            droppedStandaloneHeader.joinToString("\n").trim()
        } else {
            droppedStandaloneHeader.joinToString(" ").trim()
        }
        text = BOLD_WRAPPER_REGEX.replace(text, "$1")
        text = ITALIC_WRAPPER_REGEX.replace(text, "$1")
        text = LEADING_BULLET_REGEX.replace(text, "").trim()

        // Iteratively strip chained conversational prefixes (e.g. "بفرمایید، ترجمه فارسی: ...")
        var changed = true
        var guard = 0
        while (changed && guard < 4) {
            changed = false
            guard++
            for (pattern in CONVERSATIONAL_PREFIX_PATTERNS) {
                val stripped = pattern.replaceFirst(text, "").trim()
                if (stripped != text) {
                    text = stripped
                    changed = true
                }
            }
        }

        text = PARENTHETICAL_NOTE_REGEX.replace(text, "").trim()
        text = stripOuterQuotes(text)
        text = LEADING_BULLET_REGEX.replace(text, "").trim()

        if (text.isEmpty() || isSkipSentinel(text)) return ""
        if (REFUSAL_OR_META_PATTERNS.any { it.containsMatchIn(text) }) return ""

        if (TranslationEngineManager.isPersianLanguage(targetLanguage)) {
            text = if (isChoiceList) {
                text.lines().joinToString("\n") { it.replace(Regex("[ \\t]{2,}"), " ").trim() }.trim()
            } else {
                text.replace(Regex("\\s{2,}"), " ").trim()
            }
        }
        return text
    }

    fun isSkipSentinel(text: String): Boolean = SKIP_SENTINEL_REGEX.matches(text.trim())

    private fun isStandaloneHeaderLine(line: String): Boolean {
        val trimmed = line.trim().trimEnd(':', '：', '،', ',')
        return trimmed.equals("ترجمه", ignoreCase = true) ||
            trimmed.equals("ترجمه فارسی", ignoreCase = true) ||
            trimmed.equals("متن فارسی", ignoreCase = true) ||
            trimmed.equals("زیرنویس", ignoreCase = true) ||
            trimmed.equals("بفرمایید", ignoreCase = true) ||
            trimmed.equals("پاسخ", ignoreCase = true) ||
            trimmed.equals("translation", ignoreCase = true) ||
            trimmed.equals("persian translation", ignoreCase = true) ||
            trimmed.equals("here is the translation", ignoreCase = true) ||
            trimmed.equals("here is the persian translation", ignoreCase = true) ||
            trimmed.equals("subtitle", ignoreCase = true)
    }

    private fun stripOuterQuotes(input: String): String {
        var out = input.trim()
        repeat(2) {
            if (out.length >= 2) {
                val matched = (out.startsWith("\"") && out.endsWith("\"")) ||
                    (out.startsWith("«") && out.endsWith("»")) ||
                    (out.startsWith("“") && out.endsWith("”")) ||
                    (out.startsWith("'") && out.endsWith("'"))
                if (matched) {
                    out = out.substring(1, out.length - 1).trim()
                }
            }
        }
        return out
    }
}
