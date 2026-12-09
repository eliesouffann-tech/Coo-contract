package com.nova.ai.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.nova.ai.agents.SphereState
import com.nova.ai.core.formatBytes
import com.nova.ai.data.db.TaskStatus
import com.nova.ai.data.prefs.NovaSettings
import com.nova.ai.data.prefs.OperatingMode
import com.nova.ai.ui.Route
import com.nova.ai.ui.components.*
import com.nova.ai.ui.theme.NovaColors
import com.nova.ai.ui.theme.t
import com.nova.ai.ui.vm.DashboardViewModel
import com.nova.ai.ui.vm.MainViewModel
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun sphereLabel(s: SphereState): String = when (s) {
    SphereState.IDLE -> t("מוכנה", "Ready"); SphereState.LISTENING -> t("מקשיבה…", "Listening…"); SphereState.SPEAKING -> t("מדברת", "Speaking")
    SphereState.THINKING -> t("חושבת…", "Thinking…"); SphereState.PLANNING -> t("מתכננת…", "Planning…"); SphereState.EXECUTING -> t("מבצעת…", "Executing…")
    SphereState.WAITING_APPROVAL -> t("ממתינה לאישורך", "Waiting for approval"); SphereState.COMPLETED -> t("הושלם", "Completed")
    SphereState.ERROR -> t("שגיאה", "Error"); SphereState.OFFLINE -> t("לא מקוון — מצב מקומי", "Offline — local mode")
}

@Composable
fun modeLabel(m: OperatingMode) = when (m) {
    OperatingMode.PERSONAL -> t("אישי", "Personal"); OperatingMode.WORK -> t("עבודה", "Work"); OperatingMode.DRIVING -> t("נהיגה", "Driving")
    OperatingMode.FAMILY -> t("משפחה", "Family"); OperatingMode.NIGHT -> t("לילה", "Night"); OperatingMode.CLEANING -> t("ניקוי", "Cleaning")
    OperatingMode.AUTONOMOUS -> t("אוטונומי", "Autonomous"); OperatingMode.PRIVACY -> t("פרטיות", "Privacy")
}

fun time(ms: Long, pattern: String = "dd/MM HH:mm"): String = SimpleDateFormat(pattern, Locale.getDefault()).format(Date(ms))

