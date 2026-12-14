package dev.graft.app.ai.ui.markdown

import android.content.Context
import android.content.Intent
import android.net.Uri

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.ui.draw.clip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.KeyboardArrowDown

import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue

import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

import dev.graft.app.ai.ui.components.CodeCard
import dev.graft.app.ai.ui.components.displayLanguage
import dev.graft.app.ai.ui.theme.MonoFamily

import kotlinx.coroutines.delay

/**
 * Lightweight Markdown renderer for AI/chat responses.
 *
 * Supported:
 * - # through #### headings
 * - **bold**
 * - *italic*
 * - ~~strikethrough~~
 * - `inline code`
 * - [links](url)
 * - unordered lists
 * - ordered lists
 * - blockquotes
 * - fenced code blocks
 * - streaming/incomplete code blocks
 *
 * This is intentionally dependency-free so it works with the existing Compose setup.
 */

/* -------------------------------------------------------------------------- */
/* Markdown model                                                             */
/* -------------------------------------------------------------------------- */

private sealed class MdBlock {

    data class Text(
        val content: String
    ) : MdBlock()

    data class Code(
        val language: String?,
        val code: String,
        val isOpen: Boolean
    ) : MdBlock()
}

/* -------------------------------------------------------------------------- */
/* Markdown patterns                                                          */
/* -------------------------------------------------------------------------- */

private val FENCE_LINE =
    Regex("^\\s*`{3,}\\s*([^\\s`]*)\\s*$")

private val HEADER_LINE =
    Regex("^\\s*(#{1,6})\\s+(.+?)\\s*$")

/** groups: 1 = indentation, 2 = marker, 3 = text */
private val BULLET_LINE =
    Regex("^(\\s*)([-*+])\\s+(.+)$")

/** groups: 1 = indentation, 2 = number, 3 = text */
private val NUMBERED_LINE =
    Regex("^(\\s*)(\\d+)[.)]\\s+(.+)$")

private val TASK_ITEM = Regex("^\\[([ xX])]\\s+(.*)$")

private val QUOTE_LINE =
    Regex("^\\s*>\\s?(.*)$")

private val HORIZONTAL_RULE =
    Regex("^\\s*([-*_])(?:\\s*\\1){2,}\\s*$")

/*
 * Inline Markdown parser.
 *
 * Order matters:
 * 1. links
 * 2. code
 * 3. bold
 * 4. strikethrough
 * 5. italic
 */
private val INLINE_TOKEN = Regex(
    "(`+)(.+?)\\1" +                                                       // 1,2  `code` (matching backtick runs)
        "|\\[([^\\]]+)]\\(([^)\\s]+)(?:\\s+\"[^\"]*\")?\\)" +                 // 3,4  [label](url)
        "|\\*\\*(?=\\S)(.+?)(?<=\\S)\\*\\*" +                                // 5    **bold**
        "|__(?=\\S)(.+?)(?<=\\S)__" +                                       // 6    __bold__
        "|~~(.+?)~~" +                                                       // 7    ~~strike~~
        "|(?<![*\\w])\\*(?=[^\\s*])([^*\\n]+?)(?<![\\s*])\\*(?![*\\w])" +      // 8    *italic*
        "|(?<!\\w)_(?=[^\\s_])([^_\\n]+?)(?<![\\s_])_(?!\\w)"                  // 9    _italic_ (never inside snake_case)
)

/* -------------------------------------------------------------------------- */
/* Markdown block parser                                                      */
/* -------------------------------------------------------------------------- */

/**
 * Converts the raw AI response into text/code blocks.
 *
 * Important streaming behavior:
 * If an opening fence has arrived but the closing fence has not arrived yet,
 * the remaining content becomes an open Code block instead of leaking the
 * backticks into the normal text renderer.
 */
