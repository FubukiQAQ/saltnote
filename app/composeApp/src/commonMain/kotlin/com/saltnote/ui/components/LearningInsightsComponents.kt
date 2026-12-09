package com.saltnote.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.progressSemantics
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Insights
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.saltnote.bridge.HaloCitationDto
import com.saltnote.bridge.RelatedNoteSparkDto
import com.saltnote.ui.i18n.LocalSaltStrings
import com.saltnote.ui.state.SaltAppState
import com.saltnote.ui.state.WeaknessBriefingState
import com.saltnote.ui.theme.SaltContours
import com.saltnote.ui.theme.SaltEnergyPair
import com.saltnote.ui.theme.SaltTheme
import com.saltnote.ui.theme.saltTabularNums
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
    val colors = SaltTheme.colors
    val insights = state.learningInsights ?: return
    var expanded by remember(compactMode) { mutableStateOf(!compactMode) }
    SaltTonalSection(contentPadding = if (compactMode) 14.dp else 18.dp) {
        SaltSectionHeader(
            icon = Icons.Rounded.Insights,
            title = strings.masteryRadarTitle,
            energy = colors.energyEmerald,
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
            Row(
                Modifier.fillMaxWidth().height(IntrinsicSize.Min),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                MasteryMetric(
                    label = strings.masteryAvgRetention,
                    value = "${(insights.avgRetrievability * 100).roundToInt()}%",
                    energy = colors.energyEmerald,
                    modifier = Modifier.weight(1f).fillMaxHeight(),
                    retention = insights.avgRetrievability.toFloat(),
                )
                MasteryMetric(
                    label = strings.masteryReviewed7d,
                    value = insights.reviewedLast7d.toString(),
                    energy = colors.energyCobalt,
                    modifier = Modifier.weight(1f).fillMaxHeight(),
                )
            }
            Row(
                Modifier.fillMaxWidth().height(IntrinsicSize.Min),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                MasteryMetric(
                    label = strings.masteryCriticalCount,
                    value = insights.criticalRescueCount.toString(),
                    energy = if (insights.criticalRescueCount > 0) colors.energyCoral else colors.energyMineral,
                    modifier = Modifier.weight(1f).fillMaxHeight(),
                )
                MasteryMetric(
                    label = strings.masteryLeechCount,
                    value = insights.leechCount.toString(),
                    energy = if (insights.leechCount > 0) colors.energyAmber else colors.energyMineral,
                    modifier = Modifier.weight(1f).fillMaxHeight(),
                )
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
                val retention = topic.avgRetrievability.toFloat()
                val energy = when {
                    retention >= 0.75f -> colors.energyEmerald
                    retention >= 0.45f -> colors.energyAmber
                    else -> colors.energyCoral
                }
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium,
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(
                            "${(topic.avgRetrievability * 100).roundToInt()}%",
                            style = MaterialTheme.typography.labelMedium.saltTabularNums(),
                            color = energy.onSoft,
                        )
                    }
                    RetentionBar(retention, energy)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        SaltAssistChip(
                            onClick = {
                                onStartFocusedReview(topic.pageId, topic.key.takeIf { topic.isTag }, label)
                            },
                            label = { Text(strings.startFocusedReview) },
                            energy = colors.energyEmerald,
                        )
                        SaltAssistChip(
                            onClick = { onOpenBriefing(scopeType, scopeKey, "${strings.weaknessBriefingTitle} · $label") },
                            label = { Text(strings.openWeaknessBriefing) },
                            energy = colors.energyCobalt,
                        )
                    }
                }
            }
            FilledTonalButton(
                onClick = { onOpenBriefing("global", "", strings.weaknessBriefingTitle) },
                shape = SaltContours.Pill,
                colors = ButtonDefaults.filledTonalButtonColors(
                    containerColor = colors.energyEmerald.soft,
                    contentColor = colors.energyEmerald.onSoft,
                ),
            ) {
                Text(strings.weaknessBriefingTitle)
            }
        }
    }
}

@Composable
private fun MasteryMetric(
    label: String,
    value: String,
    energy: SaltEnergyPair,
    modifier: Modifier = Modifier,
    retention: Float? = null,
) {
    Surface(
        modifier = modifier,
        shape = SaltContours.Card,
        color = energy.soft,
        contentColor = energy.onSoft,
        border = BorderStroke(1.dp, energy.border),
    ) {
        Column(
            Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            Text(value, style = MaterialTheme.typography.titleLarge.saltTabularNums())
            Text(label, style = MaterialTheme.typography.labelSmall)
            if (retention != null) RetentionBar(retention, energy)
        }
    }
}

