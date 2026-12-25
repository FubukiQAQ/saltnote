package com.saltnote.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.*
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.unit.IntSize
import com.saltnote.bridge.*
import com.saltnote.ui.components.PageTransform
import com.saltnote.ui.components.SidebarAllMaterialsView
import com.saltnote.ui.components.alignedRegion
import com.saltnote.ui.components.clipStudyStroke
import com.saltnote.ui.i18n.AppLanguage
import com.saltnote.ui.i18n.LocalSaltStrings
import com.saltnote.ui.i18n.SaltV08BetaStrings
import com.saltnote.ui.i18n.stringsFor
import com.saltnote.ui.platform.copyTextToClipboard
import com.saltnote.ui.platform.readTextFromClipboard
import com.saltnote.ui.state.*
import com.saltnote.ui.theme.SaltNoteTheme
import org.apache.pdfbox.pdmodel.PDDocument
import org.apache.pdfbox.pdmodel.PDPage
import org.apache.pdfbox.pdmodel.PDPageContentStream
import org.apache.pdfbox.pdmodel.common.PDRectangle
import org.apache.pdfbox.pdmodel.font.PDType1Font
import org.apache.pdfbox.pdmodel.font.Standard14Fonts
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import java.awt.Toolkit
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean

@OptIn(ExperimentalTestApi::class)
class PdfAnnotationUiTest {
    private val strings = stringsFor(AppLanguage.En)
    private val labels = strings.v08BetaStrings

    @Test
    fun unicodeParagraphOffsetsUseScalarsAndComposeRanges() {
        val text = "A中😀\n日\n\n한🧂!"
        val offsets = listOf(0, 1, 2, 4, 5, 6, 7, 8, 9, 11, 12)
        for ((scalar, utf16) in offsets.withIndex()) {
            assertEquals(utf16, text.scalarToUtf16(scalar))
            assertEquals(scalar, text.utf16ToScalar(utf16))
        }
        assertEquals(-1, text.utf16ToScalar(3))
        assertEquals(-1, text.utf16ToScalar(10))
        assertEquals(-1, text.scalarToUtf16(11))
        assertEquals(-1, text.utf16ToScalar(-1))
        val first = PdfParagraph("a", "A中😀\n日", 0, 5)
        val second = PdfParagraph("b", "한🧂!", 7, 10)
        val parsed = PdfParagraphOffsets(listOf(first, second))
        assertEquals(TextRange(0, 6), parsed.range(first))
        assertEquals(TextRange(8, 12), parsed.range(second))
        assertEquals(second.text, parsed.textAt(second))
        assertNull(parsed.range(second.copy(charStart = 8)))
    }

    @Test
    fun pageCoordinatesRoundtripForRotationsAndInkClipsAtEdges() {
        val viewport = IntSize(647, 731)
        for (rotation in listOf(0, 90, 180, 270)) {
            val wide = rotation == 90 || rotation == 270
            val aspect = if (wide) 780f / 520 else 520f / 780
            val transform = PageTransform.fit(viewport, aspect, 2f, Offset(0.75f, 0.35f))
            val start = Offset(transform.logicalSize.width * 0.25f, transform.logicalSize.height * 0.2f)
            val end = Offset(transform.logicalSize.width * 0.57f, transform.logicalSize.height * 0.52f)
            val box = requireNotNull(transform.normalizedRect(transform.toViewport(start), transform.toViewport(end)))
            assertEquals(0.25f, box.x0, 0.0001f)
            assertEquals(0.2f, box.y0, 0.0001f)
            assertEquals(0.57f, box.x1, 0.0001f)
            assertEquals(0.52f, box.y1, 0.0001f)
            assertEquals(start.x, transform.toPage(transform.toViewport(box).topLeft).x, 0.001f)
            val geometry = PageGeometryDto(1, 520f, 780f, rotation, listOf(32f, 18f, 552f, 798f),
                transform.logicalSize.width, transform.logicalSize.height, aspect)
            val anchor = MaterialAnchorDetailDto(1, AnchorKindDto.Region, rect = box, geometry = geometry)
            assertEquals(box, alignedRegion(anchor, geometry))
            assertNull(alignedRegion(anchor, geometry.copy(rotationDeg = (rotation + 90) % 360)))
            assertNull(alignedRegion(anchor, geometry, "page_geometry_mismatch"))
            val zoom = transform.zoomTo(box, viewport, ReaderViewportPrefsDto(zoom = 2f))
            assertTrue(zoom.zoom > 2f)
            assertEquals(0.41f, zoom.centerX, 0.0001f)
            assertEquals(0.36f, zoom.centerY, 0.0001f)
        }
        fun sample(x: Float, y: Float) = StrokeSample(x, y, 0.5f, 5)
        val bounds = Rect(0f, 0f, 100f, 100f)
        assertTrue(clipStudyStroke(listOf(sample(-5f, 0f), sample(5f, 5f)), bounds).isEmpty())
        val paths = clipStudyStroke(listOf(sample(50f, 50f), sample(150f, 50f), sample(150f, 0f), sample(50f, 0f)), bounds)
        assertEquals(2, paths.size)
        assertEquals(sample(100f, 50f), paths[0].last())
        assertEquals(100f, paths[1].first().x)
        assertEquals(0f, paths[1].first().y)
    }

