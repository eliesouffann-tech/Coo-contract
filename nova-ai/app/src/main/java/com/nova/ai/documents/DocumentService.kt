package com.nova.ai.documents

import android.net.Uri
import com.nova.ai.core.tr
import com.nova.ai.data.prefs.SettingsRepository
import com.nova.ai.storage.FileEntry
import com.nova.ai.storage.FileKind
import com.nova.ai.storage.SafScanner
import com.nova.ai.storage.ScanProgress
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.Instant
import java.time.ZoneId
import javax.inject.Inject
import javax.inject.Singleton

data class DocumentSuggestion(
    val file: FileEntry,
    val classification: Classification,
    val suggestedName: String,
    val targetFolder: String,
    val textPreview: String,
)

data class OrganizeResult(val moved: Int, val renamed: Int, val failed: List<String>)

@Singleton
class DocumentService @Inject constructor(
    private val saf: SafScanner,
    private val extractor: TextExtractor,
    private val organizer: FileOrganizer,
    private val settings: SettingsRepository,
) {
    private val mutex = Mutex()
    private val _suggestions = MutableStateFlow<List<DocumentSuggestion>>(emptyList())
    val suggestions: StateFlow<List<DocumentSuggestion>> = _suggestions
    private val _progress = MutableStateFlow(ScanProgress(false))
    val progress: StateFlow<ScanProgress> = _progress

    suspend fun rootTree(): Uri? = settings.current().documentsTreeUri.ifBlank { null }?.let(Uri::parse)

    /** Scans the documents folder, extracts text (OCR for PDFs/images), classifies and proposes names. */
    suspend fun analyze(maxFiles: Int = 60, newSinceMs: Long? = null, useOcr: Boolean = true): List<DocumentSuggestion> = mutex.withLock {
        val tree = rootTree() ?: throw IllegalStateException(tr("לא נבחרה תיקיית מסמכים. בחר אותה במסך המסמכים.", "No documents folder selected. Pick one in Documents."))
        val s = settings.current()
        _progress.value = ScanProgress(true, tr("סורק מסמכים", "Scanning documents"))
        val all = saf.scan(tree).files.filter { it.kind == FileKind.DOCUMENT || (useOcr && it.kind == FileKind.IMAGE && it.relativePath.contains("scan", true)) }
        // Files already inside one of the category folders are considered organised.
        val pending = all.filter { f -> s.folderStructure.none { f.relativePath.contains("/$it/") } }
            .filter { newSinceMs == null || it.modifiedMs > newSinceMs }
            .sortedByDescending { it.modifiedMs }.take(maxFiles)
        val names = all.map { it.name }.toMutableSet()
        val out = mutableListOf<DocumentSuggestion>()
        pending.forEachIndexed { i, f ->
            _progress.value = ScanProgress(true, tr("מחלץ טקסט ומסווג", "Extracting text & classifying"), i, pending.size)
            val text = runCatching { extractor.extract(Uri.parse(f.uri), f.name, f.mime, maxPages = if (useOcr) 2 else 0) }.getOrDefault("")
            val c = DocumentClassifier.classify(f.name, text, s.folderStructure)
            val date = Instant.ofEpochMilli(f.modifiedMs).atZone(ZoneId.systemDefault()).toLocalDate()
            val name = FilenameGenerator.generate(f.name, c, date, names).also { names += it }
            val folder = if (c.category in s.folderStructure) c.category else s.folderStructure.lastOrNull() ?: DocumentClassifier.UNCLASSIFIED
            out += DocumentSuggestion(f, c, name, folder, text.take(400))
        }
        _suggestions.value = out
        _progress.value = ScanProgress(false)
        out
    }

    /** Applies approved suggestions: creates category folders, moves and renames, all logged for undo. */
    suspend fun apply(items: List<DocumentSuggestion>, rename: Boolean): OrganizeResult {
        val tree = rootTree() ?: error("No documents folder")
        val root = organizer.rootOf(tree)
        var moved = 0; var renamed = 0
        val failed = mutableListOf<String>()
        for (s in items) {
            runCatching {
                val target = organizer.ensureFolder(root, s.targetFolder)
                var doc = Uri.parse(s.file.uri)
                val parent = Uri.parse(s.file.parentUri ?: error("unknown parent"))
                if (parent != target) { doc = organizer.move(doc, parent, target); moved++ }
                if (rename && s.suggestedName != s.file.name) { organizer.rename(doc, s.suggestedName); renamed++ }
            }.onFailure { failed += "${s.file.name}: ${it.message}" }
        }
        _suggestions.value = _suggestions.value - items.toSet()
        return OrganizeResult(moved, renamed, failed)
    }
}
