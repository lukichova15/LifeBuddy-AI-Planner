package com.lukichova.lifebuddy

import com.google.gson.Gson
import com.lukichova.lifebuddy.data.NO_TASKS_DEFAULT
import com.lukichova.lifebuddy.data.dto.PlanResponseDto
import com.lukichova.lifebuddy.data.dto.TaskDto
import com.lukichova.lifebuddy.data.noTasksMessage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** ЛР7, дефект D43: відповідь без справ — окремий стан «немає результату», а не новий порожній план. */
class Lab7NoResultTest {
    private fun response(tasks: List<TaskDto?>?, advice: String?) = PlanResponseDto(
        dayStart = "07:00", dayEnd = "23:00", tasks = tasks, warnings = emptyList(), energy = emptyList(),
        advice = advice, provider = "mock", processingMs = 1L,
    )

    @Test
    fun emptyTasks_returnsBackendAdvice() {
        val advice = "Не вдалося знайти в повідомленні конкретних справ."
        assertEquals(advice, noTasksMessage(response(emptyList(), advice)))
    }

    @Test
    fun emptyTasksWithoutAdvice_returnsDefaultText() {
        assertEquals(NO_TASKS_DEFAULT, noTasksMessage(response(emptyList(), null)))
        assertEquals(NO_TASKS_DEFAULT, noTasksMessage(response(emptyList(), "   ")))
        assertEquals(NO_TASKS_DEFAULT, noTasksMessage(response(listOf(null), null)))
    }

    @Test
    fun tasksPresent_returnsNull() {
        val task = TaskDto(title = "Лабораторна", start = "09:00", end = "10:00", type = "flexible", load = "high")
        assertNull(noTasksMessage(response(listOf(task), "План готовий")))
    }

    @Test
    fun realBackendJson_withEmptyTasks_isNoResult() {
        // точна відповідь backend на «привіт, як справи?» (mock)
        val json = """{"day_start":"07:00","day_end":"23:00","tasks":[],"unscheduled":[],"warnings":[],"energy":[],
            "advice":"Не вдалося знайти в повідомленні конкретних справ.","provider":"mock","processing_ms":0}"""
        val dto = Gson().fromJson(json, PlanResponseDto::class.java)
        assertEquals("Не вдалося знайти в повідомленні конкретних справ.", noTasksMessage(dto))
    }
}
