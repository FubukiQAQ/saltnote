package com.saltnote.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Insights
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.saltnote.bridge.HaloCitationDto
import com.saltnote.bridge.RelatedNoteSparkDto
import com.saltnote.ui.i18n.LocalSaltStrings
import com.saltnote.ui.state.SaltAppState
import com.saltnote.ui.state.WeaknessBriefingState
import com.saltnote.ui.theme.SaltTheme
import kotlin.math.roundToInt

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun MasteryRadarSection(
    state: SaltAppState,
    compactMode: Boolean,
    onStartFocusedReview: (pageId: String?, tag: String?, label: String) -> Unit,
    onOpenBriefing: (scopeType: String, scopeKey: String, title: String) -> Unit,
) {
    val strings = LocalSaltStrings.current
    val insights = state.learningInsights ?: return
    var expanded by remember(compactMode) { mutableStateOf(!compactMode) }
    SaltTonalSection(containerColor = SaltTheme.colors.paperSalt, contentPadding = if (compactMode) 12.dp else 18.dp) {
        SaltSectionHeader(
            icon = Icons.Rounded.Insights,
            title = strings.masteryRadarTitle,
            trailing = if (compactMode) {
                {
                    IconButton(onClick = { expanded = !expanded }, modifier = Modifier.size(36.dp)) {
                        Icon(
                            if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                            if (expanded) strings.collapseDetails else strings.expandDetails,
                        )
                    }
                }
            } else null,
        )
        if (expanded && insights.totalCards == 0) {
            Text(strings.masteryEmptyHint, style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (expanded && insights.totalCards > 0) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                MasteryMetric(strings.masteryAvgRetention, "${(insights.avgRetrievability * 100).roundToInt()}%", Modifier.weight(1f))
                MasteryMetric(strings.masteryReviewed7d, insights.reviewedLast7d.toString(), Modifier.weight(1f))
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                MasteryMetric(strings.masteryCriticalCount, insights.criticalRescueCount.toString(), Modifier.weight(1f))
                MasteryMetric(strings.masteryLeechCount, insights.leechCount.toString(), Modifier.weight(1f))
            }
            val topics = insights.weakestPages.take(2) + insights.weakestTags.take(2)
            if (topics.isNotEmpty()) {
                SaltHairlineDivider()
                Text(strings.weakestTopicsTitle, style = MaterialTheme.typography.titleSmall)
            }
            topics.forEach { topic ->
                val label = if (topic.isTag) "#${topic.label.removePrefix("#")}" else topic.label
                val scopeType = if (topic.isTag) "tag" else "page"
                val scopeKey = topic.pageId ?: topic.key
                Column(Modifier.fillMaxWidth()) {
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium,
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text("${(topic.avgRetrievability * 100).roundToInt()}%",
                            style = MaterialTheme.typography.labelMedium)
                    }
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        SaltAssistChip(
                            onClick = {
                                onStartFocusedReview(topic.pageId, topic.key.takeIf { topic.isTag }, label)
                            },
                            label = { Text(strings.startFocusedReview) },
                        )
                        SaltAssistChip(
                            onClick = { onOpenBriefing(scopeType, scopeKey, "${strings.weaknessBriefingTitle} · $label") },
                            label = { Text(strings.openWeaknessBriefing) },
                        )
                    }
                }
            }
            FilledTonalButton(onClick = { onOpenBriefing("global", "", strings.weaknessBriefingTitle) }) {
                Text(strings.weaknessBriefingTitle)
            }
        }
    }
}

@Composable
private fun MasteryMetric(label: String, value: String, modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier,
        shape = MaterialTheme.shapes.medium,
        color = SaltTheme.colors.haloEmeraldSoft,
    ) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
            Text(value, style = MaterialTheme.typography.titleMedium)
            Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
fun WeaknessBriefingDialog(
    briefing: WeaknessBriefingState,
    onOpenCitation: (String) -> Unit,
    onSaveAsSubDoc: () -> Unit,
    onCloseAndCancel: () -> Unit,
) {
    val strings = LocalSaltStrings.current
    AlertDialog(
        onDismissRequest = onCloseAndCancel,
        title = { Text(briefing.title) },
        text = {
            Column(
                Modifier.fillMaxWidth().heightIn(max = 430.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (briefing.isStreaming || briefing.isSaving) {
                    LinearProgressIndicator(Modifier.fillMaxWidth(), color = SaltTheme.colors.haloEmerald)
                }
                briefing.errorMessage?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                if (briefing.markdown.isNotBlank()) MarkdownContent(briefing.markdown)
                LearningCitationChips(briefing.citations, onOpenCitation)
                if (briefing.savedDocId != null) {
                    Text(strings.savedAsSubDocumentToast, style = MaterialTheme.typography.labelMedium)
                }
            }
        },
        confirmButton = {
            if (!briefing.isStreaming && briefing.errorMessage == null && briefing.markdown.isNotBlank() &&
                briefing.savedDocId == null
            ) {
                FilledTonalButton(onClick = onSaveAsSubDoc, enabled = !briefing.isSaving) {
                    Text(strings.saveAsSubDocument)
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onCloseAndCancel) { Text(if (briefing.isStreaming) strings.cancel else strings.close) }
        },
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun LearningCitationChips(citations: List<HaloCitationDto>, onOpenCitation: (String) -> Unit) {
    if (citations.isEmpty()) return
    val strings = LocalSaltStrings.current
    Column {
        Text(strings.haloCitationsTitle, style = MaterialTheme.typography.labelMedium)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            citations.distinctBy { it.pageId }.forEach { citation ->
                SaltAssistChip(
                    onClick = { onOpenCitation(citation.pageId) },
                    label = { Text(citation.title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                )
            }
        }
    }
}

@Composable
fun RelatedSparksStrip(sparks: List<RelatedNoteSparkDto>, onOpenPage: (String) -> Unit) {
    val strings = LocalSaltStrings.current
    var expanded by remember { mutableStateOf(false) }
    SaltTonalSection(contentPadding = 10.dp, shape = MaterialTheme.shapes.medium) {
        Surface(
            onClick = { expanded = !expanded },
            modifier = Modifier.fillMaxWidth(),
            shape = MaterialTheme.shapes.small,
            color = SaltTheme.colors.haloEmeraldSoft,
        ) {
            Row(
                Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(strings.relatedSparksTitle, Modifier.weight(1f), style = MaterialTheme.typography.labelLarge)
                Icon(
                    if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                    if (expanded) strings.collapseDetails else strings.expandDetails,
                    Modifier.size(18.dp),
                )
            }
        }
        if (expanded) {
            if (sparks.isEmpty()) Text(strings.relatedSparksEmpty, style = MaterialTheme.typography.bodySmall)
            sparks.forEach { spark ->
                RelatedSparkChip(spark, onOpenPage)
            }
        }
    }
}

@Composable
internal fun RelatedSparkChip(spark: RelatedNoteSparkDto, onOpenPage: (String) -> Unit) {
    val strings = LocalSaltStrings.current
    SaltAssistChip(
        onClick = { onOpenPage(spark.pageId) },
        label = { Text(spark.title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        trailingIcon = {
            if (spark.dueCardCount > 0) {
                Surface(shape = MaterialTheme.shapes.small, color = SaltTheme.colors.haloEmeraldSoft,
                    border = BorderStroke(1.dp, SaltTheme.colors.hairlineDivider)) {
                    Text("${spark.dueCardCount} ${strings.todayPulseDue}",
                        Modifier.padding(horizontal = 6.dp, vertical = 2.dp), style = MaterialTheme.typography.labelSmall)
                }
            }
        },
    )
}
