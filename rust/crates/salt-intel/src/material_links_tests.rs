use super::*;
use salt_crdt::{MaterialWorkflowCommitRequest, PdfStudyEdit, PdfStudySource};
use salt_types::{
    new_ulid, AnchorKind, CreateMaterialCitationRequest, PageMaterial, PageMode, PdfAnchorInput,
    PdfPageStatus, PdfPageText, PdfParagraph, StudyDraftBundle, StudyDraftCard, StudyDraftNote,
    StudyDraftSection,
};
use std::{fs, path::PathBuf, sync::Arc};

struct Fixture {
    root: PathBuf,
    vault: Arc<VaultStore>,
    engine: Arc<IntelEngine>,
    owner: String,
    pdf: PageMaterial,
}

impl Fixture {
    fn new() -> Self {
        let root = std::env::temp_dir().join(format!("saltnote-links-{}", new_ulid()));
        let vault = Arc::new(VaultStore::open(root.join("source"), None).unwrap());
        let engine = Arc::new(IntelEngine::open(vault.paths().sqlite_path()).unwrap());
        let owner = create_page(&vault, "Lecture", "");
        let pdf = local_material(&vault, &owner, "pdf");
        Self {
            root,
            vault,
            engine,
            owner,
            pdf,
        }
    }

    fn request(&self) -> ListMaterialBacklinksRequest {
        ListMaterialBacklinksRequest {
            material_id: self.pdf.material_id.clone(),
            ..Default::default()
        }
    }

    fn list(&self, request: &ListMaterialBacklinksRequest) -> ListMaterialBacklinksResult {
        self.engine
            .list_material_backlinks(&self.vault, request)
            .unwrap()
    }

    fn cite(&self, hash: &str, operation_id: &str) -> String {
        let source = PdfStudySource {
            view: self
                .vault
                .find_material_view(&self.pdf.material_id)
                .unwrap()
                .unwrap(),
            source_hash: hash.into(),
            page_count: 5,
            local_binding: self
                .vault
                .get_local_material_binding(&self.pdf.material_id)
                .unwrap(),
        };
        let receipt = self
            .vault
            .commit_pdf_study(
                &source,
                operation_id,
                None,
                None,
                PdfStudyEdit::Citation(CreateMaterialCitationRequest {
                    anchor: PdfAnchorInput::Page {
                        page_index: 1,
                        label: None,
                    },
                    custom_label: None,
                }),
            )
            .unwrap();
        receipt.source_ref_ids[0].clone()
    }

    fn refresh(&self, page: &str) {
        self.engine
            .refresh_workflow_outputs(&self.vault, page)
            .unwrap();
    }
}

impl Drop for Fixture {
    fn drop(&mut self) {
        let _ = fs::remove_dir_all(&self.root);
    }
}

fn create_page(vault: &VaultStore, title: &str, body: &str) -> String {
    vault
        .create_page(title, PageMode::Study, false, vec![], body)
        .unwrap()
        .page_id
}

fn local_material(vault: &VaultStore, page_id: &str, ext: &str) -> PageMaterial {
    vault
        .add_page_material_local_link(
            page_id,
            Some("Lecture source".into()),
            &format!("handout.{ext}"),
            ext,
            None,
            42,
            "content://local/handout",
            "",
        )
        .unwrap()
}

