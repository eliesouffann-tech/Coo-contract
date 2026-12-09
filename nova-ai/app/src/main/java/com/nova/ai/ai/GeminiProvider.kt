package com.nova.ai.ai

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.OkHttpClient

/** Google Gemini generateContent API with function calling. */
class GeminiProvider(
    private val http: OkHttpClient,
    private val json: Json,
    private val apiKey: String,
    private val model: String = "gemini-2.5-flash",
    private val baseUrl: String = "https://generativelanguage.googleapis.com/v1beta",
) : AIProvider {
    override val id = "gemini"
    override val displayName = "Google Gemini"

    fun buildBody(request: AiRequest): JsonObject = buildJsonObject {
        put("systemInstruction", buildJsonObject { put("parts", buildJsonArray { add(buildJsonObject { put("text", request.system) }) }) })
        put("generationConfig", buildJsonObject { put("maxOutputTokens", request.maxTokens) })
        put("contents", buildJsonArray {
            var i = 0
            val ms = request.messages
            while (i < ms.size) {
                val m = ms[i]
                when (m.role) {
                    AiRole.USER -> add(buildJsonObject { put("role", "user"); put("parts", buildJsonArray { add(buildJsonObject { put("text", m.text.orEmpty()) }) }) })
                    AiRole.ASSISTANT -> add(buildJsonObject {
                        put("role", "model")
                        put("parts", buildJsonArray {
                            m.text?.takeIf { it.isNotBlank() }?.let { add(buildJsonObject { put("text", it) }) }
                            m.toolCalls.forEach { c -> add(buildJsonObject { put("functionCall", buildJsonObject { put("name", c.name); put("args", c.arguments) }) }) }
                        })
                    })
                    AiRole.TOOL -> {
                        val parts = buildJsonArray {
                            while (i < ms.size && ms[i].role == AiRole.TOOL) {
                                val r = ms[i]
                                add(buildJsonObject {
                                    put("functionResponse", buildJsonObject {
                                        put("name", r.toolName.orEmpty())
                                        put("response", buildJsonObject { put("result", r.text.orEmpty()) })
                                    })
                                })
                                i++
                            }
                        }
                        add(buildJsonObject { put("role", "user"); put("parts", parts) })
                        continue
                    }
                }
                i++
            }
        })
        if (request.tools.isNotEmpty()) put("tools", buildJsonArray {
            add(buildJsonObject {
                put("functionDeclarations", buildJsonArray {
                    request.tools.forEach { t -> add(buildJsonObject { put("name", t.name); put("description", t.description); put("parameters", t.parameters) }) }
                })
            })
        })
    }

    fun parse(o: JsonObject): AiResponse {
        val cand = o["candidates"]?.jsonArray?.firstOrNull()?.jsonObject ?: throw AiException("Empty Gemini response")
        val parts = cand["content"]?.jsonObject?.get("parts") as? JsonArray ?: JsonArray(emptyList())
        val texts = mutableListOf<String>()
        val calls = mutableListOf<AiToolCall>()
        parts.forEachIndexed { idx, el ->
            val p = el.jsonObject
            p["text"]?.jsonPrimitive?.contentOrNull?.let(texts::add)
            (p["functionCall"] as? JsonObject)?.let { fc ->
                val name = fc["name"]!!.jsonPrimitive.content
                calls += AiToolCall("gemini_${idx}_$name", name, (fc["args"] as? JsonObject) ?: JsonObject(emptyMap()))
            }
        }
        val stop = when {
            calls.isNotEmpty() -> AiStop.TOOL_USE
            cand["finishReason"]?.jsonPrimitive?.contentOrNull == "MAX_TOKENS" -> AiStop.MAX_TOKENS
            cand["finishReason"]?.jsonPrimitive?.contentOrNull in setOf("SAFETY", "PROHIBITED_CONTENT", "BLOCKLIST") -> AiStop.REFUSAL
            else -> AiStop.END
        }
        return AiResponse(texts.joinToString("\n").ifBlank { null }, calls, stop)
    }

    override suspend fun complete(request: AiRequest): AiResponse =
        parse(http.postJson("$baseUrl/models/$model:generateContent", mapOf("x-goog-api-key" to apiKey), buildBody(request), json))
}
