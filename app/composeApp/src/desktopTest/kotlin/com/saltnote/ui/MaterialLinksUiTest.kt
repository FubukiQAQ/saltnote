package com.saltnote.ui

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runDesktopComposeUiTest
import com.saltnote.bridge.AnchorKindDto
import com.saltnote.bridge.ApplyPdfAnnotationRequest
import com.saltnote.bridge.BacklinkObjectKind
import com.saltnote.bridge.CommitMaterialExcerptRequest
import com.saltnote.bridge.CreateMaterialCitationRequest
import com.saltnote.bridge.ManualFlashcardInput
import com.saltnote.bridge.NormalizedRectDto
import com.saltnote.bridge.PdfAnchorInput
import com.saltnote.bridge.PdfAnnotationKindDto
import com.saltnote.bridge.PdfInkPoint
import com.saltnote.bridge.PdfInkStrokeInput
import com.saltnote.bridge.SaltNoteClient
import com.saltnote.bridge.SecretVault
import com.saltnote.bridge.openSaltNoteClient
import com.saltnote.ui.components.extractMaterialLinksFromMarkdown
import com.saltnote.ui.components.parseMaterialLink
import com.saltnote.ui.i18n.AppLanguage
import com.saltnote.ui.i18n.SaltV08BetaStrings
import com.saltnote.ui.i18n.stringsFor
import com.saltnote.ui.state.BacklinksScopeMode
import com.saltnote.ui.state.ReaderPanel
import com.saltnote.ui.state.SaltAppState
import org.apache.pdfbox.pdmodel.PDDocument
import org.apache.pdfbox.pdmodel.PDPage
import org.apache.pdfbox.pdmodel.PDPageContentStream
import org.apache.pdfbox.pdmodel.font.PDType1Font
import org.apache.pdfbox.pdmodel.font.Standard14Fonts
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.File
import java.nio.file.Files

@OptIn(ExperimentalTestApi::class)
class MaterialLinksUiTest {
    private val labels = stringsFor(AppLanguage.En).v08BetaStrings

    private class MemorySecrets : SecretVault {
        private val map = mutableMapOf<String, String>()
        override fun getSecret(keyRef: String): String? = map[keyRef]
        override fun putSecret(keyRef: String, secretValue: String) { map[keyRef] = secretValue }
        override fun deleteSecret(keyRef: String) { map.remove(keyRef) }
    }

    @Test
    fun kotlinAndRustMaterialLinkParsersAgreeOnSharedCorpus() {
        val vaultDir = Files.createTempDirectory("saltnote-m3b-links").toFile()
        val client = openSaltNoteClient(vaultDir.absolutePath, "test-mac", MemorySecrets())
        try {
            val corpus = listOf(
                "[p.1](salt-material://Mat_Case-1?ref=Ref%20A%2FB)",
                "中文前缀😀 [引用一](salt-material://mat-1?ref=ref-1) 和 [引用二](SALT-MATERIAL://mat%202)",
                "```markdown\n[ignored](salt-material://code-block?ref=r1)\n```\n    [indented](salt-material://indented-1)\n`[inline](salt-material://inline-1)`\n![img](salt-material://img-1?ref=r2)\n[real](salt-material://Real_Id?ref=Ref_1)",
                "[bad1](salt-material://a/b) [bad2](salt-material://m1?foo=bar) [bad3](salt-material://m1?ref=r1&extra=1) [bad4](salt-material://%ZZ) [good](salt-material://m1%25ok?ref=r%E4%B8%AD)",
                "Line1 🧂\nLine2 [a](salt-material://mA?ref=r1) mid [b](salt-material://mA?ref=r1) end [c](salt-material://mB)",
            )
            for (sample in corpus) {
                val rustParsed = client.parseMaterialLinks(sample)
                val kotlinParsed = extractMaterialLinksFromMarkdown(sample)
                assertEquals(rustParsed, kotlinParsed, "Mismatch for sample:\n$sample")
            }
            // Verify percent-encoding and case are preserved without decoding.
            val encoded = parseMaterialLink("salt-material://Mat_A%201?ref=Ref%2FB")
            assertNotNull(encoded)
            assertEquals("Mat_A%201", encoded?.materialId)
            assertEquals("Ref%2FB", encoded?.refId)
            assertNull(parseMaterialLink("salt-material://bad?foo=1"))
            assertNull(parseMaterialLink("salt-material://bad/slash"))
        } finally {
            client.close()
            vaultDir.deleteRecursively()
        }
    }

