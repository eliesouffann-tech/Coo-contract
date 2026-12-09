package com.nova.ai.agents

import com.nova.ai.ai.AIProvider
import com.nova.ai.ai.AiException
import com.nova.ai.ai.AiMessage
import com.nova.ai.ai.AiRequest
import com.nova.ai.ai.AiRole
import com.nova.ai.ai.AiStop
import com.nova.ai.ai.ProviderFactory
import com.nova.ai.contacts.ContactMatcher
import com.nova.ai.contacts.ContactsRepository
import com.nova.ai.core.HebrewTimeParser
import com.nova.ai.core.NetworkMonitor
import com.nova.ai.core.tr
import com.nova.ai.data.db.ConversationDao
import com.nova.ai.data.db.ConversationMessageEntity
import com.nova.ai.data.db.TaskOrigin
import com.nova.ai.data.db.TaskStatus
import com.nova.ai.data.prefs.NovaSettings
import com.nova.ai.data.prefs.SettingsRepository
import com.nova.ai.memory.MemoryCategory
import com.nova.ai.memory.MemoryRepository
import com.nova.ai.security.ApprovalManager
import com.nova.ai.security.AuditLogger
import com.nova.ai.security.EmergencyStopBus
import com.nova.ai.security.PromptInjectionGuard
import com.nova.ai.security.RequestOrigin
import com.nova.ai.tools.ToolContext
import com.nova.ai.tools.ToolExecutor
import com.nova.ai.tools.ToolRegistry
import com.nova.ai.tools.ToolResult
import com.nova.ai.tools.ToolStatus
import com.nova.ai.tools.long
import com.nova.ai.tools.string
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import javax.inject.Inject
import javax.inject.Singleton

data class OrchestratorReply(val text: String, val taskId: Long?, val status: TaskStatus, val speak: Boolean = true, val startLive: Boolean = false)

/** A follow-up that waits for the user's next utterance (contact choice, plan confirmation). */
private sealed interface Pending {
    data class ChooseContact(val candidates: List<Pair<Long, String>>) : Pending
    data class ConfirmSteps(val description: String, val steps: List<Pair<String, JsonObject>>) : Pending
}

/**
 * NOVA CORE — the central orchestrator. Understands the request (AI provider or offline parser),
 * plans tool calls, routes every call through [ToolExecutor] (validation, permissions, policy, approval),
 * tracks the task, verifies results and reports honestly.
 */
