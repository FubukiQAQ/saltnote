package com.saltnote.bridge

import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNames
import kotlinx.serialization.json.JsonObject

fun interface WorkflowProgressListener {
    fun onProgress(runId: String, stepId: String, status: String)
}

class WorkflowException(val code: String, message: String?) : Exception(message)

@Serializable
data class WorkflowDefinition(
    @SerialName("schema_version") val schemaVersion: UInt = 1u,
    @SerialName("template_id") val templateId: String,
    val name: String,
    val description: String = "",
    val revision: UInt = 1u,
    @SerialName("is_builtin") val isBuiltin: Boolean = false,
    val nodes: List<WorkflowNode>,
    val edges: List<WorkflowEdge>,
    val layout: WorkflowEditorLayout? = null,
)

@Serializable
data class WorkflowEditorLayout(
    val nodes: Map<String, WorkflowNodeLayout> = emptyMap(),
    val zoom: Double = 1.0,
)

@Serializable
data class WorkflowNodeLayout(val x: Double, val y: Double, val collapsed: Boolean = false)

@Serializable
data class WorkflowNode(
    @SerialName("node_id") val nodeId: String,
    @SerialName("node_type") val nodeType: String,
    @SerialName("node_version") val nodeVersion: UInt,
    val params: JsonElement = JsonObject(emptyMap()),
)

@Serializable
data class WorkflowEdge(
    @SerialName("from_node_id") val fromNodeId: String,
    @SerialName("from_port") val fromPort: String,
    @SerialName("to_node_id") val toNodeId: String,
    @SerialName("to_port") val toPort: String,
)

@Serializable
enum class PortDataType { PdfSource, PageTextSet, StudyDraftBundle }

@Serializable
data class PortDescriptor(
    val name: String,
    @SerialName("data_type") val dataType: PortDataType,
    val required: Boolean,
)

@Serializable
data class NodeDescriptor(
    @SerialName("node_type") val nodeType: String,
    @SerialName("node_version") val nodeVersion: UInt,
    val inputs: List<PortDescriptor>,
    val outputs: List<PortDescriptor>,
    @SerialName("parameter_schema") val parameterSchema: JsonElement,
    @SerialName("uses_model") val usesModel: Boolean,
)

@Serializable
enum class WorkflowRunStatus {
    @SerialName("extracting") Extracting,
    @SerialName("awaiting_partial_confirmation") AwaitingPartialConfirmation,
    @SerialName("generating") Generating,
    @SerialName("ready_for_review") ReadyForReview,
    @SerialName("committing") Committing,
    @SerialName("committed") Committed,
    @SerialName("failed") Failed,
    @SerialName("cancelled") Cancelled,
    @SerialName("interrupted") Interrupted,
}

@Serializable
enum class PdfErrorCode {
    @SerialName("no_text_layer") NoTextLayer,
    @SerialName("partial_extraction") PartialExtraction,
    @SerialName("encrypted") Encrypted,
    @SerialName("corrupted") Corrupted,
    @SerialName("budget_exceeded") BudgetExceeded,
    @SerialName("file_missing") FileMissing,
    @SerialName("source_version_changed") SourceVersionChanged,
    @SerialName("session_invalid") SessionInvalid,
    @SerialName("vision_unsupported") VisionUnsupported,
    @SerialName("input_limit_exceeded") InputLimitExceeded,
    @SerialName("permission_denied") PermissionDenied,
    @SerialName("page_count_mismatch") PageCountMismatch,
    @SerialName("vault_asset_pending") VaultAssetPending,
}

@Serializable
enum class PdfPageStatus {
    @SerialName("available") Available,
    @SerialName("no_text_layer") NoTextLayer,
    @SerialName("decode_failed") DecodeFailed,
}

@Serializable
data class PdfParagraph(
    @SerialName("paragraph_id") val paragraphId: String,
    val text: String,
    @SerialName("char_start") val charStart: Int,
    @SerialName("char_end") val charEnd: Int,
)

@Serializable
data class PdfPageText(
    @SerialName("page_index") val pageIndex: Int,
    val status: PdfPageStatus,
    val paragraphs: List<PdfParagraph>,
)

