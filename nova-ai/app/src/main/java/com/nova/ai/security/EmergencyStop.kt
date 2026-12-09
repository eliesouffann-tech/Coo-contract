package com.nova.ai.security

import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import javax.inject.Inject
import javax.inject.Singleton

/** Broadcast bus for emergency stop. Orchestrator, voice, Live service and automations subscribe. */
@Singleton
class EmergencyStopBus @Inject constructor() {
    private val _events = MutableSharedFlow<Unit>(extraBufferCapacity = 4)
    val events: SharedFlow<Unit> = _events
    fun trigger() { _events.tryEmit(Unit) }
}
