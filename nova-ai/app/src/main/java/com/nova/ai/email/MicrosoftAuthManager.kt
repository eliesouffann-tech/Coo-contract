package com.nova.ai.email

import android.content.Context
import android.net.Uri
import androidx.browser.customtabs.CustomTabsIntent
import com.nova.ai.data.prefs.SettingsRepository
import com.nova.ai.security.SecureCredentialStore
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import java.security.MessageDigest
import java.security.SecureRandom
import javax.inject.Inject
import javax.inject.Singleton

object Pkce {
    fun verifier(random: SecureRandom = SecureRandom()): String {
        val b = ByteArray(48).also(random::nextBytes)
        return java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(b)
    }
    fun challenge(verifier: String): String = java.util.Base64.getUrlEncoder().withoutPadding()
        .encodeToString(MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray(Charsets.US_ASCII)))
}

/**
 * Microsoft identity platform OAuth 2.0 authorization-code flow with PKCE (public client, no secret).
 * The user registers an app in Entra ID with redirect URI com.nova.ai://oauth/microsoft and pastes the
 * client ID in NOVA's email settings. Refresh tokens are stored encrypted by [SecureCredentialStore].
 */
@Singleton
class MicrosoftAuthManager @Inject constructor(
    @ApplicationContext private val context: Context,
    private val http: OkHttpClient,
    private val json: Json,
    private val secure: SecureCredentialStore,
    private val settings: SettingsRepository,
) {
    companion object {
        const val REDIRECT = "com.nova.ai://oauth/microsoft"
        const val SCOPES = "offline_access User.Read Mail.ReadWrite Mail.Send"
    }
    private var verifier: String? = null
    private var state: String? = null

    fun isConnected() = secure.has(SecureCredentialStore.MS_REFRESH)

    suspend fun startLogin(activityContext: Context): Boolean {
        val s = settings.current()
        if (s.msClientId.isBlank()) return false
        val v = Pkce.verifier().also { verifier = it }
        val st = Pkce.verifier().take(16).also { state = it }
        val uri = Uri.parse("https://login.microsoftonline.com/${s.msTenant}/oauth2/v2.0/authorize").buildUpon()
            .appendQueryParameter("client_id", s.msClientId)
            .appendQueryParameter("response_type", "code")
            .appendQueryParameter("redirect_uri", REDIRECT)
            .appendQueryParameter("response_mode", "query")
            .appendQueryParameter("scope", SCOPES)
            .appendQueryParameter("state", st)
            .appendQueryParameter("code_challenge", Pkce.challenge(v))
            .appendQueryParameter("code_challenge_method", "S256")
            .build()
        CustomTabsIntent.Builder().build().launchUrl(activityContext, uri)
        return true
    }

    /** Called by MainActivity when the redirect URI is opened. */
    suspend fun handleRedirect(uri: Uri): Boolean {
        if (uri.getQueryParameter("state") != state) return false
        val code = uri.getQueryParameter("code") ?: return false
        val s = settings.current()
        val body = FormBody.Builder()
            .add("client_id", s.msClientId).add("grant_type", "authorization_code").add("code", code)
            .add("redirect_uri", REDIRECT).add("code_verifier", verifier ?: return false).add("scope", SCOPES).build()
        return tokenRequest(s.msTenant, body)
    }

    private suspend fun tokenRequest(tenant: String, body: FormBody): Boolean = withContext(Dispatchers.IO) {
        val req = Request.Builder().url("https://login.microsoftonline.com/$tenant/oauth2/v2.0/token").post(body).build()
        http.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return@withContext false
            val o = json.parseToJsonElement(resp.body!!.string()).jsonObject
            secure.put(SecureCredentialStore.MS_ACCESS, o["access_token"]?.jsonPrimitive?.content)
            o["refresh_token"]?.jsonPrimitive?.content?.let { secure.put(SecureCredentialStore.MS_REFRESH, it) }
            val exp = o["expires_in"]?.jsonPrimitive?.longOrNull ?: 3600
            secure.put(SecureCredentialStore.MS_EXPIRY, (System.currentTimeMillis() + (exp - 60) * 1000).toString())
            true
        }
    }

    suspend fun accessToken(): String {
        val exp = secure.get(SecureCredentialStore.MS_EXPIRY)?.toLongOrNull() ?: 0
        secure.get(SecureCredentialStore.MS_ACCESS)?.let { if (System.currentTimeMillis() < exp) return it }
        val refresh = secure.get(SecureCredentialStore.MS_REFRESH) ?: throw EmailAuthRequired(EmailAccount.OUTLOOK, "Outlook not connected")
        val s = settings.current()
        val ok = tokenRequest(s.msTenant, FormBody.Builder().add("client_id", s.msClientId).add("grant_type", "refresh_token")
            .add("refresh_token", refresh).add("scope", SCOPES).build())
        if (!ok) { disconnect(); throw EmailAuthRequired(EmailAccount.OUTLOOK, "Outlook session expired") }
        return secure.get(SecureCredentialStore.MS_ACCESS)!!
    }

    fun disconnect() {
        secure.remove(SecureCredentialStore.MS_ACCESS); secure.remove(SecureCredentialStore.MS_REFRESH); secure.remove(SecureCredentialStore.MS_EXPIRY)
    }
}