    @Test
    fun paragraphCitationExcerptAndCardPersistWithoutChangingOpenDocument() = withWorkflowVault { vault ->
        vault.open().use { native ->
            val source = vault.book("annotations.pdf")
            val item = native.addBook(source)
            val sourceBytes = source.readBytes()
            val wrapped = object : SaltNoteClient by native {
                override fun commitMaterialExcerpt(
                    sessionId: String, operationId: String, request: CommitMaterialExcerptRequest, recheckStagedPath: String?,
                ) = native.commitMaterialExcerpt(sessionId, operationId, request, recheckStagedPath).copy(indexRefreshPending = true)
            }
            vault.withState(wrapped) {
                val app = this
                onAppThread { openPage(item.material.pageId) }
                awaitState { activePage?.meta?.pageId == item.material.pageId }
                val doc = onAppThread { activeDocId }
                onAppThread { openMaterial(item) }
                val clipboard = runCatching {
                    if (java.awt.GraphicsEnvironment.isHeadless()) null else Toolkit.getDefaultToolkit().systemClipboard
                }.getOrNull()
                val original = clipboard?.let { runCatching { it.getContents(null) }.getOrNull() }
                val originalFallback = if (clipboard == null) readTextFromClipboard() else null
                try {
                    runDesktopComposeUiTest(width = 1280, height = 800) {
                        setContent { Reader(app) }
                        awaitPage(app)
                        onNodeWithContentDescription(labels.text).performClick()
                        val paragraph = onNodeWithTag("pdf-paragraph-p1_b1")
                        paragraph.performClick().assertIsSelected()
                        action(labels.highlightParagraph).performClick()
                        waitUntil(timeoutMillis = 8_000) { app.materialStudyState.reader?.edits?.overlay?.highlightCount == 1 }
                        onNodeWithTag("pdf-highlight-count").assertTextEquals(labels.highlightCount.replace("{count}", "1"))
                        onNodeWithText(labels.localLinkSync).assertIsDisplayed()
                        action(labels.copyCitation).performClick()
                        waitUntil(timeoutMillis = 8_000) { app.materialStudyState.reader?.edits?.notice == PdfEditNotice.CitationCopied }
                        val citation = requireNotNull(readTextFromClipboard())
                        val match = Regex("""\[p\.1]\(salt-material://${item.material.materialId}\?ref=([a-zA-Z0-9_-]+)\)""").matchEntire(citation)
                        assertNotNull(match, citation)
                        val ref = native.resolveMaterialSource(item.material.materialId, match!!.groupValues[1])
                        assertEquals("p1_b1", ref.paragraphId)

                        runOnIdle { app.onBodyMarkdownEdited("Editor draft · keep me") }
                        action(labels.saveExcerpt).performScrollTo().performClick()
                        onNodeWithTag("pdf-draft-first").performTextReplacement("My excerpt")
                        onNodeWithTag("pdf-draft-second").performTextReplacement("## Details\n\nEdited Markdown")
                        onNodeWithText(labels.save).performClick()
                        waitUntil(timeoutMillis = 8_000) { app.activePage?.documents?.any { it.title == "My excerpt" } == true }
                        val saved = native.getPageSnapshot(item.material.pageId).documents.single { it.title == "My excerpt" }
                        assertNotEquals(doc, saved.docId)
                        assertTrue(saved.bodyMarkdown.startsWith("[p.1](salt-material://"))
                        assertTrue(saved.bodyMarkdown.endsWith("## Details\n\nEdited Markdown"))
                        assertEquals("Editor draft · keep me", app.editableBody)
                        assertEquals(doc, app.activeDocId)
                        onNodeWithText(labels.indexRefreshPending).assertIsDisplayed()

                        action(labels.createFlashcard).performScrollTo().performClick()
                        onNodeWithTag("pdf-draft-first").performTextReplacement("Question")
                        onNodeWithTag("pdf-draft-second").performTextReplacement("Answer")
                        onNodeWithText(labels.save).performClick()
                        waitUntil(timeoutMillis = 8_000) { app.materialStudyState.reader?.edits?.draft == null }
                        val snapshot = native.getPageSnapshot(item.material.pageId)
                        assertTrue(snapshot.cards.any { it.front == "Question" && it.back == "Answer" })
                        assertEquals(1, native.getMaterialLinkedCounts(item.material.materialId).cardCount)

                        runOnIdle { app.closePdfReader() }
                        waitUntil(timeoutMillis = 8_000) { app.materialStudyState.reader == null }
                        runOnIdle { app.openMaterial(item) }
                        awaitPage(app)
                        onNodeWithTag("pdf-highlight-count").assertIsDisplayed()
                        onNodeWithTag("pdf-highlight-count").performClick()
                        waitUntil(timeoutMillis = 8_000) { app.materialStudyState.reader?.pageText != null }
                        paragraph.performClick()
                        action(labels.highlightParagraph).assertDoesNotExist()
                        onNodeWithContentDescription(labels.annotations).performClick()
                        val annotation = requireNotNull(app.materialStudyState.reader?.edits?.annotations?.single())
                        onNodeWithTag("pdf-annotation-${annotation.annotationId}").performClick()
                        paragraph.assertIsSelected()
                    }
                } finally {
                    if (clipboard != null && original != null) {
                        runCatching { clipboard.setContents(original, null) }
                    } else if (clipboard == null && originalFallback != null) {
                        copyTextToClipboard(originalFallback)
                    }
                }
                assertArrayEquals(sourceBytes, source.readBytes())
            }
        }
    }

