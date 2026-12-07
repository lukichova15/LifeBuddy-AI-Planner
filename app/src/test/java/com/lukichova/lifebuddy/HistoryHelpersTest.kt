package com.lukichova.lifebuddy

import com.google.gson.Gson
import com.lukichova.lifebuddy.data.dto.EnergyDto
import com.lukichova.lifebuddy.data.dto.PlanRequestDto
import com.lukichova.lifebuddy.data.dto.PlanResponseDto
import com.lukichova.lifebuddy.data.dto.TaskDto
import com.lukichova.lifebuddy.data.dto.WarningDto
import com.lukichova.lifebuddy.data.history.HistoryRecordEntity
import com.lukichova.lifebuddy.data.history.HistoryStatus
import com.lukichova.lifebuddy.data.history.buildResultSummary
import com.lukichova.lifebuddy.data.history.inputSummary
import com.lukichova.lifebuddy.data.history.isCompletePlan
import com.lukichova.lifebuddy.data.history.toPlanOrNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HistoryHelpersTest {
    private val gson = Gson()

    @Test
    fun inputSummary_shortText_unchanged() {
        val text = "Пари з 09:00 до 13:00, потім обід"
        assertEquals(text, inputSummary(text))
    }

    @Test
    fun inputSummary_exact80Chars_notTruncated() {
        val text = "а".repeat(80)
        assertEquals(text, inputSummary(text))
    }

    @Test
    fun inputSummary_longText_truncatedWithEllipsis() {
        val text = "а".repeat(95)
        assertEquals("а".repeat(80) + "…", inputSummary(text))
    }

    @Test
    fun inputSummary_collapsesNewlinesAndExtraSpaces() {
        val text = "  Пари\n\nз 09:00\t  до   13:00 \r\n потім обід  "
        assertEquals("Пари з 09:00 до 13:00 потім обід", inputSummary(text))
    }

    @Test
    fun buildResultSummary_pluralizesTasksAndWarningsCorrectly() {
        assertEquals(
            "1 справа · 0 попереджень · мін. енергія 65%",
            buildResultSummary(sampleResponse(tasksCount = 1, warningsCount = 0, energy = listOf(80, 65))),
        )
        assertEquals(
            "2 справи · 1 попередження · мін. енергія 40%",
            buildResultSummary(sampleResponse(tasksCount = 2, warningsCount = 1, energy = listOf(40, 70))),
        )
        assertEquals(
            "5 справ · 5 попереджень · мін. енергія 50%",
            buildResultSummary(sampleResponse(tasksCount = 5, warningsCount = 5, energy = listOf(50))),
        )
        assertEquals(
            "11 справ · 11 попереджень · мін. енергія 30%",
            buildResultSummary(sampleResponse(tasksCount = 11, warningsCount = 11, energy = listOf(30))),
        )
        assertEquals(
            "21 справа · 21 попередження · мін. енергія 90%",
            buildResultSummary(sampleResponse(tasksCount = 21, warningsCount = 21, energy = listOf(90))),
        )
    }

    @Test
    fun buildResultSummary_omitsEnergy_whenNoEnergyForecast() {
        assertEquals(
            "2 справи · 1 попередження",
            buildResultSummary(sampleResponse(tasksCount = 2, warningsCount = 1, energy = null)),
        )
        assertEquals(
            "2 справи · 1 попередження",
            buildResultSummary(sampleResponse(tasksCount = 2, warningsCount = 1, energy = emptyList())),
        )
    }

    @Test
    fun isCompletePlan_validResponse_returnsTrue() {
        assertTrue(isCompletePlan(sampleResponse(tasksCount = 1, warningsCount = 0, energy = null)))
    }

    @Test
    fun isCompletePlan_nullResponse_returnsFalse() {
        assertFalse(isCompletePlan(null))
    }

    @Test
    fun isCompletePlan_emptyOrNullTasks_returnsFalse() {
        val emptyTasks = sampleResponse(tasksCount = 0, warningsCount = 0, energy = null)
        val nullTasks = emptyTasks.copy(tasks = null)
        assertFalse(isCompletePlan(emptyTasks))
        assertFalse(isCompletePlan(nullTasks))
    }

    @Test
    fun isCompletePlan_taskWithoutTitle_returnsFalse() {
        val response = sampleResponse(tasksCount = 0, warningsCount = 0, energy = null).copy(
            tasks = listOf(TaskDto(title = "   ", start = "09:00", end = "10:00", type = "fixed", load = "high")),
        )
        assertFalse(isCompletePlan(response))
    }

    @Test
    fun isCompletePlan_endBeforeOrEqualStart_returnsFalse() {
        val reversed = sampleResponse(tasksCount = 0, warningsCount = 0, energy = null).copy(
            tasks = listOf(TaskDto(title = "Лекція", start = "11:00", end = "10:00", type = "fixed", load = "high")),
        )
        val equal = sampleResponse(tasksCount = 0, warningsCount = 0, energy = null).copy(
            tasks = listOf(TaskDto(title = "Лекція", start = "10:00", end = "10:00", type = "fixed", load = "high")),
        )
        assertFalse(isCompletePlan(reversed))
        assertFalse(isCompletePlan(equal))
    }

    @Test
    fun requestJson_roundTrip_preservesRequestWithAndWithoutFatigue() {
        val withFatigue = PlanRequestDto(
            message = "Пари до 13:00",
            fallbackDayStart = "07:00",
            fallbackDayEnd = "23:00",
            fatigueLevel = 2,
        )
        val withoutFatigue = PlanRequestDto(
            message = "Робота з 10:00 до 18:00",
            fallbackDayStart = "08:00",
            fallbackDayEnd = "22:00",
            fatigueLevel = null,
        )

        assertEquals(withFatigue, gson.fromJson(gson.toJson(withFatigue), PlanRequestDto::class.java))
        assertEquals(withoutFatigue, gson.fromJson(gson.toJson(withoutFatigue), PlanRequestDto::class.java))
    }

    @Test
    fun toPlanOrNull_doneRecordWithValidResult_returnsDomainPlan() {
        val response = sampleResponse(tasksCount = 2, warningsCount = 1, energy = listOf(80, 60))
        val record = HistoryRecordEntity(
            id = 7,
            createdAt = 1000L,
            completedAt = 2000L,
            planDate = "2026-12-08",
            inputText = "Пари з 09:00",
            fatigueLevel = 3,
            requestJson = "{}",
            status = HistoryStatus.DONE.name,
            resultJson = gson.toJson(response),
            resultSummary = "2 справи · 1 попередження · мін. енергія 60%",
        )

        val plan = record.toPlanOrNull(gson)
        assertNotNull(plan)
        assertEquals("2026-12-08", plan?.date)
        assertEquals("Пари з 09:00", plan?.sourceMessage)
        assertEquals(3, plan?.fatigueLevel)
        assertEquals(2, plan?.tasks?.size)
        assertEquals(1, plan?.warnings?.size)
        assertEquals(2, plan?.energy?.size)
    }

    @Test
    fun toPlanOrNull_nonDoneOrCorruptRecord_returnsNull() {
        val response = sampleResponse(tasksCount = 1, warningsCount = 0, energy = null)
        val pending = HistoryRecordEntity(
            id = 1,
            createdAt = 1000L,
            planDate = "2026-12-08",
            inputText = "Пари",
            requestJson = "{}",
            status = HistoryStatus.PENDING.name,
            resultJson = gson.toJson(response),
        )
        val corrupt = pending.copy(status = HistoryStatus.DONE.name, resultJson = "{broken")

        assertNull(pending.toPlanOrNull(gson))
        assertNull(corrupt.toPlanOrNull(gson))
    }

    private fun sampleResponse(
        tasksCount: Int,
        warningsCount: Int,
        energy: List<Int>?,
    ): PlanResponseDto {
        val tasks = (1..tasksCount).map { idx ->
            TaskDto(
                title = "Справа $idx",
                start = "09:00",
                end = "10:00",
                type = "flexible",
                load = "medium",
            )
        }
        val warnings = (1..warningsCount).map { idx ->
            WarningDto(level = "warning", text = "Попередження $idx")
        }
        val energyPoints = energy?.mapIndexed { idx, level ->
            EnergyDto(time = "%02d:00".format(8 + idx), level = level)
        }
        return PlanResponseDto(
            dayStart = "07:00",
            dayEnd = "23:00",
            tasks = tasks,
            warnings = warnings,
            energy = energyPoints,
            advice = "Порада",
            provider = "mock",
            processingMs = 5L,
        )
    }
}
