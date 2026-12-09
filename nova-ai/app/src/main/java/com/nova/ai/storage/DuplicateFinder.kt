package com.nova.ai.storage

import kotlinx.coroutines.ensureActive
import java.io.InputStream
import java.security.MessageDigest
import kotlin.coroutines.coroutineContext

/**
 * Exact duplicate detection. Files are bucketed by size, then by a SHA-256 of the first 64 KiB, and only
 * then fully hashed with SHA-256 — so unique files are rarely read in full.
 */
class DuplicateFinder(private val open: (FileEntry) -> InputStream?) {

    suspend fun find(files: List<FileEntry>, onProgress: (Int, Int) -> Unit = { _, _ -> }): List<DuplicateGroup> {
        val bySize = files.filter { it.size > 0 }.groupBy { it.size }.values.filter { it.size > 1 }
        val total = bySize.sumOf { it.size }
        var done = 0
        val groups = mutableListOf<DuplicateGroup>()
        for (sameSize in bySize) {
            val byHead = sameSize.groupBy { f -> hash(f, HEAD_BYTES).also { done++; onProgress(done, total) } }
                .filterKeys { it != null }.values.filter { it.size > 1 }
            for (candidates in byHead) {
                coroutineContext.ensureActive()
                val full = if (candidates.first().size <= HEAD_BYTES) candidates.groupBy { hash(it, HEAD_BYTES) }
                    else candidates.groupBy { hash(it, Long.MAX_VALUE) }
                full.forEach { (h, list) -> if (h != null && list.size > 1) groups += DuplicateGroup(h, list, chooseKeeper(list)) }
            }
        }
        return groups.sortedByDescending { it.redundantBytes }
    }

    fun hash(f: FileEntry, limit: Long): String? = runCatching {
        open(f)?.use { sha256(it, limit) }
    }.getOrNull()

    companion object {
        const val HEAD_BYTES = 64L * 1024

        fun sha256(input: InputStream, limit: Long = Long.MAX_VALUE): String {
            val md = MessageDigest.getInstance("SHA-256")
            val buf = ByteArray(64 * 1024)
            var remaining = limit
            while (remaining > 0) {
                val n = input.read(buf, 0, minOf(buf.size.toLong(), remaining).toInt())
                if (n <= 0) break
                md.update(buf, 0, n); remaining -= n
            }
            return md.digest().joinToString("") { "%02x".format(it) }
        }

        /** Keep the oldest copy outside Downloads/WhatsApp-sent folders; prefer camera originals. */
        fun chooseKeeper(list: List<FileEntry>): FileEntry = list.minWith(
            compareBy<FileEntry>({ if (it.relativePath.contains("DCIM", true)) 0 else 1 },
                { if (it.isInDownloads || it.relativePath.contains("WhatsApp", true)) 1 else 0 },
                { it.modifiedMs }, { it.name.length })
        )
    }
}
