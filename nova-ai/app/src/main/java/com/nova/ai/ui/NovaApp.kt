package com.nova.ai.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Fingerprint
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.nova.ai.data.prefs.NovaSettings
import com.nova.ai.security.ApprovalRequest
import com.nova.ai.security.PermissionInfo
import com.nova.ai.security.RiskLevel
import com.nova.ai.ui.components.Body
import com.nova.ai.ui.components.Muted
import com.nova.ai.ui.screens.*
import com.nova.ai.ui.theme.LocalAppLanguage
import com.nova.ai.ui.theme.NovaColors
import com.nova.ai.ui.theme.t
import com.nova.ai.ui.vm.MainViewModel
import kotlinx.coroutines.launch

/** Platform actions the activity performs for the UI (system settings, permission prompts, biometrics). */
interface PlatformActions {
    fun requestPermission(p: PermissionInfo)
    fun requestBasics()
    fun openListenerSettings()
    fun openExactAlarmSettings()
    suspend fun approveWithBiometric(req: ApprovalRequest): Boolean
}

@Composable
fun NovaApp(vm: MainViewModel, s: NovaSettings, platform: PlatformActions, startRoute: Route?, onStartRouteConsumed: () -> Unit) {
    val nav = rememberNavController()
    val drawer = rememberDrawerState(DrawerValue.Closed)
    val scope = rememberCoroutineScope()
    val he = LocalAppLanguage.current == com.nova.ai.core.AppLanguage.HEBREW
    val current by nav.currentBackStackEntryAsState()
    val go: (Route) -> Unit = { r -> nav.navigate(r.name) { launchSingleTop = true }; scope.launch { drawer.close() } }
    val back: () -> Unit = { if (!nav.popBackStack()) Unit }

    LaunchedEffect(startRoute) { startRoute?.let { if (it != Route.HOME) go(it); onStartRouteConsumed() } }

    ModalNavigationDrawer(drawerState = drawer, gesturesEnabled = current?.destination?.route == Route.HOME.name, drawerContent = {
        ModalDrawerSheet(drawerContainerColor = MaterialTheme.colorScheme.surface) {
            Column(Modifier.verticalScroll(rememberScrollState()).padding(vertical = 12.dp)) {
                Text("NOVA AI", style = MaterialTheme.typography.headlineSmall, modifier = Modifier.padding(horizontal = 24.dp, vertical = 12.dp), color = MaterialTheme.colorScheme.primary)
                Route.entries.filter { it != Route.WELCOME }.forEach { r ->
                    NavigationDrawerItem(label = { Text(if (he) r.he else r.en) }, icon = { Icon(r.icon, null) },
                        selected = current?.destination?.route == r.name, onClick = { go(r) }, modifier = Modifier.padding(horizontal = 12.dp))
                }
            }
        }
    }) {
        NavHost(nav, startDestination = Route.HOME.name) {
            composable(Route.HOME.name) { HomeScreen(vm, s, { scope.launch { drawer.open() } }, go) }
            composable(Route.WELCOME.name) { WelcomeScreen({ n, l -> vm.finishOnboarding(n, l); back() }, platform::requestBasics) }
            composable(Route.CHAT.name) { ChatScreen(vm, back) }
            composable(Route.DASHBOARD.name) { DashboardScreen(hiltViewModel(), s, back, go) }
            composable(Route.AGENTS.name) { AgentsScreen(s, hiltViewModel(), back) }
            composable(Route.LIVE.name) { LiveScreen(vm, s, back, go) }
            composable(Route.NOTIFICATIONS.name) { NotificationsScreen(hiltViewModel(), s, back, platform::openListenerSettings) }
            composable(Route.WHATSAPP.name) { WhatsAppScreen(hiltViewModel(), s, back, platform::openListenerSettings) }
            composable(Route.EMAIL.name) { EmailScreen(hiltViewModel(), back) }
            composable(Route.CONTACTS.name) { ContactsScreen(hiltViewModel(), back) }
            composable(Route.STORAGE.name) { StorageScreen(hiltViewModel(), s, back) }
            composable(Route.DUP_PHOTOS.name) { DuplicatePhotosScreen(hiltViewModel(), back) }
            composable(Route.DUP_FILES.name) { DuplicateFilesScreen(hiltViewModel(), back) }
            composable(Route.GALLERY.name) { GalleryScreen(hiltViewModel(), back) }
            composable(Route.DOCUMENTS.name) { DocumentsScreen(hiltViewModel(), s, back) }
            composable(Route.CALENDAR.name) { CalendarScreen(hiltViewModel(), back, platform::openExactAlarmSettings) }
            composable(Route.AUTOMATIONS.name) { AutomationsScreen(hiltViewModel(), back) }
            composable(Route.TASKS.name) { TasksScreen(hiltViewModel(), back) }
            composable(Route.HISTORY.name) { HistoryScreen(hiltViewModel(), back) }
            composable(Route.MEMORY.name) { MemoryScreen(hiltViewModel(), back) }
            composable(Route.SECURITY.name) { SecurityScreen(hiltViewModel(), s, back, platform::requestPermission) { vm.emergencyStop() } }
            composable(Route.AUDIO.name) { AudioScreen(hiltViewModel(), s, back) }
            composable(Route.PROVIDERS.name) { ProvidersScreen(hiltViewModel(), s, back) }
            composable(Route.SETTINGS.name) { SettingsScreen(hiltViewModel(), s, back) }
        }
    }

    val pending by vm.pendingApprovals.collectAsState()
    pending.lastOrNull()?.let { req -> ApprovalDialog(req, vm, platform) }
}

