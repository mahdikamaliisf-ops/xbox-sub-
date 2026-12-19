package com.example.engine

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.example.model.ZoneGroup
import com.github.junrar.Archive
import com.github.junrar.exception.UnsupportedRarV5Exception
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.util.Locale
import java.util.zip.ZipInputStream
import org.json.JSONArray
import org.json.JSONObject

data class GameSubtitlePackSummary(
    val packId: String,
    val gameName: String,
    val folderName: String,
    val archiveFileName: String,
    val totalFiles: Int,
    val totalCues: Int,
    val bilingualCues: Int,
    val timedCues: Int,
    val sectionCounts: Map<ZoneGroup, Int> = emptyMap(),
    val createdAtMs: Long = System.currentTimeMillis()
) {
    fun buildSectionsSummaryFa(): String {
        val parts = mutableListOf<String>()
        val sub = sectionCounts[ZoneGroup.SUBTITLE] ?: 0
        val guide = sectionCounts[ZoneGroup.GUIDE] ?: 0
        val obj = sectionCounts[ZoneGroup.OBJECTIVE] ?: 0
        val free = sectionCounts[ZoneGroup.FREE] ?: 0
        if (sub > 0) parts.add("دیالوگ: $sub")
        if (guide > 0) parts.add("راهنما: $guide")
        if (obj > 0) parts.add("هدف/گوشی: $obj")
        if (free > 0) parts.add("آزاد: $free")
        return parts.joinToString(" • ").ifBlank { "$totalCues خط" }
    }

    fun toJson(): JSONObject = JSONObject().apply {
        put("packId", packId)
        put("gameName", gameName)
        put("folderName", folderName)
        put("archiveFileName", archiveFileName)
        put("totalFiles", totalFiles)
        put("totalCues", totalCues)
        put("bilingualCues", bilingualCues)
        put("timedCues", timedCues)
        put("createdAtMs", createdAtMs)
        val sec = JSONObject()
        sectionCounts.forEach { (g, c) -> sec.put(g.id, c) }
        put("sectionCounts", sec)
    }

    companion object {
        fun fromJson(o: JSONObject): GameSubtitlePackSummary? {
            val id = o.optString("packId").trim()
            if (id.isEmpty()) return null
            val secObj = o.optJSONObject("sectionCounts")
            val secMap = linkedMapOf<ZoneGroup, Int>()
            if (secObj != null) {
                ZoneGroup.entries.forEach { g ->
                    val count = secObj.optInt(g.id, 0)
                    if (count > 0) secMap[g] = count
                }
            }
            return GameSubtitlePackSummary(
                packId = id,
                gameName = o.optString("gameName", id),
                folderName = o.optString("folderName", id),
                archiveFileName = o.optString("archiveFileName", ""),
                totalFiles = o.optInt("totalFiles", 0),
                totalCues = o.optInt("totalCues", 0),
                bilingualCues = o.optInt("bilingualCues", 0),
                timedCues = o.optInt("timedCues", 0),
                sectionCounts = secMap,
                createdAtMs = o.optLong("createdAtMs", 0L)
            )
        }
    }
}

data class LoadedGameSubtitlePack(
    val summary: GameSubtitlePackSummary,
    val cues: List<SubtitleScriptCue>
)

internal data class ExtractedSubtitleEntry(
    val relativePath: String,
    val rawText: String
)

data class PackRawFileEntry(
    val relativePath: String,
    val sizeBytes: Long,
    val sectionHint: ZoneGroup
)

/**
 * Manages dedicated per-game subtitle pack folders under `filesDir/game_subtitle_packs/<packId>/`.
 * Supports .zip, .rar (RAR4 via junrar), .oxt (GTA V text tables), and standalone subtitle/localization files,
 * automatically classifying game sections (SUBTITLE / GUIDE / OBJECTIVE / FREE), pairing separate EN+FA files,
 * seeding the built-in GTA V Persian starter pack, and supporting live file & cue editing inside the player.
 */
object GameSubtitlePackRepository {

    const val DEFAULT_GTA_V_PACK_ID = "gtav_farsi_default"
    private const val DEFAULT_GTA_V_ASSET_DIR = "default_packs/gta_v"
    private const val DEFAULT_GTA_V_DELETED_MARKER = ".gtav_default_deleted"

    private const val PACKS_ROOT_DIR = "game_subtitle_packs"
    private const val MANIFEST_FILE = "manifest.json"
    private const val INDEX_FILE = "pack_index.json"
    private const val MAX_ARCHIVE_BYTES = 50L * 1024L * 1024L
    private const val MAX_EXTRACTED_TEXT_BYTES = 40L * 1024L * 1024L
    private const val MAX_FILES_PER_PACK = 350

    private val SUPPORTED_SUBTITLE_EXTENSIONS = setOf(
        "srt", "ass", "ssa", "vtt", "json", "csv", "tsv", "txt", "xml", "po", "strings", "sub", "oxt"
    )

    private val PERSIAN_CHAR_REGEX = Regex("[\\u0600-\\u06FF]")
    private val LATIN_CHAR_REGEX = Regex("[A-Za-z]")

