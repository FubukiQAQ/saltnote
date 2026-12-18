package com.saltnote.ui.screens

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Redo
import androidx.compose.material.icons.automirrored.rounded.Undo
import androidx.compose.material.icons.rounded.BorderClear
import androidx.compose.material.icons.rounded.CropFree
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.PanTool
import androidx.compose.material.icons.automirrored.rounded.StickyNote2
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.saltnote.bridge.AnchorKindDto
import com.saltnote.bridge.PdfAnchorInput
import com.saltnote.bridge.PdfAnnotationKindDto
import com.saltnote.bridge.PdfAnnotationRecordDto
import com.saltnote.bridge.StrokeSample
import com.saltnote.ui.components.PageTransform
import com.saltnote.ui.components.PdfPageViewport
import com.saltnote.ui.components.StrokeGeometry
import com.saltnote.ui.components.StudyInkSurface
import com.saltnote.ui.components.StudyInkTool
import com.saltnote.ui.components.alignedRegion
import com.saltnote.ui.components.includes
import com.saltnote.ui.components.matchesBitmap
import com.saltnote.ui.i18n.SaltV08BetaStrings
import com.saltnote.ui.platform.copyTextToClipboard
import com.saltnote.ui.state.*
import com.saltnote.ui.theme.SaltContours
import com.saltnote.ui.theme.SaltTheme
import com.saltnote.ui.theme.saltTabularNums
import kotlin.math.roundToInt

private fun PdfAnnotationKindDto.label(labels: SaltV08BetaStrings) = when (this) {
    PdfAnnotationKindDto.ParagraphHighlight -> labels.highlightParagraph
    PdfAnnotationKindDto.RegionBox -> labels.regionTool
    PdfAnnotationKindDto.StickyNote -> labels.stickyTool
}

internal data class PdfNoteEditor(
    val anchor: PdfAnchorInput,
    val record: PdfAnnotationRecordDto? = null,
)

@Composable
internal fun ReaderAnnotationDock(
    state: PdfReaderState,
    labels: SaltV08BetaStrings,
    onSticky: () -> Unit,
    onText: () -> Unit,
) {
    val edits = state.edits
    val canMark = edits.overlay != null && edits.canInteract && !edits.isInking
    val aligned = state.pageGeometry?.matchesBitmap(state.renderedPage?.bitmap) == true
    Surface(color = SaltTheme.colors.floatingChromeBg) {
        Column(Modifier.fillMaxWidth().testTag("pdf-annotation-dock")) {
            HorizontalDivider(color = SaltTheme.colors.hairlineDivider)
            Row(Modifier.align(Alignment.CenterHorizontally).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.Center) {
                DockButton(Icons.Rounded.PanTool, labels.browseTool, edits.tool == PdfTool.Browse, canMark) { edits.selectTool(PdfTool.Browse) }
                DockButton(Icons.Rounded.Edit, labels.penTool, edits.tool == PdfTool.Pen, canMark && aligned) {
                    state.showPanel(null)
                    state.ensureInkVisible()
                    edits.selectTool(PdfTool.Pen)
                }
                DockButton(Icons.Rounded.CropFree, labels.regionTool, edits.tool == PdfTool.Region, canMark && aligned) {
                    state.showPanel(null)
                    edits.selectTool(PdfTool.Region)
                }
                DockButton(Icons.AutoMirrored.Rounded.StickyNote2, labels.stickyTool, edits.tool == PdfTool.Sticky, canMark) {
                    edits.selectTool(PdfTool.Sticky)
                }
                DockButton(Icons.Rounded.BorderClear, labels.eraserTool, edits.tool == PdfTool.Eraser, canMark && aligned) {
                    state.showPanel(null)
                    state.ensureInkVisible()
                    edits.selectTool(PdfTool.Eraser)
                }
                DockButton(Icons.AutoMirrored.Rounded.Undo, labels.undo, false, edits.canUndo, edits::undo)
                DockButton(Icons.Rounded.Description, labels.text, state.panel == ReaderPanel.Text, state.canPosition, onText)
            }
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(edits::redo, enabled = edits.canRedo) { Icon(Icons.AutoMirrored.Rounded.Redo, labels.redo) }
                val statusModifier = Modifier.testTag("pdf-ink-status").semantics { liveRegion = LiveRegionMode.Polite }
                when (edits.saveStatus) {
                    InkSaveStatus.Saving -> Text(labels.saving, statusModifier)
                    InkSaveStatus.Saved -> Text(labels.saved, statusModifier)
                    InkSaveStatus.Retry -> TextButton(edits::retry, statusModifier.heightIn(min = 48.dp)) { Text(labels.retry) }
                }
                if (edits.tool in listOf(PdfTool.Pen, PdfTool.Region, PdfTool.Sticky)) {
                    ColorControl(edits.color, { if (!edits.isInking) edits.color = it }, labels, !edits.isInking)
                }
                if (edits.tool == PdfTool.Pen || edits.tool == PdfTool.Region) {
                    var showWidth by remember { mutableStateOf(false) }
                    Box {
                        TextButton({ showWidth = true }, Modifier.heightIn(min = 48.dp), enabled = !edits.isInking) {
                            Text("${labels.annotationWidth} · ${edits.width.toInt()}", style = MaterialTheme.typography.labelMedium.saltTabularNums())
                        }
                        DropdownMenu(showWidth, { showWidth = false }) {
                            for (width in listOf(2f, 5f, 9f, 14f)) {
                                DropdownMenuItem(
                                    text = { Text(width.toInt().toString()) },
                                    onClick = { edits.width = width; showWidth = false },
                                    modifier = Modifier.heightIn(min = 48.dp).semantics { selected = width == edits.width },
                                )
                            }
                        }
                    }
                }
                if (edits.tool == PdfTool.Sticky) {
                    TextButton(onSticky, Modifier.heightIn(min = 48.dp), enabled = canMark) { Text(labels.addSticky) }
                }
            }
        }
    }
}

