package com.saltnote.bridge

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
enum class RecallPhaseDto {
    @SerialName("answering") Answering,
    @SerialName("revealed") Revealed,
    @SerialName("evaluating") Evaluating,
    @SerialName("reviewing") Reviewing,
    @SerialName("committing") Committing,
    @SerialName("saved") Saved,
}

@Serializable
enum class RecallFindingKindDto {
    @SerialName("recalled") Recalled,
    @SerialName("partial") Partial,
    @SerialName("incorrect") Incorrect,
    @SerialName("missing") Missing,
    @SerialName("uncertain") Uncertain,
}

@Serializable
enum class RecallFindingSourceDto {
    @SerialName("manual") Manual,
    @SerialName("ai_adopted") AiAdopted,
    @SerialName("ai_edited") AiEdited,
}

@Serializable
data class RecallScopeDto(
    @SerialName("page_ranges") val pageRanges: List<PageRangeDto> = emptyList(),
    @SerialName("anchor_ref_ids") val anchorRefIds: List<String> = emptyList(),
    @SerialName("pending_anchors") val pendingAnchors: List<PdfAnchorInput> = emptyList(),
) {
    fun pageIndices(): List<Int> = pageRanges
        .flatMap { (it.startPage..it.endPage).toList() }
        .distinct()
        .sorted()
}

@Serializable
data class RecallCardDraftDto(
    val front: String,
    val back: String,
    val selected: Boolean = true,
    @SerialName("source_ref_ids") val sourceRefIds: List<String> = emptyList(),
    @SerialName("target_anchor") val targetAnchor: PdfAnchorInput? = null,
)

@Serializable
data class RecallFindingDto(
    @SerialName("finding_id") val findingId: String,
    val kind: RecallFindingKindDto,
    val source: RecallFindingSourceDto = RecallFindingSourceDto.Manual,
    @SerialName("evidence_ids") val evidenceIds: List<String> = emptyList(),
    @SerialName("evidence_page_index") val evidencePageIndex: Int? = null,
    @SerialName("evidence_ref_id") val evidenceRefId: String? = null,
    @SerialName("evidence_excerpt") val evidenceExcerpt: String? = null,
    @SerialName("evidence_anchor") val evidenceAnchor: PdfAnchorInput? = null,
    @SerialName("answer_parts") val answerParts: List<String> = emptyList(),
    val explanation: String = "",
    val correction: String = "",
    val accepted: Boolean = true,
    @SerialName("card_draft") val cardDraft: RecallCardDraftDto? = null,
)

@Serializable
data class RecallReviewDraftDto(
    val findings: List<RecallFindingDto> = emptyList(),
    @SerialName("save_correction_doc") val saveCorrectionDoc: Boolean = false,
    @SerialName("correction_doc_title") val correctionDocTitle: String = "",
    @SerialName("correction_doc_body") val correctionDocBody: String = "",
    @SerialName("selected_cards") val selectedCards: List<RecallCardDraftDto> = emptyList(),
    val notes: String = "",
)

@Serializable
data class RecallEvaluationOutputDto(
    @SerialName("request_id") val requestId: String,
    @SerialName("answer_hash") val answerHash: String,
    @SerialName("provider_id") val providerId: String,
    @SerialName("model_name") val modelName: String,
    val findings: List<RecallFindingDto> = emptyList(),
    @SerialName("generated_at_utc") val generatedAtUtc: Long,
)

@Serializable
data class RecallCommitReceiptDto(
    @SerialName("attempt_id") val attemptId: String,
    @SerialName("content_fingerprint") val contentFingerprint: String,
    @SerialName("page_id") val pageId: String,
    @SerialName("material_id") val materialId: String,
    @SerialName("source_hash") val sourceHash: String,
    @SerialName("doc_id") val docId: String? = null,
    @SerialName("card_ids") val cardIds: List<String> = emptyList(),
    @SerialName("source_ref_ids") val sourceRefIds: List<String> = emptyList(),
    @SerialName("committed_at_utc") val committedAtUtc: Long,
)

@Serializable
data class RecallRecordDto(
    @SerialName("attempt_id") val attemptId: String,
    @SerialName("owner_page_id") val ownerPageId: String,
    @SerialName("material_id") val materialId: String,
    @SerialName("source_hash") val sourceHash: String,
    val scope: RecallScopeDto,
    val question: String = "",
    @SerialName("answer_text") val answerText: String = "",
    @SerialName("answer_hash") val answerHash: String = "",
    val assisted: Boolean = false,
    @SerialName("elapsed_ms") val elapsedMs: Long = 0L,
    @SerialName("previous_attempt_id") val previousAttemptId: String? = null,
    @SerialName("accepted_findings") val acceptedFindings: List<RecallFindingDto> = emptyList(),
    @SerialName("doc_id") val docId: String? = null,
    @SerialName("card_ids") val cardIds: List<String> = emptyList(),
    @SerialName("source_ref_ids") val sourceRefIds: List<String> = emptyList(),
    @SerialName("stroke_count") val strokeCount: Int = 0,
    @SerialName("created_at_utc") val createdAtUtc: Long = 0L,
    @SerialName("updated_at_utc") val updatedAtUtc: Long = 0L,
    val deleted: Boolean = false,
)

