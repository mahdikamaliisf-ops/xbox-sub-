package com.example.engine

import com.example.model.VoiceGender

enum class VoiceSceneStyle(
    val id: String,
    val titleFa: String,
    val directorPromptEn: String
) {
    WESTERN_OUTLAW(
        id = "WESTERN_OUTLAW",
        titleFa = "وسترن سینمایی",
        directorPromptEn = "Deliver like an Iranian cinematic dubbing actor in a gritty Western drama: grounded, warm, weighty, unhurried emotional pacing with natural pauses."
    ),
    SURVIVAL_HORROR(
        id = "SURVIVAL_HORROR",
        titleFa = "ترسناک و پرتنش",
        directorPromptEn = "Deliver like a suspenseful survival-horror dubbing actor: hushed, tense, breathless urgency, authentic fear and caution, never cheerful or flat."
    ),
    URBAN_STREET(
        id = "URBAN_STREET",
        titleFa = "خیابانی و پرانرژی",
        directorPromptEn = "Deliver in natural colloquial Tehran Persian street-drama dubbing style: sharp, lively, realistic conversational rhythm with attitude and punch."
    ),
    ADVENTURE_EXPLORER(
        id = "ADVENTURE_EXPLORER",
        titleFa = "ماجراجویی و حماسی",
        directorPromptEn = "Deliver like a cinematic action-adventure dubbing actor: determined, expressive, vivid storytelling presence with crisp emphasis."
    ),
    URGENT_COMBAT(
        id = "URGENT_COMBAT",
        titleFa = "اکشن و فوری",
        directorPromptEn = "Deliver with urgent, adrenaline-filled combat intensity: tight, sharp, high-stakes Iranian voice acting without sounding robotic."
    ),
    MYSTERY_WHISPER(
        id = "MYSTERY_WHISPER",
        titleFa = "رازآلود و زمزمه",
        directorPromptEn = "Deliver softly and intimately in an atmospheric mysterious storytelling tone, lowering energy slightly with suspenseful cadence."
    ),
    STORYTELLER_DRAMATIC(
        id = "STORYTELLER_DRAMATIC",
        titleFa = "روایت داستانی حرفه‌ای",
        directorPromptEn = "Deliver in natural, warm, expressive Iranian cinematic dubbing style (colloquial spoken Persian where natural, rich emotional inflection, zero robotic newsreader cadence)."
    )
}

data class VoiceActingDirection(
    val speakerLabel: String,
    val spokenText: String,
    val resolvedGender: VoiceGender,
    val genderAutoSwitched: Boolean,
    val preferredGeminiVoice: String,
    val fallbackGeminiVoices: List<String>,
    val sceneStyle: VoiceSceneStyle,
    val emotionMoodFa: String,
    val speedMultiplier: Float,
    val pitchBias: Float
)

/**
 * Automatic Iranian Dubbing & Character Voice Director for XboxSub.
 *
 * Solves three root problems in game dubbing:
 * 1. Strips speaker tags (`آرتور:`, `لارا:`, `میا:`, `ترور:`) before speech so TTS acts the character
 *    instead of robotically saying "آرتور دو نقطه ...".
 * 2. Detects male vs. female characters across all 8 AAA games + general names to switch voices live.
 * 3. Crafts scene-aware, emotion-rich dubbing directions for both Gemini 3.1 Flash TTS and offline Sherpa-ONNX.
 */
object SpeakerVoiceDirector {

    private val speakerPrefixRegex = Regex("^\\s*([\\p{L}A-Za-z0-9\\u0600-\\u06FF .\\-']{2,26})\\s*[:：]\\s*(.+)$")

