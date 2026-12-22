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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt

private enum class TvCanvasEditMode { NONE, MOVE, RESIZE }

@OptIn(ExperimentalLayoutApi::class, ExperimentalComposeUiApi::class)
@Composable
fun TvSubtitleLayoutEditor(
    groupConfigs: Map<TvGroupType, TvGroupStyleConfig>,
    selectedGroup: TvGroupType,
    activeProfileName: String? = null,
    onSelectGroup: (TvGroupType) -> Unit,
    onUpdateConfig: (TvGroupType, (TvGroupStyleConfig) -> TvGroupStyleConfig) -> Unit,
    onApplyPreset: (TvLayoutPreset) -> Unit = {},
    onRestoreActiveProfile: () -> Unit = {},
    onOpenProfiles: () -> Unit = {},
    onSaveChanges: () -> Unit,
    onResetGroup: (TvGroupType) -> Unit,
    onTriggerTest: (TvGroupType) -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = LocalTvThemePalette.current
    val cfg = groupConfigs[selectedGroup] ?: TvGroupStyleConfig.defaultFor(selectedGroup)
    val scrollState = rememberScrollState()
    var canvasEditMode by remember { mutableStateOf(TvCanvasEditMode.NONE) }
    var lastEditMode by remember { mutableStateOf(TvCanvasEditMode.NONE) }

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
            .padding(12.dp)
    ) {
        // Group Selector Row + Quick Profile Restore Bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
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
                        .heightIn(min = 48.dp)
                        .onFocusChanged { focused = it.isFocused }
                        .clickable { onSelectGroup(group) }
                        .testTag("tv_group_tab_${group.id}")
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 8.dp),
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
                            fontSize = 12.sp,
                            maxLines = 1
                        )
                    }
                }
            }

            if (!activeProfileName.isNullOrBlank()) {
                TvFocusButton(
                    text = "بازگردانی «$activeProfileName»",
                    icon = Icons.Default.Refresh,
                    accentColor = SubtitleYellow,
                    testTag = "tv_editor_quick_restore_btn",
                    onClick = onRestoreActiveProfile
                )
            }
            TvFocusButton(
                text = "پروفایل‌ها",
                icon = TvIcons.Bookmark,
                accentColor = palette.secondary,
                testTag = "tv_editor_open_profiles_btn",
                onClick = onOpenProfiles
            )
        }

        // Main Split Pane: Interactive 16:9 Canvas (Left) + Styling Controls (Right)
        Row(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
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
                        .padding(10.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = when (canvasEditMode) {
                                TvCanvasEditMode.MOVE -> "جابجایی فعال (فلش‌ها • OK ذخیره)"
                                TvCanvasEditMode.RESIZE -> "تغییر ابعاد فعال (چپ/راست عرض • بالا/پایین ارتفاع • OK ذخیره)"
                                TvCanvasEditMode.NONE -> "پیش‌نمایش ۱۶:۹ تلویزیون (${selectedGroup.titleFa})"
                            },
                            style = MaterialTheme.typography.labelMedium.copy(
                                color = when (canvasEditMode) {
                                    TvCanvasEditMode.MOVE -> palette.secondary
                                    TvCanvasEditMode.RESIZE -> SubtitleYellow
                                    TvCanvasEditMode.NONE -> palette.accent
                                },
                                fontWeight = FontWeight.Bold
                            ),
                            modifier = Modifier.weight(1f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = "X:${(cfg.xPercent * 100).roundToInt()} Y:${(cfg.yPercent * 100).roundToInt()} W:${(cfg.widthPercent * 100).roundToInt()} H:${(cfg.heightPercent * 100).roundToInt()}",
                            style = MaterialTheme.typography.labelSmall.copy(
                                color = TextSecondary,
                                fontFamily = JetBrainsMonoFamily
                            )
                        )
                    }

                    Spacer(modifier = Modifier.height(6.dp))

                    // Quick Layout Presets
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        TvLayoutPreset.entries.forEach { preset ->
                            TvOptionChip(
                                label = when (preset) {
                                    TvLayoutPreset.STANDARD -> "استاندارد"
                                    TvLayoutPreset.GTA_V -> "GTA V"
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

                    TvPreviewCanvas(
                        groupConfigs = groupConfigs,
                        selectedGroup = selectedGroup,
                        canvasEditMode = canvasEditMode,
                        canvasFocusRequester = canvasFocusRequester,
                        onEditModeChange = { canvasEditMode = it },
                        onSelectGroup = onSelectGroup,
                        onUpdateConfig = onUpdateConfig,
                        onSaveChanges = onSaveChanges,
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f)
                    )

                    Spacer(modifier = Modifier.height(8.dp))

                    // 2x2 D-Pad Action Grid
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
                                text = "تست ۴۵ ثانیه",
                                icon = Icons.Default.PlayArrow,
                                accentColor = XboxNeon,
                                onClick = { onTriggerTest(selectedGroup) },
                                modifier = Modifier.weight(1f)
                            )
                            TvFocusButton(
                                text = "ذخیره",
                                icon = TvIcons.Save,
                                accentColor = XboxNeon,
                                testTag = "tv_save_changes_btn",
                                onClick = onSaveChanges,
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }
            }

            // RIGHT: Scrollable Styling Controls Panel
            Card(
                modifier = Modifier
                    .weight(1.08f)
                    .fillMaxHeight(),
                colors = CardDefaults.cardColors(containerColor = DarkSurface),
                shape = RoundedCornerShape(16.dp),
                border = BorderStroke(1.dp, BorderHighlight)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(12.dp)
                        .verticalScroll(scrollState),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    TvStyleControlsPanel(
                        selectedGroup = selectedGroup,
                        cfg = cfg,
                        onUpdateConfig = onUpdateConfig,
                        onResetGroup = onResetGroup
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun TvPreviewCanvas(
    groupConfigs: Map<TvGroupType, TvGroupStyleConfig>,
    selectedGroup: TvGroupType,
    canvasEditMode: TvCanvasEditMode,
    canvasFocusRequester: FocusRequester,
    onEditModeChange: (TvCanvasEditMode) -> Unit,
    onSelectGroup: (TvGroupType) -> Unit,
    onUpdateConfig: (TvGroupType, (TvGroupStyleConfig) -> TvGroupStyleConfig) -> Unit,
    onSaveChanges: () -> Unit,
    modifier: Modifier = Modifier
) {
    val density = LocalDensity.current
    var canvasFocused by remember { mutableStateOf(false) }

    Box(modifier = modifier, contentAlignment = Alignment.Center) {
        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
            BoxWithConstraints(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(16f / 9f, matchHeightConstraintsFirst = false)
                    .background(Color(0xFF0A0D12), RoundedCornerShape(8.dp))
                    .border(
                        width = when {
                            canvasEditMode != TvCanvasEditMode.NONE -> 2.5.dp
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
                            onEditModeChange(TvCanvasEditMode.NONE)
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
                                onEditModeChange(TvCanvasEditMode.MOVE)
                                true
                            } else false
                        } else {
                            handleCanvasKeyEvent(event.key, canvasEditMode, selectedGroup, onUpdateConfig, onEditModeChange, onSaveChanges)
                        }
                    }
                    .focusable()
                    .testTag("tv_preview_canvas")
            ) {
                val canvasW = constraints.maxWidth.toFloat().coerceAtLeast(1f)
                val canvasH = constraints.maxHeight.toFloat().coerceAtLeast(1f)

                Text(
                    text = "16:9 TV",
                    color = Color.White.copy(alpha = 0.16f),
                    fontSize = 9.sp,
                    fontFamily = JetBrainsMonoFamily,
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(6.dp)
                )

                TvGroupType.entries.forEach { g ->
                    val gCfg = groupConfigs[g] ?: TvGroupStyleConfig.defaultFor(g)
                    if (!gCfg.enabled) return@forEach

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
                    val borderColor = when {
                        isCurrent && canvasEditMode == TvCanvasEditMode.RESIZE -> SubtitleYellow
                        isCurrent && canvasEditMode == TvCanvasEditMode.MOVE -> CyberCyan
                        gCfg.hasBorder -> Color(gCfg.borderColorHex)
                        isCurrent -> Color.White.copy(alpha = 0.75f)
                        else -> Color.White.copy(alpha = 0.25f)
                    }
                    val borderWidth = when {
                        isCurrent && canvasEditMode != TvCanvasEditMode.NONE -> 2.5.dp
                        gCfg.hasBorder -> gCfg.borderWidthDp.dp
                        isCurrent -> 1.5.dp
                        else -> 1.dp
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
                            .border(borderWidth, borderColor, RoundedCornerShape(8.dp))
                            .pointerInput(g, canvasW, canvasH) {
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
                                val fittedPreviewSp = remember(previewText, gCfg.fontSizeSp, boxWPx, boxHPx, density.fontScale, density.density) {
                                    val scaled = (density.density * density.fontScale).coerceAtLeast(0.5f)
                                    TvAutoFitLayout.fitText(
                                        text = previewText,
                                        maxFontSizeSp = (gCfg.fontSizeSp * 0.42f).coerceIn(6f, 16f),
                                        minFontSizeSp = 1f,
                                        boxWidthPx = boxWPx.roundToInt().coerceAtLeast(4),
                                        boxHeightPx = (boxHPx * 0.72f).roundToInt().coerceAtLeast(4),
                                        requestedPadPx = 2,
                                        scaledDensity = scaled,
                                        allowUltraCompact = true
                                    ).fittedSp
                                }
                                Text(
                                    text = previewText,
                                    color = Color(gCfg.textColorHex),
                                    fontFamily = gCfg.fontChoice.toComposeFontFamily(),
                                    fontSize = fittedPreviewSp.sp,
                                    lineHeight = (fittedPreviewSp * 1.12f).sp,
                                    fontWeight = FontWeight.Bold,
                                    textAlign = TextAlign.Center,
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

private fun handleCanvasKeyEvent(
    key: Key,
    mode: TvCanvasEditMode,
    selectedGroup: TvGroupType,
    onUpdateConfig: (TvGroupType, (TvGroupStyleConfig) -> TvGroupStyleConfig) -> Unit,
    onEditModeChange: (TvCanvasEditMode) -> Unit,
    onSaveChanges: () -> Unit
): Boolean {
    val step = 0.025f
    return when (key) {
        Key.DirectionUp -> {
            onUpdateConfig(selectedGroup) {
                if (mode == TvCanvasEditMode.MOVE) {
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
                if (mode == TvCanvasEditMode.MOVE) {
                    it.copy(
                        displayLocation = TvDisplayLocation.CUSTOM,
                        yPercent = (it.yPercent + step).coerceIn(0f, (1f - it.heightPercent).coerceAtLeast(0f))
                    )
                } else {
                    val nextH = (it.heightPercent - step).coerceIn(
                        TvGroupStyleConfig.MIN_HEIGHT_PERCENT,
                        TvGroupStyleConfig.MAX_HEIGHT_PERCENT
                    )
                    it.copy(displayLocation = TvDisplayLocation.CUSTOM, heightPercent = nextH)
                }
            }
            true
        }
        Key.DirectionLeft -> {
            onUpdateConfig(selectedGroup) {
                if (mode == TvCanvasEditMode.MOVE) {
                    it.copy(
                        displayLocation = TvDisplayLocation.CUSTOM,
                        xPercent = (it.xPercent - step).coerceIn(0f, (1f - it.widthPercent).coerceAtLeast(0f))
                    )
                } else {
                    val nextW = (it.widthPercent - step).coerceIn(
                        TvGroupStyleConfig.MIN_WIDTH_PERCENT,
                        TvGroupStyleConfig.MAX_WIDTH_PERCENT
                    )
                    it.copy(displayLocation = TvDisplayLocation.CUSTOM, widthPercent = nextW)
                }
            }
            true
        }
        Key.DirectionRight -> {
            onUpdateConfig(selectedGroup) {
                if (mode == TvCanvasEditMode.MOVE) {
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
            onEditModeChange(TvCanvasEditMode.NONE)
            onSaveChanges()
            true
        }
        Key.Back, Key.Escape -> {
            onEditModeChange(TvCanvasEditMode.NONE)
            true
        }
        else -> false
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TvStyleControlsPanel(
    selectedGroup: TvGroupType,
    cfg: TvGroupStyleConfig,
    onUpdateConfig: (TvGroupType, (TvGroupStyleConfig) -> TvGroupStyleConfig) -> Unit,
    onResetGroup: (TvGroupType) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = "فعال بودن ${selectedGroup.titleFa}",
                color = TextPrimary,
                fontWeight = FontWeight.Bold,
                fontSize = 13.sp
            )
            Spacer(modifier = Modifier.width(8.dp))
            Switch(
                checked = cfg.enabled,
                onCheckedChange = { en -> onUpdateConfig(selectedGroup) { it.copy(enabled = en) } },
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

    SettingBlock(title = "اندازه فونت: ${cfg.fontSizeSp.toInt()} sp") {
        TvRemoteSlider(
            value = cfg.fontSizeSp,
            valueRange = 14f..68f,
            step = 2f,
            valueLabel = "${cfg.fontSizeSp.toInt()} sp",
            accentColor = CyberCyan,
            testTag = "tv_font_size_slider",
            onValueChange = { next -> onUpdateConfig(selectedGroup) { it.copy(fontSizeSp = next.coerceIn(14f, 68f)) } }
        )
    }

    SettingBlock(title = "محل نمایش و ابعاد کادر") {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            TvDisplayLocation.entries.forEach { loc ->
                TvOptionChip(
                    label = loc.titleFa,
                    selected = cfg.displayLocation == loc,
                    onClick = {
                        onUpdateConfig(selectedGroup) {
                            if (loc == TvDisplayLocation.CUSTOM) it.copy(displayLocation = loc)
                            else it.copy(displayLocation = loc, xPercent = loc.xPercent, yPercent = loc.yPercent)
                        }
                    }
                )
            }
        }
        Spacer(modifier = Modifier.height(8.dp))
        Text("عرض کادر: ${(cfg.widthPercent * 100).roundToInt()}٪", color = TextPrimary, fontSize = 11.sp, fontWeight = FontWeight.Bold)
        TvRemoteSlider(
            value = cfg.widthPercent,
            valueRange = TvGroupStyleConfig.MIN_WIDTH_PERCENT..TvGroupStyleConfig.MAX_WIDTH_PERCENT,
            step = 0.03f,
            valueLabel = "${(cfg.widthPercent * 100).roundToInt()}٪",
            accentColor = SubtitleYellow,
            testTag = "tv_box_width_slider",
            onValueChange = { nextW ->
                val w = nextW.coerceIn(TvGroupStyleConfig.MIN_WIDTH_PERCENT, TvGroupStyleConfig.MAX_WIDTH_PERCENT)
                onUpdateConfig(selectedGroup) {
                    it.copy(displayLocation = TvDisplayLocation.CUSTOM, widthPercent = w, xPercent = it.xPercent.coerceIn(0f, (1f - w).coerceAtLeast(0f)))
                }
            }
        )
        Spacer(modifier = Modifier.height(6.dp))
        Text("ارتفاع کادر: ${(cfg.heightPercent * 100).roundToInt()}٪", color = TextPrimary, fontSize = 11.sp, fontWeight = FontWeight.Bold)
        TvRemoteSlider(
            value = cfg.heightPercent,
            valueRange = TvGroupStyleConfig.MIN_HEIGHT_PERCENT..TvGroupStyleConfig.MAX_HEIGHT_PERCENT,
            step = 0.02f,
            valueLabel = "${(cfg.heightPercent * 100).roundToInt()}٪",
            accentColor = CyberCyan,
            testTag = "tv_box_height_slider",
            onValueChange = { nextH ->
                val h = nextH.coerceIn(TvGroupStyleConfig.MIN_HEIGHT_PERCENT, TvGroupStyleConfig.MAX_HEIGHT_PERCENT)
                onUpdateConfig(selectedGroup) {
                    it.copy(displayLocation = TvDisplayLocation.CUSTOM, heightPercent = h, yPercent = it.yPercent.coerceIn(0f, (1f - h).coerceAtLeast(0f)))
                }
            }
        )
    }

    SettingBlock(title = "رنگ متن، پس‌زمینه و شفافیت (${(cfg.bgOpacity * 100).toInt()}%)") {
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
        Spacer(modifier = Modifier.height(8.dp))
        Text("رنگ پس‌زمینه:", color = TextSecondary, fontSize = 11.sp, fontWeight = FontWeight.Bold)
        Spacer(modifier = Modifier.height(4.dp))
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
        Spacer(modifier = Modifier.height(8.dp))
        TvRemoteSlider(
            value = cfg.bgOpacity,
            valueRange = 0f..1f,
            step = 0.05f,
            valueLabel = "${(cfg.bgOpacity * 100).roundToInt()}٪",
            accentColor = XboxNeon,
            testTag = "tv_bg_opacity_slider",
            onValueChange = { next -> onUpdateConfig(selectedGroup) { it.copy(bgOpacity = next.coerceIn(0f, 1f)) } }
        )
    }

    SettingBlock(title = "کادر دور متن (رنگ، ضخامت و حذف)") {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TvOptionChip(
                label = if (!cfg.hasBorder) "کادر حذف شده ✓" else "حذف کادر",
                selected = !cfg.hasBorder,
                accentColor = AlertRed,
                onClick = { onUpdateConfig(selectedGroup) { it.copy(hasBorder = false) } },
                modifier = Modifier.weight(1f).testTag("tv_remove_border_btn")
            )
            TvOptionChip(
                label = "نمایش کادر",
                selected = cfg.hasBorder,
                accentColor = XboxNeon,
                onClick = { onUpdateConfig(selectedGroup) { it.copy(hasBorder = true) } },
                modifier = Modifier.weight(1f).testTag("tv_enable_border_btn")
            )
        }
        if (cfg.hasBorder) {
            Spacer(modifier = Modifier.height(6.dp))
            TvRemoteSlider(
                value = cfg.borderWidthDp,
                valueRange = 0.5f..6f,
                step = 0.5f,
                valueLabel = "${String.format("%.1f", cfg.borderWidthDp)} dp",
                accentColor = Color(cfg.borderColorHex),
                testTag = "tv_border_width_slider",
                onValueChange = { next -> onUpdateConfig(selectedGroup) { it.copy(borderWidthDp = next.coerceIn(0.5f, 6f)) } }
            )
            Spacer(modifier = Modifier.height(6.dp))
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

    SettingBlock(title = "سایه دور متن و مدت نمایش (${cfg.displayDurationMs}ms)") {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TvOptionChip(
                label = if (cfg.hasShadow) "سایه: روشن" else "سایه: خاموش",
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
            Spacer(modifier = Modifier.height(6.dp))
            TvRemoteSlider(
                value = cfg.shadowRadiusDp,
                valueRange = 0f..10f,
                step = 0.5f,
                valueLabel = "${String.format("%.1f", cfg.shadowRadiusDp)} dp",
                accentColor = SubtitleYellow,
                testTag = "tv_shadow_radius_slider",
                onValueChange = { next -> onUpdateConfig(selectedGroup) { it.copy(shadowRadiusDp = next.coerceIn(0f, 10f)) } }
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
