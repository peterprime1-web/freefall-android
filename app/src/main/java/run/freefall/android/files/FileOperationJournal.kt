package run.freefall.android.files

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.text.DateFormat
import java.util.Date
import java.util.UUID

/** Small app-private audit trail. It stores relative names and verbs, never file contents. */
object FileOperationJournal {
    private const val PREFS = "primus_file_operation_journal"
    private const val KEY = "entries"

    private fun entries(context: Context): JSONArray =
        runCatching { JSONArray(context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, "[]")) }
            .getOrDefault(JSONArray())

    fun record(
        context: Context,
        treeUri: String,
        operation: String,
        path: String,
        destination: String = "",
        undoOperation: String = "",
        undoPath: String = "",
        undoDestination: String = "",
    ) {
        val list = entries(context)
        val item = JSONObject()
            .put("id", UUID.randomUUID().toString())
            .put("tree", treeUri)
            .put("operation", operation.take(24))
            .put("path", path.take(512))
            .put("destination", destination.take(512))
            .put("time", System.currentTimeMillis())
            .put("undone", false)
        if (undoOperation.isNotBlank()) {
            item.put("undo_operation", undoOperation)
                .put("undo_path", undoPath.take(512))
                .put("undo_destination", undoDestination.take(512))
        }
        val updated = JSONArray()
        for (i in (maxOf(0, list.length() - 19)) until list.length()) updated.put(list.getJSONObject(i))
        updated.put(item)
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY, updated.toString()).apply()
    }

    fun latestUndo(context: Context, treeUri: String): JSONObject? {
        val list = entries(context)
        for (i in list.length() - 1 downTo 0) {
            val item = list.optJSONObject(i) ?: continue
            if (item.optString("tree") != treeUri) continue
            if (item.optBoolean("undone")) continue
            // A newer irreversible operation forms a boundary: never skip over it
            // and accidentally undo an older, unrelated change.
            if (!item.has("undo_operation") || item.optString("undo_operation").isBlank()) return null
            return item
        }
        return null
    }

    fun markUndone(context: Context, id: String) {
        val list = entries(context)
        for (i in list.length() - 1 downTo 0) {
            val item = list.optJSONObject(i) ?: continue
            if (item.optString("id") == id) {
                item.put("undone", true)
                break
            }
        }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY, list.toString()).apply()
    }

    fun history(context: Context, treeUri: String, limit: Int = 8): List<String> {
        val list = entries(context)
        val out = ArrayList<String>()
        for (i in list.length() - 1 downTo 0) {
            val item = list.optJSONObject(i) ?: continue
            if (item.optString("tree") != treeUri) continue
            val stamp = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT)
                .format(Date(item.optLong("time")))
            val verb = item.optString("operation")
            val path = item.optString("path")
            out += stamp + " · " + verb + " · " + path +
                if (item.optBoolean("undone")) " (undone)" else ""
            if (out.size >= limit) break
        }
        return out
    }
}