    @Test
    fun rotatedCropBoxesDrawAndZoomAndMismatchedGeometryHidesTheOverlay() = withWorkflowVault { vault ->
        vault.open().use { native ->
            val item = native.addBook(vault.book("rotation.pdf", listOf(0, 90, 180, 270)))
            val hide = AtomicBoolean(false)
            val wrapped = object : SaltNoteClient by native {
                override fun getPdfPageOverlay(sessionId: String, pageIndex: Int): PdfPageOverlayDto {
                    val result = native.getPdfPageOverlay(sessionId, pageIndex)
                    return if (!hide.get()) result else result.copy(annotations = result.annotations.map {
                        val detail = it.anchorDetail
                        it.copy(anchorDetail = detail?.copy(geometry = detail.geometry?.copy(rotationDeg = 0)))
                    })
                }
                override fun resolveMaterialSource(materialId: String, refId: String, stagedLocalPath: String?) =
                    native.resolveMaterialSource(materialId, refId, stagedLocalPath).copy(anchorFallbackReason = "page_geometry_mismatch")
            }
            vault.withState(wrapped) {
                val app = this
                onAppThread { openMaterial(item) }
                runDesktopComposeUiTest(width = 720, height = 820) {
                    setContent { Reader(app) }
                    for (page in 0..3) {
                        awaitPage(app, page)
                        onNodeWithContentDescription(labels.regionTool).performClick()
                        onNodeWithTag("pdf-region-input").performTouchInput {
                            swipe(center - Offset(55f, 32f), center + Offset(53f, 42f), 260)
                        }
                        waitUntil(timeoutMillis = 8_000) { app.materialStudyState.reader?.edits?.annotations?.size == 1 }
                        val mark = app.materialStudyState.reader!!.edits.annotations.single()
                        val detail = requireNotNull(mark.anchorDetail)
                        assertEquals(page * 90, detail.geometry?.rotationDeg)
                        val rect = requireNotNull(detail.rect)
                        assertTrue(rect.x0 < 0.5f && rect.x1 > 0.5f)
                        onNodeWithTag("pdf-region-${mark.annotationId}").performClick()
                        waitUntil(timeoutMillis = 8_000) { app.materialStudyState.reader!!.viewport.zoom > 1f }
                        if (page < 3) onNodeWithContentDescription(labels.nextPage).performClick()
                    }
                    val mark = app.materialStudyState.reader!!.edits.annotations.single()
                    runOnIdle { app.materialStudyState.reader!!.edits.updateAnnotation(mark, mark.colorArgb, "Region note survives fallback") }
                    waitUntil(timeoutMillis = 8_000) { app.materialStudyState.reader!!.edits.annotations.single().noteText.isNotEmpty() }
                    runOnIdle { app.closePdfReader(); hide.set(true) }
                    waitUntil(timeoutMillis = 8_000) { app.materialStudyState.reader == null }
                    runOnIdle { app.openMaterial(item) }
                    awaitPage(app, 3)
                    onNodeWithTag("pdf-region-${mark.annotationId}").assertDoesNotExist()
                    onNodeWithContentDescription(labels.annotations).performClick()
                    onNodeWithTag("pdf-annotation-${mark.annotationId}").performClick()
                    onNodeWithText(labels.anchorFallback).assertIsDisplayed()
                    runOnIdle { app.closePdfReader() }
                    waitUntil(timeoutMillis = 8_000) { app.materialStudyState.reader == null }
                    runOnIdle { app.openMaterialLink("salt-material://${item.material.materialId}?ref=${mark.refId}") }
                    waitUntil(timeoutMillis = 8_000) { app.pdfWorkflowState.sourcePreview.bitmaps[3] != null }
                    onNodeWithTag("pdf-preview-region").assertDoesNotExist()
                    onNodeWithText(labels.anchorFallback).assertIsDisplayed()
                    onNodeWithText("Region note survives fallback").assertIsDisplayed()
                }
            }
        }
    }

