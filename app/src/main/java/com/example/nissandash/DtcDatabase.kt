package com.example.nissandash

/**
 * Расшифровка кодов ошибок Nissan Consult I.
 * Пополняйте по мере необходимости.
 */
object DtcDatabase {
    val descriptions: Map<String, String> = mapOf(
        "11" to "Датчик угла коленвала (CAS)",
        "12" to "Датчик массового расхода воздуха (MAF)",
        "13" to "Датчик температуры ОЖ",
        "14" to "Датчик скорости автомобиля",
        "21" to "Цепь зажигания",
        "34" to "Датчик детонации",
        "43" to "Датчик положения дроссельной заслонки",
        "55" to "Ошибок нет"
    )

    fun describe(code: String): String = descriptions[code] ?: "Неизвестная ошибка"
}