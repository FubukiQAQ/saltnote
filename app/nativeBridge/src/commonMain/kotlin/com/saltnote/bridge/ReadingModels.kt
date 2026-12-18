package com.saltnote.bridge

import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonClassDiscriminator

fun interface StudyProgressListener {
    /** Called on the search thread after each processed page. */
    fun onSearchProgress(requestId: String, progress: PdfSearchProgressDto)
}

class ReaderException(val code: String, message: String?) : Exception(message)

@Serializable
data class PageRangeDto(
    @SerialName("start_page") val startPage: Int,
    @SerialName("end_page") val endPage: Int,
)

@Serializable
enum class AnchorKindDto {
    @SerialName("paragraph") Paragraph,
    @SerialName("region") Region,
    @SerialName("page") Page,
}

@Serializable
data class NormalizedRectDto(val x0: Float, val y0: Float, val x1: Float, val y1: Float)

@Serializable
data class PageGeometryDto(
    @SerialName("coord_version") val coordVersion: Int,
    @SerialName("width_pts") val widthPts: Float,
    @SerialName("height_pts") val heightPts: Float,
    @SerialName("rotation_deg") val rotationDeg: Int,
    @SerialName("crop_box") val cropBox: List<Float>,
    @SerialName("logical_width") val logicalWidth: Float,
    @SerialName("logical_height") val logicalHeight: Float,
    @SerialName("aspect_ratio") val aspectRatio: Float,
)

@Serializable
data class MaterialAnchorDetailDto(
    @SerialName("schema_version") val schemaVersion: Int,
    val kind: AnchorKindDto,
    @SerialName("extractor_version") val extractorVersion: Int? = null,
    @SerialName("paragraph_hash") val paragraphHash: String? = null,
    val rect: NormalizedRectDto? = null,
    val geometry: PageGeometryDto? = null,
)

@Serializable
data class ReaderCapabilitiesDto(
    @SerialName("can_render") val canRender: Boolean,
    @SerialName("can_read_text") val canReadText: Boolean,
    @SerialName("can_search_text") val canSearchText: Boolean,
)

@Serializable
data class ReaderSessionDto(
    @SerialName("session_id") val sessionId: String,
    @SerialName("owner_page_id") val ownerPageId: String,
    @SerialName("material_id") val materialId: String,
    @SerialName("source_hash") val sourceHash: String,
    @SerialName("page_count") val pageCount: Int,
    @SerialName("render_path") val renderPath: String,
    val capabilities: ReaderCapabilitiesDto,
    @SerialName("source_status") val sourceStatus: MaterialSourceStatus,
    @SerialName("expected_hash_mismatch") val expectedHashMismatch: Boolean,
) {
    override fun toString(): String =
        "ReaderSessionDto(sessionId=$sessionId, materialId=$materialId, pageCount=$pageCount, sourceStatus=$sourceStatus)"
}

@Serializable
data class ReaderViewportPrefsDto(
    @SerialName("page_index") val pageIndex: Int = 0,
    val zoom: Float = 1f,
    @SerialName("center_x") val centerX: Float = 0.5f,
    @SerialName("center_y") val centerY: Float = 0.5f,
)

@Serializable
data class ReaderBookmarkDto(
    @SerialName("page_index") val pageIndex: Int,
    val label: String = "",
)

@Serializable
data class NamedPageRangeDto(val name: String, val ranges: List<PageRangeDto>)

@Serializable
data class ReaderPrefsDto(
    val viewport: ReaderViewportPrefsDto = ReaderViewportPrefsDto(),
    val bookmarks: List<ReaderBookmarkDto> = emptyList(),
    @SerialName("named_ranges") val namedRanges: List<NamedPageRangeDto> = emptyList(),
)

@Serializable
data class PdfPageReadResultDto(
    @SerialName("session_id") val sessionId: String,
    @SerialName("page_index") val pageIndex: Int,
    @SerialName("page_text") val pageText: PdfPageText,
    val geometry: PageGeometryDto,
    @SerialName("highlight_count") val highlightCount: Int,
    @SerialName("annotation_count") val annotationCount: Int,
    @SerialName("ink_stroke_count") val inkStrokeCount: Int,
    @SerialName("extractor_version") val extractorVersion: Int = 1,
    @SerialName("paragraph_hashes") val paragraphHashes: Map<String, String> = emptyMap(),
)

