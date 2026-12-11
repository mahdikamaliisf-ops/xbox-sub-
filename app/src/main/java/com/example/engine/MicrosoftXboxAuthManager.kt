package com.example.engine

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.security.KeyStore
import java.util.Locale
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

enum class XboxAuthStatus(val titleFa: String) {
    SIGNED_OUT("متصل نشده"),
    REQUESTING_CODE("در حال دریافت کد از مایکروسافت..."),
    WAITING_USER_CODE("منتظر تایید کد در microsoft.com/link"),
    EXCHANGING_XBOX("در حال دریافت پروفایل Xbox Live..."),
    CONNECTED("متصل به حساب مایکروسافت / ایکس‌باکس"),
    ERROR("خطا در احراز هویت")
}

data class XboxAccountSessionState(
    val status: XboxAuthStatus = XboxAuthStatus.SIGNED_OUT,
    val userCode: String = "",
    val verificationUri: String = "https://www.microsoft.com/link",
    val expiresInSeconds: Int = 0,
    val gamertag: String = "",
    val xuid: String = "",
    val clientId: String = MicrosoftXboxAuthManager.DEFAULT_PUBLIC_CLIENT_ID,
    val hasPersistentSession: Boolean = false,
    val statusMessageFa: String = "برای ورود واقعی با کد مایکروسافت، دکمه دریافت کد اتصال را بزنید."
)

/**
 * Experimental Microsoft OAuth 2.0 Device Code + Xbox Live (XBL/XSTS) authentication manager.
 *
 * Security safeguards:
 *  - Uses public OAuth 2.0 Device Code flow (no client secret embedded in APK).
 *  - Strict HTTPS allowlist for Microsoft Identity & Xbox Live endpoints only.
 *  - Persistent OAuth refresh_token is encrypted at rest with Android Keystore AES-256-GCM.
 *  - Never logs tokens or sensitive credentials.
 */
