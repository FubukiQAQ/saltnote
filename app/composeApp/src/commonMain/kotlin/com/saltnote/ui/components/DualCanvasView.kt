package com.saltnote.ui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AspectRatio
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.AutoFixOff
import androidx.compose.material.icons.rounded.BorderColor
import androidx.compose.material.icons.rounded.CenterFocusStrong
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Create
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.DoNotTouch
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.FullscreenExit
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.OpenWith
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.UnfoldLess
import androidx.compose.material.icons.rounded.UnfoldMore
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledIconToggleButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.saltnote.bridge.CanvasImageNodeDto
import com.saltnote.bridge.CanvasSnapshotDto
import com.saltnote.bridge.HaloAnnotationDto
import com.saltnote.bridge.RenderStrokeDto
import com.saltnote.bridge.StrokeSample
import com.saltnote.ui.i18n.LocalSaltStrings
import com.saltnote.ui.platform.PlatformInkSurface
import com.saltnote.ui.platform.loadImageBitmapFromVault
import com.saltnote.ui.platform.pickLocalImageBytes
import com.saltnote.ui.state.CanvasDockEdge
import com.saltnote.ui.state.CanvasPaperPattern
import com.saltnote.ui.state.CanvasPaperTone
import com.saltnote.ui.theme.SaltContours
import com.saltnote.ui.theme.SaltEnergyPair
import com.saltnote.ui.theme.SaltTheme
import com.saltnote.ui.theme.energyForHaloPreset
import com.saltnote.ui.theme.saltTabularNums
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.roundToInt

private data class ImageWorldRect(
    val x: Float,
    val y: Float,
    val w: Float,
    val h: Float,
)

private enum class ResizeCorner {
    TopLeft,
    TopRight,
    BottomLeft,
    BottomRight,
}

private val DefaultInkPalette = listOf(
    Color(0xFF191C1E),
    Color(0xFF1A657A),
    Color(0xFFC62828),
    Color(0xFF2E7D32),
    Color(0xFF6A1B9A),
)

