package com.nova.ai.ai

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.OkHttpClient

/**
 * Anthropic Messages API over raw HTTPS (one OkHttp transport is shared by all vendors in this
 * provider-independent architecture). Assistant content — including thinking blocks — is replayed
 * unchanged on subsequent turns, as the API requires.
 */
class AnthropicProvider(
    private val http: OkHttpClient,
    private val json: Json,
    private val apiKey: String,
    private val model: String = DEFAULT_MODEL,
    private val effort: String = "low",
    private val baseUrl: String = "https://api.anthropic.com",
) : AIProvider {
    override val id = "anthropic"
    override val displayName = "Anthropic Claude"

    fun buildBody(request: AiRequest): JsonObject = buildJsonObject {
        put("model", model)
        put("max_tokens", request.maxTokens)
        put("system", request.system)
        put("output_config", buildJsonObject { put("effort", effort) })
        // Server-side fallback if the primary model declines a request.
        put("fallbacks", "default")
        if (request.tools.isNotEmpty()) {
            put("tools", buildJsonArray {
                request.tools.forEach { t ->
                    add(buildJsonObject { put("name", t.name); put("description", t.description); put("input_schema", t.parameters) })
                }
            })
            put("tool_choice", buildJsonObject { put("type", "auto") })
        }
        put("messages", encodeMessages(request.messages))
    }

    internal fun encodeMessages(messages: List<AiMessage>): JsonArray = buildJsonArray {
        var i = 0
        while (i < messages.size) {
            val m = messages[i]
            when (m.role) {
                AiRole.USER -> add(buildJsonObject { put("role", "user"); put("content", m.text.orEmpty()) })
                AiRole.ASSISTANT -> add(buildJsonObject {
                    put("role", "assistant")
                    val raw = m.rawAssistant as? JsonArray
                    if (raw != null) put("content", raw) else put("content", buildJsonArray {
                        m.text?.takeIf { it.isNotBlank() }?.let { add(buildJsonObject { put("type", "text"); put("text", it) }) }
                        m.toolCalls.forEach { c -> add(buildJsonObject { put("type", "tool_use"); put("id", c.id); put("name", c.name); put("input", c.arguments) }) }
                    })
                })
                AiRole.TOOL -> {
                    // All consecutive tool results go into ONE user message.
                    val results = mutableListOf<AiMessage>()
                    while (i < messages.size && messages[i].role == AiRole.TOOL) { results += messages[i]; i++ }
                    add(buildJsonObject {
                        put("role", "user")
                        put("content", buildJsonArray {
                            results.forEach { r ->
                                add(buildJsonObject {
                                    put("type", "tool_result"); put("tool_use_id", r.toolCallId.orEmpty())
                                    put("content", r.text.orEmpty()); if (r.isError) put("is_error", true)
                                })
                            }
                        })
                    })
                    continue
                }
            }
            i++
        }
    }

    fun parse(o: JsonObject): AiResponse {
        val content = o["content"]?.jsonArray ?: JsonArray(emptyList())
        val texts = mutableListOf<String>()
        val calls = mutableListOf<AiToolCall>()
        content.forEach { el ->
            val b = el.jsonObject
            when (b["type"]?.jsonPrimitive?.content) {
                "text" -> b["text"]?.jsonPrimitive?.contentOrNull?.let(texts::add)
                "tool_use" -> calls += AiToolCall(
                    b["id"]!!.jsonPrimitive.content, b["name"]!!.jsonPrimitive.content,
                    (b["input"] as? JsonObject) ?: JsonObject(emptyMap()),
                )
            }
        }
        val stop = when (o["stop_reason"]?.jsonPrimitive?.contentOrNull) {
            "end_turn", "stop_sequence" -> AiStop.END
            "tool_use" -> AiStop.TOOL_USE
            "max_tokens" -> AiStop.MAX_TOKENS
            "refusal" -> AiStop.REFUSAL
            else -> AiStop.OTHER
        }
        return AiResponse(texts.joinToString("\n").ifBlank { null }, calls, stop, content)
    }

    override suspend fun complete(request: AiRequest): AiResponse {
        val headers = mapOf(
            "x-api-key" to apiKey,
            "anthropic-version" to "2026-10-21",
            "anthropic-beta" to "server-side-fallback-2026-07-01",
        )
        return parse(http.postJson("$baseUrl/v1/messages", headers, buildBody(request), json))
    }

    companion object { const val DEFAULT_MODEL = "claude-opus-5-5" }
}

internal fun JsonObject.str(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull
