package com.nova.ai

import android.app.Application
import androidx.hilt.work.HiltWorkerFactory
import androidx.work.Configuration
import com.nova.ai.automation.AutomationEngine
import com.nova.ai.calendar.Notifier
import com.nova.ai.core.Lang
import com.nova.ai.data.db.AuditDao
import com.nova.ai.data.db.NotificationDao
import com.nova.ai.data.prefs.SettingsRepository
import dagger.hilt.android.HiltAndroidApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltAndroidApp
class NovaApplication : Application(), Configuration.Provider {
    @Inject lateinit var workerFactory: HiltWorkerFactory
    @Inject lateinit var settings: SettingsRepository
    @Inject lateinit var automations: AutomationEngine
    @Inject lateinit var notificationDao: NotificationDao
    @Inject lateinit var auditDao: AuditDao
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    override val workManagerConfiguration: Configuration
        get() = Configuration.Builder().setWorkerFactory(workerFactory).build()

    override fun onCreate() {
        super.onCreate()
        Notifier.ensureChannels(this)
        scope.launch { settings.settings.collect { Lang.set(it.language) } }
        scope.launch {
            automations.rescheduleAll()
            // Retention: notification history 30 days, audit log 180 days.
            val now = System.currentTimeMillis()
            notificationDao.prune(now - 30L * 86_400_000)
            auditDao.prune(now - 180L * 86_400_000)
        }
    }
}
