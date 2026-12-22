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
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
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
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.NavigationRailItemDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.net.Inet4Address
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {

    private lateinit var wakeLockManager: TvWakeLockManager
    private lateinit var prefsStore: TvPreferencesStore

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        prefsStore = TvPreferencesStore(this)
        wakeLockManager = TvWakeLockManager(this).apply {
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
            val themePreset by TvReceiverManager.themePreset.collectAsStateWithLifecycle()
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
        if (!prefsStore.isAutoOverlayEnabled()) return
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
        wakeLockManager.releaseWakeLock()
    }
}

enum class TvTab(val titleFa: String, val icon: ImageVector) {
    LAYOUT_EDITOR("چیدمان", TvIcons.Tune),
    PROFILES("پروفایل", TvIcons.Bookmark),
    OVERLAY_HDMI("اورلی", TvIcons.Layers),
    WAKELOCK_NETWORK("شبکه", TvIcons.Wifi)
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

    fun showSavedToast(msg: String = "ذخیره شد") {
        toastMessage = msg
        scope.launch {
            delay(1800)
            if (toastMessage == msg) toastMessage = null
        }
    }

    val isWakeLockActive by wakeLockManager.isWakeLockActive.collectAsStateWithLifecycle()
    val overlayStatusMessage by TvReceiverManager.overlayStatusMessage.collectAsStateWithLifecycle()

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
            onRequestOverlayPermission = { TvOverlayService.openOverlayPermissionSettings(context) },
            onRequestBatteryExemption = { requestBatteryIgnore(context) },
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

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(palette.background)
    ) {
        Row(modifier = Modifier.fillMaxSize()) {
            NavigationRail(
                containerColor = palette.surface,
                contentColor = palette.textPrimary,
                modifier = Modifier.fillMaxHeight()
            ) {
                Spacer(modifier = Modifier.height(14.dp))
                Surface(
                    color = palette.accent,
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier.size(38.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            TvIcons.Tv,
                            contentDescription = "XboxSub TV",
                            tint = Color.Black,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
                Spacer(modifier = Modifier.height(18.dp))
                TvTab.entries.forEach { tab ->
                    val isSel = selectedTab == tab
                    NavigationRailItem(
                        selected = isSel,
                        onClick = { selectedTab = tab },
                        icon = { Icon(tab.icon, contentDescription = tab.titleFa, modifier = Modifier.size(20.dp)) },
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

            VerticalDivider(thickness = 1.dp, color = palette.border)

            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
            ) {
                TvStatusTopBarHost(
                    tvIp = tvIpAddress,
                    hasOverlayPermission = hasOverlayPermission,
                    onRefreshPermission = { hasOverlayPermission = TvOverlayService.canDrawOverlay(context) },
                    prefsStore = prefsStore,
                    onTrigger45sTest = { TvReceiverManager.post45SecondTest(selectedGroup) },
                    onOpenWizard = { showWizard = true }
                )

                HorizontalDivider(thickness = 1.dp, color = palette.border)

                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                ) {
                    when (selectedTab) {
                        TvTab.LAYOUT_EDITOR -> {
                            val groupConfigs by TvReceiverManager.groupConfigs.collectAsStateWithLifecycle()
                            val profiles by TvReceiverManager.gameProfiles.collectAsStateWithLifecycle()
                            val activeProfileId by TvReceiverManager.activeProfileId.collectAsStateWithLifecycle()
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
                                    if (restored != null) showSavedToast("بازگردانی: ${restored.name}")
                                },
                                onOpenProfiles = { selectedTab = TvTab.PROFILES },
                                onSaveChanges = {
                                    TvReceiverManager.saveAllConfigs()
                                    showSavedToast("ذخیره شد")
                                },
                                onResetGroup = { grp ->
                                    TvReceiverManager.resetGroup(grp)
                                    showSavedToast("${grp.titleFa} بازنشانی شد")
                                },
                                onTriggerTest = { grp ->
                                    TvReceiverManager.post45SecondTest(grp)
                                }
                            )
                        }

                        TvTab.PROFILES -> {
                            val profiles by TvReceiverManager.gameProfiles.collectAsStateWithLifecycle()
                            val activeProfileId by TvReceiverManager.activeProfileId.collectAsStateWithLifecycle()
                            TvGameProfilesPanel(
                                profiles = profiles,
                                activeProfileId = activeProfileId,
                                onApplyProfile = { id ->
                                    val p = TvReceiverManager.applyProfile(id)
                                    if (p != null) showSavedToast("اعمال شد: ${p.name}")
                                },
                                onRestoreActiveProfile = {
                                    val p = TvReceiverManager.restoreActiveProfile()
                                    if (p != null) showSavedToast("بازگردانی: ${p.name}")
                                },
                                onSaveNewProfile = { name, note ->
                                    val p = TvReceiverManager.saveCurrentAsProfile(name, note)
                                    if (p != null) showSavedToast("ذخیره شد: ${p.name}")
                                },
                                onUpdateProfile = { id ->
                                    val p = TvReceiverManager.updateProfileWithCurrentSettings(id)
                                    if (p != null) showSavedToast("به‌روزرسانی: ${p.name}")
                                },
                                onRenameProfile = { id, newName, newNote ->
                                    if (TvReceiverManager.renameProfile(id, newName, newNote)) {
                                        showSavedToast("نام تغییر یافت")
                                    }
                                },
                                onDeleteProfile = { id ->
                                    if (TvReceiverManager.deleteProfile(id)) {
                                        showSavedToast("حذف شد")
                                    }
                                }
                            )
                        }

                        TvTab.OVERLAY_HDMI -> {
                            val isOverlayRunning by TvReceiverManager.isOverlayServiceRunning.collectAsStateWithLifecycle()
                            TvOverlayPanel(
                                hasOverlayPermission = hasOverlayPermission,
                                isOverlayRunning = isOverlayRunning,
                                statusNotice = overlayStatusMessage,
                                onRefreshPermission = {
                                    hasOverlayPermission = TvOverlayService.canDrawOverlay(context)
                                    if (hasOverlayPermission) TvReceiverManager.setOverlayStatusMessage(null)
                                },
                                onRequestPermission = { TvOverlayService.openOverlayPermissionSettings(context) },
                                onToggleOverlay = { enable ->
                                    prefsStore.setAutoOverlayEnabled(enable)
                                    if (enable) {
                                        hasOverlayPermission = TvOverlayService.canDrawOverlay(context)
                                        if (hasOverlayPermission) TvOverlayService.startOverlay(context)
                                        else TvOverlayService.openOverlayPermissionSettings(context)
                                    } else {
                                        TvOverlayService.stopOverlay(context)
                                    }
                                }
                            )
                        }

                        TvTab.WAKELOCK_NETWORK -> {
                            val connectionState by TvReceiverManager.connectionState.collectAsStateWithLifecycle()
                            val receivedCount by TvReceiverManager.receivedCount.collectAsStateWithLifecycle()
                            val themePreset by TvReceiverManager.themePreset.collectAsStateWithLifecycle()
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

        val currentToast = toastMessage
        if (!currentToast.isNullOrBlank()) {
            Surface(
                color = palette.accent,
                shape = RoundedCornerShape(6.dp),
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 20.dp)
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.Default.CheckCircle, contentDescription = null, tint = Color.Black, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = currentToast,
                        color = Color.Black,
                        fontWeight = FontWeight.Bold,
                        fontSize = 12.sp
                    )
                }
            }
        } else if (!overlayStatusMessage.isNullOrBlank()) {
            Surface(
                color = palette.surface,
                shape = RoundedCornerShape(8.dp),
                border = BorderStroke(1.dp, SubtitleYellow),
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(horizontal = 24.dp, vertical = 18.dp)
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text(
                        text = overlayStatusMessage.orEmpty(),
                        color = SubtitleYellow,
                        fontWeight = FontWeight.Bold,
                        fontSize = 11.sp,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    TvFocusButton(
                        text = "بستن",
                        accentColor = palette.textPrimary,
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
    hasOverlayPermission: Boolean,
    onRefreshPermission: () -> Unit,
    prefsStore: TvPreferencesStore,
    onTrigger45sTest: () -> Unit,
    onOpenWizard: () -> Unit
) {
    val context = LocalContext.current
    val connectionState by TvReceiverManager.connectionState.collectAsStateWithLifecycle()
    val receivedCount by TvReceiverManager.receivedCount.collectAsStateWithLifecycle()
    val isOverlayRunning by TvReceiverManager.isOverlayServiceRunning.collectAsStateWithLifecycle()

    TvStatusTopBar(
        tvIp = tvIp,
        connectionState = connectionState,
        receivedCount = receivedCount,
        isOverlayRunning = isOverlayRunning,
        hasOverlayPermission = hasOverlayPermission,
        onToggleOverlayQuick = {
            if (isOverlayRunning) {
                prefsStore.setAutoOverlayEnabled(false)
                TvOverlayService.stopOverlay(context)
            } else {
                prefsStore.setAutoOverlayEnabled(true)
                onRefreshPermission()
                if (TvOverlayService.canDrawOverlay(context)) TvOverlayService.startOverlay(context)
                else TvOverlayService.openOverlayPermissionSettings(context)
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
    isOverlayRunning: Boolean,
    hasOverlayPermission: Boolean,
    onToggleOverlayQuick: () -> Unit,
    onTrigger45sTest: () -> Unit,
    onOpenWizard: () -> Unit
) {
    val palette = LocalTvThemePalette.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(palette.surface)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = "XboxSub TV",
                style = MaterialTheme.typography.titleMedium.copy(color = palette.textPrimary)
            )
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(8.dp)
                        .background(if (connectionState.isOnline) palette.accent else AlertRed, CircleShape)
                )
                Text(
                    text = "$tvIp:${TvHttpServer.boundPort}",
                    color = palette.textSecondary,
                    fontSize = 11.sp,
                    fontFamily = JetBrainsMonoFamily
                )
            }
            Text(
                text = "دریافت: $receivedCount",
                color = palette.textSecondary,
                fontSize = 11.sp,
                fontFamily = JetBrainsMonoFamily
            )
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TvFocusButton(
                text = when {
                    !hasOverlayPermission -> "مجوز اورلی"
                    isOverlayRunning -> "اورلی فعال"
                    else -> "اورلی خاموش"
                },
                icon = TvIcons.Layers,
                accentColor = if (isOverlayRunning) palette.accent else AlertRed,
                onClick = onToggleOverlayQuick
            )
            TvFocusButton(
                text = "تست",
                icon = Icons.Default.PlayArrow,
                accentColor = SubtitleYellow,
                onClick = onTrigger45sTest
            )
            TvFocusButton(
                text = "راه‌اندازی",
                accentColor = palette.textPrimary,
                onClick = onOpenWizard
            )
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
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        if (!statusNotice.isNullOrBlank()) {
            Surface(
                color = palette.surface,
                shape = RoundedCornerShape(8.dp),
                border = BorderStroke(1.dp, SubtitleYellow),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = statusNotice,
                    color = SubtitleYellow,
                    fontWeight = FontWeight.Bold,
                    fontSize = 12.sp,
                    modifier = Modifier.padding(14.dp)
                )
            }
        }

        Surface(
            color = palette.surface,
            shape = RoundedCornerShape(8.dp),
            border = BorderStroke(1.dp, palette.border),
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(18.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = if (hasOverlayPermission) "مجوز نمایش روی برنامه‌ها فعال است" else "نیازمند مجوز نمایش روی برنامه‌ها",
                        color = if (hasOverlayPermission) palette.accent else AlertRed,
                        fontWeight = FontWeight.Bold,
                        fontSize = 14.sp
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "از تنظیمات تلویزیون یا از بخش ADB در اپ موبایل فعال کنید.",
                        color = palette.textSecondary,
                        fontSize = 12.sp
                    )
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TvFocusButton(text = "بررسی", icon = Icons.Default.Refresh, accentColor = palette.textPrimary, onClick = onRefreshPermission)
                    if (!hasOverlayPermission) {
                        TvFocusButton(text = "تنظیمات مجوز", accentColor = palette.accent, onClick = onRequestPermission)
                    }
                }
            }
        }

        Surface(
            color = palette.surface,
            shape = RoundedCornerShape(8.dp),
            border = BorderStroke(1.dp, palette.border),
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(18.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "سرویس اورلی HDMI",
                        color = palette.textPrimary,
                        fontWeight = FontWeight.Bold,
                        fontSize = 14.sp
                    )
                    Text(
                        text = if (isOverlayRunning) "فعال • پنجره‌ها فقط هنگام نمایش متن ساخته می‌شوند (۰٪ بار اضافی)" else "متوقف",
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
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Surface(
            color = palette.surface,
            shape = RoundedCornerShape(8.dp),
            border = BorderStroke(1.dp, palette.border),
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(18.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(TvIcons.Battery, contentDescription = null, tint = if (isWakeLockActive) palette.accent else SubtitleYellow, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(text = "قفل بیداری (WakeLock)", color = palette.textPrimary, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                    }
                    Text(
                        text = "مانع قطع شدن دریافت زیرنویس هنگام بازی روی HDMI می‌شود.",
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

        Surface(
            color = palette.surface,
            shape = RoundedCornerShape(8.dp),
            border = BorderStroke(1.dp, palette.border),
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(18.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(text = "سرور محلی HTTP", color = palette.textPrimary, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                    Text(
                        text = "$tvIp:$port • ${connectionState.titleFa} • دریافت: $receivedCount",
                        color = palette.textSecondary,
                        fontFamily = JetBrainsMonoFamily,
                        fontSize = 11.sp
                    )
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TvFocusButton(text = "معافیت باتری", accentColor = SubtitleYellow, onClick = onRequestBatteryBypass)
                    TvFocusButton(text = "ریستارت سرور", icon = Icons.Default.Refresh, accentColor = palette.accent, onClick = onRestartServer)
                }
            }
        }

        Surface(
            color = palette.surface,
            shape = RoundedCornerShape(8.dp),
            border = BorderStroke(1.dp, palette.border),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(TvIcons.Palette, contentDescription = null, tint = palette.accent, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(text = "تم رنگی", color = palette.textPrimary, fontWeight = FontWeight.Bold, fontSize = 14.sp)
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

        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "XboxSub TV • مهدی کمالی",
                color = palette.textSecondary,
                fontSize = 11.sp
            )
            Text(
                text = "v${TvHttpServer.APP_VERSION_NAME}",
                color = palette.textSecondary,
                fontFamily = JetBrainsMonoFamily,
                fontSize = 11.sp
            )
        }
    }
}

private fun requestBatteryIgnore(context: Context) {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return
    val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
    val alreadyExempt = runCatching { pm?.isIgnoringBatteryOptimizations(context.packageName) == true }.getOrDefault(false)
    if (alreadyExempt) {
        TvReceiverManager.setOverlayStatusMessage("معافیت باتری از قبل فعال است.")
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
        "معافیت باتری را از طریق بخش ADB اپ موبایل فعال کنید."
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
