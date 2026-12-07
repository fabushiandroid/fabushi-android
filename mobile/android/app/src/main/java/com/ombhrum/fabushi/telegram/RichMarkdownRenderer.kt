package com.ombhrum.fabushi.telegram

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.commonmark.ext.gfm.strikethrough.Strikethrough
import org.commonmark.ext.gfm.strikethrough.StrikethroughExtension
import org.commonmark.ext.gfm.tables.TableBlock
import org.commonmark.ext.gfm.tables.TableBody
import org.commonmark.ext.gfm.tables.TableCell
import org.commonmark.ext.gfm.tables.TableHead
import org.commonmark.ext.gfm.tables.TableRow
import org.commonmark.ext.gfm.tables.TablesExtension
import org.commonmark.node.BlockQuote
import org.commonmark.node.BulletList
import org.commonmark.node.Code
import org.commonmark.node.Document
import org.commonmark.node.Emphasis
import org.commonmark.node.FencedCodeBlock
import org.commonmark.node.HardLineBreak
import org.commonmark.node.Heading
import org.commonmark.node.HtmlBlock
import org.commonmark.node.HtmlInline
import org.commonmark.node.IndentedCodeBlock
import org.commonmark.node.Link
import org.commonmark.node.ListItem
import org.commonmark.node.Node
import org.commonmark.node.OrderedList
import org.commonmark.node.Paragraph
import org.commonmark.node.SoftLineBreak
import org.commonmark.node.StrongEmphasis
import org.commonmark.node.Text as CmText
import org.commonmark.node.ThematicBreak
import org.commonmark.parser.Parser
import java.util.Locale

// ============================================================================
// Long-Message Auto-Collapse Engine (`E04`, `R13`)
// ============================================================================

const val LONG_MESSAGE_COLLAPSE_THRESHOLD_UTF16: Int = 20_000
const val LONG_MESSAGE_PREVIEW_MAX_UTF16: Int = 3_000
const val LONG_MESSAGE_NEWLINE_SNAP_MIN_UTF16: Int = 1_500

@Immutable
data class CollapsedMessagePreview(
    val previewText: String,
    val totalUtf16Length: Int,
    val truncatedChars: Int,
)

/**
 * Pure-JVM surrogate-pair-safe long-message collapse (`E04`).
 * - Returns `null` if `text.length <= 20_000` UTF-16 code units.
 * - Otherwise slices at `<= 3_000` UTF-16 code units, preferring the last newline in
 *   `(1_500..3_000]` and NEVER splitting a UTF-16 high/low surrogate pair.
 */
fun computeCollapsedMessagePreview(text: String): CollapsedMessagePreview? {
    if (text.length <= LONG_MESSAGE_COLLAPSE_THRESHOLD_UTF16) return null
    val maxCut = LONG_MESSAGE_PREVIEW_MAX_UTF16.coerceAtMost(text.length)
    var cut = maxCut
    val newlineIdx = text.lastIndexOf('\n', startIndex = maxCut.coerceAtMost(text.lastIndex))
    if (newlineIdx > LONG_MESSAGE_NEWLINE_SNAP_MIN_UTF16) {
        cut = newlineIdx
    }
    if (cut > 0 && cut < text.length &&
        Character.isHighSurrogate(text[cut - 1]) &&
        Character.isLowSurrogate(text[cut])
    ) {
        cut -= 1
    }
    val safeCut = cut.coerceIn(0, text.length)
    val preview = text.substring(0, safeCut)
    return CollapsedMessagePreview(
        previewText = preview,
        totalUtf16Length = text.length,
        truncatedChars = (text.length - safeCut).coerceAtLeast(0),
    )
}

// ============================================================================
// 8 Extension Tones for Inline `@file` Chips (`FileChipTone`)
// ============================================================================

enum class FileChipTone(
    val darkAccentArgb: Long,
    val lightAccentArgb: Long,
) {
    SOURCE(0xFF42A0FFL, 0xFF0064C8L),
    SCRIPT(0xFFFFB020L, 0xFFA26000L),
    MARKUP(0xFFFF7A59L, 0xFFC2410CL),
    STYLE(0xFFC084FCL, 0xFF7E22CEL),
    DATA(0xFF34D399L, 0xFF047857L),
    DOCUMENT(0xFF60A5FAL, 0xFF1D4ED8L),
    MEDIA(0xFFF472B6L, 0xFFBE185DL),
    DEFAULT(0xFFA1A1AAL, 0xFF52525BL);

    fun accentColor(isDark: Boolean): Color = Color(if (isDark) darkAccentArgb else lightAccentArgb)
}

fun classifyFileChipTone(path: String): Pair<String, FileChipTone> {
    val fileName = path.substringAfterLast('/').substringAfterLast('\\')
    val rawExt = fileName.substringAfterLast('.', "").lowercase(Locale.ROOT)
    val badge = rawExt.take(4).uppercase(Locale.ROOT).ifEmpty { "FILE" }
    val tone = when (rawExt) {
        "kt", "kts", "java", "rs", "go", "c", "cc", "cpp", "h", "hpp", "swift", "cs", "zig", "scala" ->
            FileChipTone.SOURCE
        "ts", "tsx", "js", "jsx", "mjs", "cjs", "py", "rb", "sh", "bash", "zsh", "ps1", "lua", "php" ->
            FileChipTone.SCRIPT
        "html", "htm", "xml", "svg", "vue", "svelte", "astro", "jsxm" ->
            FileChipTone.MARKUP
        "css", "scss", "sass", "less", "styl", "pcss" ->
            FileChipTone.STYLE
        "json", "yaml", "yml", "toml", "csv", "tsv", "sql", "sqlite", "db", "env", "ini", "lock", "gradle" ->
            FileChipTone.DATA
        "md", "mdx", "txt", "pdf", "doc", "docx", "rtf", "org", "rst", "tex" ->
            FileChipTone.DOCUMENT
        "png", "jpg", "jpeg", "gif", "webp", "bmp", "ico", "mp3", "wav", "ogg", "m4a", "mp4", "mov", "webm" ->
            FileChipTone.MEDIA
        else -> FileChipTone.DEFAULT
    }
    return badge to tone
}