@Serializable
data class PdfSearchHitDto(
    @SerialName("page_index") val pageIndex: Int,
    @SerialName("paragraph_id") val paragraphId: String,
    @SerialName("char_offset") val charOffset: Int,
    val excerpt: String,
)

@Serializable
data class PdfSearchProgressDto(
    @SerialName("page_index") val pageIndex: Int,
    @SerialName("pages_searched") val pagesSearched: Int,
    @SerialName("page_count") val pageCount: Int,
    @SerialName("hit_count") val hitCount: Int,
    @SerialName("unextractable_page_count") val unextractablePageCount: Int,
    @SerialName("skipped_budget_page_count") val skippedBudgetPageCount: Int,
)

@Serializable
data class PdfSearchResultDto(
    @SerialName("session_id") val sessionId: String,
    val hits: List<PdfSearchHitDto>,
    @SerialName("pages_searched") val pagesSearched: Int,
    @SerialName("unextractable_pages") val unextractablePages: List<Int>,
    @SerialName("skipped_budget_pages") val skippedBudgetPages: List<Int>,
    @SerialName("next_page_index") val nextPageIndex: Int?,
)

@Serializable
data class ParsedMaterialLinkDto(
    @SerialName("material_id") val materialId: String,
    @SerialName("ref_id") val refId: String?,
    @SerialName("char_offset") val charOffset: Int,
)

@Serializable
enum class PdfAnnotationKindDto {
    @SerialName("paragraph_highlight") ParagraphHighlight,
    @SerialName("region_box") RegionBox,
    @SerialName("sticky_note") StickyNote,
}

@Serializable
data class PdfAnnotationRecordDto(
    @SerialName("annotation_id") val annotationId: String,
    @SerialName("ref_id") val refId: String,
    @SerialName("material_id") val materialId: String,
    @SerialName("source_hash") val sourceHash: String,
    @SerialName("page_index") val pageIndex: Int,
    val kind: PdfAnnotationKindDto,
    @SerialName("color_argb") val colorArgb: Long,
    @SerialName("note_text") val noteText: String,
    @SerialName("anchor_detail") val anchorDetail: MaterialAnchorDetailDto? = null,
    val excerpt: String,
    @SerialName("created_at_utc") val createdAtUtc: Long,
    @SerialName("updated_at_utc") val updatedAtUtc: Long,
    val deleted: Boolean,
    @SerialName("paragraph_id") val paragraphId: String = "",
)

@OptIn(ExperimentalSerializationApi::class)
@JsonClassDiscriminator("kind")
@Serializable
sealed interface PdfAnchorInput {
    @Serializable
    @SerialName("paragraph")
    data class Paragraph(
        @SerialName("page_index") val pageIndex: Int,
        @SerialName("paragraph_id") val paragraphId: String,
        val excerpt: String,
        @SerialName("extractor_version") val extractorVersion: Int,
        @SerialName("paragraph_hash") val paragraphHash: String,
    ) : PdfAnchorInput

    @Serializable
    @SerialName("region")
    data class Region(
        @SerialName("page_index") val pageIndex: Int,
        val rect: NormalizedRectDto,
        val geometry: PageGeometryDto,
        val label: String? = null,
    ) : PdfAnchorInput

    @Serializable
    @SerialName("page")
    data class Page(@SerialName("page_index") val pageIndex: Int, val label: String? = null) : PdfAnchorInput

    @Serializable
    @SerialName("existing_ref")
    data class ExistingRef(@SerialName("ref_id") val refId: String) : PdfAnchorInput
}

@OptIn(ExperimentalSerializationApi::class)
@JsonClassDiscriminator("action")
@Serializable
sealed interface ApplyPdfAnnotationRequest {
    @Serializable
    @SerialName("create")
    data class Create(
        val anchor: PdfAnchorInput,
        val kind: PdfAnnotationKindDto,
        @SerialName("color_argb") val colorArgb: Long,
        @SerialName("note_text") val noteText: String = "",
        @SerialName("annotation_id") val annotationId: String? = null,
    ) : ApplyPdfAnnotationRequest

    @Serializable
    @SerialName("update")
    data class Update(
        @SerialName("annotation_id") val annotationId: String,
        @SerialName("color_argb") val colorArgb: Long? = null,
        @SerialName("note_text") val noteText: String? = null,
    ) : ApplyPdfAnnotationRequest

    @Serializable
    @SerialName("delete")
    data class Delete(@SerialName("annotation_id") val annotationId: String) : ApplyPdfAnnotationRequest

