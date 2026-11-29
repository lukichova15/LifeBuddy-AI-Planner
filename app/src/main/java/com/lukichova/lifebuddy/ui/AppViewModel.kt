package com.lukichova.lifebuddy.ui

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.lukichova.lifebuddy.data.PlanException
import com.lukichova.lifebuddy.data.PlanRepository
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
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.util.UUID

sealed interface RequestState {
    data object Idle : RequestState
    data object Loading : RequestState
    data class Error(val message: String) : RequestState
}

sealed interface WeatherState {
    data object NoCity : WeatherState
    data object Loading : WeatherState
    data class Success(val weather: Weather) : WeatherState
    data class Error(val message: String) : WeatherState
}

/** Один ViewModel на весь застосунок: плани по датах, налаштування, погода. */
class AppViewModel(app: Application) : AndroidViewModel(app) {
    private val store = LocalStore(app)
    private val repository = PlanRepository()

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

    val selectedPlan: Plan? get() = plans[selectedDate.toString()]

    private var lastMessage: String? = null
    private var planJob: Job? = null

    init {
        Reminders.createChannel(app)
    }

    // ---------- План ----------

    fun selectDate(date: LocalDate) {
        selectedDate = date
        planState = RequestState.Idle
    }

    fun onInputChange(value: String) {
        if (value.length <= MAX_LENGTH) input = value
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
        planJob?.cancel()
        planState = RequestState.Loading
        planJob = viewModelScope.launch {
            planState = try {
                savePlan(repository.createPlan(message, date, settings, level))
                RequestState.Idle
            } catch (e: PlanException) {
                RequestState.Error(e.userMessage)
            }
        }
    }

    fun deletePlan(date: LocalDate) {
        plans = plans - date.toString()
        persist()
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

    fun sendTestNotification() = Reminders.showTest(getApplication())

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
        const val EXAMPLE =
            "Підйом 7:30, сніданок, душ, 20 хв дорога на роботу, робота 10:00-19:00, обід 13:00-14:00, " +
                "дорога додому, приготувати вечерю, відпочити, зробити лабораторну, 23:30 лягти спати"
    }
}
