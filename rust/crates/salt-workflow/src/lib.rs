mod definition;
mod pdf;
mod reader;
mod recall;
mod store;

pub use definition::*;
pub use pdf::{ExtractionBudget, EXTRACTOR_VERSION, MAX_PDF_FILE_BYTES};
pub use reader::ReaderManager;
pub use store::{WorkflowStore, DEFAULT_CACHE_BYTES};

use definition::{params, select_pages, ExtractParams};
use pdf::{check_cancel, read_pdf, PdfDocument};
use salt_crdt::{MaterialWorkflowCommitRequest, VaultStore};
use salt_router::SaltRouter;
use salt_types::{
    new_ulid, now_utc_ms, pdf_excerpt_matches, pdf_paragraph_hash, AnchorKind, redact_sensitive_text, sha256_hex, MaterialItemView, MaterialKind,
    MaterialSourceStatus, MaterialStorageMode, PdfErrorCode, PdfPageStatus, PdfPageText,
    ResolvedMaterialSource, SaltError, SaltResult, StudyDraftBundle, StudyDraftParams,
    WorkflowCommitReceipt,
};
use serde::{Deserialize, Serialize};
use std::{
    collections::{BTreeMap, BTreeSet},
    fs::{self, File, OpenOptions},
    io::Write,
    path::{Path, PathBuf},
};
use tokio_util::sync::CancellationToken;

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum RunStatus {
    Extracting,
    AwaitingPartialConfirmation,
    Generating,
    ReadyForReview,
    Committing,
    Committed,
    Failed,
    Cancelled,
    Interrupted,
}

