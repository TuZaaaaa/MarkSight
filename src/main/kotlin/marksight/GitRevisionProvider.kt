package marksight

import com.intellij.openapi.application.runReadActionBlocking
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.vcs.ProjectLevelVcsManager
import com.intellij.openapi.vcs.VcsException
import com.intellij.vcsUtil.VcsFileUtil
import com.intellij.vcsUtil.VcsUtil
import com.intellij.openapi.vfs.VirtualFile
import git4idea.GitContentRevision
import git4idea.GitRevisionNumber
import git4idea.GitVcs
import git4idea.index.GitIndexUtil
import java.nio.file.Path

internal object GitRevisionProvider {
    private const val MAX_CHARS = 1_000_000

    data class Comparison(val original: String, val updated: String, val repositoryRoot: Path)

    fun compare(
        project: Project,
        file: VirtualFile,
        reference: String,
        revisions: MutableMap<Pair<VirtualFile, String>, GitRevisionNumber> = mutableMapOf(),
    ): Comparison {
        if (reference.isBlank() || reference.startsWith('-') || reference.any { it.isWhitespace() || it == ':' }) {
            throw VcsException("Enter a Git revision such as HEAD~1 or a commit hash.")
        }
        val mapping = ProjectLevelVcsManager.getInstance(project).getVcsRootObjectFor(file)
        val root = mapping?.path?.takeIf { mapping.vcs is GitVcs }
            ?: throw VcsException("This file is outside the project's configured Git roots.")
        val path = VcsUtil.getFilePath(file)
        val revision = try {
            revisions.getOrPut(root to reference) { GitRevisionNumber.resolve(project, root, reference) }
        } catch (error: VcsException) {
            throw VcsException("Git revision '$reference' could not be resolved. Git HEAD needs an initial commit.", error)
        }
        val relativePath = VcsFileUtil.relativePath(root, path)
        val entries = GitIndexUtil.listTreeForRawPaths(project, root, listOf(relativePath), revision)
        if (entries.none { it is GitIndexUtil.StagedFile && it.path.path == path.path }) {
            throw VcsException("This file has no version at '$reference'. It may be untracked, newly added, or renamed.")
        }
        val original = GitContentRevision.createRevision(path, revision, project, file.charset).content
            ?: throw VcsException("Git returned no Markdown content at '$reference'.")
        val updated = runReadActionBlocking {
            val document = FileDocumentManager.getInstance().getDocument(file)
            if (document != null && document.textLength <= MAX_CHARS) document.text else null
        } ?: throw VcsException("The current file is unavailable or exceeds the 1,000,000-character preview limit.")
        if (original.length > MAX_CHARS) {
            throw VcsException("The revision exceeds the 1,000,000-character preview limit.")
        }
        return Comparison(original, updated, root.toNioPath())
    }
}
