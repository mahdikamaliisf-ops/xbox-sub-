package com.example.engine

import android.util.Log
import com.example.model.VoiceGender
import com.google.firebase.Firebase
import com.google.firebase.ai.GenerativeModel
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.GenerativeBackend
import com.google.firebase.ai.type.ThinkingLevel
import com.google.firebase.ai.type.generationConfig
import com.google.firebase.ai.type.thinkingConfig
import com.k2fsa.sherpa.onnx.OfflineTts
import com.k2fsa.sherpa.onnx.OfflineTtsConfig
import com.k2fsa.sherpa.onnx.OfflineTtsModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsVitsModelConfig
import java.io.File
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

enum class SpeechMood(val id: String, val titleFa: String) {
    NEUTRAL("NEUTRAL", "روایت عادی"),
    URGENT_ACTION("URGENT", "هیجانی / نبرد"),
    QUESTION_MYSTERY("QUESTION", "پرسشی / معمایی"),
    DRAMATIC_WHISPER("DRAMATIC", "آرام / احساسی"),
    HEROIC_COMMAND("HEROIC", "حماسی / دستوری"),
    HUD_SHORT("HUD", "کوتاه / رابط کاربری")
}

data class SpeechProsodyPlan(
    val mood: SpeechMood = SpeechMood.NEUTRAL,
    val pitchOffset: Float = 0f,
    val rateMultiplier: Float = 1.0f,
    val enhancedText: String,
    val sourceTag: String = "local"
)

data class LocalTtsStatus(
    val isReady: Boolean = false,
    val hasPersianVoice: Boolean = false,
    val installedPersianVoicesCount: Int = 0,
    val hasDistinctMaleAndFemale: Boolean = false,
    val activeVoiceSummaryFa: String = "موتور عصبی آفلاین فارسی (Sherpa-ONNX) — آماده دانلود بسته صدا"
)

/**
 * Pure Kotlin (<1ms, 0 bytes network) storytelling prosody analyzer.
 * Shapes offline Sherpa-ONNX pitch, speed, and natural Persian breathing pauses
 * so local neural narration sounds expressive rather than flat.
 */
object StoryProsodyAnalyzer {

    private val URGENT_KEYWORDS = listOf(
        "مراقب", "حمله", "فرار", "زود باش", "زود", "خطر", "شلیک", "بکش", "فوراً", "بجنب",
        "انفجار", "دشمن", "کمک", "بپر", "نجات", "آتش", "هشدار", "پشت سرت", "مواظب", "بدو"
    )
    private val DRAMATIC_KEYWORDS = listOf(
        "متاسفم", "متأسفم", "خداحافظ", "آرام", "سکوت", "نگران", "تاریک", "مرگ", "تنها",
        "درد", "گریه", "راز", "مرده", "ببخشید", "غم", "افسوس", "خسته", "پشیمان", "آخرین"
    )
    private val QUESTION_STARTERS = listOf(
        "چرا", "کجا", "چطور", "چگونه", "آیا", "کی", "چه کسی", "چی", "واقعاً", "مگر", "کدام"
    )
    private val HEROIC_KEYWORDS = listOf(
        "بریم", "آماده", "حرکت", "پیش به سوی", "بایست", "تسلیم", "قسم", "قول", "پیروزی",
        "نبرد", "فرمانده", "مأموریت", "ماموریت", "فتح", "ادامه بده"
    )
    private val CONJUNCTION_PAUSE_REGEX = Regex("\\s+(اما|ولی|چون|زیرا|اگرچه|بنابراین|سپس|ناگهان)\\s+")

    /**
     * Short UI/HUD notifications (<= 3 words) never need an online emotion call.
     * Narrative dialogue sentences qualify for the ultra-light ~200-byte online feeling analyzer.
     */
    fun needsOnlineEmotionAnalysis(text: String): Boolean {
        val trimmed = text.trim()
        if (trimmed.length < 18) return false
        val words = trimmed.split(Regex("\\s+")).filter { it.isNotBlank() }
        return words.size >= 4
    }

