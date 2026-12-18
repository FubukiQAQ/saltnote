//! UniFFI bindings for Salt Exam (paper building, closed-book attempt, AI preview/execute/cancel,
//! review & atomic commit) and Mistake Book / Retry (Sections 4, 5, 11.2).
use super::{FfiError, SaltEngine, GLOBAL_RUNTIME};
use parking_lot::Mutex;
use salt_canvas::render_recall_answer_slices;
use salt_crdt::exam::ExamVaultCommitRequest;
use salt_router::{ExamEvaluationInput, ExamEvaluationTarget, ExamGenerationInput, SaltRouter};
use salt_types::{
    new_ulid, now_utc_ms, sha256_hex, ExamAiAction, ExamAiPreview, ExamAiSelection,
    ExamAnswerPatch, ExamCommitRequest, ExamCommitResult, ExamEvidence, ExamMode, ExamPaper,
    ExamPaperBuildRecipe, ExamPhase, ExamReviewPatch, MistakeActionRequest, MistakeEvent,
    MistakeFilter, MistakeReason, PlanEvent, PlanEventKind, ProviderConfig, SaltError, SaltResult,
    StudyGoalScope,
};
use std::collections::{BTreeMap, HashMap};
use std::sync::Arc;
use tokio_util::sync::CancellationToken;

const EXAM_AI_PREVIEW_TTL_MS: i64 = 10 * 60 * 1000;

struct StoredExamAiPreview {
    preview: ExamAiPreview,
    vault_session_id: String,
    provider_fingerprint: String,
    content_fingerprint: String,
    provider: ProviderConfig,
    selection: ExamAiSelection,
    attempt_revision: Option<u64>,
    used: bool,
}

#[derive(Default)]
pub(crate) struct ExamAiRuntime {
    previews: Mutex<HashMap<String, StoredExamAiPreview>>,
    active_requests: Mutex<HashMap<String, CancellationToken>>,
}

impl ExamAiRuntime {
    pub(crate) fn clear(&self) {
        self.previews.lock().clear();
        let tokens: Vec<CancellationToken> = self
            .active_requests
            .lock()
            .drain()
            .map(|(_, t)| t)
            .collect();
        for t in tokens {
            t.cancel();
        }
    }
}

fn parse_json<T: serde::de::DeserializeOwned>(raw: &str) -> Result<T, FfiError> {
    serde_json::from_str(raw).map_err(|e| FfiError::InvalidInput {
        detail: format!("Invalid JSON payload: {e}"),
    })
}

fn encode_json<T: serde::Serialize>(value: &T) -> Result<String, FfiError> {
    serde_json::to_string(value).map_err(|e| FfiError::Internal {
        detail: format!("JSON serialization failed: {e}"),
    })
}

fn resolve_exam_provider(
    vault: &salt_crdt::VaultStore,
    provider_id: Option<&str>,
    needs_vision: bool,
) -> SaltResult<ProviderConfig> {
    let cfg = vault.load_router_config()?;
    let target_id = provider_id
        .map(str::trim)
        .filter(|s| !s.is_empty())
        .map(str::to_string)
        .or_else(|| {
            if needs_vision {
                (!cfg.default_vision_provider.trim().is_empty())
                    .then(|| cfg.default_vision_provider.clone())
                    .or_else(|| {
                        (!cfg.default_text_provider.trim().is_empty())
                            .then(|| cfg.default_text_provider.clone())
                    })
            } else {
                (!cfg.default_text_provider.trim().is_empty())
                    .then(|| cfg.default_text_provider.clone())
            }
        });
    if let Some(id) = target_id {
        if let Some(p) = cfg.providers.into_iter().find(|p| p.id == id) {
            return Ok(p);
        }
        return Err(SaltError::InvalidInput(format!(
            "Configured AI provider '{id}' not found"
        )));
    }
    cfg.providers.into_iter().next().ok_or_else(|| {
        SaltError::InvalidInput("No AI provider configured; continue in offline mode".into())
    })
}

fn provider_fingerprint(p: &ProviderConfig) -> String {
    sha256_hex(
        format!(
            "{:?}|{}|{}|{}",
            p.kind, p.base_url, p.model, p.api_key_ref
        )
        .as_bytes(),
    )
}

#[uniffi::export]
impl SaltEngine {
    pub fn build_exam_paper_json(
        &self,
        recipe_json: String,
        seed: u64,
    ) -> Result<String, FfiError> {
        let recipe: ExamPaperBuildRecipe = parse_json(&recipe_json)?;
        let result = self.workflows.build_exam_paper(&self.vault, &recipe, seed)?;
        encode_json(&result)
    }

    pub fn save_exam_paper_json(
        &self,
        paper_json: String,
        expected_revision: Option<u64>,
    ) -> Result<String, FfiError> {
        let paper: ExamPaper = parse_json(&paper_json)?;
        let saved = self.workflows.save_exam_paper(paper, expected_revision)?;
        encode_json(&saved)
    }

    pub fn list_exam_papers_json(&self, reusable_only: bool) -> Result<String, FfiError> {
        encode_json(&self.workflows.list_exam_papers(reusable_only)?)
    }

