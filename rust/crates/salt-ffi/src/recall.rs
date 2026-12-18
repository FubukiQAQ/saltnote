use super::{reader::parse_study_json, to_ffi_json, FfiError, SaltEngine, GLOBAL_RUNTIME};
use parking_lot::Mutex;
use salt_canvas::render_recall_answer_slices;
use salt_router::{
    decode_and_verify_recall_crop, encode_recall_image_base64, RecallEvalImage,
    RecallEvaluationInput, SaltRouter,
};
use salt_types::{
    new_ulid, now_utc_ms, sha256_hex, validate_study_id, AppendRecallInkRequest,
    CommitRecallReviewRequest, EraseRecallInkRequest, ExecuteRecallEvaluationRequest,
    ListRecallsRequest, PageRange, PdfErrorCode, PrepareRecallEvaluationRequest, ProviderConfig,
    RecallCommitResult, RecallEvaluationManifest, RecallPhase, RecallPreviewImageItem,
    RevealRecallRequest, SaltError, SaveRecallAnswerRequest, StartRecallRequest,
    UpdateRecallReviewRequest, MAX_RECALL_AI_IMAGES, MAX_RECALL_AI_IMAGE_BYTES,
    MAX_RECALL_AI_PARAGRAPHS, MAX_RECALL_AI_TEXT_CHARS,
};
use std::collections::{HashMap, HashSet};

const MAX_RECALL_PREVIEW_TOKENS: usize = 16;
const MAX_RECALL_IMAGE_EDGE_PX: u32 = 1280;

#[derive(Clone)]
struct StoredRecallPreview {
    attempt_id: String,
    owner_page_id: String,
    material_id: String,
    source_hash: String,
    answer_hash: String,
    provider_id: String,
    model_id: String,
    base_url: String,
    provider_kind: salt_types::AiProviderKind,
    effective_is_private: bool,
    input_fingerprint: String,
    question: String,
    answer_text: String,
    evidence_paragraphs: Vec<salt_types::RecallEvidenceParagraphInput>,
    images: Vec<RecallEvalImage>,
    output_language_hint: Option<String>,
    created_at_utc: i64,
}

#[derive(Default)]
pub(super) struct RecallPreviewStore {
    tokens: Mutex<HashMap<String, StoredRecallPreview>>,
}

impl RecallPreviewStore {
    fn insert(&self, token: String, preview: StoredRecallPreview) {
        let mut map = self.tokens.lock();
        if map.len() >= MAX_RECALL_PREVIEW_TOKENS {
            if let Some(oldest_key) = map
                .iter()
                .min_by_key(|(_, v)| v.created_at_utc)
                .map(|(k, _)| k.clone())
            {
                map.remove(&oldest_key);
            }
        }
        map.insert(token, preview);
    }

    fn take(&self, token: &str) -> Option<StoredRecallPreview> {
        self.tokens.lock().remove(token)
    }

    pub(super) fn clear(&self) {
        self.tokens.lock().clear();
    }
}

fn find_provider(vault: &salt_crdt::VaultStore, provider_id: &str) -> Result<ProviderConfig, FfiError> {
    let cfg = vault.load_router_config()?;
    cfg.providers
        .into_iter()
        .find(|p| p.id == provider_id)
        .ok_or_else(|| {
            FfiError::NotFound {
                detail: format!("AI provider not found: {provider_id}"),
            }
        })
}

#[uniffi::export]
impl SaltEngine {
    pub fn start_recall_json(&self, request_json: String) -> Result<String, FfiError> {
        let req: StartRecallRequest = parse_study_json(&request_json, 64 * 1024)?;
        let (session, session_private) = self.readers.session_info(&req.session_id)?;
        let current_private = self
            .vault
            .get_page_study_projection(&session.owner_page_id)
            .map(|p| p.is_private)
            .unwrap_or(session_private);
        let attempt = self.workflows.start_recall_attempt(
            &session.owner_page_id,
            &session.material_id,
            &session.source_hash,
            session_private || current_private,
            Some(session.page_count),
            req.scope,
            req.question,
            req.timer_seconds,
            req.previous_attempt_id,
        )?;
        to_ffi_json(&attempt)
    }

    pub fn load_recall_json(
        &self,
        attempt_id: String,
        include_ink: bool,
    ) -> Result<String, FfiError> {
        validate_study_id(&attempt_id)?;
        let attempt = self
            .workflows
            .load_recall_attempt(&self.vault, &attempt_id, include_ink)?;
        to_ffi_json(&attempt)
    }

    pub fn list_recalls_json(&self, request_json: String) -> Result<String, FfiError> {
        let req: ListRecallsRequest = parse_study_json(&request_json, 32 * 1024)?;
        validate_study_id(&req.material_id)?;
        let result = self.workflows.list_recall_attempts(&self.vault, &req)?;
        to_ffi_json(&result)
    }

