package com.saltnote.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.runDesktopComposeUiTest
import com.saltnote.bridge.MaterialItemViewDto
import com.saltnote.bridge.MaterialSourceRef
import com.saltnote.bridge.MaterialSourceStatus
import com.saltnote.bridge.PdfSearchHitDto
import com.saltnote.bridge.PdfSearchProgressDto
import com.saltnote.bridge.PdfSearchResultDto
import com.saltnote.bridge.ReaderPrefsDto
import com.saltnote.bridge.ReaderSessionDto
import com.saltnote.bridge.ResolvedMaterialSource
import com.saltnote.bridge.SaltNoteClient
import com.saltnote.bridge.StudyProgressListener
import com.saltnote.ui.components.LocalOnOpenMaterial
import com.saltnote.ui.components.MarkdownContent
import com.saltnote.ui.components.PageMaterialsView
import com.saltnote.ui.components.SidebarAllMaterialsView
import com.saltnote.ui.i18n.AppLanguage
import com.saltnote.ui.i18n.LocalSaltStrings
import com.saltnote.ui.i18n.SaltV08BetaStrings
import com.saltnote.ui.i18n.stringsFor
import com.saltnote.ui.platform.openPdfRenderSession
import com.saltnote.ui.state.ReaderIssue
import com.saltnote.ui.state.WindowTier
import com.saltnote.ui.theme.SaltNoteTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.apache.pdfbox.pdmodel.PDDocument
import org.apache.pdfbox.pdmodel.PDPage
import org.apache.pdfbox.pdmodel.PDPageContentStream
import org.apache.pdfbox.pdmodel.font.PDType1Font
import org.apache.pdfbox.pdmodel.font.Standard14Fonts
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

@OptIn(ExperimentalTestApi::class)
class PdfReaderUiTest {
    private val strings = stringsFor(AppLanguage.En)
    private val labels = strings.v08BetaStrings

    @Test
    fun opensFromBothMaterialListsAndMarkdownWithoutCreatingRuns() = withWorkflowVault { vault ->
        vault.open().use { client ->
            val item = client.addPdf(vault.pdf("lecture.pdf", 4), "Reader fixture")
            vault.withState(client) {
                val state = this
                onAppThread { openPage(item.material.pageId) }
                awaitState { pageMaterials.isNotEmpty() }
                val entry = mutableStateOf(0)
                runDesktopComposeUiTest(width = 1280, height = 800) {
                    setContent {
                        CompositionLocalProvider(LocalSaltStrings provides strings, LocalOnOpenMaterial provides state::openMaterialLink) {
                            SaltNoteTheme {
                                Box(Modifier.fillMaxSize()) {
                                    when (entry.value) {
                                        0 -> PageMaterialsView(state, WindowTier.Expanded)
                                        1 -> SidebarAllMaterialsView(
                                            state.allMaterials.toList(), state::openMaterial, state::openMaterialWithOtherApp,
                                            {}, state::openPdfWorkflowForMaterial, emptySet(), Modifier.fillMaxSize(),
                                        )
                                        else -> MarkdownContent("[Read lecture](salt-material://${item.material.materialId})")
                                    }
                                    MaterialStudyHost(state, compact = false)
                                }
                            }
                        }
                    }
                    onNodeWithContentDescription(labels.openExternal).assertIsDisplayed()
                    onNodeWithText("Reader fixture").performClick()
                    waitUntil(timeoutMillis = 8_000) { state.materialStudyState.reader?.canPosition == true }
                    onNodeWithTag("pdf-page-counter").assertIsDisplayed()
                    onNodeWithContentDescription(labels.nextPage).performClick()
                    onNodeWithText("2 / 4").assertIsDisplayed()
                    onNode(hasTagAncestor("pdf-reader") and androidx.compose.ui.test.hasContentDescription(labels.openExternal))
                        .assertIsDisplayed()
                    onNodeWithContentDescription(labels.back).performClick() // close the expanded rail
                    onNodeWithContentDescription(labels.back).performClick()
                    waitUntil(timeoutMillis = 8_000) { state.materialStudyState.reader == null }
                    runOnIdle { entry.value = 1 }
                    onNodeWithText(labels.openExternal).assertIsDisplayed()
                    onNodeWithText("Reader fixture").performClick()
                    waitUntil(timeoutMillis = 8_000) { state.materialStudyState.reader?.canPosition == true }
                    onNodeWithText("2 / 4").assertIsDisplayed()
                    onNodeWithContentDescription(labels.back).performClick()
                    onNodeWithContentDescription(labels.back).performClick()
                    runOnIdle { entry.value = 2 }
                    onNodeWithText("Read lecture").performTouchInput { click(Offset(35f, height / 2f)) }
                    waitUntil(timeoutMillis = 8_000) { state.materialStudyState.reader?.canPosition == true }
                    onNodeWithText("2 / 4").assertIsDisplayed()
                    runOnIdle { state.closePdfReader() }
                }
                onAppThread { materialStudyState.close() }?.join()
                assertTrue(client.listWorkflowRuns().isEmpty())
            }
        }
    }

