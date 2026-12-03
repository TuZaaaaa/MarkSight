package marksight

import com.intellij.openapi.progress.ProgressManager
import marksight.VisualDiffEngine.Change
import marksight.VisualDiffEngine.Row
import org.commonmark.ext.gfm.tables.TableCell
import org.commonmark.node.Block
import org.commonmark.node.Code
import org.commonmark.node.FencedCodeBlock
import org.commonmark.node.Image
import org.commonmark.node.IndentedCodeBlock
import org.commonmark.node.Link
import org.commonmark.node.Node
import org.commonmark.node.SoftLineBreak
import org.commonmark.node.Text
import org.commonmark.renderer.NodeRenderer
import org.commonmark.renderer.html.AttributeProvider
import org.commonmark.renderer.html.HtmlRenderer
import org.commonmark.renderer.html.HtmlWriter
import java.net.URI
import java.nio.file.Files
import java.nio.file.Path
import java.security.MessageDigest
import java.util.Base64
import java.util.IdentityHashMap

internal object MarkdownRenderer {
    private val stylesheet = checkNotNull(javaClass.getResource("/diff.css")).readText()
    private val navigation = checkNotNull(javaClass.getResource("/diff-navigation.js")).readText()
    private val navigationHash =
        Base64.getEncoder().encodeToString(MessageDigest.getInstance("SHA-256").digest(navigation.toByteArray()))
    private val grapheme = Regex("\\X")

    private data class MarkedText(val style: String, val ranges: List<IntRange>)
    private data class Jump(val id: String, val row: Row)

