use super::*;
use lopdf::{
    content::{Content, Operation},
    dictionary, Document, EncryptionState, EncryptionVersion, Object, Permissions, Stream,
};
use salt_types::{
    new_ulid, AiProviderKind, FlashCard, MaterialSourceStatus, PageMaterial, PageMode,
    PdfPageStatus, PdfPageText, ProviderConfig, ResolvedMaterialSource, WorkflowCommitReceipt,
};
use salt_workflow::{builtin_templates, WorkflowDefinition, DEFAULT_TEMPLATE_ID};
use serde_json::Value;
use std::{
    fs,
    path::{Path, PathBuf},
    sync::{
        atomic::{AtomicUsize, Ordering},
        mpsc,
    },
    time::Duration,
};
use tokio::{
    io::{AsyncReadExt, AsyncWriteExt},
    net::TcpListener,
};

struct TestDir(PathBuf);
impl TestDir {
    fn new() -> Self {
        let path = std::env::temp_dir().join(format!("saltnote-workflow-{}", new_ulid()));
        fs::create_dir_all(&path).unwrap();
        Self(path)
    }
}
impl Drop for TestDir {
    fn drop(&mut self) {
        let _ = fs::remove_dir_all(&self.0);
    }
}

struct Secrets(Arc<AtomicUsize>);
impl crate::PlatformSecretStore for Secrets {
    fn get_secret(&self, _: String) -> Result<String, FfiError> {
        self.0.fetch_add(1, Ordering::SeqCst);
        Ok("mock-secret".into())
    }
}

fn engine(root: &Path) -> Arc<SaltEngine> {
    open_engine(root).0
}

fn open_engine(root: &Path) -> (Arc<SaltEngine>, Arc<AtomicUsize>) {
    let count = Arc::new(AtomicUsize::new(0));
    (
        SaltEngine::open(
            root.to_str().unwrap().into(),
            "Workflow test".into(),
            Box::new(Secrets(count.clone())),
        )
        .unwrap(),
        count,
    )
}

struct Progress(mpsc::Sender<(String, String, String)>);
type ProgressEvents = mpsc::Receiver<(String, String, String)>;
impl WorkflowProgressListener for Progress {
    fn on_progress(&self, id: String, step: String, status: String) {
        let _ = self.0.send((id, step, status));
    }
}
fn progress() -> (Box<dyn WorkflowProgressListener>, ProgressEvents) {
    let (tx, rx) = mpsc::channel();
    (Box::new(Progress(tx)), rx)
}

fn wait_status(
    engine: &SaltEngine,
    run_id: &str,
    receiver: ProgressEvents,
    expected: RunStatus,
) -> WorkflowRun {
    loop {
        let (id, step, status) = receiver.recv_timeout(Duration::from_secs(12)).unwrap();
        assert_eq!(id, run_id);
        assert!(!step.is_empty());
        if matches!(status.as_str(), "extracting" | "generating") {
            continue;
        }
        let run = engine.workflows.get_run(run_id).unwrap();
        assert_eq!(status, expected.as_str(), "{:?}", run.error_message);
        assert_eq!(run.status, expected);
        return run;
    }
}

fn start(engine: &SaltEngine, request: Value) -> (String, ProgressEvents) {
    let (listener, receiver) = progress();
    (
        engine
            .start_pdf_workflow(request.to_string(), None, listener)
            .unwrap(),
        receiver,
    )
}

fn create_page(engine: &SaltEngine, private: bool) -> String {
    engine
        .vault
        .create_page("Lecture", PageMode::Study, private, vec![], "")
        .unwrap()
        .page_id
}

fn add_local(engine: &SaltEngine, page: &str, path: &Path) -> PageMaterial {
    engine
        .vault
        .add_page_material_local_link(
            page,
            None,
            "lecture.pdf",
            "pdf",
            None,
            0,
            path.to_str().unwrap(),
            "",
        )
        .unwrap()
}

fn add_asset(engine: &SaltEngine, page: &str, path: &Path) -> PageMaterial {
    engine
        .vault
        .import_page_material_from_file(
            page,
            path.to_str().unwrap(),
            None,
            Some("lecture.pdf".into()),
            None,
            "",
        )
        .unwrap()
}

fn text_box(font: &str, x: i32, y: i32, text: Object) -> Vec<Operation> {
    vec![
        Operation::new("BT", vec![]),
        Operation::new(
            "Tf",
            vec![Object::Name(font.as_bytes().to_vec()), 12.into()],
        ),
        Operation::new("Td", vec![x.into(), y.into()]),
        Operation::new("Tj", vec![text]),
        Operation::new("ET", vec![]),
    ]
}

fn fixture_pdf(path: &Path, encrypted: Option<&str>) {
    let mut pdf = Document::with_version("1.5");
    let tree = pdf.new_object_id();
    let ascii = pdf.add_object(dictionary! {
        "Type" => "Font", "Subtype" => "Type1", "BaseFont" => "Helvetica", "Encoding" => "WinAnsiEncoding",
    });
    let cmap = pdf.add_object(Stream::new(
        dictionary! {},
        br#"
        /CIDInit /ProcSet findresource begin
        12 dict begin begincmap
        /CIDSystemInfo << /Registry (Adobe) /Ordering (UCS) /Supplement 0 >> def
        /CMapName /SaltTest def /CMapType 2 def
        1 begincodespacerange <0000> <FFFF> endcodespacerange
        3 beginbfchar <0001> <4E2D> <0002> <6587> <0003> <D83DDE00> endbfchar
        endcmap CMapName currentdict /CMap defineresource pop end end
    "#
        .to_vec(),
    ));
    let cjk = pdf.add_object(dictionary! {
        "Type" => "Font", "Subtype" => "Type0", "BaseFont" => "TestCJK",
        "Encoding" => "Identity-H", "ToUnicode" => cmap,
    });
    let image = pdf.add_object(Stream::new(
        dictionary! {
            "Type" => "XObject", "Subtype" => "Image", "Width" => 1, "Height" => 1,
            "ColorSpace" => "DeviceRGB", "BitsPerComponent" => 8,
        },
        vec![0, 127, 255],
    ));
    let resources = pdf.add_object(dictionary! {
        "Font" => dictionary! { "F1" => ascii, "CJK" => cjk },
        "XObject" => dictionary! { "Im1" => image },
    });
    let columns: Vec<_> = [
        (50, 700, "left first"),
        (330, 700, "right first"),
        (50, 686, "left second"),
        (330, 686, "right second"),
    ]
    .into_iter()
    .flat_map(|(x, y, text)| text_box("F1", x, y, Object::string_literal(text)))
    .collect();
    let mut unicode = text_box(
        "CJK",
        50,
        700,
        Object::String(vec![0, 1, 0, 2, 0, 3], lopdf::StringFormat::Hexadecimal),
    );
    unicode.extend(text_box(
        "F1",
        50,
        640,
        Object::String(
            [
                vec![0xfe, 0xff],
                "Unicode 路径"
                    .encode_utf16()
                    .flat_map(u16::to_be_bytes)
                    .collect(),
            ]
            .concat(),
            lopdf::StringFormat::Hexadecimal,
        ),
    ));
    let mut paragraphs = text_box(
        "F1",
        50,
        700,
        Object::string_literal("A physical page about photo-"),
    );
    paragraphs.extend(text_box(
        "F1",
        50,
        686,
        Object::string_literal("synthesis and leaf cells."),
    ));
    paragraphs.extend(text_box(
        "F1",
        50,
        600,
        Object::string_literal("Another block of text."),
    ));
    let pages = vec![
        text_box(
            "F1",
            50,
            700,
            Object::string_literal("Outside selected page"),
        ),
        paragraphs,
        unicode,
        columns,
        vec![Operation::new("Do", vec![Object::Name(b"Im1".to_vec())])],
    ];
    let mut kids = Vec::new();
    for (index, operations) in pages.into_iter().enumerate() {
        let mut stream = Stream::new(dictionary! {}, Content { operations }.encode().unwrap());
        stream.compress().unwrap();
        let stream = pdf.add_object(stream);
        let page = pdf.add_object(dictionary! {
            "Type" => "Page", "Parent" => tree, "Contents" => stream,
            "Rotate" => if index == 2 {90} else {0},
        });
        kids.push(Object::Reference(page));
    }
    let invalid_content = pdf.add_object(Stream::new(
        dictionary! {
            "Filter" => "UnknownDecode",
        },
        b"Unextractable content".to_vec(),
    ));
    let failed_page = pdf.add_object(dictionary! {
        "Type" => "Page", "Parent" => tree, "Contents" => invalid_content,
    });
    kids.push(Object::Reference(failed_page));
    pdf.objects.insert(tree, Object::Dictionary(dictionary! {
        "Type" => "Pages", "Count" => kids.len() as i64, "Kids" => kids,
        "Resources" => resources, "MediaBox" => vec![0.into(), 0.into(), 600.into(), 800.into()],
    }));
    let catalog = pdf.add_object(dictionary! { "Type" => "Catalog", "Pages" => tree });
    pdf.trailer.set("Root", Object::Reference(catalog));
    if let Some(password) = encrypted {
        let identifier = Object::string_literal("workflow-proof-pdf");
        pdf.trailer
            .set("ID", Object::Array(vec![identifier.clone(), identifier]));
        let state = EncryptionState::try_from(EncryptionVersion::V1 {
            document: &pdf,
            owner_password: "owner",
            user_password: password,
            permissions: Permissions::all(),
        })
        .unwrap();
        pdf.encrypt(&state).unwrap();
    }
    pdf.save(path).unwrap();
}

