use super::{FfiError, SaltEngine, GLOBAL_RUNTIME};
use parking_lot::Mutex;
use salt_crdt::VaultStore;
use salt_router::SaltRouter;
use salt_types::{redact_sensitive_text, ListMaterialBacklinksRequest, SaltError, SaltResult};
use salt_workflow::{node_descriptors, validate_workflow, RunStatus, WorkflowRun, WorkflowStore};
use serde::{de::DeserializeOwned, Serialize};
use serde_json::json;
use std::{collections::HashMap, fs::File, sync::Arc};
use tokio_util::sync::CancellationToken;

#[uniffi::export(callback_interface)]
pub trait WorkflowProgressListener: Send + Sync {
    fn on_progress(&self, run_id: String, step_id: String, status: String);
}

#[derive(Clone, Default)]
pub(super) struct WorkflowTasks {
    active: Arc<Mutex<HashMap<String, CancellationToken>>>,
    shutdown: CancellationToken,
}

impl WorkflowTasks {
    pub(super) fn cancel_all(&self) {
        self.shutdown.cancel();
    }
}

struct WorkflowTask {
    active: WorkflowTasks,
    vault: Arc<VaultStore>,
    router: Arc<SaltRouter>,
    store: Arc<WorkflowStore>,
    cancel: CancellationToken,
    run_id: String,
    listener: Box<dyn WorkflowProgressListener>,
}

impl WorkflowTask {
    fn notify(&self, run: &WorkflowRun) {
        if !self.active.shutdown.is_cancelled() {
            self.listener.on_progress(
                run.run_id.clone(),
                run.current_step.clone(),
                run.status.as_str().into(),
            );
        }
    }

    async fn process(&self, mut run: WorkflowRun, staged: Option<File>) -> SaltResult<WorkflowRun> {
        if run.status == RunStatus::Extracting {
            self.notify(&run);
            let (store, vault, cancel) =
                (self.store.clone(), self.vault.clone(), self.cancel.clone());
            run = tokio::task::spawn_blocking(move || {
                store.extract_run_with_file(&vault, &run, &cancel, staged)
            })
            .await
            .map_err(|error| SaltError::Io(format!("PDF extraction task failed: {error}")))??;
        }
        if self.cancel.is_cancelled() {
            return Err(SaltError::Cancelled);
        }
        if run.status == RunStatus::Generating {
            self.notify(&run);
            run = self
                .store
                .generate_run(&self.vault, &self.router, &run, &self.cancel)
                .await?;
        }
        Ok(run)
    }

    async fn execute(self, run: WorkflowRun, staged: SaltResult<Option<File>>) {
        let result = match staged {
            Ok(staged) => self.process(run, staged).await,
            Err(error) => Err(error),
        };
        let terminal = {
            let mut active = self.active.active.lock();
            let result = match result {
                Ok(run)
                    if self.cancel.is_cancelled()
                        && run.status == RunStatus::AwaitingPartialConfirmation =>
                {
                    self.store
                        .record_run_failure(&self.run_id, &SaltError::Cancelled)
                }
                Ok(run) => Ok(run),
                Err(error) => self.store.record_run_failure(&self.run_id, &error),
            };
            active.remove(&self.run_id);
            result
        };
        if let Ok(run) = terminal {
            self.notify(&run);
        }
    }
}

fn parse_json<T: DeserializeOwned>(value: &str) -> Result<T, FfiError> {
    serde_json::from_str(value).map_err(|error| FfiError::InvalidInput {
        detail: error.to_string(),
    })
}

fn encode_json<T: Serialize>(value: &T) -> Result<String, FfiError> {
    serde_json::to_string(value).map_err(|error| FfiError::Internal {
        detail: error.to_string(),
    })
}

