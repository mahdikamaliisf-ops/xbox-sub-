package com.example.engine

import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream

data class SherpaVoiceModelFiles(
    val onnxFile: File,
    val tokensFile: File,
    val espeakDataDir: File
) {
    val totalModelBytes: Long
        get() = onnxFile.length() + tokensFile.length()
}

/**
 * Safely extracts official k2-fsa/sherpa-onnx Piper VITS `.tar.bz2` Persian voice archives
 * (`*.onnx`, `tokens.txt`, `espeak-ng-data/`) with zip-slip path traversal protection,
 * and converts Sherpa-ONNX float32 audio samples into 16-bit PCM WAV bytes for AudioTrack playback.
 */
object SherpaOnnxArchiveExtractor {

    fun extractTarBz2(
        archiveFile: File,
        destDir: File,
        onEntryExtracted: ((Int) -> Unit)? = null
    ): Result<SherpaVoiceModelFiles> {
        if (!archiveFile.exists() || archiveFile.length() < 64L) {
            return Result.failure(IllegalStateException("فایل آرشیو صدای آفلاین وجود ندارد یا خالی است."))
        }
        if (ResumableDownloadManager.looksLikeHtmlError(archiveFile)) {
            return Result.failure(IllegalStateException("فایل دریافت‌شده آرشیو صوتی معتبر نیست (پاسخ HTML سرور)."))
        }

        val stagingDir = File(destDir.parentFile ?: destDir, "${destDir.name}_extract_tmp")
        return try {
            if (stagingDir.exists()) stagingDir.deleteRecursively()
            stagingDir.mkdirs()
            val stagingCanonical = stagingDir.canonicalPath

            var extractedCount = 0
            val pendingLinks = mutableListOf<Pair<File, String>>()
            FileInputStream(archiveFile).use { fis ->
                BufferedInputStream(fis, 64 * 1024).use { bis ->
                    BZip2CompressorInputStream(bis, true).use { bzIn ->
                        TarArchiveInputStream(bzIn).use { tarIn ->
                            val buffer = ByteArray(32 * 1024)
                            while (true) {
                                val entry = tarIn.nextEntry ?: break
                                if (!tarIn.canReadEntryData(entry)) continue

                                val cleanName = entry.name
                                    .replace('\\', '/')
                                    .trimStart('/')
                                if (cleanName.isBlank()) continue

                                val outFile = File(stagingDir, cleanName)
                                val outCanonical = outFile.canonicalPath
                                if (outCanonical != stagingCanonical &&
                                    !outCanonical.startsWith(stagingCanonical + File.separator)
                                ) {
                                    throw SecurityException("مسیر نامعتبر داخل آرشیو صوتی تشخیص داده شد: $cleanName")
                                }

                                if (entry.isDirectory) {
                                    outFile.mkdirs()
                                } else if (entry.isSymbolicLink || entry.isLink) {
                                    val linkTarget = entry.linkName.orEmpty().trim()
                                    if (linkTarget.isNotEmpty()) {
                                        pendingLinks.add(outFile to linkTarget)
                                    }
                                } else if (entry.isFile) {
                                    outFile.parentFile?.mkdirs()
                                    FileOutputStream(outFile).use { fos ->
                                        while (true) {
                                            val read = tarIn.read(buffer)
                                            if (read <= 0) break
                                            fos.write(buffer, 0, read)
                                        }
                                    }
                                    extractedCount++
                                    onEntryExtracted?.invoke(extractedCount)
                                }
                            }
                        }
                    }
                }
            }

            // Materialize any internal tar symlinks/hardlinks as real files inside stagingDir (safe against zip-slip)
            for ((linkFile, targetName) in pendingLinks) {
                val resolvedTarget = File(linkFile.parentFile ?: stagingDir, targetName).canonicalFile
                val targetPath = resolvedTarget.path
                if ((targetPath == stagingCanonical || targetPath.startsWith(stagingCanonical + File.separator)) &&
                    resolvedTarget.isFile
                ) {
                    linkFile.parentFile?.mkdirs()
                    resolvedTarget.copyTo(linkFile, overwrite = true)
                    extractedCount++
                }
            }

            val validatedInStaging = resolveModelFiles(stagingDir)
                ?: return Result.failure(
                    IllegalStateException(
                        "آرشیو استخراج شد اما فایل‌های ضروری Sherpa-ONNX (مدل onnx، tokens.txt و espeak-ng-data) کامل نیستند."
                    )
                )

            // Replace destination directory atomically with verified extracted voice files
            if (destDir.exists()) destDir.deleteRecursively()
            val moved = stagingDir.renameTo(destDir)
            if (!moved) {
                stagingDir.copyRecursively(destDir, overwrite = true)
                stagingDir.deleteRecursively()
            }

            val finalFiles = resolveModelFiles(destDir)
                ?: return Result.failure(
                    IllegalStateException("انتقال فایل‌های مدل صوتی به حافظه نهایی با خطا مواجه شد: ${validatedInStaging.onnxFile.name}")
                )
            Result.success(finalFiles)
        } catch (t: Throwable) {
            runCatching { stagingDir.deleteRecursively() }
            Result.failure(
                IllegalStateException(
                    "خطا در استخراج بسته صدای آفلاین: ${t.message ?: t.javaClass.simpleName}",
                    t
                )
            )
        }
    }

