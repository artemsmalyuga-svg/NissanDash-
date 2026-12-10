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

data class RealData(
    val rpm: Float = 0f, val speed: Float = 0f, val coolant: Float = 0f,
    val batt: Float = 0f, val isConnected: Boolean = false
)

class ConsultManager(private val context: Context) {
    private var port: UsbSerialPort? = null
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val _data = MutableStateFlow(RealData())
    val data: StateFlow<RealData> = _data
    private val TAG = "ConsultUSB"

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
        LogManager.log(TAG, "Устройство: ${device.deviceName}, VID:${device.vendorId} PID:${device.productId}")

        if (!usbManager.hasPermission(device)) {
            LogManager.log(TAG, "Нет разрешения на USB. Запрашиваем...")
            val intent = PendingIntent.getBroadcast(context, 0, Intent("com.example.nissandash.USB_PERMISSION"), PendingIntent.FLAG_IMMUTABLE)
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
                    LogManager.log(TAG, "Инициализация УСПЕШНА (0x10)")
                    _data.value = _data.value.copy(isConnected = true)
                    onResult(true); startPolling()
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
        val cmd = byteArrayOf(0xFF.toByte(), 0xFF.toByte(), 0xEF.toByte())
        LogManager.log(TAG, "-> Инициализация: ${bytesToHex(cmd)}")
        p.write(cmd, 1000)
        delay(200)
        val buf = ByteArray(2)
        val n = p.read(buf, 500)
        if (n > 0) LogManager.log(TAG, "<- Ответ: ${bytesToHex(buf.copyOf(n))}")
        else LogManager.log(TAG, "<- Ответ: НЕТ (Timeout)")
        return n > 0 && buf[0] == 0x10.toByte()
    }

    private suspend fun startPolling() {
        LogManager.log(TAG, "Запущен опрос данных")
        while (scope.isActive && _data.value.isConnected) {
            try {
                val rpmHigh = readRegister(0x00); val rpmLow = readRegister(0x01)
                val speedRaw = readRegister(0x0B); val tempRaw = readRegister(0x08)
                val battRaw = readRegister(0x0C)
                val rpm = ((rpmHigh shl 8) or rpmLow) * 12.5f
                val speed = speedRaw * 2f
                val temp = (tempRaw - 50).toFloat()
                val batt = (battRaw * 80) / 1000f
                _data.value = RealData(rpm, speed, temp, batt, isConnected = true)
                delay(100)
            } catch (e: Exception) {
                LogManager.log(TAG, "Ошибка опроса: ${e.message}")
                _data.value = _data.value.copy(isConnected = false); break
            }
        }
    }

    private fun readRegister(register: Int): Int {
        val p = port ?: return 0
        p.write(byteArrayOf(0x5A.toByte(), register.toByte()), 500)
        val response = ByteArray(2)
        val n = p.read(response, 500)
        return if (n >= 2) response[1].toInt() and 0xFF else 0
    }

    suspend fun getDtcCodes(): List<String> = withContext(Dispatchers.IO) {
        val p = port ?: return@withContext emptyList()
        try {
            LogManager.log(TAG, "-> Запрос DTC (0x5A 0x03)")
            p.write(byteArrayOf(0x5A.toByte(), 0x03.toByte()), 1000)
            delay(100)
            val response = ByteArray(64)
            val n = p.read(response, 1000)
            if (n > 0) {
                LogManager.log(TAG, "<- DTC (${n}б): ${bytesToHex(response.copyOf(n))}")
                val codes = mutableListOf<String>()
                for (i in 3 until n) {
                    val b = response[i].toInt() and 0xFF
                    if (b == 0x55) break
                    codes.add(String.format("%02X", b))
                }
                return@withContext if (codes.isEmpty()) listOf("55") else codes
            } else LogManager.log(TAG, "<- DTC: НЕТ ОТВЕТА")
        } catch (e: Exception) { LogManager.log(TAG, "Ошибка DTC: ${e.message}") }
        return@withContext emptyList()
    }

    suspend fun clearDtcCodes(): Boolean = withContext(Dispatchers.IO) {
        val p = port ?: return@withContext false
        try {
            LogManager.log(TAG, "-> Сброс DTC (0x5A 0x05)")
            p.write(byteArrayOf(0x5A.toByte(), 0x05.toByte()), 1000)
            delay(200); p.read(ByteArray(16), 500)
            LogManager.log(TAG, "DTC сброшены")
            return@withContext true
        } catch (e: Exception) { LogManager.log(TAG, "Ошибка сброса DTC: ${e.message}") }
        return@withContext false
    }

    private fun bytesToHex(bytes: ByteArray): String {
        val hexArray = "0123456789ABCDEF".toCharArray()
        val chars = CharArray(bytes.size * 2)
        for (j in bytes.indices) {
            val v = bytes[j].toInt() and 0xFF
            chars[j * 2] = hexArray[v ushr 4]; chars[j * 2 + 1] = hexArray[v and 0x0F]
        }
        return String(chars)
    }

    fun disconnect() {
        LogManager.log(TAG, "Отключение")
        _data.value = RealData(isConnected = false)
        port?.close(); port = null
    }
}