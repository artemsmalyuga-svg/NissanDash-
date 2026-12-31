package com.example.nissandash

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.res.Configuration
import android.graphics.Color as AndroidColor
import android.graphics.drawable.ColorDrawable
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Bundle
import android.os.SystemClock
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.random.Random

// --- Цвета VFD ---
val VfdMain = Color(0xFFF0F8FF)
val VfdGlow = Color(0xCCF0F8FF)
val VfdRed = Color(0xFFFF1A1A)
val VfdAmber = Color(0xFFFFAA00)
val VfdGreen = Color(0xFF00FF41)
val BgDash = Color(0xFF1A1A1A)
val BgPanel = Color(0xFF050505)
val BorderColor = Color(0xFF222222)
val InsetBg = Color.Black
val BoxShape = RoundedCornerShape(4.dp)

// --- Коды DTC (базовый справочник) ---
val dtcDatabase = mapOf(
    "11" to "Датчик положения коленвала (CAS)",
    "12" to "Датчик массового расхода воздуха (MAF)",
    "13" to "Датчик температуры ОЖ",
    "14" to "Датчик скорости автомобиля",
    "21" to "Пропуски зажигания",
    "34" to "Датчик детонации",
    "43" to "Датчик положения дроссельной заслонки",
    "55" to "Ошибок нет"
)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        window.setBackgroundDrawable(ColorDrawable(AndroidColor.BLACK))
        window.decorView.setBackgroundColor(AndroidColor.BLACK)

        // Экран не гаснет, пока дашборд на переднем плане; в фоне флаг снимается.
        lifecycle.addObserver(LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                Lifecycle.Event.ON_PAUSE -> window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                else -> Unit
            }
        })

        setContent {
            Surface(modifier = Modifier.fillMaxSize(), color = Color.Black) {
                DashboardScreen()
            }
        }
    }
}

data class AppSettings(
    val tankCapacity: Float = 50f,
    val fuelFactor: Float = 1.2f,
    val injectorCcMin: Float = 250f,
    val cylinders: Int = 4,
    val tireWidth: Float = 195f,
    val tireAspect: Float = 60f,
    val tireRim: Float = 15f,
    val gear1: Float = 3.33f,
    val gear2: Float = 1.90f,
    val gear3: Float = 1.28f,
    val gear4: Float = 0.96f,
    val gear5: Float = 0.75f,
    val finalDrive: Float = 4.17f
)

data class DashState(
    val rpm: Float = 0f,
    val speed: Float = 0f,
    val gear: String = "N",
    val coolant: Float = 0f,
    val batt: Float = 0f,
    val trip: Float = 0f,
    val time: String = "12:00",
    val avgCons: String = "--.-",
    val instantCons: String = "--.-",
    val fuelFlowLph: Float = 0f,
    val range: Int = 0
)

data class TripRecord(val time: String, val distKm: Float, val fuelL: Float, val minutes: Int) {
    val avgL100: Float get() = if (distKm >= 0.1f) fuelL / distKm * 100f else 0f
}

data class ScanUiState(
    val done: Int = 0,
    val total: Int = 0,
    val probes: List<RegisterProbe> = emptyList(),
    val running: Boolean = true
)

