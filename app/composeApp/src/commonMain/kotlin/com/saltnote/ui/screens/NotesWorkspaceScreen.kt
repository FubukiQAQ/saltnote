package com.saltnote.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.MenuOpen
import androidx.compose.material.icons.automirrored.rounded.Subject
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Draw
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Fullscreen
import androidx.compose.material.icons.rounded.FullscreenExit
import androidx.compose.material.icons.rounded.Inbox
import androidx.compose.material.icons.rounded.Flag
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.LocalOffer
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.LockOpen
import androidx.compose.material.icons.rounded.Menu
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.saltnote.bridge.PageSummaryDto
import com.saltnote.ui.components.CompactCanvasPreview
import com.saltnote.ui.components.DocumentEditorView
import com.saltnote.ui.components.DualCanvasView
import com.saltnote.ui.components.LocalSaltCompactBottomBarInset
import com.saltnote.ui.components.PageMaterialsView
import com.saltnote.ui.components.RelatedSparksStrip
import com.saltnote.ui.components.SaltAssistChip
import com.saltnote.ui.components.SaltCompactSurface
import com.saltnote.ui.components.SaltFilterChip
import com.saltnote.ui.components.SaltFloatingPill
import com.saltnote.ui.components.SaltHairlineDivider
import com.saltnote.ui.components.SaltHaloCrystalOverlay
import com.saltnote.ui.components.SaltPanelDurationMs
import com.saltnote.ui.components.SaltSegment
import com.saltnote.ui.components.SaltSegmentedPill
import com.saltnote.ui.components.SaltTrayDrawer
import com.saltnote.ui.components.SidebarAllMaterialsView
import com.saltnote.ui.components.displayTitle
import com.saltnote.ui.components.parseDocumentOutlineHeadings
import com.saltnote.ui.components.saltPanelEnter
import com.saltnote.ui.components.saltPanelExit
import com.saltnote.ui.i18n.LocalSaltStrings
import com.saltnote.ui.platform.formatUtcTimestamp
import com.saltnote.ui.state.DocumentLayoutMode
import com.saltnote.ui.state.DocumentSaveStatus
import com.saltnote.ui.state.EditorViewMode
import com.saltnote.ui.state.NotesInspectorTab
import com.saltnote.ui.state.SaltAppState
import com.saltnote.ui.state.WindowTier
import com.saltnote.ui.state.resolveInspectorPaneLayout
import com.saltnote.ui.theme.SaltContours
import com.saltnote.ui.theme.SaltEnergyPair
import com.saltnote.ui.theme.SaltMotion
import com.saltnote.ui.theme.SaltTheme
import com.saltnote.ui.theme.saltTabularNums

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NotesWorkspaceScreen(
    state: SaltAppState,
    windowTier: WindowTier,
    externalHeaderStartInset: Dp = 0.dp,
    externalLeftInset: Dp = 0.dp,
) {
    val strings = LocalSaltStrings.current
    val labels = strings.v05BetaStrings
    val isCompact = windowTier == WindowTier.Compact
    val isMedium = windowTier == WindowTier.Medium
    val isWideScreen = !isCompact

    var showNewPageDialog by remember { mutableStateOf(false) }
    var showSidebarOnCompact by remember { mutableStateOf(false) }
    var showTagManagerDialog by remember { mutableStateOf(false) }
    var showHeaderOverflow by remember { mutableStateOf(false) }
    var pendingDeletePage by remember { mutableStateOf<Pair<String, String>?>(null) }

    val allVaultTags = remember(state.pages.toList()) {
        state.pages.flatMap { it.meta.tags }.distinct().sorted()
    }
    val unprocessedInboxCount = remember(state.inboxItems.toList()) {
        state.inboxItems.count { it.state == "unprocessed" }
    }

    LaunchedEffect(windowTier) {
        if (isWideScreen && !state.sidebarAutoResolved) {
            state.showVaultSidebar = windowTier == WindowTier.Expanded
            state.sidebarAutoResolved = true
        }
        if (isMedium && state.showVaultSidebar && state.showSaltTray) {
            state.showSaltTray = false
        }
    }

    val showWideSidebar = isWideScreen && !state.isImmersiveEditorMode && state.showVaultSidebar
    val showWideTray = isWideScreen && !state.isImmersiveEditorMode && state.showSaltTray

    val sidebarWidth = if (isMedium) 264.dp else 284.dp
    val active = state.activePage
    val isCanvasOverlayMode = active != null && state.editorMode == EditorViewMode.Canvas

    val canvasTopChromeInset by animateDpAsState(
        targetValue = when {
            state.isImmersiveEditorMode -> 0.dp
            isCompact -> 54.dp
            else -> 56.dp
        },
        animationSpec = tween(SaltPanelDurationMs, easing = FastOutSlowInEasing),
    )
    val canvasLeftChromeInset by animateDpAsState(
        targetValue = when {
            state.isImmersiveEditorMode || !isWideScreen -> 0.dp
            showWideSidebar -> externalLeftInset + sidebarWidth + 12.dp
            else -> externalLeftInset
        },
        animationSpec = tween(SaltPanelDurationMs, easing = FastOutSlowInEasing),
    )
    val canvasRightChromeInset by animateDpAsState(
        targetValue = when {
            state.isImmersiveEditorMode || !isWideScreen -> 0.dp
            showWideTray -> 312.dp
            else -> 0.dp
        },
        animationSpec = tween(SaltPanelDurationMs, easing = FastOutSlowInEasing),
    )

    val workspaceHeaderOverlay: @Composable (Modifier, Dp, Dp, Dp) -> Unit = { headerModifier, startPadding, endPadding, topPadding ->
        AnimatedVisibility(
            visible = !state.isImmersiveEditorMode,
            enter = expandVertically(
                animationSpec = tween(240, easing = FastOutSlowInEasing),
                expandFrom = Alignment.Top,
            ) + fadeIn(tween(190, easing = FastOutSlowInEasing)),
            exit = shrinkVertically(
                animationSpec = tween(240, easing = FastOutSlowInEasing),
                shrinkTowards = Alignment.Top,
            ) + fadeOut(tween(180, easing = FastOutSlowInEasing)),
            modifier = headerModifier,
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                val parkedReturn = state.materialStudyState.pendingReaderReturn
                if (parkedReturn != null) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = startPadding, vertical = 4.dp)
                            .background(SaltTheme.colors.energyEmerald.soft, SaltContours.Chip)
                            .padding(horizontal = 10.dp, vertical = 2.dp)
                            .testTag("back-to-reader-banner"),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        TextButton(
                            onClick = state::returnToParkedPdfReader,
                            modifier = Modifier.weight(1f).testTag("back-to-reader-button"),
                        ) {
                            Icon(
                                Icons.AutoMirrored.Rounded.ArrowBack,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp),
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                "${strings.v08BetaStrings.backToReader} · ${
                                    strings.v08BetaStrings.pageLabel.replace("{page}", (parkedReturn.pageIndex + 1).toString())
                                }",
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        IconButton(
                            onClick = state.materialStudyState::clearPendingReaderReturn,
                            modifier = Modifier.size(48.dp),
                        ) {
                            Icon(Icons.Rounded.Close, strings.v08BetaStrings.close, modifier = Modifier.size(18.dp))
                        }
                    }
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(SaltTheme.colors.paper)
                        .padding(
                            start = startPadding,
                            end = endPadding,
                            top = topPadding,
                            bottom = if (isCanvasOverlayMode) 6.dp else 8.dp,
                        ),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(if (isCompact) 6.dp else 10.dp),
            ) {
                Surface(
                    shape = SaltContours.Control,
                    color = SaltTheme.colors.paper,
                    border = BorderStroke(1.dp, SaltTheme.colors.divider),
                    modifier = Modifier.weight(1f),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(40.dp)
                            .padding(horizontal = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        IconButton(
                            onClick = {
                                if (isWideScreen) {
                                    state.toggleVaultSidebarInNotes(isMedium = isMedium)
                                } else {
                                    showSidebarOnCompact = !showSidebarOnCompact
                                }
                            },
                            modifier = Modifier.size(32.dp),
                        ) {
                            val sidebarVisible = if (isWideScreen) state.showVaultSidebar else showSidebarOnCompact
                            Icon(
                                imageVector = if (sidebarVisible) Icons.AutoMirrored.Rounded.MenuOpen else Icons.Rounded.Menu,
                                contentDescription = strings.toggleSidebarDesc,
                                tint = SaltTheme.colors.secondary,
                                modifier = Modifier.size(18.dp),
                            )
                        }

                        if (active != null) {
                            var titleDraft by remember(active.meta.pageId) {
                                mutableStateOf(active.meta.title)
                            }
                            LaunchedEffect(active.meta.pageId, active.meta.title) {
                                if (active.meta.title != titleDraft) {
                                    titleDraft = active.meta.title
                                }
                            }
                            BasicTextField(
                                value = titleDraft,
                                onValueChange = {
                                    titleDraft = it
                                    state.updatePageTitle(it)
                                },
                                singleLine = true,
                                textStyle = SaltTheme.textStyles.uiTitle.copy(
                                    color = SaltTheme.colors.title,
                                ),
                                cursorBrush = SolidColor(SaltTheme.colors.link),
                                modifier = Modifier
                                    .weight(1f)
                                    .padding(end = 6.dp),
                            )

                            if (!isCompact && state.editorMode == EditorViewMode.Document) {
                                val v4 = strings.v4Strings
                                val saveStatus = state.documentSaveStatus
                                if (saveStatus != DocumentSaveStatus.Idle) {
                                    val statusText = when (saveStatus) {
                                        DocumentSaveStatus.Saving -> v4.saveStatusSaving
                                        DocumentSaveStatus.SavedLocal -> v4.saveStatusLocalSaved
                                        DocumentSaveStatus.Failed -> "${v4.saveStatusFailed} · ${v4.retryAction}"
                                        DocumentSaveStatus.Idle -> ""
                                    }
                                    val statusColor = when (saveStatus) {
                                        DocumentSaveStatus.Failed -> SaltTheme.colors.error
                                        DocumentSaveStatus.Saving -> SaltTheme.colors.caution
                                        else -> SaltTheme.colors.tertiary
                                    }
                                    Text(
                                        text = statusText,
                                        style = SaltTheme.textStyles.meta,
                                        color = statusColor,
                                        maxLines = 1,
                                        modifier = Modifier
                                            .clip(SaltContours.Micro)
                                            .then(
                                                if (saveStatus == DocumentSaveStatus.Failed) {
                                                    Modifier.clickable { state.retrySavePendingDocument() }
                                                } else Modifier,
                                            )
                                            .padding(horizontal = 6.dp, vertical = 2.dp),
                                    )
                                }
                            }

                            if (active.meta.isPrivate) {
                                Icon(
                                    imageVector = Icons.Rounded.Lock,
                                    contentDescription = strings.privateLabel,
                                    tint = SaltTheme.colors.error,
                                    modifier = Modifier
                                        .padding(end = 6.dp)
                                        .size(15.dp),
                                )
                            }
                        } else {
                            Text(
                                text = strings.selectOrCreateNote,
                                style = SaltTheme.textStyles.uiBody,
                                color = SaltTheme.colors.tertiary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier
                                    .weight(1f)
                                    .padding(end = 8.dp),
                            )
                        }
                    }
                }

                if (active != null) {
                    SaltSegment(
                        options = listOf(
                            EditorViewMode.Canvas to strings.modeCanvas,
                            EditorViewMode.Document to if (isCompact) labels.modeDocumentCompact else strings.modeDocument,
                            EditorViewMode.Materials to if (isCompact) labels.modeMaterialsCompact else labels.modeMaterials,
                        ),
                        selected = state.editorMode,
                        onSelect = state::selectEditorMode,
                        compact = isCompact,
                    )

                    Surface(
                        shape = SaltContours.Control,
                        color = SaltTheme.colors.paper,
                        border = BorderStroke(1.dp, SaltTheme.colors.divider),
                    ) {
                        Row(
                            modifier = Modifier
                                .height(40.dp)
                                .padding(horizontal = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            if (state.editorMode != EditorViewMode.Materials) {
                                IconButton(
                                    onClick = {
                                        if (state.editorMode == EditorViewMode.Canvas) {
                                            state.isCanvasFocusMode = !state.isCanvasFocusMode
                                        } else {
                                            state.isDocumentLargeScreenMode = !state.isDocumentLargeScreenMode
                                        }
                                    },
                                    modifier = Modifier.size(32.dp),
                                ) {
                                    Icon(
                                        imageVector = if (state.isImmersiveEditorMode) Icons.Rounded.FullscreenExit else Icons.Rounded.Fullscreen,
                                        contentDescription = if (state.editorMode == EditorViewMode.Canvas) {
                                            strings.focusMode
                                        } else {
                                            strings.largeScreenMode
                                        },
                                        tint = SaltTheme.colors.secondary,
                                        modifier = Modifier.size(18.dp),
                                    )
                                }
                            }

                            if (isWideScreen && state.editorMode == EditorViewMode.Document) {
                                IconButton(
                                    onClick = { state.toggleNotesInspector() },
                                    modifier = Modifier.size(32.dp),
                                ) {
                                    Icon(
                                        imageVector = Icons.AutoMirrored.Rounded.Subject,
                                        contentDescription = strings.v4Strings.inspectorOutlineTab,
                                        tint = if (state.showNotesInspector) SaltTheme.colors.link else SaltTheme.colors.secondary,
                                        modifier = Modifier.size(18.dp),
                                    )
                                }
                            }

                            if (isWideScreen) {
                                val trayIconTint by animateColorAsState(
                                    targetValue = if (state.showSaltTray) {
                                        SaltTheme.colors.link
                                    } else {
                                        SaltTheme.colors.secondary
                                    },
                                    animationSpec = tween(200),
                                )
                                IconButton(
                                    onClick = {
                                        state.toggleSaltTrayInNotes(isMedium = isMedium)
                                    },
                                    modifier = Modifier.size(32.dp),
                                ) {
                                    if (unprocessedInboxCount > 0) {
                                        BadgedBox(
                                            badge = {
                                                Badge { Text(unprocessedInboxCount.toString()) }
                                            },
                                        ) {
                                            Icon(
                                                imageVector = Icons.Rounded.Inbox,
                                                contentDescription = strings.saltTrayTitle,
                                                tint = trayIconTint,
                                                modifier = Modifier.size(18.dp),
                                            )
                                        }
                                    } else {
                                        Icon(
                                            imageVector = Icons.Rounded.Inbox,
                                            contentDescription = strings.saltTrayTitle,
                                            tint = trayIconTint,
                                            modifier = Modifier.size(18.dp),
                                        )
                                    }
                                }
                            }

                            Box {
                                IconButton(
                                    onClick = { showHeaderOverflow = true },
                                    modifier = Modifier.size(32.dp),
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.MoreVert,
                                        contentDescription = strings.moreActionsDesc,
                                        modifier = Modifier.size(18.dp),
                                    )
                                }
                                DropdownMenu(
                                    expanded = showHeaderOverflow,
                                    onDismissRequest = { showHeaderOverflow = false },
                                ) {
                                    DropdownMenuItem(
                                        text = {
                                            Text(if (active.meta.isPrivate) strings.privateLabel else strings.publicLabel)
                                        },
                                        leadingIcon = {
                                            Icon(
                                                imageVector = if (active.meta.isPrivate) Icons.Rounded.Lock else Icons.Rounded.LockOpen,
                                                contentDescription = null,
                                                modifier = Modifier.size(18.dp),
                                            )
                                        },
                                        trailingIcon = if (active.meta.isPrivate) {
                                            { Icon(Icons.Rounded.Check, null, modifier = Modifier.size(16.dp)) }
                                        } else {
                                            null
                                        },
                                        onClick = {
                                            showHeaderOverflow = false
                                            state.togglePagePrivate()
                                        },
                                    )
                                    DropdownMenuItem(
                                        text = {
                                            val tagSuffix = if (active.meta.tags.isNotEmpty()) " (${active.meta.tags.size})" else ""
                                            Text("${strings.tagsLabel}$tagSuffix")
                                        },
                                        leadingIcon = {
                                            Icon(Icons.Rounded.LocalOffer, null, modifier = Modifier.size(18.dp))
                                        },
                                        onClick = {
                                            showHeaderOverflow = false
                                            showTagManagerDialog = true
                                        },
                                    )
                                    DropdownMenuItem(
                                        text = { Text(strings.v10RcStrings.recovery.versionHistoryAction) },
                                        leadingIcon = {
                                            Icon(Icons.Rounded.History, null, modifier = Modifier.size(18.dp))
                                        },
                                        onClick = {
                                            showHeaderOverflow = false
                                            state.openVersionHistoryForActivePage()
                                        },
                                    )
                                    DropdownMenuItem(
                                        text = { Text(strings.v10RcStrings.plan.addToPlanAction) },
                                        leadingIcon = {
                                            Icon(Icons.Rounded.Flag, null, modifier = Modifier.size(18.dp))
                                        },
                                        onClick = {
                                            showHeaderOverflow = false
                                            state.requestAddScopeToGoal(
                                                scopeItem = com.saltnote.bridge.StudyGoalScopeDto.Page(active.meta.pageId),
                                                defaultGoalTitle = active.meta.title.ifBlank { strings.studyNote },
                                                successToast = strings.v10RcStrings.plan.addedToPlanToast,
                                            )
                                        },
                                    )
                                    SaltHairlineDivider()
                                    DropdownMenuItem(
                                        text = {
                                            Text(strings.deleteNote, color = MaterialTheme.colorScheme.error)
                                        },
                                        leadingIcon = {
                                            Icon(
                                                Icons.Rounded.DeleteOutline,
                                                null,
                                                tint = MaterialTheme.colorScheme.error,
                                                modifier = Modifier.size(18.dp),
                                            )
                                        },
                                        onClick = {
                                            showHeaderOverflow = false
                                            pendingDeletePage = active.meta.pageId to active.meta.title
                                        },
                                    )
                                }
                            }
                        }
                    }
                }
            }
            }
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        if (active != null && state.editorMode == EditorViewMode.Canvas) {
            val canvasSnap = active.canvases.firstOrNull { it.canvasId == state.activeCanvasId }
            if (isCompact) {
                CompactCanvasPreview(
                    vaultPath = state.client.vaultPath,
                    strokes = state.canvasStrokes,
                    images = canvasSnap?.images.orEmpty(),
                    halos = active.halos,
                    panX = state.panX,
                    panY = state.panY,
                    zoom = state.zoom,
                    onPanZoom = { dx, dy, f, px, py -> state.updatePanZoom(dx, dy, f, px, py) },
                    onResetViewport = { state.resetViewport() },
                    onOpenHalo = { halo -> state.openPersistedHaloBubble(halo) },
                    activeCanvasId = state.activeCanvasId,
                    canvases = active.canvases,
                    onSwitchCanvas = { state.switchCanvas(it) },
                    activeHaloId = state.activeCrystal?.persistedHalo?.haloId,
                    paperPattern = state.canvasPaperPattern,
                    paperTone = state.canvasPaperTone,
                    topChromeInset = canvasTopChromeInset,
                )
            } else {
                DualCanvasView(
                    vaultPath = state.client.vaultPath,
                    strokes = state.canvasStrokes,
                    images = canvasSnap?.images.orEmpty(),
                    halos = active.halos,
                    selectedTool = state.selectedTool,
                    inkColor = state.inkColor,
                    strokeWidth = state.strokeWidth,
                    stylusOnlyMode = state.stylusOnlyMode,
                    panX = state.panX,
                    panY = state.panY,
                    zoom = state.zoom,
                    onSelectTool = { state.selectTool(it) },
                    onStrokeWidthChange = { state.strokeWidth = it },
                    onToggleStylusOnly = { state.stylusOnlyMode = !state.stylusOnlyMode },
                    onPanZoom = { dx, dy, f, px, py -> state.updatePanZoom(dx, dy, f, px, py) },
                    onResetViewport = { state.resetViewport() },
                    onStrokeCompleted = { pts -> state.onCanvasStrokeCompleted(state.activeCanvasId, pts) },
                    onEraserMove = { wx, wy -> state.onEraserMove(state.activeCanvasId, wx, wy) },
                    onInsertImageBytes = { bytes -> state.insertImageToActiveCanvas(bytes) },
                    onOpenHalo = { halo -> state.openPersistedHaloBubble(halo) },
                    penPalette = state.penPalette.toList(),
                    selectedColorSlotIndex = state.selectedColorSlotIndex,
                    recentCustomColors = state.recentCustomColors.toList(),
                    onSelectColorSlot = { state.selectPenColorSlot(it) },
                    onUpdateColorSlot = { idx, c -> state.updatePenColorSlot(idx, c) },
                    onResetPaletteDefaults = { state.resetPenPaletteDefaults() },
                    activeCanvasId = state.activeCanvasId,
                    canvases = active.canvases,
                    onSwitchCanvas = { state.switchCanvas(it) },
                    onCreateCanvas = { state.createCanvas() },
                    onRenameCanvas = { cid, title -> state.renameCanvas(cid, title) },
                    onDeleteCanvas = { cid -> state.deleteCanvas(cid) },
                    isDockCollapsed = state.isCanvasDockCollapsed,
                    onToggleDockCollapsed = { state.isCanvasDockCollapsed = !state.isCanvasDockCollapsed },
                    isFocusMode = state.isCanvasFocusMode,
                    onToggleFocusMode = { state.isCanvasFocusMode = !state.isCanvasFocusMode },
                    activeHaloId = state.activeCrystal?.persistedHalo?.haloId,
                    selectedImageId = state.selectedImageId,
                    onSelectImage = { state.selectedImageId = it },
                    onMoveHaloPin = { haloId, px, py -> state.moveHaloPin(haloId, px, py) },
                    onUpdateImageTransform = { imageId, x, y, w, h, deleted ->
                        state.updateCanvasImageTransform(imageId, x, y, w, h, deleted)
                    },
                    paperPattern = state.canvasPaperPattern,
                    paperTone = state.canvasPaperTone,
                    dockEdge = state.canvasDockEdge,
                    onPaperPatternChange = { state.canvasPaperPattern = it },
                    onPaperToneChange = { state.canvasPaperTone = it },
                    onDockEdgeChange = { state.canvasDockEdge = it },
                    topChromeInset = canvasTopChromeInset,
                    leftChromeInset = canvasLeftChromeInset,
                    rightChromeInset = canvasRightChromeInset,
                )
            }

            workspaceHeaderOverlay(
                Modifier.align(Alignment.TopCenter),
                if (isWideScreen) externalHeaderStartInset + 10.dp else 10.dp,
                if (isCompact) 10.dp else 14.dp,
                if (isCompact) 8.dp else 12.dp,
            )

            AnimatedVisibility(
                visible = showWideSidebar,
                enter = SaltMotion.floatingPanelEnter(Alignment.Start),
                exit = SaltMotion.floatingPanelExit(Alignment.Start),
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(start = externalLeftInset, top = 54.dp),
            ) {
                Box(
                    modifier = Modifier
                        .requiredWidth(sidebarWidth + 24.dp)
                        .fillMaxHeight()
                        .padding(12.dp),
                ) {
                    SaltFloatingPill(
                        shape = SaltContours.Section,
                        shadowElevation = 6.dp,
                        modifier = Modifier.fillMaxSize(),
                    ) {
                        VaultSidebar(
                            state = state,
                            allTags = allVaultTags,
                            onRequestNewPage = { showNewPageDialog = true },
                            onRequestDeletePage = { summary ->
                                pendingDeletePage = summary.meta.pageId to summary.meta.title
                            },
                            onPageSelected = { pid -> state.openPage(pid) },
                            onChildNavigated = {},
                            onCollapseSidebar = { state.showVaultSidebar = false },
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                }
            }

            AnimatedVisibility(
                visible = showWideTray,
                enter = SaltMotion.floatingPanelEnter(Alignment.End),
                exit = SaltMotion.floatingPanelExit(Alignment.End),
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(top = 54.dp),
            ) {
                Box(
                    modifier = Modifier
                        .requiredWidth(324.dp)
                        .fillMaxHeight()
                        .padding(12.dp),
                ) {
                    SaltFloatingPill(
                        shape = SaltContours.Section,
                        shadowElevation = 6.dp,
                        modifier = Modifier.fillMaxSize(),
                    ) {
                        SaltTrayDrawer(
                            state = state,
                            onClose = { state.showSaltTray = false },
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                }
            }

            state.activeCrystal?.let { crystal ->
                SaltHaloCrystalOverlay(
                    bubble = crystal,
                    onToggleCollapse = { state.toggleCrystalCollapsed() },
                    onDeleteHalo = { state.deleteActiveCrystalHalo() },
                    onCloseAndCancel = { state.closeCrystalBubble() },
                    onFuseIntoBody = { state.fuseActiveCrystalIntoBody() },
                    onImportCards = { state.importCrystalDraftCardsToFsrs() },
                    onRemoveDraftCard = { idx -> state.removeCrystalDraftCard(idx) },
                    onSendFollowUp = { state.sendHaloFollowUp(it) },
                    onQuickAction = { state.sendHaloFollowUp("", quickAction = it) },
                    onCrystallizeCards = state::crystallizeMisconceptionCards,
                    onOpenCitation = { state.openPage(it) },
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(
                            top = canvasTopChromeInset + 72.dp,
                            end = canvasRightChromeInset + 16.dp,
                        ),
                )
            }
        } else {
            BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
                val workspaceWidthDp = maxWidth.value
                val showInspector = isWideScreen && !state.isImmersiveEditorMode &&
                    state.showNotesInspector && !state.showSaltTray &&
                    active != null && state.editorMode == EditorViewMode.Document
                val inspectorLayout = resolveInspectorPaneLayout(
                    workspaceWidthDp = workspaceWidthDp - if (showWideSidebar) sidebarWidth.value else 0f,
                    requestedSplit = state.documentLayoutMode == DocumentLayoutMode.Split,
                )
                val dockInspectorInline = showInspector && inspectorLayout.canDockPersistently

                Row(modifier = Modifier.fillMaxSize()) {
                    AnimatedVisibility(
                        visible = showWideSidebar,
                        enter = saltPanelEnter(Alignment.Start),
                        exit = saltPanelExit(Alignment.Start),
                    ) {
                        Row(modifier = Modifier.requiredWidth(sidebarWidth).fillMaxHeight()) {
                            Surface(
                                color = SaltTheme.colors.panel,
                                modifier = Modifier.weight(1f).fillMaxHeight(),
                            ) {
                                VaultSidebar(
                                    state = state,
                                    allTags = allVaultTags,
                                    onRequestNewPage = { showNewPageDialog = true },
                                    onRequestDeletePage = { summary ->
                                        pendingDeletePage = summary.meta.pageId to summary.meta.title
                                    },
                                    onPageSelected = { pid -> state.openPage(pid) },
                                    onChildNavigated = {},
                                    onCollapseSidebar = { state.showVaultSidebar = false },
                                    modifier = Modifier.fillMaxSize(),
                                )
                            }
                            Box(Modifier.width(1.dp).fillMaxHeight().background(SaltTheme.colors.divider))
                        }
                    }

                    Column(modifier = Modifier.weight(1f).fillMaxHeight()) {
                        workspaceHeaderOverlay(
                            Modifier.fillMaxWidth(),
                            if (isCompact) 10.dp else 14.dp,
                            if (isCompact) 10.dp else 14.dp,
                            if (isCompact) 8.dp else 10.dp,
                        )
                        if (!state.isImmersiveEditorMode) {
                            SaltHairlineDivider()
                        }

                        Box(modifier = Modifier.fillMaxSize()) {
                            if (active != null && state.editorMode == EditorViewMode.Materials) {
                                PageMaterialsView(state, windowTier)
                            } else if (active != null) {
                                DocumentEditorView(
                                    client = state.client,
                                    pageId = active.meta.pageId,
                                    pageTitle = active.meta.title,
                                    markdown = state.editableBody,
                                    syncVersion = state.syncUiVersion,
                                    stylusOnlyMode = state.stylusOnlyMode,
                                    onToggleStylusOnly = { state.stylusOnlyMode = !state.stylusOnlyMode },
                                    onMarkdownChange = { state.onBodyMarkdownEdited(it) },
                                    onInsertInlineCanvas = { state.insertInlineCanvasBlock() },
                                    onTriggerTextHalo = state::triggerTextHalo,
                                    onInlineStrokePersisted = { state.notifyInlineStrokePersisted() },
                                    autoPairDelimiters = state.editorAutoPairDelimiters,
                                    documentSelection = state.activeDocumentSelection,
                                    onSelectionChanged = { state.activeDocumentSelection = it },
                                    pageMaterials = state.pageMaterials,
                                    onInsertMaterialLink = state::insertMaterialLinkIntoActiveDoc,
                                    onOpenMaterialsTab = { state.selectEditorMode(EditorViewMode.Materials) },
                                    documents = active.documents,
                                    activeDocId = state.activeDocId,
                                    onSwitchDoc = { state.switchDocument(it) },
                                    onCreateDoc = { state.createDocument() },
                                    onRenameDoc = { did, title -> state.renameDocument(did, title) },
                                    onDeleteDoc = { did -> state.deleteDocument(did) },
                                    layoutMode = state.documentLayoutMode,
                                    onLayoutModeChange = { state.documentLayoutMode = it },
                                    splitRatio = state.documentSplitRatio,
                                    onSplitRatioChange = { state.documentSplitRatio = it },
                                    isLargeScreenMode = state.isDocumentLargeScreenMode,
                                    onToggleLargeScreenMode = { state.isDocumentLargeScreenMode = !state.isDocumentLargeScreenMode },
                                    isCompact = isCompact,
                                    windowTier = windowTier,
                                    useMonoSource = state.editorUseMonoSource,
                                    onToggleMonoSource = { state.editorUseMonoSource = it },
                                    readingFace = state.appearancePrefs.reading,
                                    onSelectReadingFace = state::setReadingFace,
                                    autoFocusNewDoc = state.pendingNewDocAutoFocusPageId == active.meta.pageId,
                                    onAutoFocusConsumed = { state.pendingNewDocAutoFocusPageId = null },
                                    externalJumpLine = state.pendingOutlineScrollLine,
                                    onExternalJumpConsumed = { state.pendingOutlineScrollLine = null },
                                )
                            }

                            state.activeCrystal?.let { crystal ->
                                SaltHaloCrystalOverlay(
                                    bubble = crystal,
                                    onToggleCollapse = { state.toggleCrystalCollapsed() },
                                    onDeleteHalo = { state.deleteActiveCrystalHalo() },
                                    onCloseAndCancel = { state.closeCrystalBubble() },
                                    onFuseIntoBody = { state.fuseActiveCrystalIntoBody() },
                                    onImportCards = { state.importCrystalDraftCardsToFsrs() },
                                    onRemoveDraftCard = { idx -> state.removeCrystalDraftCard(idx) },
                                    onSendFollowUp = { state.sendHaloFollowUp(it) },
                                    onQuickAction = { state.sendHaloFollowUp("", quickAction = it) },
                                    onCrystallizeCards = state::crystallizeMisconceptionCards,
                                    onOpenCitation = { state.openPage(it) },
                                    modifier = Modifier
                                        .align(Alignment.TopEnd)
                                        .padding(top = 72.dp, end = 16.dp),
                                )
                            }
                        }
                    }

                    AnimatedVisibility(
                        visible = dockInspectorInline,
                        enter = saltPanelEnter(Alignment.End),
                        exit = saltPanelExit(Alignment.End),
                    ) {
                        NotesRightInspectorPane(
                            state = state,
                            isOverlay = false,
                            onClose = { state.showNotesInspector = false },
                            modifier = Modifier.requiredWidth(inspectorLayout.widthDp.dp).fillMaxHeight(),
                        )
                    }

                    AnimatedVisibility(
                        visible = showWideTray,
                        enter = saltPanelEnter(Alignment.End),
                        exit = saltPanelExit(Alignment.End),
                    ) {
                        Row(modifier = Modifier.requiredWidth(312.dp).fillMaxHeight()) {
                            Box(Modifier.width(1.dp).fillMaxHeight().background(SaltTheme.colors.divider))
                            Surface(
                                color = SaltTheme.colors.panel,
                                modifier = Modifier.weight(1f).fillMaxHeight(),
                            ) {
                                SaltTrayDrawer(
                                    state = state,
                                    onClose = { state.toggleSaltTrayInNotes() },
                                    modifier = Modifier.fillMaxSize(),
                                )
                            }
                        }
                    }
                }

                // Overlay inspector when window width cannot persistently fit both split panes & inspector
                AnimatedVisibility(
                    visible = showInspector && !dockInspectorInline,
                    enter = saltPanelEnter(Alignment.End),
                    exit = saltPanelExit(Alignment.End),
                    modifier = Modifier.align(Alignment.TopEnd),
                ) {
                    NotesRightInspectorPane(
                        state = state,
                        isOverlay = true,
                        onClose = { state.showNotesInspector = false },
                        modifier = Modifier.requiredWidth(inspectorLayout.widthDp.dp).fillMaxHeight(),
                    )
                }
            }
        }

        // Compact Overlay Drawer for VaultSidebar (never crushes the main canvas/editor!)
        if (isCompact) {
            AnimatedVisibility(
                visible = showSidebarOnCompact && !state.isImmersiveEditorMode,
                enter = fadeIn(tween(200)),
                exit = fadeOut(tween(180)),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color.Black.copy(alpha = 0.36f))
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                        ) { showSidebarOnCompact = false },
                )
            }

            AnimatedVisibility(
                visible = showSidebarOnCompact && !state.isImmersiveEditorMode,
                enter = slideInHorizontally(tween(240, easing = FastOutSlowInEasing)) { -it } + fadeIn(tween(190)),
                exit = slideOutHorizontally(tween(240, easing = FastOutSlowInEasing)) { -it } + fadeOut(tween(180)),
            ) {
                Box(
                    modifier = Modifier
                        .width(308.dp)
                        .fillMaxHeight()
                        .padding(
                            start = 12.dp,
                            top = 12.dp,
                            end = 12.dp,
                            bottom = 12.dp + LocalSaltCompactBottomBarInset.current,
                        ),
                ) {
                    SaltFloatingPill(
                        shape = SaltContours.Section,
                        shadowElevation = 10.dp,
                        modifier = Modifier.fillMaxSize(),
                    ) {
                        VaultSidebar(
                            state = state,
                            allTags = allVaultTags,
                            onRequestNewPage = {
                                showSidebarOnCompact = false
                                showNewPageDialog = true
                            },
                            onRequestDeletePage = { summary ->
                                pendingDeletePage = summary.meta.pageId to summary.meta.title
                            },
                            onPageSelected = { pid ->
                                state.openPage(pid)
                                showSidebarOnCompact = false
                            },
                            onChildNavigated = { showSidebarOnCompact = false },
                            onCollapseSidebar = { showSidebarOnCompact = false },
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                }
            }
        }
    }

    if (showNewPageDialog) {
        NewPageDialog(
            isCompact = isCompact,
            onDismiss = { showNewPageDialog = false },
            onCreate = { title, mode, isPrivate, tags ->
                state.createNewPage(title, mode, isPrivate, tags)
                showNewPageDialog = false
            },
        )
    }

    if (showTagManagerDialog && state.activePage != null) {
        val currentTags = state.activePage!!.meta.tags
        TagManagerDialog(
            existingTags = currentTags,
            suggestions = allVaultTags.filterNot { it in currentTags },
            onDismiss = { showTagManagerDialog = false },
            onAddTag = { tag ->
                state.updatePageTags((currentTags + tag).distinct())
            },
            onRemoveTag = { tag ->
                state.updatePageTags(currentTags.filterNot { it == tag })
            },
        )
    }

    pendingDeletePage?.let { (pid, title) ->
        AlertDialog(
            onDismissRequest = { pendingDeletePage = null },
            shape = SaltContours.Dialog,
            title = { Text(strings.deleteNote) },
            text = { Text("${strings.deleteNoteConfirmPrefix}$title${strings.deleteNoteConfirmSuffix}") },
            confirmButton = {
                Button(
                    onClick = {
                        state.deletePage(pid)
                        pendingDeletePage = null
                    },
                    shape = SaltContours.Pill,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError,
                    ),
                ) { Text(strings.confirmDelete) }
            },
            dismissButton = {
                TextButton(onClick = { pendingDeletePage = null }, shape = SaltContours.Pill) { Text(strings.cancel) }
            },
        )
    }
}

