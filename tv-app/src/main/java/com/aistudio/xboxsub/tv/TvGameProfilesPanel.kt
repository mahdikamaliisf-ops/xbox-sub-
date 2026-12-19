package com.aistudio.xboxsub.tv

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Save
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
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
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TvGameProfilesPanel(
    profiles: List<TvGameProfile>,
    activeProfileId: String?,
    onApplyProfile: (String) -> Unit,
    onRestoreActiveProfile: () -> Unit,
    onSaveNewProfile: (name: String, note: String) -> Unit,
    onUpdateProfile: (String) -> Unit,
    onRenameProfile: (id: String, newName: String, newNote: String) -> Unit,
    onDeleteProfile: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = LocalTvThemePalette.current
    val activeProfile = remember(profiles, activeProfileId) {
        profiles.firstOrNull { it.id == activeProfileId }
    }

    var showCreateDialog by remember { mutableStateOf(false) }
    var editingProfile by remember { mutableStateOf<TvGameProfile?>(null) }
    var pendingDeleteProfile by remember { mutableStateOf<TvGameProfile?>(null) }

    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Header Action Card: Active Profile & Quick Restore
        Card(
            colors = CardDefaults.cardColors(containerColor = palette.card),
            shape = MaterialTheme.shapes.medium,
            border = BorderStroke(1.5.dp, palette.accent.copy(alpha = 0.5f)),
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Bookmark,
                            contentDescription = null,
                            tint = palette.accent,
                            modifier = Modifier.size(20.dp)
                        )
                        Text(
                            text = "پروفایل‌های اختصاصی هر بازی",
                            style = MaterialTheme.typography.titleMedium.copy(color = palette.textPrimary)
                        )
                        if (activeProfile != null) {
                            Surface(
                                color = palette.accent.copy(alpha = 0.2f),
                                shape = RoundedCornerShape(6.dp),
                                border = BorderStroke(1.dp, palette.accent)
                            ) {
                                Text(
                                    text = "فعال: ${activeProfile.name}",
                                    color = palette.accent,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                                )
                            }
                        }
                    }
                    Text(
                        text = "جای متن، ابعاد ۴ کادر، رنگ، فونت و تم هر بازی را یک‌بار ذخیره کنید تا هر زمان تنظیمات به‌هم ریخت با یک دکمه فوراً برگردد.",
                        style = MaterialTheme.typography.bodySmall.copy(color = palette.textSecondary)
                    )
                }

                Spacer(modifier = Modifier.width(12.dp))

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (activeProfile != null) {
                        TvFocusButton(
                            text = "بازگردانی سریع",
                            icon = Icons.Default.Refresh,
                            accentColor = SubtitleYellow,
                            testTag = "tv_quick_restore_profile_btn",
                            onClick = onRestoreActiveProfile
                        )
                        TvFocusButton(
                            text = "ذخیره روی فعال",
                            icon = Icons.Default.Save,
                            accentColor = CyberCyan,
                            testTag = "tv_update_active_profile_btn",
                            onClick = { onUpdateProfile(activeProfile.id) }
                        )
                    }
                    TvFocusButton(
                        text = "پروفایل جدید",
                        icon = Icons.Default.Add,
                        accentColor = palette.accent,
                        testTag = "tv_create_profile_btn",
                        onClick = { showCreateDialog = true }
                    )
                }
            }
        }

        // Responsive TV Grid of Saved Game Profiles
        LazyVerticalGrid(
            columns = GridCells.Adaptive(minSize = 270.dp),
            contentPadding = PaddingValues(bottom = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.weight(1f)
        ) {
            items(profiles, key = { it.id }) { profile ->
                TvGameProfileCard(
                    profile = profile,
                    isActive = profile.id == activeProfileId,
                    onApply = { onApplyProfile(profile.id) },
                    onOverwrite = { onUpdateProfile(profile.id) },
                    onRename = { editingProfile = profile },
                    onDelete = { pendingDeleteProfile = profile }
                )
            }
        }
    }

    if (showCreateDialog) {
        TvProfileNameDialog(
            title = "ذخیره تنظیمات فعلی به‌عنوان پروفایل بازی",
            initialName = "",
            initialNote = "چیدمان اختصاصی من",
            confirmLabel = "ذخیره پروفایل",
            onConfirm = { name, note ->
                onSaveNewProfile(name, note)
                showCreateDialog = false
            },
            onDismiss = { showCreateDialog = false }
        )
    }

    editingProfile?.let { target ->
        TvProfileNameDialog(
            title = "ویرایش نام پروفایل",
            initialName = target.name,
            initialNote = target.note,
            confirmLabel = "ثبت تغییرات",
            onConfirm = { newName, newNote ->
                onRenameProfile(target.id, newName, newNote)
                editingProfile = null
            },
            onDismiss = { editingProfile = null }
        )
    }

    pendingDeleteProfile?.let { target ->
        AlertDialog(
            onDismissRequest = { pendingDeleteProfile = null },
            containerColor = palette.surface,
            title = { Text("حذف پروفایل «${target.name}»؟", color = palette.textPrimary, fontWeight = FontWeight.Bold) },
            text = {
                Text(
                    "چیدمان ذخیره‌شده برای این بازی حذف خواهد شد. تنظیمات فعلی روی صفحه دست‌نخورده می‌ماند.",
                    color = palette.textSecondary,
                    fontSize = 13.sp
                )
            },
            confirmButton = {
                TvFocusButton(
                    text = "بله، حذف شود",
                    accentColor = AlertRed,
                    onClick = {
                        onDeleteProfile(target.id)
                        pendingDeleteProfile = null
                    }
                )
            },
            dismissButton = {
                TvFocusButton(
                    text = "انصراف",
                    accentColor = palette.textPrimary,
                    onClick = { pendingDeleteProfile = null }
                )
            }
        )
    }
}

