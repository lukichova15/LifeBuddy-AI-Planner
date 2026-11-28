package com.lukichova.lifebuddy.data.local

import android.content.Context
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import com.lukichova.lifebuddy.model.Plan
import com.lukichova.lifebuddy.model.Settings

/** Локальне збереження планів і налаштувань (працює без інтернету — офлайн-перегляд розкладу). */
class LocalStore(context: Context) {
    private val prefs = context.getSharedPreferences("lifebuddy", Context.MODE_PRIVATE)
    private val gson = Gson()

    fun loadPlans(): Map<String, Plan> {
        val json = prefs.getString(KEY_PLANS, null) ?: return emptyMap()
        return try {
            val type = object : TypeToken<Map<String, Plan>>() {}.type
            gson.fromJson<Map<String, Plan>>(json, type) ?: emptyMap()
        } catch (_: Exception) {
            emptyMap()
        }
    }

    fun savePlans(plans: Map<String, Plan>) {
        prefs.edit().putString(KEY_PLANS, gson.toJson(plans)).apply()
    }

    fun loadSettings(): Settings = try {
        prefs.getString(KEY_SETTINGS, null)?.let { gson.fromJson(it, Settings::class.java) } ?: Settings()
    } catch (_: Exception) {
        Settings()
    }

    fun saveSettings(settings: Settings) {
        prefs.edit().putString(KEY_SETTINGS, gson.toJson(settings)).apply()
    }

    fun loadAlarmIds(): Set<Int> =
        prefs.getStringSet(KEY_ALARMS, emptySet()).orEmpty().mapNotNull { it.toIntOrNull() }.toSet()

    fun saveAlarmIds(ids: Set<Int>) {
        prefs.edit().putStringSet(KEY_ALARMS, ids.map { it.toString() }.toSet()).apply()
    }

    private companion object {
        const val KEY_PLANS = "plans"
        const val KEY_SETTINGS = "settings"
        const val KEY_ALARMS = "alarm_ids"
    }
}