    @Test
    fun stickyNotesEditDeleteRestoreAndRespectTextFieldUndo() = withWorkflowVault { vault ->
        vault.open().use { native ->
            val item = native.addBook(vault.book("notes.pdf"))
            val edits = CopyOnWriteArrayList<ApplyPdfAnnotationRequest>()
            val wrapped = object : SaltNoteClient by native {
                override fun applyPdfAnnotation(
                    sessionId: String, pageIndex: Int, operationId: String, request: ApplyPdfAnnotationRequest,
                ) = native.applyPdfAnnotation(sessionId, pageIndex, operationId, request).also { edits.add(request) }
            }
            vault.withState(wrapped) {
                val app = this
                onAppThread { openMaterial(item) }
                runDesktopComposeUiTest(width = 360, height = 820) {
                    setContent { Reader(app, compact = true) }
                    awaitPage(app)
                    onNodeWithTag("pdf-annotation-dock").assertIsDisplayed()
                    onNodeWithContentDescription(labels.stickyTool).performClick()
                    onNode(hasText(labels.addSticky) and hasAnyAncestor(hasTestTag("pdf-annotation-dock")))
                        .performScrollTo().performClick()
                    onNodeWithTag("pdf-note-input").performTextReplacement("Check the proof")
                    onNodeWithText(labels.save).performClick()
                    waitUntil(timeoutMillis = 8_000) { app.materialStudyState.reader!!.edits.annotations.size == 1 }
                    val id = app.materialStudyState.reader!!.edits.annotations.single().annotationId
                    action(labels.editAnnotation).performScrollTo().performClick()
                    onNodeWithTag("pdf-note-input").performTextReplacement("Proof verified")
                    onNode(hasText(labels.annotationColor) and hasAnyAncestor(hasTestTag("pdf-note-dialog"))).performClick()
                    onNodeWithText(labels.colorBlue).performClick()
                    onNodeWithText(labels.save).performClick()
                    waitUntil(timeoutMillis = 8_000) { app.materialStudyState.reader!!.edits.annotations.singleOrNull()?.noteText == "Proof verified" }
                    assertEquals(0xFF2256A2L, app.materialStudyState.reader!!.edits.annotations.single().colorArgb)

                    action(labels.deleteAnnotation).performScrollTo().performClick()
                    waitUntil(timeoutMillis = 8_000) { app.materialStudyState.reader!!.edits.annotations.isEmpty() }
                    onNodeWithContentDescription(labels.search).performClick()
                    val input = onNode(hasSetTextAction() and hasAnyAncestor(hasTestTag("pdf-reader-search")))
                    input.performClick().performTextInput("proof")
                    input.assertIsFocused().performKeyInput {
                        keyDown(Key.CtrlLeft); pressKey(Key.Z); keyUp(Key.CtrlLeft)
                    }
                    assertEquals(3, edits.size)
                    assertTrue(app.materialStudyState.reader!!.edits.annotations.isEmpty())

                    onNode(hasContentDescription(labels.close) and hasAnyAncestor(hasTestTag("pdf-reader-sheet"))).performClick()
                    onNodeWithTag("pdf-reader").performKeyInput {
                        keyDown(Key.CtrlLeft); pressKey(Key.Z); keyUp(Key.CtrlLeft)
                    }
                    waitUntil(timeoutMillis = 8_000) { app.materialStudyState.reader!!.edits.annotations.isNotEmpty() }
                    val restored = app.materialStudyState.reader!!.edits.annotations.single()
                    assertNotEquals(id, restored.annotationId)
                    assertEquals("Proof verified", restored.noteText)
                    assertEquals(id, (edits.last() as ApplyPdfAnnotationRequest.RestoreAsCopy).fromAnnotationId)
                    onNodeWithContentDescription(labels.redo).performClick()
                    waitUntil(timeoutMillis = 8_000) { app.materialStudyState.reader!!.edits.annotations.isEmpty() }
                    assertEquals(restored.annotationId, (edits.last() as ApplyPdfAnnotationRequest.Delete).annotationId)
                }
            }
        }
    }