@Composable
private fun VaultSidebar(
    state: SaltAppState,
    allTags: List<String>,
    onRequestNewPage: () -> Unit,
    onRequestDeletePage: (PageSummaryDto) -> Unit,
    onPageSelected: (String) -> Unit,
    onChildNavigated: () -> Unit,
    onCollapseSidebar: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val strings = LocalSaltStrings.current
    val labels = strings.v05BetaStrings
    val extColors = SaltTheme.colors
    val noteEnergy = extColors.energyCobalt
    val expandedPageIds = remember { mutableStateMapOf<String, Boolean>() }
    var showAllMaterials by remember { mutableStateOf(false) }

    fun openPageMaterials(pageId: String) {
        if (state.activePage?.meta?.pageId == pageId) {
            state.selectEditorMode(EditorViewMode.Materials)
        } else {
            state.openPage(pageId, initialMode = EditorViewMode.Materials)
        }
        onChildNavigated()
    }

    Column(
        modifier = modifier
            .background(Color.Transparent)
            .padding(horizontal = 12.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            SaltSegmentedPill(
                options = listOf(false to labels.notesTabLabel, true to labels.allMaterialsTab),
                selected = showAllMaterials,
                onSelect = { showAllMaterials = it },
                modifier = Modifier.weight(1f, fill = false),
            )
            if (onCollapseSidebar != null) {
                IconButton(onClick = onCollapseSidebar, modifier = Modifier.size(32.dp)) {
                    Icon(
                        Icons.AutoMirrored.Rounded.MenuOpen,
                        contentDescription = strings.toggleSidebarDesc,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
        }
        if (showAllMaterials) {
            SidebarAllMaterialsView(
                materials = state.allMaterials.toList(),
                onOpenMaterial = state::openMaterial,
                onOpenExternal = state::openMaterialWithOtherApp,
                onOpenPage = ::openPageMaterials,
                onPdfWorkflow = state::openPdfWorkflowForMaterial,
                pendingPdfRuns = state.pdfWorkflowState.pendingMaterialIds,
                materialState = state,
                modifier = Modifier.fillMaxWidth().weight(1f),
            )
            return@Column
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(strings.allNotes, style = MaterialTheme.typography.titleMedium)
                Text(
                    text = "${state.pages.size} ${strings.notesCountSuffix}",
                    style = MaterialTheme.typography.bodySmall.saltTabularNums(),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                FilledTonalButton(
                    onClick = onRequestNewPage,
                    shape = SaltContours.Pill,
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                ) {
                    Icon(Icons.Rounded.Add, null, modifier = Modifier.size(17.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(strings.newNote)
                }
            }
        }

        // Compact editorial full-capsule search field
        Surface(
            shape = SaltContours.Pill,
            color = extColors.surfaceSubtle,
            border = BorderStroke(1.dp, extColors.cardBorderSubtle),
            modifier = Modifier
                .fillMaxWidth()
                .height(40.dp),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(
                    Icons.Rounded.Search,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(17.dp),
                )
                Box(modifier = Modifier.weight(1f)) {
                    if (state.searchQuery.isEmpty()) {
                        Text(
                            text = strings.searchPlaceholder,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    BasicTextField(
                        value = state.searchQuery,
                        onValueChange = { state.updateSearchQuery(it) },
                        singleLine = true,
                        textStyle = MaterialTheme.typography.bodySmall.copy(
                            color = MaterialTheme.colorScheme.onSurface,
                        ),
                        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                if (state.searchQuery.isNotEmpty()) {
                    IconButton(
                        onClick = { state.updateSearchQuery("") },
                        modifier = Modifier.size(22.dp),
                    ) {
                        Icon(Icons.Rounded.Close, strings.clearSearch, modifier = Modifier.size(14.dp))
                    }
                }
            }
        }

        SaltSegmentedPill(
            options = listOf(
                null to strings.filterAll,
                "study" to strings.filterStudy,
                "journal" to strings.filterJournal,
            ),
            selected = state.modeFilter,
            onSelect = { state.modeFilter = it },
        )

        if (allTags.isNotEmpty()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (state.tagFilter != null) {
                    SaltFilterChip(
                        selected = true,
                        onClick = { state.tagFilter = null },
                        label = { Text("#${state.tagFilter}") },
                        trailingIcon = { Icon(Icons.Rounded.Close, strings.clearTagFilter, modifier = Modifier.size(14.dp)) },
                    )
                }
                allTags.filter { it != state.tagFilter }.forEach { tag ->
                    SaltFilterChip(
                        selected = false,
                        onClick = { state.tagFilter = tag },
                        label = { Text("#$tag") },
                    )
                }
            }
        }

        if (state.searchQuery.isNotBlank()) {
            Text(
                text = "${strings.searchResultsPrefix}${state.searchHits.size}${strings.searchResultsSuffix}",
                style = MaterialTheme.typography.labelMedium.saltTabularNums(),
                color = MaterialTheme.colorScheme.primary,
            )
            LazyColumn(
                verticalArrangement = Arrangement.spacedBy(4.dp),
                modifier = Modifier.weight(1f),
            ) {
                items(state.searchHits, key = { it.pageId }) { hit ->
                    Surface(
                        onClick = { onPageSelected(hit.pageId) },
                        shape = SaltContours.Chip,
                        color = extColors.surfaceSection,
                        border = BorderStroke(1.dp, extColors.cardBorderSubtle),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier.padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    text = hit.title,
                                    style = MaterialTheme.typography.titleSmall,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f),
                                )
                                if (hit.isPrivate) {
                                    Icon(Icons.Rounded.Lock, null, modifier = Modifier.size(14.dp))
                                }
                            }
                            Text(
                                text = hit.snippet,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 3,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        } else {
            val filtered = state.pages.filter { item ->
                val matchMode = state.modeFilter == null || item.meta.mode == state.modeFilter
                val matchTag = state.tagFilter == null || state.tagFilter in item.meta.tags
                matchMode && matchTag
            }
            LazyColumn(
                verticalArrangement = Arrangement.spacedBy(3.dp),
                modifier = Modifier.weight(1f),
            ) {
                items(filtered, key = { it.meta.pageId }) { item ->
                    val isSelected = state.activePage?.meta?.pageId == item.meta.pageId
                    val defaultExpanded = isSelected && (item.canvases.size > 1 || item.documents.size > 1)
                    val isExpanded = expandedPageIds[item.meta.pageId] ?: defaultExpanded

                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(SaltContours.Chip)
                            .clickable { onPageSelected(item.meta.pageId) },
                        shape = SaltContours.Chip,
                        color = if (isSelected) noteEnergy.soft else Color.Transparent,
                        contentColor = if (isSelected) noteEnergy.onSoft else MaterialTheme.colorScheme.onSurface,
                    ) {
                        Row(modifier = Modifier.fillMaxWidth()) {
                            if (isSelected) {
                                Box(
                                    modifier = Modifier
                                        .width(3.dp)
                                        .padding(top = 8.dp)
                                        .height(24.dp)
                                        .background(
                                            Brush.verticalGradient(listOf(noteEnergy.core, noteEnergy.luminous)),
                                            SaltContours.Pill,
                                        ),
                                )
                            } else {
                                Spacer(Modifier.width(3.dp))
                            }

                            Column(
                                modifier = Modifier
                                    .weight(1f)
                                    .padding(horizontal = 8.dp, vertical = 8.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    IconButton(
                                        onClick = { expandedPageIds[item.meta.pageId] = !isExpanded },
                                        modifier = Modifier.size(22.dp),
                                    ) {
                                        Icon(
                                            imageVector = if (isExpanded) Icons.Rounded.ExpandMore else Icons.Rounded.ChevronRight,
                                            contentDescription = null,
                                            modifier = Modifier.size(16.dp),
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                    Text(
                                        text = item.meta.title.ifBlank { strings.studyNote },
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f),
                                    )
                                    if (item.meta.isPrivate) {
                                        Icon(
                                            Icons.Rounded.Lock,
                                            contentDescription = strings.privateLabel,
                                            modifier = Modifier.size(13.dp),
                                            tint = MaterialTheme.colorScheme.error,
                                        )
                                    }
                                    IconButton(
                                        onClick = { onRequestDeletePage(item) },
                                        modifier = Modifier.size(22.dp),
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.DeleteOutline,
                                            contentDescription = strings.deleteNote,
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                                            modifier = Modifier.size(14.dp),
                                        )
                                    }
                                }

                                if (!isExpanded && item.snippet.isNotBlank()) {
                                    Text(
                                        text = item.snippet,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.padding(start = 26.dp),
                                    )
                                }

                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(start = 26.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    val tagsPreview = item.meta.tags.take(2).joinToString(" ") { "#$it" }
                                    Text(
                                        text = buildString {
                                            append(if (item.meta.mode == "journal") strings.filterJournal else strings.filterStudy)
                                            if (tagsPreview.isNotBlank()) {
                                                append(" · ")
                                                append(tagsPreview)
                                            }
                                        },
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f),
                                    )
                                    Text(
                                        text = formatUtcTimestamp(item.meta.updatedAtUtc).takeLast(5),
                                        style = MaterialTheme.typography.labelSmall.saltTabularNums(),
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }

                                if (isExpanded) {
                                    SaltHairlineDivider(modifier = Modifier.padding(vertical = 2.dp))
                                    SidebarChildGroupHeader(
                                        title = strings.canvasesSection,
                                        showAdd = isSelected,
                                        addDesc = strings.newCanvas,
                                        onAdd = { state.createCanvas() },
                                    )
                                    item.canvases.forEach { c ->
                                        val isChildActive = isSelected &&
                                            state.editorMode == EditorViewMode.Canvas &&
                                            state.activeCanvasId == c.canvasId
                                        SidebarChildItemRow(
                                            icon = Icons.Rounded.Draw,
                                            label = c.title.ifBlank {
                                                if (c.canvasId == "main") strings.defaultMainCanvasTitle else c.canvasId
                                            },
                                            selected = isChildActive,
                                            onClick = {
                                                state.openPage(
                                                    pageId = item.meta.pageId,
                                                    initialMode = EditorViewMode.Canvas,
                                                    targetCanvasId = c.canvasId,
                                                )
                                                onChildNavigated()
                                            },
                                        )
                                    }

                                    SidebarChildGroupHeader(
                                        title = strings.documentsSection,
                                        showAdd = isSelected,
                                        addDesc = strings.newDocument,
                                        onAdd = { state.createDocument() },
                                    )
                                    item.documents.forEach { d ->
                                        val isChildActive = isSelected &&
                                            state.editorMode == EditorViewMode.Document &&
                                            state.activeDocId == d.docId
                                        SidebarChildItemRow(
                                            icon = Icons.Rounded.Description,
                                            label = d.title.ifBlank {
                                                if (d.docId == "main") strings.defaultMainDocTitle else d.docId
                                            },
                                            selected = isChildActive,
                                            onClick = {
                                                state.openPage(
                                                    pageId = item.meta.pageId,
                                                    initialMode = EditorViewMode.Document,
                                                    targetDocId = d.docId,
                                                )
                                                onChildNavigated()
                                            },
                                        )
                                    }

                                    SidebarChildGroupHeader(
                                        title = labels.materialsSection,
                                        showAdd = true,
                                        addDesc = labels.cmdAddMaterial,
                                        onAdd = { openPageMaterials(item.meta.pageId) },
                                    )
                                    item.materials.forEach { material ->
                                        SidebarChildItemRow(
                                            icon = Icons.Rounded.FolderOpen,
                                            label = material.title.ifBlank { material.fileName },
                                            selected = false,
                                            energy = extColors.energyAmber,
                                            onClick = { state.openMaterialById(material.materialId) },
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        if (state.searchQuery.isBlank() && state.relatedSparks.isNotEmpty()) {
            RelatedSparksStrip(state.relatedSparks, onPageSelected)
        }
    }
}

@Composable
private fun SidebarChildGroupHeader(
    title: String,
    showAdd: Boolean,
    addDesc: String,
    onAdd: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 18.dp, top = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            fontWeight = FontWeight.SemiBold,
        )
        if (showAdd) {
            IconButton(
                onClick = onAdd,
                modifier = Modifier.size(20.dp),
            ) {
                Icon(Icons.Rounded.Add, contentDescription = addDesc, modifier = Modifier.size(14.dp))
            }
        }
    }
}

@Composable
private fun SidebarChildItemRow(
    icon: ImageVector,
    label: String,
    selected: Boolean,
    energy: SaltEnergyPair = SaltTheme.colors.energyCobalt,
    onClick: () -> Unit,
) {
    SaltCompactSurface(
        onClick = onClick,
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 22.dp),
        shape = SaltContours.Badge,
        color = if (selected) energy.soft else Color.Transparent,
        border = if (selected) {
            BorderStroke(1.dp, energy.border)
        } else {
            null
        },
        contentAlignment = Alignment.CenterStart,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = if (selected) energy.onSoft else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(14.dp),
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                color = if (selected) energy.onSoft else MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun NotesRightInspectorPane(
    state: SaltAppState,
    isOverlay: Boolean,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val strings = LocalSaltStrings.current
    val v4 = strings.v4Strings
    val colors = SaltTheme.colors
    val headings = remember(state.editableBody) { parseDocumentOutlineHeadings(state.editableBody) }
    val activePageId = state.activePage?.meta?.pageId
    val pageCards = remember(state.allCards.toList(), activePageId) {
        if (activePageId == null) emptyList() else state.allCards.filter { it.pageId == activePageId }
    }

    Surface(
        modifier = modifier,
        color = colors.panel,
        shadowElevation = if (isOverlay) 10.dp else 0.dp,
    ) {
        Row(modifier = Modifier.fillMaxSize()) {
            Box(Modifier.width(1.dp).fillMaxHeight().background(colors.divider))
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .padding(horizontal = 12.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    SaltSegment(
                        options = listOf(
                            NotesInspectorTab.Outline to v4.inspectorOutlineTab,
                            NotesInspectorTab.Related to v4.inspectorRelatedTab,
                        ),
                        selected = state.activeInspectorTab,
                        onSelect = { state.activeInspectorTab = it },
                    )
                    IconButton(onClick = onClose, modifier = Modifier.size(30.dp)) {
                        Icon(Icons.Rounded.Close, contentDescription = strings.close, tint = colors.secondary, modifier = Modifier.size(16.dp))
                    }
                }
                SaltHairlineDivider()

                when (state.activeInspectorTab) {
                    NotesInspectorTab.Outline -> {
                        if (headings.isEmpty()) {
                            Text(
                                text = v4.inspectorEmptyOutlineHint,
                                style = SaltTheme.textStyles.meta,
                                color = colors.tertiary,
                                modifier = Modifier.padding(vertical = 8.dp),
                            )
                        } else {
                            LazyColumn(
                                modifier = Modifier.weight(1f).fillMaxWidth(),
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                items(headings, key = { "${it.lineIndex}-${it.text}" }) { h ->
                                    Text(
                                        text = h.text,
                                        style = SaltTheme.textStyles.uiBody.copy(
                                            fontWeight = if (h.level == 1) FontWeight.SemiBold else FontWeight.Normal,
                                        ),
                                        color = if (h.level == 1) colors.title else colors.body,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(SaltContours.Control)
                                            .clickable { state.pendingOutlineScrollLine = h.lineIndex }
                                            .padding(start = ((h.level - 1) * 12 + 6).dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
                                    )
                                }
                            }
                        }
                    }
                    NotesInspectorTab.Related -> {
                        val materials = state.pageMaterials.toList()
                        val hasAnything = materials.isNotEmpty() || pageCards.isNotEmpty() || state.relatedSparks.isNotEmpty()
                        if (!hasAnything) {
                            Text(
                                text = v4.inspectorEmptyRelatedHint,
                                style = SaltTheme.textStyles.meta,
                                color = colors.tertiary,
                                modifier = Modifier.padding(vertical = 8.dp),
                            )
                        } else {
                            LazyColumn(
                                modifier = Modifier.weight(1f).fillMaxWidth(),
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                if (materials.isNotEmpty()) {
                                    item(key = "rel-mat-header") {
                                        Text(
                                            text = "${strings.v05BetaStrings.modeMaterials} (${materials.size})",
                                            style = SaltTheme.textStyles.meta.saltTabularNums(),
                                            color = colors.secondary,
                                        )
                                    }
                                    items(materials, key = { it.material.materialId }) { item ->
                                        Surface(
                                            onClick = { state.openMaterial(item) },
                                            shape = SaltContours.Control,
                                            color = colors.card,
                                            border = BorderStroke(1.dp, colors.divider),
                                            modifier = Modifier.fillMaxWidth(),
                                        ) {
                                            Row(
                                                modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                            ) {
                                                Icon(Icons.Rounded.FolderOpen, null, tint = colors.link, modifier = Modifier.size(16.dp))
                                                Text(
                                                    text = item.material.displayTitle(),
                                                    style = SaltTheme.textStyles.uiBody,
                                                    color = colors.body,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                    modifier = Modifier.weight(1f),
                                                )
                                            }
                                        }
                                    }
                                }
                                if (pageCards.isNotEmpty()) {
                                    item(key = "rel-cards-summary") {
                                        Surface(
                                            onClick = {
                                                state.activePage?.meta?.let { m ->
                                                    state.startFocusedMicroReview(m.pageId, null, m.title.ifBlank { strings.studyNote })
                                                }
                                            },
                                            shape = SaltContours.Control,
                                            color = colors.subtle,
                                            border = BorderStroke(1.dp, colors.divider),
                                            modifier = Modifier.fillMaxWidth(),
                                        ) {
                                            Row(
                                                modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.SpaceBetween,
                                            ) {
                                                Text(strings.navReview, style = SaltTheme.textStyles.uiBody, color = colors.title)
                                                Text(
                                                    "${pageCards.size}",
                                                    style = SaltTheme.textStyles.meta.saltTabularNums(),
                                                    color = colors.link,
                                                )
                                            }
                                        }
                                    }
                                }
                                val sparks = state.relatedSparks
                                if (sparks.isNotEmpty()) {
                                    item(key = "rel-sparks-header") {
                                        Text(
                                            text = "${strings.relatedSparksTitle} (${sparks.size})",
                                            style = SaltTheme.textStyles.meta.saltTabularNums(),
                                            color = colors.secondary,
                                        )
                                    }
                                    items(sparks, key = { "spark-${it.pageId}" }) { spark ->
                                        Surface(
                                            onClick = { state.openPage(spark.pageId) },
                                            shape = SaltContours.Control,
                                            color = colors.card,
                                            border = BorderStroke(1.dp, colors.divider),
                                            modifier = Modifier.fillMaxWidth(),
                                        ) {
                                            Column(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .padding(horizontal = 10.dp, vertical = 8.dp),
                                                verticalArrangement = Arrangement.spacedBy(2.dp),
                                            ) {
                                                Text(
                                                    text = spark.title.ifBlank { strings.studyNote },
                                                    style = SaltTheme.textStyles.uiBody,
                                                    color = colors.title,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                )
                                                if (spark.reason.isNotBlank()) {
                                                    Text(
                                                        text = spark.reason,
                                                        style = SaltTheme.textStyles.meta,
                                                        color = colors.secondary,
                                                        maxLines = 2,
                                                        overflow = TextOverflow.Ellipsis,
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun NewPageDialog(
    onDismiss: () -> Unit,
    onCreate: (title: String, mode: String, isPrivate: Boolean, tags: List<String>) -> Unit,
    isCompact: Boolean = false,
) {
    val strings = LocalSaltStrings.current
    val colors = SaltTheme.colors
    var title by remember { mutableStateOf("") }
    var mode by remember { mutableStateOf("study") }
    var isPrivate by remember { mutableStateOf(false) }
    var tagsRaw by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        shape = SaltContours.Dialog,
        title = { Text(strings.newNote) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(
                    value = title,
                    shape = SaltContours.Chip,
                    onValueChange = { title = it },
                    label = { Text(strings.titleLabel) },
                    placeholder = { Text(strings.titlePlaceholder) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = tagsRaw,
                    shape = SaltContours.Chip,
                    onValueChange = { tagsRaw = it },
                    label = { Text(strings.tagsLabel) },
                    placeholder = { Text(strings.tagPlaceholder) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SaltFilterChip(
                        selected = mode == "study",
                        onClick = { mode = "study" },
                        label = { Text(strings.studyNote) },
                        energy = colors.energyCobalt,
                    )
                    SaltFilterChip(
                        selected = mode == "journal",
                        onClick = { mode = "journal" },
                        label = { Text(strings.journalCanvas) },
                        energy = colors.energyAmber,
                    )
                }
                if (isCompact && mode == "journal") {
                    Text(
                        text = strings.v4Strings.mobileBrowseCanvasNotice,
                        style = SaltTheme.textStyles.meta,
                        color = colors.caution,
                    )
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = isPrivate, onCheckedChange = { isPrivate = it })
                    Text(strings.privateLabel, style = MaterialTheme.typography.bodyMedium)
                }
            }
        },
        confirmButton = {
            FilledTonalButton(
                onClick = {
                    val parsedTags = tagsRaw
                        .split(',', '，', ' ')
                        .map { it.trim().removePrefix("#") }
                        .filter { it.isNotEmpty() }
                    onCreate(title, mode, isPrivate, parsedTags)
                },
                shape = SaltContours.Pill,
            ) {
                Text(strings.create)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, shape = SaltContours.Pill) { Text(strings.cancel) }
        },
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TagManagerDialog(
    existingTags: List<String>,
    suggestions: List<String>,
    onDismiss: () -> Unit,
    onAddTag: (String) -> Unit,
    onRemoveTag: (String) -> Unit,
) {
    val strings = LocalSaltStrings.current
    val energy = SaltTheme.colors.energyCobalt
    var input by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        shape = SaltContours.Dialog,
        title = { Text(strings.tagsLabel) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (existingTags.isNotEmpty()) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        existingTags.forEach { tag ->
                            SaltFilterChip(
                                selected = true,
                                onClick = { onRemoveTag(tag) },
                                label = { Text("#$tag") },
                                energy = energy,
                                trailingIcon = {
                                    Icon(
                                        imageVector = Icons.Rounded.Close,
                                        contentDescription = "${strings.removeTagDesc} $tag",
                                        modifier = Modifier.size(14.dp),
                                    )
                                },
                            )
                        }
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedTextField(
                        value = input,
                        shape = SaltContours.Chip,
                        onValueChange = { input = it },
                        label = { Text(strings.addTag) },
                        placeholder = { Text(strings.tagPlaceholder) },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                    val cleaned = input.trim().removePrefix("#")
                    FilledTonalButton(
                        onClick = {
                            if (cleaned.isNotEmpty() && cleaned !in existingTags) {
                                onAddTag(cleaned)
                                input = ""
                            }
                        },
                        enabled = cleaned.isNotEmpty() && cleaned !in existingTags,
                        shape = SaltContours.Pill,
                    ) { Text(strings.add) }
                }
                if (suggestions.isNotEmpty()) {
                    Text(
                        text = strings.existingTagsLabel,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        suggestions.take(12).forEach { s ->
                            SaltAssistChip(
                                onClick = { onAddTag(s) },
                                label = { Text("#$s") },
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss, shape = SaltContours.Pill) { Text(strings.done) }
        },
    )
}
