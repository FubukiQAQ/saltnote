use super::*;
use lopdf::{
    content::{Content, Operation},
    dictionary, Document, Object, Stream,
};
use salt_types::{
    AppendRecallInkRequest, ApplyPdfAnnotationRequest, CommitMaterialExcerptRequest,
    CommitRecallReviewRequest, ListMaterialBacklinksRequest, ListMaterialBacklinksResult,
    ListRecallsRequest, ListRecallsResult, MaterialAtlasRequest, MaterialAtlasSummary,
    MaterialCitationResult, MaterialSourceStatus, NormalizedRect, PageGeometry, PageRange,
    PdfAnchorInput, PdfAnnotationKind, PdfInkPoint, PdfInkStrokeInput, PdfPageOverlayDto,
    PdfPageReadResult, ReaderBookmark, ReaderPrefs, ReaderSession, ReaderViewportPrefs,
    RecallCardDraft, RecallFinding, RecallFindingKind, RecallFindingSource, RecallReviewDraft,
    RecallScope, ResolvedMaterialSource, RevealRecallRequest, SaveRecallAnswerRequest,
    StartRecallRequest, UpdateRecallReviewRequest,
};
use std::fs;
use std::io::Write;
use std::path::{Path, PathBuf};
use std::time::Instant;

const P2P_MAX_PACKET_LORO_BYTES: usize = 64 * 1024 * 1024;

struct BenchTempDir(PathBuf);

impl BenchTempDir {
    fn new(prefix: &str) -> Self {
        let dir = std::env::temp_dir().join(format!("saltnote-{prefix}-{}", new_ulid()));
        fs::create_dir_all(&dir).unwrap();
        Self(dir)
    }
}

impl Drop for BenchTempDir {
    fn drop(&mut self) {
        let _ = fs::remove_dir_all(&self.0);
    }
}

struct BenchSecrets;
impl PlatformSecretStore for BenchSecrets {
    fn get_secret(&self, _key_ref: String) -> Result<String, FfiError> {
        Ok("bench-secret".into())
    }
}

fn open_bench_engine(vault_dir: &Path, device_name: &str) -> Arc<SaltEngine> {
    fs::create_dir_all(vault_dir).unwrap();
    SaltEngine::open(
        vault_dir.to_string_lossy().to_string(),
        device_name.to_string(),
        Box::new(BenchSecrets),
    )
    .unwrap()
}

fn write_synthetic_textbook_pdf(path: &Path, page_count: u32, target_min_bytes: usize) {
    let mut doc = Document::with_version("1.5");
    let pages_id = doc.new_object_id();
    let font_id = doc.add_object(dictionary! {
        "Type" => "Font",
        "Subtype" => "Type1",
        "BaseFont" => "Helvetica",
    });
    let resources_id = doc.add_object(dictionary! {
        "Font" => dictionary! { "F1" => font_id },
    });

    let mut page_ids = Vec::with_capacity(page_count as usize);
    for idx in 0..page_count {
        let pno = idx + 1;
        let line1 = format!(
            "Chapter {} Section {}.1: Computer Networks Sliding Window Protocol Page {}",
            (idx / 30) + 1,
            (idx % 30) + 1,
            pno
        );
        let line2 = format!(
            "TCP congestion control manages cwnd and ssthresh across round trip times on page {}.",
            pno
        );
        let line3 = format!(
            "Retransmission timeout triggers when cumulative acknowledgments fail to advance for segment {}.",
            pno
        );
        let content = Content {
            operations: vec![
                Operation::new("BT", vec![]),
                Operation::new("Tf", vec!["F1".into(), 12.into()]),
                Operation::new("Td", vec![54.into(), 720.into()]),
                Operation::new("Tj", vec![Object::string_literal(line1)]),
                Operation::new("Td", vec![0.into(), (-22).into()]),
                Operation::new("Tj", vec![Object::string_literal(line2)]),
                Operation::new("Td", vec![0.into(), (-22).into()]),
                Operation::new("Tj", vec![Object::string_literal(line3)]),
                Operation::new("ET", vec![]),
            ],
        };
        let content_id = doc.add_object(Stream::new(dictionary! {}, content.encode().unwrap()));
        let page_id = doc.add_object(dictionary! {
            "Type" => "Page",
            "Parent" => pages_id,
            "MediaBox" => vec![0.into(), 0.into(), 612.into(), 792.into()],
            "Resources" => resources_id,
            "Contents" => content_id,
        });
        page_ids.push(page_id.into());
    }

    doc.objects.insert(
        pages_id,
        Object::Dictionary(dictionary! {
            "Type" => "Pages",
            "Kids" => page_ids,
            "Count" => page_count as i64,
        }),
    );

    let mut padded_id_list = Vec::new();
    let chunk_size = 2 * 1024 * 1024;
    let mut remaining = target_min_bytes;
    let pattern: Vec<u8> = (0..chunk_size).map(|i| b'A' + (i % 26) as u8).collect();
    while remaining > 0 {
        let take = remaining.min(chunk_size);
        let stream_id = doc.add_object(Stream::new(dictionary! {}, pattern[..take].to_vec()));
        padded_id_list.push(stream_id.into());
        remaining -= take;
    }

    let catalog_id = doc.add_object(dictionary! {
        "Type" => "Catalog",
        "Pages" => pages_id,
        "SaltBenchBlobs" => padded_id_list,
    });
    doc.trailer.set("Root", catalog_id);
    doc.save(path).unwrap();
}

fn make_ink_stroke(
    stroke_id: &str,
    geometry: PageGeometry,
    seed: usize,
    point_count: usize,
) -> PdfInkStrokeInput {
    let mut points = Vec::with_capacity(point_count);
    let base_x = 40.0 + ((seed * 37) % 900) as f32;
    let base_y = 60.0 + ((seed * 53) % 1200) as f32;
    for i in 0..point_count {
        let x = (base_x + (i as f32) * 3.5 + ((seed + i) % 5) as f32)
            .clamp(2.0, geometry.logical_width - 2.0);
        let y = (base_y + ((i as f32) * 0.4).sin() * 14.0 + (i as f32) * 1.2)
            .clamp(2.0, geometry.logical_height - 2.0);
        points.push(PdfInkPoint {
            x,
            y,
            pressure: 0.45 + ((i % 5) as f32) * 0.08,
            dt_ms: if i == 0 { 0 } else { 12 },
        });
    }
    PdfInkStrokeInput {
        stroke_id: stroke_id.into(),
        brush_kind: "pen".into(),
        color_argb: 0xFF1F2937,
        base_width: 2.5,
        coord_version: geometry.coord_version,
        points,
    }
}

