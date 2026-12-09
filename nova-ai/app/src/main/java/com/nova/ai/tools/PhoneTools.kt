package com.nova.ai.tools

import android.Manifest
import com.nova.ai.contacts.Contact
import com.nova.ai.contacts.ContactResolution
import com.nova.ai.contacts.ContactsRepository
import com.nova.ai.core.tr
import com.nova.ai.security.RiskLevel
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

internal fun Contact.toJson() = buildJsonObject {
    put("contact_id", id); put("name", displayName)
    put("phones", buildJsonArray { phones.forEach { p -> add(buildJsonObject { put("number", p.number); put("label", p.label) }) } })
}

class SearchContactsTool(private val repo: ContactsRepository) : NovaTool() {
    override val name = "search_contacts"
    override val description = "Search the user's contacts by (Hebrew or English) name. Handles prefixes like 'לאייל', typos and transliteration. Returns ranked candidates."
    override val agent = AgentId.PHONE
    override val risk = RiskLevel.READ_ONLY
    override val permissions = listOf(Manifest.permission.READ_CONTACTS)
    override val schema = schema { string("query", "Name to search, e.g. 'אייל' or 'Eyal Cohen'", req = true) }

    override suspend fun execute(args: JsonObject, ctx: ToolContext): ToolResult {
        val q = args.string("query")!!
        val ranked = com.nova.ai.contacts.ContactMatcher.rank(q, repo.all())
        if (ranked.isEmpty()) return ToolResult(ToolStatus.SUCCESS, tr("לא מצאתי איש קשר בשם $q.", "No contact named $q."), buildJsonArray { })
        return ToolResult.success(
            tr("נמצאו ${ranked.size} התאמות: ", "${ranked.size} matches: ") + ranked.joinToString(", ") { it.contact.displayName },
            buildJsonArray { ranked.forEach { add(it.contact.toJson()) } },
        )
    }
}

class InitiatePhoneCallTool(private val repo: ContactsRepository) : NovaTool() {
    override val name = "initiate_phone_call"
    override val description = "Call a contact (by contact_id or name) or a phone number. Requires user approval. If several contacts match, returns candidates and you must ask the user which one."
    override val agent = AgentId.PHONE
    override val risk = RiskLevel.HIGH
    override val permissions = listOf(Manifest.permission.READ_CONTACTS)
    override val schema = schema {
        string("contact_name", "Contact name as spoken")
        integer("contact_id", "Exact contact id from search_contacts")
        string("phone_number", "Explicit phone number (digits)")
    }

    override fun validate(args: JsonObject): String? =
        if (args.string("contact_name") == null && args.long("contact_id") == null && args.string("phone_number") == null) "contact_name, contact_id or phone_number required"
        else args.string("phone_number")?.let { if (!Regex("^[+0-9 ()*#-]{3,20}$").matches(it)) "invalid phone number" else null }

    override suspend fun precheck(args: JsonObject, ctx: ToolContext): ToolResult? = resolve(args).first

    override suspend fun describeForApproval(args: JsonObject): String =
        resolve(args).second?.let { tr("להתקשר אל ${it.first} (${it.second})?", "Call ${it.first} (${it.second})?") } ?: super.describeForApproval(args)

    suspend fun resolve(args: JsonObject): Pair<ToolResult?, Pair<String, String>?> {
        args.string("phone_number")?.let { return null to (it to it) }
        val contacts = repo.all()
        val contact = args.long("contact_id")?.let { id -> contacts.firstOrNull { it.id == id } }
            ?: when (val r = repo.resolve(args.string("contact_name") ?: "")) {
                is ContactResolution.Unique -> r.match.contact
                is ContactResolution.Ambiguous -> return ToolResult(ToolStatus.NEEDS_USER_ACTION,
                    tr("יש כמה אנשי קשר מתאימים: ", "Several contacts match: ") + r.candidates.joinToString(", ") { it.contact.displayName } + tr(". למי להתקשר?", ". Whom should I call?"),
                    buildJsonArray { r.candidates.forEach { add(it.contact.toJson()) } }) to null
                ContactResolution.NotFound -> return ToolResult(ToolStatus.FAILED, tr("לא מצאתי איש קשר בשם הזה.", "I couldn't find that contact.")) to null
            }
        val phone = contact.phones.firstOrNull { it.isPrimary } ?: contact.phones.firstOrNull()
            ?: return ToolResult.failed(tr("לאיש הקשר ${contact.displayName} אין מספר טלפון.", "${contact.displayName} has no phone number.")) to null
        return null to (contact.displayName to phone.number)
    }

    override suspend fun execute(args: JsonObject, ctx: ToolContext): ToolResult {
        val (err, target) = resolve(args)
        err?.let { return it }
        val t = target!!
        val direct = repo.call(t.second)
        return if (direct) ToolResult(ToolStatus.SUBMITTED, tr("מתקשר אל ${t.first}.", "Calling ${t.first}."), verified = false)
        else ToolResult(ToolStatus.NEEDS_USER_ACTION, tr("פתחתי את החייגן עם המספר של ${t.first}. לחץ על חיוג.", "Opened the dialer for ${t.first}. Press call."))
    }
}
