package com.nova.ai.security

import android.Manifest
import android.app.AlarmManager
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.provider.Settings
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.nova.ai.notifications.NovaNotificationListener
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/** Special (non-runtime) access NOVA may need. */
enum class SpecialAccess { NOTIFICATION_LISTENER, EXACT_ALARMS, DEFAULT_ASSISTANT }

data class PermissionInfo(
    val id: String,
    val titleHe: String,
    val titleEn: String,
    val whyHe: String,
    val whyEn: String,
    val runtime: List<String> = emptyList(),
    val special: SpecialAccess? = null,
)

object PermissionCatalog {
    val MEDIA = listOf(Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VIDEO)
    val all = listOf(
        PermissionInfo("mic", "מיקרופון", "Microphone", "כדי לשמוע את הפקודות הקוליות שלך. NOVA מאזינה רק כשאתה מפעיל האזנה או NOVA LIVE, ותמיד מוצגת התראה.", "To hear your voice commands — only while you start listening or NOVA LIVE, always with a visible notification.", listOf(Manifest.permission.RECORD_AUDIO)),
        PermissionInfo("contacts", "אנשי קשר", "Contacts", "כדי למצוא אנשי קשר לפי שם בעברית ולהתקשר אליהם. אנשי הקשר לא נשלחים לשרת.", "To find contacts by name. Contacts are not uploaded.", listOf(Manifest.permission.READ_CONTACTS)),
        PermissionInfo("phone", "שיחות טלפון", "Phone calls", "כדי לחייג ישירות אחרי אישורך. בלי ההרשאה NOVA תפתח את החייגן.", "To place calls after your approval. Without it NOVA opens the dialer.", listOf(Manifest.permission.CALL_PHONE)),
        PermissionInfo("calllog", "יומן שיחות", "Call log", "כדי להציג שיחות שלא נענו בסיכום היומי.", "To show missed calls in your daily summary.", listOf(Manifest.permission.READ_CALL_LOG)),
        PermissionInfo("phonestate", "מצב שיחה", "Call state", "כדי לעצור את NOVA LIVE בזמן שיחת טלפון ולחזור אחריה.", "To pause NOVA LIVE during phone calls and resume after.", listOf(Manifest.permission.READ_PHONE_STATE)),
        PermissionInfo("calendar", "יומן", "Calendar", "כדי לקרוא פגישות, ליצור אירועים ולזהות התנגשויות.", "To read events, create meetings and detect conflicts.", listOf(Manifest.permission.READ_CALENDAR, Manifest.permission.WRITE_CALENDAR)),
        PermissionInfo("media", "תמונות וסרטונים", "Photos & videos", "כדי לנתח את הגלריה, למצוא כפילויות וצילומי מסך. מחיקה תמיד דורשת אישור בחלון המערכת.", "To analyze the gallery and find duplicates. Deletion always needs system confirmation.", MEDIA),
        PermissionInfo("notifications_post", "הצגת התראות", "Post notifications", "כדי להציג תזכורות, דוחות והתראת מיקרופון פעיל.", "To show reminders, reports and the active-microphone notice.", listOf(Manifest.permission.POST_NOTIFICATIONS)),
        PermissionInfo("bluetooth", "בלוטות'", "Bluetooth", "כדי לזהות אוזניות ולנתב את המיקרופון והשמע אליהן.", "To detect headsets and route audio to them.", listOf(Manifest.permission.BLUETOOTH_CONNECT)),
        PermissionInfo("listener", "קריאת התראות", "Notification access", "כדי לקרוא הודעות וואטסאפ, SMS ומיילים מההתראות ולענות דרך כפתור התשובה. NOVA לא ניגשת למאגרי הנתונים הפרטיים של האפליקציות.", "To read WhatsApp/SMS/email notifications and reply via their reply action. No access to apps' private databases.", special = SpecialAccess.NOTIFICATION_LISTENER),
        PermissionInfo("alarms", "תזמון מדויק", "Exact alarms", "כדי שתזכורות יופעלו בדיוק בזמן. בלי ההרשאה התזמון משוער (עד כ-15 דקות סטייה).", "For on-time reminders. Without it scheduling is approximate.", special = SpecialAccess.EXACT_ALARMS),
        PermissionInfo("assistant", "עוזר דיגיטלי ברירת מחדל", "Default digital assistant", "כדי לפתוח את NOVA בלחיצה ארוכה על כפתור הבית / הצד.", "To open NOVA from the assist gesture or side key.", special = SpecialAccess.DEFAULT_ASSISTANT),
    )
}

interface PermissionChecker {
    fun hasAll(permissions: List<String>): Boolean
    fun hasSpecial(access: SpecialAccess): Boolean
}

@Singleton
class AndroidPermissionChecker @Inject constructor(@ApplicationContext private val context: Context) : PermissionChecker {
    override fun hasAll(permissions: List<String>) =
        permissions.all { ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED }

    override fun hasSpecial(access: SpecialAccess): Boolean = when (access) {
        SpecialAccess.NOTIFICATION_LISTENER -> NotificationManagerCompat.getEnabledListenerPackages(context).contains(context.packageName)
        SpecialAccess.EXACT_ALARMS -> context.getSystemService(AlarmManager::class.java)?.canScheduleExactAlarms() == true
        SpecialAccess.DEFAULT_ASSISTANT -> {
            val flat = Settings.Secure.getString(context.contentResolver, "voice_interaction_service") ?: ""
            ComponentName.unflattenFromString(flat)?.packageName == context.packageName ||
                (Settings.Secure.getString(context.contentResolver, "assistant") ?: "").startsWith(context.packageName)
        }
    }

    fun listenerComponent() = ComponentName(context, NovaNotificationListener::class.java)
}
