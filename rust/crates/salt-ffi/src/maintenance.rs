//! Standalone recovery and active-vault maintenance APIs.
use super::{FfiError, SaltEngine};
use parking_lot::Mutex;
use salt_backup::{
    extract_backup_archive, publish_archive, sha256_reader, verify_backup_archive,
    BackupArchiveWriter, BackupLimits, BackupTempDir,
};
use salt_crdt::{
    create_upgrade_checkpoint, inspect_vault,
    recovery::{reject_inside_vault, require_space, resolved_path},
    rollback_upgrade_checkpoint, validate_safe_asset_rel_path, VaultStore,
};
use salt_intel::IntelEngine;
use salt_types::*;
use salt_workflow::WorkflowStore;
use serde::Serialize;
use std::{
    collections::{BTreeMap, BTreeSet},
    fs::{self, File, OpenOptions},
    io::{self, Write},
    path::{Path, PathBuf},
    sync::{atomic::AtomicBool, Arc},
    time::Instant,
};

const ROOT_ENTRY: &str = "root/snapshot.loro";
const CONFIG_ENTRY: &str = "portable/config.json";
const WORKFLOW_ENTRY: &str = "portable/workflows/bundle.json";
const HISTORY_ENTRY: &str = "portable/history/bundle.json";
const ASSET_ENTRY: &str = "portable/assets.json";
const LOCAL_LINK_ENTRY: &str = "portable/local_links.json";
const LAST_BACKUP: &str = "last_verified_backup.json";
const RESTORE_MARKER: &str = "restore_verified.json";

fn verification(e: impl std::fmt::Display) -> SaltError {
    SaltError::VerificationFailed(e.to_string())
}
fn write_error(e: impl std::fmt::Display) -> SaltError {
    SaltError::WriteFailed(e.to_string())
}
fn encode<T: Serialize>(value: &T) -> SaltResult<Vec<u8>> {
    serde_json::to_vec(value).map_err(write_error)
}
fn decode<T: serde::de::DeserializeOwned>(bytes: &[u8]) -> SaltResult<T> {
    serde_json::from_slice(bytes).map_err(verification)
}
fn read_json<T: serde::de::DeserializeOwned>(path: &Path) -> SaltResult<T> {
    decode(&fs::read(path).map_err(verification)?)
}
fn result_json<T: Serialize>(value: &T) -> Result<String, FfiError> {
    serde_json::to_string(value).map_err(|e| write_error(e).into())
}
fn clean_platform_path(path: &Path) -> String {
    let raw = path.to_string_lossy();
    #[cfg(windows)]
    {
        if raw.len() >= 8 && raw[..8].eq_ignore_ascii_case(r"\\?\UNC\") {
            return format!(r"\\{}", &raw[8..]);
        }
        if let Some(stripped) = raw.strip_prefix(r"\\?\") {
            let bytes = stripped.as_bytes();
            let has_drive_prefix = bytes.first().is_some_and(u8::is_ascii_alphabetic)
                && bytes.get(1) == Some(&b':')
                && (bytes.len() == 2 || matches!(bytes.get(2), Some(b'\\') | Some(b'/')));
            if has_drive_prefix {
                return stripped.to_string();
            }
        }
    }
    raw.into_owned()
}
fn write_json<T: Serialize>(path: &Path, value: &T) -> SaltResult<()> {
    let temp = path.with_extension(format!("{}.tmp", new_ulid()));
    let result = (|| {
        let mut f = OpenOptions::new()
            .create_new(true)
            .write(true)
            .open(&temp)
            .map_err(write_error)?;
        f.write_all(&encode(value)?)
            .and_then(|_| f.sync_all())
            .map_err(write_error)?;
        drop(f);
        #[cfg(windows)]
        {
            let mut last_err = None;
            for attempt in 0..5 {
                match fs::rename(&temp, path) {
                    Ok(()) => return Ok(()),
                    Err(err)
                        if err.kind() == std::io::ErrorKind::PermissionDenied
                            || matches!(err.raw_os_error(), Some(5) | Some(32) | Some(33)) =>
                    {
                        last_err = Some(err);
                        std::thread::sleep(std::time::Duration::from_millis(20 * (attempt + 1)));
                    }
                    Err(err) => return Err(write_error(err)),
                }
            }
            Err(write_error(last_err.unwrap_or_else(|| {
                std::io::Error::new(std::io::ErrorKind::PermissionDenied, "rename failed")
            })))
        }
        #[cfg(not(windows))]
        fs::rename(&temp, path).map_err(write_error)
    })();
    if result.is_err() {
        let _ = fs::remove_file(&temp);
    }
    result
}

fn file_hash(path: &Path) -> SaltResult<(u64, String)> {
    sha256_reader(&mut File::open(path).map_err(verification)?)
}
fn hash_valid(hash: &str) -> bool {
    hash.len() == 64
        && hash
            .bytes()
            .all(|b| b.is_ascii_digit() || (b'a'..=b'f').contains(&b))
}
fn object_path(hash: &str) -> SaltResult<String> {
    if !hash_valid(hash) {
        return Err(verification("Invalid object hash"));
    }
    Ok(format!("objects/{hash}"))
}
fn page_entry(id: &str) -> SaltResult<String> {
    validate_study_id(id)?;
    Ok(format!("pages/{id}/snapshot.loro"))
}

fn append_object<W: Write>(
    writer: &mut BackupArchiveWriter<W>,
    known: &mut BTreeSet<String>,
    path: &Path,
    hash: &str,
) -> SaltResult<()> {
    if known.insert(hash.into()) {
        let meta = writer.add_entry(
            &object_path(hash)?,
            &mut File::open(path).map_err(verification)?,
            true,
        )?;
        if meta.sha256 != hash {
            return Err(SaltError::SourceChanged(
                "Object changed while writing archive".into(),
            ));
        }
    }
    Ok(())
}

fn checked_asset(
    vault: &VaultStore,
    rel: &str,
    material_hashes: &BTreeMap<String, String>,
    full: bool,
) -> Result<(PathBuf, String), BackupMissingReason> {
    let path = vault
        .asset_abs_path_checked(rel)
        .map_err(|_| BackupMissingReason::AssetMissing)?;
    let canonical = fs::canonicalize(&path).map_err(|_| BackupMissingReason::AssetMissing)?;
    let assets = fs::canonicalize(vault.paths().assets_dir())
        .map_err(|_| BackupMissingReason::AssetMissing)?;
    let root =
        fs::canonicalize(&vault.paths().root).map_err(|_| BackupMissingReason::AssetMissing)?;
    if !canonical.starts_with(&assets) || !assets.starts_with(&root) || !canonical.is_file() {
        return Err(BackupMissingReason::AssetMissing);
    }
    if !full {
        return Ok((canonical, String::new()));
    }
    let (_, hash) = file_hash(&canonical).map_err(|_| BackupMissingReason::AssetMissing)?;
    let stem = path.file_stem().and_then(|s| s.to_str()).unwrap_or("");
    let name_is_hash = stem.len() == 16 && stem.bytes().all(|b| b.is_ascii_hexdigit());
    if material_hashes
        .get(rel)
        .is_some_and(|expected| expected != &hash)
        || (name_is_hash && !hash.starts_with(stem))
    {
        return Err(BackupMissingReason::AssetHashMismatch);
    }
    Ok((canonical, hash))
}

