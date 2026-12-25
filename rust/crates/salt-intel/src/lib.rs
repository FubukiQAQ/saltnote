mod atlas;
pub mod exam_index;
mod material_links;
pub mod planner;

use fsrs::{MemoryState, DEFAULT_PARAMETERS, FSRS};
use parking_lot::Mutex;
use rusqlite::{params, Connection};
use salt_canvas::extract_markdown_context;
use salt_crdt::{combine_documents_for_search, DocChangeEvent, VaultStore, MAIN_DOC_ID};
use salt_types::{
    decode_page_tags, encode_page_tags, new_ulid, now_utc_ms, sha256_hex,
    CardMaterialSourceSummary, FlashCard, FsrsCardState, GroundingChunk, InboxPageSuggestion,
    LearningInsightsSummary, MicroSessionPlan, PageMeta, PageSnapshot, RelatedNoteSpark,
    ReviewCardView, ReviewLog, ReviewRating, ReviewScope, SaltError, SaltResult, SearchHit,
    TopicMasteryStat,
};
use std::collections::{HashMap, HashSet};
use std::path::Path;
use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::{Arc, Weak};

/// Deduplication window for concurrent cross-device reviews of the same card (15 minutes).
pub const CROSS_DEVICE_DEDUP_WINDOW_MS: i64 = 15 * 60 * 1000;
const MS_PER_DAY: f64 = 86_400_000.0;
const DESIRED_RETENTION: f32 = 0.9;

/// Local derived SQLite FTS5 + FSRS state database (`.saltnote/local/index.sqlite`).
/// Completely rebuildable from CRDT truth; hardcoded ignored by sync.
pub struct IntelEngine {
    conn: Mutex<Connection>,
    vault: Mutex<Option<Weak<VaultStore>>>,
    refresh_lock: Mutex<()>,
    index_needs_rebuild: AtomicBool,
    stop_listener: AtomicBool,
}

impl IntelEngine {
    pub fn open(sqlite_path: impl AsRef<Path>) -> SaltResult<Self> {
        if let Some(parent) = sqlite_path.as_ref().parent() {
            std::fs::create_dir_all(parent).map_err(|e| SaltError::Io(e.to_string()))?;
        }
        let mut conn = Connection::open(sqlite_path)
            .map_err(|e| SaltError::Database(format!("Failed to open index.sqlite: {e}")))?;

        conn.execute_batch("PRAGMA journal_mode = WAL; PRAGMA synchronous = NORMAL;")
            .map_err(db_error)?;
        let tx = conn
            .transaction_with_behavior(rusqlite::TransactionBehavior::Immediate)
            .map_err(db_error)?;
        tx.execute_batch(
            r#"
            CREATE TABLE IF NOT EXISTS pages_meta (
                page_id TEXT PRIMARY KEY,
                title TEXT NOT NULL,
                is_private INTEGER NOT NULL DEFAULT 0,
                updated_at_utc INTEGER NOT NULL,
                tags_json TEXT NOT NULL DEFAULT '[]'
            );

            CREATE VIRTUAL TABLE IF NOT EXISTS pages_fts USING fts5(
                page_id UNINDEXED,
                title,
                body_raw UNINDEXED,
                body_tokens,
                tokenize = 'unicode61'
            );

            CREATE TABLE IF NOT EXISTS fsrs_card_state (
                card_id TEXT PRIMARY KEY,
                page_id TEXT NOT NULL,
                anchor_halo_id TEXT,
                front TEXT NOT NULL,
                back TEXT NOT NULL,
                stability REAL NOT NULL,
                difficulty REAL NOT NULL,
                reps INTEGER NOT NULL,
                lapses INTEGER NOT NULL,
                state INTEGER NOT NULL,
                last_review_utc INTEGER,
                due_at_utc INTEGER NOT NULL,
                archived INTEGER NOT NULL DEFAULT 0
            );
            CREATE INDEX IF NOT EXISTS idx_fsrs_due ON fsrs_card_state(due_at_utc);

            CREATE TABLE IF NOT EXISTS page_chunks (
                chunk_id TEXT PRIMARY KEY,
                page_id TEXT NOT NULL,
                doc_id TEXT NOT NULL,
                heading TEXT NOT NULL,
                body_raw TEXT NOT NULL,
                char_offset INTEGER NOT NULL,
                content_hash TEXT NOT NULL,
                updated_at_utc INTEGER NOT NULL
            );
            CREATE INDEX IF NOT EXISTS idx_chunks_page ON page_chunks(page_id);

            CREATE VIRTUAL TABLE IF NOT EXISTS chunks_fts USING fts5(
                chunk_id UNINDEXED,
                page_id UNINDEXED,
                heading_tokens,
                body_tokens,
                tokenize = 'unicode61'
            );

            CREATE TABLE IF NOT EXISTS chunk_embeddings (
                chunk_id TEXT NOT NULL,
                model_id TEXT NOT NULL,
                dims INTEGER NOT NULL,
                vector_blob BLOB NOT NULL,
                content_hash TEXT NOT NULL,
                PRIMARY KEY (chunk_id, model_id)
            );
            "#,
        )
        .map_err(|e| SaltError::Database(format!("Schema init failed: {e}")))?;
        let column_names = {
            let mut stmt = tx
                .prepare("PRAGMA table_info(pages_meta)")
                .map_err(db_error)?;
            let rows = stmt
                .query_map([], |row| row.get::<_, String>(1))
                .map_err(db_error)?;
            rows.collect::<rusqlite::Result<Vec<_>>>()
                .map_err(db_error)?
        };
        if !column_names.iter().any(|column| column == "tags_json") {
            tx.execute_batch(
                "ALTER TABLE pages_meta ADD COLUMN tags_json TEXT NOT NULL DEFAULT '[]'",
            )
            .map_err(db_error)?;
        }
        material_links::init_schema(&tx)?;
        tx.commit().map_err(db_error)?;

        Ok(Self {
            conn: Mutex::new(conn),
            vault: Mutex::new(None),
            refresh_lock: Mutex::new(()),
            index_needs_rebuild: AtomicBool::new(false),
            stop_listener: AtomicBool::new(false),
        })
    }

    /// Signals the background listener to stop and waits for any in-flight SQLite refresh
    /// to finish so Windows file handles are released before closing the Vault.
    pub fn shutdown_background_listener(&self) {
        self.stop_listener.store(true, Ordering::SeqCst);
        let _refresh = self.refresh_lock.lock();
    }

    pub fn index_refresh_needed(&self) -> bool { self.index_needs_rebuild.load(Ordering::Acquire) }

    /// Rebuilds the local search, FSRS and material backlinks indexes from Vault state.
    pub fn rebuild_from_vault(&self, vault: &VaultStore) -> SaltResult<()> {
        let _refresh = self.refresh_lock.lock();
        let result = self.rebuild_indexes(vault);
        self.index_needs_rebuild
            .store(result.is_err(), Ordering::Release);
        result
    }

    fn rebuild_indexes(&self, vault: &VaultStore) -> SaltResult<()> {
        let mut conn = self.conn.lock();
        let tx = conn.transaction().map_err(db_error)?;
        tx.execute_batch(
            "DELETE FROM pages_meta; DELETE FROM pages_fts;
             DELETE FROM page_chunks; DELETE FROM chunks_fts; DELETE FROM fsrs_card_state;",
        )
        .map_err(db_error)?;
        material_links::clear(&tx)?;
        let page_ids: Vec<_> = vault
            .study_projection_reader()
            .page_ids()
            .map(str::to_owned)
            .collect();
        for page_id in page_ids {
            let projection = vault.get_page_study_projection(&page_id)?;
            if projection.deleted {
                continue;
            }
            let snap = vault.get_page_snapshot(&page_id)?;
            if !snap.meta.is_deleted {
                let (body, chunks) = snapshot_index_content(&snap);
                write_page_index(&tx, &snap.meta, &body, &chunks)?;
                material_links::write_page(&tx, &projection)?;
            }
        }
        let (cards, logs) = vault.get_all_cards_and_logs();
        Self::store_fsrs(&tx, &cards, &logs)?;
        prune_embeddings(&tx)?;
        tx.commit().map_err(db_error)
    }

    /// Removes a deleted page from all local derived indexes.
    pub fn remove_page(&self, page_id: &str) -> SaltResult<()> {
        let _refresh = self.refresh_lock.lock();
        let result = (|| {
            let mut conn = self.conn.lock();
            let tx = conn.transaction().map_err(db_error)?;
            remove_indexed_page(&tx, page_id)?;
            tx.commit().map_err(db_error)
        })();
        self.record_refresh_result(result)
    }

    fn listener_rebuild_from_vault(&self, vault: &VaultStore) -> SaltResult<()> {
        let _refresh = self.refresh_lock.lock();
        if self.stop_listener.load(Ordering::Acquire) {
            return Ok(());
        }
        let result = self.rebuild_indexes(vault);
        self.index_needs_rebuild
            .store(result.is_err(), Ordering::Release);
        result
    }

    fn listener_refresh_vault_page(
        &self,
        vault: &VaultStore,
        page_id: &str,
        update_search: bool,
        update_cards: bool,
    ) -> SaltResult<()> {
        let _refresh = self.refresh_lock.lock();
        if self.stop_listener.load(Ordering::Acquire) {
            return Ok(());
        }
        self.refresh_vault_page_locked(vault, page_id, update_search, update_cards)
            .map(drop)
    }

    /// Subscribes to `salt-crdt` `DocChangeEvent` broadcast in a background Tokio task.
    pub fn spawn_background_listener(
        self: &Arc<Self>,
        vault: Arc<VaultStore>,
    ) -> tokio::task::JoinHandle<()> {
        *self.vault.lock() = Some(Arc::downgrade(&vault));
        let weak_engine = Arc::downgrade(self);
        let mut rx = vault.subscribe();
        let weak_vault = Arc::downgrade(&vault);
        tokio::spawn(async move {
            loop {
                let event = rx.recv().await;
                let (Some(engine), Some(vault)) = (weak_engine.upgrade(), weak_vault.upgrade())
                else {
                    break;
                };
                if engine.stop_listener.load(Ordering::Acquire) {
                    break;
                }
                match event {
                    Ok(
                        DocChangeEvent::PageUpdated { page_id, .. }
                        | DocChangeEvent::PageDeleted { page_id },
                    ) => {
                        let _ = engine.listener_refresh_vault_page(&vault, &page_id, true, false);
                    }
                    Ok(DocChangeEvent::CardsUpdated { page_id, .. }) => {
                        let _ = engine.listener_refresh_vault_page(&vault, &page_id, false, true);
                    }
                    Ok(DocChangeEvent::MaterialStudyUpdated { page_id, .. }) => {
                        let _ = engine.listener_refresh_vault_page(&vault, &page_id, false, false);
                    }
                    Ok(DocChangeEvent::InboxUpdated | DocChangeEvent::StudyPlanUpdated) => {}
                    Err(tokio::sync::broadcast::error::RecvError::Lagged(_)) => {
                        let _ = engine.listener_rebuild_from_vault(&vault);
                    }
                    Err(tokio::sync::broadcast::error::RecvError::Closed) => break,
                }
            }
        })
    }

    // ------------------------------------------------------------------------
    // FTS5 Full-Text Indexing & Millisecond Highlight Search
    // ------------------------------------------------------------------------

    pub fn index_page(&self, meta: &PageMeta, body_markdown: &str) -> SaltResult<()> {
        let chunks = split_markdown_into_chunks(MAIN_DOC_ID, &meta.title, body_markdown);
        self.replace_page_index(meta, body_markdown, &chunks)
    }

    /// Reads and indexes the latest snapshot in the same order as background refreshes.
    pub fn refresh_page_index(&self, vault: &VaultStore, page_id: &str) -> SaltResult<()> {
        self.refresh_vault_page(vault, page_id, true, false)
            .map(drop)
    }

    pub fn refresh_workflow_outputs(&self, vault: &VaultStore, page_id: &str) -> SaltResult<()> {
        let result = self.refresh_vault_page(vault, page_id, true, true).map(drop);
        if result.is_err() {
            // Even when FTS/search tables need rebuilding, still refresh FSRS card state so
            // newly committed cards remain immediately reviewable while preserving pending status.
            let _ = self.refresh_vault_page(vault, page_id, false, true);
            self.index_needs_rebuild.store(true, Ordering::Release);
        }
        result
    }

    pub fn refresh_card_outputs(
        &self,
        vault: &VaultStore,
        page_id: &str,
    ) -> SaltResult<Vec<FsrsCardState>> {
        self.refresh_vault_page(vault, page_id, false, true)
    }

    pub fn refresh_material_study(&self, vault: &VaultStore, page_id: &str) -> SaltResult<()> {
        self.refresh_vault_page(vault, page_id, false, false)
            .map(drop)
    }

    fn refresh_vault_page(
        &self,
        vault: &VaultStore,
        page_id: &str,
        update_search: bool,
        update_cards: bool,
    ) -> SaltResult<Vec<FsrsCardState>> {
        let _refresh = self.refresh_lock.lock();
        self.refresh_vault_page_locked(vault, page_id, update_search, update_cards)
    }

