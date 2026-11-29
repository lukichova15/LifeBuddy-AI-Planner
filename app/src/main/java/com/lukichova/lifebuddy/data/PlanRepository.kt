package com.lukichova.lifebuddy.data

import com.google.gson.Gson
import com.google.gson.JsonParseException
import com.google.gson.stream.MalformedJsonException
import com.lukichova.lifebuddy.data.api.ApiClient
import com.lukichova.lifebuddy.data.api.LifeBuddyApi
import com.lukichova.lifebuddy.data.dto.AnalyzeRequestDto
import com.lukichova.lifebuddy.data.dto.ErrorDto
import com.lukichova.lifebuddy.data.dto.PlanRequestDto
import com.lukichova.lifebuddy.data.dto.toDomainOrNull
import com.lukichova.lifebuddy.data.dto.toDto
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
class PlanException(val userMessage: String) : Exception(userMessage)

class PlanRepository(
    private val api: LifeBuddyApi = ApiClient.api,
    private val gson: Gson = Gson(),
) {
    suspend fun createPlan(
        message: String,
        date: String,
        settings: Settings,
        fatigueLevel: Int? = null,
    ): Plan {
        val text = message.trim()
        val dto = safeCall {
            api.createPlan(PlanRequestDto(text, settings.wakeTime, settings.sleepTime, fatigueLevel))
        }
        val plan = dto.toDomainOrNull(date, text) ?: throw PlanException(BAD_RESPONSE)
        return plan.copy(fatigueLevel = fatigueLevel)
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

    suspend fun weather(city: String): Weather =
        safeCall { api.weather(city.trim()) }.toDomainOrNull() ?: throw PlanException(BAD_RESPONSE)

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
        throw PlanException("Сервер довго не відповідає. Спробуйте ще раз.")
    } catch (e: IOException) {
        throw PlanException("Не вдалося з'єднатися з сервером. Перевірте, чи запущений backend, і спробуйте ще раз.")
    } catch (e: Exception) {
        throw PlanException("Сталася неочікувана помилка. Спробуйте ще раз.")
    }

    /** Сервер повертає {"error": "...", "code": "..."} — показуємо його текст. */
    private fun serverErrorMessage(e: HttpException): String {
        val parsed = try {
            e.response()?.errorBody()?.string()?.let { gson.fromJson(it, ErrorDto::class.java) }
        } catch (_: Exception) {
            null
        }
        return parsed?.error?.takeIf { it.isNotBlank() } ?: when (e.code()) {
            404 -> "Не знайдено."
            422 -> "Перевірте введені дані."
            503 -> "Сервіс тимчасово недоступний. Спробуйте ще раз."
            else -> "Помилка сервера (${e.code()}). Спробуйте пізніше."
        }
    }

    private companion object {
        const val BAD_RESPONSE = "Сервер повернув некоректну відповідь. Спробуйте ще раз."
    }
}
