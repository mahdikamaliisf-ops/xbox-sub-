package com.example.engine

import android.content.Context
import android.net.Uri
import com.example.data.GlossaryEntity
import com.example.model.AppSettingsState
import com.example.model.SourceLanguageOption
import com.example.model.TargetLanguageOption
import com.example.model.TranslationEngineType
import com.example.model.ZoneGroup
import com.google.firebase.Firebase
import com.google.firebase.ai.GenerativeModel
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.GenerativeBackend
import com.google.firebase.ai.type.ThinkingLevel
import com.google.firebase.ai.type.content
import com.google.firebase.ai.type.generationConfig
import com.google.firebase.ai.type.thinkingConfig
import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.common.model.RemoteModelManager
import com.google.mlkit.nl.translate.TranslateLanguage
import com.google.mlkit.nl.translate.TranslateRemoteModel
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.Translator
import com.google.mlkit.nl.translate.TranslatorOptions
import java.io.File
import java.util.LinkedHashMap
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.ConnectionPool
import okhttp3.Dispatcher
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject

sealed class TranslationResult {
    data class Success(
        val translatedText: String,
        val fromCache: Boolean,
        val engineUsed: TranslationEngineType
    ) : TranslationResult()

    data class Error(
        val reasonFa: String,
        val engineUsed: TranslationEngineType
    ) : TranslationResult()
}

enum class MlKitModelStatus(val titleFa: String) {
    NOT_DOWNLOADED("نصب نشده (نیازمند دانلود ~۳۰ مگابایت)"),
    DOWNLOADING("در حال دانلود مدل عصبی..."),
    DOWNLOADED("نصب‌شده و آماده ترجمه روان آفلاین"),
    UNAVAILABLE("در این محیط در دسترس نیست")
}

data class MlKitModelState(
    val status: MlKitModelStatus = MlKitModelStatus.NOT_DOWNLOADED,
    val approximateSizeMb: Int = 30,
    val messageFa: String = ""
)

data class OfflinePackInfo(
    val isPackDownloaded: Boolean = false,
    val downloadedTermCount: Int = 0,
    val coreDictionaryCount: Int = GamingDictionary.GAMING_TERMS.size,
    val fileSizeBytes: Long = 0L,
    val downloadProgress: DownloadProgressState = DownloadProgressState(id = "offline_translation_pack")
)

