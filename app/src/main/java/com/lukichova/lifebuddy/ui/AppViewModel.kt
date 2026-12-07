package com.lukichova.lifebuddy.ui

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.lukichova.lifebuddy.data.PlanException
import com.lukichova.lifebuddy.data.PlanRepository
import com.lukichova.lifebuddy.data.noTasksMessage
import androidx.core.app.NotificationManagerCompat
import com.lukichova.lifebuddy.data.dto.PlanContextDto
import com.lukichova.lifebuddy.data.dto.PlanRequestDto
import com.lukichova.lifebuddy.data.dto.PlanResponseDto
import com.lukichova.lifebuddy.data.history.HistoryRecordEntity
import com.lukichova.lifebuddy.data.history.HistoryRepository
import com.lukichova.lifebuddy.data.history.HistoryStatus
import com.lukichova.lifebuddy.data.history.LifeBuddyDatabase
import com.lukichova.lifebuddy.data.history.SavePendingResult
import com.lukichova.lifebuddy.data.history.SendOutcome
import com.lukichova.lifebuddy.data.history.isCompletePlan
import com.lukichova.lifebuddy.data.history.toPlanOrNull
import com.lukichova.lifebuddy.data.local.LocalStore
import com.lukichova.lifebuddy.model.Load
import com.lukichova.lifebuddy.model.Plan
import com.lukichova.lifebuddy.model.PlanTask
import com.lukichova.lifebuddy.model.Settings
import com.lukichova.lifebuddy.model.TaskType
import com.lukichova.lifebuddy.model.Weather
import com.lukichova.lifebuddy.model.hhmm
import com.lukichova.lifebuddy.model.minutesOf
import com.lukichova.lifebuddy.notifications.Reminders
import com.lukichova.lifebuddy.ui.screens.formatPlanDate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.util.UUID

data class PendingPlanRequest(
    val planDate: String,
    val request: PlanRequestDto,
)

sealed interface RequestState {
    data object Idle : RequestState
    data object Loading : RequestState
    data class Error(
        val message: String,
        val pendingRequest: PendingPlanRequest? = null,
    ) : RequestState
    /** ЛР7 (D43): запит успішний, але AI не знайшов справ — план дня не змінюється. */
    data class NoResult(val message: String) : RequestState
}

/** ЛР6: стан чату з Бадді (правки плану командою). */
sealed interface EditState {
    data object Idle : EditState
    data object Loading : EditState
    data class Done(val message: String, val applied: Boolean) : EditState
    data class Error(val message: String) : EditState
}

sealed interface WeatherState {
    data object NoCity : WeatherState
    data object Loading : WeatherState
    data class Success(val weather: Weather) : WeatherState
    data class Error(val message: String) : WeatherState
}

sealed interface HistoryState {
    data object Loading : HistoryState
    data class Ready(val records: List<HistoryRecordEntity>) : HistoryState
}

/** Один ViewModel на весь застосунок: плани по датах, налаштування, погода, історія. */
class AppViewModel(app: Application) : AndroidViewModel(app) {
    private val store = LocalStore(app)
    private val repository = PlanRepository()
    private val historyRepository = HistoryRepository(
        dao = LifeBuddyDatabase.getInstance(app).historyDao(),
    )

    var settings by mutableStateOf(store.loadSettings())
        private set
    var plans by mutableStateOf(store.loadPlans())
        private set
    var selectedDate: LocalDate by mutableStateOf(LocalDate.now())
        private set
    var input by mutableStateOf("")
        private set
    var fatigueLevel by mutableStateOf<Int?>(null)
        private set
    var planState by mutableStateOf<RequestState>(RequestState.Idle)
        private set
    var syncError by mutableStateOf<String?>(null) // не вдалося перерахувати поради після редагування
        private set
    var weatherState by mutableStateOf<WeatherState>(WeatherState.NoCity)
        private set
    var historyState by mutableStateOf<HistoryState>(HistoryState.Loading)
        private set
    var sendingIds by mutableStateOf<Set<Long>>(emptySet())
        private set
    var historyMessage by mutableStateOf<String?>(null)
        private set
    var historyMessageId by mutableStateOf(0)
        private set
    var editState by mutableStateOf<EditState>(EditState.Idle)
        private set
    /** ЛР7 (D44): чи дозволені сповіщення. Оновлюється при поверненні в застосунок (MainActivity.onResume). */
    var notificationsAllowed by mutableStateOf(NotificationManagerCompat.from(app).areNotificationsEnabled())
        private set

