package com.example.nissandash

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Color as AndroidColor
import android.graphics.drawable.ColorDrawable
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.sin
import kotlin.random.Random

// --- ЦВЕТА ---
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

// --- БАЗА ЗНАНИЙ DTC ---
val dtcDatabase = mapOf(
    "11" to "Датчик угла коленвала (CAS)",
    "12" to "Датчик массового расхода воздуха (MAF)",
    "13" to "Датчик температуры ОЖ",
    "14" to "Датчик скорости автомобиля",
    "21" to "Цепь зажигания",
    "34" to "Датчик детонации",
    "43" to "Датчик положения дроссельной заслонки",
    "55" to "Ошибок нет"
)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        window.setBackgroundDrawable(ColorDrawable(AndroidColor.BLACK))
        window.decorView.setBackgroundColor(AndroidColor.BLACK)

        setContent {
            Surface(modifier = Modifier.fillMaxSize(), color = Color.Black) {
                DashboardScreen()
            }
        }
    }
}

data class AppSettings(
    val tankCapacity: Float = 50f,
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
    val rpm: Float = 0f, val speed: Float = 0f, val gear: String = "N",
    val coolant: Float = 0f, val batt: Float = 0f,
    val trip: Float = 0f,
    val time: String = "12:00", val avgCons: String = "--.-", val range: Int = 0
)

