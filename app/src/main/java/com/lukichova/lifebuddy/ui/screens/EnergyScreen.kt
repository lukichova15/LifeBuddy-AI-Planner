package com.lukichova.lifebuddy.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.lukichova.lifebuddy.model.Weather
import com.lukichova.lifebuddy.ui.AppViewModel
import com.lukichova.lifebuddy.ui.WeatherState
import com.lukichova.lifebuddy.ui.components.BuddyCard
import com.lukichova.lifebuddy.ui.components.EnergyChart
import com.lukichova.lifebuddy.ui.theme.Ink
import com.lukichova.lifebuddy.ui.theme.Sky
import com.lukichova.lifebuddy.ui.components.WarningCard
import java.time.LocalDate
import kotlin.math.roundToInt

/** Енергія: прогноз рівня енергії, поради щодо навантаження і погода. */
@Composable
fun EnergyScreen(vm: AppViewModel, onOpenSettings: () -> Unit) {
    val plan = vm.selectedPlan
    LaunchedEffect(vm.settings.city) { vm.loadWeather() }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, top = 16.dp, end = 20.dp, bottom = 20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item { Text(vm.selectedDate.fullLabel(), style = MaterialTheme.typography.titleLarge) }

        item { WeatherBlock(vm.weatherState, vm.selectedDate, onOpenSettings, onRetry = vm::loadWeather) }

        if (plan == null) {
            item {
                Text(
                    "Для цього дня ще немає плану. Складіть його на сторінці «План», і тут з'явиться прогноз енергії та поради.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            return@LazyColumn
        }

        if (plan.energy.size >= 2) {
            item {
                BuddyCard(Modifier.fillMaxWidth()) {
                    Column {
                        Text("🔋 Прогноз енергії", style = MaterialTheme.typography.titleMedium)
                        val low = plan.energy.minBy { it.level }
                        val end = plan.energy.last()
                        Text(
                            "Найнижче — ${low.level}% близько ${low.time}. На кінець дня — ${end.level}%.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(Modifier.height(12.dp))
                        EnergyChart(plan.energy)
                        Spacer(Modifier.height(4.dp))
                        Text(
                            "Оцінка за типом справ: розумова праця знижує енергію, відпочинок і їжа — відновлюють. Це підказка, а не медичний показник.",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }

        item { Text("Поради на день", style = MaterialTheme.typography.titleMedium) }
        if (plan.warnings.isEmpty()) {
            item { Text("✅ Усе збалансовано: є час на їжу, відпочинок і сон.") }
        } else {
            items(plan.warnings) { WarningCard(it) }
        }
    }
}

@Composable
private fun WeatherBlock(state: WeatherState, date: LocalDate, onOpenSettings: () -> Unit, onRetry: () -> Unit) {
    BuddyCard(Modifier.fillMaxWidth(), background = Sky) {
        Column {
            when (state) {
                WeatherState.NoCity -> {
                    Text("🌤 Погода", style = MaterialTheme.typography.titleMedium)
                    Text("Вкажіть місто в налаштуваннях, щоб бачити прогноз і поради щодо погоди.")
                    TextButton(onClick = onOpenSettings) { Text("Відкрити налаштування") }
                }
                WeatherState.Loading -> Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(strokeWidth = 2.dp)
                    Text("  Завантажую погоду…")
                }
                is WeatherState.Error -> {
                    Text("🌤 ${state.message}")
                    TextButton(onClick = onRetry) { Text("Повторити") }
                }
                is WeatherState.Success -> WeatherContent(state.weather, date)
            }
        }
    }
}

@Composable
private fun WeatherContent(weather: Weather, date: LocalDate) {
    val day = weather.days.firstOrNull { it.date == date.toString() }
    Text("🌤 ${weather.city}: зараз ${weather.currentTemp.roundToInt()}°, ${weather.description.lowercase()}",
        style = MaterialTheme.typography.titleMedium)
    if (day != null) {
        Text(
            "${date.dayMonth()}: ${day.tMin.roundToInt()}…${day.tMax.roundToInt()}°, ${day.description.lowercase()}, " +
                "імовірність опадів ${day.rainProbability}%",
            style = MaterialTheme.typography.bodySmall,
        )
    } else {
        Text("Прогноз доступний лише на найближчі 3 дні.", style = MaterialTheme.typography.bodySmall)
    }
    if (weather.tip.isNotBlank()) {
        Spacer(Modifier.height(6.dp))
        Text("💡 ${weather.tip}", style = MaterialTheme.typography.bodyMedium)
    }
}
