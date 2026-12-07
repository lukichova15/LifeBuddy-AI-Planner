package com.lukichova.lifebuddy.data

import com.lukichova.lifebuddy.data.dto.PlanResponseDto

/** Текст на випадок, якщо backend не надіслав власної підказки. */
const val NO_TASKS_DEFAULT =
    "Бадді не знайшов у тексті конкретних справ. Опиши, що треба зробити, наприклад: «пари 9:00–12:00, купити продукти, спортзал»."

/**
 * ЛР7 (D43): backend відповів успішно, але AI не знайшов жодної справи (напр. «привіт, як справи?»).
 * Це не технічна помилка і не план: повертає пояснення для користувача або null, якщо справи є.
 */
fun noTasksMessage(response: PlanResponseDto): String? {
    if (response.tasks.orEmpty().any { it != null }) return null
    return response.advice?.takeIf { it.isNotBlank() } ?: NO_TASKS_DEFAULT
}
