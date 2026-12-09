package com.nova.ai.ui.vm

import android.content.Context
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.nova.ai.agents.TaskManager
import com.nova.ai.ai.ProviderFactory
import com.nova.ai.ai.AiMessage
import com.nova.ai.ai.AiRequest
import com.nova.ai.ai.AiRole
import com.nova.ai.automation.AutomationEngine
import com.nova.ai.automation.AutomationParser
import com.nova.ai.calendar.CalendarEvent
import com.nova.ai.calendar.CalendarRepository
import com.nova.ai.calendar.ReminderScheduler
import com.nova.ai.contacts.CallLogEntry
import com.nova.ai.contacts.ContactMatch
import com.nova.ai.contacts.ContactMatcher
import com.nova.ai.contacts.ContactsRepository
import com.nova.ai.core.tr
import com.nova.ai.data.db.AuditDao
import com.nova.ai.data.db.FileOperationDao
import com.nova.ai.data.db.NotificationDao
import com.nova.ai.data.db.ReminderDao
import com.nova.ai.data.db.TaskStepEntity
import com.nova.ai.data.prefs.ProviderId
import com.nova.ai.data.prefs.SettingsRepository
import com.nova.ai.documents.DocumentService
import com.nova.ai.documents.FileOrganizer
import com.nova.ai.email.EmailAccount
import com.nova.ai.email.EmailAuthRequired
import com.nova.ai.email.EmailDetail
import com.nova.ai.email.EmailImportance
import com.nova.ai.email.EmailRepository
import com.nova.ai.email.EmailSummary
import com.nova.ai.email.GoogleAuthManager
import com.nova.ai.email.MicrosoftAuthManager
import com.nova.ai.gallery.GalleryRepository
import com.nova.ai.memory.MemoryRepository
import com.nova.ai.notifications.NotificationHub
import com.nova.ai.security.AndroidPermissionChecker
import com.nova.ai.security.PermissionCatalog
import com.nova.ai.security.RequestOrigin
import com.nova.ai.storage.StorageRepository
import com.nova.ai.tools.ToolContext
import com.nova.ai.tools.ToolExecutor
import com.nova.ai.tools.ToolRegistry
import com.nova.ai.tools.ToolResult
import com.nova.ai.voice.AudioRouter
import com.nova.ai.voice.TtsEngine
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.time.LocalDate
import java.time.ZoneId
import javax.inject.Inject

fun args(vararg pairs: Pair<String, Any?>): JsonObject = JsonObject(pairs.mapNotNull { (k, v) ->
    when (v) {
        null -> null
        is String -> k to JsonPrimitive(v)
        is Number -> k to JsonPrimitive(v)
        is Boolean -> k to JsonPrimitive(v)
        is List<*> -> k to JsonArray(v.map { JsonPrimitive(it.toString()) })
        else -> k to JsonPrimitive(v.toString())
    }
}.toMap())

/**
 * Base for screens that perform actions. Every action on the user's phone goes through the same
 * [ToolExecutor] pipeline as voice/AI requests (validation → permissions → policy → approval → audit),
 * with origin USER_DIRECT — so a button tap never bypasses approval for risky operations.
 */
abstract class ToolViewModel(protected val executor: ToolExecutor) : ViewModel() {
    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message
    private val _working = MutableStateFlow(false)
    val working: StateFlow<Boolean> = _working
    fun dismissMessage() { _message.value = null }
    protected fun say(m: String) { _message.value = m }

    protected fun tool(name: String, a: JsonObject = JsonObject(emptyMap()), after: suspend (ToolResult) -> Unit = {}) = viewModelScope.launch {
        _working.value = true
        val r = runCatching { executor.execute(name, a, ToolContext(null, RequestOrigin.USER_DIRECT)) }
            .getOrElse { ToolResult.failed(it.message ?: "error") }
        _working.value = false
        _message.value = r.message
        after(r)
    }
}

