package marksight

import com.intellij.openapi.progress.ProgressManager
import com.intellij.util.diff.Diff
import com.intellij.util.diff.FilesTooBigForDiffException
import org.commonmark.node.Code
import org.commonmark.node.FencedCodeBlock
import org.commonmark.node.Image
import org.commonmark.node.IndentedCodeBlock
import org.commonmark.node.Node
import org.commonmark.node.Text
import java.util.IdentityHashMap

internal object InlineDiff {
    private val prose = Regex("[\\p{L}\\p{N}&&[^\\p{IsHan}\\p{IsHiragana}\\p{IsKatakana}\\p{IsHangul}]][\\p{L}\\p{M}\\p{N}_&&[^\\p{IsHan}\\p{IsHiragana}\\p{IsKatakana}\\p{IsHangul}]]*|[ \\t]+|\\X")
    private val code = Regex("[\\p{L}\\p{N}_$]+|\\s+|\\X")
    private const val MAX_DETAIL_LENGTH = 32_000

    fun compare(old: Node, new: Node): Map<Node, List<IntRange>> {
        val ranges = IdentityHashMap<Node, List<IntRange>>()
        return try {
            if (collect(old, new, ranges)) ranges else emptyMap()
        } catch (_: FilesTooBigForDiffException) {
            emptyMap()
        }
    }

    private fun collect(old: Node, new: Node, ranges: MutableMap<Node, List<IntRange>>): Boolean {
        ProgressManager.checkCanceled()
        if (old.javaClass != new.javaClass) return false
        when (old) {
            is Text -> return compareText(old, new, old.literal, (new as Text).literal, prose, ranges)
            is Code -> return compareText(old, new, old.literal, (new as Code).literal, prose, ranges)
            is FencedCodeBlock -> {
                new as FencedCodeBlock
                return fenceLanguage(old) == fenceLanguage(new) &&
                    compareText(old, new, old.literal, new.literal, code, ranges)
            }
            is IndentedCodeBlock ->
                return compareText(old, new, old.literal, (new as IndentedCodeBlock).literal, code, ranges)
            // Image labels render inside an attribute, where inline markup is unavailable.
            is Image -> return MarkdownBlockParser.key(old) == MarkdownBlockParser.key(new)
        }
        if (MarkdownBlockParser.structure(old) != MarkdownBlockParser.structure(new)) return false
        val before = old.children()
        val after = new.children()
        return before.size == after.size && before.indices.all { collect(before[it], after[it], ranges) }
    }

    private fun compareText(
        old: Node, new: Node, before: String, after: String, pattern: Regex,
        ranges: MutableMap<Node, List<IntRange>>,
    ): Boolean {
        if (before == after) return true
        // shortcut: keep oversized literals at block granularity to bound tokenization and rendering
        if (before.length + after.length > MAX_DETAIL_LENGTH) return false
        val left = pattern.findAll(before).toList()
        val right = pattern.findAll(after).toList()
        var change = Diff.buildChanges(left.map { it.value }.toTypedArray(), right.map { it.value }.toTypedArray())
        val removed = mutableListOf<IntRange>()
        val added = mutableListOf<IntRange>()
        while (change != null) {
            if (change.deleted > 0) {
                removed.add(left[change.line0].range.first..left[change.line0 + change.deleted - 1].range.last)
            }
            if (change.inserted > 0) {
                added.add(right[change.line1].range.first..right[change.line1 + change.inserted - 1].range.last)
            }
            change = change.link
        }
        if (removed.isNotEmpty()) ranges[old] = removed
        if (added.isNotEmpty()) ranges[new] = added
        return true
    }
}
