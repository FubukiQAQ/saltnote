//! Local SQLite persistence, offline paper builder, closed-book attempt state machine,
//! optimistic concurrency, clock-rollback-safe timer, and crash recovery for Salt Exam (Section 4).
use crate::store::{db_error, WorkflowStore};
use rusqlite::{params, OptionalExtension, Transaction};
use salt_crdt::VaultStore;
use salt_types::{
    compute_exam_score_summary, grade_objective_item, new_ulid, normalize_exam_stem, now_utc_ms,
    sha256_hex, validate_exam_item_and_key, validate_study_id, ExamAnswer, ExamAnswerPatch,
    ExamAnsweringView, ExamAttempt, ExamEvidence, ExamGrade, ExamItem, ExamItemOrigin,
    ExamItemProgress, ExamItemType, ExamKey, ExamMode, ExamPaper,
    ExamPaperBuildRecipe, ExamPaperBuildResult, ExamPhase, ExamReceipt, ExamReviewCardDraft,
    ExamReviewDraft, ExamReviewPatch, ExamReviewView, ExamRubricPoint, PdfInkStrokeDto, SaltError,
    SaltResult, StudyGoalScope, MAX_EXAM_ITEMS, MAX_EXAM_TIME_LIMIT_S,
};
use std::collections::{BTreeMap, BTreeSet, HashMap, HashSet};

pub const EXAM_SCHEMA_SQL: &str = "
CREATE TABLE IF NOT EXISTS exam_papers (
    paper_id TEXT NOT NULL,
    revision INTEGER NOT NULL,
    title TEXT NOT NULL,
    paper_json TEXT NOT NULL,
    reusable INTEGER NOT NULL DEFAULT 0,
    created_at_utc INTEGER NOT NULL,
    updated_at_utc INTEGER NOT NULL,
    PRIMARY KEY (paper_id, revision)
);
CREATE TABLE IF NOT EXISTS exam_attempts (
    attempt_id TEXT PRIMARY KEY,
    paper_id TEXT NOT NULL,
    paper_version INTEGER NOT NULL,
    destination_page_id TEXT NOT NULL,
    goal_ids_json TEXT NOT NULL,
    task_instance_id TEXT,
    forked_from TEXT,
    mode TEXT NOT NULL,
    phase TEXT NOT NULL,
    revision INTEGER NOT NULL,
    started_at_utc INTEGER NOT NULL,
    deadline_utc INTEGER,
    elapsed_ms INTEGER NOT NULL DEFAULT 0,
    paused_at_utc INTEGER,
    active_item_id TEXT,
    assisted INTEGER NOT NULL DEFAULT 0,
    answer_fingerprint TEXT,
    submitted_at_utc INTEGER,
    updated_at_utc INTEGER NOT NULL,
    operation_id TEXT
);
CREATE UNIQUE INDEX IF NOT EXISTS exam_attempts_op_id
    ON exam_attempts(operation_id) WHERE operation_id IS NOT NULL;
CREATE TABLE IF NOT EXISTS exam_answers (
    attempt_id TEXT NOT NULL,
    item_id TEXT NOT NULL,
    selected_ids_json TEXT NOT NULL,
    text TEXT NOT NULL,
    flagged INTEGER NOT NULL DEFAULT 0,
    revision INTEGER NOT NULL DEFAULT 0,
    updated_at_utc INTEGER NOT NULL,
    PRIMARY KEY (attempt_id, item_id)
);
CREATE TABLE IF NOT EXISTS exam_strokes (
    attempt_id TEXT NOT NULL,
    item_id TEXT NOT NULL,
    stroke_id TEXT NOT NULL,
    stroke_json TEXT NOT NULL,
    created_at_utc INTEGER NOT NULL,
    PRIMARY KEY (attempt_id, item_id, stroke_id)
);
CREATE TABLE IF NOT EXISTS exam_grades (
    attempt_id TEXT NOT NULL,
    item_id TEXT NOT NULL,
    grade_json TEXT NOT NULL,
    PRIMARY KEY (attempt_id, item_id)
);
CREATE TABLE IF NOT EXISTS exam_review_drafts (
    attempt_id TEXT PRIMARY KEY,
    draft_json TEXT NOT NULL,
    updated_at_utc INTEGER NOT NULL
);
";

/// Deterministic SplitMix64 PRNG so seeded shuffling is identical across every OS/architecture.
struct SplitMix64(u64);
impl SplitMix64 {
    fn new(seed: u64) -> Self {
        Self(if seed == 0 { 0x9E37_79B9_7F4A_7C15 } else { seed })
    }
    fn next_u64(&mut self) -> u64 {
        self.0 = self.0.wrapping_add(0x9E37_79B9_7F4A_7C15);
        let mut z = self.0;
        z = (z ^ (z >> 30)).wrapping_mul(0xBF58_476D_1CE4_E5B9);
        z = (z ^ (z >> 27)).wrapping_mul(0x94D0_49BB_1331_11EB);
        z ^ (z >> 31)
    }
    fn shuffle<T>(&mut self, slice: &mut [T]) {
        if slice.len() < 2 {
            return;
        }
        for i in (1..slice.len()).rev() {
            let j = (self.next_u64() as usize) % (i + 1);
            slice.swap(i, j);
        }
    }
}

fn encode<T: serde::Serialize>(v: &T) -> SaltResult<String> {
    serde_json::to_string(v).map_err(|e| SaltError::Database(e.to_string()))
}

fn decode<T: serde::de::DeserializeOwned>(s: &str) -> SaltResult<T> {
    serde_json::from_str(s).map_err(|e| SaltError::Database(e.to_string()))
}

fn mode_to_str(mode: ExamMode) -> &'static str {
    match mode {
        ExamMode::QuickQuiz => "quick_quiz",
        ExamMode::TimedMock => "timed_mock",
        ExamMode::MistakeRetry => "mistake_retry",
        ExamMode::Custom => "custom",
    }
}

fn str_to_mode(s: &str) -> ExamMode {
    match s {
        "timed_mock" => ExamMode::TimedMock,
        "mistake_retry" => ExamMode::MistakeRetry,
        "custom" => ExamMode::Custom,
        _ => ExamMode::QuickQuiz,
    }
}

