package com.nova.ai.core

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.temporal.TemporalAdjusters

/**
 * Parses natural Hebrew (and simple English) time expressions:
 * "בעוד עשר דקות", "בעוד חצי שעה", "מחר ב-9", "בשעה שבע בערב", "ביום ראשון ב-10:30", "at 7".
 */
class HebrewTimeParser(private val now: () -> LocalDateTime = { LocalDateTime.now() }) {

    data class Result(val dateTime: LocalDateTime, val matchedText: String)

    private companion object {
        /** Placeholder that survives normalization (which strips ':'). */
        const val COLON = "zzcolonzz"
        val clockRe = Regex("(\\d{1,2})\\s*:\\s*(\\d{2})")
    }

    private val dayNames = mapOf(
        "ראשון" to DayOfWeek.SUNDAY, "שני" to DayOfWeek.MONDAY, "שלישי" to DayOfWeek.TUESDAY,
        "רביעי" to DayOfWeek.WEDNESDAY, "חמישי" to DayOfWeek.THURSDAY, "שישי" to DayOfWeek.FRIDAY,
        "שבת" to DayOfWeek.SATURDAY,
        "sunday" to DayOfWeek.SUNDAY, "monday" to DayOfWeek.MONDAY, "tuesday" to DayOfWeek.TUESDAY,
        "wednesday" to DayOfWeek.WEDNESDAY, "thursday" to DayOfWeek.THURSDAY, "friday" to DayOfWeek.FRIDAY,
        "saturday" to DayOfWeek.SATURDAY,
    )

    fun dayOfWeek(word: String): DayOfWeek? = dayNames[HebrewText.normalize(word)]

    fun parse(text: String): Result? {
        val base = now()
        val t = HebrewText.normalize(text.replace("-", " ").replace(clockRe, "$1 $COLON $2"))
        val tokens = t.split(' ').filter { it.isNotBlank() }

        relative(tokens, base)?.let { return it }

        var date: LocalDate? = null
        when {
            "מחרתיים" in tokens -> date = base.toLocalDate().plusDays(2)
            "מחר" in tokens || "tomorrow" in tokens -> date = base.toLocalDate().plusDays(1)
            "היום" in tokens || "today" in tokens -> date = base.toLocalDate()
        }
        for ((i, tok) in tokens.withIndex()) {
            if ((tok == "ביום" || tok == "יום" || tok == "on") && i + 1 < tokens.size) {
                dayOfWeek(tokens[i + 1])?.let { date = base.toLocalDate().with(TemporalAdjusters.next(it)) }
            }
            if (date == null && tok.all { it in 'a'..'z' }) dayOfWeek(tok)?.let { date = base.toLocalDate().with(TemporalAdjusters.next(it)) }
            if (date == null && tok == "בשבת") date = base.toLocalDate().with(TemporalAdjusters.next(DayOfWeek.SATURDAY))
        }

        val time = clockTime(tokens)
        if (date == null && time == null) return null
        val d = date ?: base.toLocalDate()
        var dt = LocalDateTime.of(d, time ?: LocalTime.of(9, 0))
        if (date == null && !dt.isAfter(base)) dt = dt.plusDays(1)
        return Result(dt, text)
    }

    private fun relative(tokens: List<String>, base: LocalDateTime): Result? {
        val idx = tokens.indexOfFirst { it == "בעוד" || it == "in" }
        if (idx < 0 || idx + 1 >= tokens.size) return null
        val rest = tokens.drop(idx + 1)
        // "חצי שעה", "רבע שעה", "שעה", "שעתיים", "דקה"
        when (rest.first()) {
            "חצי" -> if (rest.getOrNull(1)?.startsWith("שע") == true) return Result(base.plusMinutes(30), "חצי שעה")
            "רבע" -> if (rest.getOrNull(1)?.startsWith("שע") == true) return Result(base.plusMinutes(15), "רבע שעה")
            "שעה", "hour", "an" -> return Result(base.plusHours(1), "שעה")
            "שעתיים" -> return Result(base.plusHours(2), "שעתיים")
            "דקה", "minute" -> return Result(base.plusMinutes(1), "דקה")
            "יומיים" -> return Result(base.plusDays(2), "יומיים")
        }
        val (n, used) = HebrewNumbers.parse(rest, 0) ?: return null
        val unit = rest.getOrNull(used) ?: return null
        val dt = when {
            unit.startsWith("דק") || unit.startsWith("min") -> base.plusMinutes(n.toLong())
            unit.startsWith("שע") || unit.startsWith("hour") -> base.plusHours(n.toLong())
            unit.startsWith("יום") || unit.startsWith("ימים") || unit.startsWith("day") -> base.plusDays(n.toLong())
            unit.startsWith("שבוע") || unit.startsWith("week") -> base.plusWeeks(n.toLong())
            else -> return null
        }
        return Result(dt, "$n $unit")
    }

    /** Finds "בשעה 7", "ב 9", "ב 10 : 30", "בשבע וחצי", "at 7 pm", plus part-of-day hints. */
    fun clockTime(tokens: List<String>): LocalTime? {
        var hour: Int? = null
        var minute = 0
        for (i in tokens.indices) {
            val tok = tokens[i]
            val candidates = when {
                tok == "בשעה" || tok == "שעה" || tok == "ב" || tok == "at" -> i + 1
                tok.startsWith("ב") && tok.length > 1 && HebrewNumbers.wordValue(tok.substring(1)) != null -> i
                else -> -1
            }
            if (candidates < 0 || candidates >= tokens.size) continue
            val word = if (candidates == i) tokens[i].substring(1) else tokens[candidates]
            val v = HebrewNumbers.wordValue(word) ?: continue
            val parsedNum = HebrewNumbers.parse(listOf(word) + tokens.drop(candidates + 1), 0)
            val h = parsedNum?.first ?: v
            if (h !in 0..23) continue
            hour = h
            val after = candidates + (parsedNum?.second ?: 1)
            if (tokens.getOrNull(after) == COLON) tokens.getOrNull(after + 1)?.toIntOrNull()?.let { if (it in 0..59) minute = it }
            when (tokens.getOrNull(after)) {
                "וחצי" -> minute = 30
                "ורבע" -> minute = 15
            }
            break
        }
        val h = hour ?: return null
        val evening = tokens.any { it in setOf("בערב", "ערב", "בלילה", "אחהצ", "אחר", "pm", "evening", "tonight") }
        val morning = tokens.any { it in setOf("בבוקר", "בוקר", "am", "morning") }
        val adj = when {
            evening && h in 1..11 -> h + 12
            morning && h == 12 -> 0
            !evening && !morning && h in 1..6 -> h + 12 // "ב-3" with no hint means afternoon
            else -> h
        }
        return LocalTime.of(adj % 24, minute)
    }
}