    fun analyze(text: String): SpeechProsodyPlan {
        val cleaned = text.trim()
        val enhanced = enhanceNaturalPauses(cleaned)
        val words = cleaned.split(Regex("\\s+")).filter { it.isNotBlank() }

        val hasExclamation = cleaned.contains('!')
        val hasQuestion = cleaned.contains('؟') || cleaned.contains('?')
        val hasEllipsis = cleaned.contains("…") || cleaned.contains("...")

        val isUrgent = URGENT_KEYWORDS.any { cleaned.contains(it) } ||
            (hasExclamation && words.size >= 2)
        val isDramatic = DRAMATIC_KEYWORDS.any { cleaned.contains(it) } || hasEllipsis
        val isQuestion = hasQuestion || QUESTION_STARTERS.any { cleaned.startsWith(it) }
        val isHeroic = HEROIC_KEYWORDS.any { cleaned.contains(it) }

        return when {
            words.size <= 3 && !isUrgent && !isDramatic && !isQuestion -> SpeechProsodyPlan(
                mood = SpeechMood.HUD_SHORT,
                pitchOffset = 0.0f,
                rateMultiplier = 1.05f,
                enhancedText = enhanced,
                sourceTag = "local"
            )

            isUrgent -> SpeechProsodyPlan(
                mood = SpeechMood.URGENT_ACTION,
                pitchOffset = 0.06f,
                rateMultiplier = 1.09f,
                enhancedText = enhanced,
                sourceTag = "local"
            )

            isDramatic -> SpeechProsodyPlan(
                mood = SpeechMood.DRAMATIC_WHISPER,
                pitchOffset = -0.06f,
                rateMultiplier = 0.90f,
                enhancedText = enhanced,
                sourceTag = "local"
            )

            isQuestion -> SpeechProsodyPlan(
                mood = SpeechMood.QUESTION_MYSTERY,
                pitchOffset = 0.04f,
                rateMultiplier = 0.97f,
                enhancedText = enhanced,
                sourceTag = "local"
            )

            isHeroic -> SpeechProsodyPlan(
                mood = SpeechMood.HEROIC_COMMAND,
                pitchOffset = -0.03f,
                rateMultiplier = 1.03f,
                enhancedText = enhanced,
                sourceTag = "local"
            )

            else -> SpeechProsodyPlan(
                mood = SpeechMood.NEUTRAL,
                pitchOffset = 0.0f,
                rateMultiplier = 1.0f,
                enhancedText = enhanced,
                sourceTag = "local"
            )
        }
    }

    fun enhanceNaturalPauses(text: String): String {
        if (text.length < 28 || text.contains('،') || text.contains(',')) return text
        return CONJUNCTION_PAUSE_REGEX.replace(text) { m -> "، ${m.groupValues[1]} " }
    }

    /**
     * Parses ultra-compact 1-line server cue (`MOOD|PITCH|RATE`, e.g. `URGENT|+0.08|1.10`)
     * into a safe bounded [SpeechProsodyPlan].
     */
    fun parseCompactOnlineCue(raw: String, originalText: String): SpeechProsodyPlan? {
        val line = raw.lineSequence()
            .map { it.trim().trim('`', '"', '\'') }
            .firstOrNull { it.contains('|') }
            ?: return null

        val parts = line.split('|').map { it.trim() }
        if (parts.size < 3) return null

        val moodToken = parts[0].uppercase(Locale.US)
        val mood = when {
            moodToken.contains("URGENT") || moodToken.contains("ACTION") || moodToken.contains("ANGRY") -> SpeechMood.URGENT_ACTION
            moodToken.contains("DRAMATIC") || moodToken.contains("WHISPER") || moodToken.contains("SAD") -> SpeechMood.DRAMATIC_WHISPER
            moodToken.contains("QUESTION") || moodToken.contains("MYSTERY") -> SpeechMood.QUESTION_MYSTERY
            moodToken.contains("HEROIC") || moodToken.contains("COMMAND") -> SpeechMood.HEROIC_COMMAND
            moodToken.contains("HUD") -> SpeechMood.HUD_SHORT
            else -> SpeechMood.NEUTRAL
        }

        val pitch = parts[1].toFloatOrNull()?.coerceIn(-0.14f, 0.14f) ?: 0f
        val rate = parts[2].toFloatOrNull()?.coerceIn(0.84f, 1.20f) ?: 1.0f
        return SpeechProsodyPlan(
            mood = mood,
            pitchOffset = pitch,
            rateMultiplier = rate,
            enhancedText = enhanceNaturalPauses(originalText.trim()),
            sourceTag = "online_feel"
        )
    }
}

