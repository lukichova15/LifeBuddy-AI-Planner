package com.lukichova.lifebuddy.model

/** Внутрішня модель застосунку — UI працює тільки з нею, а не з JSON. */
enum class TaskType { FIXED, FLEXIBLE, REST }

enum class Load { LOW, MEDIUM, HIGH }

data class PlanTask(
    val title: String,
    val start: String,
    val end: String,
    val type: TaskType,
    val load: Load,
)

data class Plan(
    val dayStart: String,
    val dayEnd: String,
    val tasks: List<PlanTask>,
    val unscheduled: List<String>,
    val advice: String,
    val provider: String,
    val processingMs: Long,
)
