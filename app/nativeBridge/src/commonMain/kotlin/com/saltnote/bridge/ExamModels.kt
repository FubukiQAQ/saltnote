package com.saltnote.bridge

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
enum class ExamModeDto {
    @SerialName("quick_quiz") QuickQuiz,
    @SerialName("timed_mock") TimedMock,
    @SerialName("mistake_retry") MistakeRetry,
    @SerialName("custom") Custom,
}

@Serializable
enum class ExamPhaseDto {
    @SerialName("draft") Draft,
    @SerialName("ready") Ready,
    @SerialName("answering") Answering,
    @SerialName("submitted") Submitted,
    @SerialName("reviewing") Reviewing,
    @SerialName("evaluating") Evaluating,
    @SerialName("committing") Committing,
    @SerialName("saved") Saved,
}

@Serializable
enum class ExamItemTypeDto {
    @SerialName("single_choice") SingleChoice,
    @SerialName("multiple_choice") MultipleChoice,
    @SerialName("fill_blank") FillBlank,
    @SerialName("short_answer") ShortAnswer,
    @SerialName("comprehensive") Comprehensive,
}

@Serializable
data class ExamOptionDto(
    val id: String,
    val text: String,
)

@Serializable
data class ExamRubricPointDto(
    @SerialName("point_id") val pointId: String,
    val description: String,
    @SerialName("max_points_milli") val maxPointsMilli: Int,
)

@Serializable
data class ExamFillBlankConfigDto(
    @SerialName("case_sensitive") val caseSensitive: Boolean = false,
    @SerialName("ignore_whitespace") val ignoreWhitespace: Boolean = true,
    @SerialName("numeric_tolerance_milli") val numericToleranceMilli: Int? = null,
    @SerialName("unit_aliases") val unitAliases: List<String> = emptyList(),
)

@Serializable
data class ExamEvidenceDto(
    @SerialName("evidence_id") val evidenceId: String,
    @SerialName("owner_page_id") val ownerPageId: String,
    @SerialName("material_id") val materialId: String? = null,
    @SerialName("source_hash") val sourceHash: String? = null,
    @SerialName("page_index") val pageIndex: Int? = null,
    @SerialName("ref_id") val refId: String? = null,
    @SerialName("doc_id") val docId: String? = null,
    @SerialName("card_id") val cardId: String? = null,
    val excerpt: String? = null,
    @SerialName("content_hash") val contentHash: String = "",
    @SerialName("captured_private") val capturedPrivate: Boolean = false,
)

@Serializable
data class ExamItemOriginDto(
    @SerialName("source_kind") val sourceKind: String,
    @SerialName("source_id") val sourceId: String,
    @SerialName("parent_item_id") val parentItemId: String? = null,
)

@Serializable
data class ExamItemDto(
    @SerialName("item_id") val itemId: String,
    @SerialName("type") val itemType: ExamItemTypeDto,
    val prompt: String,
    val options: List<ExamOptionDto> = emptyList(),
    @SerialName("max_points_milli") val maxPointsMilli: Int = 20_000,
    @SerialName("evidence_ids") val evidenceIds: List<String> = emptyList(),
    val origin: ExamItemOriginDto? = null,
    @SerialName("fill_blank_config") val fillBlankConfig: ExamFillBlankConfigDto? = null,
)

@Serializable
data class ExamKeyDto(
    @SerialName("item_id") val itemId: String,
    @SerialName("accepted_answers") val acceptedAnswers: List<String> = emptyList(),
    @SerialName("correct_option_ids") val correctOptionIds: List<String> = emptyList(),
    val rubric: List<ExamRubricPointDto> = emptyList(),
    val explanation: String = "",
)

@Serializable
data class ExamPaperDto(
    @SerialName("paper_id") val paperId: String = "",
    val revision: Long = 0,
    val title: String,
    @SerialName("source_scope_json") val sourceScopeJson: String = "[]",
    val seed: Long = 0,
    @SerialName("time_limit_s") val timeLimitS: Int? = null,
    val items: List<ExamItemDto> = emptyList(),
    val keys: List<ExamKeyDto> = emptyList(),
    val evidences: List<ExamEvidenceDto> = emptyList(),
    val reusable: Boolean = false,
    @SerialName("created_at_utc") val createdAtUtc: Long = 0,
    @SerialName("updated_at_utc") val updatedAtUtc: Long = 0,
)

