package marksight

import com.intellij.openapi.actionSystem.ActionManager
import com.intellij.openapi.actionSystem.ActionPlaces
import com.intellij.openapi.actionSystem.ActionUiKind
import com.intellij.openapi.actionSystem.AnAction
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.CommonDataKeys
import com.intellij.openapi.actionSystem.Presentation
import com.intellij.openapi.actionSystem.impl.SimpleDataContext
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.command.WriteCommandAction
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.vcs.ProjectLevelVcsManager
import com.intellij.openapi.vcs.VcsDirectoryMapping
import com.intellij.openapi.vcs.VcsException
import com.intellij.openapi.vcs.impl.ProjectLevelVcsManagerImpl
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.openapi.vfs.newvfs.impl.VfsRootAccess
import com.intellij.testFramework.PsiTestUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.Callable
import java.util.concurrent.TimeUnit

class GitRevisionProviderTest : BasePlatformTestCase() {
    fun testHeadOlderRevisionAndUntrackedFile() {
        val directory = Files.createTempDirectory("marksight-git").toRealPath()
        VfsRootAccess.allowRootAccess(testRootDisposable, directory.toString())
        val vcs = ProjectLevelVcsManager.getInstance(project) as ProjectLevelVcsManagerImpl
        val mappings = vcs.getDirectoryMappings()
        try {
            git(directory, "init", "--quiet")
            val tracked = directory.resolve("Guide [draft].md")
            Files.writeString(tracked, "# 旧版\n")
            git(directory, "add", "--", tracked.fileName.toString())
            git(directory, "commit", "-qm", "Initial Markdown")

            Files.writeString(tracked, "# 已提交\n")
            git(directory, "commit", "-qam", "Update Markdown")

            val untracked = directory.resolve("Untracked.md")
            Files.writeString(untracked, "New file\n")
            val local = LocalFileSystem.getInstance()
            val root = checkNotNull(local.refreshAndFindFileByNioFile(directory))
            PsiTestUtil.addContentRoot(module, root)
            val file = checkNotNull(local.refreshAndFindFileByNioFile(tracked))
            val newFile = checkNotNull(local.refreshAndFindFileByNioFile(untracked))
            vcs.setDirectoryMappings(listOf(VcsDirectoryMapping(root.path, "Git")))
            vcs.waitForInitialized()
            vcs.updateMappedVcsesImmediately()

            val document = checkNotNull(FileDocumentManager.getInstance().getDocument(file))
            WriteCommandAction.runWriteCommandAction(project) { document.setText("# 未保存\n") }
            assertEquals("# 已提交\n", compare(file, "HEAD").original)
            assertEquals("# 旧版\n", compare(file, "HEAD~1").original)
            assertEquals("# 未保存\n", compare(file, "HEAD").updated)
            val actions = ActionManager.getInstance()
            assertTrue(actions.getAction("MarkSight.CompareHead") is CompareMarkdownAction)
            assertTrue(actions.getAction("MarkSight.CompareRevision") is CompareMarkdownAction.WithRevision)

            for (id in listOf("MarkSight.CompareHead", "MarkSight.CompareRevision")) {
                val action = actions.getAction(id)
                assertTrue(isAvailable(action, file, newFile))
                assertFalse(isAvailable(action, file, root))
            }

            try {
                compare(newFile, "HEAD")
                fail("Expected an error for the untracked file")
            } catch (error: VcsException) {
                assertTrue(error.message.orEmpty().contains("no version at 'HEAD'"))
            }
            WriteCommandAction.runWriteCommandAction(project) { document.setText("# 已提交\n") }
            FileDocumentManager.getInstance().saveDocument(document)
        } finally {
            vcs.setDirectoryMappings(mappings)
            directory.toFile().deleteRecursively()
        }
    }

    private fun isAvailable(action: AnAction, vararg selection: VirtualFile): Boolean {
        val context = SimpleDataContext.builder()
            .add(CommonDataKeys.PROJECT, project)
            .add(CommonDataKeys.VIRTUAL_FILE_ARRAY, selection)
            .build()
        val event = AnActionEvent.createEvent(context, Presentation(), ActionPlaces.PROJECT_VIEW_POPUP, ActionUiKind.POPUP, null)
        action.update(event)
        return event.presentation.isEnabledAndVisible
    }

    private fun compare(file: VirtualFile, reference: String): GitRevisionProvider.Comparison =
        ApplicationManager.getApplication().executeOnPooledThread(Callable {
            runCatching { GitRevisionProvider.compare(project, file, reference) }
        }).get(30, TimeUnit.SECONDS).getOrThrow()

    private fun git(directory: Path, vararg arguments: String) {
        val command = listOf("git", "-c", "user.name=MarkSight Test", "-c", "user.email=test@example.invalid",
            "-c", "commit.gpgSign=false", "-c", "core.hooksPath=.git/disabled-hooks") + arguments
        val process = ProcessBuilder(command).directory(directory.toFile()).redirectErrorStream(true).start()
        assertTrue("Git timed out: $command", process.waitFor(15, TimeUnit.SECONDS))
        assertEquals(process.inputStream.bufferedReader().use { it.readText() }, 0, process.exitValue())
    }
}
