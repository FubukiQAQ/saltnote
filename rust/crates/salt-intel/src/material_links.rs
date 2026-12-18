use crate::{db_error, is_leech_card, IntelEngine};
use rusqlite::{params, Connection, OptionalExtension};
use salt_crdt::{PageStudyProjection, StudyInkPage, VaultStore};
use salt_types::{
    now_utc_ms, parse_material_links, BacklinkObjectKind, BacklinkOccurrence,
    ListMaterialBacklinksRequest, ListMaterialBacklinksResult, MaterialBacklinkItem,
    PdfAnnotationKind, SaltError, SaltResult,
};
use std::sync::atomic::Ordering;

const SCHEMA_VERSION: i64 = salt_types::INDEX_DB_SCHEMA_VERSION as i64;
const DEFAULT_LIMIT: u32 = 30;
const MAX_LIMIT: u32 = 100;

fn json_error(error: serde_json::Error) -> SaltError {
    SaltError::Database(error.to_string())
}

pub(super) fn init_schema(conn: &Connection) -> SaltResult<()> {
    let version: i64 = conn
        .pragma_query_value(None, "user_version", |row| row.get(0))
        .map_err(db_error)?;
    if version > SCHEMA_VERSION {
        return Err(SaltError::Database(
            "Unsupported study index version".into(),
        ));
    }
    conn.execute_batch(
        "CREATE TABLE IF NOT EXISTS material_targets (
            material_id TEXT PRIMARY KEY, owner_page_id TEXT NOT NULL,
            kind TEXT NOT NULL, asset_hash TEXT
        );
        CREATE TABLE IF NOT EXISTS material_anchors (
            material_id TEXT NOT NULL, ref_id TEXT NOT NULL, owner_page_id TEXT NOT NULL,
            source_hash TEXT NOT NULL, page_index INTEGER NOT NULL, paragraph_id TEXT,
            kind TEXT NOT NULL, PRIMARY KEY (material_id, ref_id)
        );
        CREATE TABLE IF NOT EXISTS material_mentions (
            from_page_id TEXT NOT NULL, object_kind TEXT NOT NULL, object_id TEXT NOT NULL,
            occurrence INTEGER NOT NULL, material_id TEXT NOT NULL, ref_id TEXT,
            text_offset INTEGER, PRIMARY KEY (from_page_id, object_kind, object_id, occurrence)
        );
        CREATE TABLE IF NOT EXISTS material_page_items (
            from_page_id TEXT NOT NULL, object_kind TEXT NOT NULL, object_id TEXT NOT NULL,
            material_id TEXT NOT NULL, source_hash TEXT NOT NULL, page_index INTEGER NOT NULL,
            PRIMARY KEY (from_page_id, object_kind, object_id, material_id, source_hash, page_index)
        );
        CREATE INDEX IF NOT EXISTS idx_material_targets_owner ON material_targets(owner_page_id);
        CREATE INDEX IF NOT EXISTS idx_material_anchors_owner ON material_anchors(owner_page_id);
        CREATE INDEX IF NOT EXISTS idx_material_anchors_page
            ON material_anchors(material_id, source_hash, page_index);
        CREATE INDEX IF NOT EXISTS idx_material_mentions_ref ON material_mentions(material_id, ref_id);
        CREATE INDEX IF NOT EXISTS idx_material_items_page
            ON material_page_items(material_id, source_hash, page_index);",
    )
    .map_err(db_error)?;
    // Both source tables have primary-key indexes beginning with from_page_id.
    if version < SCHEMA_VERSION {
        conn.pragma_update(None, "user_version", SCHEMA_VERSION)
            .map_err(db_error)?;
    }
    Ok(())
}

pub(super) fn clear(conn: &Connection) -> SaltResult<()> {
    conn.execute_batch(
        "DELETE FROM material_targets; DELETE FROM material_anchors;
         DELETE FROM material_mentions; DELETE FROM material_page_items;",
    )
    .map_err(db_error)
}

pub(super) fn remove_page(conn: &Connection, page_id: &str) -> SaltResult<()> {
    for sql in [
        "DELETE FROM material_targets WHERE owner_page_id = ?1",
        "DELETE FROM material_anchors WHERE owner_page_id = ?1",
        "DELETE FROM material_mentions WHERE from_page_id = ?1",
        "DELETE FROM material_page_items WHERE from_page_id = ?1",
    ] {
        conn.execute(sql, [page_id]).map_err(db_error)?;
    }
    Ok(())
}

