package com.ombhrum.fabushi.ui.chats

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.commonmark.ext.gfm.strikethrough.Strikethrough
import org.commonmark.ext.gfm.strikethrough.StrikethroughExtension
import org.commonmark.node.*
import org.commonmark.parser.Parser

private val MarkdownParser: Parser = Parser.builder()
    .extensions(listOf(StrikethroughExtension.create()))
    .build()

/** Slim CommonMark + GFM strikethrough renderer for human and bot message bubbles. */
@Composable
fun MarkdownText(
    markdown: String,
    textColor: Color,
    linkColor: Color,
    codeBg: Color,
    modifier: Modifier = Modifier,
) {
    val root = remember(markdown) { MarkdownParser.parse(markdown) }
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        var child = root.firstChild
        while (child != null) {
            RenderBlock(child, textColor, linkColor, codeBg)
            child = child.next
        }
    }
}

@Composable
private fun RenderBlock(node: Node, textColor: Color, linkColor: Color, codeBg: Color) {
    when (node) {
        is Heading -> {
            val size = when (node.level) {
                1 -> 19.sp
                2 -> 17.sp
                else -> 15.sp
            }
            Text(
                text = buildInline(node, linkColor, codeBg),
                color = textColor,
                fontSize = size,
                fontWeight = FontWeight.Bold,
            )
        }
        is Paragraph -> {
            Text(
                text = buildInline(node, linkColor, codeBg),
                color = textColor,
                style = MaterialTheme.typography.bodyLarge,
            )
        }
        is FencedCodeBlock -> CodeBlockCard(node.literal.trimEnd(), node.info, codeBg, textColor)
        is IndentedCodeBlock -> CodeBlockCard(node.literal.trimEnd(), "", codeBg, textColor)
        is BlockQuote -> {
            Row(modifier = Modifier.fillMaxWidth()) {
                Box(
                    modifier = Modifier
                        .width(3.dp)
                        .height(20.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(linkColor.copy(alpha = 0.6f)),
                )
                Spacer(Modifier.width(8.dp))
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    var c = node.firstChild
                    while (c != null) {
                        RenderBlock(c, textColor.copy(alpha = 0.85f), linkColor, codeBg)
                        c = c.next
                    }
                }
            }
        }
        is BulletList -> {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                var item = node.firstChild
                while (item != null) {
                    Row(Modifier.fillMaxWidth()) {
                        Text("• ", color = textColor, style = MaterialTheme.typography.bodyLarge)
                        Column(Modifier.weight(1f)) {
                            var sub = item.firstChild
                            while (sub != null) {
                                RenderBlock(sub, textColor, linkColor, codeBg)
                                sub = sub.next
                            }
                        }
                    }
                    item = item.next
                }
            }
        }
        is OrderedList -> {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                var idx = node.markerStartNumber ?: 1
                var item = node.firstChild
                while (item != null) {
                    Row(Modifier.fillMaxWidth()) {
                        Text("$idx. ", color = textColor, style = MaterialTheme.typography.bodyLarge)
                        Column(Modifier.weight(1f)) {
                            var sub = item.firstChild
                            while (sub != null) {
                                RenderBlock(sub, textColor, linkColor, codeBg)
                                sub = sub.next
                            }
                        }
                    }
                    idx++
                    item = item.next
                }
            }
        }
        else -> {
            val inline = buildInline(node, linkColor, codeBg)
            if (inline.isNotEmpty()) {
                Text(text = inline, color = textColor, style = MaterialTheme.typography.bodyLarge)
            }
        }
    }
}

@Composable
private fun CodeBlockCard(code: String, lang: String, codeBg: Color, textColor: Color) {
    Surface(
        shape = RoundedCornerShape(8.dp),
        color = codeBg,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(10.dp)) {
            if (lang.isNotBlank()) {
                Text(
                    text = lang,
                    style = MaterialTheme.typography.labelSmall,
                    color = textColor.copy(alpha = 0.6f),
                )
                Spacer(Modifier.height(4.dp))
            }
            Text(
                text = code,
                color = textColor,
                fontFamily = FontFamily.Monospace,
                fontSize = 13.sp,
                lineHeight = 18.sp,
                modifier = Modifier.horizontalScroll(rememberScrollState()),
            )
        }
    }
}

private fun buildInline(parent: Node, linkColor: Color, codeBg: Color): AnnotatedString = buildAnnotatedString {
    fun appendNode(n: Node) {
        when (n) {
            is Text -> append(n.literal)
            is SoftLineBreak -> append("\n")
            is HardLineBreak -> append("\n")
            is Code -> {
                pushStyle(SpanStyle(fontFamily = FontFamily.Monospace, background = codeBg))
                append(" ${n.literal} ")
                pop()
            }
            is StrongEmphasis -> {
                pushStyle(SpanStyle(fontWeight = FontWeight.Bold))
                var c = n.firstChild
                while (c != null) { appendNode(c); c = c.next }
                pop()
            }
            is Emphasis -> {
                pushStyle(SpanStyle(fontStyle = FontStyle.Italic))
                var c = n.firstChild
                while (c != null) { appendNode(c); c = c.next }
                pop()
            }
            is Strikethrough -> {
                pushStyle(SpanStyle(textDecoration = TextDecoration.LineThrough))
                var c = n.firstChild
                while (c != null) { appendNode(c); c = c.next }
                pop()
            }
            is Link -> {
                pushStyle(SpanStyle(color = linkColor, textDecoration = TextDecoration.Underline))
                var c = n.firstChild
                while (c != null) { appendNode(c); c = c.next }
                pop()
            }
            else -> {
                var c = n.firstChild
                while (c != null) { appendNode(c); c = c.next }
            }
        }
    }
    var c = parent.firstChild
    while (c != null) {
        appendNode(c)
        c = c.next
    }
}
