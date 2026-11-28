package com.lukichova.lifebuddy.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.lukichova.lifebuddy.model.Load
import com.lukichova.lifebuddy.model.Plan
import com.lukichova.lifebuddy.model.PlanTask
import com.lukichova.lifebuddy.model.TaskType

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PlanScreen(viewModel: PlanViewModel = viewModel()) {
    val state by viewModel.state.collectAsState()
    val isLoading = state is PlanUiState.Loading
    val focusManager = LocalFocusManager.current

    Scaffold(
        topBar = { CenterAlignedTopAppBar(title = { Text("LifeBuddy") }) },
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .imePadding(),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                OutlinedTextField(
                    value = viewModel.input,
                    onValueChange = viewModel::onInputChange,
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("Що потрібно зробити?") },
                    placeholder = { Text("Наприклад: пари з 9 до 14, купити продукти, прибрати кімнату") },
                    minLines = 3,
                    maxLines = 6,
                    enabled = !isLoading,
                    supportingText = { Text("${viewModel.input.length} / ${PlanViewModel.MAX_LENGTH}") },
                )
            }
            item {
                Button(
                    onClick = {
                        focusManager.clearFocus()
                        viewModel.submit()
                    },
                    enabled = viewModel.input.isNotBlank() && !isLoading,
                    modifier = Modifier.fillMaxWidth(),
                ) { Text("Спланувати день") }
            }

            when (val s = state) {
                PlanUiState.Idle -> item { IdleHint(onExample = viewModel::fillExample) }
                PlanUiState.Loading -> item { LoadingBlock() }
                is PlanUiState.Error -> item { ErrorBlock(s.message, onRetry = viewModel::retry) }
                is PlanUiState.Success -> {
                    item { AdviceCard(s.plan) }
                    items(s.plan.tasks) { task -> TaskCard(task) }
                    if (s.plan.unscheduled.isNotEmpty()) {
                        item { UnscheduledCard(s.plan.unscheduled) }
                    }
                }
            }
        }
    }
}

@Composable
private fun IdleHint(onExample: () -> Unit) {
    Column {
        Text(
            "Опишіть свій день звичайними словами: фіксовані справи з часом і те, що треба встигнути. " +
                "LifeBuddy розставить задачі й додасть перерви.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        TextButton(onClick = onExample) { Text("Підставити приклад") }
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
private fun ErrorBlock(message: String, onRetry: () -> Unit) {
    Card(
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.errorContainer,
            contentColor = MaterialTheme.colorScheme.onErrorContainer,
        ),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(16.dp)) {
            Text(message, style = MaterialTheme.typography.bodyMedium)
            Spacer(Modifier.height(12.dp))
            Button(onClick = onRetry) { Text("Повторити") }
        }
    }
}

@Composable
private fun AdviceCard(plan: Plan) {
    val providerName = when (plan.provider) {
        "gemini" -> "Gemini"
        "mock" -> "Резервний режим (без AI)"
        else -> plan.provider
    }
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(16.dp)) {
            Text(plan.advice, style = MaterialTheme.typography.bodyMedium)
            Spacer(Modifier.height(8.dp))
            val day = if (plan.dayStart.isNotEmpty()) " · день ${plan.dayStart}–${plan.dayEnd}" else ""
            Text(
                "$providerName · ${"%.1f".format(plan.processingMs / 1000.0)} с$day",
                style = MaterialTheme.typography.labelSmall,
            )
        }
    }
}

@Composable
private fun TaskCard(task: PlanTask) {
    val container = when (task.type) {
        TaskType.REST -> MaterialTheme.colorScheme.secondaryContainer
        TaskType.FIXED -> MaterialTheme.colorScheme.surfaceVariant
        TaskType.FLEXIBLE -> MaterialTheme.colorScheme.surface
    }
    Card(
        colors = CardDefaults.cardColors(containerColor = container),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(Modifier.height(IntrinsicSize.Min)) {
            Box(
                Modifier
                    .width(6.dp)
                    .fillMaxHeight()
                    .background(loadColor(task.load)),
            )
            Column(Modifier.padding(12.dp).width(56.dp)) {
                Text(task.start, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                Text(task.end, style = MaterialTheme.typography.bodySmall)
            }
            Column(
                Modifier
                    .padding(vertical = 12.dp)
                    .padding(end = 12.dp)
                    .weight(1f),
            ) {
                Text(task.title, style = MaterialTheme.typography.bodyLarge)
                Text(
                    taskLabel(task),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun UnscheduledCard(titles: List<String>) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp)) {
            Text("Не вмістилося в день", style = MaterialTheme.typography.titleSmall)
            titles.forEach { Text("• $it", style = MaterialTheme.typography.bodyMedium) }
        }
    }
}

private fun loadColor(load: Load): Color = when (load) {
    Load.LOW -> Color(0xFF66BB6A)
    Load.MEDIUM -> Color(0xFFFFA726)
    Load.HIGH -> Color(0xFFEF5350)
}

private fun taskLabel(task: PlanTask): String {
    if (task.type == TaskType.REST) return "Перерва для відновлення"
    val type = if (task.type == TaskType.FIXED) "Фіксована" else "Гнучка"
    val load = when (task.load) {
        Load.LOW -> "легке навантаження"
        Load.MEDIUM -> "середнє навантаження"
        Load.HIGH -> "високе навантаження"
    }
    return "$type · $load"
}
