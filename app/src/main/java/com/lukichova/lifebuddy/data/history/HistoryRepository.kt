package com.lukichova.lifebuddy.data.history

import com.google.gson.Gson
import com.lukichova.lifebuddy.data.PlanCallResult
import com.lukichova.lifebuddy.data.dto.PlanRequestDto
import com.lukichova.lifebuddy.data.dto.PlanResponseDto
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext

sealed interface SavePendingResult {
    data class Created(val id: Long) : SavePendingResult
    data class AlreadyQueued(val id: Long) : SavePendingResult
}

sealed interface SendOutcome {
    data object Done : SendOutcome
    data class Failed(val message: String) : SendOutcome
    data object AlreadySending : SendOutcome
}

/** Репозиторій локальної історії запитів та офлайн-черги. */
class HistoryRepository(
    private val dao: HistoryDao,
    private val gson: Gson = Gson(),
    private val now: () -> Long = System::currentTimeMillis,
) {
    fun observeAll(): Flow<List<HistoryRecordEntity>> = dao.observeAll()

    fun observe(id: Long): Flow<HistoryRecordEntity?> = dao.observeById(id)

    suspend fun saveCompleted(
        planDate: String,
        request: PlanRequestDto,
        response: PlanResponseDto,
    ): Long {
        require(isCompletePlan(response)) { "Cannot save incomplete plan as DONE" }
        val timestamp = now()
        val record = HistoryRecordEntity(
            createdAt = timestamp,
            completedAt = timestamp,
            planDate = planDate,
            inputText = request.message,
            fatigueLevel = request.fatigueLevel,
            requestJson = gson.toJson(request),
            status = HistoryStatus.DONE.name,
            resultJson = gson.toJson(response),
            resultSummary = buildResultSummary(response),
            errorMessage = null,
            attempts = 1,
        )
        val id = dao.insert(record)
        dao.trimDone(MAX_DONE_RECORDS)
        return id
    }

    suspend fun savePending(
        planDate: String,
        request: PlanRequestDto,
    ): SavePendingResult {
        val requestJson = gson.toJson(request)
        val existing = dao.findUnsent(requestJson, planDate)
        if (existing != null) return SavePendingResult.AlreadyQueued(existing.id)

        val record = HistoryRecordEntity(
            createdAt = now(),
            completedAt = null,
            planDate = planDate,
            inputText = request.message,
            fatigueLevel = request.fatigueLevel,
            requestJson = requestJson,
            status = HistoryStatus.PENDING.name,
            resultJson = null,
            resultSummary = null,
            errorMessage = null,
            attempts = 0,
        )
        val id = dao.insert(record)
        return SavePendingResult.Created(id)
    }

    suspend fun send(
        id: Long,
        call: suspend (PlanRequestDto) -> PlanCallResult,
    ): SendOutcome {
        if (dao.claimForSending(id) == 0) return SendOutcome.AlreadySending

        return try {
            val record = dao.getById(id) ?: return SendOutcome.AlreadySending
            val request = gson.fromJson(record.requestJson, PlanRequestDto::class.java)
                ?: error("Invalid request_json")

            when (val result = call(request)) {
                is PlanCallResult.Success -> {
                    if (isCompletePlan(result.response)) {
                        val summary = buildResultSummary(result.response)
                        dao.markDone(
                            id = id,
                            resultJson = gson.toJson(result.response),
                            summary = summary,
                            completedAt = now(),
                        )
                        dao.trimDone(MAX_DONE_RECORDS)
                        SendOutcome.Done
                    } else {
                        dao.markError(id, MSG_INVALID_RESPONSE)
                        SendOutcome.Failed(MSG_INVALID_RESPONSE)
                    }
                }
                PlanCallResult.NetworkError -> {
                    dao.markError(id, MSG_NETWORK_ERROR)
                    SendOutcome.Failed(MSG_NETWORK_ERROR)
                }
                is PlanCallResult.BackendError -> {
                    val msg = result.message.trim().ifEmpty { MSG_GENERIC_ERROR }.take(MAX_ERROR_LENGTH)
                    dao.markError(id, msg)
                    SendOutcome.Failed(msg)
                }
                PlanCallResult.InvalidResponse -> {
                    dao.markError(id, MSG_INVALID_RESPONSE)
                    SendOutcome.Failed(MSG_INVALID_RESPONSE)
                }
            }
        } catch (e: CancellationException) {
            withContext(NonCancellable) {
                dao.markError(id, MSG_INTERRUPTED)
            }
            throw e
        } catch (_: Exception) {
            dao.markError(id, MSG_GENERIC_ERROR)
            SendOutcome.Failed(MSG_GENERIC_ERROR)
        }
    }

    suspend fun delete(id: Long): Boolean = dao.deleteById(id) > 0

    suspend fun clearAll(): Int = dao.deleteAll()

    suspend fun recoverInterrupted(): Int = dao.resetInterrupted(MSG_INTERRUPTED)

    companion object {
        const val MAX_DONE_RECORDS = 100
        const val MAX_ERROR_LENGTH = 200
        const val MSG_NETWORK_ERROR = "Немає зв'язку з сервером. Спробуй пізніше."
        const val MSG_INVALID_RESPONSE = "Сервер повернув неповну відповідь. Спробуй ще раз."
        const val MSG_INTERRUPTED = "Надсилання перервано. Спробуй ще раз."
        const val MSG_GENERIC_ERROR = "Не вдалося надіслати запит."
    }
}