fn retained_asset_hashes(vault: &VaultStore) -> BTreeMap<String, String> {
    vault.retained_asset_hashes()
}

fn missing(kind: &str, id: &str, label: &str, reason: BackupMissingReason) -> BackupMissingItem {
    BackupMissingItem {
        kind: kind.into(),
        object_id: id.into(),
        label: label.into(),
        reason,
        detail: String::new(),
    }
}

fn create_backup(
    engine: &SaltEngine,
    destination: &Path,
    options: BackupOptions,
    passphrase: Option<&str>,
) -> SaltResult<BackupResult> {
    if options.encrypt && passphrase.is_none_or(str::is_empty) {
        return Err(SaltError::InvalidInput(
            "Encrypted backup requires a passphrase".into(),
        ));
    }
    reject_inside_vault(destination)?;
    let destination = resolved_path(destination)?;
    let parent = destination
        .parent()
        .ok_or_else(|| SaltError::InvalidInput("Invalid destination".into()))?;
    if !parent.is_dir() || destination.is_dir() {
        return Err(SaltError::InvalidInput("Invalid backup destination".into()));
    }
    let _maintenance = engine.vault.maintenance_lock()?;
    let vault = &engine.vault;
    let inspection = inspect_vault(&vault.paths().root)?;
    if !inspection.blocking_errors.is_empty() {
        return Err(verification("Vault failed backup preflight"));
    }
    let include_history = !matches!(
        options.scope,
        BackupScope::Custom {
            include_history: false,
            ..
        }
    );
    require_space(parent, inspection.estimated_vault_bytes.saturating_mul(2))?;
    salt_backup::cleanup_stale_temps(parent, ".saltnote-backup-")?;
    let temp = BackupTempDir::new(parent, ".saltnote-backup-")?;
    let path = temp.path().join("backup.saltbackup");
    let password = if options.encrypt { passphrase } else { None };
    let mut writer = BackupArchiveWriter::new(
        File::create(&path).map_err(write_error)?,
        password,
        options.compress,
        BackupLimits::default(),
        Arc::new(AtomicBool::new(false)),
    )?;
    let (root_hash, page_hashes) = vault.compute_vault_logical_hashes()?;
    let mut manifest = BackupManifest {
        scope: options.scope.clone(),
        root_state_hash: root_hash,
        page_state_hashes: page_hashes,
        required_components: vec![
            "root".into(),
            "pages".into(),
            "objects".into(),
            "portable/config".into(),
            "portable/workflows".into(),
        ],
        ..Default::default()
    };
    writer.add_bytes(ROOT_ENTRY, &vault.export_root_snapshot_bytes()?, true)?;
    for id in vault.list_all_page_ids_including_deleted() {
        let meta = vault.get_page_meta(&id)?;
        manifest.contains_private |= meta.is_private;
        manifest.page_count += 1;
        if meta.is_deleted {
            manifest.deleted_page_count += 1;
        } else {
            manifest.active_page_count += 1;
        }
        writer.add_bytes(
            &page_entry(&id)?,
            &vault.export_page_snapshot_bytes(&id)?,
            true,
        )?;
    }
    manifest.contains_private |= vault.contains_private_retained_content();
    let mut objects = BTreeSet::new();
    let mut assets = BTreeMap::new();
    let material_hashes = retained_asset_hashes(vault);
    for rel in vault.collect_referenced_assets_with_retention(AssetRetentionScope::FullRetention) {
        match checked_asset(vault, &rel, &material_hashes, true) {
            Ok((path, hash)) => {
                append_object(&mut writer, &mut objects, &path, &hash)?;
                assets.insert(rel, hash);
                manifest.asset_count += 1;
            }
            Err(reason) => {
                manifest.is_complete = false;
                manifest
                    .missing_items
                    .push(missing("asset", &rel, &rel, reason));
            }
        }
    }
    writer.add_bytes(ASSET_ENTRY, &encode(&assets)?, true)?;
    let include_links = matches!(
        options.scope,
        BackupScope::Full
            | BackupScope::Custom {
                include_local_links: true,
                ..
            }
    );
    let mut local_links = BTreeMap::new();
    for material in vault
        .all_retained_materials()
        .into_iter()
        .filter(|m| m.storage_mode == MaterialStorageMode::LocalLink)
    {
        let selected = include_links
            && options
                .include_local_link_material_ids
                .contains(&material.material_id);
        let mut reason = BackupMissingReason::LocalLinkUnbundled;
        if selected {
            reason = BackupMissingReason::LocalLinkMissing;
            if let Some(binding) = vault.get_local_material_binding(&material.material_id)? {
                let source = Path::new(&binding.local_uri_or_path);
                if source.is_file() {
                    let (_, hash) = file_hash(source)?;
                    if material.asset_hash.as_ref().is_none_or(|h| h == &hash) {
                        append_object(&mut writer, &mut objects, source, &hash)?;
                        local_links.insert(material.material_id.clone(), hash);
                        continue;
                    }
                    reason = BackupMissingReason::AssetHashMismatch;
                }
            }
            manifest.is_complete = false;
        }
        manifest.missing_items.push(missing(
            "local_link",
            &material.material_id,
            &material.title,
            reason,
        ));
    }
    writer.add_bytes(LOCAL_LINK_ENTRY, &encode(&local_links)?, false)?;
    writer.add_bytes(
        CONFIG_ENTRY,
        &encode(&vault.export_portable_config()?)?,
        true,
    )?;
    let (mut bundle, snapshots) = engine.workflows.export_portable_bundle(vault)?;
    if matches!(
        options.scope,
        BackupScope::Custom {
            include_drafts: false,
            ..
        }
    ) {
        bundle
            .workflow_runs
            .retain(|r| r.run.status == RunStatus::Committed);
        bundle
            .recall_attempts
            .retain(|r| r.phase == RecallPhase::Saved);
        bundle.recall_strokes.retain(|s| {
            bundle
                .recall_attempts
                .iter()
                .any(|r| r.attempt_id == s.attempt_id)
        });
    } else {
        manifest.draft_count = bundle
            .workflow_runs
            .iter()
            .filter(|r| r.run.status != RunStatus::Committed)
            .count() as u32
            + bundle
                .recall_attempts
                .iter()
                .filter(|a| a.phase != RecallPhase::Saved)
                .count() as u32;
        for (hash, path) in snapshots {
            if hash_valid(&hash) && file_hash(&path).is_ok_and(|(_, actual)| actual == hash) {
                append_object(&mut writer, &mut objects, &path, &hash)?;
            } else {
                manifest.is_complete = false;
                for run in bundle
                    .workflow_runs
                    .iter()
                    .filter(|r| r.snapshot_sha256.as_deref() == Some(&hash))
                {
                    manifest.missing_items.push(missing(
                        "workflow",
                        &run.run_id,
                        "",
                        BackupMissingReason::DraftSnapshotCorrupt,
                    ));
                }
            }
        }
    }
    manifest.contains_private |= bundle.recall_attempts.iter().any(|r| r.source_is_private)
        || bundle.workflow_runs.iter().any(|r| r.run.source_is_private);
    manifest.exam_count = bundle
        .exams
        .iter()
        .filter(|v| v.get("kind").and_then(|k| k.as_str()) == Some("attempt"))
        .count() as u32;
    writer.add_bytes(WORKFLOW_ENTRY, &encode(&bundle)?, true)?;
    if include_history {
        let (mut hist_bundle, hist_blobs) = engine.history.export_portable_history()?;
        let blob_map: BTreeMap<String, PathBuf> = hist_blobs.into_iter().collect();
        let mut valid_entries = Vec::with_capacity(hist_bundle.entries.len());
        let mut kept_version_ids = BTreeSet::new();
        for entry in hist_bundle.entries {
            let hash = &entry.payload_sha256;
            match blob_map.get(hash).filter(|p| p.is_file()) {
                Some(blob_path)
                    if hash_valid(hash)
                        && file_hash(blob_path).is_ok_and(|(_, actual)| actual == *hash) =>
                {
                    append_object(&mut writer, &mut objects, blob_path, hash)?;
                    kept_version_ids.insert(entry.version_id.clone());
                    valid_entries.push(entry);
                }
                Some(_) => {
                    manifest.is_complete = false;
                    manifest.missing_items.push(missing(
                        "history",
                        &entry.version_id,
                        &entry.object_id,
                        BackupMissingReason::AssetHashMismatch,
                    ));
                }
                None => {
                    manifest.is_complete = false;
                    manifest.missing_items.push(missing(
                        "history",
                        &entry.version_id,
                        &entry.object_id,
                        BackupMissingReason::AssetMissing,
                    ));
                }
            }
        }
        hist_bundle.entries = valid_entries;
        hist_bundle
            .entry_assets
            .retain(|vid, _| kept_version_ids.contains(vid));
        manifest.history_entry_count = hist_bundle.entries.len() as u32;
        manifest.contains_private |= hist_bundle.entries.iter().any(|e| e.captured_private);
        writer.add_bytes(HISTORY_ENTRY, &encode(&hist_bundle)?, false)?;
    }
    if !manifest.is_complete && !options.allow_incomplete_rescue {
        return Err(verification(
            "Backup has missing or corrupt required objects",
        ));
    }
    let (file, _) = writer.finish(manifest)?;
    file.sync_all().map_err(write_error)?;
    drop(file);
    let verified = verify_backup_archive(
        &path,
        password,
        BackupLimits::default(),
        &AtomicBool::new(false),
    )?;
    publish_archive(&path, &destination)?;
    let verified_at = now_utc_ms();
    let mut warnings = verified.warnings;
    if verified.manifest.is_complete
        && write_json(&vault.paths().local_dir().join(LAST_BACKUP), &verified_at).is_err()
    {
        warnings.push("Archive verified; last verified backup timestamp could not be saved".into());
    }
    Ok(BackupResult {
        archive_path: clean_platform_path(&destination),
        archive_size_bytes: verified.archive_size_bytes,
        archive_sha256: verified.archive_sha256,
        status: if verified.manifest.is_complete {
            BackupVerificationStatus::Verified
        } else {
            BackupVerificationStatus::Incomplete
        },
        manifest: verified.manifest,
        verified_at_utc: Some(verified_at),
        warnings,
    })
}