/** Main screen: animated sphere, greeting, voice button, quick actions and the last answer. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(vm: MainViewModel, s: NovaSettings, openMenu: () -> Unit, nav: (Route) -> Unit) {
    val state by vm.agentState.state.collectAsState()
    val detail by vm.agentState.detail.collectAsState()
    val level by vm.agentState.audioLevel.collectAsState()
    val partial by vm.agentState.partialTranscript.collectAsState()
    val reply by vm.lastReply.collectAsState()
    val busy by vm.busy.collectAsState()
    val voiceError by vm.voiceError.collectAsState()
    val online by vm.online.collectAsState()
    val liveState by vm.live.state.collectAsState()
    val shown = if (!online && state == SphereState.IDLE) SphereState.OFFLINE else state
    NovaBackground {
        Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().padding(horizontal = 20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = openMenu, modifier = Modifier.testTag("menu")) { Icon(Icons.Filled.Menu, t("תפריט", "Menu")) }
                Spacer(Modifier.weight(1f))
                Pill(modeLabel(s.mode), NovaColors.Purple)
                Spacer(Modifier.width(8.dp))
                IconButton(onClick = { vm.emergencyStop() }) { Icon(Icons.Filled.StopCircle, t("עצירת חירום", "Emergency stop"), tint = NovaColors.Danger) }
            }
            if (s.emergencyStopped) {
                GlassCard(accent = true) {
                    Body(t("עצירת חירום פעילה — כל הפעולות שאינן קריאה בלבד חסומות.", "Emergency stop active — all non-read-only actions are blocked."))
                    SecondaryButton(t("שחרר עצירה", "Release stop"), { vm.clearEmergency() })
                }
            }
            Spacer(Modifier.height(8.dp))
            Text(t("שלום ${s.userName}, אני כאן בשבילך.", "Hello ${s.userName}, I'm here for you."), style = MaterialTheme.typography.headlineSmall, textAlign = TextAlign.Center)
            Muted(t("מה תרצה שאעשה היום?", "What would you like me to do today?"))
            Box(Modifier.fillMaxWidth().weight(1f).clickable { vm.listen() }, contentAlignment = Alignment.Center) {
                NovaSphere(shown, level, Modifier.fillMaxSize(), sphereLabel(shown))
            }
            Text(sphereLabel(shown), color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.titleMedium)
            if (detail.isNotBlank()) Muted(detail, 2)
            Waveform(level, state == SphereState.LISTENING || state == SphereState.SPEAKING)
            AnimatedVisibility(partial.isNotBlank() && state == SphereState.LISTENING) { Body("“$partial”") }
            voiceError?.let { Muted(it) }
            if (reply.isNotBlank()) GlassCard(Modifier.heightIn(max = 180.dp)) {
                Column(Modifier.verticalScroll(rememberScrollState())) { Body(reply) }
            }
            Spacer(Modifier.height(10.dp))
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                AssistChip(onClick = { vm.send("תעשי לי סדר בכל הטלפון") }, label = { Text(t("תעשי לי סדר בטלפון", "Tidy my phone")) }, leadingIcon = { Icon(Icons.Filled.CleaningServices, null) })
                AssistChip(onClick = { vm.send("מה יש לי היום") }, label = { Text(t("מה יש לי היום", "My day")) }, leadingIcon = { Icon(Icons.Filled.Today, null) })
                AssistChip(onClick = { nav(Route.LIVE) }, label = { Text(if (liveState.running) t("LIVE פעיל", "LIVE on") else "NOVA LIVE") }, leadingIcon = { Icon(Icons.Filled.GraphicEq, null) })
                AssistChip(onClick = { nav(Route.NOTIFICATIONS) }, label = { Text(t("התראות", "Notifications")) }, leadingIcon = { Icon(Icons.Filled.Notifications, null) })
            }
            Spacer(Modifier.height(10.dp))
            Row(Modifier.fillMaxWidth().padding(bottom = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceEvenly) {
                IconButton(onClick = { nav(Route.CHAT) }) { Icon(Icons.Filled.Keyboard, t("הקלדה", "Type")) }
                Box(Modifier.size(76.dp).clip(CircleShape).background(NovaColors.accentBrush).clickable(enabled = vm.speechAvailable()) { vm.listen() }.testTag("mic"), contentAlignment = Alignment.Center) {
                    if (busy) CircularProgressIndicator(color = Color.White, modifier = Modifier.size(28.dp))
                    else Icon(if (state == SphereState.LISTENING) Icons.Filled.Stop else Icons.Filled.Mic, t("דבר", "Speak"), tint = Color.White, modifier = Modifier.size(34.dp))
                }
                IconButton(onClick = { if (state == SphereState.SPEAKING) vm.stopSpeaking() else nav(Route.DASHBOARD) }) {
                    Icon(if (state == SphereState.SPEAKING) Icons.Filled.VolumeOff else Icons.Filled.Dashboard, null)
                }
            }
            if (!vm.speechAvailable()) Muted(t("לא נמצא מנוע זיהוי דיבור במכשיר. התקן/הפעל את Google Speech Services.", "No speech recognizer on this device. Install/enable Google speech services."))
        }
    }
}


/** Text conversation with full history, quick commands and typed input. */
@Composable
fun ChatScreen(vm: MainViewModel, back: () -> Unit) {
    val msgs by vm.transcript.collectAsState()
    val busy by vm.busy.collectAsState()
    var input by remember { mutableStateOf("") }
    val list = rememberLazyListState()
    LaunchedEffect(msgs.size) { if (msgs.isNotEmpty()) list.animateScrollToItem(0) }
    NovaBackground {
        Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().imePadding()) {
            Row(Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = back) { Icon(Icons.Filled.Close, t("סגור", "Close")) }
                Text(t("שיחת טקסט", "Text conversation"), style = MaterialTheme.typography.titleLarge)
            }
            LazyColumn(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 12.dp), state = list, reverseLayout = true, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (busy) item { Muted(t("NOVA חושבת…", "NOVA is thinking…")) }
                items(msgs, key = { it.id }) { m ->
                    val mine = m.role == "user"
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = if (mine) Arrangement.Start else Arrangement.End) {
                        Column(Modifier.widthIn(max = 300.dp).clip(RoundedCornerShape(18.dp))
                            .background(if (mine) NovaColors.Electric.copy(alpha = 0.85f) else MaterialTheme.colorScheme.surfaceVariant).padding(12.dp)) {
                            Text(m.text, color = if (mine) Color.White else MaterialTheme.colorScheme.onSurface)
                            Text(time(m.timestamp, "HH:mm"), style = MaterialTheme.typography.labelSmall, color = if (mine) Color.White.copy(alpha = .7f) else MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
                if (msgs.isEmpty() && !busy) item { EmptyState(t("כתוב לי כל בקשה — למשל \"תתקשרי לאמא\" או \"תסכמי לי את ההודעות\".", "Ask anything — e.g. \"call mom\" or \"summarize my messages\".")) }
            }
            Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(input, { input = it }, Modifier.weight(1f).testTag("chatInput"), placeholder = { Text(t("כתוב ל-NOVA…", "Message NOVA…")) }, maxLines = 4, shape = RoundedCornerShape(18.dp))
                Spacer(Modifier.width(8.dp))
                FilledIconButton(onClick = { vm.send(input); input = "" }, enabled = input.isNotBlank() && !busy, modifier = Modifier.testTag("send")) {
                    Icon(Icons.AutoMirrored.Filled.Send, t("שלח", "Send"))
                }
                IconButton(onClick = { vm.listen() }) { Icon(Icons.Filled.Mic, t("דבר", "Speak")) }
            }
        }
    }
}

