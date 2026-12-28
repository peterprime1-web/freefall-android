package run.freefall.android.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import run.freefall.android.foundation.domain.AssistantMessage
import run.freefall.android.foundation.domain.AssistantTask
import run.freefall.android.foundation.domain.Conversation
import run.freefall.android.foundation.domain.MessageRole
import run.freefall.android.foundation.domain.MessageStatus
import run.freefall.android.foundation.domain.TaskStatus
import run.freefall.android.foundation.domain.TaskLifecycle
import run.freefall.android.foundation.domain.TaskLifecycleEvent
import run.freefall.android.foundation.domain.TaskLifecycleState
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/** Local, private persistence for conversations, explicit memories and task history. */
class PrimusStore(context: Context) : SQLiteOpenHelper(
    context.applicationContext,
    "primus.db",
    null,
    4,
) {
    data class TaskEvent(
        val id: String,
        val taskId: String,
        val status: TaskStatus,
        val summary: String?,
        val createdAtEpochMs: Long,
    )

    data class TaskLifecycleRecord(
        val id: String,
        val taskId: String,
        val fromState: TaskLifecycleState,
        val event: TaskLifecycleEvent,
        val toState: TaskLifecycleState,
        val createdAtEpochMs: Long,
    )

    data class TaskCheckpoint(
        val id: String,
        val taskId: String,
        val sourceKey: String,
        val kind: String,
        val label: String,
        val status: String,
        val detail: String?,
        val createdAtEpochMs: Long,
    )

    data class Skill(
        val id: String,
        val name: String,
        val request: String,
        val target: String,
        val planJson: String,
        val enabled: Boolean,
        val createdAtEpochMs: Long,
    )

    data class Memory(
        val id: String,
        val content: String,
        val createdAtEpochMs: Long,
        val updatedAtEpochMs: Long,
    )

    override fun onConfigure(db: SQLiteDatabase) {
        super.onConfigure(db)
        db.setForeignKeyConstraintsEnabled(true)
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """CREATE TABLE conversations (
                id TEXT PRIMARY KEY NOT NULL,
                title TEXT NOT NULL,
                created_at INTEGER NOT NULL,
                updated_at INTEGER NOT NULL,
                archived INTEGER NOT NULL DEFAULT 0
            )""".trimIndent(),
        )
        db.execSQL(
            """CREATE TABLE messages (
                id TEXT PRIMARY KEY NOT NULL,
                conversation_id TEXT NOT NULL REFERENCES conversations(id) ON DELETE CASCADE,
                role TEXT NOT NULL,
                content TEXT NOT NULL,
                created_at INTEGER NOT NULL,
                status TEXT NOT NULL
            )""".trimIndent(),
        )
        db.execSQL("CREATE INDEX messages_conversation_time ON messages(conversation_id, created_at)")
        db.execSQL(
            """CREATE TABLE tasks (
                id TEXT PRIMARY KEY NOT NULL,
                goal TEXT NOT NULL,
                status TEXT NOT NULL,
                created_at INTEGER NOT NULL,
                updated_at INTEGER NOT NULL,
                result_summary TEXT
            )""".trimIndent(),
        )
        db.execSQL("CREATE INDEX tasks_updated ON tasks(updated_at DESC)")
        db.execSQL(
            """CREATE TABLE task_events (
                id TEXT PRIMARY KEY NOT NULL,
                task_id TEXT NOT NULL REFERENCES tasks(id) ON DELETE CASCADE,
                status TEXT NOT NULL,
                summary TEXT,
                created_at INTEGER NOT NULL
            )""".trimIndent(),
        )
        db.execSQL("CREATE INDEX task_events_task_time ON task_events(task_id, created_at DESC)")
        db.execSQL(
            """CREATE TABLE task_checkpoints (
                id TEXT PRIMARY KEY NOT NULL,
                task_id TEXT NOT NULL REFERENCES tasks(id) ON DELETE CASCADE,
                source_key TEXT NOT NULL,
                kind TEXT NOT NULL,
                label TEXT NOT NULL,
                status TEXT NOT NULL,
                detail TEXT,
                created_at INTEGER NOT NULL,
                UNIQUE(task_id, source_key)
            )""".trimIndent(),
        )
        db.execSQL("CREATE INDEX task_checkpoints_task_time ON task_checkpoints(task_id, created_at ASC)")
        db.execSQL(
            """CREATE TABLE task_lifecycle (
                task_id TEXT PRIMARY KEY NOT NULL REFERENCES tasks(id) ON DELETE CASCADE,
                state TEXT NOT NULL,
                updated_at INTEGER NOT NULL
            )""".trimIndent(),
        )
        db.execSQL(
            """CREATE TABLE task_lifecycle_events (
                id TEXT PRIMARY KEY NOT NULL,
                task_id TEXT NOT NULL REFERENCES tasks(id) ON DELETE CASCADE,
                from_state TEXT NOT NULL,
                event TEXT NOT NULL,
                to_state TEXT NOT NULL,
                created_at INTEGER NOT NULL
            )""".trimIndent(),
        )
        db.execSQL("CREATE INDEX task_lifecycle_events_task_time ON task_lifecycle_events(task_id, created_at ASC)")
        db.execSQL(
            """CREATE TABLE memories (
                id TEXT PRIMARY KEY NOT NULL,
                content TEXT NOT NULL,
                created_at INTEGER NOT NULL,
                updated_at INTEGER NOT NULL
            )""".trimIndent(),
        )
        db.execSQL(
            """CREATE TABLE reusable_skills (
                id TEXT PRIMARY KEY NOT NULL,
                name TEXT NOT NULL,
                request TEXT NOT NULL,
                target TEXT NOT NULL,
                plan_json TEXT NOT NULL,
                enabled INTEGER NOT NULL DEFAULT 0,
                created_at INTEGER NOT NULL,
                UNIQUE(request, target)
            )""".trimIndent(),
        )
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) {
            db.execSQL(
                """CREATE TABLE task_checkpoints (
                    id TEXT PRIMARY KEY NOT NULL,
                    task_id TEXT NOT NULL REFERENCES tasks(id) ON DELETE CASCADE,
                    source_key TEXT NOT NULL,
                    kind TEXT NOT NULL,
                    label TEXT NOT NULL,
                    status TEXT NOT NULL,
                    detail TEXT,
                    created_at INTEGER NOT NULL,
                    UNIQUE(task_id, source_key)
                )""".trimIndent(),
            )
            db.execSQL("CREATE INDEX task_checkpoints_task_time ON task_checkpoints(task_id, created_at ASC)")
        }
        if (oldVersion < 3) {
            db.execSQL(
                """CREATE TABLE reusable_skills (
                    id TEXT PRIMARY KEY NOT NULL,
                    name TEXT NOT NULL,
                    request TEXT NOT NULL,
                    target TEXT NOT NULL,
                    plan_json TEXT NOT NULL,
                    enabled INTEGER NOT NULL DEFAULT 0,
                    created_at INTEGER NOT NULL,
                    UNIQUE(request, target)
                )""".trimIndent(),
            )
        }
        if (oldVersion < 4) {
                    db.execSQL(
                        """CREATE TABLE task_lifecycle (
                            task_id TEXT PRIMARY KEY NOT NULL REFERENCES tasks(id) ON DELETE CASCADE,
                            state TEXT NOT NULL,
                            updated_at INTEGER NOT NULL
                        )""".trimIndent(),
                    )
                    db.execSQL(
                        """CREATE TABLE task_lifecycle_events (
                            id TEXT PRIMARY KEY NOT NULL,
                            task_id TEXT NOT NULL REFERENCES tasks(id) ON DELETE CASCADE,
                            from_state TEXT NOT NULL,
                            event TEXT NOT NULL,
                            to_state TEXT NOT NULL,
                            created_at INTEGER NOT NULL
                        )""".trimIndent(),
                    )
                    db.execSQL("CREATE INDEX task_lifecycle_events_task_time ON task_lifecycle_events(task_id, created_at ASC)")
            
        }
    }

    @Synchronized
    fun ensureConversation(): Conversation {
        listConversations().firstOrNull()?.let { return it }
        val now = System.currentTimeMillis()
        return Conversation(UUID.randomUUID().toString(), "New conversation", now, now).also(::saveConversation)
    }

    @Synchronized
    fun saveConversation(conversation: Conversation) {
        val values = ContentValues().apply {
            put("id", conversation.id)
            put("title", conversation.title)
            put("created_at", conversation.createdAtEpochMs)
            put("updated_at", conversation.updatedAtEpochMs)
            put("archived", if (conversation.archived) 1 else 0)
        }
        val changed = writableDatabase.update("conversations", values, "id=?", arrayOf(conversation.id))
        if (changed == 0) writableDatabase.insertOrThrow("conversations", null, values)
    }

    @Synchronized
    fun listConversations(includeArchived: Boolean = false): List<Conversation> {
        val out = ArrayList<Conversation>()
        readableDatabase.query(
            "conversations", null, if (includeArchived) null else "archived = 0", null, null, null, "updated_at DESC",
        ).use { c ->
            while (c.moveToNext()) out += Conversation(
                c.getString(c.getColumnIndexOrThrow("id")),
                c.getString(c.getColumnIndexOrThrow("title")),
                c.getLong(c.getColumnIndexOrThrow("created_at")),
                c.getLong(c.getColumnIndexOrThrow("updated_at")),
                c.getInt(c.getColumnIndexOrThrow("archived")) != 0,
            )
        }
        return out
    }

    @Synchronized
    fun getConversation(id: String): Conversation? =
        readableDatabase.query("conversations", null, "id=?", arrayOf(id), null, null, null).use { c ->
            if (!c.moveToFirst()) null else Conversation(
                c.getString(c.getColumnIndexOrThrow("id")),
                c.getString(c.getColumnIndexOrThrow("title")),
                c.getLong(c.getColumnIndexOrThrow("created_at")),
                c.getLong(c.getColumnIndexOrThrow("updated_at")),
                c.getInt(c.getColumnIndexOrThrow("archived")) != 0,
            )
        }

    @Synchronized
    fun appendMessage(message: AssistantMessage) {
        writableDatabase.insertWithOnConflict(
            "messages",
            null,
            ContentValues().apply {
                put("id", message.id)
                put("conversation_id", message.conversationId)
                put("role", message.role.name)
                put("content", message.content)
                put("created_at", message.createdAtEpochMs)
                put("status", message.status.name)
            },
            SQLiteDatabase.CONFLICT_REPLACE,
        )
        writableDatabase.execSQL(
            "UPDATE conversations SET updated_at=? WHERE id=?",
            arrayOf(System.currentTimeMillis(), message.conversationId),
        )
    }

    @Synchronized
    fun messagesFor(conversationId: String): List<AssistantMessage> {
        val out = ArrayList<AssistantMessage>()
        readableDatabase.query(
            "messages", null, "conversation_id=?", arrayOf(conversationId), null, null, "created_at ASC",
        ).use { c ->
            while (c.moveToNext()) out += AssistantMessage(
                c.getString(c.getColumnIndexOrThrow("id")),
                c.getString(c.getColumnIndexOrThrow("conversation_id")),
                MessageRole.valueOf(c.getString(c.getColumnIndexOrThrow("role"))),
                c.getString(c.getColumnIndexOrThrow("content")),
                c.getLong(c.getColumnIndexOrThrow("created_at")),
                MessageStatus.valueOf(c.getString(c.getColumnIndexOrThrow("status"))),
            )
        }
        return out
    }

    @Synchronized
    fun deleteConversation(id: String) {
        writableDatabase.delete("conversations", "id=?", arrayOf(id))
    }

    @Synchronized
    fun deleteMessagesForConversation(id: String) {
        writableDatabase.delete("messages", "conversation_id=?", arrayOf(id))
    }

    @Synchronized
    fun saveTask(task: AssistantTask) {
        val values = ContentValues().apply {
            put("id", task.id)
            put("goal", task.goal)
            put("status", task.status.name)
            put("created_at", task.createdAtEpochMs)
            put("updated_at", task.updatedAtEpochMs)
            put("result_summary", task.resultSummary)
        }
        val changed = writableDatabase.update("tasks", values, "id=?", arrayOf(task.id))
        if (changed == 0) writableDatabase.insertOrThrow("tasks", null, values)
        writableDatabase.insertOrThrow(
            "task_events",
            null,
            ContentValues().apply {
                put("id", UUID.randomUUID().toString())
                put("task_id", task.id)
                put("status", task.status.name)
                put("summary", task.resultSummary)
                put("created_at", task.updatedAtEpochMs)
            },
        )
    }

    /**
     * Append a durable, de-duplicated execution checkpoint. sourceKey is generated
     * by the caller from a protocol note or command id; command arguments are
     * deliberately not persisted because they can contain private text.
     */

    /** Ensure every planner task has a durable lifecycle row before transitions arrive. */
    @Synchronized
    fun ensureTaskLifecycle(taskId: String): TaskLifecycleState? {
        if (taskId.isBlank() || getTask(taskId) == null) return null
        taskLifecycleState(taskId)?.let { return it }
        val now = System.currentTimeMillis()
        writableDatabase.insertWithOnConflict(
            "task_lifecycle",
            null,
            ContentValues().apply {
                put("task_id", taskId)
                put("state", TaskLifecycleState.QUEUED.name)
                put("updated_at", now)
            },
            SQLiteDatabase.CONFLICT_IGNORE,
        )
        return taskLifecycleState(taskId)
    }

    @Synchronized
    fun taskLifecycleState(taskId: String): TaskLifecycleState? =
        readableDatabase.query(
            "task_lifecycle", arrayOf("state"), "task_id=?", arrayOf(taskId), null, null, null,
        ).use { c ->
            if (!c.moveToFirst()) null else runCatching {
                TaskLifecycleState.valueOf(c.getString(0))
            }.getOrNull()
        }

    /** Apply one legal lifecycle transition and persist its audit event atomically. */
    @Synchronized
    fun advanceTaskLifecycle(taskId: String, event: TaskLifecycleEvent): TaskLifecycleState? {
        val current = ensureTaskLifecycle(taskId) ?: return null
        val next = TaskLifecycle.transition(current, event) ?: return current
        val now = System.currentTimeMillis()
        val db = writableDatabase
        db.beginTransaction()
        try {
            db.update(
                "task_lifecycle",
                ContentValues().apply {
                    put("state", next.name)
                    put("updated_at", now)
                },
                "task_id=?",
                arrayOf(taskId),
            )
            db.insertOrThrow(
                "task_lifecycle_events",
                null,
                ContentValues().apply {
                    put("id", UUID.randomUUID().toString())
                    put("task_id", taskId)
                    put("from_state", current.name)
                    put("event", event.name)
                    put("to_state", next.name)
                    put("created_at", now)
                },
            )
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        return next
    }

    @Synchronized
    fun recordTaskCheckpoint(
        taskId: String,
        sourceKey: String,
        kind: String,
        label: String,
        status: String,
        detail: String? = null,
    ) {
        if (taskId.isBlank() || sourceKey.isBlank() || label.isBlank()) return
        val taskExists = getTask(taskId) != null
        if (!taskExists) return
        writableDatabase.insertWithOnConflict(
            "task_checkpoints",
            null,
            ContentValues().apply {
                put("id", UUID.randomUUID().toString())
                put("task_id", taskId)
                put("source_key", sourceKey)
                put("kind", kind.take(32))
                put("label", label.take(240))
                put("status", status.take(32))
                put("detail", detail?.take(240))
                put("created_at", System.currentTimeMillis())
            },
            SQLiteDatabase.CONFLICT_IGNORE,
        )
    }

    @Synchronized
    fun taskCheckpoints(taskId: String): List<TaskCheckpoint> {
        val out = ArrayList<TaskCheckpoint>()
        readableDatabase.query(
            "task_checkpoints", null, "task_id=?", arrayOf(taskId), null, null, "created_at ASC", "200",
        ).use { c ->
            while (c.moveToNext()) out += TaskCheckpoint(
                c.getString(c.getColumnIndexOrThrow("id")),
                c.getString(c.getColumnIndexOrThrow("task_id")),
                c.getString(c.getColumnIndexOrThrow("source_key")),
                c.getString(c.getColumnIndexOrThrow("kind")),
                c.getString(c.getColumnIndexOrThrow("label")),
                c.getString(c.getColumnIndexOrThrow("status")),
                c.getString(c.getColumnIndexOrThrow("detail")),
                c.getLong(c.getColumnIndexOrThrow("created_at")),
            )
        }
        return out
    }

    @Synchronized
    fun getTask(id: String): AssistantTask? =
        readableDatabase.query("tasks", null, "id=?", arrayOf(id), null, null, null).use { c ->
            if (!c.moveToFirst()) null else AssistantTask(
                c.getString(c.getColumnIndexOrThrow("id")),
                c.getString(c.getColumnIndexOrThrow("goal")),
                TaskStatus.valueOf(c.getString(c.getColumnIndexOrThrow("status"))),
                c.getLong(c.getColumnIndexOrThrow("created_at")),
                c.getLong(c.getColumnIndexOrThrow("updated_at")),
                c.getString(c.getColumnIndexOrThrow("result_summary")),
            )
        }

    @Synchronized
    fun tasks(): List<AssistantTask> {
        val out = ArrayList<AssistantTask>()
        readableDatabase.query("tasks", null, null, null, null, null, "updated_at DESC", "100").use { c ->
            while (c.moveToNext()) out += AssistantTask(
                c.getString(c.getColumnIndexOrThrow("id")),
                c.getString(c.getColumnIndexOrThrow("goal")),
                TaskStatus.valueOf(c.getString(c.getColumnIndexOrThrow("status"))),
                c.getLong(c.getColumnIndexOrThrow("created_at")),
                c.getLong(c.getColumnIndexOrThrow("updated_at")),
                c.getString(c.getColumnIndexOrThrow("result_summary")),
            )
        }
        return out
    }

    @Synchronized
    fun taskEvents(taskId: String): List<TaskEvent> {
        val out = ArrayList<TaskEvent>()
        readableDatabase.query(
            "task_events", null, "task_id=?", arrayOf(taskId), null, null, "created_at DESC", "50",
        ).use { c ->
            while (c.moveToNext()) out += TaskEvent(
                c.getString(c.getColumnIndexOrThrow("id")),
                c.getString(c.getColumnIndexOrThrow("task_id")),
                TaskStatus.valueOf(c.getString(c.getColumnIndexOrThrow("status"))),
                c.getString(c.getColumnIndexOrThrow("summary")),
                c.getLong(c.getColumnIndexOrThrow("created_at")),
            )
        }
        return out
    }

    @Synchronized
    fun taskLifecycleEvents(taskId: String): List<TaskLifecycleRecord> {
        val out = ArrayList<TaskLifecycleRecord>()
        readableDatabase.query(
            "task_lifecycle_events", null, "task_id=?", arrayOf(taskId), null, null, "created_at ASC", "100",
        ).use { c ->
            while (c.moveToNext()) {
                runCatching {
                    TaskLifecycleRecord(
                        c.getString(c.getColumnIndexOrThrow("id")),
                        c.getString(c.getColumnIndexOrThrow("task_id")),
                        TaskLifecycleState.valueOf(c.getString(c.getColumnIndexOrThrow("from_state"))),
                        TaskLifecycleEvent.valueOf(c.getString(c.getColumnIndexOrThrow("event"))),
                        TaskLifecycleState.valueOf(c.getString(c.getColumnIndexOrThrow("to_state"))),
                        c.getLong(c.getColumnIndexOrThrow("created_at")),
                    )
                }.getOrNull()?.let(out::add)
            }
        }
        return out
    }

    @Synchronized
    fun markInterruptedTasksForReview() {
        val now = System.currentTimeMillis()
        tasks().filter {
            it.status in setOf(TaskStatus.RUNNING, TaskStatus.QUEUED, TaskStatus.WAITING_FOR_APPROVAL)
        }.forEach { task ->
            saveTask(
                task.copy(
                    status = TaskStatus.NEEDS_REVIEW,
                    updatedAtEpochMs = now,
                    resultSummary = task.resultSummary ?: "App restarted before this task reported a final outcome.",
                ),
            )
            advanceTaskLifecycle(task.id, TaskLifecycleEvent.PROCESS_INTERRUPTED)
        }
    }

    /** Save a validated server-produced candidate for user review. Candidates are disabled by default. */
    @Synchronized
    fun saveSkillCandidate(plan: JSONObject): Skill? {
        val request = plan.optString("request").trim()
        val target = plan.optString("target").trim()
        val steps = plan.optJSONArray("steps") ?: return null
        val planKeys = mutableSetOf<String>()
        plan.keys().forEach { planKeys += it }
        if (planKeys != setOf("request", "target", "steps") ||
            request.isBlank() || request.length > 512 || target.isBlank() || target.length > 256 ||
            steps.length() !in 1..40 || plan.toString().length > 12_000) return null
        val allowedRoles = setOf(
            "AXButton", "AXCheckBox", "AXRadioButton", "AXMenuItem", "AXMenuButton",
            "AXPopUpButton", "AXLink", "AXDisclosureTriangle", "AXTab", "AXTextField",
            "AXTextArea", "AXSearchField", "AXComboBox", "AXCell", "AXRow",
            "AXSlider", "AXIncrementor", "AXColorWell",
        )
        for (i in 0 until steps.length()) {
            val step = steps.optJSONObject(i) ?: return null
            val keys = mutableSetOf<String>()
            step.keys().forEach { keys += it }
            val action = step.optString("action")
            if (action == "plan") {
                if (keys != setOf("action")) return null
            } else {
                if (action !in setOf("press", "focus", "type") ||
                    !keys.all { it in setOf("action", "role", "label", "word") } ||
                    !keys.containsAll(setOf("action", "role", "label"))) return null
                val role = step.optString("role")
                val label = step.optString("label")
                if (role !in allowedRoles || label.isBlank() || label.length > 200 ||
                    label.any { it.code < 32 || it.code == 127 }) return null
                if (action == "type") {
                    if (role != "AXSearchField" || !keys.contains("word") ||
                        step.optInt("word", 0) !in 1..request.split(Regex("\\s+")).size) return null
                } else if (keys.contains("word")) return null
            }
            if (step.toString().length > 512) return null
        }
        val existing = readableDatabase.query(
            "reusable_skills", null, "request=? AND target=?", arrayOf(request, target), null, null, null,
        ).use { cur ->
            if (!cur.moveToFirst()) null else skillFrom(cur)
        }
        if (existing != null) return existing
        val currentSkills = skills()
        if (currentSkills.size >= 32) return null
        val usedNames = currentSkills.map { it.name.lowercase() }.toMutableSet()
        val baseName = request.take(64)
        var name = baseName
        if (name.lowercase() in usedNames) name = "$baseName · ${target.substringAfterLast('.').take(12)}"
        var suffix = 2
        while (!usedNames.add(name.lowercase())) {
            name = "$baseName ($suffix)"
            suffix += 1
        }
        val skill = Skill(UUID.randomUUID().toString(), name, request, target, plan.toString(), false, System.currentTimeMillis())
        writableDatabase.insertOrThrow(
            "reusable_skills", null,
            ContentValues().apply {
                put("id", skill.id); put("name", skill.name); put("request", skill.request)
                put("target", skill.target); put("plan_json", skill.planJson); put("enabled", 0)
                put("created_at", skill.createdAtEpochMs)
            },
        )
        return skill
    }

    private fun skillFrom(c: android.database.Cursor): Skill = Skill(
        c.getString(c.getColumnIndexOrThrow("id")),
        c.getString(c.getColumnIndexOrThrow("name")),
        c.getString(c.getColumnIndexOrThrow("request")),
        c.getString(c.getColumnIndexOrThrow("target")),
        c.getString(c.getColumnIndexOrThrow("plan_json")),
        c.getInt(c.getColumnIndexOrThrow("enabled")) != 0,
        c.getLong(c.getColumnIndexOrThrow("created_at")),
    )

    @Synchronized
    fun skills(): List<Skill> {
        val out = ArrayList<Skill>()
        readableDatabase.query("reusable_skills", null, null, null, null, null, "created_at DESC").use { c ->
            while (c.moveToNext()) out += skillFrom(c)
        }
        return out
    }

    @Synchronized
    fun updateSkillName(id: String, name: String) {
        val clean = name.trim().take(80)
        if (clean.isBlank() || skills().any { it.id != id && it.name.equals(clean, ignoreCase = true) }) return
        writableDatabase.update("reusable_skills", ContentValues().apply { put("name", clean) }, "id=?", arrayOf(id))
    }

    @Synchronized
    fun setSkillEnabled(id: String, enabled: Boolean) {
        writableDatabase.update("reusable_skills", ContentValues().apply { put("enabled", if (enabled) 1 else 0) }, "id=?", arrayOf(id))
    }

    @Synchronized
    fun deleteSkill(id: String) {
        writableDatabase.delete("reusable_skills", "id=?", arrayOf(id))
    }

    @Synchronized
    fun enabledSkillPayloads(): List<JSONObject> {
        val names = mutableSetOf<String>()
        return skills().filter { it.enabled }.mapNotNull { skill ->
            if (!names.add(skill.name.trim().lowercase())) return@mapNotNull null
            runCatching {
                JSONObject().put("name", skill.name).put("plan", JSONObject(skill.planJson))
            }.getOrNull()
        }.take(32)
    }

    @Synchronized
    fun addMemory(content: String): Memory {
        val text = content.trim()
        require(text.isNotEmpty()) { "Memory cannot be empty" }
        val now = System.currentTimeMillis()
        val memory = Memory(UUID.randomUUID().toString(), text, now, now)
        writableDatabase.insertOrThrow(
            "memories", null,
            ContentValues().apply {
                put("id", memory.id); put("content", memory.content)
                put("created_at", now); put("updated_at", now)
            },
        )
        return memory
    }

    @Synchronized
    fun memories(): List<Memory> {
        val out = ArrayList<Memory>()
        readableDatabase.query("memories", null, null, null, null, null, "updated_at DESC").use { c ->
            while (c.moveToNext()) out += Memory(
                c.getString(c.getColumnIndexOrThrow("id")),
                c.getString(c.getColumnIndexOrThrow("content")),
                c.getLong(c.getColumnIndexOrThrow("created_at")),
                c.getLong(c.getColumnIndexOrThrow("updated_at")),
            )
        }
        return out
    }

    @Synchronized
    fun updateMemory(id: String, content: String) {
        val text = content.trim()
        if (text.isEmpty()) return
        writableDatabase.update(
            "memories",
            ContentValues().apply { put("content", text); put("updated_at", System.currentTimeMillis()) },
            "id=?",
            arrayOf(id),
        )
    }

    @Synchronized
    fun deleteMemory(id: String) {
        writableDatabase.delete("memories", "id=?", arrayOf(id))
    }
}
