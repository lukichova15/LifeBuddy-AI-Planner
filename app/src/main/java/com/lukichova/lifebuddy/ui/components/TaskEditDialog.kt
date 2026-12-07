package com.lukichova.lifebuddy.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimeInput
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.lukichova.lifebuddy.model.Load
import com.lukichova.lifebuddy.model.PlanTask
import com.lukichova.lifebuddy.model.hhmm
import com.lukichova.lifebuddy.model.minutesOf
import java.time.LocalTime

/** Діалог редагування або додавання справи. task == null — нова справа. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TaskEditDialog(
    task: PlanTask?,
    onDismiss: () -> Unit,
    onSave: (title: String, start: String, durationMin: Int, load: Load) -> Unit,
    onDelete: (() -> Unit)?,
) {
    val initialStart = task?.let { minutesOf(it.start) } ?: ((LocalTime.now().hour + 1) * 60)
    var title by remember { mutableStateOf(task?.title.orEmpty()) }
    var duration by remember { mutableIntStateOf(task?.durationMin ?: 30) }
    var load by remember { mutableStateOf(task?.load ?: Load.LOW) }
    val timeState = rememberTimePickerState(
        initialHour = (initialStart / 60) % 24,
        initialMinute = initialStart % 60,
        is24Hour = true,
    )

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (task == null) "Нова справа" else "Редагувати справу") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                OutlinedTextField(
                    colors = buddyFieldColors(),
                    value = title,
                    onValueChange = { if (it.length <= 100) title = it },
                    label = { Text("Назва") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Text("Початок", style = MaterialTheme.typography.labelLarge)
                TimeInput(state = timeState)
                Text("Тривалість", style = MaterialTheme.typography.labelLarge)
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    OutlinedButton(onClick = { duration = (duration - 15).coerceAtLeast(5) }) { Text("−15") }
                    Text("$duration хв", style = MaterialTheme.typography.titleMedium)
                    OutlinedButton(onClick = { duration = (duration + 15).coerceAtMost(600) }) { Text("+15") }
                }
                Text("Навантаження", style = MaterialTheme.typography.labelLarge)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Load.entries.forEach { option ->
                        FilterChip(
                            selected = load == option,
                            onClick = { load = option },
                            label = { Text(loadLabel(option)) },
                        )
                    }
                }
                if (onDelete != null) {
                    TextButton(onClick = onDelete) { Text("🗑 Видалити справу", color = MaterialTheme.colorScheme.error) }
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = title.isNotBlank(),
                onClick = { onSave(title.trim(), hhmm(timeState.hour * 60 + timeState.minute), duration, load) },
            ) { Text("Зберегти") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Скасувати") } },
    )
}
