package io.github.zhan9san.kite

import org.junit.Assert.assertEquals
import org.junit.Test

class MarkdownTest {
    private fun text(s: String) = listOf(Span(s))
    private fun paragraph(s: String) = Block.Paragraph(text(s))

    @Test
    fun blocks() {
        val blocks = markdownBlocks("# Title\n\nSome text\non two lines.\n\n```kotlin\nval x = 1\n```\n\n> quoted\n\n---")
        assertEquals(
            listOf(
                Block.Heading(1, text("Title")),
                paragraph("Some text\non two lines."),
                Block.Code("val x = 1", "kotlin"),
                Block.Quote(listOf(paragraph("quoted"))),
                Block.Rule,
            ),
            blocks,
        )
    }

    @Test
    fun nestedAndNumberedLists() {
        val blocks = markdownBlocks("- one\n  - two\n    - three\n\n3. c\n4. d")
        assertEquals(
            listOf(
                Block.Items(
                    listOf(
                        ListItem(
                            "•",
                            null,
                            listOf(
                                paragraph("one"),
                                Block.Items(listOf(ListItem("◦", null, listOf(paragraph("two"), Block.Items(listOf(ListItem("▪", null, listOf(paragraph("three"))))))))),
                            ),
                        ),
                    ),
                ),
                Block.Items(listOf(ListItem("3.", null, listOf(paragraph("c"))), ListItem("4.", null, listOf(paragraph("d"))))),
            ),
            blocks,
        )
    }

    @Test
    fun taskList() {
        assertEquals(
            listOf(Block.Items(listOf(ListItem("•", true, listOf(paragraph("done"))), ListItem("•", false, listOf(paragraph("todo")))))),
            markdownBlocks("- [x] done\n- [ ] todo"),
        )
    }

    @Test
    fun table() {
        val blocks = markdownBlocks("Sizes:\n\n| Name | Size |\n|:--|--:|\n| **a** | `1` |\n| b |")
        assertEquals(
            listOf(
                paragraph("Sizes:"),
                Block.Table(
                    listOf(Align.Start, Align.End),
                    listOf(text("Name"), text("Size")),
                    listOf(
                        listOf(listOf(Span("a", bold = true)), listOf(Span("1", code = true))),
                        listOf(text("b"), emptyList()),
                    ),
                ),
            ),
            blocks,
        )
    }

    @Test
    fun tableRightAfterALine() {
        val blocks = markdownBlocks("Here:\n| a | b |\n|---|---|\n| 1 | 2 |")
        assertEquals(paragraph("Here:"), blocks.first())
        assertEquals(listOf(text("a"), text("b")), (blocks[1] as Block.Table).header)
    }

    @Test
    fun nestedStyles() {
        assertEquals(
            listOf(Block.Paragraph(listOf(Span("Run ", bold = true), Span("npm test", bold = true, code = true), Span(" first", bold = true), Span(" then "), Span("stop", italic = true)))),
            markdownBlocks("**Run `npm test` first** then *stop*"),
        )
    }

    @Test
    fun underscoresInsideWords() {
        assertEquals(listOf(paragraph("my_var_name in read_me_first.py")), markdownBlocks("my_var_name in read_me_first.py"))
    }

    @Test
    fun strikethroughNeedsTwoTildes() {
        assertEquals(
            listOf(Block.Paragraph(listOf(Span("old", strike = true), Span(" takes ~5 min")))),
            markdownBlocks("~~old~~ takes ~5 min"),
        )
    }

    @Test
    fun onlyWebLinksOpen() {
        assertEquals(
            listOf(
                Block.Paragraph(
                    listOf(
                        Span("site", url = "https://a.com"),
                        Span(" and Store.kt and "),
                        Span("https://b.com/x", url = "https://b.com/x"),
                    ),
                ),
            ),
            markdownBlocks("[site](https://a.com) and [Store.kt](android/Store.kt#L3) and https://b.com/x"),
        )
    }

    @Test
    fun htmlStaysAsTyped() {
        assertEquals(listOf(paragraph("a\nb <kbd>c</kbd>")), markdownBlocks("a<br>b <kbd>c</kbd>"))
    }

    @Test
    fun closeOpenMarkers() {
        val cases = mapOf(
            "Some **bold" to "Some **bold**",
            "Some **bold " to "Some **bold**",
            "Some **" to "Some ",
            "Run `npm" to "Run `npm`",
            "Run `" to "Run ",
            "a `x ** y` and **b" to "a `x ** y` and **b**",
            "**a ~~b" to "**a ~~b~~**",
            "done **ok** and ~~old~~" to "done **ok** and ~~old~~",
            "line **open\nnext" to "line **open\nnext",
            "```kotlin\nval **x" to "```kotlin\nval **x",
            "\\*\\*literal" to "\\*\\*literal",
        )
        for ((streamed, shown) in cases) assertEquals(streamed, shown, closeOpenMarkers(streamed))
    }
}
