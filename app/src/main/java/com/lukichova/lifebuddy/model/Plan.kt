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
    // ЛР6: що змінив контекст (дорога, погода, уточнення). null — план без контексту або збережений до ЛР6.
    val context: PlanContextInfo? = null,
)

// ---------- ЛР6: контекст плану ----------

data class Trip(
    val task: String,
    val place: String,
    val minutes: Int,
    val estimated: Boolean,
    val address: String? = null, // яке місце обрав Бадді — показується під справою
)

data class ContextWeather(val description: String, val tMax: Double, val rainProbability: Int)

data class ClarificationOption(val label: String, val value: String)

data class Clarification(
    val task: String,
    val place: String,
    val reason: String, // ambiguous | not_found | no_home | home_not_found
    val question: String,
    val options: List<ClarificationOption>,
)

data class PlanContextInfo(
    val transport: String,
    val travelTotalMin: Int,
    val trips: List<Trip>,
    val weather: ContextWeather?,
    val clarifications: List<Clarification>,
    val tips: List<String>? = null, // що дописати Бадді, щоб розклад був точнішим (null — план до D41)
)

/** Спосіб пересування: значення API → підпис у налаштуваннях. */
val TRANSPORTS = listOf("walk" to "Пішки", "bike" to "Велосипед", "transit" to "Транспорт", "car" to "Авто")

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
    // ЛР6: дорога в плані
    val home: String = "",
    val transport: String = "walk",
    val places: Map<String, String> = emptyMap(), // запам'ятовані уточнення: «Сільпо» → «lat,lon»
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
