package com.nova.ai.ai

import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.*
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

class ProvidersTest {
    private val json = Json { ignoreUnknownKeys = true; explicitNulls = false }
    private val http = OkHttpClient()
    private lateinit var server: MockWebServer
    private val tool = AiToolSpec("search_contacts", "Search", buildJsonObject { put("type", "object") })
    private val call = AiToolCall("toolu_1", "search_contacts", buildJsonObject { put("query", "אייל") })
    private val convo = listOf(
        AiMessage(AiRole.USER, "תתקשרי לאייל"),
        AiMessage(AiRole.ASSISTANT, toolCalls = listOf(call, call.copy(id = "toolu_2"))),
        AiMessage(AiRole.TOOL, "result1", toolCallId = "toolu_1"),
        AiMessage(AiRole.TOOL, "result2", toolCallId = "toolu_2", isError = true),
    )

    @Before fun up() { server = MockWebServer(); server.start() }
    @After fun down() { server.shutdown() }

    @Test fun anthropicBodyGroupsToolResultsAndSendsHeaders() = runTest {
        server.enqueue(MockResponse().setBody("""{"content":[{"type":"text","text":"שלום"},{"type":"tool_use","id":"toolu_9","name":"search_contacts","input":{"query":"x"}}],"stop_reason":"tool_use"}"""))
        val p = AnthropicProvider(http, json, "sk-test", baseUrl = server.url("/").toString().trimEnd('/'))
        val r = p.complete(AiRequest("sys", convo, listOf(tool)))
        assertEquals(AiStop.TOOL_USE, r.stop); assertEquals("שלום", r.text); assertEquals("toolu_9", r.toolCalls.single().id)
        assertNotNull(r.rawAssistant) // replayed unchanged next turn
        val req = server.takeRequest()
        assertEquals("/v1/messages", req.path)
        assertEquals("sk-test", req.getHeader("x-api-key"))
        assertEquals("2026-10-21", req.getHeader("anthropic-version"))
        val body = json.parseToJsonElement(req.body.readUtf8()).jsonObject
        assertEquals("claude-opus-5-5", body["model"]!!.jsonPrimitive.content)
        val msgs = body["messages"]!!.jsonArray
        assertEquals(3, msgs.size) // user, assistant, ONE user message with both tool_results
        val results = msgs[2].jsonObject["content"]!!.jsonArray
        assertEquals(2, results.size)
        assertEquals(true, results[1].jsonObject["is_error"]!!.jsonPrimitive.boolean)
        assertEquals("auto", body["tool_choice"]!!.jsonObject["type"]!!.jsonPrimitive.content)
    }

    @Test fun anthropicRefusalAndHttpErrors() = runTest {
        val p = AnthropicProvider(http, json, "k", baseUrl = server.url("/").toString().trimEnd('/'))
        assertEquals(AiStop.REFUSAL, p.parse(buildJsonObject { put("content", JsonArray(emptyList())); put("stop_reason", "refusal") }).stop)
        server.enqueue(MockResponse().setResponseCode(429).setBody("""{"error":{"message":"rate limited"}}"""))
        val e = runCatching { p.complete(AiRequest("s", listOf(AiMessage(AiRole.USER, "hi")))) }.exceptionOrNull() as AiException
        assertTrue(e.retryable); assertTrue(e.message!!.contains("rate limited"))
    }

    @Test fun anthropicReplaysRawAssistantContent() {
        val raw = buildJsonArray { add(buildJsonObject { put("type", "thinking"); put("thinking", "..."); put("signature", "sig") }) }
        val p = AnthropicProvider(http, json, "k")
        val enc = p.buildBody(AiRequest("s", listOf(AiMessage(AiRole.USER, "a"), AiMessage(AiRole.ASSISTANT, rawAssistant = raw))))
        assertEquals(raw, enc["messages"]!!.jsonArray[1].jsonObject["content"])
    }

    @Test fun openAiCompatible() = runTest {
        server.enqueue(MockResponse().setBody("""{"choices":[{"finish_reason":"tool_calls","message":{"content":null,"tool_calls":[{"id":"c1","type":"function","function":{"name":"search_contacts","arguments":"{\"query\":\"אמא\"}"}}]}}]}"""))
        val p = OpenAiCompatibleProvider(http, json, "key", "gpt-5-mini", server.url("/v1").toString(), "openai", "OpenAI")
        val r = p.complete(AiRequest("sys", convo, listOf(tool)))
        assertEquals(AiStop.TOOL_USE, r.stop)
        assertEquals("אמא", r.toolCalls.single().arguments["query"]!!.jsonPrimitive.content)
        val req = server.takeRequest()
        assertEquals("/v1/chat/completions", req.path)
        assertEquals("Bearer key", req.getHeader("Authorization"))
        val msgs = json.parseToJsonElement(req.body.readUtf8()).jsonObject["messages"]!!.jsonArray
        assertEquals("system", msgs[0].jsonObject["role"]!!.jsonPrimitive.content)
        assertEquals("tool", msgs[3].jsonObject["role"]!!.jsonPrimitive.content)
    }

    @Test fun openAiCompatibleWithoutKeyForLocalModels() = runTest {
        server.enqueue(MockResponse().setBody("""{"choices":[{"finish_reason":"stop","message":{"content":"OK"}}]}"""))
        val p = OpenAiCompatibleProvider(http, json, null, "llama", server.url("/v1").toString(), "custom", "Local")
        assertEquals("OK", p.complete(AiRequest("s", listOf(AiMessage(AiRole.USER, "ping")))).text)
        assertNull(server.takeRequest().getHeader("Authorization"))
    }

    @Test fun gemini() = runTest {
        server.enqueue(MockResponse().setBody("""{"candidates":[{"content":{"parts":[{"functionCall":{"name":"search_contacts","args":{"query":"x"}}}]},"finishReason":"STOP"}]}"""))
        val p = GeminiProvider(http, json, "gk", baseUrl = server.url("/v1beta").toString().trimEnd('/'))
        val r = p.complete(AiRequest("sys", listOf(AiMessage(AiRole.USER, "hi")), listOf(tool)))
        assertEquals(AiStop.TOOL_USE, r.stop)
        val req = server.takeRequest()
        assertEquals("/v1beta/models/gemini-2.5-flash:generateContent", req.path)
        assertEquals("gk", req.getHeader("x-goog-api-key"))
        assertEquals(AiStop.REFUSAL, p.parse(json.parseToJsonElement("""{"candidates":[{"finishReason":"SAFETY"}]}""").jsonObject).stop)
    }
}
