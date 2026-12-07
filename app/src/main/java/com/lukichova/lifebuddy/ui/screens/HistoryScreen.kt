package com.lukichova.lifebuddy.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.google.gson.Gson
import com.lukichova.lifebuddy.data.dto.PlanResponseDto
import com.lukichova.lifebuddy.data.dto.toDomainOrNull
import com.lukichova.lifebuddy.data.history.HistoryRecordEntity
import com.lukichova.lifebuddy.data.history.HistoryStatus
import com.lukichova.lifebuddy.data.history.inputSummary
import com.lukichova.lifebuddy.data.history.toPlanOrNull
import com.lukichova.lifebuddy.ui.AppViewModel
import com.lukichova.lifebuddy.ui.HistoryState
import com.lukichova.lifebuddy.ui.components.WarningCard
import com.lukichova.lifebuddy.ui.components.BuddyButton
import com.lukichova.lifebuddy.ui.components.BuddyCard
import com.lukichova.lifebuddy.ui.theme.Ink
import com.lukichova.lifebuddy.ui.theme.Lemon
import com.lukichova.lifebuddy.ui.theme.Mint
import com.lukichova.lifebuddy.ui.theme.Rose
import com.lukichova.lifebuddy.ui.theme.Sky
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.ui.draw.clip
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

private val UK_LOCALE = Locale.forLanguageTag("uk-UA")
private val CREATED_FORMATTER = DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm", UK_LOCALE)
private val DETAILS_GSON = Gson()

/** Екран «Історія»: список записів та перегляд деталей. */
@Composable
fun HistoryScreen(vm: AppViewModel, onOpenPlan: () -> Unit = {}) {
    var selectedId by rememberSaveable { mutableStateOf<Long?>(null) }
    val state = vm.historyState
    val records = (state as? HistoryState.Ready)?.records.orEmpty()
    val selectedRecord = selectedId?.let { id -> records.firstOrNull { it.id == id } }

    if (selectedId != null && selectedRecord != null) {
        BackHandler { selectedId = null }
        HistoryDetailsView(
            record = selectedRecord,
            isSending = selectedRecord.id in vm.sendingIds ||
                HistoryStatus.from(selectedRecord.status) == HistoryStatus.SENDING,
            hasExistingPlan = vm.plans.containsKey(selectedRecord.planDate),
            onBack = { selectedId = null },
            onSend = { vm.sendHistoryRecord(selectedRecord.id) },
            onApply = {
                if (vm.applyHistoryRecord(selectedRecord)) {
                    onOpenPlan()
                }
            },
            onDelete = {
                vm.deleteHistoryRecord(selectedRecord.id)
                selectedId = null
            },
        )
        return
    }

    if (selectedId != null && state is HistoryState.Ready) {
        selectedId = null
    }

    HistoryListView(
        state = state,
        sendingIds = vm.sendingIds,
        onSelect = { selectedId = it.id },
        onSend = vm::sendHistoryRecord,
        onClearAll = vm::clearHistory,
    )
}

@Composable
private fun HistoryListView(
    state: HistoryState,
    sendingIds: Set<Long>,
    onSelect: (HistoryRecordEntity) -> Unit,
    onSend: (Long) -> Unit,
    onClearAll: () -> Unit,
) {
    var confirmClear by remember { mutableStateOf(false) }
    val records = (state as? HistoryState.Ready)?.records.orEmpty()

    Column(Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = if (state is HistoryState.Ready) "Записів: ${records.size}" else "",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            TextButton(
                onClick = { confirmClear = true },
                enabled = state is HistoryState.Ready && records.isNotEmpty(),
            ) {
                Text("Очистити")
            }
        }

        when (state) {
            HistoryState.Loading -> {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
            }
            is HistoryState.Ready -> {
                if (state.records.isEmpty()) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(32.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = "Історія порожня. Опиши свій день на вкладці «План» — кожен успішний план з'явиться тут.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center,
                        )
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(start = 16.dp, top = 8.dp, end = 20.dp, bottom = 20.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        items(state.records, key = { it.id }) { record ->
                            val isSending = record.id in sendingIds ||
                                HistoryStatus.from(record.status) == HistoryStatus.SENDING
                            HistoryRecordCard(
                                record = record,
                                isSending = isSending,
                                onClick = { onSelect(record) },
                                onSend = { onSend(record.id) },
                            )
                        }
                    }
                }
            }
        }
    }

    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text("Видалити всю історію?") },
            text = {
                Text("Записів: ${records.size}. Плани днів і нагадування не зміняться. Дію не можна скасувати.")
            },
            dismissButton = {
                TextButton(onClick = { confirmClear = false }) { Text("Скасувати") }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmClear = false
                        onClearAll()
                    },
                ) {
                    Text("Видалити", color = MaterialTheme.colorScheme.error)
                }
            },
        )
    }
}

