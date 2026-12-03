# MarkSight architecture

The target SDK is IntelliJ IDEA 2026.1, branch `261`. MarkSight declares the bundled Git plugin as a dependency and constrains installation to that build branch. Git4Idea's Java-visible classes are tied to the bundled Git plugin and can change between IDE releases.

| Component | Responsibility |
| --- | --- |
| `CompareMarkdownAction` | Registers the two Project menu entries and prepares the selected files in one cancellable background task. Revision lookups are reused per Git root across a batch. |
| `GitRevisionProvider` | Resolves the requested revision to a commit within the selected file's Git root. Uses Git4Idea's tree lookup to detect missing paths and `GitContentRevision` through the VCS `ContentRevision` contract to load historical text. Reads the editor document under a short read action. |
| `MarkdownBlockParser` | Parses CommonMark and GFM tables. Builds structural keys from node types and values. Soft wraps, equivalent emphasis markers, list markers, and reference-link spelling can produce the same key. |
| `VisualDiffEngine` | Uses IntelliJ's bounded sequence diff on block keys. Aligns changed blocks by type, compares direct list items, and pairs changed table rows using shared cells. |
| `MarkdownRenderer` | Renders CommonMark with change styles and navigation targets. Renders paired GFM table rows with gaps for insertions and removals, and uses IntelliJ syntax highlighters for recognized code fences. |
| `MarkdownDiffViewer` | Owns one JCEF browser in a modeless IDE dialog. The HTML uses a shared grid for synchronized scrolling and switches to independent scroll panes or a unified column on demand. A batch shares the controls and mounts one file’s diff at a time. IntelliJ's disposer releases the browser when the dialog closes. |
| `DiffSettings` | Stores the initial view, wrapping, scrolling, and context preferences in IDEA settings. |

## SDK choices

- `DiffManager` opens or embeds a diff request. `DiffRequest` carries the data and title, `FrameDiffTool` creates a viewer for an accepted request, and `FileContent` wraps a VFS-backed file for diff tools. A separate dialog fits the rendered comparison because it already receives a complete, immutable result and owns its browser lifetime. The source diff continues to use IDEA's existing viewer. [IntelliJ Diff API source](https://github.com/JetBrains/intellij-community/tree/master/platform/diff-api/src/com/intellij/diff)
- IDEA's Markdown plugin has a preview-specific JCEF panel and a generator that accepts a project and virtual file, invokes code-fence extensions, and uses preview caching. The bundled Markdown parser is separate, but its preview pipeline carries IDE-specific dependencies. CommonMark provides the AST, tables, raw HTML escaping, and renderer hooks from a single library family. [IntelliJ Markdown plugin source](https://github.com/JetBrains/intellij-community/tree/master/plugins/markdown)
- `JBCefApp.isSupported()` and `JBCefBrowser` are documented platform entry points. `ContentRevision` is a VCS interface. `GitRevisionNumber`, `GitIndexUtil`, and `GitContentRevision` are Git4Idea implementation classes available in the target SDK and localized to the Git provider. [JCEF SDK documentation](https://plugins.jetbrains.com/docs/intellij/embedded-browser-jcef.html) · [IntelliJ Git plugin source](https://github.com/JetBrains/intellij-community/tree/master/plugins/git4idea) · [Gradle plugin documentation](https://plugins.jetbrains.com/docs/intellij/tools-intellij-platform-gradle-plugin.html)

## Comparison and preview limits

- Historical lookup uses the selected file's current repository-relative path. A rename may require selecting a revision that contains that path.
- Comparisons are snapshots. Matched text and code use word and token ranges, respectively. Top-level lists compare individual items. Table rows pair by order and matching cells within each changed hunk. Large hunks or ambiguous matches may appear as separate deletions and additions. Structural edits and oversized literals may use whole-block highlighting. Each version is capped at 1,000,000 characters.
- Known fence languages use the installed IDEA lexer and active editor scheme. Unknown languages and fences over 16,000 characters render as plain code.
- Raw HTML is escaped. Relative raster images use the working tree for both columns, with repository-bound path resolution and size limits. HTTPS images may load remotely without a referrer. HTTP and HTTPS links open in the default browser. Other link destinations remain visible as Markdown link text.
