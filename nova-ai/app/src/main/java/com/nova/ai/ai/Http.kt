package com.nova.ai.ai

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

internal val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()

internal suspend fun OkHttpClient.postJson(url: String, headers: Map<String, String>, body: JsonElement, json: Json): JsonObject =
    withContext(Dispatchers.IO) {
        val req = Request.Builder().url(url).apply { headers.forEach { (k, v) -> header(k, v) } }
            .post(json.encodeToString(JsonElement.serializer(), body).toRequestBody(JSON_MEDIA)).build()
        newCall(req).execute().use { resp ->
            val text = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                val msg = runCatching {
                    val o = json.parseToJsonElement(text).jsonObject
                    (o["error"] as? JsonObject)?.get("message")?.jsonPrimitive?.content ?: text.take(300)
                }.getOrDefault(text.take(300))
                throw AiException("HTTP ${resp.code}: $msg", retryable = resp.code == 429 || resp.code >= 500, status = resp.code)
            }
            json.parseToJsonElement(text).jsonObject
        }
    }