@Composable
fun DashboardScreen() {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("nissan_dash_prefs", Context.MODE_PRIVATE) }
    val coroutineScope = rememberCoroutineScope()

    val consultManager = remember { ConsultManager(context) }
    val gpsProvider = remember { GpsSpeedProvider(context) }
    DisposableEffect(consultManager, gpsProvider) {
        onDispose {
            gpsProvider.stop()
            consultManager.close()
        }
    }

    val realData by consultManager.data.collectAsState()
    val linkStats by consultManager.linkStats.collectAsState()
    val autoDtc by consultManager.dtcCodes.collectAsState()
    var useGpsSpeed by remember { mutableStateOf(prefs.getBoolean("gpsSpeed", true)) }
    val requestLocationPermission = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted && useGpsSpeed) gpsProvider.start()
    }
    LaunchedEffect(useGpsSpeed) {
        if (!useGpsSpeed) {
            gpsProvider.stop()
        } else if (gpsProvider.hasPermission()) {
            gpsProvider.start()
        } else {
            requestLocationPermission.launch(Manifest.permission.ACCESS_FINE_LOCATION)
        }
    }

    val activeDtcCodes = remember { mutableStateListOf<String>() }
    var isReadingDtc by remember { mutableStateOf(false) }
    var showDiagnostics by remember { mutableStateOf(false) }
    var showTrips by remember { mutableStateOf(false) }
    var showRefuel by remember { mutableStateOf(false) }
    var refuelLiters by remember { mutableStateOf("") }
    var tripHistory by remember { mutableStateOf(loadTripHistory(prefs)) }
    var scanState by remember { mutableStateOf<ScanUiState?>(null) }
    var refuelToken by remember { mutableIntStateOf(0) }
    var ambientLux by remember { mutableFloatStateOf(10000f) }

    // Датчик освещённости для авто-ночного режима (если есть на устройстве)
    DisposableEffect(context) {
        val sensorManager = context.getSystemService(Context.SENSOR_SERVICE) as SensorManager
        val light = sensorManager.getDefaultSensor(Sensor.TYPE_LIGHT)
        var listener: SensorEventListener? = null
        if (light != null) {
            listener = object : SensorEventListener {
                override fun onSensorChanged(event: SensorEvent) {
                    ambientLux = event.values[0]
                }
                override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
            }
            sensorManager.registerListener(listener, light, SensorManager.SENSOR_DELAY_NORMAL)
        }
        onDispose { listener?.let { sensorManager.unregisterListener(it) } }
    }

    LaunchedEffect(autoDtc) {
        if (autoDtc.isNotEmpty()) {
            activeDtcCodes.clear()
            activeDtcCodes.addAll(autoDtc)
        }
    }

    // Демо-режим (выключается при подключении USB)
    var isDemoMode by remember { mutableStateOf(false) }

    // === Настройки ===
    var settings by remember {
        mutableStateOf(
            AppSettings(
                tankCapacity = prefs.getFloat("tank", 50f),
                fuelFactor = prefs.getFloat("fuelFactor", 1.2f),
                injectorCcMin = prefs.getFloat("injCc", 250f),
                cylinders = prefs.getInt("cyl", 4),
                tireWidth = prefs.getFloat("tireW", 195f),
                tireAspect = prefs.getFloat("tireA", 60f),
                tireRim = prefs.getFloat("tireR", 15f),
                gear1 = prefs.getFloat("g1", 3.33f),
                gear2 = prefs.getFloat("g2", 1.90f),
                gear3 = prefs.getFloat("g3", 1.28f),
                gear4 = prefs.getFloat("g4", 0.96f),
                gear5 = prefs.getFloat("g5", 0.75f),
                finalDrive = prefs.getFloat("fd", 4.17f)
            )
        )
    }

    // === Сохраняемые значения ===
    var currentFuel by remember { mutableStateOf(prefs.getFloat("currentFuel", 20f)) }
    // Double обязателен: на ODO ~350 000 шаг Float = 0.03125 км и прибавка за кадр теряется
    var currentOdo by remember { mutableStateOf(loadSavedOdo(prefs)) }

    var state by remember { mutableStateOf(DashState()) }
    var mode by remember { mutableStateOf("idle") } // idle / rev / drive
    // Авто (по времени суток), с ручным переопределением: авто → день → ночь → авто
    var nightModeSetting by remember { mutableStateOf(prefs.getString("nightMode", "auto") ?: "auto") }
    var showSettings by remember { mutableStateOf(false) }
    var showLog by remember { mutableStateOf(false) }
    var prefsRevision by remember { mutableIntStateOf(0) }

    val dateFormat = remember { SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()) }
    var lastDateStr by remember { mutableStateOf(dateFormat.format(Date()).substring(0, 10)) }

    fun recordTrip(distKm: Float, fuelL: Float, seconds: Float) {
        if (distKm < 0.2f) return
        val rec = TripRecord(
            time = dateFormat.format(Date()),
            distKm = distKm,
            fuelL = fuelL,
            minutes = (seconds / 60f).roundToInt()
        )
        val updated = (tripHistory + rec).takeLast(20)
        tripHistory = updated
        saveTripHistory(prefs, updated)
        LogManager.log("Trip", "Saved ${"%.1f".format(rec.distKm)} km, ${"%.2f".format(rec.fuelL)} l, ${rec.minutes} min")
    }

    val applyRefuel = { added: Float ->
        val tank = settings.tankCapacity
        val actualAdded = added.coerceIn(0f, (tank - currentFuel).coerceAtLeast(0f))
        val newFuel = currentFuel + actualAdded
        currentFuel = newFuel
        prefs.edit().putFloat("currentFuel", newFuel).apply()
        prefsRevision++
        refuelToken++
        showRefuel = false
        refuelLiters = ""
        LogManager.log(
            "Fuel",
            "Refuel +${String.format(Locale.US, "%.2f", actualAdded)} l -> ${String.format(Locale.US, "%.1f", newFuel)} l, trip saved/reset"
        )
    }
    val openRefuel = {
        refuelLiters = ""
        showRefuel = true
    }

    val latestRealData by rememberUpdatedState(realData)
    val latestSettings by rememberUpdatedState(settings)
    val latestFuel by rememberUpdatedState(currentFuel)
    val latestOdo by rememberUpdatedState(currentOdo)
    val latestState by rememberUpdatedState(state)
    val latestMode by rememberUpdatedState(mode)
    val latestDemoMode by rememberUpdatedState(isDemoMode)
    val latestUseGpsSpeed by rememberUpdatedState(useGpsSpeed)
    val latestPrefsRevision by rememberUpdatedState(prefsRevision)
    val latestRefuelToken by rememberUpdatedState(refuelToken)

    val isNightMode = when (nightModeSetting) {
        "day" -> false
        "night" -> true
        else -> isNightTime() || ambientLux < 20f
    }

    val vfdColor = if (isNightMode) Color(0xFF7A8B99) else VfdMain
    val vfdGlowColor = if (isNightMode) Color(0x00FFFFFF) else VfdGlow
    val bgInner = if (isNightMode) Color(0xFF020202) else BgPanel
    val isLandscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE

    // Авто-выключение демо при подключении USB
    LaunchedEffect(realData.isConnected) {
        if (realData.isConnected) {
            isDemoMode = false
        }
    }

    // Сброс показаний когда нет данных (и не демо)
    LaunchedEffect(isDemoMode, realData.isConnected) {
        if (!isDemoMode && !realData.isConnected) {
            state = state.copy(
                rpm = 0f,
                speed = 0f,
                gear = "N",
                coolant = 0f,
                batt = 0f
            )
        }
    }

    // Главный цикл обновления UI/демо (60 fps для плавной анимации стрелок/значений)
    LaunchedEffect(Unit) {
        var phase = 0f
        var sessionDist = 0.0
        var sessionFuel = 0.0
        var sourceTag = ""
        var saveCounter = 0
        var demoTemp = 40.0f
        var demoBatt = 12.0f
        var fuel = latestFuel.toDouble()
        var odo = latestOdo
        var trip = latestState.trip.toDouble()
        var avgText = latestState.avgCons
        var rangeVal = latestState.range
        var lastFrameNs = 0L
        var lastPrefsRevision = 0
        var prevSpeed = 0f
        var smoothAccel = 0f
        var fallbackWarned = false
        var driveSecondsF = 0f
        var lastRefuelToken = 0
        var instantText = "--.-"

        // Не привязываемся к withFrameNanos: в фоне (когда открыт навигатор/чат) кадры UI не идут,
        // а пробег и расход топлива должны продолжать считаться по реальному времени.
        while (isActive) {
            val nowNs = SystemClock.elapsedRealtimeNanos()
            if (lastFrameNs == 0L) {
                lastFrameNs = nowNs
                delay(16L)
                continue
            }
            val dt = ((nowNs - lastFrameNs).coerceAtMost(2_000_000_000L)) / 1_000_000_000f
            lastFrameNs = nowNs
            phase += dt
            saveCounter++

            val nowStr = dateFormat.format(Date())
            val currentDate = nowStr.substring(0, 10)
            val currentTime = nowStr.substring(11, 16)

            // Сброс TRIP в новый день с сохранением поездки в журнал
            if (currentDate != lastDateStr) {
                recordTrip(sessionDist.toFloat(), sessionFuel.toFloat(), driveSecondsF)
                trip = 0.0
                sessionDist = 0.0
                sessionFuel = 0.0
                driveSecondsF = 0f
                lastDateStr = currentDate
            }

            // Заправка: фиксируем поездку и начинаем новую
            if (latestRefuelToken != lastRefuelToken) {
                lastRefuelToken = latestRefuelToken
                recordTrip(sessionDist.toFloat(), sessionFuel.toFloat(), driveSecondsF)
                sessionDist = 0.0
                sessionFuel = 0.0
                driveSecondsF = 0f
                trip = 0.0
                avgText = "--.-"
                instantText = "--.-"
                rangeVal = 0
                sourceTag = ""
            }

            // Синхронизация только при ручном изменении настроек, чтобы не терять накопленный пробег
            if (latestPrefsRevision != lastPrefsRevision) {
                lastPrefsRevision = latestPrefsRevision
                fuel = latestFuel.toDouble()
                odo = latestOdo
            }

            val rd = latestRealData
            val s = latestSettings
            val demo = latestDemoMode
            val gpsSpeed = if (latestUseGpsSpeed) gpsProvider.freshSpeedKmh() else null
            val newSource = when {
                rd.isConnected -> "usb"
                demo -> "demo"
                else -> "idle"
            }
            if (newSource != sourceTag) {
                recordTrip(sessionDist.toFloat(), sessionFuel.toFloat(), driveSecondsF)
                sessionDist = 0.0
                sessionFuel = 0.0
                driveSecondsF = 0f
                avgText = "--.-"
                instantText = "--.-"
                rangeVal = 0
                sourceTag = newSource
            }

            if (rd.isConnected) {
                // GPS даёт скорость чаще и плавнее; при потере фикса — скорость из ЭБУ.
                val displaySpeed = gpsSpeed ?: rd.speed
                val rawAccel = ((displaySpeed - prevSpeed) / 3.6f) / dt.coerceAtLeast(0.016f)
                prevSpeed = displaySpeed
                smoothAccel += (rawAccel.coerceIn(-3f, 3f) - smoothAccel) * 0.15f

                val gear = calculateGear(displaySpeed, rd.rpm, s)
                val distFrame = (displaySpeed.toDouble() / 3600.0) * dt.toDouble()
                sessionDist += distFrame
                odo += distFrame
                trip += distFrame
                if (rd.rpm > 300f) driveSecondsF += dt

                val flowLph = if (rd.injPulseMs > 0f) {
                    fuelFlowLph(rd.rpm, rd.injPulseMs, s.cylinders, s.injectorCcMin)
                } else {
                    if (!fallbackWarned) {
                        fallbackWarned = true
                        LogManager.log("Fuel", "Injector pulse unavailable, using estimated flow (factor=${s.fuelFactor})")
                    }
                    estimatedFlowLph(rd.rpm, displaySpeed, smoothAccel, rd.coolant, s.fuelFactor)
                }
                val fuelUsed = flowLph.toDouble() * (dt.toDouble() / 3600.0)
                sessionFuel += fuelUsed
                fuel = (fuel - fuelUsed).coerceAtLeast(0.0)
                val (avg, range) = avgAndRange(sessionDist.toFloat(), sessionFuel.toFloat(), fuel.toFloat())
                avgText = avg
                rangeVal = range
                instantText = if (displaySpeed >= 5f && flowLph > 0f) {
                    String.format(Locale.US, "%.1f", (flowLph / displaySpeed * 100f).coerceIn(0f, 99.9f))
                } else "--.-"

                if (gpsSpeed != null && saveCounter % 600 == 0) {
                    LogManager.log(
                        "GpsSpeed",
                        "GPS ${String.format(Locale.US, "%.1f", gpsSpeed)} km/h (ECU ${rd.speed.toInt()})"
                    )
                }

                state = latestState.copy(
                    rpm = rd.rpm.coerceAtLeast(0f),
                    speed = displaySpeed.coerceAtLeast(0f),
                    coolant = rd.coolant,
                    batt = rd.batt,
                    gear = gear,
                    time = currentTime,
                    trip = trip.toFloat(),
                    avgCons = avgText,
                    instantCons = instantText,
                    fuelFlowLph = flowLph,
                    range = rangeVal
                )
                currentOdo = odo
            } else if (demo) {
                val targetRpm = when (latestMode) {
                    "idle" -> 850f + sin(phase * 2) * 30f
                    "rev" -> {
                        val c = (phase % 3f) / 3f
                        if (c < 0.5f) 850f + (c * 2f) * 7000f else 850f + (1f - (c - 0.5f) * 2f) * 7000f
                    }
                    "drive" -> {
                        val dc = (phase % 24f) / 24f
                        when {
                            dc < 0.1f -> 850f
                            dc < 0.6f -> 2000f + ((dc - 0.1f) / 0.5f) * 4000f
                            else -> 3400f + sin(phase) * 50f
                        }
                    }
                    else -> 0f
                }

                val targetSpeed = when (latestMode) {
                    "idle", "rev" -> 0f
                    "drive" -> {
                        val dc = (phase % 24f) / 24f
                        when {
                            dc < 0.1f -> 0f
                            dc < 0.6f -> ((dc - 0.1f) / 0.5f) * 140f
                            else -> 140f + sin(phase) * 2f
                        }
                    }
                    else -> 0f
                }

                val cRpm = latestState.rpm + (targetRpm - latestState.rpm) * 0.20f
                val cSpeed = latestState.speed + (targetSpeed - latestState.speed) * 0.10f

                val targetTemp = 90f + sin(phase * 0.5f) * 2f
                demoTemp += (targetTemp - demoTemp) * 0.01f
                if (latestMode == "rev" && phase > 10f) demoTemp += 0.2f
                if (demoTemp < 40f) demoTemp = 40f

                val targetBatt = 12.2f + (cRpm / 8000f) * 2.0f + (Random.nextFloat() * 0.1f - 0.05f)
                demoBatt += (targetBatt - demoBatt) * 0.1f
                if (cRpm > 7000f) demoBatt = 15.2f
                if (latestMode == "idle" && demoBatt < 11.5f) demoBatt = 12.0f

                val distFrame = (cSpeed.toDouble() / 3600.0) * dt.toDouble()
                sessionDist += distFrame
                odo += distFrame
                trip += distFrame
                if (cRpm > 300f) driveSecondsF += dt

                val demoInjMs = 1.2f + (cRpm / 8000f) * 6.5f
                val demoFlow = fuelFlowLph(cRpm, demoInjMs, s.cylinders, s.injectorCcMin)
                val fuelUsed = demoFlow.toDouble() * (dt.toDouble() / 3600.0)
                sessionFuel += fuelUsed
                fuel = (fuel - fuelUsed).coerceAtLeast(0.0)
                val (avg, range) = avgAndRange(sessionDist.toFloat(), sessionFuel.toFloat(), fuel.toFloat())
                avgText = avg
                rangeVal = range
                instantText = if (cSpeed >= 5f && demoFlow > 0f) {
                    String.format(Locale.US, "%.1f", (demoFlow / cSpeed * 100f).coerceIn(0f, 99.9f))
                } else "--.-"

                val gear = calculateGear(cSpeed, cRpm, s)

                state = latestState.copy(
                    rpm = cRpm,
                    speed = cSpeed,
                    gear = gear,
                    coolant = demoTemp,
                    batt = demoBatt,
                    trip = trip.toFloat(),
                    time = currentTime,
                    avgCons = avgText,
                    instantCons = instantText,
                    fuelFlowLph = demoFlow,
                    range = rangeVal
                )
                currentOdo = odo
            } else {
                instantText = "--.-"
                state = latestState.copy(
                    time = currentTime,
                    trip = trip.toFloat(),
                    avgCons = avgText,
                    instantCons = "--.-",
                    fuelFlowLph = 0f,
                    range = rangeVal
                )
            }

            // Сохраняем ODO/топливо чаще (~2 раза в секунду), чтобы не терять короткие поездки
            if (saveCounter % 30 == 0) {
                currentFuel = fuel.toFloat()
                currentOdo = odo
                prefs.edit()
                    .putFloat("currentFuel", fuel.toFloat())
                    .putString("savedOdo", odo.toString())
                    .apply()
            }
            delay(16L)
        }
    }

    val textStyle = TextStyle(
        fontFamily = FontFamily.Monospace,
        color = vfdColor,
        shadow = Shadow(color = vfdGlowColor, blurRadius = 5f)
    )
    val tachHeight = if (isLandscape) 80.dp else 120.dp
    val hasErrors = activeDtcCodes.any { it != "55" }

    val isLowFuel = currentFuel <= 10f
    val isOverheating = state.coolant > 105f
    val isOvercharging = state.batt > 15.0f
    val isLowBattery = state.batt in 0.1f..11.5f
    val alerts = buildList {
        if (hasErrors) add(VfdRed to "CHECK ERR")
        if (isOverheating) add(VfdRed to "ПЕРЕГРЕВ ${state.coolant.toInt()}°C")
        if (isLowBattery) add(VfdRed to "АКБ ${String.format(Locale.US, "%.1f", state.batt)} В")
        if (isOvercharging) add(VfdAmber to "ЗАРЯД ${String.format(Locale.US, "%.1f", state.batt)} В")
        if (isLowFuel) add(VfdAmber to "ТОПЛИВО ${String.format(Locale.US, "%.1f", currentFuel)} л")
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .padding(if (isLandscape) 8.dp else 12.dp),
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(BgDash, RoundedCornerShape(12.dp))
                .padding(4.dp)
                .background(bgInner, RoundedCornerShape(8.dp))
                .padding(if (isLandscape) 12.dp else 16.dp)
        ) {
            Column(
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.SpaceBetween,
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                // Верхняя панель
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        val nightLabel = when (nightModeSetting) {
                            "day" -> "День"
                            "night" -> "Ночь"
                            else -> if (isNightMode) "Авто·Ночь" else "Авто·День"
                        }
                        Text(
                            nightLabel,
                            color = if (nightModeSetting == "auto") Color.Gray else VfdAmber,
                            fontSize = 10.sp,
                            modifier = Modifier
                                .border(1.dp, if (nightModeSetting == "auto") BorderColor else VfdAmber, BoxShape)
                                .clickable {
                                    nightModeSetting = when (nightModeSetting) {
                                        "auto" -> "day"
                                        "day" -> "night"
                                        else -> "auto"
                                    }
                                    prefs.edit().putString("nightMode", nightModeSetting).apply()
                                }
                                .padding(horizontal = 6.dp, vertical = 4.dp)
                        )

                        val gpsState = when {
                            !useGpsSpeed -> "GPS×"
                            !gpsProvider.hasPermission() -> "GPS!"
                            gpsProvider.isFresh -> "GPS"
                            else -> "GPS…"
                        }
                        val gpsColor = when {
                            !useGpsSpeed -> Color.Gray
                            !gpsProvider.hasPermission() -> VfdRed
                            gpsProvider.isFresh -> VfdGreen
                            else -> VfdAmber
                        }
                        Text(
                            text = gpsState,
                            color = gpsColor,
                            fontSize = 10.sp,
                            modifier = Modifier
                                .border(1.dp, if (useGpsSpeed) gpsColor else BorderColor, BoxShape)
                                .clickable {
                                    useGpsSpeed = !useGpsSpeed
                                    prefs.edit().putBoolean("gpsSpeed", useGpsSpeed).apply()
                                    if (useGpsSpeed && !gpsProvider.hasPermission()) {
                                        requestLocationPermission.launch(Manifest.permission.ACCESS_FINE_LOCATION)
                                    }
                                }
                                .padding(horizontal = 6.dp, vertical = 4.dp)
                        )

                        Text(
                            text = "Демо",
                            color = if (isDemoMode) VfdAmber else Color.Gray,
                            fontSize = 10.sp,
                            modifier = Modifier
                                .border(1.dp, if (isDemoMode) VfdAmber else BorderColor, BoxShape)
                                .clickable {
                                    isDemoMode = !isDemoMode
                                    if (isDemoMode) mode = "idle"
                                }
                                .padding(horizontal = 6.dp, vertical = 4.dp)
                        )
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        val usbColor = when {
                            linkStats.reconnecting -> VfdAmber
                            realData.isConnected -> VfdGreen
                            else -> Color.Gray
                        }
                        Text(
                            text = when {
                                linkStats.reconnecting -> "USB…"
                                realData.isConnected -> "USB OK"
                                else -> "USB"
                            },
                            color = usbColor,
                            fontSize = 10.sp,
                            modifier = Modifier
                                .border(1.dp, if (realData.isConnected || linkStats.reconnecting) usbColor else BorderColor, BoxShape)
                                .clickable {
                                    if (!realData.isConnected) {
                                        consultManager.connect { success ->
                                            if (success) {
                                                isDemoMode = false
                                            }
                                        }
                                    } else {
                                        consultManager.disconnect()
                                    }
                                }
                                .padding(horizontal = 6.dp, vertical = 4.dp)
                        )
                        Text(
                            "LOG",
                            color = Color.Gray,
                            fontSize = 10.sp,
                            modifier = Modifier
                                .border(1.dp, BorderColor, BoxShape)
                                .clickable { showLog = true }
                                .padding(horizontal = 6.dp, vertical = 4.dp)
                        )
                        Text(
                            "ДИАГ",
                            color = Color.Gray,
                            fontSize = 10.sp,
                            modifier = Modifier
                                .border(1.dp, BorderColor, BoxShape)
                                .clickable { showDiagnostics = true }
                                .padding(horizontal = 6.dp, vertical = 4.dp)
                        )
                        Text(
                            "SET",
                            color = Color.Gray,
                            fontSize = 10.sp,
                            modifier = Modifier
                                .border(1.dp, BorderColor, BoxShape)
                                .clickable { showSettings = true }
                                .padding(horizontal = 6.dp, vertical = 4.dp)
                        )
                    }
                }

                // Заправка, статус связи, мгновенный расход и предупреждения
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        "ЗАПРАВКА",
                        color = VfdAmber,
                        fontSize = 9.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier
                            .border(1.dp, VfdAmber, BoxShape)
                            .clickable { openRefuel() }
                            .padding(horizontal = 6.dp, vertical = 3.dp)
                    )
                    if (realData.isConnected || isDemoMode) {
                        Text(
                            String.format(Locale.US, "%.1f л/ч", state.fuelFlowLph),
                            color = vfdColor,
                            fontSize = 9.sp,
                            fontFamily = FontFamily.Monospace
                        )
                    }
                    if (realData.isConnected) {
                        Text(
                            String.format(Locale.US, "%.1f/с", linkStats.framesPerSec) +
                                if (linkStats.framesFailed > 0) " · E${linkStats.framesFailed}" else "",
                            color = if (linkStats.framesFailed > 0) VfdAmber else Color.Gray,
                            fontSize = 9.sp,
                            fontFamily = FontFamily.Monospace
                        )
                    }
                    alerts.forEach { (color, label) ->
                        Text(
                            label,
                            color = color,
                            fontSize = 9.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier
                                .border(1.dp, color, BoxShape)
                                .padding(horizontal = 5.dp, vertical = 2.dp)
                        )
                    }
                }

                // Скорость / передача / CHECK
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    InsetBox(width = if (isLandscape) 160.dp else 180.dp, height = if (isLandscape) 60.dp else 75.dp) {
                        Row(verticalAlignment = Alignment.Bottom) {
                            Text(
                                String.format(Locale.US, "%03d", state.speed.toInt().coerceAtLeast(0)),
                                style = textStyle,
                                fontSize = if (isLandscape) 40.sp else 48.sp,
                                fontWeight = FontWeight.Bold
                            )
                            Text(" km/h", color = Color.Gray, fontSize = 12.sp, modifier = Modifier.padding(bottom = 6.dp))
                        }
                    }
                    Spacer(modifier = Modifier.width(10.dp))
                    InsetBox(width = if (isLandscape) 60.dp else 70.dp, height = if (isLandscape) 60.dp else 75.dp) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text("GEAR", color = Color.Gray, fontSize = 9.sp)
                            Text(
                                state.gear,
                                style = textStyle,
                                fontSize = if (isLandscape) 30.sp else 36.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    InsetBox(
                        width = if (isLandscape) 70.dp else 80.dp,
                        height = if (isLandscape) 60.dp else 75.dp,
                        borderColor = if (hasErrors) VfdRed else BorderColor
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text("CHECK", color = if (hasErrors) VfdRed else Color.DarkGray, fontSize = 9.sp)
                            Text(
                                if (hasErrors) "ERR" else "OK",
                                color = if (hasErrors) VfdRed else Color.DarkGray,
                                fontSize = if (isLandscape) 14.sp else 16.sp
                            )
                        }
                    }
                }

                // Тахометр и шкалы
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.Bottom
                ) {
                    VerticalGauge(
                        "FUEL",
                        (currentFuel / settings.tankCapacity.coerceAtLeast(1f)).coerceIn(0f, 1f),
                        vfdColor,
                        Modifier.height(tachHeight + 30.dp),
                        if (isLowFuel) VfdAmber else Color.LightGray,
                        String.format(Locale.US, "%.1f л", currentFuel)
                    )

                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .height(tachHeight)
                            .widthIn(max = 350.dp)
                            .padding(horizontal = 12.dp)
                    ) {
                        InsetBox(modifier = Modifier.fillMaxSize()) {
                            Canvas(modifier = Modifier.fillMaxSize().padding(6.dp)) {
                                drawTach(state.rpm)
                            }
                        }
                        Box(modifier = Modifier.offset(x = 8.dp, y = (-18).dp)) {
                            InsetBox(width = 130.dp, height = 38.dp) {
                                Text(
                                    "${state.rpm.toInt().coerceAtLeast(0)} rpm",
                                    style = textStyle,
                                    fontSize = 20.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        VerticalGauge(
                            "TEMP",
                            ((state.coolant - 40f) / 80f).coerceIn(0f, 1f),
                            vfdColor,
                            Modifier.height(tachHeight + 30.dp),
                            if (isOverheating) VfdRed else Color.LightGray,
                            "${state.coolant.toInt()}°C"
                        )
                        VerticalGauge(
                            "BATT",
                            ((state.batt - 10f) / 6f).coerceIn(0f, 1f),
                            vfdColor,
                            Modifier.height(tachHeight + 30.dp),
                            if (isOvercharging || isLowBattery) VfdRed else Color.LightGray,
                            String.format(Locale.US, "%.1f В", state.batt)
                        )
                    }
                }

                // Нижняя строка показателей
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    InfoCell("INST", state.instantCons, Modifier.weight(1f), textStyle)
                    InfoCell("AVG", state.avgCons, Modifier.weight(1f), textStyle)
                    InfoCell("RANGE", "${state.range}", Modifier.weight(1f), textStyle)
                    InfoCell("TRIP", String.format(Locale.US, "%.2f", state.trip), Modifier.weight(1.2f), textStyle)
                    InfoCell("ODO", String.format(Locale.US, "%.2f", currentOdo), Modifier.weight(1.6f), textStyle)
                    InfoCell("TIME", state.time, Modifier.weight(0.9f), textStyle)
                }

                // Кнопки демо
                if (isDemoMode && !realData.isConnected) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        DemoButton("ХХ", mode == "idle") { mode = "idle" }
                        DemoButton("Газ", mode == "rev") { mode = "rev" }
                        DemoButton("Езда", mode == "drive") { mode = "drive" }
                    }
                } else {
                    Spacer(modifier = Modifier.height(34.dp))
                }
            }
        }
    }

    // ===== Окно лога =====
    if (showLog) {
        val logs by LogManager.logs.collectAsState()
        Dialog(onDismissRequest = { showLog = false }) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(500.dp)
                    .background(Color(0xFF111111), RoundedCornerShape(8.dp))
                    .border(2.dp, VfdGreen, RoundedCornerShape(8.dp))
                    .padding(12.dp)
            ) {
                Text(
                    "Лог USB",
                    color = VfdGreen,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(bottom = 8.dp)
                )

                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .background(Color.Black, RoundedCornerShape(4.dp))
                        .border(1.dp, BorderColor, RoundedCornerShape(4.dp))
                        .padding(6.dp)
                        .verticalScroll(rememberScrollState())
                ) {
                    if (logs.isEmpty()) {
                        Text("Лог пуст. Подключи USB и нажми USB.", color = Color.Gray, fontSize = 11.sp)
                    } else {
                        Text(
                            logs.joinToString("\n"),
                            color = Color.LightGray,
                            fontSize = 10.sp,
                            fontFamily = FontFamily.Monospace
                        )
                    }
                }

                Spacer(modifier = Modifier.height(8.dp))

                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        "Копировать",
                        color = Color.Black,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier
                            .weight(1f)
                            .background(VfdGreen, RoundedCornerShape(4.dp))
                            .clickable {
                                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                cm.setPrimaryClip(ClipData.newPlainText("log", LogManager.getAll()))
                            }
                            .padding(vertical = 10.dp),
                        textAlign = TextAlign.Center
                    )

                    Text(
                        "Поделиться",
                        color = Color.Black,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier
                            .weight(1f)
                            .background(VfdMain, RoundedCornerShape(4.dp))
                            .clickable {
                                val share = Intent(Intent.ACTION_SEND).apply {
                                    type = "text/plain"
                                    putExtra(Intent.EXTRA_TEXT, LogManager.getAll())
                                }
                                context.startActivity(Intent.createChooser(share, "Отправить лог"))
                            }
                            .padding(vertical = 10.dp),
                        textAlign = TextAlign.Center
                    )
                }

                Spacer(modifier = Modifier.height(6.dp))

                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        "Очистить",
                        color = Color.Gray,
                        fontSize = 11.sp,
                        modifier = Modifier
                            .weight(1f)
                            .border(1.dp, BorderColor, RoundedCornerShape(4.dp))
                            .clickable { LogManager.clear() }
                            .padding(vertical = 10.dp),
                        textAlign = TextAlign.Center
                    )

                    Text(
                        "Закрыть",
                        color = Color.Gray,
                        fontSize = 11.sp,
                        modifier = Modifier
                            .weight(1f)
                            .border(1.dp, BorderColor, RoundedCornerShape(4.dp))
                            .clickable { showLog = false }
                            .padding(vertical = 10.dp),
                        textAlign = TextAlign.Center
                    )
                }
            }
        }
    }

    // ===== Окно диагностики =====
    if (showDiagnostics) {
        Dialog(onDismissRequest = { showDiagnostics = false }) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 620.dp)
                    .background(Color(0xFF111111), RoundedCornerShape(8.dp))
                    .border(2.dp, VfdMain, RoundedCornerShape(8.dp))
                    .padding(16.dp)
                    .verticalScroll(rememberScrollState()),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    "Диагностика (DTC)",
                    color = VfdMain,
                    fontSize = 20.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(bottom = 16.dp)
                )

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(140.dp)
                        .background(Color.Black, RoundedCornerShape(4.dp))
                        .border(1.dp, BorderColor, RoundedCornerShape(4.dp))
                        .padding(8.dp)
                        .verticalScroll(rememberScrollState()),
                    contentAlignment = Alignment.Center
                ) {
                    if (isReadingDtc) {
                        Text("Чтение ошибок...", color = VfdMain, fontSize = 16.sp)
                    } else if (activeDtcCodes.isEmpty() || (activeDtcCodes.size == 1 && activeDtcCodes[0] == "55")) {
                        Text("Ошибок нет (Код 55)", color = Color.Gray, fontSize = 14.sp)
                    } else {
                        Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.Center) {
                            activeDtcCodes.forEach { code ->
                                val description = dtcDatabase[code] ?: "Неизвестная ошибка"
                                Column(modifier = Modifier.padding(vertical = 4.dp)) {
                                    Text(
                                        "Код $code",
                                        color = VfdRed,
                                        fontSize = 16.sp,
                                        fontWeight = FontWeight.Bold,
                                        fontFamily = FontFamily.Monospace
                                    )
                                    Text(
                                        description,
                                        color = Color.LightGray,
                                        fontSize = 12.sp,
                                        fontFamily = FontFamily.Monospace
                                    )
                                }
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(16.dp))

                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                    Text(
                        "Считать",
                        color = Color.Black,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier
                            .weight(1f)
                            .background(VfdMain, RoundedCornerShape(4.dp))
                            .clickable {
                                coroutineScope.launch {
                                    isReadingDtc = true
                                    val codes = if (realData.isConnected) {
                                        consultManager.getDtcCodes()
                                    } else {
                                        delay(700)
                                        listOf("12", "34")
                                    }
                                    activeDtcCodes.clear()
                                    if (codes.isEmpty()) activeDtcCodes.add("55") else activeDtcCodes.addAll(codes)
                                    isReadingDtc = false
                                }
                            }
                            .padding(vertical = 10.dp),
                        textAlign = TextAlign.Center
                    )

                    Spacer(modifier = Modifier.width(8.dp))

                    Text(
                        "Стереть",
                        color = Color.Black,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier
                            .weight(1f)
                            .background(VfdRed, RoundedCornerShape(4.dp))
                            .clickable {
                                coroutineScope.launch {
                                    if (realData.isConnected) {
                                        consultManager.clearDtcCodes()
                                    }
                                    activeDtcCodes.clear()
                                    activeDtcCodes.add("55")
                                }
                            }
                            .padding(vertical = 10.dp),
                        textAlign = TextAlign.Center
                    )
                }

                Spacer(modifier = Modifier.height(8.dp))
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        "Сканер регистров",
                        color = Color.Black,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier
                            .weight(1f)
                            .background(VfdGreen, RoundedCornerShape(4.dp))
                            .clickable {
                                if (!realData.isConnected) {
                                    scanState = ScanUiState(0, 64, emptyList(), false)
                                    return@clickable
                                }
                                coroutineScope.launch {
                                    scanState = ScanUiState(0, 64, emptyList(), true)
                                    val probes = consultManager.scanRegisters(0x00..0x3F) { done, total ->
                                        scanState = ScanUiState(done, total, emptyList(), true)
                                    }
                                    scanState = ScanUiState(64, 64, probes, false)
                                }
                            }
                            .padding(vertical = 10.dp),
                        textAlign = TextAlign.Center
                    )
                    Text(
                        "Поездки (${tripHistory.size})",
                        color = Color.Black,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier
                            .weight(1f)
                            .background(VfdAmber, RoundedCornerShape(4.dp))
                            .clickable { showTrips = true }
                            .padding(vertical = 10.dp),
                        textAlign = TextAlign.Center
                    )
                }

                val scan = scanState
                if (scan != null) {
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        if (scan.running) "Сканирую 00..3F: ${scan.done}/${scan.total}"
                        else "Отозвались ${scan.probes.count { it.value != null }} из ${scan.total} регистров",
                        color = VfdGreen,
                        fontSize = 11.sp,
                        modifier = Modifier.padding(bottom = 4.dp)
                    )
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(180.dp)
                            .background(Color.Black, RoundedCornerShape(4.dp))
                            .border(1.dp, BorderColor, RoundedCornerShape(4.dp))
                            .padding(6.dp)
                            .verticalScroll(rememberScrollState())
                    ) {
                        Column {
                            scan.probes.filter { it.value != null }.forEach { p ->
                                Text(
                                    "%02X = %02X%s".format(p.reg, p.value!!, if (p.label.isBlank()) "" else "  ${p.label}"),
                                    color = Color.LightGray,
                                    fontSize = 10.sp,
                                    fontFamily = FontFamily.Monospace
                                )
                            }
                            if (!scan.running && scan.probes.none { it.value != null }) {
                                Text("Нет ответа от регистров", color = Color.Gray, fontSize = 11.sp)
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    "Закрыть",
                    color = Color.Gray,
                    fontSize = 12.sp,
                    modifier = Modifier
                        .fillMaxWidth()
                        .border(1.dp, BorderColor, RoundedCornerShape(4.dp))
                        .clickable { showDiagnostics = false }
                        .padding(vertical = 10.dp),
                    textAlign = TextAlign.Center
                )
            }
        }
    }

    // ===== Окно журнала поездок =====
    if (showTrips) {
        Dialog(onDismissRequest = { showTrips = false }) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 620.dp)
                    .background(Color(0xFF111111), RoundedCornerShape(8.dp))
                    .border(2.dp, VfdAmber, RoundedCornerShape(8.dp))
                    .padding(16.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text("Журнал поездок", color = VfdAmber, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                val totalKm = tripHistory.sumOf { it.distKm.toDouble() }.toFloat()
                val totalL = tripHistory.sumOf { it.fuelL.toDouble() }.toFloat()
                val totalAvg = if (totalKm > 0.1f) totalL / totalKm * 100f else 0f
                Text(
                    String.format(
                        Locale.US,
                        "Всего: %.1f км · %.2f л · средн. %.1f л/100км",
                        totalKm, totalL, totalAvg
                    ),
                    color = Color.LightGray,
                    fontSize = 11.sp,
                    modifier = Modifier.padding(vertical = 8.dp)
                )

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(280.dp)
                        .background(Color.Black, RoundedCornerShape(4.dp))
                        .border(1.dp, BorderColor, RoundedCornerShape(4.dp))
                        .padding(8.dp)
                        .verticalScroll(rememberScrollState())
                ) {
                    if (tripHistory.isEmpty()) {
                        Text("Пока нет сохранённых поездок", color = Color.Gray, fontSize = 12.sp)
                    } else {
                        Column {
                            tripHistory.asReversed().forEach { r ->
                                Text(
                                    String.format(
                                        Locale.US,
                                        "%s  %.1f км  %.2f л  %.1f л/100  %d мин",
                                        r.time, r.distKm, r.fuelL, r.avgL100, r.minutes
                                    ),
                                    color = Color.LightGray,
                                    fontSize = 10.sp,
                                    fontFamily = FontFamily.Monospace,
                                    modifier = Modifier.padding(bottom = 4.dp)
                                )
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(8.dp))
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        "CSV",
                        color = Color.Black,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier
                            .weight(1f)
                            .background(VfdGreen, RoundedCornerShape(4.dp))
                            .clickable {
                                val share = Intent(Intent.ACTION_SEND).apply {
                                    type = "text/csv"
                                    putExtra(Intent.EXTRA_TEXT, tripsToCsv(tripHistory))
                                }
                                context.startActivity(Intent.createChooser(share, "Экспорт поездок"))
                            }
                            .padding(vertical = 10.dp),
                        textAlign = TextAlign.Center
                    )
                    Text(
                        "Очистить",
                        color = Color.Gray,
                        fontSize = 11.sp,
                        modifier = Modifier
                            .weight(1f)
                            .border(1.dp, BorderColor, RoundedCornerShape(4.dp))
                            .clickable {
                                tripHistory = emptyList()
                                saveTripHistory(prefs, emptyList())
                            }
                            .padding(vertical = 10.dp),
                        textAlign = TextAlign.Center
                    )
                    Text(
                        "Закрыть",
                        color = Color.Gray,
                        fontSize = 11.sp,
                        modifier = Modifier
                            .weight(1f)
                            .border(1.dp, BorderColor, RoundedCornerShape(4.dp))
                            .clickable { showTrips = false }
                            .padding(vertical = 10.dp),
                        textAlign = TextAlign.Center
                    )
                }
            }
        }
    }

    // ===== Окно заправки =====
    if (showRefuel) {
        Dialog(onDismissRequest = { showRefuel = false }) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Color(0xFF111111), RoundedCornerShape(8.dp))
                    .border(2.dp, VfdAmber, RoundedCornerShape(8.dp))
                    .padding(16.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text("Заправка", color = VfdAmber, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                Text(
                    String.format(Locale.US, "Сейчас в баке: %.1f л из %.0f л", currentFuel, settings.tankCapacity),
                    color = Color.LightGray,
                    fontSize = 12.sp,
                    modifier = Modifier.padding(vertical = 8.dp)
                )
                val addedLiters = refuelLiters.replace(',', '.').toFloatOrNull() ?: 0f
                val projected = (currentFuel + addedLiters.coerceAtLeast(0f))
                    .coerceIn(0f, settings.tankCapacity)
                OutlinedTextField(
                    value = refuelLiters,
                    onValueChange = { refuelLiters = it },
                    label = { Text("Долито (л)", color = Color.Gray, fontSize = 12.sp) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    colors = TextFieldDefaults.colors(
                        focusedTextColor = VfdMain,
                        unfocusedTextColor = VfdMain,
                        focusedContainerColor = Color.Black,
                        unfocusedContainerColor = Color.Black,
                        focusedIndicatorColor = VfdAmber,
                        unfocusedIndicatorColor = BorderColor
                    )
                )
                Text(
                    String.format(Locale.US, "Станет в баке: %.1f л", projected),
                    color = VfdAmber,
                    fontSize = 12.sp,
                    modifier = Modifier.padding(vertical = 8.dp)
                )
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        "До полного",
                        color = Color.Black,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier
                            .weight(1f)
                            .background(VfdMain, RoundedCornerShape(4.dp))
                            .clickable { applyRefuel(settings.tankCapacity - currentFuel) }
                            .padding(vertical = 10.dp),
                        textAlign = TextAlign.Center
                    )
                    Text(
                        "Сохранить",
                        color = Color.Black,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier
                            .weight(1f)
                            .background(VfdAmber, RoundedCornerShape(4.dp))
                            .clickable { applyRefuel(addedLiters) }
                            .padding(vertical = 10.dp),
                        textAlign = TextAlign.Center
                    )
                }
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    "Отмена",
                    color = Color.Gray,
                    fontSize = 12.sp,
                    modifier = Modifier
                        .fillMaxWidth()
                        .border(1.dp, BorderColor, RoundedCornerShape(4.dp))
                        .clickable { showRefuel = false }
                        .padding(vertical = 10.dp),
                    textAlign = TextAlign.Center
                )
            }
        }
    }

    // ===== Окно настроек =====
    if (showSettings) {
        Dialog(onDismissRequest = { showSettings = false }) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Color(0xFF111111), RoundedCornerShape(8.dp))
                    .border(2.dp, VfdMain, RoundedCornerShape(8.dp))
                    .padding(16.dp)
                    .verticalScroll(rememberScrollState()),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    "Настройки",
                    color = VfdMain,
                    fontSize = 20.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(bottom = 16.dp)
                )

                SettingsSection("Панель приборов") {
                    SettingsField("Общий пробег (км)", currentOdo.toFloat()) { newVal ->
                        val v = newVal.coerceAtLeast(0f)
                        currentOdo = v.toDouble()
                        prefs.edit().putString("savedOdo", v.toDouble().toString()).apply()
                        prefsRevision++
                    }
                }

                SettingsSection("Топливо") {
                    SettingsField("Объем бака (л)", settings.tankCapacity) { newVal ->
                        val v = newVal.coerceAtLeast(1f)
                        settings = settings.copy(tankCapacity = v)
                        prefs.edit().putFloat("tank", v).apply()
                    }
                    SettingsField("Текущий остаток (л)", currentFuel) { newVal ->
                        val v = newVal.coerceIn(0f, settings.tankCapacity)
                        currentFuel = v
                        prefs.edit().putFloat("currentFuel", v).apply()
                        prefsRevision++
                    }
                    Text(
                        "Заправиться...",
                        color = Color.Black,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(VfdAmber, RoundedCornerShape(4.dp))
                            .clickable { openRefuel() }
                            .padding(vertical = 10.dp),
                        textAlign = TextAlign.Center
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    SettingsField("Коэф. расхода (оценка)", settings.fuelFactor) { newVal ->
                        val v = newVal.coerceIn(0.4f, 2.5f)
                        settings = settings.copy(fuelFactor = v)
                        prefs.edit().putFloat("fuelFactor", v).apply()
                    }
                    SettingsField("Форсунки (сс/мин)", settings.injectorCcMin) { newVal ->
                        val v = newVal.coerceIn(50f, 1000f)
                        settings = settings.copy(injectorCcMin = v)
                        prefs.edit().putFloat("injCc", v).apply()
                    }
                    SettingsField("Цилиндров", settings.cylinders.toFloat()) { newVal ->
                        val v = newVal.toInt().coerceIn(2, 12)
                        settings = settings.copy(cylinders = v)
                        prefs.edit().putInt("cyl", v).apply()
                    }
                }

                SettingsSection("Колеса") {
                    SettingsField("Ширина", settings.tireWidth) { newVal ->
                        val v = newVal.coerceAtLeast(1f)
                        settings = settings.copy(tireWidth = v)
                        prefs.edit().putFloat("tireW", v).apply()
                    }
                    SettingsField("Профиль (%)", settings.tireAspect) { newVal ->
                        val v = newVal.coerceAtLeast(1f)
                        settings = settings.copy(tireAspect = v)
                        prefs.edit().putFloat("tireA", v).apply()
                    }
                    SettingsField("Диск (дюймы)", settings.tireRim) { newVal ->
                        val v = newVal.coerceAtLeast(1f)
                        settings = settings.copy(tireRim = v)
                        prefs.edit().putFloat("tireR", v).apply()
                    }
                }

                SettingsSection("КПП (передаточные числа)") {
                    SettingsField("1 передача", settings.gear1) { newVal -> settings = settings.copy(gear1 = newVal); prefs.edit().putFloat("g1", newVal).apply() }
                    SettingsField("2 передача", settings.gear2) { newVal -> settings = settings.copy(gear2 = newVal); prefs.edit().putFloat("g2", newVal).apply() }
                    SettingsField("3 передача", settings.gear3) { newVal -> settings = settings.copy(gear3 = newVal); prefs.edit().putFloat("g3", newVal).apply() }
                    SettingsField("4 передача", settings.gear4) { newVal -> settings = settings.copy(gear4 = newVal); prefs.edit().putFloat("g4", newVal).apply() }
                    SettingsField("5 передача", settings.gear5) { newVal -> settings = settings.copy(gear5 = newVal); prefs.edit().putFloat("g5", newVal).apply() }
                    SettingsField("Главная пара", settings.finalDrive) { newVal -> settings = settings.copy(finalDrive = newVal); prefs.edit().putFloat("fd", newVal).apply() }
                }

                Spacer(modifier = Modifier.height(16.dp))
                Text(
                    "Закрыть",
                    color = Color.Black,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(VfdMain, RoundedCornerShape(4.dp))
                        .clickable { showSettings = false }
                        .padding(vertical = 12.dp),
                    textAlign = TextAlign.Center
                )
            }
        }
    }
}