@Composable
private fun RetentionBar(retention: Float, energy: SaltEnergyPair) {
    Box(
        Modifier.fillMaxWidth().height(3.dp).background(energy.border, SaltContours.Pill),
    ) {
        if (retention > 0f) {
            Box(
                Modifier
                    .fillMaxWidth(retention.coerceAtMost(1f))
                    .fillMaxHeight()
                    .background(
                        Brush.horizontalGradient(listOf(energy.core, lerp(energy.core, energy.intersection, 0.35f))),
                        SaltContours.Pill,
                    ),
            )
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
    val colors = SaltTheme.colors
    val energy = colors.energyEmerald
    val isBusy = briefing.isStreaming || briefing.isSaving
    AlertDialog(
        onDismissRequest = onCloseAndCancel,
        shape = SaltContours.Dialog,
        containerColor = colors.floatingChromeBg,
        title = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                SaltFacetIcon(Icons.Rounded.Insights, energy)
                Text(briefing.title)
            }
        },
        text = {
            SaltEnergySurface(
                energy = energy,
                isEnergized = isBusy,
                isHighlighted = !isBusy && briefing.errorMessage == null,
                shape = SaltContours.Card,
                containerColor = colors.surfaceSection,
                showTopAura = true,
            ) {
                Column(
                    Modifier.fillMaxWidth().heightIn(max = 430.dp).verticalScroll(rememberScrollState()).padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    if (isBusy) {
                        SaltEnergyProgressBar(modifier = Modifier.progressSemantics(), energy = energy)
                    }
                    briefing.errorMessage?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                    if (briefing.markdown.isNotBlank()) MarkdownContent(briefing.markdown)
                    LearningCitationChips(briefing.citations, onOpenCitation)
                    if (briefing.savedDocId != null) {
                        Text(strings.savedAsSubDocumentToast, style = MaterialTheme.typography.labelMedium)
                    }
                }
            }
        },
        confirmButton = {
            if (!briefing.isStreaming && briefing.errorMessage == null && briefing.markdown.isNotBlank() &&
                briefing.savedDocId == null
            ) {
                FilledTonalButton(
                    onClick = onSaveAsSubDoc,
                    enabled = !briefing.isSaving,
                    shape = SaltContours.Pill,
                    colors = ButtonDefaults.filledTonalButtonColors(containerColor = energy.soft, contentColor = energy.onSoft),
                ) {
                    Text(strings.saveAsSubDocument)
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onCloseAndCancel, shape = SaltContours.Pill) {
                Text(if (briefing.isStreaming) strings.cancel else strings.close)
            }
        },
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun LearningCitationChips(citations: List<HaloCitationDto>, onOpenCitation: (String) -> Unit) {
    if (citations.isEmpty()) return
    val strings = LocalSaltStrings.current
    val colors = SaltTheme.colors
    Column {
        Text(strings.haloCitationsTitle, style = MaterialTheme.typography.labelMedium)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            citations.distinctBy { it.pageId }.forEach { citation ->
                SaltAssistChip(
                    onClick = { onOpenCitation(citation.pageId) },
                    label = { Text(citation.title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    energy = colors.energyCobalt,
                )
            }
        }
    }
}

@Composable
fun RelatedSparksStrip(sparks: List<RelatedNoteSparkDto>, onOpenPage: (String) -> Unit) {
    val strings = LocalSaltStrings.current
    val colors = SaltTheme.colors
    val energy = colors.energyAmber
    var expanded by remember { mutableStateOf(false) }
    SaltTonalSection(contentPadding = 10.dp, shape = SaltContours.Card) {
        Surface(
            onClick = { expanded = !expanded },
            modifier = Modifier.fillMaxWidth(),
            shape = SaltContours.Chip,
            color = colors.surfaceSubtle,
        ) {
            Row(
                Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                SaltFacetIcon(Icons.Rounded.AutoAwesome, energy, containerSize = 26.dp, iconSize = 14.dp)
                Text(strings.relatedSparksTitle, Modifier.weight(1f), style = MaterialTheme.typography.labelLarge)
                Icon(
                    if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                    if (expanded) strings.collapseDetails else strings.expandDetails,
                    Modifier.size(18.dp),
                )
            }
        }
        AnimatedVisibility(visible = expanded) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                if (sparks.isEmpty()) Text(strings.relatedSparksEmpty, style = MaterialTheme.typography.bodySmall)
                sparks.forEach { spark ->
                    RelatedSparkChip(spark, onOpenPage)
                }
            }
        }
    }
}

@Composable
internal fun RelatedSparkChip(spark: RelatedNoteSparkDto, onOpenPage: (String) -> Unit) {
    val strings = LocalSaltStrings.current
    val energy = SaltTheme.colors.energyEmerald
    SaltAssistChip(
        onClick = { onOpenPage(spark.pageId) },
        label = { Text(spark.title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        trailingIcon = {
            if (spark.dueCardCount > 0) {
                Surface(shape = SaltContours.Pill, color = energy.soft, contentColor = energy.onSoft) {
                    Text(
                        "${spark.dueCardCount} ${strings.todayPulseDue}",
                        Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                        style = MaterialTheme.typography.labelSmall.saltTabularNums(),
                    )
                }
            }
        },
    )
}