@Composable
fun riskLabel(r: RiskLevel) = when (r) {
    RiskLevel.READ_ONLY -> t("קריאה בלבד", "Read only"); RiskLevel.LOW -> t("סיכון נמוך", "Low risk"); RiskLevel.MEDIUM -> t("סיכון בינוני", "Medium risk")
    RiskLevel.HIGH -> t("סיכון גבוה", "High risk"); RiskLevel.CRITICAL -> t("קריטי — לא הפיך", "Critical — destructive")
}

/** The single approval surface for every risky action (AI-planned, automation or button tap). */
@Composable
fun ApprovalDialog(req: ApprovalRequest, vm: MainViewModel, platform: PlatformActions) {
    val scope = rememberCoroutineScope()
    var error by remember(req.id) { mutableStateOf<String?>(null) }
    val bioFail = t("האימות הביומטרי נכשל או בוטל.", "Biometric authentication failed or was cancelled.")
    AlertDialog(
        onDismissRequest = {},
        icon = { Icon(if (req.requireBiometric) Icons.Filled.Fingerprint else Icons.Filled.Warning, null, tint = if (req.risk >= RiskLevel.HIGH) NovaColors.Danger else NovaColors.Warning) },
        title = { Text(req.title) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(riskLabel(req.risk), color = if (req.risk >= RiskLevel.HIGH) NovaColors.Danger else NovaColors.Warning)
                Body(req.details)
                if (req.reason.isNotBlank()) Muted(req.reason)
                if (req.requireBiometric) Muted(t("נדרש אימות ביומטרי / נעילת מסך.", "Biometric / screen-lock authentication required."))
                error?.let { Text(it, color = NovaColors.Danger) }
            }
        },
        confirmButton = {
            Button(onClick = {
                if (req.requireBiometric) scope.launch {
                    if (platform.approveWithBiometric(req)) vm.resolveApproval(req.id, true, com.nova.ai.security.ApprovalChannel.BIOMETRIC) else error = bioFail
                } else vm.resolveApproval(req.id, true)
            }) { Text(t("אשר", "Approve")) }
        },
        dismissButton = { TextButton({ vm.resolveApproval(req.id, false) }) { Text(t("דחה", "Reject")) } },
    )
}
