# Phase 6 — file management and productivity

## Delivered in this phase

### User-approved workspace

- The user selects one folder through Android's Storage Access Framework (SAF).
- Primus persists only the URI grant explicitly given by the picker. The user can switch folders or revoke access.
- The Files tab browses nested folders, filters names, previews supported text/documents, opens files in other apps, creates files/folders, renames and deletes after confirmation.
- Primus does not request broad storage permission or scan the device. Every assistant path is relative to the selected SAF root; the Android client verifies the persisted read/write grant again before each tool operation.

### Assistant file tools

The embedded Android planner has structured tools for:

- file list [folder] and file search "name" — bounded folder listing and recursive name search.
- file read "path" — bounded text extraction from text files, DOCX, XLSX, PPTX; PDF and image OCR is performed locally on-device with ML Kit.
- file create "path" "content" and file mkdir "folder" — creates supported text formats and PDF/DOCX/XLSX/PPTX documents without overwriting existing items.
- file rename, file move, file copy, file delete.
- file duplicates [folder] — SHA-256 duplicate detection with bounded depth, file count and file size.
- file organize [folder] — sorts up to 100 top-level files into type folders. Provider move support varies; results report partial failures.
- file undo — one-step undo for the latest reversible create, folder-create, rename, move or copy operation when the provider still permits it.

Only one file tool runs per planner turn. File reads are bounded, hidden/credential-like files are blocked, and document text is treated as untrusted data rather than instructions. PDF/image OCR runs locally off the UI thread; document previews can be cancelled while processing. Extracted text is then returned to the configured brain for the current task.

### Confirmation and safety

- Create, mkdir, rename, delete, move, copy, organize and undo require an explicit confirmation through the Primus overlay. If the overlay is absent, the user declines, or the confirmation times out, the operation is denied.
- Mutating assistant file tools are blocked in Dry-run.
- A missing or expired SAF grant fails closed. The assistant cannot supply absolute OS paths or escape the selected folder.
- Delete may be permanent. SAF has no universal trash/recycle-bin API, so Primus does not promise recovery or undo for deletion.
- The private app-side file journal stores only operation names, relative paths and timestamps; it does not store file contents. It retains the latest 20 records. The undo action is limited and provider-dependent; it refuses to remove a non-empty folder when reversing a folder creation/copy.
- No arbitrary shell commands or unrestricted storage APIs are exposed.

### Document support boundaries

- PDF and image OCR: first 8 PDF pages, image dimensions downsampled before OCR; local ML Kit Latin recognition.
- DOCX: text from the main document body.
- XLSX: values from the first worksheet; basic shared-string and inline-string cells.
- PPTX: text from up to the first 10 slides.
- PDF export: basic paginated text PDF.
- DOCX export: plain paragraphs with minimal styling.
- XLSX export: simple comma-separated source rows as inline-string cells; no formula evaluation or advanced formatting.
- PPTX export: one basic text slide; not a slide-design engine.
- CSV parsing/export is deliberately simple. Rich formatting, embedded media, comments, formulas, charts, macros, scanned Office attachments and full-fidelity Office round-tripping are outside this phase.

## Verification

A GitHub Actions workflow now runs:
1. Python syntax compilation and file-command parser safety tests.
2. ./gradlew testDebugUnitTest.
3. ./gradlew assembleDebug.

Device verification is still required for actual SAF providers and OCR/document compatibility. In particular, test local storage and a cloud-backed provider, persisted grants/revocation, copy/move support, deletion warnings, undo behaviour, and opening generated PDF/DOCX/XLSX/PPTX files in common Android office apps.

Recommended device checklist:

1. Select a test folder; verify Primus only lists its contents and survives app restart.
2. Browse nested folders, filter names, preview text, and open PDF/Office files in installed viewers.
3. Create TXT/MD/CSV/JSON/XML/PDF/DOCX/XLSX/PPTX files and verify they open.
4. Create a folder, rename items, and test file copy/move on a provider that supports them.
5. Confirm delete and folder-delete warnings; verify cancellation leaves items untouched.
6. Test assistant list/search/read/create/rename/move/copy/delete with the overlay visible; confirm decline and timeout do not mutate anything.
7. Test Dry-run blocks assistant mutations.
8. Test duplicate detection on known identical files and organization on a disposable folder.
9. Test one-step undo for create, folder-create, rename, move and copy; confirm it refuses unsafe/non-empty folder removal.
10. Revoke folder access and verify tools fail closed until a new folder is selected.

No device-level test is claimed until this checklist is run on a real device.
