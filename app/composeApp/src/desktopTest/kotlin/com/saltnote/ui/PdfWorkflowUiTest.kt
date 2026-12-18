package com.saltnote.ui

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.runDesktopComposeUiTest
import com.saltnote.bridge.MaterialSourceStatus
import com.saltnote.bridge.ProviderConfigDto
import com.saltnote.bridge.SaltNoteClient
import com.saltnote.bridge.StartPdfWorkflowRequest
import com.saltnote.bridge.WorkflowProgressListener
import com.saltnote.bridge.WorkflowRunStatus
import com.saltnote.ui.components.MaterialLinkTarget
import com.saltnote.ui.components.PdfWorkflowWorkspace
import com.saltnote.ui.components.parseMaterialLink
import com.saltnote.ui.i18n.AppLanguage
import com.saltnote.ui.i18n.LocalSaltStrings
import com.saltnote.ui.i18n.SaltV07BetaStrings
import com.saltnote.ui.i18n.stringsFor
import com.saltnote.ui.platform.PdfPageRenderResult
import com.saltnote.ui.platform.getPdfPageCount
import com.saltnote.ui.platform.renderPdfPageBitmap
import com.saltnote.ui.state.PdfWorkflowState
import com.saltnote.ui.state.SaltAppState
import com.saltnote.ui.theme.SaltNoteTheme
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import org.apache.pdfbox.pdmodel.PDDocument
import org.apache.pdfbox.pdmodel.PDPage
import org.apache.pdfbox.pdmodel.PDPageContentStream
import org.apache.pdfbox.pdmodel.common.PDRectangle
import org.apache.pdfbox.pdmodel.font.PDType1Font
import org.apache.pdfbox.pdmodel.font.Standard14Fonts
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.net.InetSocketAddress
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

class PdfWorkflowUiTest {
    @TempDir
    lateinit var temp: File

    @Test
    fun parsesPlainReferencedAndPercentEncodedMaterialLinks() {
        assertEquals(MaterialLinkTarget("lecture", null), parseMaterialLink("salt-material://lecture"))
        assertEquals(MaterialLinkTarget("lecture", "paragraph"), parseMaterialLink("salt-material://lecture?ref=paragraph"))
        assertEquals(MaterialLinkTarget("lecture%202", "%E5%8E%9F%E6%96%87+1"), parseMaterialLink("SALT-MATERIAL://lecture%202?ref=%E5%8E%9F%E6%96%87+1"))
        assertNull(parseMaterialLink("salt-material://lecture?ref=%C0%AF"))
        assertNull(parseMaterialLink("salt-material://lecture?ref="))
        assertNull(parseMaterialLink("salt-material://lecture?ref=one&ref=two"))
    }

    @Test
    fun rendersRotatedAndOversizedPagesWithinThePixelBudget() = runBlocking {
        val pdf = lecturePdf(temp.resolve("render.pdf"), oversized = true)
        assertEquals(4, getPdfPageCount(pdf.absolutePath))
        val rotated = renderPdfPageBitmap(pdf.absolutePath, 2, 800) as PdfPageRenderResult.Rendered
        assertTrue(rotated.bitmap.width > rotated.bitmap.height)
        val huge = renderPdfPageBitmap(pdf.absolutePath, 3, Int.MAX_VALUE, maxPixels = 100_000) as PdfPageRenderResult.Rendered
        assertTrue(huge.bitmap.width.toLong() * huge.bitmap.height <= 100_000L)
        assertTrue(huge.bitmap.width > 1)
        assertEquals(PdfPageRenderResult.Unavailable, renderPdfPageBitmap(pdf.absolutePath, 4, 800))
        assertNull(getPdfPageCount(temp.resolve("missing.pdf").absolutePath))
    }

