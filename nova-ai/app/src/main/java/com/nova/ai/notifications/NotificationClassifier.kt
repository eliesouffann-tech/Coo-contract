package com.nova.ai.notifications

import com.nova.ai.core.HebrewText
import com.nova.ai.data.prefs.NotificationPriority
import com.nova.ai.data.prefs.OperatingMode
import com.nova.ai.security.SensitiveContentFilter

data class IncomingNotification(
    val key: String,
    val packageName: String,
    val appLabel: String,
    val title: String,
    val text: String,
    val sender: String?,
    val conversationTitle: String?,
    val category: String?,
    val postedAt: Long,
    val hasReplyAction: Boolean,
)

data class ClassifierConfig(
    val mode: OperatingMode,
    val importantApps: Set<String>,
    val ignoredApps: Set<String>,
    val importantContacts: Set<String>,
    val familyContacts: Set<String>,
    val quietHoursEnabled: Boolean,
    val quietStartMinutes: Int,
    val quietEndMinutes: Int,
    val nowMinutes: Int,
    val workStartMinutes: Int = 9 * 60,
    val workEndMinutes: Int = 18 * 60,
)

data class Classification(val priority: NotificationPriority, val sensitive: Boolean, val announce: Boolean, val announceContent: Boolean)

/** Deterministic priority engine for notifications — modes, quiet hours, important contacts/apps, secrets. */
object NotificationClassifier {
    val messagingApps = setOf("com.whatsapp", "com.whatsapp.w4b", "org.telegram.messenger", "com.samsung.android.messaging", "com.google.android.apps.messaging")
    val emailApps = setOf("com.google.android.gm", "com.microsoft.office.outlook", "com.samsung.android.email.provider")
    val workApps = emailApps + setOf("com.microsoft.teams", "com.slack", "com.google.android.calendar", "com.samsung.android.calendar")
    private val urgentWords = listOf("דחוף", "חירום", "בהקדם", "urgent", "asap", "emergency", "עכשיו", "מיד")

    fun inWindow(now: Int, start: Int, end: Int) = if (start <= end) now in start until end else now >= start || now < end

    private fun matchesAny(name: String?, set: Set<String>): Boolean {
        if (name.isNullOrBlank() || set.isEmpty()) return false
        val n = HebrewText.normalize(name)
        return set.any { val s = HebrewText.normalize(it); s.isNotBlank() && (n == s || n.startsWith("$s ") || n.contains(s)) }
    }

    fun classify(n: IncomingNotification, c: ClassifierConfig): Classification {
        val body = "${n.title} ${n.text}"
        val sensitive = SensitiveContentFilter.isSensitive(body)
        if (n.packageName in c.ignoredApps) return Classification(NotificationPriority.IGNORED, sensitive, false, false)

        val who = n.sender ?: n.title
        val important = matchesAny(who, c.importantContacts)
        val family = matchesAny(who, c.familyContacts)
        val urgentText = urgentWords.any { HebrewText.normalize(body).contains(it) }

        var p = when {
            urgentText && (important || family) -> NotificationPriority.URGENT
            n.category == "call" || n.category == "alarm" -> NotificationPriority.URGENT
            important || family -> NotificationPriority.IMPORTANT
            n.packageName in c.importantApps && (n.packageName in messagingApps) -> NotificationPriority.IMPORTANT
            n.packageName in messagingApps || n.packageName in emailApps -> NotificationPriority.NORMAL
            n.category in setOf("promo", "recommendation", "social") -> NotificationPriority.SILENT
            else -> NotificationPriority.NORMAL
        }
        if (urgentText && p == NotificationPriority.NORMAL) p = NotificationPriority.IMPORTANT

        // Mode adjustments.
        p = when (c.mode) {
            OperatingMode.WORK -> if (n.packageName in workApps && p == NotificationPriority.NORMAL) NotificationPriority.IMPORTANT
                else if (!inWindow(c.nowMinutes, c.workStartMinutes, c.workEndMinutes) && p == NotificationPriority.NORMAL) NotificationPriority.SILENT else p
            OperatingMode.FAMILY -> if (family) NotificationPriority.URGENT else if (p == NotificationPriority.NORMAL) NotificationPriority.SILENT else p
            OperatingMode.NIGHT -> if (p == NotificationPriority.URGENT) p else NotificationPriority.SILENT
            OperatingMode.DRIVING -> if (n.packageName in emailApps && p == NotificationPriority.NORMAL) NotificationPriority.SILENT else p
            else -> p
        }
        val quiet = c.quietHoursEnabled && inWindow(c.nowMinutes, c.quietStartMinutes, c.quietEndMinutes)
        val announce = when {
            p == NotificationPriority.SILENT || p == NotificationPriority.IGNORED -> false
            quiet -> p == NotificationPriority.URGENT
            else -> true
        }
        val announceContent = !sensitive && c.mode != OperatingMode.PRIVACY
        return Classification(p, sensitive, announce, announceContent)
    }

    fun atLeast(p: NotificationPriority, min: NotificationPriority) = p.ordinal <= min.ordinal
}
