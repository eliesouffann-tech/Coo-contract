package com.nova.ai.ai

import com.nova.ai.data.prefs.NovaSettings
import com.nova.ai.data.prefs.ProviderId
import com.nova.ai.security.SecureCredentialStore
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import javax.inject.Inject
import javax.inject.Singleton

data class ProviderPreset(val id: ProviderId, val label: String, val defaultModel: String, val baseUrl: String, val needsKey: Boolean)

@Singleton
class ProviderFactory @Inject constructor(
    private val http: OkHttpClient,
    private val json: Json,
    private val secure: SecureCredentialStore,
) {
    val presets = listOf(
        ProviderPreset(ProviderId.ANTHROPIC, "Anthropic Claude", AnthropicProvider.DEFAULT_MODEL, "https://api.anthropic.com", true),
        ProviderPreset(ProviderId.OPENAI, "OpenAI", "gpt-5-mini", "https://api.openai.com/v1", true),
        ProviderPreset(ProviderId.GEMINI, "Google Gemini", "gemini-2.5-flash", "https://generativelanguage.googleapis.com/v1beta", true),
        ProviderPreset(ProviderId.XAI, "xAI Grok", "grok-4", "https://api.x.ai/v1", true),
        ProviderPreset(ProviderId.CUSTOM, "Custom / local / proxy (OpenAI-compatible)", "", "", false),
    )

    fun preset(id: ProviderId) = presets.firstOrNull { it.id == id }

    fun hasKey(id: ProviderId) = secure.has(SecureCredentialStore.apiKeyName(id.name))
    fun saveKey(id: ProviderId, key: String?) = secure.put(SecureCredentialStore.apiKeyName(id.name), key?.trim())

    /** Returns null when no provider is configured — callers fall back to the offline engine. */
    fun create(s: NovaSettings): AIProvider? {
        val p = preset(s.provider) ?: return null
        val key = secure.get(SecureCredentialStore.apiKeyName(s.provider.name))
        if (p.needsKey && key.isNullOrBlank()) return null
        val model = s.model.ifBlank { p.defaultModel }
        return when (s.provider) {
            ProviderId.ANTHROPIC -> AnthropicProvider(http, json, key!!, model, s.aiEffort)
            ProviderId.OPENAI -> OpenAiCompatibleProvider(http, json, key, model, p.baseUrl, "openai", p.label)
            ProviderId.XAI -> OpenAiCompatibleProvider(http, json, key, model, p.baseUrl, "xai", p.label)
            ProviderId.GEMINI -> GeminiProvider(http, json, key!!, model)
            ProviderId.CUSTOM -> if (s.customBaseUrl.isBlank() || model.isBlank()) null
                else OpenAiCompatibleProvider(http, json, key, model, s.customBaseUrl, "custom", "Custom")
            ProviderId.NONE -> null
        }
    }
}