    fun getPacksRootDir(baseFilesDir: File): File =
        File(baseFilesDir, PACKS_ROOT_DIR).apply { mkdirs() }

    fun listInstalledPacks(context: Context): List<GameSubtitlePackSummary> =
        listInstalledPacks(context.filesDir)

    fun listInstalledPacks(baseFilesDir: File): List<GameSubtitlePackSummary> {
        val root = getPacksRootDir(baseFilesDir)
        val dirs = root.listFiles()?.filter { it.isDirectory } ?: return emptyList()
        return dirs.mapNotNull { dir ->
            val manifest = File(dir, MANIFEST_FILE)
            if (!manifest.exists()) return@mapNotNull null
            runCatching {
                GameSubtitlePackSummary.fromJson(JSONObject(manifest.readText()))
            }.getOrNull()
        }.sortedByDescending { it.createdAtMs }
    }

    fun loadPackById(context: Context, packId: String): LoadedGameSubtitlePack? =
        loadPackById(context.filesDir, packId)

    fun loadPackById(baseFilesDir: File, packId: String): LoadedGameSubtitlePack? {
        if (packId.isBlank()) return null
        val packDir = File(getPacksRootDir(baseFilesDir), sanitizeFolderId(packId))
        val manifestFile = File(packDir, MANIFEST_FILE)
        val indexFile = File(packDir, INDEX_FILE)
        if (!manifestFile.exists() || !indexFile.exists()) return null

        return runCatching {
            val summary = GameSubtitlePackSummary.fromJson(JSONObject(manifestFile.readText()))
                ?: return null
            val arr = JSONArray(indexFile.readText())
            val cues = ArrayList<SubtitleScriptCue>(arr.length())
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val src = o.optString("s", "")
                val fa = o.optString("t", "")
                val group = ZoneGroup.fromId(o.optString("g", ZoneGroup.SUBTITLE.id))
                val startMs = o.optLong("a", -1L)
                val endMs = o.optLong("b", -1L)
                val normSrc = SubtitleScriptEngine.normalizeForMatching(src)
                cues.add(
                    SubtitleScriptCue(
                        index = i,
                        startMs = startMs,
                        endMs = endMs,
                        sourceText = src,
                        translatedText = fa,
                        groupHint = group,
                        normalizedSource = normSrc,
                        sourceTokens = SubtitleScriptEngine.tokenizeForIndex(normSrc)
                    )
                )
            }
            LoadedGameSubtitlePack(summary, cues)
        }.getOrNull()
    }

    fun deletePack(context: Context, packId: String): Boolean =
        deletePack(context.filesDir, packId)

    fun deletePack(baseFilesDir: File, packId: String): Boolean {
        if (packId.isBlank()) return false
        val cleanId = sanitizeFolderId(packId)
        if (cleanId == DEFAULT_GTA_V_PACK_ID) {
            runCatching { File(getPacksRootDir(baseFilesDir), DEFAULT_GTA_V_DELETED_MARKER).writeText("1") }
        }
        val packDir = File(getPacksRootDir(baseFilesDir), cleanId)
        return if (packDir.exists()) packDir.deleteRecursively() else false
    }

    /**
     * Seeds the bundled built-in GTA V Persian subtitle pack from `assets/default_packs/gta_v/`
     * into its dedicated isolated folder on first run so the user can immediately test and edit it.
     */
    fun seedDefaultGtaVPackIfNeeded(context: Context): LoadedGameSubtitlePack? {
        val root = getPacksRootDir(context.filesDir)
        val deletedMarker = File(root, DEFAULT_GTA_V_DELETED_MARKER)
        val existing = loadPackById(context.filesDir, DEFAULT_GTA_V_PACK_ID)
        if (existing != null) return existing
        if (deletedMarker.exists()) return null
        return restoreDefaultGtaVPack(context).getOrNull()
    }

    fun restoreDefaultGtaVPack(context: Context): Result<LoadedGameSubtitlePack> {
        val root = getPacksRootDir(context.filesDir)
        runCatching { File(root, DEFAULT_GTA_V_DELETED_MARKER).delete() }
        val entries = mutableListOf<ExtractedSubtitleEntry>()
        fun collectAssetDir(assetPath: String, relPrefix: String) {
            val children = runCatching { context.assets.list(assetPath) }.getOrNull() ?: return
            children.forEach { child ->
                val fullAsset = "$assetPath/$child"
                val relPath = if (relPrefix.isEmpty()) child else "$relPrefix/$child"
                val subChildren = runCatching { context.assets.list(fullAsset) }.getOrNull()
                if (subChildren != null && subChildren.isNotEmpty()) {
                    collectAssetDir(fullAsset, relPath)
                } else if (isSupportedSubtitlePath(child)) {
                    val text = runCatching {
                        context.assets.open(fullAsset).use { SubtitleScriptEngine.decodeTextSmart(it.readBytes()) }
                    }.getOrNull()
                    if (!text.isNullOrBlank()) {
                        entries.add(ExtractedSubtitleEntry(relPath, text))
                    }
                }
            }
        }
        collectAssetDir(DEFAULT_GTA_V_ASSET_DIR, "")
        // Optional 74K Rockstar bilingual corpus TSV bundled in root assets or pack folder
        if (entries.none { it.relativePath.equals("gtav_bilingual_corpus.tsv", ignoreCase = true) }) {
            runCatching {
                context.assets.open("gtav_bilingual_corpus.tsv").use {
                    SubtitleScriptEngine.decodeTextSmart(it.readBytes())
                }
            }.getOrNull()?.takeIf { it.isNotBlank() }?.let { tsvText ->
                entries.add(ExtractedSubtitleEntry("gtav_bilingual_corpus.tsv", tsvText))
            }
        }
        if (entries.isEmpty()) {
            return Result.failure(IllegalStateException("فایل‌های مخزن پیش‌فرض GTA V در بسته برنامه یافت نشدند."))
        }
        return persistCompiledEntries(
            baseFilesDir = context.filesDir,
            packId = DEFAULT_GTA_V_PACK_ID,
            gameName = "GTA V (مخزن پیش‌فرض فارسی)",
            archiveFileName = "gta_v_farsi_default.zip",
            extractedEntries = entries
        )
    }

    fun listPackRawFiles(context: Context, packId: String): List<PackRawFileEntry> =
        listPackRawFiles(context.filesDir, packId)

    fun listPackRawFiles(baseFilesDir: File, packId: String): List<PackRawFileEntry> {
        if (packId.isBlank()) return emptyList()
        val rawFolder = File(File(getPacksRootDir(baseFilesDir), sanitizeFolderId(packId)), "files")
        if (!rawFolder.exists()) return emptyList()
        val rootPath = rawFolder.canonicalPath + File.separator
        val result = mutableListOf<PackRawFileEntry>()
        rawFolder.walkTopDown().filter { it.isFile }.forEach { f ->
            val cp = runCatching { f.canonicalPath }.getOrNull() ?: return@forEach
            if (cp.startsWith(rootPath)) {
                val rel = cp.removePrefix(rootPath).replace('\\', '/')
                result.add(
                    PackRawFileEntry(
                        relativePath = rel,
                        sizeBytes = f.length(),
                        sectionHint = classifySectionFromPath(rel)
                    )
                )
            }
        }
        return result.sortedBy { it.relativePath.lowercase(Locale.ROOT) }
    }

    fun readPackRawFile(context: Context, packId: String, relativePath: String): String? =
        readPackRawFile(context.filesDir, packId, relativePath)

    fun readPackRawFile(baseFilesDir: File, packId: String, relativePath: String): String? {
        val target = resolveSafeRawFile(baseFilesDir, packId, relativePath) ?: return null
        if (!target.exists() || !target.isFile) return null
        return runCatching { target.readText(Charsets.UTF_8) }.getOrNull()
    }

    fun savePackRawFileAndRecompile(
        context: Context,
        packId: String,
        relativePath: String,
        newContent: String
    ): Result<LoadedGameSubtitlePack> =
        savePackRawFileAndRecompile(context.filesDir, packId, relativePath, newContent)

    fun savePackRawFileAndRecompile(
        baseFilesDir: File,
        packId: String,
        relativePath: String,
        newContent: String
    ): Result<LoadedGameSubtitlePack> {
        val target = resolveSafeRawFile(baseFilesDir, packId, relativePath)
            ?: return Result.failure(IllegalArgumentException("مسیر فایل نامعتبر است."))
        val packDir = File(getPacksRootDir(baseFilesDir), sanitizeFolderId(packId))
        val existingManifest = File(packDir, MANIFEST_FILE)
        val prevSummary = runCatching {
            GameSubtitlePackSummary.fromJson(JSONObject(existingManifest.readText()))
        }.getOrNull() ?: return Result.failure(IllegalStateException("مخزن مورد نظر پیدا نشد."))

        return runCatching {
            target.parentFile?.mkdirs()
            target.writeText(newContent, Charsets.UTF_8)
            val allEntries = listPackRawFiles(baseFilesDir, packId).mapNotNull { entry ->
                val text = readPackRawFile(baseFilesDir, packId, entry.relativePath) ?: return@mapNotNull null
                ExtractedSubtitleEntry(entry.relativePath, text)
            }
            val compiled = compileMultiFileEntries(allEntries)
            writeCompiledIndexAndManifest(
                packDir = packDir,
                baseSummary = prevSummary.copy(totalFiles = allEntries.size),
                compiledCues = compiled
            )
        }
    }

    fun deletePackRawFileAndRecompile(
        context: Context,
        packId: String,
        relativePath: String
    ): Result<LoadedGameSubtitlePack> =
        deletePackRawFileAndRecompile(context.filesDir, packId, relativePath)

    fun deletePackRawFileAndRecompile(
        baseFilesDir: File,
        packId: String,
        relativePath: String
    ): Result<LoadedGameSubtitlePack> {
        val target = resolveSafeRawFile(baseFilesDir, packId, relativePath)
            ?: return Result.failure(IllegalArgumentException("مسیر فایل نامعتبر است."))
        val packDir = File(getPacksRootDir(baseFilesDir), sanitizeFolderId(packId))
        val existingManifest = File(packDir, MANIFEST_FILE)
        val prevSummary = runCatching {
            GameSubtitlePackSummary.fromJson(JSONObject(existingManifest.readText()))
        }.getOrNull() ?: return Result.failure(IllegalStateException("مخزن مورد نظر پیدا نشد."))

        return runCatching {
            if (target.exists()) target.delete()
            val allEntries = listPackRawFiles(baseFilesDir, packId).mapNotNull { entry ->
                val text = readPackRawFile(baseFilesDir, packId, entry.relativePath) ?: return@mapNotNull null
                ExtractedSubtitleEntry(entry.relativePath, text)
            }
            val compiled = compileMultiFileEntries(allEntries)
            writeCompiledIndexAndManifest(
                packDir = packDir,
                baseSummary = prevSummary.copy(totalFiles = allEntries.size),
                compiledCues = compiled
            )
        }
    }

    fun saveEditedPackCues(
        context: Context,
        packId: String,
        updatedCues: List<SubtitleScriptCue>
    ): Result<LoadedGameSubtitlePack> =
        saveEditedPackCues(context.filesDir, packId, updatedCues)

    fun saveEditedPackCues(
        baseFilesDir: File,
        packId: String,
        updatedCues: List<SubtitleScriptCue>
    ): Result<LoadedGameSubtitlePack> {
        val packDir = File(getPacksRootDir(baseFilesDir), sanitizeFolderId(packId))
        val existingManifest = File(packDir, MANIFEST_FILE)
        val prevSummary = runCatching {
            GameSubtitlePackSummary.fromJson(JSONObject(existingManifest.readText()))
        }.getOrNull() ?: return Result.failure(IllegalStateException("مخزن بازی پیدا نشد."))

        return runCatching {
            val reindexed = updatedCues.mapIndexed { idx, cue ->
                val norm = SubtitleScriptEngine.normalizeForMatching(cue.sourceText)
                cue.copy(
                    index = idx,
                    normalizedSource = norm,
                    sourceTokens = SubtitleScriptEngine.tokenizeForIndex(norm)
                )
            }
            writeCompiledIndexAndManifest(
                packDir = packDir,
                baseSummary = prevSummary,
                compiledCues = reindexed
            )
        }
    }

    private fun resolveSafeRawFile(baseFilesDir: File, packId: String, relativePath: String): File? {
        if (packId.isBlank() || relativePath.isBlank() || relativePath.contains("..")) return null
        val rawFolder = File(File(getPacksRootDir(baseFilesDir), sanitizeFolderId(packId)), "files")
        rawFolder.mkdirs()
        val canonicalRoot = runCatching { rawFolder.canonicalPath + File.separator }.getOrNull() ?: return null
        val normalizedRel = relativePath.replace('\\', '/').trimStart('/')
        val target = File(rawFolder, normalizedRel)
        val canonicalTarget = runCatching { target.canonicalPath }.getOrNull() ?: return null
        return if (canonicalTarget.startsWith(canonicalRoot)) target else null
    }

    private fun writeCompiledIndexAndManifest(
        packDir: File,
        baseSummary: GameSubtitlePackSummary,
        compiledCues: List<SubtitleScriptCue>
    ): LoadedGameSubtitlePack {
        val sectionCounts = linkedMapOf<ZoneGroup, Int>()
        ZoneGroup.entries.forEach { g ->
            val count = compiledCues.count { it.groupHint == g }
            if (count > 0) sectionCounts[g] = count
        }
        val summary = baseSummary.copy(
            totalCues = compiledCues.size,
            bilingualCues = compiledCues.count { it.sourceText.isNotBlank() && it.translatedText.isNotBlank() },
            timedCues = compiledCues.count { it.startMs >= 0L && it.translatedText.isNotBlank() },
            sectionCounts = sectionCounts
        )
        File(packDir, MANIFEST_FILE).writeText(summary.toJson().toString(2))
        val indexArr = JSONArray()
        compiledCues.forEach { cue ->
            indexArr.put(
                JSONObject().apply {
                    put("s", cue.sourceText)
                    put("t", cue.translatedText)
                    put("g", cue.groupHint.id)
                    if (cue.startMs >= 0L) put("a", cue.startMs)
                    if (cue.endMs >= 0L) put("b", cue.endMs)
                }
            )
        }
        File(packDir, INDEX_FILE).writeText(indexArr.toString())
        return LoadedGameSubtitlePack(summary, compiledCues)
    }

    internal fun persistCompiledPackEntries(
        baseFilesDir: File,
        packId: String,
        gameName: String,
        archiveFileName: String,
        extractedEntries: List<ExtractedSubtitleEntry>
    ): Result<LoadedGameSubtitlePack> = persistCompiledEntries(
        baseFilesDir = baseFilesDir,
        packId = packId,
        gameName = gameName,
        archiveFileName = archiveFileName,
        extractedEntries = extractedEntries
    )

    internal fun writeRawFileAndAppendIndex(
        baseFilesDir: File,
        packId: String,
        relativePath: String,
        rawFileContent: String,
        newCue: SubtitleScriptCue
    ): Boolean {
        val target = resolveSafeRawFile(baseFilesDir, packId, relativePath) ?: return false
        val packDir = File(getPacksRootDir(baseFilesDir), sanitizeFolderId(packId))
        val manifestFile = File(packDir, MANIFEST_FILE)
        val indexFile = File(packDir, INDEX_FILE)
        if (!manifestFile.exists() || !indexFile.exists()) return false

        target.parentFile?.mkdirs()
        target.writeText(rawFileContent, Charsets.UTF_8)

        val prevSummary = GameSubtitlePackSummary.fromJson(JSONObject(manifestFile.readText())) ?: return false
        val indexArr = JSONArray(indexFile.readText())
        indexArr.put(
            JSONObject().apply {
                put("s", newCue.sourceText)
                put("t", newCue.translatedText)
                put("g", newCue.groupHint.id)
                if (newCue.startMs >= 0L) put("a", newCue.startMs)
                if (newCue.endMs >= 0L) put("b", newCue.endMs)
            }
        )
        indexFile.writeText(indexArr.toString())

        val nextSections = prevSummary.sectionCounts.toMutableMap()
        nextSections[newCue.groupHint] = (nextSections[newCue.groupHint] ?: 0) + 1
        val nextSummary = prevSummary.copy(
            totalCues = prevSummary.totalCues + 1,
            bilingualCues = prevSummary.bilingualCues + 1,
            sectionCounts = nextSections
        )
        manifestFile.writeText(nextSummary.toJson().toString(2))
        return true
    }

    private fun persistCompiledEntries(
        baseFilesDir: File,
        packId: String,
        gameName: String,
        archiveFileName: String,
        extractedEntries: List<ExtractedSubtitleEntry>
    ): Result<LoadedGameSubtitlePack> {
        val compiledCues = compileMultiFileEntries(extractedEntries)
        if (compiledCues.isEmpty()) {
            return Result.failure(
                IllegalArgumentException("فایل‌های بسته «$archiveFileName» باز شدند اما دیالوگ یا متن قابل خواندنی در آن‌ها یافت نشد.")
            )
        }
        val cleanId = sanitizeFolderId(packId)
        val packDir = File(getPacksRootDir(baseFilesDir), cleanId).apply {
            if (exists()) deleteRecursively()
            mkdirs()
        }
        val rawFolder = File(packDir, "files").apply { mkdirs() }
        val canonicalRawRoot = rawFolder.canonicalPath + File.separator
        extractedEntries.forEachIndexed { idx, entry ->
            val safeName = sanitizeRelativePath(entry.relativePath, idx)
            val target = File(rawFolder, safeName)
            if (target.canonicalPath.startsWith(canonicalRawRoot)) {
                target.parentFile?.mkdirs()
                runCatching { target.writeText(entry.rawText) }
            }
        }
        val baseSummary = GameSubtitlePackSummary(
            packId = cleanId,
            gameName = gameName,
            folderName = "$PACKS_ROOT_DIR/$cleanId",
            archiveFileName = archiveFileName,
            totalFiles = extractedEntries.size,
            totalCues = compiledCues.size,
            bilingualCues = 0,
            timedCues = 0,
            sectionCounts = emptyMap(),
            createdAtMs = System.currentTimeMillis()
        )
        return Result.success(writeCompiledIndexAndManifest(packDir, baseSummary, compiledCues))
    }

    fun importPackFromUri(
        context: Context,
        uri: Uri,
        preferredGameName: String? = null
    ): Result<LoadedGameSubtitlePack> {
        val fileName = resolveDisplayName(context, uri)
        val bytes = try {
            context.contentResolver.openInputStream(uri)?.use { stream ->
                readBytesWithLimit(stream, MAX_ARCHIVE_BYTES)
            } ?: return Result.failure(IllegalStateException("امکان خواندن فایل انتخاب‌شده وجود ندارد."))
        } catch (e: Exception) {
            return Result.failure(e)
        }
        return importPackFromBytes(
            baseFilesDir = context.filesDir,
            archiveFileName = fileName,
            bytes = bytes,
            preferredGameName = preferredGameName
        )
    }

    fun importPackFromBytes(
        baseFilesDir: File,
        archiveFileName: String,
        bytes: ByteArray,
        preferredGameName: String? = null
    ): Result<LoadedGameSubtitlePack> {
        if (bytes.isEmpty()) {
            return Result.failure(IllegalArgumentException("فایل انتخاب‌شده خالی است."))
        }
        val cleanGameName = deriveGameName(archiveFileName, preferredGameName)
        val ext = archiveFileName.substringAfterLast('.', "").lowercase(Locale.ROOT)
        val isZipMagic = bytes.size >= 4 && bytes[0] == 0x50.toByte() && bytes[1] == 0x4B.toByte()
        val isRarMagic = bytes.size >= 4 &&
            bytes[0] == 0x52.toByte() && bytes[1] == 0x61.toByte() &&
            bytes[2] == 0x72.toByte() && bytes[3] == 0x21.toByte()

        val extractedEntries: List<ExtractedSubtitleEntry> = try {
            when {
                ext == "zip" || isZipMagic -> extractFromZip(bytes)
                ext == "rar" || isRarMagic -> extractFromRar(bytes)
                else -> listOf(
                    ExtractedSubtitleEntry(
                        relativePath = archiveFileName,
                        rawText = SubtitleScriptEngine.decodeTextSmart(bytes)
                    )
                )
            }
        } catch (e: UnsupportedRarV5Exception) {
            return Result.failure(
                IllegalArgumentException(
                    "این فایل از نوع RAR5 فشرده یا رمزدار است. لطفاً فایل را به ZIP (یا RAR نسخه ۴) تبدیل کرده و دوباره وارد کنید."
                )
            )
        } catch (e: Exception) {
            return Result.failure(
                IllegalArgumentException("خطا در باز کردن بسته «$archiveFileName»: ${e.message ?: "فرمت پشتیبانی‌نشده"}")
            )
        }

        if (extractedEntries.isEmpty()) {
            return Result.failure(
                IllegalArgumentException(
                    "هیچ فایل زیرنویس متنی معتبری (SRT, ASS, VTT, JSON, CSV, TXT, XML, PO, STRINGS) درون «$archiveFileName» پیدا نشد."
                )
            )
        }

        val packId = buildPackId(cleanGameName)
        return persistCompiledEntries(
            baseFilesDir = baseFilesDir,
            packId = packId,
            gameName = cleanGameName,
            archiveFileName = archiveFileName,
            extractedEntries = extractedEntries
        )
    }

    private fun extractFromZip(bytes: ByteArray): List<ExtractedSubtitleEntry> {
        val entries = mutableListOf<ExtractedSubtitleEntry>()
        var totalDecodedBytes = 0L
        ZipInputStream(ByteArrayInputStream(bytes)).use { zis ->
            var entry = zis.nextEntry
            while (entry != null) {
                val name = entry.name.replace('\\', '/').trimStart('/')
                if (!entry.isDirectory &&
                    !name.contains("..") &&
                    !name.startsWith("__MACOSX/") &&
                    isSupportedSubtitlePath(name)
                ) {
                    if (entries.size >= MAX_FILES_PER_PACK) break
                    val entryBytes = readBytesWithLimit(zis, MAX_EXTRACTED_TEXT_BYTES - totalDecodedBytes)
                    totalDecodedBytes += entryBytes.size
                    val decoded = SubtitleScriptEngine.decodeTextSmart(entryBytes)
                    if (decoded.isNotBlank()) {
                        entries.add(ExtractedSubtitleEntry(name, decoded))
                    }
                    if (totalDecodedBytes >= MAX_EXTRACTED_TEXT_BYTES) break
                }
                zis.closeEntry()
                entry = zis.nextEntry
            }
        }
        return entries
    }

    private fun extractFromRar(bytes: ByteArray): List<ExtractedSubtitleEntry> {
        val entries = mutableListOf<ExtractedSubtitleEntry>()
        var totalDecodedBytes = 0L
        val tempFile = File.createTempFile("xboxsub_rar_", ".rar")
        try {
            FileOutputStream(tempFile).use { it.write(bytes) }
            Archive(tempFile).use { archive ->
                if (archive.isEncrypted) {
                    throw IllegalArgumentException("بایگانی RAR رمزگذاری شده است؛ لطفاً ابتدا رمز آن را بردارید.")
                }
                var header = archive.nextFileHeader()
                while (header != null) {
                    val rawName = header.fileName.orEmpty().replace('\\', '/').trimStart('/')
                    if (!header.isDirectory &&
                        !header.isEncrypted &&
                        !rawName.contains("..") &&
                        isSupportedSubtitlePath(rawName)
                    ) {
                        if (entries.size >= MAX_FILES_PER_PACK) break
                        val baos = ByteArrayOutputStream()
                        archive.extractFile(header, baos)
                        val entryBytes = baos.toByteArray()
                        totalDecodedBytes += entryBytes.size
                        if (totalDecodedBytes > MAX_EXTRACTED_TEXT_BYTES) break
                        val decoded = SubtitleScriptEngine.decodeTextSmart(entryBytes)
                        if (decoded.isNotBlank()) {
                            entries.add(ExtractedSubtitleEntry(rawName, decoded))
                        }
                    }
                    header = archive.nextFileHeader()
                }
            }
        } finally {
            runCatching { tempFile.delete() }
        }
        return entries
    }

    /**
     * Parses all extracted files, classifies each file's game section (SUBTITLE / GUIDE / OBJECTIVE / FREE),
     * and automatically pairs separate English + Persian sibling files (e.g. `en.srt` + `fa.srt` or
     * `en/dialogue.json` + `fa/dialogue.json`) into bilingual cues for instant 0ms OCR lookup!
     */
    internal fun compileMultiFileEntries(entries: List<ExtractedSubtitleEntry>): List<SubtitleScriptCue> {
        data class ParsedFile(
            val entry: ExtractedSubtitleEntry,
            val section: ZoneGroup,
            val langTag: String, // "EN", "FA", "BILINGUAL"
            val stemKey: String,
            val cues: List<SubtitleScriptCue>
        )

        val parsedFiles = entries.mapNotNull { entry ->
            val section = classifySectionFromPath(entry.relativePath)
            val (_, rawCues) = SubtitleScriptEngine.parseScriptContent(entry.relativePath, entry.rawText)
            if (rawCues.isEmpty()) return@mapNotNull null

            val sectionTaggedCues = rawCues.map { cue ->
                val resolvedGroup = if (cue.groupHint == ZoneGroup.SUBTITLE && section != ZoneGroup.SUBTITLE) {
                    section
                } else {
                    cue.groupHint
                }
                cue.copy(groupHint = resolvedGroup)
            }
            val bilingualCount = sectionTaggedCues.count { it.sourceText.isNotBlank() && it.translatedText.isNotBlank() }
            val langTag = detectEntryLanguageTag(entry.relativePath, sectionTaggedCues, bilingualCount)
            ParsedFile(
                entry = entry,
                section = section,
                langTag = langTag,
                stemKey = buildPairingStemKey(entry.relativePath),
                cues = sectionTaggedCues
            )
        }

        val usedIndices = HashSet<Int>()
        val allCues = mutableListOf<SubtitleScriptCue>()

        // 1. Pair separate EN + FA files that share a stem key (or when pack has exactly 1 EN + 1 FA file per section)
        val enFiles = parsedFiles.withIndex().filter { it.value.langTag == "EN" }
        val faFiles = parsedFiles.withIndex().filter { it.value.langTag == "FA" }

        for ((enIdx, enFile) in enFiles) {
            val faMatch = faFiles.firstOrNull { (faIdx, faFile) ->
                faIdx !in usedIndices &&
                    (faFile.stemKey == enFile.stemKey ||
                        (enFiles.size == 1 && faFiles.size == 1 && faFile.section == enFile.section))
            }
            if (faMatch != null) {
                usedIndices.add(enIdx)
                usedIndices.add(faMatch.index)
                allCues.addAll(pairEnglishAndPersianCues(enFile.cues, faMatch.value.cues, enFile.section))
            }
        }

        // 2. Append all remaining bilingual or standalone files
        parsedFiles.forEachIndexed { idx, parsed ->
            if (idx !in usedIndices) {
                allCues.addAll(parsed.cues)
            }
        }

        // Deduplicate exact (normalizedSource + groupHint) pairs while keeping order
        val deduped = ArrayList<SubtitleScriptCue>(allCues.size)
        val seenKeys = HashSet<String>(allCues.size)
        for (cue in allCues) {
            val key = if (cue.normalizedSource.isNotEmpty()) {
                "${cue.groupHint.id}|${cue.normalizedSource}"
            } else {
                "${cue.groupHint.id}|${cue.startMs}|${cue.translatedText}"
            }
            if (seenKeys.add(key)) {
                deduped.add(cue.copy(index = deduped.size))
            }
        }
        return deduped
    }

    private fun pairEnglishAndPersianCues(
        enCues: List<SubtitleScriptCue>,
        faCues: List<SubtitleScriptCue>,
        fallbackSection: ZoneGroup
    ): List<SubtitleScriptCue> {
        val out = mutableListOf<SubtitleScriptCue>()
        val faByStart = faCues.filter { it.startMs >= 0L }.sortedBy { it.startMs }

        enCues.forEachIndexed { idx, en ->
            val enText = en.sourceText.ifBlank { en.translatedText }
            if (enText.isBlank()) return@forEachIndexed

            val pairedFa: SubtitleScriptCue? = if (en.startMs >= 0L && faByStart.isNotEmpty()) {
                // Match closest Persian cue within ±1800ms
                faByStart.minByOrNull { kotlin.math.abs(it.startMs - en.startMs) }
                    ?.takeIf { kotlin.math.abs(it.startMs - en.startMs) <= 1800L }
                    ?: faCues.getOrNull(idx)
            } else {
                faCues.getOrNull(idx)
            }

            val faText = pairedFa?.translatedText?.ifBlank { pairedFa.sourceText }.orEmpty()
            if (faText.isNotBlank()) {
                val normSrc = SubtitleScriptEngine.normalizeForMatching(enText)
                out.add(
                    SubtitleScriptCue(
                        index = out.size,
                        startMs = if (pairedFa != null && pairedFa.startMs >= 0L) pairedFa.startMs else en.startMs,
                        endMs = if (pairedFa != null && pairedFa.endMs >= 0L) pairedFa.endMs else en.endMs,
                        sourceText = enText.trim(),
                        translatedText = faText.trim(),
                        groupHint = if (en.groupHint != ZoneGroup.SUBTITLE) en.groupHint else fallbackSection,
                        normalizedSource = normSrc,
                        sourceTokens = SubtitleScriptEngine.tokenizeForIndex(normSrc)
                    )
                )
            }
        }
        return out
    }

    internal fun classifySectionFromPath(relativePath: String): ZoneGroup {
        val lower = relativePath.lowercase(Locale.ROOT)
        return when {
            lower.startsWith("free/") || lower.contains("/free/") ||
                lower.contains("note") || lower.contains("book") ||
                lower.contains("letter") || lower.contains("sign") || lower.contains("banner") ||
                lower.contains("extra") -> ZoneGroup.FREE
            lower.contains("guide") || lower.contains("tutorial") || lower.contains("help") ||
                lower.contains("hint") || lower.contains("tip") || lower.contains("control") ||
                lower.contains("hud") || lower.contains("rahnama") -> ZoneGroup.GUIDE
            lower.contains("objective") || lower.contains("mission") || lower.contains("quest") ||
                lower.contains("phone") || lower.contains("sms") || lower.contains("message") ||
                lower.contains("journal") || lower.contains("codex") || lower.contains("diary") ||
                lower.contains("menu") || lower.contains("ui") || lower.contains("item") ||
                lower.contains("inventory") || lower.contains("map") -> ZoneGroup.OBJECTIVE
            lower.contains("free") -> ZoneGroup.FREE
            else -> ZoneGroup.SUBTITLE
        }
    }

    private fun detectEntryLanguageTag(
        relativePath: String,
        cues: List<SubtitleScriptCue>,
        bilingualCount: Int
    ): String {
        if (bilingualCount >= (cues.size / 3).coerceAtLeast(1)) return "BILINGUAL"
        val lower = relativePath.lowercase(Locale.ROOT)
        val hasPersian = cues.take(40).any { PERSIAN_CHAR_REGEX.containsMatchIn(it.translatedText + it.sourceText) }
        val hasLatin = cues.take(40).any { LATIN_CHAR_REGEX.containsMatchIn(it.translatedText + it.sourceText) }
        if (hasPersian && !hasLatin) return "FA"
        if (hasLatin && !hasPersian) return "EN"
        if (Regex("(^|[/._-])(fa|per|persian|farsi)([/._-]|$)").containsMatchIn(lower)) return "FA"
        if (Regex("(^|[/._-])(en|eng|english)([/._-]|$)").containsMatchIn(lower)) return "EN"
        return if (hasPersian) "FA" else "BILINGUAL"
    }

    private fun buildPairingStemKey(relativePath: String): String {
        val noExt = relativePath.substringBeforeLast('.').lowercase(Locale.ROOT)
        return noExt
            .replace(Regex("(^|[/._-])(en|eng|english|fa|per|persian|farsi)([/._-]|$)"), "$1$3")
            .replace(Regex("[/._-]+"), "_")
            .trim('_')
    }

    private fun isSupportedSubtitlePath(path: String): Boolean {
        val ext = path.substringAfterLast('.', "").lowercase(Locale.ROOT)
        return ext in SUPPORTED_SUBTITLE_EXTENSIONS
    }

    private fun deriveGameName(fileName: String, preferred: String?): String {
        val cleanPref = preferred?.trim().orEmpty()
        if (cleanPref.isNotBlank() && cleanPref != "بازی عمومی") return cleanPref
        val stem = fileName.substringAfterLast('/').substringBeforeLast('.')
            .replace('_', ' ')
            .replace('-', ' ')
            .replace(Regex("(?i)\\b(farsi|persian|sub|subs|subtitle|subtitles|ps5|ps4|xbox|pack|mod|fa|en)\\b"), " ")
            .replace(Regex("\\s{2,}"), " ")
            .trim()
        return stem.ifBlank { fileName.substringBeforeLast('.').ifBlank { "بسته بازی" } }
    }

    private fun buildPackId(gameName: String): String {
        val slug = gameName.lowercase(Locale.ROOT)
            .replace(Regex("[^a-z0-9\\u0600-\\u06FF]+"), "_")
            .trim('_')
            .take(28)
            .ifBlank { "game_pack" }
        val suffix = (System.currentTimeMillis() % 100_000L).toString()
        return "${slug}_$suffix"
    }

    private fun sanitizeFolderId(raw: String): String =
        raw.replace(Regex("[^A-Za-z0-9_\\u0600-\\u06FF-]"), "_").take(64)

    private fun sanitizeRelativePath(raw: String, fallbackIdx: Int): String {
        val parts = raw.replace('\\', '/').split('/')
            .map { seg -> seg.replace(Regex("[^A-Za-z0-9._\\u0600-\\u06FF-]"), "_").trim('.') }
            .filter { it.isNotBlank() && it != ".." }
        return if (parts.isEmpty()) "file_$fallbackIdx.txt" else parts.joinToString(File.separator)
    }

    private fun readBytesWithLimit(stream: InputStream, maxBytes: Long): ByteArray {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(16 * 1024)
        var total = 0L
        while (true) {
            val read = stream.read(buf)
            if (read <= 0) break
            total += read
            if (total > maxBytes) {
                throw IllegalArgumentException("حجم بسته زیرنویس بیش از حد مجاز (${maxBytes / (1024 * 1024)} مگابایت) است.")
            }
            out.write(buf, 0, read)
        }
        return out.toByteArray()
    }

    private fun resolveDisplayName(context: Context, uri: Uri): String {
        runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0) return c.getString(idx) ?: "game_pack"
                }
            }
        }
        return uri.lastPathSegment?.substringAfterLast('/') ?: "game_pack"
    }
}
