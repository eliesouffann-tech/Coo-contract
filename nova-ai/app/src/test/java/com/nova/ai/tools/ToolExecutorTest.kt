package com.nova.ai.tools

import com.nova.ai.data.prefs.ApprovalMode
import com.nova.ai.data.prefs.OperatingMode
import com.nova.ai.security.*
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.*
import org.junit.Test

class ToolExecutorTest {
    private class FakeTool(override val name: String, override val risk: RiskLevel, override val permissions: List<String> = emptyList(),
                           override val requiresNetwork: Boolean = false, val behaviour: suspend () -> ToolResult = { ToolResult.success("done") }) : NovaTool() {
        override val description = "fake"
        override val agent = AgentId.FILES
        override val schema = schema { string("path", "p", req = true); integer("n", "n") }
        var executed = 0
        override suspend fun execute(args: JsonObject, ctx: ToolContext): ToolResult { executed++; return behaviour() }
    }

    private class Perms(var granted: Boolean = true) : PermissionChecker {
        override fun hasAll(permissions: List<String>) = granted || permissions.isEmpty()
        override fun hasSpecial(access: SpecialAccess) = granted
    }

    private class Audit : AuditSink {
        val entries = mutableListOf<String>()
        override fun log(category: String, action: String, outcome: String, toolName: String?, details: String?, taskId: Long?) { entries += "$category:$outcome:$toolName" }
    }

    private val noSteps = object : StepRecorder {
        override suspend fun start(taskId: Long?, tool: String, argsJson: String): Long? = null
        override suspend fun finish(stepId: Long?, status: String, message: String?) {}
    }

    private var settings = ExecutionSettings(ApprovalMode.MANUAL, OperatingMode.PERSONAL, true, false, emptySet(), true)
    private val args = buildJsonObject { put("path", "/x") }

    private fun executor(tool: NovaTool, perms: PermissionChecker = Perms(), approve: Boolean = true, audit: Audit = Audit(), approvals: MutableList<String> = mutableListOf(), timeout: Long = 5_000) =
        ToolExecutor(ToolRegistry(listOf(tool)), perms, { t, _, _, _ -> approvals += t.name; ApprovalResult(approve, ApprovalChannel.SCREEN) }, audit, noSteps, { settings }, timeout)

    @Test fun unknownToolIsInvalid() = runTest {
        val r = executor(FakeTool("a", RiskLevel.LOW)).execute("nope", args, ToolContext(null, RequestOrigin.USER_DIRECT))
        assertEquals(ToolStatus.INVALID, r.status)
    }

    @Test fun schemaValidation() = runTest {
        val tool = FakeTool("a", RiskLevel.LOW)
        val ex = executor(tool)
        assertEquals(ToolStatus.INVALID, ex.execute("a", JsonObject(emptyMap()), ToolContext(null, RequestOrigin.USER_DIRECT)).status)
        assertEquals(ToolStatus.INVALID, ex.execute("a", buildJsonObject { put("path", "/x"); put("evil", "rm -rf") }, ToolContext(null, RequestOrigin.AI_PLANNED)).status)
        assertEquals(ToolStatus.INVALID, ex.execute("a", buildJsonObject { put("path", "/x"); put("n", "abc") }, ToolContext(null, RequestOrigin.AI_PLANNED)).status)
        assertEquals(0, tool.executed)
    }

    @Test fun permissionDeniedNeedsUserAction() = runTest {
        val tool = FakeTool("a", RiskLevel.LOW, permissions = listOf("android.permission.READ_CONTACTS"))
        val audit = Audit()
        val r = executor(tool, Perms(false), audit = audit).execute("a", args, ToolContext(null, RequestOrigin.USER_DIRECT))
        assertEquals(ToolStatus.NEEDS_USER_ACTION, r.status)
        assertEquals(0, tool.executed)
        assertTrue(audit.entries.any { it.startsWith("PERMISSION:MISSING") })
    }

    @Test fun rejectedApprovalNeverExecutes() = runTest {
        val tool = FakeTool("del", RiskLevel.CRITICAL)
        val approvals = mutableListOf<String>()
        val r = executor(tool, approve = false, approvals = approvals).execute("del", args, ToolContext(null, RequestOrigin.USER_DIRECT))
        assertEquals(ToolStatus.CANCELLED, r.status)
        assertEquals(listOf("del"), approvals)
        assertEquals(0, tool.executed)
    }

