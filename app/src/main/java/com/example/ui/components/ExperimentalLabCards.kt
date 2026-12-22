package com.example.ui.components

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.FastForward
import androidx.compose.material.icons.filled.FastRewind
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Gamepad
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Subtitles
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material.icons.filled.VpnKey
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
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
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.engine.XsubDocumentSummary
import com.example.engine.XsubEngineUiState
import com.example.engine.XboxAccountSessionState
import com.example.engine.XboxAuthStatus
import com.example.model.GameZoneProfile
import com.example.ui.theme.AlertRed
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.LocalXboxThemeColors
import com.example.ui.theme.SubtitleYellow

/**
 * Compact Game Profiles switcher (syncs BOTH Phone 4 OCR zones & TV 4 overlay box positions/sizes).
 */
@Composable
fun GameProfilesBar(
    profiles: List<GameZoneProfile>,
    activeProfileId: String,
    defaultSaveName: String,
    onSelectProfile: (String) -> Unit,
    onSaveNewProfile: (String) -> Unit,
    onDeleteProfile: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = LocalXboxThemeColors.current
    var showSaveDialog by remember { mutableStateOf(false) }
    var nameDraft by remember(defaultSaveName) { mutableStateOf(defaultSaveName) }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        profiles.forEach { profile ->
            val selected = profile.id == activeProfileId
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .clip(RoundedCornerShape(12.dp))
                    .background(if (selected) palette.accent.copy(alpha = 0.22f) else palette.card)
                    .border(
                        width = 1.dp,
                        color = if (selected) palette.accent else palette.border,
                        shape = RoundedCornerShape(12.dp)
                    )
                    .clickable { onSelectProfile(profile.id) }
                    .padding(horizontal = 10.dp, vertical = 6.dp)
                    .testTag("game_profile_chip_${profile.id}")
            ) {
                if (selected) {
                    Icon(
                        imageVector = Icons.Filled.Check,
                        contentDescription = null,
                        tint = palette.accent,
                        modifier = Modifier.size(14.dp)
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                }
                Text(
                    text = profile.name,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                    color = if (selected) palette.accent else palette.textPrimary
                )
                if (!profile.isBuiltIn) {
                    Spacer(modifier = Modifier.width(4.dp))
                    Icon(
                        imageVector = Icons.Filled.Delete,
                        contentDescription = "حذف پروفایل ${profile.name}",
                        tint = AlertRed.copy(alpha = 0.85f),
                        modifier = Modifier
                            .size(15.dp)
                            .clickable { onDeleteProfile(profile.id) }
                    )
                }
            }
        }

        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .clip(RoundedCornerShape(12.dp))
                .background(palette.secondary.copy(alpha = 0.16f))
                .border(1.dp, palette.secondary.copy(alpha = 0.65f), RoundedCornerShape(12.dp))
                .clickable {
                    nameDraft = defaultSaveName.ifBlank { "پروفایل جدید" }
                    showSaveDialog = true
                }
                .padding(horizontal = 10.dp, vertical = 6.dp)
                .testTag("save_game_profile_btn")
        ) {
            Icon(Icons.Filled.Add, contentDescription = null, tint = palette.secondary, modifier = Modifier.size(15.dp))
            Spacer(modifier = Modifier.width(4.dp))
            Text(
                text = "ذخیره پروفایل بازی",
                style = MaterialTheme.typography.labelMedium,
                color = palette.secondary,
                fontWeight = FontWeight.Bold
            )
        }
    }

    if (showSaveDialog) {
        AlertDialog(
            onDismissRequest = { showSaveDialog = false },
            title = { Text("ذخیره پروفایل بازی (گوشی + تلویزیون)", fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "مکان و ابعاد کادرهای فعلی گوشی همراه با چیدمان کادرهای تلویزیون ذخیره می‌شوند تا با یک لمس در دکمه شناور سوییچ شوند.",
                        style = MaterialTheme.typography.bodySmall
                    )
                    OutlinedTextField(
                        value = nameDraft,
                        onValueChange = { nameDraft = it },
                        label = { Text("نام بازی / پروفایل") },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("new_profile_name_input")
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        onSaveNewProfile(nameDraft)
                        showSaveDialog = false
                    },
                    enabled = nameDraft.isNotBlank(),
                    colors = ButtonDefaults.buttonColors(containerColor = palette.accent, contentColor = Color.Black)
                ) {
                    Icon(Icons.Filled.Save, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("ذخیره", fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showSaveDialog = false }) { Text("لغو") }
            }
        )
    }
}

/**
 * Pure `.xsub` / `.tsv` Offline Bilingual Library Card.
 * Replaces the legacy ZIP/RAR/store/auto-learn card with a minimal, high-clarity control panel.
 */
