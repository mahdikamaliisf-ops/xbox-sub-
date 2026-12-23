package com.example.engine

import android.net.Network
import com.example.model.ZoneConfig
import com.example.model.ZoneGroup
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.util.concurrent.TimeUnit
import javax.net.SocketFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject

data class TvPingInfo(
    val ok: Boolean,
    val app: String,
    val versionCode: Int,
    val versionName: String,
    val deviceName: String,
    val protocolVersion: Int
)

class TvHttpClient {

    private val baseClient: OkHttpClient = OkHttpClient.Builder()
        .connectionPool(okhttp3.ConnectionPool(4, 2, TimeUnit.MINUTES))
        .retryOnConnectionFailure(true)
        .build()

    private fun buildClient(wifiNetwork: Network?, timeoutMs: Long): OkHttpClient {
        val builder = baseClient.newBuilder()
            .connectTimeout(timeoutMs, TimeUnit.MILLISECONDS)
            .readTimeout(timeoutMs, TimeUnit.MILLISECONDS)
            .writeTimeout(timeoutMs, TimeUnit.MILLISECONDS)
            .callTimeout(timeoutMs + 800L, TimeUnit.MILLISECONDS)
        if (wifiNetwork != null) {
            builder.socketFactory(wifiNetwork.socketFactory)
        } else {
            builder.socketFactory(SocketFactory.getDefault())
        }
        return builder.build()
    }

    suspend fun ping(
        ip: String,
        port: Int,
        wifiNetwork: Network? = null,
        timeoutMs: Long = 2000L
    ): Result<TvPingInfo> {
        val rawResult = executeGet(ip, port, "/ping", wifiNetwork, timeoutMs) { json ->
            TvPingInfo(
                ok = json.optBoolean("ok", false),
                app = json.optString("app", ""),
                versionCode = json.optInt("versionCode", 0),
                versionName = json.optString("versionName", "").ifBlank { json.optString("version", "1.0") },
                deviceName = json.optString("deviceName", "Android TV"),
                protocolVersion = json.optInt("protocolVersion", 1)
            )
        }
        return rawResult.fold(
            onSuccess = { info ->
                if (info.ok && info.app.equals("XboxSub-TV", ignoreCase = true)) {
                    Result.success(info)
                } else {
                    Result.failure(
                        IllegalStateException("سرویس روی $ip:$port متعلق به XboxSub TV نیست (${info.app.ifBlank { "ناشناس" }})")
                    )
                }
            },
            onFailure = { Result.failure(it) }
        )
    }

    suspend fun getVersion(
        ip: String,
        port: Int,
        wifiNetwork: Network? = null,
        timeoutMs: Long = 2000L
    ): Result<TvPingInfo> = executeGet(ip, port, "/version", wifiNetwork, timeoutMs) { json ->
        TvPingInfo(
            ok = json.optBoolean("ok", false),
            app = json.optString("packageName", "com.aistudio.xboxsub.tv"),
            versionCode = json.optInt("versionCode", 0),
            versionName = json.optString("versionName", "").ifBlank { json.optString("version", "1.0") },
            deviceName = json.optString("packageName", "XboxSub TV"),
            protocolVersion = json.optInt("protocolVersion", 1)
        )
    }

    /**
     * Sends only final approved translated Persian text + group + monotonic sequence + TTL.
     * Raw OCR strings and camera bitmaps are NEVER sent over the wire.
     */
    suspend fun sendOverlay(
        ip: String,
        port: Int,
        group: ZoneGroup,
        translatedText: String,
        sequence: Long,
        ttlMs: Long = 3500L,
        isTest: Boolean = false,
        wifiNetwork: Network? = null,
        onPortRecovered: ((Int) -> Unit)? = null,
        onSequenceSynced: ((Long) -> Unit)? = null
    ): Result<JSONObject> {
        suspend fun postWithSeq(seq: Long): Result<JSONObject> {
            val body = JSONObject().apply {
                put("protocolVersion", 1)
                put("group", group.id)
                put("text", translatedText)
                put("sequence", seq)
                put("ttlMs", ttlMs)
                put("isTest", isTest)
            }
            return executePostWithPortFallback(ip, port, "/overlay", body, wifiNetwork, timeoutMs = 2500L, onPortRecovered)
        }

        val firstRes = postWithSeq(sequence)
        val firstJson = firstRes.getOrNull() ?: return firstRes
        if (!firstJson.optBoolean("ok", true)) {
            val reason = firstJson.optString("reason", "")
            if (reason == "stale_sequence") {
                val tvLastSeq = firstJson.optLong("lastSequence", sequence)
                val syncedSeq = maxOf(tvLastSeq + 1L, sequence + 1L)
                onSequenceSynced?.invoke(syncedSeq)
                val retryRes = postWithSeq(syncedSeq)
                val retryJson = retryRes.getOrNull() ?: return retryRes
                return if (retryJson.optBoolean("ok", true)) {
                    Result.success(retryJson)
                } else {
                    Result.failure(
                        IllegalStateException("تلویزیون نمایش زیرنویس را رد کرد (${retryJson.optString("reason", "unknown")}).")
                    )
                }
            }
            return Result.failure(
                IllegalStateException("تلویزیون نمایش زیرنویس را رد کرد (${reason.ifBlank { "unknown" }}).")
            )
        }
        return firstRes
    }

