package com.nova.ai.gallery

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.util.Size
import com.nova.ai.storage.DuplicateFinder
import com.nova.ai.storage.DuplicateGroup
import com.nova.ai.storage.FileEntry
import com.nova.ai.storage.FileKind
import com.nova.ai.storage.MediaStoreScanner
import com.nova.ai.storage.ScanProgress
import com.nova.ai.core.tr
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

data class GalleryReport(
    val photos: Int,
    val videos: Int,
    val exactDuplicates: List<DuplicateGroup>,
    val similarGroups: List<SimilarGroup>,
    val blurry: List<PhotoFingerprint>,
    val screenshots: List<FileEntry>,
    val largeVideos: List<FileEntry>,
    val generatedAt: Long = System.currentTimeMillis(),
) {
    val potentialSavings: Long get() {
        val m = HashMap<String, Long>()
        exactDuplicates.flatMap { it.redundant }.forEach { m[it.uri] = it.size }
        similarGroups.flatMap { it.removable }.forEach { m[it.uri] = it.size }
        return m.values.sum()
    }
}

@Singleton
class GalleryRepository @Inject constructor(
    @ApplicationContext private val context: Context,
    private val scanner: MediaStoreScanner,
) {
    private val mutex = Mutex()
    private val cache = ConcurrentHashMap<String, PhotoFingerprint>()
    private val _report = MutableStateFlow<GalleryReport?>(null)
    val report: StateFlow<GalleryReport?> = _report
    private val _progress = MutableStateFlow(ScanProgress(false))
    val progress: StateFlow<ScanProgress> = _progress

    fun fingerprint(f: FileEntry): PhotoFingerprint? {
        val key = f.uri + ":" + f.modifiedMs
        cache[key]?.let { return it }
        val bmp = runCatching { context.contentResolver.loadThumbnail(Uri.parse(f.uri), Size(128, 128), null) }.getOrNull() ?: return null
        val sw = bmp.width; val sh = bmp.height
        val px = IntArray(sw * sh)
        val soft = if (bmp.config == Bitmap.Config.HARDWARE) bmp.copy(Bitmap.Config.ARGB_8888, false) else bmp
        soft.getPixels(px, 0, sw, 0, 0, sw, sh)
        if (soft !== bmp) soft.recycle()
        bmp.recycle()
        val gray = IntArray(px.size) { ImageAnalysis.luminance(px[it]) }
        val fp = PhotoFingerprint(f.uri, f.name, f.size, f.width, f.height, f.modifiedMs,
            ImageAnalysis.dHash(gray, sw, sh), ImageAnalysis.aHash(gray, sw, sh), ImageAnalysis.laplacianVariance(gray, sw, sh), f.isScreenshot)
        cache[key] = fp
        return fp
    }

    suspend fun analyze(includeSimilar: Boolean = true): GalleryReport = mutex.withLock {
        withContext(Dispatchers.IO) {
            _progress.value = ScanProgress(true, tr("קורא את הגלריה", "Reading gallery"))
            val media = scanner.scan()
            val photos = media.filter { it.kind == FileKind.IMAGE }
            val videos = media.filter { it.kind == FileKind.VIDEO }
            val exact = DuplicateFinder { context.contentResolver.openInputStream(Uri.parse(it.uri)) }.find(photos + videos) { d, t ->
                _progress.value = ScanProgress(true, tr("מחשב SHA-256", "Hashing (SHA-256)"), d, t)
            }
            val fps = mutableListOf<PhotoFingerprint>()
            if (includeSimilar) {
                photos.forEachIndexed { i, p ->
                    ensureActive()
                    fingerprint(p)?.let(fps::add)
                    if (i % 25 == 0) _progress.value = ScanProgress(true, tr("מנתח דמיון ותמונות מטושטשות", "Analyzing similarity & blur"), i, photos.size)
                }
            }
            val exactUris = exact.flatMap { g -> g.files.map { it.uri } }.toSet()
            val similar = SimilarityGrouper.group(fps)
                .filter { g -> g.photos.map { it.uri }.toSet().let { s -> !(s.all { it in exactUris }) } }
            val r = GalleryReport(
                photos = photos.size, videos = videos.size, exactDuplicates = exact, similarGroups = similar,
                blurry = fps.filter { it.isBlurry && !it.isScreenshot }.sortedBy { it.sharpness },
                screenshots = photos.filter { it.isScreenshot }.sortedBy { it.modifiedMs },
                largeVideos = videos.filter { it.size >= 300L * 1024 * 1024 }.sortedByDescending { it.size },
            )
            _report.value = r
            _progress.value = ScanProgress(false)
            r
        }
    }
}
