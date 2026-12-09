package com.nova.ai.tools

import com.nova.ai.agents.TaskManager
import com.nova.ai.automation.AutomationEngine
import com.nova.ai.automation.AutomationParser
import com.nova.ai.automation.InternalActions
import com.nova.ai.core.tr
import com.nova.ai.memory.MemoryCategory
import com.nova.ai.memory.MemoryRepository
import com.nova.ai.security.ApprovalManager
import com.nova.ai.security.RiskLevel
import com.nova.ai.security.SecurityPolicyEngine
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

class CreateAutomationTool(private val engine: AutomationEngine, private val registryNames: () -> Set<String>) : NovaTool() {
    override val name = "create_automation"
    override val description = "Create an automation from the user's natural-language rule (Hebrew), e.g. 'בכל בוקר בשעה שבע תסכמי לי את המיילים החשובים'. Shows the parsed trigger and actions for approval."
    override val agent = AgentId.CORE
    override val risk = RiskLevel.MEDIUM
    override val schema = schema {
        string("rule_text", "The rule exactly as the user said it", req = true)
        boolean("preapprove", "User explicitly asked it to run unattended without asking each time")
        boolean("exact_time", "User asked for exact timing")
    }
    private fun parse(args: JsonObject) = AutomationParser.parse(args.string("rule_text")!!)
    override suspend fun precheck(args: JsonObject, ctx: ToolContext): ToolResult? {
        val p = parse(args) ?: return ToolResult(ToolStatus.NEEDS_USER_ACTION, tr("לא הצלחתי להבין את הכלל. נסה למשל: \"בכל בוקר בשעה שבע תסכמי לי את המיילים החשובים\".",
            "I couldn't parse the rule. Try e.g. \"every morning at 7 summarize my important emails\"."))
        val unknown = p.spec.actions.map { it.tool }.filter { it !in registryNames() && it !in InternalActions.all }
        return if (unknown.isNotEmpty()) ToolResult.failed("Unknown actions: $unknown") else null
    }
    override suspend fun describeForApproval(args: JsonObject): String {
        val p = parse(args)!!
        val pre = args.bool("preapprove") == true
        val blocked = p.spec.actions.map { it.tool }.filter { it in SecurityPolicyEngine.neverPreapprovable }
        return tr("אוטומציה: ${p.name}\nטריגר: ${p.spec.trigger}\nפעולות: ${p.spec.actions.joinToString { it.tool }}", "Automation: ${p.name}\nTrigger: ${p.spec.trigger}\nActions: ${p.spec.actions.joinToString { it.tool }}") +
            if (pre) tr("\nתרוץ ללא אישור נוסף (רק פעולות לא הרסניות).", "\nWill run unattended (non-destructive actions only).") + (if (blocked.isNotEmpty()) " ✗ $blocked" else "") else ""
    }
    override suspend fun execute(args: JsonObject, ctx: ToolContext): ToolResult {
        val p = parse(args)!!
        val spec = p.spec.copy(preapproved = args.bool("preapprove") == true, exact = args.bool("exact_time") == true)
        val id = engine.create(p.name, args.string("rule_text")!!, spec)
        return ToolResult.success(tr("האוטומציה נוצרה ופעילה. אפשר לנהל אותה במסך האוטומציות.", "Automation created and enabled."), buildJsonObject { put("automation_id", id) })
    }
}

class GetTaskStatusTool(private val tasks: TaskManager) : NovaTool() {
    override val name = "get_task_status"
    override val description = "Get the status of a NOVA task by id."
    override val agent = AgentId.CORE
    override val risk = RiskLevel.READ_ONLY
    override val schema = schema { integer("task_id", "Task id", req = true) }
    override suspend fun execute(args: JsonObject, ctx: ToolContext): ToolResult {
        val t = tasks.get(args.long("task_id")!!) ?: return ToolResult.failed(tr("המשימה לא נמצאה.", "Task not found."))
        return ToolResult.success("${t.title}: ${t.status}" + (t.resultSummary?.let { " — $it" } ?: ""), buildJsonObject { put("status", t.status.name) })
    }
}

class CancelTaskTool(private val tasks: TaskManager) : NovaTool() {
    override val name = "cancel_task"
    override val description = "Cancel a running NOVA task, or all active tasks when task_id is omitted."
    override val agent = AgentId.SECURITY
    override val risk = RiskLevel.LOW
    override val schema = schema { integer("task_id", "Task id; omit to cancel all") }
    override suspend fun execute(args: JsonObject, ctx: ToolContext): ToolResult {
        val id = args.long("task_id")
        if (id == null) { tasks.cancelAll(); return ToolResult.success(tr("כל המשימות הפעילות בוטלו.", "All active tasks cancelled.")) }
        tasks.cancel(id)
        return ToolResult.success(tr("המשימה בוטלה.", "Task cancelled."))
    }
}

class RequestUserApprovalTool(private val approvals: ApprovalManager) : NovaTool() {
    override val name = "request_user_approval"
    override val description = "Ask the user to approve a multi-step plan before executing it. Returns whether the user approved. Individual sensitive tools still ask separately."
    override val agent = AgentId.SECURITY
    override val risk = RiskLevel.LOW
    override val schema = schema { string("title", "Short plan title", req = true); string("plan", "Numbered steps in the user's language", req = true) }
    override suspend fun execute(args: JsonObject, ctx: ToolContext): ToolResult {
        val r = approvals.request(name, args.string("title")!!, args.string("plan")!!, RiskLevel.MEDIUM, tr("אישור תוכנית", "Plan approval"), false)
        return if (r.approved) ToolResult.success(tr("המשתמש אישר את התוכנית.", "User approved the plan."))
        else ToolResult(ToolStatus.CANCELLED, tr("המשתמש לא אישר את התוכנית.", "User rejected the plan."))
    }
}

class RememberTool(private val memory: MemoryRepository) : NovaTool() {
    override val name = "remember_fact"
    override val description = "Store a user preference/fact in NOVA's personal memory (only when the user asks to remember, or clearly states a stable preference). Never store passwords or codes."
    override val agent = AgentId.MEMORY
    override val risk = RiskLevel.LOW
    override val schema = schema {
        string("category", "Memory category", req = true, enum = MemoryCategory.all)
        string("key", "Short key, e.g. 'המנהל שלי' or 'preferred voice'", req = true); string("value", "Value", req = true)
    }
    override fun validate(args: JsonObject) =
        if (com.nova.ai.security.SensitiveContentFilter.isSensitive(args.string("value")!!) || Regex("(?i)(סיסמ|password)").containsMatchIn(args.string("key")!!)) "refusing to store secrets" else null
    override suspend fun execute(args: JsonObject, ctx: ToolContext): ToolResult {
        memory.remember(args.string("category")!!, args.string("key")!!, args.string("value")!!, if (ctx.origin == com.nova.ai.security.RequestOrigin.USER_DIRECT) "user" else "assistant")
        return ToolResult.success(tr("זכרתי: ${args.string("key")} — ${args.string("value")}", "Remembered: ${args.string("key")} — ${args.string("value")}"))
    }
}
