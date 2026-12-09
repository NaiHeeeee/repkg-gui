package com.naihe.repkggui.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp

@Composable
internal fun ReleaseNotesContent(markdown: String, modifier: Modifier = Modifier) {
    val blocks = remember(markdown) { parseReleaseNotesMarkdown(markdown) }
    val typography = MaterialTheme.typography
    val codeStyle = SpanStyle(
        fontFamily = FontFamily.Monospace,
        background = MaterialTheme.colorScheme.surfaceVariant,
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )
    Column(modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        for (block in blocks) {
            when (block) {
                is NoteBlock.Heading -> Text(
                    noteText(block.content, codeStyle),
                    modifier = Modifier.padding(top = 6.dp),
                    style = when (block.level) {
                        2 -> typography.titleSmall
                        3 -> typography.labelLarge
                        else -> typography.labelMedium
                    }
                )
                is NoteBlock.Paragraph -> Text(noteText(block.content, codeStyle), style = typography.bodyMedium)
                is NoteBlock.ListItem -> Row(Modifier.padding(start = (block.depth * 16).dp)) {
                    Text(
                        if (block.depth == 0) "•" else "◦",
                        modifier = Modifier.width(16.dp),
                        style = typography.bodyMedium
                    )
                    Text(noteText(block.content, codeStyle), modifier = Modifier.weight(1f), style = typography.bodyMedium)
                }
                NoteBlock.Divider -> HorizontalDivider(Modifier.padding(vertical = 4.dp))
            }
        }
    }
}

private fun noteText(content: List<NoteInline>, codeStyle: SpanStyle) = buildAnnotatedString {
    for (token in content) {
        when (token.style) {
            NoteStyle.BOLD -> withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(token.text) }
            NoteStyle.CODE -> withStyle(codeStyle) { append(token.text) }
            NoteStyle.TEXT, NoteStyle.LINK -> append(token.text)
        }
    }
}
