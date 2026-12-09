package com.nova.ai.storage

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.MediaStore
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

/** Reads media the user authorised through READ_MEDIA_* (or "selected photos" on Android 14+). */
@Singleton
class MediaStoreScanner @Inject constructor(@ApplicationContext private val context: Context) {
    suspend fun scan(kinds: Set<Int> = setOf(
        MediaStore.Files.FileColumns.MEDIA_TYPE_IMAGE, MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO, MediaStore.Files.FileColumns.MEDIA_TYPE_AUDIO,
    )): List<FileEntry> = withContext(Dispatchers.IO) {
        val uri = MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL)
        val projection = arrayOf(
            MediaStore.Files.FileColumns._ID, MediaStore.Files.FileColumns.DISPLAY_NAME, MediaStore.Files.FileColumns.SIZE,
            MediaStore.Files.FileColumns.MIME_TYPE, MediaStore.Files.FileColumns.DATE_MODIFIED, MediaStore.Files.FileColumns.RELATIVE_PATH,
            MediaStore.Files.FileColumns.MEDIA_TYPE, MediaStore.Files.FileColumns.WIDTH, MediaStore.Files.FileColumns.HEIGHT,
        )
        val sel = "${MediaStore.Files.FileColumns.MEDIA_TYPE} IN (${kinds.joinToString(",")})"
        val out = mutableListOf<FileEntry>()
        context.contentResolver.query(uri, projection, sel, null, null)?.use { c ->
            while (c.moveToNext()) {
                ensureActive()
                val id = c.getLong(0)
                val type = c.getInt(6)
                val base = when (type) {
                    MediaStore.Files.FileColumns.MEDIA_TYPE_IMAGE -> MediaStore.Images.Media.EXTERNAL_CONTENT_URI
                    MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO -> MediaStore.Video.Media.EXTERNAL_CONTENT_URI
                    MediaStore.Files.FileColumns.MEDIA_TYPE_AUDIO -> MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
                    else -> uri
                }
                out += FileEntry(
                    uri = Uri.withAppendedPath(base, id.toString()).toString(), name = c.getString(1) ?: "?", size = c.getLong(2),
                    mime = c.getString(3), modifiedMs = c.getLong(4) * 1000, relativePath = c.getString(5) ?: "",
                    source = FileSource.MEDIASTORE, width = c.getInt(7), height = c.getInt(8),
                )
            }
        }
        out
    }
}

/** Walks folders the user granted through the Storage Access Framework (ACTION_OPEN_DOCUMENT_TREE). */
@Singleton
class SafScanner @Inject constructor(@ApplicationContext private val context: Context) {
    data class Result(val files: List<FileEntry>, val emptyFolders: List<String>, val folders: List<Pair<String, String>>)

    suspend fun scan(treeUri: Uri, maxFiles: Int = 50_000): Result = withContext(Dispatchers.IO) {
        val resolver = context.contentResolver
        val files = mutableListOf<FileEntry>()
        val empty = mutableListOf<String>()
        val folders = mutableListOf<Pair<String, String>>()
        val rootId = DocumentsContract.getTreeDocumentId(treeUri)
        val rootName = rootId.substringAfter(':').ifBlank { rootId }
        val stack = ArrayDeque(listOf(Triple(rootId, rootName, 0)))
        while (stack.isNotEmpty() && files.size < maxFiles) {
            ensureActive()
            val (docId, path, depth) = stack.removeLast()
            val parentUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId)
            folders += parentUri.toString() to path
            var children = 0
            query(resolver, DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, docId)) { id, name, mime, size, modified ->
                children++
                if (mime == DocumentsContract.Document.MIME_TYPE_DIR) {
                    if (depth < 12 && !name.startsWith(".")) stack.addLast(Triple(id, "$path/$name", depth + 1))
                } else {
                    files += FileEntry(DocumentsContract.buildDocumentUriUsingTree(treeUri, id).toString(), name, size, mime, modified,
                        "$path/", FileSource.SAF, parentUri.toString())
                }
            }
            if (children == 0 && depth > 0) empty += path
        }
        Result(files, empty, folders)
    }

    private inline fun query(r: ContentResolver, uri: Uri, block: (String, String, String, Long, Long) -> Unit) {
        r.query(uri, arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE, DocumentsContract.Document.COLUMN_SIZE, DocumentsContract.Document.COLUMN_LAST_MODIFIED,
        ), null, null, null)?.use { c ->
            while (c.moveToNext()) block(c.getString(0), c.getString(1) ?: "?", c.getString(2) ?: "", c.getLong(3), c.getLong(4))
        }
    }
}