// --- Вспомогательные функции и UI ---

/** Ночной режим по местному времени: с 20:00 до 07:00. */
fun isNightTime(now: Date = Date()): Boolean {
    val hour = SimpleDateFormat("H", Locale.getDefault()).format(now).toIntOrNull() ?: 7
    return hour >= 20 || hour < 7
}

/** Мгновенный расход (л/ч) по длительности импульса форсунок Consult 1.
 *  В 4-тактном ДВС каждый цилиндр впрыскивает 1 раз за 2 оборота:
 *  V[л/ч] = rpm * цилиндры * [мс] * [сс/мин] / 2_000_000. */
fun fuelFlowLph(rpm: Float, injPulseMs: Float, cylinders: Int, injectorCcMin: Float): Float {
    if (rpm <= 0f || injPulseMs <= 0f || cylinders <= 0 || injectorCcMin <= 0f) return 0f
    return rpm * cylinders * injPulseMs * injectorCcMin / 2_000_000f
}

/** Резервная оценка расхода (л/ч), если ЭБУ не отдаёт импульс форсунок.
 *  Холостой ход ~0,7 л/ч; на ходу — база 3,2 л/100 км + 1,8 л/100 км на 1000 об/мин
 *  + надбавка за разгон и прогрев. fuelFactor калибруется по реальным заправкам. */