pub(super) fn write_page(conn: &Connection, page: &PageStudyProjection) -> SaltResult<()> {
    let mut target = conn
        .prepare_cached(
            "INSERT INTO material_targets (material_id, owner_page_id, kind, asset_hash)
         VALUES (?1, ?2, ?3, ?4)",
        )
        .map_err(db_error)?;
    for material in &page.materials {
        let kind = serde_json::to_value(material.kind).map_err(json_error)?;
        target
            .execute(params![
                material.material_id,
                page.page_id,
                kind.as_str(),
                material.asset_hash
            ])
            .map_err(db_error)?;
    }

    let mut anchor = conn
        .prepare_cached(
            "INSERT INTO material_anchors
         (material_id, ref_id, owner_page_id, source_hash, page_index, paragraph_id, kind)
         VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7)",
        )
        .map_err(db_error)?;
    for (ref_id, kind) in &page.material_anchor_details {
        let source = &page.material_source_refs[ref_id];
        if page
            .materials
            .iter()
            .any(|material| material.material_id == source.material_id)
        {
            let kind = serde_json::to_value(kind).map_err(json_error)?;
            anchor
                .execute(params![
                    source.material_id,
                    ref_id,
                    page.page_id,
                    source.source_hash,
                    source.page_index,
                    (!source.paragraph_id.is_empty()).then_some(&source.paragraph_id),
                    kind.as_str(),
                ])
                .map_err(db_error)?;
        }
    }

    let mut mention = conn
        .prepare_cached(
            "INSERT INTO material_mentions
         (from_page_id, object_kind, object_id, occurrence, material_id, ref_id, text_offset)
         VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7)",
        )
        .map_err(db_error)?;
    for doc in &page.documents {
        for (occurrence, link) in parse_material_links(&doc.body_markdown)
            .into_iter()
            .enumerate()
        {
            mention
                .execute(params![
                    page.page_id,
                    BacklinkObjectKind::Note.as_str(),
                    doc.doc_id,
                    occurrence,
                    link.material_id,
                    link.ref_id,
                    link.char_offset,
                ])
                .map_err(db_error)?;
        }
    }
    for card in page.cards.iter().filter(|card| !card.archived) {
        if let Some(sources) = page.card_source_refs.get(&card.card_id) {
            for (occurrence, source) in sources.iter().enumerate() {
                mention
                    .execute(params![
                        page.page_id,
                        BacklinkObjectKind::Flashcard.as_str(),
                        card.card_id,
                        occurrence,
                        source.material_id,
                        source.ref_id,
                        None::<u32>,
                    ])
                    .map_err(db_error)?;
            }
        }
    }
    for annotation in &page.pdf_annotations {
        if let Some(source) = page.material_source_refs.get(&annotation.ref_id) {
            mention
                .execute(params![
                    page.page_id,
                    BacklinkObjectKind::Annotation.as_str(),
                    annotation.annotation_id,
                    0,
                    source.material_id,
                    annotation.ref_id,
                    None::<u32>,
                ])
                .map_err(db_error)?;
        }
    }

    let mut page_item = conn
        .prepare_cached(
            "INSERT OR IGNORE INTO material_page_items
         (from_page_id, object_kind, object_id, material_id, source_hash, page_index)
         VALUES (?1, ?2, ?3, ?4, ?5, ?6)",
        )
        .map_err(db_error)?;
    for ink in &page.pdf_ink {
        page_item
            .execute(params![
                page.page_id,
                BacklinkObjectKind::InkPage.as_str(),
                ink_id(ink),
                ink.material_id,
                ink.source_hash,
                ink.page_index,
            ])
            .map_err(db_error)?;
    }
    for recall in &page.recalls {
        for page_index in &recall.page_indices {
            page_item
                .execute(params![
                    page.page_id,
                    BacklinkObjectKind::Recall.as_str(),
                    recall.recall_id,
                    recall.material_id,
                    recall.source_hash,
                    page_index,
                ])
                .map_err(db_error)?;
        }
    }
    Ok(())
}

fn ink_id(ink: &StudyInkPage) -> String {
    format!("{}/{}/{}", ink.material_id, ink.source_hash, ink.page_index)
}

#[derive(Clone, PartialEq, Eq, PartialOrd, Ord, serde::Serialize, serde::Deserialize)]
struct ObjectKey {
    page_id: String,
    kind: String,
    id: String,
}

struct IndexedOccurrence {
    key: ObjectKey,
    occurrence: u32,
    ref_id: Option<String>,
    char_offset: Option<u32>,
    source_hash: Option<String>,
    page_index: Option<u32>,
}

