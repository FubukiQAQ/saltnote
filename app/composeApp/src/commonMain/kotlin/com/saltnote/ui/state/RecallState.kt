package com.saltnote.ui.state

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import com.saltnote.bridge.*
import com.saltnote.ui.components.StudyInkTool
import com.saltnote.ui.platform.PdfRenderSession
import com.saltnote.ui.platform.PdfRenderedPage
import com.saltnote.ui.platform.cropPdfBitmapToPngBase64
import com.saltnote.ui.platform.openPdfRenderSession
import com.saltnote.ui.platform.openPlatformPdfReader
import com.saltnote.ui.platform.withLivePdfSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.math.hypot
import kotlin.math.min

internal const val RECALL_CANVAS_WIDTH = 1200f
internal const val RECALL_CANVAS_HEIGHT = 1600f

internal enum class RecallCompactTab { Answer, Source, Compare }

class RecallState internal constructor(
    private val client: SaltNoteClient,
    val material: MaterialItemViewDto,
    initialSourceHash: String?,
    initialRanges: List<PageRangeDto>,
    val totalPages: Int?,
    initialAttemptId: String? = null,
    private val onVaultChanged: (RecallCommitResultDto?) -> Unit = {},
    private val onNotify: (String) -> Unit = {},
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val writeMutex = Mutex()
    private val readerMutex = Mutex()

    private var internalSession: ReaderSessionDto? = null
    private var renderSession: PdfRenderSession? = null
    private var timerJob: Job? = null
    private var textSaveJob: Job? = null
    private var reviewSaveJob: Job? = null
    private var sourceLoadJob: Job? = null
    private var startedElapsedMarkMs: Long = 0L

    private sealed interface InkUndoAction {
        data class Added(val strokes: List<PdfInkStrokeDto>) : InkUndoAction
        data class Erased(val strokes: List<PdfInkStrokeDto>) : InkUndoAction
    }

    private var undoStack by mutableStateOf<List<InkUndoAction>>(emptyList())
    private var redoStack by mutableStateOf<List<InkUndoAction>>(emptyList())

    // Setup & History state
    var sourceHash by mutableStateOf(initialSourceHash)
        private set
    var setupRangeText by mutableStateOf(formatInitialRanges(initialRanges))
    var setupQuestion by mutableStateOf("")
    var setupTimerMinutes by mutableStateOf<Int?>(null)
    var setupError by mutableStateOf<String?>(null)
        private set
    var loadingHistory by mutableStateOf(false)
        private set
    var drafts by mutableStateOf<List<RecallAttemptSummaryDto>>(emptyList())
        private set
    var history by mutableStateOf<List<RecallAttemptSummaryDto>>(emptyList())
        private set

    // Active attempt state
    var activeAttempt by mutableStateOf<RecallAttemptDto?>(null)
        private set
    var answerText by mutableStateOf("")
        private set
    var strokes by mutableStateOf<List<PdfInkStrokeDto>>(emptyList())
        private set
    var elapsedMs by mutableStateOf(0L)
        private set
    internal var inkTool by mutableStateOf(StudyInkTool.Pen)
    var inkColor by mutableStateOf(0xFF1F2937L)
    var inkWidth by mutableStateOf(4f)
    var isInking by mutableStateOf(false)
    internal var saveStatus by mutableStateOf(InkSaveStatus.Saved)
        private set
    var revisionConflict by mutableStateOf(false)
        private set
    var busy by mutableStateOf(false)
        private set
    var errorMessage by mutableStateOf<String?>(null)
        private set

    // Dialog / Guard flags
    var showBlankConfirm by mutableStateOf(false)
        private set
    var showExitGuard by mutableStateOf(false)
        private set
    var showHintModal by mutableStateOf(false)
        private set
    var hintLoading by mutableStateOf(false)
        private set
    var hintSnippets by mutableStateOf<List<Pair<Int, String>>>(emptyList())
        private set
    var showCommitDialog by mutableStateOf(false)
        private set
    var showDeleteRecordConfirm by mutableStateOf(false)
        private set

    // Revealed / Reviewing / Source state (STRICTLY populated only AFTER reveal or explicit hint)
    internal var compactTab by mutableStateOf(RecallCompactTab.Compare)
    var activeSourcePageIndex by mutableStateOf(initialRanges.firstOrNull()?.startPage ?: 0)
        private set
    var sourcePageLoading by mutableStateOf(false)
        private set
    var sourcePageBitmap by mutableStateOf<PdfRenderedPage?>(null)
        private set
    var sourcePageRead by mutableStateOf<PdfPageReadResultDto?>(null)
        private set
    var sourceUnavailable by mutableStateOf(false)
        private set
    var similarCards by mutableStateOf<List<RecallSimilarCardHintDto>>(emptyList())
        private set
    var comparePreviousEnabled by mutableStateOf(false)
        private set
    var previousAttempt by mutableStateOf<RecallAttemptDto?>(null)
        private set

    // Review draft working copy
    var reviewDraft by mutableStateOf(RecallReviewDraftDto())
        private set
    var commitResult by mutableStateOf<RecallCommitResultDto?>(null)
        private set

    // M6 Optional AI Recall Evaluation state
    var selectedEvidenceParagraphs by mutableStateOf<Map<String, RecallEvidenceParagraphInputDto>>(emptyMap())
        private set
    var selectedSourceCrops by mutableStateOf<List<RecallSourceCropInputDto>>(emptyList())
        private set
    var showAiPreviewDialog by mutableStateOf(false)
        private set
    var aiProviders by mutableStateOf<List<ProviderConfigDto>>(emptyList())
        private set
    var selectedAiProviderId by mutableStateOf<String?>(null)
        private set
    var aiPreparing by mutableStateOf(false)
        private set
    var aiEvaluating by mutableStateOf(false)
        private set
    var aiManifest by mutableStateOf<RecallEvaluationManifestDto?>(null)
        private set
    var aiErrorCode by mutableStateOf<String?>(null)
        private set
    var aiErrorDetail by mutableStateOf<String?>(null)
        private set
    var ignoredAiFindingIds by mutableStateOf<Set<String>>(emptySet())
        private set
    private var aiActiveRequestId: String? = null
    private var aiJob: Job? = null

    val pendingAiSuggestions: List<RecallFindingDto>
        get() {
            val eval = activeAttempt?.evaluation ?: return emptyList()
            val adoptedIds = reviewDraft.findings.map { it.findingId }.toSet()
            return eval.findings.filter { it.findingId !in ignoredAiFindingIds && it.findingId !in adoptedIds }
        }

    val phase: RecallPhaseDto? get() = activeAttempt?.phase
    val isAnswering: Boolean get() = activeAttempt?.phase == RecallPhaseDto.Answering
    val isRevealedOrReviewing: Boolean
        get() = activeAttempt?.phase in setOf(
            RecallPhaseDto.Revealed,
            RecallPhaseDto.Reviewing,
            RecallPhaseDto.Evaluating,
            RecallPhaseDto.Committing,
        )
    val isSaved: Boolean get() = activeAttempt?.phase == RecallPhaseDto.Saved
    val canUndo: Boolean get() = isAnswering && undoStack.isNotEmpty() && !isInking
    val canRedo: Boolean get() = isAnswering && redoStack.isNotEmpty() && !isInking

    init {
        refreshHistory()
        if (initialAttemptId != null) {
            openAttempt(initialAttemptId)
        }
    }

    fun refreshHistory() {
        scope.launch {
            loadingHistory = true
            try {
                val res = withContext(Dispatchers.IO) {
                    client.listRecalls(
                        ListRecallsRequestDto(
                            materialId = material.material.materialId,
                            sourceHash = null,
                            includeDrafts = true,
                            includeSaved = true,
                            limit = 60,
                        ),
                    )
                }
                drafts = res.items.filter { !it.isSavedInVault && it.phase != RecallPhaseDto.Saved }
                history = res.items.filter { it.isSavedInVault || it.phase == RecallPhaseDto.Saved }
            } catch (c: CancellationException) {
                throw c
            } catch (e: Exception) {
                errorMessage = e.message
            } finally {
                loadingHistory = false
            }
        }
    }

    fun startNewRecall(previousAttemptId: String? = null) {
        val parsed = parsePageRangesInput(setupRangeText, totalPages)
        if (parsed == null || parsed.isEmpty()) {
            setupError = "invalid_range"
            return
        }
        val count = parsed.sumOf { (it.endPage - it.startPage + 1) }
        if (count !in 1..10) {
            setupError = "range_too_large"
            return
        }
        setupError = null
        errorMessage = null
        scope.launch {
            busy = true
            try {
                val session = ensureReaderSession(sourceHash)
                sourceHash = session.sourceHash
                val started = withContext(Dispatchers.IO) {
                    client.startRecall(
                        StartRecallRequestDto(
                            sessionId = session.sessionId,
                            scope = RecallScopeDto(pageRanges = parsed),
                            question = setupQuestion.trim(),
                            timerSeconds = setupTimerMinutes?.times(60),
                            previousAttemptId = previousAttemptId,
                        ),
                    )
                }
                bindLoadedAttempt(started, loadSourceIfRevealed = false)
                refreshHistory()
            } catch (c: CancellationException) {
                throw c
            } catch (e: Exception) {
                errorMessage = e.message ?: "Failed to start recall"
            } finally {
                busy = false
            }
        }
    }

    fun openAttempt(attemptId: String) {
        errorMessage = null
        scope.launch {
            busy = true
            try {
                val loaded = withContext(Dispatchers.IO) {
                    client.loadRecall(attemptId, includeInk = true)
                }
                bindLoadedAttempt(loaded, loadSourceIfRevealed = true)
            } catch (c: CancellationException) {
                throw c
            } catch (e: Exception) {
                errorMessage = e.message ?: "Failed to load recall"
            } finally {
                busy = false
            }
        }
    }

    fun reloadCurrentAttempt() {
        val id = activeAttempt?.attemptId ?: return
        revisionConflict = false
        openAttempt(id)
    }

    private fun bindLoadedAttempt(attempt: RecallAttemptDto, loadSourceIfRevealed: Boolean) {
        timerJob?.cancel()
        textSaveJob?.cancel()
        reviewSaveJob?.cancel()
        sourceLoadJob?.cancel()
        activeAttempt = attempt
        sourceHash = attempt.sourceHash
        answerText = attempt.answerText
        strokes = attempt.strokes
        elapsedMs = attempt.elapsedMs
        reviewDraft = attempt.review
        commitResult = null
        revisionConflict = false
        showBlankConfirm = false
        showExitGuard = false
        showHintModal = false
        showCommitDialog = false
        undoStack = emptyList()
        redoStack = emptyList()
        sourcePageBitmap = null
        sourcePageRead = null
        sourceUnavailable = false
        similarCards = emptyList()
        previousAttempt = null
        comparePreviousEnabled = false
        selectedEvidenceParagraphs = emptyMap()
        selectedSourceCrops = emptyList()
        showAiPreviewDialog = false
        aiManifest = null
        aiErrorCode = null
        aiErrorDetail = null
        ignoredAiFindingIds = emptySet()
        cancelAiEvaluation()
        val firstPage = attempt.scope.pageIndices().firstOrNull() ?: 0
        activeSourcePageIndex = firstPage

        if (attempt.phase == RecallPhaseDto.Answering) {
            startElapsedTicker()
        } else if (loadSourceIfRevealed) {
            loadRevealedContext(attempt, firstPage)
        }
    }

    private fun startElapsedTicker() {
        timerJob?.cancel()
        val base = elapsedMs
        startedElapsedMarkMs = currentTimeMillisCompat()
        timerJob = scope.launch {
            while (isActive && activeAttempt?.phase == RecallPhaseDto.Answering) {
                delay(1000L)
                val delta = (currentTimeMillisCompat() - startedElapsedMarkMs).coerceAtLeast(0L)
                elapsedMs = base + delta
            }
        }
    }

    fun updateAnswerText(next: String) {
        val current = activeAttempt ?: return
        if (current.phase != RecallPhaseDto.Answering) return
        answerText = next
        saveStatus = InkSaveStatus.Saving
        textSaveJob?.cancel()
        textSaveJob = scope.launch {
            delay(400L)
            persistAnswerTextLocked()
        }
    }

    private suspend fun persistAnswerTextLocked() {
        writeMutex.withLock {
            val current = activeAttempt ?: return@withLock
            if (current.phase != RecallPhaseDto.Answering) return@withLock
            val textToSave = answerText
            val currentElapsed = elapsedMs
            if (textToSave == current.answerText && currentElapsed == current.elapsedMs) {
                saveStatus = InkSaveStatus.Saved
                return@withLock
            }
            saveStatus = InkSaveStatus.Saving
            try {
                val updated = withContext(Dispatchers.IO) {
                    client.saveRecallAnswer(
                        current.attemptId,
                        SaveRecallAnswerRequestDto(
                            expectedRevision = current.revision,
                            answerText = textToSave,
                            elapsedMs = currentElapsed,
                        ),
                    )
                }
                activeAttempt = updated
                saveStatus = InkSaveStatus.Saved
            } catch (c: CancellationException) {
                throw c
            } catch (e: Exception) {
                handleWriteError(e)
            }
        }
    }

    fun commitInkPaths(paths: List<List<StrokeSample>>) {
        val current = activeAttempt ?: return
        if (current.phase != RecallPhaseDto.Answering) return
        val inputs = paths.filter { it.isNotEmpty() }.map { samples ->
            PdfInkStrokeInput(
                strokeId = "rk_${studyId()}",
                brushKind = "pen",
                colorArgb = inkColor,
                baseWidth = inkWidth,
                coordVersion = 1,
                points = samples.map { PdfInkPoint(it.x, it.y, it.pressure, it.dtMs) },
            )
        }
        if (inputs.isEmpty()) return
        val optimisticDtos = inputs.map {
            PdfInkStrokeDto(
                strokeId = it.strokeId,
                brushKind = it.brushKind,
                colorArgb = it.colorArgb,
                baseWidth = it.baseWidth,
                coordVersion = it.coordVersion,
                points = it.points,
                createdAtUtc = currentTimeMillisCompat(),
            )
        }
        strokes = strokes + optimisticDtos
        undoStack = undoStack + InkUndoAction.Added(optimisticDtos)
        redoStack = emptyList()
        saveStatus = InkSaveStatus.Saving

        scope.launch {
            appendStrokesLocked(inputs)
        }
    }

    private suspend fun appendStrokesLocked(inputs: List<PdfInkStrokeInput>) {
        writeMutex.withLock {
            val current = activeAttempt ?: return@withLock
            if (current.phase != RecallPhaseDto.Answering) return@withLock
            saveStatus = InkSaveStatus.Saving
            try {
                val updated = withContext(Dispatchers.IO) {
                    client.appendRecallInk(
                        current.attemptId,
                        AppendRecallInkRequestDto(
                            expectedRevision = current.revision,
                            strokes = inputs,
                        ),
                    )
                }
                activeAttempt = updated
                strokes = updated.strokes
                saveStatus = InkSaveStatus.Saved
            } catch (c: CancellationException) {
                throw c
            } catch (e: Exception) {
                handleWriteError(e)
            }
        }
    }

    fun eraseAt(point: Offset, radius: Float = 24f) {
        val current = activeAttempt ?: return
        if (current.phase != RecallPhaseDto.Answering) return
        val hit = strokes.filter { strokeHitsPoint(it, point.x, point.y, radius) }
        if (hit.isEmpty()) return
        val hitIds = hit.map { it.strokeId }.toSet()
        strokes = strokes.filterNot { it.strokeId in hitIds }
        undoStack = undoStack + InkUndoAction.Erased(hit)
        redoStack = emptyList()
        saveStatus = InkSaveStatus.Saving
        scope.launch {
            eraseStrokesLocked(hitIds.toList())
        }
    }

    private suspend fun eraseStrokesLocked(ids: List<String>) {
        writeMutex.withLock {
            val current = activeAttempt ?: return@withLock
            if (current.phase != RecallPhaseDto.Answering) return@withLock
            saveStatus = InkSaveStatus.Saving
            try {
                val updated = withContext(Dispatchers.IO) {
                    client.eraseRecallInk(
                        current.attemptId,
                        EraseRecallInkRequestDto(
                            expectedRevision = current.revision,
                            strokeIds = ids,
                        ),
                    )
                }
                activeAttempt = updated
                strokes = updated.strokes
                saveStatus = InkSaveStatus.Saved
            } catch (c: CancellationException) {
                throw c
            } catch (e: Exception) {
                handleWriteError(e)
            }
        }
    }

    fun undoInk() {
        if (!canUndo) return
        val action = undoStack.last()
        undoStack = undoStack.dropLast(1)
        when (action) {
            is InkUndoAction.Added -> {
                val ids = action.strokes.map { it.strokeId }
                strokes = strokes.filterNot { it.strokeId in ids }
                redoStack = redoStack + action
                scope.launch { eraseStrokesLocked(ids) }
            }
            is InkUndoAction.Erased -> {
                val recreatedInputs = action.strokes.map { s ->
                    PdfInkStrokeInput(
                        strokeId = "rk_${studyId()}",
                        brushKind = s.brushKind,
                        colorArgb = s.colorArgb,
                        baseWidth = s.baseWidth,
                        coordVersion = s.coordVersion,
                        points = s.points,
                    )
                }
                val recreatedDtos = recreatedInputs.map {
                    PdfInkStrokeDto(it.strokeId, it.brushKind, it.colorArgb, it.baseWidth, it.coordVersion, it.points, currentTimeMillisCompat())
                }
                strokes = strokes + recreatedDtos
                redoStack = redoStack + InkUndoAction.Erased(recreatedDtos)
                scope.launch { appendStrokesLocked(recreatedInputs) }
            }
        }
    }

    fun redoInk() {
        if (!canRedo) return
        val action = redoStack.last()
        redoStack = redoStack.dropLast(1)
        when (action) {
            is InkUndoAction.Added -> {
                val recreatedInputs = action.strokes.map { s ->
                    PdfInkStrokeInput(
                        strokeId = "rk_${studyId()}",
                        brushKind = s.brushKind,
                        colorArgb = s.colorArgb,
                        baseWidth = s.baseWidth,
                        coordVersion = s.coordVersion,
                        points = s.points,
                    )
                }
                val recreatedDtos = recreatedInputs.map {
                    PdfInkStrokeDto(it.strokeId, it.brushKind, it.colorArgb, it.baseWidth, it.coordVersion, it.points, currentTimeMillisCompat())
                }
                strokes = strokes + recreatedDtos
                undoStack = undoStack + InkUndoAction.Added(recreatedDtos)
                scope.launch { appendStrokesLocked(recreatedInputs) }
            }
            is InkUndoAction.Erased -> {
                val ids = action.strokes.map { it.strokeId }
                strokes = strokes.filterNot { it.strokeId in ids }
                undoStack = undoStack + action
                scope.launch { eraseStrokesLocked(ids) }
            }
        }
    }

    fun openExplicitHint() {
        val current = activeAttempt ?: return
        if (current.phase != RecallPhaseDto.Answering) return
        showHintModal = true
        scope.launch {
            hintLoading = true
            // Persist assisted = true explicitly before/as hint is shown
            textSaveJob?.cancel()
            writeMutex.withLock {
                val latest = activeAttempt ?: return@withLock
                if (latest.phase == RecallPhaseDto.Answering && !latest.assisted) {
                    try {
                        val updated = withContext(Dispatchers.IO) {
                            client.saveRecallAnswer(
                                latest.attemptId,
                                SaveRecallAnswerRequestDto(
                                    expectedRevision = latest.revision,
                                    answerText = answerText,
                                    elapsedMs = elapsedMs,
                                    assisted = true,
                                ),
                            )
                        }
                        activeAttempt = updated
                    } catch (c: CancellationException) {
                        throw c
                    } catch (_: Exception) {
                        // Continue showing hint if possible
                    }
                }
            }
            try {
                val session = ensureReaderSession(current.sourceHash)
                val pages = current.scope.pageIndices().take(3)
                val collected = withContext(Dispatchers.IO) {
                    pages.mapNotNull { pageIdx ->
                        runCatching { client.readPdfPage(session.sessionId, pageIdx) }.getOrNull()?.let { res ->
                            val snippet = res.pageText.paragraphs.take(2).joinToString("\n") { it.text.take(180) }
                            pageIdx to snippet
                        }
                    }
                }
                hintSnippets = collected
            } catch (c: CancellationException) {
                throw c
            } catch (_: Exception) {
                hintSnippets = emptyList()
            } finally {
                hintLoading = false
            }
        }
    }

    fun closeHintModal() {
        showHintModal = false
    }

    fun requestBackOrExit(onDirectClose: () -> Unit) {
        if (isAnswering) {
            showExitGuard = true
        } else {
            scope.launch {
                flushAllPendingWrites()
                onDirectClose()
            }
        }
    }

    fun dismissExitGuard() {
        showExitGuard = false
    }

    fun saveDraftAndExit(onExited: () -> Unit) {
        showExitGuard = false
        scope.launch {
            flushAllPendingWrites()
            refreshHistory()
            onExited()
        }
    }

    fun discardActiveDraft(onDiscarded: () -> Unit) {
        showExitGuard = false
        val id = activeAttempt?.attemptId ?: return
        timerJob?.cancel()
        textSaveJob?.cancel()
        reviewSaveJob?.cancel()
        scope.launch {
            busy = true
            try {
                writeMutex.withLock {
                    withContext(Dispatchers.IO) { client.discardRecall(id) }
                }
                activeAttempt = null
                refreshHistory()
                onDiscarded()
            } catch (c: CancellationException) {
                throw c
            } catch (e: Exception) {
                errorMessage = e.message
            } finally {
                busy = false
            }
        }
    }

    fun requestReveal() {
        val current = activeAttempt ?: return
        if (current.phase != RecallPhaseDto.Answering) return
        if (answerText.isBlank() && strokes.isEmpty()) {
            showBlankConfirm = true
            return
        }
        executeReveal(blankAcknowledged = false)
    }

    fun dismissBlankConfirm() {
        showBlankConfirm = false
    }

    fun confirmBlankReveal() {
        showBlankConfirm = false
        executeReveal(blankAcknowledged = true)
    }

    private fun executeReveal(blankAcknowledged: Boolean) {
        textSaveJob?.cancel()
        scope.launch {
            busy = true
            errorMessage = null
            try {
                // Flush pending text first under serial queue before freezing answer
                persistAnswerTextLocked()
                val revealed = writeMutex.withLock {
                    val latest = activeAttempt ?: return@withLock null
                    if (latest.phase != RecallPhaseDto.Answering) return@withLock latest
                    withContext(Dispatchers.IO) {
                        client.revealRecall(
                            latest.attemptId,
                            RevealRecallRequestDto(
                                expectedRevision = latest.revision,
                                elapsedMs = elapsedMs,
                                blankAcknowledged = blankAcknowledged,
                            ),
                        )
                    }
                }
                if (revealed != null) {
                    timerJob?.cancel()
                    activeAttempt = revealed
                    strokes = revealed.strokes
                    answerText = revealed.answerText
                    reviewDraft = revealed.review
                    compactTab = RecallCompactTab.Compare
                    val firstPage = revealed.scope.pageIndices().firstOrNull() ?: 0
                    activeSourcePageIndex = firstPage
                    loadRevealedContext(revealed, firstPage)
                    refreshHistory()
                }
            } catch (c: CancellationException) {
                throw c
            } catch (e: Exception) {
                handleWriteError(e)
            } finally {
                busy = false
            }
        }
    }

    private fun loadRevealedContext(attempt: RecallAttemptDto, pageIndex: Int) {
        selectSourcePage(pageIndex)
        scope.launch {
            try {
                similarCards = withContext(Dispatchers.IO) {
                    client.listRecallSimilarCards(
                        materialId = attempt.materialId,
                        sourceHash = attempt.sourceHash,
                        ranges = attempt.scope.pageRanges,
                        includePrivate = attempt.sourceIsPrivate,
                    )
                }
            } catch (_: Exception) {
                similarCards = emptyList()
            }
        }
        val prevId = attempt.previousAttemptId
            ?: history.firstOrNull {
                it.attemptId != attempt.attemptId &&
                    it.sourceHash == attempt.sourceHash &&
                    it.scope.pageIndices().any { p -> p in attempt.scope.pageIndices() }
            }?.attemptId
        if (prevId != null) {
            scope.launch {
                previousAttempt = runCatching {
                    withContext(Dispatchers.IO) { client.loadRecall(prevId, includeInk = true) }
                }.getOrNull()
            }
        }
    }

    fun selectSourcePage(pageIndex: Int) {
        val attempt = activeAttempt ?: return
        if (attempt.phase == RecallPhaseDto.Answering) return
        activeSourcePageIndex = pageIndex
        sourceLoadJob?.cancel()
        sourceLoadJob = scope.launch {
            sourcePageLoading = true
            try {
                val session = ensureReaderSession(attempt.sourceHash)
                sourceUnavailable = false
                val read = withContext(Dispatchers.IO) {
                    client.readPdfPage(session.sessionId, pageIndex)
                }
                sourcePageRead = read
                val renderer = ensureRenderSession(session)
                val rendered = withContext(Dispatchers.IO) {
                    runCatching { renderer?.renderPage(pageIndex, 960) }.getOrNull()
                }
                sourcePageBitmap = rendered
            } catch (c: CancellationException) {
                throw c
            } catch (_: Exception) {
                sourceUnavailable = true
                sourcePageBitmap = null
                sourcePageRead = null
            } finally {
                sourcePageLoading = false
            }
        }
    }

    fun toggleComparePrevious() {
        comparePreviousEnabled = !comparePreviousEnabled
    }

    fun addManualFinding(
        kind: RecallFindingKindDto,
        pageIndex: Int?,
        excerpt: String?,
        anchor: PdfAnchorInput?,
        explanation: String,
        correction: String,
        createCard: Boolean,
        cardFront: String,
        cardBack: String,
    ) {
        if (!isRevealedOrReviewing) return
        val finding = RecallFindingDto(
            findingId = "f_${studyId()}",
            kind = kind,
            source = RecallFindingSourceDto.Manual,
            evidencePageIndex = pageIndex,
            evidenceExcerpt = excerpt?.take(500),
            evidenceAnchor = anchor,
            explanation = explanation.trim(),
            correction = correction.trim(),
            accepted = true,
            cardDraft = if (createCard && cardFront.isNotBlank() && cardBack.isNotBlank()) {
                RecallCardDraftDto(
                    front = cardFront.trim(),
                    back = cardBack.trim(),
                    selected = true,
                    targetAnchor = anchor,
                )
            } else null,
        )
        mutateReviewDraft { draft ->
            val updated = draft.copy(findings = draft.findings + finding)
            autoFillCorrectionBodyIfEnabled(updated)
        }
    }

    fun updateFinding(findingId: String, transform: (RecallFindingDto) -> RecallFindingDto) {
        if (!isRevealedOrReviewing) return
        mutateReviewDraft { draft ->
            val updated = draft.copy(
                findings = draft.findings.map { f ->
                    if (f.findingId == findingId) transform(f) else f
                },
            )
            autoFillCorrectionBodyIfEnabled(updated)
        }
    }

    fun removeFinding(findingId: String) {
        if (!isRevealedOrReviewing) return
        mutateReviewDraft { draft ->
            val updated = draft.copy(findings = draft.findings.filterNot { it.findingId == findingId })
            autoFillCorrectionBodyIfEnabled(updated)
        }
    }

    fun setCorrectionDocEnabled(enabled: Boolean, defaultTitle: String) {
        if (!isRevealedOrReviewing) return
        mutateReviewDraft { draft ->
            val title = draft.correctionDocTitle.ifBlank { defaultTitle }
            val body = if (enabled && draft.correctionDocBody.isBlank()) {
                buildCorrectionMarkdown(draft)
            } else draft.correctionDocBody
            draft.copy(saveCorrectionDoc = enabled, correctionDocTitle = title, correctionDocBody = body)
        }
    }

    fun updateCorrectionDoc(title: String, body: String) {
        if (!isRevealedOrReviewing) return
        mutateReviewDraft { draft ->
            draft.copy(correctionDocTitle = title, correctionDocBody = body)
        }
    }

    private fun autoFillCorrectionBodyIfEnabled(draft: RecallReviewDraftDto): RecallReviewDraftDto {
        if (!draft.saveCorrectionDoc) return draft
        return if (draft.correctionDocBody.isBlank()) {
            draft.copy(correctionDocBody = buildCorrectionMarkdown(draft))
        } else draft
    }

    private fun buildCorrectionMarkdown(draft: RecallReviewDraftDto): String {
        val accepted = draft.findings.filter { it.accepted }
        if (accepted.isEmpty()) return answerText.trim().ifBlank { "-" }
        return accepted.joinToString("\n\n") { f ->
            buildString {
                append("### [${f.kind.name}]")
                f.evidencePageIndex?.let { append(" p.${it + 1}") }
                if (f.explanation.isNotBlank()) append("\n${f.explanation}")
                if (f.correction.isNotBlank()) append("\n\n> ${f.correction}")
            }
        }
    }

    private fun mutateReviewDraft(transform: (RecallReviewDraftDto) -> RecallReviewDraftDto) {
        reviewDraft = transform(reviewDraft)
        saveStatus = InkSaveStatus.Saving
        reviewSaveJob?.cancel()
        reviewSaveJob = scope.launch {
            delay(250L)
            persistReviewDraftLocked()
        }
    }

    private suspend fun persistReviewDraftLocked() {
        writeMutex.withLock {
            val current = activeAttempt ?: return@withLock
            if (current.phase != RecallPhaseDto.Revealed && current.phase != RecallPhaseDto.Reviewing) {
                return@withLock
            }
            val draftToSave = reviewDraft
            if (draftToSave == current.review && current.phase == RecallPhaseDto.Reviewing) {
                saveStatus = InkSaveStatus.Saved
                return@withLock
            }
            saveStatus = InkSaveStatus.Saving
            try {
                val updated = withContext(Dispatchers.IO) {
                    client.updateRecallReview(
                        current.attemptId,
                        UpdateRecallReviewRequestDto(
                            expectedRevision = current.revision,
                            review = draftToSave,
                        ),
                    )
                }
                activeAttempt = updated
                saveStatus = InkSaveStatus.Saved
            } catch (c: CancellationException) {
                throw c
            } catch (e: Exception) {
                handleWriteError(e)
            }
        }
    }

    fun openCommitPreview(defaultCorrectionTitle: String) {
        if (!isRevealedOrReviewing) return
        if (reviewDraft.correctionDocTitle.isBlank()) {
            reviewDraft = reviewDraft.copy(
                correctionDocTitle = defaultCorrectionTitle,
                correctionDocBody = reviewDraft.correctionDocBody.ifBlank { buildCorrectionMarkdown(reviewDraft) },
            )
        }
        showCommitDialog = true
    }

    fun dismissCommitPreview() {
        showCommitDialog = false
    }

    fun commitToVault(savedNotice: String) {
        showCommitDialog = false
        reviewSaveJob?.cancel()
        scope.launch {
            busy = true
            errorMessage = null
            try {
                persistReviewDraftLocked()
                val res = writeMutex.withLock {
                    val latest = activeAttempt ?: return@withLock null
                    val sid = internalSession?.takeIf {
                        it.materialId == latest.materialId && it.sourceHash == latest.sourceHash
                    }?.sessionId
                    withContext(Dispatchers.IO) {
                        withLivePdfSource(client, material) { stagedPath ->
                            client.commitRecallReview(
                                attemptId = latest.attemptId,
                                sessionId = sid,
                                request = CommitRecallReviewRequestDto(
                                    expectedRevision = latest.revision,
                                    recheckStagedPath = stagedPath,
                                ),
                            )
                        }
                    }
                }
                if (res != null) {
                    commitResult = res
                    val reloaded = withContext(Dispatchers.IO) {
                        client.loadRecall(res.receipt.attemptId, includeInk = true)
                    }
                    activeAttempt = reloaded
                    strokes = reloaded.strokes
                    reviewDraft = reloaded.review
                    onVaultChanged(res)
                    onNotify(savedNotice)
                    refreshHistory()
                }
            } catch (c: CancellationException) {
                throw c
            } catch (e: Exception) {
                handleWriteError(e)
            } finally {
                busy = false
            }
        }
    }

    fun copyInkToCanvas(copiedNotice: String) {
        val current = activeAttempt ?: return
        if (current.phase != RecallPhaseDto.Saved) return
        scope.launch {
            busy = true
            errorMessage = null
            try {
                withContext(Dispatchers.IO) {
                    client.copyRecallInkToCanvas(
                        pageId = current.ownerPageId,
                        attemptId = current.attemptId,
                        title = current.question.ifBlank { null },
                    )
                }
                onVaultChanged(null)
                onNotify(copiedNotice)
            } catch (c: CancellationException) {
                throw c
            } catch (e: Exception) {
                errorMessage = e.message
            } finally {
                busy = false
            }
        }
    }

    fun repracticeCurrentScope() {
        val current = activeAttempt ?: return
        setupRangeText = formatInitialRanges(current.scope.pageRanges)
        setupQuestion = current.question
        startNewRecall(previousAttemptId = current.attemptId)
    }

    fun requestDeleteSavedRecord() {
        if (isSaved) showDeleteRecordConfirm = true
    }

    fun dismissDeleteSavedRecord() {
        showDeleteRecordConfirm = false
    }

    fun confirmDeleteSavedRecord() {
        showDeleteRecordConfirm = false
        val current = activeAttempt ?: return
        if (current.phase != RecallPhaseDto.Saved) return
        scope.launch {
            busy = true
            try {
                withContext(Dispatchers.IO) {
                    client.deleteRecallRecord(current.ownerPageId, current.attemptId)
                }
                activeAttempt = null
                onVaultChanged(null)
                refreshHistory()
            } catch (c: CancellationException) {
                throw c
            } catch (e: Exception) {
                errorMessage = e.message
            } finally {
                busy = false
            }
        }
    }

    fun backToSetupList() {
        scope.launch {
            flushAllPendingWrites()
            timerJob?.cancel()
            activeAttempt = null
            refreshHistory()
        }
    }

    // M6 Optional AI Recall Evaluation flow
    fun toggleEvidenceParagraph(pageIndex: Int, paragraph: PdfParagraph) {
        if (!isRevealedOrReviewing) return
        val key = "e${pageIndex}_${paragraph.paragraphId}"
        val next = selectedEvidenceParagraphs.toMutableMap()
        if (next.containsKey(key)) {
            next.remove(key)
        } else {
            next[key] = RecallEvidenceParagraphInputDto(
                evidenceId = key,
                pageIndex = pageIndex,
                paragraphId = paragraph.paragraphId,
                text = paragraph.text,
            )
        }
        selectedEvidenceParagraphs = next
        aiManifest = null
    }

    fun addSourceCropFromCurrentPage(rect: NormalizedRectDto) {
        if (!isRevealedOrReviewing) return
        val pageIdx = activeSourcePageIndex
        scope.launch {
            val rendered = sourcePageBitmap ?: renderOriginalSourceBitmap(pageIdx, 1280) ?: return@launch
            val cropped = withContext(Dispatchers.IO) {
                cropPdfBitmapToPngBase64(rendered.bitmap, rect, maxLongEdge = 1280)
            } ?: return@launch
            val id = "crop_${pageIdx + 1}_${selectedSourceCrops.size + 1}"
            selectedSourceCrops = selectedSourceCrops + RecallSourceCropInputDto(
                evidenceId = id,
                pageIndex = pageIdx,
                rect = rect,
                widthPx = cropped.widthPx,
                heightPx = cropped.heightPx,
                mimeType = cropped.mimeType,
                imageBase64 = cropped.imageBase64,
            )
            aiManifest = null
        }
    }

    fun removeSourceCrop(evidenceId: String) {
        selectedSourceCrops = selectedSourceCrops.filterNot { it.evidenceId == evidenceId }
        aiManifest = null
    }

    fun openAiCompareDialog(outputLanguageHint: String? = null) {
        if (!isRevealedOrReviewing) return
        showAiPreviewDialog = true
        aiErrorCode = null
        aiErrorDetail = null
        aiManifest = null
        scope.launch {
            val cfg = withContext(Dispatchers.IO) {
                runCatching { client.getRouterConfig() }.getOrNull()
            }
            val list = cfg?.providers.orEmpty()
            aiProviders = list
            val needsVision = strokes.isNotEmpty() || selectedSourceCrops.isNotEmpty()
            val preferredId = when {
                selectedAiProviderId != null && list.any { it.id == selectedAiProviderId } -> selectedAiProviderId
                needsVision && cfg != null && cfg.defaultVisionProvider.isNotBlank() && list.any { it.id == cfg.defaultVisionProvider } -> cfg.defaultVisionProvider
                cfg != null && cfg.defaultTextProvider.isNotBlank() && list.any { it.id == cfg.defaultTextProvider } -> cfg.defaultTextProvider
                else -> list.firstOrNull()?.id
            }
            selectedAiProviderId = preferredId
            if (preferredId != null && (selectedEvidenceParagraphs.isNotEmpty() || selectedSourceCrops.isNotEmpty())) {
                prepareAiPreview(outputLanguageHint)
            }
        }
    }

    fun selectAiProvider(providerId: String, outputLanguageHint: String? = null) {
        selectedAiProviderId = providerId
        aiErrorCode = null
        aiErrorDetail = null
        aiManifest = null
        if (selectedEvidenceParagraphs.isNotEmpty() || selectedSourceCrops.isNotEmpty()) {
            prepareAiPreview(outputLanguageHint)
        }
    }

    fun prepareAiPreview(outputLanguageHint: String? = null) {
        val current = activeAttempt ?: return
        val providerId = selectedAiProviderId ?: return
        if (selectedEvidenceParagraphs.isEmpty() && selectedSourceCrops.isEmpty()) {
            aiManifest = null
            return
        }
        aiJob?.cancel()
        aiJob = scope.launch {
            aiPreparing = true
            aiErrorCode = null
            aiErrorDetail = null
            aiManifest = null
            try {
                val session = ensureReaderSession(current.sourceHash)
                val req = PrepareRecallEvaluationRequestDto(
                    attemptId = current.attemptId,
                    sessionId = session.sessionId,
                    providerId = providerId,
                    evidenceParagraphs = selectedEvidenceParagraphs.values.toList(),
                    sourceCrops = selectedSourceCrops,
                    outputLanguageHint = outputLanguageHint,
                )
                val manifest = withContext(Dispatchers.IO) {
                    client.prepareRecallEvaluation(req)
                }
                if (activeAttempt?.attemptId == current.attemptId && activeAttempt?.answerHash == current.answerHash) {
                    aiManifest = manifest
                }
            } catch (c: CancellationException) {
                throw c
            } catch (e: Exception) {
                aiErrorCode = (e as? ReaderException)?.code ?: "failed"
                aiErrorDetail = e.message
            } finally {
                aiPreparing = false
            }
        }
    }

    fun executeAiEvaluation() {
        val current = activeAttempt ?: return
        val manifest = aiManifest ?: return
        val expectedAttemptId = current.attemptId
        val expectedAnswerHash = current.answerHash
        val reqId = "reval_${studyId()}"
        aiActiveRequestId = reqId
        aiJob?.cancel()
        aiJob = scope.launch {
            aiEvaluating = true
            aiErrorCode = null
            aiErrorDetail = null
            try {
                // Flush pending manual edits first so manual review is safely persisted before AI run
                reviewSaveJob?.cancel()
                persistReviewDraftLocked()
                val updated = withContext(Dispatchers.IO) {
                    client.evaluateRecall(
                        ExecuteRecallEvaluationRequestDto(
                            attemptId = expectedAttemptId,
                            requestId = reqId,
                            previewToken = manifest.previewToken,
                        ),
                    )
                }
                // Discard stale / cross-attempt results strictly!
                if (activeAttempt?.attemptId == expectedAttemptId &&
                    activeAttempt?.answerHash == expectedAnswerHash
                ) {
                    activeAttempt = updated
                    reviewDraft = updated.review
                    aiManifest = null
                    showAiPreviewDialog = false
                    compactTab = RecallCompactTab.Compare
                }
            } catch (c: CancellationException) {
                throw c
            } catch (e: Exception) {
                val code = (e as? ReaderException)?.code ?: "failed"
                if (code != "cancelled") {
                    aiErrorCode = code
                    aiErrorDetail = e.message
                    aiManifest = null
                }
                // Reload latest attempt so revision/phase match cleanly while preserving manual findings
                runCatching {
                    val reloaded = withContext(Dispatchers.IO) {
                        client.loadRecall(expectedAttemptId, includeInk = true)
                    }
                    if (activeAttempt?.attemptId == expectedAttemptId) {
                        activeAttempt = reloaded
                        reviewDraft = reloaded.review
                    }
                }
            } finally {
                if (aiActiveRequestId == reqId) aiActiveRequestId = null
                aiEvaluating = false
            }
        }
    }

    fun cancelAiEvaluation() {
        val activeId = aiActiveRequestId
        aiActiveRequestId = null
        aiJob?.cancel()
        aiPreparing = false
        aiEvaluating = false
        if (activeId != null) {
            scope.launch(Dispatchers.IO) {
                runCatching { client.cancelStudyTask(activeId) }
            }
        }
    }

    fun dismissAiPreviewDialog() {
        if (aiEvaluating) {
            cancelAiEvaluation()
        }
        showAiPreviewDialog = false
    }

    fun adoptAiSuggestion(suggestion: RecallFindingDto) {
        if (!isRevealedOrReviewing) return
        val adopted = suggestion.copy(
            source = RecallFindingSourceDto.AiAdopted,
            accepted = true,
            cardDraft = suggestion.cardDraft?.copy(selected = true),
        )
        mutateReviewDraft { draft ->
            val updated = draft.copy(
                findings = draft.findings.filterNot { it.findingId == adopted.findingId } + adopted,
            )
            autoFillCorrectionBodyIfEnabled(updated)
        }
    }

    fun adoptEditedAiSuggestion(
        originalFindingId: String,
        kind: RecallFindingKindDto,
        pageIndex: Int?,
        excerpt: String?,
        anchor: PdfAnchorInput?,
        explanation: String,
        correction: String,
        createCard: Boolean,
        cardFront: String,
        cardBack: String,
    ) {
        if (!isRevealedOrReviewing) return
        val orig = activeAttempt?.evaluation?.findings?.firstOrNull { it.findingId == originalFindingId }
        val edited = RecallFindingDto(
            findingId = originalFindingId,
            kind = kind,
            source = RecallFindingSourceDto.AiEdited,
            evidenceIds = orig?.evidenceIds.orEmpty(),
            evidencePageIndex = pageIndex ?: orig?.evidencePageIndex,
            evidenceExcerpt = excerpt ?: orig?.evidenceExcerpt,
            evidenceAnchor = anchor,
            answerParts = orig?.answerParts.orEmpty(),
            explanation = explanation.trim(),
            correction = correction.trim(),
            accepted = true,
            cardDraft = if (createCard && cardFront.isNotBlank() && cardBack.isNotBlank()) {
                RecallCardDraftDto(front = cardFront.trim(), back = cardBack.trim(), selected = true, targetAnchor = anchor)
            } else null,
        )
        mutateReviewDraft { draft ->
            val updated = draft.copy(
                findings = draft.findings.filterNot { it.findingId == edited.findingId } + edited,
            )
            autoFillCorrectionBodyIfEnabled(updated)
        }
    }

    fun ignoreAiSuggestion(findingId: String) {
        ignoredAiFindingIds = ignoredAiFindingIds + findingId
    }

    internal suspend fun renderOriginalSourceBitmap(pageIndex: Int, widthPx: Int = 1280): PdfRenderedPage? {
        val current = activeAttempt ?: return null
        val session = runCatching { ensureReaderSession(current.sourceHash) }.getOrNull() ?: return null
        val renderer = ensureRenderSession(session) ?: return null
        return withContext(Dispatchers.IO) {
            runCatching { renderer.renderPage(pageIndex, widthPx) }.getOrNull()
        }
    }

    private suspend fun ensureReaderSession(expectedHash: String?): ReaderSessionDto = readerMutex.withLock {
        val existing = internalSession
        if (existing != null && (expectedHash == null || existing.sourceHash == expectedHash)) {
            return@withLock existing
        }
        closeSessionsLocked()
        val opened = withContext(Dispatchers.IO) {
            openPlatformPdfReader(client, material, expectedHash = expectedHash)
        }
        internalSession = opened
        opened
    }

    private suspend fun ensureRenderSession(session: ReaderSessionDto): PdfRenderSession? = readerMutex.withLock {
        if (renderSession != null && internalSession?.sessionId == session.sessionId) {
            return@withLock renderSession
        }
        renderSession?.close()
        renderSession = withContext(Dispatchers.IO) {
            runCatching { openPdfRenderSession(session.renderPath) }.getOrNull()
        }
        renderSession
    }

    private suspend fun closeSessionsLocked() {
        val r = renderSession
        val s = internalSession
        renderSession = null
        internalSession = null
        withContext(NonCancellable + Dispatchers.IO) {
            runCatching { r?.close() }
            if (s != null) runCatching { client.closePdfReader(s.sessionId) }
        }
    }

    private suspend fun flushAllPendingWrites() {
        textSaveJob?.cancel()
        reviewSaveJob?.cancel()
        if (activeAttempt?.phase == RecallPhaseDto.Answering) {
            persistAnswerTextLocked()
        } else if (isRevealedOrReviewing) {
            persistReviewDraftLocked()
        }
    }

    private fun handleWriteError(error: Exception) {
        val code = (error as? ReaderException)?.code
        if (code == "conflict") {
            revisionConflict = true
        }
        saveStatus = InkSaveStatus.Retry
        errorMessage = error.message
    }

    fun stop(cleanupScope: CoroutineScope): Job {
        val activeReq = aiActiveRequestId
        aiActiveRequestId = null
        aiJob?.cancel()
        timerJob?.cancel()
        textSaveJob?.cancel()
        reviewSaveJob?.cancel()
        sourceLoadJob?.cancel()
        scope.cancel()
        val r = renderSession
        val s = internalSession
        renderSession = null
        internalSession = null
        return cleanupScope.launch(Dispatchers.IO) {
            if (activeReq != null) runCatching { client.cancelStudyTask(activeReq) }
            runCatching { r?.close() }
            if (s != null) runCatching { client.closePdfReader(s.sessionId) }
        }
    }
}