    val selectedPlan: Plan? get() = plans[selectedDate.toString()]

    private var lastMessage: String? = null
    private var lastCommand: String? = null
    private var editJob: Job? = null
    private var planJob: Job? = null
    private var savePendingJob: Job? = null
    private var drafts: Map<String, String> = emptyMap()

    init {
        Reminders.createChannel(app)
        viewModelScope.launch {
            try {
                historyRepository.recoverInterrupted()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Помилка відновлення БД не має блокувати запуск застосунку
            }
            historyRepository.observeAll().collect { records ->
                historyState = HistoryState.Ready(records)
                val currentKey = selectedDate.toString()
                if (currentKey !in drafts && planState !is RequestState.Loading) {
                    input = resolveInputForDate(currentKey, drafts, records)
                }
            }
        }
    }

    // ---------- План ----------

    fun selectDate(date: LocalDate) {
        selectedDate = date
        planState = RequestState.Idle
        editState = EditState.Idle
        val records = (historyState as? HistoryState.Ready)?.records.orEmpty()
        input = resolveInputForDate(date.toString(), drafts, records)
    }

    fun onInputChange(value: String) {
        if (value.length <= MAX_LENGTH) {
            input = value
            drafts = drafts + (selectedDate.toString() to value)
        }
    }

    fun onFatigueLevelChange(level: Int?) {
        if (level == null || level in 1..5) fatigueLevel = level
    }

    fun fillExample() = onInputChange(EXAMPLE)

    fun submit() {
        val message = input.trim()
        if (message.isEmpty() || planState is RequestState.Loading) return
        load(message)
    }

    fun retry() {
        lastMessage?.let { load(it) }
    }

    private fun load(message: String) {
        lastMessage = message
        val date = selectedDate.toString()
        val level = fatigueLevel
        val context = buildContext(date)
        val request = PlanRequestDto(message.trim(), settings.wakeTime, settings.sleepTime, level, context)
        planJob?.cancel()
        planState = RequestState.Loading
        editState = EditState.Idle
        planJob = viewModelScope.launch {
            planState = try {
                val created = repository.createPlanWithResponse(message, date, settings, level, context)
                val noTasks = noTasksMessage(created.response)
                if (noTasks != null) {
                    // D43: порожня відповідь AI більше не затирає вже складений план дня
                    RequestState.NoResult(noTasks)
                } else {
                    savePlan(created.plan)
                    if (isCompletePlan(created.response)) {
                        saveToHistorySafely(date, created.request, created.response)
                    }
                    RequestState.Idle
                }
            } catch (e: PlanException) {
                RequestState.Error(
                    message = e.userMessage,
                    pendingRequest = if (e.isNetworkError) PendingPlanRequest(date, request) else null,
                )
            }
        }
    }

    private suspend fun saveToHistorySafely(
        planDate: String,
        request: PlanRequestDto,
        response: PlanResponseDto,
    ) {
        try {
            historyRepository.saveCompleted(planDate, request, response)
            drafts = drafts - planDate
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            showHistoryMessage("Не вдалося зберегти в історію")
        }
    }

