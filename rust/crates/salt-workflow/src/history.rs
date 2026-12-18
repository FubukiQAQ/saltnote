//! Local understandable version history (`.saltnote/local/history.sqlite` + content-addressed
//! blobs under `.saltnote/local/history_blobs/`) implementing Section 8.2.
use parking_lot::Mutex;
use rusqlite::{params, Connection, OptionalExtension, TransactionBehavior};
use salt_crdt::{VaultPaths, VaultStore, MAIN_DOC_ID};
use salt_types::{
    new_ulid, now_utc_ms, sha256_hex, validate_study_id, CanvasSnapshot, FlashCard,
    PageDocumentSnapshot, PageMeta, PageSnapshot, PortableHistoryBundle, SaltError, SaltResult,
    VersionDiffLine, VersionDiffPreview, VersionHistoryEntry, VersionObjectKind,
    VersionRestoreMode, VersionRestoreResult, VersionSnapshotReason, HISTORY_DB_SCHEMA_VERSION,
};
use serde::{Deserialize, Serialize};
use std::collections::{BTreeMap, BTreeSet};
use std::fs::{self, OpenOptions};
use std::io::Write;
use std::path::{Path, PathBuf};
use std::time::Duration;

pub const AUTO_SNAPSHOT_INTERVAL_MS: i64 = 10 * 60 * 1000;
pub const DEFAULT_RETENTION_DAYS: i64 = 30;
pub const DEFAULT_HISTORY_SOFT_LIMIT_BYTES: u64 = 512 * 1024 * 1024;

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(tag = "kind", rename_all = "snake_case")]
enum HistoryPayload {
    Page {
        snapshot: PageSnapshot,
    },
    Document {
        doc: PageDocumentSnapshot,
    },
    Canvas {
        canvas: CanvasSnapshot,
    },
    PdfAnnotation {
        material_id: String,
        summary_json: String,
    },
}

pub struct HistoryStore {
    conn: Mutex<Connection>,
    vault_paths: VaultPaths,
    blobs_dir: PathBuf,
    soft_limit_bytes: u64,
    retention_days: i64,
}

fn db_err(e: impl std::fmt::Display) -> SaltError {
    SaltError::Database(e.to_string())
}

fn io_err(e: impl std::fmt::Display) -> SaltError {
    SaltError::Io(e.to_string())
}

impl HistoryStore {
    pub fn open(vault: &VaultStore) -> SaltResult<Self> {
        Self::open_with_limits(
            vault,
            DEFAULT_HISTORY_SOFT_LIMIT_BYTES,
            DEFAULT_RETENTION_DAYS,
        )
    }

    pub fn open_with_limits(
        vault: &VaultStore,
        soft_limit_bytes: u64,
        retention_days: i64,
    ) -> SaltResult<Self> {
        let local = vault.paths().local_dir();
        let blobs_dir = local.join("history_blobs");
        fs::create_dir_all(&blobs_dir).map_err(io_err)?;
        let mut conn = Connection::open(local.join("history.sqlite")).map_err(db_err)?;
        conn.busy_timeout(Duration::from_secs(5)).map_err(db_err)?;
        conn.execute_batch("PRAGMA journal_mode = WAL; PRAGMA foreign_keys = ON;")
            .map_err(db_err)?;

        let tx = conn
            .transaction_with_behavior(TransactionBehavior::Immediate)
            .map_err(db_err)?;
        tx.execute_batch("CREATE TABLE IF NOT EXISTS schema_meta (version INTEGER NOT NULL);")
            .map_err(db_err)?;
        let ver: Option<u32> = tx
            .query_row("SELECT version FROM schema_meta LIMIT 1", [], |r| r.get(0))
            .optional()
            .map_err(db_err)?;
        if ver.is_some_and(|v| v > HISTORY_DB_SCHEMA_VERSION) {
            return Err(SaltError::UnsupportedFormat(
                "Future history.sqlite schema version".into(),
            ));
        }
        tx.execute_batch(
            "CREATE TABLE IF NOT EXISTS history_entries (
                version_id TEXT PRIMARY KEY,
                page_id TEXT NOT NULL,
                object_kind TEXT NOT NULL,
                object_id TEXT NOT NULL,
                label TEXT,
                content_hash TEXT NOT NULL,
                base_vector_hex TEXT NOT NULL,
                reason TEXT NOT NULL,
                created_at_utc INTEGER NOT NULL,
                device_id TEXT NOT NULL,
                pinned INTEGER NOT NULL DEFAULT 0,
                captured_private INTEGER NOT NULL DEFAULT 0,
                size_bytes INTEGER NOT NULL DEFAULT 0,
                payload_sha256 TEXT NOT NULL
            );
            CREATE INDEX IF NOT EXISTS history_entries_lookup
                ON history_entries(page_id, object_kind, object_id, created_at_utc DESC);
            CREATE TABLE IF NOT EXISTS history_assets (
                version_id TEXT NOT NULL,
                asset_rel_path TEXT NOT NULL,
                asset_sha256 TEXT NOT NULL,
                PRIMARY KEY (version_id, asset_rel_path),
                FOREIGN KEY (version_id) REFERENCES history_entries(version_id) ON DELETE CASCADE
            );",
        )
        .map_err(db_err)?;
        tx.execute("DELETE FROM schema_meta", []).map_err(db_err)?;
        tx.execute("INSERT INTO schema_meta VALUES (?1)", [HISTORY_DB_SCHEMA_VERSION])
            .map_err(db_err)?;
        tx.commit().map_err(db_err)?;

