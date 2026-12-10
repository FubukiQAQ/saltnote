package com.saltnote.ui.components

import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue

data class TextHaloPayload(val selectedText: String, val hasExplicitSelection: Boolean, val anchorOffset: Int)

fun resolveDocumentTextHaloPayload(value: TextFieldValue): TextHaloPayload {
    val len = value.text.length
    val safeStart = value.selection.start.coerceIn(0, len)
    val safeEnd = value.selection.end.coerceIn(0, len)
    val safeMin = minOf(safeStart, safeEnd)
    val safeMax = maxOf(safeStart, safeEnd)
    if (safeMin < safeMax) {
        val selected = value.text.substring(safeMin, safeMax)
        if (selected.isNotBlank()) return TextHaloPayload(selected, true, safeMin)
    }
    return TextHaloPayload("", false, safeStart)
}

sealed interface QuickFormatAction {
    data object Heading : QuickFormatAction
    data object Bold : QuickFormatAction
    data object Italic : QuickFormatAction
    data object Strikethrough : QuickFormatAction
    data object InlineCode : QuickFormatAction
    data object BulletList : QuickFormatAction
    data object DisplayMath : QuickFormatAction
    data object CodeBlock : QuickFormatAction
    data class InsertSnippet(val text: String) : QuickFormatAction
}

fun applyQuickFormat(value: TextFieldValue, action: QuickFormatAction): TextFieldValue = when (action) {
    QuickFormatAction.Heading -> value.insertAtSelection("## ", block = true, replaceSelection = false)
    QuickFormatAction.Bold -> value.wrapSelection("**", "**")
    QuickFormatAction.Italic -> value.wrapSelection("*", "*")
    QuickFormatAction.Strikethrough -> value.wrapSelection("~~", "~~")
    QuickFormatAction.InlineCode -> value.wrapSelection("`", "`")
    QuickFormatAction.BulletList -> value.insertAtSelection("- ", block = true, replaceSelection = false)
    QuickFormatAction.DisplayMath -> value.wrapSelection("\$\$\n", "\n\$\$")
    QuickFormatAction.CodeBlock -> value.wrapSelection("```\n", "\n```")
    is QuickFormatAction.InsertSnippet -> value.insertAtSelection(
        action.text,
        block = '\n' in action.text,
        replaceSelection = true,
    )
}

private fun TextFieldValue.insertAtSelection(
    snippet: String,
    block: Boolean,
    replaceSelection: Boolean,
): TextFieldValue {
    val len = text.length
    val start = selection.min.coerceIn(0, len)
    val end = if (replaceSelection) selection.max.coerceIn(start, len) else start
    val inserted = if (block && start > 0 && text[start - 1] != '\n' && !snippet.startsWith('\n')) {
        "\n$snippet"
    } else {
        snippet
    }
    return copy(
        text = text.replaceRange(start, end, inserted),
        selection = TextRange(start + inserted.length),
        composition = null,
    )
}

private fun TextFieldValue.wrapSelection(left: String, right: String): TextFieldValue {
    val len = text.length
    val safeStart = selection.start.coerceIn(0, len)
    val safeEnd = selection.end.coerceIn(0, len)
    val safeMin = minOf(safeStart, safeEnd)
    val safeMax = maxOf(safeStart, safeEnd)
    val inner = text.substring(safeMin, safeMax)
    return copy(
        text = text.replaceRange(safeMin, safeMax, left + inner + right),
        selection = TextRange(safeStart + left.length, safeEnd + left.length),
        composition = null,
    )
}

private val openingDelimiters = mapOf(
    '(' to ')', '[' to ']', '{' to '}',
    '（' to '）', '【' to '】', '《' to '》', '「' to '」', '“' to '”', '"' to '"',
    '`' to '`', '$' to '$', '*' to '*', '~' to '~',
)
private val overtypeClosers = openingDelimiters.values - setOf('*', '~')
private val markdownPairs = listOf("***", "**", "~~", "\$\$", "``", "*", "~")
private val singleEmptyPairs = openingDelimiters
    .filterKeys { it != '*' && it != '~' }
    .map { (left, right) -> "$left$right" } + "''"

private fun isEmptyPair(text: String): Boolean =
    text in singleEmptyPairs || markdownPairs.any { text == it + it || text == "$it $it" }

private data class TextEdit(val start: Int, val oldEnd: Int, val inserted: String)

private fun textEdit(old: TextFieldValue, new: TextFieldValue): TextEdit {
    // Use the selections as boundaries when possible so repeated delimiters do not shift an edit.
    val prefixLimit = minOf(old.selection.min, new.selection.min)
    var start = 0
    while (start < prefixLimit && old.text[start] == new.text[start]) start++
    val suffixLimit = minOf(old.text.length - old.selection.max, new.text.length - new.selection.max)
    var suffix = 0
    while (suffix < suffixLimit && old.text[old.text.lastIndex - suffix] == new.text[new.text.lastIndex - suffix]) {
        suffix++
    }
    return TextEdit(start, old.text.length - suffix, new.text.substring(start, new.text.length - suffix))
}

