package com.lukichova.lifebuddy.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.HorizontalDivider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.text.style.TextOverflow
import com.lukichova.lifebuddy.ui.theme.Paper
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.lukichova.lifebuddy.model.Category
import com.lukichova.lifebuddy.model.Clarification
import com.lukichova.lifebuddy.model.Plan
import com.lukichova.lifebuddy.model.PlanContextInfo
import com.lukichova.lifebuddy.model.PlanTask
import com.lukichova.lifebuddy.model.TRANSPORTS
import com.lukichova.lifebuddy.model.TaskType
import com.lukichova.lifebuddy.model.WarningLevel
import com.lukichova.lifebuddy.ui.AppViewModel
import com.lukichova.lifebuddy.ui.EditState
import com.lukichova.lifebuddy.ui.RequestState
import com.lukichova.lifebuddy.ui.components.BuddyButton
import com.lukichova.lifebuddy.ui.components.BuddyCard
import com.lukichova.lifebuddy.ui.components.BuddyMascot
import com.lukichova.lifebuddy.ui.components.BuddyOutlinedButton
import com.lukichova.lifebuddy.ui.components.BuddySays
import com.lukichova.lifebuddy.ui.components.BuddyTag
import com.lukichova.lifebuddy.ui.components.StatBlock
import com.lukichova.lifebuddy.ui.components.TaskCard
import com.lukichova.lifebuddy.ui.components.TaskEditDialog
import com.lukichova.lifebuddy.ui.components.WarningCard
import com.lukichova.lifebuddy.ui.components.buddyFieldColors
import com.lukichova.lifebuddy.ui.theme.Ink
import com.lukichova.lifebuddy.ui.theme.Lemon
import com.lukichova.lifebuddy.ui.theme.Lilac
import com.lukichova.lifebuddy.ui.theme.Mint
import com.lukichova.lifebuddy.ui.theme.Peach
import com.lukichova.lifebuddy.ui.theme.Rose
import com.lukichova.lifebuddy.ui.theme.Sky

/**
 * Екран «План» (ЛР6, «Бадді»). Порядок — як у розмові:
 * опис дня (коротко) → відповідь Бадді (порада / результат команди) → уточнення → зведення → розклад.
 * Поле «Сказати Бадді» — внизу, як у месенджері.
 */
