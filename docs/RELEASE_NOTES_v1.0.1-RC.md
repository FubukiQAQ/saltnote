# SaltNote v1.0.1-RC Release Notes

> **Release Channel**: Release Candidate (`v1.0.1-RC`, Android `versionCode = 11`, `versionName = "1.0.1-RC"`, `applicationId = "com.saltnote.alpha"`, Desktop `packageVersion = "1.0.1"`).

## Highlights

### 1. Cross-Platform UI/UX Refactor (Batches A–G)
- **Paper-Day & Charcoal-Night Semantic Palette & Typography**: New warm paper light (`#FFFDF8`) and charcoal dark (`#191C22`) surfaces with cobalt ink (`#1C55BD` / `#91B5FD`), 1–4 FSRS semantic rating colors, 13 desktop/compact typography roles (`SaltTextStyles`), calm contour tokens (`SaltContours`), and device-persisted appearance preferences (System / Light / Dark + Sans / Serif reading face) across all 5 languages (`zh-CN`, `zh-TW`, `en`, `ja`, `ko`).
- **Unified Shell & Window Policy**: Consistent 4-tab navigation (`Home / Notes / Hub / Review`) across Desktop and Mobile, pure-function breakpoint & split-pane policies (`WindowPolicy`: 599/600, 959/960, 652dp / 320dp / 12dp split without overwriting saved ratios), Hub filter persistence across resizes, and single measured compact bottom-bar inset (`LocalSaltCompactBottomBarInset`).
- **Task-First Home & Privacy-Safe Study Goals**: Fail-closed `GoalPrivacyStatus` (`Public` / `Private` / `Unknown`) prevents private goal title leaks; `mergeStudyGoalScopes` preserves `Tag`, `Material.sourceHash`, and `Material.ranges` on edit round-trips; prioritized `HomeNextAction` fits cleanly within a 360×800 first screen with a dedicated Study Plan sheet.
- **Focused Notes Workspace & Editor**: New study notes auto-focus straight into `EditOnly`; added reading-face vs mono-source toggle, `Aa` typography/format menu, display-only H1 deduplication, transparent centered display math, mutually exclusive right Outline/Related inspector (`268dp`) and Salt Tray, and a 6×48dp IME-tracking compact editor dock.
- **Responsive Flashcard Review & PDF Reader**: Intrinsic-measured review action dock + flexible card area, hidden unrevealed answers from semantics, shared swipe threshold resolver (`resolveSwipeRating`), submit-locked 1–4 buttons with automatic 2×2 fallback on narrow/large-font screens, overflow `"More study"` menu with zero 0-width nodes, and narrow-screen (`<600dp`) PDF toolbar prioritizing 48dp page controls.
- **Android System Integration**: Synchronized edge-to-edge `SystemBarStyle` and window decor background on cold start and theme switches (`MainActivity`), updated Glance home widget (`SaltInboxWidget`) to match day/night semantic tokens, and preserved the ≤ 35 MiB Release APK size budget.

### 2. Windows Backup & Recovery Reliability Fixes
- Fixed Windows `ERROR_ACCESS_DENIED (os error 5)` in `salt-backup`, `salt-crdt`, and `salt-ffi` caused by renaming directories while holding open lock handles, calling `sync_all()` on read-only file handles, copying read-only attributes during checkpoint/asset copies, and validating backslashes before normalizing `MAIN_SEPARATOR`.
- Fixed an async test timing race in `PdfAnnotationUiTest` when awaiting the pending PDF writes dialog.

## Verification Summary
- **Rust Workspace (`cargo test --workspace --locked`)**: 178 passed, 0 failed, 2 ignored (explicit `--release` benchmarks).
- **Desktop Tests**: `:app:nativeBridge:desktopTest` (18 passed), `:app:composeApp:desktopTest` (111 passed, including 5 new regression suites: `HomePrivacyAndScopeTest`, `AppearanceResolverTest`, `WindowPolicyTest`, `ThemeSwitchPreservesDraftTest`, `ReviewActionsBoundsTest`), and `-PsaltnoteReviewRegressions` (4 passed).
- **Android ARM64 Build & Gate**: `buildRustAndroidArm64`, `assembleDebug`, `assembleRelease`, `assembleSmokeAndroidTest`, and `lintVitalRelease` all passed; Release unsigned APK size **26,919,083 bytes (25.67 MiB)** (limit: 36,700,160 bytes / 35 MiB); Debug APK verified with `apksigner verify` (v2 scheme).
