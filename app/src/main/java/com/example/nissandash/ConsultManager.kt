package com.example.nissandash

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.hardware.usb.UsbManager
import com.hoho.android.usbserial.driver.UsbSerialPort
import com.hoho.android.usbserial.driver.UsbSerialProber
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

data class RealData(
    val rpm: Float = 0f,
    val speed: Float = 0f,
    val coolant: Float = 0f,
    val batt: Float = 0f,
    val isConnected: Boolean = false
)

class ConsultManager(private val context: Context) {
    private var port: UsbSerialPort? = null
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val _data = MutableStateFlow(RealData())
    val data: StateFlow<RealData> = _data
    private val TAG = "ConsultUSB"
    private val portMutex = Mutex()

    fun connect(onResult: (Boolean) -> Unit) {
        val usbManager = context.getSystemService(Context.USB_SERVICE) as UsbManager
        val drivers = UsbSerialProber.getDefaultProber().findAllDrivers(usbManager)

        LogManager.log(TAG, "Найдено USB-устройств: ${drivers.size}")
        if (drivers.isEmpty()) {
            LogManager.log(TAG, "ОШИБКА: USB-адаптер не найден!")
            onResult(false); return
        }

        val driver = drivers[0]
        val device = driver.device

        if (!usbManager.hasPermission(device)) {
            LogManager.log(TAG, "Нет разрешения на USB. Запрашиваем...")
            val intent = PendingIntent.getBroadcast(
                context, 0,
                Intent("com.example.nissandash.USB_PERMISSION"),
                PendingIntent.FLAG_IMMUTABLE
            )
            usbManager.requestPermission(device, intent)
            onResult(false); return
        }

        scope.launch {
            try {
                LogManager.log(TAG, "Открываем порт...")
                val connection = usbManager.openDevice(device)
                port = driver.ports[0]
                port?.open(connection)
                port?.setParameters(
                    Consult.BAUD_RATE,
                    Consult.DATA_BITS,
                    Consult.STOP_BITS,
                    Consult.PARITY
                )
                LogManager.log(TAG, "Порт открыт (${Consult.BAUD_RATE}, 8-N-1)")

                if (initEcu()) {
                    LogManager.log(TAG, "Инициализация УСПЕШНА")
                    _data.value = _data.value.copy(isConnected = true)
                    onResult(true)
                    startPolling()
                } else {
                    LogManager.log(TAG, "ОШИБКА: ЭБУ не прислал 0x${Integer.toHexString(Consult.RESP_INIT_OK)}")
                    onResult(false)
                }
            } catch (e: Exception) {
                LogManager.log(TAG, "КРИТИЧЕСКАЯ ОШИБКА: ${e.message}")
                onResult(false)
            }
        }
    }

    private suspend fun initEcu(): Boolean {
        val p = port ?: return false
        val initCmd = byteArrayOf(
            Consult.CMD_INIT.toByte(),
            Consult.CMD_INIT.toByte(),
            0xEF.toByte()
        )
        LogManager.log(TAG, "-> Инициализация: ${bytesToHex(initCmd)}")
        p.write(initCmd, Timeouts.INIT_WRITE)
        delay(Timeouts.INIT_PAUSE_MS)

        val buf = ByteArray(Buffers.STANDARD_SIZE)
        val n = p.read(buf, Timeouts.INIT_READ)
        if (n > 0) {
            LogManager.log(TAG, "<- Ответ ($n б): ${bytesToHex(buf.copyOf(n))}")
            return buf.copyOf(n).any { it == Consult.RESP_INIT_OK.toByte() }
        }
        LogManager.log(TAG, "<- Ответ: НЕТ (Timeout)")
        return false
    }

