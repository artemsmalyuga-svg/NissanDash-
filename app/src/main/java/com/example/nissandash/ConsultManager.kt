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

data class RealData(
    val rpm: Float = 0f,
    val speed: Float = 0f,
    val coolant: Float = 0f,
    val batt: Float = 0f,
    val injPulseMs: Float = 0f,
    val isConnected: Boolean = false
)

/**
 * Consult 1 (DDL1) request/response protocol:
 *   init:   FF FF <id>            -> ~id
 *   cmd:    <cmd> [args]          -> ~cmd [args]   (echo, inverted command byte)
 *   stream: F0                    -> FF <count> <v1..vN> frames until stopped
 *   stop:   30                    -> CF / FE
 *
 * Live data is requested as one multi-register 5A stream, so all values come
 * from the same ECU frame instead of five unreliable single-register queries.
 */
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
    private var pollJob: Job? = null
    private var connectJob: Job? = null
    private var lastRawLogAtMs = 0L
    private var frameLogged = false
    @Volatile private var isConnecting = false

    // Registers needed for the dashboard, in frame order.
    // 00/01 = RPM, 0B = speed, 08 = coolant, 0C = battery,
    // 14/15 = injector LH pulse (ms = word/100), 22/23 = injector RH pulse.
    private val coreRegisters = intArrayOf(0x00, 0x01, 0x0B, 0x08, 0x0C)
    private val extendedRegisters = intArrayOf(0x00, 0x01, 0x0B, 0x08, 0x0C, 0x14, 0x15, 0x22, 0x23)
    // ЭБУ может отдать 5 (без форсунок), 7 (только LH) или 9 (LH+RH) значений.
    private var requestedRegCount = extendedRegisters.size
    private var extendedFailures = 0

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
        if (_data.value.isConnected || isConnecting) {
            LogManager.log(tag, "Connect ignored: already connected/connecting")
            onResult(_data.value.isConnected)
            return
        }
        connectInternal(onResult)
    }

    private fun connectInternal(onResult: (Boolean) -> Unit) {
        ensureReceiverRegistered()
        isConnecting = true

        val usbManager = appContext.getSystemService(Context.USB_SERVICE) as UsbManager
        val drivers = UsbSerialProber.getDefaultProber().findAllDrivers(usbManager)
        LogManager.log(tag, "USB drivers found: ${drivers.size}")

        if (drivers.isEmpty()) {
            LogManager.log(tag, "No USB serial device found. Check cable/OTG.")
            isConnecting = false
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
            isConnecting = false // re-enters from permission callback
            return
        }

        connectJob?.cancel()
        pollJob?.cancel()
        connectJob = scope.launch {
            try {
                disconnectPortOnly()
                LogManager.log(tag, "Opening USB port...")
                val connection = usbManager.openDevice(device) ?: run {
                    LogManager.log(tag, "openDevice() returned null")
                    isConnecting = false
                    withContext(Dispatchers.Main) { onResult(false) }
                    return@launch
                }

                val serialPort = driver.ports[0]
                serialPort.open(connection)
                serialPort.setParameters(9600, 8, UsbSerialPort.STOPBITS_1, UsbSerialPort.PARITY_NONE)
                // A32 interface expects DTR/RTS dropped after opening.
                serialPort.dtr = false
                serialPort.rts = false
                runCatching { serialPort.purgeHwBuffers(true, true) }
                port = serialPort
                LogManager.log(tag, "Port opened (9600 8N1)")

                if (initEcu(serialPort)) {
                    LogManager.log(tag, "ECU init OK")
                    _data.value = _data.value.copy(isConnected = true)
                    isConnecting = false
                    withContext(Dispatchers.Main) { onResult(true) }
                    startPolling()
                } else {
                    LogManager.log(tag, "ECU init failed (no valid response)")
                    disconnectPortOnly()
                    _data.value = _data.value.copy(isConnected = false)
                    isConnecting = false
                    withContext(Dispatchers.Main) { onResult(false) }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                LogManager.log(tag, "Connect error: ${e.message}")
                disconnectPortOnly()
                _data.value = _data.value.copy(isConnected = false)
                isConnecting = false
                withContext(Dispatchers.Main) { onResult(false) }
            }
        }
    }

    private suspend fun initEcu(p: UsbSerialPort): Boolean = portMutex.withLock {
        val initCmd = byteArrayOf(0xFF.toByte(), 0xFF.toByte(), 0xEF.toByte())
        // Spec notes init sometimes needs to be sent more than once.
        for (attempt in 1..3) {
            stopStream(p)
            drainInput(p)
            LogManager.log(tag, "-> INIT ${bytesToHex(initCmd)} (attempt $attempt)")
            p.write(initCmd, 1000)

            val out = ArrayList<Int>(8)
            val deadline = System.currentTimeMillis() + 400L
            while (System.currentTimeMillis() < deadline) {
                val remaining = (deadline - System.currentTimeMillis()).toInt().coerceAtLeast(1)
                val n = try {
                    p.read(readBuffer, readBuffer.size, minOf(remaining, 100))
                } catch (_: Exception) {
                    0
                }
                if (n > 0) {
                    for (i in 0 until n) out.add(readBuffer[i].toInt() and 0xFF)
                    // EF -> 10 (generic), ED -> 12 (A32); some ECUs prepend 00 00.
                    if (out.contains(0x10) || out.contains(0x12)) break
                } else if (out.isNotEmpty()) {
                    break
                }
            }
            LogManager.log(tag, "<- INIT (${out.size}b): ${bytesToHex(ByteArray(out.size) { out[it].toByte() })}")
            if (out.contains(0x10) || out.contains(0x12)) return@withLock true
            delay(150)
        }
        false
    }

    private fun startPolling() {
        pollJob?.cancel()
        LogManager.log(tag, "Polling started")
        pollJob = scope.launch(ioDispatcher) {
            var consecutiveFailures = 0
            var lastFailureLogMs = 0L
            var lastFrameLogMs = 0L

            while (isActive && _data.value.isConnected) {
                val loopStart = System.currentTimeMillis()
                try {
                    val snapshotStart = System.currentTimeMillis()
                    val snapshot = readLiveSnapshot()
                    val cycleMs = System.currentTimeMillis() - snapshotStart
                    if (snapshot != null) {
                        consecutiveFailures = 0
                        _data.value = snapshot.copy(isConnected = true)
                        val now = System.currentTimeMillis()
                        if (now - lastFrameLogMs > 3000L) {
                            lastFrameLogMs = now
                            LogManager.log(
                                tag,
                                "Live: rpm=${snapshot.rpm.toInt()} speed=${snapshot.speed.toInt()} " +
                                    "coolant=${snapshot.coolant.toInt()} batt=${String.format("%.1f", snapshot.batt)} " +
                                    "inj=${String.format("%.2f", snapshot.injPulseMs)}ms cycle=${cycleMs}ms"
                            )
                        }
                    } else {
                        consecutiveFailures++
                        val now = System.currentTimeMillis()
                        if (now - lastFailureLogMs > 2000L) {
                            lastFailureLogMs = now
                            LogManager.log(tag, "No valid frame (attempt $consecutiveFailures), retrying")
                        }
                        if (consecutiveFailures >= 8) {
                            LogManager.log(tag, "ECU stopped responding, reinitializing")
                            port?.let { initEcu(it) }
                            consecutiveFailures = 0
                        }
                    }

                    val elapsed = System.currentTimeMillis() - loopStart
                    val targetStepMs = 30L
                    if (elapsed < targetStepMs) delay(targetStepMs - elapsed)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    LogManager.log(tag, "Polling error: ${e.message}")
                    _data.value = _data.value.copy(isConnected = false)
                    disconnectPortOnly()
                    break
                }
            }
            LogManager.log(tag, "Polling stopped")
        }
    }

    /**
     * Sends one multi-register 5A request + F0, reads the first FF frame,
     * then stops the stream with 30. Echo bytes may arrive fragmented (FTDI
     * latency), so we never require a contiguous echo — the frame length byte
     * is the only synchronization point.
     */
    private suspend fun readLiveSnapshot(): RealData? = portMutex.withLock {
        val p = port ?: return@withLock null

        for (attempt in 1..2) {
            val regs = extendedRegisters.copyOfRange(0, requestedRegCount)
            val cmd = ByteArray(regs.size * 2 + 1)
            var idx = 0
            for (reg in regs) {
                cmd[idx++] = 0x5A.toByte()
                cmd[idx++] = reg.toByte()
            }
            cmd[idx] = 0xF0.toByte()

            stopStream(p)
            p.write(cmd, 500)
            val frame = readFrame(p, 900)
            stopStream(p)
            if (frame == null || frame.count < coreRegisters.size || frame.count > extendedRegisters.size) {
                if (requestedRegCount > coreRegisters.size) {
                    extendedFailures++
                    if (extendedFailures >= 3) {
                        requestedRegCount = coreRegisters.size
                        LogManager.log(tag, "Injector registers unsupported: using core registers only")
                    }
                }
                val now = System.currentTimeMillis()
                if (now - lastRawLogAtMs > 2000L) {
                    lastRawLogAtMs = now
                    LogManager.log(
                        tag,
                        "Frame invalid (attempt $attempt): echo=${bytesToHex(frame?.prefix ?: byteArrayOf())} " +
                            "frame=${frame?.let { bytesToHex(it.toBytes()) } ?: "none"}"
                    )
                }
                continue
            }
            if (frame.count != requestedRegCount) {
                LogManager.log(tag, "ECU returned ${frame.count} values (requested ${requestedRegCount})")
                requestedRegCount = frame.count
            }
            extendedFailures = 0

            val v = frame.payload.map { it.toInt() and 0xFF }
            val rpm = ((v[0] shl 8) or v[1]) * 12.5f
            val speed = v[2] * 2f
            val coolant = (v[3] - 50).toFloat()
            val batt = v[4] * 80 / 1000f
            val lhPulse = if (v.size >= 7) ((v[5] shl 8) or v[6]) / 100f else 0f
            val rhPulse = if (v.size >= 9) ((v[7] shl 8) or v[8]) / 100f else 0f
            val injPulseMs = when {
                v.size >= 9 -> (lhPulse + rhPulse) / 2f
                v.size >= 7 -> lhPulse
                else -> 0f
            }
            val now = System.currentTimeMillis()
            if (!frameLogged || now - lastRawLogAtMs > 3000L) {
                frameLogged = true
                lastRawLogAtMs = now
                LogManager.log(tag, "-> LIVE ${bytesToHex(cmd)}")
                LogManager.log(tag, "<- FRAME ${bytesToHex(frame.toBytes())} (echo ${bytesToHex(frame.prefix)})")
            }
            return@withLock RealData(
                rpm = rpm.coerceAtLeast(0f),
                speed = speed.coerceAtLeast(0f),
                coolant = coolant,
                batt = batt,
                injPulseMs = injPulseMs,
                isConnected = true
            )
        }
        null
    }

    suspend fun getDtcCodes(): List<String> = portMutex.withLock {
        val p = port ?: return@withLock emptyList()
        val cmd = byteArrayOf(0xD1.toByte(), 0xF0.toByte())
        LogManager.log(tag, "-> DTC ${bytesToHex(cmd)}")
        stopStream(p)
        p.write(cmd, 500)
        val frame = readFrame(p, 900)
        stopStream(p)
        if (frame == null) {
            LogManager.log(tag, "<- DTC timeout")
            return@withLock emptyList()
        }
        LogManager.log(tag, "<- DTC (${frame.count}b): ${bytesToHex(frame.toBytes())}")
        // D1 returns (code, start) pairs; 55 = no malfunction.
        val b = frame.payload.map { it.toInt() and 0xFF }
        val codes = mutableListOf<String>()
        var i = 0
        while (i + 1 < b.size) {
            if (b[i] == 0x55) {
                codes += "55"
                break
            }
            if (b[i] != 0x00) codes += String.format("%02X", b[i])
            i += 2
        }
        codes.ifEmpty { listOf("55") }
    }

    suspend fun clearDtcCodes(): Boolean = portMutex.withLock {
        val p = port ?: return@withLock false
        val cmd = byteArrayOf(0xC1.toByte(), 0xF0.toByte())
        LogManager.log(tag, "-> DTC CLEAR ${bytesToHex(cmd)}")
        stopStream(p)
        p.write(cmd, 500)
        val frame = readFrame(p, 600)
        stopStream(p)
        if (frame != null) LogManager.log(tag, "<- DTC CLEAR ${bytesToHex(frame.toBytes())}")
        true
    }

    /** Send 30 and drain until CF/FE ack or silence. Call before every command. */
    private fun stopStream(p: UsbSerialPort) {
        try {
            p.write(byteArrayOf(0x30.toByte()), 200)
            val deadline = System.currentTimeMillis() + 100L
            while (System.currentTimeMillis() < deadline) {
                val remaining = (deadline - System.currentTimeMillis()).toInt().coerceAtLeast(1)
                val n = p.read(readBuffer, readBuffer.size, minOf(remaining, 40))
                if (n <= 0) break
                var sawAck = false
                for (i in 0 until n) {
                    val v = readBuffer[i].toInt() and 0xFF
                    if (v == 0xCF || v == 0xFE) sawAck = true
                }
                if (sawAck) break
            }
        } catch (_: Exception) {
            // ignore
        }
        drainInput(p)
    }

    /** Reads a stream frame [FF, count, d1..dN], parsing strictly by the length byte. */
    private fun readFrame(p: UsbSerialPort, timeoutMs: Int): ConsultFrame? {
        val buf = ArrayList<Int>(128)
        val prefix = ArrayList<Int>(32)
        val deadline = System.currentTimeMillis() + timeoutMs.toLong()

        while (System.currentTimeMillis() < deadline) {
            val ffIndex = buf.indexOf(0xFF)
            if (ffIndex > 0) {
                // Bytes before FF are echo (A5 <reg>...) or leftover stream noise.
                repeat(ffIndex) {
                    val b = buf.removeAt(0)
                    if (prefix.size < 32) prefix.add(b)
                }
                continue
            }
            if (ffIndex == 0 && buf.size >= 2) {
                val count = buf[1]
                if (count !in 1..60) {
                    buf.removeAt(0)
                    continue
                }
                if (buf.size >= 2 + count) {
                    val payload = ByteArray(count) { buf[2 + it].toByte() }
                    return ConsultFrame(count, payload, ByteArray(prefix.size) { prefix[it].toByte() })
                }
            }

            val remaining = (deadline - System.currentTimeMillis()).toInt().coerceAtLeast(1)
            val n = try {
                p.read(readBuffer, readBuffer.size, minOf(remaining, 120))
            } catch (_: Exception) {
                0
            }
            if (n > 0) {
                for (i in 0 until n) buf.add(readBuffer[i].toInt() and 0xFF)
                if (buf.size > 256) buf.subList(0, buf.size - 128).clear()
            }
        }
        return null
    }

    private fun drainInput(p: UsbSerialPort) {
        try {
            repeat(2) {
                val n = p.read(readBuffer, readBuffer.size, 15)
                if (n <= 0) return
            }
        } catch (_: Exception) {
            // ignore
        }
    }

    private fun disconnectPortOnly() {
        try { port?.close() } catch (_: Exception) {}
        port = null
    }

    fun disconnect() {
        LogManager.log(tag, "Disconnect requested")
        pollJob?.cancel()
        connectJob?.cancel()
        isConnecting = false
        requestedRegCount = extendedRegisters.size
        extendedFailures = 0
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

    private data class ConsultFrame(val count: Int, val payload: ByteArray, val prefix: ByteArray = byteArrayOf()) {
        fun toBytes(): ByteArray = byteArrayOf(0xFF.toByte(), count.toByte()) + payload
    }
}
