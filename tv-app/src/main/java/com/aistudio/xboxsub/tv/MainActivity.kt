package com.aistudio.xboxsub.tv

import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.text.format.Formatter
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BatteryAlert
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Tv
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.NavigationRailItemDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.net.Inet4Address

class MainActivity : ComponentActivity() {

    private lateinit var wakeLockManager: TvWakeLockManager
    private lateinit var prefsStore: TvPreferencesStore

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        prefsStore = TvPreferencesStore(this)
        wakeLockManager = TvWakeLockManager(this).apply {
            if (prefsStore.isWakeLockPreferred()) {
                acquireWakeLock()
            }
            setKeepScreenOn(window, true)
        }

        val appCtx = applicationContext
        TvReceiverManager.onLaunchRequested = {
            runCatching {
                if (TvOverlayService.canDrawOverlay(appCtx) && prefsStore.isAutoOverlayEnabled()) {
                    TvOverlayService.startOverlay(appCtx)
                }
            }
        }
        TvReceiverManager.onForceOverlayStartRequested = {
            runCatching {
                prefsStore.setAutoOverlayEnabled(true)
                if (TvOverlayService.canDrawOverlay(appCtx)) {
                    TvOverlayService.startOverlay(appCtx)
                } else {
                    TvOverlayService.startBackgroundServer(appCtx)
                }
            }
        }
        TvReceiverManager.onOverlayStopRequested = {
            runCatching {
                prefsStore.setAutoOverlayEnabled(false)
                TvOverlayService.stopOverlay(appCtx)
            }
        }
        TvReceiverManager.startServer(appCtx)
        ensureOverlayActiveIfAllowed()

