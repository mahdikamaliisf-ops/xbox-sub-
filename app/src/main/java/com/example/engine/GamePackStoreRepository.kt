package com.example.engine

import android.content.Context
import com.example.model.ZoneGroup
import java.io.File
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject

data class RemoteGamePackCatalogItem(
    val packId: String,
    val title: String,
    val titleFa: String,
    val downloadUrl: String,
    val cueCount: Int = 0,
    val sizeMb: Float = 0f,
    val descriptionFa: String = ""
)

/**
 * GlossaSub-inspired Online Game Pack Store + Multi-Game Built-in Seeder + Auto-Learning Cache Store.
 *
 * - Installs any or all 8 built-in starter packs into dedicated isolated folders (`game_subtitle_packs/<packId>/`).
 * - Downloads remote JSON catalogs (e.g. GitHub raw / user server) or direct `.zip`/`.rar`/`.oxt`/`.srt` packs.
 * - Persists auto-learned live translations per game into `files/auto_learned/learned_cues.json` so every game's
 *   pack grows organically during gameplay without manual work.
 */
object GamePackStoreRepository {

    private const val AUTO_LEARNED_REL_PATH = "auto_learned/learned_cues.json"
    private const val MAX_REMOTE_PACK_BYTES = 50L * 1024L * 1024L

    private val storeHttpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(12, TimeUnit.SECONDS)
            .readTimeout(45, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .build()
    }

    /**
     * Installs (or restores) a specific built-in game starter pack from `assets/<assetDir>/`
     * into its own isolated folder under `filesDir/game_subtitle_packs/<packId>/`.
     */
    fun installBuiltInGamePack(
        context: Context,
        entry: BuiltInGameCatalogEntry
    ): Result<LoadedGameSubtitlePack> {
        val entries = mutableListOf<ExtractedSubtitleEntry>()
        fun collectAssets(assetPath: String, relPrefix: String) {
            val children = runCatching { context.assets.list(assetPath) }.getOrNull() ?: return
            for (child in children) {
                val full = "$assetPath/$child"
                val rel = if (relPrefix.isEmpty()) child else "$relPrefix/$child"
                val sub = runCatching { context.assets.list(full) }.getOrNull()
                if (sub != null && sub.isNotEmpty()) {
                    collectAssets(full, rel)
                } else {
                    val text = runCatching {
                        context.assets.open(full).use { SubtitleScriptEngine.decodeTextSmart(it.readBytes()) }
                    }.getOrNull()
                    if (!text.isNullOrBlank()) {
                        entries.add(ExtractedSubtitleEntry(rel, text))
                    }
                }
            }
        }
        collectAssets(entry.assetDir, "")
        if (entries.isEmpty()) {
            return Result.failure(IllegalStateException("فایل‌های مخزن داخلی «${entry.title}» در بسته برنامه یافت نشدند."))
        }
        return GameSubtitlePackRepository.persistCompiledPackEntries(
            baseFilesDir = context.filesDir,
            packId = entry.packId,
            gameName = entry.title,
            archiveFileName = "${entry.packId}_pack.zip",
            extractedEntries = entries
        )
    }

    /**
     * Installs all 8 built-in game packs into their isolated folders if not already installed,
     * enabling instant multi-game switching & stress-testing.
     */
    fun installAllBuiltInPacks(
        context: Context,
        overwriteExisting: Boolean = false
    ): List<LoadedGameSubtitlePack> {
        val results = mutableListOf<LoadedGameSubtitlePack>()
        for (entry in GameLibraryCatalog.ALL_GAMES) {
            if (!overwriteExisting) {
                val existing = GameSubtitlePackRepository.loadPackById(context, entry.packId)
                if (existing != null) {
                    results.add(existing)
                    continue
                }
            }
            installBuiltInGamePack(context, entry).onSuccess { results.add(it) }
        }
        return results
    }