interface EmotionCueFetcher {
    suspend fun fetchProsodyCue(text: String, localeTag: String): SpeechProsodyPlan?
}

/**
 * Ultra-lightweight online feeling/prosody analyzer for Dual Mode (`ONLINE_HYBRID_FEEL`).
 *
 * Instead of downloading 200KB+ audio files per line, it sends only a short text snippet
 * and receives a ~18-byte `MOOD|PITCH|RATE` cue from `gemini-3.5-flash-lite`.
 * Protected by a strict 650ms timeout, LRU cache, and 60s auto-cooldown when offline/no-VPN
 * so speech is never blocked or delayed.
 */
class FirebaseLiteEmotionCueFetcher : EmotionCueFetcher {

    private val model: GenerativeModel? by lazy {
        runCatching {
            val cfg = generationConfig {
                temperature = 0.1f
                maxOutputTokens = 28
                thinkingConfig = thinkingConfig {
                    thinkingLevel = ThinkingLevel.MINIMAL
                }
            }
            Firebase.ai(backend = GenerativeBackend.googleAI())
                .generativeModel(
                    modelName = "gemini-3.5-flash-lite",
                    generationConfig = cfg
                )
        }.getOrNull()
    }

    private val cacheLock = Any()
    private val cache = object : LinkedHashMap<String, SpeechProsodyPlan>(128, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, SpeechProsodyPlan>?): Boolean =
            size > 200
    }
    private val cooldownUntilMs = AtomicLong(0L)

    override suspend fun fetchProsodyCue(text: String, localeTag: String): SpeechProsodyPlan? {
        if (!StoryProsodyAnalyzer.needsOnlineEmotionAnalysis(text)) return null
        val key = "$localeTag|${text.trim()}"
        synchronized(cacheLock) {
            cache[key]?.let { return it }
        }

        val now = System.currentTimeMillis()
        if (now < cooldownUntilMs.get()) {
            return null
        }

        val activeModel = model ?: return null
        val prompt = "Return ONLY one line MOOD|PITCH|RATE for game subtitle emotion. " +
            "MOOD in [NEUTRAL,URGENT,DRAMATIC,QUESTION,HEROIC], PITCH in [-0.12..+0.12], RATE in [0.86..1.16]. " +
            "Text: \"${text.take(160)}\""

        return try {
            val response = withTimeoutOrNull(ONLINE_FEEL_TIMEOUT_MS) {
                activeModel.generateContent(prompt)
            }
            if (response == null) {
                cooldownUntilMs.set(System.currentTimeMillis() + FAILURE_COOLDOWN_MS)
                return null
            }
            val parsed = StoryProsodyAnalyzer.parseCompactOnlineCue(response.text.orEmpty(), text)
            if (parsed != null) {
                synchronized(cacheLock) {
                    cache[key] = parsed
                }
            }
            parsed
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            Log.d(TAG, "Online prosody cue skipped (${t.javaClass.simpleName}); using local prosody")
            cooldownUntilMs.set(System.currentTimeMillis() + FAILURE_COOLDOWN_MS)
            null
        }
    }

    companion object {
        private const val TAG = "LiteEmotionCue"
        private const val ONLINE_FEEL_TIMEOUT_MS = 650L
        private const val FAILURE_COOLDOWN_MS = 60_000L
    }
}