    @Test
    fun inkBatchesRetriesTheSameOperationAndFlushesBeforePageChange() = withWorkflowVault { vault ->
        vault.open().use { native ->
            val item = native.addBook(vault.book("ink.pdf", listOf(0, 0)))
            val calls = CopyOnWriteArrayList<Pair<String, List<PdfInkStrokeInput>>>()
            val fail = AtomicBoolean(true)
            val loseReceipt = AtomicBoolean(false)
            val wrapped = object : SaltNoteClient by native {
                override fun appendPdfInk(sessionId: String, pageIndex: Int, operationId: String, strokes: List<PdfInkStrokeInput>): StudyCommitReceipt {
                    calls.add(operationId to strokes)
                    if (fail.get()) error("Injected WAL failure")
                    val receipt = native.appendPdfInk(sessionId, pageIndex, operationId, strokes)
                    if (loseReceipt.compareAndSet(true, false)) error("Injected lost response after WAL commit")
                    return receipt
                }
            }
            vault.withState(wrapped) {
                val app = this
                onAppThread { openMaterial(item) }
                runDesktopComposeUiTest(width = 720, height = 800) {
                    setContent { Reader(app) }
                    awaitPage(app)
                    onNodeWithContentDescription(labels.penTool).performClick()
                    val ink = onNodeWithTag("pdf-study-ink")
                    ink.performTouchInput {
                        swipe(center - Offset(30f, 12f), center + Offset(30f, 12f), 130)
                        swipe(center - Offset(22f, 0f), center + Offset(22f, 0f), 120)
                    }
                    onNodeWithTag("pdf-ink-status").assertTextEquals(labels.saving)
                    waitUntil(timeoutMillis = 8_000) { app.materialStudyState.reader!!.edits.saveStatus == InkSaveStatus.Retry }
                    val original = calls.first()
                    assertEquals(2, original.second.size)
                    val reader = app.materialStudyState.reader!!
                    assertEquals(2, reader.edits.visibleInk.size)
                    onNodeWithTag("pdf-ink-status").assertTextEquals(labels.retry)
                    onNodeWithContentDescription(labels.nextPage).performClick()
                    waitUntil(timeoutMillis = 8_000) { reader.edits.navigationBlocked }
                    onNodeWithText(labels.pendingInk).assertIsDisplayed()
                    assertEquals(0, reader.pageIndex)
                    onNodeWithText(labels.stayHere).performClick()
                    fail.set(false)
                    loseReceipt.set(true)
                    val attempts = calls.size
                    onNodeWithTag("pdf-ink-status").performClick()
                    waitUntil(timeoutMillis = 8_000) { calls.size > attempts && reader.edits.saveStatus == InkSaveStatus.Retry }
                    assertEquals(2, reader.edits.visibleInk.size)
                    assertEquals(1, native.getMaterialLinkedCounts(item.material.materialId).inkPageCount)
                    onNodeWithTag("pdf-ink-status").performClick()
                    waitUntil(timeoutMillis = 8_000) { reader.edits.saveStatus == InkSaveStatus.Saved }
                    onNodeWithTag("pdf-ink-status").assertTextEquals(labels.saved)
                    assertTrue(calls.all { it == original })
                    val erased = reader.edits.visibleInk.map { it.strokeId }
                    onNodeWithContentDescription(labels.eraserTool).performClick()
                    ink.performTouchInput { swipe(center - Offset(5f, 25f), center + Offset(5f, 25f), 160) }
                    waitUntil(timeoutMillis = 8_000) { reader.edits.visibleInk.isEmpty() }
                    onNodeWithContentDescription(labels.undo).performClick()
                    waitUntil(timeoutMillis = 8_000) { reader.edits.visibleInk.size == 2 }
                    assertTrue(reader.edits.visibleInk.none { it.strokeId in erased })
                    onNodeWithContentDescription(labels.nextPage).performClick()
                    awaitPage(app, 1)
                    assertTrue(reader.edits.visibleInk.isEmpty())
                    onNodeWithContentDescription(labels.previousPage).performClick()
                    awaitPage(app)
                    assertEquals(2, reader.edits.visibleInk.size)
                    assertTrue(native.getCanvasStrokes(item.material.pageId, "main", 0f, 0f, 1600f, 1600f).isEmpty())
                }
            }
        }
    }

