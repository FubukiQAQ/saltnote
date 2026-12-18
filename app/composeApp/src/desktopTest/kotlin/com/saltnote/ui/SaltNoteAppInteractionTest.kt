package com.saltnote.ui

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextInputSelection
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.runDesktopComposeUiTest
import androidx.compose.ui.text.TextRange
import com.saltnote.bridge.InboxKindDto
import com.saltnote.ui.components.DocumentEditorView
import com.saltnote.ui.i18n.AppLanguage
import com.saltnote.ui.i18n.LocalSaltStrings
import com.saltnote.ui.i18n.stringsFor
import com.saltnote.ui.screens.SettingsScreen
import com.saltnote.ui.state.DocumentLayoutMode
import com.saltnote.ui.theme.SaltNoteTheme
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

@OptIn(ExperimentalTestApi::class)
class SaltNoteAppInteractionTest {
    @Test
    fun settingsResponsiveCategoriesPreserveUnsavedDraftsAndPersistPreferences() {
        val strings = stringsFor(AppLanguage.En)
        val labels = strings.v05BetaStrings
        val settingsLabels = strings.v071BetaStrings
        for (isCompact in listOf(false, true)) {
            withWorkflowVault { vault ->
                var expectedAutoPair = false
                vault.withState {
                    val state = this
                    val client = state.client
                    val initialPrefs = client.getUiPrefs()
                    expectedAutoPair = !initialPrefs.editorAutoPairDelimiters
                    val provider = client.getRouterConfig().providers.first()
                    val draftUrl = "https://example.invalid/v1"
                    runDesktopComposeUiTest(
                        width = if (isCompact) 540 else 1200,
                        height = if (isCompact) 940 else 800,
                    ) {
                        setContent {
                            CompositionLocalProvider(LocalSaltStrings provides strings) {
                                SaltNoteTheme { SettingsScreen(state = state, isCompact = isCompact) }
                            }
                        }

                        fun selectCategory(title: String, fromDetail: Boolean = true) {
                            if (isCompact && fromDetail) {
                                onNodeWithContentDescription(settingsLabels.backToCategories).performClick()
                            }
                            onNode(hasText(title) and hasClickAction()).performScrollTo().performClick()
                        }

                        if (isCompact) {
                            onNodeWithText(strings.languageCardTitle).assertDoesNotExist()
                            selectCategory(labels.settingsCategoryGeneral, fromDetail = false)
                        }
                        onNodeWithText(strings.languageCardTitle).assertIsDisplayed()
                        selectCategory(labels.settingsCategoryIntelligence)
                        onNodeWithText(settingsLabels.embeddingAndIndexSectionTitle).assertIsDisplayed()
                        selectCategory(labels.settingsCategoryAbout)
                        onNodeWithText(
                            "${com.saltnote.ui.screens.SALTNOTE_VERSION_LABEL} (${com.saltnote.ui.screens.SALTNOTE_VERSION_NAME})",
                        ).assertIsDisplayed()
                        selectCategory(labels.settingsCategoryGeneral)
                        onNodeWithText(strings.darkThemeTitle).assertIsDisplayed()
                        selectCategory(labels.settingsCategoryAi)
                        val providerHeader = onNode(hasText(provider.name) and hasContentDescription(strings.expandDetails))
                        val baseUrl = onNode(hasSetTextAction() and hasText(strings.apiUrlLabel))
                        waitUntil(timeoutMillis = 8_000) { state.routerConfig != null }
                        baseUrl.assertDoesNotExist()
                        providerHeader.performScrollTo().performClick()
                        baseUrl.performScrollTo().performTextReplacement(draftUrl)
                        onNodeWithText(settingsLabels.aiUnsavedBanner).assertIsDisplayed()

                        selectCategory(labels.settingsCategoryStorageEditor)
                        onNode(
                            hasText(labels.autoPairDelimitersTitle) and
                                SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Switch),
                        ).performScrollTo().performClick()
                        runOnIdle {
                            assertEquals(!initialPrefs.editorAutoPairDelimiters, state.editorAutoPairDelimiters)
                            assertEquals(state.editorAutoPairDelimiters, state.uiPrefs.editorAutoPairDelimiters)
                        }
                        waitUntil(timeoutMillis = 8_000) {
                            client.getUiPrefs().editorAutoPairDelimiters != initialPrefs.editorAutoPairDelimiters
                        }

                        selectCategory(labels.settingsCategoryAi)
                        onNodeWithText(settingsLabels.aiUnsavedBanner).assertIsDisplayed()
                        onNode(hasText(draftUrl) and hasSetTextAction()).performScrollTo().assertIsDisplayed()
                        assertEquals(provider.baseUrl, client.getRouterConfig().providers.first().baseUrl)

                        onNodeWithText(labels.settingsDiscardChanges).performClick()
                        onNodeWithText(settingsLabels.aiUnsavedBanner).assertDoesNotExist()
                        onNode(hasSetTextAction() and hasText(draftUrl)).assertDoesNotExist()
                    }
                }
                vault.open().use { reopened ->
                    assertEquals(expectedAutoPair, reopened.getUiPrefs().editorAutoPairDelimiters)
                }
            }
        }
    }

    @Test
    fun documentEditorSelectionHaloSendsOnlySelectedText() = withWorkflowVault { vault ->
        val strings = stringsFor(AppLanguage.En)
        val client = vault.open()
        val selectedText = "the exact phrase"
        val original = "# Heading\n\nFirst paragraph.\n\nThis contains $selectedText.\n\nFinal paragraph."
        val markdown = mutableStateOf(original)
        val page = client.createPage("Selection", "study", false, emptyList(), original)
        val calls = mutableListOf<Triple<String, String, Int>>()
        var reportedSelection = TextRange.Zero
        val start = original.indexOf(selectedText)
        val cursor = original.indexOf("Final")

        runDesktopComposeUiTest(width = 1200, height = 800) {
            setContent {
                CompositionLocalProvider(LocalSaltStrings provides strings) {
                    SaltNoteTheme {
                        DocumentEditorView(
                            client = client,
                            pageId = page.pageId,
                            markdown = markdown.value,
                            syncVersion = 0L,
                            stylusOnlyMode = false,
                            onToggleStylusOnly = {},
                            onMarkdownChange = { markdown.value = it },
                            onInsertInlineCanvas = {},
                            onTriggerTextHalo = { preset, selection, offset ->
                                calls.add(Triple(preset, selection, offset))
                            },
                            onInlineStrokePersisted = {},
                            onSelectionChanged = { reportedSelection = it },
                            layoutMode = DocumentLayoutMode.EditOnly,
                        )
                    }
                }
            }
            val editor = onNode(hasSetTextAction())
            val selection = TextRange(start, start + selectedText.length)
            editor.performTextInputSelection(selection)
            runOnIdle { assertEquals(selection, reportedSelection) }
            onNodeWithText(strings.saltHaloToolsLabel).performClick()
            onNodeWithText(strings.amberExpandChip).performClick()
            runOnIdle { assertEquals(listOf(Triple("builtin.amber_expand", selectedText, start)), calls) }

            editor.performTextInputSelection(TextRange(cursor))
            onNodeWithText(strings.saltHaloToolsLabel).performClick()
            onNodeWithText(strings.socraticTutorChip).performClick()
            runOnIdle {
                assertEquals(Triple("builtin.emerald_tutor", "", cursor), calls.last())
                assertEquals(2, calls.size)
                markdown.value = "Short"
            }
            runOnIdle { assertEquals(TextRange(5), reportedSelection) }
        }
    }

    @Test
    fun compactHomeFirstLaunchCapturesAPrivateNoteThroughTheActualDialogs() = withWorkflowVault { vault ->
        val strings = stringsFor(AppLanguage.En)
        val text = "Remember the last train from the science museum."

        vault.withState {
            val state = this
            val client = state.client
            runDesktopComposeUiTest(width = 540, height = 940) {
                setContent { SaltNoteApp(state) }
                waitUntil(timeoutMillis = 8_000) {
                    onAllNodes(hasText(strings.startUsing)).fetchSemanticsNodes().size == 1
                }
                onNodeWithText(strings.startUsing).performClick()
                onNodeWithContentDescription(strings.quickCaptureTitle).performClick()
                val insideDialog = hasAnyAncestor(isDialog())
                onNode(hasText(strings.captureText) and insideDialog).performClick()
                onNodeWithText(strings.save).assertIsNotEnabled()
                onNode(hasSetTextAction() and insideDialog).performTextInput(text)
                onNode(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Switch) and insideDialog)
                    .performClick()
                onNodeWithText(strings.save).assertIsEnabled().performClick()
                waitUntil(timeoutMillis = 8_000) { client.listInboxItems().any { it.textNote == text } }
            }
        }

        val captured = vault.open().use { it.listInboxItems().single() }
        assertEquals(text, captured.textNote)
        assertEquals(InboxKindDto.QuickText, captured.kind)
        assertTrue(captured.isPrivate)
    }
}
