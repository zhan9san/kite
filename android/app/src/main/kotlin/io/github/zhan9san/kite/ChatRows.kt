package io.github.zhan9san.kite

/** One row of the chat: an item, or several tool calls in a row shown together. */
sealed interface ChatRow {
    val key: String

    data class One(val item: Item) : ChatRow {
        override val key get() = item.id
    }

    data class Tools(val items: List<Item>) : ChatRow {
        override val key get() = "tools:" + items.first().id

        /** The tool still running, if any. */
        val running get() = items.lastOrNull { it.status == null }
        val failed get() = items.count { it.status == "error" }
    }
}

/** Groups two or more tool calls in a row, so a long turn reads as one line until opened. */
fun chatRows(items: List<Item>): List<ChatRow> {
    val rows = mutableListOf<ChatRow>()
    var tools = mutableListOf<Item>()
    fun flush() {
        when (tools.size) {
            0 -> Unit
            1 -> rows += ChatRow.One(tools.single())
            else -> rows += ChatRow.Tools(tools)
        }
        tools = mutableListOf()
    }
    for (item in items) {
        if (item.kind == "tool") {
            tools += item
        } else {
            flush()
            rows += ChatRow.One(item)
        }
    }
    flush()
    return rows
}
