package com.nova.ai.storage

import android.app.usage.StorageStatsManager
import android.content.Context
import android.net.Uri
import android.os.storage.StorageManager
import com.nova.ai.core.tr
import com.nova.ai.data.prefs.SettingsRepository
import com.nova.ai.security.PermissionCatalog
import com.nova.ai.security.PermissionChecker
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

data class ScanProgress(val running: Boolean, val phase: String = "", val done: Int = 0, val total: Int = 0)

@Singleton
class StorageRepository @Inject constructor(
    @ApplicationContext private val context: Context,
    private val media: MediaStoreScanner,
    private val saf: SafScanner,
    private val settings: SettingsRepository,
    private val permissions: PermissionChecker,
) {
    private val mutex = Mutex()
    private val _report = MutableStateFlow<StorageReport?>(null)
    val report: StateFlow<StorageReport?> = _report
    private val _progress = MutableStateFlow(ScanProgress(false))
    val progress: StateFlow<ScanProgress> = _progress
    @Volatile var lastFiles: List<FileEntry> = emptyList(); private set

    fun open(f: FileEntry) = context.contentResolver.openInputStream(Uri.parse(f.uri))

    fun volumeStats(): Pair<Long, Long> = runCatching {
        val ssm = context.getSystemService(StorageStatsManager::class.java)
        ssm.getTotalBytes(StorageManager.UUID_DEFAULT) to ssm.getFreeBytes(StorageManager.UUID_DEFAULT)
    }.getOrDefault(0L to 0L)

    /** Full scan: authorised media + every SAF folder the user granted. Values are real device data. */
    suspend fun scan(findDuplicates: Boolean = true): StorageReport = mutex.withLock {
        withContext(Dispatchers.IO) {
            val notes = mutableListOf<String>()
            val files = mutableListOf<FileEntry>()
            val empty = mutableListOf<String>()
            _progress.value = ScanProgress(true, tr("סורק מדיה", "Scanning media"))
            if (permissions.hasAll(PermissionCatalog.MEDIA)) files += media.scan()
            else notes += tr("אין הרשאה לתמונות ולסרטונים — הגלריה לא נסרקה.", "No photo/video permission — gallery not scanned.")
            val trees = settings.current().let { it.scanTreeUris + listOfNotNull(it.documentsTreeUri.ifBlank { null }) }
            if (trees.isEmpty()) notes += tr("לא נבחרו תיקיות מסמכים/הורדות. באנדרואיד 13 ומעלה יש לבחור תיקייה כדי לסרוק קבצים שאינם מדיה.",
                "No document/download folders granted. On Android 13+ you must pick folders to scan non-media files.")
            for (t in trees) {
                _progress.value = ScanProgress(true, tr("סורק תיקייה", "Scanning folder"))
                runCatching { saf.scan(Uri.parse(t)) }.onSuccess { r -> files += r.files; empty += r.emptyFolders }
                    .onFailure { notes += tr("אין גישה לתיקייה: ", "Folder not accessible: ") + t }
            }
            val unique = files.distinctBy { it.uri }
            val dups = if (findDuplicates) DuplicateFinder(::open).find(unique) { d, t ->
                _progress.value = ScanProgress(true, tr("מחפש כפילויות", "Finding duplicates"), d, t)
            } else emptyList()
            val (total, free) = volumeStats()
            notes += tr("מטמון ונתונים פרטיים של אפליקציות אחרות מוגנים על ידי אנדרואיד ואינם נכללים.",
                "Other apps' caches and private data are protected by Android and not included.")
            val report = CleanupAnalyzer.analyze(unique, dups, total, free, empty, notes)
            lastFiles = unique
            _report.value = report
            _progress.value = ScanProgress(false)
            report
        }
    }
}
