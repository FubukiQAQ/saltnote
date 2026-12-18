use super::*;
use salt_types::{ManualFlashcardInput, PAGE_COORD_VERSION};

struct TestVault {
    root: PathBuf,
}

impl TestVault {
    fn new() -> Self {
        let root = std::env::temp_dir().join(format!("saltnote-study-{}", new_ulid()));
        fs::create_dir_all(&root).unwrap();
        Self { root }
    }

    fn open(&self, device: &str) -> VaultStore {
        VaultStore::open(self.root.join(device), None).unwrap()
    }

    fn material(&self, vault: &VaultStore) -> String {
        let page = vault
            .create_page("Study", PageMode::Study, false, vec![], "")
            .unwrap();
        let path = self.root.join("source.pdf");
        fs::write(&path, b"PDF source bytes").unwrap();
        vault
            .import_page_material_from_file(
                &page.page_id,
                path.to_str().unwrap(),
                None,
                None,
                None,
                "",
            )
            .unwrap()
            .material_id
    }
}

impl Drop for TestVault {
    fn drop(&mut self) {
        let _ = fs::remove_dir_all(&self.root);
    }
}

fn context(vault: &VaultStore, material_id: &str) -> PdfStudySource {
    let view = vault.find_material_view(material_id).unwrap().unwrap();
    PdfStudySource {
        source_hash: view.material.asset_hash.clone().unwrap(),
        view,
        page_count: 2,
        local_binding: None,
    }
}

fn geometry() -> PageGeometry {
    PageGeometry::from_crop_box([10.0, 20.0, 610.0, 820.0], 0).unwrap()
}

fn page_anchor() -> PdfAnchorInput {
    PdfAnchorInput::Page {
        page_index: 0,
        label: Some("Physical page".into()),
    }
}

fn sticky(id: &str, text: &str) -> PdfStudyEdit {
    PdfStudyEdit::Annotation(ApplyPdfAnnotationRequest::Create {
        annotation_id: Some(id.into()),
        anchor: page_anchor(),
        kind: PdfAnnotationKind::StickyNote,
        color_argb: 0xffff0000,
        note_text: text.into(),
    })
}

fn update(id: &str, text: &str) -> PdfStudyEdit {
    PdfStudyEdit::Annotation(ApplyPdfAnnotationRequest::Update {
        annotation_id: id.into(),
        color_argb: None,
        note_text: Some(text.into()),
    })
}

fn sample_stroke(id: &str, x: f32) -> PdfInkStrokeInput {
    PdfInkStrokeInput {
        stroke_id: id.into(),
        brush_kind: "pen".into(),
        color_argb: 0xff184ade,
        base_width: 4.0,
        coord_version: PAGE_COORD_VERSION,
        points: vec![
            PdfInkPoint {
                x,
                y: 1599.0,
                pressure: 1.0,
                dt_ms: 3,
            },
            PdfInkPoint {
                x: x + 80.18,
                y: 0.0,
                pressure: 0.5,
                dt_ms: 17,
            },
        ],
    }
}

fn write(
    vault: &VaultStore,
    source: &PdfStudySource,
    op: &str,
    edit: PdfStudyEdit,
) -> StudyCommitReceipt {
    vault
        .commit_pdf_study(source, op, Some(0), Some(geometry()), edit)
        .unwrap()
}

fn overlay(vault: &VaultStore, source: &PdfStudySource) -> PdfPageOverlayDto {
    vault
        .get_pdf_page_overlay(
            &source.view.material.page_id,
            &source.view.material.material_id,
            &source.source_hash,
            0,
        )
        .unwrap()
}

fn send(from: &VaultStore, to: &VaultStore) {
    for packet in from
        .export_diff_packets_against(&to.export_page_version_vectors())
        .unwrap()
    {
        to.import_delta_packet_bytes(&serde_json::to_vec(&packet).unwrap())
            .unwrap();
    }
}