impl SaltEngine {
    fn spawn_workflow(
        &self,
        run: WorkflowRun,
        listener: Box<dyn WorkflowProgressListener>,
        active: &mut HashMap<String, CancellationToken>,
    ) {
        let cancel = self.workflow_tasks.shutdown.child_token();
        active.insert(run.run_id.clone(), cancel.clone());
        // Hold an open handle before returning. Android can then unlink the staged file
        // while the background task reads it and writes the immutable run snapshot.
        let staged = self.workflows.open_staged_source(&run);
        let task = WorkflowTask {
            active: self.workflow_tasks.clone(),
            vault: Arc::clone(&self.vault),
            router: Arc::clone(&self.router),
            store: Arc::clone(&self.workflows),
            cancel,
            run_id: run.run_id.clone(),
            listener,
        };
        GLOBAL_RUNTIME.spawn(task.execute(run, staged));
    }

    fn resume_workflow(
        &self,
        run_id: &str,
        listener: Box<dyn WorkflowProgressListener>,
        prepare: impl FnOnce() -> SaltResult<WorkflowRun>,
    ) -> Result<(), FfiError> {
        let mut active = self.workflow_tasks.active.lock();
        if active.contains_key(run_id) {
            return Err(
                SaltError::WorkflowConflict("The workflow is already running".into()).into(),
            );
        }
        self.spawn_workflow(prepare()?, listener, &mut active);
        Ok(())
    }
}

#[uniffi::export]
impl SaltEngine {
    pub fn list_workflow_node_types_json(&self) -> Result<String, FfiError> {
        encode_json(&node_descriptors())
    }

    pub fn list_workflow_templates_json(&self) -> Result<String, FfiError> {
        encode_json(&self.workflows.list_templates()?)
    }

    pub fn save_workflow_template_json(&self, template_json: String) -> Result<String, FfiError> {
        encode_json(&self.workflows.save_template(parse_json(&template_json)?)?)
    }

    pub fn delete_workflow_template(&self, template_id: String) -> Result<(), FfiError> {
        self.workflows.delete_template(&template_id)?;
        Ok(())
    }

    pub fn validate_workflow_json(&self, definition_json: String) -> Result<(), FfiError> {
        validate_workflow(&parse_json(&definition_json)?)?;
        Ok(())
    }

    pub fn start_pdf_workflow(
        &self,
        request_json: String,
        staged_source_path: Option<String>,
        listener: Box<dyn WorkflowProgressListener>,
    ) -> Result<String, FfiError> {
        let request = parse_json(&request_json)?;
        let mut active = self.workflow_tasks.active.lock();
        let run = self
            .workflows
            .start_run(&self.vault, request, staged_source_path)?;
        let id = run.run_id.clone();
        self.spawn_workflow(run, listener, &mut active);
        Ok(id)
    }

    pub fn confirm_partial_extraction(
        &self,
        run_id: String,
        confirmed_page_indices: Vec<u32>,
        listener: Box<dyn WorkflowProgressListener>,
    ) -> Result<(), FfiError> {
        self.resume_workflow(&run_id, listener, || {
            self.workflows
                .confirm_partial_extraction(&run_id, confirmed_page_indices)
        })
    }

    pub fn retry_workflow_generation(
        &self,
        run_id: String,
        override_json: String,
        listener: Box<dyn WorkflowProgressListener>,
    ) -> Result<(), FfiError> {
        let overrides = parse_json(&override_json)?;
        self.resume_workflow(&run_id, listener, || {
            self.workflows.retry_workflow_generation(&run_id, overrides)
        })
    }

    pub fn get_workflow_run_json(&self, run_id: String) -> Result<String, FfiError> {
        let mut run = self.workflows.get_run(&run_id)?;
        run.extracted_pages.clear();
        encode_json(&run)
    }

    pub fn list_workflow_runs_json(&self, material_id: Option<String>) -> Result<String, FfiError> {
        encode_json(&self.workflows.list_runs(material_id.as_deref())?)
    }

    pub fn get_workflow_extracted_pages_json(&self, run_id: String) -> Result<String, FfiError> {
        encode_json(&self.workflows.get_run(&run_id)?.extracted_pages)
    }

