package com.saltnote.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.automirrored.rounded.StickyNote2
import androidx.compose.material.icons.rounded.Brush
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Style
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.saltnote.bridge.BacklinkObjectKind
import com.saltnote.bridge.BacklinkOccurrence
import com.saltnote.bridge.CardMaterialSourceSummary
import com.saltnote.bridge.MaterialBacklinkItem
import com.saltnote.bridge.MaterialItemViewDto
import com.saltnote.bridge.PdfAnnotationKindDto
import com.saltnote.bridge.SaltNoteClient
import com.saltnote.ui.i18n.LocalSaltStrings
import com.saltnote.ui.i18n.SaltV08BetaStrings
import com.saltnote.ui.state.BacklinksScopeMode
import com.saltnote.ui.state.CardDetailRequest
import com.saltnote.ui.state.CardSourcePickerRequest
import com.saltnote.ui.state.MaterialLinksState
import com.saltnote.ui.theme.SaltContours
import com.saltnote.ui.theme.SaltTheme
import com.saltnote.ui.theme.saltTabularNums
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun MaterialLinksPanel(
    state: MaterialLinksState,
    labels: SaltV08BetaStrings,
    allowPageScope: Boolean,
    inkLayerVisible: Boolean = true,
    onToggleInkLayer: (() -> Unit)? = null,
    onOpenNote: (MaterialBacklinkItem, BacklinkOccurrence?) -> Unit,
    onOpenFlashcard: (MaterialBacklinkItem) -> Unit,
    onOpenAnnotation: (MaterialBacklinkItem) -> Unit,
    onOpenInkPage: (MaterialBacklinkItem) -> Unit,
    onOpenRecall: (MaterialBacklinkItem) -> Unit,
    allowPrivateToggle: Boolean = false,
    footerActions: (@Composable () -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val expandedKeys = remember(state) { mutableStateMapOf<String, Boolean>() }
    val notes = remember(state.items) { state.items.filter { it.objectKind == BacklinkObjectKind.Note } }
    val cards = remember(state.items) { state.items.filter { it.objectKind == BacklinkObjectKind.Flashcard } }
    val marks = remember(state.items) {
        state.items.filter { it.objectKind == BacklinkObjectKind.Annotation || it.objectKind == BacklinkObjectKind.InkPage }
    }
    val recalls = remember(state.items) { state.items.filter { it.objectKind == BacklinkObjectKind.Recall } }

    Column(
        modifier = modifier.fillMaxSize().testTag("material-links-panel").padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            if (allowPageScope) {
                ScopeModeChip(
                    label = labels.relatedToPage,
                    selected = state.mode == BacklinksScopeMode.ThisPage,
                    tag = "backlinks-scope-page",
                    onClick = { state.selectMode(BacklinksScopeMode.ThisPage) },
                )
            }
            ScopeModeChip(
                label = labels.wholeMaterial,
                selected = state.mode == BacklinksScopeMode.WholeMaterial,
                tag = "backlinks-scope-whole",
                onClick = { state.selectMode(BacklinksScopeMode.WholeMaterial) },
            )
            ScopeModeChip(
                label = labels.materialOnlyLinks,
                selected = state.mode == BacklinksScopeMode.MaterialOnly,
                tag = "backlinks-scope-material-only",
                onClick = { state.selectMode(BacklinksScopeMode.MaterialOnly) },
            )
        }

        if (state.filterRefId != null) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(SaltTheme.colors.energyEmerald.soft, SaltContours.Chip)
                    .padding(horizontal = 10.dp, vertical = 4.dp)
                    .testTag("backlinks-anchor-filter-bar"),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    labels.filterByAnchor,
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.labelMedium,
                    color = SaltTheme.colors.energyEmerald.onSoft,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                TextButton(
                    onClick = { state.filterByAnchor(null) },
                    modifier = Modifier.heightIn(min = 48.dp).testTag("backlinks-clear-anchor-filter"),
                ) {
                    Text(labels.clearAnchorFilter)
                }
            }
        }

        if (allowPrivateToggle) {
            Row(
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    labels.showPrivateBacklinks,
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.bodySmall,
                )
                Switch(
                    checked = state.includePrivate,
                    onCheckedChange = state::setIncludePrivateContext,
                )
            }
        }

        if (state.indexRefreshPending) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(SaltTheme.colors.energyAmber.soft, SaltContours.Chip)
                    .padding(horizontal = 10.dp, vertical = 4.dp)
                    .testTag("backlinks-index-pending"),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    labels.indexRefreshPending,
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.bodySmall,
                    color = SaltTheme.colors.energyAmber.onSoft,
                )
                TextButton(
                    onClick = state::rebuildIndex,
                    enabled = !state.rebuildingIndex,
                    modifier = Modifier.heightIn(min = 48.dp),
                ) {
                    Text(labels.rebuildIndexAction)
                }
            }
        }

        if (state.failed) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    labels.backlinksFailed,
                    modifier = Modifier.weight(1f),
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall,
                )
                TextButton(onClick = state::refresh, modifier = Modifier.heightIn(min = 48.dp)) {
                    Text(labels.retry)
                }
            }
        }

        LazyColumn(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (state.loading && state.items.isEmpty()) {
                item { Text(labels.loading, style = MaterialTheme.typography.bodySmall) }
            } else if (!state.loading && state.items.isEmpty() && !state.failed) {
                item {
                    Text(
                        labels.backlinksEmpty,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(vertical = 8.dp).testTag("backlinks-empty"),
                    )
                }
            } else {
                if (notes.isNotEmpty()) {
                    item(key = "header-notes") {
                        BacklinkGroupHeader(labels.backlinksNotes, notes.size)
                    }
                    items(notes, key = { "note:${it.fromPageId}:${it.objectId}" }) { item ->
                        val rowKey = "note:${item.fromPageId}:${item.objectId}"
                        BacklinkItemRow(
                            item = item,
                            labels = labels,
                            expanded = expandedKeys[rowKey] == true,
                            onToggleExpand = { expandedKeys[rowKey] = expandedKeys[rowKey] != true },
                            inkLayerVisible = inkLayerVisible,
                            onToggleInkLayer = null,
                            onClick = { onOpenNote(item, item.occurrences.firstOrNull()) },
                            onOccurrenceClick = { occ -> onOpenNote(item, occ) },
                        )
                    }
                }
                if (cards.isNotEmpty()) {
                    item(key = "header-cards") {
                        BacklinkGroupHeader(labels.backlinksFlashcards, cards.size)
                    }
                    items(cards, key = { "card:${it.fromPageId}:${it.objectId}" }) { item ->
                        val rowKey = "card:${item.fromPageId}:${item.objectId}"
                        BacklinkItemRow(
                            item = item,
                            labels = labels,
                            expanded = expandedKeys[rowKey] == true,
                            onToggleExpand = { expandedKeys[rowKey] = expandedKeys[rowKey] != true },
                            inkLayerVisible = inkLayerVisible,
                            onToggleInkLayer = null,
                            onClick = { onOpenFlashcard(item) },
                            onOccurrenceClick = { _ -> onOpenFlashcard(item) },
                        )
                    }
                }
                if (marks.isNotEmpty()) {
                    item(key = "header-marks") {
                        BacklinkGroupHeader(labels.backlinksAnnotationsInk, marks.size)
                    }
                    items(marks, key = { "${it.objectKind}:${it.fromPageId}:${it.objectId}" }) { item ->
                        val rowKey = "${item.objectKind}:${item.fromPageId}:${item.objectId}"
                        val isCurrentPageInk = item.objectKind == BacklinkObjectKind.InkPage &&
                            onToggleInkLayer != null &&
                            item.occurrences.any { it.pageIndex == state.pageIndex }
                        BacklinkItemRow(
                            item = item,
                            labels = labels,
                            expanded = expandedKeys[rowKey] == true,
                            onToggleExpand = { expandedKeys[rowKey] = expandedKeys[rowKey] != true },
                            inkLayerVisible = inkLayerVisible,
                            onToggleInkLayer = if (isCurrentPageInk) onToggleInkLayer else null,
                            onClick = {
                                if (item.objectKind == BacklinkObjectKind.InkPage) onOpenInkPage(item)
                                else onOpenAnnotation(item)
                            },
                            onOccurrenceClick = { _ ->
                                if (item.objectKind == BacklinkObjectKind.InkPage) onOpenInkPage(item)
                                else onOpenAnnotation(item)
                            },
                        )
                    }
                }
                if (recalls.isNotEmpty()) {
                    item(key = "header-recalls") {
                        BacklinkGroupHeader(labels.backlinksRecalls, recalls.size)
                    }
                    items(recalls, key = { "recall:${it.fromPageId}:${it.objectId}" }) { item ->
                        val rowKey = "recall:${item.fromPageId}:${item.objectId}"
                        BacklinkItemRow(
                            item = item,
                            labels = labels,
                            expanded = expandedKeys[rowKey] == true,
                            onToggleExpand = { expandedKeys[rowKey] = expandedKeys[rowKey] != true },
                            inkLayerVisible = inkLayerVisible,
                            onToggleInkLayer = null,
                            onClick = { onOpenRecall(item) },
                            onOccurrenceClick = { _ -> onOpenRecall(item) },
                        )
                    }
                }
                if (state.nextCursor != null) {
                    item(key = "load-more") {
                        TextButton(
                            onClick = state::loadMore,
                            enabled = !state.loadingMore,
                            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("backlinks-load-more"),
                        ) {
                            Text(if (state.loadingMore) labels.loading else labels.backlinksLoadMore)
                        }
                    }
                }
            }
        }

        if (footerActions != null) {
            HorizontalDivider(color = SaltTheme.colors.hairlineDivider)
            footerActions()
        }
    }
}

