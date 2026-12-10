# SaltNote v0.5b | Materials, document editing, and settings

Android reports version `0.5.0-beta` with version code `6`. The Compose interface supports Simplified Chinese, Traditional Chinese, English, Japanese, and Korean.

## Workspace workflows

1. **Materials Folder.** Link a local PPT/PPTX, DOC/DOCX, XLS/XLSX, or PDF, or import a copy into the vault for sync. Browse materials by page or across the vault, edit their titles and notes, convert a local link to a vault asset, and insert a `salt-material://` link into Markdown. Android opens vault assets through `FileProvider` with a temporary read grant.
2. **Document Editor.** SaltHalo sends the exact non-blank selection to the chosen tool. With a collapsed or blank selection, it uses the surrounding document context at the cursor. Auto-pairing centers the cursor between supported Markdown, math, and punctuation delimiters, wraps selected text, and respects active IME composition.
3. **Settings.** General, AI services, Intelligence, Storage & editor, and About appear in a wide-screen rail or compact tabs. AI routing and provider drafts survive category changes and can be saved or discarded together. Vault settings include a copyable path and Markdown backup export. Local preferences cover material storage, delimiter pairing, stylus-only mode, and the default document layout.

## Persistence and privacy

The page `materials` Loro map stores syncable metadata and deletion tombstones. Imported bytes use SHA-256-derived paths under `assets/` and follow the existing asset sync rules. Local file paths and content URIs live in `.saltnote/local/material_links.json`. Another device can see a local material's metadata and bind its own copy. Editor preferences are stored in `.saltnote/local/ui_prefs.json`. BYOK secrets stay in the platform secret vault.

## Stability, sync, and rendering hardening

- **Storage & CRDT**: Safely compacts `wal.bin` after clean full flushes, preserves dirty flags across concurrent edits, prevents duplicate-title Markdown export collisions and recursive export into the active vault, validates delta and canvas asset paths against traversal, and fixes same-device FSRS review deduplication and Unicode snippet slicing.
- **Sync & Lifecycle**: Reports WebDAV manifest listing (e.g. HTTP 403) and asset storage errors instead of swallowing them, aborts offline directory creation early, serializes concurrent WebDAV/LAN syncs, refreshes mDNS on LAN IP roaming and peer `last_host` on incoming sync, flushes pending drafts before exit/Android `onPause`, clears Activity bridges in `onDestroy`, and guards search and vault-switching against stale responses.
- **UI & Canvas Rendering**: Moves vault image decoding off the Compose UI thread via synchronized LRU caching (`rememberVaultImageBitmap` / `rememberDecodedCanvasImages`) reactive to `LocalSyncVersion`, strengthens `DryStrokePathCache` geometry signatures, enables document outline navigation, guards selection/HSV bounds, and fixes compact bottom-bar insets and two-finger-to-one-finger Android pan transitions.

## Verification

- Run `cd rust && cargo test --workspace` (78 passed, including both un-ignored `review_regression_*` tests).
- Run `.\gradlew.bat :app:nativeBridge:desktopTest :app:composeApp:desktopTest` and `.\gradlew.bat :app:composeApp:desktopTest -PsaltnoteReviewRegressions`. The suites cover material storage and reopen behavior, SaltHalo loopback payloads, delimiter/selection handling, vault switching, draft persistence on close, search cancellation, locale strings, and settings draft and preference behavior at wide and compact sizes.
