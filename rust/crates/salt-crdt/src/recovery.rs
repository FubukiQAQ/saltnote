//! Offline inspection and durable recovery primitives.
use super::*;
use parking_lot::{RwLockReadGuard, RwLockWriteGuard};
use salt_types::*;
use std::collections::BTreeSet;
use std::io::{Seek, SeekFrom};

fn io_error(e: impl std::fmt::Display) -> SaltError {
    SaltError::Io(e.to_string())
}
fn verification(e: impl std::fmt::Display) -> SaltError {
    SaltError::VerificationFailed(e.to_string())
}
fn json<T: Serialize>(value: &T) -> SaltResult<Vec<u8>> {
    serde_json::to_vec_pretty(value).map_err(io_error)
}
fn read_json<T: serde::de::DeserializeOwned>(path: &Path) -> SaltResult<T> {
    serde_json::from_slice(&fs::read(path).map_err(io_error)?).map_err(verification)
}

#[derive(Serialize, Deserialize)]
struct VaultFormat {
    #[serde(alias = "vault_format_version", alias = "format_version")]
    version: u32,
    #[serde(default)]
    vault_id: Option<String>,
}

impl VaultPaths {
    pub fn vault_format_path(&self) -> PathBuf {
        self.saltnote_dir().join("vault_format.json")
    }
    pub fn maintenance_lock_path(&self) -> PathBuf {
        self.local_dir().join("maintenance.lock")
    }
    pub fn upgrade_state_path(&self) -> PathBuf {
        self.local_dir().join("upgrade_state.json")
    }
    pub fn config_sync_guard_path(&self) -> PathBuf {
        self.local_dir().join("config_sync_guard.json")
    }
}

pub(crate) fn detect_format(paths: &VaultPaths) -> SaltResult<VaultFormatState> {
    if paths.vault_format_path().exists() {
        let format: VaultFormat = read_json(&paths.vault_format_path())?;
        return Ok(match format.version {
            1 => VaultFormatState::LegacyV08,
            VAULT_FORMAT_VERSION => VaultFormatState::Current,
            version => VaultFormatState::UnknownFuture { version },
        });
    }
    for dir in [paths.saltnote_dir(), paths.pages_dir(), paths.assets_dir()] {
        if dir.is_dir() && fs::read_dir(dir).map_err(io_error)?.next().is_some() {
            return Ok(VaultFormatState::LegacyV08);
        }
    }
    Ok(VaultFormatState::Empty)
}

pub(crate) fn lock_writer(paths: &VaultPaths) -> SaltResult<File> {
    let file = OpenOptions::new()
        .read(true)
        .write(true)
        .create(true)
        .truncate(false)
        .open(paths.local_dir().join("writer.lock"))
        .map_err(io_error)?;
    file.try_lock()
        .map_err(|_| SaltError::WorkflowConflict("Vault already has a writable instance".into()))?;
    Ok(file)
}

pub fn lock_maintenance_file(paths: &VaultPaths, exclusive: bool) -> SaltResult<File> {
    let file = OpenOptions::new()
        .read(true)
        .write(true)
        .create(true)
        .truncate(false)
        .open(paths.maintenance_lock_path())
        .map_err(io_error)?;
    if exclusive {
        file.lock().map_err(io_error)?;
    } else {
        file.lock_shared().map_err(io_error)?;
    }
    Ok(file)
}

pub struct VaultMaintenanceLock<'a> {
    _file: File,
    _gate: RwLockWriteGuard<'a, ()>,
}
pub struct VaultWriteGuard<'a> {
    _file: File,
    _gate: RwLockReadGuard<'a, ()>,
}

