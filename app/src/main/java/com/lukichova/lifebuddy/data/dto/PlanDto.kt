package com.lukichova.lifebuddy.data.dto

import com.google.gson.annotations.SerializedName
import com.lukichova.lifebuddy.model.Category
import com.lukichova.lifebuddy.model.EnergyPoint
import com.lukichova.lifebuddy.model.Load
import com.lukichova.lifebuddy.model.Plan
import com.lukichova.lifebuddy.model.PlanTask
import com.lukichova.lifebuddy.model.PlanWarning
import com.lukichova.lifebuddy.model.TaskType
import com.lukichova.lifebuddy.model.Weather
import com.lukichova.lifebuddy.model.WeatherDay
import com.lukichova.lifebuddy.model.WarningLevel
import java.util.UUID

/** DTO — точна форма JSON з API. Поля відповідей nullable: сервер може повернути щось неочікуване. */

data class PlanRequestDto(
    @SerializedName("message") val message: String,
    @SerializedName("fallback_day_start") val fallbackDayStart: String? = null,
    @SerializedName("fallback_day_end") val fallbackDayEnd: String? = null,
    @SerializedName("fatigue_level") val fatigueLevel: Int? = null,
)

data class PlanResponseDto(
    @SerializedName("day_start") val dayStart: String?,
    @SerializedName("day_end") val dayEnd: String?,
    @SerializedName("tasks") val tasks: List<TaskDto?>?,
    @SerializedName("warnings") val warnings: List<WarningDto?>?,
    @SerializedName("energy") val energy: List<EnergyDto?>?,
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
    @SerializedName("category") val category: String? = null,
    @SerializedName("compressed") val compressed: Boolean? = null,
    @SerializedName("original_duration") val originalDuration: Int? = null,
    @SerializedName("overflow") val overflow: Boolean? = null,
)

data class WarningDto(
    @SerializedName("level") val level: String?,
    @SerializedName("text") val text: String?,
)

data class EnergyDto(
    @SerializedName("time") val time: String?,
    @SerializedName("level") val level: Int?,
)

data class AnalyzeRequestDto(
    @SerializedName("day_start") val dayStart: String,
    @SerializedName("day_end") val dayEnd: String,
    @SerializedName("tasks") val tasks: List<TaskDto>,
    @SerializedName("fatigue_level") val fatigueLevel: Int? = null,
)

data class AnalyzeResponseDto(
    @SerializedName("warnings") val warnings: List<WarningDto?>?,
    @SerializedName("energy") val energy: List<EnergyDto?>?,
)

data class WeatherDto(
    @SerializedName("city") val city: String?,
    @SerializedName("current_temp") val currentTemp: Double?,
    @SerializedName("description") val description: String?,
    @SerializedName("days") val days: List<WeatherDayDto?>?,
    @SerializedName("tip") val tip: String?,
)

data class WeatherDayDto(
    @SerializedName("date") val date: String?,
    @SerializedName("t_min") val tMin: Double?,
    @SerializedName("t_max") val tMax: Double?,
    @SerializedName("rain_probability") val rainProbability: Int?,
    @SerializedName("description") val description: String?,
)

data class ErrorDto(
    @SerializedName("error") val error: String?,
    @SerializedName("code") val code: String?,
)

// ---------- JSON → модель (null = відповідь не відповідає контракту) ----------

fun PlanResponseDto.toDomainOrNull(date: String, message: String): Plan? {
    val mappedTasks = (tasks ?: return null).map { it?.toDomainOrNull() ?: return null }
    return Plan(
        date = date,
        dayStart = dayStart ?: return null,
        dayEnd = dayEnd ?: return null,
        tasks = mappedTasks,
        warnings = warnings.orEmpty().mapNotNull { it?.toDomainOrNull() },
        energy = energy.orEmpty().mapNotNull { it?.toDomainOrNull() },
        advice = advice.orEmpty(),
        provider = provider ?: "unknown",
        processingMs = processingMs ?: 0,
        sourceMessage = message,
    )
}

fun TaskDto.toDomainOrNull(): PlanTask? {
    val taskType = enumOrNull<TaskType>(type) ?: return null
    val taskLoad = enumOrNull<Load>(load) ?: return null
    return PlanTask(
        id = UUID.randomUUID().toString(),
        title = title ?: return null,
        start = start ?: return null,
        end = end ?: return null,
        type = taskType,
        load = taskLoad,
        category = enumOrNull<Category>(category) ?: Category.OTHER,
        compressed = compressed ?: false,
        originalDuration = originalDuration,
        overflow = overflow ?: false,
    )
}

fun WarningDto.toDomainOrNull(): PlanWarning? {
    val lvl = enumOrNull<WarningLevel>(level) ?: return null
    return PlanWarning(lvl, text ?: return null)
}

fun EnergyDto.toDomainOrNull(): EnergyPoint? {
    return EnergyPoint(time ?: return null, level ?: return null)
}

fun WeatherDto.toDomainOrNull(): Weather? {
    return Weather(
        city = city ?: return null,
        currentTemp = currentTemp ?: return null,
        description = description.orEmpty(),
        days = days.orEmpty().mapNotNull { d ->
            if (d?.date == null || d.tMin == null || d.tMax == null) null
            else WeatherDay(d.date, d.tMin, d.tMax, d.rainProbability ?: 0, d.description.orEmpty())
        },
        tip = tip.orEmpty(),
    )
}

// ---------- модель → JSON ----------

fun PlanTask.toDto(): TaskDto = TaskDto(
    title = title,
    start = start,
    end = end,
    type = type.name.lowercase(),
    load = load.name.lowercase(),
    category = category.name.lowercase(),
    compressed = compressed,
    originalDuration = originalDuration,
    overflow = overflow,
)

private inline fun <reified T : Enum<T>> enumOrNull(value: String?): T? =
    enumValues<T>().firstOrNull { it.name.equals(value, ignoreCase = true) }
