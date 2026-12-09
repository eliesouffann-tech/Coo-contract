package com.nova.ai.agents

import com.nova.ai.data.db.TaskDao
import com.nova.ai.data.db.TaskEntity
import com.nova.ai.data.db.TaskOrigin
import com.nova.ai.data.db.TaskStatus
import com.nova.ai.data.db.TaskStepEntity
import com.nova.ai.tools.StepRecorder
import kotlinx.coroutines.Job
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

/** Tracks running orchestrator jobs so tasks can be inspected and cancelled (individually or all at once). */
@Singleton
class TaskManager @Inject constructor(private val dao: TaskDao) : StepRecorder {
    private val jobs = ConcurrentHashMap<Long, Job>()
    val active = dao.active()
    val history = dao.history()

    suspend fun create(title: String, request: String, origin: TaskOrigin): Long =
        dao.insert(TaskEntity(title = title.take(80), request = request, origin = origin, status = TaskStatus.PLANNING))

    fun attach(taskId: Long, job: Job) { jobs[taskId] = job; job.invokeOnCompletion { jobs.remove(taskId) } }
    suspend fun status(taskId: Long, s: TaskStatus, summary: String? = null) = dao.setStatus(taskId, s, summary)
    suspend fun get(taskId: Long) = dao.get(taskId)

    suspend fun cancel(taskId: Long): Boolean {
        val j = jobs.remove(taskId)
        j?.cancel()
        dao.setStatus(taskId, TaskStatus.CANCELLED, null)
        return j != null
    }

    suspend fun cancelAll() { jobs.values.forEach { it.cancel() }; jobs.clear(); dao.cancelAllActive() }
    fun steps(taskId: Long) = dao.steps(taskId)

    override suspend fun start(taskId: Long?, tool: String, argsJson: String): Long? =
        taskId?.let { dao.insertStep(TaskStepEntity(taskId = it, toolName = tool, argsJson = argsJson.take(4000), status = "RUNNING")) }

    override suspend fun finish(stepId: Long?, status: String, message: String?) { stepId?.let { dao.finishStep(it, status, message?.take(2000)) } }
}