@Composable
private fun DockButton(icon: ImageVector, label: String, selected: Boolean, enabled: Boolean, onClick: () -> Unit) {
    val colors = SaltTheme.colors.energyEmerald
    IconButton(
        onClick,
        Modifier.size(48.dp).semantics { this.selected = selected },
        enabled = enabled,
        colors = IconButtonDefaults.iconButtonColors(
            containerColor = if (selected) colors.soft else Color.Transparent,
            contentColor = if (selected) colors.onSoft else MaterialTheme.colorScheme.onSurfaceVariant,
        ),
    ) { Icon(icon, label) }
}

@Composable
private fun ColorControl(value: Long, onColor: (Long) -> Unit, labels: SaltV08BetaStrings, enabled: Boolean = true) {
    var open by remember { mutableStateOf(false) }
    val options = listOf(
        0xFF006B58L to labels.colorTeal, 0xFF2256A2L to labels.colorBlue,
        0xFFA22C59L to labels.colorRose, 0xFFA25A00L to labels.colorAmber,
    )
    val name = options.firstOrNull { it.first == value }?.second
    Box {
        TextButton({ open = true }, Modifier.heightIn(min = 48.dp), enabled = enabled) {
            Box(Modifier.size(12.dp).background(Color(value), SaltContours.Pill))
            Spacer(Modifier.width(6.dp))
            Text(labels.annotationColor, Modifier.semantics { if (name != null) contentDescription = name })
        }
        DropdownMenu(open, { open = false }) {
            for ((color, label) in options) {
                DropdownMenuItem(
                    text = { Text(label) },
                    leadingIcon = { Box(Modifier.size(16.dp).background(Color(color), SaltContours.Pill)) },
                    onClick = { onColor(color); open = false },
                    modifier = Modifier.heightIn(min = 48.dp).semantics { selected = color == value },
                )
            }
        }
    }
}

