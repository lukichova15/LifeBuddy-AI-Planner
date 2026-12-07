package com.lukichova.lifebuddy.data.history

import com.google.gson.Gson
import com.lukichova.lifebuddy.data.dto.PlanResponseDto
import com.lukichova.lifebuddy.data.dto.toDomainOrNull
import com.lukichova.lifebuddy.model.Plan
import com.lukichova.lifebuddy.model.isValidTime
import com.lukichova.lifebuddy.model.minutesOf
import kotlin.math.abs

private const val INPUT_SUMMARY_MAX_LENGTH = 80
private val WHITESPACE_REGEX = Regex("\\s+")

/** Згортає пробіли й переноси рядків та обрізає до 80 символів з «…». */
fun inputSummary(text: String): String {
    val normalized = text.trim().replace(WHITESPACE_REGEX, " ")
    return if (normalized.length <= INPUT_SUMMARY_MAX_LENGTH) {
        normalized
    } else {
        normalized.take(INPUT_SUMMARY_MAX_LENGTH) + "…"
    }
}

/** Формує короткий опис результату для списку історії. */
fun buildResultSummary(response: PlanResponseDto): String {
    val tasksCount = response.tasks.orEmpty().count { it != null }
    val warningsCount = response.warnings.orEmpty().count { it != null }
    val parts = mutableListOf(
        "$tasksCount ${pluralize(tasksCount, "справа", "справи", "справ")}",
        "$warningsCount ${pluralize(warningsCount, "попередження", "попередження", "попереджень")}",
    )
    val minEnergy = response.energy.orEmpty().mapNotNull { it?.level }.minOrNull()
    if (minEnergy != null) {
        parts += "мін. енергія $minEnergy%"
    }
    return parts.joinToString(" · ")
}

/** Перевіряє, що відповідь /api/plan містить непорожній валідний розклад. */
fun isCompletePlan(response: PlanResponseDto?): Boolean {
    if (response == null) return false
    val tasks = response.tasks ?: return false
    if (tasks.isEmpty()) return false
    return tasks.all { task ->
        task != null &&
            !task.title.isNullOrBlank() &&
            task.start != null &&
            task.end != null &&
            isValidTime(task.start) &&
            isValidTime(task.end) &&
            minutesOf(task.start) < minutesOf(task.end)
    }
}

/** Перетворює збережений DONE-запис історії на модель [Plan] або повертає null при некоректних даних. */
fun HistoryRecordEntity.toPlanOrNull(gson: Gson = Gson()): Plan? {
    if (HistoryStatus.from(status) != HistoryStatus.DONE) return null
    val raw = resultJson
    if (raw.isNullOrBlank()) return null
    return try {
        val dto = gson.fromJson(raw, PlanResponseDto::class.java) ?: return null
        if (!isCompletePlan(dto)) return null
        dto.toDomainOrNull(planDate, inputText)?.copy(fatigueLevel = fatigueLevel)
    } catch (_: Exception) {
        null
    }
}

private fun pluralize(count: Int, one: String, few: String, many: String): String {
    val mod100 = abs(count) % 100
    if (mod100 in 11..14) return many
    return when (abs(count) % 10) {
        1 -> one
        2, 3, 4 -> few
        else -> many
    }
}