fn make_recall_stroke(stroke_id: &str, seed: usize, point_count: usize) -> PdfInkStrokeInput {
    let mut points = Vec::with_capacity(point_count);
    let base_x = 40.0 + ((seed * 29) % 1000) as f32;
    let base_y = 40.0 + ((seed * 41) % 700) as f32;
    for i in 0..point_count {
        points.push(PdfInkPoint {
            x: (base_x + (i as f32) * 4.0).clamp(4.0, 1580.0),
            y: (base_y + ((i as f32) * 0.5).cos() * 12.0 + (i as f32) * 1.1).clamp(4.0, 980.0),
            pressure: 0.6,
            dt_ms: if i == 0 { 0 } else { 14 },
        });
    }
    PdfInkStrokeInput {
        stroke_id: stroke_id.into(),
        brush_kind: "pen".into(),
        color_argb: 0xFF1D4ED8,
        base_width: 2.6,
        coord_version: 1,
        points,
    }
}

fn percentile_ms(samples_ms: &mut [f64], p: f64) -> f64 {
    samples_ms.sort_by(|a, b| a.total_cmp(b));
    let idx = ((samples_ms.len() as f64 - 1.0) * p).round() as usize;
    samples_ms[idx.min(samples_ms.len() - 1)]
}

#[test]
fn v08_two_device_sync_convergence_isolation_and_local_link_missing() {
    let tmp = BenchTempDir::new("v08-sync");
    let vault_a = tmp.0.join("vault_a");
    let vault_b = tmp.0.join("vault_b");
    let asset_pdf = tmp.0.join("network_textbook.pdf");
    let local_pdf = tmp.0.join("local_only_notes.pdf");
    write_synthetic_textbook_pdf(&asset_pdf, 5, 0);
    write_synthetic_textbook_pdf(&local_pdf, 3, 0);

    let dev_a = open_bench_engine(&vault_a, "Device-A");
    let dev_b = open_bench_engine(&vault_b, "Device-B");

    // 1. Device A creates a study page with 1 VaultAsset PDF + 1 LocalLink PDF.
    let page = dev_a
        .vault
        .create_page("Computer Networks", PageMode::Study, false, vec![], "")
        .unwrap();
    let mat_asset = dev_a
        .vault
        .import_page_material_from_file(
            &page.page_id,
            &asset_pdf.to_string_lossy(),
            Some("Networks PDF".into()),
            None,
            Some("application/pdf".into()),
            "",
        )
        .unwrap();
    let mat_local = dev_a
        .vault
        .add_page_material_local_link(
            &page.page_id,
            Some("Local-Only PDF".into()),
            "local_only_notes.pdf",
            "pdf",
            Some("application/pdf".into()),
            fs::metadata(&local_pdf).unwrap().len(),
            &local_pdf.to_string_lossy(),
            "",
        )
        .unwrap();

    // Open reader on VaultAsset PDF -> create annotations, ink, excerpt+card, local prefs, 1 committed recall, 1 local draft!
    let sess_a: ReaderSession = serde_json::from_str(
        &dev_a
            .open_pdf_reader_json(mat_asset.material_id.clone(), None, None)
            .unwrap(),
    )
    .unwrap();
    let read_p0: PdfPageReadResult = serde_json::from_str(
        &dev_a
            .read_pdf_page_json(sess_a.session_id.clone(), 0)
            .unwrap(),
    )
    .unwrap();
    let geom = read_p0.geometry;

    // Save local-only reader prefs (MUST NOT sync to Device B!)
    dev_a
        .save_reader_prefs_json(
            sess_a.session_id.clone(),
            serde_json::to_string(&ReaderPrefs {
                viewport: ReaderViewportPrefs {
                    page_index: 2,
                    zoom: 2.25,
                    center_x: 0.4,
                    center_y: 0.6,
                },
                bookmarks: vec![ReaderBookmark {
                    page_index: 0,
                    label: "Device-A Local Bookmark".into(),
                }],
                named_ranges: vec![],
            })
            .unwrap(),
        )
        .unwrap();

    // Create region annotation (to be deleted on A while edited on B offline) + sticky note
    dev_a
        .apply_pdf_annotation_json(
            sess_a.session_id.clone(),
            0,
            "op_reg_1".into(),
            serde_json::to_string(&ApplyPdfAnnotationRequest::Create {
                annotation_id: Some("ann_region_1".into()),
                anchor: PdfAnchorInput::Region {
                    page_index: 0,
                    rect: NormalizedRect {
                        x0: 0.1,
                        y0: 0.1,
                        x1: 0.5,
                        y1: 0.3,
                    },
                    geometry: geom,
                    label: Some("Flow diagram".into()),
                },
                kind: PdfAnnotationKind::RegionBox,
                color_argb: 0xFF2A9D8F,
                note_text: "Initial region note".into(),
            })
            .unwrap(),
        )
        .unwrap();
    dev_a
        .apply_pdf_annotation_json(
            sess_a.session_id.clone(),
            0,
            "op_sticky_1".into(),
            serde_json::to_string(&ApplyPdfAnnotationRequest::Create {
                annotation_id: Some("ann_sticky_1".into()),
                anchor: PdfAnchorInput::Page {
                    page_index: 0,
                    label: Some("Page 1 summary".into()),
                },
                kind: PdfAnnotationKind::StickyNote,
                color_argb: 0xFFF5C242,
                note_text: "Device A sticky note".into(),
            })
            .unwrap(),
        )
        .unwrap();
    dev_a
        .append_pdf_ink_json(
            sess_a.session_id.clone(),
            0,
            "op_ink_1".into(),
            serde_json::to_string(&vec![make_ink_stroke("stk_a1", geom, 1, 16)]).unwrap(),
        )
        .unwrap();

    // Create excerpt card on VaultAsset PDF AND a citation on LocalLink PDF (for missing-file excerpt test on B)
    let para0 = &read_p0.page_text.paragraphs[0];
    dev_a
        .commit_material_excerpt_json(
            sess_a.session_id.clone(),
            "op_excerpt_1".into(),
            serde_json::to_string(&CommitMaterialExcerptRequest {
                anchor: PdfAnchorInput::Paragraph {
                    page_index: 0,
                    paragraph_id: para0.paragraph_id.clone(),
                    excerpt: para0.text.clone(),
                    extractor_version: 1,
                    paragraph_hash: salt_types::pdf_paragraph_hash(&para0.text),
                },
                create_excerpt_doc: false,
                excerpt_title: None,
                excerpt_body_markdown: None,
                flashcards: vec![salt_types::ManualFlashcardInput {
                    front: "What does TCP congestion control manage?".into(),
                    back: "cwnd and ssthresh across RTTs".into(),
                }],
            })
            .unwrap(),
            None,
        )
        .unwrap();

    let sess_local: ReaderSession = serde_json::from_str(
        &dev_a
            .open_pdf_reader_json(mat_local.material_id.clone(), None, None)
            .unwrap(),
    )
    .unwrap();
    let local_p0: PdfPageReadResult = serde_json::from_str(
        &dev_a
            .read_pdf_page_json(sess_local.session_id.clone(), 0)
            .unwrap(),
    )
    .unwrap();
    let local_cit_json = dev_a
        .create_material_citation_json(
            sess_local.session_id.clone(),
            "op_local_cit".into(),
            serde_json::to_string(&salt_types::CreateMaterialCitationRequest {
                anchor: PdfAnchorInput::Paragraph {
                    page_index: 0,
                    paragraph_id: local_p0.page_text.paragraphs[0].paragraph_id.clone(),
                    excerpt: local_p0.page_text.paragraphs[0].text.clone(),
                    extractor_version: 1,
                    paragraph_hash: salt_types::pdf_paragraph_hash(
                        &local_p0.page_text.paragraphs[0].text,
                    ),
                },
                custom_label: Some("Local Excerpt".into()),
            })
            .unwrap(),
            None,
        )
        .unwrap();
    let local_cit: MaterialCitationResult = serde_json::from_str(&local_cit_json).unwrap();
    dev_a.close_pdf_reader(sess_local.session_id).unwrap();

    // Commit 1 Blank Recall on Device A + leave a 2nd uncommitted local draft on Device A!
    let r1: salt_types::RecallAttempt = serde_json::from_str(
        &dev_a
            .start_recall_json(
                serde_json::to_string(&StartRecallRequest {
                    session_id: sess_a.session_id.clone(),
                    scope: RecallScope {
                        page_ranges: vec![PageRange {
                            start_page: 0,
                            end_page: 1,
                        }],
                        anchor_ref_ids: vec![],
                        pending_anchors: vec![],
                    },
                    question: "Sketch sliding window".into(),
                    timer_seconds: None,
                    previous_attempt_id: None,
                })
                .unwrap(),
            )
            .unwrap(),
    )
    .unwrap();
    let r1: salt_types::RecallAttempt = serde_json::from_str(
        &dev_a
            .append_recall_ink_json(
                r1.attempt_id.clone(),
                serde_json::to_string(&AppendRecallInkRequest {
                    expected_revision: r1.revision,
                    strokes: vec![make_recall_stroke("rec_stk_a1", 1, 20)],
                })
                .unwrap(),
            )
            .unwrap(),
    )
    .unwrap();
    let r1: salt_types::RecallAttempt = serde_json::from_str(
        &dev_a
            .reveal_recall_json(
                r1.attempt_id.clone(),
                serde_json::to_string(&RevealRecallRequest {
                    expected_revision: r1.revision,
                    elapsed_ms: 15_000,
                    blank_acknowledged: false,
                })
                .unwrap(),
            )
            .unwrap(),
    )
    .unwrap();
    let r1: salt_types::RecallAttempt = serde_json::from_str(
        &dev_a
            .update_recall_review_json(
                r1.attempt_id.clone(),
                serde_json::to_string(&UpdateRecallReviewRequest {
                    expected_revision: r1.revision,
                    review: RecallReviewDraft {
                        findings: vec![RecallFinding {
                            finding_id: "f_a1".into(),
                            kind: RecallFindingKind::Missing,
                            source: RecallFindingSource::Manual,
                            evidence_ids: vec![],
                            evidence_page_index: Some(0),
                            evidence_ref_id: None,
                            evidence_excerpt: None,
                            evidence_anchor: Some(PdfAnchorInput::Page {
                                page_index: 0,
                                label: Some("Page 1".into()),
                            }),
                            answer_parts: vec![],
                            explanation: "Missed timeout rule".into(),
                            correction: "Retransmit after timeout".into(),
                            accepted: true,
                            card_draft: Some(RecallCardDraft {
                                front: "When does sender retransmit?".into(),
                                back: "On timeout or 3 dup ACKs".into(),
                                selected: true,
                                source_ref_ids: vec![],
                                target_anchor: Some(PdfAnchorInput::Page {
                                    page_index: 0,
                                    label: None,
                                }),
                            }),
                        }],
                        save_correction_doc: false,
                        correction_doc_title: String::new(),
                        correction_doc_body: String::new(),
                        selected_cards: vec![],
                        notes: String::new(),
                    },
                })
                .unwrap(),
            )
            .unwrap(),
    )
    .unwrap();
    dev_a
        .commit_recall_review_json(
            r1.attempt_id.clone(),
            Some(sess_a.session_id.clone()),
            serde_json::to_string(&CommitRecallReviewRequest {
                expected_revision: r1.revision,
                recheck_staged_path: None,
            })
            .unwrap(),
        )
        .unwrap();

    // Uncommitted local draft on Device A (MUST stay strictly on Device A!)
    let local_draft: salt_types::RecallAttempt = serde_json::from_str(
        &dev_a
            .start_recall_json(
                serde_json::to_string(&StartRecallRequest {
                    session_id: sess_a.session_id.clone(),
                    scope: RecallScope {
                        page_ranges: vec![PageRange {
                            start_page: 2,
                            end_page: 2,
                        }],
                        anchor_ref_ids: vec![],
                        pending_anchors: vec![],
                    },
                    question: "DEVICE_A_LOCAL_DRAFT_ONLY".into(),
                    timer_seconds: None,
                    previous_attempt_id: None,
                })
                .unwrap(),
            )
            .unwrap(),
    )
    .unwrap();
    dev_a
        .save_recall_answer_json(
            local_draft.attempt_id.clone(),
            serde_json::to_string(&SaveRecallAnswerRequest {
                expected_revision: local_draft.revision,
                answer_text: Some("Uncommitted draft secret text".into()),
                elapsed_ms: Some(3_000),
                assisted: None,
            })
            .unwrap(),
        )
        .unwrap();

    // 2. Real LAN QUIC mTLS P2P sync: Device A -> Device B (transfers CRDT page + VaultAsset PDF!)
    let _info_a = dev_a.start_lan_p2p(false).unwrap();
    let info_b: serde_json::Value =
        serde_json::from_str(&dev_b.start_lan_p2p(false).unwrap()).unwrap();
    let port_b = info_b["port"].as_u64().unwrap() as u16;
    let fp_b = info_b["fingerprint"].as_str().unwrap().to_string();
    let token_b = info_b["pairing_token"].as_str().unwrap().to_string();
    dev_a
        .pair_with_lan_peer_json("127.0.0.1".into(), port_b, fp_b, token_b)
        .unwrap();
    let p2p_batch: salt_types::LanBatchSyncReport =
        serde_json::from_str(&dev_a.sync_all_paired_lan_peers_json().unwrap()).unwrap();
    assert_eq!(p2p_batch.succeeded_peers, 1);
    dev_a.stop_lan_p2p();
    dev_b.stop_lan_p2p();

    // Refresh Device B index so derived tables see synced page
    dev_b.intel.rebuild_from_vault(&dev_b.vault).unwrap();

    // Verify Device B received VaultAsset PDF, committed recall, annotations, cards, and ZERO local draft/prefs/paths!
    let sess_b: ReaderSession = serde_json::from_str(
        &dev_b
            .open_pdf_reader_json(mat_asset.material_id.clone(), None, None)
            .unwrap(),
    )
    .unwrap();
    assert_eq!(sess_b.source_hash, sess_a.source_hash);
    assert_ne!(sess_b.session_id, sess_a.session_id);
    let prefs_b: ReaderPrefs =
        serde_json::from_str(&dev_b.get_reader_prefs_json(sess_b.session_id.clone()).unwrap())
            .unwrap();
    assert!(
        prefs_b.bookmarks.is_empty(),
        "Local reader bookmarks must not sync"
    );
    let recalls_b: ListRecallsResult = serde_json::from_str(
        &dev_b
            .list_recalls_json(
                serde_json::to_string(&ListRecallsRequest {
                    material_id: mat_asset.material_id.clone(),
                    source_hash: Some(sess_b.source_hash.clone()),
                    include_drafts: true,
                    include_saved: true,
                    cursor: None,
                    limit: Some(20),
                })
                .unwrap(),
            )
            .unwrap(),
    )
    .unwrap();
    assert_eq!(recalls_b.items.len(), 1);
    assert_eq!(recalls_b.items[0].attempt_id, r1.attempt_id);
    assert!(
        recalls_b
            .items
            .iter()
            .all(|it| it.attempt_id != local_draft.attempt_id),
        "Uncommitted local draft MUST stay on Device A"
    );

    // LocalLink material on Device B must report MissingFile while still returning saved citation excerpt!
    let resolved_local_b: ResolvedMaterialSource = serde_json::from_str(
        &dev_b
            .resolve_material_source_json(
                mat_local.material_id.clone(),
                local_cit.ref_id.clone(),
                None,
            )
            .unwrap(),
    )
    .unwrap();
    assert_eq!(resolved_local_b.status, MaterialSourceStatus::MissingFile);
    assert!(resolved_local_b
        .excerpt
        .as_deref()
        .unwrap_or_default()
        .contains("Computer Networks"));

    // 3. Offline concurrent edits on Device A & Device B (delete vs edit conflict + independent sticky notes)
    dev_a
        .apply_pdf_annotation_json(
            sess_a.session_id.clone(),
            0,
            "op_a_del_reg".into(),
            serde_json::to_string(&ApplyPdfAnnotationRequest::Delete {
                annotation_id: "ann_region_1".into(),
            })
            .unwrap(),
        )
        .unwrap();
    dev_a
        .apply_pdf_annotation_json(
            sess_a.session_id.clone(),
            0,
            "op_a_upd_sticky".into(),
            serde_json::to_string(&ApplyPdfAnnotationRequest::Update {
                annotation_id: "ann_sticky_1".into(),
                color_argb: None,
                note_text: Some("Device A updated sticky".into()),
            })
            .unwrap(),
        )
        .unwrap();

    dev_b
        .apply_pdf_annotation_json(
            sess_b.session_id.clone(),
            0,
            "op_b_edit_reg".into(),
            serde_json::to_string(&ApplyPdfAnnotationRequest::Update {
                annotation_id: "ann_region_1".into(),
                color_argb: None,
                note_text: Some("Device B edited deleted region".into()),
            })
            .unwrap(),
        )
        .unwrap();
    dev_b
        .apply_pdf_annotation_json(
            sess_b.session_id.clone(),
            0,
            "op_b_new_sticky".into(),
            serde_json::to_string(&ApplyPdfAnnotationRequest::Create {
                annotation_id: Some("ann_sticky_b2".into()),
                anchor: PdfAnchorInput::Page {
                    page_index: 0,
                    label: Some("Page 1 B note".into()),
                },
                kind: PdfAnnotationKind::StickyNote,
                color_argb: 0xFF4EA8DE,
                note_text: "Device B concurrent sticky".into(),
            })
            .unwrap(),
        )
        .unwrap();

    // Flush deltas (as in WebDAV delta sync) and exchange bidirectionally!
    let deltas_a = dev_a.vault.flush_all_dirty_deltas().unwrap();
    let deltas_b = dev_b.vault.flush_all_dirty_deltas().unwrap();
    let dev_a_id = dev_a.vault.device_state().device_id;
    let dev_b_id = dev_b.vault.device_state().device_id;
    for entry in &deltas_a {
        let p = dev_a
            .vault
            .paths()
            .device_deltas_dir(&dev_a_id)
            .join(&entry.filename);
        let bytes = fs::read(&p).unwrap();
        let text_lossy = String::from_utf8_lossy(&bytes);
        assert!(
            !text_lossy.contains("reader_snapshots"),
            "render_path must NEVER leak into delta packets"
        );
        assert!(
            !text_lossy.contains(&sess_a.session_id),
            "session_id must NEVER leak into delta packets"
        );
        dev_b.vault.import_delta_packet_bytes(&bytes).unwrap();
    }
    for entry in &deltas_b {
        let p = dev_b
            .vault
            .paths()
            .device_deltas_dir(&dev_b_id)
            .join(&entry.filename);
        let bytes = fs::read(&p).unwrap();
        dev_a.vault.import_delta_packet_bytes(&bytes).unwrap();
    }

    // 4. Verify identical canonical CRDT hash, tombstone dominance, and index rebuild parity!
    let hash_a = dev_a.vault.compute_page_state_hash(&page.page_id).unwrap();
    let hash_b = dev_b.vault.compute_page_state_hash(&page.page_id).unwrap();
    assert_eq!(
        hash_a, hash_b,
        "Devices A and B MUST converge to identical canonical page hash"
    );

    let overlay_a: PdfPageOverlayDto = serde_json::from_str(
        &dev_a
            .get_pdf_page_overlay_json(sess_a.session_id.clone(), 0)
            .unwrap(),
    )
    .unwrap();
    let overlay_b: PdfPageOverlayDto = serde_json::from_str(
        &dev_b
            .get_pdf_page_overlay_json(sess_b.session_id.clone(), 0)
            .unwrap(),
    )
    .unwrap();
    assert_eq!(overlay_a.annotations.len(), 2);
    assert_eq!(overlay_b.annotations.len(), 2);
    assert!(
        overlay_a
            .annotations
            .iter()
            .all(|a| a.annotation_id != "ann_region_1"),
        "Tombstone deletion must dominate concurrent edit without resurrection"
    );
    assert!(overlay_b
        .annotations
        .iter()
        .all(|a| a.annotation_id != "ann_region_1"));

    // Rebuild index from scratch on both and compare backlinks + Atlas at a fixed timestamp!
    let as_of = now_utc_ms();
    dev_a.intel.rebuild_from_vault(&dev_a.vault).unwrap();
    dev_b.intel.rebuild_from_vault(&dev_b.vault).unwrap();
    let atlas_req = serde_json::to_string(&MaterialAtlasRequest {
        material_id: mat_asset.material_id.clone(),
        source_hash: sess_a.source_hash.clone(),
        total_pages: Some(5),
        ranges: vec![],
        named_ranges: vec![],
        as_of_utc_ms: Some(as_of),
        include_private: false,
    })
    .unwrap();
    let atlas_a: MaterialAtlasSummary =
        serde_json::from_str(&dev_a.get_material_atlas_json(atlas_req.clone()).unwrap()).unwrap();
    let atlas_b: MaterialAtlasSummary =
        serde_json::from_str(&dev_b.get_material_atlas_json(atlas_req).unwrap()).unwrap();
    assert_eq!(atlas_a.whole, atlas_b.whole);
    assert_eq!(atlas_a.whole.distinct_card_count, 2);
    assert_eq!(atlas_a.whole.recall_count, 1);

    dev_a.close_pdf_reader(sess_a.session_id).unwrap();
    dev_b.close_pdf_reader(sess_b.session_id).unwrap();
}