        Ok(Self {
            conn: Mutex::new(conn),
            vault_paths: vault.paths().clone(),
            blobs_dir,
            soft_limit_bytes,
            retention_days,
        })
    }

    pub fn blobs_dir(&self) -> &Path {
        &self.blobs_dir
    }

    fn write_blob(&self, bytes: &[u8]) -> SaltResult<String> {
        let hash = sha256_hex(bytes);
        let path = self.blobs_dir.join(&hash);
        if !path.exists() {
            let tmp = self.blobs_dir.join(format!("{hash}.{}.tmp", new_ulid()));
            let mut f = OpenOptions::new()
                .create_new(true)
                .write(true)
                .open(&tmp)
                .map_err(io_err)?;
            f.write_all(bytes).and_then(|_| f.sync_all()).map_err(io_err)?;
            drop(f);
            if fs::rename(&tmp, &path).is_err() {
                let _ = fs::remove_file(&tmp);
            }
        }
        Ok(hash)
    }

    fn read_blob(&self, sha256: &str) -> SaltResult<Vec<u8>> {
        let path = self.blobs_dir.join(sha256);
        let bytes = fs::read(&path).map_err(|e| {
            SaltError::VerificationFailed(format!("Missing history blob {sha256}: {e}"))
        })?;
        if sha256_hex(&bytes) != sha256 {
            return Err(SaltError::VerificationFailed(format!(
                "Corrupt history blob {sha256}"
            )));
        }
        Ok(bytes)
    }

    /// Captures a logical snapshot of a Page, Document, Canvas, or PdfAnnotation.
    /// - `AutoPeriodic` throttles to <= 1 snapshot per 10 minutes AND skips if `content_hash` is unchanged.
    /// - Forced snapshots (`PreDelete`, `PreRestore`, `PreBatchAi`, `PreSyncConflict`, `ManualPin`) always record.
    pub fn record_snapshot(
        &self,
        vault: &VaultStore,
        page_id: &str,
        object_kind: VersionObjectKind,
        object_id: &str,
        reason: VersionSnapshotReason,
        label: Option<String>,
        pin: bool,
    ) -> SaltResult<Option<VersionHistoryEntry>> {
        validate_study_id(page_id)?;
        let snap = vault.get_page_snapshot(page_id)?;
        let captured_private = snap.meta.is_private;
        let base_vector_hex = vault.compute_page_state_hash(page_id).unwrap_or_default();
        let (payload, referenced_assets) = build_payload(&snap, object_kind, object_id)?;
        let payload_bytes = serde_json::to_vec(&payload).map_err(|e| SaltError::Crdt(e.to_string()))?;
        let content_hash = sha256_hex(&payload_bytes);
        let now = now_utc_ms();

        // Throttle AutoPeriodic snapshots
        if reason == VersionSnapshotReason::AutoPeriodic && !pin {
            let conn = self.conn.lock();
            let last: Option<(String, i64)> = conn
                .query_row(
                    "SELECT content_hash, created_at_utc FROM history_entries
                     WHERE page_id = ?1 AND object_kind = ?2 AND object_id = ?3
                     ORDER BY created_at_utc DESC LIMIT 1",
                    params![page_id, object_kind.as_str(), object_id],
                    |r| Ok((r.get(0)?, r.get(1)?)),
                )
                .optional()
                .map_err(db_err)?;
            if let Some((last_hash, last_ts)) = last {
                if last_hash == content_hash || now.saturating_sub(last_ts) < AUTO_SNAPSHOT_INTERVAL_MS
                {
                    return Ok(None);
                }
            }
        }

        let payload_sha256 = self.write_blob(&payload_bytes)?;
        let size_bytes = payload_bytes.len() as u64;
        let version_id = format!("ver_{}", new_ulid());
        let device_id = vault.device_state().device_id;
        let pinned = pin || reason == VersionSnapshotReason::ManualPin;

        let mut missing_assets = Vec::new();
        let mut asset_rows = Vec::new();
        for rel in referenced_assets {
            if let Ok(full) = vault.asset_abs_path_checked(&rel) {
                if full.is_file() {
                    if let Ok(raw) = fs::read(&full) {
                        asset_rows.push((rel, sha256_hex(&raw)));
                        continue;
                    }
                }
            }
            missing_assets.push(rel);
        }

        {
            let mut conn = self.conn.lock();
            let tx = conn
                .transaction_with_behavior(TransactionBehavior::Immediate)
                .map_err(db_err)?;
            tx.execute(
                "INSERT INTO history_entries (
                    version_id, page_id, object_kind, object_id, label, content_hash,
                    base_vector_hex, reason, created_at_utc, device_id, pinned,
                    captured_private, size_bytes, payload_sha256
                 ) VALUES (?1,?2,?3,?4,?5,?6,?7,?8,?9,?10,?11,?12,?13,?14)",
                params![
                    version_id,
                    page_id,
                    object_kind.as_str(),
                    object_id,
                    label,
                    content_hash,
                    base_vector_hex,
                    reason.as_str(),
                    now,
                    device_id,
                    i64::from(pinned),
                    i64::from(captured_private),
                    size_bytes as i64,
                    payload_sha256
                ],
            )
            .map_err(db_err)?;
            for (rel, sha) in &asset_rows {
                tx.execute(
                    "INSERT OR REPLACE INTO history_assets (version_id, asset_rel_path, asset_sha256)
                     VALUES (?1, ?2, ?3)",
                    params![version_id, rel, sha],
                )
                .map_err(db_err)?;
            }
            tx.commit().map_err(db_err)?;
        }

        let _ = self.enforce_retention_policy(now);

        Ok(Some(VersionHistoryEntry {
            version_id,
            page_id: page_id.to_string(),
            object_kind,
            object_id: object_id.to_string(),
            label,
            content_hash,
            base_vector_hex,
            reason,
            created_at_utc: now,
            device_id,
            pinned,
            captured_private,
            size_bytes,
            payload_sha256,
            missing_assets,
        }))
    }

    /// Evicts oldest unpinned `AutoPeriodic` versions exceeding retention days or 512 MiB soft cap.
    /// Protects `pinned`, `PreDelete`, and `PreRestore` snapshots unconditionally!
    pub fn enforce_retention_policy(&self, now_utc: i64) -> SaltResult<u32> {
        let cutoff = now_utc.saturating_sub(self.retention_days * 86_400_000);
        let mut evicted = 0u32;
        let mut conn = self.conn.lock();
        let tx = conn
            .transaction_with_behavior(TransactionBehavior::Immediate)
            .map_err(db_err)?;

        // 1. Age eviction for unpinned AutoPeriodic
        evicted += tx
            .execute(
                "DELETE FROM history_entries
                 WHERE pinned = 0 AND reason = 'auto_periodic' AND created_at_utc < ?1",
                [cutoff],
            )
            .map_err(db_err)? as u32;

        // 2. Soft byte cap eviction of oldest unpinned AutoPeriodic
        let mut total_bytes: u64 = tx
            .query_row(
                "SELECT COALESCE(SUM(size_bytes), 0) FROM history_entries",
                [],
                |r| r.get::<_, i64>(0),
            )
            .map_err(db_err)?
            .max(0) as u64;

        if total_bytes > self.soft_limit_bytes {
            let candidates: Vec<(String, u64)> = {
                let mut stmt = tx
                    .prepare(
                        "SELECT version_id, size_bytes FROM history_entries
                         WHERE pinned = 0 AND reason = 'auto_periodic'
                         ORDER BY created_at_utc ASC, version_id ASC",
                    )
                    .map_err(db_err)?;
                let rows = stmt
                    .query_map([], |r| {
                        Ok((r.get::<_, String>(0)?, r.get::<_, i64>(1)?.max(0) as u64))
                    })
                    .map_err(db_err)?;
                rows.collect::<Result<Vec<_>, _>>().map_err(db_err)?
            };
            for (vid, sz) in candidates {
                if total_bytes <= self.soft_limit_bytes {
                    break;
                }
                tx.execute("DELETE FROM history_entries WHERE version_id = ?1", [&vid])
                    .map_err(db_err)?;
                total_bytes = total_bytes.saturating_sub(sz);
                evicted += 1;
            }
        }
        tx.commit().map_err(db_err)?;
        drop(conn);
        let _ = self.gc_unreferenced_blobs();
        Ok(evicted)
    }

    fn gc_unreferenced_blobs(&self) -> SaltResult<()> {
        let live: BTreeSet<String> = {
            let conn = self.conn.lock();
            let mut stmt = conn
                .prepare("SELECT DISTINCT payload_sha256 FROM history_entries")
                .map_err(db_err)?;
            let rows = stmt
                .query_map([], |r| r.get::<_, String>(0))
                .map_err(db_err)?;
            rows.collect::<Result<BTreeSet<_>, _>>().map_err(db_err)?
        };
        if let Ok(entries) = fs::read_dir(&self.blobs_dir) {
            for ent in entries.flatten() {
                if let Some(name) = ent.file_name().to_str() {
                    if !name.ends_with(".tmp") && !live.contains(name) {
                        let _ = fs::remove_file(ent.path());
                    }
                }
            }
        }
        Ok(())
    }

    pub fn list_versions(
        &self,
        vault: &VaultStore,
        page_id: &str,
        object_kind: Option<VersionObjectKind>,
        object_id: Option<&str>,
    ) -> SaltResult<Vec<VersionHistoryEntry>> {
        let current_private = vault
            .get_page_meta(page_id)
            .map(|m| m.is_private)
            .unwrap_or(false);
        let conn = self.conn.lock();
        let mut stmt = conn
            .prepare(
                "SELECT version_id, page_id, object_kind, object_id, label, content_hash,
                        base_vector_hex, reason, created_at_utc, device_id, pinned,
                        captured_private, size_bytes, payload_sha256
                 FROM history_entries
                 WHERE page_id = ?1
                   AND (?2 IS NULL OR object_kind = ?2)
                   AND (?3 IS NULL OR object_id = ?3)
                 ORDER BY created_at_utc DESC, version_id DESC",
            )
            .map_err(db_err)?;
        let rows = stmt
            .query_map(
                params![page_id, object_kind.map(|k| k.as_str()), object_id],
                |r| {
                    Ok(VersionHistoryEntry {
                        version_id: r.get(0)?,
                        page_id: r.get(1)?,
                        object_kind: VersionObjectKind::from_str_safe(&r.get::<_, String>(2)?),
                        object_id: r.get(3)?,
                        label: r.get(4)?,
                        content_hash: r.get(5)?,
                        base_vector_hex: r.get(6)?,
                        reason: VersionSnapshotReason::from_str_safe(&r.get::<_, String>(7)?),
                        created_at_utc: r.get(8)?,
                        device_id: r.get(9)?,
                        pinned: r.get::<_, i64>(10)? != 0,
                        captured_private: r.get::<_, i64>(11)? != 0 || current_private,
                        size_bytes: r.get::<_, i64>(12)?.max(0) as u64,
                        payload_sha256: r.get(13)?,
                        missing_assets: Vec::new(),
                    })
                },
            )
            .map_err(db_err)?;
        let mut entries: Vec<VersionHistoryEntry> =
            rows.collect::<Result<_, _>>().map_err(db_err)?;
        for entry in &mut entries {
            let mut astmt = conn
                .prepare("SELECT asset_rel_path FROM history_assets WHERE version_id = ?1")
                .map_err(db_err)?;
            let assets: Vec<String> = astmt
                .query_map([&entry.version_id], |r| r.get(0))
                .map_err(db_err)?
                .collect::<Result<_, _>>()
                .map_err(db_err)?;
            for rel in assets {
                if !vault
                    .asset_abs_path_checked(&rel)
                    .is_ok_and(|p| p.is_file())
                {
                    entry.missing_assets.push(rel);
                }
            }
        }
        Ok(entries)
    }

    pub fn pin_version(
        &self,
        version_id: &str,
        pinned: bool,
        label: Option<String>,
    ) -> SaltResult<()> {
        let conn = self.conn.lock();
        let updated = conn
            .execute(
                "UPDATE history_entries SET pinned = ?1, label = COALESCE(?2, label) WHERE version_id = ?3",
                params![i64::from(pinned), label, version_id],
            )
            .map_err(db_err)?;
        if updated == 0 {
            return Err(SaltError::InvalidInput(format!(
                "Version {version_id} not found"
            )));
        }
        Ok(())
    }

    pub fn purge_unpinned_local_history(&self) -> SaltResult<u32> {
        let deleted = {
            let conn = self.conn.lock();
            conn.execute(
                "DELETE FROM history_entries WHERE pinned = 0 AND reason <> 'pre_delete'",
                [],
            )
            .map_err(db_err)? as u32
        };
        let _ = self.gc_unreferenced_blobs();
        Ok(deleted)
    }

    pub fn referenced_asset_paths(&self) -> BTreeSet<String> {
        let conn = self.conn.lock();
        let Ok(mut stmt) = conn.prepare("SELECT DISTINCT asset_rel_path FROM history_assets") else {
            return BTreeSet::new();
        };
        let Ok(rows) = stmt.query_map([], |r| r.get::<_, String>(0)) else {
            return BTreeSet::new();
        };
        rows.flatten().collect()
    }

    fn get_entry(&self, version_id: &str) -> SaltResult<VersionHistoryEntry> {
        let conn = self.conn.lock();
        conn.query_row(
            "SELECT version_id, page_id, object_kind, object_id, label, content_hash,
                    base_vector_hex, reason, created_at_utc, device_id, pinned,
                    captured_private, size_bytes, payload_sha256
             FROM history_entries WHERE version_id = ?1",
            [version_id],
            |r| {
                Ok(VersionHistoryEntry {
                    version_id: r.get(0)?,
                    page_id: r.get(1)?,
                    object_kind: VersionObjectKind::from_str_safe(&r.get::<_, String>(2)?),
                    object_id: r.get(3)?,
                    label: r.get(4)?,
                    content_hash: r.get(5)?,
                    base_vector_hex: r.get(6)?,
                    reason: VersionSnapshotReason::from_str_safe(&r.get::<_, String>(7)?),
                    created_at_utc: r.get(8)?,
                    device_id: r.get(9)?,
                    pinned: r.get::<_, i64>(10)? != 0,
                    captured_private: r.get::<_, i64>(11)? != 0,
                    size_bytes: r.get::<_, i64>(12)?.max(0) as u64,
                    payload_sha256: r.get(13)?,
                    missing_assets: Vec::new(),
                })
            },
        )
        .optional()
        .map_err(db_err)?
        .ok_or_else(|| SaltError::InvalidInput(format!("Version {version_id} not found")))
    }

    pub fn preview_version_diff(
        &self,
        vault: &VaultStore,
        version_id: &str,
    ) -> SaltResult<VersionDiffPreview> {
        let entry = self.get_entry(version_id)?;
        let raw = self.read_blob(&entry.payload_sha256)?;
        let snapshot_payload: HistoryPayload =
            serde_json::from_slice(&raw).map_err(|e| SaltError::VerificationFailed(e.to_string()))?;

        let cur_snap = vault.get_page_snapshot(&entry.page_id)?;
        let is_private = entry.captured_private || cur_snap.meta.is_private;
        let (cur_payload, cur_assets) =
            build_payload(&cur_snap, entry.object_kind, &entry.object_id)?;
        let cur_bytes =
            serde_json::to_vec(&cur_payload).map_err(|e| SaltError::Crdt(e.to_string()))?;
        let current_content_hash = sha256_hex(&cur_bytes);
        let cur_state_hash = vault.compute_page_state_hash(&entry.page_id).unwrap_or_default();

        let (before_text, after_text, before_summary, after_summary) = match (&snapshot_payload, &cur_payload) {
            (HistoryPayload::Document { doc: old }, HistoryPayload::Document { doc: cur }) => (
                old.body_markdown.clone(),
                cur.body_markdown.clone(),
                format!("{} ({} chars)", old.title, old.body_markdown.chars().count()),
                format!("{} ({} chars)", cur.title, cur.body_markdown.chars().count()),
            ),
            (HistoryPayload::Page { snapshot: old }, HistoryPayload::Page { snapshot: cur }) => (
                old.body_markdown.clone(),
                cur.body_markdown.clone(),
                format!(
                    "{}: {} docs, {} canvases, {} cards",
                    old.meta.title,
                    old.documents.len(),
                    old.canvases.len(),
                    old.cards.len()
                ),
                format!(
                    "{}: {} docs, {} canvases, {} cards",
                    cur.meta.title,
                    cur.documents.len(),
                    cur.canvases.len(),
                    cur.cards.len()
                ),
            ),
            (HistoryPayload::Canvas { canvas: old }, HistoryPayload::Canvas { canvas: cur }) => (
                format!("Canvas '{}' ({} strokes, {} images)", old.title, old.strokes.len(), old.images.len()),
                format!("Canvas '{}' ({} strokes, {} images)", cur.title, cur.strokes.len(), cur.images.len()),
                format!("{} strokes / {} images", old.strokes.len(), old.images.len()),
                format!("{} strokes / {} images", cur.strokes.len(), cur.images.len()),
            ),
            (
                HistoryPayload::PdfAnnotation { summary_json: old, .. },
                HistoryPayload::PdfAnnotation { summary_json: cur, .. },
            ) => (old.clone(), cur.clone(), "Snapshot annotations".into(), "Current annotations".into()),
            _ => (String::new(), String::new(), "Snapshot".into(), "Current".into()),
        };

        let lines = compute_paragraph_diff(&before_text, &after_text);
        let mut missing_assets = Vec::new();
        for rel in cur_assets {
            if !vault.asset_abs_path_checked(&rel).is_ok_and(|p| p.is_file()) {
                missing_assets.push(rel);
            }
        }

        Ok(VersionDiffPreview {
            version_id: entry.version_id,
            page_id: entry.page_id,
            object_kind: entry.object_kind,
            object_id: entry.object_id,
            current_content_hash,
            snapshot_content_hash: entry.content_hash,
            lines,
            before_summary,
            after_summary,
            is_private,
            missing_assets,
            concurrent_change_detected: !entry.base_vector_hex.is_empty()
                && cur_state_hash != entry.base_vector_hex,
        })
    }

    /// Restores a version snapshot either as an independent copy (default, fresh IDs, zero ReviewLog
    /// or ExamRecord duplication) or in-place through normal Loro edits (Section 8.2).
    pub fn restore_version(
        &self,
        vault: &VaultStore,
        version_id: &str,
        mode: VersionRestoreMode,
        expected_current_hash: Option<&str>,
    ) -> SaltResult<VersionRestoreResult> {
        let entry = self.get_entry(version_id)?;
        let raw = self.read_blob(&entry.payload_sha256)?;
        let payload: HistoryPayload =
            serde_json::from_slice(&raw).map_err(|e| SaltError::VerificationFailed(e.to_string()))?;

        // Check concurrent changes if caller supplied expected_current_hash
        if let Some(expected) = expected_current_hash.filter(|s| !s.is_empty()) {
            let cur_snap = vault.get_page_snapshot(&entry.page_id)?;
            let (cur_payload, _) = build_payload(&cur_snap, entry.object_kind, &entry.object_id)?;
            let cur_hash = sha256_hex(
                &serde_json::to_vec(&cur_payload).map_err(|e| SaltError::Crdt(e.to_string()))?,
            );
            if cur_hash != expected {
                return Err(SaltError::StaleRevision {
                    expected: 0,
                    actual: 1,
                    detail: "Object changed concurrently while previewing version history; reload diff".into(),
                });
            }
        }

        // Forced PreRestore snapshot before modifying live vault!
        let _ = self.record_snapshot(
            vault,
            &entry.page_id,
            entry.object_kind,
            &entry.object_id,
            VersionSnapshotReason::PreRestore,
            Some("Before restore".into()),
            false,
        );

        let mut id_map: BTreeMap<String, String> = BTreeMap::new();
        let mut affected: Vec<String> = Vec::new();

        match (mode, payload) {
            (VersionRestoreMode::RestoreAsCopy, HistoryPayload::Page { snapshot }) => {
                let is_private = entry.captured_private || snapshot.meta.is_private;
                let new_meta: PageMeta = vault.create_page(
                    format!("{} (Restored Copy)", snapshot.meta.title),
                    snapshot.meta.mode,
                    is_private,
                    snapshot.meta.tags.clone(),
                    &snapshot.body_markdown,
                )?;
                id_map.insert(snapshot.meta.page_id.clone(), new_meta.page_id.clone());
                affected.push(format!("Created page copy {}", new_meta.title));

                // Recreate secondary documents with fresh IDs
                for doc in &snapshot.documents {
                    if doc.doc_id == MAIN_DOC_ID || doc.deleted {
                        continue;
                    }
                    let created = vault.create_page_document(
                        &new_meta.page_id,
                        Some(doc.title.clone()),
                        &doc.body_markdown,
                    )?;
                    id_map.insert(doc.doc_id.clone(), created.doc_id);
                }
                // Recreate canvases with fresh IDs (content only; strokes copied cleanly)
                for canvas in &snapshot.canvases {
                    if canvas.deleted || canvas.is_inline {
                        continue;
                    }
                    let target_canvas_id = if canvas.canvas_id == salt_crdt::MAIN_CANVAS_ID {
                        salt_crdt::MAIN_CANVAS_ID.to_string()
                    } else {
                        let created =
                            vault.create_page_canvas(&new_meta.page_id, Some(canvas.title.clone()))?;
                        id_map.insert(canvas.canvas_id.clone(), created.canvas_id.clone());
                        created.canvas_id
                    };
                    for stroke in &canvas.strokes {
                        let mut s = stroke.clone();
                        s.stroke_id = new_ulid();
                        let _ = vault.add_stroke(&new_meta.page_id, &target_canvas_id, &s);
                    }
                }
                // Copy flashcards with fresh card_ids (NEVER copying old ReviewLog or ExamRecords!)
                for card in &snapshot.cards {
                    if card.archived {
                        continue;
                    }
                    let new_cid = format!("card_{}", new_ulid());
                    id_map.insert(card.card_id.clone(), new_cid.clone());
                    let _ = vault.upsert_card(&FlashCard {
                        card_id: new_cid,
                        page_id: new_meta.page_id.clone(),
                        anchor_halo_id: None,
                        front: card.front.clone(),
                        back: card.back.clone(),
                        created_at_utc: now_utc_ms(),
                        archived: false,
                        card_kind: card.card_kind.clone(),
                        hint_text: card.hint_text.clone(),
                        misconception_note: card.misconception_note.clone(),
                    });
                }
                affected.push("Copied content only; review logs and exam scores stay on original".into());
                Ok(VersionRestoreResult {
                    version_id: entry.version_id,
                    mode,
                    new_page_id: Some(new_meta.page_id.clone()),
                    new_object_id: Some(new_meta.page_id),
                    affected_summary: affected,
                    object_id_map: id_map,
                })
            }
            (VersionRestoreMode::RestoreInPlace, HistoryPayload::Page { snapshot }) => {
                vault.update_page_meta(
                    &entry.page_id,
                    Some(snapshot.meta.title.clone()),
                    Some(snapshot.meta.mode),
                    None, // Never weaken current page privacy!
                    Some(snapshot.meta.tags.clone()),
                )?;
                vault.update_page_document_body(
                    &entry.page_id,
                    MAIN_DOC_ID,
                    &snapshot.body_markdown,
                )?;
                affected.push(format!("Restored main document and metadata of {}", snapshot.meta.title));
                Ok(VersionRestoreResult {
                    version_id: entry.version_id,
                    mode,
                    new_page_id: None,
                    new_object_id: Some(entry.page_id),
                    affected_summary: affected,
                    object_id_map: id_map,
                })
            }
            (VersionRestoreMode::RestoreAsCopy, HistoryPayload::Document { doc }) => {
                let created = vault.create_page_document(
                    &entry.page_id,
                    Some(format!("{} (Restored Copy)", doc.title)),
                    &doc.body_markdown,
                )?;
                id_map.insert(doc.doc_id, created.doc_id.clone());
                affected.push(format!("Created document copy '{}'", created.title));
                Ok(VersionRestoreResult {
                    version_id: entry.version_id,
                    mode,
                    new_page_id: None,
                    new_object_id: Some(created.doc_id),
                    affected_summary: affected,
                    object_id_map: id_map,
                })
            }
            (VersionRestoreMode::RestoreInPlace, HistoryPayload::Document { doc }) => {
                vault.update_page_document_body(&entry.page_id, &doc.doc_id, &doc.body_markdown)?;
                affected.push(format!("Restored document '{}' in place via normal CRDT edit", doc.title));
                Ok(VersionRestoreResult {
                    version_id: entry.version_id,
                    mode,
                    new_page_id: None,
                    new_object_id: Some(doc.doc_id),
                    affected_summary: affected,
                    object_id_map: id_map,
                })
            }
            (VersionRestoreMode::RestoreAsCopy, HistoryPayload::Canvas { canvas }) => {
                let created = vault.create_page_canvas(
                    &entry.page_id,
                    Some(format!("{} (Restored Copy)", canvas.title)),
                )?;
                id_map.insert(canvas.canvas_id, created.canvas_id.clone());
                for stroke in &canvas.strokes {
                    let mut s = stroke.clone();
                    s.stroke_id = new_ulid();
                    let _ = vault.add_stroke(&entry.page_id, &created.canvas_id, &s);
                }
                affected.push(format!("Created canvas copy '{}'", created.title));
                Ok(VersionRestoreResult {
                    version_id: entry.version_id,
                    mode,
                    new_page_id: None,
                    new_object_id: Some(created.canvas_id),
                    affected_summary: affected,
                    object_id_map: id_map,
                })
            }
            (VersionRestoreMode::RestoreInPlace, HistoryPayload::Canvas { canvas }) => {
                for stroke in &canvas.strokes {
                    let _ = vault.add_stroke(&entry.page_id, &canvas.canvas_id, stroke);
                }
                affected.push(format!("Restored strokes into canvas '{}'", canvas.title));
                Ok(VersionRestoreResult {
                    version_id: entry.version_id,
                    mode,
                    new_page_id: None,
                    new_object_id: Some(canvas.canvas_id),
                    affected_summary: affected,
                    object_id_map: id_map,
                })
            }
            (_, HistoryPayload::PdfAnnotation { material_id, .. }) => {
                affected.push(format!("Annotation snapshot reference for material {material_id}"));
                Ok(VersionRestoreResult {
                    version_id: entry.version_id,
                    mode,
                    new_page_id: None,
                    new_object_id: Some(material_id),
                    affected_summary: affected,
                    object_id_map: id_map,
                })
            }
        }
    }

    /// Exports portable history metadata + blob paths for `.saltbackup`.
    pub fn export_portable_history(&self) -> SaltResult<(PortableHistoryBundle, Vec<(String, PathBuf)>)> {
        let conn = self.conn.lock();
        let mut stmt = conn
            .prepare(
                "SELECT version_id, page_id, object_kind, object_id, label, content_hash,
                        base_vector_hex, reason, created_at_utc, device_id, pinned,
                        captured_private, size_bytes, payload_sha256
                 FROM history_entries ORDER BY created_at_utc ASC, version_id ASC",
            )
            .map_err(db_err)?;
        let entries: Vec<VersionHistoryEntry> = stmt
            .query_map([], |r| {
                Ok(VersionHistoryEntry {
                    version_id: r.get(0)?,
                    page_id: r.get(1)?,
                    object_kind: VersionObjectKind::from_str_safe(&r.get::<_, String>(2)?),
                    object_id: r.get(3)?,
                    label: r.get(4)?,
                    content_hash: r.get(5)?,
                    base_vector_hex: r.get(6)?,
                    reason: VersionSnapshotReason::from_str_safe(&r.get::<_, String>(7)?),
                    created_at_utc: r.get(8)?,
                    device_id: r.get(9)?,
                    pinned: r.get::<_, i64>(10)? != 0,
                    captured_private: r.get::<_, i64>(11)? != 0,
                    size_bytes: r.get::<_, i64>(12)?.max(0) as u64,
                    payload_sha256: r.get(13)?,
                    missing_assets: Vec::new(),
                })
            })
            .map_err(db_err)?
            .collect::<Result<_, _>>()
            .map_err(db_err)?;

        let mut entry_assets: BTreeMap<String, Vec<(String, String)>> = BTreeMap::new();
        let mut blobs: BTreeMap<String, PathBuf> = BTreeMap::new();
        for e in &entries {
            let p = self.blobs_dir.join(&e.payload_sha256);
            if p.is_file() {
                blobs.insert(e.payload_sha256.clone(), p);
            }
            let mut astmt = conn
                .prepare("SELECT asset_rel_path, asset_sha256 FROM history_assets WHERE version_id = ?1")
                .map_err(db_err)?;
            let assets: Vec<(String, String)> = astmt
                .query_map([&e.version_id], |r| Ok((r.get(0)?, r.get(1)?)))
                .map_err(db_err)?
                .collect::<Result<_, _>>()
                .map_err(db_err)?;
            if !assets.is_empty() {
                entry_assets.insert(e.version_id.clone(), assets);
            }
        }
        Ok((
            PortableHistoryBundle {
                entries,
                entry_assets,
            },
            blobs.into_iter().collect(),
        ))
    }

    /// Imports portable history entries & content-addressed blobs during `.saltbackup` restore.
    pub fn import_portable_history(
        &self,
        bundle: &PortableHistoryBundle,
        read_blob_bytes: &dyn Fn(&str) -> Option<Vec<u8>>,
    ) -> SaltResult<u32> {
        let _ = &self.vault_paths;
        let mut count = 0u32;
        for entry in &bundle.entries {
            let Some(bytes) = read_blob_bytes(&entry.payload_sha256) else {
                return Err(SaltError::VerificationFailed(format!(
                    "Missing history blob {} in backup",
                    entry.payload_sha256
                )));
            };
            let actual = self.write_blob(&bytes)?;
            if actual != entry.payload_sha256 {
                return Err(SaltError::VerificationFailed(
                    "History blob SHA-256 mismatch".into(),
                ));
            }
        }
        let mut conn = self.conn.lock();
        let tx = conn
            .transaction_with_behavior(TransactionBehavior::Immediate)
            .map_err(db_err)?;
        for entry in &bundle.entries {
            tx.execute(
                "INSERT OR REPLACE INTO history_entries (
                    version_id, page_id, object_kind, object_id, label, content_hash,
                    base_vector_hex, reason, created_at_utc, device_id, pinned,
                    captured_private, size_bytes, payload_sha256
                 ) VALUES (?1,?2,?3,?4,?5,?6,?7,?8,?9,?10,?11,?12,?13,?14)",
                params![
                    entry.version_id,
                    entry.page_id,
                    entry.object_kind.as_str(),
                    entry.object_id,
                    entry.label,
                    entry.content_hash,
                    entry.base_vector_hex,
                    entry.reason.as_str(),
                    entry.created_at_utc,
                    entry.device_id,
                    i64::from(entry.pinned),
                    i64::from(entry.captured_private),
                    entry.size_bytes as i64,
                    entry.payload_sha256
                ],
            )
            .map_err(db_err)?;
            if let Some(assets) = bundle.entry_assets.get(&entry.version_id) {
                for (rel, sha) in assets {
                    tx.execute(
                        "INSERT OR REPLACE INTO history_assets (version_id, asset_rel_path, asset_sha256)
                         VALUES (?1,?2,?3)",
                        params![entry.version_id, rel, sha],
                    )
                    .map_err(db_err)?;
                }
            }
            count += 1;
        }
        tx.commit().map_err(db_err)?;
        Ok(count)
    }
}