impl VaultStore {
    pub fn maintenance_read(&self) -> SaltResult<VaultWriteGuard<'_>> {
        if self.readonly {
            return Err(SaltError::WriteFailed("Read-only vault".into()));
        }
        let gate = self.maintenance_gate.read_recursive();
        let file = lock_maintenance_file(&self.paths, false)?;
        Ok(VaultWriteGuard {
            _file: file,
            _gate: gate,
        })
    }

    pub fn maintenance_lock(&self) -> SaltResult<VaultMaintenanceLock<'_>> {
        if self.readonly {
            return Err(SaltError::WriteFailed("Read-only vault".into()));
        }
        let gate = self.maintenance_gate.write();
        let file = lock_maintenance_file(&self.paths, true)?;
        Ok(VaultMaintenanceLock {
            _file: file,
            _gate: gate,
        })
    }

    pub(crate) fn write_format_version(&self) -> SaltResult<()> {
        let existing_id = if self.paths.vault_format_path().exists() {
            read_json::<VaultFormat>(&self.paths.vault_format_path())
                .ok()
                .and_then(|f| f.vault_id)
        } else {
            None
        };
        atomic_write_with_fallback(
            &self.paths.vault_format_path(),
            &json(&VaultFormat {
                version: VAULT_FORMAT_VERSION,
                vault_id: Some(existing_id.unwrap_or_else(|| format!("vault_{}", new_ulid()))),
            })?,
        )
    }

    pub fn vault_id(&self) -> String {
        if let Ok(fmt) = read_json::<VaultFormat>(&self.paths.vault_format_path()) {
            if let Some(id) = fmt.vault_id.filter(|s| !s.trim().is_empty()) {
                return id;
            }
        }
        format!("vault_{}", self.device_state().device_id)
    }

    /// Returns `true` when this Vault was restored from a backup and its router config has not yet
    /// been explicitly reviewed/saved by the user (prevents overwriting remote AI routing).
    pub fn has_unreviewed_restored_config(&self) -> bool {
        self.paths.config_sync_guard_path().exists()
    }

    pub fn pending_delta_count(&self) -> u64 {
        self.pages
            .read()
            .values()
            .filter(|p| p.dirty_since_export)
            .count() as u64
            + u64::from(self.root_doc.read().dirty_since_export)
    }

    pub fn wal_integrity_report(&self) -> WalIntegrityReport {
        self.wal_integrity.read().clone()
    }

    pub(crate) fn stage_remote_doc(&self, doc: &LoroDoc, bytes: &[u8]) -> SaltResult<LoroDoc> {
        let staged = doc.fork();
        staged.set_peer_id(self.peer_id).map_err(verification)?;
        if let Some(pending) = doc.export_pending_updates().map_err(verification)? {
            staged.import(&pending).map_err(verification)?;
        }
        staged.import(bytes).map_err(verification)?;
        Ok(staged)
    }

    pub(crate) fn persist_remote_packet(
        &self,
        packet: &DeltaPacket,
        payload: &[u8],
    ) -> SaltResult<()> {
        let dir = self.paths.device_deltas_dir(&packet.device_id);
        fs::create_dir_all(&dir).map_err(io_error)?;
        let hash = sha256_hex(payload);
        let path = dir.join(format!(
            "{}_{:08}_{}.delta",
            packet.created_at_utc,
            packet.seq,
            &hash[..10]
        ));
        if path.exists() {
            if fs::read(&path).map_err(io_error)? != payload {
                return Err(verification("Persisted delta differs from received packet"));
            }
        } else {
            atomic_write_with_fallback(&path, payload)?;
        }
        Ok(())
    }

    fn replay_update(&self, page_id: &str, bytes: &[u8], wal: bool) -> SaltResult<()> {
        validate_safe_path_segment(page_id, "page_id")?;
        let apply = |entry: &mut PageEntry| -> SaltResult<()> {
            entry.doc.import(bytes).map_err(verification)?;
            if wal {
                entry.dirty_since_export |= entry.doc.oplog_vv() != entry.exported_vv;
            } else {
                entry.exported_vv = entry.doc.oplog_vv();
            }
            Ok(())
        };
        if page_id == VAULT_ROOT_DOC_ID {
            apply(&mut self.root_doc.write())?;
        } else {
            let mut pages = self.pages.write();
            if let Some(entry) = pages.get_mut(page_id) {
                apply(entry)?;
            } else {
                let mut entry = PageEntry {
                    doc: self.new_loro_doc(),
                    exported_vv: VersionVector::new(),
                    dirty_since_export: false,
                    markdown_file: None,
                };
                apply(&mut entry)?;
                pages.insert(page_id.into(), entry);
            }
        }
        Ok(())
    }

    pub(crate) fn replay_all_deltas_from_disk(&self) -> SaltResult<()> {
        for path in delta_files(&self.paths)? {
            let result = (|| {
                let packet: DeltaPacket = read_json(&path)?;
                validate_safe_path_segment(&packet.device_id, "device_id")?;
                self.replay_update(&packet.page_id, &packet.loro_bytes, false)
            })();
            if result.is_err() {
                self.wal_integrity
                    .write()
                    .corrupt_delta_files
                    .push(path.to_string_lossy().into());
            }
        }
        Ok(())
    }

    pub(crate) fn check_pending_dependencies(&self) -> SaltResult<()> {
        let pages = self.pages.read();
        let root = self.root_doc.read();
        let mut report = self.wal_integrity.write();
        for (id, entry) in pages
            .iter()
            .map(|(id, entry)| (id.as_str(), entry))
            .chain(std::iter::once((VAULT_ROOT_DOC_ID, &*root)))
        {
            if entry
                .doc
                .export_pending_updates()
                .map_err(verification)?
                .is_some()
            {
                report
                    .corrupt_delta_files
                    .push(format!("unresolved_dependencies:{id}"));
            }
        }
        report.blocks_sync =
            report.mid_file_corrupt_offset.is_some() || !report.corrupt_delta_files.is_empty();
        report.can_auto_migrate = !report.blocks_sync;
        Ok(())
    }

    pub(crate) fn replay_wal_from_disk(&self) -> SaltResult<()> {
        let path = self.paths.wal_path();
        if !path.exists() {
            return Ok(());
        }
        let mut file = File::open(&path).map_err(io_error)?;
        let len = file.metadata().map_err(io_error)?.len();
        let mut report = self.wal_integrity.write().clone();
        report.wal_exists = true;
        report.wal_size_bytes = len;
        let mut offset = 0;
        while offset < len {
            match read_wal_frame(&mut file, len - offset) {
                Ok(Some((id, data))) => {
                    if self.replay_update(&id, &data, true).is_err() {
                        report.mid_file_corrupt_offset = Some(offset);
                        break;
                    }
                    report.complete_frames += 1;
                    offset = file.stream_position().map_err(io_error)?;
                }
                Ok(None) => {
                    if has_later_wal_frame(&mut file, offset, len)? {
                        report.mid_file_corrupt_offset = Some(offset);
                    } else {
                        report.trailing_partial_bytes = len - offset;
                    }
                    break;
                }
                Err(_) => {
                    report.mid_file_corrupt_offset = Some(offset);
                    break;
                }
            }
        }
        if (report.trailing_partial_bytes > 0 || report.mid_file_corrupt_offset.is_some())
            && !self.readonly
        {
            let copy = preserve_wal_forensics(&self.paths)?;
            report.forensic_copy_path = Some(copy.to_string_lossy().into());
            if report.mid_file_corrupt_offset.is_none() {
                let f = OpenOptions::new()
                    .write(true)
                    .open(&path)
                    .map_err(io_error)?;
                f.set_len(offset)
                    .and_then(|_| f.sync_all())
                    .map_err(io_error)?;
            }
        }
        report.blocks_sync =
            report.mid_file_corrupt_offset.is_some() || !report.corrupt_delta_files.is_empty();
        report.can_auto_migrate = !report.blocks_sync;
        *self.wal_integrity.write() = report;
        for (id, entry) in self.pages.write().iter_mut() {
            if let Ok(meta) = read_meta_from_doc(&entry.doc, id) {
                if !meta.is_deleted {
                    entry.markdown_file = Some(format_markdown_filename(&meta));
                }
            }
        }
        Ok(())
    }

    pub fn export_root_snapshot_bytes(&self) -> SaltResult<Vec<u8>> {
        self.root_doc
            .read()
            .doc
            .export(ExportMode::Snapshot)
            .map_err(verification)
    }

    pub fn list_all_page_ids_including_deleted(&self) -> Vec<String> {
        let mut ids: Vec<_> = self.pages.read().keys().cloned().collect();
        ids.sort();
        ids
    }

    pub fn export_page_snapshot_bytes(&self, page_id: &str) -> SaltResult<Vec<u8>> {
        self.pages
            .read()
            .get(page_id)
            .ok_or_else(|| SaltError::PageNotFound(page_id.into()))?
            .doc
            .export(ExportMode::Snapshot)
            .map_err(verification)
    }

    pub fn compute_root_study_state_hash(&self) -> SaltResult<String> {
        let root = self.root_doc.read();
        let mut items = read_inbox_from_doc(&root.doc);
        items.sort_by(|a, b| a.inbox_id.cmp(&b.inbox_id));
        let mut extensions = BTreeMap::new();
        for key in ["study_goals", "study_goal_revisions", "plan_events"] {
            let map = root.doc.get_map(key);
            if !map.is_empty() {
                extensions.insert(key, reading::canonical_study_value(&map.get_deep_value())?);
            }
        }
        let bytes = if extensions.is_empty() {
            serde_json::to_vec(&items)
        } else {
            serde_json::to_vec(&(items, extensions))
        }
        .map_err(verification)?;
        Ok(sha256_hex(&bytes))
    }

    pub fn compute_vault_logical_hashes(&self) -> SaltResult<(String, BTreeMap<String, String>)> {
        let pages = self
            .list_all_page_ids_including_deleted()
            .into_iter()
            .map(|id| Ok((id.clone(), self.compute_page_state_hash(&id)?)))
            .collect::<SaltResult<_>>()?;
        Ok((self.compute_root_study_state_hash()?, pages))
    }

    pub fn collect_referenced_assets_with_retention(
        &self,
        scope: AssetRetentionScope,
    ) -> BTreeSet<String> {
        self.collect_assets_impl(scope == AssetRetentionScope::FullRetention)
            .into_iter()
            .map(|(path, _)| path)
            .collect()
    }

    pub fn contains_private_retained_content(&self) -> bool {
        self.pages
            .read()
            .iter()
            .any(|(id, entry)| read_meta_from_doc(&entry.doc, id).is_ok_and(|meta| meta.is_private))
            || read_inbox_from_doc(&self.root_doc.read().doc)
                .iter()
                .any(|item| item.is_private)
    }

    pub fn retained_asset_hashes(&self) -> BTreeMap<String, String> {
        let mut hashes = BTreeMap::new();
        let mut insert = |path: String, hash: String| {
            if !path.is_empty() && !hash.is_empty() {
                let prior = hashes.entry(path).or_insert_with(|| hash.clone());
                if *prior != hash {
                    prior.clear();
                }
            }
        };
        for (id, entry) in self.pages.read().iter() {
            for canvas in read_canvases_from_doc_all(&entry.doc, true) {
                for image in canvas.images {
                    insert(image.asset_rel_path, image.asset_hash);
                }
            }
            for material in read_materials_from_doc(&entry.doc, id, true) {
                if let (Some(rel), Some(hash)) = (material.asset_rel_path, material.asset_hash) {
                    insert(rel, hash);
                }
            }
        }
        for item in read_inbox_from_doc(&self.root_doc.read().doc) {
            for (path, hash) in [
                (
                    item.payload.image_asset_rel_path,
                    item.payload.image_asset_hash,
                ),
                (
                    item.payload.audio_asset_rel_path,
                    item.payload.audio_asset_hash,
                ),
                (
                    item.payload.thumb_asset_rel_path,
                    item.payload.thumb_asset_hash,
                ),
            ] {
                if let (Some(path), Some(hash)) = (path, hash) {
                    insert(path, hash);
                }
            }
        }
        hashes
    }

    pub(crate) fn read_local_halos(&self, doc: &LoroDoc) -> Vec<HaloAnnotation> {
        let cache = fs::canonicalize(self.paths.slices_cache_dir()).ok();
        let mut halos = read_halos_from_doc(doc);
        for halo in &mut halos {
            if let Some(path) = &halo.slice_cache_path {
                if !Path::new(path).starts_with(self.paths.slices_cache_dir())
                    || !fs::canonicalize(path)
                        .ok()
                        .is_some_and(|p| cache.as_ref().is_some_and(|c| p.starts_with(c)))
                {
                    halo.slice_cache_path = None;
                }
            }
        }
        halos
    }

    pub fn all_retained_materials(&self) -> Vec<PageMaterial> {
        self.pages
            .read()
            .iter()
            .flat_map(|(id, entry)| read_materials_from_doc(&entry.doc, id, true))
            .collect()
    }

    /// Install snapshots on a fresh device and export a durable baseline in its own manifest.
    pub fn install_restored_snapshot<I, B, P>(&self, root_bytes: &[u8], pages: I) -> SaltResult<()>
    where
        I: IntoIterator<Item = (P, B)>,
        P: AsRef<str>,
        B: AsRef<[u8]>,
    {
        self.install_restored_snapshot_fallible(root_bytes, pages.into_iter().map(Ok))
    }

    pub fn install_restored_snapshot_fallible<I, B, P>(
        &self,
        root_bytes: &[u8],
        pages: I,
    ) -> SaltResult<()>
    where
        I: IntoIterator<Item = SaltResult<(P, B)>>,
        P: AsRef<str>,
        B: AsRef<[u8]>,
    {
        let _maintenance = self.maintenance_lock()?;
        if !self.pages.read().is_empty()
            || !self.root_doc.read().doc.oplog_vv().is_empty()
            || self.device_state().last_seq != 0
        {
            return Err(SaltError::InvalidInput(
                "Restore requires a fresh vault".into(),
            ));
        }
        self.replay_update(VAULT_ROOT_DOC_ID, root_bytes, true)?;
        self.root_doc.write().dirty_since_export = true;
        self.flush_page_delta_unlocked(VAULT_ROOT_DOC_ID)?;
        for item in pages {
            let (id, bytes) = item?;
            let id = id.as_ref();
            if id == VAULT_ROOT_DOC_ID || self.pages.read().contains_key(id) {
                return Err(verification("Duplicate restored page"));
            }
            self.replay_update(id, bytes.as_ref(), true)?;
            self.get_page_meta(id)?;
            {
                let mut pages = self.pages.write();
                let entry = pages.get_mut(id).unwrap();
                entry.exported_vv = VersionVector::new();
                entry.dirty_since_export = true;
            }
            self.flush_page_delta_unlocked(id)?;
            let snap = self.get_page_snapshot(id)?;
            if !snap.meta.is_deleted {
                let filename = self.project_markdown_file(
                    &snap.meta,
                    &render_page_documents_markdown(&snap.documents),
                    None,
                )?;
                self.pages.write().get_mut(id).unwrap().markdown_file = Some(filename);
            }
        }
        self.check_pending_dependencies()?;
        if self.wal_integrity_report().blocks_sync {
            return Err(verification("Unresolved restored dependencies"));
        }
        Ok(())
    }

    pub fn export_portable_config(&self) -> SaltResult<PortableConfigDto> {
        let router: RouterConfig = if self.paths.router_config_path().exists() {
            read_json(&self.paths.router_config_path())?
        } else {
            RouterConfig::default()
        };
        let router_models = router
            .providers
            .into_iter()
            .map(|mut provider| {
                provider.api_key_ref.clear();
                // Endpoints can include embedded credentials and local paths.
                provider.base_url.clear();
                PortableRouterModel {
                    provider,
                    needs_review: true,
                }
            })
            .collect();
        Ok(PortableConfigDto {
            router_models,
            default_routes: PortableDefaultRoutes {
                default_text_provider: router.default_text_provider,
                default_vision_provider: router.default_vision_provider,
                default_audio_provider: router.default_audio_provider,
                default_embedding_provider: router.default_embedding_provider,
                embedding_model: router.embedding_model,
            },
            halo_presets: if self.paths.halo_presets_path().exists() {
                read_json(&self.paths.halo_presets_path())?
            } else {
                default_halo_presets()
            },
            ui_prefs: self.load_ui_prefs(),
            webdav_needs_review: true,
        })
    }

    pub fn apply_portable_config(&self, cfg: &PortableConfigDto) -> SaltResult<()> {
        let _maintenance = self.maintenance_read()?;
        let router = RouterConfig {
            providers: cfg
                .router_models
                .iter()
                .map(|model| {
                    let mut p = model.provider.clone();
                    p.api_key_ref.clear();
                    p.base_url.clear();
                    p
                })
                .collect(),
            default_text_provider: cfg.default_routes.default_text_provider.clone(),
            default_vision_provider: cfg.default_routes.default_vision_provider.clone(),
            default_audio_provider: cfg.default_routes.default_audio_provider.clone(),
            default_embedding_provider: cfg.default_routes.default_embedding_provider.clone(),
            embedding_model: cfg.default_routes.embedding_model.clone(),
            salt_relay_enabled: false,
            local_whisper_url: String::new(),
            ..RouterConfig::default()
        };
        self.save_router_config(&router)?;
        atomic_write_with_fallback(&self.paths.halo_presets_path(), &json(&cfg.halo_presets)?)?;
        self.save_ui_prefs(&cfg.ui_prefs)?;
        self.save_webdav_config(&WebDavConfig {
            password_key_ref: String::new(),
            ..WebDavConfig::default()
        })?;
        self.save_sync_prefs(&LocalSyncPrefs {
            lan_auto_start: false,
            auto_sync_on_capture: false,
            auto_sync_on_edit: false,
            auto_sync_webdav: false,
            mirror_webdav_after_lan: false,
        })?;
        // Guard against auto-uploading stripped/default restored router config over remote!
        atomic_write_with_fallback(
            &self.paths.config_sync_guard_path(),
            br#"{"needs_review":true}"#,
        )
    }
}