@Composable
fun DashboardScreen() {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("nissan_dash_prefs", Context.MODE_PRIVATE) }
    val coroutineScope = rememberCoroutineScope()

    val consultManager = remember { ConsultManager(context) }
    val realData by consultManager.data.collectAsState()

    val activeDtcCodes = remember { mutableStateListOf("12", "34") }
    var isReadingDtc by remember { mutableStateOf(false) }
    var showDiagnostics by remember { mutableStateOf(false) }
    var isUsbMode by remember { mutableStateOf(false) }

    // Демо-режим ВЫКЛЮЧЕН по умолчанию
    var isDemoMode by remember { mutableStateOf(false) }

    // === НАСТРОЙКИ ===
    var settings by remember {
        mutableStateOf(
            AppSettings(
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
        )
    }

    // === СОХРАНЯЕМЫЕ ВЕЛИЧИНЫ ===
    // Только топливо и ODO сохраняются между запусками
    var currentFuel by remember { mutableStateOf(prefs.getFloat("currentFuel", 20f)) }
    var currentOdo by remember { mutableStateOf(prefs.getFloat("savedOdo", 123190f)) }

    var state by remember { mutableStateOf(DashState()) }
    var mode by remember { mutableStateOf("idle") }
    var isNightMode by remember { mutableStateOf(false) }
    var showSettings by remember { mutableStateOf(false) }
    var showLog by remember { mutableStateOf(false) }

    // Для отслеживания смены суток (сброс TRIP в 00:00)
    val dateFormat = remember { SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()) }
    var lastDateStr by remember { mutableStateOf(dateFormat.format(Date()).substring(0, 10)) }

    val vfdColor = if (isNightMode) Color(0xFF7A8B99) else VfdMain
    val vfdGlowColor = if (isNightMode) Color(0x00FFFFFF) else VfdGlow
    val bgInner = if (isNightMode) Color(0xFF020202) else BgPanel
    val isLandscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE

    var currentTemp by remember { mutableStateOf(0f) }
    var currentBatt by remember { mutableStateOf(0f) }

    // Автоотключение демо при подключении USB
    LaunchedEffect(realData.isConnected) {
        if (realData.isConnected) {
            isDemoMode = false
        }
    }

    // СБРОС ВСЕХ ДИНАМИЧЕСКИХ ДАННЫХ при выключении демо-режима (ODO НЕ трогаем!)
    LaunchedEffect(isDemoMode) {
        if (!isDemoMode && !realData.isConnected) {
            state = state.copy(
                rpm = 0f, speed = 0f, gear = "N", coolant = 0f, batt = 0f,
                trip = 0f, avgCons = "--.-", range = 0
            )
        }
    }

    // ГЛАВНЫЙ ЦИКЛ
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
                    rpm = realData.rpm,
                    speed = realData.speed,
                    coolant = realData.coolant,
                    batt = realData.batt,
                    gear = gear,
                    time = currentTime,
                    trip = state.trip + distFrame
                )
            } else if (isDemoMode) {
                // === ДЕМО ===
                val targetRpm = when (mode) {
                    "idle" -> 850f + sin(phase * 2) * 30f
                    "rev" -> { val c = (phase % 3f) / 3f; if (c < 0.5f) 850f + (c * 2f) * 7000f else 850f + (1f - (c - 0.5f) * 2f) * 7000f }
                    "drive" -> { val dc = (phase % 24f) / 24f; when { dc < 0.1f -> 850f; dc < 0.6f -> 2000f + ((dc - 0.1f) / 0.5f) * 4000f; else -> 3400f + sin(phase) * 50f } }
                    else -> 0f
                }
                val targetSpeed = when (mode) {
                    "idle", "rev" -> 0f
                    "drive" -> { val dc = (phase % 24f) / 24f; when { dc < 0.1f -> 0f; dc < 0.6f -> ((dc - 0.1f) / 0.5f) * 140f; else -> 140f + sin(phase) * 2f } }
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

                if (demoFuelUsed > 0f) {
                    currentFuel = (currentFuel - demoFuelUsed).coerceAtLeast(0f)
                }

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
                // === ПАУЗА ===
                state = state.copy(time = currentTime)
            }

            // СОХРАНЕНИЕ РАЗ В СЕКУНДУ (20 кадров по 50 мс)
            if (frameCounter % 20 == 0) {
                prefs.edit()
                    .putFloat("currentFuel", currentFuel)
                    .putFloat("savedOdo", currentOdo)
                    .apply()
            }
        }
    }

    val textStyle = TextStyle(fontFamily = FontFamily.Monospace, color = vfdColor, shadow = Shadow(color = vfdGlowColor, blurRadius = 5f))
    val tachHeight = if (isLandscape) 80.dp else 120.dp
    val hasErrors = activeDtcCodes.isNotEmpty() && !activeDtcCodes.contains("55")

    val isLowFuel = currentFuel <= 10f
    val isOverheating = state.coolant > 105f
    val isOvercharging = state.batt > 15.0f
    val isLowBattery = state.batt < 11.5f

    Box(modifier = Modifier.fillMaxSize().background(Color.Black).padding(if(isLandscape) 8.dp else 12.dp), contentAlignment = Alignment.Center) {
        Box(modifier = Modifier.fillMaxSize().background(BgDash, RoundedCornerShape(12.dp)).padding(4.dp).background(bgInner, RoundedCornerShape(8.dp)).padding(if(isLandscape) 12.dp else 16.dp)) {
            Column(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.SpaceBetween, horizontalAlignment = Alignment.CenterHorizontally) {

                // 1. ВЕРХНЯЯ ПАНЕЛЬ
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("ДЕНЬ/НОЧЬ", color = Color.Gray, fontSize = 10.sp, modifier = Modifier.border(1.dp, BorderColor, BoxShape).clickable { isNightMode = !isNightMode }.padding(horizontal = 6.dp, vertical = 4.dp))

                        Text(
                            text = "ДЕМО",
                            color = if (isDemoMode) VfdAmber else Color.Gray,
                            fontSize = 10.sp,
                            modifier = Modifier.border(1.dp, if (isDemoMode) VfdAmber else BorderColor, BoxShape)
                                .clickable {
                                    isDemoMode = !isDemoMode
                                    if (isDemoMode) mode = "idle"
                                }.padding(horizontal = 6.dp, vertical = 4.dp)
                        )
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = if (realData.isConnected) "USB OK" else "USB",
                            color = if (realData.isConnected) VfdGreen else Color.Gray,
                            fontSize = 10.sp,
                            modifier = Modifier.border(1.dp, if (realData.isConnected) VfdGreen else BorderColor, BoxShape)
                                .clickable {
                                    if (!realData.isConnected) {
                                        consultManager.connect { success -> isUsbMode = success }
                                    } else {
                                        consultManager.disconnect()
                                        isUsbMode = false
                                    }
                                }.padding(horizontal = 6.dp, vertical = 4.dp)
                        )
                        Text("LOG", color = Color.Gray, fontSize = 10.sp, modifier = Modifier.border(1.dp, BorderColor, BoxShape).clickable { showLog = true }.padding(horizontal = 6.dp, vertical = 4.dp))
                        Text("ДИАГ", color = Color.Gray, fontSize = 10.sp, modifier = Modifier.border(1.dp, BorderColor, BoxShape).clickable { showDiagnostics = true }.padding(horizontal = 6.dp, vertical = 4.dp))
                        Text("SET", color = Color.Gray, fontSize = 10.sp, modifier = Modifier.border(1.dp, BorderColor, BoxShape).clickable { showSettings = true }.padding(horizontal = 6.dp, vertical = 4.dp))
                    }
                }

                // 2. СПИДОМЕТР + GEAR + CHECK
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                    InsetBox(width = if(isLandscape) 160.dp else 180.dp, height = if(isLandscape) 60.dp else 75.dp) {
                        Row(verticalAlignment = Alignment.Bottom) {
                            Text(String.format("%03d", state.speed.toInt()), style = textStyle, fontSize = if(isLandscape) 40.sp else 48.sp, fontWeight = FontWeight.Bold)
                            Text(" km/h", color = Color.Gray, fontSize = 12.sp, modifier = Modifier.padding(bottom = 6.dp))
                        }
                    }
                    Spacer(modifier = Modifier.width(10.dp))
                    InsetBox(width = if(isLandscape) 60.dp else 70.dp, height = if(isLandscape) 60.dp else 75.dp) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text("GEAR", color = Color.Gray, fontSize = 9.sp)
                            Text(state.gear, style = textStyle, fontSize = if(isLandscape) 30.sp else 36.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    InsetBox(width = if(isLandscape) 70.dp else 80.dp, height = if(isLandscape) 60.dp else 75.dp, borderColor = if (hasErrors) VfdRed else BorderColor) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text("CHECK", color = if (hasErrors) VfdRed else Color.DarkGray, fontSize = 9.sp)
                            Text(if (hasErrors) "ERR" else "OK", color = if (hasErrors) VfdRed else Color.DarkGray, fontSize = if(isLandscape) 14.sp else 16.sp)
                        }
                    }
                }

                // 3. ДАТЧИКИ + ТАХОМЕТР
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.Bottom) {
                    VerticalGauge("FUEL", (currentFuel / settings.tankCapacity).coerceIn(0f, 1f), vfdColor, Modifier.height(tachHeight + 30.dp), if (isLowFuel) VfdAmber else Color.LightGray)

                    Box(modifier = Modifier.weight(1f).height(tachHeight).widthIn(max = 350.dp).padding(horizontal = 12.dp)) {
                        InsetBox(modifier = Modifier.fillMaxSize()) { Canvas(modifier = Modifier.fillMaxSize().padding(6.dp)) { DrawTach(state.rpm) } }
                        Box(modifier = Modifier.offset(x = 8.dp, y = (-18).dp)) { InsetBox(width = 130.dp, height = 38.dp) { Text("${state.rpm.toInt()} rpm", style = textStyle, fontSize = 20.sp, fontWeight = FontWeight.Bold) } }
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        VerticalGauge("TEMP", (state.coolant - 40f) / 80f, vfdColor, Modifier.height(tachHeight + 30.dp), if (isOverheating) VfdRed else Color.LightGray)
                        VerticalGauge("BATT", (state.batt - 10f) / 6f, vfdColor, Modifier.height(tachHeight + 30.dp), if (isOvercharging || isLowBattery) VfdRed else Color.LightGray)
                    }
                }

                // 4. НИЗ - 5 ячеек
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.weight(1f)) {
                        Text("AVG", color = Color.Gray, fontSize = 8.sp)
                        InsetBox(modifier = Modifier.fillMaxWidth().height(22.dp)) { Text(state.avgCons, style = textStyle, fontSize = 10.sp) }
                    }
                    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.weight(1f)) {
                        Text("RANGE", color = Color.Gray, fontSize = 8.sp)
                        InsetBox(modifier = Modifier.fillMaxWidth().height(22.dp)) { Text("${state.range}", style = textStyle, fontSize = 10.sp) }
                    }
                    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.weight(1f)) {
                        Text("TRIP", color = Color.Gray, fontSize = 8.sp)
                        InsetBox(modifier = Modifier.fillMaxWidth().height(22.dp)) { Text(String.format("%.1f", state.trip), style = textStyle, fontSize = 10.sp) }
                    }
                    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.weight(1.3f)) {
                        Text("ODO", color = Color.Gray, fontSize = 8.sp)
                        InsetBox(modifier = Modifier.fillMaxWidth().height(22.dp)) { Text("${currentOdo.toInt()}", style = textStyle, fontSize = 10.sp) }
                    }
                    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.weight(1f)) {
                        Text("TIME", color = Color.Gray, fontSize = 8.sp)
                        InsetBox(modifier = Modifier.fillMaxWidth().height(22.dp)) { Text(state.time, style = textStyle, fontSize = 10.sp) }
                    }
                }

                // Демо-кнопки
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
    }

    // ===== МОДАЛЬНОЕ ОКНО ЛОГОВ =====
    if (showLog) {
        val logs by LogManager.logs.collectAsState()
        Dialog(onDismissRequest = { showLog = false }) {
            Column(
                modifier = Modifier.fillMaxWidth().height(500.dp)
                    .background(Color(0xFF111111), RoundedCornerShape(8.dp))
                    .border(2.dp, VfdGreen, RoundedCornerShape(8.dp))
                    .padding(12.dp)
            ) {
                Text("ЛОГ USB", color = VfdGreen, fontSize = 16.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(bottom = 8.dp))

                Box(
                    modifier = Modifier.weight(1f).fillMaxWidth()
                        .background(Color.Black, RoundedCornerShape(4.dp))
                        .border(1.dp, BorderColor, RoundedCornerShape(4.dp))
                        .padding(6.dp).verticalScroll(rememberScrollState())
                ) {
                    if (logs.isEmpty()) {
                        Text("Логов пока нет. Нажмите USB.", color = Color.Gray, fontSize = 11.sp)
                    } else {
                        Text(logs.joinToString("\n"), color = Color.LightGray, fontSize = 10.sp, fontFamily = FontFamily.Monospace)
                    }
                }

                Spacer(modifier = Modifier.height(8.dp))

                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("КОПИР.", color = Color.Black, fontSize = 11.sp, fontWeight = FontWeight.Bold,
                        modifier = Modifier.weight(1f).background(VfdGreen, RoundedCornerShape(4.dp))
                            .clickable {
                                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                cm.setPrimaryClip(ClipData.newPlainText("log", LogManager.getAll()))
                            }.padding(vertical = 10.dp), textAlign = TextAlign.Center)

                    Text("ОТПРАВИТЬ", color = Color.Black, fontSize = 11.sp, fontWeight = FontWeight.Bold,
                        modifier = Modifier.weight(1f).background(VfdMain, RoundedCornerShape(4.dp))
                            .clickable {
                                val share = Intent(Intent.ACTION_SEND).apply {
                                    type = "text/plain"
                                    putExtra(Intent.EXTRA_TEXT, LogManager.getAll())
                                }
                                context.startActivity(Intent.createChooser(share, "Отправить лог"))
                            }.padding(vertical = 10.dp), textAlign = TextAlign.Center)
                }

                Spacer(modifier = Modifier.height(6.dp))

                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("ОЧИСТИТЬ", color = Color.Gray, fontSize = 11.sp,
                        modifier = Modifier.weight(1f).border(1.dp, BorderColor, RoundedCornerShape(4.dp))
                            .clickable { LogManager.clear() }.padding(vertical = 10.dp), textAlign = TextAlign.Center)

                    Text("ЗАКРЫТЬ", color = Color.Gray, fontSize = 11.sp,
                        modifier = Modifier.weight(1f).border(1.dp, BorderColor, RoundedCornerShape(4.dp))
                            .clickable { showLog = false }.padding(vertical = 10.dp), textAlign = TextAlign.Center)
                }
            }
        }
    }

    // ===== МОДАЛЬНОЕ ОКНО ДИАГНОСТИКИ =====
    if (showDiagnostics) {
        Dialog(onDismissRequest = { showDiagnostics = false }) {
            Column(modifier = Modifier.fillMaxWidth().background(Color(0xFF111111), RoundedCornerShape(8.dp)).border(2.dp, VfdMain, RoundedCornerShape(8.dp)).padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Text("ДИАГНОСТИКА (DTC)", color = VfdMain, fontSize = 20.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(bottom = 16.dp))
                Box(modifier = Modifier.fillMaxWidth().height(140.dp).background(Color.Black, RoundedCornerShape(4.dp)).border(1.dp, BorderColor, RoundedCornerShape(4.dp)).padding(8.dp).verticalScroll(rememberScrollState()), contentAlignment = Alignment.Center) {
                    if (isReadingDtc) {
                        Text("ОПРОС ЭБУ...", color = VfdMain, fontSize = 16.sp)
                    } else if (activeDtcCodes.isEmpty() || (activeDtcCodes.size == 1 && activeDtcCodes[0] == "55")) {
                        Text("ОШИБОК НЕТ (КОД 55)", color = Color.Gray, fontSize = 14.sp)
                    } else {
                        Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.Center) {
                            activeDtcCodes.forEach { code ->
                                val description = dtcDatabase[code] ?: "Неизвестная ошибка"
                                Column(modifier = Modifier.padding(vertical = 4.dp)) {
                                    Text("Код $code", color = VfdRed, fontSize = 16.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace)
                                    Text(description, color = Color.LightGray, fontSize = 12.sp, fontFamily = FontFamily.Monospace)
                                }
                            }
                        }
                    }
                }
                Spacer(modifier = Modifier.height(16.dp))
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                    Text("СЧИТАТЬ", color = Color.Black, fontSize = 12.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f).background(VfdMain, RoundedCornerShape(4.dp)).clickable {
                        coroutineScope.launch {
                            isReadingDtc = true
                            if (realData.isConnected) {
                                val codes = consultManager.getDtcCodes()
                                activeDtcCodes.clear()
                                if (codes.isEmpty()) {
                                    activeDtcCodes.add("55")
                                } else {
                                    activeDtcCodes.addAll(codes)
                                }
                            } else {
                                delay(1000)
                                activeDtcCodes.clear()
                                activeDtcCodes.addAll(listOf("12", "34"))
                            }
                            isReadingDtc = false
                        }
                    }.padding(vertical = 10.dp), textAlign = TextAlign.Center)

                    Spacer(modifier = Modifier.width(8.dp))

                    Text("СБРОСИТЬ", color = Color.Black, fontSize = 12.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f).background(VfdRed, RoundedCornerShape(4.dp)).clickable {
                        coroutineScope.launch {
                            if (realData.isConnected) {
                                consultManager.clearDtcCodes()
                            }
                            activeDtcCodes.clear()
                        }
                    }.padding(vertical = 10.dp), textAlign = TextAlign.Center)
                }
                Spacer(modifier = Modifier.height(8.dp))
                Text("ЗАКРЫТЬ", color = Color.Gray, fontSize = 12.sp, modifier = Modifier.fillMaxWidth().border(1.dp, BorderColor, RoundedCornerShape(4.dp)).clickable { showDiagnostics = false }.padding(vertical = 10.dp), textAlign = TextAlign.Center)
            }
        }
    }

    // ===== МОДАЛЬНОЕ ОКНО НАСТРОЕК =====
    if (showSettings) {
        Dialog(onDismissRequest = { showSettings = false }) {
            Column(modifier = Modifier.fillMaxWidth().background(Color(0xFF111111), RoundedCornerShape(8.dp)).border(2.dp, VfdMain, RoundedCornerShape(8.dp)).padding(16.dp).verticalScroll(rememberScrollState()), horizontalAlignment = Alignment.CenterHorizontally) {
                Text("НАСТРОЙКИ", color = VfdMain, fontSize = 20.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(bottom = 16.dp))

                SettingsSection("ПРОБЕГ МАШИНЫ") {
                    SettingsField("Текущий пробег (км)", currentOdo) { newVal ->
                        currentOdo = newVal
                        prefs.edit().putFloat("savedOdo", newVal).apply()
                    }
                }

                SettingsSection("ТОПЛИВО") {
                    SettingsField("Объем бака (л)", settings.tankCapacity) { newVal -> settings = settings.copy(tankCapacity = newVal); prefs.edit().putFloat("tank", newVal).apply() }
                    SettingsField("Текущий остаток (л)", currentFuel) { newVal -> currentFuel = newVal; prefs.edit().putFloat("currentFuel", newVal).apply() }
                }
                SettingsSection("КОЛЕСА") {
                    SettingsField("Ширина", settings.tireWidth) { newVal -> settings = settings.copy(tireWidth = newVal); prefs.edit().putFloat("tireW", newVal).apply() }
                    SettingsField("Профиль", settings.tireAspect) { newVal -> settings = settings.copy(tireAspect = newVal); prefs.edit().putFloat("tireA", newVal).apply() }
                    SettingsField("Диск (дюймы)", settings.tireRim) { newVal -> settings = settings.copy(tireRim = newVal); prefs.edit().putFloat("tireR", newVal).apply() }
                }
                SettingsSection("КПП (Передаточные числа)") {
                    SettingsField("1-я передача", settings.gear1) { newVal -> settings = settings.copy(gear1 = newVal); prefs.edit().putFloat("g1", newVal).apply() }
                    SettingsField("2-я передача", settings.gear2) { newVal -> settings = settings.copy(gear2 = newVal); prefs.edit().putFloat("g2", newVal).apply() }
                    SettingsField("3-я передача", settings.gear3) { newVal -> settings = settings.copy(gear3 = newVal); prefs.edit().putFloat("g3", newVal).apply() }
                    SettingsField("4-я передача", settings.gear4) { newVal -> settings = settings.copy(gear4 = newVal); prefs.edit().putFloat("g4", newVal).apply() }
                    SettingsField("5-я передача", settings.gear5) { newVal -> settings = settings.copy(gear5 = newVal); prefs.edit().putFloat("g5", newVal).apply() }
                    SettingsField("Главная пара", settings.finalDrive) { newVal -> settings = settings.copy(finalDrive = newVal); prefs.edit().putFloat("fd", newVal).apply() }
                }
                Spacer(modifier = Modifier.height(16.dp))
                Text("ЗАКРЫТЬ", color = Color.Black, fontSize = 14.sp, fontWeight = FontWeight.Bold, modifier = Modifier.fillMaxWidth().background(VfdMain, RoundedCornerShape(4.dp)).clickable { showSettings = false }.padding(vertical = 12.dp), textAlign = TextAlign.Center)
            }
        }
    }
}