struct VerifiedRestore {
    directory: BackupTempDir,
    result: RestoreStageResult,
    manifest: BackupManifest,
    assets: BTreeMap<String, String>,
    bundle: PortableWorkflowBundle,
    archive_path: PathBuf,
}

#[derive(uniffi::Object)]
pub struct VaultRecoveryService {
    verified: Mutex<BTreeMap<String, VerifiedRestore>>,
}

#[uniffi::export]
impl VaultRecoveryService {
    #[uniffi::constructor]
    pub fn new() -> Arc<Self> {
        let _ = salt_backup::cleanup_stale_temps(std::env::temp_dir(), "saltnote-verify-");
        Arc::new(Self {
            verified: Mutex::new(BTreeMap::new()),
        })
    }

    pub fn inspect_vault_json(&self, vault_path: String) -> Result<String, FfiError> {
        result_json(&inspect_vault(Path::new(&vault_path))?)
    }
    pub fn create_upgrade_checkpoint_json(
        &self,
        vault_path: String,
        checkpoint_dir: String,
    ) -> Result<String, FfiError> {
        result_json(&create_upgrade_checkpoint(
            Path::new(&vault_path),
            Path::new(&checkpoint_dir),
        )?)
    }
    pub fn rollback_upgrade_checkpoint_json(
        &self,
        vault_path: String,
        checkpoint_dir: String,
    ) -> Result<String, FfiError> {
        result_json(&rollback_upgrade_checkpoint(
            Path::new(&vault_path),
            Path::new(&checkpoint_dir),
        )?)
    }
    pub fn verify_backup_json(
        &self,
        archive_path: String,
        passphrase: Option<String>,
    ) -> Result<String, FfiError> {
        result_json(&verify_backup_archive(
            archive_path,
            passphrase.as_deref(),
            BackupLimits::default(),
            &AtomicBool::new(false),
        )?)
    }

    pub fn stage_restore_json(
        &self,
        archive_path: String,
        passphrase: Option<String>,
        staging_parent_dir: String,
        device_name: String,
    ) -> Result<String, FfiError> {
        let result = stage_restore(
            Path::new(&archive_path),
            passphrase.as_deref(),
            Path::new(&staging_parent_dir),
            device_name,
        )?;
        let json = result_json(&result.result)?;
        self.verified
            .lock()
            .insert(result.result.restore_id.clone(), result);
        Ok(json)
    }

    pub fn activate_restore_json(
        &self,
        restore_id: String,
        final_dir: String,
    ) -> Result<String, FfiError> {
        let mut records = self.verified.lock();
        let verified = records
            .get_mut(&restore_id)
            .ok_or_else(|| verification("Unknown or unverified restore ID"))?;
        let staged = verified.directory.path().to_path_buf();
        let final_dir = Path::new(&final_dir);
        reject_inside_vault(final_dir)?;
        let final_dir = resolved_path(final_dir)?;
        if (final_dir.exists()
            && (!final_dir.is_dir()
                || fs::read_dir(&final_dir)
                    .map_err(write_error)?
                    .next()
                    .is_some()))
            || !final_dir.parent().is_some_and(Path::is_dir)
        {
            return Err(SaltError::InvalidInput(
                "Activation requires a new directory with an existing parent".into(),
            )
            .into());
        }
        if file_hash(&verified.archive_path)?.1 != verified.result.archive_sha256 {
            return Err(SaltError::SourceChanged("Verified archive changed".into()).into());
        }
        let marker: RestoreStageResult =
            read_json(&staged.join(".saltnote/local").join(RESTORE_MARKER))?;
        if marker.restore_id != restore_id
            || marker.archive_sha256 != verified.result.archive_sha256
            || !marker.cold_reopen_verified
        {
            return Err(verification("Staged restore marker mismatch").into());
        }
        // Recheck staged persisted data before activation. All writable handles are dropped before rename.
        verify_cold_reopen(
            &staged,
            &verified.result.new_device_id,
            &verified.manifest,
            &verified.assets,
            &verified.bundle,
        )?;
        verified.directory.activate(&final_dir)?;
        let result = RestoreActivationResult {
            restore_id: restore_id.clone(),
            activated_dir: clean_platform_path(&final_dir),
            new_device_id: verified.result.new_device_id.clone(),
            sync_disabled_by_default: true,
            warnings: verified.result.warnings.clone(),
        };
        records.remove(&restore_id);
        result_json(&result)
    }
}

