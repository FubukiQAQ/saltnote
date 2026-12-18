package com.saltnote.ui

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.runDesktopComposeUiTest
import com.saltnote.bridge.ProviderConfigDto
import com.saltnote.bridge.RecallFindingSourceDto
import com.saltnote.bridge.RecallPhaseDto
import com.saltnote.bridge.RouterConfigDto
import com.saltnote.bridge.SecretVault
import com.saltnote.bridge.StrokeSample
import com.saltnote.bridge.openSaltNoteClient
import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import java.util.concurrent.atomic.AtomicInteger
import com.saltnote.ui.state.SaltAppState
import org.apache.pdfbox.pdmodel.PDDocument
import org.apache.pdfbox.pdmodel.PDPage
import org.apache.pdfbox.pdmodel.PDPageContentStream
import org.apache.pdfbox.pdmodel.font.PDType1Font
import org.apache.pdfbox.pdmodel.font.Standard14Fonts
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.File
import java.nio.file.Files

@OptIn(ExperimentalTestApi::class)
class SaltRecallUiTest {
    private class ZeroSecretAccessVault : SecretVault {
        override fun getSecret(keyRef: String): String? = error("Offline recall must never read secrets")
        override fun putSecret(keyRef: String, secretValue: String) = Unit
        override fun deleteSecret(keyRef: String) = Unit
    }

