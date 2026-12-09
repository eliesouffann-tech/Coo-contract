package com.nova.ai.data.prefs

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.nova.ai.core.AppLanguage
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

enum class OperatingMode { PERSONAL, WORK, DRIVING, FAMILY, NIGHT, CLEANING, AUTONOMOUS, PRIVACY }
enum class ApprovalMode { MANUAL, ASSISTED, PREAPPROVED_AUTOMATION }
enum class ThemeMode { DARK, LIGHT, SYSTEM }
enum class ProviderId { NONE, ANTHROPIC, OPENAI, GEMINI, XAI, CUSTOM }
enum class NotificationPriority { URGENT, IMPORTANT, NORMAL, SILENT, IGNORED }

val DEFAULT_FOLDERS = listOf("עבודה", "אישי", "רפואי", "ביטוחים", "חשבוניות", "לימודים", "חוזים", "תעודות", "הצעות מחיר", "מסמכים לא מסווגים")

data class NovaSettings(
    val onboardingDone: Boolean = false,
    val userName: String = "אליהו",
    val language: AppLanguage = AppLanguage.HEBREW,
    val theme: ThemeMode = ThemeMode.DARK,
    val mode: OperatingMode = OperatingMode.PERSONAL,
    val approvalMode: ApprovalMode = ApprovalMode.MANUAL,
    val biometricForHighRisk: Boolean = true,
    val provider: ProviderId = ProviderId.NONE,
    val model: String = "",
    val customBaseUrl: String = "",
    val aiEffort: String = "low",
    val sendDataToAi: Boolean = true,
    val liveAnnounceNotifications: Boolean = true,
    val announceMinPriority: NotificationPriority = NotificationPriority.IMPORTANT,
    val quietHoursEnabled: Boolean = false,
    val quietStartMinutes: Int = 22 * 60,
    val quietEndMinutes: Int = 7 * 60,
    val ttsRate: Float = 1.0f,
    val ttsPitch: Float = 1.0f,
    val ttsVoiceName: String = "",
    val preferBluetoothMic: Boolean = true,
    val bargeInEnabled: Boolean = false,
    val resumeAfterCall: Boolean = true,
    val keepAwakeWhileLive: Boolean = true,
    val importantApps: Set<String> = setOf("com.whatsapp"),
    val ignoredApps: Set<String> = emptySet(),
    val importantContacts: Set<String> = emptySet(),
    val familyContacts: Set<String> = emptySet(),
    val folderStructure: List<String> = DEFAULT_FOLDERS,
    val documentsTreeUri: String = "",
    val scanTreeUris: Set<String> = emptySet(),
    val msClientId: String = "",
    val msTenant: String = "common",
    val disabledAgents: Set<String> = emptySet(),
    val emergencyStopped: Boolean = false,
    val workStartMinutes: Int = 9 * 60,
    val workEndMinutes: Int = 18 * 60,
)

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "nova_settings")

@Singleton
class SettingsRepository @Inject constructor(@ApplicationContext private val context: Context) {
    private object K {
        val onboarding = booleanPreferencesKey("onboarding_done")
        val userName = stringPreferencesKey("user_name")
        val language = stringPreferencesKey("language")
        val theme = stringPreferencesKey("theme")
        val mode = stringPreferencesKey("mode")
        val approval = stringPreferencesKey("approval_mode")
        val biometric = booleanPreferencesKey("biometric_high_risk")
        val provider = stringPreferencesKey("provider")
        val model = stringPreferencesKey("model")
        val baseUrl = stringPreferencesKey("custom_base_url")
        val effort = stringPreferencesKey("ai_effort")
        val sendData = booleanPreferencesKey("send_data_ai")
        val liveAnnounce = booleanPreferencesKey("live_announce")
        val minPriority = stringPreferencesKey("announce_min_priority")
        val quietEnabled = booleanPreferencesKey("quiet_enabled")
        val quietStart = intPreferencesKey("quiet_start")
        val quietEnd = intPreferencesKey("quiet_end")
        val ttsRate = floatPreferencesKey("tts_rate")
        val ttsPitch = floatPreferencesKey("tts_pitch")
        val ttsVoice = stringPreferencesKey("tts_voice")
        val btMic = booleanPreferencesKey("prefer_bt_mic")
        val bargeIn = booleanPreferencesKey("barge_in")
        val resumeAfterCall = booleanPreferencesKey("resume_after_call")
        val keepAwake = booleanPreferencesKey("keep_awake_live")
        val importantApps = stringSetPreferencesKey("important_apps")
        val ignoredApps = stringSetPreferencesKey("ignored_apps")
        val importantContacts = stringSetPreferencesKey("important_contacts")
        val familyContacts = stringSetPreferencesKey("family_contacts")
        val folders = stringPreferencesKey("folder_structure")
        val docTree = stringPreferencesKey("documents_tree")
        val scanTrees = stringSetPreferencesKey("scan_trees")
        val msClient = stringPreferencesKey("ms_client_id")
        val msTenant = stringPreferencesKey("ms_tenant")
        val disabledAgents = stringSetPreferencesKey("disabled_agents")
        val emergency = booleanPreferencesKey("emergency_stopped")
        val workStart = intPreferencesKey("work_start")
        val workEnd = intPreferencesKey("work_end")
    }