// ============================================================================
// Pure-JVM CommonMark 0.30.1 + GFM Tables + GFM Strikethrough AST Model
// ============================================================================

enum class RichTableAlignment {
    LEFT,
    CENTER,
    RIGHT,
}

@Immutable
sealed interface RichInlineNode {
    data class Text(val text: String) : RichInlineNode
    data class Bold(val children: List<RichInlineNode>) : RichInlineNode
    data class Italic(val children: List<RichInlineNode>) : RichInlineNode
    data class Strikethrough(val children: List<RichInlineNode>) : RichInlineNode
    data class InlineCode(val code: String) : RichInlineNode
    data class Link(val children: List<RichInlineNode>, val url: String) : RichInlineNode
    data class Spoiler(val children: List<RichInlineNode>) : RichInlineNode
    data class FileChip(val path: String, val extBadge: String, val tone: FileChipTone) : RichInlineNode
    data object SoftBreak : RichInlineNode
    data object HardBreak : RichInlineNode
}

@Immutable
data class RichListItem(
    val blocks: List<RichMarkdownBlock>,
    val taskChecked: Boolean? = null,
)

@Immutable
sealed interface RichMarkdownBlock {
    data class Heading(val level: Int, val inlines: List<RichInlineNode>) : RichMarkdownBlock
    data class Paragraph(val inlines: List<RichInlineNode>) : RichMarkdownBlock
    data class BulletList(val items: List<RichListItem>) : RichMarkdownBlock
    data class OrderedList(val startNumber: Int, val items: List<RichListItem>) : RichMarkdownBlock
    data class BlockQuote(val blocks: List<RichMarkdownBlock>) : RichMarkdownBlock
    data class CodeBlock(val language: String, val code: String) : RichMarkdownBlock
    data class Table(
        val headers: List<List<RichInlineNode>>,
        val rows: List<List<List<RichInlineNode>>>,
        val alignments: List<RichTableAlignment>,
    ) : RichMarkdownBlock
    data object ThematicBreak : RichMarkdownBlock
}

private val COMMONMARK_GFM_PARSER: Parser = Parser.builder()
    .extensions(
        listOf(
            TablesExtension.create(),
            StrikethroughExtension.create(),
        ),
    )
    .build()

private val INLINE_SPECIAL_REGEX = Regex(
    "(\\|\\|[^|\\n]+\\|\\||(?:^|(?<=\\s))@[A-Za-z0-9_./-]+\\.[A-Za-z0-9]{1,24}(?=\\s|[),.;:!?]|$))",
)
private val TASK_PREFIX_REGEX = Regex("^\\[([ xX])]\\s+(.*)$", RegexOption.DOT_MATCHES_ALL)
private val BLOCK_MARKDOWN_HINT_REGEX = Regex(
    "(?m)(^\\s{0,3}#{1,6}\\s+|^\\s{0,3}(?:[-*+]|\\d+\\.)\\s+|^\\s{0,3}>\\s?|^\\s{0,3}```|^\\s{0,3}(?:-[ \\t]*-[ \\t]*-[ \\t-]*|\\*[ \\t]*\\*[ \\t]*\\*[ \\t*]*|_[ \\t]*_[ \\t]*_[ \\t_]*)$|^\\|.+\\|\\s*$)",
)

fun containsMarkdownBlockSyntax(text: String): Boolean {
    if (text.isBlank()) return false
    return BLOCK_MARKDOWN_HINT_REGEX.containsMatchIn(text) ||
        text.contains("~~") ||
        text.contains("**") ||
        text.contains("](")
}

internal fun containsInlineSpecialTokens(text: String): Boolean {
    if (text.isBlank()) return false
    return text.contains("```") || INLINE_SPECIAL_REGEX.containsMatchIn(text)
}

internal fun shouldUseEntitiesFastPath(
    text: String,
    entities: List<MessageEntity>,
    hasRawMarkdownSource: Boolean = false,
): Boolean = !hasRawMarkdownSource &&
    entities.isNotEmpty() &&
    !containsMarkdownBlockSyntax(text) &&
    !containsInlineSpecialTokens(text)

internal fun resolveMessageMarkdownSource(message: TelegramMessageItem): Pair<String, Boolean> {
    val raw = message.rawMarkdownText?.takeIf { it.isNotBlank() }
    return if (raw != null) raw to true else message.text to false
}

/**
 * Pure-JVM CommonMark 0.30.1 + GFM Tables + GFM Strikethrough parser (`R13`/`AC-11`).
 * Walks the real CommonMark `Document` AST (zero regex-stub block parser).
 */
fun parseMarkdownBlocks(markdown: String): List<RichMarkdownBlock> {
    if (markdown.isBlank()) return emptyList()
    val doc = COMMONMARK_GFM_PARSER.parse(markdown) as? Document ?: return emptyList()
    return collectChildBlocks(doc)
}

private fun collectChildBlocks(parent: Node): List<RichMarkdownBlock> {
    val out = ArrayList<RichMarkdownBlock>()
    var child = parent.firstChild
    while (child != null) {
        convertBlockNode(child)?.let { out += it }
        child = child.next
    }
    return out
}

private fun convertBlockNode(node: Node): RichMarkdownBlock? = when (node) {
    is Heading -> RichMarkdownBlock.Heading(
        level = node.level.coerceIn(1, 6),
        inlines = collectInlines(node),
    )
    is Paragraph -> {
        val inlines = collectInlines(node)
        if (inlines.isEmpty()) null else RichMarkdownBlock.Paragraph(inlines)
    }
    is BulletList -> {
        val items = collectListItems(node)
        if (items.isEmpty()) null else RichMarkdownBlock.BulletList(items)
    }
    is OrderedList -> {
        val items = collectListItems(node)
        val start = runCatching { node.markerStartNumber ?: 1 }.getOrDefault(1).coerceAtLeast(1)
        if (items.isEmpty()) null else RichMarkdownBlock.OrderedList(startNumber = start, items = items)
    }
    is BlockQuote -> {
        val blocks = collectChildBlocks(node)
        if (blocks.isEmpty()) null else RichMarkdownBlock.BlockQuote(blocks)
    }
    is FencedCodeBlock -> RichMarkdownBlock.CodeBlock(
        language = node.info?.trim()?.substringBefore(' ').orEmpty(),
        code = (node.literal ?: "").replace("\r\n", "\n").trimEnd('\n'),
    )
    is IndentedCodeBlock -> RichMarkdownBlock.CodeBlock(
        language = "",
        code = (node.literal ?: "").replace("\r\n", "\n").trimEnd('\n'),
    )
    is TableBlock -> convertTableBlock(node)
    is ThematicBreak -> RichMarkdownBlock.ThematicBreak
    is HtmlBlock -> {
        val lit = node.literal?.trim().orEmpty()
        if (lit.isEmpty()) null else RichMarkdownBlock.Paragraph(listOf(RichInlineNode.Text(lit)))
    }
    else -> null
}

