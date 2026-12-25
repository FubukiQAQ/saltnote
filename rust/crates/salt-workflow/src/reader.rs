use crate::{
    bound_file_path, path_string,
    pdf::{check_cancel, stream_pdf_file, MeasuredPage, PdfDocument},
    store::remove_file,
    ExtractionBudget, WorkflowStore, EXTRACTOR_VERSION,
};
use parking_lot::Mutex;
use salt_crdt::{PdfStudyEdit, PdfStudySource, VaultStore};
use salt_types::{
    new_ulid, pdf_excerpt_matches, pdf_paragraph_hash, MaterialItemView, MaterialKind,
    MaterialSourceStatus, MaterialStorageMode, PageGeometry, PdfAnchorInput, PdfErrorCode,
    PdfPageOverlayDto, PdfPageReadResult, PdfPageStatus, PdfSearchHit, PdfSearchProgress,
    PdfSearchResult, ReaderCapabilities, ReaderPrefs, ReaderSession, SaltError, SaltResult,
    StudyCommitReceipt,
};
use std::{
    collections::{HashMap, HashSet, VecDeque},
    fs::{self, File, OpenOptions, TryLockError},
    io,
    path::{Path, PathBuf},
    sync::Arc,
};
use tokio_util::sync::CancellationToken;

const MAX_RESIDENT_DOCUMENTS: usize = 4;
const MAX_READER_STAGES: usize = 16;

pub(crate) struct ReaderFiles {
    root: PathBuf,
    directory: PathBuf,
    owner: Option<File>,
}

impl ReaderFiles {
    pub(crate) fn open(local: &Path) -> SaltResult<Self> {
        let root = local.join("reader_snapshots");
        fs::create_dir_all(&root).map_err(reader_io)?;
        let root = root.canonicalize().map_err(reader_io)?;
        let _registry = lock_registry(&root)?;

        for entry in fs::read_dir(&root).map_err(reader_io)? {
            let entry = entry.map_err(reader_io)?;
            let kind = entry.file_type().map_err(reader_io)?;
            let path = entry.path();
            if kind.is_dir() && entry.file_name().to_string_lossy().starts_with("owner-") {
                // Each live store owns an OS lock. Crash recovery can coexist with another
                // engine or process using the same vault.
                let owner = lock_file(&path.join(".lock")).map_err(reader_io)?;
                match owner.try_lock() {
                    Ok(()) => {
                        drop(owner);
                        clean_owner_directory(&path)?;
                    }
                    Err(TryLockError::WouldBlock) => {}
                    Err(TryLockError::Error(error)) => return Err(reader_io(error)),
                }
            } else if (kind.is_file() || kind.is_symlink())
                && (path.extension().is_some_and(|ext| ext == "pdf")
                    || entry.file_name().to_string_lossy().ends_with(".pdf.tmp"))
            {
                remove_file(&path)?;
            }
        }

        let directory = root.join(format!("owner-{}", new_ulid()));
        #[cfg(unix)]
        let mut builder = fs::DirBuilder::new();
        #[cfg(not(unix))]
        let builder = fs::DirBuilder::new();
        #[cfg(unix)]
        {
            use std::os::unix::fs::DirBuilderExt;
            builder.mode(0o700);
        }
        builder.create(&directory).map_err(reader_io)?;
        let owner = lock_file(&directory.join(".lock")).map_err(reader_io)?;
        owner.lock().map_err(reader_io)?;
        Ok(Self {
            root,
            directory,
            owner: Some(owner),
        })
    }

    fn create_file(&self, suffix: &str) -> SaltResult<(ReaderTemp, File)> {
        let path = self.directory.join(format!("{}.{suffix}", new_ulid()));
        let mut options = OpenOptions::new();
        options.read(true).write(true).create_new(true);
        #[cfg(unix)]
        {
            use std::os::unix::fs::OpenOptionsExt;
            options.mode(0o600);
        }
        let file = options.open(&path).map_err(reader_io)?;
        Ok((ReaderTemp(path), file))
    }
}

impl Drop for ReaderFiles {
    fn drop(&mut self) {
        if let Ok(_registry) = lock_registry(&self.root) {
            drop(self.owner.take());
            let _ = clean_owner_directory(&self.directory);
        }
    }
}

fn lock_file(path: &Path) -> io::Result<File> {
    OpenOptions::new()
        .read(true)
        .write(true)
        .create(true)
        .truncate(false)
        .open(path)
}

fn lock_registry(root: &Path) -> SaltResult<File> {
    let registry = lock_file(&root.join(".lock")).map_err(reader_io)?;
    registry.lock().map_err(reader_io)?;
    Ok(registry)
}