#[test]
fn pdf_study_offline_merges_keeps_tombstones_and_survives_legacy_edits() {
    let temp = TestVault::new();
    let left = temp.open("left");
    let right = temp.open("right");
    let material_id = temp.material(&left);
    send(&left, &right);
    let a = context(&left, &material_id);
    let b = context(&right, &material_id);
    let page = &a.view.material.page_id;

    write(&left, &a, "left-create", sticky("left", "Left α sticky"));
    write(
        &right,
        &b,
        "right-create",
        sticky("right", "Right β sticky"),
    );
    write(
        &left,
        &a,
        "conflict-create",
        sticky("conflict", "Conflicting note"),
    );
    write(
        &left,
        &a,
        "ink",
        PdfStudyEdit::AppendInk(vec![sample_stroke("stroke", 100.0)]),
    );
    send(&left, &right);
    send(&right, &left);
    assert_eq!(overlay(&left, &a).annotation_count, 3);

    write(
        &left,
        &a,
        "left-edit",
        update("left", "Left α edited sticky"),
    );
    write(
        &right,
        &b,
        "right-edit",
        update("right", "Right β edited sticky"),
    );
    write(
        &left,
        &a,
        "delete",
        PdfStudyEdit::Annotation(ApplyPdfAnnotationRequest::Delete {
            annotation_id: "conflict".into(),
        }),
    );
    write(
        &right,
        &b,
        "conflict-edit",
        update("conflict", "Edited remotely"),
    );
    write(
        &left,
        &a,
        "erase",
        PdfStudyEdit::EraseInk(ErasePdfInkRequest {
            stroke_ids: vec!["stroke".into()],
            x: None,
            y: None,
            radius: None,
        }),
    );
    write(
        &right,
        &b,
        "ink-retry",
        PdfStudyEdit::AppendInk(vec![sample_stroke("stroke", 100.0)]),
    );
    send(&left, &right);
    send(&right, &left);

    let a_overlay = overlay(&left, &a);
    assert_eq!(a_overlay, overlay(&right, &b));
    assert_eq!(a_overlay.ink_stroke_count, 0);
    assert_eq!(a_overlay.annotation_count, 2);
    assert!(a_overlay
        .annotations
        .iter()
        .any(|note| note.note_text == "Left α edited sticky"));
    assert!(a_overlay
        .annotations
        .iter()
        .any(|note| note.note_text == "Right β edited sticky"));
    assert_eq!(
        left.compute_page_state_hash(page).unwrap(),
        right.compute_page_state_hash(page).unwrap()
    );

    // The v0.7 body update/export path only knows the legacy page containers.
    right
        .update_page_body(page, "Edited by an older client")
        .unwrap();
    send(&right, &left);
    drop(right);
    let right = temp.open("right");
    assert_eq!(overlay(&right, &b), a_overlay);
    assert_eq!(
        left.compute_page_state_hash(page).unwrap(),
        right.compute_page_state_hash(page).unwrap()
    );

    let restore = || {
        PdfStudyEdit::Annotation(ApplyPdfAnnotationRequest::RestoreAsCopy {
            from_annotation_id: "conflict".into(),
            new_annotation_id: None,
        })
    };
    let restored = write(&right, &b, "restore", restore());
    assert_eq!(write(&right, &b, "restore", restore()), restored);
    assert_ne!(restored.annotation_ids[0], "conflict");
    let notes = overlay(&right, &b).annotations;
    assert!(notes
        .iter()
        .any(|note| note.annotation_id == restored.annotation_ids[0]
            && note.note_text == "Edited remotely"));
    assert!(notes.iter().all(|note| note.annotation_id != "conflict"));
    send(&right, &left);
    assert_eq!(
        left.compute_page_state_hash(page).unwrap(),
        right.compute_page_state_hash(page).unwrap()
    );
}

