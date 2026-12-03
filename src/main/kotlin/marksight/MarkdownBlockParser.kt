package marksight

import org.commonmark.ext.gfm.tables.TableCell
import org.commonmark.ext.gfm.tables.TablesExtension
import org.commonmark.node.*
import org.commonmark.parser.IncludeSourceSpans
import org.commonmark.parser.Parser

internal object MarkdownBlockParser {
    val extensions = listOf(TablesExtension.create())
    private val parser = Parser.builder().extensions(extensions).includeSourceSpans(IncludeSourceSpans.BLOCKS).build()
    private val spaces = Regex("[ \\t]+")

    data class Block(val node: Node, val key: String, val items: List<Block>)

    fun parse(source: String): List<Block> =
        parser.parse(source).children().filterNot { it is LinkReferenceDefinition }.map(::block)

    private fun block(node: Node): Block {
        val items = if (node is ListBlock) node.children().map(::block) else emptyList()
        return Block(node, key(node), items)
    }

    fun key(node: Node): String = buildString { appendNode(node) }

    fun structure(node: Node): String = buildString { appendProperties(node) }

    private fun StringBuilder.appendProperties(node: Node) {
        when (node) {
            is Heading -> field(node.level)
            is OrderedList -> field(node.markerStartNumber ?: 1)
            is Code -> field(node.literal)
            is FencedCodeBlock -> {
                field(fenceLanguage(node))
                field(node.literal)
            }
            is IndentedCodeBlock -> {
                field("")
                field(node.literal)
            }
            is Link -> { field(node.destination); field(node.title) }
            is Image -> { field(node.destination); field(node.title) }
            is TableCell -> { field(node.isHeader); field(node.alignment) }
            is HtmlBlock -> field(node.literal)
            is HtmlInline -> field(node.literal)
        }
    }

    private fun StringBuilder.appendNode(node: Node) {
        val kind = if (node is IndentedCodeBlock) "FencedCodeBlock" else node.javaClass.simpleName
        append(kind).append('(')
        appendProperties(node)
        // Treat a soft wrap like a space, while keeping text distinct from structural markers.
        val text = StringBuilder()
        fun flushText() {
            if (text.isEmpty()) return
            append("Text(")
            field(text.toString().replace(spaces, " "))
            append(')')
            text.clear()
        }
        for (child in node.children()) {
            when (child) {
                is Text -> text.append(child.literal)
                is SoftLineBreak -> text.append(' ')
                is LinkReferenceDefinition -> Unit
                else -> { flushText(); appendNode(child) }
            }
        }
        flushText()
        append(')')
    }

    private fun StringBuilder.field(value: Any?) {
        val text = value?.toString().orEmpty()
        append(text.length).append(':').append(text)
    }
}

internal fun Node.children(): List<Node> = generateSequence(firstChild) { it.next }.toList()

internal fun fenceLanguage(node: FencedCodeBlock): String =
    node.info.orEmpty().takeWhile { !it.isWhitespace() }