private fun splitMarkdownBlocks(raw: String): List<MdBlock> {
    if (raw.isEmpty()) return emptyList()

    val lines = raw.replace("\r\n", "\n").replace('\r', '\n').split("\n")

    val blocks = mutableListOf<MdBlock>()
    val textBuffer = StringBuilder()

    fun flushText() {
        if (textBuffer.isNotEmpty()) {
            blocks += MdBlock.Text(
                content = textBuffer.toString().trimEnd('\n')
            )
            textBuffer.clear()
        }
    }

    var index = 0

    while (index < lines.size) {
        val fenceMatch = FENCE_LINE.matchEntire(lines[index])

        if (fenceMatch == null) {
            textBuffer.append(lines[index])

            if (index < lines.lastIndex) {
                textBuffer.append('\n')
            }

            index++
            continue
        }

        /* Opening fence */
        flushText()

        val language = fenceMatch
            .groupValues
            .getOrNull(1)
            ?.trim()
            ?.ifBlank { null }

        val codeLines = mutableListOf<String>()

        var cursor = index + 1
        var closed = false

        while (cursor < lines.size) {
            if (FENCE_LINE.matches(lines[cursor])) {
                closed = true
                break
            }

            codeLines += lines[cursor]
            cursor++
        }

        blocks += MdBlock.Code(
            language = language,
            code = codeLines.joinToString("\n").trimEnd(),
            isOpen = !closed
        )

        index = if (closed) {
            cursor + 1
        } else {
            lines.size
        }
    }

    flushText()

    return blocks
}

/* -------------------------------------------------------------------------- */
/* Inline renderer                                                            */
/* -------------------------------------------------------------------------- */

/**
 * Pure Kotlin Markdown inline renderer.
 *
 * This function deliberately does NOT call MaterialTheme, remember(), or any
 * other @Composable API. That prevents the compiler errors that occurred in
 * the previous Markdown.kt.
 */
private fun renderInline(
    line: String,
    codeBackground: Color,
    linkColor: Color = Color.Unspecified
): AnnotatedString = buildAnnotatedString { appendInline(line, codeBackground, linkColor) }

/**
 * Styles nest: code inside bold, a link whose label has italics, bold inside a list item.
 * Only code spans are verbatim (never re-parsed), exactly as in Markdown.
 */
private fun AnnotatedString.Builder.appendInline(line: String, codeBackground: Color, linkColor: Color) {
    var cursor = 0
    for (m in INLINE_TOKEN.findAll(line)) {
        if (m.range.first > cursor) append(line.substring(cursor, m.range.first))
        val g = m.groups
        when {
            g[2] != null -> {
                // CommonMark: one space of padding inside the backticks is not part of the code.
                var code = g[2]!!.value
                if (code.length > 2 && code.startsWith(" ") && code.endsWith(" ")) code = code.substring(1, code.length - 1)
                withStyle(SpanStyle(fontFamily = MonoFamily, background = codeBackground)) {
                    append(" ")
                    append(code)
                    append(" ")
                }
            }
            g[3] != null -> withStyle(
                SpanStyle(color = linkColor, textDecoration = androidx.compose.ui.text.style.TextDecoration.Underline)
            ) { appendInline(g[3]!!.value, codeBackground, linkColor) } // the URL itself is intentionally not shown
            g[5] != null -> withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { appendInline(g[5]!!.value, codeBackground, linkColor) }
            g[6] != null -> withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { appendInline(g[6]!!.value, codeBackground, linkColor) }
            g[7] != null -> withStyle(SpanStyle(textDecoration = androidx.compose.ui.text.style.TextDecoration.LineThrough)) {
                appendInline(g[7]!!.value, codeBackground, linkColor)
            }
            g[8] != null -> withStyle(SpanStyle(fontStyle = FontStyle.Italic)) { appendInline(g[8]!!.value, codeBackground, linkColor) }
            g[9] != null -> withStyle(SpanStyle(fontStyle = FontStyle.Italic)) { appendInline(g[9]!!.value, codeBackground, linkColor) }
            else -> append(m.value)
        }
        cursor = m.range.last + 1
    }
    if (cursor < line.length) append(line.substring(cursor))
}

/* -------------------------------------------------------------------------- */
/* Tables                                                                     */
/* -------------------------------------------------------------------------- */

/** "•" for top-level items, "◦" for nested ones, and a box for - [ ] / - [x] task items. */
private fun bulletGlyph(indent: String, text: String): String {
    val task = TASK_ITEM.find(text.trim())
    return when {
        task != null -> if (task.groupValues[1].isBlank()) "☐" else "☑"
        indent.replace("\t", "    ").length >= 2 -> "◦"
        else -> "•"
    }
}

