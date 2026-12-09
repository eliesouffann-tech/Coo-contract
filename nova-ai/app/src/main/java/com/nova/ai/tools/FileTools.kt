package com.nova.ai.tools

import android.net.Uri
import com.nova.ai.core.formatBytes
import com.nova.ai.core.tr
import com.nova.ai.documents.DocumentService
import com.nova.ai.documents.FileOrganizer
import com.nova.ai.gallery.GalleryRepository
import com.nova.ai.security.RiskLevel
import com.nova.ai.storage.DeletionCoordinator
import com.nova.ai.storage.FileKind
import com.nova.ai.storage.StorageRepository
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

class ScanStorageTool(private val storage: StorageRepository) : NovaTool() {
    override val name = "scan_storage"
    override val description = "Analyze accessible storage: totals, usage by type, duplicates, large files, old downloads, screenshots, APKs, empty folders and potential savings. All numbers are measured on the device."
    override val agent = AgentId.CLEAN
    override val risk = RiskLevel.READ_ONLY
    override val schema = schema { boolean("find_duplicates", "Also hash files to find exact duplicates (slower). Default true") }
    override suspend fun execute(args: JsonObject, ctx: ToolContext): ToolResult {
        val r = storage.scan(args.bool("find_duplicates") ?: true)
        val used = r.totalBytes - r.freeBytes
        val msg = tr(
            "נסרקו ${r.scannedFiles} קבצים. בשימוש ${formatBytes(used)} מתוך ${formatBytes(r.totalBytes)}. " +
                "נמצאו ${r.duplicateGroups.sumOf { it.redundant.size }} עותקים כפולים, ${r.oldDownloads.size} הורדות ישנות, ${r.screenshots.size} צילומי מסך, " +
                "${r.largeFiles.size} קבצים גדולים. חיסכון אפשרי: ${formatBytes(r.potentialSavingsBytes)}.",
            "Scanned ${r.scannedFiles} files. Used ${formatBytes(used)} of ${formatBytes(r.totalBytes)}. " +
                "${r.duplicateGroups.sumOf { it.redundant.size }} duplicate copies, ${r.oldDownloads.size} old downloads, ${r.screenshots.size} screenshots, " +
                "${r.largeFiles.size} large files. Potential savings: ${formatBytes(r.potentialSavingsBytes)}.",
        )
        return ToolResult.success(msg, buildJsonObject {
            put("scanned_files", r.scannedFiles); put("total_bytes", r.totalBytes); put("free_bytes", r.freeBytes)
            put("duplicate_photos", r.duplicateImages.sumOf { it.redundant.size }); put("duplicate_videos", r.duplicateVideos.sumOf { it.redundant.size })
            put("duplicate_documents", r.duplicateDocuments.sumOf { it.redundant.size }); put("old_downloads", r.oldDownloads.size)
            put("screenshots", r.screenshots.size); put("apk_files", r.apkFiles.size); put("empty_folders", r.emptyFolders.size)
            put("large_files", r.largeFiles.size); put("potential_savings_bytes", r.potentialSavingsBytes)
            put("notes", buildJsonArray { r.accessNotes.forEach { add(kotlinx.serialization.json.JsonPrimitive(it)) } })
        })
    }
}

class FindDuplicateFilesTool(private val storage: StorageRepository) : NovaTool() {
    override val name = "find_duplicate_files"
    override val description = "Find exact duplicate files (SHA-256) among accessible documents, downloads and media."
    override val agent = AgentId.FILES
    override val risk = RiskLevel.READ_ONLY
    override val schema = schema { string("kind", "Optional filter", enum = listOf("document", "image", "video", "any")) }
    override suspend fun execute(args: JsonObject, ctx: ToolContext): ToolResult {
        val r = storage.scan(true)
        val kind = when (args.string("kind")) { "document" -> FileKind.DOCUMENT; "image" -> FileKind.IMAGE; "video" -> FileKind.VIDEO; else -> null }
        val groups = r.duplicateGroups.filter { kind == null || it.keep.kind == kind }
        val bytes = groups.sumOf { it.redundantBytes }
        return ToolResult.success(
            tr("נמצאו ${groups.size} קבוצות כפולות (${groups.sumOf { it.redundant.size }} עותקים מיותרים, ${formatBytes(bytes)}).",
                "${groups.size} duplicate groups (${groups.sumOf { it.redundant.size }} redundant copies, ${formatBytes(bytes)})."),
            buildJsonArray {
                groups.take(30).forEach { g -> add(buildJsonObject {
                    put("keep", g.keep.name); put("keep_uri", g.keep.uri)
                    put("redundant_uris", buildJsonArray { g.redundant.forEach { add(kotlinx.serialization.json.JsonPrimitive(it.uri)) } })
                    put("bytes", g.redundantBytes)
                }) }
            })
    }
}