    @Test
    fun jumpBookmarksRangesAndBatchedSearchWorkOnScannedAndTextPages() = withWorkflowVault { vault ->
        vault.open().use { client ->
            val item = client.addPdf(vault.pdf("search.pdf", 63, textPages = setOf(0, 62)))
            val started = CountDownLatch(1)
            val cancelled = CountDownLatch(1)
            val wrapped = object : SaltNoteClient by client {
                override fun searchPdfText(
                    sessionId: String, requestId: String, query: String,
                    currentPageIndex: Int?, startPageIndex: Int?, listener: StudyProgressListener,
                ): PdfSearchResultDto {
                    if (query != "hold") return client.searchPdfText(sessionId, requestId, query, currentPageIndex, startPageIndex, listener)
                    started.countDown()
                    check(cancelled.await(8, TimeUnit.SECONDS))
                    listener.onSearchProgress(requestId, PdfSearchProgressDto(0, 99, 99, 1, 0, 0))
                    return PdfSearchResultDto(sessionId, listOf(PdfSearchHitDto(0, "late", 0, "Late result")), 99, emptyList(), emptyList(), null)
                }

                override fun cancelStudyTask(requestId: String) {
                    cancelled.countDown()
                    client.cancelStudyTask(requestId)
                }
            }
            vault.withState(wrapped) {
                val state = this
                onAppThread { openMaterial(item) }
                awaitState { materialStudyState.reader?.canPosition == true }
                val reader = onAppThread { requireNotNull(materialStudyState.reader) }
                runDesktopComposeUiTest(width = 720, height = 900) {
                    setContent {
                        CompositionLocalProvider(LocalSaltStrings provides strings) {
                            SaltNoteTheme { MaterialStudyHost(state, compact = false) }
                        }
                    }
                    onNodeWithTag("pdf-page-counter").performClick()
                    onNode(hasSetTextAction()).performTextReplacement("3")
                    onNodeWithText(labels.go).performClick()
                    onNodeWithText("3 / 63").assertIsDisplayed()
                    onNodeWithContentDescription(labels.addBookmark).performClick()
                    onNodeWithContentDescription(labels.removeBookmark).assertIsDisplayed()
                    onNodeWithContentDescription(labels.text).performClick()
                    waitUntil(timeoutMillis = 8_000) { reader.textIssue == ReaderIssue.NoTextLayer && reader.renderedPage != null }
                    onNodeWithText(labels.noTextLayer).assertIsDisplayed()
                    onNodeWithContentDescription(labels.pages).performClick()
                    onNodeWithText(labels.bookmarks).performClick()
                    onNodeWithText(labels.pageLabel.replace("{page}", "3")).assertIsDisplayed()
                    onNodeWithContentDescription(labels.saveRange).performClick()
                    onNode(hasSetTextAction() and hasText(labels.rangeName)).performTextReplacement("Chapter")
                    onNode(hasSetTextAction() and hasText(labels.lastPage)).performTextReplacement("5")
                    onNode(hasText(labels.saveRange) and hasClickAction()).performClick()
                    onNodeWithText("Chapter · 3-5").assertIsDisplayed()

                    onNodeWithContentDescription(labels.search).performClick()
                    val input = onNode(hasSetTextAction() and hasTagAncestor("pdf-reader-search"))
                    input.performTextReplacement("Marker")
                    onNodeWithText(labels.search).performClick()
                    waitUntil(timeoutMillis = 8_000) { !reader.searching && reader.nextPageIndex != null }
                    assertEquals(listOf(0), reader.hits.map { it.pageIndex }.distinct())
                    assertTrue(2 in reader.unextractablePages)
                    onNodeWithText(labels.pagesSearched.replace("{count}", "60")).assertIsDisplayed()
                    onNodeWithText(labels.unextractablePages.substringBefore("{pages}"), substring = true).assertIsDisplayed()
                    onNodeWithText(labels.continueSearch).performClick()
                    waitUntil(timeoutMillis = 8_000) { !reader.searching && reader.nextPageIndex == null }
                    assertEquals(listOf(0, 62), reader.hits.map { it.pageIndex }.distinct())
                    assertEquals(63, reader.pagesSearched)
                    onNodeWithText("Marker on page 63.", substring = true).performClick()
                    onNodeWithText("63 / 63").assertIsDisplayed()
                    onNodeWithContentDescription(labels.search).performClick()
                    input.performTextReplacement("hold")
                    onNodeWithText(labels.search).performClick()
                    assertTrue(started.await(8, TimeUnit.SECONDS))
                    onNodeWithText(labels.cancelSearch).performClick()
                    waitUntil(timeoutMillis = 8_000) { reader.searchCancelled }
                    onNodeWithText(labels.searchCancelled).assertIsDisplayed()
                    assertTrue(reader.hits.isEmpty())
                    runOnIdle { state.closePdfReader() }
                }
                onAppThread { materialStudyState.close() }?.join()
                client.openPdfReader(item.material.materialId).also { opened ->
                    val prefs = client.getReaderPrefs(opened.sessionId)
                    assertEquals(listOf(2), prefs.bookmarks.map { it.pageIndex })
                    assertEquals("Chapter", prefs.namedRanges.single().name)
                    assertEquals(62, prefs.viewport.pageIndex)
                    client.closePdfReader(opened.sessionId)
                }
            }
        }
    }