// --- ВСПОМОГАТЕЛЬНЫЕ ФУНКЦИИ И КОМПОНЕНТЫ ---

fun calculateGear(speed: Float, rpm: Float, settings: AppSettings): String {
    if (speed < 2f) return "N"
    if (rpm < 500f) return "N"
    val tireDiameterMm = (settings.tireRim * 25.4f) + (2 * settings.tireWidth * (settings.tireAspect / 100f))
    val circumferenceM = (Math.PI.toFloat() * tireDiameterMm) / 1000f
    val currentRatio = rpm / speed
    val gearRatios = listOf(settings.gear1, settings.gear2, settings.gear3, settings.gear4, settings.gear5)
    var closestGear = "N"
    var minDiff = Float.MAX_VALUE
    for (i in gearRatios.indices) {
        val expectedRatio = (gearRatios[i] * settings.finalDrive * 1000f) / (circumferenceM * 60f)
        val diff = abs(currentRatio - expectedRatio) / expectedRatio
        if (diff < 0.15f && diff < minDiff) { minDiff = diff; closestGear = (i + 1).toString() }
    }
    return closestGear
}

fun DrawScope.DrawTach(rpm: Float) {
    val segments = 30
    val segWidth = size.width / segments
    val activeSegments = (rpm / 8000f * segments).toInt().coerceIn(0, segments)
    for (i in 0 until segments) {
        val hFactor = 0.1f + (i.toFloat() / (segments - 1)) * 0.9f
        val segHeight = size.height * hFactor
        val color = if (i < activeSegments) {
            val f = i.toFloat() / segments
            Color(red = f.coerceIn(0f, 1f), green = (1f - f).coerceIn(0f, 1f), blue = 0f)
        } else Color(0xFF151515)
        drawRect(color = color, topLeft = Offset(i * segWidth, size.height - segHeight), size = Size(segWidth - 2f, segHeight))
    }
}