    fn refresh_vault_page_locked(
        &self,
        vault: &VaultStore,
        page_id: &str,
        update_search: bool,
        update_cards: bool,
    ) -> SaltResult<Vec<FsrsCardState>> {
        let result = (|| {
            let projection = vault.get_page_study_projection(page_id)?;
            let mut conn = self.conn.lock();
            let tx = conn.transaction().map_err(db_error)?;
            let mut states = Vec::new();
            if projection.deleted {
                remove_indexed_page(&tx, page_id)?;
            } else {
                material_links::remove_page(&tx, page_id)?;
                material_links::write_page(&tx, &projection)?;
                if update_search {
                    let snap = vault.get_page_snapshot(page_id)?;
                    if snap.meta.is_deleted {
                        remove_indexed_page(&tx, page_id)?;
                    } else {
                        let (body, chunks) = snapshot_index_content(&snap);
                        replace_search_index(&tx, &snap.meta, &body, &chunks)?;
                    }
                }
                if update_cards {
                    match vault.get_page_cards_and_logs(page_id) {
                        Ok((cards, logs)) => states = Self::store_fsrs(&tx, &cards, &logs)?,
                        Err(SaltError::PageNotFound(_)) => remove_indexed_page(&tx, page_id)?,
                        Err(error) => return Err(error),
                    }
                }
            }
            tx.commit().map_err(db_error)?;
            Ok(states)
        })();
        self.record_refresh_result(result)
    }

    fn record_refresh_result<T>(&self, result: SaltResult<T>) -> SaltResult<T> {
        if result.is_err() {
            self.index_needs_rebuild.store(true, Ordering::Release);
        }
        result
    }

    pub fn index_page_snapshot(&self, snap: &PageSnapshot) -> SaltResult<()> {
        let (body, chunks) = snapshot_index_content(snap);
        self.replace_page_index(&snap.meta, &body, &chunks)
    }

    fn replace_page_index(
        &self,
        meta: &PageMeta,
        body: &str,
        chunks: &[ChunkRecord],
    ) -> SaltResult<()> {
        if meta.is_deleted {
            return self.remove_page(&meta.page_id);
        }
        let mut conn = self.conn.lock();
        let tx = conn.transaction().map_err(db_error)?;
        replace_search_index(&tx, meta, body, chunks)?;
        tx.commit().map_err(db_error)
    }

    pub fn search(&self, query: &str, limit: usize) -> SaltResult<Vec<SearchHit>> {
        let trimmed = query.trim();
        if trimmed.is_empty() {
            return Ok(Vec::new());
        }

        let conn = self.conn.lock();
        let mut hits = Vec::new();
        let mut seen = std::collections::HashSet::new();

        // 1. Primary SQLite FTS5 ranked search (supports CJK bigrams & Latin prefix matching)
        let fts_query = build_fts5_match_query(trimmed);
        if !fts_query.is_empty() {
            if let Ok(mut stmt) = conn.prepare(
                "SELECT pages_fts.page_id, pages_meta.title, pages_meta.is_private, pages_fts.body_raw, bm25(pages_fts) AS score
                 FROM pages_fts
                 JOIN pages_meta ON pages_meta.page_id = pages_fts.page_id
                 WHERE pages_fts MATCH ?1
                 ORDER BY score ASC
                 LIMIT ?2",
            ) {
                if let Ok(rows) = stmt.query_map(params![fts_query, limit as i64], |row| {
                    let page_id: String = row.get(0)?;
                    let title: String = row.get(1)?;
                    let is_private: i64 = row.get(2)?;
                    let body_raw: String = row.get(3)?;
                    let score: f64 = row.get(4)?;
                    Ok(SearchHit {
                        page_id,
                        title,
                        snippet: build_highlighted_snippet(&body_raw, trimmed),
                        score: -score,
                        is_private: is_private != 0,
                    })
                }) {
                    for r in rows.flatten() {
                        if seen.insert(r.page_id.clone()) {
                            hits.push(r);
                        }
                    }
                }
            }
        }

        // 2. Substring fallback so infix Latin ("Note" -> "SaltNote") and symbol queries ("#private") always match
        if hits.len() < limit {
            let remaining = (limit - hits.len()) as i64;
            let lower_q = trimmed.to_lowercase();
            let mut stmt = conn
                .prepare(
                    "SELECT pages_meta.page_id, pages_meta.title, pages_meta.is_private, pages_fts.body_raw
                     FROM pages_meta
                     JOIN pages_fts ON pages_fts.page_id = pages_meta.page_id
                     WHERE instr(lower(pages_meta.title), ?1) > 0
                        OR instr(lower(pages_fts.title), ?1) > 0
                        OR instr(lower(pages_fts.body_raw), ?1) > 0
                     ORDER BY pages_meta.updated_at_utc DESC
                     LIMIT ?2",
                )
                .map_err(|e| SaltError::Database(e.to_string()))?;

            let rows = stmt
                .query_map(params![lower_q, remaining + seen.len() as i64], |row| {
                    let page_id: String = row.get(0)?;
                    let title: String = row.get(1)?;
                    let is_private: i64 = row.get(2)?;
                    let body_raw: String = row.get(3)?;
                    Ok(SearchHit {
                        page_id,
                        title,
                        snippet: build_highlighted_snippet(&body_raw, trimmed),
                        score: 0.5,
                        is_private: is_private != 0,
                    })
                })
                .map_err(|e| SaltError::Database(e.to_string()))?;

            for r in rows.flatten() {
                if hits.len() >= limit {
                    break;
                }
                if seen.insert(r.page_id.clone()) {
                    hits.push(r);
                }
            }
        }

        Ok(hits)
    }

    pub fn upsert_chunk_embedding(
        &self,
        chunk_id: &str,
        model_id: &str,
        content_hash: &str,
        vector: &[f32],
    ) -> SaltResult<()> {
        if model_id.trim().is_empty() || vector.is_empty() || vector.iter().any(|v| !v.is_finite())
        {
            return Err(SaltError::InvalidInput(
                "Embedding requires a model and finite vector".into(),
            ));
        }
        let inserted = self
            .conn
            .lock()
            .execute(
                "INSERT INTO chunk_embeddings (chunk_id, model_id, dims, vector_blob, content_hash)
             SELECT chunk_id, ?2, ?3, ?4, content_hash FROM page_chunks
             WHERE chunk_id = ?1 AND content_hash = ?5
             ON CONFLICT(chunk_id, model_id) DO UPDATE SET dims = excluded.dims,
               vector_blob = excluded.vector_blob, content_hash = excluded.content_hash",
                params![
                    chunk_id,
                    model_id,
                    vector.len() as i64,
                    encode_embedding(vector),
                    content_hash
                ],
            )
            .map_err(db_error)?;
        if inserted == 0 {
            return Err(SaltError::InvalidInput(format!(
                "Chunk {chunk_id} changed or was removed"
            )));
        }
        Ok(())
    }

    pub fn list_chunks_needing_embedding(
        &self,
        model_id: &str,
        allow_private: bool,
        limit: usize,
    ) -> SaltResult<Vec<(String, String, String)>> {
        let conn = self.conn.lock();
        let mut stmt = conn
            .prepare(&format!(
                "SELECT c.chunk_id, c.heading, c.body_raw, c.content_hash, c.page_id
             FROM page_chunks c JOIN pages_meta ON pages_meta.page_id = c.page_id
             LEFT JOIN chunk_embeddings e ON e.chunk_id = c.chunk_id AND e.model_id = ?1
             WHERE (e.chunk_id IS NULL OR e.content_hash <> c.content_hash) {}
             ORDER BY c.updated_at_utc DESC, c.chunk_id LIMIT ?2",
                private_page_filter(allow_private),
            ))
            .map_err(db_error)?;
        let rows = stmt
            .query_map(params![model_id, sql_limit(limit)], |row| {
                let heading: String = row.get(1)?;
                let body: String = row.get(2)?;
                let text = if heading.is_empty() || heading == body {
                    body
                } else {
                    format!("{heading}\n\n{body}")
                };
                Ok((row.get(0)?, text, row.get(3)?, row.get::<_, String>(4)?))
            })
            .map_err(db_error)?;
        let candidates = rows
            .collect::<rusqlite::Result<Vec<_>>>()
            .map_err(db_error)?;
        drop(stmt);
        drop(conn);
        let vault = self.vault.lock().as_ref().and_then(Weak::upgrade);
        Ok(candidates
            .into_iter()
            .filter_map(|(id, text, hash, page_id)| {
                (allow_private || still_public(vault.as_deref(), &page_id))
                    .then_some((id, text, hash))
            })
            .collect())
    }

    pub fn query_grounding_chunks(
        &self,
        query_text: &str,
        exclude_page_id: Option<&str>,
        allow_private: bool,
        query_embedding: Option<(&str, &[f32])>,
        top_k: usize,
        max_total_chars: usize,
    ) -> SaltResult<Vec<GroundingChunk>> {
        if top_k == 0 || max_total_chars == 0 {
            return Ok(Vec::new());
        }
        let terms = learning_query_terms(query_text);
        let conn = self.conn.lock();
        let pool_size = top_k.saturating_mul(4);
        let mut ranked = HashMap::new();
        if !terms.is_empty() {
            let quoted: Vec<_> = terms.iter().map(|term| fts_term(term)).collect();
            let mut lexical = grounding_fts(
                &conn,
                &quoted.join(" AND "),
                exclude_page_id,
                allow_private,
                pool_size,
            )?;
            if lexical.len() < top_k && quoted.len() > 1 {
                let mut seen: HashSet<_> =
                    lexical.iter().map(|chunk| chunk.chunk_id.clone()).collect();
                let fallback = grounding_fts(
                    &conn,
                    &quoted[..quoted.len().min(8)].join(" OR "),
                    exclude_page_id,
                    allow_private,
                    pool_size,
                )?;
                lexical.extend(
                    fallback
                        .into_iter()
                        .filter(|chunk| seen.insert(chunk.chunk_id.clone())),
                );
            }
            add_grounding_ranks(&mut ranked, lexical.into_iter().take(pool_size));
        }
        if let Some((model_id, query)) = query_embedding
            .filter(|(_, vector)| !vector.is_empty() && vector.iter().all(|v| v.is_finite()))
        {
            let semantic =
                grounding_vectors(&conn, model_id, query, exclude_page_id, allow_private)?;
            add_grounding_ranks(&mut ranked, semantic.into_iter().take(pool_size));
        }
        drop(conn);

        let vault = self.vault.lock().as_ref().and_then(Weak::upgrade);
        let mut page_privacy = HashMap::new();
        let mut ranked: Vec<_> = ranked
            .into_values()
            .filter_map(|mut chunk| {
                if let Some(vault) = &vault {
                    let privacy = page_privacy
                        .entry(chunk.page_id.clone())
                        .or_insert_with(|| {
                            vault
                                .get_page_meta(&chunk.page_id)
                                .ok()
                                .filter(|meta| !meta.is_deleted)
                                .map(|meta| meta.is_private)
                        });
                    chunk.is_private |= (*privacy)?;
                }
                (allow_private || !chunk.is_private).then_some(chunk)
            })
            .collect();
        ranked.sort_by(|a, b| {
            b.score
                .total_cmp(&a.score)
                .then_with(|| a.chunk_id.cmp(&b.chunk_id))
        });
        let mut remaining = max_total_chars;
        let mut result = Vec::new();
        for mut chunk in ranked.into_iter().take(top_k) {
            if remaining == 0 {
                break;
            }
            chunk.excerpt = chunk.excerpt.chars().take(remaining).collect();
            remaining -= chunk.excerpt.chars().count();
            result.push(chunk);
        }
        Ok(result)
    }

