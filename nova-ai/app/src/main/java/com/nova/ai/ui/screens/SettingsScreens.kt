package com.nova.ai.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import com.nova.ai.agents.AgentCatalog
import com.nova.ai.agents.SphereState
import com.nova.ai.core.AppLanguage
import com.nova.ai.data.prefs.ApprovalMode
import com.nova.ai.data.prefs.NotificationPriority
import com.nova.ai.data.prefs.NovaSettings
import com.nova.ai.data.prefs.OperatingMode
import com.nova.ai.data.prefs.ProviderId
import com.nova.ai.data.prefs.ThemeMode
import com.nova.ai.security.PermissionCatalog
import com.nova.ai.security.PermissionInfo
import com.nova.ai.ui.components.*
import com.nova.ai.ui.theme.LocalAppLanguage
import com.nova.ai.ui.theme.NovaColors
import com.nova.ai.ui.theme.t
import com.nova.ai.ui.vm.SecurityViewModel
import com.nova.ai.ui.vm.SettingsViewModel

@Composable
fun WelcomeScreen(onDone: (String, AppLanguage) -> Unit, requestBasics: () -> Unit) {
    var name by remember { mutableStateOf("אליהו") }
    var lang by remember { mutableStateOf(AppLanguage.HEBREW) }
    var step by remember { mutableIntStateOf(0) }
    NovaBackground {
        Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(14.dp)) {
            NovaSphere(SphereState.IDLE, 0f, Modifier.fillMaxWidth().height(280.dp))
            Text("NOVA AI", style = MaterialTheme.typography.displaySmall)
            if (step == 0) {
                Text(t("הסוכן האישי שלך לטלפון", "Your personal phone agent"), style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(lang == AppLanguage.HEBREW, { lang = AppLanguage.HEBREW }, { Text("עברית") })
                    FilterChip(lang == AppLanguage.ENGLISH, { lang = AppLanguage.ENGLISH }, { Text("English") })
                }
                OutlinedTextField(name, { name = it }, Modifier.fillMaxWidth(), label = { Text(t("איך לקרוא לך?", "What should I call you?")) }, singleLine = true)
                GradientButton(t("המשך", "Continue"), { step = 1 }, Modifier.fillMaxWidth(), enabled = name.isNotBlank())
            } else {
                GlassCard {
                    Body(t("לפני שמתחילים", "Before we start"))
                    Muted(t("• NOVA מבקשת כל הרשאה רק כשצריך, עם הסבר.\n• פעולות רגישות (שליחה, שיחה, מחיקה) תמיד דורשות את אישורך.\n• מפתחות API נשמרים מוצפנים במכשיר בלבד.\n• עצירת חירום זמינה תמיד במסך הראשי.",
                        "• NOVA asks for each permission only when needed, with an explanation.\n• Sensitive actions (send, call, delete) always need your approval.\n• API keys are encrypted on-device only.\n• Emergency stop is always on the main screen."))
                }
                SecondaryButton(t("אשר הרשאות בסיסיות (מיקרופון, התראות)", "Grant basics (mic, notifications)"), requestBasics, Modifier.fillMaxWidth())
                GradientButton(t("בואו נתחיל", "Let's start"), { onDone(name, lang) }, Modifier.fillMaxWidth())
            }
        }
    }
}

@Composable
fun AgentsScreen(s: NovaSettings, vm: SettingsViewModel, back: () -> Unit) {
    val he = LocalAppLanguage.current == AppLanguage.HEBREW
    NovaScreen(t("ניהול סוכנים", "Agents"), back) {
        item { Muted(t("NOVA CORE מתאמת את כל הסוכנים. סוכן כבוי לא יופעל — גם לא על ידי מודל ה-AI.", "NOVA CORE orchestrates all agents. A disabled agent is never invoked — not even by the AI model.")) }
        items(AgentCatalog.all, key = { it.id.name }) { a ->
            val tools = vm.registry.byAgent(a.id)
            GlassCard {
                ToggleRow("NOVA ${a.id.name}  ·  ${if (he) a.titleHe else a.titleEn}", if (he) a.descriptionHe else a.descriptionEn,
                    checked = a.id.name !in s.disabledAgents, enabled = a.id != com.nova.ai.tools.AgentId.CORE && a.id != com.nova.ai.tools.AgentId.SECURITY) { v -> vm.launch { setAgentEnabled(a.id.name, v) } }
                if (tools.isNotEmpty()) Muted(t("כלים: ", "Tools: ") + tools.joinToString { it.name }, 3)
            }
        }
    }
}