    #[allow(clippy::too_many_arguments)]
    pub fn start_exam_json(
        &self,
        paper_id: String,
        paper_version: u64,
        destination_page_id: String,
        mode_json: String,
        goal_ids_json: String,
        task_instance_id: Option<String>,
        operation_id: String,
    ) -> Result<String, FfiError> {
        let mode: ExamMode = parse_json(&mode_json)?;
        let goal_ids: Vec<String> = parse_json(&goal_ids_json)?;
        let view = self.workflows.start_exam(
            &paper_id,
            paper_version,
            &destination_page_id,
            mode,
            goal_ids,
            task_instance_id,
            &operation_id,
        )?;
        encode_json(&view)
    }

    pub fn list_exam_attempts_json(&self) -> Result<String, FfiError> {
        encode_json(&self.workflows.list_exam_attempts()?)
    }

    pub fn load_exam_answering_json(
        &self,
        attempt_id: String,
        item_id: Option<String>,
    ) -> Result<String, FfiError> {
        let view = self
            .workflows
            .load_exam_answering(&attempt_id, item_id.as_deref())?;
        encode_json(&view)
    }

    pub fn save_exam_answer_patch_json(
        &self,
        attempt_id: String,
        item_id: String,
        edit_id: String,
        base_revision: u64,
        patch_json: String,
    ) -> Result<String, FfiError> {
        let patch: ExamAnswerPatch = parse_json(&patch_json)?;
        let view = self.workflows.save_exam_answer_patch(
            &attempt_id,
            &item_id,
            &edit_id,
            base_revision,
            patch,
        )?;
        encode_json(&view)
    }

    pub fn pause_exam_json(&self, attempt_id: String, pause: bool) -> Result<String, FfiError> {
        encode_json(&self.workflows.pause_or_resume_exam(&attempt_id, pause)?)
    }

    pub fn submit_exam_json(
        &self,
        attempt_id: String,
        expected_revision: u64,
    ) -> Result<String, FfiError> {
        let view = self.workflows.submit_exam(&attempt_id, expected_revision)?;
        encode_json(&view)
    }

    pub fn load_exam_review_json(&self, attempt_id: String) -> Result<String, FfiError> {
        encode_json(&self.workflows.load_exam_review(&self.vault, &attempt_id)?)
    }

    pub fn update_exam_review_json(
        &self,
        attempt_id: String,
        patch_json: String,
        expected_revision: u64,
    ) -> Result<String, FfiError> {
        let patch: ExamReviewPatch = parse_json(&patch_json)?;
        let view = self
            .workflows
            .update_exam_review(&attempt_id, patch, expected_revision)?;
        encode_json(&view)
    }

    pub fn abandon_exam_draft(&self, attempt_id: String) -> Result<(), FfiError> {
        self.workflows.abandon_exam_draft(&attempt_id)?;
        Ok(())
    }

    pub fn get_exam_receipt_json(
        &self,
        page_id: String,
        attempt_id: String,
    ) -> Result<String, FfiError> {
        let receipt = self.vault.find_exam_receipt(&page_id, &attempt_id)?;
        encode_json(&receipt)
    }

    pub fn list_exam_records_json(&self, page_id: Option<String>) -> Result<String, FfiError> {
        encode_json(&self.vault.list_exam_records(page_id.as_deref()))
    }

    pub fn commit_exam_review_json(
        &self,
        request_json: String,
        local_date: String,
    ) -> Result<String, FfiError> {
        let req: ExamCommitRequest = parse_json(&request_json)?;
        let (attempt, paper, answers, grades, strokes_by_item, draft) = self
            .workflows
            .load_exam_commit_bundle(&req.attempt_id, req.expected_revision)?;

        let commit_res = self.vault.commit_exam_review(ExamVaultCommitRequest {
            attempt_id: &req.attempt_id,
            destination_page_id: &req.destination_page_id,
            paper: &paper,
            mode: attempt.mode,
            goal_ids: &attempt.goal_ids,
            task_instance_id: attempt.task_instance_id.as_deref(),
            assisted: attempt.assisted,
            elapsed_ms: attempt.elapsed_ms,
            answers: &answers,
            grades: &grades,
            strokes_by_item: &strokes_by_item,
            review_draft: &draft,
            commit_request: &req,
            local_date: &local_date,
        });

        let (receipt, record) = match commit_res {
            Ok(pair) => pair,
            Err(err) => {
                // Only revert Committing -> Reviewing when receipt is confirmed absent!
                if self
                    .vault
                    .find_exam_receipt(&req.destination_page_id, &req.attempt_id)
                    .ok()
                    .flatten()
                    .is_none()
                {
                    let _ = self
                        .workflows
                        .set_exam_phase(&req.attempt_id, ExamPhase::Reviewing);
                }
                return Err(err.into());
            }
        };

        // Mark local attempt Saved
        let _ = self
            .workflows
            .set_exam_phase(&req.attempt_id, ExamPhase::Saved);

        // If bound to a planner task instance, record deterministic completion event referencing receipt.
        if let Some(tinst) = &attempt.task_instance_id {
            let evt = PlanEvent {
                event_id: format!("pevt_exam_{}", req.attempt_id),
                task_instance_id: tinst.clone(),
                task_key: String::new(),
                goal_ids: attempt.goal_ids.clone(),
                kind: PlanEventKind::Completed,
                at_utc: receipt.committed_at_utc,
                local_date: local_date.clone(),
                device_id: self.vault.device_state().device_id,
                duration_seconds: (attempt.elapsed_ms / 1000) as u32,
                interval_start_utc: Some(attempt.started_at_utc),
                interval_end_utc: attempt.submitted_at_utc.or(Some(receipt.committed_at_utc)),
                defer_until_date: None,
                evidence_id: Some(receipt.record_id.clone()),
                frozen_card_ids: Vec::new(),
                frozen_mistake_ids: receipt.mistake_ids.clone(),
                scope_fingerprint: String::new(),
            };
            let _ = self.vault.record_plan_event(evt);
        }

        // Refresh derived indexes (never fails the already-committed Vault WAL!)
        let idx_err = self
            .intel
            .refresh_workflow_outputs(&self.vault, &req.destination_page_id)
            .err()
            .map(|e| salt_types::redact_sensitive_text(&e.to_string()));

        encode_json(&ExamCommitResult {
            receipt,
            score_summary: record.score_summary,
            index_refresh_pending: idx_err.is_some(),
            index_refresh_error: idx_err,
        })
    }

