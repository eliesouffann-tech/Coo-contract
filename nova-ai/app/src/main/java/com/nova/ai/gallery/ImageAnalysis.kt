package com.nova.ai.gallery

/**
 * Pure image-analysis primitives operating on grayscale luminance arrays so they are testable on the JVM.
 * Android code downsamples bitmaps and converts ARGB → luminance before calling these.
 */
object ImageAnalysis {

    fun luminance(argb: Int): Int {
        val r = (argb shr 16) and 0xFF; val g = (argb shr 8) and 0xFF; val b = argb and 0xFF
        return (r * 299 + g * 587 + b * 114) / 1000
    }

    /** Box-resample a grayscale image to w×h. */
    fun resize(gray: IntArray, srcW: Int, srcH: Int, w: Int, h: Int): IntArray {
        val out = IntArray(w * h)
        for (y in 0 until h) for (x in 0 until w) {
            val x0 = x * srcW / w; val x1 = maxOf(x0 + 1, (x + 1) * srcW / w)
            val y0 = y * srcH / h; val y1 = maxOf(y0 + 1, (y + 1) * srcH / h)
            var sum = 0L; var n = 0
            for (yy in y0 until minOf(y1, srcH)) for (xx in x0 until minOf(x1, srcW)) { sum += gray[yy * srcW + xx]; n++ }
            out[y * w + x] = if (n == 0) 0 else (sum / n).toInt()
        }
        return out
    }

    /** 64-bit difference hash: compares horizontally adjacent pixels of a 9×8 thumbnail. */
    fun dHash(gray: IntArray, w: Int, h: Int): Long {
        val small = resize(gray, w, h, 9, 8)
        var hash = 0L
        var bit = 0
        for (y in 0 until 8) for (x in 0 until 8) {
            if (small[y * 9 + x] > small[y * 9 + x + 1]) hash = hash or (1L shl bit)
            bit++
        }
        return hash
    }

    /** 64-bit average hash (used as a second opinion). */
    fun aHash(gray: IntArray, w: Int, h: Int): Long {
        val small = resize(gray, w, h, 8, 8)
        val avg = small.average()
        var hash = 0L
        small.forEachIndexed { i, v -> if (v > avg) hash = hash or (1L shl i) }
        return hash
    }

    fun hamming(a: Long, b: Long): Int = java.lang.Long.bitCount(a xor b)

    /** Variance of the Laplacian: low values indicate a blurry image. */
    fun laplacianVariance(gray: IntArray, w: Int, h: Int): Double {
        if (w < 3 || h < 3) return 0.0
        var sum = 0.0; var sumSq = 0.0; var n = 0
        for (y in 1 until h - 1) for (x in 1 until w - 1) {
            val c = gray[y * w + x]
            val lap = gray[(y - 1) * w + x] + gray[(y + 1) * w + x] + gray[y * w + x - 1] + gray[y * w + x + 1] - 4 * c
            sum += lap; sumSq += lap.toDouble() * lap; n++
        }
        val mean = sum / n
        return sumSq / n - mean * mean
    }

    const val BLUR_THRESHOLD = 60.0
}

data class PhotoFingerprint(
    val uri: String,
    val name: String,
    val size: Long,
    val width: Int,
    val height: Int,
    val takenMs: Long,
    val dHash: Long,
    val aHash: Long,
    val sharpness: Double,
    val isScreenshot: Boolean,
) {
    val isBlurry get() = sharpness < ImageAnalysis.BLUR_THRESHOLD
}

data class SimilarGroup(val photos: List<PhotoFingerprint>, val recommendedKeep: PhotoFingerprint) {
    val removable get() = photos.filter { it.uri != recommendedKeep.uri }
    val savingsBytes get() = removable.sumOf { it.size }
}

/** Groups visually similar photos (bursts, re-saves, near-identical shots) via union-find on hash distance. */
object SimilarityGrouper {
    const val DHASH_THRESHOLD = 10
    const val AHASH_THRESHOLD = 12

    fun similar(a: PhotoFingerprint, b: PhotoFingerprint) =
        ImageAnalysis.hamming(a.dHash, b.dHash) <= DHASH_THRESHOLD && ImageAnalysis.hamming(a.aHash, b.aHash) <= AHASH_THRESHOLD

    fun group(photos: List<PhotoFingerprint>): List<SimilarGroup> {
        val parent = IntArray(photos.size) { it }
        fun find(i: Int): Int { var x = i; while (parent[x] != x) { parent[x] = parent[parent[x]]; x = parent[x] }; return x }
        for (i in photos.indices) for (j in i + 1 until photos.size) {
            if (similar(photos[i], photos[j])) { val a = find(i); val b = find(j); if (a != b) parent[b] = a }
        }
        return photos.indices.groupBy(::find).values.filter { it.size > 1 }
            .map { idx -> idx.map { photos[it] } }
            .map { SimilarGroup(it, recommendKeep(it)) }
            .sortedByDescending { it.savingsBytes }
    }

    /** Prefer sharpest, then highest resolution, then non-screenshot, then largest file. */
    fun recommendKeep(group: List<PhotoFingerprint>): PhotoFingerprint = group.maxWith(
        compareBy<PhotoFingerprint>({ if (it.isBlurry) 0 else 1 }, { it.width.toLong() * it.height }, { it.sharpness }, { if (it.isScreenshot) 0 else 1 }, { it.size })
    )
}
