package com.saltnote.ui.state

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.saltnote.bridge.*
import com.saltnote.ui.platform.currentDayWindow
import com.saltnote.ui.platform.currentTimeZoneId
import com.saltnote.ui.platform.currentUtcMillis
import com.saltnote.ui.platform.weekDayWindows
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class StudyPlanState internal constructor(
    private val scope: CoroutineScope,
    private var clientProvider: () -> SaltNoteClient,
    private val onNotify: (String) -> Unit,
    private val onVaultMutated: () -> Unit,
) {
    var goals by mutableStateOf<List<StudyGoalDto>>(emptyList())
        private set
    var selectedGoalIds by mutableStateOf<List<String>>(emptyList())
        private set
    var dayPreview by mutableStateOf<DayPlanPreviewDto?>(null)
        private set
    var weekPreview by mutableStateOf<WeekPlanPreviewDto?>(null)
        private set
    var budgetOverrideMinutes by mutableStateOf<Int?>(null)
        private set
    var isPlanCollapsed by mutableStateOf(false)
    var activeTaskInstance by mutableStateOf<TaskInstanceDto?>(null)
        private set
    var activeTaskStartedAtUtc by mutableStateOf<Long?>(null)
        private set
    var conflictGoal by mutableStateOf<StudyGoalDto?>(null)
    var isLoading by mutableStateOf(false)
        private set
    var errorMessage by mutableStateOf<String?>(null)
        private set

    val activeGoals: List<StudyGoalDto>
        get() = goals.filter { it.status == StudyGoalStatusDto.Active }

    val conflictingGoals: List<StudyGoalDto>
        get() = goals.filter { it.conflictCandidates.isNotEmpty() }

    internal fun rebindClient(provider: () -> SaltNoteClient) {
        clientProvider = provider
        goals = emptyList()
        selectedGoalIds = emptyList()
        dayPreview = null
        weekPreview = null
        budgetOverrideMinutes = null
        activeTaskInstance = null
        activeTaskStartedAtUtc = null
        conflictGoal = null
        errorMessage = null
    }

    fun refresh() {
        val client = clientProvider()
        isLoading = true
        scope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    val loadedGoals = client.listStudyGoals()
                    val activeIdSet = loadedGoals
                        .filter { it.status == StudyGoalStatusDto.Active }
                        .map { it.goalId }
                        .toSet()
                    val effectiveSelected = selectedGoalIds.filter { it in activeIdSet }
                    val window = currentDayWindow()
                    val preview = client.previewDayPlan(
                        goalIds = effectiveSelected,
                        dayWindow = window,
                        budgetSeconds = budgetOverrideMinutes?.let { it * 60 },
                    )
                    Triple(loadedGoals, effectiveSelected, preview)
                }
            }.onSuccess { (loadedGoals, effectiveSelected, preview) ->
                goals = loadedGoals
                selectedGoalIds = effectiveSelected
                dayPreview = preview
                errorMessage = null
                isLoading = false
            }.onFailure { err ->
                errorMessage = err.message
                isLoading = false
            }
        }
    }

    fun selectGoalFilter(goalId: String?) {
        selectedGoalIds = if (goalId == null) emptyList() else listOf(goalId)
        refresh()
    }

    fun adjustBudgetMinutes(minutes: Int?) {
        budgetOverrideMinutes = minutes?.coerceIn(5, 480)
        refresh()
    }

    fun loadWeekPreview() {
        val client = clientProvider()
        scope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    client.previewWeekPlan(
                        goalIds = selectedGoalIds,
                        dayWindows = weekDayWindows(7),
                        budgetSeconds = budgetOverrideMinutes?.let { it * 60 },
                    )
                }
            }.onSuccess { week ->
                weekPreview = week
                errorMessage = null
            }.onFailure { err ->
                errorMessage = err.message
                onNotify(err.message ?: "Failed to load 7-day preview")
            }
        }
    }

    fun saveGoal(
        goal: StudyGoalDto,
        expectedRevision: Long? = null,
        successToast: String,
        onSaved: (StudyGoalDto) -> Unit = {},
    ) {
        val client = clientProvider()
        scope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    val normalized = goal.copy(
                        zoneId = goal.zoneId.ifBlank { currentTimeZoneId() },
                        startDate = goal.startDate.ifBlank { currentDayWindow().localDate },
                    )
                    val saved = client.saveStudyGoal(normalized, expectedRevision)
                    client.flushDeltas()
                    saved
                }
            }.onSuccess { saved ->
                onNotify(successToast)
                onVaultMutated()
                refresh()
                onSaved(saved)
            }.onFailure { err ->
                errorMessage = err.message
                onNotify(err.message ?: "Failed to save study goal")
            }
        }
    }

    fun resolveConflict(
        goal: StudyGoalDto,
        choice: GoalConflictChoiceDto,
        successToast: String,
    ) {
        val client = clientProvider()
        val expectedParents = (listOf(goal.revision) + goal.conflictCandidates.map { it.revision }).distinct()
        scope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    val resolved = client.resolveGoalConflict(goal.goalId, expectedParents, choice)
                    client.flushDeltas()
                    resolved
                }
            }.onSuccess {
                conflictGoal = null
                onNotify(successToast)
                onVaultMutated()
                refresh()
            }.onFailure { err ->
                errorMessage = err.message
                onNotify(err.message ?: "Conflict resolution failed")
            }
        }
    }

    fun addScopeToActiveOrNewGoal(
        scopeItem: StudyGoalScopeDto,
        defaultGoalTitle: String,
        successToast: String,
    ) {
        val existing = activeGoals.firstOrNull()
        if (existing != null) {
            if (existing.scopes.contains(scopeItem)) {
                onNotify(successToast)
                return
            }
            saveGoal(
                goal = existing.copy(scopes = existing.scopes + scopeItem),
                expectedRevision = existing.revision,
                successToast = successToast,
            )
        } else {
            val today = currentDayWindow()
            val target = currentDayWindow(dayOffset = 30)
            saveGoal(
                goal = StudyGoalDto(
                    title = defaultGoalTitle,
                    status = StudyGoalStatusDto.Active,
                    startDate = today.localDate,
                    targetDate = target.localDate,
                    zoneId = today.zoneId,
                    dailyMinutes = 45,
                    scopes = listOf(scopeItem),
                ),
                expectedRevision = null,
                successToast = successToast,
            )
        }
    }

    fun beginTask(
        task: PlannedTaskDto,
        onStarted: (TaskInstanceDto) -> Unit,
    ) {
        val preview = dayPreview ?: return
        val client = clientProvider()
        scope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    client.beginPlanTask(
                        BeginTaskRequestDto(
                            taskKey = task.taskKey,
                            planFingerprint = preview.planFingerprint,
                            goalIds = task.goalIds,
                            localDate = preview.localDate,
                            kind = task.kind,
                            scopeFingerprint = task.scopeFingerprint,
                            cardIds = task.cardIds,
                            mistakeIds = task.mistakeIds,
                        ),
                    )
                }
            }.onSuccess { instance ->
                activeTaskInstance = instance
                activeTaskStartedAtUtc = currentUtcMillis()
                refresh()
                onStarted(instance)
            }.onFailure { err ->
                errorMessage = err.message
                onNotify(err.message ?: "Unable to start task")
            }
        }
    }

    fun recordTaskOutcome(
        task: PlannedTaskDto,
        kind: PlanEventKindDto,
        deferUntilDate: String? = null,
        evidenceId: String? = null,
    ) {
        val preview = dayPreview ?: return
        val client = clientProvider()
        val nowMs = currentUtcMillis()
        val startedAt = activeTaskStartedAtUtc ?: (nowMs - (task.estimatedSeconds.coerceAtLeast(60) * 1000L))
        val durationSec = if (kind == PlanEventKindDto.Completed || kind == PlanEventKindDto.ManualReadingConfirmed) {
            ((nowMs - startedAt) / 1000L).toInt().coerceIn(30, task.estimatedSeconds.coerceAtLeast(60) * 2)
        } else {
            0
        }
        scope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    val instanceId = task.taskInstanceId ?: activeTaskInstance?.takeIf {
                        it.taskKey == task.taskKey
                    }?.taskInstanceId ?: client.beginPlanTask(
                        BeginTaskRequestDto(
                            taskKey = task.taskKey,
                            planFingerprint = preview.planFingerprint,
                            goalIds = task.goalIds,
                            localDate = preview.localDate,
                            kind = task.kind,
                            scopeFingerprint = task.scopeFingerprint,
                            cardIds = task.cardIds,
                            mistakeIds = task.mistakeIds,
                        ),
                    ).taskInstanceId

                    client.recordPlanEvent(
                        PlanEventDto(
                            taskInstanceId = instanceId,
                            taskKey = task.taskKey,
                            goalIds = task.goalIds,
                            kind = kind,
                            atUtc = nowMs,
                            localDate = preview.localDate,
                            durationSeconds = durationSec,
                            intervalStartUtc = if (durationSec > 0) startedAt else null,
                            intervalEndUtc = if (durationSec > 0) nowMs else null,
                            deferUntilDate = deferUntilDate,
                            evidenceId = evidenceId,
                            scopeFingerprint = task.scopeFingerprint,
                        ),
                    )
                    client.flushDeltas()
                }
            }.onSuccess {
                if (activeTaskInstance?.taskKey == task.taskKey) {
                    activeTaskInstance = null
                    activeTaskStartedAtUtc = null
                }
                onVaultMutated()
                refresh()
            }.onFailure { err ->
                errorMessage = err.message
                onNotify(err.message ?: "Failed to update task")
            }
        }
    }

    fun completeActiveTaskIfMatches(taskInstanceId: String?, evidenceId: String? = null) {
        val active = activeTaskInstance ?: return
        if (taskInstanceId != null && active.taskInstanceId != taskInstanceId) return
        val client = clientProvider()
        val nowMs = currentUtcMillis()
        val startedAt = activeTaskStartedAtUtc ?: (nowMs - 60_000L)
        val durationSec = ((nowMs - startedAt) / 1000L).toInt().coerceAtLeast(15)
        scope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    client.recordPlanEvent(
                        PlanEventDto(
                            taskInstanceId = active.taskInstanceId,
                            taskKey = active.taskKey,
                            goalIds = active.goalIds,
                            kind = PlanEventKindDto.Completed,
                            atUtc = nowMs,
                            localDate = active.localDate,
                            durationSeconds = durationSec,
                            intervalStartUtc = startedAt,
                            intervalEndUtc = nowMs,
                            evidenceId = evidenceId,
                        ),
                    )
                    client.flushDeltas()
                }
            }.onSuccess {
                activeTaskInstance = null
                activeTaskStartedAtUtc = null
                onVaultMutated()
                refresh()
            }
        }
    }
}
