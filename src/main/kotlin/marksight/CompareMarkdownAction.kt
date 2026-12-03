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
import java.io.IOException

open class CompareMarkdownAction : AnAction() {
    protected open fun reference(event: AnActionEvent): String? = "HEAD"

    override fun getActionUpdateThread() = ActionUpdateThread.BGT

    override fun update(event: AnActionEvent) {
        event.presentation.isEnabledAndVisible = markdownFile(event) != null
    }

    override fun actionPerformed(event: AnActionEvent) {
        val project = event.project ?: return
        val file = markdownFile(event) ?: return
        if (!JBCefApp.isSupported()) {
            Messages.showErrorDialog(project, "Install or select a JetBrains Runtime with JCEF to open the visual diff.", TITLE)
            return
        }
        val reference = reference(event) ?: return
        val dark = !JBColor.isBright()
        val colors = EditorColorsManager.getInstance().globalScheme
        object : Task.Backgroundable(project, "Preparing Markdown Visual Diff", true) {
            private lateinit var html: String

            override fun run(indicator: ProgressIndicator) {
                val comparison = GitRevisionProvider.compare(project, file, reference)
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
                html = MarkdownRenderer.render(rows, reference, dark, images, CodeHighlighting(colors)::write)
            }

            override fun onSuccess() {
                if (!project.isDisposed) MarkdownDiffViewer(project, file.name, html).show()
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

    private fun markdownFile(event: AnActionEvent): VirtualFile? {
        if (event.project == null) return null
        return event.getData(CommonDataKeys.VIRTUAL_FILE_ARRAY)?.singleOrNull()?.takeIf {
            it.isValid && it.isInLocalFileSystem && !it.isDirectory &&
                it.extension?.lowercase() in setOf("md", "markdown", "mdown", "mkd", "mkdn")
        }
    }

    class WithRevision : CompareMarkdownAction() {
        override fun reference(event: AnActionEvent): String? =
            Messages.showInputDialog(event.project, "Enter a Git revision (for example HEAD~1 or a commit hash).",
                TITLE, null)?.trim()
    }

    private companion object {
        const val TITLE = "Compare Markdown Visually"
    }
}
