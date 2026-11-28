# Changelog

## parley-files-viewer-tui 2.0.0 (unreleased)

### Added

- **Sorting, both browsers.** `F` reverses the pane's order (Z–A, smallest first, oldest first);
  the next `f` goes to the next column in its usual direction. The table header marks the column
  the pane is sorted by, ▲ (low to high) or ▼ (high to low), and the header line says `reversed`.
  `f sort` is on the key bar (last, so it shows on wide terminals).

### Added (2026-11-28: the build installs the Lanterna plugin)

- `mvn package` in `parley-files-viewer-tui-lanterna` copies the `-plugin` jar to
  `~/.parley/fsh/plugins/parley-files-viewer-tui-lanterna.jar` (the copy step is in parley-parent).
  `-Dparley.fsh.plugins.skipInstall=true` turns the copy off (CI, release builds); `-Dparley.fsh.plugins.dir=DIR` copies somewhere else.

### Added (2026-11-28: safer save for edit)

- **`EditSession.writeBack(boolean force)`** of a remote file: locks it (`tryLock(false)`) for the
  moment of saving, checks it again under the lock and throws `EditSession.RemoteChangedException`
  if it changed (unless `force`, which the browsers pass after you answer yes to "Replace it?"),
  `EditSession.LockedException` if another process holds a lock. Where the file system replaces a
  file in one step (`atomicReplace()`) the copy goes to a hidden file beside it and is renamed over
  it, with the old permissions, so a failure never leaves a half-written file; otherwise it is
  written in place. This is parley-files' `FileSourceReplace` (branch atomic-replace), shared with Scribe.
- **Size limit** on a remote file copied here to edit: 64 MiB, or `-Dparley.files.viewer.edit.maxBytes`.
  A local file is edited in place and has no limit.

### Fixed (2026-11-27: edit keeps what was typed)

- **`edit` no longer loses the edited copy.** When a remote file's edited copy can't be saved (the
  copy back fails, or you answer no to replacing a file that changed on the server), the temporary
  copy is kept and its path is shown. `EditSession.keepCopy()` makes `close()` leave it; the
  terminal browser and the Lanterna browser use it too.
- **A changed file is told by its content.** `EditSession.isRemoteChanged()` compares
  `contentLastModified()` and `contentLength()` (what a symbolic link leads to), not the link's
  own `lastModified()` and `length()`, and notices the file removed, or made, while you edited.
- **A file that doesn't exist** is no longer made empty before the editor starts: saving it, even
  empty, is what makes it. `edit` of a new local file no longer fails with a "no such file" error.

### Changed

- **Built into fsh.** fsh now depends on `parley-files-viewer-tui` and has `browse` (this
  browser), `view`, `edit` and `search` as builtins, so they need no plugin folder and are in
  every native fsh. The fsh glue (`us.bringardner.parley.files.viewer.tui.fsh`: `TerminalBrowser`,
  `ViewerCommands`, `View`, `Edit`, `Search`) moved into fsh, and this module no longer depends on
  fsh or is a plugin jar (no `Parley-Plugin-Api`, no `META-INF/services` for fsh). Build it before
  fsh. The Lanterna module is still an fsh plugin (`browse --with lanterna`), built after fsh.
- **Two modules.** `parley-files-viewer-tui`: the browser on parley-term (Parley's own terminal
  code, no UI library), on its own (`pfv`) and as an fsh plugin. `parley-files-viewer-tui-lanterna`:
  the Lanterna browser, on its own (`pfv-lanterna`) and as another fsh plugin.
