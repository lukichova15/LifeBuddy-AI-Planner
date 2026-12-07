package com.lukichova.lifebuddy.data.dto

import com.google.gson.annotations.SerializedName
import com.lukichova.lifebuddy.model.Category
import com.lukichova.lifebuddy.model.Clarification
import com.lukichova.lifebuddy.model.ClarificationOption
import com.lukichova.lifebuddy.model.ContextWeather
import com.lukichova.lifebuddy.model.PlanContextInfo
import com.lukichova.lifebuddy.model.Trip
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
    // ЛР6: необов'язково; Gson не пише null-поля, тож без контексту запит такий самий, як раніше
    @SerializedName("context") val context: PlanContextDto? = null,
)

data class PlanContextDto(
    @SerializedName("home") val home: String? = null,
    @SerializedName("city") val city: String? = null,
    @SerializedName("transport") val transport: String = "walk",
    @SerializedName("date") val date: String? = null,
    @SerializedName("places") val places: Map<String, String>? = null,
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
    @SerializedName("context") val context: ContextResponseDto? = null, // ЛР6
)

// ---------- ЛР6: контекст у відповіді ----------

data class ContextResponseDto(
    @SerializedName("transport") val transport: String?,
    @SerializedName("travel_total_min") val travelTotalMin: Int?,
    @SerializedName("trips") val trips: List<TripDto?>?,
    @SerializedName("weather") val weather: ContextWeatherDto?,
    @SerializedName("clarifications") val clarifications: List<ClarificationDto?>?,
    @SerializedName("tips") val tips: List<String?>? = null,
)

data class TripDto(
    @SerializedName("task") val task: String?,
    @SerializedName("place") val place: String?,
    @SerializedName("minutes") val minutes: Int?,
    @SerializedName("source") val source: String?,
    @SerializedName("address") val address: String? = null,
)

data class ContextWeatherDto(
    @SerializedName("description") val description: String?,
    @SerializedName("t_max") val tMax: Double?,
    @SerializedName("rain_probability") val rainProbability: Int?,
)

data class ClarificationDto(
    @SerializedName("task") val task: String?,
    @SerializedName("place") val place: String?,
    @SerializedName("reason") val reason: String?,
    @SerializedName("question") val question: String?,
    @SerializedName("options") val options: List<ClarificationOptionDto?>?,
)

data class ClarificationOptionDto(
    @SerializedName("label") val label: String?,
    @SerializedName("value") val value: String?,
)

// ---------- ЛР6: правки плану через чат ----------

data class EditRequestDto(
    @SerializedName("command") val command: String,
    @SerializedName("day_start") val dayStart: String,
    @SerializedName("day_end") val dayEnd: String,
    @SerializedName("tasks") val tasks: List<TaskDto>,
    @SerializedName("fatigue_level") val fatigueLevel: Int? = null,
)

data class EditResponseDto(
    @SerializedName("applied") val applied: Boolean?,
    @SerializedName("message") val message: String?,
    @SerializedName("changes") val changes: List<String?>?,
    @SerializedName("tasks") val tasks: List<TaskDto?>?,
    @SerializedName("warnings") val warnings: List<WarningDto?>?,
    @SerializedName("energy") val energy: List<EnergyDto?>?,
    @SerializedName("provider") val provider: String?,
)

/** Результат правки для UI. applied = false — план не змінено, message пояснює чому. */
data class EditOutcome(
    val applied: Boolean,
    val message: String,
    val tasks: List<PlanTask>,
    val warnings: List<PlanWarning>,
    val energy: List<EnergyPoint>,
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
        context = context?.toDomain(),
    )
}

/** Контекст — допоміжна інформація: некоректні елементи пропускаються, а не ламають план. */
fun ContextResponseDto.toDomain(): PlanContextInfo = PlanContextInfo(
    transport = transport ?: "walk",
    travelTotalMin = travelTotalMin ?: 0,
    trips = trips.orEmpty().mapNotNull { t ->
        if (t?.task == null || t.place == null || t.minutes == null) null
        else Trip(t.task, t.place, t.minutes, estimated = t.source != "osrm", // estimate | average — приблизно
            address = t.address?.takeIf { it.isNotBlank() })
    },
    weather = weather?.let { w ->
        if (w.description == null || w.tMax == null) null
        else ContextWeather(w.description, w.tMax, w.rainProbability ?: 0)
    },
    clarifications = clarifications.orEmpty().mapNotNull { c ->
        if (c?.question == null || c.place == null) null
        else Clarification(
            task = c.task.orEmpty(),
            place = c.place,
            reason = c.reason.orEmpty(),
            question = c.question,
            options = c.options.orEmpty().mapNotNull { o ->
                if (o?.label == null || o.value == null) null else ClarificationOption(o.label, o.value)
            },
        )
    },
    tips = tips.orEmpty().filterNotNull().filter { it.isNotBlank() },
)

/** null — відповідь не відповідає контракту (як і для /api/plan). */
fun EditResponseDto.toOutcomeOrNull(): EditOutcome? {
    val mapped = (tasks ?: return null).map { it?.toDomainOrNull() ?: return null }
    return EditOutcome(
        applied = applied ?: return null,
        message = message.orEmpty(),
        tasks = mapped,
        warnings = warnings.orEmpty().mapNotNull { it?.toDomainOrNull() },
        energy = energy.orEmpty().mapNotNull { it?.toDomainOrNull() },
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
