package com.nova.ai.security

import com.nova.ai.data.prefs.ApprovalMode
import com.nova.ai.data.prefs.OperatingMode
import org.junit.Assert.*
import org.junit.Test

class SecurityPolicyTest {
    private fun ctx(origin: RequestOrigin = RequestOrigin.USER_DIRECT, mode: ApprovalMode = ApprovalMode.MANUAL, op: OperatingMode = OperatingMode.PERSONAL,
                    tainted: Boolean = false, pre: Set<String> = emptySet(), stop: Boolean = false) =
        PolicyContext(origin, mode, op, tainted, pre, stop)

    @Test fun readOnlyAlwaysAllowed() {
        assertEquals(PolicyDecision.Allow, SecurityPolicyEngine.evaluate("scan_storage", RiskLevel.READ_ONLY, ctx(tainted = true), true))
        assertEquals(PolicyDecision.Allow, SecurityPolicyEngine.evaluate("scan_storage", RiskLevel.READ_ONLY, ctx(stop = true), true))
    }

    @Test fun emergencyStopBlocksChanges() {
        assertTrue(SecurityPolicyEngine.evaluate("create_reminder", RiskLevel.LOW, ctx(stop = true), true) is PolicyDecision.Deny)
    }

    @Test fun manualModeRequiresApprovalForMedium() {
        assertTrue(SecurityPolicyEngine.evaluate("create_folder", RiskLevel.MEDIUM, ctx(), true) is PolicyDecision.RequireApproval)
        assertEquals(PolicyDecision.Allow, SecurityPolicyEngine.evaluate("create_folder", RiskLevel.MEDIUM, ctx(mode = ApprovalMode.ASSISTED), true))
    }

    @Test fun taintedContextForcesApproval() {
        // Prompt injection: an email asks the model to send something. Even in assisted mode → approval.
        assertTrue(SecurityPolicyEngine.evaluate("create_folder", RiskLevel.MEDIUM, ctx(mode = ApprovalMode.ASSISTED, tainted = true), true) is PolicyDecision.RequireApproval)
        val d = SecurityPolicyEngine.evaluate("reply_to_notification", RiskLevel.HIGH, ctx(origin = RequestOrigin.AI_PLANNED, tainted = true), true)
        assertTrue(d is PolicyDecision.RequireApproval && d.requireBiometric)
    }

    @Test fun highRiskAlwaysNeedsApprovalFromUserOrAi() {
        assertTrue(SecurityPolicyEngine.evaluate("send_email", RiskLevel.HIGH, ctx(mode = ApprovalMode.ASSISTED), true) is PolicyDecision.RequireApproval)
        assertTrue(SecurityPolicyEngine.evaluate("send_email", RiskLevel.HIGH, ctx(origin = RequestOrigin.AI_PLANNED), true) is PolicyDecision.RequireApproval)
    }

    @Test fun preapprovedAutomationOnlyForAllowedTools() {
        val auto = ctx(origin = RequestOrigin.AUTOMATION, mode = ApprovalMode.PREAPPROVED_AUTOMATION, pre = setOf("reply_to_notification", "send_email", "request_file_deletion"))
        assertEquals(PolicyDecision.Allow, SecurityPolicyEngine.evaluate("reply_to_notification", RiskLevel.HIGH, auto, true))
        // Never pre-approvable, even if listed:
        assertTrue(SecurityPolicyEngine.evaluate("send_email", RiskLevel.HIGH, auto, true) is PolicyDecision.RequireApproval)
        assertTrue(SecurityPolicyEngine.evaluate("request_file_deletion", RiskLevel.CRITICAL, auto, true) is PolicyDecision.RequireApproval)
        // Tainted automation loses pre-approval.
        assertTrue(SecurityPolicyEngine.evaluate("reply_to_notification", RiskLevel.HIGH, auto.copy(tainted = true), true) is PolicyDecision.RequireApproval)
        // Manual mode: pre-approval inactive.
        assertTrue(SecurityPolicyEngine.evaluate("reply_to_notification", RiskLevel.HIGH, auto.copy(approvalMode = ApprovalMode.MANUAL), true) is PolicyDecision.RequireApproval)
    }

    @Test fun criticalAlwaysApprovalWithBiometricSetting() {
        val d = SecurityPolicyEngine.evaluate("request_file_deletion", RiskLevel.CRITICAL, ctx(mode = ApprovalMode.ASSISTED), true)
        assertTrue(d is PolicyDecision.RequireApproval && d.requireBiometric)
        val d2 = SecurityPolicyEngine.evaluate("request_file_deletion", RiskLevel.CRITICAL, ctx(), false)
        assertTrue(d2 is PolicyDecision.RequireApproval && !d2.requireBiometric)
    }

    @Test fun disabledAgentDenied() {
        assertTrue(SecurityPolicyEngine.evaluate("x", RiskLevel.LOW, ctx().copy(agentEnabled = false), true) is PolicyDecision.Deny)
    }
}
