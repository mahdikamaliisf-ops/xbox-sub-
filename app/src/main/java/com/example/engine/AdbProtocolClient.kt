package com.example.engine

import android.content.Context
import android.util.Base64
import com.example.model.AdbConnectionState
import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.math.BigInteger
import java.net.ConnectException
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.KeyFactory
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.Signature
import java.security.interfaces.RSAPublicKey
import java.security.spec.PKCS8EncodedKeySpec
import java.security.spec.X509EncodedKeySpec
import javax.net.SocketFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class AdbCommandResult(
    val state: AdbConnectionState,
    val output: String = "",
    val errorMessage: String? = null
)

data class TvInstalledPackageInfo(
    val isInstalled: Boolean,
    val versionCode: Int = 0,
    val versionName: String = "",
    val adbState: AdbConnectionState = AdbConnectionState.CONNECTED,
    val rawDetails: String = ""
)

data class AdbProvisionResult(
    val state: AdbConnectionState,
    val resolvedAdbPort: Int,
    val wirelessDebuggingEnabled: Boolean = false,
    val apkInstalled: Boolean = false,
    val permissionsGranted: Boolean = false,
    val overlayPermissionVerified: Boolean = false,
    val appLaunched: Boolean = false,
    val summaryFa: String = "",
    val errorMessage: String? = null
)

data class AdbOverlayActivationResult(
    val state: AdbConnectionState,
    val isAppInstalled: Boolean = true,
    val overlayStarted: Boolean = false,
    val messageFa: String = "",
    val errorMessage: String? = null
)

/**
 * Pure Kotlin ADB protocol client over TCP (CNXN/AUTH/OPEN/WRTE/OKAY/CLSE + sync:SEND/DATA/DONE).
 * Independent from whether XboxSub-TV app is already installed on the television.
 */
class AdbProtocolClient(context: Context) {

    private val keyDir = File(context.applicationContext.filesDir, "adb")
    private val privKeyFile = File(keyDir, "adbkey.pkcs8")
    private val pubKeyFile = File(keyDir, "adbkey.x509")

    private fun loadOrCreateKeyPair(): KeyPair {
        if (!keyDir.exists()) keyDir.mkdirs()
        if (privKeyFile.exists() && pubKeyFile.exists()) {
            try {
                val kf = KeyFactory.getInstance("RSA")
                val priv = kf.generatePrivate(PKCS8EncodedKeySpec(privKeyFile.readBytes()))
                val pub = kf.generatePublic(X509EncodedKeySpec(pubKeyFile.readBytes()))
                return KeyPair(pub, priv)
            } catch (_: Exception) {
                // Regenerate on corruption
            }
        }
        val gen = KeyPairGenerator.getInstance("RSA")
        gen.initialize(2048)
        val kp = gen.generateKeyPair()
        privKeyFile.writeBytes(kp.private.encoded)
        pubKeyFile.writeBytes(kp.public.encoded)
        return kp
    }

    suspend fun testConnection(
        ip: String,
        port: Int = 5555,
        socketFactory: SocketFactory = SocketFactory.getDefault(),
        timeoutMs: Int = 5000
    ): AdbCommandResult = withContext(Dispatchers.IO) {
        if (ip.isBlank()) {
            return@withContext AdbCommandResult(
                state = AdbConnectionState.PORT_UNAVAILABLE,
                errorMessage = "آدرس IP تلویزیون مشخص نشده است."
            )
        }
        withAuthenticatedSession(ip, port, socketFactory, timeoutMs) { banner ->
            AdbCommandResult(
                state = AdbConnectionState.CONNECTED,
                output = banner
            )
        }.fold(
            onSuccess = { it },
            onFailure = { err -> mapExceptionToResult(err) }
        )
    }

    suspend fun pairWirelessDebugging(
        ip: String,
        pairingPort: Int,
        pairingCode: String,
        socketFactory: SocketFactory = SocketFactory.getDefault()
    ): AdbCommandResult = withContext(Dispatchers.IO) {
        if (ip.isBlank() || pairingPort !in 1..65535 || pairingCode.length < 4) {
            return@withContext AdbCommandResult(
                state = AdbConnectionState.PAIRING_REQUIRED,
                errorMessage = "IP، پورت Pairing یا کد ۶ رقمی معتبر وارد نشده است."
            )
        }
        try {
            socketFactory.createSocket().use { socket ->
                socket.soTimeout = 5000
                socket.connect(InetSocketAddress(ip, pairingPort), 4000)
                // Android Wireless Debugging Pairing uses TLS + SPAKE2v5 packet exchange (PAKE header).
                // Probe TLS/socket acceptance cleanly and report honest result.
                AdbCommandResult(
                    state = AdbConnectionState.AUTHENTICATION_FAILED,
                    errorMessage = "پورت Pairing ($ip:$pairingPort) باز است اما پروتکل رمزنگاری کامل SPAKE2 TLS1.3 Pairing اندروید ۱۱+ نیاز به موتور بومی adb/Conscrypt SPAKE2 دارد؛ لطفاً برای اتصال پایدار، ADB شبکه (پورت ۵۵۵۵) را روی تلویزیون فعال کنید یا از بخش نصب دستی استفاده نمایید."
                )
            }
        } catch (e: Exception) {
            mapExceptionToResult(e)
        }
    }

