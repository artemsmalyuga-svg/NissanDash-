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

// Класс с данными, который приходит от реального ЭБУ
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

    private val ACTION_USB_PERMISSION = "com.example.nissandash.USB_PERMISSION"

    fun connect(onResult: (Boolean) -> Unit) {
        val usbManager = context.getSystemService(Context.USB_SERVICE) as UsbManager
        val drivers = UsbSerialProber.getDefaultProber().findAllDrivers(usbManager)

        if (drivers.isEmpty()) {
            onResult(false)
            return
        }

        val driver = drivers[0]
        val device = driver.device

        // Запрос разрешения на USB (если не дано)
        if (!usbManager.hasPermission(device)) {
            val permissionIntent = PendingIntent.getBroadcast(
                context, 0, Intent(ACTION_USB_PERMISSION),
                PendingIntent.FLAG_IMMUTABLE
            )
            usbManager.requestPermission(device, permissionIntent)
            onResult(false)
            return
        }

        scope.launch {
            try {
                val connection = usbManager.openDevice(device)
                port = driver.ports[0]
                port?.open(connection)
                port?.setParameters(9600, 8, UsbSerialPort.STOPBITS_1, UsbSerialPort.PARITY_NONE)

                if (initEcu()) {
                    _data.value = _data.value.copy(isConnected = true)
                    onResult(true)
                    startPolling()
                } else {
                    onResult(false)
                }
            } catch (e: Exception) {
                onResult(false)
            }
        }
    }

    private suspend fun initEcu(): Boolean {
        val p = port ?: return false
        val initCmd = byteArrayOf(0xFF.toByte(), 0xFF.toByte(), 0xEF.toByte())
        p.write(initCmd, 1000)
        delay(200)
        val buf = ByteArray(2)
        val n = p.read(buf, 500)
        // Успешный ответ от Consult - это байт 0x10
        return n > 0 && buf[0] == 0x10.toByte()
    }

    private suspend fun startPolling() {
        while (scope.isActive && _data.value.isConnected) {
            try {
                val rpmHigh = readRegister(0x00)
                val rpmLow = readRegister(0x01)
                val speedRaw = readRegister(0x0B)
                val tempRaw = readRegister(0x08)
                val battRaw = readRegister(0x0C)

                val rpm = ((rpmHigh shl 8) or rpmLow) * 12.5f
                val speed = speedRaw * 2f
                val temp = (tempRaw - 50).toFloat()
                val batt = (battRaw * 80) / 1000f

                _data.value = RealData(rpm, speed, temp, batt, isConnected = true)
                delay(100) // Опрос ~10 раз в секунду
            } catch (e: Exception) {
                _data.value = _data.value.copy(isConnected = false)
                break
            }
        }
    }

    private fun readRegister(register: Int): Int {
        val p = port ?: return 0
        val cmd = byteArrayOf(0x5A.toByte(), register.toByte())
        p.write(cmd, 500)
        val response = ByteArray(2)
        p.read(response, 500)
        return if (response.size >= 2) response[1].toInt() and 0xFF else 0
    }

    fun disconnect() {
        _data.value = RealData(isConnected = false)
        port?.close()
        port = null
    }
}