@Composable
fun PlanScreen(vm: AppViewModel, onOpenEnergy: () -> Unit) {
    val plan = vm.selectedPlan
    val isLoading = vm.planState is RequestState.Loading
    val focusManager = LocalFocusManager.current
    val listState = rememberLazyListState()
    var editing by remember { mutableStateOf<PlanTask?>(null) }
    var adding by remember { mutableStateOf(false) }
    // коли план уже є, опис дня згорнуто в один рядок
    var showInput by rememberSaveable(vm.selectedDate, plan == null) { mutableStateOf(plan == null) }

    // ЛР7 (D43): AI не знайшов справ — знову відкриваємо опис дня, щоб його можна було виправити
    LaunchedEffect(vm.planState) {
        if (vm.planState is RequestState.NoResult) showInput = true
    }

    // відповідь Бадді на команду — у бульбашці нагорі, тож прокручуємо до неї
    LaunchedEffect(vm.editState) {
        if (vm.editState is EditState.Done || vm.editState is EditState.Error) listState.animateScrollToItem(0)
    }

    Box(Modifier.fillMaxSize()) {
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, end = 20.dp, top = 4.dp, bottom = if (plan != null) 96.dp else 24.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            item { DayStrip(vm) }
            item {
                Text(vm.selectedDate.fullLabel(), style = MaterialTheme.typography.headlineSmall,
                    color = MaterialTheme.colorScheme.onBackground)
            }

            // 1. що ти написав
            if (showInput) {
                item {
                    DescribeDayCard(
                        vm = vm,
                        hasPlan = plan != null,
                        isLoading = isLoading,
                        onSubmit = {
                            focusManager.clearFocus()
                            vm.submit()
                            if (plan != null) showInput = false
                        },
                        onCancel = if (plan != null) ({ showInput = false }) else null,
                    )
                }
            } else if (plan != null) {
                item { DescriptionRow(plan.sourceMessage, enabled = !isLoading) { showInput = true } }
            }

            when (val state = vm.planState) {
                RequestState.Loading -> item { LoadingBlock() }
                is RequestState.Error -> item {
                    ErrorBlock(
                        message = state.message,
                        onRetry = vm::retry,
                        onSavePending = if (state.pendingRequest != null) vm::saveErrorAsPending else null,
                    )
                }
                is RequestState.NoResult -> item {
                    NoResultBlock(state.message, planKept = plan != null, onExample = vm::fillExample)
                }
                RequestState.Idle -> Unit
            }
            vm.syncError?.let { message -> item { ErrorBlock(message, onRetry = null) } }

            if (plan == null) {
                if (!isLoading && showInput) item { EmptyHint() }
                return@LazyColumn
            }

            // 2. відповідь Бадді + 3. його питання
            item { BuddyReply(plan, vm.editState, onDismiss = vm::dismissEdit, onRetry = vm::retryEdit) }

            // 4. зведення
            item { DayStats(plan) }
            plan.context?.let { ctx -> item { ContextStrip(ctx) } }
            val top = plan.warnings.firstOrNull { it.level == WarningLevel.CRITICAL }
                ?: plan.warnings.firstOrNull { it.level == WarningLevel.WARNING }
            top?.let { item { WarningCard(it) } }
            if (plan.warnings.size > 1 || plan.energy.isNotEmpty()) {
                item {
                    Text(
                        "Усі поради та прогноз енергії (${plan.warnings.size}) →",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onBackground,
                        modifier = Modifier.clickable(onClick = onOpenEnergy).padding(vertical = 4.dp),
                    )
                }
            }

            // 5. розклад
            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Розклад", style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onBackground, modifier = Modifier.weight(1f))
                    TextButton(onClick = { adding = true }) {
                        Text("➕ Додати", color = MaterialTheme.colorScheme.onBackground)
                    }
                }
            }
            val addresses = plan.context?.trips.orEmpty().filter { !it.address.isNullOrBlank() }
                .associate { it.task to it.address }
            items(displayTasks(plan.tasks), key = { it.task.id }) { item ->
                TaskCard(item.task, address = addresses[item.task.title], travel = item.travel) { editing = item.task }
            }
            item {
                Text("Натисни на справу, щоб змінити її вручну", style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            // 6. що дописати, щоб план був точнішим
            plan.context?.tips?.takeIf { it.isNotEmpty() }?.let { tips -> item { TipsCard(tips) } }
        }

        if (plan != null) {
            ChatBar(
                loading = vm.editState is EditState.Loading,
                enabled = !isLoading,
                onSend = { command ->
                    focusManager.clearFocus()
                    vm.sendEdit(command)
                },
                modifier = Modifier.align(Alignment.BottomCenter).imePadding(),
            )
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

// ---------- стрічка днів ----------

@Composable
private fun DayStrip(vm: AppViewModel) {
    val outline = MaterialTheme.colorScheme.outline
    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(end = 4.dp)) {
        items(nextDays()) { date ->
            val selected = date == vm.selectedDate
            val hasPlan = vm.plans.containsKey(date.toString())
            val shape = RoundedCornerShape(14.dp)
            Column(
                Modifier
                    .width(52.dp)
                    .clip(shape)
                    .background(if (selected) MaterialTheme.colorScheme.outline else MaterialTheme.colorScheme.surface)
                    .border(2.dp, outline, shape)
                    .clickable { vm.selectDate(date) }
                    .padding(vertical = 8.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                val fg = if (selected) MaterialTheme.colorScheme.background else MaterialTheme.colorScheme.onSurface
                Text(date.shortDay(), style = MaterialTheme.typography.labelSmall, color = fg)
                Text("${date.dayOfMonth}", style = MaterialTheme.typography.titleMedium, color = fg)
                Box(
                    Modifier.size(6.dp).clip(RoundedCornerShape(3.dp))
                        .background(if (hasPlan) Lilac else androidx.compose.ui.graphics.Color.Transparent),
                )
            }
        }
    }
}

// ---------- Бадді і зведення ----------

/** Бульбашка Бадді: порада дня або відповідь на останню команду. */
@Composable
private fun BuddyReply(plan: Plan, state: EditState, onDismiss: () -> Unit, onRetry: () -> Unit) {
    val critical = plan.warnings.any { it.level == WarningLevel.CRITICAL }
    val provider = when (plan.provider) {
        "gemini" -> "Gemini"
        "mock" -> "резервний режим (без AI)"
        else -> plan.provider
    }
    val (text, happy) = when (state) {
        EditState.Loading -> "Думаю над твоєю командою…" to true
        is EditState.Done -> (if (state.applied) "✅ " else "🤔 ") + state.message to state.applied
        is EditState.Error -> "⚠️ " + state.message to false
        EditState.Idle -> plan.advice.ifBlank { "План готовий. Не забувай про відпочинок!" } to !critical
    }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        BuddySays(
            text = text,
            happy = happy,
            footer = if (state is EditState.Idle) "День ${plan.dayStart}–${plan.dayEnd} · $provider" else null,
        )
        if (state is EditState.Done || state is EditState.Error) {
            Row(Modifier.padding(start = 70.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                if (state is EditState.Error) {
                    Text("Повторити", style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onBackground,
                        modifier = Modifier.clickable(onClick = onRetry).padding(4.dp))
                }
                Text("Зрозуміло", style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.clickable(onClick = onDismiss).padding(4.dp))
            }
        }
    }
}

/** Опис дня, згорнутий в один рядок. */
@Composable
private fun DescriptionRow(message: String, enabled: Boolean, onEdit: () -> Unit) {
    val shape = RoundedCornerShape(14.dp)
    Row(
        Modifier.fillMaxWidth().clip(shape).background(MaterialTheme.colorScheme.surface)
            .border(2.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.4f), shape)
            .clickable(enabled = enabled, onClick = onEdit).padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text("📝", style = MaterialTheme.typography.bodyMedium)
        Text(message.ifBlank { "Опис дня" }, style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2,
            overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        Text("змінити", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurface)
    }
}

@Composable
private fun DayStats(plan: Plan) {
    val real = plan.tasks.filter { it.category != Category.FREE && it.type != TaskType.REST && it.category != Category.COMMUTE }
    val minEnergy = plan.energy.minOfOrNull { it.level }
    val tips = plan.warnings.size
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
        StatBlock("${real.size}", "справ", Lilac, Modifier.weight(1f))
        StatBlock(minEnergy?.let { "$it%" } ?: "—", "мін. енергія",
            if ((minEnergy ?: 100) < 30) Rose else Mint, Modifier.weight(1f))
        StatBlock("$tips", "поради", Peach, Modifier.weight(1f))
    }
}

// ---------- ЛР6: контекст (дорога, погода) ----------

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ContextStrip(ctx: PlanContextInfo) {
    val how = TRANSPORTS.firstOrNull { it.first == ctx.transport }?.second?.lowercase() ?: ctx.transport
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (ctx.travelTotalMin > 0) {
            val approx = if (ctx.trips.any { it.estimated }) " ≈" else ""
            BuddyTag("🚶 дорога$approx ${formatMinutes(ctx.travelTotalMin)} · $how", Sky)
        }
        ctx.weather?.let { w ->
            val icon = when {
                w.rainProbability >= 50 -> "🌧"
                w.tMax >= 28 -> "☀️"
                else -> "🌤"
            }
            BuddyTag("$icon ${w.description.lowercase()} · до ${w.tMax.toInt()}° · опади ${w.rainProbability}%", Lemon)
        }
    }
}