@HiltViewModel
class DashboardViewModel @Inject constructor(
    executor: ToolExecutor, tasks: TaskManager, notifications: NotificationDao, val storage: StorageRepository,
    reminders: ReminderDao, private val calendar: CalendarRepository, val gallery: GalleryRepository, val settings: SettingsRepository,
) : ToolViewModel(executor) {
    val active = tasks.active.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    val notifs = notifications.recent(50).stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    val pendingReminders = reminders.pending().stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    private val _today = MutableStateFlow<List<CalendarEvent>?>(null)
    val today: StateFlow<List<CalendarEvent>?> = _today
    fun refresh() = viewModelScope.launch {
        val start = LocalDate.now().atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
        _today.value = runCatching { calendar.events(start, start + 86_400_000L) }.getOrNull()
    }
    fun dailySummary() = tool("generate_daily_summary")
    fun volume() = storage.volumeStats()
}

@HiltViewModel
class StorageViewModel @Inject constructor(executor: ToolExecutor, val repo: StorageRepository, val settings: SettingsRepository) : ToolViewModel(executor) {
    val report = repo.report
    val progress = repo.progress
    fun scan() = tool("scan_storage", args("find_duplicates" to true))
    fun delete(selection: String) = tool("request_file_deletion", args("selection" to selection)) { if (it.ok) repo.scan(true) }
    fun deleteUris(uris: List<String>) = tool("request_file_deletion", args("uris" to uris)) { if (it.ok) repo.scan(true) }
    fun addTree(uri: Uri) = viewModelScope.launch { settings.addScanTree(uri.toString()) }
    fun removeTree(uri: String) = viewModelScope.launch { settings.removeScanTree(uri) }
}

@HiltViewModel
class GalleryViewModel @Inject constructor(executor: ToolExecutor, val repo: GalleryRepository) : ToolViewModel(executor) {
    val report = repo.report
    val progress = repo.progress
    fun analyze() = tool("find_similar_photos")
    fun delete(selection: String) = tool("request_file_deletion", args("selection" to selection)) { if (it.ok) repo.analyze(true) }
    fun deleteUris(uris: List<String>) = tool("request_file_deletion", args("uris" to uris)) { if (it.ok) repo.analyze(true) }
}

@HiltViewModel
class DocumentsViewModel @Inject constructor(
    executor: ToolExecutor, val docs: DocumentService, private val organizer: FileOrganizer, ops: FileOperationDao, val settings: SettingsRepository,
) : ToolViewModel(executor) {
    val suggestions = docs.suggestions
    val progress = docs.progress
    val operations = ops.recent().stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    fun analyze() = tool("classify_documents", args("max_files" to 60))
    fun organize(rename: Boolean, only: List<String> = emptyList()) =
        tool("organize_documents", if (only.isEmpty()) args("rename" to rename) else args("rename" to rename, "only_uris" to only))
    fun undo(id: Long) = viewModelScope.launch { say(if (organizer.undo(id)) tr("הפעולה בוטלה ✓", "Undone ✓") else tr("לא ניתן לבטל את הפעולה הזו.", "This operation cannot be undone.")) }
    fun setTree(uri: Uri) = viewModelScope.launch { settings.setDocumentsTree(uri.toString()) }
    fun setFolders(list: List<String>) = viewModelScope.launch { settings.setFolderStructure(list.map { it.trim() }.filter { it.isNotEmpty() }.distinct()) }
}

@HiltViewModel
class NotificationsViewModel @Inject constructor(executor: ToolExecutor, private val dao: NotificationDao, val hub: NotificationHub, val settings: SettingsRepository) : ToolViewModel(executor) {
    val all = dao.recent(300).stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    val whatsapp = dao.byPackages(listOf("com.whatsapp", "com.whatsapp.w4b")).stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    val connected = hub.listenerConnected
    val live = hub.active
    fun canReply(key: String) = hub.get(key)?.replyAction != null
    fun reply(key: String, text: String) = tool("reply_to_notification", args("notification_key" to key, "message" to text))
    fun open(key: String) = tool("open_notification_app", args("notification_key" to key))
    fun markRead(key: String) = viewModelScope.launch { hub.markRead(key) }
    fun clearHistory() = viewModelScope.launch { dao.clear() }
}