fun estimatedFlowLph(
    rpm: Float,
    speedKmh: Float,
    accelMps2: Float,
    coolantC: Float,
    fuelFactor: Float
): Float {
    if (rpm <= 0f) return 0f
    val warm = if (coolantC < 60f) 1.25f else 1f
    val flow = if (speedKmh < 2f) {
        0.7f * (rpm / 850f).coerceIn(0.4f, 2.5f) * warm
    } else {
        val lPer100 = 3.2f + 1.8f * (rpm / 1000f) + 10f * accelMps2.coerceIn(0f, 2.5f)
        (lPer100 / 100f) * speedKmh * warm
    }
    return (flow * fuelFactor.coerceIn(0.4f, 2.5f)).coerceAtLeast(0f)
}

/** ODO хранится строкой Double (Float на 350 000 км теряет шаг < 0.03125 км). */
fun loadSavedOdo(prefs: SharedPreferences): Double {
    // Читаем через prefs.all: getString бросает ClassCastException, если ранее был сохранён Float
    return when (val raw = prefs.all["savedOdo"]) {
        is String -> raw.toDoubleOrNull() ?: 123190.0
        is Float -> raw.toDouble()
        is Double -> raw
        is Long -> raw.toDouble()
        is Int -> raw.toDouble()
        else -> 123190.0
    }
}

