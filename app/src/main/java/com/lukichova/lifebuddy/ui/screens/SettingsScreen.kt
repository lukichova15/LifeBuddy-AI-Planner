package com.lukichova.lifebuddy.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.ui.platform.LocalContext
import android.content.Context
import android.content.Intent
import androidx.compose.ui.unit.dp
import com.lukichova.lifebuddy.BuildConfig
import com.lukichova.lifebuddy.model.TRANSPORTS
import com.lukichova.lifebuddy.ui.components.BuddyButton
import com.lukichova.lifebuddy.ui.components.BuddyCard
import com.lukichova.lifebuddy.ui.components.BuddyOutlinedButton
import com.lukichova.lifebuddy.ui.components.buddyFieldColors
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
    var home by remember(current) { mutableStateOf(current.home) }
    var transport by remember(current) { mutableStateOf(current.transport) }
    var saved by remember { mutableStateOf(false) }

    val wakeOk = isValidTime(wake)
    val sleepOk = isValidTime(sleep)
    val orderOk = wakeOk && sleepOk && minutesOf(wake) < minutesOf(sleep)

    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        BuddyCard(Modifier.fillMaxWidth()) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("😴 Режим дня", style = MaterialTheme.typography.titleMedium)
                Text(
                    "Використовується, якщо в описі дня не вказано час підйому чи сну.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    OutlinedTextField(
                    colors = buddyFieldColors(),
                        value = wake, onValueChange = { wake = it.take(5); saved = false },
                        label = { Text("Підйом") }, singleLine = true, isError = !wakeOk,
                        modifier = Modifier.weight(1f),
                    )
                    OutlinedTextField(
                    colors = buddyFieldColors(),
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

        BuddyCard(Modifier.fillMaxWidth()) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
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
                // ЛР7 (D44): відмова в дозволі — пояснення і шлях, як його надати
                if (!vm.notificationsAllowed) {
                    val context = LocalContext.current
                    Text(
                        "🔕 Android не дозволяє LifeBuddy показувати сповіщення, тому нагадування не прийдуть. " +
                            "План працює і без них.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                    BuddyButton(onClick = { openNotificationSettings(context) }) { Text("Відкрити налаштування сповіщень") }
                }
                BuddyOutlinedButton(onClick = vm::sendTestNotification) { Text("Надіслати тестове нагадування") }
                Text(
                    "Якщо сповіщення не з'являється, дозвольте його в налаштуваннях Android для LifeBuddy.",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        BuddyCard(Modifier.fillMaxWidth()) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("🌤 Погода", style = MaterialTheme.typography.titleMedium)
                OutlinedTextField(
                    colors = buddyFieldColors(),
                    value = city, onValueChange = { city = it.take(80); saved = false },
                    label = { Text("Місто") }, placeholder = { Text("Наприклад, Київ") },
                    singleLine = true, modifier = Modifier.fillMaxWidth(),
                )
                Text(
                    "Погода впливає на план: у дощ Бадді закладає більше часу на дорогу, у спеку переносить справи надворі на вечір.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        // ЛР6: дорога в плані
        BuddyCard(Modifier.fillMaxWidth()) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("📍 Дім і дорога", style = MaterialTheme.typography.titleMedium)
                Text(
                    "Бадді сам обирає місце для справ поза домом («спортзал на Сихові», «купити продукти»), пише адресу під справою і рахує дорогу від дому і назад.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedTextField(
                    colors = buddyFieldColors(),
                    value = home, onValueChange = { home = it.take(200); saved = false },
                    label = { Text("Адреса дому") }, placeholder = { Text("Наприклад, вул. Городоцька 15") },
                    singleLine = true, modifier = Modifier.fillMaxWidth(),
                )
                Text("Як ти пересуваєшся:", style = MaterialTheme.typography.bodySmall)
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    TRANSPORTS.forEach { (value, label) ->
                        FilterChip(
                            selected = transport == value,
                            onClick = { transport = value; saved = false },
                            label = { Text(label) },
                        )
                    }
                }
                Text(
                    "Адреси шукаються в OpenStreetMap (Nominatim, OSRM) — назви місць і адреса дому передаються цим сервісам.",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        BuddyButton(
            onClick = {
                vm.updateSettings(
                    current.copy(
                        wakeTime = wake, sleepTime = sleep, remindersEnabled = reminders, reminderMinutes = minutes,
                        city = city.trim(), home = home.trim(), transport = transport,
                    )
                )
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

/** Відкриває системні налаштування сповіщень LifeBuddy (або сторінку застосунку на старих версіях). */
private fun openNotificationSettings(context: Context) {
    val intent = Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS)
        .putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, context.packageName)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    try {
        context.startActivity(intent)
    } catch (_: Exception) {
        val details = Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
            .setData(android.net.Uri.fromParts("package", context.packageName, null))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(details)
    }
}