    pub fn list_mistakes_json(&self, filter_json: String) -> Result<String, FfiError> {
        let filter: MistakeFilter = parse_json(&filter_json)?;
        encode_json(&self.intel.list_mistakes(&self.vault, &filter))
    }

    pub fn start_mistake_retry_json(
        &self,
        mistake_ids_json: String,
        destination_page_id: String,
        seed: u64,
        operation_id: String,
    ) -> Result<String, FfiError> {
        let mistake_ids: Vec<String> = parse_json(&mistake_ids_json)?;
        if mistake_ids.is_empty() {
            return Err(FfiError::InvalidInput {
                detail: "Select at least one mistake to retry".into(),
            });
        }
        let recipe = ExamPaperBuildRecipe {
            mode: ExamMode::MistakeRetry,
            title: "Mistake Retry".into(),
            item_count: mistake_ids.len() as u32,
            time_limit_s: None,
            type_weights: BTreeMap::new(),
            scopes: Vec::<StudyGoalScope>::new(),
            mistake_ids,
            include_variants: false,
        };
        let built = self.workflows.build_exam_paper(&self.vault, &recipe, seed)?;
        let view = self.workflows.start_exam(
            &built.paper.paper_id,
            built.paper.revision,
            &destination_page_id,
            ExamMode::MistakeRetry,
            Vec::new(),
            None,
            &operation_id,
        )?;
        encode_json(&view)
    }

    pub fn record_mistake_action_json(&self, action_json: String) -> Result<String, FfiError> {
        let req: MistakeActionRequest = parse_json(&action_json)?;
        let existing = self
            .vault
            .list_all_mistake_events()
            .into_iter()
            .find(|(e, _)| e.mistake_id == req.mistake_id)
            .map(|(e, _)| e);
        let ev = MistakeEvent {
            event_id: if req.event_id.trim().is_empty() {
                format!("mevt_{}", new_ulid())
            } else {
                req.event_id
            },
            mistake_id: req.mistake_id,
            page_id: req.page_id,
            origin_attempt_id: existing
                .as_ref()
                .map(|e| e.origin_attempt_id.clone())
                .unwrap_or_default(),
            item_id: existing
                .as_ref()
                .map(|e| e.item_id.clone())
                .unwrap_or_default(),
            retry_attempt_id: None,
            parent_item_id: existing.as_ref().and_then(|e| e.parent_item_id.clone()),
            kind: req.kind,
            reason: req
                .reason
                .or_else(|| existing.as_ref().map(|e| e.reason))
                .unwrap_or(MistakeReason::ConceptUnclear),
            custom_reason: req
                .custom_reason
                .or_else(|| existing.as_ref().and_then(|e| e.custom_reason.clone())),
            assisted: false,
            local_date: req.local_date,
            next_retry_date: req.next_retry_date,
            awarded_points_milli: 0,
            max_points_milli: existing.as_ref().map(|e| e.max_points_milli).unwrap_or(0),
            linked_card_id: req
                .linked_card_id
                .or_else(|| existing.as_ref().and_then(|e| e.linked_card_id.clone())),
            goal_ids: existing.as_ref().map(|e| e.goal_ids.clone()).unwrap_or_default(),
            evidence_ids: existing
                .as_ref()
                .map(|e| e.evidence_ids.clone())
                .unwrap_or_default(),
            material_ids: existing
                .as_ref()
                .map(|e| e.material_ids.clone())
                .unwrap_or_default(),
            prompt_preview: existing
                .as_ref()
                .map(|e| e.prompt_preview.clone())
                .unwrap_or_default(),
            at_utc: now_utc_ms(),
        };
        let stored = self.vault.record_mistake_event(ev)?;
        encode_json(&stored)
    }

