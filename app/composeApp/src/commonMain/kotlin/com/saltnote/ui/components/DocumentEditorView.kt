package com.saltnote.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.FormatListBulleted
import androidx.compose.material.icons.automirrored.rounded.Subject
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AutoFixOff
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.Create
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.DoNotTouch
import androidx.compose.material.icons.rounded.Draw
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.FormatBold
import androidx.compose.material.icons.rounded.FormatItalic
import androidx.compose.material.icons.rounded.FormatStrikethrough
import androidx.compose.material.icons.rounded.FullscreenExit
import androidx.compose.material.icons.rounded.Functions
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Preview
import androidx.compose.material.icons.rounded.Title
import androidx.compose.material.icons.rounded.ViewColumn
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledIconToggleButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.saltnote.bridge.MaterialItemViewDto
import com.saltnote.bridge.PageDocumentSnapshotDto
import com.saltnote.bridge.RenderStrokeDto
import com.saltnote.bridge.SaltNoteClient
import com.saltnote.bridge.StrokeSample
import com.saltnote.ui.i18n.LocalSaltStrings
import com.saltnote.ui.platform.PlatformBackHandler
import com.saltnote.ui.platform.PlatformInkSurface
import com.saltnote.ui.state.DocumentLayoutMode
import com.saltnote.ui.state.WindowTier
import com.saltnote.ui.state.resolveDocumentSplitLayout
import com.saltnote.ui.theme.ReadingFace
import com.saltnote.ui.theme.SaltContours
import com.saltnote.ui.theme.SaltTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal data class DocumentOutlineHeading(
    val level: Int,
    val text: String,
    val lineIndex: Int,
)

internal fun parseDocumentOutlineHeadings(markdown: String): List<DocumentOutlineHeading> {
    val result = mutableListOf<DocumentOutlineHeading>()
    var inCodeFence = false
    markdown.lines().forEachIndexed { idx, rawLine ->
        val trimmed = rawLine.trim()
        if (trimmed.startsWith("```")) {
            inCodeFence = !inCodeFence
            return@forEachIndexed
        }
        if (inCodeFence) return@forEachIndexed
        val match = Regex("^(#{1,3})\\s+(.+)$").find(trimmed)
        if (match != null) {
            val level = match.groupValues[1].length
            val title = match.groupValues[2].trim()
            if (title.isNotEmpty()) {
                result.add(DocumentOutlineHeading(level = level, text = title, lineIndex = idx))
            }
        }
    }
    return result
}

private sealed interface MarkdownSegment {
    data class TextBlock(val lines: List<String>) : MarkdownSegment
    data class InlineCanvasBlock(val canvasId: String, val heightDp: Int) : MarkdownSegment
}

private fun parseDocumentSegments(markdown: String): List<MarkdownSegment> {
    val result = mutableListOf<MarkdownSegment>()
    val lines = markdown.lines()
    val currentText = mutableListOf<String>()
    var i = 0
    while (i < lines.size) {
        val line = lines[i].trim()
        if (line.startsWith("```salt-canvas")) {
            if (currentText.isNotEmpty()) {
                result.add(MarkdownSegment.TextBlock(currentText.toList()))
                currentText.clear()
            }
            val blockLines = mutableListOf<String>()
            i++
            while (i < lines.size && !lines[i].trim().startsWith("```")) {
                blockLines.add(lines[i])
                i++
            }
            val rawJson = blockLines.joinToString("")
            val idMatch = Regex("\"canvas_id\"\\s*:\\s*\"([^\"]+)\"").find(rawJson)
            val hMatch = Regex("\"height\"\\s*:\\s*(\\d+)").find(rawJson)
            val cid = idMatch?.groupValues?.getOrNull(1) ?: "inline-default"
            val height = hMatch?.groupValues?.getOrNull(1)?.toIntOrNull()?.coerceIn(140, 480) ?: 240
            result.add(MarkdownSegment.InlineCanvasBlock(cid, height))
        } else {
            currentText.add(lines[i])
        }
        i++
    }
    if (currentText.isNotEmpty()) {
        result.add(MarkdownSegment.TextBlock(currentText.toList()))
    }
    return result
}