fn clean_owner_directory(path: &Path) -> SaltResult<()> {
    for entry in fs::read_dir(path).map_err(reader_io)? {
        let entry = entry.map_err(reader_io)?;
        remove_file(&entry.path())?;
    }
    fs::remove_dir(path).map_err(reader_io)
}

struct ReaderTemp(PathBuf);

impl Drop for ReaderTemp {
    fn drop(&mut self) {
        let _ = remove_file(&self.0);
    }
}

struct StagedInput {
    material_id: String,
    bound_uri: String,
    file: File,
    path: ReaderTemp,
}

struct ReaderSource {
    path: PathBuf,
    snapshot: Option<ReaderTemp>,
    geometries: Vec<PageGeometry>,
}

struct Session {
    info: ReaderSession,
    study: Arc<PdfStudySource>,
    source: Arc<ReaderSource>,
    closed: CancellationToken,
}

impl Session {
    fn geometry(&self, page_index: u32) -> SaltResult<PageGeometry> {
        self.source
            .geometries
            .get(page_index as usize)
            .copied()
            .ok_or_else(invalid_page)
    }
}

fn load_overlay(
    vault: &VaultStore,
    study: &PdfStudySource,
    page_index: u32,
    session_id: &str,
) -> SaltResult<PdfPageOverlayDto> {
    let material = &study.view.material;
    let mut overlay = vault.get_pdf_page_overlay(
        &material.page_id,
        &material.material_id,
        &study.source_hash,
        page_index,
    )?;
    overlay.session_id = session_id.into();
    Ok(overlay)
}

#[derive(Default)]
struct ReaderState {
    sessions: HashMap<String, Session>,
    documents: VecDeque<(String, PdfDocument)>,
    staged: HashMap<PathBuf, StagedInput>,
}

impl ReaderState {
    fn session(&self, id: &str) -> SaltResult<&Session> {
        self.sessions.get(id).ok_or_else(|| {
            PdfErrorCode::SessionInvalid.error("The PDF reader session is closed or unknown")
        })
    }

    fn retain_active_sources(&mut self) {
        let live: HashSet<_> = self
            .sessions
            .values()
            .map(|s| &s.info.source_hash)
            .collect();
        self.documents.retain(|(hash, _)| live.contains(hash));
    }

    fn remember_document(&mut self, hash: String, doc: PdfDocument) -> &PdfDocument {
        self.documents.retain(|(key, _)| *key != hash);
        self.documents.push_front((hash, doc));
        self.documents.truncate(MAX_RESIDENT_DOCUMENTS);
        &self.documents[0].1
    }

    fn document(
        &mut self,
        session_id: &str,
        cancel: &CancellationToken,
    ) -> SaltResult<&PdfDocument> {
        let session = self.session(session_id)?;
        let hash = &session.info.source_hash;
        if let Some(index) = self.documents.iter().position(|(key, _)| key == hash) {
            let document = self
                .documents
                .remove(index)
                .expect("document index is in range");
            self.documents.push_front(document);
            return Ok(&self.documents[0].1);
        }

        let (actual, bytes) = read_reader_pdf(&session.source.path, cancel)?;
        verify_reader_hash(&actual, Some(hash))?;
        let doc = PdfDocument::open(&bytes, ExtractionBudget::default())?;
        if doc.page_count() != session.info.page_count {
            return Err(PdfErrorCode::PageCountMismatch.error("The PDF page count changed"));
        }
        Ok(self.remember_document(hash.clone(), doc))
    }
}

pub struct ReaderManager {
    store: Arc<WorkflowStore>,
    state: Mutex<ReaderState>,
    source_changes: Mutex<()>,
    open_lock: Mutex<()>,
    cache_capacity: Option<u64>,
    shutdown: CancellationToken,
}

impl ReaderManager {
    pub fn new(store: Arc<WorkflowStore>) -> Self {
        Self {
            store,
            state: Mutex::new(ReaderState::default()),
            source_changes: Mutex::new(()),
            open_lock: Mutex::new(()),
            cache_capacity: None,
            shutdown: CancellationToken::new(),
        }
    }

    pub fn with_cache_capacity(mut self, bytes: u64) -> Self {
        self.cache_capacity = Some(bytes);
        self
    }