/** Поради Бадді: що дописати в опис дня, щоб розклад став точнішим (D41 — замість уточнень з варіантами). */
@Composable
private fun TipsCard(tips: List<String>) {
    BuddyCard(Modifier.fillMaxWidth(), background = Lemon, shadow = 3.dp, contentPadding = PaddingValues(14.dp)) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("💡 Щоб розклад був точнішим, допиши Бадді:", style = MaterialTheme.typography.labelLarge, color = Ink)
            tips.forEach { tip ->
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("•", style = MaterialTheme.typography.bodyMedium, color = Ink)
                    Text(tip, style = MaterialTheme.typography.bodySmall, color = Ink)
                }
            }
        }
    }
}

/** Поле «Сказати Бадді» внизу екрана, як у месенджері. */
@Composable
private fun ChatBar(loading: Boolean, enabled: Boolean, onSend: (String) -> Unit, modifier: Modifier = Modifier) {
    var command by rememberSaveable { mutableStateOf("") }
    val canSend = enabled && !loading && command.isNotBlank()
    val send = {
        onSend(command)
        command = ""
    }
    Column(modifier.fillMaxWidth().background(MaterialTheme.colorScheme.background)) {
        HorizontalDivider(thickness = 2.dp, color = MaterialTheme.colorScheme.outline.copy(alpha = 0.15f))
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            BuddyMascot(size = 32.dp)
            OutlinedTextField(
                value = command,
                onValueChange = { if (it.length <= AppViewModel.MAX_COMMAND) command = it },
                modifier = Modifier.weight(1f),
                placeholder = { Text("Сказати Бадді: перенеси зал на вечір", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                enabled = enabled && !loading,
                singleLine = true,
                shape = RoundedCornerShape(22.dp),
                colors = buddyFieldColors(),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                keyboardActions = KeyboardActions(onSend = { if (canSend) send() }),
            )
            if (loading) {
                CircularProgressIndicator(Modifier.size(28.dp), strokeWidth = 3.dp, color = MaterialTheme.colorScheme.outline)
            } else {
                BuddyButton(onClick = send, enabled = canSend) { Text("➤") }
            }
        }
    }
}

// ---------- опис дня ----------

@Composable
private fun DescribeDayCard(
    vm: AppViewModel,
    hasPlan: Boolean,
    isLoading: Boolean,
    onSubmit: () -> Unit,
    onCancel: (() -> Unit)? = null,
) {
    BuddyCard(Modifier.fillMaxWidth()) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(if (hasPlan) "Опис дня (план складу заново)" else "Опиши свій день",
                style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurface)
            OutlinedTextField(
                value = vm.input,
                onValueChange = vm::onInputChange,
                modifier = Modifier.fillMaxWidth(),
                placeholder = { Text("Напр.: пари з 9 до 14 в корпусі на Бандери 12, купити продукти, прибрати кімнату") },
                minLines = 3,
                maxLines = 6,
                enabled = !isLoading,
                shape = RoundedCornerShape(14.dp),
                colors = buddyFieldColors(),
                supportingText = { Text("${vm.input.length} / ${AppViewModel.MAX_LENGTH}") },
            )
            FatigueSelector(selected = vm.fatigueLevel, enabled = !isLoading, onSelect = vm::onFatigueLevelChange)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                BuddyButton(
                    onClick = onSubmit,
                    enabled = vm.input.isNotBlank() && !isLoading,
                    modifier = Modifier.weight(1f),
                ) { Text(if (hasPlan) "✨ Перепланувати" else "✨ Спланувати") }
                if (vm.input.isBlank()) TextButton(onClick = vm::fillExample) {
                    Text("Приклад", color = MaterialTheme.colorScheme.onSurface)
                } else if (onCancel != null) TextButton(onClick = onCancel) {
                    Text("Скасувати", color = MaterialTheme.colorScheme.onSurface)
                }
            }
        }
    }
}

