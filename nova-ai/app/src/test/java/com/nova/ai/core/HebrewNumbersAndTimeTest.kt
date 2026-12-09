package com.nova.ai.core

import org.junit.Assert.*
import org.junit.Test
import java.time.DayOfWeek
import java.time.LocalDateTime
import java.time.temporal.TemporalAdjusters

class HebrewNumbersAndTimeTest {
    private val now = LocalDateTime.of(2026, 12, 9, 10, 0) // Wednesday
    private val p = HebrewTimeParser { now }

    @Test fun numberWords() {
        assertEquals(7, HebrewNumbers.wordValue("שבע"))
        assertEquals(2, HebrewNumbers.wordValue("שתיים"))
        assertEquals(10, HebrewNumbers.wordValue("עשר"))
        assertEquals(12, HebrewNumbers.wordValue("12"))
        assertEquals(11 to 2, HebrewNumbers.parse(listOf("אחת", "עשרה"), 0))
        assertEquals(25 to 2, HebrewNumbers.parse(listOf("עשרים", "וחמש"), 0))
        assertNull(HebrewNumbers.wordValue("בננה"))
    }

    @Test fun relativeTimes() {
        assertEquals(now.plusMinutes(10), p.parse("בעוד עשר דקות")!!.dateTime)
        assertEquals(now.plusMinutes(30), p.parse("בעוד חצי שעה")!!.dateTime)
        assertEquals(now.plusHours(2), p.parse("בעוד שעתיים")!!.dateTime)
        assertEquals(now.plusDays(3), p.parse("בעוד 3 ימים")!!.dateTime)
        assertEquals(now.plusMinutes(5), p.parse("in 5 minutes")!!.dateTime)
    }

    @Test fun absoluteTimes() {
        assertEquals(now.toLocalDate().plusDays(1).atTime(9, 0), p.parse("מחר בתשע")!!.dateTime)
        assertEquals(now.toLocalDate().plusDays(1).atTime(20, 30), p.parse("מחר בשמונה וחצי בערב")!!.dateTime)
        assertEquals(now.toLocalDate().plusDays(2).atTime(9, 0), p.parse("מחרתיים")!!.dateTime)
        assertEquals(now.toLocalDate().atTime(17, 0), p.parse("היום ב-5")!!.dateTime) // 1–6 without hint → afternoon
        assertEquals(now.toLocalDate().atTime(14, 15), p.parse("היום בשעה 14:15")!!.dateTime)
        val sunday = now.toLocalDate().with(TemporalAdjusters.next(DayOfWeek.SUNDAY))
        assertEquals(sunday.atTime(10, 0), p.parse("ביום ראשון בעשר בבוקר")!!.dateTime)
    }

    @Test fun timeOnlyInThePastRollsToTomorrow() {
        assertEquals(now.toLocalDate().plusDays(1).atTime(8, 0), p.parse("בשמונה בבוקר")!!.dateTime)
    }

    @Test fun unparseable() {
        assertNull(p.parse("תזכיר לי משהו"))
    }

    @Test fun formatBytesIsHumanReadable() {
        assertTrue(formatBytes(1536).contains("1.5"))
        assertTrue(formatBytes(5L * 1024 * 1024 * 1024).contains("5"))
    }
}