    /// Reserves a one-use file for a platform reader of this material's bound Android URI.
    pub fn prepare_staged_input(
        &self,
        vault: &VaultStore,
        material_id: &str,
        bound_uri: &str,
    ) -> SaltResult<String> {
        let _changes = self.source_changes.lock();
        check_cancel(&self.shutdown)?;
        let view = find_pdf(vault, material_id)?;
        if view.material.storage_mode != MaterialStorageMode::LocalLink
            || !bound_uri.starts_with("content://")
            || view.local_uri_or_path.as_deref() != Some(bound_uri)
        {
            return Err(staged_permission_error());
        }
        let mut state = self.state.lock();
        if state.staged.len() >= MAX_READER_STAGES {
            return Err(PdfErrorCode::InputLimitExceeded.error("Too many pending reader inputs"));
        }
        let (path, file) = self.store.reader_files.create_file("stage")?;
        let render_path = path_string(&path.0)?;
        state.staged.insert(
            path.0.clone(),
            StagedInput {
                material_id: material_id.into(),
                bound_uri: bound_uri.into(),
                file,
                path,
            },
        );
        Ok(render_path)
    }

    pub fn discard_staged_input(&self, staged_path: &str) {
        self.state.lock().staged.remove(Path::new(staged_path));
    }

    pub fn open_reader_session(
        &self,
        vault: &VaultStore,
        material_id: &str,
        expected_hash: Option<&str>,
        staged_path: Option<&str>,
    ) -> SaltResult<ReaderSession> {
        // Session validation and lazy document loads have separate bounds. One open may
        // inspect a PDF while one cache miss loads or extracts text from a document.
        let _opening = self.open_lock.lock();
        check_cancel(&self.shutdown)?;
        let view = find_pdf(vault, material_id)?;
        let local_binding = if view.material.storage_mode == MaterialStorageMode::LocalLink {
            let binding = vault
                .get_local_material_binding(material_id)?
                .filter(|binding| {
                    Some(&binding.local_uri_or_path) == view.local_uri_or_path.as_ref()
                })
                .ok_or_else(missing_source)?;
            Some(binding)
        } else {
            None
        };
        let (hash, input) = self.capture_source(vault, &view, staged_path)?;
        verify_reader_hash(&hash, expected_hash)?;

        let (source, doc) = match input {
            ReaderInput::Snapshot(snapshot) => match self.shared_snapshot(&hash) {
                Some(source) => (source, None),
                None => {
                    let (actual, bytes) = read_reader_pdf(&snapshot.0, &self.shutdown)?;
                    verify_reader_hash(&actual, Some(&hash))?;
                    inspect_source(snapshot.0.clone(), Some(snapshot), &bytes)?
                }
            },
            ReaderInput::VaultAsset { path, bytes } => inspect_source(path, None, &bytes)?,
        };

        // Material writes can proceed during PDF I/O. Recheck the binding under the same
        // lock used by explicit rebind/convert before publishing a session.
        let _changes = self.source_changes.lock();
        check_cancel(&self.shutdown)?;
        let current = find_pdf(vault, material_id)?;
        if current.material.storage_mode != view.material.storage_mode
            || current.material.page_id != view.material.page_id
            || current.material.asset_hash != view.material.asset_hash
            || current.material.asset_rel_path != view.material.asset_rel_path
            || current.local_uri_or_path != view.local_uri_or_path
            || local_binding.is_some()
                && vault.get_local_material_binding(material_id)? != local_binding
        {
            return Err(
                PdfErrorCode::SourceVersionChanged.error("The PDF binding changed during open")
            );
        }
        let mut state = self.state.lock();
        let info = ReaderSession {
            session_id: new_ulid(),
            owner_page_id: view.material.page_id.clone(),
            material_id: material_id.into(),
            source_hash: hash.clone(),
            page_count: source.geometries.len() as u32,
            render_path: path_string(&source.path)?,
            capabilities: ReaderCapabilities {
                can_render: true,
                can_read_text: true,
                can_search_text: true,
            },
            source_status: MaterialSourceStatus::Ready,
            expected_hash_mismatch: false,
        };
        if let Some(doc) = doc {
            state.remember_document(hash, doc);
        }
        state.sessions.insert(
            info.session_id.clone(),
            Session {
                info: info.clone(),
                study: Arc::new(PdfStudySource {
                    view,
                    source_hash: info.source_hash.clone(),
                    page_count: info.page_count,
                    local_binding,
                }),
                source,
                closed: CancellationToken::new(),
            },
        );
        Ok(info)
    }

