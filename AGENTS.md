# Agent instructions — OpenNote

## Reasoning level
The agent cannot change its own level, so classify every task before starting.
If a task is in the High group and you are running on Medium, say so in one line and ask whether to continue.

**Medium is enough**
- Building, running tests, fixing compile errors, installing on the tablets.
- Applying a change that is already written or precisely specified (e.g. a `CLAUDE-CHANGES-*.md` handoff).
- Small fixes confined to one file with clear expected behaviour (slider steps, a label, one dialog).

**Use High**
- Architecture changes across several files (e.g. shared zoom for continuous pages, viewport/coordinate changes).
- Anything touching sync (`Cloud*`, `DriveClient`, `LocalSync*`, `LocalNetworkSync`) or the note/library file
  format (`NoteCodec`, `NotebookLibraryCodec`) — mistakes can lose user data.
- Geometry with priorities or snapping rules (alignment, shape recognition), merge logic, undo history.

## Working rules
- Code, identifiers, comments and UI strings in English only.
- Do not revert or reformat existing uncommitted work; touch only what the task needs. Keep each file's line endings.
- Do not commit unless asked. Write a short results file for each prompt (files changed, tests, what was not done).
- Run `./gradlew testDebugUnitTest lintDebug` before reporting; add JVM tests for testable logic.
- Device tests use a separate temporary library: never edit the user's notebooks, never upload test data to Drive.