        setContent {
            val themePreset by TvReceiverManager.themePreset.collectAsState()
            TvAppTheme(preset = themePreset) {
                TvAppRoot(
                    prefsStore = prefsStore,
                    wakeLockManager = wakeLockManager
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        TvReceiverManager.startServer(applicationContext)
        ensureOverlayActiveIfAllowed()
    }

    private fun ensureOverlayActiveIfAllowed() {
        if (!prefsStore.isAutoOverlayEnabled()) {
            // Respect user's manual "Stop Overlay" choice completely — do NOT start TvOverlayService!
            return
        }
        if (TvOverlayService.canDrawOverlay(this)) {
            if (!TvReceiverManager.isOverlayServiceRunning.value) {
                TvOverlayService.startOverlay(applicationContext)
            }
        } else {
            TvOverlayService.startBackgroundServer(applicationContext)
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        // Only release Activity's own wakeLock; TvOverlayService maintains its own foreground WakeLock + WifiLock.
        wakeLockManager.releaseWakeLock()
    }
}

enum class TvTab(val titleFa: String, val icon: ImageVector) {
    LAYOUT_EDITOR("چیدمان ۴ گروه", Icons.Default.Tune),
    PROFILES("پروفایل بازی", Icons.Default.Bookmark),
    OVERLAY_HDMI("اورلی HDMI", Icons.Default.Layers),
    WAKELOCK_NETWORK("شبکه و تم", Icons.Default.Wifi)
}

@Composable
fun TvAppRoot(
    prefsStore: TvPreferencesStore,
    wakeLockManager: TvWakeLockManager
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val palette = LocalTvThemePalette.current

    var showWizard by remember {
        mutableStateOf(!prefsStore.isWizardCompleted() && !TvOverlayService.canDrawOverlay(context))
    }
    var selectedTab by remember { mutableStateOf(TvTab.LAYOUT_EDITOR) }
    var selectedGroup by remember { mutableStateOf(TvGroupType.SUBTITLE) }
    var toastMessage by remember { mutableStateOf<String?>(null) }

    fun showSavedToast(msg: String = "تغییرات ذخیره شد") {
        toastMessage = msg
        scope.launch {
            delay(2000)
            if (toastMessage == msg) toastMessage = null
        }
    }

    val isWakeLockActive by wakeLockManager.isWakeLockActive.collectAsState()
    val overlayStatusMessage by TvReceiverManager.overlayStatusMessage.collectAsState()

    val lifecycleOwner = LocalLifecycleOwner.current
    var tvIpAddress by remember { mutableStateOf(resolveDeviceIpv4(context)) }
    var hasOverlayPermission by remember { mutableStateOf(TvOverlayService.canDrawOverlay(context)) }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                hasOverlayPermission = TvOverlayService.canDrawOverlay(context)
                tvIpAddress = resolveDeviceIpv4(context)
                TvReceiverManager.startServer(context.applicationContext)
                if (hasOverlayPermission &&
                    prefsStore.isAutoOverlayEnabled() &&
                    !TvReceiverManager.isOverlayServiceRunning.value
                ) {
                    TvOverlayService.startOverlay(context)
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    BackHandler(enabled = selectedTab != TvTab.LAYOUT_EDITOR && !showWizard) {
        selectedTab = TvTab.LAYOUT_EDITOR
    }

    if (showWizard) {
        TvSetupWizard(
            tvIp = tvIpAddress,
            hasOverlayPermission = hasOverlayPermission,
            isWakeLockActive = isWakeLockActive,
            onRequestOverlayPermission = {
                TvOverlayService.openOverlayPermissionSettings(context)
            },
            onRequestBatteryExemption = {
                requestBatteryIgnore(context)
            },
            onRefreshPermissions = {
                hasOverlayPermission = TvOverlayService.canDrawOverlay(context)
                tvIpAddress = resolveDeviceIpv4(context)
                if (hasOverlayPermission && prefsStore.isAutoOverlayEnabled()) {
                    TvOverlayService.startOverlay(context)
                }
            },
            onCompleteWizard = {
                prefsStore.setWizardCompleted(true)
                if (TvOverlayService.canDrawOverlay(context) && prefsStore.isAutoOverlayEnabled()) {
                    TvOverlayService.startOverlay(context)
                }
                showWizard = false
            }
        )
        return
    }

    val bgBrush = remember(palette.accent, palette.secondary, palette.background) {
        Brush.radialGradient(
            colors = listOf(
                palette.accent.copy(alpha = 0.14f),
                palette.secondary.copy(alpha = 0.06f),
                palette.background
            )
        )
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(bgBrush)
    ) {
        Row(modifier = Modifier.fillMaxSize()) {
            // Responsive D-Pad Side NavigationRail for Android TV
            NavigationRail(
                containerColor = palette.surface.copy(alpha = 0.85f),
                contentColor = palette.textPrimary,
                modifier = Modifier.fillMaxHeight()
            ) {
                Spacer(modifier = Modifier.height(14.dp))
                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .background(Brush.linearGradient(listOf(palette.accent, palette.secondary)), CircleShape),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(Icons.Default.Tv, contentDescription = "XboxSub TV", tint = Color.Black, modifier = Modifier.size(24.dp))
                }
                Spacer(modifier = Modifier.height(18.dp))
                TvTab.entries.forEach { tab ->
                    val isSel = selectedTab == tab
                    NavigationRailItem(
                        selected = isSel,
                        onClick = { selectedTab = tab },
                        icon = { Icon(tab.icon, contentDescription = tab.titleFa) },
                        label = {
                            Text(
                                text = tab.titleFa,
                                fontSize = 11.sp,
                                fontWeight = if (isSel) FontWeight.Bold else FontWeight.Normal,
                                textAlign = TextAlign.Center
                            )
                        },
                        colors = NavigationRailItemDefaults.colors(
                            selectedIconColor = Color.Black,
                            selectedTextColor = palette.accent,
                            indicatorColor = palette.accent,
                            unselectedIconColor = palette.textSecondary,
                            unselectedTextColor = palette.textSecondary
                        )
                    )
                }
            }

            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
            ) {
                // Isolated StateFlow observer prevents incoming subtitle packets from recomposing the rail or editor
                TvStatusTopBarHost(
                    tvIp = tvIpAddress,
                    isWakeLockActive = isWakeLockActive,
                    hasOverlayPermission = hasOverlayPermission,
                    onRefreshPermission = { hasOverlayPermission = TvOverlayService.canDrawOverlay(context) },
                    prefsStore = prefsStore,
                    onTrigger45sTest = { TvReceiverManager.post45SecondTest(selectedGroup) },
                    onOpenWizard = { showWizard = true }
                )

                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                ) {
                    when (selectedTab) {
                        TvTab.LAYOUT_EDITOR -> {
                            val groupConfigs by TvReceiverManager.groupConfigs.collectAsState()
                            val profiles by TvReceiverManager.gameProfiles.collectAsState()
                            val activeProfileId by TvReceiverManager.activeProfileId.collectAsState()
                            val activeProfileName = remember(profiles, activeProfileId) {
                                profiles.firstOrNull { it.id == activeProfileId }?.name
                            }
                            TvSubtitleLayoutEditor(
                                groupConfigs = groupConfigs,
                                selectedGroup = selectedGroup,
                                activeProfileName = activeProfileName,
                                onSelectGroup = { selectedGroup = it },
                                onUpdateConfig = { grp, transform ->
                                    TvReceiverManager.updateGroupConfig(
                                        grp,
                                        persist = false,
                                        debouncePersist = true,
                                        transform = transform
                                    )
                                },
                                onApplyPreset = { preset ->
                                    TvReceiverManager.applyLayoutPreset(preset)
                                    showSavedToast("چیدمان ${preset.titleFa} اعمال شد")
                                },
                                onRestoreActiveProfile = {
                                    val restored = TvReceiverManager.restoreActiveProfile()
                                    if (restored != null) showSavedToast("پروفایل «${restored.name}» بازگردانی شد")
                                },
                                onOpenProfiles = { selectedTab = TvTab.PROFILES },
                                onSaveChanges = {
                                    TvReceiverManager.saveAllConfigs()
                                    showSavedToast("تغییرات ذخیره شد")
                                },
                                onResetGroup = { grp ->
                                    TvReceiverManager.resetGroup(grp)
                                    showSavedToast("گروه ${grp.titleFa} بازنشانی شد")
                                },
                                onTriggerTest = { grp ->
                                    TvReceiverManager.post45SecondTest(grp)
                                }
                            )
                        }

                        TvTab.PROFILES -> {
                            val profiles by TvReceiverManager.gameProfiles.collectAsState()
                            val activeProfileId by TvReceiverManager.activeProfileId.collectAsState()
                            TvGameProfilesPanel(
                                profiles = profiles,
                                activeProfileId = activeProfileId,
                                onApplyProfile = { id ->
                                    val p = TvReceiverManager.applyProfile(id)
                                    if (p != null) showSavedToast("پروفایل «${p.name}» اعمال شد")
                                },
                                onRestoreActiveProfile = {
                                    val p = TvReceiverManager.restoreActiveProfile()
                                    if (p != null) showSavedToast("پروفایل «${p.name}» بازگردانی شد")
                                },
                                onSaveNewProfile = { name, note ->
                                    val p = TvReceiverManager.saveCurrentAsProfile(name, note)
                                    if (p != null) showSavedToast("پروفایل «${p.name}» ذخیره شد")
                                },
                                onUpdateProfile = { id ->
                                    val p = TvReceiverManager.updateProfileWithCurrentSettings(id)
                                    if (p != null) showSavedToast("پروفایل «${p.name}» به‌روزرسانی شد")
                                },
                                onRenameProfile = { id, newName, newNote ->
                                    if (TvReceiverManager.renameProfile(id, newName, newNote)) {
                                        showSavedToast("نام پروفایل به «$newName» تغییر یافت")
                                    }
                                },
                                onDeleteProfile = { id ->
                                    if (TvReceiverManager.deleteProfile(id)) {
                                        showSavedToast("پروفایل حذف شد")
                                    }
                                }
                            )
                        }

                        TvTab.OVERLAY_HDMI -> {
                            val isOverlayRunning by TvReceiverManager.isOverlayServiceRunning.collectAsState()
                            TvOverlayPanel(
                                hasOverlayPermission = hasOverlayPermission,
                                isOverlayRunning = isOverlayRunning,
                                statusNotice = overlayStatusMessage,
                                onRefreshPermission = {
                                    hasOverlayPermission = TvOverlayService.canDrawOverlay(context)
                                    if (hasOverlayPermission) {
                                        TvReceiverManager.setOverlayStatusMessage(null)
                                    }
                                },
                                onRequestPermission = {
                                    TvOverlayService.openOverlayPermissionSettings(context)
                                },
                                onToggleOverlay = { enable ->
                                    prefsStore.setAutoOverlayEnabled(enable)
                                    if (enable) {
                                        hasOverlayPermission = TvOverlayService.canDrawOverlay(context)
                                        if (hasOverlayPermission) {
                                            TvOverlayService.startOverlay(context)
                                        } else {
                                            TvOverlayService.openOverlayPermissionSettings(context)
                                        }
                                    } else {
                                        TvOverlayService.stopOverlay(context)
                                    }
                                }
                            )
                        }

                        TvTab.WAKELOCK_NETWORK -> {
                            val connectionState by TvReceiverManager.connectionState.collectAsState()
                            val receivedCount by TvReceiverManager.receivedCount.collectAsState()
                            val themePreset by TvReceiverManager.themePreset.collectAsState()
                            TvWakeLockNetworkPanel(
                                tvIp = tvIpAddress,
                                port = TvHttpServer.boundPort,
                                isWakeLockActive = isWakeLockActive,
                                connectionState = connectionState,
                                receivedCount = receivedCount,
                                selectedTheme = themePreset,
                                onSelectTheme = { TvReceiverManager.setThemePreset(it) },
                                onToggleWakeLock = { enable ->
                                    prefsStore.setWakeLockPreferred(enable)
                                    if (enable) wakeLockManager.acquireWakeLock() else wakeLockManager.releaseWakeLock()
                                },
                                onRequestBatteryBypass = { requestBatteryIgnore(context) },
                                onRestartServer = {
                                    TvReceiverManager.stopServer()
                                    TvReceiverManager.startServer(context)
                                }
                            )
                        }
                    }
                }
            }
        }

        AnimatedVisibility(
            visible = !toastMessage.isNullOrBlank(),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 28.dp)
        ) {
            Surface(
                color = palette.accent,
                shape = MaterialTheme.shapes.small,
                border = BorderStroke(2.dp, Color.White),
                shadowElevation = 12.dp
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 22.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.Default.CheckCircle, contentDescription = null, tint = Color.Black, modifier = Modifier.size(20.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = toastMessage.orEmpty(),
                        color = Color.Black,
                        fontWeight = FontWeight.Black,
                        fontSize = 14.sp
                    )
                }
            }
        }

