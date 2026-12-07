package com.lukichova.lifebuddy

import com.google.gson.JsonSyntaxException
import com.google.gson.stream.MalformedJsonException
import com.lukichova.lifebuddy.data.PlanCallResult
import com.lukichova.lifebuddy.data.PlanException
import com.lukichova.lifebuddy.data.PlanRepository
import com.lukichova.lifebuddy.data.api.LifeBuddyApi
import com.lukichova.lifebuddy.data.dto.AnalyzeRequestDto
import com.lukichova.lifebuddy.data.dto.AnalyzeResponseDto
import com.lukichova.lifebuddy.data.dto.PlanRequestDto
import com.lukichova.lifebuddy.data.dto.PlanResponseDto
import com.lukichova.lifebuddy.data.dto.TaskDto
import com.lukichova.lifebuddy.data.dto.WeatherDto
import com.lukichova.lifebuddy.model.Settings
import com.lukichova.lifebuddy.ui.screens.parseSavedPlanResult
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import retrofit2.HttpException
import retrofit2.Response
import java.io.IOException
import java.net.SocketTimeoutException

class PlanCallResultTest {
    private val sampleRequest = PlanRequestDto(
        message = "Пари з 09:00 до 12:00",
        fallbackDayStart = "07:00",
        fallbackDayEnd = "23:00",
    )

    @Test
    fun requestPlan_ioException_returnsNetworkError() = runBlocking {
        val repo = PlanRepository(api = fakeApi { throw IOException("No connection") })
        assertEquals(PlanCallResult.NetworkError, repo.requestPlan(sampleRequest))
    }

    @Test
    fun requestPlan_socketTimeout_returnsNetworkError() = runBlocking {
        val repo = PlanRepository(api = fakeApi { throw SocketTimeoutException("Timeout") })
        assertEquals(PlanCallResult.NetworkError, repo.requestPlan(sampleRequest))
    }

    @Test
    fun requestPlan_http422WithErrorJson_returnsBackendErrorWithMessage() = runBlocking {
        val body = """{"error":"Опис не може бути порожнім","code":"validation_error"}"""
            .toResponseBody("application/json".toMediaType())
        val exception = HttpException(Response.error<PlanResponseDto>(422, body))
        val repo = PlanRepository(api = fakeApi { throw exception })

        val result = repo.requestPlan(sampleRequest)
        assertEquals(
            PlanCallResult.BackendError(message = "Опис не може бути порожнім", code = "validation_error"),
            result,
        )
    }

    @Test
    fun requestPlan_http503WithErrorJson_returnsBackendError() = runBlocking {
        val body = """{"error":"Сервіс AI тимчасово недоступний","code":"ai_unavailable"}"""
            .toResponseBody("application/json".toMediaType())
        val exception = HttpException(Response.error<PlanResponseDto>(503, body))
        val repo = PlanRepository(api = fakeApi { throw exception })

        val result = repo.requestPlan(sampleRequest)
        assertEquals(
            PlanCallResult.BackendError(message = "Сервіс AI тимчасово недоступний", code = "ai_unavailable"),
            result,
        )
    }

    @Test
    fun requestPlan_invalidJsonExceptions_returnInvalidResponse() = runBlocking {
        val syntaxRepo = PlanRepository(api = fakeApi { throw JsonSyntaxException("bad json") })
        val malformedRepo = PlanRepository(api = fakeApi { throw MalformedJsonException("malformed") })

        assertEquals(PlanCallResult.InvalidResponse, syntaxRepo.requestPlan(sampleRequest))
        assertEquals(PlanCallResult.InvalidResponse, malformedRepo.requestPlan(sampleRequest))
    }

    @Test
    fun requestPlan_incompleteResponse_returnsInvalidResponse() = runBlocking {
        val repo = PlanRepository(
            api = fakeApi {
                PlanResponseDto(
                    dayStart = "07:00",
                    dayEnd = "23:00",
                    tasks = emptyList(),
                    warnings = emptyList(),
                    energy = emptyList(),
                    advice = "",
                    provider = "mock",
                    processingMs = 1L,
                )
            },
        )
        assertEquals(PlanCallResult.InvalidResponse, repo.requestPlan(sampleRequest))
    }