    fun render(
        rows: List<Row>,
        reference: String,
        dark: Boolean = false,
        imageSource: (String) -> String? = { safeWebUrl(it, httpsOnly = true) },
        highlight: ((FencedCodeBlock, HtmlWriter, (Int, Int) -> Unit) -> Unit)? = null,
    ): String {
        val decorations = IdentityHashMap<Node, String>()
        val itemTargets = IdentityHashMap<Node, String>()
        val rowTargets = IdentityHashMap<Row, String>()
        val detailedRows = mutableSetOf<Row>()
        val detail = IdentityHashMap<Node, MarkedText>()
        val jumps = buildList {
            for (row in rows) {
                ProgressManager.checkCanceled()
                if (row.change == Change.UNCHANGED) continue
                if (row.items.isEmpty()) {
                    val id = "change-${size + 1}"
                    rowTargets[row] = id
                    add(Jump(id, row))
                    if (collectDetail(row, detail)) detailedRows.add(row)
                    continue
                }
                for (item in row.items) {
                    val fine = collectDetail(item, detail)
                    item.old?.let {
                        if (item.change == Change.UNCHANGED) decorations[it.node] = "unchanged-item"
                        else if (!fine) decorations[it.node] = "removed"
                    }
                    item.new?.let {
                        if (item.change == Change.UNCHANGED) decorations[it.node] = "unchanged-item"
                        else if (!fine) decorations[it.node] = "added"
                    }
                    if (item.change != Change.UNCHANGED) {
                        val id = "change-${size + 1}"
                        itemTargets[(item.new ?: checkNotNull(item.old)).node] = id
                        add(Jump(id, item))
                    }
                }
            }
        }
        val renderer = HtmlRenderer.builder()
            .extensions(MarkdownBlockParser.extensions)
            .escapeHtml(true)
            .sanitizeUrls(true)
            .attributeProviderFactory {
                AttributeProvider { node, _, attributes ->
                    decorations[node]?.let { attributes["class"] = it }
                    itemTargets[node]?.let { attributes["id"] = it }
                    when (node) {
                        is Image -> {
                            attributes.remove("src")
                            imageSource(node.destination)?.let { attributes["src"] = it }
                            attributes["referrerpolicy"] = "no-referrer"
                        }
                        is Link -> {
                            attributes.remove("href")
                            safeWebUrl(node.destination)?.let { attributes["href"] = it }
                        }
                    }
                }
            }
            .nodeRendererFactory { context ->
                object : NodeRenderer {
                    override fun getNodeTypes(): Set<Class<out Node>> =
                        setOf(Text::class.java, Code::class.java, FencedCodeBlock::class.java, IndentedCodeBlock::class.java)

                    override fun render(node: Node) {
                        val writer = context.writer
                        when (node) {
                            is Text -> writeText(writer, node.literal, detail[node])(0, node.literal.length)
                            is Code -> {
                                writer.tag("code", context.extendAttributes(node, "code", emptyMap()))
                                writeText(writer, node.literal, detail[node])(0, node.literal.length)
                                writer.tag("/code")
                            }
                            is FencedCodeBlock -> writeCodeBlock(node, node.literal, fenceLanguage(node))
                            is IndentedCodeBlock -> writeCodeBlock(node, node.literal, "")
                        }
                    }

                    private fun writeCodeBlock(node: Node, literal: String, language: String) {
                        val writer = context.writer
                        writer.line()
                        writer.tag("pre", context.extendAttributes(node, "pre", emptyMap()))
                        val attributes = if (language.isEmpty()) emptyMap() else mapOf("class" to "language-$language")
                        writer.tag("code", context.extendAttributes(node, "code", attributes))
                        val write = writeText(writer, literal, detail[node])
                        if (node is FencedCodeBlock && highlight != null) highlight(node, writer, write)
                        else write(0, literal.length)
                        writer.tag("/code")
                        writer.tag("/pre")
                        writer.line()
                    }
                }
            }
            .build()

        return buildString {
            append("""<!doctype html><html class="${if (dark) "dark" else "light"}"><head><meta charset="utf-8">
                <meta http-equiv="Content-Security-Policy" content="default-src 'none'; style-src 'unsafe-inline'; img-src data: https:; script-src 'sha256-$navigationHash'">
                <meta name="referrer" content="no-referrer">
                <title>Markdown visual diff</title><style>$stylesheet</style></head><body>
                <input id="hide" type="checkbox"><label class="toolbar" for="hide">Hide unchanged</label>
                <div class="workspace">""")
            if (jumps.isNotEmpty()) appendNavigation(jumps, detail)
            append("""<div class="comparison">
                <div class="columns"><header>${escape(reference)}</header><header>Working Tree</header></div>
                <main aria-label="Markdown comparison">""")
            for (row in rows) {
                ProgressManager.checkCanceled()
                val rowClass = if (row.change == Change.UNCHANGED) "row unchanged" else "row"
                val wholeBlock = row.change != Change.UNCHANGED && row.items.isEmpty() &&
                    row !in detailedRows
                val id = rowTargets[row]?.let { """ id="$it"""" }.orEmpty()
                val left = if (row.old != null && wholeBlock) " removed" else ""
                val right = if (row.new != null && wholeBlock) " added" else ""
                append("""<div class="$rowClass"$id><div class="cell$left">""")
                row.old?.let { renderer.render(it.node, this) }
                append("""</div><div class="cell$right">""")
                row.new?.let { renderer.render(it.node, this) }
                append("</div></div>")
            }
            if (rows.all { it.change == Change.UNCHANGED }) {
                append("""<p class="identical ${if (rows.isEmpty()) "empty" else ""}">No visual changes.</p>""")
            }
            append("</main></div></div><script>$navigation</script></body></html>")
        }
    }

    private fun collectDetail(row: Row, detail: MutableMap<Node, MarkedText>): Boolean {
        if (row.change != Change.MODIFIED) return false
        val old = checkNotNull(row.old).node
        val new = checkNotNull(row.new).node
        val ranges = InlineDiff.compare(old, new)
        if (ranges.isEmpty()) return false
        for ((node, edits) in ranges) {
            val style = if (generateSequence(node) { it.parent }.any { it === old }) "removed-text" else "added-text"
            detail[node] = MarkedText(style, edits)
        }
        return true
    }

    private fun writeText(writer: HtmlWriter, text: String, marks: MarkedText?): (Int, Int) -> Unit {
        var index = 0
        return { start, end ->
            var offset = start
            if (marks != null) {
                while (index < marks.ranges.size && offset < end) {
                    val range = marks.ranges[index]
                    if (range.first >= end) break
                    val markedEnd = minOf(end, range.last + 1)
                    if (offset < range.first) writer.text(text.substring(offset, range.first))
                    if (offset < markedEnd) {
                        writer.tag("mark", mapOf("class" to marks.style))
                        writer.text(text.substring(maxOf(offset, range.first), markedEnd))
                        writer.tag("/mark")
                        offset = markedEnd
                    }
                    if (markedEnd <= range.last) break
                    index++
                }
            }
            if (offset < end) writer.text(text.substring(offset, end))
        }
    }

    private fun StringBuilder.appendNavigation(jumps: List<Jump>, detail: Map<Node, MarkedText>) {
        append("""<nav class="changes" aria-label="Changes"><details open>
            <summary>Changes <span class="change-count">${jumps.size}</span></summary><ul>""")
        for ((id, row) in jumps) {
            val node = (row.new ?: checkNotNull(row.old)).node
            val kind = when (row.change) {
                Change.ADDED -> "Added"
                Change.REMOVED -> "Removed"
                else -> "Modified"
            }
            val oldLine = row.old?.let { changeLine(it.node, detail[it.node]) }
            val newLine = row.new?.let { changeLine(it.node, detail[it.node]) }
            val location = when {
                oldLine != null && newLine != null && oldLine != newLine -> "L$oldLine → L$newLine"
                else -> (newLine ?: oldLine)?.let { "L$it" }.orEmpty()
            }
            append("""<li><a href="#$id"><span class="change-meta"><strong class="kind-${kind.lowercase()}">$kind</strong>""")
            append("""<span>$location</span></span>""")
            val preview = grapheme.findAll(preview(node, detail[node])).take(64).joinToString("") { it.value }
            if (preview.isNotEmpty()) append("""<span class="change-preview">${escape(preview)}</span>""")
            append("</a></li>")
        }
        append("</ul></details></nav>")
    }

    private fun codeLiteral(node: Node): String? = when (node) {
        is FencedCodeBlock -> node.literal
        is IndentedCodeBlock -> node.literal
        else -> null
    }

    private fun changeLine(node: Node, marks: MarkedText?): Int? {
        val start = node.sourceSpans.firstOrNull()?.lineIndex?.plus(1) ?: return null
        val code = codeLiteral(node)
        if (code == null || marks == null) return start
        val offset = marks.ranges.first().first
        return start + (if (node is FencedCodeBlock) 1 else 0) + code.take(offset).count { it == '\n' }
    }

    private fun preview(node: Node, marks: MarkedText?): String {
        codeLiteral(node)?.let { literal ->
            val offset = marks?.ranges?.first()?.first ?: 0
            return literal.substring(offset).lineSequence().firstOrNull { it.isNotBlank() }?.trim().orEmpty()
        }
        return buildString {
            for (part in previewParts(node)) {
                append(part)
                if (length >= 256) break
            }
        }.trim()
    }

    private fun previewParts(node: Node): Sequence<String> = sequence {
        when (node) {
            is Text -> yield(node.literal)
            is Code -> yield(node.literal)
            is SoftLineBreak -> yield(" ")
            else -> for (child in node.children()) {
                if (child is TableCell || (child is Block && child.previous != null)) yield(" ")
                yieldAll(previewParts(child))
            }
        }
    }

    fun images(root: Path, directory: Path): (String) -> String? {
        val cache = mutableMapOf<String, String?>()
        val repository = root.toRealPath()
        var remaining = 8 * 1024 * 1024
        return resolve@{ destination ->
            safeWebUrl(destination, httpsOnly = true)?.let { return@resolve it }
            cache.getOrPut(destination) {
                try {
                    val uri = URI(destination)
                    if (uri.isAbsolute || uri.rawAuthority != null || uri.path.isNullOrEmpty()) return@getOrPut null
                    val candidate = Path.of(uri.path)
                    if (candidate.isAbsolute) return@getOrPut null
                    val image = directory.resolve(candidate).toRealPath()
                    if (!image.startsWith(repository) || !Files.isRegularFile(image)) return@getOrPut null
                    val mime = when (image.fileName.toString().substringAfterLast('.').lowercase()) {
                        "png" -> "image/png"
                        "jpg", "jpeg" -> "image/jpeg"
                        "gif" -> "image/gif"
                        "webp" -> "image/webp"
                        else -> return@getOrPut null
                    }
                    val limit = minOf(remaining, 2 * 1024 * 1024)
                    val data = Files.newInputStream(image).use { it.readNBytes(limit + 1) }
                    if (data.size > limit) return@getOrPut null
                    remaining -= data.size
                    "data:$mime;base64,${Base64.getEncoder().encodeToString(data)}"
                } catch (_: java.io.IOException) {
                    null
                } catch (_: java.net.URISyntaxException) {
                    null
                } catch (_: java.nio.file.InvalidPathException) {
                    null
                }
            }
        }
    }

    fun safeWebUrl(url: String, httpsOnly: Boolean = false): String? {
        val uri = try { URI(url) } catch (_: java.net.URISyntaxException) { return null }
        val scheme = uri.scheme?.lowercase()
        if (scheme != "https" && (httpsOnly || scheme != "http")) return null
        return if (uri.host != null && uri.userInfo == null) uri.toASCIIString() else null
    }

    private fun escape(text: String): String =
        text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
}