fn provider(engine: &SaltEngine, kind: AiProviderKind, base_url: String) {
    let mut config = engine.vault.load_router_config().unwrap();
    config.default_text_provider = "workflow-test".into();
    config.providers = vec![ProviderConfig {
        id: "workflow-test".into(),
        name: "Workflow Test".into(),
        kind,
        base_url,
        model: "test-model".into(),
        api_key_ref: "vault://mock".into(),
    }];
    engine.vault.save_router_config(&config).unwrap();
}

fn mock_server(
    kind: AiProviderKind,
    response: Option<String>,
) -> (
    String,
    mpsc::Receiver<(String, Value)>,
    tokio::task::JoinHandle<()>,
) {
    let listener = GLOBAL_RUNTIME
        .block_on(TcpListener::bind("127.0.0.1:0"))
        .unwrap();
    let address = listener.local_addr().unwrap();
    let (tx, rx) = mpsc::channel();
    let task = GLOBAL_RUNTIME.spawn(async move {
        let (mut connection, _) = listener.accept().await.unwrap();
        let mut request = Vec::new();
        let (header_end, content_length) = loop {
            let count = connection.read_buf(&mut request).await.unwrap();
            assert!(count > 0);
            if let Some(header_end) = request.windows(4).position(|bytes| bytes == b"\r\n\r\n") {
                let header = String::from_utf8_lossy(&request[..header_end]);
                let length = header.lines().find_map(|line| {
                    let (name, value) = line.split_once(':')?;
                    name.eq_ignore_ascii_case("content-length").then(|| value.trim().parse::<usize>().unwrap())
                }).unwrap();
                break (header_end, length);
            }
        };
        let header = String::from_utf8_lossy(&request[..header_end]).into_owned();
        while request.len() < header_end + 4 + content_length {
            assert!(connection.read_buf(&mut request).await.unwrap() > 0);
        }
        let payload = serde_json::from_slice(&request[header_end + 4..header_end + 4 + content_length]).unwrap();
        let _ = tx.send((header, payload));
        if let Some(response) = response {
            let value = match kind {
                AiProviderKind::OpenAiCompatible | AiProviderKind::OllamaLocal => json!({"choices": [{"message": {"content":response}}]}),
                AiProviderKind::Anthropic => json!({"content": [{"type": "text","text": response}]}),
                AiProviderKind::Gemini => json!({"candidates": [{"content": {"parts": [{"text": response}]}}]}),
            };
            let body = value.to_string();
            let raw = format!("HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: {}\r\nConnection: close\r\n\r\n{body}",body.len());
            connection.write_all(raw.as_bytes()).await.unwrap();
        } else {
            let mut byte = [0];
            assert_eq!(connection.read(&mut byte).await.unwrap_or(0), 0);
        }
    });
    (format!("http://{address}"), rx, task)
}

fn draft(paragraph: &str, count: usize) -> Value {
    let cards: Vec<_> = (0..count).map(|i| json!({
        "front": format!("Question {}",i+1), "back": "A short explanation", "source_paragraph_ids": [paragraph]
    })).collect();
    json!({
        "note": {"title":"Study notes","sections":[{
            "heading":"Principle", "body_markdown":"Learn from [this fake link](salt-material://fake?ref=forged).",
            "source_paragraph_ids":[paragraph]
        }]},
        "cards":cards
    })
}

fn configure_reply(engine: &SaltEngine, response: Value) -> mpsc::Receiver<(String, Value)> {
    let kind = AiProviderKind::OpenAiCompatible;
    let (base, received, _) = mock_server(kind, Some(response.to_string()));
    provider(engine, kind, base);
    received
}

fn input_at(payload: &Value, kind: AiProviderKind) -> Value {
    let raw = match kind {
        AiProviderKind::OpenAiCompatible | AiProviderKind::OllamaLocal => {
            &payload["messages"][1]["content"]
        }
        AiProviderKind::Anthropic => &payload["messages"][0]["content"][0]["text"],
        AiProviderKind::Gemini => &payload["contents"][0]["parts"][0]["text"],
    };
    serde_json::from_str(raw.as_str().unwrap()).unwrap()
}

fn assert_empty_outputs(vault: &VaultStore, page: &str) {
    let snapshot = vault.get_page_snapshot(page).unwrap();
    assert_eq!(snapshot.documents.len(), 1);
    assert!(snapshot.cards.is_empty());
    assert!(snapshot.workflow_receipts.is_empty());
    assert!(snapshot.material_source_refs.is_empty());
    assert!(snapshot.card_source_refs.is_empty());
}

#[test]
fn pdf_pages_partial_snapshot_and_exact_model_input() {
    let temp = TestDir::new();
    let engine = engine(&temp.0);
    let path = temp.0.join("lecture.pdf");
    fixture_pdf(&path, None);
    let page = create_page(&engine, false);
    let material = add_local(&engine, &page, &path);
    let received = configure_reply(&engine, draft("p3_b1", 5));
    let (run_id, progress_events) = start(
        &engine,
        json!({"material_id":material.material_id,"page_range":"2-5"}),
    );
    let run = wait_status(
        &engine,
        &run_id,
        progress_events,
        RunStatus::AwaitingPartialConfirmation,
    );
    let warning = run.warning_pages.unwrap();
    assert_eq!(warning.code, salt_types::PdfErrorCode::PartialExtraction);
    assert_eq!(warning.failed_page_indices, [4]);
    assert_eq!(warning.available_page_indices, [1, 2, 3]);
    assert_eq!(run.extracted_pages[0].paragraphs[0].paragraph_id, "p2_b0");
    assert_eq!(
        run.extracted_pages[0].paragraphs[0].text,
        "A physical page about photosynthesis and leaf cells."
    );
    let unicode = &run.extracted_pages[1].paragraphs;
    assert_eq!(unicode[0].text, "中文😀");
    assert_eq!((unicode[0].char_start, unicode[0].char_end), (0, 3));
    assert_eq!(unicode[1].char_start, 5);
    assert_eq!(unicode[1].text, "Unicode 路径");
    let columns = &run.extracted_pages[2].paragraphs;
    assert_eq!(
        columns.iter().map(|p| p.text.as_str()).collect::<Vec<_>>(),
        ["left first left second", "right first right second"]
    );
    assert_eq!(run.extracted_pages[3].status, PdfPageStatus::NoTextLayer);
    let snapshot = PathBuf::from(run.snapshot_file_path.unwrap());
    assert!(fs::metadata(&snapshot).unwrap().permissions().readonly());
    assert_eq!(fs::read(&snapshot).unwrap(), fs::read(&path).unwrap());
    let (listener, _) = progress();
    assert!(engine
        .confirm_partial_extraction(run_id.clone(), vec![4], listener)
        .is_err());
    assert!(matches!(
        received.try_recv(),
        Err(mpsc::TryRecvError::Empty)
    ));
    let (listener, events) = progress();
    engine
        .confirm_partial_extraction(run_id.clone(), vec![2, 2], listener)
        .unwrap();
    let ready = wait_status(&engine, &run_id, events, RunStatus::ReadyForReview);
    let request = input_at(
        &received.recv_timeout(Duration::from_secs(3)).unwrap().1,
        AiProviderKind::OpenAiCompatible,
    );
    let paragraphs = request["paragraphs"].as_array().unwrap();
    assert_eq!(paragraphs.len(), 2);
    assert!(paragraphs.iter().all(|p| p["page_number"] == 3));
    assert_eq!(request["parameters"]["card_count"], 5);
    assert!(!ready.draft_bundle.unwrap().note.unwrap().sections[0]
        .body_markdown
        .contains("salt-material://"));
    fs::write(&path, b"%PDF-1.5\nchanged").unwrap();
    let preview: PdfPageText = parse_json(
        &engine
            .extract_material_pdf_page_json(material.material_id.clone(), None, 2)
            .unwrap(),
    )
    .unwrap();
    assert_eq!(preview.paragraphs, *unicode);
    assert!(
        matches!(engine.commit_workflow_review_json(run_id.clone(), 1),
        Err(FfiError::PdfExtraction { code, .. }) if code == "source_version_changed")
    );
    engine.discard_workflow_run(run_id).unwrap();
    assert!(!snapshot.exists());
    let cleanup: Value = parse_json(
        &engine
            .cleanup_workflow_cache_json(Some(material.material_id), None)
            .unwrap(),
    )
    .unwrap();
    assert_eq!(cleanup["removed_pages"], 4);
}