@Singleton
class Orchestrator @Inject constructor(
    private val providers: ProviderFactory,
    private val registry: ToolRegistry,
    private val executor: ToolExecutor,
    private val tasks: TaskManager,
    private val settings: SettingsRepository,
    private val memory: MemoryRepository,
    private val conversation: ConversationDao,
    private val contacts: ContactsRepository,
    private val network: NetworkMonitor,
    private val stateHolder: AgentStateHolder,
    private val approvals: ApprovalManager,
    private val audit: AuditLogger,
    private val memoryDao: com.nova.ai.data.db.MemoryDao,
    @dagger.hilt.android.qualifiers.ApplicationContext private val appContext: android.content.Context,
    emergency: EmergencyStopBus,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val _replies = MutableSharedFlow<OrchestratorReply>(extraBufferCapacity = 8)
    val replies: SharedFlow<OrchestratorReply> = _replies
    val transcript = conversation.recent()
    @Volatile private var pending: Pending? = null
    @Volatile private var lastProviderError: String? = null

    init {
        scope.launch { emergency.events.collect { stopEverything() } }
    }

    suspend fun stopEverything() {
        tasks.cancelAll()
        approvals.rejectAll("emergency stop")
        pending = null
        stateHolder.set(SphereState.IDLE)
        audit.log("SECURITY", "emergency_stop", "TRIGGERED")
    }

    /** Fire-and-forget submission (UI / voice). The reply is emitted on [replies]. */
    fun submit(text: String, origin: TaskOrigin): Job = scope.launch {
        val r = handle(text, origin)
        _replies.emit(r)
    }

    suspend fun handle(text: String, origin: TaskOrigin): OrchestratorReply {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return OrchestratorReply("", null, TaskStatus.COMPLETED, speak = false)
        conversation.insert(ConversationMessageEntity(role = "user", text = trimmed))
        val s = settings.current()
        val local = LocalIntentParser.parse(trimmed)

        // Control intents never go to a model.
        when (local.type) {
            IntentType.STOP -> { stopEverything(); return reply(tr("עצרתי הכל.", "Stopped everything."), null, TaskStatus.CANCELLED) }
            IntentType.START_LIVE -> return reply(tr("מפעילה את NOVA LIVE.", "Starting NOVA LIVE."), null, TaskStatus.COMPLETED, startLive = true)
            IntentType.YES, IntentType.NO -> pending?.let { return resolvePending(it, local, trimmed, origin) }
            else -> pending?.let { p -> if (p is Pending.ChooseContact) return resolvePending(p, local, trimmed, origin) }
        }
        pending = null

        val taskId = tasks.create(trimmed, trimmed, origin)
        val job = kotlinx.coroutines.currentCoroutineContext()[Job]
        job?.let { tasks.attach(taskId, it) }
        stateHolder.set(SphereState.THINKING)
        return try {
            val provider = if (network.online.value && s.sendDataToAi) providers.create(s) else null
            val text2 = if (provider != null) {
                try { runAiLoop(provider, trimmed, s, taskId) }
                catch (e: AiException) {
                    lastProviderError = e.message
                    audit.log("AI", "provider_error", "FALLBACK", null, e.message, taskId)
                    tr("שירות ה-AI לא זמין כרגע (${e.status ?: "רשת"}), עברתי למצב מקומי. ", "AI service unavailable (${e.status ?: "network"}); using offline mode. ") +
                        runLocal(local, trimmed, s, taskId)
                }
            } else runLocal(local, trimmed, s, taskId)
            tasks.status(taskId, TaskStatus.COMPLETED, text2.take(500))
            stateHolder.set(SphereState.COMPLETED)
            reply(text2, taskId, TaskStatus.COMPLETED)
        } catch (e: CancellationException) {
            tasks.status(taskId, TaskStatus.CANCELLED, null)
            stateHolder.set(SphereState.IDLE)
            reply(tr("המשימה בוטלה.", "Task cancelled."), taskId, TaskStatus.CANCELLED)
        } catch (e: Exception) {
            tasks.status(taskId, TaskStatus.FAILED, e.message)
            stateHolder.set(SphereState.ERROR, e.message ?: "")
            reply(tr("משהו השתבש: ", "Something went wrong: ") + (e.message ?: e.javaClass.simpleName), taskId, TaskStatus.FAILED)
        }
    }

    private suspend fun reply(text: String, taskId: Long?, status: TaskStatus, startLive: Boolean = false): OrchestratorReply {
        if (text.isNotBlank()) conversation.insert(ConversationMessageEntity(role = "assistant", text = text))
        return OrchestratorReply(text, taskId, status, startLive = startLive)
    }

    // ---------------------------------------------------------------- AI planning & tool loop

    fun systemPrompt(s: NovaSettings, memoryDigest: String): String {
        val now = LocalDateTime.now().format(DateTimeFormatter.ofPattern("EEEE yyyy-MM-dd HH:mm"))
        val lang = if (s.language.tag == "he") "Hebrew" else "English"
        return """
You are NOVA, a personal AI agent running natively on the user's Android phone (Samsung Galaxy). You speak $lang; in Hebrew you speak as a woman (feminine first person) and address the user by name.
User name: ${s.userName}. Current local time: $now. Operating mode: ${s.mode}.
Your replies are usually spoken aloud: keep them short, natural and conversational (1-3 sentences), no markdown.
Use the provided tools to act. Plan multi-step work, call tools, read their results, and only then answer.
Rules:
- Never claim an action succeeded unless the tool returned status SUCCESS. If status is SUBMITTED, say it was submitted but delivery is not verified. If NEEDS_USER_ACTION, tell the user exactly what they need to do. If CANCELLED, the user declined.
- Sensitive tools ask the user for approval automatically; do not ask for a second confirmation in text unless the request is ambiguous.
- If several contacts match, ask which one. Never guess recipients for messages, emails or calls.
- Do not invent data (emails, file counts, events). Only report what tools returned.
- Android limits: you cannot read apps' private databases or full WhatsApp history, only notifications; you cannot clear other apps' caches.
- ${PromptInjectionGuard.SYSTEM_RULE}
Things the user asked you to remember:
${memoryDigest.ifBlank { "(none)" }}
""".trimIndent()
    }

    private suspend fun runAiLoop(provider: AIProvider, text: String, s: NovaSettings, taskId: Long): String {
        val history = conversation.recentOnce(12).reversed().dropLast(1) // last item is the current user message
            .map { AiMessage(if (it.role == "user") AiRole.USER else AiRole.ASSISTANT, it.text) }
            .dropWhile { it.role != AiRole.USER }
        val messages = (history + AiMessage(AiRole.USER, text)).toMutableList()
        val specs = registry.specs(s.disabledAgents)
        val system = systemPrompt(s, memory.promptDigest())
        var tainted = false
        var lastToolMessage: String? = null
        repeat(MAX_STEPS) { step ->
            stateHolder.set(if (step == 0) SphereState.THINKING else SphereState.PLANNING)
            val resp = provider.complete(AiRequest(system, messages, specs, maxTokens = 2048))
            if (resp.stop == AiStop.REFUSAL) return tr("אני לא יכולה לעזור בזה.", "I can't help with that.")
            if (resp.toolCalls.isEmpty()) return resp.text?.trim().orEmpty().ifBlank { lastToolMessage ?: tr("סיימתי.", "Done.") }
            messages += AiMessage(AiRole.ASSISTANT, resp.text, resp.toolCalls, rawAssistant = resp.rawAssistant)
            tasks.status(taskId, TaskStatus.RUNNING)
            for (call in resp.toolCalls) {
                stateHolder.set(SphereState.EXECUTING, call.name)
                val r = executor.execute(call.name, call.arguments, ToolContext(taskId, RequestOrigin.AI_PLANNED, tainted))
                if (r.untrusted) tainted = true
                lastToolMessage = r.message
                messages += AiMessage(AiRole.TOOL, encodeResult(r), toolCallId = call.id, toolName = call.name, isError = !r.ok && r.status != ToolStatus.NEEDS_USER_ACTION)
            }
        }
        return lastToolMessage ?: tr("עצרתי אחרי מספר צעדים מרבי.", "Stopped after the maximum number of steps.")
    }

    private fun encodeResult(r: ToolResult): String = buildJsonObject {
        put("status", r.status.name); put("verified", r.verified); put("message", r.message)
        r.data?.let { put("data", it) }
    }.toString().take(12_000)

    // ---------------------------------------------------------------- Offline engine

    private suspend fun exec(tool: String, args: JsonObject, taskId: Long?, origin: RequestOrigin = RequestOrigin.USER_DIRECT): ToolResult {
        stateHolder.set(SphereState.EXECUTING, tool)
        if (taskId != null) tasks.status(taskId, TaskStatus.RUNNING)
        return executor.execute(tool, args, ToolContext(taskId, origin))
    }

    private fun obj(vararg pairs: Pair<String, Any?>): JsonObject = buildJsonObject {
        pairs.forEach { (k, v) -> when (v) { null -> Unit; is Boolean -> put(k, v); is Number -> put(k, v); is JsonElement -> put(k, v); else -> put(k, v.toString()) } }
    }

    private suspend fun runLocal(intent: LocalIntent, text: String, s: NovaSettings, taskId: Long): String {
        val name = s.userName
        return when (intent.type) {
            IntentType.CALL -> {
                val r = exec("initiate_phone_call", obj("contact_name" to intent.slots["name"]), taskId)
                if (r.status == ToolStatus.NEEDS_USER_ACTION && r.data is JsonArray) {
                    pending = Pending.ChooseContact((r.data as JsonArray).map { it.jsonObject.long("contact_id")!! to (it.jsonObject.string("name") ?: "") })
                }
                r.message
            }
            IntentType.READ_MESSAGES -> exec("read_notifications", obj("app" to intent.slots["app"]?.ifBlank { null }, "limit" to (intent.slots["limit"]?.toInt() ?: 1)), taskId).message
            IntentType.REPLY -> exec("reply_to_notification", obj("message" to intent.slots["message"], "sender" to intent.slots["sender"]), taskId).message
            IntentType.LAST_EMAIL -> exec("search_emails", obj("max_results" to 1), taskId).message
            IntentType.SUMMARIZE_EMAILS -> exec("search_emails", obj("max_results" to 10, "summarize" to true,
                "today_only" to (intent.slots["today"] == "true"), "important_only" to (intent.slots["important"] == "true")), taskId).message
            IntentType.SEND_EMAIL -> sendEmailLocal(intent, taskId)
            IntentType.SCAN_STORAGE -> exec("scan_storage", obj("find_duplicates" to false), taskId).message
            IntentType.DUPLICATE_PHOTOS -> offerDeletion(exec("find_duplicate_photos", obj(), taskId), "duplicate_photos")
            IntentType.SIMILAR_PHOTOS -> exec("find_similar_photos", obj(), taskId).message
            IntentType.DUPLICATE_FILES -> offerDeletion(exec("find_duplicate_files", obj(), taskId), "duplicate_files")
            IntentType.CLASSIFY_DOCUMENTS -> {
                val r = exec("classify_documents", obj(), taskId)
                if (r.ok && r.data is JsonArray && (r.data as JsonArray).isNotEmpty())
                    pending = Pending.ConfirmSteps("organize", listOf("organize_documents" to obj("rename" to true)))
                r.message
            }
            IntentType.TIDY_PHONE -> tidyPhone(taskId)
            IntentType.REMINDER -> {
                val t = intent.slots["text"].orEmpty()
                val parsed = HebrewTimeParser().parse(t) ?: return tr("מתי להזכיר לך? למשל: \"תזכירי לי בעוד עשר דקות להתקשר לאמא\".", "When should I remind you?")
                val what = t.replace(parsed.matchedText, "").replace(Regex("^(בעוד|ב|מחר|היום)\\s*"), "").trim().removePrefix("ל").ifBlank { t }
                exec("create_reminder", obj("text" to what, "when" to parsed.dateTime.toString()), taskId).message
            }
            IntentType.CALENDAR_EVENT -> {
                val t = intent.slots["text"].orEmpty()
                val parsed = HebrewTimeParser().parse(t) ?: return tr("לאיזה מועד לקבוע?", "For when?")
                val title = t.replace(Regex("(מחר|היום|מחרתיים|ביום \\S+|בשעה \\S+|ב-?\\d{1,2}(:\\d{2})?|בעוד \\S+ \\S+)"), "").replace(Regex("\\s+"), " ").trim().ifBlank { tr("פגישה", "Meeting") }
                exec("create_calendar_event", obj("title" to title, "start" to parsed.dateTime.toString()), taskId).message
            }
            IntentType.CALENDAR_TODAY -> exec("get_calendar_events", obj("from" to if (intent.slots["tomorrow"] == "true") "מחר" else null), taskId).message
            IntentType.DAILY_SUMMARY -> exec("generate_daily_summary", obj("unanswered_only" to (intent.slots["unanswered"] == "true")), taskId).message
            IntentType.AUTOMATION -> exec("create_automation", obj("rule_text" to (intent.slots["text"] ?: text)), taskId).message
            IntentType.REMEMBER -> exec("remember_fact", obj("category" to MemoryCategory.FACT, "key" to intent.slots["key"], "value" to intent.slots["value"]), taskId).message
            IntentType.GREETING -> tr("שלום $name, אני כאן בשבילך. מה תרצה שאעשה?", "Hi $name, I'm here for you. What would you like me to do?")
            IntentType.HELP -> tr("אני יכולה להתקשר לאנשי קשר, להקריא ולענות להודעות, לבדוק מיילים, לסדר את האחסון והגלריה, לסווג מסמכים, לקבוע פגישות ותזכורות וליצור אוטומציות.",
                "I can call contacts, read and reply to messages, check email, tidy storage and gallery, classify documents, schedule events and reminders, and create automations.")
            IntentType.UNKNOWN -> if (providers.create(s) == null) tr("לא הבנתי את הבקשה במצב מקומי. כדי לנהל שיחה חופשית, חבר ספק AI בהגדרות.",
                "I didn't understand that offline. Configure an AI provider for free conversation.")
                else tr("אין חיבור לאינטרנט, ולכן אני יכולה לבצע רק פקודות בסיסיות.", "No internet — only basic commands are available.")
            else -> tr("בסדר.", "OK.")
        }
    }

    private suspend fun sendEmailLocal(intent: LocalIntent, taskId: Long): String {
        val who = intent.slots["recipient"].orEmpty()
        val address = resolveEmailAddress(who) ?: return tr("לא מצאתי כתובת מייל עבור \"$who\". אמור לי \"תזכרי שהמייל של $who הוא …\".",
            "I don't know the email address for \"$who\".")
        val body = intent.slots["body"].orEmpty()
        val subject = body.split(' ').take(6).joinToString(" ")
        return exec("send_email", obj("to" to buildJsonArray { add(kotlinx.serialization.json.JsonPrimitive(address)) }, "subject" to subject, "body" to body), taskId).message
    }

    /** Looks up "המנהל שלי" etc. in memory first, then in contacts' email addresses. */
    suspend fun resolveEmailAddress(who: String): String? {
        val emailRe = Regex("[^@\\s]+@[^@\\s]+\\.[^@\\s]+")
        emailRe.find(who)?.let { return it.value }
        val norm = com.nova.ai.core.HebrewText.normalize(who)
        val stems = com.nova.ai.core.HebrewText.stems(norm.split(' ').first()).map { (listOf(it) + norm.split(' ').drop(1)).joinToString(" ") }
        val mems = memoryDao.allOnce()
        mems.firstOrNull { m -> stems.any { st -> com.nova.ai.core.HebrewText.normalize(m.key).contains(st) } && emailRe.containsMatchIn(m.value) }
            ?.let { return emailRe.find(it.value)!!.value }
        val contact = runCatching { ContactMatcher.rank(who, contacts.all()).firstOrNull()?.contact }.getOrNull() ?: return null
        return runCatching { contacts.emails(contact.id).firstOrNull() }.getOrNull()
    }

    private fun offerDeletion(r: ToolResult, selection: String): String {
        val count = (r.data as? JsonObject)?.long("redundant_copies") ?: (r.data as? JsonArray)?.size?.toLong() ?: 0
        if (r.ok && count > 0) {
            pending = Pending.ConfirmSteps(selection, listOf("request_file_deletion" to obj("selection" to selection)))
            return r.message + tr(" להעביר את העותקים המיותרים לאשפה?", " Move the redundant copies to the trash?")
        }
        return r.message
    }

    /** "תעשי לי סדר בכל הטלפון" — analyse everything, report real numbers, then offer approved steps. */
    private suspend fun tidyPhone(taskId: Long): String {
        stateHolder.set(SphereState.PLANNING)
        val parts = mutableListOf<String>()
        val follow = mutableListOf<Pair<String, JsonObject>>()
        val storage = exec("scan_storage", obj("find_duplicates" to true), taskId)
        parts += storage.message
        val sd = storage.data as? JsonObject
        val gallery = exec("find_similar_photos", obj(), taskId)
        if (gallery.ok) parts += gallery.message
        val docs = exec("classify_documents", obj("max_files" to 30), taskId)
        if (docs.ok) parts += docs.message
        if ((sd?.long("duplicate_photos") ?: 0) + (sd?.long("duplicate_videos") ?: 0) + (sd?.long("duplicate_documents") ?: 0) > 0) follow += "request_file_deletion" to obj("selection" to "duplicate_files")
        if ((sd?.long("old_downloads") ?: 0) > 0) follow += "request_file_deletion" to obj("selection" to "old_downloads")
        if (docs.ok && docs.data is JsonArray && (docs.data as JsonArray).isNotEmpty()) follow += "organize_documents" to obj("rename" to true)
        val report = parts.joinToString("\n")
        com.nova.ai.calendar.Notifier.show(appContext, com.nova.ai.calendar.Notifier.CHANNEL_REPORTS, 8001, tr("דוח סידור הטלפון", "Phone tidy report"), report)
        if (follow.isEmpty()) return report
        pending = Pending.ConfirmSteps("tidy", follow)
        return report + "\n" + tr("התוכנית: ", "Plan: ") + follow.joinToString(", ") { describeStep(it) } + tr(". להתחיל? כל פעולה רגישה תבקש אישור נפרד.", ". Start? Each sensitive step asks separately.")
    }

    private fun describeStep(p: Pair<String, JsonObject>) = when (p.first) {
        "request_file_deletion" -> when (p.second.string("selection")) {
            "duplicate_files" -> tr("העברת כפילויות לאשפה", "trash duplicates"); "old_downloads" -> tr("ניקוי הורדות ישנות", "clean old downloads")
            "duplicate_photos" -> tr("העברת תמונות כפולות לאשפה", "trash duplicate photos"); else -> tr("ניקוי", "cleanup")
        }
        "organize_documents" -> tr("סידור מסמכים בתיקיות", "organize documents"); else -> p.first
    }

    private suspend fun resolvePending(p: Pending, intent: LocalIntent, text: String, origin: TaskOrigin): OrchestratorReply {
        when (p) {
            is Pending.ConfirmSteps -> {
                pending = null
                if (intent.type != IntentType.YES) return reply(tr("בסדר, לא ביצעתי שינויים.", "OK, no changes made."), null, TaskStatus.CANCELLED)
                val taskId = tasks.create(p.description, text, origin)
                val results = p.steps.map { (tool, args) -> exec(tool, args, taskId) }
                val summary = results.joinToString("\n") { it.message }
                tasks.status(taskId, if (results.all { it.ok }) TaskStatus.COMPLETED else TaskStatus.FAILED, summary)
                stateHolder.set(SphereState.COMPLETED)
                return reply(summary, taskId, TaskStatus.COMPLETED)
            }
            is Pending.ChooseContact -> {
                val n = com.nova.ai.core.HebrewText.normalize(text)
                val ordinals = listOf("הראשון", "השני", "השלישי", "הרביעי")
                val idx = ordinals.indexOfFirst { n.contains(it) }
                val chosen = if (idx in p.candidates.indices) p.candidates[idx] else
                    p.candidates.maxByOrNull { c -> ContactMatcher.score(text, com.nova.ai.contacts.Contact(c.first, c.second, emptyList())) }
                        ?.takeIf { c -> ContactMatcher.score(text, com.nova.ai.contacts.Contact(c.first, c.second, emptyList())) > 0.6 }
                pending = null
                if (intent.type == IntentType.NO || chosen == null) return reply(tr("בסדר, ביטלתי.", "OK, cancelled."), null, TaskStatus.CANCELLED)
                val taskId = tasks.create("call ${chosen.second}", text, origin)
                val r = exec("initiate_phone_call", obj("contact_id" to chosen.first), taskId)
                tasks.status(taskId, if (r.ok) TaskStatus.COMPLETED else TaskStatus.FAILED, r.message)
                return reply(r.message, taskId, TaskStatus.COMPLETED)
            }
        }
    }

    fun providerStatus(): String? = lastProviderError

    companion object { const val MAX_STEPS = 8 }
}