@Composable
private fun resolvePaperBackground(tone: CanvasPaperTone): Color {
    val colors = SaltTheme.colors
    return when (tone) {
        CanvasPaperTone.Auto -> colors.paperSalt
        CanvasPaperTone.SaltWhite -> if (colors.isDark) Color(0xFF171B1E) else colors.paperSalt
        CanvasPaperTone.WarmIvory -> colors.paperIvory
        CanvasPaperTone.KraftPaper -> colors.paperKraft
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DualCanvasView(
    vaultPath: String,
    strokes: List<RenderStrokeDto>,
    images: List<CanvasImageNodeDto>,
    halos: List<HaloAnnotationDto>,
    selectedTool: String,
    inkColor: Color,
    strokeWidth: Float,
    stylusOnlyMode: Boolean,
    panX: Float,
    panY: Float,
    zoom: Float,
    onSelectTool: (String) -> Unit,
    onStrokeWidthChange: (Float) -> Unit,
    onToggleStylusOnly: () -> Unit,
    onPanZoom: (Float, Float, Float, Float, Float) -> Unit,
    onResetViewport: () -> Unit,
    onStrokeCompleted: (List<StrokeSample>) -> Unit,
    onEraserMove: (Float, Float) -> Unit,
    onInsertImageBytes: (ByteArray) -> Unit,
    onOpenHalo: (HaloAnnotationDto) -> Unit,
    modifier: Modifier = Modifier,
    penPalette: List<Color> = DefaultInkPalette,
    selectedColorSlotIndex: Int = 0,
    recentCustomColors: List<Color> = emptyList(),
    onSelectColorSlot: (Int) -> Unit = {},
    onUpdateColorSlot: (Int, Color) -> Unit = { _, _ -> },
    onResetPaletteDefaults: () -> Unit = {},
    activeCanvasId: String = "main",
    canvases: List<CanvasSnapshotDto> = emptyList(),
    onSwitchCanvas: (String) -> Unit = {},
    onCreateCanvas: () -> Unit = {},
    onRenameCanvas: (String, String) -> Unit = { _, _ -> },
    onDeleteCanvas: (String) -> Unit = {},
    isDockCollapsed: Boolean = false,
    onToggleDockCollapsed: () -> Unit = {},
    isFocusMode: Boolean = false,
    onToggleFocusMode: () -> Unit = {},
    activeHaloId: String? = null,
    selectedImageId: String? = null,
    onSelectImage: (String?) -> Unit = {},
    onMoveHaloPin: (String, Float, Float) -> Unit = { _, _, _ -> },
    onUpdateImageTransform: (String, Float, Float, Float, Float, Boolean) -> Unit = { _, _, _, _, _, _ -> },
    paperPattern: CanvasPaperPattern = CanvasPaperPattern.DotGrid,
    paperTone: CanvasPaperTone = CanvasPaperTone.Auto,
    dockEdge: CanvasDockEdge = CanvasDockEdge.Top,
    onPaperPatternChange: (CanvasPaperPattern) -> Unit = {},
    onPaperToneChange: (CanvasPaperTone) -> Unit = {},
    onDockEdgeChange: (CanvasDockEdge) -> Unit = {},
    topChromeInset: Dp = 0.dp,
    leftChromeInset: Dp = 0.dp,
    rightChromeInset: Dp = 0.dp,
) {
    val strings = LocalSaltStrings.current
    val extColors = SaltTheme.colors
    val density = LocalDensity.current
    var viewportSize by remember { mutableStateOf(IntSize.Zero) }
    var activeGestureImageId by remember { mutableStateOf<String?>(null) }
    var previewImageRect by remember { mutableStateOf<ImageWorldRect?>(null) }
    var showCustomColorDialog by remember { mutableStateOf(false) }
    var showBrushSettings by remember { mutableStateOf(false) }
    var renamingCanvas by remember { mutableStateOf<CanvasSnapshotDto?>(null) }
    var deletingCanvas by remember { mutableStateOf<CanvasSnapshotDto?>(null) }

    // Auto-fade floating chrome while actively writing/erasing
    var isActivelyInking by remember { mutableStateOf(false) }
    var chromeFaded by remember { mutableStateOf(false) }
    LaunchedEffect(isActivelyInking, showBrushSettings, showCustomColorDialog) {
        if (showBrushSettings || showCustomColorDialog) {
            chromeFaded = false
        } else if (isActivelyInking) {
            chromeFaded = true
        } else {
            delay(450L)
            chromeFaded = false
        }
    }
    val dockAlpha by animateFloatAsState(
        targetValue = if (chromeFaded) 0.38f else 1f,
        animationSpec = tween(durationMillis = 220),
        label = "canvas-dock-alpha",
    )
    val cornerChromeAlpha by animateFloatAsState(
        targetValue = if (chromeFaded) 0.22f else 1f,
        animationSpec = tween(durationMillis = 220),
        label = "canvas-corner-alpha",
    )

    val canvasFocusRequester = remember { FocusRequester() }

    val effectivePalette = remember(penPalette) {
        penPalette.ifEmpty { DefaultInkPalette }
    }
    val standaloneCanvases = remember(canvases, activeCanvasId) {
        canvases.filter { !it.isInline && !it.deleted }
            .ifEmpty { listOf(CanvasSnapshotDto(canvasId = activeCanvasId, title = "")) }
    }
    fun canvasDisplayTitle(c: CanvasSnapshotDto): String =
        c.title.ifBlank { if (c.canvasId == "main") strings.defaultMainCanvasTitle else c.canvasId }

    val activeHaloPair = when (selectedTool) {
        "halo_amber" -> extColors.energyAmber
        "halo_glacier" -> extColors.energyCobalt
        "halo_mineral" -> extColors.energyMineral
        "halo_emerald" -> extColors.energyEmerald
        else -> null
    }
    val activeToolColor = when (selectedTool) {
        "halo_amber" -> extColors.haloAmber
        "halo_glacier" -> extColors.haloGlacier
        "halo_mineral" -> extColors.haloMineral
        "halo_emerald" -> extColors.haloEmerald
        "highlighter" -> if (inkColor == effectivePalette.firstOrNull()) extColors.haloAmber else inkColor
        else -> inkColor
    }

    val visibleImages = remember(images) {
        images.filter { !it.deleted }
    }
    val decodedImages = rememberDecodedCanvasImages(vaultPath, visibleImages)
    val visibleHalos = remember(halos, activeCanvasId) {
        halos.filter { it.canvasId == activeCanvasId || (it.canvasId == null && activeCanvasId == "main") }
    }
    val activeHalo = remember(visibleHalos, activeHaloId) {
        if (activeHaloId == null) null else visibleHalos.firstOrNull { it.haloId == activeHaloId }
    }

    val dotColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)
    val paperBg = resolvePaperBackground(paperTone)

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(paperBg)
            .clipToBounds()
            .onSizeChanged { viewportSize = it }
            .focusRequester(canvasFocusRequester)
            .focusable()
            .onPreviewKeyEvent { ev ->
                if (ev.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                val mod = ev.isCtrlPressed || ev.isMetaPressed
                if (mod && ev.key == Key.Zero) {
                    onResetViewport()
                    return@onPreviewKeyEvent true
                }
                if (mod) return@onPreviewKeyEvent false
                when (ev.key) {
                    Key.P -> { onSelectTool("pen"); true }
                    Key.H -> { onSelectTool("highlighter"); true }
                    Key.E -> { onSelectTool("eraser"); true }
                    Key.V -> { onSelectTool("select"); true }
                    Key.One -> { onSelectColorSlot(0); true }
                    Key.Two -> { onSelectColorSlot(1); true }
                    Key.Three -> { onSelectColorSlot(2); true }
                    Key.Four -> { onSelectColorSlot(3); true }
                    Key.Five -> { onSelectColorSlot(4); true }
                    else -> false
                }
            },
    ) {
        // Layer 1: Multi-paper pattern + WYSIWYG dry ink + images + active halo region
        CanvasDryContentLayer(
            strokes = strokes,
            decodedImages = decodedImages,
            activeGestureImageId = activeGestureImageId,
            previewImageRect = previewImageRect,
            activeHalo = activeHalo,
            panX = panX,
            panY = panY,
            zoom = zoom,
            paperPattern = paperPattern,
            dotColor = dotColor,
        )

        // Layer 2: Platform low-latency wet-ink layer with palm rejection & inking callback
        PlatformInkSurface(
            modifier = Modifier.fillMaxSize(),
            toolKind = selectedTool,
            strokeColor = activeToolColor,
            strokeWidth = strokeWidth,
            panX = panX,
            panY = panY,
            zoom = zoom,
            stylusOnlyMode = stylusOnlyMode,
            allowTouchScrollPassThrough = false,
            onPanZoom = onPanZoom,
            onStrokeCompleted = onStrokeCompleted,
            onEraserMove = onEraserMove,
            onInkingStateChanged = { inking ->
                isActivelyInking = inking
                if (inking) {
                    runCatching { canvasFocusRequester.requestFocus() }
                }
            },
        )

        // Layer 2b: Interactive Image Move & Corner-Resize Overlay when Image Edit tool is active
        if (selectedTool == "select") {
            ImageManipulationOverlay(
                images = visibleImages,
                selectedImageId = selectedImageId,
                activeGestureImageId = activeGestureImageId,
                previewImageRect = previewImageRect,
                panX = panX,
                panY = panY,
                zoom = zoom,
                viewportSize = viewportSize,
                onSelectImage = onSelectImage,
                onPan = { dx, dy -> onPanZoom(dx, dy, 1f, 0f, 0f) },
                onGesturePreview = { imgId, rect ->
                    activeGestureImageId = imgId
                    previewImageRect = rect
                },
                onCommitTransform = { imageId, rect ->
                    activeGestureImageId = null
                    previewImageRect = null
                    onUpdateImageTransform(imageId, rect.x, rect.y, rect.w, rect.h, false)
                },
                onDeleteImage = { node ->
                    activeGestureImageId = null
                    previewImageRect = null
                    onUpdateImageTransform(node.imageId, node.x, node.y, node.width, node.height, true)
                },
                deleteImageDesc = strings.deleteImageDesc,
            )
        }

        // Layer 3: Draggable Anchored Salt Crystal Pins
        visibleHalos.forEach { halo ->
            val bbox = halo.anchorBbox ?: return@forEach
            val pinWorldX = halo.pinX ?: (bbox.maxX + 10f)
            val pinWorldY = halo.pinY ?: bbox.minY
            val isActivePin = halo.haloId == activeHaloId

            DraggableHaloPin(
                halo = halo,
                worldX = pinWorldX,
                worldY = pinWorldY,
                panX = panX,
                panY = panY,
                zoom = zoom,
                viewportSize = viewportSize,
                isActive = isActivePin,
                openDescription = strings.openHaloPinDesc,
                pinHalfPx = with(density) { 14.dp.toPx() },
                onOpen = { onOpenHalo(halo) },
                onMoveCommit = { newWorldX, newWorldY ->
                    onMoveHaloPin(halo.haloId, newWorldX, newWorldY)
                },
            )
        }

        // Layer 4: Non-overlapping Floating Ink Dock & Dedicated Salt Halo Crystal Capsule
        val saltHaloCapsule: @Composable (Modifier) -> Unit = { capsuleModifier ->
            SaltEnergySurface(
                modifier = capsuleModifier,
                energy = activeHaloPair,
                isEnergized = false,
                isHighlighted = selectedTool.startsWith("halo_"),
                shape = SaltContours.Pill,
                containerColor = extColors.floatingChromeBg,
                shadowElevation = 4.dp,
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    HaloPenButton(
                        label = strings.haloAmberShort,
                        energy = extColors.energyAmber,
                        selected = selectedTool == "halo_amber",
                        onClick = { onSelectTool(if (selectedTool == "halo_amber") "pen" else "halo_amber") },
                    )
                    HaloPenButton(
                        label = strings.haloGlacierShort,
                        energy = extColors.energyCobalt,
                        selected = selectedTool == "halo_glacier",
                        onClick = { onSelectTool(if (selectedTool == "halo_glacier") "pen" else "halo_glacier") },
                    )
                    HaloPenButton(
                        label = strings.haloMineralShort,
                        energy = extColors.energyMineral,
                        selected = selectedTool == "halo_mineral",
                        onClick = { onSelectTool(if (selectedTool == "halo_mineral") "pen" else "halo_mineral") },
                    )
                    HaloPenButton(
                        label = strings.haloEmeraldShort,
                        energy = extColors.energyEmerald,
                        selected = selectedTool == "halo_emerald",
                        onClick = { onSelectTool(if (selectedTool == "halo_emerald") "pen" else "halo_emerald") },
                    )
                }
            }
        }

        val brushPopoverContent: @Composable () -> Unit = {
            Box {
                val dotSizeDp = (6f + strokeWidth * 0.65f).coerceIn(6f, 15f).dp
                SaltCompactSurface(
                    onClick = { showBrushSettings = true },
                    modifier = Modifier.height(34.dp),
                    shape = SaltContours.Pill,
                    color = if (stylusOnlyMode) {
                        MaterialTheme.colorScheme.primaryContainer
                    } else {
                        MaterialTheme.colorScheme.surfaceContainerLow
                    },
                    border = BorderStroke(
                        1.dp,
                        if (stylusOnlyMode) MaterialTheme.colorScheme.primary else extColors.hairlineDivider,
                    ),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 9.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        Box(
                            modifier = Modifier.size(16.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(dotSizeDp)
                                    .clip(CircleShape)
                                    .background(activeToolColor),
                            )
                        }
                        if (dockEdge == CanvasDockEdge.Top) {
                            Text(
                                text = "${strokeWidth.roundToInt()}px",
                                style = MaterialTheme.typography.labelSmall.saltTabularNums(),
                            )
                        }
                        Icon(
                            imageVector = if (stylusOnlyMode) Icons.Rounded.DoNotTouch else Icons.Rounded.Tune,
                            contentDescription = strings.brushSettingsDesc,
                            tint = if (stylusOnlyMode) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(14.dp),
                        )
                    }
                }

                DropdownMenu(
                    expanded = showBrushSettings,
                    onDismissRequest = { showBrushSettings = false },
                    shape = SaltContours.Section,
                    containerColor = extColors.surfaceSection,
                    border = BorderStroke(1.dp, extColors.cardBorderSubtle),
                ) {
                    Column(
                        modifier = Modifier
                            .widthIn(min = 256.dp, max = 290.dp)
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(strings.brushSettingsDesc, style = MaterialTheme.typography.labelLarge)
                            Text("${strokeWidth.roundToInt()}px", style = MaterialTheme.typography.labelMedium.saltTabularNums())
                        }
                        Slider(
                            value = strokeWidth,
                            onValueChange = onStrokeWidthChange,
                            valueRange = 1.5f..14f,
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            listOf(2f, 3.5f, 6f, 10f).forEach { preset ->
                                val activePreset = abs(strokeWidth - preset) < 0.7f
                                SaltCompactSurface(
                                    onClick = { onStrokeWidthChange(preset) },
                                    shape = SaltContours.Chip,
                                    color = if (activePreset) {
                                        MaterialTheme.colorScheme.primaryContainer
                                    } else {
                                        MaterialTheme.colorScheme.surfaceContainerLow
                                    },
                                ) {
                                    Text(
                                        text = "${preset.toInt()}px",
                                        style = MaterialTheme.typography.labelSmall.saltTabularNums(),
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
                                    )
                                }
                            }
                        }

                        SaltHairlineDivider()

                        Text(strings.paperStyleTitle, style = MaterialTheme.typography.labelMedium)
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            listOf(
                                CanvasPaperPattern.DotGrid to strings.paperPatternDot,
                                CanvasPaperPattern.Grid to strings.paperPatternGrid,
                                CanvasPaperPattern.Lined to strings.paperPatternLined,
                                CanvasPaperPattern.Blank to strings.paperPatternBlank,
                            ).forEach { (pattern, label) ->
                                SaltFilterChip(
                                    selected = paperPattern == pattern,
                                    onClick = { onPaperPatternChange(pattern) },
                                    label = { Text(label) },
                                )
                            }
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            listOf(
                                Triple(CanvasPaperTone.Auto, strings.paperToneAuto, extColors.paperSalt),
                                Triple(CanvasPaperTone.SaltWhite, strings.paperToneSalt, Color.White),
                                Triple(CanvasPaperTone.WarmIvory, strings.paperToneIvory, extColors.paperIvory),
                                Triple(CanvasPaperTone.KraftPaper, strings.paperToneKraft, extColors.paperKraft),
                            ).forEach { (tone, label, previewColor) ->
                                val isToneSelected = paperTone == tone
                                SaltCompactSurface(
                                    onClick = { onPaperToneChange(tone) },
                                    shape = SaltContours.Chip,
                                    color = previewColor,
                                    contentColor = if (previewColor.luminance() >= 0.18f) Color.Black else Color.White,
                                    border = BorderStroke(
                                        width = if (isToneSelected) 2.dp else 1.dp,
                                        color = if (isToneSelected) MaterialTheme.colorScheme.primary else extColors.hairlineDivider,
                                    ),
                                ) {
                                    Text(
                                        text = label,
                                        style = MaterialTheme.typography.labelSmall,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
                                    )
                                }
                            }
                        }

                        SaltHairlineDivider()

                        Text(strings.dockPositionLabel, style = MaterialTheme.typography.labelMedium)
                        SaltSegmentedPill(
                            options = listOf(
                                CanvasDockEdge.Top to strings.dockTop,
                                CanvasDockEdge.Start to strings.dockLeft,
                                CanvasDockEdge.End to strings.dockRight,
                            ),
                            selected = dockEdge,
                            onSelect = onDockEdgeChange,
                        )

                        SaltHairlineDivider()

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onToggleStylusOnly() },
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Icon(Icons.Rounded.DoNotTouch, null, modifier = Modifier.size(16.dp))
                                Text(strings.palmRejection, style = MaterialTheme.typography.bodySmall)
                            }
                            Switch(
                                checked = stylusOnlyMode,
                                onCheckedChange = { onToggleStylusOnly() },
                            )
                        }
                    }
                }
            }
        }

        val mainInkDock: @Composable (Modifier) -> Unit = { dockModifier ->
            if (isDockCollapsed) {
                SaltFloatingPill(
                    modifier = dockModifier,
                    shape = SaltContours.Pill,
                ) {
                    val collapsedContent: @Composable () -> Unit = {
                        val toolIcon = when (selectedTool) {
                            "highlighter" -> Icons.Rounded.BorderColor
                            "eraser" -> Icons.Rounded.AutoFixOff
                            "select" -> Icons.Rounded.AspectRatio
                            "pan" -> Icons.Rounded.OpenWith
                            else -> Icons.Rounded.Create
                        }
                        Icon(
                            imageVector = toolIcon,
                            contentDescription = null,
                            tint = activeToolColor,
                            modifier = Modifier.size(18.dp),
                        )
                        SaltColorSwatchDot(
                            color = activeToolColor,
                            selected = false,
                            onClick = { showCustomColorDialog = true },
                            size = 22.dp,
                        )
                        IconButton(
                            onClick = onToggleDockCollapsed,
                            modifier = Modifier.size(28.dp),
                        ) {
                            Icon(
                                Icons.Rounded.UnfoldMore,
                                contentDescription = strings.expandToolbarDesc,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                        if (isFocusMode) {
                            IconButton(
                                onClick = onToggleFocusMode,
                                modifier = Modifier.size(28.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.FullscreenExit,
                                    contentDescription = strings.exitFocusMode,
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                        }
                    }
                    if (dockEdge == CanvasDockEdge.Top) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 9.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) { collapsedContent() }
                    } else {
                        Column(
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 10.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) { collapsedContent() }
                    }
                }
            } else {
                SaltFloatingPill(
                    modifier = dockModifier,
                    shape = if (dockEdge == CanvasDockEdge.Top) SaltContours.Pill else SaltContours.Section,
                ) {
                    if (dockEdge == CanvasDockEdge.Top) {
                        Row(
                            modifier = Modifier
                                .horizontalScroll(rememberScrollState())
                                .padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            ToolToggleIcon(selectedTool == "pen", { onSelectTool("pen") }, Icons.Rounded.Create, strings.toolPen)
                            ToolToggleIcon(selectedTool == "highlighter", { onSelectTool("highlighter") }, Icons.Rounded.BorderColor, strings.toolHighlighter)
                            ToolToggleIcon(selectedTool == "eraser", { onSelectTool("eraser") }, Icons.Rounded.AutoFixOff, strings.toolEraser)
                            ToolToggleIcon(selectedTool == "select", { onSelectTool(if (selectedTool == "select") "pen" else "select") }, Icons.Rounded.AspectRatio, strings.toolSelectImage)
                            ToolToggleIcon(selectedTool == "pan", { onSelectTool("pan") }, Icons.Rounded.OpenWith, strings.toolPan)

                            Box(Modifier.height(22.dp).width(1.dp).background(extColors.hairlineDivider))
                            Spacer(Modifier.width(2.dp))

                            effectivePalette.forEachIndexed { idx, swatch ->
                                PenColorSwatchDot(
                                    color = swatch,
                                    chosen = idx == selectedColorSlotIndex && !selectedTool.startsWith("halo_"),
                                    onClick = {
                                        if (idx == selectedColorSlotIndex && !selectedTool.startsWith("halo_")) {
                                            showCustomColorDialog = true
                                        } else {
                                            onSelectColorSlot(idx)
                                        }
                                    },
                                )
                            }

                            Spacer(Modifier.width(4.dp))
                            brushPopoverContent()
                            Box(Modifier.height(22.dp).width(1.dp).background(extColors.hairlineDivider))

                            IconButton(
                                onClick = { pickLocalImageBytes()?.let { onInsertImageBytes(it) } },
                                modifier = Modifier.size(32.dp),
                            ) {
                                Icon(Icons.Rounded.Image, strings.insertImageDesc, modifier = Modifier.size(18.dp))
                            }

                            if (isFocusMode) {
                                IconButton(
                                    onClick = onToggleFocusMode,
                                    modifier = Modifier.size(32.dp),
                                ) {
                                    Icon(Icons.Rounded.FullscreenExit, strings.exitFocusMode, modifier = Modifier.size(18.dp))
                                }
                            }

                            IconButton(
                                onClick = onToggleDockCollapsed,
                                modifier = Modifier.size(30.dp),
                            ) {
                                Icon(Icons.Rounded.UnfoldLess, strings.collapseToolbarDesc, modifier = Modifier.size(18.dp))
                            }
                        }
                    } else {
                        Column(
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 10.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            ToolToggleIcon(selectedTool == "pen", { onSelectTool("pen") }, Icons.Rounded.Create, strings.toolPen)
                            ToolToggleIcon(selectedTool == "highlighter", { onSelectTool("highlighter") }, Icons.Rounded.BorderColor, strings.toolHighlighter)
                            ToolToggleIcon(selectedTool == "eraser", { onSelectTool("eraser") }, Icons.Rounded.AutoFixOff, strings.toolEraser)
                            ToolToggleIcon(selectedTool == "select", { onSelectTool(if (selectedTool == "select") "pen" else "select") }, Icons.Rounded.AspectRatio, strings.toolSelectImage)
                            ToolToggleIcon(selectedTool == "pan", { onSelectTool("pan") }, Icons.Rounded.OpenWith, strings.toolPan)

                            Box(Modifier.width(22.dp).height(1.dp).background(extColors.hairlineDivider))

                            effectivePalette.forEachIndexed { idx, swatch ->
                                PenColorSwatchDot(
                                    color = swatch,
                                    chosen = idx == selectedColorSlotIndex && !selectedTool.startsWith("halo_"),
                                    onClick = {
                                        if (idx == selectedColorSlotIndex && !selectedTool.startsWith("halo_")) {
                                            showCustomColorDialog = true
                                        } else {
                                            onSelectColorSlot(idx)
                                        }
                                    },
                                )
                            }

                            brushPopoverContent()
                            Box(Modifier.width(22.dp).height(1.dp).background(extColors.hairlineDivider))

                            IconButton(
                                onClick = { pickLocalImageBytes()?.let { onInsertImageBytes(it) } },
                                modifier = Modifier.size(32.dp),
                            ) {
                                Icon(Icons.Rounded.Image, strings.insertImageDesc, modifier = Modifier.size(18.dp))
                            }

                            if (isFocusMode) {
                                IconButton(
                                    onClick = onToggleFocusMode,
                                    modifier = Modifier.size(32.dp),
                                ) {
                                    Icon(Icons.Rounded.FullscreenExit, strings.exitFocusMode, modifier = Modifier.size(18.dp))
                                }
                            }

                            IconButton(
                                onClick = onToggleDockCollapsed,
                                modifier = Modifier.size(30.dp),
                            ) {
                                Icon(Icons.Rounded.UnfoldLess, strings.collapseToolbarDesc, modifier = Modifier.size(18.dp))
                            }
                        }
                    }
                }
            }
        }

        if (dockEdge == CanvasDockEdge.Top) {
            FlowRow(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(
                        top = topChromeInset + 12.dp,
                        start = leftChromeInset + 14.dp,
                        end = rightChromeInset + 14.dp,
                    ),
                horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally),
                verticalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterVertically),
            ) {
                mainInkDock(Modifier.alpha(dockAlpha))
                saltHaloCapsule(Modifier.alpha(cornerChromeAlpha))
            }
        } else {
            saltHaloCapsule(
                Modifier
                    .align(Alignment.TopCenter)
                    .padding(
                        top = topChromeInset + 12.dp,
                        start = leftChromeInset + 14.dp,
                        end = rightChromeInset + 14.dp,
                    )
                    .alpha(cornerChromeAlpha),
            )
            val sideAlignment = if (dockEdge == CanvasDockEdge.Start) Alignment.CenterStart else Alignment.CenterEnd
            val sidePadding = if (dockEdge == CanvasDockEdge.Start) {
                Modifier.padding(start = leftChromeInset + 12.dp, top = topChromeInset + 64.dp, bottom = 64.dp)
            } else {
                Modifier.padding(end = rightChromeInset + 12.dp, top = topChromeInset + 64.dp, bottom = 64.dp)
            }
            mainInkDock(
                Modifier
                    .align(sideAlignment)
                    .then(sidePadding)
                    .alpha(dockAlpha),
            )
        }

        // Layer 5: Bottom-Right Zoom Controls (auto-fades while inking)
        SaltFloatingPill(
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(end = rightChromeInset + 14.dp, bottom = 14.dp)
                .alpha(cornerChromeAlpha),
            shape = SaltContours.Pill,
            shadowElevation = 3.dp,
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                IconButton(
                    onClick = {
                        val cx = if (viewportSize.width > 0) viewportSize.width * 0.5f else 400f
                        val cy = if (viewportSize.height > 0) viewportSize.height * 0.5f else 300f
                        onPanZoom(0f, 0f, 1f / 1.2f, cx, cy)
                    },
                    modifier = Modifier.size(28.dp),
                ) {
                    Icon(Icons.Rounded.Remove, strings.zoomOutDesc, modifier = Modifier.size(16.dp))
                }
                Text(
                    text = "${(zoom * 100).roundToInt()}%",
                    style = MaterialTheme.typography.labelMedium.saltTabularNums(),
                    modifier = Modifier.clickable { onResetViewport() },
                )
                IconButton(
                    onClick = {
                        val cx = if (viewportSize.width > 0) viewportSize.width * 0.5f else 400f
                        val cy = if (viewportSize.height > 0) viewportSize.height * 0.5f else 300f
                        onPanZoom(0f, 0f, 1.2f, cx, cy)
                    },
                    modifier = Modifier.size(28.dp),
                ) {
                    Icon(Icons.Rounded.Add, strings.zoomInDesc, modifier = Modifier.size(16.dp))
                }
                IconButton(onClick = onResetViewport, modifier = Modifier.size(28.dp)) {
                    Icon(Icons.Rounded.CenterFocusStrong, strings.resetViewportDesc, modifier = Modifier.size(16.dp))
                }
            }
        }

        // Layer 6: Bottom-Start Tool Hints + Multi-Canvas Switcher Floating Pill
        Column(
            modifier = Modifier
                .align(Alignment.BottomStart)
                .padding(start = leftChromeInset + 14.dp, bottom = 14.dp)
                .widthIn(max = 520.dp)
                .alpha(cornerChromeAlpha),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            horizontalAlignment = Alignment.Start,
        ) {
            if (selectedTool.startsWith("halo_")) {
                val energy = activeHaloPair ?: extColors.energyMineral
                val hint = when (selectedTool) {
                    "halo_amber" -> strings.haloAmberHint
                    "halo_glacier" -> strings.haloGlacierHint
                    "halo_emerald" -> strings.haloEmeraldHint
                    else -> strings.haloMineralHint
                }
                Surface(
                    shape = SaltContours.Pill,
                    color = energy.soft,
                    contentColor = energy.onSoft,
                    border = BorderStroke(1.dp, energy.border),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        SaltLuminousOrb(energy.core, energy.luminous, pulsing = false, size = 10.dp)
                        Text(text = hint, style = MaterialTheme.typography.labelMedium)
                    }
                }
            } else if (selectedTool == "select") {
                SaltFloatingPill(
                    shape = SaltContours.Pill,
                    shadowElevation = 2.dp,
                ) {
                    Row(
                        modifier = Modifier.padding(start = 12.dp, end = 6.dp, top = 4.dp, bottom = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = strings.imageEditHint,
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        TextButton(
                            onClick = {
                                onSelectImage(null)
                                onSelectTool("pen")
                            },
                        ) {
                            Icon(Icons.Rounded.Check, null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text(strings.done)
                        }
                    }
                }
            }

            SaltFloatingPill(
                shape = SaltContours.Pill,
                shadowElevation = 3.dp,
            ) {
                Row(
                    modifier = Modifier
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 6.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    standaloneCanvases.forEach { canvas ->
                        val isSelected = canvas.canvasId == activeCanvasId
                        var menuOpen by remember(canvas.canvasId) { mutableStateOf(false) }
                        Box {
                            SaltCompactSurface(
                                onClick = {
                                    if (isSelected) {
                                        menuOpen = true
                                    } else {
                                        onSwitchCanvas(canvas.canvasId)
                                    }
                                },
                                modifier = Modifier.height(28.dp),
                                shape = SaltContours.Pill,
                                color = if (isSelected) {
                                    MaterialTheme.colorScheme.primaryContainer
                                } else {
                                    Color.Transparent
                                },
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(3.dp),
                                ) {
                                    Text(
                                        text = canvasDisplayTitle(canvas),
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                                        color = if (isSelected) {
                                            MaterialTheme.colorScheme.onPrimaryContainer
                                        } else {
                                            MaterialTheme.colorScheme.onSurface
                                        },
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.widthIn(max = 120.dp),
                                    )
                                    if (isSelected) {
                                        Icon(
                                            Icons.Rounded.KeyboardArrowDown,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                            modifier = Modifier.size(14.dp),
                                        )
                                    }
                                }
                            }
                            DropdownMenu(
                                expanded = menuOpen,
                                onDismissRequest = { menuOpen = false },
                            ) {
                                DropdownMenuItem(
                                    text = { Text(strings.renameCanvas) },
                                    leadingIcon = { Icon(Icons.Rounded.Edit, null, modifier = Modifier.size(16.dp)) },
                                    onClick = {
                                        menuOpen = false
                                        renamingCanvas = canvas
                                    },
                                )
                                DropdownMenuItem(
                                    text = { Text(strings.deleteCanvas) },
                                    leadingIcon = { Icon(Icons.Rounded.DeleteOutline, null, modifier = Modifier.size(16.dp)) },
                                    enabled = standaloneCanvases.size > 1,
                                    onClick = {
                                        menuOpen = false
                                        deletingCanvas = canvas
                                    },
                                )
                            }
                        }
                    }

                    IconButton(
                        onClick = onCreateCanvas,
                        modifier = Modifier.size(28.dp),
                    ) {
                        Icon(
                            Icons.Rounded.Add,
                            contentDescription = strings.newCanvas,
                            modifier = Modifier.size(17.dp),
                        )
                    }
                }
            }
        }
    }

    if (showCustomColorDialog) {
        val currentSlotColor = effectivePalette.getOrElse(selectedColorSlotIndex) { inkColor }
        CustomPenColorDialog(
            initialColor = currentSlotColor,
            recentColors = recentCustomColors,
            onApply = { chosenColor ->
                onUpdateColorSlot(selectedColorSlotIndex, chosenColor)
                showCustomColorDialog = false
            },
            onResetDefaults = {
                onResetPaletteDefaults()
                showCustomColorDialog = false
            },
            onDismiss = { showCustomColorDialog = false },
        )
    }

    renamingCanvas?.let { target ->
        SaltRenameItemDialog(
            title = strings.renameCanvas,
            initialName = canvasDisplayTitle(target),
            onConfirm = { newTitle ->
                onRenameCanvas(target.canvasId, newTitle)
                renamingCanvas = null
            },
            onDismiss = { renamingCanvas = null },
        )
    }

    deletingCanvas?.let { target ->
        SaltConfirmDeleteDialog(
            title = strings.deleteCanvas,
            message = strings.deleteCanvasConfirm,
            onConfirm = {
                onDeleteCanvas(target.canvasId)
                deletingCanvas = null
            },
            onDismiss = { deletingCanvas = null },
        )
    }
}