@Composable
internal fun ReaderAnnotatedViewport(
    state: PdfReaderState,
    labels: SaltV08BetaStrings,
    stylusOnlyMode: Boolean,
    onSticky: () -> Unit,
) {
    val edits = state.edits
    val bitmap = state.renderedPage?.bitmap
    val geometry = state.pageGeometry
    val aligned = geometry?.matchesBitmap(bitmap) == true
    val canDraw = aligned && edits.overlay != null
    val currentTool = edits.tool
    val density = LocalDensity.current
    var viewportSize by remember { mutableStateOf(IntSize.Zero) }
    var initialSourceFocused by remember(state) { mutableStateOf(false) }
    val initialRegion = if (aligned && state.sourcePage == state.pageIndex) {
        alignedRegion(state.sourceDetail, geometry, state.sourceFallback)
    } else null
    val sourceMisaligned = state.sourcePage == state.pageIndex && state.sourceDetail?.kind == AnchorKindDto.Region &&
        (state.sourceFallback != null || bitmap != null && geometry != null && initialRegion == null)

    Box(Modifier.fillMaxSize()) {
        PdfPageViewport(
            bitmap, state.viewport,
            labels.pageOf.replace("{page}", (state.pageIndex + 1).toString()).replace("{total}", state.pageCount.toString()),
            modifier = Modifier.fillMaxSize().padding(8.dp).onSizeChanged { viewportSize = it },
            aspectRatio = geometry?.aspectRatio?.takeIf { aligned || bitmap == null },
            onBaseWidth = state::setBaseWidth,
            onViewportChange = state::updateViewport,
            onPageSwipe = state::flipPage,
            browseGestures = currentTool == PdfTool.Browse || currentTool == PdfTool.Sticky || !canDraw,
        ) { transform ->
            if (bitmap != null && transform.scale > 0f) {
                LaunchedEffect(initialRegion, viewportSize) {
                    if (!initialSourceFocused && initialRegion != null) {
                        initialSourceFocused = true
                        val target = transform.zoomTo(initialRegion, viewportSize, state.viewport)
                        state.updateViewport(target.zoom, target.centerX, target.centerY)
                    }
                }
                LaunchedEffect(state.regionFocusSequence) {
                    val targetRect = if (aligned) alignedRegion(state.regionFocus?.anchorDetail, geometry) else null
                    if (targetRect != null) {
                        val target = transform.zoomTo(targetRect, viewportSize, state.viewport)
                        state.updateViewport(target.zoom, target.centerX, target.centerY)
                    }
                }
                val regionMarks = if (aligned) edits.annotations.mapNotNull { record ->
                    if (record.kind != PdfAnnotationKindDto.RegionBox) null
                    else alignedRegion(record.anchorDetail, geometry)?.let { record to transform.toViewport(it) }
                } else emptyList()
                Canvas(Modifier.fillMaxSize()) {
                    regionMarks.forEach { (record, box) ->
                        val color = Color(record.colorArgb)
                        drawRect(color.copy(alpha = 0.16f), box.topLeft, box.size)
                        drawRect(color.copy(alpha = 0.85f), box.topLeft, box.size, style = Stroke(2.dp.toPx()))
                    }
                    initialRegion?.let {
                        val box = transform.toViewport(it)
                        val color = Color(0xFF006B58)
                        drawRect(color.copy(alpha = 0.14f), box.topLeft, box.size)
                        drawRect(color, box.topLeft, box.size, style = Stroke(2.dp.toPx()))
                    }
                }

                if (canDraw && (state.showInkLayer || currentTool == PdfTool.Pen || currentTool == PdfTool.Eraser)) {
                    val storedStrokes = if (state.showInkLayer) edits.visibleInk else emptyList()
                    val renderStrokes = remember(storedStrokes, geometry.coordVersion) {
                        storedStrokes.filter { it.coordVersion == geometry.coordVersion }.map { stroke ->
                            StrokeGeometry.buildOptimisticRenderStroke(stroke.strokeId, stroke.brushKind, stroke.colorArgb, stroke.baseWidth,
                                stroke.points.map { StrokeSample(it.x, it.y, it.pressure, it.dtMs) })
                        }
                    }
                    val inkTool = when (currentTool) {
                        PdfTool.Pen -> StudyInkTool.Pen
                        PdfTool.Eraser -> StudyInkTool.Eraser
                        else -> null
                    }
                    key(state.pageIndex) {
                        StudyInkSurface(
                            transform, renderStrokes, Modifier.fillMaxSize().testTag("pdf-study-ink"),
                            inkTool?.takeIf { edits.canInteract || edits.isInking },
                            Color(edits.color), edits.width, stylusOnlyMode,
                            onPanZoom = { dx, dy, factor, x, y ->
                                if (!edits.isInking) {
                                    val target = transform.move(viewportSize, state.viewport, Offset(dx, dy), factor, Offset(x, y))
                                    state.updateViewport(target.zoom, target.centerX, target.centerY)
                                }
                            },
                            onStrokeCompleted = { edits.addInk(it, geometry) },
                            onEraserMove = { edits.hitEraser(it, with(density) { 12.dp.toPx() } / transform.scale) },
                            onInkingChanged = edits::beginOrEndGesture,
                        )
                    }
                }

                if (currentTool == PdfTool.Sticky && edits.canInteract) {
                    val onPageTap by rememberUpdatedState<(Offset) -> Unit> { at ->
                        if (Rect(Offset.Zero, transform.logicalSize).includes(transform.toPage(at))) {
                            val record = regionMarks.lastOrNull { (_, box) -> box.contains(at) }?.first
                            if (record == null) edits.selection = null
                            else edits.selectAnnotation(record, null)
                            onSticky()
                        }
                    }
                    Box(Modifier.fillMaxSize().pointerInput(state.pageIndex) { detectTapGestures(onTap = { onPageTap(it) }) })
                }
                if (currentTool == PdfTool.Browse) regionMarks.forEach { (record, rect) ->
                    val half = with(density) { 24.dp.toPx() }
                    val width = maxOf(rect.width, half * 2)
                    val height = maxOf(rect.height, half * 2)
                    Box(
                        Modifier.offset { IntOffset((rect.center.x - width / 2).roundToInt(), (rect.center.y - height / 2).roundToInt()) }
                            .size(with(density) { width.toDp() }, with(density) { height.toDp() })
                            .testTag("pdf-region-${record.annotationId}")
                            .semantics { contentDescription = labels.regionTool }
                            .clickable(role = Role.Button) { state.openAnnotation(record) },
                    )
                }
                if (currentTool == PdfTool.Browse || currentTool == PdfTool.Sticky) {
                    Column(Modifier.offset {
                        IntOffset(transform.origin.x.coerceAtLeast(0f).roundToInt(), transform.origin.y.coerceAtLeast(0f).roundToInt())
                    }) {
                        val pageNotes = edits.annotations.filter {
                            it.kind == PdfAnnotationKindDto.StickyNote && it.anchorDetail?.kind != AnchorKindDto.Region
                        }
                        if (pageNotes.isNotEmpty()) {
                            StickyBadge(pageNotes.first(), labels, pageNotes.size) {
                                if (pageNotes.size == 1) state.openAnnotation(pageNotes.first()) else state.showPanel(ReaderPanel.Annotations)
                            }
                        }
                        if (currentTool == PdfTool.Sticky && edits.selection == null) {
                            TextButton(onSticky, Modifier.heightIn(min = 48.dp), enabled = edits.canInteract) { Text(labels.addSticky) }
                        }
                    }
                    if (aligned) edits.annotations.filter { it.kind == PdfAnnotationKindDto.StickyNote }.forEach { record ->
                        alignedRegion(record.anchorDetail, geometry)?.let { rect ->
                            val position = transform.toViewport(rect).topLeft
                            StickyBadge(record, labels, 1, Modifier.offset { IntOffset(position.x.roundToInt(), position.y.roundToInt()) }) {
                                state.openAnnotation(record)
                            }
                        }
                    }
                }

                if (currentTool == PdfTool.Region && canDraw && edits.canInteract) {
                    RegionGesture(transform, Color(edits.color), edits.width) { rect ->
                        edits.selectTool(PdfTool.Browse)
                        edits.createAnnotation(PdfAnchorInput.Region(state.pageIndex, rect, geometry), PdfAnnotationKindDto.RegionBox, edits.color)
                    }
                }
            }
        }
        val count = edits.overlay?.highlightCount ?: state.pageText?.highlightCount ?: 0
        if (count > 0) {
            Surface(
                onClick = { state.showPanel(ReaderPanel.Text) },
                modifier = Modifier.align(Alignment.TopEnd).padding(12.dp).heightIn(min = 48.dp).testTag("pdf-highlight-count"),
                shape = SaltContours.Pill,
                color = SaltTheme.colors.energyEmerald.soft,
                contentColor = SaltTheme.colors.energyEmerald.onSoft,
            ) {
                Box(Modifier.padding(horizontal = 12.dp), contentAlignment = Alignment.Center) {
                    Text(labels.highlightCount.replace("{count}", count.toString()), style = MaterialTheme.typography.labelMedium.saltTabularNums())
                }
            }
        }
        if (sourceMisaligned) {
            Column(Modifier.align(Alignment.BottomCenter).background(SaltTheme.colors.floatingChromeBg, SaltContours.Chip).padding(10.dp)) {
                Text(labels.anchorFallback)
                state.sourceExcerpt?.let { Text(it, maxLines = 3, overflow = TextOverflow.Ellipsis) }
                state.sourceNote?.let { Text(it, maxLines = 3, overflow = TextOverflow.Ellipsis) }
            }
        }
    }
}

