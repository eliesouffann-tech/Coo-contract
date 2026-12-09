package com.nova.ai.security

import com.nova.ai.data.db.AuditDao
import com.nova.ai.data.db.AuditLogEntity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Singleton

interface AuditSink {
    fun log(category: String, action: String, outcome: String, toolName: String? = null, details: String? = null, taskId: Long? = null)
}

@Singleton
class AuditLogger @Inject constructor(private val dao: AuditDao) : AuditSink {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    override fun log(category: String, action: String, outcome: String, toolName: String?, details: String?, taskId: Long?) {
        // Audit entries never contain secrets: callers pass summaries, and content is redacted.
        val safe = details?.let { SensitiveContentFilter.redact(it).take(2000) }
        scope.launch { dao.insert(AuditLogEntity(category = category, toolName = toolName, action = action, outcome = outcome, details = safe, taskId = taskId)) }
    }
}