@Composable
fun SecurityScreen(vm: SecurityViewModel, s: NovaSettings, back: () -> Unit, request: (PermissionInfo) -> Unit, emergency: () -> Unit) {
    val audit by vm.audit.collectAsState()
    val tick by vm.tick.collectAsState()
    val he = LocalAppLanguage.current == AppLanguage.HEBREW
    val scope = rememberCoroutineScope()
    NovaScreen(t("אבטחה והרשאות", "Security & permissions"), back, actions = { IconButton({ vm.refresh() }) { Icon(Icons.Filled.Refresh, t("רענן", "Refresh")) } }) {
        item {
            GlassCard(accent = true) {
                Body(t("עצירת חירום", "Emergency stop"))
                Muted(t("מבטלת את כל המשימות, דוחה אישורים ממתינים, עוצרת את NOVA LIVE וחוסמת פעולות עד לשחרור.", "Cancels all tasks, rejects pending approvals, stops LIVE and blocks actions until released."))
                GradientButton(if (s.emergencyStopped) t("עצירה פעילה", "Stop active") else t("עצור הכל עכשיו", "Stop everything now"), emergency, Modifier.fillMaxWidth(), icon = Icons.Filled.StopCircle)
            }
        }
        item {
            GlassCard {
                Body(t("מדיניות אישורים", "Approval policy"))
                ApprovalMode.entries.forEach { m ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(s.approvalMode == m, { scope.launch { vm.settings.setApprovalMode(m) } })
                        Column { Body(when (m) { ApprovalMode.MANUAL -> t("ידני — כל פעולה משנה דורשת אישור", "Manual — every change needs approval"); ApprovalMode.ASSISTED -> t("מסייע — פעולות בסיכון נמוך ללא אישור", "Assisted — low-risk without approval"); ApprovalMode.PREAPPROVED_AUTOMATION -> t("אוטומציות מאושרות מראש", "Pre-approved automations") }) }
                    }
                }
                ToggleRow(t("ביומטריה לפעולות בסיכון גבוה", "Biometrics for high-risk actions"), checked = s.biometricForHighRisk) { v -> scope.launch { vm.settings.setBiometric(v) } }
                Muted(t("שליחת מייל, חיוג ומחיקת קבצים לעולם אינם מאושרים מראש. תוכן ממיילים, התראות ומסמכים מסומן כלא-אמין ואינו יכול להפעיל פעולות בלי אישור.", "Email sending, calls and deletions are never pre-approved. Content from emails, notifications and documents is untrusted and cannot trigger actions without approval."))
            }
        }
        item { SectionTitle(t("הרשאות", "Permissions")) }
        items(PermissionCatalog.all, key = { it.id + tick }) { p ->
            val granted = vm.granted(p.id)
            GlassCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(if (granted) Icons.Filled.CheckCircle else Icons.Filled.RadioButtonUnchecked, null, tint = if (granted) NovaColors.Success else NovaColors.TextMid)
                    Spacer(Modifier.width(8.dp)); Body(if (he) p.titleHe else p.titleEn); Spacer(Modifier.weight(1f))
                    if (!granted) TextButton({ request(p) }) { Text(t("אפשר", "Allow")) }
                }
                Muted(if (he) p.whyHe else p.whyEn)
            }
        }
        item { SectionTitle(t("יומן ביקורת", "Audit log")) }
        if (audit.isEmpty()) item { Muted(t("ריק.", "Empty.")) }
        items(audit.take(150), key = { "au" + it.id }) { a ->
            Muted("${time(a.timestamp, "dd/MM HH:mm:ss")} · ${a.category} · ${a.toolName ?: a.action} → ${a.outcome}${a.details?.let { " · " + it.take(80) } ?: ""}", 3)
        }
    }
}


