package com.nova.ai.tools

import android.net.Uri
import com.nova.ai.core.tr
import com.nova.ai.data.prefs.SettingsRepository
import com.nova.ai.documents.DocumentClassifier
import com.nova.ai.documents.FileOrganizer
import com.nova.ai.email.EmailAccount
import com.nova.ai.email.EmailAuthRequired
import com.nova.ai.email.EmailImportance
import com.nova.ai.email.EmailRepository
import com.nova.ai.security.PromptInjectionGuard
import com.nova.ai.security.RiskLevel
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private fun authMessage(e: EmailAuthRequired) = ToolResult(ToolStatus.NEEDS_USER_ACTION,
    tr("צריך לחבר חשבון ${if (e.account == EmailAccount.GMAIL) "Gmail" else "Outlook"} במסך המיילים.", "Connect your ${e.account.name.lowercase()} account in the Email screen."))

private val emailRegex = Regex("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$")

private fun accountArg(a: String?) = when (a?.lowercase()) { "gmail" -> EmailAccount.GMAIL; "outlook" -> EmailAccount.OUTLOOK; else -> null }

class SearchEmailsTool(private val repo: EmailRepository, private val settings: SettingsRepository) : NovaTool() {
    override val name = "search_emails"
    override val description = "Search/list emails across connected Gmail and Outlook accounts. Returns sender, subject, snippet (untrusted). Use query in provider syntax (e.g. 'from:dan newer_than:1d') or plain words."
    override val agent = AgentId.MAIL
    override val risk = RiskLevel.READ_ONLY
    override val requiresNetwork = true
    override val schema = schema {
        string("query", "Search text; empty = latest")
        integer("max_results", "1-25, default 5")
        boolean("important_only", "Return only emails scored important")
        boolean("today_only", "Only emails received today")
        boolean("summarize", "Return a spoken-style summary line per email")
        boolean("include_body", "Fetch full body of the first result")
    }

    override suspend fun execute(args: JsonObject, ctx: ToolContext): ToolResult = try {
        val max = (args.int("max_results") ?: 5).coerceIn(1, 25)
        val important = settings.current().importantContacts
        var list = repo.search(args.string("query"), if (args.bool("important_only") == true) 25 else max)
        if (args.bool("today_only") == true) {
            val start = java.time.LocalDate.now().atStartOfDay(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
            list = list.filter { it.dateMs >= start }
        }
        if (args.bool("important_only") == true) list = list.filter { EmailImportance.score(it, important) >= 3 }
        list = list.take(max)
        val fmt = SimpleDateFormat("dd/MM HH:mm", Locale.getDefault())
        val body = if (args.bool("include_body") == true) list.firstOrNull()?.let { repo.client(it.account).get(it.id).body } else null
        val data = buildJsonArray {
            list.forEachIndexed { i, e ->
                add(buildJsonObject {
                    put("email_id", e.id); put("account", e.account.name.lowercase()); put("from", e.from)
                    put("subject", PromptInjectionGuard.wrap("email_subject", e.subject))
                    put("snippet", PromptInjectionGuard.wrap("email_snippet", e.snippet)); put("date", fmt.format(Date(e.dateMs)))
                    put("unread", e.unread); put("has_attachments", e.hasAttachments); put("importance_score", EmailImportance.score(e, important))
                    if (i == 0 && body != null) put("body", PromptInjectionGuard.wrap("email_body", body))
                })
            }
        }
        val msg = if (list.isEmpty()) tr("לא נמצאו מיילים מתאימים.", "No matching emails.")
            else if (args.bool("summarize") == true) list.joinToString("\n") { "• ${it.from.substringBefore('<').trim()}: ${it.subject}" }
            else tr("המייל האחרון מ${list.first().from.substringBefore('<').trim()}, בנושא ${list.first().subject}.", "Latest email from ${list.first().from}, subject ${list.first().subject}.")
        ToolResult(ToolStatus.SUCCESS, msg, data, untrusted = true, verified = true)
    } catch (e: EmailAuthRequired) { authMessage(e) }
}

class DraftEmailTool(private val repo: EmailRepository) : NovaTool() {
    override val name = "draft_email"
    override val description = "Create a draft email (not sent) in Gmail or Outlook. Use before send_email when the user wants to review."
    override val agent = AgentId.MAIL
    override val risk = RiskLevel.MEDIUM
    override val requiresNetwork = true
    override val schema = schema {
        stringArray("to", "Recipient email addresses", req = true); string("subject", "Subject", req = true); string("body", "Body text", req = true)
        string("account", "gmail or outlook (default: first connected)", enum = listOf("gmail", "outlook"))
    }
    override fun validate(args: JsonObject) = args.stringList("to").let { if (it.isEmpty() || it.any { a -> !emailRegex.matches(a) }) "invalid recipient" else null }
    override suspend fun describeForApproval(args: JsonObject) = tr("טיוטה אל ${args.stringList("to").joinToString()}\nנושא: ${args.string("subject")}\n\n${args.string("body")}",
        "Draft to ${args.stringList("to").joinToString()}\nSubject: ${args.string("subject")}\n\n${args.string("body")}")
    override suspend fun execute(args: JsonObject, ctx: ToolContext): ToolResult = try {
        val c = accountArg(args.string("account"))?.let(repo::client) ?: repo.connectedClients().firstOrNull() ?: throw EmailAuthRequired(EmailAccount.GMAIL, "none")
        val id = c.createDraft(args.stringList("to"), args.string("subject")!!, args.string("body")!!)
        ToolResult.success(tr("הטיוטה נשמרה ב-${c.account.name.lowercase()}.", "Draft saved in ${c.account.name.lowercase()}."), buildJsonObject { put("draft_id", id) })
    } catch (e: EmailAuthRequired) { authMessage(e) }
}

class SendEmailTool(private val repo: EmailRepository) : NovaTool() {
    override val name = "send_email"
    override val description = "Send an email (always shown to the user for approval first with full recipients, subject and body), or reply to an email when reply_to_email_id is given."
    override val agent = AgentId.MAIL
    override val risk = RiskLevel.HIGH
    override val requiresNetwork = true
    override val schema = schema {
        stringArray("to", "Recipient email addresses (not needed for replies)")
        string("subject", "Subject (not needed for replies)"); string("body", "Body text", req = true)
        string("reply_to_email_id", "Reply to this email_id instead of composing new")
        string("account", "gmail or outlook", enum = listOf("gmail", "outlook"))
    }
    override fun validate(args: JsonObject): String? {
        if (args.string("reply_to_email_id") != null) return null
        val to = args.stringList("to")
        if (to.isEmpty() || to.any { !emailRegex.matches(it) }) return "valid recipient addresses required"
        if (args.string("subject") == null) return "subject required"
        return null
    }
    override suspend fun describeForApproval(args: JsonObject) = if (args.string("reply_to_email_id") != null)
        tr("תשובה למייל:\n\n${args.string("body")}", "Reply:\n\n${args.string("body")}")
    else tr("אל: ${args.stringList("to").joinToString()}\nנושא: ${args.string("subject")}\n\n${args.string("body")}",
        "To: ${args.stringList("to").joinToString()}\nSubject: ${args.string("subject")}\n\n${args.string("body")}")