#[test]
fn v08_sync_volume_500_strokes_and_10_handwritten_recalls_under_64mib() {
    let tmp = BenchTempDir::new("v08-sync-vol");
    let vault_dir = tmp.0.join("vault");
    let pdf_path = tmp.0.join("handwriting_volume.pdf");
    write_synthetic_textbook_pdf(&pdf_path, 4, 0);

    let engine = open_bench_engine(&vault_dir, "Volume-Check");
    let page = engine
        .vault
        .create_page("Ink Volume Test", PageMode::Study, false, vec![], "")
        .unwrap();
    let mat = engine
        .vault
        .import_page_material_from_file(
            &page.page_id,
            &pdf_path.to_string_lossy(),
            Some("Ink PDF".into()),
            None,
            Some("application/pdf".into()),
            "",
        )
        .unwrap();
    let sess: ReaderSession = serde_json::from_str(
        &engine
            .open_pdf_reader_json(mat.material_id.clone(), None, None)
            .unwrap(),
    )
    .unwrap();
    let read_p0: PdfPageReadResult = serde_json::from_str(
        &engine
            .read_pdf_page_json(sess.session_id.clone(), 0)
            .unwrap(),
    )
    .unwrap();
    let geom = read_p0.geometry;

    // 1. 500 realistic 32-point PDF ink strokes on page 0 (batched by 50 <= MAX_PDF_INK_BATCH=64)
    for batch in 0..10 {
        let strokes: Vec<PdfInkStrokeInput> = (0..50)
            .map(|i| {
                let idx = batch * 50 + i;
                make_ink_stroke(&format!("pdf_stk_{idx:04}"), geom, idx, 32)
            })
            .collect();
        engine
            .append_pdf_ink_json(
                sess.session_id.clone(),
                0,
                format!("op_pdf_ink_batch_{batch}"),
                serde_json::to_string(&strokes).unwrap(),
            )
            .unwrap();
    }
    let deltas_after_500_ink = engine.vault.flush_all_dirty_deltas().unwrap();
    let ink_delta_bytes: u64 = deltas_after_500_ink.iter().map(|d| d.size_bytes).sum();

    // 2. 10 repeated handwritten Blank Recalls (each 60 strokes x 24 points = 600 recall strokes + cards)
    let mut recall_delta_bytes: Vec<u64> = Vec::new();
    for round in 0..10 {
        let started: salt_types::RecallAttempt = serde_json::from_str(
            &engine
                .start_recall_json(
                    serde_json::to_string(&StartRecallRequest {
                        session_id: sess.session_id.clone(),
                        scope: RecallScope {
                            page_ranges: vec![PageRange {
                                start_page: 0,
                                end_page: 1,
                            }],
                            anchor_ref_ids: vec![],
                            pending_anchors: vec![],
                        },
                        question: format!("Round {} closed-book recall", round + 1),
                        timer_seconds: Some(120),
                        previous_attempt_id: None,
                    })
                    .unwrap(),
                )
                .unwrap(),
        )
        .unwrap();
        let strokes: Vec<PdfInkStrokeInput> = (0..60)
            .map(|i| make_recall_stroke(&format!("r{round}_s{i:03}"), round * 100 + i, 24))
            .collect();
        let with_ink: salt_types::RecallAttempt = serde_json::from_str(
            &engine
                .append_recall_ink_json(
                    started.attempt_id.clone(),
                    serde_json::to_string(&AppendRecallInkRequest {
                        expected_revision: started.revision,
                        strokes,
                    })
                    .unwrap(),
                )
                .unwrap(),
        )
        .unwrap();
        let revealed: salt_types::RecallAttempt = serde_json::from_str(
            &engine
                .reveal_recall_json(
                    with_ink.attempt_id.clone(),
                    serde_json::to_string(&RevealRecallRequest {
                        expected_revision: with_ink.revision,
                        elapsed_ms: 45_000,
                        blank_acknowledged: false,
                    })
                    .unwrap(),
                )
                .unwrap(),
        )
        .unwrap();
        let reviewed: salt_types::RecallAttempt = serde_json::from_str(
            &engine
                .update_recall_review_json(
                    revealed.attempt_id.clone(),
                    serde_json::to_string(&UpdateRecallReviewRequest {
                        expected_revision: revealed.revision,
                        review: RecallReviewDraft {
                            findings: vec![RecallFinding {
                                finding_id: format!("f_{round}"),
                                kind: RecallFindingKind::Missing,
                                source: RecallFindingSource::Manual,
                                evidence_ids: vec![],
                                evidence_page_index: Some(0),
                                evidence_ref_id: None,
                                evidence_excerpt: None,
                                evidence_anchor: Some(PdfAnchorInput::Page {
                                    page_index: 0,
                                    label: None,
                                }),
                                answer_parts: vec![],
                                explanation: format!("Missed detail in round {round}"),
                                correction: "Check window boundary condition".into(),
                                accepted: true,
                                card_draft: Some(RecallCardDraft {
                                    front: format!("Recall question {round}"),
                                    back: format!("Recall answer {round}"),
                                    selected: true,
                                    source_ref_ids: vec![],
                                    target_anchor: Some(PdfAnchorInput::Page {
                                        page_index: 0,
                                        label: None,
                                    }),
                                }),
                            }],
                            save_correction_doc: false,
                            correction_doc_title: String::new(),
                            correction_doc_body: String::new(),
                            selected_cards: vec![],
                            notes: String::new(),
                        },
                    })
                    .unwrap(),
                )
                .unwrap(),
        )
        .unwrap();
        engine
            .commit_recall_review_json(
                reviewed.attempt_id.clone(),
                Some(sess.session_id.clone()),
                serde_json::to_string(&CommitRecallReviewRequest {
                    expected_revision: reviewed.revision,
                    recheck_staged_path: None,
                })
                .unwrap(),
            )
            .unwrap();
        let round_deltas = engine.vault.flush_all_dirty_deltas().unwrap();
        recall_delta_bytes.push(round_deltas.iter().map(|d| d.size_bytes).sum());
    }

    // Check full-page initial sync Loro packet size (exact byte array checked by P2P SLTV2!)
    let packets = engine.vault.export_all_page_packets().unwrap();
    let page_packet = packets
        .iter()
        .find(|p| p.page_id == page.page_id)
        .expect("page packet must exist");
    let full_snapshot_loro_bytes = page_packet.loro_bytes.len();
    let full_packet_json_bytes = serde_json::to_vec(page_packet).unwrap().len();
    let avg_recall_delta =
        recall_delta_bytes.iter().sum::<u64>() / recall_delta_bytes.len() as u64;

    println!(
        "[v0.8-sync-volume] 500 PDF strokes delta={} B ({:.2} KiB); 10 handwritten recalls avg_delta={} B ({:.2} KiB); full initial sync loro_bytes={} B ({:.2} MiB, {:.2}% of 64 MiB limit); json_packet={} B",
        ink_delta_bytes,
        ink_delta_bytes as f64 / 1024.0,
        avg_recall_delta,
        avg_recall_delta as f64 / 1024.0,
        full_snapshot_loro_bytes,
        full_snapshot_loro_bytes as f64 / (1024.0 * 1024.0),
        (full_snapshot_loro_bytes as f64 / P2P_MAX_PACKET_LORO_BYTES as f64) * 100.0,
        full_packet_json_bytes
    );

    assert!(
        full_snapshot_loro_bytes < P2P_MAX_PACKET_LORO_BYTES,
        "Full-page initial sync snapshot ({full_snapshot_loro_bytes} B) exceeded 64 MiB P2P limit!"
    );
    assert!(
        full_snapshot_loro_bytes < 16 * 1024 * 1024,
        "Expected compact compressed stroke encoding well below 16 MiB, got {full_snapshot_loro_bytes} B"
    );

    engine.close_pdf_reader(sess.session_id).unwrap();
}

