package com.nova.ai.ui.screens

import android.app.Activity
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.nova.ai.agents.SphereState
import com.nova.ai.data.db.NotificationRecordEntity
import com.nova.ai.data.prefs.NotificationPriority
import com.nova.ai.data.prefs.NovaSettings
import com.nova.ai.email.EmailAccount
import com.nova.ai.ui.Route
import com.nova.ai.ui.components.*
import com.nova.ai.ui.theme.NovaColors
import com.nova.ai.ui.theme.t
import com.nova.ai.ui.vm.*
import com.nova.ai.voice.LiveSession

@Composable
fun priorityLabel(p: NotificationPriority) = when (p) {
    NotificationPriority.URGENT -> t("דחוף", "Urgent"); NotificationPriority.IMPORTANT -> t("חשוב", "Important")
    NotificationPriority.NORMAL -> t("רגיל", "Normal"); NotificationPriority.SILENT -> t("שקט", "Silent"); NotificationPriority.IGNORED -> t("מתעלם", "Ignored")
}
fun priorityColor(p: NotificationPriority) = when (p) {
    NotificationPriority.URGENT -> NovaColors.Danger; NotificationPriority.IMPORTANT -> NovaColors.Warning
    NotificationPriority.NORMAL -> NovaColors.Electric; else -> NovaColors.TextMid
}

/** NOVA LIVE control screen: real service state, Bluetooth route, pause/resume/stop, last heard / spoken. */
@Composable
fun LiveScreen(vm: MainViewModel, s: NovaSettings, back: () -> Unit, nav: (Route) -> Unit) {
    val ctx = LocalContext.current
    val live by vm.live.state.collectAsState()
    val state by vm.agentState.state.collectAsState()
    val level by vm.agentState.audioLevel.collectAsState()
    NovaScreen("NOVA LIVE", back) {
        item {
            Box(Modifier.fillMaxWidth().height(260.dp), contentAlignment = Alignment.Center) {
                NovaSphere(if (live.running) state else SphereState.IDLE, level, Modifier.fillMaxSize(), sphereLabel(state))
            }
        }
        item { Waveform(level, live.running && !live.paused) }
        item {
            GlassCard(accent = live.running) {
                Body(when { !live.running -> t("כבוי", "Off"); live.paused -> t("מושהה: ${live.pauseReason ?: ""}", "Paused: ${live.pauseReason ?: ""}"); else -> t("פעיל — מקשיבה ברציפות", "Active — listening continuously") })
                Muted(if (live.bluetooth) t("מיקרופון ושמע דרך אוזניות בלוטות'", "Mic & audio via Bluetooth headset") else t("מיקרופון הטלפון", "Phone microphone"))
                if (live.lastHeard.isNotBlank()) Muted(t("שמעתי: ", "Heard: ") + live.lastHeard)
                if (live.lastSpoken.isNotBlank()) Muted(t("אמרתי: ", "Said: ") + live.lastSpoken, 3)
            }
        }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                if (!live.running) GradientButton(t("הפעל NOVA LIVE", "Start NOVA LIVE"), { LiveSession.start(ctx) }, Modifier.weight(1f), icon = Icons.Filled.PlayArrow)
                else {
                    SecondaryButton(if (live.paused) t("המשך", "Resume") else t("השהה", "Pause"), {
                        ctx.startService(android.content.Intent(ctx, com.nova.ai.voice.NovaLiveService::class.java).setAction(if (live.paused) LiveSession.ACTION_RESUME else LiveSession.ACTION_PAUSE))
                    }, Modifier.weight(1f))
                    GradientButton(t("עצור", "Stop"), { LiveSession.stop(ctx) }, Modifier.weight(1f), icon = Icons.Filled.Stop)
                }
            }
        }
        item {
            GlassCard {
                Body(t("איך זה עובד", "How it works"))
                Muted(t("• NOVA LIVE רץ כשירות חזית עם התראה קבועה; Android מציג גם את סמל המיקרופון.\n• בזמן שיחת טלפון ההאזנה נעצרת וחוזרת אחריה (אם הופעל).\n• כפתור האוזניות משהה/ממשיך.\n• הודעות חשובות מוקראות לפי מצב ההפעלה — קודים וסיסמאות לא מוקראים.\n• אמור \"עצרי\" או \"תפסיקי להקשיב\" כדי לסיים.",
                    "• Runs as a foreground service with a persistent notification; Android also shows the mic indicator.\n• Pauses during phone calls and resumes after (if enabled).\n• Headset button pauses/resumes.\n• Important messages are announced per mode — codes and passwords are never read.\n• Say \"stop listening\" to end."))
                LimitationNote(t("האזנה כשהמסך כבוי אפשרית רק כשהשירות הופעל בזמן ש-NOVA הייתה פתוחה. Android לא מתיר להתחיל האזנה מהרקע. שיחה קולית רציפה מבוססת זיהוי דיבור של המכשיר ו-TTS, לא סטרימינג אודיו-לאודיו בזמן אמת.",
                    "Screen-off listening works only if LIVE was started while NOVA was open — Android forbids starting the mic from background. Conversation uses device STT + TTS, not realtime speech-to-speech streaming."))
                SecondaryButton(t("הגדרות שמע ובלוטות'", "Audio & Bluetooth settings"), { nav(Route.AUDIO) })
            }
        }
    }
}