@Composable
fun XsubControlCard(
    state: XsubEngineUiState,
    documents: List<XsubDocumentSummary>,
    isXsubModeEnabled: Boolean,
    activeGameId: String,
    isImporting: Boolean,
    onToggleXsubMode: (Boolean) -> Unit,
    onSelectGame: (String) -> Unit,
    onImportUri: (Uri) -> Unit,
    onOpenLibrary: (initialTab: Int) -> Unit
) {
    val palette = LocalXboxThemeColors.current
    val filePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) onImportUri(uri)
    }

    SettingsSectionCard(
        title = "ترجمه آفلاین XSUB (.xsub / .tsv)",
        subtitle = "فقط فایل‌های متنی دوزبانه • بدون نیاز به مترجم زنده در حالت فعال"
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .glassSurface(
                    cornerRadius = 12.dp,
                    accentTint = if (isXsubModeEnabled) palette.accent else null,
                    borderColor = if (isXsubModeEnabled) palette.accent else palette.border,
                    fillAlpha = if (isXsubModeEnabled) 0.2f else 0.35f
                )
                .padding(horizontal = 12.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                Text(
                    text = "حالت آفلاین XSUB (مترجم خاموش)",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold,
                    color = if (isXsubModeEnabled) palette.accent else palette.textPrimary
                )
                Text(
                    text = when {
                        isXsubModeEnabled && state.isLoaded ->
                            "فعال • «${state.activeGameName}» (${state.totalCues} خط) • متن ناشناخته نشان داده نمی‌شود"
                        isXsubModeEnabled ->
                            "روشن • مترجم خاموش (یک فایل XSUB انتخاب کنید)"
                        else ->
                            "خاموش • مترجم زنده فعال است"
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = palette.textSecondary
                )
            }
            Switch(
                checked = isXsubModeEnabled,
                onCheckedChange = onToggleXsubMode,
                modifier = Modifier.testTag("settings_xsub_mode_switch")
            )
        }

        if (documents.isNotEmpty()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                documents.forEach { doc ->
                    val selected = isXsubModeEnabled && doc.gameId == activeGameId
                    FilterChip(
                        selected = selected,
                        onClick = { onSelectGame(doc.gameId) },
                        label = {
                            Text(
                                text = "${doc.gameName} (${doc.cueCount})",
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal
                            )
                        },
                        leadingIcon = if (selected) {
                            { Icon(Icons.Filled.Check, contentDescription = null, modifier = Modifier.size(14.dp)) }
                        } else null,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("settings_xsub_chip_${doc.gameId}")
                    )
                }
            }
        }

        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Button(
                onClick = { filePicker.launch(arrayOf("*/*")) },
                enabled = !isImporting,
                colors = ButtonDefaults.buttonColors(containerColor = palette.secondary, contentColor = Color.Black),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier
                    .weight(1f)
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("settings_xsub_import_btn")
            ) {
                if (isImporting) {
                    CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = Color.Black)
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("بارگذاری...", fontWeight = FontWeight.Bold)
                } else {
                    Icon(Icons.Filled.FolderOpen, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("وارد کردن XSUB/TSV", fontWeight = FontWeight.Bold)
                }
            }
            Button(
                onClick = { onOpenLibrary(0) },
                colors = ButtonDefaults.buttonColors(containerColor = palette.accent, contentColor = Color.Black),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier
                    .weight(1f)
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("settings_open_xsub_library_btn")
            ) {
                Icon(Icons.Filled.Subtitles, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text("مدیریت کتابخانه", fontWeight = FontWeight.ExtraBold)
            }
        }
    }
}

/**
 * Experimental Stage 6 Card: Real Microsoft OAuth 2.0 Device Code + Built-in Fullscreen Xbox Player.
 */
