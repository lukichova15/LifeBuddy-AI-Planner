package com.lukichova.lifebuddy.ui

import com.lukichova.lifebuddy.model.Plan

sealed interface PlanUiState {
    data object Idle : PlanUiState
    data object Loading : PlanUiState
    data class Success(val plan: Plan) : PlanUiState
    data class Error(val message: String) : PlanUiState
}
