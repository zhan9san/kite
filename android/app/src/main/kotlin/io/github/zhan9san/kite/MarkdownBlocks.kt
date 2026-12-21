package io.github.zhan9san.kite

import org.commonmark.ext.autolink.AutolinkExtension
import org.commonmark.ext.gfm.strikethrough.Strikethrough
import org.commonmark.ext.gfm.strikethrough.StrikethroughExtension
import org.commonmark.ext.gfm.tables.TableBlock
import org.commonmark.ext.gfm.tables.TableCell
import org.commonmark.ext.gfm.tables.TableHead
import org.commonmark.ext.gfm.tables.TableRow
import org.commonmark.ext.gfm.tables.TablesExtension
import org.commonmark.ext.task.list.items.TaskListItemMarker
import org.commonmark.ext.task.list.items.TaskListItemsExtension
import org.commonmark.node.BlockQuote
import org.commonmark.node.BulletList
import org.commonmark.node.Code
import org.commonmark.node.Emphasis
import org.commonmark.node.FencedCodeBlock
import org.commonmark.node.HardLineBreak
import org.commonmark.node.Heading
import org.commonmark.node.HtmlBlock
import org.commonmark.node.HtmlInline
import org.commonmark.node.Image
import org.commonmark.node.IndentedCodeBlock
import org.commonmark.node.Link
import org.commonmark.node.LinkReferenceDefinition
import org.commonmark.node.ListBlock
import org.commonmark.node.ListItem as ListItemNode
import org.commonmark.node.Node
import org.commonmark.node.OrderedList
import org.commonmark.node.Paragraph
import org.commonmark.node.SoftLineBreak
import org.commonmark.node.StrongEmphasis
import org.commonmark.node.Text
import org.commonmark.node.ThematicBreak
import org.commonmark.parser.Parser

/** A run of text in one style. */
data class Span(
    val text: String,
    val bold: Boolean = false,
    val italic: Boolean = false,
    val strike: Boolean = false,
    val code: Boolean = false,
    /** A web address to open on tap. A link to anything else, such as a file on the Mac, keeps only its words. */
    val url: String? = null,
)

enum class Align { Start, Center, End }

/** One entry of a list: its bullet or number, a tick box for a task, and what it holds. */
data class ListItem(val marker: String, val checked: Boolean?, val blocks: List<Block>)

/** Markdown as the blocks the chat draws. */
sealed interface Block {
    data class Paragraph(val spans: List<Span>) : Block
    data class Heading(val level: Int, val spans: List<Span>) : Block
    data class Items(val items: List<ListItem>) : Block
    data class Quote(val blocks: List<Block>) : Block
    data class Code(val text: String, val language: String) : Block
    data class Table(val align: List<Align>, val header: List<List<Span>>, val rows: List<List<List<Span>>>) : Block
    data object Rule : Block
}

private val parser: Parser = Parser.builder()
    .extensions(
        listOf(
            AutolinkExtension.create(),
            // "~5 minutes" is not struck through; only "~~this~~" is.
            StrikethroughExtension.builder().requireTwoTildes(true).build(),
            TablesExtension.create(),
            TaskListItemsExtension.create(),
        ),
    )
    .build()

fun markdownBlocks(text: String): List<Block> = blocks(parser.parse(text), depth = 0)

private fun Node.children(): Sequence<Node> = generateSequence(firstChild) { it.next }

private fun blocks(parent: Node, depth: Int): List<Block> = parent.children().mapNotNull { block(it, depth) }.toList()

private fun block(node: Node, depth: Int): Block? = when (node) {
    is Paragraph -> Block.Paragraph(spans(node))
    is Heading -> Block.Heading(node.level, spans(node))
    is ListBlock -> Block.Items(items(node, depth))
    is BlockQuote -> Block.Quote(blocks(node, depth))
    is FencedCodeBlock -> Block.Code(node.literal.removeSuffix("\n"), node.info.orEmpty().trim().substringBefore(' '))
    is IndentedCodeBlock -> Block.Code(node.literal.removeSuffix("\n"), "")
    is TableBlock -> table(node)
    is ThematicBreak -> Block.Rule
    // Shown as typed: a hidden tag would hide what Claude wrote.
    is HtmlBlock -> Block.Paragraph(listOf(Span(node.literal.trimEnd())))
    is LinkReferenceDefinition -> null
    // Nothing else comes with the extensions above; keep any words anyway.
    else -> spans(node).takeIf { it.isNotEmpty() }?.let { Block.Paragraph(it) }
}

private val BULLETS = listOf("•", "◦", "▪")

