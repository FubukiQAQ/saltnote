package com.saltnote.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.StickyNote2
import androidx.compose.material.icons.automirrored.rounded.TrendingUp
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CloudSync
import androidx.compose.material.icons.rounded.EditNote
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.RadioButtonUnchecked
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.School
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.saltnote.bridge.AtlasAggregateMetricsDto
import com.saltnote.bridge.AtlasPageCardItemDto
import com.saltnote.bridge.AtlasPageDetailDto
import com.saltnote.bridge.AtlasPageSummaryDto
import com.saltnote.bridge.AtlasReasonCodeDto
import com.saltnote.bridge.AtlasStatusDto
import com.saltnote.bridge.PageRangeDto
import com.saltnote.ui.components.displayTitle
import com.saltnote.ui.i18n.LocalSaltStrings
import com.saltnote.ui.i18n.SaltV08BetaStrings
import com.saltnote.ui.platform.PlatformBackHandler
import com.saltnote.ui.platform.formatUtcTimestamp
import com.saltnote.ui.state.AtlasState
import com.saltnote.ui.state.WindowTier
import com.saltnote.ui.state.resolveWindowTier
import com.saltnote.ui.theme.SaltContours
import com.saltnote.ui.theme.SaltTheme
import com.saltnote.ui.theme.saltTabularNums
import kotlin.math.roundToInt

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SaltAtlasScreen(
    state: AtlasState,
    onClose: () -> Unit,
    onOpenPage: (Int) -> Unit,
    onReviewScope: (ranges: List<PageRangeDto>, label: String) -> Unit,
    onStartRecall: (ranges: List<PageRangeDto>) -> Unit,
    onGenerateMaterials: (rangeText: String) -> Unit,
    onOpenCardDetail: (AtlasPageCardItemDto) -> Unit,
    onAddToPlan: (ranges: List<PageRangeDto>) -> Unit = {},
    onOpenMistakes: () -> Unit = {},
) {
    val labels = LocalSaltStrings.current.v08BetaStrings
    var showAddRange by remember(state) { mutableStateOf(false) }

    PlatformBackHandler(enabled = !showAddRange, onBack = onClose)

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val tier = resolveWindowTier(maxWidth.value)
        val expanded = tier == WindowTier.Expanded
        Surface(
            modifier = Modifier.fillMaxSize().testTag("salt-atlas-screen"),
            color = MaterialTheme.colorScheme.background,
        ) {
            Column(Modifier.fillMaxSize()) {
                // Top Bar
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(onClick = onClose, modifier = Modifier.size(48.dp).testTag("atlas-back")) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, labels.back)
                    }
                    Column(Modifier.weight(1f).padding(horizontal = 4.dp)) {
                        Text(
                            labels.saltAtlasTitle,
                            style = MaterialTheme.typography.titleMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            state.material.material.displayTitle(),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (state.totalPages != null && state.totalPages > 0) {
                        TextButton(
                            onClick = { showAddRange = true },
                            modifier = Modifier.heightIn(min = 48.dp).testTag("atlas-add-range-btn"),
                        ) {
                            Icon(Icons.Rounded.Add, null, Modifier.size(18.dp))
                            Spacer(Modifier.width(4.dp))
                            Text(labels.atlasAddSection)
                        }
                    }
                    IconButton(onClick = { state.refresh() }, modifier = Modifier.size(48.dp)) {
                        Icon(Icons.Rounded.Refresh, labels.retry)
                    }
                }
                HorizontalDivider(color = SaltTheme.colors.hairlineDivider)

                val summary = state.summary
                if (state.loading && summary == null) {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text(labels.loading)
                    }
                } else if (state.failed && summary == null) {
                    Column(
                        Modifier.fillMaxSize().padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                    ) {
                        Text(labels.backlinksFailed, color = MaterialTheme.colorScheme.error)
                        TextButton(onClick = { state.refresh() }, modifier = Modifier.heightIn(min = 48.dp)) {
                            Text(labels.retry)
                        }
                    }
                } else if (summary != null) {
                    if (summary.indexRefreshPending) {
                        Row(
                            Modifier.fillMaxWidth().background(SaltTheme.colors.energyAmber.soft).padding(horizontal = 12.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(labels.indexRefreshPending, Modifier.weight(1f), color = SaltTheme.colors.energyAmber.onSoft)
                            TextButton(onClick = state::rebuildIndex, enabled = !state.rebuildingIndex, modifier = Modifier.heightIn(min = 48.dp)) {
                                Text(labels.rebuildIndexAction)
                            }
                        }
                    }

                    val activeMetrics = summary.selectedScope ?: summary.whole
                    val activeScopeLabel = state.selectedRangeName ?: state.material.material.displayTitle()

                    if (expanded) {
                        Row(Modifier.fillMaxSize()) {
                            Column(Modifier.weight(1.35f).fillMaxHeight().padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                AtlasOverviewCard(
                                    metrics = activeMetrics,
                                    labels = labels,
                                    scopeRanges = state.activeRanges,
                                    scopeLabel = activeScopeLabel,
                                    onReviewScope = onReviewScope,
                                    onStartRecall = onStartRecall,
                                    onGenerateMaterials = {
                                        val rangeText = formatRangeInput(state.activeRanges, state.totalPages)
                                        onGenerateMaterials(rangeText)
                                    },
                                    onInspectLeeches = {
                                        summary.pages.firstOrNull { it.leechCardCount > 0 }?.let { state.selectPage(it.pageIndex) }
                                    },
                                    onAddToPlan = onAddToPlan,
                                    onOpenMistakes = onOpenMistakes,
                                )
                                AtlasSectionsAndPriority(state, summary, labels)
                                AtlasPageGrid(
                                    pages = visibleAtlasPages(summary.pages, state.activeRanges),
                                    selectedPage = state.selectedPageIndex,
                                    labels = labels,
                                    onSelectPage = state::selectPage,
                                    modifier = Modifier.weight(1f),
                                )
                            }
                            Surface(
                                modifier = Modifier.width(340.dp).fillMaxHeight(),
                                color = SaltTheme.colors.surfaceSection,
                            ) {
                                AtlasPageDetailPane(
                                    detail = state.pageDetail,
                                    loading = state.detailLoading,
                                    labels = labels,
                                    onOpenPage = onOpenPage,
                                    onReviewPage = { pageIdx ->
                                        onReviewScope(
                                            listOf(PageRangeDto(pageIdx, pageIdx)),
                                            labels.pageLabel.replace("{page}", (pageIdx + 1).toString()),
                                        )
                                    },
                                    onStartRecallPage = { pageIdx -> onStartRecall(listOf(PageRangeDto(pageIdx, pageIdx))) },
                                    onOpenCardDetail = onOpenCardDetail,
                                )
                            }
                        }
                    } else {
                        LazyColumn(
                            modifier = Modifier.fillMaxSize().padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            item {
                                AtlasOverviewCard(
                                    metrics = activeMetrics,
                                    labels = labels,
                                    scopeRanges = state.activeRanges,
                                    scopeLabel = activeScopeLabel,
                                    onReviewScope = onReviewScope,
                                    onStartRecall = onStartRecall,
                                    onGenerateMaterials = {
                                        onGenerateMaterials(formatRangeInput(state.activeRanges, state.totalPages))
                                    },
                                    onInspectLeeches = {
                                        summary.pages.firstOrNull { it.leechCardCount > 0 }?.let { state.selectPage(it.pageIndex) }
                                    },
                                    onAddToPlan = onAddToPlan,
                                    onOpenMistakes = onOpenMistakes,
                                )
                            }
                            item { AtlasSectionsAndPriority(state, summary, labels) }
                            item {
                                val pages = visibleAtlasPages(summary.pages, state.activeRanges)
                                Box(Modifier.fillMaxWidth().heightIn(min = 180.dp, max = 320.dp)) {
                                    AtlasPageGrid(
                                        pages = pages,
                                        selectedPage = state.selectedPageIndex,
                                        labels = labels,
                                        onSelectPage = state::selectPage,
                                    )
                                }
                            }
                            item {
                                Surface(
                                    modifier = Modifier.fillMaxWidth(),
                                    shape = SaltContours.Card,
                                    color = SaltTheme.colors.surfaceSection,
                                    border = BorderStroke(1.dp, SaltTheme.colors.cardBorderSubtle),
                                ) {
                                    AtlasPageDetailPane(
                                        detail = state.pageDetail,
                                        loading = state.detailLoading,
                                        labels = labels,
                                        onOpenPage = onOpenPage,
                                        onReviewPage = { pageIdx ->
                                            onReviewScope(
                                                listOf(PageRangeDto(pageIdx, pageIdx)),
                                                labels.pageLabel.replace("{page}", (pageIdx + 1).toString()),
                                            )
                                        },
                                        onStartRecallPage = { pageIdx -> onStartRecall(listOf(PageRangeDto(pageIdx, pageIdx))) },
                                        onOpenCardDetail = onOpenCardDetail,
                                        nestedInScroll = true,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        if (showAddRange && state.totalPages != null && state.totalPages > 0) {
            AtlasAddRangeDialog(
                maxPage = state.totalPages,
                labels = labels,
                onDismiss = { showAddRange = false },
                onSave = { name, start, end ->
                    showAddRange = false
                    state.addNamedRange(name, start, end)
                },
            )
        }
    }
}

private fun visibleAtlasPages(pages: List<AtlasPageSummaryDto>, ranges: List<PageRangeDto>): List<AtlasPageSummaryDto> =
    if (ranges.isEmpty()) pages else pages.filter { p -> ranges.any { p.pageIndex in it.startPage..it.endPage } }

private fun formatRangeInput(ranges: List<PageRangeDto>, totalPages: Int?): String {
    if (ranges.isNotEmpty()) {
        return ranges.joinToString(",") { r ->
            if (r.startPage == r.endPage) "${r.startPage + 1}" else "${r.startPage + 1}-${r.endPage + 1}"
        }
    }
    val end = (totalPages ?: 1).coerceAtMost(5)
    return if (end <= 1) "1" else "1-$end"
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AtlasOverviewCard(
    metrics: AtlasAggregateMetricsDto,
    labels: SaltV08BetaStrings,
    scopeRanges: List<PageRangeDto>,
    scopeLabel: String,
    onReviewScope: (List<PageRangeDto>, String) -> Unit,
    onStartRecall: (List<PageRangeDto>) -> Unit,
    onGenerateMaterials: () -> Unit,
    onInspectLeeches: () -> Unit,
    onAddToPlan: (List<PageRangeDto>) -> Unit = {},
    onOpenMistakes: () -> Unit = {},
) {
    val v10 = LocalSaltStrings.current.v10RcStrings
    val style = statusVisual(metrics.status, labels)
    Surface(
        modifier = Modifier.fillMaxWidth().testTag("atlas-overview-card"),
        shape = SaltContours.Card,
        color = SaltTheme.colors.surfaceSection,
        border = BorderStroke(1.dp, SaltTheme.colors.cardBorderSubtle),
    ) {
        Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                AtlasStatusPill(style)
                val linkedText = if (metrics.totalPages != null) {
                    labels.atlasCoverageLinked
                        .replace("{linked}", metrics.linkedPageCount.toString())
                        .replace("{total}", metrics.totalPages.toString())
                } else {
                    labels.atlasCoverageLinkedUnknown.replace("{linked}", metrics.linkedPageCount.toString())
                }
                val assessedText = if (metrics.totalPages != null) {
                    labels.atlasCoverageAssessed
                        .replace("{assessed}", metrics.assessedPageCount.toString())
                        .replace("{total}", metrics.totalPages.toString())
                } else {
                    labels.atlasCoverageAssessedUnknown.replace("{assessed}", metrics.assessedPageCount.toString())
                }
                Text(
                    "$linkedText · $assessedText",
                    style = MaterialTheme.typography.labelMedium.saltTabularNums(),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Text(
                labels.atlasStatsSummary
                    .replace("{cards}", metrics.distinctCardCount.toString())
                    .replace("{due}", metrics.dueCardCount.toString())
                    .replace("{leech}", metrics.leechCardCount.toString()),
                style = MaterialTheme.typography.bodyMedium.saltTabularNums(),
                fontWeight = FontWeight.Medium,
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                metrics.estimatedRetrievability?.let { r ->
                    Text(
                        labels.atlasRetrievabilityLabel
                            .replace("{pct}", (r * 100f).roundToInt().toString())
                            .replace("{count}", metrics.retrievabilitySampleCount.toString()),
                        style = MaterialTheme.typography.bodySmall.saltTabularNums(),
                    )
                }
                if (metrics.unpracticedCardCount > 0) {
                    Text(
                        labels.atlasUnpracticedBadge.replace("{count}", metrics.unpracticedCardCount.toString()),
                        style = MaterialTheme.typography.bodySmall.saltTabularNums(),
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
                if (metrics.recallCount > 0) {
                    Text(
                        formatAtlasRecallSummary(
                            recallCount = metrics.recallCount,
                            lastRecallUtc = metrics.lastRecallUtc,
                            lastRecallAssisted = metrics.lastRecallAssisted,
                            adoptedMissingCount = metrics.adoptedMissingCount,
                            createdCardCount = metrics.recallCreatedCardCount,
                            labels = labels,
                        ),
                        style = MaterialTheme.typography.bodySmall.saltTabularNums(),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.testTag("atlas-whole-recall-stats"),
                    )
                }
                if (metrics.examCount > 0 || metrics.openMistakeCount > 0) {
                    Text(
                        "${v10.exam.examWorkspaceTitle}: ${metrics.examCount} · ${v10.exam.mistakesBookTitle}: ${metrics.openMistakeCount}",
                        style = MaterialTheme.typography.bodySmall.saltTabularNums(),
                        color = SaltTheme.colors.energyCobalt.core,
                    )
                }
            }

            if (metrics.distinctCardCount == 0) {
                Text(
                    labels.atlasColdStartHint,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.testTag("atlas-cold-start"),
                )
            }

            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedButton(
                    onClick = { onAddToPlan(scopeRanges) },
                    modifier = Modifier.heightIn(min = 48.dp),
                ) {
                    Text(v10.plan.addToPlanAction)
                }
                if (metrics.openMistakeCount > 0) {
                    OutlinedButton(
                        onClick = onOpenMistakes,
                        modifier = Modifier.heightIn(min = 48.dp),
                    ) {
                        Text("${v10.exam.mistakesBookTitle} (${metrics.openMistakeCount})")
                    }
                }
                if (metrics.dueCardCount > 0) {
                    Button(
                        onClick = { onReviewScope(scopeRanges, scopeLabel) },
                        modifier = Modifier.heightIn(min = 48.dp).testTag("atlas-review-scope-btn"),
                    ) {
                        Icon(Icons.Rounded.PlayArrow, null, Modifier.size(18.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(labels.atlasReviewDuePages)
                    }
                } else if (metrics.leechCardCount > 0) {
                    OutlinedButton(
                        onClick = onInspectLeeches,
                        modifier = Modifier.heightIn(min = 48.dp),
                    ) {
                        Text(labels.atlasViewLeeches)
                    }
                }
                OutlinedButton(
                    onClick = { onStartRecall(scopeRanges) },
                    modifier = Modifier.heightIn(min = 48.dp).testTag("atlas-start-recall-btn"),
                ) {
                    Icon(Icons.Rounded.EditNote, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(labels.atlasStartRecall)
                }
                if (metrics.distinctCardCount == 0) {
                    TextButton(
                        onClick = onGenerateMaterials,
                        modifier = Modifier.heightIn(min = 48.dp),
                    ) {
                        Icon(Icons.Rounded.AutoAwesome, null, Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(labels.generate)
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AtlasSectionsAndPriority(
    state: AtlasState,
    summary: com.saltnote.bridge.MaterialAtlasSummaryDto,
    labels: SaltV08BetaStrings,
) {
    if (summary.namedRanges.isNotEmpty()) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(labels.atlasNamedRanges, style = MaterialTheme.typography.labelLarge)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                summary.namedRanges.forEach { range ->
                    val isSelected = state.selectedRangeName == range.name
                    val energy = SaltTheme.colors.energyEmerald
                    Surface(
                        onClick = { state.selectNamedRange(range.name) },
                        modifier = Modifier.heightIn(min = 48.dp).testTag("atlas-range-${range.name}").semantics { selected = isSelected },
                        shape = SaltContours.Pill,
                        color = if (isSelected) energy.soft else SaltTheme.colors.surfaceSubtle,
                        contentColor = if (isSelected) energy.onSoft else MaterialTheme.colorScheme.onSurface,
                        border = BorderStroke(1.dp, if (isSelected) energy.border else SaltTheme.colors.hairlineDivider),
                    ) {
                        Row(Modifier.padding(start = 12.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                "${range.name} (${range.metrics.dueCardCount})",
                                style = MaterialTheme.typography.labelMedium.saltTabularNums(),
                            )
                            IconButton(
                                onClick = { state.removeNamedRange(range.name) },
                                modifier = Modifier.size(36.dp),
                            ) {
                                Icon(Icons.Rounded.Close, labels.removeRange, Modifier.size(16.dp))
                            }
                        }
                    }
                }
            }
        }
    }
    if (summary.priorityPages.isNotEmpty()) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(labels.atlasPriorityList, style = MaterialTheme.typography.labelLarge)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                summary.priorityPages.take(12).forEach { pageIdx ->
                    val pageSummary = summary.pages.firstOrNull { it.pageIndex == pageIdx }
                    val visual = pageSummary?.let { statusVisual(it.status, labels) }
                    Surface(
                        onClick = { state.selectPage(pageIdx) },
                        modifier = Modifier.heightIn(min = 48.dp).testTag("atlas-priority-$pageIdx"),
                        shape = SaltContours.Pill,
                        color = visual?.bg ?: SaltTheme.colors.energyAmber.soft,
                        contentColor = visual?.fg ?: SaltTheme.colors.energyAmber.onSoft,
                    ) {
                        Row(
                            Modifier.padding(horizontal = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            if (visual != null) Icon(visual.icon, null, Modifier.size(15.dp))
                            Text(
                                labels.pageLabel.replace("{page}", (pageIdx + 1).toString()),
                                style = MaterialTheme.typography.labelMedium.saltTabularNums(),
                            )
                            if (pageSummary != null && pageSummary.dueCardCount > 0) {
                                Text(
                                    "· ${pageSummary.dueCardCount}",
                                    style = MaterialTheme.typography.labelSmall.saltTabularNums(),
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
private fun AtlasPageGrid(
    pages: List<AtlasPageSummaryDto>,
    selectedPage: Int?,
    labels: SaltV08BetaStrings,
    onSelectPage: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    LazyVerticalGrid(
        columns = GridCells.Adaptive(minSize = 112.dp),
        modifier = modifier.fillMaxWidth().testTag("atlas-page-grid"),
        contentPadding = PaddingValues(vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        items(pages, key = { it.pageIndex }) { page ->
            val visual = statusVisual(page.status, labels)
            val isSelected = selectedPage == page.pageIndex
            Surface(
                onClick = { onSelectPage(page.pageIndex) },
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 76.dp)
                    .testTag("atlas-cell-${page.pageIndex}")
                    .semantics { selected = isSelected },
                shape = SaltContours.Card,
                color = if (isSelected) SaltTheme.colors.energyEmerald.soft else visual.bg,
                border = BorderStroke(
                    width = if (isSelected) 2.dp else 1.dp,
                    color = if (isSelected) SaltTheme.colors.energyEmerald.core else SaltTheme.colors.cardBorderSubtle,
                ),
            ) {
                Column(
                    Modifier.fillMaxWidth().padding(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            labels.pageLabel.replace("{page}", (page.pageIndex + 1).toString()),
                            style = MaterialTheme.typography.labelLarge.saltTabularNums(),
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.weight(1f),
                        )
                        if (page.annotationCount > 0 || page.inkStrokeCount > 0) {
                            Icon(Icons.AutoMirrored.Rounded.StickyNote2, labels.annotations, Modifier.size(14.dp))
                        }
                        if (page.dueCardCount > 0) {
                            Surface(
                                shape = SaltContours.Badge,
                                color = SaltTheme.colors.energyCoral.soft,
                                contentColor = SaltTheme.colors.energyCoral.onSoft,
                            ) {
                                Text(
                                    page.dueCardCount.toString(),
                                    modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp),
                                    style = MaterialTheme.typography.labelSmall.saltTabularNums(),
                                )
                            }
                        }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        Icon(visual.icon, null, Modifier.size(14.dp), tint = visual.fg)
                        Text(
                            visual.label,
                            style = MaterialTheme.typography.labelSmall,
                            color = visual.fg,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    page.estimatedRetrievability?.let { r ->
                        Text(
                            "${(r * 100f).roundToInt()}%",
                            style = MaterialTheme.typography.labelSmall.saltTabularNums(),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AtlasPageDetailPane(
    detail: AtlasPageDetailDto?,
    loading: Boolean,
    labels: SaltV08BetaStrings,
    onOpenPage: (Int) -> Unit,
    onReviewPage: (Int) -> Unit,
    onStartRecallPage: (Int) -> Unit,
    onOpenCardDetail: (AtlasPageCardItemDto) -> Unit,
    nestedInScroll: Boolean = false,
) {
    Column(
        Modifier.fillMaxWidth().padding(12.dp).testTag("atlas-page-detail"),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (loading && detail == null) {
            Text(labels.loading)
            return@Column
        }
        val current = detail ?: return@Column
        val summary = current.summary
        val visual = statusVisual(summary.status, labels)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                labels.pageLabel.replace("{page}", (summary.pageIndex + 1).toString()),
                style = MaterialTheme.typography.titleMedium.saltTabularNums(),
            )
            AtlasStatusPill(visual)
        }
        Text(
            labels.atlasStatsSummary
                .replace("{cards}", summary.linkedCardCount.toString())
                .replace("{due}", summary.dueCardCount.toString())
                .replace("{leech}", summary.leechCardCount.toString()),
            style = MaterialTheme.typography.bodySmall.saltTabularNums(),
        )
        summary.estimatedRetrievability?.let { r ->
            Text(
                labels.atlasRetrievabilityLabel
                    .replace("{pct}", (r * 100f).roundToInt().toString())
                    .replace("{count}", summary.retrievabilitySampleCount.toString()),
                style = MaterialTheme.typography.bodySmall.saltTabularNums(),
            )
        }
        if (summary.unpracticedCardCount > 0) {
            Text(
                labels.atlasUnpracticedBadge.replace("{count}", summary.unpracticedCardCount.toString()),
                style = MaterialTheme.typography.bodySmall.saltTabularNums(),
                color = MaterialTheme.colorScheme.primary,
            )
        }
        if (summary.recallCount > 0) {
            Text(
                formatAtlasRecallSummary(
                    recallCount = summary.recallCount,
                    lastRecallUtc = summary.lastRecallUtc,
                    lastRecallAssisted = summary.lastRecallAssisted,
                    adoptedMissingCount = summary.adoptedMissingCount,
                    createdCardCount = summary.recallCreatedCardCount,
                    labels = labels,
                ),
                style = MaterialTheme.typography.bodySmall.saltTabularNums(),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.testTag("atlas-page-recall-stats"),
            )
        }
        if (summary.reasons.isNotEmpty()) {
            Text(labels.atlasWhyReview, style = MaterialTheme.typography.labelLarge)
            summary.reasons.forEach { reason ->
                Text(
                    "• ${reasonText(reason, labels)}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Button(
                onClick = { onOpenPage(summary.pageIndex) },
                modifier = Modifier.heightIn(min = 48.dp).testTag("atlas-open-page-btn"),
            ) {
                Text(labels.atlasViewOriginal)
            }
            if (summary.dueCardCount > 0) {
                OutlinedButton(
                    onClick = { onReviewPage(summary.pageIndex) },
                    modifier = Modifier.heightIn(min = 48.dp).testTag("atlas-review-page-btn"),
                ) {
                    Text(labels.atlasReviewThisPage)
                }
            }
            OutlinedButton(
                onClick = { onStartRecallPage(summary.pageIndex) },
                modifier = Modifier.heightIn(min = 48.dp).testTag("atlas-recall-page-btn"),
            ) {
                Text(labels.atlasStartRecall)
            }
        }
        HorizontalDivider(color = SaltTheme.colors.hairlineDivider)
        if (current.cards.isEmpty()) {
            Text(labels.atlasNoDueInScope, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        } else if (nestedInScroll) {
            current.cards.forEach { card ->
                AtlasCardRow(card, labels) { onOpenCardDetail(card) }
            }
        } else {
            LazyColumn(
                modifier = Modifier.weight(1f).fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                items(current.cards, key = { it.cardId }) { card ->
                    AtlasCardRow(card, labels) { onOpenCardDetail(card) }
                }
            }
        }
    }
}

@Composable
private fun AtlasCardRow(card: AtlasPageCardItemDto, labels: SaltV08BetaStrings, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth().testTag("atlas-card-${card.cardId}"),
        shape = SaltContours.Card,
        color = SaltTheme.colors.surfaceSubtle,
        border = BorderStroke(1.dp, SaltTheme.colors.cardBorderSubtle),
    ) {
        Column(Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(card.front, style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (card.isLeech) Text(labels.leechBadge, style = MaterialTheme.typography.labelSmall, color = SaltTheme.colors.energyCoral.core)
                if (card.isDue) Text(labels.dueBadge, style = MaterialTheme.typography.labelSmall, color = SaltTheme.colors.energyAmber.core)
                if (card.isUnpracticed) {
                    Text(labels.atlasUnpracticedBadge.replace("{count}", "1"), style = MaterialTheme.typography.labelSmall)
                } else if (card.retrievability != null) {
                    Text("${(card.retrievability!! * 100f).roundToInt()}%", style = MaterialTheme.typography.labelSmall.saltTabularNums())
                }
            }
        }
    }
}

@Composable
private fun AtlasAddRangeDialog(
    maxPage: Int,
    labels: SaltV08BetaStrings,
    onDismiss: () -> Unit,
    onSave: (name: String, startZeroBased: Int, endZeroBased: Int) -> Unit,
) {
    var name by remember { mutableStateOf("") }
    var first by remember { mutableStateOf("1") }
    var last by remember { mutableStateOf(maxPage.toString()) }
    val start = first.toIntOrNull()?.takeIf { it in 1..maxPage }
    val end = last.toIntOrNull()?.takeIf { start != null && it in start..maxPage }
    val numbers = KeyboardOptions(keyboardType = KeyboardType.Number)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(labels.atlasAddSection) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(name, { name = it.take(120) }, label = { Text(labels.rangeName) }, singleLine = true)
                OutlinedTextField(first, { first = it }, label = { Text(labels.firstPage) }, singleLine = true, keyboardOptions = numbers)
                OutlinedTextField(last, { last = it }, label = { Text(labels.lastPage) }, singleLine = true, keyboardOptions = numbers)
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onSave(name.trim(), requireNotNull(start) - 1, requireNotNull(end) - 1) },
                enabled = name.isNotBlank() && start != null && end != null,
                modifier = Modifier.heightIn(min = 48.dp),
            ) { Text(labels.saveRange) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, modifier = Modifier.heightIn(min = 48.dp)) { Text(labels.cancel) }
        },
    )
}

private data class AtlasVisual(val label: String, val icon: ImageVector, val bg: Color, val fg: Color)

@Composable
private fun statusVisual(status: AtlasStatusDto, labels: SaltV08BetaStrings): AtlasVisual {
    val colors = SaltTheme.colors
    return when (status) {
        AtlasStatusDto.Incomplete -> AtlasVisual(labels.atlasStatusIncomplete, Icons.Rounded.CloudSync, colors.surfaceSubtle, MaterialTheme.colorScheme.onSurfaceVariant)
        AtlasStatusDto.Unassessed -> AtlasVisual(labels.atlasStatusUnassessed, Icons.Rounded.RadioButtonUnchecked, colors.surfaceSubtle, MaterialTheme.colorScheme.onSurfaceVariant)
        AtlasStatusDto.FocusReview -> AtlasVisual(labels.atlasStatusFocusReview, Icons.Rounded.WarningAmber, colors.energyCoral.soft, colors.energyCoral.onSoft)
        AtlasStatusDto.DueReview -> AtlasVisual(labels.atlasStatusDueReview, Icons.Rounded.Schedule, colors.energyAmber.soft, colors.energyAmber.onSoft)
        AtlasStatusDto.RecentlyStable -> AtlasVisual(labels.atlasStatusRecentlyStable, Icons.Rounded.CheckCircle, colors.energyEmerald.soft, colors.energyEmerald.onSoft)
        AtlasStatusDto.Learning -> AtlasVisual(labels.atlasStatusLearning, Icons.AutoMirrored.Rounded.TrendingUp, colors.energyCobalt.soft, colors.energyCobalt.onSoft)
    }
}

@Composable
private fun AtlasStatusPill(visual: AtlasVisual) {
    Surface(shape = SaltContours.Pill, color = visual.bg, contentColor = visual.fg) {
        Row(
            Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Icon(visual.icon, null, Modifier.size(15.dp))
            Text(visual.label, style = MaterialTheme.typography.labelMedium)
        }
    }
}

private fun reasonText(code: AtlasReasonCodeDto, labels: SaltV08BetaStrings): String = when (code) {
    AtlasReasonCodeDto.PendingSync -> labels.atlasReasonPendingSync
    AtlasReasonCodeDto.IndexRefreshPending -> labels.atlasReasonIndexPending
    AtlasReasonCodeDto.StateRefreshNeeded -> labels.atlasReasonStateRefresh
    AtlasReasonCodeDto.NoReviewsYet -> labels.atlasReasonNoReviews
    AtlasReasonCodeDto.HasUnpracticedCards -> labels.atlasReasonUnpracticed
    AtlasReasonCodeDto.HasLeechCard -> labels.atlasReasonLeech
    AtlasReasonCodeDto.LowRetrievability -> labels.atlasReasonLowRetrievability
    AtlasReasonCodeDto.HasDueCards -> labels.atlasReasonDue
    AtlasReasonCodeDto.HighRetrievability -> labels.atlasReasonStable
    AtlasReasonCodeDto.InProgress -> labels.atlasReasonInProgress
    AtlasReasonCodeDto.HasAnnotationsOnly -> labels.atlasReasonAnnotationsOnly
}

private fun formatAtlasRecallSummary(
    recallCount: Int,
    lastRecallUtc: Long?,
    lastRecallAssisted: Boolean?,
    adoptedMissingCount: Int,
    createdCardCount: Int,
    labels: SaltV08BetaStrings,
): String = buildList {
    add(labels.atlasRecallActivity.replace("{count}", recallCount.toString()))
    if (lastRecallUtc != null && lastRecallUtc > 0L) {
        add(formatUtcTimestamp(lastRecallUtc))
    }
    if (lastRecallAssisted == true) {
        add(labels.atlasAssistedTag)
    }
    if (adoptedMissingCount > 0 || createdCardCount > 0) {
        add(
            labels.atlasRecallGapsAndCards
                .replace("{gaps}", adoptedMissingCount.toString())
                .replace("{cards}", createdCardCount.toString()),
        )
    }
}.joinToString(" · ")
