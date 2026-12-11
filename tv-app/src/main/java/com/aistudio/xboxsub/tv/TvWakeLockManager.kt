package com.aistudio.xboxsub.tv

import android.content.Context
import android.net.wifi.WifiManager
import android.os.Build
import android.os.PowerManager
import android.util.Log
import android.view.Window
import android.view.WindowManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Manages PowerManager.WakeLock, WifiManager.WifiLock, and WindowManager.FLAG_KEEP_SCREEN_ON
 * to prevent Android TV CPU and Wi-Fi from sleeping when the user exits to HDMI/console gaming.
 */
class TvWakeLockManager(private val context: Context) {

    companion object {
        private const val TAG = "TvWakeLockManager"
        private const val WAKE_LOCK_TAG = "XboxSubTV:StreamingWakeLock"
        private const val WIFI_LOCK_TAG = "XboxSubTV:StreamingWifiLock"
    }

    private val appContext = context.applicationContext
    private val powerManager = appContext.getSystemService(Context.POWER_SERVICE) as? PowerManager
    private val wifiManager = appContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
    private var wakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null

    private val _isWakeLockActive = MutableStateFlow(false)
    val isWakeLockActive: StateFlow<Boolean> = _isWakeLockActive.asStateFlow()

    /**
     * Acquires a PARTIAL_WAKE_LOCK and a low-latency WifiLock to keep the TV HTTP server
     * responsive even when MainActivity is closed or the TV switches to an HDMI console input.
     */
    @Synchronized
    fun acquireWakeLock(timeoutMs: Long = 8 * 60 * 60 * 1000L) {
        try {
            if (wakeLock == null) {
                wakeLock = powerManager?.newWakeLock(
                    PowerManager.PARTIAL_WAKE_LOCK,
                    WAKE_LOCK_TAG
                )?.apply {
                    setReferenceCounted(false)
                }
            }

            wakeLock?.let { lock ->
                if (!lock.isHeld) {
                    lock.acquire(timeoutMs)
                    _isWakeLockActive.value = true
                    Log.i(TAG, "WakeLock acquired for ${timeoutMs / 60000} mins")
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to acquire WakeLock: ${e.message}")
        }

        try {
            if (wifiLock == null) {
                val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    WifiManager.WIFI_MODE_FULL_LOW_LATENCY
                } else {
                    @Suppress("DEPRECATION")
                    WifiManager.WIFI_MODE_FULL_HIGH_PERF
                }
                wifiLock = wifiManager?.createWifiLock(mode, WIFI_LOCK_TAG)?.apply {
                    setReferenceCounted(false)
                }
            }
            wifiLock?.let { lock ->
                if (!lock.isHeld) {
                    lock.acquire()
                    Log.i(TAG, "WifiLock acquired for low-latency TV HTTP server")
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "Failed to acquire WifiLock (non-fatal): ${e.message}")
        }
    }

    /**
     * Releases both WakeLock and WifiLock safely.
     */
    @Synchronized
    fun releaseWakeLock() {
        try {
            wakeLock?.let { lock ->
                if (lock.isHeld) {
                    lock.release()
                    Log.i(TAG, "WakeLock released")
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error releasing WakeLock: ${e.message}")
        } finally {
            _isWakeLockActive.value = false
        }

        try {
            wifiLock?.let { lock ->
                if (lock.isHeld) {
                    lock.release()
                    Log.i(TAG, "WifiLock released")
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "Error releasing WifiLock: ${e.message}")
        }
    }

    /**
     * Keeps the display on while the activity or floating overlay is active.
     */
    fun setKeepScreenOn(window: Window, keepOn: Boolean) {
        if (keepOn) {
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        } else {
            window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }

    fun isHeld(): Boolean = wakeLock?.isHeld == true
}
