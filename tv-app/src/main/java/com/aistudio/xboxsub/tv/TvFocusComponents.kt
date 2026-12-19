package com.aistudio.xboxsub.tv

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
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

internal val TV_TEXT_PALETTE = listOf(
    0xFFFFD600L to "زرد سینمایی",
    0xFFFFFFFFL to "سفید خالص",
    0xFF00FF66L to "سبز نئون",
    0xFF00E5FFL to "فیروزه‌ای",
    0xFFFF9100L to "نارنجی",
    0xFFF472B6L to "صورتی روشن",
    0xFF38BDF8L to "آبی آسمانی",
    0xFFFACC15L to "طلایی",
    0xFFFF5252L to "قرمز مرجانی",
    0xFFA3E635L to "لیمویی",
    0xFFC084FCL to "بنفش یاسی",
    0xFF2DD4BFL to "سبز نعنایی",
    0xFFFDBA74L to "هلویی",
    0xFFE2E8F0L to "نقره‌ای",
    0xFFFEF08AL to "کرمی گرم",
    0xFFFF2E93L to "سرخابی نئون"
)

internal val TV_BG_PALETTE = listOf(
    0xFF000000L to "مشکی خالص",
    0xFF0B1220L to "سرمه‌ای شب",
    0xFF1E293BL to "ذغالی",
    0xFF064E3BL to "سبز جنگلی",
    0xFF3B0764L to "بنفش تیره",
    0xFF7F1D1DL to "زرشکی",
    0xFF0F172AL to "نیلی عمیق",
    0xFF334155L to "خاکستری تیره",
    0xFF134E4AL to "سبز آبی تیره",
    0xFF18181BL to "ابسیدین",
    0xFF451A03L to "قهوه‌ای تیره",
    0xFF831843L to "عنابی",
    0xFF1E1B4BL to "لاجوردی",
    0xFF27272AL to "گرافیتی",
    0xFF365314L to "زیتونی تیره",
    0xFFFFFFFFL to "سفید روشن"
)

internal val TV_BORDER_PALETTE = listOf(
    0xFF00D26AL to "سبز ایکس‌باکس",
    0xFF00E5FFL to "فیروزه‌ای",
    0xFFFFD600L to "زرد نئون",
    0xFFFFFFFFL to "سفید",
    0xFFFF2E93L to "سرخابی",
    0xFFFF9100L to "نارنجی",
    0xFFEF4444L to "قرمز",
    0xFFA855F7L to "بنفش",
    0xFF38BDF8L to "آبی آسمانی",
    0xFF22C55EL to "سبز روشن",
    0xFFF59E0BL to "کهربایی",
    0xFF14B8A6L to "تورکواز",
    0xFFF472B6L to "صورتی",
    0xFF94A3B8L to "نقره‌ای",
    0xFF334155L to "طوسی تیره",
    0xFF000000L to "مشکی"
)

@Composable
internal fun SettingBlock(title: String, content: @Composable () -> Unit) {
    Surface(
        color = DarkSurfaceCard,
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.dp, BorderHighlight),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(10.dp)) {
            Text(
                text = title,
                color = TextPrimary,
                fontWeight = FontWeight.Bold,
                fontSize = 12.sp,
                modifier = Modifier.padding(bottom = 8.dp)
            )
            content()
        }
    }
}

