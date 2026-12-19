package com.example.nissandash

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.res.Configuration
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.sin
import kotlin.random.Random

@Composable
fun DashboardScreen() {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("nissan_dash_prefs", Context.MODE_PRIVATE) }
    val coroutineScope = rememberCoroutineScope()

    // --- Подключение к ЭБУ ---
    val consultManager = remember { ConsultManager(context) }
    val realData by consultManager.data.collectAsState()
    val logs by LogManager.logs.collectAsState()

    // --- Состояние экрана ---
    val activeDtcCodes = remember { mutableStateListOf("12", "34") }
    var isReadingDtc by remember { mutableStateOf(false) }
    var showDiagnostics by remember { mutableStateOf(false) }
    var isUsbMode by remember { mutableStateOf(false) }
    var isDemoMode by remember { mutableStateOf(false) }
    var isNightMode by remember { mutableStateOf(false) }
    var showSettings by remember { mutableStateOf(false) }
    var showLog by remember { mutableStateOf(false) }

    // --- Настройки и сохраняемые величины ---
    var settings by remember { mutableStateOf(loadSettings(prefs)) }
    var currentFuel by remember { mutableStateOf(prefs.getFloat("currentFuel", 20f)) }
    var currentOdo by remember { mutableStateOf(prefs.getFloat("savedOdo", 123190f)) }

    // --- Текущее состояние приборки ---
    var state by remember { mutableStateOf(DashState()) }
    var mode by remember { mutableStateOf("idle") }
    var currentTemp by remember { mutableStateOf(0f) }
    var currentBatt by remember { mutableStateOf(0f) }

    // --- Часы для сброса TRIP в полночь ---
    val dateFormat = remember { SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()) }
    var lastDateStr by remember { mutableStateOf(dateFormat.format(Date()).substring(0, 10)) }

    // --- Цвета под текущий режим ---
    val vfdColor = if (isNightMode) Color(0xFF7A8B99) else Colors.VfdMain
    val vfdGlowColor = if (isNightMode) Color(0x00FFFFFF) else Colors.VfdGlow
    val bgInner = if (isNightMode) Color(0xFF020202) else Colors.BgPanel
    val isLandscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE

    val textStyle = TextStyle(
        fontFamily = FontFamily.Monospace,
        color = vfdColor,
        shadow = Shadow(color = vfdGlowColor, blurRadius = 5f)
    )

    // --- Автоотключение демо при подключении USB ---
    LaunchedEffect(realData.isConnected) {
        if (realData.isConnected) isDemoMode = false
    }

    // --- Сброс динамических данных при выключении демо ---
    LaunchedEffect(isDemoMode) {
        if (!isDemoMode && !realData.isConnected) {
            state = state.copy(
                rpm = 0f, speed = 0f, gear = "N", coolant = 0f, batt = 0f,
                trip = 0f, avgCons = "--.-", range = 0
            )
        }
    }

    // --- Главный цикл опроса/симуляции ---
    LaunchedEffect(mode, isUsbMode, isDemoMode) {
        var phase = 0f
        var sessionDist = 0f
        var frameCounter = 0

        while (true) {
            delay(50)
            val dt = 0.05f
            phase += dt
            frameCounter++

            val nowStr = dateFormat.format(Date())
            val currentDate = nowStr.substring(0, 10)
            val currentTime = nowStr.substring(11, 16)

            // Сброс TRIP в полночь
            if (currentDate != lastDateStr) {
                state = state.copy(trip = 0f)
                lastDateStr = currentDate
            }

            if (isUsbMode && realData.isConnected) {
                // === РЕАЛЬНЫЕ ДАННЫЕ ===
                val gear = calculateGear(realData.speed, realData.rpm, settings)
                val distFrame = (realData.speed / 3600f) * dt
                currentOdo += distFrame
                state = state.copy(
                    rpm = realData.rpm, speed = realData.speed,
                    coolant = realData.coolant, batt = realData.batt,
                    gear = gear, time = currentTime, trip = state.trip + distFrame
                )
            } else if (isDemoMode) {
                // === ДЕМО-СИМУЛЯЦИЯ ===
                val targetRpm = when (mode) {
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
                val targetSpeed = when (mode) {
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
                val cRpm = state.rpm + (targetRpm - state.rpm) * 0.2f
                val cSpeed = state.speed + (targetSpeed - state.speed) * 0.1f

                val targetTemp = 90f + sin(phase * 0.5f) * 2f
                currentTemp += (targetTemp - currentTemp) * 0.005f
                if (mode == "rev" && phase > 10f) currentTemp += 0.5f
                if (currentTemp < 40f && phase > 0.1f) currentTemp = 40f

                val targetBatt = 12.2f + (cRpm / 8000f) * 2.0f + (Random.nextFloat() * 0.1f - 0.05f)
                currentBatt += (targetBatt - currentBatt) * 0.1f
                if (cRpm > 7000f) currentBatt = 15.2f
                else if (mode == "idle" && currentBatt < 11.5f && phase > 0.1f) currentBatt = 12.0f

                val distFrame = (cSpeed / 3600f) * dt
                sessionDist += distFrame
                currentOdo += distFrame

                val instantCons = if (cSpeed < 2f) 1.0f + (cRpm / 8000f) * 2.0f else 6.0f + (cRpm / 1000f) * 1.5f
                val fuelUsed = if (cSpeed < 2f) instantCons * (dt / 3600f) else (instantCons / 100f) * distFrame
                val demoFuelUsed = fuelUsed * 50f
                if (demoFuelUsed > 0f) currentFuel = (currentFuel - demoFuelUsed).coerceAtLeast(0f)

                val gear = calculateGear(cSpeed, cRpm, settings)
                val realAvg = if (sessionDist > 0.01f) (fuelUsed / sessionDist) * 100f * 50f else 0f
                val avgStr = if (sessionDist > 0.05f) String.format("%.1f", realAvg.coerceAtMost(99f)) else "--.-"
                val calcAvg = if (realAvg > 0.1f) realAvg else 10f
                val rangeVal = ((currentFuel / calcAvg) * 100).toInt()

                state = state.copy(
                    rpm = cRpm, speed = cSpeed, gear = gear,
                    coolant = currentTemp, batt = currentBatt,
                    trip = state.trip + distFrame,
                    time = currentTime, avgCons = avgStr, range = rangeVal
                )
            } else {
                state = state.copy(time = currentTime)
            }

            // Сохранение раз в секунду
            if (frameCounter % 20 == 0) {
                prefs.edit()
                    .putFloat("currentFuel", currentFuel)
                    .putFloat("savedOdo", currentOdo)
                    .apply()
            }
        }
    }

    // --- Производные предупреждения ---
    val hasErrors = activeDtcCodes.isNotEmpty() && !activeDtcCodes.contains("55")
    val isLowFuel = currentFuel <= 10f
    val isOverheating = state.coolant > 105f
    val isOvercharging = state.batt > 15.0f
    val isLowBattery = state.batt < 11.5f

    val tachHeight = if (isLandscape) 80.dp else 120.dp

    // --- UI ---
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .padding(if (isLandscape) 8.dp else 12.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(Colors.BgDash, UI.ShapeOuter)
                .padding(4.dp)
                .background(bgInner, UI.ShapeInner)
                .padding(if (isLandscape) 12.dp else 16.dp),
            verticalArrangement = Arrangement.SpaceBetween,
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            // === ВЕРХНЯЯ ПАНЕЛЬ ===
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                TopButton("НОЧЬ", isNightMode) { isNightMode = !isNightMode }
                TopButton("ДЕМО", isDemoMode, Colors.VfdAmber) {
                    isDemoMode = !isDemoMode
                    if (isDemoMode) mode = "idle"
                }
                Spacer(modifier = Modifier.weight(1f))
                TopButton(
                    if (realData.isConnected) "USB✓" else "USB",
                    realData.isConnected, Colors.VfdGreen
                ) {
                    if (!realData.isConnected) {
                        consultManager.connect { success -> isUsbMode = success }
                    } else {
                        consultManager.disconnect()
                        isUsbMode = false
                    }
                }
                TopButton("LOG", false) { showLog = true }
                TopButton("ДИАГ", false) { showDiagnostics = true }
                TopButton("SET", false) { showSettings = true }
            }

            // === СПИДОМЕТР + GEAR + CHECK ===
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically
            ) {
                InsetBox(width = if (isLandscape) 160.dp else 180.dp, height = if (isLandscape) 60.dp else 75.dp) {
                    Row(verticalAlignment = Alignment.Bottom) {
                        Text(
                            String.format("%03d", state.speed.toInt()),
                            style = textStyle,
                            fontSize = if (isLandscape) 40.sp else 48.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            " km/h", color = Color.Gray, fontSize = 12.sp,
                            modifier = Modifier.padding(bottom = 6.dp)
                        )
                    }
                }
                Spacer(modifier = Modifier.width(10.dp))
                InsetBox(width = if (isLandscape) 60.dp else 70.dp, height = if (isLandscape) 60.dp else 75.dp) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("GEAR", color = Color.Gray, fontSize = 9.sp)
                        Text(
                            state.gear, style = textStyle,
                            fontSize = if (isLandscape) 30.sp else 36.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
                Spacer(modifier = Modifier.width(8.dp))
                InsetBox(
                    width = if (isLandscape) 70.dp else 80.dp,
                    height = if (isLandscape) 60.dp else 75.dp,
                    borderColor = if (hasErrors) Colors.VfdRed else Colors.BorderColor
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("CHECK", color = if (hasErrors) Colors.VfdRed else Color.DarkGray, fontSize = 9.sp)
                        Text(
                            if (hasErrors) "ERR" else "OK",
                            color = if (hasErrors) Colors.VfdRed else Color.DarkGray,
                            fontSize = if (isLandscape) 14.sp else 16.sp
                        )
                    }
                }
            }

            // === ДАТЧИКИ + ТАХОМЕТР ===
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Bottom
            ) {
                VerticalGauge(
                    "FUEL", (currentFuel / settings.tankCapacity).coerceIn(0f, 1f),
                    vfdColor, Modifier.height(tachHeight + 30.dp),
                    if (isLowFuel) Colors.VfdAmber else Color.LightGray
                )
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(tachHeight)
                        .widthIn(max = 350.dp)
                        .padding(horizontal = 12.dp)
                ) {
                    InsetBox(modifier = Modifier.fillMaxSize()) {
                        TachCanvas(state.rpm, modifier = Modifier.fillMaxSize().padding(6.dp))
                    }
                    Box(modifier = Modifier.offset(x = 8.dp, y = (-18).dp)) {
                        InsetBox(width = 130.dp, height = 38.dp) {
                            Text(
                                "${state.rpm.toInt()} rpm", style = textStyle,
                                fontSize = 20.sp, fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    VerticalGauge(
                        "TEMP", (state.coolant - 40f) / 80f,
                        vfdColor, Modifier.height(tachHeight + 30.dp),
                        if (isOverheating) Colors.VfdRed else Color.LightGray
                    )
                    VerticalGauge(
                        "BATT", (state.batt - 10f) / 6f,
                        vfdColor, Modifier.height(tachHeight + 30.dp),
                        if (isOvercharging || isLowBattery) Colors.VfdRed else Color.LightGray
                    )
                }
            }

            // === НИЖНЯЯ ПАНЕЛЬ (5 ячеек) ===
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                BottomCell("AVG", state.avgCons, textStyle, 1f)
                BottomCell("RANGE", "${state.range}", textStyle, 1f)
                BottomCell("TRIP", String.format("%.1f", state.trip), textStyle, 1f)
                BottomCell("ODO", "${currentOdo.toInt()}", textStyle, 1.3f)
                BottomCell("TIME", state.time, textStyle, 1f)
            }

            // === ДЕМО-КНОПКИ ===
            if (isDemoMode && !realData.isConnected) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    DemoButton("ХОЛ", mode == "idle") { mode = "idle" }
                    DemoButton("ГАЗ", mode == "rev") { mode = "rev" }
                    DemoButton("ДВИЖ", mode == "drive") { mode = "drive" }
                }
            } else {
                Spacer(modifier = Modifier.height(34.dp))
            }
        }
    }

    // === МОДАЛЬНЫЕ ОКНА ===
    if (showLog) {
        LogModal(
            logs = logs,
            onCopy = {
                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("log", LogManager.getAll()))
            },
            onSend = {
                val share = Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(Intent.EXTRA_TEXT, LogManager.getAll())
                }
                context.startActivity(Intent.createChooser(share, "Отправить лог"))
            },
            onClear = { LogManager.clear() },
            onDismiss = { showLog = false }
        )
    }

    if (showDiagnostics) {
        DiagnosticsModal(
            codes = activeDtcCodes,
            isReading = isReadingDtc,
            onRead = {
                coroutineScope.launch {
                    isReadingDtc = true
                    if (realData.isConnected) {
                        val codes = consultManager.getDtcCodes()
                        activeDtcCodes.clear()
                        if (codes.isEmpty()) activeDtcCodes.add("55") else activeDtcCodes.addAll(codes)
                    } else {
                        delay(1000)
                        activeDtcCodes.clear()
                        activeDtcCodes.addAll(listOf("12", "34"))
                    }
                    isReadingDtc = false
                }
            },
            onClear = {
                coroutineScope.launch {
                    if (realData.isConnected) consultManager.clearDtcCodes()
                    activeDtcCodes.clear()
                }
            },
            onDismiss = { showDiagnostics = false }
        )
    }

    if (showSettings) {
        SettingsModal(
            settings = settings,
            currentFuel = currentFuel,
            currentOdo = currentOdo,
            onSettingsChange = {
                settings = it
                saveSettings(prefs, it)
            },
            onFuelChange = {
                currentFuel = it
                prefs.edit().putFloat("currentFuel", it).apply()
            },
            onOdoChange = {
                currentOdo = it
                prefs.edit().putFloat("savedOdo", it).apply()
            },
            onDismiss = { showSettings = false }
        )
    }
}