@Composable
private fun TvGameProfileCard(
    profile: TvGameProfile,
    isActive: Boolean,
    onApply: () -> Unit,
    onOverwrite: () -> Unit,
    onRename: () -> Unit,
    onDelete: () -> Unit
) {
    val palette = LocalTvThemePalette.current
    val accent = remember(profile.themePreset) { Color(profile.themePreset.accentHex) }

    Card(
        colors = CardDefaults.cardColors(
            containerColor = if (isActive) palette.card else palette.surface
        ),
        shape = MaterialTheme.shapes.medium,
        border = BorderStroke(
            width = if (isActive) 2.dp else 1.dp,
            color = if (isActive) palette.accent else palette.border
        ),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("tv_profile_card_${profile.id}")
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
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
                    Box(
                        modifier = Modifier
                            .size(10.dp)
                            .clip(CircleShape)
                            .background(accent)
                    )
                    Text(
                        text = profile.name,
                        color = if (isActive) palette.accent else palette.textPrimary,
                        fontWeight = FontWeight.Bold,
                        fontSize = 14.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Surface(
                    color = if (isActive) palette.accent.copy(alpha = 0.2f) else DarkSurfaceVariant,
                    shape = RoundedCornerShape(6.dp)
                ) {
                    Text(
                        text = when {
                            isActive -> "فعال"
                            profile.isBuiltIn -> "آماده"
                            else -> "شخصی"
                        },
                        color = if (isActive) palette.accent else palette.textSecondary,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                    )
                }
            }

            if (profile.note.isNotBlank()) {
                Text(
                    text = profile.note,
                    color = palette.textSecondary,
                    fontSize = 11.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }

            // Ultra-lightweight 16:9 mini-preview showing exact saved box layout
            MiniTvLayoutPreview(groups = profile.groups)

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                TvFocusButton(
                    text = if (isActive) "بازگردانی" else "اعمال",
                    icon = if (isActive) Icons.Default.Refresh else Icons.Default.CheckCircle,
                    accentColor = if (isActive) SubtitleYellow else palette.accent,
                    onClick = onApply,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("tv_apply_profile_${profile.id}")
                )
                TvFocusButton(
                    text = "به‌روزرسانی",
                    icon = Icons.Default.Save,
                    accentColor = CyberCyan,
                    onClick = onOverwrite,
                    modifier = Modifier.weight(1f)
                )
            }

            if (!profile.isBuiltIn) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    TvFocusButton(
                        text = "تغییر نام",
                        icon = Icons.Default.Edit,
                        accentColor = palette.textPrimary,
                        onClick = onRename,
                        modifier = Modifier.weight(1f)
                    )
                    TvFocusButton(
                        text = "حذف",
                        icon = Icons.Default.Delete,
                        accentColor = AlertRed,
                        onClick = onDelete,
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }
    }
}

