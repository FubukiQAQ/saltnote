package com.saltnote.ui.state

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.saltnote.bridge.MaterialItemViewDto
import com.saltnote.bridge.MaterialAnchorDetailDto
import com.saltnote.bridge.PdfAnchorInput
import com.saltnote.bridge.PdfAnnotationRecordDto
import com.saltnote.bridge.PdfParagraph
import com.saltnote.bridge.ResolvedMaterialSource
import com.saltnote.bridge.StudyCommitResult
import com.saltnote.bridge.MaterialSourceStatus
import com.saltnote.bridge.NamedPageRangeDto
import com.saltnote.bridge.PageRangeDto
import com.saltnote.bridge.PdfPageReadResultDto
import com.saltnote.bridge.PdfSearchHitDto
import com.saltnote.bridge.PdfSearchProgressDto
import com.saltnote.bridge.RecallCommitResultDto
import com.saltnote.bridge.ReaderBookmarkDto
import com.saltnote.bridge.ReaderException
import com.saltnote.bridge.ReaderPrefsDto
import com.saltnote.bridge.ReaderSessionDto
import com.saltnote.bridge.ReaderViewportPrefsDto
import com.saltnote.bridge.SaltNoteClient
import com.saltnote.bridge.StudyProgressListener
import com.saltnote.ui.platform.PdfRenderSession
import com.saltnote.ui.platform.PdfRenderedPage
import com.saltnote.ui.platform.openPdfRenderSession
import com.saltnote.ui.platform.openPlatformPdfReader
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

enum class ReaderPanel { Pages, Bookmarks, Text, Search, Annotations, Related }

data class StudyReturnTarget(
    val materialId: String,
    val sourceHash: String?,
    val pageIndex: Int,
    val zoom: Float = 1f,
    val centerX: Float = 0.5f,
    val centerY: Float = 0.5f,
    val panel: ReaderPanel? = null,
    val targetPageId: String? = null,
    val targetDocId: String? = null,
    val targetCardId: String? = null,
    val requestSeq: Long,
)

internal data class PdfReaderRequest(
    val material: MaterialItemViewDto,
    val expectedHash: String? = null,
    val initialPageIndex: Int? = null,
    val targetRefId: String? = null,
    val resolvedSource: ResolvedMaterialSource? = null,
    val draft: StudyDraft? = null,
    val initialViewport: ReaderViewportPrefsDto? = null,
    val initialPanel: ReaderPanel? = null,
)

internal sealed interface MaterialStudyWorkspace {
    data class Reader(val state: PdfReaderState) : MaterialStudyWorkspace
    data class Atlas(val state: AtlasState, val returnToReader: StudyReturnTarget?) : MaterialStudyWorkspace
    data class Recall(val state: RecallState, val returnToReader: StudyReturnTarget?) : MaterialStudyWorkspace
    data class Exam(val state: ExamState, val returnToReader: StudyReturnTarget?) : MaterialStudyWorkspace
}