    private inline fun <reified E : Enum<E>> Preferences.enum(key: Preferences.Key<String>, def: E): E =
        this[key]?.let { v -> enumValues<E>().firstOrNull { it.name == v } } ?: def

    val settings: Flow<NovaSettings> = context.dataStore.data.map { p ->
        val d = NovaSettings()
        NovaSettings(
            onboardingDone = p[K.onboarding] ?: false,
            userName = p[K.userName] ?: d.userName,
            language = p.enum(K.language, d.language),
            theme = p.enum(K.theme, d.theme),
            mode = p.enum(K.mode, d.mode),
            approvalMode = p.enum(K.approval, d.approvalMode),
            biometricForHighRisk = p[K.biometric] ?: d.biometricForHighRisk,
            provider = p.enum(K.provider, d.provider),
            model = p[K.model] ?: d.model,
            customBaseUrl = p[K.baseUrl] ?: d.customBaseUrl,
            aiEffort = p[K.effort] ?: d.aiEffort,
            sendDataToAi = p[K.sendData] ?: d.sendDataToAi,
            liveAnnounceNotifications = p[K.liveAnnounce] ?: d.liveAnnounceNotifications,
            announceMinPriority = p.enum(K.minPriority, d.announceMinPriority),
            quietHoursEnabled = p[K.quietEnabled] ?: d.quietHoursEnabled,
            quietStartMinutes = p[K.quietStart] ?: d.quietStartMinutes,
            quietEndMinutes = p[K.quietEnd] ?: d.quietEndMinutes,
            ttsRate = p[K.ttsRate] ?: d.ttsRate,
            ttsPitch = p[K.ttsPitch] ?: d.ttsPitch,
            ttsVoiceName = p[K.ttsVoice] ?: d.ttsVoiceName,
            preferBluetoothMic = p[K.btMic] ?: d.preferBluetoothMic,
            bargeInEnabled = p[K.bargeIn] ?: d.bargeInEnabled,
            resumeAfterCall = p[K.resumeAfterCall] ?: d.resumeAfterCall,
            keepAwakeWhileLive = p[K.keepAwake] ?: d.keepAwakeWhileLive,
            importantApps = p[K.importantApps] ?: d.importantApps,
            ignoredApps = p[K.ignoredApps] ?: d.ignoredApps,
            importantContacts = p[K.importantContacts] ?: d.importantContacts,
            familyContacts = p[K.familyContacts] ?: d.familyContacts,
            folderStructure = p[K.folders]?.split('\n')?.filter { it.isNotBlank() } ?: d.folderStructure,
            documentsTreeUri = p[K.docTree] ?: d.documentsTreeUri,
            scanTreeUris = p[K.scanTrees] ?: d.scanTreeUris,
            msClientId = p[K.msClient] ?: d.msClientId,
            msTenant = p[K.msTenant] ?: d.msTenant,
            disabledAgents = p[K.disabledAgents] ?: d.disabledAgents,
            emergencyStopped = p[K.emergency] ?: false,
            workStartMinutes = p[K.workStart] ?: d.workStartMinutes,
            workEndMinutes = p[K.workEnd] ?: d.workEndMinutes,
        )
    }