@Composable
fun AudioScreen(vm: SettingsViewModel, s: NovaSettings, back: () -> Unit) {
    val route by vm.route.collectAsState()
    val voices by vm.voices.collectAsState()
    var rate by remember(s.ttsRate) { mutableFloatStateOf(s.ttsRate) }
    var pitch by remember(s.ttsPitch) { mutableFloatStateOf(s.ttsPitch) }
    LaunchedEffect(Unit) { vm.loadVoices() }
    NovaScreen(t("בלוטות' ושמע", "Bluetooth & audio"), back) {
        item {
            GlassCard {
                Body(t("מצב נוכחי", "Current route"))
                Muted(when { route.bluetoothActive -> t("פעיל: ", "Active: ") + (route.deviceName ?: "Bluetooth"); route.bluetoothAvailable -> t("אוזניות זמינות: ", "Headset available: ") + (route.deviceName ?: ""); else -> t("לא מחוברות אוזניות בלוטות'", "No Bluetooth headset connected") })
                SecondaryButton(t("רענן", "Refresh"), { vm.audio.refresh() })
            }
        }
        item {
            GlassCard {
                ToggleRow(t("העדף מיקרופון אוזניות", "Prefer headset mic"), t("ב-NOVA LIVE הקול ינותב לאוזניות כשהן מחוברות", "LIVE routes audio to the headset when connected"), s.preferBluetoothMic) { v -> vm.launch { setPreferBluetoothMic(v) } }
                ToggleRow(t("קטיעה (Barge-in)", "Barge-in"), t("אפשר לדבר בזמן ש-NOVA מדברת. עלול לגרום להד ברמקול.", "Talk over NOVA. May echo on speaker."), s.bargeInEnabled) { v -> vm.launch { setBargeIn(v) } }
                ToggleRow(t("המשך אחרי שיחת טלפון", "Resume after phone call"), checked = s.resumeAfterCall) { v -> vm.launch { setResumeAfterCall(v) } }
                ToggleRow(t("השאר מעבד ער בזמן LIVE", "Keep CPU awake during LIVE"), checked = s.keepAwakeWhileLive) { v -> vm.launch { setKeepAwake(v) } }
                ToggleRow(t("הקראת הודעות ב-LIVE", "Announce messages in LIVE"), checked = s.liveAnnounceNotifications) { v -> vm.launch { setLiveAnnounce(v) } }
            }
        }
        item {
            GlassCard {
                Body(t("קול NOVA", "NOVA voice"))
                Muted(t("מהירות ${"%.1f".format(rate)}", "Rate ${"%.1f".format(rate)}")); Slider(rate, { rate = it }, valueRange = 0.5f..2f, onValueChangeFinished = { vm.launch { setTts(rate, pitch, s.ttsVoiceName) } })
                Muted(t("גובה ${"%.1f".format(pitch)}", "Pitch ${"%.1f".format(pitch)}")); Slider(pitch, { pitch = it }, valueRange = 0.5f..2f, onValueChangeFinished = { vm.launch { setTts(rate, pitch, s.ttsVoiceName) } })
                if (voices.isEmpty()) LimitationNote(t("לא נמצאו קולות לשפה הנבחרת. התקן קול עברי ב-Google TTS / Samsung TTS (הגדרות > המרת טקסט לדיבור).", "No voices for this language. Install one in system TTS settings."))
                voices.forEach { v -> Row(verticalAlignment = Alignment.CenterVertically) { RadioButton(s.ttsVoiceName == v, { vm.launch { setTts(rate, pitch, v) } }); Muted(v, 1) } }
                GradientButton(t("בדוק קול", "Test voice"), { vm.testVoice() }, Modifier.fillMaxWidth(), icon = Icons.Filled.VolumeUp)
            }
        }
    }
}

