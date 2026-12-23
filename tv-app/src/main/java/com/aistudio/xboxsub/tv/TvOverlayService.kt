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
import android.util.Log
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.TextView
import androidx.core.app.NotificationCompat
import androidx.core.content.res.ResourcesCompat
import java.util.EnumMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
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
        private const val TAG = "TvOverlayService"

        /**
         * Delegates to [TvAutoFitLayout] for zero-clip sizing. Keeps the default low floor (1sp)
         * for live rendering while honoring explicit caller minimums in tests.
         */
        fun computeAutoFitFontSizeSp(
            text: String,
            maxFontSizeSp: Float,
            minFontSizeSp: Float = 1f,
            innerWidthPx: Int,
            innerMaxHeightPx: Int,
            scaledDensity: Float,
            typeface: Typeface = Typeface.DEFAULT_BOLD
        ): Float {
            return TvAutoFitLayout.fitText(
                text = text,
                maxFontSizeSp = maxFontSizeSp,
                minFontSizeSp = minFontSizeSp,
                boxWidthPx = innerWidthPx,
                boxHeightPx = innerMaxHeightPx,
                requestedPadPx = 0,
                scaledDensity = scaledDensity,
                typeface = typeface,
                allowUltraCompact = minFontSizeSp <= 2f
            ).fittedSp
        }

        fun canDrawOverlay(context: Context): Boolean {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return true
            val standardCheck = runCatching { Settings.canDrawOverlays(context) }.getOrNull()
            if (standardCheck != null) return standardCheck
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
                    if (context !is Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                val canResolve = runCatching { intent.resolveActivity(pm) != null }.getOrDefault(false)
                if (!canResolve) continue
                val launched = runCatching {
                    context.startActivity(intent)
                    true
                }.getOrDefault(false)
                if (launched) {
                    val msg = if (isDirect) {
                        "صفحه مجوز Overlay باز شد؛ XboxSub TV را فعال کنید."
                    } else {
                        "وارد «دسترسی ویژه ← نمایش روی سایر برنامه‌ها» شوید یا از اپ موبایل (بخش ADB) مجوز را فعال کنید."
                    }
                    TvReceiverManager.setOverlayStatusMessage(msg)
                    return OverlaySettingsLaunchResult(true, isDirect, msg)
                }
            }

            val fallbackMsg =
                "تنظیمات Overlay در این تلویزیون قفل است؛ از اپ موبایل (بخش ADB) مجوز را فعال کنید."
            TvReceiverManager.setOverlayStatusMessage(fallbackMsg)
            return OverlaySettingsLaunchResult(false, false, fallbackMsg)
        }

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
                val msg = "مجوز نمایش روی سایر برنامه‌ها (Overlay) فعال نیست."
                TvReceiverManager.setOverlayServiceRunning(false)
                TvReceiverManager.setOverlayStatusMessage(msg)
                startBackgroundServer(context)
                return false
            }

            val intent = Intent(context, TvOverlayService::class.java).apply { action = ACTION_START }
            val started = launchServiceSafely(context, intent)
            if (!started) {
                TvReceiverManager.setOverlayServiceRunning(false)
                TvReceiverManager.setOverlayStatusMessage("سیستم تلویزیون اجازه اجرای سرویس پس‌زمینه را نداد.")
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
                Log.w(TAG, "startForegroundService failed: ${e.message}")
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
                val stopIntent = Intent(context, TvOverlayService::class.java).apply { action = ACTION_STOP }
                context.startService(stopIntent)
            }.onFailure {
                runCatching { context.stopService(Intent(context, TvOverlayService::class.java)) }
            }
        }
    }

    private var windowManager: WindowManager? = null
    // Per-group exact-sized overlay windows detached completely when hidden -> 0% idle GPU overdraw!
    private val groupWindows = EnumMap<TvGroupType, TextView>(TvGroupType::class.java)
    private val groupWindowParams = EnumMap<TvGroupType, WindowManager.LayoutParams>(TvGroupType::class.java)
    private val groupAttached = EnumMap<TvGroupType, Boolean>(TvGroupType::class.java)
    private val groupBackgrounds = EnumMap<TvGroupType, GradientDrawable>(TvGroupType::class.java)
    private val lastFitResults = EnumMap<TvGroupType, TvAutoFitResult>(TvGroupType::class.java)
    private val renderCache = TvSubtitleRenderCache()
    private val cachedTypefaces = EnumMap<TvFontChoice, Typeface>(TvFontChoice::class.java)
    private var cachedPrefsStore: TvPreferencesStore? = null
    private var wakeLockManager: TvWakeLockManager? = null
    private var foregroundStarted = false
    private var overlayReady = false
    private var activeWindowType: Int = WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
    @Volatile
    private var userRequestedStop = false

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var observerJob: Job? = null
    private var healthWatcherJob: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        ensureForegroundStarted()
        runCatching { TvReceiverManager.initStore(applicationContext) }
        runCatching {
            wakeLockManager = TvWakeLockManager(this).apply { acquireWakeLock() }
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
                val healthy = TvHttpServer.isRunning() && overlayReady && wakeLockManager?.isHeld() == true
                delay(if (healthy) 30_000L else 5_000L)
                if (userRequestedStop) break
                if (!TvHttpServer.isRunning()) {
                    runCatching { TvReceiverManager.startServer(applicationContext) }
                }
                if (wakeLockManager?.isHeld() != true) {
                    runCatching { wakeLockManager?.acquireWakeLock() }
                }
                val allowOverlay = isUserAutoOverlayAllowed()
                if (!allowOverlay) {
                    if (overlayReady) {
                        observerJob?.cancel()
                        observerJob = null
                        detachAllOverlayWindows()
                        overlayReady = false
                    }
                    TvReceiverManager.setOverlayServiceRunning(false)
                } else if (!overlayReady && canDrawOverlay(this@TvOverlayService)) {
                    if (prepareOverlayManager()) {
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
            Log.e(TAG, "startForeground failed: ${t.message}")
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
            runCatching { prefs().setAutoOverlayEnabled(false) }
            healthWatcherJob?.cancel()
            healthWatcherJob = null
            observerJob?.cancel()
            observerJob = null
            overlayReady = false
            TvReceiverManager.setOverlayServiceRunning(false)
            TvReceiverManager.clearAllSubtitles()
            wakeLockManager?.releaseWakeLock()
            detachAllOverlayWindows()
            stopForegroundSafely()
            stopSelf()
            return START_NOT_STICKY
        }

        ensureForegroundStarted()
        runCatching { TvReceiverManager.initStore(applicationContext) }
        runCatching { wakeLockManager?.acquireWakeLock() }
        runCatching { TvReceiverManager.startServer(applicationContext) }
        startServerAndOverlayHealthWatcher()

        val allowOverlay = isUserAutoOverlayAllowed()
        val hasPermission = canDrawOverlay(this)

        when (intent?.action) {
            ACTION_KEEP_SERVER_ALIVE -> {
                userRequestedStop = false
                if (allowOverlay && hasPermission) {
                    if (prepareOverlayManager()) {
                        startObservingSubtitles()
                        TvReceiverManager.setOverlayServiceRunning(true)
                    }
                } else {
                    observerJob?.cancel()
                    observerJob = null
                    overlayReady = false
                    detachAllOverlayWindows()
                    TvReceiverManager.setOverlayServiceRunning(false)
                }
            }
            else -> {
                userRequestedStop = false
                if (!allowOverlay || !hasPermission) {
                    observerJob?.cancel()
                    observerJob = null
                    overlayReady = false
                    detachAllOverlayWindows()
                    TvReceiverManager.setOverlayServiceRunning(false)
                    if (allowOverlay && !hasPermission) {
                        TvReceiverManager.setOverlayStatusMessage(
                            "سرور فعال است اما مجوز Overlay خاموش است؛ از اپ موبایل (بخش ADB) فعال کنید."
                        )
                    }
                    return START_STICKY
                }
                if (prepareOverlayManager()) {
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
        if (!userRequestedStop && isUserAutoOverlayAllowed()) {
            runCatching { TvReceiverManager.startServer(applicationContext) }
            runCatching { startBackgroundServer(applicationContext) }
        }
    }

    private fun prepareOverlayManager(): Boolean {
        if (overlayReady && windowManager != null) return true
        val wm = getSystemService(Context.WINDOW_SERVICE) as? WindowManager
        if (wm == null) {
            TvReceiverManager.setOverlayStatusMessage("دسترسی به WindowManager تلویزیون میسر نشد.")
            return false
        }
        windowManager = wm
        activeWindowType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

        // Pre-allocate lightweight TextViews & reusable LayoutParams WITHOUT attaching any window yet
        TvGroupType.entries.forEach { group ->
            if (!groupWindows.containsKey(group)) {
                groupWindows[group] = createGroupTextView()
                groupWindowParams[group] = createWindowParams(activeWindowType)
                groupAttached[group] = false
            }
        }
        overlayReady = true
        return true
    }

    private fun createGroupTextView(): TextView = TextView(this).apply {
        gravity = Gravity.CENTER
        includeFontPadding = false
        ellipsize = null
        maxLines = Int.MAX_VALUE
        isSingleLine = false
        textDirection = View.TEXT_DIRECTION_ANY_RTL
        setLayerType(View.LAYER_TYPE_NONE, null)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            breakStrategy = Layout.BREAK_STRATEGY_SIMPLE
            hyphenationFrequency = Layout.HYPHENATION_FREQUENCY_NONE
        }
    }

    private fun applyTextDirectionForContent(tv: TextView, text: CharSequence) {
        val isRtl = TvAutoFitLayout.containsRtlScript(text)
        tv.textDirection = if (isRtl) View.TEXT_DIRECTION_RTL else View.TEXT_DIRECTION_LTR
        tv.layoutDirection = if (isRtl) View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR
    }

    private fun createWindowParams(windowType: Int): WindowManager.LayoutParams =
        WindowManager.LayoutParams(
            1,
            1,
            windowType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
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
                        Log.e(TAG, "Overlay render error: ${e.message}")
                    }
                }
            }
        }
    }

    private fun updateAllGroupViews(
        subs: Map<TvGroupType, TvGroupSubtitleState>,
        configs: Map<TvGroupType, TvGroupStyleConfig>
    ) {
        val wm = windowManager ?: return
        val dm = resources.displayMetrics
        val screenW = dm.widthPixels.coerceAtLeast(320)
        val screenH = dm.heightPixels.coerceAtLeast(240)
        val density = dm.density.coerceAtLeast(0.5f)
        val scaledDensity = (resources.configuration.fontScale * density).coerceAtLeast(0.5f)

        TvGroupType.entries.forEach { group ->
            val tv = groupWindows[group] ?: return@forEach
            val lp = groupWindowParams[group] ?: return@forEach
            val isAttached = groupAttached[group] == true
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
                actualViewVisible = isAttached
            )

            when (decision) {
                TvOverlayRenderDecision.SkipUnchanged -> return@forEach
                TvOverlayRenderDecision.Hide -> {
                    if (isAttached) {
                        runCatching { wm.removeViewImmediate(tv) }
                        groupAttached[group] = false
                    }
                    return@forEach
                }
                is TvOverlayRenderDecision.Render -> {
                    // Exact user-selected box dimensions (never forced larger than the box!)
                    val boxWidthPx = (screenW * cfg.widthPercent.coerceIn(
                        TvGroupStyleConfig.MIN_WIDTH_PERCENT,
                        TvGroupStyleConfig.MAX_WIDTH_PERCENT
                    )).toInt().coerceAtLeast(2)
                    val boxHeightPx = (screenH * cfg.heightPercent.coerceIn(
                        TvGroupStyleConfig.MIN_HEIGHT_PERCENT,
                        TvGroupStyleConfig.MAX_HEIGHT_PERCENT
                    )).toInt().coerceAtLeast(2)

                    val xPx = (screenW * cfg.xPercent).toInt()
                        .coerceIn(0, (screenW - boxWidthPx).coerceAtLeast(0))
                    val yPx = (screenH * cfg.yPercent).toInt()
                        .coerceIn(0, (screenH - boxHeightPx).coerceAtLeast(0))

                    val typeface = resolveTypeface(cfg.fontChoice)
                    val formattedText = TvSpeakerFormatter.format(decision.text, cfg.textColorHex.toInt())
                    val requestedPadPx = (cfg.bgPaddingDp * density).toInt()

                    // Measure exact formatted CharSequence (including bold speaker spans) only when text or box geometry changed
                    val cachedFit = lastFitResults[group]
                    val fit = if (!decision.textChanged && !decision.geometryChanged && cachedFit != null) {
                        cachedFit
                    } else {
                        TvAutoFitLayout.fitText(
                            text = formattedText,
                            maxFontSizeSp = cfg.fontSizeSp,
                            minFontSizeSp = 1f,
                            boxWidthPx = boxWidthPx,
                            boxHeightPx = boxHeightPx,
                            requestedPadPx = requestedPadPx,
                            scaledDensity = scaledDensity,
                            typeface = typeface,
                            allowUltraCompact = true
                        ).also { computed ->
                            lastFitResults[group] = computed
                            renderCache.recordFittedFontSize(
                                group = group,
                                contentHash = decision.contentHash,
                                geometrySignature = decision.geometrySignature,
                                fittedFontSizeSp = computed.fittedSp
                            )
                        }
                    }

                    lp.width = boxWidthPx
                    lp.height = boxHeightPx
                    lp.x = xPx
                    lp.y = yPx

                    if (decision.styleChanged || decision.geometryChanged) {
                        tv.setPadding(fit.horizontalPadPx, fit.verticalPadPx, fit.horizontalPadPx, fit.verticalPadPx)
                        tv.setTextColor(cfg.textColorHex.toInt())
                        tv.typeface = typeface

                        // Disable expensive blur shadow on tiny micro-text to preserve legibility & GPU FPS
                        if (cfg.hasShadow && cfg.shadowRadiusDp > 0f && fit.allowsShadow) {
                            val radiusPx = (cfg.shadowRadiusDp * density).coerceIn(0.5f, 16f)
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
                        val cornerPx = minOf(8f * density, minOf(boxWidthPx, boxHeightPx) * 0.25f)
                        val drawable = groupBackgrounds.getOrPut(group) {
                            GradientDrawable().apply { cornerRadius = cornerPx }
                        }
                        drawable.setColor(bgWithAlpha)
                        drawable.cornerRadius = cornerPx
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

                    // Always apply exact pixel size matching StaticLayout so zero characters ever overflow
                    tv.setLineSpacing(0f, fit.lineSpacingMultiplier)
                    tv.setTextSize(TypedValue.COMPLEX_UNIT_PX, fit.fittedPx)
                    if (decision.textChanged || decision.geometryChanged || decision.styleChanged) {
                        applyTextDirectionForContent(tv, formattedText)
                        tv.text = formattedText
                    }

                    if (!isAttached) {
                        attachWindowSafely(wm, group, tv, lp)
                    } else if (decision.geometryChanged) {
                        runCatching { wm.updateViewLayout(tv, lp) }
                    }
                }
            }
        }
    }

    private fun attachWindowSafely(
        wm: WindowManager,
        group: TvGroupType,
        tv: TextView,
        lp: WindowManager.LayoutParams
    ) {
        val candidates = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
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
        for (type in candidates) {
            lp.type = type
            try {
                wm.addView(tv, lp)
                groupAttached[group] = true
                TvReceiverManager.setOverlayStatusMessage(null)
                return
            } catch (t: Throwable) {
                lastError = t
            }
        }
        groupAttached[group] = false
        TvReceiverManager.setOverlayStatusMessage(
            "تلویزیون اجازه افزودن پنجره Overlay را نداد (${lastError?.javaClass?.simpleName ?: "PermissionDenied"})."
        )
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

    private fun detachAllOverlayWindows() {
        val wm = windowManager
        if (wm != null) {
            TvGroupType.entries.forEach { group ->
                val tv = groupWindows[group]
                if (tv != null && groupAttached[group] == true) {
                    runCatching { wm.removeViewImmediate(tv) }
                }
                groupAttached[group] = false
            }
        }
        lastFitResults.clear()
        renderCache.invalidateAll()
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "سرویس اورلی تلویزیون XboxSub TV",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "نمایش سبک ۴ گروه زیرنویس روی ورودی‌های HDMI"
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
            .setContentTitle("XboxSub TV آماده است")
            .setContentText("پورت ${TvHttpServer.boundPort}")
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentIntent(pendingIntent)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "توقف", stopIntent)
            .setOngoing(true)
            .build()
    }

    override fun onDestroy() {
        super.onDestroy()
        overlayReady = false
        TvReceiverManager.setOverlayServiceRunning(false)
        wakeLockManager?.releaseWakeLock()
        observerJob?.cancel()
        healthWatcherJob?.cancel()
        serviceScope.cancel()
        detachAllOverlayWindows()
        groupWindows.clear()
        groupWindowParams.clear()
        groupBackgrounds.clear()
        cachedTypefaces.clear()
        foregroundStarted = false
    }
}