fn allowed_entry(meta: &BackupEntryMeta) -> SaltResult<()> {
    if [
        ROOT_ENTRY,
        CONFIG_ENTRY,
        WORKFLOW_ENTRY,
        HISTORY_ENTRY,
        ASSET_ENTRY,
        LOCAL_LINK_ENTRY,
    ]
    .contains(&meta.path.as_str())
    {
        return Ok(());
    }
    if let Some(hash) = meta.path.strip_prefix("objects/") {
        if hash_valid(hash) && hash == meta.sha256 {
            return Ok(());
        }
    }
    if let Some(id) = meta
        .path
        .strip_prefix("pages/")
        .and_then(|path| path.strip_suffix("/snapshot.loro"))
    {
        validate_study_id(id)?;
        return Ok(());
    }
    Err(verification("Unsupported archive entry"))
}

fn stage_restore(
    archive: &Path,
    password: Option<&str>,
    parent: &Path,
    device_name: String,
) -> SaltResult<VerifiedRestore> {
    reject_inside_vault(parent)?;
    let parent = resolved_path(parent)?;
    if !parent.is_dir() {
        return Err(SaltError::InvalidInput(
            "Staging parent must be an existing directory".into(),
        ));
    }
    let archive_path = fs::canonicalize(archive).map_err(verification)?;
    let cancel = AtomicBool::new(false);
    let limits = BackupLimits::default();
    let first = verify_backup_archive(&archive_path, password, limits, &cancel)?;
    if !first.manifest.is_complete {
        return Err(verification(
            "Incomplete rescue archive cannot be activated",
        ));
    }
    require_space(
        &parent,
        first
            .estimated_restore_bytes
            .saturating_mul(4)
            .saturating_add(first.archive_size_bytes),
    )?;
    salt_backup::cleanup_stale_temps(&parent, ".saltnote-unpack-")?;
    salt_backup::cleanup_stale_temps(&parent, ".saltnote-restore-")?;
    let unpack = BackupTempDir::new(&parent, ".saltnote-unpack-")?;
    let verified =
        extract_backup_archive(&archive_path, password, limits, &cancel, |meta, reader| {
            allowed_entry(meta)?;
            let out = unpack.path().join(&meta.path);
            fs::create_dir_all(out.parent().unwrap()).map_err(write_error)?;
            let mut file = OpenOptions::new()
                .create_new(true)
                .write(true)
                .open(out)
                .map_err(write_error)?;
            io::copy(reader, &mut file).map_err(write_error)?;
            file.sync_all().map_err(write_error)
        })?;
    if first.archive_sha256 != verified.archive_sha256 {
        return Err(SaltError::SourceChanged(
            "Archive changed during restore".into(),
        ));
    }
    let manifest = verified.manifest;
    let assets: BTreeMap<String, String> = read_json(&unpack.path().join(ASSET_ENTRY))?;
    let config: PortableConfigDto = read_json(&unpack.path().join(CONFIG_ENTRY))?;
    let bundle: PortableWorkflowBundle = read_json(&unpack.path().join(WORKFLOW_ENTRY))?;
    let links: BTreeMap<String, String> = if unpack.path().join(LOCAL_LINK_ENTRY).exists() {
        read_json(&unpack.path().join(LOCAL_LINK_ENTRY))?
    } else {
        BTreeMap::new()
    };
    if assets.len() != manifest.asset_count as usize
        || manifest.page_count as usize != manifest.page_state_hashes.len()
        || manifest.active_page_count + manifest.deleted_page_count != manifest.page_count
    {
        return Err(verification("Manifest object count mismatch"));
    }
    let expected_pages: BTreeSet<_> = manifest
        .page_state_hashes
        .keys()
        .map(|id| page_entry(id))
        .collect::<SaltResult<_>>()?;
    let actual_pages: BTreeSet<_> = manifest
        .entries
        .iter()
        .filter(|e| e.path.starts_with("pages/"))
        .map(|e| e.path.clone())
        .collect();
    if expected_pages != actual_pages {
        return Err(verification("Manifest page set mismatch"));
    }
    let source_drafts = bundle
        .workflow_runs
        .iter()
        .filter(|r| r.run.status != RunStatus::Committed)
        .count()
        + bundle
            .recall_attempts
            .iter()
            .filter(|r| r.phase != RecallPhase::Saved)
            .count();
    if source_drafts != manifest.draft_count as usize {
        return Err(verification("Manifest draft count mismatch"));
    }
    let stage = BackupTempDir::new(&parent, ".saltnote-restore-")?;
    let new_device_id;
    let mut warnings = verified.warnings;
    let normalized_bundle;
    {
        let vault = VaultStore::open(stage.path(), Some(device_name))?;
        new_device_id = vault.device_state().device_id;
        let root = fs::read(unpack.path().join(ROOT_ENTRY)).map_err(verification)?;
        vault.install_restored_snapshot_fallible(
            &root,
            manifest.page_state_hashes.keys().map(|id| {
                let bytes = fs::read(unpack.path().join(page_entry(id)?)).map_err(verification)?;
                Ok((id.as_str(), bytes))
            }),
        )?;
        for (rel, hash) in &assets {
            validate_safe_asset_rel_path(rel)?;
            let source = unpack.path().join(object_path(hash)?);
            let destination = vault.asset_abs_path_checked(rel)?;
            fs::create_dir_all(destination.parent().unwrap()).map_err(write_error)?;
            let mut src = File::open(&source).map_err(write_error)?;
            let mut dst = File::create(&destination).map_err(write_error)?;
            io::copy(&mut src, &mut dst).map_err(write_error)?;
            dst.sync_all().map_err(write_error)?;
        }
        if !links.is_empty() {
            let dir = vault.paths().local_dir().join("restored_local_links");
            fs::create_dir(&dir).map_err(write_error)?;
            for (id, hash) in &links {
                validate_study_id(id)?;
                let source = unpack.path().join(object_path(hash)?);
                fs::copy(source, dir.join(hash)).map_err(write_error)?;
            }
            write_json(&dir.join("bindings.json"), &links)?;
            warnings.push("Bundled local links require confirmation before binding".into());
        }
        vault.apply_portable_config(&config)?;
        let workflows = WorkflowStore::open(&vault)?;
        warnings.extend(workflows.import_portable_bundle(&vault, &bundle, &|hash| {
            object_path(hash)
                .ok()
                .and_then(|p| fs::read(unpack.path().join(p)).ok())
        })?);
        if unpack.path().join(HISTORY_ENTRY).exists() {
            let hist_bundle: PortableHistoryBundle = read_json(&unpack.path().join(HISTORY_ENTRY))?;
            let history = salt_workflow::HistoryStore::open(&vault)?;
            let imported_hist = history.import_portable_history(&hist_bundle, &|hash| {
                object_path(hash)
                    .ok()
                    .and_then(|p| fs::read(unpack.path().join(p)).ok())
            })?;
            if imported_hist != manifest.history_entry_count {
                return Err(verification("Restored history entry count mismatch"));
            }
        }
        let intel = IntelEngine::open(vault.paths().sqlite_path())?;
        intel.rebuild_from_vault(&vault)?;
        verify_contents(&vault, &workflows, &manifest, &assets, &bundle, false)?;
        normalized_bundle = workflows.export_portable_bundle(&vault)?.0;
    }
    verify_cold_reopen(
        stage.path(),
        &new_device_id,
        &manifest,
        &assets,
        &normalized_bundle,
    )?;
    let result = RestoreStageResult {
        restore_id: new_ulid(),
        staged_dir: clean_platform_path(stage.path()),
        archive_sha256: verified.archive_sha256,
        new_device_id,
        root_hash_matched: true,
        verified_page_count: manifest.page_count,
        verified_asset_count: manifest.asset_count,
        cold_reopen_verified: true,
        unbundled_local_links: manifest
            .missing_items
            .iter()
            .filter(|item| item.kind == "local_link")
            .cloned()
            .collect(),
        warnings,
    };
    write_json(
        &stage.path().join(".saltnote/local").join(RESTORE_MARKER),
        &result,
    )?;
    Ok(VerifiedRestore {
        directory: stage,
        result,
        manifest,
        assets,
        bundle: normalized_bundle,
        archive_path,
    })
}