@Composable
fun DocumentEditorView(
    client: SaltNoteClient,
    pageId: String,
    markdown: String,
    syncVersion: Long,
    stylusOnlyMode: Boolean,
    onToggleStylusOnly: () -> Unit,
    onMarkdownChange: (String) -> Unit,
    onInsertInlineCanvas: () -> Unit,
    onTriggerTextHalo: (presetId: String, selectedText: String, anchorOffset: Int) -> Unit,
    onInlineStrokePersisted: () -> Unit,
    autoPairDelimiters: Boolean = true,
    documentSelection: TextRange? = null,
    onSelectionChanged: (TextRange) -> Unit = {},
    pageMaterials: List<MaterialItemViewDto> = emptyList(),
    onInsertMaterialLink: (MaterialItemViewDto) -> Unit = {},
    onOpenMaterialsTab: () -> Unit = {},
    documents: List<PageDocumentSnapshotDto> = emptyList(),
    activeDocId: String = "main",
    onSwitchDoc: (String) -> Unit = {},
    onCreateDoc: () -> Unit = {},
    onRenameDoc: (String, String) -> Unit = { _, _ -> },
    onDeleteDoc: (String) -> Unit = {},
    layoutMode: DocumentLayoutMode = DocumentLayoutMode.Split,
    onLayoutModeChange: (DocumentLayoutMode) -> Unit = {},
    splitRatio: Float = 0.5f,
    onSplitRatioChange: (Float) -> Unit = {},
    isLargeScreenMode: Boolean = false,
    onToggleLargeScreenMode: () -> Unit = {},
    isCompact: Boolean = false,
    pageTitle: String = "",
    windowTier: WindowTier = if (isCompact) WindowTier.Compact else WindowTier.Expanded,
    useMonoSource: Boolean = false,
    onToggleMonoSource: (Boolean) -> Unit = {},
    readingFace: ReadingFace = SaltTheme.readingFace,
    onSelectReadingFace: (ReadingFace) -> Unit = {},
    autoFocusNewDoc: Boolean = false,
    onAutoFocusConsumed: () -> Unit = {},
    externalJumpLine: Int? = null,
    onExternalJumpConsumed: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val strings = LocalSaltStrings.current
    val v4 = strings.v4Strings
    val colors = SaltTheme.colors
    val visibleDocs = remember(documents, activeDocId) {
        val activeOnly = documents.filter { !it.deleted }
        activeOnly.ifEmpty { listOf(PageDocumentSnapshotDto(docId = activeDocId, title = "")) }
    }
    var renamingDoc by remember { mutableStateOf<PageDocumentSnapshotDto?>(null) }
    var deletingDoc by remember { mutableStateOf<PageDocumentSnapshotDto?>(null) }
    var isEditorFocused by remember { mutableStateOf(false) }
    var narrowSplitEditMode by remember(pageId, activeDocId) {
        mutableStateOf(autoFocusNewDoc || layoutMode == DocumentLayoutMode.EditOnly)
    }
    val escapeFocusRequester = remember { FocusRequester() }
    val editorFocusRequester = remember(pageId, activeDocId) { FocusRequester() }
    var textFieldValue by remember(pageId, activeDocId) {
        val rawSel = documentSelection ?: TextRange.Zero
        val clamped = TextRange(
            rawSel.start.coerceIn(0, markdown.length),
            rawSel.end.coerceIn(0, markdown.length),
        )
        mutableStateOf(TextFieldValue(markdown, clamped))
    }

    PlatformBackHandler(enabled = isLargeScreenMode) {
        onToggleLargeScreenMode()
    }

    LaunchedEffect(markdown) {
        if (markdown != textFieldValue.text) {
            val rawSel = documentSelection ?: textFieldValue.selection
            val clampedSel = TextRange(
                rawSel.start.coerceIn(0, markdown.length),
                rawSel.end.coerceIn(0, markdown.length),
            )
            textFieldValue = TextFieldValue(markdown, clampedSel)
            onSelectionChanged(textFieldValue.selection)
        }
    }

    LaunchedEffect(documentSelection) {
        val rawSel = documentSelection ?: return@LaunchedEffect
        val clampedSel = TextRange(
            rawSel.start.coerceIn(0, textFieldValue.text.length),
            rawSel.end.coerceIn(0, textFieldValue.text.length),
        )
        if (clampedSel != textFieldValue.selection) {
            textFieldValue = textFieldValue.copy(selection = clampedSel, composition = null)
        }
    }

    fun updateEditorValue(value: TextFieldValue) {
        val textChanged = value.text != textFieldValue.text
        val selectionChanged = value.selection != textFieldValue.selection
        textFieldValue = value
        if (textChanged) onMarkdownChange(value.text)
        if (selectionChanged) onSelectionChanged(value.selection)
    }

    fun onEditorValueChange(value: TextFieldValue) {
        updateEditorValue(processAutoPairEdit(textFieldValue, value, autoPairDelimiters))
    }

    fun handleSelectLayout(next: DocumentLayoutMode) {
        narrowSplitEditMode = next != DocumentLayoutMode.PreviewOnly
        onLayoutModeChange(next)
    }

    // One-shot new study note intent: ensure editor is visible without clobbering user's Split preference.
    LaunchedEffect(pageId, autoFocusNewDoc) {
        if (autoFocusNewDoc) {
            narrowSplitEditMode = true
            if (layoutMode == DocumentLayoutMode.PreviewOnly) {
                onLayoutModeChange(DocumentLayoutMode.EditOnly)
            }
            val cursorPos = markdown.length
            updateEditorValue(TextFieldValue(markdown, TextRange(cursorPos)))
            onAutoFocusConsumed()
            withFrameNanos { }
            runCatching { editorFocusRequester.requestFocus() }
        }
    }

    val compactBottomInset = LocalSaltCompactBottomBarInset.current

    fun docDisplayTitle(doc: PageDocumentSnapshotDto): String =
        doc.title.ifBlank {
            if (doc.docId == "main") strings.defaultMainDocTitle else doc.docId
        }

    val activeDoc = visibleDocs.firstOrNull { it.docId == activeDocId } ?: visibleDocs.first()
    val outlineHeadings = remember(markdown) { parseDocumentOutlineHeadings(markdown) }
    val haloPayload = resolveDocumentTextHaloPayload(textFieldValue)

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .focusRequester(escapeFocusRequester)
            .focusable()
            .onPreviewKeyEvent { keyEvent ->
                if (isLargeScreenMode &&
                    keyEvent.type == KeyEventType.KeyDown &&
                    keyEvent.key == Key.Escape
                ) {
                    onToggleLargeScreenMode()
                    true
                } else {
                    false
                }
            },
    ) {
        val contentWidthDp = (maxWidth.value - if (isLargeScreenMode) 40f else if (isCompact) 16f else 32f)
            .coerceAtLeast(0f)
        val resolvedLayout = resolveDocumentSplitLayout(
            contentWidthDp = contentWidthDp,
            tier = windowTier,
            requested = layoutMode,
            savedRatio = splitRatio,
            isNewOrEditing = narrowSplitEditMode || isEditorFocused || autoFocusNewDoc,
        )
        val effectiveLayout = resolvedLayout.mode

        LaunchedEffect(isLargeScreenMode, effectiveLayout) {
            if (isLargeScreenMode && effectiveLayout == DocumentLayoutMode.PreviewOnly) {
                runCatching { escapeFocusRequester.requestFocus() }
            }
        }

        fun jumpToLineIndex(lineIndex: Int) {
            val text = textFieldValue.text
            var offset = 0
            var line = 0
            while (line < lineIndex && offset < text.length) {
                val nl = text.indexOf('\n', offset)
                if (nl < 0) {
                    offset = text.length
                    break
                }
                offset = nl + 1
                line++
            }
            val clampedOffset = offset.coerceIn(0, text.length)
            updateEditorValue(textFieldValue.copy(selection = TextRange(clampedOffset), composition = null))
            narrowSplitEditMode = true
            if (effectiveLayout == DocumentLayoutMode.PreviewOnly && layoutMode == DocumentLayoutMode.PreviewOnly) {
                onLayoutModeChange(if (isCompact) DocumentLayoutMode.EditOnly else DocumentLayoutMode.Split)
            }
            runCatching { editorFocusRequester.requestFocus() }
        }

        fun jumpToOutlineHeading(heading: DocumentOutlineHeading) {
            jumpToLineIndex(heading.lineIndex)
        }

        LaunchedEffect(externalJumpLine) {
            val line = externalJumpLine ?: return@LaunchedEffect
            jumpToLineIndex(line)
            onExternalJumpConsumed()
        }

        if (isLargeScreenMode) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(top = 60.dp, start = 20.dp, end = 20.dp, bottom = 18.dp),
            ) {
                DocumentContentBody(
                    client = client,
                    pageId = pageId,
                    pageTitle = pageTitle,
                    textFieldValue = textFieldValue,
                    editorFocusRequester = editorFocusRequester,
                    onEditorFocusChanged = { focused ->
                        isEditorFocused = focused
                        if (focused) narrowSplitEditMode = true
                    },
                    syncVersion = syncVersion,
                    stylusOnlyMode = stylusOnlyMode,
                    isCompact = isCompact,
                    effectiveLayout = effectiveLayout,
                    effectiveRatio = resolvedLayout.splitRatio,
                    useMonoSource = useMonoSource,
                    readingFace = readingFace,
                    onSplitRatioChange = onSplitRatioChange,
                    onEditorValueChange = ::onEditorValueChange,
                    onInlineStrokePersisted = onInlineStrokePersisted,
                    modifier = Modifier.fillMaxSize(),
                )
            }

            // Floating Top-Right Studio HUD Pill (Exit button pinned outside scrollable tools)
            val energy = SaltTheme.colors.energyCobalt
            SaltFloatingPill(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(12.dp)
                    .widthIn(max = (maxWidth - 24.dp).coerceAtLeast(160.dp)),
                shape = SaltContours.Pill,
                shadowElevation = 6.dp,
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Row(
                        modifier = Modifier
                            .weight(1f, fill = false)
                            .horizontalScroll(rememberScrollState()),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        var docMenuExpanded by remember { mutableStateOf(false) }
                        Box {
                            SaltCompactSurface(
                                onClick = { docMenuExpanded = true },
                                shape = SaltContours.Pill,
                                color = energy.soft,
                                contentColor = energy.onSoft,
                                border = BorderStroke(1.dp, energy.border),
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    Text(
                                        text = docDisplayTitle(activeDoc),
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.Medium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.widthIn(max = 140.dp),
                                    )
                                    Icon(Icons.Rounded.KeyboardArrowDown, contentDescription = null, modifier = Modifier.size(16.dp))
                                }
                            }
                            DropdownMenu(
                                expanded = docMenuExpanded,
                                onDismissRequest = { docMenuExpanded = false },
                            ) {
                                visibleDocs.forEach { doc ->
                                    val isCurrent = doc.docId == activeDocId
                                    DropdownMenuItem(
                                        text = { Text(docDisplayTitle(doc)) },
                                        leadingIcon = if (isCurrent) {
                                            { Icon(Icons.Rounded.Check, null, modifier = Modifier.size(16.dp)) }
                                        } else {
                                            null
                                        },
                                        onClick = {
                                            docMenuExpanded = false
                                            onSwitchDoc(doc.docId)
                                        },
                                    )
                                }
                                SaltHairlineDivider()
                                DropdownMenuItem(
                                    text = { Text(strings.newDocument) },
                                    leadingIcon = { Icon(Icons.Rounded.Add, null, modifier = Modifier.size(16.dp)) },
                                    onClick = {
                                        docMenuExpanded = false
                                        onCreateDoc()
                                    },
                                )
                                DropdownMenuItem(
                                    text = { Text(strings.renameDocument) },
                                    leadingIcon = { Icon(Icons.Rounded.Edit, null, modifier = Modifier.size(16.dp)) },
                                    onClick = {
                                        docMenuExpanded = false
                                        renamingDoc = activeDoc
                                    },
                                )
                                DropdownMenuItem(
                                    text = { Text(strings.deleteDocument) },
                                    leadingIcon = { Icon(Icons.Rounded.DeleteOutline, null, modifier = Modifier.size(16.dp)) },
                                    enabled = visibleDocs.size > 1,
                                    onClick = {
                                        docMenuExpanded = false
                                        deletingDoc = activeDoc
                                    },
                                )
                            }
                        }

                        DocumentOutlineButton(headings = outlineHeadings, onSelectHeading = ::jumpToOutlineHeading)

                        DocumentSaltHaloButton(
                            payload = haloPayload,
                            onTrigger = onTriggerTextHalo,
                        )

                        DocumentLayoutModePill(
                            effectiveLayout = effectiveLayout,
                            isCompact = isCompact,
                            onSelectLayout = ::handleSelectLayout,
                        )

                        DocumentHiddenToolsMenuButton(
                            stylusOnlyMode = stylusOnlyMode,
                            onToggleStylusOnly = onToggleStylusOnly,
                            onInsertInlineCanvas = onInsertInlineCanvas,
                        )
                    }

                    SaltCompactSurface(
                        onClick = onToggleLargeScreenMode,
                        shape = SaltContours.Pill,
                        color = energy.soft,
                        contentColor = energy.onSoft,
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.FullscreenExit,
                                contentDescription = strings.exitLargeScreenMode,
                                modifier = Modifier.size(17.dp),
                            )
                            if (!isCompact) {
                                Text(
                                    text = strings.escToExitHint,
                                    style = MaterialTheme.typography.labelSmall,
                                )
                            }
                        }
                    }
                }
            }
        } else {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .background(colors.paper),
            ) {
                // Calm flat document toolbar row
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 44.dp)
                        .padding(horizontal = if (isCompact) 10.dp else 16.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (visibleDocs.size > 1) {
                        DocumentTabStrip(
                            documents = visibleDocs,
                            activeDocId = activeDocId,
                            docTitle = ::docDisplayTitle,
                            onSwitchDoc = onSwitchDoc,
                            onCreateDoc = onCreateDoc,
                            onRequestRename = { renamingDoc = it },
                            onRequestDelete = { deletingDoc = it },
                            modifier = Modifier.weight(1f),
                        )
                    } else {
                        Spacer(Modifier.weight(1f))
                    }

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        DocumentTextStyleMenuButton(
                            readingFace = readingFace,
                            onSelectReadingFace = onSelectReadingFace,
                            useMonoSource = useMonoSource,
                            onToggleMonoSource = onToggleMonoSource,
                            onApplyParagraph = { action ->
                                updateEditorValue(applyQuickFormat(textFieldValue, action))
                                runCatching { editorFocusRequester.requestFocus() }
                            },
                        )

                        DocumentOutlineButton(headings = outlineHeadings, onSelectHeading = ::jumpToOutlineHeading)

                        DocumentSaltHaloButton(
                            payload = haloPayload,
                            onTrigger = onTriggerTextHalo,
                        )

                        DocumentLayoutModePill(
                            effectiveLayout = effectiveLayout,
                            isCompact = isCompact,
                            onSelectLayout = ::handleSelectLayout,
                        )

                        DocumentHiddenToolsMenuButton(
                            stylusOnlyMode = stylusOnlyMode,
                            onToggleStylusOnly = onToggleStylusOnly,
                            onInsertInlineCanvas = onInsertInlineCanvas,
                        )
                    }
                }
                SaltHairlineDivider()

                if (!isCompact && effectiveLayout != DocumentLayoutMode.PreviewOnly) {
                    MarkdownQuickFormatStrip(
                        onFormat = { action ->
                            updateEditorValue(applyQuickFormat(textFieldValue, action))
                            runCatching { editorFocusRequester.requestFocus() }
                        },
                        pageMaterials = pageMaterials,
                        onInsertMaterialLink = { item ->
                            onInsertMaterialLink(item)
                            runCatching { editorFocusRequester.requestFocus() }
                        },
                        onOpenMaterialsTab = onOpenMaterialsTab,
                        onInlineCanvas = onInsertInlineCanvas,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
                    )
                    SaltHairlineDivider()
                }

                DocumentContentBody(
                    client = client,
                    pageId = pageId,
                    pageTitle = pageTitle,
                    textFieldValue = textFieldValue,
                    editorFocusRequester = editorFocusRequester,
                    onEditorFocusChanged = { focused ->
                        isEditorFocused = focused
                        if (focused) narrowSplitEditMode = true
                    },
                    syncVersion = syncVersion,
                    stylusOnlyMode = stylusOnlyMode,
                    isCompact = isCompact,
                    effectiveLayout = effectiveLayout,
                    effectiveRatio = resolvedLayout.splitRatio,
                    useMonoSource = useMonoSource,
                    readingFace = readingFace,
                    onSplitRatioChange = onSplitRatioChange,
                    onEditorValueChange = ::onEditorValueChange,
                    onInlineStrokePersisted = onInlineStrokePersisted,
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .padding(horizontal = if (isCompact) 8.dp else 16.dp, vertical = 8.dp),
                )

                // Mobile compact bottom formatting strip with IME tracking & 6-target cap at 320dp
                if (isCompact && effectiveLayout != DocumentLayoutMode.PreviewOnly) {
                    CompactEditorBottomBar(
                        onFormat = { action ->
                            updateEditorValue(applyQuickFormat(textFieldValue, action))
                            runCatching { editorFocusRequester.requestFocus() }
                        },
                        onInlineCanvas = onInsertInlineCanvas,
                        onSwitchToPreview = { handleSelectLayout(DocumentLayoutMode.PreviewOnly) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .imePadding()
                            .padding(bottom = compactBottomInset),
                    )
                }
            }
        }
    }

    renamingDoc?.let { target ->
        SaltRenameItemDialog(
            title = strings.renameDocument,
            initialName = docDisplayTitle(target),
            onConfirm = { nextName ->
                onRenameDoc(target.docId, nextName)
                renamingDoc = null
            },
            onDismiss = { renamingDoc = null },
        )
    }

    deletingDoc?.let { target ->
        SaltConfirmDeleteDialog(
            title = strings.deleteDocument,
            message = strings.deleteDocumentConfirm,
            onConfirm = {
                onDeleteDoc(target.docId)
                deletingDoc = null
            },
            onDismiss = { deletingDoc = null },
        )
    }
}