    pub fn find_related_notes(
        &self,
        vault: &VaultStore,
        page_id: &str,
        limit: usize,
    ) -> SaltResult<Vec<RelatedNoteSpark>> {
        if limit == 0 {
            return Ok(Vec::new());
        }
        let snap = vault.get_page_snapshot(page_id)?;
        if snap.meta.is_deleted {
            return Err(SaltError::PageNotFound(page_id.into()));
        }
        let (_, chunks) = snapshot_index_content(&snap);
        let mut keywords = format!("{} {}", snap.meta.title, snap.meta.tags.join(" "));
        for chunk in chunks.iter().take(12) {
            keywords.push(' ');
            keywords.push_str(&chunk.heading);
            keywords.push(' ');
            keywords.extend(chunk.body_raw.chars().take(140));
        }
        let pool_size = limit.saturating_mul(12).max(48);
        let matches = self.query_grounding_chunks(
            &keywords,
            Some(page_id),
            true,
            None,
            pool_size,
            pool_size.saturating_mul(350),
        )?;
        let mut best_chunks = HashMap::new();
        for chunk in matches {
            best_chunks.entry(chunk.page_id.clone()).or_insert(chunk);
        }
        let source_tags = tag_keys(&snap.meta.tags);
        let conn = self.conn.lock();
        let mut stmt = conn
            .prepare(
                "SELECT p.page_id, p.title, p.tags_json, COALESCE(d.due_count, 0)
             FROM pages_meta p LEFT JOIN (
                 SELECT page_id, COUNT(*) AS due_count FROM fsrs_card_state
                 WHERE archived = 0 AND due_at_utc <= ?2 GROUP BY page_id
             ) d ON d.page_id = p.page_id
             WHERE p.page_id <> ?1",
            )
            .map_err(db_error)?;
        let rows = stmt
            .query_map(params![page_id, now_utc_ms()], |row| {
                Ok((
                    row.get::<_, String>(0)?,
                    row.get::<_, String>(1)?,
                    row.get::<_, String>(2)?,
                    row.get::<_, u32>(3)?,
                ))
            })
            .map_err(db_error)?;
        let mut sparks = Vec::new();
        for row in rows {
            let (page_id, title, tags_json, due_card_count) = row.map_err(db_error)?;
            let tags = decode_page_tags(&tags_json)?;
            let target_tags = tag_keys(&tags);
            let mut shared_tags: Vec<_> = source_tags.intersection(&target_tags).cloned().collect();
            shared_tags.sort();
            let lexical_match = best_chunks.get(&page_id);
            if shared_tags.is_empty() && lexical_match.is_none() {
                continue;
            }
            let jaccard =
                shared_tags.len() as f64 / source_tags.union(&target_tags).count().max(1) as f64;
            let score = jaccard + lexical_match.map_or(0.0, |chunk| 30.0 * chunk.score);
            let reason = if !shared_tags.is_empty() {
                format!("Shared tags: {}", shared_tags.join(", "))
            } else if let Some(chunk) = lexical_match.filter(|chunk| !chunk.heading.is_empty()) {
                format!("Matching concepts in {}", chunk.heading)
            } else {
                "Matching concepts".into()
            };
            sparks.push(RelatedNoteSpark {
                page_id,
                title,
                reason,
                shared_tags,
                due_card_count,
                score,
            });
        }
        sparks.sort_by(|a, b| {
            b.score
                .total_cmp(&a.score)
                .then_with(|| a.page_id.cmp(&b.page_id))
        });
        sparks.truncate(limit);
        Ok(sparks)
    }

    pub fn suggest_target_page_for_text(
        &self,
        text: &str,
        include_private: bool,
    ) -> SaltResult<Option<InboxPageSuggestion>> {
        let terms = learning_query_terms(text);
        if terms.is_empty() {
            return Ok(None);
        }
        let fts_query = terms
            .iter()
            .map(|t| format!("\"{t}\""))
            .collect::<Vec<_>>()
            .join(" OR ");
        let conn = self.conn.lock();
        let mut stmt = conn
            .prepare(&format!(
            "SELECT pages_meta.page_id, pages_meta.title, pages_fts.title, pages_fts.body_tokens
             FROM pages_fts JOIN pages_meta ON pages_meta.page_id = pages_fts.page_id
             WHERE pages_fts MATCH ?1 {}
             ORDER BY bm25(pages_fts, 0.0, 2.0, 0.0, 1.0), pages_meta.page_id LIMIT 24",
             private_page_filter(include_private),
        ))
            .map_err(db_error)?;
        let rows = stmt
            .query_map([fts_query], |row| {
                Ok((
                    row.get::<_, String>(0)?,
                    row.get::<_, String>(1)?,
                    row.get::<_, String>(2)?,
                    row.get::<_, String>(3)?,
                ))
            })
            .map_err(db_error)?;
        let candidates = rows
            .collect::<rusqlite::Result<Vec<_>>>()
            .map_err(db_error)?;
        drop(stmt);
        drop(conn);
        let vault = self.vault.lock().as_ref().and_then(Weak::upgrade);
        let mut best: Option<InboxPageSuggestion> = None;
        for (page_id, title, title_tokens, body_tokens) in candidates {
            if !include_private && !still_public(vault.as_deref(), &page_id) {
                continue;
            }
            let in_title: HashSet<_> = title_tokens.split_whitespace().collect();
            let in_body: HashSet<_> = body_tokens.split_whitespace().collect();
            let mut matched = Vec::new();
            let mut weight = 0;
            for term in &terms {
                if in_title.contains(term.as_str()) {
                    weight += 2;
                } else if in_body.contains(term.as_str()) {
                    weight += 1;
                } else {
                    continue;
                }
                matched.push(term.as_str());
            }
            // Require a title/tag hit, two body hits, or one uncommon-looking body term.
            if weight < 2
                && !matched
                    .iter()
                    .any(|term| term.chars().count() >= 5 || term.chars().all(is_cjk))
            {
                continue;
            }
            let score = weight as f64 / (2 * terms.len()) as f64;
            if best.as_ref().is_none_or(|prev| score > prev.score) {
                matched.truncate(3);
                best = Some(InboxPageSuggestion {
                    page_id,
                    title,
                    score,
                    reason: format!("Matches {}", matched.join(", ")),
                });
            }
        }
        Ok(best)
    }

    // ------------------------------------------------------------------------
    // Event-Sourced FSRS Replay Engine
    // ------------------------------------------------------------------------

    /// Replays append-only `ReviewLog` events with 15-minute cross-device dedup
    /// using `fsrs-rs` default parameters and persists derived state into `fsrs_card_state`.
    pub fn replay_and_store_fsrs(
        &self,
        cards: &[FlashCard],
        all_logs: &[ReviewLog],
    ) -> SaltResult<Vec<FsrsCardState>> {
        let mut conn = self.conn.lock();
        let tx = conn.transaction().map_err(db_error)?;
        let states = Self::store_fsrs(&tx, cards, all_logs)?;
        tx.commit().map_err(db_error)?;
        Ok(states)
    }

