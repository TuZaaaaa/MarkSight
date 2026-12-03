package marksight

import marksight.VisualDiffEngine.Change.*
import org.junit.Assert.*
import org.junit.Test

class VisualDiffTest {
    @Test
    fun paragraphs() {
        assertEquals(listOf(UNCHANGED, ADDED), changes("Same.", "Same.\n\nNew."))
        assertEquals(listOf(UNCHANGED, REMOVED), changes("Same.\n\nRemoved.", "Same."))
        assertEquals(listOf(MODIFIED), changes("Old paragraph.", "Updated paragraph."))
    }

    @Test
    fun headingsAndConsecutiveChanges() {
        assertEquals(
            listOf(MODIFIED, MODIFIED, ADDED, UNCHANGED),
            changes("# Old\n\nOld text.\n\n## Stable", "# New\n\nNew text.\n\n> Added.\n\n## Stable"),
        )
    }

    @Test
    fun listItems() {
        val added = diff("# Features\n\n- Feature A\n- Feature B", "# Features\n\n* Feature A\n* Feature C\n* Feature B")
        assertEquals(listOf(UNCHANGED, MODIFIED), added.map { it.change })
        assertEquals(listOf(UNCHANGED, ADDED, UNCHANGED), added[1].items.map { it.change })
        val html = MarkdownRenderer.render(added, "HEAD")
        assertTrue("""<li class="added" data-change="change-1" id="change-1">Feature C</li>""" in html)
        assertTrue("""<a href="#change-1" """ in html)
        assertTrue("""<span class="change-line">L4</span>""" in html)
        assertFalse("""href="#change-2"""" in html)

        val removed = diff("1. One\n2. Unused\n3. Three", "1. One\n2. Three")
        assertEquals(listOf(UNCHANGED, REMOVED, UNCHANGED), removed.single().items.map { it.change })
        assertTrue("""<li class="removed" data-change="change-1" id="change-1">Unused</li>""" in MarkdownRenderer.render(removed, "HEAD"))
    }

    @Test
    fun tableAndCodeFence() {
        val original = "| A | B |\n| --- | --- |\n| 1 | 2 |\n\n```kotlin\nval a = 1\n```"
        val updated = original.replace("| 1 | 2 |", "| 1 | 3 |").replace("val a = 1", "val a = 2")
        val rows = diff(original, updated)
        assertEquals(listOf(MODIFIED, MODIFIED), rows.map { it.change })
        val html = MarkdownRenderer.render(rows, "HEAD")
        assertTrue("""<td class="added-edge"><mark class="added-text">3</mark></td>""" in html)
        assertTrue("""<code class="language-kotlin">val a = <mark class="added-text">2</mark>""" in html)
        assertFalse("""class="cell new added"""" in html)
    }

    @Test
    fun tableAlignsInsertedRemovedAndEditedRows() {
        val old = "| Path | Mode | Note |\n| - | - | - |\n| /old | GET | obsolete |\n| /keep | POST | old |\n| /same | GET | anchor |\n| /deleted | GET | end |"
        val new = "| Path | Mode | Description |\n| - | - | - |\n| /added | PUT | extra |\n| /keep | POST | new |\n| /same | GET | anchor |"
        val html = MarkdownRenderer.render(diff(old, new), "HEAD")
        assertEquals(2, Regex("""<table class="paired-table">""").findAll(html).count())
        assertEquals(3, Regex("""<tr class="table-gap"""").findAll(html).count())
        assertTrue("""<th class="added-edge"><mark class="added-text">Description</mark></th>""" in html)
        assertTrue("""<td class="added-edge"><mark class="added-text">new</mark></td>""" in html)
        assertTrue("""<span class="change-line">L4</span>""" in html)
        assertEquals(5, Regex("""<a href="#change-""").findAll(html).count())
    }

    @Test
    fun inlineChangesPreserveMarkupAndUnicode() {
        val html = MarkdownRenderer.render(diff(
            "Retry **once** with `flagA`。你好 👩‍💻。",
            "Retry **twice** with `flagB`。您好 👩‍🔬。",
        ), "HEAD")
        assertTrue("""Retry <strong><mark class="added-text">twice</mark></strong> with """ in html)
        assertTrue("""<code><mark class="added-text">flagB</mark></code>。<mark class="added-text">您</mark>好""" in html)
        assertTrue("""<mark class="added-text">👩‍🔬</mark>""" in html)
        assertTrue("""class="cell old removed-edge"""" in html)
    }

    @Test
    fun detailSurvivesSyntaxHighlightingAndStructureChangesKeepBlockHighlight() {
        val html = MarkdownRenderer.render(
            diff("```text\nkeep\nold\n```\n\n# Topic", "```text\nkeep\nnew\n```\n\n## Topic"),
            "HEAD",
            highlight = { fence, writer, write ->
                writer.tag("span")
                write(0, 6)
                writer.tag("/span")
                write(6, fence.literal.length)
            },
        )
        assertTrue("<span>keep\n<mark class=\"added-text\">n</mark></span><mark class=\"added-text\">ew</mark>\n" in html)
        assertTrue("""<div class="cell new added" data-change="change-2"><h2>Topic</h2>""" in html.replace("\n", ""))
    }

    @Test
    fun emptyIdenticalAndUnicode() {
        assertTrue(diff("", "").isEmpty())
        assertEquals(listOf(ADDED), changes("", "你好 🌏"))
        assertEquals(listOf(REMOVED), changes("你好 🌏", ""))
        assertEquals(listOf(UNCHANGED), changes("你好 🌏", "你好 🌏"))
        assertEquals(listOf(MODIFIED), changes("早上好", "晚上好"))
        assertTrue("你好 🌏" in MarkdownRenderer.render(diff("", "你好 🌏"), "HEAD"))
    }

    @Test
    fun equivalentMarkdownFormatting() {
        val old = "# Title\r\n\r\nUse **bold** text\r\nwith an \\* and [a][link].\r\n\r\n[link]: https://example.com"
        val new = "Title\n=====\n\nUse __bold__ text with an &#42; and [a](https://example.com)."
        assertEquals(listOf(UNCHANGED, UNCHANGED), changes(old, new))
        assertEquals(listOf(UNCHANGED), changes("~~~text\nvalue\n~~~", "````text\nvalue\n````"))
        assertEquals(listOf(MODIFIED), changes("text", "*text*"))
        assertEquals(listOf(MODIFIED), changes("text", "Text(4:text)"))
    }

    @Test
    fun viewDefaultsAndNeighboringContextAreRendered() {
        val html = MarkdownRenderer.render(
            diff("A\n\nB\n\nOld\n\nD\n\nE", "A\n\nB\n\nNew\n\nD\n\nE"),
            "HEAD",
            settings = DiffSettings(unified = true, hideUnchanged = true, wordWrap = false, syncScroll = false),
        )
        assertTrue("""<option value="unified" selected>""" in html)
        assertTrue("""<input id="hide" type="checkbox" checked>""" in html)
        assertTrue("""<input id="wrap" type="checkbox">""" in html)
        assertTrue("""<input id="sync" type="checkbox">""" in html)
        assertEquals(2, Regex("""class="row context"""").findAll(html).count())
        assertEquals(2, Regex("""class="row unchanged"""").findAll(html).count())
    }

    @Test
    fun batchKeepsSameNamedFilesAndFailedComparisonsDistinct() {
        val files = listOf(
            MarkdownRenderer.renderFile(diff("old", "new"), "api/guide.md", fileIndex = 0),
            MarkdownRenderer.renderFile(diff("off", "on"), "docs/guide.md", fileIndex = 1),
            MarkdownRenderer.unavailable("drafts/guide.md", "No revision for <draft>"),
        )
        val html = MarkdownRenderer.renderPage(files, "HEAD", false, DiffSettings())
        assertTrue("""data-file="file-0" data-path="api/guide.md"""" in html)
        assertTrue("""data-file="file-1" data-path="docs/guide.md"""" in html)
        for (index in 0..1) {
            assertTrue("""href="#file-$index-change-1"""" in html)
            assertTrue("""id="file-$index-change-1"""" in html)
        }
        assertTrue("""<template id="file-2"><p class="identical">No revision for &lt;draft&gt;</p>""" in html)
        assertEquals(1, Regex("<script>").findAll(html).count())
    }

    @Test
    fun safeRendering() {
        val source = "![remote](https://example.com/logo.png) [site](https://example.com)\n\n" +
            "[bad](javascript:alert%281%29)\n\n<script>alert(1)</script>"
        val html = MarkdownRenderer.render(diff("", source), "<revision>")
        assertTrue("src=\"https://example.com/logo.png\"" in html)
        assertTrue("href=\"https://example.com\"" in html)
        assertTrue("&lt;script&gt;" in html)
        assertTrue("&lt;revision&gt;" in html)
        assertEquals(1, Regex("<script>").findAll(html).count())
        assertFalse("<script>alert(1)" in html)
        assertFalse("href=\"javascript:" in html)
    }

    private fun diff(before: String, after: String) =
        VisualDiffEngine.compare(MarkdownBlockParser.parse(before), MarkdownBlockParser.parse(after))

    private fun changes(before: String, after: String) = diff(before, after).map { it.change }
}