@Serializable
data class ExamPaperBuildRecipeDto(
    val mode: ExamModeDto = ExamModeDto.QuickQuiz,
    val title: String,
    @SerialName("item_count") val itemCount: Int = 5,
    @SerialName("time_limit_s") val timeLimitS: Int? = null,
    @SerialName("type_weights") val typeWeights: Map<String, Int> = emptyMap(),
    val scopes: List<StudyGoalScopeDto> = emptyList(),
    @SerialName("mistake_ids") val mistakeIds: List<String> = emptyList(),
    @SerialName("include_variants") val includeVariants: Boolean = false,
)

@Serializable
data class ExamPaperBuildResultDto(
    val paper: ExamPaperDto,
    @SerialName("available_source_count") val availableSourceCount: Int,
    @SerialName("requested_count") val requestedCount: Int,
    @SerialName("shortfall_reason") val shortfallReason: String? = null,
    @SerialName("merged_duplicate_stems") val mergedDuplicateStems: Int = 0,
)

@Serializable
data class ExamAnswerDto(
    @SerialName("attempt_id") val attemptId: String,
    @SerialName("item_id") val itemId: String,
    @SerialName("selected_ids") val selectedIds: List<String> = emptyList(),
    val text: String = "",
    @SerialName("ink_ids") val inkIds: List<String> = emptyList(),
    val flagged: Boolean = false,
    val revision: Long = 0,
)

@Serializable
data class ExamAnswerPatchDto(
    @SerialName("selected_ids") val selectedIds: List<String>? = null,
    val text: String? = null,
    @SerialName("add_strokes") val addStrokes: List<PdfInkStrokeDto> = emptyList(),
    @SerialName("remove_stroke_ids") val removeStrokeIds: List<String> = emptyList(),
    val flagged: Boolean? = null,
    @SerialName("used_hint") val usedHint: Boolean? = null,
    @SerialName("elapsed_ms_delta") val elapsedMsDelta: Long? = null,
)

@Serializable
enum class RubricMarkStatusDto {
    @SerialName("covered") Covered,
    @SerialName("partial") Partial,
    @SerialName("missing") Missing,
    @SerialName("unreadable") Unreadable,
}

@Serializable
data class ExamRubricMarkDto(
    @SerialName("point_id") val pointId: String,
    val status: RubricMarkStatusDto,
    @SerialName("awarded_points_milli") val awardedPointsMilli: Int = 0,
    @SerialName("evidence_ids") val evidenceIds: List<String> = emptyList(),
    val note: String = "",
)

@Serializable
enum class ExamGraderKindDto {
    @SerialName("auto_objective") AutoObjective,
    @SerialName("self_eval") SelfEval,
    @SerialName("ai_suggested") AiSuggested,
    @SerialName("manual_adjusted") ManualAdjusted,
}

@Serializable
data class ExamGradeDto(
    @SerialName("item_id") val itemId: String,
    @SerialName("auto_points_milli") val autoPointsMilli: Int? = null,
    @SerialName("awarded_points_milli") val awardedPointsMilli: Int? = null,
    @SerialName("rubric_marks") val rubricMarks: List<ExamRubricMarkDto> = emptyList(),
    val grader: ExamGraderKindDto = ExamGraderKindDto.AutoObjective,
    val accepted: Boolean = false,
    val voided: Boolean = false,
    @SerialName("void_reason") val voidReason: String? = null,
    val reason: String = "",
    @SerialName("ai_suggested_points_milli") val aiSuggestedPointsMilli: Int? = null,
    @SerialName("ai_reason") val aiReason: String? = null,
)

@Serializable
data class ExamScoreSummaryDto(
    @SerialName("confirmed_points_milli") val confirmedPointsMilli: Int = 0,
    @SerialName("pending_points_milli") val pendingPointsMilli: Int = 0,
    @SerialName("effective_max_points_milli") val effectiveMaxPointsMilli: Int = 0,
    @SerialName("voided_item_count") val voidedItemCount: Int = 0,
    @SerialName("pending_item_count") val pendingItemCount: Int = 0,
    @SerialName("valid_item_count") val validItemCount: Int = 0,
    @SerialName("percentage_x100") val percentageX100: Int? = null,
)

