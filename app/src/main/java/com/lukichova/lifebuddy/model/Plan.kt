package com.lukichova.lifebuddy.model

/** Внутрішні моделі застосунку — UI працює тільки з ними, а не з JSON. */
enum class TaskType { FIXED, FLEXIBLE, REST }

enum class Load { LOW, MEDIUM, HIGH }

enum class Category { FOOD, SLEEP, REST, WORK, STUDY, CHORES, COMMUTE, HYGIENE, LEISURE, FREE, OTHER }

enum class WarningLevel { INFO, WARNING, CRITICAL }

data class PlanTask(
    val id: String,
    val title: String,
    val start: String,
    val end: String,
    val type: TaskType,
    val load: Load,
    val category: Category = Category.OTHER,
    val compressed: Boolean = false,
    val originalDuration: Int? = null,
    val overflow: Boolean = false,
    val edited: Boolean = false,
) {
    val durationMin: Int
        get() {
            val d = minutesOf(end) - minutesOf(start)
            return if (d > 0) d else d + 24 * 60
        }
}

data class PlanWarning(val level: WarningLevel, val text: String)

data class EnergyPoint(val time: String, val level: Int)

data class Plan(
    val date: String, // yyyy-MM-dd
    val dayStart: String,
    val dayEnd: String,
    val tasks: List<PlanTask>,
    val warnings: List<PlanWarning>,
    val energy: List<EnergyPoint>,
    val advice: String,
    val provider: String,
    val processingMs: Long,
    val sourceMessage: String = "",
    val fatigueLevel: Int? = null,
)

data class WeatherDay(
    val date: String,
    val tMin: Double,
    val tMax: Double,
    val rainProbability: Int,
    val description: String,
)

data class Weather(
    val city: String,
    val currentTemp: Double,
    val description: String,
    val days: List<WeatherDay>,
    val tip: String,
)

data class Settings(
    val wakeTime: String = "07:00",
    val sleepTime: String = "23:00",
    val remindersEnabled: Boolean = true,
    val reminderMinutes: Int = 5,
    val city: String = "",
)

fun minutesOf(hhmm: String): Int {
    val parts = hhmm.split(":")
    return (parts.getOrNull(0)?.toIntOrNull() ?: 0) * 60 + (parts.getOrNull(1)?.toIntOrNull() ?: 0)
}

fun hhmm(minutes: Int): String {
    val m = ((minutes % 1440) + 1440) % 1440
    return "%02d:%02d".format(m / 60, m % 60)
}

fun isValidTime(text: String): Boolean = Regex("^([01]\\d|2[0-3]):[0-5]\\d$").matches(text)
