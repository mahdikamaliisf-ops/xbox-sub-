package com.example.ui.screens

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.FocusMeteringAction
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.automirrored.filled.ScreenShare
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CropFree
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Gamepad
import androidx.compose.material.icons.filled.OpenWith
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Subtitles
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.model.CaptureMode
import com.example.model.ZoneConfig
import com.example.model.ZoneGroup
import com.example.ui.MainViewModel
import com.example.ui.components.ZoneSettingsDialog
import com.example.ui.theme.AlertRed
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.filled.CenterFocusStrong
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Tv
import androidx.compose.runtime.saveable.rememberSaveable
import com.example.data.TranslationHistoryEntity
import com.example.model.SourceLanguageOption
import com.example.model.TargetLanguageOption
import com.example.service.OverlayBridge
import com.example.ui.components.GameProfilesBar
import com.example.ui.components.GlassCard
import com.example.ui.components.XsubLibraryDialog
import com.example.ui.components.glassSurface
import com.example.ui.theme.LocalXboxThemeColors
import com.example.ui.theme.SubtitleYellow
import com.example.ui.theme.toComposeFontFamily
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

@Composable
fun TranslationScreen(
    viewModel: MainViewModel,
    isExpanded: Boolean = false,
    onOpenXboxPlayer: () -> Unit = {}
) {
    val palette = LocalXboxThemeColors.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    val captureMode by viewModel.captureMode.collectAsStateWithLifecycle()
    val zones by viewModel.zones.collectAsStateWithLifecycle()
    val gameProfiles by viewModel.gameProfiles.collectAsStateWithLifecycle()
    val selectedZoneId by viewModel.selectedZoneId.collectAsStateWithLifecycle()
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val permissions by viewModel.permissionsSnapshot.collectAsStateWithLifecycle()
    val isLiveOcrRunning by viewModel.isLiveOcrRunning.collectAsStateWithLifecycle()
    val isScreenCapturing by viewModel.isScreenCapturing.collectAsStateWithLifecycle()
    val isBubbleRunning by viewModel.isFloatingOverlayRunning.collectAsStateWithLifecycle()
    val activeSubtitles by viewModel.activeSubtitlesByGroup.collectAsStateWithLifecycle()
    val statusBanner by viewModel.statusBannerMessage.collectAsStateWithLifecycle()
    val screenCapErr by viewModel.screenCaptureError.collectAsStateWithLifecycle()
    val tvHubState by viewModel.tvHubState.collectAsStateWithLifecycle()
    val historyEntries by viewModel.historyEntries.collectAsStateWithLifecycle()
    val ttsRuntime by viewModel.ttsRuntimeState.collectAsStateWithLifecycle()
    val xsubEngineState by viewModel.xsubEngineState.collectAsStateWithLifecycle()
    val xsubDocuments by viewModel.xsubDocuments.collectAsStateWithLifecycle()
    val activeXsubDocument by viewModel.activeXsubDocument.collectAsStateWithLifecycle()
    val isImportingXsub by viewModel.isImportingXsub.collectAsStateWithLifecycle()
    val xsubStatusMessageFa by viewModel.xsubStatusMessageFa.collectAsStateWithLifecycle()

    var editingZone by remember { mutableStateOf<ZoneConfig?>(null) }
    var isDrawMode by remember { mutableStateOf(false) }
    var isCameraSetupExpanded by rememberSaveable { mutableStateOf(true) }
    var showQuickTestDialog by remember { mutableStateOf(false) }
    var showXsubLibrary by remember { mutableStateOf(false) }
    var manualEnglishInput by remember { mutableStateOf("") }
    var isModeDropdownOpen by remember { mutableStateOf(false) }
    var isLangDropdownOpen by remember { mutableStateOf(false) }

    val cameraPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) {
        viewModel.refreshPermissions()
    }

    val mediaProjectionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK && result.data != null) {
            viewModel.startScreenCapture(result.resultCode, result.data!!)
        } else {
            Toast.makeText(context, "مجوز ضبط صفحه تایید نشد.", Toast.LENGTH_SHORT).show()
        }
    }

    val launchScreenCaptureFlow: () -> Unit = {
        viewModel.refreshPermissions()
        if (!Settings.canDrawOverlays(context)) {
            Toast.makeText(context, "ابتدا مجوز نمایش روی برنامه‌های دیگر را بدهید.", Toast.LENGTH_LONG).show()
            context.startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${context.packageName}")))
        } else {
            val mgr = context.getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            mediaProjectionLauncher.launch(mgr.createScreenCaptureIntent())
        }
    }

    val openFloatingZoneEditorFlow: () -> Unit = {
        viewModel.refreshPermissions()
        if (!Settings.canDrawOverlays(context)) {
            Toast.makeText(context, "برای تنظیم کادر روی بازی، ابتدا مجوز نمایش روی برنامه‌های دیگر را فعال کنید.", Toast.LENGTH_LONG).show()
            context.startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${context.packageName}")))
        } else if (viewModel.openOverlayZoneEditor()) {
            Toast.makeText(
                context,
                "کادرهای شناور روی کل صفحه فعال شدند؛ چه عمودی و چه افقی جابجا و ذخیره کنید.",
                Toast.LENGTH_LONG
            ).show()
        }
    }

    val activeSourceOpt = SourceLanguageOption.fromValue(settings.sourceLanguage)
    val activeTargetOpt = TargetLanguageOption.fromValue(settings.targetLanguage)

    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Transparent)
        ) {
            // Compact Top Bar: Collapsible Capture Mode Dropdown + Quick Language Picker + 1-Tap TV Toggle
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(palette.surface.copy(alpha = 0.74f))
                    .padding(horizontal = 10.dp, vertical = 7.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    // Collapsible Capture Mode Dropdown Pill
                    val modeIcon = when (captureMode) {
                        CaptureMode.CAMERA -> Icons.Filled.CameraAlt
                        CaptureMode.XBOX_REMOTE_PLAY, CaptureMode.PS_REMOTE_PLAY -> Icons.Filled.Gamepad
                        CaptureMode.FREE_SCREEN_CAPTURE -> Icons.AutoMirrored.Filled.ScreenShare
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                        modifier = Modifier
                            .weight(1f)
                            .glassSurface(
                                cornerRadius = 12.dp,
                                accentTint = if (isModeDropdownOpen) palette.accent else null,
                                borderColor = if (isModeDropdownOpen) palette.accent else palette.accent.copy(alpha = 0.45f),
                                fillAlpha = if (isModeDropdownOpen) 0.24f else 0.48f
                            )
                            .clickable {
                                isModeDropdownOpen = !isModeDropdownOpen
                                if (isModeDropdownOpen) isLangDropdownOpen = false
                            }
                            .padding(horizontal = 10.dp, vertical = 8.dp)
                            .testTag("capture_mode_dropdown_trigger")
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(modeIcon, contentDescription = null, tint = palette.accent, modifier = Modifier.size(17.dp))
                            Text(
                                text = captureMode.titleFa,
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.Bold,
                                color = palette.textPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Icon(
                            imageVector = if (isModeDropdownOpen) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                            contentDescription = "تغییر منبع ترجمه",
                            tint = palette.accent,
                            modifier = Modifier.size(18.dp)
                        )
                    }

                    // Active language pair quick dropdown trigger
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(3.dp),
                        modifier = Modifier
                            .glassSurface(
                                cornerRadius = 10.dp,
                                borderColor = if (isLangDropdownOpen) palette.accent else null,
                                fillAlpha = if (isLangDropdownOpen) 0.24f else 0.48f
                            )
                            .clickable {
                                isLangDropdownOpen = !isLangDropdownOpen
                                if (isLangDropdownOpen) isModeDropdownOpen = false
                            }
                            .padding(horizontal = 8.dp, vertical = 7.dp)
                            .testTag("active_lang_pair_badge")
                    ) {
                        Text(
                            text = "${activeSourceOpt.isoCode.uppercase()}→${activeTargetOpt.isoCode.uppercase()}",
                            style = MaterialTheme.typography.labelSmall,
                            color = palette.textPrimary,
                            fontWeight = FontWeight.Bold
                        )
                        Icon(
                            imageVector = if (isLangDropdownOpen) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                            contentDescription = "تغییر زبان مقصد",
                            tint = palette.secondary,
                            modifier = Modifier.size(14.dp)
                        )
                    }

                    // Instant 1-tap TV Always-On toggle pill
                    val tvColor = when {
                        tvHubState.httpConnected -> palette.accent
                        settings.tvAutoConnectEnabled -> palette.secondary
                        else -> palette.textSecondary
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        modifier = Modifier
                            .clip(RoundedCornerShape(12.dp))
                            .background(tvColor.copy(alpha = 0.16f))
                            .border(1.dp, tvColor.copy(alpha = 0.7f), RoundedCornerShape(12.dp))
                            .clickable { viewModel.toggleTvAutoConnect() }
                            .padding(horizontal = 10.dp, vertical = 7.dp)
                            .testTag("top_tv_auto_toggle")
                    ) {
                        Icon(Icons.Filled.Tv, contentDescription = "وضعیت اتصال تلویزیون", tint = tvColor, modifier = Modifier.size(16.dp))
                        Text(
                            text = when {
                                tvHubState.httpConnected -> "TV متصل"
                                settings.tvAutoConnectEnabled -> "TV خودکار"
                                else -> "TV متوقف"
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = tvColor,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }

                // Expandable Capture Mode Drawer (auto-closes on selection)
                AnimatedVisibility(
                    visible = isModeDropdownOpen,
                    enter = expandVertically() + fadeIn(),
                    exit = shrinkVertically() + fadeOut()
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .glassSurface(cornerRadius = 14.dp, borderColor = palette.accent.copy(alpha = 0.55f), fillAlpha = 0.65f)
                            .padding(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        CaptureMode.entries.forEach { mode ->
                            val selected = captureMode == mode
                            val itemIcon = when (mode) {
                                CaptureMode.CAMERA -> Icons.Filled.CameraAlt
                                CaptureMode.XBOX_REMOTE_PLAY, CaptureMode.PS_REMOTE_PLAY -> Icons.Filled.Gamepad
                                CaptureMode.FREE_SCREEN_CAPTURE -> Icons.AutoMirrored.Filled.ScreenShare
                            }
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(if (selected) palette.accent.copy(alpha = 0.20f) else palette.surface.copy(alpha = 0.55f))
                                    .border(
                                        1.dp,
                                        if (selected) palette.accent else palette.border.copy(alpha = 0.5f),
                                        RoundedCornerShape(10.dp)
                                    )
                                    .clickable {
                                        viewModel.setCaptureMode(mode)
                                        isModeDropdownOpen = false
                                    }
                                    .padding(horizontal = 10.dp, vertical = 9.dp)
                                    .testTag("capture_mode_${mode.name}")
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    modifier = Modifier.weight(1f).padding(end = 6.dp)
                                ) {
                                    Icon(
                                        itemIcon,
                                        contentDescription = null,
                                        tint = if (selected) palette.accent else palette.textSecondary,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Column {
                                        Text(
                                            mode.titleFa,
                                            style = MaterialTheme.typography.labelLarge,
                                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                            color = if (selected) palette.accent else palette.textPrimary
                                        )
                                        Text(
                                            mode.subtitleFa,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = palette.textSecondary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                                if (selected) {
                                    Icon(Icons.Filled.Check, contentDescription = "فعال", tint = palette.accent, modifier = Modifier.size(16.dp))
                                }
                            }
                        }
                    }
                }

                // Expandable Target Language Quick Drawer (auto-closes on selection)
                AnimatedVisibility(
                    visible = isLangDropdownOpen,
                    enter = expandVertically() + fadeIn(),
                    exit = shrinkVertically() + fadeOut()
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .glassSurface(cornerRadius = 14.dp, borderColor = palette.secondary.copy(alpha = 0.55f), fillAlpha = 0.68f)
                            .padding(8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            "انتخاب سریع زبان مقصد ترجمه:",
                            style = MaterialTheme.typography.labelSmall,
                            color = palette.textSecondary,
                            modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp)
                        )
                        TargetLanguageOption.entries.chunked(3).forEach { rowItems ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                rowItems.forEach { dst ->
                                    val selected = activeTargetOpt == dst
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.Center,
                                        modifier = Modifier
                                            .weight(1f)
                                            .clip(RoundedCornerShape(9.dp))
                                            .background(if (selected) palette.accent.copy(alpha = 0.24f) else palette.surface.copy(alpha = 0.5f))
                                            .border(1.dp, if (selected) palette.accent else palette.border.copy(alpha = 0.5f), RoundedCornerShape(9.dp))
                                            .clickable {
                                                viewModel.updateSettings { it.copy(targetLanguage = dst.id) }
                                                isLangDropdownOpen = false
                                            }
                                            .padding(horizontal = 6.dp, vertical = 7.dp)
                                    ) {
                                        Text(
                                            text = dst.titleFa,
                                            style = MaterialTheme.typography.labelSmall,
                                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                                            color = if (selected) palette.accent else palette.textPrimary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // Dismissible TTS Error / Fallback Status Notification Banner
            AnimatedVisibility(
                visible = ttsRuntime.lastErrorFa.isNotBlank(),
                enter = expandVertically() + fadeIn(),
                exit = shrinkVertically() + fadeOut()
            ) {
                val isFallbackInfo = ttsRuntime.lastNoticeIsFallback
                val bannerColor = if (isFallbackInfo) SubtitleYellow else AlertRed
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 10.dp, vertical = 4.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(bannerColor.copy(alpha = 0.16f))
                        .border(1.dp, bannerColor.copy(alpha = 0.72f), RoundedCornerShape(12.dp))
                        .padding(start = 10.dp, end = 4.dp, top = 6.dp, bottom = 6.dp)
                        .testTag("live_tts_error_alert_banner"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = if (isFallbackInfo) Icons.Filled.Warning else Icons.Filled.ErrorOutline,
                        contentDescription = if (isFallbackInfo) "اعلان پشتیبان صوتی" else "خطای موتور صوتی",
                        tint = bannerColor,
                        modifier = Modifier.size(20.dp)
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = if (isFallbackInfo) "اعلان موتور صوتی (پشتیبان خودکار)" else "اعلان خطای موتور صوتی",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = bannerColor
                        )
                        Text(
                            text = ttsRuntime.lastErrorFa,
                            style = MaterialTheme.typography.bodySmall,
                            color = palette.textPrimary,
                            maxLines = 3,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    IconButton(
                        onClick = { viewModel.dismissTtsError() },
                        modifier = Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .testTag("dismiss_live_tts_alert_btn")
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Close,
                            contentDescription = "بستن اعلان صوتی",
                            tint = bannerColor,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }

            val workspaceContent: @Composable (Modifier) -> Unit = { workspaceModifier ->
                Box(modifier = workspaceModifier) {
                    when (captureMode) {
                        CaptureMode.CAMERA -> {
                            if (!permissions.hasCamera) {
                                CameraPermissionPromptCard(
                                    onRequest = { cameraPermissionLauncher.launch(Manifest.permission.CAMERA) },
                                    onOpenSettings = {
                                        context.startActivity(
                                            Intent(
                                                Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                                Uri.fromParts("package", context.packageName, null)
                                            )
                                        )
                                    }
                                )
                            } else {
                                CameraOcrWorkspace(
                                    viewModel = viewModel,
                                    zones = zones,
                                    selectedZoneId = selectedZoneId,
                                    isLiveOcrRunning = isLiveOcrRunning,
                                    isDrawMode = isDrawMode,
                                    isSetupExpanded = isCameraSetupExpanded,
                                    activeSubtitles = activeSubtitles,
                                    historyEntries = historyEntries,
                                    settings = settings,
                                    onSelectZone = { viewModel.selectZone(it) },
                                    onToggleSetupExpanded = { isCameraSetupExpanded = it }
                                )
                            }
                        }

                        CaptureMode.XBOX_REMOTE_PLAY -> {
                            RemotePlayWorkspaceCard(
                                title = "Xbox Remote Play / پلیر تمام‌صفحه داخلی",
                                description = "می‌توانید پلیر تمام‌صفحه داخلی XboxSub را با OCR مستقیم (بدون نیاز به ضبط صفحه جداگانه) باز کنید یا از Xbox.com/play و اپلیکیشن رسمی Xbox همراه دکمه شناور استفاده کنید.",
                                primaryActionLabel = "اجرای پلیر تمام‌صفحه داخلی ایکس‌باکس (آزمایشی)",
                                onPrimaryAction = onOpenXboxPlayer,
                                secondaryActionLabel = "باز کردن Xbox.com/play در مرورگر",
                                onSecondaryAction = {
                                    openBrowserUrl(context, "https://www.xbox.com/play")
                                },
                                isCapturing = isScreenCapturing,
                                isBubbleRunning = isBubbleRunning,
                                onStartCapture = launchScreenCaptureFlow,
                                onOpenFloatingZoneEditor = openFloatingZoneEditorFlow,
                                onStopAll = { viewModel.stopAllCaptureAndOverlays() }
                            )
                        }

                        CaptureMode.PS_REMOTE_PLAY -> {
                            RemotePlayWorkspaceCard(
                                title = "PlayStation Remote Play",
                                description = "برنامه رسمی PS Remote Play را اجرا کنید و سرویس ترجمه صفحه + دکمه شناور XboxSub را فعال کنید تا دیالوگ‌های PS5/PS4 لحظه‌ای ترجمه و روی صفحه و TV نمایش داده شوند.",
                                primaryActionLabel = "اجرای PS Remote Play",
                                onPrimaryAction = {
                                    val launched = tryLaunchAny(
                                        context,
                                        listOf("com.playstation.remoteplay", "com.scee.psxandroid")
                                    )
                                    if (!launched) {
                                        Toast.makeText(context, "اپلیکیشن PS Remote Play نصب نیست؛ صفحه رسمی باز می‌شود.", Toast.LENGTH_LONG).show()
                                        openBrowserUrl(context, "https://www.playstation.com/en-us/remote-play/")
                                    }
                                },
                                secondaryActionLabel = "راهنمای رسمی Remote Play",
                                onSecondaryAction = {
                                    openBrowserUrl(context, "https://remoteplay.dl.playstation.net/remoteplay/")
                                },
                                isCapturing = isScreenCapturing,
                                isBubbleRunning = isBubbleRunning,
                                onStartCapture = launchScreenCaptureFlow,
                                onOpenFloatingZoneEditor = openFloatingZoneEditorFlow,
                                onStopAll = { viewModel.stopAllCaptureAndOverlays() }
                            )
                        }

                        CaptureMode.FREE_SCREEN_CAPTURE -> {
                            FreeScreenCaptureWorkspace(
                                zones = zones,
                                selectedZoneId = selectedZoneId,
                                isCapturing = isScreenCapturing,
                                isBubbleRunning = isBubbleRunning,
                                screenCapErr = screenCapErr,
                                onSelectZone = { viewModel.selectZone(it) },
                                onUpdateZone = { id, fn -> viewModel.updateZone(id, fn) },
                                onStartCapture = launchScreenCaptureFlow,
                                onOpenFloatingZoneEditor = openFloatingZoneEditorFlow,
                                onStopAll = { viewModel.stopAllCaptureAndOverlays() }
                            )
                        }
                    }

                    // Stabilized Live Phone Subtitle Box (hidden when Camera Reading Theater is open so it doesn't duplicate)
                    val showOverlaySubBox = settings.showTranslationOnPhone &&
                        activeSubtitles.isNotEmpty() &&
                        !(captureMode == CaptureMode.CAMERA && !isCameraSetupExpanded)
                    if (showOverlaySubBox) {
                        val activeLines = activeSubtitles.entries
                            .filter { (grp, txt) -> txt.isNotBlank() && zones.any { it.group == grp && it.isActive } }
                            .joinToString("\n") { (grp, txt) ->
                                if (grp == ZoneGroup.SUBTITLE) txt else "${grp.titleFa}: $txt"
                            }
                        if (activeLines.isNotBlank()) {
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier
                                    .align(Alignment.BottomCenter)
                                    .padding(horizontal = 16.dp, vertical = 12.dp)
                                    .widthIn(min = 200.dp, max = 560.dp)
                                    .defaultMinSize(minHeight = 46.dp)
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(Color(settings.phoneBoxBgColorHex).copy(alpha = settings.phoneBoxBgOpacity))
                                    .border(1.dp, palette.accent.copy(alpha = 0.55f), RoundedCornerShape(14.dp))
                                    .animateContentSize()
                                    .padding(horizontal = 16.dp, vertical = 10.dp)
                                    .testTag("live_phone_subtitle_box")
                            ) {
                                Text(
                                    text = activeLines,
                                    fontFamily = settings.phoneBoxFont.toComposeFontFamily(),
                                    fontSize = settings.phoneBoxFontSizeSp.sp,
                                    lineHeight = (settings.phoneBoxFontSizeSp * 1.45f).sp,
                                    color = Color(settings.phoneBoxTextColorHex),
                                    maxLines = 4,
                                    overflow = TextOverflow.Ellipsis,
                                    textAlign = TextAlign.Center
                                )
                            }
                        }
                    }
                }
            }

            val controlPanelContent: @Composable (Modifier) -> Unit = { panelModifier ->
                Column(
                    modifier = panelModifier
                        .background(palette.surface.copy(alpha = 0.70f))
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = statusBanner,
                        style = MaterialTheme.typography.labelMedium,
                        color = palette.textSecondary,
                        modifier = Modifier.weight(1f)
                    )
                    IconButton(
                        onClick = { showQuickTestDialog = true },
                        modifier = Modifier.size(36.dp).testTag("manual_translate_test_btn")
                    ) {
                        Icon(Icons.Filled.Edit, contentDescription = "تست دستی متن", tint = palette.secondary, modifier = Modifier.size(18.dp))
                    }
                    IconButton(
                        onClick = { viewModel.updateSettings { it.copy(showTranslationOnPhone = !it.showTranslationOnPhone) } },
                        modifier = Modifier.size(36.dp)
                    ) {
                        Icon(
                            if (settings.showTranslationOnPhone) Icons.Filled.Visibility else Icons.Filled.VisibilityOff,
                            contentDescription = "نمایش زیرنویس روی گوشی",
                            tint = palette.accent,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }

                // Synced Game Profiles Bar (Phone OCR zones + TV overlay boxes together)
                GameProfilesBar(
                    profiles = gameProfiles,
                    activeProfileId = settings.activeGameProfileId,
                    defaultSaveName = settings.currentGameTitle,
                    onSelectProfile = { viewModel.applyGameProfile(it) },
                    onSaveNewProfile = { viewModel.saveCurrentLayoutAsGameProfile(it) },
                    onDeleteProfile = { viewModel.deleteGameProfile(it) }
                )

                // Compact Offline XSUB Control Card (strict offline toggle + quick game switcher + library)
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .glassSurface(
                            cornerRadius = 14.dp,
                            accentTint = if (settings.isXsubModeEnabled) palette.accent else null,
                            borderColor = if (settings.isXsubModeEnabled) palette.accent else palette.border,
                            fillAlpha = if (settings.isXsubModeEnabled) 0.22f else 0.35f
                        )
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier
                                .weight(1f)
                                .clickable { showXsubLibrary = true }
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Subtitles,
                                contentDescription = "حالت آفلاین XSUB",
                                tint = if (settings.isXsubModeEnabled) palette.accent else palette.textSecondary,
                                modifier = Modifier.size(20.dp)
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = if (settings.isXsubModeEnabled) {
                                        "آفلاین XSUB فعال • مترجم خاموش"
                                    } else {
                                        "حالت آفلاین XSUB"
                                    },
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.Bold,
                                    color = if (settings.isXsubModeEnabled) palette.accent else palette.textPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = when {
                                        xsubEngineState.isLoaded ->
                                            "${xsubEngineState.activeGameName} (${xsubEngineState.totalCues} خط)"
                                        xsubDocuments.isNotEmpty() ->
                                            "${xsubDocuments.size} فایل XSUB آماده است"
                                        else ->
                                            "برای وارد کردن فایل .xsub یا .tsv بزنید"
                                    },
                                    style = MaterialTheme.typography.labelSmall,
                                    color = palette.textSecondary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            IconButton(
                                onClick = { showXsubLibrary = true },
                                modifier = Modifier.testTag("home_open_xsub_library_btn")
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.FolderOpen,
                                    contentDescription = "باز کردن کتابخانه XSUB",
                                    tint = palette.secondary,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                            Switch(
                                checked = settings.isXsubModeEnabled,
                                onCheckedChange = { viewModel.setXsubModeEnabled(it) },
                                modifier = Modifier.testTag("home_xsub_mode_switch")
                            )
                        }
                    }

                    if (xsubDocuments.isNotEmpty()) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            xsubDocuments.forEach { doc ->
                                val selected = settings.isXsubModeEnabled && settings.activeXsubGameId == doc.gameId
                                FilterChip(
                                    selected = selected,
                                    onClick = { viewModel.selectXsubGame(doc.gameId, enableMode = true) },
                                    label = {
                                        Text(
                                            text = doc.gameName,
                                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal
                                        )
                                    },
                                    leadingIcon = if (selected) {
                                        {
                                            Icon(
                                                Icons.Filled.Check,
                                                contentDescription = null,
                                                modifier = Modifier.size(14.dp)
                                            )
                                        }
                                    } else null,
                                    modifier = Modifier
                                        .defaultMinSize(minHeight = 48.dp)
                                        .testTag("home_xsub_chip_${doc.gameId}")
                                )
                            }
                        }
                    }
                }

                // 4 Zones Chips with quick toggle + settings button
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    zones.forEach { z ->
                        val isSelected = selectedZoneId == z.id
                        val zoneColor = Color(z.group.defaultColorHex)
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .clip(RoundedCornerShape(12.dp))
                                .background(if (isSelected) zoneColor.copy(alpha = 0.22f) else palette.card)
                                .border(1.dp, if (z.isActive) zoneColor else palette.border, RoundedCornerShape(12.dp))
                                .clickable { viewModel.selectZone(z.id) }
                                .padding(horizontal = 8.dp, vertical = 4.dp)
                                .testTag("zone_chip_${z.group.id}")
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(8.dp)
                                    .clip(CircleShape)
                                    .background(if (z.isActive) zoneColor else Color.Gray)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(z.group.titleFa, style = MaterialTheme.typography.labelMedium, color = palette.textPrimary)
                            Spacer(modifier = Modifier.width(4.dp))
                            IconButton(
                                onClick = { editingZone = z },
                                modifier = Modifier.size(28.dp)
                            ) {
                                Icon(Icons.Filled.Tune, contentDescription = "تنظیم کادر ${z.group.titleFa}", tint = zoneColor, modifier = Modifier.size(16.dp))
                            }
                        }
                    }
                }

                // Mode-specific primary action bar
                if (captureMode == CaptureMode.CAMERA) {
                    if (isCameraSetupExpanded) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                            Button(
                                onClick = {
                                    isDrawMode = false
                                    isCameraSetupExpanded = false
                                    viewModel.setLiveOcrRunning(true)
                                },
                                enabled = permissions.hasCamera,
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = palette.accent,
                                    contentColor = Color.Black
                                ),
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier.weight(1.5f).testTag("confirm_camera_boxes_btn")
                            ) {
                                Icon(Icons.Filled.Check, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("تایید کادر و شروع ترجمه", fontWeight = FontWeight.Bold)
                            }

                            OutlinedButton(
                                onClick = { isDrawMode = !isDrawMode },
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(Icons.Filled.CropFree, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text(if (isDrawMode) "حالت رسم: فعال" else "رسم کادر")
                            }
                        }
                    } else {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                            Button(
                                onClick = { viewModel.setLiveOcrRunning(!isLiveOcrRunning) },
                                enabled = permissions.hasCamera,
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = if (isLiveOcrRunning) AlertRed else palette.accent,
                                    contentColor = if (isLiveOcrRunning) Color.White else Color.Black
                                ),
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier.weight(1.3f).testTag("camera_ocr_toggle_btn")
                            ) {
                                Icon(if (isLiveOcrRunning) Icons.Filled.Stop else Icons.Filled.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(if (isLiveOcrRunning) "توقف ترجمه" else "ادامه ترجمه", fontWeight = FontWeight.Bold)
                            }

                            OutlinedButton(
                                onClick = { isCameraSetupExpanded = true },
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier.weight(1f).testTag("recalibrate_camera_boxes_btn")
                            ) {
                                Icon(Icons.Filled.CropFree, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("تنظیم کادر")
                            }
                        }
                    }
                }
                }
            }

            if (isExpanded) {
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                ) {
                    workspaceContent(
                        Modifier
                            .weight(1.45f)
                            .fillMaxHeight()
                    )
                    controlPanelContent(
                        Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .verticalScroll(rememberScrollState())
                    )
                }
            } else {
                workspaceContent(
                    Modifier
                        .weight(1f)
                        .fillMaxWidth()
                )
                controlPanelContent(Modifier.fillMaxWidth())
            }
        }
    }

    editingZone?.let { activeZone ->
        val freshZone = zones.firstOrNull { it.id == activeZone.id } ?: activeZone
        ZoneSettingsDialog(
            zone = freshZone,
            onUpdate = { transform -> viewModel.updateZone(freshZone.id, transform) },
            onDismiss = { editingZone = null }
        )
    }

    if (showQuickTestDialog) {
        AlertDialog(
            onDismissRequest = { showQuickTestDialog = false },
            title = { Text("تست دستی ترجمه و ارسال به TV/TTS") },
            text = {
                OutlinedTextField(
                    value = manualEnglishInput,
                    onValueChange = { manualEnglishInput = it },
                    label = { Text("متن انگلیسی بازی (مثلاً: Watch your back, Master Chief!)") },
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        val txt = manualEnglishInput
                        showQuickTestDialog = false
                        scope.launch { viewModel.translateManualTestInput(txt) }
                    }
                ) { Text("ترجمه و ارسال") }
            },
            dismissButton = {
                TextButton(onClick = { showQuickTestDialog = false }) { Text("انصراف") }
            }
        )
    }

    if (showXsubLibrary) {
        XsubLibraryDialog(
            engineState = xsubEngineState,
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

@Composable
private fun CameraOcrWorkspace(
    viewModel: MainViewModel,
    zones: List<ZoneConfig>,
    selectedZoneId: Int,
    isLiveOcrRunning: Boolean,
    isDrawMode: Boolean,
    isSetupExpanded: Boolean,
    activeSubtitles: Map<ZoneGroup, String>,
    historyEntries: List<TranslationHistoryEntity>,
    settings: com.example.model.AppSettingsState,
    onSelectZone: (Int) -> Unit,
    onToggleSetupExpanded: (Boolean) -> Unit
) {
    val palette = LocalXboxThemeColors.current
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val analyzerExecutor = remember { Executors.newSingleThreadExecutor() }
    val previewView = remember {
        PreviewView(context).apply {
            implementationMode = PreviewView.ImplementationMode.COMPATIBLE
            scaleType = PreviewView.ScaleType.FIT_CENTER
        }
    }

    var cameraStatusError by remember { mutableStateOf<String?>(null) }
    var boundCamera by remember { mutableStateOf<Camera?>(null) }
    var focusReticleOffset by remember { mutableStateOf<Offset?>(null) }
    var focusReticleSeq by remember { mutableIntStateOf(0) }
    val topInsetDp = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()

    fun triggerPointFocus(x: Float, y: Float, showReticle: Boolean = true) {
        val cam = boundCamera ?: return
        if (previewView.width <= 0 || previewView.height <= 0) return
        val clampedX = x.coerceIn(1f, (previewView.width - 1).coerceAtLeast(1).toFloat())
        val clampedY = y.coerceIn(1f, (previewView.height - 1).coerceAtLeast(1).toFloat())
        if (showReticle) {
            focusReticleOffset = Offset(clampedX, clampedY)
            focusReticleSeq += 1
        }
        runCatching {
            val pt = previewView.meteringPointFactory.createPoint(clampedX, clampedY, 0.18f)
            val action = FocusMeteringAction.Builder(
                pt,
                FocusMeteringAction.FLAG_AF or FocusMeteringAction.FLAG_AE
            )
                .setAutoCancelDuration(3, TimeUnit.SECONDS)
                .build()
            cam.cameraControl.startFocusAndMetering(action)
        }
    }

    fun triggerActiveZoneFocus() {
        val cam = boundCamera ?: return
        if (previewView.width <= 0 || previewView.height <= 0) return
        val primaryZone = zones.firstOrNull { it.isActive && it.group == ZoneGroup.SUBTITLE }
            ?: zones.firstOrNull { it.isActive }
        val targetX = if (primaryZone != null) {
            ((primaryZone.xPercent + primaryZone.widthPercent / 2f).coerceIn(0.1f, 0.9f)) * previewView.width
        } else {
            previewView.width / 2f
        }
        val targetY = if (primaryZone != null) {
            ((primaryZone.yPercent + primaryZone.heightPercent / 2f).coerceIn(0.1f, 0.9f)) * previewView.height
        } else {
            previewView.height * 0.55f
        }
        triggerPointFocus(targetX, targetY, showReticle = isSetupExpanded)
    }

    LaunchedEffect(focusReticleSeq) {
        if (focusReticleOffset != null) {
            delay(1100L)
            focusReticleOffset = null
        }
    }

    DisposableEffect(lifecycleOwner) {
        val future = ProcessCameraProvider.getInstance(context)
        val listener = Runnable {
            try {
                val provider = future.get()
                // Let CameraX natively manage hardware continuous autofocus (CONTROL_AF_MODE_CONTINUOUS_PICTURE)
                // without Camera2Interop overrides that block FocusMeteringControl transitions.
                val preview = Preview.Builder()
                    .build()
                    .also {
                        it.setSurfaceProvider(previewView.surfaceProvider)
                    }

                val resSelector = ResolutionSelector.Builder()
                    .setResolutionStrategy(
                        ResolutionStrategy(
                            android.util.Size(960, 540),
                            ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER
                        )
                    )
                    .build()

                val analysis = ImageAnalysis.Builder()
                    .setResolutionSelector(resSelector)
                    .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888)
                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                    .build()
                    .also { imgAnalysis ->
                        imgAnalysis.setAnalyzer(analyzerExecutor) { proxy ->
                            viewModel.analyzeCameraImageProxy(proxy)
                        }
                    }
                provider.unbindAll()
                val camera = provider.bindToLifecycle(
                    lifecycleOwner,
                    CameraSelector.DEFAULT_BACK_CAMERA,
                    preview,
                    analysis
                )
                boundCamera = camera
                cameraStatusError = null
            } catch (e: Exception) {
                cameraStatusError = "امکان راه‌اندازی دوربین وجود ندارد (DEVICE_REQUIRED): ${e.message ?: "خطای سخت‌افزاری"}"
            }
        }
        future.addListener(listener, ContextCompat.getMainExecutor(context))

        onDispose {
            boundCamera = null
            try {
                val provider = future.get()
                provider.unbindAll()
            } catch (_: Exception) {
            }
            analyzerExecutor.shutdownNow()
        }
    }

    // Ensure native continuous autofocus (CAF) is cleanly unlocked whenever camera binds or viewport layout changes
    LaunchedEffect(boundCamera, isSetupExpanded) {
        val cam = boundCamera ?: return@LaunchedEffect
        delay(350L)
        runCatching {
            cam.cameraControl.cancelFocusAndMetering()
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .animateContentSize()
    ) {
        // Camera Viewport: Fullscreen in Calibration Setup Mode, compact PiP strip in TranslaCat Reading Mode
        val cameraContainerModifier = if (isSetupExpanded) {
            Modifier
                .weight(1f)
                .fillMaxWidth()
        } else {
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp)
                .height(112.dp)
                .clip(RoundedCornerShape(16.dp))
                .border(1.dp, palette.accent.copy(alpha = 0.6f), RoundedCornerShape(16.dp))
        }

        BoxWithConstraints(modifier = cameraContainerModifier) {
            val boxW = constraints.maxWidth.toFloat().coerceAtLeast(1f)
            val boxH = constraints.maxHeight.toFloat().coerceAtLeast(1f)

            LaunchedEffect(topInsetDp, boxH) {
                viewModel.updateSystemInsetFractions(topFraction = 0.02f, bottomFraction = 0.02f)
            }

            AndroidView(
                factory = { previewView },
                modifier = Modifier
                    .fillMaxSize()
                    .pointerInput(boundCamera) {
                        detectTapGestures { offset ->
                            triggerPointFocus(offset.x, offset.y, showReticle = true)
                        }
                    }
            )

            if (!isSetupExpanded) {
                // Mini camera status chip overlay (tapping refocuses or expands calibration back)
                Row(
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .fillMaxWidth()
                        .background(Color(0x99080B10))
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Icon(
                            Icons.Filled.CenterFocusStrong,
                            contentDescription = "فوکوس خودکار فعال",
                            tint = palette.accent,
                            modifier = Modifier.size(16.dp)
                        )
                        Text(
                            text = if (isLiveOcrRunning) "فوکوس خودکار پیوسته فعال" else "دوربین آماده اسکن",
                            style = MaterialTheme.typography.labelSmall,
                            color = Color.White
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = "فوکوس مجدد",
                            style = MaterialTheme.typography.labelSmall,
                            color = Color.White,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .background(Color.White.copy(alpha = 0.14f))
                                .clickable { triggerActiveZoneFocus() }
                                .padding(horizontal = 6.dp, vertical = 2.dp)
                                .testTag("camera_refocus_btn")
                        )
                        Text(
                            text = "ویرایش کادرها",
                            style = MaterialTheme.typography.labelSmall,
                            color = palette.accent,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .clickable { onToggleSetupExpanded(true) }
                                .padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }
                }
            }

            if (cameraStatusError != null) {
                Box(
                    modifier = Modifier
                        .align(Alignment.Center)
                        .padding(14.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(Color(0xDD101622))
                        .padding(12.dp)
                ) {
                    Text(cameraStatusError!!, color = AlertRed, style = MaterialTheme.typography.bodySmall)
                }
            }

            if (isSetupExpanded) {
                var drawStart by remember { mutableStateOf<Offset?>(null) }
                var drawEnd by remember { mutableStateOf<Offset?>(null) }

                Canvas(
                    modifier = Modifier
                        .fillMaxSize()
                        .pointerInput(isDrawMode, selectedZoneId, boxW, boxH, boundCamera) {
                            if (isDrawMode) {
                                detectDragGestures(
                                    onDragStart = { start ->
                                        drawStart = start
                                        drawEnd = start
                                    },
                                    onDrag = { change, _ ->
                                        change.consume()
                                        drawEnd = change.position
                                    },
                                    onDragEnd = {
                                        val s = drawStart
                                        val e = drawEnd
                                        if (s != null && e != null) {
                                            val left = (minOf(s.x, e.x) / boxW).coerceIn(0f, 0.85f)
                                            val top = (minOf(s.y, e.y) / boxH).coerceIn(0f, 0.85f)
                                            val w = (kotlin.math.abs(e.x - s.x) / boxW).coerceIn(0.15f, 1f - left)
                                            val h = (kotlin.math.abs(e.y - s.y) / boxH).coerceIn(0.08f, 1f - top)
                                            viewModel.updateZone(selectedZoneId) {
                                                it.copy(isActive = true, xPercent = left, yPercent = top, widthPercent = w, heightPercent = h)
                                            }
                                        }
                                        drawStart = null
                                        drawEnd = null
                                    }
                                )
                            } else {
                                detectTapGestures { offset ->
                                    triggerPointFocus(offset.x, offset.y, showReticle = true)
                                }
                            }
                        }
                ) {
                    drawRect(color = Color.Black.copy(alpha = 0.25f))

                    zones.filter { it.isActive }.forEach { z ->
                        val x = z.xPercent * size.width
                        val y = z.yPercent * size.height
                        val w = z.widthPercent * size.width
                        val h = z.heightPercent * size.height
                        val zColor = Color(z.group.defaultColorHex)
                        val isSel = z.id == selectedZoneId

                        drawRect(
                            color = zColor.copy(alpha = if (isSel) 0.16f else 0.08f),
                            topLeft = Offset(x, y),
                            size = Size(w, h)
                        )
                        drawRect(
                            color = zColor,
                            topLeft = Offset(x, y),
                            size = Size(w, h),
                            style = Stroke(width = if (isSel) 5f else 3f)
                        )
                    }

                    if (drawStart != null && drawEnd != null) {
                        val s = drawStart!!
                        val e = drawEnd!!
                        drawRect(
                            color = Color.White,
                            topLeft = Offset(minOf(s.x, e.x), minOf(s.y, e.y)),
                            size = Size(kotlin.math.abs(e.x - s.x), kotlin.math.abs(e.y - s.y)),
                            style = Stroke(width = 4f)
                        )
                    }

                    focusReticleOffset?.let { center ->
                        drawCircle(
                            color = palette.accent,
                            radius = 44f,
                            center = center,
                            style = Stroke(width = 3.5f)
                        )
                    }
                }

                if (!isDrawMode) {
                    val currentDensity = LocalDensity.current.density.coerceAtLeast(1f)
                    zones.filter { it.isActive }.forEach { z ->
                        val xPx = (z.xPercent * boxW).toInt()
                        val yPx = (z.yPercent * boxH).toInt()
                        val wPx = (z.widthPercent * boxW).toInt().coerceAtLeast(72)
                        val hPx = (z.heightPercent * boxH).toInt().coerceAtLeast(54)
                        val zColor = Color(z.group.defaultColorHex)

                        Box(
                            modifier = Modifier
                                .offset { IntOffset(xPx, yPx) }
                                .size(width = (wPx / currentDensity).dp, height = (hPx / currentDensity).dp)
                                .pointerInput(z.id, boxW, boxH) {
                                    detectDragGestures { change, dragAmount ->
                                        change.consume()
                                        onSelectZone(z.id)
                                        viewModel.updateZone(z.id) { cur ->
                                            val nextX = (cur.xPercent + dragAmount.x / boxW).coerceIn(0f, 1f - cur.widthPercent)
                                            val nextY = (cur.yPercent + dragAmount.y / boxH).coerceIn(0f, 1f - cur.heightPercent)
                                            cur.copy(xPercent = nextX, yPercent = nextY)
                                        }
                                    }
                                }
                        ) {
                            Text(
                                text = z.group.titleFa + if (isLiveOcrRunning) " ●" else "",
                                color = Color.Black,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier
                                    .align(Alignment.TopStart)
                                    .clip(RoundedCornerShape(bottomEnd = 8.dp))
                                    .background(zColor)
                                    .padding(horizontal = 6.dp, vertical = 2.dp)
                            )

                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier
                                    .align(Alignment.BottomEnd)
                                    .size(28.dp)
                                    .clip(CircleShape)
                                    .background(zColor)
                                    .pointerInput(z.id, boxW, boxH) {
                                        detectDragGestures { change, dragAmount ->
                                            change.consume()
                                            viewModel.updateZone(z.id) { cur ->
                                                val nw = (cur.widthPercent + dragAmount.x / boxW).coerceIn(0.14f, 1f - cur.xPercent)
                                                val nh = (cur.heightPercent + dragAmount.y / boxH).coerceIn(0.08f, 1f - cur.yPercent)
                                                cur.copy(widthPercent = nw, heightPercent = nh)
                                            }
                                        }
                                    }
                            ) {
                                Text("↘", color = Color.Black, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
            }
        }

        // TranslaCat Large Live Target Language Pre-Translation Reader Panel when calibrated & collapsed
        if (!isSetupExpanded) {
            val activeTargetOpt = TargetLanguageOption.fromValue(settings.targetLanguage)
            GlassCard(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 4.dp)
                    .testTag("camera_translation_theater")
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "نمای بزرگ پیش‌ترجمه زنده (${activeTargetOpt.titleFa})",
                            style = MaterialTheme.typography.titleMedium,
                            color = palette.accent,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = if (isLiveOcrRunning) "زنده ●" else "متوقف",
                            style = MaterialTheme.typography.labelMedium,
                            color = if (isLiveOcrRunning) palette.accent else SubtitleYellow
                        )
                    }

                    // Active Live Subtitles Highlight Box
                    val liveLines = activeSubtitles.entries
                        .filter { (grp, txt) -> txt.isNotBlank() && zones.any { it.group == grp && it.isActive } }
                    if (liveLines.isNotEmpty()) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .background(Color(settings.phoneBoxBgColorHex).copy(alpha = settings.phoneBoxBgOpacity.coerceAtLeast(0.75f)))
                                .border(1.dp, palette.accent.copy(alpha = 0.7f), RoundedCornerShape(14.dp))
                                .padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            liveLines.forEach { (grp, txt) ->
                                Text(
                                    text = if (grp == ZoneGroup.SUBTITLE) txt else "${grp.titleFa}: $txt",
                                    fontFamily = settings.phoneBoxFont.toComposeFontFamily(),
                                    fontSize = maxOf(settings.phoneBoxFontSizeSp, 20f).sp,
                                    lineHeight = (maxOf(settings.phoneBoxFontSizeSp, 20f) * 1.48f).sp,
                                    color = Color(settings.phoneBoxTextColorHex),
                                    fontWeight = FontWeight.SemiBold,
                                    textAlign = TextAlign.Start,
                                    modifier = Modifier.fillMaxWidth()
                                )
                            }
                        }
                    } else {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .background(palette.surface)
                                .padding(18.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = if (isLiveOcrRunning) {
                                    "دوربین کوچک با فوکوس خودکار در حال پایش متن انگلیسی بازی است..."
                                } else {
                                    "برای شروع دریافت متن، دکمه «ادامه ترجمه» را لمس کنید."
                                },
                                style = MaterialTheme.typography.bodyMedium,
                                color = palette.textSecondary,
                                textAlign = TextAlign.Center
                            )
                        }
                    }

                    // Recent rolling translated stream for seamless reading
                    if (historyEntries.isNotEmpty()) {
                        Text(
                            text = "ترجمه‌های اخیر:",
                            style = MaterialTheme.typography.labelMedium,
                            color = palette.textSecondary
                        )
                        LazyColumn(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            items(historyEntries.take(8), key = { it.id }) { item ->
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(palette.surface)
                                        .padding(horizontal = 12.dp, vertical = 8.dp)
                                ) {
                                    Text(
                                        text = item.translatedText,
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = palette.textPrimary
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CameraPermissionPromptCard(
    onRequest: () -> Unit,
    onOpenSettings: () -> Unit
) {
    val palette = LocalXboxThemeColors.current
    Column(
        modifier = Modifier.fillMaxSize().padding(24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        GlassCard(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier.padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Icon(Icons.Filled.CameraAlt, contentDescription = null, tint = palette.accent, modifier = Modifier.size(44.dp))
                Text("نیازمند دسترسی دوربین", style = MaterialTheme.typography.titleMedium, color = palette.textPrimary)
                Text(
                    "برای خواندن زیرنویس و متون بازی از صفحه تلویزیون یا مانیتور با دوربین، لطفاً مجوز دوربین را صادر کنید.",
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.textSecondary,
                    textAlign = TextAlign.Center
                )
                Button(onClick = onRequest, shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth()) {
                    Text("اعطای مجوز دوربین")
                }
                OutlinedButton(onClick = onOpenSettings, shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth()) {
                    Text("باز کردن تنظیمات سیستم")
                }
            }
        }
    }
}

@Composable
private fun RemotePlayWorkspaceCard(
    title: String,
    description: String,
    primaryActionLabel: String,
    onPrimaryAction: () -> Unit,
    secondaryActionLabel: String,
    onSecondaryAction: () -> Unit,
    isCapturing: Boolean,
    isBubbleRunning: Boolean,
    onStartCapture: () -> Unit,
    onOpenFloatingZoneEditor: () -> Unit,
    onStopAll: () -> Unit
) {
    val palette = LocalXboxThemeColors.current
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        GlassCard(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.Filled.Gamepad, contentDescription = null, tint = palette.accent)
                    Text(title, style = MaterialTheme.typography.titleMedium, color = palette.textPrimary)
                }
                Text(description, style = MaterialTheme.typography.bodyMedium, color = palette.textSecondary)

                Button(
                    onClick = onPrimaryAction,
                    colors = ButtonDefaults.buttonColors(containerColor = palette.accent, contentColor = Color.Black),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(primaryActionLabel, fontWeight = FontWeight.Bold)
                }

                OutlinedButton(onClick = onSecondaryAction, shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth()) {
                    Text(secondaryActionLabel)
                }
            }
        }

        ScreenCaptureControlCard(
            isCapturing = isCapturing,
            isBubbleRunning = isBubbleRunning,
            screenCapErr = null,
            onStartCapture = onStartCapture,
            onOpenFloatingZoneEditor = onOpenFloatingZoneEditor,
            onStopAll = onStopAll
        )
    }
}

@Composable
private fun FreeScreenCaptureWorkspace(
    zones: List<ZoneConfig>,
    selectedZoneId: Int,
    isCapturing: Boolean,
    isBubbleRunning: Boolean,
    screenCapErr: String?,
    onSelectZone: (Int) -> Unit,
    onUpdateZone: (Int, (ZoneConfig) -> ZoneConfig) -> Unit,
    onStartCapture: () -> Unit,
    onOpenFloatingZoneEditor: () -> Unit,
    onStopAll: () -> Unit
) {
    val palette = LocalXboxThemeColors.current
    val density = LocalDensity.current.density.coerceAtLeast(1f)
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        ScreenCaptureControlCard(
            isCapturing = isCapturing,
            isBubbleRunning = isBubbleRunning,
            screenCapErr = screenCapErr,
            onStartCapture = onStartCapture,
            onOpenFloatingZoneEditor = onOpenFloatingZoneEditor,
            onStopAll = onStopAll
        )

        Text(
            "پیش‌نمایش و تنظیم سریع کادرهای استخراج متن (عمودی و افقی خودکار تطبیق می‌یابد):",
            style = MaterialTheme.typography.titleSmall,
            color = palette.textPrimary
        )

        BoxWithConstraints(
            modifier = Modifier
                .fillMaxWidth()
                .testTag("free_capture_zone_editor_host")
        ) {
            val isLandscapeBox = maxWidth > 500.dp
            val editorHeight = if (isLandscapeBox) 210.dp else 260.dp

            BoxWithConstraints(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(editorHeight)
                    .clip(RoundedCornerShape(14.dp))
                    .background(palette.surface)
                    .border(1.dp, palette.border, RoundedCornerShape(14.dp))
                    .testTag("free_capture_zone_editor")
            ) {
                val boxW = constraints.maxWidth.toFloat().coerceAtLeast(1f)
                val boxH = constraints.maxHeight.toFloat().coerceAtLeast(1f)

                Canvas(modifier = Modifier.fillMaxSize()) {
                    zones.filter { it.isActive }.forEach { z ->
                        val zColor = Color(z.group.defaultColorHex)
                        val isSel = z.id == selectedZoneId
                        drawRect(
                            color = zColor.copy(alpha = if (isSel) 0.24f else 0.10f),
                            topLeft = Offset(z.xPercent * size.width, z.yPercent * size.height),
                            size = Size(z.widthPercent * size.width, z.heightPercent * size.height)
                        )
                        drawRect(
                            color = zColor,
                            topLeft = Offset(z.xPercent * size.width, z.yPercent * size.height),
                            size = Size(z.widthPercent * size.width, z.heightPercent * size.height),
                            style = Stroke(width = if (isSel) 5f else 2.5f)
                        )
                    }
                }

                zones.filter { it.isActive }.forEach { z ->
                    val xPx = (z.xPercent * boxW).toInt()
                    val yPx = (z.yPercent * boxH).toInt()
                    val wDp = ((z.widthPercent * boxW) / density).dp.coerceAtLeast(56.dp)
                    val hDp = ((z.heightPercent * boxH) / density).dp.coerceAtLeast(42.dp)
                    val zColor = Color(z.group.defaultColorHex)

                    Box(
                        modifier = Modifier
                            .offset { IntOffset(xPx, yPx) }
                            .size(width = wDp, height = hDp)
                            .pointerInput(z.id, boxW, boxH) {
                                detectDragGestures { change, dragAmount ->
                                    change.consume()
                                    onSelectZone(z.id)
                                    onUpdateZone(z.id) { cur ->
                                        val nextX = (cur.xPercent + dragAmount.x / boxW).coerceIn(0f, 1f - cur.widthPercent)
                                        val nextY = (cur.yPercent + dragAmount.y / boxH).coerceIn(0f, 1f - cur.heightPercent)
                                        cur.copy(xPercent = nextX, yPercent = nextY)
                                    }
                                }
                            }
                    ) {
                        Text(
                            text = "✥ ${z.group.titleFa}",
                            color = Color.Black,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier
                                .align(Alignment.TopStart)
                                .clip(RoundedCornerShape(bottomEnd = 8.dp))
                                .background(zColor)
                                .padding(horizontal = 6.dp, vertical = 2.dp)
                        )

                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .align(Alignment.BottomEnd)
                                .size(28.dp)
                                .clip(CircleShape)
                                .background(zColor)
                                .pointerInput(z.id, boxW, boxH) {
                                    detectDragGestures { change, dragAmount ->
                                        change.consume()
                                        onSelectZone(z.id)
                                        onUpdateZone(z.id) { cur ->
                                            val nw = (cur.widthPercent + dragAmount.x / boxW).coerceIn(0.14f, 1f - cur.xPercent)
                                            val nh = (cur.heightPercent + dragAmount.y / boxH).coerceIn(0.10f, 1f - cur.yPercent)
                                            cur.copy(widthPercent = nw, heightPercent = nh)
                                        }
                                    }
                                }
                        ) {
                            Text("↘", color = Color.Black, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        }

        val activeSel = zones.firstOrNull { it.id == selectedZoneId }
        if (activeSel != null) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .glassSurface(cornerRadius = 12.dp, fillAlpha = 0.45f)
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    "کادر انتخاب‌شده: ${activeSel.group.titleFa}",
                    style = MaterialTheme.typography.bodyMedium,
                    color = Color(activeSel.group.defaultColorHex),
                    fontWeight = FontWeight.SemiBold
                )
                Switch(
                    checked = activeSel.isActive,
                    onCheckedChange = { c -> onUpdateZone(activeSel.id) { it.copy(isActive = c) } }
                )
            }
        }
    }
}

@Composable
private fun ScreenCaptureControlCard(
    isCapturing: Boolean,
    isBubbleRunning: Boolean,
    screenCapErr: String?,
    onStartCapture: () -> Unit,
    onOpenFloatingZoneEditor: () -> Unit,
    onStopAll: () -> Unit
) {
    val palette = LocalXboxThemeColors.current
    GlassCard(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(Icons.AutoMirrored.Filled.ScreenShare, contentDescription = null, tint = palette.secondary)
                Text("ثبت زنده صفحه اندروید (MediaProjection)", style = MaterialTheme.typography.titleMedium, color = palette.textPrimary)
            }
            Text(
                text = if (isCapturing) {
                    "ضبط صفحه، استخراج متن زنده و خوانش صوتی در پس‌زمینه فعال است (دکمه شناور: ${if (isBubbleRunning) "روشن" else "خاموش"})."
                } else {
                    "با فشردن دکمه زیر، دسترسی MediaProjection برای خواندن زیرنویس بازی در پس‌زمینه (حالت عمودی و افقی) و ارسال به تلویزیون فعال می‌شود."
                },
                style = MaterialTheme.typography.bodySmall,
                color = if (isCapturing) palette.accent else palette.textSecondary
            )

            screenCapErr?.let { err ->
                Text(err, style = MaterialTheme.typography.bodySmall, color = AlertRed)
            }

            OutlinedButton(
                onClick = onOpenFloatingZoneEditor,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth().testTag("edit_floating_zones_btn")
            ) {
                Icon(Icons.Filled.OpenWith, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text("تنظیم کادرها مستقیم روی صفحه بازی (شناور)")
            }

            if (isCapturing || isBubbleRunning) {
                Button(
                    onClick = onStopAll,
                    colors = ButtonDefaults.buttonColors(containerColor = AlertRed, contentColor = Color.White),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth().testTag("stop_capture_bubble_btn")
                ) {
                    Icon(Icons.Filled.Stop, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("توقف ثبت صفحه و بستن دکمه شناور", fontWeight = FontWeight.Bold)
                }
            } else {
                Button(
                    onClick = onStartCapture,
                    colors = ButtonDefaults.buttonColors(containerColor = palette.secondary, contentColor = Color.Black),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth().testTag("start_screen_capture_btn")
                ) {
                    Icon(Icons.Filled.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("شروع ثبت صفحه + دکمه شناور XboxSub", fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

private fun openBrowserUrl(context: Context, url: String) {
    try {
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) })
    } catch (e: Exception) {
        Toast.makeText(context, "خطا در باز کردن مرورگر: ${e.message}", Toast.LENGTH_LONG).show()
    }
}

private fun launchAppOrWarn(context: Context, pkg: String, missingMsg: String) {
    val launch = context.packageManager.getLaunchIntentForPackage(pkg)
    if (launch != null) {
        launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(launch)
    } else {
        Toast.makeText(context, missingMsg, Toast.LENGTH_LONG).show()
    }
}

private fun tryLaunchAny(context: Context, pkgs: List<String>): Boolean {
    for (p in pkgs) {
        val intent = context.packageManager.getLaunchIntentForPackage(p)
        if (intent != null) {
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
            return true
        }
    }
    return false
}