    @Test fun approvedExecutesAndAudits() = runTest {
        val tool = FakeTool("send", RiskLevel.HIGH)
        val audit = Audit()
        val r = executor(tool, audit = audit).execute("send", args, ToolContext(1, RequestOrigin.AI_PLANNED))
        assertEquals(ToolStatus.SUCCESS, r.status)
        assertEquals(1, tool.executed)
        assertTrue(audit.entries.contains("APPROVAL:APPROVED_SCREEN:send"))
        assertTrue(audit.entries.contains("TOOL:SUCCESS:send"))
    }

    @Test fun emergencyStopDenies() = runTest {
        settings = settings.copy(emergencyStopped = true)
        val tool = FakeTool("a", RiskLevel.MEDIUM)
        assertEquals(ToolStatus.DENIED, executor(tool).execute("a", args, ToolContext(null, RequestOrigin.USER_DIRECT)).status)
        assertEquals(0, tool.executed)
    }

    @Test fun offlineRefusesNetworkTools() = runTest {
        settings = settings.copy(online = false)
        val tool = FakeTool("mail", RiskLevel.READ_ONLY, requiresNetwork = true)
        assertEquals(ToolStatus.FAILED, executor(tool).execute("mail", args, ToolContext(null, RequestOrigin.USER_DIRECT)).status)
        assertEquals(0, tool.executed)
    }

    @Test fun disabledAgentDenied() = runTest {
        settings = settings.copy(disabledAgents = setOf(AgentId.FILES.name))
        assertEquals(ToolStatus.DENIED, executor(FakeTool("a", RiskLevel.READ_ONLY)).execute("a", args, ToolContext(null, RequestOrigin.USER_DIRECT)).status)
    }

    @Test fun exceptionsAndTimeoutsBecomeFailures() = runTest {
        val boom = FakeTool("boom", RiskLevel.READ_ONLY) { throw IllegalStateException("disk error") }
        val r = executor(boom).execute("boom", args, ToolContext(null, RequestOrigin.USER_DIRECT))
        assertEquals(ToolStatus.FAILED, r.status); assertTrue(r.message.contains("disk error"))
        val sec = FakeTool("sec", RiskLevel.READ_ONLY) { throw SecurityException("no access") }
        assertEquals(ToolStatus.NEEDS_USER_ACTION, executor(sec).execute("sec", args, ToolContext(null, RequestOrigin.USER_DIRECT)).status)
        val slow = FakeTool("slow", RiskLevel.READ_ONLY) { delay(10_000); ToolResult.success("late") }
        assertEquals(ToolStatus.FAILED, executor(slow, timeout = 50).execute("slow", args, ToolContext(null, RequestOrigin.USER_DIRECT)).status)
    }

    @Test fun taintedAiRequestNeedsApprovalEvenInAssistedMode() = runTest {
        settings = settings.copy(approvalMode = ApprovalMode.ASSISTED)
        val tool = FakeTool("mv", RiskLevel.MEDIUM)
        val approvals = mutableListOf<String>()
        executor(tool, approvals = approvals).execute("mv", args, ToolContext(1, RequestOrigin.AI_PLANNED, tainted = true))
        assertEquals(listOf("mv"), approvals)
        approvals.clear()
        executor(tool, approvals = approvals).execute("mv", args, ToolContext(1, RequestOrigin.AI_PLANNED, tainted = false))
        assertTrue(approvals.isEmpty())
    }

    @Test fun precheckStopsBeforeApproval() = runTest {
        val tool = object : NovaTool() {
            override val name = "call"; override val description = ""; override val agent = AgentId.PHONE; override val risk = RiskLevel.HIGH
            override val schema = schema { string("contact_name", "n") }
            override suspend fun precheck(args: JsonObject, ctx: ToolContext) = ToolResult(ToolStatus.NEEDS_USER_ACTION, "which one?")
            override suspend fun execute(args: JsonObject, ctx: ToolContext) = ToolResult.success("called")
        }
        val approvals = mutableListOf<String>()
        val r = executor(tool, approvals = approvals).execute("call", buildJsonObject { put("contact_name", JsonPrimitive("אייל")) }, ToolContext(null, RequestOrigin.USER_DIRECT))
        assertEquals("which one?", r.message)
        assertTrue(approvals.isEmpty())
    }
}
