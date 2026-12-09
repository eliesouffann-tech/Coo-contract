package com.nova.ai.agents

import com.nova.ai.core.HebrewText

enum class IntentType {
    CALL, READ_MESSAGES, REPLY, LAST_EMAIL, SUMMARIZE_EMAILS, SEND_EMAIL, TIDY_PHONE, SCAN_STORAGE,
    DUPLICATE_PHOTOS, SIMILAR_PHOTOS, DUPLICATE_FILES, CLASSIFY_DOCUMENTS, REMINDER, CALENDAR_EVENT, CALENDAR_TODAY,
    DAILY_SUMMARY, AUTOMATION, REMEMBER, STOP, START_LIVE, YES, NO, GREETING, HELP, UNKNOWN,
}

data class LocalIntent(val type: IntentType, val slots: Map<String, String> = emptyMap())

/**
 * Rule-based Hebrew/English intent recognition used offline and when no AI provider is configured.
 * Deterministic and fully unit-tested; covers the core phone-management commands.
 */
object LocalIntentParser {
    private val wake = Regex("^(היי |הי |הלו )?(nova|נובה|נובא)[,:!]?\\s*", RegexOption.IGNORE_CASE)
    private val filler = Regex("(?<![\\p{L}\\p{N}])(בבקשה|עכשיו|רגע|please)(?![\\p{L}\\p{N}])")

    fun clean(text: String) = filler.replace(wake.replace(text.trim(), ""), "").replace(Regex("\\s+"), " ").trim().trimEnd('.', '!', '?')

    /** "אני חוזר אליו" (said about a third person) → "אני חוזר אליך" (said to them). */
    fun toSecondPerson(msg: String): String {
        val swaps = mapOf("אליו" to "אליך", "אליה" to "אלייך", "אותו" to "אותך", "אותה" to "אותך", "לו" to "לך", "לה" to "לך", "שלו" to "שלך", "שלה" to "שלך", "איתו" to "איתך", "איתה" to "איתך")
        return msg.split(' ').joinToString(" ") { w -> swaps[w] ?: w }
    }