pub(crate) fn preserve_wal_forensics(paths: &VaultPaths) -> SaltResult<PathBuf> {
    let dir = paths.local_dir().join("forensics");
    fs::create_dir_all(&dir).map_err(io_error)?;
    let copy = dir.join(format!("wal_{}_{}.bin", now_utc_ms(), new_ulid()));
    let mut src = File::open(paths.wal_path()).map_err(io_error)?;
    let mut dst = File::create(&copy).map_err(io_error)?;
    std::io::copy(&mut src, &mut dst).map_err(io_error)?;
    dst.sync_all().map_err(io_error)?;
    Ok(copy)
}

// A length field torn or corrupted in the middle can look like an incomplete
// tail. Search the remaining bytes for a structurally complete Loro frame
// before treating anything as safely truncatable.
fn has_later_wal_frame(file: &mut File, offset: u64, len: u64) -> SaltResult<bool> {
    const OVERLAP: usize = 138; // max study ID (128), frame header, and magic.
    let mut start = offset.saturating_add(1);
    while start < len {
        file.seek(SeekFrom::Start(start)).map_err(io_error)?;
        let mut buf = vec![0; (len - start).min(64 * 1024) as usize];
        file.read_exact(&mut buf).map_err(io_error)?;
        for (magic, _) in buf.windows(4).enumerate().filter(|(_, b)| *b == b"loro") {
            if magic < 7 {
                continue;
            }
            let data_len = u32::from_le_bytes(buf[magic - 4..magic].try_into().unwrap()) as u64;
            if data_len < 4 || start + magic as u64 + data_len > len {
                continue;
            }
            for id_len in 1..=128.min(magic - 6) {
                let frame = magic - 6 - id_len;
                if u16::from_le_bytes(buf[frame..frame + 2].try_into().unwrap()) as usize != id_len
                {
                    continue;
                }
                let Ok(id) = std::str::from_utf8(&buf[frame + 2..magic - 4]) else {
                    continue;
                };
                if validate_study_id(id).is_ok() {
                    return Ok(true);
                }
            }
        }
        if start + buf.len() as u64 == len {
            break;
        }
        start += (buf.len() - OVERLAP) as u64;
    }
    Ok(false)
}

