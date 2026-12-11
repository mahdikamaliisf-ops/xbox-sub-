package com.aistudio.xboxsub.tv

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.Save
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt

private enum class TvCanvasEditMode {
    NONE,
    MOVE,
    RESIZE
}

private val TV_TEXT_PALETTE = listOf(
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

private val TV_BG_PALETTE = listOf(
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

private val TV_BORDER_PALETTE = listOf(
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

@OptIn(ExperimentalLayoutApi::class, ExperimentalComposeUiApi::class)
@Composable
fun TvSubtitleLayoutEditor(
    groupConfigs: Map<TvGroupType, TvGroupStyleConfig>,
    selectedGroup: TvGroupType,
    onSelectGroup: (TvGroupType) -> Unit,
    onUpdateConfig: (TvGroupType, (TvGroupStyleConfig) -> TvGroupStyleConfig) -> Unit,
    onApplyPreset: (TvLayoutPreset) -> Unit = {},
    onSaveChanges: () -> Unit,
    onResetGroup: (TvGroupType) -> Unit,
    onTriggerTest: (TvGroupType) -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = LocalTvThemePalette.current
    val density = LocalDensity.current
    val cfg = groupConfigs[selectedGroup] ?: TvGroupStyleConfig.defaultFor(selectedGroup)
    val scrollState = rememberScrollState()
    var canvasEditMode by remember { mutableStateOf(TvCanvasEditMode.NONE) }
    var lastEditMode by remember { mutableStateOf(TvCanvasEditMode.NONE) }
    var canvasFocused by remember { mutableStateOf(false) }

    val canvasFocusRequester = remember { FocusRequester() }
    val moveBtnFocusRequester = remember { FocusRequester() }
    val resizeBtnFocusRequester = remember { FocusRequester() }

    LaunchedEffect(canvasEditMode) {
        if (canvasEditMode != TvCanvasEditMode.NONE) {
            lastEditMode = canvasEditMode
            runCatching { canvasFocusRequester.requestFocus() }
        } else if (lastEditMode != TvCanvasEditMode.NONE) {
            val target = if (lastEditMode == TvCanvasEditMode.MOVE) moveBtnFocusRequester else resizeBtnFocusRequester
            lastEditMode = TvCanvasEditMode.NONE
            runCatching { target.requestFocus() }
        }
    }

    BackHandler(enabled = canvasEditMode != TvCanvasEditMode.NONE) {
        canvasEditMode = TvCanvasEditMode.NONE
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(palette.background)
            .padding(14.dp)
    ) {
        // Group Selector Row (4 completely independent groups)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "انتخاب گروه مستقل:",
                style = MaterialTheme.typography.titleSmall.copy(color = palette.textSecondary)
            )

            TvGroupType.entries.forEach { group ->
                val isSel = group == selectedGroup
                val gCfg = groupConfigs[group] ?: TvGroupStyleConfig.defaultFor(group)
                var focused by remember { mutableStateOf(false) }

                Surface(
                    color = when {
                        isSel -> palette.accent.copy(alpha = 0.22f)
                        focused -> DarkSurfaceVariant
                        else -> palette.card
                    },
                    shape = MaterialTheme.shapes.small,
                    border = BorderStroke(
                        if (focused) 2.5.dp else if (isSel) 1.5.dp else 1.dp,
                        if (focused) Color.White else if (isSel) palette.accent else palette.border
                    ),
                    modifier = Modifier
                        .weight(1f)
                        .onFocusChanged { focused = it.isFocused }
                        .clickable { onSelectGroup(group) }
                        .testTag("tv_group_tab_${group.id}")
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier
                                .size(9.dp)
                                .background(if (gCfg.enabled) Color(gCfg.textColorHex) else AlertRed, CircleShape)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = group.titleFa,
                            color = if (isSel) palette.accent else palette.textPrimary,
                            fontWeight = FontWeight.Bold,
                            fontSize = 12.sp
                        )
                    }
                }
            }
        }

        // Main Split Pane: Calibrated Live TV Preview Canvas (Left) + Detailed Controls (Right)
        Row(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // LEFT: Interactive Calibrated 16:9 TV Screen Canvas (supports Mouse Drag, D-Pad Move & D-Pad Resize)
            Card(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight(),
                colors = CardDefaults.cardColors(containerColor = Color.Black),
                shape = MaterialTheme.shapes.medium,
                border = BorderStroke(
                    width = if (canvasEditMode != TvCanvasEditMode.NONE) 2.5.dp else 1.5.dp,
                    color = when (canvasEditMode) {
                        TvCanvasEditMode.MOVE -> palette.secondary
                        TvCanvasEditMode.RESIZE -> SubtitleYellow
                        TvCanvasEditMode.NONE -> palette.border
                    }
                )
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(12.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = when (canvasEditMode) {
                                TvCanvasEditMode.MOVE -> "حالت جابجایی فعال (فلش‌های ریموت: جابجایی • OK ذخیره)"
                                TvCanvasEditMode.RESIZE -> "حالت تغییر ابعاد فعال (چپ/راست: عرض • بالا/پایین: ارتفاع • OK ذخیره)"
                                TvCanvasEditMode.NONE -> "پیش‌نمایش کالیبره‌شده تلویزیون (${selectedGroup.titleFa})"
                            },
                            style = MaterialTheme.typography.labelMedium.copy(
                                color = when (canvasEditMode) {
                                    TvCanvasEditMode.MOVE -> palette.secondary
                                    TvCanvasEditMode.RESIZE -> SubtitleYellow
                                    TvCanvasEditMode.NONE -> palette.accent
                                },
                                fontWeight = FontWeight.Bold
                            ),
                            modifier = Modifier.weight(1f)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "X:${(cfg.xPercent * 100).roundToInt()}% Y:${(cfg.yPercent * 100).roundToInt()}% W:${(cfg.widthPercent * 100).roundToInt()}% H:${(cfg.heightPercent * 100).roundToInt()}%",
                            style = MaterialTheme.typography.labelSmall.copy(
                                color = TextSecondary,
                                fontFamily = JetBrainsMonoFamily
                            )
                        )
                    }

                    Spacer(modifier = Modifier.height(6.dp))

                    // Quick Game Layout Presets (GTA V / Standard / Story)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        TvLayoutPreset.entries.forEach { preset ->
                            TvOptionChip(
                                label = when (preset) {
                                    TvLayoutPreset.STANDARD -> "چیدمان استاندارد"
                                    TvLayoutPreset.GTA_V -> "پروفایل GTA V"
                                    TvLayoutPreset.STORY_CINEMATIC -> "سینمایی / RDR2"
                                },
                                selected = false,
                                accentColor = if (preset == TvLayoutPreset.GTA_V) SubtitleYellow else palette.secondary,
                                onClick = { onApplyPreset(preset) },
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("tv_preset_${preset.id.lowercase()}")
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(8.dp))

                    // Strictly 16:9 LTR Interactive TV Preview Canvas (1:1 WYSIWYG with TvOverlayService)
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f),
                        contentAlignment = Alignment.Center
                    ) {
                        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                            BoxWithConstraints(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .aspectRatio(16f / 9f, matchHeightConstraintsFirst = false)
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(
                                        Brush.verticalGradient(
                                            listOf(Color(0xFF0E1726), Color(0xFF04070D))
                                        )
                                    )
                                    .border(
                                        width = when {
                                            canvasEditMode == TvCanvasEditMode.MOVE -> 2.5.dp
                                            canvasEditMode == TvCanvasEditMode.RESIZE -> 2.5.dp
                                            canvasFocused -> 2.dp
                                            else -> 1.dp
                                        },
                                        color = when {
                                            canvasEditMode == TvCanvasEditMode.MOVE -> CyberCyan
                                            canvasEditMode == TvCanvasEditMode.RESIZE -> SubtitleYellow
                                            canvasFocused -> Color.White
                                            else -> Color(0xFF233044)
                                        },
                                        shape = RoundedCornerShape(12.dp)
                                    )
                                    .focusRequester(canvasFocusRequester)
                                    .onFocusChanged {
                                        canvasFocused = it.isFocused
                                        if (!it.isFocused && canvasEditMode != TvCanvasEditMode.NONE) {
                                            canvasEditMode = TvCanvasEditMode.NONE
                                        }
                                    }
                                    .focusProperties {
                                        if (canvasEditMode != TvCanvasEditMode.NONE) {
                                            up = FocusRequester.Cancel
                                            down = FocusRequester.Cancel
                                            left = FocusRequester.Cancel
                                            right = FocusRequester.Cancel
                                        }
                                    }
                                    .onPreviewKeyEvent { event ->
                                        if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                                        if (canvasEditMode == TvCanvasEditMode.NONE) {
                                            if (event.key == Key.Enter || event.key == Key.DirectionCenter) {
                                                canvasEditMode = TvCanvasEditMode.MOVE
                                                true
                                            } else {
                                                false
                                            }
                                        } else {
                                            val step = 0.025f
                                            when (event.key) {
                                                Key.DirectionUp -> {
                                                    onUpdateConfig(selectedGroup) {
                                                        if (canvasEditMode == TvCanvasEditMode.MOVE) {
                                                            it.copy(
                                                                displayLocation = TvDisplayLocation.CUSTOM,
                                                                yPercent = (it.yPercent - step).coerceIn(0f, (1f - it.heightPercent).coerceAtLeast(0f))
                                                            )
                                                        } else {
                                                            val nextH = (it.heightPercent + step).coerceIn(
                                                                TvGroupStyleConfig.MIN_HEIGHT_PERCENT,
                                                                TvGroupStyleConfig.MAX_HEIGHT_PERCENT
                                                            )
                                                            it.copy(
                                                                displayLocation = TvDisplayLocation.CUSTOM,
                                                                heightPercent = nextH,
                                                                yPercent = it.yPercent.coerceIn(0f, (1f - nextH).coerceAtLeast(0f))
                                                            )
                                                        }
                                                    }
                                                    true
                                                }
                                                Key.DirectionDown -> {
                                                    onUpdateConfig(selectedGroup) {
                                                        if (canvasEditMode == TvCanvasEditMode.MOVE) {
                                                            it.copy(
                                                                displayLocation = TvDisplayLocation.CUSTOM,
                                                                yPercent = (it.yPercent + step).coerceIn(0f, (1f - it.heightPercent).coerceAtLeast(0f))
                                                            )
                                                        } else {
                                                            val nextH = (it.heightPercent - step).coerceIn(
                                                                TvGroupStyleConfig.MIN_HEIGHT_PERCENT,
                                                                TvGroupStyleConfig.MAX_HEIGHT_PERCENT
                                                            )
                                                            it.copy(
                                                                displayLocation = TvDisplayLocation.CUSTOM,
                                                                heightPercent = nextH
                                                            )
                                                        }
                                                    }
                                                    true
                                                }
                                                Key.DirectionLeft -> {
                                                    onUpdateConfig(selectedGroup) {
                                                        if (canvasEditMode == TvCanvasEditMode.MOVE) {
                                                            it.copy(
                                                                displayLocation = TvDisplayLocation.CUSTOM,
                                                                xPercent = (it.xPercent - step).coerceIn(0f, (1f - it.widthPercent).coerceAtLeast(0f))
                                                            )
                                                        } else {
                                                            val nextW = (it.widthPercent - step).coerceIn(
                                                                TvGroupStyleConfig.MIN_WIDTH_PERCENT,
                                                                TvGroupStyleConfig.MAX_WIDTH_PERCENT
                                                            )
                                                            it.copy(
                                                                displayLocation = TvDisplayLocation.CUSTOM,
                                                                widthPercent = nextW
                                                            )
                                                        }
                                                    }
                                                    true
                                                }
                                                Key.DirectionRight -> {
                                                    onUpdateConfig(selectedGroup) {
                                                        if (canvasEditMode == TvCanvasEditMode.MOVE) {
                                                            it.copy(
                                                                displayLocation = TvDisplayLocation.CUSTOM,
                                                                xPercent = (it.xPercent + step).coerceIn(0f, (1f - it.widthPercent).coerceAtLeast(0f))
                                                            )
                                                        } else {
                                                            val nextW = (it.widthPercent + step).coerceIn(
                                                                TvGroupStyleConfig.MIN_WIDTH_PERCENT,
                                                                TvGroupStyleConfig.MAX_WIDTH_PERCENT
                                                            )
                                                            it.copy(
                                                                displayLocation = TvDisplayLocation.CUSTOM,
                                                                widthPercent = nextW,
                                                                xPercent = it.xPercent.coerceIn(0f, (1f - nextW).coerceAtLeast(0f))
                                                            )
                                                        }
                                                    }
                                                    true
                                                }
                                                Key.Enter, Key.DirectionCenter -> {
                                                    canvasEditMode = TvCanvasEditMode.NONE
                                                    onSaveChanges()
                                                    true
                                                }
                                                Key.Back, Key.Escape -> {
                                                    canvasEditMode = TvCanvasEditMode.NONE
                                                    true
                                                }
                                                else -> false
                                            }
                                        }
                                    }
                                    .focusable()
                                    .testTag("tv_preview_canvas")
                            ) {
                                val canvasW = constraints.maxWidth.toFloat().coerceAtLeast(1f)
                                val canvasH = constraints.maxHeight.toFloat().coerceAtLeast(1f)

                                // Subtle 16:9 TV calibration label
                                Text(
                                    text = "16:9 TV",
                                    color = Color.White.copy(alpha = 0.18f),
                                    fontSize = 9.sp,
                                    fontFamily = JetBrainsMonoFamily,
                                    modifier = Modifier
                                        .align(Alignment.BottomEnd)
                                        .padding(6.dp)
                                )

                                // Show all enabled groups at exact calibrated proportional X, Y, Width, and Height
                                TvGroupType.entries.forEach { g ->
                                    val gCfg = groupConfigs[g] ?: TvGroupStyleConfig.defaultFor(g)
                                    if (gCfg.enabled) {
                                        val isCurrent = g == selectedGroup
                                        val boxWPx = (canvasW * gCfg.widthPercent).coerceIn(28f, canvasW)
                                        val boxHPx = (canvasH * gCfg.heightPercent).coerceIn(20f, canvasH)
                                        val boxWDp = with(density) { boxWPx.toDp() }
                                        val boxHDp = with(density) { boxHPx.toDp() }
                                        val offX = (gCfg.xPercent * canvasW).roundToInt()
                                            .coerceIn(0, (canvasW - boxWPx).roundToInt().coerceAtLeast(0))
                                        val offY = (gCfg.yPercent * canvasH).roundToInt()
                                            .coerceIn(0, (canvasH - boxHPx).roundToInt().coerceAtLeast(0))
                                        val previewText = when (g) {
                                            TvGroupType.SUBTITLE -> "آرتور: وقت نداریم، همین الان خارج می‌شویم!"
                                            TvGroupType.GUIDE -> "کلید RB را برای نقشه/سلاح نگه دارید"
                                            TvGroupType.OBJECTIVE -> "پیام گوشی مایکل:\nمأموریت جدید آماده است"
                                            TvGroupType.FREE -> "اعلان آزاد صفحه"
                                        }

                                        Box(
                                            modifier = Modifier
                                                .offset { IntOffset(offX, offY) }
                                                .width(boxWDp)
                                                .height(boxHDp)
                                                .background(
                                                    color = Color(gCfg.bgColorHex).copy(alpha = gCfg.bgOpacity.coerceAtLeast(0.28f)),
                                                    shape = RoundedCornerShape(8.dp)
                                                )
                                                .then(
                                                    when {
                                                        isCurrent && canvasEditMode == TvCanvasEditMode.RESIZE -> Modifier.border(
                                                            width = 2.5.dp,
                                                            color = SubtitleYellow,
                                                            shape = RoundedCornerShape(8.dp)
                                                        )
                                                        isCurrent && canvasEditMode == TvCanvasEditMode.MOVE -> Modifier.border(
                                                            width = 2.5.dp,
                                                            color = CyberCyan,
                                                            shape = RoundedCornerShape(8.dp)
                                                        )
                                                        gCfg.hasBorder -> Modifier.border(
                                                            width = gCfg.borderWidthDp.dp,
                                                            color = Color(gCfg.borderColorHex),
                                                            shape = RoundedCornerShape(8.dp)
                                                        )
                                                        isCurrent -> Modifier.border(
                                                            width = 1.5.dp,
                                                            color = Color.White.copy(alpha = 0.75f),
                                                            shape = RoundedCornerShape(8.dp)
                                                        )
                                                        else -> Modifier.border(
                                                            width = 1.dp,
                                                            color = Color.White.copy(alpha = 0.25f),
                                                            shape = RoundedCornerShape(8.dp)
                                                        )
                                                    }
                                                )
                                                .pointerInput(g) {
                                                    detectDragGestures { change, dragAmount ->
                                                        change.consume()
                                                        onSelectGroup(g)
                                                        onUpdateConfig(g) { cur ->
                                                            cur.copy(
                                                                displayLocation = TvDisplayLocation.CUSTOM,
                                                                xPercent = (cur.xPercent + dragAmount.x / canvasW)
                                                                    .coerceIn(0f, (1f - cur.widthPercent).coerceAtLeast(0f)),
                                                                yPercent = (cur.yPercent + dragAmount.y / canvasH)
                                                                    .coerceIn(0f, (1f - cur.heightPercent).coerceAtLeast(0f))
                                                            )
                                                        }
                                                    }
                                                }
                                                .padding(4.dp)
                                        ) {
                                            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                                                Box(modifier = Modifier.fillMaxSize()) {
                                                    Text(
                                                        text = "${g.titleFa} ${(gCfg.widthPercent * 100).roundToInt()}×${(gCfg.heightPercent * 100).roundToInt()}%",
                                                        color = if (isCurrent) SubtitleYellow else TextSecondary,
                                                        fontSize = 8.sp,
                                                        fontFamily = JetBrainsMonoFamily,
                                                        fontWeight = FontWeight.Bold,
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis,
                                                        modifier = Modifier.align(Alignment.TopStart)
                                                    )
                                                    Text(
                                                        text = previewText,
                                                        color = Color(gCfg.textColorHex),
                                                        fontFamily = gCfg.fontChoice.toComposeFontFamily(),
                                                        fontSize = (gCfg.fontSizeSp * 0.34f).coerceIn(8f, 15f).sp,
                                                        fontWeight = FontWeight.Bold,
                                                        textAlign = TextAlign.Center,
                                                        maxLines = 3,
                                                        overflow = TextOverflow.Ellipsis,
                                                        style = TextStyle(
                                                            shadow = if (gCfg.hasShadow && gCfg.shadowRadiusDp > 0f) {
                                                                Shadow(
                                                                    color = Color.Black,
                                                                    offset = Offset.Zero,
                                                                    blurRadius = gCfg.shadowRadiusDp * 1.6f
                                                                )
                                                            } else null
                                                        ),
                                                        modifier = Modifier.align(Alignment.Center)
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(10.dp))

                    // Clean 2×2 TV Remote Action Grid (zero wrapping, predictable D-Pad traversal)
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            TvFocusButton(
                                text = if (canvasEditMode == TvCanvasEditMode.MOVE) "پایان جابجایی (OK)" else "جابجایی با ریموت",
                                accentColor = CyberCyan,
                                testTag = "tv_remote_move_btn",
                                onClick = {
                                    if (canvasEditMode == TvCanvasEditMode.MOVE) {
                                        canvasEditMode = TvCanvasEditMode.NONE
                                        onSaveChanges()
                                    } else {
                                        canvasEditMode = TvCanvasEditMode.MOVE
                                    }
                                },
                                modifier = Modifier
                                    .weight(1f)
                                    .focusRequester(moveBtnFocusRequester)
                            )
                            TvFocusButton(
                                text = if (canvasEditMode == TvCanvasEditMode.RESIZE) "پایان ابعاد (OK)" else "ابعاد با ریموت",
                                accentColor = SubtitleYellow,
                                testTag = "tv_remote_resize_btn",
                                onClick = {
                                    if (canvasEditMode == TvCanvasEditMode.RESIZE) {
                                        canvasEditMode = TvCanvasEditMode.NONE
                                        onSaveChanges()
                                    } else {
                                        canvasEditMode = TvCanvasEditMode.RESIZE
                                    }
                                },
                                modifier = Modifier
                                    .weight(1f)
                                    .focusRequester(resizeBtnFocusRequester)
                            )
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            TvFocusButton(
                                text = "تست ۴۵ ثانیه روی تصویر",
                                icon = Icons.Default.PlayArrow,
                                accentColor = XboxNeon,
                                onClick = { onTriggerTest(selectedGroup) },
                                modifier = Modifier.weight(1f)
                            )
                            TvFocusButton(
                                text = "ذخیره تغییرات",
                                icon = Icons.Default.Save,
                                accentColor = XboxNeon,
                                testTag = "tv_save_changes_btn",
                                onClick = onSaveChanges,
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }
            }

            // RIGHT: Full Independent Styling Controls for Selected Group
            Card(
                modifier = Modifier
                    .weight(1.1f)
                    .fillMaxHeight(),
                colors = CardDefaults.cardColors(containerColor = DarkSurface),
                shape = RoundedCornerShape(16.dp),
                border = BorderStroke(1.dp, BorderHighlight)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(14.dp)
                        .verticalScroll(scrollState),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    // Enable/Disable & Reset Header
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = "فعال بودن گروه ${selectedGroup.titleFa}",
                                color = TextPrimary,
                                fontWeight = FontWeight.Bold,
                                fontSize = 13.sp
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Switch(
                                checked = cfg.enabled,
                                onCheckedChange = { en ->
                                    onUpdateConfig(selectedGroup) { it.copy(enabled = en) }
                                },
                                colors = SwitchDefaults.colors(checkedThumbColor = XboxNeon, checkedTrackColor = XboxGreen)
                            )
                        }

                        TvFocusButton(
                            text = "بازنشانی گروه",
                            icon = Icons.Default.Refresh,
                            accentColor = AlertRed,
                            testTag = "tv_reset_group_btn",
                            onClick = { onResetGroup(selectedGroup) }
                        )
                    }

                    // 1. Font Choice Dropdown (D-Pad & Back friendly)
                    var fontMenuExpanded by remember { mutableStateOf(false) }
                    BackHandler(enabled = fontMenuExpanded) { fontMenuExpanded = false }

                    SettingBlock(title = "فونت گروه ${selectedGroup.titleFa}") {
                        Box {
                            TvFocusButton(
                                text = "${cfg.fontChoice.titleFa} ▼",
                                accentColor = CyberCyan,
                                onClick = { fontMenuExpanded = true },
                                modifier = Modifier.fillMaxWidth()
                            )
                            DropdownMenu(
                                expanded = fontMenuExpanded,
                                onDismissRequest = { fontMenuExpanded = false },
                                modifier = Modifier.background(DarkSurfaceCard)
                            ) {
                                TvFontChoice.entries.forEach { fontChoice ->
                                    DropdownMenuItem(
                                        text = {
                                            Text(
                                                text = fontChoice.titleFa,
                                                color = if (cfg.fontChoice == fontChoice) XboxNeon else TextPrimary
                                            )
                                        },
                                        onClick = {
                                            onUpdateConfig(selectedGroup) { it.copy(fontChoice = fontChoice) }
                                            fontMenuExpanded = false
                                        }
                                    )
                                }
                            }
                        }
                    }

                    // 2. Font Size (D-Pad Remote Slider 14..68sp)
                    SettingBlock(title = "اندازه فونت: ${cfg.fontSizeSp.toInt()} sp") {
                        TvRemoteSlider(
                            value = cfg.fontSizeSp,
                            valueRange = 14f..68f,
                            step = 2f,
                            valueLabel = "${cfg.fontSizeSp.toInt()} sp",
                            accentColor = CyberCyan,
                            testTag = "tv_font_size_slider",
                            onValueChange = { next ->
                                onUpdateConfig(selectedGroup) { it.copy(fontSizeSp = next.coerceIn(14f, 68f)) }
                            }
                        )
                    }

                    // 3. Location Presets & Fine Nudge
                    SettingBlock(title = "محل نمایش و کالیبراسیون") {
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            TvDisplayLocation.entries.forEach { loc ->
                                TvOptionChip(
                                    label = loc.titleFa,
                                    selected = cfg.displayLocation == loc,
                                    onClick = {
                                        onUpdateConfig(selectedGroup) {
                                            if (loc == TvDisplayLocation.CUSTOM) {
                                                it.copy(displayLocation = loc)
                                            } else {
                                                it.copy(
                                                    displayLocation = loc,
                                                    xPercent = loc.xPercent,
                                                    yPercent = loc.yPercent
                                                )
                                            }
                                        }
                                    }
                                )
                            }
                        }
                        Spacer(modifier = Modifier.height(8.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            TvFocusButton(
                                text = "▲ بالا",
                                accentColor = TextPrimary,
                                onClick = {
                                    onUpdateConfig(selectedGroup) {
                                        it.copy(
                                            displayLocation = TvDisplayLocation.CUSTOM,
                                            yPercent = (it.yPercent - 0.03f).coerceIn(0f, (1f - it.heightPercent).coerceAtLeast(0f))
                                        )
                                    }
                                },
                                modifier = Modifier.weight(1f)
                            )
                            TvFocusButton(
                                text = "▼ پایین",
                                accentColor = TextPrimary,
                                onClick = {
                                    onUpdateConfig(selectedGroup) {
                                        it.copy(
                                            displayLocation = TvDisplayLocation.CUSTOM,
                                            yPercent = (it.yPercent + 0.03f).coerceIn(0f, (1f - it.heightPercent).coerceAtLeast(0f))
                                        )
                                    }
                                },
                                modifier = Modifier.weight(1f)
                            )
                            TvFocusButton(
                                text = "◄ چپ",
                                accentColor = TextPrimary,
                                onClick = {
                                    onUpdateConfig(selectedGroup) {
                                        it.copy(
                                            displayLocation = TvDisplayLocation.CUSTOM,
                                            xPercent = (it.xPercent - 0.03f).coerceIn(0f, (1f - it.widthPercent).coerceAtLeast(0f))
                                        )
                                    }
                                },
                                modifier = Modifier.weight(1f)
                            )
                            TvFocusButton(
                                text = "► راست",
                                accentColor = TextPrimary,
                                onClick = {
                                    onUpdateConfig(selectedGroup) {
                                        it.copy(
                                            displayLocation = TvDisplayLocation.CUSTOM,
                                            xPercent = (it.xPercent + 0.03f).coerceIn(0f, (1f - it.widthPercent).coerceAtLeast(0f))
                                        )
                                    }
                                },
                                modifier = Modifier.weight(1f)
                            )
                        }

                        Spacer(modifier = Modifier.height(10.dp))
                        Text(
                            text = "عرض کادر (Width): ${(cfg.widthPercent * 100).roundToInt()}٪",
                            color = TextPrimary,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        TvRemoteSlider(
                            value = cfg.widthPercent,
                            valueRange = TvGroupStyleConfig.MIN_WIDTH_PERCENT..TvGroupStyleConfig.MAX_WIDTH_PERCENT,
                            step = 0.03f,
                            valueLabel = "${(cfg.widthPercent * 100).roundToInt()}٪",
                            accentColor = SubtitleYellow,
                            testTag = "tv_box_width_slider",
                            onValueChange = { nextW ->
                                val clampedW = nextW.coerceIn(
                                    TvGroupStyleConfig.MIN_WIDTH_PERCENT,
                                    TvGroupStyleConfig.MAX_WIDTH_PERCENT
                                )
                                onUpdateConfig(selectedGroup) {
                                    it.copy(
                                        displayLocation = TvDisplayLocation.CUSTOM,
                                        widthPercent = clampedW,
                                        xPercent = it.xPercent.coerceIn(0f, (1f - clampedW).coerceAtLeast(0f))
                                    )
                                }
                            }
                        )

                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = "ارتفاع / طول کادر (Height): ${(cfg.heightPercent * 100).roundToInt()}٪",
                            color = TextPrimary,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        TvRemoteSlider(
                            value = cfg.heightPercent,
                            valueRange = TvGroupStyleConfig.MIN_HEIGHT_PERCENT..TvGroupStyleConfig.MAX_HEIGHT_PERCENT,
                            step = 0.02f,
                            valueLabel = "${(cfg.heightPercent * 100).roundToInt()}٪",
                            accentColor = CyberCyan,
                            testTag = "tv_box_height_slider",
                            onValueChange = { nextH ->
                                val clampedH = nextH.coerceIn(
                                    TvGroupStyleConfig.MIN_HEIGHT_PERCENT,
                                    TvGroupStyleConfig.MAX_HEIGHT_PERCENT
                                )
                                onUpdateConfig(selectedGroup) {
                                    it.copy(
                                        displayLocation = TvDisplayLocation.CUSTOM,
                                        heightPercent = clampedH,
                                        yPercent = it.yPercent.coerceIn(0f, (1f - clampedH).coerceAtLeast(0f))
                                    )
                                }
                            }
                        )
                    }

                    // 4. Separate 16-Color Palettes for Text & Background + D-Pad Opacity Slider & Padding
                    SettingBlock(title = "رنگ متن، رنگ پس‌زمینه و شفافیت (${(cfg.bgOpacity * 100).toInt()}%)") {
                        Text(
                            text = "پالت رنگ متن (${TV_TEXT_PALETTE.size} رنگ):",
                            color = TextSecondary,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(bottom = 4.dp)
                        )
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            TV_TEXT_PALETTE.forEach { (hex, label) ->
                                TvColorSwatchChip(
                                    label = label,
                                    swatchColor = Color(hex),
                                    selected = cfg.textColorHex == hex,
                                    onClick = { onUpdateConfig(selectedGroup) { it.copy(textColorHex = hex) } }
                                )
                            }
                        }

                        Spacer(modifier = Modifier.height(10.dp))
                        Text(
                            text = "پالت رنگ پس‌زمینه (${TV_BG_PALETTE.size} رنگ):",
                            color = TextSecondary,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(bottom = 4.dp)
                        )
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            TV_BG_PALETTE.forEach { (hex, label) ->
                                TvColorSwatchChip(
                                    label = label,
                                    swatchColor = Color(hex),
                                    selected = cfg.bgColorHex == hex,
                                    onClick = { onUpdateConfig(selectedGroup) { it.copy(bgColorHex = hex) } }
                                )
                            }
                        }

                        Spacer(modifier = Modifier.height(10.dp))
                        Text(
                            text = "شفافیت پس‌زمینه (با چپ/راست ریموت تغییر دهید):",
                            color = TextPrimary,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        TvRemoteSlider(
                            value = cfg.bgOpacity,
                            valueRange = 0f..1f,
                            step = 0.05f,
                            valueLabel = "${(cfg.bgOpacity * 100).roundToInt()}٪",
                            accentColor = XboxNeon,
                            testTag = "tv_bg_opacity_slider",
                            onValueChange = { next ->
                                onUpdateConfig(selectedGroup) { it.copy(bgOpacity = next.coerceIn(0f, 1f)) }
                            }
                        )

                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = "فاصله داخلی کادر (${cfg.bgPaddingDp} dp):",
                            color = TextPrimary,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        TvRemoteSlider(
                            value = cfg.bgPaddingDp.toFloat(),
                            valueRange = 2f..32f,
                            step = 2f,
                            valueLabel = "${cfg.bgPaddingDp} dp",
                            accentColor = CyberCyan,
                            testTag = "tv_padding_slider",
                            onValueChange = { next ->
                                onUpdateConfig(selectedGroup) { it.copy(bgPaddingDp = next.roundToInt().coerceIn(2, 32)) }
                            }
                        )
                    }

                    // 5. Border Color, Border Removal & Thickness
                    SettingBlock(title = "کادر دور متن (رنگ، ضخامت و حذف کامل کادر)") {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            TvOptionChip(
                                label = if (!cfg.hasBorder) "کادر حذف شده ✓" else "حذف کامل کادر",
                                selected = !cfg.hasBorder,
                                accentColor = AlertRed,
                                onClick = { onUpdateConfig(selectedGroup) { it.copy(hasBorder = false) } },
                                modifier = Modifier.weight(1f).testTag("tv_remove_border_btn")
                            )
                            TvOptionChip(
                                label = "نمایش کادر رنگی",
                                selected = cfg.hasBorder,
                                accentColor = XboxNeon,
                                onClick = { onUpdateConfig(selectedGroup) { it.copy(hasBorder = true) } },
                                modifier = Modifier.weight(1f).testTag("tv_enable_border_btn")
                            )
                        }

                        if (cfg.hasBorder) {
                            Spacer(modifier = Modifier.height(8.dp))
                            Text(
                                text = "ضخامت خط کادر (${String.format("%.1f", cfg.borderWidthDp)} dp):",
                                color = TextPrimary,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold
                            )
                            Spacer(modifier = Modifier.height(4.dp))
                            TvRemoteSlider(
                                value = cfg.borderWidthDp,
                                valueRange = 0.5f..6f,
                                step = 0.5f,
                                valueLabel = "${String.format("%.1f", cfg.borderWidthDp)} dp",
                                accentColor = Color(cfg.borderColorHex),
                                testTag = "tv_border_width_slider",
                                onValueChange = { next ->
                                    onUpdateConfig(selectedGroup) { it.copy(borderWidthDp = next.coerceIn(0.5f, 6f)) }
                                }
                            )
                            Spacer(modifier = Modifier.height(8.dp))
                            Text(
                                text = "پالت رنگ کادر (${TV_BORDER_PALETTE.size} رنگ):",
                                color = TextSecondary,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(bottom = 4.dp)
                            )
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                TV_BORDER_PALETTE.forEach { (hex, label) ->
                                    TvColorSwatchChip(
                                        label = label,
                                        swatchColor = Color(hex),
                                        selected = cfg.borderColorHex == hex,
                                        onClick = { onUpdateConfig(selectedGroup) { it.copy(hasBorder = true, borderColorHex = hex) } }
                                    )
                                }
                            }
                        }
                    }

                    // 6. Fine Text Halo / Shadow Slider (down to ~1-3mm around letters) & Display Duration
                    SettingBlock(title = "سایه دور متن و مدت نمایش (${cfg.displayDurationMs}ms)") {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            TvOptionChip(
                                label = if (cfg.hasShadow) "سایه دور متن: روشن" else "سایه دور متن: خاموش",
                                selected = cfg.hasShadow,
                                onClick = { onUpdateConfig(selectedGroup) { it.copy(hasShadow = !it.hasShadow) } },
                                modifier = Modifier.weight(1f)
                            )
                            TvOptionChip(
                                label = if (cfg.highContrast) "کنتراست بالا" else "کنتراست عادی",
                                selected = cfg.highContrast,
                                onClick = { onUpdateConfig(selectedGroup) { it.copy(highContrast = !it.highContrast) } },
                                modifier = Modifier.weight(1f)
                            )
                        }
                        if (cfg.hasShadow) {
                            Spacer(modifier = Modifier.height(8.dp))
                            Text(
                                text = "اندازه سایه دور حروف: ${String.format("%.1f", cfg.shadowRadiusDp)} dp (حدود ۱ تا ۳ میلی‌متر: ۱.۵ تا ۳.۰)",
                                color = TextPrimary,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold
                            )
                            Spacer(modifier = Modifier.height(4.dp))
                            TvRemoteSlider(
                                value = cfg.shadowRadiusDp,
                                valueRange = 0f..10f,
                                step = 0.5f,
                                valueLabel = "${String.format("%.1f", cfg.shadowRadiusDp)} dp",
                                accentColor = SubtitleYellow,
                                testTag = "tv_shadow_radius_slider",
                                onValueChange = { next ->
                                    onUpdateConfig(selectedGroup) { it.copy(shadowRadiusDp = next.coerceIn(0f, 10f)) }
                                }
                            )
                        }
                        Spacer(modifier = Modifier.height(8.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            listOf(1500L to "۱.۵ث", 3000L to "۳ث", 5000L to "۵ث", 8000L to "۸ث").forEach { (ms, lbl) ->
                                TvOptionChip(
                                    label = lbl,
                                    selected = cfg.displayDurationMs == ms,
                                    onClick = { onUpdateConfig(selectedGroup) { it.copy(displayDurationMs = ms) } },
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SettingBlock(title: String, content: @Composable () -> Unit) {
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
                            if (isAdjusting) {
                                isAdjusting = false
                            }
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
    icon: androidx.compose.ui.graphics.vector.ImageVector? = null,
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
            .onFocusChanged { focused = it.isFocused }
            .then(if (testTag.isNotEmpty()) Modifier.testTag(testTag) else Modifier)
    ) {
        if (icon != null) {
            Icon(icon, contentDescription = null, tint = accentColor, modifier = Modifier.size(15.dp))
            Spacer(modifier = Modifier.width(5.dp))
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
