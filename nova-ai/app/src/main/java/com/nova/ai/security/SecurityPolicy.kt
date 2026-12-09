package com.nova.ai.security

import com.nova.ai.data.prefs.ApprovalMode
import com.nova.ai.data.prefs.OperatingMode

/** Risk taxonomy for every tool. */
enum class RiskLevel {
    READ_ONLY,   // reading local data (contacts search, storage scan)
    LOW,         // harmless writes inside NOVA (memory, task status)
    MEDIUM,      // reversible changes to user data (create folder, rename, calendar event, reminder)
    HIGH,        // outward-facing / irreversible effects (send email/message, call, invitations)
    CRITICAL,    // destructive (delete / trash personal files)
}

/** Where a tool request came from. */
enum class RequestOrigin { USER_DIRECT, AI_PLANNED, AUTOMATION }

data class PolicyContext(
    val origin: RequestOrigin,
    val approvalMode: ApprovalMode,
    val operatingMode: OperatingMode,
    /** True once untrusted content (email body, notification text, document text) entered the task context. */
    val tainted: Boolean,
    /** Tools the user explicitly pre-approved for the automation running this request. */
    val preapprovedTools: Set<String> = emptySet(),
    val emergencyStopped: Boolean = false,
    val agentEnabled: Boolean = true,
)

sealed interface PolicyDecision {
    data object Allow : PolicyDecision
    data class RequireApproval(val reason: String, val requireBiometric: Boolean) : PolicyDecision
    data class Deny(val reason: String) : PolicyDecision
}

/**
 * Pure, deterministic security policy. Language-model output can never bypass it: every tool call
 * passes through [evaluate] before execution, regardless of who requested it.
 */
object SecurityPolicyEngine {

    /** Tools that may never be pre-approved for unattended execution. */
    val neverPreapprovable = setOf("request_file_deletion", "initiate_phone_call", "send_email")

    fun evaluate(tool: String, risk: RiskLevel, ctx: PolicyContext, biometricSetting: Boolean): PolicyDecision {
        if (ctx.emergencyStopped && risk != RiskLevel.READ_ONLY) {
            return PolicyDecision.Deny("עצירת חירום פעילה — פעולות שמשנות נתונים חסומות עד לביטול העצירה.")
        }
        if (!ctx.agentEnabled) return PolicyDecision.Deny("הסוכן האחראי על הכלי הזה מושבת בהגדרות.")

        val autoAllowedInAutomation = ctx.origin == RequestOrigin.AUTOMATION &&
            tool in ctx.preapprovedTools && tool !in neverPreapprovable && !ctx.tainted &&
            (ctx.approvalMode == ApprovalMode.PREAPPROVED_AUTOMATION || ctx.operatingMode == OperatingMode.AUTONOMOUS)

        return when (risk) {
            RiskLevel.READ_ONLY, RiskLevel.LOW -> PolicyDecision.Allow
            RiskLevel.MEDIUM -> when {
                autoAllowedInAutomation -> PolicyDecision.Allow
                ctx.tainted -> PolicyDecision.RequireApproval("הבקשה נוצרה אחרי קריאת תוכן חיצוני (מייל/התראה/מסמך) — נדרש אישור שלך.", false)
                ctx.origin == RequestOrigin.AUTOMATION -> PolicyDecision.RequireApproval("אוטומציה מבקשת לבצע שינוי שלא אושר מראש.", false)
                ctx.approvalMode == ApprovalMode.MANUAL -> PolicyDecision.RequireApproval("מצב אישור ידני פעיל.", false)
                else -> PolicyDecision.Allow
            }
            RiskLevel.HIGH -> when {
                autoAllowedInAutomation -> PolicyDecision.Allow
                else -> PolicyDecision.RequireApproval(
                    if (ctx.tainted) "פעולה כלפי חוץ אחרי קריאת תוכן חיצוני — חובה לאשר." else "פעולה כלפי חוץ (שליחה/שיחה) מחייבת אישור.",
                    biometricSetting && ctx.tainted,
                )
            }
            RiskLevel.CRITICAL -> PolicyDecision.RequireApproval("פעולה הרסנית (מחיקה). תתבקש גם לאשר בחלון המערכת.", biometricSetting)
        }
    }
}
