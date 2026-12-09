package com.nova.ai.data

import android.app.Application
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.nova.ai.data.db.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], application = Application::class)
class DatabaseTest {
    private lateinit var db: NovaDatabase

    @Before fun open() { db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), NovaDatabase::class.java).allowMainThreadQueries().build() }
    @After fun close() = db.close()

    @Test fun taskLifecycleAndSteps() = runTest {
        val dao = db.taskDao()
        val id = dao.insert(TaskEntity(title = "סדר בטלפון", request = "תעשי לי סדר", origin = TaskOrigin.USER_VOICE, status = TaskStatus.RUNNING))
        assertEquals(1, dao.active().first().size)
        val step = dao.insertStep(TaskStepEntity(taskId = id, toolName = "scan_storage", argsJson = "{}", status = "RUNNING"))
        dao.finishStep(step, "SUCCESS", "ok")
        dao.setStatus(id, TaskStatus.COMPLETED, "done")
        assertTrue(dao.active().first().isEmpty())
        assertEquals("done", dao.get(id)!!.resultSummary)
        assertEquals("SUCCESS", dao.steps(id).first().single().status)
    }

    @Test fun cancelAllActive() = runTest {
        val dao = db.taskDao()
        repeat(3) { dao.insert(TaskEntity(title = "t$it", request = "", origin = TaskOrigin.AUTOMATION, status = TaskStatus.PENDING)) }
        dao.cancelAllActive()
        assertTrue(dao.history().first().all { it.status == TaskStatus.CANCELLED })
    }

    @Test fun memoryUpsertIsUniquePerKey() = runTest {
        val dao = db.memoryDao()
        dao.upsert(MemoryEntity(category = "contact", key = "המייל של דני", value = "a@x.com"))
        val existing = dao.find("contact", "המייל של דני")!!
        dao.upsert(existing.copy(value = "b@x.com"))
        assertEquals(listOf("b@x.com"), dao.allOnce().map { it.value })
        dao.deleteAll(); assertTrue(dao.allOnce().isEmpty())
    }

    @Test fun notificationsAndPruning() = runTest {
        val dao = db.notificationDao()
        dao.upsert(NotificationRecordEntity("k1", "com.whatsapp", "WhatsApp", "דני", "היי", null, "דני", 1000, "IMPORTANT", true, false))
        dao.upsert(NotificationRecordEntity("k2", "com.other", "Other", "t", "x", null, null, 10, "NORMAL", false, false))
        assertEquals(listOf("k1"), dao.byPackages(listOf("com.whatsapp")).first().map { it.key })
        dao.markRead("k1"); assertTrue(dao.recentOnce(10).first { it.key == "k1" }.isRead)
        dao.prune(500); assertEquals(listOf("k1"), dao.recentOnce(10).map { it.key })
    }

    @Test fun fileOperationsUndoFlag() = runTest {
        val dao = db.fileOperationDao()
        val id = dao.insert(FileOperationEntity(type = "MOVE", documentUri = "content://x", undoable = true))
        dao.markUndone(id)
        assertTrue(dao.get(id)!!.undone)
    }
}
