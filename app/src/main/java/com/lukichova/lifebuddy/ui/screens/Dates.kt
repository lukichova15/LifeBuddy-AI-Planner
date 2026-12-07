package com.lukichova.lifebuddy.ui.screens

import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

private val UK = Locale.forLanguageTag("uk-UA")
private val FULL = DateTimeFormatter.ofPattern("EEEE, d MMMM", UK)
private val SHORT_DAY = DateTimeFormatter.ofPattern("EE", UK)
private val DAY_MONTH = DateTimeFormatter.ofPattern("d MMMM", UK)
private val SHORT_WEEKDAY_DATE = DateTimeFormatter.ofPattern("EE, dd.MM", UK)

fun LocalDate.fullLabel(): String {
    val today = LocalDate.now()
    val prefix = when (this) {
        today -> "Сьогодні, "
        today.plusDays(1) -> "Завтра, "
        else -> ""
    }
    val text = format(if (prefix.isEmpty()) FULL else DAY_MONTH)
    return prefix + text.replaceFirstChar { it.uppercase() }
}

fun LocalDate.shortDay(): String = format(SHORT_DAY).replaceFirstChar { it.uppercase() }

fun LocalDate.dayMonth(): String = format(DAY_MONTH)

fun nextDays(count: Int = 7): List<LocalDate> = (0 until count).map { LocalDate.now().plusDays(it.toLong()) }

fun formatPlanDate(rawDate: String): String = try {
    LocalDate.parse(rawDate).format(SHORT_WEEKDAY_DATE).replaceFirstChar { it.uppercase() }
} catch (_: Exception) {
    rawDate
}
