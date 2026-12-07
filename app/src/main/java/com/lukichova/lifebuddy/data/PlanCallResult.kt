package com.lukichova.lifebuddy.data

import com.lukichova.lifebuddy.data.dto.PlanResponseDto

/** Результат виклику /api/plan з класифікацією помилок для історії та офлайн-черги. */
sealed interface PlanCallResult {
    data class Success(val response: PlanResponseDto) : PlanCallResult
    data object NetworkError : PlanCallResult
    data class BackendError(val message: String, val code: String?) : PlanCallResult
    data object InvalidResponse : PlanCallResult
}