@Serializable
data class ExamAttemptDto(
    @SerialName("attempt_id") val attemptId: String,
    @SerialName("paper_id") val paperId: String,
    @SerialName("paper_version") val paperVersion: Long,
    @SerialName("destination_page_id") val destinationPageId: String,
    @SerialName("goal_ids") val goalIds: List<String> = emptyList(),
    @SerialName("task_instance_id") val taskInstanceId: String? = null,
    @SerialName("forked_from") val forkedFrom: String? = null,
    val mode: ExamModeDto,
    val phase: ExamPhaseDto,
    val revision: Long,
    @SerialName("started_at_utc") val startedAtUtc: Long,
    @SerialName("deadline_utc") val deadlineUtc: Long? = null,
    @SerialName("elapsed_ms") val elapsedMs: Long = 0,
    @SerialName("paused_at_utc") val pausedAtUtc: Long? = null,
    @SerialName("active_item_id") val activeItemId: String? = null,
    val assisted: Boolean = false,
    @SerialName("answer_fingerprint") val answerFingerprint: String? = null,
    @SerialName("submitted_at_utc") val submittedAtUtc: Long? = null,
    @SerialName("updated_at_utc") val updatedAtUtc: Long = 0,
)

@Serializable
data class ExamItemProgressDto(
    @SerialName("item_id") val itemId: String,
    val answered: Boolean = false,
    val flagged: Boolean = false,
    @SerialName("stroke_count") val strokeCount: Int = 0,
)

@Serializable
data class ExamAnsweringViewDto(
    val attempt: ExamAttemptDto,
    @SerialName("paper_title") val paperTitle: String,
    @SerialName("time_limit_s") val timeLimitS: Int? = null,
    val items: List<ExamItemDto> = emptyList(),
    @SerialName("current_answer") val currentAnswer: ExamAnswerDto? = null,
    @SerialName("current_strokes") val currentStrokes: List<PdfInkStrokeDto> = emptyList(),
    @SerialName("item_progress") val itemProgress: List<ExamItemProgressDto> = emptyList(),
    @SerialName("remaining_ms") val remainingMs: Long? = null,
    @SerialName("unanswered_count") val unansweredCount: Int = 0,
    @SerialName("flagged_count") val flaggedCount: Int = 0,
)

@Serializable
enum class MistakeReasonDto {
    @SerialName("concept_unclear") ConceptUnclear,
    @SerialName("missing_steps") MissingSteps,
    @SerialName("misread_prompt") MisreadPrompt,
    @SerialName("calculation_error") CalculationError,
    @SerialName("custom") Custom,
}

@Serializable
enum class MistakeStageDto {
    @SerialName("pending_retry") PendingRetry,
    @SerialName("consolidating") Consolidating,
    @SerialName("mastered") Mastered,
    @SerialName("archived") Archived,
}

@Serializable
enum class MistakeEventKindDto {
    @SerialName("recorded") Recorded,
    @SerialName("retry_passed") RetryPassed,
    @SerialName("retry_partial") RetryPartial,
    @SerialName("retry_failed") RetryFailed,
    @SerialName("deferred") Deferred,
    @SerialName("archived") Archived,
    @SerialName("restarted") Restarted,
}

@Serializable
data class ExamReviewCardDraftDto(
    @SerialName("draft_id") val draftId: String,
    @SerialName("item_id") val itemId: String,
    val front: String,
    val back: String,
    val selected: Boolean = false,
    @SerialName("linked_card_id") val linkedCardId: String? = null,
    @SerialName("similar_card_ids") val similarCardIds: List<String> = emptyList(),
)

@Serializable
data class ExamReviewDraftDto(
    @SerialName("selected_mistake_item_ids") val selectedMistakeItemIds: List<String> = emptyList(),
    @SerialName("mistake_reasons") val mistakeReasons: Map<String, MistakeReasonDto> = emptyMap(),
    @SerialName("mistake_custom_reasons") val mistakeCustomReasons: Map<String, String> = emptyMap(),
    @SerialName("card_drafts") val cardDrafts: List<ExamReviewCardDraftDto> = emptyList(),
    @SerialName("create_correction_document") val createCorrectionDocument: Boolean = false,
    @SerialName("correction_title") val correctionTitle: String = "",
    @SerialName("correction_notes") val correctionNotes: String = "",
)

