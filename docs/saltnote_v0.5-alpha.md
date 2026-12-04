# SaltNote v0.5a | AI Native Learning

Android reports version `0.5.0-alpha` with version code `5`. The Compose interface supports Simplified Chinese, Traditional Chinese, English, Japanese, and Korean. AI response language follows the existing output-language setting.

## Learning workflows

1. **Emerald Socratic Tutor.** Start from a canvas lasso, the document Halo menu, Salt Inbox, or the command palette. Follow the tutoring thread, ask for another hint or the worked solution, and turn misconceptions into FSRS cards. The overlay renders Markdown and LaTeX, and verified references open their source pages. Fused tutoring threads render as `[!salt-emerald]` callouts.
2. **Active Recall and remediation.** Request a hint, explain the concept in your own words, or try a transfer question before revealing the answer. Feynman feedback suggests an FSRS rating that the learner can adopt. A leech is a card with at least two lapses, or at least three repetitions and difficulty of 7.8 or higher. Learners can revise proposed split cards before replacing the original. The original is archived with its review history.
3. **Mastery Radar and Weakness Briefing.** The local radar shows estimated retention, seven-day reviews, priority rescues, and leeches. Start a focused review by page or tag. Stream a briefing for a page, tag, or the vault and save the result as a subdocument.
4. **Vault grounding and inbox triage.** Related Sparks and inbox destinations use the local index. Optional embeddings add semantic matching on a configured OpenAI-compatible or Ollama endpoint. Lexical search is available offline. Citations use verified page IDs and vault metadata.

## Privacy boundary

The router checks the destination endpoint before sending private content or looking up provider secrets. Private requests require a loopback or RFC1918 endpoint. Canvas and document Halos capture the page privacy flag at creation. Direct Inbox Halos capture the union of inbox and destination privacy. A Halo created from a private item on a public page retains that provenance through replies and misconception extraction. Active Recall and briefings also check the provenance of linked Halos. Cloud grounding and embedding synchronization exclude private vault chunks. Filing or fusing content into a public document puts that content in the public document body.

## Persistence

Loro page records carry Halo turns, citations, and source privacy, plus flashcard kind, hints, misconception notes, and archive state. Older Halos load with an empty thread and default privacy provenance. Legacy threads initialize from the saved excerpt and response on first reply. Split replacements and archival are committed together. SQLite maintains `page_chunks`, `chunks_fts`, and `chunk_embeddings` for local retrieval, alongside FSRS state and the page tag index. Review insights and recommendations are derived locally.

## Verification

- Run `cargo test --workspace` from `rust`. Exercise a private Inbox Halo on a public page against a loopback provider and verify both cloud follow-up paths are blocked.
- In the host shell run the native desktop build and UniFFI generation, then `:app:nativeBridge:desktopTest` and `:app:composeApp:desktopTest`. Use `-PsaltnoteReviewRegressions` for the tagged review-save failure case.
- Smoke-test compact and wide layouts with light and dark themes. Check streaming history, citation navigation, editable leech splits, focused reviews, embedding settings, and saved briefings across vault reopen.