fn read_wal_frame(file: &mut File, remaining: u64) -> SaltResult<Option<(String, Vec<u8>)>> {
    if remaining < 2 {
        return Ok(None);
    }
    let mut header = [0; 2];
    file.read_exact(&mut header).map_err(io_error)?;
    let pid_len = u16::from_le_bytes(header) as usize;
    if pid_len == 0 {
        return Err(verification("Invalid WAL page ID length"));
    }
    if remaining < pid_len as u64 + 6 {
        return Ok(None);
    }
    let mut id = vec![0; pid_len];
    file.read_exact(&mut id).map_err(io_error)?;
    let id = String::from_utf8(id).map_err(verification)?;
    validate_safe_path_segment(&id, "WAL page ID")?;
    let mut header = [0; 4];
    file.read_exact(&mut header).map_err(io_error)?;
    let data_len = u32::from_le_bytes(header) as u64;
    if data_len == 0 {
        return Err(verification("Empty WAL record"));
    }
    if remaining - pid_len as u64 - 6 < data_len {
        return Ok(None);
    }
    let mut data = vec![0; data_len as usize];
    file.read_exact(&mut data).map_err(io_error)?;
    Ok(Some((id, data)))
}

fn delta_files(paths: &VaultPaths) -> SaltResult<Vec<PathBuf>> {
    let mut out = Vec::new();
    if paths.deltas_dir().exists() {
        for entry in fs::read_dir(paths.deltas_dir()).map_err(io_error)? {
            let entry = entry.map_err(io_error)?;
            if entry.file_type().map_err(io_error)?.is_dir() {
                for file in fs::read_dir(entry.path()).map_err(io_error)? {
                    let path = file.map_err(io_error)?.path();
                    if path.extension().and_then(|s| s.to_str()) == Some("delta") {
                        out.push(path);
                    }
                }
            }
        }
    }
    out.sort();
    Ok(out)
}

pub fn available_disk_bytes(path: &Path) -> Option<u64> {
    #[cfg(unix)]
    {
        use std::os::unix::ffi::OsStrExt;
        let mut existing = path;
        while !existing.exists() {
            existing = existing.parent()?;
            if existing.as_os_str().is_empty() {
                existing = Path::new(".");
                break;
            }
        }
        let path = std::ffi::CString::new(existing.as_os_str().as_bytes()).ok()?;
        let mut stat = std::mem::MaybeUninit::<libc::statvfs>::uninit();
        if unsafe { libc::statvfs(path.as_ptr(), stat.as_mut_ptr()) } == 0 {
            let stat = unsafe { stat.assume_init() };
            #[allow(clippy::unnecessary_cast)]
            return Some((stat.f_bavail as u64).saturating_mul(stat.f_frsize as u64));
        }
    }
    #[cfg(windows)]
    {
        use std::os::windows::ffi::OsStrExt;
        extern "system" {
            fn GetDiskFreeSpaceExW(
                directory_name: *const u16,
                free_bytes_available_to_caller: *mut u64,
                total_number_of_bytes: *mut u64,
                total_number_of_free_bytes: *mut u64,
            ) -> i32;
        }
        let mut existing = path;
        while !existing.exists() {
            existing = existing.parent()?;
            if existing.as_os_str().is_empty() {
                existing = Path::new(".");
                break;
            }
        }
        let wide: Vec<u16> = existing
            .as_os_str()
            .encode_wide()
            .chain(std::iter::once(0))
            .collect();
        let mut free_available: u64 = 0;
        let ok = unsafe {
            GetDiskFreeSpaceExW(
                wide.as_ptr(),
                &mut free_available as *mut u64,
                std::ptr::null_mut(),
                std::ptr::null_mut(),
            )
        };
        if ok != 0 {
            return Some(free_available);
        }
    }
    #[cfg(not(any(unix, windows)))]
    let _ = path;
    None
}

pub fn require_space(path: &Path, required: u64) -> SaltResult<()> {
    if let Some(available) = available_disk_bytes(path) {
        if available < required {
            return Err(SaltError::InsufficientSpace {
                required_bytes: required,
                available_bytes: available,
            });
        }
    }
    Ok(())
}

fn files_under(root: &Path) -> SaltResult<Vec<PathBuf>> {
    let mut files = Vec::new();
    let entries = match fs::read_dir(root) {
        Ok(entries) => entries,
        Err(error) if error.kind() == std::io::ErrorKind::NotFound => return Ok(files),
        Err(error) => return Err(io_error(error)),
    };
    for item in entries {
        let item = match item {
            Ok(item) => item,
            Err(error) if error.kind() == std::io::ErrorKind::NotFound => continue,
            Err(error) => return Err(io_error(error)),
        };
        let ty = match item.file_type() {
            Ok(ty) => ty,
            Err(error) if error.kind() == std::io::ErrorKind::NotFound => continue,
            Err(error) => return Err(io_error(error)),
        };
        if ty.is_dir() {
            files.extend(files_under(&item.path())?);
        } else if ty.is_file() {
            files.push(item.path());
        } else {
            return Err(verification("Unexpected link or special file in vault"));
        }
    }
    files.sort();
    Ok(files)
}

pub fn inspect_workflow_db_readonly(root: &Path) -> SaltResult<(Option<u32>, u32, u32)> {
    let path = VaultPaths::new(root).local_dir().join("workflow.sqlite");
    let Some(conn) = readonly_sqlite(&path)? else {
        return Ok((None, 0, 0));
    };
    let version = db_version(&conn)?;
    let workflow = db_count(&conn, "workflow_runs", "status <> 'committed'")?;
    let recall = db_count(&conn, "recall_attempts", "phase <> 'saved'")?;
    Ok((Some(version), workflow, recall))
}

struct ReadonlyDb {
    conn: rusqlite::Connection,
    _temp: Option<PrivateDirectory>,
}
impl std::ops::Deref for ReadonlyDb {
    type Target = rusqlite::Connection;
    fn deref(&self) -> &Self::Target {
        &self.conn
    }
}
fn readonly_sqlite(path: &Path) -> SaltResult<Option<ReadonlyDb>> {
    if !path.exists() {
        return Ok(None);
    }
    // The immutable flag prevents SQLite from even creating a WAL or SHM file.
    // When a WAL exists, inspect a private copy to include committed WAL transactions.
    let wal = path.with_extension("sqlite-wal");
    let flags = rusqlite::OpenFlags::SQLITE_OPEN_READ_ONLY | rusqlite::OpenFlags::SQLITE_OPEN_URI;
    if matches!(fs::metadata(&wal), Ok(meta) if meta.is_file() && meta.len() > 0) {
        let temp = PrivateDirectory::new(
            std::env::temp_dir().join(format!("saltnote-sqlite-{}", new_ulid())),
        )?;
        let copy = temp.0.join("db.sqlite");
        fs::copy(path, &copy).map_err(io_error)?;
        match fs::copy(&wal, copy.with_extension("sqlite-wal")) {
            Ok(_) => {
                let conn = rusqlite::Connection::open_with_flags(&copy, flags).map_err(io_error)?;
                return Ok(Some(ReadonlyDb {
                    conn,
                    _temp: Some(temp),
                }));
            }
            Err(error) if error.kind() == std::io::ErrorKind::NotFound => {
                // WAL was checkpointed and removed concurrently; fall back to immutable DB read.
            }
            Err(error) => return Err(io_error(error)),
        }
    }
    let uri = format!(
        "file:{}?immutable=1",
        path.to_string_lossy()
            .replace('%', "%25")
            .replace('?', "%3F")
            .replace('#', "%23")
    );
    rusqlite::Connection::open_with_flags(uri, flags)
        .map(|conn| Some(ReadonlyDb { conn, _temp: None }))
        .map_err(io_error)
}