class ClassifyDocumentsTool(private val docs: DocumentService) : NovaTool() {
    override val name = "classify_documents"
    override val description = "Scan the user's documents folder, extract text (Hebrew+English OCR for PDFs/scans), classify by subject and date, and propose folder + meaningful filename. Does NOT move anything."
    override val agent = AgentId.FILES
    override val risk = RiskLevel.READ_ONLY
    override val schema = schema {
        integer("max_files", "Max documents to analyze (default 40)")
        boolean("new_only", "Only documents from the last 7 days")
        boolean("apply", "Ignored — use organize_documents to apply")
    }
    override suspend fun execute(args: JsonObject, ctx: ToolContext): ToolResult {
        val since = if (args.bool("new_only") == true) System.currentTimeMillis() - 7L * 86_400_000 else null
        val s = docs.analyze(args.int("max_files") ?: 40, since)
        if (s.isEmpty()) return ToolResult.success(tr("אין מסמכים חדשים שדורשים סידור.", "No unorganized documents found."))
        val byCat = s.groupBy { it.targetFolder }.mapValues { it.value.size }
        return ToolResult.success(
            tr("סיווגתי ${s.size} מסמכים: ", "Classified ${s.size} documents: ") + byCat.entries.joinToString(", ") { "${it.key} ${it.value}" } +
                tr(". אפשר לסדר אותם לתיקיות אחרי אישור.", ". I can organize them into folders after your approval."),
            buildJsonArray { s.forEach { d -> add(buildJsonObject {
                put("file", d.file.name); put("uri", d.file.uri); put("category", d.classification.category)
                put("confidence", d.classification.confidence); put("suggested_name", d.suggestedName)
            }) } },
            untrusted = true,
        )
    }
}

class OrganizeDocumentsTool(private val docs: DocumentService) : NovaTool() {
    override val name = "organize_documents"
    override val description = "Apply the latest classify_documents proposal: create category folders, move files and optionally rename them. Requires approval; every change can be undone from the history."
    override val agent = AgentId.FILES
    override val risk = RiskLevel.HIGH
    override val schema = schema { boolean("rename", "Also rename to the suggested names (default true)"); stringArray("only_uris", "Limit to these document URIs") }
    private fun items(args: JsonObject) = docs.suggestions.value.let { all -> args.stringList("only_uris").takeIf { it.isNotEmpty() }?.let { u -> all.filter { it.file.uri in u } } ?: all }
    override suspend fun precheck(args: JsonObject, ctx: ToolContext) =
        if (items(args).isEmpty()) ToolResult(ToolStatus.NEEDS_USER_ACTION, tr("אין הצעת סידור פעילה. הרץ קודם סיווג מסמכים.", "No pending proposal. Run classify_documents first.")) else null
    override suspend fun describeForApproval(args: JsonObject): String {
        val it = items(args)
        return tr("להעביר ${it.size} מסמכים לתיקיות:\n", "Move ${it.size} documents:\n") +
            it.take(12).joinToString("\n") { s -> "• ${s.file.name} → ${s.targetFolder}/" + if (args.bool("rename") != false) s.suggestedName else s.file.name } +
            if (it.size > 12) "\n…" else ""
    }
    override suspend fun execute(args: JsonObject, ctx: ToolContext): ToolResult {
        val r = docs.apply(items(args), args.bool("rename") ?: true)
        val status = if (r.failed.isEmpty()) ToolStatus.SUCCESS else ToolStatus.PARTIAL
        return ToolResult(status, tr("הועברו ${r.moved} ושונה שם ל-${r.renamed} מסמכים.", "Moved ${r.moved}, renamed ${r.renamed}.") +
            if (r.failed.isNotEmpty()) tr(" נכשלו ${r.failed.size}.", " ${r.failed.size} failed.") else "", verified = true)
    }
}

class CreateFolderTool(private val organizer: FileOrganizer, private val docs: DocumentService) : NovaTool() {
    override val name = "create_folder"
    override val description = "Create a folder inside the user's granted documents folder (or inside parent_uri)."
    override val agent = AgentId.FILES
    override val risk = RiskLevel.MEDIUM
    override val schema = schema { string("name", "Folder name", req = true); string("parent_uri", "Parent folder document URI (default: documents root)") }
    override fun validate(args: JsonObject) = args.string("name")?.let { if (it.contains('/') || it.length > 80) "invalid folder name" else null }
    override suspend fun execute(args: JsonObject, ctx: ToolContext): ToolResult {
        val parent = args.string("parent_uri")?.let(Uri::parse) ?: docs.rootTree()?.let(organizer::rootOf)
            ?: return ToolResult(ToolStatus.NEEDS_USER_ACTION, tr("בחר תיקיית מסמכים במסך המסמכים.", "Pick a documents folder first."))
        val u = organizer.ensureFolder(parent, args.string("name")!!)
        return ToolResult.success(tr("התיקייה \"${args.string("name")}\" מוכנה.", "Folder \"${args.string("name")}\" is ready."), buildJsonObject { put("uri", u.toString()) })
    }
}

