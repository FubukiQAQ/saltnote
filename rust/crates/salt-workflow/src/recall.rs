use crate::store::{db_error, WorkflowStore};
use rusqlite::{params, OptionalExtension, Transaction};
use salt_crdt::{RecallVaultCommitRequest, VaultStore};
use salt_types::{
    compute_recall_answer_hash, new_ulid, now_utc_ms, validate_recall_text, validate_study_id,
    AppendRecallInkRequest, CommitRecallReviewRequest, EraseRecallInkRequest, ListRecallsRequest,
    ListRecallsResult, MaterialStorageMode, PdfErrorCode, PdfInkStrokeDto,
    RecallAttempt, RecallAttemptSummary, RecallCommitReceipt, RecallEvaluationOutput,
    RecallFindingKind, RecallPhase, RecallRecord, RecallReviewDraft, RecallScope,
    RevealRecallRequest, SaltError, SaltResult, SaveRecallAnswerRequest, UpdateRecallReviewRequest,
    MAX_PDF_INK_BATCH, MAX_PDF_INK_POINTS, MAX_RECALL_ANSWER_CHARS, MAX_RECALL_QUESTION_CHARS,
    MAX_RECALL_STROKES,
};

pub(crate) const RECALL_SCHEMA_SQL: &str = "
    CREATE TABLE IF NOT EXISTS recall_attempts (
        attempt_id TEXT PRIMARY KEY,
        owner_page_id TEXT NOT NULL,
        material_id TEXT NOT NULL,
        source_hash TEXT NOT NULL,
        source_is_private INTEGER NOT NULL DEFAULT 0,
        scope_json TEXT NOT NULL,
        question TEXT NOT NULL,
        timer_seconds INTEGER,
        phase TEXT NOT NULL,
        revision INTEGER NOT NULL DEFAULT 1,
        answer_text TEXT NOT NULL DEFAULT '',
        answer_hash TEXT,
        assisted INTEGER NOT NULL DEFAULT 0,
        elapsed_ms INTEGER NOT NULL DEFAULT 0,
        previous_attempt_id TEXT,
        evaluation_json TEXT,
        review_json TEXT NOT NULL,
        receipt_json TEXT,
        pending_verify_commit INTEGER NOT NULL DEFAULT 0,
        created_at_utc INTEGER NOT NULL,
        updated_at_utc INTEGER NOT NULL
    );
    CREATE TABLE IF NOT EXISTS recall_strokes (
        attempt_id TEXT NOT NULL,
        stroke_id TEXT NOT NULL,
        seq INTEGER NOT NULL,
        stroke_data BLOB NOT NULL,
        erased INTEGER NOT NULL DEFAULT 0,
        PRIMARY KEY (attempt_id, stroke_id)
    );
    CREATE INDEX IF NOT EXISTS idx_recall_attempts_material
        ON recall_attempts(material_id, source_hash, updated_at_utc DESC);
    CREATE INDEX IF NOT EXISTS idx_recall_strokes_order
        ON recall_strokes(attempt_id, seq ASC);
";

fn json_err(e: serde_json::Error) -> SaltError {
    SaltError::Database(e.to_string())
}

fn read_active_strokes(tx: &Transaction<'_>, attempt_id: &str) -> SaltResult<Vec<PdfInkStrokeDto>> {
    let mut stmt = tx
        .prepare(
            "SELECT stroke_data FROM recall_strokes
             WHERE attempt_id = ?1 AND erased = 0
             ORDER BY seq ASC, stroke_id ASC",
        )
        .map_err(db_error)?;
    let rows = stmt
        .query_map([attempt_id], |row| row.get::<_, Vec<u8>>(0))
        .map_err(db_error)?;
    let mut out = Vec::new();
    for row in rows {
        let bytes = row.map_err(db_error)?;
        let stroke: PdfInkStrokeDto = serde_json::from_slice(&bytes).map_err(json_err)?;
        out.push(stroke);
    }
    Ok(out)
}

pub(crate) fn read_attempt_row(
    tx: &Transaction<'_>,
    attempt_id: &str,
    include_ink: bool,
) -> SaltResult<Option<RecallAttempt>> {
    let row = tx
        .query_row(
            "SELECT attempt_id, owner_page_id, material_id, source_hash, source_is_private,
                    scope_json, question, timer_seconds, phase, revision, answer_text, answer_hash,
                    assisted, elapsed_ms, previous_attempt_id, evaluation_json, review_json,
                    receipt_json, pending_verify_commit, created_at_utc, updated_at_utc
             FROM recall_attempts
             WHERE attempt_id = ?1",
            [attempt_id],
            |row| {
                Ok((
                    row.get::<_, String>(0)?,
                    row.get::<_, String>(1)?,
                    row.get::<_, String>(2)?,
                    row.get::<_, String>(3)?,
                    row.get::<_, i64>(4)? != 0,
                    row.get::<_, String>(5)?,
                    row.get::<_, String>(6)?,
                    row.get::<_, Option<i64>>(7)?,
                    row.get::<_, String>(8)?,
                    row.get::<_, i64>(9)? as u32,
                    row.get::<_, String>(10)?,
                    row.get::<_, Option<String>>(11)?,
                    row.get::<_, i64>(12)? != 0,
                    row.get::<_, i64>(13)? as u64,
                    row.get::<_, Option<String>>(14)?,
                    row.get::<_, Option<String>>(15)?,
                    row.get::<_, String>(16)?,
                    row.get::<_, Option<String>>(17)?,
                    row.get::<_, i64>(18)? != 0,
                    row.get::<_, i64>(19)?,
                    row.get::<_, i64>(20)?,
                ))
            },
        )
        .optional()
        .map_err(db_error)?;

    let Some((
        id,
        owner_page_id,
        material_id,
        source_hash,
        source_is_private,
        scope_json,
        question,
        timer_seconds,
        phase_str,
        revision,
        answer_text,
        answer_hash,
        assisted,
        elapsed_ms,
        previous_attempt_id,
        evaluation_json,
        review_json,
        receipt_json,
        pending_verify_commit,
        created_at_utc,
        updated_at_utc,
    )) = row
    else {
        return Ok(None);
    };

    let scope: RecallScope = serde_json::from_str(&scope_json).map_err(json_err)?;
    let phase = RecallPhase::from_str(&phase_str)?;
    let evaluation: Option<RecallEvaluationOutput> = evaluation_json
        .as_deref()
        .map(serde_json::from_str)
        .transpose()
        .map_err(json_err)?;
    let review: RecallReviewDraft = serde_json::from_str(&review_json).map_err(json_err)?;
    let receipt: Option<RecallCommitReceipt> = receipt_json
        .as_deref()
        .map(serde_json::from_str)
        .transpose()
        .map_err(json_err)?;
    let strokes = if include_ink {
        read_active_strokes(tx, &id)?
    } else {
        Vec::new()
    };

    Ok(Some(RecallAttempt {
        attempt_id: id,
        owner_page_id,
        material_id,
        source_hash,
        source_is_private,
        scope,
        question,
        timer_seconds: timer_seconds.map(|v| v as u32),
        phase,
        revision,
        answer_text,
        answer_hash,
        assisted,
        elapsed_ms,
        previous_attempt_id,
        evaluation,
        review,
        receipt,
        strokes,
        pending_verify_commit,
        created_at_utc,
        updated_at_utc,
    }))
}

