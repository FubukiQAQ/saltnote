package com.saltnote.ui

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.runDesktopComposeUiTest
import androidx.compose.ui.text.TextRange
import com.saltnote.ui.components.DocumentEditorView
import com.saltnote.ui.components.MdBlock
import com.saltnote.ui.components.parseMarkdownBlocks
import com.saltnote.ui.components.stripDuplicateLeadingH1
import com.saltnote.ui.i18n.AppLanguage
import com.saltnote.ui.i18n.LocalSaltStrings
import com.saltnote.ui.i18n.stringsFor
import com.saltnote.ui.state.DocumentLayoutMode
import com.saltnote.ui.state.NavTab
import com.saltnote.ui.state.SaltAppState
import com.saltnote.ui.theme.AppearanceMode
import com.saltnote.ui.theme.InMemoryAppearanceStore
import com.saltnote.ui.theme.ReadingFace
import com.saltnote.ui.theme.SaltNoteTheme
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ThemeSwitchPreservesDraftTest {

    @Test
    fun displayLayerH1DeduplicationHidesMatchingTitleWithoutMutatingSource() {
        val rawMarkdown = "# Linear Algebra\n\n## 1. Eigenvalues\n\nBody paragraph."
        val blocks = parseMarkdownBlocks(rawMarkdown.lines())
        val deduped = stripDuplicateLeadingH1(blocks, "Linear Algebra")
        assertTrue(deduped.none { it is MdBlock.Heading && it.level == 1 })
        assertTrue(deduped.any { it is MdBlock.Heading && it.level == 2 && it.text == "1. Eigenvalues" })

        // Different H1 stays visible
        val kept = stripDuplicateLeadingH1(blocks, "Different Page Title")
        assertTrue(kept.any { it is MdBlock.Heading && it.level == 1 && it.text == "Linear Algebra" })
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun switchingThemePreservesUnsavedDraftSelectionAndReviewCard() = withWorkflowVault { vault ->
        vault.open().use { client ->
            val store = InMemoryAppearanceStore()
            val state = SaltAppState(client, "Desktop-ThemeDraft", appearanceStore = store)
            val strings = stringsFor(AppLanguage.ZhCn)
            try {
                state.uiLanguage = AppLanguage.ZhCn.code
                val draftText = "# Quantum Mechanics\n\nUnsaved Schrödinger derivation draft."
                val expectedSelection = TextRange(24, 35)
                runDesktopComposeUiTest(width = 1280, height = 820) {
                    setContent {
                        SaltNoteApp(state)
                    }
                    waitUntil(timeoutMillis = 8_000) { state.routerConfig != null }
                    runOnIdle {
                        state.showOnboarding = false
                        state.createNewPage("Quantum Mechanics", "study", isPrivate = false)
                    }
                    waitUntil(timeoutMillis = 8_000) { state.activePage?.meta?.title == "Quantum Mechanics" }
                    val pageId = requireNotNull(state.activePage?.meta?.pageId)

                    runOnIdle {
                        state.onBodyMarkdownEdited(draftText)
                        state.activeDocumentSelection = expectedSelection
                    }

                    // Toggle Light -> Dark -> System while editing
                    runOnIdle { state.setAppearanceMode(AppearanceMode.Dark) }
                    waitForIdle()
                    assertEquals(AppearanceMode.Dark, state.appearancePrefs.mode)
                    assertEquals(pageId, state.activePage?.meta?.pageId)
                    assertEquals(draftText, state.editableBody)
                    assertEquals(expectedSelection, state.activeDocumentSelection)

                    runOnIdle { state.setReadingFace(ReadingFace.Serif) }
                    waitForIdle()
                    assertEquals(ReadingFace.Serif, state.appearancePrefs.reading)
                    assertEquals(draftText, state.editableBody)
                    assertEquals(expectedSelection, state.activeDocumentSelection)

                    runOnIdle { state.resetAppearanceToSystem() }
                    waitForIdle()
                    assertEquals(pageId, state.activePage?.meta?.pageId)
                    assertEquals(draftText, state.editableBody)

                    // Switch to Review with a manual card, reveal it, toggle theme, verify revealed & index preserved
                    runOnIdle {
                        state.createManualFlashcard("What is Planck's constant?", "6.626e-34 J*s")
                    }
                    waitUntil(timeoutMillis = 8_000) { state.allCards.isNotEmpty() }
                    runOnIdle {
                        state.navigateToTab(NavTab.Review)
                        state.startMicroReviewSession()
                    }
                    waitUntil(timeoutMillis = 8_000) { state.microSessionPlan?.cards?.isNotEmpty() == true }
                    val card = requireNotNull(state.microSessionPlan?.cards?.first())
                    runOnIdle {
                        state.revealCurrentCard()
                        state.setAppearanceMode(AppearanceMode.Dark)
                    }
                    waitForIdle()
                    assertTrue(state.currentCardRevealed)
                    assertEquals(0, state.microSessionIndex)
                    assertEquals(card.cardId, state.microSessionPlan?.cards?.get(state.microSessionIndex)?.cardId)
                }
            } finally {
                state.dispose()
            }
        }
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun newStudyNoteTriggersOneShotEditOnlyAutoFocusAndPlacesCursorAfterHeading() = withWorkflowVault { vault ->
        vault.open().use { client ->
            val strings = stringsFor(AppLanguage.En)
            val page = client.createPage(
                title = "Thermodynamics",
                mode = "study",
                isPrivate = false,
                tags = listOf("physics"),
                initialMarkdown = "# Thermodynamics\n\n",
            )
            var currentLayout = DocumentLayoutMode.PreviewOnly
            var currentSelection = TextRange.Zero
            var autoFocusPending = true

            runDesktopComposeUiTest(width = 1000, height = 760) {
                setContent {
                    CompositionLocalProvider(LocalSaltStrings provides strings) {
                        SaltNoteTheme {
                            DocumentEditorView(
                                client = client,
                                pageId = page.pageId,
                                pageTitle = "Thermodynamics",
                                markdown = "# Thermodynamics\n\n",
                                syncVersion = 0L,
                                stylusOnlyMode = false,
                                onToggleStylusOnly = {},
                                onMarkdownChange = {},
                                onInsertInlineCanvas = {},
                                onTriggerTextHalo = { _, _, _ -> },
                                onInlineStrokePersisted = {},
                                layoutMode = currentLayout,
                                onLayoutModeChange = { currentLayout = it },
                                onSelectionChanged = { currentSelection = it },
                                autoFocusNewDoc = autoFocusPending,
                                onAutoFocusConsumed = { autoFocusPending = false },
                            )
                        }
                    }
                }
                waitForIdle()
                assertEquals(DocumentLayoutMode.EditOnly, currentLayout)
                assertFalse(autoFocusPending)
                assertEquals("# Thermodynamics\n\n".length, currentSelection.start)
                assertEquals(currentSelection.start, currentSelection.end)
            }
        }
    }
}