    /**
     * Resolves GitHub repository shorthand or full GitHub URLs into a direct raw `catalog.json` URL.
     * Examples:
     * - `owner/repo` -> `https://raw.githubusercontent.com/owner/repo/main/packs/catalog.json`
     * - `https://github.com/owner/repo` -> `https://raw.githubusercontent.com/owner/repo/main/packs/catalog.json`
     * - `https://github.com/owner/repo/blob/main/packs/catalog.json` -> `https://raw.githubusercontent.com/owner/repo/main/packs/catalog.json`
     * - `https://example.com/catalog.json` -> unchanged
     */
    internal fun resolveCatalogUrl(input: String): String {
        val raw = input.trim().removeSuffix("/")
        if (raw.isEmpty()) return ""

        // Shorthand: owner/repo or owner/repo@branch
        val shorthandMatch = Regex("^([A-Za-z0-9_.-]+)/([A-Za-z0-9_.-]+)(?:@([A-Za-z0-9_./-]+))?$").matchEntire(raw)
        if (shorthandMatch != null) {
            val owner = shorthandMatch.groupValues[1]
            val repo = shorthandMatch.groupValues[2]
            val branch = shorthandMatch.groupValues[3].ifBlank { "main" }
            return "https://raw.githubusercontent.com/$owner/$repo/$branch/packs/catalog.json"
        }

        // Full GitHub blob URL -> raw.githubusercontent.com
        val blobMatch = Regex(
            "^https?://(?:www\\.)?github\\.com/([^/]+)/([^/]+)/blob/([^/]+)/(.+)$",
            RegexOption.IGNORE_CASE
        ).matchEntire(raw)
        if (blobMatch != null) {
            val (owner, repo, branch, path) = blobMatch.destructured
            return "https://raw.githubusercontent.com/$owner/$repo/$branch/$path"
        }

        // GitHub tree URL -> <branch>/packs/catalog.json
        val treeMatch = Regex(
            "^https?://(?:www\\.)?github\\.com/([^/]+)/([^/]+)/tree/([^/]+)(?:/(.*))?$",
            RegexOption.IGNORE_CASE
        ).matchEntire(raw)
        if (treeMatch != null) {
            val owner = treeMatch.groupValues[1]
            val repo = treeMatch.groupValues[2]
            val branch = treeMatch.groupValues[3]
            val subPath = treeMatch.groupValues[4].trim('/')
            val targetPath = when {
                subPath.endsWith(".json", ignoreCase = true) -> subPath
                subPath.isEmpty() -> "packs/catalog.json"
                else -> "$subPath/catalog.json"
            }
            return "https://raw.githubusercontent.com/$owner/$repo/$branch/$targetPath"
        }

        // GitHub repo root URL -> main/packs/catalog.json
        val repoRootMatch = Regex(
            "^https?://(?:www\\.)?github\\.com/([^/]+)/([^/]+?)(?:\\.git)?$",
            RegexOption.IGNORE_CASE
        ).matchEntire(raw)
        if (repoRootMatch != null) {
            val (owner, repo) = repoRootMatch.destructured
            return "https://raw.githubusercontent.com/$owner/$repo/main/packs/catalog.json"
        }

        return raw
    }

    /**
     * Resolves direct download URLs, GitHub blob links, and relative catalog paths (e.g. `dist/gtav_default.zip`).
     */
    internal fun resolvePackDownloadUrl(downloadUrl: String, baseCatalogUrl: String? = null): String {
        val raw = downloadUrl.trim()
        if (raw.isEmpty()) return ""

        val blobMatch = Regex(
            "^https?://(?:www\\.)?github\\.com/([^/]+)/([^/]+)/blob/([^/]+)/(.+)$",
            RegexOption.IGNORE_CASE
        ).matchEntire(raw)
        if (blobMatch != null) {
            val (owner, repo, branch, path) = blobMatch.destructured
            return "https://raw.githubusercontent.com/$owner/$repo/$branch/$path"
        }

        if (raw.startsWith("https://", ignoreCase = true) || raw.startsWith("http://", ignoreCase = true)) {
            return raw
        }

        val base = baseCatalogUrl?.trim().orEmpty()
        if (base.startsWith("https://", ignoreCase = true) || base.startsWith("http://", ignoreCase = true)) {
            val baseDir = base.substringBefore('?').substringBeforeLast('/')
            val cleanRel = raw.removePrefix("./").removePrefix("/")
            return "$baseDir/$cleanRel"
        }
        return raw
    }

