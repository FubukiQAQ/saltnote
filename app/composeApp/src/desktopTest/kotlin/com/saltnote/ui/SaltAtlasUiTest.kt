package com.saltnote.ui

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runDesktopComposeUiTest
import com.saltnote.bridge.AtlasStatusDto
import com.saltnote.bridge.CommitMaterialExcerptRequest
import com.saltnote.bridge.CreateMaterialCitationRequest
import com.saltnote.bridge.ManualFlashcardInput
import com.saltnote.bridge.PageRangeDto
import com.saltnote.bridge.PdfAnchorInput
import com.saltnote.bridge.SecretVault
import com.saltnote.bridge.openSaltNoteClient
import com.saltnote.ui.i18n.AppLanguage
import com.saltnote.ui.i18n.stringsFor
import com.saltnote.ui.state.NavTab
import com.saltnote.ui.state.SaltAppState
import org.apache.pdfbox.pdmodel.PDDocument
import org.apache.pdfbox.pdmodel.PDPage
import org.apache.pdfbox.pdmodel.PDPageContentStream
import org.apache.pdfbox.pdmodel.font.PDType1Font
import org.apache.pdfbox.pdmodel.font.Standard14Fonts
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.File
import java.nio.file.Files

@OptIn(ExperimentalTestApi::class)
class SaltAtlasUiTest {
    private class MemorySecrets : SecretVault {
        private val map = mutableMapOf<String, String>()
        override fun getSecret(keyRef: String): String? = map[keyRef]
        override fun putSecret(keyRef: String, secretValue: String) { map[keyRef] = secretValue }
        override fun deleteSecret(keyRef: String) { map.remove(keyRef) }
    }