@Composable
private fun HistoryRecordCard(
    record: HistoryRecordEntity,
    isSending: Boolean,
    onClick: () -> Unit,
    onSend: () -> Unit,
) {
    val status = if (isSending) HistoryStatus.SENDING else HistoryStatus.from(record.status)
    BuddyCard(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
        contentPadding = PaddingValues(0.dp),
        shadow = if (status == HistoryStatus.DONE) 3.dp else 4.dp,
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = formatEpoch(record.createdAt),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                HistoryStatusChip(status = status)
            }
            Text(
                text = "План на: ${formatPlanDate(record.planDate)}",
                style = MaterialTheme.typography.titleSmall,
            )
            Text(
                text = inputSummary(record.inputText),
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (status == HistoryStatus.DONE && !record.resultSummary.isNullOrBlank()) {
                Text(
                    text = record.resultSummary,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }
            if (status == HistoryStatus.ERROR && !record.errorMessage.isNullOrBlank()) {
                Text(
                    text = record.errorMessage,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
            if (status != HistoryStatus.DONE) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                ) {
                    BuddyButton(
                        onClick = onSend,
                        enabled = !isSending && (status == HistoryStatus.PENDING || status == HistoryStatus.ERROR),
                    ) {
                        Text("Надіслати")
                    }
                }
            }
        }
    }
}