fn verify_contents(
    vault: &VaultStore,
    workflows: &WorkflowStore,
    manifest: &BackupManifest,
    assets: &BTreeMap<String, String>,
    bundle: &PortableWorkflowBundle,
    exact_workflows: bool,
) -> SaltResult<()> {
    let (root, pages) = vault.compute_vault_logical_hashes()?;
    if root != manifest.root_state_hash || pages != manifest.page_state_hashes {
        return Err(verification("Restored logical hash mismatch"));
    }
    let active = vault.list_pages().len() as u32;
    if active != manifest.active_page_count
        || pages.len() as u32 - active != manifest.deleted_page_count
        || (vault.contains_private_retained_content() && !manifest.contains_private)
    {
        return Err(verification(
            "Restored page counts or privacy metadata mismatch",
        ));
    }
    let referenced =
        vault.collect_referenced_assets_with_retention(AssetRetentionScope::FullRetention);
    if !referenced.iter().all(|p| assets.contains_key(p)) {
        return Err(verification("Restored asset references are incomplete"));
    }
    let expected_hashes = retained_asset_hashes(vault);
    for (rel, hash) in assets {
        if checked_asset(vault, rel, &expected_hashes, true)
            .map(|(_, actual)| actual)
            .ok()
            .as_ref()
            != Some(hash)
        {
            return Err(verification("Restored asset hash mismatch"));
        }
    }
    let state = vault.device_state();
    let device_manifest = vault
        .load_manifest(&state.device_id)?
        .ok_or_else(|| verification("Missing new-device baseline manifest"))?;
    if device_manifest.latest_seq != state.last_seq
        || device_manifest.deltas.len() != pages.len() + 1
        || !state.peer_watermarks.is_empty()
    {
        return Err(verification("Invalid new-device baseline"));
    }
    let mut baseline_pages = BTreeSet::new();
    for (index, delta) in device_manifest.deltas.iter().enumerate() {
        if delta.seq != index as u64 + 1
            || salt_backup::validate_entry_name(&delta.filename).is_err()
            || delta.filename.contains('/')
            || file_hash(
                &vault
                    .paths()
                    .device_deltas_dir(&state.device_id)
                    .join(&delta.filename),
            )? != (delta.size_bytes, delta.sha256.clone())
            || !baseline_pages.insert(delta.page_id.clone())
        {
            return Err(verification("Restored baseline delta mismatch"));
        }
    }
    let expected: BTreeSet<_> = pages
        .keys()
        .cloned()
        .chain(std::iter::once(salt_crdt::VAULT_ROOT_DOC_ID.to_owned()))
        .collect();
    if baseline_pages != expected || device_manifest.device_id != state.device_id {
        return Err(verification("Restored baseline manifest page set mismatch"));
    }
    let (restored, snapshot_files) = workflows.export_portable_bundle(vault)?;
    if restored.templates.len() != bundle.templates.len()
        || restored.reader_prefs.len() != bundle.reader_prefs.len()
        || restored.workflow_runs.len() != bundle.workflow_runs.len()
        || restored.recall_attempts.len() != bundle.recall_attempts.len()
        || restored.recall_strokes.len() != bundle.recall_strokes.len()
    {
        return Err(verification("Restored workflow record count mismatch"));
    }
    if exact_workflows
        && serde_json::to_value(&restored).map_err(verification)?
            != serde_json::to_value(bundle).map_err(verification)?
    {
        return Err(verification(
            "Restored workflow content changed on cold reopen",
        ));
    }
    // The original and normalized records share all immutable template, preference,
    // and ink data, even if a run's in-flight phase is recovered.
    if serde_json::to_value(&restored.templates).map_err(verification)?
        != serde_json::to_value(&bundle.templates).map_err(verification)?
        || serde_json::to_value(&restored.reader_prefs).map_err(verification)?
            != serde_json::to_value(&bundle.reader_prefs).map_err(verification)?
        || serde_json::to_value(&restored.recall_strokes).map_err(verification)?
            != serde_json::to_value(&bundle.recall_strokes).map_err(verification)?
    {
        return Err(verification("Restored portable record mismatch"));
    }
    for (hash, path) in snapshot_files {
        if file_hash(&path)?.1 != hash {
            return Err(verification("Restored workflow snapshot mismatch"));
        }
    }
    for id in pages.keys() {
        let page = vault.get_page_snapshot(id)?;
        if !page.meta.is_deleted {
            let projection = vault.get_page_study_projection(id)?;
            for recall in projection.recalls {
                if vault.get_recall_record(id, &recall.recall_id).is_none() {
                    return Err(verification("Saved recall is unreadable"));
                }
                vault.load_recall_ink(id, &recall.recall_id)?;
            }
            for ink in projection.pdf_ink {
                vault.get_pdf_page_overlay(
                    id,
                    &ink.material_id,
                    &ink.source_hash,
                    ink.page_index,
                )?;
            }
        }
    }
    for attempt in &bundle.recall_attempts {
        workflows.load_recall_attempt(vault, &attempt.attempt_id, true)?;
    }
    let webdav = vault.load_webdav_config()?;
    let sync = vault.load_sync_prefs();
    if webdav.enabled
        || !webdav.password_key_ref.is_empty()
        || sync.lan_auto_start
        || sync.auto_sync_webdav
        || sync.auto_sync_on_capture
        || sync.auto_sync_on_edit
        || sync.mirror_webdav_after_lan
        || !vault.load_paired_peers().is_empty()
    {
        return Err(verification("Restored sync must be disabled"));
    }
    if vault
        .load_router_config()?
        .providers
        .iter()
        .any(|p| !p.api_key_ref.is_empty())
    {
        return Err(verification("Restored model credentials were not cleared"));
    }
    Ok(())
}