#[test]
fn legacy_workflow_outputs_follow_live_documents_and_cards() {
    let fixture = Fixture::new();
    let f = &fixture;
    let paragraphs = vec![PdfParagraph {
        paragraph_id: "paragraph".into(),
        text: "PDFONLYEXTRACTEDTEXT".into(),
        char_start: 0,
        char_end: 20,
    }];
    let receipt = f
        .vault
        .commit_material_workflow(
            &f.owner,
            MaterialWorkflowCommitRequest {
                run_id: "v07-result",
                material_id: &f.pdf.material_id,
                source_hash: &"a".repeat(64),
                source_is_private: false,
                local_binding: Some("content://local/handout"),
                draft: &StudyDraftBundle {
                    note: Some(StudyDraftNote {
                        title: "Generated note".into(),
                        sections: vec![StudyDraftSection {
                            heading: "Summary".into(),
                            body_markdown: "Written summary".into(),
                            source_paragraph_ids: vec!["paragraph".into()],
                            selected: true,
                        }],
                        selected: true,
                    }),
                    cards: vec![StudyDraftCard {
                        front: "Question".into(),
                        back: "Answer".into(),
                        source_paragraph_ids: vec!["paragraph".into()],
                        selected: true,
                    }],
                },
                pages: &[PdfPageText {
                    page_index: 1,
                    status: PdfPageStatus::Available,
                    paragraphs,
                }],
            },
        )
        .unwrap();
    f.engine.rebuild_from_vault(&f.vault).unwrap();
    let request = ListMaterialBacklinksRequest {
        source_hash: Some("a".repeat(64)),
        page_index: Some(1),
        ..f.request()
    };
    let before = f.list(&request);
    assert_eq!(before.items.len(), 2);
    assert!(before
        .items
        .iter()
        .all(|item| item.occurrences[0].anchor_kind == Some(AnchorKind::Paragraph)));
    assert!(before
        .items
        .iter()
        .any(|item| item.from_doc_id == receipt.doc_id));
    assert!(before
        .items
        .iter()
        .any(|item| item.object_id == receipt.card_ids[0] && item.is_due == Some(true)));
    assert!(f
        .engine
        .search("PDFONLYEXTRACTEDTEXT", 10)
        .unwrap()
        .is_empty());
    assert!(f
        .engine
        .query_grounding_chunks("PDFONLYEXTRACTEDTEXT", None, true, None, 3, 1200)
        .unwrap()
        .is_empty());
    clear(&f.engine.conn.lock()).unwrap();
    assert!(f.list(&request).items.is_empty());
    f.engine.rebuild_from_vault(&f.vault).unwrap();
    assert_eq!(f.list(&request), before);

    f.vault
        .delete_page_document(&f.owner, receipt.doc_id.as_deref().unwrap())
        .unwrap();
    f.refresh(&f.owner);
    assert_eq!(f.list(&request).items.len(), 1);
    assert!(f
        .vault
        .get_page_snapshot(&f.owner)
        .unwrap()
        .workflow_receipts
        .contains_key("v07-result"));
    f.vault.delete_card(&f.owner, &receipt.card_ids[0]).unwrap();
    f.refresh(&f.owner);
    assert!(f.list(&request).items.is_empty());
}

