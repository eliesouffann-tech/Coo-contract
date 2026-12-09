package com.nova.ai.voice

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.IBinder
import android.os.PowerManager
import android.telephony.TelephonyCallback
import android.telephony.TelephonyManager
import android.view.KeyEvent
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.nova.ai.MainActivity
import com.nova.ai.R
import com.nova.ai.agents.AgentStateHolder
import com.nova.ai.agents.IntentType
import com.nova.ai.agents.LocalIntentParser
import com.nova.ai.agents.Orchestrator
import com.nova.ai.agents.SphereState
import com.nova.ai.calendar.Notifier
import com.nova.ai.calendar.ReminderScheduler
import com.nova.ai.core.tr
import com.nova.ai.data.db.TaskOrigin
import com.nova.ai.data.prefs.SettingsRepository
import com.nova.ai.notifications.AnnouncementEvent
import com.nova.ai.notifications.NotificationHub
import com.nova.ai.security.ApprovalChannel
import com.nova.ai.security.ApprovalManager
import com.nova.ai.security.EmergencyStopBus
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentLinkedQueue
import javax.inject.Inject
import javax.inject.Singleton

data class LiveState(val running: Boolean = false, val paused: Boolean = false, val pauseReason: String? = null,
                     val lastHeard: String = "", val lastSpoken: String = "", val bluetooth: Boolean = false)

@Singleton
class LiveSession @Inject constructor() {
    private val _state = MutableStateFlow(LiveState())
    val state: StateFlow<LiveState> = _state
    fun update(f: (LiveState) -> LiveState) { _state.value = f(_state.value) }

    companion object {
        const val ACTION_START = "com.nova.ai.live.START"
        const val ACTION_PAUSE = "com.nova.ai.live.PAUSE"
        const val ACTION_RESUME = "com.nova.ai.live.RESUME"
        const val ACTION_STOP = "com.nova.ai.live.STOP"

        /** Must be called while NOVA is in the foreground (Android 14+ microphone FGS rule). */
        fun start(context: Context) = ContextCompat.startForegroundService(context, Intent(context, NovaLiveService::class.java).setAction(ACTION_START))
        fun stop(context: Context) = context.startService(Intent(context, NovaLiveService::class.java).setAction(ACTION_STOP))
    }
}

/**
 * NOVA LIVE — continuous hands-free conversation. Runs as a microphone foreground service with a
 * persistent notification (Android also shows its privacy indicator). Supports Bluetooth headsets,
 * audio focus, pausing during phone calls, notification announcements, headset-button control and
 * optional barge-in.
 */
