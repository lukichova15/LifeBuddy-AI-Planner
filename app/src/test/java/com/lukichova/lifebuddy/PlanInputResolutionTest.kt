package com.lukichova.lifebuddy

import com.lukichova.lifebuddy.data.history.HistoryRecordEntity
import com.lukichova.lifebuddy.data.history.HistoryStatus
import com.lukichova.lifebuddy.ui.resolveInputForDate
import org.junit.Assert.assertEquals
import org.junit.Test

class PlanInputResolutionTest {
    @Test
    fun resolveInputForDate_prefersDraftOverHistory() {
        val records = listOf(
            record(id = 1, createdAt = 1000L, planDate = "2026-12-06", inputText = "З історії", status = HistoryStatus.DONE),
        )
        val drafts = mapOf("2026-12-06" to "Незбережена чернетка")

        assertEquals("Незбережена чернетка", resolveInputForDate("2026-12-06", drafts, records))
    }

    @Test
    fun resolveInputForDate_preservesEmptyDraftOverHistory() {
        val records = listOf(
            record(id = 1, createdAt = 1000L, planDate = "2026-12-06", inputText = "З історії", status = HistoryStatus.DONE),
        )
        val drafts = mapOf("2026-12-06" to "")

        assertEquals("", resolveInputForDate("2026-12-06", drafts, records))
    }

    @Test
    fun resolveInputForDate_usesLatestDoneRecordWhenNoDraft() {
        val records = listOf(
            record(id = 1, createdAt = 1000L, planDate = "2026-12-06", inputText = "Старий DONE", status = HistoryStatus.DONE),
            record(id = 2, createdAt = 2000L, planDate = "2026-12-06", inputText = "Останній DONE", status = HistoryStatus.DONE),
            record(id = 3, createdAt = 3000L, planDate = "2026-12-06", inputText = "Очікує", status = HistoryStatus.PENDING),
            record(id = 4, createdAt = 4000L, planDate = "2026-12-06", inputText = "Помилка", status = HistoryStatus.ERROR),
            record(id = 5, createdAt = 5000L, planDate = "2026-12-07", inputText = "Інший день", status = HistoryStatus.DONE),
        )

        assertEquals("Останній DONE", resolveInputForDate("2026-12-06", emptyMap(), records))
    }

    @Test
    fun resolveInputForDate_returnsEmptyWhenNoDraftAndNoDoneHistoryForDate() {
        val records = listOf(
            record(id = 1, createdAt = 1000L, planDate = "2026-12-06", inputText = "Опис 6-го", status = HistoryStatus.DONE),
        )
        val drafts = mapOf("2026-12-06" to "Чернетка 6-го")

        assertEquals("", resolveInputForDate("2026-12-07", drafts, records))
    }

    private fun record(
        id: Long,
        createdAt: Long,
        planDate: String,
        inputText: String,
        status: HistoryStatus,
    ) = HistoryRecordEntity(
        id = id,
        createdAt = createdAt,
        planDate = planDate,
        inputText = inputText,
        requestJson = "{}",
        status = status.name,
    )
}