    pub fn save_recall_answer_json(
        &self,
        attempt_id: String,
        request_json: String,
    ) -> Result<String, FfiError> {
        validate_study_id(&attempt_id)?;
        let req: SaveRecallAnswerRequest = parse_study_json(&request_json, 512 * 1024)?;
        let updated = self.workflows.save_recall_answer(&attempt_id, &req)?;
        to_ffi_json(&updated)
    }

    pub fn append_recall_ink_json(
        &self,
        attempt_id: String,
        request_json: String,
    ) -> Result<String, FfiError> {
        validate_study_id(&attempt_id)?;
        let req: AppendRecallInkRequest = parse_study_json(&request_json, 32 * 1024 * 1024)?;
        let updated = self.workflows.append_recall_ink(&attempt_id, &req)?;
        to_ffi_json(&updated)
    }

    pub fn erase_recall_ink_json(
        &self,
        attempt_id: String,
        request_json: String,
    ) -> Result<String, FfiError> {
        validate_study_id(&attempt_id)?;
        let req: EraseRecallInkRequest = parse_study_json(&request_json, 256 * 1024)?;
        let updated = self.workflows.erase_recall_ink(&attempt_id, &req)?;
        to_ffi_json(&updated)
    }

    pub fn reveal_recall_json(
        &self,
        attempt_id: String,
        request_json: String,
    ) -> Result<String, FfiError> {
        validate_study_id(&attempt_id)?;
        let req: RevealRecallRequest = parse_study_json(&request_json, 16 * 1024)?;
        let updated = self.workflows.reveal_recall(&attempt_id, &req)?;
        to_ffi_json(&updated)
    }

    pub fn update_recall_review_json(
        &self,
        attempt_id: String,
        request_json: String,
    ) -> Result<String, FfiError> {
        validate_study_id(&attempt_id)?;
        let req: UpdateRecallReviewRequest = parse_study_json(&request_json, 2 * 1024 * 1024)?;
        let updated = self.workflows.update_recall_review(&attempt_id, &req)?;
        to_ffi_json(&updated)
    }

    pub fn commit_recall_review_json(
        &self,
        attempt_id: String,
        session_id: Option<String>,
        request_json: String,
    ) -> Result<String, FfiError> {
        validate_study_id(&attempt_id)?;
        let req: CommitRecallReviewRequest = parse_study_json(&request_json, 64 * 1024)?;
        let current = self
            .workflows
            .load_recall_attempt(&self.vault, &attempt_id, false)?;
        let verified_binding = if current.phase != RecallPhase::Saved {
            self.readers.verify_recall_commit_source(
                &self.vault,
                session_id.as_deref(),
                &current.material_id,
                &current.source_hash,
                req.recheck_staged_path.as_deref(),
            )?
        } else {
            None
        };
        let (receipt, record) = self.workflows.commit_recall_attempt(
            &self.vault,
            &attempt_id,
            &req,
            verified_binding.as_deref(),
        )?;
        let index_refresh_error = self
            .intel
            .refresh_workflow_outputs(&self.vault, &receipt.page_id)
            .err()
            .map(|_| "Study index refresh failed".to_owned());
        to_ffi_json(&RecallCommitResult {
            receipt,
            record,
            index_refresh_pending: index_refresh_error.is_some(),
            index_refresh_error,
        })
    }

    pub fn discard_recall(&self, attempt_id: String) -> Result<(), FfiError> {
        validate_study_id(&attempt_id)?;
        self.workflows.discard_recall_draft(&attempt_id)?;
        Ok(())
    }

    pub fn delete_recall_record(
        &self,
        page_id: String,
        attempt_id: String,
    ) -> Result<(), FfiError> {
        validate_study_id(&attempt_id)?;
        self.vault.delete_recall_record(&page_id, &attempt_id)?;
        let _ = self.intel.refresh_material_study(&self.vault, &page_id);
        Ok(())
    }

    pub fn copy_recall_ink_to_canvas_json(
        &self,
        page_id: String,
        attempt_id: String,
        title: Option<String>,
    ) -> Result<String, FfiError> {
        validate_study_id(&attempt_id)?;
        let canvas = self
            .vault
            .copy_recall_ink_to_canvas(&page_id, &attempt_id, title)?;
        to_ffi_json(&canvas)
    }

    pub fn list_recall_similar_cards_json(
        &self,
        material_id: String,
        source_hash: String,
        ranges_json: String,
        include_private: bool,
    ) -> Result<String, FfiError> {
        validate_study_id(&material_id)?;
        let ranges: Vec<PageRange> = parse_study_json(&ranges_json, 64 * 1024)?;
        let hints = self.intel.list_recall_similar_cards(
            &self.vault,
            &material_id,
            &source_hash,
            &ranges,
            include_private,
        )?;
        to_ffi_json(&hints)
    }