@HiltViewModel
class EmailViewModel @Inject constructor(
    executor: ToolExecutor, private val repo: EmailRepository, val google: GoogleAuthManager, val microsoft: MicrosoftAuthManager, val settings: SettingsRepository,
) : ToolViewModel(executor) {
    private val _emails = MutableStateFlow<List<EmailSummary>>(emptyList())
    val emails: StateFlow<List<EmailSummary>> = _emails
    private val _detail = MutableStateFlow<EmailDetail?>(null)
    val detail: StateFlow<EmailDetail?> = _detail
    private val _connected = MutableStateFlow<Set<EmailAccount>>(emptySet())
    val connected: StateFlow<Set<EmailAccount>> = _connected
    private val _loading = MutableStateFlow(false)
    val loading: StateFlow<Boolean> = _loading

    fun refreshConnections() = viewModelScope.launch {
        _connected.value = repo.connectedClients().map { it.account }.toSet()
    }
    fun connectGoogle() = viewModelScope.launch {
        runCatching { google.accessToken(interactive = true) }
            .onSuccess { refreshConnections(); say(tr("Gmail מחובר ✓", "Gmail connected ✓")) }
            .onFailure { if (it !is EmailAuthRequired) say(tr("חיבור Gmail נכשל: ${it.message}. ודא שהוגדר OAuth client ל-Android בפרויקט Google Cloud.", "Gmail connection failed: ${it.message}. An Android OAuth client must be configured in Google Cloud.")) }
    }
    fun connectMicrosoft(activity: Context, clientId: String, tenant: String) = viewModelScope.launch {
        settings.setMicrosoft(clientId, tenant)
        if (!microsoft.startLogin(activity)) say(tr("נדרש Client ID של אפליקציה ב-Microsoft Entra.", "A Microsoft Entra app Client ID is required."))
    }
    fun disconnectMicrosoft() { microsoft.disconnect(); refreshConnections() }
    fun search(q: String?, importantOnly: Boolean) = viewModelScope.launch {
        _loading.value = true
        runCatching { repo.search(q?.ifBlank { null }, 25) }
            .onSuccess { list ->
                val imp = settings.current().importantContacts
                _emails.value = if (importantOnly) list.filter { EmailImportance.score(it, imp) >= 2 } else list
                if (list.isEmpty()) say(tr("לא נמצאו מיילים (או שאין חשבון מחובר).", "No emails found (or no account connected)."))
            }
            .onFailure { say(tr("שגיאה בטעינת מיילים: ${it.message}", "Failed to load emails: ${it.message}")) }
        _loading.value = false
    }
    fun open(e: EmailSummary) = viewModelScope.launch {
        runCatching { repo.client(e.account).get(e.id) }.onSuccess { _detail.value = it }.onFailure { say(it.message ?: "error") }
    }
    fun closeDetail() { _detail.value = null }
    fun send(to: String, subject: String, body: String, account: EmailAccount?) =
        tool("send_email", args("to" to to.split(',', ';', ' ').filter { it.contains('@') }, "subject" to subject, "body" to body, "account" to account?.name?.lowercase()))
    fun reply(e: EmailSummary, body: String) = tool("send_email", args("reply_to_email_id" to e.id, "body" to body, "account" to e.account.name.lowercase()))
    fun draft(to: String, subject: String, body: String) =
        tool("draft_email", args("to" to to.split(',', ';', ' ').filter { it.contains('@') }, "subject" to subject, "body" to body))
    fun saveAttachments(e: EmailSummary) = tool("save_email_attachments", args("email_id" to e.id, "account" to e.account.name.lowercase()))
}

@HiltViewModel
class ContactsViewModel @Inject constructor(executor: ToolExecutor, private val contacts: ContactsRepository) : ToolViewModel(executor) {
    private val _results = MutableStateFlow<List<ContactMatch>>(emptyList())
    val results: StateFlow<List<ContactMatch>> = _results
    private val _missed = MutableStateFlow<List<CallLogEntry>?>(null)
    val missed: StateFlow<List<CallLogEntry>?> = _missed
    fun search(q: String) = viewModelScope.launch {
        _results.value = runCatching {
            if (q.isBlank()) contacts.all().sortedByDescending { it.starred }.take(50).map { ContactMatch(it, 1.0) }
            else ContactMatcher.rank(q, contacts.all(), 20)
        }.getOrElse { say(tr("אין הרשאה לאנשי קשר.", "Contacts permission missing.")); emptyList() }
    }
    fun loadMissed() = viewModelScope.launch { _missed.value = runCatching { contacts.missedCalls(System.currentTimeMillis() - 7 * 86_400_000L) }.getOrNull() }
    fun call(contactId: Long) = tool("initiate_phone_call", args("contact_id" to contactId))
    fun callNumber(n: String) = tool("initiate_phone_call", args("phone_number" to n))
}