fn read_attempt_tx(tx: &Transaction<'_>, attempt_id: &str) -> SaltResult<ExamAttempt> {
    tx.query_row(
        "SELECT attempt_id, paper_id, paper_version, destination_page_id, goal_ids_json,
                task_instance_id, forked_from, mode, phase, revision, started_at_utc,
                deadline_utc, elapsed_ms, paused_at_utc, active_item_id, assisted,
                answer_fingerprint, submitted_at_utc, updated_at_utc
         FROM exam_attempts WHERE attempt_id = ?1",
        [attempt_id],
        |row| {
            let goal_ids_json: String = row.get(4)?;
            let mode_str: String = row.get(7)?;
            let phase_str: String = row.get(8)?;
            Ok(ExamAttempt {
                attempt_id: row.get(0)?,
                paper_id: row.get(1)?,
                paper_version: row.get::<_, i64>(2)?.max(1) as u64,
                destination_page_id: row.get(3)?,
                goal_ids: serde_json::from_str(&goal_ids_json).unwrap_or_default(),
                task_instance_id: row.get(5)?,
                forked_from: row.get(6)?,
                mode: str_to_mode(&mode_str),
                phase: ExamPhase::from_str_safe(&phase_str),
                revision: row.get::<_, i64>(9)?.max(0) as u64,
                started_at_utc: row.get(10)?,
                deadline_utc: row.get(11)?,
                elapsed_ms: row.get::<_, i64>(12)?.max(0) as u64,
                paused_at_utc: row.get(13)?,
                active_item_id: row.get(14)?,
                assisted: row.get::<_, i64>(15)? != 0,
                answer_fingerprint: row.get(16)?,
                submitted_at_utc: row.get(17)?,
                updated_at_utc: row.get(18)?,
            })
        },
    )
    .optional()
    .map_err(db_error)?
    .ok_or_else(|| SaltError::InvalidInput(format!("Exam attempt {attempt_id} not found")))
}

fn read_paper_tx(tx: &Transaction<'_>, paper_id: &str, version: Option<u64>) -> SaltResult<ExamPaper> {
    let raw: Option<String> = if let Some(v) = version {
        tx.query_row(
            "SELECT paper_json FROM exam_papers WHERE paper_id = ?1 AND revision = ?2",
            params![paper_id, v as i64],
            |r| r.get(0),
        )
        .optional()
        .map_err(db_error)?
    } else {
        tx.query_row(
            "SELECT paper_json FROM exam_papers WHERE paper_id = ?1 ORDER BY revision DESC LIMIT 1",
            [paper_id],
            |r| r.get(0),
        )
        .optional()
        .map_err(db_error)?
    };
    let json = raw.ok_or_else(|| SaltError::InvalidInput(format!("Exam paper {paper_id} not found")))?;
    decode(&json)
}

fn read_answers_tx(tx: &Transaction<'_>, attempt_id: &str) -> SaltResult<Vec<ExamAnswer>> {
    let mut stmt = tx
        .prepare(
            "SELECT item_id, selected_ids_json, text, flagged, revision
             FROM exam_answers WHERE attempt_id = ?1 ORDER BY item_id ASC",
        )
        .map_err(db_error)?;
    let rows = stmt
        .query_map([attempt_id], |row| {
            let item_id: String = row.get(0)?;
            let sel_json: String = row.get(1)?;
            let text: String = row.get(2)?;
            let flagged: i64 = row.get(3)?;
            let revision: i64 = row.get(4)?;
            Ok(ExamAnswer {
                attempt_id: attempt_id.to_string(),
                item_id,
                selected_ids: serde_json::from_str(&sel_json).unwrap_or_default(),
                text,
                ink_ids: Vec::new(),
                flagged: flagged != 0,
                revision: revision.max(0) as u64,
            })
        })
        .map_err(db_error)?;
    let mut answers: Vec<ExamAnswer> = rows.collect::<Result<_, _>>().map_err(db_error)?;
    for ans in &mut answers {
        let mut sstmt = tx
            .prepare(
                "SELECT stroke_id FROM exam_strokes
                 WHERE attempt_id = ?1 AND item_id = ?2
                 ORDER BY created_at_utc ASC, stroke_id ASC",
            )
            .map_err(db_error)?;
        let srows = sstmt
            .query_map(params![attempt_id, ans.item_id], |r| r.get::<_, String>(0))
            .map_err(db_error)?;
        ans.ink_ids = srows.collect::<Result<_, _>>().map_err(db_error)?;
    }
    Ok(answers)
}

fn read_strokes_for_item_tx(
    tx: &Transaction<'_>,
    attempt_id: &str,
    item_id: &str,
) -> SaltResult<Vec<PdfInkStrokeDto>> {
    let mut stmt = tx
        .prepare(
            "SELECT stroke_json FROM exam_strokes
             WHERE attempt_id = ?1 AND item_id = ?2
             ORDER BY created_at_utc ASC, stroke_id ASC",
        )
        .map_err(db_error)?;
    let rows = stmt
        .query_map(params![attempt_id, item_id], |r| r.get::<_, String>(0))
        .map_err(db_error)?;
    let mut strokes = Vec::new();
    for raw in rows {
        let s = raw.map_err(db_error)?;
        if let Ok(parsed) = serde_json::from_str::<PdfInkStrokeDto>(&s) {
            strokes.push(parsed);
        }
    }
    Ok(strokes)
}

fn read_all_strokes_tx(
    tx: &Transaction<'_>,
    attempt_id: &str,
) -> SaltResult<BTreeMap<String, Vec<PdfInkStrokeDto>>> {
    let mut stmt = tx
        .prepare(
            "SELECT item_id, stroke_json FROM exam_strokes
             WHERE attempt_id = ?1
             ORDER BY item_id ASC, created_at_utc ASC, stroke_id ASC",
        )
        .map_err(db_error)?;
    let rows = stmt
        .query_map([attempt_id], |r| {
            Ok((r.get::<_, String>(0)?, r.get::<_, String>(1)?))
        })
        .map_err(db_error)?;
    let mut map: BTreeMap<String, Vec<PdfInkStrokeDto>> = BTreeMap::new();
    for row in rows {
        let (item_id, raw) = row.map_err(db_error)?;
        if let Ok(parsed) = serde_json::from_str::<PdfInkStrokeDto>(&raw) {
            map.entry(item_id).or_default().push(parsed);
        }
    }
    Ok(map)
}

fn read_grades_tx(tx: &Transaction<'_>, attempt_id: &str) -> SaltResult<Vec<ExamGrade>> {
    let mut stmt = tx
        .prepare("SELECT grade_json FROM exam_grades WHERE attempt_id = ?1 ORDER BY item_id ASC")
        .map_err(db_error)?;
    let rows = stmt
        .query_map([attempt_id], |r| r.get::<_, String>(0))
        .map_err(db_error)?;
    let mut grades = Vec::new();
    for raw in rows {
        let s = raw.map_err(db_error)?;
        grades.push(decode(&s)?);
    }
    Ok(grades)
}

fn read_review_draft_tx(tx: &Transaction<'_>, attempt_id: &str) -> SaltResult<ExamReviewDraft> {
    let raw: Option<String> = tx
        .query_row(
            "SELECT draft_json FROM exam_review_drafts WHERE attempt_id = ?1",
            [attempt_id],
            |r| r.get(0),
        )
        .optional()
        .map_err(db_error)?;
    match raw {
        Some(s) => decode(&s),
        None => Ok(ExamReviewDraft::default()),
    }
}