@Composable
private fun PenColorSwatchDot(
    color: Color,
    chosen: Boolean,
    onClick: () -> Unit,
) {
    SaltColorSwatchDot(
        color = color,
        selected = chosen,
        onClick = onClick,
        size = 26.dp,
        showSelectedCenterDot = true,
    )
}

/**
 * Compact (<600dp) phone HD read-only canvas preview rendered purely via Compose [Canvas].
 */
@Composable
fun CompactCanvasPreview(
    vaultPath: String,
    strokes: List<RenderStrokeDto>,
    images: List<CanvasImageNodeDto>,
    halos: List<HaloAnnotationDto>,
    panX: Float,
    panY: Float,
    zoom: Float,
    onPanZoom: (Float, Float, Float, Float, Float) -> Unit,
    onResetViewport: () -> Unit,
    onOpenHalo: (HaloAnnotationDto) -> Unit,
    modifier: Modifier = Modifier,
    activeCanvasId: String = "main",
    canvases: List<CanvasSnapshotDto> = emptyList(),
    onSwitchCanvas: (String) -> Unit = {},
    activeHaloId: String? = null,
    paperPattern: CanvasPaperPattern = CanvasPaperPattern.DotGrid,
    paperTone: CanvasPaperTone = CanvasPaperTone.Auto,
    topChromeInset: Dp = 0.dp,
) {
    val strings = LocalSaltStrings.current
    val compactBottomInset = LocalSaltCompactBottomBarInset.current
    val density = LocalDensity.current
    var viewportSize by remember { mutableStateOf(IntSize.Zero) }

    val visibleImages = remember(images) {
        images.filter { !it.deleted }
    }
    val decodedImages = rememberDecodedCanvasImages(vaultPath, visibleImages)
    val visibleHalos = remember(halos, activeCanvasId) {
        halos.filter { it.canvasId == activeCanvasId || (it.canvasId == null && activeCanvasId == "main") }
    }
    val activeHalo = remember(visibleHalos, activeHaloId) {
        if (activeHaloId == null) null else visibleHalos.firstOrNull { it.haloId == activeHaloId }
    }
    val standaloneCanvases = remember(canvases) {
        canvases.filter { !it.isInline && !it.deleted }
    }

    val dotColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)
    val paperBg = resolvePaperBackground(paperTone)

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(paperBg)
            .clipToBounds()
            .onSizeChanged { viewportSize = it }
            .pointerInput(activeCanvasId) {
                detectTransformGestures { centroid, pan, gestureZoom, _ ->
                    onPanZoom(pan.x, pan.y, gestureZoom, centroid.x, centroid.y)
                }
            },
    ) {
        CanvasDryContentLayer(
            strokes = strokes,
            decodedImages = decodedImages,
            activeGestureImageId = null,
            previewImageRect = null,
            activeHalo = activeHalo,
            panX = panX,
            panY = panY,
            zoom = zoom,
            paperPattern = paperPattern,
            dotColor = dotColor,
        )

        visibleHalos.forEach { halo ->
            val bbox = halo.anchorBbox ?: return@forEach
            val pinWorldX = halo.pinX ?: (bbox.maxX + 10f)
            val pinWorldY = halo.pinY ?: bbox.minY
            DraggableHaloPin(
                halo = halo,
                worldX = pinWorldX,
                worldY = pinWorldY,
                panX = panX,
                panY = panY,
                zoom = zoom,
                viewportSize = viewportSize,
                isActive = halo.haloId == activeHaloId,
                openDescription = strings.openHaloPinDesc,
                pinHalfPx = with(density) { 14.dp.toPx() },
                onOpen = { onOpenHalo(halo) },
                onMoveCommit = { _, _ -> },
            )
        }

        SaltFloatingPill(
            modifier = Modifier
                .align(Alignment.TopStart)
                .padding(top = topChromeInset + 10.dp, start = 10.dp),
            shape = SaltContours.Pill,
            shadowElevation = 2.dp,
        ) {
            Text(
                text = strings.compactCanvasPreviewHint,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
            )
        }

        if (standaloneCanvases.size > 1) {
            SaltFloatingPill(
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(start = 12.dp, bottom = 12.dp + compactBottomInset)
                    .widthIn(max = 220.dp),
                shape = SaltContours.Pill,
                shadowElevation = 2.dp,
            ) {
                Row(
                    modifier = Modifier
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 6.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    standaloneCanvases.forEach { c ->
                        val isSelected = c.canvasId == activeCanvasId
                        val title = c.title.ifBlank {
                            if (c.canvasId == "main") strings.defaultMainCanvasTitle else c.canvasId
                        }
                        SaltCompactSurface(
                            onClick = { onSwitchCanvas(c.canvasId) },
                            modifier = Modifier.height(28.dp),
                            shape = SaltContours.Pill,
                            color = if (isSelected) MaterialTheme.colorScheme.primaryContainer else Color.Transparent,
                        ) {
                            Text(
                                text = title,
                                style = MaterialTheme.typography.labelSmall,
                                color = if (isSelected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(horizontal = 10.dp),
                            )
                        }
                    }
                }
            }
        }

        SaltFloatingPill(
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(end = 12.dp, bottom = 12.dp + compactBottomInset),
            shape = SaltContours.Pill,
            shadowElevation = 2.dp,
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = "${(zoom * 100).roundToInt()}%",
                    style = MaterialTheme.typography.labelMedium.saltTabularNums(),
                    modifier = Modifier
                        .clickable { onResetViewport() }
                        .padding(horizontal = 6.dp),
                )
                IconButton(onClick = onResetViewport, modifier = Modifier.size(28.dp)) {
                    Icon(Icons.Rounded.CenterFocusStrong, strings.resetViewportDesc, modifier = Modifier.size(16.dp))
                }
            }
        }
    }
}