    fn store_fsrs(
        conn: &Connection,
        cards: &[FlashCard],
        all_logs: &[ReviewLog],
    ) -> SaltResult<Vec<FsrsCardState>> {
        let mut logs_by_card: HashMap<&str, Vec<&ReviewLog>> = HashMap::new();
        for log in all_logs {
            logs_by_card
                .entry(log.card_id.as_str())
                .or_default()
                .push(log);
        }

        let mut states = Vec::with_capacity(cards.len());
        for card in cards {
            let card_logs = logs_by_card
                .get(card.card_id.as_str())
                .map(|v| v.as_slice())
                .unwrap_or(&[]);
            let state = compute_fsrs_state_for_card(card, card_logs)?;
            states.push(state);
        }

        for (card, st) in cards.iter().zip(states.iter()) {
            conn.execute(
                "INSERT INTO fsrs_card_state (
                    card_id, page_id, anchor_halo_id, front, back,
                    stability, difficulty, reps, lapses, state,
                    last_review_utc, due_at_utc, archived
                 ) VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7, ?8, ?9, ?10, ?11, ?12, ?13)
                 ON CONFLICT(card_id) DO UPDATE SET
                    front = excluded.front,
                    back = excluded.back,
                    anchor_halo_id = excluded.anchor_halo_id,
                    stability = excluded.stability,
                    difficulty = excluded.difficulty,
                    reps = excluded.reps,
                    lapses = excluded.lapses,
                    state = excluded.state,
                    last_review_utc = excluded.last_review_utc,
                    due_at_utc = excluded.due_at_utc,
                    archived = excluded.archived",
                params![
                    st.card_id,
                    st.page_id,
                    st.anchor_halo_id,
                    st.front,
                    st.back,
                    st.stability,
                    st.difficulty,
                    st.reps,
                    st.lapses,
                    st.state as i64,
                    st.last_review_utc,
                    st.due_at_utc,
                    if card.archived { 1 } else { 0 }
                ],
            )
            .map_err(|e| SaltError::Database(e.to_string()))?;
        }
        Ok(states)
    }

    /// Returns cards due at or before `as_of_utc_ms`, sorted by `due_at_utc ASC`.
    pub fn list_due_cards(&self, as_of_utc_ms: Option<i64>) -> SaltResult<Vec<FsrsCardState>> {
        let cutoff = as_of_utc_ms.unwrap_or_else(now_utc_ms);
        let conn = self.conn.lock();
        let mut stmt = conn
            .prepare(
                "SELECT card_id, page_id, anchor_halo_id, front, back,
                        stability, difficulty, reps, lapses, state, last_review_utc, due_at_utc
                 FROM fsrs_card_state
                 WHERE archived = 0 AND due_at_utc <= ?1
                 ORDER BY due_at_utc ASC",
            )
            .map_err(|e| SaltError::Database(e.to_string()))?;
        Self::collect_cards(stmt.query_map(params![cutoff], Self::map_card_row))
    }

    pub fn list_all_cards(&self) -> SaltResult<Vec<FsrsCardState>> {
        let conn = self.conn.lock();
        let mut stmt = conn
            .prepare(
                "SELECT card_id, page_id, anchor_halo_id, front, back,
                        stability, difficulty, reps, lapses, state, last_review_utc, due_at_utc
                 FROM fsrs_card_state
                 WHERE archived = 0
                 ORDER BY due_at_utc ASC",
            )
            .map_err(|e| SaltError::Database(e.to_string()))?;
        Self::collect_cards(stmt.query_map([], Self::map_card_row))
    }

    pub fn compute_learning_insights(
        &self,
        vault: &VaultStore,
        as_of_utc_ms: Option<i64>,
    ) -> SaltResult<LearningInsightsSummary> {
        let now = as_of_utc_ms.unwrap_or_else(now_utc_ms);
        let cards = self.list_all_cards()?;
        let pages: HashMap<_, _> = vault
            .list_pages()
            .into_iter()
            .map(|page| (page.meta.page_id.clone(), page.meta))
            .collect();
        let (_, logs) = vault.get_all_cards_and_logs();
        let mut logs_by_card: HashMap<_, Vec<_>> = HashMap::new();
        for log in logs.iter().filter(|log| log.reviewed_at_utc <= now) {
            logs_by_card
                .entry(log.card_id.as_str())
                .or_default()
                .push(log);
        }
        let week_ago = now.saturating_sub(7 * MS_PER_DAY as i64);
        let recent_reviews: usize = logs_by_card
            .into_values()
            .map(|logs| {
                effective_review_logs(&logs)
                    .iter()
                    .filter(|log| log.reviewed_at_utc >= week_ago)
                    .count()
            })
            .sum();
        let mut summary = LearningInsightsSummary {
            total_cards: cards.len() as u32,
            due_count: 0,
            leech_count: 0,
            critical_rescue_count: 0,
            reviewed_last_7d: recent_reviews as u32,
            avg_retrievability: 0.0,
            weakest_pages: Vec::new(),
            weakest_tags: Vec::new(),
            leech_cards: Vec::new(),
        };
        let mut page_stats = HashMap::new();
        let mut tag_stats = HashMap::new();
        let mut leeches = Vec::new();
        let mut reviewed_count = 0;
        for card in cards {
            let reviewed = card.last_review_utc.is_some();
            let retrievability = compute_retrievability(card.stability, card.last_review_utc, now);
            let critical = reviewed && (0.70..=0.90).contains(&retrievability);
            let leech = is_leech_card(card.reps, card.lapses, card.difficulty);
            let due = card.due_at_utc <= now;
            summary.due_count += u32::from(due);
            summary.leech_count += u32::from(leech);
            summary.critical_rescue_count += u32::from(critical);
            if reviewed {
                reviewed_count += 1;
                summary.avg_retrievability += retrievability;
            }
            if let Some(page) = pages.get(&card.page_id) {
                let page_stat = page_stats.entry(page.page_id.clone()).or_insert_with(|| {
                    TopicAccumulator::new(&page.page_id, &page.title, Some(&page.page_id))
                });
                page_stat.record(&card, retrievability, due, leech, critical);
                for tag in tag_keys(&page.tags) {
                    let tag_stat = tag_stats
                        .entry(tag.clone())
                        .or_insert_with(|| TopicAccumulator::new(&tag, &tag, None));
                    tag_stat.record(&card, retrievability, due, leech, critical);
                }
            }
            if leech {
                leeches.push((card, retrievability));
            }
        }
        summary.avg_retrievability /= f64::from(reviewed_count.max(1));
        summary.weakest_pages = weakest_topics(page_stats);
        summary.weakest_tags = weakest_topics(tag_stats);
        leeches.sort_by(|(a, ra), (b, rb)| {
            b.lapses
                .cmp(&a.lapses)
                .then_with(|| b.difficulty.total_cmp(&a.difficulty))
                .then_with(|| ra.total_cmp(rb))
                .then_with(|| a.card_id.cmp(&b.card_id))
        });
        let mut snapshots = HashMap::new();
        for (card, _) in leeches.into_iter().take(10) {
            let snap = snapshots
                .entry(card.page_id.clone())
                .or_insert_with(|| vault.get_page_snapshot(&card.page_id).ok());
            let sources = vault.get_card_material_sources(&card.page_id, &card.card_id);
            summary
                .leech_cards
                .push(review_card_view(card, snap.as_ref(), now, sources.first()));
        }
        Ok(summary)
    }

    /// Builds an anti-frustration time-boxed FSRS micro-review session (v0.2-alpha Section 3.1).
    pub fn build_micro_review_plan(
        &self,
        vault: &VaultStore,
        budget_seconds: u32,
        energy_level: u8,
        rescue_mode: bool,
        as_of_utc_ms: Option<i64>,
    ) -> SaltResult<MicroSessionPlan> {
        self.build_focused_micro_review_plan(
            vault,
            budget_seconds,
            energy_level,
            rescue_mode,
            None,
            None,
            as_of_utc_ms,
        )
    }

    pub fn build_focused_micro_review_plan(
        &self,
        vault: &VaultStore,
        budget_seconds: u32,
        energy_level: u8,
        rescue_mode: bool,
        focus_page_id: Option<&str>,
        focus_tag: Option<&str>,
        as_of_utc_ms: Option<i64>,
    ) -> SaltResult<MicroSessionPlan> {
        let scope = if let Some(page_id) = focus_page_id {
            ReviewScope::Page {
                page_id: page_id.to_owned(),
            }
        } else if let Some(tag) = focus_tag {
            ReviewScope::Tag {
                tag: tag.to_owned(),
            }
        } else {
            ReviewScope::Normal
        };
        let mut plan = self.build_review_plan_for_scope(
            vault,
            &scope,
            budget_seconds,
            energy_level,
            rescue_mode,
            as_of_utc_ms,
        )?;
        // Preserve combined page+tag filter if both were ever passed simultaneously.
        if let (Some(_), Some(tag)) = (focus_page_id, focus_tag) {
            let tag = tag.trim().trim_start_matches('#').to_lowercase();
            let matching_pages: HashSet<_> = vault
                .list_pages()
                .into_iter()
                .filter(|page| tag_keys(&page.meta.tags).contains(&tag))
                .map(|page| page.meta.page_id)
                .collect();
            plan.cards.retain(|card| matching_pages.contains(&card.page_id));
            plan.total_due_count = plan.cards.len() as u32;
        }
        Ok(plan)
    }

    pub fn build_review_plan_for_scope(
        &self,
        vault: &VaultStore,
        scope: &ReviewScope,
        budget_seconds: u32,
        energy_level: u8,
        rescue_mode: bool,
        as_of_utc_ms: Option<i64>,
    ) -> SaltResult<MicroSessionPlan> {
        let now = as_of_utc_ms.unwrap_or_else(now_utc_ms);
        let budget = if budget_seconds == 0 {
            300
        } else {
            budget_seconds.clamp(60, 1800)
        };
        let (_, all_logs) = vault.get_all_cards_and_logs();
        let avg_card_secs = estimate_avg_card_duration_secs(&all_logs);
        let target_count = (budget / avg_card_secs.max(1)).clamp(5, 30) as usize;

        let mut due = self.list_due_cards(Some(now))?;
        let mut preferred_refs_by_card: HashMap<String, Vec<String>> = HashMap::new();
        match scope {
            ReviewScope::Normal => {}
            ReviewScope::Page { page_id } => {
                due.retain(|card| card.page_id == *page_id);
            }
            ReviewScope::Tag { tag } => {
                let tag = tag.trim().trim_start_matches('#').to_lowercase();
                let matching_pages: HashSet<_> = vault
                    .list_pages()
                    .into_iter()
                    .filter(|page| tag_keys(&page.meta.tags).contains(&tag))
                    .map(|page| page.meta.page_id)
                    .collect();
                due.retain(|card| matching_pages.contains(&card.page_id));
            }
            ReviewScope::Material {
                material_id,
                source_hash,
                page_ranges,
            } => {
                preferred_refs_by_card = self.select_scoped_material_card_ids(
                    vault,
                    material_id,
                    source_hash,
                    page_ranges,
                )?;
                let mut seen = HashSet::new();
                due.retain(|card| {
                    preferred_refs_by_card.contains_key(&card.card_id)
                        && seen.insert(card.card_id.clone())
                });
            }
        }
        let total_due_count = due.len() as u32;
        if due.is_empty() {
            return Ok(MicroSessionPlan {
                session_id: format!("msess_{}", new_ulid()),
                budget_seconds: budget,
                estimated_seconds: 0,
                cards: Vec::new(),
                total_due_count: 0,
            });
        }

        let mut page_cache: HashMap<String, Option<PageSnapshot>> = HashMap::new();
        let mut views: Vec<ReviewCardView> = Vec::with_capacity(due.len());
        for card in due {
            let snap_opt = page_cache
                .entry(card.page_id.clone())
                .or_insert_with(|| vault.get_page_snapshot(&card.page_id).ok())
                .as_ref();
            let source_refs = vault.get_card_material_sources(&card.page_id, &card.card_id);
            let preferred = atlas::pick_preferred_source(
                &source_refs,
                preferred_refs_by_card.get(&card.card_id).map(Vec::as_slice),
            );
            views.push(review_card_view(card, snap_opt, now, preferred));
        }

        let mut critical_rescue: Vec<ReviewCardView> = Vec::new();
        let mut standard_due: Vec<ReviewCardView> = Vec::new();
        let mut deep_forgotten: Vec<ReviewCardView> = Vec::new();

        for v in views {
            if v.reps > 0 && v.retrievability >= 0.70 && v.retrievability <= 0.90 {
                critical_rescue.push(v);
            } else if v.reps > 0 && v.retrievability < 0.50 {
                deep_forgotten.push(v);
            } else {
                standard_due.push(v);
            }
        }

        critical_rescue.sort_by(|a, b| {
            a.retrievability
                .partial_cmp(&b.retrievability)
                .unwrap_or(std::cmp::Ordering::Equal)
                .then(a.due_at_utc.cmp(&b.due_at_utc))
        });
        standard_due.sort_by(|a, b| a.due_at_utc.cmp(&b.due_at_utc));
        deep_forgotten.sort_by(|a, b| {
            b.retrievability
                .partial_cmp(&a.retrievability)
                .unwrap_or(std::cmp::Ordering::Equal)
                .then(a.due_at_utc.cmp(&b.due_at_utc))
        });

        let prioritize_rescue = rescue_mode || energy_level <= 2;
        let max_deep = (target_count as f64 * 0.20).floor() as usize;
        let mut selected: Vec<ReviewCardView> = Vec::with_capacity(target_count);

        if prioritize_rescue {
            for item in critical_rescue.into_iter() {
                if selected.len() >= target_count {
                    break;
                }
                selected.push(item);
            }
            for item in standard_due.into_iter() {
                if selected.len() >= target_count {
                    break;
                }
                selected.push(item);
            }
        } else {
            let mut merged = critical_rescue;
            merged.extend(standard_due);
            merged.sort_by(|a, b| a.due_at_utc.cmp(&b.due_at_utc));
            for item in merged.into_iter() {
                if selected.len() >= target_count {
                    break;
                }
                selected.push(item);
            }
        }

        let mut deep_used = 0usize;
        let mut remaining_deep = Vec::new();
        for item in deep_forgotten {
            if selected.len() < target_count && deep_used < max_deep {
                selected.push(item);
                deep_used += 1;
            } else {
                remaining_deep.push(item);
            }
        }

        // If non-deep cards were fewer than minimum viable session (5), top up from remaining_deep
        let min_viable = 5.min(total_due_count as usize);
        for item in remaining_deep {
            if selected.len() >= min_viable {
                break;
            }
            selected.push(item);
        }

        let estimated_seconds = (selected.len() as u32) * avg_card_secs;
        Ok(MicroSessionPlan {
            session_id: format!("msess_{}", new_ulid()),
            budget_seconds: budget,
            estimated_seconds,
            cards: selected,
            total_due_count,
        })
    }

    fn map_card_row(row: &rusqlite::Row<'_>) -> rusqlite::Result<FsrsCardState> {
        Ok(FsrsCardState {
            card_id: row.get(0)?,
            page_id: row.get(1)?,
            anchor_halo_id: row.get(2)?,
            front: row.get(3)?,
            back: row.get(4)?,
            stability: row.get(5)?,
            difficulty: row.get(6)?,
            reps: row.get(7)?,
            lapses: row.get(8)?,
            state: row.get::<_, i64>(9)? as u8,
            last_review_utc: row.get(10)?,
            due_at_utc: row.get(11)?,
        })
    }

    fn collect_cards(
        res: rusqlite::Result<
            rusqlite::MappedRows<'_, fn(&rusqlite::Row<'_>) -> rusqlite::Result<FsrsCardState>>,
        >,
    ) -> SaltResult<Vec<FsrsCardState>> {
        let rows = res.map_err(|e| SaltError::Database(e.to_string()))?;
        let mut out = Vec::new();
        for r in rows {
            if let Ok(item) = r {
                out.push(item);
            }
        }
        Ok(out)
    }
}

pub fn is_leech_card(reps: u32, lapses: u32, difficulty: f64) -> bool {
    lapses >= 2 || (reps >= 3 && difficulty >= 7.8)
}

struct TopicAccumulator {
    stat: TopicMasteryStat,
    reviewed: u32,
}

impl TopicAccumulator {
    fn new(key: &str, label: &str, page_id: Option<&str>) -> Self {
        Self {
            stat: TopicMasteryStat {
                key: key.into(),
                label: label.into(),
                is_tag: page_id.is_none(),
                page_id: page_id.map(str::to_owned),
                card_count: 0,
                due_count: 0,
                leech_count: 0,
                critical_count: 0,
                avg_retrievability: 0.0,
                avg_difficulty: 0.0,
            },
            reviewed: 0,
        }
    }

    fn record(
        &mut self,
        card: &FsrsCardState,
        retrievability: f64,
        due: bool,
        leech: bool,
        critical: bool,
    ) {
        self.stat.card_count += 1;
        self.stat.due_count += u32::from(due);
        self.stat.leech_count += u32::from(leech);
        self.stat.critical_count += u32::from(critical);
        if card.last_review_utc.is_some() {
            self.stat.avg_retrievability += retrievability;
            self.stat.avg_difficulty += card.difficulty;
            self.reviewed += 1;
        }
    }
}

fn weakest_topics(stats: HashMap<String, TopicAccumulator>) -> Vec<TopicMasteryStat> {
    let mut topics: Vec<_> = stats
        .into_values()
        .map(|mut topic| {
            let denominator = f64::from(topic.reviewed.max(1));
            topic.stat.avg_retrievability /= denominator;
            topic.stat.avg_difficulty /= denominator;
            topic.stat
        })
        .collect();
    topics.sort_by(|a, b| {
        b.leech_count
            .cmp(&a.leech_count)
            .then_with(|| b.critical_count.cmp(&a.critical_count))
            .then_with(|| a.avg_retrievability.total_cmp(&b.avg_retrievability))
            .then_with(|| b.due_count.cmp(&a.due_count))
            .then_with(|| a.key.cmp(&b.key))
    });
    topics
}

pub(crate) fn review_card_view_pub(
    card: FsrsCardState,
    snap_opt: Option<&PageSnapshot>,
    now: i64,
    material_source: Option<&CardMaterialSourceSummary>,
) -> ReviewCardView {
    review_card_view(card, snap_opt, now, material_source)
}