impl RunStatus {
    pub fn as_str(self) -> &'static str {
        match self {
            Self::Extracting => "extracting",
            Self::AwaitingPartialConfirmation => "awaiting_partial_confirmation",
            Self::Generating => "generating",
            Self::ReadyForReview => "ready_for_review",
            Self::Committing => "committing",
            Self::Committed => "committed",
            Self::Failed => "failed",
            Self::Cancelled => "cancelled",
            Self::Interrupted => "interrupted",
        }
    }
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct WorkflowRun {
    pub run_id: String,
    pub material_id: String,
    pub page_id: String,
    pub source_hash: String,
    pub source_is_private: bool,
    pub template_id: String,
    pub template_revision: u32,
    pub definition_snapshot: WorkflowDefinition,
    pub input_fingerprint: String,
    pub status: RunStatus,
    pub current_step: String,
    pub step_states: BTreeMap<String, String>,
    pub draft_revision: u32,
    pub draft_bundle: Option<StudyDraftBundle>,
    pub extracted_pages: Vec<PdfPageText>,
    pub warning_pages: Option<ExtractionWarning>,
    pub commit_receipt: Option<WorkflowCommitReceipt>,
    pub error_code: Option<String>,
    pub error_message: Option<String>,
    pub snapshot_file_path: Option<String>,
    pub created_at_utc: i64,
    pub updated_at_utc: i64,
    pub input: WorkflowInput,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct WorkflowInput {
    pub page_range: Option<String>,
    pub provider_id: String,
    pub draft_params: StudyDraftParams,
    pub extraction_budget: ExtractionBudget,
    pub confirmed_page_indices: Option<Vec<u32>>,
    pub selected_page_indices: Vec<u32>,
    pub(crate) source_binding: Option<String>,
    pub(crate) staged_source_path: Option<PathBuf>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct ExtractionWarning {
    pub code: PdfErrorCode,
    pub failed_page_indices: Vec<u32>,
    pub available_page_indices: Vec<u32>,
}

#[derive(Debug, Deserialize)]
#[serde(deny_unknown_fields)]
pub struct StartPdfWorkflowRequest {
    pub material_id: String,
    pub template_id: Option<String>,
    pub definition: Option<WorkflowDefinition>,
    pub page_range: Option<String>,
    pub provider_id: Option<String>,
    pub draft_params: Option<StudyDraftParams>,
    #[serde(default)]
    pub extraction_budget: ExtractionBudget,
    #[serde(default)]
    pub source_is_private: bool,
}

#[derive(Debug, Default, Deserialize)]
#[serde(deny_unknown_fields)]
pub struct GenerationOverride {
    pub provider_id: Option<String>,
    pub draft_params: Option<StudyDraftParams>,
}

#[derive(Debug, Default, Deserialize)]
#[serde(deny_unknown_fields)]
pub struct WorkflowReviewUpdate {
    pub note_title: Option<String>,
    pub note_selected: Option<bool>,
    #[serde(default)]
    pub sections: Vec<SectionReviewEdit>,
    #[serde(default)]
    pub cards: Vec<CardReviewEdit>,
}

#[derive(Debug, Deserialize)]
#[serde(deny_unknown_fields)]
pub struct SectionReviewEdit {
    pub section_index: usize,
    pub heading: Option<String>,
    pub body_markdown: Option<String>,
    pub selected: Option<bool>,
}

#[derive(Debug, Deserialize)]
#[serde(deny_unknown_fields)]
pub struct CardReviewEdit {
    pub card_index: usize,
    pub front: Option<String>,
    pub back: Option<String>,
    pub selected: Option<bool>,
}

#[derive(Debug, Serialize)]
pub struct CacheCleanup {
    pub removed_pages: u64,
    pub remaining_bytes: u64,
    pub removed_snapshots: u64,
}

impl WorkflowReviewUpdate {
    fn apply(self, draft: &mut StudyDraftBundle) -> SaltResult<()> {
        if self.note_title.is_some() || self.note_selected.is_some() || !self.sections.is_empty() {
            let note = draft
                .note
                .as_mut()
                .ok_or_else(|| SaltError::InvalidInput("This draft has no note".into()))?;
            if let Some(title) = self.note_title {
                note.title = title;
            }
            if let Some(selected) = self.note_selected {
                note.selected = selected;
            }
            for edit in self.sections {
                let section = note
                    .sections
                    .get_mut(edit.section_index)
                    .ok_or_else(|| SaltError::InvalidInput("Unknown draft section index".into()))?;
                if let Some(heading) = edit.heading {
                    section.heading = heading;
                }
                if let Some(body) = edit.body_markdown {
                    section.body_markdown = body;
                }
                if let Some(selected) = edit.selected {
                    section.selected = selected;
                }
            }
        }
        for edit in self.cards {
            let card = draft
                .cards
                .get_mut(edit.card_index)
                .ok_or_else(|| SaltError::InvalidInput("Unknown draft card index".into()))?;
            if let Some(front) = edit.front {
                card.front = front;
            }
            if let Some(back) = edit.back {
                card.back = back;
            }
            if let Some(selected) = edit.selected {
                card.selected = selected;
            }
        }
        Ok(())
    }
}

impl WorkflowRun {
    pub(crate) fn transition(&mut self, status: RunStatus, step: &str, step_status: &str) {
        self.status = status;
        self.current_step = step.into();
        self.step_states.insert(step.into(), step_status.into());
        self.error_code = None;
        self.error_message = None;
    }

    fn recompute_fingerprint(&mut self) -> SaltResult<()> {
        let json = serde_json::to_vec(&(
            &self.material_id,
            &self.source_hash,
            &self.definition_snapshot,
            &self.input.page_range,
            &self.input.provider_id,
            &self.input.draft_params,
            &self.input.confirmed_page_indices,
            self.input.extraction_budget,
        ))
        .map_err(|error| SaltError::InvalidInput(error.to_string()))?;
        self.input_fingerprint = sha256_hex(&json);
        Ok(())
    }

    pub(crate) fn check_review_revision(&self, expected_revision: u32) -> SaltResult<()> {
        if self.status != RunStatus::ReadyForReview || self.draft_revision != expected_revision {
            return Err(SaltError::WorkflowConflict(format!(
                "Expected a reviewable draft at revision {expected_revision}. The current revision is {} and the run is {}.",
                self.draft_revision, self.status.as_str(),
            )));
        }
        Ok(())
    }

    pub(crate) fn increment_revision(&mut self) -> SaltResult<()> {
        self.draft_revision = self
            .draft_revision
            .checked_add(1)
            .ok_or_else(|| SaltError::WorkflowConflict("Draft revision limit reached".into()))?;
        Ok(())
    }

    pub(crate) fn record_commit(&mut self, receipt: WorkflowCommitReceipt) {
        self.commit_receipt = Some(receipt);
        self.snapshot_file_path = None;
        self.transition(RunStatus::Committed, "commit", "committed");
    }

    fn prepare_generation(
        &mut self,
        confirmed: Option<Vec<u32>>,
        overrides: GenerationOverride,
    ) -> SaltResult<()> {
        if let Some(pages) = confirmed {
            if !matches!(
                self.status,
                RunStatus::AwaitingPartialConfirmation | RunStatus::Cancelled
            ) || self.input.confirmed_page_indices.is_some()
                || self
                    .warning_pages
                    .as_ref()
                    .is_none_or(|warning| warning.code != PdfErrorCode::PartialExtraction)
            {
                return Err(SaltError::WorkflowConflict(
                    "This run is not awaiting partial extraction confirmation".into(),
                ));
            }
            let pages: Vec<_> = pages
                .into_iter()
                .collect::<BTreeSet<_>>()
                .into_iter()
                .collect();
            let allowed = &self
                .warning_pages
                .as_ref()
                .expect("partial extraction has a warning")
                .available_page_indices;
            if pages.is_empty() || pages.iter().any(|page| !allowed.contains(page)) {
                return Err(SaltError::InvalidInput(
                    "Confirm at least one available PDF page".into(),
                ));
            }
            self.input.confirmed_page_indices = Some(pages);
            let extract_step = self.definition_snapshot.node(EXTRACT_NODE).node_id.clone();
            self.step_states.insert(extract_step, "completed".into());
        } else {
            if !matches!(
                self.status,
                RunStatus::Failed
                    | RunStatus::Cancelled
                    | RunStatus::Interrupted
                    | RunStatus::ReadyForReview
            ) {
                return Err(SaltError::WorkflowConflict(
                    "This workflow cannot retry generation in its current state".into(),
                ));
            }
            if self.warning_pages.is_some() && self.input.confirmed_page_indices.is_none() {
                return Err(SaltError::WorkflowConflict(
                    "Available pages must be confirmed before generation".into(),
                ));
            }
        }
        if let Some(provider) = overrides.provider_id {
            if provider.trim().is_empty() {
                return Err(SaltError::InvalidInput(
                    "Choose a configured AI provider".into(),
                ));
            }
            self.input.provider_id = provider;
        }
        if let Some(params) = overrides.draft_params {
            params.validate()?;
            self.input.draft_params = params;
        }
        if self
            .extracted_pages
            .iter()
            .all(|page| page.paragraphs.is_empty())
        {
            if self.status != RunStatus::Interrupted {
                return Err(SaltError::WorkflowConflict(
                    "There is no extracted text to retry generation with".into(),
                ));
            }
            let step = self.definition_snapshot.node(EXTRACT_NODE).node_id.clone();
            self.transition(RunStatus::Extracting, &step, "extracting");
        } else {
            let step = self.definition_snapshot.node(DRAFT_NODE).node_id.clone();
            self.transition(RunStatus::Generating, &step, "generating");
        }
        self.recompute_fingerprint()
    }
}

impl WorkflowStore {
    pub fn start_run(
        &self,
        vault: &VaultStore,
        request: StartPdfWorkflowRequest,
        staged_source_path: Option<String>,
    ) -> SaltResult<WorkflowRun> {
        if request.definition.is_some() && request.template_id.is_some() {
            return Err(SaltError::InvalidInput(
                "Choose a template ID or provide an inline definition".into(),
            ));
        }
        let definition = match request.definition {
            Some(definition) => definition,
            None => self.get_template(
                request
                    .template_id
                    .as_deref()
                    .unwrap_or(DEFAULT_TEMPLATE_ID),
            )?,
        };
        validate_workflow(&definition)?;
        let mut extraction = params::<ExtractParams>(definition.node(EXTRACT_NODE))?;
        if let Some(range) = request.page_range {
            // Validate syntax now. Physical page bounds are checked once the PDF is open.
            definition::validate_page_range(&range)?;
            extraction.page_range = Some(range);
        }
        request.extraction_budget.validate()?;
        let draft_params = request
            .draft_params
            .unwrap_or(params(definition.node(DRAFT_NODE))?);
        draft_params.validate()?;
        let material = vault
            .find_material_view(&request.material_id)?
            .ok_or_else(|| {
                SaltError::InvalidInput(format!("Material {} not found", request.material_id))
            })?;
        require_pdf(&material)?;
        let config = vault.load_router_config()?;
        let run_id = new_ulid();
        let snapshot_file_path = (material.material.storage_mode == MaterialStorageMode::LocalLink)
            .then(|| path_string(&self.snapshot_path(&run_id)))
            .transpose()?;
        let source_step = definition.node(SOURCE_NODE).node_id.clone();
        let extract_step = definition.node(EXTRACT_NODE).node_id.clone();
        let timestamp = now_utc_ms();
        let mut run = WorkflowRun {
            run_id,
            material_id: request.material_id,
            page_id: material.material.page_id,
            source_hash: String::new(),
            source_is_private: material.page_is_private || request.source_is_private,
            template_id: definition.template_id.clone(),
            template_revision: definition.revision,
            current_step: extract_step.clone(),
            step_states: BTreeMap::from([
                (source_step, "pending".into()),
                (extract_step, "extracting".into()),
            ]),
            definition_snapshot: definition,
            input_fingerprint: String::new(),
            status: RunStatus::Extracting,
            draft_revision: 0,
            draft_bundle: None,
            extracted_pages: Vec::new(),
            warning_pages: None,
            commit_receipt: None,
            error_code: None,
            error_message: None,
            snapshot_file_path,
            created_at_utc: timestamp,
            updated_at_utc: timestamp,
            input: WorkflowInput {
                page_range: extraction.page_range,
                provider_id: request
                    .provider_id
                    .filter(|id| !id.trim().is_empty())
                    .unwrap_or(config.default_text_provider),
                draft_params,
                extraction_budget: request.extraction_budget,
                confirmed_page_indices: None,
                selected_page_indices: Vec::new(),
                source_binding: material.local_uri_or_path,
                staged_source_path: staged_source_path
                    .filter(|path| !path.is_empty())
                    .map(PathBuf::from),
            },
        };
        run.recompute_fingerprint()?;
        self.insert_run(&run)?;
        Ok(run)
    }

    pub fn extract_run(
        &self,
        vault: &VaultStore,
        run: &WorkflowRun,
        cancel: &CancellationToken,
    ) -> SaltResult<WorkflowRun> {
        self.extract_run_with_file(vault, run, cancel, self.open_staged_source(run)?)
    }

    pub fn open_staged_source(&self, run: &WorkflowRun) -> SaltResult<Option<File>> {
        if run.status != RunStatus::Extracting
            || self.snapshot_path(&run.run_id).is_file()
            || !run
                .input
                .source_binding
                .as_deref()
                .is_some_and(|binding| binding.starts_with("content://"))
        {
            return Ok(None);
        }
        run.input
            .staged_source_path
            .as_ref()
            .map(|path| pdf::open_pdf_file(path))
            .transpose()
    }

    #[doc(hidden)]
    pub fn extract_run_with_file(
        &self,
        vault: &VaultStore,
        run: &WorkflowRun,
        cancel: &CancellationToken,
        staged: Option<File>,
    ) -> SaltResult<WorkflowRun> {
        check_cancel(cancel)?;
        let material = self.run_material(vault, run)?;
        let snapshot = run.snapshot_file_path.as_ref().map(PathBuf::from);
        let resume = snapshot.as_ref().filter(|path| path.is_file());
        let path = if let Some(path) = resume {
            path.clone()
        } else {
            source_path(vault, &material, run.input.staged_source_path.as_deref())?
        };
        let (hash, bytes) = match staged {
            Some(file) if resume.is_none() => pdf::read_pdf_file(file, true, cancel)?,
            _ => read_pdf(&path, true, cancel)?,
        };
        verify_hash(
            &material,
            &hash,
            (!run.source_hash.is_empty()).then_some(run.source_hash.as_str()),
        )?;
        pdf::validate_pdf_header(&bytes)?;
        if let Some(snapshot) = snapshot.as_ref().filter(|_| resume.is_none()) {
            persist_snapshot(snapshot, &bytes)?;
        }
        self.mutate_run(&run.run_id, |current| {
            current.source_hash = hash.clone();
            current.source_is_private |= material.page_is_private;
            current.step_states.insert(
                current
                    .definition_snapshot
                    .node(SOURCE_NODE)
                    .node_id
                    .clone(),
                "completed".into(),
            );
            // The staged input is no longer needed once its bytes have been captured.
            current.input.staged_source_path = None;
            current.recompute_fingerprint()
        })?;
        check_cancel(cancel)?;
        let mut remaining = run.input.extraction_budget;
        let doc = PdfDocument::open(&bytes, remaining)?;
        let selected = select_pages(
            run.input.page_range.as_deref(),
            doc.page_count(),
            remaining.max_pages,
        )?;
        let mut pages = Vec::with_capacity(selected.len());
        let mut available = Vec::new();
        let mut failed = Vec::new();
        for &index in &selected {
            check_cancel(cancel)?;
            let measured = match self.cached_page(&run.material_id, &hash, index)? {
                Some(page) => page,
                None => {
                    let page = doc.extract(index, remaining, cancel)?;
                    self.cache_page(&run.material_id, &hash, &page)?;
                    page
                }
            };
            measured.charge(&mut remaining)?;
            match measured.page.status {
                PdfPageStatus::Available => available.push(index),
                _ => failed.push(index),
            }
            pages.push(measured.page);
        }
        self.mutate_run(&run.run_id, |current| {
            current.input.selected_page_indices = selected;
            current.extracted_pages = pages;
            let extract_step = current
                .definition_snapshot
                .node(EXTRACT_NODE)
                .node_id
                .clone();
            if available.is_empty() {
                current.warning_pages = Some(ExtractionWarning {
                    code: PdfErrorCode::NoTextLayer,
                    failed_page_indices: failed,
                    available_page_indices: available,
                });
                fail_run(
                    current,
                    &PdfErrorCode::NoTextLayer
                        .error("The selected pages have no extractable text layer"),
                );
            } else if !failed.is_empty() {
                current.warning_pages = Some(ExtractionWarning {
                    code: PdfErrorCode::PartialExtraction,
                    failed_page_indices: failed,
                    available_page_indices: available,
                });
                current.transition(
                    RunStatus::AwaitingPartialConfirmation,
                    &extract_step,
                    "awaiting_partial_confirmation",
                );
            } else {
                current.step_states.insert(extract_step, "completed".into());
                let step = current.definition_snapshot.node(DRAFT_NODE).node_id.clone();
                current.transition(RunStatus::Generating, &step, "generating");
            }
            Ok(())
        })
    }

    pub fn confirm_partial_extraction(
        &self,
        run_id: &str,
        pages: Vec<u32>,
    ) -> SaltResult<WorkflowRun> {
        self.prepare_generation(run_id, Some(pages), GenerationOverride::default())
    }

    pub fn retry_workflow_generation(
        &self,
        run_id: &str,
        overrides: GenerationOverride,
    ) -> SaltResult<WorkflowRun> {
        self.prepare_generation(run_id, None, overrides)
    }

    pub async fn generate_run(
        &self,
        vault: &VaultStore,
        router: &SaltRouter,
        run: &WorkflowRun,
        cancel: &CancellationToken,
    ) -> SaltResult<WorkflowRun> {
        if run.status != RunStatus::Generating {
            return Err(SaltError::WorkflowConflict(
                "The run is not awaiting generation".into(),
            ));
        }
        check_cancel(cancel)?;
        let material = self.run_material(vault, run)?;
        let config = vault.load_router_config()?;
        let provider = config
            .providers
            .iter()
            .find(|provider| provider.id == run.input.provider_id)
            .ok_or_else(|| {
                SaltError::InvalidInput(format!(
                    "AI provider {} is not configured",
                    run.input.provider_id
                ))
            })?;
        let mut params = run.input.draft_params.clone();
        if params.output_language.eq_ignore_ascii_case("follow_ui") {
            params.output_language = if config.ai_output_language.trim().is_empty()
                || config.ai_output_language.eq_ignore_ascii_case("follow_ui")
            {
                config.ui_language
            } else {
                config.ai_output_language
            };
        }
        let page = vault.get_page_meta(&material.material.page_id)?;
        if page.is_deleted {
            return Err(SaltError::PageNotFound(page.page_id));
        }
        let effective_is_private =
            run.source_is_private || material.page_is_private || page.is_private;
        if effective_is_private && !run.source_is_private {
            self.mutate_run(&run.run_id, |run| {
                run.source_is_private = true;
                Ok(())
            })?;
        }
        let pages: Vec<_> = run
            .extracted_pages
            .iter()
            .filter(|page| {
                page.status == PdfPageStatus::Available
                    && run
                        .input
                        .confirmed_page_indices
                        .as_ref()
                        .is_none_or(|indices| indices.contains(&page.page_index))
            })
            .cloned()
            .collect();
        let draft = router
            .generate_pdf_study_draft(provider, effective_is_private, &pages, &params, cancel)
            .await?;
        self.mutate_run(&run.run_id, |run| {
            check_cancel(cancel)?;
            run.draft_bundle = Some(draft);
            run.increment_revision()?;
            run.step_states
                .insert(run.current_step.clone(), "completed".into());
            run.transition(RunStatus::ReadyForReview, "review", "ready_for_review");
            Ok(())
        })
    }

    pub fn record_run_failure(&self, run_id: &str, error: &SaltError) -> SaltResult<WorkflowRun> {
        self.mutate_run(run_id, |run| {
            if matches!(
                run.status,
                RunStatus::Extracting
                    | RunStatus::Generating
                    | RunStatus::AwaitingPartialConfirmation
            ) {
                fail_run(run, error);
            }
            Ok(())
        })
    }

    pub fn cancel_idle_run(&self, id: &str) -> SaltResult<()> {
        self.mutate_run(id, |run| {
            if matches!(
                run.status,
                RunStatus::ReadyForReview
                    | RunStatus::AwaitingPartialConfirmation
                    | RunStatus::Interrupted
            ) {
                fail_run(run, &SaltError::Cancelled);
            }
            Ok(())
        })?;
        Ok(())
    }

    pub fn commit_review(
        &self,
        vault: &VaultStore,
        run_id: &str,
        expected_revision: u32,
    ) -> SaltResult<WorkflowCommitReceipt> {
        let _guard = self.commit_lock.lock();
        let run = self.get_run(run_id)?;
        if run.draft_revision != expected_revision {
            return Err(SaltError::WorkflowConflict(format!(
                "Expected draft revision {expected_revision}, but the current revision is {}",
                run.draft_revision,
            )));
        }
        if let Some(receipt) = run
            .commit_receipt
            .or_else(|| vault.find_workflow_commit_receipt(run_id))
        {
            // SQLite and file cleanup are recoverable from the authoritative Vault receipt.
            let _ = self.finish_commit(run_id, receipt.clone());
            return Ok(receipt);
        }
        let run = match self.begin_commit(run_id, expected_revision) {
            Ok(run) => run,
            Err(error) => return vault.find_workflow_commit_receipt(run_id).ok_or(error),
        };
        let result = self.write_commit(vault, &run);
        match result {
            Ok(receipt) => {
                let _ = self.finish_commit(run_id, receipt.clone());
                Ok(receipt)
            }
            Err(error) => {
                self.mutate_run(run_id, |run| {
                    run.transition(RunStatus::ReadyForReview, "review", "ready_for_review");
                    run.step_states.insert("commit".into(), "failed".into());
                    run.error_code = Some(error_code(&error).into());
                    run.error_message = Some(redact_sensitive_text(&error.to_string()));
                    Ok(())
                })?;
                Err(error)
            }
        }
    }

    fn write_commit(
        &self,
        vault: &VaultStore,
        run: &WorkflowRun,
    ) -> SaltResult<WorkflowCommitReceipt> {
        let material = self.run_material(vault, run)?;
        let page = vault.get_page_meta(&run.page_id)?;
        if run.source_is_private && !page.is_private {
            return Err(SaltError::PrivacyBlocked {
                endpoint: "vault".into(),
                reason: "A private PDF workflow can only be committed to a private page".into(),
            });
        }
        let cancel = CancellationToken::new();
        let validate = |path: &Path| -> SaltResult<()> {
            let (hash, _) = read_pdf(path, false, &cancel)?;
            verify_hash(&material, &hash, Some(&run.source_hash))
        };
        if let Some(snapshot) = &run.snapshot_file_path {
            validate(Path::new(snapshot))?;
        }
        match material.material.storage_mode {
            MaterialStorageMode::VaultAsset => validate(&source_path(vault, &material, None)?)?,
            MaterialStorageMode::LocalLink => {
                if let Some(binding) = material
                    .local_uri_or_path
                    .as_deref()
                    .filter(|path| !path.starts_with("content://"))
                {
                    validate(&bound_file_path(binding)?)?;
                }
            }
        }
        let pages: Vec<_> = run
            .extracted_pages
            .iter()
            .filter(|page| {
                run.input
                    .confirmed_page_indices
                    .as_ref()
                    .is_none_or(|indices| indices.contains(&page.page_index))
            })
            .cloned()
            .collect();
        vault.commit_material_workflow(
            &run.page_id,
            MaterialWorkflowCommitRequest {
                run_id: &run.run_id,
                material_id: &run.material_id,
                source_hash: &run.source_hash,
                source_is_private: run.source_is_private,
                local_binding: run.input.source_binding.as_deref(),
                draft: run
                    .draft_bundle
                    .as_ref()
                    .ok_or_else(|| SaltError::WorkflowConflict("The run has no draft".into()))?,
                pages: &pages,
            },
        )
    }

    fn run_material(&self, vault: &VaultStore, run: &WorkflowRun) -> SaltResult<MaterialItemView> {
        let material = vault
            .find_material_view(&run.material_id)?
            .filter(|view| view.material.page_id == run.page_id)
            .ok_or_else(|| {
                SaltError::InvalidInput("The source material is no longer available".into())
            })?;
        require_pdf(&material)?;
        if material.material.storage_mode == MaterialStorageMode::LocalLink
            && material.local_uri_or_path != run.input.source_binding
        {
            return Err(
                PdfErrorCode::SourceVersionChanged.error("The local PDF binding has changed")
            );
        }
        Ok(material)
    }

    pub fn extract_material_page(
        &self,
        vault: &VaultStore,
        material_id: &str,
        staged_source_path: Option<&str>,
        index: u32,
    ) -> SaltResult<PdfPageText> {
        let material = vault
            .find_material_view(material_id)?
            .ok_or_else(|| SaltError::InvalidInput(format!("Material {material_id} not found")))?;
        require_pdf(&material)?;
        let staged = staged_source_path.map(Path::new);
        let snapshot = match staged {
            Some(path) => self
                .snapshot_source_hash(material_id, path)?
                .map(|hash| (path.to_path_buf(), hash)),
            None => self.active_snapshot(material_id, None)?,
        };
        let (path, expected) = match snapshot {
            Some((path, hash)) => (path, Some(hash)),
            None => (
                source_path(vault, &material, staged)?,
                if material.material.storage_mode == MaterialStorageMode::VaultAsset {
                    self.active_asset_source_hash(material_id)?
                } else {
                    None
                },
            ),
        };
        let (hash, bytes) = read_pdf(&path, true, &CancellationToken::new())?;
        verify_hash(&material, &hash, expected.as_deref())?;
        self.preview_page(material_id, &hash, index, &bytes)
    }

    pub fn resolve_material_source(
        &self,
        vault: &VaultStore,
        material_id: &str,
        ref_id: &str,
        staged_path: Option<&str>,
    ) -> SaltResult<ResolvedMaterialSource> {
        let anchored = vault.resolve_material_source_anchor(material_id, ref_id)?;
        let (source, anchor_detail, invalid_detail) = match anchored {
            Some(anchor) => (Some(anchor.source_ref), anchor.anchor_detail, anchor.invalid_detail),
            None => (None, None, false),
        };
        let material = vault.find_material_view(material_id)?;
        let mut result = ResolvedMaterialSource {
            status: MaterialSourceStatus::NotFound,
            annotation_note: source.as_ref().and_then(|source| {
                vault.get_material_source_note(&source.page_id, &source.ref_id)
            }),
            excerpt: source.as_ref().map(|source| source.excerpt.clone()),
            page_index: source.as_ref().map(|source| source.page_index),
            paragraph_id: None,
            source_ref: source,
            material_view: material,
            file_path: None,
            snapshot_file_path: None,
            paragraphs: Vec::new(),
            anchor_detail,
            anchor_fallback_reason: invalid_detail.then(|| "anchor_detail_mismatch".into()),
        };
        let (Some(source), Some(material)) = (&result.source_ref, &result.material_view) else {
            return Ok(result);
        };
        if material.material.asset_hash.as_ref().is_some_and(|hash| {
            material.material.storage_mode == MaterialStorageMode::VaultAsset
                && hash != &source.source_hash
        }) {
            result.status = MaterialSourceStatus::VersionChanged;
            result.anchor_fallback_reason.get_or_insert_with(|| "source_version_changed".into());
            return Ok(result);
        }
        let snapshot = self
            .active_snapshot(material_id, Some(&source.source_hash))?
            .map(|(path, _)| path);
        let staged = staged_path.map(Path::new);
        let path = snapshot
            .clone()
            .map_or_else(|| source_path(vault, material, staged), Ok);
        let read = path.and_then(|path| {
            let (hash, bytes) = read_pdf(&path, true, &CancellationToken::new())?;
            verify_hash(material, &hash, Some(&source.source_hash))?;
            Ok((path, hash, bytes))
        });
        match read {
            Ok((path, hash, bytes)) => {
                result.status = MaterialSourceStatus::Ready;
                result.file_path = Some(path_string(&path)?);
                result.snapshot_file_path = snapshot.as_deref().map(path_string).transpose()?;
                match result.anchor_detail.as_ref().map(|detail| detail.kind) {
                    Some(AnchorKind::Region) => {
                        let stored = result.anchor_detail.as_ref().and_then(|detail| detail.geometry);
                        let aligned = PdfDocument::open(&bytes, ExtractionBudget::default())
                            .and_then(|pdf| pdf.geometry_at(source.page_index))
                            .is_ok_and(|current| stored.is_some_and(|geometry| geometry.is_compatible(current)));
                        if !aligned {
                            result.anchor_fallback_reason = Some("page_geometry_mismatch".into());
                        }
                    }
                    Some(AnchorKind::Page) => {}
                    _ if invalid_detail || source.paragraph_id.is_empty() => {}
                    _ => {
                        match self.preview_page(material_id, &hash, source.page_index, &bytes) {
                            Ok(page) => result.paragraphs = page.paragraphs,
                            Err(SaltError::Database(message)) => return Err(SaltError::Database(message)),
                            Err(_) => {} // The physical page can still be previewed.
                        }
                        let hash = result.anchor_detail.as_ref().and_then(|detail| detail.paragraph_hash.as_deref());
                        result.paragraph_id = resolve_pdf_paragraph(source, hash, &result.paragraphs);
                        if result.paragraph_id.is_none() {
                            result.anchor_fallback_reason = Some("paragraph_no_unique_match".into());
                        }
                    }
                }
            }
            Err(SaltError::PdfExtraction {
                code: PdfErrorCode::FileMissing,
                ..
            }) => {
                result.status = if material.material.storage_mode == MaterialStorageMode::VaultAsset
                {
                    MaterialSourceStatus::VaultAssetPending
                } else {
                    MaterialSourceStatus::MissingFile
                };
            }
            Err(SaltError::PdfExtraction {
                code:
                    PdfErrorCode::SourceVersionChanged
                    | PdfErrorCode::Corrupted
                    | PdfErrorCode::BudgetExceeded,
                ..
            }) => {
                result.status = MaterialSourceStatus::VersionChanged;
            }
            Err(error) => return Err(error),
        }
        if result.status != MaterialSourceStatus::Ready {
            result.anchor_fallback_reason.get_or_insert_with(|| "source_unavailable".into());
        }
        Ok(result)
    }

    fn preview_page(
        &self,
        material_id: &str,
        hash: &str,
        index: u32,
        bytes: &[u8],
    ) -> SaltResult<PdfPageText> {
        if let Some(page) = self.cached_page(material_id, hash, index)? {
            return Ok(page.page);
        }
        let budget = ExtractionBudget::default();
        let page =
            PdfDocument::open(bytes, budget)?.extract(index, budget, &CancellationToken::new())?;
        self.cache_page(material_id, hash, &page)?;
        Ok(page.page)
    }
}

fn resolve_pdf_paragraph(
    source: &salt_types::MaterialSourceRef,
    hash: Option<&str>,
    paragraphs: &[salt_types::PdfParagraph],
) -> Option<String> {
    let matches = |paragraph: &&salt_types::PdfParagraph| {
        pdf_excerpt_matches(&paragraph.text, &source.excerpt)
            && hash.is_none_or(|hash| pdf_paragraph_hash(&paragraph.text) == hash)
    };
    let mut by_id = paragraphs.iter().filter(matches).filter(|paragraph| paragraph.paragraph_id == source.paragraph_id);
    if let Some(found) = by_id.next() {
        return by_id.next().is_none().then(|| found.paragraph_id.clone());
    }
    // A new extractor can move the paragraph ID. Only a unique full-text hash can relocate it.
    hash?;
    let mut by_hash = paragraphs.iter().filter(matches);
    let found = by_hash.next()?;
    by_hash.next().is_none().then(|| found.paragraph_id.clone())
}

fn require_pdf(view: &MaterialItemView) -> SaltResult<()> {
    if view.material.kind != MaterialKind::Pdf {
        return Err(SaltError::InvalidInput(
            "Workflow requires a PDF material".into(),
        ));
    }
    Ok(())
}

fn source_path(
    vault: &VaultStore,
    view: &MaterialItemView,
    staged: Option<&Path>,
) -> SaltResult<PathBuf> {
    let missing = || {
        PdfErrorCode::FileMissing.error("The PDF is missing or has not been staged on this device")
    };
    match view.material.storage_mode {
        MaterialStorageMode::VaultAsset => {
            let relative = view
                .material
                .asset_rel_path
                .as_deref()
                .ok_or_else(missing)?;
            vault.asset_abs_path_checked(relative)
        }
        MaterialStorageMode::LocalLink => {
            let bound = view.local_uri_or_path.as_deref().ok_or_else(missing)?;
            if bound.starts_with("content://") {
                staged.map(Path::to_path_buf).ok_or_else(missing)
            } else {
                bound_file_path(bound)
            }
        }
    }
}

fn bound_file_path(location: &str) -> SaltResult<PathBuf> {
    if location.starts_with("file://") {
        return url::Url::parse(location)
            .ok()
            .and_then(|url| url.to_file_path().ok())
            .ok_or_else(|| PdfErrorCode::FileMissing.error("The local PDF file URI is invalid"));
    }
    Ok(PathBuf::from(location))
}

fn verify_hash(
    material: &MaterialItemView,
    actual: &str,
    expected: Option<&str>,
) -> SaltResult<()> {
    let expected_asset = material
        .material
        .asset_hash
        .as_deref()
        .filter(|_| material.material.storage_mode == MaterialStorageMode::VaultAsset);
    if expected.is_some_and(|hash| hash != actual)
        || expected_asset.is_some_and(|hash| hash != actual)
    {
        return Err(PdfErrorCode::SourceVersionChanged
            .error("The PDF does not match the saved source version"));
    }
    Ok(())
}

fn path_string(path: &Path) -> SaltResult<String> {
    path.to_str()
        .map(str::to_owned)
        .ok_or_else(|| SaltError::InvalidInput("PDF path is not valid Unicode".into()))
}

fn persist_snapshot(path: &Path, bytes: &[u8]) -> SaltResult<()> {
    let temporary = path.with_extension("pdf.tmp");
    let _ = fs::remove_file(&temporary);
    let write = || {
        let mut options = OpenOptions::new();
        options.write(true).create_new(true);
        #[cfg(unix)]
        {
            use std::os::unix::fs::OpenOptionsExt;
            options.mode(0o600);
        }
        let mut file = options.open(&temporary)?;
        file.write_all(bytes)?;
        file.sync_all()?;
        let mut permissions = file.metadata()?.permissions();
        #[cfg(unix)]
        {
            use std::os::unix::fs::PermissionsExt;
            permissions.set_mode(0o400);
        }
        #[cfg(not(unix))]
        permissions.set_readonly(true);
        file.set_permissions(permissions)?;
        fs::rename(&temporary, path)
    };
    if let Err(error) = write() {
        let _ = fs::remove_file(temporary);
        return Err(store::io_error(error));
    }
    Ok(())
}

fn fail_run(run: &mut WorkflowRun, error: &SaltError) {
    let status = if matches!(error, SaltError::Cancelled) {
        RunStatus::Cancelled
    } else {
        RunStatus::Failed
    };
    let step = run.current_step.clone();
    run.transition(status, &step, status.as_str());
    run.error_code = Some(error_code(error).into());
    run.error_message = Some(redact_sensitive_text(&error.to_string()));
}

fn error_code(error: &SaltError) -> &'static str {
    match error {
        SaltError::PdfExtraction { code, .. } => code.as_str(),
        SaltError::PrivacyBlocked { .. } => "privacy_blocked",
        SaltError::Cancelled => "cancelled",
        SaltError::InvalidStudyDraft(_) => "invalid_study_draft",
        SaltError::Network(_) => "network",
        SaltError::WorkflowConflict(_) => "conflict",
        SaltError::InvalidInput(_) => "invalid_input",
        SaltError::SecretNotFound(_) => "secret_not_found",
        SaltError::RateLimited { .. } => "rate_limited",
        _ => "internal",
    }
}