#[test]
fn pdf_ink_is_quantized_in_page_units_and_erases_segments_by_id_or_position() {
    let temp = TestVault::new();
    let vault = temp.open("ink");
    let material = temp.material(&vault);
    let source = context(&vault, &material);
    let page_id = &source.view.material.page_id;
    let strokes = vec![
        sample_stroke("diagonal", 100.0),
        sample_stroke("other", 500.0),
    ];
    let result = write(
        &vault,
        &source,
        "ink",
        PdfStudyEdit::AppendInk(strokes.clone()),
    );
    assert_eq!(
        write(
            &vault,
            &source,
            "ink",
            PdfStudyEdit::AppendInk(strokes.clone())
        ),
        result
    );
    write(
        &vault,
        &source,
        "ink-stable-ids",
        PdfStudyEdit::AppendInk(strokes.clone()),
    );
    let page = overlay(&vault, &source);
    assert_eq!(page.ink_stroke_count, 2);
    for (output, input) in page.strokes.iter().zip(&strokes) {
        assert_eq!(output.stroke_id, input.stroke_id);
        for (actual, expected) in output.points.iter().zip(&input.points) {
            assert!((actual.x - expected.x).abs() <= 1.0 / 32.0);
            assert!((actual.y - expected.y).abs() <= 1.0 / 32.0);
            assert!((actual.pressure - expected.pressure).abs() <= 1.0 / 255.0);
            assert_eq!(actual.dt_ms, expected.dt_ms);
        }
    }
    let changed = vault.commit_pdf_study(
        &source,
        "ink",
        Some(0),
        Some(geometry()),
        PdfStudyEdit::AppendInk(vec![sample_stroke("diagonal", 200.0)]),
    );
    assert!(matches!(changed, Err(SaltError::WorkflowConflict(_))));
    assert_eq!(
        vault
            .count_material_links_on_vault(&material)
            .ink_page_count,
        1
    );
    write(
        &vault,
        &source,
        "erase",
        PdfStudyEdit::EraseInk(ErasePdfInkRequest {
            stroke_ids: vec!["other".into()],
            x: Some(140.0),
            y: Some(800.0),
            radius: Some(1.0),
        }),
    );
    write(
        &vault,
        &source,
        "append-after-erase",
        PdfStudyEdit::AppendInk(strokes),
    );
    assert!(overlay(&vault, &source).strokes.is_empty());
    assert_eq!(
        vault
            .count_material_links_on_vault(&material)
            .ink_page_count,
        0
    );
    let snapshot = vault.get_page_snapshot(page_id).unwrap();
    assert!(snapshot
        .canvases
        .iter()
        .all(|canvas| canvas.strokes.is_empty()));
    let pages = vault.pages.read();
    for id in ["diagonal", "other"] {
        let stored = child(
            &ink_page(&pages[page_id].doc, &material, &source.source_hash, 0).unwrap(),
            id,
        )
        .unwrap();
        assert!(deleted(&stored));
        assert!(read_stroke(&stored).is_some());
    }
}

#[test]
fn wal_failure_never_publishes_study_outputs_or_receipts() {
    let temp = TestVault::new();
    let vault = temp.open("wal");
    let material = temp.material(&vault);
    let source = context(&vault, &material);
    let page = &source.view.material.page_id;
    let before = vault.compute_page_state_hash(page).unwrap();
    let wal = vault.paths().wal_path();
    let backup = wal.with_extension("backup");
    fs::rename(&wal, &backup).unwrap();
    fs::create_dir(&wal).unwrap();
    let excerpt = || {
        PdfStudyEdit::Excerpt(CommitMaterialExcerptRequest {
            anchor: page_anchor(),
            create_excerpt_doc: true,
            excerpt_title: Some("Excerpt".into()),
            excerpt_body_markdown: None,
            flashcards: vec![ManualFlashcardInput {
                front: "Front".into(),
                back: "Back".into(),
            }],
        })
    };
    for (op, edit) in [
        ("sticky", sticky("note", "Note")),
        (
            "ink",
            PdfStudyEdit::AppendInk(vec![sample_stroke("stroke", 100.0)]),
        ),
        (
            "citation",
            PdfStudyEdit::Citation(CreateMaterialCitationRequest {
                anchor: page_anchor(),
                custom_label: None,
            }),
        ),
        ("excerpt", excerpt()),
    ] {
        assert!(matches!(
            vault.commit_pdf_study(&source, op, Some(0), Some(geometry()), edit),
            Err(SaltError::Io(_))
        ));
        assert_eq!(before, vault.compute_page_state_hash(page).unwrap());
    }
    fs::remove_dir(&wal).unwrap();
    fs::rename(backup, wal).unwrap();
    drop(vault);
    let vault = temp.open("wal");
    assert_eq!(before, vault.compute_page_state_hash(page).unwrap());
    assert_eq!(
        vault
            .find_pdf_study_receipt(&source, "excerpt", Some(0), &excerpt())
            .unwrap(),
        None
    );
    let snapshot = vault.get_page_snapshot(page).unwrap();
    assert_eq!(snapshot.documents.len(), 1);
    assert!(snapshot.cards.is_empty());
    assert!(snapshot.material_source_refs.is_empty());
    assert!(overlay(&vault, &source).annotations.is_empty());
    assert!(overlay(&vault, &source).strokes.is_empty());

    let mut events = vault.subscribe();
    let receipt = write(&vault, &source, "excerpt", excerpt());
    assert_eq!(write(&vault, &source, "excerpt", excerpt()), receipt);
    assert_eq!(
        vault.get_card_source_refs(page, &receipt.card_ids[0])[0].ref_id,
        receipt.source_ref_ids[0]
    );
    assert!(matches!(
        events.try_recv().unwrap(),
        VaultEvent::PageUpdated { .. }
    ));
    assert!(matches!(
        events.try_recv().unwrap(),
        VaultEvent::CardsUpdated { .. }
    ));
    assert!(
        matches!(events.try_recv().unwrap(), VaultEvent::MaterialStudyUpdated { material_id, .. } if material_id.as_deref() == Some(material.as_str()))
    );
    assert!(events.try_recv().is_err());
}