fn review_card_view(
    card: FsrsCardState,
    snap_opt: Option<&PageSnapshot>,
    now: i64,
    material_source: Option<&CardMaterialSourceSummary>,
) -> ReviewCardView {
    let source_page_title = snap_opt
        .map(|s| s.meta.title.clone())
        .unwrap_or_else(|| "SaltNote".into());

    let halo_opt = snap_opt.and_then(|snap| {
        card.anchor_halo_id
            .as_deref()
            .and_then(|hid| snap.halos.iter().find(|h| h.halo_id == hid))
    });

    let slice_asset_path = halo_opt.and_then(|h| {
        h.slice_asset_rel_path
            .clone()
            .filter(|p| !p.is_empty())
            .or_else(|| {
                h.slice_cache_path
                    .clone()
                    .filter(|p| !p.is_empty() && Path::new(p).exists())
            })
    });

    let context_excerpt = snap_opt.and_then(|snap| {
        if let Some(halo) = halo_opt {
            if !halo.context_excerpt.trim().is_empty() {
                return Some(halo.context_excerpt.clone());
            }
            let target_body = halo
                .doc_id
                .as_deref()
                .and_then(|did| snap.documents.iter().find(|d| d.doc_id == did))
                .map(|d| d.body_markdown.as_str())
                .unwrap_or(&snap.body_markdown);
            let ctx =
                extract_markdown_context(target_body, halo.anchor_text_offset.map(|o| o as usize));
            if ctx.trim().is_empty() {
                None
            } else {
                Some(ctx)
            }
        } else {
            let trimmed = snap.body_markdown.trim();
            if trimmed.is_empty() {
                None
            } else {
                Some(trimmed.chars().take(240).collect())
            }
        }
    });

    let retrievability = compute_retrievability(card.stability, card.last_review_utc, now);
    ReviewCardView {
        card_id: card.card_id,
        page_id: card.page_id,
        anchor_halo_id: card.anchor_halo_id,
        front: card.front,
        back: card.back,
        stability: card.stability,
        difficulty: card.difficulty,
        reps: card.reps,
        lapses: card.lapses,
        state: card.state,
        last_review_utc: card.last_review_utc,
        due_at_utc: card.due_at_utc,
        retrievability,
        source_page_title,
        slice_asset_path,
        context_excerpt: material_source
            .map(|source| source.excerpt.clone())
            .or(context_excerpt),
        material_id: material_source.map(|source| source.material_id.clone()),
        material_source_ref_id: material_source.map(|source| source.ref_id.clone()),
        material_page_index: material_source.map(|source| source.page_index),
    }
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct ChunkRecord {
    pub doc_id: String,
    pub doc_title: String,
    pub heading: String,
    pub body_raw: String,
    /// Unicode character offset into the source document.
    pub char_offset: usize,
    pub content_hash: String,
}

pub fn split_markdown_into_chunks(
    doc_id: &str,
    doc_title: &str,
    markdown: &str,
) -> Vec<ChunkRecord> {
    let chars: Vec<_> = markdown.chars().collect();
    let mut chunks = Vec::new();
    let mut heading = doc_title.trim();
    let mut offset = 0;
    let mut section_start = 0;
    let mut heading_line_start = None;
    let mut fence = None;
    for line in markdown.split_inclusive('\n') {
        let trimmed = line.trim();
        if let Some((marker, len)) = markdown_fence(trimmed) {
            match fence {
                None => fence = Some((marker, len)),
                Some((opening, opening_len))
                    if marker == opening
                        && len >= opening_len
                        && trimmed[marker.len_utf8() * len..].trim().is_empty() =>
                {
                    fence = None;
                }
                _ => {}
            }
        } else if fence.is_none() {
            if let Some((prefix, label)) = trimmed.split_once(char::is_whitespace) {
                if matches!(prefix, "#" | "##" | "###") && !label.trim().is_empty() {
                    let start = if chars[section_start..offset]
                        .iter()
                        .all(|c| c.is_whitespace())
                    {
                        heading_line_start.unwrap_or(section_start)
                    } else {
                        section_start
                    };
                    push_section_chunks(
                        &mut chunks,
                        &chars,
                        start..offset,
                        doc_id,
                        doc_title,
                        heading,
                    );
                    let label = label.trim();
                    let without_suffix = label.trim_end_matches('#');
                    heading = if without_suffix.ends_with(char::is_whitespace) {
                        without_suffix.trim_end()
                    } else {
                        label
                    };
                    heading_line_start = Some(offset);
                    section_start = offset + line.chars().count();
                }
            }
        }
        offset += line.chars().count();
    }
    if chars[section_start..].iter().all(|c| c.is_whitespace()) {
        section_start = heading_line_start.unwrap_or(section_start);
    }
    push_section_chunks(
        &mut chunks,
        &chars,
        section_start..chars.len(),
        doc_id,
        doc_title,
        heading,
    );
    chunks
}

fn markdown_fence(line: &str) -> Option<(char, usize)> {
    let marker = line.chars().next()?;
    if !matches!(marker, '`' | '~') {
        return None;
    }
    let len = line.chars().take_while(|&ch| ch == marker).count();
    (len >= 3).then_some((marker, len))
}

fn push_section_chunks(
    chunks: &mut Vec<ChunkRecord>,
    chars: &[char],
    range: std::ops::Range<usize>,
    doc_id: &str,
    doc_title: &str,
    heading: &str,
) {
    const CHUNK_SIZE: usize = 350;
    const OVERLAP: usize = 50;
    let (mut start, mut end) = (range.start, range.end);
    while end > start && chars[end - 1].is_whitespace() {
        end -= 1;
    }
    while start < end {
        while start < end && chars[start].is_whitespace() {
            start += 1;
        }
        if start == end {
            break;
        }
        let hard_end = (start + CHUNK_SIZE).min(end);
        let split_start = hard_end.saturating_sub(OVERLAP).max(start);
        let chunk_end = if hard_end == end {
            end
        } else {
            (split_start..hard_end)
                .rfind(|&i| chars[i] == '\n')
                .or_else(|| (split_start..hard_end).rfind(|&i| chars[i].is_whitespace()))
                .unwrap_or(hard_end)
        };
        let raw: String = chars[start..chunk_end].iter().collect();
        let body_raw = raw.trim_end().to_string();
        chunks.push(ChunkRecord {
            doc_id: doc_id.into(),
            doc_title: doc_title.into(),
            heading: heading.into(),
            content_hash: sha256_hex(format!("{heading}\0{body_raw}").as_bytes()),
            char_offset: start,
            body_raw,
        });
        if chunk_end == end {
            break;
        }
        let overlap_start = chunk_end - OVERLAP;
        start = (overlap_start..(overlap_start + 15).min(chunk_end))
            .find(|&i| chars[i].is_whitespace())
            .map_or(overlap_start, |i| i + 1);
    }
}

fn snapshot_index_content(snap: &PageSnapshot) -> (String, Vec<ChunkRecord>) {
    let (mut body, chunks) = if snap.documents.is_empty() {
        (
            snap.body_markdown.clone(),
            split_markdown_into_chunks(MAIN_DOC_ID, &snap.meta.title, &snap.body_markdown),
        )
    } else {
        let chunks = snap
            .documents
            .iter()
            .filter(|doc| !doc.deleted)
            .flat_map(|doc| split_markdown_into_chunks(&doc.doc_id, &doc.title, &doc.body_markdown))
            .collect();
        (combine_documents_for_search(&snap.documents), chunks)
    };
    for material in snap.materials.iter().filter(|material| !material.deleted) {
        for value in [
            &material.title,
            &material.file_name,
            &material.file_ext,
            &material.note,
        ] {
            if !value.trim().is_empty() {
                if !body.is_empty() {
                    body.push('\n');
                }
                body.push_str(value);
            }
        }
    }
    (body, chunks)
}

fn remove_indexed_page(conn: &Connection, page_id: &str) -> SaltResult<()> {
    for sql in [
        "DELETE FROM pages_meta WHERE page_id = ?1",
        "DELETE FROM pages_fts WHERE page_id = ?1",
        "DELETE FROM fsrs_card_state WHERE page_id = ?1",
        "DELETE FROM page_chunks WHERE page_id = ?1",
        "DELETE FROM chunks_fts WHERE page_id = ?1",
    ] {
        conn.execute(sql, [page_id]).map_err(db_error)?;
    }
    material_links::remove_page(conn, page_id)?;
    prune_embeddings(conn)
}

fn replace_search_index(
    conn: &Connection,
    meta: &PageMeta,
    body: &str,
    chunks: &[ChunkRecord],
) -> SaltResult<()> {
    for sql in [
        "DELETE FROM pages_fts WHERE page_id = ?1",
        "DELETE FROM chunks_fts WHERE page_id = ?1",
        "DELETE FROM page_chunks WHERE page_id = ?1",
    ] {
        conn.execute(sql, [&meta.page_id]).map_err(db_error)?;
    }
    write_page_index(conn, meta, body, chunks)?;
    prune_embeddings(conn)
}

fn write_page_index(
    conn: &Connection,
    meta: &PageMeta,
    body: &str,
    chunks: &[ChunkRecord],
) -> SaltResult<()> {
    let tokenized_title =
        tokenize_cjk_and_latin(&format!("{} {}", meta.title, meta.tags.join(" ")));
    conn.execute(
        "INSERT INTO pages_meta (page_id, title, is_private, updated_at_utc, tags_json)
         VALUES (?1, ?2, ?3, ?4, ?5)
         ON CONFLICT(page_id) DO UPDATE SET title = excluded.title, is_private = excluded.is_private,
             updated_at_utc = excluded.updated_at_utc, tags_json = excluded.tags_json",
        params![meta.page_id, meta.title, meta.is_private, meta.updated_at_utc, encode_page_tags(&meta.tags)?],
    ).map_err(db_error)?;
    conn.execute(
        "INSERT INTO pages_fts (page_id, title, body_raw, body_tokens) VALUES (?1, ?2, ?3, ?4)",
        params![
            meta.page_id,
            tokenized_title,
            body,
            tokenize_cjk_and_latin(body)
        ],
    )
    .map_err(db_error)?;
    let mut store = conn.prepare_cached(
        "INSERT INTO page_chunks (chunk_id, page_id, doc_id, heading, body_raw, char_offset, content_hash, updated_at_utc)
         VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7, ?8)"
    ).map_err(db_error)?;
    let mut index = conn.prepare_cached(
        "INSERT INTO chunks_fts (chunk_id, page_id, heading_tokens, body_tokens) VALUES (?1, ?2, ?3, ?4)"
    ).map_err(db_error)?;
    for chunk in chunks {
        let key = format!("{}\0{}\0{}", meta.page_id, chunk.doc_id, chunk.char_offset);
        let chunk_id = sha256_hex(key.as_bytes());
        let labels = [&meta.title, &chunk.doc_title, &chunk.heading];
        let mut seen_labels = HashSet::new();
        let labels = labels
            .into_iter()
            .map(String::as_str)
            .filter(|label| seen_labels.insert(*label))
            .collect::<Vec<_>>()
            .join(" ");
        let heading_tokens = tokenize_cjk_and_latin(&labels);
        store
            .execute(params![
                chunk_id,
                meta.page_id,
                chunk.doc_id,
                chunk.heading,
                chunk.body_raw,
                chunk.char_offset as i64,
                chunk.content_hash,
                meta.updated_at_utc
            ])
            .map_err(db_error)?;
        index
            .execute(params![
                chunk_id,
                meta.page_id,
                heading_tokens,
                tokenize_cjk_and_latin(&chunk.body_raw)
            ])
            .map_err(db_error)?;
    }
    Ok(())
}

fn prune_embeddings(conn: &Connection) -> SaltResult<()> {
    conn.execute(
        "DELETE FROM chunk_embeddings WHERE NOT EXISTS (
            SELECT 1 FROM page_chunks c WHERE c.chunk_id = chunk_embeddings.chunk_id
              AND c.content_hash = chunk_embeddings.content_hash
        )",
        [],
    )
    .map_err(db_error)?;
    Ok(())
}

fn db_error(error: rusqlite::Error) -> SaltError {
    SaltError::Database(error.to_string())
}

fn sql_limit(limit: usize) -> i64 {
    i64::try_from(limit).unwrap_or(i64::MAX)
}

fn private_page_filter(allow_private: bool) -> &'static str {
    if allow_private {
        ""
    } else {
        "AND pages_meta.is_private = 0"
    }
}

// The derived index can lag an edit that just marked a page private.
fn still_public(vault: Option<&VaultStore>, page_id: &str) -> bool {
    vault.is_none_or(|vault| {
        vault
            .get_page_meta(page_id)
            .is_ok_and(|meta| !meta.is_private && !meta.is_deleted)
    })
}

fn map_grounding_chunk(row: &rusqlite::Row<'_>) -> rusqlite::Result<GroundingChunk> {
    Ok(GroundingChunk {
        chunk_id: row.get(0)?,
        page_id: row.get(1)?,
        doc_id: row.get(2)?,
        title: row.get(3)?,
        heading: row.get(4)?,
        excerpt: row.get(5)?,
        is_private: row.get(6)?,
        score: 0.0,
    })
}

fn grounding_fts(
    conn: &Connection,
    query: &str,
    exclude_page_id: Option<&str>,
    allow_private: bool,
    limit: usize,
) -> SaltResult<Vec<GroundingChunk>> {
    let mut stmt = conn.prepare(&format!(
        "SELECT c.chunk_id, c.page_id, c.doc_id, pages_meta.title, c.heading, c.body_raw, pages_meta.is_private
         FROM chunks_fts JOIN page_chunks c ON c.chunk_id = chunks_fts.chunk_id
         JOIN pages_meta ON pages_meta.page_id = c.page_id
         WHERE chunks_fts MATCH ?1 AND (?2 IS NULL OR c.page_id <> ?2) {}
         ORDER BY bm25(chunks_fts, 0.0, 0.0, 2.0, 1.0), c.chunk_id LIMIT ?3",
        private_page_filter(allow_private),
    )).map_err(db_error)?;
    let rows = stmt
        .query_map(
            params![query, exclude_page_id, sql_limit(limit)],
            map_grounding_chunk,
        )
        .map_err(db_error)?;
    rows.collect::<rusqlite::Result<_>>().map_err(db_error)
}