    /// Prepares an explicit AI preview & single-use confirmation token (Section 4.5).
    /// Enforces privacy guard BEFORE reading any secrets.
    pub fn prepare_exam_ai_json(
        &self,
        action_json: String,
        selection_json: String,
    ) -> Result<String, FfiError> {
        let action: ExamAiAction = parse_json(&action_json)?;
        let selection: ExamAiSelection = parse_json(&selection_json)?;
        let now = now_utc_ms();

        let (effective_private, item_ids, evidence_count, image_count, text_chars, content_fp, attempt_rev) =
            match action {
                ExamAiAction::GenerateItems => {
                    let paper_id = selection.paper_id.as_deref().ok_or_else(|| {
                        FfiError::InvalidInput {
                            detail: "paper_id is required to prepare AI item generation".into(),
                        }
                    })?;
                    let paper = self.workflows.get_exam_paper(paper_id, None)?;
                    let selected_evs: Vec<&ExamEvidence> = paper
                        .evidences
                        .iter()
                        .filter(|e| {
                            selection.evidence_ids.is_empty()
                                || selection.evidence_ids.contains(&e.evidence_id)
                        })
                        .collect();
                    if selected_evs.is_empty() {
                        return Err(FfiError::InvalidInput {
                            detail: "No verified evidence selected for AI generation".into(),
                        });
                    }
                    let mut is_priv = selected_evs.iter().any(|e| e.captured_private);
                    for ev in &selected_evs {
                        if let Ok(m) = self.vault.get_page_meta(&ev.owner_page_id) {
                            is_priv |= m.is_private;
                        }
                    }
                    let chars: usize = selected_evs
                        .iter()
                        .map(|e| e.excerpt.as_deref().unwrap_or("").chars().count())
                        .sum();
                    let fp = sha256_hex(
                        &serde_json::to_vec(&(paper.paper_id, paper.revision, &selected_evs))
                            .unwrap_or_default(),
                    );
                    (
                        is_priv,
                        Vec::new(),
                        selected_evs.len() as u32,
                        0u32,
                        chars as u32,
                        fp,
                        Some(paper.revision),
                    )
                }
                ExamAiAction::EvaluateAnswers => {
                    let attempt_id = selection.attempt_id.as_deref().ok_or_else(|| {
                        FfiError::InvalidInput {
                            detail: "attempt_id is required to prepare AI grading".into(),
                        }
                    })?;
                    let review = self.workflows.load_exam_review(&self.vault, attempt_id)?;
                    let strokes = self.workflows.load_attempt_all_strokes(attempt_id)?;
                    let target_ids: Vec<String> = if selection.item_ids.is_empty() {
                        review.paper.items.iter().map(|i| i.item_id.clone()).collect()
                    } else {
                        selection.item_ids.clone()
                    };
                    let mut is_priv = self
                        .vault
                        .get_page_meta(&review.attempt.destination_page_id)
                        .is_ok_and(|m| m.is_private);
                    for ev in &review.paper.evidences {
                        is_priv |= ev.captured_private;
                        if let Ok(m) = self.vault.get_page_meta(&ev.owner_page_id) {
                            is_priv |= m.is_private;
                        }
                    }
                    let mut img_cnt = 0u32;
                    let mut chars = 0u32;
                    for iid in &target_ids {
                        if let Some(it) = review.paper.items.iter().find(|i| &i.item_id == iid) {
                            chars = chars.saturating_add(it.prompt.chars().count() as u32);
                        }
                        if let Some(ans) = review.answers.iter().find(|a| &a.item_id == iid) {
                            chars = chars.saturating_add(ans.text.chars().count() as u32);
                        }
                        if let Some(st) = strokes.get(iid) {
                            if !st.is_empty() {
                                let slices = render_recall_answer_slices(st, salt_types::MAX_RECALL_AI_IMAGES)?;
                                img_cnt = img_cnt.saturating_add(slices.len() as u32);
                            }
                        }
                    }
                    let fp = sha256_hex(
                        &serde_json::to_vec(&(
                            &review.attempt.attempt_id,
                            review.attempt.revision,
                            &review.attempt.answer_fingerprint,
                            &target_ids,
                        ))
                        .unwrap_or_default(),
                    );
                    (
                        is_priv,
                        target_ids,
                        review.paper.evidences.len() as u32,
                        img_cnt,
                        chars,
                        fp,
                        Some(review.attempt.revision),
                    )
                }
            };

        let provider = resolve_exam_provider(
            &self.vault,
            selection.provider_id.as_deref(),
            image_count > 0,
        )?;
        // Enforce privacy guard right at preview time (zero secret read!).
        SaltRouter::enforce_privacy_guard(effective_private, &provider)?;

        let token = format!("exai_{}", new_ulid());
        let preview = ExamAiPreview {
            preview_token: token.clone(),
            action,
            provider_id: provider.id.clone(),
            provider_name: provider.name.clone(),
            model_id: provider.model.clone(),
            endpoint_url: provider.base_url.clone(),
            item_ids,
            evidence_count,
            image_count,
            text_chars,
            effective_is_private: effective_private,
            expires_at_utc: now + EXAM_AI_PREVIEW_TTL_MS,
        };
        let p_fp = provider_fingerprint(&provider);
        self.exam_ai.previews.lock().insert(
            token,
            StoredExamAiPreview {
                preview: preview.clone(),
                vault_session_id: self.vault_session_id.clone(),
                provider_fingerprint: p_fp,
                content_fingerprint: content_fp,
                provider,
                selection,
                attempt_revision: attempt_rev,
                used: false,
            },
        );
        encode_json(&preview)
    }

