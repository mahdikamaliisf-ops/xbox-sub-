package com.aistudio.xboxsub.tv

import android.os.Build
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.BindException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URI

data class HttpResponsePayload(
    val statusCode: Int,
    val statusText: String,
    val bodyJson: String
)

object TvHttpServer {
    private const val TAG = "TvHttpServer"
    private const val PROTOCOL_VERSION = 1
    const val APP_VERSION_NAME = "2.6.0"
    const val APP_VERSION_CODE = 8

    private val MULTI_SLASH_REGEX = Regex("/+")
    private val socketPermits = Semaphore(permits = 12)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var acceptJob: Job? = null
    @Volatile
    private var serverSocket: ServerSocket? = null
    @Volatile
    private var manuallyStopped: Boolean = false

    @Volatile
    var boundPort: Int = TvPreferencesStore.DEFAULT_HTTP_PORT
        private set

    fun isRunning(): Boolean =
        acceptJob?.isActive == true && serverSocket?.isClosed == false && !manuallyStopped

    fun start(port: Int = TvPreferencesStore.DEFAULT_HTTP_PORT, onStateChange: (TvConnectionState) -> Unit) {
        if (acceptJob?.isActive == true && boundPort == port && serverSocket?.isClosed == false && !manuallyStopped) {
            return
        }
        stop()
        manuallyStopped = false

        acceptJob = scope.launch {
            while (isActive && !manuallyStopped) {
                var ss: ServerSocket? = null
                var lastError: Exception? = null
                for (attempt in 1..4) {
                    try {
                        val candidate = ServerSocket()
                        candidate.reuseAddress = true
                        candidate.bind(InetSocketAddress(InetAddress.getByName("0.0.0.0"), port), 16)
                        ss = candidate
                        break
                    } catch (e: BindException) {
                        lastError = e
                        delay(350L)
                    } catch (e: Exception) {
                        lastError = e
                        delay(350L)
                    }
                }

                if (ss == null) {
                    if (isActive && !manuallyStopped) {
                        Log.e(TAG, "HTTP server bind error on port $port: ${lastError?.message}")
                        onStateChange(TvConnectionState.ERROR)
                        delay(2_000L)
                        continue
                    } else {
                        return@launch
                    }
                }

                try {
                    serverSocket = ss
                    boundPort = ss.localPort
                    onStateChange(TvConnectionState.LISTENING)

                    while (isActive && !manuallyStopped && !ss.isClosed) {
                        val client = ss.accept()
                        launch {
                            socketPermits.withPermit {
                                handleSocket(client)
                            }
                        }
                    }
                } catch (e: Exception) {
                    if (isActive && !manuallyStopped) {
                        Log.w(TAG, "HTTP server socket interrupted: ${e.message}")
                        runCatching { ss.close() }
                        serverSocket = null
                        delay(600L)
                    }
                } finally {
                    if (serverSocket === ss) {
                        runCatching { ss.close() }
                        serverSocket = null
                    }
                }
            }
        }
    }

    fun stop() {
        manuallyStopped = true
        acceptJob?.cancel()
        acceptJob = null
        try {
            serverSocket?.close()
        } catch (_: Exception) {}
        serverSocket = null
    }

    private fun handleSocket(socket: Socket) {
        try {
            socket.soTimeout = 2500
            runCatching { socket.tcpNoDelay = true }
            val input = BufferedInputStream(socket.getInputStream(), 2048)
            val request = readHttpRequest(input)
            val response = if (request == null) {
                HttpResponsePayload(400, "Bad Request", """{"ok":false,"error":"malformed_http_request"}""")
            } else {
                routeRequest(request.first, request.second, request.third)
            }

            val isHead = request?.first.equals("HEAD", ignoreCase = true)
            val bodyBytes = response.bodyJson.toByteArray(Charsets.UTF_8)
            val headers = buildString(160) {
                append("HTTP/1.1 ").append(response.statusCode).append(' ').append(response.statusText).append("\r\n")
                append("Content-Type: application/json; charset=utf-8\r\n")
                append("Content-Length: ").append(bodyBytes.size).append("\r\n")
                append("Connection: close\r\n")
                append("X-XboxSub-Protocol: ").append(PROTOCOL_VERSION).append("\r\n\r\n")
            }
            val out = socket.getOutputStream()
            out.write(headers.toByteArray(Charsets.US_ASCII))
            if (!isHead) {
                out.write(bodyBytes)
            }
            out.flush()
        } catch (_: Exception) {
            // Silent on transient mobile client disconnects to keep TV logcat clean
        } finally {
            try {
                socket.close()
            } catch (_: Exception) {}
        }
    }