#[test]
fn filters_recheck_privacy_versions_and_exact_references() {
    let f = Fixture::new();
    let pdf = &f.pdf.material_id;
    let ppt = local_material(&f.vault, &f.owner, "pptx").material_id;
    let hash_a = "a".repeat(64);
    let hash_b = "b".repeat(64);
    let ref_a = f.cite(&hash_a, "cite-a");
    let ref_b = f.cite(&hash_b, "cite-b");
    let markup = format!(
        "汉🙂 [a](salt-material://{pdf}?ref={ref_a}) and [again](SALT-MATERIAL://{pdf}?ref={ref_a})\n\n\
         [v2](salt-material://{pdf}?ref={ref_b}) [pdf](salt-material://{pdf}) [slides](salt-material://{ppt})\n\n\
         [encoded](salt-material://{pdf}?ref=A%2Db) [wrong material](salt-material://{ppt}?ref={ref_a})\n\n\
         ![image](salt-material://{pdf}) `[code](salt-material://{pdf})`\n\n\
         ```\n[code](salt-material://{pdf})\n```\n\n\
         [pseudo](salt-material-example://{pdf}) [invalid](salt-material://{pdf}?ref={ref_a}&page=1)"
    );
    let other = create_page(&f.vault, "Confidential title", &markup);
    f.engine.rebuild_from_vault(&f.vault).unwrap();

    let mut request = f.request();
    let whole = f.list(&request);
    assert_eq!(whole.items.len(), 1);
    assert_eq!(whole.items[0].occurrence_count, 5);
    assert_eq!(whole.stale_count, 1);
    let stale = whole.items[0]
        .occurrences
        .iter()
        .find(|o| o.is_stale)
        .unwrap();
    assert_eq!(stale.ref_id.as_deref(), Some("A%2Db"));
    assert_eq!((stale.page_index, stale.source_hash.as_ref()), (None, None));
    request.source_hash = Some(hash_a);
    request.page_index = Some(1);
    let items = f.list(&request).items;
    let note = &items[0];
    assert_eq!(note.occurrence_count, 2);
    assert_eq!(note.occurrences[0].char_offset, Some(3));
    let again = markup.find("[again]").unwrap();
    assert_eq!(
        note.occurrences[1].char_offset,
        Some(markup[..again].chars().count() as u32)
    );
    request.ref_id = Some(ref_b.clone());
    assert!(f.list(&request).items.is_empty());
    request.source_hash = Some(hash_b);
    assert_eq!(
        f.list(&request).items[0].occurrences[0].ref_id.as_deref(),
        Some(ref_b.as_str())
    );

    request = ListMaterialBacklinksRequest {
        material_only: true,
        ..f.request()
    };
    assert_eq!(f.list(&request).items[0].occurrence_count, 1);
    request.material_id = ppt.clone();
    assert_eq!(f.list(&request).items[0].occurrence_count, 1);
    request.material_only = false;
    assert!(f.list(&request).items[0].has_stale_ref);
    request.source_hash = Some("a".repeat(64));
    request.page_index = Some(1);
    assert!(f.list(&request).items.is_empty());

    f.vault
        .update_page_meta(&other, None, None, Some(true), None)
        .unwrap();
    request = f.request();
    assert_eq!(f.list(&request), ListMaterialBacklinksResult::default());
    request.include_private = true;
    let hidden = f.list(&request);
    assert_eq!(hidden.stale_count, 1);
    assert!(hidden.items[0].is_private_source);
    assert_eq!(hidden.items[0].from_page_title, "Confidential title");
    f.vault
        .update_page_meta(&f.owner, None, None, Some(true), None)
        .unwrap();
    request.include_private = false;
    assert_eq!(f.list(&request), hidden);
    f.vault
        .update_page_meta(&f.owner, None, None, Some(false), None)
        .unwrap();
    f.vault
        .update_page_meta(&other, None, None, Some(false), None)
        .unwrap();
    let restored = f.list(&request);
    assert_eq!(restored.stale_count, whole.stale_count);
    assert_eq!(restored.items[0].occurrences, whole.items[0].occurrences);
    assert!(!restored.items[0].is_private_source);

    f.vault
        .update_page_body(&other, &format!("[replacement](salt-material://{pdf})"))
        .unwrap();
    assert!(f.list(&request).items.is_empty());
    f.refresh(&other);
    assert_eq!(f.list(&request).items[0].occurrence_count, 1);
    f.vault.delete_page(&other).unwrap();
    assert!(f.list(&request).items.is_empty());
    f.refresh(&other);
    let count: usize = f
        .engine
        .conn
        .lock()
        .query_row(
            "SELECT count(*) FROM material_mentions WHERE from_page_id = ?1",
            [&other],
            |row| row.get(0),
        )
        .unwrap();
    assert_eq!(count, 0);
}