fn freeze_and_auto_grade_tx(
    tx: &Transaction<'_>,
    attempt: &mut ExamAttempt,
    now: i64,
) -> SaltResult<()> {
    let paper = read_paper_tx(tx, &attempt.paper_id, Some(attempt.paper_version))?;
    let answers = read_answers_tx(tx, &attempt.attempt_id)?;
    let answer_map: HashMap<&str, &ExamAnswer> = answers
        .iter()
        .map(|a| (a.item_id.as_str(), a))
        .collect();
    let key_map: HashMap<&str, &ExamKey> = paper
        .keys
        .iter()
        .map(|k| (k.item_id.as_str(), k))
        .collect();
    let fp_bytes = serde_json::to_vec(&answers).unwrap_or_default();
    let answer_fp = sha256_hex(&fp_bytes);

    let mut default_draft = ExamReviewDraft {
        correction_title: format!("{} 复盘", paper.title),
        ..Default::default()
    };

    for item in &paper.items {
        let Some(key) = key_map.get(item.item_id.as_str()) else {
            continue;
        };
        let grade = grade_objective_item(item, key, answer_map.get(item.item_id.as_str()).copied());
        if grade.accepted && grade.awarded_points_milli.unwrap_or(0) < item.max_points_milli {
            default_draft.selected_mistake_item_ids.push(item.item_id.clone());
            let back = if !key.explanation.is_empty() {
                key.explanation.clone()
            } else if !key.accepted_answers.is_empty() {
                key.accepted_answers.join(" / ")
            } else {
                key.correct_option_ids
                    .iter()
                    .filter_map(|oid| item.options.iter().find(|o| &o.id == oid).map(|o| o.text.clone()))
                    .collect::<Vec<_>>()
                    .join("; ")
            };
            default_draft.card_drafts.push(ExamReviewCardDraft {
                draft_id: format!("cdraft_{}", item.item_id),
                item_id: item.item_id.clone(),
                front: item.prompt.clone(),
                back,
                selected: false,
                linked_card_id: item
                    .origin
                    .as_ref()
                    .filter(|o| o.source_kind == "card")
                    .map(|o| o.source_id.clone()),
                similar_card_ids: Vec::new(),
            });
        }
        tx.execute(
            "INSERT OR REPLACE INTO exam_grades (attempt_id, item_id, grade_json) VALUES (?1, ?2, ?3)",
            params![attempt.attempt_id, item.item_id, encode(&grade)?],
        )
        .map_err(db_error)?;
    }

    tx.execute(
        "INSERT OR REPLACE INTO exam_review_drafts (attempt_id, draft_json, updated_at_utc) VALUES (?1, ?2, ?3)",
        params![attempt.attempt_id, encode(&default_draft)?, now],
    )
    .map_err(db_error)?;

    attempt.phase = ExamPhase::Reviewing;
    attempt.answer_fingerprint = Some(answer_fp);
    attempt.submitted_at_utc = Some(now);
    attempt.revision += 1;
    attempt.updated_at_utc = now;
    tx.execute(
        "UPDATE exam_attempts
         SET phase = ?1, revision = ?2, answer_fingerprint = ?3, submitted_at_utc = ?4, updated_at_utc = ?5
         WHERE attempt_id = ?6",
        params![
            attempt.phase.as_str(),
            attempt.revision as i64,
            attempt.answer_fingerprint,
            attempt.submitted_at_utc,
            attempt.updated_at_utc,
            attempt.attempt_id
        ],
    )
    .map_err(db_error)?;
    Ok(())
}

/// Detects cloze pattern `{{answer}}` inside flashcard front/back to emit FillBlank items offline.
fn extract_cloze_answers(front: &str, back: &str) -> Option<(String, Vec<String>)> {
    let start = front.find("{{")?;
    let rest = &front[start + 2..];
    let end = rest.find("}}")?;
    let inside = rest[..end].trim();
    let answer = if inside.is_empty() { back.trim() } else { inside };
    if answer.is_empty() {
        return None;
    }
    let prompt = format!("{}_____{}", &front[..start], &rest[end + 2..]);
    Some((prompt, vec![answer.to_string()]))
}

impl WorkflowStore {
    /// Recovers interrupted/expired exam attempts cleanly on startup (Section 4.3).
    pub(crate) fn recover_exams(&self, vault: &VaultStore) -> SaltResult<()> {
        let now = now_utc_ms();
        self.transaction(|tx| {
            let mut stmt = tx
                .prepare(
                    "SELECT attempt_id FROM exam_attempts
                     WHERE phase IN ('answering', 'submitted', 'evaluating', 'committing')",
                )
                .map_err(db_error)?;
            let ids: Vec<String> = stmt
                .query_map([], |r| r.get(0))
                .map_err(db_error)?
                .collect::<Result<_, _>>()
                .map_err(db_error)?;
            for id in ids {
                let mut attempt = read_attempt_tx(tx, &id)?;
                match attempt.phase {
                    ExamPhase::Answering => {
                        if attempt.deadline_utc.is_some_and(|dl| now >= dl) {
                            freeze_and_auto_grade_tx(tx, &mut attempt, now)?;
                        }
                    }
                    ExamPhase::Submitted => {
                        freeze_and_auto_grade_tx(tx, &mut attempt, now)?;
                    }
                    ExamPhase::Evaluating => {
                        // Never auto-resend AI requests after restart; return to Reviewing.
                        attempt.phase = ExamPhase::Reviewing;
                        attempt.revision += 1;
                        attempt.updated_at_utc = now;
                        tx.execute(
                            "UPDATE exam_attempts SET phase = 'reviewing', revision = ?1, updated_at_utc = ?2 WHERE attempt_id = ?3",
                            params![attempt.revision as i64, now, attempt.attempt_id],
                        )
                        .map_err(db_error)?;
                    }
                    ExamPhase::Committing => {
                        // Query Vault receipt BEFORE deciding whether to mark Saved or return to Reviewing!
                        match vault.find_exam_receipt(&attempt.destination_page_id, &attempt.attempt_id) {
                            Ok(Some(_)) => {
                                attempt.phase = ExamPhase::Saved;
                                attempt.revision += 1;
                                attempt.updated_at_utc = now;
                                tx.execute(
                                    "UPDATE exam_attempts SET phase = 'saved', revision = ?1, updated_at_utc = ?2 WHERE attempt_id = ?3",
                                    params![attempt.revision as i64, now, attempt.attempt_id],
                                )
                                .map_err(db_error)?;
                            }
                            Ok(None) => {
                                attempt.phase = ExamPhase::Reviewing;
                                attempt.revision += 1;
                                attempt.updated_at_utc = now;
                                tx.execute(
                                    "UPDATE exam_attempts SET phase = 'reviewing', revision = ?1, updated_at_utc = ?2 WHERE attempt_id = ?3",
                                    params![attempt.revision as i64, now, attempt.attempt_id],
                                )
                                .map_err(db_error)?;
                            }
                            Err(_) => {
                                // Destination page missing or unreadable -> remain in Committing ("verifying")!
                            }
                        }
                    }
                    _ => {}
                }
            }
            Ok(())
        })
    }