    /**
     * Zero-Regex fast-path for high-frequency subtitle/heartbeat/ping routes.
     */
    private fun normalizeHttpPathFast(rawTarget: String): String {
        val len = rawTarget.length
        if (len in 1..20 && rawTarget[0] == '/' &&
            rawTarget.indexOf('?') == -1 &&
            rawTarget.indexOf("//") == -1 &&
            rawTarget.indexOf("://") == -1
        ) {
            val trimmed = if (len > 1 && rawTarget[len - 1] == '/') rawTarget.substring(0, len - 1) else rawTarget
            when (trimmed) {
                "/overlay", "/heartbeat", "/ping", "/status", "/health", "/clear", "/settings", "/version", "/profiles" -> {
                    return trimmed
                }
            }
        }
        return normalizeHttpPath(rawTarget)
    }

    fun normalizeHttpPath(rawTarget: String): String {
        val extracted = try {
            if (rawTarget.startsWith("http://", ignoreCase = true) || rawTarget.startsWith("https://", ignoreCase = true)) {
                URI(rawTarget).path ?: "/"
            } else {
                rawTarget.substringBefore("?")
            }
        } catch (_: Exception) {
            rawTarget.substringBefore("?")
        }
        val collapsed = extracted.trim()
            .replace(MULTI_SLASH_REGEX, "/")
            .trimEnd('/')
            .lowercase()
        val withoutApiPrefix = when {
            collapsed == "/api" -> "/"
            collapsed.startsWith("/api/") -> collapsed.removePrefix("/api")
            else -> collapsed
        }
        return if (withoutApiPrefix.isEmpty()) "/" else withoutApiPrefix
    }

    /**
     * Reads HTTP request line, headers, and optional Content-Length body without Regex overhead.
     */
    fun readHttpRequest(input: InputStream): Triple<String, String, String>? {
        val headerBuffer = ByteArrayOutputStream(256)
        var prev3 = 0
        var prev2 = 0
        var prev1 = 0
        var count = 0
        while (count < 16384) {
            val b = input.read()
            if (b == -1) break
            headerBuffer.write(b)
            count++
            if ((prev3 == '\r'.code && prev2 == '\n'.code && prev1 == '\r'.code && b == '\n'.code) ||
                (prev1 == '\n'.code && b == '\n'.code)
            ) {
                break
            }
            prev3 = prev2
            prev2 = prev1
            prev1 = b
        }

        val headerText = headerBuffer.toString(Charsets.UTF_8.name())
        if (headerText.isBlank()) return null

        var method = ""
        var rawPath = ""
        var contentLength = 0
        var sawRequestLine = false

        var start = 0
        val textLen = headerText.length
        while (start < textLen) {
            val nl = headerText.indexOf('\n', start).let { if (it == -1) textLen else it }
            val lineEnd = if (nl > start && headerText[nl - 1] == '\r') nl - 1 else nl
            if (lineEnd > start) {
                val line = headerText.substring(start, lineEnd).trim()
                if (line.isNotEmpty()) {
                    if (!sawRequestLine) {
                        val sp1 = line.indexOf(' ')
                        if (sp1 <= 0) return null
                        method = line.substring(0, sp1).uppercase()
                        var pStart = sp1 + 1
                        while (pStart < line.length && line[pStart] == ' ') pStart++
                        val sp2 = line.indexOf(' ', pStart).let { if (it == -1) line.length else it }
                        if (sp2 <= pStart) return null
                        rawPath = normalizeHttpPathFast(line.substring(pStart, sp2))
                        sawRequestLine = true
                    } else {
                        val colon = line.indexOf(':')
                        if (colon > 0 && line.regionMatches(0, "content-length", 0, 14, ignoreCase = true) && colon == 14) {
                            contentLength = line.substring(colon + 1).trim().toIntOrNull()?.coerceIn(0, 1024 * 256) ?: 0
                        }
                    }
                }
            }
            start = nl + 1
        }

        if (!sawRequestLine) return null

        val body = if (contentLength > 0) {
            val bytes = ByteArray(contentLength)
            var totalRead = 0
            while (totalRead < contentLength) {
                val n = input.read(bytes, totalRead, contentLength - totalRead)
                if (n <= 0) break
                totalRead += n
            }
            String(bytes, 0, totalRead, Charsets.UTF_8)
        } else ""

        return Triple(method, rawPath, body)
    }

