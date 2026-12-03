package marksight

import com.intellij.openapi.progress.ProgressManager
import marksight.VisualDiffEngine.Change
import marksight.VisualDiffEngine.Row
import org.commonmark.ext.gfm.tables.TableBlock
import org.commonmark.ext.gfm.tables.TableBody
import org.commonmark.ext.gfm.tables.TableCell
import org.commonmark.ext.gfm.tables.TableHead
import org.commonmark.node.Block
import org.commonmark.node.Code
import org.commonmark.node.FencedCodeBlock
import org.commonmark.node.Heading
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
    private data class Jump(val id: String, val row: Row, val section: String)
    private data class TableDiff(val header: Row, val body: List<Row>)

    data class FileDiff(
        val path: String,
        val changes: String,
        val content: String,
        val count: Int = 0,
        val added: Int = 0,
        val removed: Int = 0,
        val unavailable: Boolean = false,
    )

    fun render(
        rows: List<Row>,
        reference: String,
        dark: Boolean = false,
        imageSource: (String) -> String? = { safeWebUrl(it, httpsOnly = true) },
        highlight: ((FencedCodeBlock, HtmlWriter, (Int, Int) -> Unit) -> Unit)? = null,
        filename: String = "",
        settings: DiffSettings = DiffSettings(),
    ): String = renderPage(listOf(renderFile(rows, filename, imageSource, highlight)), reference, dark, settings)

    fun unavailable(path: String, message: String): FileDiff =
        FileDiff(path, "", """<p class="identical">${escape(message)}</p>""", unavailable = true)

    fun renderFile(
        rows: List<Row>,
        path: String,
        imageSource: (String) -> String? = { safeWebUrl(it, httpsOnly = true) },
        highlight: ((FencedCodeBlock, HtmlWriter, (Int, Int) -> Unit) -> Unit)? = null,
        fileIndex: Int? = null,
    ): FileDiff {
        val decorations = IdentityHashMap<Node, String>()
        val targets = IdentityHashMap<Node, String>()
        val anchors = IdentityHashMap<Node, String>()
        val rowTargets = IdentityHashMap<Row, String>()
        val tableDiffs = IdentityHashMap<Row, TableDiff>()
        val tableTargets = IdentityHashMap<Row, String>()
        val detailedRows = mutableSetOf<Row>()
        val detail = IdentityHashMap<Node, MarkedText>()
        val jumps = mutableListOf<Jump>()
        var oldSection = ""
        var newSection = ""

        val changePrefix = fileIndex?.let { "file-$it-" }.orEmpty()
        fun addJump(row: Row): String {
            val id = "${changePrefix}change-${jumps.size + 1}"
            val section = if (row.new != null) newSection else oldSection
            jumps.add(Jump(id, row, section))
            return id
        }

        fun target(row: Row, id: String) {
            row.old?.let { targets[it.node] = id }
            row.new?.let { targets[it.node] = id }
            anchors[(row.new ?: checkNotNull(row.old)).node] = id
        }

        fun decorate(row: Row, fine: Boolean) {
            row.old?.let { decorations[it.node] = if (fine) "removed-edge" else "removed" }
            row.new?.let { decorations[it.node] = if (fine) "added-edge" else "added" }
        }

        fun decorateCells(row: Row) {
            val before = checkNotNull(row.old).node.children().map(MarkdownBlockParser::block)
            val after = checkNotNull(row.new).node.children().map(MarkdownBlockParser::block)
            for (index in 0 until maxOf(before.size, after.size)) {
                val left = before.getOrNull(index)
                val right = after.getOrNull(index)
                if (left?.key == right?.key) continue
                val cell = Row(left, right, Change.MODIFIED)
                val fine = left != null && right != null && collectDetail(cell, detail)
                decorate(cell, fine)
            }
        }

        for (row in rows) {
            ProgressManager.checkCanceled()
            val old = row.old?.node
            val new = row.new?.node
            if (old is Heading) oldSection = preview(old, null)
            if (new is Heading) newSection = preview(new, null)
            if (row.change == Change.UNCHANGED) continue
            if (old is TableBlock && new is TableBlock) {
                val before = old.firstChild.firstChild.let(MarkdownBlockParser::block)
                val after = new.firstChild.firstChild.let(MarkdownBlockParser::block)
                val header = Row(before, after, if (before.key == after.key) Change.UNCHANGED else Change.MODIFIED)
                val body = VisualDiffEngine.compare(tableRows(old), tableRows(new))
                tableDiffs[row] = TableDiff(header, body)
                for (part in listOf(header) + body) {
                    if (part.change == Change.UNCHANGED) continue
                    if (part.change == Change.MODIFIED) decorateCells(part) else decorate(part, false)
                    val id = addJump(part)
                    tableTargets[part] = id
                    target(part, id)
                }
                continue
            }
            if (row.items.isEmpty()) {
                rowTargets[row] = addJump(row)
                if (old !is Heading && collectDetail(row, detail)) detailedRows.add(row)
                continue
            }
            for (item in row.items) {
                if (item.change == Change.UNCHANGED) continue
                decorate(item, collectDetail(item, detail))
                target(item, addJump(item))
            }
        }
        val renderer = HtmlRenderer.builder()
            .extensions(MarkdownBlockParser.extensions)
            .escapeHtml(true)
            .sanitizeUrls(true)
            .attributeProviderFactory {
                AttributeProvider { node, _, attributes ->
                    decorations[node]?.let { attributes["class"] = it }
                    targets[node]?.let { attributes["data-change"] = it }
                    anchors[node]?.let { attributes["id"] = it }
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

        val content = buildString {
            for ((index, row) in rows.withIndex()) {
                ProgressManager.checkCanceled()
                val rowClass = when {
                    row.change != Change.UNCHANGED -> "row changed"
                    rows.getOrNull(index - 1)?.change.let { it != null && it != Change.UNCHANGED } ||
                        rows.getOrNull(index + 1)?.change.let { it != null && it != Change.UNCHANGED } -> "row context"
                    else -> "row unchanged"
                }
                val id = rowTargets[row]
                append("""<div class="$rowClass"${id?.let { """ id="$it"""" }.orEmpty()}>""")
                for ((side, block) in listOf("old" to row.old, "new" to row.new)) {
                    val style = if (side == "old") "removed" else "added"
                    val state = when {
                        block == null -> " gap"
                        row.change == Change.UNCHANGED -> ""
                        row in detailedRows -> " $style-edge"
                        row.items.isEmpty() && row !in tableDiffs -> " $style"
                        else -> ""
                    }
                    val attributes = id?.let { """ data-change="$it"""" }.orEmpty()
                    append("""<div class="cell $side$state"$attributes>""")
                    if (block != null) {
                        val table = tableDiffs[row]
                        if (table == null) renderer.render(block.node, this)
                        else appendTable(renderer, table, tableTargets, side == "old")
                    }
                    append("</div>")
                }
                append("</div>")
            }
            if (jumps.isEmpty()) append("""<p class="identical">No visual changes.</p>""")
        }
        return FileDiff(
            path, buildString { appendChanges(jumps, detail) }, content, jumps.size,
            jumps.count { it.row.change == Change.ADDED }, jumps.count { it.row.change == Change.REMOVED },
        )
    }

    fun renderPage(files: List<FileDiff>, reference: String, dark: Boolean, settings: DiffSettings): String {
        val batch = files.size > 1
        val first = files.first()
        return buildString {
            append("""<!doctype html><html class="${if (dark) "dark" else "light"}"><head><meta charset="utf-8">
                <meta http-equiv="Content-Security-Policy" content="default-src 'none'; style-src 'unsafe-inline'; img-src data: https:; script-src 'sha256-$navigationHash'">
                <meta name="referrer" content="no-referrer">
                <title>Markdown visual diff</title><style>$stylesheet</style></head><body>
                <div class="toolbar" role="group" aria-label="Diff controls">
                    <div class="toolbar-group">
                        <label>View <select id="view"><option value="split">Side-by-side</option><option value="unified"${if (settings.unified) " selected" else ""}>Unified</option></select></label>
                        <label><input id="hide" type="checkbox"${checked(settings.hideUnchanged)}> Hide unchanged</label>
                        <label><input id="wrap" type="checkbox"${checked(settings.wordWrap)}> Word wrap</label>
                        <label><input id="sync" type="checkbox"${checked(settings.syncScroll)}> Sync scroll</label>
                    </div>
                    <div class="toolbar-group change-controls">
                        <button id="previous" type="button" disabled title="Previous change (⌘↑ / Alt+↑)" aria-keyshortcuts="Meta+ArrowUp Alt+ArrowUp">↑ Previous</button>
                        <span id="position" aria-live="polite">${first.count} ${if (first.count == 1) "change" else "changes"}</span>
                        <button id="next" type="button" disabled title="Next change (⌘↓ / Alt+↓)" aria-keyshortcuts="Meta+ArrowDown Alt+ArrowDown">Next ↓</button>
                    </div>
                </div>
                <div class="workspace">""")
            appendNavigation(files)
            append("""<div id="sidebar-resizer" class="resizer" role="separator" tabindex="0" aria-label="Changes panel width"
                aria-orientation="vertical" aria-controls="changes-panel" aria-valuemin="150" aria-valuemax="420" aria-valuenow="260"></div>
                <div class="comparison">""")
            if (batch) append("""<div class="active-file" role="status"></div>""")
            append("""<div class="columns"><header title="Base revision">${escape(reference)}</header><header title="Current editor document, including unsaved changes">Working Tree</header></div>
                <main id="markdown-columns" aria-label="Markdown comparison" tabindex="0">""")
            if (!batch) append(first.content)
            append("""</main>
                <div id="column-resizer" class="resizer" role="separator" tabindex="0" aria-label="Base column width"
                    aria-orientation="vertical" aria-controls="markdown-columns" aria-valuemin="20" aria-valuemax="80" aria-valuenow="50"></div>
                </div></div>""")
            if (batch) files.forEachIndexed { index, file ->
                ProgressManager.checkCanceled()
                append("""<template id="file-$index">${file.content}</template>""")
            }
            append("<script>$navigation</script></body></html>")
        }
    }

    private fun tableRows(table: TableBlock): List<MarkdownBlockParser.Block> =
        (table.lastChild as? TableBody)?.children().orEmpty().map(MarkdownBlockParser::block)

    private fun StringBuilder.appendTable(
        renderer: HtmlRenderer, table: TableDiff, targets: Map<Row, String>, old: Boolean,
    ) {
        val header = checkNotNull(if (old) table.header.old else table.header.new).node
        val columns = header.children().size
        append("""<table class="paired-table">""")
        renderer.render(header.parent as TableHead, this)
        if (table.body.isNotEmpty()) {
            append("<tbody>")
            for (row in table.body) {
                val block = if (old) row.old else row.new
                if (block != null) renderer.render(block.node, this)
                else append("""<tr class="table-gap" aria-hidden="true" data-change="${targets.getValue(row)}"><td colspan="$columns"></td></tr>""")
            }
            append("</tbody>")
        }
        append("</table>")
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

    private fun StringBuilder.appendNavigation(files: List<FileDiff>) {
        val batch = files.size > 1
        val label = if (batch) "Files" else "Changes"
        val count = if (batch) files.size else files.single().count
        append("""<nav id="changes-panel" class="changes" aria-label="$label"><details open>
            <summary>$label <span class="change-count">$count</span></summary>""")
        if (batch) {
            for ((index, file) in files.withIndex()) {
                ProgressManager.checkCanceled()
                val name = file.path.substringAfterLast('/')
                val folder = file.path.substringBeforeLast('/', "")
                val status = if (file.unavailable) "Unavailable" else file.count.toString()
                append("""<details class="file-group" data-file="file-$index" data-path="${escapeAttribute(file.path)}">
                    <summary title="${escapeAttribute(file.path)}">
                    <span class="file-label"><span class="file-name">${escape(name)}</span>""")
                if (folder.isNotEmpty()) append("""<span class="file-folder">${escape(folder)}</span>""")
                append("</span>")
                if (file.unavailable) append("""<span class="change-count">$status</span>""")
                else append("""<span class="change-count" aria-label="$status ${if (file.count == 1) "change" else "changes"}">$status</span>""")
                append("</summary>")
                if (file.count > 0) append(file.changes)
                else append("""<p class="file-note">${if (file.unavailable) "See comparison error" else "No visual changes"}</p>""")
                append("</details>")
            }
        } else {
            val file = files.single()
            if (file.path.isNotBlank()) {
                append("""<div class="file-summary"><span class="file-name" title="${escapeAttribute(file.path)}">${escape(file.path)}</span>
                    <span class="kind-added" title="Added changes">+${file.added}</span>
                    <span class="kind-removed" title="Removed changes">−${file.removed}</span></div>""")
            }
            append(file.changes)
        }
        append("</details></nav>")
    }

    private fun StringBuilder.appendChanges(jumps: List<Jump>, detail: Map<Node, MarkedText>) {
        append("<ul>")
        for ((id, row, section) in jumps) {
            val node = (row.new ?: checkNotNull(row.old)).node
            val (kind, symbol) = when (row.change) {
                Change.ADDED -> "Added" to "+"
                Change.REMOVED -> "Removed" to "−"
                else -> "Modified" to "M"
            }
            val line = changeLine(node, detail[node])
            val preview = preview(node, detail[node]).ifEmpty { node.javaClass.simpleName }
            val summary = grapheme.findAll(preview).take(44).joinToString("") { it.value }
            val context = section.takeIf { it.isNotEmpty() && it != preview }?.let { "$kind · $it" } ?: kind
            append("""<li><a href="#$id" title="${escapeAttribute(preview)}">
                <span class="change-label"><strong class="kind-${kind.lowercase()}" aria-hidden="true">$symbol</strong>
                <span class="change-preview">${escape(summary)}</span>${line?.let { """<span class="change-line">L$it</span>""" }.orEmpty()}</span>
                <span class="change-meta">${escape(context)}</span>
                </a></li>""")
        }
        append("</ul>")
    }

    private fun codeLiteral(node: Node): String? = when (node) {
        is FencedCodeBlock -> node.literal
        is IndentedCodeBlock -> node.literal
        else -> null
    }

    private fun changeLine(node: Node, marks: MarkedText?): Int? {
        val start = node.sourceSpans.firstOrNull()?.lineIndex?.plus(1)
            ?: node.children().firstNotNullOfOrNull { changeLine(it, null) } ?: return null
        val code = codeLiteral(node)
        if (code == null || marks == null) return start
        val offset = marks.ranges.first().first
        return start + (if (node is FencedCodeBlock) 1 else 0) + code.take(offset).count { it == '\n' }
    }

    private fun preview(node: Node, marks: MarkedText?): String {
        codeLiteral(node)?.let { literal ->
            val offset = marks?.ranges?.first()?.first ?: 0
            val start = if (offset == 0) 0 else literal.lastIndexOf('\n', offset - 1) + 1
            return literal.substring(start).lineSequence().firstOrNull { it.isNotBlank() }?.trim().orEmpty()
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

    private fun escapeAttribute(text: String): String = escape(text).replace("\"", "&quot;")

    private fun checked(enabled: Boolean): String = if (enabled) " checked" else ""

    private fun escape(text: String): String =
        text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
}
