package com.nova.ai.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

@Dao
interface ConversationDao {
    @Insert suspend fun insert(m: ConversationMessageEntity): Long
    @Query("SELECT * FROM conversation ORDER BY timestamp DESC LIMIT :limit")
    fun recent(limit: Int = 200): Flow<List<ConversationMessageEntity>>
    @Query("SELECT * FROM conversation ORDER BY timestamp DESC LIMIT :limit")
    suspend fun recentOnce(limit: Int): List<ConversationMessageEntity>
    @Query("DELETE FROM conversation") suspend fun clear()
}

@Dao
interface TaskDao {
    @Insert suspend fun insert(t: TaskEntity): Long
    @Update suspend fun update(t: TaskEntity)
    @Query("SELECT * FROM tasks WHERE id = :id") suspend fun get(id: Long): TaskEntity?
    @Query("UPDATE tasks SET status = :status, updatedAt = :now, resultSummary = COALESCE(:summary, resultSummary) WHERE id = :id")
    suspend fun setStatus(id: Long, status: TaskStatus, summary: String?, now: Long = System.currentTimeMillis())
    @Query("SELECT * FROM tasks WHERE status IN ('PENDING','PLANNING','RUNNING','WAITING_APPROVAL') ORDER BY createdAt DESC")
    fun active(): Flow<List<TaskEntity>>
    @Query("SELECT * FROM tasks ORDER BY createdAt DESC LIMIT :limit") fun history(limit: Int = 300): Flow<List<TaskEntity>>
    @Query("UPDATE tasks SET status = 'CANCELLED', updatedAt = :now WHERE status IN ('PENDING','PLANNING','RUNNING','WAITING_APPROVAL')")
    suspend fun cancelAllActive(now: Long = System.currentTimeMillis())
    @Insert suspend fun insertStep(s: TaskStepEntity): Long
    @Query("UPDATE task_steps SET status = :status, resultMessage = :msg, finishedAt = :now WHERE id = :id")
    suspend fun finishStep(id: Long, status: String, msg: String?, now: Long = System.currentTimeMillis())
    @Query("SELECT * FROM task_steps WHERE taskId = :taskId ORDER BY startedAt") fun steps(taskId: Long): Flow<List<TaskStepEntity>>
    @Query("DELETE FROM tasks") suspend fun clearAll()
}

@Dao
interface AuditDao {
    @Insert suspend fun insert(e: AuditLogEntity): Long
    @Query("SELECT * FROM audit_log ORDER BY timestamp DESC LIMIT :limit") fun recent(limit: Int = 500): Flow<List<AuditLogEntity>>
    @Query("SELECT * FROM audit_log ORDER BY timestamp DESC") suspend fun all(): List<AuditLogEntity>
    @Query("DELETE FROM audit_log WHERE timestamp < :before") suspend fun prune(before: Long)
}

@Dao
interface MemoryDao {
    @Upsert suspend fun upsert(m: MemoryEntity): Long
    @Query("SELECT * FROM memories ORDER BY category, key") fun all(): Flow<List<MemoryEntity>>
    @Query("SELECT * FROM memories ORDER BY category, key") suspend fun allOnce(): List<MemoryEntity>
    @Query("SELECT * FROM memories WHERE category = :category") suspend fun byCategory(category: String): List<MemoryEntity>
    @Query("SELECT * FROM memories WHERE category = :category AND `key` = :key LIMIT 1") suspend fun find(category: String, key: String): MemoryEntity?
    @Query("DELETE FROM memories WHERE id = :id") suspend fun delete(id: Long)
    @Query("DELETE FROM memories") suspend fun deleteAll()
}

@Dao
interface AutomationDao {
    @Insert suspend fun insert(a: AutomationEntity): Long
    @Update suspend fun update(a: AutomationEntity)
    @Query("SELECT * FROM automations ORDER BY createdAt DESC") fun all(): Flow<List<AutomationEntity>>
    @Query("SELECT * FROM automations WHERE enabled = 1") suspend fun enabled(): List<AutomationEntity>
    @Query("SELECT * FROM automations WHERE id = :id") suspend fun get(id: Long): AutomationEntity?
    @Query("DELETE FROM automations WHERE id = :id") suspend fun delete(id: Long)
    @Insert suspend fun insertRun(r: AutomationRunEntity): Long
    @Query("UPDATE automation_runs SET status = :status, message = :msg, finishedAt = :now WHERE id = :id")
    suspend fun finishRun(id: Long, status: String, msg: String?, now: Long = System.currentTimeMillis())
    @Query("SELECT * FROM automation_runs WHERE automationId = :id ORDER BY startedAt DESC LIMIT 50") fun runs(id: Long): Flow<List<AutomationRunEntity>>
    @Query("SELECT * FROM automation_runs ORDER BY startedAt DESC LIMIT 200") fun allRuns(): Flow<List<AutomationRunEntity>>
}

@Dao
interface NotificationDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun upsert(n: NotificationRecordEntity)
    @Query("SELECT * FROM notifications ORDER BY postedAt DESC LIMIT :limit") fun recent(limit: Int = 300): Flow<List<NotificationRecordEntity>>
    @Query("SELECT * FROM notifications WHERE packageName IN (:packages) ORDER BY postedAt DESC LIMIT :limit")
    fun byPackages(packages: List<String>, limit: Int = 200): Flow<List<NotificationRecordEntity>>
    @Query("SELECT * FROM notifications ORDER BY postedAt DESC LIMIT :limit") suspend fun recentOnce(limit: Int): List<NotificationRecordEntity>
    @Query("SELECT * FROM notifications WHERE postedAt >= :since ORDER BY postedAt DESC") suspend fun since(since: Long): List<NotificationRecordEntity>
    @Query("UPDATE notifications SET isRead = 1 WHERE `key` = :key") suspend fun markRead(key: String)
    @Query("UPDATE notifications SET removed = 1 WHERE `key` = :key") suspend fun markRemoved(key: String)
    @Query("DELETE FROM notifications WHERE postedAt < :before") suspend fun prune(before: Long)
    @Query("DELETE FROM notifications") suspend fun clear()
}

@Dao
interface FileOperationDao {
    @Insert suspend fun insert(op: FileOperationEntity): Long
    @Query("SELECT * FROM file_operations ORDER BY timestamp DESC LIMIT 300") fun recent(): Flow<List<FileOperationEntity>>
    @Query("SELECT * FROM file_operations WHERE id = :id") suspend fun get(id: Long): FileOperationEntity?
    @Query("UPDATE file_operations SET undone = 1 WHERE id = :id") suspend fun markUndone(id: Long)
}

@Dao
interface ReminderDao {
    @Insert suspend fun insert(r: ReminderEntity): Long
    @Query("SELECT * FROM reminders WHERE fired = 0 ORDER BY triggerAt") fun pending(): Flow<List<ReminderEntity>>
    @Query("SELECT * FROM reminders WHERE fired = 0") suspend fun pendingOnce(): List<ReminderEntity>
    @Query("SELECT * FROM reminders WHERE id = :id") suspend fun get(id: Long): ReminderEntity?
    @Query("UPDATE reminders SET fired = 1 WHERE id = :id") suspend fun markFired(id: Long)
    @Query("DELETE FROM reminders WHERE id = :id") suspend fun delete(id: Long)
}