@AndroidEntryPoint
class NovaLiveService : Service() {
    @Inject lateinit var speech: SpeechEngine
    @Inject lateinit var tts: TtsEngine
    @Inject lateinit var router: AudioRouter
    @Inject lateinit var orchestrator: Orchestrator
    @Inject lateinit var settings: SettingsRepository
    @Inject lateinit var hub: NotificationHub
    @Inject lateinit var approvals: ApprovalManager
    @Inject lateinit var session: LiveSession
    @Inject lateinit var stateHolder: AgentStateHolder
    @Inject lateinit var voiceBus: VoiceBus
    @Inject lateinit var reminders: ReminderScheduler
    @Inject lateinit var emergency: EmergencyStopBus

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var loop: Job? = null
    private val announcements = ConcurrentLinkedQueue<AnnouncementEvent>()
    private val speechQueue = ConcurrentLinkedQueue<String>()
    @Volatile private var paused = false
    @Volatile private var pausedByCall = false
    private var wakeLock: PowerManager.WakeLock? = null
    private var mediaSession: MediaSession? = null
    private var telephonyCallback: TelephonyCallback? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            LiveSession.ACTION_PAUSE -> setPaused(true, tr("הושהה", "Paused"))
            LiveSession.ACTION_RESUME -> setPaused(false, null)
            LiveSession.ACTION_STOP -> { shutdown(); return START_NOT_STICKY }
            else -> startLive()
        }
        return START_NOT_STICKY
    }

    private fun startLive() {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) { stopSelf(); return }
        Notifier.ensureChannels(this)
        ServiceCompat.startForeground(this, NOTIF_ID, buildNotification(tr("NOVA מאזינה", "NOVA is listening")), ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
        if (loop?.isActive == true) return
        voiceBus.setLiveActive(true)
        session.update { LiveState(running = true) }
        router.start()
        router.onFocusLost = { if (!paused) { tts.stop(); speech.cancel() } }
        registerCallState()
        setupMediaSession()
        scope.launch { hub.announcements.collect { announcements.add(it); if (tts.speaking.not()) speech.cancel() } }
        scope.launch { voiceBus.speak.collect { speechQueue.add(it); speech.cancel() } }
        scope.launch { reminders.fired.collect { speechQueue.add(tr("תזכורת: ", "Reminder: ") + it.text); speech.cancel() } }
        scope.launch { emergency.events.collect { shutdown() } }
        loop = scope.launch { runLoop() }
    }

    @SuppressLint("WakelockTimeout")
    private suspend fun runLoop() {
        val s = settings.current()
        if (s.keepAwakeWhileLive) wakeLock = getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "nova:live").apply { acquire(60 * 60_000L) }
        val bt = s.preferBluetoothMic && router.useBluetooth()
        session.update { it.copy(bluetooth = bt) }
        tts.configure(s.language.speechTag, s.ttsRate, s.ttsPitch, s.ttsVoiceName, bt)
        say(tr("NOVA LIVE פעילה. אני מקשיבה, ${s.userName}.", "NOVA LIVE is on. I'm listening, ${s.userName}."))
        var consecutiveErrors = 0
        while (scope.isActive) {
            if (paused || router.inCall()) { stateHolder.set(SphereState.IDLE, tr("מושהה", "Paused")); delay(700); continue }
            speechQueue.poll()?.let { say(it); continue }
            announcements.poll()?.let { handleAnnouncement(it); continue }
            stateHolder.set(SphereState.LISTENING)
            router.requestFocus()
            val result = speech.listenOnce(settings.current().language.speechTag)
            when (result) {
                is SpeechResult.Text -> { consecutiveErrors = 0; handleUtterance(result.text) }
                SpeechResult.Silence -> consecutiveErrors = 0
                is SpeechResult.Error -> {
                    consecutiveErrors++
                    if (result.message == "permission") { say(tr("אין הרשאת מיקרופון.", "No microphone permission.")); shutdown(); return }
                    if (consecutiveErrors == 3) say(tr("יש בעיה בזיהוי הדיבור (${result.message}). אמשיך לנסות.", "Speech recognition problem (${result.message}). Retrying."))
                    delay(if (consecutiveErrors > 3) 3000 else 600)
                }
            }
            // Bluetooth headset disconnected mid-session → fall back to the phone microphone.
            if (session.state.value.bluetooth && !router.route.value.bluetoothAvailable) {
                session.update { it.copy(bluetooth = false) }
                router.releaseBluetooth()
                tts.configure(settings.current().language.speechTag, s.ttsRate, s.ttsPitch, s.ttsVoiceName, false)
                say(tr("האוזניות התנתקו. עברתי למיקרופון של הטלפון.", "Headset disconnected. Switched to the phone microphone."))
            }
        }
    }

    private suspend fun handleUtterance(text: String) {
        session.update { it.copy(lastHeard = text) }
        val intent = LocalIntentParser.parse(text)
        // Voice approval of a pending sensitive action.
        approvals.latest()?.let { req ->
            if (intent.type == IntentType.YES || intent.type == IntentType.NO) {
                val ok = approvals.resolve(req.id, intent.type == IntentType.YES, ApprovalChannel.VOICE)
                if (!ok) say(tr("הפעולה הזו דורשת אישור ביומטרי במסך.", "This action needs biometric approval on screen."))
                return
            }
        }
        if (intent.type == IntentType.STOP && LocalIntentParser.clean(text).split(' ').size <= 2) { say(tr("עוצרת את NOVA LIVE.", "Stopping NOVA LIVE.")); shutdown(); return }
        stateHolder.set(SphereState.THINKING)
        // Run the request concurrently so approvals can be answered by voice while it waits.
        val job = scope.launch {
            val reply = orchestrator.handle(text, TaskOrigin.USER_VOICE)
            if (reply.text.isNotBlank()) speechQueue.add(reply.text)
        }
        while (job.isActive) {
            if (approvals.latest() != null) {
                val req = approvals.latest()!!
                say(tr("צריך את אישורך: ${req.title}. ${req.details}. לאשר?", "I need your approval: ${req.title}. ${req.details}. Approve?"))
                val answer = speech.listenOnce(settings.current().language.speechTag)
                if (answer is SpeechResult.Text) handleUtterance(answer.text)
            } else delay(150)
        }
        speechQueue.poll()?.let { say(it) }
    }

    private suspend fun handleAnnouncement(e: AnnouncementEvent) {
        val s = settings.current()
        val who = e.record.sender ?: e.record.title
        say(tr("${s.userName}, קיבלת עכשיו הודעת ${e.record.appLabel} מ$who.", "${s.userName}, new ${e.record.appLabel} message from $who.") +
            if (e.announceContent) tr(" תרצה שאקריא לך אותה?", " Want me to read it?") else tr(" התוכן מוסתר.", " Content hidden."))
        if (!e.announceContent) return
        val answer = speech.listenOnce(s.language.speechTag)
        if (answer is SpeechResult.Text) {
            when (LocalIntentParser.parse(answer.text).type) {
                IntentType.YES -> { hub.focus(e.record.key); hub.markRead(e.record.key); say(e.record.text) }
                IntentType.NO -> say(tr("בסדר.", "OK."))
                else -> { hub.focus(e.record.key); handleUtterance(answer.text) }
            }
        }
    }

    private suspend fun say(text: String) {
        if (text.isBlank()) return
        session.update { it.copy(lastSpoken = text) }
        stateHolder.set(SphereState.SPEAKING)
        router.requestFocus()
        val barge = if (settings.current().bargeInEnabled && session.state.value.bluetooth) scope.launch(Dispatchers.IO) { bargeInMonitor() } else null
        tts.speak(text)
        barge?.cancel()
        router.abandonFocus()
    }

    /** Stops TTS when sustained user speech is detected (only with a headset, to avoid self-echo). */
    @SuppressLint("MissingPermission")
    private suspend fun bargeInMonitor() {
        val rate = 16000
        val size = AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT).coerceAtLeast(3200)
        val rec = runCatching { AudioRecord(MediaRecorder.AudioSource.VOICE_COMMUNICATION, rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, size) }.getOrNull() ?: return
        val vad = EnergyVad()
        val buf = ShortArray(320)
        try {
            rec.startRecording()
            delay(400) // ignore the first moment of our own speech
            while (scope.isActive && tts.speaking) {
                val n = rec.read(buf, 0, buf.size)
                if (n > 0 && vad.feed(buf, n)) { tts.stop(); break }
            }
        } finally { runCatching { rec.stop() }; rec.release() }
    }

    private fun setPaused(p: Boolean, reason: String?) {
        paused = p
        if (p) { tts.stop(); speech.cancel() }
        session.update { it.copy(paused = p, pauseReason = reason) }
        updateNotification(if (p) tr("NOVA LIVE מושהית", "NOVA LIVE paused") else tr("NOVA מאזינה", "NOVA is listening"))
    }

    private fun registerCallState() {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.READ_PHONE_STATE) != PackageManager.PERMISSION_GRANTED) return
        val tm = getSystemService(TelephonyManager::class.java) ?: return
        val cb = object : TelephonyCallback(), TelephonyCallback.CallStateListener {
            override fun onCallStateChanged(state: Int) {
                when (state) {
                    TelephonyManager.CALL_STATE_RINGING, TelephonyManager.CALL_STATE_OFFHOOK -> if (!paused) { pausedByCall = true; setPaused(true, tr("שיחת טלפון", "Phone call")) }
                    TelephonyManager.CALL_STATE_IDLE -> if (pausedByCall) scope.launch {
                        pausedByCall = false
                        if (settings.current().resumeAfterCall) { delay(1500); setPaused(false, null); speechQueue.add(tr("חזרתי. במה אפשר לעזור?", "I'm back. How can I help?")) }
                    }
                }
            }
        }
        tm.registerTelephonyCallback(mainExecutor, cb)
        telephonyCallback = cb
    }

    private fun setupMediaSession() {
        mediaSession = MediaSession(this, "NovaLive").apply {
            setCallback(object : MediaSession.Callback() {
                override fun onMediaButtonEvent(mediaButtonIntent: Intent): Boolean {
                    val ev = androidx.core.content.IntentCompat.getParcelableExtra(mediaButtonIntent, Intent.EXTRA_KEY_EVENT, KeyEvent::class.java)
                    if (ev?.action == KeyEvent.ACTION_UP) {
                        if (tts.speaking) tts.stop() else setPaused(!paused, tr("הושהה מהאוזניות", "Paused from headset"))
                    }
                    return true
                }
            })
            setPlaybackState(PlaybackState.Builder().setActions(PlaybackState.ACTION_PLAY_PAUSE).setState(PlaybackState.STATE_PLAYING, 0, 1f).build())
            isActive = true
        }
    }

    private fun servicePi(action: String, code: Int) = PendingIntent.getService(this, code, Intent(this, NovaLiveService::class.java).setAction(action), PendingIntent.FLAG_IMMUTABLE)

    private fun buildNotification(text: String): Notification {
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java).setAction("com.nova.ai.action.LIVE"), PendingIntent.FLAG_IMMUTABLE)
        return NotificationCompat.Builder(this, Notifier.CHANNEL_LIVE)
            .setSmallIcon(R.drawable.ic_nova_tile).setContentTitle("NOVA LIVE").setContentText(text + tr(" · המיקרופון פעיל", " · microphone on"))
            .setOngoing(true).setContentIntent(open).setCategory(NotificationCompat.CATEGORY_SERVICE)
            .addAction(0, if (paused) tr("המשך", "Resume") else tr("השהה", "Pause"), servicePi(if (paused) LiveSession.ACTION_RESUME else LiveSession.ACTION_PAUSE, 1))
            .addAction(0, tr("עצור", "Stop"), servicePi(LiveSession.ACTION_STOP, 2))
            .build()
    }

    private fun updateNotification(text: String) {
        runCatching { getSystemService(android.app.NotificationManager::class.java).notify(NOTIF_ID, buildNotification(text)) }
    }

    private fun shutdown() {
        loop?.cancel()
        tts.stop(); speech.cancel()
        voiceBus.setLiveActive(false)
        session.update { LiveState() }
        stateHolder.set(SphereState.IDLE)
        router.stop()
        telephonyCallback?.let { getSystemService(TelephonyManager::class.java)?.unregisterTelephonyCallback(it) }
        mediaSession?.release(); mediaSession = null
        wakeLock?.takeIf { it.isHeld }?.release()
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() { if (session.state.value.running) shutdown(); scope.cancel(); super.onDestroy() }

    companion object { const val NOTIF_ID = 4242 }
}
