package marksight

import com.intellij.openapi.progress.ProgressManager
import com.intellij.util.diff.Diff
import com.intellij.util.diff.FilesTooBigForDiffException
import marksight.MarkdownBlockParser.Block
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
}
