package com.lukichova.lifebuddy.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.lukichova.lifebuddy.data.PlanException
import com.lukichova.lifebuddy.data.PlanRepository
import com.lukichova.lifebuddy.data.api.ApiClient
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

class PlanViewModel(
    private val repository: PlanRepository = PlanRepository(ApiClient.api),
) : ViewModel() {

    private val _state = MutableStateFlow<PlanUiState>(PlanUiState.Idle)
    val state: StateFlow<PlanUiState> = _state.asStateFlow()

    var input by mutableStateOf("")
        private set

    private var lastMessage: String? = null
    private var job: Job? = null

    fun onInputChange(value: String) {
        if (value.length <= MAX_LENGTH) input = value
    }

    fun fillExample() = onInputChange(EXAMPLE)

    fun submit() {
        val message = input.trim()
        // Порожні дані не відправляються взагалі
        if (message.isEmpty() || _state.value is PlanUiState.Loading) return
        load(message)
    }

    fun retry() {
        lastMessage?.let { load(it) }
    }

    private fun load(message: String) {
        lastMessage = message
        job?.cancel()
        _state.value = PlanUiState.Loading
        job = viewModelScope.launch {
            _state.value = try {
                PlanUiState.Success(repository.createPlan(message))
            } catch (e: PlanException) {
                PlanUiState.Error(e.userMessage)
            }
        }
    }

    companion object {
        const val MAX_LENGTH = 1000
        const val EXAMPLE =
            "Завтра пари з 9 до 14. Купити продукти, прибрати кімнату і підготуватись до контрольної"
    }
}
