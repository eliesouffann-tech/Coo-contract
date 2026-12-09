package com.nova.ai.voice

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioFocusRequest
import android.media.AudioManager
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import javax.inject.Inject
import javax.inject.Singleton

data class AudioRoute(val bluetoothAvailable: Boolean, val bluetoothActive: Boolean, val deviceName: String?)

/** Bluetooth microphone/headset routing (Android 12+ communication-device API) and audio focus. */
@Singleton
class AudioRouter @Inject constructor(@ApplicationContext private val context: Context) {
    private val am = context.getSystemService(AudioManager::class.java)
    private val _route = MutableStateFlow(AudioRoute(false, false, null))
    val route: StateFlow<AudioRoute> = _route
    private var focusRequest: AudioFocusRequest? = null
    var onFocusLost: (() -> Unit)? = null
    var onFocusGained: (() -> Unit)? = null

    private val btTypes = setOf(AudioDeviceInfo.TYPE_BLUETOOTH_SCO, AudioDeviceInfo.TYPE_BLE_HEADSET)

    private val deviceCallback = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>) = refresh()
        override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>) = refresh()
    }

    fun start() { am.registerAudioDeviceCallback(deviceCallback, null); refresh() }
    fun stop() { runCatching { am.unregisterAudioDeviceCallback(deviceCallback) }; releaseBluetooth(); abandonFocus() }

    fun bluetoothDevice(): AudioDeviceInfo? = am.availableCommunicationDevices.firstOrNull { it.type in btTypes }

    fun refresh() {
        val bt = bluetoothDevice()
        val active = am.communicationDevice?.type in btTypes
        _route.value = AudioRoute(bt != null, active, bt?.productName?.toString())
    }

    /** Routes mic + voice output to the Bluetooth headset. Returns false if no headset is available. */
    fun useBluetooth(): Boolean {
        val d = bluetoothDevice() ?: return false.also { refresh() }
        val ok = runCatching { am.setCommunicationDevice(d) }.getOrDefault(false)
        refresh()
        return ok
    }

    fun releaseBluetooth() { runCatching { am.clearCommunicationDevice() }; refresh() }

    fun requestFocus(): Boolean {
        val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANT).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
            .setOnAudioFocusChangeListener { change ->
                when (change) {
                    AudioManager.AUDIOFOCUS_LOSS, AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> onFocusLost?.invoke()
                    AudioManager.AUDIOFOCUS_GAIN -> onFocusGained?.invoke()
                }
            }.build()
        focusRequest = req
        return am.requestAudioFocus(req) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
    }

    fun abandonFocus() { focusRequest?.let { am.abandonAudioFocusRequest(it) }; focusRequest = null }

    /** True while a phone call is active or ringing (used to pause NOVA LIVE). */
    fun inCall() = am.mode == AudioManager.MODE_IN_CALL || am.mode == AudioManager.MODE_RINGTONE
}

/** Adaptive energy-based voice activity detector used for barge-in while NOVA speaks. Pure Kotlin. */
class EnergyVad(private val marginDb: Double = 12.0, private val minSpeechFrames: Int = 6) {
    private var noiseDb = -60.0
    private var speechFrames = 0

    fun rmsDb(frame: ShortArray, len: Int = frame.size): Double {
        if (len == 0) return -90.0
        var sum = 0.0
        for (i in 0 until len) { val v = frame[i] / 32768.0; sum += v * v }
        val rms = kotlin.math.sqrt(sum / len)
        return if (rms <= 1e-9) -90.0 else 20 * kotlin.math.log10(rms)
    }

    /** Returns true once sustained speech is detected. */
    fun feed(frame: ShortArray, len: Int = frame.size): Boolean {
        val db = rmsDb(frame, len)
        if (db > noiseDb + marginDb) speechFrames++ else {
            speechFrames = 0
            noiseDb = noiseDb * 0.95 + db * 0.05
        }
        return speechFrames >= minSpeechFrames
    }

    fun reset() { speechFrames = 0 }
}
