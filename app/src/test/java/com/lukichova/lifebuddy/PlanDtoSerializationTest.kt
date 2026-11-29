package com.lukichova.lifebuddy

import com.google.gson.Gson
import com.google.gson.JsonParser
import com.lukichova.lifebuddy.data.dto.AnalyzeRequestDto
import com.lukichova.lifebuddy.data.dto.PlanRequestDto
import com.lukichova.lifebuddy.data.dto.TaskDto
import com.lukichova.lifebuddy.model.Plan
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlanDtoSerializationTest {
    private val gson = Gson()

    @Test
    fun planRequestDto_serializesFatigueLevel_whenProvided() {
        val dto = PlanRequestDto(
            message = "Пари з 09:00 до 12:00",
            fallbackDayStart = "07:00",
            fallbackDayEnd = "23:00",
            fatigueLevel = 2,
        )

        val json = JsonParser.parseString(gson.toJson(dto)).asJsonObject

        assertEquals("Пари з 09:00 до 12:00", json.get("message").asString)
        assertEquals("07:00", json.get("fallback_day_start").asString)
        assertEquals("23:00", json.get("fallback_day_end").asString)
        assertTrue(json.has("fatigue_level"))
        assertEquals(2, json.get("fatigue_level").asInt)
    }

    @Test
    fun planRequestDto_omitsFatigueLevel_whenNull() {
        val dto = PlanRequestDto(
            message = "Пари з 09:00 до 12:00",
            fallbackDayStart = "07:00",
            fallbackDayEnd = "23:00",
            fatigueLevel = null,
        )

        val json = JsonParser.parseString(gson.toJson(dto)).asJsonObject

        assertEquals("Пари з 09:00 до 12:00", json.get("message").asString)
        assertFalse(json.has("fatigue_level"))
    }

    @Test
    fun analyzeRequestDto_serializesFatigueLevel_whenProvided() {
        val dto = AnalyzeRequestDto(
            dayStart = "07:00",
            dayEnd = "23:00",
            tasks = listOf(
                TaskDto(
                    title = "Лекція",
                    start = "09:00",
                    end = "11:00",
                    type = "fixed",
                    load = "high",
                )
            ),
            fatigueLevel = 1,
        )

        val json = JsonParser.parseString(gson.toJson(dto)).asJsonObject

        assertEquals("07:00", json.get("day_start").asString)
        assertEquals("23:00", json.get("day_end").asString)
        assertEquals(1, json.getAsJsonArray("tasks").size())
        assertTrue(json.has("fatigue_level"))
        assertEquals(1, json.get("fatigue_level").asInt)
    }

    @Test
    fun analyzeRequestDto_omitsFatigueLevel_whenNull() {
        val dto = AnalyzeRequestDto(
            dayStart = "07:00",
            dayEnd = "23:00",
            tasks = emptyList(),
            fatigueLevel = null,
        )

        val json = JsonParser.parseString(gson.toJson(dto)).asJsonObject

        assertEquals("07:00", json.get("day_start").asString)
        assertEquals("23:00", json.get("day_end").asString)
        assertFalse(json.has("fatigue_level"))
    }

    @Test
    fun plan_deserializesWithoutFatigueLevel_forBackwardCompatibility() {
        val legacyJson = """
            {
              "date": "2026-11-29",
              "dayStart": "07:00",
              "dayEnd": "23:00",
              "tasks": [],
              "warnings": [],
              "energy": [],
              "advice": "Гарний день",
              "provider": "mock",
              "processingMs": 5,
              "sourceMessage": "тест"
            }
        """.trimIndent()

        val plan = gson.fromJson(legacyJson, Plan::class.java)

        assertEquals("2026-11-29", plan.date)
        assertNull(plan.fatigueLevel)
    }
}