    fn capture_source(
        &self,
        vault: &VaultStore,
        view: &MaterialItemView,
        staged_path: Option<&str>,
    ) -> SaltResult<(String, ReaderInput)> {
        if view.material.storage_mode == MaterialStorageMode::VaultAsset {
            if staged_path.is_some() {
                return Err(staged_permission_error());
            }
            let path = vault.asset_abs_path_checked(
                view.material
                    .asset_rel_path
                    .as_deref()
                    .ok_or_else(asset_pending)?,
            )?;
            let (hash, bytes) =
                read_reader_pdf(&path, &self.shutdown).map_err(|error| match error {
                    SaltError::PdfExtraction {
                        code: PdfErrorCode::FileMissing,
                        ..
                    } => asset_pending(),
                    other => other,
                })?;
            let asset_hash =
                view.material.asset_hash.as_deref().ok_or_else(|| {
                    PdfErrorCode::Corrupted.error("The vault PDF has no asset hash")
                })?;
            verify_reader_hash(&hash, Some(asset_hash))?;
            return Ok((hash, ReaderInput::VaultAsset { path, bytes }));
        }

        let binding = view
            .local_uri_or_path
            .as_deref()
            .ok_or_else(missing_source)?;
        let (file, stage) =
            self.open_local_input(&view.material.material_id, binding, staged_path)?;
        let (snapshot, mut target) = self.store.reader_files.create_file("pdf")?;
        let hash = stream_pdf_file(file, &mut target, &self.shutdown, reader_io)
            .map_err(reader_size_error)?;
        drop(stage);
        let mut permissions = target.metadata().map_err(reader_io)?.permissions();
        #[cfg(unix)]
        {
            use std::os::unix::fs::PermissionsExt;
            permissions.set_mode(0o400);
        }
        #[cfg(not(unix))]
        permissions.set_readonly(true);
        target.set_permissions(permissions).map_err(reader_io)?;
        drop(target);
        Ok((hash, ReaderInput::Snapshot(snapshot)))
    }

    fn open_local_input(
        &self,
        material_id: &str,
        binding: &str,
        staged_path: Option<&str>,
    ) -> SaltResult<(File, Option<ReaderTemp>)> {
        if !binding.starts_with("content://") {
            if staged_path.is_some() {
                return Err(staged_permission_error());
            }
            return Ok((open_reader_file(&bound_file_path(binding)?)?, None));
        }

        let path = Path::new(staged_path.ok_or_else(missing_source)?);
        let mut state = self.state.lock();
        if !state
            .staged
            .get(path)
            .is_some_and(|entry| entry.material_id == material_id && entry.bound_uri == binding)
        {
            return Err(staged_permission_error());
        }
        let input = state.staged.remove(path).expect("staged input was checked");
        Ok((input.file, Some(input.path)))
    }

    fn shared_snapshot(&self, hash: &str) -> Option<Arc<ReaderSource>> {
        self.state
            .lock()
            .sessions
            .values()
            .find(|session| session.info.source_hash == hash && session.source.snapshot.is_some())
            .map(|session| Arc::clone(&session.source))
    }

    pub fn close_reader_session(&self, session_id: &str) {
        let mut state = self.state.lock();
        if let Some(session) = state.sessions.remove(session_id) {
            session.closed.cancel();
            drop(session);
            state.retain_active_sources();
        }
    }

    pub fn close_sessions_for_material(&self, material_id: &str) {
        let mut state = self.state.lock();
        state.sessions.retain(|_, session| {
            if session.info.material_id == material_id {
                session.closed.cancel();
                return false;
            }
            true
        });
        state
            .staged
            .retain(|_, entry| entry.material_id != material_id);
        state.retain_active_sources();
    }

    pub fn close_all_sessions(&self) {
        let mut state = self.state.lock();
        for session in state.sessions.values() {
            session.closed.cancel();
        }
        *state = ReaderState::default();
    }

    pub fn shutdown(&self) {
        self.shutdown.cancel();
        let _changes = self.source_changes.lock();
        self.close_all_sessions();
    }

    pub fn update_material_source<T>(
        &self,
        material_id: &str,
        update: impl FnOnce() -> SaltResult<T>,
    ) -> SaltResult<T> {
        let _changes = self.source_changes.lock();
        let result = update()?;
        self.close_sessions_for_material(material_id);
        Ok(result)
    }

    pub fn read_pdf_page(
        &self,
        vault: &VaultStore,
        session_id: &str,
        page_index: u32,
    ) -> SaltResult<PdfPageReadResult> {
        let (page, geometry, study) = {
            let mut state = self.state.lock();
            let session = state.session(session_id)?;
            let geometry = session.geometry(page_index)?;
            let study = Arc::clone(&session.study);
            let page = self.load_page(
                &mut state,
                session_id,
                page_index,
                ExtractionBudget::default(),
                &self.shutdown,
            )?;
            (page, geometry, study)
        };
        self.store.trim_page_cache(None, self.cache_capacity)?;
        let material = &study.view.material;
        let (highlight_count, annotation_count, ink_stroke_count) = vault
            .get_pdf_page_mark_counts(
                &material.page_id,
                &material.material_id,
                &study.source_hash,
                page_index,
            )?;
        let paragraph_hashes = page
            .page
            .paragraphs
            .iter()
            .map(|paragraph| {
                (
                    paragraph.paragraph_id.clone(),
                    pdf_paragraph_hash(&paragraph.text),
                )
            })
            .collect();
        Ok(PdfPageReadResult {
            session_id: session_id.into(),
            page_index,
            page_text: page.page,
            geometry,
            highlight_count,
            annotation_count,
            ink_stroke_count,
            extractor_version: EXTRACTOR_VERSION,
            paragraph_hashes,
        })
    }