    /**
     * Locates `*.onnx`, `tokens.txt`, and `espeak-ng-data/` inside [voiceDir]
     * (either directly at root or nested inside a single archive subfolder).
     */
    fun resolveModelFiles(voiceDir: File): SherpaVoiceModelFiles? {
        if (!voiceDir.exists() || !voiceDir.isDirectory) return null

        val candidateRoots = buildList {
            add(voiceDir)
            voiceDir.listFiles()
                ?.filter { it.isDirectory && !it.name.startsWith(".") && it.name != "espeak-ng-data" }
                ?.forEach { add(it) }
        }

        for (root in candidateRoots) {
            val onnx = root.listFiles()
                ?.firstOrNull { file ->
                    file.isFile &&
                        file.name.endsWith(".onnx", ignoreCase = true) &&
                        file.length() >= 128L &&
                        !ResumableDownloadManager.looksLikeHtmlError(file)
                } ?: continue

            val tokens = File(root, "tokens.txt")
            if (!tokens.isFile || tokens.length() < 16L || ResumableDownloadManager.looksLikeHtmlError(tokens)) {
                continue
            }

            val espeakDir = File(root, "espeak-ng-data")
            val phontab = File(espeakDir, "phontab")
            val hasEspeakData = espeakDir.isDirectory &&
                phontab.isFile &&
                phontab.length() > 0L
            if (!hasEspeakData) continue

            return SherpaVoiceModelFiles(
                onnxFile = onnx,
                tokensFile = tokens,
                espeakDataDir = espeakDir
            )
        }
        return null
    }

    /**
     * Detects the legacy `fa_IR-gyro-medium` checkpoint which has a non-Iranian accent,
     * so installed users automatically upgrade to authentic Iranian Persian (`amir` / `ganji_adabi`).
     */
    fun isDeprecatedNonIranianPack(files: SherpaVoiceModelFiles): Boolean {
        val name = files.onnxFile.name.lowercase()
        val parentName = files.onnxFile.parentFile?.name?.lowercase().orEmpty()
        return name.contains("gyro") || parentName.contains("gyro")
    }

    /**
     * Detects raw HuggingFace `fa_IR-mana-medium.onnx` checkpoints whose missing Sherpa-ONNX
     * metadata triggers a fatal native SIGSEGV (`fault addr 0x0`) in `libsherpa-onnx-jni.so`
     * (`OfflineTts_newFromFile+356`).
     */
    fun isIncompatibleCrashingPack(files: SherpaVoiceModelFiles): Boolean {
        val name = files.onnxFile.name.lowercase()
        val parentName = files.onnxFile.parentFile?.name?.lowercase().orEmpty()
        return name.contains("mana") || parentName.contains("mana")
    }

    fun nativeCrashSentinelFile(onnxFile: File): File =
        File(onnxFile.parentFile ?: onnxFile, ".sherpa_loading_${onnxFile.name}.lock")

    fun hasNativeCrashSentinel(files: SherpaVoiceModelFiles): Boolean =
        nativeCrashSentinelFile(files.onnxFile).exists()

    fun hasValidTokensFormat(tokensFile: File): Boolean {
        if (!tokensFile.isFile || tokensFile.length() < 16L) return false
        if (ResumableDownloadManager.looksLikeHtmlError(tokensFile)) return false
        return runCatching {
            var validLines = 0
            tokensFile.bufferedReader(Charsets.UTF_8).useLines { lines ->
                for (raw in lines) {
                    val line = raw.trim()
                    if (line.isEmpty()) continue
                    val sep = line.lastIndexOf(' ')
                    if (sep <= 0 || sep >= line.lastIndex) continue
                    if (line.substring(sep + 1).toIntOrNull() != null) {
                        validLines++
                        if (validLines >= 5) return@useLines
                    }
                }
            }
            validLines >= 5
        }.getOrDefault(false)
    }

    /**
     * Converts normalized float32 samples (`[-1.0, 1.0]`) produced by Sherpa-ONNX `OfflineTts`
     * into 16-bit little-endian mono PCM wrapped with a standard 44-byte RIFF/WAV header.
     */
    fun floatSamplesToPcm16Wav(samples: FloatArray, sampleRateHz: Int): ByteArray {
        val pcmBytes = ByteArray(samples.size * 2)
        val bb = ByteBuffer.wrap(pcmBytes).order(ByteOrder.LITTLE_ENDIAN)
        for (s in samples) {
            val clamped = s.coerceIn(-1.0f, 1.0f)
            val intSample = (clamped * 32767.0f).toInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
            bb.putShort(intSample.toShort())
        }
        return PersianTtsManager.wrapPcmAsWav(pcmBytes, sampleRateHz)
    }
}
