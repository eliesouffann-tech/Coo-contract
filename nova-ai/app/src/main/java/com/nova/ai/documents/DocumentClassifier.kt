package com.nova.ai.documents

import com.nova.ai.core.HebrewText
import java.time.LocalDate

data class Classification(val category: String, val confidence: Double, val date: LocalDate?, val keywords: List<String>)

/**
 * Bilingual keyword classifier for documents (Hebrew + English). Deterministic and offline; an AI provider
 * may refine results but is never required.
 */
object DocumentClassifier {
    const val UNCLASSIFIED = "מסמכים לא מסווגים"

    val rules: Map<String, List<String>> = linkedMapOf(
        "חשבוניות" to listOf("חשבונית", "חשבונית מס", "קבלה", "invoice", "receipt", "סכום לתשלום", "מעמ", "vat", "total due", "עוסק מורשה"),
        "הצעות מחיר" to listOf("הצעת מחיר", "הצעה", "quotation", "quote", "proposal", "תוקף ההצעה"),
        "חוזים" to listOf("חוזה", "הסכם", "contract", "agreement", "הצדדים", "שכירות", "נספח", "terms and conditions", "חתימה"),
        "ביטוחים" to listOf("ביטוח", "פוליסה", "insurance", "policy", "מבוטח", "פרמיה", "כיסוי", "הראל", "מגדל", "כלל ביטוח", "הפניקס"),
        "רפואי" to listOf("רפואי", "מרפאה", "בדיקת דם", "מרשם", "רופא", "קופת חולים", "מכבי", "כללית", "מאוחדת", "לאומית", "medical", "prescription", "diagnosis", "hospital", "אבחנה"),
        "תעודות" to listOf("תעודה", "תעודת", "certificate", "diploma", "דרכון", "passport", "תעודת זהות", "רישיון", "license", "תעודת לידה"),
        "לימודים" to listOf("אוניברסיטה", "מכללה", "סטודנט", "קורס", "ציון", "מבחן", "תרגיל", "סילבוס", "university", "course", "exam", "homework", "lecture", "assignment"),
        "עבודה" to listOf("תלוש", "תלוש שכר", "משכורת", "מעסיק", "עובד", "פרויקט", "דוח", "ישיבה", "payslip", "salary", "employer", "project", "meeting minutes", "report", "קורות חיים", "resume", "cv"),
        "אישי" to listOf("אישי", "משפחה", "חתונה", "יום הולדת", "personal", "family", "מכתב"),
    )

    private val datePatterns = listOf(
        Regex("(\\d{1,2})[./-](\\d{1,2})[./-](\\d{4})") to "dmy",
        Regex("(\\d{4})[./-](\\d{1,2})[./-](\\d{1,2})") to "ymd",
        Regex("(\\d{1,2})[./-](\\d{1,2})[./-](\\d{2})(?!\\d)") to "dmy2",
    )

    fun detectDate(text: String): LocalDate? {
        for ((re, kind) in datePatterns) {
            for (m in re.findAll(text)) {
                val (a, b, c) = m.destructured
                val d = runCatching {
                    when (kind) {
                        "ymd" -> LocalDate.of(a.toInt(), b.toInt(), c.toInt())
                        "dmy2" -> LocalDate.of(2000 + c.toInt(), b.toInt(), a.toInt())
                        else -> LocalDate.of(c.toInt(), b.toInt(), a.toInt())
                    }
                }.getOrNull()
                if (d != null && d.year in 1990..2100) return d
            }
        }
        return null
    }

    fun classify(fileName: String, text: String, allowedCategories: List<String> = rules.keys.toList()): Classification {
        val hay = HebrewText.normalize("$fileName $fileName ${text.take(20_000)}")
        var best = UNCLASSIFIED
        var bestScore = 0.0
        val found = mutableListOf<String>()
        for ((cat, words) in rules) {
            if (cat !in allowedCategories) continue
            var score = 0.0
            for (w in words) {
                val nw = HebrewText.normalize(w)
                val count = Regex("(^|\\s|[והבלמש])" + Regex.escape(nw)).findAll(hay).count()
                if (count > 0) { score += minOf(count, 5) * (if (nw.contains(' ')) 2.0 else 1.0); found += w }
            }
            if (score > bestScore) { bestScore = score; best = cat }
        }
        val confidence = (bestScore / 6.0).coerceAtMost(1.0)
        return Classification(if (bestScore >= 1.0) best else UNCLASSIFIED, confidence, detectDate(text), found.distinct().take(5))
    }
}

/** Generates meaningful, filesystem-safe names: "חשבוניות_2026-03-14_חשבונית מס.pdf". */
object FilenameGenerator {
    private val illegal = Regex("[\\\\/:*?\"<>|\\p{Cntrl}]")

    fun sanitize(s: String) = illegal.replace(s, " ").replace(Regex("\\s+"), " ").trim().take(60)

    fun generate(originalName: String, c: Classification, fallbackDate: LocalDate, existing: Set<String> = emptySet()): String {
        val ext = originalName.substringAfterLast('.', "").takeIf { it.length in 1..5 }?.lowercase()
        val date = (c.date ?: fallbackDate).toString()
        val topic = c.keywords.firstOrNull()?.let(::sanitize)?.ifBlank { null } ?: sanitize(originalName.substringBeforeLast('.')).take(30)
        val category = if (c.category == DocumentClassifier.UNCLASSIFIED) "מסמך" else c.category
        val base = sanitize("${category}_${date}_$topic")
        var candidate = if (ext != null) "$base.$ext" else base
        var i = 2
        while (candidate in existing) { candidate = if (ext != null) "${base}_$i.$ext" else "${base}_$i"; i++ }
        return candidate
    }
}