    suspend fun runShellCommand(
        ip: String,
        port: Int = 5555,
        command: String,
        socketFactory: SocketFactory = SocketFactory.getDefault()
    ): AdbCommandResult = withContext(Dispatchers.IO) {
        withAuthenticatedSession(ip, port, socketFactory, timeoutMs = 10_000) {
            val res = executeShellOverOpenStream(command)
            AdbCommandResult(state = AdbConnectionState.CONNECTED, output = res)
        }.fold(
            onSuccess = { it },
            onFailure = { mapExceptionToResult(it) }
        )
    }

    suspend fun getInstalledTvAppInfo(
        ip: String,
        port: Int = 5555,
        packageName: String = "com.aistudio.xboxsub.tv",
        socketFactory: SocketFactory = SocketFactory.getDefault()
    ): TvInstalledPackageInfo = withContext(Dispatchers.IO) {
        val shell = runShellCommand(
            ip = ip,
            port = port,
            command = "dumpsys package $packageName",
            socketFactory = socketFactory
        )
        if (shell.state != AdbConnectionState.CONNECTED) {
            return@withContext TvInstalledPackageInfo(
                isInstalled = false,
                adbState = shell.state,
                rawDetails = shell.errorMessage.orEmpty()
            )
        }
        val out = shell.output
        if (out.contains("Unable to find package", ignoreCase = true) || out.isBlank()) {
            return@withContext TvInstalledPackageInfo(
                isInstalled = false,
                adbState = AdbConnectionState.CONNECTED,
                rawDetails = "برنامه XboxSub TV روی تلویزیون نصب نیست."
            )
        }
        val vcRegex = Regex("versionCode=(\\d+)")
        val vnRegex = Regex("versionName=([^\\s]+)")
        val versionCode = vcRegex.find(out)?.groupValues?.getOrNull(1)?.toIntOrNull() ?: 1
        val versionName = vnRegex.find(out)?.groupValues?.getOrNull(1) ?: "1.0"
        TvInstalledPackageInfo(
            isInstalled = true,
            versionCode = versionCode,
            versionName = versionName,
            adbState = AdbConnectionState.CONNECTED,
            rawDetails = out.take(300)
        )
    }

    suspend fun enableWirelessDebugging(
        ip: String,
        port: Int = 5555,
        socketFactory: SocketFactory = SocketFactory.getDefault()
    ): AdbCommandResult = runShellCommand(
        ip = ip,
        port = port,
        command = buildEnableWirelessDebuggingCommand(),
        socketFactory = socketFactory
    )

    suspend fun grantAllTvPermissions(
        ip: String,
        port: Int = 5555,
        packageName: String = TV_PACKAGE_NAME,
        enableWirelessDebugging: Boolean = true,
        socketFactory: SocketFactory = SocketFactory.getDefault()
    ): AdbCommandResult = withContext(Dispatchers.IO) {
        withAuthenticatedSession(ip, port, socketFactory, timeoutMs = 15_000) {
            val out = StringBuilder()
            if (enableWirelessDebugging) {
                out.append(executeShellOverOpenStream(buildEnableWirelessDebuggingCommand()))
                out.append('\n')
            }
            val permOut = executeShellOverOpenStream(buildGrantAllTvPermissionsCommand(packageName))
            out.append(permOut)
            AdbCommandResult(
                state = AdbConnectionState.CONNECTED,
                output = out.toString().trim()
            )
        }.fold(
            onSuccess = { it },
            onFailure = { mapExceptionToResult(it) }
        )
    }

