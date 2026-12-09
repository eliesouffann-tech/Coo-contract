package com.nova.ai.security

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.atomic.AtomicLong
import javax.inject.Inject
import javax.inject.Singleton

data class ApprovalRequest(
    val id: Long,
    val toolName: String,
    val title: String,
    val details: String,
    val risk: RiskLevel,
    val reason: String,
    val requireBiometric: Boolean,
    val createdAt: Long = System.currentTimeMillis(),
)

enum class ApprovalChannel { SCREEN, VOICE, BIOMETRIC }
data class ApprovalResult(val approved: Boolean, val channel: ApprovalChannel?, val note: String? = null)

/**
 * Human-in-the-loop gate. A tool execution suspends here until the user approves on screen
 * (optionally with biometrics) or by voice in NOVA LIVE. Timeouts and emergency stop count as rejection.
 */
@Singleton
class ApprovalManager @Inject constructor() {
    private val ids = AtomicLong(1)
    private val waiters = mutableMapOf<Long, CompletableDeferred<ApprovalResult>>()
    private val _pending = MutableStateFlow<List<ApprovalRequest>>(emptyList())
    val pending: StateFlow<List<ApprovalRequest>> = _pending

    suspend fun request(
        toolName: String, title: String, details: String, risk: RiskLevel, reason: String,
        requireBiometric: Boolean, timeoutMs: Long = 5 * 60_000,
    ): ApprovalResult {
        val req = ApprovalRequest(ids.getAndIncrement(), toolName, title, details, risk, reason, requireBiometric)
        val d = CompletableDeferred<ApprovalResult>()
        synchronized(waiters) { waiters[req.id] = d }
        _pending.update { it + req }
        val r = withTimeoutOrNull(timeoutMs) { d.await() } ?: ApprovalResult(false, null, "timeout")
        synchronized(waiters) { waiters.remove(req.id) }
        _pending.update { list -> list.filterNot { it.id == req.id } }
        return r
    }

    fun resolve(id: Long, approved: Boolean, channel: ApprovalChannel, note: String? = null): Boolean {
        val req = _pending.value.firstOrNull { it.id == id } ?: return false
        if (approved && channel == ApprovalChannel.VOICE && req.requireBiometric) return false
        synchronized(waiters) { waiters[id] }?.complete(ApprovalResult(approved, channel, note))
        return true
    }

    /** Latest request, used by voice approval ("כן" / "לא"). */
    fun latest(): ApprovalRequest? = _pending.value.lastOrNull()

    fun rejectAll(note: String) {
        _pending.value.forEach { resolve(it.id, false, ApprovalChannel.SCREEN, note) }
    }
}
