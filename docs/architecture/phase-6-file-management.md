# Phase 6 — File management and productivity

## Initial implementation: user-approved file workspace

This branch establishes the Android file-access boundary and delivers the first usable file-management slice.

### Implemented

- The user chooses one folder through Android's Storage Access Framework (SAF) folder picker.
- Primus persists only the URI permission explicitly granted by the picker. The user can change the folder or revoke access from the file browser.
- Primus lists items only inside that selected folder and its child folders. It does not request broad storage permissions or scan the device.
- The browser supports folder navigation, name filtering within the current folder, and basic metadata display. Tap a folder to enter it; long-press a folder to rename or delete it.
- Text-like files up to 512 KiB can be previewed as UTF-8. Other files can be handed to an installed Android app through a read-only content URI grant.
- The user can create text, Markdown, CSV, JSON and XML files, create folders, and rename items.
- The user can delete files and folders after a separate confirmation that names the target. Folder deletion warns that contained items may also be removed.
- Deletion uses the selected document provider's `DocumentsContract.deleteDocument` operation. SAF does not expose a universal trash/recycle-bin API, so the provider may permanently delete the item. Primus explicitly warns that recovery is not guaranteed.
- File names are validated; path separators, control characters, empty names and dot-directory names are rejected.
- Newly created files are removed best-effort if writing their contents fails.

### Safety boundary

- All operations require a folder the user selected. No `MANAGE_EXTERNAL_STORAGE`, broad media permission or raw filesystem path access is added.
- Primus cannot act outside the persisted SAF tree grant.
- Rename/create/delete failures are surfaced to the user; provider support varies by local storage, cloud provider and OEM file picker.
- Delete is never issued from a model command without a user-facing confirmation. This initial slice exposes file actions in the app UI; it does not yet let the planner autonomously invoke filesystem operations.
- A generic SAF delete cannot promise undo. The app must not describe this as moving to a Recycle Bin unless a future provider-specific implementation can verify that behaviour.

## Remaining Phase 6 work

1. **Document reading:** PDF text extraction, Office formats (DOCX/XLSX/PPTX), scanned PDF/image OCR, and bounded multi-document retrieval.
2. **Document generation:** reliable PDF, DOCX, XLSX, PPTX, CSV, TXT and Markdown export with preview-before-save.
3. **File operations:** provider-capability-aware copy/move, duplicate detection, batch rename/organisation, and provider-specific trash/recovery where available.
4. **Assistant integration:** a structured, permission-scoped file tool API for the planner, with explicit approval before destructive or bulk operations. Never pass arbitrary file paths to the model.
5. **Activity and recovery:** auditable file-operation history, best-effort undo for reversible changes, and clear reporting when a provider cannot support an operation.
6. **Verification:** provider tests using local storage and cloud-backed providers, permission persistence/revocation tests, and device testing across Android versions.

## Deferred verification

No Gradle build, test run, APK generation or device test is claimed for this implementation. Run when a test environment is available:

```bash
./gradlew testDebugUnitTest
./gradlew assembleDebug
```

Device checklist:

1. Select a test folder and verify Primus only lists its contents.
2. Navigate nested folders, search names, then use Up to return through multiple levels.
3. Preview UTF-8 text files and open PDF/Office files in an installed viewer.
4. Create a folder and text file; verify contents and MIME types in the system file manager.
5. Rename a file and folder.
6. Delete a test file and an empty test folder after confirmation; verify cancellation leaves both intact.
7. Verify folder deletion warning, provider-specific behaviour, and error handling on a provider that denies deletion.
8. Revoke folder access and confirm subsequent file operations require a new folder selection.
9. Reboot the device and confirm the persisted SAF grant still works where the provider supports persisted grants.
10. Confirm no broad storage permission is requested and Primus cannot browse outside the granted tree.
