package com.aistudio.xboxsub.tv

import android.app.Activity
import android.app.AppOpsManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.IBinder
import android.os.Process
import android.provider.Settings
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.util.Log
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.TextView
import androidx.core.app.NotificationCompat
import androidx.core.content.res.ResourcesCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class OverlaySettingsLaunchResult(
    val opened: Boolean,
    val isDirectOverlayPage: Boolean,
    val messageFa: String
)

class TvOverlayService : Service() {

    companion object {
        const val ACTION_START = "com.aistudio.xboxsub.tv.START_OVERLAY"
        const val ACTION_KEEP_SERVER_ALIVE = "com.aistudio.xboxsub.tv.KEEP_SERVER_ALIVE"
        const val ACTION_STOP = "com.aistudio.xboxsub.tv.STOP_OVERLAY"
        private const val CHANNEL_ID = "tv_overlay_channel"
        private const val NOTIFICATION_ID = 3088

        private val AUTO_FIT_PAINT_LOCAL = object : ThreadLocal<TextPaint>() {
            override fun initialValue(): TextPaint = TextPaint().apply {
                isAntiAlias = true
            }
        }

        /**
         * O(log N) binary-search auto-fit font sizing using a thread-local cached TextPaint.
         */
        fun computeAutoFitFontSizeSp(
            text: String,
            maxFontSizeSp: Float,
            minFontSizeSp: Float = 10f,
            innerWidthPx: Int,
            innerMaxHeightPx: Int,
            scaledDensity: Float,
            typeface: Typeface = Typeface.DEFAULT_BOLD
        ): Float {
            val upper = maxFontSizeSp.coerceAtLeast(minFontSizeSp)
            if (text.isBlank() || innerWidthPx <= 0 || innerMaxHeightPx <= 0 || scaledDensity <= 0f) {
                return upper
            }
            val paint = (AUTO_FIT_PAINT_LOCAL.get() ?: TextPaint().apply { isAntiAlias = true }).apply {
                this.typeface = typeface
            }
            fun fits(candidateSp: Float): Boolean {
                val pxSize = candidateSp * scaledDensity
                paint.textSize = pxSize
                val layout = StaticLayout.Builder.obtain(text, 0, text.length, paint, innerWidthPx)
                    .setAlignment(Layout.Alignment.ALIGN_CENTER)
                    .setIncludePad(true)
                    .build()
                val estWidth = paint.measureText(text)
                val estLines = maxOf(
                    layout.lineCount,
                    kotlin.math.ceil(estWidth / innerWidthPx.toFloat()).toInt().coerceAtLeast(1)
                )
                val effectiveHeight = maxOf(layout.height.toFloat(), estLines * pxSize * 1.15f)
                return effectiveHeight <= innerMaxHeightPx
            }
            if (fits(upper)) return upper
            if (!fits(minFontSizeSp)) return minFontSizeSp

            var lo = minFontSizeSp
            var hi = upper
            var best = minFontSizeSp
            repeat(7) {
                val mid = (lo + hi) * 0.5f
                if (fits(mid)) {
                    best = mid
                    lo = mid
                } else {
                    hi = mid
                }
            }
            return best
        }

        private const val TAG = "TvOverlayService"

        fun canDrawOverlay(context: Context): Boolean {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return true
            val standardCheck = runCatching { Settings.canDrawOverlays(context) }.getOrNull()
            if (standardCheck != null) return standardCheck
            // Fallback check via AppOpsManager only when Settings.canDrawOverlays throws on a custom TV ROM
            return runCatching {
                val appOps = context.getSystemService(Context.APP_OPS_SERVICE) as? AppOpsManager
                    ?: return@runCatching false
                val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    appOps.unsafeCheckOpNoThrow(
                        AppOpsManager.OPSTR_SYSTEM_ALERT_WINDOW,
                        Process.myUid(),
                        context.packageName
                    )
                } else {
                    @Suppress("DEPRECATION")
                    appOps.checkOpNoThrow(
                        AppOpsManager.OPSTR_SYSTEM_ALERT_WINDOW,
                        Process.myUid(),
                        context.packageName
                    )
                }
                mode == AppOpsManager.MODE_ALLOWED
            }.getOrDefault(false)
        }

