package com.pomodoro.ui

import androidx.compose.material.MaterialTheme
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withLink

private val URL_REGEX = Regex(
    """(?i)\b((?:https?://|www\.)[^\s<>"']+)"""
)

// Trailing punctuation that is usually part of the sentence, not the URL.
private const val TRAILING_PUNCTUATION = ".,;:!?)]}'\""

private fun buildLinkified(text: String, linkColor: Color): AnnotatedString = buildAnnotatedString {
    val linkStyles = TextLinkStyles(
        style = SpanStyle(color = linkColor, textDecoration = TextDecoration.Underline)
    )
    var cursor = 0
    for (match in URL_REGEX.findAll(text)) {
        val raw = match.value.trimEnd { it in TRAILING_PUNCTUATION }
        if (raw.isEmpty()) continue
        val start = match.range.first
        val end = start + raw.length
        append(text.substring(cursor, start))
        val url = if (raw.startsWith("www.", ignoreCase = true)) "https://$raw" else raw
        withLink(LinkAnnotation.Url(url, linkStyles)) {
            append(raw)
        }
        cursor = end
    }
    if (cursor < text.length) append(text.substring(cursor))
}

/** Text that turns any http(s):// or www. URLs into tappable links that open in the browser. */
@Composable
fun LinkifiedText(
    text: String,
    modifier: Modifier = Modifier,
    style: TextStyle = MaterialTheme.typography.body2,
    color: Color = Color.Unspecified,
    linkColor: Color = MaterialTheme.colors.primary,
    maxLines: Int = Int.MAX_VALUE,
    overflow: TextOverflow = TextOverflow.Clip,
) {
    val annotated = remember(text, linkColor) { buildLinkified(text, linkColor) }
    Text(
        text = annotated,
        modifier = modifier,
        style = style,
        color = color,
        maxLines = maxLines,
        overflow = overflow,
    )
}