fn has_table(conn: &rusqlite::Connection, name: &str) -> SaltResult<bool> {
    conn.query_row(
        "SELECT EXISTS(SELECT 1 FROM sqlite_master WHERE type='table' AND name=?1)",
        [name],
        |r| r.get(0),
    )
    .map_err(io_error)
}
fn db_version(conn: &rusqlite::Connection) -> SaltResult<u32> {
    if has_table(conn, "schema_meta")? {
        conn.query_row("SELECT version FROM schema_meta LIMIT 1", [], |r| r.get(0))
            .map_err(io_error)
    } else {
        let version: u32 = conn
            .query_row("PRAGMA user_version", [], |r| r.get(0))
            .map_err(io_error)?;
        Ok(version.max(1))
    }
}
fn db_count(conn: &rusqlite::Connection, table: &str, filter: &str) -> SaltResult<u32> {
    if !has_table(conn, table)? {
        return Ok(0);
    }
    conn.query_row(
        &format!("SELECT COUNT(*) FROM {table} WHERE {filter}"),
        [],
        |r| r.get(0),
    )
    .map_err(io_error)
}

pub fn inspect_vault(root: &Path) -> SaltResult<VaultInspectionReport> {
    let paths = VaultPaths::new(root);
    let format_state = detect_format(&paths)?;
    let detected_vault_version = match format_state {
        VaultFormatState::Empty => None,
        VaultFormatState::LegacyV08 => Some(1),
        VaultFormatState::Current => Some(VAULT_FORMAT_VERSION),
        VaultFormatState::UnknownFuture { version } => Some(version),
    };
    let mut report = VaultInspectionReport {
        vault_path_hint: root
            .file_name()
            .map(|s| s.to_string_lossy().into())
            .unwrap_or_default(),
        format_state,
        detected_vault_version,
        available_disk_bytes: available_disk_bytes(root),
        ..Default::default()
    };
    report.estimated_vault_bytes = files_under(root)?.iter().try_fold(0u64, |sum, p| {
        match fs::metadata(p) {
            Ok(m) => Ok(sum.saturating_add(m.len())),
            Err(error) if error.kind() == std::io::ErrorKind::NotFound => Ok(sum),
            Err(error) => Err(io_error(error)),
        }
    })?;
    report.delta_file_count = delta_files(&paths)?.len() as u32;
    report.asset_count = files_under(&paths.assets_dir())?.len() as u32;
    if matches!(report.format_state, VaultFormatState::UnknownFuture { .. }) {
        report.blocking_errors.push("unsupported_format".into());
    }
    match inspect_workflow_db_readonly(root) {
        Ok((version, workflows, recalls)) => {
            report.detected_workflow_db_version = version;
            report.workflow_draft_count = workflows;
            report.recall_draft_count = recalls;
            if version.is_some_and(|v| v > WORKFLOW_DB_SCHEMA_VERSION) {
                report
                    .blocking_errors
                    .push("unsupported_workflow_schema".into());
            }
        }
        Err(_) => report
            .blocking_errors
            .push("workflow_database_unreadable".into()),
    }
    for (name, target, max) in [
        (
            "history.sqlite",
            &mut report.detected_history_db_version,
            HISTORY_DB_SCHEMA_VERSION,
        ),
        (
            "index.sqlite",
            &mut report.detected_index_db_version,
            INDEX_DB_SCHEMA_VERSION,
        ),
    ] {
        match readonly_sqlite(&paths.local_dir().join(name))
            .and_then(|c| c.as_ref().map(|conn| db_version(conn)).transpose())
        {
            Ok(version) => {
                *target = version;
                if version.is_some_and(|v| v > max) {
                    report
                        .blocking_errors
                        .push("unsupported_database_schema".into());
                }
            }
            Err(_) => report.warnings.push(format!("{name}_unreadable")),
        }
    }
    let store = match VaultStore::open_readonly(root) {
        Ok(store) => store,
        Err(_) => {
            report.blocking_errors.push("vault_state_unreadable".into());
            report.wal_integrity.can_auto_migrate = false;
            report.wal_integrity.blocks_sync = true;
            return Ok(report);
        }
    };
    report.page_count = store.list_all_page_ids_including_deleted().len() as u32;
    if report.page_count == 0
        && files_under(&paths.pages_dir())?
            .iter()
            .any(|p| p.extension().is_some_and(|e| e == "md"))
    {
        report.blocking_errors.push("crdt_state_missing".into());
    }
    report.wal_integrity = store.wal_integrity_report();
    if report.wal_integrity.blocks_sync {
        report.blocking_errors.push("vault_integrity_failed".into());
    }
    if report.wal_integrity.trailing_partial_bytes > 0 {
        report.warnings.push("wal_trailing_partial_frame".into());
    }
    Ok(report)
}

/// Resolve existing ancestors, including symlinks, before checking containment.
pub fn resolved_path(path: &Path) -> SaltResult<PathBuf> {
    if path.exists() {
        return fs::canonicalize(path).map_err(io_error);
    }
    let parent = path
        .parent()
        .ok_or_else(|| SaltError::InvalidInput("Missing target parent".into()))?;
    let parent = if parent.as_os_str().is_empty() {
        Path::new(".")
    } else {
        parent
    };
    let name = path
        .file_name()
        .ok_or_else(|| SaltError::InvalidInput("Invalid target".into()))?;
    Ok(resolved_path(parent)?.join(name))
}

pub fn reject_inside_vault(path: &Path) -> SaltResult<()> {
    let resolved = resolved_path(path)?;
    if resolved.ancestors().any(|p| p.join(".saltnote").exists()) {
        return Err(SaltError::InvalidInput(
            "Target is inside an existing vault".into(),
        ));
    }
    Ok(())
}

#[derive(Serialize, Deserialize)]
struct CheckpointManifest {
    checkpoint_id: String,
    source_version: u32,
    created_at_utc: i64,
    source_device_id: String,
    root_hash: String,
    page_hashes: BTreeMap<String, String>,
    files: Vec<BackupEntryMeta>,
    asset_count: u32,
}

struct PrivateDirectory(PathBuf);
impl PrivateDirectory {
    fn new(path: PathBuf) -> SaltResult<Self> {
        #[cfg(unix)]
        let mut builder = fs::DirBuilder::new();
        #[cfg(not(unix))]
        let builder = fs::DirBuilder::new();
        #[cfg(unix)]
        {
            use std::os::unix::fs::DirBuilderExt;
            builder.mode(0o700);
        }
        builder.create(&path).map_err(io_error)?;
        Ok(Self(path))
    }
}
impl Drop for PrivateDirectory {
    fn drop(&mut self) {
        let _ = fs::remove_dir_all(&self.0);
    }
}