@Composable
private fun DocumentContentBody(
    client: SaltNoteClient,
    pageId: String,
    pageTitle: String,
    textFieldValue: TextFieldValue,
    editorFocusRequester: FocusRequester,
    onEditorFocusChanged: (Boolean) -> Unit,
    syncVersion: Long,
    stylusOnlyMode: Boolean,
    isCompact: Boolean,
    effectiveLayout: DocumentLayoutMode,
    effectiveRatio: Float,
    useMonoSource: Boolean,
    readingFace: ReadingFace,
    onSplitRatioChange: (Float) -> Unit,
    onEditorValueChange: (TextFieldValue) -> Unit,
    onInlineStrokePersisted: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val strings = LocalSaltStrings.current
    val colors = SaltTheme.colors
    val editorTextStyle = if (useMonoSource) {
        SaltTheme.textStyles.code.copy(color = colors.body)
    } else {
        SaltTheme.textStyles.activeReading(readingFace).copy(color = colors.body)
    }

    BoxWithConstraints(modifier = modifier) {
        val centeredMaxWidth = effectiveLayout != DocumentLayoutMode.Split

        when (effectiveLayout) {
            DocumentLayoutMode.EditOnly -> {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = if (centeredMaxWidth) Alignment.TopCenter else Alignment.TopStart,
                ) {
                    FramelessPaperEditorPane(
                        textFieldValue = textFieldValue,
                        editorFocusRequester = editorFocusRequester,
                        onFocusChanged = onEditorFocusChanged,
                        onValueChange = onEditorValueChange,
                        placeholder = strings.editorPlaceholder,
                        textStyle = editorTextStyle,
                        modifier = (if (centeredMaxWidth) Modifier.widthIn(max = 780.dp) else Modifier)
                            .fillMaxWidth()
                            .fillMaxHeight(),
                    )
                }
            }
            DocumentLayoutMode.PreviewOnly -> {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = if (centeredMaxWidth) Alignment.TopCenter else Alignment.TopStart,
                ) {
                    DocumentPreviewPane(
                        client = client,
                        pageId = pageId,
                        pageTitle = pageTitle,
                        markdown = textFieldValue.text,
                        syncVersion = syncVersion,
                        stylusOnlyMode = stylusOnlyMode,
                        readOnlyInlineCanvas = isCompact,
                        onInlineStrokePersisted = onInlineStrokePersisted,
                        modifier = (if (centeredMaxWidth) Modifier.widthIn(max = 780.dp) else Modifier)
                            .fillMaxWidth()
                            .fillMaxHeight(),
                    )
                }
            }
            DocumentLayoutMode.Split -> {
                val density = LocalDensity.current
                val latestRatio by rememberUpdatedState(effectiveRatio)
                val latestOnRatioChange by rememberUpdatedState(onSplitRatioChange)
                val totalWidthPx = with(density) { (maxWidth - 12.dp).toPx().coerceAtLeast(320f) }
                Row(modifier = Modifier.fillMaxSize()) {
                    FramelessPaperEditorPane(
                        textFieldValue = textFieldValue,
                        editorFocusRequester = editorFocusRequester,
                        onFocusChanged = onEditorFocusChanged,
                        onValueChange = onEditorValueChange,
                        placeholder = strings.editorPlaceholder,
                        textStyle = editorTextStyle,
                        modifier = Modifier
                            .weight(effectiveRatio)
                            .fillMaxHeight(),
                    )

                    Box(
                        modifier = Modifier
                            .width(12.dp)
                            .fillMaxHeight()
                            .pointerInput(totalWidthPx) {
                                detectHorizontalDragGestures { change, dragAmount ->
                                    change.consume()
                                    val deltaRatio = dragAmount / totalWidthPx
                                    latestOnRatioChange((latestRatio + deltaRatio).coerceIn(0.28f, 0.72f))
                                }
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        Box(
                            modifier = Modifier
                                .width(1.dp)
                                .fillMaxHeight()
                                .background(colors.divider),
                        )
                        Box(
                            modifier = Modifier
                                .width(4.dp)
                                .height(36.dp)
                                .clip(SaltContours.Micro)
                                .background(colors.controlLine.copy(alpha = 0.55f)),
                        )
                    }

                    DocumentPreviewPane(
                        client = client,
                        pageId = pageId,
                        pageTitle = pageTitle,
                        markdown = textFieldValue.text,
                        syncVersion = syncVersion,
                        stylusOnlyMode = stylusOnlyMode,
                        readOnlyInlineCanvas = false,
                        onInlineStrokePersisted = onInlineStrokePersisted,
                        modifier = Modifier
                            .weight(1f - effectiveRatio)
                            .fillMaxHeight(),
                    )
                }
            }
        }
    }
}