private fun items(list: ListBlock, depth: Int): List<ListItem> {
    val start = (list as? OrderedList)?.markerStartNumber ?: 1
    val delimiter = (list as? OrderedList)?.markerDelimiter ?: '.'
    return list.children().filterIsInstance<ListItemNode>().mapIndexed { index, item ->
        val marker = if (list is OrderedList) "${start + index}$delimiter" else BULLETS[depth.coerceAtMost(BULLETS.lastIndex)]
        // The task marker is the item's first node, or its first paragraph's.
        val task = item.firstChild as? TaskListItemMarker ?: item.firstChild?.firstChild as? TaskListItemMarker
        ListItem(marker, task?.isChecked, blocks(item, depth + 1))
    }.toList()
}

private fun table(node: TableBlock): Block.Table {
    val rows = node.children().flatMap { section -> section.children() }.filterIsInstance<TableRow>().toList()
    val head = rows.firstOrNull { it.parent is TableHead }
    val cells = { row: TableRow -> row.children().filterIsInstance<TableCell>().toList() }
    val align = head?.let(cells).orEmpty().map {
        when (it.alignment) {
            TableCell.Alignment.CENTER -> Align.Center
            TableCell.Alignment.RIGHT -> Align.End
            else -> Align.Start
        }
    }
    return Block.Table(
        align,
        head?.let(cells).orEmpty().map { spans(it) },
        rows.filter { it !== head }.map { row -> cells(row).map { spans(it) } },
    )
}

private val BREAK_TAG = Regex("""<br\s*/?>""", RegexOption.IGNORE_CASE)

/** The inline content of [node] as styled runs, neighbours of one style joined. */
fun spans(node: Node): List<Span> {
    val out = mutableListOf<Span>()
    fun add(text: String, style: Span) {
        if (text.isEmpty()) return
        val last = out.lastOrNull()
        if (last != null && last.copy(text = "") == style) out[out.lastIndex] = last.copy(text = last.text + text)
        else out += style.copy(text = text)
    }
    fun walk(parent: Node, style: Span) {
        for (child in parent.children()) {
            when (child) {
                is Text -> add(child.literal, style)
                is Code -> add(child.literal, style.copy(code = true))
                is StrongEmphasis -> walk(child, style.copy(bold = true))
                is Emphasis -> walk(child, style.copy(italic = true))
                is Strikethrough -> walk(child, style.copy(strike = true))
                is Link -> walk(child, style.copy(url = webAddress(child.destination)))
                // A picture is not fetched: its words, or failing those its address, stand in.
                is Image -> add(spans(child).joinToString("") { it.text }.ifEmpty { child.destination }, style.copy(url = webAddress(child.destination)))
                is SoftLineBreak, is HardLineBreak -> add("\n", style)
                is HtmlInline -> add(if (BREAK_TAG.matches(child.literal)) "\n" else child.literal, style)
                is TaskListItemMarker -> Unit
                else -> walk(child, style)
            }
        }
    }
    walk(node, Span(""))
    return out
}

private fun webAddress(destination: String?): String? =
    destination?.takeIf { it.startsWith("https://", ignoreCase = true) || it.startsWith("http://", ignoreCase = true) }

/**
 * A reply still streaming, with any `**`, `~~` or backticks left open on its
 * last line closed for now, so the markers never show while the rest arrives.
 * A marker with nothing after it yet is left out instead.
 */
fun closeOpenMarkers(text: String): String {
    // An open fence needs nothing: the parser takes the rest as code.
    if (text.lines().count { it.trimStart().startsWith("```") || it.trimStart().startsWith("~~~") } % 2 == 1) return text
    val start = text.lastIndexOf('\n') + 1
    var line = text.substring(start)
    val open = ArrayDeque<Pair<String, Int>>()
    var code: Pair<String, Int>? = null
    var i = 0
    while (i < line.length) {
        var end = i
        while (end < line.length && line[end] == '`') end += 1
        val ticks = line.substring(i, end)
        when {
            ticks.isNotEmpty() -> {
                if (code == null) code = ticks to i else if (code.first == ticks) code = null
                i += ticks.length
            }
            code != null -> i += 1
            line[i] == '\\' -> i += 2
            line.startsWith("**", i) || line.startsWith("~~", i) -> {
                val marker = line.substring(i, i + 2)
                val at = open.indexOfLast { it.first == marker }
                if (at >= 0) open.removeAt(at) else open.addLast(marker to i)
                i += 2
            }
            else -> i += 1
        }
    }
    fun close(marker: String, at: Int) {
        line = if (line.substring(at + marker.length).isBlank()) line.substring(0, at) else line.trimEnd() + marker
    }
    code?.let { (ticks, at) -> close(ticks, at) }
    while (open.isNotEmpty()) open.removeLast().let { (marker, at) -> close(marker, at) }
    return text.substring(0, start) + line
}
