package com.saltnote.ui

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.runDesktopComposeUiTest
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.saltnote.bridge.FsrsCardStateDto
import com.saltnote.bridge.SaltNoteClient
import com.saltnote.ui.i18n.AppLanguage
import com.saltnote.ui.i18n.LocalSaltStrings
import com.saltnote.ui.i18n.stringsFor
import com.saltnote.ui.screens.FsrsReviewScreen
import com.saltnote.ui.screens.resolveSwipeRating
import com.saltnote.ui.state.SaltAppState
import com.saltnote.ui.theme.InMemoryAppearanceStore
import com.saltnote.ui.theme.SaltNoteTheme
import org.apache.pdfbox.pdmodel.PDDocument
import org.apache.pdfbox.pdmodel.PDPage
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.util.concurrent.atomic.AtomicBoolean

class ReviewActionsBoundsTest {

    @Test
    fun swipeRatingResolverUsesConsistentDensityThresholdsAndGuards() {
        assertNull(resolveSwipeRating(-150f, 0f, revealed = false, enabled = true))
        assertNull(resolveSwipeRating(150f, 0f, revealed = true, enabled = false))
        assertNull(resolveSwipeRating(50f, -30f, revealed = true, enabled = true))
        assertEquals(1, resolveSwipeRating(-100f, 0f, revealed = true, enabled = true))
        assertEquals(3, resolveSwipeRating(100f, 0f, revealed = true, enabled = true))
        assertEquals(4, resolveSwipeRating(10f, -90f, revealed = true, enabled = true))
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun reviewAnswerHiddenBeforeRevealAllFourRatingsFitAtNarrowAndLargeFontAndFailureDoesNotAdvance() =
        withWorkflowVault { vault ->
            vault.open().use { native ->
                val failSubmit = AtomicBoolean(true)
                val submittedRatings = mutableListOf<Int>()
                val wrapped = object : SaltNoteClient by native {
                    override fun submitCardReview(
                        pageId: String,
                        cardId: String,
                        rating: Int,
                        durationMs: Int,
                    ): FsrsCardStateDto {
                        submittedRatings.add(rating)
                        check(!failSubmit.get()) { "Injected review write error" }
                        return native.submitCardReview(pageId, cardId, rating, durationMs)
                    }
                }
                val state = SaltAppState(wrapped, "Desktop-ReviewBounds", appearanceStore = InMemoryAppearanceStore())
                val strings = stringsFor(AppLanguage.ZhCn)
                try {
                    runDesktopComposeUiTest(width = 360, height = 800) {
                        setContent {
                            CompositionLocalProvider(LocalSaltStrings provides strings) {
                                SaltNoteTheme(compactTypography = true) {
                                    FsrsReviewScreen(state = state, isCompact = true)
                                }
                            }
                        }
                        waitUntil(timeoutMillis = 8_000) { state.routerConfig != null }
                        runOnIdle {
                            state.createManualFlashcard("What is Stokes' theorem?", "SECRET-ANSWER-BOUNDARY-INTEGRAL")
                            state.createManualFlashcard("Second card front?", "SECOND-ANSWER-BODY")
                        }
                        waitUntil(timeoutMillis = 8_000) { state.allCards.size >= 2 }
                        runOnIdle { state.startMicroReviewSession() }
                        waitUntil(timeoutMillis = 8_000) { state.microSessionPlan?.cards?.size == 2 }
                        val firstAnswer = requireNotNull(state.microSessionPlan?.cards?.firstOrNull()?.back)

                        // Answer must NOT exist in semantics tree prior to reveal
                        assertEquals(0, onAllNodesWithText(firstAnswer, substring = true).fetchSemanticsNodes().size)

                        // Reveal button has non-zero bounds inside 360x800 viewport
                        val reveal = onNodeWithText(strings.showAnswer)
                        reveal.assertIsDisplayed()
                        val revealBounds = reveal.getUnclippedBoundsInRoot()
                        assertTrue(revealBounds.right > revealBounds.left)
                        assertTrue(revealBounds.bottom <= 800.dp)
                        reveal.performClick()

                        // Revealed answer is visible, and all 4 rating buttons have non-zero bounds inside viewport
                        onNodeWithText(firstAnswer, substring = true).assertIsDisplayed()
                        val ratingLabels = listOf(strings.ratingAgain, strings.ratingHard, strings.ratingGood, strings.ratingEasy)
                        ratingLabels.forEach { label ->
                            val node = onNodeWithText(label)
                            node.assertIsDisplayed()
                            val b = node.getUnclippedBoundsInRoot()
                            assertTrue(b.right - b.left >= 40.dp, "$label width too narrow: ${b.right - b.left}")
                            assertTrue(b.bottom - b.top >= 44.dp, "$label height too short: ${b.bottom - b.top}")
                            assertTrue(b.bottom <= 800.dp, "$label clipped below viewport: ${b.bottom}")
                        }

                        // Failing rating write must NOT advance card and keeps current card revealed for retry
                        onNodeWithText(strings.ratingGood).performClick()
                        waitUntil(timeoutMillis = 8_000) { submittedRatings.size == 1 && !state.isSubmittingMicroRating }
                        assertEquals(3, submittedRatings.last())
                        assertEquals(0, state.microSessionIndex)
                        assertTrue(state.currentCardRevealed)

                        // Retry succeeds and advances to next card
                        failSubmit.set(false)
                        onNodeWithText(strings.ratingGood).performClick()
                        waitUntil(timeoutMillis = 8_000) { state.microSessionIndex == 1 && !state.isSubmittingMicroRating }
                        assertFalse(state.currentCardRevealed)
                    }

                    // Verify 2.0x font scale at 320x640 switches cleanly to 2x2 grid with non-zero bounds
                    runDesktopComposeUiTest(width = 320, height = 640) {
                        setContent {
                            val baseDensity = LocalDensity.current
                            CompositionLocalProvider(
                                LocalSaltStrings provides strings,
                                LocalDensity provides Density(baseDensity.density, fontScale = 2.0f),
                            ) {
                                SaltNoteTheme(compactTypography = true) {
                                    FsrsReviewScreen(state = state, isCompact = true)
                                }
                            }
                        }
                        runOnIdle { state.revealCurrentCard() }
                        waitForIdle()
                        val againBounds = onNodeWithText(strings.ratingAgain).getUnclippedBoundsInRoot()
                        val goodBounds = onNodeWithText(strings.ratingGood).getUnclippedBoundsInRoot()
                        assertTrue(againBounds.right - againBounds.left >= 60.dp, "2x2 grid Again width=${againBounds.right - againBounds.left}")
                        assertTrue(goodBounds.top >= againBounds.bottom - 1.dp, "2x2 grid should stack Good below Again")
                        assertTrue(goodBounds.bottom <= 640.dp, "2x2 grid must fit inside 640dp viewport")
                    }
                } finally {
                    state.dispose()
                }
            }
        }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun pdfReaderCompact360KeepsPageControlsUncrushedAndClickable() = withWorkflowVault { vault ->
        vault.open().use { client ->
            val pdfFile = vault.directory.resolve("bounds-360.pdf")
            PDDocument().use { doc ->
                repeat(4) { doc.addPage(PDPage()) }
                doc.save(pdfFile)
            }
            val page = client.createPage("PDF Note")
            val material = client.addPageMaterialLocalLink(
                page.pageId,
                "Compact Bounds PDF",
                pdfFile.name,
                "pdf",
                fileSizeBytes = pdfFile.length(),
                localUriOrPath = pdfFile.absolutePath,
            )
            val item = client.listPageMaterials(page.pageId).single { it.material.materialId == material.materialId }
            val state = SaltAppState(client, "Desktop-PdfBounds", appearanceStore = InMemoryAppearanceStore())
            val strings = stringsFor(AppLanguage.En)
            val labels = strings.v08BetaStrings
            try {
                state.openMaterial(item)
                runDesktopComposeUiTest(width = 360, height = 800) {
                    setContent {
                        CompositionLocalProvider(LocalSaltStrings provides strings) {
                            SaltNoteTheme(compactTypography = true) {
                                MaterialStudyHost(state, compact = true)
                            }
                        }
                    }
                    waitUntil(timeoutMillis = 8_000) { state.materialStudyState.reader?.canPosition == true }
                    val prev = onNodeWithContentDescription(labels.previousPage)
                    val counter = onNodeWithTag("pdf-page-counter")
                    val next = onNodeWithContentDescription(labels.nextPage)
                    prev.assertIsDisplayed()
                    counter.assertIsDisplayed()
                    next.assertIsDisplayed()

                    val prevBounds = prev.getUnclippedBoundsInRoot()
                    val counterBounds = counter.getUnclippedBoundsInRoot()
                    val nextBounds = next.getUnclippedBoundsInRoot()
                    assertTrue(prevBounds.right - prevBounds.left >= 44.dp, "prev width=${prevBounds.right - prevBounds.left}")
                    assertTrue(counterBounds.right - counterBounds.left >= 40.dp, "counter width=${counterBounds.right - counterBounds.left}")
                    assertTrue(nextBounds.right - nextBounds.left >= 44.dp, "next width=${nextBounds.right - nextBounds.left}")
                    assertTrue(nextBounds.right <= 360.dp, "next overflows 360dp: ${nextBounds.right}")

                    next.performClick()
                    onNodeWithText("2 / 4").assertIsDisplayed()
                    runOnIdle { state.closePdfReader() }
                }
            } finally {
                state.dispose()
            }
        }
    }
}