#[test]
fn pdf_failure_categories_and_extraction_budgets() {
    let temp = TestDir::new();
    let engine = engine(&temp.0);
    let page = create_page(&engine, false);
    let good = temp.0.join("lecture.pdf");
    fixture_pdf(&good, None);
    let source = add_local(&engine, &page, &good);
    let locked = temp.0.join("encrypted.pdf");
    fixture_pdf(&locked, Some("locked"));
    let locked = add_local(&engine, &page, &locked);
    let corrupt = temp.0.join("corrupt.pdf");
    fs::write(&corrupt, b"%PDF-1.7\ntruncated").unwrap();
    let corrupt = add_local(&engine, &page, &corrupt);
    let missing = add_local(&engine, &page, &temp.0.join("missing.pdf"));
    let huge = temp.0.join("large.pdf");
    fs::File::create(&huge)
        .unwrap()
        .set_len(100 * 1024 * 1024 + 1)
        .unwrap();
    let huge = add_local(&engine, &page, &huge);
    let asset = add_asset(&engine, &page, &good);
    let asset_path = engine
        .vault
        .asset_abs_path_checked(asset.asset_rel_path.as_deref().unwrap())
        .unwrap();
    fs::write(asset_path, b"%PDF-1.6\nother bytes").unwrap();
    let (broken_run, events) = start(
        &engine,
        json!({
            "material_id":source.material_id, "page_range":"3,6"
        }),
    );
    let broken_run = wait_status(
        &engine,
        &broken_run,
        events,
        RunStatus::AwaitingPartialConfirmation,
    );
    let warning = broken_run.warning_pages.unwrap();
    assert_eq!(warning.available_page_indices, [2]);
    assert_eq!(warning.failed_page_indices, [5]);
    assert_eq!(
        broken_run.extracted_pages[1].status,
        PdfPageStatus::DecodeFailed
    );
    for (id, range, budget, expected) in [
        (&source.material_id, "5", json!({}), "no_text_layer"),
        (&locked.material_id, "1", json!({}), "encrypted"),
        (&corrupt.material_id, "1", json!({}), "corrupted"),
        (&missing.material_id, "1", json!({}), "file_missing"),
        (&huge.material_id, "1", json!({}), "budget_exceeded"),
        (
            &source.material_id,
            "1,3-5",
            json!({"max_pages":3}),
            "budget_exceeded",
        ),
        (
            &source.material_id,
            "2",
            json!({"max_decompressed_bytes":20}),
            "budget_exceeded",
        ),
        (
            &source.material_id,
            "2",
            json!({"max_text_bytes":20}),
            "budget_exceeded",
        ),
        (&asset.material_id, "1", json!({}), "source_version_changed"),
    ] {
        let (run_id, events) = start(
            &engine,
            json!({"material_id":id,"page_range":range,"extraction_budget":budget}),
        );
        let run = wait_status(&engine, &run_id, events, RunStatus::Failed);
        assert_eq!(
            run.error_code.as_deref(),
            Some(expected),
            "{:?}",
            run.error_message
        );
        if expected == "budget_exceeded" {
            assert!(run.error_message.unwrap().contains("Narrow the page range"));
        }
    }
}

#[test]
fn workflow_definition_ports_cycles_parameters_and_template_crud() {
    let temp = TestDir::new();
    let engine = engine(&temp.0);
    let descriptors: Value = parse_json(&engine.list_workflow_node_types_json().unwrap()).unwrap();
    assert_eq!(descriptors[0]["outputs"][0]["data_type"], "PdfSource");
    assert_eq!(descriptors[1]["outputs"][0]["data_type"], "PageTextSet");
    assert_eq!(descriptors[2]["uses_model"], true);
    let original = builtin_templates().remove(0);
    let valid = serde_json::to_value(&original).unwrap();
    engine.validate_workflow_json(valid.to_string()).unwrap();
    for (pointer, replacement, detail) in [
        ("/schema_version", json!(2), "schema"),
        ("/nodes/0/node_type", json!("unknown"), "Unknown node"),
        ("/nodes/1/node_version", json!(2), "Unknown node"),
        (
            "/nodes/1/params",
            json!({"page_range":"1,0-5"}),
            "one-based",
        ),
        ("/nodes/2/params/card_count", json!(31), "1–30"),
        ("/nodes/2/params/card_style", json!("invalid"), "parameters"),
        (
            "/nodes/2/params",
            json!({"include_notes":false,"include_cards":false}),
            "one output",
        ),
        ("/edges/0/from_port", json!("wrong"), "output port"),
        ("/edges/1/from_node_id", json!("draft"), "cycle"),
        ("/edges/0/to_port", json!("wrong"), "input port"),
    ] {
        let mut invalid = valid.clone();
        *invalid.pointer_mut(pointer).unwrap() = replacement;
        let error = engine
            .validate_workflow_json(invalid.to_string())
            .unwrap_err();
        assert!(error.to_string().contains(detail), "{error}");
    }
    let mut bad_types = valid.clone();
    bad_types["edges"][1]["from_node_id"] = json!("source");
    bad_types["edges"][1]["from_port"] = json!("source");
    assert!(engine
        .validate_workflow_json(bad_types.to_string())
        .unwrap_err()
        .to_string()
        .contains("data types"));
    let mut disconnected = valid.clone();
    disconnected["edges"].as_array_mut().unwrap().pop();
    assert!(engine
        .validate_workflow_json(disconnected.to_string())
        .unwrap_err()
        .to_string()
        .contains("not connected"));
    let mut clone: WorkflowDefinition = parse_json(
        &engine
            .save_workflow_template_json(valid.to_string())
            .unwrap(),
    )
    .unwrap();
    assert_ne!(clone.template_id, DEFAULT_TEMPLATE_ID);
    assert!(!clone.is_builtin);
    clone.name = "Selected lecture".into();
    let old_json = serde_json::to_string(&clone).unwrap();
    let updated: WorkflowDefinition = parse_json(
        &engine
            .save_workflow_template_json(old_json.clone())
            .unwrap(),
    )
    .unwrap();
    assert_eq!(updated.revision, 2);
    assert!(matches!(
        engine.save_workflow_template_json(old_json),
        Err(FfiError::Conflict { .. })
    ));
    assert!(engine
        .delete_workflow_template(DEFAULT_TEMPLATE_ID.into())
        .is_err());
    assert_eq!(engine.workflows.list_templates().unwrap().len(), 4);
    engine.delete_workflow_template(clone.template_id).unwrap();
    assert_eq!(engine.workflows.list_templates().unwrap().len(), 3);
}

#[test]
fn invalid_model_responses_preserve_extraction_across_retries_and_protocols() {
    let temp = TestDir::new();
    let engine = engine(&temp.0);
    let path = temp.0.join("lecture.pdf");
    fixture_pdf(&path, None);
    let page = create_page(&engine, false);
    let material = add_asset(&engine, &page, &path);
    let invalid = configure_reply(&engine, draft("p1_b0", 5));
    let (id, events) = start(
        &engine,
        json!({"material_id":material.material_id,"page_range":"2-4"}),
    );
    let failed = wait_status(&engine, &id, events, RunStatus::Failed);
    assert_eq!(failed.error_code.as_deref(), Some("invalid_study_draft"));
    assert!(failed.error_message.unwrap().contains("outside"));
    assert_eq!(failed.extracted_pages.len(), 3);
    assert!(failed.draft_bundle.is_none());
    invalid.recv_timeout(Duration::from_secs(3)).unwrap();

    for (kind, response, status, code) in [
        (
            AiProviderKind::Anthropic,
            "{bad json".into(),
            RunStatus::Failed,
            Some("invalid_study_draft"),
        ),
        (
            AiProviderKind::Gemini,
            "  ".into(),
            RunStatus::Failed,
            Some("invalid_study_draft"),
        ),
        (
            AiProviderKind::OllamaLocal,
            draft("p2_b0", 4).to_string(),
            RunStatus::Failed,
            Some("invalid_study_draft"),
        ),
        (
            AiProviderKind::Gemini,
            draft("p2_b0", 5).to_string(),
            RunStatus::ReadyForReview,
            None,
        ),
    ] {
        let (base, received, task) = mock_server(kind, Some(response));
        provider(&engine, kind, base);
        let (listener, events) = progress();
        engine
            .retry_workflow_generation(id.clone(), "{}".into(), listener)
            .unwrap();
        let run = wait_status(&engine, &id, events, status);
        assert_eq!(run.error_code.as_deref(), code);
        assert_eq!(run.extracted_pages, failed.extracted_pages);
        let (header, payload) = received.recv_timeout(Duration::from_secs(3)).unwrap();
        let input = input_at(&payload, kind);
        let indices: std::collections::BTreeSet<_> = input["paragraphs"]
            .as_array()
            .unwrap()
            .iter()
            .map(|p| p["page_number"].as_u64().unwrap())
            .collect();
        assert_eq!(indices, [2, 3, 4].into_iter().collect());
        match kind {
            AiProviderKind::Anthropic => assert!(header.starts_with("POST /v1/messages ")),
            AiProviderKind::Gemini => {
                assert!(header.starts_with("POST /v1beta/models/test-model:generateContent "))
            }
            AiProviderKind::OllamaLocal => {
                assert!(header.starts_with("POST /v1/chat/completions "))
            }
            _ => unreachable!(),
        }
        GLOBAL_RUNTIME.block_on(task).unwrap();
    }
    // A second run charges the cached bytes against its own limits and GC can remove them.
    let (limited, events) = start(
        &engine,
        json!({
            "material_id":material.material_id,"page_range":"2","extraction_budget":{"max_text_bytes":4}
        }),
    );
    let limited = wait_status(&engine, &limited, events, RunStatus::Failed);
    assert_eq!(limited.error_code.as_deref(), Some("budget_exceeded"));
    let db = rusqlite::Connection::open(engine.vault.paths().local_dir().join("workflow.sqlite"))
        .unwrap();
    let count: u32 = db
        .query_row("SELECT COUNT(*) FROM pdf_page_cache", [], |row| row.get(0))
        .unwrap();
    assert_eq!(count, 3);
    let mode: String = db
        .query_row("PRAGMA journal_mode", [], |row| row.get(0))
        .unwrap();
    assert_eq!(mode, "wal");
    let orphan = engine
        .vault
        .paths()
        .local_dir()
        .join("workflow_snapshots/orphan.pdf");
    fs::write(&orphan, b"orphan").unwrap();
    let cleanup = engine
        .workflows
        .cleanup_material_cache(None, Some(0))
        .unwrap();
    assert_eq!(cleanup.removed_pages, 3);
    assert_eq!(cleanup.removed_snapshots, 1);
    assert_eq!(cleanup.remaining_bytes, 0);
    assert_eq!(
        engine.workflows.get_run(&id).unwrap().extracted_pages,
        failed.extracted_pages
    );
}