#[test]
fn study_validation_rejects_invalid_payloads_without_writing_any_container() {
    let temp = TestVault::new();
    let vault = temp.open("limits");
    let material = temp.material(&vault);
    let source = context(&vault, &material);
    let page_id = &source.view.material.page_id;
    let before = vault.compute_page_state_hash(page_id).unwrap();
    let ink = |mutate: fn(&mut PdfInkStrokeInput)| {
        let mut stroke = sample_stroke("invalid", 100.0);
        mutate(&mut stroke);
        PdfStudyEdit::AppendInk(vec![stroke])
    };
    for edit in [
        sticky("note", &"😀".repeat(8001)),
        ink(|stroke| stroke.points[0].x = f32::NAN),
        ink(|stroke| stroke.points[0].y = 1601.0),
        ink(|stroke| stroke.points[0].pressure = 1.1),
        ink(|stroke| {
            stroke
                .points
                .resize(MAX_PDF_INK_POINTS + 1, stroke.points[0])
        }),
        PdfStudyEdit::AppendInk(vec![sample_stroke("stroke", 100.0); MAX_PDF_INK_BATCH + 1]),
        PdfStudyEdit::EraseInk(ErasePdfInkRequest {
            stroke_ids: vec![],
            x: Some(10.0),
            y: Some(10.0),
            radius: Some(f32::INFINITY),
        }),
        PdfStudyEdit::Citation(CreateMaterialCitationRequest {
            anchor: PdfAnchorInput::Page {
                page_index: 0,
                label: Some("界".repeat(361)),
            },
            custom_label: None,
        }),
        PdfStudyEdit::Excerpt(CommitMaterialExcerptRequest {
            anchor: page_anchor(),
            create_excerpt_doc: false,
            excerpt_title: None,
            excerpt_body_markdown: None,
            flashcards: vec![ManualFlashcardInput {
                front: "  ".into(),
                back: "Answer".into(),
            }],
        }),
    ] {
        assert!(matches!(
            vault.commit_pdf_study(&source, "limits", Some(0), Some(geometry()), edit),
            Err(SaltError::InvalidInput(_))
        ));
    }
    assert!(matches!(
        vault.commit_pdf_study(
            &source,
            "../invalid",
            Some(0),
            Some(geometry()),
            sticky("note", "Note")
        ),
        Err(SaltError::InvalidInput(_))
    ));
    assert_eq!(before, vault.compute_page_state_hash(page_id).unwrap());
}