fn verify_cold_reopen(
    path: &Path,
    new_device_id: &str,
    manifest: &BackupManifest,
    assets: &BTreeMap<String, String>,
    bundle: &PortableWorkflowBundle,
) -> SaltResult<()> {
    let vault = VaultStore::open(path, None)?;
    if vault.device_state().device_id != new_device_id {
        return Err(verification("Restored device changed on cold reopen"));
    }
    let workflows = WorkflowStore::open(&vault)?;
    let intel = IntelEngine::open(vault.paths().sqlite_path())?;
    intel.rebuild_from_vault(&vault)?;
    verify_contents(&vault, &workflows, manifest, assets, bundle, true)
}

fn check_vault(engine: &SaltEngine, scope: VaultCheckScope) -> SaltResult<VaultCheckReport> {
    let vault = &engine.vault;
    let _maintenance = vault.maintenance_lock()?;
    let inspection = inspect_vault(&vault.paths().root)?;
    let expected = retained_asset_hashes(vault);
    let mut missing_assets = Vec::new();
    for rel in vault.collect_referenced_assets_with_retention(AssetRetentionScope::FullRetention) {
        if let Err(reason) = checked_asset(vault, &rel, &expected, scope == VaultCheckScope::Full) {
            missing_assets.push(missing("asset", &rel, &rel, reason));
        }
    }
    let mut issues = Vec::new();
    for code in inspection.blocking_errors {
        issues.push(VaultCheckIssue {
            code,
            severity: VaultCheckSeverity::Error,
            category: "integrity".into(),
            message: "Vault integrity check failed".into(),
            repairable: false,
            repair_hint: None,
        });
    }
    if !missing_assets.is_empty() {
        issues.push(VaultCheckIssue {
            code: "missing_assets".into(),
            severity: VaultCheckSeverity::Error,
            category: "assets".into(),
            message: "Required assets are missing or unreadable".into(),
            repairable: false,
            repair_hint: Some("Recover from a verified backup".into()),
        });
    }
    let index_refresh_needed = engine.intel.index_refresh_needed();
    let mut wal_integrity = inspection.wal_integrity;
    let recovered = vault.wal_integrity_report();
    if recovered.forensic_copy_path.is_some() {
        wal_integrity.forensic_copy_path = recovered.forensic_copy_path;
        wal_integrity.trailing_partial_bytes = wal_integrity
            .trailing_partial_bytes
            .max(recovered.trailing_partial_bytes);
    }
    Ok(VaultCheckReport {
        checked_at_utc: now_utc_ms(),
        vault_format_version: inspection.detected_vault_version.unwrap_or(1),
        pending_edits_hint: vault.pending_delta_count() > 0,
        pending_sync_deltas: vault.pending_delta_count(),
        last_verified_backup_utc: read_json(&vault.paths().local_dir().join(LAST_BACKUP)).ok(),
        missing_assets,
        index_refresh_needed,
        unrecovered_drafts: inspection.workflow_draft_count + inspection.recall_draft_count,
        wal_integrity,
        issues,
    })
}

#[uniffi::export]
impl SaltEngine {
    pub fn check_vault_json(&self, scope_json: String) -> Result<String, FfiError> {
        let scope = decode::<VaultCheckScope>(scope_json.as_bytes())?;
        result_json(&check_vault(self, scope)?)
    }
    pub fn rebuild_derived_indexes_json(&self) -> Result<String, FfiError> {
        {
            let _maintenance = self.vault.maintenance_lock()?;
            self.intel.rebuild_from_vault(&self.vault)?;
        }
        result_json(&check_vault(self, VaultCheckScope::Quick)?)
    }
    pub fn create_backup_json(
        &self,
        destination_path: String,
        options_json: String,
        passphrase: Option<String>,
    ) -> Result<String, FfiError> {
        let options = decode::<BackupOptions>(options_json.as_bytes())?;
        result_json(&create_backup(
            self,
            Path::new(&destination_path),
            options,
            passphrase.as_deref(),
        )?)
    }
    pub fn export_diagnostics_json(&self) -> Result<String, FfiError> {
        let start = Instant::now();
        let check = check_vault(self, VaultCheckScope::Quick)?;
        let inspection = inspect_vault(&self.vault.paths().root)?;
        let active = self.vault.list_pages().len() as u32;
        result_json(&DiagnosticReport {
            correlation_id: new_ulid(),
            generated_at_utc: now_utc_ms(),
            app_version: env!("CARGO_PKG_VERSION").into(),
            vault_format_version: check.vault_format_version,
            workflow_db_version: inspection.detected_workflow_db_version,
            history_db_version: inspection.detected_history_db_version,
            index_db_version: inspection.detected_index_db_version,
            page_count: inspection.page_count,
            active_page_count: active,
            deleted_page_count: inspection.page_count.saturating_sub(active),
            card_count: self.vault.get_all_cards_and_logs().0.len() as u32,
            asset_count: inspection.asset_count,
            error_codes: check.issues.into_iter().map(|issue| issue.code).collect(),
            check_duration_ms: start.elapsed().as_millis() as u64,
        })
    }

    // ------------------------------------------------------------------------
    // Trash & Version History UniFFI Endpoints (Section 8 & Section 11.2)
    // ------------------------------------------------------------------------

    pub fn list_trash_json(&self) -> Result<String, FfiError> {
        result_json(&self.vault.list_trash())
    }

    pub fn restore_deleted_json(
        &self,
        target_kind_json: String,
        page_id: String,
        object_id: String,
        observed_deletion_ids_json: String,
    ) -> Result<String, FfiError> {
        let target_kind: TrashTargetKind = decode(target_kind_json.as_bytes())?;
        let observed: Vec<String> = decode(observed_deletion_ids_json.as_bytes())?;
        let restored = self
            .vault
            .restore_deleted(target_kind, &page_id, &object_id, &observed)?;
        let _ = self.intel.refresh_workflow_outputs(&self.vault, &page_id);
        result_json(&restored)
    }

    pub fn delete_flashcard_with_reason(
        &self,
        page_id: String,
        card_id: String,
        reason_json: String,
    ) -> Result<(), FfiError> {
        let reason: TrashDeletionReason = decode(reason_json.as_bytes())?;
        self.vault
            .delete_card_with_reason(&page_id, &card_id, reason)?;
        let _ = self.intel.refresh_card_outputs(&self.vault, &page_id);
        Ok(())
    }

