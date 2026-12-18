//! Portable workflow records. SQLite tables and file paths are reconstructed locally.
use crate::{
    recall::read_attempt_row,
    store::{db_error, decode, decode_run, encode, write_run, RUN_COLUMNS},
    RunStatus, WorkflowRun, WorkflowStore,
};
use rusqlite::{params, TransactionBehavior};
use salt_crdt::VaultStore;
use salt_types::*;
use sha2::{Digest, Sha256};
use std::{
    collections::BTreeMap,
    fs,
    io::Read,
    path::{Path, PathBuf},
};

pub fn inspect_workflow_db_readonly(vault_root: &Path) -> SaltResult<(Option<u32>, u32, u32)> {
    salt_crdt::recovery::inspect_workflow_db_readonly(vault_root)
}

fn file_hash(path: &Path) -> SaltResult<String> {
    let mut file = fs::File::open(path).map_err(crate::store::io_error)?;
    let mut hash = Sha256::new();
    let mut buf = [0; 64 * 1024];
    loop {
        let n = file.read(&mut buf).map_err(crate::store::io_error)?;
        if n == 0 {
            break;
        }
        hash.update(&buf[..n]);
    }
    Ok(format!("{:x}", hash.finalize()))
}

impl WorkflowStore {
    pub fn export_portable_bundle(
        &self,
        _vault: &VaultStore,
    ) -> SaltResult<(PortableWorkflowBundle, Vec<(String, PathBuf)>)> {
        let mut conn = self.conn.lock();
        let tx = conn
            .transaction_with_behavior(TransactionBehavior::Deferred)
            .map_err(db_error)?;
        let mut bundle = PortableWorkflowBundle::default();
        let mut snapshots = BTreeMap::new();
        {
            let mut stmt = tx
                .prepare("SELECT definition_json FROM workflow_templates ORDER BY template_id")
                .map_err(db_error)?;
            bundle.templates = stmt
                .query_map([], |row| decode(row, 0))
                .map_err(db_error)?
                .collect::<Result<_, _>>()
                .map_err(db_error)?;
            let mut stmt = tx.prepare("SELECT material_id, source_hash, prefs_json FROM reader_prefs ORDER BY material_id, source_hash").map_err(db_error)?;
            bundle.reader_prefs = stmt
                .query_map([], |row| {
                    Ok(PortableReaderPrefs {
                        material_id: row.get(0)?,
                        source_hash: row.get(1)?,
                        prefs: decode(row, 2)?,
                    })
                })
                .map_err(db_error)?
                .collect::<Result<_, _>>()
                .map_err(db_error)?;
            let mut stmt = tx
                .prepare(&format!(
                    "SELECT {RUN_COLUMNS} FROM workflow_runs ORDER BY run_id"
                ))
                .map_err(db_error)?;
            for item in stmt.query_map([], decode_run).map_err(db_error)? {
                let mut run = item.map_err(db_error)?;
                validate_study_id(&run.run_id)?;
                let snapshot_sha256 =
                    if run.snapshot_file_path.is_some() && run.status != RunStatus::Committed {
                        let path = self.snapshot_path(&run.run_id);
                        let actual = file_hash(&path).ok();
                        // An extraction that has never captured a source has no required file.
                        // Once a source hash exists, retain it even if every copy is damaged.
                        let hash = if run.source_hash.is_empty() {
                            actual.clone()
                        } else {
                            Some(run.source_hash.clone())
                        };
                        if let Some(hash) = &hash {
                            if actual.as_ref() == Some(hash) || !snapshots.contains_key(hash) {
                                snapshots.insert(hash.clone(), path);
                            }
                        }
                        hash
                    } else {
                        None
                    };
                run.snapshot_file_path = None;
                run.input.source_binding = None;
                run.input.staged_source_path = None;
                run.error_message = None;
                bundle.workflow_runs.push(PortableWorkflowRun {
                    run_id: run.run_id.clone(),
                    snapshot_sha256,
                    run: serde_json::from_value(
                        serde_json::to_value(run)
                            .map_err(|e| SaltError::Database(e.to_string()))?,
                    )
                    .map_err(|e| SaltError::Database(e.to_string()))?,
                });
            }
            let mut stmt = tx
                .prepare("SELECT attempt_id FROM recall_attempts ORDER BY attempt_id")
                .map_err(db_error)?;
            let ids = stmt
                .query_map([], |r| r.get::<_, String>(0))
                .map_err(db_error)?
                .collect::<Result<Vec<_>, _>>()
                .map_err(db_error)?;
            for id in ids {
                let attempt = read_attempt_row(&tx, &id, false)?
                    .ok_or_else(|| SaltError::Database("Missing recall draft".into()))?;
                bundle.recall_attempts.push(attempt);
            }
            let mut stmt = tx.prepare("SELECT attempt_id, stroke_id, seq, stroke_data, erased FROM recall_strokes ORDER BY attempt_id, seq, stroke_id").map_err(db_error)?;
            for row in stmt
                .query_map([], |r| {
                    Ok((
                        r.get::<_, String>(0)?,
                        r.get::<_, String>(1)?,
                        r.get::<_, i64>(2)?,
                        r.get::<_, Vec<u8>>(3)?,
                        r.get::<_, bool>(4)?,
                    ))
                })
                .map_err(db_error)?
            {
                let (attempt_id, stroke_id, seq, bytes, erased) = row.map_err(db_error)?;
                let stroke = serde_json::from_slice(&bytes)
                    .map_err(|e| SaltError::Database(e.to_string()))?;
                bundle.recall_strokes.push(PortableRecallStroke {
                    attempt_id,
                    stroke_id,
                    seq,
                    stroke,
                    erased,
                });
            }
            // Export local exam papers, attempts, answers, strokes, grades, review drafts.
            let mut stmt = tx
                .prepare("SELECT paper_json FROM exam_papers ORDER BY paper_id, revision")
                .map_err(db_error)?;
            for row in stmt.query_map([], |r| r.get::<_, String>(0)).map_err(db_error)? {
                let raw = row.map_err(db_error)?;
                let val: serde_json::Value =
                    serde_json::from_str(&raw).map_err(|e| SaltError::Database(e.to_string()))?;
                bundle.exams.push(serde_json::json!({ "kind": "paper", "data": val }));
            }
            let mut stmt = tx
                .prepare(
                    "SELECT attempt_id, paper_id, paper_version, destination_page_id, goal_ids_json,
                            task_instance_id, forked_from, mode, phase, revision, started_at_utc,
                            deadline_utc, elapsed_ms, paused_at_utc, active_item_id, assisted,
                            answer_fingerprint, submitted_at_utc, updated_at_utc
                     FROM exam_attempts ORDER BY attempt_id",
                )
                .map_err(db_error)?;
            for row in stmt
                .query_map([], |r| {
                    Ok(serde_json::json!({
                        "kind": "attempt",
                        "attempt_id": r.get::<_, String>(0)?,
                        "paper_id": r.get::<_, String>(1)?,
                        "paper_version": r.get::<_, i64>(2)?,
                        "destination_page_id": r.get::<_, String>(3)?,
                        "goal_ids_json": r.get::<_, String>(4)?,
                        "task_instance_id": r.get::<_, Option<String>>(5)?,
                        "forked_from": r.get::<_, Option<String>>(6)?,
                        "mode": r.get::<_, String>(7)?,
                        "phase": r.get::<_, String>(8)?,
                        "revision": r.get::<_, i64>(9)?,
                        "started_at_utc": r.get::<_, i64>(10)?,
                        "deadline_utc": r.get::<_, Option<i64>>(11)?,
                        "elapsed_ms": r.get::<_, i64>(12)?,
                        "paused_at_utc": r.get::<_, Option<i64>>(13)?,
                        "active_item_id": r.get::<_, Option<String>>(14)?,
                        "assisted": r.get::<_, i64>(15)?,
                        "answer_fingerprint": r.get::<_, Option<String>>(16)?,
                        "submitted_at_utc": r.get::<_, Option<i64>>(17)?,
                        "updated_at_utc": r.get::<_, i64>(18)?,
                    }))
                })
                .map_err(db_error)?
            {
                bundle.exams.push(row.map_err(db_error)?);
            }
            let mut stmt = tx
                .prepare(
                    "SELECT attempt_id, item_id, selected_ids_json, text, flagged, revision, updated_at_utc
                     FROM exam_answers ORDER BY attempt_id, item_id",
                )
                .map_err(db_error)?;
            for row in stmt
                .query_map([], |r| {
                    Ok(serde_json::json!({
                        "kind": "answer",
                        "attempt_id": r.get::<_, String>(0)?,
                        "item_id": r.get::<_, String>(1)?,
                        "selected_ids_json": r.get::<_, String>(2)?,
                        "text": r.get::<_, String>(3)?,
                        "flagged": r.get::<_, i64>(4)?,
                        "revision": r.get::<_, i64>(5)?,
                        "updated_at_utc": r.get::<_, i64>(6)?,
                    }))
                })
                .map_err(db_error)?
            {
                bundle.exams.push(row.map_err(db_error)?);
            }
            let mut stmt = tx
                .prepare(
                    "SELECT attempt_id, item_id, stroke_id, stroke_json, created_at_utc
                     FROM exam_strokes ORDER BY attempt_id, item_id, created_at_utc, stroke_id",
                )
                .map_err(db_error)?;
            for row in stmt
                .query_map([], |r| {
                    Ok(serde_json::json!({
                        "kind": "stroke",
                        "attempt_id": r.get::<_, String>(0)?,
                        "item_id": r.get::<_, String>(1)?,
                        "stroke_id": r.get::<_, String>(2)?,
                        "stroke_json": r.get::<_, String>(3)?,
                        "created_at_utc": r.get::<_, i64>(4)?,
                    }))
                })
                .map_err(db_error)?
            {
                bundle.exams.push(row.map_err(db_error)?);
            }
            let mut stmt = tx
                .prepare("SELECT attempt_id, item_id, grade_json FROM exam_grades ORDER BY attempt_id, item_id")
                .map_err(db_error)?;
            for row in stmt
                .query_map([], |r| {
                    Ok(serde_json::json!({
                        "kind": "grade",
                        "attempt_id": r.get::<_, String>(0)?,
                        "item_id": r.get::<_, String>(1)?,
                        "grade_json": r.get::<_, String>(2)?,
                    }))
                })
                .map_err(db_error)?
            {
                bundle.exams.push(row.map_err(db_error)?);
            }
            let mut stmt = tx
                .prepare("SELECT attempt_id, draft_json, updated_at_utc FROM exam_review_drafts ORDER BY attempt_id")
                .map_err(db_error)?;
            for row in stmt
                .query_map([], |r| {
                    Ok(serde_json::json!({
                        "kind": "review_draft",
                        "attempt_id": r.get::<_, String>(0)?,
                        "draft_json": r.get::<_, String>(1)?,
                        "updated_at_utc": r.get::<_, i64>(2)?,
                    }))
                })
                .map_err(db_error)?
            {
                bundle.exams.push(row.map_err(db_error)?);
            }
        }
        tx.commit().map_err(db_error)?;
        Ok((bundle, snapshots.into_iter().collect()))
    }