fn query_occurrences(
    conn: &Connection,
    request: &ListMaterialBacklinksRequest,
    owner_id: &str,
) -> SaltResult<Vec<IndexedOccurrence>> {
    let mut stmt = conn
        .prepare_cached(
            "SELECT m.from_page_id, m.object_kind, m.object_id, m.occurrence, m.ref_id,
                m.text_offset, a.source_hash, a.page_index
         FROM material_mentions m
         LEFT JOIN material_anchors a
           ON a.material_id = m.material_id AND a.ref_id = m.ref_id AND a.owner_page_id = ?7
         WHERE m.material_id = ?1 AND (?2 IS NULL OR a.source_hash = ?2)
           AND (?3 IS NULL OR a.page_index = ?3) AND (?4 IS NULL OR m.ref_id = ?4)
           AND (?5 IS NULL OR m.object_kind = ?5) AND (NOT ?6 OR m.ref_id IS NULL)
         UNION ALL
         SELECT p.from_page_id, p.object_kind, p.object_id, 0, NULL, NULL,
                p.source_hash, p.page_index
         FROM material_page_items p
         WHERE p.material_id = ?1 AND (?2 IS NULL OR p.source_hash = ?2)
           AND (?3 IS NULL OR p.page_index = ?3) AND ?4 IS NULL
           AND (?5 IS NULL OR p.object_kind = ?5) AND NOT ?6
         ORDER BY 1, 2, 3, 4, 7, 8",
        )
        .map_err(db_error)?;
    let rows = stmt
        .query_map(
            params![
                request.material_id,
                request.source_hash,
                request.page_index,
                request.ref_id,
                request.kind.map(BacklinkObjectKind::as_str),
                request.material_only,
                owner_id,
            ],
            |row| {
                Ok(IndexedOccurrence {
                    key: ObjectKey {
                        page_id: row.get(0)?,
                        kind: row.get(1)?,
                        id: row.get(2)?,
                    },
                    occurrence: row.get(3)?,
                    ref_id: row.get(4)?,
                    char_offset: row.get(5)?,
                    source_hash: row.get(6)?,
                    page_index: row.get(7)?,
                })
            },
        )
        .map_err(db_error)?;
    rows.collect::<rusqlite::Result<_>>().map_err(db_error)
}

impl IntelEngine {
    pub fn list_material_backlinks(
        &self,
        vault: &VaultStore,
        request: &ListMaterialBacklinksRequest,
    ) -> SaltResult<ListMaterialBacklinksResult> {
        let cursor: Option<ObjectKey> = request
            .cursor
            .as_deref()
            .map(serde_json::from_str)
            .transpose()
            .map_err(|_| SaltError::InvalidInput("Invalid backlink cursor".into()))?;
        let limit = request.limit.unwrap_or(DEFAULT_LIMIT).clamp(1, MAX_LIMIT) as usize;
        let _refresh = self.refresh_lock.lock();
        let conn = self.conn.lock();
        let live = vault.study_projection_reader();
        let mut result = ListMaterialBacklinksResult {
            index_refresh_pending: self.index_needs_rebuild.load(Ordering::Acquire),
            ..Default::default()
        };
        let owner_id: Option<String> = conn
            .query_row(
                "SELECT owner_page_id FROM material_targets WHERE material_id = ?1",
                [&request.material_id],
                |row| row.get(0),
            )
            .optional()
            .map_err(db_error)?;
        let Some(owner_id) = owner_id else {
            return Ok(result);
        };
        let owner_meta = match live.page_meta(&owner_id) {
            Ok(meta)
                if !meta.is_deleted && live.material_is_live(&owner_id, &request.material_id) =>
            {
                meta
            }
            _ => return Ok(result),
        };
        let include_private = request.include_private || owner_meta.is_private;
        let indexed = query_occurrences(&conn, request, &owner_id)?;
        if indexed.is_empty() {
            return Ok(result);
        }
        let owner = live.page_projection(&owner_id)?;
        let mut last_key = None;
        let now = now_utc_ms();
        for page_rows in indexed.chunk_by(|a, b| a.key.page_id == b.key.page_id) {
            let page_id = &page_rows[0].key.page_id;
            let source_page;
            let page = if *page_id == owner_id {
                &owner
            } else {
                let Ok(meta) = live.page_meta(page_id) else {
                    continue;
                };
                if meta.is_deleted || (meta.is_private && !include_private) {
                    continue;
                }
                source_page = live.page_projection(page_id)?;
                &source_page
            };
            for rows in page_rows.chunk_by(|a, b| a.key == b.key) {
                let key = &rows[0].key;
                let Some(object) = LiveObject::find(page, key) else {
                    continue;
                };
                let occurrences = object.occurrences(rows, &owner, request);
                if occurrences.is_empty() {
                    continue;
                }
                let has_stale_ref = occurrences.iter().any(|occurrence| occurrence.is_stale);
                result.stale_count += u32::from(has_stale_ref);
                if cursor.as_ref().is_some_and(|cursor| key <= cursor) {
                    continue;
                }
                if result.items.len() == limit {
                    if result.next_cursor.is_none() {
                        result.next_cursor = last_key
                            .as_ref()
                            .map(serde_json::to_string)
                            .transpose()
                            .map_err(json_error)?;
                    }
                    continue;
                }
                let mut item = object.into_item(page, key, occurrences, has_stale_ref);
                if item.object_kind == BacklinkObjectKind::Flashcard {
                    let state = conn
                        .query_row(
                            "SELECT due_at_utc, reps, lapses, difficulty
                         FROM fsrs_card_state WHERE card_id = ?1 AND page_id = ?2 AND archived = 0",
                            params![key.id, key.page_id],
                            |row| {
                                Ok((row.get::<_, i64>(0)?, row.get(1)?, row.get(2)?, row.get(3)?))
                            },
                        )
                        .optional()
                        .map_err(db_error)?;
                    if let Some((due, reps, lapses, difficulty)) = state {
                        item.is_due = Some(due <= now);
                        item.is_leech = Some(is_leech_card(reps, lapses, difficulty));
                    }
                }
                result.items.push(item);
                last_key = Some(key);
            }
        }
        drop(live);
        drop(conn);
        if cursor.is_none() && result.items.len() < limit {
            let exam_items = self.list_exam_material_backlinks(vault, request);
            for item in exam_items {
                if result.items.len() >= limit {
                    break;
                }
                if item.has_stale_ref {
                    result.stale_count += 1;
                }
                result.items.push(item);
            }
        }
        Ok(result)
    }
}

