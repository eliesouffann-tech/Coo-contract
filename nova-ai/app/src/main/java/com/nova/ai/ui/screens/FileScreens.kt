package com.nova.ai.ui.screens

import android.graphics.Bitmap
import android.net.Uri
import android.util.Size
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.nova.ai.core.formatBytes
import com.nova.ai.data.prefs.NovaSettings
import com.nova.ai.storage.FileKind
import com.nova.ai.ui.components.*
import com.nova.ai.ui.theme.NovaColors
import com.nova.ai.ui.theme.t
import com.nova.ai.ui.vm.DocumentsViewModel
import com.nova.ai.ui.vm.GalleryViewModel
import com.nova.ai.ui.vm.StorageViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Loads a real MediaStore/SAF thumbnail off the main thread. */
@Composable
fun Thumb(uri: String, size: Int = 84, highlight: Boolean = false) {
    val ctx = LocalContext.current
    var bmp by remember(uri) { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(uri) { bmp = withContext(Dispatchers.IO) { runCatching { ctx.contentResolver.loadThumbnail(Uri.parse(uri), Size(256, 256), null) }.getOrNull() } }
    val m = Modifier.size(size.dp).clip(RoundedCornerShape(12.dp)).background(NovaColors.MidnightHigh)
        .let { if (highlight) it.border(2.dp, NovaColors.Success, RoundedCornerShape(12.dp)) else it }
    Box(m, contentAlignment = Alignment.Center) {
        bmp?.let { Image(it.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) } ?: Icon(Icons.Filled.Image, null, tint = NovaColors.TextMid)
    }
}

@Composable
fun kindLabel(k: FileKind) = when (k) {
    FileKind.IMAGE -> t("תמונות", "Images"); FileKind.VIDEO -> t("סרטונים", "Videos"); FileKind.AUDIO -> t("שמע", "Audio")
    FileKind.DOCUMENT -> t("מסמכים", "Documents"); FileKind.ARCHIVE -> t("ארכיונים", "Archives"); FileKind.APK -> t("קבצי התקנה", "APKs"); FileKind.OTHER -> t("אחר", "Other")
}

@Composable
private fun CleanupRow(title: String, count: Int, bytes: Long, selection: String, onDelete: (String) -> Unit) {
    GlassCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) { Body(title); Muted("$count · ${formatBytes(bytes)}") }
            if (count > 0) TextButton({ onDelete(selection) }) { Text(t("העבר לאשפה…", "Move to trash…"), color = NovaColors.Danger) }
        }
    }
}

