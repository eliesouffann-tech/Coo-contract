package com.nova.ai.tools

import android.Manifest
import com.nova.ai.calendar.CalendarRepository
import com.nova.ai.calendar.Conflicts
import com.nova.ai.calendar.ReminderScheduler
import com.nova.ai.contacts.ContactsRepository
import com.nova.ai.core.HebrewTimeParser
import com.nova.ai.core.tr
import com.nova.ai.data.db.NotificationDao
import com.nova.ai.security.RiskLevel
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val zone get() = ZoneId.systemDefault()
private fun LocalDateTime.ms() = atZone(zone).toInstant().toEpochMilli()
private val timeFmt = DateTimeFormatter.ofPattern("HH:mm")
private val dayFmt = DateTimeFormatter.ofPattern("dd/MM HH:mm")

/** Accepts ISO-8601 ("2026-12-10T14:00") or natural Hebrew ("מחר ב-9"). */
internal fun parseWhen(s: String?): LocalDateTime? {
    if (s == null) return null
    runCatching { return LocalDateTime.parse(s.removeSuffix("Z").take(19)) }
    return HebrewTimeParser().parse(s)?.dateTime
}

class GetCalendarEventsTool(private val cal: CalendarRepository) : NovaTool() {
    override val name = "get_calendar_events"
    override val description = "List calendar events in a date range (default: today)."
    override val agent = AgentId.CALENDAR
    override val risk = RiskLevel.READ_ONLY
    override val permissions = listOf(Manifest.permission.READ_CALENDAR)
    override val schema = schema { string("from", "ISO date-time or natural text; default start of today"); integer("days", "Number of days, default 1") }
    override suspend fun execute(args: JsonObject, ctx: ToolContext): ToolResult {
        val from = parseWhen(args.string("from"))?.toLocalDate()?.atStartOfDay() ?: LocalDate.now().atStartOfDay()
        val to = from.plusDays((args.int("days") ?: 1).coerceIn(1, 31).toLong())
        val ev = cal.events(from.ms(), to.ms())
        val msg = if (ev.isEmpty()) tr("אין אירועים ביומן בטווח הזה.", "No events in that range.")
            else ev.joinToString("\n") { "• ${java.time.Instant.ofEpochMilli(it.begin).atZone(zone).format(dayFmt)} ${it.title}" }
        return ToolResult.success(msg, buildJsonArray { ev.forEach { e -> add(buildJsonObject {
            put("title", e.title); put("begin", e.begin); put("end", e.end); put("all_day", e.allDay); e.location?.let { put("location", it) }
        }) } }, untrusted = true)
    }
}

class CreateCalendarEventTool(private val cal: CalendarRepository) : NovaTool() {
    override val name = "create_calendar_event"
    override val description = "Create a calendar event/meeting. Detects conflicts. Supports recurrence (RRULE, e.g. FREQ=WEEKLY;BYDAY=SU). Adding attendees sends external invitations and requires explicit approval."
    override val agent = AgentId.CALENDAR
    override val risk = RiskLevel.MEDIUM
    override val permissions = listOf(Manifest.permission.READ_CALENDAR, Manifest.permission.WRITE_CALENDAR)
    override val schema = schema {
        string("title", "Event title", req = true); string("start", "ISO-8601 local date-time or Hebrew natural time", req = true)
        integer("duration_minutes", "Default 60"); string("location", "Location"); string("description", "Notes")
        string("recurrence_rule", "RFC5545 RRULE without 'RRULE:' prefix"); integer("reminder_minutes", "Alert minutes before, default 15")
        stringArray("attendee_emails", "Invite these people (external invitation)")
    }
    override fun validate(args: JsonObject): String? {
        if (parseWhen(args.string("start")) == null) return "cannot parse start time"
        args.string("recurrence_rule")?.let { if (!Regex("^FREQ=(DAILY|WEEKLY|MONTHLY|YEARLY)(;[A-Z]+=[A-Z0-9,+-]+)*$").matches(it)) return "invalid RRULE" }
        return null
    }
    override suspend fun describeForApproval(args: JsonObject): String {
        val start = parseWhen(args.string("start"))!!
        val inv = args.stringList("attendee_emails")
        return tr("אירוע: ${args.string("title")}\nמועד: ${start.format(dayFmt)}", "Event: ${args.string("title")}\nWhen: ${start.format(dayFmt)}") +
            (if (inv.isNotEmpty()) tr("\nתישלח הזמנה אל: ", "\nInvitation to: ") + inv.joinToString() else "")
    }
    override suspend fun execute(args: JsonObject, ctx: ToolContext): ToolResult {
        val start = parseWhen(args.string("start"))!!
        val end = start.plusMinutes((args.int("duration_minutes") ?: 60).toLong())
        val conflicts = runCatching { Conflicts.find(start.ms(), end.ms(), cal.events(start.minusHours(12).ms(), end.plusHours(12).ms())) }.getOrDefault(emptyList())
        val id = cal.createEvent(args.string("title")!!, start.ms(), end.ms(), args.string("description"), args.string("location"),
            args.string("recurrence_rule"), args.int("reminder_minutes") ?: 15, args.stringList("attendee_emails"))
        val warn = if (conflicts.isNotEmpty()) tr(" שים לב: יש התנגשות עם ", " Note: conflicts with ") + conflicts.joinToString { it.title } + "." else ""
        return ToolResult.success(tr("האירוע \"${args.string("title")}\" נוסף ליומן ל-${start.format(dayFmt)}.", "\"${args.string("title")}\" added for ${start.format(dayFmt)}.") + warn,
            buildJsonObject { put("event_id", id); put("conflicts", conflicts.size) })
    }
}

