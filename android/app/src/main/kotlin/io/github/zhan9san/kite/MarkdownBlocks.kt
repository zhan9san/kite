package io.github.zhan9san.kite

/** Markdown split into the blocks the chat draws. */
sealed interface Block {
    data class Paragraph(val text: String) : Block
    data class Heading(val level: Int, val text: String) : Block
    data class Bullet(val marker: String, val text: String, val indent: Int) : Block
    data class Quote(val text: String) : Block
    data class Code(val text: String, val language: String) : Block
}

private val HEADING = Regex("""^(#{1,6})\s+(.*)$""")
private val BULLET = Regex("""^(\s*)([-*+]|\d+[.)])\s+(.*)$""")

fun markdownBlocks(text: String): List<Block> {
    val blocks = mutableListOf<Block>()
    val paragraph = mutableListOf<String>()
    fun flush() {
        if (paragraph.isNotEmpty()) blocks += Block.Paragraph(paragraph.joinToString("\n") { it.trim() })
        paragraph.clear()
    }
    val lines = text.lines()
    var i = 0
    while (i < lines.size) {
        val line = lines[i]
        val trimmed = line.trimStart()
        when {
            trimmed.startsWith("```") -> {
                flush()
                val language = trimmed.removePrefix("```").trim()
                val code = mutableListOf<String>()
                i += 1
                while (i < lines.size && !lines[i].trimStart().startsWith("```")) {
                    code += lines[i]
                    i += 1
                }
                blocks += Block.Code(code.joinToString("\n"), language)
            }
            line.isBlank() -> flush()
            HEADING.matches(trimmed) -> {
                flush()
                val m = HEADING.find(trimmed)!!
                blocks += Block.Heading(m.groupValues[1].length, m.groupValues[2].trim())
            }
            BULLET.matches(line) -> {
                flush()
                val m = BULLET.find(line)!!
                val marker = m.groupValues[2].let { if (it.first().isDigit()) it else "•" }
                blocks += Block.Bullet(marker, m.groupValues[3], m.groupValues[1].length / 2)
            }
            trimmed.startsWith(">") -> {
                flush()
                blocks += Block.Quote(trimmed.removePrefix(">").trim())
            }
            trimmed.matches(Regex("""^(-{3,}|\*{3,}|_{3,})$""")) -> flush()
            else -> paragraph += line
        }
        i += 1
    }
    flush()
    return blocks
}
