package com.nova.ai.email

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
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
import java.time.Instant
import javax.inject.Inject
import javax.inject.Singleton

/** Microsoft Graph v1.0 mail API. */
@Singleton
class OutlookClient @Inject constructor(
    http: OkHttpClient,
    private val json: Json,
    private val auth: MicrosoftAuthManager,
) : EmailClient {
    override val account = EmailAccount.OUTLOOK
    private val rest = RestCall(http, json, account)
    private val base = "https://graph.microsoft.com/v1.0/me"
    private val select = "id,conversationId,subject,from,receivedDateTime,bodyPreview,isRead,importance,hasAttachments,flag"

    override suspend fun isConnected() = auth.isConnected()

    override suspend fun search(query: String?, max: Int): List<EmailSummary> {
        val b = "$base/messages".toHttpUrl().newBuilder().addQueryParameter("\$top", max.coerceIn(1, 50).toString()).addQueryParameter("\$select", select)
        if (query.isNullOrBlank()) b.addQueryParameter("\$orderby", "receivedDateTime desc")
        else b.addQueryParameter("\$search", "\"${query.replace("\"", "")}\"")
        val r = rest.call("GET", b.build().toString(), auth.accessToken(), extra = mapOf("ConsistencyLevel" to "eventual")).second
        return r?.get("value")?.jsonArray?.map { parseSummary(it.jsonObject) }.orEmpty().sortedByDescending { it.dateMs }
    }

    fun parseSummary(o: JsonObject): EmailSummary {
        val from = o["from"]?.jsonObject?.get("emailAddress")?.jsonObject
        val name = from?.get("name")?.jsonPrimitive?.contentOrNull
        val addr = from?.get("address")?.jsonPrimitive?.contentOrNull
        return EmailSummary(
            id = o["id"]!!.jsonPrimitive.content, threadId = o["conversationId"]?.jsonPrimitive?.contentOrNull, account = account,
            from = listOfNotNull(name, addr?.let { "<$it>" }).joinToString(" "),
            subject = o["subject"]?.jsonPrimitive?.contentOrNull.orEmpty(),
            snippet = o["bodyPreview"]?.jsonPrimitive?.contentOrNull.orEmpty(),
            dateMs = o["receivedDateTime"]?.jsonPrimitive?.contentOrNull?.let { runCatching { Instant.parse(it).toEpochMilli() }.getOrNull() } ?: 0,
            unread = o["isRead"]?.jsonPrimitive?.contentOrNull == "false",
            important = o["importance"]?.jsonPrimitive?.contentOrNull == "high" ||
                o["flag"]?.jsonObject?.get("flagStatus")?.jsonPrimitive?.contentOrNull == "flagged",
            hasAttachments = (o["hasAttachments"] as? JsonPrimitive)?.boolean == true,
        )
    }

    override suspend fun get(id: String): EmailDetail {
        val token = auth.accessToken()
        val o = rest.call("GET", "$base/messages/$id?\$select=$select,body,internetMessageId,toRecipients", token,
            extra = mapOf("Prefer" to "outlook.body-content-type=\"text\"")).second!!
        val atts = rest.call("GET", "$base/messages/$id/attachments?\$select=id,name,contentType,size", token).second
            ?.get("value")?.jsonArray?.map {
                val a = it.jsonObject
                EmailAttachment(a["id"]!!.jsonPrimitive.content, a["name"]?.jsonPrimitive?.contentOrNull ?: "attachment",
                    a["contentType"]?.jsonPrimitive?.contentOrNull ?: "application/octet-stream", a["size"]?.jsonPrimitive?.longOrNull ?: 0)
            }.orEmpty()
        val to = (o["toRecipients"] as? JsonArray)?.joinToString(", ") { it.jsonObject["emailAddress"]?.jsonObject?.get("address")?.jsonPrimitive?.contentOrNull.orEmpty() }
        return EmailDetail(parseSummary(o), o["body"]?.jsonObject?.get("content")?.jsonPrimitive?.contentOrNull.orEmpty(), atts,
            o["internetMessageId"]?.jsonPrimitive?.contentOrNull, to)
    }

    private fun message(to: List<String>, subject: String, body: String) = buildJsonObject {
        put("subject", subject)
        put("body", buildJsonObject { put("contentType", "Text"); put("content", body) })
        put("toRecipients", buildJsonArray { to.forEach { a -> add(buildJsonObject { put("emailAddress", buildJsonObject { put("address", a) }) }) } })
    }

    /** sendMail returns 202 without an id, so delivery to Sent Items is verified by a follow-up query. */
    override suspend fun send(to: List<String>, subject: String, body: String): SendOutcome {
        val token = auth.accessToken()
        val (code, _) = rest.call("POST", "$base/sendMail", token, buildJsonObject { put("message", message(to, subject, body)); put("saveToSentItems", true) })
        if (code != 202 && code != 200) return SendOutcome(false, null)
        kotlinx.coroutines.delay(2500)
        val sent = rest.call("GET", "$base/mailFolders/sentitems/messages?\$top=5&\$select=id,subject", token).second
            ?.get("value")?.jsonArray?.firstOrNull { it.jsonObject["subject"]?.jsonPrimitive?.contentOrNull == subject }
        return SendOutcome(sent != null, sent?.jsonObject?.get("id")?.jsonPrimitive?.contentOrNull)
    }

    override suspend fun createDraft(to: List<String>, subject: String, body: String): String =
        rest.call("POST", "$base/messages", auth.accessToken(), message(to, subject, body)).second!!["id"]!!.jsonPrimitive.content

    override suspend fun reply(id: String, body: String): SendOutcome {
        val (code, _) = rest.call("POST", "$base/messages/$id/reply", auth.accessToken(), buildJsonObject { put("comment", body) })
        return SendOutcome(false, if (code == 202) id else null)
    }

    override suspend fun moveToFolder(id: String, folder: String): Boolean {
        val token = auth.accessToken()
        val url = "$base/mailFolders".toHttpUrl().newBuilder().addQueryParameter("\$filter", "displayName eq '${folder.replace("'", "''")}'").build().toString()
        val existing = rest.call("GET", url, token).second?.get("value")?.jsonArray?.firstOrNull()?.jsonObject?.get("id")?.jsonPrimitive?.content
        val folderId = existing ?: rest.call("POST", "$base/mailFolders", token, buildJsonObject { put("displayName", folder) }).second!!["id"]!!.jsonPrimitive.content
        val moved = rest.call("POST", "$base/messages/$id/move", token, buildJsonObject { put("destinationId", folderId) }).second
        return moved?.get("parentFolderId")?.jsonPrimitive?.contentOrNull == folderId
    }

    override suspend fun downloadAttachment(messageId: String, attachment: EmailAttachment): ByteArray {
        val r = rest.call("GET", "$base/messages/$messageId/attachments/${attachment.id}", auth.accessToken()).second!!
        return java.util.Base64.getDecoder().decode(r["contentBytes"]!!.jsonPrimitive.content)
    }
}