enum LiveObject<'a> {
    Note(&'a salt_crdt::StudyDocument),
    Card(&'a salt_crdt::StudyCard, &'a [salt_crdt::StudyCardSource]),
    Annotation(&'a salt_crdt::StudyAnnotation),
    Ink(&'a StudyInkPage),
    Recall(&'a salt_crdt::RecallProjectionSummary),
}

impl<'a> LiveObject<'a> {
    fn find(page: &'a PageStudyProjection, key: &ObjectKey) -> Option<Self> {
        match key.kind.as_str() {
            "note" => page
                .documents
                .iter()
                .find(|doc| doc.doc_id == key.id)
                .map(Self::Note),
            "flashcard" => {
                let card = page
                    .cards
                    .iter()
                    .find(|card| card.card_id == key.id && !card.archived)?;
                Some(Self::Card(card, page.card_source_refs.get(&key.id)?))
            }
            "annotation" => page
                .pdf_annotations
                .iter()
                .find(|mark| mark.annotation_id == key.id)
                .map(Self::Annotation),
            "ink_page" => page
                .pdf_ink
                .iter()
                .find(|ink| ink_id(ink) == key.id)
                .map(Self::Ink),
            "recall" => page
                .recalls
                .iter()
                .find(|recall| recall.recall_id == key.id)
                .map(Self::Recall),
            _ => None,
        }
    }

    fn occurrences(
        &self,
        rows: &[IndexedOccurrence],
        owner: &PageStudyProjection,
        request: &ListMaterialBacklinksRequest,
    ) -> Vec<BacklinkOccurrence> {
        let links = if let Self::Note(doc) = self {
            parse_material_links(&doc.body_markdown)
        } else {
            Vec::new()
        };
        rows.iter()
            .enumerate()
            .filter_map(|(index, row)| {
                let mut occurrence = BacklinkOccurrence {
                    occurrence: row.occurrence,
                    ref_id: row.ref_id.clone(),
                    page_index: row.page_index,
                    source_hash: row.source_hash.clone(),
                    char_offset: row.char_offset,
                    anchor_kind: None,
                    snippet: None,
                    is_stale: false,
                };
                let index_in_object = row.occurrence as usize;
                match self {
                    Self::Note(_) => {
                        let link = links.get(index_in_object)?;
                        if link.material_id != request.material_id
                            || link.ref_id != row.ref_id
                            || Some(link.char_offset as u32) != row.char_offset
                        {
                            return None;
                        }
                    }
                    Self::Card(_, sources) => {
                        let source = sources.get(index_in_object)?;
                        if source.material_id != request.material_id
                            || Some(&source.ref_id) != row.ref_id.as_ref()
                        {
                            return None;
                        }
                    }
                    Self::Annotation(mark) => {
                        if Some(&mark.ref_id) != row.ref_id.as_ref() {
                            return None;
                        }
                    }
                    Self::Ink(ink) => {
                        if row.source_hash.as_ref() != Some(&ink.source_hash)
                            || row.page_index != Some(ink.page_index)
                        {
                            return None;
                        }
                    }
                    Self::Recall(recall) => {
                        if row.source_hash.as_ref() != Some(&recall.source_hash)
                            || !row
                                .page_index
                                .is_some_and(|page| recall.page_indices.contains(&page))
                        {
                            return None;
                        }
                        occurrence.occurrence = index as u32;
                    }
                }
                if let Some(ref_id) = &row.ref_id {
                    let anchor = owner
                        .material_source_refs
                        .get(ref_id)
                        .zip(owner.material_anchor_details.get(ref_id))
                        .filter(|(source, _)| {
                            source.material_id == request.material_id
                                && row.source_hash.as_ref() == Some(&source.source_hash)
                                && row.page_index == Some(source.page_index)
                        });
                    if let Some((_, kind)) = anchor {
                        occurrence.anchor_kind = Some(*kind);
                    } else if matches!(self, Self::Note(_))
                        && request.source_hash.is_none()
                        && request.page_index.is_none()
                    {
                        occurrence.is_stale = true;
                        occurrence.source_hash = None;
                        occurrence.page_index = None;
                    } else {
                        return None;
                    }
                }
                Some(occurrence)
            })
            .collect()
    }

    fn into_item(
        self,
        page: &PageStudyProjection,
        key: &ObjectKey,
        mut occurrences: Vec<BacklinkOccurrence>,
        has_stale_ref: bool,
    ) -> MaterialBacklinkItem {
        let (kind, title, text, updated_at_utc, annotation_kind, stroke_count) = match self {
            Self::Note(doc) => {
                for occurrence in &mut occurrences {
                    occurrence.snippet = occurrence
                        .char_offset
                        .map(|offset| note_snippet(&doc.body_markdown, offset as usize));
                }
                (
                    BacklinkObjectKind::Note,
                    doc.title.as_str(),
                    &doc.body_markdown[..],
                    doc.updated_at_utc,
                    None,
                    None,
                )
            }
            Self::Card(card, _) => (
                BacklinkObjectKind::Flashcard,
                &card.front[..],
                "",
                card.updated_at_utc,
                None,
                None,
            ),
            Self::Annotation(mark) => {
                let title = match mark.kind {
                    PdfAnnotationKind::ParagraphHighlight => "Highlight",
                    PdfAnnotationKind::RegionBox => "Region",
                    PdfAnnotationKind::StickyNote => "Sticky note",
                };
                (
                    BacklinkObjectKind::Annotation,
                    title,
                    &mark.note_text[..],
                    mark.updated_at_utc,
                    Some(mark.kind),
                    None,
                )
            }
            Self::Ink(ink) => (
                BacklinkObjectKind::InkPage,
                "Ink",
                "",
                ink.updated_at_utc,
                None,
                Some(ink.stroke_count),
            ),
            Self::Recall(recall) => (
                BacklinkObjectKind::Recall,
                &recall.title[..],
                &recall.summary[..],
                recall.updated_at_utc,
                None,
                None,
            ),
        };
        let summary = occurrences
            .first()
            .and_then(|occurrence| occurrence.snippet.clone())
            .unwrap_or_else(|| short_text(text, 160));
        MaterialBacklinkItem {
            object_kind: kind,
            object_id: key.id.clone(),
            from_page_id: page.page_id.clone(),
            from_page_title: page.title.clone(),
            from_doc_id: (kind == BacklinkObjectKind::Note).then(|| key.id.clone()),
            title: short_text(title, 100),
            summary,
            is_private_source: page.is_private,
            has_stale_ref,
            occurrence_count: occurrences.len() as u32,
            occurrences,
            updated_at_utc,
            is_due: None,
            is_leech: None,
            annotation_kind,
            stroke_count,
        }
    }
}

fn short_text(text: &str, limit: usize) -> String {
    text.trim().chars().take(limit).collect()
}

fn note_snippet(body: &str, offset: usize) -> String {
    body.chars()
        .skip(offset.saturating_sub(48))
        .take(160)
        .collect::<String>()
        .trim()
        .to_owned()
}

#[cfg(test)]
#[path = "material_links_tests.rs"]
mod tests;