/** Журнал поездок хранится в SharedPreferences одной строкой: время|км|л|мин;... */
fun loadTripHistory(prefs: SharedPreferences): List<TripRecord> {
    val raw = prefs.getString("tripHistory", "") ?: ""
    if (raw.isBlank()) return emptyList()
    return raw.split(";").mapNotNull { line ->
        val parts = line.split("|")
        if (parts.size != 4) return@mapNotNull null
        val dist = parts[1].toFloatOrNull() ?: return@mapNotNull null
        val fuel = parts[2].toFloatOrNull() ?: return@mapNotNull null
        val min = parts[3].toIntOrNull() ?: return@mapNotNull null
        TripRecord(parts[0], dist, fuel, min)
    }.takeLast(20)
}

fun saveTripHistory(prefs: SharedPreferences, records: List<TripRecord>) {
    val raw = records.joinToString(";") { "${it.time}|${it.distKm}|${it.fuelL}|${it.minutes}" }
    prefs.edit().putString("tripHistory", raw).apply()
}

fun tripsToCsv(records: List<TripRecord>): String {
    val sb = StringBuilder("time,dist_km,fuel_l,avg_l_100km,minutes\n")
    records.forEach {
        sb.append(String.format(Locale.US, "%s,%.2f,%.3f,%.2f,%d\n", it.time, it.distKm, it.fuelL, it.avgL100, it.minutes))
    }
    return sb.toString()
}