@HiltViewModel
class CalendarViewModel @Inject constructor(executor: ToolExecutor, private val calendar: CalendarRepository, reminders: ReminderDao, private val scheduler: ReminderScheduler) : ToolViewModel(executor) {
    private val _events = MutableStateFlow<List<CalendarEvent>?>(null)
    val events: StateFlow<List<CalendarEvent>?> = _events
    val reminders = reminders.pending().stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    fun canExact() = scheduler.canExact()
    fun load() = viewModelScope.launch {
        val start = LocalDate.now().atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
        _events.value = runCatching { calendar.events(start, start + 7 * 86_400_000L) }.getOrNull()
    }
    fun createEvent(title: String, start: String, duration: Int, location: String, rrule: String, attendees: String) =
        tool("create_calendar_event", args("title" to title, "start" to start, "duration_minutes" to duration, "location" to location.ifBlank { null },
            "recurrence_rule" to rrule.ifBlank { null }, "attendee_emails" to attendees.split(',', ' ').filter { it.contains('@') }.ifEmpty { null })) { load() }
    fun createReminder(text: String, whenText: String) = tool("create_reminder", args("text" to text, "when" to whenText))
    fun cancelReminder(id: Long) = viewModelScope.launch { scheduler.cancel(id) }
}

@HiltViewModel
class AutomationViewModel @Inject constructor(executor: ToolExecutor, val engine: AutomationEngine) : ToolViewModel(executor) {
    val automations = engine.automations.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    val runs = engine.runs.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    fun preview(text: String) = AutomationParser.parse(text)
    fun create(text: String, preapproved: Boolean, exact: Boolean) = viewModelScope.launch {
        val p = AutomationParser.parse(text) ?: run { say(tr("לא הבנתי את האוטומציה. נסה למשל: \"בכל יום בשמונה בבוקר תסכמי לי את ההודעות\".", "Couldn't parse. Try: \"every day at 8 summarize my messages\".")); return@launch }
        engine.create(p.name, text, p.spec.copy(preapproved = preapproved, exact = exact))
        say(tr("האוטומציה נוצרה ✓", "Automation created ✓"))
    }
    fun setEnabled(id: Long, v: Boolean) = viewModelScope.launch { engine.setEnabled(id, v) }
    fun delete(id: Long) = viewModelScope.launch { engine.delete(id) }
    fun runNow(id: Long) = viewModelScope.launch { engine.run(id); say(tr("הרצה הסתיימה — ראה היסטוריה.", "Run finished — see history.")) }
}

@HiltViewModel
class TasksViewModel @Inject constructor(executor: ToolExecutor, private val tasks: TaskManager) : ToolViewModel(executor) {
    val active = tasks.active.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    val history = tasks.history.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    fun steps(taskId: Long): Flow<List<TaskStepEntity>> = if (taskId > 0) tasks.steps(taskId) else emptyFlow()
    fun cancel(id: Long) = viewModelScope.launch { say(if (tasks.cancel(id)) tr("המשימה בוטלה.", "Task cancelled.") else tr("המשימה כבר הסתיימה.", "Task already finished.")) }
}

@HiltViewModel
class MemoryViewModel @Inject constructor(executor: ToolExecutor, private val memory: MemoryRepository) : ToolViewModel(executor) {
    val all = memory.all.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    fun save(category: String, key: String, value: String) = viewModelScope.launch {
        if (key.isBlank() || value.isBlank()) return@launch
        if (com.nova.ai.security.SensitiveContentFilter.isSensitive("$key $value")) { say(tr("NOVA לא שומרת סיסמאות, קודים או מספרי כרטיסים.", "NOVA does not store passwords, codes or card numbers.")); return@launch }
        memory.remember(category, key, value); say(tr("נשמר ✓", "Saved ✓"))
    }
    fun forget(id: Long) = viewModelScope.launch { memory.forget(id) }
    fun forgetAll() = viewModelScope.launch { memory.forgetAll(); say(tr("כל הזיכרון נמחק.", "All memory deleted.")) }
    fun export(uri: Uri) = viewModelScope.launch { say(runCatching { memory.exportTo(uri) }.fold({ tr("יוצאו $it פריטים ✓", "Exported $it items ✓") }, { tr("הייצוא נכשל: ${it.message}", "Export failed: ${it.message}") })) }
}

