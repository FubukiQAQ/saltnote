package com.saltnote.ui.screens

import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Bookmark
import androidx.compose.material.icons.rounded.BookmarkBorder
import androidx.compose.material.icons.rounded.ChevronLeft
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.automirrored.rounded.StickyNote2
import androidx.compose.material.icons.rounded.EditNote
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.Map
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.automirrored.rounded.ViewSidebar
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.saltnote.bridge.BacklinkOccurrence
import com.saltnote.bridge.MaterialBacklinkItem
import com.saltnote.bridge.NamedPageRangeDto
import com.saltnote.bridge.PdfAnchorInput
import com.saltnote.bridge.PdfAnnotationKindDto
import com.saltnote.ui.components.MaterialLinksPanel
import com.saltnote.ui.components.displayTitle
import com.saltnote.ui.i18n.LocalSaltStrings
import com.saltnote.ui.i18n.SaltV08BetaStrings
import com.saltnote.ui.platform.PdfRenderedPage
import com.saltnote.ui.platform.PlatformBackHandler
import com.saltnote.ui.platform.isDesktopPlatform
import com.saltnote.ui.state.PdfReaderState
import com.saltnote.ui.state.PdfEditNotice
import com.saltnote.ui.state.PdfParagraphOffsets
import com.saltnote.ui.state.PdfTool
import com.saltnote.ui.state.ReaderIssue
import com.saltnote.ui.state.ReaderPanel
import com.saltnote.ui.state.WindowTier
import com.saltnote.ui.state.resolveWindowTier
import com.saltnote.ui.theme.SaltContours
import com.saltnote.ui.theme.SaltTheme
import com.saltnote.ui.theme.saltTabularNums

private enum class ReaderDialog { Jump, Generate, SaveRange }