    @Test
    fun allFiveWorkflowPacksHaveEveryLabel() {
        val labels = AppLanguage.entries.filter { it != AppLanguage.System }.map { stringsFor(it).v07BetaStrings }
        assertEquals(5, labels.size)
        val fields = SaltV07BetaStrings::class.java.declaredFields.filter { it.type == String::class.java }
        assertTrue(fields.isNotEmpty())
        fields.forEach { field ->
            field.isAccessible = true
            assertTrue(labels.all { (field.get(it) as String).isNotBlank() }, field.name)
        }
        assertEquals(5, labels.map { it.indexPending }.distinct().size)
        labels.forEach {
            assertTrue("{page}" in it.pageOf && "{total}" in it.pageOf)
            assertTrue("{model}" in it.disclosure && "{pages}" in it.disclosure)
        }
    }

    @Test
    fun generatesReviewsAndReopensCitationsFromTheNoteAndFsrs() = withWorkflowVault { vault ->
        MockPdfStudyModel().use { model ->
            val pdf = lecturePdf(vault.directory.resolve("lecture.pdf"))
            val saved = vault.open().use { client ->
                model.configure(client)
                val page = client.createPage("Biology lecture")
                val item = client.importPageMaterialFile(page.pageId, pdf.absolutePath)
                var output: Triple<String, String, String>? = null
                vault.withState(client) {
                    onAppThread { openPage(page.pageId) }
                    await { activePage?.meta?.pageId == page.pageId && allMaterials.any { it.material.materialId == item.materialId } }
                    onAppThread { openPdfWorkflowForMaterial(allMaterials.single { it.material.materialId == item.materialId }) }
                    await { !pdfWorkflowState.busy && pdfWorkflowState.canGenerate }
                    onAppThread {
                        pdfWorkflowState.pageRange = "2-4"
                        pdfWorkflowState.start()
                    }
                    await { pdfWorkflowState.run?.status == WorkflowRunStatus.ReadyForReview || pdfWorkflowState.run?.status == WorkflowRunStatus.Failed }
                    assertEquals(WorkflowRunStatus.ReadyForReview, onAppThread { pdfWorkflowState.run?.status },
                        onAppThread { pdfWorkflowState.run?.errorMessage })
                    assertEquals(listOf(2, 3, 4), model.requestedPages.poll(1, TimeUnit.SECONDS))
                    assertEquals(listOf(1, 2, 3), onAppThread { pdfWorkflowState.extractedPages.map { it.pageIndex } })
                    assertEquals(5, onAppThread { pdfWorkflowState.review?.cards?.size })
                    val savedRunId = onAppThread { requireNotNull(pdfWorkflowState.runId) }
                    onAppThread {
                        pdfWorkflowState.close()
                        openMaterial(allMaterials.single { it.material.materialId == item.materialId })
                    }
                    await { materialStudyState.reader?.canPosition == true }
                    onAppThread {
                        materialStudyState.reader?.jumpTo(2)
                        generateFromPdfReader("3")
                    }
                    await { pdfWorkflowState.choosingReaderRun && !pdfWorkflowState.busy }
                    assertEquals("3", onAppThread { pdfWorkflowState.pageRange })
                    assertEquals(savedRunId, onAppThread { pdfWorkflowState.availableRuns.single().runId })
                    onAppThread { pdfWorkflowState.close() }
                    assertEquals(2, onAppThread { materialStudyState.reader?.pageIndex })
                    onAppThread { generateFromPdfReader("3") }
                    await { pdfWorkflowState.choosingReaderRun && !pdfWorkflowState.busy }
                    onAppThread { pdfWorkflowState.resume(savedRunId) }
                    await { pdfWorkflowState.run?.status == WorkflowRunStatus.ReadyForReview && !pdfWorkflowState.busy }
                    onAppThread { closePdfReader() }
                    onAppThread { materialStudyState.pendingClose() }?.join()
                    onAppThread {
                        pdfWorkflowState.editSection(0) { it.copy(bodyMarkdown = "Heliolattice process explained.") }
                        pdfWorkflowState.editCard(0) { it.copy(front = "Edited study question") }
                        pdfWorkflowState.editCard(3) { it.copy(selected = false) }
                        pdfWorkflowState.editCard(4) { it.copy(selected = false) }
                    }
                    assertReviewLayouts(pdfWorkflowState)
                    assertEquals(3, onAppThread { pdfWorkflowState.review?.cards?.count { it.selected } })
                    assertTrue(onAppThread { pdfWorkflowState.dirty })
                    onAppThread { pdfWorkflowState.commit() }
                    await { pdfWorkflowState.receipt != null && !pdfWorkflowState.busy }
                    val receipt = onAppThread { requireNotNull(pdfWorkflowState.receipt).receipt }
                    onAppThread { pdfWorkflowState.commit() }
                    await { !pdfWorkflowState.busy && activePage?.documents?.any { it.docId == receipt.docId } == true && dueCards.size == 3 }
                    assertEquals(receipt, onAppThread { pdfWorkflowState.receipt?.receipt })
                    assertEquals(null, onAppThread { pdfWorkflowState.errorCode })
                    assertTrue(client.searchNotes("Heliolattice").any { it.pageId == page.pageId })
                    output = Triple(page.pageId, requireNotNull(receipt.docId), receipt.cardIds.first())
                }
                requireNotNull(output)
            }

            vault.open().use { reopened ->
                val (pageId, docId, cardId) = saved
                val page = reopened.getPageSnapshot(pageId)
                val doc = page.documents.single { it.docId != "main" && !it.deleted }
                assertEquals(docId, doc.docId)
                assertEquals("Edited lecture summary", doc.title)
                assertTrue("Heliolattice process explained." in doc.bodyMarkdown)
                assertEquals(3, page.cards.size)
                val cards = reopened.listDueCards()
                assertEquals(3, cards.size)
                val reviewCard = cards.single { it.cardId == cardId }
                assertEquals("Edited study question", reviewCard.front)
                assertTrue(reopened.searchNotes("Heliolattice").any { it.pageId == pageId })
                val source = reopened.getCardMaterialSources(pageId, cardId).single()
                val link = Regex("""salt-material://[^)\s]+""").find(doc.bodyMarkdown)?.value
                requireNotNull(link)
                vault.withState(reopened) {
                    onAppThread { openMaterialLink(link) }
                    await { pdfWorkflowState.sourcePreview.bitmaps.containsKey(1) }
                    assertEquals(1, onAppThread { pdfWorkflowState.sourcePreview.pageIndex })
                    assertEquals(source.paragraphId, onAppThread { pdfWorkflowState.sourcePreview.highlightedParagraphId })
                    onAppThread {
                        closeMaterialSource()
                        openCardMaterialSource(reviewCard)
                    }
                    await { pdfWorkflowState.sourcePreview.bitmaps.containsKey(1) }
                    assertEquals(1, onAppThread { pdfWorkflowState.sourcePreview.pageIndex })
                    assertEquals(source.paragraphId, onAppThread { pdfWorkflowState.sourcePreview.highlightedParagraphId })
                    assertTrue(onAppThread { pdfWorkflowState.sourcePreview.paragraphs.any { it.paragraphId == source.paragraphId } })
                    val beforeSourceView = reopened.listDueCards().single { it.cardId == cardId }
                    onAppThread { currentCardRevealed = true; expandMaterialSource() }
                    await { materialStudyState.reader?.canPosition == true }
                    assertEquals(1, onAppThread { materialStudyState.reader?.pageIndex })
                    assertEquals(cardId, onAppThread { materialStudyState.returnTarget?.targetCardId })
                    onAppThread { closePdfReader() }
                    onAppThread { materialStudyState.close() }?.join()
                    assertTrue(onAppThread { currentCardRevealed })
                    assertEquals(beforeSourceView, reopened.listDueCards().single { it.cardId == cardId })
                    val assetPath = requireNotNull(reopened.listAllMaterials().single().material.assetRelPath)
                    assertTrue(File(reopened.vaultPath, assetPath).delete())
                    onAppThread { openMaterialLink(link) }
                    await { !pdfWorkflowState.sourcePreview.isLoading }
                    assertEquals(MaterialSourceStatus.VaultAssetPending, onAppThread { pdfWorkflowState.sourcePreview.status })
                    assertEquals(source.excerpt, onAppThread { pdfWorkflowState.sourcePreview.excerpt })
                    assertEquals(1, onAppThread { pdfWorkflowState.sourcePreview.pageIndex })
                }
            }
        }
    }

