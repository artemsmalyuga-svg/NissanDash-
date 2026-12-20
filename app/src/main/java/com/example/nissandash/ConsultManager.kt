package com.example.nissandash

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbManager
import android.os.Build
import com.hoho.android.usbserial.driver.UsbSerialPort
import com.hoho.android.usbserial.driver.UsbSerialProber
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.math.abs

data class RealData(
    val rpm: Float = 0f,
    val speed: Float = 0f,
    val coolant: Float = 0f,
    val batt: Float = 0f,
    val isConnected: Boolean = false
)

class ConsultManager(private val context: Context) {
    private val appContext = context.applicationContext
    private var port: UsbSerialPort? = null
    private val ioDispatcher = Dispatchers.IO.limitedParallelism(1)
    private val scope = CoroutineScope(SupervisorJob() + ioDispatcher)
    private val _data = MutableStateFlow(RealData())
    val data: StateFlow<RealData> = _data

    private val tag = "ConsultUSB"
    private val actionUsbPermission = "com.example.nissandash.USB_PERMISSION"
    private var permissionReceiverRegistered = false
    private var pendingConnectCallback: ((Boolean) -> Unit)? = null
    private val readBuffer = ByteArray(256)
    private val portMutex = Mutex()

    private val permissionReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action != actionUsbPermission) return
            val granted = intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false)
            val callback = pendingConnectCallback
            pendingConnectCallback = null
            if (granted) {
                LogManager.log(tag, "USB permission granted, retrying connection")
                connectInternal(callback ?: {})
            } else {
                LogManager.log(tag, "USB permission denied")
                callback?.invoke(false)
            }
        }
    }

    fun connect(onResult: (Boolean) -> Unit) {
        connectInternal(onResult)
    }

    private fun connectInternal(onResult: (Boolean) -> Unit) {
        ensureReceiverRegistered()

        val usbManager = appContext.getSystemService(Context.USB_SERVICE) as UsbManager
        val drivers = UsbSerialProber.getDefaultProber().findAllDrivers(usbManager)
        LogManager.log(tag, "USB drivers found: ${drivers.size}")

        if (drivers.isEmpty()) {
            LogManager.log(tag, "No USB serial device found. Check cable/OTG.")
            onResult(false)
            return
        }

        val driver = drivers[0]
        val device = driver.device
        LogManager.log(tag, "Device: ${device.deviceName} VID:${device.vendorId} PID:${device.productId}")

        if (!usbManager.hasPermission(device)) {
            LogManager.log(tag, "Requesting USB permission...")
            pendingConnectCallback = onResult
            val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0
            val intent = PendingIntent.getBroadcast(appContext, 0, Intent(actionUsbPermission), flags)
            usbManager.requestPermission(device, intent)
            return
        }

        scope.launch {
            try {
                disconnectPortOnly()
                LogManager.log(tag, "Opening USB port...")
                val connection = usbManager.openDevice(device) ?: run {
                    LogManager.log(tag, "openDevice() returned null")
                    withContext(Dispatchers.Main) { onResult(false) }
                    return@launch
                }

                val serialPort = driver.ports[0]
                serialPort.open(connection)
                serialPort.setParameters(9600, 8, UsbSerialPort.STOPBITS_1, UsbSerialPort.PARITY_NONE)
                serialPort.dtr = true
                serialPort.rts = true
                runCatching { serialPort.purgeHwBuffers(true, true) }
                port = serialPort
                LogManager.log(tag, "Port opened (9600 8N1)")

                if (initEcu(serialPort)) {
                    LogManager.log(tag, "ECU init OK")
                    _data.value = _data.value.copy(isConnected = true)
                    withContext(Dispatchers.Main) { onResult(true) }
                    startPolling()
                } else {
                    LogManager.log(tag, "ECU init failed (no valid response)")
                    disconnectPortOnly()
                    _data.value = _data.value.copy(isConnected = false)
                    withContext(Dispatchers.Main) { onResult(false) }
                }
            } catch (e: Exception) {
                LogManager.log(tag, "Connect error: ${e.message}")
                disconnectPortOnly()
                _data.value = _data.value.copy(isConnected = false)
                withContext(Dispatchers.Main) { onResult(false) }
            }
        }
    }

    private suspend fun initEcu(p: UsbSerialPort): Boolean = withContext(Dispatchers.IO) {
        val initCmd = byteArrayOf(0xFF.toByte(), 0xFF.toByte(), 0xEF.toByte())
        LogManager.log(tag, "-> INIT ${bytesToHex(initCmd)}")
        p.write(initCmd, 1000)
        delay(200)

        val response = readAvailable(p, firstTimeoutMs = 700, idleTimeoutMs = 120, maxBytes = 128)
        if (response.isEmpty()) {
            LogManager.log(tag, "<- INIT timeout (no data)")
            return@withLock false
        }
        LogManager.log(tag, "<- INIT (${response.size}b): ${bytesToHex(response)}")

        // Accept common patterns: 0x10 (ack) or echoed bytes containing 0x10.
        response.any { (it.toInt() and 0xFF) == 0x10 }
    }

    private fun startPolling() {
        LogManager.log(tag, "Polling started")
        scope.launch(ioDispatcher) {
            // Round-robin polling (Consult 1 is request/response, no continuous stream)
            val pollOrder = intArrayOf(0x00, 0x01, 0x0B, 0x08, 0x0C)
            var pollIndex = 0
            var rpmHigh = 0
            var rpmLow = 0
            var speedRaw = 0
            var tempRaw = 0
            var battRaw = 0
            var lastUiEmitMs = 0L
            var lastErrorLogMs = 0L

            while (isActive && _data.value.isConnected) {
                val loopStart = System.currentTimeMillis()
                try {
                    when (pollOrder[pollIndex]) {
                        0x00 -> rpmHigh = readRegister(0x00)
                        0x01 -> rpmLow = readRegister(0x01)
                        0x0B -> speedRaw = readRegister(0x0B)
                        0x08 -> tempRaw = readRegister(0x08)
                        0x0C -> battRaw = readRegister(0x0C)
                    }
                    pollIndex = (pollIndex + 1) % pollOrder.size

                    val now = System.currentTimeMillis()
                    // Emit latest snapshot at ~20 Hz (UI animates to 60 fps separately)
                    if (now - lastUiEmitMs >= 50L) {
                        val rpm = ((rpmHigh shl 8) or rpmLow) * 12.5f
                        val speed = speedRaw * 2f
                        val coolant = (tempRaw - 50).toFloat()
                        val batt = (battRaw * 80) / 1000f

                        _data.value = RealData(
                            rpm = rpm.coerceAtLeast(0f),
                            speed = speed.coerceAtLeast(0f),
                            coolant = coolant,
                            batt = batt,
                            isConnected = true
                        )
                        lastUiEmitMs = now
                    }

                    // Small pacing to avoid hammering adapter/ECU; tune with real hardware.
                    val elapsed = System.currentTimeMillis() - loopStart
                    val targetStepMs = 12L
                    if (elapsed < targetStepMs) delay(targetStepMs - elapsed)
                } catch (e: Exception) {
                    val now = System.currentTimeMillis()
                    if (now - lastErrorLogMs > 1000L) {
                        LogManager.log(tag, "Polling error: ")
                        lastErrorLogMs = now
                    }
                    _data.value = _data.value.copy(isConnected = false)
                    disconnectPortOnly()
                    break
                }
            }
            LogManager.log(tag, "Polling stopped")
        }
    }

    private suspend fun readRegister(register: Int): Int = portMutex.withLock {
        val p = port ?: return@withLock 0
        val cmd = byteArrayOf(0x5A.toByte(), register.toByte())

        p.write(cmd, 500)
        val response = readAvailable(p, firstTimeoutMs = 250, idleTimeoutMs = 60, maxBytes = 64)
        if (response.isEmpty()) return@withLock 0

        val value = parseRegisterResponse(register, response)
        if (value == null) {
            LogManager.log(tag, "Reg 0x${register.toHex()}: unexpected response (${response.size}b) ${bytesToHex(response)}")
            return@withLock 0
        }
        return@withLock value
    }
    private fun parseRegisterResponse(register: Int, bytes: ByteArray): Int? {
        val b = bytes.map { it.toInt() and 0xFF }
        if (b.isEmpty()) return null

        // Common Consult reply: [FF, FF, <reg>, <value>] or [FF, <reg>, <value>]
        for (i in 0 until b.size - 2) {
            val v = b[i]
            val r = b[i + 1]
            val value = b[i + 2]
            val isPrefix = (v == 0xFF || v == 0x00 || v == 0x5A)
            if (isPrefix && r == (register and 0xFF)) return value
        }

        // Some adapters may echo command [5A, reg, value, ...]
        for (i in 0 until b.size - 2) {
            if (b[i] == 0x5A && b[i + 1] == (register and 0xFF)) return b[i + 2]
        }

        // Fallbacks observed in simple adapters
        if (b.size == 1) return b[0]
        if (b.size == 2) return b[1]
        if (b[0] == (register and 0xFF) && b.size >= 2) return b[1]

        // Last resort: last byte often carries payload when echo/noise present
        return b.last()
    }

    suspend fun getDtcCodes(): List<String> = portMutex.withLock {
        val p = port ?: return@withLock emptyList()
        try {
            val cmd = byteArrayOf(0xD1.toByte()) // Consult DTC read command (common variant)
            LogManager.log(tag, "-> DTC ${bytesToHex(cmd)}")
            p.write(cmd, 1000)
            delay(150)

            val response = readAvailable(p, firstTimeoutMs = 700, idleTimeoutMs = 120, maxBytes = 256)
            if (response.isEmpty()) {
                LogManager.log(tag, "<- DTC timeout")
                return@withLock emptyList()
            }
            LogManager.log(tag, "<- DTC (${response.size}b): ${bytesToHex(response)}")

            val codes = parseDtcCodes(response)
            if (codes.isEmpty()) listOf("55") else codes
        } catch (e: Exception) {
            LogManager.log(tag, "DTC read error: ${e.message}")
            emptyList()
        }
    }

    private fun parseDtcCodes(bytes: ByteArray): List<String> {
        val b = bytes.map { it.toInt() and 0xFF }
        if (b.isEmpty()) return emptyList()

        // Drop obvious echoes/prefix noise and keep plausible DTC bytes.
        val cleaned = b.filter { it != 0xFF && it != 0xD1 && it != 0x5A }
        val result = mutableListOf<String>()
        for (value in cleaned) {
            if (value == 0x55) break
            if (value == 0x00) continue
            result += String.format("%02X", value)
        }
        return result.distinct()
    }

    suspend fun clearDtcCodes(): Boolean = portMutex.withLock {
        val p = port ?: return@withLock false
        try {
            val cmd = byteArrayOf(0xC1.toByte()) // Consult DTC clear command (common variant)
            LogManager.log(tag, "-> DTC CLEAR ${bytesToHex(cmd)}")
            p.write(cmd, 1000)
            delay(200)
            val response = readAvailable(p, firstTimeoutMs = 500, idleTimeoutMs = 100, maxBytes = 128)
            if (response.isNotEmpty()) {
                LogManager.log(tag, "<- DTC CLEAR (${response.size}b): ${bytesToHex(response)}")
            } else {
                LogManager.log(tag, "<- DTC CLEAR no response (may still be accepted)")
            }
            true
        } catch (e: Exception) {
            LogManager.log(tag, "DTC clear error: ${e.message}")
            false
        }
    }

    private fun readAvailable(
        p: UsbSerialPort,
        firstTimeoutMs: Int,
        idleTimeoutMs: Int,
        maxBytes: Int
    ): ByteArray {
        val out = ArrayList<Byte>(minOf(maxBytes, 64))
        var timeout = firstTimeoutMs

        while (out.size < maxBytes) {
            val toRead = minOf(readBuffer.size, maxBytes - out.size)
            val n = try {
                p.read(readBuffer, timeout, toRead)
            } catch (_: Exception) {
                break
            }
            if (n > 0) {
                for (i in 0 until n) out.add(readBuffer[i])
                timeout = idleTimeoutMs
            } else {
                break
            }
        }
        return out.toByteArray()
    }

    private fun disconnectPortOnly() {
        try { port?.close() } catch (_: Exception) {}
        port = null
    }

    fun disconnect() {
        LogManager.log(tag, "Disconnect requested")
        _data.value = RealData(isConnected = false)
        disconnectPortOnly()
    }

    fun close() {
        disconnect()
        try {
            if (permissionReceiverRegistered) {
                appContext.unregisterReceiver(permissionReceiver)
                permissionReceiverRegistered = false
            }
        } catch (_: Exception) {
        }
        scope.cancel()
    }

    private fun ensureReceiverRegistered() {
        if (permissionReceiverRegistered) return
        val filter = IntentFilter(actionUsbPermission)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            appContext.registerReceiver(permissionReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("DEPRECATION")
            appContext.registerReceiver(permissionReceiver, filter)
        }
        permissionReceiverRegistered = true
    }

    private fun bytesToHex(bytes: ByteArray): String {
        val sb = StringBuilder(bytes.size * 3)
        for (i in bytes.indices) {
            val v = bytes[i].toInt() and 0xFF
            sb.append(String.format("%02X", v))
            if (i != bytes.lastIndex) sb.append(' ')
        }
        return sb.toString()
    }

    private fun Int.toHex(): String = String.format("%02X", this and 0xFF)
}






