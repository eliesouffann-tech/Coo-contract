package com.nova.ai.voice

import com.nova.ai.email.Mime
import com.nova.ai.email.Pkce
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.sin

class VoiceUtilsTest {
    @Test fun speechChunksSplitSentencesAndLongText() {
        assertEquals(listOf("שלום.", "מה שלומך?"), SpeechText.chunks("שלום. מה שלומך?"))
        val long = (1..80).joinToString(" ") { "מילה$it" }
        val chunks = SpeechText.chunks(long, 100)
        assertTrue(chunks.all { it.length <= 100 })
        assertEquals(long.replace(" ", ""), chunks.joinToString("").replace(" ", ""))
    }

    @Test fun vadDetectsSustainedSpeechOnly() {
        val vad = EnergyVad()
        val silence = ShortArray(320)
        val speech = ShortArray(320) { (8000 * sin(it / 5.0)).toInt().toShort() }
        repeat(20) { assertFalse(vad.feed(silence)) }
        val results = (1..8).map { vad.feed(speech) }
        assertFalse(results.first()); assertTrue(results.last())
        assertEquals(-90.0, vad.rmsDb(silence), 0.0)
    }

    @Test fun pkceIsRfc7636() {
        // RFC 7636 appendix B test vector.
        assertEquals("E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM", Pkce.challenge("dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk"))
        val v = Pkce.verifier()
        assertTrue(v.length in 43..128); assertTrue(v.matches(Regex("[A-Za-z0-9_-]+")))
    }

    @Test fun mimeEncodesHebrewSubject() {
        val raw = Mime.build(listOf("a@b.com"), "שלום", "גוף")
        assertTrue(raw.contains("Subject: =?UTF-8?B?"))
        assertTrue(raw.contains("To: a@b.com"))
        assertEquals("שלום", String(Mime.decodeBase64Url(Mime.base64Url("שלום")), Charsets.UTF_8))
    }
}