fn grounding_vectors(
    conn: &Connection,
    model_id: &str,
    query: &[f32],
    exclude_page_id: Option<&str>,
    allow_private: bool,
) -> SaltResult<Vec<GroundingChunk>> {
    let mut stmt = conn
        .prepare(&format!(
            "SELECT c.chunk_id, c.page_id, c.doc_id, pages_meta.title, c.heading, c.body_raw,
                pages_meta.is_private, e.vector_blob
         FROM chunk_embeddings e JOIN page_chunks c ON c.chunk_id = e.chunk_id
         JOIN pages_meta ON pages_meta.page_id = c.page_id
         WHERE e.model_id = ?1 AND e.dims = ?2 AND e.content_hash = c.content_hash
           AND (?3 IS NULL OR c.page_id <> ?3) {}",
            private_page_filter(allow_private),
        ))
        .map_err(db_error)?;
    let rows = stmt
        .query_map(
            params![model_id, query.len() as i64, exclude_page_id],
            |row| {
                let mut chunk = map_grounding_chunk(row)?;
                let blob: Vec<u8> = row.get(7)?;
                chunk.score = decode_embedding(&blob)
                    .map_or(0.0, |vector| cosine_similarity(query, &vector) as f64);
                Ok(chunk)
            },
        )
        .map_err(db_error)?;
    let mut matches = Vec::new();
    for row in rows {
        let chunk = row.map_err(db_error)?;
        if chunk.score > 0.0 {
            matches.push(chunk);
        }
    }
    matches.sort_by(|a, b| {
        b.score
            .total_cmp(&a.score)
            .then_with(|| a.chunk_id.cmp(&b.chunk_id))
    });
    Ok(matches)
}

fn add_grounding_ranks(
    ranked: &mut HashMap<String, GroundingChunk>,
    chunks: impl IntoIterator<Item = GroundingChunk>,
) {
    for (index, mut chunk) in chunks.into_iter().enumerate() {
        let rank_score = 1.0 / (61.0 + index as f64);
        chunk.score = rank_score;
        ranked
            .entry(chunk.chunk_id.clone())
            .and_modify(|scored| scored.score += rank_score)
            .or_insert(chunk);
    }
}

pub fn cosine_similarity(a: &[f32], b: &[f32]) -> f32 {
    if a.len() != b.len() {
        return 0.0;
    }
    let (mut dot, mut norm_a, mut norm_b) = (0.0, 0.0, 0.0);
    for (&x, &y) in a.iter().zip(b) {
        let (x, y) = (f64::from(x), f64::from(y));
        dot += x * y;
        norm_a += x * x;
        norm_b += y * y;
    }
    let denominator = (norm_a * norm_b).sqrt();
    if denominator.is_finite() && denominator > 0.0 {
        (dot / denominator).clamp(-1.0, 1.0) as f32
    } else {
        0.0
    }
}

fn encode_embedding(vector: &[f32]) -> Vec<u8> {
    vector
        .iter()
        .flat_map(|value| value.to_le_bytes())
        .collect()
}

fn decode_embedding(blob: &[u8]) -> Option<Vec<f32>> {
    let words = blob.chunks_exact(4);
    if !words.remainder().is_empty() {
        return None;
    }
    Some(
        words
            .map(|word| f32::from_le_bytes(word.try_into().expect("four bytes")))
            .collect(),
    )
}

fn tag_keys(tags: &[String]) -> HashSet<String> {
    tags.iter()
        .map(|tag| tag.trim().trim_start_matches('#').to_lowercase())
        .filter(|tag| !tag.is_empty())
        .collect()
}

fn learning_query_terms(raw: &str) -> Vec<String> {
    let tokenized = tokenize_cjk_and_latin(raw).to_lowercase();
    let mut seen = HashSet::new();
    let has_bigram = tokenized
        .split_whitespace()
        .any(|term| term.chars().count() > 1 && term.chars().all(is_cjk));
    tokenized
        .split_whitespace()
        .filter(|term| {
            !matches!(
                *term,
                "the"
                    | "and"
                    | "for"
                    | "from"
                    | "are"
                    | "was"
                    | "that"
                    | "this"
                    | "with"
                    | "what"
                    | "how"
                    | "why"
                    | "should"
                    | "would"
                    | "about"
                    | "into"
                    | "have"
                    | "not"
                    | "private"
                    | "there"
                    | "when"
                    | "where"
            ) && (term.chars().count() >= 2 || (!has_bigram && term.chars().all(is_cjk)))
                && !matches!(
                    *term,
                    "a" | "an"
                        | "as"
                        | "at"
                        | "by"
                        | "in"
                        | "is"
                        | "it"
                        | "of"
                        | "on"
                        | "or"
                        | "to"
                )
                && seen.insert(*term)
        })
        .take(16)
        .map(str::to_owned)
        .collect()
}

/// Pure deterministic FSRS event-sourcing reducer with 15-minute cross-device dedup.
pub fn compute_fsrs_state_for_card(
    card: &FlashCard,
    raw_logs: &[&ReviewLog],
) -> SaltResult<FsrsCardState> {
    let fsrs = FSRS::new(&DEFAULT_PARAMETERS)
        .map_err(|e| SaltError::Database(format!("FSRS init failed: {e}")))?;

    let effective_logs = effective_review_logs(raw_logs);

    let mut memory: Option<MemoryState> = None;
    let mut last_review_utc: Option<i64> = None;
    let mut due_at_utc: i64 = card.created_at_utc;
    let mut reps: u32 = 0;
    let mut lapses: u32 = 0;
    let mut card_state: u8 = 0; // 0=New, 1=Learning, 2=Review, 3=Relearning

    for log in effective_logs {
        let days_elapsed = match last_review_utc {
            Some(prev_ts) => ((log.reviewed_at_utc - prev_ts).max(0) as f64 / MS_PER_DAY)
                .round()
                .max(0.0) as u32,
            None => 0,
        };

        let next = fsrs
            .next_states(memory, DESIRED_RETENTION, days_elapsed)
            .map_err(|e| SaltError::Database(format!("FSRS step failed: {e}")))?;

        let chosen = match log.rating {
            ReviewRating::Again => {
                if reps > 0 {
                    lapses += 1;
                    card_state = 3;
                } else {
                    card_state = 1;
                }
                next.again
            }
            ReviewRating::Hard => {
                card_state = 2;
                next.hard
            }
            ReviewRating::Good => {
                card_state = 2;
                next.good
            }
            ReviewRating::Easy => {
                card_state = 2;
                next.easy
            }
        };

        reps += 1;
        memory = Some(chosen.memory);
        last_review_utc = Some(log.reviewed_at_utc);
        // For Again, schedule 10 minutes later; otherwise use FSRS interval in days
        let interval_ms = if log.rating == ReviewRating::Again {
            10 * 60 * 1000
        } else {
            ((chosen.interval as f64).max(1.0) * MS_PER_DAY).round() as i64
        };
        due_at_utc = log.reviewed_at_utc + interval_ms;
    }

    let (stability, difficulty) = match memory {
        Some(m) => (m.stability as f64, m.difficulty as f64),
        None => (0.0, 0.0),
    };

    Ok(FsrsCardState {
        card_id: card.card_id.clone(),
        page_id: card.page_id.clone(),
        anchor_halo_id: card.anchor_halo_id.clone(),
        front: card.front.clone(),
        back: card.back.clone(),
        stability,
        difficulty,
        reps,
        lapses,
        state: card_state,
        last_review_utc,
        due_at_utc,
    })
}

fn effective_review_logs<'a>(raw_logs: &[&'a ReviewLog]) -> Vec<&'a ReviewLog> {
    // 1. Sort chronologically with deterministic tie-breaking by `log_id`
    let mut sorted: Vec<&ReviewLog> = raw_logs.to_vec();
    sorted.sort_by(|a, b| {
        a.reviewed_at_utc
            .cmp(&b.reviewed_at_utc)
            .then(a.log_id.cmp(&b.log_id))
    });

    // 2. Deduplicate exact log_ids, review operation_ids, AND merge cross-device reviews within 15 minutes
    let mut effective_logs: Vec<&ReviewLog> = Vec::with_capacity(sorted.len());
    let mut seen = HashSet::new();
    let mut seen_ops = HashSet::new();
    for log in sorted {
        if !seen.insert(log.log_id.as_str()) {
            continue;
        }
        if let Some(op_id) = log.operation_id.as_deref().filter(|s| !s.is_empty()) {
            if !seen_ops.insert(op_id) {
                continue;
            }
        }
        if let Some(prev) = effective_logs.last() {
            if log.device_id != prev.device_id
                && log.reviewed_at_utc.saturating_sub(prev.reviewed_at_utc)
                    <= CROSS_DEVICE_DEDUP_WINDOW_MS
            {
                // Concurrent cross-device check-in within 15 minutes -> collapse into single effective review
                continue;
            }
        }
        effective_logs.push(log);
    }

    effective_logs
}

/// Computes FSRS memory retrievability $R(t, S) = (1 + (19/81) * (t/S))^{-0.5}$.
pub fn compute_retrievability(
    stability: f64,
    last_review_utc: Option<i64>,
    now_utc_ms: i64,
) -> f64 {
    let Some(last) = last_review_utc else {
        return 0.0;
    };
    if stability <= 0.0 {
        return 0.0;
    }
    let elapsed_days = ((now_utc_ms - last).max(0) as f64) / MS_PER_DAY;
    (1.0 + (19.0 / 81.0) * (elapsed_days / stability)).powf(-0.5)
}

/// Estimates recent per-card review time in seconds (cold-start default = 18s).
pub fn estimate_avg_card_duration_secs(logs: &[ReviewLog]) -> u32 {
    let mut recent: Vec<&ReviewLog> = logs.iter().filter(|l| l.duration_ms > 0).collect();
    if recent.is_empty() {
        return 18;
    }
    recent.sort_by(|a, b| b.reviewed_at_utc.cmp(&a.reviewed_at_utc));
    recent.truncate(50);
    let total_ms: u64 = recent
        .iter()
        .map(|l| (l.duration_ms as u64).clamp(2_000, 120_000))
        .sum();
    let avg_secs = ((total_ms as f64 / recent.len() as f64) / 1000.0).round() as u32;
    avg_secs.clamp(5, 90)
}

// ============================================================================
// Lightweight CJK + Latin FTS5 Tokenizer & Highlight Builder
// ============================================================================

fn is_cjk(c: char) -> bool {
    matches!(
        c as u32,
        0x4E00..=0x9FFF | 0x3400..=0x4DBF | 0x3040..=0x30FF | 0xAC00..=0xD7AF
    )
}

/// Produces whitespace-delimited tokens combining Latin/numeric words and CJK unigrams + bigrams
/// so SQLite FTS5 `unicode61` delivers fast, accurate CJK & English search without bloating APK size.
pub fn tokenize_cjk_and_latin(text: &str) -> String {
    let mut tokens: Vec<String> = Vec::new();
    let mut latin_buf = String::new();
    let mut cjk_run: Vec<char> = Vec::new();

    let flush_latin = |buf: &mut String, out: &mut Vec<String>| {
        if !buf.is_empty() {
            out.push(std::mem::take(buf).to_ascii_lowercase());
        }
    };
    let flush_cjk = |run: &mut Vec<char>, out: &mut Vec<String>| {
        if run.is_empty() {
            return;
        }
        for &c in run.iter() {
            out.push(c.to_string());
        }
        for w in run.windows(2) {
            let mut s = String::with_capacity(8);
            s.push(w[0]);
            s.push(w[1]);
            out.push(s);
        }
        run.clear();
    };

    for ch in text.chars() {
        if is_cjk(ch) {
            flush_latin(&mut latin_buf, &mut tokens);
            cjk_run.push(ch);
        } else if ch.is_alphanumeric() || ch == '_' {
            flush_cjk(&mut cjk_run, &mut tokens);
            latin_buf.push(ch);
        } else {
            flush_latin(&mut latin_buf, &mut tokens);
            flush_cjk(&mut cjk_run, &mut tokens);
        }
    }
    flush_latin(&mut latin_buf, &mut tokens);
    flush_cjk(&mut cjk_run, &mut tokens);
    tokens.join(" ")
}

fn build_fts5_match_query(raw_query: &str) -> String {
    let tokenized = tokenize_cjk_and_latin(raw_query);
    let terms: Vec<String> = tokenized
        .split_whitespace()
        .filter(|t| !t.is_empty())
        .map(fts_term)
        .collect();
    if terms.is_empty() {
        return String::new();
    }
    terms.join(" AND ")
}

fn fts_term(term: &str) -> String {
    let clean = term.replace('"', "");
    if clean.chars().all(|c| c.is_ascii_alphanumeric() || c == '_') {
        format!("\"{clean}\"*")
    } else {
        format!("\"{clean}\"")
    }
}

fn build_highlighted_snippet(body: &str, query: &str) -> String {
    let q = query.trim();
    if q.is_empty() {
        return body.chars().take(120).collect();
    }
    let lower_body = body.to_lowercase();
    let lower_q = q.to_lowercase();
    if let Some(byte_idx) = lower_body.find(&lower_q) {
        let chars: Vec<char> = body.chars().collect();
        let prefix_chars = lower_body[..byte_idx].chars().count().min(chars.len());
        let start = prefix_chars.saturating_sub(36);
        let end = (prefix_chars + q.chars().count() + 64).min(chars.len());
        let raw_slice: String = chars[start..end].iter().collect();
        let cleaned = raw_slice.replace('\n', " ");
        return format!("…{cleaned}…");
    }
    body.replace('\n', " ").chars().take(120).collect()
}

#[cfg(test)]
mod tests {
    use super::*;
    use salt_types::{new_ulid, PageMode};