internal fun formatInitialRanges(ranges: List<PageRangeDto>): String {
    if (ranges.isEmpty()) return "1"
    return ranges.joinToString(", ") { r ->
        if (r.startPage == r.endPage) "${r.startPage + 1}" else "${r.startPage + 1}-${r.endPage + 1}"
    }
}

internal fun parsePageRangesInput(input: String, totalPages: Int?): List<PageRangeDto>? {
    val trimmed = input.trim()
    if (trimmed.isEmpty()) return null
    val parts = trimmed.split(',', '，', ';', ' ').map { it.trim() }.filter { it.isNotEmpty() }
    if (parts.isEmpty()) return null
    val out = mutableListOf<PageRangeDto>()
    for (part in parts) {
        val bounds = part.split('-', '–', '~').map { it.trim() }
        if (bounds.size == 1) {
            val p = bounds[0].toIntOrNull() ?: return null
            if (p < 1 || (totalPages != null && p > totalPages)) return null
            out.add(PageRangeDto(p - 1, p - 1))
        } else if (bounds.size == 2) {
            val s = bounds[0].toIntOrNull() ?: return null
            val e = bounds[1].toIntOrNull() ?: return null
            if (s < 1 || e < s || (totalPages != null && e > totalPages)) return null
            out.add(PageRangeDto(s - 1, e - 1))
        } else {
            return null
        }
    }
    return out
}

private fun strokeHitsPoint(stroke: PdfInkStrokeDto, cx: Float, cy: Float, radius: Float): Boolean {
    val pts = stroke.points
    if (pts.isEmpty()) return false
    val reach = radius + stroke.baseWidth * 0.5f
    if (pts.size == 1) return hypot(pts[0].x - cx, pts[0].y - cy) <= reach
    for (i in 1 until pts.size) {
        val a = pts[i - 1]
        val b = pts[i]
        val vx = b.x - a.x
        val vy = b.y - a.y
        val len2 = vx * vx + vy * vy
        val t = if (len2 > 0f) (((cx - a.x) * vx + (cy - a.y) * vy) / len2).coerceIn(0f, 1f) else 0f
        val dx = cx - (a.x + t * vx)
        val dy = cy - (a.y + t * vy)
        if (dx * dx + dy * dy <= reach * reach) return true
    }
    return false
}

private fun currentTimeMillisCompat(): Long = System.currentTimeMillis()
