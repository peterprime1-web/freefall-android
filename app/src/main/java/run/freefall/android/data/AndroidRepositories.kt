package run.freefall.android.data

import run.freefall.android.foundation.domain.AssistantMessage
import run.freefall.android.foundation.domain.AssistantTask
import run.freefall.android.foundation.domain.Conversation
import run.freefall.android.foundation.domain.ConversationRepository
import run.freefall.android.foundation.domain.MessageRepository
import run.freefall.android.foundation.domain.TaskRepository
import run.freefall.android.foundation.domain.TaskStatus

/** Repository adapters keep the Phase 1 domain contracts independent of SQLite. */
class AndroidConversationRepository(private val store: PrimusStore) : ConversationRepository {
    override suspend fun getById(id: String): Conversation? = store.getConversation(id)
    override suspend fun list(includeArchived: Boolean): List<Conversation> = store.listConversations(includeArchived)
    override suspend fun save(conversation: Conversation) = store.saveConversation(conversation)
    override suspend fun delete(id: String) = store.deleteConversation(id)
}

class AndroidMessageRepository(private val store: PrimusStore) : MessageRepository {
    override suspend fun listForConversation(conversationId: String): List<AssistantMessage> =
        store.messagesFor(conversationId)

    override suspend fun append(message: AssistantMessage) = store.appendMessage(message)
    override suspend fun deleteForConversation(conversationId: String) =
        store.deleteMessagesForConversation(conversationId)
}

class AndroidTaskRepository(private val store: PrimusStore) : TaskRepository {
    override suspend fun getById(id: String): AssistantTask? = store.getTask(id)

    override suspend fun listActive(): List<AssistantTask> = store.tasks().filter {
        it.status in setOf(TaskStatus.QUEUED, TaskStatus.RUNNING, TaskStatus.WAITING_FOR_APPROVAL)
    }

    override suspend fun save(task: AssistantTask) = store.saveTask(task)
}
