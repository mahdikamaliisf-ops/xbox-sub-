package com.example.engine

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import java.io.File
import java.util.Locale

/**
 * Isolated per-game `.xsub` file repository.
 * Every game lives in a single plain UTF-8 file: `<filesDir>/xsub_library/<gameId>.xsub`.
 * Supports atomic writes, SAF `.xsub`/`.tsv` import, and SAF `.xsub`/`.tsv` export with zero storage permissions.
 */
object XsubLibraryRepository {

    const val LIBRARY_DIR_NAME = "xsub_library"
    private const val MAX_IMPORT_BYTES = 32L * 1024L * 1024L // 32 MB generous limit for huge RPG scripts

    fun getLibraryDir(baseFilesDir: File): File =
        File(baseFilesDir, LIBRARY_DIR_NAME).apply { mkdirs() }

    fun getLibraryDir(context: Context): File = getLibraryDir(context.filesDir)

    fun resolveGameFile(baseFilesDir: File, gameId: String): File =
        File(getLibraryDir(baseFilesDir), "${XsubFormatCodec.slugifyGameId(gameId)}.${XsubFormatCodec.FILE_EXTENSION}")

    fun listDocuments(baseFilesDir: File): List<XsubDocumentSummary> {
        val dir = getLibraryDir(baseFilesDir)
        val files = dir.listFiles { f ->
            f.isFile && f.name.endsWith(".${XsubFormatCodec.FILE_EXTENSION}", ignoreCase = true)
        } ?: return emptyList()

        return files.mapNotNull { file ->
            runCatching {
                val raw = file.readText(Charsets.UTF_8)
                XsubFormatCodec.parseSummary(file.name, file.length(), raw)
            }.getOrNull()
        }.sortedBy { it.gameName.lowercase(Locale.ROOT) }
    }

    fun listDocuments(context: Context): List<XsubDocumentSummary> =
        listDocuments(context.filesDir)

    fun loadDocument(baseFilesDir: File, gameId: String): XsubDocument? {
        if (gameId.isBlank()) return null
        val file = resolveGameFile(baseFilesDir, gameId)
        if (!file.exists() || !file.isFile) return null
        val raw = runCatching { file.readText(Charsets.UTF_8) }.getOrNull() ?: return null
        return XsubFormatCodec.parse(raw, fallbackGameName = file.nameWithoutExtension, preferredGameId = gameId)
            .getOrNull()
    }

    fun loadDocument(context: Context, gameId: String): XsubDocument? =
        loadDocument(context.filesDir, gameId)

    /**
     * Atomically writes a canonical `#XSUB v1` document to disk (temp file -> rename).
     */
    fun saveDocument(baseFilesDir: File, doc: XsubDocument): Result<XsubDocument> = runCatching {
        val safeId = XsubFormatCodec.slugifyGameId(doc.header.gameId)
        val normalizedDoc = doc.copy(
            header = doc.header.copy(
                gameId = safeId,
                gameName = doc.header.gameName.trim().ifBlank { XsubFormatCodec.cleanGameDisplayName(safeId) },
                updated = XsubFormatCodec.todayIsoDate()
            )
        )
        val serialized = XsubFormatCodec.serialize(normalizedDoc)
        val dir = getLibraryDir(baseFilesDir)
        val target = File(dir, "$safeId.${XsubFormatCodec.FILE_EXTENSION}")
        val tmp = File(dir, ".$safeId.${System.nanoTime()}.tmp")
        tmp.writeText(serialized, Charsets.UTF_8)
        if (!tmp.renameTo(target)) {
            target.writeText(serialized, Charsets.UTF_8)
            tmp.delete()
        }
        normalizedDoc
    }

    fun saveDocument(context: Context, doc: XsubDocument): Result<XsubDocument> =
        saveDocument(context.filesDir, doc)

