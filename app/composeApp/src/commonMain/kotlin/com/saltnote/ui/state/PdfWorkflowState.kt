package com.saltnote.ui.state

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.saltnote.bridge.CardReviewEdit
import com.saltnote.bridge.GenerationOverride
import com.saltnote.bridge.MaterialItemViewDto
import com.saltnote.bridge.PdfPageText
import com.saltnote.bridge.ProviderConfigDto
import com.saltnote.bridge.SaltNoteClient
import com.saltnote.bridge.SectionReviewEdit
import com.saltnote.bridge.StartPdfWorkflowRequest
import com.saltnote.bridge.StudyDraftBundle
import com.saltnote.bridge.StudyDraftCard
import com.saltnote.bridge.StudyDraftNote
import com.saltnote.bridge.StudyDraftParams
import com.saltnote.bridge.StudyDraftSection
import com.saltnote.bridge.WorkflowCommitResult
import com.saltnote.bridge.WorkflowDefinition
import com.saltnote.bridge.WorkflowException
import com.saltnote.bridge.WorkflowProgressListener
import com.saltnote.bridge.WorkflowReviewUpdate
import com.saltnote.bridge.WorkflowRun
import com.saltnote.bridge.WorkflowRunStatus
import com.saltnote.ui.platform.MaterialFileTooLargeException
import com.saltnote.ui.platform.deleteStagedMaterialFile
import com.saltnote.ui.platform.stageMaterialSourceFile
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.contentOrNull

private val workflowConfigJson = Json { encodeDefaults = true }
private const val ExtractNode = "pdf.extract"
private const val DraftNode = "study.draft"

internal val WorkflowRunStatus.isRunning: Boolean
    get() = this == WorkflowRunStatus.Extracting || this == WorkflowRunStatus.Generating || this == WorkflowRunStatus.Committing

internal val WorkflowRunStatus.isRecoverable: Boolean
    get() = this != WorkflowRunStatus.Committed