    /// Builds an offline exam paper from Vault cards/mistakes/scopes with seeded deterministic shuffling.
    pub fn build_exam_paper(
        &self,
        vault: &VaultStore,
        recipe: &ExamPaperBuildRecipe,
        seed: u64,
    ) -> SaltResult<ExamPaperBuildResult> {
        let requested = (recipe.item_count as usize).clamp(1, MAX_EXAM_ITEMS);
        let time_limit_s = recipe
            .time_limit_s
            .map(|s| s.clamp(60, MAX_EXAM_TIME_LIMIT_S));
        let mut rng = SplitMix64::new(seed);

        let all_pages = vault.list_pages();
        let page_privacy: HashMap<String, bool> = all_pages
            .iter()
            .map(|p| (p.meta.page_id.clone(), p.meta.is_private))
            .collect();

        let mut seen_card_ids: HashSet<String> = HashSet::new();
        let mut seen_stems: HashSet<String> = HashSet::new();
        let mut merged_duplicate_stems: u32 = 0;

        let mut candidate_pairs: Vec<(ExamItem, ExamKey)> = Vec::new();
        let mut evidences: Vec<ExamEvidence> = Vec::new();
        let mut evidence_ids_seen: HashSet<String> = HashSet::new();

        // 1. If MistakeRetry mode (or explicit mistake_ids), pull original items from saved ExamRecords first.
        if !recipe.mistake_ids.is_empty() {
            let wanted: HashSet<&str> = recipe.mistake_ids.iter().map(String::as_str).collect();
            let all_events = vault.list_all_mistake_events();
            let mut target_origin_items: Vec<(String, String, String)> = Vec::new();
            let mut seen_mst = HashSet::new();
            for (ev, _) in all_events {
                if wanted.contains(ev.mistake_id.as_str()) && seen_mst.insert(ev.mistake_id.clone())
                {
                    target_origin_items.push((
                        ev.mistake_id,
                        ev.origin_attempt_id,
                        ev.item_id,
                    ));
                }
            }
            for (mst_id, orig_attempt_id, orig_item_id) in target_origin_items {
                for rec in vault.list_exam_records(None) {
                    if rec.attempt_id != orig_attempt_id {
                        continue;
                    }
                    if let (Some(orig_item), Some(orig_key)) = (
                        rec.items.iter().find(|i| i.item_id == orig_item_id),
                        rec.keys.iter().find(|k| k.item_id == orig_item_id),
                    ) {
                        let stem = normalize_exam_stem(&orig_item.prompt);
                        if !seen_stems.insert(stem) {
                            merged_duplicate_stems += 1;
                            continue;
                        }
                        let new_item_id = format!("item_{}", new_ulid());
                        let mut item = orig_item.clone();
                        item.item_id = new_item_id.clone();
                        item.origin = Some(ExamItemOrigin {
                            source_kind: "mistake".into(),
                            source_id: mst_id.clone(),
                            parent_item_id: Some(orig_item_id.clone()),
                        });
                        if !item.options.is_empty() {
                            rng.shuffle(&mut item.options);
                        }
                        let mut key = orig_key.clone();
                        key.item_id = new_item_id;
                        for ev in &rec.evidences {
                            if item.evidence_ids.contains(&ev.evidence_id)
                                && evidence_ids_seen.insert(ev.evidence_id.clone())
                            {
                                evidences.push(ev.clone());
                            }
                        }
                        candidate_pairs.push((item, key));
                    }
                }
            }
        }

        // 2. Collect cards matching scopes (or all active cards if scopes empty and not mistake-only).
        let (all_cards, _) = vault.get_all_cards_and_logs();
        let matching_pages: Option<HashSet<String>> = if recipe.scopes.is_empty() {
            None
        } else {
            let mut set = HashSet::new();
            for scope in &recipe.scopes {
                match scope {
                    StudyGoalScope::Page { page_id } => {
                        set.insert(page_id.clone());
                    }
                    StudyGoalScope::Tag { tag } => {
                        let norm = tag.trim().trim_start_matches('#').to_lowercase();
                        for p in &all_pages {
                            if p.meta
                                .tags
                                .iter()
                                .any(|t| t.trim().trim_start_matches('#').to_lowercase() == norm)
                            {
                                set.insert(p.meta.page_id.clone());
                            }
                        }
                    }
                    StudyGoalScope::Material { material_id, .. } => {
                        for m in vault.list_all_materials() {
                            if m.material.material_id == *material_id {
                                set.insert(m.material.page_id);
                            }
                        }
                    }
                }
            }
            Some(set)
        };

        let should_pull_cards = recipe.mode != ExamMode::MistakeRetry || candidate_pairs.is_empty();
        if should_pull_cards {
            for card in all_cards {
                if card.archived {
                    continue;
                }
                if let Some(allowed) = &matching_pages {
                    if !allowed.contains(&card.page_id) {
                        continue;
                    }
                }
                if !seen_card_ids.insert(card.card_id.clone()) {
                    continue;
                }
                let stem = normalize_exam_stem(&card.front);
                if !seen_stems.insert(stem) {
                    merged_duplicate_stems += 1;
                    continue;
                }
                let is_private = *page_privacy.get(&card.page_id).unwrap_or(&false);
                let src_refs = vault.get_card_material_sources(&card.page_id, &card.card_id);
                let primary_src = src_refs.first();
                let ev_id = format!("ev_card_{}", card.card_id);
                if evidence_ids_seen.insert(ev_id.clone()) {
                    evidences.push(ExamEvidence {
                        evidence_id: ev_id.clone(),
                        owner_page_id: card.page_id.clone(),
                        material_id: primary_src.map(|s| s.material_id.clone()),
                        source_hash: primary_src.map(|s| s.source_hash.clone()),
                        page_index: primary_src.map(|s| s.page_index),
                        ref_id: primary_src.map(|s| s.ref_id.clone()),
                        doc_id: None,
                        card_id: Some(card.card_id.clone()),
                        excerpt: Some(card.back.chars().take(240).collect()),
                        content_hash: sha256_hex(format!("{}\n{}", card.front, card.back).as_bytes()),
                        captured_private: is_private,
                    });
                }

                let item_id = format!("item_{}", new_ulid());
                let (item_type, prompt, accepted_answers, rubric) =
                    if let Some((cloze_prompt, answers)) = extract_cloze_answers(&card.front, &card.back) {
                        (ExamItemType::FillBlank, cloze_prompt, answers, Vec::new())
                    } else {
                        (
                            ExamItemType::ShortAnswer,
                            card.front.clone(),
                            vec![card.back.clone()],
                            vec![ExamRubricPoint {
                                point_id: "rp_core".into(),
                                description: card.back.chars().take(240).collect(),
                                max_points_milli: 20_000,
                            }],
                        )
                    };
                let item = ExamItem {
                    item_id: item_id.clone(),
                    item_type,
                    prompt,
                    options: Vec::new(),
                    max_points_milli: 20_000,
                    evidence_ids: vec![ev_id],
                    origin: Some(ExamItemOrigin {
                        source_kind: "card".into(),
                        source_id: card.card_id.clone(),
                        parent_item_id: None,
                    }),
                    fill_blank_config: None,
                };
                let key = ExamKey {
                    item_id,
                    accepted_answers,
                    correct_option_ids: Vec::new(),
                    rubric,
                    explanation: card.back.clone(),
                };
                candidate_pairs.push((item, key));
            }
        }

        let available_source_count = candidate_pairs.len() as u32;
        rng.shuffle(&mut candidate_pairs);
        candidate_pairs.truncate(requested);

        let shortfall_reason = if candidate_pairs.len() < requested {
            Some(format!(
                "Requested {} items, only {} unique source items available in scope",
                requested,
                candidate_pairs.len()
            ))
        } else {
            None
        };

        let mut items = Vec::with_capacity(candidate_pairs.len());
        let mut keys = Vec::with_capacity(candidate_pairs.len());
        for (item, key) in candidate_pairs {
            items.push(item);
            keys.push(key);
        }

        let now = now_utc_ms();
        let paper = ExamPaper {
            paper_id: format!("paper_{}", new_ulid()),
            revision: 1,
            title: if recipe.title.trim().is_empty() {
                "Salt Exam".into()
            } else {
                recipe.title.trim().to_string()
            },
            source_scope_json: encode(&recipe.scopes)?,
            seed,
            time_limit_s,
            items,
            keys,
            evidences,
            reusable: false,
            created_at_utc: now,
            updated_at_utc: now,
        };
        let saved = self.save_exam_paper(paper, None)?;
        Ok(ExamPaperBuildResult {
            paper: saved,
            available_source_count,
            requested_count: requested as u32,
            shortfall_reason,
            merged_duplicate_stems,
        })
    }