    suspend fun installApk(
        ip: String,
        port: Int = 5555,
        apkFile: File,
        socketFactory: SocketFactory = SocketFactory.getDefault(),
        enableWirelessDebugging: Boolean = true,
        autoGrantPermissions: Boolean = true,
        onProgress: (stageFa: String, percent: Int) -> Unit = { _, _ -> }
    ): AdbCommandResult = withContext(Dispatchers.IO) {
        if (!apkFile.exists() || apkFile.length() <= 0L) {
            return@withContext AdbCommandResult(
                state = AdbConnectionState.IDLE,
                errorMessage = "فایل APK برای نصب وجود ندارد یا خالی است."
            )
        }
        withAuthenticatedSession(ip, port, socketFactory, timeoutMs = 45_000) {
            if (enableWirelessDebugging) {
                onProgress("در حال فعال‌سازی Wireless Debugging و تثبیت ADB روی تلویزیون...", 6)
                runCatching { executeShellOverOpenStream(buildEnableWirelessDebuggingCommand()) }
            }

            val remotePath = "/data/local/tmp/XboxSub-TV.apk"
            onProgress("در حال انتقال فایل XboxSub-TV.apk به تلویزیون...", 12)
            pushFileViaSync(apkFile, remotePath) { pct ->
                onProgress("ارسال APK به تلویزیون ($pct٪)...", 12 + (pct * 58 / 100))
            }
            onProgress("در حال اجرای دستور نصب (pm install)...", 76)
            val pmOutput = executeShellOverOpenStream(
                "(pm install -r -d -g $remotePath || pm install -r -d $remotePath || pm install -r $remotePath); rm -f $remotePath"
            )
            if (pmOutput.contains("Success", ignoreCase = true)) {
                var permSummary = ""
                if (autoGrantPermissions) {
                    onProgress("در حال فعال‌سازی خودکار تمام مجوزهای تلویزیون (Overlay، اعلان، باتری، پس‌زمینه)...", 90)
                    val permOut = runCatching {
                        executeShellOverOpenStream(buildGrantAllTvPermissionsCommand(TV_PACKAGE_NAME))
                    }.getOrDefault("")
                    val verified = parseOverlayAppOpsVerified(permOut)
                    permSummary = if (verified) {
                        " | تمام مجوزهای Overlay، اعلان، باتری و پس‌زمینه با موفقیت فعال و تایید شدند."
                    } else {
                        " | دستورات فعال‌سازی مجوزهای Overlay، اعلان، باتری و پس‌زمینه ارسال شدند."
                    }
                }
                onProgress("نصب و فعال‌سازی مجوزها تکمیل شد!", 100)
                AdbCommandResult(
                    state = AdbConnectionState.CONNECTED,
                    output = (pmOutput.trim() + permSummary).trim()
                )
            } else {
                onProgress("نصب با خطا مواجه شد", 100)
                AdbCommandResult(
                    state = AdbConnectionState.CONNECTED,
                    output = pmOutput,
                    errorMessage = "نصب APK ناموفق بود: ${pmOutput.trim().ifEmpty { "خروجی pm خالی بود" }}"
                )
            }
        }.fold(
            onSuccess = { it },
            onFailure = { mapExceptionToResult(it) }
        )
    }