        AnimatedVisibility(
            visible = !overlayStatusMessage.isNullOrBlank() && toastMessage.isNullOrBlank(),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(horizontal = 32.dp, vertical = 22.dp)
        ) {
            Surface(
                color = palette.surface,
                shape = MaterialTheme.shapes.medium,
                border = BorderStroke(1.5.dp, SubtitleYellow),
                shadowElevation = 12.dp
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 18.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text(
                        text = overlayStatusMessage.orEmpty(),
                        color = SubtitleYellow,
                        fontWeight = FontWeight.Bold,
                        fontSize = 12.sp,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    TvFocusButton(
                        text = "بستن",
                        accentColor = palette.secondary,
                        onClick = { TvReceiverManager.setOverlayStatusMessage(null) }
                    )
                }
            }
        }
    }
}

@Composable
private fun TvStatusTopBarHost(
    tvIp: String,
    isWakeLockActive: Boolean,
    hasOverlayPermission: Boolean,
    onRefreshPermission: () -> Unit,
    prefsStore: TvPreferencesStore,
    onTrigger45sTest: () -> Unit,
    onOpenWizard: () -> Unit
) {
    val context = LocalContext.current
    val connectionState by TvReceiverManager.connectionState.collectAsState()
    val receivedCount by TvReceiverManager.receivedCount.collectAsState()
    val isOverlayRunning by TvReceiverManager.isOverlayServiceRunning.collectAsState()

    TvStatusTopBar(
        tvIp = tvIp,
        connectionState = connectionState,
        receivedCount = receivedCount,
        isWakeLockActive = isWakeLockActive,
        isOverlayRunning = isOverlayRunning,
        hasOverlayPermission = hasOverlayPermission,
        onToggleOverlayQuick = {
            if (isOverlayRunning) {
                prefsStore.setAutoOverlayEnabled(false)
                TvOverlayService.stopOverlay(context)
            } else {
                prefsStore.setAutoOverlayEnabled(true)
                onRefreshPermission()
                if (TvOverlayService.canDrawOverlay(context)) {
                    TvOverlayService.startOverlay(context)
                } else {
                    TvOverlayService.openOverlayPermissionSettings(context)
                }
            }
        },
        onTrigger45sTest = onTrigger45sTest,
        onOpenWizard = onOpenWizard
    )
}

