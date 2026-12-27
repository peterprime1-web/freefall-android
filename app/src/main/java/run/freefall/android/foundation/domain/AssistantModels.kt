package run.freefall.android.foundation.domain

/**
 * Platform-independent domain models for Primus Android.
 *
 * These types deliberately contain no Android, UI, database, or provider SDK
 * dependencies. Existing Freefall-derived runtime services remain in place
 * while new Primus capabilities are introduced behind these contracts.
 */
data class Conversation(
    val id: String,
    val title: String,
    val createdAtEpochMs: Long,
    val updatedAtEpochMs: Long,
    val archived: Boolean = false,
) {
    init {
        require(id.isNotBlank()) { "Conversation id must not be blank" }
        require(title.isNotBlank()) { "Conversation title must not be blank" }
        require(createdAtEpochMs >= 0L) { "Creation time must be non-negative" }
        require(updatedAtEpochMs >= createdAtEpochMs) {
            "Updated time cannot be earlier than creation time"
        }
    }
}

enum class MessageRole {
    SYSTEM,
    USER,
    ASSISTANT,
    TOOL,
}

enum class MessageStatus {
    STREAMING,
    COMPLETE,
    FAILED,
}

data class AssistantMessage(
    val id: String,
    val conversationId: String,
    val role: MessageRole,
    val content: String,
    val createdAtEpochMs: Long,
    val status: MessageStatus = MessageStatus.COMPLETE,
) {
    init {
        require(id.isNotBlank()) { "Message id must not be blank" }
        require(conversationId.isNotBlank()) { "Conversation id must not be blank" }
        require(createdAtEpochMs >= 0L) { "Creation time must be non-negative" }
    }
}

enum class TaskStatus {
    QUEUED,
    RUNNING,
    WAITING_FOR_APPROVAL,
    SUCCEEDED,
    FAILED,
    CANCELLED,
    /** A process ended before the runtime reported a final outcome; never auto-resume. */
    NEEDS_REVIEW,
}

data class AssistantTask(
    val id: String,
    val goal: String,
    val status: TaskStatus,
    val createdAtEpochMs: Long,
    val updatedAtEpochMs: Long,
    val resultSummary: String? = null,
) {
    init {
        require(id.isNotBlank()) { "Task id must not be blank" }
        require(goal.isNotBlank()) { "Task goal must not be blank" }
        require(createdAtEpochMs >= 0L) { "Creation time must be non-negative" }
        require(updatedAtEpochMs >= createdAtEpochMs) {
            "Updated time cannot be earlier than creation time"
        }
    }
}

/**
 * Contains non-secret provider configuration only. API keys must stay in the
 * platform secure store (currently Android Keystore-backed SecureStore).
 */
data class ProviderConfiguration(
    val providerId: String,
    val modelId: String,
    val baseUrl: String? = null,
    val credentialAlias: String? = null,
) {
    init {
        require(providerId.isNotBlank()) { "Provider id must not be blank" }
        require(modelId.isNotBlank()) { "Model id must not be blank" }
    }
}

data class AssistantRequest(
    val messages: List<AssistantMessage>,
    val configuration: ProviderConfiguration,
)

data class AssistantResponse(
    val text: String,
    val modelId: String,
    val finishReason: String? = null,
)
