package com.example.engine

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.os.Build
import com.example.model.AppSettingsState
import com.example.model.TargetLanguageOption
import com.example.model.TtsEngineMode
import com.example.model.TtsQueueMode
import com.example.model.VoiceGender
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject

enum class VoicePackStatus(val titleFa: String) {
    MISSING("نصب نشده (نیازمند دانلود)"),
    DOWNLOADING("در حال دانلود..."),
    PAUSED("متوقف‌شده (آماده ادامه)"),
    CORRUPT("فایل ناقص یا خراب (نیازمند دانلود مجدد)"),
    READY("دانلود و فعال شد ✓")
}

data class VoicePackState(
    val gender: VoiceGender,
    val status: VoicePackStatus = VoicePackStatus.MISSING,
    val modelBytes: Long = 0L,
    val configBytes: Long = 0L,
    val downloadProgress: DownloadProgressState = DownloadProgressState(id = "tts_${gender.id.lowercase()}"),
    val messageFa: String = ""
)

data class TtsRuntimeState(
    val activeLocaleTag: String = TargetLanguageOption.PERSIAN.ttsLocaleTag,
    val activeLanguageTitleFa: String = TargetLanguageOption.PERSIAN.titleFa,
    val activeSpeakerName: String = VoiceGender.MALE.speakerName,
    val activeEngineMode: TtsEngineMode = TtsEngineMode.OFFLINE_LOCAL,
    val lastProsodyMoodFa: String = "",
    val isSynthesizing: Boolean = false,
    val isSpeaking: Boolean = false,
    val queuedCount: Int = 0,
    val lastUtteranceId: String = "",
    val lastErrorFa: String = "",
    val lastNoticeIsFallback: Boolean = false,
    val lastNoticeId: Long = 0L
)

sealed class TtsPlaybackResult {
    data class Spoken(
        val spokenText: String,
        val mode: TtsEngineMode = TtsEngineMode.OFFLINE_LOCAL,
        val queuedCount: Int = 0,
        val localeTag: String = "fa-IR",
        val prosodyMoodFa: String = ""
    ) : TtsPlaybackResult()

    data class Skipped(val reasonFa: String) : TtsPlaybackResult()
    data class Failed(val errorFa: String) : TtsPlaybackResult()
}

interface AudioPlayerBackend {
    suspend fun playWav(wavBytes: ByteArray, speed: Float, pitch: Float = 1.0f)

    suspend fun playStream(
        chunks: Flow<SynthesizedAudioChunk>,
        speed: Float,
        onCompleteWav: (ByteArray) -> Unit
    ) {
        val out = ByteArrayOutputStream()
        var sampleRate = SynthesizedAudio.DEFAULT_SAMPLE_RATE_HZ
        chunks.collect { chunk ->
            sampleRate = chunk.sampleRateHz
            out.write(chunk.pcmBytes)
        }
        val pcm = out.toByteArray()
        if (pcm.isNotEmpty()) {
            val wav = PersianTtsManager.wrapPcmAsWav(pcm, sampleRate)
            onCompleteWav(wav)
            playWav(wav, speed)
        }
    }

    fun stopActive()
}

class AndroidWavAudioPlayerBackend(
    private val appContext: Context,
    private val cleanupScope: CoroutineScope
) : AudioPlayerBackend {
    @Volatile
    private var activeAudioTrack: AudioTrack? = null
    @Volatile
    private var activeCompletion: CompletableDeferred<Unit>? = null
    @Volatile
    private var activeFocusRequest: AudioFocusRequest? = null

    private val audioManager: AudioManager?
        get() = runCatching {
            appContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
        }.getOrNull()

    private fun speechAudioAttributes(): AudioAttributes =
        AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
            .build()

    private fun requestTransientFocus() {
        val mgr = audioManager ?: return
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
                    .setAudioAttributes(speechAudioAttributes())
                    .setAcceptsDelayedFocusGain(false)
                    .setWillPauseWhenDucked(false)
                    .build()
                activeFocusRequest = req
                mgr.requestAudioFocus(req)
            } else {
                @Suppress("DEPRECATION")
                mgr.requestAudioFocus(
                    null,
                    AudioManager.STREAM_MUSIC,
                    AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK
                )
            }
        }
    }

    private fun abandonTransientFocus() {
        val mgr = audioManager ?: return
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val req = activeFocusRequest
                activeFocusRequest = null
                if (req != null) {
                    mgr.abandonAudioFocusRequest(req)
                }
            } else {
                @Suppress("DEPRECATION")
                mgr.abandonAudioFocus(null)
            }
        }
    }

    override suspend fun playWav(wavBytes: ByteArray, speed: Float, pitch: Float) {
        val doneSignal = CompletableDeferred<Unit>()
        activeCompletion = doneSignal
        stopTrackOnly()

        val hasRiffHeader = wavBytes.size > 44 &&
            wavBytes[0] == 'R'.code.toByte() &&
            wavBytes[1] == 'I'.code.toByte() &&
            wavBytes[2] == 'F'.code.toByte() &&
            wavBytes[3] == 'F'.code.toByte()

        val sampleRate = if (hasRiffHeader) {
            (wavBytes[24].toInt() and 0xFF) or
                ((wavBytes[25].toInt() and 0xFF) shl 8) or
                ((wavBytes[26].toInt() and 0xFF) shl 16) or
                ((wavBytes[27].toInt() and 0xFF) shl 24)
        } else {
            SynthesizedAudio.DEFAULT_SAMPLE_RATE_HZ
        }.coerceIn(8_000, 48_000)

        val pcmOffset = if (hasRiffHeader) 44 else 0
        val evenPcmLen = (((wavBytes.size - pcmOffset).coerceAtLeast(0)) / 2) * 2
        if (evenPcmLen <= 0) {
            doneSignal.complete(Unit)
            return
        }

        val minBuf = AudioTrack.getMinBufferSize(
            sampleRate,
            AudioFormat.CHANNEL_OUT_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        ).coerceAtLeast(4096)
        val streamBufSize = maxOf(minBuf * 4, 8192)

        val totalFrames = evenPcmLen / 2
        requestTransientFocus()

        val format = AudioFormat.Builder()
            .setSampleRate(sampleRate)
            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
            .build()

        // MODE_STREAM avoids MODE_STATIC buffer limits & OEM fast-track failures when playing in background over games/Bluetooth
        val track = AudioTrack.Builder()
            .setAudioAttributes(speechAudioAttributes())
            .setAudioFormat(format)
            .setBufferSizeInBytes(streamBufSize)
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()

        if (track.state != AudioTrack.STATE_INITIALIZED) {
            runCatching { track.release() }
            abandonTransientFocus()
            throw IllegalStateException("خطا در آماده‌سازی خروجی صوتی دستگاه (AudioTrack).")
        }

        activeAudioTrack = track
        try {
            val clampedSpeed = speed.coerceIn(0.6f, 1.8f)
            val clampedPitch = pitch.coerceIn(0.75f, 1.35f)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M &&
                (kotlin.math.abs(clampedSpeed - 1.0f) > 0.01f || kotlin.math.abs(clampedPitch - 1.0f) > 0.01f)
            ) {
                runCatching {
                    track.playbackParams = track.playbackParams
                        .setSpeed(clampedSpeed)
                        .setPitch(clampedPitch)
                }
            }
            track.play()

            withContext(Dispatchers.IO) {
                var writtenTotal = 0
                val chunkSize = streamBufSize.coerceAtMost(16_384)
                while (writtenTotal < evenPcmLen && !doneSignal.isCompleted) {
                    val toWrite = minOf(chunkSize, evenPcmLen - writtenTotal)
                    val written = track.write(
                        wavBytes,
                        pcmOffset + writtenTotal,
                        toWrite,
                        AudioTrack.WRITE_BLOCKING
                    )
                    if (written <= 0) break
                    writtenTotal += written
                }
            }

            val playedFrames = runCatching { track.playbackHeadPosition.coerceAtLeast(0) }.getOrDefault(0)
            val remainingFrames = (totalFrames - playedFrames).coerceAtLeast(0)
            if (remainingFrames > 0 && !doneSignal.isCompleted) {
                val remainingMs = (((remainingFrames.toLong() * 1000L) / sampleRate) / clampedSpeed)
                    .toLong()
                    .coerceIn(60L, 45_000L)
                awaitTrackDrain(track, totalFrames, remainingMs + 250L, doneSignal)
            }
        } finally {
            if (activeCompletion === doneSignal) activeCompletion = null
            if (activeAudioTrack === track) {
                stopTrackOnly()
            } else {
                releaseTrackAsync(track)
            }
            abandonTransientFocus()
        }
    }

    override suspend fun playStream(
        chunks: Flow<SynthesizedAudioChunk>,
        speed: Float,
        onCompleteWav: (ByteArray) -> Unit
    ) {
        val doneSignal = CompletableDeferred<Unit>()
        activeCompletion = doneSignal
        stopTrackOnly()

        var track: AudioTrack? = null
        var sampleRate = SynthesizedAudio.DEFAULT_SAMPLE_RATE_HZ
        val clampedSpeed = speed.coerceIn(0.6f, 1.8f)
        val pcmBuffer = ByteArrayOutputStream()
        var totalFramesWritten = 0
        var isFirstChunk = true
        var requestedFocus = false

        try {
            chunks.collect { chunk ->
                if (doneSignal.isCompleted) return@collect
                var raw = chunk.pcmBytes
                if (isFirstChunk &&
                    raw.size > 44 &&
                    raw[0] == 'R'.code.toByte() &&
                    raw[1] == 'I'.code.toByte() &&
                    raw[2] == 'F'.code.toByte() &&
                    raw[3] == 'F'.code.toByte()
                ) {
                    sampleRate = ((raw[24].toInt() and 0xFF) or
                        ((raw[25].toInt() and 0xFF) shl 8) or
                        ((raw[26].toInt() and 0xFF) shl 16) or
                        ((raw[27].toInt() and 0xFF) shl 24)).coerceIn(8_000, 48_000)
                    raw = raw.copyOfRange(44, raw.size)
                } else if (isFirstChunk) {
                    sampleRate = chunk.sampleRateHz.coerceIn(8_000, 48_000)
                }
                isFirstChunk = false

                val evenLen = (raw.size / 2) * 2
                if (evenLen <= 0) return@collect

                if (track == null) {
                    requestTransientFocus()
                    requestedFocus = true
                    val minBuf = AudioTrack.getMinBufferSize(
                        sampleRate,
                        AudioFormat.CHANNEL_OUT_MONO,
                        AudioFormat.ENCODING_PCM_16BIT
                    ).coerceAtLeast(2048)
                    val trackBuilder = AudioTrack.Builder()
                        .setAudioAttributes(speechAudioAttributes())
                        .setAudioFormat(
                            AudioFormat.Builder()
                                .setSampleRate(sampleRate)
                                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                                .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                                .build()
                        )
                        .setBufferSizeInBytes(minBuf)
                        .setTransferMode(AudioTrack.MODE_STREAM)
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                        trackBuilder.setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY)
                    }
                    track = trackBuilder.build().also { created ->
                        activeAudioTrack = created
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                            runCatching {
                                created.playbackParams = created.playbackParams.setSpeed(clampedSpeed)
                            }
                        }
                        created.play()
                    }
                }

                pcmBuffer.write(raw, 0, evenLen)
                totalFramesWritten += evenLen / 2
                withContext(Dispatchers.IO) {
                    var offset = 0
                    val active = track ?: return@withContext
                    while (offset < evenLen && !doneSignal.isCompleted) {
                        val written = active.write(raw, offset, evenLen - offset, AudioTrack.WRITE_BLOCKING)
                        if (written <= 0) break
                        offset += written
                    }
                }
            }

            val allPcm = pcmBuffer.toByteArray()
            if (allPcm.isNotEmpty()) {
                onCompleteWav(PersianTtsManager.wrapPcmAsWav(allPcm, sampleRate))
            }

            val active = track
            if (active != null && totalFramesWritten > 0 && !doneSignal.isCompleted) {
                val playedFrames = runCatching { active.playbackHeadPosition.coerceAtLeast(0) }.getOrDefault(0)
                val remainingFrames = (totalFramesWritten - playedFrames).coerceAtLeast(0)
                if (remainingFrames > 0) {
                    val remainingMs = (((remainingFrames.toLong() * 1000L) / sampleRate) / clampedSpeed)
                        .toLong()
                        .coerceIn(40L, 20_000L)
                    awaitTrackDrain(active, totalFramesWritten, remainingMs + 120L, doneSignal)
                }
            }
        } finally {
            if (activeCompletion === doneSignal) activeCompletion = null
            if (activeAudioTrack === track) {
                stopTrackOnly()
            } else if (track != null) {
                releaseTrackAsync(track)
            }
            if (requestedFocus) {
                abandonTransientFocus()
            }
        }
    }

    private suspend fun awaitTrackDrain(
        track: AudioTrack,
        targetFrames: Int,
        maxWaitMs: Long,
        doneSignal: CompletableDeferred<Unit>
    ) {
        val deadline = System.currentTimeMillis() + maxWaitMs
        while (!doneSignal.isCompleted) {
            val head = runCatching { track.playbackHeadPosition }.getOrDefault(targetFrames)
            if (head >= targetFrames) break
            val leftMs = deadline - System.currentTimeMillis()
            if (leftMs <= 0L) break
            withTimeoutOrNull(minOf(30L, leftMs)) {
                doneSignal.await()
            }
        }
    }

    override fun stopActive() {
        activeCompletion?.complete(Unit)
        activeCompletion = null
        stopTrackOnly()
        abandonTransientFocus()
    }

    private fun stopTrackOnly() {
        val track = activeAudioTrack
        activeAudioTrack = null
        if (track != null) {
            releaseTrackAsync(track)
        }
    }

    private fun releaseTrackAsync(track: AudioTrack) {
        cleanupScope.launch(Dispatchers.IO) {
            runCatching { track.pause() }
            runCatching { track.flush() }
            runCatching { track.stop() }
            runCatching { track.release() }
        }
    }
}

