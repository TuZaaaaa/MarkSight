package marksight

import com.intellij.openapi.progress.ProgressManager
import com.intellij.util.diff.Diff
import com.intellij.util.diff.FilesTooBigForDiffException
import marksight.MarkdownBlockParser.Block
import org.commonmark.ext.gfm.tables.TableRow
import org.commonmark.node.OrderedList

internal object VisualDiffEngine {
    enum class Change { UNCHANGED, ADDED, REMOVED, MODIFIED }
    data class Row(val old: Block?, val new: Block?, val change: Change, val items: List<Row> = emptyList())

    fun compare(old: List<Block>, new: List<Block>): List<Row> = buildList {
        val changes = try {
            Diff.buildChanges(old.map(Block::key).toTypedArray(), new.map(Block::key).toTypedArray())
        } catch (_: FilesTooBigForDiffException) {
            // shortcut: present an oversized changed region as a replacement, upgrade if finer huge-file diffs are needed
            addChanged(old, new)
            return@buildList
        }

        var left = 0
        var right = 0
        var edit = changes
        while (edit != null) {
            ProgressManager.checkCanceled()
            while (left < edit.line0) add(Row(old[left++], new[right++], Change.UNCHANGED))
            addChanged(old.subList(left, left + edit.deleted), new.subList(right, right + edit.inserted))
            left += edit.deleted
            right += edit.inserted
            edit = edit.link
        }
        while (left < old.size) add(Row(old[left++], new[right++], Change.UNCHANGED))
    }

    private fun MutableList<Row>.addChanged(old: List<Block>, new: List<Block>) {
        if (old.firstOrNull()?.node is TableRow && new.firstOrNull()?.node is TableRow) {
            addAll(alignTableRows(old, new))
            return
        }
        if (old.map { it.node.javaClass } == new.map { it.node.javaClass }) {
            old.zip(new).forEach { (before, after) -> add(replace(before, after)) }
            return
        }
        // Align by block kind inside a changed region so inserted blocks do not shift unrelated replacements.
        val changes = try {
            Diff.buildChanges(old.map { it.node.javaClass }.toTypedArray(), new.map { it.node.javaClass }.toTypedArray())
        } catch (_: FilesTooBigForDiffException) {
            addUnpaired(old, new)
            return
        }
        var left = 0
        var right = 0
        var edit = changes
        while (edit != null) {
            while (left < edit.line0) add(replace(old[left++], new[right++]))
            addUnpaired(old.subList(left, left + edit.deleted), new.subList(right, right + edit.inserted))
            left += edit.deleted
            right += edit.inserted
            edit = edit.link
        }
        while (left < old.size) add(replace(old[left++], new[right++]))
    }

    private fun MutableList<Row>.addUnpaired(old: List<Block>, new: List<Block>) {
        old.forEach { add(Row(it, null, Change.REMOVED)) }
        new.forEach { add(Row(null, it, Change.ADDED)) }
    }

    private fun replace(old: Block, new: Block): Row {
        if (old.key == new.key) return Row(old, new, Change.UNCHANGED)
        val items = if (old.items.isNotEmpty() && new.items.isNotEmpty() && sameStart(old, new)) {
            compare(old.items, new.items)
        } else emptyList()
        return Row(old, new, Change.MODIFIED, items)
    }

    private fun sameStart(old: Block, new: Block): Boolean =
        (old.node as? OrderedList)?.markerStartNumber == (new.node as? OrderedList)?.markerStartNumber

    private fun alignTableRows(old: List<Block>, new: List<Block>): List<Row> = buildList {
        // shortcut: bound similarity matching within each hunk, upgrade if large changed tables need pairing
        if (old.size.toLong() * new.size > 16_384) {
            addUnpaired(old, new)
            return@buildList
        }
        val before = old.map { it.node.children().map(MarkdownBlockParser::key) }
        val after = new.map { it.node.children().map(MarkdownBlockParser::key) }
        val scores = Array(old.size) { i ->
            ProgressManager.checkCanceled()
            IntArray(new.size) { j ->
                before[i].indices.count { before[i][it] == after[j].getOrNull(it) }
            }
        }
        val positional = old.size == new.size && scores.all { row -> row.all { it == 0 } }
        val best = Array(old.size + 1) { IntArray(new.size + 1) }
        val pairs = Array(old.size) { BooleanArray(new.size) }
        for (i in old.indices.reversed()) {
            ProgressManager.checkCanceled()
            for (j in new.indices.reversed()) {
                val matchingCells = scores[i][j]
                val skip = maxOf(best[i + 1][j], best[i][j + 1])
                val pair = best[i + 1][j + 1] + matchingCells * (minOf(old.size, new.size) + 1) + 1
                pairs[i][j] = (matchingCells > 0 || positional) && pair >= skip
                best[i][j] = if (pairs[i][j]) pair else skip
            }
        }
        var i = 0
        var j = 0
        while (i < old.size || j < new.size) {
            when {
                i < old.size && j < new.size && pairs[i][j] -> add(replace(old[i++], new[j++]))
                j == new.size || i < old.size && best[i + 1][j] >= best[i][j + 1] ->
                    add(Row(old[i++], null, Change.REMOVED))
                else -> add(Row(null, new[j++], Change.ADDED))
            }
        }
    }
}
