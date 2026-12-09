package com.nova.ai.storage

import java.util.concurrent.TimeUnit

data class CleanupCandidate(val file: FileEntry, val reason: CleanupReason)
enum class CleanupReason { DUPLICATE, LARGE_FILE, OLD_DOWNLOAD, SCREENSHOT, APK_INSTALLER, LARGE_VIDEO }

data class StorageReport(
    val generatedAt: Long,
    val totalBytes: Long,
    val freeBytes: Long,
    val scannedFiles: Int,
    val bytesByKind: Map<FileKind, Long>,
    val countByKind: Map<FileKind, Int>,
    val duplicateGroups: List<DuplicateGroup>,
    val largeFiles: List<FileEntry>,
    val largeVideos: List<FileEntry>,
    val oldDownloads: List<FileEntry>,
    val screenshots: List<FileEntry>,
    val apkFiles: List<FileEntry>,
    val emptyFolders: List<String>,
    val accessNotes: List<String>,
) {
    val duplicateImages get() = duplicateGroups.filter { it.keep.kind == FileKind.IMAGE }
    val duplicateVideos get() = duplicateGroups.filter { it.keep.kind == FileKind.VIDEO }
    val duplicateDocuments get() = duplicateGroups.filter { it.keep.kind == FileKind.DOCUMENT }

    /** Savings never double-count a file that appears in several categories. */
    val potentialSavingsBytes: Long get() {
        val uris = HashMap<String, Long>()
        duplicateGroups.flatMap { it.redundant }.forEach { uris[it.uri] = it.size }
        (oldDownloads + apkFiles).forEach { uris[it.uri] = it.size }
        return uris.values.sum()
    }
}

/** Pure analysis over a scanned file list. */
object CleanupAnalyzer {
    const val LARGE_FILE = 200L * 1024 * 1024
    const val LARGE_VIDEO = 500L * 1024 * 1024
    val OLD_DOWNLOAD_MS = TimeUnit.DAYS.toMillis(90)

    fun analyze(
        files: List<FileEntry>, duplicates: List<DuplicateGroup>, totalBytes: Long, freeBytes: Long,
        emptyFolders: List<String>, notes: List<String>, now: Long = System.currentTimeMillis(),
    ): StorageReport = StorageReport(
        generatedAt = now, totalBytes = totalBytes, freeBytes = freeBytes, scannedFiles = files.size,
        bytesByKind = files.groupBy { it.kind }.mapValues { (_, v) -> v.sumOf { it.size } },
        countByKind = files.groupBy { it.kind }.mapValues { it.value.size },
        duplicateGroups = duplicates,
        largeFiles = files.filter { it.size >= LARGE_FILE }.sortedByDescending { it.size }.take(100),
        largeVideos = files.filter { it.kind == FileKind.VIDEO && it.size >= LARGE_VIDEO }.sortedByDescending { it.size },
        oldDownloads = files.filter { it.isInDownloads && now - it.modifiedMs > OLD_DOWNLOAD_MS }.sortedBy { it.modifiedMs },
        screenshots = files.filter { it.kind == FileKind.IMAGE && it.isScreenshot }.sortedBy { it.modifiedMs },
        apkFiles = files.filter { it.kind == FileKind.APK },
        emptyFolders = emptyFolders,
        accessNotes = notes,
    )
}
