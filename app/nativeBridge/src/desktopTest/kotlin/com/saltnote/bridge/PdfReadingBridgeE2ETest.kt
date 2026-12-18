package com.saltnote.bridge

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

class PdfReadingBridgeE2ETest {
    @TempDir
    lateinit var directory: File

    private fun openClient(): SaltNoteClient = openSaltNoteClient(
        directory.resolve("vault").absolutePath,
        "Reading bridge tests",
        object : SecretVault {
            override fun getSecret(keyRef: String): String? = error("PDF reading must not access secrets")
            override fun putSecret(keyRef: String, secretValue: String) = Unit
            override fun deleteSecret(keyRef: String) = Unit
        },
    )

    @Test
    fun localReaderSearchAndPreferencesRoundTripThroughUniFfi() {
        val pdf = workflowPdf(directory.resolve("lecture.pdf"))
        val (materialId, sourceHash, prefs) = openClient().use { client ->
            val page = client.createPage("Lecture")
            val material = client.addPageMaterialLocalLink(
                page.pageId, fileName = pdf.name, fileExt = "pdf",
                fileSizeBytes = pdf.length(), localUriOrPath = pdf.absolutePath,
            )
            val session = client.openPdfReader(material.materialId)
            val snapshot = File(session.renderPath)
            assertTrue(snapshot.isFile)
            assertTrue(snapshot.toPath().startsWith(directory.resolve("vault/.saltnote/local/reader_snapshots").canonicalFile.toPath()))
            assertFalse(session.toString().contains(session.renderPath))
            assertEquals(page.pageId, session.ownerPageId)
            assertEquals(4, session.pageCount)
            assertEquals(MaterialSourceStatus.Ready, session.sourceStatus)
            assertTrue(session.capabilities.canRender)
            assertTrue(session.capabilities.canSearchText)

            val blank = client.readPdfPage(session.sessionId, 0)
            assertEquals(PdfPageStatus.NoTextLayer, blank.pageText.status)
            assertEquals(1, blank.geometry.coordVersion)
            assertEquals(listOf(0f, 0f, 612f, 792f), blank.geometry.cropBox)
            assertEquals(1600f, blank.geometry.logicalHeight)
            assertEquals(0, blank.inkStrokeCount)
            val text = client.readPdfPage(session.sessionId, 1)
            assertEquals("Lecture source for page 2.", text.pageText.paragraphs.single().text)
            assertEquals("invalid_input", assertThrows(ReaderException::class.java) {
                client.readPdfPage(session.sessionId, 4)
            }.code)

            val events = mutableListOf<Pair<String, PdfSearchProgressDto>>()
            val search = client.searchPdfText(session.sessionId, "request", "lecture", currentPageIndex = 2) { id, progress ->
                events.add(id to progress)
            }
            assertEquals(listOf(2, 1, 3), search.hits.map { it.pageIndex })
            assertEquals(listOf(0), search.unextractablePages)
            assertNull(search.nextPageIndex)
            assertEquals(listOf(2, 0, 1, 3), events.map { it.second.pageIndex })
            assertTrue(events.all { it.first == "request" })
            assertEquals(3, events.last().second.hitCount)
            assertEquals("cancelled", assertThrows(ReaderException::class.java) {
                client.searchPdfText(session.sessionId, "cancel", "lecture") { id, _ ->
                    client.cancelStudyTask(id)
                }
            }.code)

            val saved = client.saveReaderPrefs(session.sessionId, ReaderPrefsDto(
                viewport = ReaderViewportPrefsDto(pageIndex = 3, zoom = 2f, centerX = 0.25f),
                bookmarks = listOf(ReaderBookmarkDto(1, "Study")),
                namedRanges = listOf(NamedPageRangeDto("Chapter", listOf(PageRangeDto(1, 2), PageRangeDto(0, 1)))),
            ))
            assertEquals(listOf(PageRangeDto(0, 2)), saved.namedRanges.single().ranges)

            val shared = client.openPdfReader(material.materialId, session.sourceHash)
            assertNotEquals(session.sessionId, shared.sessionId)
            assertEquals(snapshot, File(shared.renderPath))
            client.closePdfReader(session.sessionId)
            client.closePdfReader(session.sessionId)
            assertTrue(snapshot.isFile)
            assertEquals("session_invalid", assertThrows(ReaderException::class.java) {
                client.readPdfPage(session.sessionId, 1)
            }.code)
            client.closePdfReader(shared.sessionId)
            assertFalse(snapshot.exists())
            assertTrue(pdf.exists())
            client.flushDeltas()
            Triple(material.materialId, session.sourceHash, saved)
        }

        lateinit var finalSnapshot: File
        openClient().use { client ->
            val session = client.openPdfReader(materialId, sourceHash)
            assertEquals(prefs, client.getReaderPrefs(session.sessionId))
            finalSnapshot = File(session.renderPath)
            pdf.appendText("% new edition\n")
            assertEquals("source_version_changed", assertThrows(ReaderException::class.java) {
                client.openPdfReader(materialId, sourceHash)
            }.code)
            val newer = client.openPdfReader(materialId)
            assertNotEquals(sourceHash, newer.sourceHash)
            assertEquals(ReaderPrefsDto(), client.getReaderPrefs(newer.sessionId))
        }
        assertFalse(finalSnapshot.exists())
    }