/** Средний расход за поездку (л/100 км) и запас хода (км). */
fun avgAndRange(sessionDistKm: Float, sessionFuelL: Float, fuelL: Float): Pair<String, Int> {
    val avg = if (sessionDistKm >= 0.3f && sessionFuelL > 0f) {
        sessionFuelL / sessionDistKm * 100f
    } else 0f
    val avgText = if (avg > 0f) String.format(Locale.US, "%.1f", avg.coerceIn(0f, 99.9f)) else "--.-"
    // Пока пробег небольшой, запас хода считаем от базового расхода 10 л/100 км.
    val calcAvg = if (sessionDistKm >= 1f && avg > 0f) avg.coerceIn(2f, 40f) else 10f
    val range = ((fuelL / calcAvg) * 100f).toInt().coerceAtLeast(0)
    return avgText to range
}

fun calculateGear(speed: Float, rpm: Float, settings: AppSettings): String {
    if (speed < 2f) return "N"
    if (rpm < 500f) return "N"

    val tireDiameterMm = (settings.tireRim * 25.4f) + (2 * settings.tireWidth * (settings.tireAspect / 100f))
    val circumferenceM = (Math.PI.toFloat() * tireDiameterMm) / 1000f
    if (circumferenceM <= 0f) return "N"

    val currentRatio = rpm / speed
    val gearRatios = listOf(settings.gear1, settings.gear2, settings.gear3, settings.gear4, settings.gear5)

    var closestGear = "N"
    var minDiff = Float.MAX_VALUE

    for (i in gearRatios.indices) {
        val gearRatio = gearRatios[i]
        if (gearRatio <= 0f || settings.finalDrive <= 0f) continue
        val expectedRatio = (gearRatio * settings.finalDrive * 1000f) / (circumferenceM * 60f)
        if (expectedRatio <= 0f) continue
        val diff = abs(currentRatio - expectedRatio) / expectedRatio
        if (diff < 0.15f && diff < minDiff) {
            minDiff = diff
            closestGear = (i + 1).toString()
        }
    }
    return closestGear
}

