package com.nova.ai.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.nova.ai.automation.Trigger
import com.nova.ai.data.db.TaskStatus
import com.nova.ai.memory.MemoryCategory
import com.nova.ai.ui.components.*
import com.nova.ai.ui.theme.LocalAppLanguage
import com.nova.ai.ui.theme.NovaColors
import com.nova.ai.ui.theme.t
import com.nova.ai.ui.vm.*

@Composable
fun CalendarScreen(vm: CalendarViewModel, back: () -> Unit, openExactAlarmSettings: () -> Unit) {
    val events by vm.events.collectAsState()
    val reminders by vm.reminders.collectAsState()
    val msg by vm.message.collectAsState()
    var title by remember { mutableStateOf("") }; var start by remember { mutableStateOf("") }; var dur by remember { mutableStateOf("60") }
    var loc by remember { mutableStateOf("") }; var rrule by remember { mutableStateOf("") }; var attendees by remember { mutableStateOf("") }
    var rText by remember { mutableStateOf("") }; var rWhen by remember { mutableStateOf("") }
    LaunchedEffect(Unit) { vm.load() }
    NovaScreen(t("יומן ותזכורות", "Calendar & reminders"), back) {
        item { SectionTitle(t("7 הימים הקרובים", "Next 7 days")) }
        when {
            events == null -> item { Muted(t("אין הרשאת יומן.", "No calendar permission.")) }
            events!!.isEmpty() -> item { EmptyState(t("אין אירועים.", "No events.")) }
            else -> items(events!!, key = { "ev" + it.eventId + "_" + it.begin }) { e ->
                GlassCard { Body(e.title); Muted(if (e.allDay) time(e.begin, "EEE dd/MM") + t(" · כל היום", " · all day") else "${time(e.begin, "EEE dd/MM HH:mm")}–${time(e.end, "HH:mm")}" + (e.location?.let { " · $it" } ?: "")) }
            }
        }
        item {
            GlassCard(accent = true) {
                Body(t("אירוע חדש", "New event"))
                OutlinedTextField(title, { title = it }, Modifier.fillMaxWidth(), label = { Text(t("כותרת", "Title")) }, singleLine = true)
                OutlinedTextField(start, { start = it }, Modifier.fillMaxWidth(), label = { Text(t("מתי (\"מחר ב-10\" או 2026-12-10T10:00)", "When (\"tomorrow at 10\" or ISO)")) }, singleLine = true)
                OutlinedTextField(dur, { dur = it.filter(Char::isDigit) }, Modifier.fillMaxWidth(), label = { Text(t("משך בדקות", "Duration (min)")) }, singleLine = true)
                OutlinedTextField(loc, { loc = it }, Modifier.fillMaxWidth(), label = { Text(t("מיקום", "Location")) }, singleLine = true)
                OutlinedTextField(rrule, { rrule = it }, Modifier.fillMaxWidth(), label = { Text(t("חזרה (RRULE, למשל FREQ=WEEKLY)", "Recurrence (RRULE)")) }, singleLine = true)
                OutlinedTextField(attendees, { attendees = it }, Modifier.fillMaxWidth(), label = { Text(t("מוזמנים (מיילים) — שליחת הזמנה דורשת אישור", "Attendees (emails) — invitations need approval")) }, singleLine = true)
                GradientButton(t("צור אירוע", "Create event"), { vm.createEvent(title, start, dur.toIntOrNull() ?: 60, loc, rrule, attendees) }, Modifier.fillMaxWidth(), enabled = title.isNotBlank() && start.isNotBlank())
            }
        }
        msg?.let { item { GlassCard { Body(it) } } }
        item { SectionTitle(t("תזכורות", "Reminders")) }
        item {
            GlassCard {
                OutlinedTextField(rText, { rText = it }, Modifier.fillMaxWidth(), label = { Text(t("מה להזכיר", "What")) }, singleLine = true)
                OutlinedTextField(rWhen, { rWhen = it }, Modifier.fillMaxWidth(), label = { Text(t("מתי (\"בעוד עשר דקות\")", "When (\"in 10 minutes\")")) }, singleLine = true)
                GradientButton(t("קבע תזכורת", "Set reminder"), { vm.createReminder(rText, rWhen); rText = ""; rWhen = "" }, Modifier.fillMaxWidth(), enabled = rText.isNotBlank() && rWhen.isNotBlank())
                if (!vm.canExact()) {
                    LimitationNote(t("תזמון מדויק כבוי — תזכורות יופעלו בקירוב (WorkManager, עד כ-15 דק' סטייה).", "Exact alarms off — reminders are approximate (WorkManager, up to ~15 min)."))
                    SecondaryButton(t("אפשר תזמון מדויק", "Allow exact alarms"), openExactAlarmSettings)
                }
            }
        }
        if (reminders.isEmpty()) item { Muted(t("אין תזכורות ממתינות.", "No pending reminders.")) }
        items(reminders, key = { "r" + it.id }) { r ->
            GlassCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) { Body(r.text); Muted(time(r.triggerAt) + if (r.exact) t(" · מדויק", " · exact") else t(" · משוער", " · approximate")) }
                    IconButton({ vm.cancelReminder(r.id) }) { Icon(Icons.Filled.Delete, t("בטל", "Cancel")) }
                }
            }
        }
    }
}