    @Test
    fun offlineBlankRecallLifecycleDraftRecoveryCommitAtlasAndCopyCanvas() {
        val vaultDir = Files.createTempDirectory("saltnote-m5-recall").toFile()
        val pdfFile = createRecallPdf(vaultDir, "tcp-notes.pdf")
        val client = openSaltNoteClient(vaultDir.absolutePath, "test-mac", ZeroSecretAccessVault())
        try {
            val owner = client.createPage("Computer Networks", mode = "study", isPrivate = false)
            val mat = client.importPageMaterialFile(owner.pageId, pdfFile.absolutePath, title = "TCP Textbook")
            val initialCanvasCount = client.getPageSnapshot(owner.pageId).canvases.size

            runDesktopComposeUiTest(width = 1280, height = 800) {
                val appState = SaltAppState(client, "test-mac")
                setContent { SaltNoteApp(appState) }
                waitUntil(timeoutMillis = 5_000L) { appState.allMaterials.any { it.material.materialId == mat.materialId } }
                val pdfItem = appState.allMaterials.first { it.material.materialId == mat.materialId }

                // Open PDF reader -> navigate to page 2 -> open Blank Recall
                runOnIdle { appState.openMaterial(pdfItem) }
                waitUntil(timeoutMillis = 5_000L) { appState.materialStudyState.reader?.canPosition == true }
                runOnIdle { appState.materialStudyState.reader?.jumpTo(1) }
                waitUntil(timeoutMillis = 5_000L) { appState.materialStudyState.reader?.pageIndex == 1 }

                onNodeWithContentDescription(appState.strings.v08BetaStrings.recallTitle).performClick()
                waitUntil(timeoutMillis = 5_000L) { appState.materialStudyState.recall != null }
                onNodeWithTag("recall-workspace").assertIsDisplayed()

                // Start closed-book recall on page 2
                onNodeWithTag("recall-start-btn").performClick()
                waitUntil(timeoutMillis = 5_000L) {
                    appState.materialStudyState.recall?.activeAttempt?.phase == RecallPhaseDto.Answering
                }
                onNodeWithTag("recall-closed-book-badge").assertIsDisplayed()

                // Blank submission asks for explicit confirmation
                onNodeWithTag("recall-reveal-btn").performClick()
                onNodeWithTag("recall-blank-confirm").assertIsDisplayed()
                runOnIdle { appState.materialStudyState.recall?.dismissBlankConfirm() }

                // Type answer and commit a blank-canvas stroke
                onNodeWithTag("recall-answer-input").performTextInput("Sliding window moves forward on cumulative ACK.")
                runOnIdle {
                    appState.materialStudyState.recall?.commitInkPaths(
                        listOf(
                            listOf(
                                StrokeSample(40f, 60f, 0.7f, 0),
                                StrokeSample(220f, 140f, 0.8f, 16),
                            ),
                        ),
                    )
                }
                waitUntil(timeoutMillis = 5_000L) {
                    val a = appState.materialStudyState.recall?.activeAttempt
                    a != null && a.strokes.size == 1 && a.answerText.contains("Sliding window")
                }

                // Back-key exit guard -> Save draft & exit -> Materials marks pending draft
                onNodeWithTag("recall-back-btn").performClick()
                onNodeWithTag("recall-exit-guard").assertIsDisplayed()
                onNodeWithTag("recall-exit-save-draft").performClick()
                waitUntil(timeoutMillis = 5_000L) { appState.materialStudyState.recall == null }
                waitUntil(timeoutMillis = 5_000L) { mat.materialId in appState.pendingRecallMaterials }

                // Resume draft directly from material entrypoint
                runOnIdle { appState.openRecallFromMaterial(pdfItem, resumeDraft = true) }
                waitUntil(timeoutMillis = 5_000L) {
                    appState.materialStudyState.recall?.activeAttempt?.phase == RecallPhaseDto.Answering
                }
                assertEquals(1, appState.materialStudyState.recall?.strokes?.size)
                assertTrue(appState.materialStudyState.recall?.answerText?.contains("Sliding window") == true)

                // Submit & reveal -> answer is frozen and source page loads
                onNodeWithTag("recall-reveal-btn").performClick()
                waitUntil(timeoutMillis = 5_000L) {
                    appState.materialStudyState.recall?.activeAttempt?.phase == RecallPhaseDto.Revealed
                }
                onNodeWithTag("recall-frozen-header").assertIsDisplayed()
                assertFalse(appState.materialStudyState.recall?.activeAttempt?.answerHash.isNullOrBlank())

                // Add manual missing finding with a flashcard draft
                onNodeWithTag("recall-add-finding-btn").performClick()
                onNodeWithTag("recall-finding-dialog").assertIsDisplayed()
                onNodeWithTag("recall-finding-explanation-input").performTextInput("Missed fast retransmit after 3 duplicate ACKs.")
                onNodeWithTag("recall-finding-correction-input").performTextInput("Trigger fast retransmit on 3 dup ACKs.")
                onNodeWithTag("recall-finding-card-toggle").performClick()
                onNodeWithTag("recall-finding-card-front").performTextInput("What triggers TCP fast retransmit?")
                onNodeWithTag("recall-finding-card-back").performTextInput("Receiving 3 duplicate ACKs.")
                onNodeWithTag("recall-finding-save-btn").performClick()
                waitUntil(timeoutMillis = 5_000L) {
                    appState.materialStudyState.recall?.activeAttempt?.phase == RecallPhaseDto.Reviewing
                }

                // Commit recall + correction note + flashcard atomically
                onNodeWithTag("recall-open-commit-btn").performClick()
                onNodeWithTag("recall-commit-dialog").assertIsDisplayed()
                onNodeWithTag("recall-commit-doc-checkbox").performClick()
                onNodeWithTag("recall-confirm-commit-btn").performClick()
                waitUntil(timeoutMillis = 5_000L) {
                    appState.materialStudyState.recall?.activeAttempt?.phase == RecallPhaseDto.Saved
                }

                // Normal page canvases untouched before explicit copy; zero ReviewLogs written!
                assertEquals(initialCanvasCount, client.getPageSnapshot(owner.pageId).canvases.size)
                val cards = client.listAllCards()
                assertEquals(1, cards.size)
                assertNull(cards.single().lastReviewUtc)
                assertEquals(0, cards.single().reps)

                // Copy recall ink into standalone note canvas -> creates separate canvas without mutating recall
                onNodeWithTag("recall-copy-ink-btn").performClick()
                waitUntil(timeoutMillis = 5_000L) {
                    client.getPageSnapshot(owner.pageId).canvases.size == initialCanvasCount + 1
                }
                assertEquals(1, appState.materialStudyState.recall?.strokes?.size)

                // Close recall -> check Salt Atlas shows 1 recall, 1 adopted gap, 1 new card!
                onNodeWithTag("recall-back-btn").performClick()
                waitUntil(timeoutMillis = 5_000L) { appState.materialStudyState.recall == null }
                runOnIdle { appState.openMaterial(pdfItem) }
                waitUntil(timeoutMillis = 5_000L) { appState.materialStudyState.reader?.canPosition == true }
                onNodeWithContentDescription(appState.strings.v08BetaStrings.openAtlas).performClick()
                waitUntil(timeoutMillis = 5_000L) { appState.materialStudyState.atlas?.summary != null }
                val summary = requireNotNull(appState.materialStudyState.atlas?.summary)
                assertEquals(1, summary.whole.recallCount)
                assertEquals(1, summary.whole.adoptedMissingCount)
                assertEquals(1, summary.whole.recallCreatedCardCount)
                assertEquals(false, summary.whole.lastRecallAssisted)
                onNodeWithTag("atlas-whole-recall-stats").assertIsDisplayed()

                runOnIdle { appState.closeAtlas() }
                runOnIdle { appState.closePdfReader() }
            }
        } finally {
            client.close()
            vaultDir.deleteRecursively()
        }
    }