@Composable
private fun FramelessPaperEditorPane(
    textFieldValue: TextFieldValue,
    editorFocusRequester: FocusRequester,
    onFocusChanged: (Boolean) -> Unit,
    onValueChange: (TextFieldValue) -> Unit,
    placeholder: String,
    textStyle: androidx.compose.ui.text.TextStyle,
    modifier: Modifier = Modifier,
) {
    val colors = SaltTheme.colors
    Surface(
        modifier = modifier,
        color = colors.paper,
        shape = SaltContours.Block,
        border = BorderStroke(1.dp, colors.divider),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(
                    start = 24.dp,
                    end = 24.dp,
                    top = 20.dp,
                    bottom = 24.dp + LocalSaltCompactBottomBarInset.current,
                ),
        ) {
            if (textFieldValue.text.isEmpty()) {
                Text(
                    text = placeholder,
                    style = textStyle.copy(color = colors.tertiary),
                )
            }
            BasicTextField(
                value = textFieldValue,
                onValueChange = onValueChange,
                textStyle = textStyle,
                cursorBrush = SolidColor(colors.link),
                modifier = Modifier
                    .fillMaxWidth()
                    .focusRequester(editorFocusRequester)
                    .onFocusChanged { onFocusChanged(it.isFocused) },
            )
        }
    }
}

