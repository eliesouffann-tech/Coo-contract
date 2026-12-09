package com.nova.ai.ui

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.ui.graphics.vector.ImageVector

/** All NOVA screens. [he]/[en] are titles shown in the menu. */
enum class Route(val he: String, val en: String, val icon: ImageVector) {
    WELCOME("ברוכים הבאים", "Welcome", Icons.Filled.AutoAwesome),
    HOME("שיחה קולית", "Voice conversation", Icons.Filled.Mic),
    CHAT("שיחת טקסט", "Text conversation", Icons.Filled.Chat),
    DASHBOARD("לוח בקרה", "Dashboard", Icons.Filled.Dashboard),
    AGENTS("ניהול סוכנים", "Agents", Icons.Filled.Hub),
    LIVE("NOVA LIVE", "NOVA LIVE", Icons.Filled.GraphicEq),
    NOTIFICATIONS("מרכז התראות", "Notification center", Icons.Filled.Notifications),
    WHATSAPP("עוזר וואטסאפ", "WhatsApp assistant", Icons.Filled.Forum),
    EMAIL("דואר אלקטרוני", "Email", Icons.Filled.Email),
    CONTACTS("טלפון ואנשי קשר", "Phone & contacts", Icons.Filled.Contacts),
    STORAGE("ניתוח אחסון", "Storage analysis", Icons.Filled.Storage),
    DUP_PHOTOS("תמונות כפולות", "Duplicate photos", Icons.Filled.PhotoLibrary),
    DUP_FILES("קבצים כפולים", "Duplicate files", Icons.Filled.FileCopy),
    GALLERY("ארגון גלריה", "Gallery organization", Icons.Filled.Collections),
    DOCUMENTS("ניהול מסמכים", "Documents", Icons.Filled.Description),
    CALENDAR("יומן ותזכורות", "Calendar & reminders", Icons.Filled.CalendarMonth),
    AUTOMATIONS("בונה אוטומציות", "Automation builder", Icons.Filled.AutoMode),
    TASKS("משימות פעילות", "Active tasks", Icons.Filled.PendingActions),
    HISTORY("היסטוריית ביצוע", "Execution history", Icons.Filled.History),
    MEMORY("זיכרון אישי", "Personal memory", Icons.Filled.Psychology),
    SECURITY("אבטחה והרשאות", "Security & permissions", Icons.Filled.Shield),
    AUDIO("בלוטות' ושמע", "Bluetooth & audio", Icons.Filled.Headset),
    PROVIDERS("ספקי AI", "AI providers", Icons.Filled.Cloud),
    SETTINGS("הגדרות", "Settings", Icons.Filled.Settings),
}
