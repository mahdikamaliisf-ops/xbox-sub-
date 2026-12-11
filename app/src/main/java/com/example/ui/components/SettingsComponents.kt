package com.example.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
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
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.example.engine.DownloadProgressState
import com.example.engine.DownloadStatus
import com.example.ui.theme.AlertRed
import com.example.ui.theme.LocalXboxThemeColors
import com.example.ui.theme.SubtitleYellow

@Composable
fun SettingsSectionCard(
    title: String,
    subtitle: String? = null,
    content: @Composable () -> Unit
) {
    val palette = LocalXboxThemeColors.current
    GlassCard(
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(title, style = MaterialTheme.typography.titleMedium, color = palette.accent)
            if (!subtitle.isNullOrBlank()) {
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = palette.textSecondary)
            }
            content()
        }
    }
}

@Composable
fun ResumablePackRow(
    title: String,
    statusLabel: String,
    statusColor: Color,
    detailsText: String,
    defaultUrl: String,
    progress: DownloadProgressState,
    onConfirmDownload: (url: String) -> Unit,
    onPause: () -> Unit,
    onDelete: () -> Unit,
    downloadButtonLabel: String = if (defaultUrl.isBlank()) "دریافت از لینک سفارشی" else "دانلود بسته"
) {
    val palette = LocalXboxThemeColors.current
    var showConfirmDialog by remember { mutableStateOf(false) }
    var editableUrl by remember(defaultUrl) { mutableStateOf(defaultUrl) }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .glassSurface(cornerRadius = 14.dp, fillAlpha = 0.48f)
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                color = palette.textPrimary,
                modifier = Modifier.weight(1f).padding(end = 8.dp)
            )
            Text(
                text = statusLabel,
                style = MaterialTheme.typography.labelSmall,
                color = statusColor,
                fontWeight = FontWeight.Bold,
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .background(statusColor.copy(alpha = 0.14f))
                    .padding(horizontal = 8.dp, vertical = 4.dp)
            )
        }

        if (detailsText.isNotBlank()) {
            Text(detailsText, style = MaterialTheme.typography.bodySmall, color = palette.textSecondary)
        }

        if (progress.status == DownloadStatus.DOWNLOADING || progress.status == DownloadStatus.PAUSED) {
            val pctFraction = if (progress.totalBytes > 0L) {
                (progress.downloadedBytes.toFloat() / progress.totalBytes.toFloat()).coerceIn(0f, 1f)
            } else {
                (progress.progressPercent / 100f).coerceIn(0f, 1f)
            }
            LinearProgressIndicator(
                progress = { pctFraction },
                modifier = Modifier.fillMaxWidth(),
                color = if (progress.status == DownloadStatus.PAUSED) SubtitleYellow else palette.accent
            )
            val totalKb = if (progress.totalBytes > 0L) "${progress.totalBytes / 1024} KB" else "نامشخص"
            Text(
                text = "${progress.progressPercent}%  •  ${progress.downloadedBytes / 1024} KB / $totalKb",
                style = MaterialTheme.typography.labelSmall,
                color = palette.secondary
            )
        }

        progress.errorMessage?.let { err ->
            if (progress.status == DownloadStatus.FAILED ||
                progress.status == DownloadStatus.CORRUPT ||
                progress.status == DownloadStatus.PAUSED
            ) {
                Text(
                    text = err,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (progress.status == DownloadStatus.PAUSED) SubtitleYellow else AlertRed
                )
            }
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            when (progress.status) {
                DownloadStatus.DOWNLOADING -> {
                    OutlinedButton(onClick = onPause, modifier = Modifier.weight(1f), shape = RoundedCornerShape(10.dp)) {
                        Text("توقف موقت (ذخیره برای ادامه)")
                    }
                }
                DownloadStatus.PAUSED -> {
                    Button(
                        onClick = { showConfirmDialog = true },
                        colors = ButtonDefaults.buttonColors(containerColor = palette.secondary, contentColor = Color.Black),
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(10.dp)
                    ) {
                        Text("ادامه دانلود", fontWeight = FontWeight.Bold)
                    }
                    OutlinedButton(onClick = onDelete, shape = RoundedCornerShape(10.dp)) {
                        Text("حذف", color = AlertRed)
                    }
                }
                DownloadStatus.COMPLETED -> {
                    OutlinedButton(onClick = { showConfirmDialog = true }, modifier = Modifier.weight(1f), shape = RoundedCornerShape(10.dp)) {
                        Text("به‌روزرسانی / دانلود مجدد")
                    }
                    OutlinedButton(onClick = onDelete, shape = RoundedCornerShape(10.dp)) {
                        Text("حذف بسته", color = AlertRed)
                    }
                }
                else -> {
                    Button(
                        onClick = { showConfirmDialog = true },
                        colors = ButtonDefaults.buttonColors(containerColor = palette.accent, contentColor = Color.Black),
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(10.dp)
                    ) {
                        Text(downloadButtonLabel, fontWeight = FontWeight.Bold)
                    }
                    if (progress.status == DownloadStatus.CORRUPT) {
                        OutlinedButton(onClick = onDelete, shape = RoundedCornerShape(10.dp)) {
                            Text("پاکسازی", color = AlertRed)
                        }
                    }
                }
            }
        }
    }

    if (showConfirmDialog) {
        AlertDialog(
            onDismissRequest = { showConfirmDialog = false },
            title = { Text("تأیید و اجازه دانلود: $title") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "آیا اجازه دانلود و ذخیره این بسته روی حافظه دستگاه را می‌دهید؟ در صورت قطع اتصال، دانلود در نوبت بعدی از ادامه دریافت می‌شود.",
                        style = MaterialTheme.typography.bodySmall
                    )
                    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                        OutlinedTextField(
                            value = editableUrl,
                            onValueChange = { editableUrl = it },
                            label = { Text("URL منبع دانلود") },
                            singleLine = true,
                            isError = editableUrl.isBlank(),
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    if (editableUrl.isBlank()) {
                        Text(
                            "آدرس مستقیم فایل را وارد کنید.",
                            style = MaterialTheme.typography.labelSmall,
                            color = AlertRed
                        )
                    }
                }
            },
            confirmButton = {
                Button(
                    enabled = editableUrl.isNotBlank(),
                    onClick = {
                        showConfirmDialog = false
                        onConfirmDownload(editableUrl.trim())
                    }
                ) { Text("اجازه و شروع دانلود") }
            },
            dismissButton = {
                TextButton(onClick = { showConfirmDialog = false }) { Text("لغو") }
            }
        )
    }
}
