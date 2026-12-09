package com.nova.ai.voice

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognitionService
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import com.nova.ai.agents.AgentStateHolder
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.resume

sealed interface SpeechResult {
    data class Text(val text: String) : SpeechResult
    data object Silence : SpeechResult
    data class Error(val code: Int, val message: String) : SpeechResult
}

/**
 * Wraps Android SpeechRecognizer for Hebrew (he-IL). When NOVA is the default assistant its own
 * RecognitionService becomes the system default, so a real third-party engine is selected explicitly.
 */
@Singleton
class SpeechEngine @Inject constructor(
    @ApplicationContext private val context: Context,
    private val state: AgentStateHolder,
) {
    @Volatile private var current: SpeechRecognizer? = null

    fun engineComponent(): ComponentName? {
        val services = context.packageManager.queryIntentServices(Intent(RecognitionService.SERVICE_INTERFACE), 0)
            .map { ComponentName(it.serviceInfo.packageName, it.serviceInfo.name) }
            .filter { it.packageName != context.packageName }
        val preferred = listOf("com.google.android.googlequicksearchbox", "com.google.android.tts", "com.google.android.as", "com.samsung.android.bixby.agent")
        return preferred.firstNotNullOfOrNull { p -> services.firstOrNull { it.packageName == p } } ?: services.firstOrNull()
    }

    fun available() = engineComponent() != null || SpeechRecognizer.isRecognitionAvailable(context)

    suspend fun listenOnce(languageTag: String, preferOffline: Boolean = false): SpeechResult = withContext(Dispatchers.Main) {
        suspendCancellableCoroutine { cont ->
            val comp = engineComponent()
            val rec = when {
                preferOffline && SpeechRecognizer.isOnDeviceRecognitionAvailable(context) -> SpeechRecognizer.createOnDeviceSpeechRecognizer(context)
                comp != null -> SpeechRecognizer.createSpeechRecognizer(context, comp)
                else -> SpeechRecognizer.createSpeechRecognizer(context)
            }
            current = rec
            fun finish(r: SpeechResult) {
                state.level(0f)
                runCatching { rec.destroy() }
                if (current === rec) current = null
                if (cont.isActive) cont.resume(r)
            }
            rec.setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) {}
                override fun onBeginningOfSpeech() {}
                override fun onRmsChanged(rmsdB: Float) { state.level(((rmsdB + 2f) / 12f)) }
                override fun onBufferReceived(buffer: ByteArray?) {}
                override fun onEndOfSpeech() { state.level(0f) }
                override fun onError(error: Int) {
                    when (error) {
                        SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> finish(SpeechResult.Silence)
                        else -> finish(SpeechResult.Error(error, describe(error)))
                    }
                }
                override fun onResults(results: Bundle?) {
                    val text = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.trim().orEmpty()
                    state.partial("")
                    finish(if (text.isBlank()) SpeechResult.Silence else SpeechResult.Text(text))
                }
                override fun onPartialResults(partialResults: Bundle?) {
                    partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.let(state::partial)
                }
                override fun onEvent(eventType: Int, params: Bundle?) {}
            })
            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, languageTag)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, languageTag)
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3)
                putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, context.packageName)
                putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, preferOffline)
                putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 1200L)
            }
            cont.invokeOnCancellation { android.os.Handler(context.mainLooper).post { runCatching { rec.cancel(); rec.destroy() } } }
            rec.startListening(intent)
        }
    }

    fun cancel() { android.os.Handler(context.mainLooper).post { runCatching { current?.cancel() } } }

    companion object {
        fun describe(code: Int) = when (code) {
            SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "network"
            SpeechRecognizer.ERROR_AUDIO -> "audio"
            SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "permission"
            SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> "busy"
            SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED, SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE -> "language"
            SpeechRecognizer.ERROR_CLIENT -> "client"
            SpeechRecognizer.ERROR_SERVER, SpeechRecognizer.ERROR_SERVER_DISCONNECTED -> "server"
            else -> "error $code"
        }
    }
}
