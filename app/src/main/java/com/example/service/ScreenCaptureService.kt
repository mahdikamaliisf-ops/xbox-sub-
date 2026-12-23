package com.example.service

import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.PowerManager
import android.view.Display
import android.view.WindowManager
import androidx.core.app.NotificationCompat
import com.example.R
import com.example.engine.OcrTextPipeline
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

object ScreenCaptureBridge {
    private val _isCapturing = MutableStateFlow(false)
    val isCapturing: StateFlow<Boolean> = _isCapturing.asStateFlow()

    private val _lastError = MutableStateFlow<String?>(null)
    val lastError: StateFlow<String?> = _lastError.asStateFlow()

    var onFrameCaptured: ((Bitmap) -> Unit)? = null
    var isFramePipelineBusy: (() -> Boolean)? = null
    var onDisplayGeometryChanged: (() -> Unit)? = null
    var minIntervalMs: Long = 50L

    fun updateCapturing(active: Boolean, error: String? = null) {
        _isCapturing.value = active
        _lastError.value = error
    }
}

class ScreenCaptureService : Service() {

    private var mediaProjection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var imageReader: ImageReader? = null
    private var captureThread: HandlerThread? = null
    private var captureHandler: Handler? = null
    private var displayManager: DisplayManager? = null
    private var displayListenerRegistered = false
    private var captureWakeLock: PowerManager.WakeLock? = null

    @Volatile
    private var currentCaptureWidth = 0

    @Volatile
    private var currentCaptureHeight = 0

    @Volatile
    private var currentCaptureDpi = 160

    @Volatile
    private var lastFrameHandledMs = 0L

    @Volatile
    private var lastPendingCapturedMs = 0L

    private val pendingLock = Any()
    private var pendingBitmap: Bitmap? = null

    @Volatile
    private var pendingFlushScheduled = false

    @Volatile
    private var resizeCheckScheduled = false

    private val isTearingDown = AtomicBoolean(false)

    private val projectionCallback = object : MediaProjection.Callback() {
        override fun onStop() {
            tearDownCapture()
            stopSelf()
        }

        override fun onCapturedContentResize(width: Int, height: Int) {
            scheduleDisplayReconfigureCheck()
        }
    }