@Composable
fun triggerLabel(tr: Trigger): String = when (tr) {
    is Trigger.Daily -> t("כל יום", "Daily").let { base -> (if (tr.days.isEmpty()) base else t("בימים ", "On days ") + tr.days.joinToString(",")) + " %02d:%02d".format(tr.hour, tr.minute) }
    is Trigger.OnNotification -> if (tr.importantOnly) t("בהגעת הודעה חשובה", "On important message") else t("בהגעת הודעה", "On message")
    Trigger.OnHeadsetConnected -> t("בחיבור אוזניות", "On headset connect")
    Trigger.OnNewDocument -> t("במסמך חדש", "On new document")
}

@Composable
fun AutomationsScreen(vm: AutomationViewModel, back: () -> Unit) {
    val list by vm.automations.collectAsState()
    val runs by vm.runs.collectAsState()
    val msg by vm.message.collectAsState()
    var text by remember { mutableStateOf("") }
    var pre by remember { mutableStateOf(false) }; var exact by remember { mutableStateOf(false) }
    val preview = remember(text) { if (text.length > 8) vm.preview(text) else null }
    NovaScreen(t("בונה אוטומציות", "Automation builder"), back) {
        item {
            GlassCard(accent = true) {
                Body(t("תאר אוטומציה במילים", "Describe an automation"))
                OutlinedTextField(text, { text = it }, Modifier.fillMaxWidth(), placeholder = { Text(t("למשל: בכל יום בשמונה בבוקר תסכמי לי את ההודעות", "e.g. every day at 8 summarize my messages")) })
                preview?.let { p ->
                    Muted(t("טריגר: ", "Trigger: ") + triggerLabel(p.spec.trigger))
                    Muted(t("פעולות: ", "Actions: ") + p.spec.actions.joinToString { it.tool })
                } ?: if (text.length > 8) Muted(t("עדיין לא זוהו טריגר ופעולה.", "Trigger/action not recognized yet.")) else Unit
                ToggleRow(t("מאושרת מראש", "Pre-approved"), t("פעולות בסיכון בינוני ירוצו בלי לשאול. שליחת מייל, שיחות ומחיקות תמיד דורשות אישור.", "Medium-risk actions run without asking. Email, calls and deletions always need approval."), pre) { pre = it }
                ToggleRow(t("תזמון מדויק", "Exact timing"), t("דורש הרשאת תזמון מדויק; אחרת משוער.", "Needs exact-alarm access; otherwise approximate."), exact) { exact = it }
                GradientButton(t("צור אוטומציה", "Create"), { vm.create(text, pre, exact); text = "" }, Modifier.fillMaxWidth(), enabled = preview != null)
            }
        }
        msg?.let { item { GlassCard { Body(it) } } }
        if (list.isEmpty()) item { EmptyState(t("אין אוטומציות עדיין.", "No automations yet.")) }
        items(list, key = { "a" + it.id }) { a ->
            val spec = vm.engine.decode(a)
            GlassCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Body(a.name, maxLines = 2)
                        spec?.let { Muted(triggerLabel(it.trigger) + " · " + it.actions.joinToString { x -> x.tool }) }
                        Muted(a.lastRunAt?.let { t("ריצה אחרונה: ", "Last run: ") + time(it) + " · " + (a.lastStatus ?: "") } ?: t("טרם רצה", "Never ran"))
                    }
                    Switch(a.enabled, { vm.setEnabled(a.id, it) })
                }
                Row { TextButton({ vm.runNow(a.id) }) { Text(t("הרץ עכשיו", "Run now")) }; TextButton({ vm.delete(a.id) }) { Text(t("מחק", "Delete"), color = NovaColors.Danger) } }
            }
        }
        if (runs.isNotEmpty()) {
            item { SectionTitle(t("היסטוריית ריצות", "Run history")) }
            items(runs.take(30), key = { "run" + it.id }) { r -> Muted("${time(r.startedAt)} · #${r.automationId} · ${r.status} ${r.message?.take(80) ?: ""}", 2) }
        }
    }
}

@Composable
fun TasksScreen(vm: TasksViewModel, back: () -> Unit) {
    val active by vm.active.collectAsState()
    val msg by vm.message.collectAsState()
    NovaScreen(t("משימות פעילות", "Active tasks"), back) {
        msg?.let { item { GlassCard { Body(it) } } }
        if (active.isEmpty()) item { EmptyState(t("אין משימות פעילות כרגע.", "No active tasks.")) }
        items(active, key = { it.id }) { task ->
            val steps by vm.steps(task.id).collectAsState(initial = emptyList())
            GlassCard(accent = true) {
                Body(task.title, maxLines = 2)
                Row(verticalAlignment = Alignment.CenterVertically) { Pill(taskStatusLabel(task.status)); Spacer(Modifier.width(8.dp)); Muted(time(task.createdAt)) }
                if (task.status == TaskStatus.RUNNING || task.status == TaskStatus.PLANNING) LinearProgressIndicator(Modifier.fillMaxWidth())
                steps.forEach { Muted("• ${it.toolName}: ${it.status}${it.resultMessage?.let { m -> " — " + m.take(80) } ?: ""}", 2) }
                TextButton({ vm.cancel(task.id) }) { Text(t("בטל משימה", "Cancel task"), color = NovaColors.Danger) }
            }
        }
    }
}

