package io.github.zhan9san.kite.ui

import android.content.ClipData
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import io.github.zhan9san.kite.Align
import io.github.zhan9san.kite.Block
import io.github.zhan9san.kite.ListItem
import io.github.zhan9san.kite.R
import io.github.zhan9san.kite.Span
import io.github.zhan9san.kite.closeOpenMarkers
import io.github.zhan9san.kite.markdownBlocks
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Claude's replies and plans: headings, lists with tick boxes, quotes, rules,
 * tables and code blocks that scroll sideways, a Copy button on each code
 * block, and web links that open on tap. Syntax colours, math, diagrams and
 * pictures are left out. [streaming] hides markers the last line has not
 * closed yet.
 */
@Composable
fun Markdown(text: String, modifier: Modifier = Modifier, streaming: Boolean = false) {
    val blocks = remember(text, streaming) { markdownBlocks(if (streaming) closeOpenMarkers(text) else text) }
    SelectionContainer(modifier) {
        Blocks(blocks, Arrangement.spacedBy(10.dp))
    }
}

@Composable
private fun Blocks(blocks: List<Block>, spacing: Arrangement.Vertical) {
    Column(verticalArrangement = spacing) {
        for (block in blocks) BlockView(block)
    }
}

@Composable
private fun BlockView(block: Block) {
    val body = MaterialTheme.typography.bodyLarge
    when (block) {
        is Block.Paragraph -> SpanText(block.spans, body)
        is Block.Heading -> SpanText(
            block.spans,
            when (block.level) {
                1 -> MaterialTheme.typography.titleLarge
                2 -> MaterialTheme.typography.titleMedium
                else -> MaterialTheme.typography.titleSmall
            }.copy(fontWeight = FontWeight.SemiBold),
        )
        is Block.Items -> Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            for (item in block.items) ListEntry(item)
        }
        is Block.Quote -> {
            val bar = MaterialTheme.colorScheme.outlineVariant
            Box(
                Modifier.drawBehind {
                    drawRoundRect(bar, size = Size(3.dp.toPx(), size.height), cornerRadius = CornerRadius(1.5.dp.toPx()))
                }.padding(start = 14.dp),
            ) {
                CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.onSurfaceVariant) {
                    Blocks(block.blocks, Arrangement.spacedBy(8.dp))
                }
            }
        }
        is Block.Code -> CodeBlock(block)
        is Block.Table -> TableView(block)
        Block.Rule -> HorizontalDivider(Modifier.padding(vertical = 4.dp), color = MaterialTheme.colorScheme.outlineVariant)
    }
}

@Composable
private fun ListEntry(item: ListItem) {
    Row {
        Box(Modifier.widthIn(min = 22.dp).padding(end = 6.dp)) {
            when (item.checked) {
                null -> Text(item.marker, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                else -> Icon(
                    painterResource(if (item.checked) R.drawable.ic_check_box else R.drawable.ic_check_box_outline_blank),
                    stringResource(if (item.checked) R.string.task_done else R.string.task_open),
                    tint = if (item.checked) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 3.dp).size(18.dp),
                )
            }
        }
        Blocks(item.blocks, Arrangement.spacedBy(4.dp))
    }
}