class CreateReminderTool(private val scheduler: ReminderScheduler) : NovaTool() {
    override val name = "create_reminder"
    override val description = "Create a reminder notification (also spoken in NOVA LIVE). Exact if the user granted exact alarms, otherwise approximate."
    override val agent = AgentId.CALENDAR
    override val risk = RiskLevel.MEDIUM
    override val schema = schema { string("text", "What to remind", req = true); string("when", "ISO-8601 local date-time or Hebrew natural time ('בעוד עשר דקות', 'מחר ב-9')", req = true) }
    override fun validate(args: JsonObject) = parseWhen(args.string("when"))?.let { if (it.isBefore(LocalDateTime.now().minusMinutes(1))) "time is in the past" else null } ?: "cannot parse time"
    override suspend fun execute(args: JsonObject, ctx: ToolContext): ToolResult {
        val at = parseWhen(args.string("when"))!!
        val r = scheduler.schedule(args.string("text")!!, at.ms())
        val note = if (r.exact) "" else tr(" (זמן משוער — לא ניתנה הרשאת תזמון מדויק)", " (approximate — exact alarms not granted)")
        return ToolResult.success(tr("אזכיר לך ב-${at.format(if (at.toLocalDate() == LocalDate.now()) timeFmt else dayFmt)}: ${args.string("text")}", "I'll remind you at ${at.format(dayFmt)}: ${args.string("text")}") + note,
            buildJsonObject { put("reminder_id", r.id); put("exact", r.exact) })
    }
}

class GenerateDailySummaryTool(
    private val cal: CalendarRepository, private val notifications: NotificationDao, private val contacts: ContactsRepository,
) : NovaTool() {
    override val name = "generate_daily_summary"
    override val description = "Build today's summary: calendar events, missed calls, unread/unanswered messages."
    override val agent = AgentId.CALENDAR
    override val risk = RiskLevel.READ_ONLY
    override val schema = schema { boolean("unanswered_only", "Only messages and calls not answered") }
    override suspend fun execute(args: JsonObject, ctx: ToolContext): ToolResult {
        val start = LocalDate.now().atStartOfDay()
        val parts = mutableListOf<String>()
        if (args.bool("unanswered_only") != true) runCatching { cal.events(LocalDateTime.now().ms(), start.plusDays(1).ms()) }.onSuccess { ev ->
            parts += if (ev.isEmpty()) tr("אין עוד פגישות היום.", "No more meetings today.")
            else tr("נשארו היום ${ev.size} פגישות: ", "${ev.size} meetings left today: ") + ev.joinToString(", ") { "${java.time.Instant.ofEpochMilli(it.begin).atZone(zone).format(timeFmt)} ${it.title}" }
        }.onFailure { parts += tr("אין הרשאת יומן.", "No calendar permission.") }
        runCatching { contacts.missedCalls(start.ms()) }.onSuccess { calls ->
            if (calls.isNotEmpty()) parts += tr("${calls.size} שיחות שלא נענו: ", "${calls.size} missed calls: ") + calls.take(5).joinToString { it.name ?: it.number }
        }
        val msgs = notifications.since(start.ms()).filter { !it.isRead && it.packageName in com.nova.ai.notifications.NotificationClassifier.messagingApps }
        if (msgs.isNotEmpty()) parts += tr("${msgs.size} הודעות שלא נקראו, מאת: ", "${msgs.size} unread messages from: ") + msgs.mapNotNull { it.sender ?: it.title }.distinct().take(6).joinToString()
        if (parts.isEmpty()) parts += tr("אין פריטים פתוחים להיום.", "Nothing open for today.")
        return ToolResult.success(parts.joinToString("\n"), buildJsonArray { parts.forEach { add(JsonPrimitive(it)) } })
    }
}