@Serializable
data class RecallAttemptSummaryDto(
    @SerialName("attempt_id") val attemptId: String,
    @SerialName("owner_page_id") val ownerPageId: String,
    @SerialName("material_id") val materialId: String,
    @SerialName("source_hash") val sourceHash: String,
    val scope: RecallScopeDto,
    val question: String = "",
    val phase: RecallPhaseDto,
    val revision: Int = 1,
    val assisted: Boolean = false,
    @SerialName("elapsed_ms") val elapsedMs: Long = 0L,
    @SerialName("is_saved_in_vault") val isSavedInVault: Boolean = false,
    @SerialName("previous_attempt_id") val previousAttemptId: String? = null,
    @SerialName("finding_count") val findingCount: Int = 0,
    @SerialName("missing_count") val missingCount: Int = 0,
    @SerialName("card_count") val cardCount: Int = 0,
    @SerialName("doc_id") val docId: String? = null,
    @SerialName("stroke_count") val strokeCount: Int = 0,
    @SerialName("created_at_utc") val createdAtUtc: Long = 0L,
    @SerialName("updated_at_utc") val updatedAtUtc: Long = 0L,
)

@Serializable
data class RecallAttemptDto(
    @SerialName("attempt_id") val attemptId: String,
    @SerialName("owner_page_id") val ownerPageId: String,
    @SerialName("material_id") val materialId: String,
    @SerialName("source_hash") val sourceHash: String,
    @SerialName("source_is_private") val sourceIsPrivate: Boolean = false,
    val scope: RecallScopeDto,
    val question: String = "",
    @SerialName("timer_seconds") val timerSeconds: Int? = null,
    val phase: RecallPhaseDto,
    val revision: Int = 1,
    @SerialName("answer_text") val answerText: String = "",
    @SerialName("answer_hash") val answerHash: String? = null,
    val assisted: Boolean = false,
    @SerialName("elapsed_ms") val elapsedMs: Long = 0L,
    @SerialName("previous_attempt_id") val previousAttemptId: String? = null,
    val evaluation: RecallEvaluationOutputDto? = null,
    val review: RecallReviewDraftDto = RecallReviewDraftDto(),
    val receipt: RecallCommitReceiptDto? = null,
    val strokes: List<PdfInkStrokeDto> = emptyList(),
    @SerialName("pending_verify_commit") val pendingVerifyCommit: Boolean = false,
    @SerialName("created_at_utc") val createdAtUtc: Long = 0L,
    @SerialName("updated_at_utc") val updatedAtUtc: Long = 0L,
)

@Serializable
data class StartRecallRequestDto(
    @SerialName("session_id") val sessionId: String,
    val scope: RecallScopeDto,
    val question: String = "",
    @SerialName("timer_seconds") val timerSeconds: Int? = null,
    @SerialName("previous_attempt_id") val previousAttemptId: String? = null,
)

@Serializable
data class SaveRecallAnswerRequestDto(
    @SerialName("expected_revision") val expectedRevision: Int,
    @SerialName("answer_text") val answerText: String? = null,
    @SerialName("elapsed_ms") val elapsedMs: Long? = null,
    val assisted: Boolean? = null,
)

@Serializable
data class AppendRecallInkRequestDto(
    @SerialName("expected_revision") val expectedRevision: Int,
    val strokes: List<PdfInkStrokeInput>,
)

@Serializable
data class EraseRecallInkRequestDto(
    @SerialName("expected_revision") val expectedRevision: Int,
    @SerialName("stroke_ids") val strokeIds: List<String> = emptyList(),
    val x: Float? = null,
    val y: Float? = null,
    val radius: Float? = null,
)

@Serializable
data class RevealRecallRequestDto(
    @SerialName("expected_revision") val expectedRevision: Int,
    @SerialName("elapsed_ms") val elapsedMs: Long,
    @SerialName("blank_acknowledged") val blankAcknowledged: Boolean = false,
)

@Serializable
data class UpdateRecallReviewRequestDto(
    @SerialName("expected_revision") val expectedRevision: Int,
    val review: RecallReviewDraftDto,
)