private fun collectListItems(listNode: Node): List<RichListItem> {
    val items = ArrayList<RichListItem>()
    var child = listNode.firstChild
    while (child != null) {
        if (child is ListItem) {
            val rawBlocks = collectChildBlocks(child)
            var checked: Boolean? = null
            val adjustedBlocks = if (rawBlocks.isNotEmpty() && rawBlocks[0] is RichMarkdownBlock.Paragraph) {
                val firstPara = rawBlocks[0] as RichMarkdownBlock.Paragraph
                val firstInline = firstPara.inlines.firstOrNull()
                if (firstInline is RichInlineNode.Text) {
                    val m = TASK_PREFIX_REGEX.matchEntire(firstInline.text)
                    if (m != null) {
                        checked = m.groupValues[1].equals("x", ignoreCase = true)
                        val rest = m.groupValues[2]
                        val newInlines = buildList {
                            if (rest.isNotEmpty()) addAll(splitSpecialInlineText(rest))
                            addAll(firstPara.inlines.drop(1))
                        }
                        listOf(RichMarkdownBlock.Paragraph(newInlines)) + rawBlocks.drop(1)
                    } else rawBlocks
                } else rawBlocks
            } else rawBlocks
            items += RichListItem(blocks = adjustedBlocks, taskChecked = checked)
        }
        child = child.next
    }
    return items
}

private fun convertTableBlock(table: TableBlock): RichMarkdownBlock.Table {
    val headers = ArrayList<List<RichInlineNode>>()
    val rows = ArrayList<List<List<RichInlineNode>>>()
    val alignments = ArrayList<RichTableAlignment>()

    var section = table.firstChild
    while (section != null) {
        when (section) {
            is TableHead -> {
                var row = section.firstChild
                while (row != null) {
                    if (row is TableRow) {
                        var cell = row.firstChild
                        while (cell != null) {
                            if (cell is TableCell) {
                                headers += collectInlines(cell)
                                alignments += when (cell.alignment) {
                                    TableCell.Alignment.CENTER -> RichTableAlignment.CENTER
                                    TableCell.Alignment.RIGHT -> RichTableAlignment.RIGHT
                                    else -> RichTableAlignment.LEFT
                                }
                            }
                            cell = cell.next
                        }
                    }
                    row = row.next
                }
            }
            is TableBody -> {
                var row = section.firstChild
                while (row != null) {
                    if (row is TableRow) {
                        val rowCells = ArrayList<List<RichInlineNode>>()
                        var cell = row.firstChild
                        while (cell != null) {
                            if (cell is TableCell) {
                                rowCells += collectInlines(cell)
                            }
                            cell = cell.next
                        }
                        if (rowCells.isNotEmpty()) rows += rowCells
                    }
                    row = row.next
                }
            }
        }
        section = section.next
    }
    return RichMarkdownBlock.Table(headers = headers, rows = rows, alignments = alignments)
}

private fun collectInlines(parent: Node): List<RichInlineNode> {
    val out = ArrayList<RichInlineNode>()
    var child = parent.firstChild
    while (child != null) {
        when (child) {
            is CmText -> out += splitSpecialInlineText(child.literal.orEmpty())
            is StrongEmphasis -> out += RichInlineNode.Bold(collectInlines(child))
            is Emphasis -> out += RichInlineNode.Italic(collectInlines(child))
            is Strikethrough -> out += RichInlineNode.Strikethrough(collectInlines(child))
            is Code -> out += RichInlineNode.InlineCode(child.literal.orEmpty())
            is Link -> {
                val dest = child.destination?.trim().orEmpty()
                val labelNodes = collectInlines(child).ifEmpty { listOf(RichInlineNode.Text(dest)) }
                // Strict URL security guard: reject javascript:/file:/data: links!
                if (isSafeHttpUrl(dest)) {
                    out += RichInlineNode.Link(children = labelNodes, url = dest)
                } else {
                    out += labelNodes
                }
            }
            is SoftLineBreak -> out += RichInlineNode.SoftBreak
            is HardLineBreak -> out += RichInlineNode.HardBreak
            is HtmlInline -> {
                val lit = child.literal.orEmpty()
                if (lit.isNotEmpty()) out += RichInlineNode.Text(lit)
            }
            else -> {
                if (child.firstChild != null) out += collectInlines(child)
            }
        }
        child = child.next
    }
    return out
}

private fun splitSpecialInlineText(raw: String): List<RichInlineNode> {
    if (raw.isEmpty()) return emptyList()
    val matches = INLINE_SPECIAL_REGEX.findAll(raw).toList()
    if (matches.isEmpty()) return listOf(RichInlineNode.Text(raw))
    val out = ArrayList<RichInlineNode>()
    var cursor = 0
    for (m in matches) {
        if (m.range.first > cursor) {
            out += RichInlineNode.Text(raw.substring(cursor, m.range.first))
        }
        val token = m.value
        if (token.startsWith("||") && token.endsWith("||") && token.length > 4) {
            val inner = token.substring(2, token.length - 2)
            out += RichInlineNode.Spoiler(listOf(RichInlineNode.Text(inner)))
        } else if (token.startsWith("@")) {
            val path = token.removePrefix("@")
            val (badge, tone) = classifyFileChipTone(path)
            out += RichInlineNode.FileChip(path = path, extBadge = badge, tone = tone)
        } else {
            out += RichInlineNode.Text(token)
        }
        cursor = m.range.last + 1
    }
    if (cursor < raw.length) {
        out += RichInlineNode.Text(raw.substring(cursor))
    }
    return out
}