@Composable
private fun TvStatusTopBar(
    tvIp: String,
    connectionState: TvConnectionState,
    receivedCount: Int,
    isWakeLockActive: Boolean,
    isOverlayRunning: Boolean,
    hasOverlayPermission: Boolean,
    onToggleOverlayQuick: () -> Unit,
    onTrigger45sTest: () -> Unit,
    onOpenWizard: () -> Unit
) {
    val palette = LocalTvThemePalette.current
    Surface(
        color = palette.surface,
        border = BorderStroke(1.dp, palette.border),
        shadowElevation = 8.dp,
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 18.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = "XboxSub TV v${TvHttpServer.APP_VERSION_NAME}",
                        style = MaterialTheme.typography.titleMedium.copy(color = palette.textPrimary)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Surface(
                        color = if (connectionState.isOnline) palette.accent.copy(alpha = 0.22f) else AlertRed.copy(alpha = 0.15f),
                        shape = RoundedCornerShape(6.dp),
                        border = BorderStroke(1.dp, if (connectionState.isOnline) palette.accent else AlertRed)
                    ) {
                        Text(
                            text = connectionState.titleFa,
                            color = if (connectionState.isOnline) palette.accent else AlertRed,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }
                }
                Text(
                    text = "$tvIp:${TvHttpServer.boundPort} • دریافتی: $receivedCount • ${if (isWakeLockActive) "WakeLock فعال" else "WakeLock خاموش"} • توسعه‌دهنده: مهدی کمالی",
                    style = MaterialTheme.typography.labelSmall.copy(
                        color = palette.textSecondary,
                        fontFamily = JetBrainsMonoFamily
                    )
                )
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TvFocusButton(
                    text = when {
                        !hasOverlayPermission -> "مجوز اورلی"
                        isOverlayRunning -> "اورلی: فعال ●"
                        else -> "اورلی: متوقف"
                    },
                    icon = Icons.Default.Layers,
                    accentColor = if (isOverlayRunning) palette.accent else AlertRed,
                    onClick = onToggleOverlayQuick
                )
                TvFocusButton(
                    text = "تست ۴۵ ثانیه",
                    icon = Icons.Default.PlayArrow,
                    accentColor = SubtitleYellow,
                    onClick = onTrigger45sTest
                )
                TvFocusButton(
                    text = "ویزارد",
                    accentColor = palette.secondary,
                    onClick = onOpenWizard
                )
            }
        }
    }
}