fn file_digest(path: &Path) -> SaltResult<(u64, String)> {
    let mut f = File::open(path).map_err(io_error)?;
    let mut hasher = Sha256::new();
    let mut size = 0;
    let mut buf = [0u8; 64 * 1024];
    loop {
        let n = f.read(&mut buf).map_err(io_error)?;
        if n == 0 {
            break;
        }
        size += n as u64;
        hasher.update(&buf[..n]);
    }
    Ok((size, format!("{:x}", hasher.finalize())))
}

fn checkpoint_files(root: &Path) -> SaltResult<Vec<BackupEntryMeta>> {
    let mut out = Vec::new();
    for path in files_under(root)? {
        let rel = path
            .strip_prefix(root)
            .map_err(verification)?
            .to_str()
            .ok_or_else(|| verification("Non-UTF8 checkpoint path"))?;
        let rel = rel.replace(std::path::MAIN_SEPARATOR, "/");
        if rel.contains('\\') {
            return Err(verification("Unsafe checkpoint path"));
        }
        if rel == ".saltnote/local/maintenance.lock"
            || rel == ".saltnote/local/writer.lock"
            || rel.ends_with(".sqlite-shm")
            || rel.starts_with(".saltnote/local/cache/")
            || rel.starts_with(".saltnote/local/index.sqlite")
            || rel.starts_with(".saltnote/local/reader_snapshots/")
        {
            continue;
        }
        let (size_bytes, sha256) = file_digest(&path)?;
        out.push(BackupEntryMeta {
            path: rel,
            size_bytes,
            sha256,
            required: true,
        });
    }
    Ok(out)
}

fn copy_checkpoint_files(
    source: &Path,
    dest: &Path,
    entries: &[BackupEntryMeta],
) -> SaltResult<()> {
    for entry in entries {
        // Paths are produced from the filesystem, or verified against that exact listing.
        let out = dest.join(&entry.path);
        fs::create_dir_all(out.parent().unwrap()).map_err(io_error)?;
        let mut src = File::open(source.join(&entry.path)).map_err(io_error)?;
        let mut dst = File::create(&out).map_err(io_error)?;
        std::io::copy(&mut src, &mut dst).map_err(io_error)?;
        dst.sync_all().map_err(io_error)?;
        if file_digest(&out)? != (entry.size_bytes, entry.sha256.clone()) {
            return Err(SaltError::SourceChanged(
                "Checkpoint source file changed".into(),
            ));
        }
    }
    Ok(())
}

pub fn create_upgrade_checkpoint(
    root: &Path,
    checkpoint_dir: &Path,
) -> SaltResult<UpgradeCheckpointInfo> {
    reject_inside_vault(checkpoint_dir)?;
    if checkpoint_dir.exists() {
        return Err(SaltError::InvalidInput(
            "Checkpoint directory already exists".into(),
        ));
    }
    let paths = VaultPaths::new(root);
    if !paths.local_dir().is_dir() {
        return Err(SaltError::VaultNotInitialized(
            "Vault missing local state".into(),
        ));
    }
    let _lock = lock_maintenance_file(&paths, true)?;
    let report = inspect_vault(root)?;
    if !report.blocking_errors.is_empty() {
        return Err(verification("Vault failed upgrade preflight"));
    }
    require_space(checkpoint_dir, report.estimated_vault_bytes)?;
    let source = VaultStore::open_readonly(root)?;
    let (root_hash, page_hashes) = source.compute_vault_logical_hashes()?;
    let files = checkpoint_files(root)?;
    let checkpoint = PrivateDirectory::new(checkpoint_dir.to_path_buf())?;
    let copy = checkpoint.0.join("vault");
    fs::create_dir(&copy).map_err(io_error)?;
    copy_checkpoint_files(root, &copy, &files)?;
    let manifest = CheckpointManifest {
        checkpoint_id: new_ulid(),
        source_version: report.detected_vault_version.unwrap_or(1),
        created_at_utc: now_utc_ms(),
        source_device_id: source.device_state().device_id,
        root_hash,
        page_hashes,
        files,
        asset_count: report.asset_count,
    };
    atomic_write_with_fallback(
        &checkpoint.0.join("checkpoint_manifest.json"),
        &json(&manifest)?,
    )?;
    let info = verify_upgrade_checkpoint(&checkpoint.0)?;
    let log = UpgradeLogRecord {
        migration_id: new_ulid(),
        from_version: info.source_version,
        to_version: VAULT_FORMAT_VERSION,
        stage: UpgradeStage::Prepared,
        checkpoint_id: Some(info.checkpoint_id.clone()),
        backup_id: None,
        last_step_result: "checkpoint_verified".into(),
        updated_at_utc: now_utc_ms(),
    };
    atomic_write_with_fallback(&checkpoint.0.join("upgrade_state.json"), &json(&log)?)?;
    atomic_write_with_fallback(&paths.upgrade_state_path(), &json(&log)?)?;
    std::mem::forget(checkpoint);
    Ok(info)
}

pub fn verify_upgrade_checkpoint(checkpoint_dir: &Path) -> SaltResult<UpgradeCheckpointInfo> {
    let manifest_path = checkpoint_dir.join("checkpoint_manifest.json");
    let raw = fs::read(&manifest_path).map_err(io_error)?;
    let manifest: CheckpointManifest = serde_json::from_slice(&raw).map_err(verification)?;
    let copy = checkpoint_dir.join("vault");
    if checkpoint_files(&copy)? != manifest.files {
        return Err(verification("Checkpoint file hash mismatch"));
    }
    let store = VaultStore::open_readonly(&copy)?;
    let hashes = store.compute_vault_logical_hashes()?;
    if store.wal_integrity_report().blocks_sync
        || hashes != (manifest.root_hash, manifest.page_hashes.clone())
        || store.device_state().device_id != manifest.source_device_id
    {
        return Err(verification("Checkpoint logical state mismatch"));
    }
    Ok(UpgradeCheckpointInfo {
        checkpoint_id: manifest.checkpoint_id,
        checkpoint_dir: checkpoint_dir.to_string_lossy().into(),
        source_version: manifest.source_version,
        created_at_utc: manifest.created_at_utc,
        page_count: manifest.page_hashes.len() as u32,
        asset_count: manifest.asset_count,
        total_bytes: manifest.files.iter().map(|f| f.size_bytes).sum(),
        manifest_sha256: sha256_hex(&raw),
        verified_readonly: true,
    })
}