/** Extracts plain visible text from inline AST nodes (useful for tests & search highlighting). */
fun flattenInlineNodesToText(inlines: List<RichInlineNode>): String = buildString {
    inlines.forEach { node ->
        when (node) {
            is RichInlineNode.Text -> append(node.text)
            is RichInlineNode.Bold -> append(flattenInlineNodesToText(node.children))
            is RichInlineNode.Italic -> append(flattenInlineNodesToText(node.children))
            is RichInlineNode.Strikethrough -> append(flattenInlineNodesToText(node.children))
            is RichInlineNode.InlineCode -> append(node.code)
            is RichInlineNode.Link -> append(flattenInlineNodesToText(node.children))
            is RichInlineNode.Spoiler -> append(flattenInlineNodesToText(node.children))
            is RichInlineNode.FileChip -> append("@${node.path}")
            RichInlineNode.SoftBreak -> append(' ')
            RichInlineNode.HardBreak -> append('\n')
        }
    }
}

// ============================================================================
// Compose RichMarkdownContent Renderer (All AST Blocks + Search Highlighting)
// ============================================================================

@Composable
fun RichMarkdownContent(
    text: String,
    entities: List<MessageEntity> = emptyList(),
    searchQuery: String = "",
    textColor: Color,
    metaColor: Color,
    linkColor: Color,
    codeBg: Color,
    codeFg: Color,
    spoilerMaskColor: Color,
    baseFontSizeSp: Int,
    isDark: Boolean = LocalTelegramPalette.current.isDark,
    hapticsEnabled: Boolean = LocalTelegramPalette.current.settings.chatDetails.hapticsEnabled,
    copyCodeLabel: String = "Copy",
    onCopyCode: (String) -> Unit = {},
    onOpenUrl: ((String) -> Unit)? = null,
    modifier: Modifier = Modifier,
    hasRawMarkdownSource: Boolean = false,
) {
    val uriHandler = LocalUriHandler.current
    val haptic = LocalHapticFeedback.current
    var spoilersRevealed by remember(text) { mutableStateOf(false) }

    val openSafeUrl: (String) -> Unit = { url ->
        if (isSafeHttpUrl(url)) {
            if (onOpenUrl != null && isSafeInChatBrowserUrl(url)) {
                onOpenUrl(url)
            } else {
                runCatching { uriHandler.openUri(url) }
            }
        }
    }

    // Fast path ONLY for pure entity-backed plain messages lacking raw Markdown, block syntax, code fences, spoilers, or @file chips
    val useEntitiesFastPath = remember(text, entities, hasRawMarkdownSource) {
        shouldUseEntitiesFastPath(text = text, entities = entities, hasRawMarkdownSource = hasRawMarkdownSource)
    }

    if (useEntitiesFastPath) {
        val segments = remember(text) { parseMessageCodeSegments(text) }
        var cursor = 0
        Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
            segments.forEach { seg ->
                when (seg) {
                    is MessageContentSegment.TextSegment -> {
                        val segStart = text.indexOf(seg.text, cursor).takeIf { it >= 0 } ?: 0
                        cursor = (segStart + seg.text.length).coerceAtMost(text.length)
                        val segEnd = segStart + seg.text.length
                        val segEntities = remember(entities, segStart, segEnd) {
                            entities.mapNotNull { e ->
                                val s = maxOf(e.offset, segStart)
                                val en = minOf(e.endOffset, segEnd)
                                if (en > s) e.copy(offset = s - segStart, length = en - s) else null
                            }
                        }
                        val hasSpoiler = remember(segEntities) { segEntities.any { it.type == MessageEntityType.SPOILER } }
                        val baseAnnotated = remember(seg.text, segEntities, linkColor, codeBg, textColor, spoilerMaskColor, spoilersRevealed) {
                            buildRichMessageAnnotatedString(
                                text = seg.text,
                                entities = segEntities,
                                linkColor = linkColor,
                                codeBg = codeBg,
                                textColor = textColor,
                                spoilerMaskColor = spoilerMaskColor,
                                revealSpoilers = spoilersRevealed,
                                onOpenUrl = openSafeUrl,
                            )
                        }
                        val highlighted = remember(baseAnnotated, searchQuery, isDark) {
                            applySearchHighlight(baseAnnotated, searchQuery, isDark)
                        }
                        Text(
                            text = highlighted,
                            color = textColor,
                            fontSize = baseFontSizeSp.coerceIn(12, 22).sp,
                            lineHeight = (baseFontSizeSp.coerceIn(12, 22) + 5).sp,
                            modifier = if (hasSpoiler && !spoilersRevealed) {
                                Modifier.clickable { spoilersRevealed = true }
                            } else Modifier,
                        )
                    }
                    is MessageContentSegment.CodeBlockSegment -> {
                        MarkdownCodeBlockCard(
                            language = seg.language,
                            code = seg.code,
                            codeBg = codeBg,
                            codeFg = codeFg,
                            linkColor = linkColor,
                            copyLabel = copyCodeLabel,
                            onCopy = {
                                if (hapticsEnabled) haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                onCopyCode(seg.code)
                            },
                        )
                    }
                }
            }
        }
        return
    }

    val blocks = remember(text) { parseMarkdownBlocks(text) }
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        blocks.forEach { block ->
            RenderMarkdownBlock(
                block = block,
                searchQuery = searchQuery,
                textColor = textColor,
                metaColor = metaColor,
                linkColor = linkColor,
                codeBg = codeBg,
                codeFg = codeFg,
                spoilerMaskColor = spoilerMaskColor,
                spoilersRevealed = spoilersRevealed,
                onRevealSpoilers = { spoilersRevealed = true },
                baseFontSizeSp = baseFontSizeSp.coerceIn(12, 22),
                isDark = isDark,
                hapticsEnabled = hapticsEnabled,
                copyCodeLabel = copyCodeLabel,
                onCopyCode = onCopyCode,
                onOpenUrl = openSafeUrl,
            )
        }
    }
}

