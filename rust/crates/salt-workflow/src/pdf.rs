use lopdf::{
    content::Content, DecompressError, Dictionary, Document, Encoding, LoadOptions, Object,
    ObjectId, Stream,
};
use salt_crdt::MAX_VAULT_MATERIAL_BYTES;
use salt_types::{
    PageGeometry, PdfErrorCode, PdfPageStatus, PdfPageText, PdfParagraph, SaltError, SaltResult,
};
use serde::{Deserialize, Serialize};
use sha2::{Digest, Sha256};
use std::{
    collections::{HashMap, HashSet},
    fs::{self, File},
    io::{self, Read, Write},
    path::Path,
};
use tokio_util::sync::CancellationToken;

pub const EXTRACTOR_VERSION: u32 = 1;
pub const MAX_PDF_FILE_BYTES: u64 = MAX_VAULT_MATERIAL_BYTES;

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(default, deny_unknown_fields)]
pub struct ExtractionBudget {
    pub max_pages: usize,
    pub max_decompressed_bytes: usize,
    pub max_text_bytes: usize,
}

impl Default for ExtractionBudget {
    fn default() -> Self {
        Self {
            max_pages: 60,
            max_decompressed_bytes: 24 * 1024 * 1024,
            max_text_bytes: 2 * 1024 * 1024,
        }
    }
}

impl ExtractionBudget {
    pub(crate) fn validate(self) -> SaltResult<()> {
        let default = Self::default();
        if !(1..=default.max_pages).contains(&self.max_pages)
            || !(1..=default.max_decompressed_bytes).contains(&self.max_decompressed_bytes)
            || !(1..=default.max_text_bytes).contains(&self.max_text_bytes)
        {
            return Err(SaltError::InvalidInput(
                "PDF budgets must be positive and within the default safety limits".into(),
            ));
        }
        Ok(())
    }
}

pub(crate) fn budget_exceeded(resource: &str) -> SaltError {
    PdfErrorCode::BudgetExceeded.error(format!(
        "PDF {resource} exceeds the extraction budget. Narrow the page range or use a smaller PDF."
    ))
}

pub(crate) fn check_cancel(cancel: &CancellationToken) -> SaltResult<()> {
    if cancel.is_cancelled() {
        Err(SaltError::Cancelled)
    } else {
        Ok(())
    }
}

pub(crate) fn file_error(error: io::Error) -> SaltError {
    if error.kind() == io::ErrorKind::NotFound {
        PdfErrorCode::FileMissing.error("The PDF file is missing on this device")
    } else {
        SaltError::Io(error.to_string())
    }
}

// Read and hash the same bytes that are passed to lopdf. A bounded stream read also catches
// a file growing after the metadata check. Hash-only checks do not retain the file bytes.
pub(crate) fn read_pdf(
    path: &Path,
    retain_bytes: bool,
    cancel: &CancellationToken,
) -> SaltResult<(String, Vec<u8>)> {
    read_pdf_file(open_pdf_file(path)?, retain_bytes, cancel)
}

pub(crate) fn open_pdf_file(path: &Path) -> SaltResult<File> {
    if !fs::metadata(path).map_err(file_error)?.is_file() {
        return Err(PdfErrorCode::FileMissing.error("The PDF source is not a regular file"));
    }
    File::open(path).map_err(file_error)
}

pub(crate) fn validate_pdf_header(bytes: &[u8]) -> SaltResult<()> {
    if !bytes[..bytes.len().min(1024)]
        .windows(5)
        .any(|prefix| prefix == b"%PDF-")
    {
        return Err(PdfErrorCode::Corrupted.error("The source does not have a PDF header"));
    }
    Ok(())
}

