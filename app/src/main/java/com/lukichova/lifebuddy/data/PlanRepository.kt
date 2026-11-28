package com.lukichova.lifebuddy.data

import com.google.gson.Gson
import com.google.gson.JsonParseException
import com.google.gson.stream.MalformedJsonException
import com.lukichova.lifebuddy.data.api.LifeBuddyApi
import com.lukichova.lifebuddy.data.dto.ErrorDto
import com.lukichova.lifebuddy.data.dto.PlanRequestDto
import com.lukichova.lifebuddy.data.dto.toDomainOrNull
import com.lukichova.lifebuddy.model.Plan
import kotlinx.coroutines.CancellationException
import retrofit2.HttpException
import java.io.IOException
import java.net.SocketTimeoutException

/** Помилка з текстом, який можна показати користувачу. */
class PlanException(val userMessage: String) : Exception(userMessage)

class PlanRepository(
    private val api: LifeBuddyApi,
    private val gson: Gson = Gson(),
) {
    suspend fun createPlan(message: String): Plan {
        val response = try {
            api.createPlan(PlanRequestDto(message = message.trim()))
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
        return response.toDomainOrNull() ?: throw PlanException(BAD_RESPONSE)
    }

    /** Сервер повертає {"error": "...", "code": "..."} — показуємо його текст. */
    private fun serverErrorMessage(e: HttpException): String {
        val parsed = try {
            e.response()?.errorBody()?.string()?.let { gson.fromJson(it, ErrorDto::class.java) }
        } catch (_: Exception) {
            null
        }
        return parsed?.error?.takeIf { it.isNotBlank() } ?: when (e.code()) {
            422 -> "Перевірте введені дані."
            503 -> "AI-сервіс тимчасово недоступний. Спробуйте ще раз."
            else -> "Помилка сервера (${e.code()}). Спробуйте пізніше."
        }
    }

    private companion object {
        const val BAD_RESPONSE = "Сервер повернув некоректну відповідь. Спробуйте ще раз."
    }
}