@Composable
private fun DocumentTextStyleMenuButton(
    readingFace: ReadingFace,
    onSelectReadingFace: (ReadingFace) -> Unit,
    useMonoSource: Boolean,
    onToggleMonoSource: (Boolean) -> Unit,
    onApplyParagraph: (QuickFormatAction) -> Unit,
) {
    val strings = LocalSaltStrings.current
    val v4 = strings.v4Strings
    val colors = SaltTheme.colors
    var expanded by remember { mutableStateOf(false) }

    Box {
        SaltCompactSurface(
            onClick = { expanded = true },
            shape = SaltContours.Control,
            color = if (expanded) colors.selected else Color.Transparent,
            contentColor = if (expanded) colors.onSelected else colors.secondary,
        ) {
            Text(
                text = "Aa",
                style = SaltTheme.textStyles.uiBody.copy(fontWeight = FontWeight.SemiBold),
                modifier = Modifier
                    .semantics { contentDescription = v4.textStyleMenuTitle }
                    .padding(horizontal = 8.dp, vertical = 5.dp),
            )
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            Text(
                text = v4.readingFaceTitle,
                style = SaltTheme.textStyles.meta,
                color = colors.tertiary,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
            )
            DropdownMenuItem(
                text = { Text(v4.readingFaceSans) },
                trailingIcon = if (readingFace == ReadingFace.Sans) {
                    { Icon(Icons.Rounded.Check, null, modifier = Modifier.size(16.dp), tint = colors.primary) }
                } else null,
                onClick = {
                    expanded = false
                    onSelectReadingFace(ReadingFace.Sans)
                },
            )
            DropdownMenuItem(
                text = { Text(v4.readingFaceSerif) },
                trailingIcon = if (readingFace == ReadingFace.Serif) {
                    { Icon(Icons.Rounded.Check, null, modifier = Modifier.size(16.dp), tint = colors.primary) }
                } else null,
                onClick = {
                    expanded = false
                    onSelectReadingFace(ReadingFace.Serif)
                },
            )
            SaltHairlineDivider()
            DropdownMenuItem(
                text = { Text(v4.editorStyleReading) },
                trailingIcon = if (!useMonoSource) {
                    { Icon(Icons.Rounded.Check, null, modifier = Modifier.size(16.dp), tint = colors.primary) }
                } else null,
                onClick = {
                    expanded = false
                    onToggleMonoSource(false)
                },
            )
            DropdownMenuItem(
                text = { Text(v4.editorStyleMono) },
                trailingIcon = if (useMonoSource) {
                    { Icon(Icons.Rounded.Check, null, modifier = Modifier.size(16.dp), tint = colors.primary) }
                } else null,
                onClick = {
                    expanded = false
                    onToggleMonoSource(true)
                },
            )
            SaltHairlineDivider()
            Text(
                text = v4.paragraphStyleSection,
                style = SaltTheme.textStyles.meta,
                color = colors.tertiary,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
            )
            DropdownMenuItem(
                text = { Text(strings.formatHeading) },
                onClick = {
                    expanded = false
                    onApplyParagraph(QuickFormatAction.Heading)
                },
            )
            DropdownMenuItem(
                text = { Text(strings.formatList) },
                onClick = {
                    expanded = false
                    onApplyParagraph(QuickFormatAction.BulletList)
                },
            )
        }
    }
}

