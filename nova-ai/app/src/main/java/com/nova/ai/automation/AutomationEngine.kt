package com.nova.ai.automation

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.nova.ai.calendar.Notifier
import com.nova.ai.calendar.ReminderScheduler
import com.nova.ai.core.tr
import com.nova.ai.data.db.AutomationDao
import com.nova.ai.data.db.AutomationEntity
import com.nova.ai.data.db.AutomationRunEntity
import com.nova.ai.data.db.NotificationRecordEntity
import com.nova.ai.data.prefs.NotificationPriority
import com.nova.ai.data.prefs.SettingsRepository
import com.nova.ai.security.AuditLogger
import com.nova.ai.security.RequestOrigin
import com.nova.ai.tools.ToolContext
import com.nova.ai.tools.ToolExecutor
import com.nova.ai.tools.ToolStatus
import com.nova.ai.voice.VoiceBus
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import dagger.hilt.android.AndroidEntryPoint
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

object NextRun {
    /** Next occurrence of a daily/weekly trigger strictly after [from]. */
    fun after(t: Trigger.Daily, from: LocalDateTime): LocalDateTime {
        var c = from.toLocalDate().atTime(LocalTime.of(t.hour, t.minute))
        if (!c.isAfter(from)) c = c.plusDays(1)
        repeat(8) { if (t.days.isEmpty() || c.dayOfWeek.value in t.days) return c; c = c.plusDays(1) }
        return c
    }
}

