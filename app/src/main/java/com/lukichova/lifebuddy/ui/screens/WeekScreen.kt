package com.lukichova.lifebuddy.ui.screens

import androidx.compose.foundation.clickable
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
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.lukichova.lifebuddy.model.Load
import com.lukichova.lifebuddy.model.Plan
import com.lukichova.lifebuddy.model.TaskType
import com.lukichova.lifebuddy.model.WarningLevel
import com.lukichova.lifebuddy.ui.AppViewModel
import com.lukichova.lifebuddy.ui.components.BuddyCard
import com.lukichova.lifebuddy.ui.theme.Lilac
import java.time.LocalDate

/** Тиждень: огляд навантаження на 7 днів уперед. */
@Composable
fun WeekScreen(vm: AppViewModel, onOpenDay: () -> Unit) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, top = 16.dp, end = 20.dp, bottom = 20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Text(
                "Навантаження на тиждень. Натисніть на день, щоб відкрити або скласти план.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        items(nextDays()) { date ->
            DayCard(
                date = date,
                plan = vm.plans[date.toString()],
                selected = date == vm.selectedDate,
                onClick = {
                    vm.selectDate(date)
                    onOpenDay()
                },
                onDelete = { vm.deletePlan(date) },
            )
        }
    }
}

@Composable
private fun DayCard(date: LocalDate, plan: Plan?, selected: Boolean, onClick: () -> Unit, onDelete: () -> Unit) {
    BuddyCard(
        Modifier.fillMaxWidth().clickable(onClick = onClick),
        background = if (selected) Lilac else MaterialTheme.colorScheme.surface,
        shadow = if (plan != null) 4.dp else 0.dp,
    ) {
        Column {
            Text(date.fullLabel(), style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(4.dp))
            if (plan == null) {
                Text("Плану ще немає — натисніть, щоб скласти", style = MaterialTheme.typography.bodySmall)
                return@Column
            }
            val tasks = plan.tasks.filter { it.type != TaskType.REST }
            val heavyMin = tasks.filter { it.load == Load.HIGH }.sumOf { it.durationMin }
            val critical = plan.warnings.count { it.level == WarningLevel.CRITICAL }
            val minEnergy = plan.energy.minOfOrNull { it.level }
            Text(
                "${tasks.size} справ · розумова праця ${heavyMin / 60} год ${heavyMin % 60} хв",
                style = MaterialTheme.typography.bodySmall,
            )
            if (minEnergy != null) {
                Spacer(Modifier.height(8.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Мін. енергія $minEnergy%  ", style = MaterialTheme.typography.labelSmall)
                    LinearProgressIndicator(
                        progress = { minEnergy / 100f },
                        color = when {
                            minEnergy < 30 -> Color(0xFFEF5350)
                            minEnergy < 60 -> Color(0xFFFFA726)
                            else -> Color(0xFF66BB6A)
                        },
                        modifier = Modifier.weight(1f),
                    )
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    if (critical > 0) "⛔ Важливих попереджень: $critical" else "✅ День збалансований",
                    style = MaterialTheme.typography.labelMedium,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = onDelete) { Text("🗑") }
            }
        }
    }
}