@Composable
private fun rememberDecodedCanvasImages(
    vaultPath: String,
    visibleImages: List<CanvasImageNodeDto>,
): List<Pair<CanvasImageNodeDto, ImageBitmap>> {
    val syncVersion = LocalSyncVersion.current
    val assetPaths = remember(visibleImages) {
        visibleImages.map { it.assetRelPath }.distinct()
    }
    val bitmapsByPath by produceState<Map<String, ImageBitmap>>(
        initialValue = buildMap {
            assetPaths.forEach { rel ->
                VaultImageBitmapCache.get("$vaultPath|$rel")?.let { put(rel, it) }
            }
        },
        key1 = vaultPath,
        key2 = assetPaths,
        key3 = syncVersion,
    ) {
        if (assetPaths.isEmpty()) {
            value = emptyMap()
            return@produceState
        }
        val resolved = LinkedHashMap<String, ImageBitmap>(assetPaths.size)
        val missing = mutableListOf<String>()
        for (rel in assetPaths) {
            val cached = VaultImageBitmapCache.get("$vaultPath|$rel")
            if (cached != null) {
                resolved[rel] = cached
            } else {
                missing.add(rel)
            }
        }
        if (missing.isNotEmpty()) {
            val decoded = withContext(Dispatchers.IO) {
                buildMap {
                    for (rel in missing) {
                        loadImageBitmapFromVault(vaultPath, rel)?.let { put(rel, it) }
                    }
                }
            }
            decoded.forEach { (rel, bmp) ->
                VaultImageBitmapCache.put("$vaultPath|$rel", bmp)
                resolved[rel] = bmp
            }
        }
        value = resolved
    }
    return remember(visibleImages, bitmapsByPath) {
        visibleImages.mapNotNull { node ->
            bitmapsByPath[node.assetRelPath]?.let { bmp -> node to bmp }
        }
    }
}