@Singleton
class AutomationEngine @Inject constructor(
    @ApplicationContext private val context: Context,
    private val dao: AutomationDao,
    private val json: Json,
    private val settings: SettingsRepository,
    private val executor: dagger.Lazy<ToolExecutor>,
    private val voice: VoiceBus,
    private val audit: AuditLogger,
    private val reminders: ReminderScheduler,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val automations = dao.all()
    val runs = dao.allRuns()

    fun decode(e: AutomationEntity): AutomationSpec? = runCatching { json.decodeFromString(AutomationSpec.serializer(), e.specJson) }.getOrNull()

    suspend fun create(name: String, naturalText: String, spec: AutomationSpec): Long {
        val id = dao.insert(AutomationEntity(name = name, naturalText = naturalText, specJson = json.encodeToString(AutomationSpec.serializer(), spec)))
        dao.get(id)?.let(::schedule)
        audit.log("AUTOMATION", "create", "OK", null, "$name :: $naturalText")
        return id
    }

    suspend fun setEnabled(id: Long, enabled: Boolean) {
        val a = dao.get(id) ?: return
        dao.update(a.copy(enabled = enabled))
        if (enabled) schedule(a.copy(enabled = true)) else unschedule(id)
    }

    suspend fun delete(id: Long) { unschedule(id); dao.delete(id) }

    suspend fun rescheduleAll() {
        dao.enabled().forEach(::schedule)
        WorkManager.getInstance(context).enqueueUniquePeriodicWork("nova_new_docs", ExistingPeriodicWorkPolicy.KEEP,
            PeriodicWorkRequestBuilder<NewDocumentWorker>(6, TimeUnit.HOURS).build())
    }

    fun schedule(a: AutomationEntity) {
        val spec = decode(a) ?: return
        val t = spec.trigger as? Trigger.Daily ?: return
        val next = NextRun.after(t, LocalDateTime.now())
        val at = next.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        val am = context.getSystemService(AlarmManager::class.java)
        if (spec.exact && reminders.canExact()) {
            val pi = PendingIntent.getBroadcast(context, (a.id + 50_000).toInt(), Intent(context, AutomationAlarmReceiver::class.java).putExtra("id", a.id),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
        } else {
            WorkManager.getInstance(context).enqueueUniqueWork("automation_${a.id}", ExistingWorkPolicy.REPLACE,
                OneTimeWorkRequestBuilder<AutomationWorker>().setInitialDelay((at - System.currentTimeMillis()).coerceAtLeast(0), TimeUnit.MILLISECONDS)
                    .setInputData(Data.Builder().putLong("id", a.id).build()).build())
        }
    }

    private fun unschedule(id: Long) {
        WorkManager.getInstance(context).cancelUniqueWork("automation_$id")
        PendingIntent.getBroadcast(context, (id + 50_000).toInt(), Intent(context, AutomationAlarmReceiver::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_NO_CREATE)
            ?.let { context.getSystemService(AlarmManager::class.java).cancel(it) }
    }

    fun conditionsMet(c: Conditions, mode: com.nova.ai.data.prefs.OperatingMode, nowMinutes: Int): Boolean {
        if (c.modes.isNotEmpty() && mode !in c.modes) return false
        if (c.startMinutes != null && c.endMinutes != null &&
            !com.nova.ai.notifications.NotificationClassifier.inWindow(nowMinutes, c.startMinutes, c.endMinutes)) return false
        return true
    }

    /** Runs an automation: checks emergency stop + conditions, executes actions through the ToolExecutor. */
    suspend fun run(id: Long, eventRecord: NotificationRecordEntity? = null) {
        val a = dao.get(id) ?: return
        if (!a.enabled) return
        val spec = decode(a) ?: return
        val s = settings.current()
        val runId = dao.insertRun(AutomationRunEntity(automationId = id, status = "RUNNING"))
        if (s.emergencyStopped) { dao.finishRun(runId, "SKIPPED", "emergency stop"); return }
        val now = LocalTime.now()
        if (!conditionsMet(spec.conditions, s.mode, now.hour * 60 + now.minute)) { dao.finishRun(runId, "SKIPPED", "conditions not met"); return }
        val messages = mutableListOf<String>()
        var failed = false
        for (action in spec.actions) {
            val msg = runCatching { runAction(action, spec, eventRecord) }.getOrElse { failed = true; tr("שגיאה: ", "Error: ") + it.message }
            msg?.let(messages::add)
        }
        val summary = messages.joinToString("\n").ifBlank { tr("בוצע", "Done") }
        dao.finishRun(runId, if (failed) "FAILED" else "COMPLETED", summary.take(1000))
        dao.update(a.copy(lastRunAt = System.currentTimeMillis(), lastStatus = if (failed) "FAILED" else "COMPLETED"))
        if (spec.actions.none { it.tool in InternalActions.all }) deliver(a.name, summary)
        if (spec.trigger is Trigger.Daily) schedule(a)
    }

    private suspend fun runAction(action: AutomationAction, spec: AutomationSpec, record: NotificationRecordEntity?): String? = when (action.tool) {
        InternalActions.SPEAK_NOTIFICATION -> record?.let {
            val text = if (it.sensitive) tr("התקבלה הודעה מ${it.title}. התוכן רגיש ולכן לא יוקרא.", "Message from ${it.title}. Content is sensitive and won't be read.")
                else tr("הודעה מ${it.title}: ${it.text}", "Message from ${it.title}: ${it.text}")
            if (!voice.announce(text)) Notifier.show(context, Notifier.CHANNEL_SUGGEST, it.key.hashCode(), it.title, it.text)
            null
        }
        InternalActions.SUGGEST_LIVE -> {
            Notifier.show(context, Notifier.CHANNEL_SUGGEST, 7001, tr("אוזניות חוברו", "Headset connected"),
                tr("להפעיל את NOVA LIVE? הקש כדי להתחיל.", "Start NOVA LIVE? Tap to begin."), "com.nova.ai.action.LIVE")
            null
        }
        InternalActions.NOTIFY -> { deliver("NOVA", action.args["text"]?.toString()?.trim('"') ?: ""); null }
        else -> {
            val r = executor.get().execute(action.tool, action.args, ToolContext(null, RequestOrigin.AUTOMATION,
                tainted = false, preapprovedTools = if (spec.preapproved) spec.actions.map { it.tool }.toSet() else emptySet()))
            if (r.status == ToolStatus.FAILED) throw IllegalStateException(r.message)
            r.message
        }
    }

    private fun deliver(title: String, text: String) {
        if (!voice.announce(text)) Notifier.show(context, Notifier.CHANNEL_REPORTS, title.hashCode(), title, text)
    }

    fun onNotification(r: NotificationRecordEntity) = scope.launch {
        val prio = runCatching { NotificationPriority.valueOf(r.priority) }.getOrDefault(NotificationPriority.NORMAL)
        dao.enabled().forEach { a ->
            val t = decode(a)?.trigger as? Trigger.OnNotification ?: return@forEach
            if (t.importantOnly && prio.ordinal > NotificationPriority.IMPORTANT.ordinal) return@forEach
            if (t.packages.isNotEmpty() && r.packageName !in t.packages) return@forEach
            run(a.id, r)
        }
    }

    fun onHeadsetConnected() = scope.launch {
        dao.enabled().filter { decode(it)?.trigger == Trigger.OnHeadsetConnected }.forEach { run(it.id) }
    }

    suspend fun onNewDocuments(count: Int) {
        if (count <= 0) return
        dao.enabled().filter { decode(it)?.trigger == Trigger.OnNewDocument }.forEach { run(it.id) }
    }
}

@HiltWorker
class AutomationWorker @AssistedInject constructor(
    @Assisted context: Context, @Assisted params: WorkerParameters, private val engine: AutomationEngine,
) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val id = inputData.getLong("id", -1)
        if (id > 0) engine.run(id)
        return Result.success()
    }
}

