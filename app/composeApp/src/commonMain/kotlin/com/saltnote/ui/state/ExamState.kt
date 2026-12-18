package com.saltnote.ui.state

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import com.saltnote.bridge.*
import com.saltnote.ui.components.StudyInkTool
import com.saltnote.ui.platform.currentDayWindow
import com.saltnote.ui.platform.currentUtcMillis
import com.saltnote.ui.platform.monotonicMillis
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.math.hypot

internal const val EXAM_INK_CANVAS_WIDTH = 1200f
internal const val EXAM_INK_CANVAS_HEIGHT = 760f

enum class ExamWorkspaceStep { Setup, Answering, Review }

class ExamState internal constructor(
    private val client: SaltNoteClient,
    val destinationPageId: String,
    initialMode: ExamModeDto = ExamModeDto.QuickQuiz,
    val goalIds: List<String> = emptyList(),
    val taskInstanceId: String? = null,
    initialScopes: List<StudyGoalScopeDto> = emptyList(),
    private val onCommitted: (ExamCommitResultDto) -> Unit = {},
    private val onNotify: (String) -> Unit = {},
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val writeMutex = Mutex()
    private var timerJob: Job? = null
    private var textAutosaveJob: Job? = null
    private var lastTickMonoMs: Long = 0L
    private var announcedMilestones = mutableSetOf<Int>()
    private var editSeq = 0L

    private sealed interface InkAction {
        data class Added(val strokes: List<PdfInkStrokeDto>) : InkAction
        data class Erased(val strokes: List<PdfInkStrokeDto>) : InkAction
    }

    private val undoByItem = mutableMapOf<String, MutableList<InkAction>>()
    private val redoByItem = mutableMapOf<String, MutableList<InkAction>>()

    var step by mutableStateOf(ExamWorkspaceStep.Setup)
        private set

    /** True while in closed-book answering phase: blocks command palette & jump shortcuts. */
    val isClosedBookActive: Boolean
        get() = step == ExamWorkspaceStep.Answering && answeringView?.attempt?.phase == ExamPhaseDto.Answering

    // Setup state
    var setupMode by mutableStateOf(initialMode)
    var setupTitle by mutableStateOf("Quick Quiz")
    var setupItemCount by mutableStateOf(5)
    var setupTimeLimitMinutes by mutableStateOf(if (initialMode == ExamModeDto.TimedMock) 30 else 0)
    var setupScopes by mutableStateOf(initialScopes)
    var reusablePapers by mutableStateOf<List<ExamPaperDto>>(emptyList())
        private set
    var activeAttempts by mutableStateOf<List<ExamAttemptDto>>(emptyList())
        private set
    var builtPaper by mutableStateOf<ExamPaperBuildResultDto?>(null)
        private set

    // Answering state (Closed-book — contains NO ExamKey!)
    var answeringView by mutableStateOf<ExamAnsweringViewDto?>(null)
        private set
    var activeItemIndex by mutableStateOf(0)
        private set
    var draftText by mutableStateOf("")
        private set
    var currentStrokes by mutableStateOf<List<PdfInkStrokeDto>>(emptyList())
        private set
    var remainingMs by mutableStateOf<Long?>(null)
        private set
    var timerAnnouncement by mutableStateOf<String?>(null)
        private set
    var showSubmitConfirm by mutableStateOf(false)
    internal var inkTool by mutableStateOf(StudyInkTool.Pen)
    var inkColor by mutableStateOf(0xFF1F2937L)
    var inkWidth by mutableStateOf(3.5f)
    var isInking by mutableStateOf(false)

    // Review state (loaded ONLY after submit)
    var reviewView by mutableStateOf<ExamReviewViewDto?>(null)
        private set
    var commitResult by mutableStateOf<ExamCommitResultDto?>(null)
        private set
    var pendingIndexRefresh by mutableStateOf(false)
        private set

    // AI preview / execution state
    var aiPreview by mutableStateOf<ExamAiPreviewDto?>(null)
        private set
    var aiRequestId by mutableStateOf<String?>(null)
        private set
    var aiBusy by mutableStateOf(false)
        private set
    var aiItemErrors by mutableStateOf<List<ExamAiItemErrorDto>>(emptyList())
        private set
    var aiSuggestionsByItem by mutableStateOf<Map<String, ExamAiGradeSuggestionDto>>(emptyMap())
        private set

    var busy by mutableStateOf(false)
        private set
    var errorMessage by mutableStateOf<String?>(null)
        private set

    val currentItem: ExamItemDto?
        get() = answeringView?.items?.getOrNull(activeItemIndex)

    val canUndoInk: Boolean
        get() = currentItem?.let { undoByItem[it.itemId]?.isNotEmpty() == true } ?: false

    val canRedoInk: Boolean
        get() = currentItem?.let { redoByItem[it.itemId]?.isNotEmpty() == true } ?: false

    init {
        refreshSetupData()
    }

    fun refreshSetupData() {
        scope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    val papers = client.listExamPapers(reusableOnly = false)
                    val attempts = client.listExamAttempts()
                        .filter { it.phase != ExamPhaseDto.Saved }
                    papers to attempts
                }
            }.onSuccess { (papers, attempts) ->
                reusablePapers = papers
                activeAttempts = attempts
            }.onFailure { err ->
                errorMessage = err.message
            }
        }
    }

    fun buildOfflinePaperAndStart() {
        busy = true
        errorMessage = null
        scope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    val recipe = ExamPaperBuildRecipeDto(
                        mode = setupMode,
                        title = setupTitle.trim().ifBlank { "Salt Exam" },
                        itemCount = setupItemCount.coerceIn(1, 50),
                        timeLimitS = setupTimeLimitMinutes.takeIf { it > 0 }?.times(60),
                        scopes = setupScopes,
                    )
                    val built = client.buildExamPaper(recipe, currentUtcMillis())
                    val started = client.startExam(
                        paperId = built.paper.paperId,
                        paperVersion = built.paper.revision,
                        destinationPageId = destinationPageId,
                        mode = setupMode,
                        goalIds = goalIds,
                        taskInstanceId = taskInstanceId,
                        operationId = "start-${currentUtcMillis()}-${++editSeq}",
                    )
                    built to started
                }
            }.onSuccess { (built, started) ->
                builtPaper = built
                enterAnswering(started)
                busy = false
            }.onFailure { err ->
                errorMessage = err.message
                onNotify(err.message ?: "Failed to build exam paper")
                busy = false
            }
        }
    }

    fun startSavedPaper(paper: ExamPaperDto) {
        busy = true
        errorMessage = null
        scope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    client.startExam(
                        paperId = paper.paperId,
                        paperVersion = paper.revision,
                        destinationPageId = destinationPageId,
                        mode = setupMode,
                        goalIds = goalIds,
                        taskInstanceId = taskInstanceId,
                        operationId = "start-${paper.paperId}-${currentUtcMillis()}",
                    )
                }
            }.onSuccess { started ->
                enterAnswering(started)
                busy = false
            }.onFailure { err ->
                errorMessage = err.message
                onNotify(err.message ?: "Failed to start exam")
                busy = false
            }
        }
    }

    fun resumeAttempt(attemptId: String) {
        busy = true
        errorMessage = null
        scope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    val attempts = client.listExamAttempts()
                    val target = attempts.firstOrNull { it.attemptId == attemptId }
                    when (target?.phase) {
                        ExamPhaseDto.Submitted, ExamPhaseDto.Reviewing, ExamPhaseDto.Evaluating, ExamPhaseDto.Saved ->
                            null to client.loadExamReview(attemptId)
                        else -> client.loadExamAnswering(attemptId) to null
                    }
                }
            }.onSuccess { (answering, review) ->
                if (review != null) {
                    enterReview(review)
                } else if (answering != null) {
                    enterAnswering(answering)
                }
                busy = false
            }.onFailure { err ->
                errorMessage = err.message
                onNotify(err.message ?: "Failed to resume attempt")
                busy = false
            }
        }
    }

    fun startFromMistakeRetry(mistakeIds: List<String>) {
        if (mistakeIds.isEmpty()) return
        busy = true
        errorMessage = null
        scope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    client.startMistakeRetry(
                        mistakeIds = mistakeIds,
                        destinationPageId = destinationPageId,
                        seed = currentUtcMillis(),
                        operationId = "retry-${currentUtcMillis()}-${++editSeq}",
                    )
                }
            }.onSuccess { started ->
                enterAnswering(started)
                busy = false
            }.onFailure { err ->
                errorMessage = err.message
                onNotify(err.message ?: "Failed to start mistake retry")
                busy = false
            }
        }
    }

    fun abandonAttempt(attemptId: String) {
        scope.launch {
            runCatching {
                withContext(Dispatchers.IO) { client.abandonExamDraft(attemptId) }
            }.onSuccess {
                refreshSetupData()
            }.onFailure { err ->
                onNotify(err.message ?: "Failed to abandon draft")
            }
        }
    }

    private fun enterAnswering(view: ExamAnsweringViewDto) {
        answeringView = view
        reviewView = null
        step = ExamWorkspaceStep.Answering
        val idx = view.attempt.activeItemId?.let { id ->
            view.items.indexOfFirst { it.itemId == id }.takeIf { it >= 0 }
        } ?: 0
        activeItemIndex = idx.coerceIn(0, (view.items.size - 1).coerceAtLeast(0))
        draftText = view.currentAnswer?.text.orEmpty()
        currentStrokes = view.currentStrokes
        remainingMs = view.remainingMs
        announcedMilestones.clear()
        startMonotonicTimer()
    }

    private fun enterReview(view: ExamReviewViewDto) {
        textAutosaveJob?.cancel()
        textAutosaveJob = null
        stopMonotonicTimer()
        answeringView = null
        reviewView = view
        step = ExamWorkspaceStep.Review
    }

    private fun startMonotonicTimer() {
        stopMonotonicTimer()
        val view = answeringView ?: return
        val limitS = view.timeLimitS ?: return
        if (view.attempt.pausedAtUtc != null) return
        val totalMs = limitS.toLong() * 1000L
        lastTickMonoMs = monotonicMillis()
        timerJob = scope.launch {
            while (isActive && step == ExamWorkspaceStep.Answering) {
                delay(1000L)
                val nowMono = monotonicMillis()
                val delta = (nowMono - lastTickMonoMs).coerceIn(0L, 5_000L)
                lastTickMonoMs = nowMono
                val rem = ((remainingMs ?: totalMs) - delta).coerceAtLeast(0L)
                remainingMs = rem
                checkMilestoneAnnouncement(rem, totalMs)
                if (rem == 0L) {
                    submitExamNow()
                    break
                }
            }
        }
    }

    private fun checkMilestoneAnnouncement(remMs: Long, totalMs: Long) {
        val remSec = (remMs / 1000L).toInt()
        val halfSec = (totalMs / 2000L).toInt()
        val milestones = listOf(halfSec, 600, 300, 60, 0).filter { it >= 0 }
        for (m in milestones) {
            if (remSec <= m && announcedMilestones.add(m)) {
                timerAnnouncement = if (m == 0) "00:00" else "${m / 60}m"
                break
            }
        }
    }

    private fun stopMonotonicTimer() {
        timerJob?.cancel()
        timerJob = null
    }

    fun togglePauseTimer() {
        val view = answeringView ?: return
        val pause = view.attempt.pausedAtUtc == null
        scope.launch {
            runCatching {
                withContext(Dispatchers.IO) { client.pauseExam(view.attempt.attemptId, pause) }
            }.onSuccess { updatedAttempt ->
                answeringView = view.copy(attempt = updatedAttempt)
                if (pause) stopMonotonicTimer() else startMonotonicTimer()
            }.onFailure { err ->
                onNotify(err.message ?: "Timer toggle failed")
            }
        }
    }

    fun selectItem(index: Int) {
        val view = answeringView ?: return
        if (index !in view.items.indices || index == activeItemIndex) return
        val targetItem = view.items[index]
        textAutosaveJob?.cancel()
        textAutosaveJob = null
        scope.launch {
            flushTextDraftInternal()
            runCatching {
                withContext(Dispatchers.IO) {
                    client.loadExamAnswering(view.attempt.attemptId, targetItem.itemId)
                }
            }.onSuccess { loaded ->
                answeringView = loaded
                activeItemIndex = index
                draftText = loaded.currentAnswer?.text.orEmpty()
                currentStrokes = loaded.currentStrokes
                remainingMs = loaded.remainingMs
            }.onFailure { err ->
                onNotify(err.message ?: "Failed to load item")
            }
        }
    }

    fun updateDraftText(newText: String) {
        draftText = newText
        textAutosaveJob?.cancel()
        textAutosaveJob = scope.launch {
            delay(450L)
            flushTextDraftInternal()
        }
    }

    fun commitDraftText() {
        textAutosaveJob?.cancel()
        scope.launch { flushTextDraftInternal() }
    }

    fun requestSubmitConfirm() {
        textAutosaveJob?.cancel()
        scope.launch {
            flushTextDraftInternal()
            showSubmitConfirm = true
        }
    }

    private suspend fun flushTextDraftInternal() {
        val view = answeringView ?: return
        val item = currentItem ?: return
        if (view.currentAnswer?.text.orEmpty() == draftText) return
        applyPatchInternal(item.itemId, ExamAnswerPatchDto(text = draftText))
    }

    fun selectOption(optionId: String, multiSelect: Boolean) {
        val view = answeringView ?: return
        val item = currentItem ?: return
        val current = view.currentAnswer?.selectedIds.orEmpty()
        val updated = if (multiSelect) {
            if (optionId in current) current - optionId else current + optionId
        } else {
            listOf(optionId)
        }
        scope.launch {
            applyPatchInternal(item.itemId, ExamAnswerPatchDto(selectedIds = updated))
        }
    }

    fun toggleFlagCurrentItem() {
        val view = answeringView ?: return
        val item = currentItem ?: return
        val nextFlag = !(view.currentAnswer?.flagged ?: false)
        scope.launch {
            applyPatchInternal(item.itemId, ExamAnswerPatchDto(flagged = nextFlag))
        }
    }

    fun addInkPaths(paths: List<List<StrokeSample>>) {
        val item = currentItem ?: return
        val now = currentUtcMillis()
        val created = paths.mapNotNull { samples ->
            if (samples.isEmpty()) return@mapNotNull null
            PdfInkStrokeDto(
                strokeId = "exam-stk-$now-${++editSeq}",
                brushKind = "pen",
                colorArgb = inkColor,
                baseWidth = inkWidth,
                coordVersion = 1,
                points = samples.map { PdfInkPoint(it.x, it.y, it.pressure, it.dtMs) },
                createdAtUtc = now,
            )
        }
        if (created.isEmpty()) return
        currentStrokes = currentStrokes + created
        undoByItem.getOrPut(item.itemId) { mutableListOf() }.add(InkAction.Added(created))
        redoByItem[item.itemId]?.clear()
        scope.launch {
            applyPatchInternal(item.itemId, ExamAnswerPatchDto(addStrokes = created))
        }
    }

    fun eraseInkAt(point: Offset, radius: Float = 18f) {
        val item = currentItem ?: return
        val hit = currentStrokes.filter { stroke ->
            stroke.points.any { p -> hypot(p.x - point.x, p.y - point.y) <= radius }
        }
        if (hit.isEmpty()) return
        val hitIds = hit.map { it.strokeId }.toSet()
        currentStrokes = currentStrokes.filterNot { it.strokeId in hitIds }
        undoByItem.getOrPut(item.itemId) { mutableListOf() }.add(InkAction.Erased(hit))
        redoByItem[item.itemId]?.clear()
        scope.launch {
            applyPatchInternal(item.itemId, ExamAnswerPatchDto(removeStrokeIds = hitIds.toList()))
        }
    }

    fun undoInk() {
        val item = currentItem ?: return
        val stack = undoByItem[item.itemId] ?: return
        if (stack.isEmpty()) return
        val action = stack.removeAt(stack.lastIndex)
        redoByItem.getOrPut(item.itemId) { mutableListOf() }.add(action)
        scope.launch {
            when (action) {
                is InkAction.Added -> {
                    val ids = action.strokes.map { it.strokeId }
                    currentStrokes = currentStrokes.filterNot { it.strokeId in ids }
                    applyPatchInternal(item.itemId, ExamAnswerPatchDto(removeStrokeIds = ids))
                }
                is InkAction.Erased -> {
                    currentStrokes = currentStrokes + action.strokes
                    applyPatchInternal(item.itemId, ExamAnswerPatchDto(addStrokes = action.strokes))
                }
            }
        }
    }

    fun redoInk() {
        val item = currentItem ?: return
        val stack = redoByItem[item.itemId] ?: return
        if (stack.isEmpty()) return
        val action = stack.removeAt(stack.lastIndex)
        undoByItem.getOrPut(item.itemId) { mutableListOf() }.add(action)
        scope.launch {
            when (action) {
                is InkAction.Added -> {
                    currentStrokes = currentStrokes + action.strokes
                    applyPatchInternal(item.itemId, ExamAnswerPatchDto(addStrokes = action.strokes))
                }
                is InkAction.Erased -> {
                    val ids = action.strokes.map { it.strokeId }
                    currentStrokes = currentStrokes.filterNot { it.strokeId in ids }
                    applyPatchInternal(item.itemId, ExamAnswerPatchDto(removeStrokeIds = ids))
                }
            }
        }
    }

    private suspend fun applyPatchInternal(itemId: String, patch: ExamAnswerPatchDto) {
        writeMutex.withLock {
            val view = answeringView ?: return@withLock
            runCatching {
                withContext(Dispatchers.IO) {
                    client.saveExamAnswerPatch(
                        attemptId = view.attempt.attemptId,
                        itemId = itemId,
                        editId = "edit-${currentUtcMillis()}-${++editSeq}",
                        baseRevision = view.attempt.revision,
                        patch = patch,
                    )
                }
            }.onSuccess { updated ->
                answeringView = updated
                currentStrokes = updated.currentStrokes
            }.onFailure { err ->
                errorMessage = err.message
                onNotify(err.message ?: "Failed to save answer")
            }
        }
    }

    fun submitExamNow() {
        showSubmitConfirm = false
        textAutosaveJob?.cancel()
        textAutosaveJob = null
        val view = answeringView ?: return
        busy = true
        scope.launch {
            flushTextDraftInternal()
            val latest = answeringView ?: view
            runCatching {
                withContext(Dispatchers.IO) {
                    client.submitExam(latest.attempt.attemptId, latest.attempt.revision)
                }
            }.onSuccess { review ->
                enterReview(review)
                busy = false
            }.onFailure { err ->
                errorMessage = err.message
                onNotify(err.message ?: "Failed to submit exam")
                busy = false
            }
        }
    }

    fun updateReviewGrade(updatedGrade: ExamGradeDto) {
        val review = reviewView ?: return
        scope.launch {
            writeMutex.withLock {
                val latest = reviewView ?: review
                runCatching {
                    withContext(Dispatchers.IO) {
                        client.updateExamReview(
                            attemptId = latest.attempt.attemptId,
                            patch = ExamReviewPatchDto(grades = listOf(updatedGrade)),
                            expectedRevision = latest.attempt.revision,
                        )
                    }
                }.onSuccess { refreshed ->
                    reviewView = refreshed
                }.onFailure { err ->
                    errorMessage = err.message
                    onNotify(err.message ?: "Failed to update grade")
                }
            }
        }
    }

    fun updateReviewDraft(transform: (ExamReviewDraftDto) -> ExamReviewDraftDto) {
        val review = reviewView ?: return
        scope.launch {
            writeMutex.withLock {
                val latest = reviewView ?: review
                val nextDraft = transform(latest.reviewDraft)
                runCatching {
                    withContext(Dispatchers.IO) {
                        client.updateExamReview(
                            attemptId = latest.attempt.attemptId,
                            patch = ExamReviewPatchDto(reviewDraft = nextDraft),
                            expectedRevision = latest.attempt.revision,
                        )
                    }
                }.onSuccess { refreshed ->
                    reviewView = refreshed
                }.onFailure { err ->
                    errorMessage = err.message
                    onNotify(err.message ?: "Failed to update review draft")
                }
            }
        }
    }

    fun prepareAi(
        action: ExamAiActionDto,
        itemIds: List<String> = emptyList(),
        outputLanguage: String = "",
    ) {
        aiBusy = true
        aiItemErrors = emptyList()
        errorMessage = null
        val review = reviewView
        val paperId = review?.paper?.paperId ?: builtPaper?.paper?.paperId ?: reusablePapers.firstOrNull()?.paperId
        val attemptId = review?.attempt?.attemptId
        scope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    client.prepareExamAi(
                        action = action,
                        selection = ExamAiSelectionDto(
                            attemptId = attemptId,
                            paperId = paperId,
                            itemIds = itemIds,
                            targetItemCount = if (action == ExamAiActionDto.GenerateItems) setupItemCount else null,
                            outputLanguage = outputLanguage,
                        ),
                    )
                }
            }.onSuccess { preview ->
                aiPreview = preview
                aiBusy = false
            }.onFailure { err ->
                errorMessage = err.message
                onNotify(err.message ?: "AI preparation blocked")
                aiBusy = false
            }
        }
    }

    fun confirmAiExecution() {
        val preview = aiPreview ?: return
        val reqId = "exam-ai-${currentUtcMillis()}-${++editSeq}"
        aiRequestId = reqId
        aiBusy = true
        aiPreview = null
        scope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    when (preview.action) {
                        ExamAiActionDto.GenerateItems -> {
                            val out = client.executeExamAiGenerate(preview.previewToken, reqId)
                            if (out.items.isNotEmpty()) {
                                val saved = client.saveExamPaper(
                                    ExamPaperDto(
                                        title = setupTitle.trim().ifBlank { "AI Generated Exam" },
                                        timeLimitS = setupTimeLimitMinutes.takeIf { it > 0 }?.times(60),
                                        items = out.items,
                                        keys = out.keys,
                                        reusable = true,
                                    ),
                                )
                                Triple(saved, null, out.itemErrors)
                            } else {
                                Triple(null, null, out.itemErrors)
                            }
                        }
                        ExamAiActionDto.EvaluateAnswers -> {
                            val out = client.executeExamAiEvaluate(preview.previewToken, reqId)
                            Triple(null, out.suggestions, out.itemErrors)
                        }
                    }
                }
            }.onSuccess { (newPaper, suggestions, errs) ->
                aiBusy = false
                aiRequestId = null
                aiItemErrors = errs
                if (newPaper != null) {
                    refreshSetupData()
                    startSavedPaper(newPaper)
                }
                if (suggestions != null) {
                    aiSuggestionsByItem = aiSuggestionsByItem + suggestions.associateBy { it.itemId }
                }
            }.onFailure { err ->
                aiBusy = false
                aiRequestId = null
                errorMessage = err.message
                onNotify(err.message ?: "AI request failed")
            }
        }
    }

    fun cancelAi() {
        aiPreview = null
        val activeReq = aiRequestId
        aiRequestId = null
        aiBusy = false
        if (activeReq != null) {
            scope.launch(Dispatchers.IO) { runCatching { client.cancelExamAi(activeReq) } }
        }
    }

    fun acceptAiSuggestion(itemId: String) {
        val suggestion = aiSuggestionsByItem[itemId] ?: return
        val existing = reviewView?.grades?.firstOrNull { it.itemId == itemId }
        updateReviewGrade(
            (existing ?: ExamGradeDto(itemId = itemId)).copy(
                awardedPointsMilli = suggestion.suggestedPointsMilli,
                rubricMarks = suggestion.rubricMarks,
                grader = ExamGraderKindDto.AiSuggested,
                accepted = true,
                reason = suggestion.reason,
                aiSuggestedPointsMilli = suggestion.suggestedPointsMilli,
                aiReason = suggestion.reason,
            ),
        )
        aiSuggestionsByItem = aiSuggestionsByItem - itemId
    }

    fun ignoreAiSuggestion(itemId: String) {
        aiSuggestionsByItem = aiSuggestionsByItem - itemId
    }

    fun commitExamReview(successToast: String) {
        val review = reviewView ?: return
        busy = true
        pendingIndexRefresh = false
        errorMessage = null
        scope.launch {
            writeMutex.withLock {
                val latest = reviewView ?: review
                runCatching {
                    withContext(Dispatchers.IO) {
                        val result = client.commitExamReview(
                            request = ExamCommitRequestDto(
                                attemptId = latest.attempt.attemptId,
                                expectedRevision = latest.attempt.revision,
                                destinationPageId = latest.attempt.destinationPageId,
                                selectedMistakeItemIds = latest.reviewDraft.selectedMistakeItemIds,
                                selectedCardDraftIds = latest.reviewDraft.cardDrafts.filter { it.selected }.map { it.draftId },
                                createCorrectionDocument = latest.reviewDraft.createCorrectionDocument,
                            ),
                            localDate = currentDayWindow().localDate,
                        )
                        client.flushDeltas()
                        result
                    }
                }.onSuccess { result ->
                    commitResult = result
                    pendingIndexRefresh = result.indexRefreshPending
                    reviewView = reviewView?.copy(receipt = result.receipt, scoreSummary = result.scoreSummary)
                    busy = false
                    onNotify(successToast)
                    onCommitted(result)
                }.onFailure { err ->
                    busy = false
                    if (err is WorkflowException && err.code == "saved_index_pending") {
                        pendingIndexRefresh = true
                    }
                    errorMessage = err.message
                    onNotify(err.message ?: "Failed to commit exam review")
                }
            }
        }
    }

    fun retryIndexRefresh() {
        busy = true
        scope.launch {
            runCatching {
                withContext(Dispatchers.IO) { client.rebuildDerivedIndexes() }
            }.onSuccess {
                pendingIndexRefresh = false
                busy = false
            }.onFailure { err ->
                busy = false
                errorMessage = err.message
                onNotify(err.message ?: "Index refresh failed")
            }
        }
    }

    suspend fun flushAndClose() {
        textAutosaveJob?.cancel()
        textAutosaveJob = null
        stopMonotonicTimer()
        writeMutex.withLock {
            val snapshot = withContext(Dispatchers.Main.immediate) {
                if (step != ExamWorkspaceStep.Answering) {
                    null
                } else {
                    val view = answeringView
                    val item = currentItem
                    val textChanged = view != null && item != null && view.currentAnswer?.text.orEmpty() != draftText
                    QuadExamCloseSnapshot(
                        attemptId = view?.attempt?.attemptId,
                        revision = view?.attempt?.revision ?: 0L,
                        paused = view?.attempt?.pausedAtUtc != null,
                        itemId = if (textChanged) item.itemId else null,
                        draftText = if (textChanged) draftText else null,
                    )
                }
            }
            if (snapshot?.attemptId != null) {
                withContext(Dispatchers.IO) {
                    if (snapshot.itemId != null && snapshot.draftText != null) {
                        runCatching {
                            client.saveExamAnswerPatch(
                                attemptId = snapshot.attemptId,
                                itemId = snapshot.itemId,
                                editId = "close-${currentUtcMillis()}-${++editSeq}",
                                baseRevision = snapshot.revision,
                                patch = ExamAnswerPatchDto(text = snapshot.draftText),
                            )
                        }
                    }
                    if (!snapshot.paused) {
                        runCatching { client.pauseExam(snapshot.attemptId, true) }
                    }
                }
            }
        }
        scope.cancel()
    }

    private data class QuadExamCloseSnapshot(
        val attemptId: String?,
        val revision: Long,
        val paused: Boolean,
        val itemId: String?,
        val draftText: String?,
    )
}