    suspend fun clearOverlay(
        ip: String,
        port: Int,
        group: ZoneGroup? = null,
        wifiNetwork: Network? = null,
        onPortRecovered: ((Int) -> Unit)? = null
    ): Result<JSONObject> {
        val body = JSONObject().apply {
            put("protocolVersion", 1)
            if (group != null) put("group", group.id)
        }
        return executePostWithPortFallback(ip, port, "/clear", body, wifiNetwork, timeoutMs = 2000L, onPortRecovered)
    }

    suspend fun sendHeartbeat(
        ip: String,
        port: Int,
        wifiNetwork: Network? = null,
        onPortRecovered: ((Int) -> Unit)? = null
    ): Result<JSONObject> {
        val body = JSONObject().apply {
            put("protocolVersion", 1)
            put("timestamp", System.currentTimeMillis())
        }
        return executePostWithPortFallback(ip, port, "/heartbeat", body, wifiNetwork, timeoutMs = 2500L, onPortRecovered)
    }

    suspend fun pushZoneSettingsToTv(
        ip: String,
        port: Int,
        zones: List<ZoneConfig>,
        themePresetId: String? = null,
        wifiNetwork: Network? = null,
        onPortRecovered: ((Int) -> Unit)? = null
    ): Result<JSONObject> {
        val arr = JSONArray()
        zones.forEach { z ->
            arr.put(
                JSONObject().apply {
                    put("group", z.group.id)
                    put("enabled", z.isActive)
                    put("fontChoice", z.fontChoice.id)
                    put("fontSizeSp", (z.fontSizeSp * 1.5f).coerceIn(16f, 64f).toDouble())
                    put("textColorHex", z.textColorHex)
                    put("bgColorHex", z.bgColorHex)
                    put("bgOpacity", z.bgOpacity.toDouble())
                    put("hasBorder", z.hasBorder)
                    put("hasShadow", z.hasShadow)
                }
            )
        }
        val payload = JSONObject().apply {
            put("protocolVersion", 1)
            put("groups", arr)
            if (!themePresetId.isNullOrBlank()) {
                put("themePreset", themePresetId)
            }
        }
        return executePostWithPortFallback(ip, port, "/settings", payload, wifiNetwork, timeoutMs = 2500L, onPortRecovered)
    }

    suspend fun pushThemeOnlyToTv(
        ip: String,
        port: Int,
        themePresetId: String,
        wifiNetwork: Network? = null,
        onPortRecovered: ((Int) -> Unit)? = null
    ): Result<JSONObject> {
        val payload = JSONObject().apply {
            put("protocolVersion", 1)
            put("themePreset", themePresetId)
            put("preserveTvLocalStyles", true)
        }
        return executePostWithPortFallback(ip, port, "/settings", payload, wifiNetwork, timeoutMs = 2500L, onPortRecovered)
    }

    suspend fun pushProfileLayoutToTv(
        ip: String,
        port: Int,
        tvLayouts: List<com.example.model.TvGroupLayoutSpec>,
        themePresetId: String? = null,
        wifiNetwork: Network? = null,
        onPortRecovered: ((Int) -> Unit)? = null
    ): Result<JSONObject> {
        val arr = JSONArray()
        tvLayouts.forEach { layout ->
            arr.put(layout.toTvSettingsJson())
        }
        val payload = JSONObject().apply {
            put("protocolVersion", 1)
            put("applyProfileLayout", true)
            put("preserveTvLocalStyles", false)
            put("groups", arr)
            if (!themePresetId.isNullOrBlank()) {
                put("themePreset", themePresetId)
            }
        }
        return executePostWithPortFallback(ip, port, "/settings", payload, wifiNetwork, timeoutMs = 2500L, onPortRecovered)
    }

