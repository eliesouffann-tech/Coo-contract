package com.nova.ai.automation

import com.nova.ai.data.prefs.OperatingMode
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject

@Serializable
sealed interface Trigger {
    @Serializable @SerialName("daily")
    data class Daily(val hour: Int, val minute: Int, /** java.time.DayOfWeek values 1..7; empty = every day */ val days: List<Int> = emptyList()) : Trigger
    @Serializable @SerialName("notification")
    data class OnNotification(val importantOnly: Boolean = true, val packages: List<String> = emptyList()) : Trigger
    @Serializable @SerialName("headset")
    data object OnHeadsetConnected : Trigger
    @Serializable @SerialName("new_document")
    data object OnNewDocument : Trigger
}

@Serializable
data class Conditions(val modes: List<OperatingMode> = emptyList(), val startMinutes: Int? = null, val endMinutes: Int? = null)

/** tool = a ToolRegistry name, or an internal action: speak_notification, suggest_live, notify. */
@Serializable
data class AutomationAction(val tool: String, val args: JsonObject = JsonObject(emptyMap()))

@Serializable
data class AutomationSpec(
    val trigger: Trigger,
    val conditions: Conditions = Conditions(),
    val actions: List<AutomationAction>,
    /** User pre-approved these actions to run unattended (only non-destructive tools qualify). */
    val preapproved: Boolean = false,
    /** Exact alarm requested (only honoured if the user granted exact alarms). */
    val exact: Boolean = false,
)

object InternalActions {
    const val SPEAK_NOTIFICATION = "speak_notification"
    const val SUGGEST_LIVE = "suggest_live"
    const val NOTIFY = "notify"
    val all = setOf(SPEAK_NOTIFICATION, SUGGEST_LIVE, NOTIFY)
}
