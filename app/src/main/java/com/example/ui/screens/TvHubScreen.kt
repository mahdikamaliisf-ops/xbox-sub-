package com.example.ui.screens

import android.content.Intent
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CastConnected
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.InstallMobile
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Radar
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.SettingsEthernet
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material.icons.filled.Tv
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.model.AdbConnectionState
import com.example.model.OperationStatus
import com.example.ui.MainViewModel
import com.example.ui.components.GlassCard
import com.example.ui.components.glassSurface
import com.example.ui.theme.AlertRed
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.LocalXboxThemeColors
import com.example.ui.theme.SubtitleYellow

@Composable
fun TvHubScreen(
    viewModel: MainViewModel,
    isExpanded: Boolean = false
) {
    val palette = LocalXboxThemeColors.current
    val context = LocalContext.current
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val tvState by viewModel.tvHubState.collectAsStateWithLifecycle()

    var showPairingPanel by remember { mutableStateOf(false) }
    var pairingPortInput by remember { mutableStateOf("") }
    var pairingCodeInput by remember { mutableStateOf("") }

    val safExportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/vnd.android.package-archive")
    ) { uri ->
        if (uri != null) {
            viewModel.exportTvApkToUri(uri)
        }
    }

    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Transparent),
            contentAlignment = Alignment.TopCenter
        ) {
            Column(
                modifier = Modifier
                    .widthIn(max = if (isExpanded) 960.dp else 640.dp)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
            // Header
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Icon(Icons.Filled.Tv, contentDescription = "مدیریت تلویزیون", tint = palette.accent, modifier = Modifier.size(28.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "ارتباط و مدیریت Android TV",
                        style = MaterialTheme.typography.titleLarge,
                        color = palette.textPrimary
                    )
                    Text(
                        text = "جستجوی واقعی شبکه، ارسال زیرنویس HTTP، نصب و آپدیت با ADB",
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.textSecondary
                    )
                }
            }

            // 0. Always-On Auto-Connect Quick Toggle Card
            GlassCard(
                accentTint = if (tvState.httpConnected) palette.accent else null,
                borderColor = if (tvState.httpConnected) palette.accent else null,
                fillAlpha = if (tvState.httpConnected) 0.22f else 0.56f,
                cornerRadius = 16.dp,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                        Text(
                            text = "اتصال خودکار و همیشه آماده به تلویزیون",
                            style = MaterialTheme.typography.titleSmall,
                            color = palette.textPrimary,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = when {
                                tvState.httpConnected -> "متصل و آماده نمایش زیرنویس روی ${settings.tvIpAddress}:${settings.tvHttpPort}"
                                settings.tvAutoConnectEnabled -> "در حال برقراری/پایش خودکار ارتباط با تلویزیون..."
                                else -> "توسط شما متوقف شده است (با روشن کردن فوراً متصل می‌شود)"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = if (tvState.httpConnected) palette.accent else palette.textSecondary
                        )
                    }
                    androidx.compose.material3.Switch(
                        checked = settings.tvAutoConnectEnabled,
                        onCheckedChange = { viewModel.toggleTvAutoConnect() },
                        modifier = Modifier.testTag("tv_auto_connect_switch")
                    )
                }
            }

            // 1. Real Wi-Fi Subnet & Discovery Card
            GlassCard(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Icon(
                                Icons.Filled.Wifi,
                                contentDescription = "وضعیت شبکه",
                                tint = if (tvState.subnet.isWifiConnected) palette.accent else AlertRed
                            )
                            Column {
                                Text("رنج واقعی شبکه Wi-Fi", style = MaterialTheme.typography.titleMedium, color = palette.textPrimary)
                                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                                    Text(
                                        text = "${tvState.subnet.cidrLabel}  •  GW: ${tvState.subnet.gatewayIp ?: "-"}",
                                        fontFamily = JetBrainsMonoFontFamily,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = palette.secondary
                                    )
                                }
                            }
                        }
                        IconButton(onClick = { viewModel.refreshWifiSubnet() }) {
                            Icon(Icons.Filled.Refresh, contentDescription = "بروزرسانی شبکه", tint = palette.textSecondary)
                        }
                    }

                    if (!tvState.subnet.isWifiConnected) {
                        OutlinedButton(
                            onClick = { context.startActivity(Intent(Settings.ACTION_WIFI_SETTINGS)) },
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Text("اتصال به وای‌فای مشترک با تلویزیون")
                        }
                    }

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(palette.surface)
                            .border(1.dp, palette.border, RoundedCornerShape(12.dp))
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                            Text(
                                text = "فعال‌سازی خودکار اورلی پس از شناسایی تلویزیون",
                                style = MaterialTheme.typography.labelLarge,
                                color = palette.textPrimary,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = "پس از یافتن تلویزیون، اول اورلی زیرنویس فعال و اتصال زنده برقرار می‌شود (بدون نصب مجدد ناخواسته؛ نصب فقط با تایید دستی شما انجام می‌شود).",
                                style = MaterialTheme.typography.bodySmall,
                                color = palette.textSecondary
                            )
                        }
                        androidx.compose.material3.Switch(
                            checked = tvState.autoActivateOverlayOnScan,
                            onCheckedChange = { viewModel.setAutoActivateOverlayOnScan(it) },
                            modifier = Modifier.testTag("tv_auto_overlay_switch")
                        )
                    }

                    Button(
                        onClick = { viewModel.scanWifiForTvs(activateOverlayIfEnabled = true) },
                        enabled = !tvState.isScanning && !tvState.isInstallingApk && tvState.subnet.isWifiConnected,
                        colors = ButtonDefaults.buttonColors(containerColor = palette.accent, contentColor = Color.Black),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("tv_auto_scan_btn")
                    ) {
                        if (tvState.isScanning) {
                            CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = Color.Black)
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("در حال اسکن هوشمند تلویزیون‌ها...", fontWeight = FontWeight.Bold)
                        } else {
                            Icon(Icons.Filled.Radar, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("جستجوی اتوماتیک تلویزیون در وای‌فای", fontWeight = FontWeight.Bold)
                        }
                    }

                    if (tvState.scanProgressText.isNotEmpty()) {
                        Text(
                            text = tvState.scanProgressText,
                            style = MaterialTheme.typography.bodySmall,
                            color = palette.textSecondary
                        )
                    }

                    if (tvState.discoveredTvs.isNotEmpty()) {
                        HorizontalDivider(color = palette.border)
                        Text("دستگاه‌های شناسایی‌شده:", style = MaterialTheme.typography.titleSmall, color = palette.textPrimary)
                        tvState.discoveredTvs.forEach { tv ->
                            val selected = settings.tvIpAddress == tv.ip
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(if (selected) palette.accent.copy(alpha = 0.14f) else palette.surface)
                                    .border(
                                        1.dp,
                                        if (selected) palette.accent else palette.border,
                                        RoundedCornerShape(12.dp)
                                    )
                                    .clickable { viewModel.selectTvDevice(tv) }
                                    .padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(tv.name, style = MaterialTheme.typography.titleSmall, color = palette.textPrimary)
                                        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                                            Text(
                                                text = "${tv.ip}  (HTTP:${if (tv.isHttpReachable) "باز" else "بسته"} | ADB:${if (tv.isAdbPortOpen) "باز:${tv.adbPort}" else "خاموش"})",
                                                fontFamily = JetBrainsMonoFontFamily,
                                                style = MaterialTheme.typography.bodySmall,
                                                color = if (tv.isAdbPortOpen || tv.isHttpReachable) palette.secondary else SubtitleYellow
                                            )
                                        }
                                    }
                                    Text(
                                        text = if (selected) "انتخاب‌شده" else "انتخاب",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = if (selected) palette.accent else palette.textSecondary,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                                    Button(
                                        onClick = { viewModel.selectTvDevice(tv) },
                                        enabled = !tvState.isInstallingApk,
                                        colors = ButtonDefaults.buttonColors(containerColor = palette.accent, contentColor = Color.Black),
                                        shape = RoundedCornerShape(10.dp),
                                        modifier = Modifier.weight(1.2f)
                                    ) {
                                        Icon(Icons.Filled.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(modifier = Modifier.width(4.dp))
                                        Text("فعال‌سازی اورلی و اتصال", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                                    }
                                    OutlinedButton(
                                        onClick = {
                                            viewModel.requestManualInstallConfirmation(
                                                ip = tv.ip,
                                                adbPort = tv.adbPort,
                                                fullAutoSetup = true
                                            )
                                        },
                                        enabled = !tvState.isInstallingApk,
                                        shape = RoundedCornerShape(10.dp),
                                        modifier = Modifier.weight(0.9f)
                                    ) {
                                        Icon(Icons.Filled.InstallMobile, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(modifier = Modifier.width(4.dp))
                                        Text("نصب دستی", style = MaterialTheme.typography.labelMedium)
                                    }
                                }
                            }
                        }
                    }

                    HorizontalDivider(color = palette.border)

                    // Manual IP + Ports
                    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OutlinedTextField(
                                value = settings.tvIpAddress,
                                onValueChange = { ip -> viewModel.updateSettings { it.copy(tvIpAddress = ip.trim()) } },
                                label = { Text("IP تلویزیون") },
                                singleLine = true,
                                modifier = Modifier
                                    .weight(2f)
                                    .testTag("tv_ip_input")
                            )
                            OutlinedTextField(
                                value = settings.tvHttpPort.toString(),
                                onValueChange = { p ->
                                    p.toIntOrNull()?.let { port ->
                                        viewModel.updateSettings { it.copy(tvHttpPort = port.coerceIn(1, 65535)) }
                                    }
                                },
                                label = { Text("HTTP") },
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                singleLine = true,
                                modifier = Modifier.weight(1f)
                            )
                            OutlinedTextField(
                                value = settings.tvAdbPort.toString(),
                                onValueChange = { p ->
                                    p.toIntOrNull()?.let { port ->
                                        viewModel.updateSettings { it.copy(tvAdbPort = port.coerceIn(1, 65535)) }
                                    }
                                },
                                label = { Text("ADB") },
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                singleLine = true,
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }
            }

            // 2. Live HTTP Connection & 45s Subtitle Test
            GlassCard(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Box(
                                modifier = Modifier
                                    .size(10.dp)
                                    .clip(CircleShape)
                                    .background(
                                        when (tvState.httpStatus) {
                                            OperationStatus.SUCCESS -> palette.accent
                                            OperationStatus.CONNECTING -> SubtitleYellow
                                            OperationStatus.FAILED, OperationStatus.DISCONNECTED -> AlertRed
                                            else -> palette.textSecondary
                                        }
                                    )
                            )
                            Text("ارتباط زنده HTTP (ارسال زیرنویس)", style = MaterialTheme.typography.titleMedium, color = palette.textPrimary)
                        }
                        tvState.tvVersionInfo?.let { ver ->
                            Text("v${ver.versionName}", style = MaterialTheme.typography.labelMedium, color = palette.secondary)
                        }
                    }

                    Text(
                        text = tvState.httpStatusMessage,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (tvState.httpStatus == OperationStatus.FAILED || tvState.httpStatus == OperationStatus.DISCONNECTED) {
                            AlertRed
                        } else {
                            palette.textSecondary
                        }
                    )

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        Button(
                            onClick = {
                                if (tvState.httpConnected) viewModel.disconnectTvHttp()
                                else viewModel.pingTvAndStartHeartbeat()
                            },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = if (tvState.httpConnected) AlertRed else palette.accent,
                                contentColor = if (tvState.httpConnected) Color.White else Color.Black
                            ),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("tv_http_connect_btn")
                        ) {
                            Icon(Icons.Filled.CastConnected, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(if (tvState.httpConnected) "قطع اتصال" else "تست و اتصال زنده", fontWeight = FontWeight.Bold)
                        }

                        OutlinedButton(
                            onClick = { viewModel.send45SecondTestToTv() },
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("tv_45s_test_btn")
                        ) {
                            Text("تست ۴۵ ثانیه‌ای روی TV")
                        }
                    }

                    OutlinedButton(
                        onClick = { viewModel.pushPhoneZoneStylesToTv() },
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Filled.SettingsEthernet, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("همگام‌سازی استایل کادرها با تلویزیون")
                    }

                    if (!tvState.httpConnected &&
                        tvState.httpStatus == OperationStatus.FAILED &&
                        settings.tvIpAddress.isNotBlank()
                    ) {
                        Button(
                            onClick = { viewModel.launchTvAndReconnectHttp() },
                            colors = ButtonDefaults.buttonColors(containerColor = palette.secondary, contentColor = Color.Black),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("tv_launch_and_reconnect_btn")
                        ) {
                            Icon(Icons.Filled.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("اجرای برنامه روی تلویزیون (ADB) و اتصال مجدد", fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }

            // 3. Independent ADB Wireless Connect, Pairing & Install/Update
            GlassCard(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(Icons.Filled.Terminal, contentDescription = "ADB", tint = palette.secondary)
                        Column {
                            Text("مدیریت مستقل ADB (نصب، آپدیت و اجرا)", style = MaterialTheme.typography.titleMedium, color = palette.textPrimary)
                            Text(
                                text = "وضعیت ADB: ${tvState.adbState.titleFa}",
                                style = MaterialTheme.typography.labelMedium,
                                color = when (tvState.adbState) {
                                    AdbConnectionState.CONNECTED -> palette.accent
                                    AdbConnectionState.UNAUTHORIZED, AdbConnectionState.PAIRING_REQUIRED -> SubtitleYellow
                                    AdbConnectionState.IDLE, AdbConnectionState.CONNECTING -> palette.textSecondary
                                    else -> AlertRed
                                }
                            )
                        }
                    }

                    if (tvState.adbOutputMessage.isNotBlank()) {
                        Text(
                            text = tvState.adbOutputMessage,
                            style = MaterialTheme.typography.bodySmall,
                            color = palette.textSecondary
                        )
                    }

                    tvState.adbInstalledTvInfo?.let { pkg ->
                        Text(
                            text = if (pkg.isInstalled) {
                                "XboxSub TV روی تلویزیون نصب است (نسخه ${pkg.versionName} / کد ${pkg.versionCode})"
                            } else {
                                "برنامه XboxSub TV روی تلویزیون یافت نشد."
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = if (pkg.isInstalled) palette.accent else SubtitleYellow
                        )
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        OutlinedButton(
                            onClick = { viewModel.connectAdbToTv() },
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("adb_connect_btn")
                        ) {
                            Text("اتصال ADB", maxLines = 1)
                        }
                        OutlinedButton(
                            onClick = { viewModel.checkTvUpdateViaAdb() },
                            enabled = !tvState.isCheckingTvVersion,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .weight(1.2f)
                                .testTag("adb_check_version_btn")
                        ) {
                            if (tvState.isCheckingTvVersion) {
                                CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                            } else {
                                Icon(Icons.Filled.SystemUpdate, contentDescription = null, modifier = Modifier.size(16.dp))
                            }
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("بررسی آخرین نسخه در TV", maxLines = 1)
                        }
                        OutlinedButton(
                            onClick = { showPairingPanel = !showPairingPanel },
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.weight(0.9f)
                        ) {
                            Text("Pairing", maxLines = 1)
                        }
                    }

                    if (showPairingPanel) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(palette.surface)
                                .padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text("جفت‌سازی Wireless Debugging (اندروید ۱۱+)", style = MaterialTheme.typography.labelLarge, color = palette.textPrimary)
                            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    OutlinedTextField(
                                        value = pairingPortInput,
                                        onValueChange = { pairingPortInput = it.filter(Char::isDigit) },
                                        label = { Text("Pairing Port") },
                                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                        singleLine = true,
                                        modifier = Modifier.weight(1f)
                                    )
                                    OutlinedTextField(
                                        value = pairingCodeInput,
                                        onValueChange = { pairingCodeInput = it.filter(Char::isDigit).take(6) },
                                        label = { Text("کد ۶ رقمی") },
                                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                        singleLine = true,
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                            }
                            Button(
                                onClick = {
                                    viewModel.pairAdbWireless(pairingPortInput.toIntOrNull() ?: 0, pairingCodeInput)
                                },
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(10.dp)
                            ) {
                                Text("اجرای Pairing")
                            }
                        }
                    }

                    if (tvState.isInstallingApk) {
                        LinearProgressIndicator(
                            progress = { (tvState.installProgressPercent / 100f).coerceIn(0f, 1f) },
                            modifier = Modifier.fillMaxWidth(),
                            color = palette.accent
                        )
                        Text(tvState.installStageText, style = MaterialTheme.typography.bodySmall, color = palette.accent)
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        Button(
                            onClick = {
                                viewModel.requestManualInstallConfirmation(
                                    ip = settings.tvIpAddress,
                                    adbPort = settings.tvAdbPort,
                                    fullAutoSetup = false
                                )
                            },
                            enabled = !tvState.isInstallingApk,
                            colors = ButtonDefaults.buttonColors(containerColor = palette.secondary, contentColor = Color.Black),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .weight(1.3f)
                                .testTag("adb_install_tv_apk_btn")
                        ) {
                            Icon(Icons.Filled.InstallMobile, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("نصب / آپدیت دستی + مجوز", fontWeight = FontWeight.Bold)
                        }

                        OutlinedButton(
                            onClick = { viewModel.launchTvAppViaAdb() },
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .weight(0.9f)
                                .testTag("adb_launch_tv_app_btn")
                        ) {
                            Icon(Icons.Filled.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("اجرا روی TV")
                        }
                    }

                    Button(
                        onClick = {
                            viewModel.requestManualInstallConfirmation(
                                ip = settings.tvIpAddress,
                                adbPort = settings.tvAdbPort,
                                fullAutoSetup = true
                            )
                        },
                        enabled = !tvState.isInstallingApk,
                        colors = ButtonDefaults.buttonColors(containerColor = palette.accent, contentColor = Color.Black),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("adb_full_auto_setup_btn")
                    ) {
                        Icon(Icons.Filled.Terminal, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("نصب کامل + Wireless ADB + همه مجوزها (با تایید دستی)", fontWeight = FontWeight.Bold)
                    }

                    OutlinedButton(
                        onClick = { viewModel.grantTvPermissionsViaAdb() },
                        enabled = !tvState.isGrantingPermissions && !tvState.isInstallingApk,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("adb_grant_permissions_btn")
                    ) {
                        if (tvState.isGrantingPermissions) {
                            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("در حال فعال‌سازی مجوزها...")
                        } else {
                            Icon(Icons.Filled.Security, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("فعال‌سازی و تعمیر خودکار تمام مجوزهای تلویزیون (Overlay و باتری)")
                        }
                    }
                }
            }

            // 4. Bundled Standalone XboxSub-TV.apk Save / Export
            GlassCard(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    val sizeMb = if (tvState.bundledApkBytes > 0) {
                        String.format("%.2f مگابایت", tvState.bundledApkBytes / (1024f * 1024f))
                    } else {
                        "در حال بررسی..."
                    }
                    Text("ذخیره فایل نصبی مستقل تلویزیون (XboxSub-TV.apk)", style = MaterialTheme.typography.titleMedium, color = palette.textPrimary)
                    Text(
                        text = "نسخه مستقل اندروید تی‌وی همراه این اپلیکیشن ذخیره شده است (حجم: $sizeMb) تا در صورت نیاز با فلش یا Send Files به تلویزیون انتقال دهید.",
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.textSecondary
                    )

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        Button(
                            onClick = { viewModel.exportTvApkToDownloads() },
                            colors = ButtonDefaults.buttonColors(containerColor = palette.accent, contentColor = Color.Black),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("export_apk_downloads_btn")
                        ) {
                            Icon(Icons.Filled.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("ذخیره در Downloads", fontWeight = FontWeight.Bold)
                        }

                        OutlinedButton(
                            onClick = { safExportLauncher.launch("XboxSub-TV.apk") },
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(Icons.Filled.FolderOpen, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("انتخاب مسیر دلخواه")
                        }
                    }

                    tvState.lastExportedApk?.let { exported ->
                        Text(
                            text = "فایل XboxSub-TV.apk با موفقیت ذخیره شد (${exported.byteCount / 1024} کیلوبایت):\n${exported.displayPath}",
                            style = MaterialTheme.typography.bodySmall,
                            color = palette.accent
                        )
                    }
                    tvState.apkActionError?.let { err ->
                        Text(text = err, style = MaterialTheme.typography.bodySmall, color = AlertRed)
                    }
                }
            }
        }
        }

        val popup = tvState.updatePopup
        if (popup.isVisible) {
            AlertDialog(
                onDismissRequest = { viewModel.dismissTvUpdatePopup() },
                icon = {
                    Icon(
                        imageVector = if (popup.isLatest) Icons.Filled.CheckCircle else Icons.Filled.SystemUpdate,
                        contentDescription = null,
                        tint = if (popup.isLatest) palette.accent else palette.secondary,
                        modifier = Modifier.size(36.dp)
                    )
                },
                title = {
                    Text(
                        text = when {
                            popup.isLatest -> "برنامه تلویزیون به‌روز است!"
                            popup.isInstalled -> "نسخه جدیدتر آماده آپدیت است"
                            else -> "نصب اولیه روی تلویزیون"
                        },
                        fontWeight = FontWeight.Bold
                    )
                },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(popup.messageFa, style = MaterialTheme.typography.bodyMedium)
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(palette.surface)
                                .border(1.dp, palette.border, RoundedCornerShape(12.dp))
                                .padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Text(
                                text = if (popup.isInstalled) {
                                    "نسخه فعلی TV: v${popup.installedVersionName} (کد ${popup.installedVersionCode})"
                                } else {
                                    "نسخه فعلی TV: نصب نشده"
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = if (popup.isLatest) palette.accent else SubtitleYellow
                            )
                            Text(
                                text = "آخرین نسخه همراه اپ: v${popup.bundledVersionName} (کد ${popup.bundledVersionCode})",
                                style = MaterialTheme.typography.bodySmall,
                                color = palette.secondary
                            )
                        }
                    }
                },
                confirmButton = {
                    if (popup.isLatest) {
                        Button(
                            onClick = { viewModel.dismissTvUpdatePopup() },
                            colors = ButtonDefaults.buttonColors(containerColor = palette.accent, contentColor = Color.Black)
                        ) {
                            Text("عالی، متوجه شدم", fontWeight = FontWeight.Bold)
                        }
                    } else {
                        Button(
                            onClick = {
                                viewModel.dismissTvUpdatePopup()
                                viewModel.installOrUpdateTvApkViaAdb()
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = palette.secondary, contentColor = Color.Black)
                        ) {
                            Text(if (popup.isInstalled) "آپدیت فوری روی TV" else "نصب فوری روی TV", fontWeight = FontWeight.Bold)
                        }
                    }
                },
                dismissButton = {
                    if (!popup.isLatest) {
                        TextButton(onClick = { viewModel.dismissTvUpdatePopup() }) {
                            Text("فعلاً نه")
                        }
                    }
                }
            )
        }
        val manualConfirm = tvState.manualInstallConfirm
        if (manualConfirm.isVisible) {
            AlertDialog(
                onDismissRequest = { viewModel.dismissManualInstallConfirmation() },
                icon = {
                    Icon(
                        imageVector = Icons.Filled.InstallMobile,
                        contentDescription = null,
                        tint = palette.secondary,
                        modifier = Modifier.size(34.dp)
                    )
                },
                title = {
                    Text(
                        text = "تایید دستی نصب روی تلویزیون",
                        fontWeight = FontWeight.Bold
                    )
                },
                text = {
                    Text(
                        text = manualConfirm.messageFa,
                        style = MaterialTheme.typography.bodyMedium
                    )
                },
                confirmButton = {
                    Button(
                        onClick = { viewModel.confirmPendingManualInstall() },
                        colors = ButtonDefaults.buttonColors(containerColor = palette.accent, contentColor = Color.Black),
                        modifier = Modifier.testTag("confirm_manual_tv_install_btn")
                    ) {
                        Text("بله، نصب انجام شود", fontWeight = FontWeight.Bold)
                    }
                },
                dismissButton = {
                    TextButton(onClick = { viewModel.dismissManualInstallConfirmation() }) {
                        Text("انصراف")
                    }
                }
            )
        }
    }
}
