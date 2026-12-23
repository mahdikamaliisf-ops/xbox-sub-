package com.example.service

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Outline
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import android.util.DisplayMetrics
import android.util.TypedValue
import android.view.Display
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewOutlineProvider
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.widget.Button
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import androidx.core.app.NotificationCompat
import androidx.core.content.res.ResourcesCompat
import com.example.R
import com.example.engine.SpeakerColorFormatter
import com.example.model.AppFontChoice
import com.example.model.AppSettingsState
import com.example.model.GameZoneProfile
import com.example.model.ZoneConfig
import com.example.model.ZoneGroup
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class OverlayXsubItem(
    val gameId: String,
    val gameName: String,
    val cueCount: Int
)

data class OverlayUiPayload(
    val zones: List<ZoneConfig> = ZoneConfig.defaults(),
    val settings: AppSettingsState = AppSettingsState(),
    val activeTexts: Map<ZoneGroup, String> = emptyMap(),
    val showZoneFramesOnScreen: Boolean = false,
    val isZoneEditMode: Boolean = false,
    val isScreenCapturing: Boolean = false,
    val isLiveOcrRunning: Boolean = false,
    val gameProfiles: List<GameZoneProfile> = GameZoneProfile.builtInPresets(),
    val activeGameProfileId: String = GameZoneProfile.ID_STANDARD,
    val isXsubModeEnabled: Boolean = false,
    val activeXsubGameId: String = "",
    val xsubDocuments: List<OverlayXsubItem> = emptyList()
)

object OverlayBridge {
    private val _isRunning = MutableStateFlow(false)
    val isRunning: StateFlow<Boolean> = _isRunning.asStateFlow()

    private val _payload = MutableStateFlow(OverlayUiPayload())
    val payload: StateFlow<OverlayUiPayload> = _payload.asStateFlow()

    var onToggleZone: ((Int, Boolean) -> Unit)? = null
    var onZoneGeometryChanged: ((zoneId: Int, xPct: Float, yPct: Float, wPct: Float, hPct: Float) -> Unit)? = null
    var onTogglePhoneBox: ((Boolean) -> Unit)? = null
    var onToggleTts: ((Boolean) -> Unit)? = null
    var onToggleLiveScan: (() -> Unit)? = null
    var onToggleXsubMode: ((Boolean) -> Unit)? = null
    var onSelectXsubGame: ((String) -> Unit)? = null
    var onPhoneBoxMoved: ((Float, Float) -> Unit)? = null
    var onSelectGameProfile: ((String) -> Unit)? = null
    var onSaveCurrentProfileQuick: (() -> Unit)? = null
    var onStopAllRequested: (() -> Unit)? = null

    fun setRunning(running: Boolean) {
        _isRunning.value = running
    }

    fun updatePayload(transform: (OverlayUiPayload) -> OverlayUiPayload) {
        _payload.update(transform)
    }
}

class FloatingOverlayService : Service() {

    private var windowManager: WindowManager? = null
    private var displayManager: DisplayManager? = null
    private var displayListenerRegistered = false
    private val mainHandler = Handler(Looper.getMainLooper())
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private var bubbleView: View? = null
    private var bubbleStatusDot: View? = null
    private var quickPanelScrollView: ScrollView? = null
    private var quickPanelContent: LinearLayout? = null
    private var quickPanelParams: WindowManager.LayoutParams? = null
    private var editDonePillView: View? = null
    private var phoneSubView: FrameLayout? = null
    private var phoneSubText: TextView? = null
    private val zoneBoundaryViews = mutableMapOf<Int, View>()

    private var isPanelOpen = false
    private var isBubbleTucked = false
    private var bubbleDockedRight = true
    private var isEditingZoneTouch = false
    private var hasUserDraggedPhoneBox = false
    private var lastRenderedZonesSignature: String = ""
    private var lastKnownScreenW = 0
    private var lastKnownScreenH = 0
    private val cachedTypefaces = mutableMapOf<AppFontChoice, Typeface>()
    private var lastAppliedPhoneSubLayoutSig = ""

    private var bubbleParams: WindowManager.LayoutParams? = null
    private var phoneSubParams: WindowManager.LayoutParams? = null
    private var observerJob: Job? = null
    private var autoDockJob: Job? = null
    private var activeBubbleAnimator: ValueAnimator? = null

    private val relayoutRunnable = Runnable {
        handleDisplayGeometryChanged(force = false)
    }

    private val displayListener = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(displayId: Int) = Unit
        override fun onDisplayRemoved(displayId: Int) = Unit
        override fun onDisplayChanged(displayId: Int) {
            if (displayId == Display.DEFAULT_DISPLAY) {
                mainHandler.removeCallbacks(relayoutRunnable)
                mainHandler.postDelayed(relayoutRunnable, 90L)
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        mainHandler.removeCallbacks(relayoutRunnable)
        mainHandler.postDelayed({ handleDisplayGeometryChanged(force = true) }, 70L)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }

        if (!Settings.canDrawOverlays(this)) {
            OverlayBridge.setRunning(false)
            stopSelf()
            return START_NOT_STICKY
        }

        ensureNotificationChannel()
        val notification = buildNotification()
        try {
            if (Build.VERSION.SDK_INT >= 34) {
                startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
        } catch (t: Throwable) {
            com.example.engine.CrashLogManager.recordNonFatal(this, "OverlayStartForeground", t)
            OverlayBridge.setRunning(false)
            stopSelf()
            return START_NOT_STICKY
        }

        com.example.engine.XboxSubRuntimeHost.get(applicationContext)
        if (windowManager == null) {
            windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager
            displayManager = getSystemService(Context.DISPLAY_SERVICE) as? DisplayManager
            if (!displayListenerRegistered) {
                runCatching {
                    displayManager?.registerDisplayListener(displayListener, mainHandler)
                    displayListenerRegistered = true
                }
            }
            val (w, h) = resolveFullScreenSizePx()
            lastKnownScreenW = w
            lastKnownScreenH = h
            attachFloatingBubble()
            attachPhoneSubtitleBox()
            startObservingBridge()
        } else {
            handleDisplayGeometryChanged(force = true)
        }
        OverlayBridge.setRunning(true)
        return START_STICKY
    }

    /**
     * Resolves the EXACT full physical display size (matching [ScreenCaptureService]'s MediaProjection
     * capture space) across Portrait & Landscape rotations on Android 7..15.
     */
    private fun resolveFullScreenSizePx(): Pair<Int, Int> {
        val wm = windowManager ?: (getSystemService(Context.WINDOW_SERVICE) as WindowManager)
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val bounds = wm.maximumWindowMetrics.bounds
            bounds.width().coerceAtLeast(320) to bounds.height().coerceAtLeast(320)
        } else {
            val realMetrics = DisplayMetrics()
            @Suppress("DEPRECATION")
            wm.defaultDisplay.getRealMetrics(realMetrics)
            realMetrics.widthPixels.coerceAtLeast(320) to realMetrics.heightPixels.coerceAtLeast(320)
        }
    }