@Composable
private fun RenderMarkdownBlock(
    block: RichMarkdownBlock,
    searchQuery: String,
    textColor: Color,
    metaColor: Color,
    linkColor: Color,
    codeBg: Color,
    codeFg: Color,
    spoilerMaskColor: Color,
    spoilersRevealed: Boolean,
    onRevealSpoilers: () -> Unit,
    baseFontSizeSp: Int,
    isDark: Boolean,
    hapticsEnabled: Boolean,
    copyCodeLabel: String,
    onCopyCode: (String) -> Unit,
    onOpenUrl: (String) -> Unit,
) {
    val haptic = LocalHapticFeedback.current
    when (block) {
        is RichMarkdownBlock.Heading -> {
            val sizeBoost = when (block.level) {
                1 -> 6
                2 -> 4
                3 -> 2
                4 -> 1
                else -> 0
            }
            RenderInlineFlow(
                inlines = block.inlines,
                searchQuery = searchQuery,
                textColor = textColor,
                linkColor = linkColor,
                codeBg = codeBg,
                spoilerMaskColor = spoilerMaskColor,
                spoilersRevealed = spoilersRevealed,
                onRevealSpoilers = onRevealSpoilers,
                fontSizeSp = (baseFontSizeSp + sizeBoost).coerceAtMost(26),
                fontWeight = FontWeight.Bold,
                isDark = isDark,
                onOpenUrl = onOpenUrl,
            )
        }

        is RichMarkdownBlock.Paragraph -> {
            RenderInlineFlow(
                inlines = block.inlines,
                searchQuery = searchQuery,
                textColor = textColor,
                linkColor = linkColor,
                codeBg = codeBg,
                spoilerMaskColor = spoilerMaskColor,
                spoilersRevealed = spoilersRevealed,
                onRevealSpoilers = onRevealSpoilers,
                fontSizeSp = baseFontSizeSp,
                fontWeight = FontWeight.Normal,
                isDark = isDark,
                onOpenUrl = onOpenUrl,
            )
        }

        is RichMarkdownBlock.BulletList -> {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                block.items.forEach { item ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.Top,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        val bulletMarker = when (item.taskChecked) {
                            true -> "☑"
                            false -> "☐"
                            null -> "•"
                        }
                        Text(
                            text = bulletMarker,
                            color = if (item.taskChecked == true) linkColor else metaColor,
                            fontSize = baseFontSizeSp.sp,
                            fontWeight = FontWeight.Bold,
                        )
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            item.blocks.forEach { child ->
                                RenderMarkdownBlock(
                                    block = child,
                                    searchQuery = searchQuery,
                                    textColor = textColor,
                                    metaColor = metaColor,
                                    linkColor = linkColor,
                                    codeBg = codeBg,
                                    codeFg = codeFg,
                                    spoilerMaskColor = spoilerMaskColor,
                                    spoilersRevealed = spoilersRevealed,
                                    onRevealSpoilers = onRevealSpoilers,
                                    baseFontSizeSp = baseFontSizeSp,
                                    isDark = isDark,
                                    hapticsEnabled = hapticsEnabled,
                                    copyCodeLabel = copyCodeLabel,
                                    onCopyCode = onCopyCode,
                                    onOpenUrl = onOpenUrl,
                                )
                            }
                        }
                    }
                }
            }
        }

        is RichMarkdownBlock.OrderedList -> {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                block.items.forEachIndexed { idx, item ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.Top,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            text = "${block.startNumber + idx}.",
                            color = metaColor,
                            fontSize = baseFontSizeSp.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            item.blocks.forEach { child ->
                                RenderMarkdownBlock(
                                    block = child,
                                    searchQuery = searchQuery,
                                    textColor = textColor,
                                    metaColor = metaColor,
                                    linkColor = linkColor,
                                    codeBg = codeBg,
                                    codeFg = codeFg,
                                    spoilerMaskColor = spoilerMaskColor,
                                    spoilersRevealed = spoilersRevealed,
                                    onRevealSpoilers = onRevealSpoilers,
                                    baseFontSizeSp = baseFontSizeSp,
                                    isDark = isDark,
                                    hapticsEnabled = hapticsEnabled,
                                    copyCodeLabel = copyCodeLabel,
                                    onCopyCode = onCopyCode,
                                    onOpenUrl = onOpenUrl,
                                )
                            }
                        }
                    }
                }
            }
        }

        is RichMarkdownBlock.BlockQuote -> {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(IntrinsicSize.Min)
                    .clip(RoundedCornerShape(8.dp))
                    .background(codeBg.copy(alpha = 0.55f))
                    .padding(end = 8.dp, top = 6.dp, bottom = 6.dp),
            ) {
                Box(
                    modifier = Modifier
                        .width(3.dp)
                        .fillMaxHeight()
                        .background(linkColor),
                )
                Spacer(Modifier.width(8.dp))
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    block.blocks.forEach { child ->
                        RenderMarkdownBlock(
                            block = child,
                            searchQuery = searchQuery,
                            textColor = textColor.copy(alpha = 0.90f),
                            metaColor = metaColor,
                            linkColor = linkColor,
                            codeBg = codeBg,
                            codeFg = codeFg,
                            spoilerMaskColor = spoilerMaskColor,
                            spoilersRevealed = spoilersRevealed,
                            onRevealSpoilers = onRevealSpoilers,
                            baseFontSizeSp = (baseFontSizeSp - 1).coerceAtLeast(12),
                            isDark = isDark,
                            hapticsEnabled = hapticsEnabled,
                            copyCodeLabel = copyCodeLabel,
                            onCopyCode = onCopyCode,
                            onOpenUrl = onOpenUrl,
                        )
                    }
                }
            }
        }

        is RichMarkdownBlock.CodeBlock -> {
            MarkdownCodeBlockCard(
                language = block.language,
                code = block.code,
                codeBg = codeBg,
                codeFg = codeFg,
                linkColor = linkColor,
                copyLabel = copyCodeLabel,
                onCopy = {
                    if (hapticsEnabled) haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    onCopyCode(block.code)
                },
            )
        }

        is RichMarkdownBlock.Table -> {
            val borderColor = metaColor.copy(alpha = 0.28f)
            val headerBg = codeBg.copy(alpha = 0.80f)
            val colCount = maxOf(block.headers.size, block.rows.maxOfOrNull { it.size } ?: 0)
            if (colCount > 0) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = Color.Transparent,
                    border = BorderStroke(0.75.dp, borderColor),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(modifier = Modifier.horizontalScroll(rememberScrollState())) {
                        if (block.headers.isNotEmpty()) {
                            Row(modifier = Modifier.background(headerBg)) {
                                for (c in 0 until colCount) {
                                    val cellInlines = block.headers.getOrNull(c).orEmpty()
                                    val align = block.alignments.getOrNull(c) ?: RichTableAlignment.LEFT
                                    Box(
                                        modifier = Modifier
                                            .widthIn(min = 76.dp, max = 180.dp)
                                            .padding(horizontal = 8.dp, vertical = 6.dp),
                                        contentAlignment = when (align) {
                                            RichTableAlignment.CENTER -> Alignment.Center
                                            RichTableAlignment.RIGHT -> Alignment.CenterEnd
                                            RichTableAlignment.LEFT -> Alignment.CenterStart
                                        },
                                    ) {
                                        val cellAnnotated = remember(cellInlines, searchQuery, spoilersRevealed, linkColor, codeBg, textColor) {
                                            applySearchHighlight(
                                                buildInlinesAnnotatedString(cellInlines, textColor, linkColor, codeBg, spoilerMaskColor, spoilersRevealed, onOpenUrl),
                                                searchQuery,
                                                isDark,
                                            )
                                        }
                                        Text(
                                            text = cellAnnotated,
                                            color = textColor,
                                            fontSize = (baseFontSizeSp - 2).coerceAtLeast(11).sp,
                                            fontWeight = FontWeight.SemiBold,
                                            textAlign = when (align) {
                                                RichTableAlignment.CENTER -> TextAlign.Center
                                                RichTableAlignment.RIGHT -> TextAlign.End
                                                RichTableAlignment.LEFT -> TextAlign.Start
                                            },
                                        )
                                    }
                                }
                            }
                            HorizontalDivider(color = borderColor, thickness = 0.75.dp)
                        }
                        block.rows.forEachIndexed { rIdx, rowCells ->
                            Row {
                                for (c in 0 until colCount) {
                                    val cellInlines = rowCells.getOrNull(c).orEmpty()
                                    val align = block.alignments.getOrNull(c) ?: RichTableAlignment.LEFT
                                    Box(
                                        modifier = Modifier
                                            .widthIn(min = 76.dp, max = 180.dp)
                                            .padding(horizontal = 8.dp, vertical = 5.dp),
                                        contentAlignment = when (align) {
                                            RichTableAlignment.CENTER -> Alignment.Center
                                            RichTableAlignment.RIGHT -> Alignment.CenterEnd
                                            RichTableAlignment.LEFT -> Alignment.CenterStart
                                        },
                                    ) {
                                        val cellAnnotated = remember(cellInlines, searchQuery, spoilersRevealed, linkColor, codeBg, textColor) {
                                            applySearchHighlight(
                                                buildInlinesAnnotatedString(cellInlines, textColor, linkColor, codeBg, spoilerMaskColor, spoilersRevealed, onOpenUrl),
                                                searchQuery,
                                                isDark,
                                            )
                                        }
                                        Text(
                                            text = cellAnnotated,
                                            color = textColor,
                                            fontSize = (baseFontSizeSp - 2).coerceAtLeast(11).sp,
                                            textAlign = when (align) {
                                                RichTableAlignment.CENTER -> TextAlign.Center
                                                RichTableAlignment.RIGHT -> TextAlign.End
                                                RichTableAlignment.LEFT -> TextAlign.Start
                                            },
                                        )
                                    }
                                }
                            }
                            if (rIdx < block.rows.lastIndex) {
                                HorizontalDivider(color = borderColor.copy(alpha = 0.6f), thickness = 0.5.dp)
                            }
                        }
                    }
                }
            }
        }

        RichMarkdownBlock.ThematicBreak -> {
            HorizontalDivider(
                color = metaColor.copy(alpha = 0.35f),
                thickness = 0.75.dp,
                modifier = Modifier.padding(vertical = 4.dp),
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RenderInlineFlow(
    inlines: List<RichInlineNode>,
    searchQuery: String,
    textColor: Color,
    linkColor: Color,
    codeBg: Color,
    spoilerMaskColor: Color,
    spoilersRevealed: Boolean,
    onRevealSpoilers: () -> Unit,
    fontSizeSp: Int,
    fontWeight: FontWeight,
    isDark: Boolean,
    onOpenUrl: (String) -> Unit,
) {
    val fileChips = remember(inlines) { collectFileChips(inlines) }
    val hasSpoiler = remember(inlines) { containsSpoilerNode(inlines) }
    val annotated = remember(inlines, searchQuery, textColor, linkColor, codeBg, spoilerMaskColor, spoilersRevealed, isDark) {
        applySearchHighlight(
            buildInlinesAnnotatedString(inlines, textColor, linkColor, codeBg, spoilerMaskColor, spoilersRevealed, onOpenUrl),
            searchQuery,
            isDark,
        )
    }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        if (annotated.isNotEmpty()) {
            Text(
                text = annotated,
                color = textColor,
                fontSize = fontSizeSp.sp,
                fontWeight = fontWeight,
                lineHeight = (fontSizeSp + 5).sp,
                modifier = if (hasSpoiler && !spoilersRevealed) {
                    Modifier.clickable(onClick = onRevealSpoilers)
                } else Modifier,
            )
        }
        if (fileChips.isNotEmpty()) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                fileChips.forEach { chip ->
                    val toneColor = chip.tone.accentColor(isDark)
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = toneColor.copy(alpha = 0.14f),
                        border = BorderStroke(0.5.dp, toneColor.copy(alpha = 0.40f)),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                        ) {
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(4.dp))
                                    .background(toneColor)
                                    .padding(horizontal = 4.dp, vertical = 1.dp),
                            ) {
                                Text(
                                    text = chip.extBadge,
                                    color = solidBubbleTextColor(toneColor),
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 9.sp,
                                    fontWeight = FontWeight.Bold,
                                )
                            }
                            Text(
                                text = chip.path,
                                color = textColor,
                                fontFamily = FontFamily.Monospace,
                                fontSize = 11.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        }
    }
}