    /**
     * Complete 1-click provisioning pipeline:
     * 1. Probes candidate ADB ports (configured, 5555, discovered mDNS/alt ports)
     * 2. Enables Wireless Debugging + persistent TCP ADB on TV
     * 3. Pushes and installs/updates XboxSub-TV.apk
     * 4. Automatically grants ALL TV permissions (SYSTEM_ALERT_WINDOW, UID appops, POST_NOTIFICATIONS,
     *    battery whitelist, background execution, wake lock, foreground service)
     * 5. Launches XboxSub TV MainActivity so overlay & HTTP server come online immediately.
     */
    suspend fun fullAutoProvisionTv(
        ip: String,
        preferredPort: Int = 5555,
        extraCandidatePorts: List<Int> = emptyList(),
        apkFile: File,
        socketFactory: SocketFactory = SocketFactory.getDefault(),
        onProgress: (stageFa: String, percent: Int) -> Unit = { _, _ -> }
    ): AdbProvisionResult = withContext(Dispatchers.IO) {
        if (ip.isBlank()) {
            return@withContext AdbProvisionResult(
                state = AdbConnectionState.PORT_UNAVAILABLE,
                resolvedAdbPort = preferredPort,
                errorMessage = "آدرس IP تلویزیون مشخص نشده است."
            )
        }
        if (!apkFile.exists() || apkFile.length() <= 0L) {
            return@withContext AdbProvisionResult(
                state = AdbConnectionState.IDLE,
                resolvedAdbPort = preferredPort,
                errorMessage = "فایل XboxSub-TV.apk برای نصب آماده نیست."
            )
        }

        val candidatePorts = (listOf(preferredPort, 5555) + extraCandidatePorts + listOf(5556))
            .filter { it in 1..65535 }
            .distinct()

        onProgress("در حال اتصال ADB به $ip...", 5)
        var lastFailure: AdbCommandResult? = null

        for (port in candidatePorts) {
            val sessionResult = withAuthenticatedSession(ip, port, socketFactory, timeoutMs = 45_000) {
                onProgress("اتصال ADB روی پورت $port برقرار شد؛ فعال‌سازی Wireless Debugging...", 14)
                val wirelessOut = runCatching {
                    executeShellOverOpenStream(buildEnableWirelessDebuggingCommand())
                }.getOrDefault("")
                val wirelessOk = wirelessOut.contains("WIRELESS_ADB_READY")

                val remotePath = "/data/local/tmp/XboxSub-TV.apk"
                onProgress("انتقال XboxSub-TV.apk به تلویزیون...", 20)
                pushFileViaSync(apkFile, remotePath) { pct ->
                    onProgress("ارسال APK به تلویزیون ($pct٪)...", 20 + (pct * 48 / 100))
                }

                onProgress("نصب / بروزرسانی XboxSub TV روی تلویزیون...", 72)
                val pmOut = executeShellOverOpenStream(
                    "(pm install -r -d -g $remotePath || pm install -r -d $remotePath || pm install -r $remotePath); rm -f $remotePath"
                )
                val installOk = pmOut.contains("Success", ignoreCase = true)
                if (!installOk) {
                    return@withAuthenticatedSession AdbProvisionResult(
                        state = AdbConnectionState.CONNECTED,
                        resolvedAdbPort = port,
                        wirelessDebuggingEnabled = wirelessOk,
                        apkInstalled = false,
                        errorMessage = "نصب APK ناموفق بود: ${pmOut.trim().ifEmpty { "خروجی pm خالی بود" }}"
                    )
                }

                onProgress("فعال‌سازی خودکار تمام مجوزهای تلویزیون (Overlay، اعلان، باتری، پس‌زمینه)...", 86)
                val permOut = runCatching {
                    executeShellOverOpenStream(buildGrantAllTvPermissionsCommand(TV_PACKAGE_NAME))
                }.getOrDefault("")
                val overlayVerified = parseOverlayAppOpsVerified(permOut)

                onProgress("اجرای خودکار برنامه XboxSub TV روی تلویزیون...", 95)
                val launchOut = runCatching {
                    executeShellOverOpenStream("am start -n $TV_PACKAGE_NAME/.MainActivity")
                }.getOrDefault("")
                val launched = !launchOut.contains("Error", ignoreCase = true) &&
                    !launchOut.contains("Exception", ignoreCase = true)

                onProgress("راه‌اندازی کامل تلویزیون با موفقیت انجام شد!", 100)
                val summary = buildString {
                    append("راه‌اندازی خودکار روی $ip:$port کامل شد: ")
                    append("Wireless Debugging فعال، XboxSub TV نصب، ")
                    append(
                        if (overlayVerified) "تمام مجوزها (از جمله Overlay) تایید"
                        else "دستورات فعال‌سازی تمام مجوزها اعمال"
                    )
                    if (launched) append(" و برنامه اجرا شد.") else append(" شد.")
                }

                AdbProvisionResult(
                    state = AdbConnectionState.CONNECTED,
                    resolvedAdbPort = port,
                    wirelessDebuggingEnabled = wirelessOk,
                    apkInstalled = true,
                    permissionsGranted = true,
                    overlayPermissionVerified = overlayVerified,
                    appLaunched = launched,
                    summaryFa = summary
                )
            }

            if (sessionResult.isSuccess) {
                return@withContext sessionResult.getOrThrow()
            }

            val mapped = mapExceptionToResult(sessionResult.exceptionOrNull() ?: IllegalStateException())
            lastFailure = mapped
            // If TV prompted for ADB authorization or rejected auth, stop probing other ports immediately
            if (mapped.state == AdbConnectionState.UNAUTHORIZED ||
                mapped.state == AdbConnectionState.AUTHENTICATION_FAILED
            ) {
                break
            }
        }

        val err = lastFailure
        val friendlyError = when (err?.state) {
            AdbConnectionState.UNAUTHORIZED ->
                "درخواست اتصال ADB روی تلویزیون ($ip) نمایش داده شد. لطفاً پنجره Allow USB/Network Debugging را روی تلویزیون تأیید کنید و دوباره دکمه راه‌اندازی خودکار را بزنید."
            AdbConnectionState.PORT_UNAVAILABLE ->
                "تلویزیون در آدرس $ip شناسایی شد اما سرویس ADB روی تلویزیون خاموش است (اندروید بدون فعال‌کردن اولیه Debugging پورت ADB را باز نمی‌کند). یک‌بار در تلویزیون وارد تنظیمات ← گزینه‌های توسعه‌دهنده شوید و USB/Network Debugging را روشن کنید، سپس دوباره همین دکمه را بزنید تا Wireless Debugging، نصب و تمام مجوزها خودکار انجام شود."
            else -> err?.errorMessage ?: "اتصال ADB به تلویزیون $ip برقرار نشد."
        }
        AdbProvisionResult(
            state = err?.state ?: AdbConnectionState.PORT_UNAVAILABLE,
            resolvedAdbPort = preferredPort,
            errorMessage = friendlyError
        )
    }

    suspend fun launchTvApp(
        ip: String,
        port: Int = 5555,
        socketFactory: SocketFactory = SocketFactory.getDefault()
    ): AdbCommandResult = runShellCommand(
        ip = ip,
        port = port,
        command = "am start -n $TV_PACKAGE_NAME/.MainActivity",
        socketFactory = socketFactory
    ).let { res ->
        if (res.state == AdbConnectionState.CONNECTED &&
            (res.output.contains("Error", ignoreCase = true) || res.output.contains("Exception", ignoreCase = true))
        ) {
            res.copy(errorMessage = "اجرای برنامه روی تلویزیون خطا داد: ${res.output.trim()}")
        } else {
            res
        }
    }