    @Serializable
    @SerialName("restore_as_copy")
    data class RestoreAsCopy(
        @SerialName("from_annotation_id") val fromAnnotationId: String,
        @SerialName("new_annotation_id") val newAnnotationId: String? = null,
    ) : ApplyPdfAnnotationRequest
}

@Serializable
data class PdfInkPoint(val x: Float, val y: Float, val pressure: Float, @SerialName("dt_ms") val dtMs: Int)

@Serializable
data class PdfInkStrokeInput(
    @SerialName("stroke_id") val strokeId: String,
    @SerialName("brush_kind") val brushKind: String,
    @SerialName("color_argb") val colorArgb: Long,
    @SerialName("base_width") val baseWidth: Float,
    @SerialName("coord_version") val coordVersion: Int,
    val points: List<PdfInkPoint>,
)

@Serializable
data class PdfInkStrokeDto(
    @SerialName("stroke_id") val strokeId: String,
    @SerialName("brush_kind") val brushKind: String,
    @SerialName("color_argb") val colorArgb: Long,
    @SerialName("base_width") val baseWidth: Float,
    @SerialName("coord_version") val coordVersion: Int,
    val points: List<PdfInkPoint>,
    @SerialName("created_at_utc") val createdAtUtc: Long,
)

@Serializable
data class ErasePdfInkRequest(
    @SerialName("stroke_ids") val strokeIds: List<String> = emptyList(),
    val x: Float? = null,
    val y: Float? = null,
    val radius: Float? = null,
)

@Serializable
data class PdfPageOverlayDto(
    @SerialName("session_id") val sessionId: String,
    @SerialName("page_index") val pageIndex: Int,
    val annotations: List<PdfAnnotationRecordDto>,
    val strokes: List<PdfInkStrokeDto>,
    @SerialName("highlight_count") val highlightCount: Int,
    @SerialName("annotation_count") val annotationCount: Int,
    @SerialName("ink_stroke_count") val inkStrokeCount: Int,
    val geometry: PageGeometryDto? = null,
)

@Serializable
data class CreateMaterialCitationRequest(
    val anchor: PdfAnchorInput,
    @SerialName("custom_label") val customLabel: String? = null,
)

@Serializable
data class MaterialCitationResult(
    @SerialName("ref_id") val refId: String,
    @SerialName("markdown_link") val markdownLink: String,
    @SerialName("source_ref") val sourceRef: MaterialSourceRef,
    @SerialName("anchor_detail") val anchorDetail: MaterialAnchorDetailDto,
)

@Serializable
data class ManualFlashcardInput(val front: String, val back: String)

@Serializable
data class CommitMaterialExcerptRequest(
    val anchor: PdfAnchorInput,
    @SerialName("create_excerpt_doc") val createExcerptDoc: Boolean,
    @SerialName("excerpt_title") val excerptTitle: String? = null,
    @SerialName("excerpt_body_markdown") val excerptBodyMarkdown: String? = null,
    val flashcards: List<ManualFlashcardInput> = emptyList(),
)

@Serializable
data class StudyCommitReceipt(
    @SerialName("operation_id") val operationId: String,
    @SerialName("content_fingerprint") val contentFingerprint: String,
    @SerialName("page_id") val pageId: String,
    @SerialName("material_id") val materialId: String,
    @SerialName("source_hash") val sourceHash: String,
    @SerialName("doc_id") val docId: String?,
    @SerialName("card_ids") val cardIds: List<String>,
    @SerialName("source_ref_ids") val sourceRefIds: List<String>,
    @SerialName("annotation_ids") val annotationIds: List<String>,
    @SerialName("recall_attempt_id") val recallAttemptId: String?,
    @SerialName("committed_at_utc") val committedAtUtc: Long,
)

@Serializable
data class StudyCommitResult(
    val receipt: StudyCommitReceipt,
    @SerialName("index_refresh_pending") val indexRefreshPending: Boolean,
    @SerialName("index_refresh_error") val indexRefreshError: String?,
)

@Serializable
data class MaterialLinkedCounts(
    @SerialName("note_count") val noteCount: Int,
    @SerialName("card_count") val cardCount: Int,
    @SerialName("annotation_count") val annotationCount: Int,
    @SerialName("ink_page_count") val inkPageCount: Int,
    @SerialName("recall_count") val recallCount: Int,
)