@Serializable
data class ExamReviewPatchDto(
    val grades: List<ExamGradeDto> = emptyList(),
    @SerialName("review_draft") val reviewDraft: ExamReviewDraftDto? = null,
)

@Serializable
data class ExamReceiptDto(
    @SerialName("attempt_id") val attemptId: String,
    @SerialName("commit_hash") val commitHash: String,
    @SerialName("destination_page_id") val destinationPageId: String,
    @SerialName("record_id") val recordId: String,
    @SerialName("task_instance_id") val taskInstanceId: String? = null,
    @SerialName("mistake_ids") val mistakeIds: List<String> = emptyList(),
    @SerialName("card_ids") val cardIds: List<String> = emptyList(),
    @SerialName("correction_doc_id") val correctionDocId: String? = null,
    @SerialName("committed_at_utc") val committedAtUtc: Long = 0,
)

@Serializable
data class ExamReviewViewDto(
    val attempt: ExamAttemptDto,
    val paper: ExamPaperDto,
    val answers: List<ExamAnswerDto> = emptyList(),
    val grades: List<ExamGradeDto> = emptyList(),
    @SerialName("score_summary") val scoreSummary: ExamScoreSummaryDto,
    @SerialName("review_draft") val reviewDraft: ExamReviewDraftDto = ExamReviewDraftDto(),
    val receipt: ExamReceiptDto? = null,
)

@Serializable
data class ExamCommitRequestDto(
    @SerialName("attempt_id") val attemptId: String,
    @SerialName("expected_revision") val expectedRevision: Long,
    @SerialName("destination_page_id") val destinationPageId: String,
    @SerialName("selected_mistake_item_ids") val selectedMistakeItemIds: List<String> = emptyList(),
    @SerialName("selected_card_draft_ids") val selectedCardDraftIds: List<String> = emptyList(),
    @SerialName("create_correction_document") val createCorrectionDocument: Boolean = false,
)

@Serializable
data class ExamCommitResultDto(
    val receipt: ExamReceiptDto,
    @SerialName("score_summary") val scoreSummary: ExamScoreSummaryDto,
    @SerialName("index_refresh_pending") val indexRefreshPending: Boolean = false,
    @SerialName("index_refresh_error") val indexRefreshError: String? = null,
)

@Serializable
data class ExamRecordDto(
    @SerialName("record_id") val recordId: String,
    @SerialName("attempt_id") val attemptId: String,
    @SerialName("paper_id") val paperId: String,
    @SerialName("paper_version") val paperVersion: Long,
    @SerialName("paper_title") val paperTitle: String,
    @SerialName("destination_page_id") val destinationPageId: String,
    val mode: ExamModeDto,
    @SerialName("goal_ids") val goalIds: List<String> = emptyList(),
    @SerialName("task_instance_id") val taskInstanceId: String? = null,
    val assisted: Boolean = false,
    @SerialName("elapsed_ms") val elapsedMs: Long = 0,
    @SerialName("score_summary") val scoreSummary: ExamScoreSummaryDto,
    val items: List<ExamItemDto> = emptyList(),
    val keys: List<ExamKeyDto> = emptyList(),
    val evidences: List<ExamEvidenceDto> = emptyList(),
    val answers: List<ExamAnswerDto> = emptyList(),
    val grades: List<ExamGradeDto> = emptyList(),
    @SerialName("committed_at_utc") val committedAtUtc: Long = 0,
    @SerialName("updated_at_utc") val updatedAtUtc: Long = 0,
    val deleted: Boolean = false,
)

@Serializable
data class MistakeSummaryDto(
    @SerialName("mistake_id") val mistakeId: String,
    @SerialName("page_id") val pageId: String,
    @SerialName("origin_attempt_id") val originAttemptId: String,
    @SerialName("item_id") val itemId: String,
    @SerialName("parent_item_id") val parentItemId: String? = null,
    @SerialName("prompt_preview") val promptPreview: String,
    val stage: MistakeStageDto,
    val reason: MistakeReasonDto,
    @SerialName("custom_reason") val customReason: String? = null,
    @SerialName("consecutive_independent_passes") val consecutiveIndependentPasses: Int = 0,
    @SerialName("last_pass_local_date") val lastPassLocalDate: String? = null,
    @SerialName("next_retry_date") val nextRetryDate: String? = null,
    @SerialName("repeat_error_count") val repeatErrorCount: Int = 0,
    @SerialName("last_attempt_utc") val lastAttemptUtc: Long = 0,
    @SerialName("linked_card_id") val linkedCardId: String? = null,
    @SerialName("goal_ids") val goalIds: List<String> = emptyList(),
    @SerialName("evidence_ids") val evidenceIds: List<String> = emptyList(),
    @SerialName("material_ids") val materialIds: List<String> = emptyList(),
    @SerialName("is_private") val isPrivate: Boolean = false,
)