    private fun handleDisplayGeometryChanged(force: Boolean) {
        val wm = windowManager ?: return
        val (screenW, screenH) = resolveFullScreenSizePx()
        if (!force && screenW == lastKnownScreenW && screenH == lastKnownScreenH) {
            return
        }
        lastKnownScreenW = screenW
        lastKnownScreenH = screenH
        isEditingZoneTouch = false
        hasUserDraggedPhoneBox = false

        val dp = resources.displayMetrics.density
        val sizePx = (40 * dp).toInt()
        val edgeMarginPx = (8 * dp).toInt()

        // 1. Re-clamp and re-dock floating bubble cleanly to new screen edges
        bubbleView?.let { bView ->
            bubbleParams?.let { params ->
                activeBubbleAnimator?.cancel()
                val topSafePx = safeTopMarginPx(screenW, screenH)
                val maxY = (screenH - sizePx - (16 * dp).toInt()).coerceAtLeast(topSafePx)
                params.y = params.y.coerceIn(topSafePx, maxY)
                val peekPx = (14 * dp).toInt()
                params.x = if (isBubbleTucked) {
                    if (bubbleDockedRight) screenW - peekPx else -(sizePx - peekPx)
                } else {
                    if (bubbleDockedRight) (screenW - sizePx - edgeMarginPx).coerceAtLeast(0) else edgeMarginPx
                }
                runCatching { wm.updateViewLayout(bView, params) }
            }
        }

        // 2. Re-layout quick panel for new screen width/height (prevents landscape clipping)
        if (isPanelOpen) {
            quickPanelScrollView?.let { scroll ->
                quickPanelParams?.let { params ->
                    val (panelW, panelMaxH) = computeQuickPanelBounds(screenW, screenH, dp)
                    params.width = panelW
                    params.height = panelMaxH
                    runCatching { wm.updateViewLayout(scroll, params) }
                }
            }
            refreshQuickPanel(OverlayBridge.payload.value)
        }

        // 3. Re-render zone boundaries using fresh full-screen dimensions
        val data = OverlayBridge.payload.value
        lastRenderedZonesSignature = ""
        val effectiveShowFrames = data.showZoneFramesOnScreen || data.isZoneEditMode
        lastRenderedZonesSignature = buildZonesRenderSignature(
            zones = data.zones,
            showFrames = effectiveShowFrames,
            editMode = data.isZoneEditMode,
            screenW = screenW,
            screenH = screenH
        )
        renderZoneBoundaries(data.zones, effectiveShowFrames, data.isZoneEditMode)

        // 4. Re-width & re-clamp phone subtitle box for Portrait vs Landscape
        phoneSubParams?.let { params ->
            val isLandscape = screenW > screenH
            params.width = (screenW * if (isLandscape) 0.64f else 0.86f).toInt()
        }
        renderPhoneSubtitleBox(data)
    }

    private fun startObservingBridge() {
        observerJob?.cancel()
        observerJob = serviceScope.launch {
            OverlayBridge.payload.collect { data ->
                updateBubbleStatusIndicator(data)
                val (screenW, screenH) = resolveFullScreenSizePx()
                if (screenW != lastKnownScreenW || screenH != lastKnownScreenH) {
                    handleDisplayGeometryChanged(force = true)
                    return@collect
                }
                if (!isEditingZoneTouch) {
                    val effectiveShowFrames = data.showZoneFramesOnScreen || data.isZoneEditMode
                    val sig = buildZonesRenderSignature(
                        zones = data.zones,
                        showFrames = effectiveShowFrames,
                        editMode = data.isZoneEditMode,
                        screenW = screenW,
                        screenH = screenH
                    )
                    if (sig != lastRenderedZonesSignature) {
                        lastRenderedZonesSignature = sig
                        renderZoneBoundaries(data.zones, effectiveShowFrames, data.isZoneEditMode)
                    }
                }
                renderEditDonePill(data.isZoneEditMode)
                renderPhoneSubtitleBox(data)
                if (isPanelOpen) {
                    refreshQuickPanel(data)
                }
            }
        }
    }

    private fun buildZonesRenderSignature(
        zones: List<ZoneConfig>,
        showFrames: Boolean,
        editMode: Boolean,
        screenW: Int,
        screenH: Int
    ): String {
        if (!showFrames) return "hidden"
        return buildString {
            append(screenW).append('x').append(screenH).append('|')
            append(editMode).append('|')
            zones.forEach { z ->
                append(z.id).append(':')
                    .append(z.isActive).append(':')
                    .append((z.xPercent * 1000).toInt()).append(',')
                    .append((z.yPercent * 1000).toInt()).append(',')
                    .append((z.widthPercent * 1000).toInt()).append(',')
                    .append((z.heightPercent * 1000).toInt()).append(';')
            }
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun attachFloatingBubble() {
        val wm = windowManager ?: return
        val dp = resources.displayMetrics.density
        val sizePx = (40 * dp).toInt()
        val edgeMarginPx = (8 * dp).toInt()
        val (initW, initH) = resolveFullScreenSizePx()
        val initTopSafe = safeTopMarginPx(initW, initH)
        val initMaxY = (initH - sizePx - (18 * dp).toInt()).coerceAtLeast(initTopSafe)

        val container = FrameLayout(this).apply {
            alpha = 0.86f
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor("#CC0D1322"))
                setStroke((1.3f * dp).toInt().coerceAtLeast(1), Color.parseColor("#8800E5FF"))
            }
            contentDescription = "دکمه شناور XboxSub"
        }

        val logoView = ImageView(this).apply {
            setImageResource(R.drawable.app_logo)
            scaleType = ImageView.ScaleType.CENTER_CROP
            clipToOutline = true
            outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(view: View, outline: Outline) {
                    outline.setOval(0, 0, view.width, view.height)
                }
            }
        }
        val logoMargin = (5 * dp).toInt()
        container.addView(
            logoView,
            FrameLayout.LayoutParams(sizePx - logoMargin * 2, sizePx - logoMargin * 2).apply {
                gravity = Gravity.CENTER
            }
        )

