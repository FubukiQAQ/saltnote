package com.saltnote.ui.state

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.saltnote.bridge.CardMaterialSourceSummary
import com.saltnote.bridge.ListMaterialBacklinksRequest
import com.saltnote.bridge.MaterialBacklinkItem
import com.saltnote.bridge.MaterialItemViewDto
import com.saltnote.bridge.SaltNoteClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class BacklinksScopeMode { ThisPage, WholeMaterial, MaterialOnly }

data class CardDetailRequest(
    val pageId: String,
    val cardId: String,
    val front: String,
    val back: String,
    val isDue: Boolean = false,
    val isLeech: Boolean = false,
    val availableAnchorRefIds: List<Pair<String, String>> = emptyList(),
)

data class CardSourcePickerRequest(
    val pageId: String,
    val cardId: String,
    val sources: List<CardMaterialSourceSummary>,
    val inScopeRefIds: Set<String> = emptySet(),
)

class MaterialLinksState internal constructor(
    private val client: SaltNoteClient,
    val materialId: String,
    val ownerPageIsPrivate: Boolean,
    initialMode: BacklinksScopeMode = BacklinksScopeMode.ThisPage,
    initialSourceHash: String? = null,
    initialPageIndex: Int? = null,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var active = true
    private var loadJob: Job? = null
    private var requestSeq = 0L

    var sourceHash by mutableStateOf(initialSourceHash)
        private set
    var pageIndex by mutableStateOf(initialPageIndex)
        private set
    var mode by mutableStateOf(initialMode)
        private set
    var filterRefId by mutableStateOf<String?>(null)
        private set
    var includePrivate by mutableStateOf(ownerPageIsPrivate)
        private set

    var items by mutableStateOf<List<MaterialBacklinkItem>>(emptyList())
        private set
    var nextCursor by mutableStateOf<String?>(null)
        private set
    var staleCount by mutableStateOf(0)
        private set
    var indexRefreshPending by mutableStateOf(false)
        private set
    var loading by mutableStateOf(false)
        private set
    var loadingMore by mutableStateOf(false)
        private set
    var failed by mutableStateOf(false)
        private set
    var rebuildingIndex by mutableStateOf(false)
        private set

    fun updatePageContext(nextSourceHash: String?, nextPageIndex: Int?) {
        val changed = sourceHash != nextSourceHash || pageIndex != nextPageIndex
        sourceHash = nextSourceHash
        pageIndex = nextPageIndex
        if (changed) {
            filterRefId = null
            if (mode == BacklinksScopeMode.ThisPage) refresh()
        }
    }

    fun selectMode(next: BacklinksScopeMode) {
        if (mode == next && filterRefId == null) return
        mode = next
        if (next != BacklinksScopeMode.ThisPage) filterRefId = null
        refresh()
    }

    fun filterByAnchor(refId: String?) {
        if (filterRefId == refId && (refId == null || mode == BacklinksScopeMode.ThisPage)) return
        filterRefId = refId
        if (refId != null) mode = BacklinksScopeMode.ThisPage
        refresh()
    }

    fun setIncludePrivateContext(enabled: Boolean) {
        if (includePrivate == enabled) return
        includePrivate = enabled
        refresh()
    }

    fun refresh() {
        if (!active) return
        val req = buildRequest(cursor = null) ?: run {
            items = emptyList()
            nextCursor = null
            staleCount = 0
            loading = false
            loadingMore = false
            failed = false
            return
        }
        val seq = ++requestSeq
        loadJob?.cancel()
        loading = true
        loadingMore = false
        failed = false
        loadJob = scope.launch {
            try {
                val res = withContext(Dispatchers.IO) { client.listMaterialBacklinks(req) }
                if (!active || seq != requestSeq) return@launch
                items = res.items
                nextCursor = res.nextCursor
                staleCount = res.staleCount
                indexRefreshPending = res.indexRefreshPending
                failed = false
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                if (active && seq == requestSeq) failed = true
            } finally {
                if (active && seq == requestSeq) loading = false
            }
        }
    }

    fun loadMore() {
        if (!active || loading || loadingMore) return
        val cursor = nextCursor ?: return
        val req = buildRequest(cursor = cursor) ?: return
        val seq = ++requestSeq
        loadJob?.cancel()
        loadingMore = true
        loadJob = scope.launch {
            try {
                val res = withContext(Dispatchers.IO) { client.listMaterialBacklinks(req) }
                if (!active || seq != requestSeq) return@launch
                val existingKeys = items.map { it.objectKind to it.objectId }.toHashSet()
                items = items + res.items.filter { existingKeys.add(it.objectKind to it.objectId) }
                nextCursor = res.nextCursor
                staleCount = res.staleCount
                indexRefreshPending = res.indexRefreshPending
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                if (active && seq == requestSeq) failed = true
            } finally {
                if (active && seq == requestSeq) loadingMore = false
            }
        }
    }

    fun rebuildIndex() {
        if (!active || rebuildingIndex) return
        val seq = ++requestSeq
        rebuildingIndex = true
        scope.launch {
            val ok = withContext(Dispatchers.IO) { runCatching { client.rebuildStudyIndex() }.isSuccess }
            if (!active) return@launch
            rebuildingIndex = false
            if (ok && seq == requestSeq) {
                indexRefreshPending = false
                refresh()
            } else if (!ok && seq == requestSeq) {
                failed = true
            }
        }
    }

    private fun buildRequest(cursor: String?): ListMaterialBacklinksRequest? = when (mode) {
        BacklinksScopeMode.ThisPage -> {
            val hash = sourceHash ?: return null
            val page = pageIndex ?: return null
            ListMaterialBacklinksRequest(
                materialId = materialId,
                sourceHash = hash,
                pageIndex = page,
                refId = filterRefId,
                materialOnly = false,
                includePrivate = includePrivate,
                cursor = cursor,
                limit = 30,
            )
        }
        BacklinksScopeMode.WholeMaterial -> ListMaterialBacklinksRequest(
            materialId = materialId,
            sourceHash = null,
            pageIndex = null,
            refId = null,
            materialOnly = false,
            includePrivate = includePrivate,
            cursor = cursor,
            limit = 30,
        )
        BacklinksScopeMode.MaterialOnly -> ListMaterialBacklinksRequest(
            materialId = materialId,
            sourceHash = null,
            pageIndex = null,
            refId = null,
            materialOnly = true,
            includePrivate = includePrivate,
            cursor = cursor,
            limit = 30,
        )
    }

    internal fun stop() {
        active = false
        loadJob?.cancel()
        scope.cancel()
    }
}

internal data class StandaloneMaterialBacklinks(
    val material: MaterialItemViewDto,
    val state: MaterialLinksState,
)