    private val femaleSpeakerKeys = setOf(
        // Tomb Raider Trilogy
        "lara", "lara croft", "لارا", "لارا کرافت",
        "sam", "samantha", "سم", "سامانتا",
        "reyes", "ریس", "joslin",
        "sofia", "سوفیا", "ana", "آنا",
        "unuratu", "اونوراتو", "abby", "ابی",
        // Red Dead Redemption 2
        "sadie", "sadie adler", "سیدی", "سیدی ادلر",
        "abigail", "ابیگیل", "ابیگیل مارستون",
        "mary", "mary-beth", "mary beth", "مری", "مری‌بث", "مری بث",
        "karen", "کارن", "tilly", "تیلی",
        "susan", "grimshaw", "سوزان", "گریمشاو",
        "molly", "مولی", "charlotte", "شارلوت", "penelope", "پنلوپه",
        // GTA V & GTA IV
        "amanda", "آماندا", "tracey", "تریسی", "tanisha", "تانیشا", "denise", "دنیس",
        "paige", "پیج", "patricia", "پاتریشیا", "tonya", "تونیا", "molly",
        "kate", "کیت", "michelle", "میشل", "mallory", "مالوری", "kiki", "carmen", "elizabeta", "الیزابتا",
        // Resident Evil 7 & Village
        "mia", "میا", "میا وینترز",
        "zoe", "زویی", "زویی بیکر",
        "marguerite", "مارگریت", "eveline", "اولین",
        "miranda", "میراندا", "مادر میراندا", "mother miranda",
        "dimitrescu", "lady dimitrescu", "دیمیتریسکو", "لیدی دیمیتریسکو", "آلچینا",
        "bela", "cassandra", "daniela", "بلا", "کاساندرا", "دانیلا",
        "donna", "دونا", "elena", "النا", "rose", "رز", "رزماری",
        // General female roles
        "زن", "دختر", "مادر", "خواهر", "ملکه", "شاهدخت", "بانو", "خانم", "woman", "girl", "mother", "lady", "queen"
    )

    private val maleSpeakerKeys = setOf(
        // Red Dead Redemption 2
        "arthur", "arthur morgan", "آرتور", "آرتور مورگان",
        "dutch", "داچ", "داچ ون در لیند",
        "john", "john marston", "جان", "جان مارستون",
        "micah", "مایکا", "مایکا بل",
        "hosea", "هوزیا", "charles", "چارلز", "javier", "خاویر",
        "bill", "بیل", "lenny", "لنی", "sean", "شان", "pearson", "پیرسون",
        "strauss", "اشتراوس", "uncle", "عمو", "milton", "میلتون", "ross", "راس", "colms", "کالم",
        // GTA V & GTA IV
        "michael", "مایکل", "مایکل د سانتا",
        "franklin", "فرانکلین", "فرانکلین کلینتون",
        "trevor", "ترور", "ترور فیلیپس",
        "lamar", "لامار", "lester", "لستر", "dave", "دیو", "devin", "دوین",
        "jimmy", "جیمی", "ron", "ران", "wade", "وید", "simeon", "سیمیون", "martin", "مارتین",
        "niko", "نیکو", "نیکو بلیک", "roman", "رومن", "brucie", "بروسی",
        "jacob", "little jacob", "جیکوب", "پکی", "packie", "dimitri", "دیمیتری", "vlad", "ولاد", "mikhail", "میخائیل",
        // Resident Evil 7 & Village
        "ethan", "ایثن", "ایتن", "ایتن وینترز",
        "chris", "کریس", "کریس ردفیلد",
        "jack", "جک", "جک بیکر", "lucas", "لوکاس", "clancy", "کلنسی",
        "heisenberg", "هایزنبرگ", "کارل هایزنبرگ", "duke", "دوک", "moreau", "مورو",
        // Tomb Raider Trilogy
        "jonah", "جونا", "roth", "راث", "whitman", "ویتمن", "alex", "الکس",
        "konstantin", "کنستانتین", "dominguez", "دومینگوئز", "amaro", "آمارو", "rourke", "رورک",
        // General male roles
        "مرد", "پسر", "پدر", "برادر", "پادشاه", "سرباز", "فرمانده", "کلانتر", "man", "boy", "father", "king", "sheriff"
    )

    private val grittyMaleSpeakers = setOf(
        "trevor", "ترور", "dutch", "داچ", "micah", "مایکا", "jack", "جک",
        "heisenberg", "هایزنبرگ", "bill", "بیل", "dimitri", "دیمیتری", "konstantin", "کنستانتین"
    )

    private val deepMaleSpeakers = setOf(
        "arthur", "آرتور", "john", "جان", "chris", "کریس", "niko", "نیکو", "duke", "دوک", "hosea", "هوزیا", "roth", "راث"
    )

    private val hauntingFemaleSpeakers = setOf(
        "miranda", "میراندا", "dimitrescu", "دیمیتریسکو", "eveline", "اولین", "marguerite", "مارگریت", "donna", "دونا"
    )

    private val urgentKeywords = listOf(
        "مراقب", "فرار", "بدو", "شلیک", "بکش", "پشت سرت", "خطر", "زود باش", "عجله",
        "تله", "حمله", "کمین", "بزن", "بنداز", "نجات", "کمک", "پلیس", "دشمن"
    )

    private val whisperKeywords = listOf(
        "هیس", "ساکت", "آروم", "آهسته", "یواش", "نشنوه", "قایم", "تاریک", "نفس", "کسی اینجاست", "صدا"
    )

    fun direct(
        rawSubtitle: String,
        defaultGender: VoiceGender,
        autoCharacterVoice: Boolean,
        activeGameTitle: String = "",
        activeProfileId: String = ""
    ): VoiceActingDirection {
        val trimmed = rawSubtitle.trim()
        val match = speakerPrefixRegex.matchEntire(trimmed)
        val rawSpeaker = match?.groupValues?.getOrNull(1)?.trim().orEmpty()
        val spokenBody = match?.groupValues?.getOrNull(2)?.trim().takeIf { !it.isNullOrBlank() } ?: trimmed

        val detectedGender = detectSpeakerGender(rawSpeaker, spokenBody)
        val resolvedGender = if (autoCharacterVoice && detectedGender != null) {
            detectedGender
        } else {
            defaultGender
        }
        val autoSwitched = autoCharacterVoice && detectedGender != null && detectedGender != defaultGender

        val sceneStyle = resolveSceneStyle(spokenBody, activeGameTitle, activeProfileId)
        val (primaryVoice, fallbacks) = selectGeminiVoices(resolvedGender, rawSpeaker, sceneStyle)

        val (speedMult, pitchBias, moodFa) = when (sceneStyle) {
            VoiceSceneStyle.URGENT_COMBAT -> Triple(1.06f, 0.03f, "اکشن و پرشتاب")
            VoiceSceneStyle.SURVIVAL_HORROR -> Triple(0.92f, -0.04f, "ترسناک و پرتنش")
            VoiceSceneStyle.MYSTERY_WHISPER -> Triple(0.90f, -0.05f, "زمزمه و رازآلود")
            VoiceSceneStyle.WESTERN_OUTLAW -> Triple(0.95f, -0.02f, "وسترن سینمایی")
            VoiceSceneStyle.URBAN_STREET -> Triple(1.03f, 0.01f, "محاوره‌ای گیمینگ")
            VoiceSceneStyle.ADVENTURE_EXPLORER -> Triple(1.00f, 0.01f, "ماجراجویی حماسی")
            VoiceSceneStyle.STORYTELLER_DRAMATIC -> Triple(0.98f, 0.0f, "داستانی حرفه‌ای")
        }

        return VoiceActingDirection(
            speakerLabel = rawSpeaker,
            spokenText = spokenBody,
            resolvedGender = resolvedGender,
            genderAutoSwitched = autoSwitched,
            preferredGeminiVoice = primaryVoice,
            fallbackGeminiVoices = fallbacks,
            sceneStyle = sceneStyle,
            emotionMoodFa = buildString {
                if (rawSpeaker.isNotBlank()) {
                    append(rawSpeaker)
                    append(" • ")
                }
                append(moodFa)
            },
            speedMultiplier = speedMult,
            pitchBias = pitchBias
        )
    }

    fun detectSpeakerGender(speakerLabel: String, bodyText: String = ""): VoiceGender? {
        if (speakerLabel.isNotBlank()) {
            val norm = speakerLabel.lowercase()
                .replace('ي', 'ی')
                .replace('ك', 'ک')
                .replace('\u200C', ' ')
                .replace(Regex("\\s+"), " ")
                .trim()
            if (norm in femaleSpeakerKeys || femaleSpeakerKeys.any { key -> key.length >= 3 && norm.contains(key) }) {
                return VoiceGender.FEMALE
            }
            if (norm in maleSpeakerKeys || maleSpeakerKeys.any { key -> key.length >= 3 && norm.contains(key) }) {
                return VoiceGender.MALE
            }
        }
        // Subtle fallback: check self-identifying speaker lines only when unambiguous
        val bodyNorm = bodyText.replace('ي', 'ی').replace('ك', 'ک')
        if (bodyNorm.contains("من لارا") || bodyNorm.contains("من میا") || bodyNorm.contains("من سیدی")) {
            return VoiceGender.FEMALE
        }
        if (bodyNorm.contains("من آرتور") || bodyNorm.contains("من مایکل") || bodyNorm.contains("من ترور") || bodyNorm.contains("من ایتن")) {
            return VoiceGender.MALE
        }
        return null
    }

    private fun resolveSceneStyle(
        text: String,
        activeGameTitle: String,
        activeProfileId: String
    ): VoiceSceneStyle {
        val normText = text.replace('ي', 'ی').replace('ك', 'ک')
        if (whisperKeywords.any { normText.contains(it) }) {
            return VoiceSceneStyle.MYSTERY_WHISPER
        }
        if (normText.contains('!') || urgentKeywords.any { normText.contains(it) }) {
            return VoiceSceneStyle.URGENT_COMBAT
        }

        val gameSig = "$activeGameTitle $activeProfileId".lowercase()
        return when {
            gameSig.contains("resident") || gameSig.contains("re7") || gameSig.contains("re8") || gameSig.contains("biohazard") || gameSig.contains("village") ->
                VoiceSceneStyle.SURVIVAL_HORROR
            gameSig.contains("rdr") || gameSig.contains("red dead") || gameSig.contains("ردد") ->
                VoiceSceneStyle.WESTERN_OUTLAW
            gameSig.contains("gta") || gameSig.contains("جی‌تی‌ای") ->
                VoiceSceneStyle.URBAN_STREET
            gameSig.contains("tomb") || gameSig.contains("تامب") || gameSig.contains("lara") ->
                VoiceSceneStyle.ADVENTURE_EXPLORER
            else -> VoiceSceneStyle.STORYTELLER_DRAMATIC
        }
    }

    private fun selectGeminiVoices(
        gender: VoiceGender,
        speakerLabel: String,
        style: VoiceSceneStyle
    ): Pair<String, List<String>> {
        val spNorm = speakerLabel.lowercase().replace('ي', 'ی').replace('ك', 'ک')
        return if (gender == VoiceGender.FEMALE) {
            when {
                hauntingFemaleSpeakers.any { spNorm.contains(it) } || style == VoiceSceneStyle.SURVIVAL_HORROR || style == VoiceSceneStyle.MYSTERY_WHISPER ->
                    "Leda" to listOf("Aoede", "Kore", "Zephyr")
                style == VoiceSceneStyle.URGENT_COMBAT || style == VoiceSceneStyle.URBAN_STREET ->
                    "Kore" to listOf("Aoede", "Leda", "Zephyr")
                else ->
                    "Aoede" to listOf("Kore", "Leda", "Zephyr")
            }
        } else {
            when {
                grittyMaleSpeakers.any { spNorm.contains(it) } || style == VoiceSceneStyle.URGENT_COMBAT ->
                    "Fenrir" to listOf("Charon", "Orus", "Puck")
                deepMaleSpeakers.any { spNorm.contains(it) } || style == VoiceSceneStyle.WESTERN_OUTLAW ->
                    "Charon" to listOf("Orus", "Fenrir", "Puck")
                style == VoiceSceneStyle.URBAN_STREET ->
                    "Orus" to listOf("Fenrir", "Charon", "Puck")
                else ->
                    "Charon" to listOf("Orus", "Fenrir", "Puck")
            }
        }
    }

    fun buildGeminiDubbingPrompt(direction: VoiceActingDirection, localeTag: String): String {
        val isPersian = localeTag.lowercase().startsWith("fa")
        val genderCue = if (direction.resolvedGender == VoiceGender.FEMALE) {
            "Speak as an expressive adult woman"
        } else {
            "Speak as an expressive adult man"
        }
        val speakerCue = direction.speakerLabel.takeIf { it.isNotBlank() }?.let {
            " portraying the game character '$it' (do NOT say the character's name aloud—only act the dialogue)"
        }.orEmpty()

        return if (isPersian) {
            """
            Act as an elite Iranian cinematic video-game dubbing actor (دوبلور حرفه‌ای بازی و سینما).
            $genderCue$speakerCue in natural, authentic Tehran Iranian Persian.
            Style direction: ${direction.sceneStyle.directorPromptEn}
            Rules:
            - Speak ONLY the Persian dialogue line below—never add explanations, never read labels or punctuation names.
            - Use natural human breathing, real emotional inflection, and smooth Iranian Persian pronunciation (never robotic, flat, or news-anchor style).
            Dialogue: ${direction.spokenText}
            """.trimIndent()
        } else {
            """
            Act as a cinematic video-game voice actor ($genderCue$speakerCue).
            Style direction: ${direction.sceneStyle.directorPromptEn}
            Speak ONLY the dialogue line below naturally with emotional depth.
            Dialogue: ${direction.spokenText}
            """.trimIndent()
        }
    }
}
