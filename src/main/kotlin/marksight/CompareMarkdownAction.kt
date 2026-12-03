package marksight

import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnAction
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.CommonDataKeys
import com.intellij.openapi.editor.colors.EditorColorsManager
import com.intellij.openapi.progress.ProgressIndicator
import com.intellij.openapi.progress.Task
import com.intellij.openapi.ui.Messages
import com.intellij.openapi.vcs.VcsException
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.ui.JBColor
import com.intellij.ui.jcef.JBCefApp
import git4idea.GitRevisionNumber
import java.io.IOException

open class CompareMarkdownAction : AnAction() {
    protected open fun reference(event: AnActionEvent): String? = "HEAD"

    override fun getActionUpdateThread() = ActionUpdateThread.BGT

    override fun update(event: AnActionEvent) {
        event.presentation.isEnabledAndVisible = markdownFiles(event).isNotEmpty()
    }

    override fun actionPerformed(event: AnActionEvent) {
        val project = event.project ?: return
        val files = markdownFiles(event)
        if (files.isEmpty()) return
        val single = files.singleOrNull()
        val projectPath = project.basePath?.trimEnd('/')?.plus('/')
        if (!JBCefApp.isSupported()) {
            Messages.showErrorDialog(project, "Install or select a JetBrains Runtime with JCEF to open the visual diff.", TITLE)
            return
        }
        val reference = reference(event) ?: return
        val dark = !JBColor.isBright()
        val colors = EditorColorsManager.getInstance().globalScheme
        val settings = DiffSettings.load()
        object : Task.Backgroundable(project, "Preparing Markdown Visual Diff", true) {
            private lateinit var html: String

            override fun run(indicator: ProgressIndicator) {
                val revisions = mutableMapOf<Pair<VirtualFile, String>, GitRevisionNumber>()
                val highlight = CodeHighlighting(colors)
                if (single == null) indicator.isIndeterminate = false
                val diffs = files.mapIndexed { index, file ->
                    indicator.checkCanceled()
                    val path = if (single != null) file.name
                    else projectPath?.let { file.path.removePrefix(it) } ?: file.path
                    if (single == null) {
                        indicator.text2 = path
                        indicator.fraction = index.toDouble() / files.size
                    }
                    try {
                        val comparison = GitRevisionProvider.compare(project, file, reference, revisions)
                        indicator.checkCanceled()
                        val old = MarkdownBlockParser.parse(comparison.original)
                        indicator.checkCanceled()
                        val new = MarkdownBlockParser.parse(comparison.updated)
                        val rows = VisualDiffEngine.compare(old, new)
                        val images = try {
                            MarkdownRenderer.images(comparison.repositoryRoot, file.toNioPath().parent)
                        } catch (_: IOException) {
                            { url: String -> MarkdownRenderer.safeWebUrl(url, httpsOnly = true) }
                        }
                        MarkdownRenderer.renderFile(rows, path, images, highlight::write, fileIndex = index.takeIf { single == null })
                    } catch (error: Exception) {
                        if (single != null || (error !is VcsException && error !is IOException)) throw error
                        MarkdownRenderer.unavailable(path, error.message ?: "Unable to read the comparison.")
                    }
                }
                indicator.checkCanceled()
                html = MarkdownRenderer.renderPage(diffs, reference, dark, settings)
            }

            override fun onSuccess() {
                if (project.isDisposed) return
                MarkdownDiffViewer(project, single?.name ?: "${files.size} files", html).show()
            }

            override fun onThrowable(error: Throwable) {
                if (error !is VcsException && error !is IOException) {
                    super.onThrowable(error)
                    return
                }
                if (!project.isDisposed) Messages.showErrorDialog(project, error.message ?: "Unable to read the comparison.", TITLE)
            }
        }.queue()
    }

    private fun markdownFiles(event: AnActionEvent): List<VirtualFile> {
        if (event.project == null) return emptyList()
        val files = event.getData(CommonDataKeys.VIRTUAL_FILE_ARRAY) ?: return emptyList()
        return if (files.all(::isMarkdownFile)) files.distinct() else emptyList()
    }

    private fun isMarkdownFile(file: VirtualFile): Boolean =
        file.isValid && file.isInLocalFileSystem && !file.isDirectory && file.extension?.lowercase() in MARKDOWN_EXTENSIONS

    class WithRevision : CompareMarkdownAction() {
        override fun reference(event: AnActionEvent): String? =
            Messages.showInputDialog(event.project, "Enter a Git revision (for example HEAD~1 or a commit hash).",
                TITLE, null)?.trim()
    }

    private companion object {
        val MARKDOWN_EXTENSIONS = setOf("md", "markdown", "mdown", "mkd", "mkdn")
        const val TITLE = "Compare Markdown Visually"
    }
}
