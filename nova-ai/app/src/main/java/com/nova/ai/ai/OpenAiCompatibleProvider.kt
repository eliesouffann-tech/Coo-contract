package com.nova.ai.ai

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.OkHttpClient

/**
 * Chat Completions-compatible adapter. Used for OpenAI, xAI Grok (same wire format at api.x.ai),
 * and any user-configured compatible endpoint (self-hosted model, or the user's own secure backend proxy).
 */
class OpenAiCompatibleProvider(
    private val http: OkHttpClient,
    private val json: Json,
    private val apiKey: String?,
    private val model: String,
    private val baseUrl: String,
    override val id: String,
    override val displayName: String,
) : AIProvider {

    fun buildBody(request: AiRequest): JsonObject = buildJsonObject {
        put("model", model)
        put("max_completion_tokens", request.maxTokens)
        put("messages", buildJsonArray {
            add(buildJsonObject { put("role", "system"); put("content", request.system) })
            request.messages.forEach { m ->
                when (m.role) {
                    AiRole.USER -> add(buildJsonObject { put("role", "user"); put("content", m.text.orEmpty()) })
                    AiRole.ASSISTANT -> add(buildJsonObject {
                        put("role", "assistant")
                        if (m.text != null) put("content", m.text) else put("content", JsonNull)
                        if (m.toolCalls.isNotEmpty()) put("tool_calls", buildJsonArray {
                            m.toolCalls.forEach { c ->
                                add(buildJsonObject {
                                    put("id", c.id); put("type", "function")
                                    put("function", buildJsonObject { put("name", c.name); put("arguments", c.arguments.toString()) })
                                })
                            }
                        })
                    })
                    AiRole.TOOL -> add(buildJsonObject { put("role", "tool"); put("tool_call_id", m.toolCallId.orEmpty()); put("content", m.text.orEmpty()) })
                }
            }
        })
        if (request.tools.isNotEmpty()) {
            put("tools", buildJsonArray {
                request.tools.forEach { t ->
                    add(buildJsonObject {
                        put("type", "function")
                        put("function", buildJsonObject { put("name", t.name); put("description", t.description); put("parameters", t.parameters) })
                    })
                }
            })
            put("tool_choice", "auto")
        }
    }

    fun parse(o: JsonObject): AiResponse {
        val choice = o["choices"]?.jsonArray?.firstOrNull()?.jsonObject ?: throw AiException("Empty response")
        val msg = choice["message"]?.jsonObject ?: JsonObject(emptyMap())
        val calls = (msg["tool_calls"] as? JsonArray)?.map { el ->
            val c = el.jsonObject
            val fn = c["function"]!!.jsonObject
            val argsText = fn["arguments"]?.jsonPrimitive?.contentOrNull ?: "{}"
            val args = runCatching { json.parseToJsonElement(argsText).jsonObject }.getOrDefault(JsonObject(emptyMap()))
            AiToolCall(c["id"]?.jsonPrimitive?.contentOrNull ?: "call_${fn["name"]}", fn["name"]!!.jsonPrimitive.content, args)
        } ?: emptyList()
        val stop = when (choice["finish_reason"]?.jsonPrimitive?.contentOrNull) {
            "stop" -> AiStop.END
            "tool_calls", "function_call" -> AiStop.TOOL_USE
            "length" -> AiStop.MAX_TOKENS
            "content_filter" -> AiStop.REFUSAL
            else -> if (calls.isNotEmpty()) AiStop.TOOL_USE else AiStop.OTHER
        }
        return AiResponse((msg["content"] as? kotlinx.serialization.json.JsonPrimitive)?.contentOrNull, calls, stop)
    }

    override suspend fun complete(request: AiRequest): AiResponse {
        val headers = buildMap { if (!apiKey.isNullOrBlank()) put("Authorization", "Bearer $apiKey") }
        return parse(http.postJson("${baseUrl.trimEnd('/')}/chat/completions", headers, buildBody(request), json))
    }
}
