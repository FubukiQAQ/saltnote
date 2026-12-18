package com.saltnote.bridge

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
enum class BacklinkObjectKind {
    @SerialName("note") Note,
    @SerialName("flashcard") Flashcard,
    @SerialName("annotation") Annotation,
    @SerialName("ink_page") InkPage,
    @SerialName("recall") Recall,
    @SerialName("exam_item") ExamItem,
    @SerialName("mistake") Mistake,
}

@Serializable
data class BacklinkOccurrence(
    val occurrence: Int,
    @SerialName("ref_id") val refId: String?,
    @SerialName("page_index") val pageIndex: Int?,
    @SerialName("source_hash") val sourceHash: String?,
    @SerialName("char_offset") val charOffset: Int?,
    @SerialName("anchor_kind") val anchorKind: AnchorKindDto?,
    val snippet: String?,
    @SerialName("is_stale") val isStale: Boolean,
)

@Serializable
data class MaterialBacklinkItem(
    @SerialName("object_kind") val objectKind: BacklinkObjectKind,
    @SerialName("object_id") val objectId: String,
    @SerialName("from_page_id") val fromPageId: String,
    @SerialName("from_page_title") val fromPageTitle: String,
    @SerialName("from_doc_id") val fromDocId: String?,
    val title: String,
    val summary: String,
    @SerialName("is_private_source") val isPrivateSource: Boolean,
    @SerialName("has_stale_ref") val hasStaleRef: Boolean,
    @SerialName("occurrence_count") val occurrenceCount: Int,
    val occurrences: List<BacklinkOccurrence>,
    @SerialName("updated_at_utc") val updatedAtUtc: Long,
    @SerialName("is_due") val isDue: Boolean?,
    @SerialName("is_leech") val isLeech: Boolean?,
    @SerialName("annotation_kind") val annotationKind: PdfAnnotationKindDto?,
    @SerialName("stroke_count") val strokeCount: Int?,
)

@Serializable
data class ListMaterialBacklinksRequest(
    @SerialName("material_id") val materialId: String,
    @SerialName("source_hash") val sourceHash: String? = null,
    @SerialName("page_index") val pageIndex: Int? = null,
    @SerialName("ref_id") val refId: String? = null,
    val kind: BacklinkObjectKind? = null,
    @SerialName("material_only") val materialOnly: Boolean = false,
    @SerialName("include_private") val includePrivate: Boolean = false,
    val cursor: String? = null,
    val limit: Int? = null,
)

@Serializable
data class ListMaterialBacklinksResult(
    val items: List<MaterialBacklinkItem>,
    @SerialName("next_cursor") val nextCursor: String?,
    @SerialName("stale_count") val staleCount: Int,
    @SerialName("index_refresh_pending") val indexRefreshPending: Boolean,
)

// ============================================================================
// Salt Atlas Learning Map & Material-Scoped Review (v0.8-beta Section 6)
// ============================================================================

@Serializable
enum class AtlasStatusDto {
    @SerialName("incomplete") Incomplete,
    @SerialName("unassessed") Unassessed,
    @SerialName("focus_review") FocusReview,
    @SerialName("due_review") DueReview,
    @SerialName("recently_stable") RecentlyStable,
    @SerialName("learning") Learning,
}

@Serializable
enum class AtlasReasonCodeDto {
    @SerialName("pending_sync") PendingSync,
    @SerialName("index_refresh_pending") IndexRefreshPending,
    @SerialName("state_refresh_needed") StateRefreshNeeded,
    @SerialName("no_reviews_yet") NoReviewsYet,
    @SerialName("has_unpracticed_cards") HasUnpracticedCards,
    @SerialName("has_leech_card") HasLeechCard,
    @SerialName("low_retrievability") LowRetrievability,
    @SerialName("has_due_cards") HasDueCards,
    @SerialName("high_retrievability") HighRetrievability,
    @SerialName("in_progress") InProgress,
    @SerialName("has_annotations_only") HasAnnotationsOnly,
}

@Serializable
data class AtlasPageSummaryDto(
    @SerialName("page_index") val pageIndex: Int,
    val status: AtlasStatusDto,
    val reasons: List<AtlasReasonCodeDto> = emptyList(),
    @SerialName("linked_card_count") val linkedCardCount: Int = 0,
    @SerialName("assessed_card_count") val assessedCardCount: Int = 0,
    @SerialName("unpracticed_card_count") val unpracticedCardCount: Int = 0,
    @SerialName("due_card_count") val dueCardCount: Int = 0,
    @SerialName("leech_card_count") val leechCardCount: Int = 0,
    @SerialName("estimated_retrievability") val estimatedRetrievability: Float? = null,
    @SerialName("retrievability_sample_count") val retrievabilitySampleCount: Int = 0,
    @SerialName("min_retrievability") val minRetrievability: Float? = null,
    @SerialName("risk_card_ids") val riskCardIds: List<String> = emptyList(),
    @SerialName("annotation_count") val annotationCount: Int = 0,
    @SerialName("ink_stroke_count") val inkStrokeCount: Int = 0,
    @SerialName("recall_count") val recallCount: Int = 0,
    @SerialName("last_recall_utc") val lastRecallUtc: Long? = null,
    @SerialName("last_recall_assisted") val lastRecallAssisted: Boolean? = null,
    @SerialName("adopted_missing_count") val adoptedMissingCount: Int = 0,
    @SerialName("recall_created_card_count") val recallCreatedCardCount: Int = 0,
    @SerialName("exam_count") val examCount: Int = 0,
    @SerialName("open_mistake_count") val openMistakeCount: Int = 0,
    @SerialName("state_refresh_needed") val stateRefreshNeeded: Boolean = false,
)

