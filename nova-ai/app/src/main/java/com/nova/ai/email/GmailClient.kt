package com.nova.ai.email

import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import javax.inject.Inject
import javax.inject.Singleton

/** Gmail REST API v1 (official). */
@Singleton
class GmailClient @Inject constructor(
    http: OkHttpClient,
    private val json: Json,
    private val auth: GoogleAuthManager,
) : EmailClient {
    override val account = EmailAccount.GMAIL
    private val rest = RestCall(http, json, account)
    private val base = "https://gmail.googleapis.com/gmail/v1/users/me"

    override suspend fun isConnected() = runCatching { auth.accessToken(interactive = false); true }.getOrDefault(false)

    override suspend fun search(query: String?, max: Int): List<EmailSummary> = coroutineScope {
        val token = auth.accessToken()
        val url = "$base/messages".toHttpUrl().newBuilder().addQueryParameter("maxResults", max.coerceIn(1, 50).toString())
            .apply { if (!query.isNullOrBlank()) addQueryParameter("q", query) }.build().toString()
        val ids = rest.call("GET", url, token).second?.get("messages")?.jsonArray?.map { it.jsonObject["id"]!!.jsonPrimitive.content } ?: emptyList()
        ids.map { id ->
            async {
                val u = "$base/messages/$id".toHttpUrl().newBuilder().addQueryParameter("format", "metadata")
                    .addQueryParameter("metadataHeaders", "From").addQueryParameter("metadataHeaders", "Subject")
                    .addQueryParameter("metadataHeaders", "Date").build().toString()
                parseSummary(rest.call("GET", u, token).second!!)
            }
        }.map { it.await() }
    }

    fun parseSummary(o: JsonObject): EmailSummary {
        val headers = headerMap(o["payload"]?.jsonObject)
        val labels = o["labelIds"]?.jsonArray?.map { it.jsonPrimitive.content }.orEmpty()
        return EmailSummary(
            id = o["id"]!!.jsonPrimitive.content, threadId = o["threadId"]?.jsonPrimitive?.contentOrNull, account = account,
            from = headers["from"].orEmpty(), subject = headers["subject"].orEmpty(),
            snippet = o["snippet"]?.jsonPrimitive?.contentOrNull.orEmpty(),
            dateMs = o["internalDate"]?.jsonPrimitive?.contentOrNull?.toLongOrNull() ?: 0,
            unread = "UNREAD" in labels, important = "IMPORTANT" in labels || "STARRED" in labels,
            hasAttachments = hasAttachment(o["payload"]?.jsonObject),
        )
    }

    private fun headerMap(payload: JsonObject?): Map<String, String> =
        payload?.get("headers")?.jsonArray?.associate {
            it.jsonObject["name"]!!.jsonPrimitive.content.lowercase() to (it.jsonObject["value"]?.jsonPrimitive?.contentOrNull ?: "")
        } ?: emptyMap()

    private fun hasAttachment(p: JsonObject?): Boolean {
        if (p == null) return false
        if (!p["filename"]?.jsonPrimitive?.contentOrNull.isNullOrBlank()) return true
        return (p["parts"] as? JsonArray)?.any { hasAttachment(it.jsonObject) } == true
    }

    private fun collect(p: JsonObject, texts: MutableList<String>, html: MutableList<String>, atts: MutableList<EmailAttachment>) {
        val mime = p["mimeType"]?.jsonPrimitive?.contentOrNull.orEmpty()
        val filename = p["filename"]?.jsonPrimitive?.contentOrNull.orEmpty()
        val body = p["body"]?.jsonObject
        if (filename.isNotBlank()) {
            body?.get("attachmentId")?.jsonPrimitive?.contentOrNull?.let {
                atts += EmailAttachment(it, filename, mime, body["size"]?.jsonPrimitive?.longOrNull ?: 0)
            }
        } else body?.get("data")?.jsonPrimitive?.contentOrNull?.let { d ->
            val s = String(Mime.decodeBase64Url(d), Charsets.UTF_8)
            if (mime == "text/plain") texts += s else if (mime == "text/html") html += s
        }
        (p["parts"] as? JsonArray)?.forEach { collect(it.jsonObject, texts, html, atts) }
    }

    override suspend fun get(id: String): EmailDetail {
        val o = rest.call("GET", "$base/messages/$id?format=full", auth.accessToken()).second!!
        val payload = o["payload"]!!.jsonObject
        val texts = mutableListOf<String>(); val html = mutableListOf<String>(); val atts = mutableListOf<EmailAttachment>()
        collect(payload, texts, html, atts)
        val body = texts.joinToString("\n").ifBlank { html.joinToString("\n").replace(Regex("<[^>]+>"), " ").replace(Regex("\\s+"), " ") }
        val h = headerMap(payload)
        return EmailDetail(parseSummary(o), body, atts, h["message-id"], h["to"])
    }

    override suspend fun send(to: List<String>, subject: String, body: String): SendOutcome {
        val raw = Mime.base64Url(Mime.build(to, subject, body))
        val r = rest.call("POST", "$base/messages/send", auth.accessToken(), buildJsonObject { put("raw", raw) }).second
        val labels = r?.get("labelIds")?.jsonArray?.map { it.jsonPrimitive.content }.orEmpty()
        return SendOutcome("SENT" in labels, r?.get("id")?.jsonPrimitive?.contentOrNull)
    }

    override suspend fun createDraft(to: List<String>, subject: String, body: String): String {
        val raw = Mime.base64Url(Mime.build(to, subject, body))
        val r = rest.call("POST", "$base/drafts", auth.accessToken(), buildJsonObject { put("message", buildJsonObject { put("raw", raw) }) }).second
        return r?.get("id")?.jsonPrimitive?.contentOrNull ?: error("Draft not created")
    }

    override suspend fun reply(id: String, body: String): SendOutcome {
        val orig = get(id)
        val subject = orig.summary.subject.let { if (it.startsWith("Re:", true)) it else "Re: $it" }
        val headers = buildMap { orig.messageIdHeader?.let { put("In-Reply-To", it); put("References", it) } }
        val raw = Mime.base64Url(Mime.build(listOf(orig.summary.from), subject, body, headers))
        val r = rest.call("POST", "$base/messages/send", auth.accessToken(), buildJsonObject {
            put("raw", raw); orig.summary.threadId?.let { put("threadId", it) }
        }).second
        val labels = r?.get("labelIds")?.jsonArray?.map { it.jsonPrimitive.content }.orEmpty()
        return SendOutcome("SENT" in labels, r?.get("id")?.jsonPrimitive?.contentOrNull)
    }

    override suspend fun moveToFolder(id: String, folder: String): Boolean {
        val token = auth.accessToken()
        val labels = rest.call("GET", "$base/labels", token).second?.get("labels")?.jsonArray.orEmpty()
        val labelId = labels.firstOrNull { it.jsonObject["name"]?.jsonPrimitive?.content == folder }?.jsonObject?.get("id")?.jsonPrimitive?.content
            ?: rest.call("POST", "$base/labels", token, buildJsonObject { put("name", folder); put("labelListVisibility", "labelShow"); put("messageListVisibility", "show") })
                .second!!["id"]!!.jsonPrimitive.content
        val r = rest.call("POST", "$base/messages/$id/modify", token, buildJsonObject {
            put("addLabelIds", buildJsonArray { add(kotlinx.serialization.json.JsonPrimitive(labelId)) })
            put("removeLabelIds", buildJsonArray { add(kotlinx.serialization.json.JsonPrimitive("INBOX")) })
        }).second
        return r?.get("labelIds")?.jsonArray?.any { it.jsonPrimitive.content == labelId } == true
    }

    override suspend fun downloadAttachment(messageId: String, attachment: EmailAttachment): ByteArray {
        val r = rest.call("GET", "$base/messages/$messageId/attachments/${attachment.id}", auth.accessToken()).second!!
        return Mime.decodeBase64Url(r["data"]!!.jsonPrimitive.content)
    }
}