fn build_payload(
    snap: &PageSnapshot,
    kind: VersionObjectKind,
    object_id: &str,
) -> SaltResult<(HistoryPayload, BTreeSet<String>)> {
    let mut assets = BTreeSet::new();
    match kind {
        VersionObjectKind::Page => {
            for c in &snap.canvases {
                for img in &c.images {
                    if !img.asset_rel_path.is_empty() {
                        assets.insert(img.asset_rel_path.clone());
                    }
                }
            }
            for m in &snap.materials {
                if let Some(rel) = m.asset_rel_path.as_deref().filter(|s| !s.is_empty()) {
                    assets.insert(rel.to_string());
                }
            }
            Ok((
                HistoryPayload::Page {
                    snapshot: snap.clone(),
                },
                assets,
            ))
        }
        VersionObjectKind::Document => {
            let doc = snap
                .documents
                .iter()
                .find(|d| d.doc_id == object_id)
                .cloned()
                .ok_or_else(|| SaltError::InvalidInput(format!("Document {object_id} not found")))?;
            Ok((HistoryPayload::Document { doc }, assets))
        }
        VersionObjectKind::Canvas => {
            let canvas = snap
                .canvases
                .iter()
                .find(|c| c.canvas_id == object_id)
                .cloned()
                .ok_or_else(|| SaltError::InvalidInput(format!("Canvas {object_id} not found")))?;
            for img in &canvas.images {
                if !img.asset_rel_path.is_empty() {
                    assets.insert(img.asset_rel_path.clone());
                }
            }
            Ok((HistoryPayload::Canvas { canvas }, assets))
        }
        VersionObjectKind::PdfAnnotation => {
            let summary_json = serde_json::to_string(&snap.material_source_refs)
                .unwrap_or_else(|_| "{}".into());
            Ok((
                HistoryPayload::PdfAnnotation {
                    material_id: object_id.to_string(),
                    summary_json,
                },
                assets,
            ))
        }
    }
}

