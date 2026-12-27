package run.freefall.android.foundation.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class AssistantModelsTest {
    @Test
    fun conversationAcceptsValidTimestamps() {
        val conversation = Conversation(
            id = "conversation-1",
            title = "New conversation",
            createdAtEpochMs = 100L,
            updatedAtEpochMs = 100L,
        )

        assertEquals("conversation-1", conversation.id)
        assertEquals(false, conversation.archived)
    }

    @Test
    fun conversationRejectsUpdatedTimeBeforeCreation() {
        assertThrows(IllegalArgumentException::class.java) {
            Conversation(
                id = "conversation-1",
                title = "New conversation",
                createdAtEpochMs = 200L,
                updatedAtEpochMs = 100L,
            )
        }
    }

    @Test
    fun messageAllowsEmptyContentForStreamingPlaceholder() {
        val message = AssistantMessage(
            id = "message-1",
            conversationId = "conversation-1",
            role = MessageRole.ASSISTANT,
            content = "",
            createdAtEpochMs = 100L,
            status = MessageStatus.STREAMING,
        )

        assertEquals(MessageStatus.STREAMING, message.status)
    }

    @Test
    fun providerConfigurationDoesNotContainCredentialValue() {
        val configuration = ProviderConfiguration(
            providerId = "gemini",
            modelId = "gemini-2.5-flash",
            credentialAlias = "primus.gemini",
        )

        assertEquals("primus.gemini", configuration.credentialAlias)
    }

    @Test
    fun taskRejectsBlankGoal() {
        assertThrows(IllegalArgumentException::class.java) {
            AssistantTask(
                id = "task-1",
                goal = " ",
                status = TaskStatus.QUEUED,
                createdAtEpochMs = 10L,
                updatedAtEpochMs = 10L,
            )
        }
    }
}