interface LocalTtsBackend {
    val status: StateFlow<LocalTtsStatus>
    fun warmUp()
    fun warmUp(targetGender: VoiceGender?) = warmUp()
    fun refreshInstalledVoices() = Unit
    fun invalidateVoice(gender: VoiceGender) = Unit
    suspend fun speak(
        text: String,
        gender: VoiceGender,
        baseSpeed: Float,
        localeTag: String,
        prosody: SpeechProsodyPlan,
        flushQueue: Boolean
    ): Result<Unit>
    fun stop()
    fun release()
}

/**
 * Thin testable handle around native Sherpa-ONNX [OfflineTts] so production uses the
 * real bundled `libsherpa-onnx-jni.so` + `libonnxruntime.so` + `espeak-ng` C++ runtime,
 * while JVM unit tests can exercise the full extraction -> synthesis -> WAV -> AudioTrack flow.
 */
interface SherpaNativeTtsHandle {
    fun generate(text: String, sid: Int, speed: Float): Pair<FloatArray, Int>
    fun release()
}

fun interface SherpaNativeTtsFactory {
    fun create(files: SherpaVoiceModelFiles): SherpaNativeTtsHandle
}

object DefaultSherpaNativeTtsFactory : SherpaNativeTtsFactory {
    private const val TAG = "SherpaNativeFactory"

    override fun create(files: SherpaVoiceModelFiles): SherpaNativeTtsHandle {
        if (!files.onnxFile.isFile || files.onnxFile.length() < 128L) {
            throw IllegalStateException("فایل مدل صوتی ONNX ناقص است یا وجود ندارد.")
        }
        if (!files.tokensFile.isFile || files.tokensFile.length() < 16L) {
            throw IllegalStateException("فایل tokens.txt بسته صدا ناقص است یا وجود ندارد.")
        }
        val phontab = File(files.espeakDataDir, "phontab")
        if (!files.espeakDataDir.isDirectory || !phontab.isFile || phontab.length() <= 0L) {
            throw IllegalStateException("داده آوایی espeak-ng-data بسته صدا ناقص است؛ بسته را مجدداً دانلود کنید.")
        }

        if (SherpaOnnxArchiveExtractor.isIncompatibleCrashingPack(files)) {
            throw IllegalStateException("مدل صوتی ناسازگار (${files.onnxFile.name}) برای جلوگیری از کرش بومی مسدود شد.")
        }
        if (SherpaOnnxArchiveExtractor.hasNativeCrashSentinel(files)) {
            throw IllegalStateException("بارگذاری قبلی این مدل صوتی باعث کرش بومی شده است؛ بسته باید مجدداً دانلود شود.")
        }
        if (!SherpaOnnxArchiveExtractor.hasValidTokensFormat(files.tokensFile)) {
            throw IllegalStateException("قالب فایل tokens.txt نامعتبر یا آسیب‌دیده است؛ بسته صدا را مجدداً دانلود کنید.")
        }

        val sentinelFile = SherpaOnnxArchiveExtractor.nativeCrashSentinelFile(files.onnxFile)
        runCatching { sentinelFile.writeText(System.currentTimeMillis().toString()) }

        val engine = try {
            val threads = (Runtime.getRuntime().availableProcessors() / 2).coerceIn(2, 4)
            val vitsConfig = OfflineTtsVitsModelConfig(
                model = files.onnxFile.absolutePath,
                lexicon = "",
                tokens = files.tokensFile.absolutePath,
                dataDir = files.espeakDataDir.absolutePath,
                dictDir = "",
                // Slightly calmer VITS stochastic scales yield cleaner, less raspy Persian prosody
                noiseScale = 0.55f,
                noiseScaleW = 0.72f,
                lengthScale = 1.0f
            )
            val modelConfig = OfflineTtsModelConfig(
                vits = vitsConfig,
                numThreads = threads,
                debug = false,
                provider = "cpu"
            )
            val ttsConfig = OfflineTtsConfig(
                model = modelConfig,
                maxNumSentences = 1
            )
            val created = OfflineTts(assetManager = null, config = ttsConfig)
            runCatching { sentinelFile.delete() }
            created
        } catch (t: Throwable) {
            runCatching { sentinelFile.delete() }
            Log.e(TAG, "Failed to initialize native Sherpa-ONNX OfflineTts: ${t.message}", t)
            throw IllegalStateException(
                "خطا در بارگذاری موتور بومی Sherpa-ONNX (${t.javaClass.simpleName}): ${t.message ?: "خطای ناشناخته"}",
                t
            )
        }

        val reportedRate = runCatching { engine.sampleRate() }.getOrDefault(0)
        if (reportedRate <= 0) {
            runCatching { engine.release() }
            throw IllegalStateException("موتور Sherpa-ONNX با نرخ نمونه‌برداری نامعتبر ($reportedRate) راه‌اندازی شد.")
        }

        return object : SherpaNativeTtsHandle {
            override fun generate(text: String, sid: Int, speed: Float): Pair<FloatArray, Int> {
                return try {
                    val audio = engine.generate(text = text, sid = sid, speed = speed)
                    val samples = audio.samples
                    val sr = audio.sampleRate.takeIf { it > 0 } ?: reportedRate
                    samples to sr
                } catch (t: Throwable) {
                    Log.e(TAG, "Native Sherpa-ONNX generate() failed: ${t.message}", t)
                    throw IllegalStateException(
                        "خطای زمان اجرا در تولید صدا توسط Sherpa-ONNX (${t.javaClass.simpleName})",
                        t
                    )
                }
            }

            override fun release() {
                runCatching { engine.release() }
            }
        }
    }
}

/**
 * 100% in-app offline neural Persian TTS backend powered by bundled **Sherpa-ONNX** +
 * downloadable Iranian Persian Piper VITS voice models (`fa_IR-amir-medium` & `fa_IR-ganji_adabi-medium`)
 * enhanced with [VoiceAudioSculptor] for authentic feminine formant synthesis & studio mastering.
 *
 * Completely independent of Android system `TextToSpeech` (which does not support Persian).
 * Hardened against JNI/runtime failures with automatic handle eviction, multi-pass text retries,
 * and alternate installed voice-pack failover so synthesis never crashes the app.
 */
class SherpaOnnxOfflineTtsBackend(
    private val voiceDirProvider: (VoiceGender) -> File,
    private val audioPlayerProvider: () -> AudioPlayerBackend,
    private val scope: CoroutineScope,
    private val nativeFactory: SherpaNativeTtsFactory = DefaultSherpaNativeTtsFactory
) : LocalTtsBackend {

    private val _status = MutableStateFlow(LocalTtsStatus())
    override val status: StateFlow<LocalTtsStatus> = _status.asStateFlow()

    private val engineMutex = Mutex()
    private val synthesisMutex = Mutex()
    private val loadedEngines = ConcurrentHashMap<VoiceGender, Pair<String, SherpaNativeTtsHandle>>()

    private val wavCacheLock = Any()
    private val wavMemoryCache = object : LinkedHashMap<String, ByteArray>(48, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, ByteArray>?): Boolean =
            size > MAX_LOCAL_WAV_CACHE_ENTRIES
    }

    init {
        refreshInstalledVoices()
    }

    private fun resolveIranianModelFiles(gender: VoiceGender): SherpaVoiceModelFiles? {
        val files = SherpaOnnxArchiveExtractor.resolveModelFiles(voiceDirProvider(gender)) ?: return null
        if (SherpaOnnxArchiveExtractor.isDeprecatedNonIranianPack(files)) return null
        if (SherpaOnnxArchiveExtractor.isIncompatibleCrashingPack(files)) return null
        if (SherpaOnnxArchiveExtractor.hasNativeCrashSentinel(files)) return null
        return files
    }

    override fun refreshInstalledVoices() {
        val maleFiles = resolveIranianModelFiles(VoiceGender.MALE)
        val femaleFiles = resolveIranianModelFiles(VoiceGender.FEMALE)
        val installedCount = (if (maleFiles != null) 1 else 0) + (if (femaleFiles != null) 1 else 0)
        val hasAny = installedCount > 0

        val summary = when (installedCount) {
            2 -> "موتور عصبی آفلاین فارسی ایرانی آماده ✓ (صدای مرد امیر + صدای زن ایرانی طنین نصب هستند — بدون اینترنت و VPN)"
            1 -> {
                val installedName = if (maleFiles != null) "بسته فارسی ایرانی (امیر)" else "بسته فارسی ایرانی (گنجی ادبی)"
                "موتور عصبی آفلاین فارسی ایرانی آماده ✓ ($installedName نصب است — پشتیبانی از هر دو صدای مرد و زن با لهجه ایرانی)"
            }
            else -> "موتور عصبی Sherpa-ONNX آماده نصب است؛ برای خوانش آفلاین فارسی ایرانی، یکی از بسته‌های زیر (~۶۳ مگابایت) را دانلود کنید."
        }

        _status.value = LocalTtsStatus(
            isReady = hasAny,
            hasPersianVoice = hasAny,
            installedPersianVoicesCount = installedCount,
            hasDistinctMaleAndFemale = installedCount >= 2,
            activeVoiceSummaryFa = summary
        )
    }

    override fun warmUp() {
        warmUp(targetGender = null)
    }

    override fun warmUp(targetGender: VoiceGender?) {
        refreshInstalledVoices()
        val gender = targetGender ?: return
        scope.launch(Dispatchers.IO) {
            val files = resolveIranianModelFiles(gender) ?: return@launch
            runCatching { getOrLoadEngine(gender, files) }
                .onFailure { err ->
                    Log.w(TAG, "Preload Sherpa-ONNX ${gender.id} skipped: ${err.message}")
                }
        }
    }

    override fun invalidateVoice(gender: VoiceGender) {
        val removed = loadedEngines.remove(gender)
        removed?.second?.release()
        synchronized(wavCacheLock) { wavMemoryCache.clear() }
        refreshInstalledVoices()
    }

    private suspend fun evictEngine(gender: VoiceGender) = engineMutex.withLock {
        val removed = loadedEngines.remove(gender)
        runCatching { removed?.second?.release() }
    }

    private suspend fun getOrLoadEngine(
        gender: VoiceGender,
        files: SherpaVoiceModelFiles
    ): SherpaNativeTtsHandle = engineMutex.withLock {
        val pathKey = files.onnxFile.absolutePath
        loadedEngines[gender]?.let { (cachedPath, cachedHandle) ->
            if (cachedPath == pathKey) return cachedHandle
            runCatching { cachedHandle.release() }
            loadedEngines.remove(gender)
        }
        val created = withContext(Dispatchers.IO) {
            nativeFactory.create(files)
        }
        loadedEngines[gender] = pathKey to created
        created
    }

    override suspend fun speak(
        text: String,
        gender: VoiceGender,
        baseSpeed: Float,
        localeTag: String,
        prosody: SpeechProsodyPlan,
        flushQueue: Boolean
    ): Result<Unit> {
        val alternateGender = if (gender == VoiceGender.MALE) VoiceGender.FEMALE else VoiceGender.MALE
        val candidates = buildList {
            resolveIranianModelFiles(gender)?.let { add(gender to it) }
            resolveIranianModelFiles(alternateGender)?.let { add(alternateGender to it) }
        }
        if (candidates.isEmpty()) {
            refreshInstalledVoices()
            return Result.failure(
                IllegalStateException(
                    "بسته صدای آفلاین فارسی ایرانی هنوز دانلود نشده است. از دکمه «دانلود و فعال‌سازی» در بخش گوینده صوتی، بسته فارسی ایرانی (~۶۳ مگابایت) را دریافت کنید."
                )
            )
        }

        val rawBody = prosody.enhancedText.ifBlank { text }
        val spokenBody = normalizeForEspeakPersian(rawBody)
        if (spokenBody.isEmpty()) return Result.success(Unit)

        val effectiveSpeed = (baseSpeed * prosody.rateMultiplier).coerceIn(0.65f, 1.75f)
        var lastError: Throwable? = null
        var producedWav: ByteArray? = null

        for ((modelGender, modelFiles) in candidates) {
            val isNativeFemaleModel = isNativeFemaleCheckpoint(modelFiles)
            val formantShiftRatio = VoiceAudioSculptor.computeFormantShiftRatio(
                targetGender = gender,
                sourceModelGender = modelGender,
                prosodyPitchOffset = prosody.pitchOffset,
                isNativeFemaleModel = isNativeFemaleModel
            )
            val compensatedGenSpeed = VoiceAudioSculptor.computeCompensatedGenerationSpeed(
                desiredEffectiveSpeed = effectiveSpeed,
                formantShiftRatio = formantShiftRatio
            )

            val speedBucket = "%.2f".format(Locale.US, effectiveSpeed)
            val shiftBucket = "%.2f".format(Locale.US, formantShiftRatio)
            val cacheKey = "${gender.id}|${modelGender.id}|$isNativeFemaleModel|$speedBucket|$shiftBucket|$spokenBody"

            val cached = synchronized(wavCacheLock) { wavMemoryCache[cacheKey] }
            if (cached != null) {
                producedWav = cached
                break
            }

            try {
                val engine = getOrLoadEngine(modelGender, modelFiles)
                val (rawSamples, sampleRate) = synthesisMutex.withLock {
                    withContext(Dispatchers.Default) {
                        generateWithRetries(
                            engine = engine,
                            spokenBody = spokenBody,
                            genSpeed = compensatedGenSpeed
                        )
                    }
                }

                if (!VoiceAudioSculptor.hasAudibleSignal(rawSamples)) {
                    Log.e(
                        TAG,
                        "Sherpa-ONNX returned silent/empty audio (model=${modelFiles.onnxFile.name}, rate=$sampleRate, len=${spokenBody.length})"
                    )
                    evictEngine(modelGender)
                    lastError = IllegalStateException(
                        "موتور صوتی آفلاین خروجی صوتی قابل شنیدن برای این عبارت تولید نکرد."
                    )
                    continue
                }

                val safeRate = sampleRate.coerceIn(16_000, 48_000)
                val sculpted = withContext(Dispatchers.Default) {
                    VoiceAudioSculptor.sculptSamples(
                        rawSamples = rawSamples,
                        sampleRateHz = safeRate,
                        targetGender = gender,
                        formantShiftRatio = formantShiftRatio
                    )
                }

                if (!VoiceAudioSculptor.hasAudibleSignal(sculpted)) {
                    lastError = IllegalStateException("پردازش صوتی خروجی معتبر تولید نکرد.")
                    continue
                }

                val generatedWav = SherpaOnnxArchiveExtractor.floatSamplesToPcm16Wav(sculpted, safeRate)
                synchronized(wavCacheLock) { wavMemoryCache[cacheKey] = generatedWav }
                producedWav = generatedWav
                break
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                Log.e(TAG, "Sherpa-ONNX synthesis error on ${modelGender.id}: ${t.message}", t)
                evictEngine(modelGender)
                lastError = IllegalStateException(
                    "خطا در تولید صدای آفلاین Sherpa-ONNX: ${t.message ?: t.javaClass.simpleName}",
                    t
                )
            }
        }

        val wavBytes = producedWav ?: return Result.failure(
            lastError ?: IllegalStateException("موتور صوتی آفلاین خروجی صوتی برای این عبارت تولید نکرد.")
        )

        return try {
            // Both speed and feminine/masculine formant sculpting are baked cleanly into the PCM waveform,
            // so AudioTrack plays at pure 1.0x speed / 1.0x pitch with zero Android Sonic artifacts.
            audioPlayerProvider().playWav(
                wavBytes = wavBytes,
                speed = 1.0f,
                pitch = 1.0f
            )
            Result.success(Unit)
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            Log.e(TAG, "AudioTrack playback failed: ${t.message}", t)
            Result.failure(
                IllegalStateException("خطا در پخش صدای آفلاین: ${t.message ?: t.javaClass.simpleName}", t)
            )
        }
    }

    private fun generateWithRetries(
        engine: SherpaNativeTtsHandle,
        spokenBody: String,
        genSpeed: Float
    ): Pair<FloatArray, Int> {
        var generated = engine.generate(text = spokenBody, sid = 0, speed = genSpeed)
        if (VoiceAudioSculptor.hasAudibleSignal(generated.first)) {
            return generated
        }

        // Retry 1: Strip ZWNJ & punctuation in case espeak-ng rejected a token sequence
        val simplified = spokenBody
            .replace('\u200c', ' ')
            .replace(Regex("[^\\u0600-\\u06FF\\s]"), " ")
            .replace(Regex("\\s{2,}"), " ")
            .trim()
        if (simplified.isNotEmpty() && simplified != spokenBody) {
            generated = engine.generate(text = simplified, sid = 0, speed = genSpeed)
            if (VoiceAudioSculptor.hasAudibleSignal(generated.first)) {
                return generated
            }
        }

        // Retry 2: Neutral 1.0f VITS speed on simplified Persian text
        val retryText = simplified.ifEmpty { spokenBody }
        if (kotlin.math.abs(genSpeed - 1.0f) > 0.05f) {
            generated = engine.generate(text = retryText, sid = 0, speed = 1.0f)
        }
        return generated
    }

    override fun stop() {
        runCatching { audioPlayerProvider().stopActive() }
    }

    override fun release() {
        stop()
        val handles = loadedEngines.values.toList()
        loadedEngines.clear()
        handles.forEach { (_, handle) -> runCatching { handle.release() } }
        synchronized(wavCacheLock) { wavMemoryCache.clear() }
    }

    companion object {
        private const val TAG = "SherpaOfflineTts"
        private const val MAX_LOCAL_WAV_CACHE_ENTRIES = 48
        private val INVISIBLE_BIDI_REGEX = Regex("[\\u200E\\u200F\\u202A-\\u202E\\u2066-\\u2069\\uFEFF]")
        private val PERSIAN_ESPEAK_PHONETIC_FIXES: List<Pair<String, String>> = listOf(
            "چک‌پوینت" to "چک پوینت",
            "چک پوینت" to "چک پوینت",
            "ایکس‌باکس" to "ایکس باکس",
            "پلی‌استیشن" to "پلی استیشن",
            "بلک‌واتر" to "بلک واتر",
            "لوس سانتوس" to "لوس سانتوس",
            "لیبرتی سیتی" to "لیبرتی سیتی",
            "دد آی" to "دد آی",
            "دیمیتریسکو" to "دی می تری سکو",
            "هایزنبرگ" to "هایزن برگ",
            "پایتیتی" to "پای تیتی",
            "یاماتای" to "یاما تای",
            "آمبرلا" to "آمبرلا",
            "ون در لیند" to "ون در لیند",
            "آربی‌جی" to "آر پی جی",
            "اف‌بی‌آی" to "اف بی آی",
            "اس‌ام‌اس" to "پیامک",
            "…" to "، ",
            "..." to "، ",
            " — " to "، ",
            " - " to "، "
        )

        fun isNativeFemaleCheckpoint(files: SherpaVoiceModelFiles): Boolean {
            if (SherpaOnnxArchiveExtractor.isIncompatibleCrashingPack(files)) return false
            val n = files.onnxFile.name.lowercase(Locale.US)
            return n.contains("female") || n.contains("woman")
        }

        fun normalizeForEspeakPersian(input: String): String {
            var out = input
                .replace(INVISIBLE_BIDI_REGEX, "")
                .replace('ي', 'ی')
                .replace('ى', 'ی')
                .replace('ك', 'ک')
                .replace('ۀ', 'ه')
                .replace('ة', 'ه')
                .replace('أ', 'ا')
                .replace('إ', 'ا')
                .replace('ؤ', 'و')
                .replace('ئ', 'ی')
            for ((src, dst) in PERSIAN_ESPEAK_PHONETIC_FIXES) {
                if (out.contains(src)) {
                    out = out.replace(src, dst)
                }
            }
            return out
                .replace(Regex("\\s{2,}"), " ")
                .trim()
        }
    }
}