    @Test
    fun coldStartAtlasAndScopedReviewRefreshAfterRating() {
        val vaultDir = Files.createTempDirectory("saltnote-m4-atlas").toFile()
        val pdfFile = createFourPagePdf(vaultDir, "atlas-book.pdf")
        val client = openSaltNoteClient(vaultDir.absolutePath, "test-mac", MemorySecrets())
        val labels = stringsFor(AppLanguage.En).v08BetaStrings
        try {
            val owner = client.createPage("Distributed Systems", mode = "study", isPrivate = false)
            val mat = client.importPageMaterialFile(owner.pageId, pdfFile.absolutePath, title = "DS Textbook")

            // Step 1: Cold-start check — 0 cards -> Unassessed, no ReviewLog written on open/close!
            runDesktopComposeUiTest(width = 1280, height = 800) {
                val appState = SaltAppState(client, "test-mac")
                setContent { SaltNoteApp(appState) }
                waitUntil(timeoutMillis = 5_000L) { appState.allMaterials.any { it.material.materialId == mat.materialId } }
                val pdfItem = appState.allMaterials.first { it.material.materialId == mat.materialId }
                runOnIdle { appState.openMaterial(pdfItem) }
                waitUntil(timeoutMillis = 5_000L) { appState.materialStudyState.reader?.canPosition == true }

                onNodeWithContentDescription(appState.strings.v08BetaStrings.openAtlas).performClick()
                waitUntil(timeoutMillis = 5_000L) { appState.materialStudyState.atlas?.summary != null }
                onNodeWithTag("salt-atlas-screen").assertIsDisplayed()
                onNodeWithTag("atlas-cold-start").assertIsDisplayed()
                val coldSummary = requireNotNull(appState.materialStudyState.atlas?.summary)
                assertEquals(4, coldSummary.whole.totalPages)
                assertEquals(0, coldSummary.whole.linkedPageCount)
                assertEquals(AtlasStatusDto.Unassessed, coldSummary.whole.status)
                assertTrue(client.listAllCards().isEmpty())

                // Close Atlas returns to Reader cleanly.
                onNodeWithTag("atlas-back").performClick()
                waitUntil(timeoutMillis = 5_000L) { appState.materialStudyState.reader?.canPosition == true }
                runOnIdle { appState.closePdfReader() }
                waitUntil(timeoutMillis = 5_000L) { appState.materialStudyState.reader == null }
                runOnIdle { appState.dispose() }
            }

            // Step 2: Add cards on page 0 and page 2, open Atlas, name section 1-2, launch scoped review!
            val session = client.openPdfReader(mat.materialId)
            val cit0 = client.createMaterialCitation(
                session.sessionId, "op-c0",
                CreateMaterialCitationRequest(PdfAnchorInput.Page(0, "Consensus")),
            )
            val cit2 = client.createMaterialCitation(
                session.sessionId, "op-c2",
                CreateMaterialCitationRequest(PdfAnchorInput.Page(2, "Replication")),
            )
            val card0Res = client.commitMaterialExcerpt(
                session.sessionId, "op-k0",
                CommitMaterialExcerptRequest(
                    anchor = PdfAnchorInput.ExistingRef(cit0.refId),
                    createExcerptDoc = false,
                    flashcards = listOf(ManualFlashcardInput("What is Raft leader election?", "Majority votes per term.")),
                ),
            )
            val card2Res = client.commitMaterialExcerpt(
                session.sessionId, "op-k2",
                CommitMaterialExcerptRequest(
                    anchor = PdfAnchorInput.ExistingRef(cit2.refId),
                    createExcerptDoc = false,
                    flashcards = listOf(ManualFlashcardInput("What is log replication?", "AppendEntries RPC.")),
                ),
            )
            val card0Id = card0Res.receipt.cardIds.single()
            val card2Id = card2Res.receipt.cardIds.single()
            client.closePdfReader(session.sessionId)
            client.rebuildStudyIndex()

            runDesktopComposeUiTest(width = 360, height = 780) {
                val appState = SaltAppState(client, "test-mac")
                setContent { SaltNoteApp(appState) }
                waitUntil(timeoutMillis = 5_000L) { appState.allMaterials.any { it.material.materialId == mat.materialId } }
                val pdfItem = appState.allMaterials.first { it.material.materialId == mat.materialId }
                runOnIdle { appState.openMaterial(pdfItem) }
                waitUntil(timeoutMillis = 5_000L) { appState.materialStudyState.reader?.canPosition == true }

                runOnIdle { appState.openAtlasFromReader() }
                waitUntil(timeoutMillis = 5_000L) { appState.materialStudyState.atlas?.summary?.whole?.distinctCardCount == 2 }
                val atlas = requireNotNull(appState.materialStudyState.atlas)
                // Add named section "Consensus" covering pages 0..1 (1-based 1-2) -> should contain ONLY card0!
                runOnIdle { atlas.addNamedRange("Consensus", 0, 1) }
                waitUntil(timeoutMillis = 5_000L) { atlas.summary?.selectedScope?.distinctCardCount == 1 }
                assertEquals(1, atlas.summary?.selectedScope?.dueCardCount)
                // Opening Atlas still wrote ZERO review logs!
                assertEquals(0, client.listAllCards().first { it.cardId == card0Id }.reps)
                assertEquals(0, client.listAllCards().first { it.cardId == card2Id }.reps)

                // Launch material-scoped review for pages 0..1 -> queue MUST contain ONLY card0!
                runOnIdle {
                    appState.startMaterialScopedReview(
                        atlas.material,
                        atlas.sourceHash,
                        listOf(PageRangeDto(0, 1)),
                        "Consensus",
                    )
                }
                waitUntil(timeoutMillis = 5_000L) {
                    appState.selectedTab == NavTab.Review &&
                        !appState.isBuildingReviewSession &&
                        appState.microSessionPlan != null
                }
                val plan = requireNotNull(appState.microSessionPlan)
                assertEquals(1, plan.cards.size)
                assertEquals(card0Id, plan.cards.single().cardId)
                assertEquals(cit0.refId, plan.cards.single().materialSourceRefId)

                // Submit rating (Good = 3) -> verify FSRS updates and Atlas reflects 1 assessed page!
                runOnIdle { appState.submitMicroCardRating(plan.cards.single(), 3) }
                waitUntil(timeoutMillis = 5_000L) { appState.isMicroSessionFinished }

                val refreshedAtlas = client.getMaterialAtlas(
                    com.saltnote.bridge.MaterialAtlasRequestDto(
                        materialId = mat.materialId,
                        sourceHash = atlas.sourceHash,
                        totalPages = 4,
                    ),
                )
                assertEquals(2, refreshedAtlas.whole.linkedPageCount)
                assertEquals(1, refreshedAtlas.whole.assessedPageCount)
                assertNotNull(refreshedAtlas.pages[0].estimatedRetrievability)
                assertEquals(AtlasStatusDto.Unassessed, refreshedAtlas.pages[2].status)
                runOnIdle { appState.dispose() }
            }
        } finally {
            client.close()
            vaultDir.deleteRecursively()
        }
    }

    private fun createFourPagePdf(dir: File, name: String): File {
        val file = File(dir, name)
        PDDocument().use { doc ->
            (1..4).forEach { idx ->
                val page = PDPage()
                doc.addPage(page)
                PDPageContentStream(doc, page).use { stream ->
                    stream.beginText()
                    stream.setFont(PDType1Font(Standard14Fonts.FontName.HELVETICA), 12f)
                    stream.newLineAtOffset(72f, 700f)
                    stream.showText("Chapter page $idx distributed consensus and replication.")
                    stream.endText()
                }
            }
            doc.save(file)
        }
        return file
    }
}