@Composable
private fun ScopeModeChip(
    label: String,
    selected: Boolean,
    tag: String,
    onClick: () -> Unit,
) {
    val energy = SaltTheme.colors.energyEmerald
    Surface(
        onClick = onClick,
        modifier = Modifier
            .heightIn(min = 48.dp)
            .testTag(tag)
            .semantics { this.selected = selected },
        shape = SaltContours.Pill,
        color = if (selected) energy.soft else SaltTheme.colors.surfaceSubtle,
        contentColor = if (selected) energy.onSoft else MaterialTheme.colorScheme.onSurfaceVariant,
        border = BorderStroke(1.dp, if (selected) energy.border else SaltTheme.colors.hairlineDivider),
    ) {
        Box(Modifier.padding(horizontal = 12.dp), contentAlignment = Alignment.Center) {
            Text(label, style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun BacklinkGroupHeader(title: String, count: Int) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(
            title,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            count.toString(),
            style = MaterialTheme.typography.labelSmall.saltTabularNums(),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun BacklinkItemRow(
    item: MaterialBacklinkItem,
    labels: SaltV08BetaStrings,
    expanded: Boolean,
    onToggleExpand: () -> Unit,
    inkLayerVisible: Boolean,
    onToggleInkLayer: (() -> Unit)?,
    onClick: () -> Unit,
    onOccurrenceClick: (BacklinkOccurrence) -> Unit,
) {
    val colors = SaltTheme.colors
    val icon = when (item.objectKind) {
        BacklinkObjectKind.Note -> Icons.Rounded.Description
        BacklinkObjectKind.Flashcard -> Icons.Rounded.Style
        BacklinkObjectKind.Annotation -> Icons.AutoMirrored.Rounded.StickyNote2
        BacklinkObjectKind.InkPage -> Icons.Rounded.Brush
        BacklinkObjectKind.Recall -> Icons.Rounded.History
        BacklinkObjectKind.ExamItem -> Icons.Rounded.History
        BacklinkObjectKind.Mistake -> Icons.Rounded.History
    }
    val displayTitle = when (item.objectKind) {
        BacklinkObjectKind.InkPage -> labels.inkLayerItem.replace("{count}", (item.strokeCount ?: 0).toString())
        BacklinkObjectKind.Annotation -> item.title.ifBlank {
            when (item.annotationKind) {
                PdfAnnotationKindDto.ParagraphHighlight -> labels.highlightParagraph
                PdfAnnotationKindDto.RegionBox -> labels.regionTool
                PdfAnnotationKindDto.StickyNote -> labels.stickyTool
                null -> labels.annotations
            }
        }
        else -> item.title.ifBlank { item.fromPageTitle }
    }
    Surface(
        modifier = Modifier.fillMaxWidth().testTag("backlink-row-${item.objectKind.name.lowercase()}-${item.objectId}"),
        shape = SaltContours.Card,
        color = colors.surfaceSubtle,
        border = BorderStroke(1.dp, colors.cardBorderSubtle),
    ) {
        Column(Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .clickable(role = Role.Button, onClick = onClick)
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(icon, contentDescription = null, modifier = Modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary)
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        displayTitle,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (item.summary.isNotBlank() && item.objectKind != BacklinkObjectKind.InkPage) {
                        Text(
                            item.summary,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        if (item.fromPageTitle.isNotBlank() && item.fromPageTitle != displayTitle) {
                            Text(
                                item.fromPageTitle,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        if (item.isDue == true) {
                            MiniBadge(labels.dueBadge, colors.energyAmber.soft, colors.energyAmber.onSoft)
                        }
                        if (item.isLeech == true) {
                            MiniBadge(labels.leechBadge, colors.energyCoral.soft, colors.energyCoral.onSoft)
                        }
                        if (item.hasStaleRef) {
                            MiniBadge(labels.staleRefBadge, MaterialTheme.colorScheme.errorContainer, MaterialTheme.colorScheme.onErrorContainer)
                        }
                        if (item.occurrenceCount > 1) {
                            MiniBadge(
                                labels.backlinksOccurrences.replace("{count}", item.occurrenceCount.toString()),
                                colors.energyCobalt.soft,
                                colors.energyCobalt.onSoft,
                            )
                        }
                    }
                }
                if (onToggleInkLayer != null) {
                    IconButton(
                        onClick = onToggleInkLayer,
                        modifier = Modifier.size(48.dp).testTag("backlinks-toggle-ink-visibility"),
                    ) {
                        Icon(
                            if (inkLayerVisible) Icons.Rounded.Visibility else Icons.Rounded.VisibilityOff,
                            contentDescription = if (inkLayerVisible) labels.hideInkLayer else labels.showInkLayer,
                        )
                    }
                }
                if (item.occurrences.size > 1) {
                    IconButton(
                        onClick = onToggleExpand,
                        modifier = Modifier.size(48.dp).testTag("backlink-expand-${item.objectId}"),
                    ) {
                        Icon(
                            if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                            contentDescription = labels.backlinksOccurrences.replace("{count}", item.occurrenceCount.toString()),
                        )
                    }
                }
            }
            if (expanded && item.occurrences.size > 1) {
                HorizontalDivider(color = colors.hairlineDivider)
                Column(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 4.dp)) {
                    item.occurrences.forEach { occ ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .clickable(role = Role.Button) { onOccurrenceClick(occ) }
                                .padding(vertical = 4.dp)
                                .testTag("backlink-occ-${item.objectId}-${occ.occurrence}"),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            val pageText = occ.pageIndex?.let { labels.pageLabel.replace("{page}", (it + 1).toString()) }
                                ?: labels.materialOnlyLinks
                            Text(pageText, style = MaterialTheme.typography.labelMedium.saltTabularNums())
                            val snippet = occ.snippet
                            if (!snippet.isNullOrBlank()) {
                                Text(
                                    snippet,
                                    modifier = Modifier.weight(1f),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            } else {
                                Spacer(Modifier.weight(1f))
                            }
                            if (occ.isStale) {
                                Icon(
                                    Icons.Rounded.WarningAmber,
                                    contentDescription = labels.staleRefBadge,
                                    modifier = Modifier.size(16.dp),
                                    tint = MaterialTheme.colorScheme.error,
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
private fun MiniBadge(
    text: String,
    bg: androidx.compose.ui.graphics.Color,
    fg: androidx.compose.ui.graphics.Color,
) {
    Surface(shape = SaltContours.Badge, color = bg, contentColor = fg) {
        Text(
            text,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
            style = MaterialTheme.typography.labelSmall.saltTabularNums(),
        )
    }
}

@Composable
internal fun StandaloneMaterialBacklinksDialog(
    material: MaterialItemViewDto,
    state: MaterialLinksState,
    onDismiss: () -> Unit,
    onOpenNote: (MaterialBacklinkItem, BacklinkOccurrence?) -> Unit,
    onOpenFlashcard: (MaterialBacklinkItem) -> Unit,
    onOpenPdfAtPage: (Int?, String?) -> Unit,
) {
    val labels = LocalSaltStrings.current.v08BetaStrings
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth(0.92f)
                .heightIn(min = 320.dp, max = 640.dp)
                .testTag("standalone-material-backlinks-dialog"),
            shape = SaltContours.Dialog,
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 4.dp,
        ) {
            Column(Modifier.fillMaxSize()) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(labels.viewBacklinks, style = MaterialTheme.typography.titleMedium)
                        Text(
                            material.material.displayTitle(),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    IconButton(onClick = state::refresh, modifier = Modifier.size(48.dp)) {
                        Icon(Icons.Rounded.Refresh, labels.retry)
                    }
                    IconButton(onClick = onDismiss, modifier = Modifier.size(48.dp)) {
                        Icon(Icons.Rounded.Close, labels.close)
                    }
                }
                HorizontalDivider(color = SaltTheme.colors.hairlineDivider)
                MaterialLinksPanel(
                    state = state,
                    labels = labels,
                    allowPageScope = false,
                    onOpenNote = onOpenNote,
                    onOpenFlashcard = onOpenFlashcard,
                    onOpenAnnotation = { item ->
                        val occ = item.occurrences.firstOrNull()
                        onOpenPdfAtPage(occ?.pageIndex, occ?.refId)
                    },
                    onOpenInkPage = { item ->
                        onOpenPdfAtPage(item.occurrences.firstOrNull()?.pageIndex, null)
                    },
                    onOpenRecall = { item ->
                        onOpenPdfAtPage(item.occurrences.firstOrNull()?.pageIndex, null)
                    },
                    allowPrivateToggle = material.pageIsPrivate,
                )
            }
        }
    }
}

@Composable
internal fun CardMaterialDetailDialog(
    request: CardDetailRequest,
    client: SaltNoteClient,
    onDismiss: () -> Unit,
    onOpenSource: (CardMaterialSourceSummary) -> Unit,
    onReviewCard: (pageId: String, cardId: String) -> Unit,
    onSourcesAttached: () -> Unit,
) {
    val labels = LocalSaltStrings.current.v08BetaStrings
    val strings = LocalSaltStrings.current
    var sources by remember(request.cardId) { mutableStateOf<List<CardMaterialSourceSummary>?>(null) }
    var visibleCount by remember(request.cardId) { mutableStateOf(10) }
    var linking by remember(request.cardId) { mutableStateOf(false) }
    var showAttachPicker by remember(request.cardId) { mutableStateOf(false) }
    var attachTrigger by remember(request.cardId) { mutableStateOf<String?>(null) }

    LaunchedEffect(client, request.pageId, request.cardId) {
        sources = withContext(Dispatchers.IO) {
            runCatching { client.getCardMaterialSources(request.pageId, request.cardId) }.getOrDefault(emptyList())
        }
    }
    LaunchedEffect(attachTrigger) {
        val refId = attachTrigger ?: return@LaunchedEffect
        linking = true
        val updated = withContext(Dispatchers.IO) {
            runCatching { client.attachCardMaterialSources(request.pageId, request.cardId, listOf(refId)) }.getOrNull()
        }
        linking = false
        attachTrigger = null
        if (updated != null) {
            sources = updated
            onSourcesAttached()
        }
    }

    AlertDialog(
        modifier = Modifier.testTag("card-material-detail-dialog"),
        onDismissRequest = onDismiss,
        shape = SaltContours.Dialog,
        title = { Text(labels.cardDetailTitle) },
        text = {
            LazyColumn(
                modifier = Modifier.fillMaxWidth().heightIn(max = 420.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                item {
                    Text(request.front, style = MaterialTheme.typography.titleSmall)
                    if (request.back.isNotBlank()) {
                        Spacer(Modifier.size(4.dp))
                        Text(
                            request.back,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                item {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        if (request.isDue) MiniBadge(labels.dueBadge, SaltTheme.colors.energyAmber.soft, SaltTheme.colors.energyAmber.onSoft)
                        if (request.isLeech) MiniBadge(labels.leechBadge, SaltTheme.colors.energyCoral.soft, SaltTheme.colors.energyCoral.onSoft)
                    }
                }
                item {
                    HorizontalDivider(color = SaltTheme.colors.hairlineDivider)
                    val list = sources
                    Text(
                        labels.cardSourcesTitle.replace("{count}", (list?.size ?: 0).toString()),
                        style = MaterialTheme.typography.labelLarge,
                    )
                }
                val loaded = sources
                if (loaded == null) {
                    item { Text(labels.loading, style = MaterialTheme.typography.bodySmall) }
                } else if (loaded.isEmpty()) {
                    item { Text(labels.cardNoSources, style = MaterialTheme.typography.bodySmall) }
                } else {
                    items(loaded.take(visibleCount), key = { "${it.materialId}:${it.refId}" }) { source ->
                        Surface(
                            onClick = { onOpenSource(source) },
                            modifier = Modifier.fillMaxWidth().testTag("card-detail-source-${source.refId}"),
                            shape = SaltContours.Card,
                            color = SaltTheme.colors.surfaceSubtle,
                            border = BorderStroke(1.dp, SaltTheme.colors.cardBorderSubtle),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Text(
                                        buildString {
                                            source.materialTitle?.takeIf { it.isNotBlank() }?.let {
                                                append(it)
                                                append(" · ")
                                            }
                                            append(labels.pageLabel.replace("{page}", (source.pageIndex + 1).toString()))
                                        },
                                        style = MaterialTheme.typography.labelMedium.saltTabularNums(),
                                    )
                                    if (source.excerpt.isNotBlank()) {
                                        Text(
                                            source.excerpt,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }
                                Icon(Icons.AutoMirrored.Rounded.OpenInNew, strings.v07BetaStrings.viewSource, Modifier.size(18.dp))
                            }
                        }
                    }
                    if (loaded.size > visibleCount) {
                        item {
                            TextButton(
                                onClick = { visibleCount += 10 },
                                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                            ) {
                                Text(labels.backlinksLoadMore)
                            }
                        }
                    }
                }
                if (request.availableAnchorRefIds.isNotEmpty()) {
                    item {
                        TextButton(
                            onClick = { showAttachPicker = !showAttachPicker },
                            enabled = !linking,
                            modifier = Modifier.heightIn(min = 48.dp),
                        ) {
                            Icon(Icons.Rounded.Link, null, Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(labels.cardLinkSource)
                        }
                    }
                    if (showAttachPicker) {
                        items(request.availableAnchorRefIds, key = { "attach:${it.first}" }) { (refId, desc) ->
                            TextButton(
                                onClick = {
                                    showAttachPicker = false
                                    attachTrigger = refId
                                },
                                enabled = !linking,
                                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                            ) {
                                Text(desc, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onReviewCard(request.pageId, request.cardId) },
                modifier = Modifier.heightIn(min = 48.dp),
            ) {
                Text(labels.cardReviewAction)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, modifier = Modifier.heightIn(min = 48.dp)) {
                Text(labels.close)
            }
        },
    )
}

@Composable
internal fun CardMaterialSourcePickerDialog(
    request: CardSourcePickerRequest,
    onDismiss: () -> Unit,
    onSelect: (CardMaterialSourceSummary) -> Unit,
) {
    val labels = LocalSaltStrings.current.v08BetaStrings
    var visibleCount by remember(request) { mutableStateOf(15) }
    AlertDialog(
        modifier = Modifier.testTag("card-source-picker-dialog"),
        onDismissRequest = onDismiss,
        shape = SaltContours.Dialog,
        title = { Text(labels.cardSourcePickerTitle) },
        text = {
            LazyColumn(
                modifier = Modifier.fillMaxWidth().heightIn(max = 400.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(request.sources.take(visibleCount), key = { "${it.materialId}:${it.refId}" }) { source ->
                    val inScope = source.refId in request.inScopeRefIds
                    Surface(
                        onClick = { onSelect(source) },
                        modifier = Modifier.fillMaxWidth().testTag("card-source-option-${source.refId}"),
                        shape = SaltContours.Card,
                        color = if (inScope) SaltTheme.colors.energyEmerald.soft else SaltTheme.colors.surfaceSubtle,
                        border = BorderStroke(
                            1.dp,
                            if (inScope) SaltTheme.colors.energyEmerald.border else SaltTheme.colors.cardBorderSubtle,
                        ),
                    ) {
                        Column(Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text(
                                    buildString {
                                        source.materialTitle?.takeIf { it.isNotBlank() }?.let {
                                            append(it)
                                            append(" · ")
                                        }
                                        append(labels.pageLabel.replace("{page}", (source.pageIndex + 1).toString()))
                                    },
                                    style = MaterialTheme.typography.labelLarge.saltTabularNums(),
                                )
                                if (inScope) {
                                    MiniBadge(labels.cardInScopeSource, SaltTheme.colors.energyEmerald.core, MaterialTheme.colorScheme.onPrimary)
                                }
                            }
                            if (source.excerpt.isNotBlank()) {
                                Text(
                                    source.excerpt,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
                if (request.sources.size > visibleCount) {
                    item {
                        TextButton(
                            onClick = { visibleCount += 15 },
                            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                        ) {
                            Text(labels.backlinksLoadMore)
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss, modifier = Modifier.heightIn(min = 48.dp)) {
                Text(labels.close)
            }
        },
    )
}
