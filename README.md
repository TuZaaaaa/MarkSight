# MarkSight

MarkSight adds a rendered, side-by-side Markdown diff to IntelliJ IDEA. The left column shows Git HEAD or a selected revision. The right column shows the current editor document, including unsaved edits.

## Install

1. Download the plugin ZIP from the [latest GitHub release](https://github.com/TuZaaaaa/MarkSight/releases/latest) or [build it locally](#build-and-test).
2. In IntelliJ IDEA 2026.1.x, enable the bundled Git plugin and use a JetBrains Runtime with JCEF support.
3. Open **Settings → Plugins → ⚙ → Install Plugin from Disk** and choose the `MarkSight-*.zip` file. For a local build, find it in `build/distributions/`.
4. Restart IDEA if prompted.

## Compare

In the **Project** tool window, right-click a Markdown file under a configured Git root and choose **Compare Markdown Visually**. To specify the baseline, choose **Compare Markdown with Git Revision…** and enter a revision such as `HEAD~1` or a commit hash.

Red marks removed content or the old side of an edit. Green marks added content or the updated side. Matched text highlights changed words and characters, and code blocks highlight changed lines. Click an entry in **Changes** to jump to a changed block or list item. The columns scroll together. **Hide unchanged** shows just the edits. A file without a version at the chosen revision produces an error.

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
