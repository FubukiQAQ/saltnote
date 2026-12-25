package com.saltnote.ui.state

import androidx.compose.runtime.Immutable
import com.saltnote.bridge.DayPlanPreviewDto
import com.saltnote.bridge.ExamAttemptDto
import com.saltnote.bridge.ExamModeDto
import com.saltnote.bridge.FsrsCardStateDto
import com.saltnote.bridge.InboxItemViewDto
import com.saltnote.bridge.PageSummaryDto
import com.saltnote.bridge.PlannedTaskDto
import com.saltnote.bridge.PlannedTaskKindDto
import com.saltnote.bridge.PlannedTaskStatusDto
import com.saltnote.bridge.StudyGoalDto
import com.saltnote.ui.i18n.SaltStrings
import kotlin.math.ceil

sealed interface HomeNextAction {
    data class ResumeExam(
        val attempt: ExamAttemptDto,
        val title: String,
        val meta: String,
    ) : HomeNextAction

    data class PlannedTask(
        val task: PlannedTaskDto,
        val safeTitle: String,
        val meta: String,
        val isPrivate: Boolean,
    ) : HomeNextAction

    data class StartMicroReview(
        val dueCount: Int,
        val estimatedMinutes: Int?,
    ) : HomeNextAction

    data class ContinueNote(
        val page: PageSummaryDto,
        val displayTitle: String,
        val meta: String,
    ) : HomeNextAction

    data object CreateFirstNote : HomeNextAction
}

@Immutable
data class HomePlanSummary(
    val doneMinutes: Int,
    val totalBudgetMinutes: Int,
    val hasScheduledBudget: Boolean,
    val clampedProgress: Float,
    val daysRemainingMin: Long?,
    val pendingTasks: List<PlannedTaskDto>,
    val allDone: Boolean,
    val hasConflict: Boolean,
    val conflictTitle: String?,
)

sealed interface HomePlanState {
    data object Loading : HomePlanState
    data class Error(
        val message: String,
        val lastUpdatedUtc: Long?,
        val cachedSummary: HomePlanSummary?,
    ) : HomePlanState
    data object NoGoals : HomePlanState
    data class Active(val summary: HomePlanSummary) : HomePlanState
}

@Immutable
data class HomeUiState(
    val nextAction: HomeNextAction,
    val planState: HomePlanState,
    val recentNotes: List<PageSummaryDto>,
    val inboxPreview: List<InboxItemViewDto>,
    val unprocessedInboxCount: Int,
    val dueCount: Int,
)

