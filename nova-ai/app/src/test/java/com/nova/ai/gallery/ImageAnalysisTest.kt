package com.nova.ai.gallery

import org.junit.Assert.*
import org.junit.Test
import kotlin.random.Random

class ImageAnalysisTest {
    private fun gradient(w: Int, h: Int, shift: Int = 0) = IntArray(w * h) { i -> ((i % w) * 255 / w + shift).coerceIn(0, 255) }
    private fun noise(w: Int, h: Int, seed: Int) = Random(seed).let { r -> IntArray(w * h) { r.nextInt(256) } }

    @Test fun nearIdenticalImagesHaveCloseHashes() {
        val a = gradient(64, 64); val b = gradient(64, 64, 3)
        assertTrue(ImageAnalysis.hamming(ImageAnalysis.dHash(a, 64, 64), ImageAnalysis.dHash(b, 64, 64)) <= SimilarityGrouper.DHASH_THRESHOLD)
        val c = noise(64, 64, 1); val d = noise(64, 64, 2)
        assertTrue(ImageAnalysis.hamming(ImageAnalysis.dHash(c, 64, 64), ImageAnalysis.dHash(d, 64, 64)) > SimilarityGrouper.DHASH_THRESHOLD)
    }

    @Test fun blurDetection() {
        val flat = IntArray(32 * 32) { 128 }
        assertTrue(ImageAnalysis.laplacianVariance(flat, 32, 32) < ImageAnalysis.BLUR_THRESHOLD)
        val sharp = IntArray(32 * 32) { i -> if ((i / 32 + i % 32) % 2 == 0) 0 else 255 }
        assertTrue(ImageAnalysis.laplacianVariance(sharp, 32, 32) > ImageAnalysis.BLUR_THRESHOLD)
    }

    @Test fun groupingAndKeepRecommendation() {
        fun fp(uri: String, d: Long, a: Long, sharp: Double, w: Int = 1000, size: Long = 100) =
            PhotoFingerprint(uri, uri, size, w, w, 0, d, a, sharp, false)
        val photos = listOf(fp("blurry", 0L, 0L, 5.0, 4000), fp("sharp", 1L, 1L, 300.0, 3000), fp("other", -1L, -1L, 300.0))
        val groups = SimilarityGrouper.group(photos)
        assertEquals(1, groups.size)
        assertEquals("sharp", groups[0].recommendedKeep.uri) // sharpness beats resolution
        assertEquals(listOf("blurry"), groups[0].removable.map { it.uri })
    }

    @Test fun luminanceOfPureColors() {
        assertEquals(255, ImageAnalysis.luminance(0xFFFFFFFF.toInt()))
        assertEquals(0, ImageAnalysis.luminance(0xFF000000.toInt()))
    }
}