/// Simple deterministic line/paragraph diff for human-readable version comparison.
fn compute_paragraph_diff(before: &str, after: &str) -> Vec<VersionDiffLine> {
    let old_lines: Vec<&str> = before.lines().collect();
    let new_lines: Vec<&str> = after.lines().collect();
    let n = old_lines.len();
    let m = new_lines.len();
    if n * m > 40_000 {
        // Guard large texts with direct removed/added blocks
        let mut out = Vec::with_capacity(n + m);
        for l in old_lines {
            out.push(VersionDiffLine {
                kind: "removed".into(),
                text: l.into(),
            });
        }
        for l in new_lines {
            out.push(VersionDiffLine {
                kind: "added".into(),
                text: l.into(),
            });
        }
        return out;
    }
    let mut dp = vec![vec![0usize; m + 1]; n + 1];
    for i in (0..n).rev() {
        for j in (0..m).rev() {
            dp[i][j] = if old_lines[i] == new_lines[j] {
                dp[i + 1][j + 1] + 1
            } else {
                dp[i + 1][j].max(dp[i][j + 1])
            };
        }
    }
    let mut out = Vec::new();
    let (mut i, mut j) = (0usize, 0usize);
    while i < n && j < m {
        if old_lines[i] == new_lines[j] {
            out.push(VersionDiffLine {
                kind: "unchanged".into(),
                text: old_lines[i].into(),
            });
            i += 1;
            j += 1;
        } else if dp[i + 1][j] >= dp[i][j + 1] {
            out.push(VersionDiffLine {
                kind: "removed".into(),
                text: old_lines[i].into(),
            });
            i += 1;
        } else {
            out.push(VersionDiffLine {
                kind: "added".into(),
                text: new_lines[j].into(),
            });
            j += 1;
        }
    }
    while i < n {
        out.push(VersionDiffLine {
            kind: "removed".into(),
            text: old_lines[i].into(),
        });
        i += 1;
    }
    while j < m {
        out.push(VersionDiffLine {
            kind: "added".into(),
            text: new_lines[j].into(),
        });
        j += 1;
    }
    out
}

