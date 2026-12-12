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
import com.example.engine.GameSubtitlePackSummary
import com.example.engine.SubtitleScriptUiState
import com.example.engine.SubtitleSyncMode
import com.example.engine.XboxAccountSessionState
import com.example.engine.XboxAuthStatus
import com.example.model.GameZoneProfile
import com.example.model.PackTranslationPolicy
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
                    text = if (profile.hasLinkedPack) "📦 ${profile.name}" else profile.name,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                    color = if (selected) palette.accent else palette.textPrimary
                )
                if (selected && profile.hasLinkedPack) {
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(
                        text = "(${profile.packTranslationPolicy.shortTitleFa})",
                        style = MaterialTheme.typography.labelSmall,
                        color = palette.secondary
                    )
                }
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
 * Experimental Stage 5 Card: Console Ready-Made Subtitle Pack Import (ZIP, RAR & ALL formats)
 * with isolated per-game folders, auto-linked profiles, and 3-way Pack Translation Policy.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SubtitleScriptExperimentalCard(
    state: SubtitleScriptUiState,
    installedPacks: List<GameSubtitlePackSummary> = emptyList(),
    activeProfile: GameZoneProfile? = null,
    isImportingPack: Boolean = false,
    onImportUri: (Uri) -> Unit,
    onToggleEnabled: (Boolean) -> Unit,
    onSelectPackPolicy: (profileId: String, policy: PackTranslationPolicy) -> Unit = { _, _ -> },
    onActivatePack: (packId: String) -> Unit = {},
    onDeletePack: (packId: String) -> Unit = {},
    onOpenFileEditor: () -> Unit = {},
    onOpenStoreTab: () -> Unit = {},
    autoLearnEnabled: Boolean = true,
    onToggleAutoLearn: (Boolean) -> Unit = {},
    onRestoreDefaultGtaV: () -> Unit = {},
    onStartTimed: () -> Unit,
    onPauseTimed: () -> Unit,
    onStopTimed: () -> Unit,
    onNudgeOffsetMs: (Long) -> Unit,
    onClear: () -> Unit
) {
    val palette = LocalXboxThemeColors.current
    val filePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) onImportUri(uri)
    }

    SettingsSectionCard(
        title = "مخزن زیرنویس بازی (ZIP / RAR / تمام فرمت‌ها)",
        subtitle = "ساخت خودکار پوشه و پروفایل جدا برای هر بازی • پشتیبانی از ZIP • RAR • SRT • ASS • VTT • JSON • CSV • XML • PO • TXT"
    ) {
        Text(
            text = "فایل ZIP یا RAR (یا فایل زیرنویس تکی) بازی را وارد کنید تا برنامه خودش تمام بخش‌ها (دیالوگ، راهنما، هدف/گوشی) را دسته‌بندی کند، یک پوشه و پروفایل اختصاصی برای همان بازی بسازد و با انتخاب آن پروفایل مستقیماً از مخزن فارسی بازی بخواند.",
            style = MaterialTheme.typography.bodySmall,
            color = palette.textSecondary
        )

        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Button(
                onClick = { filePicker.launch(arrayOf("*/*")) },
                enabled = !isImportingPack,
                colors = ButtonDefaults.buttonColors(containerColor = palette.secondary, contentColor = Color.Black),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier
                    .weight(1f)
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("import_ps5_subtitle_script_btn")
            ) {
                if (isImportingPack) {
                    CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = Color.Black)
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("استخراج...", fontWeight = FontWeight.Bold)
                } else {
                    Icon(Icons.Filled.FolderOpen, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("وارد کردن ZIP/RAR", fontWeight = FontWeight.Bold)
                }
            }
            Button(
                onClick = onOpenStoreTab,
                colors = ButtonDefaults.buttonColors(containerColor = palette.accent, contentColor = Color.Black),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier
                    .weight(1f)
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("open_8_game_store_btn")
            ) {
                Icon(Icons.Filled.Gamepad, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text("فروشگاه ۸ بازی", fontWeight = FontWeight.ExtraBold)
            }
        }

        // GlossaSub-style Auto-Learning toggle right in the main card
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .glassSurface(cornerRadius = 10.dp, fillAlpha = 0.25f)
                .padding(horizontal = 10.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                Text(
                    text = "خودیادگیری هوشمند (Auto-Learn)",
                    style = MaterialTheme.typography.labelLarge,
                    color = palette.textPrimary
                )
                Text(
                    text = "ذخیره خودکار ترجمه‌های زنده در پوشه بازی (یادگرفته‌شده: ${state.autoLearnedCount} خط)",
                    style = MaterialTheme.typography.labelSmall,
                    color = palette.textSecondary
                )
            }
            Switch(
                checked = autoLearnEnabled,
                onCheckedChange = onToggleAutoLearn,
                modifier = Modifier.testTag("settings_auto_learn_switch")
            )
        }

        if (state.isLoaded) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .glassSurface(cornerRadius = 12.dp, borderColor = palette.accent.copy(alpha = 0.5f), fillAlpha = 0.35f)
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Filled.Subtitles, contentDescription = null, tint = palette.accent, modifier = Modifier.size(18.dp))
                        Column {
                            Text(
                                text = state.activeGameName.ifBlank { state.fileName } + " (${state.format.titleFa})",
                                style = MaterialTheme.typography.titleSmall,
                                color = palette.textPrimary,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = "${state.totalCues} خط" +
                                    (if (state.totalFiles > 1) " در ${state.totalFiles} فایل" else "") +
                                    " • دوزبانه: ${state.bilingualCues} • زمان‌دار: ${state.timedCues}",
                                style = MaterialTheme.typography.labelSmall,
                                color = palette.secondary
                            )
                            if (state.activeFolderName.isNotBlank()) {
                                Text(
                                    text = "پوشه اختصاصی: ${state.activeFolderName}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = palette.textSecondary
                                )
                            }
                        }
                    }
                    Switch(
                        checked = state.isEnabled,
                        onCheckedChange = onToggleEnabled,
                        modifier = Modifier.testTag("ps5_script_enable_switch")
                    )
                }

                if (state.activeSectionsSummary.isNotBlank()) {
                    Text(
                        text = "بخش‌های شناسایی‌شده: ${state.activeSectionsSummary}",
                        style = MaterialTheme.typography.labelMedium,
                        color = palette.accent
                    )
                }

                if (state.isTimelineLocked || state.syncConfidencePercent > 0) {
                    Text(
                        text = if (state.isTimelineLocked) {
                            "🔒 قفل زمان‌بندی هوشمند فعال (${state.syncConfidencePercent}٪ دقت همگام‌سازی)"
                        } else {
                            "⏱ همگام‌سازی خودکار آماده قفل روی اولین دیالوگ (${state.syncConfidencePercent}٪)"
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = if (state.isTimelineLocked) palette.accent else SubtitleYellow
                    )
                }

                // 3-way Policy Selector for the active linked game profile
                if (activeProfile != null && activeProfile.hasLinkedPack) {
                    HorizontalDivider(color = palette.border)
                    Text(
                        text = "نحوه ترجمه برای پروفایل «${activeProfile.name}»:",
                        style = MaterialTheme.typography.labelLarge,
                        color = palette.textPrimary
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        PackTranslationPolicy.entries.forEach { policy ->
                            val isSelected = activeProfile.packTranslationPolicy == policy
                            FilterChip(
                                selected = isSelected,
                                onClick = { onSelectPackPolicy(activeProfile.id, policy) },
                                label = {
                                    Text(
                                        text = policy.shortTitleFa,
                                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal
                                    )
                                },
                                leadingIcon = if (isSelected) {
                                    { Icon(Icons.Filled.Check, contentDescription = null, modifier = Modifier.size(14.dp)) }
                                } else null,
                                modifier = Modifier.testTag("pack_policy_${policy.id}")
                            )
                        }
                    }
                    Text(
                        text = activeProfile.packTranslationPolicy.subtitleFa,
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.textSecondary
                    )
                }

                Text(
                    text = state.statusMessageFa,
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.textSecondary
                )

                if (state.activePreviewText.isNotBlank()) {
                    Surface(
                        color = Color.Black.copy(alpha = 0.55f),
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.dp, SubtitleYellow.copy(alpha = 0.45f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = state.activePreviewText,
                            style = MaterialTheme.typography.bodyMedium,
                            color = SubtitleYellow,
                            modifier = Modifier.padding(10.dp)
                        )
                    }
                }

                if (state.timedCues > 0) {
                    HorizontalDivider(color = palette.border)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        Button(
                            onClick = { if (state.isTimedPlaying) onPauseTimed() else onStartTimed() },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = if (state.isTimedPlaying) SubtitleYellow else palette.accent,
                                contentColor = Color.Black
                            ),
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.weight(1.2f)
                        ) {
                            Icon(
                                if (state.isTimedPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(if (state.isTimedPlaying) "مکث همگام‌سازی" else "شروع همگام‌سازی", fontWeight = FontWeight.Bold)
                        }
                        OutlinedButton(
                            onClick = onStopTimed,
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.weight(0.7f)
                        ) {
                            Icon(Icons.Filled.Stop, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("ریست")
                        }
                    }

                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        FilterChip(
                            selected = false,
                            onClick = { onNudgeOffsetMs(-2000L) },
                            label = { Text("-۲ ثانیه") },
                            leadingIcon = { Icon(Icons.Filled.FastRewind, contentDescription = null, modifier = Modifier.size(14.dp)) }
                        )
                        FilterChip(
                            selected = false,
                            onClick = { onNudgeOffsetMs(-500L) },
                            label = { Text("-۰.۵ ثانیه") }
                        )
                        FilterChip(
                            selected = false,
                            onClick = { onNudgeOffsetMs(500L) },
                            label = { Text("+۰.۵ ثانیه") }
                        )
                        FilterChip(
                            selected = false,
                            onClick = { onNudgeOffsetMs(2000L) },
                            label = { Text("+۲ ثانیه") },
                            leadingIcon = { Icon(Icons.Filled.FastForward, contentDescription = null, modifier = Modifier.size(14.dp)) }
                        )
                    }
                }

                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Button(
                        onClick = onOpenFileEditor,
                        colors = ButtonDefaults.buttonColors(containerColor = palette.accent, contentColor = Color.Black),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier
                            .weight(1.2f)
                            .testTag("settings_open_pack_file_editor_btn")
                    ) {
                        Icon(Icons.Filled.FolderOpen, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("ویرایش فایل‌ها و خطوط", fontWeight = FontWeight.Bold)
                    }
                    OutlinedButton(
                        onClick = onClear,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.weight(0.8f)
                    ) {
                        Icon(Icons.Filled.Stop, contentDescription = null, tint = palette.textSecondary, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("توقف موقت", color = palette.textSecondary)
                    }
                }
            }
        }

        val hasDefaultGta = installedPacks.any { it.packId == com.example.engine.GameSubtitlePackRepository.DEFAULT_GTA_V_PACK_ID }
        if (!hasDefaultGta) {
            OutlinedButton(
                onClick = onRestoreDefaultGtaV,
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("بازیابی مخزن پیش‌فرض فارسی GTA V (برای تست)")
            }
        }

        // Dedicated Per-Game Subtitle Folders List
        if (installedPacks.isNotEmpty()) {
            HorizontalDivider(color = palette.border)
            Text(
                text = "پوشه‌های مخزن بازی‌های نصب‌شده (${installedPacks.size} بازی):",
                style = MaterialTheme.typography.labelLarge,
                color = palette.textPrimary
            )
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                installedPacks.forEach { pack ->
                    val isActive = state.isLoaded && state.activePackId == pack.packId
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .glassSurface(
                                cornerRadius = 12.dp,
                                accentTint = if (isActive) palette.accent else null,
                                borderColor = if (isActive) palette.accent else palette.border,
                                fillAlpha = if (isActive) 0.24f else 0.42f
                            )
                            .clickable { onActivatePack(pack.packId) }
                            .padding(horizontal = 12.dp, vertical = 10.dp)
                            .testTag("installed_pack_row_${pack.packId}"),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .padding(end = 8.dp),
                            verticalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            Text(
                                text = (if (isActive) "✓ " else "📦 ") + pack.gameName,
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                color = if (isActive) palette.accent else palette.textPrimary
                            )
                            Text(
                                text = "${pack.totalCues} خط • ${pack.buildSectionsSummaryFa()}",
                                style = MaterialTheme.typography.labelSmall,
                                color = palette.secondary
                            )
                            Text(
                                text = "پوشه: ${pack.folderName}",
                                style = MaterialTheme.typography.labelSmall,
                                color = palette.textSecondary
                            )
                        }
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            if (!isActive) {
                                TextButton(onClick = { onActivatePack(pack.packId) }) {
                                    Text("فعال", color = palette.accent, fontWeight = FontWeight.Bold)
                                }
                            }
                            IconButton(
                                onClick = { onDeletePack(pack.packId) },
                                modifier = Modifier.size(36.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Delete,
                                    contentDescription = "حذف پوشه ${pack.gameName}",
                                    tint = AlertRed,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    }
                }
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