    pub fn record_version_snapshot_json(
        &self,
        page_id: String,
        object_kind_json: String,
        object_id: String,
        reason_json: String,
        label: Option<String>,
        pin: bool,
    ) -> Result<String, FfiError> {
        let object_kind: VersionObjectKind = decode(object_kind_json.as_bytes())?;
        let reason: VersionSnapshotReason = decode(reason_json.as_bytes())?;
        let entry = self.history.record_snapshot(
            &self.vault,
            &page_id,
            object_kind,
            &object_id,
            reason,
            label,
            pin,
        )?;
        result_json(&entry)
    }

    pub fn list_versions_json(
        &self,
        page_id: String,
        object_kind_json: Option<String>,
        object_id: Option<String>,
    ) -> Result<String, FfiError> {
        let kind = match object_kind_json {
            Some(raw) if !raw.trim().is_empty() => Some(decode::<VersionObjectKind>(raw.as_bytes())?),
            _ => None,
        };
        let list = self
            .history
            .list_versions(&self.vault, &page_id, kind, object_id.as_deref())?;
        result_json(&list)
    }

    pub fn preview_version_diff_json(&self, version_id: String) -> Result<String, FfiError> {
        let preview = self
            .history
            .preview_version_diff(&self.vault, &version_id)?;
        result_json(&preview)
    }

    pub fn restore_version_json(
        &self,
        version_id: String,
        mode_json: String,
        expected_current_hash: Option<String>,
    ) -> Result<String, FfiError> {
        let mode: VersionRestoreMode = decode(mode_json.as_bytes())?;
        let res = self.history.restore_version(
            &self.vault,
            &version_id,
            mode,
            expected_current_hash.as_deref(),
        )?;
        if let Some(new_pid) = &res.new_page_id {
            let _ = self.intel.refresh_workflow_outputs(&self.vault, new_pid);
        }
        result_json(&res)
    }

    pub fn pin_version_json(
        &self,
        version_id: String,
        pinned: bool,
        label: Option<String>,
    ) -> Result<String, FfiError> {
        self.history.pin_version(&version_id, pinned, label)?;
        Ok("{\"ok\":true}".into())
    }

    pub fn purge_local_history_json(&self) -> Result<String, FfiError> {
        let count = self.history.purge_unpinned_local_history()?;
        Ok(format!("{{\"purged\":{count}}}"))
    }