@Composable
internal fun PdfReaderScreen(
    state: PdfReaderState,
    onClose: () -> Unit,
    onOpenExternal: () -> Unit,
    onRebind: () -> Unit,
    onViewNewVersion: () -> Unit,
    onRetry: () -> Unit,
    onGenerate: (String) -> Unit,
    shortcutsEnabled: Boolean,
    stylusOnlyMode: Boolean = false,
    onOpenBacklinkNote: (MaterialBacklinkItem, BacklinkOccurrence?) -> Unit = { _, _ -> },
    onOpenBacklinkFlashcard: (MaterialBacklinkItem) -> Unit = {},
    onOpenBacklinkRecall: (MaterialBacklinkItem) -> Unit = {},
    onOpenAtlas: () -> Unit = {},
    onReviewCurrentPage: () -> Unit = {},
    onStartRecall: () -> Unit = {},
) {
    val labels = LocalSaltStrings.current.v08BetaStrings
    val edits = state.edits
    var noteEditor by remember(state) { mutableStateOf<PdfNoteEditor?>(null) }
    val showSticky = { noteEditor = PdfNoteEditor(edits.selection?.anchor ?: PdfAnchorInput.Page(state.pageIndex)) }
    val snackbar = remember(state) { SnackbarHostState() }
    LaunchedEffect(edits.noticeSequence) {
        val message = when (edits.notice) {
            PdfEditNotice.CitationCopied -> labels.citationCopied
            PdfEditNotice.Saved -> labels.saved
            PdfEditNotice.IndexPending -> labels.indexRefreshPending
            null -> return@LaunchedEffect
        }
        snackbar.showSnackbar(message)
    }
    var dialog by remember(state) { mutableStateOf<ReaderDialog?>(null) }
    var searchFocused by remember(state) { mutableStateOf(false) }
    var searchFocusRequest by remember(state) { mutableStateOf(0) }
    val focus = remember(state) { FocusRequester() }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val tier = resolveWindowTier(maxWidth.value)
        val expanded = tier == WindowTier.Expanded
        val compact = tier == WindowTier.Compact
        val panel = state.panel
        val back = {
            when {
                edits.navigationBlocked -> edits.stay()
                edits.draft != null -> edits.closeDraft()
                noteEditor != null -> noteEditor = null
                dialog != null -> dialog = null
                edits.selection != null -> edits.selection = null
                !state.dismissPanel(expanded) -> onClose()
            }
        }
        PlatformBackHandler(enabled = shortcutsEnabled, onBack = back)
        LaunchedEffect(expanded) { if (expanded) state.expandPagesPanel() }
        val hasDialog = dialog != null || noteEditor != null || edits.draft != null || edits.navigationBlocked
        LaunchedEffect(state, shortcutsEnabled, hasDialog, panel) {
            if (shortcutsEnabled && !hasDialog && panel != ReaderPanel.Search) focus.requestFocus()
        }
        Surface(
            Modifier.fillMaxSize().testTag("pdf-reader")
                .pointerInput(Unit) { awaitPointerEventScope { while (true) awaitPointerEvent() } }
                .onPreviewKeyEvent { event ->
                    if (!shortcutsEnabled || hasDialog || !isDesktopPlatform() || event.type != KeyEventType.KeyDown || searchFocused) {
                        return@onPreviewKeyEvent false
                    }
                    when {
                        event.key == Key.Escape -> back()
                        (event.isCtrlPressed || event.isMetaPressed) && event.key == Key.F && state.canSearch -> {
                            state.showPanel(ReaderPanel.Search)
                            searchFocusRequest++
                        }
                        (event.isCtrlPressed || event.isMetaPressed) && event.key == Key.Z -> {
                            if (event.isShiftPressed) edits.redo() else edits.undo()
                        }
                        event.isCtrlPressed || event.isMetaPressed -> return@onPreviewKeyEvent false
                        state.canPosition && (event.key == Key.DirectionLeft || event.key == Key.PageUp) -> state.flipPage(-1)
                        state.canPosition && (event.key == Key.DirectionRight || event.key == Key.PageDown) -> state.flipPage(1)
                        else -> return@onPreviewKeyEvent false
                    }
                    true
                }.focusRequester(focus).focusable(),
            color = MaterialTheme.colorScheme.background,
        ) {
            Column(Modifier.fillMaxSize()) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    ReaderIcon(Icons.AutoMirrored.Rounded.ArrowBack, labels.back, back)
                    Text(
                        state.material.material.displayTitle(), Modifier.weight(1f).padding(horizontal = 4.dp),
                        maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium,
                    )
                    if (!compact) ReaderPageControls(state, labels) { dialog = ReaderDialog.Jump }
                    ReaderIcon(Icons.Rounded.Search, labels.search, { state.togglePanel(ReaderPanel.Search) },
                        enabled = state.canSearch, selected = panel == ReaderPanel.Search)
                    val bookmarked = state.prefs.bookmarks.any { it.pageIndex == state.pageIndex }
                    if (!compact) {
                        ReaderIcon(if (bookmarked) Icons.Rounded.Bookmark else Icons.Rounded.BookmarkBorder,
                            if (bookmarked) labels.removeBookmark else labels.addBookmark, state::toggleBookmark,
                            enabled = state.canPosition, selected = bookmarked)
                        ReaderIcon(Icons.Rounded.Map, labels.openAtlas, onOpenAtlas, enabled = state.sourceHash != null)
                        ReaderIcon(Icons.Rounded.EditNote, labels.recallTitle, onStartRecall, enabled = state.sourceHash != null)
                        ReaderIcon(Icons.Rounded.AutoAwesome, labels.generate, { dialog = ReaderDialog.Generate }, state.canPosition)
                    }
                    ReaderIcon(Icons.AutoMirrored.Rounded.OpenInNew, labels.openExternal, onOpenExternal)
                }
                if (state.rendererReady) {
                    HorizontalDivider(color = SaltTheme.colors.hairlineDivider)
                    if (compact) {
                        val v4 = LocalSaltStrings.current.v4Strings
                        var toolsMenuExpanded by remember { mutableStateOf(false) }
                        val bookmarked = state.prefs.bookmarks.any { it.pageIndex == state.pageIndex }
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            ReaderIcon(Icons.AutoMirrored.Rounded.ViewSidebar, labels.pages, {
                                state.togglePanel(ReaderPanel.Pages)
                            }, enabled = state.canPosition, selected = state.canPosition && panel.isPagesPanel())
                            Spacer(Modifier.weight(1f))
                            // Priority measurement: 48dp prev + clickable counter + 48dp next never crushed on 360/390dp
                            ReaderPageControls(state, labels) { dialog = ReaderDialog.Jump }
                            Spacer(Modifier.weight(1f))
                            Box {
                                ReaderIcon(
                                    Icons.Rounded.MoreVert,
                                    v4.pdfToolsPanelTitle,
                                    { toolsMenuExpanded = true },
                                    selected = toolsMenuExpanded,
                                )
                                DropdownMenu(
                                    expanded = toolsMenuExpanded,
                                    onDismissRequest = { toolsMenuExpanded = false },
                                ) {
                                    DropdownMenuItem(
                                        text = { Text("${labels.zoomOut} (${(state.viewport.zoom * 100).toInt()}%)") },
                                        onClick = {
                                            state.updateViewport(state.viewport.zoom / 1.25f, state.viewport.centerX, state.viewport.centerY)
                                        },
                                    )
                                    DropdownMenuItem(
                                        text = { Text(labels.resetZoom) },
                                        onClick = {
                                            toolsMenuExpanded = false
                                            state.updateViewport(1f, 0.5f, 0.5f)
                                        },
                                    )
                                    DropdownMenuItem(
                                        text = { Text(labels.zoomIn) },
                                        onClick = {
                                            state.updateViewport(state.viewport.zoom * 1.25f, state.viewport.centerX, state.viewport.centerY)
                                        },
                                    )
                                    HorizontalDivider(color = SaltTheme.colors.hairlineDivider)
                                    DropdownMenuItem(
                                        text = { Text(labels.annotations) },
                                        enabled = state.canPosition,
                                        onClick = {
                                            toolsMenuExpanded = false
                                            state.togglePanel(ReaderPanel.Annotations)
                                        },
                                    )
                                    DropdownMenuItem(
                                        text = { Text(labels.relatedToPage) },
                                        enabled = state.canPosition,
                                        onClick = {
                                            toolsMenuExpanded = false
                                            state.togglePanel(ReaderPanel.Related)
                                            if (state.panel == ReaderPanel.Related) state.links.refresh()
                                        },
                                    )
                                    DropdownMenuItem(
                                        text = { Text(if (bookmarked) labels.removeBookmark else labels.addBookmark) },
                                        enabled = state.canPosition,
                                        onClick = {
                                            toolsMenuExpanded = false
                                            state.toggleBookmark()
                                        },
                                    )
                                    DropdownMenuItem(
                                        text = { Text(labels.openAtlas) },
                                        enabled = state.sourceHash != null,
                                        onClick = {
                                            toolsMenuExpanded = false
                                            onOpenAtlas()
                                        },
                                    )
                                    DropdownMenuItem(
                                        text = { Text(labels.recallTitle) },
                                        enabled = state.sourceHash != null,
                                        onClick = {
                                            toolsMenuExpanded = false
                                            onStartRecall()
                                        },
                                    )
                                    DropdownMenuItem(
                                        text = { Text(labels.generate) },
                                        enabled = state.canPosition,
                                        onClick = {
                                            toolsMenuExpanded = false
                                            dialog = ReaderDialog.Generate
                                        },
                                    )
                                }
                            }
                        }
                    } else {
                        Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                            ReaderIcon(Icons.AutoMirrored.Rounded.ViewSidebar, labels.pages, {
                                if (expanded) state.toggleRail() else state.togglePanel(ReaderPanel.Pages)
                            }, enabled = state.canPosition, selected = state.canPosition &&
                                if (expanded) state.showRail else panel == ReaderPanel.Pages || panel == ReaderPanel.Bookmarks)
                            ReaderIcon(Icons.AutoMirrored.Rounded.StickyNote2, labels.annotations, { state.togglePanel(ReaderPanel.Annotations) },
                                state.canPosition, selected = panel == ReaderPanel.Annotations)
                            ReaderIcon(Icons.Rounded.Link, labels.relatedToPage, {
                                state.togglePanel(ReaderPanel.Related)
                                if (state.panel == ReaderPanel.Related) state.links.refresh()
                            }, state.canPosition, selected = panel == ReaderPanel.Related)
                            Box(Modifier.weight(1f))
                            ReaderIcon(Icons.Rounded.Remove, labels.zoomOut,
                                { state.updateViewport(state.viewport.zoom / 1.25f, state.viewport.centerX, state.viewport.centerY) })
                            TextButton(
                                onClick = { state.updateViewport(1f, 0.5f, 0.5f) },
                                modifier = Modifier.heightIn(min = 48.dp).semantics { contentDescription = labels.resetZoom },
                            ) { Text("${(state.viewport.zoom * 100).toInt()}%", style = MaterialTheme.typography.labelMedium.saltTabularNums()) }
                            ReaderIcon(Icons.Rounded.Add, labels.zoomIn,
                                { state.updateViewport(state.viewport.zoom * 1.25f, state.viewport.centerX, state.viewport.centerY) })
                        }
                    }
                }
                HorizontalDivider(color = SaltTheme.colors.hairlineDivider)
                state.issue?.let { issue ->
                    ReaderIssueBanner(issue, labels, state.material.material.storageMode == "local_link",
                        onRebind, onViewNewVersion, onRetry)
                }
                if (state.prefsSaveFailed) {
                    Row(Modifier.padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(labels.prefsSaveFailed, Modifier.weight(1f), color = MaterialTheme.colorScheme.error)
                        TextButton(state::retrySave, Modifier.heightIn(min = 48.dp)) { Text(labels.retry) }
                    }
                }
                if (edits.showLocalLinkDisclosure) {
                    Row(Modifier.fillMaxWidth().background(SaltTheme.colors.energyEmerald.soft).padding(horizontal = 12.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Text(labels.localLinkSync, Modifier.weight(1f),
                            color = SaltTheme.colors.energyEmerald.onSoft, style = MaterialTheme.typography.bodySmall)
                        ReaderIcon(Icons.Rounded.Close, labels.close, edits::dismissDisclosure)
                    }
                }
                if (edits.overlayFailed) {
                    Row(Modifier.padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(labels.overlayFailed, Modifier.weight(1f))
                        TextButton(state::loadOverlay, Modifier.heightIn(min = 48.dp)) { Text(labels.retry) }
                    }
                }
                if (edits.draft == null) edits.sourceIssue?.let {
                    ReaderStudySourceIssue(it, labels, onRebind, state.material.material.storageMode == "local_link")
                }
                Box(Modifier.fillMaxWidth().weight(1f)) {
                    Row(Modifier.fillMaxSize()) {
                        if (!compact && state.canPosition &&
                            (expanded && state.showRail || !expanded && panel.isPagesPanel())
                        ) {
                            Surface(Modifier.fillMaxHeight().width(if (expanded) 176.dp else 220.dp),
                                color = SaltTheme.colors.surfaceSection) {
                                ReaderPages(
                                    state, labels, bookmarks = if (expanded) state.railBookmarks else panel == ReaderPanel.Bookmarks,
                                    onToggleBookmarks = {
                                        if (expanded) state.toggleRailBookmarks()
                                        else state.showPanel(if (panel == ReaderPanel.Bookmarks) ReaderPanel.Pages else ReaderPanel.Bookmarks)
                                    },
                                    onSaveRange = { dialog = ReaderDialog.SaveRange },
                                )
                            }
                        }
                        Box(Modifier.weight(1f).fillMaxHeight().background(SaltTheme.colors.surfaceSubtle),
                            contentAlignment = Alignment.Center) {
                            when {
                                state.loading -> Text(labels.loading)
                                state.renderFailed && state.renderedPage == null -> Text(labels.renderFailed)
                                !state.rendererReady -> Unit
                                else -> {
                                    ReaderAnnotatedViewport(state, labels, stylusOnlyMode, showSticky)
                                    if (state.renderedPage == null) Text(labels.loadingPage)
                                }
                            }
                        }
                        if (!compact && (panel in setOf(ReaderPanel.Text, ReaderPanel.Search, ReaderPanel.Annotations, ReaderPanel.Related))) {
                            Surface(Modifier.fillMaxHeight().width(if (expanded) 304.dp else 248.dp),
                                color = SaltTheme.colors.surfaceSection) {
                                ReaderPanelContents(
                                    state, labels, searchFocusRequest, { searchFocused = it },
                                    onOpenBacklinkNote = onOpenBacklinkNote,
                                    onOpenBacklinkFlashcard = onOpenBacklinkFlashcard,
                                    onOpenBacklinkRecall = onOpenBacklinkRecall,
                                    onReviewCurrentPage = onReviewCurrentPage,
                                    onStartRecall = onStartRecall,
                                )
                            }
                        }
                    }
                    if (compact && panel != null) {
                        Surface(
                            Modifier.align(Alignment.BottomCenter).fillMaxWidth().fillMaxHeight(0.6f)
                                .testTag("pdf-reader-sheet"),
                            shape = SaltContours.Section,
                            color = SaltTheme.colors.surfaceSection,
                            shadowElevation = 8.dp,
                        ) {
                            Column {
                                Row(Modifier.fillMaxWidth().padding(start = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                                    TextButton({ state.showPanel(ReaderPanel.Pages) },
                                        Modifier.weight(1f).heightIn(min = 48.dp).semantics { selected = panel.isPagesPanel() }) {
                                        Text(labels.pages, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                    TextButton({ state.showPanel(ReaderPanel.Text) },
                                        Modifier.weight(1f).heightIn(min = 48.dp).semantics { selected = panel == ReaderPanel.Text }) {
                                        Text(labels.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                    ReaderIcon(Icons.AutoMirrored.Rounded.StickyNote2, labels.annotations, { state.showPanel(ReaderPanel.Annotations) },
                                        selected = panel == ReaderPanel.Annotations)
                                    ReaderIcon(Icons.Rounded.Link, labels.relatedToPage, {
                                        state.showPanel(ReaderPanel.Related)
                                        state.links.refresh()
                                    }, selected = panel == ReaderPanel.Related)
                                    ReaderIcon(Icons.Rounded.Search, labels.search, { state.showPanel(ReaderPanel.Search) },
                                        enabled = state.canSearch, selected = panel == ReaderPanel.Search)
                                    ReaderIcon(Icons.Rounded.Close, labels.close, { state.showPanel(null) })
                                }
                                if (panel.isPagesPanel()) {
                                    ReaderPages(
                                        state, labels, bookmarks = panel == ReaderPanel.Bookmarks,
                                        onToggleBookmarks = {
                                            state.showPanel(if (panel == ReaderPanel.Bookmarks) ReaderPanel.Pages else ReaderPanel.Bookmarks)
                                        },
                                        onSaveRange = { dialog = ReaderDialog.SaveRange },
                                    )
                                } else {
                                    ReaderPanelContents(
                                        state, labels, searchFocusRequest, { searchFocused = it },
                                        onOpenBacklinkNote = onOpenBacklinkNote,
                                        onOpenBacklinkFlashcard = onOpenBacklinkFlashcard,
                                        onOpenBacklinkRecall = onOpenBacklinkRecall,
                                        onReviewCurrentPage = onReviewCurrentPage,
                                        onStartRecall = onStartRecall,
                                    )
                                }
                            }
                        }
                    }
                    SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter))
                }
                ReaderSelectionActions(state, labels) { noteEditor = it }
                if (state.rendererReady) {
                    ReaderAnnotationDock(state, labels, showSticky) {
                        edits.selectTool(PdfTool.Browse)
                        state.togglePanel(ReaderPanel.Text)
                    }
                }
            }
        }
        if (edits.navigationBlocked) ReaderPendingWritesDialog(state, labels)
        noteEditor?.let { ReaderNoteDialog(state, it, labels) { noteEditor = null } }
        edits.draft?.let { ReaderStudyDraftDialog(state, it, labels, onRebind) }
        dialog?.let { kind ->
            ReaderPageDialog(kind, state, labels, onDismiss = { dialog = null }, onGenerate = onGenerate)
        }
    }
}