private fun collectFileChips(inlines: List<RichInlineNode>): List<RichInlineNode.FileChip> = buildList {
    inlines.forEach { node ->
        when (node) {
            is RichInlineNode.FileChip -> add(node)
            is RichInlineNode.Bold -> addAll(collectFileChips(node.children))
            is RichInlineNode.Italic -> addAll(collectFileChips(node.children))
            is RichInlineNode.Strikethrough -> addAll(collectFileChips(node.children))
            is RichInlineNode.Link -> addAll(collectFileChips(node.children))
            is RichInlineNode.Spoiler -> addAll(collectFileChips(node.children))
            else -> Unit
        }
    }
}

private fun containsSpoilerNode(inlines: List<RichInlineNode>): Boolean = inlines.any { node ->
    when (node) {
        is RichInlineNode.Spoiler -> true
        is RichInlineNode.Bold -> containsSpoilerNode(node.children)
        is RichInlineNode.Italic -> containsSpoilerNode(node.children)
        is RichInlineNode.Strikethrough -> containsSpoilerNode(node.children)
        is RichInlineNode.Link -> containsSpoilerNode(node.children)
        else -> false
    }
}

private val AUTO_INLINE_URL_REGEX = Regex("https?://[^\\s<>()\\[\\]\"']+")

private fun buildInlinesAnnotatedString(
    inlines: List<RichInlineNode>,
    textColor: Color,
    linkColor: Color,
    codeBg: Color,
    spoilerMaskColor: Color,
    revealSpoilers: Boolean,
    onOpenUrl: (String) -> Unit,
): AnnotatedString = buildAnnotatedString {
    fun appendNode(node: RichInlineNode) {
        when (node) {
            is RichInlineNode.Text -> {
                val baseStart = length
                append(node.text)
                for (m in AUTO_INLINE_URL_REGEX.findAll(node.text)) {
                    val u = m.value
                    if (isSafeHttpUrl(u)) {
                        addLink(
                            LinkAnnotation.Url(
                                url = u,
                                styles = TextLinkStyles(
                                    style = SpanStyle(color = linkColor, textDecoration = TextDecoration.Underline),
                                ),
                                linkInteractionListener = { onOpenUrl(u) },
                            ),
                            baseStart + m.range.first,
                            baseStart + m.range.last + 1,
                        )
                    }
                }
            }
            is RichInlineNode.Bold -> {
                val start = length
                node.children.forEach(::appendNode)
                addStyle(SpanStyle(fontWeight = FontWeight.Bold), start, length)
            }
            is RichInlineNode.Italic -> {
                val start = length
                node.children.forEach(::appendNode)
                addStyle(SpanStyle(fontStyle = FontStyle.Italic), start, length)
            }
            is RichInlineNode.Strikethrough -> {
                val start = length
                node.children.forEach(::appendNode)
                addStyle(SpanStyle(textDecoration = TextDecoration.LineThrough), start, length)
            }
            is RichInlineNode.InlineCode -> {
                val start = length
                append(node.code)
                addStyle(SpanStyle(fontFamily = FontFamily.Monospace, background = codeBg), start, length)
            }
            is RichInlineNode.Link -> {
                val start = length
                node.children.forEach(::appendNode)
                if (isSafeHttpUrl(node.url)) {
                    addLink(
                        LinkAnnotation.Url(
                            url = node.url,
                            styles = TextLinkStyles(
                                style = SpanStyle(color = linkColor, textDecoration = TextDecoration.Underline),
                            ),
                            linkInteractionListener = { onOpenUrl(node.url) },
                        ),
                        start,
                        length,
                    )
                }
            }
            is RichInlineNode.Spoiler -> {
                val start = length
                node.children.forEach(::appendNode)
                if (!revealSpoilers) {
                    addStyle(
                        SpanStyle(color = textColor.copy(alpha = 0.08f), background = spoilerMaskColor),
                        start,
                        length,
                    )
                }
            }
            is RichInlineNode.FileChip -> {
                val start = length
                append("@${node.path}")
                addStyle(SpanStyle(color = linkColor, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Medium), start, length)
            }
            RichInlineNode.SoftBreak -> append(' ')
            RichInlineNode.HardBreak -> append('\n')
        }
    }
    inlines.forEach(::appendNode)
}

