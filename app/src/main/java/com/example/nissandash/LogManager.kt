package com.example.nissandash

import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

object LogManager {
    private val _logs = MutableStateFlow<List<String>>(emptyList())
    val logs: StateFlow<List<String>> = _logs

    fun log(tag: String, msg: String) {
        val time = java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.getDefault()).format(java.util.Date())
        val line = "[$time] $msg"
        Log.d(tag, msg) // Дублируем в Logcat (если пригодится)
        _logs.value = (_logs.value + line).takeLast(300)
    }

    fun clear() {
        _logs.value = emptyList()
    }

    fun getAll(): String = _logs.value.joinToString("\n")
}

