package com.nova.ai.core

/**
 * Hebrew-aware text utilities used for contact matching, intent parsing and classification.
 * Pure Kotlin — fully unit-testable on the JVM.
 */
object HebrewText {
    private val niqqud = Regex("[\\u0591-\\u05C7]")
    private val punctuation = Regex("[\\p{Punct}״׳\"'`´’‘“”…،]+")
    private val spaces = Regex("\\s+")
    private val finals = mapOf('ך' to 'כ', 'ם' to 'מ', 'ן' to 'נ', 'ף' to 'פ', 'ץ' to 'צ')

    /** Prepositional / conjunctive prefixes that can be glued to a Hebrew name ("לאייל", "ומשה"). */
    private val prefixes = listOf("וכש", "שב", "של", "ול", "וה", "וב", "ומ", "כש", "ל", "ה", "ו", "ב", "מ", "ש", "כ")

    fun isHebrew(c: Char) = c in 'א'..'ת'
    fun containsHebrew(s: String) = s.any(::isHebrew)

    fun normalize(input: String): String {
        val noMarks = niqqud.replace(input, "")
        val sb = StringBuilder(noMarks.length)
        // Final letters are kept so normalized text still matches Hebrew literals ("היום", "שתיים").
        for (ch in noMarks) sb.append(ch.lowercaseChar())
        return spaces.replace(punctuation.replace(sb.toString(), " "), " ").trim()
    }

    /** Folds final letters only (no lowercasing / punctuation changes). */
    fun foldFinals(s: String): String = s.map { finals[it] ?: it }.joinToString("")

    fun tokens(input: String): List<String> = normalize(input).split(' ').filter { it.isNotBlank() }

    /** All plausible stems of a single word after removing Hebrew prefixes (keeps the original first). */
    fun stems(word: String): List<String> {
        val w = normalize(word)
        val out = linkedSetOf(w)
        if (containsHebrew(w)) {
            for (p in prefixes) {
                if (w.startsWith(p) && w.length - p.length >= 2) out += w.substring(p.length)
            }
        }
        return out.toList()
    }

    fun levenshtein(a: String, b: String): Int {
        if (a == b) return 0
        if (a.isEmpty()) return b.length
        if (b.isEmpty()) return a.length
        var prev = IntArray(b.length + 1) { it }
        var cur = IntArray(b.length + 1)
        for (i in 1..a.length) {
            cur[0] = i
            for (j in 1..b.length) {
                val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                cur[j] = minOf(cur[j - 1] + 1, prev[j] + 1, prev[j - 1] + cost)
            }
            val t = prev; prev = cur; cur = t
        }
        return prev[b.length]
    }

    /** 0..1 similarity based on edit distance. */
    fun similarity(a0: String, b0: String): Double {
        val a = foldFinals(a0); val b = foldFinals(b0)
        val max = maxOf(a.length, b.length)
        if (max == 0) return 1.0
        return 1.0 - levenshtein(a, b).toDouble() / max
    }

    private val hebToLatin = mapOf(
        'א' to "", 'ב' to "b", 'ג' to "g", 'ד' to "d", 'ה' to "", 'ו' to "v", 'ז' to "z", 'ח' to "h",
        'ט' to "t", 'י' to "y", 'כ' to "k", 'ל' to "l", 'מ' to "m", 'נ' to "n", 'ס' to "s", 'ע' to "",
        'פ' to "p", 'צ' to "z", 'ק' to "k", 'ר' to "r", 'ש' to "s", 'ת' to "t",
    )

    /**
     * Phonetic consonant skeleton allowing "אייל" to match "Eyal", "יוסי" to match "Yossi".
     * Vowels and semi-vowels (ו/י, w/y) inside a word are dropped; consecutive duplicates collapse.
     */
    fun phoneticSkeleton(input: String): String {
        val n = foldFinals(normalize(input)).replace(" ", "")
        val sb = StringBuilder()
        n.forEachIndexed { i, c ->
            val mapped: String = when {
                isHebrew(c) -> {
                    val base = hebToLatin[c] ?: ""
                    if ((c == 'ו' || c == 'י') && i > 0) "" else base
                }
                c in 'a'..'z' -> when (c) {
                    'a', 'e', 'i', 'o', 'u' -> ""
                    'y', 'w' -> if (i == 0) "y" else ""
                    'c' -> "k"; 'q' -> "k"; 'x' -> "ks"; 'f' -> "p"; 'v' -> "v"; 'j' -> "y"
                    else -> c.toString()
                }
                else -> ""
            }
            for (m in mapped) if (sb.isEmpty() || sb.last() != m) sb.append(m)
        }
        // "sh"/"ch"/"kh"/"ph"/"th" digraphs from Latin collapse to the Hebrew single consonant.
        return sb.toString().replace("sh", "s").replace("ch", "h").replace("kh", "k").replace("ph", "p").replace("th", "t")
    }
}