/** Personal dashboard with real counts from tasks, notifications, calendar, storage and gallery analyses. */
@Composable
fun DashboardScreen(vm: DashboardViewModel, s: NovaSettings, back: () -> Unit, nav: (Route) -> Unit) {
    val active by vm.active.collectAsState()
    val notifs by vm.notifs.collectAsState()
    val today by vm.today.collectAsState()
    val reminders by vm.pendingReminders.collectAsState()
    val report by vm.storage.report.collectAsState()
    val gallery by vm.gallery.report.collectAsState()
    val msg by vm.message.collectAsState()
    LaunchedEffect(Unit) { vm.refresh() }
    val (total, free) = remember { vm.volume() }
    NovaScreen(t("לוח בקרה", "Dashboard"), back) {
        item { Text(t("${s.userName}, הנה התמונה המלאה", "${s.userName}, here's your overview"), style = MaterialTheme.typography.headlineSmall) }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                StatTile(t("משימות פעילות", "Active tasks"), active.size.toString(), Modifier.weight(1f).clickable { nav(Route.TASKS) }, Icons.Filled.PendingActions)
                StatTile(t("התראות לא נקראו", "Unread notifications"), notifs.count { !it.isRead }.toString(), Modifier.weight(1f).clickable { nav(Route.NOTIFICATIONS) }, Icons.Filled.Notifications)
            }
        }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                StatTile(t("פגישות היום", "Events today"), today?.size?.toString() ?: "—", Modifier.weight(1f).clickable { nav(Route.CALENDAR) }, Icons.Filled.CalendarMonth)
                StatTile(t("תזכורות", "Reminders"), reminders.size.toString(), Modifier.weight(1f).clickable { nav(Route.CALENDAR) }, Icons.Filled.Alarm)
            }
        }
        item {
            GlassCard(onClick = { nav(Route.STORAGE) }) {
                Body(t("אחסון", "Storage"))
                if (total > 0) {
                    LinearProgressIndicator(progress = { (total - free).toFloat() / total }, Modifier.fillMaxWidth())
                    Muted(t("פנוי ${formatBytes(free)} מתוך ${formatBytes(total)}", "${formatBytes(free)} free of ${formatBytes(total)}"))
                }
                report?.let { Muted(t("חיסכון אפשרי לפי הסריקה האחרונה: ${formatBytes(it.potentialSavingsBytes)}", "Potential savings (last scan): ${formatBytes(it.potentialSavingsBytes)}")) }
                    ?: Muted(t("טרם בוצעה סריקה.", "No scan yet."))
                gallery?.let { Muted(t("גלריה: ${it.photos} תמונות, ${it.exactDuplicates.size} קבוצות כפולות, ${it.similarGroups.size} קבוצות דומות", "Gallery: ${it.photos} photos, ${it.exactDuplicates.size} duplicate groups, ${it.similarGroups.size} similar groups")) }
            }
        }
        item {
            GlassCard {
                Body(t("היום ביומן", "Today"))
                when {
                    today == null -> Muted(t("אין הרשאת יומן.", "No calendar permission."))
                    today!!.isEmpty() -> Muted(t("אין אירועים היום.", "No events today."))
                    else -> today!!.take(5).forEach { Muted("${time(it.begin, "HH:mm")}  ${it.title}") }
                }
            }
        }
        item {
            GlassCard {
                Body(t("התראות אחרונות", "Recent notifications"))
                if (notifs.isEmpty()) Muted(t("אין התראות (או שגישת התראות לא הופעלה).", "None (or notification access is off)."))
                notifs.take(4).forEach { Muted("${it.appLabel}: ${it.title}", 1) }
            }
        }
        item { GradientButton(t("סיכום יומי עכשיו", "Daily summary now"), { vm.dailySummary() }, Modifier.fillMaxWidth(), icon = Icons.Filled.Summarize) }
        msg?.let { item { GlassCard { Body(it) } } }
        if (active.isNotEmpty()) item {
            GlassCard(onClick = { nav(Route.TASKS) }) {
                Body(t("רץ כעת", "Running now"))
                active.take(3).forEach { Muted("• ${it.title} — ${taskStatusLabel(it.status)}", 1) }
            }
        }
    }
}

@Composable
fun taskStatusLabel(s: TaskStatus) = when (s) {
    TaskStatus.PENDING -> t("ממתינה", "Pending"); TaskStatus.PLANNING -> t("בתכנון", "Planning"); TaskStatus.RUNNING -> t("רצה", "Running")
    TaskStatus.WAITING_APPROVAL -> t("ממתינה לאישור", "Waiting approval"); TaskStatus.COMPLETED -> t("הושלמה", "Completed")
    TaskStatus.FAILED -> t("נכשלה", "Failed"); TaskStatus.CANCELLED -> t("בוטלה", "Cancelled")
}
