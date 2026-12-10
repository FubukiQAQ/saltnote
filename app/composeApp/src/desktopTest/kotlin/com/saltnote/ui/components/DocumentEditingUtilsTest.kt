package com.saltnote.ui.components

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Test

class DocumentEditingUtilsTest {
    @Test
    fun haloUsesOnlyTheSelectedTextAndFallsBackAtTheCursor() {
        assertEquals(
            TextHaloPayload("exact", true, 6),
            resolveDocumentTextHaloPayload(TextFieldValue("prior exact after", TextRange(11, 6))),
        )
        assertEquals(
            TextHaloPayload("", false, 3),
            resolveDocumentTextHaloPayload(TextFieldValue("a  b", TextRange(3, 1))),
        )
        assertEquals(
            TextHaloPayload("", false, 2),
            resolveDocumentTextHaloPayload(TextFieldValue("a  b", TextRange(2))),
        )
    }

    @Test
    fun quickFormattingEditsAtTheSelectionAndPreservesTheWrappedRange() {
        assertEquals(
            TextFieldValue("left **word** right", TextRange(11, 7)),
            applyQuickFormat(TextFieldValue("left word right", TextRange(9, 5)), QuickFormatAction.Bold),
        )
        assertEquals(
            TextFieldValue("a` `b", TextRange(2, 3)),
            applyQuickFormat(TextFieldValue("a b", TextRange(1, 2)), QuickFormatAction.InlineCode),
        )
        val snippet = "[Slides](salt-material://123)"
        assertEquals(
            TextFieldValue("left $snippet right", TextRange(5 + snippet.length)),
            applyQuickFormat(
                TextFieldValue("left word right", TextRange(5, 9)),
                QuickFormatAction.InsertSnippet(snippet),
            ),
        )
    }

    @Test
    fun quickFormattingCentersTheCursorBetweenTheMarkers() {
        val cases = listOf(
            QuickFormatAction.Bold to "a**|**b",
            QuickFormatAction.Italic to "a*|*b",
            QuickFormatAction.Strikethrough to "a~~|~~b",
            QuickFormatAction.InlineCode to "a`|`b",
            QuickFormatAction.DisplayMath to "a\$\$\n|\n\$\$b",
            QuickFormatAction.CodeBlock to "a```\n|\n```b",
        )
        cases.forEach { (action, expected) ->
            assertEquals(value(expected), applyQuickFormat(value("a|b"), action), action.toString())
        }
    }

    @Test
    fun openingDelimitersInsertTheirMatchingClosers() {
        val pairs = listOf("()", "[]", "{}", "\"\"", "（）", "【】", "《》", "「」", "“”", "\$\$", "``")
        pairs.forEach { pair ->
            assertEquals(value("${pair[0]}|${pair[1]}"), type("|", pair.first().toString()), pair)
        }
    }

    @Test
    fun mathPairsUpgradeAndCenterOneShotEdits() {
        assertEquals(value("\$\$|\$\$"), type("\$|\$", "\$"))
        assertEquals(value("a\$\$|\$\$b"), type("a|b", "\$\$\$\$"))
        assertEquals(value("a|b"), edit("a\$\$|\$\$b", "a\$|\$\$b"))
    }

    @Test
    fun repeatedDelimitersUpgradeAndBackspaceAroundTheActualCursor() {
        assertEquals(value("**|**"), type("*|", "*"))
        assertEquals(value("***|***"), type("**|**", "*"))
        assertEquals(value("~|"), type("|", "~"))
        assertEquals(value("~~|~~"), type("~|", "~"))
        assertEquals(value("a|b"), edit("a**|**b", "a*|**b"))
        assertEquals(value("a|b"), edit("a【|】b", "a|】b"))
        assertEquals(value("(|)"), type("|", "("))
        assertEquals(value("()|"), type("(|)", ")"))
        assertEquals(value("\$\$\n|\n\$\$"), type("\$\$|\$\$", "\n"))
        assertEquals(value("```\n|\n```"), type("``|``", "`"))
        assertEquals(value("```\n|\n```"), type("``|", "`"))
    }

    @Test
    fun selectionWrappingAndImeCommitsKeepTheExpectedSelection() {
        val before = TextFieldValue("a選択b", TextRange(3, 1))
        assertEquals(TextFieldValue("a「選択」b", TextRange(4, 2)), processAutoPairEdit(before, value("a「|b"), true))
        assertEquals(value("a**| **b"), type("a|b", "** **"))

        val composing = TextFieldValue("a（）b", TextRange(3), composition = TextRange(1, 3))
        assertSame(composing, processAutoPairEdit(value("a|b"), composing, true))
        assertEquals(value("a（|）b"), processAutoPairEdit(composing, composing.copy(composition = null), true))
        val unchanged = value("a(|b")
        assertSame(unchanged, processAutoPairEdit(value("a|b"), unchanged, false))
    }

    @Test
    fun materialLinksRenderEscapedTitlesAndPassTheIdToTheOpener() {
        var opened: String? = null
        val text = parseInlineMarkdown(
            "Read [Lab \\[A\\]](salt-material://material-123) or [the site](https://example.com)",
            Color.Unspecified, Color.Unspecified, Color.Blue,
        ) { opened = it }

        assertEquals("Read Lab [A] or the site", text.text)
        val link = text.getLinkAnnotations(0, text.length).single().item as LinkAnnotation.Clickable
        assertEquals("salt-material", link.tag)
        link.linkInteractionListener?.onClick(link)
        assertEquals("material-123", opened)
    }

    @Test
    fun staleOutOfBoundsSelectionIsClampedSafely() {
        val stale = TextFieldValue("abc", TextRange(10, 20))
        assertEquals(TextHaloPayload("", false, 3), resolveDocumentTextHaloPayload(stale))
        assertEquals(TextFieldValue("abc****", TextRange(5)), applyQuickFormat(stale, QuickFormatAction.Bold))
        assertEquals(
            TextFieldValue("abc[doc](salt-material://1)", TextRange(27)),
            applyQuickFormat(stale, QuickFormatAction.InsertSnippet("[doc](salt-material://1)")),
        )
    }

    private fun type(before: String, inserted: String): TextFieldValue {
        val cursor = before.indexOf('|')
        return edit(before, before.replaceRange(cursor, cursor, inserted))
    }

    private fun edit(before: String, after: String): TextFieldValue =
        processAutoPairEdit(value(before), value(after), enabled = true)

    private fun value(markedText: String): TextFieldValue =
        TextFieldValue(markedText.replace("|", ""), TextRange(markedText.indexOf('|')))
}