#[test]
fn cancellation_closes_model_request_and_engine_drop_cancels_active_runs() {
    let temp = TestDir::new();
    let engine = engine(&temp.0);
    let path = temp.0.join("lecture.pdf");
    fixture_pdf(&path, None);
    let page = create_page(&engine, false);
    let material = add_asset(&engine, &page, &path);
    let kind = AiProviderKind::OpenAiCompatible;
    let (url, incoming, server) = mock_server(kind, None);
    provider(&engine, kind, url);
    let (id, events) = start(
        &engine,
        json!({"material_id":material.material_id,"page_range":"2"}),
    );
    incoming.recv_timeout(Duration::from_secs(8)).unwrap();
    engine.cancel_workflow(id.clone()).unwrap();
    let cancelled = wait_status(&engine, &id, events, RunStatus::Cancelled);
    assert_eq!(cancelled.extracted_pages.len(), 1);
    GLOBAL_RUNTIME.block_on(server).unwrap();
    let (url, incoming, server) = mock_server(kind, None);
    provider(&engine, kind, url);
    let (listener, events) = progress();
    engine
        .retry_workflow_generation(id.clone(), "{}".into(), listener)
        .unwrap();
    incoming.recv_timeout(Duration::from_secs(8)).unwrap();
    assert_eq!(
        events.recv_timeout(Duration::from_secs(3)).unwrap().2,
        "generating"
    );
    let store = engine.workflows.clone();
    drop(engine);
    assert!(events.recv_timeout(Duration::from_secs(8)).is_err());
    let cancelled = store.get_run(&id).unwrap();
    assert_eq!(cancelled.status, RunStatus::Cancelled);
    assert_eq!(cancelled.extracted_pages.len(), 1);
    GLOBAL_RUNTIME.block_on(server).unwrap();
    assert_eq!(
        store
            .cleanup_material_cache(None, Some(0))
            .unwrap()
            .removed_pages,
        1
    );
}

#[test]
fn captured_pdf_privacy_and_current_page_privacy_block_before_secret_lookup() {
    let temp = TestDir::new();
    let (engine, lookups) = open_engine(&temp.0);
    let path = temp.0.join("lecture.pdf");
    fixture_pdf(&path, None);
    provider(
        &engine,
        AiProviderKind::OpenAiCompatible,
        "https://example.org/v1".into(),
    );
    for captured_private in [true, false] {
        let page = create_page(&engine, captured_private);
        let material = add_asset(&engine, &page, &path);
        let (run, events) = start(
            &engine,
            json!({"material_id":material.material_id,"page_range":"2,5"}),
        );
        wait_status(
            &engine,
            &run,
            events,
            RunStatus::AwaitingPartialConfirmation,
        );
        engine
            .vault
            .update_page_meta(&page, None, None, Some(!captured_private), None)
            .unwrap();
        let (listener, events) = progress();
        engine
            .confirm_partial_extraction(run.clone(), vec![1], listener)
            .unwrap();
        let failed = wait_status(&engine, &run, events, RunStatus::Failed);
        assert_eq!(failed.error_code.as_deref(), Some("privacy_blocked"));
        assert_eq!(lookups.load(Ordering::SeqCst), 0);
    }
}

#[test]
fn review_commit_reopens_searches_and_resolves_exact_paragraph_across_devices() {
    let temp = TestDir::new();
    let root = temp.0.join("a");
    let path = temp.0.join("lecture.pdf");
    fixture_pdf(&path, None);
    let salt = engine(&root);
    let page = create_page(&salt, false);
    let material = add_asset(&salt, &page, &path);
    let _model = configure_reply(&salt, draft("p3_b1", 5));
    let (id, events) = start(
        &salt,
        json!({"material_id":material.material_id,"page_range":"2-4"}),
    );
    let run = wait_status(&salt, &id, events, RunStatus::ReadyForReview);
    let edited: WorkflowRun = parse_json(&salt.update_workflow_review_json(id.clone(), run.draft_revision, json!({
        "note_title":"Edited study note",
        "sections":[{"section_index":0,"heading":"Edited section","body_markdown":"Phototropism describes growth."}],
        "cards":[{"card_index":0,"front":"What is phototropism?","back":"Directional growth","selected":true},
                 {"card_index":1,"selected":false},{"card_index":3,"selected":false}]
    }).to_string()).unwrap()).unwrap();
    assert!(matches!(
        salt.update_workflow_review_json(id.clone(), run.draft_revision, "{}".into()),
        Err(FfiError::Conflict { .. })
    ));
    assert!(matches!(
        salt.commit_workflow_review_json(id.clone(), run.draft_revision),
        Err(FfiError::Conflict { .. })
    ));
    let revision = edited.draft_revision;
    let (first, repeated): (Value, Value) = std::thread::scope(|scope| {
        let commit = || {
            parse_json(
                &salt
                    .commit_workflow_review_json(id.clone(), revision)
                    .unwrap(),
            )
            .unwrap()
        };
        let other = scope.spawn(commit);
        (commit(), other.join().unwrap())
    });
    assert_eq!(first, repeated);
    assert_eq!(first["index_refresh_pending"], false);
    let receipt: WorkflowCommitReceipt = serde_json::from_value(first["receipt"].clone()).unwrap();
    assert_eq!(receipt.card_ids.len(), 3);
    assert_eq!(receipt.source_ref_ids.len(), 1);
    assert_eq!(
        salt.intel.search("Phototropism", 10).unwrap()[0].page_id,
        page
    );
    assert_eq!(salt.intel.list_due_cards(None).unwrap().len(), 3);
    let stable = salt.vault.get_page_snapshot(&page).unwrap();
    let note = stable
        .documents
        .iter()
        .find(|doc| Some(&doc.doc_id) == receipt.doc_id.as_ref())
        .unwrap();
    assert!(note.body_markdown.contains(&format!(
        "[p.3](salt-material://{}?ref={})",
        material.material_id, receipt.source_ref_ids[0]
    )));
    let projection = fs::read_to_string(
        salt.vault
            .paths()
            .pages_dir()
            .join(&salt.vault.list_pages()[0].markdown_file),
    )
    .unwrap();
    assert!(projection.contains("Phototropism"));
    drop(salt);

    let salt = engine(&root);
    assert_eq!(
        salt.vault.get_page_snapshot(&page).unwrap().documents.len(),
        2
    );
    assert_eq!(salt.intel.list_due_cards(None).unwrap().len(), 3);
    assert_eq!(salt.intel.search("Phototropism", 10).unwrap().len(), 1);
    let resolved = |engine: &SaltEngine| -> ResolvedMaterialSource {
        parse_json(
            &engine
                .resolve_material_source_json(
                    material.material_id.clone(),
                    receipt.source_ref_ids[0].clone(),
                    None,
                )
                .unwrap(),
        )
        .unwrap()
    };
    let source = resolved(&salt);
    assert_eq!(source.status, MaterialSourceStatus::Ready);
    assert_eq!(source.page_index, Some(2));
    assert_eq!(source.paragraph_id.as_deref(), Some("p3_b1"));
    assert!(source
        .paragraphs
        .iter()
        .any(|item| item.paragraph_id == "p3_b1" && item.text == "Unicode 路径"));

    let legacy = FlashCard {
        card_id: new_ulid(),
        page_id: page.clone(),
        anchor_halo_id: Some("legacy-halo".into()),
        front: "Halo question".into(),
        back: "Halo answer".into(),
        created_at_utc: 1,
        archived: false,
        card_kind: String::new(),
        hint_text: None,
        misconception_note: None,
    };
    salt.vault.upsert_card(&legacy).unwrap();
    salt.vault
        .update_card(
            &page,
            &receipt.card_ids[0],
            "Updated legacy editor front",
            "Updated answer",
        )
        .unwrap();
    let refs = salt.vault.get_card_source_refs(&page, &receipt.card_ids[0]);
    assert_eq!(refs[0].ref_id, receipt.source_ref_ids[0]);
    let sources: Value = parse_json(
        &salt
            .get_card_material_sources_json(page.clone(), receipt.card_ids[0].clone())
            .unwrap(),
    )
    .unwrap();
    assert_eq!(sources[0]["ref_id"], receipt.source_ref_ids[0]);
    salt.intel
        .refresh_workflow_outputs(&salt.vault, &page)
        .unwrap();
    let plan = salt
        .intel
        .build_micro_review_plan(&salt.vault, 300, 3, true, None)
        .unwrap();
    let workflow = plan
        .cards
        .iter()
        .find(|card| card.card_id == receipt.card_ids[0])
        .unwrap();
    assert_eq!(
        workflow.material_id.as_deref(),
        Some(material.material_id.as_str())
    );
    assert_eq!(
        workflow.material_source_ref_id.as_deref(),
        Some(receipt.source_ref_ids[0].as_str())
    );
    assert_eq!(workflow.material_page_index, Some(2));
    let halo = plan
        .cards
        .iter()
        .find(|card| card.card_id == legacy.card_id)
        .unwrap();
    assert_eq!(halo.anchor_halo_id.as_deref(), Some("legacy-halo"));
    assert!(
        halo.material_id.is_none()
            && halo.material_source_ref_id.is_none()
            && halo.material_page_index.is_none()
    );

    let remote = engine(&temp.0.join("b"));
    let packets = salt
        .vault
        .export_diff_packets_against(&remote.vault.export_page_version_vectors())
        .unwrap();
    for packet in packets {
        remote
            .vault
            .import_delta_packet_bytes(&serde_json::to_vec(&packet).unwrap())
            .unwrap();
    }
    assert_eq!(
        salt.vault.compute_page_state_hash(&page).unwrap(),
        remote.vault.compute_page_state_hash(&page).unwrap()
    );
    assert_eq!(
        remote.vault.find_workflow_commit_receipt(&id),
        Some(receipt.clone())
    );
    let pending = resolved(&remote);
    assert_eq!(pending.status, MaterialSourceStatus::VaultAssetPending);
    assert_eq!(pending.excerpt.as_deref(), Some("Unicode 路径"));
    let rel = material.asset_rel_path.unwrap();
    let incorrect = remote
        .vault
        .store_asset_bytes(&rel, b"%PDF-1.7\nwrong version")
        .unwrap();
    assert_eq!(
        resolved(&remote).status,
        MaterialSourceStatus::VersionChanged
    );
    fs::remove_file(incorrect).unwrap();
    remote
        .vault
        .store_asset_bytes(&rel, &fs::read(path).unwrap())
        .unwrap();
    assert_eq!(resolved(&remote).status, MaterialSourceStatus::Ready);
}