fn check_revision(attempt: &RecallAttempt, expected: u32) -> SaltResult<()> {
    if attempt.revision != expected {
        return Err(SaltError::WorkflowConflict(format!(
            "Recall revision conflict: expected {expected}, current is {}",
            attempt.revision
        )));
    }
    Ok(())
}

fn stroke_hits_circle(stroke: &PdfInkStrokeDto, cx: f32, cy: f32, radius: f32) -> bool {
    if stroke.points.is_empty() {
        return false;
    }
    let reach = radius + stroke.base_width * 0.5;
    let r2 = reach * reach;
    let mut prev = &stroke.points[0];
    for pt in &stroke.points {
        let vx = pt.x - prev.x;
        let vy = pt.y - prev.y;
        let len2 = vx * vx + vy * vy;
        let t = if len2 > 0.0 {
            (((cx - prev.x) * vx + (cy - prev.y) * vy) / len2).clamp(0.0, 1.0)
        } else {
            0.0
        };
        let dx = cx - (prev.x + t * vx);
        let dy = cy - (prev.y + t * vy);
        if dx * dx + dy * dy <= r2 {
            return true;
        }
        prev = pt;
    }
    false
}

impl WorkflowStore {
    pub(crate) fn recover_recalls(&self, vault: &VaultStore) -> SaltResult<()> {
        self.recall_tx(|tx| {
            let mut stmt = tx
                .prepare(
                    "SELECT attempt_id, owner_page_id, phase, review_json
                     FROM recall_attempts
                     WHERE phase IN ('evaluating', 'committing')",
                )
                .map_err(db_error)?;
            let rows: Vec<(String, String, String, String)> = stmt
                .query_map([], |row| {
                    Ok((
                        row.get::<_, String>(0)?,
                        row.get::<_, String>(1)?,
                        row.get::<_, String>(2)?,
                        row.get::<_, String>(3)?,
                    ))
                })
                .map_err(db_error)?
                .collect::<Result<_, _>>()
                .map_err(db_error)?;
            let now = now_utc_ms();
            for (attempt_id, owner_page_id, phase, review_json) in rows {
                if phase == "evaluating" {
                    // Never auto-resend AI requests on restart; restore prior manual review if present.
                    let review: RecallReviewDraft =
                        serde_json::from_str(&review_json).unwrap_or_default();
                    let next_phase = if !review.findings.is_empty()
                        || !review.selected_cards.is_empty()
                        || review.save_correction_doc
                        || !review.notes.trim().is_empty()
                    {
                        RecallPhase::Reviewing
                    } else {
                        RecallPhase::Revealed
                    };
                    tx.execute(
                        "UPDATE recall_attempts SET phase = ?1, updated_at_utc = ?2 WHERE attempt_id = ?3",
                        params![next_phase.as_str(), now, attempt_id],
                    )
                    .map_err(db_error)?;
                } else if phase == "committing" {
                    match vault.find_recall_receipt(&owner_page_id, &attempt_id) {
                        Ok(Some(receipt)) => {
                            let receipt_json = serde_json::to_string(&receipt).map_err(json_err)?;
                            tx.execute(
                                "UPDATE recall_attempts
                                 SET phase = 'saved', receipt_json = ?1, pending_verify_commit = 0, updated_at_utc = ?2
                                 WHERE attempt_id = ?3",
                                params![receipt_json, now, attempt_id],
                            )
                            .map_err(db_error)?;
                            tx.execute(
                                "DELETE FROM recall_strokes WHERE attempt_id = ?1",
                                [attempt_id],
                            )
                            .map_err(db_error)?;
                        }
                        Ok(None) => {
                            // Confirmed absent in Vault: safe to return to Reviewing.
                            tx.execute(
                                "UPDATE recall_attempts
                                 SET phase = 'reviewing', pending_verify_commit = 0, updated_at_utc = ?1
                                 WHERE attempt_id = ?2",
                                params![now, attempt_id],
                            )
                            .map_err(db_error)?;
                        }
                        Err(_) => {
                            // Verification could not confirm state (e.g., page missing/unreadable): keep pending flag.
                            tx.execute(
                                "UPDATE recall_attempts
                                 SET pending_verify_commit = 1, updated_at_utc = ?1
                                 WHERE attempt_id = ?2",
                                params![now, attempt_id],
                            )
                            .map_err(db_error)?;
                        }
                    }
                }
            }
            Ok(())
        })
    }

