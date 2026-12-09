package com.nova.ai.documents

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import com.nova.ai.data.db.FileOperationDao
import com.nova.ai.data.db.FileOperationEntity
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * File operations through the Storage Access Framework on folders the user granted. Every change is
 * logged with enough information to undo it (rename back / move back), then verified by re-querying.
 */
@Singleton
class FileOrganizer @Inject constructor(
    @ApplicationContext private val context: Context,
    private val ops: FileOperationDao,
) {
    private val r get() = context.contentResolver

    fun displayName(uri: Uri): String? = runCatching {
        r.query(uri, arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null }
    }.getOrNull()

    fun exists(uri: Uri) = displayName(uri) != null

    /** Finds a direct child folder by name or creates it. Returns its document URI. */
    suspend fun ensureFolder(parent: Uri, name: String, log: Boolean = true): Uri = withContext(Dispatchers.IO) {
        findChild(parent, name, dir = true)?.let { return@withContext it }
        val created = DocumentsContract.createDocument(r, parent, DocumentsContract.Document.MIME_TYPE_DIR, name)
            ?: error("Could not create folder $name")
        if (log) ops.insert(FileOperationEntity(type = "CREATE_FOLDER", documentUri = created.toString(), targetParentUri = parent.toString(), newName = name, undoable = true))
        created
    }

    fun findChild(parent: Uri, name: String, dir: Boolean? = null): Uri? {
        val treeId = DocumentsContract.getDocumentId(parent)
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(parent, treeId)
        r.query(children, arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME, DocumentsContract.Document.COLUMN_MIME_TYPE), null, null, null)?.use { c ->
            while (c.moveToNext()) {
                val isDir = c.getString(2) == DocumentsContract.Document.MIME_TYPE_DIR
                if (c.getString(1) == name && (dir == null || dir == isDir)) return DocumentsContract.buildDocumentUriUsingTree(parent, c.getString(0))
            }
        }
        return null
    }

    fun rootOf(tree: Uri): Uri = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))

    suspend fun rename(doc: Uri, newName: String): Uri = withContext(Dispatchers.IO) {
        val old = displayName(doc) ?: error("File not found")
        val renamed = DocumentsContract.renameDocument(r, doc, newName) ?: doc
        check(displayName(renamed) == newName) { "Rename could not be verified" }
        ops.insert(FileOperationEntity(type = "RENAME", documentUri = renamed.toString(), oldName = old, newName = newName, undoable = true))
        renamed
    }

    suspend fun move(doc: Uri, sourceParent: Uri, targetParent: Uri): Uri = withContext(Dispatchers.IO) {
        val moved = DocumentsContract.moveDocument(r, doc, sourceParent, targetParent) ?: error("Move not supported by this storage provider")
        check(exists(moved)) { "Move could not be verified" }
        ops.insert(FileOperationEntity(type = "MOVE", documentUri = moved.toString(), sourceParentUri = sourceParent.toString(), targetParentUri = targetParent.toString(), oldName = displayName(moved), undoable = true))
        moved
    }

    /** Copies bytes into a folder (used to save email attachments). */
    suspend fun save(parent: Uri, name: String, mime: String, bytes: ByteArray): Uri = withContext(Dispatchers.IO) {
        val doc = DocumentsContract.createDocument(r, parent, mime, name) ?: error("Could not create $name")
        r.openOutputStream(doc)?.use { it.write(bytes) } ?: error("Could not write $name")
        ops.insert(FileOperationEntity(type = "CREATE_FILE", documentUri = doc.toString(), targetParentUri = parent.toString(), newName = name, undoable = false))
        doc
    }

    suspend fun undo(id: Long): Boolean = withContext(Dispatchers.IO) {
        val op = ops.get(id) ?: return@withContext false
        if (!op.undoable || op.undone) return@withContext false
        val doc = Uri.parse(op.documentUri)
        val ok = runCatching {
            when (op.type) {
                "RENAME" -> DocumentsContract.renameDocument(r, doc, op.oldName!!) != null
                "MOVE" -> DocumentsContract.moveDocument(r, doc, Uri.parse(op.targetParentUri), Uri.parse(op.sourceParentUri)) != null
                "CREATE_FOLDER" -> DocumentsContract.deleteDocument(r, doc)
                else -> false
            }
        }.getOrDefault(false)
        if (ok) ops.markUndone(id)
        ok
    }
}
