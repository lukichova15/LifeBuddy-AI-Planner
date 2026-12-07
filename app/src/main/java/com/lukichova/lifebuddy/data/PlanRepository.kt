package com.lukichova.lifebuddy.data

import com.google.gson.Gson
import com.google.gson.JsonParseException
import com.google.gson.stream.MalformedJsonException
import com.lukichova.lifebuddy.data.api.ApiClient
import com.lukichova.lifebuddy.data.api.LifeBuddyApi
import com.lukichova.lifebuddy.data.dto.AnalyzeRequestDto
import com.lukichova.lifebuddy.data.dto.EditOutcome
import com.lukichova.lifebuddy.data.dto.EditRequestDto
import com.lukichova.lifebuddy.data.dto.PlanContextDto
import com.lukichova.lifebuddy.data.dto.ErrorDto
import com.lukichova.lifebuddy.data.dto.PlanRequestDto
import com.lukichova.lifebuddy.data.dto.PlanResponseDto
import com.lukichova.lifebuddy.data.dto.toDomainOrNull
import com.lukichova.lifebuddy.data.dto.toDto
import com.lukichova.lifebuddy.data.dto.toOutcomeOrNull
import com.lukichova.lifebuddy.data.history.isCompletePlan
import com.lukichova.lifebuddy.model.EnergyPoint
import com.lukichova.lifebuddy.model.Plan
import com.lukichova.lifebuddy.model.PlanWarning
import com.lukichova.lifebuddy.model.Settings
import com.lukichova.lifebuddy.model.Weather
import kotlinx.coroutines.CancellationException
import retrofit2.HttpException
import java.io.IOException
import java.net.SocketTimeoutException

/** Помилка з текстом, який можна показати користувачу. */
class PlanException(
    val userMessage: String,
    val isNetworkError: Boolean = false,
) : Exception(userMessage)

data class CreatedPlan(
    val plan: Plan,
    val request: PlanRequestDto,
    val response: PlanResponseDto,
)

class PlanRepository(
    private val api: LifeBuddyApi = ApiClient.api,
    private val gson: Gson = Gson(),
) {
    suspend fun createPlan(
        message: String,
        date: String,
        settings: Settings,
        fatigueLevel: Int? = null,
    ): Plan = createPlanWithResponse(message, date, settings, fatigueLevel).plan

    suspend fun createPlanWithResponse(
        message: String,
        date: String,
        settings: Settings,
        fatigueLevel: Int? = null,
        context: PlanContextDto? = null,
    ): CreatedPlan {
        val text = message.trim()
        val request = PlanRequestDto(text, settings.wakeTime, settings.sleepTime, fatigueLevel, context)
        val dto = safeCall { api.createPlan(request) }
        val plan = dto.toDomainOrNull(date, text) ?: throw PlanException(BAD_RESPONSE)
        return CreatedPlan(
            plan = plan.copy(fatigueLevel = fatigueLevel),
            request = request,
            response = dto,
        )
    }

    /** Після ручного редагування: перерахувати поради і прогноз енергії. */
    suspend fun analyze(plan: Plan): Pair<List<PlanWarning>, List<EnergyPoint>> {
        val dto = safeCall {
            api.analyze(
                AnalyzeRequestDto(
                    plan.dayStart,
                    plan.dayEnd,
                    plan.tasks.map { it.toDto() },
                    plan.fatigueLevel,
                )
            )
        }
        val warnings = dto.warnings?.mapNotNull { it?.toDomainOrNull() } ?: throw PlanException(BAD_RESPONSE)
        val energy = dto.energy?.mapNotNull { it?.toDomainOrNull() }.orEmpty()
        return warnings to energy
    }

    /** ЛР6: правка плану через чат. Помилки — ті самі PlanException, що й для /api/plan. */
    suspend fun editPlan(plan: Plan, command: String): EditOutcome {
        val dto = safeCall {
            api.editPlan(
                EditRequestDto(
                    command = command.trim(),
                    dayStart = plan.dayStart,
                    dayEnd = plan.dayEnd,
                    tasks = plan.tasks.map { it.toDto() },
                    fatigueLevel = plan.fatigueLevel,
                )
            )
        }
        return dto.toOutcomeOrNull() ?: throw PlanException(BAD_RESPONSE)
    }

    suspend fun weather(city: String): Weather =
        safeCall { api.weather(city.trim()) }.toDomainOrNull() ?: throw PlanException(BAD_RESPONSE)

    /** Виклик /api/plan з класифікацією результату для збереження в історію або офлайн-чергу. */
    suspend fun requestPlan(request: PlanRequestDto): PlanCallResult = try {
        val dto = api.createPlan(request)
        if (isCompletePlan(dto)) PlanCallResult.Success(dto) else PlanCallResult.InvalidResponse
    } catch (e: CancellationException) {
        throw e
    } catch (e: HttpException) {
        val parsed = parseError(e)
        val message = parsed?.error?.takeIf { it.isNotBlank() } ?: fallbackHttpMessage(e.code())
        PlanCallResult.BackendError(message = message, code = parsed?.code)
    } catch (_: JsonParseException) {
        PlanCallResult.InvalidResponse
    } catch (_: MalformedJsonException) {
        PlanCallResult.InvalidResponse
    } catch (_: IOException) {
        PlanCallResult.NetworkError
    } catch (_: Exception) {
        PlanCallResult.InvalidResponse
    }

    private suspend fun <T> safeCall(block: suspend () -> T): T = try {
        block()
    } catch (e: CancellationException) {
        throw e // скасування корутини не є помилкою
    } catch (e: HttpException) {
        throw PlanException(serverErrorMessage(e))
    } catch (e: JsonParseException) {
        throw PlanException(BAD_RESPONSE)
    } catch (e: MalformedJsonException) {
        throw PlanException(BAD_RESPONSE)
    } catch (e: SocketTimeoutException) {
        throw PlanException("Сервер довго не відповідає. Спробуйте ще раз.", isNetworkError = true)
    } catch (e: IOException) {
        throw PlanException(
            "Не вдалося з'єднатися з сервером. Перевірте, чи запущений backend, і спробуйте ще раз.",
            isNetworkError = true,
        )
    } catch (e: Exception) {
        throw PlanException("Сталася неочікувана помилка. Спробуйте ще раз.")
    }

    /** Сервер повертає {"error": "...", "code": "..."} — показуємо його текст. */
    private fun serverErrorMessage(e: HttpException): String {
        val parsed = parseError(e)
        return parsed?.error?.takeIf { it.isNotBlank() } ?: fallbackHttpMessage(e.code())
    }

    private fun parseError(e: HttpException): ErrorDto? = try {
        e.response()?.errorBody()?.string()?.let { gson.fromJson(it, ErrorDto::class.java) }
    } catch (_: Exception) {
        null
    }

    private fun fallbackHttpMessage(code: Int): String = when (code) {
        404 -> "Не знайдено."
        422 -> "Перевірте введені дані."
        503 -> "Сервіс тимчасово недоступний. Спробуйте ще раз."
        else -> "Помилка сервера ($code). Спробуйте пізніше."
    }

    private companion object {
        const val BAD_RESPONSE = "Сервер повернув некоректну відповідь. Спробуйте ще раз."
    }
}