pub(crate) fn read_pdf_file(
    file: File,
    retain_bytes: bool,
    cancel: &CancellationToken,
) -> SaltResult<(String, Vec<u8>)> {
    let mut bytes = Vec::new();
    let hash = if retain_bytes {
        stream_pdf_file(file, &mut bytes, cancel, file_error)?
    } else {
        stream_pdf_file(file, io::sink(), cancel, file_error)?
    };
    Ok((hash, bytes))
}

/// Hashes exactly the bytes written to the destination, even if a mutable source grows.
pub(crate) fn stream_pdf_file(
    file: File,
    mut destination: impl Write,
    cancel: &CancellationToken,
    map_io: fn(io::Error) -> SaltError,
) -> SaltResult<String> {
    let meta = file.metadata().map_err(map_io)?;
    if !meta.is_file() {
        return Err(PdfErrorCode::FileMissing.error("The PDF source is not a regular file"));
    }
    if meta.len() > MAX_PDF_FILE_BYTES {
        return Err(budget_exceeded("file size (100 MiB)"));
    }
    let mut reader = file.take(MAX_PDF_FILE_BYTES + 1);
    let mut buffer = [0; 64 * 1024];
    let mut hasher = Sha256::new();
    let mut total = 0;
    loop {
        check_cancel(cancel)?;
        let count = reader.read(&mut buffer).map_err(map_io)?;
        if count == 0 {
            break;
        }
        total += count as u64;
        if total > MAX_PDF_FILE_BYTES {
            return Err(budget_exceeded("file size (100 MiB)"));
        }
        hasher.update(&buffer[..count]);
        destination.write_all(&buffer[..count]).map_err(map_io)?;
    }
    Ok(format!("{:x}", hasher.finalize()))
}

pub(crate) struct PdfDocument {
    doc: Document,
    pages: Vec<ObjectId>,
}

impl PdfDocument {
    pub(crate) fn open(bytes: &[u8], budget: ExtractionBudget) -> SaltResult<Self> {
        validate_pdf_header(bytes)?;
        // lopdf also decodes structural xref and object streams on load. Its separate
        // per-stream cap is applied before any page streams are accessed.
        let doc = Document::load_mem_with_options(
            bytes,
            LoadOptions::with_max_decompressed_size(budget.max_decompressed_bytes),
        )
        .map_err(|error| match error {
            lopdf::Error::InvalidPassword | lopdf::Error::Decryption(_) => {
                PdfErrorCode::Encrypted.error("Encrypted PDFs are not supported")
            }
            ref other if is_decompression_limit(other) => budget_exceeded("decompressed bytes"),
            _ => PdfErrorCode::Corrupted.error(format!("Could not read PDF: {error}")),
        })?;
        if doc.is_encrypted() || doc.was_encrypted() {
            return Err(PdfErrorCode::Encrypted.error("Encrypted PDFs are not supported"));
        }
        let mut pages = Vec::new();
        // The PDF's declared /Count is untrusted and feeds lopdf's iterator size hint.
        for page in doc.page_iter() {
            pages.push(page);
        }
        if pages.is_empty() {
            return Err(PdfErrorCode::Corrupted.error("The PDF has no readable page tree"));
        }
        Ok(Self { doc, pages })
    }

    pub(crate) fn page_count(&self) -> u32 {
        self.pages.len() as u32
    }

    pub(crate) fn reader_geometries(&self) -> SaltResult<Vec<PageGeometry>> {
        let corrupt = || PdfErrorCode::Corrupted.error("Invalid PDF page tree");
        let root = self
            .doc
            .catalog()
            .and_then(|catalog| catalog.get(b"Pages"))
            .and_then(Object::as_reference)
            .and_then(|id| self.doc.get_dictionary(id))
            .map_err(|_| corrupt())?;
        let count = root
            .get_deref(b"Count", &self.doc)
            .and_then(Object::as_i64)
            .map_err(|_| corrupt())?;
        let unique_pages: HashSet<_> = self.pages.iter().collect();
        if unique_pages.len() != self.pages.len() {
            return Err(corrupt());
        }
        if count != i64::from(self.page_count()) {
            return Err(PdfErrorCode::PageCountMismatch
                .error("The PDF page tree count does not match its pages"));
        }
        self.pages
            .iter()
            .map(|&page| self.page_geometry(page))
            .collect()
    }