@Composable
private fun NotificationCard(n: NotificationRecordEntity, vm: NotificationsViewModel, privacy: Boolean) {
    var replying by remember { mutableStateOf(false) }
    var text by remember { mutableStateOf("") }
    val p = runCatching { NotificationPriority.valueOf(n.priority) }.getOrDefault(NotificationPriority.NORMAL)
    GlassCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Pill(priorityLabel(p), priorityColor(p)); Spacer(Modifier.width(8.dp))
            Muted("${n.appLabel} · ${time(n.postedAt)}", 1)
            Spacer(Modifier.weight(1f))
            if (!n.isRead) Icon(Icons.Filled.FiberManualRecord, t("לא נקרא", "Unread"), tint = NovaColors.Cyan, modifier = Modifier.size(10.dp))
        }
        Body(n.title, maxLines = 1)
        Muted(when { n.sensitive -> t("[תוכן רגיש מוסתר]", "[sensitive content hidden]"); privacy -> t("[מצב פרטיות — תוכן מוסתר]", "[privacy mode — hidden]"); else -> n.text }, 4)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (!n.removed && vm.canReply(n.key)) TextButton({ replying = !replying }) { Text(t("השב", "Reply")) }
            if (!n.removed) TextButton({ vm.open(n.key) }) { Text(t("פתח", "Open")) }
            if (!n.isRead) TextButton({ vm.markRead(n.key) }) { Text(t("סמן כנקרא", "Mark read")) }
        }
        if (n.removed) Muted(t("ההתראה כבר הוסרה — אי אפשר להשיב ממנה.", "Notification dismissed — reply no longer possible."))
        if (replying) {
            OutlinedTextField(text, { text = it }, Modifier.fillMaxWidth(), placeholder = { Text(t("תשובה…", "Reply…")) })
            GradientButton(t("שלח תשובה (דורש אישור)", "Send reply (needs approval)"), { vm.reply(n.key, text); replying = false; text = "" }, Modifier.fillMaxWidth(), enabled = text.isNotBlank())
        }
    }
}

