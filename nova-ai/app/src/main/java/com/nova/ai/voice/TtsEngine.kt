package com.nova.ai.voice

import android.content.Context
import android.media.AudioAttributes
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import com.nova.ai.agents.AgentStateHolder
import com.nova.ai.agents.SphereState
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

enum class TtsStatus { INITIALIZING, READY, LANGUAGE_MISSING, UNAVAILABLE }

object SpeechText {
    /** Splits text into sentence-sized chunks so speech starts quickly and can be interrupted between chunks. */
    fun chunks(text: String, max: Int = 220): List<String> {
        val sentences = text.replace("\n", ". ").split(Regex("(?<=[.!?…])\\s+")).map { it.trim() }.filter { it.isNotBlank() }
        val out = mutableListOf<String>()
        for (s in sentences) {
            if (s.length <= max) { out += s; continue }
            var rest = s
            while (rest.length > max) {
                val cut = rest.lastIndexOf(' ', max).takeIf { it > 40 } ?: max
                out += rest.substring(0, cut).trim(); rest = rest.substring(cut).trim()
            }
            if (rest.isNotBlank()) out += rest
        }
        return out
    }
}

@Singleton
class TtsEngine @Inject constructor(
    @ApplicationContext private val context: Context,
    private val state: AgentStateHolder,
) {
    private var tts: TextToSpeech? = null
    private val ready = CompletableDeferred<Boolean>()
    private val waiters = ConcurrentHashMap<String, CompletableDeferred<Boolean>>()
    private val mutex = Mutex()
    private val _status = MutableStateFlow(TtsStatus.INITIALIZING)
    val status: StateFlow<TtsStatus> = _status
    @Volatile var speaking = false; private set

    private fun ensure() {
        if (tts != null) return
        tts = TextToSpeech(context) { code ->
            if (code == TextToSpeech.SUCCESS) {
                tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                    override fun onStart(id: String) { speaking = true; state.set(SphereState.SPEAKING) }
                    override fun onDone(id: String) { waiters.remove(id)?.complete(true) }
                    @Deprecated("Deprecated in Java") override fun onError(id: String) { waiters.remove(id)?.complete(false) }
                    override fun onStop(id: String, interrupted: Boolean) { waiters.remove(id)?.complete(false) }
                    override fun onRangeStart(id: String, start: Int, end: Int, frame: Int) { state.level(0.35f + (frame % 7) / 14f) }
                })
                ready.complete(true); _status.value = TtsStatus.READY
            } else { ready.complete(false); _status.value = TtsStatus.UNAVAILABLE }
        }
    }

    suspend fun configure(languageTag: String, rate: Float, pitch: Float, voiceName: String, communicationRoute: Boolean): TtsStatus {
        ensure()
        if (!ready.await()) return TtsStatus.UNAVAILABLE
        val t = tts!!
        val locale = Locale.forLanguageTag(languageTag)
        val r = t.setLanguage(locale)
        if (r == TextToSpeech.LANG_MISSING_DATA || r == TextToSpeech.LANG_NOT_SUPPORTED) { _status.value = TtsStatus.LANGUAGE_MISSING; return _status.value }
        if (voiceName.isNotBlank()) t.voices?.firstOrNull { it.name == voiceName }?.let { t.voice = it }
        t.setSpeechRate(rate); t.setPitch(pitch)
        t.setAudioAttributes(AudioAttributes.Builder()
            .setUsage(if (communicationRoute) AudioAttributes.USAGE_VOICE_COMMUNICATION else AudioAttributes.USAGE_ASSISTANT)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
        _status.value = TtsStatus.READY
        return TtsStatus.READY
    }

    fun voices(languageTag: String): List<String> = runCatching {
        val lang = Locale.forLanguageTag(languageTag).language
        tts?.voices?.filter { it.locale.language == lang || (lang == "he" && it.locale.language == "iw") }?.map { it.name }?.sorted()
    }.getOrNull().orEmpty()

    /** Speaks [text] chunk by chunk; returns false if interrupted. */
    suspend fun speak(text: String): Boolean = mutex.withLock {
        ensure()
        if (!ready.await()) return false
        var completed = true
        for (chunk in SpeechText.chunks(text)) {
            val id = UUID.randomUUID().toString()
            val d = CompletableDeferred<Boolean>().also { waiters[id] = it }
            tts!!.speak(chunk, TextToSpeech.QUEUE_ADD, null, id)
            if (!d.await()) { completed = false; break }
        }
        speaking = false
        state.level(0f)
        completed
    }

    fun stop() { tts?.stop(); waiters.values.forEach { it.complete(false) }; waiters.clear(); speaking = false }
    fun shutdown() { tts?.shutdown(); tts = null }
}