fn count_snapshot_payload_files(root: &Path) -> usize {
    fn walk(dir: &Path, count: &mut usize) {
        if let Ok(rd) = fs::read_dir(dir) {
            for entry in rd.flatten() {
                let p = entry.path();
                if p.is_dir() {
                    walk(&p, count);
                } else if p.file_name().and_then(|n| n.to_str()) != Some(".lock") {
                    *count += 1;
                }
            }
        }
    }
    let mut c = 0;
    walk(root, &mut c);
    c
}

#[test]
fn v08_over_100mib_pdf_rejected_without_leaking_snapshots() {
    let tmp = BenchTempDir::new("v08-over100m");
    let vault_dir = tmp.0.join("vault");
    let oversized_pdf = tmp.0.join("oversized_101mib.pdf");

    {
        let mut f = fs::File::create(&oversized_pdf).unwrap();
        f.write_all(b"%PDF-1.5\n").unwrap();
        f.set_len(101 * 1024 * 1024).unwrap();
    }

    let engine = open_bench_engine(&vault_dir, "Limit-Check");
    let page = engine
        .vault
        .create_page("Size Limit", PageMode::Study, false, vec![], "")
        .unwrap();

    assert!(
        engine
            .vault
            .import_page_material_from_file(
                &page.page_id,
                &oversized_pdf.to_string_lossy(),
                Some("Too Big".into()),
                None,
                Some("application/pdf".into()),
                "",
            )
            .is_err(),
        "Importing >100 MiB PDF into Vault must fail"
    );

    let mat = engine
        .vault
        .add_page_material_local_link(
            &page.page_id,
            Some("Oversized Local PDF".into()),
            "oversized_101mib.pdf",
            "pdf",
            Some("application/pdf".into()),
            101 * 1024 * 1024,
            &oversized_pdf.to_string_lossy(),
            "",
        )
        .unwrap();
    let err = engine
        .open_pdf_reader_json(mat.material_id, None, None)
        .unwrap_err();
    assert!(
        matches!(err, FfiError::PdfExtraction { ref code, .. } if code == "input_limit_exceeded"),
        "Expected input_limit_exceeded error, got {err:?}"
    );

    let snap_dir = vault_dir.join(".saltnote/local/reader_snapshots");
    assert_eq!(
        count_snapshot_payload_files(&snap_dir),
        0,
        "Reader snapshot directory must have 0 leaked snapshot payload files"
    );
    drop(engine);
    let owner_dirs = fs::read_dir(&snap_dir)
        .map(|d| {
            d.flatten()
                .filter(|e| e.file_name().to_string_lossy().starts_with("owner-"))
                .count()
        })
        .unwrap_or(0);
    assert_eq!(owner_dirs, 0, "Owner directory must be removed on engine drop");
}