    private val displayListener = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(displayId: Int) = Unit
        override fun onDisplayRemoved(displayId: Int) = Unit
        override fun onDisplayChanged(displayId: Int) {
            if (displayId == Display.DEFAULT_DISPLAY) {
                scheduleDisplayReconfigureCheck()
            }
        }
    }

    private val flushPendingFrameRunnable = Runnable {
        pendingFlushScheduled = false
        if (isTearingDown.get() || mediaProjection == null) {
            clearPendingBitmap()
            return@Runnable
        }

        val now = System.currentTimeMillis()
        val elapsed = now - lastFrameHandledMs
        val busy = ScreenCaptureBridge.isFramePipelineBusy?.invoke() == true
        if (busy || elapsed < ScreenCaptureBridge.minIntervalMs) {
            val hasPending = synchronized(pendingLock) { pendingBitmap != null }
            if (hasPending) {
                val waitMs = if (busy) 10L else (ScreenCaptureBridge.minIntervalMs - elapsed + 4L)
                schedulePendingFlush(waitMs)
            }
            return@Runnable
        }

        val nextBmp = synchronized(pendingLock) {
            val b = pendingBitmap
            pendingBitmap = null
            b
        } ?: return@Runnable

        if (nextBmp.isRecycled) return@Runnable
        lastFrameHandledMs = now
        val consumer = ScreenCaptureBridge.onFrameCaptured
        if (consumer != null) {
            try {
                consumer.invoke(nextBmp)
            } catch (t: Throwable) {
                com.example.engine.CrashLogManager.recordNonFatal(this, "CaptureFlushFrame", t)
                if (!nextBmp.isRecycled) runCatching { nextBmp.recycle() }
            }
        } else {
            nextBmp.recycle()
        }
    }

    private val reconfigureCheckRunnable = Runnable {
        resizeCheckScheduled = false
        reconfigureVirtualDisplayIfNeeded()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        scheduleDisplayReconfigureCheck()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            tearDownCapture()
            stopSelf()
            return START_NOT_STICKY
        }

        // Foreground service MUST be entered BEFORE obtaining MediaProjection on Android 14+
        ensureNotificationChannel()
        val notification = buildNotification()
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
                )
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
        } catch (t: Throwable) {
            com.example.engine.CrashLogManager.recordNonFatal(this, "CaptureStartForeground", t)
            ScreenCaptureBridge.updateCapturing(false, "سیستم اجازه اجرای سرویس ضبط صفحه را نداد: ${t.message ?: t.javaClass.simpleName}")
            stopSelf()
            return START_NOT_STICKY
        }

        val resultCode = intent?.getIntExtra(EXTRA_RESULT_CODE, Activity.RESULT_CANCELED)
            ?: Activity.RESULT_CANCELED
        @Suppress("DEPRECATION")
        val dataIntent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent?.getParcelableExtra(EXTRA_DATA_INTENT, Intent::class.java)
        } else {
            intent?.getParcelableExtra(EXTRA_DATA_INTENT)
        }

        if (resultCode != Activity.RESULT_OK || dataIntent == null) {
            ScreenCaptureBridge.updateCapturing(false, "مجوز ضبط صفحه (MediaProjection) صادر نشد.")
            stopSelf()
            return START_NOT_STICKY
        }

        val host = com.example.engine.XboxSubRuntimeHost.get(applicationContext)
        startMediaProjection(resultCode, dataIntent, host)
        return START_NOT_STICKY
    }

    private fun startMediaProjection(
        resultCode: Int,
        data: Intent,
        host: com.example.engine.XboxSubRuntimeHost
    ) {
        try {
            tearDownCapture()
            isTearingDown.set(false)
            val mgr = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            val projection = mgr.getMediaProjection(resultCode, data)
                ?: run {
                    ScreenCaptureBridge.updateCapturing(false, "ساخت جلسه MediaProjection ناموفق بود.")
                    stopSelf()
                    return
                }
            mediaProjection = projection

            val thread = HandlerThread("XboxSubScreenCap").also { it.start() }
            captureThread = thread
            val handler = Handler(thread.looper)
            captureHandler = handler
            projection.registerCallback(projectionCallback, handler)

            displayManager = getSystemService(Context.DISPLAY_SERVICE) as? DisplayManager
            if (!displayListenerRegistered) {
                runCatching {
                    displayManager?.registerDisplayListener(displayListener, handler)
                    displayListenerRegistered = true
                }
            }

            val (width, height, densityDpi) = resolveFullScreenMetrics()
            currentCaptureWidth = width
            currentCaptureHeight = height
            currentCaptureDpi = densityDpi

            val reader = createConfiguredImageReader(width, height, handler)
            imageReader = reader

            virtualDisplay = projection.createVirtualDisplay(
                "XboxSub_ScreenCapture",
                width,
                height,
                densityDpi,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                reader.surface,
                null,
                handler
            )
            ScreenCaptureBridge.updateCapturing(true, null)
            acquireCaptureWakeLock()
            host.ensureScreenCaptureOcrActive()
        } catch (t: Throwable) {
            com.example.engine.CrashLogManager.recordNonFatal(this, "StartMediaProjection", t)
            ScreenCaptureBridge.updateCapturing(false, "خطا در شروع ضبط صفحه: ${t.message ?: t.javaClass.simpleName}")
            tearDownCapture()
            stopSelf()
        }
    }

    private fun createConfiguredImageReader(
        width: Int,
        height: Int,
        handler: Handler
    ): ImageReader {
        val reader = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, IMAGE_READER_MAX_IMAGES)
        reader.setOnImageAvailableListener({ r ->
            if (isTearingDown.get() || r !== imageReader) {
                runCatching { r.acquireLatestImage()?.close() }
                return@setOnImageAvailableListener
            }

            val img = try {
                r.acquireLatestImage()
            } catch (_: Exception) {
                null
            } ?: return@setOnImageAvailableListener

            try {
                val now = System.currentTimeMillis()
                val minInterval = ScreenCaptureBridge.minIntervalMs.coerceAtLeast(40L)
                val elapsed = now - lastFrameHandledMs
                val busy = ScreenCaptureBridge.isFramePipelineBusy?.invoke() == true

                if (!busy && elapsed >= minInterval) {
                    val bmp = OcrTextPipeline.rgbaImageToBitmap(img) ?: return@setOnImageAvailableListener
                    clearPendingBitmap()
                    lastFrameHandledMs = now
                    val consumer = ScreenCaptureBridge.onFrameCaptured
                    if (consumer != null) {
                        consumer.invoke(bmp)
                    } else {
                        bmp.recycle()
                    }
                } else {
                    // Throttle pending-frame bitmap copy to avoid allocating 3.6MB bitmaps at 60Hz while busy
                    val hasPending = synchronized(pendingLock) { pendingBitmap != null }
                    val pendingAge = now - lastPendingCapturedMs
                    if (!hasPending || pendingAge >= (minInterval / 2L).coerceAtLeast(35L)) {
                        val bmp = OcrTextPipeline.rgbaImageToBitmap(img) ?: return@setOnImageAvailableListener
                        synchronized(pendingLock) {
                            pendingBitmap?.let { old -> if (!old.isRecycled) old.recycle() }
                            pendingBitmap = bmp
                        }
                        lastPendingCapturedMs = now
                    }
                    val waitMs = if (busy) 12L else (minInterval - elapsed + 4L)
                    schedulePendingFlush(waitMs)
                }
            } catch (t: Throwable) {
                com.example.engine.CrashLogManager.recordNonFatal(this, "CaptureFrame", t)
            } finally {
                runCatching { img.close() }
            }
        }, handler)
        return reader
    }

    private fun schedulePendingFlush(delayMs: Long) {
        val handler = captureHandler ?: return
        if (pendingFlushScheduled || isTearingDown.get()) return
        pendingFlushScheduled = true
        handler.postDelayed(flushPendingFrameRunnable, delayMs.coerceIn(10L, 120L))
    }

    private fun scheduleDisplayReconfigureCheck() {
        val handler = captureHandler ?: return
        if (isTearingDown.get() || mediaProjection == null) return
        if (resizeCheckScheduled) {
            handler.removeCallbacks(reconfigureCheckRunnable)
        }
        resizeCheckScheduled = true
        handler.postDelayed(reconfigureCheckRunnable, 130L)
    }

    private fun reconfigureVirtualDisplayIfNeeded() {
        if (isTearingDown.get()) return
        val vd = virtualDisplay ?: return
        val handler = captureHandler ?: return

        val (newW, newH, newDpi) = resolveFullScreenMetrics()
        if (newW == currentCaptureWidth && newH == currentCaptureHeight && newDpi == currentCaptureDpi) {
            return
        }

        try {
            clearPendingBitmap()
            val oldReader = imageReader
            val newReader = createConfiguredImageReader(newW, newH, handler)
            imageReader = newReader
            currentCaptureWidth = newW
            currentCaptureHeight = newH
            currentCaptureDpi = newDpi
            lastFrameHandledMs = 0L

            vd.resize(newW, newH, newDpi)
            vd.surface = newReader.surface

            runCatching { oldReader?.setOnImageAvailableListener(null, null) }
            runCatching { oldReader?.close() }
            ScreenCaptureBridge.onDisplayGeometryChanged?.invoke()
        } catch (_: Exception) {
            // Keep existing display alive if OEM throws transient surface error during rotation
        }
    }

    private fun clearPendingBitmap() {
        synchronized(pendingLock) {
            pendingBitmap?.let { old -> if (!old.isRecycled) old.recycle() }
            pendingBitmap = null
        }
    }

    private fun resolveFullScreenMetrics(): Triple<Int, Int, Int> {
        val densityDpi = resources.displayMetrics.densityDpi.coerceAtLeast(160)
        val wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val (rawW, rawH) = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val bounds = wm.maximumWindowMetrics.bounds
            bounds.width().coerceAtLeast(360) to bounds.height().coerceAtLeast(360)
        } else {
            val realMetrics = android.util.DisplayMetrics()
            @Suppress("DEPRECATION")
            wm.defaultDisplay.getRealMetrics(realMetrics)
            realMetrics.widthPixels.coerceAtLeast(360) to realMetrics.heightPixels.coerceAtLeast(360)
        }
        return scaleCaptureMetrics(rawW, rawH, densityDpi)
    }

    private fun tearDownCapture() {
        if (!isTearingDown.compareAndSet(false, true)) return
        pendingFlushScheduled = false
        resizeCheckScheduled = false
        ScreenCaptureBridge.updateCapturing(false, null)

        if (displayListenerRegistered) {
            runCatching { displayManager?.unregisterDisplayListener(displayListener) }
            displayListenerRegistered = false
        }
        clearPendingBitmap()

        try {
            captureHandler?.removeCallbacksAndMessages(null)
        } catch (_: Exception) {
        }
        try {
            virtualDisplay?.release()
        } catch (_: Exception) {
        } finally {
            virtualDisplay = null
        }

        try {
            imageReader?.setOnImageAvailableListener(null, null)
            imageReader?.close()
        } catch (_: Exception) {
        } finally {
            imageReader = null
        }

        val proj = mediaProjection
        mediaProjection = null
        if (proj != null) {
            try {
                proj.unregisterCallback(projectionCallback)
            } catch (_: Exception) {
            }
            try {
                proj.stop()
            } catch (_: Exception) {
            }
        }

        try {
            captureThread?.quitSafely()
        } catch (_: Exception) {
        } finally {
            captureThread = null
            captureHandler = null
        }
        currentCaptureWidth = 0
        currentCaptureHeight = 0
        releaseCaptureWakeLock()
    }

    private fun acquireCaptureWakeLock() {
        runCatching {
            val pm = getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return
            if (captureWakeLock == null) {
                captureWakeLock = pm.newWakeLock(
                    PowerManager.PARTIAL_WAKE_LOCK,
                    "XboxSub:ScreenCaptureWakeLock"
                ).apply {
                    setReferenceCounted(false)
                }
            }
            if (captureWakeLock?.isHeld != true) {
                captureWakeLock?.acquire(4 * 60 * 60 * 1000L)
            }
        }
    }

    private fun releaseCaptureWakeLock() {
        runCatching {
            if (captureWakeLock?.isHeld == true) {
                captureWakeLock?.release()
            }
        }
    }

    override fun onDestroy() {
        tearDownCapture()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            stopForeground(STOP_FOREGROUND_REMOVE)
        } else {
            @Suppress("DEPRECATION")
            stopForeground(true)
        }
        super.onDestroy()
    }

    private fun ensureNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val mgr = getSystemService(NotificationManager::class.java)
            val channel = NotificationChannel(
                CHANNEL_ID,
                "XboxSub Screen Capture",
                NotificationManager.IMPORTANCE_LOW
            )
            mgr?.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(): Notification {
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle("XboxSub در حال ترجمه صفحه")
            .setContentText("دریافت زنده زیرنویس و صدای بازی در پس‌زمینه فعال است")
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()
    }

    companion object {
        const val ACTION_START = "com.example.action.SCREEN_CAPTURE_START"
        const val ACTION_STOP = "com.example.action.SCREEN_CAPTURE_STOP"
        const val EXTRA_RESULT_CODE = "result_code"
        const val EXTRA_DATA_INTENT = "data_intent"
        private const val CHANNEL_ID = "xboxsub_screen_capture"
        private const val NOTIFICATION_ID = 7021
        private const val MAX_CAPTURE_LONG_EDGE_PX = 1280
        private const val IMAGE_READER_MAX_IMAGES = 3

        fun scaleCaptureMetrics(rawW: Int, rawH: Int, densityDpi: Int): Triple<Int, Int, Int> {
            val safeW = rawW.coerceAtLeast(360)
            val safeH = rawH.coerceAtLeast(360)
            val safeDpi = densityDpi.coerceAtLeast(160)
            val maxEdge = maxOf(safeW, safeH)
            return if (maxEdge > MAX_CAPTURE_LONG_EDGE_PX) {
                val scale = MAX_CAPTURE_LONG_EDGE_PX.toFloat() / maxEdge.toFloat()
                val scaledW = ((safeW * scale).toInt() and 1.inv()).coerceAtLeast(360)
                val scaledH = ((safeH * scale).toInt() and 1.inv()).coerceAtLeast(360)
                val scaledDpi = (safeDpi * scale).toInt().coerceAtLeast(120)
                Triple(scaledW, scaledH, scaledDpi)
            } else {
                Triple(safeW and 1.inv(), safeH and 1.inv(), safeDpi)
            }
        }

        fun createStartIntent(context: Context, resultCode: Int, data: Intent): Intent {
            return Intent(context, ScreenCaptureService::class.java).apply {
                action = ACTION_START
                putExtra(EXTRA_RESULT_CODE, resultCode)
                putExtra(EXTRA_DATA_INTENT, data)
            }
        }

        fun createStopIntent(context: Context): Intent {
            return Intent(context, ScreenCaptureService::class.java).apply {
                action = ACTION_STOP
            }
        }
    }
}
