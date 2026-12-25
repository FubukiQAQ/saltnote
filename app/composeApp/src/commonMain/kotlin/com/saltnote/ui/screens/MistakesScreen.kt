package com.saltnote.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Archive
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.saltnote.bridge.*
import com.saltnote.ui.components.SaltFilterChip
import com.saltnote.ui.components.SaltHairlineDivider
import com.saltnote.ui.i18n.ExamStrings
import com.saltnote.ui.i18n.LocalSaltStrings
import com.saltnote.ui.platform.currentDayWindow
import com.saltnote.ui.state.NavTab
import com.saltnote.ui.state.SaltAppState
import com.saltnote.ui.theme.SaltContours
import com.saltnote.ui.theme.SaltTheme
import com.saltnote.ui.theme.saltTabularNums

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun MistakesDialog(
    state: SaltAppState,
    onDismiss: () -> Unit,
) {
    val strings = LocalSaltStrings.current
    val e = strings.v10RcStrings.exam
    val mState = state.mistakeState
    val colors = SaltTheme.colors

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(
            modifier = Modifier.fillMaxSize().padding(16.dp),
            shape = SaltContours.Dialog,
            color = MaterialTheme.colorScheme.background,
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                TopAppBar(
                    title = { Text("${e.mistakesBookTitle} (${mState.mistakes.size})") },
                    navigationIcon = {
                        IconButton(onClick = onDismiss) {
                            Icon(Icons.Rounded.Close, contentDescription = strings.close)
                        }
                    },
                    actions = {
                        val targetIds = mState.selectedMistakeIds.toList().ifEmpty {
                            mState.mistakes
                                .filter { it.stage == MistakeStageDto.PendingRetry || it.stage == MistakeStageDto.Consolidating }
                                .take(10)
                                .map { it.mistakeId }
                        }
                        Button(
                            enabled = targetIds.isNotEmpty(),
                            onClick = {
                                onDismiss()
                                state.openExamWorkspace(
                                    mode = ExamModeDto.MistakeRetry,
                                    retryMistakeIds = targetIds,
                                )
                            },
                            shape = SaltContours.Control,
                        ) {
                            Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.size(4.dp))
                            Text(e.startMistakeRetryAction)
                        }
                    },
                )
                SaltHairlineDivider()

                // Filter bar
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    SaltFilterChip(
                        selected = mState.filterStage == null,
                        onClick = { mState.updateFilters(stage = null) },
                        label = { Text(strings.filterAll) },
                    )
                    listOf(
                        MistakeStageDto.PendingRetry to e.stagePendingRetry,
                        MistakeStageDto.Consolidating to e.stageConsolidating,
                        MistakeStageDto.Mastered to e.stageMastered,
                        MistakeStageDto.Archived to e.stageArchived,
                    ).forEach { (st, label) ->
                        SaltFilterChip(
                            selected = mState.filterStage == st,
                            onClick = { mState.updateFilters(stage = if (mState.filterStage == st) null else st) },
                            label = { Text(label) },
                        )
                    }
                    SaltFilterChip(
                        selected = mState.dueOnly,
                        onClick = { mState.updateFilters(dueOnly = !mState.dueOnly) },
                        label = { Text(e.dueOnlyFilter) },
                    )
                    SaltFilterChip(
                        selected = mState.includePrivate,
                        onClick = { mState.updateFilters(includePrivate = !mState.includePrivate) },
                        label = { Text(e.includePrivateFilter) },
                    )
                    mState.filterMaterialId?.let { matId ->
                        val matTitle = state.allMaterials
                            .firstOrNull { it.material.materialId == matId }
                            ?.material?.let { it.title.ifBlank { it.fileName } }
                            ?: matId
                        SaltFilterChip(
                            selected = true,
                            onClick = { mState.updateFilters(materialId = null) },
                            label = { Text(matTitle, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            trailingIcon = {
                                Icon(Icons.Rounded.Close, contentDescription = strings.clearFocusAction, modifier = Modifier.size(16.dp))
                            },
                        )
                    }
                }

                if (mState.mistakes.isEmpty()) {
                    Column(
                        modifier = Modifier.fillMaxSize().padding(32.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                    ) {
                        Text(e.mistakesEmptyHint, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier.weight(1f).fillMaxWidth().padding(horizontal = 16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        items(mState.mistakes, key = { it.mistakeId }) { item ->
                            val selected = item.mistakeId in mState.selectedMistakeIds
                            val stageColor = when (item.stage) {
                                MistakeStageDto.PendingRetry -> colors.energyCoral
                                MistakeStageDto.Consolidating -> colors.energyAmber
                                MistakeStageDto.Mastered -> colors.energyEmerald
                                MistakeStageDto.Archived -> colors.energyMineral
                            }
                            Surface(
                                modifier = Modifier.fillMaxWidth(),
                                shape = SaltContours.Block,
                                color = colors.card,
                                border = BorderStroke(1.dp, colors.divider),
                            ) {
                                Column(
                                    modifier = Modifier.fillMaxWidth().padding(12.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        Checkbox(
                                            checked = selected,
                                            onCheckedChange = { mState.toggleSelection(item.mistakeId) },
                                        )
                                        Icon(
                                            imageVector = if (item.stage == MistakeStageDto.Mastered) {
                                                Icons.Rounded.CheckCircle
                                            } else {
                                                Icons.Rounded.ErrorOutline
                                            },
                                            contentDescription = null,
                                            tint = stageColor.core,
                                            modifier = Modifier.size(18.dp),
                                        )
                                        Text(
                                            text = "${mistakeStageLabel(item.stage, e)} (${item.consecutiveIndependentPasses}/2)",
                                            style = MaterialTheme.typography.labelLarge.saltTabularNums(),
                                            color = stageColor.core,
                                            fontWeight = FontWeight.SemiBold,
                                        )
                                        if (item.isPrivate) {
                                            Icon(Icons.Rounded.Lock, contentDescription = null, modifier = Modifier.size(14.dp))
                                        }
                                        Spacer(Modifier.weight(1f))
                                        Text(
                                            text = mistakeReasonLabel(item.reason, item.customReason, e),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                    Text(
                                        text = item.promptPreview,
                                        style = SaltTheme.textStyles.activeReading(SaltTheme.readingFace),
                                        maxLines = 3,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    item.nextRetryDate?.let { due ->
                                        Text(
                                            text = "Next retry: $due · Repeats: ${item.repeatErrorCount}",
                                            style = MaterialTheme.typography.labelSmall.saltTabularNums(),
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                    FlowRow(
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        verticalArrangement = Arrangement.spacedBy(6.dp),
                                    ) {
                                        OutlinedButton(
                                            onClick = {
                                                onDismiss()
                                                state.openExamWorkspace(
                                                    mode = ExamModeDto.MistakeRetry,
                                                    retryMistakeIds = listOf(item.mistakeId),
                                                )
                                            },
                                            shape = SaltContours.Control,
                                            modifier = Modifier.heightIn(min = 36.dp),
                                        ) { Text(e.startMistakeRetryAction) }
                                        TextButton(
                                            onClick = {
                                                val nextDate = currentDayWindow(dayOffset = 3).localDate
                                                mState.recordAction(item, MistakeEventKindDto.Deferred, nextRetryDate = nextDate)
                                            },
                                            shape = SaltContours.Control,
                                        ) {
                                            Icon(Icons.Rounded.Schedule, contentDescription = null, modifier = Modifier.size(16.dp))
                                            Spacer(Modifier.size(4.dp))
                                            Text(e.deferMistakeAction)
                                        }
                                        if (item.stage == MistakeStageDto.Archived || item.stage == MistakeStageDto.Mastered) {
                                            TextButton(
                                                onClick = { mState.recordAction(item, MistakeEventKindDto.Restarted) },
                                                shape = SaltContours.Control,
                                            ) {
                                                Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                                                Spacer(Modifier.size(4.dp))
                                                Text(e.restartMistakeAction)
                                            }
                                        } else {
                                            TextButton(
                                                onClick = { mState.recordAction(item, MistakeEventKindDto.Archived) },
                                                shape = SaltContours.Control,
                                            ) {
                                                Icon(Icons.Rounded.Archive, contentDescription = null, modifier = Modifier.size(16.dp))
                                                Spacer(Modifier.size(4.dp))
                                                Text(e.archiveMistakeAction)
                                            }
                                        }
                                        TextButton(
                                            onClick = {
                                                onDismiss()
                                                state.selectedTab = NavTab.Notes
                                                state.openPage(item.pageId)
                                            },
                                            shape = SaltContours.Control,
                                        ) {
                                            Icon(Icons.AutoMirrored.Rounded.OpenInNew, contentDescription = null, modifier = Modifier.size(16.dp))
                                            Spacer(Modifier.size(4.dp))
                                            Text(e.openSourceAction)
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

internal fun mistakeStageLabel(stage: MistakeStageDto, e: ExamStrings): String = when (stage) {
    MistakeStageDto.PendingRetry -> e.stagePendingRetry
    MistakeStageDto.Consolidating -> e.stageConsolidating
    MistakeStageDto.Mastered -> e.stageMastered
    MistakeStageDto.Archived -> e.stageArchived
}

internal fun mistakeReasonLabel(reason: MistakeReasonDto, custom: String?, e: ExamStrings): String = when (reason) {
    MistakeReasonDto.ConceptUnclear -> e.reasonConceptUnclear
    MistakeReasonDto.MissingSteps -> e.reasonMissingSteps
    MistakeReasonDto.MisreadPrompt -> e.reasonMisreadPrompt
    MistakeReasonDto.CalculationError -> e.reasonCalculationError
    MistakeReasonDto.Custom -> custom?.takeIf { it.isNotBlank() } ?: e.reasonCustom
}