private fun bulletText(text: String): String {
    val trimmed = text.trim()
    return TASK_ITEM.find(trimmed)?.groupValues?.get(2) ?: trimmed
}

private class TableData(val header: List<String>, val rows: List<List<String>>, val consumed: Int)

private val TABLE_SEPARATOR = Regex("^\\s*\\|?\\s*:?-{2,}:?\\s*(\\|\\s*:?-{2,}:?\\s*)*\\|?\\s*$")

/** Splits a table row on pipes, except pipes inside `code`. */
private fun splitTableRow(line: String): List<String> {
    val trimmed = line.trim()
    val cells = ArrayList<String>()
    val cur = StringBuilder()
    var inCode = false
    for (ch in trimmed) {
        when {
            ch == '`' -> { inCode = !inCode; cur.append(ch) }
            ch == '|' && !inCode -> { cells += cur.toString().trim(); cur.setLength(0) }
            else -> cur.append(ch)
        }
    }
    cells += cur.toString().trim()
    var out: List<String> = cells
    if (trimmed.startsWith("|") && out.isNotEmpty()) out = out.drop(1)
    if (trimmed.endsWith("|") && out.isNotEmpty()) out = out.dropLast(1)
    return out
}

/** A GitHub-style table starting at [start]: a header row, a |---|---| row, then body rows. */
private fun parseTable(lines: List<String>, start: Int): TableData? {
    if (start + 1 >= lines.size || !lines[start].contains('|')) return null
    val separator = lines[start + 1]
    if (!separator.contains('-') || !TABLE_SEPARATOR.matches(separator)) return null
    val header = splitTableRow(lines[start])
    if (header.isEmpty()) return null
    val rows = ArrayList<List<String>>()
    var i = start + 2
    while (i < lines.size && lines[i].isNotBlank() && lines[i].contains('|')) {
        rows += splitTableRow(lines[i])
        i++
    }
    return TableData(header, rows, i - start)
}

@Composable
private fun MarkdownTable(table: TableData, codeBackground: Color, linkColor: Color) {
    val columns = table.header.size
    val widths = (0 until columns).map { c ->
        val longest = (listOf(table.header) + table.rows).maxOf { (it.getOrNull(c) ?: "").length }
        (longest.coerceIn(5, 32) * 7 + 28).dp
    }
    val outline = MaterialTheme.colorScheme.outline
    val shape = RoundedCornerShape(8.dp)
    Column(
        Modifier
            .padding(vertical = 6.dp)
            .clip(shape)
            .border(1.dp, outline, shape)
            .horizontalScroll(rememberScrollState())
    ) {
        for ((r, row) in (listOf(table.header) + table.rows).withIndex()) {
            if (r > 0) HorizontalDivider(color = outline.copy(alpha = 0.6f))
            Row(Modifier.background(if (r == 0) MaterialTheme.colorScheme.surfaceVariant else Color.Transparent)) {
                for (c in 0 until columns) {
                    Box(Modifier.width(widths[c]).padding(horizontal = 10.dp, vertical = 8.dp)) {
                        Text(
                            text = renderInline(row.getOrNull(c) ?: "", codeBackground, linkColor),
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = if (r == 0) FontWeight.Bold else null
                        )
                    }
                }
            }
        }
    }
}

/* -------------------------------------------------------------------------- */
/* Markdown text                                                              */
/* -------------------------------------------------------------------------- */

@Composable
fun MarkdownText(
    raw: String,
    modifier: Modifier = Modifier,
    isStreaming: Boolean = false
) {
    val blocks = remember(raw) {
        splitMarkdownBlocks(raw)
    }

    val codeBackground =
        MaterialTheme.colorScheme.onSurface.copy(
            alpha = 0.10f
        )

    Column(
        modifier = modifier
    ) {

        for (block in blocks) {

            when (block) {

                is MdBlock.Code -> {

                    val live = isStreaming && block.isOpen

                    CodeCard(
                        code = block.code,
                        language = block.language,
                        title = displayLanguage(block.language),
                        live = live,
                        verb = if (live) "Writing" else null,
                        showShare = true,
                        modifier = Modifier.padding(vertical = 4.dp)
                    )
                }

                is MdBlock.Text -> {

                    MarkdownTextBlock(
                        content = block.content,
                        codeBackground = codeBackground,
                        linkColor = MaterialTheme.colorScheme.primary
                    )
                }
            }
        }
    }
}