@Composable
fun StorageScreen(vm: StorageViewModel, s: NovaSettings, back: () -> Unit) {
    val report by vm.report.collectAsState()
    val progress by vm.progress.collectAsState()
    val msg by vm.message.collectAsState()
    val ctx = LocalContext.current
    val pickTree = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        uri?.let { ctx.contentResolver.takePersistableUriPermission(it, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION); vm.addTree(it) }
    }
    val (total, free) = remember(report) { vm.repo.volumeStats() }
    NovaScreen(t("ניתוח אחסון", "Storage analysis"), back) {
        item {
            GlassCard {
                Body(t("נפח המכשיר", "Device storage"))
                if (total > 0) LinearProgressIndicator(progress = { (total - free).toFloat() / total }, Modifier.fillMaxWidth())
                Muted(t("בשימוש ${formatBytes(total - free)} · פנוי ${formatBytes(free)}", "Used ${formatBytes(total - free)} · Free ${formatBytes(free)}"))
            }
        }
        item { GradientButton(if (report == null) t("סרוק עכשיו", "Scan now") else t("סרוק מחדש", "Rescan"), { vm.scan() }, Modifier.fillMaxWidth(), enabled = !progress.running, icon = Icons.Filled.Search) }
        item { ProgressBlock(progress) }
        msg?.let { item { GlassCard { Body(it) } } }
        report?.let { r ->
            item { StatTile(t("חיסכון אפשרי", "Potential savings"), formatBytes(r.potentialSavingsBytes), icon = Icons.Filled.Savings, color = NovaColors.Success) }
            item {
                GlassCard {
                    Body(t("לפי סוג (${r.scannedFiles} קבצים נסרקו)", "By type (${r.scannedFiles} files scanned)"))
                    r.bytesByKind.entries.sortedByDescending { it.value }.forEach { (k, b) -> Muted("${kindLabel(k)}: ${r.countByKind[k] ?: 0} · ${formatBytes(b)}") }
                }
            }
            item { SectionTitle(t("ניקוי מומלץ (תמיד באישור)", "Suggested cleanup (always with approval)")) }
            item { CleanupRow(t("קבצים כפולים", "Duplicate files"), r.duplicateGroups.sumOf { it.redundant.size }, r.duplicateGroups.sumOf { it.redundantBytes }, "duplicate_files", vm::delete) }
            item { CleanupRow(t("הורדות ישנות (90+ ימים)", "Old downloads (90+ days)"), r.oldDownloads.size, r.oldDownloads.sumOf { it.size }, "old_downloads", vm::delete) }
            item { CleanupRow(t("צילומי מסך", "Screenshots"), r.screenshots.size, r.screenshots.sumOf { it.size }, "screenshots", vm::delete) }
            item { CleanupRow(t("קבצי התקנה (APK)", "Installer files (APK)"), r.apkFiles.size, r.apkFiles.sumOf { it.size }, "apk_files", vm::delete) }
            item {
                GlassCard {
                    Body(t("קבצים גדולים", "Large files"))
                    if (r.largeFiles.isEmpty()) Muted(t("אין.", "None."))
                    r.largeFiles.take(10).forEach { Muted("${it.name} · ${formatBytes(it.size)}", 1) }
                    Muted(t("סרטונים גדולים: ${r.largeVideos.size}", "Large videos: ${r.largeVideos.size}"))
                    if (r.emptyFolders.isNotEmpty()) Muted(t("תיקיות ריקות: ${r.emptyFolders.size}", "Empty folders: ${r.emptyFolders.size}"))
                }
            }
            if (r.accessNotes.isNotEmpty()) item { r.accessNotes.forEach { LimitationNote(it) } }
        }
        item {
            GlassCard {
                Body(t("תיקיות נוספות לסריקה (SAF)", "Extra folders to scan (SAF)"))
                Muted(t("מסמכים ו-PDF מחוץ לגלריה נסרקים רק בתיקיות שבחרת.", "Documents outside the gallery are scanned only in folders you pick."))
                s.scanTreeUris.forEach { u -> Row(verticalAlignment = Alignment.CenterVertically) { Muted(Uri.parse(u).lastPathSegment ?: u, 1); Spacer(Modifier.weight(1f)); IconButton({ vm.removeTree(u) }) { Icon(Icons.Filled.Close, t("הסר", "Remove")) } } }
                SecondaryButton(t("הוסף תיקייה", "Add folder"), { pickTree.launch(null) })
            }
        }
        item { LimitationNote(t("Android לא מאפשר לאפליקציה לנקות מטמון של אפליקציות אחרות או לגשת לאחסון הפרטי שלהן. מחיקה מתבצעת לאשפת המערכת (שחזור אפשרי 30 יום) ודורשת אישור בחלון המערכת.",
            "Android does not allow clearing other apps' caches or accessing their private storage. Deletion goes to the system trash (restorable for 30 days) and needs system confirmation.")) }
    }
}

