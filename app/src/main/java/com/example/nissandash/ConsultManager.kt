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
                port?.setParameters(9600, 8, UsbSerialPort.STOPBITS_1, UsbSerialPort.PARITY_NONE)
                LogManager.log(TAG, "Порт открыт (9600, 8-N-1)")

                if (initEcu()) {
                    LogManager.log(TAG, "Инициализация УСПЕШНА")
                    _data.value = _data.value.copy(isConnected = true)
                    onResult(true)
                    startPolling()
                } else {
                    LogManager.log(TAG, "ОШИБКА: ЭБУ не прислал 0x10")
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
        val initCmd = byteArrayOf(0xFF.toByte(), 0xFF.toByte(), 0xEF.toByte())
        LogManager.log(TAG, "-> Инициализация: ${bytesToHex(initCmd)}")
        p.write(initCmd, 1000)
        delay(200)

        val buf = ByteArray(64)
        val n = p.read(buf, 500)
        if (n > 0) {
            LogManager.log(TAG, "<- Ответ ($n б): ${bytesToHex(buf.copyOf(n))}")
            return buf.copyOf(n).any { it == 0x10.toByte() }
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
                    val rpmHigh = readRegister(0x00)
                    delay(50)
                    val rpmLow = readRegister(0x01)
                    delay(50)
                    val speedRaw = readRegister(0x0B)
                    delay(50)
                    val tempRaw = readRegister(0x08)
                    delay(50)
                    val battRaw = readRegister(0x0C)
                    delay(50)

                    val rpm = ((rpmHigh shl 8) or rpmLow) * 12.5f
                    val speed = speedRaw * 2f
                    val temp = (tempRaw - 50).toFloat()
                    val batt = (battRaw * 80) / 1000f

                    _data.value = RealData(rpm, speed, temp, batt, isConnected = true)

                    counter++
                    if (counter % 10 == 0) {
                        LogManager.log(TAG, "Данные: RPM=$rpm, Speed=$speed, Temp=$temp, Batt=$batt")
                    }
                }
                delay(50)
            } catch (e: Exception) {
                LogManager.log(TAG, "Ошибка опроса: ${e.message}")
                _data.value = _data.value.copy(isConnected = false)
                break
            }
        }
    }

    // Must be called inside portMutex.withLock
    private fun readRegister(register: Int): Int {
        val p = port ?: return 0
        try {
            // Drain
            try { p.read(ByteArray(64), 5) } catch (e: Exception) {}

            val cmd = byteArrayOf(0x5A.toByte(), register.toByte(), 0xF0.toByte())
            p.write(cmd, 200)
            Thread.sleep(20)

            val buf = ByteArray(64)
            val n = p.read(buf, 80)

            // STOP stream after each read — критично для ЭБУ
            try {
                p.write(byteArrayOf(0x30.toByte()), 100)
                Thread.sleep(10)
                try { p.read(ByteArray(64), 30) } catch (e: Exception) {}
            } catch (e: Exception) {}

            if (n >= 3) {
                for (i in 0 until n - 2) {
                    if (buf[i] == 0xFF.toByte() && buf[i + 1] == 0x01.toByte()) {
                        return buf[i + 2].toInt() and 0xFF
                    }
                }
            }
        } catch (e: Exception) {}
        return 0
    }

    // Must be called inside portMutex.withLock
    private fun sendStopAndDrain() {
        val p = port ?: return
        try {
            p.write(byteArrayOf(0x30.toByte()), 200)
            Thread.sleep(20)
            try { p.read(ByteArray(64), 100) } catch (e: Exception) {}
        } catch (e: Exception) {}
    }

    suspend fun getDtcCodes(): List<String> = withContext(Dispatchers.IO) {
        portMutex.withLock {
            val p = port ?: return@withLock emptyList()
            try {
                // Сброс состояния ЭБУ перед DTC
                sendStopAndDrain()
                delay(200)
                try { p.read(ByteArray(64), 100) } catch (e: Exception) {}

                LogManager.log(TAG, "-> Запрос DTC (D1 F0)")
                p.write(byteArrayOf(0xD1.toByte(), 0xF0.toByte()), 500)
                delay(300)

                val response = ByteArray(128)
                val n = p.read(response, 1000)

                // Стоп после DTC
                try { p.write(byteArrayOf(0x30.toByte()), 200) } catch (e: Exception) {}

                if (n > 0) {
                    val data = response.copyOf(n)
                    LogManager.log(TAG, "<- DTC ($n б): ${bytesToHex(data)}")

                    // Ищем старт фрейма FF
                    var startIndex = -1
                    for (i in 0 until n) {
                        if (data[i] == 0xFF.toByte()) {
                            startIndex = i
                            break
                        }
                    }

                    if (startIndex != -1 && startIndex + 1 < n) {
                        val count = data[startIndex + 1].toInt() and 0xFF
                        val payloadStart = startIndex + 2
                        if (payloadStart + count <= n) {
                            val payload = data.copyOfRange(payloadStart, payloadStart + count)

                            // Код 55 = ошибок нет
                            if (payload.isNotEmpty() && payload[0] == 0x55.toByte()) {
                                return@withLock listOf("55")
                            }

                            // Иначе каждый байт — код ошибки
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
                delay(200)
                try { p.read(ByteArray(64), 100) } catch (e: Exception) {}

                LogManager.log(TAG, "-> Сброс DTC (C1 F0)")
                p.write(byteArrayOf(0xC1.toByte(), 0xF0.toByte()), 500)
                delay(300)
                p.read(ByteArray(64), 500)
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