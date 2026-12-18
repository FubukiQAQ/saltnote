#![cfg(test)]

use crate::{PlatformSecretStore, SaltEngine, VaultRecoveryService};
use salt_types::{
    new_ulid, BackupOptions, DayWindow, ExamAnswerPatch, ExamCommitRequest, ExamFillBlankConfig,
    ExamItem, ExamItemType, ExamKey, ExamMode, ExamOption, ExamPaper, ExamReviewDraft,
    ExamReviewPatch, MistakeFilter, MistakeReason, PdfInkPoint, PdfInkStrokeDto, StudyGoal,
    StudyGoalScope, StudyGoalStatus,
};
use std::path::PathBuf;
use std::time::Instant;

struct BenchTempDir(PathBuf);
impl BenchTempDir {
    fn new(prefix: &str) -> Self {
        let dir = std::env::temp_dir().join(format!("saltnote-{prefix}-{}", new_ulid()));
        std::fs::create_dir_all(&dir).unwrap();
        Self(dir)
    }
    fn path(&self) -> &std::path::Path {
        &self.0
    }
}
impl Drop for BenchTempDir {
    fn drop(&mut self) {
        let _ = std::fs::remove_dir_all(&self.0);
    }
}

struct BenchEmptySecrets;
impl PlatformSecretStore for BenchEmptySecrets {
    fn get_secret(&self, _key_ref: String) -> Result<String, crate::FfiError> {
        Err(crate::FfiError::NotFound {
            detail: "no secret".into(),
        })
    }
}

fn p95(samples: &mut [f64]) -> f64 {
    samples.sort_by(|a, b| a.partial_cmp(b).unwrap_or(std::cmp::Ordering::Equal));
    let idx = ((samples.len() as f64) * 0.95).ceil() as usize;
    samples[idx.saturating_sub(1).min(samples.len() - 1)]
}

