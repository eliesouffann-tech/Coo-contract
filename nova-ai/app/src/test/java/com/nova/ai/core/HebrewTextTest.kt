package com.nova.ai.core

import org.junit.Assert.*
import org.junit.Test

class HebrewTextTest {
    @Test fun normalizeRemovesNiqqudAndPunctuationButKeepsFinals() {
        assertEquals("שלום עולם", HebrewText.normalize("שָׁלוֹם, עוֹלָם!"))
        assertEquals("היום", HebrewText.normalize("היום"))
        assertEquals("eyal cohen", HebrewText.normalize("  Eyal   COHEN "))
    }

    @Test fun stemsStripPrefixes() {
        val s = HebrewText.stems("לאייל")
        assertTrue(s.contains("אייל"))
        assertEquals("לאייל", s.first())
        assertTrue(HebrewText.stems("ומשה").contains("משה"))
        // Never strip down to a single letter.
        assertFalse(HebrewText.stems("לי").contains("י"))
    }

    @Test fun similarityFoldsFinalLetters() {
        assertEquals(1.0, HebrewText.similarity("שלום", "שלומ"), 1e-9)
        assertTrue(HebrewText.similarity("אייל", "איל") > 0.7)
        assertEquals(3, HebrewText.levenshtein("kitten", "sitting"))
    }

    @Test fun phoneticSkeletonMatchesTransliteration() {
        assertEquals(HebrewText.phoneticSkeleton("אייל"), HebrewText.phoneticSkeleton("Eyal"))
        assertEquals(HebrewText.phoneticSkeleton("יוסי"), HebrewText.phoneticSkeleton("Yossi"))
        assertEquals(HebrewText.phoneticSkeleton("שירן"), HebrewText.phoneticSkeleton("Shiran"))
    }

    @Test fun containsHebrew() {
        assertTrue(HebrewText.containsHebrew("hello שלום"))
        assertFalse(HebrewText.containsHebrew("hello"))
    }
}