    @Test
    fun quickPreviewPreservesResumeAndExpansionChecksTheBoundVersion() = withWorkflowVault { vault ->
        vault.open().use { client ->
            val file = vault.pdf("original.pdf", 5)
            val item = client.addPdf(file)
            val original = client.openPdfReader(item.material.materialId)
            client.saveReaderPrefs(original.sessionId, client.getReaderPrefs(original.sessionId).let {
                it.copy(viewport = it.viewport.copy(pageIndex = 3))
            })
            client.closePdfReader(original.sessionId)
            val reference = MaterialSourceRef("source", item.material.materialId, item.material.pageId,
                original.sourceHash, 1, "", "Original excerpt", 1)
            val snapshot = vault.pdf("old-workflow-snapshot.pdf", 2)
            val wrapped = object : SaltNoteClient by client {
                override fun resolveMaterialSource(materialId: String, refId: String, stagedLocalPath: String?) =
                    ResolvedMaterialSource(MaterialSourceStatus.Ready, reference, reference.excerpt, reference.pageIndex,
                        materialView = item, filePath = snapshot.absolutePath, snapshotFilePath = snapshot.absolutePath)
            }
            val link = "salt-material://${item.material.materialId}?ref=source"
            vault.withState(wrapped) {
                val state = this
                onAppThread { openPage(item.material.pageId) }
                awaitState { activePage?.meta?.pageId == item.material.pageId }
                onAppThread { openMaterialLink(link) }
                awaitState { pdfWorkflowState.sourcePreview.readerRequest != null }
                onAppThread { closeMaterialSource() }
                onAppThread { openMaterial(item) }
                awaitState { materialStudyState.reader?.canPosition == true }
                assertEquals(3, onAppThread { materialStudyState.reader?.pageIndex })
                onAppThread { closePdfReader(); openMaterialLink(link) }
                awaitState { pdfWorkflowState.sourcePreview.readerRequest != null }
                runDesktopComposeUiTest(width = 720, height = 900) {
                    setContent {
                        CompositionLocalProvider(LocalSaltStrings provides strings) {
                            SaltNoteTheme { MaterialStudyHost(state, false) }
                        }
                    }
                    onNodeWithText(labels.expandReader).performClick()
                    waitUntil(timeoutMillis = 8_000) { state.materialStudyState.reader?.canPosition == true }
                    onNodeWithText("2 / 5").assertIsDisplayed()
                    onNodeWithContentDescription(labels.back).performClick()
                    assertEquals(item.material.pageId, state.activePage?.meta?.pageId)

                    vault.pdf(file.name, 6)
                    runOnIdle { state.openMaterialLink(link) }
                    waitUntil(timeoutMillis = 8_000) { state.pdfWorkflowState.sourcePreview.readerRequest != null }
                    onNodeWithText(labels.expandReader).performClick()
                    waitUntil(timeoutMillis = 8_000) { state.materialStudyState.reader?.issue == ReaderIssue.VersionChanged }
                    onNodeWithText(labels.rebindOriginal).assertIsDisplayed()
                    onNodeWithText(labels.viewNewVersion).performClick()
                    waitUntil(timeoutMillis = 8_000) { state.materialStudyState.reader?.canPosition == true }
                    onNodeWithText("1 / 6").assertIsDisplayed()
                    onNodeWithContentDescription(labels.back).performClick()
                    assertTrue(file.delete())
                    runOnIdle { state.openMaterial(item) }
                    waitUntil(timeoutMillis = 8_000) { state.materialStudyState.reader?.issue == ReaderIssue.MissingFile }
                    onNodeWithText(labels.rebind).assertIsDisplayed()
                    runOnIdle { state.closePdfReader() }
                }
            }
        }
    }