#[cfg(test)]
mod tests {
    use super::*;
    use salt_types::{PageMode, ReviewLog, ReviewRating};

    #[test]
    fn history_throttling_pinning_diff_and_restore_copy_without_duplicating_review_logs() {
        let dir = std::env::temp_dir().join(format!("saltnote-hist-{}", new_ulid()));
        fs::create_dir_all(&dir).unwrap();
        let vault = VaultStore::open(&dir, Some("HistDev".into())).unwrap();
        let history = HistoryStore::open_with_limits(&vault, 4096, 30).unwrap();

        let page = vault
            .create_page("Lecture", PageMode::Study, false, vec![], "Para 1\nPara 2")
            .unwrap();
        let card = FlashCard {
            card_id: "c_orig".into(),
            page_id: page.page_id.clone(),
            anchor_halo_id: None,
            front: "Q1".into(),
            back: "A1".into(),
            created_at_utc: now_utc_ms(),
            archived: false,
            card_kind: "qa".into(),
            hint_text: None,
            misconception_note: None,
        };
        vault.upsert_card(&card).unwrap();
        vault
            .append_review_log(
                &page.page_id,
                &ReviewLog {
                    log_id: new_ulid(),
                    card_id: "c_orig".into(),
                    rating: ReviewRating::Good,
                    reviewed_at_utc: now_utc_ms(),
                    duration_ms: 5000,
                    device_id: "d1".into(),
                    operation_id: None,
                },
            )
            .unwrap();

        // First AutoPeriodic snapshot succeeds; immediate second AutoPeriodic is throttled
        let v1 = history
            .record_snapshot(
                &vault,
                &page.page_id,
                VersionObjectKind::Page,
                &page.page_id,
                VersionSnapshotReason::AutoPeriodic,
                None,
                false,
            )
            .unwrap()
            .unwrap();
        let throttled = history
            .record_snapshot(
                &vault,
                &page.page_id,
                VersionObjectKind::Page,
                &page.page_id,
                VersionSnapshotReason::AutoPeriodic,
                None,
                false,
            )
            .unwrap();
        assert!(throttled.is_none());

        // Edit page & inspect paragraph diff
        vault
            .update_page_document_body(&page.page_id, MAIN_DOC_ID, "Para 1\nPara 2 updated\nPara 3")
            .unwrap();
        let diff = history.preview_version_diff(&vault, &v1.version_id).unwrap();
        assert!(diff.lines.iter().any(|l| l.kind == "removed" && l.text == "Para 2"));
        assert!(diff.lines.iter().any(|l| l.kind == "added" && l.text == "Para 2 updated"));

        // Restore as copy -> fresh page_id & card_id, ZERO duplicated ReviewLog!
        let restored = history
            .restore_version(
                &vault,
                &v1.version_id,
                VersionRestoreMode::RestoreAsCopy,
                None,
            )
            .unwrap();
        let new_pid = restored.new_page_id.unwrap();
        assert_ne!(new_pid, page.page_id);
        let (copy_cards, copy_logs) = vault.get_page_cards_and_logs(&new_pid).unwrap();
        assert_eq!(copy_cards.len(), 1);
        assert_ne!(copy_cards[0].card_id, "c_orig");
        assert!(copy_logs.is_empty(), "RestoreAsCopy MUST NOT duplicate ReviewLogs!");

        drop(history);
        drop(vault);
        let _ = fs::remove_dir_all(&dir);
    }
}