    @OptIn(ExperimentalTestApi::class)
    private fun assertReviewLayouts(state: PdfWorkflowState) {
        val strings = stringsFor(AppLanguage.En)
        val labels = strings.v07BetaStrings
        runDesktopComposeUiTest(width = 420, height = 850) {
            setContent {
                CompositionLocalProvider(LocalSaltStrings provides strings) {
                    SaltNoteTheme { PdfWorkflowWorkspace(state, splitReview = false) }
                }
            }
            onNode(hasSetTextAction() and hasText("Lecture summary")).performTextReplacement("Edited lecture summary")
            onNodeWithText(labels.source).performClick()
            onNodeWithText("Page 2 of 4").assertIsDisplayed()
            onNodeWithText(labels.review).performClick()
            onNode(hasSetTextAction() and hasText("Edited lecture summary")).assertIsDisplayed()
            waitForIdle()
        }
        runDesktopComposeUiTest(width = 1250, height = 850) {
            setContent {
                CompositionLocalProvider(LocalSaltStrings provides strings) {
                    SaltNoteTheme { PdfWorkflowWorkspace(state, splitReview = true) }
                }
            }
            onNode(hasSetTextAction() and hasText("Edited lecture summary")).assertIsDisplayed()
            onNodeWithText("Page 2 of 4").assertIsDisplayed()
            waitForIdle()
        }
    }