    @Test
    fun stylusOnlyTouchDoesNotDrawAndVaultSwitchWaitsForInk() = withWorkflowVault { vault ->
        vault.open().use { native ->
            val item = native.addBook(vault.book("stylus.pdf"))
            val fail = AtomicBoolean(true)
            val wrapped = object : SaltNoteClient by native {
                override fun appendPdfInk(
                    sessionId: String, pageIndex: Int, operationId: String, strokes: List<PdfInkStrokeInput>,
                ): StudyCommitReceipt {
                    if (fail.get()) error("Injected Vault write failure")
                    return native.appendPdfInk(sessionId, pageIndex, operationId, strokes)
                }
            }
            var swapped: SaltNoteClient? = null
            try {
                vault.withState(wrapped) {
                    val app = this
                    val next = vault.directory.resolve("next-vault").absolutePath
                    onAppThread { openMaterial(item) }
                    runDesktopComposeUiTest(width = 720, height = 800) {
                        setContent { Reader(app) }
                        awaitPage(app)
                        runOnIdle { app.stylusOnlyMode = true }
                        onNodeWithContentDescription(labels.penTool).performClick()
                        val ink = onNodeWithTag("pdf-study-ink")
                        ink.performTouchInput { swipe(center - Offset(25f, 0f), center + Offset(25f, 0f)) }
                        assertEquals(InkSaveStatus.Saved, app.materialStudyState.reader!!.edits.saveStatus)
                        assertTrue(app.materialStudyState.reader!!.edits.visibleInk.isEmpty())
                        runOnIdle { app.stylusOnlyMode = false }
                        ink.performTouchInput { swipe(center - Offset(25f, 0f), center + Offset(25f, 0f)) }
                        waitUntil(timeoutMillis = 8_000) { app.materialStudyState.reader!!.edits.saveStatus == InkSaveStatus.Retry }
                        runOnIdle { app.requestSwitchVaultDirectory(next) {} }
                        waitUntil(timeoutMillis = 8_000) { app.materialStudyState.reader!!.edits.navigationBlocked }
                        onNodeWithText(labels.pendingInk).assertIsDisplayed()
                        assertEquals(native.vaultPath, app.client.vaultPath)
                        fail.set(false)
                        onNode(hasText(labels.retry) and hasAnyAncestor(hasTestTag("pdf-pending-writes"))).performClick()
                        waitUntil(timeoutMillis = 8_000) { app.client.vaultPath == next && app.materialStudyState.reader == null }
                    }
                    swapped = app.client
                    vault.open().use { reopened ->
                        val session = reopened.openPdfReader(item.material.materialId)
                        assertEquals(1, reopened.getPdfPageOverlay(session.sessionId, 0).strokes.size)
                        reopened.closePdfReader(session.sessionId)
                    }
                }
            } finally {
                swapped?.close()
            }
        }
    }