        val statusDot = View(this).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor("#00E5FF"))
                setStroke((1 * dp).toInt().coerceAtLeast(1), Color.parseColor("#FF0A0E17"))
            }
        }
        val dotSize = (9 * dp).toInt()
        container.addView(
            statusDot,
            FrameLayout.LayoutParams(dotSize, dotSize).apply {
                gravity = Gravity.BOTTOM or Gravity.END
                bottomMargin = (2 * dp).toInt()
                marginEnd = (2 * dp).toInt()
            }
        )

        val params = WindowManager.LayoutParams(
            sizePx,
            sizePx,
            overlayType(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            applyCutoutMode(this)
            gravity = Gravity.TOP or Gravity.START
            x = (initW - sizePx - edgeMarginPx).coerceAtLeast(0)
            y = (initH * 0.28f).toInt().coerceIn(initTopSafe, initMaxY)
        }

        var downX = 0f
        var downY = 0f
        var startX = 0
        var startY = 0
        var dragged = false

        container.setOnTouchListener { v, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    activeBubbleAnimator?.cancel()
                    autoDockJob?.cancel()
                    if (isBubbleTucked) {
                        unTuckBubble(sizePx, edgeMarginPx)
                    }
                    v.animate().cancel()
                    v.alpha = 0.98f
                    v.scaleX = 1.0f
                    v.scaleY = 1.0f
                    downX = event.rawX
                    downY = event.rawY
                    startX = params.x
                    startY = params.y
                    dragged = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - downX).toInt()
                    val dy = (event.rawY - downY).toInt()
                    if (kotlin.math.abs(dx) > 6 || kotlin.math.abs(dy) > 6) {
                        dragged = true
                        val (screenW, screenH) = resolveFullScreenSizePx()
                        val topSafe = safeTopMarginPx(screenW, screenH)
                        val curMaxY = (screenH - sizePx - (16 * dp).toInt()).coerceAtLeast(topSafe)
                        params.x = (startX + dx).coerceIn(0, (screenW - sizePx).coerceAtLeast(0))
                        params.y = (startY + dy).coerceIn(topSafe, curMaxY)
                        runCatching { wm.updateViewLayout(v, params) }
                    }
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (!dragged) {
                        if (isBubbleTucked) {
                            unTuckBubble(sizePx, edgeMarginPx)
                        }
                        toggleQuickPanel()
                        if (!isPanelOpen) {
                            scheduleAutoEdgeTuck(sizePx, edgeMarginPx)
                        }
                    } else {
                        val (screenW, _) = resolveFullScreenSizePx()
                        bubbleDockedRight = (params.x + sizePx / 2) >= screenW / 2
                        val targetX = if (bubbleDockedRight) {
                            (screenW - sizePx - edgeMarginPx).coerceAtLeast(0)
                        } else {
                            edgeMarginPx
                        }
                        animateBubbleX(targetX) {
                            scheduleAutoEdgeTuck(sizePx, edgeMarginPx, immediate = true)
                        }
                    }
                    true
                }
                else -> false
            }
        }

        bubbleParams = params
        bubbleView = container
        bubbleStatusDot = statusDot
        try {
            wm.addView(container, params)
            scheduleAutoEdgeTuck(sizePx, edgeMarginPx)
        } catch (t: Throwable) {
            com.example.engine.CrashLogManager.recordNonFatal(this, "OverlayAddBubble", t)
            bubbleView = null
            bubbleStatusDot = null
            OverlayBridge.setRunning(false)
            stopSelf()
        }
    }

    private fun updateBubbleStatusIndicator(data: OverlayUiPayload) {
        val dot = bubbleStatusDot ?: return
        val dp = resources.displayMetrics.density
        val dotColor = when {
            data.isZoneEditMode -> Color.parseColor("#FFB300")
            data.isScreenCapturing || data.isLiveOcrRunning -> Color.parseColor("#00D26A")
            else -> Color.parseColor("#00E5FF")
        }
        dot.background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(dotColor)
            setStroke((1 * dp).toInt().coerceAtLeast(1), Color.parseColor("#FF0A0E17"))
        }
    }

    private fun scheduleAutoEdgeTuck(sizePx: Int, edgeMarginPx: Int, immediate: Boolean = false) {
        autoDockJob?.cancel()
        if (isPanelOpen) return
        autoDockJob = serviceScope.launch {
            delay(if (immediate) 420L else 1600L)
            if (isPanelOpen) return@launch
            val view = bubbleView ?: return@launch
            val dp = resources.displayMetrics.density
            val (screenW, _) = resolveFullScreenSizePx()
            val peekPx = (14 * dp).toInt()
            val tuckedX = if (bubbleDockedRight) {
                screenW - peekPx
            } else {
                -(sizePx - peekPx)
            }
            isBubbleTucked = true
            animateBubbleX(tuckedX)
            view.animate()
                .alpha(0.36f)
                .scaleX(0.92f)
                .scaleY(0.92f)
                .setDuration(240L)
                .start()
        }
    }

    private fun unTuckBubble(sizePx: Int, edgeMarginPx: Int) {
        val view = bubbleView ?: return
        val (screenW, _) = resolveFullScreenSizePx()
        val visibleX = if (bubbleDockedRight) {
            (screenW - sizePx - edgeMarginPx).coerceAtLeast(0)
        } else {
            edgeMarginPx
        }
        isBubbleTucked = false
        animateBubbleX(visibleX)
        view.animate()
            .alpha(0.96f)
            .scaleX(1.0f)
            .scaleY(1.0f)
            .setDuration(180L)
            .start()
    }

    private fun animateBubbleX(targetX: Int, onEnd: (() -> Unit)? = null) {
        val wm = windowManager ?: return
        val view = bubbleView ?: return
        val params = bubbleParams ?: return
        val startX = params.x
        if (startX == targetX) {
            onEnd?.invoke()
            return
        }
        activeBubbleAnimator?.cancel()
        activeBubbleAnimator = ValueAnimator.ofInt(startX, targetX).apply {
            duration = 220L
            interpolator = DecelerateInterpolator()
            addUpdateListener { anim ->
                params.x = anim.animatedValue as Int
                runCatching { wm.updateViewLayout(view, params) }
            }
            if (onEnd != null) {
                addListener(object : android.animation.AnimatorListenerAdapter() {
                    override fun onAnimationEnd(animation: android.animation.Animator) {
                        onEnd()
                    }
                })
            }
            start()
        }
    }

    private fun computeQuickPanelBounds(screenW: Int, screenH: Int, dp: Float): Pair<Int, Int> {
        val targetW = (280 * dp).toInt().coerceAtMost((screenW * 0.88f).toInt())
        val maxH = (screenH * 0.84f).toInt().coerceAtLeast((220 * dp).toInt())
        val isLandscape = screenW > screenH
        val panelH = if (isLandscape) maxH else WindowManager.LayoutParams.WRAP_CONTENT
        return targetW to panelH
    }

    private fun toggleQuickPanel() {
        val wm = windowManager ?: return
        val dp = resources.displayMetrics.density
        val sizePx = (40 * dp).toInt()
        val edgeMarginPx = (8 * dp).toInt()

        if (isPanelOpen) {
            quickPanelScrollView?.let { runCatching { wm.removeView(it) } }
            quickPanelScrollView = null
            quickPanelContent = null
            quickPanelParams = null
            isPanelOpen = false
            scheduleAutoEdgeTuck(sizePx, edgeMarginPx)
            return
        }

        autoDockJob?.cancel()
        isPanelOpen = true
        val data = OverlayBridge.payload.value
        val (screenW, screenH) = resolveFullScreenSizePx()
        val (panelW, panelH) = computeQuickPanelBounds(screenW, screenH, dp)

        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((14 * dp).toInt(), (12 * dp).toInt(), (14 * dp).toInt(), (12 * dp).toInt())
        }

        val scrollContainer = ScrollView(this).apply {
            isFillViewport = false
            isVerticalScrollBarEnabled = true
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#EE101622"))
                cornerRadius = 16 * dp
                setStroke((1.5f * dp).toInt(), Color.parseColor("#00D26A"))
            }
            addView(
                content,
                FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.WRAP_CONTENT
                )
            )
        }

        val params = WindowManager.LayoutParams(
            panelW,
            panelH,
            overlayType(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.CENTER
        }

        quickPanelScrollView = scrollContainer
        quickPanelContent = content
        quickPanelParams = params
        try {
            wm.addView(scrollContainer, params)
            refreshQuickPanel(data)
        } catch (t: Throwable) {
            com.example.engine.CrashLogManager.recordNonFatal(this, "OverlayAddPanel", t)
            quickPanelScrollView = null
            quickPanelContent = null
            isPanelOpen = false
        }
    }

    private fun refreshQuickPanel(data: OverlayUiPayload) {
        val container = quickPanelContent ?: return
        container.removeAllViews()
        val dp = resources.displayMetrics.density

        val headerRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, (4 * dp).toInt())
        }
        val header = TextView(this).apply {
            text = "کنترل سریع XboxSub"
            setTextColor(Color.parseColor("#00D26A"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            typeface = Typeface.DEFAULT_BOLD
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val closeHint = TextView(this).apply {
            text = "بستن ✕"
            setTextColor(Color.parseColor("#94A3B8"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setPadding((8 * dp).toInt(), (4 * dp).toInt(), (4 * dp).toInt(), (4 * dp).toInt())
            setOnClickListener { toggleQuickPanel() }
        }
        headerRow.addView(header)
        headerRow.addView(closeHint)
        container.addView(headerRow)

        val captureBadge = TextView(this).apply {
            text = when {
                data.isZoneEditMode -> "● حالت جابجایی و تغییر اندازه کادرها فعال است"
                data.isScreenCapturing && data.isLiveOcrRunning -> "● ترجمه زنده صفحه و صدا در پس‌زمینه فعال است"
                data.isScreenCapturing -> "● ضبط صفحه وصل است (ترجمه موقتاً متوقف)"
                data.isLiveOcrRunning -> "● اسکن زنده دوربین فعال است"
                else -> "○ ضبط صفحه هنوز شروع نشده است"
            }
            setTextColor(
                when {
                    data.isZoneEditMode -> Color.parseColor("#FFB300")
                    data.isScreenCapturing && data.isLiveOcrRunning -> Color.parseColor("#6EE7B7")
                    else -> Color.parseColor("#FCD34D")
                }
            )
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setPadding(0, 0, 0, (8 * dp).toInt())
        }
        container.addView(captureBadge)

        if (!data.isScreenCapturing) {
            val openAppBtn = Button(this).apply {
                text = "شروع ضبط صفحه در برنامه"
                setTextColor(Color.parseColor("#080B10"))
                setBackgroundColor(Color.parseColor("#00D26A"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                setOnClickListener {
                    toggleQuickPanel()
                    val launchIntent = packageManager.getLaunchIntentForPackage(packageName)?.apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                        putExtra("xboxsub_request_screen_capture", true)
                    }
                    if (launchIntent != null) startActivity(launchIntent)
                }
            }
            container.addView(
                openAppBtn,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = (8 * dp).toInt() }
            )
        } else {
            val scanToggleBtn = Button(this).apply {
                text = if (data.isLiveOcrRunning) "مکث موقت ترجمه صفحه" else "ادامه ترجمه صفحه"
                setTextColor(Color.WHITE)
                setBackgroundColor(if (data.isLiveOcrRunning) Color.parseColor("#1D4ED8") else Color.parseColor("#00A859"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                setOnClickListener {
                    OverlayBridge.onToggleLiveScan?.invoke()
                }
            }
            container.addView(
                scanToggleBtn,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = (8 * dp).toInt() }
            )
        }

        val editZonesBtn = Button(this).apply {
            text = if (data.isZoneEditMode) "قفل کردن کادرها (تایید)" else "جابجایی و تغییر اندازه کادرها"
            setTextColor(Color.BLACK)
            setBackgroundColor(if (data.isZoneEditMode) Color.parseColor("#00E5FF") else Color.parseColor("#FFB300"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setOnClickListener {
                val nextEdit = !OverlayBridge.payload.value.isZoneEditMode
                OverlayBridge.updatePayload {
                    it.copy(
                        isZoneEditMode = nextEdit,
                        showZoneFramesOnScreen = nextEdit || it.isScreenCapturing
                    )
                }
                if (nextEdit) {
                    toggleQuickPanel()
                }
            }
        }
        container.addView(
            editZonesBtn,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = (8 * dp).toInt() }
        )

        // XSUB Strict Offline Mode Switch & Game Chip Switcher
        val xsubCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((10 * dp).toInt(), (8 * dp).toInt(), (10 * dp).toInt(), (8 * dp).toInt())
            background = GradientDrawable().apply {
                setColor(if (data.isXsubModeEnabled) Color.parseColor("#112D24") else Color.parseColor("#162033"))
                cornerRadius = 12 * dp
                setStroke(
                    (1.2f * dp).toInt().coerceAtLeast(1),
                    if (data.isXsubModeEnabled) Color.parseColor("#00D26A") else Color.parseColor("#334155")
                )
            }
        }
        @SuppressLint("UseSwitchCompatOrMaterialCode")
        val xsubSw = Switch(this).apply {
            text = "حالت آفلاین XSUB (مترجم خاموش)"
            isChecked = data.isXsubModeEnabled
            setTextColor(if (data.isXsubModeEnabled) Color.parseColor("#6EE7B7") else Color.parseColor("#E2E8F0"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.2f)
            typeface = Typeface.DEFAULT_BOLD
            minimumHeight = (48 * dp).toInt()
            setOnCheckedChangeListener { _, checked ->
                OverlayBridge.onToggleXsubMode?.invoke(checked)
            }
        }
        xsubCard.addView(xsubSw)

        val xsubStatus = TextView(this).apply {
            val activeDoc = data.xsubDocuments.firstOrNull { it.gameId == data.activeXsubGameId }
            text = when {
                data.isXsubModeEnabled && activeDoc != null ->
                    "● آفلاین XSUB فعال • مترجم خاموش • ${activeDoc.gameName} (${activeDoc.cueCount} خط)"
                data.isXsubModeEnabled ->
                    "● آفلاین XSUB فعال • مترجم خاموش (هیچ فایلی انتخاب نشده)"
                data.xsubDocuments.isNotEmpty() ->
                    "○ مترجم زنده فعال • ${data.xsubDocuments.size} فایل XSUB آماده است"
                else ->
                    "○ هنوز فایل XSUB یا TSV در کتابخانه نیست"
            }
            setTextColor(if (data.isXsubModeEnabled) Color.parseColor("#6EE7B7") else Color.parseColor("#94A3B8"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            setPadding(0, 0, 0, if (data.xsubDocuments.isNotEmpty()) (6 * dp).toInt() else 0)
        }
        xsubCard.addView(xsubStatus)

        if (data.xsubDocuments.isNotEmpty()) {
            val xsubScroll = android.widget.HorizontalScrollView(this).apply {
                isHorizontalScrollBarEnabled = false
            }
            val xsubRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
            }
            data.xsubDocuments.forEach { doc ->
                val selected = data.activeXsubGameId == doc.gameId && data.isXsubModeEnabled
                val chip = TextView(this).apply {
                    text = if (selected) "✓ ${doc.gameName}" else doc.gameName
                    setTextColor(if (selected) Color.BLACK else Color.WHITE)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                    typeface = if (selected) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
                    gravity = Gravity.CENTER
                    minHeight = (40 * dp).toInt()
                    setPadding((10 * dp).toInt(), (6 * dp).toInt(), (10 * dp).toInt(), (6 * dp).toInt())
                    background = GradientDrawable().apply {
                        setColor(if (selected) Color.parseColor("#00D26A") else Color.parseColor("#243047"))
                        cornerRadius = 18 * dp
                        setStroke(
                            (1 * dp).toInt().coerceAtLeast(1),
                            if (selected) Color.WHITE else Color.parseColor("#475569")
                        )
                    }
                    setOnClickListener {
                        OverlayBridge.onSelectXsubGame?.invoke(doc.gameId)
                    }
                }
                xsubRow.addView(
                    chip,
                    LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { marginEnd = (6 * dp).toInt() }
                )
            }
            xsubScroll.addView(xsubRow)
            xsubCard.addView(xsubScroll)
        }
        container.addView(
            xsubCard,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = (8 * dp).toInt() }
        )

        // Game Profiles Section (switches Phone OCR zones + TV overlay boxes together)
        if (data.gameProfiles.isNotEmpty()) {
            val profileTitle = TextView(this).apply {
                text = "پروفایل بازی (کادرهای گوشی + تلویزیون):"
                setTextColor(Color.parseColor("#00E5FF"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                typeface = Typeface.DEFAULT_BOLD
                setPadding(0, (2 * dp).toInt(), 0, (4 * dp).toInt())
            }
            container.addView(profileTitle)

            val profileScroll = android.widget.HorizontalScrollView(this).apply {
                isHorizontalScrollBarEnabled = false
            }
            val profileRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
            }
            data.gameProfiles.forEach { profile ->
                val isSelected = profile.id == data.activeGameProfileId
                val chip = TextView(this).apply {
                    text = if (isSelected) "✓ ${profile.name}" else profile.name
                    setTextColor(if (isSelected) Color.BLACK else Color.WHITE)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                    typeface = if (isSelected) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
                    setPadding((10 * dp).toInt(), (6 * dp).toInt(), (10 * dp).toInt(), (6 * dp).toInt())
                    background = GradientDrawable().apply {
                        setColor(if (isSelected) Color.parseColor("#00E5FF") else Color.parseColor("#243047"))
                        cornerRadius = 18 * dp
                        setStroke(
                            (1 * dp).toInt().coerceAtLeast(1),
                            if (isSelected) Color.WHITE else Color.parseColor("#475569")
                        )
                    }
                    setOnClickListener {
                        OverlayBridge.onSelectGameProfile?.invoke(profile.id)
                    }
                }
                profileRow.addView(
                    chip,
                    LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { marginEnd = (6 * dp).toInt() }
                )
            }
            profileScroll.addView(profileRow)
            container.addView(
                profileScroll,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = (6 * dp).toInt() }
            )

            val saveProfileBtn = Button(this).apply {
                text = "ذخیره کادرهای فعلی به‌عنوان پروفایل جدید +"
                setTextColor(Color.parseColor("#E2E8F0"))
                setBackgroundColor(Color.parseColor("#1E293B"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                setOnClickListener {
                    OverlayBridge.onSaveCurrentProfileQuick?.invoke()
                }
            }
            container.addView(
                saveProfileBtn,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = (8 * dp).toInt() }
            )
        }

        data.zones.forEach { z ->
            @SuppressLint("UseSwitchCompatOrMaterialCode")
            val sw = Switch(this).apply {
                text = "کادر ${z.group.titleFa}"
                isChecked = z.isActive
                setTextColor(Color.WHITE)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                setOnCheckedChangeListener { _, checked ->
                    OverlayBridge.onToggleZone?.invoke(z.id, checked)
                }
            }
            container.addView(sw)
        }

        @SuppressLint("UseSwitchCompatOrMaterialCode")
        val phoneSw = Switch(this).apply {
            text = "نمایش زیرنویس روی گوشی"
            isChecked = data.settings.showTranslationOnPhone
            setTextColor(Color.parseColor("#00E5FF"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setOnCheckedChangeListener { _, checked ->
                OverlayBridge.onTogglePhoneBox?.invoke(checked)
            }
        }
        container.addView(phoneSw)

        @SuppressLint("UseSwitchCompatOrMaterialCode")
        val ttsSw = Switch(this).apply {
            text = "خواندن صوتی زیرنویس"
            isChecked = data.settings.ttsEnabled
            setTextColor(Color.parseColor("#FFD600"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setOnCheckedChangeListener { _, checked ->
                OverlayBridge.onToggleTts?.invoke(checked)
            }
        }
        container.addView(ttsSw)

        val stopBtn = Button(this).apply {
            text = "پایان کار و بستن همه"
            setTextColor(Color.WHITE)
            setBackgroundColor(Color.parseColor("#DC2626"))
            setOnClickListener {
                OverlayBridge.onStopAllRequested?.invoke()
                stopSelf()
            }
        }
        container.addView(
            stopBtn,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = (10 * dp).toInt() }
        )
    }

    private fun renderEditDonePill(editMode: Boolean) {
        val wm = windowManager ?: return
        if (!editMode) {
            editDonePillView?.let { runCatching { wm.removeView(it) } }
            editDonePillView = null
            return
        }
        if (editDonePillView != null) return

        val dp = resources.displayMetrics.density
        val pill = TextView(this).apply {
            text = "تأیید و قفل کادرها ✓"
            setTextColor(Color.BLACK)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding((16 * dp).toInt(), (9 * dp).toInt(), (16 * dp).toInt(), (9 * dp).toInt())
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#00D26A"))
                cornerRadius = 24 * dp
                setStroke((1.5f * dp).toInt(), Color.WHITE)
            }
            setOnClickListener {
                OverlayBridge.updatePayload { it.copy(isZoneEditMode = false) }
            }
        }
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            overlayType(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            y = (22 * dp).toInt()
        }
        editDonePillView = pill
        runCatching { wm.addView(pill, params) }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun attachPhoneSubtitleBox() {
        val wm = windowManager ?: return
        val dp = resources.displayMetrics.density

        val textView = TextView(this).apply {
            gravity = Gravity.CENTER
            textDirection = View.TEXT_DIRECTION_ANY_RTL
            setTextColor(Color.parseColor("#FFD600"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            visibility = View.GONE
        }

        val frame = FrameLayout(this).apply {
            setPadding((14 * dp).toInt(), (8 * dp).toInt(), (14 * dp).toInt(), (8 * dp).toInt())
            visibility = View.GONE
            addView(textView)
        }

        val (initW, initH) = resolveFullScreenSizePx()
        val isLandscape = initW > initH
        val initTopSafe = safeTopMarginPx(initW, initH)
        val initMaxBoxY = (initH * 0.85f).toInt().coerceAtLeast(initTopSafe)
        val boxWidthPx = (initW * if (isLandscape) 0.64f else 0.86f).toInt()
        val params = WindowManager.LayoutParams(
            boxWidthPx,
            WindowManager.LayoutParams.WRAP_CONTENT,
            overlayType(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            applyCutoutMode(this)
            gravity = Gravity.TOP or Gravity.START
            x = ((initW - boxWidthPx) / 2).coerceAtLeast(0)
            y = (initH * 0.56f).toInt().coerceIn(initTopSafe, initMaxBoxY)
        }

        var downX = 0f
        var downY = 0f
        var startX = 0
        var startY = 0
        frame.setOnTouchListener { v, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = event.rawX
                    downY = event.rawY
                    startX = params.x
                    startY = params.y
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    hasUserDraggedPhoneBox = true
                    val (screenW, screenH) = resolveFullScreenSizePx()
                    val topSafe = safeTopMarginPx(screenW, screenH)
                    val curBoxW = params.width.coerceAtLeast(100)
                    val curBoxH = v.height.takeIf { it > 0 } ?: (64 * dp).toInt()
                    val curMaxX = (screenW - curBoxW).coerceAtLeast(0)
                    val curMaxY = (screenH - curBoxH - (8 * dp).toInt()).coerceAtLeast(topSafe)
                    params.x = (startX + (event.rawX - downX)).toInt().coerceIn(0, curMaxX)
                    params.y = (startY + (event.rawY - downY)).toInt().coerceIn(topSafe, curMaxY)
                    runCatching { wm.updateViewLayout(v, params) }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    val (screenW, screenH) = resolveFullScreenSizePx()
                    OverlayBridge.onPhoneBoxMoved?.invoke(
                        (params.x.toFloat() / screenW.coerceAtLeast(1)).coerceIn(0f, 0.8f),
                        (params.y.toFloat() / screenH.coerceAtLeast(1)).coerceIn(0f, 0.88f)
                    )
                    true
                }
                else -> false
            }
        }

        phoneSubText = textView
        phoneSubView = frame
        phoneSubParams = params
        try {
            wm.addView(frame, params)
        } catch (t: Throwable) {
            com.example.engine.CrashLogManager.recordNonFatal(this, "OverlayAddSubBox", t)
            phoneSubText = null
            phoneSubView = null
        }
    }

    private fun renderPhoneSubtitleBox(data: OverlayUiPayload) {
        val frame = phoneSubView ?: return
        val tv = phoneSubText ?: return
        val wm = windowManager ?: return
        val s = data.settings

        val combined = data.activeTexts.entries
            .filter { (grp, txt) ->
                val z = data.zones.firstOrNull { it.group == grp }
                txt.isNotBlank() && z?.isActive == true
            }
            .joinToString("\n") { (grp, txt) ->
                if (grp == ZoneGroup.SUBTITLE) txt else "${grp.titleFa}: $txt"
            }

        if (!s.showTranslationOnPhone || combined.isBlank()) {
            frame.visibility = View.GONE
            tv.visibility = View.GONE
            return
        }

        val dp = resources.displayMetrics.density
        val alphaByte = (s.phoneBoxBgOpacity.coerceIn(0f, 1f) * 255).toInt()
        val rgbBg = (s.phoneBoxBgColorHex.toInt() and 0x00FFFFFF) or (alphaByte shl 24)

        val bgTag = "$rgbBg:${s.phoneBoxFont.id}:${s.phoneBoxFontSizeSp}:${s.phoneBoxTextColorHex}"
        val styleChanged = frame.tag != bgTag
        if (styleChanged) {
            frame.tag = bgTag
            frame.background = GradientDrawable().apply {
                setColor(rgbBg)
                cornerRadius = 12 * dp
                setStroke((1 * dp).toInt(), Color.parseColor("#5500D26A"))
            }
            tv.setTextColor(s.phoneBoxTextColorHex.toInt())
            tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, s.phoneBoxFontSizeSp.coerceIn(12f, 34f))
            tv.typeface = resolveTypeface(s.phoneBoxFont)
        }
        val formatted = SpeakerColorFormatter.formatSpannable(combined, s.phoneBoxTextColorHex.toInt())
        if (styleChanged || tv.text?.toString() != formatted.toString()) {
            val isRtl = formatted.any { ch ->
                ch in '\u0600'..'\u06FF' || ch in '\uFB50'..'\uFDFF' || ch in '\uFE70'..'\uFEFF'
            }
            tv.textDirection = if (isRtl) View.TEXT_DIRECTION_RTL else View.TEXT_DIRECTION_LTR
            tv.layoutDirection = if (isRtl) View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR
            tv.text = formatted
        }
        tv.visibility = View.VISIBLE
        frame.visibility = View.VISIBLE

        phoneSubParams?.let { params ->
            val (screenW, screenH) = resolveFullScreenSizePx()
            val isLandscape = screenW > screenH
            val targetWidth = (screenW * if (isLandscape) 0.64f else 0.86f).toInt()
            params.width = targetWidth

            if (!hasUserDraggedPhoneBox) {
                val topSafePx = safeTopMarginPx(screenW, screenH)
                val estBoxH = (frame.height.takeIf { it > 0 } ?: (72 * dp).toInt())
                val maxBoxY = (screenH - estBoxH - (12 * dp).toInt()).coerceAtLeast(topSafePx)
                var desiredY = (screenH * s.phoneBoxYPercent.coerceIn(0.05f, 0.85f)).toInt()
                    .coerceIn(topSafePx, maxBoxY)

                // Keep phone subtitle box from overlapping OCR zones during screen capture so OCR never reads its own Persian subtitle!
                if (data.isScreenCapturing) {
                    val activeZones = data.zones.filter { it.isActive }
                    val overlaps = activeZones.any { z ->
                        val zTop = (z.yPercent * screenH).toInt()
                        val zBottom = ((z.yPercent + z.heightPercent) * screenH).toInt()
                        desiredY < zBottom && (desiredY + estBoxH) > zTop
                    }
                    if (overlaps) {
                        val highestTop = activeZones.minOfOrNull { (it.yPercent * screenH).toInt() } ?: desiredY
                        val lowestBottom = activeZones.maxOfOrNull { ((it.yPercent + it.heightPercent) * screenH).toInt() } ?: desiredY
                        val gapPx = (10 * dp).toInt()
                        val aboveCandidate = highestTop - estBoxH - gapPx
                        desiredY = if (aboveCandidate >= topSafePx) {
                            aboveCandidate
                        } else {
                            (lowestBottom + gapPx).coerceIn(topSafePx, maxBoxY)
                        }
                    }
                }
                val maxBoxX = (screenW - targetWidth).coerceAtLeast(0)
                params.x = if (isLandscape) {
                    ((screenW - targetWidth) / 2).coerceIn(0, maxBoxX)
                } else {
                    (screenW * s.phoneBoxXPercent.coerceIn(0f, 0.6f)).toInt().coerceIn(0, maxBoxX)
                }
                params.y = desiredY
            }
            val layoutSig = "${params.x}:${params.y}:${params.width}:$screenW:$screenH"
            if (layoutSig != lastAppliedPhoneSubLayoutSig) {
                lastAppliedPhoneSubLayoutSig = layoutSig
                try {
                    wm.updateViewLayout(frame, params)
                } catch (_: Exception) {
                }
            }
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun renderZoneBoundaries(zones: List<ZoneConfig>, showFrames: Boolean, editMode: Boolean) {
        val wm = windowManager ?: return
        zoneBoundaryViews.values.forEach {
            try {
                wm.removeView(it)
            } catch (_: Exception) {
            }
        }
        zoneBoundaryViews.clear()
        if (!showFrames) return

        val (screenW, screenH) = resolveFullScreenSizePx()
        val dp = resources.displayMetrics.density
        val minW = (64 * dp).toInt()
        val minH = (42 * dp).toInt()

        zones.filter { it.isActive }.forEach { zone ->
            val baseColor = zone.group.defaultColorHex.toInt()
            val translucentFill = if (editMode) (0x28 shl 24) or (baseColor and 0x00FFFFFF) else Color.TRANSPARENT
            val strokeAlpha = if (editMode) 0xEE else 0x88
            val translucentStroke = (strokeAlpha shl 24) or (baseColor and 0x00FFFFFF)

            val boxW = (zone.widthPercent * screenW).toInt().coerceIn(minW, screenW)
            val boxH = (zone.heightPercent * screenH).toInt().coerceIn(minH, screenH)
            val maxX = (screenW - boxW).coerceAtLeast(0)
            val maxY = (screenH - boxH).coerceAtLeast(0)

            val border = FrameLayout(this).apply {
                background = GradientDrawable().apply {
                    setColor(translucentFill)
                    cornerRadius = 8 * dp
                    setStroke(((if (editMode) 2.4f else 1.5f) * dp).toInt().coerceAtLeast(1), translucentStroke)
                }
            }

            // FLAG_LAYOUT_IN_SCREEN ensures 1:1 coordinate parity with ScreenCaptureService in BOTH Portrait & Landscape!
            val baseFlags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
            val flags = if (editMode) {
                baseFlags
            } else {
                baseFlags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
            }

            val params = WindowManager.LayoutParams(
                boxW,
                boxH,
                overlayType(),
                flags,
                PixelFormat.TRANSLUCENT
            ).apply {
                applyCutoutMode(this)
                gravity = Gravity.TOP or Gravity.START
                x = (zone.xPercent * screenW).toInt().coerceIn(0, maxX)
                y = (zone.yPercent * screenH).toInt().coerceIn(0, maxY)
            }

            if (editMode) {
                val badge = TextView(this).apply {
                    text = "✥ ${zone.group.titleFa}"
                    setTextColor(Color.BLACK)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                    typeface = Typeface.DEFAULT_BOLD
                    setPadding((8 * dp).toInt(), (3 * dp).toInt(), (8 * dp).toInt(), (3 * dp).toInt())
                    background = GradientDrawable().apply {
                        setColor(baseColor)
                        cornerRadii = floatArrayOf(8 * dp, 8 * dp, 0f, 0f, 8 * dp, 8 * dp, 0f, 0f)
                    }
                }
                border.addView(
                    badge,
                    FrameLayout.LayoutParams(
                        FrameLayout.LayoutParams.WRAP_CONTENT,
                        FrameLayout.LayoutParams.WRAP_CONTENT
                    ).apply { gravity = Gravity.TOP or Gravity.START }
                )

                val resizeHandleSize = (42 * dp).toInt()
                val resizeHandle = TextView(this).apply {
                    text = "↘"
                    gravity = Gravity.CENTER
                    setTextColor(Color.BLACK)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                    typeface = Typeface.DEFAULT_BOLD
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.OVAL
                        setColor(baseColor)
                        setStroke((1.5f * dp).toInt(), Color.WHITE)
                    }
                }
                border.addView(
                    resizeHandle,
                    FrameLayout.LayoutParams(resizeHandleSize, resizeHandleSize).apply {
                        gravity = Gravity.BOTTOM or Gravity.END
                        bottomMargin = (2 * dp).toInt()
                        marginEnd = (2 * dp).toInt()
                    }
                )

                var moveDownX = 0f
                var moveDownY = 0f
                var moveStartX = 0
                var moveStartY = 0
                border.setOnTouchListener { v, event ->
                    val (liveW, liveH) = resolveFullScreenSizePx()
                    when (event.actionMasked) {
                        MotionEvent.ACTION_DOWN -> {
                            isEditingZoneTouch = true
                            moveDownX = event.rawX
                            moveDownY = event.rawY
                            moveStartX = params.x
                            moveStartY = params.y
                            true
                        }
                        MotionEvent.ACTION_MOVE -> {
                            val curMaxX = (liveW - params.width).coerceAtLeast(0)
                            val curMaxY = (liveH - params.height).coerceAtLeast(0)
                            params.x = (moveStartX + (event.rawX - moveDownX)).toInt().coerceIn(0, curMaxX)
                            params.y = (moveStartY + (event.rawY - moveDownY)).toInt().coerceIn(0, curMaxY)
                            runCatching { wm.updateViewLayout(v, params) }
                            true
                        }
                        MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                            isEditingZoneTouch = false
                            persistOverlayZoneGeometry(zone.id, params, liveW, liveH)
                            true
                        }
                        else -> false
                    }
                }

                var resDownX = 0f
                var resDownY = 0f
                var resStartW = 0
                var resStartH = 0
                resizeHandle.setOnTouchListener { _, event ->
                    val (liveW, liveH) = resolveFullScreenSizePx()
                    when (event.actionMasked) {
                        MotionEvent.ACTION_DOWN -> {
                            isEditingZoneTouch = true
                            resDownX = event.rawX
                            resDownY = event.rawY
                            resStartW = params.width
                            resStartH = params.height
                            true
                        }
                        MotionEvent.ACTION_MOVE -> {
                            val maxAvailW = (liveW - params.x).coerceAtLeast(minW)
                            val maxAvailH = (liveH - params.y).coerceAtLeast(minH)
                            params.width = (resStartW + (event.rawX - resDownX)).toInt().coerceIn(minW, maxAvailW)
                            params.height = (resStartH + (event.rawY - resDownY)).toInt().coerceIn(minH, maxAvailH)
                            runCatching { wm.updateViewLayout(border, params) }
                            true
                        }
                        MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                            isEditingZoneTouch = false
                            persistOverlayZoneGeometry(zone.id, params, liveW, liveH)
                            true
                        }
                        else -> false
                    }
                }
            }

            try {
                wm.addView(border, params)
                zoneBoundaryViews[zone.id] = border
            } catch (t: Throwable) {
                com.example.engine.CrashLogManager.recordNonFatal(this, "OverlayAddZone", t)
            }
        }
    }

    private fun persistOverlayZoneGeometry(
        zoneId: Int,
        params: WindowManager.LayoutParams,
        screenW: Int,
        screenH: Int
    ) {
        val (xPct, yPct, wPct, hPct) = computeNormalizedZoneGeometry(
            xPx = params.x,
            yPx = params.y,
            widthPx = params.width,
            heightPx = params.height,
            screenWidthPx = screenW,
            screenHeightPx = screenH
        )
        OverlayBridge.onZoneGeometryChanged?.invoke(zoneId, xPct, yPct, wPct, hPct)
    }

    private fun applyCutoutMode(params: WindowManager.LayoutParams) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            params.layoutInDisplayCutoutMode =
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
    }

    private fun resolveTypeface(choice: AppFontChoice): Typeface {
        cachedTypefaces[choice]?.let { return it }
        val resolved = when (choice) {
            AppFontChoice.VAZIRMATN -> runCatching { ResourcesCompat.getFont(this, R.font.vazirmatn) }.getOrNull() ?: Typeface.DEFAULT
            AppFontChoice.SPACE_GROTESK -> runCatching { ResourcesCompat.getFont(this, R.font.space_grotesk) }.getOrNull() ?: Typeface.DEFAULT
            AppFontChoice.JETBRAINS_MONO -> runCatching { ResourcesCompat.getFont(this, R.font.jetbrains_mono) }.getOrNull() ?: Typeface.MONOSPACE
            AppFontChoice.SYSTEM -> Typeface.DEFAULT
        }
        cachedTypefaces[choice] = resolved
        return resolved
    }

    private fun safeTopMarginPx(screenW: Int, screenH: Int): Int {
        // In landscape fullscreen games, top status bar is usually hidden; use compact margin
        if (screenW > screenH) {
            return (10 * resources.displayMetrics.density).toInt()
        }
        val resId = resources.getIdentifier("status_bar_height", "dimen", "android")
        val measured = if (resId > 0) resources.getDimensionPixelSize(resId) else 0
        return measured.coerceAtLeast((24 * resources.displayMetrics.density).toInt())
    }

    private fun overlayType(): Int = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
        WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
    } else {
        @Suppress("DEPRECATION")
        WindowManager.LayoutParams.TYPE_PHONE
    }

    private fun ensureNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val mgr = getSystemService(NotificationManager::class.java)
            mgr?.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "XboxSub Floating Overlay", NotificationManager.IMPORTANCE_LOW)
            )
        }
    }

    private fun buildNotification(): Notification {
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle("دکمه شناور XboxSub فعال است")
            .setContentText("برای تنظیم کادرها یا کنترل ترجمه روی دکمه شناور بزنید")
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()
    }

    override fun onDestroy() {
        mainHandler.removeCallbacksAndMessages(null)
        if (displayListenerRegistered) {
            runCatching { displayManager?.unregisterDisplayListener(displayListener) }
            displayListenerRegistered = false
        }
        activeBubbleAnimator?.cancel()
        autoDockJob?.cancel()
        observerJob?.cancel()
        val wm = windowManager
        if (wm != null) {
            bubbleView?.let { runCatching { wm.removeView(it) } }
            quickPanelScrollView?.let { runCatching { wm.removeView(it) } }
            editDonePillView?.let { runCatching { wm.removeView(it) } }
            phoneSubView?.let { runCatching { wm.removeView(it) } }
            zoneBoundaryViews.values.forEach { runCatching { wm.removeView(it) } }
        }
        bubbleView = null
        bubbleStatusDot = null
        quickPanelScrollView = null
        quickPanelContent = null
        quickPanelParams = null
        editDonePillView = null
        phoneSubView = null
        zoneBoundaryViews.clear()
        OverlayBridge.setRunning(false)
        serviceScope.cancel()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            stopForeground(STOP_FOREGROUND_REMOVE)
        } else {
            @Suppress("DEPRECATION")
            stopForeground(true)
        }
        super.onDestroy()
    }

    companion object {
        const val ACTION_START = "com.example.action.OVERLAY_START"
        const val ACTION_STOP = "com.example.action.OVERLAY_STOP"
        private const val CHANNEL_ID = "xboxsub_floating_overlay"
        private const val NOTIFICATION_ID = 7022

        fun computeNormalizedZoneGeometry(
            xPx: Int,
            yPx: Int,
            widthPx: Int,
            heightPx: Int,
            screenWidthPx: Int,
            screenHeightPx: Int
        ): FloatArray {
            val safeW = screenWidthPx.coerceAtLeast(1).toFloat()
            val safeH = screenHeightPx.coerceAtLeast(1).toFloat()
            val wPct = (widthPx / safeW).coerceIn(0.12f, 0.98f)
            val hPct = (heightPx / safeH).coerceIn(0.08f, 0.65f)
            val xPct = (xPx / safeW).coerceIn(0f, (1f - wPct).coerceAtLeast(0f))
            val yPct = (yPx / safeH).coerceIn(0f, (1f - hPct).coerceAtLeast(0f))
            return floatArrayOf(xPct, yPct, wPct, hPct)
        }

        fun createStartIntent(context: Context): Intent =
            Intent(context, FloatingOverlayService::class.java).apply { action = ACTION_START }

        fun createStopIntent(context: Context): Intent =
            Intent(context, FloatingOverlayService::class.java).apply { action = ACTION_STOP }
    }
}
