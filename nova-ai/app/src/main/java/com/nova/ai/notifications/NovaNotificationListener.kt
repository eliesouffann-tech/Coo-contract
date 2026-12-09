package com.nova.ai.notifications

import android.app.Notification
import android.content.pm.PackageManager
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import androidx.core.app.NotificationCompat
import com.nova.ai.automation.AutomationEngine
import com.nova.ai.data.db.NotificationRecordEntity
import com.nova.ai.data.prefs.SettingsRepository
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.time.LocalTime
import javax.inject.Inject

/**
 * Receives notifications the user authorised in system settings. Only notification content the posting
 * app chose to expose is visible here — NOVA has no access to WhatsApp's or any app's private database.
 */
@AndroidEntryPoint
class NovaNotificationListener : NotificationListenerService() {
    @Inject lateinit var hub: NotificationHub
    @Inject lateinit var settings: SettingsRepository
    @Inject lateinit var automations: AutomationEngine
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    override fun onListenerConnected() {
        hub.setConnected(true)
        scope.launch { runCatching { activeNotifications?.forEach { handle(it, announce = false) } } }
    }

    override fun onListenerDisconnected() { hub.setConnected(false) }
    override fun onDestroy() { scope.cancel(); super.onDestroy() }

    override fun onNotificationPosted(sbn: StatusBarNotification) { scope.launch { handle(sbn, announce = true) } }
    override fun onNotificationRemoved(sbn: StatusBarNotification) { scope.launch { hub.onRemoved(sbn.key) } }

    private suspend fun handle(sbn: StatusBarNotification, announce: Boolean) {
        if (sbn.packageName == packageName) return
        val n = sbn.notification ?: return
        if (n.flags and Notification.FLAG_GROUP_SUMMARY != 0) return
        if (sbn.isOngoing) return
        val parsed = NotificationParser.parse(n) ?: return
        val label = runCatching {
            val info = if (android.os.Build.VERSION.SDK_INT >= 33) packageManager.getApplicationInfo(sbn.packageName, PackageManager.ApplicationInfoFlags.of(0))
                else @Suppress("DEPRECATION") packageManager.getApplicationInfo(sbn.packageName, 0)
            packageManager.getApplicationLabel(info).toString()
        }.getOrDefault(sbn.packageName)
        val s = settings.current()
        val now = LocalTime.now()
        val incoming = IncomingNotification(
            sbn.key, sbn.packageName, label, parsed.title, parsed.text, parsed.sender, parsed.conversationTitle,
            n.category, sbn.postTime, parsed.replyAction != null,
        )
        val c = NotificationClassifier.classify(incoming, ClassifierConfig(
            s.mode, s.importantApps, s.ignoredApps, s.importantContacts, s.familyContacts,
            s.quietHoursEnabled, s.quietStartMinutes, s.quietEndMinutes, now.hour * 60 + now.minute, s.workStartMinutes, s.workEndMinutes,
        ))
        if (c.priority == com.nova.ai.data.prefs.NotificationPriority.IGNORED) return
        val record = NotificationRecordEntity(
            key = sbn.key, packageName = sbn.packageName, appLabel = label, title = parsed.title, text = parsed.text,
            conversationTitle = parsed.conversationTitle, sender = parsed.sender, postedAt = sbn.postTime,
            priority = c.priority.name, hasReplyAction = parsed.replyAction != null, sensitive = c.sensitive,
        )
        val shouldAnnounce = announce && c.announce && s.liveAnnounceNotifications &&
            NotificationClassifier.atLeast(c.priority, s.announceMinPriority)
        hub.onPosted(LiveNotification(record, parsed.replyAction, n.contentIntent), shouldAnnounce, c.announceContent)
        if (announce) automations.onNotification(record)
    }
}

/** Extracts title/text/sender and the free-form reply action from a notification (incl. MessagingStyle). */
object NotificationParser {
    data class Parsed(val title: String, val text: String, val sender: String?, val conversationTitle: String?, val replyAction: Notification.Action?)

    fun parse(n: Notification): Parsed? {
        val extras = n.extras ?: return null
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
        val big = extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString()
        var text = big ?: extras.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty()
        val convTitle = extras.getCharSequence(Notification.EXTRA_CONVERSATION_TITLE)?.toString()
        var sender: String? = null
        val style = NotificationCompat.MessagingStyle.extractMessagingStyleFromNotification(n)
        if (style != null && style.messages.isNotEmpty()) {
            val last = style.messages.last()
            text = last.text?.toString() ?: text
            sender = last.person?.name?.toString()
        }
        if (title.isBlank() && text.isBlank()) return null
        val reply = n.actions?.firstOrNull { a -> a.remoteInputs?.any { it.allowFreeFormInput } == true }
        return Parsed(title, text, sender ?: title.substringBefore(":").ifBlank { null }, convTitle, reply)
    }

}