@Composable
fun DuplicateFilesScreen(vm: StorageViewModel, back: () -> Unit) {
    val report by vm.report.collectAsState()
    val progress by vm.progress.collectAsState()
    val msg by vm.message.collectAsState()
    val groups = report?.duplicateGroups.orEmpty().filter { it.keep.kind != FileKind.IMAGE }
    NovaScreen(t("קבצים כפולים", "Duplicate files"), back) {
        item { Muted(t("זיהוי לפי גודל ואז SHA-256 מלא — כפילות מדויקת בלבד. הקובץ הישן/המקורי נשמר.", "Matched by size, then full SHA-256 — exact duplicates only. The original is kept.")) }
        item { GradientButton(t("סרוק", "Scan"), { vm.scan() }, Modifier.fillMaxWidth(), enabled = !progress.running) }
        item { ProgressBlock(progress) }
        msg?.let { item { GlassCard { Body(it) } } }
        if (report != null && groups.isEmpty()) item { EmptyState(t("לא נמצאו קבצים כפולים.", "No duplicate files found.")) }
        if (groups.isNotEmpty()) item {
            GradientButton(t("העבר את כל העותקים המיותרים לאשפה (${formatBytes(groups.sumOf { it.redundantBytes })})", "Trash all redundant copies (${formatBytes(groups.sumOf { it.redundantBytes })})"),
                { vm.deleteUris(groups.flatMap { g -> g.redundant.map { it.uri } }) }, Modifier.fillMaxWidth())
        }
        items(groups, key = { it.hash }) { g ->
            GlassCard {
                Body("${g.keep.name} ×${g.files.size}", maxLines = 1)
                g.files.forEach { f -> Muted((if (f === g.keep) "✓ " + t("נשמר: ", "Keep: ") else "✗ ") + "${f.relativePath}${f.name} · ${formatBytes(f.size)}", 1) }
                TextButton({ vm.deleteUris(g.redundant.map { it.uri }) }) { Text(t("מחק עותקים…", "Trash copies…"), color = NovaColors.Danger) }
            }
        }
    }
}

@Composable
fun DuplicatePhotosScreen(vm: GalleryViewModel, back: () -> Unit) {
    val report by vm.report.collectAsState()
    val progress by vm.progress.collectAsState()
    val msg by vm.message.collectAsState()
    NovaScreen(t("תמונות כפולות ודומות", "Duplicate & similar photos"), back) {
        item { GradientButton(t("נתח גלריה", "Analyze gallery"), { vm.analyze() }, Modifier.fillMaxWidth(), enabled = !progress.running, icon = Icons.Filled.Search) }
        item { ProgressBlock(progress) }
        msg?.let { item { GlassCard { Body(it) } } }
        report?.let { r ->
            item { Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                StatTile(t("כפילויות מדויקות", "Exact duplicates"), r.exactDuplicates.sumOf { it.redundant.size }.toString(), Modifier.weight(1f))
                StatTile(t("קבוצות דומות", "Similar groups"), r.similarGroups.size.toString(), Modifier.weight(1f))
            } }
            item { SectionTitle(t("כפילויות מדויקות (SHA-256)", "Exact duplicates (SHA-256)")) }
            if (r.exactDuplicates.isEmpty()) item { Muted(t("אין.", "None.")) }
            items(r.exactDuplicates.take(40), key = { "e" + it.hash }) { g ->
                GlassCard {
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) { g.files.forEach { Thumb(it.uri, highlight = it === g.keep) } }
                    Muted(t("ירוק = נשמר. ${g.redundant.size} עותקים · ${formatBytes(g.redundantBytes)}", "Green = kept. ${g.redundant.size} copies · ${formatBytes(g.redundantBytes)}"))
                    TextButton({ vm.deleteUris(g.redundant.map { it.uri }) }) { Text(t("העבר עותקים לאשפה…", "Trash copies…"), color = NovaColors.Danger) }
                }
            }
            item { SectionTitle(t("תמונות דומות (hash תפיסתי)", "Similar photos (perceptual hash)")) }
            if (r.similarGroups.isEmpty()) item { Muted(t("אין.", "None.")) }
            items(r.similarGroups.take(40), key = { "s" + it.recommendedKeep.uri }) { g ->
                GlassCard {
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) { g.photos.forEach { Thumb(it.uri, highlight = it.uri == g.recommendedKeep.uri) } }
                    Muted(t("המלצה: לשמור את החדה והגדולה ביותר (ירוק). דומות אינן זהות — בדוק לפני מחיקה.", "Recommended keep: sharpest/largest (green). Similar ≠ identical — review first."))
                    TextButton({ vm.deleteUris(g.removable.map { it.uri }) }) { Text(t("העבר את השאר לאשפה…", "Trash the others…"), color = NovaColors.Danger) }
                }
            }
        }
    }
}

