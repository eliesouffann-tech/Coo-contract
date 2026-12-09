package com.nova.ai.storage

import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayInputStream

class StorageTest {
    private fun f(uri: String, size: Long, path: String = "DCIM/Camera/", name: String = "$uri.jpg", mime: String = "image/jpeg", mod: Long = 1000) =
        FileEntry(uri, name, size, mime, mod, path, FileSource.MEDIASTORE)

    @Test fun findsExactDuplicatesOnlyByContent() = runTest {
        val a = ByteArray(200_000) { (it % 251).toByte() }
        val b = a.copyOf()
        val c = a.copyOf().also { it[150_000] = 1 }   // same size & same 64KiB head, different later byte
        val data = mapOf("a" to a, "b" to b, "c" to c, "d" to ByteArray(10) { 1 })
        val files = listOf(f("a", 200_000, mod = 500), f("b", 200_000, "Download/", mod = 100), f("c", 200_000), f("d", 10))
        val groups = DuplicateFinder { ByteArrayInputStream(data.getValue(it.uri)) }.find(files)
        assertEquals(1, groups.size)
        assertEquals(setOf("a", "b"), groups[0].files.map { it.uri }.toSet())
        // Camera original is kept even though the Downloads copy is older.
        assertEquals("a", groups[0].keep.uri)
        assertEquals(200_000L, groups[0].redundantBytes)
    }

    @Test fun unreadableFilesAreSkipped() = runTest {
        val files = listOf(f("x", 50), f("y", 50))
        assertTrue(DuplicateFinder { null }.find(files).isEmpty())
    }

    @Test fun sha256Known() {
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", DuplicateFinder.sha256(ByteArrayInputStream("abc".toByteArray())))
    }

    @Test fun cleanupAnalyzerFindsCandidates() {
        val now = 1_000L * 86_400_000L
        val files = listOf(
            f("old", 1000, "Download/", "old.pdf", "application/pdf", mod = now - CleanupAnalyzer.OLD_DOWNLOAD_MS - 1),
            f("new", 1000, "Download/", "new.pdf", "application/pdf", mod = now - 1000),
            f("shot", 500, "Pictures/Screenshots/", "Screenshot_1.png", "image/png"),
            f("apk", 3000, "Download/", "app.apk", "application/vnd.android.package-archive", mod = now),
            f("vid", CleanupAnalyzer.LARGE_VIDEO + 1, "DCIM/", "v.mp4", "video/mp4"),
        )
        val r = CleanupAnalyzer.analyze(files, emptyList(), 100_000, 10_000, emptyList(), emptyList(), now)
        assertEquals(listOf("old"), r.oldDownloads.map { it.uri })
        assertEquals(listOf("shot"), r.screenshots.map { it.uri })
        assertEquals(listOf("apk"), r.apkFiles.map { it.uri })
        assertEquals(listOf("vid"), r.largeVideos.map { it.uri })
        assertEquals(5, r.scannedFiles)
        // Savings = redundant duplicates + old downloads + installer files (screenshots are suggestions only).
        assertEquals(1000L + 3000L, r.potentialSavingsBytes)
    }

    @Test fun kindDetection() {
        assertEquals(FileKind.DOCUMENT, FileEntry.kindOf("application/pdf", "a.pdf"))
        assertEquals(FileKind.APK, FileEntry.kindOf(null, "x.APK"))
        assertEquals(FileKind.IMAGE, FileEntry.kindOf("image/heic", "a.heic"))
    }
}
