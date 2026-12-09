package com.nova.ai.data.db

import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.TypeConverter
import androidx.room.TypeConverters

class Converters {
    @TypeConverter fun statusToString(s: TaskStatus) = s.name
    @TypeConverter fun stringToStatus(s: String) = TaskStatus.valueOf(s)
    @TypeConverter fun originToString(s: TaskOrigin) = s.name
    @TypeConverter fun stringToOrigin(s: String) = TaskOrigin.valueOf(s)
}

@Database(
    entities = [
        ConversationMessageEntity::class, TaskEntity::class, TaskStepEntity::class, AuditLogEntity::class,
        MemoryEntity::class, AutomationEntity::class, AutomationRunEntity::class, NotificationRecordEntity::class,
        FileOperationEntity::class, ReminderEntity::class,
    ],
    version = 1,
    exportSchema = true,
)
@TypeConverters(Converters::class)
abstract class NovaDatabase : RoomDatabase() {
    abstract fun conversationDao(): ConversationDao
    abstract fun taskDao(): TaskDao
    abstract fun auditDao(): AuditDao
    abstract fun memoryDao(): MemoryDao
    abstract fun automationDao(): AutomationDao
    abstract fun notificationDao(): NotificationDao
    abstract fun fileOperationDao(): FileOperationDao
    abstract fun reminderDao(): ReminderDao
}