/* -------------------------------------------------------------------------- */
/* Normal Markdown text block                                                 */
/* -------------------------------------------------------------------------- */

@Composable
private fun MarkdownTextBlock(
    content: String,
    codeBackground: Color,
    linkColor: Color
) {
    if (content.isBlank()) return

    SelectionContainer {

        Column {

            val lines = content
                .replace("\r\n", "\n")
                .replace('\r', '\n')
                .split("\n")

            var index = 0

            while (index < lines.size) {

                val rawLine = lines[index]

                /*
                 * Preserve paragraph separation without rendering empty
                 * Text composables.
                 */
                if (rawLine.isBlank()) {
                    index++
                    continue
                }

                val header =
                    HEADER_LINE.matchEntire(rawLine)

                val bullet =
                    BULLET_LINE.matchEntire(rawLine)

                val numbered =
                    NUMBERED_LINE.matchEntire(rawLine)

                val quote =
                    QUOTE_LINE.matchEntire(rawLine)

                val horizontalRule =
                    HORIZONTAL_RULE.matches(rawLine)

                
                val table = if (rawLine.contains('|')) parseTable(lines, index) else null

                when {

                    /* Table (consumes several lines) */
                    table != null -> {
                        MarkdownTable(table, codeBackground, linkColor)
                        index += table.consumed - 1
                    }


                    /* ------------------------------------------------------ */
                    /* Horizontal rule                                         */
                    /* ------------------------------------------------------ */

                    horizontalRule -> {
                        HorizontalDivider(
                            color = MaterialTheme.colorScheme.outline.copy(alpha = 0.55f),
                            modifier = Modifier.padding(vertical = 8.dp)
                        )
                    }

                    /* ------------------------------------------------------ */
                    /* Heading                                                  */
                    /* ------------------------------------------------------ */

                    header != null -> {

                        val level =
                            header.groupValues[1].length

                        val headingText =
                            header.groupValues[2]
                                .trim()

                        val style =
                            when (level) {

                                1 ->
                                    MaterialTheme.typography
                                        .headlineSmall

                                2 ->
                                    MaterialTheme.typography
                                        .titleLarge

                                3 ->
                                    MaterialTheme.typography
                                        .titleMedium

                                else ->
                                    MaterialTheme.typography
                                        .bodyLarge
                            }

                        Text(
                            text = renderInline(
                                headingText,
                                codeBackground,
                                linkColor
                            ),
                            style = style,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(
                                top =
                                    if (level <= 2) {
                                        10.dp
                                    } else {
                                        6.dp
                                    },
                                bottom = 3.dp
                            )
                        )
                    }

                    /* ------------------------------------------------------ */
                    /* Bullet list                                              */
                    /* ------------------------------------------------------ */

                    bullet != null -> {

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(
                                    start = (4 + bullet.groupValues[1].replace("\t", "    ").length / 2 * 14).dp,
                                    top = 2.dp
                                ),
                            verticalAlignment =
                                Alignment.Top
                        ) {

                            Text(
                                text = bulletGlyph(bullet.groupValues[1], bullet.groupValues[3]),
                                style =
                                    MaterialTheme.typography
                                        .bodyMedium,
                                modifier =
                                    Modifier.padding(
                                        end = 8.dp
                                    )
                            )

                            Text(
                                text = renderInline(
                                    bulletText(bullet.groupValues[3]),
                                    codeBackground,
                                linkColor
                                ),
                                style =
                                    MaterialTheme.typography
                                        .bodyMedium,
                                modifier =
                                    Modifier.weight(1f)
                            )
                        }
                    }

                    /* ------------------------------------------------------ */
                    /* Numbered list                                           */
                    /* ------------------------------------------------------ */

                    numbered != null -> {

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(
                                    start = (4 + numbered.groupValues[1].replace("\t", "    ").length / 2 * 14).dp,
                                    top = 2.dp
                                ),
                            verticalAlignment =
                                Alignment.Top
                        ) {

                            Text(
                                text =
                                    "${numbered.groupValues[2]}.",
                                style =
                                    MaterialTheme.typography
                                        .bodyMedium,
                                modifier =
                                    Modifier.padding(
                                        end = 8.dp
                                    )
                            )

                            Text(
                                text = renderInline(
                                    numbered.groupValues[3].trim(),
                                    codeBackground,
                                linkColor
                                ),
                                style =
                                    MaterialTheme.typography
                                        .bodyMedium,
                                modifier =
                                    Modifier.weight(1f)
                            )
                        }
                    }

                    /* ------------------------------------------------------ */
                    /* Blockquote                                               */
                    /* ------------------------------------------------------ */

                    quote != null -> {

                        Surface(
                            color =
                                MaterialTheme.colorScheme
                                    .surfaceVariant,
                            shape =
                                RoundedCornerShape(6.dp),
                            modifier =
                                Modifier
                                    .fillMaxWidth()
                                    .padding(
                                        top = 3.dp,
                                        bottom = 2.dp
                                    )
                        ) {

                            Row(
                                modifier = Modifier.height(IntrinsicSize.Min),
                                verticalAlignment =
                                    Alignment.Top
                            ) {

                                Surface(
                                    color =
                                        MaterialTheme.colorScheme
                                            .primary,
                                    modifier =
                                        Modifier.width(3.dp).fillMaxHeight()
                                ) {}

                                Text(
                                    text = renderInline(
                                        quote.groupValues[1],
                                        codeBackground,
                                linkColor
                                    ),
                                    modifier =
                                        Modifier.padding(
                                            horizontal = 10.dp,
                                            vertical = 8.dp
                                        ),
                                    style =
                                        MaterialTheme.typography
                                            .bodyMedium,
                                    fontStyle =
                                        FontStyle.Italic
                                )
                            }
                        }
                    }

                    /* ------------------------------------------------------ */
                    /* Normal paragraph                                         */
                    /* ------------------------------------------------------ */

                    else -> {

                        Text(
                            text = renderInline(
                                rawLine,
                                codeBackground,
                                linkColor
                            ),
                            style =
                                MaterialTheme.typography
                                    .bodyMedium,
                            modifier =
                                Modifier.padding(
                                    top = 2.dp,
                                    bottom = 1.dp
                                )
                        )
                    }
                }

                index++
            }
        }
    }
}

