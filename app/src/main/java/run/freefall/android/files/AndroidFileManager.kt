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

    private fun validateName(name: String): String {
        val value = name.trim()
        require(value.isNotEmpty() && value != "." && value != "..") { "Enter a valid name." }
        require(value.none { it == '/' || it.code == 92 || it.isISOControl() }) {
            "Names cannot contain path separators or control characters."
        }
        return value.take(180)
    }
}