    pub(crate) fn geometry_at(&self, index: u32) -> SaltResult<PageGeometry> {
        let id = self.pages.get(index as usize)
            .ok_or_else(|| SaltError::InvalidInput("Physical page is outside the PDF".into()))?;
        self.page_geometry(*id)
    }

    fn page_geometry(&self, id: ObjectId) -> SaltResult<PageGeometry> {
        let corrupt = || PdfErrorCode::Corrupted.error("Invalid PDF page geometry");
        let page = self.doc.get_dictionary(id).map_err(|_| corrupt())?;
        let user_unit = self
            .page_attribute(page, b"UserUnit")?
            .map(Object::as_float)
            .transpose()
            .map_err(|_| corrupt())?
            .unwrap_or(1.0);
        let mut media = None;
        let mut crop = None;
        let mut rotation = None;
        let mut node = page;
        // PDF page attributes are inherited independently from the nearest ancestor.
        let mut visited = HashSet::from([id]);
        loop {
            if media.is_none() {
                media = self
                    .page_attribute(node, b"MediaBox")?
                    .map(|value| self.page_box(value))
                    .transpose()?;
            }
            if crop.is_none() {
                crop = self
                    .page_attribute(node, b"CropBox")?
                    .map(|value| self.page_box(value))
                    .transpose()?;
            }
            if rotation.is_none() {
                rotation = self
                    .page_attribute(node, b"Rotate")?
                    .map(Object::as_i64)
                    .transpose()
                    .map_err(|_| corrupt())?
                    .map(|angle| angle.rem_euclid(360) as u16);
            }
            if !node.has(b"Parent") {
                break;
            }
            let parent = node
                .get(b"Parent")
                .and_then(Object::as_reference)
                .map_err(|_| corrupt())?;
            if visited.len() >= 256 || !visited.insert(parent) {
                return Err(corrupt());
            }
            node = self.doc.get_dictionary(parent).map_err(|_| corrupt())?;
        }

        let media = media.ok_or_else(corrupt)?;
        let crop = crop.map_or(media, |crop| {
            [
                media[0].max(crop[0]),
                media[1].max(crop[1]),
                media[2].min(crop[2]),
                media[3].min(crop[3]),
            ]
        });
        PageGeometry::from_pdf_box(crop, rotation.unwrap_or(0), user_unit).map_err(|_| corrupt())
    }

