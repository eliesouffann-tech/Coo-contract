package com.nova.ai.storage

enum class FileKind { IMAGE, VIDEO, AUDIO, DOCUMENT, ARCHIVE, APK, OTHER }
enum class FileSource { MEDIASTORE, SAF }

data class FileEntry(
    val uri: String,
    val name: String,
    val size: Long,
    val mime: String?,
    val modifiedMs: Long,
    val relativePath: String,
    val source: FileSource,
    /** For SAF documents: parent document URI (needed to move); null for MediaStore items. */
    val parentUri: String? = null,
    val width: Int = 0,
    val height: Int = 0,
) {
    val kind: FileKind get() = kindOf(mime, name)
    val isScreenshot: Boolean get() = relativePath.contains("Screenshot", true) || name.startsWith("Screenshot", true) || name.contains("צילום מסך")
    val isInDownloads: Boolean get() = relativePath.contains("Download", true)

    companion object {
        fun kindOf(mime: String?, name: String): FileKind {
            val m = mime.orEmpty(); val ext = name.substringAfterLast('.', "").lowercase()
            return when {
                m.startsWith("image/") -> FileKind.IMAGE
                m.startsWith("video/") -> FileKind.VIDEO
                m.startsWith("audio/") -> FileKind.AUDIO
                ext == "apk" || m == "application/vnd.android.package-archive" -> FileKind.APK
                ext in setOf("zip", "rar", "7z", "tar", "gz") -> FileKind.ARCHIVE
                ext in setOf("pdf", "doc", "docx", "xls", "xlsx", "ppt", "pptx", "txt", "rtf", "odt", "csv") ||
                    m == "application/pdf" || m.startsWith("text/") || m.contains("officedocument") || m.contains("msword") -> FileKind.DOCUMENT
                ext in setOf("jpg", "jpeg", "png", "webp", "heic", "gif") -> FileKind.IMAGE
                ext in setOf("mp4", "mov", "mkv", "3gp", "webm") -> FileKind.VIDEO
                else -> FileKind.OTHER
            }
        }
    }
}

data class DuplicateGroup(val hash: String, val files: List<FileEntry>, val keep: FileEntry) {
    val redundantBytes: Long get() = files.filter { it !== keep }.sumOf { it.size }
    val redundant: List<FileEntry> get() = files.filter { it !== keep }
}
