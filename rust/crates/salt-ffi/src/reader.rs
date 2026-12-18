use super::{to_ffi_json, FfiError, SaltEngine};
use parking_lot::Mutex;
use salt_crdt::PdfStudyEdit;
use salt_types::{
    parse_material_links, CreateMaterialCitationRequest, PdfErrorCode, ReaderPrefs, SaltError,
    StudyCommitResult,
};
use std::collections::HashMap;
use tokio_util::sync::CancellationToken;

#[uniffi::export(callback_interface)]
pub trait StudyProgressListener: Send + Sync {
    fn on_search_progress(&self, request_id: String, progress_json: String);
}

#[derive(Default)]
pub(super) struct StudyTasks {
    active: Mutex<HashMap<String, CancellationToken>>,
    shutdown: CancellationToken,
}

impl StudyTasks {
    pub(super) fn start(&self, id: String) -> Result<StudyTask<'_>, FfiError> {
        if id.trim().is_empty() || id.len() > 256 {
            return Err(FfiError::InvalidInput {
                detail: "Invalid study request ID".into(),
            });
        }
        let mut active = self.active.lock();
        if active.contains_key(&id) {
            return Err(FfiError::Conflict {
                detail: "The study request is already active".into(),
            });
        }
        let cancel = self.shutdown.child_token();
        if cancel.is_cancelled() {
            return Err(FfiError::Cancelled);
        }
        active.insert(id.clone(), cancel.clone());
        Ok(StudyTask {
            tasks: self,
            id,
            cancel,
        })
    }

    pub(super) fn cancel_all(&self) {
        self.shutdown.cancel();
    }
}

pub(super) struct StudyTask<'a> {
    tasks: &'a StudyTasks,
    id: String,
    pub(super) cancel: CancellationToken,
}

impl Drop for StudyTask<'_> {
    fn drop(&mut self) {
        self.tasks.active.lock().remove(&self.id);
    }
}

#[uniffi::export]
impl SaltEngine {
    pub fn open_pdf_reader_json(
        &self,
        material_id: String,
        expected_hash: Option<String>,
        staged_path: Option<String>,
    ) -> Result<String, FfiError> {
        to_ffi_json(&self.readers.open_reader_session(
            &self.vault,
            &material_id,
            expected_hash.as_deref(),
            staged_path.as_deref(),
        )?)
    }

    pub fn close_pdf_reader(&self, session_id: String) -> Result<(), FfiError> {
        self.readers.close_reader_session(&session_id);
        Ok(())
    }

    pub fn shutdown_pdf_readers(&self) {
        self.study_tasks.cancel_all();
        self.readers.shutdown();
    }

    pub fn prepare_pdf_reader_stage(
        &self,
        material_id: String,
        bound_uri: String,
    ) -> Result<String, FfiError> {
        Ok(self
            .readers
            .prepare_staged_input(&self.vault, &material_id, &bound_uri)?)
    }

    pub fn discard_pdf_reader_stage(&self, staged_path: String) -> Result<(), FfiError> {
        self.readers.discard_staged_input(&staged_path);
        Ok(())
    }

    pub fn read_pdf_page_json(
        &self,
        session_id: String,
        page_index: u32,
    ) -> Result<String, FfiError> {
        to_ffi_json(
            &self
                .readers
                .read_pdf_page(&self.vault, &session_id, page_index)?,
        )
    }

    pub fn get_pdf_page_overlay_json(
        &self,
        session_id: String,
        page_index: u32,
    ) -> Result<String, FfiError> {
        to_ffi_json(
            &self
                .readers
                .get_pdf_page_overlay(&self.vault, &session_id, page_index)?,
        )
    }

    pub fn apply_pdf_annotation_json(
        &self,
        session_id: String,
        page_index: u32,
        operation_id: String,
        request_json: String,
    ) -> Result<String, FfiError> {
        let edit = PdfStudyEdit::Annotation(parse_study_json(&request_json, 256 * 1024)?);
        let receipt = self.readers.commit_pdf_study(
            &self.vault,
            &session_id,
            Some(page_index),
            &operation_id,
            edit,
            None,
        )?;
        let _ = self.intel.refresh_material_study(&self.vault, &receipt.page_id);
        to_ffi_json(&receipt)
    }

    pub fn append_pdf_ink_json(
        &self,
        session_id: String,
        page_index: u32,
        operation_id: String,
        strokes_json: String,
    ) -> Result<String, FfiError> {
        let edit = PdfStudyEdit::AppendInk(parse_study_json(&strokes_json, 32 * 1024 * 1024)?);
        let receipt = self.readers.commit_pdf_study(
            &self.vault,
            &session_id,
            Some(page_index),
            &operation_id,
            edit,
            None,
        )?;
        let _ = self.intel.refresh_material_study(&self.vault, &receipt.page_id);
        to_ffi_json(&receipt)
    }

    pub fn erase_pdf_ink_json(
        &self,
        session_id: String,
        page_index: u32,
        operation_id: String,
        request_json: String,
    ) -> Result<String, FfiError> {
        let edit = PdfStudyEdit::EraseInk(parse_study_json(&request_json, 32 * 1024)?);
        let receipt = self.readers.commit_pdf_study(
            &self.vault,
            &session_id,
            Some(page_index),
            &operation_id,
            edit,
            None,
        )?;
        let _ = self.intel.refresh_material_study(&self.vault, &receipt.page_id);
        to_ffi_json(&receipt)
    }

