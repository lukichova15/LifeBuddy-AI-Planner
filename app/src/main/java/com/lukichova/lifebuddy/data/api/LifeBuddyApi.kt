package com.lukichova.lifebuddy.data.api

import com.lukichova.lifebuddy.data.dto.AnalyzeRequestDto
import com.lukichova.lifebuddy.data.dto.AnalyzeResponseDto
import com.lukichova.lifebuddy.data.dto.PlanRequestDto
import com.lukichova.lifebuddy.data.dto.PlanResponseDto
import com.lukichova.lifebuddy.data.dto.WeatherDto
import retrofit2.http.Body
import retrofit2.http.GET
import retrofit2.http.POST
import retrofit2.http.Query

interface LifeBuddyApi {
    @POST("api/plan")
    suspend fun createPlan(@Body request: PlanRequestDto): PlanResponseDto

    @POST("api/analyze")
    suspend fun analyze(@Body request: AnalyzeRequestDto): AnalyzeResponseDto

    @GET("api/weather")
    suspend fun weather(@Query("city") city: String): WeatherDto
}