    /// Prepares a bounded, privacy-checked AI Recall comparison preview and issues a client-scoped `preview_token`.
    /// NEVER writes unreviewed handwriting slices into `assets/`.
    /// NEVER silently drops selected paragraphs or image slices when limits are exceeded.
    pub fn prepare_recall_evaluation_json(&self, request_json: String) -> Result<String, FfiError> {
        let req: PrepareRecallEvaluationRequest =
            parse_study_json(&request_json, 16 * 1024 * 1024)?;
        validate_study_id(&req.attempt_id)?;

        let attempt = self
            .workflows
            .load_recall_attempt(&self.vault, &req.attempt_id, true)?;
        if !matches!(attempt.phase, RecallPhase::Revealed | RecallPhase::Reviewing) {
            return Err(FfiError::Conflict {
                detail: "Recall must be revealed before AI comparison".into(),
            });
        }
        let answer_hash = attempt
            .answer_hash
            .clone()
            .ok_or_else(|| FfiError::Conflict {
                detail: "Recall answer is not frozen yet".into(),
            })?;

        let (session, session_private) = self.readers.session_info(&req.session_id)?;
        if session.material_id != attempt.material_id || session.source_hash != attempt.source_hash {
            return Err(PdfErrorCode::SourceVersionChanged
                .error("Reader session does not match this recall's material version")
                .into());
        }

        // Compute effective privacy from captured recall flag + current owner page + active session
        let current_page_private = self
            .vault
            .get_page_study_projection(&attempt.owner_page_id)
            .map(|p| p.is_private)
            .unwrap_or(true);
        let effective_is_private =
            attempt.source_is_private || session_private || current_page_private;

        let provider = find_provider(&self.vault, &req.provider_id)?;
        // Hard privacy guard BEFORE reading any secrets or preparing remote send!
        SaltRouter::enforce_privacy_guard(effective_is_private, &provider)?;

        if req.evidence_paragraphs.len() > MAX_RECALL_AI_PARAGRAPHS {
            return Err(PdfErrorCode::InputLimitExceeded
                .error(format!(
                    "At most {MAX_RECALL_AI_PARAGRAPHS} evidence paragraphs are allowed"
                ))
                .into());
        }
        if req.evidence_paragraphs.is_empty() && req.source_crops.is_empty() {
            return Err(FfiError::InvalidInput {
                detail: "Select at least one source paragraph or region crop as evidence".into(),
            });
        }

        // Verify selected paragraphs belong to the active reader session and accumulate exact char count
        let mut page_cache: HashMap<u32, salt_types::PdfPageReadResult> = HashMap::new();
        let mut seen_evidence_ids = HashSet::new();
        let mut verified_paragraphs = Vec::with_capacity(req.evidence_paragraphs.len());
        let mut page_set: HashSet<u32> = HashSet::new();
        let mut total_text_chars: usize =
            attempt.question.chars().count() + attempt.answer_text.chars().count();

        for ev in &req.evidence_paragraphs {
            validate_study_id(&ev.evidence_id)?;
            if !seen_evidence_ids.insert(ev.evidence_id.clone()) {
                return Err(FfiError::InvalidInput {
                    detail: format!("Duplicate evidence_id: {}", ev.evidence_id),
                });
            }
            if ev.page_index >= session.page_count {
                return Err(FfiError::InvalidInput {
                    detail: "Evidence page index out of bounds".into(),
                });
            }
            let page = if let Some(cached) = page_cache.get(&ev.page_index) {
                cached
            } else {
                let loaded =
                    self.readers
                        .read_pdf_page(&self.vault, &req.session_id, ev.page_index)?;
                page_cache.insert(ev.page_index, loaded);
                page_cache.get(&ev.page_index).expect("inserted")
            };
            let matched = page
                .page_text
                .paragraphs
                .iter()
                .find(|p| p.paragraph_id == ev.paragraph_id)
                .ok_or_else(|| FfiError::InvalidInput {
                    detail: format!(
                        "Selected paragraph {} not found on page {}",
                        ev.paragraph_id,
                        ev.page_index + 1
                    ),
                })?;
            total_text_chars += matched.text.chars().count();
            page_set.insert(ev.page_index);
            verified_paragraphs.push(salt_types::RecallEvidenceParagraphInput {
                evidence_id: ev.evidence_id.clone(),
                page_index: ev.page_index,
                paragraph_id: matched.paragraph_id.clone(),
                text: matched.text.clone(),
            });
        }

        if total_text_chars > MAX_RECALL_AI_TEXT_CHARS {
            return Err(PdfErrorCode::InputLimitExceeded
                .error(format!(
                    "Selected text ({total_text_chars} chars) exceeds {MAX_RECALL_AI_TEXT_CHARS} limit"
                ))
                .into());
        }

        // Render active recall handwriting into bounded in-memory WebP slices (<= 4, <= 1280px, NO assets/ writes!)
        let answer_slices = render_recall_answer_slices(&attempt.strokes, MAX_RECALL_AI_IMAGES)?;
        let total_image_count = answer_slices.len() + req.source_crops.len();
        if total_image_count > MAX_RECALL_AI_IMAGES {
            return Err(PdfErrorCode::InputLimitExceeded
                .error(format!(
                    "Total images ({total_image_count}) exceed maximum of {MAX_RECALL_AI_IMAGES}; narrow scope or fewer crops"
                ))
                .into());
        }

        if attempt.answer_text.trim().is_empty() && answer_slices.is_empty() {
            return Err(FfiError::InvalidInput {
                detail: "Recall answer is empty; nothing to compare".into(),
            });
        }

        let mut eval_images: Vec<RecallEvalImage> = Vec::with_capacity(total_image_count);
        let mut preview_images: Vec<RecallPreviewImageItem> = Vec::with_capacity(total_image_count);
        let mut answer_part_ids = Vec::new();
        if !attempt.answer_text.trim().is_empty() {
            answer_part_ids.push("text".to_owned());
        }
        let mut total_image_bytes: usize = 0;

        for slice in answer_slices {
            total_image_bytes += slice.webp_bytes.len();
            let b64 = encode_recall_image_base64(&slice.webp_bytes);
            answer_part_ids.push(slice.part_id.clone());
            preview_images.push(RecallPreviewImageItem {
                part_id: slice.part_id.clone(),
                is_answer_slice: true,
                page_index: None,
                width_px: slice.width_px,
                height_px: slice.height_px,
                byte_len: slice.webp_bytes.len() as u32,
                mime_type: "image/webp".into(),
                image_base64: b64,
            });
            eval_images.push(RecallEvalImage {
                part_id: slice.part_id,
                is_answer_slice: true,
                page_index: None,
                mime_type: "image/webp".into(),
                bytes: slice.webp_bytes,
            });
        }

        // Validate platform-cropped original PDF regions
        for crop in &req.source_crops {
            validate_study_id(&crop.evidence_id)?;
            if !seen_evidence_ids.insert(crop.evidence_id.clone()) {
                return Err(FfiError::InvalidInput {
                    detail: format!("Duplicate crop evidence_id: {}", crop.evidence_id),
                });
            }
            if crop.page_index >= session.page_count {
                return Err(FfiError::InvalidInput {
                    detail: "Crop page index out of bounds".into(),
                });
            }
            crop.rect.validate()?;
            let (w, h, mime, bytes) = decode_and_verify_recall_crop(
                &crop.image_base64,
                MAX_RECALL_IMAGE_EDGE_PX,
                MAX_RECALL_AI_IMAGE_BYTES,
            )?;
            total_image_bytes += bytes.len();
            page_set.insert(crop.page_index);
            let b64 = encode_recall_image_base64(&bytes);
            preview_images.push(RecallPreviewImageItem {
                part_id: crop.evidence_id.clone(),
                is_answer_slice: false,
                page_index: Some(crop.page_index),
                width_px: w,
                height_px: h,
                byte_len: bytes.len() as u32,
                mime_type: mime.into(),
                image_base64: b64,
            });
            eval_images.push(RecallEvalImage {
                part_id: crop.evidence_id.clone(),
                is_answer_slice: false,
                page_index: Some(crop.page_index),
                mime_type: mime.into(),
                bytes,
            });
        }

        if total_image_bytes > MAX_RECALL_AI_IMAGE_BYTES {
            return Err(PdfErrorCode::InputLimitExceeded
                .error(format!(
                    "Total encoded image bytes ({total_image_bytes}) exceed 6 MiB limit"
                ))
                .into());
        }

        let mut page_indices: Vec<u32> = page_set.into_iter().collect();
        page_indices.sort_unstable();
        let mut evidence_ids: Vec<String> = seen_evidence_ids.into_iter().collect();
        evidence_ids.sort_unstable();

        // Compute deterministic input fingerprint binding model, endpoint, privacy, answer & evidence
        let fp_bytes = serde_json::to_vec(&(
            &attempt.attempt_id,
            &answer_hash,
            &provider.id,
            &provider.model,
            &provider.base_url,
            effective_is_private,
            &verified_paragraphs,
            eval_images
                .iter()
                .map(|img| (&img.part_id, sha256_hex(&img.bytes)))
                .collect::<Vec<_>>(),
        ))
        .map_err(|e| SaltError::Io(e.to_string()))?;
        let input_fingerprint = sha256_hex(&fp_bytes);
        let preview_token = format!("rprev_{}", new_ulid());

        let stored = StoredRecallPreview {
            attempt_id: attempt.attempt_id.clone(),
            owner_page_id: attempt.owner_page_id.clone(),
            material_id: attempt.material_id.clone(),
            source_hash: attempt.source_hash.clone(),
            answer_hash: answer_hash.clone(),
            provider_id: provider.id.clone(),
            model_id: provider.model.clone(),
            base_url: provider.base_url.clone(),
            provider_kind: provider.kind,
            effective_is_private,
            input_fingerprint,
            question: attempt.question.clone(),
            answer_text: attempt.answer_text.clone(),
            evidence_paragraphs: verified_paragraphs,
            images: eval_images,
            output_language_hint: req.output_language_hint,
            created_at_utc: now_utc_ms(),
        };
        self.recall_previews.insert(preview_token.clone(), stored);

        let manifest = RecallEvaluationManifest {
            preview_token,
            attempt_id: attempt.attempt_id,
            answer_hash,
            provider_id: provider.id,
            provider_display_name: provider.name,
            model_id: provider.model,
            requires_vision: total_image_count > 0,
            effective_is_private,
            page_indices,
            paragraph_count: req.evidence_paragraphs.len() as u32,
            total_text_chars: total_text_chars as u32,
            total_image_count: total_image_count as u32,
            total_image_bytes: total_image_bytes as u32,
            answer_text_preview: attempt.answer_text.chars().take(400).collect(),
            preview_images,
            evidence_ids,
            answer_part_ids,
        };
        to_ffi_json(&manifest)
    }