@Composable
fun HistoryScreen(vm: TasksViewModel, back: () -> Unit) {
    val history by vm.history.collectAsState()
    var open by remember { mutableStateOf(-1L) }
    NovaScreen(t("היסטוריית ביצוע", "Execution history"), back) {
        if (history.isEmpty()) item { EmptyState(t("אין היסטוריה עדיין.", "No history yet.")) }
        items(history, key = { it.id }) { task ->
            GlassCard(onClick = { open = if (open == task.id) -1 else task.id }) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Pill(taskStatusLabel(task.status), when (task.status) { TaskStatus.COMPLETED -> NovaColors.Success; TaskStatus.FAILED -> NovaColors.Danger; else -> NovaColors.Electric })
                    Spacer(Modifier.width(8.dp)); Muted(time(task.createdAt) + " · " + task.origin.name.lowercase())
                }
                Body(task.title, maxLines = 2)
                task.resultSummary?.let { Muted(it, if (open == task.id) 20 else 2) }
                if (open == task.id) {
                    val steps by vm.steps(task.id).collectAsState(initial = emptyList())
                    steps.forEach { Muted("${time(it.startedAt, "HH:mm:ss")} ${it.toolName} → ${it.status}${it.resultMessage?.let { m -> ": " + m.take(160) } ?: ""}", 4) }
                }
            }
        }
    }
}

@Composable
fun MemoryScreen(vm: MemoryViewModel, back: () -> Unit) {
    val all by vm.all.collectAsState()
    val msg by vm.message.collectAsState()
    val he = LocalAppLanguage.current == com.nova.ai.core.AppLanguage.HEBREW
    var cat by remember { mutableStateOf(MemoryCategory.PREFERENCE) }
    var key by remember { mutableStateOf("") }; var value by remember { mutableStateOf("") }
    var confirmAll by remember { mutableStateOf(false) }
    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { it?.let(vm::export) }
    NovaScreen(t("זיכרון אישי", "Personal memory"), back, actions = { IconButton({ export.launch("nova_memory.json") }) { Icon(Icons.Filled.Download, t("ייצוא", "Export")) } }) {
        item { Muted(t("כל מה ש-NOVA זוכרת עליך נמצא כאן — ניתן לערוך, לייצא ולמחוק. NOVA לא שומרת סיסמאות או קודים.", "Everything NOVA remembers is here — edit, export or delete. No passwords or codes are stored.")) }
        item {
            GlassCard(accent = true) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    MemoryCategory.all.take(3).forEach { c -> FilterChip(cat == c, { cat = c }, { Text(if (he) MemoryCategory.labelHe(c) else c) }) }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    MemoryCategory.all.drop(3).forEach { c -> FilterChip(cat == c, { cat = c }, { Text(if (he) MemoryCategory.labelHe(c) else c) }) }
                }
                OutlinedTextField(key, { key = it }, Modifier.fillMaxWidth(), label = { Text(t("נושא (למשל: המייל של דני)", "Key")) }, singleLine = true)
                OutlinedTextField(value, { value = it }, Modifier.fillMaxWidth(), label = { Text(t("ערך", "Value")) })
                GradientButton(t("שמור לזיכרון", "Save"), { vm.save(cat, key, value); key = ""; value = "" }, Modifier.fillMaxWidth(), enabled = key.isNotBlank() && value.isNotBlank())
            }
        }
        msg?.let { item { GlassCard { Body(it) } } }
        val grouped = all.groupBy { it.category }
        grouped.forEach { (c, items) ->
            item(key = "h$c") { SectionTitle(if (he) MemoryCategory.labelHe(c) else c) }
            items(items, key = { "m" + it.id }) { m ->
                GlassCard {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) { Body(m.key); Muted(m.value); Muted(t("מקור: ", "Source: ") + m.source + " · " + time(m.updatedAt)) }
                        IconButton({ key = m.key; value = m.value; cat = m.category }) { Icon(Icons.Filled.Edit, t("ערוך", "Edit")) }
                        IconButton({ vm.forget(m.id) }) { Icon(Icons.Filled.Delete, t("מחק", "Delete")) }
                    }
                }
            }
        }
        if (all.isEmpty()) item { EmptyState(t("הזיכרון ריק.", "Memory is empty.")) }
        if (all.isNotEmpty()) item {
            if (!confirmAll) SecondaryButton(t("מחק את כל הזיכרון", "Delete all memory"), { confirmAll = true })
            else Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                GradientButton(t("כן, מחק הכל", "Yes, delete all"), { vm.forgetAll(); confirmAll = false }, Modifier.weight(1f))
                SecondaryButton(t("ביטול", "Cancel"), { confirmAll = false }, Modifier.weight(1f))
            }
        }
    }
}