    #[test]
    fn migrates_legacy_index_and_chunks_keep_markdown_offsets() {
        let base = std::env::temp_dir().join(format!("saltnote_intel_migration_{}", new_ulid()));
        std::fs::create_dir_all(&base).unwrap();
        let database = base.join("legacy.sqlite");
        let conn = Connection::open(&database).unwrap();
        conn.execute_batch(
            "CREATE TABLE pages_meta (page_id TEXT PRIMARY KEY, title TEXT NOT NULL,
             is_private INTEGER NOT NULL DEFAULT 0, updated_at_utc INTEGER NOT NULL);
             INSERT INTO pages_meta VALUES ('legacy', 'Legacy', 1, 1);",
        )
        .unwrap();
        drop(conn);
        let engine = IntelEngine::open(&database).unwrap();
        let tags: String = engine
            .conn
            .lock()
            .query_row(
                "SELECT tags_json FROM pages_meta WHERE page_id = 'legacy'",
                [],
                |row| row.get(0),
            )
            .unwrap();
        assert_eq!(tags, "[]");
        drop(engine);

        let markdown = format!(
            "# 连续性\n\n{}\n\n## Proof\n\nSecond section\n",
            "极限".repeat(240)
        );
        let chunks = split_markdown_into_chunks("main", "Math", &markdown);
        assert_eq!(chunks.len(), 3);
        assert_eq!(chunks[0].heading, "连续性");
        assert_eq!(chunks[0].char_offset, "# 连续性\n\n".chars().count());
        assert_eq!(chunks[1].char_offset - chunks[0].char_offset, 300);
        assert_eq!(chunks[0].body_raw.chars().count(), 350);
        assert_eq!(chunks[2].heading, "Proof");
        assert_eq!(chunks[2].body_raw, "Second section");
        assert_eq!(
            chunks,
            split_markdown_into_chunks("main", "Math", &markdown)
        );
        std::fs::remove_dir_all(base).unwrap();
    }

    #[test]
    fn grounding_filters_private_in_strict_fallback_and_vector_rankings() {
        let engine = IntelEngine::open(":memory:").unwrap();
        let page = |id: &str, private: bool| PageMeta {
            page_id: id.into(),
            title: format!("Page {id}"),
            mode: PageMode::Study,
            is_private: private,
            tags: vec![],
            created_at_utc: 1,
            updated_at_utc: 1,
            is_deleted: false,
        };
        let source = page("public", false);
        engine
            .index_page(
                &source,
                "## 极限\n\n连续性 eigenvalue spectral decomposition",
            )
            .unwrap();
        engine
            .index_page(
                &page("secret", true),
                "## 极限\n\n连续性 eigenvalue spectral forbidden-text",
            )
            .unwrap();
        engine
            .index_page(&page("second", false), "eigenvalue algebra vector")
            .unwrap();
        engine
            .index_page(&page("semantic", false), "independent topic")
            .unwrap();
        for text in ["连续性", "eigenvalue unknownkeyword"] {
            let public = engine
                .query_grounding_chunks(text, None, false, None, 10, 500)
                .unwrap();
            assert!(public.iter().any(|c| c.page_id == "public"));
            assert!(public
                .iter()
                .all(|c| !c.is_private && c.page_id != "secret"));
            let all = engine
                .query_grounding_chunks(text, None, true, None, 10, 500)
                .unwrap();
            assert!(all.iter().any(|c| c.is_private && c.page_id == "secret"));
        }
        let chunks = engine
            .list_chunks_needing_embedding("tiny", true, 10)
            .unwrap();
        assert_eq!(
            engine
                .list_chunks_needing_embedding("tiny", false, 10)
                .unwrap()
                .len(),
            3
        );
        for (id, text, hash) in &chunks {
            let vector = if text.contains("decomposition") {
                [0.8, 0.6]
            } else if text.contains("vector") {
                [0.0, 1.0]
            } else {
                [1.0, 0.0]
            };
            engine
                .upsert_chunk_embedding(id, "tiny", hash, &vector)
                .unwrap();
        }
        assert!(engine
            .list_chunks_needing_embedding("tiny", true, 10)
            .unwrap()
            .is_empty());
        let hybrid = engine
            .query_grounding_chunks(
                "eigenvalue",
                None,
                false,
                Some(("tiny", &[1.0, 0.0])),
                10,
                500,
            )
            .unwrap();
        assert_eq!(hybrid[0].page_id, "public");
        assert!(hybrid[0].score > 1.0 / 61.0);
        assert!(hybrid.iter().any(|c| c.page_id == "semantic"));
        assert!(hybrid.iter().all(|c| !c.is_private));
        let vector_only = engine
            .query_grounding_chunks(
                "",
                Some("public"),
                false,
                Some(("tiny", &[1.0, 0.0])),
                10,
                8,
            )
            .unwrap();
        assert_eq!(vector_only.len(), 1);
        assert_eq!(vector_only[0].page_id, "semantic");
        assert_eq!(vector_only[0].excerpt.chars().count(), 8);
        assert_eq!(cosine_similarity(&[1.0, 0.0], &[0.0, 2.0]), 0.0);
        assert_eq!(cosine_similarity(&[1.0, 0.0], &[-5.0, 0.0]), -1.0);
        assert_eq!(cosine_similarity(&[1.0], &[1.0, 0.0]), 0.0);

        let (old_id, _, old_hash) = chunks
            .iter()
            .find(|(_, text, _)| text.contains("decomposition"))
            .unwrap();
        engine
            .index_page(&source, "## 极限\n\nUpdated eigenvalue text")
            .unwrap();
        let needed = engine
            .list_chunks_needing_embedding("tiny", false, 10)
            .unwrap();
        assert_eq!(needed.len(), 1);
        assert_eq!(&needed[0].0, old_id);
        assert_ne!(&needed[0].2, old_hash);
        assert!(engine
            .upsert_chunk_embedding(old_id, "tiny", old_hash, &[1.0, 0.0])
            .is_err());
        engine.remove_page("semantic").unwrap();
        assert!(engine
            .query_grounding_chunks("", None, false, Some(("tiny", &[1.0, 0.0])), 10, 500)
            .unwrap()
            .is_empty());
        let count: u32 = engine
            .conn
            .lock()
            .query_row("SELECT COUNT(*) FROM chunk_embeddings", [], |row| {
                row.get(0)
            })
            .unwrap();
        assert_eq!(count, 2);
    }

    #[test]
    fn offline_sparks_inbox_insights_and_focused_reviews_use_vault_context() {
        let base = std::env::temp_dir().join(format!("saltnote_intel_learning_{}", new_ulid()));
        let vault = Arc::new(VaultStore::open(&base, None).unwrap());
        let engine = IntelEngine::open(vault.paths().sqlite_path()).unwrap();
        *engine.vault.lock() = Some(Arc::downgrade(&vault));
        let now = now_utc_ms();
        let source = vault
            .create_page(
                "Spectral methods",
                PageMode::Study,
                false,
                vec!["#Algebra".into()],
                "Find a basis",
            )
            .unwrap();
        let target = vault
            .create_page(
                "Eigenvalues",
                PageMode::Study,
                false,
                vec!["algebra".into()],
                "## Spectral concepts\n\nAn eigenvector for a matrix",
            )
            .unwrap();
        let secondary = vault
            .create_page_document(
                &target.page_id,
                Some("定理".into()),
                "## 矩阵的特征值\n\n特征向量与对角化",
            )
            .unwrap();
        let private = vault
            .create_page(
                "Secret codename",
                PageMode::Study,
                true,
                vec![],
                "zephyrcodename",
            )
            .unwrap();
        vault
            .upsert_halo(&salt_types::HaloAnnotation {
                halo_id: "anchor".into(),
                page_id: target.page_id.clone(),
                canvas_id: None,
                doc_id: Some(secondary.doc_id.clone()),
                preset_id: "builtin.emerald_tutor".into(),
                anchor_bbox: None,
                anchor_text_offset: None,
                pin_x: None,
                pin_y: None,
                slice_cache_path: None,
                slice_asset_rel_path: Some("assets/limit.webp".into()),
                context_excerpt: "Eigenvector derivation".into(),
                response_markdown: String::new(),
                source_is_private: false,
                thread: Vec::new(),
                citations: Vec::new(),
                collapsed: false,
                fused: false,
                created_at_utc: now,
            })
            .unwrap();
        for (id, page, archived) in [
            ("leech", &target, false),
            ("fresh", &source, false),
            ("archived", &target, true),
        ] {
            vault
                .upsert_card(&FlashCard {
                    card_id: id.into(),
                    page_id: page.page_id.clone(),
                    anchor_halo_id: (id == "leech").then(|| "anchor".into()),
                    front: "Prompt".into(),
                    back: "Answer".into(),
                    created_at_utc: now - 1_000,
                    archived,
                    card_kind: String::new(),
                    hint_text: None,
                    misconception_note: None,
                })
                .unwrap();
        }
        let day = MS_PER_DAY as i64;
        for (index, age) in [9 * day, 3 * day, 2 * day, day, 30 * 60 * 1000]
            .into_iter()
            .enumerate()
        {
            let log = ReviewLog {
                log_id: format!("r{index}"),
                card_id: "leech".into(),
                rating: if index == 0 {
                    ReviewRating::Good
                } else {
                    ReviewRating::Again
                },
                reviewed_at_utc: now - age,
                duration_ms: 18_000,
                device_id: format!("device{index}"),
                operation_id: None,
            };
            vault.append_review_log(&target.page_id, &log).unwrap();
            if index == 3 {
                vault
                    .append_review_log(
                        &target.page_id,
                        &ReviewLog {
                            log_id: "duplicate".into(),
                            reviewed_at_utc: log.reviewed_at_utc + 200,
                            device_id: "other".into(),
                            ..log
                        },
                    )
                    .unwrap();
            }
        }
        engine.rebuild_from_vault(&vault).unwrap();
        let grounding = engine
            .query_grounding_chunks("特征向量", None, false, None, 3, 500)
            .unwrap();
        assert_eq!(grounding[0].doc_id, secondary.doc_id);
        let related = engine
            .find_related_notes(&vault, &source.page_id, 5)
            .unwrap();
        assert_eq!(related[0].page_id, target.page_id);
        assert_eq!(related[0].shared_tags, vec!["algebra"]);
        assert_eq!(related[0].due_card_count, 1);
        let inbox = engine
            .suggest_target_page_for_text("Follow up about matrix eigenvector", false)
            .unwrap()
            .unwrap();
        assert_eq!(inbox.page_id, target.page_id);
        assert!(engine
            .suggest_target_page_for_text("zephyrcodename", false)
            .unwrap()
            .is_none());
        assert_eq!(
            engine
                .suggest_target_page_for_text("zephyrcodename", true)
                .unwrap()
                .unwrap()
                .page_id,
            private.page_id
        );
        assert!(engine
            .suggest_target_page_for_text("the and what", true)
            .unwrap()
            .is_none());

        assert!(is_leech_card(1, 2, 2.0) && is_leech_card(3, 0, 7.8));
        assert!(!is_leech_card(2, 0, 10.0));
        let mastery = engine.compute_learning_insights(&vault, Some(now)).unwrap();
        assert_eq!(mastery.total_cards, 2);
        assert_eq!(mastery.due_count, 2);
        assert_eq!(mastery.leech_count, 1);
        assert_eq!(mastery.reviewed_last_7d, 4);
        assert_eq!(
            mastery.weakest_pages[0].page_id.as_deref(),
            Some(target.page_id.as_str())
        );
        assert_eq!(mastery.weakest_tags[0].card_count, 2);
        assert_eq!(mastery.weakest_tags[0].leech_count, 1);
        assert_eq!(mastery.leech_cards[0].card_id, "leech");
        assert_eq!(
            mastery.leech_cards[0].context_excerpt.as_deref(),
            Some("Eigenvector derivation")
        );
        assert_eq!(
            mastery.leech_cards[0].slice_asset_path.as_deref(),
            Some("assets/limit.webp")
        );
        let focused = engine
            .build_focused_micro_review_plan(
                &vault,
                300,
                1,
                true,
                Some(&target.page_id),
                Some("#ALGEBRA"),
                Some(now),
            )
            .unwrap();
        assert_eq!(focused.total_due_count, 1);
        assert_eq!(focused.cards[0].card_id, "leech");
        assert_eq!(
            engine
                .build_focused_micro_review_plan(
                    &vault,
                    300,
                    1,
                    true,
                    None,
                    Some("unknown"),
                    Some(now),
                )
                .unwrap()
                .total_due_count,
            0
        );

        vault
            .update_page_meta(&target.page_id, None, None, Some(true), None)
            .unwrap();
        // Simulate a privacy change before the background index catches up.
        assert!(engine
            .query_grounding_chunks("特征向量", None, false, None, 3, 500)
            .unwrap()
            .is_empty());
        assert!(engine
            .list_chunks_needing_embedding("tiny", false, 10)
            .unwrap()
            .iter()
            .all(|(_, text, _)| !text.contains("特征向量") && !text.contains("eigenvector")));
        assert!(engine
            .suggest_target_page_for_text("matrix eigenvector", false)
            .unwrap()
            .is_none());
        let local = engine
            .query_grounding_chunks("特征向量", None, true, None, 3, 500)
            .unwrap();
        assert_eq!(local.len(), 1);
        assert!(local[0].is_private);
        drop(engine);
        drop(vault);
        std::fs::remove_dir_all(base).unwrap();
    }

    /// MVP Section 6.2 Test 3: FSRS duplicate review replay across 2 devices within 5 minutes.
    #[test]
    fn fsrs_cross_device_duplicate_review_within_5_minutes_counts_once() {
        let card = FlashCard {
            card_id: "card-1".into(),
            page_id: "page-1".into(),
            anchor_halo_id: None,
            front: "什么是 FSRS？".into(),
            back: "基于 DSR 记忆模型的自由间隔重复调度算法".into(),
            created_at_utc: 1_700_000_000_000,
            archived: false,
            card_kind: String::new(),
            hint_text: None,
            misconception_note: None,
        };

        let t0 = 1_700_000_000_000;
        let log_tablet = ReviewLog {
            log_id: "log-a".into(),
            card_id: "card-1".into(),
            rating: ReviewRating::Good,
            reviewed_at_utc: t0 + 10_000,
            duration_ms: 4200,
            device_id: "tablet-dev".into(),
            operation_id: None,
        };
        let log_desktop = ReviewLog {
            log_id: "log-b".into(),
            card_id: "card-1".into(),
            rating: ReviewRating::Easy,
            reviewed_at_utc: t0 + 10_000 + 5 * 60 * 1000, // 5 minutes later offline!
            duration_ms: 3100,
            device_id: "desktop-dev".into(),
            operation_id: None,
        };

        let state_single = compute_fsrs_state_for_card(&card, &[&log_tablet]).unwrap();
        let state_merged_ab =
            compute_fsrs_state_for_card(&card, &[&log_tablet, &log_desktop]).unwrap();
        let state_merged_ba =
            compute_fsrs_state_for_card(&card, &[&log_desktop, &log_tablet]).unwrap();

        // Only 1 effective review applied, zero stability inflation!
        assert_eq!(state_merged_ab.reps, 1);
        assert_eq!(state_merged_ab.due_at_utc, state_single.due_at_utc);
        assert!((state_merged_ab.stability - state_single.stability).abs() < 1e-6);
        // Order-independent across devices
        assert_eq!(state_merged_ab.due_at_utc, state_merged_ba.due_at_utc);
        assert!((state_merged_ab.stability - state_merged_ba.stability).abs() < 1e-6);
    }

    #[test]
    fn review_regression_again_then_good_on_the_same_device_updates_the_schedule() {
        let reviewed_at = 1_700_000_000_000;
        let card = FlashCard {
            card_id: "card-1".into(),
            page_id: "lecture".into(),
            anchor_halo_id: None,
            front: "What is enthalpy?".into(),
            back: "H = U + pV".into(),
            created_at_utc: reviewed_at - 60_000,
            archived: false,
            card_kind: String::new(),
            hint_text: None,
            misconception_note: None,
        };
        let again = ReviewLog {
            log_id: "again".into(),
            card_id: card.card_id.clone(),
            rating: ReviewRating::Again,
            reviewed_at_utc: reviewed_at,
            duration_ms: 4_000,
            device_id: "tablet".into(),
            operation_id: None,
        };
        let first_state = compute_fsrs_state_for_card(&card, &[&again]).unwrap();
        assert_eq!(first_state.due_at_utc, reviewed_at + 10 * 60 * 1_000);

        let good = ReviewLog {
            log_id: "good".into(),
            card_id: card.card_id.clone(),
            rating: ReviewRating::Good,
            reviewed_at_utc: first_state.due_at_utc,
            duration_ms: 2_000,
            device_id: again.device_id.clone(),
            operation_id: None,
        };
        let after_retry = compute_fsrs_state_for_card(&card, &[&good, &again]).unwrap();
        assert_eq!(after_retry.reps, 2);
        assert_eq!(after_retry.last_review_utc, Some(good.reviewed_at_utc));
        assert!(after_retry.due_at_utc > good.reviewed_at_utc);
    }

    #[test]
    fn highlighted_snippet_handles_unicode_casefold_length_expansion() {
        // Turkish capital dotted I ('İ', 2 UTF-8 bytes) lowercases to "i\u{307}" (3 UTF-8 bytes).
        let body = "İstanbul İİİİİ physics thermodynamics note";
        let snippet = build_highlighted_snippet(body, "thermodynamics");
        assert!(snippet.contains("thermodynamics"));
        let sharp_s = "Groẞe Straße calculus";
        let snippet2 = build_highlighted_snippet(sharp_s, "calculus");
        assert!(snippet2.contains("calculus"));
    }

    #[test]
    fn fts5_cjk_and_english_search_works() {
        let tmp = std::env::temp_dir().join(format!("saltnote_fts_{}.sqlite", new_ulid()));
        let engine = IntelEngine::open(&tmp).unwrap();
        let meta = PageMeta {
            page_id: "p1".into(),
            title: "量子力学随堂笔记".into(),
            mode: PageMode::Study,
            is_private: false,
            tags: vec!["物理".into(), "SaltNote".into()],
            created_at_utc: 1,
            updated_at_utc: 1,
            is_deleted: false,
        };
        engine
            .index_page(&meta, "薛定谔方程描述了波函数随时间的演化，属于 Quantum Mechanics 核心。支持 #private 隐私模式。")
            .unwrap();

        let hits_zh = engine.search("薛定谔方程", 10).unwrap();
        assert_eq!(hits_zh.len(), 1);
        assert_eq!(hits_zh[0].page_id, "p1");

        // Single CJK char & partial Chinese phrase
        assert_eq!(engine.search("波", 10).unwrap().len(), 1);
        assert_eq!(engine.search("量子", 10).unwrap().len(), 1);

        // Full English, prefix English, infix English, symbol & tag search
        assert_eq!(engine.search("Quantum", 10).unwrap().len(), 1);
        assert_eq!(engine.search("Quant", 10).unwrap().len(), 1);
        assert_eq!(engine.search("Note", 10).unwrap().len(), 1);
        assert_eq!(engine.search("#private", 10).unwrap().len(), 1);
        assert_eq!(engine.search("物理", 10).unwrap().len(), 1);

        // Removing the page clears FTS5 search results immediately
        engine.remove_page("p1").unwrap();
        assert!(engine.search("量子", 10).unwrap().is_empty());

        let _ = std::fs::remove_file(&tmp);
    }

    #[test]
    fn micro_session_time_budget_and_critical_rescue_sorting() {
        let base = std::env::temp_dir().join(format!("saltnote_micro_{}", new_ulid()));
        let vault = VaultStore::open(&base, Some("Phone".into())).unwrap();
        let engine = IntelEngine::open(vault.paths().sqlite_path()).unwrap();
        let page = vault
            .create_page("高数", PageMode::Study, false, vec![], "# 微积分\n\n格林公式例题")
            .unwrap();

        let now = 1_760_000_000_000_i64;
        // 1. Cold start default = 18s => 300s / 18s = 16 cards; 180s / 18s = 10 cards
        for i in 0..12 {
            let card = FlashCard {
                card_id: format!("c_rescue_{i}"),
                page_id: page.page_id.clone(),
                anchor_halo_id: None,
                front: format!("Q rescue {i}"),
                back: format!("A rescue {i}"),
                created_at_utc: now - 20 * 86_400_000,
                archived: false,
                card_kind: String::new(),
                hint_text: None,
                misconception_note: None,
            };
            vault.upsert_card(&card).unwrap();
            vault
                .append_review_log(
                    &page.page_id,
                    &ReviewLog {
                        log_id: format!("l_r_{i}"),
                        card_id: card.card_id,
                        rating: ReviewRating::Good,
                        reviewed_at_utc: now - 5 * 86_400_000, // ~5 days ago => R in [0.70, 0.90]
                        duration_ms: 0, // zero duration keeps cold-start 18s for first check
                        device_id: "phone".into(),
                        operation_id: None,
                    },
                )
                .unwrap();
        }
        // Deep forgotten cards (R < 0.50)
        for i in 0..8 {
            let card = FlashCard {
                card_id: format!("c_deep_{i}"),
                page_id: page.page_id.clone(),
                anchor_halo_id: None,
                front: format!("Q deep {i}"),
                back: format!("A deep {i}"),
                created_at_utc: now - 120 * 86_400_000,
                archived: false,
                card_kind: String::new(),
                hint_text: None,
                misconception_note: None,
            };
            vault.upsert_card(&card).unwrap();
            vault
                .append_review_log(
                    &page.page_id,
                    &ReviewLog {
                        log_id: format!("l_d_{i}"),
                        card_id: card.card_id,
                        rating: ReviewRating::Again,
                        reviewed_at_utc: now - 60 * 86_400_000, // R << 0.50
                        duration_ms: 0,
                        device_id: "phone".into(),
                        operation_id: None,
                    },
                )
                .unwrap();
        }

        engine.rebuild_from_vault(&vault).unwrap();
        let plan = engine
            .build_micro_review_plan(&vault, 300, 1, true, Some(now))
            .unwrap();
        // 300 / 18 = 16 target; 12 rescue + max 20% of 16 (=3) deep = 15 cards
        assert_eq!(plan.total_due_count, 20);
        assert_eq!(plan.cards.len(), 15);
        assert!(plan.cards[0].retrievability >= 0.70 && plan.cards[0].retrievability <= 0.90);
        let deep_in_plan = plan
            .cards
            .iter()
            .filter(|c| c.card_id.starts_with("c_deep_"))
            .count();
        assert!(deep_in_plan <= 3, "Deep forgotten cards capped at <=20%");

        let _ = std::fs::remove_dir_all(&base);
    }

    #[test]
    fn material_metadata_is_searchable_only_in_the_page_index() {
        let base = std::env::temp_dir().join(format!("saltnote_intel_materials_{}", new_ulid()));
        let vault = VaultStore::open(&base, None).unwrap();
        let engine = IntelEngine::open(vault.paths().sqlite_path()).unwrap();
        let page = vault
            .create_page(
                "Physics",
                PageMode::Study,
                false,
                vec![],
                "# Waves\nFrequency and amplitude.",
            )
            .unwrap();
        engine.rebuild_from_vault(&vault).unwrap();
        let chunks = engine
            .list_chunks_needing_embedding("test-model", true, 10)
            .unwrap();
        assert!(!chunks.is_empty());

        vault
            .add_page_material_local_link(
                &page.page_id,
                Some("Slides".into()),
                "kinematicsdeck.pptx",
                "pptx",
                None,
                42,
                "content://local/secretbinding",
                "interferometer diagrams",
            )
            .unwrap();
        let mut snapshot = vault.get_page_snapshot(&page.page_id).unwrap();
        engine.index_page_snapshot(&snapshot).unwrap();
        for query in ["kinematicsdeck.pptx", "interferometer"] {
            let hits = engine.search(query, 10).unwrap();
            assert_eq!(hits.len(), 1);
            assert_eq!(hits[0].page_id, page.page_id);
            assert!(engine
                .query_grounding_chunks(query, None, true, None, 3, 1200)
                .unwrap()
                .is_empty());
        }
        assert!(engine.search("secretbinding", 10).unwrap().is_empty());
        assert_eq!(
            engine
                .list_chunks_needing_embedding("test-model", true, 10)
                .unwrap(),
            chunks
        );

        snapshot.materials[0].deleted = true;
        engine.index_page_snapshot(&snapshot).unwrap();
        assert!(engine.search("kinematicsdeck", 10).unwrap().is_empty());
        assert!(engine.search("interferometer", 10).unwrap().is_empty());
        drop(engine);
        let _ = std::fs::remove_dir_all(&base);
    }

    #[test]
    fn fts5_indexes_and_searches_secondary_sub_documents() {
        let base = std::env::temp_dir().join(format!("saltnote_intel_multidoc_{}", new_ulid()));
        let vault = VaultStore::open(&base, Some("SubDoc".into())).unwrap();
        let engine = IntelEngine::open(vault.paths().sqlite_path()).unwrap();

        let page = vault
            .create_page("复变函数", PageMode::Study, false, vec![], "# 柯西积分定理")
            .unwrap();
        let doc2 = vault
            .create_page_document(&page.page_id, Some("留数定理".into()), "洛朗级数展开与极点留数计算")
            .unwrap();
        assert!(doc2.doc_id.starts_with("doc_"));

        engine.rebuild_from_vault(&vault).unwrap();
        let hits = engine.search("洛朗级数", 10).unwrap();
        assert_eq!(hits.len(), 1);
        assert_eq!(hits[0].page_id, page.page_id);

        let hits_title = engine.search("留数定理", 10).unwrap();
        assert_eq!(hits_title.len(), 1);
        assert_eq!(hits_title[0].page_id, page.page_id);

        let _ = std::fs::remove_dir_all(&base);
    }
}
