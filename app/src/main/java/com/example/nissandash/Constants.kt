package com.example.nissandash

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.hoho.android.usbserial.driver.UsbSerialPort

/**
 * Параметры протокола Consult I.
 */
object Consult {
    const val BAUD_RATE = 9600
    const val DATA_BITS = UsbSerialPort.DATABITS_8
    const val STOP_BITS = UsbSerialPort.STOPBITS_1
    const val PARITY = UsbSerialPort.PARITY_NONE

    const val CMD_INIT = 0xFF
    const val CMD_READ = 0x5A
    const val CMD_FRAME_END = 0xF0
    const val CMD_STOP = 0x30
    const val CMD_DTC_READ = 0xD1
    const val CMD_DTC_CLEAR = 0xC1

    const val RESP_INIT_OK = 0x10
    const val RESP_HEADER = 0xFF
    const val RESP_LEN_1 = 0x01
    const val RESP_NO_ERRORS = 0x55
    const val RESP_ERROR_FRAME = 0xFE
}

object Registers {
    const val RPM_HIGH = 0x00
    const val RPM_LOW = 0x01
    const val COOLANT = 0x08
    const val SPEED = 0x0B
    const val BATTERY = 0x0C
}

object Formulas {
    const val RPM_MULTIPLIER = 12.5f
    const val SPEED_MULTIPLIER = 2f
    const val TEMP_OFFSET = 50f
    const val BATT_MULTIPLIER = 0.08f
}

object Timeouts {
    const val INIT_WRITE = 1000
    const val INIT_PAUSE_MS = 200L
    const val INIT_READ = 500

    const val REG_WRITE = 200
    const val REG_PAUSE_MS = 20L
    const val REG_READ = 80

    const val STOP_WRITE = 100
    const val STOP_PAUSE_MS = 10L
    const val STOP_READ = 30

    const val BETWEEN_REGS_MS = 50L
    const val CYCLE_PAUSE_MS = 50L

    const val DTC_WRITE = 500
    const val DTC_PAUSE_MS = 300L
    const val DTC_READ = 1000
    const val DTC_CLEAR_PAUSE_MS = 300L
    const val DTC_CLEAR_READ = 500

    const val DRAIN_READ = 5
}

object Buffers {
    const val STANDARD_SIZE = 64
    const val DTC_SIZE = 128
}

object Options {
    const val LOG_EVERY_N_CYCLES = 10
}

/**
 * Цвета дизайна (VFD-стиль 90-х).
 */
object Colors {
    val VfdMain = Color(0xFFF0F8FF)      // основной белый с голубым отливом
    val VfdGlow = Color(0xCCF0F8FF)      // свечение
    val VfdRed = Color(0xFFFF1A1A)       // красный (тревога)
    val VfdAmber = Color(0xFFFFAA00)     // янтарный (предупреждение)
    val VfdGreen = Color(0xFF00FF41)     // зелёный (USB OK)
    val BgDash = Color(0xFF1A1A1A)       // фон корпуса
    val BgPanel = Color(0xFF050505)      // фон панели
    val BorderColor = Color(0xFF222222)  // цвет рамок
    val InsetBg = Color.Black            // фон "утопленных" окон
    val CardBg = Color(0xFF111111)       // фон карточек в модалках
    val LedOff = Color(0xFF111111)       // выключенный сегмент
    val LedIdle = Color(0xFF151515)      // "пустой" сегмент тахометра
}

/**
 * Размеры и формы UI.
 */
object UI {
    val Shape = RoundedCornerShape(4.dp)
    val ShapeBig = RoundedCornerShape(8.dp)
    val ShapeOuter = RoundedCornerShape(12.dp)
    val ShapeInner = RoundedCornerShape(8.dp)
}