class RenameFileTool(private val organizer: FileOrganizer) : NovaTool() {
    override val name = "rename_file"
    override val description = "Rename a document (by its URI from a scan) inside a granted folder. Undoable."
    override val agent = AgentId.FILES
    override val risk = RiskLevel.MEDIUM
    override val schema = schema { string("uri", "Document URI", req = true); string("new_name", "New file name including extension", req = true) }
    override fun validate(args: JsonObject) = if (args.string("new_name")!!.contains('/')) "invalid name" else if (!args.string("uri")!!.startsWith("content://")) "invalid uri" else null
    override suspend fun execute(args: JsonObject, ctx: ToolContext): ToolResult {
        organizer.rename(Uri.parse(args.string("uri")), args.string("new_name")!!)
        return ToolResult.success(tr("שם הקובץ שונה ל-${args.string("new_name")}.", "Renamed to ${args.string("new_name")}."))
    }
}

class MoveFileTool(private val organizer: FileOrganizer) : NovaTool() {
    override val name = "move_file"
    override val description = "Move a document between folders inside a granted tree. Requires source_parent_uri and target_folder_uri. Undoable."
    override val agent = AgentId.FILES
    override val risk = RiskLevel.MEDIUM
    override val schema = schema { string("uri", "Document URI", req = true); string("source_parent_uri", "Current parent folder URI", req = true); string("target_folder_uri", "Destination folder URI", req = true) }
    override suspend fun execute(args: JsonObject, ctx: ToolContext): ToolResult {
        organizer.move(Uri.parse(args.string("uri")), Uri.parse(args.string("source_parent_uri")), Uri.parse(args.string("target_folder_uri")))
        return ToolResult.success(tr("הקובץ הועבר.", "File moved."))
    }
}

class RequestFileDeletionTool(
    private val deletion: DeletionCoordinator, private val storage: StorageRepository, private val gallery: GalleryRepository,
) : NovaTool() {
    override val name = "request_file_deletion"
    override val description = "Request moving files/photos to the system trash. Never deletes silently: NOVA asks for approval and Android shows its own confirmation. Use 'selection' for results of the last scan or 'uris' for explicit items."
    override val agent = AgentId.CLEAN
    override val risk = RiskLevel.CRITICAL
    override val schema = schema {
        stringArray("uris", "Explicit content URIs")
        string("selection", "Use items from the latest scan", enum = listOf("duplicate_photos", "duplicate_files", "similar_photos", "old_downloads", "screenshots", "blurry_photos", "apk_files"))
    }
    override fun validate(args: JsonObject) = if (args.stringList("uris").isEmpty() && args.string("selection") == null) "uris or selection required" else null

    fun resolve(args: JsonObject): List<Pair<String, Long>> {
        args.stringList("uris").takeIf { it.isNotEmpty() }?.let { u -> return u.map { it to 0L } }
        val r = storage.report.value; val g = gallery.report.value
        return when (args.string("selection")) {
            "duplicate_photos" -> (g?.exactDuplicates ?: r?.duplicateImages.orEmpty()).flatMap { it.redundant }.map { it.uri to it.size }
            "duplicate_files" -> r?.duplicateGroups.orEmpty().flatMap { it.redundant }.map { it.uri to it.size }
            "similar_photos" -> g?.similarGroups.orEmpty().flatMap { it.removable }.map { it.uri to it.size }
            "old_downloads" -> r?.oldDownloads.orEmpty().map { it.uri to it.size }
            "screenshots" -> (g?.screenshots ?: r?.screenshots.orEmpty()).map { it.uri to it.size }
            "blurry_photos" -> g?.blurry.orEmpty().map { it.uri to it.size }
            "apk_files" -> r?.apkFiles.orEmpty().map { it.uri to it.size }
            else -> emptyList()
        }.distinctBy { it.first }
    }

    override suspend fun precheck(args: JsonObject, ctx: ToolContext) =
        if (resolve(args).isEmpty()) ToolResult(ToolStatus.NEEDS_USER_ACTION, tr("אין פריטים למחיקה. הרץ קודם סריקה.", "Nothing to delete. Run a scan first.")) else null

    override suspend fun describeForApproval(args: JsonObject): String {
        val items = resolve(args)
        return tr("להעביר לאשפה ${items.size} פריטים (${formatBytes(items.sumOf { it.second })}). ניתן לשחזר מהאשפה של המערכת במשך כ-30 יום.",
            "Move ${items.size} items (${formatBytes(items.sumOf { it.second })}) to the system trash. Recoverable for ~30 days.")
    }

    override suspend fun execute(args: JsonObject, ctx: ToolContext): ToolResult {
        val items = resolve(args)
        val out = deletion.delete(items.map { it.first })
        return when {
            !out.userConfirmed -> ToolResult(ToolStatus.CANCELLED, tr("המחיקה בוטלה בחלון המערכת.", "Deletion cancelled in the system dialog."))
            out.removed == out.requested -> ToolResult(ToolStatus.SUCCESS, tr("${out.removed} פריטים הועברו לאשפה (אומת).", "${out.removed} items moved to trash (verified)."), verified = true)
            else -> ToolResult(ToolStatus.PARTIAL, tr("הועברו ${out.removed} מתוך ${out.requested} פריטים.", "Moved ${out.removed} of ${out.requested} items."), verified = true)
        }
    }
}