    /// Executes a previously previewed and user-confirmed AI Recall evaluation.
    /// Cancellable via `cancel_study_task(request_id)` and `SaltEngine::drop`.
    /// Preserves all manual findings on error, cancel, or retry.
    pub fn evaluate_recall_json(&self, request_json: String) -> Result<String, FfiError> {
        let req: ExecuteRecallEvaluationRequest = parse_study_json(&request_json, 32 * 1024)?;
        validate_study_id(&req.attempt_id)?;
        validate_study_id(&req.request_id)?;

        let preview = self
            .recall_previews
            .take(&req.preview_token)
            .ok_or_else(|| FfiError::Conflict {
                detail: "Preview token expired or already used; preview again".into(),
            })?;
        if preview.attempt_id != req.attempt_id {
            return Err(FfiError::Conflict {
                detail: "Preview token does not match this recall attempt".into(),
            });
        }

        // Re-fetch live provider config & live page privacy; invalidate token on ANY drift!
        let live_provider = find_provider(&self.vault, &preview.provider_id).map_err(|_| {
            FfiError::Conflict {
                detail: "Selected AI provider changed or was removed; preview again".into(),
            }
        })?;
        let live_page_private = self
            .vault
            .get_page_study_projection(&preview.owner_page_id)
            .map(|p| p.is_private)
            .unwrap_or(true);
        let live_effective_private = preview.effective_is_private || live_page_private;
        if live_provider.model != preview.model_id
            || live_provider.base_url != preview.base_url
            || live_provider.kind != preview.provider_kind
            || live_effective_private != preview.effective_is_private
        {
            return Err(FfiError::Conflict {
                detail: "AI provider, endpoint, model, or privacy changed since preview; preview again"
                    .into(),
            });
        }
        let current_attempt =
            self.workflows
                .load_recall_attempt(&self.vault, &preview.attempt_id, false)?;
        if current_attempt.material_id != preview.material_id
            || current_attempt.source_hash != preview.source_hash
            || current_attempt.answer_hash.as_deref() != Some(preview.answer_hash.as_str())
        {
            return Err(FfiError::Conflict {
                detail: "Recall material version or answer changed since preview; preview again"
                    .into(),
            });
        }

        // Re-enforce privacy guard before transitioning phase or touching secrets!
        SaltRouter::enforce_privacy_guard(live_effective_private, &live_provider)?;

        let task = self.study_tasks.start(req.request_id.clone())?;
        let (_started, prev_phase) = self
            .workflows
            .begin_recall_evaluation(&preview.attempt_id, &preview.answer_hash)?;

        let eval_input = RecallEvaluationInput {
            attempt_id: preview.attempt_id.clone(),
            answer_hash: preview.answer_hash.clone(),
            request_id: req.request_id.clone(),
            effective_is_private: live_effective_private,
            question: preview.question,
            answer_text: preview.answer_text,
            evidence_paragraphs: preview.evidence_paragraphs,
            images: preview.images,
            output_language_hint: preview.output_language_hint,
        };
        let _fp_keep = preview.input_fingerprint;

        let router = std::sync::Arc::clone(&self.router);
        let cancel = task.cancel.clone();
        let result = GLOBAL_RUNTIME.block_on(async move {
            router
                .evaluate_material_recall(&live_provider, &eval_input, &cancel)
                .await
        });

        match result {
            Ok(output) => {
                let updated = self.workflows.finish_recall_evaluation(
                    &preview.attempt_id,
                    &preview.answer_hash,
                    output,
                )?;
                to_ffi_json(&updated)
            }
            Err(err) => {
                let _ = self
                    .workflows
                    .abort_recall_evaluation(&preview.attempt_id, prev_phase);
                Err(err.into())
            }
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::PlatformSecretStore;
    use salt_types::{
        AiProviderKind, PdfInkPoint, PdfInkStrokeInput, RecallEvidenceParagraphInput, RecallFinding,
        RecallFindingKind, RecallFindingSource, RecallReviewDraft, RecallScope, RouterConfig,
    };
    use std::sync::atomic::{AtomicUsize, Ordering};
    use std::sync::Arc;
    use tokio::io::{AsyncReadExt, AsyncWriteExt};
    use tokio::net::TcpListener;

    struct CountingSecretStore(Arc<AtomicUsize>);
    impl PlatformSecretStore for CountingSecretStore {
        fn get_secret(&self, _key_ref: String) -> Result<String, FfiError> {
            self.0.fetch_add(1, Ordering::SeqCst);
            Ok("sk-recall-test".into())
        }
    }

    fn make_simple_pdf(path: &std::path::Path) {
        use lopdf::{dictionary, content::{Content, Operation}, Document, Object, Stream};
        let mut doc = Document::with_version("1.5");
        let pages_id = doc.new_object_id();
        let font_id = doc.add_object(dictionary! {
            "Type" => "Font",
            "Subtype" => "Type1",
            "BaseFont" => "Helvetica",
        });
        let resources_id = doc.add_object(dictionary! {
            "Font" => dictionary! { "F1" => font_id },
        });
        let content = Content {
            operations: vec![
                Operation::new("BT", vec![]),
                Operation::new("Tf", vec!["F1".into(), 12.into()]),
                Operation::new("Td", vec![72.into(), 720.into()]),
                Operation::new(
                    "Tj",
                    vec![Object::string_literal(
                        "Sliding window advances on cumulative ACK and retransmits after timeout.",
                    )],
                ),
                Operation::new("ET", vec![]),
            ],
        };
        let content_id = doc.add_object(Stream::new(dictionary! {}, content.encode().unwrap()));
        let page_id = doc.add_object(dictionary! {
            "Type" => "Page",
            "Parent" => pages_id,
            "Contents" => content_id,
            "Resources" => resources_id,
            "MediaBox" => vec![0.into(), 0.into(), 612.into(), 792.into()],
        });
        let pages = dictionary! {
            "Type" => "Pages",
            "Kids" => vec![page_id.into()],
            "Count" => 1,
        };
        doc.objects.insert(pages_id, Object::Dictionary(pages));
        let catalog_id = doc.add_object(dictionary! {
            "Type" => "Catalog",
            "Pages" => pages_id,
        });
        doc.trailer.set("Root", catalog_id);
        doc.save(path).unwrap();
    }

    #[test]
    fn ffi_recall_ai_preview_token_invalidation_privacy_and_manual_preservation() {
        let dir = std::env::temp_dir().join(format!("saltnote-recall-ffi-{}", new_ulid()));
        std::fs::create_dir_all(&dir).unwrap();
        let pdf_path = dir.join("tcp.pdf");
        make_simple_pdf(&pdf_path);

        let secret_reads = Arc::new(AtomicUsize::new(0));
        let engine = SaltEngine::open(
            dir.join("vault").to_string_lossy().into_owned(),
            "test".into(),
            Box::new(CountingSecretStore(Arc::clone(&secret_reads))),
        )
        .unwrap();

        let page_json = engine
            .create_page("TCP".into(), "study".into(), false, "[]".into(), String::new())
            .unwrap();
        let page: salt_types::PageMeta = serde_json::from_str(&page_json).unwrap();
        let mat_json = engine
            .import_page_material_file_json(
                page.page_id.clone(),
                pdf_path.to_string_lossy().into_owned(),
                Some("TCP".into()),
                None,
                None,
                String::new(),
            )
            .unwrap();
        let mat: salt_types::PageMaterial = serde_json::from_str(&mat_json).unwrap();
        let session_json = engine
            .open_pdf_reader_json(mat.material_id.clone(), None, None)
            .unwrap();
        let session: salt_types::ReaderSession = serde_json::from_str(&session_json).unwrap();
        let page_read_json = engine.read_pdf_page_json(session.session_id.clone(), 0).unwrap();
        let page_read: salt_types::PdfPageReadResult = serde_json::from_str(&page_read_json).unwrap();
        let para = page_read.page_text.paragraphs.first().unwrap().clone();

        // Start recall, draw ink, reveal, add a manual finding!
        let start_json = engine
            .start_recall_json(
                serde_json::to_string(&StartRecallRequest {
                    session_id: session.session_id.clone(),
                    scope: RecallScope {
                        page_ranges: vec![PageRange { start_page: 0, end_page: 0 }],
                        anchor_ref_ids: vec![],
                        pending_anchors: vec![],
                    },
                    question: "Explain sliding window".into(),
                    timer_seconds: None,
                    previous_attempt_id: None,
                })
                .unwrap(),
            )
            .unwrap();
        let started: salt_types::RecallAttempt = serde_json::from_str(&start_json).unwrap();
        let with_ink_json = engine
            .append_recall_ink_json(
                started.attempt_id.clone(),
                serde_json::to_string(&AppendRecallInkRequest {
                    expected_revision: started.revision,
                    strokes: vec![PdfInkStrokeInput {
                        stroke_id: "ink_s1".into(),
                        brush_kind: "pen".into(),
                        color_argb: 0xFF000000,
                        base_width: 4.0,
                        coord_version: 1,
                        points: vec![
                            PdfInkPoint { x: 20.0, y: 20.0, pressure: 0.7, dt_ms: 0 },
                            PdfInkPoint { x: 180.0, y: 80.0, pressure: 0.8, dt_ms: 16 },
                        ],
                    }],
                })
                .unwrap(),
            )
            .unwrap();
        let with_ink: salt_types::RecallAttempt = serde_json::from_str(&with_ink_json).unwrap();
        let revealed_json = engine
            .reveal_recall_json(
                started.attempt_id.clone(),
                serde_json::to_string(&RevealRecallRequest {
                    expected_revision: with_ink.revision,
                    elapsed_ms: 4_000,
                    blank_acknowledged: false,
                })
                .unwrap(),
            )
            .unwrap();
        let revealed: salt_types::RecallAttempt = serde_json::from_str(&revealed_json).unwrap();

        let manual_review = RecallReviewDraft {
            findings: vec![RecallFinding {
                finding_id: "manual_1".into(),
                kind: RecallFindingKind::Missing,
                source: RecallFindingSource::Manual,
                evidence_ids: vec![],
                evidence_page_index: Some(0),
                evidence_ref_id: None,
                evidence_excerpt: Some(para.text.clone()),
                evidence_anchor: None,
                answer_parts: vec![],
                explanation: "My manual note must survive AI errors!".into(),
                correction: String::new(),
                accepted: true,
                card_draft: None,
            }],
            ..Default::default()
        };
        let _ = engine
            .update_recall_review_json(
                started.attempt_id.clone(),
                serde_json::to_string(&UpdateRecallReviewRequest {
                    expected_revision: revealed.revision,
                    review: manual_review,
                })
                .unwrap(),
            )
            .unwrap();

        // Spawn local mock OpenAI server: first returns vision error, second returns valid findings
        let (addr, server_handle) = GLOBAL_RUNTIME.block_on(async {
            let listener = TcpListener::bind("127.0.0.1:0").await.unwrap();
            let addr = listener.local_addr().unwrap();
            let handle = tokio::spawn(async move {
                let responses = vec![
                    (
                        "400 Bad Request",
                        serde_json::json!({"error": {"message": "Model does not support image input"}})
                            .to_string(),
                    ),
                    (
                        "200 OK",
                        serde_json::json!({
                            "choices": [{
                                "message": {
                                    "content": serde_json::json!({
                                        "findings": [{
                                            "kind": "partial",
                                            "evidence_ids": ["e0_0"],
                                            "answer_parts": ["ink_1"],
                                            "explanation": "Sketched ACK flow, missed timeout."
                                        }]
                                    }).to_string()
                                }
                            }]
                        })
                        .to_string(),
                    ),
                ];
                for (status, body) in responses {
                    let (mut sock, _) = listener.accept().await.unwrap();
                    let mut buf = vec![0u8; 65536];
                    let _ = sock.read(&mut buf).await;
                    let resp = format!(
                        "HTTP/1.1 {status}\r\nContent-Type: application/json\r\nConnection: close\r\nContent-Length: {}\r\n\r\n{body}",
                        body.len()
                    );
                    sock.write_all(resp.as_bytes()).await.unwrap();
                }
            });
            (addr, handle)
        });

        // Save local provider
        engine
            .save_router_config_json(
                serde_json::to_string(&RouterConfig {
                    providers: vec![
                        ProviderConfig {
                            id: "local_v".into(),
                            name: "Local Vision".into(),
                            kind: AiProviderKind::OpenAiCompatible,
                            base_url: format!("http://{addr}/v1"),
                            model: "vision-1".into(),
                            api_key_ref: "vault://key_local".into(),
                        },
                        ProviderConfig {
                            id: "cloud_p".into(),
                            name: "Cloud".into(),
                            kind: AiProviderKind::OpenAiCompatible,
                            base_url: "https://api.openai.com/v1".into(),
                            model: "gpt-4o".into(),
                            api_key_ref: "vault://key_cloud".into(),
                        },
                    ],
                    default_text_provider: "local_v".into(),
                    default_vision_provider: "local_v".into(),
                    ..RouterConfig::default()
                })
                .unwrap(),
            )
            .unwrap();

        let assets_before: Vec<_> = std::fs::read_dir(dir.join("vault/assets"))
            .map(|d| d.flatten().collect())
            .unwrap_or_default();

        // 1. Prepare preview -> check NO assets/ writes, valid WebP slice preview
        let prep_req = PrepareRecallEvaluationRequest {
            attempt_id: started.attempt_id.clone(),
            session_id: session.session_id.clone(),
            provider_id: "local_v".into(),
            evidence_paragraphs: vec![RecallEvidenceParagraphInput {
                evidence_id: "e0_0".into(),
                page_index: 0,
                paragraph_id: para.paragraph_id.clone(),
                text: para.text.clone(),
            }],
            source_crops: vec![],
            output_language_hint: Some("en".into()),
        };
        let manifest_json = engine
            .prepare_recall_evaluation_json(serde_json::to_string(&prep_req).unwrap())
            .unwrap();
        let manifest: RecallEvaluationManifest = serde_json::from_str(&manifest_json).unwrap();
        assert!(manifest.requires_vision);
        assert_eq!(manifest.total_image_count, 1);
        assert_eq!(manifest.preview_images[0].part_id, "ink_1");
        assert!(manifest.preview_images[0].width_px <= 1280);
        let assets_after: Vec<_> = std::fs::read_dir(dir.join("vault/assets"))
            .map(|d| d.flatten().collect())
            .unwrap_or_default();
        assert_eq!(
            assets_before.len(),
            assets_after.len(),
            "Recall preview slicing MUST NEVER write into assets/"
        );

        // 2. Changing provider model invalidates the preview token!
        let mut cfg = engine.vault.load_router_config().unwrap();
        cfg.providers[0].model = "vision-2".into();
        engine
            .save_router_config_json(serde_json::to_string(&cfg).unwrap())
            .unwrap();
        let drift_err = engine
            .evaluate_recall_json(
                serde_json::to_string(&ExecuteRecallEvaluationRequest {
                    attempt_id: started.attempt_id.clone(),
                    request_id: "req_drift".into(),
                    preview_token: manifest.preview_token,
                })
                .unwrap(),
            )
            .unwrap_err();
        assert!(matches!(drift_err, FfiError::Conflict { .. }));

        // 3. Re-prepare -> first mock call returns VisionUnsupported -> manual finding MUST be preserved!
        let m2: RecallEvaluationManifest = serde_json::from_str(
            &engine
                .prepare_recall_evaluation_json(serde_json::to_string(&prep_req).unwrap())
                .unwrap(),
        )
        .unwrap();
        let v_err = engine
            .evaluate_recall_json(
                serde_json::to_string(&ExecuteRecallEvaluationRequest {
                    attempt_id: started.attempt_id.clone(),
                    request_id: "req_vision_err".into(),
                    preview_token: m2.preview_token,
                })
                .unwrap(),
            )
            .unwrap_err();
        assert!(matches!(v_err, FfiError::PdfExtraction { ref code, .. } if code == "vision_unsupported"));
        let after_err: salt_types::RecallAttempt = serde_json::from_str(
            &engine
                .load_recall_json(started.attempt_id.clone(), false)
                .unwrap(),
        )
        .unwrap();
        assert_eq!(after_err.phase, RecallPhase::Reviewing);
        assert_eq!(after_err.review.findings.len(), 1);
        assert_eq!(after_err.review.findings[0].finding_id, "manual_1");

        // 4. Retry succeeds -> stores AI suggestion while STILL keeping manual finding untouched!
        let m3: RecallEvaluationManifest = serde_json::from_str(
            &engine
                .prepare_recall_evaluation_json(serde_json::to_string(&prep_req).unwrap())
                .unwrap(),
        )
        .unwrap();
        let ok_attempt: salt_types::RecallAttempt = serde_json::from_str(
            &engine
                .evaluate_recall_json(
                    serde_json::to_string(&ExecuteRecallEvaluationRequest {
                        attempt_id: started.attempt_id.clone(),
                        request_id: "req_ok".into(),
                        preview_token: m3.preview_token,
                    })
                    .unwrap(),
                )
                .unwrap(),
        )
        .unwrap();
        assert_eq!(ok_attempt.review.findings.len(), 1);
        assert_eq!(ok_attempt.review.findings[0].finding_id, "manual_1");
        assert_eq!(ok_attempt.evaluation.as_ref().unwrap().findings.len(), 1);
        assert_eq!(
            ok_attempt.evaluation.as_ref().unwrap().findings[0].explanation,
            "Sketched ACK flow, missed timeout."
        );

        // 5. Private page blocks cloud provider with 0 additional secret lookups!
        engine
            .vault
            .update_page_meta(&page.page_id, None, None, Some(true), None)
            .unwrap();
        let reads_before_priv = secret_reads.load(Ordering::SeqCst);
        let priv_req = PrepareRecallEvaluationRequest {
            provider_id: "cloud_p".into(),
            ..prep_req
        };
        let priv_err = engine
            .prepare_recall_evaluation_json(serde_json::to_string(&priv_req).unwrap())
            .unwrap_err();
        assert!(matches!(priv_err, FfiError::PrivacyBlocked { .. }));
        assert_eq!(
            secret_reads.load(Ordering::SeqCst),
            reads_before_priv,
            "Blocked private recall MUST NOT read any secrets"
        );

        GLOBAL_RUNTIME.block_on(server_handle).unwrap();
        let _ = std::fs::remove_dir_all(&dir);
    }
}