@Composable
private fun StickyBadge(
    record: PdfAnnotationRecordDto, labels: SaltV08BetaStrings, count: Int,
    modifier: Modifier = Modifier, onClick: () -> Unit,
) {
    IconButton(onClick, modifier.size(48.dp).testTag("pdf-sticky-${record.annotationId}")) {
        Surface(color = SaltTheme.colors.surfaceSection, shape = SaltContours.Badge) {
            Row(Modifier.padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.AutoMirrored.Rounded.StickyNote2, labels.stickyTool, Modifier.size(18.dp), tint = Color(record.colorArgb))
                if (count > 1) Text(count.toString(), style = MaterialTheme.typography.labelSmall.saltTabularNums())
            }
        }
    }
}

@Composable
private fun RegionGesture(
    transform: PageTransform,
    color: Color,
    width: Float,
    onRegion: (com.saltnote.bridge.NormalizedRectDto) -> Unit,
) {
    var preview by remember { mutableStateOf<Rect?>(null) }
    val onCommit by rememberUpdatedState(onRegion)
    Canvas(Modifier.fillMaxSize().testTag("pdf-region-input").pointerInput(transform) {
        awaitEachGesture {
            val down = awaitFirstDown()
            if (!Rect(Offset.Zero, transform.logicalSize).includes(transform.toPage(down.position))) return@awaitEachGesture
            down.consume()
            var rect: com.saltnote.bridge.NormalizedRectDto? = null
            try {
                do {
                    val event = awaitPointerEvent()
                    val change = event.changes.firstOrNull { it.id == down.id } ?: break
                    if (change.isConsumed) {
                        rect = null
                        break
                    }
                    rect = transform.normalizedRect(down.position, change.position)
                    preview = rect?.let(transform::toViewport)
                    change.consume()
                } while (change.pressed)
                rect?.let(onCommit)
            } finally {
                preview = null
            }
        }
    }) {
        preview?.let { box ->
            drawRect(color.copy(alpha = 0.17f), box.topLeft, box.size)
            drawRect(color, box.topLeft, box.size, style = Stroke((width * transform.scale).coerceAtLeast(1f)))
        }
    }
}