    @Test
    fun compactLayoutTabsAndExplicitHintMarksAssisted() {
        val vaultDir = Files.createTempDirectory("saltnote-m5-compact").toFile()
        val pdfFile = createRecallPdf(vaultDir, "compact-book.pdf")
        val client = openSaltNoteClient(vaultDir.absolutePath, "test-phone", ZeroSecretAccessVault())
        try {
            val owner = client.createPage("Algorithms", mode = "study", isPrivate = false)
            val mat = client.importPageMaterialFile(owner.pageId, pdfFile.absolutePath, title = "Algo Notes")

            runDesktopComposeUiTest(width = 360, height = 760) {
                val appState = SaltAppState(client, "test-phone")
                setContent { SaltNoteApp(appState) }
                waitUntil(timeoutMillis = 5_000L) { appState.allMaterials.any { it.material.materialId == mat.materialId } }
                val pdfItem = appState.allMaterials.first { it.material.materialId == mat.materialId }

                runOnIdle { appState.openRecallFromMaterial(pdfItem, resumeDraft = false) }
                waitUntil(timeoutMillis = 5_000L) { appState.materialStudyState.recall != null }

                onNodeWithTag("recall-start-btn").performClick()
                waitUntil(timeoutMillis = 5_000L) {
                    appState.materialStudyState.recall?.activeAttempt?.phase == RecallPhaseDto.Answering
                }

                // Explicit hint marks assisted = true
                onNodeWithTag("recall-hint-btn").performClick()
                onNodeWithTag("recall-hint-dialog").assertIsDisplayed()
                waitUntil(timeoutMillis = 5_000L) {
                    appState.materialStudyState.recall?.activeAttempt?.assisted == true
                }
                onNodeWithTag("recall-hint-close").performClick()

                // Type answer & reveal -> 3 compact tabs visible and switchable
                onNodeWithTag("recall-answer-input").performTextInput("Dynamic programming uses optimal substructure.")
                waitUntil(timeoutMillis = 5_000L) {
                    appState.materialStudyState.recall?.activeAttempt?.answerText?.contains("Dynamic") == true
                }
                onNodeWithTag("recall-reveal-btn").performClick()
                waitUntil(timeoutMillis = 5_000L) {
                    appState.materialStudyState.recall?.activeAttempt?.phase == RecallPhaseDto.Revealed
                }
                onNodeWithTag("recall-tab-answer").assertIsDisplayed()
                onNodeWithTag("recall-tab-source").assertIsDisplayed()
                onNodeWithTag("recall-tab-compare").assertIsDisplayed()

                onNodeWithTag("recall-tab-answer").performClick()
                onNodeWithTag("recall-frozen-text").assertIsDisplayed()

                onNodeWithTag("recall-tab-source").performClick()
                onNodeWithTag("recall-source-page-1").assertIsDisplayed()

                runOnIdle { appState.closeRecall() }
            }
        } finally {
            client.close()
            vaultDir.deleteRecursively()
        }
    }

