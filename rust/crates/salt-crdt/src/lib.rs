pub mod exam;
pub mod recovery;
pub use recovery::{inspect_vault, create_upgrade_checkpoint, verify_upgrade_checkpoint, rollback_upgrade_checkpoint, VaultMaintenanceLock};
pub mod study_plan;
pub mod trash;
mod reading;
pub use reading::{
    MaterialSourceAnchor, PageStudyProjection, PdfStudyEdit, PdfStudySource,
    RecallProjectionSummary, StudyAnnotation, StudyCard, StudyCardSource, StudyDocument,
    StudyInkPage, StudyMaterial, StudyProjectionReader, StudySourceRef,
};
mod recall;
pub use recall::RecallVaultCommitRequest;
mod workflow;
use workflow::read_json_map;
pub use workflow::MaterialWorkflowCommitRequest;

use chrono::{TimeZone, Utc};
use loro::{
    ExportMode, LoroDoc, LoroList, LoroMap, LoroMapValue, LoroValue, UpdateOptions, VersionVector,
};
use parking_lot::{Mutex, RwLock};
use salt_types::{
    content_addressed_asset_rel_path, default_halo_presets, default_pen_palette_argb,
    mime_type_for_extension, new_ulid, now_utc_ms, parse_flashcard_drafts, sanitize_material_ext,
    sha256_hex, validate_router_config_no_plaintext_keys, CanvasImageNode, CanvasSnapshot,
    DeltaEntry, DeltaStroke, DeviceManifest, DeviceState, FlashCard, FlashcardDraft,
    HaloAnnotation, HaloPreset, HaloTurn, HaloTurnRole, InboxAiEnrichment, InboxConsumption,
    InboxItem, InboxKind, InboxPayload, InboxState, LocalMaterialBinding, LocalSyncPrefs,
    LocalUiPrefs, MaterialItemView, MaterialKind, MaterialSourceRef, MaterialStorageMode,
    PageCanvasSummary, PageDocumentSnapshot, PageDocumentSummary, PageMaterial,
    PageMaterialSummary, PageMeta, PageMode, PageSnapshot, PageSummary, PairedPeer,
    RecentCardVisit, RecentPageVisit, ReviewLog, RouterConfig, SaltError, SaltResult,
    StrokeTransform, TranscriptStatus, WebDavConfig, WorkflowCommitReceipt,
};
use serde::{Deserialize, Serialize};
use sha2::{Digest, Sha256};
use std::collections::{BTreeMap, HashMap};
use std::fs::{self, File, OpenOptions};
use std::io::{Read, Write};
use std::path::{Component, Path, PathBuf};
use std::sync::atomic::{AtomicU64, Ordering};
use tokio::sync::broadcast;

/// Physical Vault directory layout strictly matching Alpha MVP Section 2.2.
#[derive(Debug, Clone)]
pub struct VaultPaths {
    pub root: PathBuf,
}

impl VaultPaths {
    pub fn new(root: impl Into<PathBuf>) -> Self {
        Self { root: root.into() }
    }

    pub fn pages_dir(&self) -> PathBuf {
        self.root.join("pages")
    }

    pub fn assets_dir(&self) -> PathBuf {
        self.root.join("assets")
    }

    pub fn saltnote_dir(&self) -> PathBuf {
        self.root.join(".saltnote")
    }

    pub fn config_dir(&self) -> PathBuf {
        self.saltnote_dir().join("config")
    }

    pub fn router_config_path(&self) -> PathBuf {
        self.config_dir().join("router.json")
    }

    pub fn halo_presets_path(&self) -> PathBuf {
        self.config_dir().join("halo_presets.json")
    }

    pub fn webdav_config_path(&self) -> PathBuf {
        self.config_dir().join("webdav.json")
    }

    pub fn sync_dir(&self) -> PathBuf {
        self.saltnote_dir().join("sync")
    }

    pub fn manifests_dir(&self) -> PathBuf {
        self.sync_dir().join("manifests")
    }

    pub fn deltas_dir(&self) -> PathBuf {
        self.sync_dir().join("deltas")
    }

    pub fn device_deltas_dir(&self, device_id: &str) -> PathBuf {
        self.deltas_dir().join(device_id)
    }

    pub fn manifest_path(&self, device_id: &str) -> PathBuf {
        self.manifests_dir().join(format!("{device_id}.json"))
    }

    pub fn local_dir(&self) -> PathBuf {
        self.saltnote_dir().join("local")
    }

    pub fn sqlite_path(&self) -> PathBuf {
        self.local_dir().join("index.sqlite")
    }

    pub fn slices_cache_dir(&self) -> PathBuf {
        self.local_dir().join("cache").join("slices")
    }

    pub fn wal_path(&self) -> PathBuf {
        self.local_dir().join("wal.bin")
    }

    pub fn device_state_path(&self) -> PathBuf {
        self.local_dir().join("device_state.json")
    }

    pub fn paired_peers_path(&self) -> PathBuf {
        self.local_dir().join("paired_peers.json")
    }

    pub fn sync_prefs_path(&self) -> PathBuf {
        self.local_dir().join("sync_prefs.json")
    }

    pub fn ui_prefs_path(&self) -> PathBuf {
        self.local_dir().join("ui_prefs.json")
    }

    pub fn material_links_path(&self) -> PathBuf {
        self.local_dir().join("material_links.json")
    }

    pub fn ensure_structure(&self) -> SaltResult<()> {
        for dir in [
            self.pages_dir(),
            self.assets_dir(),
            self.config_dir(),
            self.manifests_dir(),
            self.deltas_dir(),
            self.local_dir(),
            self.slices_cache_dir(),
        ] {
            fs::create_dir_all(&dir)
                .map_err(|e| SaltError::Io(format!("Failed to create dir {}: {e}", dir.display())))?;
        }
        Ok(())
    }
}

/// Wire packet stored in `.saltnote/sync/deltas/{device_id}/{ts}_{seq}.delta` and exchanged over P2P.
#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct DeltaPacket {
    pub page_id: String,
    pub device_id: String,
    pub seq: u64,
    pub created_at_utc: i64,
    pub loro_bytes: Vec<u8>,
}

/// Reserved document ID for Vault-level CRDT root state (e.g. `inbox` LoroMap).
pub const VAULT_ROOT_DOC_ID: &str = "__vault_root__";
pub const MAIN_CANVAS_ID: &str = "main";
pub const MAIN_DOC_ID: &str = "main";
pub const MAX_VAULT_MATERIAL_BYTES: u64 = 100 * 1024 * 1024;

/// Events emitted on every local edit or remote CRDT import to drive `salt-intel` (FTS5 + FSRS).
#[derive(Debug, Clone)]
pub enum DocChangeEvent {
    PageUpdated {
        page_id: String,
        meta: PageMeta,
        body_markdown: String,
    },
    PageDeleted {
        page_id: String,
    },
    CardsUpdated {
        page_id: String,
        cards: Vec<FlashCard>,
        review_logs: Vec<ReviewLog>,
    },
    InboxUpdated,
    StudyPlanUpdated,
    MaterialStudyUpdated {
        page_id: String,
        material_id: Option<String>,
    },
}

pub type VaultEvent = DocChangeEvent;

struct PageEntry {
    doc: LoroDoc,
    exported_vv: VersionVector,
    dirty_since_export: bool,
    markdown_file: Option<String>,
}