internal fun applySearchHighlight(
    source: AnnotatedString,
    searchQuery: String,
    isDark: Boolean,
): AnnotatedString {
    val q = searchQuery.trim()
    if (q.isEmpty() || source.text.isEmpty()) return source
    val raw = source.text
    var idx = raw.indexOf(q, ignoreCase = true)
    if (idx < 0) return source
    val highlightBg = if (isDark) Color(0x99F5B841) else Color(0xB3FFE57F)
    val highlightFg = Color(0xFF141414)
    return buildAnnotatedString {
        append(source)
        while (idx >= 0) {
            addStyle(
                SpanStyle(background = highlightBg, color = highlightFg, fontWeight = FontWeight.SemiBold),
                idx,
                (idx + q.length).coerceAtMost(raw.length),
            )
            idx = raw.indexOf(q, startIndex = idx + q.length, ignoreCase = true)
        }
    }
}

private val CODE_KEYWORDS: Set<String> = setOf(
    "fun", "val", "var", "class", "object", "interface", "enum", "sealed", "data", "override",
    "private", "public", "internal", "protected", "return", "if", "else", "when", "for", "while",
    "try", "catch", "finally", "throw", "import", "package", "suspend", "true", "false", "null",
    "fn", "let", "mut", "pub", "struct", "impl", "trait", "match", "use", "mod", "async", "await",
    "const", "static", "def", "from", "as", "with", "yield", "lambda", "function", "export",
    "default", "switch", "case", "break", "continue", "type", "select", "where", "insert", "update",
)