@Composable
internal fun ReaderSelectionActions(
    state: PdfReaderState, labels: SaltV08BetaStrings,
    onNote: (PdfNoteEditor) -> Unit,
) {
    val edits = state.edits
    val selection = edits.selection ?: return
    val record = edits.annotations.firstOrNull { it.annotationId == selection.annotationId }
    val enabled = edits.overlay != null && edits.canInteract && !edits.isInking
    Column(Modifier.fillMaxWidth().background(SaltTheme.colors.surfaceSection).testTag("pdf-selection-actions")) {
        if (record != null) {
            val description = record.noteText.ifBlank { record.excerpt }
            if (description.isNotBlank()) Text(description, Modifier.padding(horizontal = 12.dp),
                maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall)
            val detail = record.anchorDetail
            if (detail?.kind == AnchorKindDto.Region &&
                (alignedRegion(detail, state.pageGeometry) == null ||
                    state.pageGeometry?.matchesBitmap(state.renderedPage?.bitmap) != true)
            ) Text(labels.anchorFallback, Modifier.padding(horizontal = 12.dp), style = MaterialTheme.typography.bodySmall)
        }
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 6.dp)) {
            if (selection.anchor is PdfAnchorInput.Paragraph) {
                TextButton({
                    edits.createAnnotation(selection.anchor, PdfAnnotationKindDto.ParagraphHighlight, edits.color)
                }, Modifier.heightIn(min = 48.dp), enabled = enabled) { Text(labels.highlightParagraph) }
            }
            TextButton({ edits.copyCitation(selection, ::copyTextToClipboard) }, Modifier.heightIn(min = 48.dp), enabled = enabled) {
                Text(labels.copyCitation)
            }
            TextButton({
                val page = labels.pageLabel.replace("{page}", (state.pageIndex + 1).toString())
                edits.startDraft(StudyDraftKind.Excerpt, selection, "${labels.excerptTitle} · $page", selection.excerpt)
            }, Modifier.heightIn(min = 48.dp), enabled = enabled) { Text(labels.saveExcerpt) }
            TextButton({
                edits.startDraft(StudyDraftKind.Flashcard, selection, "", selection.excerpt)
            }, Modifier.heightIn(min = 48.dp), enabled = enabled) { Text(labels.createFlashcard) }
            TextButton({ onNote(PdfNoteEditor(selection.anchor)) }, Modifier.heightIn(min = 48.dp), enabled = enabled) {
                Text(labels.addSticky)
            }
            if (record != null) {
                TextButton({
                    state.links.filterByAnchor(record.refId)
                    state.showPanel(ReaderPanel.Related)
                }, Modifier.heightIn(min = 48.dp), enabled = enabled) {
                    Text(labels.filterByAnchor)
                }
                TextButton({ onNote(PdfNoteEditor(selection.anchor, record)) }, Modifier.heightIn(min = 48.dp), enabled = enabled) {
                    Text(labels.editAnnotation)
                }
                TextButton({ edits.deleteAnnotation(record) }, Modifier.heightIn(min = 48.dp), enabled = enabled) {
                    Text(labels.deleteAnnotation)
                }
            }
            TextButton({ edits.selection = null }, Modifier.heightIn(min = 48.dp)) { Text(labels.close) }
        }
    }
}

