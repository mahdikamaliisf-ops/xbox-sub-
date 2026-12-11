package com.example.engine

import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request

enum class DownloadStatus {
    IDLE,
    DOWNLOADING,
    PAUSED,
    COMPLETED,
    FAILED,
    CORRUPT
}

data class DownloadProgressState(
    val id: String,
    val status: DownloadStatus = DownloadStatus.IDLE,
    val downloadedBytes: Long = 0L,
    val totalBytes: Long = -1L,
    val progressPercent: Int = 0,
    val errorMessage: String? = null
)

class ResumableDownloadManager(
    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(25, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .retryOnConnectionFailure(true)
        .build()
) {

    /**
     * Downloads a remote file using HTTP Range resume into `.part` before atomic move to [targetFile].
     * Emits real progress via [onProgress] and preserves `.part` on pause/network drop so future calls resume.
     */
    suspend fun downloadWithResume(
        id: String,
        url: String,
        targetFile: File,
        expectedSha256: String? = null,
        minExpectedBytes: Long = 16L,
        onProgress: (DownloadProgressState) -> Unit
    ): Result<File> = withContext(Dispatchers.IO) {
        if (url.isBlank() || (!url.startsWith("http://") && !url.startsWith("https://"))) {
            val msg = "آدرس دانلود نامعتبر است. یک لینک واقعی HTTP/HTTPS وارد کنید."
            onProgress(DownloadProgressState(id = id, status = DownloadStatus.FAILED, errorMessage = msg))
            return@withContext Result.failure(IllegalArgumentException(msg))
        }

        targetFile.parentFile?.mkdirs()
        val partFile = File(targetFile.parentFile, "${targetFile.name}.part")
        var existingBytes = if (partFile.exists()) partFile.length() else 0L

        onProgress(
            DownloadProgressState(
                id = id,
                status = DownloadStatus.DOWNLOADING,
                downloadedBytes = existingBytes,
                totalBytes = -1L,
                progressPercent = 0
            )
        )

        try {
            val reqBuilder = Request.Builder()
                .url(url)
                .header("User-Agent", "XboxSub-Android/2.0 (OkHttp)")
            if (existingBytes > 0L) {
                reqBuilder.header("Range", "bytes=$existingBytes-")
            }

            httpClient.newCall(reqBuilder.build()).execute().use { response ->
                val code = response.code
                if (code == 416) {
                    if (partFile.exists() && partFile.length() >= minExpectedBytes && !looksLikeHtmlError(partFile)) {
                        if (targetFile.exists()) targetFile.delete()
                        if (!partFile.renameTo(targetFile)) {
                            partFile.copyTo(targetFile, overwrite = true)
                            partFile.delete()
                        }
                        val size = targetFile.length()
                        onProgress(
                            DownloadProgressState(
                                id = id,
                                status = DownloadStatus.COMPLETED,
                                downloadedBytes = size,
                                totalBytes = size,
                                progressPercent = 100
                            )
                        )
                        return@withContext Result.success(targetFile)
                    } else {
                        partFile.delete()
                        existingBytes = 0L
                        val retryReq = Request.Builder()
                            .url(url)
                            .header("User-Agent", "XboxSub-Android/2.0 (OkHttp)")
                            .build()
                        response.close()
                        return@withContext executeFreshStreamDownload(
                            id = id,
                            url = url,
                            partFile = partFile,
                            targetFile = targetFile,
                            expectedSha256 = expectedSha256,
                            minExpectedBytes = minExpectedBytes,
                            onProgress = onProgress
                        )
                    }
                }
                handleDownloadResponse(
                    id = id,
                    url = url,
                    response = response,
                    partFile = partFile,
                    targetFile = targetFile,
                    initialExistingBytes = existingBytes,
                    expectedSha256 = expectedSha256,
                    minExpectedBytes = minExpectedBytes,
                    onProgress = onProgress
                )
            }
        } catch (ce: CancellationException) {
            val savedBytes = if (partFile.exists()) partFile.length() else existingBytes
            onProgress(
                DownloadProgressState(
                    id = id,
                    status = DownloadStatus.PAUSED,
                    downloadedBytes = savedBytes,
                    totalBytes = -1L,
                    errorMessage = "دانلود متوقف شد؛ در نوبت بعدی از همین بایت ادامه می‌یابد."
                )
            )
            throw ce
        } catch (e: Exception) {
            val savedBytes = if (partFile.exists()) partFile.length() else existingBytes
            val err = "خطا در دریافت فایل: ${e.message ?: "قطع شبکه"}"
            onProgress(
                DownloadProgressState(
                    id = id,
                    status = DownloadStatus.PAUSED,
                    downloadedBytes = savedBytes,
                    totalBytes = -1L,
                    errorMessage = err
                )
            )
            Result.failure(e)
        }
    }

    private suspend fun executeFreshStreamDownload(
        id: String,
        url: String,
        partFile: File,
        targetFile: File,
        expectedSha256: String?,
        minExpectedBytes: Long,
        onProgress: (DownloadProgressState) -> Unit
    ): Result<File> {
        val retryReq = Request.Builder()
            .url(url)
            .header("User-Agent", "XboxSub-Android/2.0 (OkHttp)")
            .build()
        return httpClient.newCall(retryReq).execute().use { retryResp ->
            handleDownloadResponse(
                id = id,
                url = url,
                response = retryResp,
                partFile = partFile,
                targetFile = targetFile,
                initialExistingBytes = 0L,
                expectedSha256 = expectedSha256,
                minExpectedBytes = minExpectedBytes,
                onProgress = onProgress
            )
        }
    }

    private suspend fun handleDownloadResponse(
        id: String,
        url: String,
        response: okhttp3.Response,
        partFile: File,
        targetFile: File,
        initialExistingBytes: Long,
        expectedSha256: String?,
        minExpectedBytes: Long,
        onProgress: (DownloadProgressState) -> Unit
    ): Result<File> {
        var existingBytes = initialExistingBytes
        val code = response.code
        if (!response.isSuccessful && code != 206) {
            val err = "خطای سرور دانلود (کد HTTP $code)"
            onProgress(
                DownloadProgressState(
                    id = id,
                    status = DownloadStatus.FAILED,
                    downloadedBytes = existingBytes,
                    errorMessage = err
                )
            )
            return Result.failure(IllegalStateException(err))
        }

        val contentType = response.header("Content-Type")?.lowercase().orEmpty()
        if (contentType.contains("text/html") && !url.endsWith(".html", ignoreCase = true)) {
            val err = "لینک دانلود به‌جای فایل واقعی یک صفحه HTML برگرداند. لطفاً لینک مستقیم فایل را بررسی کنید."
            onProgress(
                DownloadProgressState(
                    id = id,
                    status = DownloadStatus.FAILED,
                    downloadedBytes = existingBytes,
                    errorMessage = err
                )
            )
            return Result.failure(IllegalStateException(err))
        }

        val body = response.body ?: run {
            val err = "پاسخ دانلود از سرور خالی است."
            onProgress(
                DownloadProgressState(
                    id = id,
                    status = DownloadStatus.FAILED,
                    downloadedBytes = existingBytes,
                    errorMessage = err
                )
            )
            return Result.failure(IllegalStateException(err))
        }

        val isPartial = (code == 206)
        if (!isPartial && existingBytes > 0L) {
            partFile.delete()
            existingBytes = 0L
        }

        val contentRangeHeader = response.header("Content-Range")
        val bodyLen = body.contentLength()
        val totalBytes = parseTotalBytes(contentRangeHeader, isPartial, existingBytes, bodyLen)

        body.byteStream().use { input ->
            val appendMode = isPartial && existingBytes > 0L
            FileOutputStream(partFile, appendMode).use { output ->
                val buffer = ByteArray(16 * 1024)
                var currentWritten = existingBytes
                var lastReportedPct = -1

                while (true) {
                    currentCoroutineContext().ensureActive()
                    val read = input.read(buffer)
                    if (read == -1) break
                    output.write(buffer, 0, read)
                    currentWritten += read
                    val pct = if (totalBytes > 0L) {
                        ((currentWritten * 100L) / totalBytes).toInt().coerceIn(0, 99)
                    } else {
                        0
                    }
                    if (pct != lastReportedPct) {
                        lastReportedPct = pct
                        onProgress(
                            DownloadProgressState(
                                id = id,
                                status = DownloadStatus.DOWNLOADING,
                                downloadedBytes = currentWritten,
                                totalBytes = totalBytes,
                                progressPercent = pct
                            )
                        )
                    }
                }
                output.flush()
            }
        }

        val finalLength = partFile.length()
        if (totalBytes > 0L && finalLength < totalBytes) {
            val err = "دانلود ناقص متوقف شد ($finalLength از $totalBytes بایت). می‌توانید از ادامه دانلود کنید."
            onProgress(
                DownloadProgressState(
                    id = id,
                    status = DownloadStatus.PAUSED,
                    downloadedBytes = finalLength,
                    totalBytes = totalBytes,
                    progressPercent = ((finalLength * 100L) / totalBytes).toInt().coerceIn(0, 99),
                    errorMessage = err
                )
            )
            return Result.failure(IllegalStateException(err))
        }

        if (finalLength < minExpectedBytes) {
            partFile.delete()
            val err = "فایل دانلودشده خراب یا بسیار کوچک است ($finalLength بایت)."
            onProgress(
                DownloadProgressState(
                    id = id,
                    status = DownloadStatus.CORRUPT,
                    downloadedBytes = finalLength,
                    totalBytes = totalBytes,
                    errorMessage = err
                )
            )
            return Result.failure(IllegalStateException(err))
        }

        if (!expectedSha256.isNullOrBlank()) {
            val actualHash = sha256Of(partFile)
            if (!actualHash.equals(expectedSha256.trim(), ignoreCase = true)) {
                partFile.delete()
                val err = "چک‌سام SHA-256 فایل دانلودشده مطابقت ندارد (فایل مخدوش است)."
                onProgress(
                    DownloadProgressState(
                        id = id,
                        status = DownloadStatus.CORRUPT,
                        downloadedBytes = 0L,
                        errorMessage = err
                    )
                )
                return Result.failure(IllegalStateException(err))
            }
        }

        if (targetFile.exists()) targetFile.delete()
        if (!partFile.renameTo(targetFile)) {
            partFile.copyTo(targetFile, overwrite = true)
            partFile.delete()
        }

        val verifiedSize = targetFile.length()
        onProgress(
            DownloadProgressState(
                id = id,
                status = DownloadStatus.COMPLETED,
                downloadedBytes = verifiedSize,
                totalBytes = verifiedSize,
                progressPercent = 100
            )
        )
        return Result.success(targetFile)
    }

    fun getPartialBytes(targetFile: File): Long {
        val partFile = File(targetFile.parentFile, "${targetFile.name}.part")
        return if (partFile.exists()) partFile.length() else 0L
    }

    fun clearDownload(targetFile: File) {
        val partFile = File(targetFile.parentFile, "${targetFile.name}.part")
        if (partFile.exists()) partFile.delete()
        if (targetFile.exists()) targetFile.delete()
    }

    private fun parseTotalBytes(
        contentRange: String?,
        isPartial: Boolean,
        existingBytes: Long,
        bodyLen: Long
    ): Long {
        if (!contentRange.isNullOrBlank()) {
            val slashIdx = contentRange.lastIndexOf('/')
            if (slashIdx != -1) {
                val totalStr = contentRange.substring(slashIdx + 1).trim()
                totalStr.toLongOrNull()?.let { return it }
            }
        }
        return if (bodyLen > 0L) {
            if (isPartial) existingBytes + bodyLen else bodyLen
        } else {
            -1L
        }
    }

    companion object {
        fun sha256Of(file: File): String {
            val digest = MessageDigest.getInstance("SHA-256")
            file.inputStream().use { input ->
                val buf = ByteArray(16 * 1024)
                while (true) {
                    val n = input.read(buf)
                    if (n <= 0) break
                    digest.update(buf, 0, n)
                }
            }
            return digest.digest().joinToString("") { "%02x".format(it) }
        }

        /**
         * Ensures a file is not accidentally an HTML 404/error page saved as a binary pack.
         */
        fun looksLikeHtmlError(file: File): Boolean {
            if (!file.exists() || file.length() == 0L) return true
            return try {
                RandomAccessFile(file, "r").use { raf ->
                    val len = minOf(256, raf.length().toInt())
                    val buf = ByteArray(len)
                    raf.readFully(buf)
                    val head = String(buf).trimStart().lowercase()
                    head.startsWith("<!doctype html") || head.startsWith("<html")
                }
            } catch (_: Exception) {
                false
            }
        }
    }
}
