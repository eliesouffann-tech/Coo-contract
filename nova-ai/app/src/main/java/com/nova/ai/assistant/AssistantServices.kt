package com.nova.ai.assistant

import android.content.Intent
import android.os.Bundle
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.service.voice.VoiceInteractionService
import android.service.voice.VoiceInteractionSession
import android.service.voice.VoiceInteractionSessionService
import android.speech.RecognitionListener
import android.speech.RecognitionService
import android.speech.SpeechRecognizer
import com.nova.ai.MainActivity
import com.nova.ai.voice.LiveSession
import com.nova.ai.voice.SpeechEngine
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject

/** Registered so NOVA can hold the Android "digital assistant" role (long-press home / side key). */
class NovaVoiceInteractionService : VoiceInteractionService()

class NovaVoiceInteractionSessionService : VoiceInteractionSessionService() {
    override fun onNewSession(args: Bundle?): VoiceInteractionSession = NovaSession(this)
}

/** On the assist gesture, opens NOVA directly in voice mode. */
class NovaSession(service: VoiceInteractionSessionService) : VoiceInteractionSession(service) {
    override fun onShow(args: Bundle?, showFlags: Int) {
        super.onShow(args, showFlags)
        startAssistantActivity(Intent(context, MainActivity::class.java).setAction(MainActivity.ACTION_VOICE).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        finish()
    }
}

/**
 * The voice-interaction contract requires a RecognitionService. NOVA does not ship its own speech model,
 * so this service transparently delegates to the device's real recognizer (e.g. Google) and forwards results.
 */
@AndroidEntryPoint
class NovaRecognitionService : RecognitionService() {
    @Inject lateinit var engine: SpeechEngine
    private var delegate: SpeechRecognizer? = null

    override fun onStartListening(recognizerIntent: Intent, listener: Callback) {
        val comp = engine.engineComponent()
        if (comp == null) { listener.error(SpeechRecognizer.ERROR_CLIENT); return }
        delegate?.destroy()
        delegate = SpeechRecognizer.createSpeechRecognizer(this, comp).apply {
            setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) = listener.readyForSpeech(params ?: Bundle())
                override fun onBeginningOfSpeech() = listener.beginningOfSpeech()
                override fun onRmsChanged(rmsdB: Float) = listener.rmsChanged(rmsdB)
                override fun onBufferReceived(buffer: ByteArray?) { buffer?.let(listener::bufferReceived) }
                override fun onEndOfSpeech() = listener.endOfSpeech()
                override fun onError(error: Int) = listener.error(error)
                override fun onResults(results: Bundle?) = listener.results(results ?: Bundle())
                override fun onPartialResults(partialResults: Bundle?) = listener.partialResults(partialResults ?: Bundle())
                override fun onEvent(eventType: Int, params: Bundle?) {}
            })
            startListening(recognizerIntent)
        }
    }
    override fun onStopListening(listener: Callback) { delegate?.stopListening() }
    override fun onCancel(listener: Callback) { delegate?.cancel() }
    override fun onDestroy() { delegate?.destroy(); super.onDestroy() }
}

/** Quick Settings tile: opens NOVA in Live mode (microphone services must start from the foreground). */
@AndroidEntryPoint
class NovaTileService : TileService() {
    @Inject lateinit var live: LiveSession
    override fun onStartListening() {
        qsTile?.apply { state = if (live.state.value.running) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE; updateTile() }
    }
    // The Intent overload is used only below API 34, where the PendingIntent overload does not exist.
    @android.annotation.SuppressLint("StartActivityAndCollapseDeprecated")
    override fun onClick() {
        if (live.state.value.running) { LiveSession.stop(this); qsTile?.apply { state = Tile.STATE_INACTIVE; updateTile() }; return }
        val intent = Intent(this, MainActivity::class.java).setAction(MainActivity.ACTION_LIVE).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (android.os.Build.VERSION.SDK_INT >= 34) {
            startActivityAndCollapse(android.app.PendingIntent.getActivity(this, 0, intent, android.app.PendingIntent.FLAG_IMMUTABLE))
        } else {
            @Suppress("DEPRECATION") startActivityAndCollapse(intent)
        }
    }
}