private fun isUnifiedDiffBlock(language: String, code: String): Boolean {
    val normLang = language.trim().lowercase(Locale.ROOT)
    if (normLang == "diff" || normLang == "patch") return true
    val lines = code.lineSequence().take(40).toList()
    val hasHunk = lines.any { it.startsWith("@@ ") || it.startsWith("+++ ") || it.startsWith("--- ") }
    val hasChanges = lines.any { it.startsWith("+") && !it.startsWith("+++") } ||
        lines.any { it.startsWith("-") && !it.startsWith("---") }
    return hasHunk && hasChanges
}

private fun highlightCodeSyntax(
    code: String,
    linkColor: Color,
    isDark: Boolean,
): AnnotatedString = buildAnnotatedString {
    append(code)
    val commentColor = if (isDark) Color(0xFF8B949E) else Color(0xFF6E7781)
    val stringColor = if (isDark) Color(0xFFA5D6FF) else Color(0xFF0A3069)
    val numberColor = if (isDark) Color(0xFF79C0FF) else Color(0xFF0550AE)
    val keywordColor = if (isDark) Color(0xFFFF7B72) else Color(0xFFCF222E)
    val typeColor = linkColor

    var i = 0
    val n = code.length
    while (i < n) {
        val ch = code[i]
        when {
            (ch == '/' && i + 1 < n && code[i + 1] == '/') ||
                (ch == '#' && (i == 0 || code[i - 1] == '\n' || code[i - 1] == ' ')) -> {
                val start = i
                while (i < n && code[i] != '\n') i++
                addStyle(SpanStyle(color = commentColor, fontStyle = FontStyle.Italic), start, i)
            }
            ch == '"' || ch == '\'' -> {
                val quote = ch
                val start = i
                i++
                while (i < n && code[i] != quote && code[i] != '\n') {
                    if (code[i] == '\\' && i + 1 < n) i++
                    i++
                }
                if (i < n && code[i] == quote) i++
                addStyle(SpanStyle(color = stringColor), start, i)
            }
            ch.isDigit() && (i == 0 || (!code[i - 1].isLetterOrDigit() && code[i - 1] != '_')) -> {
                val start = i
                while (i < n && (code[i].isLetterOrDigit() || code[i] == '.' || code[i] == '_')) i++
                addStyle(SpanStyle(color = numberColor), start, i)
            }
            ch.isLetter() || ch == '_' || ch == '@' -> {
                val start = i
                if (ch == '@') i++
                while (i < n && (code[i].isLetterOrDigit() || code[i] == '_')) i++
                val token = code.substring(start, i)
                when {
                    token.startsWith("@") -> addStyle(SpanStyle(color = typeColor, fontWeight = FontWeight.Medium), start, i)
                    token in CODE_KEYWORDS -> addStyle(SpanStyle(color = keywordColor, fontWeight = FontWeight.SemiBold), start, i)
                    token.length >= 2 && token[0].isUpperCase() && token.any(Char::isLowerCase) ->
                        addStyle(SpanStyle(color = typeColor), start, i)
                }
            }
            else -> i++
        }
    }
}

@Composable
private fun MarkdownCodeBlockCard(
    language: String,
    code: String,
    codeBg: Color,
    codeFg: Color,
    linkColor: Color,
    copyLabel: String,
    onCopy: () -> Unit,
) {
    val isDark = codeBg.red * 0.299f + codeBg.green * 0.587f + codeBg.blue * 0.114f < 0.45f
    val isDiff = remember(language, code) { isUnifiedDiffBlock(language, code) }
    val lines = remember(code) { code.lines() }
    val diffStats = remember(isDiff, lines) {
        if (!isDiff) null
        else {
            val added = lines.count { it.startsWith("+") && !it.startsWith("+++") }
            val removed = lines.count { it.startsWith("-") && !it.startsWith("---") }
            added to removed
        }
    }
    val addBg = if (isDark) Color(0xFF143524) else Color(0xFFE6FFEC)
    val addFg = if (isDark) Color(0xFF7EE787) else Color(0xFF116329)
    val delBg = if (isDark) Color(0xFF3E191E) else Color(0xFFFFEBE9)
    val delFg = if (isDark) Color(0xFFFFA198) else Color(0xFF82071E)
    val hunkBg = linkColor.copy(alpha = if (isDark) 0.16f else 0.10f)

    Surface(
        shape = RoundedCornerShape(10.dp),
        color = codeBg,
        border = BorderStroke(0.5.dp, codeFg.copy(alpha = 0.12f)),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = if (isDiff) "diff" else language.ifBlank { "code" },
                        color = linkColor,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    if (diffStats != null) {
                        Text(
                            text = "+${diffStats.first}",
                            color = addFg,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                        )
                        Text(
                            text = "-${diffStats.second}",
                            color = delFg,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                        )
                    } else if (lines.size > 1) {
                        Text(
                            text = "${lines.size}L",
                            color = codeFg.copy(alpha = 0.55f),
                            fontFamily = FontFamily.Monospace,
                            fontSize = 10.sp,
                        )
                    }
                }
                Text(
                    text = copyLabel,
                    color = linkColor,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .clickable(onClick = onCopy)
                        .padding(horizontal = 4.dp, vertical = 2.dp),
                )
            }
            if (isDiff) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                ) {
                    lines.forEach { line ->
                        val (bg, fg) = when {
                            line.startsWith("@@") -> hunkBg to linkColor
                            line.startsWith("+") && !line.startsWith("+++") -> addBg to addFg
                            line.startsWith("-") && !line.startsWith("---") -> delBg to delFg
                            else -> Color.Transparent to codeFg
                        }
                        Text(
                            text = line.ifEmpty { " " },
                            color = fg,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 12.sp,
                            lineHeight = 17.sp,
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(bg)
                                .padding(horizontal = 4.dp, vertical = 0.5.dp),
                        )
                    }
                }
            } else {
                val highlighted = remember(code, linkColor, isDark) {
                    highlightCodeSyntax(code, linkColor, isDark)
                }
                Box(modifier = Modifier.horizontalScroll(rememberScrollState())) {
                    Text(
                        text = highlighted,
                        color = codeFg,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 12.sp,
                        lineHeight = 17.sp,
                    )
                }
            }
        }
    }
}