@Composable
private fun CanvasDryContentLayer(
    strokes: List<RenderStrokeDto>,
    decodedImages: List<Pair<CanvasImageNodeDto, ImageBitmap>>,
    activeGestureImageId: String?,
    previewImageRect: ImageWorldRect?,
    activeHalo: HaloAnnotationDto?,
    panX: Float,
    panY: Float,
    zoom: Float,
    paperPattern: CanvasPaperPattern,
    dotColor: Color,
) {
    val extColors = SaltTheme.colors
    Canvas(modifier = Modifier.fillMaxSize()) {
        val spacing = 32f * zoom
        if (spacing >= 10f && paperPattern != CanvasPaperPattern.Blank) {
            val startX = ((panX % spacing) + spacing) % spacing
            val startY = ((panY % spacing) + spacing) % spacing
            when (paperPattern) {
                CanvasPaperPattern.DotGrid -> {
                    var gx = startX
                    while (gx < size.width) {
                        var gy = startY
                        while (gy < size.height) {
                            drawCircle(color = dotColor, radius = 1.25f, center = Offset(gx, gy))
                            gy += spacing
                        }
                        gx += spacing
                    }
                }
                CanvasPaperPattern.Grid -> {
                    val lineColor = dotColor.copy(alpha = dotColor.alpha * 0.65f)
                    var gx = startX
                    while (gx < size.width) {
                        drawLine(lineColor, Offset(gx, 0f), Offset(gx, size.height), strokeWidth = 1f)
                        gx += spacing
                    }
                    var gy = startY
                    while (gy < size.height) {
                        drawLine(lineColor, Offset(0f, gy), Offset(size.width, gy), strokeWidth = 1f)
                        gy += spacing
                    }
                }
                CanvasPaperPattern.Lined -> {
                    val lineColor = dotColor.copy(alpha = dotColor.alpha * 0.72f)
                    var gy = startY
                    while (gy < size.height) {
                        drawLine(lineColor, Offset(0f, gy), Offset(size.width, gy), strokeWidth = 1f)
                        gy += spacing
                    }
                    val marginX = 72f * zoom + panX
                    if (marginX in 0f..size.width) {
                        drawLine(
                            color = Color(0x45D9534F),
                            start = Offset(marginX, 0f),
                            end = Offset(marginX, size.height),
                            strokeWidth = 1.4f,
                        )
                    }
                }
                CanvasPaperPattern.Blank -> Unit
            }
        }

        val viewportMinX = -panX / zoom - 64f
        val viewportMinY = -panY / zoom - 64f
        val viewportMaxX = (size.width - panX) / zoom + 64f
        val viewportMaxY = (size.height - panY) / zoom + 64f

        for ((node, bmp) in decodedImages) {
            val rect = if (node.imageId == activeGestureImageId && previewImageRect != null) {
                previewImageRect
            } else {
                ImageWorldRect(node.x, node.y, node.width, node.height)
            }
            val leftPx = (rect.x * zoom + panX).roundToInt()
            val topPx = (rect.y * zoom + panY).roundToInt()
            val rightPx = ((rect.x + rect.w) * zoom + panX).roundToInt()
            val bottomPx = ((rect.y + rect.h) * zoom + panY).roundToInt()
            drawImage(
                image = bmp,
                dstOffset = IntOffset(leftPx, topPx),
                dstSize = IntSize(
                    (rightPx - leftPx).coerceAtLeast(1),
                    (bottomPx - topPx).coerceAtLeast(1),
                ),
            )
        }

        withTransform({
            translate(left = panX, top = panY)
            scale(scaleX = zoom, scaleY = zoom, pivot = Offset.Zero)
        }) {
            drawWysiwygStrokes(
                strokes = strokes,
                viewportMinX = viewportMinX,
                viewportMinY = viewportMinY,
                viewportMaxX = viewportMaxX,
                viewportMaxY = viewportMaxY,
            )

            val bbox = activeHalo?.anchorBbox
            if (activeHalo != null && bbox != null) {
                val activeHaloAccent = extColors.energyForHaloPreset(activeHalo.presetId).core
                val safeZ = zoom.coerceAtLeast(0.25f)
                val pad = 8f / safeZ
                val left = bbox.minX - pad
                val top = bbox.minY - pad
                val width = (bbox.maxX - bbox.minX).coerceAtLeast(16f) + pad * 2f
                val height = (bbox.maxY - bbox.minY).coerceAtLeast(16f) + pad * 2f
                val corner = CornerRadius(10f / safeZ, 10f / safeZ)

                drawRoundRect(
                    color = activeHaloAccent.copy(alpha = 0.14f),
                    topLeft = Offset(left, top),
                    size = Size(width, height),
                    cornerRadius = corner,
                )
                drawRoundRect(
                    color = activeHaloAccent.copy(alpha = 0.85f),
                    topLeft = Offset(left, top),
                    size = Size(width, height),
                    cornerRadius = corner,
                    style = Stroke(
                        width = 2f / safeZ,
                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f / safeZ, 6f / safeZ)),
                    ),
                )

                val pinWorldX = activeHalo.pinX ?: (bbox.maxX + 10f)
                val pinWorldY = activeHalo.pinY ?: bbox.minY
                val anchorX = pinWorldX.coerceIn(left, left + width)
                val anchorY = pinWorldY.coerceIn(top, top + height)
                val dx = pinWorldX - anchorX
                val dy = pinWorldY - anchorY
                if (dx * dx + dy * dy > 4f) {
                    drawLine(
                        color = activeHaloAccent.copy(alpha = 0.72f),
                        start = Offset(anchorX, anchorY),
                        end = Offset(pinWorldX, pinWorldY),
                        strokeWidth = 1.6f / safeZ,
                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(8f / safeZ, 5f / safeZ)),
                    )
                }
            }
        }
    }
}