@Composable
private fun ReaderIcon(
    image: ImageVector,
    label: String,
    onClick: () -> Unit,
    enabled: Boolean = true,
    selected: Boolean? = null,
) {
    IconButton(
        onClick, Modifier.size(48.dp).semantics { if (selected != null) this.selected = selected }, enabled = enabled,
    ) { Icon(image, label, tint = if (selected == true) SaltTheme.colors.energyEmerald.core else androidx.compose.ui.graphics.Color.Unspecified) }
}

@Composable
private fun ReaderPageControls(state: PdfReaderState, labels: SaltV08BetaStrings, onJump: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        ReaderIcon(Icons.Rounded.ChevronLeft, labels.previousPage, { state.flipPage(-1) },
            state.canPosition && state.pageIndex > 0)
        TextButton(onJump, Modifier.heightIn(min = 48.dp).testTag("pdf-page-counter")
            .semantics { contentDescription = labels.jumpToPage }, enabled = state.canPosition) {
            Text(
                if (state.pageCount > 0) "${state.pageIndex + 1} / ${state.pageCount}" else "–",
                maxLines = 1,
                style = MaterialTheme.typography.labelMedium.saltTabularNums(),
            )
        }
        ReaderIcon(Icons.Rounded.ChevronRight, labels.nextPage, { state.flipPage(1) },
            state.canPosition && state.pageIndex + 1 < state.pageCount)
    }
}

