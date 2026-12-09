package com.nova.ai.ai

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

enum class AiRole { USER, ASSISTANT, TOOL }

data class AiToolCall(val id: String, val name: String, val arguments: JsonObject)

data class AiMessage(
    val role: AiRole,
    val text: String? = null,
    val toolCalls: List<AiToolCall> = emptyList(),
    val toolCallId: String? = null,
    val toolName: String? = null,
    val isError: Boolean = false,
    /** Provider-native assistant content (e.g. Anthropic content blocks incl. thinking) to replay unchanged. */
    val rawAssistant: JsonElement? = null,
)

data class AiToolSpec(val name: String, val description: String, val parameters: JsonObject)

data class AiRequest(
    val system: String,
    val messages: List<AiMessage>,
    val tools: List<AiToolSpec> = emptyList(),
    val maxTokens: Int = 4096,
)

enum class AiStop { END, TOOL_USE, MAX_TOKENS, REFUSAL, OTHER }

data class AiResponse(
    val text: String?,
    val toolCalls: List<AiToolCall>,
    val stop: AiStop,
    val rawAssistant: JsonElement? = null,
)

class AiException(message: String, val retryable: Boolean = false, val status: Int? = null) : Exception(message)

/** Common interface every model vendor implements. Conversation, planning and tool calling go through it. */
interface AIProvider {
    val id: String
    val displayName: String
    suspend fun complete(request: AiRequest): AiResponse
}