/* -------------------------------------------------------------------------- */
/* Sender-side content                                                        */
/* -------------------------------------------------------------------------- */

private val MENTION_TOKEN = Regex("(?<=^|\\s)@[\\w\\-./]+")

/** true when [raw] contains a fenced code block (the sender bubble then widens to fit it). */
fun containsCodeFence(raw: String): Boolean = raw.lineSequence().any { FENCE_LINE.matches(it) }

/**
 * What the user typed, as rich content: plain text with @file mentions picked out as small mono
 * chips, and any fenced code they pasted shown as a proper code card instead of raw backticks.
 */
@Composable
fun UserMessageText(
    raw: String,
    modifier: Modifier = Modifier
) {
    val blocks = remember(raw) { splitMarkdownBlocks(raw) }
    val mentionColor = MaterialTheme.colorScheme.primary
    val mentionBackground = MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)

    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        for (block in blocks) {
            when (block) {
                is MdBlock.Code -> CodeCard(
                    code = block.code,
                    language = block.language,
                    title = displayLanguage(block.language),
                    showShare = false
                )

                is MdBlock.Text -> {
                    if (block.content.isNotBlank()) {
                        SelectionContainer {
                            Text(
                                text = remember(block.content, mentionColor) {
                                    buildAnnotatedString {
                                        var cursor = 0
                                        for (m in MENTION_TOKEN.findAll(block.content)) {
                                            append(block.content.substring(cursor, m.range.first))
                                            withStyle(
                                                SpanStyle(
                                                    color = mentionColor,
                                                    fontFamily = MonoFamily,
                                                    background = mentionBackground
                                                )
                                            ) { append(m.value) }
                                            cursor = m.range.last + 1
                                        }
                                        append(block.content.substring(cursor))
                                    }
                                },
                                style = MaterialTheme.typography.bodyLarge
                            )
                        }
                    }
                }
            }
        }
    }
}