    /**
     * Pure HTTP router for both live server sockets and unit/parser testing.
     */
    fun routeRequest(method: String, rawPath: String, body: String): HttpResponsePayload {
        val normalizedMethod = method.trim().uppercase()
        val path = normalizeHttpPathFast(rawPath)
        return try {
            when {
                (normalizedMethod == "GET" || normalizedMethod == "HEAD") &&
                    (path == "/ping" || path == "/" || path == "/status" || path == "/health") -> {
                    val modelLabel = Build.MODEL?.takeIf { it.isNotBlank() }?.let { "XboxSub TV ($it)" } ?: "XboxSub TV"
                    val json = JSONObject().apply {
                        put("ok", true)
                        put("app", "XboxSub-TV")
                        put("packageName", "com.aistudio.xboxsub.tv")
                        put("deviceName", modelLabel)
                        put("protocolVersion", PROTOCOL_VERSION)
                        put("version", APP_VERSION_NAME)
                        put("versionName", APP_VERSION_NAME)
                        put("versionCode", APP_VERSION_CODE)
                        put("port", boundPort)
                        val activeProfile = TvReceiverManager.getActiveProfile()
                        put("themePreset", TvReceiverManager.themePreset.value.id)
                        put("activeProfileId", activeProfile?.id ?: "")
                        put("activeProfileName", activeProfile?.name ?: "")
                        put("overlayRunning", TvReceiverManager.isOverlayServiceRunning.value)
                        put("activeGroups", JSONArray(TvReceiverManager.activeSubtitles.value.keys.map { it.id }))
                        put("timestamp", System.currentTimeMillis())
                    }
                    HttpResponsePayload(200, "OK", json.toString())
                }

                (normalizedMethod == "GET" || normalizedMethod == "HEAD") && path == "/version" -> {
                    val json = JSONObject().apply {
                        put("ok", true)
                        put("app", "XboxSub-TV")
                        put("packageName", "com.aistudio.xboxsub.tv")
                        put("version", APP_VERSION_NAME)
                        put("versionName", APP_VERSION_NAME)
                        put("versionCode", APP_VERSION_CODE)
                        put("protocolVersion", PROTOCOL_VERSION)
                    }
                    HttpResponsePayload(200, "OK", json.toString())
                }

                normalizedMethod == "POST" && path == "/overlay" -> {
                    val json = JSONObject(body)
                    val group = TvGroupType.fromId(json.optString("group", "SUBTITLE"))
                    val text = json.optString("text", "")
                    val seq = json.optLong("sequence", 0L)
                    val ttlMs = if (json.has("ttlMs") && !json.isNull("ttlMs")) json.optLong("ttlMs") else null
                    val isTest = json.optBoolean("isTest", false)
                    val res = TvReceiverManager.handleIncomingOverlay(
                        group = group,
                        text = text,
                        sequence = seq,
                        ttlMs = ttlMs,
                        isTest = isTest
                    )
                    HttpResponsePayload(200, "OK", res.toString())
                }

                normalizedMethod == "POST" && path == "/clear" -> {
                    val groupRaw = if (body.isNotBlank()) {
                        JSONObject(body).optString("group", "ALL")
                    } else "ALL"

                    if (groupRaw.equals("ALL", ignoreCase = true)) {
                        TvReceiverManager.clearAllSubtitles()
                    } else {
                        TvReceiverManager.clearGroup(TvGroupType.fromId(groupRaw))
                    }
                    HttpResponsePayload(200, "OK", JSONObject().apply {
                        put("ok", true)
                        put("cleared", groupRaw)
                    }.toString())
                }

                (normalizedMethod == "POST" || normalizedMethod == "GET") && path == "/heartbeat" -> {
                    val res = TvReceiverManager.recordHeartbeat()
                    HttpResponsePayload(200, "OK", res.toString())
                }

                (normalizedMethod == "GET" || normalizedMethod == "HEAD") && path == "/settings" -> {
                    val groupsArr = JSONArray()
                    TvGroupType.entries.forEach { g ->
                        val cfg = TvReceiverManager.groupConfigs.value[g] ?: TvGroupStyleConfig.defaultFor(g)
                        groupsArr.put(cfg.toJson())
                    }
                    val activeProfile = TvReceiverManager.getActiveProfile()
                    HttpResponsePayload(200, "OK", JSONObject().apply {
                        put("ok", true)
                        put("themePreset", TvReceiverManager.themePreset.value.id)
                        put("activeProfileId", activeProfile?.id ?: "")
                        put("activeProfileName", activeProfile?.name ?: "")
                        put("overlayRunning", TvReceiverManager.isOverlayServiceRunning.value)
                        put("groups", groupsArr)
                    }.toString())
                }

                normalizedMethod == "POST" && path == "/settings" -> {
                    val json = JSONObject(body)
                    val res = TvReceiverManager.applyRemoteSettings(json)
                    val code = if (res.optBoolean("ok")) 200 else 400
                    HttpResponsePayload(code, if (code == 200) "OK" else "Bad Request", res.toString())
                }

                (normalizedMethod == "GET" || normalizedMethod == "HEAD") && path == "/profiles" -> {
                    val arr = JSONArray()
                    TvReceiverManager.gameProfiles.value.forEach { arr.put(it.toJson()) }
                    HttpResponsePayload(200, "OK", JSONObject().apply {
                        put("ok", true)
                        put("activeProfileId", TvReceiverManager.activeProfileId.value ?: "")
                        put("profiles", arr)
                    }.toString())
                }

                normalizedMethod == "POST" && path == "/profiles/save" -> {
                    val json = JSONObject(body)
                    val profileId = json.optString("id").trim()
                    val name = json.optString("name").trim()
                    val note = json.optString("note", "").trim()
                    val saved = if (profileId.isNotEmpty() && TvReceiverManager.gameProfiles.value.any { it.id == profileId }) {
                        TvReceiverManager.updateProfileWithCurrentSettings(profileId)
                    } else {
                        TvReceiverManager.saveCurrentAsProfile(name = name, note = note)
                    }
                    if (saved != null) {
                        HttpResponsePayload(200, "OK", JSONObject().apply {
                            put("ok", true)
                            put("profile", saved.toJson())
                        }.toString())
                    } else {
                        HttpResponsePayload(400, "Bad Request", JSONObject().apply {
                            put("ok", false)
                            put("error", "invalid_profile_name")
                        }.toString())
                    }
                }

                normalizedMethod == "POST" && path == "/profiles/apply" -> {
                    val json = JSONObject(body)
                    val profileId = json.optString("id").trim()
                    val includeTheme = json.optBoolean("includeTheme", true)
                    val applied = TvReceiverManager.applyProfile(profileId, includeTheme = includeTheme)
                    if (applied != null) {
                        HttpResponsePayload(200, "OK", JSONObject().apply {
                            put("ok", true)
                            put("activeProfileId", applied.id)
                            put("activeProfileName", applied.name)
                        }.toString())
                    } else {
                        HttpResponsePayload(404, "Not Found", JSONObject().apply {
                            put("ok", false)
                            put("error", "profile_not_found")
                        }.toString())
                    }
                }

                normalizedMethod == "POST" && path == "/profiles/delete" -> {
                    val json = JSONObject(body)
                    val profileId = json.optString("id").trim()
                    val deleted = TvReceiverManager.deleteProfile(profileId)
                    HttpResponsePayload(
                        if (deleted) 200 else 400,
                        if (deleted) "OK" else "Bad Request",
                        JSONObject().apply {
                            put("ok", deleted)
                            if (!deleted) put("error", "cannot_delete_profile")
                        }.toString()
                    )
                }

                (normalizedMethod == "POST" || normalizedMethod == "GET") &&
                    (path == "/launch" || path == "/overlay/start") -> {
                    val forceStart = if (body.isNotBlank()) {
                        runCatching { JSONObject(body).optBoolean("forceStartOverlay", true) }.getOrDefault(true)
                    } else {
                        true
                    }
                    if (forceStart) {
                        (TvReceiverManager.onForceOverlayStartRequested ?: TvReceiverManager.onLaunchRequested)?.invoke()
                    } else {
                        TvReceiverManager.onLaunchRequested?.invoke()
                    }
                    HttpResponsePayload(200, "OK", JSONObject().apply {
                        put("ok", true)
                        put("launched", true)
                        put("forceStartOverlay", forceStart)
                        put("overlayRunning", TvReceiverManager.isOverlayServiceRunning.value)
                    }.toString())
                }

                (normalizedMethod == "POST" || normalizedMethod == "GET") && path == "/overlay/stop" -> {
                    TvReceiverManager.onOverlayStopRequested?.invoke()
                    HttpResponsePayload(200, "OK", JSONObject().apply {
                        put("ok", true)
                        put("overlayRunning", false)
                    }.toString())
                }

                else -> {
                    HttpResponsePayload(404, "Not Found", JSONObject().apply {
                        put("ok", false)
                        put("error", "endpoint_not_found")
                        put("path", path)
                    }.toString())
                }
            }
        } catch (e: Exception) {
            HttpResponsePayload(400, "Bad Request", JSONObject().apply {
                put("ok", false)
                put("error", e.message ?: "invalid_json")
            }.toString())
        }
    }
}