@Composable
fun SettingsSection(title: String, content: @Composable () -> Unit) {
    Column(modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp)) {
        Text(title, color = VfdMain, fontSize = 14.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(bottom = 4.dp))
        content()
    }
}

@Composable
fun SettingsField(label: String, value: Float, onValueChange: (Float) -> Unit) {
    OutlinedTextField(
        value = value.toString(),
        onValueChange = { newText -> newText.toFloatOrNull()?.let { onValueChange(it) } },
        label = { Text(label, color = Color.Gray, fontSize = 12.sp) },
        modifier = Modifier.fillMaxWidth().padding(bottom = 4.dp),
        singleLine = true,
        colors = TextFieldDefaults.colors(
            focusedTextColor = VfdMain, unfocusedTextColor = VfdMain,
            focusedContainerColor = Color.Black, unfocusedContainerColor = Color.Black,
            focusedIndicatorColor = VfdMain, unfocusedIndicatorColor = BorderColor
        )
    )
}

@Composable
fun InsetBox(modifier: Modifier = Modifier, width: Dp? = null, height: Dp? = null, borderColor: Color = BorderColor, content: @Composable () -> Unit) {
    val sizeModifier = if (width != null && height != null) Modifier.size(width, height) else modifier
    Box(modifier = sizeModifier.background(InsetBg, BoxShape).border(1.dp, borderColor, BoxShape).padding(4.dp), contentAlignment = Alignment.Center) { content() }
}