class PersianTtsManager(
    context: Context,
    private val downloader: ResumableDownloadManager = ResumableDownloadManager(),
    private val synthesizer: StoryVoiceSynthesizer = FirebaseStoryVoiceSynthesizer(),
    localBackend: LocalTtsBackend? = null,
    private val emotionCueFetcher: EmotionCueFetcher = FirebaseLiteEmotionCueFetcher(),
    audioPlayerBackendFactory: ((CoroutineScope) -> AudioPlayerBackend)? = null
) {
    private val appContext = context.applicationContext
    private val baseDir = File(appContext.filesDir, "tts")
    private val ttsAudioCacheDir = File(appContext.cacheDir, "tts_story_cache")

    private val _malePackState = MutableStateFlow(VoicePackState(VoiceGender.MALE))
    val malePackState: StateFlow<VoicePackState> = _malePackState.asStateFlow()

    private val _femalePackState = MutableStateFlow(VoicePackState(VoiceGender.FEMALE))
    val femalePackState: StateFlow<VoicePackState> = _femalePackState.asStateFlow()

    private val _runtimeState = MutableStateFlow(TtsRuntimeState())
    val runtimeState: StateFlow<TtsRuntimeState> = _runtimeState.asStateFlow()

    private val playbackScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val audioPlayer: AudioPlayerBackend =
        audioPlayerBackendFactory?.invoke(playbackScope)
            ?: AndroidWavAudioPlayerBackend(appContext, playbackScope)

    private val localBackend: LocalTtsBackend = localBackend
        ?: SherpaOnnxOfflineTtsBackend(
            voiceDirProvider = { genderDir(it) },
            audioPlayerProvider = { audioPlayer },
            scope = playbackScope
        )

    val localTtsStatus: StateFlow<LocalTtsStatus> = this.localBackend.status
    private val queueMutex = Mutex()
    private val memoryCacheLock = Any()
    private val memoryWavCache = object : LinkedHashMap<String, ByteArray>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, ByteArray>?): Boolean =
            size > MAX_MEMORY_WAV_CACHE_ENTRIES
    }

    private sealed class QueuedStoryItem {
        abstract val id: String
        abstract val text: String
        abstract val localeTag: String
        abstract val speakerName: String
        abstract val speed: Float

        data class CachedWav(
            override val id: String,
            override val text: String,
            override val localeTag: String,
            override val speakerName: String,
            override val speed: Float,
            val wavBytes: ByteArray
        ) : QueuedStoryItem()

        data class LiveStream(
            override val id: String,
            override val text: String,
            override val localeTag: String,
            override val speakerName: String,
            override val speed: Float,
            val chunks: Flow<SynthesizedAudioChunk>,
            val cacheKey: String,
            val cacheFile: File,
            val onCacheSaved: () -> Unit
        ) : QueuedStoryItem()

        data class LocalSpeech(
            override val id: String,
            override val text: String,
            override val localeTag: String,
            override val speakerName: String,
            override val speed: Float,
            val gender: VoiceGender,
            val fallbackProsody: SpeechProsodyPlan,
            val onlineProsodyDeferred: CompletableDeferred<SpeechProsodyPlan?>? = null,
            val flushHardwareQueue: Boolean = false
        ) : QueuedStoryItem()
    }

    private val playbackQueue = ArrayDeque<QueuedStoryItem>()
    private val pendingQueueCount = AtomicInteger(0)
    private val activeProducerJobs = ConcurrentHashMap<String, Job>()
    private val inFlightWavCache = ConcurrentHashMap<String, CompletableDeferred<ByteArray?>>()
    private val noticeCounter = java.util.concurrent.atomic.AtomicLong(0L)
    private var queueWorkerJob: Job? = null

    @Volatile
    private var lastSpokenSanitized: String = ""
    @Volatile
    private var lastSpokenNormalized: String = ""
    @Volatile
    private var lastSpokenLocaleTag: String = ""
    private val recentSpokenTimes = ConcurrentHashMap<String, Long>()
    private val recentSentenceTimes = ConcurrentHashMap<String, Long>()

    init {
        refreshPackState(VoiceGender.MALE)
        refreshPackState(VoiceGender.FEMALE)
    }

    fun dismissTtsError() {
        _runtimeState.update {
            it.copy(
                lastErrorFa = "",
                lastNoticeIsFallback = false
            )
        }
    }

    private fun publishUiNotice(messageFa: String, isFallbackInfo: Boolean) {
        _runtimeState.update {
            it.copy(
                lastErrorFa = messageFa,
                lastNoticeIsFallback = isFallbackInfo,
                lastNoticeId = noticeCounter.incrementAndGet()
            )
        }
    }

    fun warmUp(gender: VoiceGender, mode: TtsEngineMode = TtsEngineMode.OFFLINE_LOCAL) {
        localBackend.warmUp()
        if (mode == TtsEngineMode.STORY_VOICE_AI) {
            playbackScope.launch(Dispatchers.IO) {
                synthesizer.warmUp(gender)
            }
        }
    }

    fun genderDir(gender: VoiceGender): File =
        File(baseDir, if (gender == VoiceGender.MALE) "fa_male" else "fa_female")

    fun archiveFile(gender: VoiceGender): File =
        File(baseDir, if (gender == VoiceGender.MALE) "fa_male.tar.bz2" else "fa_female.tar.bz2")

    fun refreshPackState(gender: VoiceGender): VoicePackState {
        val dir = genderDir(gender)
        val archive = archiveFile(gender)
        val partialBytes = downloader.getPartialBytes(archive)
        val resolvedFiles = SherpaOnnxArchiveExtractor.resolveModelFiles(dir)

        val state = when {
            resolvedFiles != null && SherpaOnnxArchiveExtractor.isDeprecatedNonIranianPack(resolvedFiles) -> {
                VoicePackState(
                    gender = gender,
                    status = VoicePackStatus.CORRUPT,
                    modelBytes = resolvedFiles.onnxFile.length(),
                    configBytes = resolvedFiles.tokensFile.length(),
                    messageFa = "بسته قبلی دارای لهجه غیرایرانی بود؛ برای صدای فارسی ایرانی خالص، روی «دانلود مجدد» بزنید."
                )
            }

            resolvedFiles != null -> {
                val total = resolvedFiles.totalModelBytes
                VoicePackState(
                    gender = gender,
                    status = VoicePackStatus.READY,
                    modelBytes = resolvedFiles.onnxFile.length(),
                    configBytes = resolvedFiles.tokensFile.length(),
                    downloadProgress = DownloadProgressState(
                        id = "tts_${gender.id.lowercase()}",
                        status = DownloadStatus.COMPLETED,
                        downloadedBytes = total,
                        totalBytes = total,
                        progressPercent = 100
                    ),
                    messageFa = "بسته صدای آفلاین فارسی ایرانی ${gender.titleFa} (${gender.speakerName}) نصب و آماده پخش است ✓"
                )
            }

            partialBytes > 0L -> {
                VoicePackState(
                    gender = gender,
                    status = VoicePackStatus.PAUSED,
                    downloadProgress = DownloadProgressState(
                        id = "tts_${gender.id.lowercase()}",
                        status = DownloadStatus.PAUSED,
                        downloadedBytes = partialBytes
                    ),
                    messageFa = "دانلود نیمه‌کاره ذخیره شده (${partialBytes / (1024 * 1024)} مگابایت) — آماده ادامه."
                )
            }

            dir.exists() && (dir.listFiles()?.isNotEmpty() == true) -> {
                VoicePackState(
                    gender = gender,
                    status = VoicePackStatus.CORRUPT,
                    messageFa = "فایل‌های بسته صدا ناقص هستند (نیازمند مدل onnx، tokens.txt و espeak-ng-data)؛ دوباره دانلود کنید."
                )
            }

            else -> {
                VoicePackState(
                    gender = gender,
                    status = VoicePackStatus.MISSING,
                    messageFa = "بسته صدای آفلاین ${gender.titleFa} (~${gender.approxSizeMb} مگابایت) هنوز دانلود نشده است."
                )
            }
        }

        if (gender == VoiceGender.MALE) _malePackState.value = state else _femalePackState.value = state
        localBackend.refreshInstalledVoices()
        return state
    }

    suspend fun downloadVoicePack(
        gender: VoiceGender,
        serverBaseOrDirectUrl: String = AppSettingsState.DEFAULT_VOICE_SERVER_URL
    ): Result<VoicePackState> {
        val candidateUrls = resolveArchiveDownloadUrls(gender, serverBaseOrDirectUrl)

        val updateFlow = { progress: DownloadProgressState, customMsg: String? ->
            val current = if (gender == VoiceGender.MALE) _malePackState.value else _femalePackState.value
            val nextStatus = when (progress.status) {
                DownloadStatus.DOWNLOADING -> VoicePackStatus.DOWNLOADING
                DownloadStatus.PAUSED -> VoicePackStatus.PAUSED
                DownloadStatus.CORRUPT -> VoicePackStatus.CORRUPT
                else -> current.status
            }
            val updated = current.copy(
                status = nextStatus,
                downloadProgress = progress,
                messageFa = customMsg ?: progress.errorMessage ?: "در حال دانلود بسته صدای آفلاین ${gender.titleFa}..."
            )
            if (gender == VoiceGender.MALE) _malePackState.value = updated else _femalePackState.value = updated
        }

        val archive = archiveFile(gender)
        var lastFailure: Throwable = IllegalStateException("خطا در دانلود بسته صدای ${gender.titleFa}")

        for (archiveUrl in candidateUrls) {
            val dlRes = downloader.downloadWithResume(
                id = "tts_${gender.id.lowercase()}",
                url = archiveUrl,
                targetFile = archive,
                minExpectedBytes = 1024L,
                onProgress = { prog -> updateFlow(prog, null) }
            )
            if (dlRes.isFailure) {
                lastFailure = dlRes.exceptionOrNull() ?: IllegalStateException("خطا در دانلود آرشیو صدای آفلاین")
                continue
            }

            updateFlow(
                DownloadProgressState(
                    id = "tts_${gender.id.lowercase()}",
                    status = DownloadStatus.DOWNLOADING,
                    downloadedBytes = archive.length(),
                    totalBytes = archive.length(),
                    progressPercent = 99
                ),
                "دانلود کامل شد؛ در حال استخراج و آماده‌سازی موتور عصبی فارسی..."
            )

            val extractRes = withContext(Dispatchers.IO) {
                SherpaOnnxArchiveExtractor.extractTarBz2(archive, genderDir(gender))
            }
            if (extractRes.isSuccess) {
                runCatching { archive.delete() }
                if (gender == VoiceGender.FEMALE) {
                    updateFlow(
                        DownloadProgressState(
                            id = "tts_female",
                            status = DownloadStatus.DOWNLOADING,
                            downloadedBytes = 0L,
                            totalBytes = 0L,
                            progressPercent = 99
                        ),
                        "در حال بررسی ارتقا به صدای واقعی زن ایرانی (Mana-Persian-Piper)..."
                    )
                    withContext(Dispatchers.IO) {
                        tryUpgradeToNativeFemaleManaModel(genderDir(gender))
                    }
                }
                localBackend.invalidateVoice(gender)
                val readyState = refreshPackState(gender)
                localBackend.warmUp()
                return Result.success(readyState)
            } else {
                runCatching { archive.delete() }
                lastFailure = extractRes.exceptionOrNull() ?: IllegalStateException("خطا در استخراج بسته صدا")
            }
        }

        val errMsg = lastFailure.message ?: "خطا در دانلود بسته صدای ${gender.titleFa}"
        val refreshed = refreshPackState(gender).copy(
            status = if (downloader.getPartialBytes(archive) > 0L) VoicePackStatus.PAUSED else VoicePackStatus.MISSING,
            messageFa = errMsg
        )
        if (gender == VoiceGender.MALE) _malePackState.value = refreshed else _femalePackState.value = refreshed
        return Result.failure(lastFailure)
    }

    private suspend fun tryUpgradeToNativeFemaleManaModel(femaleDir: File): Boolean {
        val currentFiles = SherpaOnnxArchiveExtractor.resolveModelFiles(femaleDir) ?: return false
        if (SherpaOnnxOfflineTtsBackend.isNativeFemaleCheckpoint(currentFiles)) return true
        val modelRoot = currentFiles.onnxFile.parentFile ?: return false
        val tempOnnx = File(modelRoot, "fa_IR-mana-medium.onnx.tmp")
        val tempJson = File(modelRoot, "fa_IR-mana-medium.onnx.json.tmp")
        return try {
            val jsonRes = downloader.downloadWithResume(
                id = "tts_female_mana_json",
                url = MANA_FEMALE_JSON_URL,
                targetFile = tempJson,
                minExpectedBytes = 256L,
                onProgress = { _ -> }
            )
            if (jsonRes.isFailure || ResumableDownloadManager.looksLikeHtmlError(tempJson)) {
                return false
            }
            val generatedTokens = buildTokensTxtFromPiperJson(tempJson.readText(Charsets.UTF_8))
                ?: return false

            val onnxRes = downloader.downloadWithResume(
                id = "tts_female_mana_onnx",
                url = MANA_FEMALE_ONNX_URL,
                targetFile = tempOnnx,
                minExpectedBytes = 5L * 1024L * 1024L,
                onProgress = { _ -> }
            )
            if (onnxRes.isFailure || ResumableDownloadManager.looksLikeHtmlError(tempOnnx)) {
                return false
            }

            // Atomically replace the fallback male checkpoint inside fa_female/ with genuine Iranian female Mana ONNX
            val finalOnnx = File(modelRoot, "fa_IR-mana-medium.onnx")
            val finalTokens = File(modelRoot, "tokens.txt")
            if (currentFiles.onnxFile.canonicalPath != finalOnnx.canonicalPath) {
                runCatching { currentFiles.onnxFile.delete() }
            }
            if (finalOnnx.exists()) finalOnnx.delete()
            if (!tempOnnx.renameTo(finalOnnx)) {
                tempOnnx.copyTo(finalOnnx, overwrite = true)
            }
            finalTokens.writeText(generatedTokens, Charsets.UTF_8)
            true
        } catch (_: Throwable) {
            false
        } finally {
            runCatching { tempOnnx.delete() }
            runCatching { tempJson.delete() }
        }
    }

    private fun buildTokensTxtFromPiperJson(rawJson: String): String? {
        return runCatching {
            val root = org.json.JSONObject(rawJson)
            val map = root.optJSONObject("phoneme_id_map") ?: return null
            val entries = mutableListOf<Pair<String, Int>>()
            val keys = map.keys()
            while (keys.hasNext()) {
                val symbol = keys.next()
                val arr = map.optJSONArray(symbol) ?: continue
                if (arr.length() > 0) {
                    entries.add(symbol to arr.optInt(0, -1))
                }
            }
            val valid = entries.filter { it.second >= 0 }.sortedBy { it.second }
            if (valid.size < 20) return null
            valid.joinToString("\n") { (sym, id) -> "$sym $id" }
        }.getOrNull()
    }

    fun deleteVoicePack(gender: VoiceGender) {
        downloader.clearDownload(archiveFile(gender))
        runCatching { genderDir(gender).deleteRecursively() }
        localBackend.invalidateVoice(gender)
        refreshPackState(gender)
    }

    fun resetLastSpokenTracking() {
        lastSpokenSanitized = ""
        lastSpokenNormalized = ""
        lastSpokenLocaleTag = ""
        recentSpokenTimes.clear()
        recentSentenceTimes.clear()
    }

    private fun recordSpokenUtterance(
        sanitized: String,
        normalized: String,
        localeTag: String,
        dedupKey: String,
        nowMs: Long
    ) {
        lastSpokenSanitized = sanitized
        lastSpokenNormalized = normalized
        lastSpokenLocaleTag = localeTag
        recentSpokenTimes[dedupKey] = nowMs

        // Record individual sentences & short callouts so back-to-back repeated words/sentences
        // (e.g. "آهای!" or "بنگ" repeating across consecutive frames) are spoken only once.
        val sentences = TtsTextCleanup.splitSentences(sanitized)
        for (sentence in sentences) {
            val normSentence = TtsTextCleanup.normalizeForSpeechDedup(sentence)
            if (normSentence.isNotEmpty()) {
                recentSentenceTimes["$localeTag|$normSentence"] = nowMs
            }
        }
        val words = normalized.split(' ').filter { it.isNotBlank() }
        if (words.size in 1..2) {
            recentSentenceTimes["$localeTag|$normalized"] = nowMs
        }

        if (recentSpokenTimes.size > 48) {
            val cutoff = nowMs - SPEECH_DEDUP_WINDOW_MS
            recentSpokenTimes.entries.removeIf { it.value < cutoff }
        }
        if (recentSentenceTimes.size > 64) {
            val cutoff = nowMs - SPEECH_DEDUP_WINDOW_MS
            recentSentenceTimes.entries.removeIf { it.value < cutoff }
        }
    }

    private suspend fun isAlreadyPendingInQueue(normalizedText: String, localeTag: String): Boolean {
        return queueMutex.withLock {
            playbackQueue.any { item ->
                item.localeTag == localeTag &&
                    TtsTextCleanup.normalizeForSpeechDedup(item.text) == normalizedText
            }
        }
    }

    suspend fun speakSubtitle(
        text: String,
        settings: AppSettingsState,
        forceSpeak: Boolean = false,
        queueModeOverride: TtsQueueMode? = null
    ): TtsPlaybackResult {
        val targetLangOption = TargetLanguageOption.fromValue(settings.targetLanguage)
        val persianOnly = (targetLangOption == TargetLanguageOption.PERSIAN)

        // Direct character voice acting BEFORE sanitizing: strips speaker prefix ("آرتور:", "لارا:")
        // and automatically selects Male/Female voice & dramatic style for the speaker!
        val actingDirection = SpeakerVoiceDirector.direct(
            rawSubtitle = text,
            defaultGender = settings.voiceGender,
            autoCharacterVoice = settings.autoCharacterVoiceEnabled,
            activeGameTitle = settings.currentGameTitle,
            activeProfileId = settings.activeGameProfileId
        )
        val effectiveGender = actingDirection.resolvedGender
        val effectiveSettings = if (effectiveGender != settings.voiceGender) {
            settings.copy(voiceGender = effectiveGender)
        } else {
            settings
        }

        var sanitized = TtsTextCleanup.sanitizeForSpeech(actingDirection.spokenText, persianOnly = persianOnly)
        if (sanitized.isEmpty()) {
            return TtsPlaybackResult.Skipped("متن فارسی قابل خواندنی پس از پاکسازی علائم اضافی باقی نماند.")
        }

        val localeTag = targetLangOption.ttsLocaleTag
        var normalizedFull = TtsTextCleanup.normalizeForSpeechDedup(sanitized)
        val nowMs = System.currentTimeMillis()
        if (!forceSpeak) {
            val exactRepeat = (sanitized == lastSpokenSanitized || normalizedFull == lastSpokenNormalized) &&
                localeTag == lastSpokenLocaleTag
            val initialDedupKey = "$localeTag|${effectiveGender.id}|$normalizedFull"
            val recentRepeat = recentSpokenTimes[initialDedupKey]?.let {
                (nowMs - it) in 0L until SPEECH_DEDUP_WINDOW_MS
            } == true
            val recentSentenceMatch = recentSentenceTimes["$localeTag|$normalizedFull"]?.let {
                (nowMs - it) in 0L until SHORT_CALLOUT_DEDUP_WINDOW_MS
            } == true

            if (exactRepeat || recentRepeat || recentSentenceMatch) {
                return TtsPlaybackResult.Skipped("جمله یا کلمه تکراری است؛ یک بار خوانده شد.")
            }

            if (isAlreadyPendingInQueue(normalizedFull, localeTag)) {
                return TtsPlaybackResult.Skipped("این عبارت هم‌اکنون در صف پخش است؛ از تکرار جلوگیری شد.")
            }

            // Filter out any individual sentences inside a multi-sentence block that were already spoken recently
            val sentences = TtsTextCleanup.splitSentences(sanitized)
            if (sentences.size > 1) {
                val freshSentences = sentences.filter { seg ->
                    val segNorm = TtsTextCleanup.normalizeForSpeechDedup(seg)
                    if (segNorm.isEmpty()) return@filter false
                    val spokenAt = recentSentenceTimes["$localeTag|$segNorm"]
                    spokenAt == null || (nowMs - spokenAt) >= SHORT_CALLOUT_DEDUP_WINDOW_MS
                }
                if (freshSentences.isEmpty()) {
                    return TtsPlaybackResult.Skipped("جملات تکراری فیلتر شدند؛ یک بار خوانده شده‌اند.")
                }
                sanitized = freshSentences.joinToString(" ").trim()
                normalizedFull = TtsTextCleanup.normalizeForSpeechDedup(sanitized)
            }
        }

        val dedupKey = "$localeTag|${effectiveGender.id}|$normalizedFull"
        val effectiveQueueMode = queueModeOverride ?: settings.ttsQueueMode
        val chunks = TtsTextCleanup.splitTextForSpeech(sanitized, maxChunkLength = 240)
        if (chunks.isEmpty()) {
            return TtsPlaybackResult.Skipped("متن قابل خواندنی وجود ندارد.")
        }

        if (effectiveQueueMode == TtsQueueMode.QUEUE_FLUSH) {
            cancelPendingStreamsAndFlushQueue()
        }

        // Route OFFLINE_LOCAL and ONLINE_HYBRID_FEEL through the fast local Sherpa-ONNX engine
        if (effectiveSettings.ttsEngineMode == TtsEngineMode.OFFLINE_LOCAL ||
            effectiveSettings.ttsEngineMode == TtsEngineMode.ONLINE_HYBRID_FEEL
        ) {
            return speakViaLocalEngine(
                sanitized = sanitized,
                normalizedFull = normalizedFull,
                chunks = chunks,
                targetLangOption = targetLangOption,
                settings = effectiveSettings,
                actingDirection = actingDirection,
                effectiveQueueMode = effectiveQueueMode,
                dedupKey = dedupKey,
                nowMs = nowMs,
                useOnlineEmotionCue = (effectiveSettings.ttsEngineMode == TtsEngineMode.ONLINE_HYBRID_FEEL),
                forceSpeak = forceSpeak
            )
        }

        val activeSpeakerDisplay = if (actingDirection.speakerLabel.isNotBlank()) {
            "${actingDirection.speakerLabel} (${effectiveGender.titleFa})"
        } else {
            effectiveGender.speakerName
        }

        _runtimeState.value = _runtimeState.value.copy(
            isSynthesizing = true,
            activeLocaleTag = targetLangOption.ttsLocaleTag,
            activeLanguageTitleFa = targetLangOption.titleFa,
            activeSpeakerName = activeSpeakerDisplay,
            activeEngineMode = TtsEngineMode.STORY_VOICE_AI,
            lastProsodyMoodFa = "${actingDirection.emotionMoodFa} • دوبله ابری",
            lastErrorFa = "",
            lastNoticeIsFallback = false
        )

        return try {
            val speedBucket = "%.1f".format(Locale.US, effectiveSettings.ttsSpeechSpeed.coerceIn(0.6f, 1.8f))
            val isQueueBusy = effectiveQueueMode == TtsQueueMode.QUEUE_ADD &&
                queueWorkerJob?.isActive == true &&
                (_runtimeState.value.isSpeaking || pendingQueueCount.get() > 0)

            // Phase 1: Spawn all uncached chunk stream producers in parallel immediately for pipelined prefetch!
            data class PreparedChunk(
                val itemId: String,
                val chunkText: String,
                val cacheKey: String,
                val cacheFile: File,
                val cachedWav: ByteArray?,
                val channel: Channel<Result<SynthesizedAudioChunk>>?
            )

            val prepared = chunks.map { chunkText ->
                val itemId = UUID.randomUUID().toString()
                val cacheKey = hashKey(
                    "${effectiveGender.id}|${actingDirection.preferredGeminiVoice}|${actingDirection.sceneStyle.id}|$speedBucket|${targetLangOption.ttsLocaleTag}|$chunkText"
                )
                val cachedWavFile = File(ttsAudioCacheDir, "$cacheKey.wav")
                var existingWav = readCachedWav(cacheKey, cachedWavFile)
                if (existingWav == null) {
                    val inflight = inFlightWavCache[cacheKey]
                    if (inflight != null) {
                        existingWav = withTimeoutOrNull(2500L) { inflight.await() }
                    }
                }
                if (existingWav != null) {
                    PreparedChunk(itemId, chunkText, cacheKey, cachedWavFile, existingWav, null)
                } else {
                    val channel = Channel<Result<SynthesizedAudioChunk>>(Channel.UNLIMITED)
                    val inflightDeferred = CompletableDeferred<ByteArray?>()
                    inFlightWavCache[cacheKey] = inflightDeferred
                    val chunkDirection = actingDirection.copy(spokenText = chunkText)
                    val producerJob = playbackScope.launch(Dispatchers.IO) {
                        val pcmAccumulator = ByteArrayOutputStream()
                        var accSampleRate = SynthesizedAudio.DEFAULT_SAMPLE_RATE_HZ
                        var completedCleanly = false
                        try {
                            synthesizer.streamStorySpeech(
                                text = chunkText,
                                gender = effectiveGender,
                                speed = effectiveSettings.ttsSpeechSpeed,
                                localeTag = targetLangOption.ttsLocaleTag,
                                actingDirection = chunkDirection
                            ).collect { audioChunk ->
                                accSampleRate = audioChunk.sampleRateHz
                                pcmAccumulator.write(audioChunk.pcmBytes)
                                channel.send(Result.success(audioChunk))
                            }
                            completedCleanly = true
                            channel.close()
                        } catch (ce: CancellationException) {
                            channel.cancel(ce)
                            throw ce
                        } catch (t: Throwable) {
                            channel.trySend(Result.failure(t))
                            channel.close(t)
                        } finally {
                            activeProducerJobs.remove(itemId)
                            var cachedBytes: ByteArray? = null
                            if (completedCleanly) {
                                val allPcm = pcmAccumulator.toByteArray()
                                if (allPcm.isNotEmpty()) {
                                    cachedBytes = wrapPcmAsWav(allPcm, accSampleRate)
                                    cacheWavBytes(cacheKey, cachedWavFile, cachedBytes)
                                }
                            }
                            inflightDeferred.complete(cachedBytes)
                            inFlightWavCache.remove(cacheKey, inflightDeferred)
                        }
                    }
                    activeProducerJobs[itemId] = producerJob
                    PreparedChunk(itemId, chunkText, cacheKey, cachedWavFile, null, channel)
                }
            }

            // Phase 2: Build queue items.
            // - Cached WAVs enqueue with ~0ms latency.
            // - For live streams: await ONLY chunk #0's first packet when idle or forceSpeak so errors surface cleanly;
            //   chunks #1..N AND queued utterances while already speaking enqueue non-blockingly so prefetch overlaps!
            val items = mutableListOf<QueuedStoryItem>()
            for ((index, p) in prepared.withIndex()) {
                val cached = p.cachedWav
                if (cached != null) {
                    items.add(
                        QueuedStoryItem.CachedWav(
                            id = p.itemId,
                            text = p.chunkText,
                            localeTag = targetLangOption.ttsLocaleTag,
                            speakerName = settings.voiceGender.speakerName,
                            speed = settings.ttsSpeechSpeed,
                            wavBytes = cached
                        )
                    )
                    continue
                }

                val ch = p.channel!!
                val shouldAwaitFirstPacket = (index == 0) && (forceSpeak || !isQueueBusy)
                if (shouldAwaitFirstPacket) {
                    val firstOutcome = withTimeout(FIRST_CHUNK_TIMEOUT_MS) {
                        ch.receiveCatching()
                    }
                    val firstResult = firstOutcome.getOrNull()
                        ?: throw (firstOutcome.exceptionOrNull()
                            ?: IllegalStateException("پاسخ صوتی از سرویس گوینده داستانی دریافت نشد."))
                    val firstChunk = firstResult.getOrThrow()

                    // If synthesis already finished in one chunk, populate memory cache right now for instant repeat hits
                    val nextTry = ch.tryReceive()
                    if (nextTry.isClosed && nextTry.exceptionOrNull() == null) {
                        val singleWav = wrapPcmAsWav(firstChunk.pcmBytes, firstChunk.sampleRateHz)
                        cacheWavBytes(p.cacheKey, p.cacheFile, singleWav)
                        items.add(
                            QueuedStoryItem.CachedWav(
                                id = p.itemId,
                                text = p.chunkText,
                                localeTag = targetLangOption.ttsLocaleTag,
                                speakerName = settings.voiceGender.speakerName,
                                speed = settings.ttsSpeechSpeed,
                                wavBytes = singleWav
                            )
                        )
                    } else {
                        val prefetchedSecond = nextTry.getOrNull()
                        val liveFlow = flow {
                            emit(firstChunk)
                            if (prefetchedSecond != null) {
                                emit(prefetchedSecond.getOrThrow())
                            }
                            for (nextRes in ch) {
                                emit(nextRes.getOrThrow())
                            }
                        }
                        items.add(
                            QueuedStoryItem.LiveStream(
                                id = p.itemId,
                                text = p.chunkText,
                                localeTag = targetLangOption.ttsLocaleTag,
                                speakerName = settings.voiceGender.speakerName,
                                speed = settings.ttsSpeechSpeed,
                                chunks = liveFlow,
                                cacheKey = p.cacheKey,
                                cacheFile = p.cacheFile,
                                onCacheSaved = { pruneOldTtsCacheFiles() }
                            )
                        )
                    }
                } else {
                    // Pipelined prefetch item: producer is already streaming into `ch` concurrently!
                    val pipelinedFlow = flow {
                        for (nextRes in ch) {
                            emit(nextRes.getOrThrow())
                        }
                    }
                    items.add(
                        QueuedStoryItem.LiveStream(
                            id = p.itemId,
                            text = p.chunkText,
                            localeTag = targetLangOption.ttsLocaleTag,
                            speakerName = settings.voiceGender.speakerName,
                            speed = settings.ttsSpeechSpeed,
                            chunks = pipelinedFlow,
                            cacheKey = p.cacheKey,
                            cacheFile = p.cacheFile,
                            onCacheSaved = { pruneOldTtsCacheFiles() }
                        )
                    )
                }
            }

            val queuedCount = enqueueStoryItems(
                items = items,
                queueMode = effectiveQueueMode,
                localeTag = targetLangOption.ttsLocaleTag,
                languageTitleFa = targetLangOption.titleFa,
                speakerName = settings.voiceGender.speakerName
            )

            recordSpokenUtterance(
                sanitized = sanitized,
                normalized = normalizedFull,
                localeTag = targetLangOption.ttsLocaleTag,
                dedupKey = dedupKey,
                nowMs = nowMs
            )

            TtsPlaybackResult.Spoken(
                spokenText = sanitized,
                mode = TtsEngineMode.STORY_VOICE_AI,
                queuedCount = queuedCount,
                localeTag = targetLangOption.ttsLocaleTag,
                prosodyMoodFa = "${actingDirection.emotionMoodFa} • دوبله ابری"
            )
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Throwable) {
            val cleanReason = FirebaseStoryVoiceSynthesizer.formatUserFriendlyErrorFa(e)
            // During live gameplay, automatically fall back to fast local engine so subtitles stay audible
            if (!forceSpeak && localBackend.status.value.isReady) {
                val fallback = speakViaLocalEngine(
                    sanitized = sanitized,
                    normalizedFull = normalizedFull,
                    chunks = chunks,
                    targetLangOption = targetLangOption,
                    settings = effectiveSettings,
                    actingDirection = actingDirection,
                    effectiveQueueMode = effectiveQueueMode,
                    dedupKey = dedupKey,
                    nowMs = nowMs,
                    useOnlineEmotionCue = false,
                    forceSpeak = false
                )
                if (fallback is TtsPlaybackResult.Spoken) {
                    publishUiNotice(
                        messageFa = "گوینده ابری در دسترس نبود؛ پخش خودکار با موتور داخلی انجام شد.",
                        isFallbackInfo = true
                    )
                    return fallback
                }
            }
            val errMsg = "خطای گوینده داستانی: $cleanReason"
            publishUiNotice(messageFa = errMsg, isFallbackInfo = false)
            TtsPlaybackResult.Failed(errMsg)
        } finally {
            _runtimeState.update { it.copy(isSynthesizing = false) }
        }
    }

    /**
     * Crash-proof fallback invoked whenever offline Sherpa-ONNX fails to produce or play audio.
     * Attempts cloud Gemini story speech with a short bounded timeout; if unavailable,
     * never crashes and emits a clear Persian alert in [runtimeState] for the UI banner.
     */
    private suspend fun attemptCloudFallbackFromOffline(
        text: String,
        gender: VoiceGender,
        speed: Float,
        localeTag: String,
        offlineReasonFa: String,
        actingDirection: VoiceActingDirection? = null
    ): Result<String> {
        return try {
            val audio = withTimeoutOrNull(OFFLINE_FALLBACK_CLOUD_TIMEOUT_MS) {
                synthesizer.synthesizeStorySpeech(
                    text = text,
                    gender = gender,
                    speed = speed,
                    localeTag = localeTag,
                    actingDirection = actingDirection
                )
            }
            if (audio != null && audio.pcmBytes.isNotEmpty()) {
                val wav = wrapPcmAsWav(audio.pcmBytes, audio.sampleRateHz)
                audioPlayer.playWav(wav, speed)
                val notice = "موتور صوتی آفلاین خروجی نداد؛ پخش خودکار با گوینده پشتیبان ابری انجام شد."
                publishUiNotice(messageFa = notice, isFallbackInfo = true)
                Result.success(notice)
            } else {
                val errMsg = "خطای موتور صوتی آفلاین: $offlineReasonFa (پشتیبان ابری نیز در دسترس نبود)."
                publishUiNotice(messageFa = errMsg, isFallbackInfo = false)
                Result.failure(IllegalStateException(errMsg))
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            val errMsg = "خطای موتور صوتی آفلاین: $offlineReasonFa (پشتیبان ابری در دسترس نبود)."
            publishUiNotice(messageFa = errMsg, isFallbackInfo = false)
            Result.failure(IllegalStateException(errMsg, t))
        }
    }

    private suspend fun speakViaLocalEngine(
        sanitized: String,
        normalizedFull: String,
        chunks: List<String>,
        targetLangOption: TargetLanguageOption,
        settings: AppSettingsState,
        actingDirection: VoiceActingDirection,
        effectiveQueueMode: TtsQueueMode,
        dedupKey: String,
        nowMs: Long,
        useOnlineEmotionCue: Boolean,
        forceSpeak: Boolean
    ): TtsPlaybackResult {
        val reportedMode = if (useOnlineEmotionCue) {
            TtsEngineMode.ONLINE_HYBRID_FEEL
        } else {
            TtsEngineMode.OFFLINE_LOCAL
        }
        localBackend.refreshInstalledVoices()
        if (!localBackend.status.value.hasPersianVoice) {
            val missingMsg =
                "بسته صدای آفلاین فارسی هنوز دانلود نشده است. از بخش «دانلود صدای عصبی آفلاین فارسی» در تنظیمات گوینده، بسته صدای فارسی (~۶۳ مگابایت) را یک‌بار دریافت کنید."
            _runtimeState.value = _runtimeState.value.copy(activeEngineMode = reportedMode)
            // In Dual/Hybrid mode, transparently attempt cloud fallback before failing
            if (useOnlineEmotionCue) {
                val fallbackRes = attemptCloudFallbackFromOffline(
                    text = sanitized,
                    gender = settings.voiceGender,
                    speed = settings.ttsSpeechSpeed,
                    localeTag = targetLangOption.ttsLocaleTag,
                    offlineReasonFa = "بسته صدای آفلاین دانلود نشده است",
                    actingDirection = actingDirection
                )
                if (fallbackRes.isSuccess) {
                    recordSpokenUtterance(sanitized, normalizedFull, targetLangOption.ttsLocaleTag, dedupKey, nowMs)
                    return TtsPlaybackResult.Spoken(
                        spokenText = sanitized,
                        mode = TtsEngineMode.STORY_VOICE_AI,
                        queuedCount = 0,
                        localeTag = targetLangOption.ttsLocaleTag,
                        prosodyMoodFa = "${actingDirection.emotionMoodFa} • پشتیبان ابری"
                    )
                }
            }
            publishUiNotice(messageFa = missingMsg, isFallbackInfo = false)
            return TtsPlaybackResult.Failed(missingMsg)
        }
        val rawProsody = StoryProsodyAnalyzer.analyze(sanitized)
        val baseProsody = rawProsody.copy(
            pitchOffset = (rawProsody.pitchOffset + actingDirection.pitchBias).coerceIn(-0.14f, 0.14f),
            rateMultiplier = (rawProsody.rateMultiplier * actingDirection.speedMultiplier).coerceIn(0.84f, 1.22f)
        )
        val shouldFetchOnlineFeel = useOnlineEmotionCue && StoryProsodyAnalyzer.needsOnlineEmotionAnalysis(sanitized)

        val isQueueBusy = effectiveQueueMode == TtsQueueMode.QUEUE_ADD &&
            queueWorkerJob?.isActive == true &&
            (_runtimeState.value.isSpeaking || pendingQueueCount.get() > 0)

        var resolvedProsody = baseProsody
        var asyncFeelDeferred: CompletableDeferred<SpeechProsodyPlan?>? = null

        if (shouldFetchOnlineFeel) {
            if (isQueueBusy) {
                val deferred = CompletableDeferred<SpeechProsodyPlan?>()
                asyncFeelDeferred = deferred
                playbackScope.launch(Dispatchers.IO) {
                    val fetched = runCatching {
                        emotionCueFetcher.fetchProsodyCue(sanitized, targetLangOption.ttsLocaleTag)
                    }.getOrNull()
                    deferred.complete(fetched)
                }
            } else {
                val fetched = runCatching {
                    emotionCueFetcher.fetchProsodyCue(sanitized, targetLangOption.ttsLocaleTag)
                }.getOrNull()
                if (fetched != null) {
                    resolvedProsody = fetched
                }
            }
        }

        val moodBadge = buildString {
            append(resolvedProsody.mood.titleFa)
            if (resolvedProsody.sourceTag == "online_feel") {
                append(" • حس آنلاین")
            } else if (useOnlineEmotionCue && asyncFeelDeferred != null) {
                append(" • دوگانه")
            } else {
                append(" • آفلاین")
            }
        }

        // For explicit manual test ("تست پخش صدا"), execute synthesis directly with crash-proof fallback
        // so the UI immediately receives truthful success, fallback notice, or error alert!
        if (forceSpeak) {
            cancelPendingStreamsAndFlushQueue()
            _runtimeState.value = _runtimeState.value.copy(
                isSynthesizing = true,
                isSpeaking = true,
                activeLocaleTag = targetLangOption.ttsLocaleTag,
                activeLanguageTitleFa = targetLangOption.titleFa,
                activeSpeakerName = settings.voiceGender.speakerName,
                activeEngineMode = reportedMode,
                lastProsodyMoodFa = moodBadge,
                lastErrorFa = "",
                lastNoticeIsFallback = false
            )
            return try {
                var spokeOffline = true
                var offlineFailureReason = ""
                for (chunkText in chunks) {
                    val chunkPlan = resolvedProsody.copy(
                        enhancedText = StoryProsodyAnalyzer.enhanceNaturalPauses(chunkText)
                    )
                    val res = try {
                        localBackend.speak(
                            text = chunkText,
                            gender = settings.voiceGender,
                            baseSpeed = settings.ttsSpeechSpeed,
                            localeTag = targetLangOption.ttsLocaleTag,
                            prosody = chunkPlan,
                            flushQueue = true
                        )
                    } catch (ce: CancellationException) {
                        throw ce
                    } catch (t: Throwable) {
                        Result.failure(t)
                    }
                    if (res.isFailure) {
                        spokeOffline = false
                        offlineFailureReason = res.exceptionOrNull()?.message
                            ?: "موتور صوتی آفلاین خروجی صوتی تولید نکرد"
                        break
                    }
                }
                if (spokeOffline) {
                    recordSpokenUtterance(sanitized, normalizedFull, targetLangOption.ttsLocaleTag, dedupKey, nowMs)
                    TtsPlaybackResult.Spoken(
                        spokenText = sanitized,
                        mode = reportedMode,
                        queuedCount = 0,
                        localeTag = targetLangOption.ttsLocaleTag,
                        prosodyMoodFa = moodBadge
                    )
                } else {
                    val fallbackRes = attemptCloudFallbackFromOffline(
                        text = sanitized,
                        gender = settings.voiceGender,
                        speed = settings.ttsSpeechSpeed,
                        localeTag = targetLangOption.ttsLocaleTag,
                        offlineReasonFa = offlineFailureReason
                    )
                    fallbackRes.fold(
                        onSuccess = {
                            recordSpokenUtterance(sanitized, normalizedFull, targetLangOption.ttsLocaleTag, dedupKey, nowMs)
                            TtsPlaybackResult.Spoken(
                                spokenText = sanitized,
                                mode = TtsEngineMode.STORY_VOICE_AI,
                                queuedCount = 0,
                                localeTag = targetLangOption.ttsLocaleTag,
                                prosodyMoodFa = "پشتیبان ابری خودکار"
                            )
                        },
                        onFailure = { err ->
                            TtsPlaybackResult.Failed(err.message ?: offlineFailureReason)
                        }
                    )
                }
            } finally {
                _runtimeState.value = _runtimeState.value.copy(
                    isSynthesizing = false,
                    isSpeaking = false
                )
            }
        }

        _runtimeState.value = _runtimeState.value.copy(
            isSynthesizing = false,
            activeLocaleTag = targetLangOption.ttsLocaleTag,
            activeLanguageTitleFa = targetLangOption.titleFa,
            activeSpeakerName = settings.voiceGender.speakerName,
            activeEngineMode = reportedMode,
            lastProsodyMoodFa = moodBadge,
            lastErrorFa = "",
            lastNoticeIsFallback = false
        )

        val items = chunks.mapIndexed { idx, chunkText ->
            val chunkPlan = if (chunks.size == 1) {
                resolvedProsody.copy(enhancedText = StoryProsodyAnalyzer.enhanceNaturalPauses(chunkText))
            } else {
                val localChunk = StoryProsodyAnalyzer.analyze(chunkText)
                if (resolvedProsody.sourceTag == "online_feel") {
                    resolvedProsody.copy(enhancedText = localChunk.enhancedText)
                } else {
                    localChunk
                }
            }
            QueuedStoryItem.LocalSpeech(
                id = UUID.randomUUID().toString(),
                text = chunkText,
                localeTag = targetLangOption.ttsLocaleTag,
                speakerName = settings.voiceGender.speakerName,
                speed = settings.ttsSpeechSpeed,
                gender = settings.voiceGender,
                fallbackProsody = chunkPlan,
                onlineProsodyDeferred = if (idx == 0) asyncFeelDeferred else null,
                flushHardwareQueue = (idx == 0 && effectiveQueueMode == TtsQueueMode.QUEUE_FLUSH)
            )
        }

        val queuedCount = enqueueStoryItems(
            items = items,
            queueMode = effectiveQueueMode,
            localeTag = targetLangOption.ttsLocaleTag,
            languageTitleFa = targetLangOption.titleFa,
            speakerName = settings.voiceGender.speakerName
        )

        recordSpokenUtterance(
            sanitized = sanitized,
            normalized = normalizedFull,
            localeTag = targetLangOption.ttsLocaleTag,
            dedupKey = dedupKey,
            nowMs = nowMs
        )

        return TtsPlaybackResult.Spoken(
            spokenText = sanitized,
            mode = reportedMode,
            queuedCount = queuedCount,
            localeTag = targetLangOption.ttsLocaleTag,
            prosodyMoodFa = moodBadge
        )
    }

    private suspend fun readCachedWav(cacheKey: String, cacheFile: File): ByteArray? {
        synchronized(memoryCacheLock) {
            memoryWavCache[cacheKey]?.let { return it }
        }
        val fromDisk = withContext(Dispatchers.IO) {
            if (cacheFile.exists() && cacheFile.length() > 44L) {
                runCatching { cacheFile.readBytes() }.getOrNull()
            } else {
                null
            }
        }
        if (fromDisk != null) {
            synchronized(memoryCacheLock) {
                memoryWavCache[cacheKey] = fromDisk
            }
        }
        return fromDisk
    }

    private fun cacheWavBytes(cacheKey: String, cacheFile: File, wavBytes: ByteArray) {
        if (wavBytes.size <= 44) return
        synchronized(memoryCacheLock) {
            memoryWavCache[cacheKey] = wavBytes
        }
        playbackScope.launch(Dispatchers.IO) {
            runCatching {
                if (!ttsAudioCacheDir.exists()) ttsAudioCacheDir.mkdirs()
                cacheFile.writeBytes(wavBytes)
                pruneOldTtsCacheFiles()
            }
        }
    }

    private suspend fun cancelPendingStreamsAndFlushQueue() {
        queueMutex.withLock {
            playbackQueue.clear()
            pendingQueueCount.set(0)
        }
        activeProducerJobs.values.forEach { it.cancel() }
        activeProducerJobs.clear()
        audioPlayer.stopActive()
        localBackend.stop()
    }

    private suspend fun enqueueStoryItems(
        items: List<QueuedStoryItem>,
        queueMode: TtsQueueMode,
        localeTag: String,
        languageTitleFa: String,
        speakerName: String
    ): Int = queueMutex.withLock {
        if (queueMode == TtsQueueMode.QUEUE_FLUSH) {
            playbackQueue.clear()
            audioPlayer.stopActive()
            localBackend.stop()
        } else {
            while (playbackQueue.size + items.size > MAX_PENDING_QUEUE_SIZE && playbackQueue.isNotEmpty()) {
                val dropped = playbackQueue.removeFirst()
                activeProducerJobs.remove(dropped.id)?.cancel()
            }
        }
        items.forEach { playbackQueue.addLast(it) }
        val totalQueued = playbackQueue.size
        pendingQueueCount.set(totalQueued)
        _runtimeState.update {
            it.copy(
                activeLocaleTag = localeTag,
                activeLanguageTitleFa = languageTitleFa,
                activeSpeakerName = speakerName,
                queuedCount = totalQueued,
                lastErrorFa = ""
            )
        }
        if (queueWorkerJob == null || queueWorkerJob?.isActive != true) {
            queueWorkerJob = playbackScope.launch {
                drainPlaybackQueue()
            }
        }
        totalQueued
    }

    private suspend fun drainPlaybackQueue() {
        while (true) {
            val next = queueMutex.withLock {
                if (playbackQueue.isEmpty()) null else playbackQueue.removeFirst().also {
                    pendingQueueCount.set(playbackQueue.size)
                }
            } ?: break

            val remaining = pendingQueueCount.get()
            _runtimeState.update {
                it.copy(
                    isSpeaking = true,
                    queuedCount = remaining,
                    lastUtteranceId = next.id,
                    activeLocaleTag = next.localeTag,
                    activeSpeakerName = next.speakerName
                )
            }

            try {
                when (next) {
                    is QueuedStoryItem.CachedWav -> {
                        audioPlayer.playWav(next.wavBytes, next.speed)
                    }

                    is QueuedStoryItem.LiveStream -> {
                        audioPlayer.playStream(next.chunks, next.speed) { wavBytes ->
                            cacheWavBytes(next.cacheKey, next.cacheFile, wavBytes)
                        }
                    }

                    is QueuedStoryItem.LocalSpeech -> {
                        val effectiveProsody = next.onlineProsodyDeferred?.let { deferred ->
                            withTimeoutOrNull(350L) { deferred.await() }
                        }?.copy(enhancedText = next.fallbackProsody.enhancedText)
                            ?: next.fallbackProsody
                        if (effectiveProsody.sourceTag == "online_feel") {
                            _runtimeState.update {
                                it.copy(lastProsodyMoodFa = "${effectiveProsody.mood.titleFa} • حس آنلاین")
                            }
                        }
                        val localRes = try {
                            localBackend.speak(
                                text = next.text,
                                gender = next.gender,
                                baseSpeed = next.speed,
                                localeTag = next.localeTag,
                                prosody = effectiveProsody,
                                flushQueue = next.flushHardwareQueue
                            )
                        } catch (ce: CancellationException) {
                            throw ce
                        } catch (t: Throwable) {
                            Result.failure(t)
                        }
                        if (localRes.isFailure) {
                            val offlineReason = localRes.exceptionOrNull()?.message
                                ?: "موتور صوتی آفلاین خروجی صوتی تولید نکرد"
                            attemptCloudFallbackFromOffline(
                                text = next.text,
                                gender = next.gender,
                                speed = next.speed,
                                localeTag = next.localeTag,
                                offlineReasonFa = offlineReason
                            )
                        }
                    }
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                val cleanReason = FirebaseStoryVoiceSynthesizer.formatUserFriendlyErrorFa(t)
                publishUiNotice(
                    messageFa = "خطا در پخش صوت صف: $cleanReason",
                    isFallbackInfo = false
                )
            }
        }

        val left = queueMutex.withLock {
            pendingQueueCount.set(playbackQueue.size)
            playbackQueue.size
        }
        _runtimeState.update {
            it.copy(
                isSpeaking = false,
                queuedCount = left
            )
        }
    }

    fun stopPlayback() {
        queueWorkerJob?.cancel()
        queueWorkerJob = null
        activeProducerJobs.values.forEach { it.cancel() }
        activeProducerJobs.clear()
        playbackQueue.clear()
        pendingQueueCount.set(0)
        audioPlayer.stopActive()
        localBackend.stop()
        resetLastSpokenTracking()
        _runtimeState.value = _runtimeState.value.copy(
            isSynthesizing = false,
            isSpeaking = false,
            queuedCount = 0
        )
    }

    fun release() {
        stopPlayback()
        localBackend.release()
        playbackScope.cancel()
    }

    private fun pruneOldTtsCacheFiles() {
        runCatching {
            val files = ttsAudioCacheDir.listFiles()?.sortedByDescending { it.lastModified() } ?: return
            if (files.size > 48) {
                files.drop(48).forEach { it.delete() }
            }
        }
    }

    private fun hashKey(text: String): String {
        val md = MessageDigest.getInstance("SHA-256")
        return md.digest(text.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }.take(24)
    }

    companion object {
        private const val MAX_PENDING_QUEUE_SIZE = 5
        private const val MAX_MEMORY_WAV_CACHE_ENTRIES = 64
        private const val SPEECH_DEDUP_WINDOW_MS = 30_000L
        private const val SHORT_CALLOUT_DEDUP_WINDOW_MS = 20_000L
        private const val OFFLINE_FALLBACK_CLOUD_TIMEOUT_MS = 7_000L
        private const val FIRST_CHUNK_TIMEOUT_MS = 24_000L
        private const val MANA_FEMALE_ONNX_URL =
            "https://huggingface.co/MahtaFetrat/Mana-Persian-Piper/resolve/main/fa_IR-mana-medium.onnx"
        private const val MANA_FEMALE_JSON_URL =
            "https://huggingface.co/MahtaFetrat/Mana-Persian-Piper/resolve/main/fa_IR-mana-medium.onnx.json"

        fun sanitizePersianForSpeech(input: String): String =
            TtsTextCleanup.sanitizeForSpeech(input, persianOnly = true)

        fun normalizeForSpeechDedup(input: String): String = TtsTextCleanup.normalizeForSpeechDedup(input)

        fun splitTextForSpeech(text: String, maxChunkLength: Int = 220): List<String> =
            TtsTextCleanup.splitTextForSpeech(text, maxChunkLength)

        fun resolveArchiveDownloadUrls(
            gender: VoiceGender,
            serverBaseOrDirectUrl: String = AppSettingsState.DEFAULT_VOICE_SERVER_URL
        ): List<String> {
            val cleaned = serverBaseOrDirectUrl.trim().ifEmpty { AppSettingsState.DEFAULT_VOICE_SERVER_URL }
            if (cleaned.endsWith(".tar.bz2", ignoreCase = true)) {
                return listOf(cleaned)
            }
            val base = cleaned.trimEnd('/')
            return buildList {
                add("$base/${gender.packPathSuffix}")
                gender.fallbackPackPathSuffix?.let { fb ->
                    if (fb != gender.packPathSuffix) add("$base/$fb")
                }
            }
        }

        fun resolvePackDownloadUrls(
            gender: VoiceGender,
            serverBaseOrDirectUrl: String = AppSettingsState.DEFAULT_VOICE_SERVER_URL
        ): Pair<String, String> {
            val primary = resolveArchiveDownloadUrls(gender, serverBaseOrDirectUrl).first()
            return primary to primary
        }

        fun wrapPcmAsWav(pcmBytes: ByteArray, sampleRateHz: Int = SynthesizedAudio.DEFAULT_SAMPLE_RATE_HZ): ByteArray {
            if (pcmBytes.size > 44 &&
                pcmBytes[0] == 'R'.code.toByte() &&
                pcmBytes[1] == 'I'.code.toByte() &&
                pcmBytes[2] == 'F'.code.toByte() &&
                pcmBytes[3] == 'F'.code.toByte()
            ) {
                return pcmBytes
            }
            val safeRate = sampleRateHz.coerceIn(8_000, 48_000)
            val dataLen = pcmBytes.size
            val totalLen = 36 + dataLen
            val byteRate = safeRate * 2
            val out = ByteArrayOutputStream(44 + dataLen)
            out.write("RIFF".toByteArray(Charsets.US_ASCII))
            out.write(ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(totalLen).array())
            out.write("WAVE".toByteArray(Charsets.US_ASCII))
            out.write("fmt ".toByteArray(Charsets.US_ASCII))
            out.write(ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(16).array())
            out.write(ByteBuffer.allocate(2).order(ByteOrder.LITTLE_ENDIAN).putShort(1).array())
            out.write(ByteBuffer.allocate(2).order(ByteOrder.LITTLE_ENDIAN).putShort(1).array())
            out.write(ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(safeRate).array())
            out.write(ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(byteRate).array())
            out.write(ByteBuffer.allocate(2).order(ByteOrder.LITTLE_ENDIAN).putShort(2).array())
            out.write(ByteBuffer.allocate(2).order(ByteOrder.LITTLE_ENDIAN).putShort(16).array())
            out.write("data".toByteArray(Charsets.US_ASCII))
            out.write(ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(dataLen).array())
            out.write(pcmBytes)
            return out.toByteArray()
        }
    }
}