        fun getOverlayPermissionIntent(context: Context): Intent {
            return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                Intent(
                    Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:${context.packageName}")
                )
            } else {
                Intent(Settings.ACTION_SETTINGS)
            }
        }

        /**
         * Safely opens overlay permission settings on Android TV without ever crashing with
         * ActivityNotFoundException (many Android TV ROMs omit ACTION_MANAGE_OVERLAY_PERMISSION).
         */
        fun openOverlayPermissionSettings(context: Context): OverlaySettingsLaunchResult {
            val candidates = mutableListOf<Pair<Intent, Boolean>>()
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                candidates += Intent(
                    Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:${context.packageName}")
                ) to true
                candidates += Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION) to true
            }
            candidates += Intent(
                Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.parse("package:${context.packageName}")
            ) to false
            candidates += Intent(Settings.ACTION_SETTINGS) to false

            val pm = context.packageManager
            for ((rawIntent, isDirect) in candidates) {
                val intent = Intent(rawIntent).apply {
                    if (context !is Activity) {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                }
                val canResolve = runCatching { intent.resolveActivity(pm) != null }.getOrDefault(false)
                if (!canResolve) continue
                val launched = runCatching {
                    context.startActivity(intent)
                    true
                }.getOrDefault(false)
                if (launched) {
                    val msg = if (isDirect) {
                        "صفحه مجوز Overlay باز شد؛ لطفاً گزینه XboxSub TV را فعال کنید."
                    } else {
                        "این تلویزیون صفحه مستقیم مجوز Overlay ندارد. در تنظیمات بازشده وارد «دسترسی ویژه ← نمایش روی سایر برنامه‌ها» شوید، یا در اپ موبایل XboxSub (بخش ADB) دکمه «فعال‌سازی خودکار مجوزها» را بزنید."
                    }
                    TvReceiverManager.setOverlayStatusMessage(msg)
                    return OverlaySettingsLaunchResult(
                        opened = true,
                        isDirectOverlayPage = isDirect,
                        messageFa = msg
                    )
                }
            }

            val fallbackMsg =
                "این مدل تلویزیون صفحه تنظیمات Overlay را مسدود کرده است. برای فعال‌سازی آنی بدون نیاز به منوی تلویزیون، از اپ موبایل XboxSub (بخش ADB) گزینه «نصب/بروزرسانی» یا «فعال‌سازی خودکار مجوزها» را بزنید."
            TvReceiverManager.setOverlayStatusMessage(fallbackMsg)
            return OverlaySettingsLaunchResult(
                opened = false,
                isDirectOverlayPage = false,
                messageFa = fallbackMsg
            )
        }

        /**
         * Starts the persistent foreground service to keep TvHttpServer + WakeLock + WifiLock alive
         * in background even after the user leaves MainActivity or switches to an HDMI input.
         * Strictly respects the user's manual overlay toggle (never resurrects a stopped overlay).
         */
        fun startBackgroundServer(context: Context): Boolean {
            val allowOverlay = runCatching { TvPreferencesStore(context).isAutoOverlayEnabled() }.getOrDefault(true)
            val intent = Intent(context, TvOverlayService::class.java).apply {
                action = if (allowOverlay && canDrawOverlay(context)) ACTION_START else ACTION_KEEP_SERVER_ALIVE
            }
            return launchServiceSafely(context, intent)
        }

        fun startOverlay(context: Context): Boolean {
            runCatching { TvPreferencesStore(context).setAutoOverlayEnabled(true) }
            if (!canDrawOverlay(context)) {
                val msg =
                    "مجوز نمایش روی سایر برنامه‌ها (Overlay) فعال نیست. از اپ موبایل (بخش ADB ← فعال‌سازی مجوزها) یا تنظیمات تلویزیون این مجوز را فعال کنید."
                TvReceiverManager.setOverlayServiceRunning(false)
                TvReceiverManager.setOverlayStatusMessage(msg)
                startBackgroundServer(context)
                return false
            }

            val intent = Intent(context, TvOverlayService::class.java).apply {
                action = ACTION_START
            }
            val started = launchServiceSafely(context, intent)
            if (!started) {
                TvReceiverManager.setOverlayServiceRunning(false)
                TvReceiverManager.setOverlayStatusMessage(
                    "سیستم تلویزیون اجازه اجرای سرویس پس‌زمینه را نداد. لطفاً یک‌بار از اپ موبایل دکمه «فعال‌سازی مجوزها (ADB)» را بزنید."
                )
            }
            return started
        }

        private fun launchServiceSafely(context: Context, intent: Intent): Boolean {
            return try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    context.startForegroundService(intent)
                } else {
                    context.startService(intent)
                }
                true
            } catch (e: Throwable) {
                Log.w(TAG, "startForegroundService failed, trying startService fallback: ${e.message}")
                runCatching {
                    context.startService(intent)
                    true
                }.getOrDefault(false)
            }
        }

        fun stopOverlay(context: Context) {
            runCatching { TvPreferencesStore(context).setAutoOverlayEnabled(false) }
            TvReceiverManager.setOverlayServiceRunning(false)
            runCatching {
                val stopIntent = Intent(context, TvOverlayService::class.java).apply {
                    action = ACTION_STOP
                }
                context.startService(stopIntent)
            }.onFailure {
                runCatching { context.stopService(Intent(context, TvOverlayService::class.java)) }
            }
        }
    }

    private var windowManager: WindowManager? = null
    private var rootOverlayContainer: FrameLayout? = null
    private val groupTextViews = mutableMapOf<TvGroupType, TextView>()
    private val groupBackgrounds = mutableMapOf<TvGroupType, GradientDrawable>()
    private val renderCache = TvSubtitleRenderCache()
    private val cachedTypefaces = mutableMapOf<TvFontChoice, Typeface>()
    private var cachedPrefsStore: TvPreferencesStore? = null
    private var wakeLockManager: TvWakeLockManager? = null
    private var foregroundStarted = false
    @Volatile
    private var userRequestedStop = false

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var observerJob: Job? = null
    private var healthWatcherJob: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        // CRITICAL: Call startForeground FIRST before any other initialization to prevent RemoteServiceException on Android 8-15 TVs.
        ensureForegroundStarted()
        runCatching { TvReceiverManager.initStore(applicationContext) }
        runCatching {
            wakeLockManager = TvWakeLockManager(this).apply {
                acquireWakeLock()
            }
        }
        runCatching { TvReceiverManager.startServer(applicationContext) }
        startServerAndOverlayHealthWatcher()
    }

    private fun prefs(): TvPreferencesStore =
        cachedPrefsStore ?: TvPreferencesStore(applicationContext).also { cachedPrefsStore = it }

    private fun isUserAutoOverlayAllowed(): Boolean =
        runCatching { prefs().isAutoOverlayEnabled() }.getOrDefault(true)

    private fun startServerAndOverlayHealthWatcher() {
        if (healthWatcherJob?.isActive == true) return
        healthWatcherJob = serviceScope.launch {
            while (true) {
                val healthy = TvHttpServer.isRunning() && rootOverlayContainer != null && wakeLockManager?.isHeld() == true
                kotlinx.coroutines.delay(if (healthy) 12_000L else 3_500L)
                if (userRequestedStop) break
                // Keep HTTP server alive if Wi-Fi/socket restarted in background
                if (!TvHttpServer.isRunning()) {
                    runCatching { TvReceiverManager.startServer(applicationContext) }
                }
                // Keep WakeLock + WifiLock held in background
                if (wakeLockManager?.isHeld() != true) {
                    runCatching { wakeLockManager?.acquireWakeLock() }
                }
                val allowOverlay = isUserAutoOverlayAllowed()
                if (!allowOverlay) {
                    if (rootOverlayContainer != null) {
                        observerJob?.cancel()
                        observerJob = null
                        removeOverlayView()
                    }
                    TvReceiverManager.setOverlayServiceRunning(false)
                } else if (rootOverlayContainer == null && canDrawOverlay(this@TvOverlayService)) {
                    // Auto-attach floating overlay window when enabled & permission is granted
                    val attached = setupOverlayWindow()
                    if (attached) {
                        startObservingSubtitles()
                        TvReceiverManager.setOverlayServiceRunning(true)
                    }
                }
            }
        }
    }

    private fun ensureForegroundStarted() {
        if (foregroundStarted) return
        runCatching { createNotificationChannel() }
        val notification = runCatching { buildForegroundNotification() }.getOrElse {
            NotificationCompat.Builder(this, CHANNEL_ID)
                .setContentTitle("XboxSub TV Overlay")
                .setSmallIcon(android.R.drawable.ic_media_play)
                .build()
        }
        try {
            if (Build.VERSION.SDK_INT >= 34) {
                startForeground(
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
                )
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
            foregroundStarted = true
        } catch (t: Throwable) {
            Log.e(TAG, "startForeground failed on TV ROM: ${t.message}")
            // Last-chance plain startForeground fallback on quirky ROMs
            runCatching {
                startForeground(NOTIFICATION_ID, notification)
                foregroundStarted = true
            }
        }
    }

    private fun stopForegroundSafely() {
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                stopForeground(STOP_FOREGROUND_REMOVE)
            } else {
                @Suppress("DEPRECATION")
                stopForeground(true)
            }
        }
        foregroundStarted = false
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            userRequestedStop = true
            runCatching { TvPreferencesStore(applicationContext).setAutoOverlayEnabled(false) }
            healthWatcherJob?.cancel()
            healthWatcherJob = null
            observerJob?.cancel()
            observerJob = null
            TvReceiverManager.setOverlayServiceRunning(false)
            TvReceiverManager.clearAllSubtitles()
            wakeLockManager?.releaseWakeLock()
            removeOverlayView()
            stopForegroundSafely()
            stopSelf()
            return START_NOT_STICKY
        }

        ensureForegroundStarted()
        runCatching { TvReceiverManager.initStore(applicationContext) }
        runCatching { wakeLockManager?.acquireWakeLock() }
        runCatching { TvReceiverManager.startServer(applicationContext) }
        startServerAndOverlayHealthWatcher()

        when (intent?.action) {
            ACTION_KEEP_SERVER_ALIVE -> {
                userRequestedStop = false
                if (isUserAutoOverlayAllowed() && canDrawOverlay(this)) {
                    val attached = setupOverlayWindow()
                    if (attached) {
                        startObservingSubtitles()
                        TvReceiverManager.setOverlayServiceRunning(true)
                    }
                } else {
                    observerJob?.cancel()
                    observerJob = null
                    removeOverlayView()
                    TvReceiverManager.setOverlayServiceRunning(false)
                }
                return START_STICKY
            }
            else -> {
                userRequestedStop = false
                if (!isUserAutoOverlayAllowed()) {
                    observerJob?.cancel()
                    observerJob = null
                    removeOverlayView()
                    TvReceiverManager.setOverlayServiceRunning(false)
                    return START_STICKY
                }
                if (!canDrawOverlay(this)) {
                    TvReceiverManager.setOverlayServiceRunning(false)
                    TvReceiverManager.setOverlayStatusMessage(
                        "سرور پس‌زمینه فعال است اما مجوز Overlay هنوز روشن نیست. از اپ موبایل (بخش ADB ← فعال‌سازی خودکار مجوزها) این مجوز را فعال کنید."
                    )
                    return START_STICKY
                }
                val attached = setupOverlayWindow()
                if (attached) {
                    startObservingSubtitles()
                    TvReceiverManager.setOverlayServiceRunning(true)
                } else {
                    TvReceiverManager.setOverlayServiceRunning(false)
                }
            }
        }
        return START_STICKY
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        super.onTaskRemoved(rootIntent)
        // CRITICAL: Never resurrect the overlay when user explicitly stopped it!
        if (!userRequestedStop && isUserAutoOverlayAllowed()) {
            runCatching { TvReceiverManager.startServer(applicationContext) }
            runCatching { startBackgroundServer(applicationContext) }
        }
    }

    private fun setupOverlayWindow(): Boolean {
        if (rootOverlayContainer != null) return true

        val wm = getSystemService(Context.WINDOW_SERVICE) as? WindowManager
        if (wm == null) {
            TvReceiverManager.setOverlayStatusMessage("دسترسی به WindowManager تلویزیون میسر نشد.")
            return false
        }
        windowManager = wm

        val candidateTypes = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            listOf(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY)
        } else {
            @Suppress("DEPRECATION")
            listOf(
                WindowManager.LayoutParams.TYPE_PHONE,
                WindowManager.LayoutParams.TYPE_SYSTEM_OVERLAY,
                WindowManager.LayoutParams.TYPE_TOAST
            )
        }

        var lastError: Throwable? = null
        for (layoutType in candidateTypes) {
            val params = WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.MATCH_PARENT,
                layoutType,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.TOP or Gravity.LEFT
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    runCatching {
                        layoutInDisplayCutoutMode =
                            WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
                    }
                }
            }

            val root = FrameLayout(this).apply {
                layoutParams = FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT
                )
            }

            val views = mutableMapOf<TvGroupType, TextView>()
            TvGroupType.entries.forEach { group ->
                val tv = TextView(this).apply {
                    gravity = Gravity.CENTER
                    visibility = View.GONE
                }
                views[group] = tv
                root.addView(tv)
            }

            try {
                wm.addView(root, params)
                groupTextViews.clear()
                groupTextViews.putAll(views)
                rootOverlayContainer = root
                return true
            } catch (t: Throwable) {
                lastError = t
                Log.e(TAG, "addView failed for window type $layoutType: ${t.message}")
            }
        }

        groupTextViews.clear()
        TvReceiverManager.setOverlayStatusMessage(
            "تلویزیون اجازه افزودن پنجره Overlay را نداد (${lastError?.javaClass?.simpleName ?: "PermissionDenied"}). از اپ موبایل (بخش ADB) دکمه «فعال‌سازی خودکار مجوزها» را بزنید."
        )
        return false
    }

    private fun startObservingSubtitles() {
        observerJob?.cancel()
        observerJob = serviceScope.launch {
            combine(
                TvReceiverManager.activeSubtitles,
                TvReceiverManager.groupConfigs
            ) { subs, configs ->
                subs to configs
            }.collectLatest { (subs, configs) ->
                withContext(Dispatchers.Main.immediate) {
                    runCatching {
                        updateAllGroupViews(subs, configs)
                    }.onFailure { e ->
                        Log.e(TAG, "Overlay render error guarded: ${e.message}")
                    }
                }
            }
        }
    }

    private fun updateAllGroupViews(
        subs: Map<TvGroupType, TvGroupSubtitleState>,
        configs: Map<TvGroupType, TvGroupStyleConfig>
    ) {
        val dm = resources.displayMetrics
        val screenW = dm.widthPixels.coerceAtLeast(320)
        val screenH = dm.heightPixels.coerceAtLeast(240)
        val density = dm.density.coerceAtLeast(0.5f)
        val scaledDensity = (resources.configuration.fontScale * density).coerceAtLeast(0.5f)

        TvGroupType.entries.forEach { group ->
            val tv = groupTextViews[group] ?: return@forEach
            val cfg = configs[group] ?: TvGroupStyleConfig.defaultFor(group)
            val sub = subs[group]

            val decision = renderCache.evaluateGroup(
                group = group,
                subtitle = sub,
                config = cfg,
                screenWidthPx = screenW,
                screenHeightPx = screenH,
                density = density,
                scaledDensity = scaledDensity,
                actualViewVisible = tv.visibility == View.VISIBLE
            )

            when (decision) {
                TvOverlayRenderDecision.SkipUnchanged -> return@forEach
                TvOverlayRenderDecision.Hide -> {
                    if (tv.visibility != View.GONE) {
                        tv.visibility = View.GONE
                    }
                    return@forEach
                }
                is TvOverlayRenderDecision.Render -> {
                    val boxWidthPx = (screenW * cfg.widthPercent.coerceIn(
                        TvGroupStyleConfig.MIN_WIDTH_PERCENT,
                        TvGroupStyleConfig.MAX_WIDTH_PERCENT
                    )).toInt().coerceAtLeast((64 * density).toInt())
                    val targetBoxHeightPx = (screenH * cfg.heightPercent.coerceIn(
                        TvGroupStyleConfig.MIN_HEIGHT_PERCENT,
                        TvGroupStyleConfig.MAX_HEIGHT_PERCENT
                    )).toInt().coerceAtLeast((40 * density).toInt())

                    val leftMarginPx = (screenW * cfg.xPercent).toInt()
                        .coerceIn(0, (screenW - boxWidthPx).coerceAtLeast(0))
                    val topMarginPx = (screenH * cfg.yPercent).toInt()
                        .coerceIn(0, (screenH - targetBoxHeightPx).coerceAtLeast(0))

                    val remainingBottomPx = (screenH - topMarginPx - (6 * density).toInt())
                        .coerceAtLeast((40 * density).toInt())
                    val maxBoxHeightPx = minOf(targetBoxHeightPx, remainingBottomPx)

                    val padPx = (cfg.bgPaddingDp * density).toInt()
                    val vPadPx = (padPx * 0.55f).toInt()
                    val innerWidthPx = (boxWidthPx - padPx * 2).coerceAtLeast(36)
                    val innerMaxHeightPx = (maxBoxHeightPx - vPadPx * 2).coerceAtLeast(28)

                    val typeface = resolveTypeface(cfg.fontChoice)
                    val fittedSp = decision.cachedFittedFontSizeSp ?: computeAutoFitFontSizeSp(
                        text = decision.text,
                        maxFontSizeSp = cfg.fontSizeSp,
                        minFontSizeSp = 10f,
                        innerWidthPx = innerWidthPx,
                        innerMaxHeightPx = innerMaxHeightPx,
                        scaledDensity = scaledDensity,
                        typeface = typeface
                    ).also { computed ->
                        renderCache.recordFittedFontSize(
                            group = group,
                            contentHash = decision.contentHash,
                            geometrySignature = decision.geometrySignature,
                            fittedFontSizeSp = computed
                        )
                    }

                    if (decision.styleChanged) {
                        if (decision.geometryChanged || tv.layoutParams == null) {
                            val lp = (tv.layoutParams as? FrameLayout.LayoutParams)
                                ?: FrameLayout.LayoutParams(
                                    FrameLayout.LayoutParams.WRAP_CONTENT,
                                    FrameLayout.LayoutParams.WRAP_CONTENT
                                )
                            lp.width = boxWidthPx
                            lp.height = FrameLayout.LayoutParams.WRAP_CONTENT
                            lp.gravity = Gravity.TOP or Gravity.LEFT
                            lp.leftMargin = leftMarginPx
                            lp.topMargin = topMarginPx
                            tv.layoutParams = lp
                            tv.minHeight = if (cfg.hasBorder) (maxBoxHeightPx * 0.55f).toInt() else 0
                            tv.maxHeight = maxBoxHeightPx
                            tv.setPadding(padPx, vPadPx, padPx, vPadPx)
                        }

                        tv.setTextColor(cfg.textColorHex.toInt())
                        tv.typeface = typeface

                        if (cfg.hasShadow && cfg.shadowRadiusDp > 0f) {
                            val radiusPx = (cfg.shadowRadiusDp * density).coerceIn(0.5f, 24f)
                            tv.setShadowLayer(radiusPx, 0f, 0f, Color.BLACK)
                        } else {
                            tv.setShadowLayer(0f, 0f, 0f, Color.TRANSPARENT)
                        }

                        val alpha = (cfg.bgOpacity * 255).toInt().coerceIn(0, 255)
                        val baseColor = cfg.bgColorHex.toInt()
                        val bgWithAlpha = Color.argb(
                            alpha,
                            Color.red(baseColor),
                            Color.green(baseColor),
                            Color.blue(baseColor)
                        )
                        val drawable = groupBackgrounds.getOrPut(group) {
                            GradientDrawable().apply { cornerRadius = 12f * density }
                        }
                        drawable.setColor(bgWithAlpha)
                        drawable.cornerRadius = 12f * density
                        if (cfg.hasBorder && cfg.borderWidthDp > 0f) {
                            drawable.setStroke(
                                (cfg.borderWidthDp * density).toInt().coerceAtLeast(1),
                                cfg.borderColorHex.toInt()
                            )
                        } else {
                            drawable.setStroke(0, Color.TRANSPARENT)
                        }
                        if (tv.background !== drawable) {
                            tv.background = drawable
                        }
                    }

                    if (decision.textChanged || decision.geometryChanged) {
                        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, fittedSp)
                        tv.text = TvSpeakerFormatter.format(decision.text, cfg.textColorHex.toInt())
                    }
                    if (tv.visibility != View.VISIBLE) {
                        tv.visibility = View.VISIBLE
                    }
                }
            }
        }
    }

    private fun resolveTypeface(choice: TvFontChoice): Typeface {
        cachedTypefaces[choice]?.let { return it }
        val resolved = when (choice) {
            TvFontChoice.VAZIRMATN -> runCatching { ResourcesCompat.getFont(this, R.font.vazirmatn) }.getOrNull()
            TvFontChoice.SPACE_GROTESK -> runCatching { ResourcesCompat.getFont(this, R.font.space_grotesk) }.getOrNull()
            TvFontChoice.JETBRAINS_MONO -> runCatching { ResourcesCompat.getFont(this, R.font.jetbrains_mono) }.getOrNull()
            TvFontChoice.SYSTEM -> Typeface.DEFAULT_BOLD
        } ?: Typeface.DEFAULT_BOLD
        cachedTypefaces[choice] = resolved
        return resolved
    }

    private fun removeOverlayView() {
        try {
            rootOverlayContainer?.let {
                windowManager?.removeView(it)
            }
            rootOverlayContainer = null
            groupTextViews.clear()
            groupBackgrounds.clear()
            renderCache.invalidateAll()
            cachedTypefaces.clear()
        } catch (_: Exception) {}
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "سرویس اورلی تلویزیون XboxSub TV",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "نمایش همزمان ۴ گروه زیرنویس روی ورودی‌های HDMI"
            }
            val nm = getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(channel)
        }
    }

    private fun buildForegroundNotification(): Notification {
        val pendingIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val stopIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, TvOverlayService::class.java).apply { action = ACTION_STOP },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("XboxSub TV Overlay فعال است")
            .setContentText("در انتظار ترجمه از گوشی روی پورت ${TvHttpServer.boundPort}")
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentIntent(pendingIntent)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "توقف", stopIntent)
            .setOngoing(true)
            .build()
    }

    override fun onDestroy() {
        super.onDestroy()
        TvReceiverManager.setOverlayServiceRunning(false)
        wakeLockManager?.releaseWakeLock()
        observerJob?.cancel()
        serviceScope.cancel()
        removeOverlayView()
        foregroundStarted = false
    }
}