    @Test
    fun aiRecallPreviewConfirmAdoptIgnoreAndVisionErrorPreservesManualFindings() {
        val vaultDir = Files.createTempDirectory("saltnote-m6-ai-recall").toFile()
        val pdfFile = createRecallPdf(vaultDir, "ai-recall-book.pdf")
        val callCount = AtomicInteger(0)
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/v1/chat/completions") { ex ->
            val reqBody = ex.requestBody.readBytes().decodeToString()
            val n = callCount.incrementAndGet()
            val (status, respBody) = if (n == 1) {
                // First call rejects vision -> must NOT silently fall back!
                400 to """{"error":{"message":"Model does not support image inputs"}}"""
            } else {
                // Second call succeeds and verifies real image + cropped evidence were sent
                assertTrue(reqBody.contains("image_url"), "Expected image_url in AI recall request")
                val evMatch = Regex("""e0_[A-Za-z0-9_-]+""").find(reqBody)?.value ?: "e0_p0"
                val content = """{"findings":[
                    {"kind":"partial","evidence_ids":["$evMatch"],"answer_parts":["ink_1"],"explanation":"Good start on DP, missed overlapping subproblems.","correction":"Mention overlapping subproblems.","card_draft":{"front":"Two properties of DP?","back":"Optimal substructure and overlapping subproblems."}},
                    {"kind":"missing","evidence_ids":["$evMatch"],"answer_parts":[],"explanation":"Did not mention memoization."}
                ]}"""
                val escaped = content.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "")
                200 to """{"choices":[{"message":{"content":"$escaped"}}]}"""
            }
            val bytes = respBody.toByteArray()
            ex.responseHeaders.add("Content-Type", "application/json")
            ex.sendResponseHeaders(status, bytes.size.toLong())
            ex.responseBody.use { it.write(bytes) }
        }
        server.start()
        val port = server.address.port

        val secrets = object : SecretVault {
            override fun getSecret(keyRef: String): String = "sk-local-mock"
            override fun putSecret(keyRef: String, secretValue: String) = Unit
            override fun deleteSecret(keyRef: String) = Unit
        }
        val client = openSaltNoteClient(vaultDir.absolutePath, "test-mac", secrets)
        try {
            val owner = client.createPage("DP Chapter", mode = "study", isPrivate = false)
            val mat = client.importPageMaterialFile(owner.pageId, pdfFile.absolutePath, title = "Algo Textbook")
            client.saveRouterConfig(
                RouterConfigDto(
                    providers = listOf(
                        ProviderConfigDto(
                            id = "local_v",
                            name = "LocalVision",
                            kind = "open_ai_compatible",
                            baseUrl = "http://127.0.0.1:$port/v1",
                            model = "vision-test",
                            apiKeyRef = "vault://local_v",
                        ),
                    ),
                    defaultTextProvider = "local_v",
                    defaultVisionProvider = "local_v",
                ),
            )

            runDesktopComposeUiTest(width = 1280, height = 800) {
                val appState = SaltAppState(client, "test-mac")
                setContent { SaltNoteApp(appState) }
                waitUntil(timeoutMillis = 5_000L) { appState.allMaterials.any { it.material.materialId == mat.materialId } }
                val pdfItem = appState.allMaterials.first { it.material.materialId == mat.materialId }

                runOnIdle { appState.openRecallFromMaterial(pdfItem, resumeDraft = false) }
                waitUntil(timeoutMillis = 5_000L) { appState.materialStudyState.recall != null }
                onNodeWithTag("recall-start-btn").performClick()
                waitUntil(timeoutMillis = 5_000L) {
                    appState.materialStudyState.recall?.activeAttempt?.phase == RecallPhaseDto.Answering
                }

                // Draw handwriting + type answer + reveal
                runOnIdle {
                    appState.materialStudyState.recall?.commitInkPaths(
                        listOf(listOf(StrokeSample(30f, 30f, 0.7f, 0), StrokeSample(160f, 90f, 0.8f, 16))),
                    )
                }
                waitUntil(timeoutMillis = 5_000L) { appState.materialStudyState.recall?.strokes?.size == 1 }
                onNodeWithTag("recall-reveal-btn").performClick()
                waitUntil(timeoutMillis = 5_000L) {
                    appState.materialStudyState.recall?.activeAttempt?.phase == RecallPhaseDto.Revealed
                }
                waitUntil(timeoutMillis = 5_000L) {
                    appState.materialStudyState.recall?.sourcePageRead?.pageText?.paragraphs?.isNotEmpty() == true
                }

                // Add one manual finding first -> must survive AI error & retry!
                onNodeWithTag("recall-add-finding-btn").performClick()
                onNodeWithTag("recall-finding-explanation-input").performTextInput("Manual gap kept across AI retries")
                onNodeWithTag("recall-finding-save-btn").performClick()
                waitUntil(timeoutMillis = 5_000L) {
                    appState.materialStudyState.recall?.reviewDraft?.findings?.size == 1
                }

                // Explicitly check source paragraph & crop original PDF region
                waitUntil(timeoutMillis = 5_000L) {
                    appState.materialStudyState.recall?.sourcePageBitmap != null
                }
                onNodeWithTag("recall-crop-region-btn").assertIsDisplayed().performClick()
                waitUntil(timeoutMillis = 5_000L) {
                    appState.materialStudyState.recall?.selectedSourceCrops?.size == 1
                }
                runOnIdle {
                    val para = appState.materialStudyState.recall!!.sourcePageRead!!.pageText.paragraphs.first()
                    appState.materialStudyState.recall!!.toggleEvidenceParagraph(0, para)
                }
                assertEquals(1, appState.materialStudyState.recall?.selectedEvidenceParagraphs?.size)

                // Open AI Preview dialog -> shows manifest summary & slice previews (ink_1 + crop_1_1)
                onNodeWithTag("recall-ai-compare-btn").performClick()
                onNodeWithTag("recall-ai-preview-dialog").assertIsDisplayed()
                waitUntil(timeoutMillis = 5_000L) {
                    appState.materialStudyState.recall?.aiManifest != null
                }
                onNodeWithTag("recall-ai-manifest-summary").assertIsDisplayed()
                onNodeWithTag("recall-ai-slice-ink_1").assertIsDisplayed()

                // First send -> VisionUnsupported error; manual finding preserved & NO silent text-only retry!
                onNodeWithTag("recall-ai-confirm-send-btn").performClick()
                waitUntil(timeoutMillis = 5_000L) {
                    appState.materialStudyState.recall?.aiErrorCode == "vision_unsupported"
                }
                assertEquals(1, callCount.get(), "Vision failure must not retry text-only")
                assertEquals(1, appState.materialStudyState.recall?.reviewDraft?.findings?.size)

                // Retry preview & confirm -> receives 2 AI suggestions
                onNodeWithTag("recall-ai-refresh-preview-btn").performClick()
                waitUntil(timeoutMillis = 5_000L) {
                    appState.materialStudyState.recall?.aiManifest != null
                }
                onNodeWithTag("recall-ai-confirm-send-btn").performClick()
                waitUntil(timeoutMillis = 5_000L) {
                    appState.materialStudyState.recall?.pendingAiSuggestions?.size == 2
                }
                // Still only 1 finding in reviewDraft until user adopts!
                assertEquals(1, appState.materialStudyState.recall?.reviewDraft?.findings?.size)

                // Adopt first AI suggestion & ignore second AI suggestion
                val suggestions = appState.materialStudyState.recall!!.pendingAiSuggestions
                onNodeWithTag("recall-ai-adopt-${suggestions[0].findingId}").performClick()
                onNodeWithTag("recall-ai-ignore-${suggestions[1].findingId}").performClick()
                waitUntil(timeoutMillis = 5_000L) {
                    appState.materialStudyState.recall?.pendingAiSuggestions?.isEmpty() == true &&
                        appState.materialStudyState.recall?.reviewDraft?.findings?.size == 2
                }
                val adopted = appState.materialStudyState.recall!!.reviewDraft.findings
                    .first { it.findingId == suggestions[0].findingId }
                assertEquals(RecallFindingSourceDto.AiAdopted, adopted.source)

                // Commit -> only manual + adopted AI finding (2 total) enter Vault; ignored AI suggestion does NOT!
                onNodeWithTag("recall-open-commit-btn").performClick()
                onNodeWithTag("recall-confirm-commit-btn").performClick()
                waitUntil(timeoutMillis = 5_000L) {
                    appState.materialStudyState.recall?.activeAttempt?.phase == RecallPhaseDto.Saved
                }
                val committed = client.loadRecall(appState.materialStudyState.recall!!.activeAttempt!!.attemptId, includeInk = false)
                assertEquals(2, committed.review.findings.size)
                assertTrue(committed.review.findings.none { it.findingId == suggestions[1].findingId })
                assertEquals(1, client.listAllCards().size)

                runOnIdle { appState.closeRecall() }
            }
        } finally {
            server.stop(0)
            client.close()
            vaultDir.deleteRecursively()
        }
    }

    private fun createRecallPdf(dir: File, name: String): File {
        val out = File(dir, name)
        PDDocument().use { doc ->
            val font = PDType1Font(Standard14Fonts.FontName.HELVETICA)
            listOf(
                "Page 1: Dynamic programming solves overlapping subproblems with optimal substructure.",
                "Page 2: TCP sliding window advances on cumulative ACK and retransmits after timeout or 3 duplicate ACKs.",
                "Page 3: Congestion control transitions between slow start and congestion avoidance.",
            ).forEach { line ->
                val page = PDPage()
                doc.addPage(page)
                PDPageContentStream(doc, page).use { cs ->
                    cs.beginText()
                    cs.setFont(font, 12f)
                    cs.newLineAtOffset(60f, 700f)
                    cs.showText(line)
                    cs.endText()
                }
            }
            doc.save(out)
        }
        return out
    }
}