@Serializable
data class MistakeFilterDto(
    @SerialName("goal_id") val goalId: String? = null,
    @SerialName("material_id") val materialId: String? = null,
    val reason: MistakeReasonDto? = null,
    val stage: MistakeStageDto? = null,
    @SerialName("due_on_or_before_date") val dueOnOrBeforeDate: String? = null,
    @SerialName("include_private") val includePrivate: Boolean = false,
    val limit: Int? = null,
)

@Serializable
data class MistakeActionRequestDto(
    @SerialName("event_id") val eventId: String = "",
    @SerialName("mistake_id") val mistakeId: String,
    @SerialName("page_id") val pageId: String,
    val kind: MistakeEventKindDto,
    @SerialName("local_date") val localDate: String,
    @SerialName("next_retry_date") val nextRetryDate: String? = null,
    val reason: MistakeReasonDto? = null,
    @SerialName("custom_reason") val customReason: String? = null,
    @SerialName("linked_card_id") val linkedCardId: String? = null,
)

@Serializable
enum class ExamAiActionDto {
    @SerialName("generate_items") GenerateItems,
    @SerialName("evaluate_answers") EvaluateAnswers,
}

@Serializable
data class ExamAiSelectionDto(
    @SerialName("provider_id") val providerId: String? = null,
    @SerialName("attempt_id") val attemptId: String? = null,
    @SerialName("paper_id") val paperId: String? = null,
    @SerialName("item_ids") val itemIds: List<String> = emptyList(),
    @SerialName("evidence_ids") val evidenceIds: List<String> = emptyList(),
    @SerialName("target_item_count") val targetItemCount: Int? = null,
    @SerialName("requested_types") val requestedTypes: List<ExamItemTypeDto> = emptyList(),
    @SerialName("output_language") val outputLanguage: String = "",
)

@Serializable
data class ExamAiPreviewDto(
    @SerialName("preview_token") val previewToken: String,
    val action: ExamAiActionDto,
    @SerialName("provider_id") val providerId: String,
    @SerialName("provider_name") val providerName: String,
    @SerialName("model_id") val modelId: String,
    @SerialName("endpoint_url") val endpointUrl: String,
    @SerialName("item_ids") val itemIds: List<String> = emptyList(),
    @SerialName("evidence_count") val evidenceCount: Int = 0,
    @SerialName("image_count") val imageCount: Int = 0,
    @SerialName("text_chars") val textChars: Int = 0,
    @SerialName("effective_is_private") val effectiveIsPrivate: Boolean = false,
    @SerialName("expires_at_utc") val expiresAtUtc: Long = 0,
)

@Serializable
data class ExamAiItemErrorDto(
    @SerialName("item_id") val itemId: String,
    val code: String,
    val message: String,
)

@Serializable
data class ExamAiGenerateOutputDto(
    val items: List<ExamItemDto> = emptyList(),
    val keys: List<ExamKeyDto> = emptyList(),
    @SerialName("item_errors") val itemErrors: List<ExamAiItemErrorDto> = emptyList(),
)

@Serializable
data class ExamAiGradeSuggestionDto(
    @SerialName("item_id") val itemId: String,
    @SerialName("suggested_points_milli") val suggestedPointsMilli: Int = 0,
    @SerialName("rubric_marks") val rubricMarks: List<ExamRubricMarkDto> = emptyList(),
    val reason: String = "",
    val unreadable: Boolean = false,
)

@Serializable
data class ExamAiEvaluateOutputDto(
    val suggestions: List<ExamAiGradeSuggestionDto> = emptyList(),
    @SerialName("item_errors") val itemErrors: List<ExamAiItemErrorDto> = emptyList(),
)