// === Вспомогательные компоненты ===

@Composable
private fun TopButton(text: String, active: Boolean, activeColor: Color = Colors.VfdMain, onClick: () -> Unit) {
    Text(
        text, color = if (active) activeColor else Color.Gray, fontSize = 9.sp,
        modifier = Modifier
            .border(1.dp, if (active) activeColor else Colors.BorderColor, UI.Shape)
            .clickable { onClick() }
            .padding(horizontal = 4.dp, vertical = 4.dp)
    )
}

/**
 * Ячейка нижней панели. Должна вызываться внутри Row (использует RowScope.weight).
 */
@Composable
private fun RowScope.BottomCell(
    title: String,
    value: String,
    style: TextStyle,
    weightFraction: Float
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier.weight(weightFraction)
    ) {
        Text(title, color = Color.Gray, fontSize = 8.sp)
        InsetBox(modifier = Modifier.fillMaxWidth().height(22.dp)) {
            Text(value, style = style, fontSize = 10.sp)
        }
    }
}

// === Сохранение/загрузка настроек ===

private fun loadSettings(prefs: SharedPreferences): AppSettings = AppSettings(
    tankCapacity = prefs.getFloat("tank", 50f),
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

private fun saveSettings(prefs: SharedPreferences, s: AppSettings) {
    prefs.edit()
        .putFloat("tank", s.tankCapacity)
        .putFloat("tireW", s.tireWidth)
        .putFloat("tireA", s.tireAspect)
        .putFloat("tireR", s.tireRim)
        .putFloat("g1", s.gear1)
        .putFloat("g2", s.gear2)
        .putFloat("g3", s.gear3)
        .putFloat("g4", s.gear4)
        .putFloat("g5", s.gear5)
        .putFloat("fd", s.finalDrive)
        .apply()
}