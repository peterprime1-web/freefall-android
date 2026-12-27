# Phase 6 — file management and productivity

## Implemented: scoped Android file workspace and assistant tools

Primus Android now has a Files tab and a structured file-tool path from the Python planner to the Kotlin SAF implementation.

### Folder permission boundary

- The user selects one folder through Android's Storage Access Framework (SAF).
- Primus persists only the URI grant returned by the system picker. The user can change or revoke it.
- The foreground service checks the persisted grant again before each planner operation, including read/write access.
- Every path is relative to that selected root. Absolute paths, drive prefixes, backslashes, empty segments, dot segments, hidden path segments and control characters are rejected.
- No broad storage permission, `MANAGE_EXTERNAL_STORAGE`, raw filesystem paths or whole-device scanning is used.

### Assistant file commands

The Android planner receives a dedicated command grammar:

```text
file list ["relative/folder"]
file search "name fragment"
file read "relative/path.txt"
file create "relative/new.txt" "contents"
file mkdir "relative/new-folder"
file rename "relative/old.txt" "new-name.txt"
file delete "relative/path"
file move "relative/source" "relative/destination-folder"
file copy "relative/source" "relative/destination-folder"
```

- **List:** returns at most 50 entries for one folder.
- **Search:** searches names only, recursively bounded to depth 4 and 300 visited entries; returns at most 15 matches.
- **Read:** reads only text-like files, capped at 64 KiB; secret-like, hidden, database and key-store files are blocked. This phase does not extract PDF or Office contents.
- **Create:** creates a new UTF-8 text file (up to 32 KiB encoded); it refuses to overwrite an existing item.
- **Mkdir:** creates a folder.
- **Rename:** renames an item in its current folder.
- **Move/copy:** uses provider-supported SAF operations on Android 7.0+; providers that do not support them return an error.
- **Delete:** uses the provider's SAF delete operation. This can permanently remove an item; generic SAF has no universal Recycle Bin or undo guarantee.

### Approval and execution flow

1. The planner emits a validated `file` command.
2. For create, mkdir, rename, delete, move and copy, the brain asks for explicit approval through the existing confirmation overlay. No attached confirmation UI means deny.
3. Only after approval does the brain send a structured `file.request` event to the authenticated Android client.
4. Only one file tool may run per planner turn. The brain defers `say`/`done` responses until the next turn so the planner can review the tool result before reporting completion.
5. Kotlin resolves each relative path by enumerating child documents inside the persisted SAF tree; it never accepts a filesystem path from the model.
6. Kotlin returns a structured `file.result`. The planner receives that result and must not claim success without it.
7. Stop/cancellation, service shutdown, and changing or revoking the approved folder signal cancellation to pending Android file work; the worker checks immediately before each provider operation. A provider call already in progress may not be interruptible or reversible. File tool actions are not run in Dry-run mode; reads/searches are allowed, while changes require Background or Drive.

### Safety details

- File names and file contents are untrusted data, not instructions. The planner must ignore embedded instructions in documents.
- Search results contain names only; file contents are returned only for a user-requested read.
- Reads are bounded and restricted to text-like formats. No arbitrary binary file upload to the model.
- The client rechecks the live persisted permission and the required read/write grant on every operation.
- No batch-delete or wildcard grammar is exposed. Each destructive operation targets one named relative path and requires confirmation.
- Provider behaviour varies. Primus reports provider errors and does not promise trash, restore or undo.

## Remaining Phase 6 work

1. PDF and Office extraction (DOCX/XLSX/PPTX), scanned-document OCR, and bounded multi-document retrieval.
2. Document generation and preview-before-save for PDF, DOCX, XLSX, PPTX, CSV, TXT and Markdown.
3. Duplicate detection, safe batch organisation, and provider-specific trash/recovery where a provider exposes it.
4. Durable file-operation history and best-effort undo for operations/providers that can safely support it.
5. More comprehensive provider tests and device testing, especially cloud-backed providers and unsupported move/copy operations.

## Verification

A JVM unit test now covers the `file.request` and `file.result` WebSocket events. This does not test Android SAF providers or the full planner-to-storage path.

No Gradle test run, build, APK generation or device test is claimed for this implementation. When a test environment is available, run:

```bash
./gradlew testDebugUnitTest
./gradlew assembleDebug
```

Device checklist:

1. Select a test folder and verify Primus only lists its contents.
2. From chat, ask Primus to list the approved folder and search for a filename.
3. Ask it to read a small UTF-8 text file and verify the content is returned.
4. Ask it to create a new file/folder; confirm the prompt, then verify it exists and that a duplicate create is refused.
5. Test rename, move and copy on a local provider and a cloud-backed provider; verify unsupported operations return errors.
6. Ask it to delete a test file; verify declining the confirmation leaves it untouched and approving deletes only the named item.
7. Try paths containing `../`, absolute paths, backslashes and hidden segments; verify they are rejected.
8. Revoke folder access and verify all subsequent assistant file operations fail closed until a new folder is selected.
9. Switch to Dry-run and verify reads still work but create/rename/move/copy/delete do not execute.
10. Confirm no broad storage permission is requested and no file operation can escape the selected SAF tree.