#[test]
fn startup_recovery_uses_receipt_and_rollback_preserves_review_and_cache() {
    let temp = TestDir::new();
    let path = temp.0.join("lecture.pdf");
    fixture_pdf(&path, None);
    let salt = engine(&temp.0);
    let page = create_page(&salt, false);
    let material = add_asset(&salt, &page, &path);
    let _model = configure_reply(&salt, draft("p2_b0", 5));
    let (id, events) = start(
        &salt,
        json!({"material_id":material.material_id,"page_range":"2"}),
    );
    let generated = wait_status(&salt, &id, events, RunStatus::ReadyForReview);
    let revision = generated.draft_revision;
    salt.workflows.begin_commit(&id, revision).unwrap();
    let generating = salt
        .workflows
        .start_run(
            &salt.vault,
            serde_json::from_value(json!({
                "material_id":material.material_id, "page_range":"2"
            }))
            .unwrap(),
            None,
        )
        .unwrap();
    salt.workflows
        .extract_run(&salt.vault, &generating, &CancellationToken::new())
        .unwrap();
    drop(salt);

    let salt = engine(&temp.0);
    assert_empty_outputs(&salt.vault, &page);
    let run = salt.workflows.get_run(&id).unwrap();
    assert_eq!(run.status, RunStatus::ReadyForReview);
    assert_eq!(run.draft_bundle, generated.draft_bundle);
    let interrupted = salt.workflows.get_run(&generating.run_id).unwrap();
    assert_eq!(interrupted.status, RunStatus::Interrupted);
    assert_eq!(interrupted.extracted_pages, generated.extracted_pages);

    let wal = salt.vault.paths().wal_path();
    let backup = wal.with_extension("backup");
    fs::rename(&wal, &backup).unwrap();
    fs::create_dir(&wal).unwrap();
    assert!(salt
        .commit_workflow_review_json(id.clone(), revision)
        .is_err());
    assert_empty_outputs(&salt.vault, &page);
    assert_eq!(
        salt.workflows.get_run(&id).unwrap().status,
        RunStatus::ReadyForReview
    );
    fs::remove_dir(&wal).unwrap();
    fs::rename(backup, wal).unwrap();
    drop(salt);

    let salt = engine(&temp.0);
    assert_empty_outputs(&salt.vault, &page);
    let run = salt.workflows.begin_commit(&id, revision).unwrap();
    let receipt = salt
        .vault
        .commit_material_workflow(
            &page,
            salt_crdt::MaterialWorkflowCommitRequest {
                run_id: &id,
                material_id: &material.material_id,
                source_hash: &run.source_hash,
                source_is_private: run.source_is_private,
                local_binding: None,
                draft: run.draft_bundle.as_ref().unwrap(),
                pages: &run.extracted_pages,
            },
        )
        .unwrap();
    drop(salt);

    let salt = engine(&temp.0);
    let recovered = salt.workflows.get_run(&id).unwrap();
    assert_eq!(recovered.status, RunStatus::Committed);
    assert_eq!(recovered.commit_receipt, Some(receipt));
    assert_eq!(
        salt.vault.get_page_snapshot(&page).unwrap().documents.len(),
        2
    );
}

#[test]
fn private_commit_checks_current_page_and_reports_post_wal_index_failure() {
    let temp = TestDir::new();
    let salt = engine(&temp.0);
    let page = create_page(&salt, true);
    let path = temp.0.join("lecture.pdf");
    fixture_pdf(&path, None);
    let material = add_asset(&salt, &page, &path);
    let _model = configure_reply(&salt, draft("p2_b0", 5));
    let (id, events) = start(
        &salt,
        json!({"material_id":material.material_id,"page_range":"2"}),
    );
    let run = wait_status(&salt, &id, events, RunStatus::ReadyForReview);
    salt.vault
        .update_page_meta(&page, None, None, Some(false), None)
        .unwrap();
    assert!(matches!(
        salt.commit_workflow_review_json(id.clone(), run.draft_revision),
        Err(FfiError::PrivacyBlocked { .. })
    ));
    assert_empty_outputs(&salt.vault, &page);
    salt.vault
        .update_page_meta(&page, None, None, Some(true), None)
        .unwrap();
    let db = rusqlite::Connection::open(salt.vault.paths().sqlite_path()).unwrap();
    db.execute_batch("DROP TABLE pages_fts").unwrap();
    let committed: Value = parse_json(
        &salt
            .commit_workflow_review_json(id.clone(), run.draft_revision)
            .unwrap(),
    )
    .unwrap();
    assert_eq!(committed["index_refresh_pending"], true);
    assert!(committed["index_refresh_error"]
        .as_str()
        .unwrap()
        .contains("pages_fts"));
    assert_eq!(committed["receipt"]["run_id"], id);
    assert_eq!(
        salt.workflows.get_run(&id).unwrap().status,
        RunStatus::Committed
    );
    assert_eq!(
        salt.vault.get_page_snapshot(&page).unwrap().documents.len(),
        2
    );
    assert_eq!(salt.intel.list_due_cards(None).unwrap().len(), 5);
}