enum MaterialSource<'a> {
    LocalLink(&'a str),
    VaultAsset(&'a [u8]),
}

/// Thread-safe Loro CRDT Vault manager with local crash-safe WAL, `.md` projection,
/// single-writer `.delta` export, and remote delta import.
pub struct VaultStore {
    paths: VaultPaths,
    peer_id: u64,
    device_state: RwLock<DeviceState>,
    root_doc: RwLock<PageEntry>,
    pages: RwLock<HashMap<String, PageEntry>>,
    events_tx: broadcast::Sender<DocChangeEvent>,
    sync_revision: AtomicU64,
    inbox_sync_revision: AtomicU64,
    flush_lock: Mutex<()>,
    wal_lock: Mutex<()>,
    paired_peers_lock: Mutex<()>,
    ui_prefs_lock: Mutex<()>,
    material_links_lock: Mutex<()>,
    maintenance_gate: RwLock<()>,
    readonly: bool,
    _writer_lock: Option<File>,
    wal_integrity: RwLock<salt_types::WalIntegrityReport>,
}

impl VaultStore {
    pub fn open(root: impl Into<PathBuf>, device_name: Option<String>) -> SaltResult<Self> {
        let paths = VaultPaths::new(root);
        let format = recovery::detect_format(&paths)?;
        if let salt_types::VaultFormatState::UnknownFuture { version } = format {
            return Err(SaltError::UnsupportedFormat(format!("Vault version {version}")));
        }
        fs::create_dir_all(paths.local_dir()).map_err(|e| SaltError::Io(e.to_string()))?;
        let writer_lock = recovery::lock_writer(&paths)?;
        let _maintenance = recovery::lock_maintenance_file(&paths, true)?;
        if !matches!(format, salt_types::VaultFormatState::Empty) {
            let preflight = Self::open_readonly(&paths.root)?;
            let report = preflight.wal_integrity_report();
            if report.blocks_sync {
                if report.mid_file_corrupt_offset.is_some() {
                    recovery::preserve_wal_forensics(&paths)?;
                }
                return Err(SaltError::VerificationFailed("Vault integrity failure; open read-only for recovery".into()));
            }
        }
        paths.ensure_structure()?;
        let store = Self::open_impl(paths, device_name, false, Some(writer_lock))?;
        if matches!(format, salt_types::VaultFormatState::Empty) {
            store.write_format_version()?;
        }
        Ok(store)
    }

    pub fn open_readonly(root: impl Into<PathBuf>) -> SaltResult<Self> {
        Self::open_impl(VaultPaths::new(root), None, true, None)
    }

    fn open_impl(paths: VaultPaths, device_name: Option<String>, readonly: bool, writer_lock: Option<File>) -> SaltResult<Self> {

        // Initialize default config files if absent
        if !readonly && !paths.router_config_path().exists() {
            let cfg = RouterConfig::default();
            let json = serde_json::to_string_pretty(&cfg)
                .map_err(|e| SaltError::Io(e.to_string()))?;
            fs::write(paths.router_config_path(), json)
                .map_err(|e| SaltError::Io(e.to_string()))?;
        }
        if !readonly && !paths.halo_presets_path().exists() {
            let presets = default_halo_presets();
            let json = serde_json::to_string_pretty(&presets)
                .map_err(|e| SaltError::Io(e.to_string()))?;
            fs::write(paths.halo_presets_path(), json)
                .map_err(|e| SaltError::Io(e.to_string()))?;
        }
        if !readonly && !paths.webdav_config_path().exists() {
            let cfg = WebDavConfig::default();
            let json = serde_json::to_string_pretty(&cfg)
                .map_err(|e| SaltError::Io(e.to_string()))?;
            fs::write(paths.webdav_config_path(), json)
                .map_err(|e| SaltError::Io(e.to_string()))?;
        }

        let device_state = if paths.device_state_path().exists() {
            let raw = fs::read_to_string(paths.device_state_path())
                .map_err(|e| SaltError::Io(e.to_string()))?;
            serde_json::from_str::<DeviceState>(&raw)
                .map_err(|e| SaltError::Io(format!("Invalid device_state.json: {e}")))?
        } else {
            let state = DeviceState {
                device_id: new_ulid(),
                device_name: device_name.unwrap_or_else(|| "SaltNote-Device".into()),
                last_seq: 0,
                peer_watermarks: BTreeMap::new(),
            };
            let json = serde_json::to_string_pretty(&state)
                .map_err(|e| SaltError::Io(e.to_string()))?;
            if !readonly {
                fs::write(paths.device_state_path(), json).map_err(|e| SaltError::Io(e.to_string()))?;
            }
            state
        };

        validate_safe_path_segment(&device_state.device_id, "device_id")?;
        if !readonly {
            fs::create_dir_all(paths.device_deltas_dir(&device_state.device_id)).map_err(|e| SaltError::Io(e.to_string()))?;
        }

        let peer_id = derive_peer_id(&device_state.device_id);
        let (events_tx, _) = broadcast::channel(256);

        let root_loro = LoroDoc::new();
        let _ = root_loro.set_peer_id(peer_id);
        let root_entry = PageEntry {
            doc: root_loro,
            exported_vv: VersionVector::new(),
            dirty_since_export: false,
            markdown_file: None,
        };

        let store = Self {
            paths,
            peer_id,
            device_state: RwLock::new(device_state),
            root_doc: RwLock::new(root_entry),
            pages: RwLock::new(HashMap::new()),
            events_tx,
            sync_revision: AtomicU64::new(0),
            inbox_sync_revision: AtomicU64::new(0),
            flush_lock: Mutex::new(()),
            wal_lock: Mutex::new(()),
            paired_peers_lock: Mutex::new(()),
            ui_prefs_lock: Mutex::new(()),
            material_links_lock: Mutex::new(()),
            maintenance_gate: RwLock::new(()),
            readonly,
            _writer_lock: writer_lock,
            wal_integrity: RwLock::new(salt_types::WalIntegrityReport::default()),
        };

        if !readonly {
            if let Some(manifest) = store.load_manifest(&store.device_state().device_id)? {
                let mut state = store.device_state.write();
                state.last_seq = state.last_seq.max(manifest.latest_seq);
            }
        }
        store.replay_all_deltas_from_disk()?;
        store.replay_wal_from_disk()?;
        store.check_pending_dependencies()?;
        if !readonly && store.wal_integrity.read().blocks_sync {
            return Err(SaltError::VerificationFailed("Vault integrity failure; open read-only for recovery".into()));
        }
        Ok(store)
    }

    pub fn paths(&self) -> &VaultPaths {
        &self.paths
    }

    pub fn device_state(&self) -> DeviceState {
        self.device_state.read().clone()
    }

    pub fn subscribe(&self) -> broadcast::Receiver<DocChangeEvent> {
        self.events_tx.subscribe()
    }

    pub fn sync_revision(&self) -> u64 {
        self.sync_revision.load(Ordering::Acquire)
    }

    pub fn bump_sync_revision(&self) -> u64 {
        self.sync_revision.fetch_add(1, Ordering::AcqRel) + 1
    }

    pub fn inbox_sync_revision(&self) -> u64 {
        self.inbox_sync_revision.load(Ordering::Acquire)
    }

    pub fn bump_inbox_sync_revision(&self) -> u64 {
        self.inbox_sync_revision.fetch_add(1, Ordering::AcqRel) + 1
    }

    // ------------------------------------------------------------------------
    // Config Load / Save
    // ------------------------------------------------------------------------

    pub fn load_router_config(&self) -> SaltResult<RouterConfig> {
        let _maintenance = if self.readonly { None } else { Some(self.maintenance_read()?) };
        let raw = fs::read_to_string(self.paths.router_config_path())
            .map_err(|e| SaltError::Io(e.to_string()))?;
        let parsed: RouterConfig =
            serde_json::from_str(&raw).map_err(|e| SaltError::Io(e.to_string()))?;
        let sanitized = sanitize_router_config(&parsed);
        if let Ok(clean_json) = serde_json::to_string_pretty(&sanitized) {
            if !self.readonly && clean_json.trim() != raw.trim() {
                let _ = atomic_write_with_fallback(
                    &self.paths.router_config_path(),
                    clean_json.as_bytes(),
                );
            }
        }
        Ok(sanitized)
    }

    pub fn save_router_config(&self, cfg: &RouterConfig) -> SaltResult<()> {
        let _maintenance = self.maintenance_read()?;
        let sanitized = sanitize_router_config(cfg);
        validate_router_config_no_plaintext_keys(&sanitized)?;
        let json =
            serde_json::to_string_pretty(&sanitized).map_err(|e| SaltError::Io(e.to_string()))?;
        atomic_write_with_fallback(&self.paths.router_config_path(), json.as_bytes())?;
        let _ = fs::remove_file(self.paths.config_sync_guard_path());
        Ok(())
    }

    pub fn load_halo_presets(&self) -> SaltResult<Vec<HaloPreset>> {
        let _maintenance = if self.readonly { None } else { Some(self.maintenance_read()?) };
        let raw = fs::read_to_string(self.paths.halo_presets_path())
            .map_err(|e| SaltError::Io(e.to_string()))?;
        let mut presets: Vec<HaloPreset> =
            serde_json::from_str(&raw).map_err(|e| SaltError::Io(e.to_string()))?;
        let latest_defaults = default_halo_presets();
        let mut migrated = false;
        for preset in &mut presets {
            if let Some(latest) = latest_defaults.iter().find(|d| d.preset_id == preset.preset_id) {
                if is_legacy_default_prompt(&preset.preset_id, &preset.system_prompt)
                    && preset.system_prompt != latest.system_prompt
                {
                    preset.system_prompt = latest.system_prompt.clone();
                    migrated = true;
                }
            }
        }
        for latest in latest_defaults {
            if !presets
                .iter()
                .any(|preset| preset.preset_id == latest.preset_id)
            {
                presets.push(latest);
                migrated = true;
            }
        }
        if migrated && !self.readonly {
            let json =
                serde_json::to_vec_pretty(&presets).map_err(|e| SaltError::Io(e.to_string()))?;
            atomic_write_with_fallback(&self.paths.halo_presets_path(), &json)?;
        }
        Ok(presets)
    }

    pub fn load_webdav_config(&self) -> SaltResult<WebDavConfig> {
        let raw = fs::read_to_string(self.paths.webdav_config_path())
            .map_err(|e| SaltError::Io(e.to_string()))?;
        serde_json::from_str(&raw).map_err(|e| SaltError::Io(e.to_string()))
    }

    pub fn save_webdav_config(&self, cfg: &WebDavConfig) -> SaltResult<()> {
        let _maintenance = self.maintenance_read()?;
        if !cfg.password_key_ref.is_empty() && !cfg.password_key_ref.starts_with("vault://") {
            return Err(SaltError::InvalidInput(
                "WebDAV password_key_ref must be a 'vault://' handle".into(),
            ));
        }
        let json = serde_json::to_string_pretty(cfg).map_err(|e| SaltError::Io(e.to_string()))?;
        atomic_write_with_fallback(&self.paths.webdav_config_path(), json.as_bytes())
    }

    // ------------------------------------------------------------------------
    // Local Paired Peers Trust Store & Sync Preferences (`.saltnote/local/`)
    // ------------------------------------------------------------------------

    pub fn load_paired_peers(&self) -> Vec<PairedPeer> {
        let _guard = self.paired_peers_lock.lock();
        self.load_paired_peers_unlocked()
    }

    fn load_paired_peers_unlocked(&self) -> Vec<PairedPeer> {
        let p = self.paths.paired_peers_path();
        if !p.exists() {
            return Vec::new();
        }
        let Ok(raw) = fs::read_to_string(&p) else {
            return Vec::new();
        };
        serde_json::from_str::<Vec<PairedPeer>>(&raw).unwrap_or_default()
    }

    fn save_paired_peers_unlocked(&self, peers: &[PairedPeer]) -> SaltResult<()> {
        let json = serde_json::to_string_pretty(peers).map_err(|e| SaltError::Io(e.to_string()))?;
        atomic_write_with_fallback(&self.paths.paired_peers_path(), json.as_bytes())
    }

    pub fn is_peer_paired(&self, cert_fingerprint: &str) -> bool {
        let fp = cert_fingerprint.trim().to_ascii_lowercase();
        if fp.is_empty() {
            return false;
        }
        let _guard = self.paired_peers_lock.lock();
        self.load_paired_peers_unlocked()
            .iter()
            .any(|p| p.cert_fingerprint.trim().eq_ignore_ascii_case(&fp))
    }

    pub fn upsert_paired_peer(&self, mut peer: PairedPeer) -> SaltResult<()> {
        let _maintenance = self.maintenance_read()?;
        peer.cert_fingerprint = peer.cert_fingerprint.trim().to_ascii_lowercase();
        let _guard = self.paired_peers_lock.lock();
        let mut peers = self.load_paired_peers_unlocked();
        if let Some(existing) = peers.iter_mut().find(|p| {
            p.device_id == peer.device_id
                || (!peer.cert_fingerprint.is_empty()
                    && p.cert_fingerprint.eq_ignore_ascii_case(&peer.cert_fingerprint))
        }) {
            existing.device_id = peer.device_id;
            existing.device_name = peer.device_name;
            existing.cert_fingerprint = peer.cert_fingerprint;
            existing.last_host = peer.last_host;
            existing.last_port = peer.last_port;
            if peer.paired_at_utc > 0 {
                existing.paired_at_utc = peer.paired_at_utc;
            }
            if peer.last_sync_utc > existing.last_sync_utc {
                existing.last_sync_utc = peer.last_sync_utc;
            }
            existing.auto_sync = peer.auto_sync;
        } else {
            peers.push(peer);
        }
        peers.sort_by(|a, b| a.device_name.cmp(&b.device_name).then(a.device_id.cmp(&b.device_id)));
        self.save_paired_peers_unlocked(&peers)
    }

    pub fn remove_paired_peer(&self, device_id: &str) -> SaltResult<()> {
        let _maintenance = self.maintenance_read()?;
        let _guard = self.paired_peers_lock.lock();
        let mut peers = self.load_paired_peers_unlocked();
        peers.retain(|p| p.device_id != device_id);
        self.save_paired_peers_unlocked(&peers)
    }

    pub fn set_paired_peer_auto_sync(&self, device_id: &str, enabled: bool) -> SaltResult<()> {
        let _maintenance = self.maintenance_read()?;
        let _guard = self.paired_peers_lock.lock();
        let mut peers = self.load_paired_peers_unlocked();
        if let Some(p) = peers.iter_mut().find(|p| p.device_id == device_id) {
            p.auto_sync = enabled;
            return self.save_paired_peers_unlocked(&peers);
        }
        Err(SaltError::InvalidInput(format!("Paired peer {device_id} not found")))
    }

    pub fn update_paired_peer_endpoint(
        &self,
        device_id: &str,
        host: &str,
        port: u16,
        device_name: Option<&str>,
    ) -> SaltResult<()> {
        let _maintenance = self.maintenance_read()?;
        let _guard = self.paired_peers_lock.lock();
        let mut peers = self.load_paired_peers_unlocked();
        if let Some(p) = peers.iter_mut().find(|p| p.device_id == device_id) {
            let clean_name = device_name.map(str::trim).filter(|s| !s.is_empty());
            let changed = p.last_host != host
                || p.last_port != port
                || clean_name.map(|n| p.device_name != n).unwrap_or(false);
            if changed {
                p.last_host = host.to_string();
                p.last_port = port;
                if let Some(n) = clean_name {
                    p.device_name = n.to_string();
                }
                self.save_paired_peers_unlocked(&peers)?;
            }
        }
        Ok(())
    }

    pub fn touch_paired_peer_sync(&self, cert_fingerprint: &str, sync_utc_ms: i64) -> SaltResult<()> {
        self.touch_paired_peer_sync_with_host(cert_fingerprint, sync_utc_ms, None)
    }

    pub fn touch_paired_peer_sync_with_host(
        &self,
        cert_fingerprint: &str,
        sync_utc_ms: i64,
        remote_host: Option<&str>,
    ) -> SaltResult<()> {
        let _maintenance = self.maintenance_read()?;
        let fp = cert_fingerprint.trim().to_ascii_lowercase();
        if fp.is_empty() {
            return Ok(());
        }
        let clean_host = remote_host.map(str::trim).filter(|s| !s.is_empty());
        let _guard = self.paired_peers_lock.lock();
        let mut peers = self.load_paired_peers_unlocked();
        if let Some(p) = peers.iter_mut().find(|p| p.cert_fingerprint.eq_ignore_ascii_case(&fp)) {
            let mut changed = false;
            if sync_utc_ms > p.last_sync_utc {
                p.last_sync_utc = sync_utc_ms;
                changed = true;
            }
            if let Some(host) = clean_host {
                if p.last_host != host {
                    p.last_host = host.to_string();
                    changed = true;
                }
            }
            if changed {
                self.save_paired_peers_unlocked(&peers)?;
            }
        }
        Ok(())
    }

    pub fn load_sync_prefs(&self) -> LocalSyncPrefs {
        let p = self.paths.sync_prefs_path();
        if !p.exists() {
            return LocalSyncPrefs::default();
        }
        fs::read_to_string(&p)
            .ok()
            .and_then(|raw| serde_json::from_str::<LocalSyncPrefs>(&raw).ok())
            .unwrap_or_default()
    }

    pub fn save_sync_prefs(&self, prefs: &LocalSyncPrefs) -> SaltResult<()> {
        let _maintenance = self.maintenance_read()?;
        let json = serde_json::to_string_pretty(prefs).map_err(|e| SaltError::Io(e.to_string()))?;
        atomic_write_with_fallback(&self.paths.sync_prefs_path(), json.as_bytes())
    }

    pub fn load_ui_prefs(&self) -> LocalUiPrefs {
        let _guard = self.ui_prefs_lock.lock();
        self.load_ui_prefs_unlocked()
    }

    fn load_ui_prefs_unlocked(&self) -> LocalUiPrefs {
        let p = self.paths.ui_prefs_path();
        let parsed = if p.exists() {
            fs::read_to_string(&p)
                .ok()
                .and_then(|raw| serde_json::from_str::<LocalUiPrefs>(&raw).ok())
                .unwrap_or_default()
        } else {
            LocalUiPrefs::default()
        };
        normalize_ui_prefs(parsed)
    }

    pub fn save_ui_prefs(&self, prefs: &LocalUiPrefs) -> SaltResult<()> {
        let _maintenance = self.maintenance_read()?;
        let _guard = self.ui_prefs_lock.lock();
        let clean = normalize_ui_prefs(prefs.clone());
        let json =
            serde_json::to_string_pretty(&clean).map_err(|e| SaltError::Io(e.to_string()))?;
        atomic_write_with_fallback(&self.paths.ui_prefs_path(), json.as_bytes())
    }

    pub fn record_page_visit(
        &self,
        page_id: &str,
        mode: Option<&str>,
        canvas_id: Option<&str>,
        doc_id: Option<&str>,
    ) -> SaltResult<LocalUiPrefs> {
        let _maintenance = self.maintenance_read()?;
        let pid = page_id.trim();
        if pid.is_empty() {
            return Ok(self.load_ui_prefs());
        }
        let _guard = self.ui_prefs_lock.lock();
        let mut prefs = self.load_ui_prefs_unlocked();
        let prev = prefs.recent_pages.iter().find(|v| v.page_id == pid).cloned();
        prefs.recent_pages.retain(|v| v.page_id != pid);
        prefs.recent_pages.insert(
            0,
            RecentPageVisit {
                page_id: pid.to_string(),
                visited_at_utc: now_utc_ms(),
                last_mode: mode
                    .map(|s| s.trim().to_string())
                    .filter(|s| !s.is_empty())
                    .or_else(|| prev.as_ref().and_then(|p| p.last_mode.clone())),
                last_canvas_id: canvas_id
                    .map(|s| s.trim().to_string())
                    .filter(|s| !s.is_empty())
                    .or_else(|| prev.as_ref().and_then(|p| p.last_canvas_id.clone())),
                last_doc_id: doc_id
                    .map(|s| s.trim().to_string())
                    .filter(|s| !s.is_empty())
                    .or_else(|| prev.as_ref().and_then(|p| p.last_doc_id.clone())),
            },
        );
        let clean = normalize_ui_prefs(prefs);
        let json =
            serde_json::to_string_pretty(&clean).map_err(|e| SaltError::Io(e.to_string()))?;
        atomic_write_with_fallback(&self.paths.ui_prefs_path(), json.as_bytes())?;
        Ok(clean)
    }

    pub fn record_card_visit(&self, card_id: &str, page_id: &str) -> SaltResult<LocalUiPrefs> {
        let _maintenance = self.maintenance_read()?;
        let cid = card_id.trim();
        let pid = page_id.trim();
        if cid.is_empty() || pid.is_empty() {
            return Ok(self.load_ui_prefs());
        }
        let _guard = self.ui_prefs_lock.lock();
        let mut prefs = self.load_ui_prefs_unlocked();
        prefs.recent_cards.retain(|v| v.card_id != cid);
        prefs.recent_cards.insert(
            0,
            RecentCardVisit {
                card_id: cid.to_string(),
                page_id: pid.to_string(),
                visited_at_utc: now_utc_ms(),
            },
        );
        let clean = normalize_ui_prefs(prefs);
        let json =
            serde_json::to_string_pretty(&clean).map_err(|e| SaltError::Io(e.to_string()))?;
        atomic_write_with_fallback(&self.paths.ui_prefs_path(), json.as_bytes())?;
        Ok(clean)
    }

    // ------------------------------------------------------------------------
    // Page CRUD & Dual-Mode Mutations
    // ------------------------------------------------------------------------

    pub fn create_page(
        &self,
        title: impl Into<String>,
        mode: PageMode,
        is_private: bool,
        tags: Vec<String>,
        initial_markdown: impl Into<String>,
    ) -> SaltResult<PageMeta> {
        let _maintenance = self.maintenance_read()?;
        let page_id = new_ulid();
        let now = now_utc_ms();
        let meta = PageMeta {
            page_id: page_id.clone(),
            title: title.into(),
            mode,
            is_private,
            tags,
            created_at_utc: now,
            updated_at_utc: now,
            is_deleted: false,
        };
        let initial_body = initial_markdown.into();

        let doc = self.new_loro_doc();
        let pre_vv = doc.oplog_vv();
        write_meta_to_doc(&doc, &meta)?;
        if !initial_body.is_empty() {
            let body = doc.get_text("body");
            body.insert(0, &initial_body)
                .map_err(|e| SaltError::Crdt(e.to_string()))?;
        }
        doc.commit();

        let update_bytes = doc
            .export(ExportMode::updates(&pre_vv))
            .map_err(|e| SaltError::Crdt(e.to_string()))?;
        self.append_wal(&page_id, &update_bytes)?;

        let md_file = self.project_markdown_file(&meta, &initial_body, None)?;
        {
            let mut pages = self.pages.write();
            pages.insert(
                page_id.clone(),
                PageEntry {
                    doc,
                    exported_vv: VersionVector::new(),
                    dirty_since_export: true,
                    markdown_file: Some(md_file),
                },
            );
        }

        let _ = self.events_tx.send(DocChangeEvent::PageUpdated {
            page_id,
            meta: meta.clone(),
            body_markdown: initial_body,
        });
        Ok(meta)
    }

    /// Ensures a welcoming offline starter page exists for first-launch zero-config UX.
    pub fn ensure_welcome_page(&self) -> SaltResult<PageMeta> {
        let _maintenance = self.maintenance_read()?;
        let existing = self.list_pages();
        if let Some(first) = existing.first() {
            return Ok(first.meta.clone());
        }
        let body = r#"# 欢迎使用 SaltNote Alpha

SaltNote 是一款**永久免费开源、本地优先（Local-First）、零后端依赖**的双模手账与学习笔记应用。

## 快速上手

1. **双模记录**：点击顶部切换 **画布模式** 与 **文档模式**，支持压感笔迹、荧光笔、橡皮擦、图片插入与行内嵌入画布块。
2. **随手圈（Salt Halo）**：
   - 🟡 **琥珀黄**：圈选重点，自动概念扩充与类比。
   - 🔵 **冰川蓝**：一键提炼 1–3 张 FSRS 闪卡入库复习。
   - ⚪ **矿石灰**：截取高清 WebP 局部切片，将手写板书清洗为整洁 Markdown。
3. **隐私底线**：点击右上角 `#private` 锁标，即可硬阻断该页向任何公网 AI 发包，仅允许本机或局域网 Ollama。

```salt-canvas
{"canvas_id":"inline-welcome","height":220}
```
"#;
        self.create_page(
            "欢迎使用 SaltNote",
            PageMode::Study,
            false,
            vec!["引导".into(), "SaltNote".into()],
            body,
        )
    }

    pub fn update_page_meta(
        &self,
        page_id: &str,
        title: Option<String>,
        mode: Option<PageMode>,
        is_private: Option<bool>,
        tags: Option<Vec<String>>,
    ) -> SaltResult<PageMeta> {
        let _maintenance = self.maintenance_read()?;
        let (meta, projected_body, search_body, old_file) = {
            let mut pages = self.pages.write();
            let entry = pages
                .get_mut(page_id)
                .ok_or_else(|| SaltError::PageNotFound(page_id.to_string()))?;
            let now = now_utc_ms();
            let title_clone = title.clone();
            let mode_copy = mode;
            let is_private_copy = is_private;
            let tags_clone = tags.clone();
            let meta = self.commit_page_edit(page_id, entry, |doc| {
                let map = doc.get_map("meta");
                if let Some(t) = title_clone {
                    map.insert("title", t.as_str())
                        .map_err(|e| SaltError::Crdt(e.to_string()))?;
                }
                if let Some(m) = mode_copy {
                    let mode_str = match m {
                        PageMode::Journal => "journal",
                        PageMode::Study => "study",
                    };
                    map.insert("mode", mode_str)
                        .map_err(|e| SaltError::Crdt(e.to_string()))?;
                }
                if let Some(p) = is_private_copy {
                    map.insert("is_private", p)
                        .map_err(|e| SaltError::Crdt(e.to_string()))?;
                }
                if let Some(tg) = tags_clone {
                    let tags_json = serde_json::to_string(&tg)
                        .map_err(|e| SaltError::Crdt(e.to_string()))?;
                    map.insert("tags", tags_json)
                        .map_err(|e| SaltError::Crdt(e.to_string()))?;
                }
                map.insert("updated_at_utc", now)
                    .map_err(|e| SaltError::Crdt(e.to_string()))?;
                read_meta_from_doc(doc, page_id)
            })?;
            let docs = read_documents_from_doc(&entry.doc, &meta, false);
            let projected = render_page_documents_markdown(&docs);
            let combined = combine_documents_for_search(&docs);
            (meta, projected, combined, entry.markdown_file.clone())
        };

        let new_file = self.project_markdown_file(&meta, &projected_body, old_file.as_deref())?;
        if let Some(entry) = self.pages.write().get_mut(page_id) {
            entry.markdown_file = Some(new_file);
        }
        let _ = self.events_tx.send(DocChangeEvent::PageUpdated {
            page_id: page_id.to_string(),
            meta: meta.clone(),
            body_markdown: search_body,
        });
        Ok(meta)
    }

    pub fn update_page_body(&self, page_id: &str, new_markdown: &str) -> SaltResult<()> {
        self.update_page_document_body(page_id, MAIN_DOC_ID, new_markdown)
    }

    pub fn create_page_canvas(
        &self,
        page_id: &str,
        title: Option<String>,
    ) -> SaltResult<CanvasSnapshot> {
        let _maintenance = self.maintenance_read()?;
        let mut pages = self.pages.write();
        let entry = pages
            .get_mut(page_id)
            .ok_or_else(|| SaltError::PageNotFound(page_id.to_string()))?;
        let existing = read_canvases_from_doc_all(&entry.doc, true);
        let active_count = existing
            .iter()
            .filter(|c| !c.deleted && !c.is_inline)
            .count();
        let next_sort = existing
            .iter()
            .filter(|c| !c.is_inline)
            .map(|c| c.sort_order)
            .max()
            .unwrap_or(0)
            + 1;
        let canvas_id = format!("cvs_{}", new_ulid());
        let now = now_utc_ms();
        let resolved_title = title
            .map(|t| t.trim().to_string())
            .filter(|t| !t.is_empty())
            .unwrap_or_else(|| format!("Canvas {}", active_count + 1));

        let pre_vv = entry.doc.oplog_vv();
        let meta_root = entry.doc.get_map("canvas_meta");
        let meta_map = meta_root
            .ensure_mergeable_map(&canvas_id)
            .map_err(|e| SaltError::Crdt(e.to_string()))?;
        meta_map
            .insert("title", resolved_title.as_str())
            .map_err(|e| SaltError::Crdt(e.to_string()))?;
        meta_map
            .insert("sort_order", next_sort)
            .map_err(|e| SaltError::Crdt(e.to_string()))?;
        meta_map
            .insert("created_at_utc", now)
            .map_err(|e| SaltError::Crdt(e.to_string()))?;
        meta_map
            .insert("deleted", false)
            .map_err(|e| SaltError::Crdt(e.to_string()))?;

        let canvases = entry.doc.get_map("canvas");
        let _ = canvases
            .ensure_mergeable_map(&canvas_id)
            .map_err(|e| SaltError::Crdt(e.to_string()))?;

        touch_updated_at(&entry.doc)?;
        entry.doc.commit();

        let bytes = entry
            .doc
            .export(ExportMode::updates(&pre_vv))
            .map_err(|e| SaltError::Crdt(e.to_string()))?;
        self.append_wal(page_id, &bytes)?;
        entry.dirty_since_export = true;

        Ok(CanvasSnapshot {
            canvas_id,
            title: resolved_title,
            sort_order: next_sort,
            created_at_utc: now,
            is_inline: false,
            deleted: false,
            strokes: Vec::new(),
            transforms: Vec::new(),
            images: Vec::new(),
        })
    }

    pub fn rename_page_canvas(
        &self,
        page_id: &str,
        canvas_id: &str,
        title: String,
    ) -> SaltResult<()> {
        let _maintenance = self.maintenance_read()?;
        let clean_title = title.trim().to_string();
        if clean_title.is_empty() {
            return Err(SaltError::InvalidInput("Canvas title cannot be empty".into()));
        }
        let mut pages = self.pages.write();
        let entry = pages
            .get_mut(page_id)
            .ok_or_else(|| SaltError::PageNotFound(page_id.to_string()))?;
        let existing = read_canvases_from_doc_all(&entry.doc, false);
        let Some(target) = existing.iter().find(|c| c.canvas_id == canvas_id) else {
            return Err(SaltError::InvalidInput(format!(
                "Canvas {canvas_id} not found"
            )));
        };

        let pre_vv = entry.doc.oplog_vv();
        let meta_root = entry.doc.get_map("canvas_meta");
        let meta_map = meta_root
            .ensure_mergeable_map(canvas_id)
            .map_err(|e| SaltError::Crdt(e.to_string()))?;
        let existing_keys: std::collections::HashSet<String> = match meta_map.get_deep_value() {
            LoroValue::Map(m) => m.keys().cloned().collect(),
            _ => std::collections::HashSet::new(),
        };
        if !existing_keys.contains("sort_order") {
            meta_map
                .insert("sort_order", target.sort_order)
                .map_err(|e| SaltError::Crdt(e.to_string()))?;
        }
        if !existing_keys.contains("created_at_utc") {
            let created = if target.created_at_utc > 0 {
                target.created_at_utc
            } else {
                now_utc_ms()
            };
            meta_map
                .insert("created_at_utc", created)
                .map_err(|e| SaltError::Crdt(e.to_string()))?;
        }
        if !existing_keys.contains("deleted") {
            meta_map
                .insert("deleted", false)
                .map_err(|e| SaltError::Crdt(e.to_string()))?;
        }
        meta_map
            .insert("title", clean_title.as_str())
            .map_err(|e| SaltError::Crdt(e.to_string()))?;

        touch_updated_at(&entry.doc)?;
        entry.doc.commit();

        let bytes = entry
            .doc
            .export(ExportMode::updates(&pre_vv))
            .map_err(|e| SaltError::Crdt(e.to_string()))?;
        self.append_wal(page_id, &bytes)?;
        entry.dirty_since_export = true;
        Ok(())
    }

    pub fn delete_page_canvas(&self, page_id: &str, canvas_id: &str) -> SaltResult<()> {
        let _maintenance = self.maintenance_read()?;
        if canvas_id.starts_with("inline-") {
            return Err(SaltError::InvalidInput(
                "Inline canvas blocks cannot be deleted via standalone canvas API".into(),
            ));
        }
        let mut pages = self.pages.write();
        let entry = pages
            .get_mut(page_id)
            .ok_or_else(|| SaltError::PageNotFound(page_id.to_string()))?;
        let active_standalone: Vec<CanvasSnapshot> = read_canvases_from_doc_all(&entry.doc, false)
            .into_iter()
            .filter(|c| !c.is_inline)
            .collect();
        if active_standalone.len() <= 1 {
            return Err(SaltError::InvalidInput(
                "Cannot delete the last canvas of a page".into(),
            ));
        }
        let Some(target) = active_standalone.iter().find(|c| c.canvas_id == canvas_id) else {
            return Err(SaltError::InvalidInput(format!(
                "Canvas {canvas_id} not found"
            )));
        };

        let pre_vv = entry.doc.oplog_vv();
        let meta_root = entry.doc.get_map("canvas_meta");
        let meta_map = meta_root
            .ensure_mergeable_map(canvas_id)
            .map_err(|e| SaltError::Crdt(e.to_string()))?;
        let existing_keys: std::collections::HashSet<String> = match meta_map.get_deep_value() {
            LoroValue::Map(m) => m.keys().cloned().collect(),
            _ => std::collections::HashSet::new(),
        };
        if !existing_keys.contains("sort_order") {
            meta_map
                .insert("sort_order", target.sort_order)
                .map_err(|e| SaltError::Crdt(e.to_string()))?;
        }
        meta_map
            .insert("deleted", true)
            .map_err(|e| SaltError::Crdt(e.to_string()))?;

        touch_updated_at(&entry.doc)?;
        entry.doc.commit();

        let bytes = entry
            .doc
            .export(ExportMode::updates(&pre_vv))
            .map_err(|e| SaltError::Crdt(e.to_string()))?;
        self.append_wal(page_id, &bytes)?;
        entry.dirty_since_export = true;
        Ok(())
    }

    pub fn create_page_document(
        &self,
        page_id: &str,
        title: Option<String>,
        initial_markdown: &str,
    ) -> SaltResult<PageDocumentSnapshot> {
        let _maintenance = self.maintenance_read()?;
        let (created_doc, meta, projected_body, search_body, existing_file) = {
            let mut pages = self.pages.write();
            let entry = pages
                .get_mut(page_id)
                .ok_or_else(|| SaltError::PageNotFound(page_id.to_string()))?;
            let mut meta = read_meta_from_doc(&entry.doc, page_id)?;
            let existing = read_documents_from_doc(&entry.doc, &meta, true);
            let active_count = existing.iter().filter(|d| !d.deleted).count();
            let next_sort = existing.iter().map(|d| d.sort_order).max().unwrap_or(0) + 1;
            let doc_id = format!("doc_{}", new_ulid());
            let now = now_utc_ms();
            let resolved_title = title
                .map(|t| t.trim().to_string())
                .filter(|t| !t.is_empty())
                .unwrap_or_else(|| format!("Document {}", active_count + 1));

            let pre_vv = entry.doc.oplog_vv();
            let doc_meta_root = entry.doc.get_map("doc_meta");
            let d_map = doc_meta_root
                .ensure_mergeable_map(&doc_id)
                .map_err(|e| SaltError::Crdt(e.to_string()))?;
            d_map
                .insert("title", resolved_title.as_str())
                .map_err(|e| SaltError::Crdt(e.to_string()))?;
            d_map
                .insert("sort_order", next_sort)
                .map_err(|e| SaltError::Crdt(e.to_string()))?;
            d_map
                .insert("created_at_utc", now)
                .map_err(|e| SaltError::Crdt(e.to_string()))?;
            d_map
                .insert("updated_at_utc", now)
                .map_err(|e| SaltError::Crdt(e.to_string()))?;
            d_map
                .insert("deleted", false)
                .map_err(|e| SaltError::Crdt(e.to_string()))?;

            if !initial_markdown.is_empty() {
                let container = doc_text_container_name(&doc_id);
                let text = entry.doc.get_text(container.as_str());
                text.insert(0, initial_markdown)
                    .map_err(|e| SaltError::Crdt(e.to_string()))?;
            }

            meta.updated_at_utc = now;
            set_meta_updated_at(&entry.doc, now)?;
            entry.doc.commit();

            let bytes = entry
                .doc
                .export(ExportMode::updates(&pre_vv))
                .map_err(|e| SaltError::Crdt(e.to_string()))?;
            self.append_wal(page_id, &bytes)?;
            entry.dirty_since_export = true;

            let docs = read_documents_from_doc(&entry.doc, &meta, false);
            let projected = render_page_documents_markdown(&docs);
            let combined = combine_documents_for_search(&docs);
            let created_doc = PageDocumentSnapshot {
                doc_id,
                title: resolved_title,
                body_markdown: initial_markdown.to_string(),
                sort_order: next_sort,
                created_at_utc: now,
                updated_at_utc: now,
                deleted: false,
            };
            (
                created_doc,
                meta,
                projected,
                combined,
                entry.markdown_file.clone(),
            )
        };

        let md_file =
            self.project_markdown_file(&meta, &projected_body, existing_file.as_deref())?;
        if let Some(entry) = self.pages.write().get_mut(page_id) {
            entry.markdown_file = Some(md_file);
        }
        let _ = self.events_tx.send(DocChangeEvent::PageUpdated {
            page_id: page_id.to_string(),
            meta,
            body_markdown: search_body,
        });
        Ok(created_doc)
    }

    pub fn update_page_document_body(
        &self,
        page_id: &str,
        doc_id: &str,
        new_markdown: &str,
    ) -> SaltResult<()> {
        let _maintenance = self.maintenance_read()?;
        let target_doc_id = if doc_id.trim().is_empty() {
            MAIN_DOC_ID
        } else {
            doc_id.trim()
        };
        let (meta, projected_body, search_body, existing_file) = {
            let mut pages = self.pages.write();
            let entry = pages
                .get_mut(page_id)
                .ok_or_else(|| SaltError::PageNotFound(page_id.to_string()))?;
            let mut meta = read_meta_from_doc(&entry.doc, page_id)?;
            let existing_docs = read_documents_from_doc(&entry.doc, &meta, false);
            let Some(target) = existing_docs.iter().find(|d| d.doc_id == target_doc_id) else {
                return Err(SaltError::InvalidInput(format!(
                    "Document {target_doc_id} not found"
                )));
            };
            let now = now_utc_ms();

            let pre_vv = entry.doc.oplog_vv();
            let container = doc_text_container_name(target_doc_id);
            let text = entry.doc.get_text(container.as_str());
            text.update(new_markdown, UpdateOptions::default())
                .map_err(|e| SaltError::Crdt(e.to_string()))?;

            let doc_meta_root = entry.doc.get_map("doc_meta");
            let d_map = doc_meta_root
                .ensure_mergeable_map(target_doc_id)
                .map_err(|e| SaltError::Crdt(e.to_string()))?;
            let existing_keys: std::collections::HashSet<String> = match d_map.get_deep_value() {
                LoroValue::Map(m) => m.keys().cloned().collect(),
                _ => std::collections::HashSet::new(),
            };
            if !existing_keys.contains("sort_order") {
                d_map
                    .insert("sort_order", target.sort_order)
                    .map_err(|e| SaltError::Crdt(e.to_string()))?;
            }
            if !existing_keys.contains("created_at_utc") {
                d_map
                    .insert("created_at_utc", target.created_at_utc)
                    .map_err(|e| SaltError::Crdt(e.to_string()))?;
            }
            if !existing_keys.contains("deleted") {
                d_map
                    .insert("deleted", false)
                    .map_err(|e| SaltError::Crdt(e.to_string()))?;
            }
            d_map
                .insert("updated_at_utc", now)
                .map_err(|e| SaltError::Crdt(e.to_string()))?;

            meta.updated_at_utc = now;
            set_meta_updated_at(&entry.doc, now)?;
            entry.doc.commit();

            let bytes = entry
                .doc
                .export(ExportMode::updates(&pre_vv))
                .map_err(|e| SaltError::Crdt(e.to_string()))?;
            self.append_wal(page_id, &bytes)?;
            entry.dirty_since_export = true;

            let docs = read_documents_from_doc(&entry.doc, &meta, false);
            let projected = render_page_documents_markdown(&docs);
            let combined = combine_documents_for_search(&docs);
            (meta, projected, combined, entry.markdown_file.clone())
        };

        let md_file =
            self.project_markdown_file(&meta, &projected_body, existing_file.as_deref())?;
        if let Some(entry) = self.pages.write().get_mut(page_id) {
            entry.markdown_file = Some(md_file);
        }
        let _ = self.events_tx.send(DocChangeEvent::PageUpdated {
            page_id: page_id.to_string(),
            meta,
            body_markdown: search_body,
        });
        Ok(())
    }

    pub fn rename_page_document(
        &self,
        page_id: &str,
        doc_id: &str,
        title: String,
    ) -> SaltResult<()> {
        let _maintenance = self.maintenance_read()?;
        let clean_title = title.trim().to_string();
        if clean_title.is_empty() {
            return Err(SaltError::InvalidInput("Document title cannot be empty".into()));
        }
        let (meta, projected_body, search_body, existing_file) = {
            let mut pages = self.pages.write();
            let entry = pages
                .get_mut(page_id)
                .ok_or_else(|| SaltError::PageNotFound(page_id.to_string()))?;
            let mut meta = read_meta_from_doc(&entry.doc, page_id)?;
            let existing_docs = read_documents_from_doc(&entry.doc, &meta, false);
            let Some(target) = existing_docs.iter().find(|d| d.doc_id == doc_id) else {
                return Err(SaltError::InvalidInput(format!(
                    "Document {doc_id} not found"
                )));
            };
            let now = now_utc_ms();

            let pre_vv = entry.doc.oplog_vv();
            let doc_meta_root = entry.doc.get_map("doc_meta");
            let d_map = doc_meta_root
                .ensure_mergeable_map(doc_id)
                .map_err(|e| SaltError::Crdt(e.to_string()))?;
            let existing_keys: std::collections::HashSet<String> = match d_map.get_deep_value() {
                LoroValue::Map(m) => m.keys().cloned().collect(),
                _ => std::collections::HashSet::new(),
            };
            if !existing_keys.contains("sort_order") {
                d_map
                    .insert("sort_order", target.sort_order)
                    .map_err(|e| SaltError::Crdt(e.to_string()))?;
            }
            if !existing_keys.contains("created_at_utc") {
                d_map
                    .insert("created_at_utc", target.created_at_utc)
                    .map_err(|e| SaltError::Crdt(e.to_string()))?;
            }
            if !existing_keys.contains("deleted") {
                d_map
                    .insert("deleted", false)
                    .map_err(|e| SaltError::Crdt(e.to_string()))?;
            }
            d_map
                .insert("title", clean_title.as_str())
                .map_err(|e| SaltError::Crdt(e.to_string()))?;
            d_map
                .insert("updated_at_utc", now)
                .map_err(|e| SaltError::Crdt(e.to_string()))?;

            meta.updated_at_utc = now;
            set_meta_updated_at(&entry.doc, now)?;
            entry.doc.commit();

            let bytes = entry
                .doc
                .export(ExportMode::updates(&pre_vv))
                .map_err(|e| SaltError::Crdt(e.to_string()))?;
            self.append_wal(page_id, &bytes)?;
            entry.dirty_since_export = true;

            let docs = read_documents_from_doc(&entry.doc, &meta, false);
            let projected = render_page_documents_markdown(&docs);
            let combined = combine_documents_for_search(&docs);
            (meta, projected, combined, entry.markdown_file.clone())
        };

        let md_file =
            self.project_markdown_file(&meta, &projected_body, existing_file.as_deref())?;
        if let Some(entry) = self.pages.write().get_mut(page_id) {
            entry.markdown_file = Some(md_file);
        }
        let _ = self.events_tx.send(DocChangeEvent::PageUpdated {
            page_id: page_id.to_string(),
            meta,
            body_markdown: search_body,
        });
        Ok(())
    }

    pub fn delete_page_document(&self, page_id: &str, doc_id: &str) -> SaltResult<()> {
        let _maintenance = self.maintenance_read()?;
        let (meta, projected_body, search_body, existing_file) = {
            let mut pages = self.pages.write();
            let entry = pages
                .get_mut(page_id)
                .ok_or_else(|| SaltError::PageNotFound(page_id.to_string()))?;
            let mut meta = read_meta_from_doc(&entry.doc, page_id)?;
            let existing_docs = read_documents_from_doc(&entry.doc, &meta, false);
            if existing_docs.len() <= 1 {
                return Err(SaltError::InvalidInput(
                    "Cannot delete the last document of a page".into(),
                ));
            }
            let Some(target) = existing_docs.iter().find(|d| d.doc_id == doc_id) else {
                return Err(SaltError::InvalidInput(format!(
                    "Document {doc_id} not found"
                )));
            };
            let now = now_utc_ms();

            let pre_vv = entry.doc.oplog_vv();
            let doc_meta_root = entry.doc.get_map("doc_meta");
            let d_map = doc_meta_root
                .ensure_mergeable_map(doc_id)
                .map_err(|e| SaltError::Crdt(e.to_string()))?;
            let existing_keys: std::collections::HashSet<String> = match d_map.get_deep_value() {
                LoroValue::Map(m) => m.keys().cloned().collect(),
                _ => std::collections::HashSet::new(),
            };
            if !existing_keys.contains("sort_order") {
                d_map
                    .insert("sort_order", target.sort_order)
                    .map_err(|e| SaltError::Crdt(e.to_string()))?;
            }
            d_map
                .insert("deleted", true)
                .map_err(|e| SaltError::Crdt(e.to_string()))?;
            d_map
                .insert("updated_at_utc", now)
                .map_err(|e| SaltError::Crdt(e.to_string()))?;

            meta.updated_at_utc = now;
            set_meta_updated_at(&entry.doc, now)?;
            entry.doc.commit();

            let bytes = entry
                .doc
                .export(ExportMode::updates(&pre_vv))
                .map_err(|e| SaltError::Crdt(e.to_string()))?;
            self.append_wal(page_id, &bytes)?;
            entry.dirty_since_export = true;

            let docs = read_documents_from_doc(&entry.doc, &meta, false);
            let projected = render_page_documents_markdown(&docs);
            let combined = combine_documents_for_search(&docs);
            (meta, projected, combined, entry.markdown_file.clone())
        };

        let md_file =
            self.project_markdown_file(&meta, &projected_body, existing_file.as_deref())?;
        if let Some(entry) = self.pages.write().get_mut(page_id) {
            entry.markdown_file = Some(md_file);
        }
        let _ = self.events_tx.send(DocChangeEvent::PageUpdated {
            page_id: page_id.to_string(),
            meta,
            body_markdown: search_body,
        });
        Ok(())
    }

    /// Tombstone-deletes a page inside Loro CRDT so the deletion propagates cleanly across
    /// WebDAV and LAN P2P peers without resurrecting deleted notes.
    pub fn delete_page(&self, page_id: &str) -> SaltResult<()> {
        let _maintenance = self.maintenance_read()?;
        let (meta, old_file) = {
            let mut pages = self.pages.write();
            let entry = pages
                .get_mut(page_id)
                .ok_or_else(|| SaltError::PageNotFound(page_id.to_string()))?;
            let now = now_utc_ms();
            let device_id = self.device_state().device_id;
            let meta = self.commit_page_edit(page_id, entry, |doc| {
                let prev_title = read_meta_from_doc(doc, page_id)
                    .map(|m| m.title)
                    .unwrap_or_default();
                let map = doc.get_map("meta");
                map.insert("is_deleted", true)
                    .map_err(|e| SaltError::Crdt(e.to_string()))?;
                map.insert("updated_at_utc", now)
                    .map_err(|e| SaltError::Crdt(e.to_string()))?;
                let ev = salt_types::TrashEvent {
                    event_id: format!("tevt_{}", new_ulid()),
                    deletion_id: format!("del_{}", new_ulid()),
                    target_kind: salt_types::TrashTargetKind::Page,
                    page_id: page_id.to_string(),
                    object_id: page_id.to_string(),
                    kind: salt_types::TrashEventKind::Deleted,
                    reason: salt_types::TrashDeletionReason::UserDeleted,
                    observed_deletion_ids: Vec::new(),
                    device_id,
                    at_utc: now,
                    title_hint: prev_title,
                };
                trash::write_trash_event(doc, &ev)?;
                read_meta_from_doc(doc, page_id)
            })?;
            let prev = entry.markdown_file.take();
            (meta, prev)
        };

        if let Some(prev) = old_file {
            if !prev.is_empty() {
                let _ = fs::remove_file(self.paths.pages_dir().join(prev));
            }
        }
        let fallback_md = format_markdown_filename(&meta);
        let _ = fs::remove_file(self.paths.pages_dir().join(fallback_md));

        let _ = self.events_tx.send(DocChangeEvent::PageDeleted {
            page_id: page_id.to_string(),
        });
        Ok(())
    }

    /// Appends a stroke into `canvas[canvas_id].strokes` and writes crash-safe WAL.
    pub fn add_stroke(
        &self,
        page_id: &str,
        canvas_id: &str,
        stroke: &DeltaStroke,
    ) -> SaltResult<()> {
        let _maintenance = self.maintenance_read()?;
        let mut pages = self.pages.write();
        let entry = pages
            .get_mut(page_id)
            .ok_or_else(|| SaltError::PageNotFound(page_id.to_string()))?;
        let pre_vv = entry.doc.oplog_vv();

        let canvases = entry.doc.get_map("canvas");
        let c_map = canvases
            .ensure_mergeable_map(canvas_id)
            .map_err(|e| SaltError::Crdt(e.to_string()))?;
        let strokes_map = c_map
            .ensure_mergeable_map("strokes")
            .map_err(|e| SaltError::Crdt(e.to_string()))?;
        let encoded =
            serde_json::to_string(stroke).map_err(|e| SaltError::Crdt(e.to_string()))?;
        strokes_map
            .insert(&stroke.stroke_id, encoded)
            .map_err(|e| SaltError::Crdt(e.to_string()))?;

        touch_updated_at(&entry.doc)?;
        entry.doc.commit();

        let bytes = entry
            .doc
            .export(ExportMode::updates(&pre_vv))
            .map_err(|e| SaltError::Crdt(e.to_string()))?;
        self.append_wal(page_id, &bytes)?;
        entry.dirty_since_export = true;
        Ok(())
    }

    /// Applies transform or tombstone delete to a stroke inside `canvas[canvas_id].transforms`.
    pub fn upsert_stroke_transform(
        &self,
        page_id: &str,
        canvas_id: &str,
        transform: &StrokeTransform,
    ) -> SaltResult<()> {
        let _maintenance = self.maintenance_read()?;
        let mut pages = self.pages.write();
        let entry = pages
            .get_mut(page_id)
            .ok_or_else(|| SaltError::PageNotFound(page_id.to_string()))?;
        let pre_vv = entry.doc.oplog_vv();

        let canvases = entry.doc.get_map("canvas");
        let c_map = canvases
            .ensure_mergeable_map(canvas_id)
            .map_err(|e| SaltError::Crdt(e.to_string()))?;
        let tr_map = c_map
            .ensure_mergeable_map("transforms")
            .map_err(|e| SaltError::Crdt(e.to_string()))?;
        let encoded =
            serde_json::to_string(transform).map_err(|e| SaltError::Crdt(e.to_string()))?;
        tr_map
            .insert(&transform.stroke_id, encoded)
            .map_err(|e| SaltError::Crdt(e.to_string()))?;

        touch_updated_at(&entry.doc)?;
        entry.doc.commit();

        let bytes = entry
            .doc
            .export(ExportMode::updates(&pre_vv))
            .map_err(|e| SaltError::Crdt(e.to_string()))?;
        self.append_wal(page_id, &bytes)?;
        entry.dirty_since_export = true;
        Ok(())
    }

    pub fn upsert_canvas_image(
        &self,
        page_id: &str,
        canvas_id: &str,
        node: &CanvasImageNode,
    ) -> SaltResult<()> {
        let _maintenance = self.maintenance_read()?;
        let mut pages = self.pages.write();
        let entry = pages
            .get_mut(page_id)
            .ok_or_else(|| SaltError::PageNotFound(page_id.to_string()))?;
        let pre_vv = entry.doc.oplog_vv();

        let canvases = entry.doc.get_map("canvas");
        let c_map = canvases
            .ensure_mergeable_map(canvas_id)
            .map_err(|e| SaltError::Crdt(e.to_string()))?;
        let img_map = c_map
            .ensure_mergeable_map("images")
            .map_err(|e| SaltError::Crdt(e.to_string()))?;
        let encoded = serde_json::to_string(node).map_err(|e| SaltError::Crdt(e.to_string()))?;
        img_map
            .insert(&node.image_id, encoded)
            .map_err(|e| SaltError::Crdt(e.to_string()))?;

        touch_updated_at(&entry.doc)?;
        entry.doc.commit();

        let bytes = entry
            .doc
            .export(ExportMode::updates(&pre_vv))
            .map_err(|e| SaltError::Crdt(e.to_string()))?;
        self.append_wal(page_id, &bytes)?;
        entry.dirty_since_export = true;
        Ok(())
    }

    /// Updates position/size or tombstone delete state of an existing `CanvasImageNode`.
    pub fn update_canvas_image_transform(
        &self,
        page_id: &str,
        canvas_id: &str,
        image_id: &str,
        x: f32,
        y: f32,
        width: f32,
        height: f32,
        deleted: bool,
    ) -> SaltResult<CanvasImageNode> {
        let _maintenance = self.maintenance_read()?;
        let snap = self.get_page_snapshot(page_id)?;
        let mut node = snap
            .canvases
            .into_iter()
            .find(|c| c.canvas_id == canvas_id)
            .and_then(|c| c.images.into_iter().find(|img| img.image_id == image_id))
            .ok_or_else(|| {
                SaltError::InvalidInput(format!("Image {image_id} not found on canvas {canvas_id}"))
            })?;
        node.x = x;
        node.y = y;
        node.width = width.max(24.0);
        node.height = height.max(24.0);
        node.deleted = deleted;
        node.updated_at_utc = now_utc_ms();
        self.upsert_canvas_image(page_id, canvas_id, &node)?;
        Ok(node)
    }

    /// Validates that an asset relative path strictly targets `assets/<normal_segments>` without traversal.
    pub fn asset_abs_path_checked(&self, rel_path: &str) -> SaltResult<PathBuf> {
        validate_safe_asset_rel_path(rel_path)?;
        Ok(self.paths.root.join(rel_path))
    }

    /// Writes immutable WebP/Opus asset into `assets/{sha[:2]}/{sha[:16]}.ext` if not present.
    pub fn store_asset_bytes(&self, rel_path: &str, bytes: &[u8]) -> SaltResult<PathBuf> {
        let _maintenance = self.maintenance_read()?;
        let abs = self.asset_abs_path_checked(rel_path)?;
        if let Some(parent) = abs.parent() {
            fs::create_dir_all(parent).map_err(|e| SaltError::Io(e.to_string()))?;
        }
        if !abs.exists() {
            atomic_write_with_fallback(&abs, bytes)?;
        }
        Ok(abs)
    }

    /// Atomically commits a streamed temporary file into a validated `assets/...` path.
    pub fn commit_temp_asset_file(&self, tmp_path: &Path, rel_path: &str) -> SaltResult<PathBuf> {
        let _maintenance = self.maintenance_read()?;
        let abs = self.asset_abs_path_checked(rel_path)?;
        if abs.exists() {
            let _ = fs::remove_file(tmp_path);
            return Ok(abs);
        }
        if let Some(parent) = abs.parent() {
            fs::create_dir_all(parent).map_err(|e| SaltError::Io(e.to_string()))?;
        }
        if fs::rename(tmp_path, &abs).is_err() {
            // Fallback across volumes or brief Windows file locks
            let copy_res = fs::copy(tmp_path, &abs);
            let _ = fs::remove_file(tmp_path);
            copy_res.map_err(|e| SaltError::Io(e.to_string()))?;
        }
        Ok(abs)
    }

    pub fn upsert_halo(&self, halo: &HaloAnnotation) -> SaltResult<()> {
        let _maintenance = self.maintenance_read()?;
        let mut pages = self.pages.write();
        let entry = pages
            .get_mut(&halo.page_id)
            .ok_or_else(|| SaltError::PageNotFound(halo.page_id.clone()))?;
        self.write_halo_update(entry, halo)
    }

    fn write_halo_update(&self, entry: &mut PageEntry, halo: &HaloAnnotation) -> SaltResult<()> {
        let pre_vv = entry.doc.oplog_vv();
        write_halo(&entry.doc, halo)?;
        touch_updated_at(&entry.doc)?;
        entry.doc.commit();

        let bytes = entry
            .doc
            .export(ExportMode::updates(&pre_vv))
            .map_err(|e| SaltError::Crdt(e.to_string()))?;
        self.append_wal(&halo.page_id, &bytes)?;
        entry.dirty_since_export = true;
        Ok(())
    }

    pub fn append_halo_turns(
        &self,
        page_id: &str,
        halo_id: &str,
        user_turn: Option<HaloTurn>,
        assistant_turn: HaloTurn,
    ) -> SaltResult<HaloAnnotation> {
        let _maintenance = self.maintenance_read()?;
        let mut pages = self.pages.write();
        let entry = pages
            .get_mut(page_id)
            .ok_or_else(|| SaltError::PageNotFound(page_id.into()))?;
        let mut halo = find_halo(&entry.doc, halo_id)?;
        if assistant_turn.role != HaloTurnRole::Assistant
            || user_turn.as_ref().is_some_and(|turn| {
                turn.role != HaloTurnRole::User || turn.turn_id == assistant_turn.turn_id
            })
        {
            return Err(SaltError::InvalidInput(
                "Expected distinct user and assistant turns".into(),
            ));
        }
        if halo
            .thread
            .iter()
            .any(|turn| turn.turn_id == assistant_turn.turn_id)
        {
            return Ok(halo);
        }
        if let Some(turn) = user_turn {
            if !halo
                .thread
                .iter()
                .any(|existing| existing.turn_id == turn.turn_id)
            {
                halo.thread.push(turn);
            }
        }
        halo.response_markdown.clone_from(&assistant_turn.content);
        for citation in &assistant_turn.citations {
            if !halo
                .citations
                .iter()
                .any(|existing| existing.page_id == citation.page_id)
            {
                halo.citations.push(citation.clone());
            }
        }
        halo.thread.push(assistant_turn);

        self.commit_page_edit(page_id, entry, |doc| write_halo(doc, &halo))?;
        Ok(halo)
    }

    /// Updates a Salt Halo pin's movable world-space coordinates in CRDT.
    pub fn update_halo_pin(
        &self,
        page_id: &str,
        halo_id: &str,
        pin_x: f32,
        pin_y: f32,
    ) -> SaltResult<HaloAnnotation> {
        let _maintenance = self.maintenance_read()?;
        let mut pages = self.pages.write();
        let entry = pages
            .get_mut(page_id)
            .ok_or_else(|| SaltError::PageNotFound(page_id.into()))?;
        let mut halo = find_halo(&entry.doc, halo_id)?;
        halo.pin_x = Some(pin_x);
        halo.pin_y = Some(pin_y);
        self.write_halo_update(entry, &halo)?;
        Ok(halo)
    }

    /// Removes a Salt Halo annotation from the page's CRDT `halos` map so the deletion persists and syncs across devices.
    pub fn delete_halo(&self, page_id: &str, halo_id: &str) -> SaltResult<()> {
        let _maintenance = self.maintenance_read()?;
        let mut pages = self.pages.write();
        let entry = pages
            .get_mut(page_id)
            .ok_or_else(|| SaltError::PageNotFound(page_id.to_string()))?;
        let pre_vv = entry.doc.oplog_vv();

        let halos = entry.doc.get_map("halos");
        halos
            .delete(halo_id)
            .map_err(|e| SaltError::Crdt(e.to_string()))?;
        touch_updated_at(&entry.doc)?;
        entry.doc.commit();

        let bytes = entry
            .doc
            .export(ExportMode::updates(&pre_vv))
            .map_err(|e| SaltError::Crdt(e.to_string()))?;
        self.append_wal(page_id, &bytes)?;
        entry.dirty_since_export = true;
        Ok(())
    }

    /// Fuses a Salt Halo crystal's answer into the page body using semantic Callout syntax
    /// (converting glacier flashcard JSON into clean readable Markdown Q/A blocks) and marks the halo fused.
    pub fn fuse_halo_into_body(&self, page_id: &str, halo_id: &str) -> SaltResult<String> {
        self.fuse_halo_into_document(page_id, halo_id, None)
    }

    /// Fuses a Salt Halo crystal's answer into the specified document (or the halo's origin doc / `"main"`).
    pub fn fuse_halo_into_document(
        &self,
        page_id: &str,
        halo_id: &str,
        target_doc_id: Option<&str>,
    ) -> SaltResult<String> {
        let _maintenance = self.maintenance_read()?;
        let snap = self.get_page_snapshot(page_id)?;
        let halo = snap
            .halos
            .into_iter()
            .find(|h| h.halo_id == halo_id)
            .ok_or_else(|| SaltError::InvalidInput(format!("Halo {halo_id} not found")))?;

        let preferred_id = target_doc_id
            .map(str::trim)
            .filter(|s| !s.is_empty())
            .or_else(|| halo.doc_id.as_deref().filter(|s| !s.is_empty()))
            .unwrap_or(MAIN_DOC_ID);
        let resolved_doc = snap
            .documents
            .iter()
            .find(|d| d.doc_id == preferred_id)
            .or_else(|| snap.documents.iter().find(|d| d.doc_id == MAIN_DOC_ID))
            .or_else(|| snap.documents.first())
            .ok_or_else(|| SaltError::InvalidInput("Page has no active documents".into()))?;

        let header = match halo.preset_id.as_str() {
            "builtin.amber_expand" => "[!salt-amber] 琥珀黄 · 概念扩充".to_string(),
            "builtin.glacier_card" => "[!salt-glacier] 冰川蓝 · 提炼闪卡".to_string(),
            "builtin.mineral_ocr" => "[!salt-mineral] 矿石灰 · 笔迹清洗 OCR".to_string(),
            "builtin.emerald_tutor" => "[!salt-emerald] 翡翠绿 · 苏格拉底诊断".to_string(),
            other => format!("[!salt-amber] Salt Halo ({other})"),
        };

        let mut formatted_content = if halo.thread.len() > 1 {
            halo.thread
                .iter()
                .map(|turn| {
                    let label = match turn.role {
                        HaloTurnRole::User => "**追问**",
                        HaloTurnRole::Assistant => "**诊断**",
                    };
                    format!("{label}\n\n{}", turn.content.trim())
                })
                .collect::<Vec<_>>()
                .join("\n\n")
        } else if halo.preset_id == "builtin.glacier_card" {
            let drafts = parse_flashcard_drafts(&halo.response_markdown);
            if !drafts.is_empty() {
                drafts
                    .iter()
                    .enumerate()
                    .map(|(i, c)| {
                        format!(
                            "**Q{}**：{}\n\n**A{}**：{}",
                            i + 1,
                            c.front.trim(),
                            i + 1,
                            c.back.trim()
                        )
                    })
                    .collect::<Vec<_>>()
                    .join("\n\n---\n\n")
            } else {
                halo.response_markdown.trim().to_string()
            }
        } else {
            halo.response_markdown.trim().to_string()
        };
        if !halo.citations.is_empty() {
            formatted_content.push_str("\n\n**参考笔记**\n");
            for citation in &halo.citations {
                formatted_content
                    .push_str(&format!("- [[{}|{}]]\n", citation.page_id, citation.title));
            }
        }

        let quoted_body = formatted_content
            .lines()
            .map(|l| {
                if l.trim().is_empty() {
                    ">".to_string()
                } else {
                    format!("> {l}")
                }
            })
            .collect::<Vec<_>>()
            .join("\n");

        let fused_block = format!("\n\n> {header}\n>\n{quoted_body}\n");
        let updated_body = format!("{}{}", resolved_doc.body_markdown.trim_end(), fused_block);
        let doc_id_owned = resolved_doc.doc_id.clone();
        self.update_page_document_body(page_id, &doc_id_owned, &updated_body)?;

        let mut pages = self.pages.write();
        let entry = pages
            .get_mut(page_id)
            .ok_or_else(|| SaltError::PageNotFound(page_id.into()))?;
        let mut latest = find_halo(&entry.doc, halo_id)?;
        if latest.thread == halo.thread && latest.response_markdown == halo.response_markdown {
            latest.fused = true;
            latest.collapsed = true;
            self.write_halo_update(entry, &latest)?;
        }
        Ok(updated_body)
    }

    pub fn upsert_card(&self, card: &FlashCard) -> SaltResult<()> {
        let _maintenance = self.maintenance_read()?;
        let mut pages = self.pages.write();
        let entry = pages
            .get_mut(&card.page_id)
            .ok_or_else(|| SaltError::PageNotFound(card.page_id.clone()))?;
        self.commit_learning_cards(&card.page_id, entry, std::slice::from_ref(card))
    }

    /// Updates front/back text of an existing flashcard while preserving its `card_id`, anchor, and FSRS review logs.
    pub fn update_card(
        &self,
        page_id: &str,
        card_id: &str,
        front: impl Into<String>,
        back: impl Into<String>,
    ) -> SaltResult<FlashCard> {
        let _maintenance = self.maintenance_read()?;
        let snap = self.get_page_snapshot(page_id)?;
        let mut card = snap
            .cards
            .into_iter()
            .find(|c| c.card_id == card_id)
            .ok_or_else(|| SaltError::InvalidInput(format!("Flashcard {card_id} not found")))?;
        card.front = front.into();
        card.back = back.into();
        self.upsert_card(&card)?;
        Ok(card)
    }

    /// Tombstone-deletes (archives) a flashcard inside CRDT so the deletion syncs across devices.
    pub fn delete_card(&self, page_id: &str, card_id: &str) -> SaltResult<()> {
        let _maintenance = self.maintenance_read()?;
        let snap = self.get_page_snapshot(page_id)?;
        let mut card = snap
            .cards
            .into_iter()
            .find(|c| c.card_id == card_id)
            .ok_or_else(|| SaltError::InvalidInput(format!("Flashcard {card_id} not found")))?;
        card.archived = true;
        self.upsert_card(&card)?;
        Ok(())
    }

    pub fn update_card_hint(
        &self,
        page_id: &str,
        card_id: &str,
        hint_text: String,
    ) -> SaltResult<FlashCard> {
        let _maintenance = self.maintenance_read()?;
        let mut pages = self.pages.write();
        let entry = pages
            .get_mut(page_id)
            .ok_or_else(|| SaltError::PageNotFound(page_id.into()))?;
        let mut card = read_cards_from_doc(&entry.doc)
            .into_iter()
            .find(|card| card.card_id == card_id)
            .ok_or_else(|| SaltError::InvalidInput(format!("Flashcard {card_id} not found")))?;
        card.hint_text = Some(hint_text);
        self.commit_learning_cards(page_id, entry, std::slice::from_ref(&card))?;
        Ok(card)
    }

    pub fn replace_leech_card_with_splits(
        &self,
        page_id: &str,
        original_card_id: &str,
        drafts: &[FlashcardDraft],
        misconception_note: Option<String>,
    ) -> SaltResult<Vec<FlashCard>> {
        let _maintenance = self.maintenance_read()?;
        if !(1..=3).contains(&drafts.len())
            || drafts
                .iter()
                .any(|d| d.front.trim().is_empty() || d.back.trim().is_empty())
        {
            return Err(SaltError::InvalidInput(
                "Expected one to three non-empty flashcard drafts".into(),
            ));
        }
        let mut pages = self.pages.write();
        let entry = pages
            .get(page_id)
            .ok_or_else(|| SaltError::PageNotFound(page_id.into()))?;
        if read_meta_from_doc(&entry.doc, page_id)?.is_deleted {
            return Err(SaltError::PageNotFound(page_id.into()));
        }
        let mut original = read_cards_from_doc(&entry.doc)
            .into_iter()
            .find(|card| card.card_id == original_card_id && !card.archived)
            .ok_or_else(|| {
                SaltError::InvalidInput(format!("Active flashcard {original_card_id} not found"))
            })?;
        let created_at_utc = now_utc_ms();
        let updates: Vec<_> = drafts
            .iter()
            .map(|draft| FlashCard {
                card_id: new_ulid(),
                page_id: page_id.into(),
                anchor_halo_id: original.anchor_halo_id.clone(),
                front: draft.front.clone(),
                back: draft.back.clone(),
                created_at_utc,
                archived: false,
                card_kind: "atomic_split".into(),
                hint_text: None,
                misconception_note: misconception_note.clone(),
            })
            .collect();
        let ref_ids: Vec<_> =
            reading::resolved_card_sources(&pages, page_id, &entry.doc, original_card_id)
                .into_iter()
                .map(|(anchor, _)| anchor.source_ref.ref_id)
                .collect();
        let entry = pages
            .get_mut(page_id)
            .expect("page exists under write lock");
        original.archived = true;
        self.commit_page_edit(page_id, entry, |doc| {
            for card in &updates {
                workflow::write_study_card(doc, card)?;
                if !ref_ids.is_empty() {
                    workflow::write_card_source_refs(doc, &card.card_id, &ref_ids)?;
                }
            }
            workflow::write_study_card(doc, &original)
        })?;
        self.emit_cards_updated(page_id, entry);
        Ok(updates)
    }

    fn commit_learning_cards(
        &self,
        page_id: &str,
        entry: &mut PageEntry,
        updates: &[FlashCard],
    ) -> SaltResult<()> {
        self.commit_page_edit(page_id, entry, |doc| {
            for card in updates {
                workflow::write_study_card(doc, card)?;
            }
            Ok(())
        })?;
        self.emit_cards_updated(page_id, entry);
        Ok(())
    }

    fn emit_cards_updated(&self, page_id: &str, entry: &PageEntry) {
        let _ = self.events_tx.send(DocChangeEvent::CardsUpdated {
            page_id: page_id.into(),
            cards: read_cards_from_doc(&entry.doc),
            review_logs: read_review_logs_from_doc(&entry.doc),
        });
    }

    fn commit_page_edit<T>(
        &self,
        page_id: &str,
        entry: &mut PageEntry,
        edit: impl FnOnce(&LoroDoc) -> SaltResult<T>,
    ) -> SaltResult<T> {
        let _guard = self.wal_lock.lock();
        // Stage the operations so a failed WAL append leaves the live document untouched.
        let staged = entry.doc.fork();
        staged
            .set_peer_id(entry.doc.peer_id())
            .map_err(|e| SaltError::Crdt(e.to_string()))?;
        let result = edit(&staged)?;
        touch_updated_at(&staged)?;
        staged.commit();
        let bytes = staged
            .export(ExportMode::updates(&entry.doc.oplog_vv()))
            .map_err(|e| SaltError::Crdt(e.to_string()))?;
        self.append_wal_unlocked(page_id, &bytes)?;
        entry.doc = staged;
        entry.dirty_since_export = true;
        Ok(result)
    }

    pub(crate) fn commit_root_edit<T>(
        &self,
        root: &mut PageEntry,
        edit: impl FnOnce(&LoroDoc) -> SaltResult<T>,
    ) -> SaltResult<T> {
        let _guard = self.wal_lock.lock();
        let staged = root.doc.fork();
        staged
            .set_peer_id(root.doc.peer_id())
            .map_err(|e| SaltError::Crdt(e.to_string()))?;
        let result = edit(&staged)?;
        staged.commit();
        let bytes = staged
            .export(ExportMode::updates(&root.doc.oplog_vv()))
            .map_err(|e| SaltError::Crdt(e.to_string()))?;
        self.append_wal_unlocked(VAULT_ROOT_DOC_ID, &bytes)?;
        root.doc = staged;
        root.dirty_since_export = true;
        Ok(result)
    }

    pub fn append_review_log(&self, page_id: &str, log: &ReviewLog) -> SaltResult<()> {
        let _ = self.append_review_log_idempotent(page_id, log)?;
        Ok(())
    }

    /// Appends a review log using staged WAL commit; deduplicates when `log.operation_id` is
    /// `Some(...)` and has already been recorded on this page (returns `Ok(false)` on duplicate).
    pub fn append_review_log_idempotent(
        &self,
        page_id: &str,
        log: &ReviewLog,
    ) -> SaltResult<bool> {
        let _maintenance = self.maintenance_read()?;
        let encoded = serde_json::to_string(log).map_err(|e| SaltError::Crdt(e.to_string()))?;
        let (appended, cards, logs) = {
            let mut pages = self.pages.write();
            let entry = pages
                .get_mut(page_id)
                .ok_or_else(|| SaltError::PageNotFound(page_id.to_string()))?;
            let existing_logs = read_review_logs_from_doc(&entry.doc);
            if let Some(op_id) = log.operation_id.as_deref().filter(|s| !s.is_empty()) {
                if existing_logs
                    .iter()
                    .any(|item| item.operation_id.as_deref() == Some(op_id))
                {
                    return Ok(false);
                }
            }
            self.commit_page_edit(page_id, entry, |doc| {
                let list: LoroList = doc.get_list("fsrs_logs");
                list.push(encoded)
                    .map_err(|e| SaltError::Crdt(e.to_string()))?;
                Ok(())
            })?;
            (
                true,
                read_cards_from_doc(&entry.doc),
                read_review_logs_from_doc(&entry.doc),
            )
        };
        if appended {
            let _ = self.events_tx.send(DocChangeEvent::CardsUpdated {
                page_id: page_id.to_string(),
                cards,
                review_logs: logs,
            });
        }
        Ok(appended)
    }

    // ------------------------------------------------------------------------
    // Salt Inbox (盐池) CRDT Root Container Mutations & Queries (v0.2-alpha)
    // ------------------------------------------------------------------------

    #[allow(clippy::too_many_arguments)]
    pub fn capture_inbox_item(
        &self,
        kind: InboxKind,
        text_note: Option<String>,
        primary_media_bytes: Option<&[u8]>,
        primary_media_ext: Option<&str>,
        thumb_webp_bytes: Option<&[u8]>,
        audio_duration_ms: u32,
        is_private: bool,
    ) -> SaltResult<InboxItem> {
        let _maintenance = self.maintenance_read()?;
        let mut payload = InboxPayload {
            text_note: text_note.and_then(|s| {
                let t = s.trim().to_string();
                if t.is_empty() { None } else { Some(t) }
            }),
            audio_duration_ms,
            ..Default::default()
        };

        if let Some(bytes) = primary_media_bytes.filter(|b| !b.is_empty()) {
            let fallback_ext = match kind {
                InboxKind::VoiceMemo => "ogg",
                InboxKind::PhotoNote => "webp",
                _ => "bin",
            };
            let ext = primary_media_ext.unwrap_or(fallback_ext);
            let (hash, rel_path) = content_addressed_asset_rel_path(bytes, ext);
            self.store_asset_bytes(&rel_path, bytes)?;
            match kind {
                InboxKind::VoiceMemo => {
                    payload.audio_asset_hash = Some(format!("sha256:{}", &hash[..16]));
                    payload.audio_asset_rel_path = Some(rel_path);
                }
                _ => {
                    payload.image_asset_hash = Some(format!("sha256:{}", &hash[..16]));
                    payload.image_asset_rel_path = Some(rel_path);
                }
            }
        }

        if let Some(tbytes) = thumb_webp_bytes.filter(|b| !b.is_empty()) {
            let (hash, rel_path) = content_addressed_asset_rel_path(tbytes, "webp");
            self.store_asset_bytes(&rel_path, tbytes)?;
            payload.thumb_asset_hash = Some(format!("sha256:{}", &hash[..16]));
            payload.thumb_asset_rel_path = Some(rel_path);
        }

        let initial_status = match kind {
            InboxKind::VoiceMemo => {
                if is_private {
                    TranscriptStatus::WaitingForLanRelay
                } else {
                    TranscriptStatus::Pending
                }
            }
            InboxKind::PhotoNote => {
                if payload.image_asset_rel_path.is_some() {
                    if is_private {
                        TranscriptStatus::WaitingForLanRelay
                    } else {
                        TranscriptStatus::Pending
                    }
                } else {
                    TranscriptStatus::NotApplicable
                }
            }
            InboxKind::QuickText | InboxKind::WebClip => TranscriptStatus::NotApplicable,
        };

        let item = InboxItem {
            inbox_id: format!("inbx_{}", new_ulid()),
            kind,
            created_at_utc: now_utc_ms(),
            source_device_id: self.device_state.read().device_id.clone(),
            is_private,
            state: InboxState::Unprocessed,
            payload,
            ai_enrichment: InboxAiEnrichment {
                transcript_status: initial_status,
                transcript_text: None,
                summary_text: None,
                auto_tags: Vec::new(),
            },
            consumption: InboxConsumption::default(),
        };

        self.upsert_inbox_item(&item)?;
        Ok(item)
    }

    pub fn upsert_inbox_item(&self, item: &InboxItem) -> SaltResult<()> {
        let _maintenance = self.maintenance_read()?;
        {
            let mut root = self.root_doc.write();
            let pre_vv = root.doc.oplog_vv();
            let v2 = root.doc.get_map("inbox_v2");
            let item_map = v2
                .ensure_mergeable_map(&item.inbox_id)
                .map_err(|e| SaltError::Crdt(e.to_string()))?;
            let base = InboxItemBase {
                inbox_id: item.inbox_id.clone(),
                kind: item.kind,
                created_at_utc: item.created_at_utc,
                source_device_id: item.source_device_id.clone(),
                payload: item.payload.clone(),
            };
            let base_json =
                serde_json::to_string(&base).map_err(|e| SaltError::Crdt(e.to_string()))?;
            item_map
                .insert("base", base_json)
                .map_err(|e| SaltError::Crdt(e.to_string()))?;
            item_map
                .insert("is_private", item.is_private)
                .map_err(|e| SaltError::Crdt(e.to_string()))?;
            item_map
                .insert(
                    "transcript_status",
                    item.ai_enrichment.transcript_status.as_str(),
                )
                .map_err(|e| SaltError::Crdt(e.to_string()))?;
            if let Some(txt) = item.ai_enrichment.transcript_text.as_deref() {
                item_map
                    .insert("transcript_text", txt)
                    .map_err(|e| SaltError::Crdt(e.to_string()))?;
            }
            if let Some(sum) = item.ai_enrichment.summary_text.as_deref() {
                item_map
                    .insert("summary_text", sum)
                    .map_err(|e| SaltError::Crdt(e.to_string()))?;
            }
            if !item.ai_enrichment.auto_tags.is_empty() {
                let tags_json = serde_json::to_string(&item.ai_enrichment.auto_tags)
                    .map_err(|e| SaltError::Crdt(e.to_string()))?;
                item_map
                    .insert("auto_tags", tags_json)
                    .map_err(|e| SaltError::Crdt(e.to_string()))?;
            }
            if item.state == InboxState::Archived {
                item_map
                    .insert("archived", true)
                    .map_err(|e| SaltError::Crdt(e.to_string()))?;
            } else if item.state == InboxState::Deleted {
                item_map
                    .insert("deleted", true)
                    .map_err(|e| SaltError::Crdt(e.to_string()))?;
            }
            if let Some(pid) = item.consumption.consumed_page_id.as_deref() {
                item_map
                    .insert("consumed_page_id", pid)
                    .map_err(|e| SaltError::Crdt(e.to_string()))?;
            }
            if let Some(bid) = item.consumption.consumed_block_id.as_deref() {
                item_map
                    .insert("consumed_block_id", bid)
                    .map_err(|e| SaltError::Crdt(e.to_string()))?;
            }
            if let Some(ts) = item.consumption.consumed_at_utc {
                item_map
                    .insert("consumed_at_utc", ts)
                    .map_err(|e| SaltError::Crdt(e.to_string()))?;
            }
            root.doc.commit();

            let bytes = root
                .doc
                .export(ExportMode::updates(&pre_vv))
                .map_err(|e| SaltError::Crdt(e.to_string()))?;
            self.append_wal(VAULT_ROOT_DOC_ID, &bytes)?;
            root.dirty_since_export = true;
        }
        let _ = self.events_tx.send(DocChangeEvent::InboxUpdated);
        Ok(())
    }

    fn mutate_inbox_v2<F>(&self, inbox_id: &str, f: F) -> SaltResult<InboxItem>
    where
        F: FnOnce(&LoroMap) -> SaltResult<()>,
    {
        let _maintenance = self.maintenance_read()?;
        {
            let mut root = self.root_doc.write();
            let item_map = ensure_inbox_v2_item_map(&root.doc, inbox_id)?;
            let pre_vv = root.doc.oplog_vv();
            f(&item_map)?;
            root.doc.commit();

            let bytes = root
                .doc
                .export(ExportMode::updates(&pre_vv))
                .map_err(|e| SaltError::Crdt(e.to_string()))?;
            self.append_wal(VAULT_ROOT_DOC_ID, &bytes)?;
            root.dirty_since_export = true;
        }
        let _ = self.events_tx.send(DocChangeEvent::InboxUpdated);
        self.get_inbox_item(inbox_id)
    }

    pub fn get_inbox_item(&self, inbox_id: &str) -> SaltResult<InboxItem> {
        let root = self.root_doc.read();
        read_inbox_from_doc(&root.doc)
            .into_iter()
            .find(|it| it.inbox_id == inbox_id)
            .ok_or_else(|| SaltError::InvalidInput(format!("Inbox item {inbox_id} not found")))
    }

    pub fn list_inbox_items(&self, include_archived: bool, limit: usize) -> Vec<InboxItem> {
        let root = self.root_doc.read();
        let mut items: Vec<InboxItem> = read_inbox_from_doc(&root.doc)
            .into_iter()
            .filter(|it| match it.state {
                InboxState::Unprocessed => true,
                InboxState::Archived => include_archived,
                InboxState::Deleted => false,
            })
            .collect();
        items.sort_by(|a, b| {
            b.created_at_utc
                .cmp(&a.created_at_utc)
                .then(b.inbox_id.cmp(&a.inbox_id))
        });
        if limit > 0 && items.len() > limit {
            items.truncate(limit);
        }
        items
    }

    pub fn update_inbox_enrichment(
        &self,
        inbox_id: &str,
        status: TranscriptStatus,
        transcript_text: Option<String>,
        summary_text: Option<String>,
        auto_tags: Option<Vec<String>>,
    ) -> SaltResult<InboxItem> {
        self.mutate_inbox_v2(inbox_id, |item_map| {
            item_map
                .insert("transcript_status", status.as_str())
                .map_err(|e| SaltError::Crdt(e.to_string()))?;
            if let Some(txt) = transcript_text {
                item_map
                    .insert("transcript_text", txt)
                    .map_err(|e| SaltError::Crdt(e.to_string()))?;
            }
            if let Some(sum) = summary_text {
                item_map
                    .insert("summary_text", sum)
                    .map_err(|e| SaltError::Crdt(e.to_string()))?;
            }
            if let Some(tags) = auto_tags {
                let tags_json =
                    serde_json::to_string(&tags).map_err(|e| SaltError::Crdt(e.to_string()))?;
                item_map
                    .insert("auto_tags", tags_json)
                    .map_err(|e| SaltError::Crdt(e.to_string()))?;
            }
            Ok(())
        })
    }

    pub fn set_inbox_private(&self, inbox_id: &str, is_private: bool) -> SaltResult<InboxItem> {
        let current = self.get_inbox_item(inbox_id)?;
        let next_status = if is_private
            && current.ai_enrichment.transcript_status == TranscriptStatus::Pending
        {
            Some(TranscriptStatus::WaitingForLanRelay)
        } else if !is_private
            && current.ai_enrichment.transcript_status == TranscriptStatus::WaitingForLanRelay
        {
            Some(TranscriptStatus::Pending)
        } else {
            None
        };
        self.mutate_inbox_v2(inbox_id, |item_map| {
            item_map
                .insert("is_private", is_private)
                .map_err(|e| SaltError::Crdt(e.to_string()))?;
            if let Some(st) = next_status {
                item_map
                    .insert("transcript_status", st.as_str())
                    .map_err(|e| SaltError::Crdt(e.to_string()))?;
            }
            Ok(())
        })
    }

    pub fn delete_inbox_item(&self, inbox_id: &str) -> SaltResult<()> {
        let _ = self.mutate_inbox_v2(inbox_id, |item_map| {
            item_map
                .insert("deleted", true)
                .map_err(|e| SaltError::Crdt(e.to_string()))?;
            Ok(())
        })?;
        Ok(())
    }

    pub fn consume_inbox_into_page(
        &self,
        inbox_id: &str,
        target_page_id: &str,
        target_block_id: &str,
    ) -> SaltResult<InboxItem> {
        let _maintenance = self.maintenance_read()?;
        {
            let pages = self.pages.read();
            let entry = pages
                .get(target_page_id)
                .ok_or_else(|| SaltError::PageNotFound(target_page_id.to_string()))?;
            let meta = read_meta_from_doc(&entry.doc, target_page_id)?;
            if meta.is_deleted {
                return Err(SaltError::PageNotFound(target_page_id.to_string()));
            }
        }
        let consumed_at = now_utc_ms();
        self.mutate_inbox_v2(inbox_id, |item_map| {
            item_map
                .insert("archived", true)
                .map_err(|e| SaltError::Crdt(e.to_string()))?;
            item_map
                .insert("consumed_page_id", target_page_id)
                .map_err(|e| SaltError::Crdt(e.to_string()))?;
            item_map
                .insert("consumed_block_id", target_block_id)
                .map_err(|e| SaltError::Crdt(e.to_string()))?;
            item_map
                .insert("consumed_at_utc", consumed_at)
                .map_err(|e| SaltError::Crdt(e.to_string()))?;
            Ok(())
        })
    }

    #[allow(clippy::too_many_arguments)]
    pub fn add_page_material_local_link(
        &self,
        page_id: &str,
        title: Option<String>,
        file_name: &str,
        file_ext: &str,
        mime_type: Option<String>,
        file_size_bytes: u64,
        local_uri_or_path: &str,
        note: &str,
    ) -> SaltResult<PageMaterial> {
        let _maintenance = self.maintenance_read()?;
        validate_material_location(local_uri_or_path)?;
        i64::try_from(file_size_bytes)
            .map_err(|_| SaltError::InvalidInput("Material file size is out of range".into()))?;
        let mut material =
            self.new_page_material(page_id, title, file_name, file_ext, mime_type, note)?;
        material.file_size_bytes = file_size_bytes;
        self.create_page_material(material, MaterialSource::LocalLink(local_uri_or_path))
    }

    pub fn import_page_material_from_file(
        &self,
        page_id: &str,
        source_file_path: &str,
        title: Option<String>,
        file_name: Option<String>,
        mime_type: Option<String>,
        note: &str,
    ) -> SaltResult<PageMaterial> {
        let _maintenance = self.maintenance_read()?;
        let source = Path::new(source_file_path);
        let file_name = file_name
            .as_deref()
            .or_else(|| source.file_name()?.to_str())
            .ok_or_else(|| SaltError::InvalidInput("Material file name cannot be empty".into()))?;
        let file_ext = Path::new(material_basename(file_name))
            .extension()
            .or_else(|| source.extension())
            .and_then(|ext| ext.to_str())
            .unwrap_or_default();
        let material =
            self.new_page_material(page_id, title, file_name, file_ext, mime_type, note)?;
        let bytes = read_material_file(source)?;
        self.create_page_material(material, MaterialSource::VaultAsset(&bytes))
    }

    pub fn convert_material_to_vault_asset(
        &self,
        page_id: &str,
        material_id: &str,
        source_file_path: &str,
    ) -> SaltResult<PageMaterial> {
        let _maintenance = self.maintenance_read()?;
        let bytes = read_material_file(Path::new(source_file_path))?;
        self.mutate_page_material(page_id, material_id, false, |map, material| {
            self.store_material_asset(material, &bytes)?;
            write_material_asset_fields(map, material)
        })
    }

    pub fn rebind_local_material_link(
        &self,
        material_id: &str,
        local_uri_or_path: &str,
    ) -> SaltResult<()> {
        let _maintenance = self.maintenance_read()?;
        validate_material_location(local_uri_or_path)?;
        let pages = self.pages.read();
        if !pages.iter().any(|(page_id, entry)| {
            read_meta_from_doc(&entry.doc, page_id).is_ok_and(|meta| !meta.is_deleted)
                && find_page_material(&entry.doc, page_id, material_id, false).is_ok()
        }) {
            return Err(material_not_found(material_id));
        }
        self.update_material_binding(material_id, Some(local_uri_or_path))
    }

    pub fn update_page_material(
        &self,
        page_id: &str,
        material_id: &str,
        title: Option<String>,
        note: Option<String>,
    ) -> SaltResult<PageMaterial> {
        let _maintenance = self.maintenance_read()?;
        self.mutate_page_material(page_id, material_id, false, |map, material| {
            if let Some(title) = title {
                material.title = material_title(Some(title), &material.file_name);
                map.insert("title", material.title.as_str())
                    .map_err(|e| SaltError::Crdt(e.to_string()))?;
            }
            if let Some(note) = note {
                material.note = note;
                map.insert("note", material.note.as_str())
                    .map_err(|e| SaltError::Crdt(e.to_string()))?;
            }
            Ok(())
        })
    }

    pub fn delete_page_material(&self, page_id: &str, material_id: &str) -> SaltResult<()> {
        let _maintenance = self.maintenance_read()?;
        self.mutate_page_material(page_id, material_id, true, |map, material| {
            material.deleted = true;
            map.insert("deleted", true)
                .map_err(|e| SaltError::Crdt(e.to_string()))
        })?;
        self.update_material_binding(material_id, None)
    }

    pub fn list_page_materials(&self, page_id: &str) -> SaltResult<Vec<MaterialItemView>> {
        let pages = self.pages.read();
        let entry = pages
            .get(page_id)
            .ok_or_else(|| SaltError::PageNotFound(page_id.into()))?;
        let meta = read_meta_from_doc(&entry.doc, page_id)?;
        let bindings = self.load_material_links()?;
        Ok(self.page_material_views(&entry.doc, &meta, &bindings))
    }

    pub fn list_all_materials(&self) -> Vec<MaterialItemView> {
        let pages = self.pages.read();
        let bindings = self.load_material_links().unwrap_or_default();
        let mut views = Vec::new();
        for (page_id, entry) in pages.iter() {
            if let Ok(meta) = read_meta_from_doc(&entry.doc, page_id) {
                views.extend(self.page_material_views(&entry.doc, &meta, &bindings));
            }
        }
        views.sort_by(|a, b| {
            b.material
                .updated_at_utc
                .cmp(&a.material.updated_at_utc)
                .then(a.material.material_id.cmp(&b.material.material_id))
        });
        views
    }

    pub fn find_material_view(&self, material_id: &str) -> SaltResult<Option<MaterialItemView>> {
        let pages = self.pages.read();
        for (page_id, entry) in pages.iter() {
            let Ok(material) = find_page_material(&entry.doc, page_id, material_id, false) else {
                continue;
            };
            let meta = read_meta_from_doc(&entry.doc, page_id)?;
            if !meta.is_deleted {
                return Ok(Some(self.material_view(
                    material,
                    &meta,
                    &self.load_material_links()?,
                )));
            }
        }
        Ok(None)
    }

    fn page_material_views(
        &self,
        doc: &LoroDoc,
        meta: &PageMeta,
        bindings: &BTreeMap<String, LocalMaterialBinding>,
    ) -> Vec<MaterialItemView> {
        if meta.is_deleted {
            return Vec::new();
        }
        read_materials_from_doc(doc, &meta.page_id, false)
            .into_iter()
            .map(|material| self.material_view(material, meta, bindings))
            .collect()
    }

    fn material_view(
        &self,
        material: PageMaterial,
        meta: &PageMeta,
        bindings: &BTreeMap<String, LocalMaterialBinding>,
    ) -> MaterialItemView {
        let local_uri_or_path = bindings
            .get(&material.material_id)
            .map(|binding| binding.local_uri_or_path.clone());
        let vault_asset_ready = material.storage_mode == MaterialStorageMode::VaultAsset
            && material
                .asset_rel_path
                .as_deref()
                .and_then(|rel| self.asset_abs_path_checked(rel).ok())
                .is_some_and(|path| path.is_file());
        MaterialItemView {
            material,
            page_title: meta.title.clone(),
            page_is_private: meta.is_private,
            local_uri_or_path,
            vault_asset_ready,
        }
    }

    pub fn get_local_material_binding(
        &self,
        material_id: &str,
    ) -> SaltResult<Option<LocalMaterialBinding>> {
        Ok(self.load_material_links()?.remove(material_id))
    }

    fn load_material_links(&self) -> SaltResult<BTreeMap<String, LocalMaterialBinding>> {
        let _guard = self.material_links_lock.lock();
        self.load_material_links_unlocked()
    }

    fn load_material_links_unlocked(&self) -> SaltResult<BTreeMap<String, LocalMaterialBinding>> {
        match fs::read(self.paths.material_links_path()) {
            Ok(bytes) => serde_json::from_slice(&bytes)
                .map_err(|_| SaltError::Io("Invalid material_links.json".into())),
            Err(e) if e.kind() == std::io::ErrorKind::NotFound => Ok(BTreeMap::new()),
            Err(e) => Err(SaltError::Io(e.to_string())),
        }
    }

    fn update_material_binding(&self, material_id: &str, location: Option<&str>) -> SaltResult<()> {
        let _guard = self.material_links_lock.lock();
        let mut bindings = self.load_material_links_unlocked()?;
        if let Some(location) = location {
            bindings.insert(
                material_id.into(),
                LocalMaterialBinding {
                    material_id: material_id.into(),
                    local_uri_or_path: location.into(),
                    updated_at_utc: now_utc_ms(),
                },
            );
        } else if bindings.remove(material_id).is_none() {
            return Ok(());
        }
        let json =
            serde_json::to_vec_pretty(&bindings).map_err(|e| SaltError::Io(e.to_string()))?;
        atomic_write_with_fallback(&self.paths.material_links_path(), &json)
    }

    fn new_page_material(
        &self,
        page_id: &str,
        title: Option<String>,
        file_name: &str,
        file_ext: &str,
        mime_type: Option<String>,
        note: &str,
    ) -> SaltResult<PageMaterial> {
        let file_name = material_basename(file_name);
        if file_name.is_empty() {
            return Err(SaltError::InvalidInput(
                "Material file name cannot be empty".into(),
            ));
        }
        let file_ext = sanitize_material_ext(file_ext);
        let device = self.device_state.read();
        Ok(PageMaterial {
            material_id: format!("mat_{}", new_ulid()),
            page_id: page_id.into(),
            title: material_title(title, file_name),
            file_name: file_name.into(),
            mime_type: mime_type
                .filter(|mime| !mime.trim().is_empty())
                .unwrap_or_else(|| mime_type_for_extension(&file_ext).into()),
            kind: MaterialKind::from_extension(&file_ext),
            file_ext,
            storage_mode: MaterialStorageMode::LocalLink,
            asset_rel_path: None,
            asset_hash: None,
            file_size_bytes: 0,
            source_device_id: device.device_id.clone(),
            source_device_name: device.device_name.clone(),
            note: note.into(),
            sort_order: 0,
            created_at_utc: 0,
            updated_at_utc: 0,
            deleted: false,
        })
    }

    fn store_material_asset(&self, material: &mut PageMaterial, bytes: &[u8]) -> SaltResult<()> {
        let ext = sanitize_material_ext(&material.file_ext);
        let (hash, rel_path) = content_addressed_asset_rel_path(bytes, &ext);
        self.store_asset_bytes(&rel_path, bytes)?;
        material.storage_mode = MaterialStorageMode::VaultAsset;
        material.asset_rel_path = Some(rel_path);
        material.asset_hash = Some(hash);
        material.file_size_bytes = bytes.len() as u64;
        Ok(())
    }

    fn create_page_material(
        &self,
        mut material: PageMaterial,
        source: MaterialSource<'_>,
    ) -> SaltResult<PageMaterial> {
        let page_id = material.page_id.clone();
        let material_id = material.material_id.clone();
        let mut bound = false;
        let result = self.edit_page_materials(&page_id, |doc| {
            material.sort_order = read_materials_from_doc(doc, &page_id, false)
                .last()
                .map_or(0, |last| last.sort_order.saturating_add(1));
            material.created_at_utc = now_utc_ms();
            material.updated_at_utc = material.created_at_utc;
            match source {
                MaterialSource::LocalLink(location) => {
                    self.update_material_binding(&material_id, Some(location))?;
                    bound = true;
                }
                MaterialSource::VaultAsset(bytes) => {
                    self.store_material_asset(&mut material, bytes)?
                }
            }
            write_new_material(doc, &material)?;
            Ok(material)
        });
        if result.is_err() && bound {
            self.update_material_binding(&material_id, None)?;
        }
        result
    }

    fn mutate_page_material(
        &self,
        page_id: &str,
        material_id: &str,
        include_deleted: bool,
        edit: impl FnOnce(&LoroMap, &mut PageMaterial) -> SaltResult<()>,
    ) -> SaltResult<PageMaterial> {
        self.edit_page_materials(page_id, |doc| {
            let mut material = find_page_material(doc, page_id, material_id, include_deleted)?;
            let map = material_map(doc, material_id)?;
            edit(&map, &mut material)?;
            material.updated_at_utc = now_utc_ms();
            map.insert("updated_at_utc", material.updated_at_utc)
                .map_err(|e| SaltError::Crdt(e.to_string()))?;
            Ok(material)
        })
    }

    fn edit_page_materials<T>(
        &self,
        page_id: &str,
        edit: impl FnOnce(&LoroDoc) -> SaltResult<T>,
    ) -> SaltResult<T> {
        let _maintenance = self.maintenance_read()?;
        let mut pages = self.pages.write();
        let entry = pages
            .get_mut(page_id)
            .ok_or_else(|| SaltError::PageNotFound(page_id.into()))?;
        let mut meta = read_meta_from_doc(&entry.doc, page_id)?;
        if meta.is_deleted {
            return Err(SaltError::PageNotFound(page_id.into()));
        }
        let result = self.commit_page_edit(page_id, entry, edit)?;
        meta = read_meta_from_doc(&entry.doc, page_id)?;
        let docs = read_documents_from_doc(&entry.doc, &meta, false);
        let _ = self.events_tx.send(DocChangeEvent::PageUpdated {
            page_id: page_id.into(),
            meta,
            body_markdown: combine_documents_for_search(&docs),
        });
        Ok(result)
    }

    /// Collects all asset relative paths referenced by active pages, materials, Markdown docs, Halo slices,
    /// and Inbox items, returning `(rel_path, is_lightweight_mobile_priority)`.
    pub fn collect_referenced_assets(&self) -> Vec<(String, bool)> {
        self.collect_assets_impl(false)
    }

    fn collect_assets_impl(&self, full_retention: bool) -> Vec<(String, bool)> {
        let mut map: BTreeMap<String, bool> = BTreeMap::new();
        {
            let pages = self.pages.read();
            for (page_id, entry) in pages.iter() {
                let Ok(meta) = read_meta_from_doc(&entry.doc, page_id) else {
                    continue;
                };
                if meta.is_deleted && !full_retention {
                    continue;
                }
                for c in read_canvases_from_doc_all(&entry.doc, full_retention) {
                    for img in c.images {
                        if (full_retention || !img.deleted) && !img.asset_rel_path.is_empty() {
                            map.entry(img.asset_rel_path).or_insert(false);
                        }
                    }
                }
                for doc in read_documents_from_doc(&entry.doc, &meta, full_retention) {
                    for rel in extract_markdown_asset_paths(&doc.body_markdown) {
                        map.entry(rel).or_insert(false);
                    }
                }
                for material in read_materials_from_doc(&entry.doc, page_id, full_retention) {
                    if material.storage_mode == MaterialStorageMode::VaultAsset {
                        if let Some(rel) = material.asset_rel_path.filter(|rel| !rel.is_empty()) {
                            map.entry(rel).or_insert(false);
                        }
                    }
                }
                for h in read_halos_from_doc(&entry.doc) {
                    if let Some(rel) = h.slice_asset_rel_path {
                        if !rel.is_empty() {
                            map.insert(rel, true);
                        }
                    }
                }
            }
        }
        {
            let root = self.root_doc.read();
            for item in read_inbox_from_doc(&root.doc) {
                if item.state == InboxState::Deleted && !full_retention {
                    continue;
                }
                if let Some(rel) = item.payload.thumb_asset_rel_path {
                    if !rel.is_empty() {
                        map.insert(rel, true);
                    }
                }
                if let Some(rel) = item.payload.audio_asset_rel_path {
                    if !rel.is_empty() {
                        map.insert(rel, true);
                    }
                }
                if let Some(rel) = item.payload.image_asset_rel_path {
                    if !rel.is_empty() {
                        map.entry(rel).or_insert(false);
                    }
                }
            }
        }
        map.into_iter().collect()
    }

    /// Computes canonical SHA-256 hash over normalized Vault-level Inbox CRDT state for tests.
    pub fn compute_inbox_state_hash(&self) -> SaltResult<String> {
        let root = self.root_doc.read();
        let mut items = read_inbox_from_doc(&root.doc);
        items.sort_by(|a, b| a.inbox_id.cmp(&b.inbox_id));
        let bytes = serde_json::to_vec(&items).map_err(|e| SaltError::Crdt(e.to_string()))?;
        Ok(sha256_hex(&bytes))
    }

    // ------------------------------------------------------------------------
    // Reads & Queries
    // ------------------------------------------------------------------------

    pub fn list_pages(&self) -> Vec<PageSummary> {
        let pages = self.pages.read();
        let mut out = Vec::with_capacity(pages.len());
        for (page_id, entry) in pages.iter() {
            if let Ok(meta) = read_meta_from_doc(&entry.doc, page_id) {
                if meta.is_deleted {
                    continue;
                }
                let docs = read_documents_from_doc(&entry.doc, &meta, false);
                let primary_body = docs
                    .iter()
                    .find(|d| d.doc_id == MAIN_DOC_ID)
                    .or_else(|| docs.first())
                    .map(|d| d.body_markdown.as_str())
                    .unwrap_or("");
                let snippet: String = primary_body
                    .lines()
                    .map(str::trim)
                    .filter(|l| !l.is_empty() && !l.starts_with('#') && !l.starts_with("```"))
                    .take(2)
                    .collect::<Vec<_>>()
                    .join(" ");
                let canvases_all = read_canvases_from_doc_all(&entry.doc, false);
                let mut stroke_count: u32 = 0;
                let mut canvas_summaries = Vec::new();
                for c in &canvases_all {
                    let deleted: std::collections::HashSet<&str> = c
                        .transforms
                        .iter()
                        .filter(|t| t.deleted)
                        .map(|t| t.stroke_id.as_str())
                        .collect();
                    let active_strokes = c
                        .strokes
                        .iter()
                        .filter(|s| !deleted.contains(s.stroke_id.as_str()))
                        .count() as u32;
                    stroke_count += active_strokes;
                    if !c.is_inline {
                        let active_images = c.images.iter().filter(|img| !img.deleted).count() as u32;
                        canvas_summaries.push(PageCanvasSummary {
                            canvas_id: c.canvas_id.clone(),
                            title: c.title.clone(),
                            sort_order: c.sort_order,
                            stroke_count: active_strokes,
                            image_count: active_images,
                        });
                    }
                }
                let doc_summaries: Vec<PageDocumentSummary> = docs
                    .iter()
                    .map(|d| PageDocumentSummary {
                        doc_id: d.doc_id.clone(),
                        title: d.title.clone(),
                        sort_order: d.sort_order,
                        updated_at_utc: d.updated_at_utc,
                    })
                    .collect();
                let card_count = read_cards_from_doc(&entry.doc)
                    .iter()
                    .filter(|c| !c.archived)
                    .count() as u32;
                out.push(PageSummary {
                    meta,
                    snippet: snippet.chars().take(120).collect(),
                    stroke_count,
                    card_count,
                    markdown_file: entry.markdown_file.clone().unwrap_or_default(),
                    canvases: canvas_summaries,
                    documents: doc_summaries,
                    materials: read_materials_from_doc(&entry.doc, page_id, false)
                        .into_iter()
                        .map(|material| PageMaterialSummary {
                            material_id: material.material_id,
                            title: material.title,
                            file_name: material.file_name,
                            file_ext: material.file_ext,
                            kind: material.kind,
                            storage_mode: material.storage_mode,
                            sort_order: material.sort_order,
                            updated_at_utc: material.updated_at_utc,
                        })
                        .collect(),
                });
            }
        }
        out.sort_by(|a, b| b.meta.updated_at_utc.cmp(&a.meta.updated_at_utc));
        out
    }

    pub fn get_page_snapshot(&self, page_id: &str) -> SaltResult<PageSnapshot> {
        let pages = self.pages.read();
        let entry = pages
            .get(page_id)
            .ok_or_else(|| SaltError::PageNotFound(page_id.to_string()))?;
        let meta = read_meta_from_doc(&entry.doc, page_id)?;
        let documents = read_documents_from_doc(&entry.doc, &meta, false);
        let body_markdown = documents
            .iter()
            .find(|d| d.doc_id == MAIN_DOC_ID)
            .or_else(|| documents.first())
            .map(|d| d.body_markdown.clone())
            .unwrap_or_default();
        let canvases = read_canvases_from_doc_all(&entry.doc, false);
        let halos = self.read_local_halos(&entry.doc);
        let cards = read_cards_from_doc(&entry.doc);
        Ok(PageSnapshot {
            meta,
            body_markdown,
            canvases,
            documents,
            materials: read_materials_from_doc(&entry.doc, page_id, false),
            halos,
            cards,
            material_source_refs: read_json_map(&entry.doc, "material_source_refs"),
            card_source_refs: read_json_map(&entry.doc, "card_source_refs"),
            workflow_receipts: read_json_map(&entry.doc, "workflow_receipts"),
        })
    }

    pub fn get_page_meta(&self, page_id: &str) -> SaltResult<PageMeta> {
        let pages = self.pages.read();
        let entry = pages
            .get(page_id)
            .ok_or_else(|| SaltError::PageNotFound(page_id.into()))?;
        read_meta_from_doc(&entry.doc, page_id)
    }

    pub fn get_page_cards_and_logs(
        &self,
        page_id: &str,
    ) -> SaltResult<(Vec<FlashCard>, Vec<ReviewLog>)> {
        let pages = self.pages.read();
        let entry = pages
            .get(page_id)
            .ok_or_else(|| SaltError::PageNotFound(page_id.into()))?;
        if read_meta_from_doc(&entry.doc, page_id)?.is_deleted {
            return Err(SaltError::PageNotFound(page_id.into()));
        }
        Ok((
            read_cards_from_doc(&entry.doc),
            read_review_logs_from_doc(&entry.doc),
        ))
    }

    pub fn get_all_cards_and_logs(&self) -> (Vec<FlashCard>, Vec<ReviewLog>) {
        let pages = self.pages.read();
        let mut all_cards = Vec::new();
        let mut all_logs = Vec::new();
        for (page_id, entry) in pages.iter() {
            if let Ok(meta) = read_meta_from_doc(&entry.doc, page_id) {
                if meta.is_deleted {
                    continue;
                }
            }
            all_cards.extend(read_cards_from_doc(&entry.doc));
            all_logs.extend(read_review_logs_from_doc(&entry.doc));
        }
        (all_cards, all_logs)
    }

    /// Canonical SHA-256 hash over normalized Loro document state for bit-level convergence verification.
    pub fn compute_page_state_hash(&self, page_id: &str) -> SaltResult<String> {
        let pages = self.pages.read();
        let entry = pages
            .get(page_id)
            .ok_or_else(|| SaltError::PageNotFound(page_id.to_string()))?;
        let doc = &entry.doc;
        let meta = read_meta_from_doc(doc, page_id)?;
        let documents = read_documents_from_doc(doc, &meta, true);
        let body_markdown = documents
            .iter()
            .find(|d| d.doc_id == MAIN_DOC_ID)
            .map(|d| d.body_markdown.clone())
            .unwrap_or_default();
        let snap = PageSnapshot {
            meta,
            body_markdown,
            canvases: read_canvases_from_doc_all(doc, true),
            documents,
            materials: read_materials_from_doc(doc, page_id, true),
            halos: read_halos_from_doc(doc),
            cards: read_cards_from_doc(doc),
            material_source_refs: read_json_map(doc, "material_source_refs"),
            card_source_refs: read_json_map(doc, "card_source_refs"),
            workflow_receipts: read_json_map(doc, "workflow_receipts"),
        };
        let logs = read_review_logs_from_doc(doc);
        let study = reading::canonical_study_state(doc)?;
        drop(pages);
        let mut normalized = CanonicalPageState::from_snapshot(snap, logs, study);
        normalized.sort_deterministically();
        let bytes = serde_json::to_vec(&normalized).map_err(|e| SaltError::Crdt(e.to_string()))?;
        Ok(sha256_hex(&bytes))
    }

    // ------------------------------------------------------------------------
    // Delta Export, Manifest Maintenance & Remote Delta Import
    // ------------------------------------------------------------------------

    /// Flushes all dirty pages (and Vault root `inbox` doc) into append-only `{ts}_{seq}.delta` files under
    /// `.saltnote/sync/deltas/{my_device_id}/` and updates `{my_device_id}.json` manifest.
    pub fn flush_all_dirty_deltas(&self) -> SaltResult<Vec<DeltaEntry>> {
        let _maintenance = self.maintenance_read()?;
        let mut dirty_ids: Vec<String> = {
            let pages = self.pages.read();
            pages
                .iter()
                .filter(|(_, e)| e.dirty_since_export)
                .map(|(k, _)| k.clone())
                .collect()
        };
        if self.root_doc.read().dirty_since_export {
            dirty_ids.push(VAULT_ROOT_DOC_ID.to_string());
        }
        let mut created = Vec::new();
        for pid in dirty_ids {
            if let Some(entry) = self.flush_page_delta(&pid)? {
                created.push(entry);
            }
        }
        self.try_compact_wal_if_clean();
        Ok(created)
    }

    fn try_compact_wal_if_clean(&self) {
        let _flush_guard = self.flush_lock.lock();
        let pages = self.pages.read();
        let root = self.root_doc.read();
        if root.dirty_since_export || pages.values().any(|e| e.dirty_since_export) {
            return;
        }
        let _wal_guard = self.wal_lock.lock();
        let wal_path = self.paths.wal_path();
        if let Ok(meta) = fs::metadata(&wal_path) {
            if meta.len() > 0 {
                if let Ok(file) = OpenOptions::new().write(true).open(&wal_path) {
                    let _ = file.set_len(0);
                    let _ = file.sync_data();
                }
            }
        }
    }

    pub fn flush_page_delta(&self, page_id: &str) -> SaltResult<Option<DeltaEntry>> {
        let _maintenance = self.maintenance_read()?;
        self.flush_page_delta_unlocked(page_id)
    }

    fn flush_page_delta_unlocked(&self, page_id: &str) -> SaltResult<Option<DeltaEntry>> {
        let _flush_guard = self.flush_lock.lock();
        let is_root = page_id == VAULT_ROOT_DOC_ID;
        let (loro_bytes, new_vv) = if is_root {
            let root = self.root_doc.read();
            if !root.dirty_since_export {
                return Ok(None);
            }
            let current_vv = root.doc.oplog_vv();
            let bytes = if root.exported_vv.is_empty() {
                root.doc
                    .export(ExportMode::Snapshot)
                    .map_err(|e| SaltError::Crdt(e.to_string()))?
            } else {
                root.doc
                    .export(ExportMode::updates(&root.exported_vv))
                    .map_err(|e| SaltError::Crdt(e.to_string()))?
            };
            (bytes, current_vv)
        } else {
            let pages = self.pages.read();
            let Some(entry) = pages.get(page_id) else {
                return Err(SaltError::PageNotFound(page_id.to_string()));
            };
            if !entry.dirty_since_export {
                return Ok(None);
            }
            let current_vv = entry.doc.oplog_vv();
            let bytes = if entry.exported_vv.is_empty() {
                entry
                    .doc
                    .export(ExportMode::Snapshot)
                    .map_err(|e| SaltError::Crdt(e.to_string()))?
            } else {
                entry
                    .doc
                    .export(ExportMode::updates(&entry.exported_vv))
                    .map_err(|e| SaltError::Crdt(e.to_string()))?
            };
            (bytes, current_vv)
        };

        let now = now_utc_ms();
        let (device_id, device_name, seq) = {
            let mut st = self.device_state.write();
            st.last_seq += 1;
            (st.device_id.clone(), st.device_name.clone(), st.last_seq)
        };

        let packet = DeltaPacket {
            page_id: page_id.to_string(),
            device_id: device_id.clone(),
            seq,
            created_at_utc: now,
            loro_bytes,
        };
        let payload = serde_json::to_vec(&packet).map_err(|e| SaltError::Crdt(e.to_string()))?;
        let hash = sha256_hex(&payload);
        let filename = format!("{now}_{seq:08}.delta");
        let delta_path = self.paths.device_deltas_dir(&device_id).join(&filename);
        fs::create_dir_all(self.paths.device_deltas_dir(&device_id))
            .map_err(|e| SaltError::Io(e.to_string()))?;
        atomic_write_with_fallback(&delta_path, &payload)?;

        let delta_entry = DeltaEntry {
            seq,
            filename,
            sha256: hash,
            size_bytes: payload.len() as u64,
            page_id: page_id.to_string(),
            created_at_utc: now,
        };

        // Update local manifest
        let mut manifest = self.load_manifest(&device_id)?.unwrap_or(DeviceManifest {
            device_id: device_id.clone(),
            device_name,
            latest_seq: 0,
            updated_at_utc: now,
            deltas: Vec::new(),
        });
        manifest.latest_seq = seq;
        manifest.updated_at_utc = now;
        manifest.deltas.push(delta_entry.clone());
        let manifest_json =
            serde_json::to_string_pretty(&manifest).map_err(|e| SaltError::Io(e.to_string()))?;
        atomic_write_with_fallback(
            &self.paths.manifest_path(&device_id),
            manifest_json.as_bytes(),
        )?;

        // Persist updated device_state.json
        let state_json = serde_json::to_string_pretty(&*self.device_state.read())
            .map_err(|e| SaltError::Io(e.to_string()))?;
        atomic_write_with_fallback(&self.paths.device_state_path(), state_json.as_bytes())?;

        if is_root {
            let mut root = self.root_doc.write();
            let still_dirty = root.doc.oplog_vv() != new_vv;
            root.exported_vv = new_vv;
            root.dirty_since_export = still_dirty;
        } else if let Some(entry) = self.pages.write().get_mut(page_id) {
            let still_dirty = entry.doc.oplog_vv() != new_vv;
            entry.exported_vv = new_vv;
            entry.dirty_since_export = still_dirty;
        }

        Ok(Some(delta_entry))
    }

    pub fn load_manifest(&self, device_id: &str) -> SaltResult<Option<DeviceManifest>> {
        let p = self.paths.manifest_path(device_id);
        if !p.exists() {
            return Ok(None);
        }
        let raw = fs::read_to_string(p).map_err(|e| SaltError::Io(e.to_string()))?;
        let m = serde_json::from_str(&raw).map_err(|e| SaltError::Io(e.to_string()))?;
        Ok(Some(m))
    }

    /// Exports full snapshots for all pages & Vault root doc (used for P2P QUIC sync handshake).
    pub fn export_all_page_packets(&self) -> SaltResult<Vec<DeltaPacket>> {
        if self.wal_integrity_report().blocks_sync {
            return Err(SaltError::VerificationFailed("Vault integrity blocks sync".into()));
        }
        let dev = self.device_state();
        let pages = self.pages.read();
        let mut packets = Vec::with_capacity(pages.len() + 1);
        for (idx, (page_id, entry)) in pages.iter().enumerate() {
            let loro_bytes = entry
                .doc
                .export(ExportMode::Snapshot)
                .map_err(|e| SaltError::Crdt(e.to_string()))?;
            packets.push(DeltaPacket {
                page_id: page_id.clone(),
                device_id: dev.device_id.clone(),
                seq: dev.last_seq + idx as u64 + 1,
                created_at_utc: now_utc_ms(),
                loro_bytes,
            });
        }
        let root_bytes = self
            .root_doc
            .read()
            .doc
            .export(ExportMode::Snapshot)
            .map_err(|e| SaltError::Crdt(e.to_string()))?;
        if !root_bytes.is_empty() {
            packets.push(DeltaPacket {
                page_id: VAULT_ROOT_DOC_ID.to_string(),
                device_id: dev.device_id.clone(),
                seq: dev.last_seq + packets.len() as u64 + 1,
                created_at_utc: now_utc_ms(),
                loro_bytes: root_bytes,
            });
        }
        Ok(packets)
    }

    /// Exports encoded Loro `VersionVector` per page + Vault root doc for P2P V2 diff negotiation.
    pub fn export_page_version_vectors(&self) -> BTreeMap<String, Vec<u8>> {
        let mut out = BTreeMap::new();
        {
            let pages = self.pages.read();
            for (page_id, entry) in pages.iter() {
                out.insert(page_id.clone(), entry.doc.oplog_vv().encode());
            }
        }
        let root_vv = self.root_doc.read().doc.oplog_vv();
        if !root_vv.is_empty() {
            out.insert(VAULT_ROOT_DOC_ID.to_string(), root_vv.encode());
        }
        out
    }

    /// Exports ONLY missing page/root snapshots or incremental Loro updates relative to a peer's version vectors.
    pub fn export_diff_packets_against(
        &self,
        remote_vvs: &BTreeMap<String, Vec<u8>>,
    ) -> SaltResult<Vec<DeltaPacket>> {
        if self.wal_integrity_report().blocks_sync {
            return Err(SaltError::VerificationFailed("Vault integrity blocks sync".into()));
        }
        let dev = self.device_state();
        let mut packets = Vec::new();
        let mut idx = 0u64;

        let compute_diff = |doc: &LoroDoc, doc_id: &str| -> SaltResult<Option<Vec<u8>>> {
            let local_vv = doc.oplog_vv();
            if local_vv.is_empty() {
                return Ok(None);
            }
            let loro_bytes = match remote_vvs
                .get(doc_id)
                .and_then(|raw| VersionVector::decode(raw).ok())
            {
                Some(remote_vv) => {
                    let has_missing_ops = local_vv
                        .iter()
                        .any(|(&peer, &local_cnt)| remote_vv.get(&peer).copied().unwrap_or(0) < local_cnt);
                    if !has_missing_ops {
                        return Ok(None);
                    }
                    doc.export(ExportMode::updates(&remote_vv))
                        .map_err(|e| SaltError::Crdt(e.to_string()))?
                }
                None => doc
                    .export(ExportMode::Snapshot)
                    .map_err(|e| SaltError::Crdt(e.to_string()))?,
            };
            if loro_bytes.is_empty() {
                Ok(None)
            } else {
                Ok(Some(loro_bytes))
            }
        };

        {
            let pages = self.pages.read();
            for (page_id, entry) in pages.iter() {
                if let Some(loro_bytes) = compute_diff(&entry.doc, page_id)? {
                    idx += 1;
                    packets.push(DeltaPacket {
                        page_id: page_id.clone(),
                        device_id: dev.device_id.clone(),
                        seq: dev.last_seq + idx,
                        created_at_utc: now_utc_ms(),
                        loro_bytes,
                    });
                }
            }
        }
        {
            let root = self.root_doc.read();
            if let Some(loro_bytes) = compute_diff(&root.doc, VAULT_ROOT_DOC_ID)? {
                idx += 1;
                packets.push(DeltaPacket {
                    page_id: VAULT_ROOT_DOC_ID.to_string(),
                    device_id: dev.device_id.clone(),
                    seq: dev.last_seq + idx,
                    created_at_utc: now_utc_ms(),
                    loro_bytes,
                });
            }
        }
        Ok(packets)
    }

    /// Lists all immutable asset relative paths (`assets/xx/xxxx.webp`) without reading file bytes.
    pub fn list_asset_rel_paths(&self) -> SaltResult<Vec<String>> {
        let assets_root = self.paths.assets_dir();
        if !assets_root.exists() {
            return Ok(Vec::new());
        }
        let mut out = Vec::new();
        collect_asset_paths(&assets_root, "assets", &mut out)?;
        out.sort();
        Ok(out)
    }

    /// Reads only the requested immutable asset blobs (skipping unsafe or missing paths).
    pub fn read_assets_by_paths(&self, rel_paths: &[String]) -> SaltResult<Vec<(String, Vec<u8>)>> {
        let mut out = Vec::new();
        for rel in rel_paths {
            let Ok(full) = self.asset_abs_path_checked(rel) else {
                continue;
            };
            if full.is_file() {
                if let Ok(bytes) = fs::read(&full) {
                    out.push((rel.clone(), bytes));
                }
            }
        }
        Ok(out)
    }

    /// Exports all immutable WebP assets under `assets/` for complete P2P synchronization.
    pub fn export_all_assets(&self) -> SaltResult<Vec<(String, Vec<u8>)>> {
        let assets_root = self.paths.assets_dir();
        if !assets_root.exists() {
            return Ok(Vec::new());
        }
        let mut out = Vec::new();
        collect_asset_blobs(&assets_root, "assets", &mut out)?;
        Ok(out)
    }

    /// Imports a remote `.delta` payload, merges into Loro CRDT, persists into local peer delta dir,
    /// refreshes `.md` view, and broadcasts `DocChangeEvent` to `salt-intel`.
    pub fn import_delta_packet_bytes(&self, payload: &[u8]) -> SaltResult<String> {
        let _maintenance = self.maintenance_read()?;
        let packet: DeltaPacket = serde_json::from_slice(payload)
            .map_err(|e| SaltError::Sync(format!("Corrupt delta packet: {e}")))?;
        validate_safe_path_segment(&packet.device_id, "device_id")?;
        if packet.page_id != VAULT_ROOT_DOC_ID {
            validate_safe_path_segment(&packet.page_id, "page_id")?;
        }

        if packet.page_id == VAULT_ROOT_DOC_ID {
            let mut root = self.root_doc.write();
            let staged = self.stage_remote_doc(&root.doc, &packet.loro_bytes)?;
            self.persist_remote_packet(&packet, payload)?;
            root.doc = staged;
            drop(root);
            self.bump_inbox_sync_revision();
            self.bump_sync_revision();
            let _ = self.events_tx.send(DocChangeEvent::InboxUpdated);
            let _ = self.events_tx.send(DocChangeEvent::StudyPlanUpdated);
            return Ok(VAULT_ROOT_DOC_ID.to_string());
        }

        let (meta, projected_body, search_body, cards, logs, old_file) = {
            let mut pages = self.pages.write();
            let staged = if let Some(entry) = pages.get(&packet.page_id) {
                self.stage_remote_doc(&entry.doc, &packet.loro_bytes)?
            } else {
                self.stage_remote_doc(&self.new_loro_doc(), &packet.loro_bytes)?
            };
            let meta = read_meta_from_doc(&staged, &packet.page_id)?;
            let docs = read_documents_from_doc(&staged, &meta, false);
            let projected = render_page_documents_markdown(&docs);
            let combined = combine_documents_for_search(&docs);
            let cards = read_cards_from_doc(&staged);
            let logs = read_review_logs_from_doc(&staged);
            self.persist_remote_packet(&packet, payload)?;
            let entry = pages.entry(packet.page_id.clone()).or_insert_with(|| PageEntry {
                doc: self.new_loro_doc(),
                exported_vv: VersionVector::new(),
                dirty_since_export: false,
                markdown_file: None,
            });
            entry.doc = staged;
            (meta, projected, combined, cards, logs, entry.markdown_file.clone())
        };

        if meta.is_deleted {
            if let Some(prev) = old_file.as_deref() {
                if !prev.is_empty() {
                    let _ = fs::remove_file(self.paths.pages_dir().join(prev));
                }
            }
            let fallback_md = format_markdown_filename(&meta);
            let _ = fs::remove_file(self.paths.pages_dir().join(fallback_md));
            if let Some(entry) = self.pages.write().get_mut(&packet.page_id) {
                entry.markdown_file = None;
            }
            self.bump_sync_revision();
            let _ = self.events_tx.send(DocChangeEvent::PageDeleted {
                page_id: packet.page_id.clone(),
            });
            return Ok(packet.page_id);
        }

        let md_file = self.project_markdown_file(&meta, &projected_body, old_file.as_deref())?;
        if let Some(entry) = self.pages.write().get_mut(&packet.page_id) {
            entry.markdown_file = Some(md_file);
        }

        self.bump_sync_revision();

        let _ = self.events_tx.send(DocChangeEvent::PageUpdated {
            page_id: packet.page_id.clone(),
            meta,
            body_markdown: search_body,
        });
        let _ = self.events_tx.send(DocChangeEvent::CardsUpdated {
            page_id: packet.page_id.clone(),
            cards,
            review_logs: logs,
        });
        let _ = self.events_tx.send(DocChangeEvent::MaterialStudyUpdated {
            page_id: packet.page_id.clone(),
            material_id: None,
        });
        Ok(packet.page_id)
    }

    /// Import a manifest-backed remote delta. P2P snapshot packets use synthetic
    /// sequence numbers and must continue to use import_delta_packet_bytes.
    pub fn import_remote_delta(&self, payload: &[u8], device_id: &str, seq: u64) -> SaltResult<String> {
        let _maintenance = self.maintenance_read()?;
        let packet: DeltaPacket = serde_json::from_slice(payload).map_err(|e| SaltError::Sync(e.to_string()))?;
        if packet.device_id != device_id || packet.seq != seq {
            return Err(SaltError::VerificationFailed("Remote manifest packet identity mismatch".into()));
        }
        let page_id = self.import_delta_packet_bytes(payload)?;
        self.update_peer_watermark(device_id, seq)?;
        Ok(page_id)
    }

    pub fn update_peer_watermark(&self, peer_device_id: &str, seq: u64) -> SaltResult<()> {
        let _maintenance = self.maintenance_read()?;
        let mut st = self.device_state.write();
        let mut next = st.clone();
        let cur = next.peer_watermarks.entry(peer_device_id.to_string()).or_insert(0);
        *cur = (*cur).max(seq);
        let json = serde_json::to_vec_pretty(&next).map_err(|e| SaltError::Io(e.to_string()))?;
        atomic_write_with_fallback(&self.paths.device_state_path(), &json)?;
        *st = next;
        Ok(())
    }

    /// Exports all `.md` files and `assets/` into a standalone standard Markdown backup folder.
    pub fn export_markdown_backup(&self, target_dir: impl AsRef<Path>) -> SaltResult<u32> {
        let target = target_dir.as_ref();
        if let Ok(vault_canon) = fs::canonicalize(&self.paths.root) {
            let target_check = fs::canonicalize(target).or_else(|_| {
                let mut cur = target;
                while let Some(parent) = cur.parent() {
                    if let Ok(parent_canon) = fs::canonicalize(parent) {
                        if let Ok(rel) = target.strip_prefix(parent) {
                            return Ok(parent_canon.join(rel));
                        }
                        return Ok(parent_canon);
                    }
                    cur = parent;
                }
                Err(std::io::Error::new(
                    std::io::ErrorKind::NotFound,
                    "unresolvable target",
                ))
            });
            if let Ok(target_canon) = target_check {
                if target_canon == vault_canon || target_canon.starts_with(&vault_canon) {
                    return Err(SaltError::InvalidInput(
                        "Backup target directory cannot be inside the active vault directory"
                            .into(),
                    ));
                }
            }
        }
        let target_pages = target.join("pages");
        let target_assets = target.join("assets");
        fs::create_dir_all(&target_pages).map_err(|e| SaltError::Io(e.to_string()))?;
        fs::create_dir_all(&target_assets).map_err(|e| SaltError::Io(e.to_string()))?;

        let mut count = 0u32;
        for summary in self.list_pages() {
            let snap = self.get_page_snapshot(&summary.meta.page_id)?;
            let projected = render_page_documents_markdown(&snap.documents);
            let content = render_markdown_with_frontmatter(&snap.meta, &projected);
            let filename = format_markdown_filename(&snap.meta);
            fs::write(target_pages.join(filename), content)
                .map_err(|e| SaltError::Io(e.to_string()))?;
            count += 1;
        }

        if self.paths.assets_dir().exists() {
            copy_dir_recursive(&self.paths.assets_dir(), &target_assets)?;
        }
        Ok(count)
    }

    // ------------------------------------------------------------------------
    // Internal Helpers: WAL, Startup Replay, Markdown Projection
    // ------------------------------------------------------------------------

    fn new_loro_doc(&self) -> LoroDoc {
        let doc = LoroDoc::new();
        let _ = doc.set_peer_id(self.peer_id);
        doc
    }

    fn append_wal(&self, page_id: &str, loro_update: &[u8]) -> SaltResult<()> {
        let _guard = self.wal_lock.lock();
        self.append_wal_unlocked(page_id, loro_update)
    }

    fn append_wal_unlocked(&self, page_id: &str, loro_update: &[u8]) -> SaltResult<()> {
        let path = self.paths.wal_path();
        let new_file = !path.exists();
        let mut file = OpenOptions::new()
            .create(true)
            .append(true)
            .open(&path)
            .map_err(|e| SaltError::Io(format!("WAL open failed: {e}")))?;

        let pid_bytes = page_id.as_bytes();
        let pid_len = u16::try_from(pid_bytes.len()).map_err(|_| SaltError::InvalidInput("WAL page ID too long".into()))?;
        let data_len = u32::try_from(loro_update.len()).map_err(|_| SaltError::InvalidInput("WAL update too large".into()))?;
        let original_len = file
            .metadata()
            .map_err(|e| SaltError::Io(e.to_string()))?
            .len();
        if let Err(error) = file
            .write_all(&pid_len.to_le_bytes())
            .and_then(|_| file.write_all(pid_bytes))
            .and_then(|_| file.write_all(&data_len.to_le_bytes()))
            .and_then(|_| file.write_all(loro_update))
            .and_then(|_| file.flush())
            .and_then(|_| file.sync_data())
        {
            drop(file);
            OpenOptions::new()
                .write(true)
                .open(path)
                .and_then(|file| file.set_len(original_len).and_then(|_| file.sync_data()))
                .map_err(|rollback| SaltError::CommitUnknown {
                    operation_id: page_id.into(),
                    detail: format!("WAL write failed: {error}; recovery failed: {rollback}"),
                })?;
            return Err(SaltError::Io(format!("WAL write failed: {error}")));
        }
        #[cfg(unix)]
        if new_file {
            File::open(self.paths.local_dir()).and_then(|f| f.sync_all()).map_err(|e| SaltError::CommitUnknown {
                operation_id: page_id.into(), detail: format!("WAL directory sync failed: {e}"),
            })?;
        }
        #[cfg(not(unix))]
        let _ = new_file;
        Ok(())
    }

    fn project_markdown_file(
        &self,
        meta: &PageMeta,
        body: &str,
        previous_filename: Option<&str>,
    ) -> SaltResult<String> {
        let filename = format_markdown_filename(meta);
        if let Some(prev) = previous_filename {
            if prev != filename && !prev.is_empty() {
                let _ = fs::remove_file(self.paths.pages_dir().join(prev));
            }
        }
        let rendered = render_markdown_with_frontmatter(meta, body);
        atomic_write_with_fallback(&self.paths.pages_dir().join(&filename), rendered.as_bytes())?;
        Ok(filename)
    }
}

// ============================================================================
// Loro Container Serialization Helpers
// ============================================================================

fn write_meta_to_doc(doc: &LoroDoc, meta: &PageMeta) -> SaltResult<()> {
    let map = doc.get_map("meta");
    map.insert("page_id", meta.page_id.as_str())
        .map_err(|e| SaltError::Crdt(e.to_string()))?;
    map.insert("title", meta.title.as_str())
        .map_err(|e| SaltError::Crdt(e.to_string()))?;
    let mode_str = match meta.mode {
        PageMode::Journal => "journal",
        PageMode::Study => "study",
    };
    map.insert("mode", mode_str)
        .map_err(|e| SaltError::Crdt(e.to_string()))?;
    map.insert("is_private", meta.is_private)
        .map_err(|e| SaltError::Crdt(e.to_string()))?;
    let tags_json =
        serde_json::to_string(&meta.tags).map_err(|e| SaltError::Crdt(e.to_string()))?;
    map.insert("tags", tags_json)
        .map_err(|e| SaltError::Crdt(e.to_string()))?;
    map.insert("created_at_utc", meta.created_at_utc)
        .map_err(|e| SaltError::Crdt(e.to_string()))?;
    map.insert("updated_at_utc", meta.updated_at_utc)
        .map_err(|e| SaltError::Crdt(e.to_string()))?;
    map.insert("is_deleted", meta.is_deleted)
        .map_err(|e| SaltError::Crdt(e.to_string()))?;
    Ok(())
}

fn set_meta_updated_at(doc: &LoroDoc, updated_at_utc: i64) -> SaltResult<()> {
    let map = doc.get_map("meta");
    map.insert("updated_at_utc", updated_at_utc)
        .map_err(|e| SaltError::Crdt(e.to_string()))
}

fn touch_updated_at(doc: &LoroDoc) -> SaltResult<()> {
    set_meta_updated_at(doc, now_utc_ms())
}

fn read_meta_from_doc(doc: &LoroDoc, fallback_id: &str) -> SaltResult<PageMeta> {
    let val = doc.get_map("meta").get_deep_value();
    let LoroValue::Map(m) = val else {
        return Err(SaltError::Crdt("Invalid meta container".into()));
    };
    let get_str = |k: &str| -> Option<String> {
        match m.get(k) {
            Some(LoroValue::String(s)) => Some(s.to_string()),
            _ => None,
        }
    };
    let get_i64 = |k: &str| -> i64 {
        match m.get(k) {
            Some(LoroValue::I64(n)) => *n,
            _ => 0,
        }
    };
    let get_bool = |k: &str| -> bool {
        match m.get(k) {
            Some(LoroValue::Bool(b)) => *b,
            _ => false,
        }
    };
    let mode = match get_str("mode").as_deref() {
        Some("journal") => PageMode::Journal,
        _ => PageMode::Study,
    };
    let tags = get_str("tags")
        .and_then(|s| serde_json::from_str::<Vec<String>>(&s).ok())
        .unwrap_or_default();

    let resolved_page_id = get_str("page_id").unwrap_or_else(|| fallback_id.to_string());
    let legacy_deleted = get_bool("is_deleted");
    let (effective_deleted, _, _) = trash::evaluate_effective_deletion(
        doc,
        salt_types::TrashTargetKind::Page,
        &resolved_page_id,
        legacy_deleted,
    );

    Ok(PageMeta {
        page_id: resolved_page_id,
        title: get_str("title").unwrap_or_else(|| "未命名笔记".into()),
        mode,
        is_private: get_bool("is_private"),
        tags,
        created_at_utc: get_i64("created_at_utc"),
        updated_at_utc: get_i64("updated_at_utc"),
        is_deleted: effective_deleted,
    })
}

fn doc_text_container_name(doc_id: &str) -> String {
    if doc_id == MAIN_DOC_ID {
        "body".to_string()
    } else {
        format!("doc_body_{doc_id}")
    }
}

fn read_canvases_from_doc_all(doc: &LoroDoc, include_deleted: bool) -> Vec<CanvasSnapshot> {
    let canvas_root = match doc.get_map("canvas").get_deep_value() {
        LoroValue::Map(m) => m,
        _ => Default::default(),
    };
    let meta_root = match doc.get_map("canvas_meta").get_deep_value() {
        LoroValue::Map(m) => m,
        _ => Default::default(),
    };

    let mut all_ids: std::collections::BTreeSet<String> = std::collections::BTreeSet::new();
    for k in canvas_root.keys() {
        all_ids.insert(k.clone());
    }
    for k in meta_root.keys() {
        all_ids.insert(k.clone());
    }
    all_ids.insert(MAIN_CANVAS_ID.to_string());

    let mut out = Vec::new();
    for canvas_id in all_ids {
        let is_inline = canvas_id.starts_with("inline-");
        let meta_map = match meta_root.get(&canvas_id) {
            Some(LoroValue::Map(m)) => Some(m),
            _ => None,
        };
        let title = meta_map
            .and_then(|m| match m.get("title") {
                Some(LoroValue::String(s)) => Some(s.to_string()),
                _ => None,
            })
            .unwrap_or_default();
        let sort_order = meta_map
            .and_then(|m| match m.get("sort_order") {
                Some(LoroValue::I64(n)) => Some(*n),
                _ => None,
            })
            .unwrap_or_else(|| if canvas_id == MAIN_CANVAS_ID { 0 } else { 1 });
        let created_at_utc = meta_map
            .and_then(|m| match m.get("created_at_utc") {
                Some(LoroValue::I64(n)) => Some(*n),
                _ => None,
            })
            .unwrap_or(0);
        let deleted = meta_map
            .and_then(|m| match m.get("deleted") {
                Some(LoroValue::Bool(b)) => Some(*b),
                _ => None,
            })
            .unwrap_or(false);

        let mut strokes = Vec::new();
        let mut transforms = Vec::new();
        let mut images = Vec::new();
        if let Some(LoroValue::Map(c_map)) = canvas_root.get(&canvas_id) {
            if let Some(LoroValue::Map(sm)) = c_map.get("strokes") {
                for v in sm.values() {
                    if let LoroValue::String(s) = v {
                        if let Ok(st) = serde_json::from_str::<DeltaStroke>(s) {
                            strokes.push(st);
                        }
                    }
                }
            }
            if let Some(LoroValue::Map(tm)) = c_map.get("transforms") {
                for v in tm.values() {
                    if let LoroValue::String(s) = v {
                        if let Ok(tr) = serde_json::from_str::<StrokeTransform>(s) {
                            transforms.push(tr);
                        }
                    }
                }
            }
            if let Some(LoroValue::Map(im)) = c_map.get("images") {
                for v in im.values() {
                    if let LoroValue::String(s) = v {
                        if let Ok(node) = serde_json::from_str::<CanvasImageNode>(s) {
                            images.push(node);
                        }
                    }
                }
            }
        }
        strokes.sort_by(|a, b| a.created_at_utc.cmp(&b.created_at_utc).then(a.stroke_id.cmp(&b.stroke_id)));
        transforms.sort_by(|a, b| a.stroke_id.cmp(&b.stroke_id));
        images.sort_by(|a, b| a.image_id.cmp(&b.image_id));
        out.push(CanvasSnapshot {
            canvas_id,
            title,
            sort_order,
            created_at_utc,
            is_inline,
            deleted,
            strokes,
            transforms,
            images,
        });
    }

    // Safety guard: never allow every standalone canvas to be deleted concurrently across offline devices.
    if !out.iter().any(|c| !c.is_inline && !c.deleted) {
        if let Some(main_c) = out.iter_mut().find(|c| c.canvas_id == MAIN_CANVAS_ID) {
            main_c.deleted = false;
        }
    }

    if !include_deleted {
        out.retain(|c| !c.deleted);
    }

    out.sort_by(|a, b| {
        a.is_inline
            .cmp(&b.is_inline)
            .then(a.deleted.cmp(&b.deleted))
            .then(a.sort_order.cmp(&b.sort_order))
            .then(a.created_at_utc.cmp(&b.created_at_utc))
            .then(a.canvas_id.cmp(&b.canvas_id))
    });
    out
}

fn read_documents_from_doc(
    doc: &LoroDoc,
    meta: &PageMeta,
    include_deleted: bool,
) -> Vec<PageDocumentSnapshot> {
    let meta_root = match doc.get_map("doc_meta").get_deep_value() {
        LoroValue::Map(m) => m,
        _ => Default::default(),
    };
    let mut all_ids: std::collections::BTreeSet<String> = std::collections::BTreeSet::new();
    for k in meta_root.keys() {
        all_ids.insert(k.clone());
    }
    all_ids.insert(MAIN_DOC_ID.to_string());

    let mut out = Vec::new();
    for doc_id in all_ids {
        let d_map = match meta_root.get(&doc_id) {
            Some(LoroValue::Map(m)) => Some(m),
            _ => None,
        };
        let title = d_map
            .and_then(|m| match m.get("title") {
                Some(LoroValue::String(s)) => Some(s.to_string()),
                _ => None,
            })
            .unwrap_or_default();
        let sort_order = d_map
            .and_then(|m| match m.get("sort_order") {
                Some(LoroValue::I64(n)) => Some(*n),
                _ => None,
            })
            .unwrap_or_else(|| if doc_id == MAIN_DOC_ID { 0 } else { 1 });
        let created_at_utc = d_map
            .and_then(|m| match m.get("created_at_utc") {
                Some(LoroValue::I64(n)) => Some(*n),
                _ => None,
            })
            .unwrap_or(meta.created_at_utc);
        let updated_at_utc = d_map
            .and_then(|m| match m.get("updated_at_utc") {
                Some(LoroValue::I64(n)) => Some(*n),
                _ => None,
            })
            .unwrap_or(meta.updated_at_utc);
        let deleted = d_map
            .and_then(|m| match m.get("deleted") {
                Some(LoroValue::Bool(b)) => Some(*b),
                _ => None,
            })
            .unwrap_or(false);

        let container = doc_text_container_name(&doc_id);
        let body_markdown = doc.get_text(container.as_str()).to_string();
        out.push(PageDocumentSnapshot {
            doc_id,
            title,
            body_markdown,
            sort_order,
            created_at_utc,
            updated_at_utc,
            deleted,
        });
    }

    if !out.iter().any(|d| !d.deleted) {
        if let Some(main_d) = out.iter_mut().find(|d| d.doc_id == MAIN_DOC_ID) {
            main_d.deleted = false;
        }
    }

    if !include_deleted {
        out.retain(|d| !d.deleted);
    }

    out.sort_by(|a, b| {
        a.deleted
            .cmp(&b.deleted)
            .then(a.sort_order.cmp(&b.sort_order))
            .then(a.created_at_utc.cmp(&b.created_at_utc))
            .then(a.doc_id.cmp(&b.doc_id))
    });
    out
}

fn validate_material_location(location: &str) -> SaltResult<()> {
    if location.trim().is_empty() {
        return Err(SaltError::InvalidInput(
            "Material location cannot be empty".into(),
        ));
    }
    Ok(())
}

fn material_basename(file_name: &str) -> &str {
    file_name
        .rsplit(['/', '\\'])
        .next()
        .unwrap_or_default()
        .trim()
}

fn material_title(title: Option<String>, file_name: &str) -> String {
    title
        .filter(|title| !title.trim().is_empty())
        .unwrap_or_else(|| file_name.into())
}

fn read_material_file(path: &Path) -> SaltResult<Vec<u8>> {
    let metadata = fs::metadata(path).map_err(|e| SaltError::Io(e.to_string()))?;
    if !metadata.is_file() {
        return Err(SaltError::InvalidInput(
            "Material source must be a regular file".into(),
        ));
    }
    let too_large = || SaltError::InvalidInput("Material exceeds the 100 MiB limit".into());
    if metadata.len() > MAX_VAULT_MATERIAL_BYTES {
        return Err(too_large());
    }
    let mut bytes = Vec::new();
    File::open(path)
        .map_err(|e| SaltError::Io(e.to_string()))?
        .take(MAX_VAULT_MATERIAL_BYTES + 1)
        .read_to_end(&mut bytes)
        .map_err(|e| SaltError::Io(e.to_string()))?;
    if bytes.len() as u64 > MAX_VAULT_MATERIAL_BYTES {
        return Err(too_large());
    }
    Ok(bytes)
}

fn material_map(doc: &LoroDoc, material_id: &str) -> SaltResult<LoroMap> {
    doc.get_map("materials")
        .ensure_mergeable_map(material_id)
        .map_err(|e| SaltError::Crdt(e.to_string()))
}

fn write_new_material(doc: &LoroDoc, material: &PageMaterial) -> SaltResult<()> {
    let map = material_map(doc, &material.material_id)?;
    write_material_fields(
        &map,
        [
            ("title", material.title.as_str().into()),
            ("file_name", material.file_name.as_str().into()),
            ("file_ext", material.file_ext.as_str().into()),
            ("mime_type", material.mime_type.as_str().into()),
            ("kind", material.kind.as_str().into()),
            (
                "source_device_id",
                material.source_device_id.as_str().into(),
            ),
            (
                "source_device_name",
                material.source_device_name.as_str().into(),
            ),
            ("note", material.note.as_str().into()),
            ("sort_order", material.sort_order.into()),
            ("created_at_utc", material.created_at_utc.into()),
            ("updated_at_utc", material.updated_at_utc.into()),
            ("deleted", material.deleted.into()),
        ],
    )?;
    write_material_asset_fields(&map, material)
}

fn write_material_asset_fields(map: &LoroMap, material: &PageMaterial) -> SaltResult<()> {
    write_material_fields(
        map,
        [
            ("storage_mode", material.storage_mode.as_str().into()),
            (
                "asset_rel_path",
                material
                    .asset_rel_path
                    .as_deref()
                    .map_or(LoroValue::Null, Into::into),
            ),
            (
                "asset_hash",
                material
                    .asset_hash
                    .as_deref()
                    .map_or(LoroValue::Null, Into::into),
            ),
            ("file_size_bytes", (material.file_size_bytes as i64).into()),
        ],
    )
}

fn write_material_fields(
    map: &LoroMap,
    fields: impl IntoIterator<Item = (&'static str, LoroValue)>,
) -> SaltResult<()> {
    for (key, value) in fields {
        map.insert(key, value)
            .map_err(|e| SaltError::Crdt(e.to_string()))?;
    }
    Ok(())
}

fn material_not_found(material_id: &str) -> SaltError {
    SaltError::InvalidInput(format!("Material {material_id} not found"))
}

fn find_page_material(
    doc: &LoroDoc,
    page_id: &str,
    material_id: &str,
    include_deleted: bool,
) -> SaltResult<PageMaterial> {
    if let Some(value) = doc.get_map("materials").get(material_id) {
        if let LoroValue::Map(map) = value.get_deep_value() {
            let material = read_material(&map, page_id, material_id);
            if include_deleted || !material.deleted {
                return Ok(material);
            }
        }
    }
    Err(material_not_found(material_id))
}

fn read_materials_from_doc(
    doc: &LoroDoc,
    page_id: &str,
    include_deleted: bool,
) -> Vec<PageMaterial> {
    let LoroValue::Map(root) = doc.get_map("materials").get_deep_value() else {
        return Vec::new();
    };
    let mut materials: Vec<_> = root
        .iter()
        .filter_map(|(id, value)| {
            let LoroValue::Map(map) = value else {
                return None;
            };
            let material = read_material(map, page_id, id);
            (include_deleted || !material.deleted).then_some(material)
        })
        .collect();
    materials.sort_by(|a, b| {
        (a.sort_order, a.created_at_utc, &a.material_id).cmp(&(
            b.sort_order,
            b.created_at_utc,
            &b.material_id,
        ))
    });
    materials
}

fn read_material(map: &LoroMapValue, page_id: &str, material_id: &str) -> PageMaterial {
    let string = |key| match map.get(key) {
        Some(LoroValue::String(s)) => Some(s.to_string()),
        _ => None,
    };
    let integer = |key| match map.get(key) {
        Some(LoroValue::I64(n)) => *n,
        _ => 0,
    };
    let file_ext = string("file_ext").unwrap_or_else(|| "bin".into());
    let kind = string("kind")
        .and_then(|kind| serde_json::from_value(serde_json::Value::String(kind)).ok())
        .unwrap_or_else(|| MaterialKind::from_extension(&file_ext));
    let storage_mode = match map.get("storage_mode") {
        Some(LoroValue::String(mode))
            if mode.as_str() == MaterialStorageMode::VaultAsset.as_str() =>
        {
            MaterialStorageMode::VaultAsset
        }
        _ => MaterialStorageMode::LocalLink,
    };
    PageMaterial {
        material_id: material_id.into(),
        page_id: page_id.into(),
        title: string("title").unwrap_or_default(),
        file_name: string("file_name").unwrap_or_default(),
        mime_type: string("mime_type").unwrap_or_else(|| mime_type_for_extension(&file_ext).into()),
        file_ext,
        kind,
        storage_mode,
        asset_rel_path: string("asset_rel_path"),
        asset_hash: string("asset_hash"),
        file_size_bytes: u64::try_from(integer("file_size_bytes")).unwrap_or_default(),
        source_device_id: string("source_device_id").unwrap_or_default(),
        source_device_name: string("source_device_name").unwrap_or_default(),
        note: string("note").unwrap_or_default(),
        sort_order: integer("sort_order"),
        created_at_utc: integer("created_at_utc"),
        updated_at_utc: integer("updated_at_utc"),
        deleted: matches!(map.get("deleted"), Some(LoroValue::Bool(true))),
    }
}

pub fn combine_documents_for_search(docs: &[PageDocumentSnapshot]) -> String {
    let mut parts = Vec::new();
    for d in docs.iter().filter(|d| !d.deleted) {
        if !d.title.trim().is_empty() {
            parts.push(d.title.trim().to_string());
        }
        if !d.body_markdown.trim().is_empty() {
            parts.push(d.body_markdown.clone());
        }
    }
    parts.join("\n\n")
}

pub fn render_page_documents_markdown(docs: &[PageDocumentSnapshot]) -> String {
    let active: Vec<&PageDocumentSnapshot> = docs.iter().filter(|d| !d.deleted).collect();
    if active.is_empty() {
        return String::new();
    }
    if active.len() == 1 {
        return active[0].body_markdown.clone();
    }
    let mut out = active[0].body_markdown.clone();
    for doc in &active[1..] {
        let label = if doc.title.trim().is_empty() {
            doc.doc_id.as_str()
        } else {
            doc.title.trim()
        };
        if !out.trim_end().is_empty() {
            out.push_str("\n\n");
        }
        out.push_str(&format!(
            "---\n\n<!-- salt-doc: {} | {} -->\n\n{}",
            doc.doc_id, label, doc.body_markdown
        ));
    }
    out
}

pub fn extract_markdown_asset_paths(markdown: &str) -> Vec<String> {
    let mut out = Vec::new();
    let bytes = markdown.as_bytes();
    let mut i = 0;
    while i + 1 < bytes.len() {
        if bytes[i] == b']' && bytes[i + 1] == b'(' {
            let start = i + 2;
            if let Some(rel_end) = markdown[start..].find(')') {
                let raw = markdown[start..start + rel_end].trim();
                let target = if let Some(after_lt) = raw.strip_prefix('<') {
                    after_lt.split('>').next().unwrap_or("")
                } else {
                    raw.split_whitespace().next().unwrap_or("")
                };
                let unescaped = target
                    .trim()
                    .replace('\\', "/")
                    .replace("%20", " ");
                let cleaned = unescaped
                    .trim_start_matches("./")
                    .trim_start_matches('/');
                if cleaned.starts_with("assets/") && validate_safe_asset_rel_path(cleaned).is_ok() {
                    out.push(cleaned.to_string());
                }
                i = start + rel_end + 1;
                continue;
            }
        }
        i += 1;
    }
    out
}

fn normalize_ui_prefs(mut prefs: LocalUiPrefs) -> LocalUiPrefs {
    let defaults = default_pen_palette_argb();
    if prefs.pen_palette_argb.len() < 5 {
        for idx in prefs.pen_palette_argb.len()..5 {
            prefs.pen_palette_argb.push(defaults[idx]);
        }
    } else if prefs.pen_palette_argb.len() > 5 {
        prefs.pen_palette_argb.truncate(5);
    }
    if prefs.recent_custom_colors_argb.len() > 8 {
        prefs.recent_custom_colors_argb.truncate(8);
    }
    if prefs.recent_pages.len() > 20 {
        prefs.recent_pages.truncate(20);
    }
    if prefs.recent_cards.len() > 20 {
        prefs.recent_cards.truncate(20);
    }
    if !matches!(
        prefs.default_document_layout.as_str(),
        "split" | "edit_only" | "preview_only"
    ) {
        prefs.default_document_layout = LocalUiPrefs::default().default_document_layout;
    }
    prefs
}

fn write_halo(doc: &LoroDoc, halo: &HaloAnnotation) -> SaltResult<()> {
    let encoded = serde_json::to_string(halo).map_err(|e| SaltError::Crdt(e.to_string()))?;
    doc.get_map("halos")
        .insert(&halo.halo_id, encoded)
        .map_err(|e| SaltError::Crdt(e.to_string()))?;
    Ok(())
}

fn find_halo(doc: &LoroDoc, halo_id: &str) -> SaltResult<HaloAnnotation> {
    read_halos_from_doc(doc)
        .into_iter()
        .find(|halo| halo.halo_id == halo_id)
        .ok_or_else(|| SaltError::InvalidInput(format!("Halo {halo_id} not found")))
}

fn read_halos_from_doc(doc: &LoroDoc) -> Vec<HaloAnnotation> {
    let val = doc.get_map("halos").get_deep_value();
    let LoroValue::Map(m) = val else {
        return Vec::new();
    };
    let mut out: Vec<HaloAnnotation> = m
        .values()
        .filter_map(|v| match v {
            LoroValue::String(s) => serde_json::from_str(s).ok(),
            _ => None,
        })
        .collect();
    out.sort_by(|a, b| a.created_at_utc.cmp(&b.created_at_utc).then(a.halo_id.cmp(&b.halo_id)));
    out
}

/// Validates that an asset relative path points strictly under `assets/` with normal path segments.
pub fn validate_safe_asset_rel_path(rel_path: &str) -> SaltResult<()> {
    if rel_path.is_empty()
        || rel_path.contains('\0')
        || rel_path.contains('\\')
        || rel_path.ends_with('/')
        || !rel_path.starts_with("assets/")
    {
        return Err(SaltError::InvalidInput(format!(
            "Unsafe asset path: {rel_path}"
        )));
    }
    let mut normal_count = 0usize;
    for comp in Path::new(rel_path).components() {
        match comp {
            Component::Normal(seg) => {
                if seg.to_string_lossy().is_empty() {
                    return Err(SaltError::InvalidInput(format!(
                        "Empty path segment in asset path: {rel_path}"
                    )));
                }
                normal_count += 1;
            }
            _ => {
                return Err(SaltError::InvalidInput(format!(
                    "Disallowed path component in asset path: {rel_path}"
                )));
            }
        }
    }
    if normal_count < 2 {
        return Err(SaltError::InvalidInput(format!(
            "Incomplete asset path: {rel_path}"
        )));
    }
    Ok(())
}

#[derive(Debug, Clone, Serialize, Deserialize)]
struct InboxItemBase {
    inbox_id: String,
    kind: InboxKind,
    created_at_utc: i64,
    source_device_id: String,
    payload: InboxPayload,
}

fn parse_transcript_status(raw: &str) -> TranscriptStatus {
    match raw {
        "pending" => TranscriptStatus::Pending,
        "processing" => TranscriptStatus::Processing,
        "waiting_for_lan_relay" => TranscriptStatus::WaitingForLanRelay,
        "completed" => TranscriptStatus::Completed,
        "failed" => TranscriptStatus::Failed,
        _ => TranscriptStatus::NotApplicable,
    }
}

fn ensure_inbox_v2_item_map(doc: &LoroDoc, inbox_id: &str) -> SaltResult<LoroMap> {
    let v2 = doc.get_map("inbox_v2");
    let item_map = v2
        .ensure_mergeable_map(inbox_id)
        .map_err(|e| SaltError::Crdt(e.to_string()))?;

    let has_base = match item_map.get_deep_value() {
        LoroValue::Map(m) => m.contains_key("base"),
        _ => false,
    };
    if !has_base {
        let legacy_item = match doc.get_map("inbox").get_deep_value() {
            LoroValue::Map(m) => m.get(inbox_id).and_then(|v| match v {
                LoroValue::String(s) => serde_json::from_str::<InboxItem>(s).ok(),
                _ => None,
            }),
            _ => None,
        };
        let legacy = legacy_item
            .ok_or_else(|| SaltError::InvalidInput(format!("Inbox item {inbox_id} not found")))?;
        let base = InboxItemBase {
            inbox_id: legacy.inbox_id.clone(),
            kind: legacy.kind,
            created_at_utc: legacy.created_at_utc,
            source_device_id: legacy.source_device_id.clone(),
            payload: legacy.payload.clone(),
        };
        let base_json = serde_json::to_string(&base).map_err(|e| SaltError::Crdt(e.to_string()))?;
        item_map
            .insert("base", base_json)
            .map_err(|e| SaltError::Crdt(e.to_string()))?;
        let existing_keys: std::collections::HashSet<String> = match item_map.get_deep_value() {
            LoroValue::Map(m) => m.keys().cloned().collect(),
            _ => std::collections::HashSet::new(),
        };
        if !existing_keys.contains("is_private") {
            item_map
                .insert("is_private", legacy.is_private)
                .map_err(|e| SaltError::Crdt(e.to_string()))?;
        }
        if !existing_keys.contains("transcript_status") {
            item_map
                .insert(
                    "transcript_status",
                    legacy.ai_enrichment.transcript_status.as_str(),
                )
                .map_err(|e| SaltError::Crdt(e.to_string()))?;
        }
        if !existing_keys.contains("transcript_text") {
            if let Some(txt) = legacy.ai_enrichment.transcript_text.as_deref() {
                item_map
                    .insert("transcript_text", txt)
                    .map_err(|e| SaltError::Crdt(e.to_string()))?;
            }
        }
        if !existing_keys.contains("summary_text") {
            if let Some(sum) = legacy.ai_enrichment.summary_text.as_deref() {
                item_map
                    .insert("summary_text", sum)
                    .map_err(|e| SaltError::Crdt(e.to_string()))?;
            }
        }
        if !existing_keys.contains("auto_tags") && !legacy.ai_enrichment.auto_tags.is_empty() {
            let tags_json = serde_json::to_string(&legacy.ai_enrichment.auto_tags)
                .map_err(|e| SaltError::Crdt(e.to_string()))?;
            item_map
                .insert("auto_tags", tags_json)
                .map_err(|e| SaltError::Crdt(e.to_string()))?;
        }
        if !existing_keys.contains("archived") && legacy.state == InboxState::Archived {
            item_map
                .insert("archived", true)
                .map_err(|e| SaltError::Crdt(e.to_string()))?;
        }
        if !existing_keys.contains("deleted") && legacy.state == InboxState::Deleted {
            item_map
                .insert("deleted", true)
                .map_err(|e| SaltError::Crdt(e.to_string()))?;
        }
        if !existing_keys.contains("consumed_page_id") {
            if let Some(pid) = legacy.consumption.consumed_page_id.as_deref() {
                item_map
                    .insert("consumed_page_id", pid)
                    .map_err(|e| SaltError::Crdt(e.to_string()))?;
            }
        }
        if !existing_keys.contains("consumed_block_id") {
            if let Some(bid) = legacy.consumption.consumed_block_id.as_deref() {
                item_map
                    .insert("consumed_block_id", bid)
                    .map_err(|e| SaltError::Crdt(e.to_string()))?;
            }
        }
        if !existing_keys.contains("consumed_at_utc") {
            if let Some(ts) = legacy.consumption.consumed_at_utc {
                item_map
                    .insert("consumed_at_utc", ts)
                    .map_err(|e| SaltError::Crdt(e.to_string()))?;
            }
        }
    }
    Ok(item_map)
}

fn read_inbox_from_doc(doc: &LoroDoc) -> Vec<InboxItem> {
    let mut items_map: HashMap<String, InboxItem> = HashMap::new();

    if let LoroValue::Map(legacy_map) = doc.get_map("inbox").get_deep_value() {
        for (id, v) in legacy_map.iter() {
            if let LoroValue::String(s) = v {
                if let Ok(item) = serde_json::from_str::<InboxItem>(s) {
                    items_map.insert(id.clone(), item);
                }
            }
        }
    }

    if let LoroValue::Map(v2_map) = doc.get_map("inbox_v2").get_deep_value() {
        for (inbox_id, val) in v2_map.iter() {
            let LoroValue::Map(fields) = val else {
                continue;
            };
            let base_opt = fields
                .get("base")
                .and_then(|v| match v {
                    LoroValue::String(s) => serde_json::from_str::<InboxItemBase>(s).ok(),
                    _ => None,
                })
                .map(|b| InboxItem {
                    inbox_id: b.inbox_id,
                    kind: b.kind,
                    created_at_utc: b.created_at_utc,
                    source_device_id: b.source_device_id,
                    is_private: false,
                    state: InboxState::Unprocessed,
                    payload: b.payload,
                    ai_enrichment: InboxAiEnrichment::default(),
                    consumption: InboxConsumption::default(),
                })
                .or_else(|| items_map.get(inbox_id).cloned());

            let Some(mut item) = base_opt else {
                continue;
            };

            if let Some(LoroValue::Bool(p)) = fields.get("is_private") {
                item.is_private = *p;
            }
            if let Some(LoroValue::String(s)) = fields.get("transcript_status") {
                item.ai_enrichment.transcript_status = parse_transcript_status(s);
            }
            if let Some(LoroValue::String(s)) = fields.get("transcript_text") {
                item.ai_enrichment.transcript_text = Some(s.to_string());
            }
            if let Some(LoroValue::String(s)) = fields.get("summary_text") {
                item.ai_enrichment.summary_text = Some(s.to_string());
            }
            if let Some(LoroValue::String(s)) = fields.get("auto_tags") {
                if let Ok(tags) = serde_json::from_str::<Vec<String>>(s) {
                    item.ai_enrichment.auto_tags = tags;
                }
            }
            if let Some(LoroValue::String(s)) = fields.get("consumed_page_id") {
                item.consumption.consumed_page_id = Some(s.to_string());
            }
            if let Some(LoroValue::String(s)) = fields.get("consumed_block_id") {
                item.consumption.consumed_block_id = Some(s.to_string());
            }
            if let Some(LoroValue::I64(ts)) = fields.get("consumed_at_utc") {
                item.consumption.consumed_at_utc = Some(*ts);
            }

            let is_deleted = matches!(fields.get("deleted"), Some(LoroValue::Bool(true)))
                || item.state == InboxState::Deleted;
            let is_archived = matches!(fields.get("archived"), Some(LoroValue::Bool(true)))
                || item.state == InboxState::Archived
                || item.consumption.consumed_page_id.is_some();
            item.state = if is_deleted {
                InboxState::Deleted
            } else if is_archived {
                InboxState::Archived
            } else {
                InboxState::Unprocessed
            };

            items_map.insert(inbox_id.clone(), item);
        }
    }

    items_map.into_values().collect()
}

fn read_cards_from_doc(doc: &LoroDoc) -> Vec<FlashCard> {
    let val = doc.get_map("cards").get_deep_value();
    let LoroValue::Map(m) = val else {
        return Vec::new();
    };
    let mut out: Vec<FlashCard> = m
        .values()
        .filter_map(|v| match v {
            LoroValue::String(s) => serde_json::from_str(s).ok(),
            _ => None,
        })
        .collect();
    out.sort_by(|a, b| a.created_at_utc.cmp(&b.created_at_utc).then(a.card_id.cmp(&b.card_id)));
    out
}

fn read_review_logs_from_doc(doc: &LoroDoc) -> Vec<ReviewLog> {
    let val = doc.get_list("fsrs_logs").get_deep_value();
    let LoroValue::List(list) = val else {
        return Vec::new();
    };
    let mut out: Vec<ReviewLog> = list
        .iter()
        .filter_map(|v| match v {
            LoroValue::String(s) => serde_json::from_str(s).ok(),
            _ => None,
        })
        .collect();
    out.sort_by(|a, b| {
        a.reviewed_at_utc
            .cmp(&b.reviewed_at_utc)
            .then(a.log_id.cmp(&b.log_id))
    });
    out
}

#[derive(Serialize)]
struct CanonicalPageState {
    meta: PageMeta,
    body_markdown: String,
    canvases: Vec<CanvasSnapshot>,
    documents: Vec<PageDocumentSnapshot>,
    #[serde(skip_serializing_if = "Vec::is_empty")]
    materials: Vec<PageMaterial>,
    halos: Vec<HaloAnnotation>,
    cards: Vec<FlashCard>,
    review_logs: Vec<ReviewLog>,
    #[serde(skip_serializing_if = "BTreeMap::is_empty")]
    material_source_refs: BTreeMap<String, MaterialSourceRef>,
    #[serde(skip_serializing_if = "BTreeMap::is_empty")]
    card_source_refs: BTreeMap<String, Vec<String>>,
    #[serde(skip_serializing_if = "BTreeMap::is_empty")]
    workflow_receipts: BTreeMap<String, WorkflowCommitReceipt>,
    #[serde(flatten)]
    study: BTreeMap<&'static str, serde_json::Value>,
}

impl CanonicalPageState {
    fn from_snapshot(
        snap: PageSnapshot,
        review_logs: Vec<ReviewLog>,
        study: BTreeMap<&'static str, serde_json::Value>,
    ) -> Self {
        Self {
            meta: snap.meta,
            body_markdown: snap.body_markdown,
            canvases: snap.canvases,
            documents: snap.documents,
            materials: snap.materials,
            halos: snap.halos,
            cards: snap.cards,
            review_logs,
            material_source_refs: snap.material_source_refs,
            card_source_refs: snap.card_source_refs,
            workflow_receipts: snap.workflow_receipts,
            study,
        }
    }

    fn sort_deterministically(&mut self) {
        self.meta.tags.sort();
        self.canvases.sort_by(|a, b| a.canvas_id.cmp(&b.canvas_id));
        for c in &mut self.canvases {
            c.strokes.sort_by(|a, b| a.stroke_id.cmp(&b.stroke_id));
            c.transforms.sort_by(|a, b| a.stroke_id.cmp(&b.stroke_id));
            c.images.sort_by(|a, b| a.image_id.cmp(&b.image_id));
        }
        self.documents.sort_by(|a, b| a.doc_id.cmp(&b.doc_id));
        self.halos.sort_by(|a, b| a.halo_id.cmp(&b.halo_id));
        self.cards.sort_by(|a, b| a.card_id.cmp(&b.card_id));
        self.review_logs.sort_by(|a, b| {
            a.reviewed_at_utc
                .cmp(&b.reviewed_at_utc)
                .then(a.log_id.cmp(&b.log_id))
        });
    }
}

fn validate_safe_path_segment(segment: &str, field_name: &str) -> SaltResult<()> {
    let trimmed = segment.trim();
    if trimmed.is_empty()
        || trimmed == "."
        || trimmed == ".."
        || trimmed.contains('/')
        || trimmed.contains('\\')
        || trimmed.contains(':')
        || trimmed.chars().any(|c| c.is_control())
    {
        return Err(SaltError::InvalidInput(format!(
            "Invalid {field_name} path segment"
        )));
    }
    Ok(())
}

fn format_markdown_filename(meta: &PageMeta) -> String {
    let dt = Utc
        .timestamp_millis_opt(meta.created_at_utc)
        .single()
        .unwrap_or_else(Utc::now);
    let date_prefix = dt.format("%Y-%m-%d").to_string();
    let safe_title: String = meta
        .title
        .chars()
        .filter(|c| !c.is_control())
        .map(|c| match c {
            '/' | '\\' | ':' | '*' | '?' | '"' | '<' | '>' | '|' => '_',
            _ => c,
        })
        .take(64)
        .collect();
    let trimmed = safe_title.trim().trim_matches('.');
    // Use trailing characters of page_id (the random ULID entropy suffix rather than the
    // leading timestamp prefix which collides for ~4.37 minutes) with safe ASCII filtering.
    let id_chars: Vec<char> = meta
        .page_id
        .chars()
        .filter(|c| c.is_ascii_alphanumeric() || *c == '-' || *c == '_')
        .collect();
    let suffix_start = id_chars.len().saturating_sub(8);
    let short_id: String = if id_chars.is_empty() {
        sha256_hex(meta.page_id.as_bytes()).chars().take(8).collect()
    } else {
        id_chars[suffix_start..].iter().collect()
    };
    if trimmed.is_empty() {
        format!("{date_prefix}_{short_id}.md")
    } else {
        format!("{date_prefix}_{trimmed}_{short_id}.md")
    }
}

fn render_markdown_with_frontmatter(meta: &PageMeta, body: &str) -> String {
    let mode_str = match meta.mode {
        PageMode::Journal => "journal",
        PageMode::Study => "study",
    };
    let tags_yaml = meta
        .tags
        .iter()
        .map(|t| format!("\"{}\"", t.replace('"', "\\\"")))
        .collect::<Vec<_>>()
        .join(", ");
    format!(
        "---\nsalt_page_id: \"{}\"\ntitle: \"{}\"\nmode: {}\nprivate: {}\ntags: [{}]\n---\n\n{}",
        meta.page_id,
        meta.title.replace('"', "\\\""),
        mode_str,
        meta.is_private,
        tags_yaml,
        body
    )
}

fn derive_peer_id(device_id: &str) -> u64 {
    let digest = Sha256::digest(device_id.as_bytes());
    let mut arr = [0u8; 8];
    arr.copy_from_slice(&digest[..8]);
    let v = u64::from_le_bytes(arr);
    if v == 0 { 1 } else { v }
}

fn is_legacy_default_prompt(preset_id: &str, prompt: &str) -> bool {
    let p = prompt.trim();
    match preset_id {
        "builtin.amber_expand" => p == "You are SaltNote's study assistant. Provide a crisp Markdown explanation, intuitive analogy, and key takeaways for the circled note region. Keep it structured and concise.",
        "builtin.glacier_card" => p == "Extract 1 to 3 high-value spaced-repetition flashcards from the circled content. Respond ONLY with a JSON array of objects containing {\"front\": \"...\", \"back\": \"...\"}.",
        "builtin.mineral_ocr" => {
            p == "Transcribe the handwritten notes, formulas, diagrams, or whiteboard image accurately into clean Markdown. Preserve math expressions clearly in code/LaTeX blocks."
                || p == "Transcribe the handwritten notes, formulas, diagrams, or whiteboard image accurately into clean Markdown. Render mathematical expressions using standard LaTeX delimiters ($...$ for inline math and $$...$$ on separate lines for display equations) rather than code blocks."
        }
        _ => false,
    }
}

fn sanitize_router_config(cfg: &RouterConfig) -> RouterConfig {
    let mut sanitized = cfg.clone();
    for p in &mut sanitized.providers {
        let first_line = p
            .base_url
            .lines()
            .map(str::trim)
            .find(|l| !l.is_empty())
            .unwrap_or("");
        p.base_url = first_line
            .split_whitespace()
            .take_while(|tok| !tok.starts_with("sk-"))
            .collect::<Vec<_>>()
            .join("")
            .chars()
            .filter(|c| !c.is_control() && !c.is_whitespace())
            .collect::<String>()
            .trim_end_matches('/')
            .to_string();
        p.model = p
            .model
            .lines()
            .map(str::trim)
            .find(|l| !l.is_empty())
            .unwrap_or("")
            .chars()
            .filter(|c| !c.is_control())
            .collect::<String>()
            .trim()
            .to_string();
        p.api_key_ref = p.api_key_ref.trim().to_string();
    }
    sanitized
}

fn write_atomic_temp(path: &Path, bytes: &[u8]) -> SaltResult<PathBuf> {
    let unique_tmp = path.with_file_name(format!(
        ".{}.{}.tmp",
        path.file_name().and_then(|s| s.to_str()).unwrap_or("file"),
        new_ulid()
    ));
    let mut file = OpenOptions::new().write(true).create_new(true).open(&unique_tmp)
        .map_err(|e| SaltError::Io(e.to_string()))?;
    if let Err(error) = file.write_all(bytes).and_then(|_| file.sync_all()) {
        drop(file);
        let _ = fs::remove_file(&unique_tmp);
        return Err(SaltError::WriteFailed(error.to_string()));
    }
    Ok(unique_tmp)
}

fn atomic_write_with_fallback(path: &Path, bytes: &[u8]) -> SaltResult<()> {
    let unique_tmp = write_atomic_temp(path, bytes)?;
    if let Err(error) = fs::rename(&unique_tmp, path) {
        let _ = fs::remove_file(&unique_tmp);
        return Err(SaltError::WriteFailed(error.to_string()));
    }
    #[cfg(unix)]
    if let Some(parent) = path.parent() {
        File::open(parent).and_then(|f| f.sync_all()).map_err(|error| SaltError::Io(error.to_string()))?;
    }
    Ok(())
}

fn collect_asset_paths(dir: &Path, prefix: &str, out: &mut Vec<String>) -> SaltResult<()> {
    for entry in fs::read_dir(dir).map_err(|e| SaltError::Io(e.to_string()))? {
        let entry = entry.map_err(|e| SaltError::Io(e.to_string()))?;
        let name = entry.file_name().to_string_lossy().to_string();
        if name.ends_with(".tmp") {
            continue;
        }
        let rel = format!("{prefix}/{name}");
        let ty = entry.file_type().map_err(|e| SaltError::Io(e.to_string()))?;
        if ty.is_dir() {
            collect_asset_paths(&entry.path(), &rel, out)?;
        } else {
            out.push(rel);
        }
    }
    Ok(())
}

fn collect_asset_blobs(dir: &Path, prefix: &str, out: &mut Vec<(String, Vec<u8>)>) -> SaltResult<()> {
    for entry in fs::read_dir(dir).map_err(|e| SaltError::Io(e.to_string()))? {
        let entry = entry.map_err(|e| SaltError::Io(e.to_string()))?;
        let name = entry.file_name().to_string_lossy().to_string();
        if name.ends_with(".tmp") {
            continue;
        }
        let rel = format!("{prefix}/{name}");
        let ty = entry.file_type().map_err(|e| SaltError::Io(e.to_string()))?;
        if ty.is_dir() {
            collect_asset_blobs(&entry.path(), &rel, out)?;
        } else if let Ok(bytes) = fs::read(entry.path()) {
            out.push((rel, bytes));
        }
    }
    Ok(())
}

fn copy_dir_recursive(src: &Path, dst: &Path) -> SaltResult<()> {
    fs::create_dir_all(dst).map_err(|e| SaltError::Io(e.to_string()))?;
    for entry in fs::read_dir(src).map_err(|e| SaltError::Io(e.to_string()))? {
        let entry = entry.map_err(|e| SaltError::Io(e.to_string()))?;
        let name = entry.file_name().to_string_lossy().to_string();
        if name.ends_with(".tmp") {
            continue;
        }
        let ty = entry.file_type().map_err(|e| SaltError::Io(e.to_string()))?;
        let dst_path = dst.join(entry.file_name());
        if ty.is_dir() {
            copy_dir_recursive(&entry.path(), &dst_path)?;
        } else {
            fs::copy(entry.path(), dst_path).map_err(|e| SaltError::Io(e.to_string()))?;
        }
    }
    Ok(())
}

#[cfg(test)]
mod tests {
    use super::*;
    use salt_types::{BrushKind, RectF};

    fn make_dummy_stroke(id: &str, x: f32) -> DeltaStroke {
        DeltaStroke {
            stroke_id: id.into(),
            brush: BrushKind::Pen,
            color_argb: 0xFF112233,
            base_width: 2.5,
            origin_x: x,
            origin_y: 50.0,
            quant_scale: 4.0,
            dx: vec![0, 4, 4],
            dy: vec![0, 2, 2],
            pressure_q: vec![128, 160, 140],
            dt_ms: vec![0, 4, 4],
            bbox: RectF {
                min_x: x,
                min_y: 48.0,
                max_x: x + 4.0,
                max_y: 54.0,
            },
            created_at_utc: now_utc_ms(),
        }
    }

    #[test]
    fn wal_crash_recovery_preserves_text_and_strokes() {
        let tmp = std::env::temp_dir().join(format!("saltnote_wal_test_{}", new_ulid()));
        let page_id = {
            let store = VaultStore::open(&tmp, Some("DeviceA".into())).unwrap();
            let meta = store
                .create_page("Crash Test", PageMode::Study, false, vec![], "Hello WAL")
                .unwrap();
            store
                .add_stroke(&meta.page_id, "main", &make_dummy_stroke("s1", 10.0))
                .unwrap();
            // Intentionally drop without calling flush_all_dirty_deltas (simulates sudden kill)
            meta.page_id
        };

        let reopened = VaultStore::open(&tmp, Some("DeviceA".into())).unwrap();
        let snap = reopened.get_page_snapshot(&page_id).unwrap();
        assert_eq!(snap.body_markdown, "Hello WAL");
        assert_eq!(snap.canvases[0].strokes.len(), 1);
        assert_eq!(snap.canvases[0].strokes[0].stroke_id, "s1");

        let _ = fs::remove_dir_all(&tmp);
    }

    #[test]
    fn review_regression_wal_recovers_edits_made_after_an_interrupted_write() {
        let dir = std::env::temp_dir().join(format!("saltnote_wal_restart_{}", new_ulid()));
        let (page_id, wal) = {
            let vault = VaultStore::open(&dir, None).unwrap();
            let page = vault
                .create_page("Draft", PageMode::Study, false, vec![], "Before crash")
                .unwrap();
            (page.page_id, vault.paths().wal_path())
        };
        // Simulate a process dying after writing the next record's header and part of its payload.
        {
            let mut file = OpenOptions::new().append(true).open(wal).unwrap();
            file.write_all(&(page_id.len() as u16).to_le_bytes()).unwrap();
            file.write_all(page_id.as_bytes()).unwrap();
            file.write_all(&4096u32.to_le_bytes()).unwrap();
            file.write_all(&[1, 2, 3]).unwrap();
        }

        {
            let vault = VaultStore::open(&dir, None).unwrap();
            assert_eq!(vault.get_page_snapshot(&page_id).unwrap().body_markdown, "Before crash");
            vault.update_page_body(&page_id, "Written after recovery").unwrap();
        }

        let recovered = {
            let vault = VaultStore::open(&dir, None).unwrap();
            vault.get_page_snapshot(&page_id).unwrap().body_markdown
        };
        fs::remove_dir_all(&dir).unwrap();
        assert_eq!(recovered, "Written after recovery");
    }

    /// MVP Section 6.2 Test 1: 3-device offline concurrent CRDT edit convergence test.
    #[test]
    fn three_device_offline_concurrent_edits_converge_bit_identically() {
        let base = std::env::temp_dir().join(format!("saltnote_3dev_{}", new_ulid()));
        let d1 = VaultStore::open(base.join("d1"), Some("Tablet".into())).unwrap();
        let d2 = VaultStore::open(base.join("d2"), Some("Laptop".into())).unwrap();
        let d3 = VaultStore::open(base.join("d3"), Some("Desktop".into())).unwrap();

        // Seed common base document from d1 -> d2, d3
        let meta = d1
            .create_page(
                "Physics Lecture",
                PageMode::Study,
                false,
                vec!["physics".into()],
                "# Physics\n\nParagraph A\n\nParagraph B\n\nParagraph C\n",
            )
            .unwrap();
        d1.add_stroke(&meta.page_id, "main", &make_dummy_stroke("shared-stroke", 5.0))
            .unwrap();
        let seed_entries = d1.flush_all_dirty_deltas().unwrap();
        let seed_bytes = fs::read(
            d1.paths()
                .device_deltas_dir(&d1.device_state().device_id)
                .join(&seed_entries[0].filename),
        )
        .unwrap();
        d2.import_delta_packet_bytes(&seed_bytes).unwrap();
        d3.import_delta_packet_bytes(&seed_bytes).unwrap();

        // All 3 devices go offline and concurrently edit Markdown, add strokes, and drag shared-stroke
        d1.update_page_body(
            &meta.page_id,
            "# Physics\n\nParagraph A (edited by Tablet)\n\nParagraph B\n\nParagraph C\n",
        )
        .unwrap();
        d1.add_stroke(&meta.page_id, "main", &make_dummy_stroke("stroke-d1", 100.0))
            .unwrap();
        d1.upsert_stroke_transform(
            &meta.page_id,
            "main",
            &StrokeTransform {
                stroke_id: "shared-stroke".into(),
                tx: 12.0,
                ty: 5.0,
                scale_x: 1.0,
                scale_y: 1.0,
                deleted: false,
                updated_at_utc: 1001,
            },
        )
        .unwrap();

        d2.update_page_body(
            &meta.page_id,
            "# Physics\n\nParagraph A\n\nParagraph B (edited by Laptop)\n\nParagraph C\n",
        )
        .unwrap();
        d2.add_stroke(&meta.page_id, "main", &make_dummy_stroke("stroke-d2", 200.0))
            .unwrap();
        d2.upsert_stroke_transform(
            &meta.page_id,
            "main",
            &StrokeTransform {
                stroke_id: "shared-stroke".into(),
                tx: 30.0,
                ty: -10.0,
                scale_x: 1.0,
                scale_y: 1.0,
                deleted: false,
                updated_at_utc: 1002,
            },
        )
        .unwrap();

        d3.update_page_body(
            &meta.page_id,
            "# Physics\n\nParagraph A\n\nParagraph B\n\nParagraph C (edited by Desktop)\n",
        )
        .unwrap();
        d3.add_stroke(&meta.page_id, "main", &make_dummy_stroke("stroke-d3", 300.0))
            .unwrap();

        // Collect all deltas and deliver in DIFFERENT permutations to d1, d2, d3
        let read_all = |s: &VaultStore| -> Vec<Vec<u8>> {
            let entries = s.flush_all_dirty_deltas().unwrap();
            let dir = s.paths().device_deltas_dir(&s.device_state().device_id);
            entries
                .into_iter()
                .map(|e| fs::read(dir.join(e.filename)).unwrap())
                .collect()
        };
        let p1 = read_all(&d1);
        let p2 = read_all(&d2);
        let p3 = read_all(&d3);

        // d1 receives p2 then p3
        for b in p2.iter().chain(p3.iter()) {
            d1.import_delta_packet_bytes(b).unwrap();
        }
        // d2 receives p3 then p1
        for b in p3.iter().chain(p1.iter()) {
            d2.import_delta_packet_bytes(b).unwrap();
        }
        // d3 receives p1 then p2
        for b in p1.iter().chain(p2.iter()) {
            d3.import_delta_packet_bytes(b).unwrap();
        }

        let h1 = d1.compute_page_state_hash(&meta.page_id).unwrap();
        let h2 = d2.compute_page_state_hash(&meta.page_id).unwrap();
        let h3 = d3.compute_page_state_hash(&meta.page_id).unwrap();
        assert_eq!(h1, h2, "d1 and d2 state hashes must be bit-identical");
        assert_eq!(h2, h3, "d2 and d3 state hashes must be bit-identical");

        let snap = d1.get_page_snapshot(&meta.page_id).unwrap();
        assert_eq!(snap.canvases[0].strokes.len(), 4);
        assert!(snap.body_markdown.contains("Tablet"));
        assert!(snap.body_markdown.contains("Laptop"));
        assert!(snap.body_markdown.contains("Desktop"));

        let _ = fs::remove_dir_all(&base);
    }

    #[test]
    fn page_tombstone_deletion_syncs_and_does_not_resurrect() {
        let base = std::env::temp_dir().join(format!("saltnote_del_{}", new_ulid()));
        let d1 = VaultStore::open(base.join("d1"), Some("Tablet".into())).unwrap();
        let d2 = VaultStore::open(base.join("d2"), Some("Desktop".into())).unwrap();

        let meta = d1
            .create_page("Temp Note", PageMode::Study, false, vec!["tag1".into()], "Secret draft")
            .unwrap();
        let v2_vvs = d2.export_page_version_vectors();
        for pkt in d1.export_diff_packets_against(&v2_vvs).unwrap() {
            d2.import_delta_packet_bytes(&serde_json::to_vec(&pkt).unwrap())
                .unwrap();
        }
        assert_eq!(d2.list_pages().len(), 1);

        // Delete on d1, propagate diff to d2
        d1.delete_page(&meta.page_id).unwrap();
        assert!(d1.list_pages().is_empty());

        let v2_vvs_after = d2.export_page_version_vectors();
        let diff = d1.export_diff_packets_against(&v2_vvs_after).unwrap();
        assert_eq!(diff.len(), 1);
        for pkt in diff {
            d2.import_delta_packet_bytes(&serde_json::to_vec(&pkt).unwrap())
                .unwrap();
        }
        assert!(d2.list_pages().is_empty());
        // Projected markdown file must also be removed on peer
        let md_files: Vec<_> = fs::read_dir(d2.paths().pages_dir())
            .unwrap()
            .flatten()
            .collect();
        assert!(md_files.is_empty());

        let _ = fs::remove_dir_all(&base);
    }

    #[test]
    fn fuse_halo_formats_semantic_callouts_and_glacier_cards_without_raw_json() {
        let base = std::env::temp_dir().join(format!("saltnote_fuse_{}", new_ulid()));
        let store = VaultStore::open(&base, Some("Dev".into())).unwrap();
        let meta = store
            .create_page("Calculus", PageMode::Study, false, vec![], "# Calculus")
            .unwrap();

        let glacier = HaloAnnotation {
            halo_id: "h-glacier".into(),
            page_id: meta.page_id.clone(),
            canvas_id: Some("main".into()),
            doc_id: None,
            preset_id: "builtin.glacier_card".into(),
            anchor_bbox: None,
            anchor_text_offset: None,
            pin_x: None,
            pin_y: None,
            slice_cache_path: None,
            slice_asset_rel_path: None,
            context_excerpt: String::new(),
            response_markdown: "```json\n[{\"front\":\"$\\\\frac{d}{dx} e^x = ?$\",\"back\":\"$e^x$\"}]\n```".into(),
            source_is_private: false,
            collapsed: false,
            fused: false,
            created_at_utc: now_utc_ms(),
            thread: Vec::new(),
            citations: Vec::new(),
        };
        store.upsert_halo(&glacier).unwrap();
        let body = store.fuse_halo_into_body(&meta.page_id, "h-glacier").unwrap();
        assert!(body.contains("> [!salt-glacier] 冰川蓝 · 提炼闪卡"));
        assert!(body.contains("> **Q1**："));
        assert!(body.contains("> **A1**："));
        assert!(!body.contains("\"front\""));

        let _ = fs::remove_dir_all(&base);
    }

    #[test]
    fn card_update_and_delete_preserve_logs_and_tombstone() {
        let base = std::env::temp_dir().join(format!("saltnote_cards_{}", new_ulid()));
        let store = VaultStore::open(&base, Some("Dev".into())).unwrap();
        let meta = store
            .create_page("Cards", PageMode::Study, false, vec![], "Body")
            .unwrap();
        let card = FlashCard {
            card_id: "c1".into(),
            page_id: meta.page_id.clone(),
            anchor_halo_id: None,
            front: "Old Q".into(),
            back: "Old A".into(),
            created_at_utc: now_utc_ms(),
            archived: false,
            card_kind: String::new(),
            hint_text: None,
            misconception_note: None,
        };
        store.upsert_card(&card).unwrap();
        let updated = store
            .update_card(&meta.page_id, "c1", "New Q", "New A")
            .unwrap();
        assert_eq!(updated.front, "New Q");
        assert_eq!(updated.back, "New A");
        assert!(!updated.archived);

        store.delete_card(&meta.page_id, "c1").unwrap();
        let snap = store.get_page_snapshot(&meta.page_id).unwrap();
        assert!(snap.cards[0].archived);

        let _ = fs::remove_dir_all(&base);
    }

    #[test]
    fn emerald_halo_persists_turns_and_fuses_with_verified_references() {
        let base = std::env::temp_dir().join(format!("saltnote_emerald_{}", new_ulid()));
        let vault = VaultStore::open(&base, None).unwrap();
        let page = vault
            .create_page("Proof", PageMode::Study, false, vec![], "Base text")
            .unwrap();
        let halo: HaloAnnotation = serde_json::from_value(serde_json::json!({
            "halo_id": "h1", "page_id": page.page_id, "preset_id": "builtin.emerald_tutor",
            "context_excerpt": "proof", "response_markdown": "", "collapsed": false,
            "fused": false, "created_at_utc": 1,
        }))
        .unwrap();
        vault.upsert_halo(&halo).unwrap();
        let citation = salt_types::HaloCitation {
            page_id: "reference".into(),
            title: "Limits".into(),
            heading: "Continuity".into(),
            excerpt: "Use the definition".into(),
        };
        let user = HaloTurn {
            turn_id: "t1".into(),
            role: HaloTurnRole::User,
            content: "Where did I go wrong?".into(),
            hint_level: 0,
            citations: vec![],
            created_at_utc: 1,
        };
        let assistant = HaloTurn {
            turn_id: "t2".into(),
            role: HaloTurnRole::Assistant,
            content: "Which limit exists?".into(),
            hint_level: 1,
            citations: vec![citation.clone()],
            created_at_utc: 2,
        };
        let first = vault
            .append_halo_turns(&page.page_id, "h1", Some(user.clone()), assistant.clone())
            .unwrap();
        assert_eq!(first.thread, vec![user.clone(), assistant.clone()]);
        assert_eq!(first.response_markdown, assistant.content);
        assert_eq!(
            vault
                .append_halo_turns(&page.page_id, "h1", Some(user), assistant.clone())
                .unwrap(),
            first
        );

        let next = HaloTurn {
            turn_id: "t3".into(),
            content: "Try a one-sided limit.".into(),
            ..assistant
        };
        let updated = vault
            .append_halo_turns(&page.page_id, "h1", None, next.clone())
            .unwrap();
        assert_eq!(updated.thread.len(), 3);
        assert_eq!(updated.response_markdown, next.content);
        assert_eq!(updated.citations, vec![citation]);
        let fused = vault
            .fuse_halo_into_document(&page.page_id, "h1", None)
            .unwrap();
        assert!(fused.starts_with("Base text"));
        for expected in [
            "> [!salt-emerald]",
            "> **追问**",
            "> **诊断**",
            "> Where did I go wrong?",
            "> Which limit exists?",
            "> Try a one-sided limit.",
            "> - [[reference|Limits]]",
        ] {
            assert!(fused.contains(expected), "{expected} missing in {fused}");
        }
        drop(vault);
        let vault = VaultStore::open(&base, None).unwrap();
        let reopened = vault.get_page_snapshot(&page.page_id).unwrap();
        assert!(reopened.halos[0].fused && reopened.halos[0].collapsed);
        assert_eq!(reopened.halos[0].thread, updated.thread);
        assert_eq!(reopened.body_markdown, fused);
        drop(vault);
        fs::remove_dir_all(base).unwrap();
    }

    #[test]
    fn split_archives_original_and_preserves_logs_in_one_wal_edit() {
        let base = std::env::temp_dir().join(format!("saltnote_split_{}", new_ulid()));
        let vault = VaultStore::open(&base, None).unwrap();
        let page = vault
            .create_page("Study", PageMode::Study, false, vec![], "")
            .unwrap();
        let original = FlashCard {
            card_id: "original".into(),
            page_id: page.page_id.clone(),
            anchor_halo_id: Some("h1".into()),
            front: "Compound question".into(),
            back: "Answer".into(),
            created_at_utc: 1,
            archived: false,
            card_kind: String::new(),
            hint_text: None,
            misconception_note: None,
        };
        vault.upsert_card(&original).unwrap();
        let log = ReviewLog {
            log_id: "l1".into(),
            card_id: original.card_id.clone(),
            rating: salt_types::ReviewRating::Again,
            reviewed_at_utc: 2,
            duration_ms: 16000,
            device_id: vault.device_state().device_id,
            operation_id: None,
        };
        vault.append_review_log(&page.page_id, &log).unwrap();
        let hinted = vault
            .update_card_hint(&page.page_id, &original.card_id, "One concept".into())
            .unwrap();
        assert_eq!(
            hinted,
            FlashCard {
                hint_text: Some("One concept".into()),
                ..original.clone()
            }
        );
        assert!(vault
            .replace_leech_card_with_splits(&page.page_id, &original.card_id, &[], None)
            .is_err());

        let drafts = [
            FlashcardDraft {
                front: "One".into(),
                back: "First".into(),
            },
            FlashcardDraft {
                front: "Two".into(),
                back: "Second".into(),
            },
        ];
        let wal = vault.paths().wal_path();
        let backup = wal.with_extension("backed-up");
        fs::rename(&wal, &backup).unwrap();
        fs::create_dir(&wal).unwrap();
        assert!(vault
            .replace_leech_card_with_splits(&page.page_id, &original.card_id, &drafts, None)
            .is_err());
        assert_eq!(
            vault.get_page_snapshot(&page.page_id).unwrap().cards,
            vec![hinted]
        );
        fs::remove_dir(&wal).unwrap();
        fs::rename(backup, wal).unwrap();

        let mut events = vault.subscribe();
        let split = vault
            .replace_leech_card_with_splits(
                &page.page_id,
                &original.card_id,
                &drafts,
                Some("Confused the two concepts".into()),
            )
            .unwrap();
        assert_eq!(split.len(), 2);
        assert!(split
            .iter()
            .all(|card| card.anchor_halo_id == original.anchor_halo_id
                && card.card_kind == "atomic_split"
                && card.misconception_note.is_some()
                && !card.archived));
        let DocChangeEvent::CardsUpdated {
            cards, review_logs, ..
        } = events.try_recv().unwrap()
        else {
            panic!("expected cards update");
        };
        assert_eq!(cards.len(), 3);
        assert_eq!(review_logs, vec![log.clone()]);
        assert!(cards
            .iter()
            .any(|card| card.card_id == original.card_id && card.archived));
        assert!(vault
            .replace_leech_card_with_splits(&page.page_id, &original.card_id, &drafts, None)
            .is_err());
        drop(vault);

        let vault = VaultStore::open(&base, None).unwrap();
        let (recovered, logs) = vault.get_all_cards_and_logs();
        assert_eq!(recovered, cards);
        assert_eq!(logs, vec![log]);
        drop(vault);
        fs::remove_dir_all(base).unwrap();
    }

    #[test]
    fn halo_pin_move_image_transform_and_ocr_prompt_migration_work() {
        let base = std::env::temp_dir().join(format!("saltnote_pin_img_{}", new_ulid()));
        // Seed legacy v0.1-alpha halo_presets.json before opening
        let cfg_dir = base.join(".saltnote").join("config");
        fs::create_dir_all(&cfg_dir).unwrap();
        let legacy_presets = r##"[
          {"preset_id":"builtin.amber_expand","name":"Amber","color_hex":"#F5C242","color_argb":4294296130,"vision_policy":"text_short_circuit_if_clean","output_mode":"markdown_expand","system_prompt":"You are SaltNote's study assistant. Provide a crisp Markdown explanation, intuitive analogy, and key takeaways for the circled note region. Keep it structured and concise."},
          {"preset_id":"builtin.mineral_ocr","name":"OCR","color_hex":"#8D99AE","color_argb":4287470000,"vision_policy":"force_webp_slice","output_mode":"ocr_markdown","system_prompt":"Transcribe the handwritten notes, formulas, diagrams, or whiteboard image accurately into clean Markdown. Preserve math expressions clearly in code/LaTeX blocks."}
        ]"##;
        fs::write(cfg_dir.join("halo_presets.json"), legacy_presets).unwrap();

        let store = VaultStore::open(&base, Some("Dev".into())).unwrap();
        let migrated = store.load_halo_presets().unwrap();
        let ocr = migrated
            .iter()
            .find(|p| p.preset_id == "builtin.mineral_ocr")
            .unwrap();
        assert!(ocr.system_prompt.contains("verbatim OCR transcriber"));
        assert_eq!(
            migrated
                .iter()
                .find(|p| p.preset_id == "builtin.amber_expand")
                .unwrap()
                .name,
            "Amber"
        );
        assert!(migrated
            .iter()
            .any(|p| p.preset_id == "builtin.emerald_tutor"));
        assert!(migrated
            .iter()
            .any(|p| p.preset_id == "builtin.glacier_card"));
        let persisted: Vec<HaloPreset> =
            serde_json::from_slice(&fs::read(store.paths().halo_presets_path()).unwrap()).unwrap();
        assert_eq!(persisted, migrated);
        assert_eq!(store.load_halo_presets().unwrap(), migrated);

        let meta = store
            .create_page("Canvas Page", PageMode::Journal, false, vec![], "")
            .unwrap();
        let halo = HaloAnnotation {
            halo_id: "h1".into(),
            page_id: meta.page_id.clone(),
            canvas_id: Some("main".into()),
            doc_id: None,
            preset_id: "builtin.amber_expand".into(),
            anchor_bbox: Some(RectF {
                min_x: 10.0,
                min_y: 20.0,
                max_x: 110.0,
                max_y: 90.0,
            }),
            anchor_text_offset: None,
            pin_x: Some(110.0),
            pin_y: Some(20.0),
            slice_cache_path: None,
            slice_asset_rel_path: None,
            context_excerpt: String::new(),
            response_markdown: "Done".into(),
            source_is_private: false,
            collapsed: false,
            fused: false,
            created_at_utc: now_utc_ms(),
            thread: Vec::new(),
            citations: Vec::new(),
        };
        store.upsert_halo(&halo).unwrap();
        let moved = store.update_halo_pin(&meta.page_id, "h1", 240.5, 165.0).unwrap();
        assert_eq!(moved.pin_x, Some(240.5));
        assert_eq!(moved.pin_y, Some(165.0));
        store.delete_halo(&meta.page_id, "h1").unwrap();
        let snap_after_del = store.get_page_snapshot(&meta.page_id).unwrap();
        assert!(snap_after_del.halos.is_empty());

        let img = CanvasImageNode {
            image_id: "img1".into(),
            asset_hash: "abc".into(),
            asset_rel_path: "assets/ab/abc.webp".into(),
            x: 50.0,
            y: 60.0,
            width: 300.0,
            height: 200.0,
            deleted: false,
            updated_at_utc: now_utc_ms(),
        };
        store.upsert_canvas_image(&meta.page_id, "main", &img).unwrap();
        let tr = store
            .update_canvas_image_transform(&meta.page_id, "main", "img1", 120.0, 140.0, 450.0, 300.0, false)
            .unwrap();
        assert_eq!(tr.x, 120.0);
        assert_eq!(tr.width, 450.0);

        let _ = fs::remove_dir_all(&base);
    }

    #[test]
    fn inbox_item_crdt_three_device_convergence_and_consume_into_page() {
        let base = std::env::temp_dir().join(format!("saltnote_inbox_3dev_{}", new_ulid()));
        let phone = VaultStore::open(base.join("phone"), Some("Phone".into())).unwrap();
        let tablet = VaultStore::open(base.join("tablet"), Some("Tablet".into())).unwrap();
        let pc = VaultStore::open(base.join("pc"), Some("Desktop".into())).unwrap();

        let photo = phone
            .capture_inbox_item(
                InboxKind::PhotoNote,
                Some("黑板上的格林公式例题".into()),
                Some(b"FAKE_WEBP_BYTES"),
                Some("webp"),
                Some(b"FAKE_THUMB_WEBP"),
                0,
                false,
            )
            .unwrap();
        let voice = phone
            .capture_inbox_item(
                InboxKind::VoiceMemo,
                None,
                Some(b"FAKE_OPUS_BYTES"),
                Some("ogg"),
                None,
                14_500,
                true,
            )
            .unwrap();
        assert_eq!(
            voice.ai_enrichment.transcript_status,
            TranscriptStatus::WaitingForLanRelay
        );
        // Vault-level root doc must NOT pollute `list_pages()`
        assert!(phone.list_pages().is_empty());

        let page = tablet
            .create_page("高数笔记", PageMode::Study, false, vec![], "# 格林公式")
            .unwrap();

        let p_deltas = phone.flush_all_dirty_deltas().unwrap();
        let p_dir = phone.paths().device_deltas_dir(&phone.device_state().device_id);
        let p_bytes: Vec<Vec<u8>> = p_deltas
            .iter()
            .map(|e| fs::read(p_dir.join(&e.filename)).unwrap())
            .collect();

        let t_deltas = tablet.flush_all_dirty_deltas().unwrap();
        let t_dir = tablet.paths().device_deltas_dir(&tablet.device_state().device_id);
        let t_bytes: Vec<Vec<u8>> = t_deltas
            .iter()
            .map(|e| fs::read(t_dir.join(&e.filename)).unwrap())
            .collect();

        for b in p_bytes.iter().chain(t_bytes.iter()) {
            pc.import_delta_packet_bytes(b).unwrap();
        }
        for b in p_bytes.iter() {
            tablet.import_delta_packet_bytes(b).unwrap();
        }
        for b in t_bytes.iter() {
            phone.import_delta_packet_bytes(b).unwrap();
        }

        // Tablet consumes photo into page while PC enriches voice memo concurrently
        tablet
            .consume_inbox_into_page(&photo.inbox_id, &page.page_id, "blk_1")
            .unwrap();
        pc.update_inbox_enrichment(
            &voice.inbox_id,
            TranscriptStatus::Completed,
            Some("格林公式把闭合曲线积分转化为二重积分".into()),
            Some("曲线积分与二重积分联系".into()),
            Some(vec!["高数".into()]),
        )
        .unwrap();

        let t_after = tablet.flush_all_dirty_deltas().unwrap();
        let pc_after = pc.flush_all_dirty_deltas().unwrap();
        let t_after_bytes: Vec<Vec<u8>> = t_after
            .iter()
            .map(|e| fs::read(t_dir.join(&e.filename)).unwrap())
            .collect();
        let pc_dir = pc.paths().device_deltas_dir(&pc.device_state().device_id);
        let pc_after_bytes: Vec<Vec<u8>> = pc_after
            .iter()
            .map(|e| fs::read(pc_dir.join(&e.filename)).unwrap())
            .collect();

        for b in t_after_bytes.iter().chain(pc_after_bytes.iter()) {
            phone.import_delta_packet_bytes(b).unwrap();
        }
        for b in pc_after_bytes.iter() {
            tablet.import_delta_packet_bytes(b).unwrap();
        }
        for b in t_after_bytes.iter() {
            pc.import_delta_packet_bytes(b).unwrap();
        }

        assert_eq!(
            phone.compute_inbox_state_hash().unwrap(),
            tablet.compute_inbox_state_hash().unwrap()
        );
        assert_eq!(
            tablet.compute_inbox_state_hash().unwrap(),
            pc.compute_inbox_state_hash().unwrap()
        );
        assert_eq!(phone.list_inbox_items(false, 50).len(), 1);
        let all = phone.list_inbox_items(true, 50);
        assert_eq!(all.len(), 2);
        let consumed = all.iter().find(|i| i.inbox_id == photo.inbox_id).unwrap();
        assert_eq!(consumed.state, InboxState::Archived);
        assert_eq!(
            consumed.consumption.consumed_page_id.as_deref(),
            Some(page.page_id.as_str())
        );

        let _ = fs::remove_dir_all(&base);
    }

    #[test]
    fn inbox_v2_concurrent_enrichment_and_consume_merge_without_clobber() {
        let base = std::env::temp_dir().join(format!("saltnote_inbox_v2_merge_{}", new_ulid()));
        let phone = VaultStore::open(base.join("phone"), Some("Phone".into())).unwrap();
        let tablet = VaultStore::open(base.join("tablet"), Some("Tablet".into())).unwrap();

        let voice = phone
            .capture_inbox_item(
                InboxKind::VoiceMemo,
                None,
                Some(b"OPUS_VOICE_DATA"),
                Some("ogg"),
                None,
                8_500,
                true,
            )
            .unwrap();
        let page = tablet
            .create_page("并发测试页", PageMode::Study, false, vec![], "# Body")
            .unwrap();

        // Sync initial creation from phone -> tablet
        let p_init = phone.flush_all_dirty_deltas().unwrap();
        let p_dir = phone.paths().device_deltas_dir(&phone.device_state().device_id);
        for e in &p_init {
            tablet
                .import_delta_packet_bytes(&fs::read(p_dir.join(&e.filename)).unwrap())
                .unwrap();
        }

        // Concurrent mutations on offline replicas:
        // Phone completes SaltRelay enrichment; Tablet concurrently consumes item into a page.
        phone
            .update_inbox_enrichment(
                &voice.inbox_id,
                TranscriptStatus::Completed,
                Some("拉格朗日乘数法转写内容".into()),
                Some("最优化方法要点".into()),
                Some(vec!["高数".into(), "微积分".into()]),
            )
            .unwrap();
        tablet
            .consume_inbox_into_page(&voice.inbox_id, &page.page_id, "blk_99")
            .unwrap();

        let p_delta = phone.flush_all_dirty_deltas().unwrap();
        let t_delta = tablet.flush_all_dirty_deltas().unwrap();
        let t_dir = tablet
            .paths()
            .device_deltas_dir(&tablet.device_state().device_id);

        for e in &p_delta {
            tablet
                .import_delta_packet_bytes(&fs::read(p_dir.join(&e.filename)).unwrap())
                .unwrap();
        }
        for e in &t_delta {
            phone
                .import_delta_packet_bytes(&fs::read(t_dir.join(&e.filename)).unwrap())
                .unwrap();
        }

        assert_eq!(
            phone.compute_inbox_state_hash().unwrap(),
            tablet.compute_inbox_state_hash().unwrap()
        );
        let merged = phone.get_inbox_item(&voice.inbox_id).unwrap();
        assert_eq!(merged.state, InboxState::Archived);
        assert_eq!(
            merged.consumption.consumed_page_id.as_deref(),
            Some(page.page_id.as_str())
        );
        assert_eq!(
            merged.ai_enrichment.transcript_status,
            TranscriptStatus::Completed
        );
        assert_eq!(
            merged.ai_enrichment.transcript_text.as_deref(),
            Some("拉格朗日乘数法转写内容")
        );
        assert_eq!(
            merged.ai_enrichment.summary_text.as_deref(),
            Some("最优化方法要点")
        );
        assert_eq!(merged.ai_enrichment.auto_tags, vec!["高数", "微积分"]);

        let _ = fs::remove_dir_all(&base);
    }

    #[test]
    fn inbox_v2_reads_and_migrates_legacy_v02_alpha_string_items() {
        let base = std::env::temp_dir().join(format!("saltnote_inbox_legacy_{}", new_ulid()));
        let store = VaultStore::open(&base, Some("LegacyNode".into())).unwrap();
        let page = store
            .create_page("Target", PageMode::Study, false, vec![], "")
            .unwrap();

        let legacy_item = InboxItem {
            inbox_id: "inbx_legacy_001".into(),
            kind: InboxKind::QuickText,
            created_at_utc: 1_760_000_000_000,
            source_device_id: "old_phone".into(),
            is_private: false,
            state: InboxState::Unprocessed,
            payload: InboxPayload {
                text_note: Some("旧版字符串盐池条目".into()),
                ..Default::default()
            },
            ai_enrichment: InboxAiEnrichment {
                transcript_status: TranscriptStatus::Pending,
                ..Default::default()
            },
            consumption: InboxConsumption::default(),
        };
        {
            let root = store.root_doc.write();
            let map = root.doc.get_map("inbox");
            map.insert(
                &legacy_item.inbox_id,
                serde_json::to_string(&legacy_item).unwrap(),
            )
            .unwrap();
            root.doc.commit();
        }

        assert_eq!(store.list_inbox_items(false, 20).len(), 1);
        store
            .update_inbox_enrichment(
                "inbx_legacy_001",
                TranscriptStatus::Completed,
                Some("迁移后保留正文并补充摘要".into()),
                Some("摘要".into()),
                Some(vec!["legacy".into()]),
            )
            .unwrap();
        store
            .consume_inbox_into_page("inbx_legacy_001", &page.page_id, "blk_old")
            .unwrap();

        let migrated = store.get_inbox_item("inbx_legacy_001").unwrap();
        assert_eq!(migrated.state, InboxState::Archived);
        assert_eq!(
            migrated.payload.text_note.as_deref(),
            Some("旧版字符串盐池条目")
        );
        assert_eq!(
            migrated.ai_enrichment.transcript_text.as_deref(),
            Some("迁移后保留正文并补充摘要")
        );

        let _ = fs::remove_dir_all(&base);
    }

    #[test]
    fn store_asset_bytes_rejects_path_traversal_and_non_assets_prefix() {
        let base = std::env::temp_dir().join(format!("saltnote_asset_sec_{}", new_ulid()));
        let store = VaultStore::open(&base, Some("SecNode".into())).unwrap();

        for bad in [
            "../escape.txt",
            "/etc/passwd",
            "assets/../evil.webp",
            "assets\\aa\\bb.webp",
            "pages/foo.md",
            "assets/",
            "assets",
            "assets/\0bad.webp",
        ] {
            assert!(
                store.store_asset_bytes(bad, b"x").is_err(),
                "Expected path '{bad}' to be rejected"
            );
        }
        assert!(store
            .store_asset_bytes("assets/ab/abcdef0123456789.webp", b"ok")
            .is_ok());

        let _ = fs::remove_dir_all(&base);
    }

    #[test]
    fn paired_peers_and_sync_prefs_roundtrip_under_local_dir() {
        let base = std::env::temp_dir().join(format!("saltnote_trust_store_{}", new_ulid()));
        let store = VaultStore::open(&base, Some("TrustNode".into())).unwrap();

        assert!(store.load_paired_peers().is_empty());
        assert!(!store.is_peer_paired("ABCDEF1234567890"));

        let peer = PairedPeer {
            device_id: "dev_tablet_1".into(),
            device_name: "Galaxy Tab".into(),
            cert_fingerprint: "ABCDEF1234567890ABCDEF1234567890".into(),
            last_host: "192.168.1.44".into(),
            last_port: 47821,
            paired_at_utc: 1000,
            last_sync_utc: 0,
            auto_sync: true,
        };
        store.upsert_paired_peer(peer).unwrap();
        assert!(store.is_peer_paired("abcdef1234567890abcdef1234567890"));
        assert!(store.paths().paired_peers_path().exists());

        store
            .update_paired_peer_endpoint("dev_tablet_1", "192.168.1.88", 47821, None)
            .unwrap();
        store
            .touch_paired_peer_sync("abcdef1234567890abcdef1234567890", 2000)
            .unwrap();
        let loaded = store.load_paired_peers();
        assert_eq!(loaded.len(), 1);
        assert_eq!(loaded[0].last_host, "192.168.1.88");
        assert_eq!(loaded[0].last_sync_utc, 2000);

        let mut prefs = store.load_sync_prefs();
        assert!(prefs.lan_auto_start && prefs.auto_sync_on_capture);
        prefs.mirror_webdav_after_lan = true;
        store.save_sync_prefs(&prefs).unwrap();
        assert!(store.load_sync_prefs().mirror_webdav_after_lan);

        store.remove_paired_peer("dev_tablet_1").unwrap();
        assert!(!store.is_peer_paired("abcdef1234567890abcdef1234567890"));

        let _ = fs::remove_dir_all(&base);
    }

    #[test]
    fn multi_canvas_and_multi_document_crud_and_guards() {
        let base = std::env::temp_dir().join(format!("saltnote_multi_cd_{}", new_ulid()));
        let store = VaultStore::open(&base, Some("MultiNode".into())).unwrap();
        let meta = store
            .create_page("Multi Container", PageMode::Study, false, vec![], "# Main Doc")
            .unwrap();

        // Cannot delete the last remaining canvas or document
        assert!(store.delete_page_canvas(&meta.page_id, "main").is_err());
        assert!(store.delete_page_document(&meta.page_id, "main").is_err());

        // Add inline canvas (must remain isolated from standalone canvas count)
        store
            .add_stroke(&meta.page_id, "inline-block-1", &make_dummy_stroke("s-in", 10.0))
            .unwrap();
        assert!(store.delete_page_canvas(&meta.page_id, "inline-block-1").is_err());
        assert!(store.delete_page_canvas(&meta.page_id, "main").is_err());

        // Create second standalone canvas & rename both
        let c2 = store
            .create_page_canvas(&meta.page_id, Some("草稿画布".into()))
            .unwrap();
        assert!(c2.canvas_id.starts_with("cvs_"));
        store
            .rename_page_canvas(&meta.page_id, &c2.canvas_id, "演算区".into())
            .unwrap();
        store
            .add_stroke(&meta.page_id, &c2.canvas_id, &make_dummy_stroke("s-c2", 20.0))
            .unwrap();

        // Create second document, update it, rename & fuse halo into it
        let d2 = store
            .create_page_document(&meta.page_id, Some("错题整理".into()), "## 错题 1\n")
            .unwrap();
        assert!(d2.doc_id.starts_with("doc_"));
        store
            .update_page_document_body(&meta.page_id, &d2.doc_id, "## 错题 1\n\n解法修正")
            .unwrap();
        store
            .rename_page_document(&meta.page_id, &d2.doc_id, "二轮错题本".into())
            .unwrap();

        let halo = HaloAnnotation {
            halo_id: "h-doc2".into(),
            page_id: meta.page_id.clone(),
            canvas_id: None,
            doc_id: Some(d2.doc_id.clone()),
            preset_id: "builtin.amber_expand".into(),
            anchor_bbox: None,
            anchor_text_offset: Some(0),
            pin_x: None,
            pin_y: None,
            slice_cache_path: None,
            slice_asset_rel_path: None,
            context_excerpt: "解法修正".into(),
            response_markdown: "补充分步解析".into(),
            source_is_private: false,
            collapsed: false,
            fused: false,
            created_at_utc: now_utc_ms(),
            thread: Vec::new(),
            citations: Vec::new(),
        };
        store.upsert_halo(&halo).unwrap();
        let fused_d2 = store
            .fuse_halo_into_document(&meta.page_id, "h-doc2", Some(&d2.doc_id))
            .unwrap();
        assert!(fused_d2.contains("补充分步解析"));

        let snap = store.get_page_snapshot(&meta.page_id).unwrap();
        assert_eq!(snap.body_markdown, "# Main Doc");
        assert_eq!(snap.documents.len(), 2);
        assert_eq!(snap.documents[1].title, "二轮错题本");
        assert!(snap.documents[1].body_markdown.contains("补充分步解析"));

        let summary = store.list_pages().into_iter().find(|p| p.meta.page_id == meta.page_id).unwrap();
        assert_eq!(summary.canvases.len(), 2);
        assert_eq!(summary.documents.len(), 2);

        // Delete secondary canvas & document (now allowed since primary remains)
        store.delete_page_canvas(&meta.page_id, &c2.canvas_id).unwrap();
        store.delete_page_document(&meta.page_id, &d2.doc_id).unwrap();
        let after = store.get_page_snapshot(&meta.page_id).unwrap();
        assert_eq!(after.canvases.iter().filter(|c| !c.is_inline).count(), 1);
        assert_eq!(after.documents.len(), 1);

        let _ = fs::remove_dir_all(&base);
    }

    #[test]
    fn multi_canvas_and_multi_document_two_device_crdt_convergence() {
        let base = std::env::temp_dir().join(format!("saltnote_multi_sync_{}", new_ulid()));
        let d1 = VaultStore::open(base.join("d1"), Some("Tablet".into())).unwrap();
        let d2 = VaultStore::open(base.join("d2"), Some("Desktop".into())).unwrap();

        let meta = d1
            .create_page("Sync Multi", PageMode::Study, false, vec![], "Base Doc 1")
            .unwrap();
        let c2 = d1.create_page_canvas(&meta.page_id, Some("Canvas B".into())).unwrap();
        let doc2 = d1
            .create_page_document(&meta.page_id, Some("Doc B".into()), "Line 1\nLine 2\n")
            .unwrap();

        let v2_vvs = d2.export_page_version_vectors();
        for pkt in d1.export_diff_packets_against(&v2_vvs).unwrap() {
            d2.import_delta_packet_bytes(&serde_json::to_vec(&pkt).unwrap())
                .unwrap();
        }

        // Offline concurrent edits on both devices across doc1, doc2, canvas1, canvas2
        d1.update_page_document_body(&meta.page_id, "main", "Base Doc 1 + Tablet").unwrap();
        d1.update_page_document_body(&meta.page_id, &doc2.doc_id, "Line 1 (Tablet)\nLine 2\n").unwrap();
        d1.add_stroke(&meta.page_id, &c2.canvas_id, &make_dummy_stroke("st-tab", 15.0)).unwrap();

        d2.update_page_document_body(&meta.page_id, &doc2.doc_id, "Line 1\nLine 2 (Desktop)\n").unwrap();
        d2.add_stroke(&meta.page_id, "main", &make_dummy_stroke("st-pc-main", 25.0)).unwrap();
        d2.add_stroke(&meta.page_id, &c2.canvas_id, &make_dummy_stroke("st-pc-c2", 35.0)).unwrap();

        let vvs_d2 = d2.export_page_version_vectors();
        for pkt in d1.export_diff_packets_against(&vvs_d2).unwrap() {
            d2.import_delta_packet_bytes(&serde_json::to_vec(&pkt).unwrap()).unwrap();
        }
        let vvs_d1 = d1.export_page_version_vectors();
        for pkt in d2.export_diff_packets_against(&vvs_d1).unwrap() {
            d1.import_delta_packet_bytes(&serde_json::to_vec(&pkt).unwrap()).unwrap();
        }

        assert_eq!(
            d1.compute_page_state_hash(&meta.page_id).unwrap(),
            d2.compute_page_state_hash(&meta.page_id).unwrap()
        );
        let snap = d2.get_page_snapshot(&meta.page_id).unwrap();
        assert_eq!(snap.documents.len(), 2);
        assert!(snap.documents[1].body_markdown.contains("Tablet"));
        assert!(snap.documents[1].body_markdown.contains("Desktop"));
        let c2_snap = snap.canvases.iter().find(|c| c.canvas_id == c2.canvas_id).unwrap();
        assert_eq!(c2_snap.strokes.len(), 2);

        let _ = fs::remove_dir_all(&base);
    }

    #[test]
    fn collect_referenced_assets_includes_markdown_photos_after_inbox_delete() {
        let base = std::env::temp_dir().join(format!("saltnote_md_asset_ref_{}", new_ulid()));
        let store = VaultStore::open(&base, Some("AssetNode".into())).unwrap();

        let photo = store
            .capture_inbox_item(
                InboxKind::PhotoNote,
                Some("板书".into()),
                Some(b"WEBP_PRIMARY_PAYLOAD"),
                Some("webp"),
                Some(b"WEBP_THUMB_PAYLOAD"),
                0,
                false,
            )
            .unwrap();
        let rel = photo.payload.image_asset_rel_path.clone().unwrap();
        let meta = store
            .create_page("Notes", PageMode::Study, false, vec![], "")
            .unwrap();
        let doc2 = store
            .create_page_document(&meta.page_id, Some("附页".into()), &format!("![板书]({rel})"))
            .unwrap();
        assert!(!doc2.doc_id.is_empty());

        // Delete original inbox item: document's Markdown reference must keep asset in sync manifest!
        store.delete_inbox_item(&photo.inbox_id).unwrap();
        let refs = store.collect_referenced_assets();
        assert!(
            refs.iter().any(|(path, _)| path == &rel),
            "Markdown embedded photo '{rel}' must still be referenced after inbox deletion"
        );

        let _ = fs::remove_dir_all(&base);
    }

    #[test]
    fn material_links_stay_local_while_material_metadata_converges() {
        let base = std::env::temp_dir().join(format!("saltnote_material_sync_{}", new_ulid()));
        let left = VaultStore::open(base.join("left"), Some("Left".into())).unwrap();
        let right = VaultStore::open(base.join("right"), Some("Right".into())).unwrap();
        let page_id = left
            .create_page("Course", PageMode::Study, true, vec![], "Class notes")
            .unwrap()
            .page_id;
        let mut events = left.subscribe();
        let location = "content://private-material-provider/shared-token";
        for (name, location) in [("", location), ("slides.pptx", " ")] {
            assert!(left
                .add_page_material_local_link(&page_id, None, name, "pptx", None, 7, location, "")
                .is_err());
        }
        let material = left
            .add_page_material_local_link(
                &page_id,
                None,
                "slides.pptx",
                ".PPTX",
                None,
                7,
                location,
                "Lecture",
            )
            .unwrap();
        let id = &material.material_id;
        assert!(id.starts_with("mat_"));
        assert_eq!(material.storage_mode, MaterialStorageMode::LocalLink);
        assert_eq!(material.kind, MaterialKind::Ppt);
        assert_eq!(material.source_device_name, "Left");
        assert_eq!(left.list_pages()[0].materials[0].material_id, *id);
        assert!(matches!(
            events.try_recv().unwrap(),
            DocChangeEvent::PageUpdated { page_id: changed, meta, body_markdown }
                if changed == page_id && meta.updated_at_utc >= material.updated_at_utc && body_markdown == "Class notes"
        ));
        assert_eq!(
            left.paths.material_links_path(),
            base.join("left/.saltnote/local/material_links.json")
        );
        let binding_json = fs::read_to_string(left.paths.material_links_path()).unwrap();
        assert!(binding_json.contains(location));
        assert!(!fs::read(left.paths.wal_path())
            .unwrap()
            .windows(location.len())
            .any(|bytes| bytes == location.as_bytes()));
        drop(left);
        let left = VaultStore::open(base.join("left"), None).unwrap();
        let local = left.list_page_materials(&page_id).unwrap();
        assert_eq!(local[0].material, material);
        assert_eq!(local[0].local_uri_or_path.as_deref(), Some(location));
        assert_eq!(local[0].page_title, "Course");
        assert!(local[0].page_is_private);

        let sync = |source: &VaultStore, target: &VaultStore| {
            let device = source.device_state().device_id;
            let delta = source.flush_page_delta(&page_id).unwrap().unwrap();
            let bytes = fs::read(
                source
                    .paths
                    .device_deltas_dir(&device)
                    .join(&delta.filename),
            )
            .unwrap();
            let packet: DeltaPacket = serde_json::from_slice(&bytes).unwrap();
            for data in [&bytes, &packet.loro_bytes] {
                assert!(!data
                    .windows(location.len())
                    .any(|bytes| bytes == location.as_bytes()));
            }
            let doc = LoroDoc::new();
            doc.import(&packet.loro_bytes).unwrap();
            let materials = format!("{:?}", doc.get_map("materials").get_deep_value());
            assert!(!materials.contains("local_uri_or_path"));
            assert!(!materials.contains(location));
            target.import_delta_packet_bytes(&bytes).unwrap();
        };
        sync(&left, &right);
        assert!(!right.paths.material_links_path().exists());
        let remote = right.list_page_materials(&page_id).unwrap();
        assert_eq!(remote[0].material, material);
        assert!(remote[0].local_uri_or_path.is_none());
        assert!(!remote[0].vault_asset_ready);

        let alternate = "D:/other-machine/lecture.pptx";
        right.rebind_local_material_link(id, alternate).unwrap();
        assert!(right.flush_page_delta(&page_id).unwrap().is_none());
        assert_eq!(
            right.list_all_materials()[0].local_uri_or_path.as_deref(),
            Some(alternate)
        );
        left.update_page_material(&page_id, id, Some("Updated slides".into()), None)
            .unwrap();
        right
            .update_page_material(&page_id, id, None, Some("Peer annotation".into()))
            .unwrap();
        sync(&left, &right);
        sync(&right, &left);
        let merged = left.get_page_snapshot(&page_id).unwrap().materials;
        assert_eq!(merged, right.get_page_snapshot(&page_id).unwrap().materials);
        assert_eq!(merged[0].title, "Updated slides");
        assert_eq!(merged[0].note, "Peer annotation");
        left.delete_page_material(&page_id, id).unwrap();
        assert!(left.load_material_links().unwrap().is_empty());
        sync(&left, &right);
        for vault in [&left, &right] {
            assert!(vault.list_all_materials().is_empty());
            assert!(vault.list_page_materials(&page_id).unwrap().is_empty());
            let pages = vault.pages.read();
            let tombstones = read_materials_from_doc(&pages[&page_id].doc, &page_id, true);
            assert_eq!(tombstones.len(), 1);
            assert_eq!(tombstones[0].material_id, *id);
            assert!(tombstones[0].deleted);
        }
        assert_eq!(
            left.compute_page_state_hash(&page_id).unwrap(),
            right.compute_page_state_hash(&page_id).unwrap()
        );
        let _ = fs::remove_dir_all(&base);
    }

    #[test]
    fn material_assets_import_convert_and_follow_active_page_references() {
        let base = std::env::temp_dir().join(format!("saltnote_material_assets_{}", new_ulid()));
        let store = VaultStore::open(&base, None).unwrap();
        let page = store
            .create_page("Materials", PageMode::Study, false, vec![], "")
            .unwrap()
            .page_id;
        let other = store
            .create_page("Other", PageMode::Study, false, vec![], "")
            .unwrap()
            .page_id;
        let source = base.join("handout.PDF");
        let data = b"example handout";
        fs::write(&source, data).unwrap();
        let source_path = source.to_str().unwrap();
        let imported = store
            .import_page_material_from_file(&page, source_path, None, None, None, "Read first")
            .unwrap();
        let (hash, relative) = content_addressed_asset_rel_path(data, "pdf");
        assert_eq!(imported.storage_mode, MaterialStorageMode::VaultAsset);
        assert_eq!(imported.file_name, "handout.PDF");
        assert_eq!(imported.file_ext, "pdf");
        assert_eq!(imported.kind, MaterialKind::Pdf);
        assert_eq!(imported.mime_type, "application/pdf");
        assert_eq!(imported.asset_hash.as_deref(), Some(hash.as_str()));
        assert_eq!(imported.asset_rel_path.as_deref(), Some(relative.as_str()));
        assert_eq!(imported.file_size_bytes, data.len() as u64);
        assert_eq!(fs::read(base.join(&relative)).unwrap(), data);
        assert_eq!(
            store.collect_referenced_assets(),
            [(relative.clone(), false)]
        );
        assert!(store.list_page_materials(&page).unwrap()[0].vault_asset_ready);

        let local = store
            .add_page_material_local_link(
                &other,
                Some("Worksheet".into()),
                "worksheet.docx",
                "docx",
                None,
                0,
                "content://local/worksheet",
                "Practice",
            )
            .unwrap();
        let converted = store
            .convert_material_to_vault_asset(&other, &local.material_id, source_path)
            .unwrap();
        assert_eq!(converted.material_id, local.material_id);
        assert_eq!(converted.created_at_utc, local.created_at_utc);
        assert_eq!(converted.title, local.title);
        assert_eq!(converted.note, local.note);
        assert_eq!(converted.storage_mode, MaterialStorageMode::VaultAsset);
        assert_eq!(converted.asset_hash, imported.asset_hash);
        assert_eq!(converted.file_size_bytes, imported.file_size_bytes);
        let converted_rel = converted.asset_rel_path.clone().unwrap();
        assert_eq!(fs::read(base.join(&converted_rel)).unwrap(), data);
        let all = store.list_all_materials();
        assert_eq!(all.len(), 2);
        assert!(all.iter().all(|view| view.vault_asset_ready));
        assert!(all[0].material.updated_at_utc >= all[1].material.updated_at_utc);

        let oversized = File::create(base.join("oversized.pdf")).unwrap();
        oversized.set_len(MAX_VAULT_MATERIAL_BYTES + 1).unwrap();
        let oversized_path = base.join("oversized.pdf");
        assert!(matches!(
            store.import_page_material_from_file(
                &page,
                oversized_path.to_str().unwrap(),
                None,
                None,
                None,
                ""
            ),
            Err(SaltError::InvalidInput(_))
        ));
        assert!(matches!(
            store.convert_material_to_vault_asset(
                &other,
                &local.material_id,
                oversized_path.to_str().unwrap()
            ),
            Err(SaltError::InvalidInput(_))
        ));
        assert!(matches!(
            store.import_page_material_from_file(
                &page,
                base.to_str().unwrap(),
                None,
                None,
                None,
                ""
            ),
            Err(SaltError::InvalidInput(_))
        ));
        drop(oversized);
        store
            .delete_page_material(&page, &imported.material_id)
            .unwrap();
        assert_eq!(store.collect_referenced_assets(), [(converted_rel, false)]);
        assert_eq!(store.list_all_materials().len(), 1);
        store.delete_page(&other).unwrap();
        assert!(store.collect_referenced_assets().is_empty());
        assert!(store.list_all_materials().is_empty());
        let _ = fs::remove_dir_all(&base);
    }

    #[test]
    fn local_ui_prefs_roundtrip_and_recent_visit_dedup() {
        let base = std::env::temp_dir().join(format!("saltnote_ui_prefs_{}", new_ulid()));
        let store = VaultStore::open(&base, Some("PrefsNode".into())).unwrap();

        let initial = store.load_ui_prefs();
        assert_eq!(initial.pen_palette_argb.len(), 5);

        let mut custom = initial.clone();
        custom.pen_palette_argb[0] = 0xFFFF6B6B;
        custom.recent_custom_colors_argb = vec![0xFFFF6B6B, 0xFF00AAFF];
        store.save_ui_prefs(&custom).unwrap();

        store.record_page_visit("p1", Some("study"), Some("main"), Some("main")).unwrap();
        store.record_page_visit("p2", Some("journal"), Some("cvs_2"), None).unwrap();
        let prefs_after = store.record_page_visit("p1", None, None, Some("doc_2")).unwrap();
        assert_eq!(prefs_after.recent_pages.len(), 2);
        assert_eq!(prefs_after.recent_pages[0].page_id, "p1");
        assert_eq!(prefs_after.recent_pages[0].last_mode.as_deref(), Some("study"));
        assert_eq!(prefs_after.recent_pages[0].last_doc_id.as_deref(), Some("doc_2"));

        store.record_card_visit("c1", "p1").unwrap();
        store.record_card_visit("c2", "p2").unwrap();
        let prefs_cards = store.record_card_visit("c1", "p1").unwrap();
        assert_eq!(prefs_cards.recent_cards.len(), 2);
        assert_eq!(prefs_cards.recent_cards[0].card_id, "c1");
        assert_eq!(prefs_cards.pen_palette_argb[0], 0xFFFF6B6B);

        let _ = fs::remove_dir_all(&base);
    }

    #[test]
    fn duplicate_titles_created_back_to_back_get_distinct_markdown_files_and_export() {
        let base = std::env::temp_dir().join(format!("saltnote_md_collision_{}", new_ulid()));
        let backup = std::env::temp_dir().join(format!("saltnote_md_backup_{}", new_ulid()));
        let store = VaultStore::open(&base, Some("MdNode".into())).unwrap();

        let p1 = store
            .create_page("Untitled Note", PageMode::Study, false, vec![], "Body One")
            .unwrap();
        let p2 = store
            .create_page("Untitled Note", PageMode::Study, false, vec![], "Body Two")
            .unwrap();
        let f1 = format_markdown_filename(&p1);
        let f2 = format_markdown_filename(&p2);
        assert_ne!(f1, f2, "Two pages created in the same minute must not share one .md path");
        assert!(base.join("pages").join(&f1).is_file());
        assert!(base.join("pages").join(&f2).is_file());

        // Backup inside active vault must be rejected to prevent infinite recursion
        assert!(store.export_markdown_backup(base.join("nested_backup")).is_err());
        assert!(store.export_markdown_backup(&base).is_err());

        let count = store.export_markdown_backup(&backup).unwrap();
        assert_eq!(count, 2);
        assert!(backup.join("pages").join(&f1).is_file());
        assert!(backup.join("pages").join(&f2).is_file());

        let _ = fs::remove_dir_all(&base);
        let _ = fs::remove_dir_all(&backup);
    }

    #[test]
    fn wal_is_compacted_after_clean_full_flush_and_reopens_intact() {
        let base = std::env::temp_dir().join(format!("saltnote_wal_compact_{}", new_ulid()));
        let store = VaultStore::open(&base, Some("WalNode".into())).unwrap();
        let p = store
            .create_page("WAL Test", PageMode::Study, false, vec![], "Initial body")
            .unwrap();
        store.update_page_body(&p.page_id, "Updated body").unwrap();
        assert!(fs::metadata(store.paths().wal_path()).unwrap().len() > 0);

        let flushed = store.flush_all_dirty_deltas().unwrap();
        assert!(!flushed.is_empty());
        assert_eq!(
            fs::metadata(store.paths().wal_path()).unwrap().len(),
            0,
            "Clean full flush should truncate wal.bin"
        );
        drop(store);

        let reopened = VaultStore::open(&base, Some("WalNode".into())).unwrap();
        assert_eq!(
            reopened.get_page_snapshot(&p.page_id).unwrap().body_markdown,
            "Updated body"
        );
        let _ = fs::remove_dir_all(&base);
    }

    #[test]
    fn import_delta_rejects_path_traversal_device_or_page_ids() {
        let base = std::env::temp_dir().join(format!("saltnote_delta_sec_{}", new_ulid()));
        let store = VaultStore::open(&base, Some("SecNode".into())).unwrap();
        let bad_packet = DeltaPacket {
            page_id: "valid_page".into(),
            device_id: "../escape".into(),
            seq: 1,
            created_at_utc: 1,
            loro_bytes: vec![],
        };
        let payload = serde_json::to_vec(&bad_packet).unwrap();
        assert!(store.import_delta_packet_bytes(&payload).is_err());

        let bad_page = DeltaPacket {
            page_id: "../escape_page".into(),
            device_id: "dev_ok".into(),
            seq: 1,
            created_at_utc: 1,
            loro_bytes: vec![],
        };
        let payload2 = serde_json::to_vec(&bad_page).unwrap();
        assert!(store.import_delta_packet_bytes(&payload2).is_err());
        let _ = fs::remove_dir_all(&base);
    }
}