    private suspend fun startPolling() {
        LogManager.log(TAG, "Запущен опрос...")
        var counter = 0
        while (scope.isActive && _data.value.isConnected) {
            try {
                portMutex.withLock {
                    val rpmHigh = readRegister(Registers.RPM_HIGH)
                    delay(Timeouts.BETWEEN_REGS_MS)
                    val rpmLow = readRegister(Registers.RPM_LOW)
                    delay(Timeouts.BETWEEN_REGS_MS)
                    val speedRaw = readRegister(Registers.SPEED)
                    delay(Timeouts.BETWEEN_REGS_MS)
                    val tempRaw = readRegister(Registers.COOLANT)
                    delay(Timeouts.BETWEEN_REGS_MS)
                    val battRaw = readRegister(Registers.BATTERY)
                    delay(Timeouts.BETWEEN_REGS_MS)

                    val rpm = ((rpmHigh shl 8) or rpmLow) * Formulas.RPM_MULTIPLIER
                    val speed = speedRaw * Formulas.SPEED_MULTIPLIER
                    val temp = tempRaw - Formulas.TEMP_OFFSET
                    val batt = battRaw * Formulas.BATT_MULTIPLIER

                    _data.value = RealData(rpm, speed, temp, batt, isConnected = true)

                    counter++
                    if (counter % Options.LOG_EVERY_N_CYCLES == 0) {
                        LogManager.log(TAG, "Данные: RPM=$rpm, Speed=$speed, Temp=$temp, Batt=$batt")
                    }
                }
                delay(Timeouts.CYCLE_PAUSE_MS)
            } catch (e: Exception) {
                LogManager.log(TAG, "Ошибка опроса: ${e.message}")
                _data.value = _data.value.copy(isConnected = false)
                break
            }
        }
    }

    /**
     * Чтение одного регистра. Должна вызываться внутри portMutex.withLock.
     * Возвращает "сырое" значение (0-255) или 0 при ошибке.
     */
    private fun readRegister(register: Int): Int {
        val p = port ?: return 0
        try {
            // Слив остатков от предыдущего обмена
            try { p.read(ByteArray(Buffers.STANDARD_SIZE), Timeouts.DRAIN_READ) } catch (e: Exception) {}

            // Команда: 5A <адрес> F0
            val cmd = byteArrayOf(
                Consult.CMD_READ.toByte(),
                register.toByte(),
                Consult.CMD_FRAME_END.toByte()
            )
            p.write(cmd, Timeouts.REG_WRITE)
            Thread.sleep(Timeouts.REG_PAUSE_MS)

            // Чтение ответа
            val buf = ByteArray(Buffers.STANDARD_SIZE)
            val n = p.read(buf, Timeouts.REG_READ)

            // STOP (0x30) — критично для Consult I
            try {
                p.write(byteArrayOf(Consult.CMD_STOP.toByte()), Timeouts.STOP_WRITE)
                Thread.sleep(Timeouts.STOP_PAUSE_MS)
                try { p.read(ByteArray(Buffers.STANDARD_SIZE), Timeouts.STOP_READ) } catch (e: Exception) {}
            } catch (e: Exception) {}

            // Парсинг: ищем FF 01 <data>
            if (n >= 3) {
                for (i in 0 until n - 2) {
                    if (buf[i] == Consult.RESP_HEADER.toByte() && buf[i + 1] == Consult.RESP_LEN_1.toByte()) {
                        return buf[i + 2].toInt() and 0xFF
                    }
                }
            }
        } catch (e: Exception) {
            // Тихо игнорируем таймауты
        }
        return 0
    }

    /**
     * Сброс состояния ЭБУ перед диагностикой.
     * Должна вызываться внутри portMutex.withLock.
     */
    private fun sendStopAndDrain() {
        val p = port ?: return
        try {
            p.write(byteArrayOf(Consult.CMD_STOP.toByte()), Timeouts.STOP_WRITE * 2)
            Thread.sleep(Timeouts.STOP_PAUSE_MS * 2)
            try { p.read(ByteArray(Buffers.STANDARD_SIZE), Timeouts.STOP_READ * 3) } catch (e: Exception) {}
        } catch (e: Exception) {}
    }