@Composable
fun GalleryScreen(vm: GalleryViewModel, back: () -> Unit) {
    val report by vm.report.collectAsState()
    val progress by vm.progress.collectAsState()
    val msg by vm.message.collectAsState()
    NovaScreen(t("ארגון גלריה", "Gallery organization"), back) {
        item { GradientButton(t("נתח גלריה", "Analyze gallery"), { vm.analyze() }, Modifier.fillMaxWidth(), enabled = !progress.running) }
        item { ProgressBlock(progress) }
        msg?.let { item { GlassCard { Body(it) } } }
        report?.let { r ->
            item { Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                StatTile(t("תמונות", "Photos"), r.photos.toString(), Modifier.weight(1f)); StatTile(t("סרטונים", "Videos"), r.videos.toString(), Modifier.weight(1f))
            } }
            item { StatTile(t("חיסכון אפשרי", "Potential savings"), formatBytes(r.potentialSavings), color = NovaColors.Success) }
            item {
                GlassCard {
                    Body(t("צילומי מסך: ${r.screenshots.size} · ${formatBytes(r.screenshots.sumOf { it.size })}", "Screenshots: ${r.screenshots.size} · ${formatBytes(r.screenshots.sumOf { it.size })}"))
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) { r.screenshots.take(12).forEach { Thumb(it.uri, 64) } }
                    if (r.screenshots.isNotEmpty()) TextButton({ vm.delete("screenshots") }) { Text(t("העבר צילומי מסך לאשפה…", "Trash screenshots…"), color = NovaColors.Danger) }
                }
            }
            item {
                GlassCard {
                    Body(t("תמונות מטושטשות: ${r.blurry.size}", "Blurry photos: ${r.blurry.size}"))
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) { r.blurry.take(12).forEach { Thumb(it.uri, 64) } }
                    Muted(t("זיהוי טשטוש לפי שונות Laplacian — הערכה, לא ודאות.", "Blur detection via Laplacian variance — an estimate."))
                    if (r.blurry.isNotEmpty()) TextButton({ vm.delete("blurry_photos") }) { Text(t("העבר מטושטשות לאשפה…", "Trash blurry…"), color = NovaColors.Danger) }
                }
            }
            item {
                GlassCard {
                    Body(t("סרטונים גדולים: ${r.largeVideos.size}", "Large videos: ${r.largeVideos.size}"))
                    r.largeVideos.take(8).forEach { Muted("${it.name} · ${formatBytes(it.size)}", 1) }
                }
            }
        }
        item { LimitationNote(t("תמונות אישיות לעולם לא נמחקות אוטומטית: כל מחיקה דורשת אישור ב-NOVA ובחלון המערכת של Android, ועוברת לאשפה.", "Personal photos are never deleted automatically: every deletion needs NOVA approval plus the Android system dialog, and goes to trash.")) }
    }
}