@HiltViewModel
class SecurityViewModel @Inject constructor(executor: ToolExecutor, audit: AuditDao, val checker: AndroidPermissionChecker, val settings: SettingsRepository, val registry: ToolRegistry) : ToolViewModel(executor) {
    val audit = audit.recent(300).stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    private val _tick = MutableStateFlow(0)
    val tick: StateFlow<Int> = _tick
    fun refresh() { _tick.value++ }
    fun granted(id: String): Boolean {
        val p = PermissionCatalog.all.first { it.id == id }
        return p.special?.let(checker::hasSpecial) ?: checker.hasAll(p.runtime)
    }
}

@HiltViewModel
class SettingsViewModel @Inject constructor(
    @ApplicationContext private val context: Context, executor: ToolExecutor, val settings: SettingsRepository, val providers: ProviderFactory,
    private val tts: TtsEngine, val audio: AudioRouter, val registry: ToolRegistry,
) : ToolViewModel(executor) {
    val s = settings.settings.stateIn(viewModelScope, SharingStarted.Eagerly, null)
    val route = audio.route
    private val _voices = MutableStateFlow<List<String>>(emptyList())
    val voices: StateFlow<List<String>> = _voices
    fun loadVoices() = viewModelScope.launch {
        val cur = settings.current()
        tts.configure(cur.language.speechTag, cur.ttsRate, cur.ttsPitch, cur.ttsVoiceName, false)
        _voices.value = tts.voices(cur.language.speechTag); audio.refresh()
    }
    fun testVoice() = viewModelScope.launch {
        val cur = settings.current()
        tts.configure(cur.language.speechTag, cur.ttsRate, cur.ttsPitch, cur.ttsVoiceName, false)
        tts.speak(tr("שלום ${cur.userName}, זה הקול שלי.", "Hello ${cur.userName}, this is my voice."))
    }
    fun saveProvider(id: ProviderId, model: String, baseUrl: String, key: String?) = viewModelScope.launch {
        settings.setProvider(id, model.trim(), baseUrl.trim())
        if (!key.isNullOrBlank()) providers.saveKey(id, key)
        say(tr("ההגדרות נשמרו ✓ המפתח מוצפן במכשיר (Android Keystore).", "Saved ✓ Key is encrypted on-device (Android Keystore)."))
    }
    fun removeKey(id: ProviderId) { providers.saveKey(id, null); say(tr("המפתח נמחק.", "Key removed.")) }
    /** Sends a tiny real request to verify the configuration; reports the provider's actual answer or error. */
    fun testProvider() = viewModelScope.launch {
        val p = providers.create(settings.current()) ?: run { say(tr("הספק לא הוגדר במלואו (ספק/מפתח/כתובת).", "Provider is not fully configured.")); return@launch }
        say(tr("בודק…", "Testing…"))
        runCatching { p.complete(AiRequest("Reply with the single word OK.", listOf(AiMessage(AiRole.USER, "ping")), emptyList(), maxTokens = 16)) }
            .onSuccess { say(tr("החיבור תקין ✓ תשובה: ${it.text.orEmpty().take(40)}", "Connection OK ✓ Reply: ${it.text.orEmpty().take(40)}")) }
            .onFailure { say(tr("החיבור נכשל: ${it.message}", "Connection failed: ${it.message}")) }
    }
    fun launch(block: suspend SettingsRepository.() -> Unit) = viewModelScope.launch { settings.block() }
    fun resetData() = viewModelScope.launch { context.getSharedPreferences("nova_secure", Context.MODE_PRIVATE).edit().clear().apply(); say(tr("כל המפתחות והאסימונים נמחקו מהמכשיר.", "All keys and tokens deleted.")) }
}