    @Test
    fun versionChangePreservesDraftAndAllMaterialsShowsRealCounts() = withWorkflowVault { vault ->
        vault.open().use { native ->
            val pdf = vault.book("live.pdf")
            val original = pdf.readBytes()
            val item = native.addBook(pdf)
            vault.withState(native) {
                val app = this
                onAppThread { openMaterial(item) }
                runDesktopComposeUiTest(width = 1280, height = 800) {
                    setContent {
                        CompositionLocalProvider(LocalSaltStrings provides strings) {
                            SaltNoteTheme {
                                Box(Modifier.fillMaxSize()) {
                                    SidebarAllMaterialsView(
                                        app.allMaterials.toList(), app::openMaterial, app::openMaterialWithOtherApp, {},
                                        app::openPdfWorkflowForMaterial, emptySet(), Modifier.fillMaxSize(), materialState = app,
                                    )
                                    MaterialStudyHost(app, compact = false)
                                }
                            }
                        }
                    }
                    awaitPage(app)
                    onNodeWithContentDescription(labels.text).performClick()
                    onNodeWithTag("pdf-paragraph-p1_b0").performClick()
                    action(labels.highlightParagraph).performClick()
                    waitUntil(timeoutMillis = 8_000) { app.materialStudyState.reader?.edits?.annotations?.size == 1 }
                    action(labels.saveExcerpt).performScrollTo().performClick()
                    onNodeWithTag("pdf-draft-first").performTextReplacement("Recovered draft")
                    onNodeWithTag("pdf-draft-second").performTextReplacement("Original wording")
                    vault.book("live.pdf", listOf(0, 90))
                    onNodeWithText(labels.save).performClick()
                    waitUntil(timeoutMillis = 8_000) { app.materialStudyState.reader?.edits?.sourceIssue == ReaderIssue.VersionChanged }
                    onNodeWithText(labels.sourceDraftRecovery).assertIsDisplayed()
                    assertEquals("Original wording", app.materialStudyState.reader?.edits?.draft?.second)
                    assertTrue(native.getPageSnapshot(item.material.pageId).documents.none { it.title == "Recovered draft" })
                    pdf.writeBytes(original)
                    onNodeWithText(labels.save).performClick()
                    waitUntil(timeoutMillis = 8_000) { app.materialStudyState.reader?.edits?.draft == null }
                    runOnIdle { app.closePdfReader() }
                    waitUntil(timeoutMillis = 8_000) { app.materialStudyState.reader == null }

                    onNodeWithText(strings.v05BetaStrings.deleteMaterialAction).performClick()
                    waitUntil(timeoutMillis = 8_000) { onAllNodes(hasTestTag("material-linked-counts")).fetchSemanticsNodes().isNotEmpty() }
                    onNodeWithTag("material-linked-counts").assertTextEquals(
                        "Linked notes 1 · Flashcards 0 · Annotations 1 · Ink pages 0 · Recalls 0",
                    )
                    onNodeWithText(labels.deleteLinkedWarning).assertIsDisplayed()
                    onNodeWithText(strings.confirmDelete).performClick()
                    waitUntil(timeoutMillis = 8_000) { app.allMaterials.isEmpty() }
                    assertTrue(native.getPageSnapshot(item.material.pageId).documents.any { it.title == "Recovered draft" })
                }
            }
        }
    }

