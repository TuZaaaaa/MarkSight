package marksight

import com.intellij.openapi.application.runReadActionBlocking
import com.intellij.openapi.editor.colors.EditorColorsScheme
import com.intellij.openapi.fileTypes.FileTypeManager
import com.intellij.openapi.fileTypes.SyntaxHighlighter
import com.intellij.openapi.fileTypes.SyntaxHighlighterFactory
import com.intellij.openapi.fileTypes.UnknownFileType
import com.intellij.openapi.progress.ProgressManager
import org.commonmark.node.FencedCodeBlock
import org.commonmark.renderer.html.HtmlWriter

internal class CodeHighlighting(private val colors: EditorColorsScheme) {
    private val highlighters = mutableMapOf<String, SyntaxHighlighter?>()

    fun write(fence: FencedCodeBlock, html: HtmlWriter, writeText: (Int, Int) -> Unit) {
        val language = fenceLanguage(fence).lowercase()
        val extension = when (language) {
            "kotlin" -> "kt"
            "javascript" -> "js"
            "typescript" -> "ts"
            "python" -> "py"
            "bash", "shell" -> "sh"
            "yaml" -> "yml"
            "markdown" -> "md"
            "c++", "cpp" -> "cpp"
            else -> language
        }
        // shortcut: leave large fences plain, upgrade if large snippets need highlighting
        val highlighter = if (extension.isEmpty() || fence.literal.length > 16_000) null else find(extension)
        if (highlighter == null) {
            writeText(0, fence.literal.length)
            return
        }
        val lexer = highlighter.highlightingLexer
        lexer.start(fence.literal)
        while (true) {
            val token = lexer.tokenType ?: break
            ProgressManager.checkCanceled()
            val keys = highlighter.getTokenHighlights(token)
            val color = keys.indices.reversed().firstNotNullOfOrNull { colors.getAttributes(keys[it])?.foregroundColor }
            if (color != null) {
                val rgb = (color.rgb and 0xFFFFFF).toString(16).padStart(6, '0')
                html.tag("span", mapOf("style" to "color:#$rgb"))
            }
            writeText(lexer.tokenStart, lexer.tokenEnd)
            if (color != null) html.tag("/span")
            lexer.advance()
        }
    }

    private fun find(extension: String): SyntaxHighlighter? = highlighters.getOrPut(extension) {
        runReadActionBlocking {
            val type = FileTypeManager.getInstance().getFileTypeByExtension(extension)
            if (type == UnknownFileType.INSTANCE) null
            else SyntaxHighlighterFactory.getSyntaxHighlighter(type, null, null)
        }
    }
}