@Composable
fun NotificationsScreen(vm: NotificationsViewModel, s: NovaSettings, back: () -> Unit, openListenerSettings: () -> Unit) {
    val all by vm.all.collectAsState()
    val connected by vm.connected.collectAsState()
    val msg by vm.message.collectAsState()
    var filter by remember { mutableStateOf<NotificationPriority?>(null) }
    val privacy = s.mode == com.nova.ai.data.prefs.OperatingMode.PRIVACY
    NovaScreen(t("מרכז התראות", "Notification center"), back, actions = { IconButton({ vm.clearHistory() }) { Icon(Icons.Filled.DeleteSweep, t("נקה היסטוריה", "Clear history")) } }) {
        if (!connected) item {
            GlassCard(accent = true) {
                Body(t("גישת התראות כבויה", "Notification access is off"))
                Muted(t("כדי לקרוא ולהשיב להודעות, אפשר ל-NOVA גישה להתראות בהגדרות המערכת.", "Allow NOVA notification access in system settings to read and reply."))
                GradientButton(t("פתח הגדרות", "Open settings"), openListenerSettings)
            }
        }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                FilterChip(filter == null, { filter = null }, { Text(t("הכל", "All")) })
                listOf(NotificationPriority.URGENT, NotificationPriority.IMPORTANT, NotificationPriority.NORMAL, NotificationPriority.SILENT).forEach { p ->
                    FilterChip(filter == p, { filter = p }, { Text(priorityLabel(p)) })
                }
            }
        }
        msg?.let { item { GlassCard { Body(it) } } }
        val shown = all.filter { filter == null || it.priority == filter!!.name }.filter { it.priority != NotificationPriority.IGNORED.name || filter == NotificationPriority.IGNORED }
        if (shown.isEmpty()) item { EmptyState(t("אין התראות להצגה.", "No notifications.")) }
        items(shown, key = { it.key }) { NotificationCard(it, vm, privacy) }
    }
}

/** WhatsApp through its notifications only (no private database access, no full history). */
@Composable
fun WhatsAppScreen(vm: NotificationsViewModel, s: NovaSettings, back: () -> Unit, openListenerSettings: () -> Unit) {
    val list by vm.whatsapp.collectAsState()
    val connected by vm.connected.collectAsState()
    val msg by vm.message.collectAsState()
    val byChat = list.groupBy { it.conversationTitle ?: it.sender ?: it.title }
    NovaScreen(t("עוזר וואטסאפ", "WhatsApp assistant"), back) {
        item {
            LimitationNote(t("NOVA רואה רק הודעות שהגיעו כהתראה מאז שהופעלה גישת ההתראות. אין גישה למאגר ההודעות הפרטי של וואטסאפ או להיסטוריית צ'אטים מלאה. תשובה נשלחת דרך כפתור \"השב\" של ההתראה; NOVA מדווחת \"נשלח\" רק אם וואטסאפ אישרה זאת, אחרת \"הוגש\".",
                "NOVA sees only messages that arrived as notifications since access was granted — no access to WhatsApp's private database or full history. Replies use the notification's reply action; NOVA reports \"sent\" only when WhatsApp confirms, otherwise \"submitted\"."))
        }
        if (!connected) item { GradientButton(t("אפשר גישת התראות", "Enable notification access"), openListenerSettings, Modifier.fillMaxWidth()) }
        msg?.let { item { GlassCard { Body(it) } } }
        if (byChat.isEmpty()) item { EmptyState(t("לא התקבלו הודעות וואטסאפ עדיין.", "No WhatsApp messages received yet.")) }
        byChat.forEach { (chat, msgs) ->
            item(key = "chat_$chat") { SectionTitle("$chat (${msgs.size})") }
            items(msgs.take(5), key = { it.key }) { NotificationCard(it, vm, s.mode == com.nova.ai.data.prefs.OperatingMode.PRIVACY) }
        }
    }
}

