package com.nova.ai.automation

import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDateTime

class AutomationTest {
    @Test fun dailySummaryEveryMorning() {
        val p = AutomationParser.parse("בכל יום בשמונה בבוקר תסכמי לי את ההודעות שלא עניתי עליהן")!!
        val t = p.spec.trigger as Trigger.Daily
        assertEquals(8, t.hour); assertEquals(0, t.minute)
        assertEquals("generate_daily_summary", p.spec.actions.single().tool)
    }

    @Test fun weeklyDuplicatePhotos() {
        val p = AutomationParser.parse("בכל יום ראשון תבדקי אם יש תמונות כפולות")!!
        assertEquals(listOf(7), (p.spec.trigger as Trigger.Daily).days) // java DayOfWeek.SUNDAY = 7
        assertEquals("find_duplicate_photos", p.spec.actions.single().tool)
    }

    @Test fun importantMessageAnnouncement() {
        val p = AutomationParser.parse("כשאני מקבל הודעה חשובה תקריאי לי אותה באוזניות")!!
        assertTrue((p.spec.trigger as Trigger.OnNotification).importantOnly)
        assertEquals(InternalActions.SPEAK_NOTIFICATION, p.spec.actions.single().tool)
    }

    @Test fun headsetSuggestsLive() {
        val p = AutomationParser.parse("כשאני מחבר אוזניות בלוטות' תציעי להפעיל את NOVA LIVE")!!
        assertEquals(Trigger.OnHeadsetConnected, p.spec.trigger)
        assertEquals(InternalActions.SUGGEST_LIVE, p.spec.actions.single().tool)
    }

    @Test fun newDocumentSuggestsFolder() {
        val p = AutomationParser.parse("כשמגיע מסמך חדש תציעי לי באיזו תיקייה לשמור אותו")!!
        assertEquals(Trigger.OnNewDocument, p.spec.trigger)
        assertEquals("classify_documents", p.spec.actions.first().tool)
    }

    @Test fun eveningSummary() {
        val p = AutomationParser.parse("בכל ערב תסכמי לי את ההודעות והשיחות שלא עניתי עליהן")!!
        assertEquals(20, (p.spec.trigger as Trigger.Daily).hour)
    }

    @Test fun unparseableReturnsNull() {
        assertNull(AutomationParser.parse("מה השעה"))
    }

    @Test fun nextRunScheduling() {
        val from = LocalDateTime.of(2026, 12, 9, 10, 0) // Wednesday
        assertEquals(LocalDateTime.of(2026, 12, 10, 8, 0), NextRun.after(Trigger.Daily(8, 0), from))
        assertEquals(LocalDateTime.of(2026, 12, 9, 21, 0), NextRun.after(Trigger.Daily(21, 0), from))
        assertEquals(LocalDateTime.of(2026, 12, 13, 9, 0), NextRun.after(Trigger.Daily(9, 0, listOf(7)), from)) // next Sunday
    }

    @Test fun specSerializationRoundTrip() {
        val json = Json { classDiscriminator = "type"; encodeDefaults = true }
        val spec = AutomationParser.parse("בכל יום ראשון תבדקי אם יש תמונות כפולות")!!.spec.copy(preapproved = true)
        val back = json.decodeFromString(AutomationSpec.serializer(), json.encodeToString(AutomationSpec.serializer(), spec))
        assertEquals(spec, back)
    }
}
