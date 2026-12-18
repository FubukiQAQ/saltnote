package com.saltnote.ui.state

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import com.saltnote.bridge.*
import com.saltnote.ui.components.StrokeGeometry
import com.saltnote.ui.platform.withLivePdfSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

internal enum class PdfTool { Browse, Pen, Region, Sticky, Eraser }
internal enum class InkSaveStatus { Saving, Saved, Retry }
internal enum class StudyDraftKind { Excerpt, Flashcard }
internal enum class PdfEditNotice { CitationCopied, Saved, IndexPending }

@OptIn(ExperimentalUuidApi::class)
internal fun studyId(): String = Uuid.random().toString()

internal data class PdfSelection(
    val anchor: PdfAnchorInput,
    val excerpt: String,
    val annotationId: String? = null,
    val paragraphId: String? = null,
)

internal data class StudyDraft(
    val kind: StudyDraftKind,
    val selection: PdfSelection,
    val pageIndex: Int,
    val first: String,
    val second: String,
    val operationId: String = studyId(),
)

private const val INK_BATCH_SIZE = 64
private const val INK_MAX_POINTS = 4096

internal class PdfReaderEdits(
    private val client: SaltNoteClient,
    private val material: MaterialItemViewDto,
    private val work: CoroutineScope,
    private val sessionId: () -> String?,
    private val pageIndex: () -> Int,
    private val contentChanged: (StudyCommitResult?) -> Unit,
) {
    private class AnnotationHandle(var id: String)
    private class StrokeHandle(var stroke: PdfInkStrokeInput)
    private sealed interface History {
        data class Annotation(val handle: AnnotationHandle, val added: Boolean) : History
        data class Ink(val handles: List<StrokeHandle>, val added: Boolean) : History
        data class Update(val handle: AnnotationHandle, val before: PdfAnnotationRecordDto, val after: PdfAnnotationRecordDto) : History
    }
    private data class Batch(val page: Int, val id: String, val strokes: List<PdfInkStrokeInput>)
    private data class PageHistory(val undo: List<History>, val redo: List<History>)

    private val writeLock = Mutex()
    private val pendingStrokes = mutableListOf<PdfInkStrokeInput>()
    private var pendingPage = 0
    private var batch: Batch? = null
    private var debounce: Job? = null
    private var pendingEdit by mutableStateOf<(suspend () -> Unit)?>(null)
    private var sourceWrite: Job? = null
    private var afterWrite by mutableStateOf<(() -> Unit)?>(null)
    private var navigationJob: Job? = null
    private var closing by mutableStateOf(false)
    private val penDown = MutableStateFlow(false)
    private val eraseHits = linkedSetOf<StrokeHandle>()
    private var lastErasePoint: Offset? = null
    private val annotationHandles = mutableMapOf<String, AnnotationHandle>()
    private val strokeHandles = mutableMapOf<String, StrokeHandle>()
    private val history = mutableMapOf<Int, PageHistory>()
    private var undoStack by mutableStateOf<List<History>>(emptyList())
    private var redoStack by mutableStateOf<List<History>>(emptyList())
    private var disclosed = false
    private var citationRetry: Pair<PdfSelection, String>? = null
    private var committedInk by mutableStateOf<List<PdfInkStrokeInput>>(emptyList())
    private var optimisticInk by mutableStateOf<List<PdfInkStrokeInput>>(emptyList())

    var overlay by mutableStateOf<PdfPageOverlayDto?>(null)
        private set
    var overlayFailed by mutableStateOf(false)
        private set
    var tool by mutableStateOf(PdfTool.Browse)
        private set
    var color by mutableStateOf(0xFF006B58L)
    var width by mutableStateOf(5f)
    var selection by mutableStateOf<PdfSelection?>(null)
    var draft by mutableStateOf<StudyDraft?>(null)
        private set
    var sourceIssue by mutableStateOf<ReaderIssue?>(null)
        private set
    var sourceBusy by mutableStateOf(false)
        private set
    var showLocalLinkDisclosure by mutableStateOf(false)
        private set
    var notice by mutableStateOf<PdfEditNotice?>(null)
        private set
    var noticeSequence by mutableStateOf(0)
        private set
    var saveStatus by mutableStateOf(InkSaveStatus.Saved)
        private set
    var navigationBlocked by mutableStateOf(false)
        private set
    var isInking by mutableStateOf(false)
        private set
    val canUndo get() = undoStack.isNotEmpty() && canInteract && !isInking
    val canRedo get() = redoStack.isNotEmpty() && canInteract && !isInking
    val annotations get() = overlay?.annotations.orEmpty()
    val geometry get() = overlay?.geometry
    val visibleInk get() = committedInk + optimisticInk
    val canInteract get() = !closing && !navigationBlocked && afterWrite == null && pendingEdit == null && !sourceBusy

    fun selectTool(value: PdfTool) {
        if (!isInking && canInteract) tool = value
    }

    fun dismissDisclosure() { showLocalLinkDisclosure = false }

    fun showNotice(value: PdfEditNotice) {
        notice = value
        noticeSequence++
    }

    private fun discloseLocalLink() {
        if (!disclosed && material.material.storageMode == "local_link") {
            disclosed = true
            showLocalLinkDisclosure = true
        }
    }

    fun changePage(index: Int) {
        if (undoStack.isEmpty() && redoStack.isEmpty()) history.remove(pageIndex())
        else history[pageIndex()] = PageHistory(undoStack, redoStack)
        overlay = null
        overlayFailed = false
        committedInk = emptyList()
        selection = null
        val previous = history.remove(index)
        undoStack = previous?.undo.orEmpty()
        redoStack = previous?.redo.orEmpty()
    }

    suspend fun loadOverlay(session: String, page: Int, isCurrent: () -> Boolean) = writeLock.withLock {
        try {
            val result = onIo { client.getPdfPageOverlay(session, page) }
            if (isCurrent() && result.sessionId == session && result.pageIndex == page) {
                overlay = result
                committedInk = result.strokes.map { stroke ->
                    PdfInkStrokeInput(stroke.strokeId, stroke.brushKind, stroke.colorArgb, stroke.baseWidth, stroke.coordVersion, stroke.points)
                }
                overlayFailed = false
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            if (isCurrent()) overlayFailed = true
        }
    }

    fun beginOrEndGesture(active: Boolean) {
        if (!active && penDown.value && eraseHits.isNotEmpty()) {
            val hits = eraseHits.toList()
            eraseHits.clear()
            eraseStrokes(hits)
        }
        isInking = active
        penDown.value = active
        lastErasePoint = null
    }

    fun addInk(paths: List<List<StrokeSample>>, geometry: PageGeometryDto) {
        if (sessionId() == null || paths.isEmpty()) return
        discloseLocalLink()
        val strokes = paths.map { samples ->
            val last = samples.lastIndex
            val kept = if (samples.size <= INK_MAX_POINTS) samples else List(INK_MAX_POINTS) { index ->
                samples[(index * last.toDouble() / (INK_MAX_POINTS - 1)).roundToInt()]
            }
            PdfInkStrokeInput(
                studyId(), "pen", color, width, geometry.coordVersion,
                kept.map { PdfInkPoint(it.x.coerceIn(0f, geometry.logicalWidth), it.y.coerceIn(0f, geometry.logicalHeight),
                    it.pressure.coerceIn(0f, 1f), it.dtMs.coerceIn(0, 65535)) },
            )
        }
        pendingPage = pageIndex()
        pendingStrokes.addAll(strokes)
        optimisticInk = optimisticInk + strokes
        for (group in strokes.chunked(INK_BATCH_SIZE)) {
            rememberChange(History.Ink(group.map(::strokeHandle), added = true))
        }
        if (saveStatus != InkSaveStatus.Retry) {
            saveStatus = InkSaveStatus.Saving
            debounce?.cancel()
            debounce = work.launch {
                delay(260)
                debounce = null
                flushWrites()
            }
        }
    }

    fun hitEraser(point: Offset, radius: Float) {
        val previous = lastErasePoint ?: point
        lastErasePoint = point
        val delta = point - previous
        val steps = (delta.getDistance() / radius).toInt() + 1
        val strokes = visibleInk
        for (step in 1..steps) {
            val at = previous + delta * (step.toFloat() / steps)
            for (stroke in strokes) {
                val existing = strokeHandles[stroke.strokeId]
                if (existing !in eraseHits && stroke.hit(at, radius)) eraseHits.add(strokeHandle(stroke))
            }
        }
    }

    private fun PdfInkStrokeInput.hit(at: Offset, radius: Float): Boolean {
        val reach = radius + StrokeGeometry.worldWidth(brushKind, baseWidth, 1f) / 2f
        val first = points.first()
        if ((at - Offset(first.x, first.y)).getDistance() <= reach) return true
        var start = Offset(first.x, first.y)
        for (index in 1..points.lastIndex) {
            val b = points[index]
            val end = Offset(b.x, b.y)
            val segment = end - start
            val relative = at - start
            val lengthSquared = segment.x * segment.x + segment.y * segment.y
            val t = if (lengthSquared == 0f) 0f else
                ((relative.x * segment.x + relative.y * segment.y) / lengthSquared).coerceIn(0f, 1f)
            if ((relative - segment * t).getDistanceSquared() <= reach * reach) return true
            start = end
        }
        return false
    }

    private fun eraseStrokes(hits: List<StrokeHandle>) {
        val groups = hits.chunked(INK_BATCH_SIZE).map { studyId() to it }
        var completed = 0
        queueEdit {
            while (completed < groups.size) {
                val (id, group) = groups[completed]
                writeErase(id, group)
                rememberChange(History.Ink(group, added = false))
                completed++
            }
        }
    }

    private fun strokeHandle(stroke: PdfInkStrokeInput) =
        strokeHandles.getOrPut(stroke.strokeId) { StrokeHandle(stroke) }

    fun createAnnotation(anchor: PdfAnchorInput, kind: PdfAnnotationKindDto, color: Long, note: String = "") {
        val id = studyId()
        val operation = studyId()
        val selected = selection
        val page = pageIndex()
        val request = ApplyPdfAnnotationRequest.Create(anchor, kind, color, note, id)
        queueEdit {
            val receipt = writeAnnotation(operation, request)
            val ref = receipt.sourceRefIds.single()
            val detail = when (anchor) {
                is PdfAnchorInput.Paragraph -> MaterialAnchorDetailDto(1, AnchorKindDto.Paragraph, anchor.extractorVersion, anchor.paragraphHash)
                is PdfAnchorInput.Region -> MaterialAnchorDetailDto(1, AnchorKindDto.Region, rect = anchor.rect, geometry = anchor.geometry)
                is PdfAnchorInput.ExistingRef -> annotations.firstOrNull { it.refId == anchor.refId }?.anchorDetail
                is PdfAnchorInput.Page -> MaterialAnchorDetailDto(1, AnchorKindDto.Page)
            }
            val excerpt = when (anchor) {
                is PdfAnchorInput.Paragraph -> anchor.excerpt
                is PdfAnchorInput.Region -> anchor.label.orEmpty()
                is PdfAnchorInput.ExistingRef -> annotations.firstOrNull { it.refId == anchor.refId }?.excerpt.orEmpty()
                is PdfAnchorInput.Page -> anchor.label.orEmpty()
            }
            val paragraph = (anchor as? PdfAnchorInput.Paragraph)?.paragraphId
                ?: (anchor as? PdfAnchorInput.ExistingRef)?.let { input -> annotations.firstOrNull { it.refId == input.refId }?.paragraphId }
                ?: ""
            val record = PdfAnnotationRecordDto(
                id, ref, receipt.materialId, receipt.sourceHash, page, kind, color, note, detail, excerpt,
                receipt.committedAtUtc, receipt.committedAtUtc, false, paragraph,
            )
            putAnnotation(record)
            rememberChange(History.Annotation(annotationHandles.getOrPut(id) { AnnotationHandle(id) }, added = true))
            if (selection == selected) selectAnnotation(record, paragraph.ifEmpty { null })
        }
    }

    fun updateAnnotation(record: PdfAnnotationRecordDto, color: Long, note: String) {
        val next = record.copy(colorArgb = color, noteText = note)
        if (record == next) return
        val handle = annotationHandles.getOrPut(record.annotationId) { AnnotationHandle(record.annotationId) }
        val operation = studyId()
        queueEdit {
            updateAnnotation(operation, handle, next)
            rememberChange(History.Update(handle, record, next))
        }
    }

    fun deleteAnnotation(record: PdfAnnotationRecordDto) {
        val handle = annotationHandles.getOrPut(record.annotationId) { AnnotationHandle(record.annotationId) }
        val operation = studyId()
        queueEdit {
            deleteAnnotation(operation, handle)
            rememberChange(History.Annotation(handle, added = false))
        }
    }

    fun selectAnnotation(record: PdfAnnotationRecordDto, paragraph: String?) {
        selection = PdfSelection(
            PdfAnchorInput.ExistingRef(record.refId), record.noteText.ifBlank { record.excerpt },
            annotationId = record.annotationId, paragraphId = paragraph,
        )
    }

    private fun putAnnotation(record: PdfAnnotationRecordDto) {
        replaceAnnotations((annotations.filterNot { it.annotationId == record.annotationId } + record)
            .sortedWith(compareBy({ it.createdAtUtc }, { it.annotationId })))
        if (selection?.annotationId == record.annotationId) selectAnnotation(record, selection?.paragraphId)
    }

    private fun replaceAnnotations(records: List<PdfAnnotationRecordDto>) {
        overlay = overlay?.copy(
            annotations = records,
            annotationCount = records.size,
            highlightCount = records.count { it.kind == PdfAnnotationKindDto.ParagraphHighlight },
        )
    }

    private fun rememberChange(edit: History) {
        undoStack = undoStack + edit
        redoStack = emptyList()
    }

    fun undo() = replay(undo = true)
    fun redo() = replay(undo = false)

    private fun replay(undo: Boolean) {
        if (!canInteract || isInking) return
        val change = (if (undo) undoStack else redoStack).lastOrNull() ?: return
        val id = studyId()
        val newAnnotationId = studyId()
        queueEdit {
            when (change) {
                is History.Annotation -> {
                    if (change.added == undo) deleteAnnotation(id, change.handle)
                    else restoreAnnotation(id, change.handle, newAnnotationId)
                }
                is History.Ink -> {
                    if (change.added == undo) writeErase(id, change.handles)
                    else restoreInk(id, change.handles)
                }
                is History.Update -> updateAnnotation(id, change.handle, if (undo) change.before else change.after)
            }
            if (undo) {
                undoStack = undoStack.dropLast(1)
                redoStack = redoStack + change
            } else {
                redoStack = redoStack.dropLast(1)
                undoStack = undoStack + change
            }
        }
    }

    private val deletedAnnotations = mutableMapOf<String, PdfAnnotationRecordDto>()
    private val inkCopies = mutableMapOf<String, List<PdfInkStrokeInput>>()

    private suspend fun deleteAnnotation(id: String, handle: AnnotationHandle) {
        val previous = annotations.firstOrNull { it.annotationId == handle.id }
        writeAnnotation(id, ApplyPdfAnnotationRequest.Delete(handle.id))
        if (previous != null) deletedAnnotations[handle.id] = previous
        replaceAnnotations(annotations.filterNot { it.annotationId == handle.id })
        if (selection?.annotationId == handle.id) selection = null
    }

    private suspend fun restoreAnnotation(id: String, handle: AnnotationHandle, newId: String) {
        val receipt = writeAnnotation(id, ApplyPdfAnnotationRequest.RestoreAsCopy(handle.id, newId))
        val record = deletedAnnotations.remove(handle.id)
        annotationHandles.remove(handle.id)
        handle.id = newId
        annotationHandles[newId] = handle
        if (record != null) {
            putAnnotation(record.copy(annotationId = newId, createdAtUtc = receipt.committedAtUtc, updatedAtUtc = receipt.committedAtUtc))
        }
    }

    private suspend fun updateAnnotation(id: String, handle: AnnotationHandle, record: PdfAnnotationRecordDto) {
        val result = writeAnnotation(id, ApplyPdfAnnotationRequest.Update(handle.id, record.colorArgb, record.noteText))
        val current = annotations.firstOrNull { it.annotationId == handle.id } ?: record
        putAnnotation(current.copy(annotationId = handle.id, colorArgb = record.colorArgb, noteText = record.noteText,
            updatedAtUtc = result.committedAtUtc))
    }

    private suspend fun writeAnnotation(id: String, request: ApplyPdfAnnotationRequest): StudyCommitReceipt {
        val session = requireNotNull(sessionId())
        val page = pageIndex()
        return onIo { client.applyPdfAnnotation(session, page, id, request) }
    }

    private suspend fun writeErase(id: String, handles: List<StrokeHandle>) {
        val ids = handles.map { it.stroke.strokeId }
        val page = pageIndex()
        val session = requireNotNull(sessionId())
        onIo { client.erasePdfInk(session, page, id, ErasePdfInkRequest(ids)) }
        committedInk = committedInk.filterNot { it.strokeId in ids }
    }

    private suspend fun restoreInk(id: String, handles: List<StrokeHandle>) {
        val copies = inkCopies.getOrPut(id) { handles.map { it.stroke.copy(strokeId = studyId()) } }
        writeInk(Batch(pageIndex(), id, copies))
        inkCopies.remove(id)
        for ((handle, copy) in handles.zip(copies)) {
            strokeHandles.remove(handle.stroke.strokeId)
            handle.stroke = copy
            strokeHandles[copy.strokeId] = handle
        }
    }

    private suspend fun writeInk(next: Batch) {
        val session = requireNotNull(sessionId())
        onIo { client.appendPdfInk(session, next.page, next.id, next.strokes) }
        val ids = next.strokes.map { it.strokeId }.toSet()
        committedInk = committedInk.filterNot { it.strokeId in ids } + next.strokes
        optimisticInk = optimisticInk.filterNot { it.strokeId in ids }
    }

    private fun queueEdit(action: suspend () -> Unit) {
        if (pendingEdit != null || sessionId() == null) return
        discloseLocalLink()
        pendingEdit = action
        work.launch { flushWrites() }
    }

    private suspend fun flushWrites(): Boolean = writeLock.withLock {
        if (batch == null && pendingStrokes.isEmpty() && pendingEdit == null) return@withLock true
        saveStatus = InkSaveStatus.Saving
        try {
            while (batch != null || pendingStrokes.isNotEmpty()) {
                val next = batch ?: Batch(pendingPage, studyId(), pendingStrokes.take(INK_BATCH_SIZE)).also {
                    batch = it
                    pendingStrokes.subList(0, it.strokes.size).clear()
                }
                writeInk(next)
                batch = null
                contentChanged(null)
            }
            pendingEdit?.let { edit ->
                edit()
                pendingEdit = null
                contentChanged(null)
            }
            saveStatus = InkSaveStatus.Saved
            true
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            saveStatus = InkSaveStatus.Retry
            false
        }
    }

    fun flushInBackground() {
        if (saveStatus == InkSaveStatus.Saving) work.launch { flushWrites() }
    }

    fun retry() {
        if (navigationBlocked) {
            navigationBlocked = false
            processNavigation()
        } else work.launch { flushWrites() }
    }

    fun stay() {
        afterWrite = null
        navigationBlocked = false
    }

    fun discardAndContinue() {
        if (!navigationBlocked) return
        val uncommitted = optimisticInk.map { it.strokeId }.toSet()
        undoStack = undoStack.filterNot { it is History.Ink && it.handles.any { handle -> handle.stroke.strokeId in uncommitted } }
        pendingStrokes.clear()
        optimisticInk = emptyList()
        batch = null
        pendingEdit = null
        inkCopies.clear()
        saveStatus = InkSaveStatus.Saved
        continueNavigation()
    }

    fun holdForClose() { closing = true }

    fun resumeAfterCloseFailure() { closing = false }

    suspend fun flushOnClose() {
        flushWrites()
    }

    fun beforeNavigation(action: () -> Unit) {
        if (afterWrite != null || closing) return
        if (!penDown.value && saveStatus == InkSaveStatus.Saved && pendingEdit == null && !sourceBusy) {
            action()
            return
        }
        afterWrite = action
        processNavigation()
    }

    private fun processNavigation() {
        if (navigationJob?.isActive == true) return
        navigationJob = work.launch {
            penDown.first { !it }
            sourceWrite?.join()
            if (flushWrites()) continueNavigation()
            else navigationBlocked = afterWrite != null
        }
    }

    private fun continueNavigation() {
        val action = afterWrite
        stay()
        action?.invoke()
    }

    fun startDraft(kind: StudyDraftKind, target: PdfSelection, first: String, second: String) {
        sourceIssue = null
        draft = StudyDraft(kind, target, pageIndex(), first, second)
    }

    fun restoreDraft(value: StudyDraft) { draft = value }

    fun updateDraft(first: String, second: String) {
        val current = draft ?: return
        if (!sourceBusy && (first != current.first || second != current.second)) {
            draft = current.copy(first = first, second = second, operationId = studyId())
            sourceIssue = null
        }
    }

    fun closeDraft() {
        if (sourceBusy) return
        draft = null
        sourceIssue = null
    }

    fun copyCitation(target: PdfSelection, copy: (String) -> Unit) {
        val operationId = citationRetry?.takeIf { it.first == target }?.second ?: studyId()
        citationRetry = target to operationId
        runSourceWrite { session, path ->
            val result = client.createMaterialCitation(session, operationId, CreateMaterialCitationRequest(target.anchor), path)
            val completed = {
                copy(result.markdownLink)
                citationRetry = null
                contentChanged(null)
                showNotice(PdfEditNotice.CitationCopied)
            }
            completed
        }
    }

    fun saveDraft() {
        val current = draft ?: return
        val request = when (current.kind) {
            StudyDraftKind.Excerpt -> CommitMaterialExcerptRequest(current.selection.anchor, true, current.first.trim(), current.second)
            StudyDraftKind.Flashcard -> CommitMaterialExcerptRequest(current.selection.anchor, false,
                flashcards = listOf(ManualFlashcardInput(current.first.trim(), current.second.trim())))
        }
        runSourceWrite { session, path ->
            val result = client.commitMaterialExcerpt(session, current.operationId, request, path)
            val completed = {
                draft = null
                contentChanged(result)
                showNotice(if (result.indexRefreshPending) PdfEditNotice.IndexPending else PdfEditNotice.Saved)
            }
            completed
        }
    }

    private fun runSourceWrite(action: (String, String?) -> (() -> Unit)) {
        val session = sessionId() ?: return
        if (sourceBusy) return
        discloseLocalLink()
        sourceBusy = true
        sourceIssue = null
        sourceWrite = work.launch {
            try {
                val completed = onIo { withLivePdfSource(client, material) { action(session, it) } }
                completed()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                sourceIssue = ReaderIssue.from(error)
            } finally {
                sourceBusy = false
            }
        }
    }

    private suspend fun <T> onIo(action: () -> T): T = withContext(Dispatchers.IO) { action() }
}