    pub fn start_recall_attempt(
        &self,
        owner_page_id: &str,
        material_id: &str,
        source_hash: &str,
        source_is_private: bool,
        page_count: Option<u32>,
        scope: RecallScope,
        question: String,
        timer_seconds: Option<u32>,
        previous_attempt_id: Option<String>,
    ) -> SaltResult<RecallAttempt> {
        let scope = scope.validated(page_count)?;
        validate_recall_text(&question, MAX_RECALL_QUESTION_CHARS, false, true)?;
        if let Some(prev) = &previous_attempt_id {
            validate_study_id(prev)?;
        }
        let timer = timer_seconds.map(|s| s.clamp(30, 7200));
        let attempt_id = format!("rc_{}", new_ulid());
        let now = now_utc_ms();
        let review = RecallReviewDraft::default();
        let scope_json = serde_json::to_string(&scope).map_err(json_err)?;
        let review_json = serde_json::to_string(&review).map_err(json_err)?;

        self.recall_tx(|tx| {
            tx.execute(
                "INSERT INTO recall_attempts (
                    attempt_id, owner_page_id, material_id, source_hash, source_is_private,
                    scope_json, question, timer_seconds, phase, revision, answer_text, answer_hash,
                    assisted, elapsed_ms, previous_attempt_id, evaluation_json, review_json,
                    receipt_json, pending_verify_commit, created_at_utc, updated_at_utc
                ) VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7, ?8, 'answering', 1, '', NULL, 0, 0, ?9, NULL, ?10, NULL, 0, ?11, ?11)",
                params![
                    attempt_id,
                    owner_page_id,
                    material_id,
                    source_hash,
                    i64::from(source_is_private),
                    scope_json,
                    question.trim(),
                    timer.map(i64::from),
                    previous_attempt_id,
                    review_json,
                    now,
                ],
            )
            .map_err(db_error)?;
            read_attempt_row(tx, &attempt_id, true)?
                .ok_or_else(|| SaltError::Database("Failed to read new recall attempt".into()))
        })
    }

    pub fn load_recall_attempt(
        &self,
        vault: &VaultStore,
        attempt_id: &str,
        include_ink: bool,
    ) -> SaltResult<RecallAttempt> {
        let local = self.recall_tx(|tx| read_attempt_row(tx, attempt_id, include_ink))?;
        if let Some(mut attempt) = local {
            if attempt.phase == RecallPhase::Saved && include_ink && attempt.strokes.is_empty() {
                attempt.strokes = vault
                    .load_recall_ink(&attempt.owner_page_id, attempt_id)
                    .unwrap_or_default();
            }
            return Ok(attempt);
        }
        // Fallback: load committed recall history directly from Vault (e.g., synced from another device!).
        for page_summary in vault.list_pages() {
            if let Some(record) = vault.get_recall_record(&page_summary.meta.page_id, attempt_id) {
                let strokes = if include_ink {
                    vault
                        .load_recall_ink(&record.owner_page_id, attempt_id)
                        .unwrap_or_default()
                } else {
                    Vec::new()
                };
                return Ok(record_to_attempt(record, page_summary.meta.is_private, strokes));
            }
        }
        Err(SaltError::InvalidInput(format!(
            "Recall attempt not found: {attempt_id}"
        )))
    }

    pub fn list_recall_attempts(
        &self,
        vault: &VaultStore,
        request: &ListRecallsRequest,
    ) -> SaltResult<ListRecallsResult> {
        let limit = request.limit.unwrap_or(30).clamp(1, 100) as usize;
        let mut by_id: std::collections::HashMap<String, RecallAttemptSummary> =
            std::collections::HashMap::new();

        if request.include_drafts {
            self.recall_tx(|tx| {
                let mut stmt = tx
                    .prepare(
                        "SELECT a.attempt_id, a.owner_page_id, a.material_id, a.source_hash,
                                a.scope_json, a.question, a.phase, a.revision, a.assisted,
                                a.elapsed_ms, a.previous_attempt_id, a.review_json, a.receipt_json,
                                a.created_at_utc, a.updated_at_utc,
                                (SELECT COUNT(*) FROM recall_strokes s WHERE s.attempt_id = a.attempt_id AND s.erased = 0)
                         FROM recall_attempts a
                         WHERE a.material_id = ?1
                           AND (?2 IS NULL OR a.source_hash = ?2)
                           AND a.phase != 'saved'",
                    )
                    .map_err(db_error)?;
                let rows = stmt
                    .query_map(
                        params![request.material_id, request.source_hash],
                        |row| {
                            Ok((
                                row.get::<_, String>(0)?,
                                row.get::<_, String>(1)?,
                                row.get::<_, String>(2)?,
                                row.get::<_, String>(3)?,
                                row.get::<_, String>(4)?,
                                row.get::<_, String>(5)?,
                                row.get::<_, String>(6)?,
                                row.get::<_, i64>(7)? as u32,
                                row.get::<_, i64>(8)? != 0,
                                row.get::<_, i64>(9)? as u64,
                                row.get::<_, Option<String>>(10)?,
                                row.get::<_, String>(11)?,
                                row.get::<_, Option<String>>(12)?,
                                row.get::<_, i64>(13)?,
                                row.get::<_, i64>(14)?,
                                row.get::<_, i64>(15)? as u32,
                            ))
                        },
                    )
                    .map_err(db_error)?;
                for row in rows {
                    let (
                        attempt_id,
                        owner_page_id,
                        material_id,
                        source_hash,
                        scope_json,
                        question,
                        phase_str,
                        revision,
                        assisted,
                        elapsed_ms,
                        previous_attempt_id,
                        review_json,
                        receipt_json,
                        created_at_utc,
                        updated_at_utc,
                        stroke_count,
                    ) = row.map_err(db_error)?;
                    let scope: RecallScope = serde_json::from_str(&scope_json).map_err(json_err)?;
                    let phase = RecallPhase::from_str(&phase_str)?;
                    let review: RecallReviewDraft =
                        serde_json::from_str(&review_json).unwrap_or_default();
                    let receipt: Option<RecallCommitReceipt> = receipt_json
                        .as_deref()
                        .and_then(|s| serde_json::from_str(s).ok());
                    let missing_count = review
                        .findings
                        .iter()
                        .filter(|f| {
                            matches!(
                                f.kind,
                                RecallFindingKind::Missing | RecallFindingKind::Incorrect
                            )
                        })
                        .count() as u32;
                    by_id.insert(
                        attempt_id.clone(),
                        RecallAttemptSummary {
                            attempt_id,
                            owner_page_id,
                            material_id,
                            source_hash,
                            scope,
                            question,
                            phase,
                            revision,
                            assisted,
                            elapsed_ms,
                            is_saved_in_vault: false,
                            previous_attempt_id,
                            finding_count: review.findings.len() as u32,
                            missing_count,
                            card_count: receipt
                                .as_ref()
                                .map(|r| r.card_ids.len() as u32)
                                .unwrap_or(0),
                            doc_id: receipt.and_then(|r| r.doc_id),
                            stroke_count,
                            created_at_utc,
                            updated_at_utc,
                        },
                    );
                }
                Ok(())
            })?;
        }

        if request.include_saved {
            for record in vault.list_recall_records(&request.material_id, request.source_hash.as_deref()) {
                let missing_count = record
                    .accepted_findings
                    .iter()
                    .filter(|f| {
                        matches!(
                            f.kind,
                            RecallFindingKind::Missing | RecallFindingKind::Incorrect
                        )
                    })
                    .count() as u32;
                by_id.insert(
                    record.attempt_id.clone(),
                    RecallAttemptSummary {
                        attempt_id: record.attempt_id,
                        owner_page_id: record.owner_page_id,
                        material_id: record.material_id,
                        source_hash: record.source_hash,
                        scope: record.scope,
                        question: record.question,
                        phase: RecallPhase::Saved,
                        revision: 1,
                        assisted: record.assisted,
                        elapsed_ms: record.elapsed_ms,
                        is_saved_in_vault: true,
                        previous_attempt_id: record.previous_attempt_id,
                        finding_count: record.accepted_findings.len() as u32,
                        missing_count,
                        card_count: record.card_ids.len() as u32,
                        doc_id: record.doc_id,
                        stroke_count: record.stroke_count,
                        created_at_utc: record.created_at_utc,
                        updated_at_utc: record.updated_at_utc,
                    },
                );
            }
        }

        let mut all: Vec<RecallAttemptSummary> = by_id.into_values().collect();
        all.sort_by(|a, b| {
            b.updated_at_utc
                .cmp(&a.updated_at_utc)
                .then_with(|| b.attempt_id.cmp(&a.attempt_id))
        });

        let start = request
            .cursor
            .as_deref()
            .and_then(|c| c.parse::<usize>().ok())
            .unwrap_or(0);
        let items: Vec<RecallAttemptSummary> = all.iter().skip(start).take(limit).cloned().collect();
        let next_cursor = if start + items.len() < all.len() {
            Some((start + items.len()).to_string())
        } else {
            None
        };
        Ok(ListRecallsResult { items, next_cursor })
    }

    pub fn save_recall_answer(
        &self,
        attempt_id: &str,
        request: &SaveRecallAnswerRequest,
    ) -> SaltResult<RecallAttempt> {
        if let Some(text) = &request.answer_text {
            validate_recall_text(text, MAX_RECALL_ANSWER_CHARS, false, true)?;
        }
        let now = now_utc_ms();
        self.recall_tx(|tx| {
            let attempt = read_attempt_row(tx, attempt_id, false)?
                .ok_or_else(|| SaltError::InvalidInput("Recall draft not found".into()))?;
            if attempt.phase != RecallPhase::Answering {
                return Err(SaltError::WorkflowConflict(
                    "Answer is frozen after reveal".into(),
                ));
            }
            check_revision(&attempt, request.expected_revision)?;
            let next_text = request
                .answer_text
                .as_deref()
                .unwrap_or(&attempt.answer_text);
            let next_elapsed = request.elapsed_ms.unwrap_or(attempt.elapsed_ms);
            let next_assisted = attempt.assisted || request.assisted.unwrap_or(false);
            let next_rev = attempt.revision + 1;
            tx.execute(
                "UPDATE recall_attempts
                 SET answer_text = ?1, elapsed_ms = ?2, assisted = ?3, revision = ?4, updated_at_utc = ?5
                 WHERE attempt_id = ?6",
                params![
                    next_text,
                    next_elapsed as i64,
                    i64::from(next_assisted),
                    i64::from(next_rev),
                    now,
                    attempt_id,
                ],
            )
            .map_err(db_error)?;
            read_attempt_row(tx, attempt_id, true)?
                .ok_or_else(|| SaltError::Database("Missing recall row after update".into()))
        })
    }

    pub fn append_recall_ink(
        &self,
        attempt_id: &str,
        request: &AppendRecallInkRequest,
    ) -> SaltResult<RecallAttempt> {
        if request.strokes.is_empty() || request.strokes.len() > MAX_PDF_INK_BATCH {
            return Err(SaltError::InvalidInput(format!(
                "Recall ink batch must contain 1–{MAX_PDF_INK_BATCH} strokes"
            )));
        }
        for s in &request.strokes {
            validate_study_id(&s.stroke_id)?;
            if s.points.is_empty() || s.points.len() > MAX_PDF_INK_POINTS {
                return Err(SaltError::InvalidInput("Invalid recall ink points".into()));
            }
            if !s.base_width.is_finite() || s.base_width <= 0.0 || s.base_width > 128.0 {
                return Err(SaltError::InvalidInput("Invalid recall stroke width".into()));
            }
            for pt in &s.points {
                if !pt.x.is_finite() || !pt.y.is_finite() || !pt.pressure.is_finite() {
                    return Err(SaltError::InvalidInput("Non-finite recall stroke point".into()));
                }
            }
        }

        let now = now_utc_ms();
        self.recall_tx(|tx| {
            let attempt = read_attempt_row(tx, attempt_id, false)?
                .ok_or_else(|| SaltError::InvalidInput("Recall draft not found".into()))?;
            if attempt.phase != RecallPhase::Answering {
                return Err(SaltError::WorkflowConflict(
                    "Answer is frozen after reveal".into(),
                ));
            }
            check_revision(&attempt, request.expected_revision)?;

            let current_count: i64 = tx
                .query_row(
                    "SELECT COUNT(*) FROM recall_strokes WHERE attempt_id = ?1 AND erased = 0",
                    [attempt_id],
                    |row| row.get(0),
                )
                .map_err(db_error)?;
            if current_count as usize + request.strokes.len() > MAX_RECALL_STROKES {
                return Err(PdfErrorCode::InputLimitExceeded
                    .error(format!("Recall stroke limit ({MAX_RECALL_STROKES}) exceeded")));
            }
            let mut next_seq: i64 = tx
                .query_row(
                    "SELECT COALESCE(MAX(seq), 0) FROM recall_strokes WHERE attempt_id = ?1",
                    [attempt_id],
                    |row| row.get(0),
                )
                .map_err(db_error)?;

            for input in &request.strokes {
                let exists: Option<i64> = tx
                    .query_row(
                        "SELECT erased FROM recall_strokes WHERE attempt_id = ?1 AND stroke_id = ?2",
                        params![attempt_id, input.stroke_id],
                        |row| row.get(0),
                    )
                    .optional()
                    .map_err(db_error)?;
                if exists.is_some() {
                    // Idempotent by stroke_id: retry does not duplicate or un-erase.
                    continue;
                }
                next_seq += 1;
                let dto = PdfInkStrokeDto {
                    stroke_id: input.stroke_id.clone(),
                    brush_kind: input.brush_kind.clone(),
                    color_argb: input.color_argb,
                    base_width: input.base_width,
                    coord_version: input.coord_version,
                    points: input.points.clone(),
                    created_at_utc: now,
                };
                let bytes = serde_json::to_vec(&dto).map_err(json_err)?;
                tx.execute(
                    "INSERT INTO recall_strokes (attempt_id, stroke_id, seq, stroke_data, erased)
                     VALUES (?1, ?2, ?3, ?4, 0)",
                    params![attempt_id, input.stroke_id, next_seq, bytes],
                )
                .map_err(db_error)?;
            }

            let next_rev = attempt.revision + 1;
            tx.execute(
                "UPDATE recall_attempts SET revision = ?1, updated_at_utc = ?2 WHERE attempt_id = ?3",
                params![i64::from(next_rev), now, attempt_id],
            )
            .map_err(db_error)?;
            read_attempt_row(tx, attempt_id, true)?
                .ok_or_else(|| SaltError::Database("Missing recall row after ink append".into()))
        })
    }

    pub fn erase_recall_ink(
        &self,
        attempt_id: &str,
        request: &EraseRecallInkRequest,
    ) -> SaltResult<RecallAttempt> {
        let now = now_utc_ms();
        self.recall_tx(|tx| {
            let attempt = read_attempt_row(tx, attempt_id, true)?
                .ok_or_else(|| SaltError::InvalidInput("Recall draft not found".into()))?;
            if attempt.phase != RecallPhase::Answering {
                return Err(SaltError::WorkflowConflict(
                    "Answer is frozen after reveal".into(),
                ));
            }
            check_revision(&attempt, request.expected_revision)?;

            let mut to_erase: std::collections::HashSet<String> =
                request.stroke_ids.iter().cloned().collect();
            if let (Some(x), Some(y), Some(radius)) = (request.x, request.y, request.radius) {
                if x.is_finite() && y.is_finite() && radius.is_finite() && radius > 0.0 {
                    for s in &attempt.strokes {
                        if stroke_hits_circle(s, x, y, radius) {
                            to_erase.insert(s.stroke_id.clone());
                        }
                    }
                }
            }
            for id in &to_erase {
                tx.execute(
                    "UPDATE recall_strokes SET erased = 1 WHERE attempt_id = ?1 AND stroke_id = ?2",
                    params![attempt_id, id],
                )
                .map_err(db_error)?;
            }
            let next_rev = attempt.revision + 1;
            tx.execute(
                "UPDATE recall_attempts SET revision = ?1, updated_at_utc = ?2 WHERE attempt_id = ?3",
                params![i64::from(next_rev), now, attempt_id],
            )
            .map_err(db_error)?;
            read_attempt_row(tx, attempt_id, true)?
                .ok_or_else(|| SaltError::Database("Missing recall row after ink erase".into()))
        })
    }

    pub fn reveal_recall(
        &self,
        attempt_id: &str,
        request: &RevealRecallRequest,
    ) -> SaltResult<RecallAttempt> {
        let now = now_utc_ms();
        self.recall_tx(|tx| {
            let attempt = read_attempt_row(tx, attempt_id, true)?
                .ok_or_else(|| SaltError::InvalidInput("Recall draft not found".into()))?;
            if attempt.phase != RecallPhase::Answering {
                return Err(SaltError::WorkflowConflict(
                    "Recall attempt is already revealed".into(),
                ));
            }
            check_revision(&attempt, request.expected_revision)?;
            let is_empty = attempt.answer_text.trim().is_empty() && attempt.strokes.is_empty();
            if is_empty && !request.blank_acknowledged {
                return Err(SaltError::InvalidInput(
                    "Confirm submitting an empty recall answer".into(),
                ));
            }
            let answer_hash =
                compute_recall_answer_hash(&attempt.scope, &attempt.answer_text, &attempt.strokes);
            let next_rev = attempt.revision + 1;
            tx.execute(
                "UPDATE recall_attempts
                 SET phase = 'revealed', answer_hash = ?1, elapsed_ms = ?2, revision = ?3, updated_at_utc = ?4
                 WHERE attempt_id = ?5",
                params![
                    answer_hash,
                    request.elapsed_ms as i64,
                    i64::from(next_rev),
                    now,
                    attempt_id,
                ],
            )
            .map_err(db_error)?;
            read_attempt_row(tx, attempt_id, true)?
                .ok_or_else(|| SaltError::Database("Missing recall row after reveal".into()))
        })
    }

    pub fn update_recall_review(
        &self,
        attempt_id: &str,
        request: &UpdateRecallReviewRequest,
    ) -> SaltResult<RecallAttempt> {
        let mut review = request.review.clone();
        review.sanitize_links();
        review.validate()?;
        let review_json = serde_json::to_string(&review).map_err(json_err)?;
        let now = now_utc_ms();
        self.recall_tx(|tx| {
            let attempt = read_attempt_row(tx, attempt_id, false)?
                .ok_or_else(|| SaltError::InvalidInput("Recall draft not found".into()))?;
            if !matches!(attempt.phase, RecallPhase::Revealed | RecallPhase::Reviewing) {
                return Err(SaltError::WorkflowConflict(
                    "Recall review can only be edited after reveal and before commit".into(),
                ));
            }
            check_revision(&attempt, request.expected_revision)?;
            let next_rev = attempt.revision + 1;
            tx.execute(
                "UPDATE recall_attempts
                 SET phase = 'reviewing', review_json = ?1, revision = ?2, updated_at_utc = ?3
                 WHERE attempt_id = ?4",
                params![review_json, i64::from(next_rev), now, attempt_id],
            )
            .map_err(db_error)?;
            read_attempt_row(tx, attempt_id, true)?
                .ok_or_else(|| SaltError::Database("Missing recall row after review edit".into()))
        })
    }

    pub fn begin_recall_evaluation(
        &self,
        attempt_id: &str,
        expected_answer_hash: &str,
    ) -> SaltResult<(RecallAttempt, RecallPhase)> {
        let now = now_utc_ms();
        self.recall_tx(|tx| {
            let attempt = read_attempt_row(tx, attempt_id, true)?
                .ok_or_else(|| SaltError::InvalidInput("Recall attempt not found".into()))?;
            if !matches!(attempt.phase, RecallPhase::Revealed | RecallPhase::Reviewing) {
                return Err(SaltError::WorkflowConflict(
                    "Recall must be revealed or under review to start AI comparison".into(),
                ));
            }
            if attempt.answer_hash.as_deref() != Some(expected_answer_hash) {
                return Err(SaltError::WorkflowConflict(
                    "Recall answer hash changed; preview again".into(),
                ));
            }
            let prev_phase = attempt.phase;
            tx.execute(
                "UPDATE recall_attempts SET phase = 'evaluating', updated_at_utc = ?1 WHERE attempt_id = ?2",
                params![now, attempt_id],
            )
            .map_err(db_error)?;
            let updated = read_attempt_row(tx, attempt_id, true)?
                .ok_or_else(|| SaltError::Database("Missing recall row".into()))?;
            Ok((updated, prev_phase))
        })
    }

    pub fn finish_recall_evaluation(
        &self,
        attempt_id: &str,
        expected_answer_hash: &str,
        output: RecallEvaluationOutput,
    ) -> SaltResult<RecallAttempt> {
        let eval_json = serde_json::to_string(&output).map_err(json_err)?;
        let now = now_utc_ms();
        self.recall_tx(|tx| {
            let attempt = read_attempt_row(tx, attempt_id, false)?
                .ok_or_else(|| SaltError::InvalidInput("Recall attempt not found".into()))?;
            if attempt.phase != RecallPhase::Evaluating
                || attempt.answer_hash.as_deref() != Some(expected_answer_hash)
            {
                return Err(SaltError::WorkflowConflict(
                    "Stale evaluation result discarded".into(),
                ));
            }
            let next_rev = attempt.revision + 1;
            tx.execute(
                "UPDATE recall_attempts
                 SET phase = 'reviewing', evaluation_json = ?1, revision = ?2, updated_at_utc = ?3
                 WHERE attempt_id = ?4",
                params![eval_json, i64::from(next_rev), now, attempt_id],
            )
            .map_err(db_error)?;
            read_attempt_row(tx, attempt_id, true)?
                .ok_or_else(|| SaltError::Database("Missing recall row".into()))
        })
    }

    pub fn abort_recall_evaluation(
        &self,
        attempt_id: &str,
        restore_phase: RecallPhase,
    ) -> SaltResult<RecallAttempt> {
        let target = match restore_phase {
            RecallPhase::Reviewing => RecallPhase::Reviewing,
            _ => RecallPhase::Revealed,
        };
        let now = now_utc_ms();
        self.recall_tx(|tx| {
            let attempt = read_attempt_row(tx, attempt_id, false)?
                .ok_or_else(|| SaltError::InvalidInput("Recall attempt not found".into()))?;
            if attempt.phase == RecallPhase::Evaluating {
                tx.execute(
                    "UPDATE recall_attempts SET phase = ?1, updated_at_utc = ?2 WHERE attempt_id = ?3",
                    params![target.as_str(), now, attempt_id],
                )
                .map_err(db_error)?;
            }
            read_attempt_row(tx, attempt_id, true)?
                .ok_or_else(|| SaltError::Database("Missing recall row".into()))
        })
    }

    pub fn commit_recall_attempt(
        &self,
        vault: &VaultStore,
        attempt_id: &str,
        request: &CommitRecallReviewRequest,
        verified_local_binding: Option<&str>,
    ) -> SaltResult<(RecallCommitReceipt, RecallRecord)> {
        let _maintenance = vault.maintenance_read()?;
        let _guard = self.commit_lock.lock();
        let now = now_utc_ms();

        // Transition Reviewing/Revealed -> Committing (or handle idempotent re-commit on Saved)
        let attempt = self.recall_tx(|tx| {
            let attempt = read_attempt_row(tx, attempt_id, true)?
                .ok_or_else(|| SaltError::InvalidInput("Recall attempt not found".into()))?;
            if attempt.phase == RecallPhase::Saved {
                return Ok(attempt);
            }
            if !matches!(
                attempt.phase,
                RecallPhase::Revealed | RecallPhase::Reviewing | RecallPhase::Committing
            ) {
                return Err(SaltError::WorkflowConflict(
                    "Recall must be revealed before committing".into(),
                ));
            }
            if attempt.phase != RecallPhase::Committing {
                check_revision(&attempt, request.expected_revision)?;
                tx.execute(
                    "UPDATE recall_attempts SET phase = 'committing', updated_at_utc = ?1 WHERE attempt_id = ?2",
                    params![now, attempt_id],
                )
                .map_err(db_error)?;
            }
            read_attempt_row(tx, attempt_id, true)?
                .ok_or_else(|| SaltError::Database("Missing recall row".into()))
        })?;

        if attempt.phase == RecallPhase::Saved {
            if let (Some(receipt), Some(record)) = (
                attempt.receipt.clone(),
                vault.get_recall_record(&attempt.owner_page_id, attempt_id),
            ) {
                return Ok((receipt, record));
            }
        }

        let answer_hash = attempt
            .answer_hash
            .as_deref()
            .ok_or_else(|| SaltError::WorkflowConflict("Missing frozen answer hash".into()))?;

        let local_binding = if let Some(b) = verified_local_binding {
            Some(b.to_owned())
        } else {
            vault
                .find_material_view(&attempt.material_id)?
                .and_then(|v| {
                    if v.material.storage_mode == MaterialStorageMode::LocalLink {
                        v.local_uri_or_path
                    } else {
                        None
                    }
                })
        };

        let commit_result = vault.commit_recall_review(RecallVaultCommitRequest {
            attempt_id: &attempt.attempt_id,
            owner_page_id: &attempt.owner_page_id,
            material_id: &attempt.material_id,
            source_hash: &attempt.source_hash,
            source_is_private: attempt.source_is_private,
            local_binding: local_binding.as_deref(),
            scope: &attempt.scope,
            question: &attempt.question,
            answer_text: &attempt.answer_text,
            answer_hash,
            assisted: attempt.assisted,
            elapsed_ms: attempt.elapsed_ms,
            previous_attempt_id: attempt.previous_attempt_id.as_deref(),
            review: &attempt.review,
            strokes: &attempt.strokes,
            created_at_utc: attempt.created_at_utc,
        });

        match commit_result {
            Ok((receipt, record)) => {
                let receipt_json = serde_json::to_string(&receipt).map_err(json_err)?;
                let done_ts = now_utc_ms();
                self.recall_tx(|tx| {
                    tx.execute(
                        "UPDATE recall_attempts
                         SET phase = 'saved', receipt_json = ?1, pending_verify_commit = 0,
                             revision = revision + 1, updated_at_utc = ?2
                         WHERE attempt_id = ?3",
                        params![receipt_json, done_ts, attempt_id],
                    )
                    .map_err(db_error)?;
                    // Clean redundant draft ink once confirmed Saved in Vault.
                    tx.execute(
                        "DELETE FROM recall_strokes WHERE attempt_id = ?1",
                        [attempt_id],
                    )
                    .map_err(db_error)?;
                    Ok(())
                })?;
                Ok((receipt, record))
            }
            Err(err) => {
                // Verify Vault receipt before reverting from Committing to Reviewing!
                let revert_ts = now_utc_ms();
                match vault.find_recall_receipt(&attempt.owner_page_id, attempt_id) {
                    Ok(Some(receipt)) => {
                        let receipt_json = serde_json::to_string(&receipt).map_err(json_err)?;
                        self.recall_tx(|tx| {
                            tx.execute(
                                "UPDATE recall_attempts
                                 SET phase = 'saved', receipt_json = ?1, pending_verify_commit = 0, updated_at_utc = ?2
                                 WHERE attempt_id = ?3",
                                params![receipt_json, revert_ts, attempt_id],
                            )
                            .map_err(db_error)?;
                            tx.execute(
                                "DELETE FROM recall_strokes WHERE attempt_id = ?1",
                                [attempt_id],
                            )
                            .map_err(db_error)?;
                            Ok(())
                        })?;
                    }
                    Ok(None) => {
                        let _ = self.recall_tx(|tx| {
                            tx.execute(
                                "UPDATE recall_attempts
                                 SET phase = 'reviewing', pending_verify_commit = 0, updated_at_utc = ?1
                                 WHERE attempt_id = ?2",
                                params![revert_ts, attempt_id],
                            )
                            .map_err(db_error)?;
                            Ok(())
                        });
                    }
                    Err(_) => {
                        let _ = self.recall_tx(|tx| {
                            tx.execute(
                                "UPDATE recall_attempts
                                 SET pending_verify_commit = 1, updated_at_utc = ?1
                                 WHERE attempt_id = ?2",
                                params![revert_ts, attempt_id],
                            )
                            .map_err(db_error)?;
                            Ok(())
                        });
                    }
                }
                Err(err)
            }
        }
    }

    pub fn discard_recall_draft(&self, attempt_id: &str) -> SaltResult<()> {
        self.recall_tx(|tx| {
            let Some(attempt) = read_attempt_row(tx, attempt_id, false)? else {
                return Ok(());
            };
            if attempt.phase == RecallPhase::Saved {
                return Err(SaltError::WorkflowConflict(
                    "Cannot discard an already saved recall; delete the history record instead"
                        .into(),
                ));
            }
            tx.execute(
                "DELETE FROM recall_strokes WHERE attempt_id = ?1",
                [attempt_id],
            )
            .map_err(db_error)?;
            tx.execute(
                "DELETE FROM recall_attempts WHERE attempt_id = ?1",
                [attempt_id],
            )
            .map_err(db_error)?;
            Ok(())
        })
    }

    #[cfg(test)]
    pub(crate) fn force_recall_phase_for_test(&self, attempt_id: &str, phase: RecallPhase) {
        let _ = self.recall_tx(|tx| {
            tx.execute(
                "UPDATE recall_attempts SET phase = ?1 WHERE attempt_id = ?2",
                params![phase.as_str(), attempt_id],
            )
            .map_err(db_error)?;
            Ok(())
        });
    }
}

