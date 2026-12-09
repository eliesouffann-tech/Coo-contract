package com.nova.ai.voice

import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import javax.inject.Inject
import javax.inject.Singleton

/** Decouples producers of speech (automations, reminders, notifications) from NOVA LIVE. */
@Singleton
class VoiceBus @Inject constructor() {
    private val _liveActive = MutableStateFlow(false)
    val liveActive: StateFlow<Boolean> = _liveActive
    private val _speak = MutableSharedFlow<String>(extraBufferCapacity = 16)
    val speak: SharedFlow<String> = _speak
    fun setLiveActive(v: Boolean) { _liveActive.value = v }
    /** Returns false if NOVA LIVE is not running (caller should fall back to a notification). */
    fun announce(text: String): Boolean = _liveActive.value && _speak.tryEmit(text)
}