    @Test
    fun vaultAssetAndMaterialLinksRoundTripThroughUniFfi() {
        val pdf = workflowPdf(directory.resolve("asset.pdf"))
        openClient().use { client ->
            val page = client.createPage("Vault asset")
            val material = client.importPageMaterialFile(page.pageId, pdf.absolutePath)
            val reader = client.openPdfReader(material.materialId)
            assertEquals(material.assetHash, reader.sourceHash)
            val asset = File(reader.renderPath)
            client.closePdfReader(reader.sessionId)
            assertTrue(asset.isFile)
            assertTrue(asset.delete())
            assertEquals("vault_asset_pending", assertThrows(ReaderException::class.java) {
                client.openPdfReader(material.materialId)
            }.code)

            val markdown = "中文😀 [原文](salt-material://Ab%2f?ref=Ref%252F) `[code](salt-material://ignored)`"
            assertEquals(
                listOf(ParsedMaterialLinkDto("Ab%2f", "Ref%252F", 4)),
                client.parseMaterialLinks(markdown),
            )
        }
    }

    @Test
    fun studyEditsAndReceiptsSurviveReopen() {
        val pdf = workflowPdf(directory.resolve("study.pdf"))
        val original = pdf.readBytes()
        data class StudyOutputs(
            val pageId: String,
            val materialId: String,
            val excerpt: CommitMaterialExcerptRequest,
            val receipt: StudyCommitReceipt,
        )
        val saved = openClient().use { client ->
            val page = client.createPage("PDF study")
            val material = client.importPageMaterialFile(page.pageId, pdf.absolutePath)
            val session = client.openPdfReader(material.materialId)
            val id = session.sessionId
            val read = client.readPdfPage(id, 1)
            val paragraph = read.pageText.paragraphs.single()
            val anchor = PdfAnchorInput.Paragraph(
                1, paragraph.paragraphId, paragraph.text, read.extractorVersion,
                read.paragraphHashes.getValue(paragraph.paragraphId),
            )
            val highlight = ApplyPdfAnnotationRequest.Create(
                anchor, PdfAnnotationKindDto.ParagraphHighlight, 0x80FFCC00, "First ✎",
            )
            val created = client.applyPdfAnnotation(id, 1, "highlight", highlight)
            assertEquals(created, client.applyPdfAnnotation(id, 1, "highlight", highlight))
            val annotationId = created.annotationIds.single()
            val update = ApplyPdfAnnotationRequest.Update(annotationId, noteText = "First ✎ with an edit")
            val edited = client.applyPdfAnnotation(id, 1, "edit", update)
            assertEquals(edited, client.applyPdfAnnotation(id, 1, "edit", update))
            assertEquals("First ✎ with an edit", client.getPdfPageOverlay(id, 1).annotations.single().noteText)
            assertEquals(1, client.readPdfPage(id, 1).highlightCount)
            client.applyPdfAnnotation(id, 1, "delete", ApplyPdfAnnotationRequest.Delete(annotationId))
            assertTrue(client.getPdfPageOverlay(id, 1).annotations.isEmpty())
            val restored = client.applyPdfAnnotation(
                id, 1, "restore", ApplyPdfAnnotationRequest.RestoreAsCopy(annotationId),
            )
            assertNotEquals(annotationId, restored.annotationIds.single())
            assertEquals(created.sourceRefIds, restored.sourceRefIds)

            val strokes = listOf(
                PdfInkStrokeInput(
                    "ink-1", "pen", 0xFF336699, 4f, read.geometry.coordVersion,
                    listOf(PdfInkPoint(100f, 200f, 0.5f, 0), PdfInkPoint(600.02f, 900f, 1f, 19)),
                ),
                PdfInkStrokeInput(
                    "ink-2", "highlighter", 0xFF336699, 8f, read.geometry.coordVersion,
                    listOf(PdfInkPoint(400f, 200f, 1f, 0)),
                ),
            )
            val ink = client.appendPdfInk(id, 1, "ink", strokes)
            assertEquals(ink, client.appendPdfInk(id, 1, "ink", strokes))
            val overlay = client.getPdfPageOverlay(id, 1)
            assertEquals(id, overlay.sessionId)
            assertEquals(2, overlay.inkStrokeCount)
            assertEquals(600.02f, overlay.strokes.first().points.last().x, 0.04f)
            assertEquals(19, overlay.strokes.first().points.last().dtMs)
            client.erasePdfInk(id, 1, "erase", ErasePdfInkRequest(x = 350f, y = 550f, radius = 3f))
            assertEquals(listOf("ink-2"), client.getPdfPageOverlay(id, 1).strokes.map { it.strokeId })

            val cite = CreateMaterialCitationRequest(PdfAnchorInput.ExistingRef(created.sourceRefIds.single()))
            val citation = client.createMaterialCitation(id, "citation", cite)
            assertEquals("[p.2](salt-material://${material.materialId}?ref=${citation.refId})", citation.markdownLink)
            assertEquals(AnchorKindDto.Paragraph, citation.anchorDetail.kind)
            assertEquals(citation, client.createMaterialCitation(id, "citation", cite))

            val excerpt = CommitMaterialExcerptRequest(
                PdfAnchorInput.ExistingRef(citation.refId), true, "Study excerpt",
                flashcards = listOf(ManualFlashcardInput("Which source?", "Page two.")),
            )
            val result = client.commitMaterialExcerpt(id, "excerpt", excerpt)
            assertFalse(result.indexRefreshPending)
            assertEquals(result.receipt, client.commitMaterialExcerpt(id, "excerpt", excerpt).receipt)
            val changed = excerpt.copy(flashcards = listOf(ManualFlashcardInput("Which source?", "Changed answer.")))
            assertEquals("conflict", assertThrows(ReaderException::class.java) {
                client.commitMaterialExcerpt(id, "excerpt", changed)
            }.code)
            assertEquals(MaterialLinkedCounts(1, 1, 1, 1, 0), client.getMaterialLinkedCounts(material.materialId))
            val backlinks = ListMaterialBacklinksRequest(material.materialId, session.sourceHash, 1)
            val hits = client.listMaterialBacklinks(backlinks).items.associateBy { it.objectKind }
            assertEquals(
                setOf(BacklinkObjectKind.Note, BacklinkObjectKind.Flashcard, BacklinkObjectKind.Annotation, BacklinkObjectKind.InkPage),
                hits.keys,
            )
            assertEquals(restored.annotationIds.single(), hits.getValue(BacklinkObjectKind.Annotation).objectId)
            assertEquals(PdfAnnotationKindDto.ParagraphHighlight, hits.getValue(BacklinkObjectKind.Annotation).annotationKind)
            assertEquals(1, hits.getValue(BacklinkObjectKind.InkPage).strokeCount)
            val anchored = client.listMaterialBacklinks(backlinks.copy(refId = citation.refId))
            assertEquals(hits.keys - BacklinkObjectKind.InkPage, anchored.items.map { it.objectKind }.toSet())
            assertTrue(client.getPageSnapshot(page.pageId).canvases.all { it.strokes.isEmpty() })
            assertTrue(File(session.renderPath).readBytes().contentEquals(original))
            StudyOutputs(page.pageId, material.materialId, excerpt, result.receipt)
        }

        openClient().use { client ->
            val session = client.openPdfReader(saved.materialId, saved.receipt.sourceHash)
            val overlay = client.getPdfPageOverlay(session.sessionId, 1)
            assertEquals("First ✎ with an edit", overlay.annotations.single().noteText)
            assertEquals(listOf("ink-2"), overlay.strokes.map { it.strokeId })
            assertEquals(saved.receipt, client.commitMaterialExcerpt(session.sessionId, "excerpt", saved.excerpt).receipt)
            assertEquals(saved.receipt.sourceRefIds.single(), client.getCardMaterialSources(
                saved.pageId, saved.receipt.cardIds.single(),
            ).single().refId)
            assertTrue(client.getPageSnapshot(saved.pageId).documents.any { it.docId == saved.receipt.docId })
        }
        assertTrue(pdf.readBytes().contentEquals(original))
    }