private fun ReaderPanel?.isPagesPanel() = this == ReaderPanel.Pages || this == ReaderPanel.Bookmarks

@Composable
private fun ReaderPages(
    state: PdfReaderState,
    labels: SaltV08BetaStrings,
    bookmarks: Boolean,
    onToggleBookmarks: () -> Unit,
    onSaveRange: () -> Unit,
) {
    val list = rememberLazyListState()
    val bookmarkedPages = state.prefs.bookmarks.map { it.pageIndex }
    val count = if (bookmarks) bookmarkedPages.size else state.pageCount
    if (!bookmarks) LaunchedEffect(state.pageIndex) {
        if (state.pageIndex !in list.layoutInfo.visibleItemsInfo.map { it.index }) list.scrollToItem(state.pageIndex)
    }
    Column(Modifier.fillMaxSize().testTag("pdf-reader-pages")) {
        FlowRow(Modifier.fillMaxWidth().padding(horizontal = 4.dp)) {
            TextButton(onToggleBookmarks,
                Modifier.heightIn(min = 48.dp).semantics { selected = bookmarks }) {
                Text(if (bookmarks) labels.pages else labels.bookmarks)
            }
            if (bookmarks) {
                ReaderIcon(Icons.Rounded.Add, labels.saveRange, onSaveRange)
            }
        }
        LazyColumn(state = list, modifier = Modifier.fillMaxWidth().weight(1f)) {
            if (bookmarks && count == 0) item { Text(labels.noBookmarks, Modifier.padding(12.dp)) }
            items(count, key = { if (bookmarks) bookmarkedPages[it] else it }) { index ->
                val page = if (bookmarks) bookmarkedPages[index] else index
                val thumbnail = if (state.foreground && state.thumbnailsReady) {
                    val image by produceState<PdfRenderedPage?>(null, state, page) {
                        value = state.thumbnailPage(page, 136)
                    }
                    image
                } else null
                val selected = page == state.pageIndex
                val energy = SaltTheme.colors.energyEmerald
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 76.dp)
                        .background(if (selected) energy.soft else SaltTheme.colors.surfaceSection)
                        .selectable(selected, role = Role.Tab) { state.jumpTo(page) }.padding(horizontal = 8.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(Modifier.size(52.dp, 68.dp), contentAlignment = Alignment.Center) {
                        thumbnail?.let { Image(it.bitmap, null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit) }
                    }
                    Text(labels.pageLabel.replace("{page}", (page + 1).toString()), Modifier.weight(1f),
                        color = if (selected) energy.onSoft else MaterialTheme.colorScheme.onSurface,
                        style = MaterialTheme.typography.labelMedium.saltTabularNums())
                    if (page in bookmarkedPages) Icon(Icons.Rounded.Bookmark, labels.bookmarks, Modifier.size(18.dp))
                }
            }
            if (bookmarks && state.prefs.namedRanges.isNotEmpty()) {
                item { Text(labels.namedRanges, Modifier.padding(8.dp), style = MaterialTheme.typography.titleSmall) }
                items(state.prefs.namedRanges, key = { "range:${it.name}" }) { range ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        TextButton({ range.ranges.firstOrNull()?.let { state.jumpTo(it.startPage) } },
                            Modifier.weight(1f).heightIn(min = 48.dp)) {
                            Text("${range.name} · ${range.inputValue()}", maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        ReaderIcon(Icons.Rounded.Close, labels.removeRange, { state.removeRange(range.name) })
                    }
                }
            }
        }
    }
}

