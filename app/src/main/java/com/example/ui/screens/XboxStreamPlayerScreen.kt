package com.example.ui.screens

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.ActivityInfo
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.PixelCopy
import android.view.ViewGroup
import android.view.WindowManager
import android.webkit.CookieManager
import android.webkit.PermissionRequest
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.Canvas as ComposeCanvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.offset
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ExitToApp
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CropFree
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.OpenInFull
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.RecordVoiceOver
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Subtitles
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Tv
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import kotlin.math.roundToInt
import com.example.ui.components.XsubLibraryDialog
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.engine.SpeakerColorFormatter
import com.example.model.ZoneGroup
import com.example.ui.MainViewModel
import com.example.ui.theme.AlertRed
import com.example.ui.theme.LocalXboxThemeColors
import com.example.ui.theme.toComposeFontFamily
import kotlin.coroutines.resume
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.suspendCancellableCoroutine

/**
 * Experimental Stage 6: Built-in Immersive Fullscreen Landscape Xbox Remote Play / Cloud Gaming Player.
 * Features:
 *  - Persistent WebView cookie session for https://www.xbox.com/play (supports Xbox Cloud & Remote Play)
 *  - Direct in-player frame capture (PixelCopy API 26+ with View.draw fallback) feeding XboxSub OCR
 *    with ZERO MediaProjection permission popup
 *  - Full XboxSub integration: Game Profiles, PS5 Subtitle Script, TV Forwarding, TTS, and Live Subtitles
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun XboxStreamPlayerScreen(
    viewModel: MainViewModel,
    onExitPlayer: () -> Unit
) {
    val palette = LocalXboxThemeColors.current
    val context = LocalContext.current
    val activity = remember(context) { context.findActivity() }

    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val zones by viewModel.zones.collectAsStateWithLifecycle()
    val gameProfiles by viewModel.gameProfiles.collectAsStateWithLifecycle()
    val isLiveOcrRunning by viewModel.isLiveOcrRunning.collectAsStateWithLifecycle()
    val activeSubtitles by viewModel.activeSubtitlesByGroup.collectAsStateWithLifecycle()
    val tvHubState by viewModel.tvHubState.collectAsStateWithLifecycle()
    val xsubState by viewModel.xsubEngineState.collectAsStateWithLifecycle()
    val xsubDocuments by viewModel.xsubDocuments.collectAsStateWithLifecycle()
    val activeXsubDocument by viewModel.activeXsubDocument.collectAsStateWithLifecycle()
    val isImportingXsub by viewModel.isImportingXsub.collectAsStateWithLifecycle()
    val xsubStatusMessageFa by viewModel.xsubStatusMessageFa.collectAsStateWithLifecycle()
    val activeProfile = remember(gameProfiles, settings.activeGameProfileId) {
        gameProfiles.firstOrNull { it.id == settings.activeGameProfileId }
    }

    var showHudBar by remember { mutableStateOf(true) }
    var showZoneGuides by remember { mutableStateOf(false) }
    var isEditingZones by remember { mutableStateOf(false) }
    var selectedEditZoneId by remember { mutableStateOf(1) }
    var zoneEditorNoticeFa by remember { mutableStateOf("") }
    var showXsubLibrary by remember { mutableStateOf(false) }
    var webViewRef by remember { mutableStateOf<WebView?>(null) }

    LaunchedEffect(zoneEditorNoticeFa) {
        if (zoneEditorNoticeFa.isNotBlank()) {
            delay(2_400L)
            zoneEditorNoticeFa = ""
        }
    }

    BackHandler {
        when {
            isEditingZones -> isEditingZones = false
            showXsubLibrary -> showXsubLibrary = false
            webViewRef?.canGoBack() == true -> webViewRef?.goBack()
            else -> onExitPlayer()
        }
    }

    // Lock immersive landscape & keep screen awake while inside built-in Xbox Player
    DisposableEffect(activity) {
        val prevOrientation = activity?.requestedOrientation ?: ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        activity?.window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val insetsController = activity?.window?.let { WindowCompat.getInsetsController(it, it.decorView) }
        insetsController?.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        insetsController?.hide(WindowInsetsCompat.Type.systemBars())

        onDispose {
            activity?.requestedOrientation = prevOrientation
            activity?.window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            insetsController?.show(WindowInsetsCompat.Type.systemBars())
            viewModel.setLiveOcrRunning(false)
        }
    }

    // Direct in-player frame capture loop -> feeds XboxSubRuntimeHost without MediaProjection popup!
    LaunchedEffect(isLiveOcrRunning, webViewRef, settings.ocrScanIntervalMs) {
        val wv = webViewRef ?: return@LaunchedEffect
        if (!isLiveOcrRunning) return@LaunchedEffect
        while (isActive && isLiveOcrRunning) {
            val interval = settings.ocrScanIntervalMs.coerceIn(50L, 400L)
            val frame = captureWebViewBitmap(activity, wv)
            if (frame != null) {
                viewModel.processExternalPlayerBitmap(frame)
            }
            delay(interval)
        }
    }

    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black)
                .testTag("xbox_fullscreen_player_root")
        ) {
            // 1. Embedded Xbox Play / Remote Play WebView
            AndroidView(
                factory = { ctx ->
                    WebView(ctx).apply {
                        val wv = this
                        layoutParams = ViewGroup.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.MATCH_PARENT
                        )
                        setBackgroundColor(android.graphics.Color.BLACK)
                        CookieManager.getInstance().apply {
                            setAcceptCookie(true)
                            setAcceptThirdPartyCookies(wv, true)
                        }
                        wv.settings.apply {
                            javaScriptEnabled = true
                            domStorageEnabled = true
                            databaseEnabled = true
                            mediaPlaybackRequiresUserGesture = false
                            useWideViewPort = true
                            loadWithOverviewMode = true
                            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                            userAgentString =
                                "Mozilla/5.0 (Linux; Android 14; Pixel 8 Pro) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36"
                        }
                        webChromeClient = object : WebChromeClient() {
                            override fun onPermissionRequest(request: PermissionRequest?) {
                                request?.let { req ->
                                    val origin = req.origin?.host?.lowercase().orEmpty()
                                    val trusted = origin.endsWith("xbox.com") || origin.endsWith("microsoft.com")
                                    if (trusted) {
                                        req.grant(req.resources)
                                    } else {
                                        req.deny()
                                    }
                                }
                            }
                        }
                        webViewClient = object : WebViewClient() {
                            override fun shouldOverrideUrlLoading(
                                view: WebView?,
                                request: WebResourceRequest?
                            ): Boolean {
                                val uri = request?.url ?: return false
                                return !uri.scheme.equals("https", ignoreCase = true)
                            }
                        }
                        loadUrl("https://www.xbox.com/play")
                        webViewRef = this
                    }
                },
                modifier = Modifier.fillMaxSize()
            )

            // 2. OCR Zone Frame Preview & Full Interactive Drag/Resize/Type Editor inside Player
            // CRITICAL: Always render zone coordinates in physical LTR so IntOffset(x,y) and dragAmount.x
            // align 1:1 with the game video frame and never mirror horizontally!
            if (showZoneGuides || isEditingZones) {
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
                        val density = LocalDensity.current
                        val fullW = with(density) { maxWidth.toPx() }.coerceAtLeast(1f)
                        val fullH = with(density) { maxHeight.toPx() }.coerceAtLeast(1f)

                        if (!isEditingZones) {
                            ComposeCanvas(modifier = Modifier.fillMaxSize()) {
                                zones.filter { it.isActive }.forEach { z ->
                                    val col = Color(z.group.defaultColorHex)
                                    drawRect(
                                        color = col.copy(alpha = 0.78f),
                                        topLeft = Offset(z.xPercent * size.width, z.yPercent * size.height),
                                        size = Size(z.widthPercent * size.width, z.heightPercent * size.height),
                                        style = Stroke(width = 3f)
                                    )
                                }
                            }
                        } else {
                            // Subtle dimming backdrop while editing zones so active frames pop clearly
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .background(Color.Black.copy(alpha = 0.28f))
                            )

                            zones.filter { it.isActive }.forEach { z ->
                                val col = Color(z.group.defaultColorHex)
                                val isSelected = z.id == selectedEditZoneId
                                val boxW = (z.widthPercent * fullW).coerceAtLeast(88f)
                                val boxH = (z.heightPercent * fullH).coerceAtLeast(48f)
                                val boxX = (z.xPercent * fullW).coerceIn(0f, (fullW - boxW).coerceAtLeast(0f))
                                val boxY = (z.yPercent * fullH).coerceIn(0f, (fullH - boxH).coerceAtLeast(0f))

                                Box(
                                    modifier = Modifier
                                        .offset { IntOffset(boxX.roundToInt(), boxY.roundToInt()) }
                                        .size(
                                            width = with(density) { boxW.toDp() },
                                            height = with(density) { boxH.toDp() }
                                        )
                                        .background(col.copy(alpha = if (isSelected) 0.28f else 0.14f))
                                        .border(
                                            width = if (isSelected) 3.dp else 1.8.dp,
                                            color = if (isSelected) col else col.copy(alpha = 0.75f),
                                            shape = RoundedCornerShape(6.dp)
                                        )
                                        .clickable { selectedEditZoneId = z.id }
                                        .pointerInput(z.id, fullW, fullH) {
                                            detectDragGestures(
                                                onDragStart = { selectedEditZoneId = z.id }
                                            ) { change, dragAmount ->
                                                change.consume()
                                                viewModel.updateZone(z.id) { cur ->
                                                    val nextX = (cur.xPercent + dragAmount.x / fullW)
                                                        .coerceIn(0f, (1f - cur.widthPercent).coerceAtLeast(0f))
                                                    val nextY = (cur.yPercent + dragAmount.y / fullH)
                                                        .coerceIn(0f, (1f - cur.heightPercent).coerceAtLeast(0f))
                                                    cur.copy(xPercent = nextX, yPercent = nextY)
                                                }
                                            }
                                        }
                                        .testTag("player_editable_zone_${z.id}")
                                ) {
                                    // Top-left label badge with coordinates
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                                        modifier = Modifier
                                            .align(Alignment.TopStart)
                                            .background(col, RoundedCornerShape(bottomEnd = 6.dp))
                                            .padding(horizontal = 6.dp, vertical = 2.dp)
                                    ) {
                                        Text(
                                            text = "${z.id}• ${z.group.titleFa} (${(z.widthPercent * 100).roundToInt()}%×${(z.heightPercent * 100).roundToInt()}%)",
                                            style = MaterialTheme.typography.labelSmall,
                                            fontWeight = FontWeight.ExtraBold,
                                            color = Color.Black
                                        )
                                    }

                                    // Top-right quick hide/disable button for this zone
                                    Box(
                                        contentAlignment = Alignment.Center,
                                        modifier = Modifier
                                            .align(Alignment.TopEnd)
                                            .size(28.dp)
                                            .clip(RoundedCornerShape(bottomStart = 8.dp))
                                            .background(Color(0xCC0B1220))
                                            .clickable {
                                                viewModel.updateZone(z.id) { it.copy(isActive = false) }
                                            }
                                            .testTag("player_disable_zone_${z.id}")
                                    ) {
                                        Icon(
                                            Icons.Filled.Close,
                                            contentDescription = "خاموش کردن کادر",
                                            tint = Color.White,
                                            modifier = Modifier.size(15.dp)
                                        )
                                    }

                                    // Large bottom-right physical LTR resize handle
                                    Box(
                                        contentAlignment = Alignment.Center,
                                        modifier = Modifier
                                            .align(Alignment.BottomEnd)
                                            .size(36.dp)
                                            .clip(RoundedCornerShape(topStart = 10.dp))
                                            .background(col)
                                            .pointerInput(z.id, fullW, fullH) {
                                                detectDragGestures(
                                                    onDragStart = { selectedEditZoneId = z.id }
                                                ) { change, dragAmount ->
                                                    change.consume()
                                                    viewModel.updateZone(z.id) { cur ->
                                                        val nextW = (cur.widthPercent + dragAmount.x / fullW)
                                                            .coerceIn(0.10f, (1f - cur.xPercent).coerceAtLeast(0.10f))
                                                        val nextH = (cur.heightPercent + dragAmount.y / fullH)
                                                            .coerceIn(0.05f, (1f - cur.yPercent).coerceAtLeast(0.05f))
                                                        cur.copy(widthPercent = nextW, heightPercent = nextH)
                                                    }
                                                }
                                            }
                                            .testTag("player_resize_zone_${z.id}")
                                    ) {
                                        Icon(
                                            Icons.Filled.OpenInFull,
                                            contentDescription = "تغییر اندازه کادر",
                                            tint = Color.Black,
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                }
                            }

                            // Floating Interactive Zone Editor Control Dock (RTL for Persian controls)
                            val selectedZone = zones.firstOrNull { it.id == selectedEditZoneId } ?: zones.firstOrNull()
                            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                                Column(
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(6.dp),
                                    modifier = Modifier
                                        .align(Alignment.BottomCenter)
                                        .padding(horizontal = 12.dp, vertical = 10.dp)
                                        .clip(RoundedCornerShape(18.dp))
                                        .background(Color(0xEE09101D))
                                        .border(1.2.dp, palette.accent.copy(alpha = 0.7f), RoundedCornerShape(18.dp))
                                        .padding(horizontal = 12.dp, vertical = 8.dp)
                                        .testTag("player_zone_editor_dock")
                                ) {
                                    if (zoneEditorNoticeFa.isNotBlank()) {
                                        Text(
                                            text = zoneEditorNoticeFa,
                                            style = MaterialTheme.typography.labelSmall,
                                            fontWeight = FontWeight.Bold,
                                            color = palette.accent
                                        )
                                    }
                                    // Row 1: Toggle & Select all 4 zones (including inactive ones!)
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                        modifier = Modifier.horizontalScroll(rememberScrollState())
                                    ) {
                                        zones.forEach { z ->
                                            val col = Color(z.group.defaultColorHex)
                                            val isSel = z.id == selectedEditZoneId
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                                                modifier = Modifier
                                                    .clip(RoundedCornerShape(12.dp))
                                                    .background(
                                                        when {
                                                            z.isActive && isSel -> col
                                                            z.isActive -> col.copy(alpha = 0.25f)
                                                            else -> Color.White.copy(alpha = 0.08f)
                                                        }
                                                    )
                                                    .border(
                                                        1.dp,
                                                        if (isSel) col else col.copy(alpha = 0.45f),
                                                        RoundedCornerShape(12.dp)
                                                    )
                                                    .clickable {
                                                        if (isSel) {
                                                            viewModel.updateZone(z.id) { it.copy(isActive = !it.isActive) }
                                                        } else {
                                                            selectedEditZoneId = z.id
                                                            if (!z.isActive) {
                                                                viewModel.updateZone(z.id) { it.copy(isActive = true) }
                                                            }
                                                        }
                                                    }
                                                    .padding(horizontal = 10.dp, vertical = 5.dp)
                                                    .testTag("player_zone_chip_${z.id}")
                                            ) {
                                                Text(
                                                    text = (if (z.isActive) "✓ " else "+ ") + "${z.id}. ${z.group.titleFa}",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    fontWeight = FontWeight.Bold,
                                                    color = if (z.isActive && isSel) Color.Black else Color.White
                                                )
                                            }
                                        }
                                    }

                                    // Row 2: Swap zone type, Reset, Save to Profile, Lock/Done
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        modifier = Modifier.horizontalScroll(rememberScrollState())
                                    ) {
                                        if (selectedZone != null) {
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                                                modifier = Modifier
                                                    .clip(RoundedCornerShape(12.dp))
                                                    .background(palette.secondary.copy(alpha = 0.22f))
                                                    .border(1.dp, palette.secondary.copy(alpha = 0.7f), RoundedCornerShape(12.dp))
                                                    .clickable {
                                                        val allGroups = ZoneGroup.entries
                                                        val nextGroup = allGroups[(allGroups.indexOf(selectedZone.group) + 1) % allGroups.size]
                                                        viewModel.updateZone(selectedZone.id) { cur ->
                                                            cur.copy(
                                                                isActive = true,
                                                                group = nextGroup
                                                            )
                                                        }
                                                        zoneEditorNoticeFa = "نوع کادر ${selectedZone.id} به «${nextGroup.titleFa}» تغییر کرد"
                                                    }
                                                    .padding(horizontal = 10.dp, vertical = 6.dp)
                                                    .testTag("player_zone_swap_group_btn")
                                            ) {
                                                Icon(Icons.Filled.SwapHoriz, contentDescription = null, tint = palette.secondary, modifier = Modifier.size(15.dp))
                                                Text(
                                                    text = "تغییر نوع: ${selectedZone.group.titleFa}",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    fontWeight = FontWeight.Bold,
                                                    color = Color.White
                                                )
                                            }
                                        }

                                        // Reset layout
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                                            modifier = Modifier
                                                .clip(RoundedCornerShape(12.dp))
                                                .background(Color.White.copy(alpha = 0.12f))
                                                .clickable {
                                                    viewModel.resetZones()
                                                    zoneEditorNoticeFa = "چیدمان ۴ کادر به حالت پیش‌فرض بازگشت"
                                                }
                                                .padding(horizontal = 10.dp, vertical = 6.dp)
                                                .testTag("player_zone_reset_btn")
                                        ) {
                                            Icon(Icons.Filled.RestartAlt, contentDescription = null, tint = Color.White, modifier = Modifier.size(15.dp))
                                            Text(
                                                text = "ریست",
                                                style = MaterialTheme.typography.labelSmall,
                                                fontWeight = FontWeight.Bold,
                                                color = Color.White
                                            )
                                        }

                                        // Save to active game profile
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                                            modifier = Modifier
                                                .clip(RoundedCornerShape(12.dp))
                                                .background(Color(0x33FFB300))
                                                .border(1.dp, Color(0xFFFFB300), RoundedCornerShape(12.dp))
                                                .clickable {
                                                    viewModel.saveZonesToActiveGameProfile()
                                                    zoneEditorNoticeFa = "کادرها در پروفایل «${activeProfile?.name ?: "فعلی"}» ذخیره شد ✓"
                                                }
                                                .padding(horizontal = 10.dp, vertical = 6.dp)
                                                .testTag("player_zone_save_profile_btn")
                                        ) {
                                            Icon(Icons.Filled.Save, contentDescription = null, tint = Color(0xFFFFB300), modifier = Modifier.size(15.dp))
                                            Text(
                                                text = "ذخیره در پروفایل",
                                                style = MaterialTheme.typography.labelSmall,
                                                fontWeight = FontWeight.Bold,
                                                color = Color(0xFFFFD54F)
                                            )
                                        }

                                        // Done & lock
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                                            modifier = Modifier
                                                .clip(RoundedCornerShape(14.dp))
                                                .background(palette.accent)
                                                .clickable {
                                                    viewModel.saveZonesToActiveGameProfile()
                                                    isEditingZones = false
                                                }
                                                .padding(horizontal = 14.dp, vertical = 6.dp)
                                                .testTag("player_zone_done_btn")
                                        ) {
                                            Icon(Icons.Filled.Check, contentDescription = null, tint = Color.Black, modifier = Modifier.size(16.dp))
                                            Text(
                                                text = "تایید و قفل",
                                                style = MaterialTheme.typography.labelSmall,
                                                fontWeight = FontWeight.ExtraBold,
                                                color = Color.Black
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // 3. Live Stabilized Persian Subtitle Overlay inside Player
            val activeLines = activeSubtitles.entries
                .filter { (grp, txt) -> txt.isNotBlank() && zones.any { it.group == grp && it.isActive } }
                .joinToString("\n") { (grp, txt) ->
                    if (grp == ZoneGroup.SUBTITLE) txt else "${grp.titleFa}: $txt"
                }
            if (settings.showTranslationOnPhone && activeLines.isNotBlank()) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(horizontal = 24.dp, vertical = 18.dp)
                        .widthIn(min = 240.dp, max = 680.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(Color(settings.phoneBoxBgColorHex).copy(alpha = settings.phoneBoxBgOpacity))
                        .border(1.dp, palette.accent.copy(alpha = 0.6f), RoundedCornerShape(14.dp))
                        .padding(horizontal = 18.dp, vertical = 10.dp)
                ) {
                    Text(
                        text = remember(activeLines) { SpeakerColorFormatter.formatAnnotatedString(activeLines) },
                        fontFamily = settings.phoneBoxFont.toComposeFontFamily(),
                        fontSize = settings.phoneBoxFontSizeSp.sp,
                        lineHeight = (settings.phoneBoxFontSizeSp * 1.45f).sp,
                        color = Color(settings.phoneBoxTextColorHex),
                        textAlign = TextAlign.Center,
                        maxLines = 4,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            // 4. Collapsible Top Gaming HUD
            Column(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(10.dp),
                horizontalAlignment = Alignment.End,
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    AnimatedVisibility(visible = showHudBar) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            modifier = Modifier
                                .clip(RoundedCornerShape(22.dp))
                                .background(Color(0xDD0B1220))
                                .border(1.dp, palette.accent.copy(alpha = 0.55f), RoundedCornerShape(22.dp))
                                .padding(horizontal = 8.dp, vertical = 4.dp)
                        ) {
                            // Live Direct OCR Toggle
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(16.dp))
                                    .background(if (isLiveOcrRunning) AlertRed else palette.accent)
                                    .clickable { viewModel.setLiveOcrRunning(!isLiveOcrRunning) }
                                    .padding(horizontal = 10.dp, vertical = 6.dp)
                                    .testTag("player_direct_ocr_toggle")
                            ) {
                                Icon(
                                    if (isLiveOcrRunning) Icons.Filled.Stop else Icons.Filled.PlayArrow,
                                    contentDescription = "ترجمه مستقیم پلیر",
                                    tint = if (isLiveOcrRunning) Color.White else Color.Black,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(modifier = Modifier.width(4.dp))
                                Text(
                                    text = if (isLiveOcrRunning) "توقف OCR" else "شروع OCR مستقیم",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = if (isLiveOcrRunning) Color.White else Color.Black
                                )
                            }

                            // Strict Offline XSUB Mode Toggle Pill
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier
                                    .defaultMinSize(minHeight = 40.dp)
                                    .clip(RoundedCornerShape(16.dp))
                                    .background(
                                        if (settings.isXsubModeEnabled) palette.accent
                                        else Color.White.copy(alpha = 0.14f)
                                    )
                                    .border(
                                        1.dp,
                                        if (settings.isXsubModeEnabled) Color.White else palette.accent.copy(alpha = 0.55f),
                                        RoundedCornerShape(16.dp)
                                    )
                                    .clickable { viewModel.setXsubModeEnabled(!settings.isXsubModeEnabled) }
                                    .padding(horizontal = 10.dp, vertical = 6.dp)
                                    .testTag("player_xsub_toggle_btn")
                            ) {
                                Icon(
                                    Icons.Filled.Subtitles,
                                    contentDescription = "حالت آفلاین XSUB",
                                    tint = if (settings.isXsubModeEnabled) Color.Black else palette.accent,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(modifier = Modifier.width(4.dp))
                                Text(
                                    text = if (settings.isXsubModeEnabled) "XSUB روشن" else "XSUB",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.ExtraBold,
                                    color = if (settings.isXsubModeEnabled) Color.Black else Color.White
                                )
                            }

                            // In-Player XSUB Library & Dialogue Editor Button
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier
                                    .defaultMinSize(minHeight = 40.dp)
                                    .clip(RoundedCornerShape(16.dp))
                                    .background(palette.secondary.copy(alpha = 0.24f))
                                    .border(1.dp, palette.secondary.copy(alpha = 0.85f), RoundedCornerShape(16.dp))
                                    .clickable { showXsubLibrary = true }
                                    .padding(horizontal = 10.dp, vertical = 6.dp)
                                    .testTag("player_open_xsub_library_btn")
                            ) {
                                Icon(
                                    Icons.Filled.FolderOpen,
                                    contentDescription = "کتابخانه XSUB",
                                    tint = palette.secondary,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(modifier = Modifier.width(4.dp))
                                Text(
                                    text = "فایل XSUB",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = Color.White
                                )
                            }

                            // Prominent 1-Tap OCR Zone Editor Pill Button inside Built-in Xbox Play
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(16.dp))
                                    .background(
                                        if (isEditingZones) Color(0xFFFFB300) else Color(0x33FFB300)
                                    )
                                    .border(
                                        1.dp,
                                        Color(0xFFFFB300).copy(alpha = if (isEditingZones) 1f else 0.85f),
                                        RoundedCornerShape(16.dp)
                                    )
                                    .clickable {
                                        isEditingZones = !isEditingZones
                                        if (isEditingZones) {
                                            showZoneGuides = true
                                        }
                                    }
                                    .padding(horizontal = 10.dp, vertical = 6.dp)
                                    .testTag("player_zone_edit_toggle_btn")
                            ) {
                                Icon(
                                    if (isEditingZones) Icons.Filled.Edit else Icons.Filled.CropFree,
                                    contentDescription = "ویرایش کادرهای OCR",
                                    tint = if (isEditingZones) Color.Black else Color(0xFFFFD54F),
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(modifier = Modifier.width(4.dp))
                                Text(
                                    text = if (isEditingZones) "قفل کادرها" else "ویرایش کادرها",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = if (isEditingZones) Color.Black else Color(0xFFFFF3C4)
                                )
                            }

                            // Quick passive frame border preview toggle (without entering edit mode)
                            IconButton(
                                onClick = {
                                    if (isEditingZones) {
                                        isEditingZones = false
                                        showZoneGuides = false
                                    } else {
                                        showZoneGuides = !showZoneGuides
                                    }
                                },
                                modifier = Modifier
                                    .defaultMinSize(minWidth = 40.dp, minHeight = 40.dp)
                                    .testTag("player_zone_guides_preview_btn")
                            ) {
                                Icon(
                                    Icons.Filled.CropFree,
                                    contentDescription = "نمایش خطوط کادرها",
                                    tint = if (showZoneGuides) palette.accent else Color.Gray,
                                    modifier = Modifier.size(18.dp)
                                )
                            }

                            IconButton(
                                onClick = { viewModel.updateSettings { it.copy(showTranslationOnPhone = !it.showTranslationOnPhone) } },
                                modifier = Modifier.defaultMinSize(minWidth = 40.dp, minHeight = 40.dp)
                            ) {
                                Icon(
                                    if (settings.showTranslationOnPhone) Icons.Filled.Visibility else Icons.Filled.VisibilityOff,
                                    contentDescription = "نمایش زیرنویس",
                                    tint = if (settings.showTranslationOnPhone) palette.secondary else Color.Gray,
                                    modifier = Modifier.size(18.dp)
                                )
                            }

                            IconButton(
                                onClick = { viewModel.updateSettings { it.copy(ttsEnabled = !it.ttsEnabled) } },
                                modifier = Modifier.defaultMinSize(minWidth = 40.dp, minHeight = 40.dp)
                            ) {
                                Icon(
                                    Icons.Filled.RecordVoiceOver,
                                    contentDescription = "خواندن صوتی",
                                    tint = if (settings.ttsEnabled) Color(0xFFFFD600) else Color.Gray,
                                    modifier = Modifier.size(18.dp)
                                )
                            }

                            IconButton(
                                onClick = { viewModel.toggleTvAutoConnect() },
                                modifier = Modifier.defaultMinSize(minWidth = 40.dp, minHeight = 40.dp)
                            ) {
                                Icon(
                                    Icons.Filled.Tv,
                                    contentDescription = "اتصال تلویزیون",
                                    tint = if (tvHubState.httpConnected) palette.accent else Color.Gray,
                                    modifier = Modifier.size(18.dp)
                                )
                            }

                            IconButton(
                                onClick = { webViewRef?.reload() },
                                modifier = Modifier.defaultMinSize(minWidth = 40.dp, minHeight = 40.dp)
                            ) {
                                Icon(Icons.Filled.Refresh, contentDescription = "بارگذاری مجدد", tint = Color.White, modifier = Modifier.size(18.dp))
                            }

                            IconButton(
                                onClick = onExitPlayer,
                                modifier = Modifier
                                    .defaultMinSize(minWidth = 40.dp, minHeight = 40.dp)
                                    .testTag("player_exit_btn")
                            ) {
                                Icon(Icons.AutoMirrored.Filled.ExitToApp, contentDescription = "خروج از پلیر", tint = AlertRed, modifier = Modifier.size(18.dp))
                            }
                        }
                    }

                    // Compact HUD collapse/expand floating button
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .size(44.dp)
                            .clip(CircleShape)
                            .background(Color(0xCC0B1220))
                            .border(1.5.dp, palette.accent, CircleShape)
                            .clickable { showHudBar = !showHudBar }
                            .testTag("player_hud_toggle_btn")
                    ) {
                        Icon(
                            Icons.Filled.Tune,
                            contentDescription = "تنظیمات HUD پلیر",
                            tint = palette.accent,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }

                // Quick Game Profile Switcher inside HUD
                AnimatedVisibility(visible = showHudBar) {
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(14.dp))
                            .background(Color(0xCC0B1220))
                            .horizontalScroll(rememberScrollState())
                            .padding(horizontal = 8.dp, vertical = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        gameProfiles.forEach { profile ->
                            val selected = profile.id == settings.activeGameProfileId
                            Text(
                                text = profile.name,
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                                color = if (selected) Color.Black else Color.White,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(if (selected) palette.accent else Color.White.copy(alpha = 0.14f))
                                    .clickable { viewModel.applyGameProfile(profile.id) }
                                    .padding(horizontal = 8.dp, vertical = 4.dp)
                            )
                        }
                    }
                }
            }

            // 5. In-Player XSUB Library & Dialogue Editor Dialog (runs without stopping stream!)
            if (showXsubLibrary) {
                XsubLibraryDialog(
                    engineState = xsubState,
                    documents = xsubDocuments,
                    activeDocument = activeXsubDocument,
                    isXsubModeEnabled = settings.isXsubModeEnabled,
                    isImporting = isImportingXsub,
                    statusMessageFa = xsubStatusMessageFa,
                    onToggleXsubMode = { viewModel.setXsubModeEnabled(it) },
                    onSelectGame = { viewModel.selectXsubGame(it, enableMode = true) },
                    onImportUri = { viewModel.importXsubFromUri(it) },
                    onCreateEmptyGame = { name, author -> viewModel.createEmptyXsubGame(name, author) },
                    onSaveDocument = { doc -> viewModel.saveXsubDocument(doc) },
                    onDeleteGame = { viewModel.deleteXsubDocument(it) },
                    onExportToUri = { gameId, uri, asTsv -> viewModel.exportXsubToUri(gameId, uri, asTsv) },
                    onDismiss = { showXsubLibrary = false }
                )
            }
        }
    }
}

private suspend fun captureWebViewBitmap(activity: Activity?, webView: WebView): Bitmap? {
    val w = webView.width
    val h = webView.height
    if (w < 64 || h < 64) return null

    // Downscale slightly if > 1280px wide to keep 15-20 FPS OCR super light
    val scale = if (w > 1280) 1280f / w.toFloat() else 1f
    val outW = (w * scale).toInt().coerceAtLeast(64)
    val outH = (h * scale).toInt().coerceAtLeast(64)
    val bmp = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)

    val window = activity?.window
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && window != null) {
        val location = IntArray(2)
        webView.getLocationInWindow(location)
        val srcRect = android.graphics.Rect(location[0], location[1], location[0] + w, location[1] + h)
        val ok = suspendCancellableCoroutine<Boolean> { cont ->
            try {
                PixelCopy.request(
                    window,
                    srcRect,
                    bmp,
                    { result ->
                        if (cont.isActive) cont.resume(result == PixelCopy.SUCCESS)
                    },
                    Handler(Looper.getMainLooper())
                )
            } catch (_: Exception) {
                if (cont.isActive) cont.resume(false)
            }
        }
        if (ok) return bmp
    }

    // Fallback to View software draw
    return try {
        val canvas = Canvas(bmp)
        canvas.scale(scale, scale)
        webView.draw(canvas)
        bmp
    } catch (_: Exception) {
        bmp.recycle()
        null
    }
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