@Composable
private fun DraggableHaloPin(
    halo: HaloAnnotationDto,
    worldX: Float,
    worldY: Float,
    panX: Float,
    panY: Float,
    zoom: Float,
    viewportSize: IntSize,
    isActive: Boolean,
    openDescription: String,
    pinHalfPx: Float,
    onOpen: () -> Unit,
    onMoveCommit: (Float, Float) -> Unit,
) {
    val extColors = SaltTheme.colors
    val energy = extColors.energyForHaloPreset(halo.presetId)
    var dragDeltaPx by remember(halo.haloId) { mutableStateOf(Offset.Zero) }
    val latestWorld by rememberUpdatedState(Offset(worldX, worldY))
    val latestZoom by rememberUpdatedState(zoom)
    val latestOnOpen by rememberUpdatedState(onOpen)
    val latestOnMoveCommit by rememberUpdatedState(onMoveCommit)

    val centerScreenX = worldX * zoom + panX + dragDeltaPx.x
    val centerScreenY = worldY * zoom + panY + dragDeltaPx.y
    if (dragDeltaPx == Offset.Zero && viewportSize.width > 0 && viewportSize.height > 0) {
        if (centerScreenX < -64f || centerScreenX > viewportSize.width + 64f ||
            centerScreenY < -64f || centerScreenY > viewportSize.height + 64f
        ) {
            return
        }
    }

    Surface(
        modifier = Modifier
            .offset {
                IntOffset(
                    (centerScreenX - pinHalfPx).roundToInt(),
                    (centerScreenY - pinHalfPx).roundToInt(),
                )
            }
            .pointerInput(halo.haloId) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    down.consume()
                    var total = Offset.Zero
                    var dragging = false
                    val slop = viewConfiguration.touchSlop
                    while (true) {
                        val event = awaitPointerEvent()
                        val change = event.changes.firstOrNull { it.id == down.id } ?: break
                        if (!change.pressed) {
                            if (dragging) {
                                val target = latestWorld + total / latestZoom.coerceAtLeast(0.1f)
                                dragDeltaPx = Offset.Zero
                                latestOnMoveCommit(target.x, target.y)
                            } else {
                                dragDeltaPx = Offset.Zero
                                latestOnOpen()
                            }
                            break
                        }
                        val delta = change.position - change.previousPosition
                        total += delta
                        if (!dragging && total.getDistance() > slop) {
                            dragging = true
                        }
                        if (dragging) {
                            dragDeltaPx = total
                            change.consume()
                        }
                    }
                }
            },
        shape = CircleShape,
        color = energy.core,
        shadowElevation = if (isActive) 6.dp else 3.dp,
        border = if (isActive) BorderStroke(2.dp, Color.White) else null,
    ) {
        Box(
            modifier = Modifier
                .size(28.dp)
                .background(Brush.linearGradient(listOf(energy.core, energy.intersection, energy.luminous))),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = Icons.Rounded.AutoAwesome,
                contentDescription = openDescription,
                tint = Color.Black,
                modifier = Modifier.size(16.dp),
            )
        }
    }
}

