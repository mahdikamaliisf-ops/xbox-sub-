package com.example.engine

import android.content.Context
import android.os.Build
import android.util.Log
import com.example.BuildConfig
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Lightweight on-device crash & non-fatal error recorder.
 * Saves the latest stacktrace + device metadata to [filesDir]/last_crash.txt so users on
 * physical devices (e.g. Poco X3 GT / MIUI) can copy or share the exact cause without ADB.
 */
object CrashLogManager {
    private const val TAG = "XboxSubCrash"
    private const val CRASH_FILE_NAME = "last_crash.txt"
    private const val MAX_LOG_CHARS = 14_000
    private val installed = AtomicBoolean(false)

    @Volatile
    private var appContextRef: Context? = null

    fun install(context: Context) {
        val appCtx = context.applicationContext
        appContextRef = appCtx
        if (!installed.compareAndSet(false, true)) return

        val previousHandler = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            try {
                writeReport(
                    context = appCtx,
                    kind = "FATAL_CRASH",
                    threadName = thread.name,
                    throwable = throwable
                )
            } catch (_: Throwable) {
            }
            previousHandler?.uncaughtException(thread, throwable)
        }
    }

    fun recordNonFatal(context: Context? = null, tag: String, throwable: Throwable) {
        val ctx = context?.applicationContext ?: appContextRef ?: return
        Log.e(TAG, "[$tag] ${throwable.javaClass.simpleName}: ${throwable.message}", throwable)
        // Avoid overwriting an existing fatal crash with a minor non-fatal warning
        val existing = runCatching { crashFile(ctx).takeIf { it.exists() }?.readText(Charsets.UTF_8) }.getOrNull()
        if (existing?.contains("Kind: FATAL_CRASH") == true) return
        runCatching {
            writeReport(
                context = ctx,
                kind = "NON_FATAL ($tag)",
                threadName = Thread.currentThread().name,
                throwable = throwable
            )
        }
    }

    fun hasCrashLog(context: Context): Boolean =
        runCatching { crashFile(context).let { it.exists() && it.length() > 0L } }.getOrDefault(false)

    fun readCrashLog(context: Context): String =
        runCatching { crashFile(context).takeIf { it.exists() }?.readText(Charsets.UTF_8).orEmpty() }
            .getOrDefault("")

    fun clearCrashLog(context: Context) {
        runCatching { crashFile(context).delete() }
    }

    private fun crashFile(context: Context): File = File(context.applicationContext.filesDir, CRASH_FILE_NAME)

    private fun writeReport(
        context: Context,
        kind: String,
        threadName: String,
        throwable: Throwable
    ) {
        val sw = StringWriter()
        throwable.printStackTrace(PrintWriter(sw))
        val timestamp = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())
        val abis = Build.SUPPORTED_ABIS?.joinToString(",") ?: "unknown"
        val report = buildString {
            appendLine("=== XboxSub Crash Report ===")
            appendLine("Time: $timestamp")
            appendLine("Kind: $kind")
            appendLine("App: ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE}) / ${BuildConfig.APPLICATION_ID}")
            appendLine("Device: ${Build.MANUFACTURER} ${Build.MODEL} (${Build.DEVICE})")
            appendLine("Android: ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT}) | ABI: $abis")
            appendLine("Thread: $threadName")
            appendLine()
            append(sw.toString())
        }.take(MAX_LOG_CHARS)

        val file = crashFile(context)
        val tmp = File(file.parentFile, "$CRASH_FILE_NAME.tmp")
        tmp.writeText(report, Charsets.UTF_8)
        if (file.exists()) file.delete()
        tmp.renameTo(file)
    }
}
