package com.nova.ai.ui.vm

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.nova.ai.agents.AgentStateHolder
import com.nova.ai.agents.Orchestrator
import com.nova.ai.agents.SphereState
import com.nova.ai.core.NetworkMonitor
import com.nova.ai.core.tr
import com.nova.ai.data.db.ConversationMessageEntity
import com.nova.ai.data.db.TaskOrigin
import com.nova.ai.data.prefs.NovaSettings
import com.nova.ai.data.prefs.SettingsRepository
import com.nova.ai.email.GoogleAuthManager
import com.nova.ai.email.MicrosoftAuthManager
import com.nova.ai.security.ApprovalChannel
import com.nova.ai.security.ApprovalManager
import com.nova.ai.security.ApprovalRequest
import com.nova.ai.security.EmergencyStopBus
import com.nova.ai.storage.DeletionCoordinator
import com.nova.ai.voice.LiveSession
import com.nova.ai.voice.SpeechEngine
import com.nova.ai.voice.SpeechResult
import com.nova.ai.voice.TtsEngine
import com.nova.ai.voice.TtsStatus
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

/** App-wide state: settings, sphere, conversation, voice input/output, approvals and emergency stop. */
@HiltViewModel
class MainViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    val settingsRepo: SettingsRepository,
    private val orchestrator: Orchestrator,
    val agentState: AgentStateHolder,
    private val approvals: ApprovalManager,
    private val speech: SpeechEngine,
    private val tts: TtsEngine,
    private val emergency: EmergencyStopBus,
    val deletion: DeletionCoordinator,
    val google: GoogleAuthManager,
    val microsoft: MicrosoftAuthManager,
    val live: LiveSession,
    network: NetworkMonitor,
) : ViewModel() {
    val settings: StateFlow<NovaSettings?> = settingsRepo.settings.stateIn(viewModelScope, SharingStarted.Eagerly, null)
    val transcript: StateFlow<List<ConversationMessageEntity>> = orchestrator.transcript.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    val pendingApprovals: StateFlow<List<ApprovalRequest>> = approvals.pending
    val online = network.online
    val ttsStatus: StateFlow<TtsStatus> = tts.status

    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy
    private val _lastReply = MutableStateFlow("")
    val lastReply: StateFlow<String> = _lastReply
    private val _voiceError = MutableStateFlow<String?>(null)
    val voiceError: StateFlow<String?> = _voiceError
    private var voiceJob: Job? = null

    fun speechAvailable() = speech.available()

    fun send(text: String, viaVoice: Boolean = false) {
        if (text.isBlank()) return
        viewModelScope.launch {
            _busy.value = true
            val reply = runCatching { orchestrator.handle(text, if (viaVoice) TaskOrigin.USER_VOICE else TaskOrigin.USER_TEXT) }
            _busy.value = false
            reply.onSuccess { r ->
                _lastReply.value = r.text
                if (r.startLive) LiveSession.start(context)
                if (viaVoice && r.speak) speak(r.text)
            }.onFailure { _lastReply.value = tr("אירעה שגיאה: ${it.message}", "Error: ${it.message}"); agentState.set(SphereState.ERROR) }
        }
    }

    /** One-shot voice command: listen (Hebrew/English), then run the orchestrator and answer aloud. */
    fun listen() {
        if (voiceJob?.isActive == true) { speech.cancel(); return }
        tts.stop()
        voiceJob = viewModelScope.launch {
            _voiceError.value = null
            val s = settingsRepo.current()
            agentState.set(SphereState.LISTENING)
            when (val r = speech.listenOnce(s.language.speechTag)) {
                is SpeechResult.Text -> { agentState.partial(r.text); send(r.text, viaVoice = true) }
                is SpeechResult.Error -> { agentState.set(SphereState.IDLE); _voiceError.value = tr("לא שמעתי (${r.message}). נסה שוב.", "Didn't catch that (${r.message}).") }
                else -> agentState.set(SphereState.IDLE)
            }
        }
    }

    private suspend fun speak(text: String) {
        val s = settingsRepo.current()
        if (tts.configure(s.language.speechTag, s.ttsRate, s.ttsPitch, s.ttsVoiceName, communicationRoute = false) != TtsStatus.READY) return
        agentState.set(SphereState.SPEAKING)
        tts.speak(text)
        if (agentState.state.value == SphereState.SPEAKING) agentState.set(SphereState.IDLE)
    }

    fun stopSpeaking() = tts.stop()

    fun resolveApproval(id: Long, approved: Boolean, channel: ApprovalChannel = ApprovalChannel.SCREEN) {
        approvals.resolve(id, approved, channel)
    }

    fun emergencyStop() = viewModelScope.launch {
        settingsRepo.setEmergencyStopped(true)
        emergency.trigger()
        speech.cancel(); tts.stop()
        LiveSession.stop(context)
    }

    fun clearEmergency() = viewModelScope.launch { settingsRepo.setEmergencyStopped(false) }

    fun finishOnboarding(name: String, lang: com.nova.ai.core.AppLanguage) = viewModelScope.launch {
        settingsRepo.setUserName(name); settingsRepo.setLanguage(lang); settingsRepo.setOnboardingDone(true)
    }

    fun handleMicrosoftRedirect(uri: android.net.Uri) = viewModelScope.launch { microsoft.handleRedirect(uri) }
}