    fun saveErrorAsPending() {
        val error = planState as? RequestState.Error ?: return
        val pending = error.pendingRequest ?: return
        if (savePendingJob?.isActive == true) return
        savePendingJob = viewModelScope.launch {
            try {
                when (historyRepository.savePending(pending.planDate, pending.request)) {
                    is SavePendingResult.Created ->
                        showHistoryMessage("Запит збережено в Історії. Надішли його, коли з'явиться зв'язок.")
                    is SavePendingResult.AlreadyQueued ->
                        showHistoryMessage("Такий запит уже чекає в Історії")
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                showHistoryMessage("Не вдалося зберегти в історію")
            }
        }
    }

    fun sendHistoryRecord(id: Long) {
        if (id in sendingIds) return
        sendingIds = sendingIds + id
        viewModelScope.launch {
            try {
                when (val outcome = historyRepository.send(id) { req -> repository.requestPlan(req) }) {
                    SendOutcome.Done -> showHistoryMessage("План отримано. Можеш застосувати його до дня.")
                    is SendOutcome.Failed -> showHistoryMessage(outcome.message)
                    SendOutcome.AlreadySending -> Unit
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                showHistoryMessage(HistoryRepository.MSG_GENERIC_ERROR)
            } finally {
                sendingIds = sendingIds - id
            }
        }
    }

    fun applyHistoryRecord(record: HistoryRecordEntity): Boolean {
        val plan = record.toPlanOrNull()
        if (plan == null) {
            showHistoryMessage("Не вдалося прочитати збережений результат")
            return false
        }
        savePlan(plan)
        syncError = null
        drafts = drafts + (plan.date to record.inputText)
        runCatching { LocalDate.parse(plan.date) }.getOrNull()?.let { date ->
            selectedDate = date
            planState = RequestState.Idle
        }
        if (selectedDate.toString() == plan.date) {
            input = record.inputText
        }
        fatigueLevel = record.fatigueLevel
        showHistoryMessage("План застосовано до ${formatPlanDate(plan.date)}")
        return true
    }

    fun deleteHistoryRecord(id: Long) {
        if (id in sendingIds) return
        viewModelScope.launch {
            try {
                historyRepository.delete(id)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                showHistoryMessage("Не вдалося видалити запис")
            }
        }
    }

    fun clearHistory() {
        viewModelScope.launch {
            try {
                historyRepository.clearAll()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                showHistoryMessage("Не вдалося очистити історію")
            }
        }
    }

    private fun showHistoryMessage(message: String) {
        historyMessage = message
        historyMessageId += 1
    }

    fun consumeHistoryMessage() {
        historyMessage = null
    }

    fun deletePlan(date: LocalDate) {
        plans = plans - date.toString()
        persist()
    }

    // ---------- ЛР6: контекст плану ----------

    /** Контекст надсилається, лише якщо користувач вказав дім або місто — інакше запит як до ЛР6. */
    private fun buildContext(date: String): PlanContextDto? = buildPlanContext(settings, date)

    // ---------- ЛР6: правки плану через чат ----------

    fun sendEdit(command: String) {
        val text = command.trim()
        val plan = selectedPlan ?: return
        if (text.isEmpty() || editState is EditState.Loading || planState is RequestState.Loading) return
        lastCommand = text
        editJob?.cancel()
        editState = EditState.Loading
        editJob = viewModelScope.launch {
            editState = try {
                val outcome = repository.editPlan(plan, text)
                if (outcome.applied) {
                    val current = plans[plan.date] ?: plan
                    savePlan(current.copy(tasks = outcome.tasks, warnings = outcome.warnings, energy = outcome.energy))
                    syncError = null
                }
                EditState.Done(outcome.message, outcome.applied)
            } catch (e: PlanException) {
                EditState.Error(e.userMessage)
            }
        }
    }

    fun retryEdit() {
        lastCommand?.let { sendEdit(it) }
    }

    fun dismissEdit() {
        if (editState !is EditState.Loading) editState = EditState.Idle
    }

    // ---------- Редагування ----------

    fun saveTask(existing: PlanTask?, title: String, start: String, durationMin: Int, load: Load) {
        val plan = selectedPlan ?: return
        val end = hhmm(minutesOf(start) + durationMin)
        val tasks = if (existing == null) {
            plan.tasks + PlanTask(
                id = UUID.randomUUID().toString(), title = title, start = start, end = end,
                type = TaskType.FLEXIBLE, load = load, edited = true,
            )
        } else {
            plan.tasks.map {
                if (it.id == existing.id) it.copy(
                    title = title, start = start, end = end, load = load,
                    compressed = false, originalDuration = null, overflow = false, edited = true,
                ) else it
            }
        }
        updateTasks(plan, tasks)
    }

    fun deleteTask(task: PlanTask) {
        val plan = selectedPlan ?: return
        updateTasks(plan, plan.tasks.filterNot { it.id == task.id })
    }

    private fun updateTasks(plan: Plan, tasks: List<PlanTask>) {
        val sorted = tasks.sortedWith(compareBy<PlanTask>({ it.overflow }, { minutesOf(it.start) }))
        val updated = plan.copy(tasks = sorted)
        savePlan(updated)
        reanalyze(updated)
    }

    private fun reanalyze(plan: Plan) {
        viewModelScope.launch {
            syncError = try {
                val (warnings, energy) = repository.analyze(plan)
                val current = plans[plan.date] ?: return@launch
                plans = plans + (plan.date to current.copy(warnings = warnings, energy = energy))
                persist()
                null
            } catch (e: PlanException) {
                "План збережено, але поради не оновились: ${e.userMessage}"
            }
        }
    }

    private fun savePlan(plan: Plan) {
        plans = plans + (plan.date to plan)
        persist()
    }

    private fun persist() {
        store.savePlans(plans)
        Reminders.reschedule(getApplication(), store, plans.values, settings)
    }

    // ---------- Налаштування ----------

    fun updateSettings(newSettings: Settings) {
        val cityChanged = newSettings.city != settings.city
        settings = newSettings
        store.saveSettings(newSettings)
        Reminders.reschedule(getApplication(), store, plans.values, newSettings)
        if (cityChanged) loadWeather()
    }

    fun sendTestNotification() {
        refreshNotificationPermission()
        if (!notificationsAllowed) {
            showHistoryMessage("Сповіщення вимкнені для LifeBuddy. Натисни «Відкрити налаштування сповіщень» вище.")
            return
        }
        Reminders.showTest(getApplication())
    }

    fun refreshNotificationPermission() {
        notificationsAllowed = NotificationManagerCompat.from(getApplication<Application>()).areNotificationsEnabled()
    }

    /** ЛР7 (D44): користувач відповів на системний запит дозволу. План працює і без нього. */
    fun onNotificationPermissionResult(granted: Boolean) {
        refreshNotificationPermission()
        if (!granted) {
            showHistoryMessage("Без дозволу нагадувань не буде, але план працює як завжди. Увімкнути — в Налаштуваннях.")
        }
    }

    // ---------- Погода ----------

    fun loadWeather() {
        val city = settings.city.trim()
        if (city.isEmpty()) {
            weatherState = WeatherState.NoCity
            return
        }
        weatherState = WeatherState.Loading
        viewModelScope.launch {
            weatherState = try {
                WeatherState.Success(repository.weather(city))
            } catch (e: PlanException) {
                WeatherState.Error(e.userMessage)
            }
        }
    }

    companion object {
        const val MAX_LENGTH = 1000
        const val MAX_COMMAND = 300
        const val MAX_PLACES = 20
        const val EXAMPLE =
            "Підйом 7:30, сніданок, душ, 20 хв дорога на роботу, робота 10:00-19:00, обід 13:00-14:00, " +
                "дорога додому, приготувати вечерю, відпочити, зробити лабораторну, 23:30 лягти спати"
    }
}

/** ЛР6: контекст для /api/plan з налаштувань. null — дім і місто не вказані (поведінка як до ЛР6). */
internal fun buildPlanContext(settings: Settings, date: String): PlanContextDto? {
    val home = settings.home.trim()
    val city = settings.city.trim()
    if (home.isEmpty() && city.isEmpty()) return null
    return PlanContextDto(
        home = home.ifEmpty { null },
        city = city.ifEmpty { null },
        transport = settings.transport.ifBlank { "walk" },
        date = date,
        places = settings.places.takeIf { it.isNotEmpty() },
    )
}

/**
 * Обирає текст поля вводу для дати:
 * 1) незбережена чернетка з пам'яті;
 * 2) опис останнього успішного (DONE) запису історії для цієї дати;
 * 3) порожній рядок.
 */
internal fun resolveInputForDate(
    date: String,
    drafts: Map<String, String>,
    historyRecords: List<HistoryRecordEntity>,
): String {
    drafts[date]?.let { return it }
    val latestDone = historyRecords
        .filter { it.planDate == date && HistoryStatus.from(it.status) == HistoryStatus.DONE }
        .maxWithOrNull(compareBy<HistoryRecordEntity>({ it.createdAt }, { it.id }))
    return latestDone?.inputText.orEmpty()
}
