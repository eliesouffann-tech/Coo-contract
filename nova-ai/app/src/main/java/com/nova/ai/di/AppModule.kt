package com.nova.ai.di

import android.content.Context
import androidx.room.Room
import com.nova.ai.agents.TaskManager
import com.nova.ai.automation.AutomationEngine
import com.nova.ai.calendar.CalendarRepository
import com.nova.ai.calendar.ReminderScheduler
import com.nova.ai.contacts.ContactsRepository
import com.nova.ai.core.NetworkMonitor
import com.nova.ai.data.db.NovaDatabase
import com.nova.ai.data.prefs.SettingsRepository
import com.nova.ai.documents.DocumentService
import com.nova.ai.documents.FileOrganizer
import com.nova.ai.email.EmailRepository
import com.nova.ai.gallery.GalleryRepository
import com.nova.ai.memory.MemoryRepository
import com.nova.ai.notifications.NotificationHub
import com.nova.ai.security.AndroidPermissionChecker
import com.nova.ai.security.ApprovalManager
import com.nova.ai.security.AuditLogger
import com.nova.ai.security.PermissionChecker
import com.nova.ai.storage.DeletionCoordinator
import com.nova.ai.storage.StorageRepository
import com.nova.ai.tools.*
import dagger.Binds
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object AppModule {
    @Provides @Singleton
    fun db(@ApplicationContext c: Context): NovaDatabase = Room.databaseBuilder(c, NovaDatabase::class.java, "nova.db").build()
    @Provides fun conversationDao(db: NovaDatabase) = db.conversationDao()
    @Provides fun taskDao(db: NovaDatabase) = db.taskDao()
    @Provides fun auditDao(db: NovaDatabase) = db.auditDao()
    @Provides fun memoryDao(db: NovaDatabase) = db.memoryDao()
    @Provides fun automationDao(db: NovaDatabase) = db.automationDao()
    @Provides fun notificationDao(db: NovaDatabase) = db.notificationDao()
    @Provides fun fileOperationDao(db: NovaDatabase) = db.fileOperationDao()
    @Provides fun reminderDao(db: NovaDatabase) = db.reminderDao()

    @Provides @Singleton
    fun json(): Json = Json { ignoreUnknownKeys = true; explicitNulls = false; encodeDefaults = true; classDiscriminator = "type" }

    @Provides @Singleton
    fun http(): OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS).readTimeout(120, TimeUnit.SECONDS).writeTimeout(60, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true).build()

    @Provides @Singleton
    fun registry(
        contacts: ContactsRepository, hub: NotificationHub, settings: SettingsRepository, email: EmailRepository,
        storage: StorageRepository, gallery: GalleryRepository, docs: DocumentService, organizer: FileOrganizer,
        deletion: DeletionCoordinator, calendar: CalendarRepository, reminders: ReminderScheduler, automations: AutomationEngine,
        tasks: TaskManager, approvals: ApprovalManager, memory: MemoryRepository, db: NovaDatabase,
    ): ToolRegistry {
        lateinit var registry: ToolRegistry
        registry = ToolRegistry(listOf(
            SearchContactsTool(contacts), InitiatePhoneCallTool(contacts),
            ReadNotificationsTool(hub, db.notificationDao(), settings), ReplyToNotificationTool(hub), OpenNotificationTool(hub),
            SearchEmailsTool(email, settings), DraftEmailTool(email), SendEmailTool(email), SaveEmailAttachmentsTool(email, organizer, settings),
            ScanStorageTool(storage), FindDuplicateFilesTool(storage), ClassifyDocumentsTool(docs), OrganizeDocumentsTool(docs),
            CreateFolderTool(organizer, docs), RenameFileTool(organizer), MoveFileTool(organizer), RequestFileDeletionTool(deletion, storage, gallery),
            FindDuplicatePhotosTool(gallery), FindSimilarPhotosTool(gallery),
            GetCalendarEventsTool(calendar), CreateCalendarEventTool(calendar), CreateReminderTool(reminders),
            GenerateDailySummaryTool(calendar, db.notificationDao(), contacts),
            CreateAutomationTool(automations) { registry.all.map { it.name }.toSet() }, GetTaskStatusTool(tasks), CancelTaskTool(tasks), RequestUserApprovalTool(approvals), RememberTool(memory),
        ))
        return registry
    }

    @Provides @Singleton
    fun executor(
        registry: ToolRegistry, permissions: PermissionChecker, approvals: ApprovalManager, audit: AuditLogger,
        tasks: TaskManager, settings: SettingsRepository, network: NetworkMonitor,
    ): ToolExecutor = ToolExecutor(
        registry, permissions,
        approvals = ApprovalGateway { tool, summary, reason, bio ->
            approvals.request(tool.name, toolTitle(tool), summary, tool.risk, reason, bio)
        },
        audit = audit, steps = tasks,
        settings = {
            val s = settings.current()
            ExecutionSettings(s.approvalMode, s.mode, s.biometricForHighRisk, s.emergencyStopped, s.disabledAgents, network.checkNow())
        },
    )

    private fun toolTitle(t: NovaTool) = com.nova.ai.core.tr(
        when (t.name) {
            "initiate_phone_call" -> "שיחת טלפון"; "reply_to_notification" -> "שליחת הודעה"; "send_email" -> "שליחת מייל"
            "draft_email" -> "יצירת טיוטה"; "request_file_deletion" -> "העברה לאשפה"; "organize_documents" -> "סידור מסמכים"
            "create_calendar_event" -> "אירוע ביומן"; "create_reminder" -> "תזכורת"; "create_automation" -> "אוטומציה חדשה"
            "create_folder" -> "יצירת תיקייה"; "rename_file" -> "שינוי שם קובץ"; "move_file" -> "העברת קובץ"; "save_email_attachments" -> "שמירת קבצים מצורפים"
            else -> t.name
        }, t.name.replace('_', ' '))

}

@Module
@InstallIn(SingletonComponent::class)
abstract class BindingsModule {
    @Binds abstract fun permissionChecker(impl: AndroidPermissionChecker): PermissionChecker
}
