package com.nova.ai.security

import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.yield
import org.junit.Assert.*
import org.junit.Test

class ApprovalManagerTest {
    @Test fun screenApprovalResolves() = runTest {
        val m = ApprovalManager()
        val d = async { m.request("send_email", "t", "d", RiskLevel.HIGH, "r", false) }
        yield()
        val req = m.latest()!!
        assertTrue(m.resolve(req.id, true, ApprovalChannel.SCREEN))
        assertTrue(d.await().approved)
        assertTrue(m.pending.value.isEmpty())
    }

    @Test fun voiceCannotApproveBiometricRequests() = runTest {
        val m = ApprovalManager()
        val d = async { m.request("request_file_deletion", "t", "d", RiskLevel.CRITICAL, "r", true) }
        yield()
        val req = m.latest()!!
        assertFalse(m.resolve(req.id, true, ApprovalChannel.VOICE))
        assertTrue(m.resolve(req.id, true, ApprovalChannel.BIOMETRIC))
        assertEquals(ApprovalChannel.BIOMETRIC, d.await().channel)
    }

    @Test fun rejectAllAndTimeout() = runTest {
        val m = ApprovalManager()
        val d = async { m.request("x", "t", "d", RiskLevel.HIGH, "r", false) }
        yield(); m.rejectAll("emergency")
        assertFalse(d.await().approved)
        val t = m.request("y", "t", "d", RiskLevel.HIGH, "r", false, timeoutMs = 10)
        assertFalse(t.approved); assertEquals("timeout", t.note)
    }
}