/** Periodically checks granted document folders for files added since the last check. */
@HiltWorker
class NewDocumentWorker @AssistedInject constructor(
    @Assisted context: Context, @Assisted params: WorkerParameters,
    private val engine: AutomationEngine, private val settings: SettingsRepository, private val saf: com.nova.ai.storage.SafScanner,
) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val prefs = applicationContext.getSharedPreferences("nova_docwatch", Context.MODE_PRIVATE)
        val last = prefs.getLong("last", System.currentTimeMillis())
        val trees = settings.current().let { it.scanTreeUris + listOfNotNull(it.documentsTreeUri.ifBlank { null }) }
        var count = 0
        trees.forEach { t -> runCatching { saf.scan(android.net.Uri.parse(t), 5000) }.getOrNull()?.files?.let { f -> count += f.count { it.modifiedMs > last } } }
        prefs.edit().putLong("last", System.currentTimeMillis()).apply()
        engine.onNewDocuments(count)
        return Result.success()
    }
}

@AndroidEntryPoint
class AutomationAlarmReceiver : BroadcastReceiver() {
    @Inject lateinit var engine: AutomationEngine
    override fun onReceive(context: Context, intent: Intent) {
        val id = intent.getLongExtra("id", -1)
        val p = goAsync()
        CoroutineScope(Dispatchers.IO).launch { try { if (id > 0) engine.run(id) } finally { p.finish() } }
    }
}

@AndroidEntryPoint
class BootReceiver : BroadcastReceiver() {
    @Inject lateinit var engine: AutomationEngine
    @Inject lateinit var reminders: ReminderScheduler
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED && intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        val p = goAsync()
        CoroutineScope(Dispatchers.IO).launch { try { engine.rescheduleAll(); reminders.rearmAll() } finally { p.finish() } }
    }
}

@AndroidEntryPoint
class BluetoothReceiver : BroadcastReceiver() {
    @Inject lateinit var engine: AutomationEngine
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != android.bluetooth.BluetoothDevice.ACTION_ACL_CONNECTED) return
        // Only audio devices (headsets, earbuds, car kits) — not watches, keyboards or phones.
        if (androidx.core.content.ContextCompat.checkSelfPermission(context, android.Manifest.permission.BLUETOOTH_CONNECT) != android.content.pm.PackageManager.PERMISSION_GRANTED) return
        val device = androidx.core.content.IntentCompat.getParcelableExtra(intent, android.bluetooth.BluetoothDevice.EXTRA_DEVICE, android.bluetooth.BluetoothDevice::class.java)
        val isAudio = try { device?.bluetoothClass?.majorDeviceClass == android.bluetooth.BluetoothClass.Device.Major.AUDIO_VIDEO } catch (_: SecurityException) { false }
        if (isAudio) engine.onHeadsetConnected()
    }
}