@Serializable
data class CommitRecallReviewRequestDto(
    @SerialName("expected_revision") val expectedRevision: Int,
    @SerialName("recheck_staged_path") val recheckStagedPath: String? = null,
)

@Serializable
data class RecallCommitResultDto(
    val receipt: RecallCommitReceiptDto,
    val record: RecallRecordDto,
    @SerialName("index_refresh_pending") val indexRefreshPending: Boolean = false,
    @SerialName("index_refresh_error") val indexRefreshError: String? = null,
)

@Serializable
data class ListRecallsRequestDto(
    @SerialName("material_id") val materialId: String,
    @SerialName("source_hash") val sourceHash: String? = null,
    @SerialName("include_drafts") val includeDrafts: Boolean = true,
    @SerialName("include_saved") val includeSaved: Boolean = true,
    val cursor: String? = null,
    val limit: Int? = null,
)

@Serializable
data class ListRecallsResultDto(
    val items: List<RecallAttemptSummaryDto> = emptyList(),
    @SerialName("next_cursor") val nextCursor: String? = null,
)

@Serializable
data class RecallSimilarCardHintDto(
    @SerialName("card_id") val cardId: String,
    @SerialName("page_id") val pageId: String,
    val front: String,
    @SerialName("page_index") val pageIndex: Int,
)

// M6 AI Recall Evaluation DTOs
@Serializable
data class RecallEvidenceParagraphInputDto(
    @SerialName("evidence_id") val evidenceId: String,
    @SerialName("page_index") val pageIndex: Int,
    @SerialName("paragraph_id") val paragraphId: String,
    val text: String,
)

@Serializable
data class RecallSourceCropInputDto(
    @SerialName("evidence_id") val evidenceId: String,
    @SerialName("page_index") val pageIndex: Int,
    val rect: NormalizedRectDto,
    @SerialName("width_px") val widthPx: Int,
    @SerialName("height_px") val heightPx: Int,
    @SerialName("mime_type") val mimeType: String,
    @SerialName("image_base64") val imageBase64: String,
)

@Serializable
data class PrepareRecallEvaluationRequestDto(
    @SerialName("attempt_id") val attemptId: String,
    @SerialName("session_id") val sessionId: String,
    @SerialName("provider_id") val providerId: String,
    @SerialName("evidence_paragraphs") val evidenceParagraphs: List<RecallEvidenceParagraphInputDto> = emptyList(),
    @SerialName("source_crops") val sourceCrops: List<RecallSourceCropInputDto> = emptyList(),
    @SerialName("output_language_hint") val outputLanguageHint: String? = null,
)

@Serializable
data class RecallPreviewImageItemDto(
    @SerialName("part_id") val partId: String,
    @SerialName("is_answer_slice") val isAnswerSlice: Boolean,
    @SerialName("page_index") val pageIndex: Int? = null,
    @SerialName("width_px") val widthPx: Int,
    @SerialName("height_px") val heightPx: Int,
    @SerialName("byte_len") val byteLen: Int,
    @SerialName("mime_type") val mimeType: String,
    @SerialName("image_base64") val imageBase64: String,
)

@Serializable
data class RecallEvaluationManifestDto(
    @SerialName("preview_token") val previewToken: String,
    @SerialName("attempt_id") val attemptId: String,
    @SerialName("answer_hash") val answerHash: String,
    @SerialName("provider_id") val providerId: String,
    @SerialName("provider_display_name") val providerDisplayName: String,
    @SerialName("model_id") val modelId: String,
    @SerialName("requires_vision") val requiresVision: Boolean,
    @SerialName("effective_is_private") val effectiveIsPrivate: Boolean,
    @SerialName("page_indices") val pageIndices: List<Int> = emptyList(),
    @SerialName("paragraph_count") val paragraphCount: Int = 0,
    @SerialName("total_text_chars") val totalTextChars: Int = 0,
    @SerialName("total_image_count") val totalImageCount: Int = 0,
    @SerialName("total_image_bytes") val totalImageBytes: Int = 0,
    @SerialName("answer_text_preview") val answerTextPreview: String = "",
    @SerialName("preview_images") val previewImages: List<RecallPreviewImageItemDto> = emptyList(),
    @SerialName("evidence_ids") val evidenceIds: List<String> = emptyList(),
    @SerialName("answer_part_ids") val answerPartIds: List<String> = emptyList(),
)

@Serializable
data class ExecuteRecallEvaluationRequestDto(
    @SerialName("attempt_id") val attemptId: String,
    @SerialName("request_id") val requestId: String,
    @SerialName("preview_token") val previewToken: String,
)
