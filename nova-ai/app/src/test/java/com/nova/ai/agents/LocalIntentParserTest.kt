package com.nova.ai.agents

import org.junit.Assert.*
import org.junit.Test

class LocalIntentParserTest {
    private fun type(s: String) = LocalIntentParser.parse(s).type

    @Test fun calls() {
        val i = LocalIntentParser.parse("נובה, תתקשרי לאייל")
        assertEquals(IntentType.CALL, i.type)
        assertEquals("לאייל", i.slots["name"]) // ContactMatcher strips the ל itself
        assertEquals("משה", LocalIntentParser.parse("תתקשר אל משה").slots["name"])
        assertEquals(IntentType.CALL, type("call mom"))
    }

    @Test fun yesNoStop() {
        assertEquals(IntentType.YES, type("כן"))
        assertEquals(IntentType.NO, type("לא תודה"))
        assertEquals(IntentType.STOP, type("עצרי"))
        assertEquals(IntentType.STOP, type("עצירת חירום"))
    }

    @Test fun tidyPhone() {
        assertEquals(IntentType.TIDY_PHONE, type("NOVA, תעשי לי סדר בכל הטלפון"))
        assertEquals(IntentType.TIDY_PHONE, type("tidy up my phone"))
    }

    @Test fun mediaAndFiles() {
        assertEquals(IntentType.DUPLICATE_PHOTOS, type("תמצאי תמונות כפולות"))
        assertEquals(IntentType.SIMILAR_PHOTOS, type("יש לי תמונות מטושטשות?"))
        assertEquals(IntentType.DUPLICATE_FILES, type("מצאי קבצים כפולים"))
        assertEquals(IntentType.CLASSIFY_DOCUMENTS, type("תסדרי לי את המסמכים"))
        assertEquals(IntentType.SCAN_STORAGE, type("כמה מקום פנוי יש לי"))
    }

    @Test fun calendarAndReminders() {
        val r = LocalIntentParser.parse("תזכירי לי בעוד עשר דקות להתקשר לאמא")
        assertEquals(IntentType.REMINDER, r.type)
        assertEquals("בעוד עשר דקות להתקשר לאמא", r.slots["text"])
        assertEquals(IntentType.CALENDAR_TODAY, type("מה יש לי היום"))
        assertEquals("true", LocalIntentParser.parse("מה יש לי מחר").slots["tomorrow"])
        assertEquals(IntentType.CALENDAR_EVENT, type("תקבעי לי פגישה מחר בעשר עם דני"))
        assertEquals(IntentType.DAILY_SUMMARY, type("סיכום יומי"))
    }

    @Test fun messagingAndEmail() {
        assertEquals(IntentType.READ_MESSAGES, type("תקריאי לי את ההודעות בוואטסאפ"))
        assertEquals(IntentType.LAST_EMAIL, type("מי שלח לי מייל"))
        assertEquals(IntentType.SUMMARIZE_EMAILS, type("תסכמי לי את המיילים החשובים של היום"))
    }

    @Test fun automationsGreetingLive() {
        assertEquals(IntentType.AUTOMATION, type("בכל יום ראשון תבדקי אם יש תמונות כפולות"))
        assertEquals(IntentType.GREETING, type("שלום"))
        assertEquals(IntentType.START_LIVE, type("תפעילי nova live"))
        assertEquals(IntentType.UNKNOWN, type("מה דעתך על פילוסופיה יוונית"))
    }

    @Test fun secondPersonRewrite() {
        assertEquals("אני חוזר אליך בעוד חמש דקות", LocalIntentParser.toSecondPerson("אני חוזר אליו בעוד חמש דקות"))
    }
}
