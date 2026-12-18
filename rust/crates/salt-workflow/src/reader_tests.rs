use super::*;
use crate::MAX_PDF_FILE_BYTES;
use lopdf::{
    dictionary, Document, EncryptionState, EncryptionVersion, Object, Permissions, Stream,
};
use salt_types::{
    NamedPageRange, PageMaterial, PageMode, PageRange, ReaderBookmark, ReaderViewportPrefs,
};

struct TestDir(PathBuf);

impl TestDir {
    fn new() -> Self {
        let path = std::env::temp_dir().join(format!("saltnote-reader-{}", new_ulid()));
        fs::create_dir_all(&path).unwrap();
        Self(path)
    }
}

impl Drop for TestDir {
    fn drop(&mut self) {
        let _ = fs::remove_dir_all(&self.0);
    }
}

struct Fixture {
    dir: TestDir,
    vault: VaultStore,
    reader: ReaderManager,
    page: String,
}

impl Fixture {
    fn new() -> Self {
        let dir = TestDir::new();
        let vault = VaultStore::open(dir.0.join("vault"), None).unwrap();
        let reader = ReaderManager::new(Arc::new(WorkflowStore::open(&vault).unwrap()));
        let page = vault
            .create_page("Reader", PageMode::Study, false, vec![], "")
            .unwrap()
            .page_id;
        Self {
            dir,
            vault,
            reader,
            page,
        }
    }

    fn local(&self, path: &Path) -> PageMaterial {
        self.link(path.to_str().unwrap())
    }

    fn link(&self, binding: &str) -> PageMaterial {
        self.vault
            .add_page_material_local_link(
                &self.page,
                None,
                "lecture.pdf",
                "pdf",
                None,
                0,
                binding,
                "",
            )
            .unwrap()
    }

    fn asset(&self, path: &Path) -> PageMaterial {
        self.vault
            .import_page_material_from_file(
                &self.page,
                path.to_str().unwrap(),
                None,
                None,
                None,
                "",
            )
            .unwrap()
    }

    fn open(&self, material: &PageMaterial) -> ReaderSession {
        self.reader
            .open_reader_session(&self.vault, &material.material_id, None, None)
            .unwrap()
    }

    fn pdf(&self, name: &str, content: &[PageContent]) -> PathBuf {
        let path = self.dir.0.join(name);
        document(content, true).save(&path).unwrap();
        path
    }

    fn assert_open_error(
        &self,
        material: &PageMaterial,
        expected: Option<&str>,
        code: PdfErrorCode,
    ) {
        assert_pdf_error(
            self.reader
                .open_reader_session(&self.vault, &material.material_id, expected, None)
                .unwrap_err(),
            code,
        );
    }
}

fn assert_pdf_error(error: SaltError, expected: PdfErrorCode) {
    assert!(
        matches!(error, SaltError::PdfExtraction { code, .. } if code == expected),
        "{error}"
    );
}

#[derive(Clone, Copy)]
enum PageContent<'a> {
    Text(&'a str),
    Blank,
    Broken,
    Padded(usize),
}