    fn page_attribute<'a>(
        &'a self,
        node: &'a Dictionary,
        key: &[u8],
    ) -> SaltResult<Option<&'a Object>> {
        let Some(value) = node.get(key).ok() else {
            return Ok(None);
        };
        let (_, value) = self
            .doc
            .dereference(value)
            .map_err(|_| PdfErrorCode::Corrupted.error("Invalid PDF page attribute"))?;
        Ok((!matches!(value, Object::Null)).then_some(value))
    }

    fn page_box(&self, value: &Object) -> SaltResult<[f32; 4]> {
        let corrupt = || PdfErrorCode::Corrupted.error("Invalid PDF page box");
        let bounds = value.as_array().map_err(|_| corrupt())?;
        let mut result = [0.0; 4];
        if bounds.len() != result.len() {
            return Err(corrupt());
        }
        for (coord, value) in result.iter_mut().zip(bounds) {
            *coord = self
                .doc
                .dereference(value)
                .and_then(|(_, value)| value.as_float())
                .map_err(|_| corrupt())?;
            if !coord.is_finite() {
                return Err(corrupt());
            }
        }
        let [x0, y0, x1, y1] = result;
        Ok([x0.min(x1), y0.min(y1), x0.max(x1), y0.max(y1)])
    }

    pub(crate) fn extract(
        &self,
        page_index: u32,
        remaining: ExtractionBudget,
        cancel: &CancellationToken,
    ) -> SaltResult<MeasuredPage> {
        let Some(id) = self.pages.get(page_index as usize).copied() else {
            return Err(SaltError::InvalidInput(
                "PDF page index is outside the document".into(),
            ));
        };
        let mut reader = PageReader {
            doc: &self.doc,
            cancel,
            budget: remaining,
            decompressed: 0,
            text_bytes: 0,
            lines: Vec::new(),
            encodings: HashMap::new(),
        };
        let (status, paragraphs) = match reader.read_page(id) {
            Ok(()) => {
                let paragraphs = normalize_lines(page_index, reader.lines);
                let status = if paragraphs.is_empty() {
                    PdfPageStatus::NoTextLayer
                } else {
                    PdfPageStatus::Available
                };
                (status, paragraphs)
            }
            Err(SaltError::PdfExtraction {
                code: PdfErrorCode::Corrupted,
                ..
            }) => (PdfPageStatus::DecodeFailed, Vec::new()),
            Err(error) => return Err(error),
        };
        let normalized_size = paragraphs.iter().map(|p| p.text.len()).sum::<usize>()
            + paragraphs.len().saturating_sub(1) * 2;
        let text_bytes = reader.text_bytes.max(normalized_size);
        if text_bytes > remaining.max_text_bytes {
            return Err(budget_exceeded("extracted text bytes"));
        }
        Ok(MeasuredPage {
            page: PdfPageText {
                page_index,
                status,
                paragraphs,
            },
            decompressed_bytes: reader.decompressed,
            text_bytes,
        })
    }
}

#[derive(Debug, Clone)]
pub(crate) struct MeasuredPage {
    pub page: PdfPageText,
    pub decompressed_bytes: usize,
    pub text_bytes: usize,
}

impl MeasuredPage {
    pub(crate) fn charge(&self, remaining: &mut ExtractionBudget) -> SaltResult<()> {
        let decompressed = remaining
            .max_decompressed_bytes
            .checked_sub(self.decompressed_bytes)
            .ok_or_else(|| budget_exceeded("decompressed bytes"))?;
        let text = remaining
            .max_text_bytes
            .checked_sub(self.text_bytes)
            .ok_or_else(|| budget_exceeded("extracted text bytes"))?;
        remaining.max_decompressed_bytes = decompressed;
        remaining.max_text_bytes = text;
        Ok(())
    }
}

fn is_decompression_limit(error: &lopdf::Error) -> bool {
    matches!(
        error,
        lopdf::Error::Decompress(DecompressError::MemoryLimitExceeded { .. })
    )
}

fn decode_error(error: lopdf::Error) -> SaltError {
    if is_decompression_limit(&error) {
        budget_exceeded("decompressed bytes")
    } else {
        PdfErrorCode::Corrupted.error(format!("Could not decode PDF page: {error}"))
    }
}

type Matrix = [f64; 6];
const IDENTITY: Matrix = [1.0, 0.0, 0.0, 1.0, 0.0, 0.0];

fn compose(a: Matrix, b: Matrix) -> Matrix {
    let [a0, a1, a2, a3, a4, a5] = a;
    let [b0, b1, b2, b3, b4, b5] = b;
    [
        a0 * b0 + a2 * b1,
        a1 * b0 + a3 * b1,
        a0 * b2 + a2 * b3,
        a1 * b2 + a3 * b3,
        a0 * b4 + a2 * b5 + a4,
        a1 * b4 + a3 * b5 + a5,
    ]
}

fn matrix(values: &[Object]) -> Option<Matrix> {
    let mut result = IDENTITY;
    for (slot, value) in result.iter_mut().zip(values.get(..6)?) {
        *slot = value.as_float_f64().ok()?.clamp(-1e9, 1e9);
    }
    Some(result)
}

