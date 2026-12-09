package com.nova.ai.calendar

import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.work.Data
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import com.nova.ai.MainActivity
import com.nova.ai.R
import com.nova.ai.core.tr
import com.nova.ai.data.db.ReminderDao
import com.nova.ai.data.db.ReminderEntity
import dagger.hilt.android.AndroidEntryPoint
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.launch
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

data class ScheduledReminder(val id: Long, val exact: Boolean)

/**
 * Exact reminders use AlarmManager.setExactAndAllowWhileIdle when the user granted "Alarms & reminders".
 * Otherwise WorkManager is used and the UI states the time is approximate (Android may defer it, and
 * Samsung battery optimisation can delay it further).
 */
@Singleton
class ReminderScheduler @Inject constructor(
    @ApplicationContext private val context: Context,
    private val dao: ReminderDao,
) {
    private val _fired = MutableSharedFlow<ReminderEntity>(extraBufferCapacity = 8)
    val fired: SharedFlow<ReminderEntity> = _fired

    fun canExact() = context.getSystemService(AlarmManager::class.java).canScheduleExactAlarms()

    suspend fun schedule(text: String, at: Long): ScheduledReminder {
        val exact = canExact()
        val id = dao.insert(ReminderEntity(text = text, triggerAt = at, exact = exact))
        arm(id, at, exact)
        return ScheduledReminder(id, exact)
    }

    fun arm(id: Long, at: Long, exact: Boolean) {
        if (exact) {
            val pi = PendingIntent.getBroadcast(context, id.toInt(), Intent(context, ReminderReceiver::class.java).putExtra("id", id),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            context.getSystemService(AlarmManager::class.java).setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
        } else {
            val delay = (at - System.currentTimeMillis()).coerceAtLeast(0)
            WorkManager.getInstance(context).enqueue(
                OneTimeWorkRequestBuilder<ReminderWorker>().setInitialDelay(delay, TimeUnit.MILLISECONDS)
                    .setInputData(Data.Builder().putLong("id", id).build()).addTag("reminder_$id").build()
            )
        }
    }

    suspend fun rearmAll() = dao.pendingOnce().forEach { arm(it.id, it.triggerAt, it.exact && canExact()) }

    suspend fun cancel(id: Long) {
        dao.delete(id)
        WorkManager.getInstance(context).cancelAllWorkByTag("reminder_$id")
        val pi = PendingIntent.getBroadcast(context, id.toInt(), Intent(context, ReminderReceiver::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_NO_CREATE)
        pi?.let { context.getSystemService(AlarmManager::class.java).cancel(it) }
    }

    suspend fun fire(id: Long) {
        val r = dao.get(id) ?: return
        if (r.fired) return
        dao.markFired(id)
        Notifier.show(context, Notifier.CHANNEL_REMINDERS, id.toInt() + 10_000, tr("תזכורת מ-NOVA", "NOVA reminder"), r.text)
        _fired.tryEmit(r)
    }
}

@AndroidEntryPoint
class ReminderReceiver : BroadcastReceiver() {
    @Inject lateinit var scheduler: ReminderScheduler
    override fun onReceive(context: Context, intent: Intent) {
        val id = intent.getLongExtra("id", -1).takeIf { it > 0 } ?: return
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch { try { scheduler.fire(id) } finally { pending.finish() } }
    }
}

class ReminderWorker(context: Context, params: WorkerParameters) : Worker(context, params) {
    override fun doWork(): Result {
        val id = inputData.getLong("id", -1)
        if (id > 0) applicationContext.sendBroadcast(Intent(applicationContext, ReminderReceiver::class.java).putExtra("id", id))
        return Result.success()
    }
}

object Notifier {
    const val CHANNEL_REMINDERS = "reminders"
    const val CHANNEL_REPORTS = "reports"
    const val CHANNEL_LIVE = "live"
    const val CHANNEL_SUGGEST = "suggestions"

    fun ensureChannels(context: Context) {
        val nm = context.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL_REMINDERS, tr("תזכורות", "Reminders"), NotificationManager.IMPORTANCE_HIGH))
        nm.createNotificationChannel(NotificationChannel(CHANNEL_REPORTS, tr("דוחות וסיכומים", "Reports & summaries"), NotificationManager.IMPORTANCE_DEFAULT))
        nm.createNotificationChannel(NotificationChannel(CHANNEL_LIVE, "NOVA LIVE", NotificationManager.IMPORTANCE_LOW))
        nm.createNotificationChannel(NotificationChannel(CHANNEL_SUGGEST, tr("הצעות", "Suggestions"), NotificationManager.IMPORTANCE_DEFAULT))
    }

    fun show(context: Context, channel: String, id: Int, title: String, text: String, action: String? = null) {
        ensureChannels(context)
        val intent = Intent(context, MainActivity::class.java).apply { action?.let { this.action = it }; flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP }
        val pi = PendingIntent.getActivity(context, id, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val n = NotificationCompat.Builder(context, channel).setSmallIcon(R.drawable.ic_nova_tile).setContentTitle(title)
            .setContentText(text).setStyle(NotificationCompat.BigTextStyle().bigText(text)).setContentIntent(pi).setAutoCancel(true).build()
        runCatching { context.getSystemService(NotificationManager::class.java).notify(id, n) }
    }
}
