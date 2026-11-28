package com.lukichova.lifebuddy.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.lukichova.lifebuddy.BuildConfig
import com.lukichova.lifebuddy.model.Settings
import com.lukichova.lifebuddy.model.isValidTime
import com.lukichova.lifebuddy.model.minutesOf
import com.lukichova.lifebuddy.ui.AppViewModel

@Composable
fun SettingsScreen(vm: AppViewModel) {
    val current = vm.settings
    var wake by remember(current) { mutableStateOf(current.wakeTime) }
    var sleep by remember(current) { mutableStateOf(current.sleepTime) }
    var reminders by remember(current) { mutableStateOf(current.remindersEnabled) }
    var minutes by remember(current) { mutableStateOf(current.reminderMinutes) }
    var city by remember(current) { mutableStateOf(current.city) }
    var saved by remember { mutableStateOf(false) }

    val wakeOk = isValidTime(wake)
    val sleepOk = isValidTime(sleep)
    val orderOk = wakeOk && sleepOk && minutesOf(wake) < minutesOf(sleep)

    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("😴 Режим дня", style = MaterialTheme.typography.titleMedium)
                Text(
                    "Використовується, якщо в описі дня не вказано час підйому чи сну.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    OutlinedTextField(
                        value = wake, onValueChange = { wake = it.take(5); saved = false },
                        label = { Text("Підйом") }, singleLine = true, isError = !wakeOk,
                        modifier = Modifier.weight(1f),
                    )
                    OutlinedTextField(
                        value = sleep, onValueChange = { sleep = it.take(5); saved = false },
                        label = { Text("Сон") }, singleLine = true, isError = !sleepOk,
                        modifier = Modifier.weight(1f),
                    )
                }
                if (!orderOk) {
                    Text("Формат ГГ:ХХ, підйом раніше за сон", color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall)
                }
            }
        }

        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("🔔 Нагадування", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                    Switch(checked = reminders, onCheckedChange = { reminders = it; saved = false })
                }
                Text("За скільки хвилин до справи:", style = MaterialTheme.typography.bodySmall)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(5, 10, 15, 30).forEach { option ->
                        FilterChip(
                            selected = minutes == option,
                            onClick = { minutes = option; saved = false },
                            enabled = reminders,
                            label = { Text("$option хв") },
                        )
                    }
                }
                OutlinedButton(onClick = vm::sendTestNotification) { Text("Надіслати тестове нагадування") }
                Text(
                    "Якщо сповіщення не з'являється, дозвольте його в налаштуваннях Android для LifeBuddy.",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("🌤 Погода", style = MaterialTheme.typography.titleMedium)
                OutlinedTextField(
                    value = city, onValueChange = { city = it.take(80); saved = false },
                    label = { Text("Місто") }, placeholder = { Text("Наприклад, Київ") },
                    singleLine = true, modifier = Modifier.fillMaxWidth(),
                )
            }
        }

        Button(
            onClick = {
                vm.updateSettings(Settings(wake, sleep, reminders, minutes, city.trim()))
                saved = true
            },
            enabled = orderOk,
            modifier = Modifier.fillMaxWidth(),
        ) { Text(if (saved) "✅ Збережено" else "Зберегти") }

        Text(
            "Сервер: ${BuildConfig.BASE_URL}",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