fn number(value: Option<&Object>) -> f64 {
    value
        .and_then(|value| value.as_float_f64().ok())
        .unwrap_or(0.0)
        .clamp(-1e9, 1e9)
}

#[derive(Clone)]
struct TextState {
    ctm: Matrix,
    line: Matrix,
    font: Vec<u8>,
    size: f64,
    leading: f64,
    advance: f64,
}

impl TextState {
    fn new(ctm: Matrix) -> Self {
        Self {
            ctm,
            line: IDENTITY,
            font: Vec::new(),
            size: 12.0,
            leading: 0.0,
            advance: 0.0,
        }
    }
    fn translate(&mut self, x: f64, y: f64) {
        self.line = compose(self.line, [1.0, 0.0, 0.0, 1.0, x, y]);
        self.advance = 0.0;
    }
}

struct TextLine {
    x: f64,
    y: f64,
    size: f64,
    end_x: f64,
    text: String,
}

struct PageReader<'a> {
    doc: &'a Document,
    cancel: &'a CancellationToken,
    budget: ExtractionBudget,
    decompressed: usize,
    text_bytes: usize,
    lines: Vec<TextLine>,
    encodings: HashMap<*const Dictionary, Encoding<'a>>,
}

impl<'a> PageReader<'a> {
    fn stream(&mut self, stream: &Stream) -> SaltResult<Vec<u8>> {
        let data = stream
            .decompressed_content_with_limit(self.budget.max_decompressed_bytes - self.decompressed)
            .map_err(decode_error)?;
        self.decompressed += data.len();
        Ok(data)
    }

    fn read_page(&mut self, id: ObjectId) -> SaltResult<()> {
        let page = self.doc.get_dictionary(id).map_err(decode_error)?;
        let (direct, indirect) = self.doc.get_page_resources(id).map_err(decode_error)?;
        let resources = direct.or_else(|| {
            indirect
                .first()
                .and_then(|id| self.doc.get_dictionary(*id).ok())
        });
        let mut data = Vec::new();
        if page.has(b"Contents") {
            let contents = page
                .get_deref(b"Contents", self.doc)
                .map_err(decode_error)?;
            match contents {
                Object::Null => {}
                Object::Stream(stream) => data = self.stream(stream)?,
                Object::Array(streams) => {
                    for item in streams {
                        check_cancel(self.cancel)?;
                        let stream = self
                            .doc
                            .dereference(item)
                            .and_then(|(_, object)| object.as_stream())
                            .map_err(decode_error)?;
                        data.extend(self.stream(stream)?);
                        data.push(b'\n');
                    }
                }
                _ => return Err(PdfErrorCode::Corrupted.error("Invalid PDF page content")),
            }
        }
        self.read_content(data, resources, IDENTITY, 0)
    }

