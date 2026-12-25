package com.saltnote.ui.state

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.saltnote.bridge.*
import com.saltnote.ui.platform.currentDayWindow
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MistakeState internal constructor(
    private val scope: CoroutineScope,
    private var clientProvider: () -> SaltNoteClient,
    private val onNotify: (String) -> Unit,
    private val onVaultMutated: () -> Unit,
) {
    var mistakes by mutableStateOf<List<MistakeSummaryDto>>(emptyList())
        private set
    var filterStage by mutableStateOf<MistakeStageDto?>(null)
        private set
    var filterReason by mutableStateOf<MistakeReasonDto?>(null)
        private set
    var filterGoalId by mutableStateOf<String?>(null)
        private set
    var filterMaterialId by mutableStateOf<String?>(null)
        private set
    var dueOnly by mutableStateOf(false)
        private set
    var includePrivate by mutableStateOf(false)
        private set
    var selectedMistakeIds by mutableStateOf<Set<String>>(emptySet())
        private set
    var isLoading by mutableStateOf(false)
        private set
    var errorMessage by mutableStateOf<String?>(null)
        private set
    private var refreshSeq: Long = 0L

    val openMistakeCount: Int
        get() = mistakes.count {
            it.stage == MistakeStageDto.PendingRetry || it.stage == MistakeStageDto.Consolidating
        }

    internal fun rebindClient(provider: () -> SaltNoteClient) {
        refreshSeq++
        clientProvider = provider
        mistakes = emptyList()
        filterStage = null
        filterReason = null
        filterGoalId = null
        filterMaterialId = null
        dueOnly = false
        includePrivate = false
        selectedMistakeIds = emptySet()
        isLoading = false
        errorMessage = null
    }

    fun refresh() {
        val client = clientProvider()
        val reqSeq = ++refreshSeq
        val filter = MistakeFilterDto(
            goalId = filterGoalId,
            materialId = filterMaterialId,
            reason = filterReason,
            stage = filterStage,
            dueOnOrBeforeDate = if (dueOnly) currentDayWindow().localDate else null,
            includePrivate = includePrivate,
        )
        isLoading = true
        scope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    client.listMistakes(filter)
                }
            }.onSuccess { list ->
                if (client !== clientProvider() || reqSeq != refreshSeq) return@onSuccess
                mistakes = list
                val validIds = list.map { it.mistakeId }.toSet()
                selectedMistakeIds = selectedMistakeIds.intersect(validIds)
                errorMessage = null
                isLoading = false
            }.onFailure { err ->
                if (client !== clientProvider() || reqSeq != refreshSeq) return@onFailure
                errorMessage = err.message
                isLoading = false
            }
        }
    }

    fun updateFilters(
        stage: MistakeStageDto? = filterStage,
        reason: MistakeReasonDto? = filterReason,
        goalId: String? = filterGoalId,
        materialId: String? = filterMaterialId,
        dueOnly: Boolean = this.dueOnly,
        includePrivate: Boolean = this.includePrivate,
    ) {
        filterStage = stage
        filterReason = reason
        filterGoalId = goalId
        filterMaterialId = materialId
        this.dueOnly = dueOnly
        this.includePrivate = includePrivate
        refresh()
    }

    fun toggleSelection(mistakeId: String) {
        selectedMistakeIds = if (mistakeId in selectedMistakeIds) {
            selectedMistakeIds - mistakeId
        } else {
            selectedMistakeIds + mistakeId
        }
    }

    fun recordAction(
        mistake: MistakeSummaryDto,
        kind: MistakeEventKindDto,
        nextRetryDate: String? = null,
    ) {
        val client = clientProvider()
        scope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    client.recordMistakeAction(
                        MistakeActionRequestDto(
                            mistakeId = mistake.mistakeId,
                            pageId = mistake.pageId,
                            kind = kind,
                            localDate = currentDayWindow().localDate,
                            nextRetryDate = nextRetryDate,
                        ),
                    )
                    client.flushDeltas()
                }
            }.onSuccess {
                if (client !== clientProvider()) return@onSuccess
                onVaultMutated()
                refresh()
            }.onFailure { err ->
                if (client !== clientProvider()) return@onFailure
                errorMessage = err.message
                onNotify(err.message ?: "Failed to update mistake")
            }
        }
    }
}