@Composable
fun EmailScreen(vm: EmailViewModel, back: () -> Unit) {
    val ctx = LocalContext.current
    val emails by vm.emails.collectAsState()
    val detail by vm.detail.collectAsState()
    val connected by vm.connected.collectAsState()
    val loading by vm.loading.collectAsState()
    val msg by vm.message.collectAsState()
    val s by vm.settings.settings.collectAsState(initial = null)
    var query by remember { mutableStateOf("") }
    var importantOnly by remember { mutableStateOf(false) }
    var compose by remember { mutableStateOf(false) }
    var to by remember { mutableStateOf("") }; var subject by remember { mutableStateOf("") }; var body by remember { mutableStateOf("") }
    var msClient by remember(s?.msClientId) { mutableStateOf(s?.msClientId.orEmpty()) }
    var replyText by remember { mutableStateOf("") }
    LaunchedEffect(Unit) { vm.refreshConnections() }
    NovaScreen(t("דואר אלקטרוני", "Email"), back, actions = { IconButton({ compose = !compose }) { Icon(Icons.Filled.Edit, t("מייל חדש", "Compose")) } }) {
        item {
            GlassCard {
                Body(t("חשבונות", "Accounts"))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Body("Gmail: " + if (EmailAccount.GMAIL in connected) t("מחובר ✓", "connected ✓") else t("לא מחובר", "not connected"))
                    Spacer(Modifier.weight(1f))
                    if (EmailAccount.GMAIL !in connected) TextButton({ vm.connectGoogle() }) { Text(t("חבר", "Connect")) }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Body("Outlook: " + if (EmailAccount.OUTLOOK in connected) t("מחובר ✓", "connected ✓") else t("לא מחובר", "not connected"))
                    Spacer(Modifier.weight(1f))
                    if (EmailAccount.OUTLOOK in connected) TextButton({ vm.disconnectMicrosoft() }) { Text(t("נתק", "Disconnect")) }
                }
                if (EmailAccount.OUTLOOK !in connected) {
                    OutlinedTextField(msClient, { msClient = it }, Modifier.fillMaxWidth(), label = { Text("Microsoft Entra Client ID") }, singleLine = true)
                    SecondaryButton(t("התחבר ל-Outlook", "Sign in to Outlook"), { (ctx as? Activity)?.let { vm.connectMicrosoft(it, msClient, s?.msTenant ?: "common") } }, enabled = msClient.isNotBlank())
                }
                LimitationNote(t("Gmail דורש OAuth client מסוג Android בפרויקט Google Cloud (עם ה-SHA-1 של חתימת האפליקציה). Outlook דורש רישום אפליקציה ב-Microsoft Entra עם Redirect URI: com.nova.ai://oauth/microsoft. אסימונים נשמרים מוצפנים במכשיר.",
                    "Gmail needs an Android OAuth client in Google Cloud (with the app's signing SHA-1). Outlook needs a Microsoft Entra app with redirect URI com.nova.ai://oauth/microsoft. Tokens are stored encrypted on-device."))
            }
        }
        if (compose) item {
            GlassCard(accent = true) {
                OutlinedTextField(to, { to = it }, Modifier.fillMaxWidth(), label = { Text(t("אל", "To")) }, singleLine = true)
                OutlinedTextField(subject, { subject = it }, Modifier.fillMaxWidth(), label = { Text(t("נושא", "Subject")) }, singleLine = true)
                OutlinedTextField(body, { body = it }, Modifier.fillMaxWidth().heightIn(min = 120.dp), label = { Text(t("תוכן", "Body")) })
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SecondaryButton(t("שמור טיוטה", "Save draft"), { vm.draft(to, subject, body) }, Modifier.weight(1f), enabled = to.contains('@'))
                    GradientButton(t("שלח (דורש אישור)", "Send (approval)"), { vm.send(to, subject, body, null) }, Modifier.weight(1f), enabled = to.contains('@') && body.isNotBlank())
                }
            }
        }
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(query, { query = it }, Modifier.weight(1f), placeholder = { Text(t("חיפוש במייל", "Search mail")) }, singleLine = true)
                IconButton({ vm.search(query, importantOnly) }) { Icon(Icons.Filled.Search, t("חפש", "Search")) }
            }
            ToggleRow(t("רק חשובים", "Important only"), checked = importantOnly) { importantOnly = it; vm.search(query, it) }
        }
        msg?.let { item { GlassCard { Body(it) } } }
        if (loading) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
        detail?.let { d ->
            item {
                GlassCard(accent = true) {
                    Row { Body(d.summary.subject, maxLines = 2); Spacer(Modifier.weight(1f)); IconButton({ vm.closeDetail() }) { Icon(Icons.Filled.Close, t("סגור", "Close")) } }
                    Muted("${d.summary.from} · ${time(d.summary.dateMs)}")
                    Body(d.body.take(4000))
                    if (d.attachments.isNotEmpty()) {
                        Muted(t("קבצים מצורפים: ", "Attachments: ") + d.attachments.joinToString { it.name })
                        SecondaryButton(t("שמור קבצים מצורפים למסמכים", "Save attachments to Documents"), { vm.saveAttachments(d.summary) })
                    }
                    OutlinedTextField(replyText, { replyText = it }, Modifier.fillMaxWidth(), placeholder = { Text(t("תשובה…", "Reply…")) })
                    GradientButton(t("השב (דורש אישור)", "Reply (approval)"), { vm.reply(d.summary, replyText); replyText = "" }, enabled = replyText.isNotBlank())
                }
            }
        }
        items(emails, key = { it.account.name + it.id }) { e ->
            GlassCard(onClick = { vm.open(e) }) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (e.unread) Icon(Icons.Filled.FiberManualRecord, null, tint = NovaColors.Cyan, modifier = Modifier.size(10.dp))
                    Spacer(Modifier.width(6.dp)); Muted("${e.from} · ${time(e.dateMs)}", 1)
                    Spacer(Modifier.weight(1f)); if (e.hasAttachments) Icon(Icons.Filled.AttachFile, null, Modifier.size(16.dp))
                }
                Body(e.subject, maxLines = 1); Muted(e.snippet, 2)
            }
        }
    }
}

