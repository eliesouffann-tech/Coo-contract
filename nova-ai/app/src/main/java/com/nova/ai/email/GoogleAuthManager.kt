package com.nova.ai.email

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.Scope
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.tasks.await
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Gmail OAuth via Google Identity Services' AuthorizationClient (the supported Android flow).
 * Requires an Android OAuth client registered in Google Cloud for package com.nova.ai and the signing
 * certificate's SHA-1 — see README. No client secret is shipped in the APK.
 */
@Singleton
class GoogleAuthManager @Inject constructor(@ApplicationContext private val context: Context) {
    private val scopes = listOf(
        Scope("https://www.googleapis.com/auth/gmail.modify"),
        Scope("https://www.googleapis.com/auth/gmail.send"),
    )
    private val _pendingResolution = MutableStateFlow<PendingIntent?>(null)
    /** UI observes this and launches the consent screen. */
    val pendingResolution: StateFlow<PendingIntent?> = _pendingResolution
    private val _connected = MutableStateFlow(false)
    val connected: StateFlow<Boolean> = _connected

    private fun request() = AuthorizationRequest.builder().setRequestedScopes(scopes).build()

    /** Returns an access token, or throws [EmailAuthRequired] after publishing the consent PendingIntent. */
    suspend fun accessToken(interactive: Boolean = true): String {
        val result = Identity.getAuthorizationClient(context).authorize(request()).await()
        if (result.hasResolution()) {
            _connected.value = false
            if (interactive) _pendingResolution.value = result.pendingIntent
            throw EmailAuthRequired(EmailAccount.GMAIL, "Gmail authorization required")
        }
        _connected.value = true
        return result.accessToken ?: throw EmailAuthRequired(EmailAccount.GMAIL, "No access token")
    }

    fun onResolutionResult(data: Intent?): Boolean {
        _pendingResolution.value = null
        val r = runCatching { Identity.getAuthorizationClient(context).getAuthorizationResultFromIntent(data) }.getOrNull()
        _connected.value = r?.accessToken != null
        return _connected.value
    }

    fun clearResolution() { _pendingResolution.value = null }
}
