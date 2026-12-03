# MarkSight

MarkSight adds a rendered Markdown diff to IntelliJ IDEA. The base is Git HEAD or a selected revision. The current version comes from the editor, including unsaved edits.

## Install

1. Download the plugin ZIP from the [latest GitHub release](https://github.com/TuZaaaaa/MarkSight/releases/latest) or [build it locally](#build-and-test).
2. In IntelliJ IDEA 2026.1.x, enable the bundled Git plugin and use a JetBrains Runtime with JCEF support.
3. Open **Settings → Plugins → ⚙ → Install Plugin from Disk** and choose the `MarkSight-*.zip` file. For a local build, find it in `build/distributions/`.
4. Restart IDEA if prompted.

## Compare

In the **Project** tool window, select one or more Markdown files, then right-click the selection and choose **Compare Markdown Visually**. To specify the baseline, choose **Compare Markdown with Git Revision…** and enter a revision such as `HEAD~1` or a commit hash.

- **Review a batch.** The **Files** sidebar groups changes by file and shows each file’s path. Click a file or a change to open its diff. **Previous**, **Next**, and their shortcuts continue across files.
- **Read changes.** Prose highlights changed words and characters, code highlights changed tokens, and tables align rows and highlight changed cells. **Changes** shows the type, line number, and nearby heading.
- **Navigate.** Click an entry to jump to the corresponding content, or use **Previous** and **Next**. Use `⌘↑` / `⌘↓` on macOS or `Alt+↑` / `Alt+↓`. Close with `Esc` or `⌘W` on macOS.
- **Adjust the view.** Side-by-side comparison scrolls together by default. Turn off **Sync scroll** for independent columns, or select **Unified** for one column. Toggle **Word wrap** for long text or use **Hide unchanged** to keep changed blocks and neighboring context. Drag either divider or focus it and use the arrow keys.
- **Set defaults.** Open **Settings → Tools → MarkSight** to choose initial comparison options.

A file without a version at the chosen revision shows an error. Other files in the same batch remain available.

## Build and test

Run the Gradle wrapper with JDK 21 or later and Git on your path. Use `gradlew.bat` on Windows.

```sh
./gradlew test buildPlugin
```

Gradle downloads the target IntelliJ IDEA SDK on the first build. To use an existing IDEA 2026.1 installation on macOS, pass the path to the app bundle:

```sh
./gradlew -PlocalIde="$HOME/Applications/IntelliJ IDEA.app" test buildPlugin
```

`./gradlew runIde` opens an isolated IDE for testing. See [Architecture](ARCHITECTURE.md) for the supported APIs and preview limits.
