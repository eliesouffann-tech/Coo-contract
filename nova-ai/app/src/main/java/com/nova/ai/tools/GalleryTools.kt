package com.nova.ai.tools

import com.nova.ai.core.formatBytes
import com.nova.ai.core.tr
import com.nova.ai.gallery.GalleryRepository
import com.nova.ai.security.PermissionCatalog
import com.nova.ai.security.RiskLevel
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

class FindDuplicatePhotosTool(private val gallery: GalleryRepository) : NovaTool() {
    override val name = "find_duplicate_photos"
    override val description = "Find exact duplicate photos and videos in the gallery using SHA-256."
    override val agent = AgentId.GALLERY
    override val risk = RiskLevel.READ_ONLY
    override val permissions = PermissionCatalog.MEDIA
    override val schema = schema { }
    override suspend fun execute(args: JsonObject, ctx: ToolContext): ToolResult {
        val r = gallery.analyze(includeSimilar = false)
        val copies = r.exactDuplicates.sumOf { it.redundant.size }
        return ToolResult.success(tr("מתוך ${r.photos} תמונות ו-${r.videos} סרטונים נמצאו $copies עותקים כפולים (${formatBytes(r.exactDuplicates.sumOf { it.redundantBytes })}).",
            "Of ${r.photos} photos and ${r.videos} videos, $copies are exact duplicates (${formatBytes(r.exactDuplicates.sumOf { it.redundantBytes })})."),
            buildJsonObject { put("duplicate_groups", r.exactDuplicates.size); put("redundant_copies", copies); put("bytes", r.exactDuplicates.sumOf { it.redundantBytes }) })
    }
}

class FindSimilarPhotosTool(private val gallery: GalleryRepository) : NovaTool() {
    override val name = "find_similar_photos"
    override val description = "Find visually similar photos (perceptual hashing), blurry photos, screenshots and large videos; recommends which photo of each group to keep."
    override val agent = AgentId.GALLERY
    override val risk = RiskLevel.READ_ONLY
    override val permissions = PermissionCatalog.MEDIA
    override val schema = schema { }
    override suspend fun execute(args: JsonObject, ctx: ToolContext): ToolResult {
        val r = gallery.analyze(includeSimilar = true)
        return ToolResult.success(tr(
            "נמצאו ${r.similarGroups.size} קבוצות תמונות דומות, ${r.blurry.size} תמונות מטושטשות, ${r.screenshots.size} צילומי מסך ו-${r.largeVideos.size} סרטונים גדולים. חיסכון אפשרי: ${formatBytes(r.potentialSavings)}.",
            "${r.similarGroups.size} similar groups, ${r.blurry.size} blurry, ${r.screenshots.size} screenshots, ${r.largeVideos.size} large videos. Potential savings: ${formatBytes(r.potentialSavings)}."),
            buildJsonObject {
                put("similar_groups", r.similarGroups.size); put("blurry", r.blurry.size); put("screenshots", r.screenshots.size)
                put("large_videos", r.largeVideos.size); put("potential_savings_bytes", r.potentialSavings)
            })
    }
}