    pub fn get_pdf_page_overlay(
        &self,
        vault: &VaultStore,
        session_id: &str,
        page_index: u32,
    ) -> SaltResult<PdfPageOverlayDto> {
        let (study, geometry) = {
            let state = self.state.lock();
            let session = state.session(session_id)?;
            (Arc::clone(&session.study), session.geometry(page_index)?)
        };
        let mut overlay = load_overlay(vault, &study, page_index, session_id)?;
        overlay.geometry = Some(geometry);
        Ok(overlay)
    }

    pub fn commit_pdf_study(
        &self,
        vault: &VaultStore,
        session_id: &str,
        page_index: Option<u32>,
        operation_id: &str,
        edit: PdfStudyEdit,
        recheck_staged_path: Option<&str>,
    ) -> SaltResult<StudyCommitReceipt> {
        salt_types::validate_study_id(operation_id)?;
        let (study, geometry) = {
            let state = self.state.lock();
            let session = state.session(session_id)?;
            (
                Arc::clone(&session.study),
                page_index.map(|page| session.geometry(page)).transpose()?,
            )
        };
        edit.validate(geometry)?;
        let requires_live_source =
            matches!(edit, PdfStudyEdit::Citation(_) | PdfStudyEdit::Excerpt(_));
        if requires_live_source {
            if let Some(receipt) =
                vault.find_pdf_study_receipt(&study, operation_id, page_index, &edit)?
            {
                if let Some(path) = recheck_staged_path {
                    let mut state = self.state.lock();
                    let staged = Path::new(path);
                    if state.staged.get(staged).is_some_and(|input| {
                        input.material_id == study.view.material.material_id
                            && Some(&input.bound_uri) == study.view.local_uri_or_path.as_ref()
                    }) {
                        state.staged.remove(staged);
                    }
                }
                return Ok(receipt);
            }
        }
        if let Some(anchor) = edit.anchor() {
            self.verify_study_anchor(session_id, anchor)?;
        }
        if requires_live_source {
            self.recheck_live_source(&study, recheck_staged_path)?;
        }
        // Serialize the short final commit with rebind/convert. The Vault revalidates
        // ownership, privacy and binding under its page write lock before editing.
        let _changes = self.source_changes.lock();
        check_cancel(&self.shutdown)?;
        let _state = self.state.lock();
        _state.session(session_id)?;
        vault.commit_pdf_study(&study, operation_id, page_index, geometry, edit)
    }

    fn verify_study_anchor(&self, session_id: &str, anchor: &PdfAnchorInput) -> SaltResult<()> {
        let Some(page_index) = anchor.page_index() else {
            return Ok(());
        };
        let mut state = self.state.lock();
        let current_geometry = state.session(session_id)?.geometry(page_index)?;
        match anchor {
            PdfAnchorInput::Paragraph {
                paragraph_id,
                excerpt,
                extractor_version,
                paragraph_hash,
                ..
            } => {
                let page = self.load_page(
                    &mut state,
                    session_id,
                    page_index,
                    ExtractionBudget::default(),
                    &self.shutdown,
                )?;
                let matches = page
                    .page
                    .paragraphs
                    .iter()
                    .filter(|paragraph| {
                        paragraph.paragraph_id == *paragraph_id
                            && pdf_excerpt_matches(&paragraph.text, excerpt)
                            && pdf_paragraph_hash(&paragraph.text) == *paragraph_hash
                    })
                    .count();
                if *extractor_version != EXTRACTOR_VERSION || matches != 1 {
                    return Err(SaltError::InvalidInput(
                        "Paragraph does not match the reader source".into(),
                    ));
                }
            }
            PdfAnchorInput::Region { geometry, .. }
                if !current_geometry.is_compatible(*geometry) =>
            {
                return Err(SaltError::InvalidInput(
                    "Region geometry does not match the reader page".into(),
                ));
            }
            _ => {}
        }
        Ok(())
    }