    fun parse(raw: String): LocalIntent {
        val t = clean(raw)
        val n = HebrewText.normalize(t)
        if (n.isBlank()) return LocalIntent(IntentType.UNKNOWN)

        if (Regex("^(כן|כן בבקשה|בטח|אשר|תאשר|תאשרי|מאשר|מאשרת|יאללה|סבבה|yes|ok|okay|confirm)$").matches(n)) return LocalIntent(IntentType.YES)
        if (Regex("^(לא|לא תודה|אל תעשה|אל תעשי|no|cancel|ביטול)$").matches(n)) return LocalIntent(IntentType.NO)
        if (Regex("^(עצור|עצרי|תפסיק|תפסיקי|תעצור|תעצרי|די|stop|עצירת חירום)(?![\\p{L}\\p{N}])").containsMatchIn(n)) return LocalIntent(IntentType.STOP)

        Regex("^(תתקשר|תתקשרי|התקשר|התקשרי|חייג|חייגי|תחייג|תחייגי)\\s+(אל\\s+|ל)?(.+)$").find(n)?.let {
            // Keep a glued "ל" prefix: ContactMatcher strips it itself, so "לאה" or "ליאור" are not mangled.
            val name = if (it.groupValues[2].startsWith("אל")) it.groupValues[3] else it.groupValues[2] + it.groupValues[3]
            return LocalIntent(IntentType.CALL, mapOf("name" to name.trim()))
        }
        Regex("^call (.+)$").find(n)?.let { return LocalIntent(IntentType.CALL, mapOf("name" to it.groupValues[1])) }

        if (n.startsWith("בכל ") || n.startsWith("כל בוקר") || n.startsWith("כל ערב") || Regex("^(כש|כאשר)\\S*").containsMatchIn(n) && Regex("(תקריא|תסכמ|תציע|תבדק|תזכיר|תשלח|תודיע)").containsMatchIn(n) ||
            n.startsWith("every ") || n.startsWith("when i ")) return LocalIntent(IntentType.AUTOMATION, mapOf("text" to t))

        Regex("^(תגיד|תגידי|תכתוב|תכתבי|תענה|תעני|תשיב|תשיבי|תשלח|תשלחי)\\s+(לו|לה|ל(\\S+))\\s+(ש|כי )(.+)$").find(n)?.let {
            val sender = it.groupValues[3].ifBlank { null }
            val msg = toSecondPerson(it.groupValues[5]).trim()
            return LocalIntent(IntentType.REPLY, buildMap { put("message", msg); sender?.let { s -> put("sender", s) } })
        }
        Regex("^(תענה|תעני|reply)\\s*[:：]?\\s+(.+)$").find(n)?.let { return LocalIntent(IntentType.REPLY, mapOf("message" to it.groupValues[2])) }

        Regex("^(תשלח|תשלחי|שלח|שלחי)\\s+(מייל|אימייל|דואל|email)\\s+(אל\\s+|ל)(.+?)\\s+(ש|כי |שאני)(.+)$").find(n)?.let {
            val body = (if (it.groupValues[5] == "שאני") "אני" else "") + it.groupValues[6]
            return LocalIntent(IntentType.SEND_EMAIL, mapOf("recipient" to it.groupValues[4].trim(), "body" to body.trim()))
        }

        if (Regex("(תקרא|תקראי|תקריא|תקריאי|הקרא|הקריאי|קרא|read).*(הודע|וואטסאפ|ווטסאפ|whatsapp|sms|טלגרם|message)").containsMatchIn(n) ||
            Regex("^(מה|יש) (ההודעה|הודעות) (האחרונה|חדשות)").containsMatchIn(n)) {
            val app = when { Regex("וואטסאפ|ווטסאפ|whatsapp").containsMatchIn(n) -> "whatsapp"; n.contains("טלגרם") || n.contains("telegram") -> "telegram"; n.contains("sms") -> "sms"; else -> "" }
            return LocalIntent(IntentType.READ_MESSAGES, mapOf("app" to app, "limit" to if (n.contains("אחרונה") || n.contains("last")) "1" else "5"))
        }

        if (Regex("(מי שלח|ממי (קיבלתי|הגיע)|מייל (אחרון|האחרון)|המייל האחרון|last email)").containsMatchIn(n)) return LocalIntent(IntentType.LAST_EMAIL)
        if (Regex("(תסכם|תסכמי|סכם|סכמי|סיכום|summari[sz]e).*(מייל|מיילים|אימייל|דואר|email)").containsMatchIn(n))
            return LocalIntent(IntentType.SUMMARIZE_EMAILS, mapOf("today" to (n.contains("היום") || n.contains("today")).toString(), "important" to (n.contains("חשוב") || n.contains("important")).toString()))

        if (Regex("(סדר|תסדר|תסדרי|סדרי).*(טלפון|במכשיר|בטלפון|phone)|tidy (up )?(my )?phone|clean (up )?(my )?phone").containsMatchIn(n)) return LocalIntent(IntentType.TIDY_PHONE)
        if (Regex("(תמונות|תמונה) (כפולות|כפולה)|כפילויות (בתמונות|בגלריה)|duplicate photos").containsMatchIn(n)) return LocalIntent(IntentType.DUPLICATE_PHOTOS)
        if (Regex("(תמונות|תמונה) (דומות|מטושטשות|מטושטשת)|similar photos|blurry").containsMatchIn(n)) return LocalIntent(IntentType.SIMILAR_PHOTOS)
        if (Regex("(קבצים|מסמכים) כפולים|duplicate files").containsMatchIn(n)) return LocalIntent(IntentType.DUPLICATE_FILES)
        if (Regex("(סווג|תסווג|תסווגי|סדר|תסדר|תסדרי|ארגן|תארגן|תארגני).*(מסמכים|קבצים)|classify (my )?documents").containsMatchIn(n)) return LocalIntent(IntentType.CLASSIFY_DOCUMENTS)
        if (Regex("(אחסון|נפח|מקום פנוי|זיכרון פנוי|storage|כמה מקום)").containsMatchIn(n)) return LocalIntent(IntentType.SCAN_STORAGE)

        Regex("^(תזכור|תזכרי|זכור|זכרי|remember)( ש| that |\\s)(.+)$").find(n)?.let {
            val fact = it.groupValues[3]
            val parts = fact.split(Regex(" (הוא|היא|זה|זו|is) "), limit = 2)
            return LocalIntent(IntentType.REMEMBER, if (parts.size == 2) mapOf("key" to parts[0].trim(), "value" to parts[1].trim()) else mapOf("key" to fact.take(30), "value" to fact))
        }
        Regex("^(תזכיר|תזכירי|הזכר|הזכירי|remind)( לי| me)?\\s+(.+)$").find(n)?.let { return LocalIntent(IntentType.REMINDER, mapOf("text" to it.groupValues[3])) }
        Regex("^(תקבע|תקבעי|קבע|קבעי|צור|תיצור|תיצרי|schedule)\\s+(לי\\s+)?(פגישה|אירוע|meeting|event)\\s*(.*)$").find(n)?.let { return LocalIntent(IntentType.CALENDAR_EVENT, mapOf("text" to it.groupValues[4])) }
        if (Regex("(מה יש לי|מה הלוז|מה הלו\"ז|לוז|יומן|פגישות) (היום|מחר)|what.*(today|calendar)").containsMatchIn(n)) return LocalIntent(IntentType.CALENDAR_TODAY, mapOf("tomorrow" to n.contains("מחר").toString()))
        if (Regex("(סיכום יומי|סיכום של היום|daily summary|מה פספסתי|שלא עניתי)").containsMatchIn(n)) return LocalIntent(IntentType.DAILY_SUMMARY, mapOf("unanswered" to n.contains("לא עניתי").toString()))
        if (Regex("(nova live|נובה לייב|מצב לייב|שיחה רציפה|live mode)").containsMatchIn(n)) return LocalIntent(IntentType.START_LIVE)
        if (Regex("^(שלום|היי|הי|בוקר טוב|ערב טוב|מה נשמע|hello|hi|hey)(?![\\p{L}\\p{N}])").containsMatchIn(n)) return LocalIntent(IntentType.GREETING)
        if (Regex("(מה את יודעת|מה אתה יודע|עזרה|help|מה אפשר)").containsMatchIn(n)) return LocalIntent(IntentType.HELP)
        return LocalIntent(IntentType.UNKNOWN, mapOf("text" to t))
    }
}