@Composable
private fun MiniTvLayoutPreview(groups: Map<TvGroupType, TvGroupStyleConfig>) {
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        androidx.compose.foundation.Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(16f / 9f)
                .clip(RoundedCornerShape(8.dp))
                .background(Color(0xFF070C16))
        ) {
            TvGroupType.entries.forEach { g ->
                val cfg = groups[g] ?: return@forEach
                if (!cfg.enabled) return@forEach
                val x = cfg.xPercent.coerceIn(0f, 1f) * size.width
                val y = cfg.yPercent.coerceIn(0f, 1f) * size.height
                val w = (cfg.widthPercent.coerceIn(0.05f, 1f) * size.width).coerceAtMost(size.width - x)
                val h = (cfg.heightPercent.coerceIn(0.04f, 1f) * size.height).coerceAtMost(size.height - y)
                drawRoundRect(
                    color = Color(cfg.textColorHex).copy(alpha = 0.25f),
                    topLeft = androidx.compose.ui.geometry.Offset(x, y),
                    size = androidx.compose.ui.geometry.Size(w, h),
                    cornerRadius = androidx.compose.ui.geometry.CornerRadius(4f, 4f)
                )
                drawRoundRect(
                    color = Color(cfg.textColorHex).copy(alpha = 0.85f),
                    topLeft = androidx.compose.ui.geometry.Offset(x, y),
                    size = androidx.compose.ui.geometry.Size(w, h),
                    cornerRadius = androidx.compose.ui.geometry.CornerRadius(4f, 4f),
                    style = androidx.compose.ui.graphics.drawscope.Stroke(width = 1.5f)
                )
            }
        }
    }
    val sub = groups[TvGroupType.SUBTITLE]
    if (sub != null) {
        Text(
            text = "زیرنویس: ${sub.fontSizeSp.roundToInt()}sp • ${if (sub.hasBorder) "با کادر" else "بدون کادر"} • شفافیت ${(sub.bgOpacity * 100).roundToInt()}٪",
            color = TextSecondary,
            fontSize = 10.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TvProfileNameDialog(
    title: String,
    initialName: String,
    initialNote: String,
    confirmLabel: String,
    onConfirm: (name: String, note: String) -> Unit,
    onDismiss: () -> Unit
) {
    val palette = LocalTvThemePalette.current
    var name by remember(initialName) { mutableStateOf(initialName) }
    var note by remember(initialNote) { mutableStateOf(initialNote) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = palette.surface,
        title = {
            Text(text = title, color = palette.textPrimary, fontWeight = FontWeight.Bold, fontSize = 16.sp)
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "انتخاب سریع نام بازی (مناسب ریموت کنترل):",
                    color = palette.textSecondary,
                    fontSize = 11.sp
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    TvGameProfile.QUICK_GAME_NAMES.forEach { presetName ->
                        TvOptionChip(
                            label = presetName,
                            selected = name.equals(presetName, ignoreCase = true),
                            accentColor = palette.secondary,
                            onClick = { name = presetName }
                        )
                    }
                }
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("نام بازی / پروفایل") },
                    singleLine = true,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = palette.accent,
                        unfocusedBorderColor = palette.border,
                        focusedTextColor = palette.textPrimary,
                        unfocusedTextColor = palette.textPrimary
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("tv_profile_name_input")
                )
                OutlinedTextField(
                    value = note,
                    onValueChange = { note = it },
                    label = { Text("توضیح کوتاه (اختیاری)") },
                    singleLine = true,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = palette.accent,
                        unfocusedBorderColor = palette.border,
                        focusedTextColor = palette.textPrimary,
                        unfocusedTextColor = palette.textPrimary
                    ),
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            TvFocusButton(
                text = confirmLabel,
                icon = Icons.Default.Save,
                accentColor = palette.accent,
                testTag = "tv_confirm_profile_dialog_btn",
                onClick = {
                    val trimmed = name.trim()
                    if (trimmed.isNotEmpty()) {
                        onConfirm(trimmed, note.trim())
                    }
                }
            )
        },
        dismissButton = {
            TvFocusButton(
                text = "انصراف",
                accentColor = palette.textSecondary,
                onClick = onDismiss
            )
        }
    )
}