#[test]
fn material_counts_track_live_records_across_the_vault() {
    let temp = TestVault::new();
    let vault = temp.open("counts");
    let material = temp.material(&vault);
    let source = context(&vault, &material);
    let owner = &source.view.material.page_id;
    let other = vault
        .create_page("Other page", PageMode::Study, false, vec![], "")
        .unwrap();
    let linked = format!("[source](salt-material://{material})");
    vault
        .update_page_body(&other.page_id, &format!("{linked}\n\n{linked}"))
        .unwrap();

    let receipt = write(
        &vault,
        &source,
        "excerpt",
        PdfStudyEdit::Excerpt(CommitMaterialExcerptRequest {
            anchor: page_anchor(),
            create_excerpt_doc: true,
            excerpt_title: None,
            excerpt_body_markdown: Some("```markdown\nAn unfinished fence".into()),
            flashcards: vec![ManualFlashcardInput {
                front: "Question".into(),
                back: "Answer".into(),
            }],
        }),
    );
    write(&vault, &source, "note", sticky("note", "Note"));
    write(
        &vault,
        &source,
        "ink",
        PdfStudyEdit::AppendInk(vec![sample_stroke("one", 100.0)]),
    );
    {
        let mut pages = vault.pages.write();
        let entry = pages.get_mut(owner).unwrap();
        vault
            .commit_page_edit(owner, entry, |doc| {
                write_json_entry(
                    doc,
                    "recall_records",
                    "saved",
                    &serde_json::json!({"material_id":material}),
                )?;
                write_json_entry(
                    doc,
                    "recall_records",
                    "deleted",
                    &serde_json::json!({"material_id":material, "deleted":true}),
                )
            })
            .unwrap();
    }
    assert_eq!(
        vault.count_material_links_on_vault(&material),
        MaterialLinkedCounts {
            note_count: 2,
            card_count: 1,
            annotation_count: 1,
            ink_page_count: 1,
            recall_count: 1,
        }
    );
    vault
        .delete_page_document(owner, receipt.doc_id.as_deref().unwrap())
        .unwrap();
    vault.delete_card(owner, &receipt.card_ids[0]).unwrap();
    write(
        &vault,
        &source,
        "delete-note",
        PdfStudyEdit::Annotation(ApplyPdfAnnotationRequest::Delete {
            annotation_id: "note".into(),
        }),
    );
    assert_eq!(
        vault.count_material_links_on_vault(&material),
        MaterialLinkedCounts {
            note_count: 1,
            card_count: 0,
            annotation_count: 0,
            ink_page_count: 1,
            recall_count: 1,
        }
    );
}

#[test]
fn study_projection_counts_ink_using_metadata_only() {
    let temp = TestVault::new();
    let vault = temp.open("one");
    let material = temp.material(&vault);
    let source = context(&vault, &material);
    let page_id = &source.view.material.page_id;
    write(&vault, &source, "sticky", sticky("mark", "Study note"));
    write(
        &vault,
        &source,
        "ink",
        PdfStudyEdit::AppendInk(vec![sample_stroke("one", 100.0)]),
    );
    {
        let mut pages = vault.pages.write();
        let entry = pages.get_mut(page_id).unwrap();
        vault
            .commit_page_edit(page_id, entry, |doc| {
                let ink = ink_page(doc, &material, &source.source_hash, 0).unwrap();
                let stroke = child(&ink, "one").unwrap();
                stroke
                    .insert("delta_v1", LoroValue::Binary(vec![0xff].into()))
                    .map_err(crdt_error)
            })
            .unwrap();
    }
    assert!(overlay(&vault, &source).strokes.is_empty());
    let projection = vault.get_page_study_projection(page_id).unwrap();
    assert_eq!(projection.pdf_ink[0].stroke_count, 1);
    assert_eq!(projection.pdf_annotations[0].note_text, "Study note");
    assert_eq!(projection.materials[0].material_id, material);
    assert!(projection.recalls.is_empty());
    write(
        &vault,
        &source,
        "erase",
        PdfStudyEdit::EraseInk(ErasePdfInkRequest {
            stroke_ids: vec!["one".into()],
            x: None,
            y: None,
            radius: None,
        }),
    );
    assert!(vault
        .get_page_study_projection(page_id)
        .unwrap()
        .pdf_ink
        .is_empty());
}