@Composable
internal fun ReaderAnnotationsPanel(state: PdfReaderState, labels: SaltV08BetaStrings) {
    LazyColumn(Modifier.fillMaxSize().testTag("pdf-annotations-panel").padding(12.dp)) {
        item { Text(labels.annotations, style = MaterialTheme.typography.titleSmall) }
        if (state.edits.annotations.isEmpty() && !state.edits.overlayFailed) item { Text(labels.noAnnotations) }
        items(state.edits.annotations, key = { it.annotationId }) { record ->
            Column(
                Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("pdf-annotation-${record.annotationId}")
                    .clickable(role = Role.Button) { state.openAnnotation(record) }.padding(vertical = 8.dp),
            ) {
                Text(record.kind.label(labels), style = MaterialTheme.typography.labelLarge)
                val summary = record.noteText.ifBlank { record.excerpt }
                if (summary.isNotBlank()) Text(summary, maxLines = 3, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

private fun String.fitsStudyField(limit: Int, multiline: Boolean = true): Boolean =
    utf16ToScalar(length) <= limit &&
        none { it.isISOControl() && !(multiline && it in "\n\r\t") }

@Composable
private fun StudyFieldError(labels: SaltV08BetaStrings, limit: Int) {
    Text(labels.studyTextInvalid.replace("{count}", limit.toString()))
}

@Composable
internal fun ReaderNoteDialog(state: PdfReaderState, editor: PdfNoteEditor, labels: SaltV08BetaStrings, close: () -> Unit) {
    var note by remember(editor) { mutableStateOf(editor.record?.noteText.orEmpty()) }
    var color by remember(editor) { mutableStateOf(editor.record?.colorArgb ?: state.edits.color) }
    val valid = note.fitsStudyField(8_000)
    AlertDialog(
        onDismissRequest = close,
        modifier = Modifier.testTag("pdf-note-dialog"),
        title = { Text(if (editor.record == null) labels.addSticky else labels.editAnnotation) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(note, { note = it }, Modifier.fillMaxWidth().testTag("pdf-note-input"),
                    label = { Text(labels.annotationNote) }, minLines = 3, isError = !valid,
                    supportingText = if (valid) null else { { StudyFieldError(labels, 8_000) } })
                ColorControl(color, { color = it }, labels)
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    val record = editor.record
                    if (record == null) state.edits.createAnnotation(editor.anchor, PdfAnnotationKindDto.StickyNote, color, note.trim())
                    else state.edits.updateAnnotation(record, color, note.trim())
                    close()
                },
                modifier = Modifier.heightIn(min = 48.dp),
                enabled = valid && (note.isNotBlank() ||
                    editor.record?.kind?.let { it != PdfAnnotationKindDto.StickyNote } == true),
            ) { Text(labels.save) }
        },
        dismissButton = { TextButton(close, Modifier.heightIn(min = 48.dp)) { Text(labels.cancel) } },
        shape = SaltContours.Dialog,
    )
}

@Composable
internal fun ReaderStudyDraftDialog(state: PdfReaderState, draft: StudyDraft, labels: SaltV08BetaStrings, onRebind: () -> Unit) {
    val edits = state.edits
    val excerpt = draft.kind == StudyDraftKind.Excerpt
    val firstLimit = if (excerpt) 160 else 2_000
    val secondLimit = if (excerpt) 12_000 else 4_000
    val validFirst = draft.first.fitsStudyField(firstLimit, multiline = !excerpt)
    val validSecond = draft.second.fitsStudyField(secondLimit)
    AlertDialog(
        onDismissRequest = edits::closeDraft,
        title = { Text(if (excerpt) labels.saveExcerpt else labels.createFlashcard) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(labels.sourcePreview, style = MaterialTheme.typography.labelLarge)
                Text(labels.pageLabel.replace("{page}", (draft.pageIndex + 1).toString()))
                if (draft.selection.excerpt.isNotBlank()) {
                    Text(draft.selection.excerpt, maxLines = 4, overflow = TextOverflow.Ellipsis)
                }
                OutlinedTextField(draft.first, { edits.updateDraft(it, draft.second) }, Modifier.fillMaxWidth().testTag("pdf-draft-first"),
                    label = { Text(if (excerpt) labels.excerptTitle else labels.cardFront) }, enabled = !edits.sourceBusy, singleLine = excerpt,
                    isError = !validFirst, supportingText = if (validFirst) null else { { StudyFieldError(labels, firstLimit) } })
                OutlinedTextField(draft.second, { edits.updateDraft(draft.first, it) }, Modifier.fillMaxWidth().testTag("pdf-draft-second"),
                    label = { Text(if (excerpt) labels.excerptMarkdown else labels.cardBack) }, enabled = !edits.sourceBusy, minLines = 3,
                    isError = !validSecond, supportingText = if (validSecond) null else { { StudyFieldError(labels, secondLimit) } })
                (edits.sourceIssue ?: state.issue)?.let { ReaderStudySourceIssue(it, labels, onRebind, state.material.material.storageMode == "local_link") }
            }
        },
        confirmButton = {
            TextButton(edits::saveDraft, Modifier.heightIn(min = 48.dp),
                enabled = !edits.sourceBusy && state.canPosition && validFirst && validSecond &&
                    draft.first.isNotBlank() && (excerpt || draft.second.isNotBlank())) {
                Text(if (edits.sourceBusy) labels.saving else labels.save)
            }
        },
        dismissButton = { TextButton(edits::closeDraft, Modifier.heightIn(min = 48.dp), enabled = !edits.sourceBusy) { Text(labels.cancel) } },
        shape = SaltContours.Dialog,
    )
}

@Composable
internal fun ReaderStudySourceIssue(issue: ReaderIssue, labels: SaltV08BetaStrings, onRebind: () -> Unit, local: Boolean) {
    val recoverable = issue in listOf(ReaderIssue.VersionChanged, ReaderIssue.PermissionDenied, ReaderIssue.MissingFile)
    Column {
        Text(if (recoverable) issue.label(labels) else labels.saveFailed, color = MaterialTheme.colorScheme.error)
        if (recoverable) {
            Text(labels.sourceDraftRecovery)
            if (local) TextButton(onRebind, Modifier.heightIn(min = 48.dp)) { Text(labels.rebindOriginal) }
        }
    }
}

@Composable
internal fun ReaderPendingWritesDialog(state: PdfReaderState, labels: SaltV08BetaStrings) {
    AlertDialog(
        onDismissRequest = state.edits::stay,
        modifier = Modifier.testTag("pdf-pending-writes"),
        title = { Text(labels.pendingInk) },
        text = { Text(labels.pendingInkHint) },
        confirmButton = {
            TextButton(state.edits::retry, Modifier.heightIn(min = 48.dp)) { Text(labels.retry) }
        },
        dismissButton = {
            Row {
                TextButton(state.edits::discardAndContinue, Modifier.heightIn(min = 48.dp)) { Text(labels.discardChanges) }
                TextButton(state.edits::stay, Modifier.heightIn(min = 48.dp)) { Text(labels.stayHere) }
            }
        },
        shape = SaltContours.Dialog,
    )
}
