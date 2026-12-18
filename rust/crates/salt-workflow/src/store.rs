use crate::pdf::{MeasuredPage, EXTRACTOR_VERSION};
use crate::reader::ReaderFiles;
use crate::{
    builtin_templates, validate_workflow, CacheCleanup, GenerationOverride, RunStatus,
    WorkflowDefinition, WorkflowReviewUpdate, WorkflowRun,
};
use parking_lot::Mutex;
use rusqlite::{params, Connection, OptionalExtension, Row, Transaction, TransactionBehavior};
use salt_crdt::VaultStore;
use salt_types::{now_utc_ms, PdfPageText, ReaderPrefs, SaltError, SaltResult, WorkflowCommitReceipt};
use serde::{de::DeserializeOwned, Serialize};
use std::{
    collections::HashSet,
    fs,
    path::{Path, PathBuf},
    time::Duration,
};

pub const DEFAULT_CACHE_BYTES: u64 = 64 * 1024 * 1024;

pub struct WorkflowStore {
    pub(crate) conn: Mutex<Connection>,
    vault_paths: salt_crdt::VaultPaths,
    snapshot_dir: PathBuf,
    pub(crate) reader_files: ReaderFiles,
    pub(crate) commit_lock: Mutex<()>,
}

pub(crate) const RUN_COLUMNS: &str = "run_id, material_id, page_id, source_hash, source_is_private,
    template_id, template_revision, definition_snapshot_json, input_fingerprint, status,
    current_step, step_states_json, draft_revision, draft_bundle_json, extracted_pages_json,
    warning_pages_json, commit_receipt_json, error_code, error_message, snapshot_file_path,
    created_at_utc, updated_at_utc, input_json";