fun deriveHomeUiState(
    unfinishedExamAttempts: List<ExamAttemptDto>,
    dayPreview: DayPlanPreviewDto?,
    activeGoals: List<StudyGoalDto>,
    conflictingGoals: List<StudyGoalDto>,
    isLoadingPlan: Boolean,
    planError: String?,
    planLastUpdatedUtc: Long?,
    goalSafeTitle: (String, String) -> String,
    isGoalPrivateOrUnknown: (String) -> Boolean,
    dueCards: List<FsrsCardStateDto>,
    microSessionBudgetSecs: Int,
    recentNotes: List<PageSummaryDto>,
    inboxItems: List<InboxItemViewDto>,
    strings: SaltStrings,
): HomeUiState {
    val p = strings.v10RcStrings.plan
    val e = strings.v10RcStrings.exam
    val v4 = strings.v4Strings

    val pendingTasks = dayPreview?.tasks.orEmpty().filter {
        it.status == PlannedTaskStatusDto.InProgress || it.status == PlannedTaskStatusDto.Pending
    }

    val summary: HomePlanSummary? = dayPreview?.let { preview ->
        val totalSecs = preview.totalBudgetSeconds.coerceAtLeast(0)
        val hasBudget = totalSecs > 0
        val progress = if (hasBudget) {
            (preview.completedSeconds.toFloat() / totalSecs.toFloat()).coerceIn(0f, 1f)
        } else {
            0f
        }
        val conflict = conflictingGoals.firstOrNull()
        HomePlanSummary(
            doneMinutes = (preview.completedSeconds / 60).coerceAtLeast(0),
            totalBudgetMinutes = totalSecs / 60,
            hasScheduledBudget = hasBudget,
            clampedProgress = progress,
            daysRemainingMin = preview.goalBudgetShares.mapNotNull { it.daysRemaining }.minOrNull(),
            pendingTasks = pendingTasks,
            allDone = activeGoals.isNotEmpty() && pendingTasks.isEmpty(),
            hasConflict = conflict != null,
            conflictTitle = conflict?.let { goalSafeTitle(it.goalId, p.hiddenStudyGoalLabel) },
        )
    }

    val planState: HomePlanState = when {
        isLoadingPlan && dayPreview == null && activeGoals.isEmpty() -> HomePlanState.Loading
        !planError.isNullOrBlank() -> HomePlanState.Error(
            message = planError,
            lastUpdatedUtc = planLastUpdatedUtc,
            cachedSummary = summary,
        )
        activeGoals.isEmpty() -> HomePlanState.NoGoals
        summary != null -> HomePlanState.Active(summary)
        isLoadingPlan -> HomePlanState.Loading
        else -> HomePlanState.Active(
            HomePlanSummary(
                doneMinutes = 0,
                totalBudgetMinutes = 0,
                hasScheduledBudget = false,
                clampedProgress = 0f,
                daysRemainingMin = null,
                pendingTasks = emptyList(),
                allDone = false,
                hasConflict = conflictingGoals.isNotEmpty(),
                conflictTitle = conflictingGoals.firstOrNull()?.let { goalSafeTitle(it.goalId, p.hiddenStudyGoalLabel) },
            ),
        )
    }

    val nextAction: HomeNextAction = run {
        val unfinished = unfinishedExamAttempts.firstOrNull()
        if (unfinished != null) {
            val modeLabel = when (unfinished.mode) {
                ExamModeDto.QuickQuiz -> e.modeQuickQuiz
                ExamModeDto.TimedMock -> e.modeTimedMock
                ExamModeDto.MistakeRetry -> e.modeMistakeRetry
                ExamModeDto.Custom -> e.modeCustomPaper
            }
            return@run HomeNextAction.ResumeExam(
                attempt = unfinished,
                title = p.resumeActiveExamAction,
                meta = "${e.examWorkspaceTitle} · $modeLabel",
            )
        }
        val firstTask = pendingTasks.firstOrNull()
        if (firstTask != null) {
            val masked = firstTask.isPrivate || firstTask.goalIds.any { isGoalPrivateOrUnknown(it) }
            val safeTitle = if (masked) p.privateGoalFoldedLabel else firstTask.title.ifBlank { p.todayPlanTitle }
            val kindText = when (firstTask.kind) {
                PlannedTaskKindDto.Reading -> p.taskKindReading
                PlannedTaskKindDto.DueReview -> p.taskKindDueReview
                PlannedTaskKindDto.ActiveRecall -> p.taskKindActiveRecall
                PlannedTaskKindDto.PinnedExam -> p.taskKindPinnedExam
                PlannedTaskKindDto.MistakeRetry -> p.taskKindMistakeRetry
            }
            val estMin = if (firstTask.estimatedSeconds > 0) {
                v4.reviewApproxMinFormat.replace("%d", ceil(firstTask.estimatedSeconds / 60.0).toInt().coerceAtLeast(1).toString())
            } else {
                null
            }
            val meta = listOfNotNull(kindText, estMin).joinToString(" · ")
            return@run HomeNextAction.PlannedTask(
                task = firstTask,
                safeTitle = safeTitle,
                meta = meta,
                isPrivate = masked,
            )
        }
        if (dueCards.isNotEmpty()) {
            val approxMin = (microSessionBudgetSecs / 60).takeIf { it > 0 }
            return@run HomeNextAction.StartMicroReview(
                dueCount = dueCards.size,
                estimatedMinutes = approxMin,
            )
        }
        val recent = recentNotes.firstOrNull()
        if (recent != null) {
            val isJournal = recent.meta.mode == "journal"
            val title = recent.meta.title.ifBlank { if (isJournal) strings.journalCanvas else strings.studyNote }
            val kind = if (isJournal) strings.filterJournal else strings.filterStudy
            return@run HomeNextAction.ContinueNote(
                page = recent,
                displayTitle = title,
                meta = kind,
            )
        }
        HomeNextAction.CreateFirstNote
    }

    val unprocessed = inboxItems.filter { it.state == "unprocessed" }
    return HomeUiState(
        nextAction = nextAction,
        planState = planState,
        recentNotes = recentNotes,
        inboxPreview = unprocessed.take(3),
        unprocessedInboxCount = unprocessed.size,
        dueCount = dueCards.size,
    )
}