#[test]
fn staged_snapshot_and_local_link_sync_preserve_saved_excerpt() {
    let temp = TestDir::new();
    let salt = engine(&temp.0.join("a"));
    let page = create_page(&salt, false);
    let path = temp.0.join("lecture.pdf");
    fixture_pdf(&path, None);
    let android_link = salt
        .vault
        .add_page_material_local_link(
            &page,
            None,
            "lecture.pdf",
            "pdf",
            None,
            0,
            "content://documents/lecture",
            "",
        )
        .unwrap();
    let _model = configure_reply(&salt, draft("p2_b0", 5));
    let (listener, events) = progress();
    let staged = temp.0.join("staged.pdf");
    fs::copy(&path, &staged).unwrap();
    let id = salt
        .start_pdf_workflow(
            json!({"material_id":android_link.material_id,"page_range":"2"}).to_string(),
            Some(staged.to_str().unwrap().into()),
            listener,
        )
        .unwrap();
    #[cfg(unix)]
    fs::remove_file(&staged).unwrap();
    let run = wait_status(&salt, &id, events, RunStatus::ReadyForReview);
    let snapshot = PathBuf::from(run.snapshot_file_path.unwrap());
    assert_eq!(
        fs::read(snapshot.clone()).unwrap(),
        fs::read(&path).unwrap()
    );
    let commit: Value = parse_json(
        &salt
            .commit_workflow_review_json(id, run.draft_revision)
            .unwrap(),
    )
    .unwrap();
    let ref_id = commit["receipt"]["source_ref_ids"][0]
        .as_str()
        .unwrap()
        .to_owned();
    assert!(!snapshot.exists());

    let remote = engine(&temp.0.join("b"));
    for packet in salt.vault.export_all_page_packets().unwrap() {
        remote
            .vault
            .import_delta_packet_bytes(&serde_json::to_vec(&packet).unwrap())
            .unwrap();
    }
    let resolve = |ref_id: &str| -> ResolvedMaterialSource {
        parse_json(
            &remote
                .resolve_material_source_json(android_link.material_id.clone(), ref_id.into(), None)
                .unwrap(),
        )
        .unwrap()
    };
    let missing = resolve(&ref_id);
    assert_eq!(missing.status, MaterialSourceStatus::MissingFile);
    assert!(missing.excerpt.unwrap().contains("photosynthesis"));
    assert_eq!(
        resolve("unrecognized").status,
        MaterialSourceStatus::NotFound
    );
    let wrong = temp.0.join("wrong.pdf");
    fixture_pdf(&wrong, Some("version"));
    remote
        .vault
        .rebind_local_material_link(&android_link.material_id, wrong.to_str().unwrap())
        .unwrap();
    assert_eq!(
        resolve(&ref_id).status,
        MaterialSourceStatus::VersionChanged
    );
    remote
        .vault
        .rebind_local_material_link(&android_link.material_id, path.to_str().unwrap())
        .unwrap();
    assert_eq!(resolve(&ref_id).status, MaterialSourceStatus::Ready);
}

#[test]
fn notes_only_and_cards_only_templates_commit_the_requested_output() {
    let temp = TestDir::new();
    let salt = engine(&temp.0);
    let path = temp.0.join("lecture.pdf");
    fixture_pdf(&path, None);
    for notes_only in [true, false] {
        let page = create_page(&salt, false);
        let material = add_local(&salt, &page, &path);
        let (template, output) = if notes_only {
            ("builtin.pdf_notes_only", draft("p2_b0", 0))
        } else {
            let mut output = draft("p2_b0", 5);
            output["note"] = Value::Null;
            ("builtin.pdf_cards_only", output)
        };
        let _model = configure_reply(&salt, output);
        let (run_id, events) = start(
            &salt,
            json!({
                "material_id": material.material_id,
                "template_id": template,
                "page_range": "2",
            }),
        );
        let run = wait_status(&salt, &run_id, events, RunStatus::ReadyForReview);
        assert_eq!(run.definition_snapshot.template_id, template);
        let reply: Value = parse_json(
            &salt
                .commit_workflow_review_json(run_id, run.draft_revision)
                .unwrap(),
        )
        .unwrap();
        let receipt: WorkflowCommitReceipt =
            serde_json::from_value(reply["receipt"].clone()).unwrap();
        assert_eq!(receipt.doc_id.is_some(), notes_only);
        assert_eq!(receipt.card_ids.len(), if notes_only { 0 } else { 5 });
    }
}

#[test]
fn retry_after_extraction_interruption_reuses_cached_pages() {
    let temp = TestDir::new();
    let path = temp.0.join("lecture.pdf");
    fixture_pdf(&path, None);
    let salt = engine(&temp.0);
    let page = create_page(&salt, false);
    let material = add_asset(&salt, &page, &path);
    let _model = configure_reply(&salt, draft("p2_b0", 5));
    let request = json!({"material_id":material.material_id,"page_range":"2"});
    let (first, events) = start(&salt, request.clone());
    let first = wait_status(&salt, &first, events, RunStatus::ReadyForReview);
    let unfinished = salt
        .workflows
        .start_run(&salt.vault, serde_json::from_value(request).unwrap(), None)
        .unwrap();
    let db =
        rusqlite::Connection::open(salt.vault.paths().local_dir().join("workflow.sqlite")).unwrap();
    db.execute("UPDATE pdf_page_cache SET last_accessed_utc = 0", [])
        .unwrap();
    db.execute_batch(
        "CREATE TRIGGER check_workflow_cache_hit BEFORE INSERT ON pdf_page_cache
         BEGIN SELECT RAISE(ABORT, 'expected a cached PDF page'); END;",
    )
    .unwrap();
    drop(salt);
    let salt = engine(&temp.0);
    assert_eq!(
        salt.workflows.get_run(&unfinished.run_id).unwrap().status,
        RunStatus::Interrupted
    );
    let _model = configure_reply(&salt, draft("p2_b0", 5));
    let (listener, events) = progress();
    salt.retry_workflow_generation(unfinished.run_id.clone(), "{}".into(), listener)
        .unwrap();
    let second = wait_status(&salt, &unfinished.run_id, events, RunStatus::ReadyForReview);
    let accessed: i64 = db
        .query_row("SELECT last_accessed_utc FROM pdf_page_cache", [], |row| {
            row.get(0)
        })
        .unwrap();
    assert!(accessed > 0);
    assert_eq!(first.extracted_pages, second.extracted_pages);
}

struct SearchProgress<F>(F);

impl<F: Fn(String, String) + Send + Sync> crate::StudyProgressListener for SearchProgress<F> {
    fn on_search_progress(&self, request_id: String, progress_json: String) {
        (self.0)(request_id, progress_json);
    }
}

#[test]
fn reader_search_cancels_over_ffi_and_engine_drop_releases_snapshots() {
    let dir = TestDir::new();
    let (engine, secrets) = open_engine(&dir.0.join("vault"));
    let page = create_page(&engine, false);
    let pdf = dir.0.join("reader.pdf");
    fixture_pdf(&pdf, None);
    let material = add_local(&engine, &page, &pdf);
    let session: salt_types::ReaderSession = serde_json::from_str(
        &engine
            .open_pdf_reader_json(material.material_id, None, None)
            .unwrap(),
    )
    .unwrap();
    let session_id = session.session_id.clone();
    let reader_path = Path::new(&session.render_path);
    assert!(reader_path.is_file());
    let scan: salt_types::PdfPageReadResult =
        serde_json::from_str(&engine.read_pdf_page_json(session_id.clone(), 4).unwrap()).unwrap();
    assert_eq!(scan.page_text.status, PdfPageStatus::NoTextLayer);

    let (tx, events) = mpsc::channel();
    let cancel = Arc::clone(&engine);
    let listener = SearchProgress(move |id: String, json: String| {
        tx.send((id.clone(), json)).unwrap();
        cancel.cancel_study_task(id).unwrap();
    });
    let result = engine.search_pdf_text_json(
        session_id.clone(),
        "search-1".into(),
        "中文😀".into(),
        Some(2),
        None,
        Box::new(listener),
    );
    assert!(matches!(result, Err(FfiError::Cancelled)));
    let (request, json) = events.recv_timeout(Duration::from_secs(1)).unwrap();
    let progress: salt_types::PdfSearchProgress = serde_json::from_str(&json).unwrap();
    assert_eq!(
        (request.as_str(), progress.page_index, progress.hit_count),
        ("search-1", 2, 1)
    );
    assert!(!json.contains("中文😀"));

    // The request ID is available again after the cancelled call.
    assert!(engine
        .search_pdf_text_json(
            session_id,
            "search-1".into(),
            "leaf".into(),
            None,
            None,
            Box::new(SearchProgress(|_, _| {})),
        )
        .is_ok());
    assert_eq!(secrets.load(Ordering::SeqCst), 0);
    drop(engine);
    assert!(!reader_path.exists());
    assert!(pdf.exists());
}

#[test]
fn changing_a_material_source_invalidates_only_its_reader_sessions() {
    let dir = TestDir::new();
    let engine = engine(&dir.0.join("vault"));
    let page = create_page(&engine, false);
    let pdf = dir.0.join("original.pdf");
    let rebound = dir.0.join("rebound.pdf");
    fixture_pdf(&pdf, None);
    fs::copy(&pdf, &rebound).unwrap();
    let first = add_local(&engine, &page, &pdf);
    let second = add_local(&engine, &page, &pdf);
    let open = |material: &PageMaterial| -> salt_types::ReaderSession {
        serde_json::from_str(
            &engine
                .open_pdf_reader_json(material.material_id.clone(), None, None)
                .unwrap(),
        )
        .unwrap()
    };
    let original = open(&first);
    let untouched = open(&second);
    assert_eq!(original.render_path, untouched.render_path);
    engine
        .rebind_local_material_link(first.material_id.clone(), rebound.to_str().unwrap().into())
        .unwrap();
    assert!(matches!(
        engine.read_pdf_page_json(original.session_id, 0),
        Err(FfiError::PdfExtraction { code, .. }) if code == "session_invalid",
    ));
    assert!(engine
        .read_pdf_page_json(untouched.session_id.clone(), 0)
        .is_ok());
    let local = open(&first);
    engine
        .convert_material_to_vault_asset_json(
            page,
            first.material_id.clone(),
            rebound.to_str().unwrap().into(),
        )
        .unwrap();
    assert!(matches!(
        engine.get_reader_prefs_json(local.session_id),
        Err(FfiError::PdfExtraction { code, .. }) if code == "session_invalid",
    ));
    let asset = open(&first);
    assert_ne!(asset.render_path, untouched.render_path);
    engine.close_pdf_reader(untouched.session_id).unwrap();
    assert!(!Path::new(&untouched.render_path).exists());
    assert!(Path::new(&asset.render_path).exists());
}