    @Test
    fun backlinksPanelScopesJumpReturnCardDetailAndPrivacy() {
        val vaultDir = Files.createTempDirectory("saltnote-m3b-ui").toFile()
        val pdfFile = createTwoPagePdf(vaultDir, "network-study.pdf")
        val pptFile = File(vaultDir, "slides.pptx").apply { writeBytes("fake-pptx-bytes".toByteArray()) }
        val client = openSaltNoteClient(vaultDir.absolutePath, "test-mac", MemorySecrets())
        try {
            val owner = client.createPage("Computer Networks", mode = "study", isPrivate = false)
            val mat = client.importPageMaterialFile(owner.pageId, pdfFile.absolutePath, title = "Networks PDF")
            val pptMat = client.importPageMaterialFile(owner.pageId, pptFile.absolutePath, title = "Lecture Slides")

            val session = client.openPdfReader(mat.materialId)
            val page0 = client.readPdfPage(session.sessionId, 0)
            val page1 = client.readPdfPage(session.sessionId, 1)
            val p0 = page0.pageText.paragraphs.first()
            val p1 = page1.pageText.paragraphs.first()

            val cit0 = client.createMaterialCitation(
                session.sessionId, "op-cit-0",
                CreateMaterialCitationRequest(
                    PdfAnchorInput.Paragraph(0, p0.paragraphId, p0.text.take(80), page0.extractorVersion, page0.paragraphHashes.getValue(p0.paragraphId)),
                ),
            )
            val cit1 = client.createMaterialCitation(
                session.sessionId, "op-cit-1",
                CreateMaterialCitationRequest(
                    PdfAnchorInput.Paragraph(1, p1.paragraphId, p1.text.take(80), page1.extractorVersion, page1.paragraphHashes.getValue(p1.paragraphId)),
                ),
            )

            // Create a region annotation + ink on page 1 (index 1).
            client.applyPdfAnnotation(
                session.sessionId, 1, "op-ann-1",
                ApplyPdfAnnotationRequest.Create(
                    anchor = PdfAnchorInput.Region(1, NormalizedRectDto(0.1f, 0.1f, 0.5f, 0.4f), page1.geometry, "Flow diagram"),
                    kind = PdfAnnotationKindDto.RegionBox,
                    colorArgb = 0xFF006B58L,
                    noteText = "Check ACK timeout",
                ),
            )
            client.appendPdfInk(
                session.sessionId, 1, "op-ink-1",
                listOf(
                    PdfInkStrokeInput(
                        strokeId = "ink-s1",
                        brushKind = "pen",
                        colorArgb = 0xFF006B58L,
                        baseWidth = 4f,
                        coordVersion = page1.geometry.coordVersion,
                        points = listOf(PdfInkPoint(100f, 100f, 0.5f, 0), PdfInkPoint(220f, 180f, 0.5f, 16)),
                    ),
                ),
            )

            // Create a multi-source flashcard referencing both page 0 and page 1.
            val excerptRes = client.commitMaterialExcerpt(
                session.sessionId, "op-card-1",
                CommitMaterialExcerptRequest(
                    anchor = PdfAnchorInput.ExistingRef(cit0.refId),
                    createExcerptDoc = false,
                    flashcards = listOf(ManualFlashcardInput("Sliding window?", "Controls in-flight packets.")),
                ),
            )
            val cardId = excerptRes.receipt.cardIds.single()
            client.attachCardMaterialSources(owner.pageId, cardId, listOf(cit1.refId))

            // Create a note sub-document citing page 1 twice + whole-material link to PDF and PPT.
            val noteDoc = client.createPageDocument(
                owner.pageId,
                title = "Window Summary",
                initialMarkdown = "First mention ${cit1.markdownLink} and second mention ${cit1.markdownLink}. Also [Whole PDF](salt-material://${mat.materialId}) and [Slides](salt-material://${pptMat.materialId}).",
            )

            // Create a private page citing page 1 — must be hidden (title, content, and count) on public PDF!
            client.createPage(
                title = "Top Secret Private Note",
                mode = "study",
                isPrivate = true,
                initialMarkdown = "Secret ref ${cit1.markdownLink}",
            )
            client.closePdfReader(session.sessionId)
            client.rebuildStudyIndex()

            runDesktopComposeUiTest(width = 1280, height = 800) {
                val appState = SaltAppState(client, "test-mac")
                setContent { SaltNoteApp(appState) }
                waitUntil(timeoutMillis = 5_000L) { appState.allMaterials.any { it.material.materialId == mat.materialId } }
                val pdfItem = appState.allMaterials.first { it.material.materialId == mat.materialId }
                val pptItem = appState.allMaterials.first { it.material.materialId == pptMat.materialId }

                // Open PDF reader on page 1, zoom to 2.25x, open Related panel.
                runOnIdle {
                    appState.openMaterial(pdfItem)
                }
                waitUntil(timeoutMillis = 5_000L) { appState.materialStudyState.reader?.canPosition == true }
                val reader = requireNotNull(appState.materialStudyState.reader)
                runOnIdle {
                    reader.jumpTo(1)
                    reader.updateViewport(2.25f, 0.35f, 0.65f)
                    reader.showPanel(ReaderPanel.Related)
                    reader.links.refresh()
                }
                waitUntil(timeoutMillis = 5_000L) { reader.links.items.any { it.objectKind == BacklinkObjectKind.Note } }

                // Private note must NOT appear in public PDF's backlinks.
                assertFalse(reader.links.items.any { it.title.contains("Top Secret") || it.fromPageTitle.contains("Top Secret") })
                // Single row for the note with occurrenceCount == 2.
                val noteBacklink = reader.links.items.single { it.objectKind == BacklinkObjectKind.Note && it.objectId == noteDoc.docId }
                assertEquals(2, noteBacklink.occurrenceCount)
                // Single row for InkPage with visibility toggle.
                onNodeWithTag("backlinks-toggle-ink-visibility").assertIsDisplayed().performClick()
                waitUntil(timeoutMillis = 2_000L) { !reader.showInkLayer }
                onNodeWithTag("backlinks-toggle-ink-visibility").performClick()
                waitUntil(timeoutMillis = 2_000L) { reader.showInkLayer }

                // Click flashcard backlink -> opens Card Detail showing BOTH sources & writes 0 ReviewLog!
                onNodeWithTag("backlink-row-flashcard-$cardId").performClick()
                waitUntil(timeoutMillis = 5_000L) { appState.activeCardDetail != null }
                onNodeWithTag("card-material-detail-dialog").assertIsDisplayed()
                waitUntil(timeoutMillis = 5_000L) { onAllNodesWithTag("card-detail-source-${cit1.refId}").fetchSemanticsNodes().isNotEmpty() }
                onNodeWithTag("card-detail-source-${cit0.refId}").assertIsDisplayed()
                onNodeWithTag("card-detail-source-${cit1.refId}").assertIsDisplayed()
                assertEquals(0, client.listAllCards().first { it.cardId == cardId }.reps)
                runOnIdle { appState.activeCardDetail = null }

                // Test multi-source picker prioritizes in-scope page 1 source when triggered from card!
                val cardState = client.listAllCards().first { it.cardId == cardId }
                runOnIdle { appState.openCardMaterialSource(cardState) }
                waitUntil(timeoutMillis = 5_000L) { appState.pendingCardSourcePicker != null }
                val picker = requireNotNull(appState.pendingCardSourcePicker)
                assertEquals(2, picker.sources.size)
                assertEquals(cit1.refId, picker.sources.first().refId)
                assertTrue(cit1.refId in picker.inScopeRefIds)
                runOnIdle { appState.pendingCardSourcePicker = null }

                // Click note backlink -> jumps to exact sub-doc & shows Back to PDF banner!
                onNodeWithTag("backlink-row-note-${noteDoc.docId}").performClick()
                waitUntil(timeoutMillis = 5_000L) {
                    appState.materialStudyState.reader == null &&
                        appState.activeDocId == noteDoc.docId &&
                        appState.materialStudyState.pendingReaderReturn != null
                }
                assertTrue(appState.activeDocumentSelection.start > 0)
                onNodeWithTag("back-to-reader-banner").assertIsDisplayed()

                // Click Back to PDF -> restores exact page, zoom, center, and Related panel!
                onNodeWithTag("back-to-reader-button").performClick()
                waitUntil(timeoutMillis = 5_000L) { appState.materialStudyState.reader?.canPosition == true }
                val restored = requireNotNull(appState.materialStudyState.reader)
                assertEquals(1, restored.pageIndex)
                assertEquals(2.25f, restored.viewport.zoom, 0.01f)
                assertEquals(0.35f, restored.viewport.centerX, 0.01f)
                assertEquals(0.65f, restored.viewport.centerY, 0.01f)
                assertEquals(ReaderPanel.Related, restored.panel)

                // Switch to Material-only mode and verify plain link appears.
                onNodeWithTag("backlinks-scope-material-only").performClick()
                waitUntil(timeoutMillis = 5_000L) { restored.links.mode == BacklinksScopeMode.MaterialOnly && !restored.links.loading }
                assertTrue(restored.links.items.any { it.objectId == noteDoc.docId })

                // Close reader & verify non-PDF (.pptx) standalone backlinks dialog!
                runOnIdle { appState.closePdfReader() }
                waitUntil(timeoutMillis = 5_000L) { appState.materialStudyState.reader == null }
                runOnIdle { appState.openMaterialBacklinks(pptItem) }
                waitUntil(timeoutMillis = 5_000L) { appState.materialStudyState.standaloneBacklinks?.state?.items?.isNotEmpty() == true }
                onNodeWithTag("standalone-material-backlinks-dialog").assertIsDisplayed()
                assertTrue(appState.materialStudyState.standaloneBacklinks!!.state.items.any { it.objectId == noteDoc.docId })
                runOnIdle { appState.closeMaterialBacklinks() }
                runOnIdle { appState.dispose() }
            }
        } finally {
            client.close()
            vaultDir.deleteRecursively()
        }
    }

    @Test
    fun v08StringsAreCompleteAcrossAllFiveLanguages() {
        val props = SaltV08BetaStrings::class.java.declaredFields.filter { it.type == String::class.java }
        assertTrue(props.size >= 140)
        for (lang in AppLanguage.entries) {
            val s = stringsFor(lang).v08BetaStrings
            for (field in props) {
                field.isAccessible = true
                val value = field.get(s) as String
                assertTrue(value.isNotBlank(), "Blank SaltV08BetaStrings.${field.name} for $lang")
            }
        }
    }

    private fun createTwoPagePdf(dir: File, name: String): File {
        val file = File(dir, name)
        PDDocument().use { doc ->
            listOf(
                "Page one explains TCP congestion control and slow start.",
                "Page two explains sliding window protocol and timeout retransmission.",
            ).forEach { text ->
                val page = PDPage()
                doc.addPage(page)
                PDPageContentStream(doc, page).use { stream ->
                    stream.beginText()
                    stream.setFont(PDType1Font(Standard14Fonts.FontName.HELVETICA), 12f)
                    stream.newLineAtOffset(72f, 700f)
                    stream.showText(text)
                    stream.endText()
                }
            }
            doc.save(file)
        }
        return file
    }
}
