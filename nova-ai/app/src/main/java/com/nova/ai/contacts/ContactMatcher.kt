package com.nova.ai.contacts

import com.nova.ai.core.HebrewText

data class PhoneNumber(val number: String, val label: String, val isPrimary: Boolean)
data class Contact(val id: Long, val displayName: String, val phones: List<PhoneNumber>, val starred: Boolean = false, val timesContacted: Int = 0, val nickname: String? = null)

data class ContactMatch(val contact: Contact, val score: Double)

sealed interface ContactResolution {
    data class Unique(val match: ContactMatch) : ContactResolution
    data class Ambiguous(val candidates: List<ContactMatch>) : ContactResolution
    data object NotFound : ContactResolution
}

/**
 * Matches a spoken/typed Hebrew or English name against contacts.
 * Handles prefixes ("לאייל"), final letters, niqqud, typos and Hebrew↔Latin transliteration ("אייל" ↔ "Eyal").
 */
object ContactMatcher {
    private const val MIN_SCORE = 0.62
    private const val AMBIGUITY_MARGIN = 0.08

    fun score(query: String, contact: Contact): Double {
        val names = listOfNotNull(contact.displayName, contact.nickname)
        var best = 0.0
        val qVariants = weightedVariants(query)
        for (name in names) {
            val n = HebrewText.normalize(name)
            val nTokens = n.split(' ').filter { it.isNotBlank() }
            for ((q, weight) in qVariants) {
                if (q.isBlank()) continue
                best = maxOf(best, weight * when {
                    n == q -> 1.0
                    nTokens.firstOrNull() == q -> 0.95
                    q.split(' ').size > 1 && n.startsWith(q) -> 0.93
                    nTokens.any { it == q } -> 0.9
                    else -> {
                        val tokenSim = nTokens.maxOfOrNull { HebrewText.similarity(it, q) } ?: 0.0
                        val fullSim = HebrewText.similarity(n, q)
                        val qs = HebrewText.phoneticSkeleton(q)
                        val phon = if (qs.length >= 2) nTokens.maxOfOrNull { t ->
                            val ts = HebrewText.phoneticSkeleton(t)
                            when {
                                ts == qs -> 0.86
                                ts.length >= 2 && HebrewText.levenshtein(ts, qs) == 1 && qs.length >= 3 -> 0.7
                                else -> 0.0
                            }
                        } ?: 0.0 else 0.0
                        maxOf(tokenSim * 0.88, fullSim * 0.85, phon)
                    }
                })
            }
        }
        // Small boosts for favourites / frequently contacted (break ties, never create matches).
        if (best >= MIN_SCORE) best += (if (contact.starred) 0.02 else 0.0) + minOf(contact.timesContacted, 50) / 5000.0
        return best
    }

    /**
     * Query variants with weights: the full query (and its de-prefixed forms) count fully; the
     * first-name-only fallback used for multi-word queries ("אייל לוי" → "אייל") is weighted down so
     * that the exact full name wins clearly over other people sharing the first name.
     */
    fun weightedVariants(query: String): List<Pair<String, Double>> {
        val tokens = HebrewText.tokens(query)
        if (tokens.isEmpty()) return emptyList()
        val full = linkedSetOf(tokens.joinToString(" "))
        HebrewText.stems(tokens.first()).forEach { stem -> full += (listOf(stem) + tokens.drop(1)).joinToString(" ") }
        val out = full.map { it to 1.0 }.toMutableList()
        if (tokens.size > 1) HebrewText.stems(tokens.first()).filter { it !in full }.forEach { out += it to 0.8 }
        return out
    }

    fun queryVariants(query: String): List<String> {
        val tokens = HebrewText.tokens(query)
        if (tokens.isEmpty()) return emptyList()
        val out = linkedSetOf(tokens.joinToString(" "))
        HebrewText.stems(tokens.first()).forEach { stem -> out += (listOf(stem) + tokens.drop(1)).joinToString(" ") }
        if (tokens.size > 1) HebrewText.stems(tokens.first()).forEach { out += it }
        return out.toList()
    }

    fun rank(query: String, contacts: List<Contact>, limit: Int = 5): List<ContactMatch> =
        contacts.asSequence().map { ContactMatch(it, score(query, it)) }
            .filter { it.score >= MIN_SCORE }.sortedByDescending { it.score }.take(limit).toList()

    fun resolve(query: String, contacts: List<Contact>): ContactResolution {
        val ranked = rank(query, contacts)
        if (ranked.isEmpty()) return ContactResolution.NotFound
        val top = ranked.first()
        val close = ranked.filter { top.score - it.score < AMBIGUITY_MARGIN }
        // Several contacts with the same first name ("אייל כהן" / "אייל לוי") → ask the user.
        return if (close.size > 1) ContactResolution.Ambiguous(close) else ContactResolution.Unique(top)
    }
}
