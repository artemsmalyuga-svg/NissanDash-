package com.example.nissandash

/**
 * Настройки, сохраняемые в SharedPreferences.
 */
data class AppSettings(
    val tankCapacity: Float = 50f,
    val tireWidth: Float = 195f,
    val tireAspect: Float = 60f,
    val tireRim: Float = 15f,
    val gear1: Float = 3.33f,
    val gear2: Float = 1.90f,
    val gear3: Float = 1.28f,
    val gear4: Float = 0.96f,
    val gear5: Float = 0.75f,
    val finalDrive: Float = 4.17f
)

/**
 * Текущее состояние приборки (для UI).
 */
data class DashState(
    val rpm: Float = 0f,
    val speed: Float = 0f,
    val gear: String = "N",
    val coolant: Float = 0f,
    val batt: Float = 0f,
    val trip: Float = 0f,
    val time: String = "12:00",
    val avgCons: String = "--.-",
    val range: Int = 0
)