impl WorkflowStore {
    pub fn open(vault: &VaultStore) -> SaltResult<Self> {
        let _maintenance = vault.maintenance_read()?;
        let local = vault.paths().local_dir();
        let snapshot_dir = local.join("workflow_snapshots");
        fs::create_dir_all(&snapshot_dir).map_err(io_error)?;
        let mut conn = Connection::open(local.join("workflow.sqlite")).map_err(db_error)?;
        conn.busy_timeout(Duration::from_secs(5))
            .map_err(db_error)?;
        conn.execute_batch("PRAGMA journal_mode = WAL; PRAGMA foreign_keys = ON;").map_err(db_error)?;
        let tx = conn.transaction_with_behavior(TransactionBehavior::Immediate).map_err(db_error)?;
        tx.execute_batch("CREATE TABLE IF NOT EXISTS schema_meta (version INTEGER NOT NULL);").map_err(db_error)?;
        let version: Option<u32> = tx.query_row("SELECT version FROM schema_meta", [], |r| r.get(0)).optional().map_err(db_error)?;
        if version.is_some_and(|v| v > salt_types::WORKFLOW_DB_SCHEMA_VERSION) {
            return Err(SaltError::UnsupportedFormat("Future workflow schema".into()));
        }
        tx.execute_batch("
            CREATE TABLE IF NOT EXISTS pdf_page_cache (
                pdf_sha256 TEXT NOT NULL,
                extractor_version INTEGER NOT NULL,
                page_index INTEGER NOT NULL,
                paragraphs_json TEXT NOT NULL,
                status TEXT NOT NULL,
                byte_size INTEGER NOT NULL,
                decompressed_bytes INTEGER NOT NULL,
                text_bytes INTEGER NOT NULL,
                last_accessed_utc INTEGER NOT NULL,
                PRIMARY KEY (pdf_sha256, extractor_version, page_index)
            );
            CREATE TABLE IF NOT EXISTS pdf_cache_materials (
                material_id TEXT NOT NULL,
                pdf_sha256 TEXT NOT NULL,
                PRIMARY KEY (material_id, pdf_sha256)
            );
            CREATE TABLE IF NOT EXISTS reader_prefs (
                material_id TEXT NOT NULL,
                source_hash TEXT NOT NULL,
                prefs_json TEXT NOT NULL,
                PRIMARY KEY (material_id, source_hash)
            );
            CREATE TABLE IF NOT EXISTS workflow_templates (
                template_id TEXT PRIMARY KEY,
                definition_json TEXT NOT NULL
            );
            CREATE TABLE IF NOT EXISTS workflow_runs (
                run_id TEXT PRIMARY KEY,
                material_id TEXT NOT NULL,
                page_id TEXT NOT NULL,
                source_hash TEXT NOT NULL,
                source_is_private INTEGER NOT NULL,
                template_id TEXT NOT NULL,
                template_revision INTEGER NOT NULL,
                definition_snapshot_json TEXT NOT NULL,
                input_fingerprint TEXT NOT NULL,
                status TEXT NOT NULL,
                current_step TEXT NOT NULL,
                step_states_json TEXT NOT NULL,
                draft_revision INTEGER NOT NULL,
                draft_bundle_json TEXT,
                extracted_pages_json TEXT NOT NULL,
                warning_pages_json TEXT,
                commit_receipt_json TEXT,
                error_code TEXT,
                error_message TEXT,
                snapshot_file_path TEXT,
                created_at_utc INTEGER NOT NULL,
                updated_at_utc INTEGER NOT NULL,
                input_json TEXT NOT NULL
            );
            CREATE INDEX IF NOT EXISTS workflow_runs_material ON workflow_runs(material_id, created_at_utc);
        ").map_err(db_error)?;
        tx.execute_batch(crate::recall::RECALL_SCHEMA_SQL).map_err(db_error)?;
        tx.execute_batch(crate::exam::EXAM_SCHEMA_SQL).map_err(db_error)?;
        tx.execute("DELETE FROM schema_meta", []).map_err(db_error)?;
        tx.execute("INSERT INTO schema_meta VALUES (?1)", [salt_types::WORKFLOW_DB_SCHEMA_VERSION]).map_err(db_error)?;
        // A restored vault can be activated by renaming its directory.
        let ids: Vec<String> = {
            let mut stmt = tx.prepare("SELECT run_id FROM workflow_runs WHERE snapshot_file_path IS NOT NULL").map_err(db_error)?;
            let ids = stmt.query_map([], |r| r.get(0)).map_err(db_error)?.collect::<Result<_, _>>().map_err(db_error)?;
            ids
        };
        for id in ids {
            salt_types::validate_study_id(&id)?;
            let path = snapshot_dir.join(format!("{id}.pdf"));
            tx.execute("UPDATE workflow_runs SET snapshot_file_path=?1 WHERE run_id=?2", params![path.to_string_lossy(), id]).map_err(db_error)?;
        }
        tx.commit().map_err(db_error)?;
        let store = Self {
            conn: Mutex::new(conn),
            vault_paths: vault.paths().clone(),
            snapshot_dir,
            reader_files: ReaderFiles::open(&local)?,
            commit_lock: Mutex::new(()),
        };
        store.recover(vault)?;
        store.recover_recalls(vault)?;
        store.recover_exams(vault)?;
        store.cleanup_material_cache(None, None)?;
        Ok(store)
    }

    fn recover(&self, vault: &VaultStore) -> SaltResult<()> {
        self.transaction(|tx| {
            let mut stmt = tx.prepare("SELECT run_id FROM workflow_runs WHERE status IN ('extracting','generating','committing')")
                .map_err(db_error)?;
            let ids = stmt.query_map([], |row| row.get::<_, String>(0)).map_err(db_error)?
                .collect::<Result<Vec<_>, _>>().map_err(db_error)?;
            for id in ids {
                let mut run = read_run(tx, &id)?;
                if run.status == RunStatus::Committing {
                    if let Some(receipt) = vault.find_workflow_commit_receipt(&id) {
                        run.record_commit(receipt);
                    } else {
                        run.transition(RunStatus::ReadyForReview, "review", "ready_for_review");
                    }
                } else {
                    let step = run.current_step.clone();
                    run.transition(RunStatus::Interrupted, &step, "interrupted");
                }
                run.updated_at_utc = now_utc_ms();
                write_run(tx, &run)?;
            }
            Ok(())
        })
    }

    pub(crate) fn recall_tx<T>(
        &self,
        operation: impl FnOnce(&Transaction<'_>) -> SaltResult<T>,
    ) -> SaltResult<T> {
        self.transaction(operation)
    }

    pub(crate) fn transaction<T>(
        &self,
        operation: impl FnOnce(&Transaction<'_>) -> SaltResult<T>,
    ) -> SaltResult<T> {
        let _maintenance = salt_crdt::recovery::lock_maintenance_file(&self.vault_paths, false)?;
        let mut conn = self.conn.lock();
        let tx = conn
            .transaction_with_behavior(TransactionBehavior::Immediate)
            .map_err(db_error)?;
        let result = operation(&tx)?;
        tx.commit().map_err(db_error)?;
        Ok(result)
    }

    pub(crate) fn insert_run(&self, run: &WorkflowRun) -> SaltResult<()> {
        self.transaction(|tx| {
            tx.execute(
                "INSERT INTO workflow_runs (run_id, material_id, page_id, source_hash, source_is_private,
                 template_id, template_revision, definition_snapshot_json, input_fingerprint, status,
                 current_step, step_states_json, draft_revision, extracted_pages_json, snapshot_file_path,
                 created_at_utc, updated_at_utc, input_json)
                 VALUES (?1,?2,?3,?4,?5,?6,?7,?8,?9,?10,?11,?12,0,'[]',?13,?14,?14,?15)",
                params![run.run_id, run.material_id, run.page_id, run.source_hash, run.source_is_private,
                 run.template_id, run.template_revision, encode(&run.definition_snapshot)?, run.input_fingerprint,
                 run.status.as_str(), run.current_step, encode(&run.step_states)?, run.snapshot_file_path,
                 run.created_at_utc, encode(&run.input)?],
            ).map_err(db_error)?;
            Ok(())
        })
    }

    pub fn get_run(&self, id: &str) -> SaltResult<WorkflowRun> {
        read_run(&self.conn.lock(), id)
    }

    pub fn list_runs(&self, material_id: Option<&str>) -> SaltResult<Vec<WorkflowRun>> {
        let conn = self.conn.lock();
        // The listing is for choosing a run. Fetch its draft and paragraphs by ID.
        let columns = RUN_COLUMNS.replace("draft_bundle_json, extracted_pages_json", "NULL, '[]'");
        let mut stmt = conn
            .prepare(&format!(
                "SELECT {columns} FROM workflow_runs WHERE (?1 IS NULL OR material_id=?1)
             ORDER BY created_at_utc DESC, run_id DESC"
            ))
            .map_err(db_error)?;
        let rows = stmt
            .query_map([material_id], decode_run)
            .map_err(db_error)?;
        rows.collect::<Result<_, _>>().map_err(db_error)
    }

    pub(crate) fn mutate_run(
        &self,
        id: &str,
        edit: impl FnOnce(&mut WorkflowRun) -> SaltResult<()>,
    ) -> SaltResult<WorkflowRun> {
        self.transaction(|tx| {
            let mut run = read_run(tx, id)?;
            edit(&mut run)?;
            run.updated_at_utc = now_utc_ms();
            write_run(tx, &run)?;
            Ok(run)
        })
    }

    pub fn update_workflow_review(
        &self,
        id: &str,
        expected_revision: u32,
        update: WorkflowReviewUpdate,
    ) -> SaltResult<WorkflowRun> {
        self.mutate_run(id, |run| {
            run.check_review_revision(expected_revision)?;
            let parameters = &run.input.draft_params;
            let draft = run
                .draft_bundle
                .as_mut()
                .ok_or_else(|| SaltError::WorkflowConflict("This run has no draft".into()))?;
            update.apply(draft)?;
            draft.sanitize_material_links();
            draft.validate(parameters, &run.extracted_pages)?;
            run.increment_revision()?;
            Ok(())
        })
    }

    pub fn begin_commit(&self, id: &str, expected_revision: u32) -> SaltResult<WorkflowRun> {
        self.mutate_run(id, |run| {
            run.check_review_revision(expected_revision)?;
            run.transition(RunStatus::Committing, "commit", "committing");
            Ok(())
        })
    }

    pub fn finish_commit(&self, id: &str, receipt: WorkflowCommitReceipt) -> SaltResult<()> {
        self.mutate_run(id, |run| {
            if !matches!(run.status, RunStatus::Committing | RunStatus::Committed) {
                return Err(SaltError::WorkflowConflict(
                    "The workflow is not committing".into(),
                ));
            }
            run.record_commit(receipt);
            Ok(())
        })?;
        self.remove_run_snapshot(id)?;
        Ok(())
    }

    pub(crate) fn prepare_generation(
        &self,
        id: &str,
        confirmed: Option<Vec<u32>>,
        overrides: GenerationOverride,
    ) -> SaltResult<WorkflowRun> {
        self.mutate_run(id, |run| run.prepare_generation(confirmed, overrides))
    }

    pub fn discard_run(&self, id: &str) -> SaltResult<()> {
        self.transaction(|tx| {
            let run = read_run(tx, id)?;
            if matches!(
                run.status,
                RunStatus::Extracting | RunStatus::Generating | RunStatus::Committing
            ) {
                return Err(SaltError::WorkflowConflict(
                    "Wait for the active workflow operation to finish".into(),
                ));
            }
            self.remove_run_snapshot(id)?;
            tx.execute("DELETE FROM workflow_runs WHERE run_id=?1", [id])
                .map_err(db_error)?;
            Ok(())
        })
    }

    pub(crate) fn snapshot_path(&self, id: &str) -> PathBuf {
        self.snapshot_dir.join(format!("{id}.pdf"))
    }

    fn remove_run_snapshot(&self, id: &str) -> SaltResult<bool> {
        let path = self.snapshot_path(id);
        remove_file(&path.with_extension("pdf.tmp"))?;
        remove_file(&path)
    }

    pub(crate) fn active_snapshot(
        &self,
        material_id: &str,
        hash: Option<&str>,
    ) -> SaltResult<Option<(PathBuf, String)>> {
        let conn = self.conn.lock();
        let mut stmt = conn
            .prepare(
                "SELECT run_id, source_hash FROM workflow_runs
            WHERE material_id=?1 AND (?2 IS NULL OR source_hash=?2) AND source_hash<>''
            AND snapshot_file_path IS NOT NULL AND status<>'committed'
            ORDER BY created_at_utc DESC, run_id DESC",
            )
            .map_err(db_error)?;
        let rows = stmt
            .query_map(params![material_id, hash], |row| {
                Ok((row.get::<_, String>(0)?, row.get::<_, String>(1)?))
            })
            .map_err(db_error)?;
        for row in rows {
            let (id, hash) = row.map_err(db_error)?;
            let path = self.snapshot_path(&id);
            if path.is_file() {
                return Ok(Some((path, hash)));
            }
        }
        Ok(None)
    }

    pub(crate) fn snapshot_source_hash(
        &self,
        material_id: &str,
        path: &Path,
    ) -> SaltResult<Option<String>> {
        self.conn.lock().query_row(
            "SELECT source_hash FROM workflow_runs WHERE material_id=?1 AND snapshot_file_path=?2
            AND status<>'committed' AND source_hash<>''",
            params![material_id, path.to_str()],
            |row| row.get(0),
        ).optional().map_err(db_error)
    }

    pub(crate) fn active_asset_source_hash(&self, material_id: &str) -> SaltResult<Option<String>> {
        self.conn.lock().query_row(
            "SELECT source_hash FROM workflow_runs WHERE material_id=?1 AND snapshot_file_path IS NULL
             AND source_hash<>'' AND status IN ('generating','awaiting_partial_confirmation','ready_for_review','committing')
             ORDER BY created_at_utc DESC, run_id DESC LIMIT 1",
            [material_id],
            |row| row.get(0),
        ).optional().map_err(db_error)
    }

    pub fn list_templates(&self) -> SaltResult<Vec<WorkflowDefinition>> {
        let conn = self.conn.lock();
        let mut stmt = conn
            .prepare("SELECT definition_json FROM workflow_templates ORDER BY template_id")
            .map_err(db_error)?;
        let mut templates = builtin_templates();
        let rows = stmt.query_map([], |row| decode(row, 0)).map_err(db_error)?;
        for row in rows {
            templates.push(row.map_err(db_error)?);
        }
        Ok(templates)
    }

    pub fn get_template(&self, id: &str) -> SaltResult<WorkflowDefinition> {
        if let Some(template) = builtin_templates()
            .into_iter()
            .find(|template| template.template_id == id)
        {
            return Ok(template);
        }
        self.conn
            .lock()
            .query_row(
                "SELECT definition_json FROM workflow_templates WHERE template_id=?1",
                [id],
                |row| decode(row, 0),
            )
            .optional()
            .map_err(db_error)?
            .ok_or_else(|| SaltError::InvalidInput(format!("Workflow template {id} not found")))
    }

    pub fn save_template(
        &self,
        mut definition: WorkflowDefinition,
    ) -> SaltResult<WorkflowDefinition> {
        if definition.is_builtin || definition.template_id.starts_with("builtin.") {
            definition.is_builtin = false;
            definition.template_id = salt_types::new_ulid();
            definition.revision = 1;
        }
        validate_workflow(&definition)?;
        self.transaction(|tx| {
            let stored: Option<WorkflowDefinition> = tx.query_row(
                "SELECT definition_json FROM workflow_templates WHERE template_id=?1", [&definition.template_id], |row| decode(row, 0)
            ).optional().map_err(db_error)?;
            definition.revision = match stored {
                Some(stored) if stored.revision != definition.revision => {
                    return Err(SaltError::WorkflowConflict("This template has changed. Reload it before saving.".into()));
                }
                Some(stored) => stored.revision.checked_add(1)
                    .ok_or_else(|| SaltError::WorkflowConflict("Template revision limit reached".into()))?,
                None => 1,
            };
            tx.execute("INSERT INTO workflow_templates VALUES (?1,?2)
                        ON CONFLICT(template_id) DO UPDATE SET definition_json=excluded.definition_json",
                params![definition.template_id, encode(&definition)?]).map_err(db_error)?;
            Ok(definition)
        })
    }

    pub fn delete_template(&self, id: &str) -> SaltResult<()> {
        let _maintenance = salt_crdt::recovery::lock_maintenance_file(&self.vault_paths, false)?;
        if id.starts_with("builtin.") {
            return Err(SaltError::InvalidInput(
                "Built-in templates cannot be deleted".into(),
            ));
        }
        self.conn
            .lock()
            .execute("DELETE FROM workflow_templates WHERE template_id=?1", [id])
            .map_err(db_error)?;
        Ok(())
    }

    pub fn reader_prefs_for_source(
        &self,
        material_id: &str,
        source_hash: &str,
    ) -> SaltResult<Option<ReaderPrefs>> {
        self.conn
            .lock()
            .query_row(
                "SELECT prefs_json FROM reader_prefs WHERE material_id=?1 AND source_hash=?2",
                params![material_id, source_hash],
                |row| decode(row, 0),
            )
            .optional()
            .map_err(db_error)
    }

    pub(crate) fn save_reader_prefs_for_source(
        &self,
        material_id: &str,
        source_hash: &str,
        prefs: &ReaderPrefs,
    ) -> SaltResult<()> {
        let _maintenance = salt_crdt::recovery::lock_maintenance_file(&self.vault_paths, false)?;
        self.conn
            .lock()
            .execute(
                "INSERT INTO reader_prefs VALUES (?1,?2,?3)
             ON CONFLICT(material_id,source_hash) DO UPDATE SET prefs_json=excluded.prefs_json",
                params![material_id, source_hash, encode(prefs)?],
            )
            .map_err(db_error)?;
        Ok(())
    }

    pub(crate) fn cached_page(
        &self,
        material: &str,
        hash: &str,
        index: u32,
    ) -> SaltResult<Option<MeasuredPage>> {
        self.transaction(|tx| {
            let page = tx
                .query_row(
                    "SELECT paragraphs_json, status, decompressed_bytes, text_bytes
                FROM pdf_page_cache WHERE pdf_sha256=?1 AND extractor_version=?2 AND page_index=?3",
                    params![hash, EXTRACTOR_VERSION, index],
                    |row| {
                        Ok(MeasuredPage {
                            page: PdfPageText {
                                page_index: index,
                                paragraphs: decode(row, 0)?,
                                status: decode_tag(row, 1)?,
                            },
                            decompressed_bytes: row.get(2)?,
                            text_bytes: row.get(3)?,
                        })
                    },
                )
                .optional()
                .map_err(db_error)?;
            if page.is_some() {
                tx.execute(
                    "UPDATE pdf_page_cache SET last_accessed_utc=?4 WHERE
                    pdf_sha256=?1 AND extractor_version=?2 AND page_index=?3",
                    params![hash, EXTRACTOR_VERSION, index, now_utc_ms()],
                )
                .map_err(db_error)?;
                associate_material(tx, material, hash)?;
            }
            Ok(page)
        })
    }

    pub(crate) fn cache_page(
        &self,
        material: &str,
        hash: &str,
        measured: &MeasuredPage,
    ) -> SaltResult<()> {
        let json = encode(&measured.page.paragraphs)?;
        self.transaction(|tx| {
            tx.execute(
                "INSERT OR REPLACE INTO pdf_page_cache VALUES (?1,?2,?3,?4,?5,?6,?7,?8,?9)",
                params![
                    hash,
                    EXTRACTOR_VERSION,
                    measured.page.page_index,
                    json,
                    tag(&measured.page.status)?,
                    json.len(),
                    measured.decompressed_bytes,
                    measured.text_bytes,
                    now_utc_ms()
                ],
            )
            .map_err(db_error)?;
            associate_material(tx, material, hash)?;
            Ok(())
        })
    }

    pub(crate) fn trim_page_cache(
        &self,
        material_id: Option<&str>,
        max_cache_bytes: Option<u64>,
    ) -> SaltResult<(u64, u64)> {
        self.transaction(|tx| {
            let mut removed = 0;
            if let Some(id) = material_id {
                removed += tx.execute("DELETE FROM pdf_page_cache WHERE pdf_sha256 IN (
                    SELECT pdf_sha256 FROM pdf_cache_materials WHERE material_id=?1)", [id]).map_err(db_error)?;
            }
            let mut bytes: u64 = tx.query_row("SELECT COALESCE(SUM(byte_size),0) FROM pdf_page_cache", [], |row| row.get(0)).map_err(db_error)?;
            let limit = max_cache_bytes.unwrap_or(DEFAULT_CACHE_BYTES);
            if bytes > limit {
                let mut stmt = tx.prepare("SELECT rowid,byte_size FROM pdf_page_cache ORDER BY last_accessed_utc, rowid").map_err(db_error)?;
                let rows = stmt.query_map([], |row| Ok((row.get::<_, i64>(0)?, row.get::<_, u64>(1)?))).map_err(db_error)?;
                let mut evict = Vec::new();
                for row in rows {
                    let (rowid, size) = row.map_err(db_error)?;
                    evict.push(rowid);
                    bytes -= size;
                    if bytes <= limit { break; }
                }
                for rowid in evict {
                    removed += tx.execute("DELETE FROM pdf_page_cache WHERE rowid=?1", [rowid]).map_err(db_error)?;
                }
            }
            tx.execute("DELETE FROM pdf_cache_materials WHERE NOT EXISTS (
                SELECT 1 FROM pdf_page_cache WHERE pdf_page_cache.pdf_sha256=pdf_cache_materials.pdf_sha256)", []).map_err(db_error)?;
            Ok((removed as u64, bytes))
        })
    }

    pub fn cleanup_material_cache(
        &self,
        material_id: Option<&str>,
        max_cache_bytes: Option<u64>,
    ) -> SaltResult<CacheCleanup> {
        let _maintenance = salt_crdt::recovery::lock_maintenance_file(&self.vault_paths, false)?;
        let (removed_pages, remaining_bytes) = self.trim_page_cache(material_id, max_cache_bytes)?;

        // Serialize the live-set check with run insertion so GC cannot remove a
        // snapshot whose creator has just registered its run.
        let conn = self.conn.lock();
        let mut stmt = conn.prepare("SELECT run_id FROM workflow_runs WHERE snapshot_file_path IS NOT NULL AND status<>'committed'").map_err(db_error)?;
        let live: HashSet<String> = stmt
            .query_map([], |row| row.get(0))
            .map_err(db_error)?
            .collect::<Result<_, _>>()
            .map_err(db_error)?;
        let mut removed_snapshots = 0;
        for entry in fs::read_dir(&self.snapshot_dir).map_err(io_error)? {
            let path = entry.map_err(io_error)?.path();
            let Some(name) = path.file_name().and_then(|name| name.to_str()) else {
                continue;
            };
            if let Some(run_id) = name
                .strip_suffix(".pdf")
                .or_else(|| name.strip_suffix(".pdf.tmp"))
            {
                if !live.contains(run_id) && remove_file(&path)? {
                    removed_snapshots += 1;
                }
            }
        }
        Ok(CacheCleanup {
            removed_pages,
            remaining_bytes,
            removed_snapshots,
        })
    }
}

fn associate_material(tx: &Transaction<'_>, material: &str, hash: &str) -> SaltResult<()> {
    tx.execute(
        "INSERT OR IGNORE INTO pdf_cache_materials VALUES (?1,?2)",
        params![material, hash],
    )
    .map_err(db_error)?;
    Ok(())
}

pub(crate) fn read_run(conn: &Connection, id: &str) -> SaltResult<WorkflowRun> {
    conn.query_row(
        &format!("SELECT {RUN_COLUMNS} FROM workflow_runs WHERE run_id=?1"),
        [id],
        decode_run,
    )
    .optional()
    .map_err(db_error)?
    .ok_or_else(|| SaltError::InvalidInput(format!("Workflow run {id} not found")))
}

pub(crate) fn decode_run(row: &Row<'_>) -> rusqlite::Result<WorkflowRun> {
    Ok(WorkflowRun {
        run_id: row.get(0)?,
        material_id: row.get(1)?,
        page_id: row.get(2)?,
        source_hash: row.get(3)?,
        source_is_private: row.get(4)?,
        template_id: row.get(5)?,
        template_revision: row.get(6)?,
        definition_snapshot: decode(row, 7)?,
        input_fingerprint: row.get(8)?,
        status: decode_tag(row, 9)?,
        current_step: row.get(10)?,
        step_states: decode(row, 11)?,
        draft_revision: row.get(12)?,
        draft_bundle: decode_optional(row, 13)?,
        extracted_pages: decode(row, 14)?,
        warning_pages: decode_optional(row, 15)?,
        commit_receipt: decode_optional(row, 16)?,
        error_code: row.get(17)?,
        error_message: row.get(18)?,
        snapshot_file_path: row.get(19)?,
        created_at_utc: row.get(20)?,
        updated_at_utc: row.get(21)?,
        input: decode(row, 22)?,
    })
}

pub(crate) fn write_run(tx: &Transaction<'_>, run: &WorkflowRun) -> SaltResult<()> {
    tx.execute("UPDATE workflow_runs SET source_hash=?2, input_fingerprint=?3, status=?4,
        current_step=?5, step_states_json=?6, draft_revision=?7, draft_bundle_json=?8,
        extracted_pages_json=?9, warning_pages_json=?10, commit_receipt_json=?11,
        error_code=?12, error_message=?13, snapshot_file_path=?14, updated_at_utc=?15, input_json=?16,
        source_is_private=?17 WHERE run_id=?1",
        params![run.run_id, run.source_hash, run.input_fingerprint, run.status.as_str(),
            run.current_step, encode(&run.step_states)?, run.draft_revision,
            run.draft_bundle.as_ref().map(encode).transpose()?, encode(&run.extracted_pages)?,
            run.warning_pages.as_ref().map(encode).transpose()?,
            run.commit_receipt.as_ref().map(encode).transpose()?, run.error_code, run.error_message,
            run.snapshot_file_path, run.updated_at_utc, encode(&run.input)?, run.source_is_private],
    ).map_err(db_error)?;
    Ok(())
}

pub(crate) fn remove_file(path: &Path) -> SaltResult<bool> {
    #[cfg(windows)]
    if let Ok(metadata) = fs::symlink_metadata(path) {
        let mut permissions = metadata.permissions();
        if metadata.is_file() && permissions.readonly() {
            permissions.set_readonly(false);
            fs::set_permissions(path, permissions).map_err(io_error)?;
        }
    }
    match fs::remove_file(path) {
        Ok(()) => Ok(true),
        Err(error) if error.kind() == std::io::ErrorKind::NotFound => Ok(false),
        Err(error) => Err(io_error(error)),
    }
}

pub(crate) fn io_error(error: std::io::Error) -> SaltError {
    SaltError::Io(error.to_string())
}
pub(crate) fn db_error(error: rusqlite::Error) -> SaltError {
    SaltError::Database(error.to_string())
}
pub(crate) fn encode<T: Serialize>(value: &T) -> SaltResult<String> {
    serde_json::to_string(value).map_err(|error| SaltError::Database(error.to_string()))
}
fn tag<T: Serialize>(value: &T) -> SaltResult<String> {
    Ok(encode(value)?.trim_matches('"').to_owned())
}
fn conversion_error(index: usize, error: serde_json::Error) -> rusqlite::Error {
    rusqlite::Error::FromSqlConversionFailure(index, rusqlite::types::Type::Text, Box::new(error))
}
pub(crate) fn decode<T: DeserializeOwned>(row: &Row<'_>, index: usize) -> rusqlite::Result<T> {
    serde_json::from_str(row.get_ref(index)?.as_str()?)
        .map_err(|error| conversion_error(index, error))
}
fn decode_tag<T: DeserializeOwned>(row: &Row<'_>, index: usize) -> rusqlite::Result<T> {
    serde_json::from_value(serde_json::Value::String(row.get(index)?))
        .map_err(|error| conversion_error(index, error))
}
fn decode_optional<T: DeserializeOwned>(
    row: &Row<'_>,
    index: usize,
) -> rusqlite::Result<Option<T>> {
    row.get::<_, Option<String>>(index)?
        .map(|json| serde_json::from_str(&json).map_err(|error| conversion_error(index, error)))
        .transpose()
}
