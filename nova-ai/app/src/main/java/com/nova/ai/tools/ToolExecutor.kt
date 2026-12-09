package com.nova.ai.tools

import com.nova.ai.data.prefs.ApprovalMode
import com.nova.ai.data.prefs.OperatingMode
import com.nova.ai.security.ApprovalChannel
import com.nova.ai.security.AuditSink
import com.nova.ai.security.PermissionChecker
import com.nova.ai.security.PolicyContext
import com.nova.ai.security.PolicyDecision
import com.nova.ai.security.RiskLevel
import com.nova.ai.security.SecurityPolicyEngine
import com.nova.ai.security.ApprovalResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull

/** Snapshot of the security-relevant settings used per call. */
data class ExecutionSettings(
    val approvalMode: ApprovalMode,
    val operatingMode: OperatingMode,
    val biometricForHighRisk: Boolean,
    val emergencyStopped: Boolean,
    val disabledAgents: Set<String>,
    val online: Boolean,
)

fun interface ApprovalGateway {
    suspend fun request(tool: NovaTool, summary: String, reason: String, requireBiometric: Boolean): ApprovalResult
}

interface StepRecorder {
    suspend fun start(taskId: Long?, tool: String, argsJson: String): Long?
    suspend fun finish(stepId: Long?, status: String, message: String?)
}

/**
 * The single choke point through which every tool call — from the user, the language model or an
 * automation — is executed. Order: lookup → input validation → agent enabled → network → permission
 * → security policy → approval → execute (with timeout) → audit.
 */
class ToolExecutor(
    private val registry: ToolRegistry,
    private val permissions: PermissionChecker,
    private val approvals: ApprovalGateway,
    private val audit: AuditSink,
    private val steps: StepRecorder,
    private val settings: suspend () -> ExecutionSettings,
    private val timeoutMs: Long = 120_000,
) {
    suspend fun execute(name: String, args: JsonObject, ctx: ToolContext): ToolResult {
        val tool = registry[name] ?: return ToolResult(ToolStatus.INVALID, "Unknown tool: $name").also {
            audit.log("TOOL", "lookup", "UNKNOWN", name, null, ctx.taskId)
        }
        val stepId = steps.start(ctx.taskId, name, args.toString())
        val result = runPipeline(tool, args, ctx)
        steps.finish(stepId, result.status.name, result.message)
        audit.log("TOOL", "execute", result.status.name, name, "origin=${ctx.origin} tainted=${ctx.tainted} verified=${result.verified}: ${result.message}", ctx.taskId)
        return result
    }

    private suspend fun runPipeline(tool: NovaTool, args: JsonObject, ctx: ToolContext): ToolResult {
        validateAgainstSchema(tool, args)?.let { return ToolResult(ToolStatus.INVALID, it) }
        tool.validate(args)?.let { return ToolResult(ToolStatus.INVALID, it) }

        val s = settings()
        if (tool.agent.name in s.disabledAgents) return ToolResult(ToolStatus.DENIED, "${tool.agent.he} disabled")
        if (tool.requiresNetwork && !s.online) return ToolResult(ToolStatus.FAILED, com.nova.ai.core.tr("אין חיבור לאינטרנט — הפעולה דורשת רשת.", "No internet connection — this action needs the network."))

        if (!permissions.hasAll(tool.permissions) || tool.specialAccess.any { !permissions.hasSpecial(it) }) {
            audit.log("PERMISSION", "check", "MISSING", tool.name, (tool.permissions + tool.specialAccess.map { it.name }).joinToString(), ctx.taskId)
            return ToolResult(ToolStatus.NEEDS_USER_ACTION, com.nova.ai.core.tr(
                "חסרה הרשאה לפעולה הזו. אפשר להעניק אותה במסך האבטחה וההרשאות.",
                "A permission is missing for this action. Grant it in Security & permissions.",
            ))
        }

        tool.precheck(args, ctx)?.let { return it }

        val decision = SecurityPolicyEngine.evaluate(
            tool.name, tool.risk,
            PolicyContext(ctx.origin, s.approvalMode, s.operatingMode, ctx.tainted, ctx.preapprovedTools, s.emergencyStopped, true),
            s.biometricForHighRisk,
        )
        when (decision) {
            is PolicyDecision.Deny -> {
                audit.log("SECURITY", "policy", "DENY", tool.name, decision.reason, ctx.taskId)
                return ToolResult(ToolStatus.DENIED, decision.reason)
            }
            is PolicyDecision.RequireApproval -> {
                val r = approvals.request(tool, tool.describeForApproval(args), decision.reason, decision.requireBiometric)
                audit.log("APPROVAL", "request", if (r.approved) "APPROVED_${r.channel}" else "REJECTED", tool.name, r.note, ctx.taskId)
                if (!r.approved) return ToolResult(ToolStatus.CANCELLED, com.nova.ai.core.tr("הפעולה לא אושרה ולא בוצעה.", "The action was not approved and was not performed."))
                if (decision.requireBiometric && r.channel == ApprovalChannel.VOICE) return ToolResult(ToolStatus.DENIED, "biometric required")
            }
            PolicyDecision.Allow -> Unit
        }

        return try {
            withTimeout(timeoutMs) { tool.execute(args, ctx) }
        } catch (e: TimeoutCancellationException) {
            ToolResult(ToolStatus.FAILED, com.nova.ai.core.tr("הפעולה חרגה מזמן ההמתנה.", "The action timed out."))
        } catch (e: CancellationException) {
            throw e
        } catch (e: SecurityException) {
            ToolResult(ToolStatus.NEEDS_USER_ACTION, com.nova.ai.core.tr("מערכת אנדרואיד חסמה את הפעולה: ", "Android blocked the action: ") + (e.message ?: ""))
        } catch (e: Exception) {
            ToolResult(ToolStatus.FAILED, com.nova.ai.core.tr("שגיאה: ", "Error: ") + (e.message ?: e.javaClass.simpleName))
        }
    }

    companion object {
        /** Validates required fields and primitive types against the tool's JSON schema. */
        fun validateAgainstSchema(tool: NovaTool, args: JsonObject): String? {
            for (f in tool.schema.requiredFields()) {
                val v = args[f]
                if (v == null || (v is JsonPrimitive && v.contentOrNull.isNullOrBlank())) return "Missing required field: $f"
            }
            for ((k, v) in args) {
                val type = tool.schema.propertyType(k) ?: return "Unexpected field: $k"
                val ok = when (type) {
                    "string" -> v is JsonPrimitive && v.isString
                    "integer" -> v is JsonPrimitive && (v.contentOrNull?.toDoubleOrNull() != null)
                    "boolean" -> v is JsonPrimitive && (v.booleanOrNull != null)
                    "array" -> v is JsonArray
                    else -> true
                }
                if (!ok) return "Field $k must be $type"
            }
            return null
        }
    }
}

/** Helper for risk labels in UI. */
fun RiskLevel.labelHe() = when (this) {
    RiskLevel.READ_ONLY -> "קריאה בלבד"; RiskLevel.LOW -> "נמוך"; RiskLevel.MEDIUM -> "בינוני"; RiskLevel.HIGH -> "גבוה"; RiskLevel.CRITICAL -> "קריטי"
}