    @Test
    fun failedDocumentFlushKeepsPendingTextAndStopsNavigation() = withWorkflowVault { vault ->
        vault.open().use { client ->
            val item = client.addPdf(vault.pdf("flush.pdf", 2))
            val other = client.createPage("Other note")
            val fail = AtomicBoolean(true)
            val attempts = java.util.concurrent.atomic.AtomicInteger()
            val wrapped = object : SaltNoteClient by client {
                override fun updatePageDocumentBody(pageId: String, docId: String, markdown: String) {
                    attempts.incrementAndGet()
                    check(!fail.get()) { "Injected write failure" }
                    client.updatePageDocumentBody(pageId, docId, markdown)
                }
            }
            vault.withState(wrapped) {
                awaitState { pages.size == 2 && activePage != null }
                onAppThread { openPage(item.material.pageId) }
                awaitState { activePage?.meta?.pageId == item.material.pageId }
                onAppThread { onBodyMarkdownEdited("Pending edits") }
                assertFalse(withContext(Dispatchers.Main.immediate) { flushPendingDocumentEdits() })
                onAppThread { openPage(other.pageId); openMaterial(item) }
                awaitState { attempts.get() >= 3 && snackbarMessage == labels.documentSaveFailed }
                assertNull(onAppThread { materialStudyState.reader })
                assertEquals(item.material.pageId, onAppThread { activePage?.meta?.pageId })
                assertEquals("Pending edits", onAppThread { editableBody })
                fail.set(false)
                assertTrue(withContext(Dispatchers.Main.immediate) { flushPendingDocumentEdits() })
                assertEquals("Pending edits", client.getPageSnapshot(item.material.pageId).bodyMarkdown)
            }
        }
    }

    @Test
    fun switchingVaultWaitsForReaderWorkAndDropsTheLatePage() = withWorkflowVault { vault ->
        vault.open().use { client ->
            val item = client.addPdf(vault.pdf("vault-switch.pdf", 2))
            val started = CountDownLatch(1)
            val release = CountDownLatch(1)
            val closed = AtomicReference<String>()
            val opened = AtomicReference<ReaderSessionDto>()
            val wrapped = object : SaltNoteClient by client {
                override fun openPdfReader(materialId: String, expectedHash: String?, stagedPath: String?) =
                    client.openPdfReader(materialId, expectedHash, stagedPath).also(opened::set)

                override fun readPdfPage(sessionId: String, pageIndex: Int) =
                    client.readPdfPage(sessionId, pageIndex).also {
                        started.countDown()
                        check(release.await(8, TimeUnit.SECONDS))
                    }

                override fun closePdfReader(sessionId: String) {
                    client.closePdfReader(sessionId)
                    closed.set(sessionId)
                }
            }
            vault.withState(wrapped) {
                onAppThread { openMaterial(item) }
                assertTrue(started.await(8, TimeUnit.SECONDS))
                val previousReader = onAppThread { requireNotNull(materialStudyState.reader) }
                val newPath = vault.directory.resolve("other-vault").absolutePath
                try {
                    onAppThread { switchVaultDirectory(newPath) {} }
                    awaitState { materialStudyState.reader == null }
                    assertNull(closed.get())
                } finally {
                    release.countDown()
                }
                awaitState { this.client.vaultPath == newPath }
                assertEquals(opened.get().sessionId, closed.get())
                assertFalse(File(opened.get().renderPath).exists())
                assertNull(onAppThread { previousReader.pageText })
                assertNull(onAppThread { materialStudyState.reader })
            }
        }
    }