    @Test
    fun backlinksAndMultiSourceCardsRoundTripThroughUniFfi() {
        val pdf = workflowPdf(directory.resolve("backlinks.pdf"))
        openClient().use { client ->
            val owner = client.createPage("Lecture")
            val material = client.addPageMaterialLocalLink(
                owner.pageId, title = "Reading packet", fileName = pdf.name, fileExt = "pdf",
                fileSizeBytes = pdf.length(), localUriOrPath = pdf.absolutePath,
            )
            val session = client.openPdfReader(material.materialId)
            val first = client.createMaterialCitation(
                session.sessionId, "cite-first", CreateMaterialCitationRequest(PdfAnchorInput.Page(1)),
            )
            val second = client.createMaterialCitation(
                session.sessionId, "cite-second", CreateMaterialCitationRequest(PdfAnchorInput.Page(2)),
            )
            val other = client.createPage("Cross-page note", initialMarkdown = "汉🙂 ${first.markdownLink} ${first.markdownLink}")
            val card = client.createFlashcard(other.pageId, null, "Question", "Answer")
            val attached = client.attachCardMaterialSources(other.pageId, card.cardId, listOf(first.refId, second.refId))
            assertEquals(listOf(first.refId, second.refId), attached.map { it.refId })
            assertEquals(attached, client.getCardMaterialSources(other.pageId, card.cardId))
            assertTrue(attached.all {
                it.ownerPageId == owner.pageId && it.sourceHash == session.sourceHash &&
                    it.anchorKind == AnchorKindDto.Page && it.materialTitle == "Reading packet"
            })

            val request = ListMaterialBacklinksRequest(material.materialId, session.sourceHash, 1)
            val initial = client.listMaterialBacklinks(request)
            assertFalse(initial.indexRefreshPending)
            assertEquals(2, initial.items.size)
            val note = initial.items.single { it.objectKind == BacklinkObjectKind.Note }
            assertEquals(2, note.occurrenceCount)
            assertEquals(3, note.occurrences.first().charOffset)
            assertEquals("main", note.fromDocId)

            client.updatePageMeta(other.pageId, isPrivate = true)
            assertTrue(client.listMaterialBacklinks(request).items.isEmpty())
            assertEquals(0, client.listMaterialBacklinks(request).staleCount)
            assertEquals(2, client.listMaterialBacklinks(request.copy(includePrivate = true)).items.size)
            client.updatePageMeta(other.pageId, isPrivate = false)
            val split = client.applyLeechSplit(
                other.pageId, card.cardId,
                listOf(FlashcardDraftDto("Aspect one", "One"), FlashcardDraftDto("Aspect two", "Two")),
            )
            val cardQuery = request.copy(kind = BacklinkObjectKind.Flashcard)
            val splitBacklinks = client.listMaterialBacklinks(cardQuery)
            assertEquals(split.map { it.cardId }.toSet(), splitBacklinks.items.map { it.objectId }.toSet())
            split.forEach { assertEquals(attached, client.getCardMaterialSources(other.pageId, it.cardId)) }
            client.rebuildStudyIndex()
            assertEquals(splitBacklinks, client.listMaterialBacklinks(cardQuery))
            client.updatePageBody(other.pageId, "The source link was removed.")
            assertTrue(client.listMaterialBacklinks(request.copy(kind = BacklinkObjectKind.Note)).items.isEmpty())
        }
    }