/// Full Section 10.2 synthetic benchmark (300-page ~30 MiB PDF, 1,000 linked cards, 500 strokes + 10 recalls,
/// near-100 MiB stress PDF + >100 MiB rejection).
/// Run in release mode:
/// `cargo test --release -p salt-ffi --locked -- --ignored --nocapture v08_bench_300p_30mib_1000c_500s_full`
#[test]
#[ignore = "Heavy synthetic performance benchmark; run explicitly in --release -- --ignored --nocapture"]
fn v08_bench_300p_30mib_1000c_500s_full() {
    let tmp = BenchTempDir::new("v08-bench-full");
    let vault_dir = tmp.0.join("vault");
    let textbook_pdf = tmp.0.join("textbook_300p_30mib.pdf");
    let stress_96m_pdf = tmp.0.join("stress_96mib.pdf");

    // 1. Build 300-page ~30 MiB textbook PDF
    let t_gen = Instant::now();
    write_synthetic_textbook_pdf(&textbook_pdf, 300, 30 * 1024 * 1024);
    let pdf_size = fs::metadata(&textbook_pdf).unwrap().len();
    println!(
        "[bench] Generated 300-page textbook PDF: {:.2} MiB in {:.1} ms",
        pdf_size as f64 / (1024.0 * 1024.0),
        t_gen.elapsed().as_secs_f64() * 1000.0
    );

    let engine = open_bench_engine(&vault_dir, "Bench-Desktop");
    let page = engine
        .vault
        .create_page("Textbook 300p", PageMode::Study, false, vec![], "")
        .unwrap();
    let mat = engine
        .vault
        .import_page_material_from_file(
            &page.page_id,
            &textbook_pdf.to_string_lossy(),
            Some("Textbook 300p".into()),
            None,
            Some("application/pdf".into()),
            "",
        )
        .unwrap();

    // 2. Cold open benchmark (10 iterations: open session + read page 0 + close)
    let mut cold_open_ms = Vec::with_capacity(10);
    let mut source_hash = String::new();
    let mut geom0 = PageGeometry::from_crop_box([0.0, 0.0, 612.0, 792.0], 0).unwrap();
    for i in 0..10 {
        if i == 0 {
            let _ = engine.cleanup_workflow_cache_json(Some(mat.material_id.clone()), None);
        }
        let start = Instant::now();
        let sess: ReaderSession = serde_json::from_str(
            &engine
                .open_pdf_reader_json(mat.material_id.clone(), None, None)
                .unwrap(),
        )
        .unwrap();
        let read: PdfPageReadResult = serde_json::from_str(
            &engine
                .read_pdf_page_json(sess.session_id.clone(), 0)
                .unwrap(),
        )
        .unwrap();
        cold_open_ms.push(start.elapsed().as_secs_f64() * 1000.0);
        source_hash = sess.source_hash.clone();
        geom0 = read.geometry;
        engine.close_pdf_reader(sess.session_id).unwrap();
    }
    let first_cold_ms = cold_open_ms[0];
    let cold_p50 = percentile_ms(&mut cold_open_ms.clone(), 0.50);
    let cold_p95 = percentile_ms(&mut cold_open_ms.clone(), 0.95);
    println!(
        "[bench] 300p 30MiB open+read_p0 (Rust core): first_cold={first_cold_ms:.1} ms, P50={cold_p50:.1} ms, P95={cold_p95:.1} ms (target <= 3000 ms)"
    );
    assert!(cold_p95 <= 3000.0, "Cold open P95 exceeded 3000 ms");

    // 3. Populate 1,000 linked flashcards distributed across 200 pages (5 cards/page)
    let sess: ReaderSession = serde_json::from_str(
        &engine
            .open_pdf_reader_json(mat.material_id.clone(), None, None)
            .unwrap(),
    )
    .unwrap();
    let t_cards = Instant::now();
    for page_idx in 0..200u32 {
        let cards: Vec<salt_types::ManualFlashcardInput> = (0..5)
            .map(|k| salt_types::ManualFlashcardInput {
                front: format!("Concept Q p{} #{}", page_idx + 1, k + 1),
                back: format!("Detailed explanation for page {} item {}", page_idx + 1, k + 1),
            })
            .collect();
        engine
            .commit_material_excerpt_json(
                sess.session_id.clone(),
                format!("op_cards_p{page_idx}"),
                serde_json::to_string(&CommitMaterialExcerptRequest {
                    anchor: PdfAnchorInput::Page {
                        page_index: page_idx,
                        label: Some(format!("Page {}", page_idx + 1)),
                    },
                    create_excerpt_doc: false,
                    excerpt_title: None,
                    excerpt_body_markdown: None,
                    flashcards: cards,
                })
                .unwrap(),
                None,
            )
            .unwrap();
    }
    println!(
        "[bench] Populated 1,000 linked flashcards across 200 pages in {:.1} ms",
        t_cards.elapsed().as_secs_f64() * 1000.0
    );

    engine.intel.rebuild_from_vault(&engine.vault).unwrap();

    // 4. Page-level backlinks benchmark (60 queries across pages)
    let mut backlink_ms = Vec::with_capacity(60);
    for q in 0..60u32 {
        let p = (q * 3) % 200;
        let req = serde_json::to_string(&ListMaterialBacklinksRequest {
            material_id: mat.material_id.clone(),
            source_hash: Some(source_hash.clone()),
            page_index: Some(p),
            ref_id: None,
            kind: None,
            material_only: false,
            include_private: false,
            cursor: None,
            limit: Some(30),
        })
        .unwrap();
        let t = Instant::now();
        let res: ListMaterialBacklinksResult =
            serde_json::from_str(&engine.list_material_backlinks_json(req).unwrap()).unwrap();
        backlink_ms.push(t.elapsed().as_secs_f64() * 1000.0);
        assert_eq!(res.items.len(), 5);
    }
    let bl_p50 = percentile_ms(&mut backlink_ms.clone(), 0.50);
    let bl_p95 = percentile_ms(&mut backlink_ms.clone(), 0.95);
    println!(
        "[bench] Page backlinks (1000 linked cards, 60 queries): P50={bl_p50:.2} ms, P95={bl_p95:.2} ms (target <= 300 ms)"
    );
    assert!(bl_p95 <= 300.0, "Backlinks P95 exceeded 300 ms");

    // 5. Whole-book Salt Atlas benchmark (30 queries over 300 pages / 1,000 cards)
    let mut atlas_ms = Vec::with_capacity(30);
    let atlas_req = serde_json::to_string(&MaterialAtlasRequest {
        material_id: mat.material_id.clone(),
        source_hash: source_hash.clone(),
        total_pages: Some(300),
        ranges: vec![],
        named_ranges: vec![],
        as_of_utc_ms: Some(now_utc_ms()),
        include_private: false,
    })
    .unwrap();
    for _ in 0..30 {
        let t = Instant::now();
        let summary: MaterialAtlasSummary =
            serde_json::from_str(&engine.get_material_atlas_json(atlas_req.clone()).unwrap())
                .unwrap();
        atlas_ms.push(t.elapsed().as_secs_f64() * 1000.0);
        assert_eq!(summary.whole.distinct_card_count, 1000);
        assert_eq!(summary.pages.len(), 300);
    }
    let atlas_p50 = percentile_ms(&mut atlas_ms.clone(), 0.50);
    let atlas_p95 = percentile_ms(&mut atlas_ms.clone(), 0.95);
    println!(
        "[bench] Whole-book Salt Atlas (300p, 1000 cards, 30 queries): P50={atlas_p50:.2} ms, P95={atlas_p95:.2} ms (target <= 300 ms)"
    );
    assert!(atlas_p95 <= 300.0, "Atlas P95 exceeded 300 ms");

    // 6. 500 strokes on page 0 + 10 handwritten recalls -> sync volume measurement
    for batch in 0..10 {
        let strokes: Vec<PdfInkStrokeInput> = (0..50)
            .map(|i| {
                make_ink_stroke(
                    &format!("b_stk_{:04}", batch * 50 + i),
                    geom0,
                    batch * 50 + i,
                    32,
                )
            })
            .collect();
        engine
            .append_pdf_ink_json(
                sess.session_id.clone(),
                0,
                format!("op_b_ink_{batch}"),
                serde_json::to_string(&strokes).unwrap(),
            )
            .unwrap();
    }
    for r in 0..10 {
        let s: salt_types::RecallAttempt = serde_json::from_str(
            &engine
                .start_recall_json(
                    serde_json::to_string(&StartRecallRequest {
                        session_id: sess.session_id.clone(),
                        scope: RecallScope {
                            page_ranges: vec![PageRange {
                                start_page: 0,
                                end_page: 2,
                            }],
                            anchor_ref_ids: vec![],
                            pending_anchors: vec![],
                        },
                        question: format!("Bench recall {r}"),
                        timer_seconds: None,
                        previous_attempt_id: None,
                    })
                    .unwrap(),
                )
                .unwrap(),
        )
        .unwrap();
        let strokes: Vec<PdfInkStrokeInput> = (0..60)
            .map(|i| make_recall_stroke(&format!("br{r}_{i:03}"), r * 100 + i, 24))
            .collect();
        let w: salt_types::RecallAttempt = serde_json::from_str(
            &engine
                .append_recall_ink_json(
                    s.attempt_id.clone(),
                    serde_json::to_string(&AppendRecallInkRequest {
                        expected_revision: s.revision,
                        strokes,
                    })
                    .unwrap(),
                )
                .unwrap(),
        )
        .unwrap();
        let rev: salt_types::RecallAttempt = serde_json::from_str(
            &engine
                .reveal_recall_json(
                    w.attempt_id.clone(),
                    serde_json::to_string(&RevealRecallRequest {
                        expected_revision: w.revision,
                        elapsed_ms: 25_000,
                        blank_acknowledged: false,
                    })
                    .unwrap(),
                )
                .unwrap(),
        )
        .unwrap();
        engine
            .commit_recall_review_json(
                rev.attempt_id.clone(),
                Some(sess.session_id.clone()),
                serde_json::to_string(&CommitRecallReviewRequest {
                    expected_revision: rev.revision,
                    recheck_staged_path: None,
                })
                .unwrap(),
            )
            .unwrap();
    }
    let deltas = engine.vault.flush_all_dirty_deltas().unwrap();
    let total_delta_bytes: u64 = deltas.iter().map(|d| d.size_bytes).sum();
    let packets = engine.vault.export_all_page_packets().unwrap();
    let page_pkt = packets.iter().find(|p| p.page_id == page.page_id).unwrap();
    println!(
        "[bench] Combined 1000 cards + 500 PDF strokes + 10 handwritten recalls: flushed_deltas={} B ({:.2} KiB), full_initial_sync_loro_bytes={} B ({:.2} MiB, {:.2}% of 64 MiB limit)",
        total_delta_bytes,
        total_delta_bytes as f64 / 1024.0,
        page_pkt.loro_bytes.len(),
        page_pkt.loro_bytes.len() as f64 / (1024.0 * 1024.0),
        (page_pkt.loro_bytes.len() as f64 / P2P_MAX_PACKET_LORO_BYTES as f64) * 100.0
    );
    assert!(page_pkt.loro_bytes.len() < P2P_MAX_PACKET_LORO_BYTES);
    engine.close_pdf_reader(sess.session_id).unwrap();

    // 7. Near-100 MiB stress PDF (~96 MiB valid PDF open + read page 0 + close)
    write_synthetic_textbook_pdf(&stress_96m_pdf, 20, 96 * 1024 * 1024);
    let stress_size = fs::metadata(&stress_96m_pdf).unwrap().len();
    let mat_96 = engine
        .vault
        .add_page_material_local_link(
            &page.page_id,
            Some("Stress 96MiB PDF".into()),
            "stress_96mib.pdf",
            "pdf",
            Some("application/pdf".into()),
            stress_size,
            &stress_96m_pdf.to_string_lossy(),
            "",
        )
        .unwrap();
    let t96 = Instant::now();
    let s96: ReaderSession = serde_json::from_str(
        &engine
            .open_pdf_reader_json(mat_96.material_id, None, None)
            .unwrap(),
    )
    .unwrap();
    let r96: PdfPageReadResult = serde_json::from_str(
        &engine
            .read_pdf_page_json(s96.session_id.clone(), 0)
            .unwrap(),
    )
    .unwrap();
    let s96_ms = t96.elapsed().as_secs_f64() * 1000.0;
    assert_eq!(s96.page_count, 20);
    assert!(!r96.page_text.paragraphs.is_empty());
    engine.close_pdf_reader(s96.session_id).unwrap();
    println!(
        "[bench] Near-limit stress PDF ({:.2} MiB, 20p): open+snapshot+read_p0={s96_ms:.1} ms",
        stress_size as f64 / (1024.0 * 1024.0)
    );

    let snap_dir = vault_dir.join(".saltnote/local/reader_snapshots");
    assert_eq!(
        count_snapshot_payload_files(&snap_dir),
        0,
        "Zero reader snapshot payload files must remain after close"
    );
    drop(engine);
    let owner_dirs = fs::read_dir(&snap_dir)
        .map(|d| {
            d.flatten()
                .filter(|e| e.file_name().to_string_lossy().starts_with("owner-"))
                .count()
        })
        .unwrap_or(0);
    assert_eq!(owner_dirs, 0, "Owner directory must be removed on engine drop");
}