@Composable
private fun ReaderPanelContents(
    state: PdfReaderState,
    labels: SaltV08BetaStrings,
    searchFocusRequest: Int,
    onSearchFocus: (Boolean) -> Unit,
    onOpenBacklinkNote: (MaterialBacklinkItem, BacklinkOccurrence?) -> Unit,
    onOpenBacklinkFlashcard: (MaterialBacklinkItem) -> Unit,
    onOpenBacklinkRecall: (MaterialBacklinkItem) -> Unit,
    onReviewCurrentPage: () -> Unit,
    onStartRecall: () -> Unit,
) {
    if (state.panel == ReaderPanel.Related) {
        MaterialLinksPanel(
            state = state.links,
            labels = labels,
            allowPageScope = state.canPosition,
            inkLayerVisible = state.showInkLayer,
            onToggleInkLayer = state::toggleInkLayer,
            onOpenNote = onOpenBacklinkNote,
            onOpenFlashcard = onOpenBacklinkFlashcard,
            onOpenAnnotation = { item ->
                state.focusBacklinkAnnotation(item.objectId, item.occurrences.firstOrNull()?.pageIndex)
            },
            onOpenInkPage = { item ->
                item.occurrences.firstOrNull()?.pageIndex?.let(state::jumpTo)
            },
            onOpenRecall = onOpenBacklinkRecall,
            allowPrivateToggle = state.material.pageIsPrivate,
            footerActions = {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    TextButton(
                        onClick = onReviewCurrentPage,
                        enabled = state.canPosition,
                        modifier = Modifier.heightIn(min = 48.dp).testTag("related-review-page-btn"),
                    ) { Text(labels.atlasReviewThisPage) }
                    TextButton(
                        onClick = onStartRecall,
                        enabled = state.canPosition,
                        modifier = Modifier.heightIn(min = 48.dp).testTag("related-start-recall-btn"),
                    ) { Text(labels.atlasStartRecall) }
                }
            },
        )
    } else if (state.panel == ReaderPanel.Annotations) {
        ReaderAnnotationsPanel(state, labels)
    } else if (state.panel == ReaderPanel.Text) {
        val paragraphs = state.pageText?.pageText?.paragraphs.orEmpty()
        val list = rememberLazyListState()
        val offsets = remember(paragraphs) { PdfParagraphOffsets(paragraphs) }
        val persisted = remember(state.pageText, state.edits.annotations) {
            state.edits.annotations.filter { it.kind == PdfAnnotationKindDto.ParagraphHighlight }.mapNotNull(state::paragraphId).toSet()
        }
        LaunchedEffect(state.pageIndex, state.paragraphFocusSequence, paragraphs) {
            list.scrollToItem(paragraphs.indexOfFirst { it.paragraphId == state.highlightedParagraphId }.coerceAtLeast(0))
        }
        Column(Modifier.fillMaxSize().testTag("pdf-reader-text").padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(labels.text, style = MaterialTheme.typography.titleSmall)
            val issue = state.textIssue
            when {
                issue != null -> Text(issue.label(labels))
                state.pageText == null -> Text(labels.loadingText)
                else -> SelectionContainer {
                    LazyColumn(state = list, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(paragraphs, key = { it.paragraphId }) { paragraph ->
                            val selected = paragraph.paragraphId == state.highlightedParagraphId
                            val energy = SaltTheme.colors.energyEmerald
                            val highlighted = selected || paragraph.paragraphId in persisted
                            val selectedText = offsets.textAt(paragraph)
                            Text(
                                selectedText ?: paragraph.text,
                                Modifier.fillMaxWidth().heightIn(min = 48.dp).background(
                                    if (highlighted) energy.soft else SaltTheme.colors.surfaceSection, SaltContours.Chip,
                                ).testTag("pdf-paragraph-${paragraph.paragraphId}").semantics { this.selected = selected }
                                    .clickable(enabled = selectedText != null, role = Role.Button) {
                                        selectedText?.let { state.selectParagraph(paragraph, it) }
                                    }.padding(8.dp),
                                color = if (highlighted) energy.onSoft else MaterialTheme.colorScheme.onSurface,
                                style = MaterialTheme.typography.bodyMedium,
                            )
                        }
                    }
                }
            }
        }
    } else {
        val focus = remember { FocusRequester() }
        DisposableEffect(Unit) { onDispose { onSearchFocus(false) } }
        LazyColumn(
            Modifier.fillMaxSize().testTag("pdf-reader-search").padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            item {
                LaunchedEffect(searchFocusRequest) { if (searchFocusRequest > 0) focus.requestFocus() }
                OutlinedTextField(state.query, { state.query = it }, Modifier.fillMaxWidth().focusRequester(focus)
                    .onFocusChanged { onSearchFocus(it.hasFocus) },
                    label = { Text(labels.searchQuery) }, singleLine = true)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    Button(state::startSearch, Modifier.heightIn(min = 48.dp),
                        enabled = state.query.isNotBlank() && !state.searching) { Text(labels.search) }
                    if (state.searching) TextButton(state::cancelSearch, Modifier.heightIn(min = 48.dp)) { Text(labels.cancelSearch) }
                    if (state.canContinueSearch) {
                        TextButton(state::continueSearch, Modifier.heightIn(min = 48.dp)) { Text(labels.continueSearch) }
                    }
                }
            }
            item {
                val progress = state.searchProgress
                val pages = state.pagesSearched + (progress?.pagesSearched ?: 0)
                if (state.searching || pages > 0) Text(labels.pagesSearched.replace("{count}", pages.toString()))
                state.searchIssue?.let { Text(if (it == ReaderIssue.Failed) labels.searchFailed else it.label(labels)) }
                if (state.searchCancelled) Text(labels.searchCancelled)
                if (state.unextractablePages.isNotEmpty()) Text(labels.unextractablePages.replace("{pages}", pageNumbers(state.unextractablePages)))
                if (state.skippedBudgetPages.isNotEmpty()) Text(labels.skippedPages.replace("{pages}", pageNumbers(state.skippedBudgetPages)))
                progress?.let {
                    if (it.unextractablePageCount > 0) Text(labels.unextractableCount.replace("{count}", it.unextractablePageCount.toString()))
                    if (it.skippedBudgetPageCount > 0) Text(labels.skippedCount.replace("{count}", it.skippedBudgetPageCount.toString()))
                }
                if (pages > 0 && !state.searching && state.hits.isEmpty()) Text(labels.searchNoHits)
            }
            items(state.hits) { hit ->
                TextButton({ state.jumpToHit(hit) }, Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                    Column(Modifier.fillMaxWidth()) {
                        Text(labels.pageLabel.replace("{page}", (hit.pageIndex + 1).toString()),
                            style = MaterialTheme.typography.labelLarge.saltTabularNums())
                        Text(hit.excerpt, style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
        }
    }
}

private fun pageNumbers(pages: List<Int>) = pages.joinToString(", ") { (it + 1).toString() }

@Composable
private fun ReaderPageDialog(
    kind: ReaderDialog, state: PdfReaderState, labels: SaltV08BetaStrings,
    onDismiss: () -> Unit, onGenerate: (String) -> Unit,
) {
    var first by remember(kind) { mutableStateOf((state.pageIndex + 1).toString()) }
    var last by remember(kind) { mutableStateOf(first) }
    var name by remember(kind) { mutableStateOf("") }
    val start = first.toIntOrNull()?.takeIf { it in 1..state.pageCount }
    val end = last.toIntOrNull()?.takeIf { start != null && it in start..state.pageCount }
    val numbers = KeyboardOptions(keyboardType = KeyboardType.Number)
    val title = when (kind) {
        ReaderDialog.Jump -> labels.jumpToPage
        ReaderDialog.Generate -> labels.generateRange
        ReaderDialog.SaveRange -> labels.saveRange
    }
    AlertDialog(
        onDismissRequest = onDismiss, title = { Text(title) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (kind == ReaderDialog.SaveRange) {
                    OutlinedTextField(name, { name = it.take(120) }, label = { Text(labels.rangeName) }, singleLine = true)
                }
                OutlinedTextField(first, { first = it }, label = { Text(if (kind == ReaderDialog.Jump) labels.pageNumber else labels.firstPage) },
                    singleLine = true, keyboardOptions = numbers)
                if (kind != ReaderDialog.Jump) {
                    OutlinedTextField(last, { last = it }, label = { Text(labels.lastPage) }, singleLine = true, keyboardOptions = numbers)
                }
                if (kind == ReaderDialog.Generate && state.prefs.namedRanges.isNotEmpty()) {
                    Text(labels.namedRanges, style = MaterialTheme.typography.titleSmall)
                    state.prefs.namedRanges.forEach { range ->
                        TextButton({
                            onDismiss()
                            onGenerate(range.inputValue())
                        }, Modifier.heightIn(min = 48.dp)) { Text("${range.name} · ${range.inputValue()}") }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    onDismiss()
                    when (kind) {
                        ReaderDialog.Jump -> state.jumpTo(requireNotNull(start) - 1)
                        ReaderDialog.Generate -> onGenerate(rangeInput(requireNotNull(start), requireNotNull(end)))
                        ReaderDialog.SaveRange -> state.saveRange(name.trim(), requireNotNull(start) - 1, requireNotNull(end) - 1)
                    }
                },
                enabled = start != null && (kind == ReaderDialog.Jump || end != null) &&
                    (kind != ReaderDialog.SaveRange || name.isNotBlank()),
                modifier = Modifier.heightIn(min = 48.dp),
            ) { Text(when (kind) {
                ReaderDialog.Jump -> labels.go
                ReaderDialog.Generate -> labels.continueAction
                ReaderDialog.SaveRange -> labels.saveRange
            }) }
        },
        dismissButton = { TextButton(onDismiss, Modifier.heightIn(min = 48.dp)) { Text(labels.cancel) } },
    )
}

private fun NamedPageRangeDto.inputValue() = ranges.joinToString(",") { rangeInput(it.startPage + 1, it.endPage + 1) }
private fun rangeInput(start: Int, end: Int) = if (start == end) start.toString() else "$start-$end"

@Composable
private fun ReaderIssueBanner(
    issue: ReaderIssue, labels: SaltV08BetaStrings, localLink: Boolean,
    onRebind: () -> Unit, onViewNewVersion: () -> Unit, onRetry: () -> Unit,
) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp)) {
        Text(issue.label(labels), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (issue == ReaderIssue.VersionChanged) {
                TextButton(onViewNewVersion, Modifier.heightIn(min = 48.dp)) { Text(labels.viewNewVersion) }
            }
            if (localLink && issue in listOf(ReaderIssue.MissingFile, ReaderIssue.VersionChanged, ReaderIssue.PermissionDenied)) {
                TextButton(onRebind, Modifier.heightIn(min = 48.dp)) {
                    Text(if (issue == ReaderIssue.VersionChanged) labels.rebindOriginal else labels.rebind)
                }
            }
            if (issue == ReaderIssue.VaultAssetPending || issue == ReaderIssue.Failed) {
                TextButton(onRetry, Modifier.heightIn(min = 48.dp)) { Text(labels.retry) }
            }
        }
    }
}

internal fun ReaderIssue.label(l: SaltV08BetaStrings) = when (this) {
    ReaderIssue.MissingFile -> l.missingFile
    ReaderIssue.VaultAssetPending -> l.assetPending
    ReaderIssue.VersionChanged -> l.versionChanged
    ReaderIssue.Encrypted -> l.encrypted
    ReaderIssue.Corrupted -> l.corrupted
    ReaderIssue.TooLarge -> l.tooLarge
    ReaderIssue.PermissionDenied -> l.permissionDenied
    ReaderIssue.PageCountMismatch -> l.pageCountMismatch
    ReaderIssue.NoTextLayer -> l.noTextLayer
    ReaderIssue.PageUnavailable -> l.pageUnavailable
    ReaderIssue.NotFound -> l.notFound
    ReaderIssue.SearchQueryTooLong -> l.searchQueryTooLong
    ReaderIssue.Failed -> l.readerFailed
}