    pub fn import_portable_bundle(
        &self,
        vault: &VaultStore,
        bundle: &PortableWorkflowBundle,
        restore_snapshot: &dyn Fn(&str) -> Option<Vec<u8>>,
    ) -> SaltResult<Vec<String>> {
        let _maintenance = vault.maintenance_read()?;
        let mut created = Vec::new();
        let mut warnings = Vec::new();
        let result = self.transaction(|tx| {
            for template in &bundle.templates {
                let definition = template;
                crate::validate_workflow(definition)?;
                tx.execute("INSERT INTO workflow_templates VALUES (?1,?2)", params![definition.template_id, encode(&definition)?]).map_err(db_error)?;
            }
            for prefs in &bundle.reader_prefs {
                tx.execute("INSERT INTO reader_prefs VALUES (?1,?2,?3)", params![prefs.material_id, prefs.source_hash, encode(&prefs.prefs)?]).map_err(db_error)?;
            }
            for portable in &bundle.workflow_runs {
                let mut run: WorkflowRun = serde_json::from_value(serde_json::to_value(&portable.run).map_err(|e| SaltError::VerificationFailed(e.to_string()))?).map_err(|e| SaltError::VerificationFailed(e.to_string()))?;
                validate_study_id(&run.run_id)?;
                if run.run_id != portable.run_id { return Err(SaltError::VerificationFailed("Workflow ID mismatch".into())); }
                crate::validate_workflow(&run.definition_snapshot)?;
                run.snapshot_file_path = None;
                run.input.source_binding = None;
                run.input.staged_source_path = None;
                run.error_message = None;
                match run.status {
                    RunStatus::Extracting | RunStatus::Generating => {
                        let step = run.current_step.clone();
                        run.transition(RunStatus::Interrupted, &step, "interrupted");
                    }
                    RunStatus::Committing => {
                        if let Some(receipt) = vault.find_workflow_commit_receipt(&run.run_id) { run.record_commit(receipt); }
                        else { run.transition(RunStatus::ReadyForReview, "review", "ready_for_review"); }
                    }
                    _ => {}
                }
                if run.status != RunStatus::Committed {
                    if let Some(hash) = &portable.snapshot_sha256 {
                        let Some(bytes) = restore_snapshot(hash) else {
                            return Err(SaltError::VerificationFailed("Missing workflow source snapshot".into()));
                        };
                        if sha256_hex(&bytes) != *hash || (!run.source_hash.is_empty() && run.source_hash != *hash) {
                            return Err(SaltError::VerificationFailed("Workflow source snapshot hash mismatch".into()));
                        }
                        let path = self.snapshot_path(&run.run_id);
                        if path.exists() { return Err(SaltError::InvalidInput("Workflow snapshot already exists".into())); }
                        crate::persist_snapshot(&path, &bytes)?;
                        created.push(path.clone());
                        run.snapshot_file_path = Some(path.to_string_lossy().into());
                    }
                }
                tx.execute("INSERT INTO workflow_runs (run_id,material_id,page_id,source_hash,source_is_private,
                    template_id,template_revision,definition_snapshot_json,input_fingerprint,status,current_step,
                    step_states_json,draft_revision,extracted_pages_json,snapshot_file_path,created_at_utc,updated_at_utc,input_json)
                    VALUES (?1,?2,?3,?4,?5,?6,?7,?8,?9,?10,?11,?12,?13,'[]',?14,?15,?16,?17)",
                    params![run.run_id,run.material_id,run.page_id,run.source_hash,run.source_is_private,run.template_id,
                        run.template_revision,encode(&run.definition_snapshot)?,run.input_fingerprint,run.status.as_str(),
                        run.current_step,encode(&run.step_states)?,run.draft_revision,run.snapshot_file_path,run.created_at_utc,run.updated_at_utc,encode(&run.input)?]).map_err(db_error)?;
                write_run(tx, &run)?;
            }
            for attempt in &bundle.recall_attempts {
                let mut attempt = attempt.clone();
                validate_study_id(&attempt.attempt_id)?;
                match attempt.phase {
                    RecallPhase::Evaluating => attempt.phase = RecallPhase::Reviewing,
                    RecallPhase::Committing => {
                        if let Some(receipt) = vault.find_recall_receipt(&attempt.owner_page_id, &attempt.attempt_id)? {
                            attempt.phase = RecallPhase::Saved;
                            attempt.receipt = Some(receipt);
                        } else { attempt.phase = RecallPhase::Reviewing; }
                        attempt.pending_verify_commit = false;
                    }
                    _ => {}
                }
                tx.execute("INSERT INTO recall_attempts VALUES (?1,?2,?3,?4,?5,?6,?7,?8,?9,?10,?11,?12,?13,?14,?15,?16,?17,?18,?19,?20,?21)",
                    params![attempt.attempt_id,attempt.owner_page_id,attempt.material_id,attempt.source_hash,
                        attempt.source_is_private,encode(&attempt.scope)?,attempt.question,attempt.timer_seconds,
                        attempt.phase.as_str(),attempt.revision,attempt.answer_text,attempt.answer_hash,attempt.assisted,
                        attempt.elapsed_ms,attempt.previous_attempt_id,attempt.evaluation.as_ref().map(encode).transpose()?,
                        encode(&attempt.review)?,attempt.receipt.as_ref().map(encode).transpose()?,attempt.pending_verify_commit,
                        attempt.created_at_utc,attempt.updated_at_utc]).map_err(db_error)?;
            }
            for stroke in &bundle.recall_strokes {
                if stroke.stroke_id != stroke.stroke.stroke_id || !bundle.recall_attempts.iter().any(|a| a.attempt_id == stroke.attempt_id) {
                    return Err(SaltError::VerificationFailed("Invalid portable recall stroke".into()));
                }
                tx.execute("INSERT INTO recall_strokes VALUES (?1,?2,?3,?4,?5)",
                    params![stroke.attempt_id,stroke.stroke_id,stroke.seq,serde_json::to_vec(&stroke.stroke).map_err(|e| SaltError::VerificationFailed(e.to_string()))?,stroke.erased]).map_err(db_error)?;
            }
            for item in &bundle.exams {
                let kind = item.get("kind").and_then(|v| v.as_str()).unwrap_or("");
                match kind {
                    "paper" => {
                        let paper: ExamPaper = serde_json::from_value(
                            item.get("data").cloned().unwrap_or(serde_json::Value::Null),
                        )
                        .map_err(|e| SaltError::VerificationFailed(e.to_string()))?;
                        validate_study_id(&paper.paper_id)?;
                        tx.execute(
                            "INSERT OR REPLACE INTO exam_papers (paper_id, revision, title, paper_json, reusable, created_at_utc, updated_at_utc)
                             VALUES (?1,?2,?3,?4,?5,?6,?7)",
                            params![
                                paper.paper_id,
                                paper.revision as i64,
                                paper.title,
                                encode(&paper)?,
                                i64::from(paper.reusable),
                                paper.created_at_utc,
                                paper.updated_at_utc
                            ],
                        )
                        .map_err(db_error)?;
                    }
                    "attempt" => {
                        let attempt_id = item["attempt_id"].as_str().ok_or_else(|| SaltError::VerificationFailed("Missing exam attempt_id".into()))?;
                        validate_study_id(attempt_id)?;
                        let dest_page = item["destination_page_id"].as_str().unwrap_or("");
                        let mut phase = item["phase"].as_str().unwrap_or("reviewing").to_string();
                        if phase == "evaluating" {
                            phase = "reviewing".into();
                        } else if phase == "committing" {
                            if vault.find_exam_receipt(dest_page, attempt_id).ok().flatten().is_some() {
                                phase = "saved".into();
                            } else {
                                phase = "reviewing".into();
                            }
                        }
                        tx.execute(
                            "INSERT OR REPLACE INTO exam_attempts (
                                attempt_id, paper_id, paper_version, destination_page_id, goal_ids_json,
                                task_instance_id, forked_from, mode, phase, revision, started_at_utc,
                                deadline_utc, elapsed_ms, paused_at_utc, active_item_id, assisted,
                                answer_fingerprint, submitted_at_utc, updated_at_utc, operation_id
                             ) VALUES (?1,?2,?3,?4,?5,?6,?7,?8,?9,?10,?11,?12,?13,?14,?15,?16,?17,?18,?19,NULL)",
                            params![
                                attempt_id,
                                item["paper_id"].as_str().unwrap_or(""),
                                item["paper_version"].as_i64().unwrap_or(1),
                                dest_page,
                                item["goal_ids_json"].as_str().unwrap_or("[]"),
                                item["task_instance_id"].as_str(),
                                item["forked_from"].as_str(),
                                item["mode"].as_str().unwrap_or("quick_quiz"),
                                phase,
                                item["revision"].as_i64().unwrap_or(1),
                                item["started_at_utc"].as_i64().unwrap_or(0),
                                item["deadline_utc"].as_i64(),
                                item["elapsed_ms"].as_i64().unwrap_or(0),
                                item["paused_at_utc"].as_i64(),
                                item["active_item_id"].as_str(),
                                item["assisted"].as_i64().unwrap_or(0),
                                item["answer_fingerprint"].as_str(),
                                item["submitted_at_utc"].as_i64(),
                                item["updated_at_utc"].as_i64().unwrap_or(0),
                            ],
                        )
                        .map_err(db_error)?;
                    }
                    "answer" => {
                        tx.execute(
                            "INSERT OR REPLACE INTO exam_answers (attempt_id, item_id, selected_ids_json, text, flagged, revision, updated_at_utc)
                             VALUES (?1,?2,?3,?4,?5,?6,?7)",
                            params![
                                item["attempt_id"].as_str().unwrap_or(""),
                                item["item_id"].as_str().unwrap_or(""),
                                item["selected_ids_json"].as_str().unwrap_or("[]"),
                                item["text"].as_str().unwrap_or(""),
                                item["flagged"].as_i64().unwrap_or(0),
                                item["revision"].as_i64().unwrap_or(0),
                                item["updated_at_utc"].as_i64().unwrap_or(0),
                            ],
                        )
                        .map_err(db_error)?;
                    }
                    "stroke" => {
                        tx.execute(
                            "INSERT OR REPLACE INTO exam_strokes (attempt_id, item_id, stroke_id, stroke_json, created_at_utc)
                             VALUES (?1,?2,?3,?4,?5)",
                            params![
                                item["attempt_id"].as_str().unwrap_or(""),
                                item["item_id"].as_str().unwrap_or(""),
                                item["stroke_id"].as_str().unwrap_or(""),
                                item["stroke_json"].as_str().unwrap_or("{}"),
                                item["created_at_utc"].as_i64().unwrap_or(0),
                            ],
                        )
                        .map_err(db_error)?;
                    }
                    "grade" => {
                        tx.execute(
                            "INSERT OR REPLACE INTO exam_grades (attempt_id, item_id, grade_json) VALUES (?1,?2,?3)",
                            params![
                                item["attempt_id"].as_str().unwrap_or(""),
                                item["item_id"].as_str().unwrap_or(""),
                                item["grade_json"].as_str().unwrap_or("{}"),
                            ],
                        )
                        .map_err(db_error)?;
                    }
                    "review_draft" => {
                        tx.execute(
                            "INSERT OR REPLACE INTO exam_review_drafts (attempt_id, draft_json, updated_at_utc) VALUES (?1,?2,?3)",
                            params![
                                item["attempt_id"].as_str().unwrap_or(""),
                                item["draft_json"].as_str().unwrap_or("{}"),
                                item["updated_at_utc"].as_i64().unwrap_or(0),
                            ],
                        )
                        .map_err(db_error)?;
                    }
                    _ => {
                        return Err(SaltError::VerificationFailed(format!(
                            "Unknown portable exam record kind '{kind}'"
                        )));
                    }
                }
            }
            if !bundle.history.is_empty() {
                // History records are restored by HistoryStore in M6.
            }
            Ok(())
        });
        if let Err(error) = result {
            for path in created {
                let _ = crate::store::remove_file(&path);
            }
            return Err(error);
        }
        if bundle
            .workflow_runs
            .iter()
            .any(|r| r.snapshot_sha256.is_some())
        {
            warnings.push("Local PDF sources may need rebinding".into());
        }
        Ok(warnings)
    }
}
