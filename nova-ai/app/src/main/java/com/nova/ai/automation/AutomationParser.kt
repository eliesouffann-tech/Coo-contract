package com.nova.ai.automation

import com.nova.ai.core.HebrewNumbers
import com.nova.ai.core.HebrewText
import com.nova.ai.core.HebrewTimeParser
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.time.DayOfWeek

/**
 * Offline parser turning Hebrew automation sentences into [AutomationSpec]s. Examples it handles:
 *  "בכל בוקר בשעה שבע תסכמי לי את המיילים החשובים"
 *  "בכל יום ראשון תבדקי אם יש תמונות כפולות"
 *  "כשאני מקבל הודעה חשובה תקריאי לי אותה באוזניות"
 *  "כשאני מחבר אוזניות בלוטות' תציעי להפעיל את NOVA LIVE"
 *  "בכל ערב תסכמי לי את ההודעות והשיחות שלא עניתי עליהן"
 *  "כשמגיע מסמך חדש תציעי לי באיזו תיקייה לשמור אותו"
 */
object AutomationParser {
    data class Parsed(val name: String, val spec: AutomationSpec)

    fun parse(text: String): Parsed? {
        val n = HebrewText.normalize(text)
        val tokens = n.split(' ')
        val trigger = parseTrigger(n, tokens) ?: return null
        val actions = parseActions(n)
        if (actions.isEmpty()) return null
        return Parsed(text.trim().take(60), AutomationSpec(trigger, actions = actions))
    }

    private fun parseTrigger(n: String, tokens: List<String>): Trigger? {
        if (Regex("(מחבר|מתחבר|מתחברות|חיבור).*(אוזניות|בלוטות|בלוטוס)|headphones? (connect|are connected)").containsMatchIn(n)) return Trigger.OnHeadsetConnected
        if (Regex("(כשמגיע|כשיגיע|כשנוסף|כשיש) (מסמך|קובץ)|new document").containsMatchIn(n)) return Trigger.OnNewDocument
        if (Regex("(כש|כאשר)\\S*.*(מקבל|מגיעה|נכנסת|מגיע).*(הודעה|הודעות)|when i (get|receive) .*message").containsMatchIn(n)) {
            return Trigger.OnNotification(importantOnly = n.contains("חשוב") || n.contains("important") || n.contains("דחופ") || n.contains("דחוף"))
        }
        val days = mutableListOf<Int>()
        val parser = HebrewTimeParser()
        tokens.forEachIndexed { i, t ->
            if ((t == "יום" || t == "ביום" || t == "בימי") && i + 1 < tokens.size) parser.dayOfWeek(tokens[i + 1])?.let { days += it.value }
        }
        if (n.contains("בכל שבת") || n.contains("כל שבת")) days += DayOfWeek.SATURDAY.value
        val time = parser.clockTime(tokens)
        val defaultHour = when {
            n.contains("בוקר") -> 8; n.contains("צהריים") || n.contains("צהרים") -> 13
            n.contains("ערב") -> 20; n.contains("לילה") -> 22; else -> 9
        }
        val recurring = n.contains("בכל") || n.contains("כל יום") || n.contains("every") || days.isNotEmpty()
        if (!recurring) return null
        val explicitHour = Regex("בשעה (\\S+)").find(n)?.groupValues?.get(1)?.let { HebrewNumbers.wordValue(it) }
        val hour = time?.hour ?: explicitHour ?: defaultHour
        val fixedHour = if (n.contains("בוקר") && hour > 12) hour - 12 else hour
        return Trigger.Daily(fixedHour, time?.minute ?: 0, days.distinct())
    }

    private fun parseActions(n: String): List<AutomationAction> {
        val out = mutableListOf<AutomationAction>()
        val unanswered = n.contains("לא עניתי") || n.contains("שלא נענו") || n.contains("missed")
        when {
            Regex("(סכם|תסכמ|סיכום).*(מייל|דואר|אימייל)|summar.*email").containsMatchIn(n) && !unanswered ->
                out += AutomationAction("search_emails", buildJsonObject { put("important_only", true); put("max_results", 10); put("summarize", true) })
            Regex("(סכם|תסכמ|סיכום).*(הודעות|שיחות)|unanswered|missed").containsMatchIn(n) ->
                out += AutomationAction("generate_daily_summary", buildJsonObject { put("unanswered_only", true) })
            n.contains("סיכום יומי") || n.contains("לוז") || n.contains("לו\"ז") ->
                out += AutomationAction("generate_daily_summary", buildJsonObject { })
        }
        if (Regex("(תמונות|תמונה) (כפולות|כפולה|דומות)|duplicate photo").containsMatchIn(n)) out += AutomationAction("find_duplicate_photos", buildJsonObject { })
        if (Regex("(קבצים|מסמכים) כפולים|duplicate file").containsMatchIn(n)) out += AutomationAction("find_duplicate_files", buildJsonObject { })
        if (Regex("(אחסון|נפח|זיכרון הטלפון|storage)").containsMatchIn(n)) out += AutomationAction("scan_storage", buildJsonObject { })
        if (Regex("(תקריא|הקרא|תקרא|read).*(אות|הודעה|it)").containsMatchIn(n)) out += AutomationAction(InternalActions.SPEAK_NOTIFICATION)
        if (Regex("(תציע|הצע|תפעיל|suggest).*(nova live|לייב|live)").containsMatchIn(n)) out += AutomationAction(InternalActions.SUGGEST_LIVE)
        if (Regex("(תיקייה|תיקיה|לשמור|folder)").containsMatchIn(n) && (n.contains("מסמך") || n.contains("document"))) {
            if (out.none { it.tool == "classify_documents" }) out += AutomationAction("classify_documents", buildJsonObject { put("new_only", true); put("apply", false) })
        }
        if (out.isEmpty() && Regex("(תזכיר|תזכורת|remind)").containsMatchIn(n)) {
            out += AutomationAction(InternalActions.NOTIFY, buildJsonObject { put("text", JsonPrimitive(n)) })
        }
        return out
    }
}