class PdfWorkflowState internal constructor(
    initialClient: SaltNoteClient,
    private val onCommitted: (SaltNoteClient, WorkflowCommitResult) -> Unit,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var client: SaltNoteClient? = initialClient
    private var vaultGeneration = 0L
    private var monitor: Job? = null
    private var listing: Job? = null
    private var operationJob: Job? = null
    private val activeRuns = mutableSetOf<String>()
    private var readerSourceHash: String? = null

    val sourcePreview = PdfSourcePreviewState(scope)
    val draftPreview = PdfSourcePreviewState(scope)

    var isOpen by mutableStateOf(false)
        private set
    var configuring by mutableStateOf(true)
        private set
    var material by mutableStateOf<MaterialItemViewDto?>(null)
        private set
    var templates by mutableStateOf<List<WorkflowDefinition>>(emptyList())
        private set
    var selectedTemplate by mutableStateOf<WorkflowDefinition?>(null)
        private set
    var templateName by mutableStateOf("")
    var pageRange by mutableStateOf("")
    var params by mutableStateOf(StudyDraftParams())
    var providerId by mutableStateOf<String?>(null)
    var providers by mutableStateOf<List<ProviderConfigDto>>(emptyList())
        private set
    var runId by mutableStateOf<String?>(null)
        private set
    var run by mutableStateOf<WorkflowRun?>(null)
        private set
    var extractedPages by mutableStateOf<List<PdfPageText>>(emptyList())
        private set
    var review by mutableStateOf<StudyDraftBundle?>(null)
        private set
    var choosingReaderRun by mutableStateOf(false)
        private set
    var availableRuns by mutableStateOf<List<WorkflowRun>>(emptyList())
        private set
    var pendingMaterialIds by mutableStateOf<Set<String>>(emptySet())
        private set
    var busy by mutableStateOf(false)
        private set
    var committing by mutableStateOf(false)
        private set
    var errorCode by mutableStateOf<String?>(null)
        private set
    var receipt by mutableStateOf<WorkflowCommitResult?>(null)
        private set

    val dirty: Boolean get() = review != run?.draftBundle
    val draftRevision: UInt? get() = run?.draftRevision
    val selectedProvider: ProviderConfigDto? get() = providers.firstOrNull { it.id == providerId }
    val canGenerate: Boolean get() = selectedProvider != null && (params.includeNotes || params.includeCards)
    val canCommit: Boolean get() = review?.let { draft ->
        (draft.note?.let { it.selected && it.sections.any { section -> section.selected } } == true) ||
            draft.cards.any { it.selected }
    } == true

    internal fun bindClient(next: SaltNoteClient?) {
        val previous = client
        val runs = (activeRuns + listOfNotNull(runId.takeIf { run?.status?.isRunning == true })).toList()
        client = next
        vaultGeneration++
        monitor?.cancel()
        listing?.cancel()
        operationJob?.cancel()
        activeRuns.clear()
        sourcePreview.close()
        clearWorkspace()
        pendingMaterialIds = emptySet()
        if (previous != null && runs.isNotEmpty()) {
            scope.launch(start = CoroutineStart.UNDISPATCHED) {
                withContext(NonCancellable + Dispatchers.IO) {
                    for (id in runs) {
                        runCatching {
                            if (previous.getWorkflowRun(id).status.isRunning) previous.cancelWorkflow(id)
                        }
                    }
                }
            }
        }
    }

    internal fun dispose() {
        bindClient(null)
        scope.cancel()
    }

    private fun clearWorkspace() {
        isOpen = false
        configuring = true
        material = null
        run = null
        runId = null
        templates = emptyList()
        selectedTemplate = null
        templateName = ""
        pageRange = ""
        params = StudyDraftParams()
        providers = emptyList()
        providerId = null
        extractedPages = emptyList()
        review = null
        availableRuns = emptyList()
        readerSourceHash = null
        choosingReaderRun = false
        busy = false
        committing = false
        errorCode = null
        receipt = null
        draftPreview.close()
    }

    internal fun refreshPendingRuns() {
        val source = client ?: return
        val generation = vaultGeneration
        listing?.cancel()
        listing = scope.launch {
            val runs = withContext(Dispatchers.IO) { runCatching { source.listWorkflowRuns() }.getOrNull() }
            ensureActive()
            if (isCurrent(source, generation) && runs != null) applyRunList(runs)
        }
    }

    private fun applyRunList(runs: List<WorkflowRun>) {
        val recoverable = runs.filter { it.status.isRecoverable }
        val currentId = material?.material?.materialId
        pendingMaterialIds = recoverable.mapTo(mutableSetOf()) { it.materialId }
        val hash = readerSourceHash
        availableRuns = recoverable.filter { it.materialId == currentId && (hash == null || it.sourceHash == hash) }
    }

    fun open(
        item: MaterialItemViewDto,
        resumeLatest: Boolean = false,
        initialPageRange: String? = null,
        readerSourceHash: String? = null,
    ) {
        if (client == null || item.material.kind != "pdf" || busy || committing) return
        if (isOpen && material?.material?.materialId == item.material.materialId) return
        monitor?.cancel()
        clearWorkspace()
        material = item
        this.readerSourceHash = readerSourceHash
        isOpen = true
        operation { source, generation ->
            val (saved, config, runs) = withContext(Dispatchers.IO) {
                Triple(source.listWorkflowTemplates(), source.getRouterConfig(), source.listWorkflowRuns())
            }
            templates = saved
            saved.firstOrNull()?.let(::selectTemplate)
            providers = config.providers.filter { it.model.isNotBlank() }
            providerId = providers.firstOrNull { it.id == config.defaultTextProvider }?.id ?: providers.firstOrNull()?.id
            applyRunList(runs)
            if (initialPageRange != null) {
                pageRange = initialPageRange
                choosingReaderRun = availableRuns.isNotEmpty()
            }
            if (resumeLatest) {
                val savedRun = availableRuns.firstOrNull { it.status == WorkflowRunStatus.ReadyForReview }
                    ?: availableRuns.firstOrNull()
                if (savedRun != null) loadSavedRun(source, generation, savedRun.runId)
            }
        }
    }

    fun startNewReaderRun() { choosingReaderRun = false }

    fun close() {
        if (busy || committing) return
        if (dirty && run?.status == WorkflowRunStatus.ReadyForReview) {
            operation { source, _ ->
                persistReview(source)
                hide()
            }
        } else {
            hide()
        }
    }

    private fun hide() {
        isOpen = false
        draftPreview.close()
    }

    fun selectTemplate(template: WorkflowDefinition) {
        selectedTemplate = template
        templateName = template.name.takeUnless { template.isBuiltin }.orEmpty()
        val settings = template.nodes.first { it.nodeType == DraftNode }.params
        params = workflowConfigJson.decodeFromJsonElement(StudyDraftParams.serializer(), settings)
        if (readerSourceHash == null) {
            pageRange = template.nodes.first { it.nodeType == ExtractNode }.params.jsonObject["page_range"]
                ?.jsonPrimitive?.contentOrNull.orEmpty()
        }
    }

    fun saveTemplate(clone: Boolean) {
        val template = selectedTemplate ?: return
        if (templateName.isBlank()) return
        val definition = configuredDefinition(template).copy(
            name = templateName.trim(),
            // Rust assigns a fresh ID for a built-in-origin definition.
            isBuiltin = clone || template.isBuiltin,
        )
        operation { source, _ ->
            val saved = withContext(Dispatchers.IO) { source.saveWorkflowTemplate(definition) }
            templates = templates.filterNot { it.templateId == saved.templateId } + saved
            selectTemplate(saved)
        }
    }

    fun deleteTemplate() {
        val template = selectedTemplate?.takeUnless { it.isBuiltin } ?: return
        operation { source, _ ->
            withContext(Dispatchers.IO) { source.deleteWorkflowTemplate(template.templateId) }
            templates = templates.filterNot { it.templateId == template.templateId }
            templates.firstOrNull()?.let(::selectTemplate)
        }
    }

    private fun configuredDefinition(template: WorkflowDefinition): WorkflowDefinition = template.copy(
        nodes = template.nodes.map { node ->
            when (node.nodeType) {
                ExtractNode -> node.copy(params = buildJsonObject {
                    pageRange.trim().takeIf { it.isNotEmpty() }?.let { put("page_range", JsonPrimitive(it)) }
                })
                DraftNode -> node.copy(params = workflowConfigJson.encodeToJsonElement(StudyDraftParams.serializer(), params))
                else -> node
            }
        },
    )

    fun start() {
        val item = material ?: return
        val template = selectedTemplate ?: return
        val provider = selectedProvider ?: return
        val request = StartPdfWorkflowRequest(
            materialId = item.material.materialId,
            definition = configuredDefinition(template),
            providerId = provider.id,
            sourceIsPrivate = item.pageIsPrivate,
        )
        operation { source, generation ->
            val progress = ProgressSignal()
            val requestJob = currentCoroutineContext().job
            val id = withContext(NonCancellable) {
                val started = withContext(Dispatchers.IO) {
                    val staged = item.localUriOrPath?.let { stageMaterialSourceFile(it, item.material.fileExt) }
                    try {
                        requestJob.ensureActive()
                        source.startPdfWorkflow(request, staged?.first, progress.listener)
                    } finally {
                        // Rust opens the staging file before returning from start.
                        if (staged?.second == true) deleteStagedMaterialFile(staged.first)
                    }
                }
                if (!isCurrent(source, generation)) withContext(Dispatchers.IO) { source.cancelWorkflow(started) }
                started
            }
            if (!isCurrent(source, generation)) return@operation
            runId = id
            run = null
            review = null
            receipt = null
            extractedPages = emptyList()
            draftPreview.close()
            configuring = false
            watch(source, generation, id, progress)
        }
    }

    fun resume(id: String) = operation { source, generation -> loadSavedRun(source, generation, id) }

    private suspend fun loadSavedRun(source: SaltNoteClient, generation: Long, id: String) {
        val (resumed, pages) = withContext(Dispatchers.IO) { readRun(source, id) }
        choosingReaderRun = false
        monitor?.cancel()
        runId = id
        receipt = null
        review = null
        draftPreview.close()
        configuring = false
        applyRun(resumed, pages)
        val template = templates.firstOrNull { it.templateId == resumed.templateId } ?: resumed.definitionSnapshot
        selectedTemplate = template
        templateName = template.name.takeUnless { template.isBuiltin }.orEmpty()
        pageRange = resumed.input.pageRange.orEmpty()
        params = resumed.input.draftParams
        providerId = resumed.input.providerId
        if (resumed.status.isRunning) watch(source, generation, id, ProgressSignal())
    }

    fun configure() {
        if (!busy && !committing && run?.status?.isRunning != true) configuring = true
    }

    fun returnToRun() {
        if (run != null) configuring = false
    }

    val canRetry: Boolean
        get() {
            val current = run ?: return false
            return current.status in setOf(
                WorkflowRunStatus.Failed, WorkflowRunStatus.Cancelled, WorkflowRunStatus.Interrupted, WorkflowRunStatus.ReadyForReview,
            ) && (current.status == WorkflowRunStatus.Interrupted || extractedPages.any { it.paragraphs.isNotEmpty() }) &&
                (current.warningPages == null || current.input.confirmedPageIndices != null) &&
                current.templateId == selectedTemplate?.templateId && current.input.pageRange.orEmpty() == pageRange.trim()
        }

    fun retry() {
        val provider = selectedProvider ?: return
        if (!canRetry) return
        val overrides = GenerationOverride(provider.id, params)
        continueRun { source, id, progress -> source.retryWorkflowGeneration(id, overrides, progress) }
    }

    fun confirmPartialExtraction() {
        val pages = run?.warningPages?.availablePageIndices ?: return
        continueRun { source, id, progress -> source.confirmPartialExtraction(id, pages, progress) }
    }

    private fun continueRun(action: (SaltNoteClient, String, WorkflowProgressListener) -> Unit) {
        val id = runId ?: return
        operation { source, generation ->
            val progress = ProgressSignal()
            val requestJob = currentCoroutineContext().job
            withContext(NonCancellable) {
                withContext(Dispatchers.IO) {
                    requestJob.ensureActive()
                    action(source, id, progress.listener)
                }
                if (!isCurrent(source, generation)) withContext(Dispatchers.IO) { source.cancelWorkflow(id) }
            }
            if (!isCurrent(source, generation)) return@operation
            activeRuns.add(id)
            configuring = false
            val loaded = withContext(Dispatchers.IO) { readRun(source, id) }
            if (!isCurrent(source, generation)) return@operation
            // Generation may complete before the first read. Use its new draft even in that case.
            review = null
            draftPreview.close()
            applyRun(loaded.first, loaded.second)
            watch(source, generation, id, progress)
        }
    }

    fun cancel() {
        val id = runId ?: return
        operation { source, generation ->
            withContext(Dispatchers.IO) { source.cancelWorkflow(id) }
            if (isCurrent(source, generation)) watch(source, generation, id, ProgressSignal())
        }
    }

    fun discard() {
        val id = runId ?: return
        operation { source, _ ->
            withContext(Dispatchers.IO) { source.discardWorkflowRun(id) }
            monitor?.cancel()
            activeRuns.remove(id)
            runId = null
            run = null
            review = null
            receipt = null
            extractedPages = emptyList()
            draftPreview.close()
            configuring = true
            refreshPendingRuns()
        }
    }

    fun editTitle(value: String) = editNote { it.copy(title = value) }
    fun selectNote(value: Boolean) = editNote { it.copy(selected = value) }

    private fun editNote(edit: (StudyDraftNote) -> StudyDraftNote) {
        if (busy || committing) return
        val draft = review ?: return
        review = draft.copy(note = draft.note?.let(edit))
    }

    fun editSection(index: Int, edit: (StudyDraftSection) -> StudyDraftSection) = editNote { note ->
        note.copy(sections = note.sections.mapIndexed { i, section -> if (i == index) edit(section) else section })
    }

    fun editCard(index: Int, edit: (StudyDraftCard) -> StudyDraftCard) {
        if (busy || committing) return
        val draft = review ?: return
        review = draft.copy(cards = draft.cards.mapIndexed { i, card -> if (i == index) edit(card) else card })
    }

    fun saveReview() = operation { source, _ -> persistReview(source) }

    private suspend fun persistReview(source: SaltNoteClient): WorkflowRun {
        val current = checkNotNull(run)
        val draft = review ?: return current
        if (!dirty) return current
        val original = checkNotNull(current.draftBundle)
        val note = draft.note
        val update = WorkflowReviewUpdate(
            noteTitle = note?.title?.takeIf { it != original.note?.title },
            noteSelected = note?.selected?.takeIf { it != original.note?.selected },
            sections = note?.sections.orEmpty().mapIndexedNotNull { i, section ->
                val before = original.note?.sections?.get(i)
                if (section == before) null else SectionReviewEdit(i, section.heading, section.bodyMarkdown, section.selected)
            },
            cards = draft.cards.mapIndexedNotNull { i, card ->
                if (card == original.cards[i]) null else CardReviewEdit(i, card.front, card.back, card.selected)
            },
        )
        val updated = withContext(Dispatchers.IO) { source.updateWorkflowReview(current.runId, current.draftRevision, update) }
        if (source === client && runId == current.runId) {
            run = updated
            review = updated.draftBundle
        }
        return updated
    }

    fun commit() {
        if (run == null || (run?.status != WorkflowRunStatus.Committed && !canCommit)) return
        operation { source, generation ->
            committing = true
            val current = persistReview(source)
            if (!isCurrent(source, generation)) return@operation
            val result = withContext(Dispatchers.IO) {
                source.commitWorkflowReview(current.runId, current.draftRevision)
            }
            if (!isCurrent(source, generation)) return@operation
            receipt = result
            run = current.copy(status = WorkflowRunStatus.Committed, commitReceipt = result.receipt)
            draftPreview.close()
            activeRuns.remove(current.runId)
            refreshPendingRuns()
            onCommitted(source, result)
        }
    }

    fun jumpToCitation(paragraphId: String) {
        val page = extractedPages.firstOrNull { item -> item.paragraphs.any { it.paragraphId == paragraphId } } ?: return
        draftPreview.showCitation(page.pageIndex, paragraphId)
    }

    private fun applyRun(loaded: WorkflowRun, pages: List<PdfPageText>) {
        val previous = run
        if (review == null || !dirty || previous?.runId != loaded.runId) review = loaded.draftBundle
        run = loaded
        extractedPages = pages
        if (loaded.status == WorkflowRunStatus.ReadyForReview && isOpen && !draftPreview.isOpen) {
            val source = client ?: return
            val item = material ?: return
            draftPreview.openDraft(source, item, loaded.snapshotFilePath, pages)
        }
    }

    private class ProgressSignal {
        val changes = Channel<Unit>(Channel.CONFLATED)
        val listener = WorkflowProgressListener { _, _, _ -> changes.trySend(Unit) }
    }

    private fun watch(source: SaltNoteClient, generation: Long, id: String, progress: ProgressSignal) {
        monitor?.cancel()
        activeRuns.add(id)
        monitor = scope.launch {
            try {
                while (isCurrent(source, generation) && runId == id) {
                    val (loaded, pages) = withContext(Dispatchers.IO) { readRun(source, id) }
                    if (!isCurrent(source, generation) || runId != id) break
                    applyRun(loaded, pages)
                    if (!loaded.status.isRunning) {
                        activeRuns.remove(id)
                        refreshPendingRuns()
                        break
                    }
                    withTimeoutOrNull(750) { progress.changes.receive() }
                }
            } catch (error: Exception) {
                ensureActive()
                if (isCurrent(source, generation)) errorCode = error.workflowCode()
            } finally {
                progress.changes.close()
            }
        }
    }

    private fun readRun(source: SaltNoteClient, id: String): Pair<WorkflowRun, List<PdfPageText>> {
        val loaded = source.getWorkflowRun(id)
        val pages = if (loaded.status.isRunning) emptyList() else source.getWorkflowExtractedPages(id)
        return loaded to pages
    }

    private fun operation(action: suspend (SaltNoteClient, Long) -> Unit) {
        val source = client ?: return
        if (busy || committing) return
        val generation = vaultGeneration
        busy = true
        errorCode = null
        operationJob = scope.launch {
            try {
                action(source, generation)
            } catch (error: Exception) {
                ensureActive()
                if (isCurrent(source, generation)) errorCode = error.workflowCode()
            } finally {
                if (isCurrent(source, generation)) {
                    busy = false
                    committing = false
                }
            }
        }
    }

    private fun isCurrent(source: SaltNoteClient, generation: Long) = client === source && vaultGeneration == generation
}

internal fun Exception.workflowCode(): String = when (this) {
    is WorkflowException -> code
    is MaterialFileTooLargeException -> "budget_exceeded"
    else -> "internal"
}