    suspend fun fetchTvGroupLayouts(
        ip: String,
        port: Int,
        wifiNetwork: Network? = null
    ): Result<List<com.example.model.TvGroupLayoutSpec>> {
        val res = executeGet(ip, port, "/settings", wifiNetwork, timeoutMs = 2200L) { json ->
            val arr = json.optJSONArray("groups") ?: JSONArray()
            val list = mutableListOf<com.example.model.TvGroupLayoutSpec>()
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                list.add(com.example.model.TvGroupLayoutSpec.fromJson(obj))
            }
            list
        }
        return res
    }

    suspend fun requestLaunch(
        ip: String,
        port: Int,
        forceStartOverlay: Boolean = true,
        wifiNetwork: Network? = null,
        onPortRecovered: ((Int) -> Unit)? = null
    ): Result<JSONObject> {
        val payload = JSONObject().apply {
            put("protocolVersion", 1)
            put("forceStartOverlay", forceStartOverlay)
        }
        return executePostWithPortFallback(ip, port, "/launch", payload, wifiNetwork, timeoutMs = 2500L, onPortRecovered)
    }

    private suspend fun executePostWithPortFallback(
        ip: String,
        primaryPort: Int,
        path: String,
        payload: JSONObject,
        wifiNetwork: Network?,
        timeoutMs: Long,
        onPortRecovered: ((Int) -> Unit)? = null
    ): Result<JSONObject> {
        val primaryRes = executePost(ip, primaryPort, path, payload, wifiNetwork, timeoutMs)
        if (primaryRes.isSuccess) return primaryRes

        // Only probe fallback XboxSub ports (18088/8088) when the configured port is one of the standard TV ports
        val fallbackPorts = when (primaryPort) {
            18088 -> listOf(8088)
            8088 -> listOf(18088)
            else -> emptyList()
        }
        for (altPort in fallbackPorts) {
            val altRes = executePost(ip, altPort, path, payload, wifiNetwork, timeoutMs = 1500L)
            if (altRes.isSuccess) {
                onPortRecovered?.invoke(altPort)
                return altRes
            }
        }
        return primaryRes
    }

    private suspend fun <T> executeGet(
        ip: String,
        port: Int,
        path: String,
        wifiNetwork: Network?,
        timeoutMs: Long,
        mapper: (JSONObject) -> T
    ): Result<T> = withContext(Dispatchers.IO) {
        if (ip.isBlank()) {
            return@withContext Result.failure(IllegalArgumentException("آدرس IP تلویزیون وارد نشده است."))
        }
        val req = Request.Builder().url("http://$ip:$port$path").get().build()
        val networksToTry: List<Network?> = if (wifiNetwork != null) listOf(wifiNetwork, null) else listOf(null)
        var lastException: Exception? = null

        for (net in networksToTry) {
            try {
                buildClient(net, timeoutMs).newCall(req).execute().use { resp ->
                    val raw = resp.body?.string().orEmpty()
                    if (!resp.isSuccessful) {
                        return@withContext Result.failure(
                            IllegalStateException("خطای HTTP تلویزیون (کد ${resp.code} روی پورت $port): $raw")
                        )
                    }
                    val json = JSONObject(raw)
                    return@withContext Result.success(mapper(json))
                }
            } catch (e: IOException) {
                lastException = e
            } catch (e: Exception) {
                return@withContext Result.failure(IllegalStateException(classifyNetworkError(e, ip, port), e))
            }
        }
        val err = lastException ?: IOException("اتصال برقرار نشد")
        Result.failure(IllegalStateException(classifyNetworkError(err, ip, port), err))
    }

    private suspend fun executePost(
        ip: String,
        port: Int,
        path: String,
        payload: JSONObject,
        wifiNetwork: Network?,
        timeoutMs: Long
    ): Result<JSONObject> = withContext(Dispatchers.IO) {
        if (ip.isBlank()) {
            return@withContext Result.failure(IllegalArgumentException("آدرس IP تلویزیون وارد نشده است."))
        }
        val req = Request.Builder()
            .url("http://$ip:$port$path")
            .post(payload.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
            .build()
        val networksToTry: List<Network?> = if (wifiNetwork != null) listOf(wifiNetwork, null) else listOf(null)
        var lastException: Exception? = null

        for (net in networksToTry) {
            try {
                buildClient(net, timeoutMs).newCall(req).execute().use { resp ->
                    val raw = resp.body?.string().orEmpty()
                    if (!resp.isSuccessful) {
                        return@withContext Result.failure(
                            IllegalStateException("خطای HTTP تلویزیون (کد ${resp.code} روی پورت $port): $raw")
                        )
                    }
                    val json = try {
                        JSONObject(raw)
                    } catch (_: Exception) {
                        return@withContext Result.failure(IllegalStateException("پاسخ JSON نامعتبر از تلویزیون: $raw"))
                    }
                    return@withContext Result.success(json)
                }
            } catch (e: IOException) {
                lastException = e
            } catch (e: Exception) {
                return@withContext Result.failure(IllegalStateException(classifyNetworkError(e, ip, port), e))
            }
        }
        val err = lastException ?: IOException("اتصال برقرار نشد")
        Result.failure(IllegalStateException(classifyNetworkError(err, ip, port), err))
    }

    private fun classifyNetworkError(e: Exception, ip: String, port: Int): String {
        return when (e) {
            is SocketTimeoutException -> "تایم‌اوت در ارتباط با تلویزیون ($ip:$port)"
            is ConnectException -> "پورت تلویزیون بسته است یا برنامه XboxSub TV در حال اجرا نیست ($ip:$port)"
            is IOException -> "خطای شبکه Wi-Fi: ${e.message ?: "اتصال برقرار نشد"}"
            else -> "خطای غیرمنتظره ارتباطی: ${e.message ?: "نامشخص"}"
        }
    }
}