fun DrawScope.drawTach(rpm: Float) {
    val segments = 30
    val segWidth = size.width / segments
    val activeSegments = (rpm / 8000f * segments).toInt().coerceIn(0, segments)

    for (i in 0 until segments) {
        val hFactor = 0.1f + (i.toFloat() / (segments - 1)) * 0.9f
        val segHeight = size.height * hFactor
        val color = if (i < activeSegments) {
            val f = i.toFloat() / segments
            Color(
                red = f.coerceIn(0f, 1f),
                green = (1f - f).coerceIn(0f, 1f),
                blue = 0f
            )
        } else {
            Color(0xFF151515)
        }

        drawRect(
            color = color,
            topLeft = Offset(i * segWidth, size.height - segHeight),
            size = Size(segWidth - 2f, segHeight)
        )
    }
}

@Composable
fun InfoCell(title: String, value: String, modifier: Modifier = Modifier, textStyle: TextStyle) {
    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = modifier) {
        Text(title, color = Color.Gray, fontSize = 8.sp)
        InsetBox(modifier = Modifier.fillMaxWidth().height(22.dp)) {
            Text(value, style = textStyle, fontSize = 10.sp)
        }
    }
}

@Composable
fun SettingsSection(title: String, content: @Composable () -> Unit) {
    Column(modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp)) {
        Text(
            title,
            color = VfdMain,
            fontSize = 14.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(bottom = 4.dp)
        )
        content()
    }
}