    pub fn save_exam_paper(
        &self,
        mut paper: ExamPaper,
        expected_revision: Option<u64>,
    ) -> SaltResult<ExamPaper> {
        if paper.paper_id.trim().is_empty() {
            paper.paper_id = format!("paper_{}", new_ulid());
        }
        validate_study_id(&paper.paper_id)?;
        if paper.title.trim().is_empty() {
            return Err(SaltError::InvalidInput("Exam paper title cannot be empty".into()));
        }
        if paper.items.len() > MAX_EXAM_ITEMS {
            return Err(SaltError::InvalidInput(format!(
                "Exam paper exceeds maximum of {MAX_EXAM_ITEMS} items"
            )));
        }
        if let Some(limit) = paper.time_limit_s {
            if limit == 0 || limit > MAX_EXAM_TIME_LIMIT_S {
                return Err(SaltError::InvalidInput(
                    "Exam time_limit_s must be in 1..=10800".into(),
                ));
            }
        }
        let allowed_ev: BTreeSet<String> = paper
            .evidences
            .iter()
            .map(|e| e.evidence_id.clone())
            .collect();
        let mut key_map: BTreeMap<String, ExamKey> = paper
            .keys
            .drain(..)
            .map(|k| (k.item_id.clone(), k))
            .collect();
        for item in &mut paper.items {
            let mut key = key_map.remove(&item.item_id).ok_or_else(|| {
                SaltError::InvalidStudyDraft(format!("Missing ExamKey for item {}", item.item_id))
            })?;
            validate_exam_item_and_key(item, &mut key, &allowed_ev)?;
            paper.keys.push(key);
        }

        let now = now_utc_ms();
        self.transaction(|tx| {
            let current_rev: Option<u64> = tx
                .query_row(
                    "SELECT MAX(revision) FROM exam_papers WHERE paper_id = ?1",
                    [&paper.paper_id],
                    |r| r.get::<_, Option<i64>>(0),
                )
                .map_err(db_error)?
                .map(|v| v.max(0) as u64);
            let next_rev = match (current_rev, expected_revision) {
                (Some(cur), Some(exp)) if cur != exp => {
                    return Err(SaltError::StaleRevision {
                        expected: exp,
                        actual: cur,
                        detail: format!("Exam paper {} was modified concurrently", paper.paper_id),
                    });
                }
                (Some(cur), _) => cur + 1,
                (None, Some(exp)) if exp != 0 => {
                    return Err(SaltError::StaleRevision {
                        expected: exp,
                        actual: 0,
                        detail: format!("Exam paper {} does not exist yet", paper.paper_id),
                    });
                }
                (None, _) => 1,
            };
            paper.revision = next_rev;
            if paper.created_at_utc <= 0 {
                paper.created_at_utc = now;
            }
            paper.updated_at_utc = now;
            tx.execute(
                "INSERT INTO exam_papers (paper_id, revision, title, paper_json, reusable, created_at_utc, updated_at_utc)
                 VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7)",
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
            Ok(paper)
        })
    }

    pub fn list_exam_papers(&self, reusable_only: bool) -> SaltResult<Vec<ExamPaper>> {
        self.transaction(|tx| {
            let sql = if reusable_only {
                "SELECT p.paper_json FROM exam_papers p
                 INNER JOIN (SELECT paper_id, MAX(revision) AS max_rev FROM exam_papers GROUP BY paper_id) m
                 ON p.paper_id = m.paper_id AND p.revision = m.max_rev
                 WHERE p.reusable = 1 ORDER BY p.updated_at_utc DESC"
            } else {
                "SELECT p.paper_json FROM exam_papers p
                 INNER JOIN (SELECT paper_id, MAX(revision) AS max_rev FROM exam_papers GROUP BY paper_id) m
                 ON p.paper_id = m.paper_id AND p.revision = m.max_rev
                 ORDER BY p.updated_at_utc DESC"
            };
            let mut stmt = tx.prepare(sql).map_err(db_error)?;
            let rows = stmt
                .query_map([], |r| r.get::<_, String>(0))
                .map_err(db_error)?;
            let mut papers = Vec::new();
            for raw in rows {
                papers.push(decode(&raw.map_err(db_error)?)?);
            }
            Ok(papers)
        })
    }

    pub fn get_exam_paper(&self, paper_id: &str, version: Option<u64>) -> SaltResult<ExamPaper> {
        self.transaction(|tx| read_paper_tx(tx, paper_id, version))
    }