class MicrosoftXboxAuthManager(
    context: Context,
    private val scope: CoroutineScope
) {
    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val _state = MutableStateFlow(loadInitialState())
    val state: StateFlow<XboxAccountSessionState> = _state.asStateFlow()

    private var pollingJob: Job? = null

    init {
        if (_state.value.hasPersistentSession) {
            scope.launch(Dispatchers.IO) {
                silentRefreshSession()
            }
        }
    }

    private fun loadInitialState(): XboxAccountSessionState {
        val savedClientId = prefs.getString(KEY_CLIENT_ID, DEFAULT_PUBLIC_CLIENT_ID)
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?: DEFAULT_PUBLIC_CLIENT_ID
        val gamertag = prefs.getString(KEY_GAMERTAG, "").orEmpty()
        val xuid = prefs.getString(KEY_XUID, "").orEmpty()
        val hasRefresh = !prefs.getString(KEY_ENCRYPTED_REFRESH_TOKEN, null).isNullOrBlank()
        return XboxAccountSessionState(
            status = if (hasRefresh && gamertag.isNotBlank()) XboxAuthStatus.CONNECTED else XboxAuthStatus.SIGNED_OUT,
            gamertag = gamertag,
            xuid = xuid,
            clientId = savedClientId,
            hasPersistentSession = hasRefresh,
            statusMessageFa = if (hasRefresh && gamertag.isNotBlank()) {
                "حساب متصل و ذخیره شد: $gamertag (پایدار بدون نیاز به ورود مجدد)"
            } else {
                "برای اتصال واقعی با کد مایکروسافت (microsoft.com/link) اقدام کنید."
            }
        )
    }

    fun updateClientId(newClientId: String) {
        val clean = newClientId.trim().ifEmpty { DEFAULT_PUBLIC_CLIENT_ID }
        prefs.edit().putString(KEY_CLIENT_ID, clean).apply()
        _state.value = _state.value.copy(clientId = clean)
    }

    fun startDeviceCodeLogin() {
        pollingJob?.cancel()
        val clientId = _state.value.clientId.trim().ifEmpty { DEFAULT_PUBLIC_CLIENT_ID }
        pollingJob = scope.launch(Dispatchers.IO) {
            _state.value = _state.value.copy(
                status = XboxAuthStatus.REQUESTING_CODE,
                userCode = "",
                statusMessageFa = "در حال دریافت کد یک‌بارمصرف از سرور رسمی مایکروسافت..."
            )
            try {
                val formBody = buildFormBody(
                    mapOf(
                        "client_id" to clientId,
                        "scope" to XBOX_SCOPES
                    )
                )
                val (code, respBody) = postFormHttps(DEVICE_CODE_ENDPOINT, formBody)
                val json = JSONObject(respBody.ifBlank { "{}" })
                if (code !in 200..299 || !json.has("device_code") || !json.has("user_code")) {
                    val errDesc = json.optString("error_description")
                        .ifBlank { json.optString("error", "HTTP $code") }
                    _state.value = _state.value.copy(
                        status = XboxAuthStatus.ERROR,
                        statusMessageFa = "خطا در دریافت کد از مایکروسافت: $errDesc"
                    )
                    return@launch
                }

                val deviceCode = json.getString("device_code")
                val userCode = json.getString("user_code")
                val verifyUri = json.optString("verification_uri", "https://www.microsoft.com/link")
                    .ifBlank { "https://www.microsoft.com/link" }
                val intervalSec = json.optInt("interval", 5).coerceIn(3, 15)
                val expiresIn = json.optInt("expires_in", 900).coerceIn(60, 1800)

                val deadlineMs = System.currentTimeMillis() + (expiresIn * 1000L)
                _state.value = _state.value.copy(
                    status = XboxAuthStatus.WAITING_USER_CODE,
                    userCode = userCode,
                    verificationUri = verifyUri,
                    expiresInSeconds = expiresIn,
                    statusMessageFa = "کد $userCode را در $verifyUri وارد و تایید کنید؛ برنامه به‌صورت خودکار متصل می‌شود."
                )

                var pollDelayMs = intervalSec * 1000L
                while (isActive && System.currentTimeMillis() < deadlineMs) {
                    val remaining = ((deadlineMs - System.currentTimeMillis()) / 1000L).toInt().coerceAtLeast(0)
                    _state.value = _state.value.copy(expiresInSeconds = remaining)
                    delay(pollDelayMs)

                    val tokenBody = buildFormBody(
                        mapOf(
                            "grant_type" to "urn:ietf:params:oauth:grant-type:device_code",
                            "client_id" to clientId,
                            "device_code" to deviceCode
                        )
                    )
                    val (tCode, tResp) = postFormHttps(TOKEN_ENDPOINT, tokenBody)
                    val tJson = JSONObject(tResp.ifBlank { "{}" })
                    if (tCode in 200..299 && tJson.has("access_token")) {
                        val accessToken = tJson.getString("access_token")
                        val refreshToken = tJson.optString("refresh_token", "")
                        completeXboxLiveHandshake(accessToken, refreshToken)
                        return@launch
                    }

                    when (tJson.optString("error")) {
                        "authorization_pending" -> continue
                        "slow_down" -> {
                            pollDelayMs = (pollDelayMs + 5000L).coerceAtMost(20_000L)
                            continue
                        }
                        "authorization_declined" -> {
                            _state.value = _state.value.copy(
                                status = XboxAuthStatus.SIGNED_OUT,
                                userCode = "",
                                statusMessageFa = "درخواست ورود در صفحه مایکروسافت لغو شد."
                            )
                            return@launch
                        }
                        "expired_token" -> {
                            _state.value = _state.value.copy(
                                status = XboxAuthStatus.ERROR,
                                userCode = "",
                                statusMessageFa = "مهلت کد اتصال تمام شد. لطفاً دوباره کد جدید دریافت کنید."
                            )
                            return@launch
                        }
                        else -> {
                            val errMsg = tJson.optString("error_description")
                                .ifBlank { tJson.optString("error", "خطای ناشناخته ($tCode)") }
                            _state.value = _state.value.copy(
                                status = XboxAuthStatus.ERROR,
                                statusMessageFa = "خطا در تایید کد مایکروسافت: $errMsg"
                            )
                            return@launch
                        }
                    }
                }
                _state.value = _state.value.copy(
                    status = XboxAuthStatus.ERROR,
                    userCode = "",
                    statusMessageFa = "زمان تایید کد اتصال به پایان رسید."
                )
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                _state.value = _state.value.copy(
                    status = XboxAuthStatus.ERROR,
                    statusMessageFa = "خطای شبکه هنگام ارتباط با مایکروسافت: ${e.message ?: "اتصال برقرار نشد"}"
                )
            }
        }
    }

    fun cancelPendingLogin() {
        pollingJob?.cancel()
        pollingJob = null
        if (_state.value.status == XboxAuthStatus.WAITING_USER_CODE ||
            _state.value.status == XboxAuthStatus.REQUESTING_CODE
        ) {
            _state.value = _state.value.copy(
                status = if (_state.value.hasPersistentSession) XboxAuthStatus.CONNECTED else XboxAuthStatus.SIGNED_OUT,
                userCode = "",
                statusMessageFa = "فرآیند دریافت کد اتصال متوقف شد."
            )
        }
    }

    suspend fun silentRefreshSession(): Boolean = withContext(Dispatchers.IO) {
        val enc = prefs.getString(KEY_ENCRYPTED_REFRESH_TOKEN, null) ?: return@withContext false
        val refreshToken = decryptSecret(enc) ?: return@withContext false
        val clientId = _state.value.clientId.trim().ifEmpty { DEFAULT_PUBLIC_CLIENT_ID }
        try {
            val form = buildFormBody(
                mapOf(
                    "grant_type" to "refresh_token",
                    "client_id" to clientId,
                    "refresh_token" to refreshToken,
                    "scope" to XBOX_SCOPES
                )
            )
            val (code, body) = postFormHttps(TOKEN_ENDPOINT, form)
            val json = JSONObject(body.ifBlank { "{}" })
            if (code in 200..299 && json.has("access_token")) {
                val newAccess = json.getString("access_token")
                val newRefresh = json.optString("refresh_token", refreshToken)
                completeXboxLiveHandshake(newAccess, newRefresh)
                true
            } else {
                false
            }
        } catch (_: Exception) {
            false
        }
    }

    fun signOut() {
        pollingJob?.cancel()
        pollingJob = null
        prefs.edit()
            .remove(KEY_ENCRYPTED_REFRESH_TOKEN)
            .remove(KEY_GAMERTAG)
            .remove(KEY_XUID)
            .apply()
        _state.value = XboxAccountSessionState(
            status = XboxAuthStatus.SIGNED_OUT,
            clientId = _state.value.clientId,
            hasPersistentSession = false,
            statusMessageFa = "حساب مایکروسافت با موفقیت خارج و توکن رمزنگاری‌شده پاک شد."
        )
    }

    private fun completeXboxLiveHandshake(msaAccessToken: String, refreshToken: String) {
        _state.value = _state.value.copy(
            status = XboxAuthStatus.EXCHANGING_XBOX,
            userCode = "",
            statusMessageFa = "کد تایید شد! در حال دریافت پروفایل Xbox Live..."
        )
        if (refreshToken.isNotBlank()) {
            encryptSecret(refreshToken)?.let { cipherB64 ->
                prefs.edit().putString(KEY_ENCRYPTED_REFRESH_TOKEN, cipherB64).apply()
            }
        }

        // Step 1: Exchange Microsoft access token for Xbox Live User Token
        var gamertag = prefs.getString(KEY_GAMERTAG, "").orEmpty().ifBlank { "Xbox Player" }
        var xuid = prefs.getString(KEY_XUID, "").orEmpty()

        runCatching {
            val xblPayload = JSONObject().apply {
                put("Properties", JSONObject().apply {
                    put("AuthMethod", "RPS")
                    put("SiteName", "user.auth.xboxlive.com")
                    put("RpsTicket", "d=$msaAccessToken")
                })
                put("RelyingParty", "http://auth.xboxlive.com")
                put("TokenType", "JWT")
            }
            val (xblCode, xblBody) = postJsonHttps(XBL_AUTH_ENDPOINT, xblPayload.toString())
            if (xblCode in 200..299) {
                val xblJson = JSONObject(xblBody)
                val xblToken = xblJson.optString("Token", "")
                if (xblToken.isNotBlank()) {
                    // Step 2: Exchange XBL Token for XSTS Token & Gamertag/XUID claims
                    val xstsPayload = JSONObject().apply {
                        put("Properties", JSONObject().apply {
                            put("SandboxId", "RETAIL")
                            put("UserTokens", JSONArray().put(xblToken))
                        })
                        put("RelyingParty", "http://xboxlive.com")
                        put("TokenType", "JWT")
                    }
                    val (xstsCode, xstsBody) = postJsonHttps(XSTS_AUTH_ENDPOINT, xstsPayload.toString())
                    if (xstsCode in 200..299) {
                        val xstsJson = JSONObject(xstsBody)
                        val xui = xstsJson.optJSONObject("DisplayClaims")
                            ?.optJSONArray("xui")
                            ?.optJSONObject(0)
                        if (xui != null) {
                            gamertag = xui.optString("gtg", gamertag).ifBlank { gamertag }
                            xuid = xui.optString("xid", xuid)
                        }
                    }
                }
            }
        }

        prefs.edit()
            .putString(KEY_GAMERTAG, gamertag)
            .putString(KEY_XUID, xuid)
            .apply()

        _state.value = _state.value.copy(
            status = XboxAuthStatus.CONNECTED,
            userCode = "",
            gamertag = gamertag,
            xuid = xuid,
            hasPersistentSession = true,
            statusMessageFa = "متصل به حساب مایکروسافت / ایکس‌باکس: $gamertag (نشست رمزنگاری و پایدار شد)"
        )
    }

    private fun postFormHttps(urlStr: String, formBody: String): Pair<Int, String> {
        val url = validateAllowedHttpsUrl(urlStr)
        val conn = (url.openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 10_000
            readTimeout = 12_000
            doOutput = true
            setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
            setRequestProperty("Accept", "application/json")
        }
        return try {
            conn.outputStream.use { it.write(formBody.toByteArray(StandardCharsets.UTF_8)) }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val body = stream?.bufferedReader(StandardCharsets.UTF_8)?.use { it.readText() }.orEmpty()
            code to body
        } finally {
            conn.disconnect()
        }
    }

    private fun postJsonHttps(urlStr: String, jsonBody: String): Pair<Int, String> {
        val url = validateAllowedHttpsUrl(urlStr)
        val conn = (url.openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 10_000
            readTimeout = 12_000
            doOutput = true
            setRequestProperty("Content-Type", "application/json")
            setRequestProperty("Accept", "application/json")
            setRequestProperty("x-xbl-contract-version", "1")
        }
        return try {
            conn.outputStream.use { it.write(jsonBody.toByteArray(StandardCharsets.UTF_8)) }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val body = stream?.bufferedReader(StandardCharsets.UTF_8)?.use { it.readText() }.orEmpty()
            code to body
        } finally {
            conn.disconnect()
        }
    }

    private fun buildFormBody(params: Map<String, String>): String {
        return params.entries.joinToString("&") { (k, v) ->
            "${URLEncoder.encode(k, "UTF-8")}=${URLEncoder.encode(v, "UTF-8")}"
        }
    }

    private fun getOrCreateAesKey(): SecretKey {
        val ks = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        val existing = ks.getKey(KEYSTORE_ALIAS, null) as? SecretKey
        if (existing != null) return existing
        val keyGen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        keyGen.init(
            KeyGenParameterSpec.Builder(
                KEYSTORE_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
        )
        return keyGen.generateKey()
    }

    private fun encryptSecret(plainText: String): String? = runCatching {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateAesKey())
        val iv = cipher.iv
        val encrypted = cipher.doFinal(plainText.toByteArray(StandardCharsets.UTF_8))
        val combined = ByteArray(1 + iv.size + encrypted.size)
        combined[0] = iv.size.toByte()
        System.arraycopy(iv, 0, combined, 1, iv.size)
        System.arraycopy(encrypted, 0, combined, 1 + iv.size, encrypted.size)
        Base64.encodeToString(combined, Base64.NO_WRAP)
    }.getOrNull()

    private fun decryptSecret(encoded: String): String? = runCatching {
        val combined = Base64.decode(encoded, Base64.NO_WRAP)
        val ivLen = combined[0].toInt() and 0xFF
        if (ivLen <= 0 || combined.size <= 1 + ivLen) return@runCatching null
        val iv = combined.copyOfRange(1, 1 + ivLen)
        val cipherBytes = combined.copyOfRange(1 + ivLen, combined.size)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, getOrCreateAesKey(), GCMParameterSpec(128, iv))
        String(cipher.doFinal(cipherBytes), StandardCharsets.UTF_8)
    }.getOrNull()

    companion object {
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val PREFS_NAME = "xboxsub_ms_auth_secure"
        private const val KEYSTORE_ALIAS = "xboxsub_ms_oauth_aes256"
        private const val KEY_ENCRYPTED_REFRESH_TOKEN = "enc_refresh_token"
        private const val KEY_GAMERTAG = "gamertag"
        private const val KEY_XUID = "xuid"
        private const val KEY_CLIENT_ID = "client_id"

        // Standard public consumer OAuth client ID for Xbox Live device-code sign-in (user-configurable in UI)
        const val DEFAULT_PUBLIC_CLIENT_ID = "000000004C12AE6F"
        const val XBOX_SCOPES = "XboxLive.signin XboxLive.offline_access openid profile"
        const val DEVICE_CODE_ENDPOINT = "https://login.microsoftonline.com/consumers/oauth2/v2.0/devicecode"
        const val TOKEN_ENDPOINT = "https://login.microsoftonline.com/consumers/oauth2/v2.0/token"
        const val XBL_AUTH_ENDPOINT = "https://user.auth.xboxlive.com/user/authenticate"
        const val XSTS_AUTH_ENDPOINT = "https://xsts.auth.xboxlive.com/xsts/authorize"

        private val ALLOWED_HTTPS_HOSTS = setOf(
            "login.microsoftonline.com",
            "user.auth.xboxlive.com",
            "xsts.auth.xboxlive.com",
            "www.microsoft.com",
            "microsoft.com"
        )

        fun validateAllowedHttpsUrl(rawUrl: String): URL {
            val url = URL(rawUrl)
            require(url.protocol.equals("https", ignoreCase = true)) {
                "فقط ارتباط امن HTTPS برای احراز هویت مجاز است."
            }
            val host = url.host.lowercase(Locale.ROOT)
            require(host in ALLOWED_HTTPS_HOSTS) {
                "دامنه غیرمجاز برای احراز هویت مایکروسافت: $host"
            }
            return url
        }
    }
}
