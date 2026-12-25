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

enum class GoalPrivacyStatus {
    Public,
    Private,
    Unknown,
}

data class SafeGoalSummary(
    val goalId: String,
    val status: StudyGoalStatusDto,
    val privacy: GoalPrivacyStatus,
    val publicTitle: String?,
    val dailyMinutes: Int,
    val targetDate: String?,
) {
    val isPrivateOrUnknown: Boolean
        get() = privacy != GoalPrivacyStatus.Public

    fun displayTitle(hiddenLabel: String): String =
        if (privacy == GoalPrivacyStatus.Public && !publicTitle.isNullOrBlank()) {
            publicTitle
        } else {
            hiddenLabel
        }
}

data class PendingAddScopeRequest(
    val scopeItem: StudyGoalScopeDto,
    val defaultGoalTitle: String,
    val successToast: String,
)

private fun PageSummaryDto.isMarkedPrivate(): Boolean =
    meta.isPrivate || meta.tags.any { it.trim().trimStart('#').equals("private", ignoreCase = true) }

/**
 * Authoritatively evaluates per-goal privacy independent of today's budget shares,
 * selected filter chips, inactive weekdays, or start dates. Fails closed (`Unknown`)
 * whenever required local metadata (`pages` or `materials`) is unavailable.
 */
fun resolveGoalSafeSummaries(
    goals: List<StudyGoalDto>,
    pages: List<PageSummaryDto>?,
    materials: List<MaterialItemViewDto>?,
    cards: List<ReviewCardViewDto>? = null,
    privateMaterialIds: Set<String> = emptySet(),
    failedMaterialIds: Set<String> = emptySet(),
    budgetShares: List<GoalBudgetShareDto> = emptyList(),
): Map<String, SafeGoalSummary> {
    val shareByGoalId = budgetShares.associateBy { it.goalId }
    val pageById = pages?.associateBy { it.meta.pageId }
    val materialById = materials?.associateBy { it.material.materialId }
    val privateMaterialIdsFromCards = if (pageById != null && cards != null) {
        cards.mapNotNull { card ->
            val mid = card.materialId ?: return@mapNotNull null
            if (pageById[card.pageId]?.isMarkedPrivate() == true) mid else null
        }.toSet()
    } else {
        emptySet()
    }
    val allPrivateMaterialIds = privateMaterialIds + privateMaterialIdsFromCards

    return goals.associate { goal ->
        val share = shareByGoalId[goal.goalId]
        val allScopes = goal.scopes + goal.conflictCandidates.flatMap { it.goal.scopes }
        val privacy = when {
            share?.isPrivate == true -> GoalPrivacyStatus.Private
            pages == null || materials == null -> GoalPrivacyStatus.Unknown
            else -> {
                var isPriv = false
                var hasUnknown = false
                for (scope in allScopes) {
                    when (scope) {
                        is StudyGoalScopeDto.Page -> {
                            val page = pageById?.get(scope.pageId)
                            if (page?.isMarkedPrivate() == true) {
                                isPriv = true
                                break
                            }
                        }
                        is StudyGoalScopeDto.Tag -> {
                            val norm = scope.tag.trim().trimStart('#').lowercase()
                            if (norm == "private" || pages.any { p ->
                                    p.isMarkedPrivate() && p.meta.tags.any {
                                        it.trim().trimStart('#').lowercase() == norm
                                    }
                                }
                            ) {
                                isPriv = true
                                break
                            }
                        }
                        is StudyGoalScopeDto.Material -> {
                            val mat = materialById?.get(scope.materialId)
                            val ownerPrivate = mat != null && (mat.pageIsPrivate || pageById?.get(mat.material.pageId)?.isMarkedPrivate() == true)
                            val cardPrivate = scope.materialId in allPrivateMaterialIds
                            if (ownerPrivate || cardPrivate) {
                                isPriv = true
                                break
                            }
                            if (scope.materialId in failedMaterialIds) {
                                hasUnknown = true
                            }
                        }
                    }
                }
                when {
                    isPriv -> GoalPrivacyStatus.Private
                    hasUnknown -> GoalPrivacyStatus.Unknown
                    else -> GoalPrivacyStatus.Public
                }
            }
        }
        goal.goalId to SafeGoalSummary(
            goalId = goal.goalId,
            status = goal.status,
            privacy = privacy,
            publicTitle = if (privacy == GoalPrivacyStatus.Public) goal.title else null,
            dailyMinutes = goal.dailyMinutes,
            targetDate = goal.targetDate,
        )
    }
}

/**
 * Merges edited page & material selections into [originalScopes] without dropping
 * `Tag` scopes, `Material.sourceHash`, or `Material.ranges`. When nothing in
 * [selectedPageIds] / [selectedMaterialIds] changes, the output equals [originalScopes]
 * item-for-item.
 */