@Composable
fun VerticalGauge(title: String, value: Float, color: Color, modifier: Modifier = Modifier, titleColor: Color = Color.LightGray) {
    val segments = 10
    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = modifier) {
        Text(title, color = titleColor, fontSize = 11.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(bottom = 4.dp))
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxHeight()) {
            Column(modifier = Modifier.width(26.dp).fillMaxHeight().background(InsetBg, BoxShape).border(1.dp, BorderColor, BoxShape).padding(3.dp), verticalArrangement = Arrangement.Bottom) {
                val activeSegs = kotlin.math.ceil((value.coerceIn(0f, 1f) * segments).toDouble()).toInt()
                for (i in 0 until segments) {
                    val isActive = (segments - 1 - i) < activeSegs
                    Box(modifier = Modifier.fillMaxWidth().weight(1f).padding(vertical = 1.dp).background(if (isActive) color else Color(0xFF111111), RoundedCornerShape(1.dp)))
                }
            }
        }
    }
}

@Composable
fun DemoButton(text: String, isActive: Boolean, onClick: () -> Unit) {
    Text(
        text = text, color = if (isActive) Color.Black else Color.Gray, fontSize = 12.sp,
        modifier = Modifier.background(if (isActive) VfdMain else Color(0xFF111111), BoxShape).border(1.dp, if (isActive) VfdMain else Color.DarkGray, BoxShape).clickable { onClick() }.padding(horizontal = 12.dp, vertical = 6.dp)
    )
}