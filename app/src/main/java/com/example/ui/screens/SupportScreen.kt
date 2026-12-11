package com.example.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ui.components.GlassCard
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.LocalXboxThemeColors

@Composable
fun SupportScreen() {
    val palette = LocalXboxThemeColors.current
    val context = LocalContext.current
    val density = LocalDensity.current
    val rawCardNumber = "6219861914013114"
    val formattedCardNumber = "6219 8619 1401 3114"

    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Transparent)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 20.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Column(
                modifier = Modifier.widthIn(max = 560.dp),
                verticalArrangement = Arrangement.spacedBy(18.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(
                        imageVector = Icons.Filled.Favorite,
                        contentDescription = "حمایت از XboxSub",
                        tint = palette.accent,
                        modifier = Modifier.size(28.dp)
                    )
                    Text(
                        text = "حمایت از توسعه XboxSub",
                        style = MaterialTheme.typography.titleLarge,
                        color = palette.textPrimary
                    )
                }

                GlassCard(modifier = Modifier.fillMaxWidth()) {
                    Text(
                        text = "برنامه به صورت کاملاً رایگان در اختیار شما عزیزان قرار داده شده است. در صورت تمایل به جهت ارتقای سرورهای برنامه و ارتقای برنامه می‌توانید کمک‌های خودتان را از طریق شماره کارت زیر به هر مقداری که دوست داشتید انجام بدهید تا از برنامه XboxSub حمایت کرده باشید.",
                        style = MaterialTheme.typography.bodyLarge,
                        color = palette.textPrimary,
                        lineHeight = 26.sp,
                        modifier = Modifier.padding(18.dp)
                    )
                }

                // BluBank-inspired Saman Bank Card with strict single-line number fit across all widths & font scales
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(210.dp)
                        .clip(RoundedCornerShape(24.dp))
                        .background(
                            Brush.linearGradient(
                                colors = listOf(
                                    Color(0xFF0A2444),
                                    Color(0xFF154374),
                                    Color(0xFF0E2B4E),
                                    Color(0xFF071A31)
                                )
                            )
                        )
                        .border(1.5.dp, Color(0x6638BDF8), RoundedCornerShape(24.dp))
                        .clickable {
                            copyToClipboard(context, rawCardNumber)
                            Toast.makeText(context, "شماره کارت کپی شد", Toast.LENGTH_SHORT).show()
                        }
                        .testTag("support_bank_card")
                ) {
                    Canvas(modifier = Modifier.fillMaxSize()) {
                        drawCircle(
                            color = Color(0x1838BDF8),
                            radius = size.maxDimension * 0.45f,
                            center = Offset(size.width * 0.88f, size.height * 0.12f)
                        )
                        drawCircle(
                            color = Color(0x1200E5FF),
                            radius = size.maxDimension * 0.36f,
                            center = Offset(size.width * 0.14f, size.height * 0.92f)
                        )
                    }

                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = 22.dp, vertical = 20.dp),
                        verticalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "بانک سامان",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                color = Color.White
                            )
                            Box(
                                modifier = Modifier
                                    .size(width = 44.dp, height = 30.dp)
                                    .clip(RoundedCornerShape(7.dp))
                                    .background(
                                        Brush.linearGradient(
                                            listOf(Color(0xFFFDE68A), Color(0xFFF59E0B), Color(0xFFB45309))
                                        )
                                    )
                                    .border(0.75.dp, Color(0x66FFFFFF), RoundedCornerShape(7.dp))
                            )
                        }

                        // Card number forced LTR & dynamically sized inside BoxWithConstraints to NEVER wrap to 2 lines
                        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                            BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                                val safeFontScale = density.fontScale.coerceAtLeast(1f)
                                val availWidthDp = (maxWidth.value - 32f).coerceAtLeast(120f)
                                val targetUnscaledSp = (availWidthDp / 13.0f).coerceIn(10f, 20f)
                                val scaledSafeSp = (targetUnscaledSp / safeFontScale).coerceIn(9f, 20f)

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = formattedCardNumber,
                                        fontFamily = JetBrainsMonoFontFamily,
                                        fontWeight = FontWeight.Bold,
                                        fontSize = scaledSafeSp.sp,
                                        color = Color.White,
                                        letterSpacing = 0.4.sp,
                                        maxLines = 1,
                                        softWrap = false,
                                        overflow = TextOverflow.Clip,
                                        textAlign = TextAlign.Start,
                                        modifier = Modifier
                                            .weight(1f)
                                            .testTag("support_card_number_text")
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Icon(
                                        imageVector = Icons.Filled.ContentCopy,
                                        contentDescription = "کپی شماره کارت",
                                        tint = Color(0xFF93C5FD),
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }
                        }

                        // Strictly only مهدی کمالی below card number
                        Text(
                            text = "مهدی کمالی",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Medium,
                            color = Color(0xFFE2E8F0)
                        )
                    }
                }

                // Official Telegram Channel Link Card
                GlassCard(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "کانال تلگرام XboxSub",
                                style = MaterialTheme.typography.titleMedium,
                                color = palette.textPrimary
                            )
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = "https://t.me/XboxSub",
                                fontFamily = JetBrainsMonoFontFamily,
                                style = MaterialTheme.typography.bodyMedium,
                                color = palette.secondary
                            )
                        }
                        Spacer(modifier = Modifier.width(12.dp))
                        Button(
                            onClick = { openTelegramLink(context) },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = palette.secondary,
                                contentColor = Color.Black
                            ),
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.testTag("open_telegram_button")
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.Send,
                                contentDescription = "باز کردن تلگرام",
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("عضویت", fontWeight = FontWeight.Bold)
                        }
                    }
                }

                // Developer Attribution Card
                GlassCard(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("support_developer_card")
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            text = "درباره توسعه‌دهنده",
                            style = MaterialTheme.typography.titleMedium,
                            color = palette.accent,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "توسعه‌دهنده: مهدی کمالی (Mahdi Kamali)",
                            style = MaterialTheme.typography.bodyMedium,
                            color = palette.textPrimary,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = "طراحی و توسعه اپلیکیشن XboxSub موبایل و XboxSub TV",
                            style = MaterialTheme.typography.bodySmall,
                            color = palette.textSecondary
                        )
                    }
                }
            }
        }
    }
}

private fun copyToClipboard(context: Context, value: String) {
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
    clipboard.setPrimaryClip(ClipData.newPlainText("XboxSub Card", value))
}

private fun openTelegramLink(context: Context) {
    try {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse("https://t.me/XboxSub")).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
    } catch (e: Exception) {
        Toast.makeText(context, "برنامه یا مرورگر برای باز کردن لینک یافت نشد: ${e.message}", Toast.LENGTH_LONG).show()
    }
}