@Composable
private fun CodeBlock(block: Block.Code) {
    Surface(color = MaterialTheme.colorScheme.surfaceVariant, shape = RoundedCornerShape(10.dp), modifier = Modifier.fillMaxWidth()) {
        Column {
            Row(Modifier.fillMaxWidth().padding(start = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    block.language,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
                CopyButton(block.text)
            }
            Text(
                block.text,
                fontFamily = FontFamily.Monospace,
                style = MaterialTheme.typography.bodySmall,
                softWrap = false,
                modifier = Modifier.horizontalScroll(rememberScrollState()).padding(start = 12.dp, end = 12.dp, bottom = 12.dp),
            )
        }
    }
}

@Composable
private fun CopyButton(text: String) {
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    var copied by remember { mutableStateOf(false) }
    LaunchedEffect(copied) {
        if (copied) {
            delay(1_500)
            copied = false
        }
    }
    IconButton(
        onClick = {
            scope.launch { clipboard.setClipEntry(ClipEntry(ClipData.newPlainText("code", text))) }
            copied = true
        },
        modifier = Modifier.size(40.dp),
    ) {
        Icon(
            painterResource(if (copied) R.drawable.ic_check else R.drawable.ic_content_copy),
            stringResource(if (copied) R.string.copied else R.string.copy_code),
            tint = if (copied) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(18.dp),
        )
    }
}

/** Each column as wide as its widest cell, within limits; the table scrolls sideways when the screen is narrower. */
@Composable
private fun TableView(table: Block.Table) {
    val style = MaterialTheme.typography.bodyMedium
    val header = table.header.map { annotated(it, bold = true) }
    val rows = table.rows.map { row -> List(header.size) { column -> annotated(row.getOrNull(column).orEmpty()) } }
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val widths = remember(header, rows, style, density) {
        header.indices.map { column ->
            val widest = (listOf(header[column]) + rows.map { it[column] }).maxOf { measurer.measure(it, style).size.width }
            with(density) { widest.toDp() }.coerceIn(40.dp, 260.dp) + 24.dp
        }
    }
    val line = MaterialTheme.colorScheme.outlineVariant
    Surface(shape = RoundedCornerShape(10.dp), border = BorderStroke(1.dp, line), color = Color.Transparent) {
        Column(Modifier.horizontalScroll(rememberScrollState())) {
            TableRow(header, widths, table.align, style, Modifier.background(MaterialTheme.colorScheme.surfaceContainerHigh))
            for (row in rows) {
                HorizontalDivider(Modifier.width(widths.fold(0.dp) { sum, it -> sum + it }), color = line)
                TableRow(row, widths, table.align, style, Modifier)
            }
        }
    }
}

@Composable
private fun TableRow(cells: List<AnnotatedString>, widths: List<Dp>, align: List<Align>, style: TextStyle, modifier: Modifier) {
    Row(modifier) {
        cells.forEachIndexed { column, cell ->
            Text(
                cell,
                style = style,
                textAlign = when (align.getOrNull(column)) {
                    Align.Center -> TextAlign.Center
                    Align.End -> TextAlign.End
                    else -> TextAlign.Start
                },
                modifier = Modifier.width(widths[column]).padding(horizontal = 12.dp, vertical = 8.dp),
            )
        }
    }
}

@Composable
private fun SpanText(spans: List<Span>, style: TextStyle) {
    Text(annotated(spans), style = style)
}

/** Styled runs as one string; web links open in the browser, and nothing happens if none is installed. */
@Composable
private fun annotated(spans: List<Span>, bold: Boolean = false): AnnotatedString {
    val code = MaterialTheme.colorScheme.surfaceVariant
    val link = MaterialTheme.colorScheme.primary
    val uri = LocalUriHandler.current
    return remember(spans, bold, code, link, uri) { buildSpans(spans, bold, code, link, uri) }
}

private fun buildSpans(spans: List<Span>, bold: Boolean, code: Color, link: Color, uri: UriHandler): AnnotatedString = buildAnnotatedString {
    for (span in spans) {
        val style = SpanStyle(
            fontWeight = if (bold || span.bold) FontWeight.SemiBold else null,
            fontStyle = if (span.italic) FontStyle.Italic else null,
            textDecoration = if (span.strike) TextDecoration.LineThrough else null,
            fontFamily = if (span.code) FontFamily.Monospace else null,
            fontSize = if (span.code) 0.9.em else TextUnit.Unspecified,
            background = if (span.code) code else Color.Unspecified,
        )
        val url = span.url
        if (url == null) {
            withStyle(style) { append(span.text) }
        } else {
            withLink(LinkAnnotation.Url(url, TextLinkStyles(SpanStyle(color = link))) { runCatching { uri.openUri(url) } }) {
                withStyle(style) { append(span.text) }
            }
        }
    }
}
