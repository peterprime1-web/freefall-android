package run.freefall.android.foundation.domain

/**
 * Persistence boundaries. Implementations can be backed by Room without
 * allowing Android database types to leak into the domain layer.
 */
interface ConversationRepository {
    suspend fun getById(id: String): Conversation?
    suspend fun list(includeArchived: Boolean = false): List<Conversation>
    suspend fun save(conversation: Conversation)
    suspend fun delete(id: String)
}

interface MessageRepository {
    suspend fun listForConversation(conversationId: String): List<AssistantMessage>
    suspend fun append(message: AssistantMessage)
    suspend fun deleteForConversation(conversationId: String)
}

interface TaskRepository {
    suspend fun getById(id: String): AssistantTask?
    suspend fun listActive(): List<AssistantTask>
    suspend fun save(task: AssistantTask)
}

/**
 * Provider boundary. Implementations own HTTP/API details and must obtain
 * credentials through the secure credential abstraction, never from UI state.
 */
interface AssistantProvider {
    suspend fun generate(request: AssistantRequest): AssistantResponse
}