    fn resource(
        &self,
        resources: Option<&'a Dictionary>,
        category: &[u8],
        name: &[u8],
    ) -> Option<&'a Object> {
        resources?
            .get_deref(category, self.doc)
            .ok()?
            .as_dict()
            .ok()?
            .get_deref(name, self.doc)
            .ok()
    }

    fn read_content(
        &mut self,
        data: Vec<u8>,
        resources: Option<&'a Dictionary>,
        ctm: Matrix,
        depth: usize,
    ) -> SaltResult<()> {
        if depth > 16 {
            return Err(PdfErrorCode::Corrupted.error("PDF form nesting is too deep"));
        }
        let mut state = TextState::new(ctm);
        let mut stack = Vec::new();
        for (index, operation) in Content::decode_iter(&data).enumerate() {
            if index % 256 == 0 {
                check_cancel(self.cancel)?;
            }
            let operation = operation.map_err(decode_error)?;
            let args = &operation.operands;
            match operation.operator.as_str() {
                "q" if stack.len() < 64 => stack.push(state.clone()),
                "q" => {
                    return Err(
                        PdfErrorCode::Corrupted.error("PDF graphics state is too deeply nested")
                    )
                }
                "Q" => {
                    if let Some(saved) = stack.pop() {
                        state = saved;
                    }
                }
                "cm" => {
                    if let Some(next) = matrix(args) {
                        state.ctm = compose(state.ctm, next);
                    }
                }
                "BT" => {
                    state.line = IDENTITY;
                    state.advance = 0.0;
                }
                "Tf" => {
                    state.font = args
                        .first()
                        .and_then(|arg| arg.as_name().ok())
                        .unwrap_or_default()
                        .to_vec();
                    state.size = number(args.get(1)).abs().max(1.0);
                }
                "Tm" => {
                    if let Some(next) = matrix(args) {
                        state.line = next;
                        state.advance = 0.0;
                    }
                }
                "Td" | "TD" => {
                    let y = number(args.get(1));
                    if operation.operator == "TD" {
                        state.leading = -y;
                    }
                    state.translate(number(args.first()), y);
                }
                "TL" => state.leading = number(args.first()),
                "T*" => state.translate(0.0, -state.leading),
                "Tj" | "TJ" | "'" | "\"" => {
                    if matches!(operation.operator.as_str(), "'" | "\"") {
                        state.translate(0.0, -state.leading);
                    }
                    let operand = if operation.operator == "\"" {
                        args.get(2)
                    } else {
                        args.first()
                    };
                    if let Some(operand) = operand {
                        self.show_text(operand, resources, &mut state)?;
                    }
                }
                "Do" => {
                    if let Some(stream) = args
                        .first()
                        .and_then(|arg| arg.as_name().ok())
                        .and_then(|name| self.resource(resources, b"XObject", name))
                        .and_then(|object| object.as_stream().ok())
                        .filter(|stream| {
                            stream.dict.get(b"Subtype").and_then(Object::as_name).ok()
                                == Some(b"Form".as_slice())
                        })
                    {
                        let form_resources = stream
                            .dict
                            .get_deref(b"Resources", self.doc)
                            .ok()
                            .and_then(|obj| obj.as_dict().ok())
                            .or(resources);
                        let transform = stream
                            .dict
                            .get(b"Matrix")
                            .and_then(Object::as_array)
                            .ok()
                            .and_then(|args| matrix(args))
                            .unwrap_or(IDENTITY);
                        let bytes = self.stream(stream)?;
                        self.read_content(
                            bytes,
                            form_resources,
                            compose(state.ctm, transform),
                            depth + 1,
                        )?;
                    }
                }
                _ => {}
            }
        }
        Ok(())
    }

    fn show_text(
        &mut self,
        operand: &Object,
        resources: Option<&'a Dictionary>,
        state: &mut TextState,
    ) -> SaltResult<()> {
        let items = match operand {
            Object::Array(items) => items.as_slice(),
            value => std::slice::from_ref(value),
        };
        let font = self
            .resource(resources, b"Font", &state.font)
            .and_then(|obj| obj.as_dict().ok());
        let mut text = String::new();
        for item in items {
            let remaining = self
                .budget
                .max_text_bytes
                .saturating_sub(self.text_bytes + text.len());
            match item {
                Object::String(bytes, _) if bytes.starts_with(&[0xfe, 0xff]) => {
                    let utf16 = bytes[2..].chunks_exact(2);
                    if !utf16.remainder().is_empty() {
                        return Err(decode_error(lopdf::Error::CharacterEncoding));
                    }
                    push_utf16(
                        utf16.map(|pair| u16::from_be_bytes([pair[0], pair[1]])),
                        &mut text,
                        remaining,
                    )?;
                }
                Object::String(bytes, _) if !bytes.is_empty() => {
                    let font = font.ok_or_else(|| decode_error(lopdf::Error::CharacterEncoding))?;
                    let key = font as *const Dictionary;
                    if !self.encodings.contains_key(&key) {
                        // Charge decoded CMaps to the run budget, including those in form resources.
                        for entry in [b"ToUnicode".as_slice(), b"Encoding"] {
                            if let Ok(stream) =
                                font.get_deref(entry, self.doc).and_then(Object::as_stream)
                            {
                                self.stream(stream)?;
                            }
                        }
                        let encoding = font
                            .get_font_encoding_with_limit(
                                self.doc,
                                self.budget.max_decompressed_bytes,
                            )
                            .map_err(decode_error)?;
                        self.encodings.insert(key, encoding);
                    }
                    decode_string(&self.encodings[&key], bytes, &mut text, remaining)?;
                }
                Object::Integer(_) | Object::Real(_)
                    if number(Some(item)) < -120.0 && !text.ends_with(' ') =>
                {
                    if remaining == 0 {
                        return Err(budget_exceeded("extracted text bytes"));
                    }
                    text.push(' ');
                }
                _ => {}
            }
        }
        self.text_bytes += text.len();
        if text.is_empty() {
            return Ok(());
        }
        let [a, b, _, _, x, y] = compose(state.ctm, state.line);
        let scale = a.hypot(b).max(1e-6);
        let horizontal = a / scale;
        let vertical = b / scale;
        // Project onto the text baseline and its perpendicular for rotated content.
        let (x, y) = (
            horizontal * x + vertical * y,
            -vertical * x + horizontal * y,
        );
        let size = state.size * scale;
        let advance = text.chars().count() as f64 * size * 0.5;
        let x = x + state.advance;
        state.advance += advance;
        if let Some(last) = self.lines.last_mut().filter(|line| {
            (line.y - y).abs() < size * 0.25 && x >= line.x && (x - line.end_x).abs() < size * 2.0
        }) {
            let gap = x - last.end_x;
            if gap > size * 0.25 && !last.text.ends_with(' ') && !text.starts_with(' ') {
                last.text.push(' ');
            }
            last.text.push_str(&text);
            last.end_x = x + advance;
        } else {
            self.lines.push(TextLine {
                x,
                y,
                size,
                end_x: x + advance,
                text,
            });
        }
        Ok(())
    }
}