    pub fn check_webdav_remote_json(&self) -> Result<String, FfiError> {
        let cfg = self.vault.load_webdav_config()?;
        let client = salt_sync::WebDavSyncClient::from_config(
            &cfg,
            self.secrets.as_ref(),
            salt_sync::BackoffSchedule::default(),
        )?;
        let res = super::GLOBAL_RUNTIME
            .block_on(async { client.check_remote_compatibility(&self.vault).await })?;
        result_json(&res)
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    struct DummySecrets;
    impl crate::PlatformSecretStore for DummySecrets {
        fn get_secret(&self, _: String) -> Result<String, FfiError> {
            Ok("secret".into())
        }
    }

    #[test]
    fn m6_full_backup_preserves_history_trash_and_unfinished_exam_deadline_across_cold_reopen() {
        let dir = std::env::temp_dir().join(format!("saltnote-m6-e2e-{}", new_ulid()));
        let src_dir = dir.join("source_vault");
        let backup_file = dir.join("full.saltbackup");
        let stage_parent = dir.join("stage_parent");
        let final_dir = dir.join("restored_vault");
        fs::create_dir_all(&src_dir).unwrap();
        fs::create_dir_all(&stage_parent).unwrap();

        let (orig_device_id, orig_deadline, orig_attempt_id, deleted_page_id) = {
            let engine = SaltEngine::open(
                src_dir.to_str().unwrap().into(),
                "Device-A".into(),
                Box::new(DummySecrets),
            )
            .unwrap();
            let orig_dev = engine.vault.device_state().device_id;
            let p1: PageMeta = serde_json::from_str(
                &engine
                    .create_page("Active Study".into(), "study".into(), false, "[]".into(), "Line A".into())
                    .unwrap(),
            )
            .unwrap();
            let p2: PageMeta = serde_json::from_str(
                &engine
                    .create_page("Deleted Note".into(), "study".into(), false, "[]".into(), "Last edit before delete".into())
                    .unwrap(),
            )
            .unwrap();
            // Pin manual version on p1
            engine
                .record_version_snapshot_json(
                    p1.page_id.clone(),
                    "\"page\"".into(),
                    p1.page_id.clone(),
                    "\"manual_pin\"".into(),
                    Some("Checkpoint 1".into()),
                    true,
                )
                .unwrap();
            // Delete p2 (automatically captures PreDelete snapshot + TrashEvent!)
            engine.delete_page(p2.page_id.clone()).unwrap();

            // Start an unfinished Timed Mock exam with a real deadline
            let paper = ExamPaper {
                paper_id: "paper_unfinished".into(),
                revision: 0,
                title: "Timed Exam".into(),
                source_scope_json: "[]".into(),
                seed: 7,
                time_limit_s: Some(3600),
                items: vec![ExamItem {
                    item_id: "q1".into(),
                    item_type: ExamItemType::ShortAnswer,
                    prompt: "Define idempotency".into(),
                    options: vec![],
                    max_points_milli: 20_000,
                    evidence_ids: vec![],
                    origin: None,
                    fill_blank_config: None,
                }],
                keys: vec![ExamKey {
                    item_id: "q1".into(),
                    accepted_answers: vec![],
                    correct_option_ids: vec![],
                    rubric: vec![],
                    explanation: "Repeating yields same result".into(),
                }],
                evidences: vec![],
                reusable: false,
                created_at_utc: 0,
                updated_at_utc: 0,
            };
            let saved_paper: ExamPaper = serde_json::from_str(
                &engine
                    .save_exam_paper_json(serde_json::to_string(&paper).unwrap(), None)
                    .unwrap(),
            )
            .unwrap();
            let started: ExamAnsweringView = serde_json::from_str(
                &engine
                    .start_exam_json(
                        saved_paper.paper_id,
                        saved_paper.revision,
                        p1.page_id.clone(),
                        "\"timed_mock\"".into(),
                        "[]".into(),
                        None,
                        "op_unfinished_1".into(),
                    )
                    .unwrap(),
            )
            .unwrap();
            let dl = started.attempt.deadline_utc.unwrap();

            // Create encrypted full backup
            let backup_res: BackupResult = serde_json::from_str(
                &engine
                    .create_backup_json(
                        backup_file.to_str().unwrap().into(),
                        serde_json::to_string(&BackupOptions::default()).unwrap(),
                        Some("strong-passphrase-123".into()),
                    )
                    .unwrap(),
            )
            .unwrap();
            assert_eq!(backup_res.status, BackupVerificationStatus::Verified);
            assert!(backup_res.manifest.history_entry_count >= 2);
            assert_eq!(backup_res.manifest.exam_count, 1);
            assert_eq!(backup_res.manifest.deleted_page_count, 1);

            (orig_dev, dl, started.attempt.attempt_id, p2.page_id)
        };

        // Restore via standalone VaultRecoveryService (before opening any SaltEngine)
        let recovery = VaultRecoveryService::new();
        let staged: RestoreStageResult = serde_json::from_str(
            &recovery
                .stage_restore_json(
                    backup_file.to_str().unwrap().into(),
                    Some("strong-passphrase-123".into()),
                    stage_parent.to_str().unwrap().into(),
                    "Device-B".into(),
                )
                .unwrap(),
        )
        .unwrap();
        assert!(staged.cold_reopen_verified);
        assert_ne!(staged.new_device_id, orig_device_id);

        let activated: RestoreActivationResult = serde_json::from_str(
            &recovery
                .activate_restore_json(staged.restore_id, final_dir.to_str().unwrap().into())
                .unwrap(),
        )
        .unwrap();
        assert!(activated.sync_disabled_by_default);

        // Cold open restored vault and verify EVERYTHING!
        let restored = SaltEngine::open(
            final_dir.to_str().unwrap().into(),
            "Device-B".into(),
            Box::new(DummySecrets),
        )
        .unwrap();
        assert!(restored.vault.has_unreviewed_restored_config());

        // Unfinished timed exam still has EXACT original deadline (not reset!)
        let ans_view: ExamAnsweringView = serde_json::from_str(
            &restored
                .load_exam_answering_json(orig_attempt_id, None)
                .unwrap(),
        )
        .unwrap();
        assert_eq!(ans_view.attempt.deadline_utc, Some(orig_deadline));

        // Trash contains deleted page & can be restored with its last edit intact!
        let trash: Vec<TrashItemSummary> =
            serde_json::from_str(&restored.list_trash_json().unwrap()).unwrap();
        let del_item = trash
            .iter()
            .find(|t| t.target_kind == TrashTargetKind::Page && t.page_id == deleted_page_id)
            .expect("Deleted page must be in restored trash");
        let versions: Vec<VersionHistoryEntry> = serde_json::from_str(
            &restored
                .list_versions_json(deleted_page_id.clone(), None, None)
                .unwrap(),
        )
        .unwrap();
        assert!(!versions.is_empty(), "PreDelete history snapshot must survive backup & restore!");
        restored
            .restore_deleted_json(
                "\"page\"".into(),
                deleted_page_id.clone(),
                deleted_page_id.clone(),
                serde_json::to_string(&del_item.active_deletion_ids).unwrap(),
            )
            .unwrap();
        let snap = restored.vault.get_page_snapshot(&deleted_page_id).unwrap();
        assert_eq!(snap.body_markdown, "Last edit before delete");

        drop(restored);
        let _ = fs::remove_dir_all(&dir);
    }

    #[test]
    fn clean_platform_path_handles_drive_unc_and_volume_paths() {
        #[cfg(windows)]
        {
            assert_eq!(
                clean_platform_path(Path::new(r"\\?\C:\Users\Salt\vault")),
                r"C:\Users\Salt\vault"
            );
            assert_eq!(
                clean_platform_path(Path::new(r"\\?\UNC\server\share\vault")),
                r"\\server\share\vault"
            );
            assert_eq!(
                clean_platform_path(Path::new(r"\\?\unc\server\share\vault")),
                r"\\server\share\vault"
            );
            assert_eq!(
                clean_platform_path(Path::new(r"\\?\Volume{1234-5678}\vault")),
                r"\\?\Volume{1234-5678}\vault"
            );
        }
        assert_eq!(clean_platform_path(Path::new("/tmp/vault")), "/tmp/vault");
    }

    #[test]
    fn missing_history_blob_blocks_verified_backup_and_rescue_restores_cleanly() {
        let dir = std::env::temp_dir().join(format!("saltnote-hist-missing-{}", new_ulid()));
        let vault_dir = dir.join("vault");
        let backup_strict = dir.join("strict.saltbackup");
        let backup_rescue = dir.join("rescue.saltbackup");
        let stage_parent = dir.join("stage");
        fs::create_dir_all(&stage_parent).unwrap();

        let engine = SaltEngine::open(
            vault_dir.to_str().unwrap().into(),
            "Device-A".into(),
            Box::new(DummySecrets),
        )
        .unwrap();
        let page: PageMeta = serde_json::from_str(
            &engine
                .create_page(
                    "History Note".into(),
                    "study".into(),
                    false,
                    "[]".into(),
                    "v1 body".into(),
                )
                .unwrap(),
        )
        .unwrap();
        engine
            .record_version_snapshot_json(
                page.page_id.clone(),
                "\"page\"".into(),
                page.page_id.clone(),
                "\"manual_pin\"".into(),
                Some("Checkpoint".into()),
                true,
            )
            .unwrap();

        // Remove the persisted history blob file while leaving the SQLite row intact.
        let blobs_dir = vault_dir.join(".saltnote/local/history_blobs");
        let removed_count = fs::read_dir(&blobs_dir)
            .unwrap()
            .filter_map(Result::ok)
            .filter(|e| e.path().is_file())
            .map(|e| fs::remove_file(e.path()).unwrap())
            .count();
        assert!(removed_count >= 1);

        let strict_opts = BackupOptions {
            allow_incomplete_rescue: false,
            ..BackupOptions::default()
        };
        let strict_err = engine
            .create_backup_json(
                backup_strict.to_string_lossy().into(),
                serde_json::to_string(&strict_opts).unwrap(),
                Some("test-passphrase-123".into()),
            )
            .expect_err("Strict backup must reject missing history blobs instead of reporting Verified");
        assert!(
            format!("{strict_err:?}").contains("missing or corrupt required objects"),
            "Unexpected strict backup error: {strict_err:?}"
        );

        let rescue_opts = BackupOptions {
            allow_incomplete_rescue: true,
            ..BackupOptions::default()
        };
        let res: BackupResult = serde_json::from_str(
            &engine
                .create_backup_json(
                    backup_rescue.to_string_lossy().into(),
                    serde_json::to_string(&rescue_opts).unwrap(),
                    Some("test-passphrase-123".into()),
                )
                .unwrap(),
        )
        .unwrap();
        assert_eq!(res.status, BackupVerificationStatus::Incomplete);
        assert!(
            res.manifest
                .missing_items
                .iter()
                .any(|m| m.kind == "history" && m.reason == BackupMissingReason::AssetMissing)
        );
        #[cfg(windows)]
        assert!(!res.archive_path.starts_with(r"\\?\"));
        drop(engine);

        // Standalone recovery verifies it as Incomplete and refuses automatic activation.
        let recovery = VaultRecoveryService::new();
        let verify_res: BackupVerifyResult = serde_json::from_str(
            &recovery
                .verify_backup_json(
                    res.archive_path.clone(),
                    Some("test-passphrase-123".into()),
                )
                .unwrap(),
        )
        .unwrap();
        assert!(!verify_res.manifest.is_complete);
        let stage_err = recovery
            .stage_restore_json(
                res.archive_path,
                Some("test-passphrase-123".into()),
                stage_parent.to_str().unwrap().into(),
                "Device-B".into(),
            )
            .expect_err("Incomplete rescue archive must not silently activate");
        assert!(
            format!("{stage_err:?}").contains("Incomplete rescue archive"),
            "Unexpected stage error: {stage_err:?}"
        );
        let _ = fs::remove_dir_all(&dir);
    }
}
