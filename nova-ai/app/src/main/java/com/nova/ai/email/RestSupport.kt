package com.nova.ai.email

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

internal class RestCall(private val http: OkHttpClient, private val json: Json, private val account: EmailAccount) {
    private val media = "application/json; charset=utf-8".toMediaType()

    suspend fun call(method: String, url: String, token: String, body: JsonElement? = null, extra: Map<String, String> = emptyMap()): Pair<Int, JsonObject?> =
        withContext(Dispatchers.IO) {
            val rb = body?.let { json.encodeToString(JsonElement.serializer(), it).toRequestBody(media) }
            val req = Request.Builder().url(url).header("Authorization", "Bearer $token").apply { extra.forEach { (k, v) -> header(k, v) } }
                .method(method, rb ?: if (method == "POST") ByteArray(0).toRequestBody(media) else null).build()
            http.newCall(req).execute().use { r ->
                if (r.code == 401) throw EmailAuthRequired(account, "Unauthorized")
                val text = r.body?.string().orEmpty()
                if (!r.isSuccessful) throw IllegalStateException("${account.name} HTTP ${r.code}: ${text.take(200)}")
                r.code to (if (text.isBlank()) null else json.parseToJsonElement(text).jsonObject)
            }
        }
}