class MaterialStudyState internal constructor(
    initialClient: SaltNoteClient,
    private val contentChanged: (StudyCommitResult?) -> Unit = {},
) {
    private val cleanupScope = CoroutineScope(Dispatchers.IO)
    private var client: SaltNoteClient? = initialClient
    private var closing: Job? = null
    private var sequence = 0L
    private var isForeground = true

    internal var workspace by mutableStateOf<MaterialStudyWorkspace?>(null)
        private set
    val reader: PdfReaderState? get() = (workspace as? MaterialStudyWorkspace.Reader)?.state
    val atlas: AtlasState? get() = (workspace as? MaterialStudyWorkspace.Atlas)?.state
    val recall: RecallState? get() = (workspace as? MaterialStudyWorkspace.Recall)?.state
    val exam: ExamState? get() = (workspace as? MaterialStudyWorkspace.Exam)?.state
    internal var standaloneBacklinks by mutableStateOf<StandaloneMaterialBacklinks?>(null)
        private set
    var pendingReaderReturn by mutableStateOf<StudyReturnTarget?>(null)
        private set
    private var origin by mutableStateOf<StudyReturnTarget?>(null)
    val returnTarget: StudyReturnTarget?
        get() {
            val target = origin ?: return null
            val state = reader ?: return target
            if (!state.canPosition) return target
            return target.copy(
                sourceHash = state.sourceHash,
                pageIndex = state.pageIndex,
                zoom = state.viewport.zoom,
                centerX = state.viewport.centerX,
                centerY = state.viewport.centerY,
                panel = state.panel,
            )
        }

    internal fun open(request: PdfReaderRequest, targetPageId: String?, targetDocId: String?, targetCardId: String?) {
        val source = client ?: return
        closeStandaloneBacklinks()
        val previous = close(clearReaderReturn = true)
        workspace = MaterialStudyWorkspace.Reader(PdfReaderState(source, request, previous, isForeground, contentChanged))
        origin = StudyReturnTarget(
            request.material.material.materialId, request.expectedHash,
            request.initialViewport?.pageIndex ?: request.initialPageIndex ?: 0,
            zoom = request.initialViewport?.zoom ?: 1f,
            centerX = request.initialViewport?.centerX ?: 0.5f,
            centerY = request.initialViewport?.centerY ?: 0.5f,
            panel = request.initialPanel,
            targetPageId = targetPageId, targetDocId = targetDocId, targetCardId = targetCardId,
            requestSeq = ++sequence,
        )
    }

    internal fun openStandaloneBacklinks(material: MaterialItemViewDto) {
        val source = client ?: return
        standaloneBacklinks?.state?.stop()
        val links = MaterialLinksState(
            client = source,
            materialId = material.material.materialId,
            ownerPageIsPrivate = material.pageIsPrivate,
            initialMode = BacklinksScopeMode.WholeMaterial,
        )
        standaloneBacklinks = StandaloneMaterialBacklinks(material, links)
        links.refresh()
    }

    internal fun closeStandaloneBacklinks() {
        standaloneBacklinks?.state?.stop()
        standaloneBacklinks = null
    }

    internal fun parkReaderForNoteJump(targetPageId: String, targetDocId: String?): StudyReturnTarget? {
        val state = reader ?: return null
        val snapshot = StudyReturnTarget(
            materialId = state.material.material.materialId,
            sourceHash = state.sourceHash,
            pageIndex = state.pageIndex,
            zoom = state.viewport.zoom,
            centerX = state.viewport.centerX,
            centerY = state.viewport.centerY,
            panel = state.panel,
            targetPageId = targetPageId,
            targetDocId = targetDocId,
            targetCardId = null,
            requestSeq = ++sequence,
        )
        pendingReaderReturn = snapshot
        close(clearReaderReturn = false)
        return snapshot
    }

    internal fun clearPendingReaderReturn() {
        pendingReaderReturn = null
    }

    internal fun openAtlas(
        material: MaterialItemViewDto,
        sourceHash: String,
        totalPages: Int?,
        namedRanges: List<NamedPageRangeDto>,
        initialSelectedPage: Int? = null,
        returnToReader: StudyReturnTarget? = null,
        onPersistNamedRange: ((String, Int, Int) -> Unit)? = null,
        onRemoveNamedRange: ((String) -> Unit)? = null,
    ) {
        val source = client ?: return
        closeStandaloneBacklinks()
        close(clearReaderReturn = false)
        workspace = MaterialStudyWorkspace.Atlas(
            state = AtlasState(
                client = source,
                material = material,
                sourceHash = sourceHash,
                totalPages = totalPages,
                initialNamedRanges = namedRanges,
                initialSelectedPage = initialSelectedPage,
                onPersistNamedRange = onPersistNamedRange,
                onRemoveNamedRange = onRemoveNamedRange,
            ),
            returnToReader = returnToReader,
        )
    }

    internal fun openRecall(
        material: MaterialItemViewDto,
        sourceHash: String?,
        initialRanges: List<PageRangeDto>,
        totalPages: Int?,
        initialAttemptId: String? = null,
        returnToReader: StudyReturnTarget? = null,
        onVaultChanged: (RecallCommitResultDto?) -> Unit = {},
        onNotify: (String) -> Unit = {},
    ) {
        val source = client ?: return
        closeStandaloneBacklinks()
        close(clearReaderReturn = false)
        workspace = MaterialStudyWorkspace.Recall(
            state = RecallState(
                client = source,
                material = material,
                initialSourceHash = sourceHash,
                initialRanges = initialRanges,
                totalPages = totalPages,
                initialAttemptId = initialAttemptId,
                onVaultChanged = onVaultChanged,
                onNotify = onNotify,
            ),
            returnToReader = returnToReader,
        )
    }

    internal fun openExam(
        destinationPageId: String,
        initialMode: com.saltnote.bridge.ExamModeDto = com.saltnote.bridge.ExamModeDto.QuickQuiz,
        goalIds: List<String> = emptyList(),
        taskInstanceId: String? = null,
        initialScopes: List<com.saltnote.bridge.StudyGoalScopeDto> = emptyList(),
        returnToReader: StudyReturnTarget? = null,
        onCommitted: (com.saltnote.bridge.ExamCommitResultDto) -> Unit = {},
        onNotify: (String) -> Unit = {},
    ): ExamState? {
        val source = client ?: return null
        closeStandaloneBacklinks()
        close(clearReaderReturn = false)
        val state = ExamState(
            client = source,
            destinationPageId = destinationPageId,
            initialMode = initialMode,
            goalIds = goalIds,
            taskInstanceId = taskInstanceId,
            initialScopes = initialScopes,
            onCommitted = onCommitted,
            onNotify = onNotify,
        )
        workspace = MaterialStudyWorkspace.Exam(state = state, returnToReader = returnToReader)
        return state
    }

    internal fun close(clearReaderReturn: Boolean = true): Job? {
        if (clearReaderReturn) pendingReaderReturn = null
        val activeWorkspace = workspace ?: return closing
        workspace = null
        origin = null
        when (activeWorkspace) {
            is MaterialStudyWorkspace.Reader -> {
                closing = activeWorkspace.state.stop(cleanupScope, closing)
            }
            is MaterialStudyWorkspace.Atlas -> {
                activeWorkspace.state.stop()
            }
            is MaterialStudyWorkspace.Recall -> {
                closing = activeWorkspace.state.stop(cleanupScope)
            }
            is MaterialStudyWorkspace.Exam -> {
                closing = cleanupScope.launch(NonCancellable) {
                    activeWorkspace.state.flushAndClose()
                }
            }
        }
        return closing
    }

    internal fun pendingClose(): Job? = closing

    internal fun bindClient(next: SaltNoteClient?): Job? {
        if (next === client) return closing
        client = next
        closeStandaloneBacklinks()
        return close(clearReaderReturn = true)
    }

    internal fun invalidateBacklinks() {
        reader?.links?.refresh()
        atlas?.refresh(silent = true)
        standaloneBacklinks?.state?.refresh()
    }

    internal fun background() {
        isForeground = false
        reader?.background()
    }

    internal fun resume() {
        isForeground = true
        reader?.resume()
        atlas?.refresh(silent = true)
        standaloneBacklinks?.state?.refresh()
    }
}