    pub fn create_material_citation_json(
        &self,
        session_id: String,
        operation_id: String,
        request_json: String,
        recheck_staged_path: Option<String>,
    ) -> Result<String, FfiError> {
        let request: CreateMaterialCitationRequest = parse_study_json(&request_json, 32 * 1024)?;
        let label = request.custom_label.clone();
        let receipt = self.readers.commit_pdf_study(
            &self.vault,
            &session_id,
            None,
            &operation_id,
            PdfStudyEdit::Citation(request),
            recheck_staged_path.as_deref(),
        )?;
        let _ = self.intel.refresh_material_study(&self.vault, &receipt.page_id);
        to_ffi_json(
            &self
                .vault
                .get_pdf_study_citation(&receipt, label.as_deref())?,
        )
    }

    pub fn commit_material_excerpt_json(
        &self,
        session_id: String,
        operation_id: String,
        request_json: String,
        recheck_staged_path: Option<String>,
    ) -> Result<String, FfiError> {
        let edit = PdfStudyEdit::Excerpt(parse_study_json(&request_json, 2 * 1024 * 1024)?);
        let receipt = self.readers.commit_pdf_study(
            &self.vault,
            &session_id,
            None,
            &operation_id,
            edit,
            recheck_staged_path.as_deref(),
        )?;
        let index_refresh_error = self
            .intel
            .refresh_workflow_outputs(&self.vault, &receipt.page_id)
            .err()
            .map(|_| "Study index refresh failed".into());
        to_ffi_json(&StudyCommitResult {
            receipt,
            index_refresh_pending: index_refresh_error.is_some(),
            index_refresh_error,
        })
    }

    pub fn get_material_linked_counts_json(&self, material_id: String) -> Result<String, FfiError> {
        salt_types::validate_study_id(&material_id)?;
        to_ffi_json(&self.vault.count_material_links_on_vault(&material_id))
    }

    pub fn search_pdf_text_json(
        &self,
        session_id: String,
        request_id: String,
        query: String,
        current_page_index: Option<u32>,
        start_page_index: Option<u32>,
        listener: Box<dyn StudyProgressListener>,
    ) -> Result<String, FfiError> {
        let task = self.study_tasks.start(request_id)?;
        let result = self.readers.search_pdf_text(
            &session_id,
            &query,
            current_page_index,
            start_page_index,
            &task.cancel,
            |progress| {
                if !task.cancel.is_cancelled() {
                    if let Ok(json) = serde_json::to_string(&progress) {
                        listener.on_search_progress(task.id.clone(), json);
                    }
                }
            },
        )?;
        to_ffi_json(&result)
    }

    pub fn cancel_study_task(&self, request_id: String) -> Result<(), FfiError> {
        if let Some(cancel) = self.study_tasks.active.lock().get(&request_id) {
            cancel.cancel();
        }
        Ok(())
    }

    pub fn get_reader_prefs_json(&self, session_id: String) -> Result<String, FfiError> {
        to_ffi_json(&self.readers.get_reader_prefs(&session_id)?)
    }

    pub fn save_reader_prefs_json(
        &self,
        session_id: String,
        prefs_json: String,
    ) -> Result<String, FfiError> {
        if prefs_json.len() > 256 * 1024 {
            return Err(PdfErrorCode::InputLimitExceeded
                .error("Reader preferences exceed 256 KiB")
                .into());
        }
        let prefs: ReaderPrefs = serde_json::from_str(&prefs_json)
            .map_err(|error| SaltError::InvalidInput(error.to_string()))?;
        to_ffi_json(&self.readers.save_reader_prefs(&session_id, prefs)?)
    }

    pub fn parse_material_links_json(&self, markdown: String) -> Result<String, FfiError> {
        to_ffi_json(&parse_material_links(&markdown))
    }

    pub fn get_material_atlas_json(&self, request_json: String) -> Result<String, FfiError> {
        let req: salt_types::MaterialAtlasRequest = parse_study_json(&request_json, 256 * 1024)?;
        to_ffi_json(&self.intel.get_material_atlas(&self.vault, &req)?)
    }

    pub fn get_material_atlas_page_detail_json(
        &self,
        material_id: String,
        source_hash: String,
        page_index: u32,
        as_of_utc_ms: Option<i64>,
        include_private: bool,
    ) -> Result<String, FfiError> {
        to_ffi_json(&self.intel.get_material_atlas_page_detail(
            &self.vault,
            &material_id,
            &source_hash,
            page_index,
            as_of_utc_ms,
            include_private,
        )?)
    }
}

pub(super) fn parse_study_json<T: serde::de::DeserializeOwned>(
    json: &str,
    limit: usize,
) -> Result<T, FfiError> {
    if json.len() > limit {
        return Err(PdfErrorCode::InputLimitExceeded
            .error("PDF study request is too large")
            .into());
    }
    serde_json::from_str(json)
        .map_err(|_| SaltError::InvalidInput("Invalid PDF study request".into()).into())
}
