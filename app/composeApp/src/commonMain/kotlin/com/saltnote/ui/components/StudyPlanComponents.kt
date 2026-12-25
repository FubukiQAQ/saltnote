package com.saltnote.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Flag
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Quiz
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.ui.semantics.Role
import com.saltnote.ui.state.PendingAddScopeRequest
import com.saltnote.ui.state.mergeStudyGoalScopes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.saltnote.bridge.*
import com.saltnote.ui.i18n.LocalSaltStrings
import com.saltnote.ui.i18n.PlanStrings
import com.saltnote.ui.platform.currentDayWindow
import com.saltnote.ui.platform.currentTimeZoneId
import com.saltnote.ui.state.SaltAppState
import com.saltnote.ui.theme.SaltContours
import com.saltnote.ui.theme.SaltTheme
import com.saltnote.ui.theme.saltTabularNums

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DemoOnboardingCard(
    state: SaltAppState,
    modifier: Modifier = Modifier,
) {
    val p = LocalSaltStrings.current.v10RcStrings.plan
    val colors = SaltTheme.colors
    if (state.hasDemoVaultContent) {
        Surface(
            modifier = modifier.fillMaxWidth(),
            shape = SaltContours.Card,
            color = colors.surfaceSection,
            border = BorderStroke(1.dp, colors.energyCobalt.border),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Icon(Icons.Rounded.AutoAwesome, contentDescription = null, tint = colors.energyCobalt.core)
                Text(
                    text = p.onboardingDemoTitle,
                    style = MaterialTheme.typography.labelLarge,
                    modifier = Modifier.weight(1f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                TextButton(
                    onClick = state::deleteDemoVaultContent,
                    shape = SaltContours.Pill,
                ) {
                    Icon(Icons.Rounded.DeleteOutline, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.size(4.dp))
                    Text(p.deleteDemoVaultAction)
                }
            }
        }
        return
    }
    if (!state.showDemoOnboardingBanner || state.studyPlanState.goals.isNotEmpty() || state.pages.size > 2) {
        return
    }
    SaltTonalSection(modifier = modifier) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            SaltFacetIcon(
                icon = Icons.Rounded.AutoAwesome,
                energy = colors.energyCobalt,
                containerSize = 36.dp,
            )
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(p.onboardingDemoTitle, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Text(
                    p.onboardingDemoSubtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Button(
                onClick = state::loadDemoVaultExperience,
                shape = SaltContours.Pill,
            ) {
                Text(p.tryDemoVaultAction)
            }
            OutlinedButton(
                onClick = {
                    state.editingGoalDraft = null
                    state.showGoalEditorDialog = true
                },
                shape = SaltContours.Pill,
            ) {
                Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.size(4.dp))
                Text(p.createGoalAction)
            }
            TextButton(
                onClick = { state.showDemoOnboardingBanner = false },
                shape = SaltContours.Pill,
            ) {
                Text(p.skipOnboardingAction)
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TodayStudyPlanCard(
    state: SaltAppState,
    modifier: Modifier = Modifier,
) {
    val strings = LocalSaltStrings.current
    val p = strings.v10RcStrings.plan
    val e = strings.v10RcStrings.exam
    val colors = SaltTheme.colors
    val planState = state.studyPlanState
    val preview = planState.dayPreview
    val activeGoals = planState.activeGoals
    val conflicts = planState.conflictingGoals
    val unfinishedAttempt = state.unfinishedExamAttempts.firstOrNull()

    SaltTonalSection(modifier = modifier) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            SaltFacetIcon(
                icon = Icons.Rounded.Flag,
                energy = colors.energyCobalt,
                containerSize = 34.dp,
            )
            Column(Modifier.weight(1f)) {
                Text(p.todayPlanTitle, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Text(
                    p.todayPlanSubtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            IconButton(onClick = { planState.isPlanCollapsed = !planState.isPlanCollapsed }) {
                Icon(
                    imageVector = if (planState.isPlanCollapsed) Icons.Rounded.ExpandMore else Icons.Rounded.ExpandLess,
                    contentDescription = if (planState.isPlanCollapsed) p.expandPlanDesc else p.collapsePlanDesc,
                )
            }
        }

        AnimatedVisibility(visible = !planState.isPlanCollapsed) {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                // Multi-device conflict banner
                conflicts.firstOrNull()?.let { conflicted ->
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = SaltContours.Card,
                        color = colors.energyAmber.soft,
                        border = BorderStroke(1.dp, colors.energyAmber.border),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(Icons.Rounded.Warning, contentDescription = null, tint = colors.energyAmber.core)
                            Column(Modifier.weight(1f)) {
                                Text(p.goalConflictTitle, style = MaterialTheme.typography.labelLarge, color = colors.energyAmber.onSoft)
                                Text(
                                    planState.safeGoalTitle(conflicted.goalId, p.hiddenStudyGoalLabel),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = colors.energyAmber.onSoft,
                                )
                            }
                            FilledTonalButton(
                                onClick = { planState.conflictGoal = conflicted },
                                shape = SaltContours.Pill,
                            ) { Text(p.editGoalAction) }
                        }
                    }
                }

                // Priority CTA: Resume unfinished Salt Exam attempt before new tasks
                if (unfinishedAttempt != null) {
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = SaltContours.Card,
                        color = colors.energyCoral.soft,
                        border = BorderStroke(1.dp, colors.energyCoral.border),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Icon(Icons.Rounded.Quiz, contentDescription = null, tint = colors.energyCoral.core)
                            Column(Modifier.weight(1f)) {
                                Text(p.resumeActiveExamAction, style = MaterialTheme.typography.titleSmall, color = colors.energyCoral.onSoft)
                                Text(
                                    unfinishedAttempt.mode.name,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = colors.energyCoral.onSoft,
                                )
                            }
                            Button(
                                onClick = { state.openExamWorkspace(resumeAttemptId = unfinishedAttempt.attemptId) },
                                shape = SaltContours.Pill,
                            ) {
                                Text(e.resumeAttemptAction)
                            }
                        }
                    }
                }

                // Goal filter chips + New Goal
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    SaltFilterChip(
                        selected = planState.selectedGoalIds.isEmpty(),
                        onClick = { planState.selectGoalFilter(null) },
                        label = { Text(p.allGoalsChip) },
                    )
                    activeGoals.forEach { goal ->
                        val label = planState.safeGoalTitle(goal.goalId, p.hiddenStudyGoalLabel)
                        SaltFilterChip(
                            selected = goal.goalId in planState.selectedGoalIds,
                            onClick = { planState.selectGoalFilter(goal.goalId) },
                            label = { Text(label) },
                        )
                    }
                    OutlinedButton(
                        onClick = {
                            state.editingGoalDraft = null
                            state.showGoalEditorDialog = true
                        },
                        shape = SaltContours.Pill,
                    ) {
                        Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.size(4.dp))
                        Text(p.createGoalAction)
                    }
                    activeGoals.firstOrNull { planState.selectedGoalIds.isEmpty() || it.goalId in planState.selectedGoalIds }
                        ?.let { currentGoal ->
                            IconButton(
                                onClick = {
                                    state.editingGoalDraft = currentGoal
                                    state.showGoalEditorDialog = true
                                },
                            ) {
                                Icon(Icons.Rounded.Edit, contentDescription = p.editGoalAction, modifier = Modifier.size(18.dp))
                            }
                        }
                }

                if (activeGoals.isEmpty()) {
                    Text(
                        text = p.noActiveGoalHint,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Button(
                            onClick = {
                                state.editingGoalDraft = null
                                state.showGoalEditorDialog = true
                            },
                            shape = SaltContours.Pill,
                        ) { Text(p.createGoalAction) }
                        OutlinedButton(
                            onClick = { state.openExamWorkspace(ExamModeDto.QuickQuiz) },
                            shape = SaltContours.Pill,
                        ) { Text(e.startExamAction) }
                        OutlinedButton(
                            onClick = { state.openMistakesViewer() },
                            shape = SaltContours.Pill,
                        ) { Text("${e.mistakesBookTitle} (${state.mistakeState.openMistakeCount})") }
                    }
                } else if (preview != null) {
                    // Progress bar + Days-to-exam + Budget controls
                    val totalMin = (preview.totalBudgetSeconds / 60).coerceAtLeast(1)
                    val doneMin = preview.completedSeconds / 60
                    val progress = (preview.completedSeconds.toFloat() / preview.totalBudgetSeconds.coerceAtLeast(1).toFloat())
                        .coerceIn(0f, 1f)

                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(
                                "${p.progressLabel}: ${doneMin}m / ${totalMin}m",
                                style = MaterialTheme.typography.labelLarge.saltTabularNums(),
                            )
                            preview.goalBudgetShares.mapNotNull { it.daysRemaining }.minOrNull()?.let { days ->
                                val badge = if (days <= 0L) p.targetDatePassed else p.daysRemainingFormat.replace("%d", days.toString())
                                Text(
                                    badge,
                                    style = MaterialTheme.typography.labelMedium.saltTabularNums(),
                                    color = colors.energyCobalt.core,
                                    fontWeight = FontWeight.SemiBold,
                                )
                            }
                        }
                        LinearProgressIndicator(
                            progress = { progress },
                            modifier = Modifier.fillMaxWidth().height(8.dp),
                        )
                    }

                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        OutlinedButton(
                            onClick = { planState.adjustBudgetMinutes(((preview.totalBudgetSeconds / 60) - 15).coerceAtLeast(10)) },
                            shape = SaltContours.Pill,
                        ) { Text("-15m") }
                        OutlinedButton(
                            onClick = { planState.adjustBudgetMinutes(((preview.totalBudgetSeconds / 60) + 15).coerceAtMost(360)) },
                            shape = SaltContours.Pill,
                        ) { Text("+15m") }
                        OutlinedButton(
                            onClick = {
                                planState.loadWeekPreview()
                                state.showWeekPlanDialog = true
                            },
                            shape = SaltContours.Pill,
                        ) {
                            Icon(Icons.Rounded.CalendarMonth, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.size(4.dp))
                            Text(p.weekPreviewAction)
                        }
                        OutlinedButton(
                            onClick = { state.openExamWorkspace(ExamModeDto.QuickQuiz) },
                            shape = SaltContours.Pill,
                        ) {
                            Icon(Icons.Rounded.Quiz, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.size(4.dp))
                            Text(e.startExamAction)
                        }
                        OutlinedButton(
                            onClick = { state.openMistakesViewer() },
                            shape = SaltContours.Pill,
                        ) {
                            Text("${e.mistakesBookTitle} (${state.mistakeState.openMistakeCount})")
                        }
                    }

                    preview.backlogWarning?.takeIf { it.isNotBlank() }?.let { warning ->
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = SaltContours.Card,
                            color = colors.energyAmber.soft,
                        ) {
                            Text(
                                "${p.backlogWarningPrefix}$warning",
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.energyAmber.onSoft,
                                modifier = Modifier.padding(10.dp),
                            )
                        }
                    }

                    // Next Task Hero + Follow-up Tasks
                    val pendingTasks = preview.tasks.filter {
                        it.status == PlannedTaskStatusDto.Pending || it.status == PlannedTaskStatusDto.InProgress
                    }
                    val nextTask = pendingTasks.firstOrNull()
                    if (nextTask != null) {
                        val nextTaskMasked = nextTask.isPrivate ||
                            nextTask.goalIds.any { planState.isGoalPrivateOrUnknown(it) }
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = SaltContours.Card,
                            color = colors.surfaceSection,
                            border = BorderStroke(1.dp, colors.energyCobalt.border),
                        ) {
                            Column(
                                modifier = Modifier.fillMaxWidth().padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Text(
                                        taskKindLabel(nextTask.kind, p),
                                        style = MaterialTheme.typography.labelMedium,
                                        color = colors.energyCobalt.core,
                                        fontWeight = FontWeight.SemiBold,
                                    )
                                    if (nextTaskMasked) {
                                        Icon(Icons.Rounded.Lock, contentDescription = null, modifier = Modifier.size(14.dp))
                                    }
                                    Spacer(Modifier.weight(1f))
                                    Text(
                                        "~${(nextTask.estimatedSeconds / 60).coerceAtLeast(1)}m",
                                        style = MaterialTheme.typography.labelMedium.saltTabularNums(),
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                Text(
                                    if (nextTaskMasked) p.privateGoalFoldedLabel else nextTask.title,
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold,
                                )
                                if (nextTask.reason.isNotBlank() && !nextTaskMasked) {
                                    Text(
                                        nextTask.reason,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    Button(
                                        onClick = { state.executePlannedTask(nextTask) },
                                        shape = SaltContours.Pill,
                                    ) {
                                        Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                                        Spacer(Modifier.size(4.dp))
                                        Text(p.startTaskAction)
                                    }
                                    if (nextTask.kind == PlannedTaskKindDto.Reading) {
                                        FilledTonalButton(
                                            onClick = {
                                                planState.recordTaskOutcome(nextTask, PlanEventKindDto.ManualReadingConfirmed)
                                            },
                                            shape = SaltContours.Pill,
                                        ) {
                                            Icon(Icons.Rounded.CheckCircle, contentDescription = null, modifier = Modifier.size(16.dp))
                                            Spacer(Modifier.size(4.dp))
                                            Text(p.completeReadingAction)
                                        }
                                    }
                                    TextButton(
                                        onClick = {
                                            val tomorrow = currentDayWindow(dayOffset = 1).localDate
                                            planState.recordTaskOutcome(nextTask, PlanEventKindDto.Deferred, deferUntilDate = tomorrow)
                                        },
                                        shape = SaltContours.Pill,
                                    ) {
                                        Icon(Icons.Rounded.Schedule, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.size(4.dp))
                                        Text(p.deferTaskAction)
                                    }
                                    TextButton(
                                        onClick = { planState.recordTaskOutcome(nextTask, PlanEventKindDto.Skipped) },
                                        shape = SaltContours.Pill,
                                    ) {
                                        Icon(Icons.Rounded.SkipNext, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.size(4.dp))
                                        Text(p.skipTaskAction)
                                    }
                                }
                            }
                        }
                    }

                    // Remaining tasks list (compact)
                    val followUps = pendingTasks.drop(1)
                    if (followUps.isNotEmpty()) {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            followUps.take(4).forEach { task ->
                                Surface(
                                    modifier = Modifier.fillMaxWidth(),
                                    shape = SaltContours.Card,
                                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        Column(Modifier.weight(1f)) {
                                            val taskMasked = task.isPrivate ||
                                                task.goalIds.any { planState.isGoalPrivateOrUnknown(it) }
                                            Text(
                                                if (taskMasked) p.privateGoalFoldedLabel else task.title,
                                                style = MaterialTheme.typography.bodyMedium,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                            Text(
                                                "${taskKindLabel(task.kind, p)} · ~${(task.estimatedSeconds / 60).coerceAtLeast(1)}m",
                                                style = MaterialTheme.typography.labelSmall.saltTabularNums(),
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            )
                                        }
                                        TextButton(
                                            onClick = { state.executePlannedTask(task) },
                                            shape = SaltContours.Pill,
                                        ) { Text(p.startTaskAction) }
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

private fun taskKindLabel(kind: PlannedTaskKindDto, p: PlanStrings): String = when (kind) {
    PlannedTaskKindDto.DueReview -> p.taskKindDueReview
    PlannedTaskKindDto.MistakeRetry -> p.taskKindMistakeRetry
    PlannedTaskKindDto.ActiveRecall -> p.taskKindActiveRecall
    PlannedTaskKindDto.Reading -> p.taskKindReading
    PlannedTaskKindDto.PinnedExam -> p.taskKindPinnedExam
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun StudyGoalEditorDialog(
    state: SaltAppState,
    existing: StudyGoalDto?,
    onDismiss: () -> Unit,
    prefillTitle: String? = null,
    prefillScopes: List<StudyGoalScopeDto> = emptyList(),
) {
    val strings = LocalSaltStrings.current
    val p = strings.v10RcStrings.plan
    val today = remember { currentDayWindow().localDate }
    val defaultTarget = remember { currentDayWindow(dayOffset = 30).localDate }
    val baseScopes = remember(existing, prefillScopes) {
        existing?.scopes ?: prefillScopes
    }

    var title by remember(existing, prefillTitle) { mutableStateOf(existing?.title ?: prefillTitle.orEmpty()) }
    var targetDate by remember(existing) { mutableStateOf(existing?.targetDate ?: defaultTarget) }
    var dailyMinutesText by remember(existing) { mutableStateOf((existing?.dailyMinutes ?: 45).toString()) }
    var status by remember(existing) { mutableStateOf(existing?.status ?: StudyGoalStatusDto.Active) }
    var sourceQuery by remember(existing) { mutableStateOf("") }
    var selectedPageIds by remember(existing, prefillScopes) {
        mutableStateOf(
            if (existing != null || prefillScopes.isNotEmpty()) {
                baseScopes.filterIsInstance<StudyGoalScopeDto.Page>().map { it.pageId }.toSet()
            } else {
                state.activePage?.meta?.pageId?.let { setOf(it) } ?: emptySet()
            },
        )
    }
    var selectedMaterialIds by remember(existing, prefillScopes) {
        mutableStateOf(
            baseScopes.filterIsInstance<StudyGoalScopeDto.Material>().map { it.materialId }.toSet(),
        )
    }

    val preservedTagScopes = remember(baseScopes) {
        baseScopes.filterIsInstance<StudyGoalScopeDto.Tag>()
    }
    val preservedMaterialRanges = remember(baseScopes) {
        baseScopes.filterIsInstance<StudyGoalScopeDto.Material>().filter { it.ranges.isNotEmpty() }
    }
    val filteredPages = remember(state.pages.toList(), sourceQuery, selectedPageIds) {
        val q = sourceQuery.trim().lowercase()
        state.pages
            .filter { page ->
                q.isEmpty() ||
                    page.meta.title.lowercase().contains(q) ||
                    page.meta.tags.any { it.lowercase().contains(q) }
            }
            .sortedByDescending { it.meta.pageId in selectedPageIds }
    }
    val filteredMaterials = remember(state.allMaterials.toList(), sourceQuery, selectedMaterialIds) {
        val q = sourceQuery.trim().lowercase()
        state.allMaterials
            .filter { mat ->
                val displayName = mat.material.title.ifBlank { mat.material.fileName }
                q.isEmpty() || displayName.lowercase().contains(q) || mat.material.kind.lowercase().contains(q)
            }
            .sortedByDescending { it.material.materialId in selectedMaterialIds }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        shape = SaltContours.Dialog,
        title = { Text(if (existing == null) p.createGoalAction else p.editGoalAction) },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth().heightIn(max = 480.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it },
                    label = { Text(p.goalTitleLabel) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = targetDate,
                    onValueChange = { targetDate = it },
                    label = { Text(p.goalTargetDateLabel) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = dailyMinutesText,
                    onValueChange = { dailyMinutesText = it.filter { ch -> ch.isDigit() } },
                    label = { Text(p.goalDailyMinutesLabel) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(
                        StudyGoalStatusDto.Active to p.goalStatusActive,
                        StudyGoalStatusDto.Paused to p.goalStatusPaused,
                        StudyGoalStatusDto.Completed to p.goalStatusCompleted,
                        StudyGoalStatusDto.Archived to p.goalStatusArchived,
                    ).forEach { (st, label) ->
                        SaltFilterChip(selected = status == st, onClick = { status = st }, label = { Text(label) })
                    }
                }
                if (preservedTagScopes.isNotEmpty() || preservedMaterialRanges.isNotEmpty()) {
                    Text(p.preservedScopesLabel, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        preservedTagScopes.forEach { tagScope ->
                            Surface(
                                shape = SaltContours.Badge,
                                color = SaltTheme.colors.surfaceSubtle,
                                border = BorderStroke(1.dp, SaltTheme.colors.hairlineDivider),
                            ) {
                                Text(
                                    "#${tagScope.tag.trimStart('#')}",
                                    style = MaterialTheme.typography.labelSmall,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                )
                            }
                        }
                        preservedMaterialRanges.forEach { matScope ->
                            val matName = state.allMaterials.firstOrNull { it.material.materialId == matScope.materialId }
                                ?.material?.let { it.title.ifBlank { it.fileName } }
                                ?: matScope.materialId.take(8)
                            val rangeText = matScope.ranges.joinToString(",") { "${it.startPage + 1}-${it.endPage + 1}" }
                            Surface(
                                shape = SaltContours.Badge,
                                color = SaltTheme.colors.surfaceSubtle,
                                border = BorderStroke(1.dp, SaltTheme.colors.hairlineDivider),
                            ) {
                                Text(
                                    "$matName (p.$rangeText)",
                                    style = MaterialTheme.typography.labelSmall.saltTabularNums(),
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                )
                            }
                        }
                    }
                }
                Text(p.goalScopesLabel, style = MaterialTheme.typography.labelLarge)
                OutlinedTextField(
                    value = sourceQuery,
                    onValueChange = { sourceQuery = it },
                    placeholder = { Text(p.searchSourcesPlaceholder) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                filteredPages.forEach { page ->
                    val checked = page.meta.pageId in selectedPageIds
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                selectedPageIds = if (checked) {
                                    selectedPageIds - page.meta.pageId
                                } else {
                                    selectedPageIds + page.meta.pageId
                                }
                            },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(
                            checked = checked,
                            onCheckedChange = { isChecked ->
                                selectedPageIds = if (isChecked) {
                                    selectedPageIds + page.meta.pageId
                                } else {
                                    selectedPageIds - page.meta.pageId
                                }
                            },
                        )
                        Text(page.meta.title, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                        if (page.meta.isPrivate) {
                            Icon(Icons.Rounded.Lock, contentDescription = strings.privateLabel, modifier = Modifier.size(14.dp))
                        }
                    }
                }
                filteredMaterials.forEach { mat ->
                    val checked = mat.material.materialId in selectedMaterialIds
                    val kindBadge = mat.material.kind.uppercase().ifBlank { "FILE" }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                selectedMaterialIds = if (checked) {
                                    selectedMaterialIds - mat.material.materialId
                                } else {
                                    selectedMaterialIds + mat.material.materialId
                                }
                            },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(
                            checked = checked,
                            onCheckedChange = { isChecked ->
                                selectedMaterialIds = if (isChecked) {
                                    selectedMaterialIds + mat.material.materialId
                                } else {
                                    selectedMaterialIds - mat.material.materialId
                                }
                            },
                        )
                        Text(
                            "$kindBadge · ${mat.material.title.ifBlank { mat.material.fileName }}",
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(
                enabled = title.trim().isNotEmpty(),
                shape = SaltContours.Pill,
                onClick = {
                    val materialsById = state.allMaterials.associateBy { it.material.materialId }
                    val scopes = mergeStudyGoalScopes(
                        originalScopes = baseScopes,
                        selectedPageIds = selectedPageIds,
                        selectedMaterialIds = selectedMaterialIds,
                        availableMaterialsById = materialsById,
                    )
                    val draft = (existing ?: StudyGoalDto(title = title.trim(), startDate = today)).copy(
                        title = title.trim(),
                        status = status,
                        targetDate = targetDate.trim().takeIf { it.isNotEmpty() },
                        zoneId = existing?.zoneId?.ifBlank { currentTimeZoneId() } ?: currentTimeZoneId(),
                        dailyMinutes = dailyMinutesText.toIntOrNull()?.coerceIn(5, 480) ?: 45,
                        scopes = scopes,
                    )
                    state.studyPlanState.saveGoal(
                        goal = draft,
                        expectedRevision = existing?.revision,
                        successToast = p.goalSavedToast,
                        onSaved = { onDismiss() },
                    )
                },
            ) { Text(strings.save) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, shape = SaltContours.Pill) { Text(strings.cancel) }
        },
    )
}

@Composable
fun AddScopeToGoalDialog(
    state: SaltAppState,
    request: PendingAddScopeRequest,
    onDismiss: () -> Unit,
) {
    val strings = LocalSaltStrings.current
    val p = strings.v10RcStrings.plan
    val planState = state.studyPlanState
    val activeGoals = planState.activeGoals
    val otherGoals = remember(planState.goals) {
        planState.goals.filter { it.status != StudyGoalStatusDto.Active }
    }
    var showOtherGoals by remember { mutableStateOf(false) }
    val initialGoalId = remember(activeGoals, planState.selectedGoalIds) {
        planState.selectedGoalIds.firstOrNull { id -> activeGoals.any { it.goalId == id } }
            ?: activeGoals.firstOrNull()?.goalId
    }
    var chosenGoalId by remember(initialGoalId) { mutableStateOf(initialGoalId) }

    AlertDialog(
        onDismissRequest = onDismiss,
        shape = SaltContours.Dialog,
        title = { Text(p.chooseTargetGoalTitle) },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth().heightIn(max = 420.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (activeGoals.size == 1 && !showOtherGoals) {
                    val onlyGoal = activeGoals.single()
                    val safeName = planState.safeGoalTitle(onlyGoal.goalId, p.hiddenStudyGoalLabel)
                    Text(
                        text = p.confirmAddToGoalFormat.replace("%s", safeName),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                } else {
                    Column(
                        modifier = Modifier.fillMaxWidth().selectableGroup(),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        activeGoals.forEach { goal ->
                            val safeName = planState.safeGoalTitle(goal.goalId, p.hiddenStudyGoalLabel)
                            val isSelected = chosenGoalId == goal.goalId
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 48.dp)
                                    .selectable(
                                        selected = isSelected,
                                        role = Role.RadioButton,
                                        onClick = { chosenGoalId = goal.goalId },
                                    )
                                    .padding(horizontal = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                RadioButton(selected = isSelected, onClick = null)
                                Column(Modifier.weight(1f)) {
                                    Text(safeName, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(
                                        "${goal.dailyMinutes}m · ${p.goalStatusActive}",
                                        style = MaterialTheme.typography.labelSmall.saltTabularNums(),
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                    }
                }

                if (otherGoals.isNotEmpty()) {
                    TextButton(
                        onClick = { showOtherGoals = !showOtherGoals },
                        shape = SaltContours.Pill,
                    ) {
                        Icon(
                            imageVector = if (showOtherGoals) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(Modifier.size(4.dp))
                        Text("${p.otherGoalsSectionLabel} (${otherGoals.size})")
                    }
                    if (showOtherGoals) {
                        Column(
                            modifier = Modifier.fillMaxWidth().selectableGroup(),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            otherGoals.forEach { goal ->
                                val safeName = planState.safeGoalTitle(goal.goalId, p.hiddenStudyGoalLabel)
                                val isSelected = chosenGoalId == goal.goalId
                                val statusLabel = when (goal.status) {
                                    StudyGoalStatusDto.Active -> p.goalStatusActive
                                    StudyGoalStatusDto.Paused -> p.goalStatusPaused
                                    StudyGoalStatusDto.Completed -> p.goalStatusCompleted
                                    StudyGoalStatusDto.Archived -> p.goalStatusArchived
                                }
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .heightIn(min = 48.dp)
                                        .selectable(
                                            selected = isSelected,
                                            role = Role.RadioButton,
                                            onClick = { chosenGoalId = goal.goalId },
                                        )
                                        .padding(horizontal = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    RadioButton(selected = isSelected, onClick = null)
                                    Column(Modifier.weight(1f)) {
                                        Text(safeName, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        Text(
                                            "${goal.dailyMinutes}m · $statusLabel",
                                            style = MaterialTheme.typography.labelSmall.saltTabularNums(),
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                OutlinedButton(
                    onClick = {
                        onDismiss()
                        state.editingGoalDraft = null
                        state.prefillGoalDraft = request.defaultGoalTitle to listOf(request.scopeItem)
                        state.showGoalEditorDialog = true
                    },
                    shape = SaltContours.Pill,
                ) {
                    Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.size(4.dp))
                    Text(p.createGoalAction)
                }
            }
        },
        confirmButton = {
            Button(
                enabled = chosenGoalId != null,
                shape = SaltContours.Pill,
                onClick = {
                    val targetId = chosenGoalId ?: return@Button
                    planState.addScopeToGoal(
                        goalId = targetId,
                        scopeItem = request.scopeItem,
                        successToast = request.successToast,
                        onCompleted = onDismiss,
                    )
                },
            ) {
                Text(p.addToSelectedGoalAction)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, shape = SaltContours.Pill) { Text(strings.cancel) }
        },
    )
}

@Composable
fun GoalConflictResolutionDialog(
    state: SaltAppState,
    goal: StudyGoalDto,
    onDismiss: () -> Unit,
) {
    val p = LocalSaltStrings.current.v10RcStrings.plan
    val candidate = goal.conflictCandidates.firstOrNull()
    AlertDialog(
        onDismissRequest = onDismiss,
        shape = SaltContours.Dialog,
        title = { Text(p.goalConflictTitle) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(p.goalConflictSubtitle, style = MaterialTheme.typography.bodySmall)
                val safeCurrentTitle = state.studyPlanState.safeGoalTitle(goal.goalId, p.hiddenStudyGoalLabel)
                val hideTitles = state.studyPlanState.isGoalPrivateOrUnknown(goal.goalId)
                Surface(shape = SaltContours.Card, color = MaterialTheme.colorScheme.surfaceContainerLow, modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("${p.keepCurrentRevisionAction} (rev ${goal.revision})", style = MaterialTheme.typography.labelLarge)
                        Text("$safeCurrentTitle · ${goal.dailyMinutes}m · ${goal.status.name}", style = MaterialTheme.typography.bodySmall)
                    }
                }
                if (candidate != null) {
                    val candidateTitle = if (hideTitles) p.hiddenStudyGoalLabel else candidate.goal.title
                    Surface(shape = SaltContours.Card, color = MaterialTheme.colorScheme.surfaceContainerLow, modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text("${p.useOtherRevisionAction} (rev ${candidate.revision})", style = MaterialTheme.typography.labelLarge)
                            Text(
                                "$candidateTitle · ${candidate.goal.dailyMinutes}m · ${candidate.goal.status.name}",
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    state.studyPlanState.resolveConflict(goal, GoalConflictChoiceDto.KeepCurrent, p.goalSavedToast)
                },
                shape = SaltContours.Pill,
            ) { Text(p.keepCurrentRevisionAction) }
        },
        dismissButton = {
            if (candidate != null) {
                OutlinedButton(
                    onClick = {
                        state.studyPlanState.resolveConflict(
                            goal,
                            GoalConflictChoiceDto.UseCandidate(candidate.revision),
                            p.goalSavedToast,
                        )
                    },
                    shape = SaltContours.Pill,
                ) { Text(p.useOtherRevisionAction) }
            }
        },
    )
}

@Composable
fun WeekPlanPreviewDialog(
    state: SaltAppState,
    onDismiss: () -> Unit,
) {
    val strings = LocalSaltStrings.current
    val p = strings.v10RcStrings.plan
    val week = state.studyPlanState.weekPreview
    AlertDialog(
        onDismissRequest = onDismiss,
        shape = SaltContours.Dialog,
        title = { Text(p.weekPreviewTitle) },
        text = {
            Column(
                modifier = Modifier.widthIn(min = 300.dp).heightIn(max = 460.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (week == null || week.days.isEmpty()) {
                    Text(p.noActiveGoalHint, style = MaterialTheme.typography.bodyMedium)
                } else {
                    week.days.forEach { day ->
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = SaltContours.Card,
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                        ) {
                            Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                ) {
                                    Text(day.localDate, style = MaterialTheme.typography.labelLarge.saltTabularNums())
                                    Text(
                                        "${day.totalBudgetSeconds / 60}m · ${day.tasks.size} tasks",
                                        style = MaterialTheme.typography.labelSmall.saltTabularNums(),
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                day.tasks.take(3).forEach { task ->
                                    val taskMasked = task.isPrivate ||
                                        task.goalIds.any { state.studyPlanState.isGoalPrivateOrUnknown(it) }
                                    Text(
                                        "• ${taskKindLabel(task.kind, p)}: ${if (taskMasked) p.privateGoalFoldedLabel else task.title}",
                                        style = MaterialTheme.typography.bodySmall,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                if (day.deferredItems.isNotEmpty()) {
                                    Text(
                                        "${p.deferredItemsTitle}: ${day.deferredItems.sumOf { it.itemCount }}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = SaltTheme.colors.energyAmber.core,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss, shape = SaltContours.Pill) { Text(strings.close) }
        },
    )
}