fun mergeStudyGoalScopes(
    originalScopes: List<StudyGoalScopeDto>,
    selectedPageIds: Set<String>,
    selectedMaterialIds: Set<String>,
    availableMaterialsById: Map<String, MaterialItemViewDto> = emptyMap(),
): List<StudyGoalScopeDto> {
    val keptPageIds = mutableSetOf<String>()
    val keptMaterialIds = mutableSetOf<String>()
    val result = mutableListOf<StudyGoalScopeDto>()

    for (scope in originalScopes) {
        when (scope) {
            is StudyGoalScopeDto.Page -> {
                if (scope.pageId in selectedPageIds) {
                    result.add(scope)
                    keptPageIds.add(scope.pageId)
                }
            }
            is StudyGoalScopeDto.Material -> {
                if (scope.materialId in selectedMaterialIds) {
                    result.add(scope)
                    keptMaterialIds.add(scope.materialId)
                }
            }
            is StudyGoalScopeDto.Tag -> {
                result.add(scope)
            }
        }
    }

    for (pageId in selectedPageIds) {
        if (pageId !in keptPageIds) {
            result.add(StudyGoalScopeDto.Page(pageId))
        }
    }
    for (materialId in selectedMaterialIds) {
        if (materialId !in keptMaterialIds) {
            val mat = availableMaterialsById[materialId]
            result.add(
                StudyGoalScopeDto.Material(
                    materialId = materialId,
                    sourceHash = mat?.material?.assetHash.orEmpty(),
                ),
            )
        }
    }
    return result
}