    /**
     * Fetches a remote Game Pack Store Catalog JSON from a GitHub repo shorthand (`owner/repo`),
     * GitHub Raw URL, or custom server.
     * Expected format:
     * `[{"packId":"gtav_full","title":"GTA V Complete","titleFa":"جی‌تی‌ای ۵ کامل","downloadUrl":"dist/gtav_default.zip","cueCount":85000,"sizeMb":4.2}]`
     * or `{"games": [...]}`.
     */
    suspend fun fetchRemoteCatalog(catalogUrl: String): Result<List<RemoteGamePackCatalogItem>> =
        withContext(Dispatchers.IO) {
            val cleanUrl = resolveCatalogUrl(catalogUrl)
            if (!cleanUrl.startsWith("https://", ignoreCase = true) && !cleanUrl.startsWith("http://", ignoreCase = true)) {
                return@withContext Result.failure(
                    IllegalArgumentException("آدرس مخزن نامعتبر است. مثال: owner/repo یا لینک https://...catalog.json")
                )
            }
            runCatching {
                val req = Request.Builder()
                    .url(cleanUrl)
                    .header("User-Agent", "XboxSub-PackStore/3.0")
                    .get()
                    .build()
                storeHttpClient.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) {
                        throw IllegalStateException("خطای سرور کاتالوگ (کد HTTP ${resp.code})")
                    }
                    val body = resp.body?.string().orEmpty().trim()
                    parseRemoteCatalogJson(body, cleanUrl)
                }
            }
        }

    internal fun parseRemoteCatalogJson(
        rawJson: String,
        baseCatalogUrl: String? = null
    ): List<RemoteGamePackCatalogItem> {
        val arr = if (rawJson.startsWith("[")) {
            JSONArray(rawJson)
        } else {
            val obj = JSONObject(rawJson)
            obj.optJSONArray("games") ?: obj.optJSONArray("packs") ?: JSONArray()
        }
        val out = mutableListOf<RemoteGamePackCatalogItem>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val rawDownloadUrl = o.optString("downloadUrl", o.optString("url", "")).trim()
            val resolvedUrl = resolvePackDownloadUrl(rawDownloadUrl, baseCatalogUrl)
            val title = o.optString("title", o.optString("name", "")).trim()
            if (resolvedUrl.isEmpty() || title.isEmpty()) continue
            val packId = o.optString("packId", o.optString("id", ""))
                .trim()
                .ifEmpty { title.lowercase().replace(Regex("[^a-z0-9]+"), "_").trim('_') }
            out.add(
                RemoteGamePackCatalogItem(
                    packId = packId,
                    title = title,
                    titleFa = o.optString("titleFa", title).trim(),
                    downloadUrl = resolvedUrl,
                    cueCount = o.optInt("cueCount", 0),
                    sizeMb = o.optDouble("sizeMb", 0.0).toFloat(),
                    descriptionFa = o.optString("descriptionFa", "").trim()
                )
            )
        }
        return out
    }

    /**
     * Downloads a remote `.zip`, `.rar`, `.oxt`, `.srt`, `.json`, or `.txt` subtitle pack from a direct URL
     * and installs it cleanly into an isolated game folder.
     */
    suspend fun downloadAndInstallPackFromUrl(
        context: Context,
        downloadUrl: String,
        preferredGameName: String? = null
    ): Result<LoadedGameSubtitlePack> = withContext(Dispatchers.IO) {
        val cleanUrl = resolvePackDownloadUrl(downloadUrl)
        if (!cleanUrl.startsWith("https://", ignoreCase = true) && !cleanUrl.startsWith("http://", ignoreCase = true)) {
            return@withContext Result.failure(IllegalArgumentException("لینک دانلود باید با https:// یا http:// شروع شود."))
        }
        runCatching {
            val req = Request.Builder()
                .url(cleanUrl)
                .header("User-Agent", "XboxSub-PackStore/3.0")
                .get()
                .build()
            val fileName = cleanUrl.substringBefore('?').substringAfterLast('/').ifBlank { "remote_game_pack.zip" }
            val bytes = storeHttpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    throw IllegalStateException("خطا در دانلود فایل زیرنویس (کد HTTP ${resp.code})")
                }
                val contentLen = resp.body?.contentLength() ?: -1L
                if (contentLen > MAX_REMOTE_PACK_BYTES) {
                    throw IllegalArgumentException("حجم فایل بیشتر از ۵۰ مگابایت است.")
                }
                resp.body?.bytes() ?: throw IllegalStateException("فایل دریافت‌شده خالی است.")
            }
            if (bytes.size.toLong() > MAX_REMOTE_PACK_BYTES) {
                throw IllegalArgumentException("حجم فایل بیشتر از ۵۰ مگابایت است.")
            }
            GameSubtitlePackRepository.importPackFromBytes(
                baseFilesDir = context.filesDir,
                archiveFileName = fileName,
                bytes = bytes,
                preferredGameName = preferredGameName
            ).getOrThrow()
        }
    }

    /**
     * Auto-Learning Per-Game Cache:
     * Saves a newly live-translated (EN -> FA) pair inside the active game's isolated folder
     * (`files/auto_learned/learned_cues.json`) and updates `pack_index.json` incrementally so the
     * learned line persists across app restarts and hits in 0ms offline forever.
     */
    @Synchronized
    fun persistAutoLearnedCue(
        baseFilesDir: File,
        packId: String,
        sourceEn: String,
        translatedFa: String,
        group: ZoneGroup
    ): Boolean {
        if (packId.isBlank() || sourceEn.isBlank() || translatedFa.isBlank()) return false
        val cleanSrc = sourceEn.trim()
        val cleanFa = translatedFa.trim()
        if (cleanSrc.length < 3 || cleanFa.length < 2) return false
        if (SubtitleScriptEngine.isDisallowedForAutoLearn(cleanSrc, cleanFa)) return false

        return runCatching {
            val existingRaw = GameSubtitlePackRepository.readPackRawFile(baseFilesDir, packId, AUTO_LEARNED_REL_PATH)
            val arr = if (!existingRaw.isNullOrBlank()) {
                runCatching { JSONArray(existingRaw) }.getOrElse { JSONArray() }
            } else {
                JSONArray()
            }
            val normNew = SubtitleScriptEngine.normalizeForMatching(cleanSrc)
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                if (SubtitleScriptEngine.normalizeForMatching(obj.optString("en", "")) == normNew) {
                    return@runCatching false // Already learned
                }
            }
            // Cap auto-learned cache per game at 6,000 entries to keep disk & RAM lightweight
            if (arr.length() >= 6_000) return@runCatching false

            arr.put(
                JSONObject().apply {
                    put("en", cleanSrc)
                    put("fa", cleanFa)
                    put("group", group.id)
                }
            )
            GameSubtitlePackRepository.writeRawFileAndAppendIndex(
                baseFilesDir = baseFilesDir,
                packId = packId,
                relativePath = AUTO_LEARNED_REL_PATH,
                rawFileContent = arr.toString(2),
                newCue = SubtitleScriptCue(
                    index = 0,
                    startMs = -1L,
                    endMs = -1L,
                    sourceText = cleanSrc,
                    translatedText = cleanFa,
                    groupHint = group,
                    normalizedSource = normNew,
                    sourceTokens = SubtitleScriptEngine.tokenizeForIndex(normNew)
                )
            )
        }.getOrDefault(false)
    }
}