@Composable
private fun HistoryDetailsView(
    record: HistoryRecordEntity,
    isSending: Boolean,
    hasExistingPlan: Boolean,
    onBack: () -> Unit,
    onSend: () -> Unit,
    onApply: () -> Unit,
    onDelete: () -> Unit,
) {
    val status = if (isSending) HistoryStatus.SENDING else HistoryStatus.from(record.status)
    var confirmDelete by remember { mutableStateOf(false) }
    var confirmApply by remember { mutableStateOf(false) }
    val parsedResult = remember(record.resultJson, status) {
        if (status == HistoryStatus.DONE) parseSavedPlanResult(record.resultJson) else null
    }
    val canApply = remember(record.resultJson, record.planDate, record.inputText, record.fatigueLevel, status) {
        status == HistoryStatus.DONE && record.toPlanOrNull() != null
    }

    Column(Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            TextButton(onClick = onBack) { Text("← Назад") }
            HistoryStatusChip(status = status)
        }

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, top = 16.dp, end = 20.dp, bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                BuddyCard(Modifier.fillMaxWidth(), contentPadding = PaddingValues(0.dp)) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text("План на: ${formatPlanDate(record.planDate)}", style = MaterialTheme.typography.titleMedium)
                        Text("Створено: ${formatEpoch(record.createdAt)}", style = MaterialTheme.typography.bodySmall)
                        if (record.completedAt != null) {
                            Text(
                                "Результат отримано: ${formatEpoch(record.completedAt)}",
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                        if (record.fatigueLevel != null) {
                            Text(
                                "Самопочуття: ${record.fatigueLevel}/5",
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                        if (status != HistoryStatus.DONE || record.attempts > 1) {
                            Text("Спроб: ${record.attempts}", style = MaterialTheme.typography.bodySmall)
                        }
                        if (status == HistoryStatus.ERROR && !record.errorMessage.isNullOrBlank()) {
                            Spacer(Modifier.height(4.dp))
                            Text(
                                text = record.errorMessage,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error,
                            )
                        }
                    }
                }
            }

            item {
                Text("Твій запит", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(6.dp))
                BuddyCard(Modifier.fillMaxWidth(), contentPadding = PaddingValues(0.dp), shadow = 0.dp) {
                    Text(
                        text = record.inputText,
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(16.dp),
                    )
                }
            }

            if (status == HistoryStatus.DONE) {
                item {
                    Text("Результат", style = MaterialTheme.typography.titleMedium)
                }
                if (parsedResult == null) {
                    item {
                        BuddyCard(Modifier.fillMaxWidth(), background = Rose, contentPadding = PaddingValues(0.dp)) {
                            Text(
                                text = "Не вдалося прочитати збережений результат",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onErrorContainer,
                                modifier = Modifier.padding(16.dp),
                            )
                        }
                    }
                } else {
                    item {
                        BuddyCard(Modifier.fillMaxWidth(), contentPadding = PaddingValues(0.dp)) {
                            Column(
                                modifier = Modifier.padding(16.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                parsedResult.tasks.orEmpty().filterNotNull().forEach { task ->
                                    Row(Modifier.fillMaxWidth()) {
                                        Text(
                                            text = "${task.start.orEmpty()}–${task.end.orEmpty()}",
                                            style = MaterialTheme.typography.bodyMedium,
                                            fontWeight = FontWeight.SemiBold,
                                            modifier = Modifier.width(104.dp),
                                        )
                                        Text(
                                            text = task.title.orEmpty(),
                                            style = MaterialTheme.typography.bodyMedium,
                                            modifier = Modifier.weight(1f),
                                        )
                                    }
                                }
                            }
                        }
                    }

                    val warnings = parsedResult.warnings.orEmpty().mapNotNull { it?.toDomainOrNull() }
                    if (warnings.isNotEmpty()) {
                        items(warnings) { warning ->
                            WarningCard(warning)
                        }
                    }

                    val energyLevels = parsedResult.energy.orEmpty().mapNotNull { it?.level }
                    if (energyLevels.isNotEmpty()) {
                        item {
                            val minEnergy = energyLevels.min()
                            val endEnergy = energyLevels.last()
                            Text(
                                text = "Прогноз енергії: мін. $minEnergy%, на кінець дня $endEnergy%",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }

                item {
                    val savedAt = formatEpoch(record.completedAt ?: record.createdAt)
                    Text(
                        text = "Це збережений результат від $savedAt. Пізніші правки на вкладці «План» сюди не потрапляють.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            if (canApply) {
                item {
                    BuddyButton(
                        onClick = {
                            if (hasExistingPlan) {
                                confirmApply = true
                            } else {
                                onApply()
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text("Застосувати до дня")
                    }
                }
            }

            if (status != HistoryStatus.DONE) {
                item {
                    BuddyButton(
                        onClick = onSend,
                        enabled = !isSending && (status == HistoryStatus.PENDING || status == HistoryStatus.ERROR),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text("Надіслати")
                    }
                }
            }

            if (!isSending && status != HistoryStatus.SENDING) {
                item {
                    OutlinedButton(
                        onClick = { confirmDelete = true },
                        modifier = Modifier.fillMaxWidth(),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
                    ) {
                        Text("Видалити")
                    }
                }
            }
        }
    }

    if (confirmApply) {
        AlertDialog(
            onDismissRequest = { confirmApply = false },
            title = { Text("Замінити план?") },
            text = {
                Text(
                    "На ${formatPlanDate(record.planDate)} вже є план. " +
                        "Замінити його збереженим результатом? Поточні правки буде втрачено.",
                )
            },
            dismissButton = {
                TextButton(onClick = { confirmApply = false }) { Text("Скасувати") }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmApply = false
                        onApply()
                    },
                ) {
                    Text("Замінити")
                }
            },
        )
    }

    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Видалити запис?") },
            text = { Text("Запис буде видалено з історії. План дня і нагадування не зміняться.") },
            dismissButton = {
                TextButton(onClick = { confirmDelete = false }) { Text("Скасувати") }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmDelete = false
                        onDelete()
                    },
                ) {
                    Text("Видалити", color = MaterialTheme.colorScheme.error)
                }
            },
        )
    }
}

@Composable
private fun HistoryStatusChip(status: HistoryStatus) {
    // ЛР6: пастельні статуси з темним текстом і контуром — читаються в обох темах
    val (label, container) = when (status) {
        HistoryStatus.DONE -> "Готово" to Mint
        HistoryStatus.PENDING -> "Очікує" to Lemon
        HistoryStatus.SENDING -> "Надсилається" to Sky
        HistoryStatus.ERROR -> "Помилка" to Rose
    }
    val shape = RoundedCornerShape(10.dp)
    Row(
        modifier = Modifier
            .clip(shape)
            .background(container)
            .border(2.dp, MaterialTheme.colorScheme.outline, shape)
            .padding(horizontal = 8.dp, vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (status == HistoryStatus.SENDING) {
            CircularProgressIndicator(modifier = Modifier.size(12.dp), strokeWidth = 2.dp, color = Ink)
            Spacer(Modifier.width(6.dp))
        }
        Text(label, style = MaterialTheme.typography.labelSmall, color = Ink)
    }
}

private fun formatEpoch(epochMs: Long): String =
    Instant.ofEpochMilli(epochMs).atZone(ZoneId.systemDefault()).format(CREATED_FORMATTER)

internal fun parseSavedPlanResult(
    json: String?,
    gson: Gson = DETAILS_GSON,
): PlanResponseDto? {
    if (json.isNullOrBlank()) return null
    return try {
        val parsed = gson.fromJson(json, PlanResponseDto::class.java) ?: return null
        if (parsed.tasks == null) null else parsed
    } catch (_: Exception) {
        null
    }
}