    fn recheck_live_source(
        &self,
        study: &PdfStudySource,
        staged_path: Option<&str>,
    ) -> SaltResult<()> {
        if study.view.material.storage_mode == MaterialStorageMode::VaultAsset {
            return if staged_path.is_none() {
                Ok(())
            } else {
                Err(staged_permission_error())
            };
        }
        let binding = study
            .view
            .local_uri_or_path
            .as_deref()
            .ok_or_else(missing_source)?;
        let (file, _stage) = if binding.starts_with("content://") {
            self.open_local_input(&study.view.material.material_id, binding, staged_path)?
        } else {
            if staged_path.is_some() {
                return Err(staged_permission_error());
            }
            let path = bound_file_path(binding)?
                .canonicalize()
                .map_err(reader_io)?;
            if path.starts_with(&self.store.reader_files.root) {
                return Err(staged_permission_error());
            }
            (open_reader_file(&path)?, None)
        };
        let hash = stream_pdf_file(file, &mut io::sink(), &self.shutdown, reader_io)
            .map_err(reader_size_error)?;
        verify_reader_hash(&hash, Some(&study.source_hash))
    }

    pub fn session_info(&self, session_id: &str) -> SaltResult<(ReaderSession, bool)> {
        let state = self.state.lock();
        let session = state.session(session_id)?;
        Ok((session.info.clone(), session.study.view.page_is_private))
    }

    /// Verifies that the underlying PDF source matches the recall's recorded `(material_id, source_hash)`
    /// before committing new Vault artifacts. Returns the verified local binding URI/path if `LocalLink`.
    pub fn verify_recall_commit_source(
        &self,
        vault: &VaultStore,
        session_id: Option<&str>,
        material_id: &str,
        source_hash: &str,
        recheck_staged_path: Option<&str>,
    ) -> SaltResult<Option<String>> {
        if let Some(sid) = session_id {
            let study = {
                let state = self.state.lock();
                let session = state.session(sid)?;
                if session.info.material_id != material_id || session.info.source_hash != source_hash
                {
                    return Err(PdfErrorCode::SourceVersionChanged.error(
                        "Reader session does not match this recall's material version",
                    ));
                }
                Arc::clone(&session.study)
            };
            self.recheck_live_source(&study, recheck_staged_path)?;
            return Ok(if study.view.material.storage_mode == MaterialStorageMode::LocalLink {
                study.view.local_uri_or_path.clone()
            } else {
                None
            });
        }

        // Offline/Materials commit without an open reader session: validate live source directly.
        let view = find_pdf(vault, material_id)?;
        match view.material.storage_mode {
            MaterialStorageMode::VaultAsset => {
                if recheck_staged_path.is_some() {
                    return Err(staged_permission_error());
                }
                let expected = view
                    .material
                    .asset_hash
                    .as_deref()
                    .ok_or_else(missing_source)?;
                verify_reader_hash(expected, Some(source_hash))?;
                let rel = view
                    .material
                    .asset_rel_path
                    .as_deref()
                    .ok_or_else(missing_source)?;
                let abs = vault.asset_abs_path_checked(rel)?;
                if !abs.is_file() {
                    return Err(missing_source());
                }
                Ok(None)
            }
            MaterialStorageMode::LocalLink => {
                let binding = view
                    .local_uri_or_path
                    .as_deref()
                    .ok_or_else(missing_source)?;
                let study = PdfStudySource {
                    view: view.clone(),
                    source_hash: source_hash.to_owned(),
                    page_count: 0,
                    local_binding: vault.get_local_material_binding(material_id)?,
                };
                self.recheck_live_source(&study, recheck_staged_path)?;
                Ok(Some(binding.to_owned()))
            }
        }
    }

    fn load_page(
        &self,
        state: &mut ReaderState,
        session_id: &str,
        page_index: u32,
        budget: ExtractionBudget,
        cancel: &CancellationToken,
    ) -> SaltResult<MeasuredPage> {
        check_cancel(cancel)?;
        let session = &state.session(session_id)?.info;
        if let Some(page) =
            self.store
                .cached_page(&session.material_id, &session.source_hash, page_index)?
        {
            return Ok(page);
        }
        let page = state
            .document(session_id, cancel)?
            .extract(page_index, budget, cancel)?;
        let session = &state.session(session_id)?.info;
        self.store
            .cache_page(&session.material_id, &session.source_hash, &page)?;
        Ok(page)
    }