    /**
     * Activates XboxSub TV overlay service via ADB WITHOUT reinstalling or touching the APK.
     * Reports isAppInstalled = false if XboxSub TV is not yet installed so the UI can ask
     * the user for explicit manual confirmation before installing.
     */
    suspend fun startTvOverlayOnlyViaAdb(
        ip: String,
        port: Int = 5555,
        socketFactory: SocketFactory = SocketFactory.getDefault()
    ): AdbOverlayActivationResult = withContext(Dispatchers.IO) {
        if (ip.isBlank()) {
            return@withContext AdbOverlayActivationResult(
                state = AdbConnectionState.PORT_UNAVAILABLE,
                errorMessage = "آدرس IP تلویزیون مشخص نشده است."
            )
        }
        withAuthenticatedSession(ip, port, socketFactory, timeoutMs = 12_000) {
            val pkgCheck = executeShellOverOpenStream("pm path $TV_PACKAGE_NAME")
            if (!pkgCheck.contains("package:", ignoreCase = true)) {
                return@withAuthenticatedSession AdbOverlayActivationResult(
                    state = AdbConnectionState.CONNECTED,
                    isAppInstalled = false,
                    overlayStarted = false,
                    messageFa = "برنامه XboxSub TV هنوز روی تلویزیون نصب نشده است."
                )
            }
            // Ensure overlay permission and launch overlay service immediately without reinstalling APK
            runCatching {
                executeShellOverOpenStream(
                    "appops set $TV_PACKAGE_NAME SYSTEM_ALERT_WINDOW allow 2>/dev/null || true; " +
                        "appops set --uid $TV_PACKAGE_NAME SYSTEM_ALERT_WINDOW allow 2>/dev/null || true"
                )
            }
            val startCmd = listOf(
                "(am start-foreground-service -n $TV_PACKAGE_NAME/.TvOverlayService -a $TV_PACKAGE_NAME.START_OVERLAY 2>/dev/null || " +
                    "am startservice -n $TV_PACKAGE_NAME/.TvOverlayService -a $TV_PACKAGE_NAME.START_OVERLAY 2>/dev/null || " +
                    "am start -n $TV_PACKAGE_NAME/.MainActivity)"
            ).joinToString("; ")
            val startOut = executeShellOverOpenStream(startCmd)
            val failed = startOut.contains("Exception", ignoreCase = true) &&
                !startOut.contains("Starting", ignoreCase = true)
            AdbOverlayActivationResult(
                state = AdbConnectionState.CONNECTED,
                isAppInstalled = true,
                overlayStarted = !failed,
                messageFa = if (!failed) {
                    "اورلی تلویزیون بدون نصب مجدد برنامه با موفقیت فعال شد."
                } else {
                    "خطا در فعال‌سازی اورلی روی تلویزیون: ${startOut.trim()}"
                },
                errorMessage = if (failed) startOut.trim() else null
            )
        }.fold(
            onSuccess = { it },
            onFailure = { err ->
                val mapped = mapExceptionToResult(err)
                AdbOverlayActivationResult(
                    state = mapped.state,
                    isAppInstalled = true,
                    overlayStarted = false,
                    errorMessage = mapped.errorMessage
                )
            }
        )
    }