    @Tag("review-regression")
    @Test
    fun switchingVaultCancelsTheRunAndIgnoresALateCallback() = withWorkflowVault { vault ->
        val gate = CountDownLatch(1)
        MockPdfStudyModel(gate).use { model ->
            vault.open().use { native ->
                model.configure(native)
                val pdf = lecturePdf(vault.directory.resolve("lecture.pdf"))
                val page = native.createPage("Old Vault lecture")
                val item = native.importPageMaterialFile(page.pageId, pdf.absolutePath)
                val late = LinkedBlockingQueue<Pair<String, WorkflowProgressListener>>()
                val cancels = LinkedBlockingQueue<String>()
                val wrapped = object : SaltNoteClient by native {
                    override fun startPdfWorkflow(
                        request: StartPdfWorkflowRequest, stagedSourcePath: String?, listener: WorkflowProgressListener,
                    ): String {
                        val id = native.startPdfWorkflow(request, stagedSourcePath, listener)
                        late.add(id to listener)
                        return id
                    }

                    override fun cancelWorkflow(runId: String) {
                        native.cancelWorkflow(runId)
                        cancels.add(runId)
                    }
                }
                vault.withState(wrapped) {
                    await { allMaterials.any { it.material.materialId == item.materialId } }
                    onAppThread { openPdfWorkflowForMaterial(allMaterials.single { it.material.materialId == item.materialId }) }
                    await { pdfWorkflowState.canGenerate && !pdfWorkflowState.busy }
                    onAppThread { pdfWorkflowState.start() }
                    val (oldId, listener) = requireNotNull(late.poll(8, TimeUnit.SECONDS))
                    assertEquals(listOf(1, 2, 3, 4), model.requestedPages.poll(8, TimeUnit.SECONDS))
                    await { pdfWorkflowState.run?.status == WorkflowRunStatus.Generating }
                    val newPath = vault.directory.resolve("new-vault").absolutePath
                    try {
                        onAppThread { switchVaultDirectory(newPath) {} }
                        assertEquals(oldId, cancels.poll(8, TimeUnit.SECONDS))
                        listener.onProgress(oldId, "review", "ready_for_review")
                        await { client.vaultPath == newPath && activePage != null }
                        gate.countDown()
                        vault.open().use { reopenedOld ->
                            withTimeout(8_000) {
                                while (reopenedOld.getWorkflowRun(oldId).status != WorkflowRunStatus.Cancelled) delay(20)
                            }
                        }
                        assertFalse(onAppThread { pdfWorkflowState.isOpen })
                        assertNull(onAppThread { pdfWorkflowState.runId })
                        assertNull(onAppThread { pdfWorkflowState.run })
                    } finally {
                        gate.countDown()
                    }
                }
            }
        }
    }