    pub fn extract_material_pdf_page_json(
        &self,
        material_id: String,
        staged_source_path: Option<String>,
        page_index: u32,
    ) -> Result<String, FfiError> {
        encode_json(&self.workflows.extract_material_page(
            &self.vault,
            &material_id,
            staged_source_path.as_deref(),
            page_index,
        )?)
    }

    pub fn cancel_workflow(&self, run_id: String) -> Result<(), FfiError> {
        let active = self.workflow_tasks.active.lock();
        if let Some(cancel) = active.get(&run_id) {
            cancel.cancel();
        } else {
            self.workflows.cancel_idle_run(&run_id)?;
        }
        Ok(())
    }

    pub fn discard_workflow_run(&self, run_id: String) -> Result<(), FfiError> {
        let active = self.workflow_tasks.active.lock();
        if active.contains_key(&run_id) {
            return Err(SaltError::WorkflowConflict(
                "Wait for the active workflow operation to finish".into(),
            )
            .into());
        }
        self.workflows.discard_run(&run_id)?;
        Ok(())
    }

    pub fn cleanup_workflow_cache_json(
        &self,
        material_id: Option<String>,
        max_cache_bytes: Option<u64>,
    ) -> Result<String, FfiError> {
        encode_json(
            &self
                .workflows
                .cleanup_material_cache(material_id.as_deref(), max_cache_bytes)?,
        )
    }

    pub fn update_workflow_review_json(
        &self,
        run_id: String,
        expected_draft_revision: u32,
        update_json: String,
    ) -> Result<String, FfiError> {
        let mut run = self.workflows.update_workflow_review(
            &run_id,
            expected_draft_revision,
            parse_json(&update_json)?,
        )?;
        run.extracted_pages.clear();
        encode_json(&run)
    }

    pub fn commit_workflow_review_json(
        &self,
        run_id: String,
        expected_draft_revision: u32,
    ) -> Result<String, FfiError> {
        let receipt =
            self.workflows
                .commit_review(&self.vault, &run_id, expected_draft_revision)?;
        let index_error = self
            .intel
            .refresh_workflow_outputs(&self.vault, &receipt.page_id)
            .err()
            .map(|error| redact_sensitive_text(&error.to_string()));
        encode_json(&json!({
            "receipt": receipt,
            "index_refresh_pending": index_error.is_some(),
            "index_refresh_error": index_error,
        }))
    }

    pub fn resolve_material_source_json(
        &self,
        material_id: String,
        ref_id: String,
        staged_local_path: Option<String>,
    ) -> Result<String, FfiError> {
        encode_json(&self.workflows.resolve_material_source(
            &self.vault,
            &material_id,
            &ref_id,
            staged_local_path.as_deref(),
        )?)
    }

    pub fn get_card_material_sources_json(
        &self,
        page_id: String,
        card_id: String,
    ) -> Result<String, FfiError> {
        encode_json(&self.vault.get_card_material_sources(&page_id, &card_id))
    }

    pub fn list_material_backlinks_json(&self, request_json: String) -> Result<String, FfiError> {
        let request: ListMaterialBacklinksRequest = parse_json(&request_json)?;
        encode_json(&self.intel.list_material_backlinks(&self.vault, &request)?)
    }

    pub fn attach_card_material_sources(
        &self,
        page_id: String,
        card_id: String,
        ref_ids: Vec<String>,
    ) -> Result<String, FfiError> {
        let sources = self
            .vault
            .attach_card_material_sources(&page_id, &card_id, &ref_ids)?;
        let _ = self.intel.refresh_card_outputs(&self.vault, &page_id);
        encode_json(&sources)
    }

    pub fn rebuild_study_index(&self) -> Result<(), FfiError> {
        self.intel.rebuild_from_vault(&self.vault)?;
        Ok(())
    }
}

#[cfg(test)]
#[path = "workflow_tests.rs"]
mod tests;