class TranslationEngineManager(
    context: Context,
    private val downloader: ResumableDownloadManager = ResumableDownloadManager(),
    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .dispatcher(Dispatcher().apply {
            maxRequests = 32
            maxRequestsPerHost = 12
        })
        .connectionPool(ConnectionPool(8, 5, TimeUnit.MINUTES))
        .connectTimeout(4_000, TimeUnit.MILLISECONDS)
        .readTimeout(5_000, TimeUnit.MILLISECONDS)
        .writeTimeout(4_000, TimeUnit.MILLISECONDS)
        .callTimeout(7_000, TimeUnit.MILLISECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .retryOnConnectionFailure(true)
        .build(),
    private val onlineTranslateEndpointBase: String = "https://translate.googleapis.com/translate_a/single"
) {
    private val appContext = context.applicationContext
    private val packDir = File(appContext.filesDir, "packs/translation")
    val offlinePackFile = File(packDir, "offline_gaming_pack.json")

    private val _offlinePackInfo = MutableStateFlow(OfflinePackInfo())
    val offlinePackInfo: StateFlow<OfflinePackInfo> = _offlinePackInfo.asStateFlow()

    private val _mlKitModelState = MutableStateFlow(MlKitModelState())
    val mlKitModelState: StateFlow<MlKitModelState> = _mlKitModelState.asStateFlow()

    @Volatile
    private var mlKitTranslator: Translator? = null
    @Volatile
    private var mlKitActivePair: Pair<String, String>? = null
    private val mlKitDownloadedCache = ConcurrentHashMap<String, Boolean>()

    // Circuit breakers prevent burning 1-2s per frame when offline or behind a blocked network
    @Volatile
    private var gtxConsecutiveFailures: Int = 0
    @Volatile
    private var gtxCooldownUntilMs: Long = 0L
    @Volatile
    private var geminiConsecutiveFailures: Int = 0
    @Volatile
    private var geminiCooldownUntilMs: Long = 0L
    @Volatile
    private var lastOnlineErrorReason: String? = null

    private val downloadedTerms = LinkedHashMap<String, String>()
    private val downloadedPhrases = LinkedHashMap<String, String>()

    // 600-entry thread-safe LRU cache
    private val lruCache = object : LinkedHashMap<String, String>(256, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String>?): Boolean {
            return size > 600
        }
    }

    // Rolling 2-line recent dialogue history so live gaming translation keeps character tone & pronouns natural
    private val recentDialogueHistory = ArrayDeque<Pair<String, String>>(4)

    private val fastPersianGeminiTranslator: GenerativeModel? by lazy {
        runCatching {
            Firebase.ai(backend = GenerativeBackend.googleAI())
                .generativeModel(
                    modelName = "gemini-3.5-flash-lite",
                    generationConfig = generationConfig {
                        temperature = 0.2f
                        maxOutputTokens = 220
                        thinkingConfig = thinkingConfig {
                            thinkingLevel = ThinkingLevel.MINIMAL
                        }
                    },
                    systemInstruction = content {
                        text(TranslationPromptEngine.buildBasePersianSystemInstruction(preservePlaceholderTokens = false))
                    }
                )
        }.getOrNull()
    }

    private val fastGenericGeminiTranslator: GenerativeModel? by lazy {
        runCatching {
            Firebase.ai(backend = GenerativeBackend.googleAI())
                .generativeModel(
                    modelName = "gemini-3.5-flash-lite",
                    generationConfig = generationConfig {
                        temperature = 0.2f
                        maxOutputTokens = 220
                        thinkingConfig = thinkingConfig {
                            thinkingLevel = ThinkingLevel.MINIMAL
                        }
                    }
                )
        }.getOrNull()
    }

    init {
        reloadOfflinePackFromDisk()
        tryRefreshMlKitStatusSync()
    }

    /**
     * Resets transient online circuit-breakers after idle periods so returning subtitles never get skipped.
     */
    fun resetTransientCooldowns() {
        gtxConsecutiveFailures = 0
        gtxCooldownUntilMs = 0L
        geminiConsecutiveFailures = 0
        geminiCooldownUntilMs = 0L
        lastOnlineErrorReason = null
    }

    private data class CancellableHttpReply(
        val code: Int,
        val isSuccessful: Boolean,
        val body: String
    )

    /**
     * Cooperatively cancellable OkHttp call: when a newer subtitle supersedes an older one
     * and cancels its coroutine, the in-flight TCP/HTTP socket is aborted immediately so stale
     * translations can never wake up together and burst across the overlay.
     */
    private suspend fun executeCancellable(req: Request): CancellableHttpReply =
        suspendCancellableCoroutine { cont ->
            val call = httpClient.newCall(req)
            cont.invokeOnCancellation {
                runCatching { call.cancel() }
            }
            call.enqueue(object : okhttp3.Callback {
                override fun onFailure(call: okhttp3.Call, e: java.io.IOException) {
                    if (cont.isActive) {
                        cont.resumeWith(Result.failure(e))
                    }
                }

                override fun onResponse(call: okhttp3.Call, response: okhttp3.Response) {
                    response.use { resp ->
                        val text = try {
                            resp.body?.string().orEmpty()
                        } catch (e: Exception) {
                            if (cont.isActive) cont.resumeWith(Result.failure(e))
                            return
                        }
                        if (cont.isActive) {
                            cont.resume(
                                CancellableHttpReply(
                                    code = resp.code,
                                    isSuccessful = resp.isSuccessful,
                                    body = text
                                )
                            )
                        }
                    }
                }
            })
        }

    /**
     * Pre-warms DNS and TLS connection pool for Google GTX so the first live subtitle translates immediately.
     */
    suspend fun warmUpOnlineConnection() = withContext(Dispatchers.IO) {
        if (!onlineTranslateEndpointBase.startsWith("https://")) return@withContext
        try {
            val req = Request.Builder()
                .url("$onlineTranslateEndpointBase?client=gtx&sl=en&tl=fa&dt=t&q=ok")
                .header("User-Agent", "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/120.0 Mobile Safari/537.36")
                .get()
                .build()
            executeCancellable(req)
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Exception) {
        }
    }

    /**
     * Pre-warms both the OkHttp TLS pool and the lazy Firebase AI model instance so the first
     * rapid subtitle translates without cold-start latency.
     */
    suspend fun warmUpAllFastPaths() = withContext(Dispatchers.IO) {
        val isDefaultEndpoint = onlineTranslateEndpointBase.startsWith("https://translate.googleapis.com")
        coroutineScope {
            launch { warmUpOnlineConnection() }
            if (isDefaultEndpoint) {
                launch { runCatching { fastPersianGeminiTranslator } }
            }
        }
    }

    fun reloadOfflinePackFromDisk(): OfflinePackInfo {
        if (!offlinePackFile.exists() || offlinePackFile.length() < 16L ||
            ResumableDownloadManager.looksLikeHtmlError(offlinePackFile)
        ) {
            downloadedTerms.clear()
            downloadedPhrases.clear()
            val partial = downloader.getPartialBytes(offlinePackFile)
            val info = OfflinePackInfo(
                isPackDownloaded = false,
                downloadedTermCount = 0,
                fileSizeBytes = 0L,
                downloadProgress = DownloadProgressState(
                    id = "offline_translation_pack",
                    status = if (partial > 0L) DownloadStatus.PAUSED else DownloadStatus.IDLE,
                    downloadedBytes = partial
                )
            )
            _offlinePackInfo.value = info
            return info
        }

        return try {
            val raw = offlinePackFile.readText(Charsets.UTF_8)
            val json = JSONObject(raw)
            val nextTerms = LinkedHashMap<String, String>()
            val nextPhrases = LinkedHashMap<String, String>()

            json.optJSONObject("terms")?.let { obj ->
                obj.keys().forEach { key ->
                    val v = obj.optString(key).trim()
                    if (key.isNotBlank() && v.isNotBlank()) {
                        nextTerms[key.trim().lowercase()] = v
                    }
                }
            }
            json.optJSONObject("phrases")?.let { obj ->
                obj.keys().forEach { key ->
                    val v = obj.optString(key).trim()
                    if (key.isNotBlank() && v.isNotBlank()) {
                        nextPhrases[key.trim().lowercase()] = v
                    }
                }
            }

            if (nextTerms.isEmpty() && nextPhrases.isEmpty()) {
                val corruptInfo = OfflinePackInfo(
                    isPackDownloaded = false,
                    downloadProgress = DownloadProgressState(
                        id = "offline_translation_pack",
                        status = DownloadStatus.CORRUPT,
                        errorMessage = "فایل بسته آفلاین فاقد واژگان معتبر JSON است."
                    )
                )
                _offlinePackInfo.value = corruptInfo
                corruptInfo
            } else {
                downloadedTerms.clear()
                downloadedTerms.putAll(nextTerms)
                downloadedPhrases.clear()
                downloadedPhrases.putAll(nextPhrases)
                clearCache()
                val size = offlinePackFile.length()
                val info = OfflinePackInfo(
                    isPackDownloaded = true,
                    downloadedTermCount = nextTerms.size + nextPhrases.size,
                    fileSizeBytes = size,
                    downloadProgress = DownloadProgressState(
                        id = "offline_translation_pack",
                        status = DownloadStatus.COMPLETED,
                        downloadedBytes = size,
                        totalBytes = size,
                        progressPercent = 100
                    )
                )
                _offlinePackInfo.value = info
                info
            }
        } catch (e: Exception) {
            val errInfo = OfflinePackInfo(
                isPackDownloaded = false,
                downloadProgress = DownloadProgressState(
                    id = "offline_translation_pack",
                    status = DownloadStatus.CORRUPT,
                    errorMessage = "فایل بسته آفلاین آسیب دیده است: ${e.message}"
                )
            )
            _offlinePackInfo.value = errInfo
            errInfo
        }
    }

    suspend fun downloadOfflinePack(url: String, expectedSha256: String? = null): Result<OfflinePackInfo> {
        val cleanUrl = url.trim()
        if (cleanUrl.isEmpty()) {
            val msg = "آدرس مستقیم فایل JSON واژگان وارد نشده است. می‌توانید فایل واژگان را از حافظه وارد کنید یا مدل عصبی ML Kit را دانلود کنید."
            _offlinePackInfo.value = _offlinePackInfo.value.copy(
                downloadProgress = DownloadProgressState(
                    id = "offline_translation_pack",
                    status = DownloadStatus.FAILED,
                    errorMessage = msg
                )
            )
            return Result.failure(IllegalArgumentException(msg))
        }
        val result = downloader.downloadWithResume(
            id = "offline_translation_pack",
            url = cleanUrl,
            targetFile = offlinePackFile,
            expectedSha256 = expectedSha256,
            minExpectedBytes = 32L
        ) { progress ->
            _offlinePackInfo.value = _offlinePackInfo.value.copy(downloadProgress = progress)
        }
        return result.fold(
            onSuccess = {
                val reloaded = reloadOfflinePackFromDisk()
                if (reloaded.isPackDownloaded) {
                    Result.success(reloaded)
                } else {
                    Result.failure(
                        IllegalStateException(
                            reloaded.downloadProgress.errorMessage ?: "فایل بسته ترجمه معتبر نیست."
                        )
                    )
                }
            },
            onFailure = { Result.failure(it) }
        )
    }

    suspend fun importOfflinePackFromUri(uri: Uri): Result<OfflinePackInfo> = withContext(Dispatchers.IO) {
        try {
            val raw = appContext.contentResolver.openInputStream(uri)?.use { stream ->
                stream.bufferedReader(Charsets.UTF_8).readText()
            } ?: return@withContext Result.failure(IllegalStateException("امکان خواندن فایل انتخاب‌شده وجود ندارد."))

            val json = JSONObject(raw)
            val hasTerms = (json.optJSONObject("terms")?.length() ?: 0) > 0
            val hasPhrases = (json.optJSONObject("phrases")?.length() ?: 0) > 0
            if (!hasTerms && !hasPhrases) {
                return@withContext Result.failure(
                    IllegalArgumentException("فایل JSON باید شامل کلید \"terms\" یا \"phrases\" با حداقل یک واژه باشد.")
                )
            }

            if (!packDir.exists()) packDir.mkdirs()
            val temp = File(packDir, "offline_gaming_pack.import.tmp")
            temp.writeText(raw, Charsets.UTF_8)
            if (offlinePackFile.exists()) offlinePackFile.delete()
            temp.renameTo(offlinePackFile)

            val reloaded = reloadOfflinePackFromDisk()
            if (reloaded.isPackDownloaded) {
                Result.success(reloaded)
            } else {
                Result.failure(IllegalStateException(reloaded.downloadProgress.errorMessage ?: "فایل واردشده معتبر نیست."))
            }
        } catch (e: Exception) {
            Result.failure(IllegalStateException("خطا در خواندن فایل JSON واژگان: ${e.message ?: "نامعتبر"}", e))
        }
    }

    fun deleteOfflinePack() {
        downloader.clearDownload(offlinePackFile)
        reloadOfflinePackFromDisk()
    }

    private fun tryRefreshMlKitStatusSync() {
        try {
            val model = TranslateRemoteModel.Builder(TranslateLanguage.PERSIAN).build()
            RemoteModelManager.getInstance().isModelDownloaded(model)
                .addOnSuccessListener { downloaded ->
                    mlKitDownloadedCache[TranslateLanguage.PERSIAN] = downloaded
                    if (downloaded) {
                        mlKitDownloadedCache[TranslateLanguage.ENGLISH] = true
                    }
                    _mlKitModelState.value = if (downloaded) {
                        MlKitModelState(
                            status = MlKitModelStatus.DOWNLOADED,
                            messageFa = "مدل ترجمه آفلاین انگلیسی ↔ فارسی آماده استفاده است."
                        )
                    } else {
                        MlKitModelState(
                            status = MlKitModelStatus.NOT_DOWNLOADED,
                            messageFa = "مدل عصبی ترجمه جملات کامل هنوز دانلود نشده است."
                        )
                    }
                }
                .addOnFailureListener {
                    _mlKitModelState.value = MlKitModelState(
                        status = MlKitModelStatus.NOT_DOWNLOADED,
                        messageFa = "وضعیت مدل آفلاین ML Kit بررسی نشد؛ برای دریافت روی دکمه دانلود بزنید."
                    )
                }
        } catch (_: Throwable) {
            _mlKitModelState.value = MlKitModelState(
                status = MlKitModelStatus.UNAVAILABLE,
                messageFa = "سرویس مدل آفلاین در این محیط تست غیرفعال است."
            )
        }
    }

    private suspend fun isMlKitLangModelDownloaded(langCode: String): Boolean {
        return withTimeoutOrNull(6_000L) {
            suspendCancellableCoroutine<Boolean> { cont ->
                val model = TranslateRemoteModel.Builder(langCode).build()
                RemoteModelManager.getInstance().isModelDownloaded(model)
                    .addOnSuccessListener { downloaded ->
                        mlKitDownloadedCache[langCode] = downloaded
                        if (cont.isActive) cont.resume(downloaded)
                    }
                    .addOnFailureListener {
                        if (cont.isActive) cont.resume(false)
                    }
                    .addOnCanceledListener {
                        if (cont.isActive) cont.resume(false)
                    }
            }
        } ?: false
    }

    suspend fun refreshMlKitModelStatus(
        sourceLanguage: String = "English",
        targetLanguage: String = "Persian"
    ): MlKitModelState = withContext(Dispatchers.IO) {
        val srcMlKit = toMlKitLangCode(sourceLanguage) ?: TranslateLanguage.ENGLISH
        val targetMlKit = toMlKitLangCode(targetLanguage)
        if (targetMlKit == null) {
            val unavailable = MlKitModelState(
                status = MlKitModelStatus.UNAVAILABLE,
                messageFa = "مدل آفلاین ML Kit برای زبان مقصد «$targetLanguage» توسط گوگل عرضه نشده است؛ از «مترجم هوشمند آنلاین» استفاده کنید."
            )
            _mlKitModelState.value = unavailable
            return@withContext unavailable
        }
        try {
            val targetDownloaded = isMlKitLangModelDownloaded(targetMlKit)
            val sourceDownloaded = if (srcMlKit == TranslateLanguage.ENGLISH) {
                true
            } else {
                isMlKitLangModelDownloaded(srcMlKit)
            }
            val downloaded = targetDownloaded && sourceDownloaded
            val srcLabel = SourceLanguageOption.fromValue(sourceLanguage).titleFa
            val dstLabel = TargetLanguageOption.fromValue(targetLanguage).titleFa
            val next = if (downloaded) {
                MlKitModelState(
                    status = MlKitModelStatus.DOWNLOADED,
                    messageFa = "مدل ترجمه آفلاین $srcLabel ← $dstLabel آماده استفاده است."
                )
            } else {
                MlKitModelState(
                    status = MlKitModelStatus.NOT_DOWNLOADED,
                    messageFa = "مدل ترجمه آفلاین $srcLabel ← $dstLabel هنوز نصب نشده است."
                )
            }
            _mlKitModelState.value = next
            next
        } catch (_: Throwable) {
            val unavailable = MlKitModelState(
                status = MlKitModelStatus.UNAVAILABLE,
                messageFa = "سرویس ML Kit در این محیط پشتیبانی نمی‌شود."
            )
            _mlKitModelState.value = unavailable
            unavailable
        }
    }

    fun cancelMlKitDownloadState() {
        if (_mlKitModelState.value.status == MlKitModelStatus.DOWNLOADING) {
            _mlKitModelState.value = MlKitModelState(
                status = MlKitModelStatus.NOT_DOWNLOADED,
                messageFa = "دانلود مدل ترجمه آفلاین لغو شد؛ هر زمان خواستید دوباره تلاش کنید."
            )
        }
    }

    suspend fun downloadMlKitPersianModel(requireWifi: Boolean = false): Result<MlKitModelState> =
        downloadMlKitModel("English", "Persian", requireWifi)

    suspend fun downloadMlKitModel(
        sourceLanguage: String = "English",
        targetLanguage: String = "Persian",
        requireWifi: Boolean = false
    ): Result<MlKitModelState> =
        withContext(Dispatchers.IO) {
            val srcMlKit = toMlKitLangCode(sourceLanguage) ?: TranslateLanguage.ENGLISH
            val targetMlKit = toMlKitLangCode(targetLanguage)
            if (targetMlKit == null) {
                val msg = "زبان «$targetLanguage» در مدل آفلاین ML Kit پشتیبانی نمی‌شود؛ از موتور هوشمند آنلاین استفاده کنید."
                val failed = MlKitModelState(status = MlKitModelStatus.UNAVAILABLE, messageFa = msg)
                _mlKitModelState.value = failed
                return@withContext Result.failure(IllegalStateException(msg))
            }
            val srcLabel = SourceLanguageOption.fromValue(sourceLanguage).titleFa
            val dstLabel = TargetLanguageOption.fromValue(targetLanguage).titleFa
            try {
                // Fast check if already downloaded before kicking off DownloadManager
                val alreadyTarget = isMlKitLangModelDownloaded(targetMlKit)
                val alreadySource = (srcMlKit == targetMlKit) ||
                    (srcMlKit == TranslateLanguage.ENGLISH) ||
                    isMlKitLangModelDownloaded(srcMlKit)
                if (alreadyTarget && alreadySource) {
                    val ok = MlKitModelState(
                        status = MlKitModelStatus.DOWNLOADED,
                        messageFa = "مدل ترجمه عصبی آفلاین ($srcLabel ← $dstLabel) از قبل نصب و آماده است."
                    )
                    _mlKitModelState.value = ok
                    return@withContext Result.success(ok)
                }

                val requiredCodes = buildList {
                    if (!alreadySource) add(srcMlKit)
                    if (!alreadyTarget) add(targetMlKit)
                }.distinct()

                val conditions = DownloadConditions.Builder().apply {
                    if (requireWifi) requireWifi()
                }.build()

                val remoteManager = RemoteModelManager.getInstance()
                val startedAtMs = System.currentTimeMillis()

                _mlKitModelState.value = MlKitModelState(
                    status = MlKitModelStatus.DOWNLOADING,
                    messageFa = "در حال اتصال به سرور Google ML Kit برای دانلود $srcLabel ← $dstLabel (~۳۰ مگابایت)..."
                )

                val downloadResult = withTimeoutOrNull(MLKIT_DOWNLOAD_TIMEOUT_MS) {
                    coroutineScope {
                        val completedSignal = CompletableDeferred<Throwable?>()

                        // Trigger direct RemoteModelManager downloads for each missing language model
                        val downloadJob = launch {
                            var failure: Throwable? = null
                            for (code in requiredCodes) {
                                val model = TranslateRemoteModel.Builder(code).build()
                                val stepErr = suspendCancellableCoroutine<Throwable?> { cont ->
                                    remoteManager.download(model, conditions)
                                        .addOnSuccessListener {
                                            mlKitDownloadedCache[code] = true
                                            if (cont.isActive) cont.resume(null)
                                        }
                                        .addOnFailureListener { exc ->
                                            if (cont.isActive) cont.resume(exc)
                                        }
                                        .addOnCanceledListener {
                                            if (cont.isActive) {
                                                cont.resume(IllegalStateException("دانلود توسط سیستم لغو شد."))
                                            }
                                        }
                                }
                                if (stepErr != null) {
                                    failure = stepErr
                                    break
                                }
                            }
                            completedSignal.complete(failure)
                        }

                        // Parallel progress updater + DownloadManager completion poller so a missed broadcast never hangs forever
                        val monitorJob = launch {
                            while (isActive && !completedSignal.isCompleted) {
                                delay(2_500L)
                                val elapsedSec = ((System.currentTimeMillis() - startedAtMs) / 1000L).coerceAtLeast(1L)
                                val allPresent = requiredCodes.all { isMlKitLangModelDownloaded(it) }
                                if (allPresent) {
                                    completedSignal.complete(null)
                                    break
                                }
                                _mlKitModelState.value = MlKitModelState(
                                    status = MlKitModelStatus.DOWNLOADING,
                                    messageFa = "در حال دریافت مدل آفلاین $srcLabel ← $dstLabel (~۳۰ مگابایت)... ($elapsedSec ثانیه)"
                                )
                            }
                        }

                        try {
                            completedSignal.await()
                        } finally {
                            monitorJob.cancel()
                            downloadJob.cancel()
                        }
                    }
                }

                // Final disk check in case download finished right around timeout boundary
                val verifiedReady = isMlKitLangModelDownloaded(targetMlKit) &&
                    ((srcMlKit == TranslateLanguage.ENGLISH) || isMlKitLangModelDownloaded(srcMlKit))

                if (verifiedReady || (downloadResult == null && isMlKitLangModelDownloaded(targetMlKit))) {
                    mlKitDownloadedCache[targetMlKit] = true
                    mlKitDownloadedCache[srcMlKit] = true
                    clearCache()
                    val ok = MlKitModelState(
                        status = MlKitModelStatus.DOWNLOADED,
                        messageFa = "مدل ترجمه عصبی آفلاین ($srcLabel ← $dstLabel) با موفقیت دانلود و فعال شد ✓"
                    )
                    _mlKitModelState.value = ok
                    Result.success(ok)
                } else if (downloadResult == null) {
                    val timeoutMsg = "دانلود مدل آفلاین پس از ۶۰ ثانیه تکمیل نشد. سیستم DownloadManager اندروید یا دسترسی به سرور Google ML Kit پاسخ نداد؛ اتصال فیلترشکن (VPN) و اینترنت را بررسی کرده و دوباره تلاش کنید."
                    val failed = MlKitModelState(
                        status = MlKitModelStatus.NOT_DOWNLOADED,
                        messageFa = timeoutMsg
                    )
                    _mlKitModelState.value = failed
                    Result.failure(IllegalStateException(timeoutMsg))
                } else {
                    val cleanDetail = downloadResult.message?.take(120) ?: "خطای شبکه"
                    val failed = MlKitModelState(
                        status = MlKitModelStatus.NOT_DOWNLOADED,
                        messageFa = "دانلود مدل ترجمه ناموفق بود: $cleanDetail"
                    )
                    _mlKitModelState.value = failed
                    Result.failure(downloadResult)
                }
            } catch (ce: CancellationException) {
                cancelMlKitDownloadState()
                throw ce
            } catch (t: Throwable) {
                val failed = MlKitModelState(
                    status = MlKitModelStatus.NOT_DOWNLOADED,
                    messageFa = "امکان دانلود مدل ML Kit وجود ندارد: ${t.message?.take(120) ?: "خطای نامشخص"}"
                )
                _mlKitModelState.value = failed
                Result.failure(IllegalStateException(failed.messageFa, t))
            }
        }

    suspend fun deleteMlKitPersianModel(targetLanguage: String = "Persian"): Result<MlKitModelState> = withContext(Dispatchers.IO) {
        try {
            val targetCode = toMlKitLangCode(targetLanguage) ?: TranslateLanguage.PERSIAN
            val model = TranslateRemoteModel.Builder(targetCode).build()
            val err = withTimeoutOrNull(10_000L) {
                suspendCancellableCoroutine<Throwable?> { cont ->
                    RemoteModelManager.getInstance().deleteDownloadedModel(model)
                        .addOnSuccessListener { if (cont.isActive) cont.resume(null) }
                        .addOnFailureListener { exc -> if (cont.isActive) cont.resume(exc) }
                        .addOnCanceledListener { if (cont.isActive) cont.resume(IllegalStateException("عملیات لغو شد")) }
                }
            }
            mlKitDownloadedCache[targetCode] = false
            mlKitTranslator?.close()
            mlKitTranslator = null
            mlKitActivePair = null
            clearCache()
            if (err != null) {
                Result.failure(err)
            } else {
                val state = MlKitModelState(
                    status = MlKitModelStatus.NOT_DOWNLOADED,
                    messageFa = "مدل ترجمه آفلاین حذف شد."
                )
                _mlKitModelState.value = state
                Result.success(state)
            }
        } catch (t: Throwable) {
            Result.failure(t)
        }
    }

    private fun toMlKitLangCode(langName: String): String? {
        return when (langName.trim().lowercase()) {
            "english", "en", "auto" -> TranslateLanguage.ENGLISH
            "persian", "farsi", "fa" -> TranslateLanguage.PERSIAN
            "arabic", "ar" -> TranslateLanguage.ARABIC
            "turkish", "tr" -> TranslateLanguage.TURKISH
            "french", "fr" -> TranslateLanguage.FRENCH
            "german", "de" -> TranslateLanguage.GERMAN
            "spanish", "es" -> TranslateLanguage.SPANISH
            "russian", "ru" -> TranslateLanguage.RUSSIAN
            "japanese", "ja" -> TranslateLanguage.JAPANESE
            else -> null
        }
    }

    private fun getOrCreateMlKitTranslator(sourceLanguage: String, targetLanguage: String): Translator {
        val src = toMlKitLangCode(sourceLanguage) ?: TranslateLanguage.ENGLISH
        val dst = toMlKitLangCode(targetLanguage) ?: TranslateLanguage.PERSIAN
        val pair = src to dst
        if (mlKitActivePair == pair && mlKitTranslator != null) {
            return mlKitTranslator!!
        }
        mlKitTranslator?.close()
        val options = TranslatorOptions.Builder()
            .setSourceLanguage(src)
            .setTargetLanguage(dst)
            .build()
        return Translation.getClient(options).also {
            mlKitTranslator = it
            mlKitActivePair = pair
        }
    }

    fun clearCache() {
        synchronized(lruCache) { lruCache.clear() }
        synchronized(recentDialogueHistory) { recentDialogueHistory.clear() }
        gtxConsecutiveFailures = 0
        gtxCooldownUntilMs = 0L
        geminiConsecutiveFailures = 0
        geminiCooldownUntilMs = 0L
        lastOnlineErrorReason = null
    }

    fun getCacheSize(): Int = synchronized(lruCache) { lruCache.size }

    private fun snapshotRecentDialogue(): List<Pair<String, String>> =
        synchronized(recentDialogueHistory) { recentDialogueHistory.toList() }

    private fun recordRecentDialogue(source: String, translated: String, zoneGroup: ZoneGroup) {
        if (zoneGroup != ZoneGroup.SUBTITLE) return
        if (source.length < 4 || translated.length < 2) return
        synchronized(recentDialogueHistory) {
            if (recentDialogueHistory.lastOrNull()?.first == source) return
            if (recentDialogueHistory.size >= 2) recentDialogueHistory.removeFirst()
            recentDialogueHistory.addLast(source to translated)
        }
    }

    suspend fun translate(
        sourceText: String,
        settings: AppSettingsState,
        customGlossary: List<GlossaryEntity>,
        zoneGroup: ZoneGroup = ZoneGroup.SUBTITLE
    ): TranslationResult {
        val clean = preprocessOcrInputForTranslation(sourceText)
        if (clean.isEmpty()) {
            return TranslationResult.Error("متن ورودی برای ترجمه خالی است.", settings.translationEngine)
        }

        val srcIso = toIsoLangCode(settings.sourceLanguage, "en")
        val dstIso = toIsoLangCode(settings.targetLanguage, "fa")
        if (srcIso != "auto" && srcIso == dstIso) {
            return TranslationResult.Success(clean, fromCache = true, engineUsed = settings.translationEngine)
        }

        val glossarySig = "${settings.isGamingGlossaryEnabled}|${settings.preserveCharacterAndLocationNames}|${customGlossary.size}|${customGlossary.hashCode()}"
        val cacheKey = "${settings.translationEngine.id}|${settings.sourceLanguage}|${settings.targetLanguage}|${zoneGroup.id}|$glossarySig|$clean"

        synchronized(lruCache) {
            lruCache[cacheKey]?.let { cached ->
                return TranslationResult.Success(cached, fromCache = true, engineUsed = settings.translationEngine)
            }
        }

        // Preserve character & location proper nouns with reversible tokens before translation
        val (maskedText, restoreMap) = applyNamePreservationTokens(
            text = clean,
            customGlossary = customGlossary,
            enabled = settings.preserveCharacterAndLocationNames
        )

        val rawResult = when (settings.translationEngine) {
            TranslationEngineType.SMART_AUTO -> translateSmartAuto(
                original = clean,
                maskedText = maskedText,
                restoreMap = restoreMap,
                settings = settings,
                customGlossary = customGlossary,
                zoneGroup = zoneGroup
            )

            TranslationEngineType.OFFLINE_PACK -> translateWithOfflinePack(
                original = clean,
                masked = maskedText,
                restoreMap = restoreMap,
                settings = settings,
                customGlossary = customGlossary
            )

            TranslationEngineType.USER_OPENAI_API -> translateWithOpenAiApi(
                maskedText = maskedText,
                restoreMap = restoreMap,
                settings = settings,
                customGlossary = customGlossary,
                zoneGroup = zoneGroup
            )

            TranslationEngineType.USER_GEMINI_API -> translateWithGeminiApi(
                maskedText = maskedText,
                restoreMap = restoreMap,
                settings = settings,
                customGlossary = customGlossary,
                zoneGroup = zoneGroup
            )
        }

        val isPersianTarget = isPersianLanguage(settings.targetLanguage)
        val result = when (rawResult) {
            is TranslationResult.Success -> {
                val polished = postProcessTranslatedSubtitle(
                    text = rawResult.translatedText,
                    targetLanguage = settings.targetLanguage
                )
                if (isPersianTarget && !isPurePersianOutput(polished)) {
                    TranslationResult.Error(
                        "ترجمه فارسی معتبر و بدون حروف انگلیسی برای این عبارت به دست نیامد.",
                        rawResult.engineUsed
                    )
                } else if (polished.isEmpty()) {
                    TranslationResult.Error(
                        "متن ترجمه‌شده خالی است.",
                        rawResult.engineUsed
                    )
                } else {
                    rawResult.copy(translatedText = polished)
                }
            }
            is TranslationResult.Error -> rawResult
        }

        if (result is TranslationResult.Success) {
            synchronized(lruCache) {
                lruCache[cacheKey] = result.translatedText
            }
            recordRecentDialogue(clean, result.translatedText, zoneGroup)
        }
        return result
    }

    private fun applyNamePreservationTokens(
        text: String,
        customGlossary: List<GlossaryEntity>,
        enabled: Boolean
    ): Pair<String, Map<String, String>> {
        if (!enabled) return text to emptyMap()

        var working = text
        val restoreMap = LinkedHashMap<String, String>()
        var idx = 0

        // Mask ONLY user-defined character/location names before neural translation.
        // Built-in game names are transliterated cleanly in post-processing without breaking sentence grammar.
        val customNames = customGlossary
            .filter { it.isCharacterOrLocation && it.sourceEn.trim().length >= 3 }
            .sortedByDescending { it.sourceEn.trim().length }
        for (entry in customNames) {
            val name = entry.sourceEn.trim()
            val targetFa = entry.targetFa.trim()
            // Only mask names that have an explicit Persian target; otherwise let the model transliterate cleanly into Persian script.
            if (targetFa.none { ch -> ch in '\u0600'..'\u06FF' }) continue
            if (!working.contains(name, ignoreCase = true)) continue
            val regex = Regex("(?i)\\b${Regex.escape(name)}\\b")
            if (regex.containsMatchIn(working)) {
                val token = "__XSUBN${idx}__"
                restoreMap[token] = targetFa
                working = regex.replace(working, token)
                idx++
            }
        }
        return working to restoreMap
    }

    private fun restoreTokens(translated: String, restoreMap: Map<String, String>): String {
        var out = translated
        restoreMap.forEach { (token, originalOrTarget) ->
            val idx = token.removePrefix("__XSUBN").removeSuffix("__")
            val looseTokenRegex = Regex("(?i)_*\\s*xsubn\\s*$idx\\s*_*")
            out = if (out.contains(token)) {
                out.replace(token, originalOrTarget)
            } else {
                looseTokenRegex.replace(out, originalOrTarget)
            }
        }
        return out
    }

    private suspend fun translateWithOfflinePack(
        original: String,
        masked: String,
        restoreMap: Map<String, String>,
        settings: AppSettingsState,
        customGlossary: List<GlossaryEntity>
    ): TranslationResult {
        val isPersianTarget = settings.targetLanguage.equals("Persian", ignoreCase = true) ||
            settings.targetLanguage.equals("Farsi", ignoreCase = true) ||
            settings.targetLanguage.equals("fa", ignoreCase = true)

        if (isPersianTarget) {
            val lowerMasked = masked.lowercase()

            // 1. Check downloaded phrases first
            downloadedPhrases[lowerMasked]?.let { hit ->
                return TranslationResult.Success(
                    translatedText = restoreTokens(hit, restoreMap),
                    fromCache = false,
                    engineUsed = TranslationEngineType.OFFLINE_PACK
                )
            }

            // 2. Check custom glossary exact match
            customGlossary.firstOrNull { it.sourceEn.equals(original, ignoreCase = true) }?.let { entry ->
                return TranslationResult.Success(
                    translatedText = entry.targetFa,
                    fromCache = false,
                    engineUsed = TranslationEngineType.OFFLINE_PACK
                )
            }
        }

        // 3. If ML Kit neural model is downloaded for this language pair, run full-sentence offline translation
        val mlKitOut = tryTranslateWithMlKit(
            text = masked,
            sourceLanguage = settings.sourceLanguage,
            targetLanguage = settings.targetLanguage
        )?.takeIf { it.isNotBlank() }
        if (mlKitOut != null) {
            var refined: String = mlKitOut
            if (isPersianTarget) {
                customGlossary.filter { !it.isCharacterOrLocation }.sortedByDescending { it.sourceEn.length }.forEach { item ->
                    if (!refined.contains(item.sourceEn, ignoreCase = true)) return@forEach
                    val regex = Regex("(?i)\\b${Regex.escape(item.sourceEn)}\\b")
                    if (regex.containsMatchIn(refined)) {
                        refined = regex.replace(refined, item.targetFa)
                    }
                }
            }
            return TranslationResult.Success(
                translatedText = restoreTokens(refined, restoreMap),
                fromCache = false,
                engineUsed = TranslationEngineType.OFFLINE_PACK
            )
        }

        if (!isPersianTarget) {
            return TranslationResult.Error(
                "برای ترجمه آفلاین به «${TargetLanguageOption.fromValue(settings.targetLanguage).titleFa}» ابتدا مدل ML Kit این زبان را دانلود کنید یا موتور «هوشمند آنلاین» را انتخاب نمایید.",
                TranslationEngineType.OFFLINE_PACK
            )
        }

        // 4. Custom glossary + downloaded terms + Persian GamingDictionary fallback (only if 100% pure Persian)
        var working = masked
        customGlossary.filter { !it.isCharacterOrLocation }.sortedByDescending { it.sourceEn.length }.forEach { item ->
            if (!working.contains(item.sourceEn, ignoreCase = true)) return@forEach
            val regex = Regex("(?i)\\b${Regex.escape(item.sourceEn)}\\b")
            if (regex.containsMatchIn(working)) {
                working = regex.replace(working, item.targetFa)
            }
        }

        downloadedTerms.entries.sortedByDescending { it.key.length }.forEach { (en, fa) ->
            if (!working.contains(en, ignoreCase = true)) return@forEach
            val regex = Regex("(?i)\\b${Regex.escape(en)}\\b")
            if (regex.containsMatchIn(working)) {
                working = regex.replace(working, fa)
            }
        }

        val (fallback, matchedDictionary) = if (settings.isGamingGlossaryEnabled) {
            GamingDictionary.translateOfflineWithMatchInfo(working)
        } else {
            working to false
        }
        val restored = restoreTokens(fallback, restoreMap)
        val cleanedPersian = postProcessTranslatedSubtitle(restored, settings.targetLanguage)
        val hasLeftoverEnglish = restored.count { it in 'A'..'Z' || it in 'a'..'z' } >
            (restored.count { it in '\u0600'..'\u06FF' } / 4)

        if ((!matchedDictionary && working == masked) || !isPurePersianOutput(cleanedPersian) || hasLeftoverEnglish) {
            return TranslationResult.Error(
                if (settings.translationEngine == TranslationEngineType.SMART_AUTO) {
                    "ترجمه فوری آنلاین یا مدل آفلاین ML Kit برای این جمله در دسترس نیست."
                } else {
                    "این جمله در واژه‌نامه آفلاین نیست؛ برای ترجمه کامل آفلاین، مدل عصبی ML Kit را دانلود کنید."
                },
                settings.translationEngine
            )
        }
        return TranslationResult.Success(
            translatedText = cleanedPersian,
            fromCache = false,
            engineUsed = TranslationEngineType.OFFLINE_PACK
        )
    }

    private suspend fun translateSmartAuto(
        original: String,
        maskedText: String,
        restoreMap: Map<String, String>,
        settings: AppSettingsState,
        customGlossary: List<GlossaryEntity>,
        zoneGroup: ZoneGroup = ZoneGroup.SUBTITLE
    ): TranslationResult {
        // 1. Exact phrase/custom glossary match for ultra-fast consistent gaming phrasing
        val isPersianTarget = settings.targetLanguage.equals("Persian", ignoreCase = true) ||
            settings.targetLanguage.equals("Farsi", ignoreCase = true) ||
            settings.targetLanguage.equals("fa", ignoreCase = true)

        if (isPersianTarget) {
            downloadedPhrases[maskedText.lowercase()]?.let { hit ->
                return TranslationResult.Success(
                    translatedText = restoreTokens(hit, restoreMap),
                    fromCache = false,
                    engineUsed = TranslationEngineType.SMART_AUTO
                )
            }
            customGlossary.firstOrNull { it.sourceEn.equals(original, ignoreCase = true) }?.let { entry ->
                return TranslationResult.Success(
                    translatedText = entry.targetFa,
                    fromCache = false,
                    engineUsed = TranslationEngineType.SMART_AUTO
                )
            }
        }

        // 2. Hedged parallel race on default endpoint: Gemini starts immediately at t=0,
        // GTX fires at t=220ms if Gemini hasn't finished yet (or instantly if Gemini fails/is on cooldown).
        // First valid result wins immediately and cancels the slower request.
        val isDefaultEndpoint = onlineTranslateEndpointBase.startsWith("https://translate.googleapis.com")
        if (isDefaultEndpoint) {
            raceGeminiAndOnlineHedged(
                original = original,
                maskedText = maskedText,
                restoreMap = restoreMap,
                settings = settings,
                customGlossary = customGlossary,
                zoneGroup = zoneGroup,
                isPersianTarget = isPersianTarget
            )?.let { return it }
        } else {
            // Non-default endpoint (e.g., custom proxy or local unit-test mock server) stays direct.
            val onlineTranslated = translateViaOnlineNeuralService(
                maskedText = maskedText,
                sourceLang = settings.sourceLanguage,
                targetLang = settings.targetLanguage
            )
            if (!onlineTranslated.isNullOrBlank()) {
                val polished = applyGlossaryAndPolishOnline(
                    onlineTranslated = onlineTranslated,
                    restoreMap = restoreMap,
                    settings = settings,
                    customGlossary = customGlossary,
                    isPersianTarget = isPersianTarget
                )
                if (!isPersianTarget || isValidPersianTranslation(polished, original)) {
                    return TranslationResult.Success(
                        translatedText = polished,
                        fromCache = false,
                        engineUsed = TranslationEngineType.SMART_AUTO
                    )
                }
            }
        }

        // 4. PRIORITY 3: Fast offline ML Kit neural fallback (~25ms) + Persian Gaming Post-Polisher
        val targetMlKitCode = toMlKitLangCode(settings.targetLanguage)
        if (targetMlKitCode != null && mlKitDownloadedCache[targetMlKitCode] == true) {
            val mlKitFast = tryTranslateWithMlKit(
                text = maskedText,
                sourceLanguage = settings.sourceLanguage,
                targetLanguage = settings.targetLanguage
            )?.takeIf { it.isNotBlank() }
            if (mlKitFast != null) {
                val restored = restoreTokens(mlKitFast, restoreMap)
                val gamingPolished = if (isPersianTarget) polishPersianGamingTranslation(restored) else restored
                if (!isPersianTarget || isValidPersianTranslation(gamingPolished, original)) {
                    return TranslationResult.Success(
                        translatedText = gamingPolished,
                        fromCache = false,
                        engineUsed = TranslationEngineType.SMART_AUTO
                    )
                }
            }
        }

        // 5. Seamless offline dictionary fallback
        return when (val offline = translateWithOfflinePack(
            original = original,
            masked = maskedText,
            restoreMap = restoreMap,
            settings = settings,
            customGlossary = customGlossary
        )) {
            is TranslationResult.Success -> offline.copy(engineUsed = TranslationEngineType.SMART_AUTO)
            is TranslationResult.Error -> {
                val netErr = lastOnlineErrorReason?.takeIf { it.isNotBlank() }
                val msg = if (netErr != null) {
                    "${offline.reasonFa} ($netErr)"
                } else {
                    offline.reasonFa
                }
                offline.copy(reasonFa = msg, engineUsed = TranslationEngineType.SMART_AUTO)
            }
        }
    }

    private fun applyGlossaryAndPolishOnline(
        onlineTranslated: String,
        restoreMap: Map<String, String>,
        settings: AppSettingsState,
        customGlossary: List<GlossaryEntity>,
        isPersianTarget: Boolean
    ): String {
        var refined: String = onlineTranslated
        if (isPersianTarget && settings.isGamingGlossaryEnabled) {
            customGlossary.filter { !it.isCharacterOrLocation }
                .sortedByDescending { it.sourceEn.length }
                .forEach { item ->
                    if (!refined.contains(item.sourceEn, ignoreCase = true)) return@forEach
                    val regex = Regex("(?i)\\b${Regex.escape(item.sourceEn)}\\b")
                    if (regex.containsMatchIn(refined)) {
                        refined = regex.replace(refined, item.targetFa)
                    }
                }
        }
        val restored = restoreTokens(refined, restoreMap)
        return if (isPersianTarget) polishPersianGamingTranslation(restored) else restored
    }

    private suspend fun raceGeminiAndOnlineHedged(
        original: String,
        maskedText: String,
        restoreMap: Map<String, String>,
        settings: AppSettingsState,
        customGlossary: List<GlossaryEntity>,
        zoneGroup: ZoneGroup,
        isPersianTarget: Boolean
    ): TranslationResult.Success? = coroutineScope {
        val winner = CompletableDeferred<TranslationResult.Success?>()
        val aiDone = CompletableDeferred<Unit>()
        val gtxDone = CompletableDeferred<Unit>()
        val recentContext = snapshotRecentDialogue()

        fun completeNullIfAllFinished() {
            if (aiDone.isCompleted && gtxDone.isCompleted && !winner.isCompleted) {
                winner.complete(null)
            }
        }

        val gtxJob = launch(Dispatchers.IO) {
            try {
                // Give Gemini a brief head start for natural dialogue phrasing; wake early if Gemini fails.
                withTimeoutOrNull(GEMINI_HEDGE_DELAY_MS) { aiDone.await() }
                if (winner.isCompleted) return@launch
                val onlineTranslated = translateViaOnlineNeuralService(
                    maskedText = maskedText,
                    sourceLang = settings.sourceLanguage,
                    targetLang = settings.targetLanguage
                )
                if (!onlineTranslated.isNullOrBlank()) {
                    val gamingPolished = applyGlossaryAndPolishOnline(
                        onlineTranslated = onlineTranslated,
                        restoreMap = restoreMap,
                        settings = settings,
                        customGlossary = customGlossary,
                        isPersianTarget = isPersianTarget
                    )
                    if (!isPersianTarget || isValidPersianTranslation(gamingPolished, original)) {
                        winner.complete(
                            TranslationResult.Success(
                                translatedText = gamingPolished,
                                fromCache = false,
                                engineUsed = TranslationEngineType.SMART_AUTO
                            )
                        )
                    }
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: Throwable) {
            } finally {
                gtxDone.complete(Unit)
                completeNullIfAllFinished()
            }
        }

        val aiJob = launch(Dispatchers.IO) {
            try {
                val aiTranslated = translateViaFirebaseAiFast(
                    text = original,
                    sourceLang = settings.sourceLanguage,
                    targetLang = settings.targetLanguage,
                    customGlossary = customGlossary,
                    glossaryEnabled = settings.isGamingGlossaryEnabled,
                    gameTitle = settings.currentGameTitle,
                    zoneGroup = zoneGroup,
                    recentContext = recentContext
                )
                if (!aiTranslated.isNullOrBlank() && (!isPersianTarget || isValidPersianTranslation(aiTranslated, original))) {
                    winner.complete(
                        TranslationResult.Success(
                            translatedText = aiTranslated,
                            fromCache = false,
                            engineUsed = TranslationEngineType.SMART_AUTO
                        )
                    )
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: Throwable) {
            } finally {
                aiDone.complete(Unit)
                completeNullIfAllFinished()
            }
        }

        try {
            winner.await()
        } finally {
            aiJob.cancel()
            gtxJob.cancel()
        }
    }

    private fun isValidPersianTranslation(candidate: String, original: String): Boolean {
        val persianCount = candidate.count { it in '\u0600'..'\u06FF' }
        val latinCount = candidate.count { it in 'A'..'Z' || it in 'a'..'z' }
        if (persianCount < 2) return false
        if (candidate.equals(original, ignoreCase = true)) return false
        // Reject partially translated outputs where >20% of letters are still Latin
        if (latinCount * 4 > persianCount) return false
        return true
    }

    private suspend fun translateViaFirebaseAiFast(
        text: String,
        sourceLang: String,
        targetLang: String,
        customGlossary: List<GlossaryEntity>,
        glossaryEnabled: Boolean,
        gameTitle: String = "",
        zoneGroup: ZoneGroup = ZoneGroup.SUBTITLE,
        recentContext: List<Pair<String, String>> = emptyList()
    ): String? {
        val now = System.currentTimeMillis()
        if (now < geminiCooldownUntilMs) return null
        val isPersian = isPersianLanguage(targetLang)
        val model = if (isPersian) fastPersianGeminiTranslator else fastGenericGeminiTranslator
        model ?: return null

        val promptSpec = TranslationPromptEngine.buildPrompt(
            sourceText = text,
            sourceLanguage = sourceLang,
            targetLanguage = targetLang,
            gamingGlossaryEnabled = glossaryEnabled,
            customGlossary = customGlossary,
            preservePlaceholderTokens = false,
            gameTitle = gameTitle,
            zoneGroup = zoneGroup,
            recentContext = recentContext
        )
        val requestPrompt = if (isPersian) {
            val hints = TranslationPromptEngine.buildGlossaryHints(
                isPersian = true,
                gamingGlossaryEnabled = glossaryEnabled,
                customGlossary = customGlossary,
                gameTitle = gameTitle
            )
            val zoneHint = TranslationPromptEngine.buildZoneToneHint(zoneGroup, gameTitle)
            buildString {
                append("Context: ").append(zoneHint).append('\n')
                if (hints.isNotEmpty()) {
                    append(hints).append('\n')
                }
                append(promptSpec.userMessage)
            }
        } else {
            "${promptSpec.systemInstruction}\n${promptSpec.userMessage}"
        }

        return try {
            val rawOut = withTimeoutOrNull(4_000L) {
                model.generateContent(requestPrompt).text?.trim()
            }?.takeIf { it.isNotBlank() }
            if (rawOut == null) {
                geminiConsecutiveFailures++
                lastOnlineErrorReason = "تایم‌اوت یا پاسخ خالی Gemini"
                val cooldownMs = if (geminiConsecutiveFailures >= 2) GEMINI_EXTENDED_COOLDOWN_MS else CLOUD_COOLDOWN_MS
                geminiCooldownUntilMs = System.currentTimeMillis() + cooldownMs
                null
            } else {
                geminiConsecutiveFailures = 0
                geminiCooldownUntilMs = 0L
                TranslationPromptEngine.sanitizeLlmOutput(rawOut, targetLang).takeIf { it.isNotBlank() }
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            geminiConsecutiveFailures++
            val errMsg = t.message.orEmpty()
            lastOnlineErrorReason = "خطای Gemini: ${errMsg.take(60).ifBlank { t.javaClass.simpleName }}"
            val isLongLivedGeminiError = listOf(
                "403", "404", "429", "appcheck", "app check", "permission_denied",
                "quota", "api key", "unauthenticated", "not found", "placeholder"
            ).any { errMsg.contains(it, ignoreCase = true) }
            val cooldownMs = when {
                isLongLivedGeminiError -> GEMINI_CONFIG_OR_QUOTA_COOLDOWN_MS
                geminiConsecutiveFailures >= 2 -> GEMINI_EXTENDED_COOLDOWN_MS
                else -> CLOUD_COOLDOWN_MS
            }
            geminiCooldownUntilMs = System.currentTimeMillis() + cooldownMs
            null
        }
    }

    private suspend fun translateViaOnlineNeuralService(
        maskedText: String,
        sourceLang: String,
        targetLang: String
    ): String? = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        val isDefaultEndpoint = onlineTranslateEndpointBase.startsWith("https://translate.googleapis.com")
        if (isDefaultEndpoint && now < gtxCooldownUntilMs) {
            return@withContext null
        }

        val sl = toIsoLangCode(sourceLang, "en")
        val tl = toIsoLangCode(targetLang, "fa")
        val encoded = java.net.URLEncoder.encode(maskedText, "UTF-8")
        var sawRateLimit = false

        // 1. Primary ultra-fast GTX endpoint (cooperatively cancellable)
        try {
            val gtxUrl = "$onlineTranslateEndpointBase?client=gtx&sl=$sl&tl=$tl&dt=t&q=$encoded"
            val req = Request.Builder()
                .url(gtxUrl)
                .header("User-Agent", "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/126.0 Mobile Safari/537.36")
                .get()
                .build()
            val reply = executeCancellable(req)
            if (reply.isSuccessful) {
                val parsed = parseGtxResponse(reply.body)
                if (!parsed.isNullOrBlank()) {
                    gtxConsecutiveFailures = 0
                    gtxCooldownUntilMs = 0L
                    return@withContext parsed
                }
            } else if (reply.code == 429) {
                sawRateLimit = true
                lastOnlineErrorReason = "محدودیت موقت سرویس ترجمه (429)"
            } else {
                lastOnlineErrorReason = "پاسخ HTTP ${reply.code} از سرویس ترجمه GTX"
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            lastOnlineErrorReason = "خطای اتصال GTX: ${e.message?.take(60) ?: e.javaClass.simpleName}"
        }

        // 2. Fast secondary Chrome-dict endpoint when primary GTX is throttled or blocked
        if (isDefaultEndpoint) {
            try {
                val backupUrl = "https://clients5.google.com/translate_a/t?client=dict-chrome-ex&sl=$sl&tl=$tl&q=$encoded"
                val req = Request.Builder()
                    .url(backupUrl)
                    .header("User-Agent", "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/126.0 Mobile Safari/537.36")
                    .get()
                    .build()
                val reply = executeCancellable(req)
                if (reply.isSuccessful) {
                    val parsed = parseChromeDictResponse(reply.body)
                    if (!parsed.isNullOrBlank()) {
                        gtxConsecutiveFailures = 0
                        gtxCooldownUntilMs = 0L
                        return@withContext parsed
                    }
                } else if (reply.code == 429) {
                    sawRateLimit = true
                    lastOnlineErrorReason = "محدودیت موقت سرویس ترجمه (429)"
                } else {
                    lastOnlineErrorReason = "پاسخ HTTP ${reply.code} از سرویس ترجمه"
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                lastOnlineErrorReason = "خطای اتصال ترجمه آنلاین: ${e.message?.take(60) ?: e.javaClass.simpleName}"
            }

            gtxConsecutiveFailures = (gtxConsecutiveFailures + 1).coerceAtMost(6)
            when {
                sawRateLimit -> {
                    gtxCooldownUntilMs = System.currentTimeMillis() + RATE_LIMIT_COOLDOWN_MS
                }
                gtxConsecutiveFailures >= 3 -> {
                    gtxCooldownUntilMs = System.currentTimeMillis() + CLOUD_COOLDOWN_MS
                }
            }
        }
        null
    }

    private fun parseGtxResponse(rawJson: String): String? {
        return try {
            val outer = JSONArray(rawJson)
            val segments = outer.optJSONArray(0) ?: return null
            val sb = StringBuilder()
            for (i in 0 until segments.length()) {
                val part = segments.optJSONArray(i)?.optString(0).orEmpty()
                if (part.isNotEmpty()) sb.append(part)
            }
            sb.toString().trim().takeIf { it.isNotEmpty() }
        } catch (_: Exception) {
            null
        }
    }

    private fun parseChromeDictResponse(rawJson: String): String? {
        return try {
            val arr = JSONArray(rawJson)
            if (arr.length() == 0) return null
            val first = arr.opt(0)
            when (first) {
                is String -> first.trim().takeIf { it.isNotEmpty() }
                is JSONArray -> first.optString(0).trim().takeIf { it.isNotEmpty() }
                else -> null
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun toIsoLangCode(langName: String, fallback: String): String {
        return when (langName.trim().lowercase()) {
            "auto" -> "auto"
            "english", "en" -> "en"
            "persian", "farsi", "fa" -> "fa"
            "arabic", "ar" -> "ar"
            "kurdish", "ckb" -> "ckb"
            "japanese", "ja" -> "ja"
            "spanish", "es" -> "es"
            "french", "fr" -> "fr"
            "german", "de" -> "de"
            "russian", "ru" -> "ru"
            "turkish", "tr" -> "tr"
            else -> fallback
        }
    }

    private suspend fun tryTranslateWithMlKit(
        text: String,
        sourceLanguage: String = "English",
        targetLanguage: String = "Persian"
    ): String? {
        val targetCode = toMlKitLangCode(targetLanguage) ?: return null
        return try {
            val isDownloaded = mlKitDownloadedCache[targetCode] ?: isMlKitLangModelDownloaded(targetCode)
            if (!isDownloaded) return null
            val translator = getOrCreateMlKitTranslator(sourceLanguage, targetLanguage)
            withTimeoutOrNull(1_800L) {
                suspendCancellableCoroutine<String?> { cont ->
                    translator.translate(text)
                        .addOnSuccessListener { translated ->
                            if (cont.isActive) cont.resume(translated.trim())
                        }
                        .addOnFailureListener {
                            if (cont.isActive) cont.resume(null)
                        }
                        .addOnCanceledListener {
                            if (cont.isActive) cont.resume(null)
                        }
                }
            }
        } catch (_: Throwable) {
            null
        }
    }

    private suspend fun translateWithOpenAiApi(
        maskedText: String,
        restoreMap: Map<String, String>,
        settings: AppSettingsState,
        customGlossary: List<GlossaryEntity>,
        zoneGroup: ZoneGroup = ZoneGroup.SUBTITLE
    ): TranslationResult = withContext(Dispatchers.IO) {
        val key = settings.userApiKey.trim()
        if (key.isEmpty()) {
            return@withContext TranslationResult.Error(
                "کلید API برای مترجم OpenAI تنظیم نشده است. در تنظیمات کلید معتبر وارد کنید یا مترجم آفلاین را برگزینید.",
                TranslationEngineType.USER_OPENAI_API
            )
        }

        val endpoint = settings.userApiEndpoint.trim().ifEmpty {
            "https://api.openai.com/v1/chat/completions"
        }
        val model = settings.userApiModel.trim().ifEmpty { "gpt-4o-mini" }

        val promptSpec = TranslationPromptEngine.buildPrompt(
            sourceText = maskedText,
            sourceLanguage = settings.sourceLanguage,
            targetLanguage = settings.targetLanguage,
            gamingGlossaryEnabled = settings.isGamingGlossaryEnabled,
            customGlossary = customGlossary,
            preservePlaceholderTokens = restoreMap.isNotEmpty(),
            gameTitle = settings.currentGameTitle,
            zoneGroup = zoneGroup,
            recentContext = snapshotRecentDialogue()
        )

        val payload = JSONObject().apply {
            put("model", model)
            put("temperature", 0.1)
            put("max_tokens", 180)
            put(
                "messages",
                JSONArray().apply {
                    put(JSONObject().apply {
                        put("role", "system")
                        put("content", promptSpec.systemInstruction)
                    })
                    put(JSONObject().apply {
                        put("role", "user")
                        put("content", promptSpec.userMessage)
                    })
                }
            )
        }

        try {
            val body = payload.toString().toRequestBody("application/json; charset=utf-8".toMediaType())
            val req = Request.Builder()
                .url(endpoint)
                .header("Authorization", "Bearer $key")
                .header("Content-Type", "application/json")
                .post(body)
                .build()

            val reply = executeCancellable(req)
            val rawBody = reply.body
            if (!reply.isSuccessful) {
                val apiErr = parseApiErrorMessage(rawBody)
                return@withContext TranslationResult.Error(
                    "خطای سرویس API (کد ${reply.code}): $apiErr",
                    TranslationEngineType.USER_OPENAI_API
                )
            }
            val root = JSONObject(rawBody)
            val rawContent = root.getJSONArray("choices")
                .getJSONObject(0)
                .getJSONObject("message")
                .getString("content")
                .trim()
            val cleaned = TranslationPromptEngine.sanitizeLlmOutput(rawContent, settings.targetLanguage)
            if (cleaned.isEmpty()) {
                TranslationResult.Error("متن قابل ترجمه معتبر از مترجم API دریافت نشد.", TranslationEngineType.USER_OPENAI_API)
            } else {
                TranslationResult.Success(
                    translatedText = restoreTokens(cleaned, restoreMap),
                    fromCache = false,
                    engineUsed = TranslationEngineType.USER_OPENAI_API
                )
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            TranslationResult.Error(
                "خطا در اتصال به مترجم آنلاین: ${e.message ?: "خطای شبکه"}",
                TranslationEngineType.USER_OPENAI_API
            )
        }
    }

    private suspend fun translateWithGeminiApi(
        maskedText: String,
        restoreMap: Map<String, String>,
        settings: AppSettingsState,
        customGlossary: List<GlossaryEntity>,
        zoneGroup: ZoneGroup = ZoneGroup.SUBTITLE
    ): TranslationResult = withContext(Dispatchers.IO) {
        val key = settings.userApiKey.trim()
        if (key.isEmpty()) {
            return@withContext TranslationResult.Error(
                "کلید Gemini API در تنظیمات وارد نشده است.",
                TranslationEngineType.USER_GEMINI_API
            )
        }

        val model = settings.userApiModel.trim().ifEmpty { "gemini-3.5-flash-lite" }
        val url = "https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent?key=$key"
        val promptSpec = TranslationPromptEngine.buildPrompt(
            sourceText = maskedText,
            sourceLanguage = settings.sourceLanguage,
            targetLanguage = settings.targetLanguage,
            gamingGlossaryEnabled = settings.isGamingGlossaryEnabled,
            customGlossary = customGlossary,
            preservePlaceholderTokens = restoreMap.isNotEmpty(),
            gameTitle = settings.currentGameTitle,
            zoneGroup = zoneGroup,
            recentContext = snapshotRecentDialogue()
        )

        val payload = JSONObject().apply {
            put(
                "system_instruction",
                JSONObject().apply {
                    put(
                        "parts",
                        JSONArray().apply {
                            put(JSONObject().apply { put("text", promptSpec.systemInstruction) })
                        }
                    )
                }
            )
            put(
                "contents",
                JSONArray().apply {
                    put(
                        JSONObject().apply {
                            put("role", "user")
                            put(
                                "parts",
                                JSONArray().apply {
                                    put(JSONObject().apply { put("text", promptSpec.userMessage) })
                                }
                            )
                        }
                    )
                }
            )
            put(
                "generationConfig",
                JSONObject().apply {
                    put("temperature", 0.1)
                    put("maxOutputTokens", 180)
                }
            )
        }

        try {
            val body = payload.toString().toRequestBody("application/json; charset=utf-8".toMediaType())
            val req = Request.Builder().url(url).post(body).build()
            val reply = executeCancellable(req)
            val rawBody = reply.body
            if (!reply.isSuccessful) {
                val apiErr = parseApiErrorMessage(rawBody)
                return@withContext TranslationResult.Error(
                    "خطای Gemini API (کد ${reply.code}): $apiErr",
                    TranslationEngineType.USER_GEMINI_API
                )
            }
            val root = JSONObject(rawBody)
            val rawText = root.getJSONArray("candidates")
                .getJSONObject(0)
                .getJSONObject("content")
                .getJSONArray("parts")
                .getJSONObject(0)
                .getString("text")
                .trim()
            val cleaned = TranslationPromptEngine.sanitizeLlmOutput(rawText, settings.targetLanguage)
            if (cleaned.isEmpty()) {
                TranslationResult.Error("متن قابل ترجمه معتبر از Gemini دریافت نشد.", TranslationEngineType.USER_GEMINI_API)
            } else {
                TranslationResult.Success(
                    translatedText = restoreTokens(cleaned, restoreMap),
                    fromCache = false,
                    engineUsed = TranslationEngineType.USER_GEMINI_API
                )
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            TranslationResult.Error(
                "خطا در اتصال به Gemini API: ${e.message ?: "خطای شبکه"}",
                TranslationEngineType.USER_GEMINI_API
            )
        }
    }

    private fun parseApiErrorMessage(raw: String): String {
        return try {
            val json = JSONObject(raw)
            json.optJSONObject("error")?.optString("message")?.takeIf { it.isNotBlank() } ?: raw.take(120)
        } catch (_: Exception) {
            raw.take(120).ifEmpty { "نامشخص" }
        }
    }

    companion object {
        private val CONTRACTION_GLUE_REGEX = Regex("\\b([A-Za-z]+)\\s*'\\s*(t|s|m|re|ve|ll|d)\\b", RegexOption.IGNORE_CASE)
        private val SPACE_BEFORE_PUNCT_REGEX = Regex("\\s+([,.!?;:])")
        private val ZWNJ_MI_REGEX = Regex("(?<![\\u0600-\\u06FF])(ن?می)\\s+(شود|شوند|شوم|شوی|شویم|شوید|توانم|توانی|تواند|توانیم|توانید|توانند|کنم|کنی|کند|کنیم|کنید|کنند|خواهم|خواهی|خواهد|خواهیم|خواهید|خواهند|دارم|داری|دارد|داریم|دارید|دارند|باشم|باشی|باشد|باشیم|باشید|باشند|گویم|گویی|گوید|بریم|برو|بیا|رفت|آمد|کرد|شد)(?![\\u0600-\\u06FF])")
        private val ZWNJ_HA_REGEX = Regex("([\\u0600-\\u06FF])\\s+(های|ها)(?=\\s|[.!؟،؛:]|$)")
        private val LEFTOVER_TOKEN_REGEX = Regex("(?i)_*\\s*xsubn\\s*\\d+\\s*_*")
        private val STRAY_LATIN_TOKEN_REGEX = Regex("[A-Za-z]+(?:'[A-Za-z]+)*")
        private val STRAY_ASCII_NUM_REGEX = Regex("\\b[0-9]+(?:[.,:/-][0-9]+)*\\b")
        private val STRAY_JUNK_SYMBOLS_REGEX = Regex("[*_~`#|\\\\/{}\\[\\]<>@$%^&+=•●◆▪▫]+")

        fun preprocessOcrInputForTranslation(raw: String): String {
            val hasMultiLineChoices = raw.contains('\n') && raw.lines().count {
                Regex("^\\s*(?:[1-9]|\\[?[A-D]\\]?)\\s*[.)\\-]\\s*\\S+").containsMatchIn(it)
            } >= 2
            val cleaned = raw
                .replace('’', '\'')
                .replace('‘', '\'')
                .replace('“', '"')
                .replace('”', '"')
                .replace('—', '-')
                .replace('–', '-')
                .replace(CONTRACTION_GLUE_REGEX) { "${it.groupValues[1]}'${it.groupValues[2]}" }
                .replace(SPACE_BEFORE_PUNCT_REGEX) { it.groupValues[1] }
            return if (hasMultiLineChoices) {
                cleaned.lines().joinToString("\n") { it.replace(Regex("[ \\t]{2,}"), " ").trim() }.trim()
            } else {
                cleaned.replace(Regex("\\s{2,}"), " ").trim()
            }
        }

        fun isPersianLanguage(targetLanguage: String): Boolean {
            return targetLanguage.equals("Persian", ignoreCase = true) ||
                targetLanguage.equals("Farsi", ignoreCase = true) ||
                targetLanguage.equals("fa", ignoreCase = true)
        }

        fun isPurePersianOutput(text: String): Boolean {
            if (text.isBlank()) return false
            val persianCount = text.count { it in '\u0600'..'\u06FF' }
            if (persianCount < 2) return false
            if (text.any { it in 'A'..'Z' || it in 'a'..'z' }) return false
            return true
        }

        fun postProcessTranslatedSubtitle(text: String, targetLanguage: String): String {
            var out = TranslationPromptEngine.sanitizeLlmOutput(text, targetLanguage)
            if (out.isEmpty()) return out

            if (isPersianLanguage(targetLanguage)) {
                out = out
                    .replace(LEFTOVER_TOKEN_REGEX, " ")
                    .replace(STRAY_JUNK_SYMBOLS_REGEX, " ")

                // If the translator output contains ZERO Persian characters at all, it is an
                // untranslated English leak — reject it immediately instead of partially
                // transliterating stray words into broken Persian word-salad.
                if (out.none { it in '\u0600'..'\u06FF' }) {
                    return ""
                }

                // Transliterate leftover known game names and common HUD words inside Persian sentences
                if (out.any { it in 'A'..'Z' || it in 'a'..'z' }) {
                    for ((_, persianName, regex) in DEFAULT_GAME_NAME_MATCHERS) {
                        if (regex.containsMatchIn(out)) {
                            out = regex.replace(out, persianName)
                        }
                    }
                    for ((_, persianTerm, regex) in STRAY_HUD_WORD_MATCHERS) {
                        if (regex.containsMatchIn(out)) {
                            out = regex.replace(out, persianTerm)
                        }
                    }
                }

                val preserveNewlines = out.contains('\n')
                // Unconditionally strip ALL Latin letters & stray ASCII numbers when Persian target is active
                out = out
                    .replace(STRAY_LATIN_TOKEN_REGEX, " ")
                    .replace(STRAY_ASCII_NUM_REGEX, " ")
                    .replace(ZWNJ_MI_REGEX) { "${it.groupValues[1]}\u200c${it.groupValues[2]}" }
                    .replace(ZWNJ_HA_REGEX) { "${it.groupValues[1]}\u200c${it.groupValues[2]}" }
                    .replace(" ?", "؟")
                    .replace(" ؟", "؟")
                    .replace(" !", "!")
                    .replace(" ،", "،")
                    .replace(" .", ".")
                    .replace(Regex("([?!؟])\\1+"), "$1")
                out = if (preserveNewlines) {
                    out.lines()
                        .map { it.replace(Regex("[ \\t]{2,}"), " ").trim(' ', '-', '|', '،', '؛', '«', '»', '"', '\'').trim() }
                        .filter { it.isNotEmpty() }
                        .joinToString("\n")
                } else {
                    out.replace(Regex("\\s{2,}"), " ")
                        .trim(' ', '-', ':', '|', '،', '؛', '.', '«', '»', '"', '\'')
                        .trim()
                }

                if (out.count { it in '\u0600'..'\u06FF' } < 2) {
                    return ""
                }
            }
            return out
        }

        /**
         * Post-polisher for fallback machine translations (GTX / ML Kit) that converts stiff, literal
         * translations into natural Iranian gaming Persian phrasing.
         */
        fun polishPersianGamingTranslation(input: String): String {
            var out = input
            for ((regex, replacement) in PERSIAN_GAMING_POLISH_RULES) {
                if (regex.containsMatchIn(out)) {
                    out = regex.replace(out, replacement)
                }
            }
            return out.replace(Regex("\\s{2,}"), " ").trim()
        }

        private val PERSIAN_GAMING_POLISH_RULES: List<Pair<Regex, String>> = listOf(
            Regex("پوشش\\s+بگیرید") to "سنگر بگیرید",
            Regex("پوشش\\s+بگیر") to "سنگر بگیر",
            Regex("تحت\\s+پوشش\\s+بگیر") to "سنگر بگیر",
            Regex("^\\s*هدر\\s+رفته[.!؟]*\\s*$") to "کشته شدی",
            Regex("چرخ\\s+سلاح") to "منوی سلاح",
            Regex("بارگیری\\s+مجدد") to "خشاب‌گذاری",
            Regex("دوباره\\s+بارگذاری\\s+کنید") to "خشاب عوض کنید",
            Regex("دوباره\\s+بارگذاری\\s+کن") to "خشاب عوض کن",
            Regex("نقطه\\s+بازرسی") to "چک‌پوینت",
            Regex("آتش\\s+باز\\s+کنید") to "تیراندازی کنید",
            Regex("آتش\\s+باز\\s+کن") to "تیراندازی کن",
            Regex("مأموریت\\s+شکست\\s+خورد") to "مأموریت ناموفق بود",
            Regex("ماموریت\\s+شکست\\s+خورد") to "مأموریت ناموفق بود",
            Regex("سلامتی\\s+کم\\s+است") to "جونت کمه",
            Regex("تولید\\s+مثل\\s+مجدد") to "بازگشت به بازی",
            Regex("موجودی\\s+کالا") to "کوله‌پشتی",
            Regex("چشم\\s+مرده") to "دد آی",
            Regex("غریزه\\s+بقای?") to "غریزه بقا",
            Regex("مقبره\\s+چالش") to "مقبره چالشی",
            Regex("جعبه\\s+مورد") to "صندوق وسایل",
            Regex("مایع\\s+شیمیایی\\s+قوی") to "مایع شیمیایی قوی",
            Regex("سطح\\s+مورد\\s+نظر") to "سطح تعقیب پلیس",
            Regex("می‌نماید") to "می‌کند",
            Regex("می\\s+نماید") to "می‌کند",
            Regex("می‌نمایند") to "می‌کنند",
            Regex("نمودند") to "کردند",
            Regex("بنمایید") to "کنید"
        )

        private const val MLKIT_DOWNLOAD_TIMEOUT_MS = 60_000L
        private const val CLOUD_COOLDOWN_MS = 4_000L
        private const val RATE_LIMIT_COOLDOWN_MS = 5_000L
        private const val GEMINI_EXTENDED_COOLDOWN_MS = 20_000L
        private const val GEMINI_CONFIG_OR_QUOTA_COOLDOWN_MS = 30_000L
        private const val GEMINI_HEDGE_DELAY_MS = 350L

        private val STRAY_HUD_WORD_MATCHERS: List<Triple<String, String, Regex>> = mapOf(
            "Checkpoint" to "چک‌پوینت",
            "Inventory" to "کوله‌پشتی",
            "Objective" to "هدف مأموریت",
            "Loading" to "در حال بارگذاری",
            "Mission" to "مأموریت",
            "Respawn" to "بازگشت",
            "Continue" to "ادامه",
            "Shield" to "سپر",
            "Armor" to "زره",
            "Quest" to "مأموریت",
            "Level" to "سطح",
            "Pause" to "توقف",
            "Press" to "فشار دهید",
            "Hold" to "نگه دارید",
            "Ammo" to "مهمات",
            "Boss" to "باس",
            "Save" to "ذخیره",
            "Exit" to "خروج",
            "HP" to "سلامتی",
            "XP" to "تجربه",
            "MP" to "مانا",
            "LB" to "ال‌بی",
            "RB" to "آربی",
            "LT" to "ال‌تی",
            "RT" to "آرتی",
            "LS" to "ال‌اس",
            "RS" to "آراس",
            "L1" to "ال۱",
            "R1" to "آر۱",
            "L2" to "ال۲",
            "R2" to "آر۲",
            "L3" to "ال۳",
            "R3" to "آر۳"
        ).entries
            .sortedByDescending { it.key.length }
            .map { (en, fa) -> Triple(en, fa, Regex("(?i)\\b${Regex.escape(en)}\\b")) }

        val DEFAULT_GAME_NAME_TRANSLITERATIONS = mapOf(
            "Master Chief" to "مستر چیف",
            "Cortana" to "کورتانا",
            "Kratos" to "کریتوس",
            "Atreus" to "آترئوس",
            "Freya" to "فریا",
            "Arthur Morgan" to "آرتور مورگان",
            "John Marston" to "جان مارستون",
            "Dutch" to "داچ",
            "Sadie" to "سیدی",
            "Hosea" to "هوزیا",
            "Micah" to "مایکا",
            "Michael" to "مایکل",
            "Franklin" to "فرانکلین",
            "Trevor" to "ترور",
            "Lester" to "لستر",
            "Niko" to "نیکو",
            "Roman" to "رومن",
            "Liberty City" to "لیبرتی سیتی",
            "Lara Croft" to "لارا کرافت",
            "Lara" to "لارا",
            "Jonah" to "جونا",
            "Trinity" to "ترینیتی",
            "Yamatai" to "یاماتای",
            "Kitezh" to "کیتژ",
            "Paititi" to "پایتیتی",
            "Ethan Winters" to "ایتن وینترز",
            "Ethan" to "ایتن",
            "Chris Redfield" to "کریس ردفیلد",
            "Dimitrescu" to "دیمیترسکو",
            "Heisenberg" to "هایزنبرگ",
            "Miranda" to "میراندا",
            "Eveline" to "اولین",
            "Marcus Fenix" to "مارکوس فنیکس",
            "Geralt" to "گرالت",
            "Yennefer" to "ینفر",
            "Ciri" to "سیری",
            "Johnny Silverhand" to "جانی سیلورهند",
            "Leon Kennedy" to "لئون کندی",
            "Ada Wong" to "ادا وانگ",
            "Sephiroth" to "سفیروث",
            "Midgard" to "میدگارد",
            "Night City" to "نایت‌سیتی",
            "Los Santos" to "لوس سانتوس"
        )

        private val DEFAULT_GAME_NAME_MATCHERS: List<Triple<String, String, Regex>> =
            DEFAULT_GAME_NAME_TRANSLITERATIONS.entries
                .sortedByDescending { it.key.length }
                .map { (en, fa) -> Triple(en, fa, Regex("(?i)\\b${Regex.escape(en)}\\b")) }

        val DEFAULT_PROTECTED_GAME_NAMES = DEFAULT_GAME_NAME_TRANSLITERATIONS.keys.toList()
    }
}
