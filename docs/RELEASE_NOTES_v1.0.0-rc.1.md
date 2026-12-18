# SaltNote v1.0.0-rc.1 Release Notes

> **Release Channel**: Release Candidate (`v1.0.0-rc.1`, Android `versionCode = 10`, `versionName = "1.0.0-rc.1"`, `applicationId = "com.saltnote.alpha"`).  
> Please create a verified full backup (`.saltbackup`) before upgrading an existing v0.8 Vault.

## Highlights

### 1. Study Goals & Today's Study Plan (100% Offline)
- Create multi-scope study goals linking notes, tags, and PDF materials with target/exam dates, daily time budgets, and active weekdays.
- **Today's Study Plan** on the Home screen dynamically allocates daily time across pinned mock exams, FSRS due reviews, mistake retries, active recall, and focused reading, with interval-union completion tracking, `-15m / +15m` budget controls, 7-day preview, multi-device conflict resolution, and private goal folding.
- Idempotent FSRS review submission (`submitCardReviewWithOp`) prevents duplicate review logs on retries and automatically marks completed planner tasks.

### 2. Salt Exam & Mistake Book
- **Full Offline Exam Loop**: Build deterministic offline papers (Quick Quiz, Timed Mock, Mistake Retry, Custom Paper) supporting single choice, multiple choice, fill-in-the-blank (tolerance/normalization), short answer, and comprehensive questions.
- **Closed-Book Answering**: Dedicated fullscreen workspace with monotonic countdown timer, non-color-only status badges (Answered / Unanswered / Flagged), handwriting scratchpad (`StudyInkSurface`) with per-item undo/redo, and strict closed-book isolation (answer keys excluded during answering; command palette and note jumps locked).
- **Review & Atomic Commit**: Exact integer milli-point scoring, item voiding, rubric self-evaluation, optional AI item generation / subjective grading (mandatory preview confirmation, `#private` zero-secret-read block, accept/ignore controls), flashcard drafts, and correction sub-documents committed atomically without fabricating FSRS `ReviewLog` entries.
- **Mistake Book**: Multi-stage mastery progression (`PendingRetry -> Consolidating -> Mastered` on 2 independent full passes across distinct dates), filtering by stage/reason/due/privacy, one-click retry exams, defer/archive/restart, and jump-to-source navigation.

### 3. Encrypted Full Backup, Recovery, Trash & Version History
- **Streaming Encrypted Full Backup (`.saltbackup`)**: Pure-Rust `age` (scrypt + ChaCha20-Poly1305) + ZIP64 archive preserving Loro CRDT documents, assets, portable configs (secrets stripped, auto-sync disabled by default), portable workflow/exam/recall drafts, and version history — verified on creation.
- **Standalone Recovery Wizard (`VaultRecoveryClient`)**: Inspect candidate Vaults read-only before opening, verify archives, stage into a fresh directory with cold-reopen hash verification, and activate without ever overwriting an existing Vault.
- **Trash & Version History**: Flush-before-delete protection preserves the last unsaved edit, records an automatic `PreDelete` snapshot, and supports safe restoration from Trash (including parent restoration, duplicate title handling, and local-link rebind flags). Browse paragraph-level diffs, pin manual snapshots, and restore as copy (default) or in-place.
- **Vault Check, Sanitized Diagnostics & WebDAV Preflight**: Run quick/full integrity checks, rebuild derived indexes without touching raw Vault data, copy sanitized diagnostics (zero note body/paths/secrets), and check remote WebDAV compatibility before syncing.

### 4. First-Run Demo Experience & Five-Language Localization
- Load a self-contained, one-click deletable **Demo Vault** (2-page offline PDF handout, 3 flashcards, study goal, and reusable quiz) without requiring an account, AI key, or cloud sync.
- Complete 5-language localization (`zh-CN`, `zh-TW`, `en`, `ja`, `ko`) across all Plan, Exam, Mistakes, Backup, Recovery, Trash, and Version History screens.

## Upgrade & Verification Notes
- Existing v0.8 Vaults remain readable; `VaultRecoveryClient.inspectVault` checks candidate directories read-only before opening, and exclusive `writer.lock` protects active Vault directories from concurrent writer corruption.
- Android `applicationId` stays `com.saltnote.alpha` to preserve upgrade continuity until signing audits are finalized.
- Known verification caveat: Android on-device `connectedSmokeAndroidTest` and physical Android runtime benchmarks require a connected ARM64 device/emulator.
