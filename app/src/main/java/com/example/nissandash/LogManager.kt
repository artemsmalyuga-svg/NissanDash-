package com.example.nissandash

import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object LogManager {
    private val _logs = MutableStateFlow<List<String>>(emptyList())
    val logs: StateFlow<List<String>> = _logs
    private val timeFormat = SimpleDateFormat("HH:mm:ss", Locale.getDefault())

    fun log(tag: String, msg: String) {
        val line = "[${timeFormat.format(Date())}] $msg"
        Log.d(tag, msg)
        _logs.value = (_logs.value + line).takeLast(300)
    }

    fun clear() {
        _logs.value = emptyList()
    }

    fun getAll(): String = _logs.value.joinToString("\n")
}
