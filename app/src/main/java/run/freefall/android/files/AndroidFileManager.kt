package run.freefall.android.files

import android.content.ContentResolver
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import java.io.ByteArrayOutputStream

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

    fun createTextFile(resolver: ContentResolver, directoryUri: Uri, name: String, content: String, mimeType: String): Uri {
        val uri = DocumentsContract.createDocument(resolver, directoryUri, mimeType, validateName(name))
            ?: error("The storage provider could not create the file.")
        try {
            resolver.openOutputStream(uri, "wt")?.use { it.write(content.toByteArray(Charsets.UTF_8)) }
                ?: error("The new file could not be written.")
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
        resolver: ContentResolver,
        treeUri: Uri,
        operation: String,
        path: String = "",
        query: String = "",
        content: String = "",
        destination: String = "",
    ): String {
        val root = DocumentsContract.buildDocumentUriUsingTree(
            treeUri, DocumentsContract.getTreeDocumentId(treeUri),
        )
        fun segments(value: String, allowRoot: Boolean = false): List<String> {
            if (allowRoot && value.isEmpty()) return emptyList()
            require(value.isNotBlank() && value.length <= 512) { "A relative file path is required." }
            require(!value.startsWith("/") && !value.startsWith("\\\\") && '\\\\' !in value && ':' !in value) {
                "Only relative paths inside the approved folder are allowed."
            }
            val parts = value.split("/")
            require(parts.all { it.isNotBlank() && it != "." && it != ".." && it.length <= 180 && it.none(Char::isISOControl) }) {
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
            require(!lower.startsWith(".") && lower !in setOf("credentials", "credentials.json", "secrets", ".env")) {
                "Hidden or credential-like files are not readable by the assistant."
            }
            require(!lower.endsWith(".key") && !lower.endsWith(".pem") && !lower.endsWith(".p12") &&
                !lower.endsWith(".pfx") && !lower.endsWith(".keystore") && !lower.endsWith(".jks") &&
                !lower.endsWith(".db") && !lower.endsWith(".sqlite") && !lower.endsWith(".sqlite3")) {
                "This file type is blocked from assistant reading."
            }
            require(isPreviewableText(entry)) { "Only text-like files can be read in this phase." }
        }
        fun mimeFor(name: String): String = when (name.substringAfterLast('.', "").lowercase()) {
            "md" -> "text/markdown"
            "csv" -> "text/csv"
            "json" -> "application/json"
            "xml" -> "application/xml"
            "html", "htm" -> "text/html"
            "css" -> "text/css"
            "js" -> "text/javascript"
            else -> "text/plain"
        }
        return when (operation) {
            "list" -> {
                val dir = directory(path)
                val rows = JSONArray()
                listChildren(resolver, treeUri, dir).take(100).forEach { entry ->
                    rows.put(JSONObject()
                        .put("name", entry.name)
                        .put("type", if (entry.isDirectory) "folder" else "file")
                        .put("size_bytes", entry.size ?: JSONObject.NULL))
                }
                JSONObject().put("items", rows).put("truncated", listChildren(resolver, treeUri, dir).size > 100).toString()
            }
            "search" -> {
                require(query.isNotBlank() && query.length <= 120) { "Enter a short file-name search." }
                val matches = JSONArray()
                var visited = 0
                fun walk(dir: Uri, prefix: String, depth: Int) {
                    if (depth > 4 || visited >= 300 || matches.length() >= 80) return
                    for (entry in listChildren(resolver, treeUri, dir)) {
                        visited++
                        val relative = if (prefix.isEmpty()) entry.name else "$prefix/${entry.name}"
                        if (entry.name.contains(query, ignoreCase = true)) {
                            matches.put(JSONObject().put("path", relative).put("type", if (entry.isDirectory) "folder" else "file"))
                        }
                        if (entry.isDirectory && visited < 300) walk(entry.uri, relative, depth + 1)
                        if (visited >= 300 || matches.length() >= 80) break
                    }
                }
                walk(root, "", 0)
                JSONObject().put("matches", matches).put("truncated", visited >= 300 || matches.length() >= 80).toString()
            }
            "read" -> {
                val (uri, _) = item(path)
                val entry = findEntry(directory(path.substringBeforeLast("/", "")), path.substringAfterLast("/"))
                require(!entry.isDirectory) { "A folder cannot be read as a file." }
                safeReadable(entry)
                readText(resolver, uri, maxBytes = 64 * 1024).take(48 * 1024)
            }
            "create" -> {
                require(content.length <= 32 * 1024) { "File content is limited to 32 KB." }
                val parts = segments(path)
                val parent = directory(parts.dropLast(1).joinToString("/"))
                require(listChildren(resolver, treeUri, parent).none { it.name == parts.last() }) {
                    "An item with that name already exists; Primus will not overwrite it."
                }
                createTextFile(resolver, parent, parts.last(), content, mimeFor(parts.last()))
                "Created $path"
            }
            "mkdir" -> {
                val parts = segments(path)
                val parent = directory(parts.dropLast(1).joinToString("/"))
                require(listChildren(resolver, treeUri, parent).none { it.name == parts.last() }) {
                    "An item with that name already exists."
                }
                createFolder(resolver, parent, parts.last())
                "Created folder $path"
            }
            "rename" -> {
                val (uri, _) = item(path)
                val newName = validateName(destination)
                require('/' !in destination && '\\\\' !in destination) { "Rename accepts a name, not a path." }
                rename(resolver, uri, newName)
                "Renamed $path to $newName"
            }
            "delete" -> {
                val (uri, _) = item(path)
                require(delete(resolver, uri)) { "The storage provider refused to delete $path." }
                "Deleted $path. The provider may have permanently removed it; recovery is not guaranteed."
            }
            "move", "copy" -> {
                val (source, sourceParent) = item(path)
                val target = directory(destination)
                require(source != target && !isSameOrDescendant(resolver, treeUri, source, target)) {
                    "A folder cannot be moved or copied into itself or one of its descendants."
                }
                val result = if (operation == "move") {
                    DocumentsContract.moveDocument(resolver, source, sourceParent, target)
                } else {
                    DocumentsContract.copyDocument(resolver, source, target)
                }
                requireNotNull(result) { "This storage provider does not support $operation for this item." }
                "${if (operation == "move") "Moved" else "Copied"} $path into $destination"
            }
            else -> error("Unsupported file operation.")
        }
    }

    private fun isSameOrDescendant(
        resolver: ContentResolver,
        treeUri: Uri,
        source: Uri,
        target: Uri,
    ): Boolean {
        if (source == target) return true
        var current = target
        repeat(16) {
            val parentId = runCatching { DocumentsContract.getDocumentId(current) }.getOrNull() ?: return false
            val parent = runCatching {
                DocumentsContract.buildDocumentUriUsingTree(treeUri, parentId)
            }.getOrNull() ?: return false
            if (parent == source) return true
            val nextId = runCatching { DocumentsContract.getDocumentId(parent) }.getOrNull() ?: return false
            if (nextId == parentId) return false
            current = parent
        }
        return false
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