class StudyPlanState internal constructor(
    private val scope: CoroutineScope,
    private var clientProvider: () -> SaltNoteClient,
    private val onNotify: (String) -> Unit,
    private val onVaultMutated: () -> Unit,
) {
    var goals by mutableStateOf<List<StudyGoalDto>>(emptyList())
        private set
    var goalSafeSummaries by mutableStateOf<Map<String, SafeGoalSummary>>(emptyMap())
        private set
    var lastUpdatedUtc by mutableStateOf<Long?>(null)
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
    private var refreshSeq: Long = 0L

    val activeGoals: List<StudyGoalDto>
        get() = goals.filter { it.status == StudyGoalStatusDto.Active }

    val conflictingGoals: List<StudyGoalDto>
        get() = goals.filter { it.conflictCandidates.isNotEmpty() }

    fun safeGoalSummary(goalId: String): SafeGoalSummary? = goalSafeSummaries[goalId]

    fun safeGoalTitle(goalId: String, hiddenLabel: String): String =
        goalSafeSummaries[goalId]?.displayTitle(hiddenLabel) ?: hiddenLabel

    fun isGoalPrivateOrUnknown(goalId: String): Boolean =
        goalSafeSummaries[goalId]?.isPrivateOrUnknown != false

    internal fun rebindClient(provider: () -> SaltNoteClient) {
        refreshSeq++
        clientProvider = provider
        goals = emptyList()
        goalSafeSummaries = emptyMap()
        lastUpdatedUtc = null
        selectedGoalIds = emptyList()
        dayPreview = null
        weekPreview = null
        budgetOverrideMinutes = null
        activeTaskInstance = null
        activeTaskStartedAtUtc = null
        conflictGoal = null
        isLoading = false
        errorMessage = null
    }

    private data class PlanRefreshPayload(
        val goals: List<StudyGoalDto>,
        val effectiveSelected: List<String>,
        val preview: DayPlanPreviewDto,
        val safeSummaries: Map<String, SafeGoalSummary>,
        val updatedAtUtc: Long,
    )

    fun refresh() {
        val client = clientProvider()
        val reqSeq = ++refreshSeq
        val requestedGoalIds = selectedGoalIds
        val requestedBudgetMinutes = budgetOverrideMinutes
        isLoading = true
        scope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    val loadedGoals = client.listStudyGoals()
                    val loadedPages = runCatching { client.listPages() }.getOrNull()
                    val loadedMaterials = runCatching { client.listAllMaterials() }.getOrNull()
                    val scopedMaterialIds = loadedGoals
                        .flatMap { it.scopes + it.conflictCandidates.flatMap { c -> c.goal.scopes } }
                        .filterIsInstance<StudyGoalScopeDto.Material>()
                        .map { it.materialId }
                        .distinct()
                    val privateMaterialIds = mutableSetOf<String>()
                    val failedMaterialIds = mutableSetOf<String>()
                    for (mid in scopedMaterialIds) {
                        val backlinks = runCatching {
                            client.listMaterialBacklinks(
                                ListMaterialBacklinksRequest(materialId = mid, includePrivate = true),
                            )
                        }
                        backlinks.onSuccess { res ->
                            if (res.items.any { it.isPrivateSource }) {
                                privateMaterialIds.add(mid)
                            }
                        }.onFailure {
                            failedMaterialIds.add(mid)
                        }
                    }
                    val activeIdSet = loadedGoals
                        .filter { it.status == StudyGoalStatusDto.Active }
                        .map { it.goalId }
                        .toSet()
                    val effectiveSelected = requestedGoalIds.filter { it in activeIdSet }
                    val window = currentDayWindow()
                    val preview = client.previewDayPlan(
                        goalIds = effectiveSelected,
                        dayWindow = window,
                        budgetSeconds = requestedBudgetMinutes?.let { it * 60 },
                    )
                    val summaries = resolveGoalSafeSummaries(
                        goals = loadedGoals,
                        pages = loadedPages,
                        materials = loadedMaterials,
                        privateMaterialIds = privateMaterialIds,
                        failedMaterialIds = failedMaterialIds,
                        budgetShares = preview.goalBudgetShares,
                    )
                    PlanRefreshPayload(
                        goals = loadedGoals,
                        effectiveSelected = effectiveSelected,
                        preview = preview,
                        safeSummaries = summaries,
                        updatedAtUtc = currentUtcMillis(),
                    )
                }
            }.onSuccess { payload ->
                if (client !== clientProvider() || reqSeq != refreshSeq) return@onSuccess
                goals = payload.goals
                selectedGoalIds = payload.effectiveSelected
                dayPreview = payload.preview
                goalSafeSummaries = payload.safeSummaries
                lastUpdatedUtc = payload.updatedAtUtc
                errorMessage = null
                isLoading = false
            }.onFailure { err ->
                if (client !== clientProvider() || reqSeq != refreshSeq) return@onFailure
                // Fail closed: mask goal titles when refresh fails so private goals cannot leak
                goalSafeSummaries = goals.associate { goal ->
                    goal.goalId to SafeGoalSummary(
                        goalId = goal.goalId,
                        status = goal.status,
                        privacy = GoalPrivacyStatus.Unknown,
                        publicTitle = null,
                        dailyMinutes = goal.dailyMinutes,
                        targetDate = goal.targetDate,
                    )
                }
                errorMessage = err.message?.takeIf { it.isNotBlank() }
                    ?: err::class.simpleName
                    ?: "Plan refresh failed"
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
                if (client !== clientProvider()) return@onSuccess
                weekPreview = week
                errorMessage = null
            }.onFailure { err ->
                if (client !== clientProvider()) return@onFailure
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
                if (client !== clientProvider()) return@onSuccess
                onNotify(successToast)
                onVaultMutated()
                refresh()
                onSaved(saved)
            }.onFailure { err ->
                if (client !== clientProvider()) return@onFailure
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
                if (client !== clientProvider()) return@onSuccess
                conflictGoal = null
                onNotify(successToast)
                onVaultMutated()
                refresh()
            }.onFailure { err ->
                if (client !== clientProvider()) return@onFailure
                errorMessage = err.message
                onNotify(err.message ?: "Conflict resolution failed")
            }
        }
    }

    fun addScopeToGoal(
        goalId: String,
        scopeItem: StudyGoalScopeDto,
        successToast: String,
        onCompleted: () -> Unit = {},
    ) {
        val existing = goals.firstOrNull { it.goalId == goalId } ?: return
        if (existing.scopes.contains(scopeItem)) {
            onNotify(successToast)
            onCompleted()
            return
        }
        saveGoal(
            goal = existing.copy(scopes = existing.scopes + scopeItem),
            expectedRevision = existing.revision,
            successToast = successToast,
            onSaved = { onCompleted() },
        )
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
                if (client !== clientProvider()) return@onSuccess
                activeTaskInstance = instance
                activeTaskStartedAtUtc = currentUtcMillis()
                refresh()
                onStarted(instance)
            }.onFailure { err ->
                if (client !== clientProvider()) return@onFailure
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
                if (client !== clientProvider()) return@onSuccess
                if (activeTaskInstance?.taskKey == task.taskKey) {
                    activeTaskInstance = null
                    activeTaskStartedAtUtc = null
                }
                onVaultMutated()
                refresh()
            }.onFailure { err ->
                if (client !== clientProvider()) return@onFailure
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
                if (client !== clientProvider()) return@onSuccess
                if (activeTaskInstance?.taskInstanceId == active.taskInstanceId) {
                    activeTaskInstance = null
                    activeTaskStartedAtUtc = null
                }
                onVaultMutated()
                refresh()
            }
        }
    }
}