@Serializable
data class MaterialSourceRef(
    @SerialName("ref_id") val refId: String,
    @SerialName("material_id") val materialId: String,
    @SerialName("page_id") val pageId: String,
    @SerialName("source_hash") val sourceHash: String,
    @SerialName("page_index") val pageIndex: Int,
    @SerialName("paragraph_id") val paragraphId: String,
    val excerpt: String,
    @SerialName("created_at_utc") val createdAtUtc: Long,
)

@Serializable
data class WorkflowCommitReceipt(
    @SerialName("run_id") val runId: String,
    @SerialName("page_id") val pageId: String,
    @SerialName("material_id") val materialId: String,
    @SerialName("doc_id") val docId: String?,
    @SerialName("card_ids") val cardIds: List<String>,
    @SerialName("source_ref_ids") val sourceRefIds: List<String>,
    @SerialName("committed_at_utc") val committedAtUtc: Long,
)

@Serializable
data class WorkflowCommitResult(
    val receipt: WorkflowCommitReceipt,
    @SerialName("index_refresh_pending") val indexRefreshPending: Boolean,
    @SerialName("index_refresh_error") val indexRefreshError: String?,
)

@Serializable
data class CardMaterialSourceSummary(
    @SerialName("material_id") val materialId: String,
    @SerialName("ref_id") val refId: String,
    @SerialName("page_index") val pageIndex: Int,
    @SerialName("paragraph_id") val paragraphId: String,
    val excerpt: String,
    @SerialName("source_hash") val sourceHash: String = "",
    @SerialName("owner_page_id") val ownerPageId: String = "",
    @SerialName("anchor_kind") val anchorKind: AnchorKindDto? = null,
    @SerialName("material_title") val materialTitle: String? = null,
)

@Serializable
enum class MaterialSourceStatus {
    @SerialName("ready") Ready,
    @SerialName("missing_file") MissingFile,
    @SerialName("version_changed") VersionChanged,
    @SerialName("vault_asset_pending") VaultAssetPending,
    @SerialName("not_found") NotFound,
}

@Serializable
data class ResolvedMaterialSource(
    val status: MaterialSourceStatus,
    @SerialName("source_ref") val sourceRef: MaterialSourceRef? = null,
    val excerpt: String? = null,
    @SerialName("page_index") val pageIndex: Int? = null,
    @SerialName("paragraph_id") val paragraphId: String? = null,
    @SerialName("material_view") val materialView: MaterialItemViewDto? = null,
    @SerialName("file_path") val filePath: String? = null,
    @SerialName("snapshot_file_path") val snapshotFilePath: String? = null,
    val paragraphs: List<PdfParagraph> = emptyList(),
    @SerialName("anchor_detail") val anchorDetail: MaterialAnchorDetailDto? = null,
    @SerialName("anchor_fallback_reason") val anchorFallbackReason: String? = null,
    @SerialName("annotation_note") val annotationNote: String? = null,
)

@OptIn(ExperimentalSerializationApi::class)
@Serializable
enum class StudyCardStyle {
    @SerialName("qa") @JsonNames("question_answer") Qa,
    @SerialName("cloze") Cloze,
    @SerialName("concept") Concept,
}

@Serializable
data class StudyDraftParams(
    @SerialName("output_language") val outputLanguage: String = "follow_ui",
    @SerialName("card_style") val cardStyle: StudyCardStyle = StudyCardStyle.Qa,
    @SerialName("card_count") val cardCount: Int = 5,
    @SerialName("include_notes") val includeNotes: Boolean = true,
    @SerialName("include_cards") val includeCards: Boolean = true,
)

@Serializable
data class StudyDraftBundle(val note: StudyDraftNote?, val cards: List<StudyDraftCard>)

@Serializable
data class StudyDraftNote(
    val title: String,
    val sections: List<StudyDraftSection>,
    val selected: Boolean = true,
)

@Serializable
data class StudyDraftSection(
    val heading: String,
    @SerialName("body_markdown") val bodyMarkdown: String,
    @SerialName("source_paragraph_ids") val sourceParagraphIds: List<String>,
    val selected: Boolean = true,
)

@Serializable
data class StudyDraftCard(
    val front: String,
    val back: String,
    @SerialName("source_paragraph_ids") val sourceParagraphIds: List<String>,
    val selected: Boolean = true,
)