fn push_utf16(units: impl Iterator<Item = u16>, text: &mut String, limit: usize) -> SaltResult<()> {
    let start = text.len();
    for decoded in char::decode_utf16(units) {
        let ch = decoded.map_err(|_| decode_error(lopdf::Error::CharacterEncoding))?;
        if text.len() - start + ch.len_utf8() > limit {
            return Err(budget_exceeded("extracted text bytes"));
        }
        text.push(ch);
    }
    Ok(())
}

fn decode_string(
    encoding: &Encoding<'_>,
    bytes: &[u8],
    output: &mut String,
    remaining: usize,
) -> SaltResult<()> {
    if let Encoding::UnicodeMapEncoding(cmap) = encoding {
        // Decode one mapped code at a time. A malicious CMap can map repeated short
        // source codes to long strings, so bounding the content stream alone is insufficient.
        let mut start = 0;
        let prior = output.len();
        while start < bytes.len() {
            let mut code = 0;
            let mapped = bytes[start..]
                .iter()
                .take(4)
                .enumerate()
                .find_map(|(i, byte)| {
                    code = (code << 8) | u32::from(*byte);
                    cmap.get(code, (i + 1) as u8).map(|units| (i + 1, units))
                });
            let (count, units) =
                mapped.ok_or_else(|| decode_error(lopdf::Error::CharacterEncoding))?;
            push_utf16(
                units.into_iter(),
                output,
                remaining - (output.len() - prior),
            )?;
            start += count;
        }
        return Ok(());
    }
    if let Encoding::SimpleEncoding(name) = encoding {
        if name.windows(4).any(|part| part == b"UCS2")
            || name.windows(5).any(|part| part == b"UTF16")
        {
            let utf16 = bytes.chunks_exact(2);
            if !utf16.remainder().is_empty() {
                return Err(decode_error(lopdf::Error::CharacterEncoding));
            }
            return push_utf16(
                utf16.map(|pair| u16::from_be_bytes([pair[0], pair[1]])),
                output,
                remaining,
            );
        }
    }
    let prior = output.len();
    for chunk in bytes.chunks(1024) {
        encoding
            .write_to_string(chunk, output)
            .map_err(decode_error)?;
        if output.len() - prior > remaining {
            return Err(budget_exceeded("extracted text bytes"));
        }
    }
    Ok(())
}