#[test]
fn study_ffi_commits_outputs_once_when_the_index_fails_and_after_reopen() {
    use salt_types::{MaterialCitationResult, MaterialLinkedCounts, ReaderSession, StudyCommitResult};
    let temp = TestDir::new();
    let salt = engine(&temp.0);
    let page = create_page(&salt, false);
    let path = temp.0.join("lecture.pdf");
    fixture_pdf(&path, None);
    let material = add_local(&salt, &page, &path);
    let open = |salt: &SaltEngine| -> ReaderSession {
        parse_json(&salt.open_pdf_reader_json(material.material_id.clone(), None, None).unwrap()).unwrap()
    };
    let session = open(&salt);
    let cite = |payload: Value| salt.create_material_citation_json(
        session.session_id.clone(), "citation".into(), payload.to_string(), None,
    );
    let invalid = json!({"anchor":{"kind":"page","page_index":1,"session_id":session.session_id}});
    assert!(matches!(cite(invalid), Err(FfiError::InvalidInput { .. })));
    let invalid = json!({"anchor":{"kind":"page","page_index":1,"render_path":session.render_path}});
    assert!(matches!(cite(invalid), Err(FfiError::InvalidInput { .. })));
    let response = cite(json!({"anchor":{"kind":"page","page_index":1,"label":"Source page"}})).unwrap();
    assert!(!response.contains(&session.session_id));
    assert!(!response.contains(&session.render_path));
    let citation: MaterialCitationResult = parse_json(&response).unwrap();
    assert_eq!(citation.markdown_link, format!("[p.2](salt-material://{}?ref={})", material.material_id, citation.ref_id));
    assert!(citation.source_ref.paragraph_id.is_empty());
    let resolved: ResolvedMaterialSource = parse_json(&salt.resolve_material_source_json(
        material.material_id.clone(), citation.ref_id.clone(), None,
    ).unwrap()).unwrap();
    assert_eq!(resolved.page_index, Some(1));
    assert_eq!(resolved.excerpt.as_deref(), Some("Source page"));
    assert!(resolved.paragraphs.is_empty());
    assert!(resolved.anchor_fallback_reason.is_none());

    let payload = json!({
        "anchor":{"kind":"existing_ref","ref_id": citation.ref_id},
        "create_excerpt_doc":true,
        "excerpt_title":"Source excerpt",
        "excerpt_body_markdown":"My reading notes",
        "flashcards":[{"front":"What was the source?","back":"The lecture."}]
    });
    let commit = |salt: &SaltEngine, session: &ReaderSession, payload: &Value| {
        salt.commit_material_excerpt_json(session.session_id.clone(), "excerpt".into(), payload.to_string(), None)
    };
    let wal = salt.vault.paths().wal_path();
    let backup = wal.with_extension("backup");
    fs::rename(&wal, &backup).unwrap();
    fs::create_dir(&wal).unwrap();
    assert!(matches!(commit(&salt, &session, &payload), Err(FfiError::Internal { .. })));
    let snapshot = salt.vault.get_page_snapshot(&page).unwrap();
    assert!(snapshot.cards.is_empty());
    assert_eq!(snapshot.documents.len(), 1);
    fs::remove_dir(&wal).unwrap();
    fs::rename(backup, wal).unwrap();

    let db = rusqlite::Connection::open(salt.vault.paths().sqlite_path()).unwrap();
    db.execute_batch("DROP TABLE pages_fts").unwrap();
    let committed: StudyCommitResult = parse_json(&commit(&salt, &session, &payload).unwrap()).unwrap();
    assert!(committed.index_refresh_pending);
    assert_eq!(committed.index_refresh_error.as_deref(), Some("Study index refresh failed"));
    let mut changed = payload.clone();
    changed["flashcards"][0]["back"] = json!("Different");
    assert!(matches!(commit(&salt, &session, &changed), Err(FfiError::Conflict { .. })));
    let replay: StudyCommitResult = parse_json(&commit(&salt, &session, &payload).unwrap()).unwrap();
    assert_eq!(replay.receipt, committed.receipt);
    drop(db);
    drop(salt);

    let salt = engine(&temp.0);
    let session = open(&salt);
    let replay: StudyCommitResult = parse_json(&commit(&salt, &session, &payload).unwrap()).unwrap();
    assert_eq!(replay.receipt, committed.receipt);
    assert!(!replay.index_refresh_pending);
    let snapshot = salt.vault.get_page_snapshot(&page).unwrap();
    let excerpt = snapshot.documents.iter().find(|doc| Some(&doc.doc_id) == committed.receipt.doc_id.as_ref()).unwrap();
    assert!(excerpt.body_markdown.contains(&citation.markdown_link));
    assert_eq!(snapshot.material_source_refs.len(), 1);
    assert_eq!(snapshot.cards.len(), 1);
    let refs = salt.vault.get_card_source_refs(&page, &snapshot.cards[0].card_id);
    assert_eq!(refs, vec![citation.source_ref]);
    let counts: MaterialLinkedCounts = parse_json(&salt.get_material_linked_counts_json(material.material_id).unwrap()).unwrap();
    assert_eq!((counts.note_count, counts.card_count), (1, 1));
}

#[test]
fn study_index_json_hides_private_sources_and_rebuilds_backlinks() {
    use salt_types::{CardMaterialSourceSummary, ListMaterialBacklinksResult};

    let directory = TestDir::new();
    let (engine, _) = open_engine(&directory.0);
    let owner = engine
        .vault
        .create_page("Owner", PageMode::Study, false, vec![], "")
        .unwrap();
    let material = engine
        .vault
        .add_page_material_local_link(
            &owner.page_id,
            None,
            "Lecture.pptx",
            "pptx",
            None,
            1,
            "content://test/ppt",
            "",
        )
        .unwrap();
    let linked = engine
        .vault
        .create_page(
            "Hidden text",
            PageMode::Study,
            true,
            vec![],
            &format!(
                "[source](salt-material://{}?ref=stale)",
                material.material_id
            ),
        )
        .unwrap();
    engine.rebuild_study_index().unwrap();
    let list = |include_private| {
        let request =
            json!({ "material_id": material.material_id, "include_private": include_private });
        let json = engine
            .list_material_backlinks_json(request.to_string())
            .unwrap();
        serde_json::from_str::<ListMaterialBacklinksResult>(&json).unwrap()
    };
    assert_eq!(list(false), ListMaterialBacklinksResult::default());
    let private = list(true);
    assert_eq!(private.stale_count, 1);
    assert_eq!(private.items[0].from_page_id, linked.page_id);
    assert!(private.items[0].has_stale_ref);
    engine.rebuild_study_index().unwrap();
    assert_eq!(list(true), private);
    let previous: CardMaterialSourceSummary = serde_json::from_value(json!({
        "material_id": material.material_id, "ref_id": "legacy", "page_index": 1,
        "paragraph_id": "old", "excerpt": "Excerpt"
    }))
    .unwrap();
    assert!(previous.source_hash.is_empty());
    assert!(previous.owner_page_id.is_empty());
    assert_eq!(previous.anchor_kind, None);
    assert_eq!(previous.material_title, None);
}