@Composable
fun ProvidersScreen(vm: SettingsViewModel, s: NovaSettings, back: () -> Unit) {
    val msg by vm.message.collectAsState()
    var provider by remember(s.provider) { mutableStateOf(s.provider) }
    val preset = vm.providers.preset(provider)
    var model by remember(provider, s.model) { mutableStateOf(if (provider == s.provider && s.model.isNotBlank()) s.model else preset?.defaultModel.orEmpty()) }
    var baseUrl by remember(provider, s.customBaseUrl) { mutableStateOf(if (provider == s.provider && s.customBaseUrl.isNotBlank()) s.customBaseUrl else preset?.baseUrl.orEmpty()) }
    var key by remember(provider) { mutableStateOf("") }
    NovaScreen(t("ספקי AI", "AI providers"), back) {
        item { Muted(t("NOVA עובדת גם בלי ספק AI (מנוע פקודות מקומי בעברית). ספק מאפשר הבנה חופשית ותכנון רב-שלבי. אין מפתחות מוטמעים באפליקציה — המפתח שלך מוצפן ב-Android Keystore, או השתמש בשרת Proxy משלך.",
            "NOVA works without an AI provider (local Hebrew command engine). A provider enables free-form understanding and multi-step planning. No keys are embedded — yours is encrypted with Android Keystore, or use your own proxy.")) }
        item {
            GlassCard {
                ProviderId.entries.forEach { p ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(provider == p, { provider = p })
                        Body(when (p) { ProviderId.NONE -> t("ללא (מקומי בלבד)", "None (local only)"); ProviderId.CUSTOM -> t("מותאם / מודל מקומי / Proxy (תואם OpenAI)", "Custom / local / proxy (OpenAI-compatible)"); else -> vm.providers.preset(p)?.label ?: p.name })
                        Spacer(Modifier.weight(1f)); if (p != ProviderId.NONE && vm.providers.hasKey(p)) Pill(t("מפתח שמור", "Key saved"), NovaColors.Success)
                    }
                }
            }
        }
        if (provider != ProviderId.NONE) item {
            GlassCard(accent = true) {
                OutlinedTextField(model, { model = it }, Modifier.fillMaxWidth(), label = { Text(t("מודל", "Model")) }, singleLine = true)
                if (provider == ProviderId.CUSTOM) OutlinedTextField(baseUrl, { baseUrl = it }, Modifier.fillMaxWidth(), label = { Text("Base URL (https://…/v1)") }, singleLine = true)
                OutlinedTextField(key, { key = it }, Modifier.fillMaxWidth(), label = { Text(if (vm.providers.hasKey(provider)) t("מפתח API (שמור — הזן להחלפה)", "API key (saved — enter to replace)") else t("מפתח API", "API key")) },
                    singleLine = true, visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    GradientButton(t("שמור", "Save"), { vm.saveProvider(provider, model, baseUrl, key); key = "" }, Modifier.weight(1f))
                    SecondaryButton(t("בדוק חיבור", "Test"), { vm.testProvider() }, Modifier.weight(1f))
                }
                if (vm.providers.hasKey(provider)) TextButton({ vm.removeKey(provider) }) { Text(t("מחק מפתח", "Delete key"), color = NovaColors.Danger) }
                if (provider == ProviderId.ANTHROPIC) {
                    Muted(t("רמת מאמץ (effort)", "Effort"))
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) { listOf("low", "medium", "high").forEach { e -> FilterChip(s.aiEffort == e, { vm.launch { setEffort(e) } }, { Text(e) }) } }
                }
            }
        }
        item {
            GlassCard {
                ToggleRow(t("שליחת נתונים לספק AI", "Send data to AI provider"), t("כבוי = כל העיבוד מקומי. בקשות, תוצאות כלים ותוכן הודעות נשלחים לספק שבחרת כשמופעל.", "Off = fully local. When on, requests, tool results and message content go to your provider."), s.sendDataToAi) { v -> vm.launch { setSendDataToAi(v) } }
            }
        }
        msg?.let { item { GlassCard { Body(it) } } }
    }
}