pub fn rollback_upgrade_checkpoint(
    root: &Path,
    checkpoint_dir: &Path,
) -> SaltResult<UpgradeCheckpointInfo> {
    let paths = VaultPaths::new(root);
    let _writer = lock_writer(&paths)?;
    let _lock = lock_maintenance_file(&paths, true)?;
    let info = verify_upgrade_checkpoint(checkpoint_dir)?;
    let manifest: CheckpointManifest = read_json(&checkpoint_dir.join("checkpoint_manifest.json"))?;
    let state: DeviceState = read_json(&paths.device_state_path())?;
    if state.device_id != manifest.source_device_id {
        return Err(verification("Checkpoint belongs to a different device"));
    }
    require_space(root, info.total_bytes)?;
    let root = fs::canonicalize(root).map_err(io_error)?;
    let parent = root
        .parent()
        .ok_or_else(|| SaltError::InvalidInput("Invalid vault root".into()))?;
    let temp = PrivateDirectory::new(parent.join(format!(".saltnote-rollback-{}", new_ulid())))?;
    copy_checkpoint_files(&checkpoint_dir.join("vault"), &temp.0, &manifest.files)?;
    let copy = VaultStore::open_readonly(&temp.0)?;
    if copy.compute_vault_logical_hashes()? != (manifest.root_hash, manifest.page_hashes) {
        return Err(verification("Rollback copy mismatch"));
    }
    drop(copy);
    let temp_paths = VaultPaths::new(&temp.0);
    let _new_writer = lock_writer(&temp_paths)?;
    let _new_lock = lock_maintenance_file(&temp_paths, true)?;
    let swap_lock_path = parent.join(".saltnote-rollback.lock");
    let _swap_lock = OpenOptions::new()
        .read(true)
        .write(true)
        .create(true)
        .truncate(false)
        .open(&swap_lock_path)
        .and_then(|file| {
            file.lock()?;
            Ok(file)
        })
        .map_err(io_error)?;
    #[cfg(windows)]
    {
        // Windows forbids renaming directories while lock handles inside them remain open.
        // `_swap_lock` outside both directories serializes concurrent rollback swaps.
        drop(_new_lock);
        drop(_new_writer);
        drop(_lock);
        drop(_writer);
    }
    let rename_dir = |from: &Path, to: &Path| -> std::io::Result<()> {
        #[cfg(windows)]
        {
            let mut last_err = None;
            for attempt in 0..5 {
                match fs::rename(from, to) {
                    Ok(()) => return Ok(()),
                    Err(err)
                        if err.kind() == std::io::ErrorKind::PermissionDenied
                            || matches!(err.raw_os_error(), Some(5) | Some(32) | Some(33)) =>
                    {
                        last_err = Some(err);
                        std::thread::sleep(std::time::Duration::from_millis(25 * (attempt + 1)));
                    }
                    Err(err) => return Err(err),
                }
            }
            Err(last_err.unwrap_or_else(|| {
                std::io::Error::new(std::io::ErrorKind::PermissionDenied, "directory rename failed")
            }))
        }
        #[cfg(not(windows))]
        {
            fs::rename(from, to)
        }
    };
    // Keep the pre-rollback vault intact as a separate recovery copy.
    let old = parent.join(format!(".saltnote-pre-rollback-{}", new_ulid()));
    rename_dir(&root, &old).map_err(io_error)?;
    if let Err(error) = rename_dir(&temp.0, &root) {
        if let Err(restore_err) = rename_dir(&old, &root) {
            return Err(SaltError::Io(format!(
                "Rollback swap failed ({error}); restoring original vault from {} also failed ({restore_err})",
                old.display()
            )));
        }
        return Err(io_error(error));
    }
    Ok(info)
}