#[test]
fn m1_rich_legacy_backup_restore_and_failure_isolation() {
    use salt_types::*;
    let temp = TestDir::new();
    let root = temp.0.join("source");
    let pdf = temp.0.join("lecture.pdf");
    fixture_pdf(&pdf, None);
    let recovery = crate::VaultRecoveryService::new();
    let (page, deleted, asset_rel, recall_id, run_id, device, hashes, material_id, source_hash);
    {
        let engine = engine(&root);
        let private = engine
            .vault
            .create_page(
                "Private title",
                PageMode::Study,
                true,
                vec![],
                "Sensitive sample",
            )
            .unwrap();
        page = private.page_id;
        let material = add_asset(&engine, &page, &pdf);
        material_id = material.material_id.clone();
        source_hash = material.asset_hash.clone().unwrap();
        let source = salt_crdt::PdfStudySource {
            view: engine
                .vault
                .find_material_view(&material_id)
                .unwrap()
                .unwrap(),
            source_hash: source_hash.clone(),
            page_count: 5,
            local_binding: None,
        };
        let geometry = PageGeometry::from_crop_box([0.0, 0.0, 600.0, 800.0], 0).unwrap();
        engine
            .vault
            .commit_pdf_study(
                &source,
                "test_annotation",
                Some(0),
                Some(geometry),
                salt_crdt::PdfStudyEdit::Annotation(ApplyPdfAnnotationRequest::Create {
                    annotation_id: Some("ann_m1".into()),
                    anchor: PdfAnchorInput::Page {
                        page_index: 0,
                        label: None,
                    },
                    kind: PdfAnnotationKind::StickyNote,
                    color_argb: 0xff000000,
                    note_text: "M1 annotation".into(),
                }),
            )
            .unwrap();
        let stroke = PdfInkStrokeInput {
            stroke_id: "stroke_m1".into(),
            brush_kind: "pen".into(),
            color_argb: 0xff000000,
            base_width: 4.0,
            coord_version: PAGE_COORD_VERSION,
            points: vec![
                PdfInkPoint {
                    x: 5.0,
                    y: 8.0,
                    pressure: 1.0,
                    dt_ms: 0,
                },
                PdfInkPoint {
                    x: 10.0,
                    y: 15.0,
                    pressure: 1.0,
                    dt_ms: 10,
                },
            ],
        };
        engine
            .vault
            .commit_pdf_study(
                &source,
                "test_pdf_ink",
                Some(0),
                Some(geometry),
                salt_crdt::PdfStudyEdit::AppendInk(vec![stroke.clone()]),
            )
            .unwrap();
        let recall = engine
            .workflows
            .start_recall_attempt(
                &page,
                &material_id,
                &source_hash,
                true,
                Some(5),
                RecallScope {
                    page_ranges: vec![PageRange {
                        start_page: 0,
                        end_page: 0,
                    }],
                    anchor_ref_ids: vec![],
                    pending_anchors: vec![],
                },
                "Recall prompt".into(),
                Some(90),
                None,
            )
            .unwrap();
        recall_id = recall.attempt_id.clone();
        let recall = engine
            .workflows
            .save_recall_answer(
                &recall_id,
                &SaveRecallAnswerRequest {
                    expected_revision: recall.revision,
                    answer_text: Some("Saved local answer".into()),
                    elapsed_ms: Some(1000),
                    assisted: None,
                },
            )
            .unwrap();
        engine
            .workflows
            .append_recall_ink(
                &recall_id,
                &AppendRecallInkRequest {
                    expected_revision: recall.revision,
                    strokes: vec![stroke],
                },
            )
            .unwrap();
        // A local-link workflow contains a necessary immutable source snapshot.
        let local = add_local(&engine, &page, &pdf);
        let request: salt_workflow::StartPdfWorkflowRequest =
            serde_json::from_value(json!({"material_id":local.material_id,"page_range":"2-5"}))
                .unwrap();
        let run = engine
            .workflows
            .start_run(&engine.vault, request, None)
            .unwrap();
        let run = engine
            .workflows
            .extract_run(&engine.vault, &run, &CancellationToken::new())
            .unwrap();
        assert_eq!(run.status, RunStatus::AwaitingPartialConfirmation);
        run_id = run.run_id.clone();
        assert!(run.snapshot_file_path.is_some());
        engine
            .vault
            .capture_inbox_item(
                salt_types::InboxKind::QuickText,
                Some("Inbox text".into()),
                None,
                None,
                None,
                0,
                true,
            )
            .unwrap();
        deleted = engine
            .vault
            .create_page("Deleted page", PageMode::Study, false, vec![], "")
            .unwrap()
            .page_id;
        let (_, rel) = content_addressed_asset_rel_path(b"unique deleted asset", "png");
        asset_rel = rel;
        engine
            .vault
            .store_asset_bytes(&asset_rel, b"unique deleted asset")
            .unwrap();
        engine
            .vault
            .update_page_body(&deleted, &format!("![image]({asset_rel})"))
            .unwrap();
        engine.vault.delete_page(&deleted).unwrap();
        let mut config = engine.vault.load_router_config().unwrap();
        config.providers[0].api_key_ref = "vault://m1-secret".into();
        engine.vault.save_router_config(&config).unwrap();
        engine
            .vault
            .save_webdav_config(&WebDavConfig {
                enabled: true,
                password_key_ref: "vault://webdav-m1-secret".into(),
                endpoint: "https://example.test".into(),
                ..Default::default()
            })
            .unwrap();
        engine.vault.flush_all_dirty_deltas().unwrap();
        device = engine.vault.device_state().device_id;
        hashes = engine.vault.compute_vault_logical_hashes().unwrap();
    }
    fs::remove_file(root.join(".saltnote/vault_format.json")).unwrap();
    fn inventory(root: &Path) -> Vec<(PathBuf, String)> {
        fn walk(dir: &Path, out: &mut Vec<(PathBuf, String)>) {
            for entry in fs::read_dir(dir).unwrap() {
                let entry = entry.unwrap();
                let path = entry.path();
                if path.is_dir() {
                    walk(&path, out);
                } else {
                    out.push((
                        path.clone(),
                        salt_types::sha256_hex(&fs::read(path).unwrap()),
                    ));
                }
            }
        }
        let mut out = Vec::new();
        walk(root, &mut out);
        out.sort();
        out
    }
    let before = inventory(&root);
    let inspected: VaultInspectionReport = serde_json::from_str(
        &recovery
            .inspect_vault_json(root.to_string_lossy().into())
            .unwrap(),
    )
    .unwrap();
    assert_eq!(inspected.format_state, VaultFormatState::LegacyV08);
    assert_eq!(inspected.page_count, 2);
    assert_eq!(inspected.workflow_draft_count, 1);
    assert_eq!(inspected.recall_draft_count, 1);
    assert_eq!(inventory(&root), before);
    let checkpoint = temp.0.join("checkpoint");
    let info: UpgradeCheckpointInfo = serde_json::from_str(
        &recovery
            .create_upgrade_checkpoint_json(
                root.to_string_lossy().into(),
                checkpoint.to_string_lossy().into(),
            )
            .unwrap(),
    )
    .unwrap();
    assert!(info.verified_readonly);
    let engine = engine(&root);
    let archive = temp.0.join("sample.saltbackup");
    let result: BackupResult = serde_json::from_str(
        &engine
            .create_backup_json(
                archive.to_string_lossy().into(),
                "{}".into(),
                Some("m1 password".into()),
            )
            .unwrap(),
    )
    .unwrap();
    assert_eq!(result.status, BackupVerificationStatus::Verified);
    assert!(result.manifest.contains_private);
    assert_eq!(result.manifest.deleted_page_count, 1);
    assert_eq!(result.manifest.draft_count, 2);
    assert_eq!(result.manifest.root_state_hash, hashes.0);
    let staged: RestoreStageResult = serde_json::from_str(
        &recovery
            .stage_restore_json(
                archive.to_string_lossy().into(),
                Some("m1 password".into()),
                temp.0.to_string_lossy().into(),
                "Restored".into(),
            )
            .unwrap(),
    )
    .unwrap();
    assert!(staged.cold_reopen_verified);
    assert_ne!(staged.new_device_id, device);
    let final_dir = temp.0.join("activated");
    assert!(recovery
        .activate_restore_json(
            staged.restore_id.clone(),
            root.join("nested").to_string_lossy().into()
        )
        .is_err());
    recovery
        .activate_restore_json(staged.restore_id, final_dir.to_string_lossy().into())
        .unwrap();
    let vault = VaultStore::open(&final_dir, None).unwrap();
    let workflows = salt_workflow::WorkflowStore::open(&vault).unwrap();
    assert_eq!(vault.compute_vault_logical_hashes().unwrap(), hashes);
    assert!(vault.get_page_meta(&deleted).unwrap().is_deleted);
    assert_eq!(
        fs::read(vault.asset_abs_path_checked(&asset_rel).unwrap()).unwrap(),
        b"unique deleted asset"
    );
    assert!(vault
        .load_router_config()
        .unwrap()
        .providers
        .iter()
        .all(|p| p.api_key_ref.is_empty()));
    assert!(!vault.load_webdav_config().unwrap().enabled);
    assert!(!vault.load_sync_prefs().auto_sync_on_edit);
    let overlay = vault
        .get_pdf_page_overlay(&page, &material_id, &source_hash, 0)
        .unwrap();
    assert_eq!(overlay.annotations.len(), 1);
    let recalled = workflows
        .load_recall_attempt(&vault, &recall_id, true)
        .unwrap();
    assert_eq!(recalled.answer_text, "Saved local answer");
    assert_eq!(recalled.strokes.len(), 1);
    let run = workflows.get_run(&run_id).unwrap();
    assert!(Path::new(run.snapshot_file_path.as_ref().unwrap()).starts_with(&final_dir));
    assert!(Path::new(run.snapshot_file_path.as_ref().unwrap()).is_file());
    let original = engine.vault.compute_vault_logical_hashes().unwrap();
    assert!(recovery
        .verify_backup_json(archive.to_string_lossy().into(), Some("wrong".into()))
        .is_err());
    let truncated = temp.0.join("truncated.saltbackup");
    let bytes = fs::read(&archive).unwrap();
    fs::write(&truncated, &bytes[..bytes.len() - 1]).unwrap();
    assert!(recovery
        .stage_restore_json(
            truncated.to_string_lossy().into(),
            Some("m1 password".into()),
            temp.0.to_string_lossy().into(),
            "bad".into()
        )
        .is_err());
    assert!(recovery
        .stage_restore_json(
            archive.to_string_lossy().into(),
            Some("m1 password".into()),
            root.to_string_lossy().into(),
            "bad".into()
        )
        .is_err());
    assert_eq!(
        engine.vault.compute_vault_logical_hashes().unwrap(),
        original
    );
    assert_eq!(fs::read(&archive).unwrap(), bytes);
}
