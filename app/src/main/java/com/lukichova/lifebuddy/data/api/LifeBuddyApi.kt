package com.lukichova.lifebuddy.data.api

import com.lukichova.lifebuddy.data.dto.PlanRequestDto
import com.lukichova.lifebuddy.data.dto.PlanResponseDto
import retrofit2.http.Body
import retrofit2.http.POST

interface LifeBuddyApi {
    @POST("api/plan")
    suspend fun createPlan(@Body request: PlanRequestDto): PlanResponseDto
}
