package com.lukichova.lifebuddy

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.gson.Gson
import com.lukichova.lifebuddy.data.PlanCallResult
import com.lukichova.lifebuddy.data.dto.EnergyDto
import com.lukichova.lifebuddy.data.dto.PlanRequestDto
import com.lukichova.lifebuddy.data.dto.PlanResponseDto
import com.lukichova.lifebuddy.data.dto.TaskDto
import com.lukichova.lifebuddy.data.history.HistoryDao
import com.lukichova.lifebuddy.data.history.HistoryRecordEntity
import com.lukichova.lifebuddy.data.history.HistoryRepository
import com.lukichova.lifebuddy.data.history.HistoryStatus
import com.lukichova.lifebuddy.data.history.LifeBuddyDatabase
import com.lukichova.lifebuddy.data.history.SavePendingResult
import com.lukichova.lifebuddy.data.history.SendOutcome
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class HistoryDatabaseTest {
    private lateinit var db: LifeBuddyDatabase
    private lateinit var dao: HistoryDao
    private lateinit var repository: HistoryRepository
    private val gson = Gson()
    private var currentTime = 1_700_000_000_000L

    @Before
    fun setup() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        db = Room.inMemoryDatabaseBuilder(context, LifeBuddyDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        dao = db.historyDao()
        repository = HistoryRepository(dao = dao, gson = gson, now = { currentTime })
    }

    @After
    fun teardown() {
        db.close()
    }

    @Test
    fun emptyDatabase_returnsEmptyList() = runBlocking {
        assertTrue(dao.observeAll().first().isEmpty())
    }

    @Test
    fun twoRecords_newestReturnedFirst() = runBlocking {
        val olderId = dao.insert(sampleEntity(createdAt = 1000L, inputText = "Старий"))
        val newerId = dao.insert(sampleEntity(createdAt = 2000L, inputText = "Новий"))

        val list = dao.observeAll().first()
        assertEquals(listOf(newerId, olderId), list.map { it.id })
    }

    @Test
    fun claimForSending_twice_returns1Then0() = runBlocking {
        val id = dao.insert(sampleEntity(status = HistoryStatus.PENDING.name))

        assertEquals(1, dao.claimForSending(id))
        assertEquals(0, dao.claimForSending(id))

        val record = dao.getById(id)
        assertNotNull(record)
        assertEquals(HistoryStatus.SENDING.name, record?.status)
        assertEquals(1, record?.attempts)
    }

    @Test
    fun markDone_doesNotChangeNonSendingRecord() = runBlocking {
        val id = dao.insert(sampleEntity(status = HistoryStatus.PENDING.name))

        val updated = dao.markDone(
            id = id,
            resultJson = "{}",
            summary = "1 справа · 0 попереджень",
            completedAt = 5000L,
        )

        assertEquals(0, updated)
        val record = dao.getById(id)
        assertEquals(HistoryStatus.PENDING.name, record?.status)
        assertNull(record?.resultJson)
    }

    @Test
    fun resetInterrupted_movesSendingToError() = runBlocking {
        val sendingId = dao.insert(sampleEntity(status = HistoryStatus.SENDING.name))
        val pendingId = dao.insert(sampleEntity(status = HistoryStatus.PENDING.name))
        val doneId = dao.insert(sampleEntity(status = HistoryStatus.DONE.name))

        val changed = repository.recoverInterrupted()

        assertEquals(1, changed)
        val sendingRecord = dao.getById(sendingId)
        assertEquals(HistoryStatus.ERROR.name, sendingRecord?.status)
        assertEquals(HistoryRepository.MSG_INTERRUPTED, sendingRecord?.errorMessage)
        assertEquals(HistoryStatus.PENDING.name, dao.getById(pendingId)?.status)
        assertEquals(HistoryStatus.DONE.name, dao.getById(doneId)?.status)
    }

    @Test
    fun deleteByIdAndDeleteAll_doNotDeleteSending() = runBlocking {
        val sendingId = dao.insert(sampleEntity(status = HistoryStatus.SENDING.name))
        val pendingId = dao.insert(sampleEntity(status = HistoryStatus.PENDING.name))

        assertEquals(0, dao.deleteById(sendingId))
        assertEquals(1, dao.deleteAll())
        assertNull(dao.getById(pendingId))
        assertNotNull(dao.getById(sendingId))
    }

    @Test
    fun trimDone_keeps100NewestDoneAndLeavesPending() = runBlocking {
        val doneIds = (1..105).map { idx ->
            dao.insert(
                sampleEntity(
                    createdAt = idx.toLong(),
                    status = HistoryStatus.DONE.name,
                    inputText = "План $idx",
                ),
            )
        }
        val pendingId1 = dao.insert(sampleEntity(createdAt = 1L, status = HistoryStatus.PENDING.name))
        val pendingId2 = dao.insert(sampleEntity(createdAt = 2L, status = HistoryStatus.PENDING.name))

        val deleted = dao.trimDone(100)
        assertEquals(5, deleted)

        val remaining = dao.observeAll().first()
        val remainingDoneIds = remaining.filter { it.status == HistoryStatus.DONE.name }.map { it.id }.toSet()
        val expectedDoneIds = doneIds.drop(5).toSet()
        assertEquals(100, remainingDoneIds.size)
        assertEquals(expectedDoneIds, remainingDoneIds)
        assertNotNull(dao.getById(pendingId1))
        assertNotNull(dao.getById(pendingId2))
    }

    @Test
    fun findUnsent_findsDuplicateAndIgnoresDone() = runBlocking {
        val req = PlanRequestDto("Пари з 09:00", "07:00", "23:00", fatigueLevel = 2)
        val first = repository.savePending("2026-12-08", req)
        val second = repository.savePending("2026-12-08", req)

        assertTrue(first is SavePendingResult.Created)
        val firstId = (first as SavePendingResult.Created).id
        assertEquals(SavePendingResult.AlreadyQueued(firstId), second)

        val found = dao.findUnsent(gson.toJson(req), "2026-12-08")
        assertEquals(firstId, found?.id)

        // Після завершення запису новий такий самий запит не є дублікатом черги
        repository.send(firstId) { PlanCallResult.Success(validResponse()) }
        val third = repository.savePending("2026-12-08", req)
        assertTrue(third is SavePendingResult.Created)
    }

    @Test
    fun send_withFakeCall_updatesStatusForSuccessNetworkAndBackendError() = runBlocking {
        val req = PlanRequestDto("Пари з 09:00", "07:00", "23:00")

        // NetworkError -> ERROR
        val id1 = (repository.savePending("2026-12-08", req) as SavePendingResult.Created).id
        val netOutcome = repository.send(id1) { PlanCallResult.NetworkError }
        assertEquals(SendOutcome.Failed(HistoryRepository.MSG_NETWORK_ERROR), netOutcome)
        val afterNet = dao.getById(id1)
        assertEquals(HistoryStatus.ERROR.name, afterNet?.status)
        assertEquals(HistoryRepository.MSG_NETWORK_ERROR, afterNet?.errorMessage)

        // Повторне надсилання того ж запису з Success -> DONE
        currentTime = 1_700_000_005_000L
        val okOutcome = repository.send(id1) { PlanCallResult.Success(validResponse()) }
        assertEquals(SendOutcome.Done, okOutcome)
        val afterOk = dao.getById(id1)
        assertEquals(HistoryStatus.DONE.name, afterOk?.status)
        assertEquals(2, afterOk?.attempts)
        assertEquals(currentTime, afterOk?.completedAt)
        assertEquals("1 справа · 0 попереджень · мін. енергія 75%", afterOk?.resultSummary)

        // Повторний виклик send для DONE -> AlreadySending
        assertEquals(SendOutcome.AlreadySending, repository.send(id1) { PlanCallResult.NetworkError })

        // BackendError -> ERROR (повідомлення обрізається до 200 символів)
        val id2 = (repository.savePending("2026-12-09", req) as SavePendingResult.Created).id
        val longError = "Помилка ".repeat(40)
        val backendOutcome = repository.send(id2) {
            PlanCallResult.BackendError(message = longError, code = "validation_error")
        }
        val expectedMsg = longError.trim().take(200)
        assertEquals(SendOutcome.Failed(expectedMsg), backendOutcome)
        val afterBackend = dao.getById(id2)
        assertEquals(HistoryStatus.ERROR.name, afterBackend?.status)
        assertEquals(expectedMsg, afterBackend?.errorMessage)
    }

    @Test
    fun saveCompleted_twiceForSameDate_keepsBothRecordsNewestFirst() = runBlocking {
        val firstReq = PlanRequestDto("Пари з 09:00 до 12:00", "07:00", "23:00")
        val secondReq = PlanRequestDto("Робота з 14:00 до 18:00, потім спортзал", "07:00", "23:00")

        currentTime = 1_700_000_001_000L
        val firstId = repository.saveCompleted("2026-12-08", firstReq, validResponse())

        currentTime = 1_700_000_002_000L
        val secondId = repository.saveCompleted("2026-12-08", secondReq, validResponse())

        val records = dao.observeAll().first()
        assertEquals(2, records.size)
        assertEquals(listOf(secondId, firstId), records.map { it.id })
        assertEquals(listOf(secondReq.message, firstReq.message), records.map { it.inputText })
        assertTrue(records.all { it.planDate == "2026-12-08" && it.status == HistoryStatus.DONE.name })
    }

    private fun sampleEntity(
        createdAt: Long = 1000L,
        status: String = HistoryStatus.PENDING.name,
        inputText: String = "Пари з 09:00",
    ) = HistoryRecordEntity(
        createdAt = createdAt,
        planDate = "2026-12-08",
        inputText = inputText,
        requestJson = gson.toJson(PlanRequestDto(inputText, "07:00", "23:00")),
        status = status,
    )

    private fun validResponse() = PlanResponseDto(
        dayStart = "07:00",
        dayEnd = "23:00",
        tasks = listOf(TaskDto("Лекція", "09:00", "10:30", "fixed", "high")),
        warnings = emptyList(),
        energy = listOf(EnergyDto("09:00", 75)),
        advice = "Порада",
        provider = "mock",
        processingMs = 5L,
    )
}
