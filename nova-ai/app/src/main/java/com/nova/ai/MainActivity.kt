package com.nova.ai

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.fragment.app.FragmentActivity
import com.nova.ai.core.AppLanguage
import com.nova.ai.data.prefs.ThemeMode
import com.nova.ai.security.ApprovalRequest
import com.nova.ai.security.BiometricGate
import com.nova.ai.security.PermissionInfo
import com.nova.ai.security.SpecialAccess
import com.nova.ai.ui.NovaApp
import com.nova.ai.ui.PlatformActions
import com.nova.ai.ui.Route
import com.nova.ai.ui.components.NovaBackground
import com.nova.ai.ui.screens.WelcomeScreen
import com.nova.ai.ui.theme.NovaTheme
import com.nova.ai.ui.vm.MainViewModel
import com.nova.ai.voice.LiveSession
import dagger.hilt.android.AndroidEntryPoint

/**
 * Single activity hosting the Compose UI. Also the landing point for the assist gesture (ACTION_ASSIST /
 * VOICE_COMMAND), launcher shortcuts, the Quick Settings tile and the Microsoft OAuth redirect. It owns
 * every system dialog the backend needs: runtime permissions, MediaStore trash confirmation, Google
 * consent and BiometricPrompt.
 */
@AndroidEntryPoint
class MainActivity : FragmentActivity(), PlatformActions {
    private val vm: MainViewModel by viewModels()
    private val startRoute = mutableStateOf<Route?>(null)

    private val permissionLauncher = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { }
    private val trashLauncher = registerForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { r ->
        vm.deletion.pending.value?.let { vm.deletion.onSystemResult(it.id, r.resultCode == RESULT_OK) }
    }
    private val googleLauncher = registerForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { r ->
        vm.google.onResolutionResult(r.data)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        handleIntent(intent)
        setContent {
            val s by vm.settings.collectAsState()
            val pendingTrash by vm.deletion.pending.collectAsState()
            val googleRes by vm.google.pendingResolution.collectAsState()
            LaunchedEffect(pendingTrash) { pendingTrash?.let { trashLauncher.launch(IntentSenderRequest.Builder(it.intentSender).build()) } }
            LaunchedEffect(googleRes) { googleRes?.let { pi -> googleLauncher.launch(IntentSenderRequest.Builder(pi.intentSender).build()); vm.google.clearResolution() } }
            val settings = s
            NovaTheme(settings?.theme ?: ThemeMode.DARK, settings?.language ?: AppLanguage.HEBREW) {
                when {
                    settings == null -> NovaBackground {}
                    !settings.onboardingDone -> WelcomeScreen({ n, l -> vm.finishOnboarding(n, l) }, ::requestBasics)
                    else -> NovaApp(vm, settings, this, startRoute.value) { startRoute.value = null }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntent(intent)
    }

    private fun handleIntent(i: Intent?) {
        val data = i?.data
        if (data != null && data.scheme == "com.nova.ai" && data.host == "oauth") { vm.handleMicrosoftRedirect(data); return }
        when (i?.action) {
            ACTION_VOICE, Intent.ACTION_ASSIST, Intent.ACTION_VOICE_COMMAND -> { startRoute.value = Route.HOME; vm.listen() }
            // Activity is in the foreground here, so starting the microphone foreground service is permitted.
            ACTION_LIVE -> { startRoute.value = Route.LIVE; LiveSession.start(this) }
            ACTION_CLEAN -> { startRoute.value = Route.HOME; vm.send("תעשי לי סדר בכל הטלפון") }
            ACTION_NOTIFICATIONS -> startRoute.value = Route.NOTIFICATIONS
        }
    }

    // ---- PlatformActions ---------------------------------------------------------------------
    override fun requestPermission(p: PermissionInfo) {
        when (p.special) {
            SpecialAccess.NOTIFICATION_LISTENER -> openListenerSettings()
            SpecialAccess.EXACT_ALARMS -> openExactAlarmSettings()
            SpecialAccess.DEFAULT_ASSISTANT -> startSafely(Intent(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS), Intent(Settings.ACTION_VOICE_INPUT_SETTINGS))
            null -> permissionLauncher.launch(p.runtime.toTypedArray())
        }
    }

    override fun requestBasics() = permissionLauncher.launch(arrayOf(Manifest.permission.RECORD_AUDIO, Manifest.permission.POST_NOTIFICATIONS, Manifest.permission.READ_CONTACTS))

    override fun openListenerSettings() = startSafely(
        Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS).putExtra(Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME,
            android.content.ComponentName(this, com.nova.ai.notifications.NovaNotificationListener::class.java).flattenToString()),
        Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS),
    )

    override fun openExactAlarmSettings() = startSafely(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:$packageName")))

    override suspend fun approveWithBiometric(req: ApprovalRequest): Boolean {
        // Without any screen lock configured there is nothing to verify against; the on-screen approval
        // (the explicit tap) is then the strongest available confirmation.
        if (!BiometricGate.available(this)) return true
        return BiometricGate.authenticate(this, req.title, req.details.take(120))
    }

    private fun startSafely(vararg intents: Intent) {
        for (i in intents) if (runCatching { startActivity(i) }.isSuccess) return
    }

    companion object {
        const val ACTION_VOICE = "com.nova.ai.action.VOICE"
        const val ACTION_LIVE = "com.nova.ai.action.LIVE"
        const val ACTION_CLEAN = "com.nova.ai.action.CLEAN"
        const val ACTION_NOTIFICATIONS = "com.nova.ai.action.NOTIFICATIONS"
    }
}
