package com.saltnote.ui.state

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.saltnote.bridge.AtlasPageDetailDto
import com.saltnote.bridge.MaterialAtlasRequestDto
import com.saltnote.bridge.MaterialAtlasSummaryDto
import com.saltnote.bridge.MaterialItemViewDto
import com.saltnote.bridge.NamedPageRangeDto
import com.saltnote.bridge.PageRangeDto
import com.saltnote.bridge.SaltNoteClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class AtlasState internal constructor(
    private val client: SaltNoteClient,
    val material: MaterialItemViewDto,
    val sourceHash: String,
    val totalPages: Int?,
    initialNamedRanges: List<NamedPageRangeDto>,
    initialSelectedPage: Int? = null,
    private val onPersistNamedRange: ((name: String, start: Int, end: Int) -> Unit)? = null,
    private val onRemoveNamedRange: ((name: String) -> Unit)? = null,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var active = true
    private var loadJob: Job? = null
    private var detailJob: Job? = null
    private var minuteTickerJob: Job? = null
    private var requestSeq = 0L
    private var detailSeq = 0L

    var namedRanges by mutableStateOf(initialNamedRanges)
        private set
    var selectedRangeName by mutableStateOf<String?>(null)
        private set
    var selectedPageIndex by mutableStateOf<Int?>(initialSelectedPage)
        private set
    var summary by mutableStateOf<MaterialAtlasSummaryDto?>(null)
        private set
    var pageDetail by mutableStateOf<AtlasPageDetailDto?>(null)
        private set
    var loading by mutableStateOf(true)
        private set
    var detailLoading by mutableStateOf(false)
        private set
    var failed by mutableStateOf(false)
        private set
    var rebuildingIndex by mutableStateOf(false)
        private set

    val activeRanges: List<PageRangeDto>
        get() = selectedRangeName?.let { name ->
            namedRanges.firstOrNull { it.name == name }?.ranges
        }.orEmpty()

    init {
        refresh()
        startMinuteRefreshTicker()
    }

    private fun startMinuteRefreshTicker() {
        minuteTickerJob?.cancel()
        minuteTickerJob = scope.launch {
            while (isActive && active) {
                delay(60_000L)
                if (active) refresh(silent = true)
            }
        }
    }

    fun refresh(silent: Boolean = false) {
        if (!active) return
        val seq = ++requestSeq
        loadJob?.cancel()
        if (!silent) loading = true
        failed = false
        val req = MaterialAtlasRequestDto(
            materialId = material.material.materialId,
            sourceHash = sourceHash,
            totalPages = totalPages,
            ranges = activeRanges,
            namedRanges = namedRanges,
            includePrivate = material.pageIsPrivate,
        )
        loadJob = scope.launch {
            try {
                val res = withContext(Dispatchers.IO) { client.getMaterialAtlas(req) }
                if (!active || seq != requestSeq) return@launch
                summary = res
                failed = false
                val targetPage = selectedPageIndex ?: res.priorityPages.firstOrNull() ?: res.pages.firstOrNull()?.pageIndex
                if (targetPage != null) {
                    loadPageDetail(targetPage)
                } else {
                    pageDetail = null
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                if (active && seq == requestSeq) failed = true
            } finally {
                if (active && seq == requestSeq) loading = false
            }
        }
    }

    fun selectPage(pageIndex: Int) {
        selectedPageIndex = pageIndex
        loadPageDetail(pageIndex)
    }

    private fun loadPageDetail(pageIndex: Int) {
        if (!active) return
        selectedPageIndex = pageIndex
        val seq = ++detailSeq
        detailJob?.cancel()
        detailLoading = true
        detailJob = scope.launch {
            try {
                val detail = withContext(Dispatchers.IO) {
                    client.getMaterialAtlasPageDetail(
                        materialId = material.material.materialId,
                        sourceHash = sourceHash,
                        pageIndex = pageIndex,
                        includePrivate = material.pageIsPrivate,
                    )
                }
                if (!active || seq != detailSeq) return@launch
                pageDetail = detail
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                if (active && seq == detailSeq) pageDetail = null
            } finally {
                if (active && seq == detailSeq) detailLoading = false
            }
        }
    }

    fun selectNamedRange(name: String?) {
        val next = if (selectedRangeName == name) null else name
        selectedRangeName = next
        refresh()
    }

    fun addNamedRange(name: String, startPage: Int, endPage: Int) {
        val trimmed = name.trim()
        if (trimmed.isEmpty() || startPage < 0 || endPage < startPage) return
        if (totalPages != null && endPage >= totalPages) return
        namedRanges = namedRanges.filterNot { it.name == trimmed } +
            NamedPageRangeDto(trimmed, listOf(PageRangeDto(startPage, endPage)))
        onPersistNamedRange?.invoke(trimmed, startPage, endPage)
        selectedRangeName = trimmed
        refresh()
    }

    fun removeNamedRange(name: String) {
        namedRanges = namedRanges.filterNot { it.name == name }
        if (selectedRangeName == name) selectedRangeName = null
        onRemoveNamedRange?.invoke(name)
        refresh()
    }

    fun rebuildIndex() {
        if (!active || rebuildingIndex) return
        rebuildingIndex = true
        scope.launch {
            val ok = withContext(Dispatchers.IO) { runCatching { client.rebuildStudyIndex() }.isSuccess }
            if (!active) return@launch
            rebuildingIndex = false
            if (ok) refresh() else failed = true
        }
    }

    internal fun stop() {
        active = false
        minuteTickerJob?.cancel()
        loadJob?.cancel()
        detailJob?.cancel()
        scope.cancel()
    }
}