@Serializable
data class AtlasAggregateMetricsDto(
    val status: AtlasStatusDto,
    val reasons: List<AtlasReasonCodeDto> = emptyList(),
    @SerialName("total_pages") val totalPages: Int? = null,
    @SerialName("linked_page_count") val linkedPageCount: Int = 0,
    @SerialName("assessed_page_count") val assessedPageCount: Int = 0,
    @SerialName("distinct_card_count") val distinctCardCount: Int = 0,
    @SerialName("assessed_card_count") val assessedCardCount: Int = 0,
    @SerialName("unpracticed_card_count") val unpracticedCardCount: Int = 0,
    @SerialName("due_card_count") val dueCardCount: Int = 0,
    @SerialName("leech_card_count") val leechCardCount: Int = 0,
    @SerialName("estimated_retrievability") val estimatedRetrievability: Float? = null,
    @SerialName("retrievability_sample_count") val retrievabilitySampleCount: Int = 0,
    @SerialName("min_retrievability") val minRetrievability: Float? = null,
    @SerialName("risk_card_ids") val riskCardIds: List<String> = emptyList(),
    @SerialName("annotation_page_count") val annotationPageCount: Int = 0,
    @SerialName("recall_count") val recallCount: Int = 0,
    @SerialName("last_recall_utc") val lastRecallUtc: Long? = null,
    @SerialName("last_recall_assisted") val lastRecallAssisted: Boolean? = null,
    @SerialName("adopted_missing_count") val adoptedMissingCount: Int = 0,
    @SerialName("recall_created_card_count") val recallCreatedCardCount: Int = 0,
    @SerialName("exam_count") val examCount: Int = 0,
    @SerialName("open_mistake_count") val openMistakeCount: Int = 0,
    @SerialName("state_refresh_needed") val stateRefreshNeeded: Boolean = false,
)

@Serializable
data class AtlasRangeSummaryDto(
    val name: String,
    val ranges: List<PageRangeDto>,
    val metrics: AtlasAggregateMetricsDto,
)

@Serializable
data class MaterialAtlasRequestDto(
    @SerialName("material_id") val materialId: String,
    @SerialName("source_hash") val sourceHash: String,
    @SerialName("total_pages") val totalPages: Int? = null,
    val ranges: List<PageRangeDto> = emptyList(),
    @SerialName("named_ranges") val namedRanges: List<NamedPageRangeDto> = emptyList(),
    @SerialName("as_of_utc_ms") val asOfUtcMs: Long? = null,
    @SerialName("include_private") val includePrivate: Boolean = false,
)

@Serializable
data class MaterialAtlasSummaryDto(
    @SerialName("material_id") val materialId: String,
    @SerialName("source_hash") val sourceHash: String,
    @SerialName("as_of_utc_ms") val asOfUtcMs: Long,
    val whole: AtlasAggregateMetricsDto,
    @SerialName("selected_scope") val selectedScope: AtlasAggregateMetricsDto? = null,
    @SerialName("named_ranges") val namedRanges: List<AtlasRangeSummaryDto> = emptyList(),
    val pages: List<AtlasPageSummaryDto> = emptyList(),
    @SerialName("priority_pages") val priorityPages: List<Int> = emptyList(),
    @SerialName("index_refresh_pending") val indexRefreshPending: Boolean = false,
    @SerialName("pending_sync") val pendingSync: Boolean = false,
)

@Serializable
data class AtlasPageCardItemDto(
    @SerialName("card_id") val cardId: String,
    @SerialName("page_id") val pageId: String,
    val front: String,
    @SerialName("is_due") val isDue: Boolean,
    @SerialName("is_leech") val isLeech: Boolean,
    @SerialName("is_unpracticed") val isUnpracticed: Boolean,
    val retrievability: Float? = null,
    @SerialName("due_at_utc") val dueAtUtc: Long,
    val reps: Int,
    val lapses: Int,
    val state: Int,
    @SerialName("ref_ids") val refIds: List<String> = emptyList(),
)

@Serializable
data class AtlasPageDetailDto(
    val summary: AtlasPageSummaryDto,
    val cards: List<AtlasPageCardItemDto> = emptyList(),
)

@Serializable
data class MaterialReviewSessionRequestDto(
    @SerialName("material_id") val materialId: String,
    @SerialName("source_hash") val sourceHash: String,
    @SerialName("page_ranges") val pageRanges: List<PageRangeDto> = emptyList(),
    @SerialName("budget_seconds") val budgetSeconds: Int = 300,
    @SerialName("energy_level") val energyLevel: Int = 2,
    @SerialName("rescue_mode") val rescueMode: Boolean = true,
    @SerialName("as_of_utc_ms") val asOfUtcMs: Long? = null,
)
