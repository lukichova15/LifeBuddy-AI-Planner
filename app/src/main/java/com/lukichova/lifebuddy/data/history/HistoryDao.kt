package com.lukichova.lifebuddy.data.history

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface HistoryDao {
    @Query("SELECT * FROM history_records ORDER BY created_at DESC, id DESC")
    fun observeAll(): Flow<List<HistoryRecordEntity>>

    @Query("SELECT * FROM history_records WHERE id = :id")
    fun observeById(id: Long): Flow<HistoryRecordEntity?>

    @Query("SELECT * FROM history_records WHERE id = :id")
    suspend fun getById(id: Long): HistoryRecordEntity?

    @Insert
    suspend fun insert(record: HistoryRecordEntity): Long

    // Дедуплікація черги: такий самий запит уже чекає
    @Query("SELECT * FROM history_records WHERE status IN ('PENDING','ERROR','SENDING') AND request_json = :requestJson AND plan_date = :planDate LIMIT 1")
    suspend fun findUnsent(requestJson: String, planDate: String): HistoryRecordEntity?

    // Атомарне «захоплення» запису для надсилання. 1 — захоплено, 0 — вже надсилається / не існує / готовий
    @Query("UPDATE history_records SET status = 'SENDING', attempts = attempts + 1, error_message = NULL WHERE id = :id AND status IN ('PENDING','ERROR')")
    suspend fun claimForSending(id: Long): Int

    @Query("UPDATE history_records SET status = 'DONE', result_json = :resultJson, result_summary = :summary, completed_at = :completedAt, error_message = NULL WHERE id = :id AND status = 'SENDING'")
    suspend fun markDone(id: Long, resultJson: String, summary: String, completedAt: Long): Int

    @Query("UPDATE history_records SET status = 'ERROR', error_message = :message WHERE id = :id AND status = 'SENDING'")
    suspend fun markError(id: Long, message: String): Int

    // Викликається один раз під час старту, до будь-яких надсилань
    @Query("UPDATE history_records SET status = 'ERROR', error_message = :message WHERE status = 'SENDING'")
    suspend fun resetInterrupted(message: String): Int

    @Query("DELETE FROM history_records WHERE id = :id AND status != 'SENDING'")
    suspend fun deleteById(id: Long): Int

    @Query("DELETE FROM history_records WHERE status != 'SENDING'")
    suspend fun deleteAll(): Int

    @Query("SELECT COUNT(*) FROM history_records")
    suspend fun count(): Int

    // Обмеження розміру: зберігаємо 100 останніх готових записів
    @Query("DELETE FROM history_records WHERE status = 'DONE' AND id NOT IN (SELECT id FROM history_records WHERE status = 'DONE' ORDER BY created_at DESC, id DESC LIMIT :keep)")
    suspend fun trimDone(keep: Int): Int
}