@Composable
private fun FatigueSelector(selected: Int?, enabled: Boolean, onSelect: (Int?) -> Unit) {
    val faces = listOf("😩", "😕", "😐", "🙂", "🤩")
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("Самопочуття (необов'язково)", style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurface)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            (1..5).forEach { level ->
                val isSelected = selected == level
                val shape = RoundedCornerShape(12.dp)
                Column(
                    Modifier
                        .weight(1f)
                        .clip(shape)
                        .background(if (isSelected) Lilac else MaterialTheme.colorScheme.background)
                        .border(2.dp, MaterialTheme.colorScheme.outline.copy(alpha = if (isSelected) 1f else 0.4f), shape)
                        .clickable(enabled = enabled) { onSelect(if (isSelected) null else level) }
                        .padding(vertical = 6.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(faces[level - 1])
                    Text("$level", style = MaterialTheme.typography.labelMedium,
                        color = if (isSelected) Ink else MaterialTheme.colorScheme.onSurface)
                }
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("1 — виснажений", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text("5 — сповнений сил", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

// ---------- порожній стан, завантаження, помилка ----------

@Composable
private fun EmptyHint() {
    Column(Modifier.fillMaxWidth().padding(vertical = 12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        BuddyMascot(size = 96.dp)
        Spacer(Modifier.height(12.dp))
        Text(
            "Привіт! Я Бадді. Опиши день звичайними словами — справи з точним часом, що треба встигнути і де. " +
                "Я розставлю все, додам перерви й дорогу та попереджу, якщо день перевантажений.",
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
        CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 3.dp, color = MaterialTheme.colorScheme.outline)
        Spacer(Modifier.width(12.dp))
        Text("Бадді складає план… це може зайняти кілька секунд", color = MaterialTheme.colorScheme.onBackground)
    }
}

/** ЛР7 (D43): успішна відповідь без придатного результату — це не помилка, тому жовта картка, а не червона. */
@Composable
private fun NoResultBlock(message: String, planKept: Boolean, onExample: () -> Unit) {
    BuddyCard(Modifier.fillMaxWidth(), background = Lemon, shadow = 3.dp) {
        Column {
            Text("🤔 $message", style = MaterialTheme.typography.bodyMedium, color = Ink)
            if (planKept) {
                Spacer(Modifier.height(6.dp))
                Text("Твій попередній план на цей день не змінено.", style = MaterialTheme.typography.bodySmall, color = Ink)
            }
            Spacer(Modifier.height(12.dp))
            BuddyButton(onClick = onExample, container = MaterialTheme.colorScheme.surface) {
                Text("Вставити приклад")
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ErrorBlock(
    message: String,
    onRetry: (() -> Unit)?,
    onSavePending: (() -> Unit)? = null,
) {
    BuddyCard(Modifier.fillMaxWidth(), background = Rose, shadow = 3.dp) {
        Column {
            Text(message, style = MaterialTheme.typography.bodyMedium, color = Ink)
            if (onRetry != null || onSavePending != null) {
                Spacer(Modifier.height(12.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (onRetry != null) BuddyButton(onClick = onRetry, container = MaterialTheme.colorScheme.surface) {
                        Text("Повторити")
                    }
                    if (onSavePending != null) BuddyButton(onClick = onSavePending, container = Lemon) {
                        Text("Зберегти як «Очікує»")
                    }
                }
            }
        }
    }
}

/** Справа для показу: дорога туди й назад згортається в один рядок картки (ЛР6, для простоти розкладу). */
internal data class DisplayTask(val task: PlanTask, val travel: String? = null)

private const val TRAVEL_TO = "Дорога: "
private const val TRAVEL_BACK = "Дорога додому"
private const val HIDE_FREE_SHORTER_MIN = 20

/**
 * «Дорога: X» + справа + «Дорога додому» → одна картка з рядком «🚶 15 хв туди · 15 хв назад · вихід о 07:20».
 * Короткий «Вільний час» (до 20 хв) не показується. Дані плану не змінюються — лише показ.
 */
internal fun displayTasks(tasks: List<PlanTask>): List<DisplayTask> {
    val out = mutableListOf<DisplayTask>()
    var i = 0
    while (i < tasks.size) {
        val t = tasks[i]
        val core = tasks.getOrNull(i + 1)
        val back = tasks.getOrNull(i + 2)
        if (t.category == Category.COMMUTE && t.title.startsWith(TRAVEL_TO) &&
            core != null && core.category != Category.COMMUTE &&
            back != null && back.category == Category.COMMUTE && back.title == TRAVEL_BACK
        ) {
            out += DisplayTask(core, "🚶 ${t.durationMin} хв туди · ${back.durationMin} хв назад · вихід о ${t.start}")
            i += 3
            continue
        }
        if (!(t.category == Category.FREE && t.durationMin < HIDE_FREE_SHORTER_MIN)) out += DisplayTask(t)
        i += 1
    }
    return out
}

internal fun formatMinutes(total: Int): String {
    val h = total / 60
    val m = total % 60
    return when {
        h > 0 && m > 0 -> "$h год $m хв"
        h > 0 -> "$h год"
        else -> "$m хв"
    }
}
