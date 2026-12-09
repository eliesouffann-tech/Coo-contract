package com.nova.ai.notifications

import android.app.Notification
import android.app.PendingIntent
import android.app.RemoteInput
import android.content.Context
import android.content.Intent
import android.os.Bundle
import com.nova.ai.data.db.NotificationDao
import com.nova.ai.data.db.NotificationRecordEntity
import com.nova.ai.data.prefs.NotificationPriority
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withTimeoutOrNull
import javax.inject.Inject
import javax.inject.Singleton

/** A posted notification plus its live (non-persistable) reply action. */
data class LiveNotification(
    val record: NotificationRecordEntity,
    val replyAction: Notification.Action?,
    val contentIntent: PendingIntent?,
)

data class AnnouncementEvent(val record: NotificationRecordEntity, val announceContent: Boolean)

enum class ReplyOutcome { VERIFIED, SUBMITTED_UNVERIFIED, NO_REPLY_ACTION, NOT_FOUND, FAILED }

/**
 * Holds the notifications currently on the device as seen by [NovaNotificationListener].
 * Reply actions are PendingIntents owned by the posting app — they cannot be persisted, so only
 * notifications still present can be replied to. History is persisted (without PendingIntents) in Room.
 */
@Singleton
class NotificationHub @Inject constructor(
    @ApplicationContext private val context: Context,
    private val dao: NotificationDao,
) {
    private val live = LinkedHashMap<String, LiveNotification>()
    private val _active = MutableStateFlow<List<LiveNotification>>(emptyList())
    val active: StateFlow<List<LiveNotification>> = _active
    private val _announcements = MutableSharedFlow<AnnouncementEvent>(extraBufferCapacity = 16)
    val announcements: SharedFlow<AnnouncementEvent> = _announcements
    private val _listenerConnected = MutableStateFlow(false)
    val listenerConnected: StateFlow<Boolean> = _listenerConnected

    private val replyWatchers = mutableMapOf<String, Pair<String, CompletableDeferred<Boolean>>>()

    fun setConnected(v: Boolean) { _listenerConnected.value = v }

    suspend fun onPosted(n: LiveNotification, announce: Boolean, announceContent: Boolean) {
        synchronized(live) {
            live[n.record.key] = n
            _active.value = live.values.sortedByDescending { it.record.postedAt }
            replyWatchers[n.record.key]?.let { (text, d) ->
                if (n.record.text.contains(text.take(40)) || n.record.title.contains(text.take(40))) d.complete(true)
            }
        }
        dao.upsert(n.record)
        if (announce) _announcements.tryEmit(AnnouncementEvent(n.record, announceContent))
    }

    suspend fun onRemoved(key: String) {
        synchronized(live) { live.remove(key); _active.value = live.values.sortedByDescending { it.record.postedAt } }
        dao.markRemoved(key)
    }

    fun get(key: String): LiveNotification? = synchronized(live) { live[key] }

    @Volatile private var focusedKey: String? = null
    /** Marks the conversation the user is currently dealing with (e.g. just read aloud in NOVA LIVE). */
    fun focus(key: String) { focusedKey = key }
    fun focused(): LiveNotification? = focusedKey?.let(::get)

    fun latest(packages: Set<String>? = null, requireReply: Boolean = false): LiveNotification? = synchronized(live) {
        live.values.filter { (packages == null || it.record.packageName in packages) && (!requireReply || it.replyAction != null) }
            .maxByOrNull { it.record.postedAt }
    }

    fun findBySender(name: String, packages: Set<String>? = null): LiveNotification? = synchronized(live) {
        val n = com.nova.ai.core.HebrewText.normalize(name)
        live.values.filter { packages == null || it.record.packageName in packages }
            .filter { r -> listOfNotNull(r.record.sender, r.record.title, r.record.conversationTitle).any { com.nova.ai.core.HebrewText.normalize(it).contains(n) } }
            .maxByOrNull { it.record.postedAt }
    }

    /**
     * Sends a reply through the notification's RemoteInput action. Delivery is only reported as VERIFIED
     * if the app re-posts the conversation containing the reply text within a few seconds; otherwise
     * the honest result is SUBMITTED_UNVERIFIED.
     */
    suspend fun reply(key: String, text: String): ReplyOutcome {
        val n = get(key) ?: return ReplyOutcome.NOT_FOUND
        val action = n.replyAction ?: return ReplyOutcome.NO_REPLY_ACTION
        val inputs = action.remoteInputs?.filter { it.allowFreeFormInput } ?: return ReplyOutcome.NO_REPLY_ACTION
        if (inputs.isEmpty()) return ReplyOutcome.NO_REPLY_ACTION
        val intent = Intent().addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
        val bundle = Bundle().apply { inputs.forEach { putCharSequence(it.resultKey, text) } }
        RemoteInput.addResultsToIntent(inputs.toTypedArray(), intent, bundle)
        val watcher = CompletableDeferred<Boolean>()
        synchronized(live) { replyWatchers[key] = text to watcher }
        return try {
            action.actionIntent.send(context, 0, intent)
            val verified = withTimeoutOrNull(5000) { watcher.await() } ?: false
            dao.markRead(key)
            if (verified) ReplyOutcome.VERIFIED else ReplyOutcome.SUBMITTED_UNVERIFIED
        } catch (e: PendingIntent.CanceledException) {
            ReplyOutcome.FAILED
        } finally {
            synchronized(live) { replyWatchers.remove(key) }
        }
    }

    fun open(key: String): Boolean {
        val n = get(key) ?: return false
        return runCatching { n.contentIntent?.send(); n.contentIntent != null }.getOrDefault(false)
    }

    suspend fun markRead(key: String) = dao.markRead(key)
    fun priorityOf(r: NotificationRecordEntity) = runCatching { NotificationPriority.valueOf(r.priority) }.getOrDefault(NotificationPriority.NORMAL)
}
