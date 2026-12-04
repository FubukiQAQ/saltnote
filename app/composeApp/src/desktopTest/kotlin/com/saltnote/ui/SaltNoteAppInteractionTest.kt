package com.saltnote.ui

import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.runDesktopComposeUiTest
import com.saltnote.bridge.InboxKindDto
import com.saltnote.ui.i18n.AppLanguage
import com.saltnote.ui.i18n.stringsFor
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

@OptIn(ExperimentalTestApi::class)
class SaltNoteAppInteractionTest {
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

        val captured = vault.open().listInboxItems().single()
        assertEquals(text, captured.textNote)
        assertEquals(InboxKindDto.QuickText, captured.kind)
        assertTrue(captured.isPrivate)
    }
}
