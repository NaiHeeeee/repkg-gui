package com.naihe.repkggui.ui.settings

import java.net.URI

internal enum class NoteStyle { TEXT, BOLD, CODE, LINK }

internal data class NoteInline(val style: NoteStyle, val text: String, val url: String? = null)

internal sealed interface NoteBlock {
    data class Heading(val level: Int, val content: List<NoteInline>) : NoteBlock
    data class Paragraph(val content: List<NoteInline>) : NoteBlock
    data class ListItem(val depth: Int, val content: List<NoteInline>) : NoteBlock
    data object Divider : NoteBlock
}

private val headingPattern = Regex("""^(#{2,4})[ \t]+(.+)$""")
private val listPattern = Regex("""^([ \t]*)[-*][ \t]+(.+)$""")
private val inlinePattern = Regex("""\*\*([^*\n]+)\*\*|`([^`\n]+)`|\[([^\]\n]+)\]\(""")

internal fun parseReleaseNotesMarkdown(markdown: String): List<NoteBlock> = buildList {
    val paragraph = mutableListOf<String>()
    fun flushParagraph() {
        if (paragraph.isNotEmpty()) add(NoteBlock.Paragraph(parseInlineNotes(paragraph.joinToString("\n"))))
        paragraph.clear()
    }
    for (line in markdown.lineSequence()) {
        val heading = headingPattern.matchEntire(line)
        val item = listPattern.matchEntire(line)
        when {
            heading != null -> {
                flushParagraph()
                add(NoteBlock.Heading(heading.groupValues[1].length, parseInlineNotes(heading.groupValues[2].trim())))
            }
            item != null -> {
                flushParagraph()
                val depth = if (item.groupValues[1].isNotEmpty() && lastOrNull() is NoteBlock.ListItem) 1 else 0
                add(NoteBlock.ListItem(depth, parseInlineNotes(item.groupValues[2].trim())))
            }
            line.trim() == "---" -> {
                flushParagraph()
                add(NoteBlock.Divider)
            }
            line.isBlank() -> flushParagraph()
            else -> paragraph.add(line.trim())
        }
    }
    flushParagraph()
}

private fun parseInlineNotes(text: String): List<NoteInline> = buildList {
    var offset = 0
    var searchFrom = 0
    while (true) {
        val match = inlinePattern.find(text, searchFrom) ?: break
        searchFrom = match.range.last + 1
        val label = match.groups[3]?.value
        val end = if (label != null) linkEnd(text, searchFrom) else -1
        if (label != null && end < 0) continue
        if (match.range.first > offset) add(NoteInline(NoteStyle.TEXT, text.substring(offset, match.range.first)))
        if (label != null) {
            val url = safeLink(text.substring(searchFrom, end))
            add(NoteInline(if (url != null) NoteStyle.LINK else NoteStyle.TEXT, label, url))
            searchFrom = end + 1
        } else {
            val bold = match.groups[1]?.value
            add(if (bold != null) NoteInline(NoteStyle.BOLD, bold) else NoteInline(NoteStyle.CODE, match.groupValues[2]))
        }
        offset = searchFrom
    }
    if (offset < text.length) add(NoteInline(NoteStyle.TEXT, text.substring(offset)))
}

private fun linkEnd(text: String, start: Int): Int {
    var depth = 0
    for (index in start until text.length) {
        val char = text[index]
        if (char.isWhitespace()) break
        if (char == '(') depth++
        if (char == ')' && depth-- == 0) return index
    }
    return -1
}

private fun safeLink(target: String): String? {
    if (!target.startsWith("https://", ignoreCase = true)) return null
    val uri = runCatching { URI(target) }.getOrNull() ?: return null
    return target.takeIf { !uri.host.isNullOrEmpty() && uri.rawUserInfo == null }
}