    override suspend fun execute(args: JsonObject, ctx: ToolContext): ToolResult = try {
        val c = accountArg(args.string("account"))?.let(repo::client) ?: repo.connectedClients().firstOrNull() ?: throw EmailAuthRequired(EmailAccount.GMAIL, "none")
        val out = args.string("reply_to_email_id")?.let { c.reply(it, args.string("body")!!) }
            ?: c.send(args.stringList("to"), args.string("subject")!!, args.string("body")!!)
        if (out.verified) ToolResult(ToolStatus.SUCCESS, tr("המייל נשלח בהצלחה (אומת בתיקיית הדואר היוצא).", "Email sent (verified in Sent)."), verified = true)
        else ToolResult(ToolStatus.SUBMITTED, tr("המייל נמסר לשרת הדואר, אך לא הצלחתי לאמת שהוא בתיקיית 'נשלח'.", "Email submitted to the mail server; could not verify it in Sent."))
    } catch (e: EmailAuthRequired) { authMessage(e) }
}

class SaveEmailAttachmentsTool(private val repo: EmailRepository, private val organizer: FileOrganizer, private val settings: SettingsRepository) : NovaTool() {
    override val name = "save_email_attachments"
    override val description = "Download an email's attachments, classify them and save each into the matching documents category folder."
    override val agent = AgentId.MAIL
    override val risk = RiskLevel.MEDIUM
    override val requiresNetwork = true
    override val schema = schema { string("email_id", "email_id from search_emails", req = true); string("account", "gmail or outlook", req = true, enum = listOf("gmail", "outlook")) }
    override suspend fun execute(args: JsonObject, ctx: ToolContext): ToolResult {
      val tree = settings.current().documentsTreeUri.ifBlank { null } ?: return ToolResult(ToolStatus.NEEDS_USER_ACTION, tr("בחר תיקיית מסמכים במסך המסמכים.", "Pick a documents folder first."))
      return try {
        val c = repo.client(accountArg(args.string("account"))!!)
        val d = c.get(args.string("email_id")!!)
        if (d.attachments.isEmpty()) return ToolResult.success(tr("אין קבצים מצורפים במייל.", "The email has no attachments."))
        val root = organizer.rootOf(Uri.parse(tree))
        val saved = mutableListOf<String>()
        for (a in d.attachments.filter { it.size < 25L * 1024 * 1024 }) {
            val bytes = c.downloadAttachment(d.summary.id, a)
            val cls = DocumentClassifier.classify(a.name, d.summary.subject + " " + d.body.take(2000), settings.current().folderStructure)
            val folder = organizer.ensureFolder(root, cls.category)
            organizer.save(folder, a.name, a.mimeType, bytes)
            saved += "${a.name} → ${cls.category}"
        }
        ToolResult.success(tr("נשמרו ${saved.size} קבצים: ", "Saved ${saved.size} files: ") + saved.joinToString("; "))
    } catch (e: EmailAuthRequired) { authMessage(e) }
    }
}
