package com.nova.ai.storage

import android.content.Context
import android.content.IntentSender
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.MediaStore
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import javax.inject.Inject
import javax.inject.Singleton

data class SystemConfirmation(val id: Long, val intentSender: IntentSender, val count: Int)

data class DeletionOutcome(val requested: Int, val removed: Int, val userConfirmed: Boolean, val failedSaf: Int)

/**
 * Executes deletions only through Android's own confirmation UI:
 *  • MediaStore items → MediaStore.createTrashRequest (recoverable for ~30 days from the system trash),
 *  • SAF documents → DocumentsContract.deleteDocument, after NOVA's in-app approval.
 * Results are verified by re-querying the provider.
 */
@Singleton
class DeletionCoordinator @Inject constructor(@ApplicationContext private val context: Context) {
    private val _pending = MutableStateFlow<SystemConfirmation?>(null)
    val pending: StateFlow<SystemConfirmation?> = _pending
    private var waiter: CompletableDeferred<Boolean>? = null
    private var nextId = 1L

    fun onSystemResult(id: Long, ok: Boolean) {
        if (_pending.value?.id == id) { _pending.value = null; waiter?.complete(ok) }
    }

    suspend fun delete(uris: List<String>): DeletionOutcome {
        val parsed = uris.map(Uri::parse)
        val mediaUris = parsed.filter { it.authority == MediaStore.AUTHORITY }
        val safUris = parsed - mediaUris.toSet()
        var removed = 0
        var confirmed = mediaUris.isEmpty()
        if (mediaUris.isNotEmpty()) {
            val sender = MediaStore.createTrashRequest(context.contentResolver, mediaUris, true).intentSender
            val d = CompletableDeferred<Boolean>().also { waiter = it }
            _pending.value = SystemConfirmation(nextId++, sender, mediaUris.size)
            confirmed = withTimeoutOrNull(5 * 60_000) { d.await() } ?: false
            _pending.value = null
            if (confirmed) removed += mediaUris.count { !existsUntrashed(it) }
        }
        var failed = 0
        withContext(Dispatchers.IO) {
            safUris.forEach { u -> if (runCatching { DocumentsContract.deleteDocument(context.contentResolver, u) }.getOrDefault(false)) removed++ else failed++ }
        }
        return DeletionOutcome(uris.size, removed, confirmed, failed)
    }

    /** Restores items from the system trash (undo). */
    suspend fun restore(uris: List<String>): Boolean {
        val media = uris.map(Uri::parse).filter { it.authority == MediaStore.AUTHORITY }
        if (media.isEmpty()) return false
        val d = CompletableDeferred<Boolean>().also { waiter = it }
        _pending.value = SystemConfirmation(nextId++, MediaStore.createTrashRequest(context.contentResolver, media, false).intentSender, media.size)
        return withTimeoutOrNull(5 * 60_000) { d.await() } ?: false
    }

    private fun existsUntrashed(uri: Uri): Boolean = runCatching {
        val args = android.os.Bundle().apply { putInt(MediaStore.QUERY_ARG_MATCH_TRASHED, MediaStore.MATCH_EXCLUDE) }
        context.contentResolver.query(uri, arrayOf(MediaStore.MediaColumns._ID), args, null)?.use { it.count > 0 } ?: false
    }.getOrDefault(false)
}
