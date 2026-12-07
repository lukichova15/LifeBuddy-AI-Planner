package com.lukichova.lifebuddy.data.history

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/** Локальний запис історії запитів до /api/plan та їхніх результатів. */
@Entity(
    tableName = "history_records",
    indices = [Index("created_at"), Index("status")],
)
data class HistoryRecordEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @ColumnInfo(name = "created_at") val createdAt: Long,
    @ColumnInfo(name = "completed_at") val completedAt: Long? = null,
    @ColumnInfo(name = "plan_date") val planDate: String,
    @ColumnInfo(name = "input_text") val inputText: String,
    @ColumnInfo(name = "fatigue_level") val fatigueLevel: Int? = null,
    @ColumnInfo(name = "request_json") val requestJson: String,
    @ColumnInfo(name = "status") val status: String,
    @ColumnInfo(name = "result_json") val resultJson: String? = null,
    @ColumnInfo(name = "result_summary") val resultSummary: String? = null,
    @ColumnInfo(name = "error_message") val errorMessage: String? = null,
    @ColumnInfo(name = "attempts") val attempts: Int = 0,
)

enum class HistoryStatus {
    PENDING, SENDING, DONE, ERROR;

    companion object {
        fun from(raw: String): HistoryStatus = entries.firstOrNull { it.name == raw } ?: ERROR
    }
}
