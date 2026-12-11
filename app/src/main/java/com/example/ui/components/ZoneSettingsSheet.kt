package com.example.ui.components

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
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.example.model.AppFontChoice
import com.example.model.DisplayDestination
import com.example.model.ZoneConfig
import com.example.model.ZoneGroup
import com.example.ui.theme.LocalXboxThemeColors
import com.example.ui.theme.SubtitleYellow

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ZoneSettingsDialog(
    zone: ZoneConfig,
    onUpdate: ((ZoneConfig) -> ZoneConfig) -> Unit,
    onDismiss: () -> Unit
) {
    val palette = LocalXboxThemeColors.current
    val textSwatches = listOf(
        0xFFFFD600L, 0xFFFFFFFFL, 0xFF00E5FFL, 0xFF00FF66L,
        0xFFFF9100L, 0xFFF472B6L, 0xFFFF2E93L, 0xFFEF4444L,
        0xFF38BDF8L, 0xFFA3E635L, 0xFFC084FCL, 0xFF2DD4BFL,
        0xFFFDE047L, 0xFFCBD5E1L
    )
    val bgSwatches = listOf(
        0xFF000000L, 0xFF060A10L, 0xFF0F172AL, 0xFF1A1F2CL,
        0xFF1F2937L, 0xFF064E3BL, 0xFF0C4A6EL, 0xFF1E1B4BL,
        0xFF311042L, 0xFF450A0AL, 0xFF422006L, 0xFF1E293BL,
        0xFF334155L, 0xFFFFFFFFL
    )

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                Text("تنظیمات مستقل کادر ${zone.group.titleFa}", color = Color(zone.group.defaultColorHex))
            }
        },
        text = {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("فعال بودن این کادر", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                        Switch(
                            checked = zone.isActive,
                            onCheckedChange = { c -> onUpdate { it.copy(isActive = c) } }
                        )
                    }

                    Text("مقصد نمایش ترجمه:", style = MaterialTheme.typography.labelMedium)
                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        DisplayDestination.entries.forEach { dest ->
                            FilterChip(
                                selected = zone.destination == dest,
                                onClick = { onUpdate { it.copy(destination = dest) } },
                                label = { Text(dest.titleFa) }
                            )
                        }
                    }

                    Text("فونت این کادر:", style = MaterialTheme.typography.labelMedium)
                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        AppFontChoice.entries.forEach { font ->
                            FilterChip(
                                selected = zone.fontChoice == font,
                                onClick = { onUpdate { it.copy(fontChoice = font) } },
                                label = { Text(font.titleFa) }
                            )
                        }
                    }

                    Text("اندازه فونت: ${zone.fontSizeSp.toInt()} sp", style = MaterialTheme.typography.bodySmall)
                    Slider(
                        value = zone.fontSizeSp,
                        onValueChange = { v -> onUpdate { it.copy(fontSizeSp = v) } },
                        valueRange = 12f..34f
                    )

                    Text("رنگ متن (${textSwatches.size} رنگ):", style = MaterialTheme.typography.labelMedium)
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        textSwatches.forEach { hex ->
                            val selected = zone.textColorHex == hex
                            Box(
                                modifier = Modifier
                                    .size(28.dp)
                                    .clip(CircleShape)
                                    .background(Color(hex))
                                    .border(
                                        width = if (selected) 3.dp else 1.dp,
                                        color = if (selected) palette.accent else Color.Gray,
                                        shape = CircleShape
                                    )
                                    .clickable { onUpdate { it.copy(textColorHex = hex) } }
                            )
                        }
                    }

                    Text("رنگ پس‌زمینه (${bgSwatches.size} رنگ):", style = MaterialTheme.typography.labelMedium)
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        bgSwatches.forEach { hex ->
                            val selected = zone.bgColorHex == hex
                            Box(
                                modifier = Modifier
                                    .size(28.dp)
                                    .clip(CircleShape)
                                    .background(Color(hex))
                                    .border(
                                        width = if (selected) 3.dp else 1.dp,
                                        color = if (selected) palette.accent else Color.Gray,
                                        shape = CircleShape
                                    )
                                    .clickable { onUpdate { it.copy(bgColorHex = hex) } }
                            )
                        }
                    }

                    Text("شفافیت پس‌زمینه: ${(zone.bgOpacity * 100).toInt()}%", style = MaterialTheme.typography.bodySmall)
                    Slider(
                        value = zone.bgOpacity,
                        onValueChange = { v -> onUpdate { it.copy(bgOpacity = v) } },
                        valueRange = 0f..1f
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("کادر و حاشیه رنگی", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                        Switch(checked = zone.hasBorder, onCheckedChange = { c -> onUpdate { it.copy(hasBorder = c) } })
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("سایه متن خوانا", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                        Switch(checked = zone.hasShadow, onCheckedChange = { c -> onUpdate { it.copy(hasShadow = c) } })
                    }

                    if (zone.group == ZoneGroup.SUBTITLE || zone.group == ZoneGroup.FREE) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                "خواندن صوتی فارسی برای این کادر",
                                style = MaterialTheme.typography.bodyMedium,
                                color = palette.accent,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.weight(1f)
                            )
                            Switch(checked = zone.ttsEnabled, onCheckedChange = { c -> onUpdate { it.copy(ttsEnabled = c) } })
                        }
                    } else {
                        Text(
                            text = "نکته: خواندن صوتی فقط برای کادرهای «زیرنویس» و «آزاد» فعال است تا هنگام بازی تداخل صوتی ایجاد نشود.",
                            style = MaterialTheme.typography.bodySmall,
                            color = SubtitleYellow
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("بستن") }
        }
    )
}