private fun String.hasPairAt(cursor: Int, left: String, right: String = left): Boolean =
    cursor >= left.length && regionMatches(cursor - left.length, left, 0, left.length) &&
        regionMatches(cursor, right, 0, right.length)

private fun TextFieldValue.replaceAtCursor(before: Int, after: Int, left: String, right: String): TextFieldValue {
    val start = selection.start - before
    return copy(
        text = text.replaceRange(start, selection.start + after, left + right),
        selection = TextRange(start + left.length),
        composition = null,
    )
}

fun processAutoPairEdit(oldValue: TextFieldValue, newValue: TextFieldValue, enabled: Boolean): TextFieldValue {
    if (!enabled || newValue.composition != null) return newValue

    val oldComposition = oldValue.composition
    if (oldComposition != null && newValue.selection.collapsed) {
        val start = oldComposition.min
        val end = newValue.selection.start
        if (end >= start && oldValue.text.substring(0, start) == newValue.text.substring(0, start) &&
            oldValue.text.substring(oldComposition.max) == newValue.text.substring(end) &&
            isEmptyPair(newValue.text.substring(start, end))
        ) {
            return newValue.copy(selection = TextRange(start + (end - start) / 2))
        }
    }
    if (oldValue.text == newValue.text) return newValue

    val (start, oldEnd, inserted) = textEdit(oldValue, newValue)
    val cursor = oldValue.selection.start
    val text = oldValue.text
    if (!oldValue.selection.collapsed) {
        val opening = inserted.singleOrNull() ?: return newValue
        val closing = openingDelimiters[opening] ?: return newValue
        return if (start == oldValue.selection.min && oldEnd == oldValue.selection.max) {
            oldValue.wrapSelection(opening.toString(), closing.toString())
        } else {
            newValue
        }
    }
    if (!newValue.selection.collapsed) return newValue

    if (inserted.isEmpty() && start == cursor - 1 && oldEnd == cursor && newValue.selection.start == start) {
        val pair = markdownPairs.firstOrNull { text.hasPairAt(cursor, it) }
        if (pair != null) return oldValue.replaceAtCursor(pair.length, pair.length, "", "")
        if (cursor in 1 until text.length && text.substring(cursor - 1, cursor + 1) in singleEmptyPairs) {
            return oldValue.replaceAtCursor(1, 1, "", "")
        }
    }

    if (start != cursor || oldEnd != cursor || newValue.selection.start != cursor + inserted.length) return newValue
    if (isEmptyPair(inserted)) {
        return newValue.copy(selection = TextRange(cursor + inserted.length / 2))
    }

    val typed = inserted.singleOrNull() ?: return newValue
    val previous = text.getOrNull(cursor - 1)
    when (typed) {
        '*' -> {
            if (text.hasPairAt(cursor, "***")) return newValue
            if (text.hasPairAt(cursor, "**")) return oldValue.replaceAtCursor(2, 2, "***", "***")
            if (previous == '*') return oldValue.replaceAtCursor(1, if (text.getOrNull(cursor) == '*') 1 else 0, "**", "**")
        }
        '~' -> if (previous == '~' && !text.hasPairAt(cursor, "~~")) return oldValue.replaceAtCursor(1, 0, "~~", "~~")
        '$' -> if (text.hasPairAt(cursor, "\$") && !text.hasPairAt(cursor, "\$\$")) {
            return oldValue.replaceAtCursor(1, 1, "\$\$", "\$\$")
        }
        '\n' -> if (text.hasPairAt(cursor, "\$\$")) {
            return oldValue.replaceAtCursor(2, 2, "\$\$\n", "\n\$\$")
        }
        '`' -> when {
            text.hasPairAt(cursor, "``") -> return oldValue.replaceAtCursor(2, 2, "```\n", "\n```")
            text.hasPairAt(cursor, "`") -> return oldValue.replaceAtCursor(1, 1, "``", "``")
            cursor >= 2 && text.regionMatches(cursor - 2, "``", 0, 2) ->
                return oldValue.replaceAtCursor(2, 0, "```\n", "\n```")
        }
    }

    if (typed in overtypeClosers && typed == text.getOrNull(cursor)) {
        return oldValue.copy(selection = TextRange(cursor + 1), composition = null)
    }
    if (typed == '*' || typed == '~') return newValue
    if (typed == '"' && (previous == '\\' || previous?.isLetterOrDigit() == true)) return newValue
    if (typed == '$' && (previous == '\\' || previous?.isDigit() == true)) return newValue
    val closing = openingDelimiters[typed] ?: return newValue
    return oldValue.replaceAtCursor(0, 0, typed.toString(), closing.toString())
}