    /// Starts a frozen exam attempt (idempotent by `operation_id`), returning closed-book view (NO keys!).
    #[allow(clippy::too_many_arguments)]
    pub fn start_exam(
        &self,
        paper_id: &str,
        paper_version: u64,
        destination_page_id: &str,
        mode: ExamMode,
        goal_ids: Vec<String>,
        task_instance_id: Option<String>,
        operation_id: &str,
    ) -> SaltResult<ExamAnsweringView> {
        validate_study_id(paper_id)?;
        validate_study_id(destination_page_id)?;
        if operation_id.trim().is_empty() {
            return Err(SaltError::InvalidInput("operation_id is required".into()));
        }
        let now = now_utc_ms();
        let attempt_id = self.transaction(|tx| {
            // Idempotency check by operation_id
            if let Some(existing_id) = tx
                .query_row(
                    "SELECT attempt_id FROM exam_attempts WHERE operation_id = ?1",
                    [operation_id],
                    |r| r.get::<_, String>(0),
                )
                .optional()
                .map_err(db_error)?
            {
                return Ok(existing_id);
            }

            let paper = read_paper_tx(tx, paper_id, Some(paper_version))?;
            if paper.items.is_empty() {
                return Err(SaltError::InvalidInput(
                    "Cannot start an exam paper with zero items".into(),
                ));
            }
            let attempt_id = format!("attempt_{}", new_ulid());
            let deadline_utc = if mode == ExamMode::TimedMock {
                paper
                    .time_limit_s
                    .map(|s| now.saturating_add((s as i64).saturating_mul(1000)))
            } else {
                None
            };
            let first_item = paper.items.first().map(|i| i.item_id.clone());
            tx.execute(
                "INSERT INTO exam_attempts (
                    attempt_id, paper_id, paper_version, destination_page_id, goal_ids_json,
                    task_instance_id, forked_from, mode, phase, revision, started_at_utc,
                    deadline_utc, elapsed_ms, paused_at_utc, active_item_id, assisted,
                    answer_fingerprint, submitted_at_utc, updated_at_utc, operation_id
                 ) VALUES (?1,?2,?3,?4,?5,?6,NULL,?7,'answering',1,?8,?9,0,NULL,?10,0,NULL,NULL,?8,?11)",
                params![
                    attempt_id,
                    paper.paper_id,
                    paper.revision as i64,
                    destination_page_id,
                    encode(&goal_ids)?,
                    task_instance_id,
                    mode_to_str(mode),
                    now,
                    deadline_utc,
                    first_item,
                    operation_id
                ],
            )
            .map_err(db_error)?;
            Ok(attempt_id)
        })?;
        self.load_exam_answering(&attempt_id, None)
    }

    pub fn list_exam_attempts(&self) -> SaltResult<Vec<ExamAttempt>> {
        self.transaction(|tx| {
            let mut stmt = tx
                .prepare("SELECT attempt_id FROM exam_attempts ORDER BY updated_at_utc DESC")
                .map_err(db_error)?;
            let ids: Vec<String> = stmt
                .query_map([], |r| r.get(0))
                .map_err(db_error)?
                .collect::<Result<_, _>>()
                .map_err(db_error)?;
            ids.into_iter().map(|id| read_attempt_tx(tx, &id)).collect()
        })
    }

    pub fn load_exam_answering(
        &self,
        attempt_id: &str,
        item_id: Option<&str>,
    ) -> SaltResult<ExamAnsweringView> {
        let now = now_utc_ms();
        self.transaction(|tx| {
            let mut attempt = read_attempt_tx(tx, attempt_id)?;
            // Auto-freeze if timed exam expired
            if attempt.phase == ExamPhase::Answering
                && attempt.deadline_utc.is_some_and(|dl| now >= dl)
            {
                freeze_and_auto_grade_tx(tx, &mut attempt, now)?;
            }
            let paper = read_paper_tx(tx, &attempt.paper_id, Some(attempt.paper_version))?;
            let answers = read_answers_tx(tx, attempt_id)?;
            let ans_map: HashMap<&str, &ExamAnswer> = answers
                .iter()
                .map(|a| (a.item_id.as_str(), a))
                .collect();

            let active_id = item_id
                .map(str::to_string)
                .or_else(|| attempt.active_item_id.clone())
                .or_else(|| paper.items.first().map(|i| i.item_id.clone()));

            let current_answer = active_id
                .as_deref()
                .and_then(|iid| ans_map.get(iid).copied().cloned());
            let current_strokes = match active_id.as_deref() {
                Some(iid) => read_strokes_for_item_tx(tx, attempt_id, iid)?,
                None => Vec::new(),
            };

            let mut unanswered_count = 0u32;
            let mut flagged_count = 0u32;
            let mut item_progress = Vec::with_capacity(paper.items.len());
            for item in &paper.items {
                let ans = ans_map.get(item.item_id.as_str()).copied();
                let answered = ans.is_some_and(|a| {
                    !a.selected_ids.is_empty() || !a.text.trim().is_empty() || !a.ink_ids.is_empty()
                });
                let flagged = ans.is_some_and(|a| a.flagged);
                if !answered {
                    unanswered_count += 1;
                }
                if flagged {
                    flagged_count += 1;
                }
                item_progress.push(ExamItemProgress {
                    item_id: item.item_id.clone(),
                    answered,
                    flagged,
                    stroke_count: ans.map(|a| a.ink_ids.len() as u32).unwrap_or(0),
                });
            }

            // Clock-rollback-safe remaining time: min(deadline - now, time_limit - elapsed_ms)
            let remaining_ms = match (attempt.deadline_utc, paper.time_limit_s) {
                (Some(dl), Some(limit_s)) => {
                    let by_wall = (dl - now).max(0) as u64;
                    let limit_ms = (limit_s as u64).saturating_mul(1000);
                    let by_elapsed = limit_ms.saturating_sub(attempt.elapsed_ms);
                    Some(by_wall.min(by_elapsed))
                }
                (Some(dl), None) => Some((dl - now).max(0) as u64),
                _ => None,
            };

            Ok(ExamAnsweringView {
                attempt,
                paper_title: paper.title,
                time_limit_s: paper.time_limit_s,
                items: paper.items, // Strictly NO keys!
                current_answer,
                current_strokes,
                item_progress,
                remaining_ms,
                unanswered_count,
                flagged_count,
            })
        })
    }

    pub fn save_exam_answer_patch(
        &self,
        attempt_id: &str,
        item_id: &str,
        _edit_id: &str,
        base_revision: u64,
        patch: ExamAnswerPatch,
    ) -> SaltResult<ExamAnsweringView> {
        let now = now_utc_ms();
        self.transaction(|tx| {
            let mut attempt = read_attempt_tx(tx, attempt_id)?;
            if attempt.phase != ExamPhase::Answering {
                return Err(SaltError::WorkflowConflict(
                    "Exam attempt is no longer accepting answers".into(),
                ));
            }
            if attempt.revision != base_revision {
                return Err(SaltError::StaleRevision {
                    expected: base_revision,
                    actual: attempt.revision,
                    detail: "Exam attempt revision changed concurrently".into(),
                });
            }
            let paper = read_paper_tx(tx, &attempt.paper_id, Some(attempt.paper_version))?;
            if !paper.items.iter().any(|i| i.item_id == item_id) {
                return Err(SaltError::InvalidInput(format!(
                    "Item {item_id} does not belong to this exam paper"
                )));
            }
            if patch.used_hint == Some(true) {
                if attempt.mode == ExamMode::TimedMock {
                    return Err(SaltError::InvalidInput(
                        "Hints are disabled in Timed Mock mode".into(),
                    ));
                }
                attempt.assisted = true;
            }

            let existing = read_answers_tx(tx, attempt_id)?
                .into_iter()
                .find(|a| a.item_id == item_id)
                .unwrap_or(ExamAnswer {
                    attempt_id: attempt_id.to_string(),
                    item_id: item_id.to_string(),
                    selected_ids: Vec::new(),
                    text: String::new(),
                    ink_ids: Vec::new(),
                    flagged: false,
                    revision: 0,
                });

            let next_selected = patch.selected_ids.unwrap_or(existing.selected_ids);
            let next_text = patch.text.unwrap_or(existing.text);
            let next_flagged = patch.flagged.unwrap_or(existing.flagged);
            let next_ans_rev = existing.revision + 1;

            tx.execute(
                "INSERT OR REPLACE INTO exam_answers (attempt_id, item_id, selected_ids_json, text, flagged, revision, updated_at_utc)
                 VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7)",
                params![
                    attempt_id,
                    item_id,
                    encode(&next_selected)?,
                    next_text,
                    i64::from(next_flagged),
                    next_ans_rev as i64,
                    now
                ],
            )
            .map_err(db_error)?;

            for rm_id in &patch.remove_stroke_ids {
                tx.execute(
                    "DELETE FROM exam_strokes WHERE attempt_id = ?1 AND item_id = ?2 AND stroke_id = ?3",
                    params![attempt_id, item_id, rm_id],
                )
                .map_err(db_error)?;
            }
            for stroke in &patch.add_strokes {
                tx.execute(
                    "INSERT OR REPLACE INTO exam_strokes (attempt_id, item_id, stroke_id, stroke_json, created_at_utc)
                     VALUES (?1, ?2, ?3, ?4, ?5)",
                    params![attempt_id, item_id, stroke.stroke_id, encode(stroke)?, stroke.created_at_utc],
                )
                .map_err(db_error)?;
            }

            // Monotonic lower bound on elapsed_ms (immune to wall-clock rollback!).
            let wall_elapsed = (now - attempt.started_at_utc).max(0) as u64;
            let delta_elapsed = attempt
                .elapsed_ms
                .saturating_add(patch.elapsed_ms_delta.unwrap_or(0));
            attempt.elapsed_ms = if attempt.mode == ExamMode::TimedMock {
                attempt.elapsed_ms.max(delta_elapsed).max(wall_elapsed)
            } else {
                attempt.elapsed_ms.max(delta_elapsed)
            };
            attempt.active_item_id = Some(item_id.to_string());
            attempt.revision += 1;
            attempt.updated_at_utc = now;
            tx.execute(
                "UPDATE exam_attempts
                 SET revision = ?1, elapsed_ms = ?2, active_item_id = ?3, assisted = ?4, updated_at_utc = ?5
                 WHERE attempt_id = ?6",
                params![
                    attempt.revision as i64,
                    attempt.elapsed_ms as i64,
                    attempt.active_item_id,
                    i64::from(attempt.assisted),
                    now,
                    attempt_id
                ],
            )
            .map_err(db_error)?;
            Ok(())
        })?;
        self.load_exam_answering(attempt_id, Some(item_id))
    }

    pub fn pause_or_resume_exam(&self, attempt_id: &str, pause: bool) -> SaltResult<ExamAttempt> {
        let now = now_utc_ms();
        self.transaction(|tx| {
            let mut attempt = read_attempt_tx(tx, attempt_id)?;
            if attempt.phase != ExamPhase::Answering {
                return Err(SaltError::WorkflowConflict("Exam is not in Answering phase".into()));
            }
            if attempt.mode == ExamMode::TimedMock {
                return Err(SaltError::InvalidInput(
                    "Timed Mock exams cannot be paused".into(),
                ));
            }
            attempt.paused_at_utc = if pause { Some(now) } else { None };
            attempt.revision += 1;
            attempt.updated_at_utc = now;
            tx.execute(
                "UPDATE exam_attempts SET paused_at_utc = ?1, revision = ?2, updated_at_utc = ?3 WHERE attempt_id = ?4",
                params![attempt.paused_at_utc, attempt.revision as i64, now, attempt_id],
            )
            .map_err(db_error)?;
            Ok(attempt)
        })
    }

    /// Freezes answers & auto-grades objective questions strictly ONCE using `expected_revision`.
    pub fn submit_exam(
        &self,
        attempt_id: &str,
        expected_revision: u64,
    ) -> SaltResult<ExamReviewView> {
        let now = now_utc_ms();
        self.transaction(|tx| {
            let mut attempt = read_attempt_tx(tx, attempt_id)?;
            if attempt.phase != ExamPhase::Answering {
                return Err(SaltError::WorkflowConflict(format!(
                    "Exam attempt already transitioned to {:?}",
                    attempt.phase
                )));
            }
            if attempt.revision != expected_revision {
                return Err(SaltError::StaleRevision {
                    expected: expected_revision,
                    actual: attempt.revision,
                    detail: "Exam attempt revision changed before submit".into(),
                });
            }
            freeze_and_auto_grade_tx(tx, &mut attempt, now)
        })?;
        self.load_exam_review_local(attempt_id, None)
    }

    pub fn load_exam_review(
        &self,
        vault: &VaultStore,
        attempt_id: &str,
    ) -> SaltResult<ExamReviewView> {
        let attempt = self.transaction(|tx| read_attempt_tx(tx, attempt_id))?;
        let receipt = vault
            .find_exam_receipt(&attempt.destination_page_id, attempt_id)
            .ok()
            .flatten();
        self.load_exam_review_local(attempt_id, receipt)
    }

    fn load_exam_review_local(
        &self,
        attempt_id: &str,
        receipt: Option<ExamReceipt>,
    ) -> SaltResult<ExamReviewView> {
        self.transaction(|tx| {
            let attempt = read_attempt_tx(tx, attempt_id)?;
            if matches!(attempt.phase, ExamPhase::Draft | ExamPhase::Ready | ExamPhase::Answering) {
                return Err(SaltError::WorkflowConflict(
                    "Exam review and answer keys are locked until submission".into(),
                ));
            }
            let paper = read_paper_tx(tx, &attempt.paper_id, Some(attempt.paper_version))?;
            let answers = read_answers_tx(tx, attempt_id)?;
            let grades = read_grades_tx(tx, attempt_id)?;
            let score_summary = compute_exam_score_summary(&paper.items, &grades)?;
            let review_draft = read_review_draft_tx(tx, attempt_id)?;
            Ok(ExamReviewView {
                attempt,
                paper,
                answers,
                grades,
                score_summary,
                review_draft,
                receipt,
            })
        })
    }

    pub fn update_exam_review(
        &self,
        attempt_id: &str,
        patch: ExamReviewPatch,
        expected_revision: u64,
    ) -> SaltResult<ExamReviewView> {
        let now = now_utc_ms();
        self.transaction(|tx| {
            let mut attempt = read_attempt_tx(tx, attempt_id)?;
            if attempt.phase != ExamPhase::Reviewing {
                return Err(SaltError::WorkflowConflict(
                    "Exam review can only be edited during Reviewing phase".into(),
                ));
            }
            if attempt.revision != expected_revision {
                return Err(SaltError::StaleRevision {
                    expected: expected_revision,
                    actual: attempt.revision,
                    detail: "Exam review revision changed concurrently".into(),
                });
            }
            let paper = read_paper_tx(tx, &attempt.paper_id, Some(attempt.paper_version))?;
            let mut grade_map: BTreeMap<String, ExamGrade> = read_grades_tx(tx, attempt_id)?
                .into_iter()
                .map(|g| (g.item_id.clone(), g))
                .collect();
            for g in patch.grades {
                grade_map.insert(g.item_id.clone(), g);
            }
            let merged: Vec<ExamGrade> = grade_map.values().cloned().collect();
            // Validate bounds & duplicate rubric marks BEFORE saving!
            let _ = compute_exam_score_summary(&paper.items, &merged)?;

            for g in &merged {
                tx.execute(
                    "INSERT OR REPLACE INTO exam_grades (attempt_id, item_id, grade_json) VALUES (?1, ?2, ?3)",
                    params![attempt_id, g.item_id, encode(g)?],
                )
                .map_err(db_error)?;
            }
            if let Some(draft) = patch.review_draft {
                tx.execute(
                    "INSERT OR REPLACE INTO exam_review_drafts (attempt_id, draft_json, updated_at_utc) VALUES (?1, ?2, ?3)",
                    params![attempt_id, encode(&draft)?, now],
                )
                .map_err(db_error)?;
            }
            attempt.revision += 1;
            attempt.updated_at_utc = now;
            tx.execute(
                "UPDATE exam_attempts SET revision = ?1, updated_at_utc = ?2 WHERE attempt_id = ?3",
                params![attempt.revision as i64, now, attempt_id],
            )
            .map_err(db_error)?;
            Ok(())
        })?;
        self.load_exam_review_local(attempt_id, None)
    }

    pub fn set_exam_phase(&self, attempt_id: &str, phase: ExamPhase) -> SaltResult<ExamAttempt> {
        let now = now_utc_ms();
        self.transaction(|tx| {
            let mut attempt = read_attempt_tx(tx, attempt_id)?;
            attempt.phase = phase;
            attempt.revision += 1;
            attempt.updated_at_utc = now;
            tx.execute(
                "UPDATE exam_attempts SET phase = ?1, revision = ?2, updated_at_utc = ?3 WHERE attempt_id = ?4",
                params![phase.as_str(), attempt.revision as i64, now, attempt_id],
            )
            .map_err(db_error)?;
            Ok(attempt)
        })
    }

    pub fn load_exam_commit_bundle(
        &self,
        attempt_id: &str,
        expected_revision: u64,
    ) -> SaltResult<(
        ExamAttempt,
        ExamPaper,
        Vec<ExamAnswer>,
        Vec<ExamGrade>,
        BTreeMap<String, Vec<PdfInkStrokeDto>>,
        ExamReviewDraft,
    )> {
        let now = now_utc_ms();
        self.transaction(|tx| {
            let mut attempt = read_attempt_tx(tx, attempt_id)?;
            if !matches!(attempt.phase, ExamPhase::Reviewing | ExamPhase::Committing | ExamPhase::Saved) {
                return Err(SaltError::WorkflowConflict(
                    "Exam must be in Reviewing phase before committing".into(),
                ));
            }
            if attempt.phase == ExamPhase::Reviewing && attempt.revision != expected_revision {
                return Err(SaltError::StaleRevision {
                    expected: expected_revision,
                    actual: attempt.revision,
                    detail: "Exam review changed before commit".into(),
                });
            }
            let paper = read_paper_tx(tx, &attempt.paper_id, Some(attempt.paper_version))?;
            let answers = read_answers_tx(tx, attempt_id)?;
            let grades = read_grades_tx(tx, attempt_id)?;
            let strokes = read_all_strokes_tx(tx, attempt_id)?;
            let draft = read_review_draft_tx(tx, attempt_id)?;

            if attempt.phase == ExamPhase::Reviewing {
                attempt.phase = ExamPhase::Committing;
                attempt.revision += 1;
                attempt.updated_at_utc = now;
                tx.execute(
                    "UPDATE exam_attempts SET phase = 'committing', revision = ?1, updated_at_utc = ?2 WHERE attempt_id = ?3",
                    params![attempt.revision as i64, now, attempt_id],
                )
                .map_err(db_error)?;
            }
            Ok((attempt, paper, answers, grades, strokes, draft))
        })
    }

    pub fn load_attempt_all_strokes(
        &self,
        attempt_id: &str,
    ) -> SaltResult<BTreeMap<String, Vec<PdfInkStrokeDto>>> {
        self.transaction(|tx| read_all_strokes_tx(tx, attempt_id))
    }

    pub fn abandon_exam_draft(&self, attempt_id: &str) -> SaltResult<()> {
        self.transaction(|tx| {
            let attempt = read_attempt_tx(tx, attempt_id)?;
            if matches!(attempt.phase, ExamPhase::Evaluating | ExamPhase::Committing | ExamPhase::Saved) {
                return Err(SaltError::WorkflowConflict(
                    "Cannot abandon an exam that is evaluating, committing, or saved".into(),
                ));
            }
            tx.execute("DELETE FROM exam_strokes WHERE attempt_id = ?1", [attempt_id]).map_err(db_error)?;
            tx.execute("DELETE FROM exam_answers WHERE attempt_id = ?1", [attempt_id]).map_err(db_error)?;
            tx.execute("DELETE FROM exam_grades WHERE attempt_id = ?1", [attempt_id]).map_err(db_error)?;
            tx.execute("DELETE FROM exam_review_drafts WHERE attempt_id = ?1", [attempt_id]).map_err(db_error)?;
            tx.execute("DELETE FROM exam_attempts WHERE attempt_id = ?1", [attempt_id]).map_err(db_error)?;
            Ok(())
        })
    }
}