internal enum class ReaderIssue {
    MissingFile, VaultAssetPending, VersionChanged, Encrypted, Corrupted, TooLarge,
    PermissionDenied, PageCountMismatch, NoTextLayer, PageUnavailable, NotFound, SearchQueryTooLong, Failed;

    companion object {
        fun from(error: Exception) = when ((error as? ReaderException)?.code) {
            "file_missing" -> MissingFile
            "vault_asset_pending" -> VaultAssetPending
            "source_version_changed" -> VersionChanged
            "encrypted" -> Encrypted
            "corrupted" -> Corrupted
            "input_limit_exceeded" -> TooLarge
            "permission_denied" -> PermissionDenied
            "page_count_mismatch" -> PageCountMismatch
            "no_text_layer" -> NoTextLayer
            "budget_exceeded", "partial_extraction" -> PageUnavailable
            "not_found" -> NotFound
            else -> Failed
        }

        fun from(status: MaterialSourceStatus) = when (status) {
            MaterialSourceStatus.Ready -> null
            MaterialSourceStatus.MissingFile -> MissingFile
            MaterialSourceStatus.VersionChanged -> VersionChanged
            MaterialSourceStatus.VaultAssetPending -> VaultAssetPending
            MaterialSourceStatus.NotFound -> NotFound
        }
    }
}