    suspend fun current(): NovaSettings = settings.first()

    private suspend fun edit(block: (androidx.datastore.preferences.core.MutablePreferences) -> Unit) {
        context.dataStore.edit { block(it) }
    }

    suspend fun setOnboardingDone(v: Boolean) = edit { it[K.onboarding] = v }
    suspend fun setUserName(v: String) = edit { it[K.userName] = v.trim().ifEmpty { "אליהו" } }
    suspend fun setLanguage(v: AppLanguage) = edit { it[K.language] = v.name }
    suspend fun setTheme(v: ThemeMode) = edit { it[K.theme] = v.name }
    suspend fun setMode(v: OperatingMode) = edit { it[K.mode] = v.name }
    suspend fun setApprovalMode(v: ApprovalMode) = edit { it[K.approval] = v.name }
    suspend fun setBiometric(v: Boolean) = edit { it[K.biometric] = v }
    suspend fun setProvider(p: ProviderId, model: String, baseUrl: String) = edit {
        it[K.provider] = p.name; it[K.model] = model; it[K.baseUrl] = baseUrl
    }
    suspend fun setEffort(v: String) = edit { it[K.effort] = v }
    suspend fun setSendDataToAi(v: Boolean) = edit { it[K.sendData] = v }
    suspend fun setLiveAnnounce(v: Boolean) = edit { it[K.liveAnnounce] = v }
    suspend fun setAnnounceMinPriority(v: NotificationPriority) = edit { it[K.minPriority] = v.name }
    suspend fun setQuietHours(enabled: Boolean, start: Int, end: Int) = edit {
        it[K.quietEnabled] = enabled; it[K.quietStart] = start; it[K.quietEnd] = end
    }
    suspend fun setTts(rate: Float, pitch: Float, voice: String) = edit { it[K.ttsRate] = rate; it[K.ttsPitch] = pitch; it[K.ttsVoice] = voice }
    suspend fun setPreferBluetoothMic(v: Boolean) = edit { it[K.btMic] = v }
    suspend fun setBargeIn(v: Boolean) = edit { it[K.bargeIn] = v }
    suspend fun setResumeAfterCall(v: Boolean) = edit { it[K.resumeAfterCall] = v }
    suspend fun setKeepAwake(v: Boolean) = edit { it[K.keepAwake] = v }
    suspend fun setImportantApps(v: Set<String>) = edit { it[K.importantApps] = v }
    suspend fun setIgnoredApps(v: Set<String>) = edit { it[K.ignoredApps] = v }
    suspend fun setImportantContacts(v: Set<String>) = edit { it[K.importantContacts] = v }
    suspend fun setFamilyContacts(v: Set<String>) = edit { it[K.familyContacts] = v }
    suspend fun setFolderStructure(v: List<String>) = edit { it[K.folders] = v.joinToString("\n") }
    suspend fun setDocumentsTree(v: String) = edit { it[K.docTree] = v }
    suspend fun addScanTree(v: String) = edit { it[K.scanTrees] = (it[K.scanTrees] ?: emptySet()) + v }
    suspend fun removeScanTree(v: String) = edit { it[K.scanTrees] = (it[K.scanTrees] ?: emptySet()) - v }
    suspend fun setMicrosoft(clientId: String, tenant: String) = edit { it[K.msClient] = clientId.trim(); it[K.msTenant] = tenant.trim().ifEmpty { "common" } }
    suspend fun setAgentEnabled(agent: String, enabled: Boolean) = edit {
        val cur = it[K.disabledAgents] ?: emptySet()
        it[K.disabledAgents] = if (enabled) cur - agent else cur + agent
    }
    suspend fun setEmergencyStopped(v: Boolean) = edit { it[K.emergency] = v }
    suspend fun setWorkHours(start: Int, end: Int) = edit { it[K.workStart] = start; it[K.workEnd] = end }
}