@Composable
private fun CompactEditorBottomBar(
    onFormat: (QuickFormatAction) -> Unit,
    onInlineCanvas: () -> Unit,
    onSwitchToPreview: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val strings = LocalSaltStrings.current
    val v4 = strings.v4Strings
    val labels = strings.v05BetaStrings
    val colors = SaltTheme.colors
    var moreExpanded by remember { mutableStateOf(false) }

    Surface(
        modifier = modifier,
        color = colors.dock,
        tonalElevation = 0.dp,
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            SaltHairlineDivider()
            BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                val maxTargets = (maxWidth.value / 48f).toInt().coerceIn(4, 6)
                val primaryTools = listOf(
                    Triple(Icons.Rounded.Title, strings.formatHeading, QuickFormatAction.Heading),
                    Triple(Icons.Rounded.FormatBold, strings.formatBold, QuickFormatAction.Bold),
                    Triple(Icons.AutoMirrored.Rounded.FormatListBulleted, strings.formatList, QuickFormatAction.BulletList),
                    Triple(Icons.Rounded.Functions, strings.formatMath, QuickFormatAction.DisplayMath),
                    Triple(Icons.Rounded.Code, strings.formatCode, QuickFormatAction.CodeBlock),
                )
                val visibleCount = (maxTargets - 1).coerceAtMost(primaryTools.size)
                val visibleTools = primaryTools.take(visibleCount)
                val overflowTools = primaryTools.drop(visibleCount)

                Row(
                    modifier = Modifier.fillMaxWidth().height(52.dp).padding(horizontal = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceEvenly,
                ) {
                    visibleTools.forEach { (icon, desc, action) ->
                        IconButton(
                            onClick = { onFormat(action) },
                            modifier = Modifier.size(48.dp),
                        ) {
                            Icon(icon, contentDescription = desc, tint = colors.body, modifier = Modifier.size(20.dp))
                        }
                    }
                    Box {
                        IconButton(
                            onClick = { moreExpanded = true },
                            modifier = Modifier.size(48.dp),
                        ) {
                            Icon(Icons.Rounded.MoreVert, contentDescription = strings.moreActionsDesc, tint = colors.body, modifier = Modifier.size(20.dp))
                        }
                        DropdownMenu(expanded = moreExpanded, onDismissRequest = { moreExpanded = false }) {
                            overflowTools.forEach { (icon, desc, action) ->
                                DropdownMenuItem(
                                    text = { Text(desc) },
                                    leadingIcon = { Icon(icon, null, modifier = Modifier.size(18.dp)) },
                                    onClick = {
                                        moreExpanded = false
                                        onFormat(action)
                                    },
                                )
                            }
                            DropdownMenuItem(
                                text = { Text(labels.formatItalic) },
                                leadingIcon = { Icon(Icons.Rounded.FormatItalic, null, modifier = Modifier.size(18.dp)) },
                                onClick = {
                                    moreExpanded = false
                                    onFormat(QuickFormatAction.Italic)
                                },
                            )
                            DropdownMenuItem(
                                text = { Text(strings.insertInlineCanvas) },
                                leadingIcon = { Icon(Icons.Rounded.Draw, null, modifier = Modifier.size(18.dp)) },
                                onClick = {
                                    moreExpanded = false
                                    onInlineCanvas()
                                },
                            )
                            SaltHairlineDivider()
                            DropdownMenuItem(
                                text = { Text(v4.mobilePreviewAction) },
                                leadingIcon = { Icon(Icons.Rounded.Preview, null, modifier = Modifier.size(18.dp)) },
                                onClick = {
                                    moreExpanded = false
                                    onSwitchToPreview()
                                },
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MarkdownQuickFormatStrip(
    onFormat: (QuickFormatAction) -> Unit,
    pageMaterials: List<MaterialItemViewDto>,
    onInsertMaterialLink: (MaterialItemViewDto) -> Unit,
    onOpenMaterialsTab: () -> Unit,
    onInlineCanvas: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val strings = LocalSaltStrings.current
    val labels = strings.v05BetaStrings
    Row(
        modifier = modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val formats = listOf(
            Triple(Icons.Rounded.Title, strings.formatHeading, QuickFormatAction.Heading),
            Triple(Icons.Rounded.FormatBold, strings.formatBold, QuickFormatAction.Bold),
            Triple(Icons.Rounded.FormatItalic, labels.formatItalic, QuickFormatAction.Italic),
            Triple(Icons.Rounded.FormatStrikethrough, labels.formatStrikethrough, QuickFormatAction.Strikethrough),
            Triple(Icons.Rounded.Code, labels.formatInlineCode, QuickFormatAction.InlineCode),
            Triple(Icons.AutoMirrored.Rounded.FormatListBulleted, strings.formatList, QuickFormatAction.BulletList),
            Triple(Icons.Rounded.Functions, strings.formatMath, QuickFormatAction.DisplayMath),
            Triple(Icons.Rounded.Code, strings.formatCode, QuickFormatAction.CodeBlock),
        )
        formats.forEach { (icon, label, action) -> QuickFormatChip(icon, label) { onFormat(action) } }
        var showMaterials by remember { mutableStateOf(false) }
        Box {
            QuickFormatChip(Icons.Rounded.Link, labels.formatInsertMaterial) {
                if (pageMaterials.isEmpty()) onOpenMaterialsTab() else showMaterials = true
            }
            DropdownMenu(expanded = showMaterials && pageMaterials.isNotEmpty(), onDismissRequest = { showMaterials = false }) {
                pageMaterials.forEach { item ->
                    DropdownMenuItem(
                        text = { Text(item.material.displayTitle()) },
                        onClick = {
                            showMaterials = false
                            onInsertMaterialLink(item)
                        },
                    )
                }
            }
        }
        QuickFormatChip(icon = Icons.Rounded.Draw, label = strings.insertInlineCanvas, onClick = onInlineCanvas)
    }
}

@Composable
private fun QuickFormatChip(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
) {
    SaltCompactSurface(
        onClick = onClick,
        shape = SaltContours.Chip,
        color = SaltTheme.colors.surfaceSubtle,
        border = BorderStroke(1.dp, SaltTheme.colors.cardBorderSubtle),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Icon(
                imageVector = icon,
                contentDescription = label,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(14.dp),
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun DocumentOutlineButton(
    headings: List<DocumentOutlineHeading>,
    onSelectHeading: (DocumentOutlineHeading) -> Unit,
) {
    val strings = LocalSaltStrings.current
    var expanded by remember { mutableStateOf(false) }
    Box {
        IconButton(
            onClick = { expanded = true },
            modifier = Modifier.size(32.dp),
        ) {
            Icon(
                imageVector = Icons.AutoMirrored.Rounded.Subject,
                contentDescription = strings.outlineTitle,
                tint = if (headings.isNotEmpty()) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(18.dp),
            )
        }
        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
            modifier = Modifier
                .widthIn(min = 220.dp, max = 300.dp)
                .heightIn(max = 320.dp),
        ) {
            Column(
                modifier = Modifier.padding(vertical = 4.dp),
            ) {
                Text(
                    text = strings.outlineTitle,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
                )
                SaltHairlineDivider()
                if (headings.isEmpty()) {
                    Text(
                        text = strings.outlineEmpty,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(14.dp),
                    )
                } else {
                    headings.forEach { heading ->
                        DropdownMenuItem(
                            text = {
                                Text(
                                    text = heading.text,
                                    style = MaterialTheme.typography.bodySmall,
                                    fontWeight = if (heading.level == 1) FontWeight.SemiBold else FontWeight.Normal,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.padding(start = ((heading.level - 1) * 12).dp),
                                )
                            },
                            onClick = {
                                expanded = false
                                onSelectHeading(heading)
                            },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun DocumentSaltHaloButton(
    payload: TextHaloPayload,
    onTrigger: (presetId: String, selectedText: String, anchorOffset: Int) -> Unit,
) {
    val strings = LocalSaltStrings.current
    val extColors = SaltTheme.colors
    var expanded by remember { mutableStateOf(false) }
    var menuPayload by remember { mutableStateOf(payload) }
    var pressedPayload by remember { mutableStateOf<TextHaloPayload?>(null) }
    val latestPayload by rememberUpdatedState(payload)
    Box {
        SaltEnergySurface(
            modifier = Modifier.pointerInput(Unit) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                    // Pressing outside the editor can collapse its selection before onClick runs.
                    pressedPayload = latestPayload
                    try {
                        do {
                            val event = awaitPointerEvent(PointerEventPass.Final)
                        } while (event.changes.any { it.pressed })
                    } finally {
                        pressedPayload = null
                    }
                }
            },
            energy = null,
            isEnergized = false,
            isHighlighted = true,
            shape = SaltContours.Pill,
            containerColor = extColors.surfaceSection,
        ) {
            Row(
                modifier = Modifier
                    .clickable {
                        menuPayload = pressedPayload ?: latestPayload
                        expanded = true
                    }
                    .padding(horizontal = 8.dp, vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                SaltCrystalLogo(
                    size = 14.dp,
                    modifier = Modifier.semantics { contentDescription = strings.saltHaloToolsLabel },
                )
                Text(
                    text = strings.saltHaloToolsLabel,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                )
            }
        }
        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
        ) {
            val labels = strings.v05BetaStrings
            val hint = if (menuPayload.hasExplicitSelection) {
                val count = labels.haloSelectionCharacterCount.replace("%d", menuPayload.selectedText.length.toString())
                "${labels.haloUsingSelectionPrefix} ($count)"
            } else {
                labels.haloUsingContextFallback
            }
            Text(
                text = hint,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            val presets = listOf(
                Triple("builtin.amber_expand", strings.amberExpandChip, extColors.energyAmber),
                Triple("builtin.glacier_card", strings.glacierCardChip, extColors.energyCobalt),
                Triple("builtin.emerald_tutor", strings.socraticTutorChip, extColors.energyEmerald),
            )
            presets.forEach { (presetId, label, energy) ->
                DropdownMenuItem(
                    text = { Text(label) },
                    leadingIcon = { SaltLuminousOrb(energy.core, energy.luminous, pulsing = false, size = 10.dp) },
                    onClick = {
                        expanded = false
                        onTrigger(presetId, menuPayload.selectedText, menuPayload.anchorOffset)
                    },
                )
            }
        }
    }
}

@Composable
private fun DocumentTabStrip(
    documents: List<PageDocumentSnapshotDto>,
    activeDocId: String,
    docTitle: (PageDocumentSnapshotDto) -> String,
    onSwitchDoc: (String) -> Unit,
    onCreateDoc: () -> Unit,
    onRequestRename: (PageDocumentSnapshotDto) -> Unit,
    onRequestDelete: (PageDocumentSnapshotDto) -> Unit,
    modifier: Modifier = Modifier,
) {
    val strings = LocalSaltStrings.current
    val colors = SaltTheme.colors
    val energy = colors.energyCobalt
    Row(
        modifier = modifier.horizontalScroll(rememberScrollState()),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        documents.forEach { doc ->
            val selected = doc.docId == activeDocId
            var menuOpen by remember(doc.docId) { mutableStateOf(false) }
            Box {
                SaltCompactSurface(
                    onClick = {
                        if (selected) {
                            menuOpen = true
                        } else {
                            onSwitchDoc(doc.docId)
                        }
                    },
                    shape = SaltContours.Pill,
                    color = if (selected) energy.soft else colors.surfaceSubtle,
                    border = BorderStroke(
                        width = 1.dp,
                        color = if (selected) energy.border else colors.cardBorderSubtle,
                    ),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(
                            text = docTitle(doc),
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                            color = if (selected) {
                                energy.onSoft
                            } else {
                                MaterialTheme.colorScheme.onSurface
                            },
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.widthIn(max = 140.dp),
                        )
                        if (selected) {
                            Icon(
                                imageVector = Icons.Rounded.KeyboardArrowDown,
                                contentDescription = null,
                                tint = energy.onSoft,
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
                        text = { Text(strings.renameDocument) },
                        leadingIcon = { Icon(Icons.Rounded.Edit, null, modifier = Modifier.size(16.dp)) },
                        onClick = {
                            menuOpen = false
                            onRequestRename(doc)
                        },
                    )
                    DropdownMenuItem(
                        text = { Text(strings.deleteDocument) },
                        leadingIcon = { Icon(Icons.Rounded.DeleteOutline, null, modifier = Modifier.size(16.dp)) },
                        enabled = documents.size > 1,
                        onClick = {
                            menuOpen = false
                            onRequestDelete(doc)
                        },
                    )
                }
            }
        }
        IconButton(
            onClick = onCreateDoc,
            modifier = Modifier.size(28.dp),
        ) {
            Icon(
                imageVector = Icons.Rounded.Add,
                contentDescription = strings.newDocument,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

@Composable
private fun DocumentLayoutModePill(
    effectiveLayout: DocumentLayoutMode,
    isCompact: Boolean,
    onSelectLayout: (DocumentLayoutMode) -> Unit,
) {
    val strings = LocalSaltStrings.current
    val colors = SaltTheme.colors
    val energy = colors.energyCobalt
    val options = if (isCompact) {
        listOf(
            DocumentLayoutMode.EditOnly to Pair(Icons.Rounded.Create, strings.layoutEditOnly),
            DocumentLayoutMode.PreviewOnly to Pair(Icons.Rounded.Preview, strings.layoutPreviewOnly),
        )
    } else {
        listOf(
            DocumentLayoutMode.EditOnly to Pair(Icons.Rounded.Create, strings.layoutEditOnly),
            DocumentLayoutMode.Split to Pair(Icons.Rounded.ViewColumn, strings.layoutSplit),
            DocumentLayoutMode.PreviewOnly to Pair(Icons.Rounded.Preview, strings.layoutPreviewOnly),
        )
    }
    Surface(
        shape = SaltContours.Pill,
        color = colors.surfaceSubtle,
        border = BorderStroke(1.dp, colors.cardBorderSubtle),
    ) {
        Row(
            modifier = Modifier.padding(2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            options.forEach { (mode, iconAndDesc) ->
                val selected = effectiveLayout == mode
                SaltCompactSurface(
                    onClick = { onSelectLayout(mode) },
                    shape = SaltContours.Pill,
                    color = if (selected) energy.soft else Color.Transparent,
                    border = if (selected) BorderStroke(1.dp, energy.border) else null,
                ) {
                    Box(
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = iconAndDesc.first,
                            contentDescription = iconAndDesc.second,
                            tint = if (selected) {
                                energy.onSoft
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                            modifier = Modifier.size(15.dp),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun DocumentHiddenToolsMenuButton(
    stylusOnlyMode: Boolean,
    onToggleStylusOnly: () -> Unit,
    onInsertInlineCanvas: () -> Unit,
) {
    val strings = LocalSaltStrings.current
    var expanded by remember { mutableStateOf(false) }
    Box {
        IconButton(
            onClick = { expanded = true },
            modifier = Modifier.size(32.dp),
        ) {
            Icon(Icons.Rounded.MoreVert, contentDescription = strings.moreActionsDesc, modifier = Modifier.size(18.dp))
        }
        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
        ) {
            DropdownMenuItem(
                text = { Text(strings.insertInlineCanvas) },
                leadingIcon = { Icon(Icons.Rounded.Draw, null, modifier = Modifier.size(18.dp)) },
                onClick = {
                    expanded = false
                    onInsertInlineCanvas()
                },
            )
            SaltHairlineDivider()
            DropdownMenuItem(
                text = { Text(strings.palmRejection) },
                leadingIcon = { Icon(Icons.Rounded.DoNotTouch, null, modifier = Modifier.size(18.dp)) },
                trailingIcon = if (stylusOnlyMode) {
                    { Icon(Icons.Rounded.Check, null, modifier = Modifier.size(16.dp)) }
                } else {
                    null
                },
                onClick = {
                    expanded = false
                    onToggleStylusOnly()
                },
            )
        }
    }
}

@Composable
private fun DocumentPreviewPane(
    client: SaltNoteClient,
    pageId: String,
    pageTitle: String,
    markdown: String,
    syncVersion: Long,
    stylusOnlyMode: Boolean,
    readOnlyInlineCanvas: Boolean,
    onInlineStrokePersisted: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = SaltTheme.colors
    Surface(
        modifier = modifier,
        color = colors.paper,
        shape = SaltContours.Block,
        border = BorderStroke(1.dp, colors.divider),
    ) {
        val segments = remember(markdown) { parseDocumentSegments(markdown) }
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(
                    start = 24.dp,
                    end = 24.dp,
                    top = 20.dp,
                    bottom = 24.dp + LocalSaltCompactBottomBarInset.current,
                ),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            var dedupedFirstTextBlock = false
            segments.forEach { seg ->
                when (seg) {
                    is MarkdownSegment.TextBlock -> {
                        val titleToDedupe = if (!dedupedFirstTextBlock) {
                            dedupedFirstTextBlock = true
                            pageTitle
                        } else {
                            null
                        }
                        MarkdownLinesPreview(
                            lines = seg.lines,
                            dedupeHeadingTitle = titleToDedupe,
                        )
                    }
                    is MarkdownSegment.InlineCanvasBlock -> {
                        InlineEmbeddedCanvasBlock(
                            client = client,
                            pageId = pageId,
                            canvasId = seg.canvasId,
                            heightDp = seg.heightDp,
                            syncVersion = syncVersion,
                            stylusOnlyMode = stylusOnlyMode,
                            readOnly = readOnlyInlineCanvas,
                            onStrokePersisted = onInlineStrokePersisted,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun InlineEmbeddedCanvasBlock(
    client: SaltNoteClient,
    pageId: String,
    canvasId: String,
    heightDp: Int,
    syncVersion: Long,
    stylusOnlyMode: Boolean,
    readOnly: Boolean,
    onStrokePersisted: () -> Unit,
) {
    val strokes = remember(client, pageId, canvasId) { mutableStateListOf<RenderStrokeDto>() }
    var inlineTool by remember(client, pageId, canvasId) { mutableStateOf("pen") }
    var pendingSeq by remember(client, pageId, canvasId) { mutableStateOf(0L) }
    val scope = rememberCoroutineScope()
    val inkColor = MaterialTheme.colorScheme.onSurface

    LaunchedEffect(client, pageId, canvasId, syncVersion) {
        val loaded = withContext(Dispatchers.IO) {
            runCatching {
                client.getCanvasStrokes(pageId, canvasId, -10_000f, -10_000f, 10_000f, 10_000f)
            }.getOrDefault(emptyList())
        }
        strokes.clear()
        strokes.addAll(loaded)
    }

    OutlinedCard(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        border = BorderStroke(1.dp, SaltTheme.colors.hairlineDivider),
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.surfaceContainerLow)
                    .padding(horizontal = 12.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    Icons.Rounded.Draw,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp),
                    tint = MaterialTheme.colorScheme.primary,
                )
                val strings = LocalSaltStrings.current
                Spacer(Modifier.width(6.dp))
                Text(
                    text = "${strings.inlineCanvasHeader} · $canvasId",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f),
                )
                if (!readOnly) {
                    FilledIconToggleButton(
                        checked = inlineTool == "pen",
                        onCheckedChange = { inlineTool = "pen" },
                        modifier = Modifier.size(30.dp),
                    ) {
                        Icon(Icons.Rounded.Create, contentDescription = strings.toolPen, modifier = Modifier.size(15.dp))
                    }
                    Spacer(Modifier.width(4.dp))
                    FilledIconToggleButton(
                        checked = inlineTool == "eraser",
                        onCheckedChange = { inlineTool = "eraser" },
                        modifier = Modifier.size(30.dp),
                    ) {
                        Icon(Icons.Rounded.AutoFixOff, contentDescription = strings.toolEraser, modifier = Modifier.size(15.dp))
                    }
                }
            }

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(heightDp.dp)
                    .background(MaterialTheme.colorScheme.surfaceContainerLowest)
                    .clipToBounds(),
            ) {
                Canvas(modifier = Modifier.fillMaxSize()) {
                    drawWysiwygStrokes(
                        strokes = strokes,
                        viewportMinX = -64f,
                        viewportMinY = -64f,
                        viewportMaxX = size.width + 64f,
                        viewportMaxY = size.height + 64f,
                        overrideColor = inkColor,
                    )
                }

                if (!readOnly) {
                    PlatformInkSurface(
                        modifier = Modifier.fillMaxSize(),
                        toolKind = inlineTool,
                        strokeColor = inkColor,
                        strokeWidth = 3f,
                        panX = 0f,
                        panY = 0f,
                        zoom = 1f,
                        stylusOnlyMode = stylusOnlyMode,
                        allowTouchScrollPassThrough = true,
                        onPanZoom = { _, _, _, _, _ -> },
                        onStrokeCompleted = { pts ->
                            val tempId = "pending-inline-${++pendingSeq}"
                            val argb = inkColor.toArgb().toLong() and 0xFFFFFFFFL
                            val optimistic = StrokeGeometry.buildOptimisticRenderStroke(
                                tempId = tempId,
                                brush = "pen",
                                colorArgb = argb,
                                baseWidth = 3f,
                                points = pts,
                            )
                            strokes.add(optimistic)
                            scope.launch {
                                val persisted = withContext(Dispatchers.IO) {
                                    runCatching {
                                        client.ingestRawStroke(pageId, canvasId, "pen", argb, 3f, pts)
                                    }.getOrNull()
                                }
                                if (persisted != null) {
                                    val idx = strokes.indexOfFirst { it.strokeId == tempId }
                                    if (idx >= 0) {
                                        strokes[idx] = persisted.renderStroke
                                    } else {
                                        strokes.add(persisted.renderStroke)
                                    }
                                    onStrokePersisted()
                                } else {
                                    strokes.removeAll { it.strokeId == tempId }
                                }
                            }
                        },
                        onEraserMove = { wx, wy ->
                            scope.launch {
                                val erased = withContext(Dispatchers.IO) {
                                    runCatching {
                                        client.eraseStrokesAt(pageId, canvasId, wx, wy, 18f)
                                    }.getOrDefault(emptyList())
                                }
                                if (erased.isNotEmpty()) {
                                    strokes.removeAll { it.strokeId in erased }
                                    onStrokePersisted()
                                }
                            }
                        },
                    )
                }
            }
        }
    }
}