    /// A continuation must pass the same current page and the returned physical page cursor.
    pub fn search_pdf_text(
        &self,
        session_id: &str,
        query: &str,
        current_page_index: Option<u32>,
        start_page_index: Option<u32>,
        cancel: &CancellationToken,
        progress: impl FnMut(PdfSearchProgress),
    ) -> SaltResult<PdfSearchResult> {
        let search = SearchBatch {
            session_id,
            query,
            current_page_index,
            start_page_index,
            budget: ExtractionBudget::default(),
            cancel,
        };
        self.run_search(search, progress)
    }

    fn run_search(
        &self,
        search: SearchBatch<'_>,
        mut progress: impl FnMut(PdfSearchProgress),
    ) -> SaltResult<PdfSearchResult> {
        let (page_count, closed) = {
            let state = self.state.lock();
            let session = state.session(search.session_id)?;
            (session.info.page_count, session.closed.clone())
        };
        let trimmed_query = search.query.trim();
        if trimmed_query.is_empty() {
            return Err(SaltError::InvalidInput("PDF search query is empty".into()));
        }
        if trimmed_query.chars().take(257).count() > 256 {
            return Err(
                PdfErrorCode::InputLimitExceeded.error("PDF search query exceeds 256 characters")
            );
        }
        if [search.current_page_index, search.start_page_index]
            .into_iter()
            .flatten()
            .any(|index| index >= page_count)
        {
            return Err(invalid_page());
        }

        let prioritized = search
            .current_page_index
            .filter(|_| search.start_page_index.is_none());
        let physical = (search.start_page_index.unwrap_or(0)..page_count)
            .filter(|page| Some(*page) != search.current_page_index);
        let mut pages = prioritized.into_iter().chain(physical).peekable();
        let query: String = trimmed_query.chars().flat_map(char::to_lowercase).collect();
        let mut remaining = search.budget;
        let mut result = PdfSearchResult {
            session_id: search.session_id.into(),
            hits: Vec::new(),
            pages_searched: 0,
            unextractable_pages: Vec::new(),
            skipped_budget_pages: Vec::new(),
            next_page_index: None,
        };
        let check_cancellation = || {
            check_cancel(search.cancel)?;
            check_cancel(&closed)
        };

        let scanned = (|| {
            check_cancellation()?;
            while let Some(page_index) = pages.peek().copied() {
                if result.pages_searched as usize == search.budget.max_pages {
                    break;
                }
                let page = {
                    let mut state = self.state.lock();
                    check_cancellation()?;
                    self.load_page(
                        &mut state,
                        search.session_id,
                        page_index,
                        remaining,
                        search.cancel,
                    )
                }
                .and_then(|page| {
                    page.charge(&mut remaining)?;
                    Ok(page.page)
                });
                let skipped = match page {
                    Ok(page) => {
                        if page.status == PdfPageStatus::Available {
                            for paragraph in page.paragraphs {
                                check_cancellation()?;
                                if let Some(hit) = search_hit(page_index, paragraph, &query) {
                                    result.hits.push(hit);
                                }
                            }
                        } else {
                            result.unextractable_pages.push(page_index);
                        }
                        false
                    }
                    Err(SaltError::PdfExtraction {
                        code: PdfErrorCode::BudgetExceeded,
                        ..
                    }) => {
                        if remaining != search.budget {
                            // Retry with a fresh batch before classifying this page as over budget.
                            break;
                        }
                        result.skipped_budget_pages.push(page_index);
                        true
                    }
                    Err(error) => return Err(error),
                };
                pages.next();
                result.pages_searched += 1;
                progress(PdfSearchProgress {
                    page_index,
                    pages_searched: result.pages_searched,
                    page_count,
                    hit_count: result.hits.len(),
                    unextractable_page_count: result.unextractable_pages.len(),
                    skipped_budget_page_count: result.skipped_budget_pages.len(),
                });
                check_cancellation()?;
                if skipped {
                    // A failed decode may have consumed the entire decompression allowance.
                    break;
                }
            }
            result.next_page_index = pages.peek().copied();
            Ok(result)
        })();
        let trimmed = self.store.trim_page_cache(None, self.cache_capacity);
        let result = scanned?;
        trimmed?;
        Ok(result)
    }

    pub fn get_reader_prefs(&self, session_id: &str) -> SaltResult<ReaderPrefs> {
        let state = self.state.lock();
        let session = &state.session(session_id)?.info;
        self.store
            .reader_prefs_for_source(&session.material_id, &session.source_hash)?
            .unwrap_or_default()
            .validated(session.page_count)
    }

    pub fn save_reader_prefs(
        &self,
        session_id: &str,
        prefs: ReaderPrefs,
    ) -> SaltResult<ReaderPrefs> {
        let state = self.state.lock();
        let session = &state.session(session_id)?.info;
        let prefs = prefs.validated(session.page_count)?;
        self.store.save_reader_prefs_for_source(
            &session.material_id,
            &session.source_hash,
            &prefs,
        )?;
        Ok(prefs)
    }
}