    pub fn execute_exam_ai_json(
        &self,
        preview_token: String,
        request_id: String,
    ) -> Result<String, FfiError> {
        let now = now_utc_ms();
        let stored = {
            let mut previews = self.exam_ai.previews.lock();
            let entry = previews.get_mut(&preview_token).ok_or_else(|| {
                FfiError::Conflict {
                    detail: "Exam AI preview token not found; re-confirm preview".into(),
                }
            })?;
            if entry.used || now > entry.preview.expires_at_utc {
                return Err(FfiError::Conflict {
                    detail: "Exam AI preview token expired or already consumed".into(),
                });
            }
            if entry.vault_session_id != self.vault_session_id {
                return Err(FfiError::Conflict {
                    detail: "Exam AI preview token belongs to a different Vault session".into(),
                });
            }
            // Re-verify provider config hasn't changed since preview!
            let current_provider = resolve_exam_provider(
                &self.vault,
                Some(&entry.provider.id),
                entry.preview.image_count > 0,
            )?;
            if provider_fingerprint(&current_provider) != entry.provider_fingerprint {
                return Err(FfiError::Conflict {
                    detail: "Provider configuration changed since preview; re-confirm".into(),
                });
            }
            entry.used = true;
            (
                entry.preview.clone(),
                current_provider,
                entry.selection.clone(),
                entry.content_fingerprint.clone(),
                entry.attempt_revision,
            )
        };

        let (preview, provider, selection, expected_fp, _expected_rev) = stored;
        let cancel = CancellationToken::new();
        self.exam_ai
            .active_requests
            .lock()
            .insert(request_id.clone(), cancel.clone());

        let result: Result<String, FfiError> = match preview.action {
            ExamAiAction::GenerateItems => (|| {
                let paper_id = selection.paper_id.as_deref().ok_or_else(|| {
                    FfiError::InvalidInput {
                        detail: "Missing paper_id".into(),
                    }
                })?;
                let paper = self.workflows.get_exam_paper(paper_id, None)?;
                let selected_evs: Vec<ExamEvidence> = paper
                    .evidences
                    .iter()
                    .filter(|e| {
                        selection.evidence_ids.is_empty()
                            || selection.evidence_ids.contains(&e.evidence_id)
                    })
                    .cloned()
                    .collect();
                let current_fp = sha256_hex(
                    &serde_json::to_vec(&(paper.paper_id, paper.revision, &selected_evs))
                        .unwrap_or_default(),
                );
                if current_fp != expected_fp {
                    return Err(FfiError::Conflict {
                        detail: "Paper evidence changed since preview; re-confirm".into(),
                    });
                }
                let mut eff_priv = selected_evs.iter().any(|e| e.captured_private);
                for ev in &selected_evs {
                    if let Ok(m) = self.vault.get_page_meta(&ev.owner_page_id) {
                        eff_priv |= m.is_private;
                    }
                }
                SaltRouter::enforce_privacy_guard(eff_priv, &provider)?;
                let input = ExamGenerationInput {
                    effective_is_private: eff_priv,
                    evidences: selected_evs,
                    target_item_count: selection.target_item_count.unwrap_or(5),
                    requested_types: selection.requested_types,
                    output_language: (!selection.output_language.trim().is_empty())
                        .then_some(selection.output_language),
                };
                let router = Arc::clone(&self.router);
                let out = GLOBAL_RUNTIME
                    .block_on(async { router.generate_exam_items(&provider, &input, &cancel).await })?;
                encode_json(&out)
            })(),
            ExamAiAction::EvaluateAnswers => (|| {
                let attempt_id = selection.attempt_id.as_deref().ok_or_else(|| {
                    FfiError::InvalidInput {
                        detail: "Missing attempt_id".into(),
                    }
                })?;
                let review = self.workflows.load_exam_review(&self.vault, attempt_id)?;
                let target_ids = preview.item_ids.clone();
                let current_fp = sha256_hex(
                    &serde_json::to_vec(&(
                        &review.attempt.attempt_id,
                        review.attempt.revision,
                        &review.attempt.answer_fingerprint,
                        &target_ids,
                    ))
                    .unwrap_or_default(),
                );
                if current_fp != expected_fp {
                    return Err(FfiError::Conflict {
                        detail: "Exam attempt changed since preview; re-confirm".into(),
                    });
                }
                let mut eff_priv = self
                    .vault
                    .get_page_meta(&review.attempt.destination_page_id)
                    .is_ok_and(|m| m.is_private);
                for ev in &review.paper.evidences {
                    eff_priv |= ev.captured_private;
                    if let Ok(m) = self.vault.get_page_meta(&ev.owner_page_id) {
                        eff_priv |= m.is_private;
                    }
                }
                SaltRouter::enforce_privacy_guard(eff_priv, &provider)?;

                let strokes = self.workflows.load_attempt_all_strokes(attempt_id)?;
                let mut targets = Vec::new();
                for iid in &target_ids {
                    let Some(item) = review.paper.items.iter().find(|i| &i.item_id == iid) else {
                        continue;
                    };
                    let Some(key) = review.paper.keys.iter().find(|k| &k.item_id == iid) else {
                        continue;
                    };
                    let answer_text = review
                        .answers
                        .iter()
                        .find(|a| &a.item_id == iid)
                        .map(|a| a.text.clone())
                        .unwrap_or_default();
                    let answer_images = if let Some(st) = strokes.get(iid) {
                        if st.is_empty() {
                            Vec::new()
                        } else {
                            render_recall_answer_slices(st, salt_types::MAX_RECALL_AI_IMAGES)?
                                .into_iter()
                                .enumerate()
                                .map(|(idx, s)| (format!("slice_{idx}"), s.webp_bytes))
                                .collect()
                        }
                    } else {
                        Vec::new()
                    };
                    let item_evidences: Vec<ExamEvidence> = review
                        .paper
                        .evidences
                        .iter()
                        .filter(|e| item.evidence_ids.contains(&e.evidence_id))
                        .cloned()
                        .collect();
                    targets.push(ExamEvaluationTarget {
                        item: item.clone(),
                        key: key.clone(),
                        answer_text,
                        answer_images,
                        evidences: item_evidences,
                    });
                }

                let _ = self
                    .workflows
                    .set_exam_phase(attempt_id, ExamPhase::Evaluating);
                let input = ExamEvaluationInput {
                    effective_is_private: eff_priv,
                    targets,
                    output_language: (!selection.output_language.trim().is_empty())
                        .then_some(selection.output_language),
                };
                let router = Arc::clone(&self.router);
                let res = GLOBAL_RUNTIME.block_on(async {
                    router.evaluate_exam_answers(&provider, &input, &cancel).await
                });
                let _ = self
                    .workflows
                    .set_exam_phase(attempt_id, ExamPhase::Reviewing);
                let out = res?;
                encode_json(&out)
            })(),
        };

        self.exam_ai.active_requests.lock().remove(&request_id);
        result
    }

