package com.nova.ai.tools

import com.nova.ai.security.RequestOrigin
import com.nova.ai.security.RiskLevel
import com.nova.ai.security.SpecialAccess
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put

enum class AgentId(val he: String, val en: String) {
    CORE("NOVA CORE", "NOVA CORE"), PHONE("NOVA PHONE", "NOVA PHONE"), CONNECT("NOVA CONNECT", "NOVA CONNECT"),
    MAIL("NOVA MAIL", "NOVA MAIL"), FILES("NOVA FILES", "NOVA FILES"), GALLERY("NOVA GALLERY", "NOVA GALLERY"),
    CLEAN("NOVA CLEAN", "NOVA CLEAN"), CALENDAR("NOVA CALENDAR", "NOVA CALENDAR"), MEMORY("NOVA MEMORY", "NOVA MEMORY"),
    SECURITY("NOVA SECURITY", "NOVA SECURITY"),
}

enum class ToolStatus { SUCCESS, SUBMITTED, PARTIAL, FAILED, DENIED, NEEDS_USER_ACTION, CANCELLED, INVALID }

data class ToolResult(
    val status: ToolStatus,
    /** Short human-readable (Hebrew/English per app language) outcome. */
    val message: String,
    val data: JsonElement? = null,
    /** True when [data] contains third-party content (emails, notifications, documents). */
    val untrusted: Boolean = false,
    /** True when the tool verified the effect actually happened (e.g. re-queried the provider). */
    val verified: Boolean = false,
) {
    val ok get() = status == ToolStatus.SUCCESS || status == ToolStatus.SUBMITTED || status == ToolStatus.PARTIAL
    companion object {
        fun success(msg: String, data: JsonElement? = null, verified: Boolean = true, untrusted: Boolean = false) =
            ToolResult(ToolStatus.SUCCESS, msg, data, untrusted, verified)
        fun failed(msg: String) = ToolResult(ToolStatus.FAILED, msg)
    }
}

data class ToolContext(
    val taskId: Long?,
    val origin: RequestOrigin,
    val tainted: Boolean = false,
    val preapprovedTools: Set<String> = emptySet(),
)

/** A typed, validated, permission-aware capability exposed to the orchestrator and the model. */
abstract class NovaTool {
    abstract val name: String
    abstract val description: String
    abstract val agent: AgentId
    abstract val risk: RiskLevel
    abstract val schema: JsonObject
    open val permissions: List<String> = emptyList()
    open val specialAccess: List<SpecialAccess> = emptyList()
    /** Some tools need online services (email). Offline execution is refused up front. */
    open val requiresNetwork: Boolean = false

    /** Returns an error description or null if [args] are valid. Required fields are checked by the executor. */
    open fun validate(args: JsonObject): String? = null

    /**
     * Runs after validation and permission checks but before the security policy / approval. Used to
     * resolve ambiguity (e.g. two contacts named "אייל") so the user is never asked to approve a vague action.
     * Return a non-null result to stop the pipeline.
     */
    open suspend fun precheck(args: JsonObject, ctx: ToolContext): ToolResult? = null

    /** Hebrew/English summary shown in the approval dialog. */
    open suspend fun describeForApproval(args: JsonObject): String = args.entries.joinToString("\n") { "${it.key}: ${it.value.display()}" }

    abstract suspend fun execute(args: JsonObject, ctx: ToolContext): ToolResult
}

// ---- JSON helpers -------------------------------------------------------------------------

fun JsonElement.display(): String = when (this) {
    is JsonPrimitive -> contentOrNull ?: ""
    is JsonArray -> joinToString(", ") { it.display() }
    else -> toString()
}

fun JsonObject.string(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull?.trim()?.ifEmpty { null }
fun JsonObject.long(key: String): Long? = (this[key] as? JsonPrimitive)?.let { it.longOrNull ?: it.doubleOrNull?.toLong() ?: it.contentOrNull?.toLongOrNull() }
fun JsonObject.int(key: String): Int? = long(key)?.toInt()
fun JsonObject.bool(key: String): Boolean? = (this[key] as? JsonPrimitive)?.let { it.booleanOrNull ?: it.contentOrNull?.toBooleanStrictOrNull() }
fun JsonObject.stringList(key: String): List<String> = (this[key] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull } ?: emptyList()

/** Tiny JSON-Schema builder compatible with Anthropic, OpenAI and Gemini function declarations. */
class SchemaBuilder {
    private val props = LinkedHashMap<String, JsonObject>()
    private val required = mutableListOf<String>()
    fun string(name: String, desc: String, req: Boolean = false, enum: List<String>? = null) {
        props[name] = buildJsonObject {
            put("type", "string"); put("description", desc)
            enum?.let { e -> put("enum", buildJsonArray { e.forEach { add(JsonPrimitive(it)) } }) }
        }
        if (req) required += name
    }
    fun integer(name: String, desc: String, req: Boolean = false) { props[name] = buildJsonObject { put("type", "integer"); put("description", desc) }; if (req) required += name }
    fun boolean(name: String, desc: String, req: Boolean = false) { props[name] = buildJsonObject { put("type", "boolean"); put("description", desc) }; if (req) required += name }
    fun stringArray(name: String, desc: String, req: Boolean = false) {
        props[name] = buildJsonObject { put("type", "array"); put("description", desc); put("items", buildJsonObject { put("type", "string") }) }
        if (req) required += name
    }
    fun build(): JsonObject = buildJsonObject {
        put("type", "object")
        put("properties", JsonObject(props))
        put("required", buildJsonArray { required.forEach { add(JsonPrimitive(it)) } })
    }
    val requiredFields: List<String> get() = required
}

fun schema(block: SchemaBuilder.() -> Unit): JsonObject = SchemaBuilder().apply(block).build()

fun JsonObject.requiredFields(): List<String> =
    (this["required"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull } ?: emptyList()

fun JsonObject.propertyType(field: String): String? =
    ((this["properties"] as? JsonObject)?.get(field) as? JsonObject)?.string("type")
