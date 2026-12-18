package com.saltnote.ui.state

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import com.saltnote.bridge.CardMaterialSourceSummary
import com.saltnote.bridge.MaterialItemViewDto
import com.saltnote.bridge.MaterialSourceStatus
import com.saltnote.bridge.PdfPageText
import com.saltnote.bridge.PdfParagraph
import com.saltnote.bridge.ResolvedMaterialSource
import com.saltnote.bridge.SaltNoteClient
import com.saltnote.ui.platform.MaterialFileTooLargeException
import com.saltnote.ui.platform.PdfPageRenderResult
import com.saltnote.ui.platform.deleteStagedMaterialFile
import com.saltnote.ui.platform.getPdfPageCount
import com.saltnote.ui.platform.renderPdfPageBitmap
import com.saltnote.ui.platform.stageMaterialSourceFile
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class PdfSourcePreviewState internal constructor(private val scope: CoroutineScope) {
    var isOpen by mutableStateOf(false)
        private set
    var isLoading by mutableStateOf(false)
        private set
    var filePath by mutableStateOf<String?>(null)
        private set
    var snapshotFilePath by mutableStateOf<String?>(null)
        private set
    var pageIndex by mutableStateOf<Int?>(null)
        private set
    var pageCount by mutableStateOf<Int?>(null)
        private set
    var zoom by mutableStateOf(1f)
        private set
    var centerX by mutableStateOf(0.5f)
        private set
    var centerY by mutableStateOf(0.5f)
        private set
    var bitmaps by mutableStateOf<Map<Int, ImageBitmap>>(emptyMap())
        private set
    var paragraphs by mutableStateOf<List<PdfParagraph>>(emptyList())
        private set
    var highlightedParagraphId by mutableStateOf<String?>(null)
        private set
    var excerpt by mutableStateOf<String?>(null)
        private set
    var status by mutableStateOf<MaterialSourceStatus?>(null)
        private set
    var renderFailed by mutableStateOf(false)
        private set
    var material by mutableStateOf<MaterialItemViewDto?>(null)
        private set

    internal var readerRequest by mutableStateOf<PdfReaderRequest?>(null)
        private set
    internal var targetCardId: String? = null
        private set
    internal var targetCardPageId: String? = null
        private set

    private var refId: String? = null
    private var sourceClient: SaltNoteClient? = null
    private var materialId: String? = null
    private var temporaryFile: String? = null
    private var citedPage: Int? = null
    private var citedParagraph: String? = null
    private var knownPages = emptyMap<Int, List<PdfParagraph>>()
    private var openJob: Job? = null
    private var renderJob: Job? = null
    private var openVersion = 0L

    fun close() {
        openVersion++
        openJob?.cancel()
        renderJob?.cancel()
        val render = renderJob
        val opening = openJob
        temporaryFile?.let { path ->
            scope.launch(start = CoroutineStart.UNDISPATCHED) {
                withContext(NonCancellable) {
                    opening?.join()
                    render?.join()
                    release(path)
                }
            }
        }
        temporaryFile = null
        isOpen = false
        isLoading = false
        filePath = null
        snapshotFilePath = null
        pageIndex = null
        pageCount = null
        zoom = 1f
        centerX = 0.5f
        centerY = 0.5f
        bitmaps = emptyMap()
        paragraphs = emptyList()
        highlightedParagraphId = null
        excerpt = null
        status = null
        renderFailed = false
        material = null
        readerRequest = null
        targetCardId = null
        targetCardPageId = null
        refId = null
        sourceClient = null
        materialId = null
        citedPage = null
        citedParagraph = null
        knownPages = emptyMap()
    }

    internal fun openReference(
        client: SaltNoteClient,
        id: String,
        reference: String,
        fallback: CardMaterialSourceSummary? = null,
        fallbackPage: Int? = null,
        cardId: String? = null,
        cardPageId: String? = null,
    ) {
        close()
        sourceClient = client
        materialId = id
        refId = reference
        targetCardId = cardId
        targetCardPageId = cardPageId
        pageIndex = fallback?.pageIndex ?: fallbackPage
        highlightedParagraphId = fallback?.paragraphId
        excerpt = fallback?.excerpt
        isOpen = true
        isLoading = true
        val version = openVersion
        openJob = scope.launch {
            // Keep ownership of the staged copy across dispatcher switches, even on cancellation.
            var staged: Pair<String, Boolean>? = null
            try {
                val resolved = withContext(Dispatchers.IO) {
                    val initial = client.resolveMaterialSource(id, reference)
                    val binding = initial.materialView?.localUriOrPath
                    if (initial.status == MaterialSourceStatus.MissingFile && binding?.startsWith("content://") == true) {
                        try {
                            staged = stageMaterialSourceFile(binding, "pdf")
                        } catch (_: MaterialFileTooLargeException) {
                            return@withContext initial.copy(status = MaterialSourceStatus.VersionChanged)
                        }
                        staged?.let {
                            runCatching { client.resolveMaterialSource(id, reference, it.first) }.getOrNull()
                        } ?: initial
                    } else {
                        initial
                    }
                }
                if (version != openVersion) return@launch
                val loaded = staged
                if (loaded?.second == true && loaded.first == resolved.filePath) {
                    temporaryFile = loaded.first
                    staged = null
                }
                applyReference(resolved)
                loadPageCount(version)
            } catch (error: Exception) {
                ensureActive()
                if (version == openVersion) status = MaterialSourceStatus.NotFound
            } finally {
                staged?.takeIf { it.second }?.let { release(it.first) }
                if (version == openVersion) isLoading = false
            }
        }
    }

    private fun applyReference(source: ResolvedMaterialSource) {
        material = source.materialView
        val ref = source.sourceRef
        readerRequest = source.materialView?.let { item ->
            ref?.let {
                PdfReaderRequest(item, it.sourceHash, it.pageIndex, it.refId,
                    resolvedSource = source.copy(filePath = null, snapshotFilePath = null))
            }
        }
        status = source.status
        filePath = source.filePath
        snapshotFilePath = source.snapshotFilePath
        pageIndex = source.pageIndex ?: pageIndex
        citedPage = pageIndex
        citedParagraph = if (source.anchorFallbackReason == null) source.paragraphId ?: highlightedParagraphId else null
        highlightedParagraphId = citedParagraph
        excerpt = source.excerpt ?: excerpt
        paragraphs = source.paragraphs
        pageIndex?.let { knownPages = mapOf(it to source.paragraphs) }
    }

    internal fun refreshReference() {
        val client = sourceClient ?: return
        val id = materialId ?: return
        val reference = refId ?: return
        openReference(client, id, reference, cardId = targetCardId, cardPageId = targetCardPageId)
    }

    internal fun openDraft(
        client: SaltNoteClient,
        item: MaterialItemViewDto,
        snapshotPath: String?,
        pages: List<PdfPageText>,
    ) {
        close()
        sourceClient = client
        materialId = item.material.materialId
        material = item
        snapshotFilePath = snapshotPath
        filePath = snapshotPath ?: item.material.assetRelPath?.let { "${client.vaultPath}/$it" }
        status = if (filePath == null) MaterialSourceStatus.MissingFile else MaterialSourceStatus.Ready
        knownPages = pages.associate { it.pageIndex to it.paragraphs }
        pageIndex = pages.firstOrNull { it.paragraphs.isNotEmpty() }?.pageIndex ?: pages.firstOrNull()?.pageIndex
        paragraphs = knownPages[pageIndex].orEmpty()
        isOpen = true
        val version = openVersion
        openJob = scope.launch { loadPageCount(version) }
    }

    private suspend fun loadPageCount(version: Long) {
        val path = filePath ?: return
        val count = getPdfPageCount(path)
        if (version != openVersion) return
        pageCount = count
        if (count == null || count <= 0) {
            renderFailed = true
            return
        }
        if (pageIndex == null) pageIndex = 0
        render()
    }

    fun showCitation(index: Int, paragraphId: String) {
        citedPage = index
        citedParagraph = paragraphId
        excerpt = knownPages[index]?.firstOrNull { it.paragraphId == paragraphId }?.text ?: excerpt
        showPage(index)
    }

    fun navigate(offset: Int) {
        val count = pageCount ?: return
        val index = ((pageIndex ?: return) + offset).coerceIn(0, count - 1)
        showPage(index)
    }

    private fun showPage(index: Int) {
        if (pageIndex != index) {
            centerX = 0.5f
            centerY = 0.5f
        }
        pageIndex = index
        highlightedParagraphId = citedParagraph.takeIf { index == citedPage }
        paragraphs = knownPages[index].orEmpty()
        render()
    }

    fun setPreviewZoom(value: Float) =
        updatePreviewViewport(value, if (value == 1f) 0.5f else centerX, if (value == 1f) 0.5f else centerY)

    fun updatePreviewViewport(value: Float, x: Float, y: Float) {
        centerX = x
        centerY = y
        val next = value.coerceIn(0.75f, 2f)
        if (next == zoom) return
        zoom = next
        render(settle = true)
    }

    private fun render(settle: Boolean = false) {
        val client = sourceClient ?: return
        val id = materialId ?: return
        val path = filePath ?: return
        val count = pageCount ?: return
        val index = pageIndex ?: return
        val targetWidth = (1100 * zoom).toInt()
        val indices = listOf(index, index - 1, index + 1).filter { it in 0 until count }
        bitmaps = bitmaps.filterKeys { it in indices }
        renderFailed = index !in indices
        renderJob?.cancel()
        val staged = path.takeIf { snapshotFilePath != null || temporaryFile != null }
        renderJob = scope.launch {
            if (settle) delay(160)
            for (page in indices) {
                if (settle || page !in bitmaps) {
                    val result = renderPdfPageBitmap(path, page, targetWidth, maxPixels = 2_000_000)
                    ensureActive()
                    if (result is PdfPageRenderResult.Rendered) {
                        bitmaps = bitmaps + (page to result.bitmap)
                    } else if (page == index) {
                        renderFailed = true
                    }
                }
                if (page == index && page !in knownPages) {
                    val extracted = withContext(Dispatchers.IO) {
                        runCatching { client.extractMaterialPdfPage(id, staged, page) }.getOrNull()
                    }
                    ensureActive()
                    paragraphs = extracted?.paragraphs.orEmpty()
                }
            }
        }
    }

    private fun release(path: String) {
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            withContext(Dispatchers.IO + NonCancellable) { deleteStagedMaterialFile(path) }
        }
    }
}