fn record_to_attempt(
    record: RecallRecord,
    source_is_private: bool,
    strokes: Vec<PdfInkStrokeDto>,
) -> RecallAttempt {
    let receipt = RecallCommitReceipt {
        attempt_id: record.attempt_id.clone(),
        content_fingerprint: String::new(),
        page_id: record.owner_page_id.clone(),
        material_id: record.material_id.clone(),
        source_hash: record.source_hash.clone(),
        doc_id: record.doc_id.clone(),
        card_ids: record.card_ids.clone(),
        source_ref_ids: record.source_ref_ids.clone(),
        committed_at_utc: record.updated_at_utc,
    };
    RecallAttempt {
        attempt_id: record.attempt_id,
        owner_page_id: record.owner_page_id,
        material_id: record.material_id,
        source_hash: record.source_hash,
        source_is_private,
        scope: record.scope,
        question: record.question,
        timer_seconds: None,
        phase: RecallPhase::Saved,
        revision: 1,
        answer_text: record.answer_text,
        answer_hash: Some(record.answer_hash),
        assisted: record.assisted,
        elapsed_ms: record.elapsed_ms,
        previous_attempt_id: record.previous_attempt_id,
        evaluation: None,
        review: RecallReviewDraft {
            findings: record.accepted_findings,
            save_correction_doc: record.doc_id.is_some(),
            correction_doc_title: String::new(),
            correction_doc_body: String::new(),
            selected_cards: Vec::new(),
            notes: String::new(),
        },
        receipt: Some(receipt),
        strokes,
        pending_verify_commit: false,
        created_at_utc: record.created_at_utc,
        updated_at_utc: record.updated_at_utc,
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use salt_types::{
        PageMode, PageRange, PdfInkPoint, PdfInkStrokeInput, RecallCardDraft, RecallFinding,
        RecallFindingSource,
    };

    #[test]
    fn offline_recall_lifecycle_recovery_idempotency_privacy_and_canvas_copy() {
        let dir = std::env::temp_dir().join(format!("saltnote-recall-test-{}", new_ulid()));
        std::fs::create_dir_all(&dir).unwrap();
        let vault = VaultStore::open(&dir, Some("recall-dev".into())).unwrap();
        let store = WorkflowStore::open(&vault).unwrap();

        let page = vault
            .create_page("TCP Recall", PageMode::Study, false, vec![], "")
            .unwrap();
        let pdf_file = dir.join("tcp.pdf");
        std::fs::write(&pdf_file, b"%PDF-1.4\n%fake-tcp").unwrap();
        let mat = vault
            .import_page_material_from_file(
                &page.page_id,
                pdf_file.to_str().unwrap(),
                Some("TCP".into()),
                None,
                None,
                "",
            )
            .unwrap();
        let hash = mat.asset_hash.clone().unwrap();

        // 1. Start attempt covering pages 0..=2 (max 10 enforced!)
        let too_many = store.start_recall_attempt(
            &page.page_id,
            &mat.material_id,
            &hash,
            false,
            Some(20),
            RecallScope {
                page_ranges: vec![PageRange {
                    start_page: 0,
                    end_page: 10,
                }],
                ..Default::default()
            },
            "Too big".into(),
            None,
            None,
        );
        assert!(too_many.is_err());

        let attempt = store
            .start_recall_attempt(
                &page.page_id,
                &mat.material_id,
                &hash,
                false,
                Some(10),
                RecallScope {
                    page_ranges: vec![PageRange {
                        start_page: 0,
                        end_page: 2,
                    }],
                    ..Default::default()
                },
                "Draw sliding window and timeout retransmission".into(),
                Some(300),
                None,
            )
            .unwrap();
        assert_eq!(attempt.phase, RecallPhase::Answering);
        assert_eq!(attempt.revision, 1);

        // 2. Save text + append ink + erase one stroke + check revision conflicts
        let attempt = store
            .save_recall_answer(
                &attempt.attempt_id,
                &SaveRecallAnswerRequest {
                    expected_revision: 1,
                    answer_text: Some("Window slides on cumulative ACK.".into()),
                    elapsed_ms: Some(12_000),
                    assisted: Some(false),
                },
            )
            .unwrap();
        assert_eq!(attempt.revision, 2);
        // Stale revision fails!
        assert!(matches!(
            store.save_recall_answer(
                &attempt.attempt_id,
                &SaveRecallAnswerRequest {
                    expected_revision: 1,
                    answer_text: Some("stale".into()),
                    elapsed_ms: None,
                    assisted: None,
                },
            ),
            Err(SaltError::WorkflowConflict(_))
        ));

        let attempt = store
            .append_recall_ink(
                &attempt.attempt_id,
                &AppendRecallInkRequest {
                    expected_revision: 2,
                    strokes: vec![
                        PdfInkStrokeInput {
                            stroke_id: "s1".into(),
                            brush_kind: "pen".into(),
                            color_argb: 0xFF006B58,
                            base_width: 4.0,
                            coord_version: 1,
                            points: vec![
                                PdfInkPoint { x: 100.0, y: 100.0, pressure: 0.5, dt_ms: 0 },
                                PdfInkPoint { x: 250.0, y: 120.0, pressure: 0.5, dt_ms: 16 },
                            ],
                        },
                        PdfInkStrokeInput {
                            stroke_id: "s2".into(),
                            brush_kind: "pen".into(),
                            color_argb: 0xFF006B58,
                            base_width: 4.0,
                            coord_version: 1,
                            points: vec![
                                PdfInkPoint { x: 500.0, y: 500.0, pressure: 0.5, dt_ms: 0 },
                                PdfInkPoint { x: 600.0, y: 550.0, pressure: 0.5, dt_ms: 16 },
                            ],
                        },
                    ],
                },
            )
            .unwrap();
        assert_eq!(attempt.strokes.len(), 2);

        let attempt = store
            .erase_recall_ink(
                &attempt.attempt_id,
                &EraseRecallInkRequest {
                    expected_revision: attempt.revision,
                    stroke_ids: vec!["s2".into()],
                    x: None,
                    y: None,
                    radius: None,
                },
            )
            .unwrap();
        assert_eq!(attempt.strokes.len(), 1);
        assert_eq!(attempt.strokes[0].stroke_id, "s1");

        // Cache cleanup MUST NOT delete recall drafts!
        store.cleanup_material_cache(None, Some(0)).unwrap();
        assert_eq!(
            store
                .load_recall_attempt(&vault, &attempt.attempt_id, true)
                .unwrap()
                .strokes
                .len(),
            1
        );

        // 3. Reveal freezes answer; edits to answer or ink afterwards are rejected!
        let attempt = store
            .reveal_recall(
                &attempt.attempt_id,
                &RevealRecallRequest {
                    expected_revision: attempt.revision,
                    elapsed_ms: 25_000,
                    blank_acknowledged: false,
                },
            )
            .unwrap();
        assert_eq!(attempt.phase, RecallPhase::Revealed);
        assert!(attempt.answer_hash.is_some());
        assert!(matches!(
            store.save_recall_answer(
                &attempt.attempt_id,
                &SaveRecallAnswerRequest {
                    expected_revision: attempt.revision,
                    answer_text: Some("cheat".into()),
                    elapsed_ms: None,
                    assisted: None,
                },
            ),
            Err(SaltError::WorkflowConflict(_))
        ));

        // 4. Manual review edit + simulated crash during Evaluating -> recovers to Reviewing!
        let review_draft = RecallReviewDraft {
            findings: vec![
                RecallFinding {
                    finding_id: "f_missing_1".into(),
                    kind: RecallFindingKind::Missing,
                    source: RecallFindingSource::Manual,
                    evidence_ids: vec![],
                    evidence_page_index: Some(1),
                    evidence_ref_id: None,
                    evidence_excerpt: Some("Timeout triggers retransmission".into()),
                    evidence_anchor: None,
                    answer_parts: vec![],
                    explanation: "Forgot timeout retransmission rule.".into(),
                    correction: "Retransmit oldest unacked segment on RTO.".into(),
                    accepted: true,
                    card_draft: Some(RecallCardDraft {
                        front: "What happens when an ACK is lost in sliding window?".into(),
                        back: "Sender retransmits upon timeout.".into(),
                        selected: true,
                        source_ref_ids: vec![],
                        target_anchor: None,
                    }),
                },
                // Unaccepted suggestion MUST NOT enter Vault!
                RecallFinding {
                    finding_id: "f_ignored_2".into(),
                    kind: RecallFindingKind::Uncertain,
                    source: RecallFindingSource::AiAdopted,
                    evidence_ids: vec![],
                    evidence_page_index: Some(0),
                    evidence_ref_id: None,
                    evidence_excerpt: None,
                    evidence_anchor: None,
                    answer_parts: vec![],
                    explanation: "Ignored item".into(),
                    correction: String::new(),
                    accepted: false,
                    card_draft: None,
                },
            ],
            save_correction_doc: true,
            correction_doc_title: "Sliding Window Corrections".into(),
            correction_doc_body: "Remember RTO retransmission.".into(),
            selected_cards: vec![],
            notes: String::new(),
        };
        let attempt = store
            .update_recall_review(
                &attempt.attempt_id,
                &UpdateRecallReviewRequest {
                    expected_revision: attempt.revision,
                    review: review_draft,
                },
            )
            .unwrap();
        assert_eq!(attempt.phase, RecallPhase::Reviewing);

        // Simulate crash in Evaluating -> reopen WorkflowStore -> must recover to Reviewing (preserving manual findings)!
        store.force_recall_phase_for_test(&attempt.attempt_id, RecallPhase::Evaluating);
        drop(store);
        let store = WorkflowStore::open(&vault).unwrap();
        let recovered = store
            .load_recall_attempt(&vault, &attempt.attempt_id, true)
            .unwrap();
        assert_eq!(recovered.phase, RecallPhase::Reviewing);
        assert_eq!(recovered.review.findings.len(), 2);

        // 5. Commit once & retry idempotently -> identical receipt, 1 card, 1 doc, 0 ReviewLogs, 0 strokes in main canvas!
        let (receipt1, record1) = store
            .commit_recall_attempt(
                &vault,
                &recovered.attempt_id,
                &CommitRecallReviewRequest {
                    expected_revision: recovered.revision,
                    recheck_staged_path: None,
                },
                None,
            )
            .unwrap();
        assert_eq!(receipt1.card_ids.len(), 1);
        assert!(receipt1.doc_id.is_some());
        assert_eq!(record1.accepted_findings.len(), 1); // Unaccepted finding excluded!
        assert_eq!(record1.stroke_count, 1);

        let (receipt2, _) = store
            .commit_recall_attempt(
                &vault,
                &recovered.attempt_id,
                &CommitRecallReviewRequest {
                    expected_revision: recovered.revision,
                    recheck_staged_path: None,
                },
                None,
            )
            .unwrap();
        assert_eq!(receipt1, receipt2);

        let (_, logs) = vault.get_all_cards_and_logs();
        assert!(logs.is_empty(), "Commit recall must NEVER write ReviewLog!");
        let snap = vault.get_page_snapshot(&page.page_id).unwrap();
        assert!(
            snap.canvases[0].strokes.is_empty(),
            "Recall ink must NEVER pollute main page canvas!"
        );

        // 6. Copy recall ink to note canvas creates independent copy; deleting recall keeps cards & docs!
        let copied_canvas = vault
            .copy_recall_ink_to_canvas(&page.page_id, &recovered.attempt_id, Some("Editable Copy".into()))
            .unwrap();
        assert_eq!(copied_canvas.strokes.len(), 1);
        assert_eq!(
            vault.load_recall_ink(&page.page_id, &recovered.attempt_id).unwrap().len(),
            1
        );

        // Simulate Committing crash recovery when receipt EXISTS in Vault -> recovers to Saved!
        store.force_recall_phase_for_test(&recovered.attempt_id, RecallPhase::Committing);
        drop(store);
        let store = WorkflowStore::open(&vault).unwrap();
        let after_commit_crash = store
            .load_recall_attempt(&vault, &recovered.attempt_id, true)
            .unwrap();
        assert_eq!(after_commit_crash.phase, RecallPhase::Saved);
        assert_eq!(after_commit_crash.strokes.len(), 1); // Loaded on-demand from Vault!

        // Delete recall record -> tombstone only, card and correction doc remain!
        vault
            .delete_recall_record(&page.page_id, &recovered.attempt_id)
            .unwrap();
        assert!(vault
            .get_recall_record(&page.page_id, &recovered.attempt_id)
            .is_none());
        let snap_after = vault.get_page_snapshot(&page.page_id).unwrap();
        assert!(snap_after.cards.iter().any(|c| c.card_id == receipt1.card_ids[0] && !c.archived));
        assert!(snap_after.documents.iter().any(|d| Some(&d.doc_id) == receipt1.doc_id.as_ref() && !d.deleted));

        // 7. Private recall cannot commit to a public page!
        let priv_draft = store
            .start_recall_attempt(
                &page.page_id,
                &mat.material_id,
                &hash,
                true, // captured as private!
                Some(10),
                RecallScope {
                    page_ranges: vec![PageRange { start_page: 0, end_page: 0 }],
                    ..Default::default()
                },
                "Private Q".into(),
                None,
                None,
            )
            .unwrap();
        let priv_draft = store
            .reveal_recall(
                &priv_draft.attempt_id,
                &RevealRecallRequest {
                    expected_revision: priv_draft.revision,
                    elapsed_ms: 1_000,
                    blank_acknowledged: true,
                },
            )
            .unwrap();
        let err = store.commit_recall_attempt(
            &vault,
            &priv_draft.attempt_id,
            &CommitRecallReviewRequest {
                expected_revision: priv_draft.revision,
                recheck_staged_path: None,
            },
            None,
        );
        assert!(matches!(err, Err(SaltError::PrivacyBlocked { .. })));

        // Discard uncommitted draft succeeds cleanly!
        store.discard_recall_draft(&priv_draft.attempt_id).unwrap();
        assert!(store.load_recall_attempt(&vault, &priv_draft.attempt_id, false).is_err());

        let _ = std::fs::remove_dir_all(&dir);
    }
}