#[test]
fn sync_before_target_resolves_through_join_and_refresh_failure_can_be_retried() {
    let f = Fixture::new();
    let hash = "a".repeat(64);
    let reference = f.cite(&hash, "sync-ref");
    let body = format!(
        "[source](salt-material://{}?ref={reference})",
        f.pdf.material_id
    );
    let other = create_page(&f.vault, "Cross-page note", &body);
    let remote = Arc::new(VaultStore::open(f.root.join("receiving"), None).unwrap());
    let engine = Arc::new(IntelEngine::open(remote.paths().sqlite_path()).unwrap());
    let packets = f
        .vault
        .export_diff_packets_against(&remote.export_page_version_vectors())
        .unwrap();
    let runtime = tokio::runtime::Builder::new_current_thread()
        .build()
        .unwrap();
    runtime.block_on(async {
        engine.spawn_background_listener(Arc::clone(&remote));
        let request = ListMaterialBacklinksRequest {
            source_hash: Some(hash),
            page_index: Some(1),
            ..f.request()
        };
        let import = |page_id: &str| {
            let packet = packets
                .iter()
                .find(|packet| packet.page_id == page_id)
                .unwrap();
            remote
                .import_delta_packet_bytes(&serde_json::to_vec(packet).unwrap())
                .unwrap();
        };
        import(&other);
        tokio::task::yield_now().await;
        let indexed_mentions: u32 = engine
            .conn
            .lock()
            .query_row("SELECT count(*) FROM material_mentions", [], |row| {
                row.get(0)
            })
            .unwrap();
        assert_eq!(indexed_mentions, 1);
        assert!(engine
            .list_material_backlinks(&remote, &request)
            .unwrap()
            .items
            .is_empty());
        import(&f.owner);
        tokio::task::yield_now().await;
        let resolved = engine.list_material_backlinks(&remote, &request).unwrap();
        assert_eq!(resolved.items[0].from_page_id, other);
        assert_eq!(
            resolved.items[0].occurrences[0].ref_id.as_deref(),
            Some(reference.as_str())
        );

        engine
            .conn
            .lock()
            .execute_batch(
                "CREATE TRIGGER fail_refresh BEFORE INSERT ON material_mentions
             BEGIN SELECT RAISE(FAIL, 'injected index failure'); END;",
            )
            .unwrap();
        remote
            .update_page_body(&other, &format!("{body} {body}"))
            .unwrap();
        tokio::task::yield_now().await;
        let pending = engine.list_material_backlinks(&remote, &request).unwrap();
        assert!(pending.index_refresh_pending);
        assert_eq!(pending.items[0].occurrence_count, 1);
        engine
            .conn
            .lock()
            .execute_batch("DROP TRIGGER fail_refresh")
            .unwrap();
        engine.rebuild_from_vault(&remote).unwrap();
        let recovered = engine.list_material_backlinks(&remote, &request).unwrap();
        assert!(!recovered.index_refresh_pending);
        assert_eq!(recovered.items[0].occurrence_count, 2);

        remote.delete_page(&f.owner).unwrap();
        tokio::task::yield_now().await;
        let remaining: u32 = engine
            .conn
            .lock()
            .query_row(
                "SELECT count(*) FROM material_mentions WHERE from_page_id = ?1",
                [&other],
                |row| row.get(0),
            )
            .unwrap();
        assert_eq!(remaining, 2);
        assert!(engine
            .list_material_backlinks(&remote, &request)
            .unwrap()
            .items
            .is_empty());
    });
}

#[test]
fn pagination_uses_visible_object_ids_and_stable_keysets() {
    let f = Fixture::new();
    let material = &f.pdf.material_id;
    for index in 0..37 {
        f.vault
            .create_page_document(
                &f.owner,
                Some(format!("Document {index}")),
                &format!("[source](salt-material://{material})"),
            )
            .unwrap();
    }
    create_page(&f.vault, "No link", "Unrelated");
    let private = create_page(
        &f.vault,
        "Hidden",
        &format!("[private](salt-material://{material}?ref=missing)"),
    );
    f.vault
        .update_page_meta(&private, None, None, Some(true), None)
        .unwrap();
    f.engine.rebuild_from_vault(&f.vault).unwrap();
    let mut request = f.request();
    let first = f.list(&request);
    assert_eq!(first.items.len(), 30);
    assert_eq!(first.stale_count, 0);
    assert!(first.next_cursor.is_some());
    request.cursor = first.next_cursor.clone();
    let second = f.list(&request);
    assert_eq!(second.items.len(), 7);
    assert!(second.next_cursor.is_none());
    assert_eq!(second.stale_count, 0);
    assert_eq!(f.list(&request), second);
    let all = f.list(&ListMaterialBacklinksRequest {
        limit: Some(100),
        ..f.request()
    });
    assert_eq!([first.items, second.items].concat(), all.items);
}
