package com.nova.ai.data.db

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

enum class TaskStatus { PENDING, PLANNING, RUNNING, WAITING_APPROVAL, COMPLETED, FAILED, CANCELLED }
enum class TaskOrigin { USER_VOICE, USER_TEXT, AUTOMATION, SYSTEM }

@Entity(tableName = "conversation")
data class ConversationMessageEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val role: String, // user | assistant | system
    val text: String,
    val timestamp: Long = System.currentTimeMillis(),
)

@Entity(tableName = "tasks", indices = [Index("status"), Index("createdAt")])
data class TaskEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val title: String,
    val request: String,
    val origin: TaskOrigin,
    val status: TaskStatus,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
    val resultSummary: String? = null,
)

@Entity(tableName = "task_steps", indices = [Index("taskId")])
data class TaskStepEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val taskId: Long,
    val toolName: String,
    val argsJson: String,
    val status: String,
    val resultMessage: String? = null,
    val startedAt: Long = System.currentTimeMillis(),
    val finishedAt: Long? = null,
)

@Entity(tableName = "audit_log", indices = [Index("timestamp")])
data class AuditLogEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val timestamp: Long = System.currentTimeMillis(),
    val category: String,   // TOOL, PERMISSION, APPROVAL, SECURITY, AUTOMATION
    val toolName: String?,
    val action: String,
    val outcome: String,
    val details: String? = null,
    val taskId: Long? = null,
)

@Entity(tableName = "memories", indices = [Index(value = ["category", "key"], unique = true)])
data class MemoryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val category: String,
    val key: String,
    val value: String,
    val source: String = "user",
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
)

@Entity(tableName = "automations")
data class AutomationEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val naturalText: String,
    val specJson: String,          // serialized AutomationSpec (trigger, conditions, actions, policy)
    val enabled: Boolean = true,
    val createdAt: Long = System.currentTimeMillis(),
    val lastRunAt: Long? = null,
    val lastStatus: String? = null,
)

@Entity(tableName = "automation_runs", indices = [Index("automationId")])
data class AutomationRunEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val automationId: Long,
    val startedAt: Long = System.currentTimeMillis(),
    val finishedAt: Long? = null,
    val status: String,
    val message: String? = null,
)

@Entity(tableName = "notifications", indices = [Index("postedAt"), Index("packageName")])
data class NotificationRecordEntity(
    @PrimaryKey val key: String,
    val packageName: String,
    val appLabel: String,
    val title: String,
    val text: String,
    val conversationTitle: String?,
    val sender: String?,
    val postedAt: Long,
    val priority: String,
    val hasReplyAction: Boolean,
    val sensitive: Boolean,
    val isRead: Boolean = false,
    val removed: Boolean = false,
)

@Entity(tableName = "file_operations", indices = [Index("timestamp")])
data class FileOperationEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val timestamp: Long = System.currentTimeMillis(),
    val type: String,             // CREATE_FOLDER, MOVE, RENAME, TRASH, DELETE
    val documentUri: String,
    val sourceParentUri: String? = null,
    val targetParentUri: String? = null,
    val oldName: String? = null,
    val newName: String? = null,
    val undoable: Boolean,
    val undone: Boolean = false,
    val status: String = "DONE",
)

@Entity(tableName = "reminders")
data class ReminderEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val text: String,
    val triggerAt: Long,
    val exact: Boolean,
    val fired: Boolean = false,
    val createdAt: Long = System.currentTimeMillis(),
)