    @Test
    fun offlineBlankRecallRoundTripAtlasAndCopyCanvasThroughUniFfi() {
        val pdf = workflowPdf(directory.resolve("recall-source.pdf"))
        val (pageId, materialId, sourceHash, attemptId) = openClient().use { client ->
            val page = client.createPage("TCP Study")
            val material = client.importPageMaterialFile(page.pageId, pdf.absolutePath)
            val session = client.openPdfReader(material.materialId)
            val read = client.readPdfPage(session.sessionId, 1)
            val paragraph = read.pageText.paragraphs.single()

            val started = client.startRecall(
                StartRecallRequestDto(
                    sessionId = session.sessionId,
                    scope = RecallScopeDto(pageRanges = listOf(PageRangeDto(1, 1))),
                    question = "Explain lecture source on page 2",
                    timerSeconds = 180,
                ),
            )
            assertEquals(RecallPhaseDto.Answering, started.phase)
            assertEquals(1, started.revision)

            // Reject empty reveal unless explicitly acknowledged
            assertEquals(
                "invalid_input",
                assertThrows(ReaderException::class.java) {
                    client.revealRecall(started.attemptId, RevealRecallRequestDto(started.revision, 5_000L, blankAcknowledged = false))
                }.code,
            )

            val savedText = client.saveRecallAnswer(
                started.attemptId,
                SaveRecallAnswerRequestDto(started.revision, answerText = "Sliding window advances on ACK.", elapsedMs = 4_000L),
            )
            // Optimistic concurrency conflict on stale revision
            assertEquals(
                "conflict",
                assertThrows(ReaderException::class.java) {
                    client.saveRecallAnswer(started.attemptId, SaveRecallAnswerRequestDto(started.revision, answerText = "stale"))
                }.code,
            )

            val withInk = client.appendRecallInk(
                started.attemptId,
                AppendRecallInkRequestDto(
                    expectedRevision = savedText.revision,
                    strokes = listOf(
                        PdfInkStrokeInput(
                            strokeId = "rk-s1",
                            brushKind = "pen",
                            colorArgb = 0xFF112233,
                            baseWidth = 3f,
                            coordVersion = 1,
                            points = listOf(PdfInkPoint(20f, 30f, 0.7f, 0), PdfInkPoint(120f, 80f, 0.8f, 16)),
                        ),
                        PdfInkStrokeInput(
                            strokeId = "rk-s2",
                            brushKind = "pen",
                            colorArgb = 0xFF112233,
                            baseWidth = 3f,
                            coordVersion = 1,
                            points = listOf(PdfInkPoint(200f, 200f, 0.7f, 0), PdfInkPoint(250f, 240f, 0.7f, 16)),
                        ),
                    ),
                ),
            )
            assertEquals(2, withInk.strokes.size)
            val afterErase = client.eraseRecallInk(
                started.attemptId,
                EraseRecallInkRequestDto(expectedRevision = withInk.revision, strokeIds = listOf("rk-s2")),
            )
            assertEquals(listOf("rk-s1"), afterErase.strokes.map { it.strokeId })

            // Reveal freezes answer
            val revealed = client.revealRecall(
                started.attemptId,
                RevealRecallRequestDto(expectedRevision = afterErase.revision, elapsedMs = 12_000L),
            )
            assertEquals(RecallPhaseDto.Revealed, revealed.phase)
            assertTrue(!revealed.answerHash.isNullOrBlank())
            assertEquals(
                "conflict",
                assertThrows(ReaderException::class.java) {
                    client.saveRecallAnswer(started.attemptId, SaveRecallAnswerRequestDto(revealed.revision, answerText = "mutate after reveal"))
                }.code,
            )

            val anchor = PdfAnchorInput.Paragraph(
                pageIndex = 1,
                paragraphId = paragraph.paragraphId,
                excerpt = paragraph.text,
                extractorVersion = read.extractorVersion,
                paragraphHash = read.paragraphHashes.getValue(paragraph.paragraphId),
            )
            val reviewed = client.updateRecallReview(
                started.attemptId,
                UpdateRecallReviewRequestDto(
                    expectedRevision = revealed.revision,
                    review = RecallReviewDraftDto(
                        findings = listOf(
                            RecallFindingDto(
                                findingId = "f-1",
                                kind = RecallFindingKindDto.Missing,
                                source = RecallFindingSourceDto.Manual,
                                evidencePageIndex = 1,
                                evidenceExcerpt = paragraph.text,
                                evidenceAnchor = anchor,
                                explanation = "Missed timeout retransmission condition.",
                                correction = "Retransmit after RTO expires.",
                                accepted = true,
                                cardDraft = RecallCardDraftDto(
                                    front = "When does TCP retransmit?",
                                    back = "When retransmission timeout expires.",
                                    selected = true,
                                ),
                            ),
                        ),
                        saveCorrectionDoc = true,
                        correctionDocTitle = "Page 2 Recall Corrections",
                        correctionDocBody = "Missed timeout retransmission.",
                    ),
                ),
            )
            assertEquals(RecallPhaseDto.Reviewing, reviewed.phase)

            val canvasCountBefore = client.getPageSnapshot(page.pageId).canvases.size
            val committed = client.commitRecallReview(
                started.attemptId,
                sessionId = session.sessionId,
                request = CommitRecallReviewRequestDto(expectedRevision = reviewed.revision),
            )
            assertFalse(committed.indexRefreshPending)
            assertEquals(1, committed.receipt.cardIds.size)
            assertTrue(!committed.receipt.docId.isNullOrBlank())
            // Idempotent repeat commit returns same receipt
            val recommitted = client.commitRecallReview(
                started.attemptId,
                sessionId = session.sessionId,
                request = CommitRecallReviewRequestDto(expectedRevision = reviewed.revision),
            )
            assertEquals(committed.receipt, recommitted.receipt)

            // No ReviewLog written & no normal page canvas polluted
            val snap = client.getPageSnapshot(page.pageId)
            val allCards = client.listAllCards()
            assertEquals(1, allCards.size)
            assertNull(allCards.single().lastReviewUtc)
            assertEquals(0, allCards.single().reps)
            assertEquals(canvasCountBefore, snap.canvases.size)

            // Similar card hint now finds the newly committed card
            val similar = client.listRecallSimilarCards(material.materialId, session.sourceHash, listOf(PageRangeDto(1, 1)))
            assertEquals(1, similar.size)
            assertEquals("When does TCP retransmit?", similar.single().front)

            client.closePdfReader(session.sessionId)
            client.flushDeltas()
            Quad(page.pageId, material.materialId, session.sourceHash, started.attemptId)
        }

        // Reopen Vault: verify persistence, Atlas stats, backlinks, copy-to-canvas, and tombstone delete
        openClient().use { client ->
            val loaded = client.loadRecall(attemptId, includeInk = true)
            assertEquals(RecallPhaseDto.Saved, loaded.phase)
            assertEquals("Sliding window advances on ACK.", loaded.answerText)
            assertEquals(listOf("rk-s1"), loaded.strokes.map { it.strokeId })

            val listed = client.listRecalls(ListRecallsRequestDto(materialId = materialId, sourceHash = sourceHash))
            assertEquals(1, listed.items.size)
            assertTrue(listed.items.single().isSavedInVault)

            val atlas = client.getMaterialAtlas(MaterialAtlasRequestDto(materialId = materialId, sourceHash = sourceHash, totalPages = 4))
            assertEquals(1, atlas.whole.recallCount)
            assertEquals(1, atlas.whole.adoptedMissingCount)
            assertEquals(1, atlas.whole.recallCreatedCardCount)
            assertEquals(false, atlas.whole.lastRecallAssisted)
            val page1 = atlas.pages.first { it.pageIndex == 1 }
            assertEquals(1, page1.recallCount)
            assertEquals(1, page1.adoptedMissingCount)
            assertEquals(1, page1.recallCreatedCardCount)

            val backlinks = client.listMaterialBacklinks(ListMaterialBacklinksRequest(materialId = materialId, sourceHash = sourceHash, pageIndex = 1))
            assertTrue(backlinks.items.any { it.objectKind == BacklinkObjectKind.Recall && it.objectId == attemptId })
            assertTrue(backlinks.items.any { it.objectKind == BacklinkObjectKind.Flashcard })

            // Copy ink to a standalone editable note canvas without mutating original recall
            val copiedCanvas = client.copyRecallInkToCanvas(pageId, attemptId, "Recall Ink Copy")
            assertEquals("Recall Ink Copy", copiedCanvas.title)
            val copiedStrokes = client.getCanvasStrokes(pageId, copiedCanvas.canvasId, -1000f, -1000f, 5000f, 5000f)
            assertEquals(1, copiedStrokes.size)
            client.eraseStrokesAt(pageId, copiedCanvas.canvasId, 70f, 55f, 100f)
            assertEquals(1, client.loadRecall(attemptId, includeInk = true).strokes.size)

            // Deleting recall record tombstones recall while keeping generated cards & correction note
            client.deleteRecallRecord(pageId, attemptId)
            val afterDelete = client.listRecalls(ListRecallsRequestDto(materialId = materialId, sourceHash = sourceHash))
            assertTrue(afterDelete.items.isEmpty())
            val snapAfter = client.getPageSnapshot(pageId)
            assertEquals(1, snapAfter.cards.count { !it.archived })
            assertTrue(snapAfter.documents.any { it.title == "Page 2 Recall Corrections" })
        }
    }

    private data class Quad<A, B, C, D>(val a: A, val b: B, val c: C, val d: D)
}