    private suspend fun SaltAppState.await(condition: SaltAppState.() -> Boolean) {
        withTimeout(12_000) { while (!onAppThread(condition)) delay(15) }
    }

    private fun lecturePdf(file: File, oversized: Boolean = false): File {
        PDDocument().use { document ->
            for (index in 0..3) {
                val size = if (oversized && index == 3) PDRectangle(10_000f, 16_000f) else PDRectangle.LETTER
                val page = PDPage(size)
                if (index == 2) page.rotation = 90
                document.addPage(page)
                PDPageContentStream(document, page).use { content ->
                    content.beginText()
                    content.setFont(PDType1Font(Standard14Fonts.FontName.HELVETICA), 12f)
                    content.newLineAtOffset(45f, 740f)
                    content.showText("Source text for physical page ${index + 1}.")
                    content.endText()
                }
            }
            document.save(file)
        }
        return file
    }

    private class MockPdfStudyModel(private val gate: CountDownLatch? = null) : AutoCloseable {
        val requestedPages = LinkedBlockingQueue<List<Int>>()
        private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/v1/chat/completions") { exchange ->
                exchange.use {
                    val request = Json.parseToJsonElement(exchange.requestBody.bufferedReader().readText()).jsonObject
                    val content = request.getValue("messages").jsonArray[1].jsonObject.getValue("content").jsonPrimitive.content
                    val input = Json.parseToJsonElement(content).jsonObject
                    val paragraphs = input.getValue("paragraphs").jsonArray
                    requestedPages.add(paragraphs.map { it.jsonObject.getValue("page_number").jsonPrimitive.int }.distinct())
                    val reference = paragraphs.first().jsonObject.getValue("paragraph_id").jsonPrimitive
                    if (gate?.await(10, TimeUnit.SECONDS) == false) return@createContext
                    val study = buildJsonObject {
                        putJsonObject("note") {
                            put("title", "Lecture summary")
                            putJsonArray("sections") {
                                add(buildJsonObject {
                                    put("heading", "Principle")
                                    put("body_markdown", "What the lecture explains.")
                                    putJsonArray("source_paragraph_ids") { add(reference) }
                                })
                            }
                        }
                        putJsonArray("cards") {
                            repeat(5) { index ->
                                add(buildJsonObject {
                                    put("front", "Question ${index + 1}")
                                    put("back", "Answer ${index + 1}")
                                    putJsonArray("source_paragraph_ids") { add(reference) }
                                })
                            }
                        }
                    }
                    val reply = buildJsonObject {
                        putJsonArray("choices") {
                            add(buildJsonObject { putJsonObject("message") { put("content", JsonPrimitive(study.toString())) } })
                        }
                    }.toString().encodeToByteArray()
                    exchange.responseHeaders.add("Content-Type", "application/json")
                    exchange.sendResponseHeaders(200, reply.size.toLong())
                    exchange.responseBody.write(reply)
                }
            }
            start()
        }

        fun configure(client: SaltNoteClient) {
            val provider = ProviderConfigDto(
                "mock", "Local Test", "ollama_local",
                "http://127.0.0.1:${server.address.port}", "mock-study", "",
            )
            client.saveRouterConfig(client.getRouterConfig().copy(defaultTextProvider = provider.id, providers = listOf(provider)))
        }

        override fun close() {
            gate?.countDown()
            server.stop(0)
        }
    }
}
