package io.github.zhan9san.kite

import org.junit.Assert.assertEquals
import org.junit.Test

class ChatRowsTest {
    private fun tool(id: String, status: String? = "done") = Item(kind = "tool", id = id, name = "Bash", status = status)

    private fun text(id: String) = Item(kind = "text", id = id, text = id)

    @Test
    fun toolCallsInARowAreGroupedAndASingleOneIsNot() {
        val rows = chatRows(listOf(text("a"), tool("1"), tool("2"), tool("3"), text("b"), tool("4"), text("c")))
        assertEquals(listOf("a", "tools:1", "b", "4", "c"), rows.map { it.key })
        assertEquals(3, (rows[1] as ChatRow.Tools).items.size)
        assertEquals(ChatRow.One(tool("4")), rows[3])
    }

    @Test
    fun aGroupKnowsWhatIsRunningAndWhatFailed() {
        val group = chatRows(listOf(tool("1", "error"), tool("2"), tool("3", null))).single() as ChatRow.Tools
        assertEquals("3", group.running?.id)
        assertEquals(1, group.failed)
        assertEquals(null, (chatRows(listOf(tool("1"), tool("2"))).single() as ChatRow.Tools).running)
        // The daemon marks a call "running" until its result arrives.
        assertEquals("2", (chatRows(listOf(tool("1"), tool("2", "running"))).single() as ChatRow.Tools).running?.id)
    }
}
