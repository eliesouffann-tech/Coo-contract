package com.nova.ai.notifications

import com.nova.ai.data.prefs.NotificationPriority
import com.nova.ai.data.prefs.OperatingMode
import org.junit.Assert.*
import org.junit.Test

class NotificationClassifierTest {
    private fun n(pkg: String = "com.whatsapp", sender: String = "דני", text: String = "מה נשמע?", category: String? = "msg") =
        IncomingNotification("k", pkg, "WhatsApp", sender, text, sender, null, category, 0, true)
    private fun cfg(mode: OperatingMode = OperatingMode.PERSONAL, quiet: Boolean = false, now: Int = 12 * 60, important: Set<String> = emptySet(), family: Set<String> = emptySet()) =
        ClassifierConfig(mode, setOf("com.whatsapp"), setOf("com.spam"), important, family, quiet, 22 * 60, 7 * 60, now)

    @Test fun importantAppAndContact() {
        assertEquals(NotificationPriority.IMPORTANT, NotificationClassifier.classify(n(), cfg()).priority)
        assertEquals(NotificationPriority.URGENT, NotificationClassifier.classify(n(text = "דחוף תתקשר"), cfg(important = setOf("דני"))).priority)
        assertEquals(NotificationPriority.IGNORED, NotificationClassifier.classify(n(pkg = "com.spam"), cfg()).priority)
    }

    @Test fun quietHoursOnlyUrgentAnnounced() {
        val c = cfg(quiet = true, now = 23 * 60)
        assertFalse(NotificationClassifier.classify(n(), c).announce)
        assertTrue(NotificationClassifier.classify(n(category = "call"), c).announce)
        assertTrue(NotificationClassifier.inWindow(23 * 60, 22 * 60, 7 * 60))
        assertTrue(NotificationClassifier.inWindow(3 * 60, 22 * 60, 7 * 60))
        assertFalse(NotificationClassifier.inWindow(12 * 60, 22 * 60, 7 * 60))
    }

    @Test fun modes() {
        assertEquals(NotificationPriority.SILENT, NotificationClassifier.classify(n(pkg = "com.google.android.gm"), cfg(OperatingMode.DRIVING)).priority)
        assertEquals(NotificationPriority.SILENT, NotificationClassifier.classify(n(), cfg(OperatingMode.NIGHT)).priority)
        assertEquals(NotificationPriority.URGENT, NotificationClassifier.classify(n(sender = "אמא"), cfg(OperatingMode.FAMILY, family = setOf("אמא"))).priority)
        assertEquals(NotificationPriority.IMPORTANT, NotificationClassifier.classify(n(pkg = "com.google.android.gm"), cfg(OperatingMode.WORK, now = 10 * 60)).priority)
    }

    @Test fun sensitiveAndPrivacyNeverReadAloud() {
        val otp = NotificationClassifier.classify(n(pkg = "com.google.android.apps.messaging", text = "קוד האימות שלך: 482913"), cfg())
        assertTrue(otp.sensitive); assertFalse(otp.announceContent)
        assertFalse(NotificationClassifier.classify(n(), cfg(OperatingMode.PRIVACY)).announceContent)
    }

    @Test fun priorityOrdering() {
        assertTrue(NotificationClassifier.atLeast(NotificationPriority.URGENT, NotificationPriority.IMPORTANT))
        assertFalse(NotificationClassifier.atLeast(NotificationPriority.NORMAL, NotificationPriority.IMPORTANT))
    }
}