impl VaultStore {
    pub fn load_upgrade_state(&self) -> SaltResult<Option<UpgradeLogRecord>> {
        let path = self.paths.upgrade_state_path();
        if path.exists() {
            read_json(&path).map(Some)
        } else {
            Ok(None)
        }
    }
    pub fn persist_upgrade_state(&self, record: &UpgradeLogRecord) -> SaltResult<()> {
        let _maintenance = self.maintenance_read()?;
        let order = |stage| match stage {
            UpgradeStage::Prepared => 0,
            UpgradeStage::LocalMigrated => 1,
            UpgradeStage::Verified => 2,
            UpgradeStage::Activated => 3,
        };
        if let Some(prior) = self.load_upgrade_state()? {
            if prior.migration_id == record.migration_id {
                let from = order(prior.stage);
                let to = order(record.stage);
                if from > to
                    || to > from + 1
                    || prior.from_version != record.from_version
                    || prior.to_version != record.to_version
                    || prior.checkpoint_id != record.checkpoint_id
                {
                    return Err(SaltError::InvalidInput(
                        "Invalid upgrade stage transition".into(),
                    ));
                }
            } else if record.stage != UpgradeStage::Prepared {
                return Err(SaltError::InvalidInput(
                    "New upgrade must start at prepared".into(),
                ));
            }
        } else if record.stage != UpgradeStage::Prepared {
            return Err(SaltError::InvalidInput(
                "Upgrade must start at prepared".into(),
            ));
        }
        atomic_write_with_fallback(&self.paths.upgrade_state_path(), &json(record)?)
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn temp() -> PrivateDirectory {
        PrivateDirectory::new(
            std::env::temp_dir().join(format!("saltnote-recovery-test-{}", new_ulid())),
        )
        .unwrap()
    }
    fn fixture(root: &Path) -> (String, String) {
        let vault = VaultStore::open(root, None).unwrap();
        let page = vault
            .create_page("Page", PageMode::Study, true, vec![], "Original")
            .unwrap();
        vault
            .capture_inbox_item(
                InboxKind::QuickText,
                Some("Inbox".into()),
                None,
                None,
                None,
                0,
                false,
            )
            .unwrap();
        let id = vault.device_state().device_id;
        (page.page_id, id)
    }

    #[test]
    fn legacy_inspection_is_readonly_and_future_is_blocked() {
        let dir = temp();
        let root = dir.0.join("vault");
        let (page, _) = fixture(&root);
        let paths = VaultPaths::new(&root);
        fs::remove_file(paths.vault_format_path()).unwrap();
        let before = checkpoint_files(&root).unwrap();
        let report = inspect_vault(&root).unwrap();
        assert_eq!(report.format_state, VaultFormatState::LegacyV08);
        assert_eq!(report.page_count, 1);
        assert!(report.wal_integrity.complete_frames >= 2);
        assert_eq!(
            VaultStore::open_readonly(&root)
                .unwrap()
                .get_page_snapshot(&page)
                .unwrap()
                .body_markdown,
            "Original"
        );
        assert_eq!(checkpoint_files(&root).unwrap(), before);
        fs::write(paths.vault_format_path(), br#"{"version":99}"#).unwrap();
        assert_eq!(
            inspect_vault(&root).unwrap().format_state,
            VaultFormatState::UnknownFuture { version: 99 }
        );
        assert!(matches!(
            VaultStore::open(&root, None),
            Err(SaltError::UnsupportedFormat(_))
        ));
    }

    #[test]
    fn partial_frame_is_preserved_before_truncation() {
        let dir = temp();
        let root = dir.0.join("vault");
        let (_, _) = fixture(&root);
        let paths = VaultPaths::new(&root);
        let original = fs::read(paths.wal_path()).unwrap();
        let mut broken = original.clone();
        broken.push(1);
        fs::write(paths.wal_path(), &broken).unwrap();
        assert_eq!(
            inspect_vault(&root)
                .unwrap()
                .wal_integrity
                .trailing_partial_bytes,
            1
        );
        assert_eq!(fs::read(paths.wal_path()).unwrap(), broken);
        let store = VaultStore::open(&root, None).unwrap();
        let integrity = store.wal_integrity_report();
        assert_eq!(integrity.trailing_partial_bytes, 1);
        assert_eq!(
            fs::read(integrity.forensic_copy_path.unwrap()).unwrap(),
            broken
        );
        assert_eq!(fs::read(paths.wal_path()).unwrap(), original);
    }

    #[test]
    fn corrupt_wal_payload_is_never_truncated() {
        let dir = temp();
        let root = dir.0.join("vault");
        let (page, _) = fixture(&root);
        let paths = VaultPaths::new(&root);
        let mut bytes = fs::read(paths.wal_path()).unwrap();
        let id_len = u16::from_le_bytes([bytes[0], bytes[1]]) as usize;
        bytes[6 + id_len] ^= 0xff;
        fs::write(paths.wal_path(), &bytes).unwrap();
        let report = inspect_vault(&root).unwrap();
        assert_eq!(report.wal_integrity.mid_file_corrupt_offset, Some(0));
        assert!(report.wal_integrity.blocks_sync);
        assert!(!report.wal_integrity.can_auto_migrate);
        assert!(VaultStore::open(&root, None).is_err());
        assert_eq!(fs::read(paths.wal_path()).unwrap(), bytes);
        let copy = fs::read_dir(paths.local_dir().join("forensics"))
            .unwrap()
            .next()
            .unwrap()
            .unwrap()
            .path();
        assert_eq!(fs::read(copy).unwrap(), bytes);
        let readonly = VaultStore::open_readonly(&root).unwrap();
        assert!(readonly.update_page_body(&page, "blocked").is_err());
    }

    #[test]
    fn corrupt_length_before_later_valid_frame_is_not_a_partial_tail() {
        let dir = temp();
        let root = dir.0.join("vault");
        fixture(&root);
        let wal = VaultPaths::new(&root).wal_path();
        let mut data = fs::read(&wal).unwrap();
        let id_len = u16::from_le_bytes([data[0], data[1]]) as usize;
        data[2 + id_len..6 + id_len].copy_from_slice(&u32::MAX.to_le_bytes());
        fs::write(&wal, &data).unwrap();
        let report = inspect_vault(&root).unwrap();
        assert_eq!(report.wal_integrity.mid_file_corrupt_offset, Some(0));
        assert_eq!(report.wal_integrity.trailing_partial_bytes, 0);
        assert!(VaultStore::open(&root, None).is_err());
        assert_eq!(fs::read(&wal).unwrap(), data);
    }

    #[test]
    fn failed_remote_write_never_publishes_or_advances_manifest_watermark() {
        let dir = temp();
        let source = VaultStore::open(dir.0.join("source"), None).unwrap();
        let page = source
            .create_page("Remote", PageMode::Study, false, vec![], "Durable")
            .unwrap();
        let delta = source.flush_page_delta(&page.page_id).unwrap().unwrap();
        let dev = source.device_state().device_id;
        let packet =
            fs::read(source.paths().device_deltas_dir(&dev).join(&delta.filename)).unwrap();
        let dest = dir.0.join("dest");
        {
            let target = VaultStore::open(&dest, None).unwrap();
            let blocker = target.paths().device_deltas_dir(&dev);
            fs::write(&blocker, b"cannot create delta dir").unwrap();
            let mut events = target.subscribe();
            assert!(target
                .import_remote_delta(&packet, &dev, delta.seq)
                .is_err());
            assert!(target.list_pages().is_empty());
            assert!(target.device_state().peer_watermarks.is_empty());
            assert!(events.try_recv().is_err());
            fs::remove_file(blocker).unwrap();
            target
                .import_remote_delta(&packet, &dev, delta.seq)
                .unwrap();
            assert_eq!(target.device_state().peer_watermarks[&dev], delta.seq);
            assert_eq!(
                target.compute_page_state_hash(&page.page_id).unwrap(),
                source.compute_page_state_hash(&page.page_id).unwrap()
            );
        }
        let target = VaultStore::open(&dest, None).unwrap();
        assert_eq!(
            target
                .get_page_snapshot(&page.page_id)
                .unwrap()
                .body_markdown,
            "Durable"
        );
        assert_eq!(target.device_state().peer_watermarks[&dev], delta.seq);
    }

    #[test]
    fn maintenance_exclusive_waits_for_writes_and_blocks_new_writers() {
        use std::sync::mpsc;
        use std::time::Duration;
        let dir = temp();
        let root = dir.0.join("vault");
        let store = VaultStore::open(&root, None).unwrap();
        assert!(VaultStore::open(&root, None).is_err());
        std::thread::scope(|scope| {
            let maintenance = store.maintenance_lock().unwrap();
            let (tx, rx) = mpsc::channel();
            let store_ref = &store;
            scope.spawn(move || {
                let result =
                    store_ref.create_page("Queued", PageMode::Study, false, vec![], "After backup");
                tx.send(result).unwrap();
            });
            assert!(rx.recv_timeout(Duration::from_millis(30)).is_err());
            drop(maintenance);
            assert!(rx.recv_timeout(Duration::from_secs(2)).unwrap().is_ok());
        });
    }

    #[cfg(unix)]
    #[test]
    fn impossible_space_requirement_returns_stable_error() {
        let dir = temp();
        assert!(matches!(
            require_space(&dir.0, u64::MAX),
            Err(SaltError::InsufficientSpace { .. })
        ));
    }

    #[test]
    fn checkpoint_verify_rollback_and_source_integrity() {
        let dir = temp();
        let root = dir.0.join("vault");
        let (page, device) = fixture(&root);
        let checkpoint = dir.0.join("checkpoint");
        let info = create_upgrade_checkpoint(&root, &checkpoint).unwrap();
        assert!(info.verified_readonly);
        assert_eq!(
            verify_upgrade_checkpoint(&checkpoint)
                .unwrap()
                .manifest_sha256,
            info.manifest_sha256
        );
        {
            let vault = VaultStore::open(&root, None).unwrap();
            vault.update_page_body(&page, "Changed").unwrap();
            assert!(rollback_upgrade_checkpoint(&root, &checkpoint).is_err());
        }
        rollback_upgrade_checkpoint(&root, &checkpoint).unwrap();
        let vault = VaultStore::open(&root, None).unwrap();
        assert_eq!(vault.device_state().device_id, device);
        assert_eq!(
            vault.get_page_snapshot(&page).unwrap().body_markdown,
            "Original"
        );
        fs::write(
            checkpoint.join("vault/.saltnote/local/wal.bin"),
            b"tampered",
        )
        .unwrap();
        assert!(verify_upgrade_checkpoint(&checkpoint).is_err());
    }

    #[test]
    fn baseline_cold_reopen_preserves_hashes_and_new_identity() {
        let dir = temp();
        let root = dir.0.join("old");
        let (page, device) = fixture(&root);
        let old = VaultStore::open_readonly(&root).unwrap();
        let target = dir.0.join("new");
        let hashes = old.compute_vault_logical_hashes().unwrap();
        let restored_id;
        {
            let store = VaultStore::open(&target, None).unwrap();
            restored_id = store.device_state().device_id;
            store
                .install_restored_snapshot(
                    &old.export_root_snapshot_bytes().unwrap(),
                    [(page.clone(), old.export_page_snapshot_bytes(&page).unwrap())],
                )
                .unwrap();
            assert_eq!(store.compute_vault_logical_hashes().unwrap(), hashes);
        }
        let store = VaultStore::open(&target, None).unwrap();
        assert_ne!(restored_id, device);
        assert_eq!(store.device_state().device_id, restored_id);
        assert_eq!(store.compute_vault_logical_hashes().unwrap(), hashes);
        assert_eq!(
            store
                .load_manifest(&restored_id)
                .unwrap()
                .unwrap()
                .deltas
                .len(),
            2
        );
    }

    #[test]
    fn portable_config_omits_secrets_and_disables_automatic_sync() {
        let dir = temp();
        let source = VaultStore::open(dir.0.join("source"), None).unwrap();
        let mut router = source.load_router_config().unwrap();
        router.providers[0].api_key_ref = "vault://private-handle".into();
        router.providers[0].base_url = "https://user:secret@example.com".into();
        source.save_router_config(&router).unwrap();
        let portable = source.export_portable_config().unwrap();
        assert!(!serde_json::to_string(&portable).unwrap().contains("secret"));
        assert!(portable
            .router_models
            .iter()
            .all(|m| m.needs_review && m.provider.api_key_ref.is_empty()));
        let new = VaultStore::open(dir.0.join("new"), None).unwrap();
        new.apply_portable_config(&portable).unwrap();
        assert_eq!(
            new.load_router_config().unwrap().providers[0].id,
            router.providers[0].id
        );
        assert!(!new.load_webdav_config().unwrap().enabled);
        assert!(!new.load_sync_prefs().auto_sync_on_edit);
    }

    #[test]
    fn available_disk_bytes_reports_space_for_existing_and_child_paths() {
        let dir = temp();
        let existing = available_disk_bytes(&dir.0);
        assert!(existing.is_some_and(|bytes| bytes > 0));
        let non_existent_child = dir.0.join("nested").join("future_vault");
        let child = available_disk_bytes(&non_existent_child);
        assert!(child.is_some_and(|bytes| bytes > 0));
    }
}