    suspend fun getDtcCodes(): List<String> = withContext(Dispatchers.IO) {
        portMutex.withLock {
            val p = port ?: return@withLock emptyList()
            try {
                sendStopAndDrain()
                delay(Timeouts.DTC_PAUSE_MS)
                try { p.read(ByteArray(Buffers.STANDARD_SIZE), Timeouts.STOP_READ * 3) } catch (e: Exception) {}

                LogManager.log(TAG, "-> Запрос DTC (D1 F0)")
                p.write(
                    byteArrayOf(Consult.CMD_DTC_READ.toByte(), Consult.CMD_FRAME_END.toByte()),
                    Timeouts.DTC_WRITE
                )
                delay(Timeouts.DTC_PAUSE_MS)

                val response = ByteArray(Buffers.DTC_SIZE)
                val n = p.read(response, Timeouts.DTC_READ)

                try { p.write(byteArrayOf(Consult.CMD_STOP.toByte()), Timeouts.STOP_WRITE * 2) } catch (e: Exception) {}

                if (n > 0) {
                    val data = response.copyOf(n)
                    LogManager.log(TAG, "<- DTC ($n б): ${bytesToHex(data)}")

                    var startIndex = -1
                    for (i in 0 until n) {
                        if (data[i] == Consult.RESP_HEADER.toByte()) {
                            startIndex = i
                            break
                        }
                    }

                    if (startIndex != -1 && startIndex + 1 < n) {
                        val count = data[startIndex + 1].toInt() and 0xFF
                        val payloadStart = startIndex + 2
                        if (payloadStart + count <= n) {
                            val payload = data.copyOfRange(payloadStart, payloadStart + count)

                            if (payload.isNotEmpty() && payload[0] == Consult.RESP_NO_ERRORS.toByte()) {
                                return@withLock listOf("55")
                            }

                            val codes = mutableListOf<String>()
                            for (b in payload) {
                                codes.add(String.format("%02X", b.toInt() and 0xFF))
                            }
                            return@withLock if (codes.isEmpty()) listOf("55") else codes
                        }
                    }
                    LogManager.log(TAG, "DTC: не удалось разобрать фрейм")
                } else {
                    LogManager.log(TAG, "DTC: нет ответа")
                }
            } catch (e: Exception) {
                LogManager.log(TAG, "Ошибка DTC: ${e.message}")
            }
            return@withLock emptyList()
        }
    }

    suspend fun clearDtcCodes(): Boolean = withContext(Dispatchers.IO) {
        portMutex.withLock {
            val p = port ?: return@withLock false
            try {
                sendStopAndDrain()
                delay(Timeouts.DTC_PAUSE_MS)
                try { p.read(ByteArray(Buffers.STANDARD_SIZE), Timeouts.STOP_READ * 3) } catch (e: Exception) {}

                LogManager.log(TAG, "-> Сброс DTC (C1 F0)")
                p.write(
                    byteArrayOf(Consult.CMD_DTC_CLEAR.toByte(), Consult.CMD_FRAME_END.toByte()),
                    Timeouts.DTC_WRITE
                )
                delay(Timeouts.DTC_CLEAR_PAUSE_MS)
                p.read(ByteArray(Buffers.STANDARD_SIZE), Timeouts.DTC_CLEAR_READ)
                sendStopAndDrain()

                LogManager.log(TAG, "DTC сброшены")
                return@withLock true
            } catch (e: Exception) {
                LogManager.log(TAG, "Ошибка сброса DTC: ${e.message}")
            }
            return@withLock false
        }
    }

    private fun bytesToHex(bytes: ByteArray): String {
        val hexArray = "0123456789ABCDEF".toCharArray()
        val chars = CharArray(bytes.size * 2)
        for (j in bytes.indices) {
            val v = bytes[j].toInt() and 0xFF
            chars[j * 2] = hexArray[v ushr 4]
            chars[j * 2 + 1] = hexArray[v and 0x0F]
        }
        return String(chars)
    }

    fun disconnect() {
        LogManager.log(TAG, "Отключение")
        _data.value = RealData(isConnected = false)
        port?.close()
        port = null
    }
}