@Composable
private fun TvOverlayPanel(
    hasOverlayPermission: Boolean,
    isOverlayRunning: Boolean,
    statusNotice: String?,
    onRefreshPermission: () -> Unit,
    onRequestPermission: () -> Unit,
    onToggleOverlay: (Boolean) -> Unit
) {
    val palette = LocalTvThemePalette.current
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Card(
            colors = CardDefaults.cardColors(containerColor = palette.card),
            shape = MaterialTheme.shapes.medium,
            border = BorderStroke(1.5.dp, palette.secondary),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(20.dp)) {
                Text(
                    text = "سرویس اورلی شناور روی HDMI و برنامه‌ها (SYSTEM_ALERT_WINDOW)",
                    style = MaterialTheme.typography.titleMedium.copy(color = palette.textPrimary)
                )
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = "زیرنویس‌های ۴ گروه (زیرنویس، راهنما، هدف، آزاد) به‌صورت مستقل روی تصویر بازی‌های HDMI نمایش داده می‌شوند.",
                    style = MaterialTheme.typography.bodyMedium.copy(color = palette.textSecondary)
                )
            }
        }

        if (!statusNotice.isNullOrBlank()) {
            Card(
                colors = CardDefaults.cardColors(containerColor = palette.surface),
                shape = MaterialTheme.shapes.medium,
                border = BorderStroke(1.5.dp, SubtitleYellow),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = statusNotice,
                    color = SubtitleYellow,
                    fontWeight = FontWeight.Bold,
                    fontSize = 13.sp,
                    modifier = Modifier.padding(16.dp)
                )
            }
        }

        Card(
            colors = CardDefaults.cardColors(containerColor = palette.surface),
            shape = MaterialTheme.shapes.medium,
            border = BorderStroke(1.dp, palette.border),
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(20.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = if (hasOverlayPermission) "مجوز Overlay تایید شده است" else "نیازمند مجوز Display over other apps",
                        color = if (hasOverlayPermission) palette.accent else AlertRed,
                        fontWeight = FontWeight.Bold,
                        fontSize = 14.sp
                    )
                    Text(
                        text = "اگر تلویزیون منوی مستقیم مجوز ندارد، از اپ موبایل XboxSub (بخش ADB ← نصب یا فعال‌سازی مجوزها) آن را با یک کلیک فعال کنید.",
                        color = palette.textSecondary,
                        fontSize = 12.sp
                    )
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TvFocusButton(text = "بررسی مجدد", icon = Icons.Default.Refresh, accentColor = palette.textPrimary, onClick = onRefreshPermission)
                    if (!hasOverlayPermission) {
                        TvFocusButton(text = "باز کردن تنظیمات مجوز", accentColor = palette.secondary, onClick = onRequestPermission)
                    }
                }
            }
        }

        Card(
            colors = CardDefaults.cardColors(containerColor = palette.surface),
            shape = MaterialTheme.shapes.medium,
            border = BorderStroke(1.dp, palette.border),
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(20.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "وضعیت سرویس اورلی پس‌زمینه",
                        color = palette.textPrimary,
                        fontWeight = FontWeight.Bold,
                        fontSize = 14.sp
                    )
                    Text(
                        text = if (isOverlayRunning) "سرویس فعال و آماده نمایش روی خروجی HDMI است" else "سرویس متوقف است",
                        color = palette.textSecondary,
                        fontSize = 12.sp
                    )
                }

                Switch(
                    checked = isOverlayRunning,
                    onCheckedChange = onToggleOverlay,
                    colors = SwitchDefaults.colors(checkedThumbColor = palette.accent, checkedTrackColor = XboxGreen)
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TvWakeLockNetworkPanel(
    tvIp: String,
    port: Int,
    isWakeLockActive: Boolean,
    connectionState: TvConnectionState,
    receivedCount: Int,
    selectedTheme: TvThemePreset,
    onSelectTheme: (TvThemePreset) -> Unit,
    onToggleWakeLock: (Boolean) -> Unit,
    onRequestBatteryBypass: () -> Unit,
    onRestartServer: () -> Unit
) {
    val palette = LocalTvThemePalette.current
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Card(
            colors = CardDefaults.cardColors(containerColor = palette.card),
            shape = MaterialTheme.shapes.medium,
            border = BorderStroke(1.dp, palette.border),
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(20.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.BatteryAlert, contentDescription = null, tint = if (isWakeLockActive) palette.accent else SubtitleYellow)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(text = "قفل بیداری WakeLock و روشن نگه‌داشتن صفحه", color = palette.textPrimary, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                    }
                    Text(
                        text = "مانع از خوابیدن پردازنده و قطع دریافت زیرنویس هنگام بازی از روی HDMI می‌شود.",
                        color = palette.textSecondary,
                        fontSize = 12.sp
                    )
                }

                Switch(
                    checked = isWakeLockActive,
                    onCheckedChange = onToggleWakeLock,
                    colors = SwitchDefaults.colors(checkedThumbColor = palette.accent, checkedTrackColor = XboxGreen)
                )
            }
        }

        Card(
            colors = CardDefaults.cardColors(containerColor = palette.surface),
            shape = MaterialTheme.shapes.medium,
            border = BorderStroke(1.dp, palette.border),
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(20.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(text = "پروتکل HTTP محلی XboxSub TV", color = palette.textPrimary, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                    Text(
                        text = "IP: $tvIp • Port: $port • وضعیت: ${connectionState.titleFa} • بسته دریافتی: $receivedCount",
                        color = palette.secondary,
                        fontFamily = JetBrainsMonoFamily,
                        fontSize = 12.sp
                    )
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TvFocusButton(text = "معافیت باتری", accentColor = SubtitleYellow, onClick = onRequestBatteryBypass)
                    TvFocusButton(text = "راه‌اندازی مجدد سرور", icon = Icons.Default.Refresh, accentColor = palette.accent, onClick = onRestartServer)
                }
            }
        }

        Card(
            colors = CardDefaults.cardColors(containerColor = palette.card),
            shape = MaterialTheme.shapes.medium,
            border = BorderStroke(1.dp, palette.border),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.Palette, contentDescription = null, tint = palette.accent)
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = "تم یکپارچه Material 3 (همگام با گوشی)",
                        color = palette.textPrimary,
                        fontWeight = FontWeight.Bold,
                        fontSize = 14.sp
                    )
                }
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    TvThemePreset.entries.forEach { preset ->
                        TvOptionChip(
                            label = preset.titleFa,
                            selected = selectedTheme == preset,
                            accentColor = Color(preset.accentHex),
                            onClick = { onSelectTheme(preset) }
                        )
                    }
                }
            }
        }

        Card(
            colors = CardDefaults.cardColors(containerColor = palette.surface),
            shape = MaterialTheme.shapes.medium,
            border = BorderStroke(1.dp, palette.border),
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 14.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "XboxSub TV • توسعه‌دهنده: مهدی کمالی (Mahdi Kamali)",
                    color = palette.accent,
                    fontWeight = FontWeight.Bold,
                    fontSize = 13.sp
                )
                Text(
                    text = "v${TvHttpServer.APP_VERSION_NAME}",
                    color = palette.textSecondary,
                    fontFamily = JetBrainsMonoFamily,
                    fontSize = 12.sp
                )
            }
        }
    }
}

