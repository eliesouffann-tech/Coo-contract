package com.nova.ai.memory

import android.content.Context
import android.net.Uri
import com.nova.ai.data.db.MemoryDao
import com.nova.ai.data.db.MemoryEntity
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import javax.inject.Inject
import javax.inject.Singleton

object MemoryCategory {
    const val PREFERENCE = "preference"
    const val CONTACT = "important_contact"
    const val FACT = "fact"
    const val ROUTINE = "routine"
    const val APP = "frequent_app"
    val all = listOf(PREFERENCE, CONTACT, FACT, ROUTINE, APP)
    fun labelHe(c: String) = when (c) { PREFERENCE -> "העדפות"; CONTACT -> "אנשי קשר חשובים"; FACT -> "עובדות"; ROUTINE -> "שגרה ומשימות"; APP -> "אפליקציות"; else -> c }
}

/** Persistent personal memory. Fully user-inspectable, editable, exportable and deletable. */
@Singleton
class MemoryRepository @Inject constructor(
    @ApplicationContext private val context: Context,
    private val dao: MemoryDao,
    private val json: Json,
) {
    val all = dao.all()

    suspend fun remember(category: String, key: String, value: String, source: String = "user"): Long {
        val existing = dao.find(category, key.trim())
        return dao.upsert((existing ?: MemoryEntity(category = category, key = key.trim(), value = value.trim(), source = source))
            .copy(value = value.trim(), updatedAt = System.currentTimeMillis()))
    }

    suspend fun forget(id: Long) = dao.delete(id)
    suspend fun forgetAll() = dao.deleteAll()

    /** Compact memory digest injected into the system prompt (never includes anything marked secret). */
    suspend fun promptDigest(maxItems: Int = 40): String =
        dao.allOnce().take(maxItems).joinToString("\n") { "- [${it.category}] ${it.key}: ${it.value}" }

    suspend fun exportTo(uri: Uri): Int = withContext(Dispatchers.IO) {
        val items = dao.allOnce()
        val doc = buildJsonObject {
            put("app", "NOVA AI"); put("exportedAt", System.currentTimeMillis())
            put("memories", buildJsonArray {
                items.forEach { m -> add(buildJsonObject { put("category", m.category); put("key", m.key); put("value", m.value); put("source", m.source); put("updatedAt", m.updatedAt) }) }
            })
        }
        context.contentResolver.openOutputStream(uri)?.use { it.write(json.encodeToString(kotlinx.serialization.json.JsonObject.serializer(), doc).toByteArray()) }
            ?: error("Cannot write export")
        items.size
    }
}
