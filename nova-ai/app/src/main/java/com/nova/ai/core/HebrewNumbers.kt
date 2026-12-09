package com.nova.ai.core

/** Parses Hebrew number words (both genders) and digits. */
object HebrewNumbers {
    private val units = mapOf(
        "אפס" to 0, "אחת" to 1, "אחד" to 1, "שתיים" to 2, "שתים" to 2, "שניים" to 2, "שנים" to 2, "שתי" to 2, "שני" to 2,
        "שלוש" to 3, "שלושה" to 3, "שלש" to 3, "ארבע" to 4, "ארבעה" to 4, "חמש" to 5, "חמישה" to 5, "חמשה" to 5,
        "שש" to 6, "שישה" to 6, "ששה" to 6, "שבע" to 7, "שבעה" to 7, "שמונה" to 8, "תשע" to 9, "תשעה" to 9,
        "עשר" to 10, "עשרה" to 10,
    )
    private val tens = mapOf("עשרים" to 20, "שלושים" to 30, "ארבעים" to 40, "חמישים" to 50)

    /** Returns the numeric value of a single word ("שבע" → 7, "12" → 12), stripping a ב/ל/ה prefix. */
    fun wordValue(raw: String): Int? {
        val w = HebrewText.normalize(raw).removePrefix("ה")
        w.toIntOrNull()?.let { return it }
        for (s in HebrewText.stems(w)) {
            units[s]?.let { return it }
            tens[s]?.let { return it }
            s.toIntOrNull()?.let { return it }
        }
        return null
    }

    /**
     * Parses a number from a token list starting at [start]. Supports "אחת עשרה" (11), "עשרים וחמש" (25).
     * Returns value and number of tokens consumed.
     */
    fun parse(tokens: List<String>, start: Int): Pair<Int, Int>? {
        if (start >= tokens.size) return null
        val first = wordValue(tokens[start]) ?: return null
        var value = first
        var used = 1
        if (first in 1..9 && start + 1 < tokens.size) {
            val next = HebrewText.normalize(tokens[start + 1])
            if (next == "עשרה" || next == "עשר") { value = first + 10; used = 2 }
        }
        if (first >= 20 && first % 10 == 0 && start + used < tokens.size) {
            val next = HebrewText.normalize(tokens[start + used])
            if (next.startsWith("ו")) {
                wordValue(next.removePrefix("ו"))?.takeIf { it in 1..9 }?.let { value += it; used++ }
            }
        }
        return value to used
    }
}
