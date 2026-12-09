package com.nova.ai.email

data class EmailSummary(
    val id: String,
    val threadId: String?,
    val account: EmailAccount,
    val from: String,
    val subject: String,
    val snippet: String,
    val dateMs: Long,
    val unread: Boolean,
    val important: Boolean,
    val hasAttachments: Boolean,
)

data class EmailAttachment(val id: String, val name: String, val mimeType: String, val size: Long)

data class EmailDetail(val summary: EmailSummary, val body: String, val attachments: List<EmailAttachment>, val messageIdHeader: String?, val toHeader: String?)

enum class EmailAccount { GMAIL, OUTLOOK }

data class SendOutcome(val verified: Boolean, val messageId: String?)

class EmailAuthRequired(val account: EmailAccount, message: String) : Exception(message)

interface EmailClient {
    val account: EmailAccount
    suspend fun isConnected(): Boolean
    suspend fun search(query: String?, max: Int): List<EmailSummary>
    suspend fun get(id: String): EmailDetail
    suspend fun send(to: List<String>, subject: String, body: String): SendOutcome
    suspend fun createDraft(to: List<String>, subject: String, body: String): String
    suspend fun reply(id: String, body: String): SendOutcome
    suspend fun moveToFolder(id: String, folder: String): Boolean
    suspend fun downloadAttachment(messageId: String, attachment: EmailAttachment): ByteArray
}

object EmailImportance {
    private val keywords = listOf("דחוף", "חשוב", "חשבונית", "תשלום", "חוזה", "פגישה", "מועד", "אישור", "urgent", "important", "invoice", "payment", "contract", "deadline", "action required")
    fun score(e: EmailSummary, importantContacts: Set<String>): Int {
        var s = 0
        if (e.important) s += 3
        if (e.unread) s += 1
        val t = (e.subject + " " + e.snippet).lowercase()
        s += keywords.count { t.contains(it) }.coerceAtMost(3)
        if (importantContacts.any { it.isNotBlank() && e.from.contains(it, ignoreCase = true) }) s += 3
        if (Regex("(?i)(no-?reply|newsletter|unsubscribe|מבצע|הנחה)").containsMatchIn(e.from + " " + e.snippet)) s -= 2
        return s
    }
}

internal object Mime {
    fun encodeHeader(v: String): String =
        if (v.all { it.code < 128 }) v else "=?UTF-8?B?" + java.util.Base64.getEncoder().encodeToString(v.toByteArray(Charsets.UTF_8)) + "?="

    fun build(to: List<String>, subject: String, body: String, extraHeaders: Map<String, String> = emptyMap()): String = buildString {
        append("To: ").append(to.joinToString(", ")).append("\r\n")
        append("Subject: ").append(encodeHeader(subject)).append("\r\n")
        extraHeaders.forEach { (k, v) -> append(k).append(": ").append(v).append("\r\n") }
        append("MIME-Version: 1.0\r\n")
        append("Content-Type: text/plain; charset=UTF-8\r\n")
        append("Content-Transfer-Encoding: base64\r\n\r\n")
        append(java.util.Base64.getMimeEncoder().encodeToString(body.toByteArray(Charsets.UTF_8)))
    }

    fun base64Url(s: String): String = java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(s.toByteArray(Charsets.UTF_8))
    fun decodeBase64Url(s: String): ByteArray = java.util.Base64.getUrlDecoder().decode(s.replace("=", "").trim())
}