@Composable
fun ContactsScreen(vm: ContactsViewModel, back: () -> Unit) {
    val results by vm.results.collectAsState()
    val missed by vm.missed.collectAsState()
    val msg by vm.message.collectAsState()
    var q by remember { mutableStateOf("") }
    LaunchedEffect(Unit) { vm.search(""); vm.loadMissed() }
    NovaScreen(t("טלפון ואנשי קשר", "Phone & contacts"), back) {
        item {
            OutlinedTextField(q, { q = it; vm.search(it) }, Modifier.fillMaxWidth(), placeholder = { Text(t("חפש איש קשר (גם \"לאייל\", \"Eyal\")", "Search contact")) }, singleLine = true,
                leadingIcon = { Icon(Icons.Filled.Search, null) })
        }
        msg?.let { item { GlassCard { Body(it) } } }
        if (results.size > 1 && q.isNotBlank() && results[0].score - results[1].score < 0.08) item {
            LimitationNote(t("נמצאו כמה אנשי קשר דומים — בחר את הנכון. NOVA לא תחייג למישהו כשהשם לא חד-משמעי.", "Several similar contacts — choose one. NOVA never calls an ambiguous name."))
        }
        items(results, key = { it.contact.id }) { m ->
            GlassCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Body(m.contact.displayName + if (m.contact.starred) " ★" else "")
                        Muted(m.contact.phones.joinToString(" · ") { it.number }, 1)
                    }
                    if (m.contact.phones.isNotEmpty()) IconButton({ vm.call(m.contact.id) }) { Icon(Icons.Filled.Call, t("התקשר", "Call"), tint = NovaColors.Success) }
                }
            }
        }
        item { SectionTitle(t("שיחות שלא נענו (7 ימים)", "Missed calls (7 days)")) }
        when {
            missed == null -> item { Muted(t("אין הרשאה ליומן השיחות.", "No call-log permission.")) }
            missed!!.isEmpty() -> item { Muted(t("אין שיחות שלא נענו.", "No missed calls.")) }
            else -> items(missed!!.take(20)) { c ->
                GlassCard {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) { Body(c.name ?: c.number); Muted(time(c.timestamp)) }
                        IconButton({ vm.callNumber(c.number) }) { Icon(Icons.Filled.Call, t("חזור", "Call back"), tint = NovaColors.Success) }
                    }
                }
            }
        }
    }
}