    @Test
    fun backgroundFlushesResumeAndPageCountMismatchPausesPositioning() = withWorkflowVault { vault ->
        vault.open().use { client ->
            val item = client.addPdf(vault.pdf("page-count.pdf", 4, textPages = setOf(2)))
            val mismatch = AtomicBoolean(false)
            val saved = AtomicReference<ReaderPrefsDto>()
            val wrapped = object : SaltNoteClient by client {
                override fun openPdfReader(materialId: String, expectedHash: String?, stagedPath: String?): ReaderSessionDto =
                    client.openPdfReader(materialId, expectedHash, stagedPath).let {
                        if (mismatch.get()) it.copy(pageCount = it.pageCount + 1) else it
                    }

                override fun saveReaderPrefs(sessionId: String, prefs: ReaderPrefsDto) =
                    client.saveReaderPrefs(sessionId, prefs).also(saved::set)
            }
            vault.withState(wrapped) {
                val state = this
                onAppThread { openMaterial(item) }
                awaitState { materialStudyState.reader?.canPosition == true }
                onAppThread {
                    requireNotNull(materialStudyState.reader).apply {
                        jumpTo(2)
                        updateViewport(2f, 0.5f, 0.5f)
                    }
                    onAppPaused()
                }
                awaitState { saved.get()?.viewport?.pageIndex == 2 && saved.get()?.viewport?.zoom == 2f }
                onAppThread { closePdfReader() }
                onAppThread { materialStudyState.pendingClose() }?.join()
                val lastSaved = saved.getAndSet(null)
                mismatch.set(true)
                onAppThread { onAppResumed(); openMaterial(item) }
                awaitState { materialStudyState.reader?.issue == ReaderIssue.PageCountMismatch }
                runDesktopComposeUiTest(width = 1280, height = 800) {
                    setContent {
                        CompositionLocalProvider(LocalSaltStrings provides strings) {
                            SaltNoteTheme { MaterialStudyHost(state, false) }
                        }
                    }
                    onNodeWithText(labels.pageCountMismatch).assertIsDisplayed()
                    waitUntil(timeoutMillis = 8_000) { state.materialStudyState.reader?.renderedPage != null }
                    val reader = requireNotNull(state.materialStudyState.reader)
                    runOnIdle { reader.jumpTo(3); reader.toggleBookmark(); state.closePdfReader() }
                    assertEquals(0, reader.pageIndex)
                    assertTrue(reader.prefs.bookmarks.isEmpty())
                }
                onAppThread { materialStudyState.pendingClose() }?.join()
                assertNull(saved.get())
                client.openPdfReader(item.material.materialId).also { reopened ->
                    assertEquals(lastSaved, client.getReaderPrefs(reopened.sessionId))
                    client.closePdfReader(reopened.sessionId)
                }
            }
        }
    }