@Composable
fun XboxAccountAndPlayerCard(
    accountState: XboxAccountSessionState,
    onUpdateClientId: (String) -> Unit,
    onRequestDeviceCode: () -> Unit,
    onCancelDeviceCode: () -> Unit,
    onSignOut: () -> Unit,
    onLaunchFullscreenPlayer: () -> Unit
) {
    val palette = LocalXboxThemeColors.current
    val context = LocalContext.current
    var showAdvancedClientId by remember { mutableStateOf(false) }
    var clientIdDraft by remember(accountState.clientId) { mutableStateOf(accountState.clientId) }

    SettingsSectionCard(
        title = "آزمایشی: اتصال حساب مایکروسافت (کد ورود) + پلیر تمام‌صفحه ایکس‌باکس",
        subtitle = "اتصال پایدار بدون نیاز به ورود مجدد + اجرای بازی تمام‌صفحه با OCR مستقیم داخلی"
    ) {
        // Account Status Pill
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .glassSurface(
                    cornerRadius = 12.dp,
                    accentTint = if (accountState.status == XboxAuthStatus.CONNECTED) palette.accent else null,
                    borderColor = if (accountState.status == XboxAuthStatus.CONNECTED) palette.accent else palette.border,
                    fillAlpha = 0.32f
                )
                .padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Icon(
                imageVector = if (accountState.status == XboxAuthStatus.CONNECTED) Icons.Filled.VerifiedUser else Icons.Filled.VpnKey,
                contentDescription = null,
                tint = if (accountState.status == XboxAuthStatus.CONNECTED) palette.accent else palette.secondary,
                modifier = Modifier.size(22.dp)
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = if (accountState.gamertag.isNotBlank() && accountState.status == XboxAuthStatus.CONNECTED) {
                        "متصل: ${accountState.gamertag}"
                    } else {
                        accountState.status.titleFa
                    },
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = palette.textPrimary
                )
                Text(
                    text = accountState.statusMessageFa,
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.textSecondary
                )
            }
        }

        // Device Code Active Panel
        AnimatedVisibility(visible = accountState.status == XboxAuthStatus.WAITING_USER_CODE && accountState.userCode.isNotBlank()) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(palette.accent.copy(alpha = 0.12f))
                    .border(1.5.dp, palette.accent, RoundedCornerShape(14.dp))
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    text = "کد اتصال مایکروسافت (${accountState.expiresInSeconds} ثانیه):",
                    style = MaterialTheme.typography.labelLarge,
                    color = palette.textPrimary
                )
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                    Text(
                        text = accountState.userCode,
                        fontFamily = JetBrainsMonoFontFamily,
                        fontSize = 28.sp,
                        fontWeight = FontWeight.ExtraBold,
                        color = palette.accent,
                        letterSpacing = 3.sp,
                        modifier = Modifier.testTag("ms_device_user_code")
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    OutlinedButton(
                        onClick = {
                            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                            cm.setPrimaryClip(ClipData.newPlainText("Microsoft Code", accountState.userCode))
                            Toast.makeText(context, "کد ${accountState.userCode} کپی شد.", Toast.LENGTH_SHORT).show()
                        },
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Filled.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("کپی کد")
                    }
                    Button(
                        onClick = {
                            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                            cm.setPrimaryClip(ClipData.newPlainText("Microsoft Code", accountState.userCode))
                            runCatching {
                                context.startActivity(
                                    Intent(Intent.ACTION_VIEW, Uri.parse(accountState.verificationUri))
                                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                )
                            }
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = palette.accent, contentColor = Color.Black),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.weight(1.3f)
                    ) {
                        Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("باز کردن microsoft.com/link", fontWeight = FontWeight.Bold)
                    }
                }
                TextButton(onClick = onCancelDeviceCode) {
                    Text("لغو انتظار کد", color = AlertRed)
                }
            }
        }

        // Primary Auth Buttons
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            Button(
                onClick = onRequestDeviceCode,
                enabled = accountState.status != XboxAuthStatus.REQUESTING_CODE &&
                    accountState.status != XboxAuthStatus.EXCHANGING_XBOX,
                colors = ButtonDefaults.buttonColors(containerColor = palette.secondary, contentColor = Color.Black),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier
                    .weight(1.4f)
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("ms_request_device_code_btn")
            ) {
                if (accountState.status == XboxAuthStatus.REQUESTING_CODE ||
                    accountState.status == XboxAuthStatus.EXCHANGING_XBOX
                ) {
                    CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = Color.Black)
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("در حال ارتباط...")
                } else {
                    Icon(Icons.Filled.VpnKey, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        if (accountState.status == XboxAuthStatus.CONNECTED) "اتصال مجدد با کد" else "دریافت کد اتصال مایکروسافت",
                        fontWeight = FontWeight.Bold
                    )
                }
            }

            if (accountState.hasPersistentSession) {
                OutlinedButton(
                    onClick = onSignOut,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .weight(0.75f)
                        .defaultMinSize(minHeight = 48.dp)
                ) {
                    Text("خروج", color = AlertRed)
                }
            }
        }

        // Launch Built-in Fullscreen Xbox Player
        Button(
            onClick = onLaunchFullscreenPlayer,
            colors = ButtonDefaults.buttonColors(containerColor = palette.accent, contentColor = Color.Black),
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = 52.dp)
                .testTag("launch_builtin_xbox_player_btn")
        ) {
            Icon(Icons.Filled.Gamepad, contentDescription = null, modifier = Modifier.size(20.dp))
            Spacer(modifier = Modifier.width(8.dp))
            Text("اجرای پلیر تمام‌صفحه داخلی ایکس‌باکس (با OCR مستقیم)", fontWeight = FontWeight.ExtraBold)
        }

        TextButton(
            onClick = { showAdvancedClientId = !showAdvancedClientId },
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(
                if (showAdvancedClientId) "بستن تنظیم پیشرفته Client ID" else "تنظیم پیشرفته Azure / Xbox Client ID (اختیاری)",
                style = MaterialTheme.typography.labelMedium,
                color = palette.textSecondary
            )
        }

        AnimatedVisibility(visible = showAdvancedClientId) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                    OutlinedTextField(
                        value = clientIdDraft,
                        onValueChange = { clientIdDraft = it },
                        label = { Text("Microsoft OAuth Client ID") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                OutlinedButton(
                    onClick = { onUpdateClientId(clientIdDraft) },
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("ذخیره Client ID")
                }
            }
        }
    }
}