- **fsh plugin instead of pfsh.** Put the jar in fsh's plugin folder (`~/.parley/fsh/plugins`):
  fsh's `browse` opens this browser (`browse --with lanterna` the Lanterna one), and `view`, `edit`
  and `search` are added. `scripts/pfsh` and `FshTui` are gone, and so is this module's own
  `browse` (fsh's replaces it).
- `view` in fsh pages on parley-term.
- In fsh, a file system connected in the browser is connected in the shell, at **Connect at** (a new
  field in the connect form): it stays after the browser ends. **`D`** disconnects one of the shell's
  connections (on its own, one of the browser's). Moving a pane off a connection no longer closes it
  in fsh.
- In fsh, the panes show the shell's file tree wherever they go, so its connections are listed:
  going up from a local folder (Left, Backspace), `g`, `x`, Local in the connect list and a copy or
  move destination such as `/mem/x` all reached the local disk without them. (Both browsers.)
- **pfv works as fsh's browse does: one file tree.** On its own the browser has a tree of its own
  (parley-files' `us.bringardner.parley.files.tree`, which fsh's shell uses too): `o` connects a
  file system at a path (**Connect at**), a path means one place in either pane, Go to asks for a
  Path, and going up leaves a connection for the folder it's in. Connections stay until `D` or
  quitting (leaving one no longer asks to close it). (Both browsers.)
- **`D` disconnects the connection under the cursor**, after a confirm (elsewhere it lists them to
  choose from), and the key bar shows `D disconnect` only then. After a disconnect both panes read
  their folders again, so the connection leaves the listing it was in. (Both browsers.)
- **Connections and links are marked**: in the Size column a connection shows its file system
  (`<sftp>`, `<memory>`) and a local symbolic link `<LINK>`, where a folder shows `<DIR>`; the status
  line says what it points at (`mem -> memory`), as fsh's `ls -l` does. (Both browsers.)
- **Copy and paste: Ctrl-C or Ctrl-X, then Ctrl-V.** Ctrl-C copies the marked entries (else the
  one under the cursor) to the browser's clipboard and Ctrl-X cuts them; Ctrl-V copies or moves them
  into the directory you're in, in either pane. Ctrl-C no longer quits (`q` and F10 do). The Lanterna
  browser traps Ctrl-C instead of letting Lanterna end the program (in fsh, the shell). (Both browsers.)
- **Shift and the arrows mark a range** (also Shift with Page Up / Down, Home and End): from where
  you start to the cursor, as in a GUI list, so copy, move and delete act on it. Going back unmarks
  what's passed, and a move without Shift drops the selection; marks made with Space stay.
  (Both browsers.)
- `g` asks for a "Path" in fsh (one tree, whatever the pane is on); on its own it names the pane's
  file system as its header does (Local, not fileproxy). In its box, and in
  every text box, Ctrl-U clears it and Ctrl-W goes back a folder; the box says so.

### Fixed

- Copying over an existing file no longer loses it when the copy fails or is canceled (a source
  that couldn't be read deleted it): the copy is written to a hidden name next to it
  (`.<name>.<hex>.copying`) and replaces it only once complete.

## parley-files-viewer-tui 1.0.0 (unreleased)

First version: parley-files-viewer without a GUI, browsing parley-files file systems in a terminal,
in two styles from one jar.

Full screen (`pfv`):

- Two panes, each on its own file system (local, memory, SFTP, FTP, JDBC, or any registered
  parley-files module)
- View (text or hex), edit with `$VISUAL` / `$EDITOR` (remote files are staged locally and
  written back), copy and move between panes with progress and cancel, rename, new directory,
  delete, search by name and contents
- Connect form built from each file system's connection settings: only the ones that apply
  (the password or the key file, as "Log in with" changes), advanced ones behind More..., a line
  describing the field you're in, files chosen from a drop-down (`~/.ssh` to start) or with
  Browse..., and Start in for the folder to open
- Local in the connect list asks for a folder on the local disk; `x` goes back to where the pane
  last was there; leaving a connection the other pane doesn't use asks first
- Letter keys for every command, plus the Midnight Commander function keys
- One-pane layout: `w` switches, `--single` starts in it; copy and move ask for the destination

Line oriented (`pfsh`): fsh with four builtins added (fsh itself unchanged):

- `view` (full-screen pager, or printed / hex when piped), `edit` (remote files staged and
  copied back), `search` (name and contents), `browse` (the full-screen browser on the shell's
  file tree; `-c` cds to where you quit)
