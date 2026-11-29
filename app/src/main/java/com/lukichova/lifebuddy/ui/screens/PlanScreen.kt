package com.lukichova.lifebuddy.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.lukichova.lifebuddy.model.PlanTask
import com.lukichova.lifebuddy.ui.AppViewModel
import com.lukichova.lifebuddy.ui.RequestState
import com.lukichova.lifebuddy.ui.components.TaskCard
import com.lukichova.lifebuddy.ui.components.TaskEditDialog
import com.lukichova.lifebuddy.ui.components.WarningCard

@Composable
fun PlanScreen(vm: AppViewModel, onOpenEnergy: () -> Unit) {
    val plan = vm.selectedPlan
    val isLoading = vm.planState is RequestState.Loading
    val focusManager = LocalFocusManager.current
    var editing by remember { mutableStateOf<PlanTask?>(null) }
    var adding by remember { mutableStateOf(false) }

    Box(Modifier.fillMaxSize()) {
        LazyColumn(
            modifier = Modifier.fillMaxSize().imePadding(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 96.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // Календарна стрічка на 7 днів
            item {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(nextDays()) { date ->
                        val hasPlan = vm.plans.containsKey(date.toString())
                        FilterChip(
                            selected = date == vm.selectedDate,
                            onClick = { vm.selectDate(date) },
                            label = {
                                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                    Text(date.shortDay(), style = MaterialTheme.typography.labelSmall)
                                    Text("${date.dayOfMonth}", style = MaterialTheme.typography.titleMedium)
                                    Text(if (hasPlan) "•" else " ", color = MaterialTheme.colorScheme.primary)
                                }
                            },
                        )
                    }
                }
            }
            item {
                Text(vm.selectedDate.fullLabel(), style = MaterialTheme.typography.titleLarge)
            }
            item {
                OutlinedTextField(
                    value = vm.input,
                    onValueChange = vm::onInputChange,
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text(if (plan == null) "Опишіть свій день" else "Новий опис дня (план буде замінено)") },
                    placeholder = { Text("Наприклад: пари з 9 до 14, купити продукти, прибрати кімнату") },
                    minLines = 3,
                    maxLines = 6,
                    enabled = !isLoading,
                    supportingText = { Text("${vm.input.length} / ${AppViewModel.MAX_LENGTH}") },
                )
            }
            item {
                FatigueSelector(
                    selected = vm.fatigueLevel,
                    enabled = !isLoading,
                    onSelect = vm::onFatigueLevelChange,
                )
            }
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Button(
                        onClick = {
                            focusManager.clearFocus()
                            vm.submit()
                        },
                        enabled = vm.input.isNotBlank() && !isLoading,
                        modifier = Modifier.weight(1f),
                    ) { Text(if (plan == null) "✨ Спланувати" else "✨ Перепланувати") }
                    if (vm.input.isBlank()) TextButton(onClick = vm::fillExample) { Text("Приклад") }
                }
            }

            when (val state = vm.planState) {
                RequestState.Loading -> item { LoadingBlock() }
                is RequestState.Error -> item { ErrorBlock(state.message, onRetry = vm::retry) }
                RequestState.Idle -> Unit
            }

            vm.syncError?.let { message -> item { ErrorBlock(message, onRetry = null) } }

            if (plan == null) {
                if (vm.planState !is RequestState.Loading) item { EmptyHint() }
            } else {
                item { SummaryCard(plan.advice, plan.provider, plan.processingMs, plan.dayStart, plan.dayEnd) }
                // найважливіші попередження одразу на головній, решта — на сторінці «Енергія»
                val top = plan.warnings.take(2)
                items(top) { WarningCard(it) }
                if (plan.warnings.size > top.size || plan.energy.isNotEmpty()) {
                    item {
                        TextButton(onClick = onOpenEnergy) {
                            Text("Усі поради та прогноз енергії (${plan.warnings.size}) →")
                        }
                    }
                }
                item {
                    Text(
                        "Натисніть на справу, щоб змінити її",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                items(plan.tasks, key = { it.id }) { task -> TaskCard(task) { editing = task } }
            }
        }

        if (plan != null) {
            ExtendedFloatingActionButton(
                onClick = { adding = true },
                modifier = Modifier.align(Alignment.BottomEnd).padding(16.dp),
            ) { Text("➕ Справа") }
        }
    }

    editing?.let { task ->
        TaskEditDialog(
            task = task,
            onDismiss = { editing = null },
            onSave = { title, start, duration, load ->
                vm.saveTask(task, title, start, duration, load)
                editing = null
            },
            onDelete = {
                vm.deleteTask(task)
                editing = null
            },
        )
    }
    if (adding) {
        TaskEditDialog(
            task = null,
            onDismiss = { adding = false },
            onSave = { title, start, duration, load ->
                vm.saveTask(null, title, start, duration, load)
                adding = false
            },
            onDelete = null,
        )
    }
}

@Composable
private fun FatigueSelector(selected: Int?, enabled: Boolean, onSelect: (Int?) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            "Самопочуття (необов'язково)",
            style = MaterialTheme.typography.labelLarge,
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            (1..5).forEach { level ->
                val isSelected = selected == level
                FilterChip(
                    selected = isSelected,
                    onClick = { onSelect(if (isSelected) null else level) },
                    enabled = enabled,
                    modifier = Modifier.weight(1f),
                    label = {
                        Text(
                            "$level",
                            modifier = Modifier.fillMaxWidth(),
                            textAlign = TextAlign.Center,
                        )
                    },
                )
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                "1 — виснажений",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                "5 — сповнений сил",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun SummaryCard(advice: String, provider: String, processingMs: Long, dayStart: String, dayEnd: String) {
    val providerName = when (provider) {
        "gemini" -> "Gemini"
        "mock" -> "резервний режим (без AI)"
        else -> provider
    }
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(16.dp)) {
            Text("💬 $advice", style = MaterialTheme.typography.bodyMedium)
            Spacer(Modifier.height(8.dp))
            Text(
                "День $dayStart–$dayEnd · $providerName · ${"%.1f".format(processingMs / 1000.0)} с",
                style = MaterialTheme.typography.labelSmall,
            )
        }
    }
}

@Composable
private fun EmptyHint() {
    Column(Modifier.fillMaxWidth().padding(vertical = 24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text("🗓", style = MaterialTheme.typography.displaySmall)
        Spacer(Modifier.height(8.dp))
        Text(
            "Опишіть день звичайними словами: справи з точним часом і те, що треба встигнути. " +
                "LifeBuddy розставить усе, додасть перерви й попередить, якщо день перевантажений.",
            style = MaterialTheme.typography.bodyMedium,
            textAlign = TextAlign.Center,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun LoadingBlock() {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 3.dp)
        Spacer(Modifier.width(12.dp))
        Text("Складаю план… це може зайняти кілька секунд")
    }
}

@Composable
fun ErrorBlock(message: String, onRetry: (() -> Unit)?) {
    Card(
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.errorContainer,
            contentColor = MaterialTheme.colorScheme.onErrorContainer,
        ),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(16.dp)) {
            Text(message, style = MaterialTheme.typography.bodyMedium)
            if (onRetry != null) {
                Spacer(Modifier.height(12.dp))
                Button(onClick = onRetry) { Text("Повторити") }
            }
        }
    }
}
