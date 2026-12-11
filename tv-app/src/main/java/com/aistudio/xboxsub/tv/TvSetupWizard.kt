package com.aistudio.xboxsub.tv

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BatteryChargingFull
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.Tv
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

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
    var step by remember { mutableIntStateOf(0) }
    val statusNotice by TvReceiverManager.overlayStatusMessage.collectAsState()

    BackHandler(enabled = step > 0) {
        step -= 1
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.radialGradient(
                    listOf(Color(0xFF0E2118), DarkBackground)
                )
            )
            .padding(32.dp),
        contentAlignment = Alignment.Center
    ) {
        Card(
            colors = CardDefaults.cardColors(containerColor = DarkSurface),
            shape = RoundedCornerShape(24.dp),
            border = BorderStroke(2.dp, XboxNeon),
            modifier = Modifier
                .fillMaxWidth(0.78f)
        ) {
            Column(
                modifier = Modifier.padding(28.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                // Header
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            modifier = Modifier
                                .size(44.dp)
                                .background(Brush.linearGradient(listOf(XboxNeon, XboxGreen)), CircleShape),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(Icons.Default.Tv, contentDescription = null, tint = Color.Black, modifier = Modifier.size(24.dp))
                        }
                        Spacer(modifier = Modifier.width(12.dp))
                        Column {
                            Text(
                                text = "راه‌اندازی اولیه XboxSub TV",
                                style = MaterialTheme.typography.titleLarge.copy(color = TextPrimary)
                            )
                            Text(
                                text = "گام ${step + 1} از ۳ • توسعه‌دهنده: مهدی کمالی • کنترل با ریموت، OK و موس",
                                style = MaterialTheme.typography.bodySmall.copy(color = CyberCyan)
                            )
                        }
                    }

                    // Step Dots
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        (0..2).forEach { idx ->
                            Box(
                                modifier = Modifier
                                    .size(if (idx == step) 14.dp else 10.dp)
                                    .background(
                                        if (idx <= step) XboxNeon else DarkSurfaceVariant,
                                        CircleShape
                                    )
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(24.dp))

                when (step) {
                    0 -> WizardStepContent(
                        icon = Icons.Default.Layers,
                        accent = CyberCyan,
                        title = "۱. مجوز نمایش روی سایر برنامه‌ها (Overlay)",
                        description = "برای اینکه زیرنویس فارسی مستقیماً روی تصویر کنسول‌های Xbox و PlayStation در ورودی‌های HDMI و دیگر برنامه‌ها نمایش داده شود، فعال بودن مجوز «Display over other apps» الزامی است.",
                        statusText = if (hasOverlayPermission) "وضعیت فعلی: مجوز فعال است" else "وضعیت فعلی: نیازمند فعال‌سازی در تنظیمات تلویزیون",
                        statusOk = hasOverlayPermission,
                        actionLabel = if (hasOverlayPermission) "بررسی مجدد مجوز" else "باز کردن تنظیمات مجوز Overlay",
                        onAction = {
                            if (hasOverlayPermission) onRefreshPermissions()
                            else onRequestOverlayPermission()
                        }
                    )

                    1 -> WizardStepContent(
                        icon = Icons.Default.BatteryChargingFull,
                        accent = SubtitleYellow,
                        title = "۲. جلوگیری از خاموش شدن در پس‌زمینه (WakeLock)",
                        description = "هنگام بازی با دسته کنسول روی ورودی HDMI، تلویزیون ممکن است اپ‌های پس‌زمینه را ببندد. سرویس WakeLock و معافیت باتری از قطع شدن زیرنویس جلوگیری می‌کند.",
                        statusText = if (isWakeLockActive) "قفل بیداری سیستم (WakeLock) فعال است" else "نیازمند بررسی معافیت باتری",
                        statusOk = isWakeLockActive,
                        actionLabel = "تنظیم معافیت صرفه‌جویی باتری",
                        onAction = onRequestBatteryExemption
                    )

                    2 -> WizardStepContent(
                        icon = Icons.Default.Wifi,
                        accent = XboxNeon,
                        title = "۳. آماده اتصال به XboxSub موبایل",
                        description = "سرور HTTP محلی روی پورت ${TvHttpServer.boundPort} آماده دریافت زیرنویس و تنظیمات ۴ گروه مستقل (زیرنویس، راهنما، هدف، آزاد) است. گوشی و تلویزیون باید به یک شبکه وای‌فای متصل باشند.",
                        statusText = "آدرس آماده تلویزیون: $tvIp:${TvHttpServer.boundPort}",
                        statusOk = true,
                        actionLabel = "بررسی وضعیت شبکه",
                        onAction = onRefreshPermissions
                    )
                }

                if (!statusNotice.isNullOrBlank()) {
                    Spacer(modifier = Modifier.height(12.dp))
                    Surface(
                        color = DarkSurfaceCard,
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, SubtitleYellow),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = statusNotice.orEmpty(),
                            color = SubtitleYellow,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)
                        )
                    }
                }

                Spacer(modifier = Modifier.height(24.dp))

                // Navigation Footer
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    if (step > 0) {
                        TvWizardButton(
                            text = "مرحله قبلی",
                            isPrimary = false,
                            onClick = { step -= 1 }
                        )
                    } else {
                        TvWizardButton(
                            text = "رد کردن راه‌اندازی",
                            isPrimary = false,
                            onClick = onCompleteWizard
                        )
                    }

                    TvWizardButton(
                        text = if (step < 2) "مرحله بعدی" else "ورود به برنامه XboxSub TV",
                        isPrimary = true,
                        testTag = "wizard_next_btn",
                        onClick = {
                            if (step < 2) step += 1 else onCompleteWizard()
                        }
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
    Surface(
        color = DarkSurfaceCard,
        shape = RoundedCornerShape(16.dp),
        border = BorderStroke(1.dp, BorderHighlight),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(20.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Icon(icon, contentDescription = null, tint = accent, modifier = Modifier.size(44.dp))
            Spacer(modifier = Modifier.height(12.dp))
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium.copy(color = TextPrimary),
                textAlign = TextAlign.Center
            )
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = description,
                style = MaterialTheme.typography.bodyMedium.copy(color = TextSecondary, lineHeight = 22.sp),
                textAlign = TextAlign.Center
            )
            Spacer(modifier = Modifier.height(14.dp))

            Surface(
                color = if (statusOk) XboxGreen.copy(alpha = 0.2f) else AlertRed.copy(alpha = 0.15f),
                shape = RoundedCornerShape(10.dp),
                border = BorderStroke(1.dp, if (statusOk) XboxNeon else AlertRed)
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        Icons.Default.CheckCircle,
                        contentDescription = null,
                        tint = if (statusOk) XboxNeon else AlertRed,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = statusText,
                        color = if (statusOk) XboxNeon else AlertRed,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            TvWizardButton(
                text = actionLabel,
                isPrimary = false,
                onClick = onAction
            )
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
    var focused by remember { mutableStateOf(false) }

    Button(
        onClick = onClick,
        colors = ButtonDefaults.buttonColors(
            containerColor = when {
                isPrimary && focused -> XboxBrightNeon
                isPrimary -> XboxNeon
                focused -> DarkSurfaceVariant
                else -> DarkSurfaceCard
            }
        ),
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(
            width = if (focused) 2.5.dp else 1.dp,
            color = if (focused) Color.White else if (isPrimary) XboxNeon else BorderHighlight
        ),
        modifier = Modifier
            .onFocusChanged { focused = it.isFocused }
            .then(if (testTag.isNotEmpty()) Modifier.testTag(testTag) else Modifier)
            .focusable()
    ) {
        Text(
            text = text,
            color = if (isPrimary) Color.Black else TextPrimary,
            fontWeight = FontWeight.Bold,
            fontSize = 13.sp,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
        )
    }
}