@Composable
fun TvOptionChip(
    label: String,
    selected: Boolean,
    accentColor: Color = XboxNeon,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    var focused by remember { mutableStateOf(false) }

    Surface(
        color = when {
            selected -> accentColor.copy(alpha = 0.22f)
            focused -> DarkSurfaceVariant
            else -> DarkSurface
        },
        shape = RoundedCornerShape(8.dp),
        border = BorderStroke(
            if (focused) 2.5.dp else if (selected) 1.5.dp else 1.dp,
            if (focused) Color.White else if (selected) accentColor else BorderHighlight
        ),
        modifier = modifier
            .minimumInteractiveComponentSize()
            .onFocusChanged { focused = it.isFocused }
            .clickable(onClick = onClick)
    ) {
        Box(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = label,
                color = if (selected) accentColor else TextPrimary,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                fontSize = 11.sp,
                textAlign = TextAlign.Center,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
fun TvColorSwatchChip(
    label: String,
    swatchColor: Color,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    var focused by remember { mutableStateOf(false) }

    Surface(
        color = when {
            selected -> CyberCyan.copy(alpha = 0.22f)
            focused -> DarkSurfaceVariant
            else -> DarkSurface
        },
        shape = RoundedCornerShape(8.dp),
        border = BorderStroke(
            if (focused) 2.5.dp else if (selected) 1.5.dp else 1.dp,
            if (focused) Color.White else if (selected) CyberCyan else BorderHighlight
        ),
        modifier = modifier
            .minimumInteractiveComponentSize()
            .onFocusChanged { focused = it.isFocused }
            .clickable(onClick = onClick)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 9.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(14.dp)
                    .clip(CircleShape)
                    .background(swatchColor)
                    .border(1.dp, Color.White.copy(alpha = 0.7f), CircleShape)
            )
            Text(
                text = label,
                color = if (selected) Color.White else TextPrimary,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                fontSize = 11.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun TvRemoteSlider(
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    step: Float,
    valueLabel: String,
    accentColor: Color,
    testTag: String = "",
    onValueChange: (Float) -> Unit,
    modifier: Modifier = Modifier
) {
    var focused by remember { mutableStateOf(false) }
    var isAdjusting by remember { mutableStateOf(false) }

    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        Surface(
            color = when {
                isAdjusting -> accentColor.copy(alpha = 0.18f)
                focused -> DarkSurfaceVariant
                else -> DarkSurface
            },
            shape = RoundedCornerShape(10.dp),
            border = BorderStroke(
                width = if (isAdjusting || focused) 2.5.dp else 1.dp,
                color = when {
                    isAdjusting -> accentColor
                    focused -> Color.White
                    else -> BorderHighlight
                }
            ),
            modifier = modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .onFocusChanged {
                    focused = it.isFocused
                    if (!it.isFocused) isAdjusting = false
                }
                .focusProperties {
                    if (isAdjusting) {
                        left = FocusRequester.Cancel
                        right = FocusRequester.Cancel
                    }
                }
                .onPreviewKeyEvent { event ->
                    if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                    when (event.key) {
                        Key.Enter, Key.DirectionCenter -> {
                            isAdjusting = !isAdjusting
                            true
                        }
                        Key.Back, Key.Escape -> {
                            if (isAdjusting) {
                                isAdjusting = false
                                true
                            } else false
                        }
                        Key.DirectionUp, Key.DirectionDown -> {
                            if (isAdjusting) isAdjusting = false
                            false
                        }
                        Key.Minus -> {
                            onValueChange((value - step).coerceIn(valueRange.start, valueRange.endInclusive))
                            true
                        }
                        Key.Plus, Key.Equals -> {
                            onValueChange((value + step).coerceIn(valueRange.start, valueRange.endInclusive))
                            true
                        }
                        Key.DirectionLeft -> {
                            if (isAdjusting) {
                                onValueChange((value - step).coerceIn(valueRange.start, valueRange.endInclusive))
                                true
                            } else false
                        }
                        Key.DirectionRight -> {
                            if (isAdjusting) {
                                onValueChange((value + step).coerceIn(valueRange.start, valueRange.endInclusive))
                                true
                            } else false
                        }
                        else -> false
                    }
                }
                .then(if (testTag.isNotEmpty()) Modifier.testTag(testTag) else Modifier)
                .focusable()
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Box(
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .size(30.dp)
                        .clip(CircleShape)
                        .background(if (isAdjusting) accentColor.copy(alpha = 0.25f) else DarkSurfaceCard)
                        .border(1.dp, accentColor.copy(alpha = 0.7f), CircleShape)
                        .focusProperties { canFocus = false }
                        .clickable {
                            onValueChange((value - step).coerceIn(valueRange.start, valueRange.endInclusive))
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Text("◀", color = if (isAdjusting || focused) Color.White else accentColor, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                }

                Slider(
                    value = value.coerceIn(valueRange.start, valueRange.endInclusive),
                    onValueChange = { onValueChange(it.coerceIn(valueRange.start, valueRange.endInclusive)) },
                    valueRange = valueRange,
                    colors = SliderDefaults.colors(
                        thumbColor = if (isAdjusting || focused) Color.White else accentColor,
                        activeTrackColor = accentColor,
                        inactiveTrackColor = DarkSurfaceCard
                    ),
                    modifier = Modifier
                        .weight(1f)
                        .focusProperties { canFocus = false }
                )

                Box(
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .size(30.dp)
                        .clip(CircleShape)
                        .background(if (isAdjusting) accentColor.copy(alpha = 0.25f) else DarkSurfaceCard)
                        .border(1.dp, accentColor.copy(alpha = 0.7f), CircleShape)
                        .focusProperties { canFocus = false }
                        .clickable {
                            onValueChange((value + step).coerceIn(valueRange.start, valueRange.endInclusive))
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Text("▶", color = if (isAdjusting || focused) Color.White else accentColor, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                }

                Column(
                    horizontalAlignment = Alignment.End,
                    modifier = Modifier.padding(end = 2.dp)
                ) {
                    Text(
                        text = valueLabel,
                        color = if (isAdjusting || focused) Color.White else accentColor,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1
                    )
                    if (focused || isAdjusting) {
                        Text(
                            text = if (isAdjusting) "◀▶ تنظیم • OK" else "OK برای تنظیم",
                            color = if (isAdjusting) SubtitleYellow else TextSecondary,
                            fontSize = 8.sp,
                            maxLines = 1
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun TvFocusButton(
    text: String,
    accentColor: Color,
    icon: ImageVector? = null,
    testTag: String = "",
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    var focused by remember { mutableStateOf(false) }

    Button(
        onClick = onClick,
        colors = ButtonDefaults.buttonColors(
            containerColor = if (focused) accentColor.copy(alpha = 0.28f) else DarkSurfaceVariant
        ),
        shape = RoundedCornerShape(10.dp),
        border = BorderStroke(
            width = if (focused) 2.5.dp else 1.dp,
            color = if (focused) Color.White else accentColor.copy(alpha = 0.7f)
        ),
        modifier = modifier
            .heightIn(min = 48.dp)
            .onFocusChanged { focused = it.isFocused }
            .then(if (testTag.isNotEmpty()) Modifier.testTag(testTag) else Modifier)
    ) {
        if (icon != null) {
            Icon(icon, contentDescription = null, tint = accentColor, modifier = Modifier.size(16.dp))
            Spacer(modifier = Modifier.width(6.dp))
        }
        Text(
            text = text,
            color = if (focused) Color.White else accentColor,
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}
