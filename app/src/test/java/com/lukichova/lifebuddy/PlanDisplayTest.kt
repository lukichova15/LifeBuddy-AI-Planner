package com.lukichova.lifebuddy

import com.lukichova.lifebuddy.model.Category
import com.lukichova.lifebuddy.model.Load
import com.lukichova.lifebuddy.model.PlanTask
import com.lukichova.lifebuddy.model.TaskType
import com.lukichova.lifebuddy.ui.screens.displayTasks
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** ЛР6: дорога згортається в картку справи, короткий вільний час не показується. */
class PlanDisplayTest {
    private fun t(title: String, start: String, end: String, category: Category, type: TaskType = TaskType.FLEXIBLE) =
        PlanTask(title, title, start, end, type, Load.LOW, category)

    @Test
    fun travelAroundTask_isFoldedIntoOneCard() {
        val tasks = listOf(
            t("Дорога: Сільпо", "07:20", "07:35", Category.COMMUTE),
            t("Зайти в Сільпо", "07:35", "08:15", Category.CHORES),
            t("Дорога додому", "08:15", "08:30", Category.COMMUTE),
            t("Вільний час", "08:30", "08:45", Category.FREE, TaskType.REST),
            t("Вільний час", "12:00", "14:00", Category.FREE, TaskType.REST),
        )
        val shown = displayTasks(tasks)
        assertEquals(listOf("Зайти в Сільпо", "Вільний час"), shown.map { it.task.title })
        assertEquals("🚶 15 хв туди · 15 хв назад · вихід о 07:20", shown[0].travel)
        assertNull(shown[1].travel)
    }

    @Test
    fun userWrittenCommute_staysAsCard() {
        val tasks = listOf(t("Дорога на роботу", "08:30", "09:00", Category.COMMUTE), t("Робота", "09:00", "18:00", Category.WORK))
        assertEquals(listOf("Дорога на роботу", "Робота"), displayTasks(tasks).map { it.task.title })
    }
}
