package com.nova.ai.agents

import com.nova.ai.tools.AgentId
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import javax.inject.Inject
import javax.inject.Singleton

/** States visualised by the animated sphere. */
enum class SphereState { IDLE, LISTENING, SPEAKING, THINKING, PLANNING, EXECUTING, WAITING_APPROVAL, COMPLETED, ERROR, OFFLINE }

@Singleton
class AgentStateHolder @Inject constructor() {
    private val _state = MutableStateFlow(SphereState.IDLE)
    val state: StateFlow<SphereState> = _state
    private val _detail = MutableStateFlow("")
    val detail: StateFlow<String> = _detail
    private val _audioLevel = MutableStateFlow(0f)
    /** 0..1 microphone / speech level for the waveform. */
    val audioLevel: StateFlow<Float> = _audioLevel
    private val _partial = MutableStateFlow("")
    val partialTranscript: StateFlow<String> = _partial

    fun set(s: SphereState, detail: String = "") { _state.value = s; _detail.value = detail }
    fun level(v: Float) { _audioLevel.value = v.coerceIn(0f, 1f) }
    fun partial(t: String) { _partial.value = t }
}

data class AgentInfo(val id: AgentId, val titleHe: String, val titleEn: String, val descriptionHe: String, val descriptionEn: String)

object AgentCatalog {
    val all = listOf(
        AgentInfo(AgentId.CORE, "ליבה ותכנון", "Core & planning", "מבינה בקשות, מפרקת למשימות, בוחרת כלים, מאמתת תוצאות ומדווחת.", "Understands requests, plans, picks tools, verifies and reports."),
        AgentInfo(AgentId.PHONE, "טלפון ואנשי קשר", "Phone & contacts", "חיפוש אנשי קשר בעברית, פתרון שמות כפולים, חיוג ושיחות שלא נענו.", "Hebrew contact search, disambiguation, calls, missed calls."),
        AgentInfo(AgentId.CONNECT, "הודעות והתראות", "Messages & notifications", "קריאת התראות מורשות, הקראה, סיכום ותשובה דרך כפתור התשובה.", "Reads authorised notifications, announces and replies via RemoteInput."),
        AgentInfo(AgentId.MAIL, "דואר אלקטרוני", "Email", "Gmail ו-Outlook: חיפוש, סיכום, טיוטות, שליחה מאושרת וקבצים מצורפים.", "Gmail & Outlook: search, summaries, drafts, approved sending, attachments."),
        AgentInfo(AgentId.FILES, "קבצים ומסמכים", "Files & documents", "OCR עברית/אנגלית, סיווג, שמות משמעותיים, תיקיות, כפילויות ו-Undo.", "Hebrew/English OCR, classification, naming, folders, duplicates, undo."),
        AgentInfo(AgentId.GALLERY, "גלריה", "Gallery", "כפילויות מדויקות, תמונות דומות ומטושטשות, צילומי מסך וסרטונים גדולים.", "Exact & similar duplicates, blur, screenshots, large videos."),
        AgentInfo(AgentId.CLEAN, "ניקוי ואחסון", "Cleanup & storage", "ניתוח אחסון, הורדות ישנות, חיסכון אפשרי וניקוי מאושר לאשפה.", "Storage analysis, old downloads, savings, approved cleanup."),
        AgentInfo(AgentId.CALENDAR, "יומן ותזכורות", "Calendar & reminders", "אירועים, התנגשויות, אירועים חוזרים, תזכורות וסיכום יומי.", "Events, conflicts, recurrence, reminders, daily summary."),
        AgentInfo(AgentId.MEMORY, "זיכרון אישי", "Personal memory", "זוכרת העדפות ואנשים חשובים — הכל ניתן לצפייה, עריכה, ייצוא ומחיקה.", "Remembers preferences — inspectable, editable, exportable, deletable."),
        AgentInfo(AgentId.SECURITY, "אבטחה", "Security", "אישורים, ביומטריה, ביטול משימות, עצירת חירום ויומן ביקורת.", "Approvals, biometrics, cancellation, emergency stop, audit log."),
    )
}