fn normalize_lines(page_index: u32, mut lines: Vec<TextLine>) -> Vec<PdfParagraph> {
    // Keep a consistent reading order for common two-column pages. Detect a wide
    // gap between starting positions and require two columns with overlapping y ranges.
    let mut starts: Vec<_> = lines.iter().map(|line| line.x).collect();
    starts.sort_by(f64::total_cmp);
    let split = starts
        .windows(2)
        .filter(|pair| pair[1] - pair[0] >= 85.0)
        .max_by(|a, b| (a[1] - a[0]).total_cmp(&(b[1] - b[0])))
        .map(|pair| (pair[0] + pair[1]) * 0.5);
    let column = |x: f64| split.is_some_and(|cut| x >= cut);
    let right: Vec<_> = lines
        .iter()
        .filter(|line| column(line.x))
        .take(32)
        .map(|line| line.y)
        .collect();
    let sort_columns = split.is_some()
        && lines.iter().any(|line| {
            !column(line.x) && right.iter().any(|y| (line.y - y).abs() < line.size * 2.0)
        });
    lines.sort_by(|a, b| {
        let group = if sort_columns {
            column(a.x).cmp(&column(b.x))
        } else {
            std::cmp::Ordering::Equal
        };
        group
            .then_with(|| b.y.total_cmp(&a.y))
            .then_with(|| a.x.total_cmp(&b.x))
    });

    let mut blocks: Vec<String> = Vec::new();
    let mut previous: Option<(f64, f64, f64)> = None;
    for line in lines {
        let normalized = line.text.replace("\r\n", "\n").replace('\r', "\n");
        for (index, segment) in normalized.split('\n').enumerate() {
            let text = segment.split_whitespace().collect::<Vec<_>>().join(" ");
            if text.is_empty() {
                if index > 0 {
                    previous = None;
                }
                continue;
            }
            let y = line.y - index as f64 * line.size;
            let join = previous.is_some_and(|(old_x, old_y, size)| {
                (line.x - old_x).abs() < size * 3.0 && (old_y - y).abs() < size * 1.75
            });
            if let Some(block) = blocks.last_mut().filter(|_| join) {
                let prior = block.chars().next_back().unwrap_or(' ');
                let first = text.chars().next().unwrap_or(' ');
                if prior == '\u{ad}' || (prior == '-' && first.is_ascii_lowercase()) {
                    block.pop();
                } else if !(is_cjk(prior) && is_cjk(first)) {
                    block.push(' ');
                }
                block.push_str(&text);
            } else {
                blocks.push(text);
            }
            previous = Some((line.x, y, line.size));
        }
    }
    let mut offset = 0;
    blocks
        .into_iter()
        .enumerate()
        .map(|(block_index, text)| {
            let char_start = offset;
            let char_end = char_start + text.chars().count() as u32;
            offset = char_end + 2;
            PdfParagraph {
                paragraph_id: format!("p{}_b{}", page_index + 1, block_index),
                text,
                char_start,
                char_end,
            }
        })
        .collect()
}

fn is_cjk(ch: char) -> bool {
    matches!(ch, '\u{3000}'..='\u{30ff}' | '\u{3400}'..='\u{9fff}' | '\u{ac00}'..='\u{d7af}' | '\u{20000}'..='\u{323af}')
}