@Composable
fun SettingsScreen(vm: SettingsViewModel, s: NovaSettings, back: () -> Unit) {
    var name by remember(s.userName) { mutableStateOf(s.userName) }
    val msg by vm.message.collectAsState()
    NovaScreen(t("הגדרות", "Settings"), back) {
        item {
            GlassCard {
                OutlinedTextField(name, { name = it }, Modifier.fillMaxWidth(), label = { Text(t("השם שלך", "Your name")) }, singleLine = true,
                    trailingIcon = { IconButton({ vm.launch { setUserName(name) } }) { Icon(Icons.Filled.Check, t("שמור", "Save")) } })
                Muted(t("שפה", "Language"))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(s.language == AppLanguage.HEBREW, { vm.launch { setLanguage(AppLanguage.HEBREW) } }, { Text("עברית") })
                    FilterChip(s.language == AppLanguage.ENGLISH, { vm.launch { setLanguage(AppLanguage.ENGLISH) } }, { Text("English") })
                }
                Muted(t("ערכת נושא", "Theme"))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ThemeMode.entries.forEach { m -> FilterChip(s.theme == m, { vm.launch { setTheme(m) } }, { Text(when (m) { ThemeMode.DARK -> t("כהה", "Dark"); ThemeMode.LIGHT -> t("בהיר", "Light"); ThemeMode.SYSTEM -> t("מערכת", "System") }) }) }
                }
            }
        }
        item {
            GlassCard {
                Body(t("מצב הפעלה", "Operating mode"))
                OperatingMode.entries.chunked(4).forEach { row ->
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) { row.forEach { m -> FilterChip(s.mode == m, { vm.launch { setMode(m) } }, { Text(modeLabel(m)) }) } }
                }
                Muted(when (s.mode) {
                    OperatingMode.DRIVING -> t("נהיגה: רק הודעות חשובות מוקראות, תשובות קוליות קצרות.", "Driving: only important messages announced, short voice replies.")
                    OperatingMode.NIGHT -> t("לילה: רק דחופות.", "Night: urgent only.")
                    OperatingMode.WORK -> t("עבודה: אפליקציות עבודה ומיילים מועדפים בשעות העבודה.", "Work: work apps & email prioritized during work hours.")
                    OperatingMode.FAMILY -> t("משפחה: אנשי קשר משפחתיים בעדיפות.", "Family: family contacts prioritized.")
                    OperatingMode.PRIVACY -> t("פרטיות: תוכן הודעות לא מוצג ולא מוקרא.", "Privacy: message contents hidden and never read aloud.")
                    OperatingMode.AUTONOMOUS -> t("אוטונומי: אוטומציות מאושרות מראש רצות לבד (עדיין לא שליחה/שיחה/מחיקה).", "Autonomous: pre-approved automations run alone (still never send/call/delete).")
                    OperatingMode.CLEANING -> t("ניקוי: NOVA מציעה ניתוחי אחסון וגלריה.", "Cleaning: NOVA suggests storage & gallery analyses.")
                    OperatingMode.PERSONAL -> t("אישי: התנהגות רגילה.", "Personal: default behaviour.")
                })
            }
        }
        item {
            GlassCard {
                Body(t("התראות ושעות שקט", "Notifications & quiet hours"))
                ToggleRow(t("שעות שקט", "Quiet hours"), "%02d:%02d–%02d:%02d".format(s.quietStartMinutes / 60, s.quietStartMinutes % 60, s.quietEndMinutes / 60, s.quietEndMinutes % 60), s.quietHoursEnabled) { v -> vm.launch { setQuietHours(v, s.quietStartMinutes, s.quietEndMinutes) } }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(21, 22, 23).forEach { h -> FilterChip(s.quietStartMinutes == h * 60, { vm.launch { setQuietHours(s.quietHoursEnabled, h * 60, s.quietEndMinutes) } }, { Text(t("מ-$h:00", "from $h:00")) }) }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(6, 7, 8).forEach { h -> FilterChip(s.quietEndMinutes == h * 60, { vm.launch { setQuietHours(s.quietHoursEnabled, s.quietStartMinutes, h * 60) } }, { Text(t("עד $h:00", "to $h:00")) }) }
                }
                Muted(t("עדיפות מינימלית להקראה", "Minimum priority to announce"))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(NotificationPriority.URGENT, NotificationPriority.IMPORTANT, NotificationPriority.NORMAL).forEach { p -> FilterChip(s.announceMinPriority == p, { vm.launch { setAnnounceMinPriority(p) } }, { Text(priorityLabel(p)) }) }
                }
                var apps by remember(s.importantApps) { mutableStateOf(s.importantApps.joinToString(", ")) }
                OutlinedTextField(apps, { apps = it }, Modifier.fillMaxWidth(), label = { Text(t("אפליקציות חשובות (שם חבילה)", "Important apps (package names)")) },
                    trailingIcon = { IconButton({ vm.launch { setImportantApps(apps.split(',').map { it.trim() }.filter { it.isNotEmpty() }.toSet()) } }) { Icon(Icons.Filled.Check, null) } })
                var contacts by remember(s.importantContacts) { mutableStateOf(s.importantContacts.joinToString(", ")) }
                OutlinedTextField(contacts, { contacts = it }, Modifier.fillMaxWidth(), label = { Text(t("אנשי קשר חשובים", "Important contacts")) },
                    trailingIcon = { IconButton({ vm.launch { setImportantContacts(contacts.split(',').map { it.trim() }.filter { it.isNotEmpty() }.toSet()) } }) { Icon(Icons.Filled.Check, null) } })
                var family by remember(s.familyContacts) { mutableStateOf(s.familyContacts.joinToString(", ")) }
                OutlinedTextField(family, { family = it }, Modifier.fillMaxWidth(), label = { Text(t("משפחה", "Family")) },
                    trailingIcon = { IconButton({ vm.launch { setFamilyContacts(family.split(',').map { it.trim() }.filter { it.isNotEmpty() }.toSet()) } }) { Icon(Icons.Filled.Check, null) } })
            }
        }
        item {
            GlassCard {
                Body(t("פרטיות ונתונים", "Privacy & data"))
                Muted(t("הנתונים נשמרים במכשיר בלבד (Room/DataStore), גיבוי ענן מבוטל. היסטוריית התראות נמחקת אחרי 30 יום, יומן ביקורת אחרי 180.", "Data stays on-device; cloud backup is disabled. Notification history is pruned after 30 days, audit after 180."))
                SecondaryButton(t("מחק את כל המפתחות והאסימונים", "Delete all keys & tokens"), { vm.resetData() })
            }
        }
        msg?.let { item { GlassCard { Body(it) } } }
        item { Muted("NOVA AI 1.0.0 · ${com.nova.ai.BuildConfig.APPLICATION_ID}") }
    }
}