private fun requestBatteryIgnore(context: Context) {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return
    val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
    val alreadyExempt = runCatching { pm?.isIgnoringBatteryOptimizations(context.packageName) == true }.getOrDefault(false)
    if (alreadyExempt) {
        TvReceiverManager.setOverlayStatusMessage("معافیت باتری برای XboxSub TV از قبل فعال است.")
        return
    }
    val candidates = listOf(
        Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
            data = Uri.parse("package:${context.packageName}")
        },
        Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS),
        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}"))
    )
    for (intent in candidates) {
        val canResolve = runCatching { intent.resolveActivity(context.packageManager) != null }.getOrDefault(false)
        if (!canResolve) continue
        val launched = runCatching {
            context.startActivity(intent)
            true
        }.getOrDefault(false)
        if (launched) return
    }
    TvReceiverManager.setOverlayStatusMessage(
        "این تلویزیون صفحه مستقیم معافیت باتری ندارد؛ با نصب/فعال‌سازی از طریق ADB در اپ موبایل، معافیت باتری خودکار تنظیم می‌شود."
    )
}

private fun resolveDeviceIpv4(context: Context): String {
    try {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        for (net in cm.allNetworks) {
            val caps = cm.getNetworkCapabilities(net) ?: continue
            if (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
                caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
            ) {
                val lp = cm.getLinkProperties(net) ?: continue
                for (la in lp.linkAddresses) {
                    val addr = la.address
                    if (addr is Inet4Address && !addr.isLoopbackAddress) {
                        return addr.hostAddress ?: continue
                    }
                }
            }
        }
    } catch (_: Exception) {}

    try {
        val wm = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
        @Suppress("DEPRECATION")
        val ipInt = wm.connectionInfo.ipAddress
        if (ipInt != 0) {
            @Suppress("DEPRECATION")
            return Formatter.formatIpAddress(ipInt)
        }
    } catch (_: Exception) {}

    return "0.0.0.0"
}