class PdfReaderState internal constructor(
    private val client: SaltNoteClient,
    internal val request: PdfReaderRequest,
    previousClose: Job?,
    initiallyForeground: Boolean,
    contentChanged: (StudyCommitResult?) -> Unit,
) {
    private data class Resources(val session: ReaderSessionDto, val renderer: PdfRenderSession)
    private data class PageRequest(val sessionId: String, val sourceHash: String, val page: Int, val generation: Long)
    private class SearchRequest(val id: String) {
        val cancelled = MutableStateFlow(false)
    }

    private val work = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val prefsLock = Mutex()
    private var active = true
    internal var foreground by mutableStateOf(initiallyForeground)
        private set
    private var resources: Resources? = null
    private var renderJob: Job? = null
    private var textJob: Job? = null
    private var overlayJob: Job? = null
    private var saveJob: Job? = null
    private var prefsRevision = 0L
    private var savedRevision = 0L
    private var baseWidth = 0
    private var searchRequest: SearchRequest? = null
    private var searchOrigin = 0
    private var activeQuery = ""

    val material get() = request.material
    internal val links: MaterialLinksState = MaterialLinksState(
        client = client,
        materialId = material.material.materialId,
        ownerPageIsPrivate = material.pageIsPrivate,
        initialMode = BacklinksScopeMode.ThisPage,
    )
    internal val edits = PdfReaderEdits(client, material, work, { resources?.session?.sessionId }, { pageIndex }) { result ->
        links.refresh()
        contentChanged(result)
    }
    var showInkLayer by mutableStateOf(true)
        private set
    internal val pageGeometry get() = edits.geometry ?: pageText?.geometry
    internal var sourceDetail by mutableStateOf<MaterialAnchorDetailDto?>(null)
        private set
    internal var sourceFallback by mutableStateOf<String?>(null)
        private set
    internal var sourceNote by mutableStateOf<String?>(null)
        private set
    internal var sourceExcerpt by mutableStateOf<String?>(null)
        private set
    internal var sourcePage by mutableStateOf<Int?>(null)
        private set
    internal var regionFocus by mutableStateOf<PdfAnnotationRecordDto?>(null)
        private set
    internal var regionFocusSequence by mutableStateOf(0)
        private set
    internal var paragraphFocusSequence by mutableStateOf(0)
        private set
    val sourceHash: String? get() = resources?.session?.sourceHash
    var loading by mutableStateOf(true)
        private set
    internal var issue by mutableStateOf<ReaderIssue?>(null)
        private set
    var pageCount by mutableStateOf(0)
        private set
    var rendererReady by mutableStateOf(false)
        private set
    var canPosition by mutableStateOf(false)
        private set
    var canSearch by mutableStateOf(false)
        private set
    var prefs by mutableStateOf(ReaderPrefsDto())
        private set
    val viewport get() = prefs.viewport
    val pageIndex get() = viewport.pageIndex
    var panel by mutableStateOf<ReaderPanel?>(null)
        private set
    var showRail by mutableStateOf(true)
        private set
    var railBookmarks by mutableStateOf(false)
        private set
    internal var thumbnailsReady by mutableStateOf(false)
        private set
    var renderGeneration by mutableStateOf(0L)
        private set
    var renderedPage by mutableStateOf<PdfRenderedPage?>(null)
        private set
    var renderFailed by mutableStateOf(false)
        private set
    var pageText by mutableStateOf<PdfPageReadResultDto?>(null)
        private set
    internal var textIssue by mutableStateOf<ReaderIssue?>(null)
        private set
    var highlightedParagraphId by mutableStateOf<String?>(null)
        private set
    var prefsSaveFailed by mutableStateOf(false)
        private set

    var query by mutableStateOf("")
    var hits by mutableStateOf<List<PdfSearchHitDto>>(emptyList())
        private set
    var searchProgress by mutableStateOf<PdfSearchProgressDto?>(null)
        private set
    var pagesSearched by mutableStateOf(0)
        private set
    var unextractablePages by mutableStateOf<List<Int>>(emptyList())
        private set
    var skippedBudgetPages by mutableStateOf<List<Int>>(emptyList())
        private set
    var nextPageIndex by mutableStateOf<Int?>(null)
        private set
    var searching by mutableStateOf(false)
        private set
    var searchCancelled by mutableStateOf(false)
        private set
    internal var searchIssue by mutableStateOf<ReaderIssue?>(null)
        private set

    init {
        request.draft?.let(edits::restoreDraft)
        work.launch {
            var session: ReaderSessionDto? = null
            var renderer: PdfRenderSession? = null
            var transferred = false
            try {
                previousClose?.join()
                val resolved = request.resolvedSource ?: request.targetRefId?.let { id ->
                    withContext(Dispatchers.IO) { client.resolveMaterialSource(material.material.materialId, id) }
                }
                val ref = resolved?.sourceRef?.takeIf { it.materialId == material.material.materialId }
                if (request.targetRefId != null && ref == null) throw ReaderException("not_found", null)
                sourceDetail = resolved?.anchorDetail
                sourceExcerpt = resolved?.excerpt?.takeIf { it.isNotBlank() }
                sourceNote = resolved?.annotationNote
                sourceFallback = resolved?.anchorFallbackReason
                sourcePage = ref?.pageIndex
                val expected = request.expectedHash ?: ref?.sourceHash
                withContext(Dispatchers.IO) {
                    session = openPlatformPdfReader(client, material, expected)
                    val opened = requireNotNull(session)
                    // Validate at the UI boundary as well as in the native service.
                    val failure = ReaderIssue.from(opened.sourceStatus)
                    if (failure == null && !opened.expectedHashMismatch &&
                        (expected == null || opened.sourceHash == expected)
                    ) {
                        renderer = openPdfRenderSession(opened.renderPath)
                    }
                }
                val opened = requireNotNull(session)
                issue = if (opened.expectedHashMismatch || expected != null && opened.sourceHash != expected) {
                    ReaderIssue.VersionChanged
                } else {
                    ReaderIssue.from(opened.sourceStatus)
                }
                if (issue != null) return@launch
                val platform = renderer ?: throw ReaderException("render_unavailable", null)
                val matches = platform.pageCount == opened.pageCount && opened.pageCount > 0
                val saved = if (matches) {
                    withContext(Dispatchers.IO) { client.getReaderPrefs(opened.sessionId) }
                } else {
                    ReaderPrefsDto()
                }
                resources = Resources(opened, platform)
                transferred = true
                pageCount = platform.pageCount
                rendererReady = true
                canPosition = matches
                canSearch = matches && opened.capabilities.canSearchText
                if (!matches) issue = ReaderIssue.PageCountMismatch
                val targetViewport = request.initialViewport
                val targetPage = request.draft?.pageIndex ?: targetViewport?.pageIndex ?: ref?.pageIndex ?: request.initialPageIndex
                prefs = if (matches && targetViewport != null && targetViewport.pageIndex in 0 until pageCount) {
                    saved.copy(viewport = targetViewport)
                } else if (matches && targetPage != null && targetPage in 0 until pageCount) {
                    saved.copy(viewport = ReaderViewportPrefsDto(pageIndex = targetPage))
                } else {
                    saved.copy(viewport = saved.viewport.copy(pageIndex = saved.viewport.pageIndex.coerceIn(0, (pageCount - 1).coerceAtLeast(0))))
                }
                highlightedParagraphId = resolved?.paragraphId?.takeIf { matches && targetPage == pageIndex }
                if (request.initialPanel != null) {
                    panel = request.initialPanel
                } else if (highlightedParagraphId?.isNotEmpty() == true) {
                    panel = ReaderPanel.Text
                }
                if (matches && targetPage != null && targetPage == pageIndex) markPrefsChanged()
                platform.setVisiblePage(pageIndex)
                links.updatePageContext(opened.sourceHash, pageIndex)
                loadPage()
                loadOverlay()
                render()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                issue = ReaderIssue.from(error)
            } finally {
                if (!transferred) closeResources(session, renderer)
                if (active) loading = false
            }
        }
    }

    fun togglePanel(value: ReaderPanel) {
        panel = if (panel == value || (panel == ReaderPanel.Bookmarks && value == ReaderPanel.Pages)) null else value
    }

    fun showPanel(value: ReaderPanel?) { panel = value }

    fun toggleRail() { showRail = !showRail }

    fun toggleRailBookmarks() { railBookmarks = !railBookmarks }

    fun expandPagesPanel() {
        val current = panel
        if (current == ReaderPanel.Pages || current == ReaderPanel.Bookmarks) {
            railBookmarks = current == ReaderPanel.Bookmarks
            showRail = true
            panel = null
        }
    }

    fun dismissPanel(expanded: Boolean): Boolean {
        if (panel != null) {
            panel = null
            return true
        }
        if (expanded && showRail && canPosition) {
            showRail = false
            return true
        }
        return false
    }

    fun flipPage(offset: Int) = jumpTo(pageIndex + offset)

    fun jumpTo(index: Int) {
        if (!canPosition || index !in 0 until pageCount || index == pageIndex) return
        edits.beforeNavigation { changePage(index) }
    }

    private fun changePage(index: Int) {
        if (index == pageIndex) return
        edits.changePage(index)
        regionFocus = null
        prefs = prefs.copy(viewport = ReaderViewportPrefsDto(pageIndex = index, zoom = viewport.zoom))
        resources?.renderer?.setVisiblePage(index)
        renderedPage = null
        pageText = null
        textIssue = null
        highlightedParagraphId = null
        renderGeneration++
        markPrefsChanged()
        links.updatePageContext(resources?.session?.sourceHash, index)
        loadPage()
        loadOverlay()
        render()
    }

    fun updateViewport(zoom: Float, centerX: Float, centerY: Float) {
        if (!rendererReady || edits.isInking || !zoom.isFinite() || !centerX.isFinite() || !centerY.isFinite()) return
        val next = viewport.copy(zoom = zoom.coerceIn(1f, 8f), centerX = centerX.coerceIn(0f, 1f), centerY = centerY.coerceIn(0f, 1f))
        if (next == viewport) return
        val zoomChanged = next.zoom != viewport.zoom
        prefs = prefs.copy(viewport = next)
        markPrefsChanged()
        if (zoomChanged) {
            renderGeneration++
            if (pageText == null) loadPage(settle = true)
            if (edits.overlay == null) loadOverlay()
            render(settle = true)
        }
    }

    fun setBaseWidth(width: Int) {
        if (width <= 0 || baseWidth == width) return
        baseWidth = width
        render(settle = renderedPage != null)
    }

    private fun pageRequest(source: Resources) =
        PageRequest(source.session.sessionId, source.session.sourceHash, pageIndex, renderGeneration)

    private fun isCurrent(source: Resources, target: PageRequest): Boolean =
        active && resources === source && pageRequest(source) == target

    private fun render(settle: Boolean = false) {
        val source = resources ?: return
        if (baseWidth <= 0 || !foreground) return
        val target = pageRequest(source)
        val width = ((baseWidth * viewport.zoom / 32).roundToInt().coerceIn(1, 256)) * 32
        renderJob?.cancel()
        renderJob = work.launch {
            if (settle) delay(160)
            val bitmap = source.renderer.renderPage(target.page, width)
            if (!isCurrent(source, target)) return@launch
            renderFailed = bitmap == null
            thumbnailsReady = true
            if (bitmap != null) renderedPage = bitmap
            if (bitmap != null && canPosition && foreground) {
                for (neighbor in listOf(target.page - 1, target.page + 1)) {
                    if (neighbor in 0 until pageCount) source.renderer.renderPage(neighbor, width)
                }
            }
        }
    }

    private fun loadPage(settle: Boolean = false) {
        val source = resources ?: return
        if (!canPosition || !source.session.capabilities.canReadText) {
            if (canPosition) textIssue = ReaderIssue.NoTextLayer
            return
        }
        val target = pageRequest(source)
        textJob?.cancel()
        textJob = work.launch {
            if (settle) delay(160)
            try {
                val text = withContext(Dispatchers.IO) { client.readPdfPage(target.sessionId, target.page) }
                if (isCurrent(source, target) && text.sessionId == target.sessionId && text.pageIndex == target.page) {
                    pageText = text
                    textIssue = ReaderIssue.NoTextLayer.takeIf { text.pageText.paragraphs.isEmpty() }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                if (isCurrent(source, target)) textIssue = ReaderIssue.from(error)
            }
        }
    }

    internal fun loadOverlay() {
        val source = resources ?: return
        if (!canPosition) return
        val target = pageRequest(source)
        overlayJob?.cancel()
        overlayJob = work.launch {
            edits.loadOverlay(target.sessionId, target.page) { isCurrent(source, target) }
        }
    }

    internal fun selectParagraph(paragraph: PdfParagraph, text: String) {
        val page = pageText ?: return
        val hash = page.paragraphHashes[paragraph.paragraphId] ?: return
        val existing = edits.annotations.firstOrNull {
            it.kind == com.saltnote.bridge.PdfAnnotationKindDto.ParagraphHighlight &&
                paragraphId(it) == paragraph.paragraphId
        }
        if (existing != null) edits.selectAnnotation(existing, paragraph.paragraphId)
        else {
            val end = text.scalarToUtf16(360)
            val excerpt = if (end >= 0) text.substring(0, end) else text
            val anchor = PdfAnchorInput.Paragraph(pageIndex, paragraph.paragraphId, excerpt, page.extractorVersion, hash)
            edits.selection = PdfSelection(anchor, text, paragraphId = paragraph.paragraphId)
        }
        highlightedParagraphId = paragraph.paragraphId
    }

    internal fun paragraphId(record: PdfAnnotationRecordDto): String? {
        val page = pageText ?: return null
        val hashes = page.paragraphHashes
        val hash = record.anchorDetail?.paragraphHash
        if (hash == null) return record.paragraphId.takeIf { id ->
            page.pageText.paragraphs.any { it.paragraphId == id && it.text.startsWith(record.excerpt) }
        }
        if (hashes[record.paragraphId] == hash) return record.paragraphId
        return hashes.entries.singleOrNull { it.value == hash }?.key
    }

    fun toggleInkLayer() {
        showInkLayer = !showInkLayer
    }

    fun ensureInkVisible() {
        if (!showInkLayer) showInkLayer = true
    }

    internal fun focusBacklinkAnnotation(annotationId: String, targetPage: Int?) {
        if (targetPage != null && targetPage != pageIndex && targetPage in 0 until pageCount) {
            edits.beforeNavigation {
                changePage(targetPage)
                work.launch {
                    overlayJob?.join()
                    edits.annotations.firstOrNull { it.annotationId == annotationId }?.let(::openAnnotation)
                }
            }
        } else {
            edits.annotations.firstOrNull { it.annotationId == annotationId }?.let(::openAnnotation)
        }
    }

    internal fun openAnnotation(record: PdfAnnotationRecordDto) {
        val paragraph = paragraphId(record)
        edits.selectAnnotation(record, paragraph)
        if (paragraph != null) {
            highlightedParagraphId = paragraph
            paragraphFocusSequence++
            panel = ReaderPanel.Text
        } else if (record.anchorDetail?.rect != null) {
            regionFocus = record
            regionFocusSequence++
            panel = null
        }
    }

    internal suspend fun thumbnailPage(index: Int, width: Int): PdfRenderedPage? {
        val source = resources?.takeIf { active && foreground && canPosition } ?: return null
        val image = source.renderer.renderThumbnail(index, width)
        return image.takeIf { active && foreground && resources === source }
    }

    fun toggleBookmark() {
        if (!canPosition) return
        val current = prefs.bookmarks
        val updated = if (current.any { it.pageIndex == pageIndex }) {
            current.filterNot { it.pageIndex == pageIndex }
        } else {
            (current + ReaderBookmarkDto(pageIndex)).sortedBy { it.pageIndex }
        }
        prefs = prefs.copy(bookmarks = updated)
        markPrefsChanged()
    }

    fun saveRange(name: String, start: Int, end: Int) {
        if (!canPosition || name.isBlank() || start !in 0 until pageCount || end !in start until pageCount) return
        prefs = prefs.copy(namedRanges = prefs.namedRanges.filterNot { it.name == name } +
            NamedPageRangeDto(name, listOf(PageRangeDto(start, end))))
        markPrefsChanged()
    }

    fun removeRange(name: String) {
        if (!canPosition) return
        prefs = prefs.copy(namedRanges = prefs.namedRanges.filterNot { it.name == name })
        markPrefsChanged()
    }

    private fun markPrefsChanged() {
        if (!canPosition) return
        prefsRevision++
        scheduleSave(debounce = true)
    }

    private fun scheduleSave(debounce: Boolean) {
        val source = resources ?: return
        if (!canPosition || prefsRevision == savedRevision) return
        val revision = prefsRevision
        val snapshot = prefs
        saveJob?.cancel()
        saveJob = work.launch {
            if (debounce) delay(450)
            prefsLock.withLock {
                // A cancelled debounce that has started writing must finish before a newer write.
                withContext(NonCancellable) {
                    val success = writePrefs(source.session.sessionId, snapshot)
                    if (success) savedRevision = revision
                    if (active && revision == prefsRevision) prefsSaveFailed = !success
                }
            }
        }
    }

    private suspend fun writePrefs(sessionId: String, snapshot: ReaderPrefsDto): Boolean =
        withContext(Dispatchers.IO) { runCatching { client.saveReaderPrefs(sessionId, snapshot) }.isSuccess }

    fun retrySave() = scheduleSave(debounce = false)

    internal fun background() {
        foreground = false
        renderJob?.cancel()
        resources?.renderer?.trimPrefetchCache(pageIndex)
        scheduleSave(debounce = false)
        edits.flushInBackground()
    }

    internal fun resume() {
        foreground = true
        loadOverlay()
        links.refresh()
        render()
    }

    fun startSearch() {
        if (!canSearch || searching || query.isBlank()) return
        activeQuery = query.trim()
        searchOrigin = pageIndex
        hits = emptyList()
        pagesSearched = 0
        unextractablePages = emptyList()
        skippedBudgetPages = emptyList()
        nextPageIndex = null
        searchBatch(null)
    }

    val canContinueSearch get() = !searching && nextPageIndex != null && query.trim() == activeQuery

    fun continueSearch() {
        if (!searching && query.trim() == activeQuery) nextPageIndex?.let(::searchBatch)
    }

    @OptIn(ExperimentalUuidApi::class)
    private fun searchBatch(start: Int?) {
        val source = resources ?: return
        val request = SearchRequest(Uuid.random().toString())
        searchRequest = request
        searching = true
        searchCancelled = false
        searchIssue = null
        searchProgress = null
        val batchQuery = activeQuery
        val origin = searchOrigin
        work.launch {
            try {
                val result = withContext(Dispatchers.IO) {
                    if (request.cancelled.value) return@withContext null
                    client.searchPdfText(source.session.sessionId, request.id, batchQuery, origin, start,
                        StudyProgressListener { id, progress ->
                            if (id == request.id) {
                                if (request.cancelled.value) runCatching { client.cancelStudyTask(id) }
                                else work.launch {
                                    if (active && resources === source && searchRequest === request && !request.cancelled.value) {
                                        searchProgress = progress
                                    }
                                }
                            }
                        })
                }
                if (active && resources === source && searchRequest === request && !request.cancelled.value &&
                    result?.sessionId == source.session.sessionId
                ) {
                    hits = hits + result.hits
                    pagesSearched += result.pagesSearched
                    unextractablePages = (unextractablePages + result.unextractablePages).distinct()
                    skippedBudgetPages = (skippedBudgetPages + result.skippedBudgetPages).distinct()
                    nextPageIndex = result.nextPageIndex
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                if (active && searchRequest === request && !request.cancelled.value) {
                    searchIssue = if ((error as? ReaderException)?.code == "input_limit_exceeded") {
                        ReaderIssue.SearchQueryTooLong
                    } else {
                        ReaderIssue.from(error)
                    }
                }
            } finally {
                if (active && searchRequest === request) {
                    searching = false
                    searchProgress = null
                    searchCancelled = request.cancelled.value
                    searchRequest = null
                }
            }
        }
    }

    fun cancelSearch() {
        val current = searchRequest ?: return
        current.cancelled.value = true
        work.launch(Dispatchers.IO) { runCatching { client.cancelStudyTask(current.id) } }
    }

    fun jumpToHit(hit: PdfSearchHitDto) {
        if (!canPosition || hit.pageIndex !in 0 until pageCount) return
        edits.beforeNavigation {
            changePage(hit.pageIndex)
            highlightedParagraphId = hit.paragraphId
            paragraphFocusSequence++
            panel = ReaderPanel.Text
        }
    }

    internal fun stop(cleanup: CoroutineScope, preceding: Job?): Job {
        active = false
        links.stop()
        val source = resources
        renderedPage = null
        val request = searchRequest
        request?.cancelled?.value = true
        val persist = canPosition
        val snapshot = prefs
        val worker = work.coroutineContext[Job]
        work.cancel()
        return cleanup.launch {
            if (request != null) runCatching { client.cancelStudyTask(request.id) }
            worker?.join()
            preceding?.join()
            withContext(Dispatchers.Main.immediate) {
                if (source != null) edits.flushOnClose()
                resources = null
            }
            if (persist && source != null && prefsRevision != savedRevision) writePrefs(source.session.sessionId, snapshot)
            closeResources(source?.session, source?.renderer)
        }
    }

    private suspend fun closeResources(session: ReaderSessionDto?, renderer: PdfRenderSession?) =
        withContext(NonCancellable + Dispatchers.IO) {
            runCatching { renderer?.close() }
            if (session != null) runCatching { client.closePdfReader(session.sessionId) }
        }
}