@Serializable
data class ExtractionBudget(
    @SerialName("max_pages") val maxPages: Int = 60,
    @SerialName("max_decompressed_bytes") val maxDecompressedBytes: Int = 24 * 1024 * 1024,
    @SerialName("max_text_bytes") val maxTextBytes: Int = 2 * 1024 * 1024,
)

@Serializable
data class WorkflowRun(
    @SerialName("run_id") val runId: String,
    @SerialName("material_id") val materialId: String,
    @SerialName("page_id") val pageId: String,
    @SerialName("source_hash") val sourceHash: String,
    @SerialName("source_is_private") val sourceIsPrivate: Boolean,
    @SerialName("template_id") val templateId: String,
    @SerialName("template_revision") val templateRevision: UInt,
    @SerialName("definition_snapshot") val definitionSnapshot: WorkflowDefinition,
    @SerialName("input_fingerprint") val inputFingerprint: String,
    val status: WorkflowRunStatus,
    @SerialName("current_step") val currentStep: String,
    @SerialName("step_states") val stepStates: Map<String, String>,
    @SerialName("draft_revision") val draftRevision: UInt,
    @SerialName("draft_bundle") val draftBundle: StudyDraftBundle?,
    @SerialName("extracted_pages") val extractedPages: List<PdfPageText>,
    @SerialName("warning_pages") val warningPages: ExtractionWarning?,
    @SerialName("commit_receipt") val commitReceipt: WorkflowCommitReceipt?,
    @SerialName("error_code") val errorCode: String?,
    @SerialName("error_message") val errorMessage: String?,
    @SerialName("snapshot_file_path") val snapshotFilePath: String?,
    @SerialName("created_at_utc") val createdAtUtc: Long,
    @SerialName("updated_at_utc") val updatedAtUtc: Long,
    val input: WorkflowInput,
)

@Serializable
data class WorkflowInput(
    @SerialName("page_range") val pageRange: String?,
    @SerialName("provider_id") val providerId: String,
    @SerialName("draft_params") val draftParams: StudyDraftParams,
    @SerialName("extraction_budget") val extractionBudget: ExtractionBudget,
    @SerialName("confirmed_page_indices") val confirmedPageIndices: List<Int>?,
    @SerialName("selected_page_indices") val selectedPageIndices: List<Int>,
    @SerialName("source_binding") val sourceBinding: String?,
    @SerialName("staged_source_path") val stagedSourcePath: String?,
)

@Serializable
data class ExtractionWarning(
    val code: PdfErrorCode,
    @SerialName("failed_page_indices") val failedPageIndices: List<Int>,
    @SerialName("available_page_indices") val availablePageIndices: List<Int>,
)

@Serializable
data class StartPdfWorkflowRequest(
    @SerialName("material_id") val materialId: String,
    @SerialName("template_id") val templateId: String? = null,
    val definition: WorkflowDefinition? = null,
    @SerialName("page_range") val pageRange: String? = null,
    @SerialName("provider_id") val providerId: String? = null,
    @SerialName("draft_params") val draftParams: StudyDraftParams? = null,
    @SerialName("extraction_budget") val extractionBudget: ExtractionBudget = ExtractionBudget(),
    @SerialName("source_is_private") val sourceIsPrivate: Boolean = false,
)

@Serializable
data class GenerationOverride(
    @SerialName("provider_id") val providerId: String? = null,
    @SerialName("draft_params") val draftParams: StudyDraftParams? = null,
)

@Serializable
data class WorkflowReviewUpdate(
    @SerialName("note_title") val noteTitle: String? = null,
    @SerialName("note_selected") val noteSelected: Boolean? = null,
    val sections: List<SectionReviewEdit> = emptyList(),
    val cards: List<CardReviewEdit> = emptyList(),
)

@Serializable
data class SectionReviewEdit(
    @SerialName("section_index") val sectionIndex: Int,
    val heading: String? = null,
    @SerialName("body_markdown") val bodyMarkdown: String? = null,
    val selected: Boolean? = null,
)

@Serializable
data class CardReviewEdit(
    @SerialName("card_index") val cardIndex: Int,
    val front: String? = null,
    val back: String? = null,
    val selected: Boolean? = null,
)

@Serializable
data class CacheCleanup(
    @SerialName("removed_pages") val removedPages: ULong,
    @SerialName("remaining_bytes") val remainingBytes: ULong,
    @SerialName("removed_snapshots") val removedSnapshots: ULong,
)
