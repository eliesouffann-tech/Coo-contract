package com.nova.ai.contacts

import org.junit.Assert.*
import org.junit.Test

class ContactMatcherTest {
    private fun c(id: Long, name: String, starred: Boolean = false) = Contact(id, name, listOf(PhoneNumber("050000000$id", "mobile", true)), starred)
    private val book = listOf(c(1, "אייל כהן"), c(2, "אייל לוי"), c(3, "אמא"), c(4, "Yossi Levi"), c(5, "לאה גולן"), c(6, "דני"), c(7, "דנה"))

    @Test fun prefixedNameResolvesUniquely() {
        val r = ContactMatcher.resolve("לאמא", book)
        assertTrue(r is ContactResolution.Unique)
        assertEquals(3L, (r as ContactResolution.Unique).match.contact.id)
    }

    @Test fun duplicateFirstNamesAreAmbiguous() {
        val r = ContactMatcher.resolve("אייל", book)
        assertTrue(r is ContactResolution.Ambiguous)
        assertEquals(setOf(1L, 2L), (r as ContactResolution.Ambiguous).candidates.map { it.contact.id }.toSet())
    }

    @Test fun fullNameDisambiguates() {
        val r = ContactMatcher.resolve("אייל לוי", book)
        assertEquals(2L, (r as ContactResolution.Unique).match.contact.id)
    }

    @Test fun nameStartingWithLamedIsNotMangled() {
        val r = ContactMatcher.resolve("לאה", book)
        assertEquals(5L, (r as ContactResolution.Unique).match.contact.id)
    }

    @Test fun hebrewToLatinTransliteration() {
        val r = ContactMatcher.resolve("יוסי", book)
        assertTrue("got $r", r is ContactResolution.Unique)
        assertEquals(4L, (r as ContactResolution.Unique).match.contact.id)
    }

    @Test fun notFound() {
        assertEquals(ContactResolution.NotFound, ContactMatcher.resolve("שרגא", book))
        assertEquals(ContactResolution.NotFound, ContactMatcher.resolve("", book))
        assertEquals(ContactResolution.NotFound, ContactMatcher.resolve("אמא", emptyList()))
    }

    @Test fun similarShortNamesAreNotConfusedSilently() {
        // "דני" must pick דני exactly, not דנה.
        val r = ContactMatcher.resolve("דני", book)
        assertEquals(6L, (r as ContactResolution.Unique).match.contact.id)
    }
}