impl Drop for ReaderManager {
    fn drop(&mut self) {
        self.close_all_sessions();
    }
}

enum ReaderInput {
    VaultAsset { path: PathBuf, bytes: Vec<u8> },
    Snapshot(ReaderTemp),
}

fn inspect_source(
    path: PathBuf,
    snapshot: Option<ReaderTemp>,
    bytes: &[u8],
) -> SaltResult<(Arc<ReaderSource>, Option<PdfDocument>)> {
    let doc = PdfDocument::open(bytes, ExtractionBudget::default())?;
    let geometries = doc.reader_geometries()?;
    Ok((
        Arc::new(ReaderSource {
            path,
            snapshot,
            geometries,
        }),
        Some(doc),
    ))
}

struct SearchBatch<'a> {
    session_id: &'a str,
    query: &'a str,
    current_page_index: Option<u32>,
    start_page_index: Option<u32>,
    budget: ExtractionBudget,
    cancel: &'a CancellationToken,
}

fn search_hit(
    page_index: u32,
    paragraph: salt_types::PdfParagraph,
    query: &str,
) -> Option<PdfSearchHit> {
    let folded: String = paragraph
        .text
        .chars()
        .flat_map(char::to_lowercase)
        .collect();
    let offset = folded.find(query)?;
    let mut bytes = 0;
    let start = paragraph
        .text
        .chars()
        .take_while(|ch| {
            bytes += ch.to_lowercase().map(char::len_utf8).sum::<usize>();
            bytes <= offset
        })
        .count();
    let excerpt = paragraph
        .text
        .chars()
        .skip(start.saturating_sub(30))
        .take(120)
        .collect();
    Some(PdfSearchHit {
        page_index,
        paragraph_id: paragraph.paragraph_id,
        char_offset: paragraph.char_start + start as u32,
        excerpt,
    })
}

fn find_pdf(vault: &VaultStore, material_id: &str) -> SaltResult<MaterialItemView> {
    let view = vault
        .find_material_view(material_id)?
        .ok_or_else(|| SaltError::InvalidInput("PDF material was not found".into()))?;
    if view.material.kind != MaterialKind::Pdf {
        return Err(SaltError::InvalidInput(
            "The reader requires a PDF material".into(),
        ));
    }
    Ok(view)
}

fn invalid_page() -> SaltError {
    SaltError::InvalidInput("PDF page index is outside the document".into())
}

fn missing_source() -> SaltError {
    PdfErrorCode::FileMissing.error("The PDF file is missing on this device")
}

fn asset_pending() -> SaltError {
    PdfErrorCode::VaultAssetPending.error("The vault PDF is waiting to be downloaded")
}

fn staged_permission_error() -> SaltError {
    PdfErrorCode::PermissionDenied.error("The staged PDF input does not match the material binding")
}

fn reader_io(error: io::Error) -> SaltError {
    match error.kind() {
        io::ErrorKind::NotFound => missing_source(),
        io::ErrorKind::PermissionDenied => {
            PdfErrorCode::PermissionDenied.error("Permission to access the PDF was denied")
        }
        _ => SaltError::Io(format!(
            "PDF reader file operation failed ({})",
            error.kind()
        )),
    }
}

fn reader_size_error(error: SaltError) -> SaltError {
    if matches!(
        error,
        SaltError::PdfExtraction {
            code: PdfErrorCode::BudgetExceeded,
            ..
        }
    ) {
        PdfErrorCode::InputLimitExceeded.error("The PDF file exceeds 100 MiB")
    } else {
        error
    }
}

fn open_reader_file(path: &Path) -> SaltResult<File> {
    if !fs::metadata(path).map_err(reader_io)?.is_file() {
        return Err(missing_source());
    }
    File::open(path).map_err(reader_io)
}

fn read_reader_pdf(path: &Path, cancel: &CancellationToken) -> SaltResult<(String, Vec<u8>)> {
    let mut bytes = Vec::new();
    let hash = stream_pdf_file(open_reader_file(path)?, &mut bytes, cancel, reader_io)
        .map_err(reader_size_error)?;
    Ok((hash, bytes))
}

fn verify_reader_hash(actual: &str, expected: Option<&str>) -> SaltResult<()> {
    if expected.is_some_and(|hash| hash != actual) {
        return Err(PdfErrorCode::SourceVersionChanged
            .error("The PDF does not match the requested source version"));
    }
    Ok(())
}

#[cfg(test)]
#[path = "reader_tests.rs"]
mod tests;