    @Test
    fun requestPlan_validResponse_returnsSuccess() = runBlocking {
        val validDto = PlanResponseDto(
            dayStart = "07:00",
            dayEnd = "23:00",
            tasks = listOf(TaskDto("Лекція", "09:00", "10:30", "fixed", "high")),
            warnings = emptyList(),
            energy = emptyList(),
            advice = "Гарного дня",
            provider = "mock",
            processingMs = 10L,
        )
        val repo = PlanRepository(api = fakeApi { validDto })
        val result = repo.requestPlan(sampleRequest)
        assertTrue(result is PlanCallResult.Success)
        assertEquals(validDto, (result as PlanCallResult.Success).response)
    }

    @Test
    fun createPlanWithResponse_validResponse_returnsPlanAndRawDtos() = runBlocking {
        val validDto = PlanResponseDto(
            dayStart = "07:00",
            dayEnd = "23:00",
            tasks = listOf(TaskDto("Лекція", "09:00", "10:30", "fixed", "high")),
            warnings = emptyList(),
            energy = emptyList(),
            advice = "Гарного дня",
            provider = "mock",
            processingMs = 10L,
        )
        val repo = PlanRepository(api = fakeApi { validDto })
        val created = repo.createPlanWithResponse(
            message = "  Пари з 09:00 до 10:30  ",
            date = "2026-12-08",
            settings = Settings(wakeTime = "07:30", sleepTime = "23:30"),
            fatigueLevel = 2,
        )

        assertEquals("2026-12-08", created.plan.date)
        assertEquals(2, created.plan.fatigueLevel)
        assertEquals("Пари з 09:00 до 10:30", created.request.message)
        assertEquals("07:30", created.request.fallbackDayStart)
        assertEquals(2, created.request.fatigueLevel)
        assertEquals(validDto, created.response)
    }

    @Test
    fun createPlanWithResponse_httpError_throwsPlanException() = runBlocking {
        val body = """{"error":"Невірний запит","code":"validation_error"}"""
            .toResponseBody("application/json".toMediaType())
        val exception = HttpException(Response.error<PlanResponseDto>(422, body))
        val repo = PlanRepository(api = fakeApi { throw exception })

        try {
            repo.createPlanWithResponse("Пари", "2026-12-08", Settings(), null)
            fail("Expected PlanException")
        } catch (e: PlanException) {
            assertEquals("Невірний запит", e.userMessage)
            assertFalse(e.isNetworkError)
        }
    }

    @Test
    fun createPlanWithResponse_ioAndTimeout_setsIsNetworkErrorTrue() = runBlocking {
        val ioRepo = PlanRepository(api = fakeApi { throw IOException("Connection refused") })
        val timeoutRepo = PlanRepository(api = fakeApi { throw SocketTimeoutException("Timeout") })

        try {
            ioRepo.createPlanWithResponse("Пари", "2026-12-08", Settings(), null)
            fail("Expected PlanException")
        } catch (e: PlanException) {
            assertTrue(e.isNetworkError)
        }

        try {
            timeoutRepo.createPlanWithResponse("Пари", "2026-12-08", Settings(), null)
            fail("Expected PlanException")
        } catch (e: PlanException) {
            assertTrue(e.isNetworkError)
        }
    }

    @Test
    fun createPlanWithResponse_invalidJson_setsIsNetworkErrorFalse() = runBlocking {
        val repo = PlanRepository(api = fakeApi { throw JsonSyntaxException("bad json") })
        try {
            repo.createPlanWithResponse("Пари", "2026-12-08", Settings(), null)
            fail("Expected PlanException")
        } catch (e: PlanException) {
            assertFalse(e.isNetworkError)
        }
    }

    @Test
    fun parseSavedPlanResult_handlesValidAndCorruptJsonWithoutCrash() {
        val validJson = """{"day_start":"07:00","day_end":"23:00","tasks":[{"title":"Лекція","start":"09:00","end":"10:00"}]}"""
        assertNotNull(parseSavedPlanResult(validJson))
        assertNull(parseSavedPlanResult("{not-json"))
        assertNull(parseSavedPlanResult("{}"))
        assertNull(parseSavedPlanResult(null))
    }

    private fun fakeApi(onCreatePlan: suspend (PlanRequestDto) -> PlanResponseDto): LifeBuddyApi =
        object : LifeBuddyApi {
            override suspend fun createPlan(request: PlanRequestDto): PlanResponseDto = onCreatePlan(request)
            override suspend fun analyze(request: AnalyzeRequestDto): AnalyzeResponseDto = error("Unused")
            override suspend fun editPlan(request: com.lukichova.lifebuddy.data.dto.EditRequestDto):
                com.lukichova.lifebuddy.data.dto.EditResponseDto = error("Unused") // ЛР6
            override suspend fun weather(city: String): WeatherDto = error("Unused")
        }
}
