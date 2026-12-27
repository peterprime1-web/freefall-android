package run.freefall.android.files

import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import java.io.ByteArrayOutputStream
import java.security.MessageDigest

/** SAF-only file operations. Every URI comes from a folder explicitly selected by the user. */
object AndroidFileManager {
    data class Entry(
        val name: String,
        val uri: Uri,
        val mimeType: String,
        val size: Long?,
        val modifiedAt: Long?,
        val isDirectory: Boolean,
    )

    fun listChildren(resolver: ContentResolver, treeUri: Uri, directoryUri: Uri): List<Entry> {
        val documentId = DocumentsContract.getDocumentId(directoryUri)
        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, documentId)
        val projection = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
            DocumentsContract.Document.COLUMN_SIZE,
            DocumentsContract.Document.COLUMN_LAST_MODIFIED,
        )
        val entries = ArrayList<Entry>()
        resolver.query(childrenUri, projection, null, null, null)?.use { cursor ->
            val idCol = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
            val nameCol = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
            val mimeCol = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_MIME_TYPE)
            val sizeCol = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_SIZE)
            val modifiedCol = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_LAST_MODIFIED)
            while (cursor.moveToNext()) {
                if (entries.size >= 1000) break
                val id = cursor.getString(idCol) ?: continue
                val mime = cursor.getString(mimeCol) ?: "application/octet-stream"
                entries += Entry(
                    cursor.getString(nameCol) ?: "(unnamed)",
                    DocumentsContract.buildDocumentUriUsingTree(treeUri, id),
                    mime,
                    if (sizeCol >= 0 && !cursor.isNull(sizeCol)) cursor.getLong(sizeCol) else null,
                    if (modifiedCol >= 0 && !cursor.isNull(modifiedCol)) cursor.getLong(modifiedCol) else null,
                    mime == DocumentsContract.Document.MIME_TYPE_DIR,
                )
            }
        }
        return entries.sortedWith(compareByDescending<Entry> { it.isDirectory }.thenBy { it.name.lowercase() })
    }

    fun readText(resolver: ContentResolver, uri: Uri, maxBytes: Int = 512 * 1024): String {
        val bytes = resolver.openInputStream(uri)?.use { input ->
            val output = ByteArrayOutputStream()
            val buffer = ByteArray(8192)
            var total = 0
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                total += count
                require(total <= maxBytes) { "This file is larger than " + (maxBytes / 1024) + " KB preview limit." }
                output.write(buffer, 0, count)
            }
            output.toByteArray()
        } ?: error("The selected file could not be opened.")
        return bytes.toString(Charsets.UTF_8)
    }

    fun createTextFile(
        context: Context,
        resolver: ContentResolver,
        directoryUri: Uri,
        name: String,
        content: String,
        mimeType: String,
        shouldCancel: () -> Boolean = { false },
    ): Uri {
        val uri = DocumentsContract.createDocument(resolver, directoryUri, mimeType, validateName(name))
            ?: error("The storage provider could not create the file.")
        try {
            require(!shouldCancel()) { "File creation cancelled before writing." }
            AndroidDocumentProcessor.write(context, uri, name, content)
        } catch (error: Throwable) {
            runCatching { DocumentsContract.deleteDocument(resolver, uri) }
            throw error
        }
        return uri
    }

    fun createFolder(resolver: ContentResolver, directoryUri: Uri, name: String): Uri =
        DocumentsContract.createDocument(
            resolver, directoryUri, DocumentsContract.Document.MIME_TYPE_DIR, validateName(name),
        ) ?: error("The storage provider could not create the folder.")

    fun rename(resolver: ContentResolver, uri: Uri, newName: String): Uri =
        DocumentsContract.renameDocument(resolver, uri, validateName(newName))
            ?: error("The storage provider could not rename this item.")

    fun delete(resolver: ContentResolver, uri: Uri): Boolean = DocumentsContract.deleteDocument(resolver, uri)

    fun openIntent(uri: Uri, mimeType: String): Intent =
        Intent(Intent.ACTION_VIEW).setDataAndType(uri, mimeType).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)

    fun isPreviewableText(entry: Entry): Boolean {
        val lower = entry.name.lowercase()
        return !entry.isDirectory && (
            entry.mimeType.startsWith("text/") ||
                lower.endsWith(".txt") || lower.endsWith(".md") || lower.endsWith(".csv") ||
                lower.endsWith(".json") || lower.endsWith(".xml") || lower.endsWith(".log") ||
                lower.endsWith(".kt") || lower.endsWith(".java") || lower.endsWith(".py") ||
                lower.endsWith(".js") || lower.endsWith(".html") || lower.endsWith(".css")
            )
    }


    /**
     * Executes a planner file tool strictly within the persisted SAF tree.
     * Paths are slash-separated names relative to the approved root, never OS paths.
     */
    fun executeTool(
        context: Context,
        resolver: ContentResolver,
        treeUri: Uri,
        operation: String,
        path: String = "",
        query: String = "",
        content: String = "",
        destination: String = "",
        shouldCancel: () -> Boolean = { false },
    ): String {
        fun checkNotCancelled() {
            require(!shouldCancel()) { "File operation cancelled before it could run." }
        }
        val root = DocumentsContract.buildDocumentUriUsingTree(
            treeUri, DocumentsContract.getTreeDocumentId(treeUri),
        )
        fun segments(value: String, allowRoot: Boolean = false): List<String> {
            if (allowRoot && value.isEmpty()) return emptyList()
            require(value.isNotBlank() && value.length <= 512) { "A relative file path is required." }
            require(!value.startsWith("/") && !value.contains(92.toChar()) && ':' !in value) {
                "Only relative paths inside the approved folder are allowed."
            }
            val parts = value.split("/")
            require(parts.all { it.isNotBlank() && it != "." && it != ".." && it.length <= 180 && !it.startsWith(".") && it.none { ch -> ch.isISOControl() } }) {
                "The path contains an invalid segment."
            }
            return parts
        }
        fun findEntry(parent: Uri, name: String): Entry =
            listChildren(resolver, treeUri, parent).firstOrNull { it.name == name }
                ?: error("Item not found: $name")
        fun directory(value: String): Uri {
            var current = root
            for (part in segments(value, allowRoot = true)) {
                val entry = findEntry(current, part)
                require(entry.isDirectory) { "$part is not a folder." }
                current = entry.uri
            }
            return current
        }
        fun item(value: String): Pair<Uri, Uri> {
            val parts = segments(value)
            val parent = directory(parts.dropLast(1).joinToString("/"))
            return findEntry(parent, parts.last()).uri to parent
        }
        fun safeReadable(entry: Entry) {
            val lower = entry.name.lowercase()
            val sensitiveNameParts = listOf("credential", "secret", "token", "private_key", "id_rsa", "authorized_keys")
            require(!lower.startsWith(".") && sensitiveNameParts.none { lower.contains(it) }) {
                "Hidden or credential-like files are not readable by the assistant."
            }
            require(!lower.endsWith(".key") && !lower.endsWith(".pem") && !lower.endsWith(".p12") &&
                !lower.endsWith(".pfx") && !lower.endsWith(".keystore") && !lower.endsWith(".jks") &&
                !lower.endsWith(".db") && !lower.endsWith(".sqlite") && !lower.endsWith(".sqlite3")) {
                "This file type is blocked from assistant reading."
            }
            require(isPreviewableText(entry) || AndroidDocumentProcessor.canRead(entry.name, entry.mimeType)) {
                "This file format is not supported for assistant reading."
            }
        }
        fun fileCategory(name: String): String {
            val ext = name.substringAfterLast('.', "").lowercase()
            return when (ext) {
                "pdf", "doc", "docx", "odt", "rtf", "txt", "md" -> "Documents"
                "xls", "xlsx", "csv" -> "Spreadsheets"
                "ppt", "pptx" -> "Presentations"
                "jpg", "jpeg", "png", "gif", "webp", "bmp", "svg" -> "Images"
                "mp3", "wav", "m4a", "ogg", "flac" -> "Audio"
                "mp4", "mkv", "mov", "webm", "avi" -> "Video"
                "zip", "7z", "rar", "gz", "tar" -> "Archives"
                "kt", "java", "py", "js", "ts", "html", "css", "json", "xml", "c", "cpp", "rs" -> "Code"
                else -> "Other"
            }
        }
        fun digest(uri: Uri, limit: Long): String? {
            val md = MessageDigest.getInstance("SHA-256")
            var total = 0L
            resolver.openInputStream(uri)?.use { input ->
                val buffer = ByteArray(8192)
                while (true) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    total += n
                    if (total > limit) return null
                    md.update(buffer, 0, n)
                }
            } ?: return null
            return md.digest().joinToString("") { "%02x".format(it) }
        }
        fun mimeFor(name: String): String {
            val ext = name.substringAfterLast('.', "").lowercase()
            require(ext in setOf("", "txt", "md", "csv", "json", "xml", "html", "htm", "css", "js", "kt", "java", "py", "pdf", "docx", "xlsx", "pptx")) {
                "Primus can create text, Markdown, CSV, JSON, XML, PDF, DOCX, XLSX and PPTX files only."
            }
            return when (ext) {
            "md" -> "text/markdown"
            "csv" -> "text/csv"
            "json" -> "application/json"
            "xml" -> "application/xml"
            "html", "htm" -> "text/html"
            "css" -> "text/css"
            "js" -> "text/javascript"
            "docx" -> "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
            "xlsx" -> "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
            "pptx" -> "application/vnd.openxmlformats-officedocument.presentationml.presentation"
            "pdf" -> "application/pdf"
            "png" -> "image/png"
            "jpg", "jpeg" -> "image/jpeg"
            else -> "text/plain"
            }
        }
        return when (operation) {
            "undo" -> {
                checkNotCancelled()
                val record = FileOperationJournal.latestUndo(context, treeUri.toString())
                    ?: error("There is no recent reversible file operation to undo in this approved folder.")
                val undoOp = record.getString("undo_operation")
                val undoPath = record.getString("undo_path")
                val undoDestination = record.optString("undo_destination", "")
                val (uri, parent) = item(undoPath)
                val undoEntry = findEntry(parent, undoPath.substringAfterLast("/"))
                checkNotCancelled()
                when (undoOp) {
                    "delete" -> {
                        if (undoEntry.isDirectory) {
                            require(listChildren(resolver, treeUri, uri).isEmpty()) {
                                "This folder now contains items, so Primus will not delete it as part of undo."
                            }
                        }
                        require(delete(resolver, uri)) { "The provider refused to undo this operation." }
                    }
                    "rename" -> {
                        val newName = validateName(undoDestination)
                        require(rename(resolver, uri, newName) != null) { "The provider refused to restore the previous name." }
                    }
                    "move" -> {
                        val target = directory(undoDestination)
                        requireNotNull(DocumentsContract.moveDocument(resolver, uri, parent, target)) {
                            "The provider refused to move the item back."
                        }
                    }
                    else -> error("This operation cannot be undone.")
                }
                FileOperationJournal.markUndone(context, record.getString("id"))
                "Undid the most recent reversible file operation: " + record.optString("operation") + " " + record.optString("path")
            }
            "duplicates" -> {
                checkNotCancelled()
                val rootDir = directory(path)
                val groups = LinkedHashMap<String, MutableList<String>>()
                var visited = 0
                var skippedLarge = 0
                fun walk(dir: Uri, prefix: String, depth: Int) {
                    if (depth > 4 || visited >= 250) return
                    for (entry in listChildren(resolver, treeUri, dir).filterNot { it.name.startsWith(".") }) {
                        checkNotCancelled()
                        visited++
                        val relative = if (prefix.isEmpty()) entry.name else "$prefix/${entry.name}"
                        if (!entry.isDirectory && (entry.size ?: 0L) in 1..(8L * 1024 * 1024)) {
                            val hash = digest(entry.uri, 8L * 1024 * 1024)
                            if (hash != null) groups.getOrPut(hash) { ArrayList() }.add(relative)
                            else skippedLarge++
                        } else if (!entry.isDirectory && (entry.size ?: 0L) > 8L * 1024 * 1024) skippedLarge++
                        if (entry.isDirectory && depth < 4) walk(entry.uri, relative, depth + 1)
                        if (visited >= 250) break
                    }
                }
                walk(rootDir, path, 0)
                val duplicates = groups.values.filter { it.size > 1 }.take(30)
                if (duplicates.isEmpty()) "No duplicate files found in the scanned area (up to 250 files, depth 4)."
                else duplicates.joinToString("\n\n") { group -> "Matching content:\n" + group.joinToString("\n") }
                    .take(9_000) + if (visited >= 250 || skippedLarge > 0) "\n\n[Scan bounded: visited=$visited, skipped large files=$skippedLarge.]" else ""
            }
            "organize" -> {
                checkNotCancelled()
                val dir = directory(path)
                val files = listChildren(resolver, treeUri, dir).filterNot { it.isDirectory || it.name.startsWith(".") }
                require(files.size <= 100) { "Organisation is limited to 100 top-level files at a time." }
                var moved = 0
                var skipped = 0
                val reasons = ArrayList<String>()
                for (entry in files) {
                    checkNotCancelled()
                    val category = fileCategory(entry.name)
                    val folder = listChildren(resolver, treeUri, dir).firstOrNull { it.isDirectory && it.name == category }?.uri
                        ?: runCatching { createFolder(resolver, dir, category) }.getOrNull()
                    if (folder == null) { skipped++; continue }
                    val result = runCatching { DocumentsContract.moveDocument(resolver, entry.uri, dir, folder) }.getOrNull()
                    if (result != null) moved++ else { skipped++; if (reasons.size < 4) reasons.add(entry.name) }
                }
                FileOperationJournal.record(context, treeUri.toString(), "organize", path)
                "Organised $moved of ${files.size} files into type folders; skipped $skipped. No file contents were changed." +
                    if (reasons.isNotEmpty()) "\nProvider did not move: " + reasons.joinToString(", ") else ""
            }
            "list" -> {
                checkNotCancelled()
                val dir = directory(path)
                val children = listChildren(resolver, treeUri, dir).filterNot { it.name.startsWith(".") }
                val lines = children.take(50).map { entry ->
                    (if (entry.isDirectory) "Folder: " else "File: ") + entry.name +
                        (if (entry.size != null && !entry.isDirectory) " (" + entry.size.toString() + " bytes)" else "")
                }
                (lines.joinToString("\n") + if (children.size > 50) "\n[More items omitted; narrow the folder or search by name.]" else "")
                    .ifBlank { "This folder is empty." }.take(10_000)
            }
            "search" -> {
                checkNotCancelled()
                require(query.isNotBlank() && query.length <= 120) { "Enter a short file-name search." }
                val matches = ArrayList<String>()
                var visited = 0
                fun walk(dir: Uri, prefix: String, depth: Int) {
                    if (depth > 4 || visited >= 300 || matches.size >= 15) return
                    for (entry in listChildren(resolver, treeUri, dir).filterNot { it.name.startsWith(".") }) {
                        visited++
                        val relative = if (prefix.isEmpty()) entry.name else "$prefix/${entry.name}"
                        if (entry.name.contains(query, ignoreCase = true)) {
                            matches += (if (entry.isDirectory) "Folder: " else "File: ") + relative
                        }
                        if (entry.isDirectory && visited < 300) walk(entry.uri, relative, depth + 1)
                        if (visited >= 300 || matches.size >= 15) break
                    }
                }
                walk(root, "", 0)
                (matches.joinToString("\n") +
                    if (visited >= 300 || matches.size >= 15) "\n[Search result limit reached.]" else "")
                    .ifBlank { "No matching file or folder names found." }.take(10_000)
            }
            "read" -> {
                checkNotCancelled()
                val (uri, _) = item(path)
                val entry = findEntry(directory(path.substringBeforeLast("/", "")), path.substringAfterLast("/"))
                require(!entry.isDirectory) { "A folder cannot be read as a file." }
                safeReadable(entry)
                if (isPreviewableText(entry)) readText(resolver, uri, maxBytes = 64 * 1024).take(48 * 1024)
                else AndroidDocumentProcessor.read(resolver, uri, entry.name, entry.mimeType).take(48 * 1024)
            }
            "create" -> {
                checkNotCancelled()
                require(content.toByteArray(Charsets.UTF_8).size <= 32 * 1024) { "File content is limited to 32 KB." }
                val parts = segments(path)
                val parent = directory(parts.dropLast(1).joinToString("/"))
                require(listChildren(resolver, treeUri, parent).none { it.name == parts.last() }) {
                    "An item with that name already exists; Primus will not overwrite it."
                }
                checkNotCancelled()
                createTextFile(context, resolver, parent, parts.last(), content, mimeFor(parts.last()), shouldCancel)
                FileOperationJournal.record(context, treeUri.toString(), "create", path, undoOperation = "delete", undoPath = path)
                "Created $path"
            }
            "mkdir" -> {
                checkNotCancelled()
                val parts = segments(path)
                val parent = directory(parts.dropLast(1).joinToString("/"))
                require(listChildren(resolver, treeUri, parent).none { it.name == parts.last() }) {
                    "An item with that name already exists."
                }
                checkNotCancelled()
                createFolder(resolver, parent, parts.last())
                FileOperationJournal.record(context, treeUri.toString(), "mkdir", path, undoOperation = "delete", undoPath = path)
                "Created folder $path"
            }
            "rename" -> {
                checkNotCancelled()
                val (uri, _) = item(path)
                val newName = validateName(destination)
                require('/' !in destination && !destination.contains(92.toChar())) { "Rename accepts a name, not a path." }
                checkNotCancelled()
                rename(resolver, uri, newName)
                val parentPath = path.substringBeforeLast("/", "")
                val renamedPath = if (parentPath.isEmpty()) newName else "$parentPath/$newName"
                FileOperationJournal.record(context, treeUri.toString(), "rename", path, newName, "rename", renamedPath, path.substringAfterLast("/"))
                "Renamed $path to $newName"
            }
            "delete" -> {
                checkNotCancelled()
                val (uri, _) = item(path)
                checkNotCancelled()
                require(delete(resolver, uri)) { "The storage provider refused to delete $path." }
                FileOperationJournal.record(context, treeUri.toString(), "delete", path)
                "Deleted $path. The provider may have permanently removed it; recovery is not guaranteed."
            }
            "move", "copy" -> {
                checkNotCancelled()
                val (source, sourceParent) = item(path)
                val target = directory(destination)
                val entry = findEntry(sourceParent, path.substringAfterLast("/"))
                require(!entry.isDirectory || (destination != path && !destination.startsWith("$path/"))) {
                    "A folder cannot be moved or copied into itself or one of its descendants."
                }
                require(android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.N) {
                    "Move and copy require Android 7.0 or later."
                }
                checkNotCancelled()
                val result = if (operation == "move") {
                    DocumentsContract.moveDocument(resolver, source, sourceParent, target)
                } else {
                    DocumentsContract.copyDocument(resolver, source, target)
                }
                requireNotNull(result) { "This storage provider does not support $operation for this item." }
                val leaf = path.substringAfterLast("/")
                val newPath = if (destination.isEmpty()) leaf else "$destination/$leaf"
                val oldParent = path.substringBeforeLast("/", "")
                if (operation == "move") {
                    FileOperationJournal.record(context, treeUri.toString(), "move", path, destination, "move", newPath, oldParent)
                } else {
                    FileOperationJournal.record(context, treeUri.toString(), "copy", path, destination, "delete", newPath)
                }
                "${if (operation == "move") "Moved" else "Copied"} $path into $destination"
            }
            else -> error("Unsupported file operation.")
        }
    }

    private fun validateName(name: String): String {
        val value = name.trim()
        require(value.isNotEmpty() && value != "." && value != "..") { "Enter a valid name." }
        require(value.none { it == '/' || it.code == 92 || it.isISOControl() }) {
            "Names cannot contain path separators or control characters."
        }
        return value.take(180)
    }
}
