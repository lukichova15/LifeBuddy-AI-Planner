package com.lukichova.lifebuddy.data.dto

import com.google.gson.annotations.SerializedName
import com.lukichova.lifebuddy.model.Load
import com.lukichova.lifebuddy.model.Plan
import com.lukichova.lifebuddy.model.PlanTask
import com.lukichova.lifebuddy.model.TaskType

/** DTO — точна форма JSON з API. Поля відповіді nullable: сервер може повернути щось неочікуване. */
data class PlanRequestDto(
    @SerializedName("message") val message: String,
    // null не відправляється: сервер візьме час підйому/сну з повідомлення або 07:00–23:00
    @SerializedName("day_start") val dayStart: String? = null,
    @SerializedName("day_end") val dayEnd: String? = null,
)

data class PlanResponseDto(
    @SerializedName("day_start") val dayStart: String?,
    @SerializedName("day_end") val dayEnd: String?,
    @SerializedName("tasks") val tasks: List<TaskDto?>?,
    @SerializedName("unscheduled") val unscheduled: List<String?>?,
    @SerializedName("advice") val advice: String?,
    @SerializedName("provider") val provider: String?,
    @SerializedName("processing_ms") val processingMs: Long?,
)

data class TaskDto(
    @SerializedName("title") val title: String?,
    @SerializedName("start") val start: String?,
    @SerializedName("end") val end: String?,
    @SerializedName("type") val type: String?,
    @SerializedName("load") val load: String?,
)

data class ErrorDto(
    @SerializedName("error") val error: String?,
    @SerializedName("code") val code: String?,
)

/** Перетворення JSON → внутрішня модель. null означає, що відповідь не відповідає контракту. */
fun PlanResponseDto.toDomainOrNull(): Plan? {
    val rawTasks = tasks ?: return null
    val mapped = rawTasks.map { it?.toDomainOrNull() ?: return null }
    return Plan(
        dayStart = dayStart.orEmpty(),
        dayEnd = dayEnd.orEmpty(),
        tasks = mapped,
        unscheduled = unscheduled?.filterNotNull().orEmpty(),
        advice = advice.orEmpty(),
        provider = provider ?: "unknown",
        processingMs = processingMs ?: 0,
    )
}

private fun TaskDto.toDomainOrNull(): PlanTask? {
    val taskType = when (type) {
        "fixed" -> TaskType.FIXED
        "flexible" -> TaskType.FLEXIBLE
        "rest" -> TaskType.REST
        else -> return null
    }
    val taskLoad = when (load) {
        "low" -> Load.LOW
        "medium" -> Load.MEDIUM
        "high" -> Load.HIGH
        else -> return null
    }
    return PlanTask(
        title = title ?: return null,
        start = start ?: return null,
        end = end ?: return null,
        type = taskType,
        load = taskLoad,
    )
}