@Composable
fun SettingsField(label: String, value: Float, onValueChange: (Float) -> Unit) {
    var text by remember { mutableStateOf(value.toString()) }
    var focused by remember { mutableStateOf(false) }

    LaunchedEffect(value, focused) {
        if (!focused) text = value.toString()
    }

    OutlinedTextField(
        value = text,
        onValueChange = { newText ->
            text = newText
            val normalized = newText.replace(',', '.').trim()
            normalized.toFloatOrNull()?.let { onValueChange(it) }
        },
        label = { Text(label, color = Color.Gray, fontSize = 12.sp) },
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 4.dp)
            .onFocusChanged { focused = it.isFocused },
        singleLine = true,
        colors = TextFieldDefaults.colors(
            focusedTextColor = VfdMain,
            unfocusedTextColor = VfdMain,
            focusedContainerColor = Color.Black,
            unfocusedContainerColor = Color.Black,
            focusedIndicatorColor = VfdMain,
            unfocusedIndicatorColor = BorderColor
        )
    )
}

@Composable
fun InsetBox(
    modifier: Modifier = Modifier,
    width: Dp? = null,
    height: Dp? = null,
    borderColor: Color = BorderColor,
    content: @Composable () -> Unit
) {
    val sizeModifier = if (width != null && height != null) Modifier.size(width, height) else modifier
    Box(
        modifier = sizeModifier
            .background(InsetBg, BoxShape)
            .border(1.dp, borderColor, BoxShape)
            .padding(4.dp),
        contentAlignment = Alignment.Center
    ) {
        content()
    }
}

@Composable
fun VerticalGauge(
    title: String,
    value: Float,
    color: Color,
    modifier: Modifier = Modifier,
    titleColor: Color = Color.LightGray,
    footer: String? = null
) {
    val segments = 10
    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = modifier) {
        Text(title, color = titleColor, fontSize = 11.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(bottom = 4.dp))
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxHeight().weight(1f)) {
            Column(
                modifier = Modifier
                    .width(26.dp)
                    .fillMaxHeight()
                    .background(InsetBg, BoxShape)
                    .border(1.dp, BorderColor, BoxShape)
                    .padding(3.dp),
                verticalArrangement = Arrangement.Bottom
            ) {
                val activeSegs = ceil((value.coerceIn(0f, 1f) * segments).toDouble()).toInt()
                for (i in 0 until segments) {
                    val isActive = (segments - 1 - i) < activeSegs
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f)
                            .padding(vertical = 1.dp)
                            .background(if (isActive) color else Color(0xFF111111), RoundedCornerShape(1.dp))
                    )
                }
            }
        }
        if (footer != null) {
            Text(
                footer,
                color = color,
                fontSize = 8.sp,
                maxLines = 1,
                softWrap = false,
                modifier = Modifier.padding(top = 2.dp)
            )
        }
    }
}

@Composable
fun DemoButton(text: String, isActive: Boolean, onClick: () -> Unit) {
    Text(
        text = text,
        color = if (isActive) Color.Black else Color.Gray,
        fontSize = 12.sp,
        modifier = Modifier
            .background(if (isActive) VfdMain else Color(0xFF111111), BoxShape)
            .border(1.dp, if (isActive) VfdMain else Color.DarkGray, BoxShape)
            .clickable { onClick() }
            .padding(horizontal = 12.dp, vertical = 6.dp)
    )
}