@Composable
fun DocumentsScreen(vm: DocumentsViewModel, s: NovaSettings, back: () -> Unit) {
    val ctx = LocalContext.current
    val sugg by vm.suggestions.collectAsState()
    val progress by vm.progress.collectAsState()
    val ops by vm.operations.collectAsState()
    val msg by vm.message.collectAsState()
    var rename by remember { mutableStateOf(true) }
    var editFolders by remember { mutableStateOf(false) }
    var foldersText by remember(s.folderStructure) { mutableStateOf(s.folderStructure.joinToString("\n")) }
    val pickTree = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        uri?.let { ctx.contentResolver.takePersistableUriPermission(it, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION); vm.setTree(it) }
    }
    NovaScreen(t("ניהול מסמכים", "Documents"), back) {
        item {
            GlassCard {
                Body(t("תיקיית המסמכים", "Documents folder"))
                Muted(if (s.documentsTreeUri.isBlank()) t("לא נבחרה. בחר תיקייה (למשל Documents/מסמכים) — NOVA תיצור בה את מבנה התיקיות.", "Not selected. Pick a folder — NOVA creates the structure inside it.") else (Uri.parse(s.documentsTreeUri).lastPathSegment ?: ""))
                SecondaryButton(t("בחר תיקייה", "Choose folder"), { pickTree.launch(null) })
            }
        }
        item {
            GlassCard {
                Row(verticalAlignment = Alignment.CenterVertically) { Body(t("מבנה תיקיות", "Folder structure")); Spacer(Modifier.weight(1f)); TextButton({ editFolders = !editFolders }) { Text(if (editFolders) t("סגור", "Close") else t("ערוך", "Edit")) } }
                if (editFolders) {
                    OutlinedTextField(foldersText, { foldersText = it }, Modifier.fillMaxWidth().heightIn(min = 160.dp), label = { Text(t("תיקייה בכל שורה", "One folder per line")) })
                    SecondaryButton(t("שמור", "Save"), { vm.setFolders(foldersText.lines()); editFolders = false })
                } else Muted(s.folderStructure.joinToString(" · "))
            }
        }
        item { GradientButton(t("נתח מסמכים (OCR עברית+אנגלית)", "Analyze documents (Hebrew+English OCR)"), { vm.analyze() }, Modifier.fillMaxWidth(), enabled = !progress.running, icon = Icons.Filled.DocumentScanner) }
        item { ProgressBlock(progress) }
        msg?.let { item { GlassCard { Body(it) } } }
        if (sugg.isNotEmpty()) {
            item { ToggleRow(t("שנה שם לשמות המוצעים", "Rename to suggested names"), checked = rename) { rename = it } }
            item { GradientButton(t("ארגן ${sugg.size} מסמכים (דורש אישור)", "Organize ${sugg.size} documents (approval)"), { vm.organize(rename) }, Modifier.fillMaxWidth()) }
        }
        items(sugg, key = { it.file.uri }) { d ->
            GlassCard {
                Row(verticalAlignment = Alignment.CenterVertically) { Pill(d.classification.category, NovaColors.Purple); Spacer(Modifier.width(8.dp)); Muted("${(d.classification.confidence * 100).toInt()}%") }
                Body(d.file.name, maxLines = 1)
                Muted("→ ${d.targetFolder}/${if (rename) d.suggestedName else d.file.name}", 2)
                if (d.textPreview.isNotBlank()) Muted(d.textPreview, 2)
                TextButton({ vm.organize(rename, listOf(d.file.uri)) }) { Text(t("ארגן רק את זה", "Organize only this")) }
            }
        }
        item { SectionTitle(t("פעולות אחרונות (Undo)", "Recent operations (Undo)")) }
        if (ops.isEmpty()) item { Muted(t("אין פעולות.", "No operations.")) }
        items(ops.take(30), key = { "op" + it.id }) { o ->
            GlassCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) { Body("${o.type} · ${o.newName ?: o.oldName ?: ""}", maxLines = 1); Muted(time(o.timestamp) + if (o.undone) t(" · בוטל", " · undone") else "") }
                    if (o.undoable && !o.undone) TextButton({ vm.undo(o.id) }) { Text(t("בטל", "Undo")) }
                }
            }
        }
        item { LimitationNote(t("NOVA ניגשת רק לתיקיות שבחרת דרך מערכת הקבצים של Android (SAF). סיווג מבוסס מילות מפתח בעברית ובאנגלית; OCR באמצעות Tesseract (heb+eng) על המכשיר.", "NOVA accesses only folders you picked via Android SAF. Classification uses Hebrew/English keywords; OCR runs on-device with Tesseract (heb+eng).")) }
    }
}