#[test]
fn split_and_source_inheritance_share_one_wal_record_and_sync() {
    let temp = TestVault::new();
    let vault = temp.open("one");
    let remote = temp.open("another");
    let material = temp.material(&vault);
    let source = context(&vault, &material);
    let owner = &source.view.material.page_id;
    let a = write(
        &vault,
        &source,
        "cite-first",
        PdfStudyEdit::Citation(CreateMaterialCitationRequest {
            anchor: page_anchor(),
            custom_label: None,
        }),
    )
    .source_ref_ids
    .remove(0);
    let b = write(
        &vault,
        &source,
        "cite-second",
        sticky("second", "Second anchor"),
    )
    .source_ref_ids
    .remove(0);
    let page_id = vault
        .create_page("Shared flashcards", PageMode::Study, false, vec![], "")
        .unwrap()
        .page_id;
    let original = FlashCard {
        card_id: "legacy-split".into(),
        page_id: page_id.clone(),
        anchor_halo_id: None,
        front: "Original".into(),
        back: "Answer".into(),
        created_at_utc: now_utc_ms(),
        archived: false,
        card_kind: "atomic_split".into(),
        hint_text: None,
        misconception_note: None,
    };
    vault.upsert_card(&original).unwrap();
    assert!(vault
        .attach_card_material_sources(&page_id, &original.card_id, &[a.clone(), "unknown".into()])
        .is_err());
    assert!(vault
        .get_card_material_sources(&page_id, &original.card_id)
        .is_empty());
    let attached = vault
        .attach_card_material_sources(
            &page_id,
            &original.card_id,
            &[a.clone(), b.clone(), a.clone()],
        )
        .unwrap();
    assert_eq!(
        attached
            .iter()
            .map(|source| source.ref_id.as_str())
            .collect::<Vec<_>>(),
        vec![&a, &b]
    );
    assert!(attached
        .iter()
        .all(|summary| &summary.owner_page_id == owner));
    assert!(vault
        .get_page_snapshot(&page_id)
        .unwrap()
        .material_source_refs
        .is_empty());
    let log = ReviewLog {
        log_id: new_ulid(),
        card_id: original.card_id.clone(),
        rating: salt_types::ReviewRating::Again,
        reviewed_at_utc: now_utc_ms(),
        duration_ms: 1,
        device_id: vault.device_state().device_id,
        operation_id: None,
    };
    vault.append_review_log(&page_id, &log).unwrap();
    let drafts = [
        FlashcardDraft {
            front: "First".into(),
            back: "One".into(),
        },
        FlashcardDraft {
            front: "Second".into(),
            back: "Two".into(),
        },
    ];
    let wal = vault.paths().wal_path();
    let before = fs::metadata(&wal).unwrap().len() as usize;
    let backup = wal.with_extension("bak");
    fs::rename(&wal, &backup).unwrap();
    fs::create_dir(&wal).unwrap();
    assert!(vault
        .replace_leech_card_with_splits(&page_id, &original.card_id, &drafts, None)
        .is_err());
    assert_eq!(
        vault.get_page_snapshot(&page_id).unwrap().cards,
        vec![original.clone()]
    );
    fs::remove_dir(&wal).unwrap();
    fs::rename(backup, &wal).unwrap();

    let split = vault
        .replace_leech_card_with_splits(&page_id, &original.card_id, &drafts, None)
        .unwrap();
    let bytes = fs::read(&wal).unwrap();
    let record = &bytes[before..];
    let id_len = u16::from_le_bytes(record[..2].try_into().unwrap()) as usize;
    let data_offset = 2 + id_len;
    let data_len =
        u32::from_le_bytes(record[data_offset..data_offset + 4].try_into().unwrap()) as usize;
    assert_eq!(record.len(), data_offset + 4 + data_len);
    drop(vault);

    let reopened = temp.open("one");
    send(&reopened, &remote);
    for store in [&reopened, &remote] {
        let (cards, logs) = store.get_page_cards_and_logs(&page_id).unwrap();
        assert_eq!(logs, vec![log.clone()]);
        assert!(cards
            .iter()
            .any(|card| card.card_id == original.card_id && card.archived));
        let projection = store.get_page_study_projection(&page_id).unwrap();
        for child in &split {
            assert_eq!(
                store.get_card_material_sources(&page_id, &child.card_id),
                attached
            );
            assert_eq!(projection.card_source_refs[&child.card_id].len(), 2);
        }
    }
}