    @Test
    fun responsiveReaderAndKeyboardHierarchy() = withWorkflowVault { vault ->
        vault.open().use { client ->
            val item = client.addPdf(vault.pdf("layouts.pdf", 4, textPages = setOf(0, 1, 2, 3)))
            vault.withState(client) {
                val state = this
                for (width in listOf(360, 720, 1280)) {
                    onAppThread { openMaterial(item) }
                    awaitState { materialStudyState.reader?.canPosition == true }
                    val reader = onAppThread { requireNotNull(materialStudyState.reader) }
                    runDesktopComposeUiTest(width = width, height = 800) {
                        setContent {
                            CompositionLocalProvider(LocalSaltStrings provides strings) {
                                SaltNoteTheme(darkTheme = width == 720) { MaterialStudyHost(state, width < 600) }
                            }
                        }
                        val root = onNodeWithTag("pdf-reader")
                        root.assertIsDisplayed()
                        onNodeWithContentDescription(labels.openExternal).assertIsDisplayed()
                        root.performKeyInput { pressKey(Key.DirectionRight) }
                        onNodeWithText("2 / 4").assertIsDisplayed()
                        root.performKeyInput { pressKey(Key.PageUp) }
                        onNodeWithText("1 / 4").assertIsDisplayed()
                        root.performKeyInput {
                            keyDown(Key.CtrlLeft)
                            pressKey(Key.F)
                            keyUp(Key.CtrlLeft)
                        }
                        onNodeWithTag("pdf-reader-search").assertIsDisplayed()
                        if (width == 360) onNodeWithTag("pdf-reader-sheet").assertIsDisplayed()
                        onNode(hasSetTextAction() and hasTagAncestor("pdf-reader-search")).assertIsFocused()
                            .performKeyInput { pressKey(Key.DirectionRight) }
                        assertEquals(0, reader.pageIndex)
                        onNodeWithContentDescription(labels.text).performClick()
                        root.performKeyInput { pressKey(Key.Escape) }
                        assertNull(reader.panel)
                        if (width == 1280) {
                            root.performKeyInput { pressKey(Key.Escape) }
                            assertFalse(reader.showRail)
                        }
                        root.performKeyInput { pressKey(Key.Escape) }
                        root.assertDoesNotExist()
                    }
                    onAppThread { materialStudyState.close() }?.join()
                }
            }
        }
    }

    @Test
    fun readerLocalizationAndRendererPixelLimit() = withWorkflowVault { vault ->
        val packs = AppLanguage.entries.filter { it != AppLanguage.System }.map { stringsFor(it).v08BetaStrings }
        assertEquals(5, packs.size)
        SaltV08BetaStrings::class.java.declaredFields.filter { it.type == String::class.java }.forEach { field ->
            field.isAccessible = true
            assertTrue(packs.all { (field.get(it) as String).isNotBlank() }, field.name)
        }
        packs.forEach {
            assertTrue("{page}" in it.pageOf && "{total}" in it.pageOf)
            assertTrue("{count}" in it.pagesSearched && "{pages}" in it.unextractablePages)
        }
        val file = vault.pdf("render.pdf", 3, textPages = setOf(0))
        val session = withContext(Dispatchers.IO) { requireNotNull(openPdfRenderSession(file.absolutePath)) }
        try {
            assertEquals(3, session.pageCount)
            val page = requireNotNull(session.renderPage(0, Int.MAX_VALUE))
            assertTrue(page.bitmap.width.toLong() * page.bitmap.height <= 2_000_000)
            assertTrue(page.byteCount >= page.bitmap.width.toLong() * page.bitmap.height * 4)
            val thumb = requireNotNull(session.renderThumbnail(0, 80))
            assertNotEquals(page.bitmap.width, thumb.bitmap.width)
            session.trimPrefetchCache(0)
        } finally {
            session.close()
        }
        assertNull(session.renderPage(0, 500))
    }

    private fun hasTagAncestor(tag: String) = hasAnyAncestor(hasTestTag(tag))

    private fun WorkflowVault.pdf(name: String, count: Int, textPages: Set<Int> = setOf(0)): File =
        directory.resolve(name).also { file ->
            PDDocument().use { document ->
                val font = PDType1Font(Standard14Fonts.FontName.HELVETICA)
                repeat(count) { index ->
                    val page = PDPage()
                    document.addPage(page)
                    if (index in textPages) PDPageContentStream(document, page).use { content ->
                        content.beginText()
                        content.setFont(font, 14f)
                        content.newLineAtOffset(40f, 720f)
                        content.showText("Marker on page ${index + 1}.")
                        content.endText()
                    }
                }
                document.save(file)
            }
        }

    private fun SaltNoteClient.addPdf(file: File, title: String = "Reader lecture"): MaterialItemViewDto {
        val page = createPage("Lecture note")
        val material = addPageMaterialLocalLink(page.pageId, title, file.name, "pdf",
            fileSizeBytes = file.length(), localUriOrPath = file.absolutePath)
        return listPageMaterials(page.pageId).single { it.material.materialId == material.materialId }
    }
}
