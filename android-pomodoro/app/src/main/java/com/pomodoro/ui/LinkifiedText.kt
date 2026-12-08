package com.pomodoro.ui

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.material.MaterialTheme
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle

private val URL_REGEX = Regex(
    """(?i)\b((?:https?://|www\.)[^\s<>"']+)"""
)

// Trailing punctuation that is usually part of the sentence, not the URL.
private const val TRAILING_PUNCTUATION = ".,;:!?)]}'\""

private const val URL_TAG = "URL"

private fun buildLinkified(text: String, linkColor: Color): AnnotatedString = buildAnnotatedString {
    val linkStyle = SpanStyle(color = linkColor, textDecoration = TextDecoration.Underline)
    var cursor = 0
    for (match in URL_REGEX.findAll(text)) {
        val raw = match.value.trimEnd { it in TRAILING_PUNCTUATION }
        if (raw.isEmpty()) continue
        val start = match.range.first
        val end = start + raw.length
        append(text.substring(cursor, start))
        val url = if (raw.startsWith("www.", ignoreCase = true)) "https://$raw" else raw
        pushStringAnnotation(URL_TAG, url)
        withStyle(linkStyle) { append(raw) }
        pop()
        cursor = end
    }
    if (cursor < text.length) append(text.substring(cursor))
}

private fun openUrl(context: Context, url: String) {
    // Keyboards auto-capitalise ("Https://…"), but intent filters match the
    // scheme case-sensitively, so lower-case it or no browser will match.
    val uri = Uri.parse(url).normalizeScheme()
    val intent = Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    try {
        context.startActivity(intent)
    } catch (e: ActivityNotFoundException) {
        Toast.makeText(context, "No app found to open $uri", Toast.LENGTH_LONG).show()
    }
}

private fun AnnotatedString.urlAt(layout: TextLayoutResult?, position: Offset): String? {
    layout ?: return null
    val offset = layout.getOffsetForPosition(position)
    return getStringAnnotations(URL_TAG, offset, offset).firstOrNull()?.item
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
    val hasLinks = annotated.getStringAnnotations(URL_TAG, 0, annotated.length).isNotEmpty()
    val layoutResult = remember { mutableStateOf<TextLayoutResult?>(null) }
    val context = LocalContext.current
    val currentText by rememberUpdatedState(annotated)

    val linkModifier = if (!hasLinks) Modifier else Modifier.pointerInput(Unit) {
        awaitEachGesture {
            // Only claim the gesture when it starts on a link, so taps on plain
            // text and scrolls still reach whatever is behind this Text.
            val down = awaitFirstDown()
            val url = currentText.urlAt(layoutResult.value, down.position) ?: return@awaitEachGesture
            down.consume()
            val up = waitForUpOrCancellation() ?: return@awaitEachGesture
            up.consume()
            if (currentText.urlAt(layoutResult.value, up.position) == url) openUrl(context, url)
        }
    }

    Text(
        text = annotated,
        modifier = modifier.then(linkModifier),
        style = style,
        color = color,
        maxLines = maxLines,
        overflow = overflow,
        onTextLayout = { layoutResult.value = it },
    )
}