    fun importFromText(
        baseFilesDir: File,
        fileName: String,
        rawText: String,
        preferredGameName: String? = null
    ): Result<XsubDocument> {
        val ext = fileName.substringAfterLast('.', "").lowercase(Locale.ROOT)
        if (ext.isNotEmpty() && ext != XsubFormatCodec.FILE_EXTENSION && ext != XsubFormatCodec.TSV_EXTENSION && ext != "txt") {
            return Result.failure(
                IllegalArgumentException("فرمت «.$ext» پشتیبانی نمی‌شود. فقط فایل‌های .xsub یا .tsv مجاز هستند.")
            )
        }
        val parsed = XsubFormatCodec.parse(
            rawText = rawText,
            fallbackGameName = preferredGameName?.takeIf { it.isNotBlank() } ?: fileName,
            preferredGameId = preferredGameName?.takeIf { it.isNotBlank() }?.let { XsubFormatCodec.slugifyGameId(it) }
        )
        return parsed.fold(
            onSuccess = { doc ->
                val withName = if (!preferredGameName.isNullOrBlank()) {
                    doc.copy(header = doc.header.copy(gameName = preferredGameName.trim()))
                } else {
                    doc
                }
                saveDocument(baseFilesDir, withName)
            },
            onFailure = { Result.failure(it) }
        )
    }

    fun importFromUri(
        context: Context,
        uri: Uri,
        preferredGameName: String? = null
    ): Result<XsubDocument> = runCatching {
        val displayName = resolveDisplayName(context, uri)
        val ext = displayName.substringAfterLast('.', "").lowercase(Locale.ROOT)
        if (ext.isNotEmpty() && ext != XsubFormatCodec.FILE_EXTENSION && ext != XsubFormatCodec.TSV_EXTENSION && ext != "txt") {
            throw IllegalArgumentException("فرمت «.$ext» پشتیبانی نمی‌شود. لطفاً فایل .xsub یا .tsv انتخاب کنید.")
        }
        val bytes = context.contentResolver.openInputStream(uri)?.use { stream ->
            val out = java.io.ByteArrayOutputStream()
            val buf = ByteArray(16 * 1024)
            var total = 0L
            while (true) {
                val read = stream.read(buf)
                if (read < 0) break
                total += read
                if (total > MAX_IMPORT_BYTES) {
                    throw IllegalArgumentException("حجم فایل بیشتر از حد مجاز (۳۲ مگابایت) است.")
                }
                out.write(buf, 0, read)
            }
            out.toByteArray()
        } ?: throw IllegalStateException("امکان خواندن فایل انتخاب‌شده وجود نداشت.")

        val text = XsubFormatCodec.decodeUtf8Smart(bytes)
        importFromText(context.filesDir, displayName, text, preferredGameName).getOrThrow()
    }

    fun createEmptyDocument(
        context: Context,
        gameName: String,
        author: String = ""
    ): Result<XsubDocument> {
        val cleanName = gameName.trim().ifBlank { "بازی جدید" }
        val doc = XsubDocument(
            header = XsubHeader(
                gameId = XsubFormatCodec.slugifyGameId(cleanName),
                gameName = cleanName,
                version = "1.0",
                language = "en->fa",
                author = author.trim(),
                updated = XsubFormatCodec.todayIsoDate(),
                columns = listOf("en", "fa", "zone", "speaker", "note")
            ),
            entries = emptyList()
        )
        return saveDocument(context.filesDir, doc)
    }

    fun deleteDocument(baseFilesDir: File, gameId: String): Boolean {
        if (gameId.isBlank()) return false
        val file = resolveGameFile(baseFilesDir, gameId)
        return file.exists() && file.delete()
    }

    fun deleteDocument(context: Context, gameId: String): Boolean =
        deleteDocument(context.filesDir, gameId)

    fun exportToUri(context: Context, gameId: String, targetUri: Uri, asTsv: Boolean): Result<Int> = runCatching {
        val doc = loadDocument(context, gameId)
            ?: throw IllegalStateException("فایل .xsub این بازی پیدا نشد.")
        val content = if (asTsv) {
            XsubFormatCodec.serializeToTsv(doc)
        } else {
            XsubFormatCodec.serialize(doc)
        }
        context.contentResolver.openOutputStream(targetUri)?.use { stream ->
            stream.write(content.toByteArray(Charsets.UTF_8))
            stream.flush()
        } ?: throw IllegalStateException("امکان نوشتن در مسیر خروجی وجود نداشت.")
        doc.entries.size
    }

    fun resolveDisplayName(context: Context, uri: Uri): String {
        runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0) {
                        val name = c.getString(idx)
                        if (!name.isNullOrBlank()) return name
                    }
                }
            }
        }
        return uri.lastPathSegment?.substringAfterLast('/') ?: "game.${XsubFormatCodec.FILE_EXTENSION}"
    }
}
