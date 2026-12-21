package io.github.zhan9san.kite

import io.github.zhan9san.kite.ToolAction.Kind
import org.junit.Assert.assertEquals
import org.junit.Test

class ToolActionTest {
    private fun tool(name: String, title: String? = null) = Item(kind = "tool", id = name + title, name = name, title = title)

    @Test
    fun toolsReadAsActions() {
        assertEquals(ToolAction(Kind.Command), toolAction(tool("Bash", "Bash: git status")))
        assertEquals(
            ToolAction(Kind.Command, "Show working tree status"),
            toolAction(Item(kind = "tool", id = "b", name = "Bash", title = "Bash: git status", description = "Show working tree status")),
        )
        assertEquals(ToolAction(Kind.Read, "Store.kt"), toolAction(tool("Read", "Read: /Users/me/src/Store.kt")))
        assertEquals(ToolAction(Kind.Edit, "App.kt"), toolAction(tool("Edit", "Edit: app/App.kt")))
        assertEquals(ToolAction(Kind.Read, null), toolAction(tool("Read")))
        assertEquals(ToolAction(Kind.Search), toolAction(tool("Grep", "Grep: TODO")))
        assertEquals(ToolAction(Kind.Other, "getJiraIssue"), toolAction(tool("mcp__plugin_atlassian__getJiraIssue")))
        assertEquals(ToolAction(Kind.Other, "review"), toolAction(tool("Skill", "Skill: review")))
    }

    @Test
    fun countsKeepTheOrderTheyFirstAppear() {
        val items = listOf(tool("Read", "Read: a"), tool("Bash"), tool("Read", "Read: b"), tool("WebSearch"), tool("Glob"), tool("TodoWrite"))
        assertEquals(listOf(Kind.Read to 2, Kind.Command to 1, Kind.Search to 2, Kind.Other to 1), toolCounts(items))
    }
}