    @Test
    fun everyLocaleIncludesReaderAndDeleteCopy() {
        val packs = AppLanguage.entries.filterNot { it == AppLanguage.System }.map { stringsFor(it).v08BetaStrings }
        assertEquals(5, packs.size)
        for (field in SaltV08BetaStrings::class.java.declaredFields.filter { it.type == String::class.java }) {
            field.isAccessible = true
            assertTrue(packs.all { (field.get(it) as String).isNotBlank() }, field.name)
        }
        assertEquals(5, packs.map { it.localLinkSync }.distinct().size)
        for (pack in packs) {
            assertTrue("{count}" in pack.highlightCount)
            assertTrue(listOf("{notes}", "{cards}", "{annotations}", "{ink}", "{recalls}").all { it in pack.linkedCounts })
        }
    }

    @Composable
    private fun Reader(app: SaltAppState, compact: Boolean = false) {
        CompositionLocalProvider(LocalSaltStrings provides strings) {
            SaltNoteTheme { MaterialStudyHost(app, compact) }
        }
    }

    private fun ComposeUiTest.awaitPage(app: SaltAppState, page: Int = 0) {
        waitUntil(timeoutMillis = 8_000) {
            app.materialStudyState.reader?.let { it.pageIndex == page && it.edits.overlay != null && it.renderedPage != null } == true
        }
    }

    private fun ComposeUiTest.action(label: String) =
        onNode(hasText(label) and hasAnyAncestor(hasTestTag("pdf-selection-actions")))

    private fun WorkflowVault.book(name: String, rotations: List<Int> = listOf(0)): File =
        directory.resolve(name).also { file ->
            PDDocument().use { pdf ->
                rotations.forEachIndexed { index, rotation ->
                    val page = PDPage().apply {
                        this.rotation = rotation
                        cropBox = PDRectangle(30f, 24f, 520f, 720f)
                    }
                    pdf.addPage(page)
                    PDPageContentStream(pdf, page).use { content ->
                        for ((row, text) in listOf("First paragraph on page ${index + 1}.", "Second paragraph on page ${index + 1}.").withIndex()) {
                            content.beginText()
                            content.setFont(PDType1Font(Standard14Fonts.FontName.HELVETICA), 14f)
                            content.newLineAtOffset(55f, 670f - row * 120)
                            content.showText(text)
                            content.endText()
                        }
                    }
                }
                pdf.save(file)
            }
        }

    private fun SaltNoteClient.addBook(file: File): MaterialItemViewDto {
        val page = createPage("Annotation notebook")
        val material = addPageMaterialLocalLink(page.pageId, "Course PDF", file.name, "pdf",
            fileSizeBytes = file.length(), localUriOrPath = file.absolutePath)
        return listPageMaterials(page.pageId).single { it.material.materialId == material.materialId }
    }
}
