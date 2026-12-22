package com.example.engine

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.content.pm.PackageManager
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream

data class ExportedApkResult(
    val displayPath: String,
    val byteCount: Long,
    val cachedFile: File? = null
)

data class BundledApkVersionInfo(
    val versionCode: Int,
    val versionName: String
)

object TvApkExporter {
    const val BUNDLED_TV_APK_ASSET = "XboxSub-TV.apk"
    const val OUTPUT_FILE_NAME = "XboxSub-TV.apk"
    const val FALLBACK_TV_VERSION_CODE = 8
    const val FALLBACK_TV_VERSION_NAME = "2.6.0"

    fun isBundledApkAvailable(context: Context): Boolean {
        return try {
            context.assets.open(BUNDLED_TV_APK_ASSET).use { stream ->
                stream.read() != -1
            }
        } catch (_: Exception) {
            false
        }
    }

    fun getBundledApkSize(context: Context): Long {
        return try {
            context.assets.openFd(BUNDLED_TV_APK_ASSET).length
        } catch (_: Exception) {
            try {
                context.assets.open(BUNDLED_TV_APK_ASSET).use { input ->
                    var total = 0L
                    val buf = ByteArray(8192)
                    while (true) {
                        val n = input.read(buf)
                        if (n <= 0) break
                        total += n
                    }
                    total
                }
            } catch (_: Exception) {
                0L
            }
        }
    }

    fun getBundledTvApkVersionInfo(context: Context): BundledApkVersionInfo {
        return try {
            val extracted = extractBundledTvApkToCache(context).getOrNull()
            val pkgInfo = if (extracted != null) {
                @Suppress("DEPRECATION")
                context.packageManager.getPackageArchiveInfo(extracted.absolutePath, 0)
            } else {
                null
            }
            if (pkgInfo != null) {
                val code = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    pkgInfo.longVersionCode.toInt()
                } else {
                    @Suppress("DEPRECATION")
                    pkgInfo.versionCode
                }
                val name = pkgInfo.versionName ?: FALLBACK_TV_VERSION_NAME
                BundledApkVersionInfo(versionCode = code.coerceAtLeast(1), versionName = name)
            } else {
                BundledApkVersionInfo(FALLBACK_TV_VERSION_CODE, FALLBACK_TV_VERSION_NAME)
            }
        } catch (_: Exception) {
            BundledApkVersionInfo(FALLBACK_TV_VERSION_CODE, FALLBACK_TV_VERSION_NAME)
        }
    }

    /**
     * Extracts the real standalone XboxSub-TV.apk bundled in assets into app cache
     * so ADB wireless install pushes the authentic Android TV APK (never the mobile APK).
     */
    fun extractBundledTvApkToCache(context: Context): Result<File> {
        return try {
            val outDir = File(context.cacheDir, "tv_apk")
            if (!outDir.exists()) outDir.mkdirs()
            val outFile = File(outDir, OUTPUT_FILE_NAME)
            context.assets.open(BUNDLED_TV_APK_ASSET).use { input ->
                FileOutputStream(outFile).use { output ->
                    val copied = input.copyTo(output)
                    if (copied <= 0L) {
                        return Result.failure(IllegalStateException("فایل XboxSub-TV.apk داخل بسته خالی است."))
                    }
                }
            }
            if (!outFile.exists() || outFile.length() <= 0L) {
                return Result.failure(IllegalStateException("استخراج XboxSub-TV.apk ناموفق بود."))
            }
            Result.success(outFile)
        } catch (e: Exception) {
            Result.failure(
                IllegalStateException(
                    "فایل نصب تلویزیون ($BUNDLED_TV_APK_ASSET) در assets یافت نشد: ${e.message}",
                    e
                )
            )
        }
    }

    /**
     * Saves XboxSub-TV.apk directly into a user-picked SAF document URI.
     */
    fun exportToUri(context: Context, destinationUri: Uri): Result<ExportedApkResult> {
        return try {
            val os = context.contentResolver.openOutputStream(destinationUri)
                ?: return Result.failure(IllegalStateException("دسترسی نوشتن در مسیر انتخاب‌شده فراهم نشد."))
            var bytes = 0L
            context.assets.open(BUNDLED_TV_APK_ASSET).use { input ->
                os.use { output ->
                    bytes = input.copyTo(output)
                }
            }
            if (bytes <= 0L) {
                Result.failure(IllegalStateException("فایل خروجی صفر بایت ذخیره شد."))
            } else {
                Result.success(
                    ExportedApkResult(
                        displayPath = destinationUri.toString(),
                        byteCount = bytes
                    )
                )
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /**
     * Saves XboxSub-TV.apk into Downloads via Scoped Storage MediaStore (Android 10+)
     * or app external files directory on legacy/test targets without broad storage permissions.
     */
    fun exportToDownloads(context: Context): Result<ExportedApkResult> {
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val resolver = context.contentResolver
                val values = ContentValues().apply {
                    put(MediaStore.Downloads.DISPLAY_NAME, OUTPUT_FILE_NAME)
                    put(MediaStore.Downloads.MIME_TYPE, "application/vnd.android.package-archive")
                    put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/XboxSub")
                    put(MediaStore.Downloads.IS_PENDING, 1)
                }
                val itemUri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                if (itemUri != null) {
                    var copiedBytes = 0L
                    try {
                        val out = resolver.openOutputStream(itemUri)
                            ?: throw IllegalStateException("خطا در باز کردن جریان نوشتن MediaStore")
                        context.assets.open(BUNDLED_TV_APK_ASSET).use { input: InputStream ->
                            out.use { output ->
                                copiedBytes = input.copyTo(output)
                            }
                        }
                        values.clear()
                        values.put(MediaStore.Downloads.IS_PENDING, 0)
                        resolver.update(itemUri, values, null, null)
                        if (copiedBytes > 0L) {
                            return Result.success(
                                ExportedApkResult(
                                    displayPath = "Download/XboxSub/$OUTPUT_FILE_NAME",
                                    byteCount = copiedBytes
                                )
                            )
                        }
                    } catch (e: Exception) {
                        resolver.delete(itemUri, null, null)
                        throw e
                    }
                }
            }

            // Fallback (Android 9 or Robolectric environment without MediaStore Downloads provider)
            val baseDir = context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: context.filesDir
            if (!baseDir.exists()) baseDir.mkdirs()
            val target = File(baseDir, OUTPUT_FILE_NAME)
            var copied = 0L
            context.assets.open(BUNDLED_TV_APK_ASSET).use { input ->
                FileOutputStream(target).use { output ->
                    copied = input.copyTo(output)
                }
            }
            if (copied <= 0L) {
                Result.failure(IllegalStateException("نوشتن فایل XboxSub-TV.apk ناموفق بود."))
            } else {
                Result.success(
                    ExportedApkResult(
                        displayPath = target.absolutePath,
                        byteCount = copied,
                        cachedFile = target
                    )
                )
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }
}