fn document(contents: &[PageContent<'_>], crop: bool) -> Document {
    let mut doc = Document::with_version("1.5");
    let root = doc.new_object_id();
    let branch = doc.new_object_id();
    let media = doc.add_object(vec![0.into(), 0.into(), 600.into(), 800.into()]);
    let font = doc.add_object(dictionary! {
        "Type" => "Font", "Subtype" => "Type1", "BaseFont" => "Helvetica",
    });
    let mut kids = Vec::new();
    for (index, content) in contents.iter().enumerate() {
        let stream = match content {
            PageContent::Text(text) => Stream::new(
                dictionary! {},
                format!("BT /F1 12 Tf 40 600 Td ({text}) Tj ET").into_bytes(),
            ),
            PageContent::Blank => Stream::new(dictionary! {}, Vec::new()),
            PageContent::Broken => {
                Stream::new(dictionary! { "Filter" => "UnknownDecode" }, vec![0])
            }
            PageContent::Padded(bytes) => Stream::new(dictionary! {}, vec![b' '; *bytes]),
        };
        let stream = doc.add_object(stream);
        let mut page = dictionary! {
            "Type" => "Page", "Parent" => branch, "Contents" => stream,
            "Resources" => dictionary! { "Font" => dictionary! { "F1" => font } },
        };
        if index == 0 {
            page.set("CropBox", Object::Null);
            page.set("Rotate", Object::Null);
        }
        if index == 1 {
            page.set("Rotate", -90);
            page.set(
                "CropBox",
                vec![20.into(), 30.into(), 620.into(), 730.into()],
            );
            page.set("UserUnit", 2);
        }
        kids.push(Object::Reference(doc.add_object(page)));
    }
    let mut branch_dict = dictionary! {
        "Type" => "Pages", "Parent" => root, "Count" => kids.len() as i64, "Kids" => kids,
    };
    if crop {
        let crop = doc.add_object(vec![10.into(), 20.into(), 310.into(), 620.into()]);
        branch_dict.set("CropBox", crop);
    }
    doc.objects.insert(branch, branch_dict.into());
    doc.objects.insert(root, dictionary! {
        "Type" => "Pages", "Count" => contents.len() as i64, "Kids" => vec![Object::Reference(branch)],
        "MediaBox" => media, "Rotate" => 450,
    }.into());
    let catalog = doc.add_object(dictionary! { "Type" => "Catalog", "Pages" => root });
    doc.trailer.set("Root", catalog);
    doc
}

#[test]
fn reader_resolves_inherited_page_geometry_and_accepts_scans() {
    let fixture = Fixture::new();
    let file = fixture.pdf(
        "geometry.pdf",
        &[PageContent::Blank, PageContent::Text("Reader")],
    );
    let material = fixture.local(&file);
    let session = fixture.open(&material);
    assert_eq!(session.page_count, 2);
    assert_eq!(session.source_status, MaterialSourceStatus::Ready);
    assert!(session.capabilities.can_render);
    let first = fixture
        .reader
        .read_pdf_page(&fixture.vault, &session.session_id, 0)
        .unwrap();
    assert_eq!(first.page_text.status, PdfPageStatus::NoTextLayer);
    assert!(first.page_text.paragraphs.is_empty());
    assert_eq!(first.geometry.crop_box, [10.0, 20.0, 310.0, 620.0]);
    assert_eq!(first.geometry.rotation_deg, 90);
    assert_eq!(
        [first.geometry.width_pts, first.geometry.height_pts],
        [600.0, 300.0]
    );
    assert_eq!(
        [first.geometry.logical_width, first.geometry.logical_height],
        [1600.0, 800.0]
    );
    let second = fixture
        .reader
        .read_pdf_page(&fixture.vault, &session.session_id, 1)
        .unwrap();
    assert_eq!(second.geometry.crop_box, [20.0, 30.0, 600.0, 730.0]);
    assert_eq!(second.geometry.rotation_deg, 270);
    assert_eq!(
        [second.geometry.width_pts, second.geometry.height_pts],
        [1400.0, 1160.0]
    );

    let fallback = fixture.dir.0.join("fallback.pdf");
    document(&[PageContent::Blank], false)
        .save(&fallback)
        .unwrap();
    let session = fixture.open(&fixture.local(&fallback));
    let geometry = fixture
        .reader
        .read_pdf_page(&fixture.vault, &session.session_id, 0)
        .unwrap()
        .geometry;
    assert_eq!(geometry.crop_box, [0.0, 0.0, 600.0, 800.0]);
}

#[test]
fn local_sessions_share_immutable_reader_snapshots_until_last_close() {
    let fixture = Fixture::new();
    let path = fixture.pdf("local.pdf", &[PageContent::Text("Version one")]);
    let material = fixture.local(&path);
    let first = fixture.open(&material);
    let second = fixture.open(&material);
    assert_ne!(first.session_id, second.session_id);
    assert_eq!(first.render_path, second.render_path);
    let snapshot = Path::new(&first.render_path);
    assert!(snapshot.starts_with(
        fixture
            .vault
            .paths()
            .local_dir()
            .canonicalize()
            .unwrap()
            .join("reader_snapshots")
    ));
    assert!(fs::metadata(snapshot).unwrap().permissions().readonly());
    assert!(!format!("{first:?}").contains(&first.render_path));

    document(&[PageContent::Text("Version two")], true)
        .save(&path)
        .unwrap();
    fixture.assert_open_error(
        &material,
        Some(&first.source_hash),
        PdfErrorCode::SourceVersionChanged,
    );
    let third = fixture.open(&material);
    assert_ne!(third.source_hash, first.source_hash);
    assert_eq!(
        fixture
            .reader
            .read_pdf_page(&fixture.vault, &first.session_id, 0)
            .unwrap()
            .page_text
            .paragraphs[0]
            .text,
        "Version one"
    );
    fixture.reader.close_reader_session(&first.session_id);
    fixture.reader.close_reader_session(&first.session_id);
    assert!(snapshot.is_file());
    fixture.reader.close_reader_session(&second.session_id);
    assert!(!snapshot.exists());
    assert!(Path::new(&third.render_path).is_file());
    fixture
        .reader
        .close_sessions_for_material(&material.material_id);
    assert!(!Path::new(&third.render_path).exists());
    assert!(path.is_file());
    assert_pdf_error(
        fixture
            .reader
            .read_pdf_page(&fixture.vault, &first.session_id, 0)
            .unwrap_err(),
        PdfErrorCode::SessionInvalid,
    );
}

#[test]
fn startup_removes_orphans_without_removing_live_reader_files() {
    let fixture = Fixture::new();
    let source = fixture.pdf("live.pdf", &[PageContent::Blank]);
    let live = fixture.open(&fixture.local(&source));
    let local = fixture.vault.paths().local_dir();
    let snapshots = local.join("reader_snapshots");
    let orphan = snapshots.join("orphan.pdf.tmp");
    let owner = snapshots.join("owner-orphan");
    fs::create_dir(&owner).unwrap();
    fs::write(owner.join("crashed.pdf"), b"abandoned").unwrap();
    fs::write(&orphan, b"abandoned").unwrap();
    let other = WorkflowStore::open(&fixture.vault).unwrap();
    assert!(!orphan.exists());
    assert!(!owner.exists());
    assert!(Path::new(&live.render_path).is_file());
    let workflow_file = local.join("workflow_snapshots").join("workflow.pdf");
    fs::write(&workflow_file, b"workflow").unwrap();
    fixture
        .reader
        .search_pdf_text(
            &live.session_id,
            "text",
            None,
            None,
            &CancellationToken::new(),
            |_| {},
        )
        .unwrap();
    fixture.reader.close_all_sessions();
    drop(other);
    assert!(workflow_file.is_file());
    assert!(!Path::new(&live.render_path).exists());
}

#[test]
fn vault_asset_hash_missing_and_local_open_failures_are_structured() {
    let fixture = Fixture::new();
    let source = fixture.pdf("asset.pdf", &[PageContent::Text("Asset")]);
    let asset = fixture.asset(&source);
    let session = fixture.open(&asset);
    let asset_path = fixture
        .vault
        .asset_abs_path_checked(asset.asset_rel_path.as_deref().unwrap())
        .unwrap();
    assert_eq!(Path::new(&session.render_path), asset_path);
    assert_eq!(Some(&session.source_hash), asset.asset_hash.as_ref());
    fixture.reader.close_reader_session(&session.session_id);
    assert!(asset_path.exists());
    fs::write(&asset_path, b"changed").unwrap();
    fixture.assert_open_error(&asset, None, PdfErrorCode::SourceVersionChanged);
    fs::remove_file(&asset_path).unwrap();
    fixture.assert_open_error(&asset, None, PdfErrorCode::VaultAssetPending);

    let missing = fixture.dir.0.join("missing.pdf");
    fixture.assert_open_error(&fixture.local(&missing), None, PdfErrorCode::FileMissing);
    let corrupt = fixture.dir.0.join("corrupt.pdf");
    fs::write(&corrupt, b"%PDF-1.7\nAn invalid structure").unwrap();
    fixture.assert_open_error(&fixture.local(&corrupt), None, PdfErrorCode::Corrupted);
    let large = fixture.dir.0.join("large.pdf");
    File::create(&large)
        .unwrap()
        .set_len(MAX_PDF_FILE_BYTES + 1)
        .unwrap();
    fixture.assert_open_error(
        &fixture.local(&large),
        None,
        PdfErrorCode::InputLimitExceeded,
    );
    #[cfg(unix)]
    {
        use std::os::unix::fs::PermissionsExt;
        let denied = fixture.pdf("denied.pdf", &[PageContent::Blank]);
        fs::set_permissions(&denied, fs::Permissions::from_mode(0o000)).unwrap();
        if File::open(&denied).is_err() {
            fixture.assert_open_error(
                &fixture.local(&denied),
                None,
                PdfErrorCode::PermissionDenied,
            );
        }
    }
}

#[test]
fn reader_reports_encrypted_pdf_and_invalid_declared_page_count() {
    let fixture = Fixture::new();
    let secure = fixture.dir.0.join("encrypted.pdf");
    let mut pdf = document(&[PageContent::Blank], true);
    let id = Object::string_literal("reader encrypted test");
    pdf.trailer.set("ID", vec![id.clone(), id]);
    let encryption = EncryptionState::try_from(EncryptionVersion::V1 {
        document: &pdf,
        owner_password: "owner",
        user_password: "secret",
        permissions: Permissions::all(),
    })
    .unwrap();
    pdf.encrypt(&encryption).unwrap();
    pdf.save(&secure).unwrap();
    fixture.assert_open_error(&fixture.local(&secure), None, PdfErrorCode::Encrypted);

    let invalid = fixture.dir.0.join("wrong-count.pdf");
    let mut pdf = document(&[PageContent::Blank], true);
    let root = pdf
        .catalog()
        .unwrap()
        .get(b"Pages")
        .unwrap()
        .as_reference()
        .unwrap();
    pdf.get_dictionary_mut(root).unwrap().set("Count", 5);
    pdf.save(&invalid).unwrap();
    fixture.assert_open_error(
        &fixture.local(&invalid),
        None,
        PdfErrorCode::PageCountMismatch,
    );
}

#[test]
fn controlled_staging_matches_the_material_and_consumes_the_open_handle() {
    let fixture = Fixture::new();
    let source = fixture.pdf("staged.pdf", &[PageContent::Text("From content URI")]);
    let binding = "content://provider/document/lecture";
    let material = fixture.link(binding);
    let other = fixture.link(binding);
    let open = |id: &str, path: &str| {
        fixture
            .reader
            .open_reader_session(&fixture.vault, id, None, Some(path))
    };
    assert_pdf_error(
        fixture
            .reader
            .prepare_staged_input(
                &fixture.vault,
                &material.material_id,
                "content://provider/document/different",
            )
            .unwrap_err(),
        PdfErrorCode::PermissionDenied,
    );
    assert_pdf_error(
        open(&material.material_id, source.to_str().unwrap()).unwrap_err(),
        PdfErrorCode::PermissionDenied,
    );
    let stage = fixture
        .reader
        .prepare_staged_input(&fixture.vault, &material.material_id, binding)
        .unwrap();
    fs::copy(&source, &stage).unwrap();
    assert_pdf_error(
        open(&other.material_id, &stage).unwrap_err(),
        PdfErrorCode::PermissionDenied,
    );
    assert!(Path::new(&stage).exists());
    let session = open(&material.material_id, &stage).unwrap();
    assert!(!Path::new(&stage).exists());
    assert!(Path::new(&session.render_path).exists());
    assert_pdf_error(
        open(&material.material_id, &stage).unwrap_err(),
        PdfErrorCode::PermissionDenied,
    );
    let staged = fixture
        .reader
        .prepare_staged_input(&fixture.vault, &material.material_id, binding)
        .unwrap();
    fixture
        .reader
        .update_material_source(&material.material_id, || {
            fixture.vault.rebind_local_material_link(
                &material.material_id,
                "content://provider/document/new",
            )
        })
        .unwrap();
    assert!(!Path::new(&staged).exists());
    assert!(!Path::new(&session.render_path).exists());
}

#[test]
fn read_page_checks_sqlite_first_and_reuses_resident_documents_on_cache_miss() {
    let fixture = Fixture::new();
    let source = fixture.pdf(
        "text.pdf",
        &[
            PageContent::Text("One"),
            PageContent::Text("Two"),
            PageContent::Blank,
        ],
    );
    let session = fixture.open(&fixture.local(&source));
    let read = |page| {
        fixture
            .reader
            .read_pdf_page(&fixture.vault, &session.session_id, page)
    };
    let first = read(0).unwrap();
    assert!(matches!(read(3), Err(SaltError::InvalidInput(_))));
    // The first extraction and a cache miss on page two use the already parsed document.
    remove_file(Path::new(&session.render_path)).unwrap();
    let second = read(1).unwrap();
    assert_eq!(second.page_text.paragraphs[0].text, "Two");
    for index in 0..MAX_RESIDENT_DOCUMENTS {
        let file = fixture.pdf(
            &format!("{index}.pdf"),
            &[PageContent::Text(&format!("New book {index}"))],
        );
        fixture.open(&fixture.local(&file));
    }
    let state = fixture.reader.state.lock();
    assert_eq!(state.documents.len(), MAX_RESIDENT_DOCUMENTS);
    assert!(!state
        .documents
        .iter()
        .any(|(hash, _)| hash == &session.source_hash));
    drop(state);
    assert_eq!(read(0).unwrap(), first);
    assert_eq!(read(1).unwrap(), second);
    assert_pdf_error(read(2).unwrap_err(), PdfErrorCode::FileMissing);
}

#[test]
fn search_prioritizes_the_current_page_and_resumes_at_the_first_unfinished_page() {
    let fixture = Fixture::new();
    let mut contents = vec![PageContent::Text("Finding a MATCH"); 62];
    contents[0] = PageContent::Blank;
    contents[60] = PageContent::Broken;
    let path = fixture.pdf("search.pdf", &contents);
    let session = fixture.open(&fixture.local(&path));
    let cancel = CancellationToken::new();
    let mut events = Vec::new();
    let first = fixture
        .reader
        .search_pdf_text(
            &session.session_id,
            "match",
            Some(61),
            None,
            &cancel,
            |progress| events.push(progress),
        )
        .unwrap();
    assert_eq!(first.hits[0].page_index, 61);
    assert_eq!(first.hits[0].char_offset, 10);
    assert_eq!(first.hits[1].page_index, 1);
    assert_eq!(first.unextractable_pages, [0]);
    assert_eq!(first.pages_searched, 60);
    assert_eq!(first.next_page_index, Some(59));
    assert_eq!(events.first().unwrap().page_index, 61);
    assert_eq!(events.last().unwrap().page_index, 58);
    let progress_json = serde_json::to_value(events.last().unwrap()).unwrap();
    assert_eq!(progress_json.as_object().unwrap().len(), 6);
    assert!(!progress_json.to_string().contains("MATCH"));

    let second = fixture
        .reader
        .search_pdf_text(
            &session.session_id,
            "match",
            Some(61),
            first.next_page_index,
            &cancel,
            |_| {},
        )
        .unwrap();
    assert_eq!(second.pages_searched, 2);
    assert_eq!(
        second
            .hits
            .iter()
            .map(|hit| hit.page_index)
            .collect::<Vec<_>>(),
        [59]
    );
    assert_eq!(second.unextractable_pages, [60]);
    assert_eq!(second.next_page_index, None);
    assert!(matches!(
        fixture.reader.search_pdf_text(
            &session.session_id,
            "match",
            Some(62),
            None,
            &cancel,
            |_| {},
        ),
        Err(SaltError::InvalidInput(_))
    ));
}

#[test]
fn search_defers_budget_failures_then_skips_a_page_that_exceeds_a_fresh_batch() {
    let mut fixture = Fixture::new();
    fixture.reader = fixture.reader.with_cache_capacity(0);
    let file = fixture.pdf(
        "budget.pdf",
        &[
            PageContent::Text("Match"),
            PageContent::Padded(2048),
            PageContent::Text("Match again"),
        ],
    );
    let session = fixture.open(&fixture.local(&file));
    let cancel = CancellationToken::new();
    let run = |start_page_index| {
        fixture
            .reader
            .run_search(
                SearchBatch {
                    session_id: &session.session_id,
                    query: "match",
                    current_page_index: None,
                    start_page_index,
                    budget: ExtractionBudget {
                        max_decompressed_bytes: 1024,
                        ..ExtractionBudget::default()
                    },
                    cancel: &cancel,
                },
                |_| {},
            )
            .unwrap()
    };
    let first = run(None);
    assert_eq!(first.pages_searched, 1);
    assert_eq!(first.next_page_index, Some(1));
    assert!(first.skipped_budget_pages.is_empty());
    let second = run(first.next_page_index);
    assert_eq!(second.skipped_budget_pages, [1]);
    assert_eq!(second.next_page_index, Some(2));
    let last = run(second.next_page_index);
    assert_eq!(last.hits[0].page_index, 2);
    assert_eq!(last.next_page_index, None);
    assert!(fixture
        .reader
        .store
        .cached_page(&session.material_id, &session.source_hash, 2)
        .unwrap()
        .is_none());
}

#[test]
fn search_cancels_in_progress_and_allows_reentrant_session_close() {
    let fixture = Fixture::new();
    let path = fixture.pdf("cancel.pdf", &[PageContent::Text("Matching"); 3]);
    let session = fixture.open(&fixture.local(&path));
    let cancel = CancellationToken::new();
    let mut visited = Vec::new();
    let result = fixture.reader.search_pdf_text(
        &session.session_id,
        "matching",
        Some(1),
        None,
        &cancel,
        |progress| {
            visited.push(progress.page_index);
            cancel.cancel();
        },
    );
    assert!(matches!(result, Err(SaltError::Cancelled)));
    assert_eq!(visited, [1]);

    let result = fixture.reader.search_pdf_text(
        &session.session_id,
        "matching",
        None,
        None,
        &CancellationToken::new(),
        |_| {
            fixture.reader.close_reader_session(&session.session_id);
        },
    );
    assert!(matches!(result, Err(SaltError::Cancelled)));
    assert!(!Path::new(&session.render_path).exists());
}

#[test]
fn prefs_validate_and_persist_by_material_and_exact_version() {
    let Fixture {
        dir,
        vault,
        reader,
        page,
    } = Fixture::new();
    let source = dir.0.join("preferences.pdf");
    document(&[PageContent::Blank; 3], false)
        .save(&source)
        .unwrap();
    let link = || {
        vault
            .add_page_material_local_link(
                &page,
                None,
                "preferences.pdf",
                "pdf",
                None,
                0,
                source.to_str().unwrap(),
                "",
            )
            .unwrap()
    };
    let first = link();
    let second = link();
    let open = |reader: &ReaderManager, vault: &VaultStore, material: &PageMaterial| {
        reader
            .open_reader_session(vault, &material.material_id, None, None)
            .unwrap()
    };
    let session = open(&reader, &vault, &first);
    let other = open(&reader, &vault, &second);
    assert_eq!(session.source_hash, other.source_hash);
    let supplied = ReaderPrefs {
        viewport: ReaderViewportPrefs {
            page_index: 9,
            zoom: 20.0,
            center_x: -0.5,
            center_y: 2.0,
        },
        bookmarks: vec![ReaderBookmark {
            page_index: 1,
            label: " Review ".into(),
        }],
        named_ranges: vec![NamedPageRange {
            name: " Chapter ".into(),
            ranges: vec![
                PageRange {
                    start_page: 1,
                    end_page: 2,
                },
                PageRange {
                    start_page: 0,
                    end_page: 1,
                },
            ],
        }],
    };
    let saved = reader
        .save_reader_prefs(&session.session_id, supplied)
        .unwrap();
    assert_eq!(
        saved.viewport,
        ReaderViewportPrefs {
            page_index: 2,
            zoom: 8.0,
            center_x: 0.0,
            center_y: 1.0
        }
    );
    assert_eq!(
        saved.named_ranges[0].ranges,
        [PageRange {
            start_page: 0,
            end_page: 2
        }]
    );
    assert_eq!(saved.bookmarks[0].label, "Review");
    assert_eq!(
        reader.get_reader_prefs(&other.session_id).unwrap(),
        ReaderPrefs::default()
    );
    let mut invalid = saved.clone();
    invalid.bookmarks[0].page_index = 3;
    assert!(reader
        .save_reader_prefs(&session.session_id, invalid)
        .is_err());
    assert_eq!(reader.get_reader_prefs(&session.session_id).unwrap(), saved);

    let original = fs::read(&source).unwrap();
    document(&[PageContent::Text("New version"); 3], false)
        .save(&source)
        .unwrap();
    let newer = open(&reader, &vault, &first);
    assert_ne!(newer.source_hash, session.source_hash);
    assert_eq!(
        reader.get_reader_prefs(&newer.session_id).unwrap(),
        ReaderPrefs::default()
    );
    fs::write(&source, original).unwrap();
    vault.flush_all_dirty_deltas().unwrap();
    drop(reader);
    drop(vault);
    let vault = VaultStore::open(dir.0.join("vault"), None).unwrap();
    let workflow = Arc::new(WorkflowStore::open(&vault).unwrap());
    assert_eq!(
        workflow
            .reader_prefs_for_source(&first.material_id, &session.source_hash)
            .unwrap(),
        Some(saved.clone())
    );
    let reader = ReaderManager::new(workflow);
    let reopened = open(&reader, &vault, &first);
    assert_eq!(
        reader.get_reader_prefs(&reopened.session_id).unwrap(),
        saved
    );
}

#[test]
fn study_regions_and_paragraphs_resolve_against_the_physical_pdf() {
    use salt_types::{
        AnchorKind, ApplyPdfAnnotationRequest, CreateMaterialCitationRequest, NormalizedRect,
        PageTransform, PdfAnnotationKind,
    };
    let fixture = Fixture::new();
    let path = fixture.dir.0.join("rotated.pdf");
    let mut pdf = document(&[PageContent::Text("Source paragraph"); 4], true);
    for ((_, id), rotation) in pdf.get_pages().into_iter().zip([0, 90, 180, 270]) {
        let page = pdf.get_dictionary_mut(id).unwrap();
        page.set("Rotate", rotation);
        page.set(
            "CropBox",
            vec![10.into(), 20.into(), 310.into(), 620.into()],
        );
        page.set("UserUnit", 1);
    }
    pdf.save(&path).unwrap();
    let material = fixture.local(&path);
    let session = fixture.open(&material);
    let session_id = &session.session_id;
    let resolve = |id: &str| {
        fixture
            .reader
            .store
            .resolve_material_source(&fixture.vault, &material.material_id, id, None)
            .unwrap()
    };
    for (page_index, rotation) in [0, 90, 180, 270].into_iter().enumerate() {
        let page_index = page_index as u32;
        let page = fixture
            .reader
            .read_pdf_page(&fixture.vault, session_id, page_index)
            .unwrap();
        assert_eq!(page.geometry.rotation_deg, rotation);
        assert_eq!(page.geometry.crop_box, [10.0, 20.0, 310.0, 620.0]);
        let rect = NormalizedRect {
            x0: 0.15,
            y0: 0.2,
            x1: 0.65,
            y1: 0.8,
        };
        let anchor = PdfAnchorInput::Region {
            page_index,
            rect,
            geometry: page.geometry,
            label: Some("Diagram".into()),
        };
        let receipt = fixture
            .reader
            .commit_pdf_study(
                &fixture.vault,
                session_id,
                Some(page_index),
                &format!("region-{page_index}"),
                PdfStudyEdit::Annotation(ApplyPdfAnnotationRequest::Create {
                    annotation_id: None,
                    anchor,
                    kind: PdfAnnotationKind::RegionBox,
                    color_argb: 0x80ff0000,
                    note_text: "Figure".into(),
                }),
                None,
            )
            .unwrap();
        let resolved = resolve(&receipt.source_ref_ids[0]);
        assert_eq!(resolved.status, MaterialSourceStatus::Ready);
        assert_eq!(resolved.page_index, Some(page_index));
        assert!(resolved.paragraphs.is_empty());
        assert!(resolved.paragraph_id.is_none());
        assert!(resolved.anchor_fallback_reason.is_none());
        assert_eq!(resolved.excerpt.as_deref(), Some("Diagram"));
        assert_eq!(resolved.source_ref.unwrap().paragraph_id, "");
        let detail = resolved.anchor_detail.unwrap();
        assert_eq!(detail.kind, AnchorKind::Region);
        assert_eq!(detail.rect, Some(rect));
        let transform = PageTransform::new(detail.geometry.unwrap(), [0.0, 0.0], 1.0).unwrap();
        let corner = transform.pdf_to_normalized([10.0, 20.0]);
        assert_eq!(
            corner,
            match rotation {
                0 => [0.0, 1.0],
                90 => [0.0, 0.0],
                180 => [1.0, 0.0],
                270 => [1.0, 1.0],
                _ => unreachable!(),
            }
        );
        assert_eq!(transform.normalized_to_pdf(corner), [10.0, 20.0]);
    }

    let page = fixture
        .reader
        .read_pdf_page(&fixture.vault, session_id, 0)
        .unwrap();
    let paragraph = page.page_text.paragraphs.first().unwrap();
    let paragraph_id = paragraph.paragraph_id.clone();
    let mut anchor = PdfAnchorInput::Paragraph {
        page_index: 0,
        paragraph_id: paragraph_id.clone(),
        excerpt: paragraph.text.clone(),
        extractor_version: page.extractor_version,
        paragraph_hash: page.paragraph_hashes[&paragraph_id].clone(),
    };
    let highlight = fixture
        .reader
        .commit_pdf_study(
            &fixture.vault,
            session_id,
            Some(0),
            "highlight",
            PdfStudyEdit::Annotation(ApplyPdfAnnotationRequest::Create {
                annotation_id: None,
                anchor: anchor.clone(),
                kind: PdfAnnotationKind::ParagraphHighlight,
                color_argb: 0x80ffaa00,
                note_text: String::new(),
            }),
            None,
        )
        .unwrap();
    assert_eq!(
        resolve(&highlight.source_ref_ids[0])
            .paragraph_id
            .as_deref(),
        Some(paragraph_id.as_str())
    );
    let page = fixture
        .reader
        .read_pdf_page(&fixture.vault, session_id, 0)
        .unwrap();
    assert_eq!(
        (
            page.highlight_count,
            page.annotation_count,
            page.ink_stroke_count
        ),
        (1, 2, 0)
    );

    let PdfAnchorInput::Paragraph { paragraph_hash, .. } = &mut anchor else {
        unreachable!()
    };
    *paragraph_hash = "0".repeat(64);
    let request = |anchor| {
        PdfStudyEdit::Citation(CreateMaterialCitationRequest {
            anchor,
            custom_label: None,
        })
    };
    assert!(matches!(
        fixture.reader.commit_pdf_study(
            &fixture.vault,
            session_id,
            None,
            "wrong-paragraph",
            request(anchor.clone()),
            None,
        ),
        Err(SaltError::InvalidInput(_))
    ));
    let study = Arc::clone(
        &fixture
            .reader
            .state
            .lock()
            .session(session_id)
            .unwrap()
            .study,
    );
    // Simulate a reference synced from another extractor implementation.
    let stale = fixture
        .vault
        .commit_pdf_study(&study, "stale-paragraph", None, None, request(anchor))
        .unwrap();
    let fallback = resolve(&stale.source_ref_ids[0]);
    assert_eq!(
        fallback.anchor_fallback_reason.as_deref(),
        Some("paragraph_no_unique_match")
    );
    assert!(fallback.paragraph_id.is_none());
    assert_eq!(fallback.page_index, Some(0));
    assert_eq!(fallback.excerpt.as_deref(), Some(paragraph.text.as_str()));

    let geometry = PageGeometry::from_crop_box([20.0, 30.0, 320.0, 630.0], 0).unwrap();
    let shifted = fixture
        .vault
        .commit_pdf_study(
            &study,
            "stale-region",
            None,
            None,
            request(PdfAnchorInput::Region {
                page_index: 0,
                rect: NormalizedRect {
                    x0: 0.1,
                    y0: 0.1,
                    x1: 0.5,
                    y1: 0.5,
                },
                geometry,
                label: Some("Earlier crop".into()),
            }),
        )
        .unwrap();
    let fallback = resolve(&shifted.source_ref_ids[0]);
    assert_eq!(
        fallback.anchor_fallback_reason.as_deref(),
        Some("page_geometry_mismatch")
    );
    assert_eq!(fallback.excerpt.as_deref(), Some("Earlier crop"));
    assert_eq!(fallback.page_index, Some(0));
    assert_eq!(
        session.source_hash,
        salt_types::sha256_hex(&fs::read(path).unwrap())
    );
}

#[test]
fn study_outputs_recheck_desktop_and_controlled_android_live_inputs() {
    use salt_types::{
        CommitMaterialExcerptRequest, CreateMaterialCitationRequest, ManualFlashcardInput,
    };
    let fixture = Fixture::new();
    let original = fixture.pdf("original.pdf", &[PageContent::Blank]);
    let changed = fixture.pdf("changed.pdf", &[PageContent::Text("Second edition")]);
    let anchor = || PdfAnchorInput::Page {
        page_index: 0,
        label: Some("Description".into()),
    };
    let citation = || {
        PdfStudyEdit::Citation(CreateMaterialCitationRequest {
            anchor: anchor(),
            custom_label: None,
        })
    };
    let excerpt = || {
        PdfStudyEdit::Excerpt(CommitMaterialExcerptRequest {
            anchor: anchor(),
            create_excerpt_doc: true,
            excerpt_title: None,
            excerpt_body_markdown: None,
            flashcards: vec![ManualFlashcardInput {
                front: "Question".into(),
                back: "Answer".into(),
            }],
        })
    };
    let desktop = fixture.local(&original);
    let session = fixture.open(&desktop);
    let unchanged = fs::read(&session.render_path).unwrap();
    fs::copy(&changed, &original).unwrap();
    let before = fixture
        .vault
        .compute_page_state_hash(&fixture.page)
        .unwrap();
    for (op, edit) in [("desktop-cite", citation()), ("desktop-excerpt", excerpt())] {
        assert_pdf_error(
            fixture
                .reader
                .commit_pdf_study(&fixture.vault, &session.session_id, None, op, edit, None)
                .unwrap_err(),
            PdfErrorCode::SourceVersionChanged,
        );
        assert_eq!(
            before,
            fixture
                .vault
                .compute_page_state_hash(&fixture.page)
                .unwrap()
        );
    }
    assert_eq!(fs::read(&session.render_path).unwrap(), unchanged);

    let uri = "content://provider/lecture";
    let android = fixture.link(uri);
    let fresh_stage = |bytes| {
        let stage = fixture
            .reader
            .prepare_staged_input(&fixture.vault, &android.material_id, uri)
            .unwrap();
        fs::write(&stage, bytes).unwrap();
        stage
    };
    let stage = fresh_stage(unchanged.as_slice());
    let android_session = fixture
        .reader
        .open_reader_session(&fixture.vault, &android.material_id, None, Some(&stage))
        .unwrap();
    assert!(!Path::new(&stage).exists());
    let run = |op, edit, path| {
        fixture.reader.commit_pdf_study(
            &fixture.vault,
            &android_session.session_id,
            None,
            op,
            edit,
            path,
        )
    };
    let before = fixture
        .vault
        .compute_page_state_hash(&fixture.page)
        .unwrap();
    assert_pdf_error(
        run("android-missing-stage", excerpt(), None).unwrap_err(),
        PdfErrorCode::FileMissing,
    );
    assert_pdf_error(
        run(
            "android-reader-path",
            citation(),
            Some(&android_session.render_path),
        )
        .unwrap_err(),
        PdfErrorCode::PermissionDenied,
    );
    let updated = fs::read(&changed).unwrap();
    let stage = fresh_stage(updated.as_slice());
    assert_pdf_error(
        run("android-excerpt", excerpt(), Some(&stage)).unwrap_err(),
        PdfErrorCode::SourceVersionChanged,
    );
    assert!(!Path::new(&stage).exists());
    assert_eq!(
        before,
        fixture
            .vault
            .compute_page_state_hash(&fixture.page)
            .unwrap()
    );

    let stage = fresh_stage(unchanged.as_slice());
    let receipt = run("android-excerpt", excerpt(), Some(&stage)).unwrap();
    assert!(!Path::new(&stage).exists());
    assert_eq!(run("android-excerpt", excerpt(), None).unwrap(), receipt);
    let source = fixture
        .vault
        .get_card_source_refs(&fixture.page, &receipt.card_ids[0])
        .pop()
        .unwrap();
    assert!(source.paragraph_id.is_empty());
    assert_eq!(source.excerpt, "Description");
}
