package com.aistudio.xboxsub.tv

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle

@Composable
fun TvSetupWizard(
    tvIp: String,
    hasOverlayPermission: Boolean,
    isWakeLockActive: Boolean,
    onRequestOverlayPermission: () -> Unit,
    onRequestBatteryExemption: () -> Unit,
    onRefreshPermissions: () -> Unit,
    onCompleteWizard: () -> Unit
) {
    val palette = LocalTvThemePalette.current
    var step by remember { mutableIntStateOf(0) }
    val statusNotice by TvReceiverManager.overlayStatusMessage.collectAsStateWithLifecycle()

    BackHandler(enabled = step > 0) {
        step -= 1
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(palette.background)
            .padding(28.dp),
        contentAlignment = Alignment.Center
    ) {
        Surface(
            color = palette.surface,
            shape = RoundedCornerShape(10.dp),
            border = BorderStroke(1.dp, palette.border),
            modifier = Modifier.fillMaxWidth(0.76f)
        ) {
            Column(
                modifier = Modifier.padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Surface(
                            color = palette.accent,
                            shape = RoundedCornerShape(8.dp),
                            modifier = Modifier.size(38.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(TvIcons.Tv, contentDescription = null, tint = Color.Black, modifier = Modifier.size(20.dp))
                            }
                        }
                        Spacer(modifier = Modifier.width(12.dp))
                        Column {
                            Text(
                                text = "راه‌اندازی XboxSub TV",
                                style = MaterialTheme.typography.titleLarge.copy(color = palette.textPrimary)
                            )
                            Text(
                                text = "گام ${step + 1} از ۳",
                                style = MaterialTheme.typography.bodySmall.copy(color = palette.textSecondary)
                            )
                        }
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        (0..2).forEach { idx ->
                            Box(
                                modifier = Modifier
                                    .width(if (idx == step) 22.dp else 10.dp)
                                    .height(4.dp)
                                    .background(
                                        if (idx <= step) palette.accent else DarkSurfaceVariant,
                                        RoundedCornerShape(2.dp)
                                    )
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(20.dp))

                when (step) {
                    0 -> WizardStepContent(
                        icon = TvIcons.Layers,
                        accent = palette.accent,
                        title = "مجوز نمایش روی سایر برنامه‌ها",
                        description = "برای نمایش زیرنویس روی ورودی HDMI و بازی‌ها، مجوز Display over other apps را فعال کنید.",
                        statusText = if (hasOverlayPermission) "مجوز فعال است" else "نیازمند فعال‌سازی",
                        statusOk = hasOverlayPermission,
                        actionLabel = if (hasOverlayPermission) "بررسی مجدد" else "باز کردن تنظیمات مجوز",
                        onAction = {
                            if (hasOverlayPermission) onRefreshPermissions()
                            else onRequestOverlayPermission()
                        }
                    )

                    1 -> WizardStepContent(
                        icon = TvIcons.Battery,
                        accent = SubtitleYellow,
                        title = "پایداری در پس‌زمینه (WakeLock)",
                        description = "از بسته شدن سرویس هنگام بازی روی HDMI جلوگیری می‌کند.",
                        statusText = if (isWakeLockActive) "WakeLock فعال است" else "نیازمند بررسی",
                        statusOk = isWakeLockActive,
                        actionLabel = "تنظیم معافیت باتری",
                        onAction = onRequestBatteryExemption
                    )

                    2 -> WizardStepContent(
                        icon = TvIcons.Wifi,
                        accent = palette.accent,
                        title = "اتصال به اپ موبایل",
                        description = "گوشی و تلویزیون را به یک Wi-Fi متصل کنید.",
                        statusText = "$tvIp:${TvHttpServer.boundPort}",
                        statusOk = true,
                        actionLabel = "بررسی شبکه",
                        onAction = onRefreshPermissions
                    )
                }

                if (!statusNotice.isNullOrBlank()) {
                    Spacer(modifier = Modifier.height(12.dp))
                    Surface(
                        color = DarkSurfaceCard,
                        shape = RoundedCornerShape(8.dp),
                        border = BorderStroke(1.dp, SubtitleYellow),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = statusNotice.orEmpty(),
                            color = SubtitleYellow,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                        )
                    }
                }

                Spacer(modifier = Modifier.height(20.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    TvWizardButton(
                        text = if (step > 0) "قبلی" else "رد کردن",
                        isPrimary = false,
                        onClick = { if (step > 0) step -= 1 else onCompleteWizard() }
                    )

                    TvWizardButton(
                        text = if (step < 2) "بعدی" else "شروع",
                        isPrimary = true,
                        testTag = "wizard_next_btn",
                        onClick = { if (step < 2) step += 1 else onCompleteWizard() }
                    )
                }
            }
        }
    }
}

@Composable
private fun WizardStepContent(
    icon: ImageVector,
    accent: Color,
    title: String,
    description: String,
    statusText: String,
    statusOk: Boolean,
    actionLabel: String,
    onAction: () -> Unit
) {
    val palette = LocalTvThemePalette.current
    Surface(
        color = DarkSurfaceCard,
        shape = RoundedCornerShape(8.dp),
        border = BorderStroke(1.dp, BorderHighlight),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(20.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Icon(icon, contentDescription = null, tint = accent, modifier = Modifier.size(34.dp))
            Spacer(modifier = Modifier.height(10.dp))
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium.copy(color = palette.textPrimary),
                textAlign = TextAlign.Center
            )
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = description,
                style = MaterialTheme.typography.bodyMedium.copy(color = palette.textSecondary, lineHeight = 20.sp),
                textAlign = TextAlign.Center
            )
            Spacer(modifier = Modifier.height(12.dp))

            Surface(
                color = if (statusOk) palette.accent.copy(alpha = 0.14f) else AlertRed.copy(alpha = 0.14f),
                shape = RoundedCornerShape(6.dp),
                border = BorderStroke(1.dp, if (statusOk) palette.accent else AlertRed)
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        Icons.Default.CheckCircle,
                        contentDescription = null,
                        tint = if (statusOk) palette.accent else AlertRed,
                        modifier = Modifier.size(14.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = statusText,
                        color = if (statusOk) palette.accent else AlertRed,
                        fontSize = 11.sp,
                        fontFamily = JetBrainsMonoFamily,
                        fontWeight = FontWeight.Bold
                    )
                }
            }

            Spacer(modifier = Modifier.height(12.dp))
            TvWizardButton(text = actionLabel, isPrimary = false, onClick = onAction)
        }
    }
}

@Composable
fun TvWizardButton(
    text: String,
    isPrimary: Boolean,
    testTag: String = "",
    onClick: () -> Unit
) {
    val palette = LocalTvThemePalette.current
    var focused by remember { mutableStateOf(false) }

    Button(
        onClick = onClick,
        colors = ButtonDefaults.buttonColors(
            containerColor = when {
                isPrimary && focused -> XboxBrightNeon
                isPrimary -> palette.accent
                focused -> DarkSurfaceVariant
                else -> DarkSurfaceCard
            }
        ),
        shape = RoundedCornerShape(8.dp),
        border = BorderStroke(
            width = if (focused) 2.dp else 1.dp,
            color = if (focused) Color.White else if (isPrimary) palette.accent else BorderHighlight
        ),
        modifier = Modifier
            .heightIn(min = 48.dp)
            .onFocusChanged { focused = it.isFocused }
            .then(if (testTag.isNotEmpty()) Modifier.testTag(testTag) else Modifier)
            .focusable()
    ) {
        Text(
            text = text,
            color = if (isPrimary) Color.Black else palette.textPrimary,
            fontWeight = FontWeight.Bold,
            fontSize = 12.sp,
            modifier = Modifier.padding(horizontal = 8.dp)
        )
    }
}