    pub fn cancel_exam_ai(&self, request_id: String) -> Result<(), FfiError> {
        if let Some(tok) = self.exam_ai.active_requests.lock().remove(&request_id) {
            tok.cancel();
        }
        Ok(())
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use salt_types::{
        AiProviderKind, ExamAnsweringView, ExamCommitResult, ExamGrade, ExamGraderKind, ExamItem,
        ExamItemType, ExamKey, ExamOption, ExamReviewView, MistakeSummary, PageMeta,
        ProviderConfig, RouterConfig,
    };
    use std::sync::atomic::{AtomicUsize, Ordering};

    struct CountingSecrets(Arc<AtomicUsize>);
    impl crate::PlatformSecretStore for CountingSecrets {
        fn get_secret(&self, _: String) -> Result<String, FfiError> {
            self.0.fetch_add(1, Ordering::SeqCst);
            Ok("test-key".into())
        }
    }

    #[test]
    fn exam_52_of_80_idempotent_commit_zero_fsrs_writes_and_private_ai_zero_secret_read() {
        let dir = std::env::temp_dir().join(format!("saltnote-exam-e2e-{}", new_ulid()));
        std::fs::create_dir_all(&dir).unwrap();
        let secret_reads = Arc::new(AtomicUsize::new(0));
        let engine = SaltEngine::open(
            dir.to_str().unwrap().into(),
            "Exam-Test".into(),
            Box::new(CountingSecrets(secret_reads.clone())),
        )
        .unwrap();

        let page: PageMeta = serde_json::from_str(
            &engine
                .create_page("Exam Page".into(), "study".into(), false, "[]".into(), "Notes".into())
                .unwrap(),
        )
        .unwrap();
        let priv_page: PageMeta = serde_json::from_str(
            &engine
                .create_page("Secret Page".into(), "study".into(), true, "[]".into(), "Secret".into())
                .unwrap(),
        )
        .unwrap();

        // Save 5-item paper (20 pts each) for Section 4.4 52/80 fixture
        let paper = ExamPaper {
            paper_id: "paper_52_80".into(),
            revision: 0,
            title: "Networks Midterm".into(),
            source_scope_json: "[]".into(),
            seed: 42,
            time_limit_s: Some(1800),
            items: vec![
                ExamItem {
                    item_id: "q1".into(),
                    item_type: ExamItemType::SingleChoice,
                    prompt: "TCP handshake messages?".into(),
                    options: vec![
                        ExamOption { id: "a".into(), text: "3".into() },
                        ExamOption { id: "b".into(), text: "2".into() },
                    ],
                    max_points_milli: 20_000,
                    evidence_ids: vec!["ev1".into()],
                    origin: None,
                    fill_blank_config: None,
                },
                ExamItem {
                    item_id: "q2".into(),
                    item_type: ExamItemType::MultipleChoice,
                    prompt: "Transport layer protocols?".into(),
                    options: vec![
                        ExamOption { id: "tcp".into(), text: "TCP".into() },
                        ExamOption { id: "udp".into(), text: "UDP".into() },
                        ExamOption { id: "ip".into(), text: "IP".into() },
                    ],
                    max_points_milli: 20_000,
                    evidence_ids: vec!["ev1".into()],
                    origin: None,
                    fill_blank_config: None,
                },
                ExamItem {
                    item_id: "q3".into(),
                    item_type: ExamItemType::FillBlank,
                    prompt: "Default HTTPS port is _____.".into(),
                    options: vec![],
                    max_points_milli: 20_000,
                    evidence_ids: vec!["ev1".into()],
                    origin: None,
                    fill_blank_config: None,
                },
                ExamItem {
                    item_id: "q4".into(),
                    item_type: ExamItemType::ShortAnswer,
                    prompt: "Explain congestion avoidance.".into(),
                    options: vec![],
                    max_points_milli: 20_000,
                    evidence_ids: vec!["ev1".into()],
                    origin: None,
                    fill_blank_config: None,
                },
                ExamItem {
                    item_id: "q5".into(),
                    item_type: ExamItemType::Comprehensive,
                    prompt: "Ambiguous question".into(),
                    options: vec![],
                    max_points_milli: 20_000,
                    evidence_ids: vec!["ev1".into()],
                    origin: None,
                    fill_blank_config: None,
                },
            ],
            keys: vec![
                ExamKey { item_id: "q1".into(), accepted_answers: vec![], correct_option_ids: vec!["a".into()], rubric: vec![], explanation: "SYN, SYN-ACK, ACK".into() },
                ExamKey { item_id: "q2".into(), accepted_answers: vec![], correct_option_ids: vec!["tcp".into(), "udp".into()], rubric: vec![], explanation: "TCP and UDP".into() },
                ExamKey { item_id: "q3".into(), accepted_answers: vec!["443".into()], correct_option_ids: vec![], rubric: vec![], explanation: "443".into() },
                ExamKey { item_id: "q4".into(), accepted_answers: vec![], correct_option_ids: vec![], rubric: vec![], explanation: "AIMD".into() },
                ExamKey { item_id: "q5".into(), accepted_answers: vec![], correct_option_ids: vec![], rubric: vec![], explanation: "N/A".into() },
            ],
            evidences: vec![ExamEvidence {
                evidence_id: "ev1".into(),
                owner_page_id: page.page_id.clone(),
                material_id: None,
                source_hash: None,
                page_index: None,
                ref_id: None,
                doc_id: None,
                card_id: None,
                excerpt: Some("TCP uses 3-way handshake; HTTPS port 443".into()),
                content_hash: sha256_hex(b"ev1"),
                captured_private: false,
            }],
            reusable: true,
            created_at_utc: 0,
            updated_at_utc: 0,
        };
        let saved_paper: ExamPaper = serde_json::from_str(
            &engine
                .save_exam_paper_json(serde_json::to_string(&paper).unwrap(), None)
                .unwrap(),
        )
        .unwrap();

        // Start exam (idempotent by operation_id)
        let started_raw = engine
            .start_exam_json(
                saved_paper.paper_id.clone(),
                saved_paper.revision,
                page.page_id.clone(),
                "\"timed_mock\"".into(),
                "[]".into(),
                None,
                "op_start_1".into(),
            )
            .unwrap();
        // Closed-book guarantee: answering JSON must NOT contain answer keys or explanation!
        assert!(!started_raw.contains("SYN, SYN-ACK, ACK"));
        assert!(!started_raw.contains("correct_option_ids"));
        let started: ExamAnsweringView = serde_json::from_str(&started_raw).unwrap();
        let started_dup: ExamAnsweringView = serde_json::from_str(
            &engine
                .start_exam_json(
                    saved_paper.paper_id.clone(),
                    saved_paper.revision,
                    page.page_id.clone(),
                    "\"timed_mock\"".into(),
                    "[]".into(),
                    None,
                    "op_start_1".into(),
                )
                .unwrap(),
        )
        .unwrap();
        assert_eq!(started.attempt.attempt_id, started_dup.attempt.attempt_id);

        // Answer Q1, Q2, Q3 (wrong), Q4
        let v1: ExamAnsweringView = serde_json::from_str(
            &engine
                .save_exam_answer_patch_json(
                    started.attempt.attempt_id.clone(),
                    "q1".into(),
                    "ed1".into(),
                    started.attempt.revision,
                    serde_json::to_string(&ExamAnswerPatch { selected_ids: Some(vec!["a".into()]), ..Default::default() }).unwrap(),
                )
                .unwrap(),
        )
        .unwrap();
        let v2: ExamAnsweringView = serde_json::from_str(
            &engine
                .save_exam_answer_patch_json(
                    v1.attempt.attempt_id.clone(),
                    "q2".into(),
                    "ed2".into(),
                    v1.attempt.revision,
                    serde_json::to_string(&ExamAnswerPatch { selected_ids: Some(vec!["udp".into(), "tcp".into()]), ..Default::default() }).unwrap(),
                )
                .unwrap(),
        )
        .unwrap();
        let v3: ExamAnsweringView = serde_json::from_str(
            &engine
                .save_exam_answer_patch_json(
                    v2.attempt.attempt_id.clone(),
                    "q3".into(),
                    "ed3".into(),
                    v2.attempt.revision,
                    serde_json::to_string(&ExamAnswerPatch { text: Some("80".into()), ..Default::default() }).unwrap(),
                )
                .unwrap(),
        )
        .unwrap();
        let v4: ExamAnsweringView = serde_json::from_str(
            &engine
                .save_exam_answer_patch_json(
                    v3.attempt.attempt_id.clone(),
                    "q4".into(),
                    "ed4".into(),
                    v3.attempt.revision,
                    serde_json::to_string(&ExamAnswerPatch { text: Some("Slow increase".into()), ..Default::default() }).unwrap(),
                )
                .unwrap(),
        )
        .unwrap();

        // Review locked while answering
        assert!(engine.load_exam_review_json(v4.attempt.attempt_id.clone()).is_err());

        // Submit once; second concurrent submit rejected!
        let reviewed: ExamReviewView = serde_json::from_str(
            &engine
                .submit_exam_json(v4.attempt.attempt_id.clone(), v4.attempt.revision)
                .unwrap(),
        )
        .unwrap();
        assert!(engine.submit_exam_json(v4.attempt.attempt_id.clone(), v4.attempt.revision).is_err());

        // Confirm grades: Q3 = 0, Q4 = 12, Q5 = voided -> 52/80 = 65%
        let mut draft = reviewed.review_draft.clone();
        draft.selected_mistake_item_ids = vec!["q3".into(), "q4".into()];
        draft.card_drafts.push(salt_types::ExamReviewCardDraft {
            draft_id: "draft_q4".into(),
            item_id: "q4".into(),
            front: "Congestion avoidance?".into(),
            back: "AIMD".into(),
            selected: true,
            linked_card_id: None,
            similar_card_ids: vec![],
        });
        let updated: ExamReviewView = serde_json::from_str(
            &engine
                .update_exam_review_json(
                    reviewed.attempt.attempt_id.clone(),
                    serde_json::to_string(&ExamReviewPatch {
                        grades: vec![
                            ExamGrade { item_id: "q3".into(), auto_points_milli: None, awarded_points_milli: Some(0), rubric_marks: vec![], grader: ExamGraderKind::SelfEval, accepted: true, voided: false, void_reason: None, reason: "Wrong port".into(), ai_suggested_points_milli: None, ai_reason: None },
                            ExamGrade { item_id: "q4".into(), auto_points_milli: None, awarded_points_milli: Some(12_000), rubric_marks: vec![], grader: ExamGraderKind::SelfEval, accepted: true, voided: false, void_reason: None, reason: "Partial".into(), ai_suggested_points_milli: None, ai_reason: None },
                            ExamGrade { item_id: "q5".into(), auto_points_milli: None, awarded_points_milli: None, rubric_marks: vec![], grader: ExamGraderKind::ManualAdjusted, accepted: true, voided: true, void_reason: Some("Ambiguous".into()), reason: String::new(), ai_suggested_points_milli: None, ai_reason: None },
                        ],
                        review_draft: Some(draft),
                    })
                    .unwrap(),
                    reviewed.attempt.revision,
                )
                .unwrap(),
        )
        .unwrap();
        assert_eq!(updated.score_summary.confirmed_points_milli, 52_000);
        assert_eq!(updated.score_summary.effective_max_points_milli, 80_000);
        assert_eq!(updated.score_summary.percentage_x100, Some(6500));

        // Commit twice (idempotency check) + verify 0 ReviewLog written!
        let commit_req = ExamCommitRequest {
            attempt_id: updated.attempt.attempt_id.clone(),
            expected_revision: updated.attempt.revision,
            destination_page_id: page.page_id.clone(),
            selected_mistake_item_ids: vec!["q3".into(), "q4".into()],
            selected_card_draft_ids: vec!["draft_q4".into()],
            create_correction_document: true,
        };
        let committed1: ExamCommitResult = serde_json::from_str(
            &engine
                .commit_exam_review_json(serde_json::to_string(&commit_req).unwrap(), "2026-12-18".into())
                .unwrap(),
        )
        .unwrap();
        let committed2: ExamCommitResult = serde_json::from_str(
            &engine
                .commit_exam_review_json(serde_json::to_string(&commit_req).unwrap(), "2026-12-18".into())
                .unwrap(),
        )
        .unwrap();
        assert_eq!(committed1.receipt, committed2.receipt);
        assert_eq!(committed1.receipt.mistake_ids.len(), 2);
        assert_eq!(committed1.receipt.card_ids.len(), 1);
        assert!(committed1.receipt.correction_doc_id.is_some());
        let (_, all_logs) = engine.vault.get_all_cards_and_logs();
        assert!(all_logs.is_empty(), "Exam commit MUST NEVER write ReviewLog!");

        let mistakes: Vec<MistakeSummary> = serde_json::from_str(
            &engine
                .list_mistakes_json(serde_json::to_string(&MistakeFilter::default()).unwrap())
                .unwrap(),
        )
        .unwrap();
        assert_eq!(mistakes.len(), 2);

        // Private AI guard check: configure cloud provider, mark private paper, verify PrivacyBlocked & 0 secret reads!
        engine
            .vault
            .save_router_config(&RouterConfig {
                providers: vec![ProviderConfig {
                    id: "cloud_openai".into(),
                    name: "Cloud".into(),
                    kind: AiProviderKind::OpenAiCompatible,
                    base_url: "https://api.openai.com/v1".into(),
                    model: "gpt-4o".into(),
                    api_key_ref: "vault://cloud_key".into(),
                }],
                default_text_provider: "cloud_openai".into(),
                default_vision_provider: "cloud_openai".into(),
                ..Default::default()
            })
            .unwrap();
        let mut priv_paper = saved_paper.clone();
        priv_paper.paper_id = "paper_priv".into();
        priv_paper.revision = 0;
        priv_paper.evidences[0].owner_page_id = priv_page.page_id.clone();
        priv_paper.evidences[0].captured_private = true;
        engine
            .save_exam_paper_json(serde_json::to_string(&priv_paper).unwrap(), None)
            .unwrap();
        let blocked = engine.prepare_exam_ai_json(
            "\"generate_items\"".into(),
            serde_json::to_string(&ExamAiSelection {
                provider_id: Some("cloud_openai".into()),
                attempt_id: None,
                paper_id: Some("paper_priv".into()),
                item_ids: vec![],
                evidence_ids: vec!["ev1".into()],
                target_item_count: Some(2),
                requested_types: vec![],
                output_language: "en".into(),
            })
            .unwrap(),
        );
        assert!(matches!(blocked, Err(FfiError::PrivacyBlocked { .. })));
        assert_eq!(secret_reads.load(Ordering::SeqCst), 0);

        drop(engine);
        let _ = std::fs::remove_dir_all(&dir);
    }
}