@Composable
private fun ImageManipulationOverlay(
    images: List<CanvasImageNodeDto>,
    selectedImageId: String?,
    activeGestureImageId: String?,
    previewImageRect: ImageWorldRect?,
    panX: Float,
    panY: Float,
    zoom: Float,
    viewportSize: IntSize,
    onSelectImage: (String?) -> Unit,
    onPan: (Float, Float) -> Unit,
    onGesturePreview: (String, ImageWorldRect) -> Unit,
    onCommitTransform: (String, ImageWorldRect) -> Unit,
    onDeleteImage: (CanvasImageNodeDto) -> Unit,
    deleteImageDesc: String,
) {
    val density = LocalDensity.current
    val primaryColor = MaterialTheme.colorScheme.primary
    val outlineColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f)

    val latestImages by rememberUpdatedState(images)
    val latestActiveGestureId by rememberUpdatedState(activeGestureImageId)
    val latestPreviewRect by rememberUpdatedState(previewImageRect)
    val latestPanX by rememberUpdatedState(panX)
    val latestPanY by rememberUpdatedState(panY)
    val latestZoom by rememberUpdatedState(zoom)
    val latestOnSelectImage by rememberUpdatedState(onSelectImage)
    val latestOnPan by rememberUpdatedState(onPan)
    val latestOnPreview by rememberUpdatedState(onGesturePreview)
    val latestOnCommit by rememberUpdatedState(onCommitTransform)

    fun currentRectFor(node: CanvasImageNodeDto): ImageWorldRect =
        if (node.imageId == latestActiveGestureId && latestPreviewRect != null) {
            latestPreviewRect!!
        } else {
            ImageWorldRect(node.x, node.y, node.width, node.height)
        }

    Box(modifier = Modifier.fillMaxSize()) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val borderCorner = CornerRadius(4.dp.toPx(), 4.dp.toPx())
            images.forEach { node ->
                val rect = if (node.imageId == activeGestureImageId && previewImageRect != null) {
                    previewImageRect
                } else {
                    ImageWorldRect(node.x, node.y, node.width, node.height)
                }
                val leftPx = rect.x * zoom + panX
                val topPx = rect.y * zoom + panY
                val rightPx = (rect.x + rect.w) * zoom + panX
                val bottomPx = (rect.y + rect.h) * zoom + panY
                val isSelected = selectedImageId == node.imageId
                drawRoundRect(
                    color = if (isSelected) primaryColor else outlineColor,
                    topLeft = Offset(leftPx, topPx),
                    size = Size(
                        (rightPx - leftPx).coerceAtLeast(16f),
                        (bottomPx - topPx).coerceAtLeast(16f),
                    ),
                    cornerRadius = borderCorner,
                    style = Stroke(width = if (isSelected) 2.dp.toPx() else 1.dp.toPx()),
                )
            }
        }

        Box(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(Unit) {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        down.consume()
                        val px = latestPanX
                        val py = latestPanY
                        val z = latestZoom.coerceAtLeast(0.1f)
                        val hitNode = latestImages.asReversed().firstOrNull { node ->
                            val r = currentRectFor(node)
                            val l = r.x * z + px
                            val t = r.y * z + py
                            val ri = (r.x + r.w) * z + px
                            val bo = (r.y + r.h) * z + py
                            down.position.x in l..ri && down.position.y in t..bo
                        }
                        if (hitNode != null) {
                            latestOnSelectImage(hitNode.imageId)
                            val startRect = currentRectFor(hitNode)
                            var curRect = startRect
                            var dragging = false
                            var totalDelta = Offset.Zero
                            val slop = viewConfiguration.touchSlop
                            while (true) {
                                val event = awaitPointerEvent()
                                val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                if (!change.pressed) {
                                    if (dragging) {
                                        latestOnCommit(hitNode.imageId, curRect)
                                    }
                                    break
                                }
                                val delta = change.position - change.previousPosition
                                totalDelta += delta
                                if (!dragging && totalDelta.getDistance() > slop) {
                                    dragging = true
                                }
                                if (dragging) {
                                    val curZ = latestZoom.coerceAtLeast(0.1f)
                                    curRect = startRect.copy(
                                        x = startRect.x + totalDelta.x / curZ,
                                        y = startRect.y + totalDelta.y / curZ,
                                    )
                                    latestOnPreview(hitNode.imageId, curRect)
                                    change.consume()
                                }
                            }
                        } else {
                            var dragging = false
                            var totalDelta = Offset.Zero
                            val slop = viewConfiguration.touchSlop
                            while (true) {
                                val event = awaitPointerEvent()
                                val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                if (!change.pressed) {
                                    if (!dragging) {
                                        latestOnSelectImage(null)
                                    }
                                    break
                                }
                                val delta = change.position - change.previousPosition
                                totalDelta += delta
                                if (!dragging && totalDelta.getDistance() > slop) {
                                    dragging = true
                                }
                                if (dragging) {
                                    latestOnPan(delta.x, delta.y)
                                    change.consume()
                                }
                            }
                        }
                    }
                },
        )

        val selectedNode = images.firstOrNull { it.imageId == selectedImageId }
        if (selectedNode != null) {
            val rect = if (selectedNode.imageId == activeGestureImageId && previewImageRect != null) {
                previewImageRect
            } else {
                ImageWorldRect(selectedNode.x, selectedNode.y, selectedNode.width, selectedNode.height)
            }
            val leftPx = rect.x * zoom + panX
            val topPx = rect.y * zoom + panY
            val rightPx = (rect.x + rect.w) * zoom + panX
            val bottomPx = (rect.y + rect.h) * zoom + panY

            val corners = listOf(
                ResizeCorner.TopLeft to Offset(leftPx, topPx),
                ResizeCorner.TopRight to Offset(rightPx, topPx),
                ResizeCorner.BottomLeft to Offset(leftPx, bottomPx),
                ResizeCorner.BottomRight to Offset(rightPx, bottomPx),
            )
            val handleHitPx = with(density) { 28.dp.toPx() }
            val latestSel by rememberUpdatedState(selectedNode)

            corners.forEach { (corner, centerPx) ->
                Box(
                    modifier = Modifier
                        .offset {
                            IntOffset(
                                (centerPx.x - handleHitPx * 0.5f).roundToInt(),
                                (centerPx.y - handleHitPx * 0.5f).roundToInt(),
                            )
                        }
                        .size(28.dp)
                        .pointerInput(selectedNode.imageId, corner) {
                            awaitEachGesture {
                                val down = awaitFirstDown(requireUnconsumed = false)
                                down.consume()
                                val startRect = ImageWorldRect(latestSel.x, latestSel.y, latestSel.width, latestSel.height)
                                val ratio = (startRect.w / startRect.h.coerceAtLeast(1f)).coerceIn(0.05f, 20f)
                                val anchorX = when (corner) {
                                    ResizeCorner.TopLeft, ResizeCorner.BottomLeft -> startRect.x + startRect.w
                                    ResizeCorner.TopRight, ResizeCorner.BottomRight -> startRect.x
                                }
                                val anchorY = when (corner) {
                                    ResizeCorner.TopLeft, ResizeCorner.TopRight -> startRect.y + startRect.h
                                    ResizeCorner.BottomLeft, ResizeCorner.BottomRight -> startRect.y
                                }
                                var curRect = startRect
                                var totalDelta = Offset.Zero
                                while (true) {
                                    val event = awaitPointerEvent()
                                    val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                    if (!change.pressed) {
                                        latestOnCommit(latestSel.imageId, curRect)
                                        break
                                    }
                                    val delta = change.position - change.previousPosition
                                    totalDelta += delta
                                    change.consume()

                                    val z = latestZoom.coerceAtLeast(0.1f)
                                    val rawW = when (corner) {
                                        ResizeCorner.TopRight, ResizeCorner.BottomRight -> startRect.w + totalDelta.x / z
                                        ResizeCorner.TopLeft, ResizeCorner.BottomLeft -> startRect.w - totalDelta.x / z
                                    }
                                    val rawH = when (corner) {
                                        ResizeCorner.BottomLeft, ResizeCorner.BottomRight -> startRect.h + totalDelta.y / z
                                        ResizeCorner.TopLeft, ResizeCorner.TopRight -> startRect.h - totalDelta.y / z
                                    }
                                    val scaleW = rawW / startRect.w.coerceAtLeast(1f)
                                    val scaleH = rawH / startRect.h.coerceAtLeast(1f)
                                    val chosenScale = if (abs(scaleW - 1f) >= abs(scaleH - 1f)) scaleW else scaleH
                                    val minScale = maxOf(64f / startRect.w, 64f / startRect.h)
                                    val maxScale = minOf(4096f / startRect.w, 4096f / startRect.h)
                                    val clampedScale = chosenScale.coerceIn(minScale, maxOf(minScale, maxScale))
                                    val newW = (startRect.w * clampedScale).coerceAtLeast(64f)
                                    val newH = (newW / ratio).coerceAtLeast(64f)
                                    val newX = when (corner) {
                                        ResizeCorner.TopRight, ResizeCorner.BottomRight -> anchorX
                                        ResizeCorner.TopLeft, ResizeCorner.BottomLeft -> anchorX - newW
                                    }
                                    val newY = when (corner) {
                                        ResizeCorner.BottomLeft, ResizeCorner.BottomRight -> anchorY
                                        ResizeCorner.TopLeft, ResizeCorner.TopRight -> anchorY - newH
                                    }
                                    curRect = ImageWorldRect(newX, newY, newW, newH)
                                    latestOnPreview(latestSel.imageId, curRect)
                                }
                            }
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Box(
                        modifier = Modifier
                            .size(12.dp)
                            .clip(CircleShape)
                            .background(Color.White)
                            .border(2.dp, MaterialTheme.colorScheme.primary, CircleShape),
                    )
                }
            }

            val deleteSizePx = with(density) { 32.dp.toPx() }
            val vpW = viewportSize.width.toFloat().coerceAtLeast(400f)
            val vpH = viewportSize.height.toFloat().coerceAtLeast(400f)
            val placeBelow = topPx < 84f && bottomPx + deleteSizePx + 12f < vpH
            val rawDelX = rightPx - deleteSizePx
            val rawDelY = if (placeBelow) bottomPx + 8f else topPx - deleteSizePx - 8f
            val delX = rawDelX.coerceIn(12f, (vpW - deleteSizePx - 12f).coerceAtLeast(12f)).roundToInt()
            val delY = rawDelY.coerceIn(72f, (vpH - deleteSizePx - 16f).coerceAtLeast(72f)).roundToInt()
            Surface(
                onClick = { onDeleteImage(selectedNode) },
                modifier = Modifier
                    .offset { IntOffset(delX, delY) }
                    .size(32.dp),
                shape = CircleShape,
                color = MaterialTheme.colorScheme.errorContainer,
                shadowElevation = 3.dp,
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.Rounded.Delete,
                        contentDescription = deleteImageDesc,
                        tint = MaterialTheme.colorScheme.onErrorContainer,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun ToolToggleIcon(
    selected: Boolean,
    onClick: () -> Unit,
    icon: ImageVector,
    description: String,
) {
    FilledIconToggleButton(
        checked = selected,
        onCheckedChange = { onClick() },
        modifier = Modifier.size(34.dp),
    ) {
        Icon(icon, contentDescription = description, modifier = Modifier.size(17.dp))
    }
}

@Composable
private fun HaloPenButton(
    label: String,
    energy: SaltEnergyPair,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val colors = SaltTheme.colors
    SaltCompactSurface(
        onClick = onClick,
        modifier = Modifier.height(34.dp),
        shape = SaltContours.Pill,
        color = if (selected) energy.soft else colors.surfaceSection,
        contentColor = if (selected) energy.onSoft else MaterialTheme.colorScheme.onSurface,
        border = BorderStroke(
            width = if (selected) 1.5.dp else 1.dp,
            color = if (selected) energy.border else colors.cardBorderSubtle,
        ),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            SaltLuminousOrb(energy.core, energy.luminous, pulsing = false, size = 10.dp)
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            )
        }
    }
}