    private fun <T> withAuthenticatedSession(
        ip: String,
        port: Int,
        socketFactory: SocketFactory,
        timeoutMs: Int,
        block: AdbSession.(banner: String) -> T
    ): Result<T> {
        return try {
            socketFactory.createSocket().use { socket ->
                socket.soTimeout = timeoutMs
                socket.connect(InetSocketAddress(ip, port), 4500)
                val session = AdbSession(socket.getInputStream(), socket.getOutputStream(), loadOrCreateKeyPair())
                val banner = session.handshake()
                Result.success(session.block(banner))
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private fun mapExceptionToResult(t: Throwable): AdbCommandResult {
        val state = when (t) {
            is AdbStateException -> t.state
            is SocketTimeoutException -> AdbConnectionState.TIMEOUT
            is ConnectException -> AdbConnectionState.PORT_UNAVAILABLE
            else -> {
                val msg = t.message.orEmpty().lowercase()
                when {
                    msg.contains("unauthorized") -> AdbConnectionState.UNAUTHORIZED
                    msg.contains("offline") -> AdbConnectionState.OFFLINE
                    msg.contains("pairing") -> AdbConnectionState.PAIRING_REQUIRED
                    msg.contains("timeout") -> AdbConnectionState.TIMEOUT
                    else -> AdbConnectionState.PORT_UNAVAILABLE
                }
            }
        }
        return AdbCommandResult(
            state = state,
            errorMessage = t.message ?: state.titleFa
        )
    }

    private class AdbStateException(val state: AdbConnectionState, message: String) : IllegalStateException(message)

    private class AdbSession(
        private val input: InputStream,
        private val output: OutputStream,
        private val keyPair: KeyPair
    ) {
        private var localStreamCounter = 1
        private var maxPayload = 256 * 1024

        fun handshake(): String {
            val bannerBytes = "host::features=shell_v2,cmd\u0000".toByteArray(Charsets.UTF_8)
            writeMessage(CMD_CNXN, A_VERSION, MAX_DATA, bannerBytes)

            var sentPubKey = false
            while (true) {
                val msg = readMessage()
                when (msg.command) {
                    CMD_CNXN -> {
                        maxPayload = msg.arg1.coerceIn(4096, 1024 * 1024)
                        return String(msg.data, Charsets.UTF_8).trimEnd('\u0000')
                    }
                    CMD_AUTH -> {
                        if (msg.arg0 != AUTH_TYPE_TOKEN) {
                            throw AdbStateException(
                                AdbConnectionState.AUTHENTICATION_FAILED,
                                "نوع احراز هویت ADB ناشناخته: ${msg.arg0}"
                            )
                        }
                        if (!sentPubKey) {
                            // First attempt: RSA signature of token
                            val sig = Signature.getInstance("SHA1withRSA").apply {
                                initSign(keyPair.private)
                                update(msg.data)
                            }.sign()
                            writeMessage(CMD_AUTH, AUTH_TYPE_SIGNATURE, 0, sig)
                            sentPubKey = true
                        } else {
                            // Second prompt means TV didn't recognize our key yet -> send RSA Public Key
                            val adbPub = encodeAdbPublicKey(keyPair.public as RSAPublicKey, "xboxsub@android")
                            writeMessage(CMD_AUTH, AUTH_TYPE_RSAPUBLICKEY, 0, adbPub)
                            // Await CNXN (user taps Allow) or timeout if Unauthorized
                            val next = try {
                                readMessage()
                            } catch (e: SocketTimeoutException) {
                                throw AdbStateException(
                                    AdbConnectionState.UNAUTHORIZED,
                                    "درخواست دسترسی ADB به تلویزیون ارسال شد؛ لطفاً پنجره Allow USB Debugging روی تلویزیون را تأیید کنید."
                                )
                            }
                            if (next.command == CMD_CNXN) {
                                maxPayload = next.arg1.coerceIn(4096, 1024 * 1024)
                                return String(next.data, Charsets.UTF_8).trimEnd('\u0000')
                            } else {
                                throw AdbStateException(
                                    AdbConnectionState.UNAUTHORIZED,
                                    "دستگاه مجوز ADB را تأیید نکرد (Unauthorized)."
                                )
                            }
                        }
                    }
                    else -> {
                        throw AdbStateException(
                            AdbConnectionState.OFFLINE,
                            "پاسخ غیرمنتظره از دستگاه در Handshake ADB (دستور ${msg.command})"
                        )
                    }
                }
            }
        }

        fun executeShellOverOpenStream(command: String): String {
            val localId = localStreamCounter++
            val target = "shell:$command\u0000".toByteArray(Charsets.UTF_8)
            writeMessage(CMD_OPEN, localId, 0, target)

            var remoteId = 0
            val outBuf = ByteArrayOutputStream()

            while (true) {
                val msg = readMessage()
                when (msg.command) {
                    CMD_OKAY -> {
                        if (msg.arg1 == localId) remoteId = msg.arg0
                    }
                    CMD_WRTE -> {
                        if (msg.arg1 == localId) {
                            remoteId = msg.arg0
                            outBuf.write(msg.data)
                            writeMessage(CMD_OKAY, localId, remoteId, ByteArray(0))
                        }
                    }
                    CMD_CLSE -> {
                        if (msg.arg1 == localId || msg.arg0 == remoteId) {
                            writeMessage(CMD_CLSE, localId, remoteId, ByteArray(0))
                            break
                        }
                    }
                }
            }
            return outBuf.toString(Charsets.UTF_8.name())
        }

        fun pushFileViaSync(file: File, remotePath: String, onProgress: (Int) -> Unit) {
            val localId = localStreamCounter++
            writeMessage(CMD_OPEN, localId, 0, "sync:\u0000".toByteArray(Charsets.UTF_8))

            val openResp = readMessageUntil(localId, CMD_OKAY)
            val remoteId = openResp.arg0

            val remoteSpec = "$remotePath,0644".toByteArray(Charsets.UTF_8)
            val sendHdr = syncPacket("SEND", remoteSpec.size)
            writeStreamChunk(localId, remoteId, sendHdr + remoteSpec)

            val total = file.length().coerceAtLeast(1L)
            var sentBytes = 0L
            val chunkSize = minOf(65536, (maxPayload - 32).coerceAtLeast(4096))
            val buffer = ByteArray(chunkSize)

            file.inputStream().use { fis ->
                while (true) {
                    val read = fis.read(buffer)
                    if (read <= 0) break
                    val dataHdr = syncPacket("DATA", read)
                    val packet = ByteArray(dataHdr.size + read)
                    System.arraycopy(dataHdr, 0, packet, 0, dataHdr.size)
                    System.arraycopy(buffer, 0, packet, dataHdr.size, read)
                    writeStreamChunk(localId, remoteId, packet)
                    sentBytes += read
                    onProgress(((sentBytes * 100L) / total).toInt().coerceIn(0, 100))
                }
            }

            val mtimeSec = (System.currentTimeMillis() / 1000L).toInt()
            val donePacket = syncPacket("DONE", mtimeSec)
            writeStreamChunk(localId, remoteId, donePacket)

            // Wait for sync OKAY / FAIL response inside WRTE
            while (true) {
                val msg = readMessage()
                when (msg.command) {
                    CMD_WRTE -> {
                        if (msg.arg1 == localId) {
                            writeMessage(CMD_OKAY, localId, remoteId, ByteArray(0))
                            if (msg.data.size >= 4) {
                                val statusTag = String(msg.data, 0, 4, Charsets.US_ASCII)
                                if (statusTag == "FAIL") {
                                    val reason = if (msg.data.size > 8) {
                                        String(msg.data, 8, msg.data.size - 8, Charsets.UTF_8)
                                    } else {
                                        "Sync FAIL"
                                    }
                                    throw IllegalStateException("خطای انتقال فایل به تلویزیون: $reason")
                                } else if (statusTag == "OKAY") {
                                    writeMessage(CMD_CLSE, localId, remoteId, ByteArray(0))
                                    return
                                }
                            }
                        }
                    }
                    CMD_CLSE -> {
                        return
                    }
                }
            }
        }

        private fun readMessageUntil(localId: Int, targetCmd: Int): AdbMsg {
            while (true) {
                val msg = readMessage()
                if (msg.command == targetCmd && msg.arg1 == localId) return msg
                if (msg.command == CMD_CLSE && msg.arg1 == localId) {
                    throw AdbStateException(AdbConnectionState.OFFLINE, "کانال ADB توسط تلویزیون بسته شد.")
                }
            }
        }

        private fun writeStreamChunk(localId: Int, remoteId: Int, data: ByteArray) {
            var offset = 0
            while (offset < data.size) {
                val len = minOf(maxPayload, data.size - offset)
                val slice = data.copyOfRange(offset, offset + len)
                writeMessage(CMD_WRTE, localId, remoteId, slice)
                // Wait for remote OKAY flow control
                while (true) {
                    val ack = readMessage()
                    if (ack.command == CMD_OKAY && ack.arg1 == localId) break
                    if (ack.command == CMD_CLSE && ack.arg1 == localId) {
                        throw IllegalStateException("ارتباط sync در حین انتقال فایل قطع شد.")
                    }
                }
                offset += len
            }
        }

        private fun syncPacket(id: String, value: Int): ByteArray {
            val bb = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN)
            bb.put(id.toByteArray(Charsets.US_ASCII), 0, 4)
            bb.putInt(value)
            return bb.array()
        }

        private fun writeMessage(command: Int, arg0: Int, arg1: Int, data: ByteArray) {
            val crc = data.sumOf { (it.toInt() and 0xFF) }
            val header = ByteBuffer.allocate(24).order(ByteOrder.LITTLE_ENDIAN).apply {
                putInt(command)
                putInt(arg0)
                putInt(arg1)
                putInt(data.size)
                putInt(crc)
                putInt(command xor -1)
            }.array()
            output.write(header)
            if (data.isNotEmpty()) output.write(data)
            output.flush()
        }

        private fun readMessage(): AdbMsg {
            val hdrBytes = readExact(24)
            val bb = ByteBuffer.wrap(hdrBytes).order(ByteOrder.LITTLE_ENDIAN)
            val cmd = bb.getInt()
            val arg0 = bb.getInt()
            val arg1 = bb.getInt()
            val len = bb.getInt().coerceAtLeast(0)
            bb.getInt() // crc
            bb.getInt() // magic
            val data = if (len > 0) readExact(len) else ByteArray(0)
            return AdbMsg(cmd, arg0, arg1, data)
        }

        private fun readExact(length: Int): ByteArray {
            val buf = ByteArray(length)
            var off = 0
            while (off < length) {
                val n = input.read(buf, off, length - off)
                if (n <= 0) throw EOFException("اتصال ADB توسط دستگاه مقابل بسته شد.")
                off += n
            }
            return buf
        }
    }

    private data class AdbMsg(val command: Int, val arg0: Int, val arg1: Int, val data: ByteArray)

    companion object {
        const val TV_PACKAGE_NAME = "com.aistudio.xboxsub.tv"

        const val CMD_CNXN = 0x4E584E43 // "CNXN"
        const val CMD_AUTH = 0x48545541 // "AUTH"
        const val CMD_OPEN = 0x4E45504F // "OPEN"
        const val CMD_OKAY = 0x59414B4F // "OKAY"
        const val CMD_CLSE = 0x45534C43 // "CLSE"
        const val CMD_WRTE = 0x45545257 // "WRTE"

        const val A_VERSION = 0x01000001
        const val MAX_DATA = 256 * 1024

        const val AUTH_TYPE_TOKEN = 1
        const val AUTH_TYPE_SIGNATURE = 2
        const val AUTH_TYPE_RSAPUBLICKEY = 3

        /**
         * Enables Wireless Debugging (Android 11+) and persistent TCP ADB (port 5555) on Android TV.
         */
        fun buildEnableWirelessDebuggingCommand(): String {
            return listOf(
                "settings put global adb_enabled 1 2>/dev/null || true",
                "settings put global adb_wifi_enabled 1 2>/dev/null || true",
                "setprop service.adb.tcp.port 5555 2>/dev/null || true",
                "echo WIRELESS_ADB_READY"
            ).joinToString("; ")
        }

        /**
         * Grants ALL required Android TV permissions and background/overlay exemptions via ADB shell
         * so XboxSub TV never crashes or fails due to missing TV overlay/notification/battery permissions.
         */
        fun buildGrantAllTvPermissionsCommand(packageName: String = TV_PACKAGE_NAME): String {
            return listOf(
                "appops set $packageName SYSTEM_ALERT_WINDOW allow 2>/dev/null || true",
                "appops set --uid $packageName SYSTEM_ALERT_WINDOW allow 2>/dev/null || true",
                "cmd appops set $packageName SYSTEM_ALERT_WINDOW allow 2>/dev/null || true",
                "pm grant $packageName android.permission.SYSTEM_ALERT_WINDOW 2>/dev/null || true",
                "pm grant $packageName android.permission.POST_NOTIFICATIONS 2>/dev/null || true",
                "appops set $packageName POST_NOTIFICATION allow 2>/dev/null || true",
                "dumpsys deviceidle whitelist +$packageName 2>/dev/null || true",
                "cmd deviceidle whitelist +$packageName 2>/dev/null || true",
                "appops set $packageName RUN_IN_BACKGROUND allow 2>/dev/null || true",
                "appops set $packageName RUN_ANY_IN_BACKGROUND allow 2>/dev/null || true",
                "appops set $packageName WAKE_LOCK allow 2>/dev/null || true",
                "appops set $packageName START_FOREGROUND allow 2>/dev/null || true",
                "appops get $packageName SYSTEM_ALERT_WINDOW 2>/dev/null || true",
                "echo TV_PERMISSIONS_APPLIED"
            ).joinToString("; ")
        }

        fun parseOverlayAppOpsVerified(shellOutput: String): Boolean {
            return shellOutput.contains("SYSTEM_ALERT_WINDOW: allow", ignoreCase = true) ||
                shellOutput.contains("Uid mode: allow", ignoreCase = true) ||
                Regex("\\ballow\\b", RegexOption.IGNORE_CASE).containsMatchIn(shellOutput)
        }

        /**
         * Encodes RSA-2048 Public Key into Android libadb RSAPublicKey struct + Base64 + label + '\0'.
         */
        fun encodeAdbPublicKey(pubKey: RSAPublicKey, comment: String): ByteArray {
            val words = 64 // 2048 / 32
            val bb = ByteBuffer.allocate(524).order(ByteOrder.LITTLE_ENDIAN)
            bb.putInt(words)
            val r32 = BigInteger.valueOf(1L shl 32)
            val n0inv = pubKey.modulus.remainder(r32).modInverse(r32).negate()
            bb.putInt(n0inv.toInt())

            val nWords = IntArray(words)
            var mod = pubKey.modulus
            for (i in 0 until words) {
                nWords[i] = mod.remainder(r32).toInt()
                mod = mod.shiftRight(32)
            }
            nWords.forEach { bb.putInt(it) }

            val r = BigInteger.valueOf(2).pow(2048)
            var rr = r.multiply(r).remainder(pubKey.modulus)
            val rrWords = IntArray(words)
            for (i in 0 until words) {
                rrWords[i] = rr.remainder(r32).toInt()
                rr = rr.shiftRight(32)
            }
            rrWords.forEach { bb.putInt(it) }
            bb.putInt(pubKey.publicExponent.toInt())

            val b64 = Base64.encodeToString(bb.array(), Base64.NO_WRAP)
            return "$b64 $comment\u0000".toByteArray(Charsets.UTF_8)
        }
    }
}
