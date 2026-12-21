package io.github.zhan9san.kite

/**
 * What a tool call did, in words a person would use: the kind of action and
 * what it acted on, or for commands and helpers, Claude's own description.
 */
data class ToolAction(val kind: Kind, val target: String? = null) {
    enum class Kind { Command, Read, Edit, Write, Search, Web, WebSearch, Helper, Plan, Question, Other }
}

/** Reads a tool call's name and title, such as "Read: /src/Store.kt", as a [ToolAction]. */
fun toolAction(item: Item): ToolAction {
    val name = item.name.orEmpty()
    val subject = item.title?.removePrefix("$name: ")?.takeIf { it != item.title }
    val file = subject?.substringAfterLast('/')?.takeIf { it.isNotBlank() }
    return when (name) {
        "Bash", "BashOutput", "KillShell" -> ToolAction(ToolAction.Kind.Command, item.description)
        "Read" -> ToolAction(ToolAction.Kind.Read, file)
        "Edit", "MultiEdit", "NotebookEdit" -> ToolAction(ToolAction.Kind.Edit, file)
        "Write" -> ToolAction(ToolAction.Kind.Write, file)
        "Grep", "Glob", "LS" -> ToolAction(ToolAction.Kind.Search)
        "WebFetch" -> ToolAction(ToolAction.Kind.Web)
        "WebSearch" -> ToolAction(ToolAction.Kind.WebSearch)
        "Task", "Agent" -> ToolAction(ToolAction.Kind.Helper, item.description)
        "TodoWrite" -> ToolAction(ToolAction.Kind.Plan)
        "AskUserQuestion" -> ToolAction(ToolAction.Kind.Question)
        "Skill" -> ToolAction(ToolAction.Kind.Other, subject ?: name)
        // MCP tools are named mcp__server__tool; the last part says the most.
        else -> ToolAction(ToolAction.Kind.Other, name.substringAfterLast("__").ifEmpty { name })
    }
}

/** How many calls of each kind a group made, in the order they first appear, for "Read 3 files, ran 2 commands". */
fun toolCounts(items: List<Item>): List<Pair<ToolAction.Kind, Int>> {
    val counts = LinkedHashMap<ToolAction.Kind, Int>()
    for (item in items) {
        val kind = when (val k = toolAction(item).kind) {
            ToolAction.Kind.Question, ToolAction.Kind.Helper, ToolAction.Kind.Plan -> ToolAction.Kind.Other
            ToolAction.Kind.WebSearch -> ToolAction.Kind.Search
            else -> k
        }
        counts[kind] = (counts[kind] ?: 0) + 1
    }
    return counts.toList()
}