/// Section 12.4 RC Performance & Sync-Volume Benchmark:
/// - 10 Study Goals / 10,000 Flashcards / 1,000 Mistakes -> Planner & Mistake query P95
/// - 50-Item Salt Exam with 2,000 Handwriting Strokes -> Item switch & Submit/Auto-grade latency
/// - Encrypted Full Backup & Cold-Reopen Restore timing + Initial sync delta volume (< 64 MiB)
#[test]
#[ignore]
fn v10_rc_bench_10g_10kc_1km_50q_2ks_full() {
    let tmp = BenchTempDir::new("rc-bench");
    let vault_dir = tmp.path().join("vault");
    let backup_path = tmp.path().join("bench.saltbackup");
    let staging_dir = tmp.path().join("staging");
    std::fs::create_dir_all(&staging_dir).expect("mkdir staging");

    let engine = SaltEngine::open(
        vault_dir.to_string_lossy().into_owned(),
        "RC-Bench".into(),
        Box::new(BenchEmptySecrets),
    )
    .expect("open engine");

    // 1. Seed 10 pages, 10,000 cards (1,000/page), 10 study goals
    let t_seed = Instant::now();
    let mut page_ids = Vec::with_capacity(10);
    for p in 0..10 {
        let meta_json = engine
            .create_page(
                format!("Course Subject {p}"),
                "study".into(),
                false,
                serde_json::to_string(&vec![format!("subj{p}")]).unwrap(),
                format!("# Course {p}\n\nSummary notes for benchmark."),
            )
            .expect("create page");
        let meta: salt_types::PageMeta = serde_json::from_str(&meta_json).unwrap();
        page_ids.push(meta.page_id.clone());

        let now_ms = salt_types::now_utc_ms() - 60_000;
        for c in 0..1000 {
            let card = salt_types::FlashCard {
                card_id: format!("bench-card-{p}-{c:04}"),
                page_id: meta.page_id.clone(),
                anchor_halo_id: None,
                front: format!("Question {p}-{c}: core concept"),
                back: format!("Answer {p}-{c}: concise definition"),
                created_at_utc: now_ms,
                archived: false,
                card_kind: "standard".into(),
                hint_text: None,
                misconception_note: None,
            };
            engine.vault.upsert_card(&card).unwrap();
        }
        engine.intel.refresh_card_outputs(&engine.vault, &meta.page_id).unwrap();

        let goal = StudyGoal {
            goal_id: format!("bench-goal-{p}"),
            revision: 0,
            title: format!("Final Exam Goal {p}"),
            status: StudyGoalStatus::Active,
            start_date: "2026-12-01".into(),
            target_date: Some(format!("2026-12-{:02}", 20 + (p % 10))),
            zone_id: "UTC".into(),
            daily_minutes: 45,
            active_weekdays: vec![1, 2, 3, 4, 5, 6, 7],
            exam_schedule: vec![],
            scopes: vec![StudyGoalScope::Page {
                page_id: meta.page_id.clone(),
            }],
            policy: Default::default(),
            updated_at_utc: 0,
            updated_by_device_id: String::new(),
            parent_revision: None,
            conflict_candidates: vec![],
        };
        engine
            .save_study_goal_json(serde_json::to_string(&goal).unwrap(), None)
            .expect("save goal");
    }

    // 2. Seed 1,000 mistakes across the 10 pages (2 papers x 50 items per page)
    for (p_idx, pid) in page_ids.iter().enumerate() {
        for batch in 0..2 {
            let mut items = Vec::with_capacity(50);
            let mut keys = Vec::with_capacity(50);
            let mut selected_mistakes = Vec::with_capacity(50);
            let mut reasons = std::collections::BTreeMap::new();
            for q in 0..50 {
                let item_id = format!("m-p{p_idx}-b{batch}-q{q:02}");
                items.push(ExamItem {
                    item_id: item_id.clone(),
                    item_type: ExamItemType::SingleChoice,
                    prompt: format!("Benchmark mistake prompt p{p_idx} b{batch} q{q}"),
                    options: vec![
                        ExamOption { id: "a".into(), text: "Correct".into() },
                        ExamOption { id: "b".into(), text: "Wrong".into() },
                    ],
                    max_points_milli: 10_000,
                    evidence_ids: vec![],
                    origin: None,
                    fill_blank_config: None,
                });
                keys.push(ExamKey {
                    item_id: item_id.clone(),
                    accepted_answers: vec![],
                    correct_option_ids: vec!["a".into()],
                    rubric: vec![],
                    explanation: String::new(),
                });
                selected_mistakes.push(item_id.clone());
                reasons.insert(item_id, MistakeReason::ConceptUnclear);
            }
            let paper: ExamPaper = serde_json::from_str(
                &engine
                    .save_exam_paper_json(
                        serde_json::to_string(&ExamPaper {
                            paper_id: String::new(),
                            revision: 0,
                            title: format!("Mistake Seed Paper {p_idx}-{batch}"),
                            source_scope_json: "[]".into(),
                            seed: (p_idx * 10 + batch) as u64,
                            time_limit_s: None,
                            items,
                            keys,
                            evidences: vec![],
                            reusable: false,
                            created_at_utc: 0,
                            updated_at_utc: 0,
                        })
                        .unwrap(),
                        None,
                    )
                    .unwrap(),
            )
            .unwrap();
            let ans: salt_types::ExamAnsweringView = serde_json::from_str(
                &engine
                    .start_exam_json(
                        paper.paper_id.clone(),
                        paper.revision,
                        pid.clone(),
                        serde_json::to_string(&ExamMode::QuickQuiz).unwrap(),
                        serde_json::to_string(&vec![format!("bench-goal-{p_idx}")]).unwrap(),
                        None,
                        format!("seed-start-{p_idx}-{batch}"),
                    )
                    .unwrap(),
            )
            .unwrap();
            let sub: salt_types::ExamReviewView = serde_json::from_str(
                &engine
                    .submit_exam_json(ans.attempt.attempt_id.clone(), ans.attempt.revision)
                    .unwrap(),
            )
            .unwrap();
            let upd: salt_types::ExamReviewView = serde_json::from_str(
                &engine
                    .update_exam_review_json(
                        ans.attempt.attempt_id.clone(),
                        serde_json::to_string(&ExamReviewPatch {
                            grades: vec![],
                            review_draft: Some(ExamReviewDraft {
                                selected_mistake_item_ids: selected_mistakes.clone(),
                                mistake_reasons: reasons,
                                ..Default::default()
                            }),
                        })
                        .unwrap(),
                        sub.attempt.revision,
                    )
                    .unwrap(),
            )
            .unwrap();
            engine
                .commit_exam_review_json(
                    serde_json::to_string(&ExamCommitRequest {
                        attempt_id: ans.attempt.attempt_id,
                        expected_revision: upd.attempt.revision,
                        destination_page_id: pid.clone(),
                        selected_mistake_item_ids: selected_mistakes,
                        selected_card_draft_ids: vec![],
                        create_correction_document: false,
                    })
                    .unwrap(),
                    "2026-12-18".into(),
                )
                .expect("commit mistakes");
        }
    }
    println!("[RC-Bench] Seeded 10 goals, 10,000 cards, 1,000 mistakes in {:.1} ms", t_seed.elapsed().as_secs_f64() * 1000.0);

    // 3. Measure preview_day_plan P95 (20 iterations)
    let now_ms = salt_types::now_utc_ms();
    let window = DayWindow {
        local_date: "2026-12-18".into(),
        weekday: 5,
        zone_id: "UTC".into(),
        day_start_utc: now_ms - 3_600_000,
        day_end_utc: now_ms + 3_600_000,
        now_utc: now_ms,
    };
    let window_json = serde_json::to_string(&window).unwrap();
    let mut plan_samples = Vec::with_capacity(20);
    for _ in 0..20 {
        let t0 = Instant::now();
        let out = engine
            .preview_day_plan_json("[]".into(), window_json.clone(), Some(45 * 60))
            .expect("preview_day_plan");
        plan_samples.push(t0.elapsed().as_secs_f64() * 1000.0);
        assert!(out.contains("plan_fingerprint"));
    }
    let plan_p95 = p95(&mut plan_samples);
    println!("[RC-Bench] Planner preview_day_plan (10g/10kc/1km) P95: {:.2} ms (target < 200 ms)", plan_p95);

    // 4. Measure list_mistakes P95 (20 iterations)
    let filter_json = serde_json::to_string(&MistakeFilter {
        include_private: true,
        ..Default::default()
    })
    .unwrap();
    let mut mistake_samples = Vec::with_capacity(20);
    for _ in 0..20 {
        let t0 = Instant::now();
        let out = engine.list_mistakes_json(filter_json.clone()).expect("list_mistakes");
        mistake_samples.push(t0.elapsed().as_secs_f64() * 1000.0);
        let parsed: Vec<salt_types::MistakeSummary> = serde_json::from_str(&out).unwrap();
        assert_eq!(parsed.len(), 1000);
    }
    let mistake_p95 = p95(&mut mistake_samples);
    println!("[RC-Bench] Mistakes query list_mistakes (1,000 mistakes) P95: {:.2} ms (target < 150 ms)", mistake_p95);

    // 5. 50-item Exam with 2,000 handwriting strokes (40 strokes per item)
    let mut big_items = Vec::with_capacity(50);
    let mut big_keys = Vec::with_capacity(50);
    for q in 0..50 {
        let item_id = format!("big-q{q:02}");
        big_items.push(ExamItem {
            item_id: item_id.clone(),
            item_type: if q < 25 { ExamItemType::SingleChoice } else { ExamItemType::FillBlank },
            prompt: format!("50-item stress exam question #{q}"),
            options: if q < 25 {
                vec![ExamOption { id: "a".into(), text: "Option A".into() }, ExamOption { id: "b".into(), text: "Option B".into() }]
            } else {
                vec![]
            },
            max_points_milli: 20_000,
            evidence_ids: vec![],
            origin: None,
            fill_blank_config: if q >= 25 { Some(ExamFillBlankConfig::default()) } else { None },
        });
        big_keys.push(ExamKey {
            item_id,
            accepted_answers: if q >= 25 { vec!["42".into()] } else { vec![] },
            correct_option_ids: if q < 25 { vec!["a".into()] } else { vec![] },
            rubric: vec![],
            explanation: String::new(),
        });
    }
    let big_paper: ExamPaper = serde_json::from_str(
        &engine
            .save_exam_paper_json(
                serde_json::to_string(&ExamPaper {
                    paper_id: String::new(),
                    revision: 0,
                    title: "50-Item 2000-Stroke Benchmark".into(),
                    source_scope_json: "[]".into(),
                    seed: 99,
                    time_limit_s: Some(3600),
                    items: big_items,
                    keys: big_keys,
                    evidences: vec![],
                    reusable: true,
                    created_at_utc: 0,
                    updated_at_utc: 0,
                })
                .unwrap(),
                None,
            )
            .unwrap(),
    )
    .unwrap();
    let mut ans: salt_types::ExamAnsweringView = serde_json::from_str(
        &engine
            .start_exam_json(
                big_paper.paper_id.clone(),
                big_paper.revision,
                page_ids[0].clone(),
                serde_json::to_string(&ExamMode::TimedMock).unwrap(),
                "[]".into(),
                None,
                "big-exam-start".into(),
            )
            .unwrap(),
    )
    .unwrap();
    for q in 0..50 {
        let item_id = format!("big-q{q:02}");
        let strokes: Vec<PdfInkStrokeDto> = (0..40)
            .map(|s| PdfInkStrokeDto {
                stroke_id: format!("stk-{q}-{s}"),
                brush_kind: "pen".into(),
                color_argb: 0xFF1F2937,
                base_width: 3.0,
                coord_version: 1,
                points: vec![
                    PdfInkPoint { x: 10.0, y: 10.0 + s as f32, pressure: 0.5, dt_ms: 0 },
                    PdfInkPoint { x: 120.0, y: 14.0 + s as f32, pressure: 0.6, dt_ms: 12 },
                ],
                created_at_utc: now_ms,
            })
            .collect();
        let patch = ExamAnswerPatch {
            selected_ids: if q < 25 { Some(vec!["a".into()]) } else { None },
            text: if q >= 25 { Some("42".into()) } else { None },
            add_strokes: strokes,
            ..Default::default()
        };
        ans = serde_json::from_str(
            &engine
                .save_exam_answer_patch_json(
                    ans.attempt.attempt_id.clone(),
                    item_id,
                    format!("patch-{q}"),
                    ans.attempt.revision,
                    serde_json::to_string(&patch).unwrap(),
                )
                .unwrap(),
        )
        .unwrap();
    }

    let mut switch_samples = Vec::with_capacity(50);
    for q in 0..50 {
        let t0 = Instant::now();
        let loaded_json = engine
            .load_exam_answering_json(ans.attempt.attempt_id.clone(), Some(format!("big-q{q:02}")))
            .expect("switch item");
        switch_samples.push(t0.elapsed().as_secs_f64() * 1000.0);
        let loaded: salt_types::ExamAnsweringView = serde_json::from_str(&loaded_json).unwrap();
        assert_eq!(loaded.current_strokes.len(), 40);
    }
    let switch_p95 = p95(&mut switch_samples);
    println!("[RC-Bench] 50-item/2000-stroke Exam item switch P95: {:.2} ms (target < 80 ms)", switch_p95);

    let t_submit = Instant::now();
    let submitted: salt_types::ExamReviewView = serde_json::from_str(
        &engine
            .submit_exam_json(ans.attempt.attempt_id.clone(), ans.attempt.revision)
            .expect("submit 50-item exam"),
    )
    .unwrap();
    let submit_ms = t_submit.elapsed().as_secs_f64() * 1000.0;
    assert_eq!(submitted.score_summary.percentage_x100, Some(10_000));
    println!("[RC-Bench] 50-item objective auto-grade + submit: {:.2} ms (target < 150 ms)", submit_ms);

    // 6. Measure initial sync delta volume (< 64 MiB) and Encrypted Full Backup + Cold-Reopen Restore
    engine.flush_deltas().expect("flush deltas");
    let deltas_dir = vault_dir.join(".saltnote").join("sync").join("deltas");
    let mut delta_bytes: u64 = 0;
    if deltas_dir.is_dir() {
        for entry in std::fs::read_dir(&deltas_dir).unwrap().flatten() {
            if let Ok(md) = entry.metadata() {
                delta_bytes += md.len();
            }
        }
    }
    println!(
        "[RC-Bench] Initial sync Loro delta volume (10g/10kc/1km): {:.2} MiB ({} bytes, target < 64 MiB)",
        delta_bytes as f64 / (1024.0 * 1024.0),
        delta_bytes
    );

    let t_backup = Instant::now();
    let backup_json = engine
        .create_backup_json(
            backup_path.to_string_lossy().into_owned(),
            serde_json::to_string(&BackupOptions {
                encrypt: true,
                compress: true,
                ..Default::default()
            })
            .unwrap(),
            Some("rc-bench-passphrase".into()),
        )
        .expect("create backup");
    let backup_ms = t_backup.elapsed().as_secs_f64() * 1000.0;
    let backup_res: salt_types::BackupResult = serde_json::from_str(&backup_json).unwrap();
    drop(engine);

    let recovery = VaultRecoveryService::new();
    let t_restore = Instant::now();
    let stage_json = recovery
        .stage_restore_json(
            backup_path.to_string_lossy().into_owned(),
            Some("rc-bench-passphrase".into()),
            staging_dir.to_string_lossy().into_owned(),
            "RC-Restored".into(),
        )
        .expect("stage restore");
    let restore_ms = t_restore.elapsed().as_secs_f64() * 1000.0;
    let staged: salt_types::RestoreStageResult = serde_json::from_str(&stage_json).unwrap();
    assert!(staged.cold_reopen_verified);
    assert!(staged.root_hash_matched);

    println!(
        "[RC-Bench] Encrypted backup ({:.2} MiB)={:.1} ms, Cold-reopen staged restore={:.1} ms",
        backup_res.archive_size_bytes as f64 / (1024.0 * 1024.0),
        backup_ms,
        restore_ms
    );

    assert!(plan_p95 < 200.0, "Planner P95 exceeded 200ms: {plan_p95}");
    assert!(mistake_p95 < 150.0, "Mistake query P95 exceeded 150ms: {mistake_p95}");
    assert!(switch_p95 < 80.0, "Exam item switch P95 exceeded 80ms: {switch_p95}");
    assert!(submit_ms < 150.0, "Exam submit/auto-grade exceeded 150ms: {submit_ms}");
    assert!(delta_bytes < 64 * 1024 * 1024, "Sync delta volume exceeded 64 MiB: {delta_bytes}");
}
