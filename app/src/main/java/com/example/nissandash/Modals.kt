package com.example.nissandash

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog

/**
 * Модальное окно логов USB.
 */
@Composable
fun LogModal(
    logs: List<String>,
    onCopy: () -> Unit,
    onSend: () -> Unit,
    onClear: () -> Unit,
    onDismiss: () -> Unit
) {
    Dialog(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .height(500.dp)
                .background(Colors.CardBg, UI.ShapeBig)
                .border(2.dp, Colors.VfdGreen, UI.ShapeBig)
                .padding(12.dp)
        ) {
            Text(
                "ЛОГ USB  v${BuildConfig.VERSION_NAME}",
                color = Colors.VfdGreen, fontSize = 13.sp, fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(bottom = 8.dp)
            )
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .background(Color.Black, UI.Shape)
                    .border(1.dp, Colors.BorderColor, UI.Shape)
                    .padding(6.dp)
                    .verticalScroll(rememberScrollState())
            ) {
                if (logs.isEmpty()) {
                    Text("Логов пока нет. Нажмите USB.", color = Color.Gray, fontSize = 11.sp)
                } else {
                    Text(
                        logs.joinToString("\n"),
                        color = Color.LightGray, fontSize = 10.sp, fontFamily = FontFamily.Monospace
                    )
                }
            }
            Spacer(modifier = Modifier.height(8.dp))
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    "КОПИР.", color = Color.Black, fontSize = 11.sp, fontWeight = FontWeight.Bold,
                    modifier = Modifier
                        .weight(1f)
                        .background(Colors.VfdGreen, UI.Shape)
                        .clickable { onCopy() }
                        .padding(vertical = 10.dp),
                    textAlign = TextAlign.Center
                )
                Text(
                    "ОТПРАВИТЬ", color = Color.Black, fontSize = 11.sp, fontWeight = FontWeight.Bold,
                    modifier = Modifier
                        .weight(1f)
                        .background(Colors.VfdMain, UI.Shape)
                        .clickable { onSend() }
                        .padding(vertical = 10.dp),
                    textAlign = TextAlign.Center
                )
            }
            Spacer(modifier = Modifier.height(6.dp))
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    "ОЧИСТИТЬ", color = Color.Gray, fontSize = 11.sp,
                    modifier = Modifier
                        .weight(1f)
                        .border(1.dp, Colors.BorderColor, UI.Shape)
                        .clickable { onClear() }
                        .padding(vertical = 10.dp),
                    textAlign = TextAlign.Center
                )
                Text(
                    "ЗАКРЫТЬ", color = Color.Gray, fontSize = 11.sp,
                    modifier = Modifier
                        .weight(1f)
                        .border(1.dp, Colors.BorderColor, UI.Shape)
                        .clickable { onDismiss() }
                        .padding(vertical = 10.dp),
                    textAlign = TextAlign.Center
                )
            }
        }
    }
}

/**
 * Модальное окно диагностики DTC.
 */
@Composable
fun DiagnosticsModal(
    codes: List<String>,
    isReading: Boolean,
    onRead: () -> Unit,
    onClear: () -> Unit,
    onDismiss: () -> Unit
) {
    Dialog(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(Colors.CardBg, UI.ShapeBig)
                .border(2.dp, Colors.VfdMain, UI.ShapeBig)
                .padding(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                "ДИАГНОСТИКА (DTC)", color = Colors.VfdMain, fontSize = 20.sp,
                fontWeight = FontWeight.Bold, modifier = Modifier.padding(bottom = 16.dp)
            )

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(140.dp)
                    .background(Color.Black, UI.Shape)
                    .border(1.dp, Colors.BorderColor, UI.Shape)
                    .padding(8.dp)
                    .verticalScroll(rememberScrollState()),
                contentAlignment = Alignment.Center
            ) {
                when {
                    isReading -> Text("ОПРОС ЭБУ...", color = Colors.VfdMain, fontSize = 16.sp)
                    codes.isEmpty() || (codes.size == 1 && codes[0] == "55") ->
                        Text("ОШИБОК НЕТ (КОД 55)", color = Color.Gray, fontSize = 14.sp)
                    else -> Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.Center
                    ) {
                        codes.forEach { code ->
                            Column(modifier = Modifier.padding(vertical = 4.dp)) {
                                Text(
                                    "Код $code", color = Colors.VfdRed, fontSize = 16.sp,
                                    fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace
                                )
                                Text(
                                    DtcDatabase.describe(code), color = Color.LightGray,
                                    fontSize = 12.sp, fontFamily = FontFamily.Monospace
                                )
                            }
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(16.dp))
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                Text(
                    "СЧИТАТЬ", color = Color.Black, fontSize = 12.sp, fontWeight = FontWeight.Bold,
                    modifier = Modifier
                        .weight(1f)
                        .background(Colors.VfdMain, UI.Shape)
                        .clickable { onRead() }
                        .padding(vertical = 10.dp),
                    textAlign = TextAlign.Center
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    "СБРОСИТЬ", color = Color.Black, fontSize = 12.sp, fontWeight = FontWeight.Bold,
                    modifier = Modifier
                        .weight(1f)
                        .background(Colors.VfdRed, UI.Shape)
                        .clickable { onClear() }
                        .padding(vertical = 10.dp),
                    textAlign = TextAlign.Center
                )
            }
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                "ЗАКРЫТЬ", color = Color.Gray, fontSize = 12.sp,
                modifier = Modifier
                    .fillMaxWidth()
                    .border(1.dp, Colors.BorderColor, UI.Shape)
                    .clickable { onDismiss() }
                    .padding(vertical = 10.dp),
                textAlign = TextAlign.Center
            )
        }
    }
}

/**
 * Модальное окно настроек.
 */
@Composable
fun SettingsModal(
    settings: AppSettings,
    currentFuel: Float,
    currentOdo: Float,
    onSettingsChange: (AppSettings) -> Unit,
    onFuelChange: (Float) -> Unit,
    onOdoChange: (Float) -> Unit,
    onDismiss: () -> Unit
) {
    Dialog(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(Colors.CardBg, UI.ShapeBig)
                .border(2.dp, Colors.VfdMain, UI.ShapeBig)
                .padding(16.dp)
                .verticalScroll(rememberScrollState()),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                "НАСТРОЙКИ", color = Colors.VfdMain, fontSize = 20.sp,
                fontWeight = FontWeight.Bold, modifier = Modifier.padding(bottom = 16.dp)
            )

            SettingsSection("ПРОБЕГ МАШИНЫ") {
                SettingsField("Текущий пробег (км)", currentOdo) { onOdoChange(it) }
            }
            SettingsSection("ТОПЛИВО") {
                SettingsField("Объем бака (л)", settings.tankCapacity) { onSettingsChange(settings.copy(tankCapacity = it)) }
                SettingsField("Текущий остаток (л)", currentFuel) { onFuelChange(it) }
            }
            SettingsSection("КОЛЕСА") {
                SettingsField("Ширина", settings.tireWidth) { onSettingsChange(settings.copy(tireWidth = it)) }
                SettingsField("Профиль", settings.tireAspect) { onSettingsChange(settings.copy(tireAspect = it)) }
                SettingsField("Диск (дюймы)", settings.tireRim) { onSettingsChange(settings.copy(tireRim = it)) }
            }
            SettingsSection("КПП (Передаточные числа)") {
                SettingsField("1-я передача", settings.gear1) { onSettingsChange(settings.copy(gear1 = it)) }
                SettingsField("2-я передача", settings.gear2) { onSettingsChange(settings.copy(gear2 = it)) }
                SettingsField("3-я передача", settings.gear3) { onSettingsChange(settings.copy(gear3 = it)) }
                SettingsField("4-я передача", settings.gear4) { onSettingsChange(settings.copy(gear4 = it)) }
                SettingsField("5-я передача", settings.gear5) { onSettingsChange(settings.copy(gear5 = it)) }
                SettingsField("Главная пара", settings.finalDrive) { onSettingsChange(settings.copy(finalDrive = it)) }
            }

            Spacer(modifier = Modifier.height(16.dp))
            Text(
                "ЗАКРЫТЬ", color = Color.Black, fontSize = 14.sp, fontWeight = FontWeight.Bold,
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Colors.VfdMain, UI.Shape)
                    .clickable { onDismiss() }
                    .padding(vertical = 12.dp),
                textAlign = TextAlign.Center
            )
        }
    }
}

@Composable
private fun SettingsSection(title: String, content: @Composable () -> Unit) {
    Column(modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp)) {
        Text(
            title, color = Colors.VfdMain, fontSize = 14.sp, fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(bottom = 4.dp)
        )
        content()
    }
}

@Composable
private fun SettingsField(label: String, value: Float, onValueChange: (Float) -> Unit) {
    OutlinedTextField(
        value = value.toString(),
        onValueChange = { newText -> newText.toFloatOrNull()?.let { onValueChange(it) } },
        label = { Text(label, color = Color.Gray, fontSize = 12.sp) },
        modifier = Modifier.fillMaxWidth().padding(bottom = 4.dp),
        singleLine = true,
        colors = TextFieldDefaults.colors(
            focusedTextColor = Colors.VfdMain, unfocusedTextColor = Colors.VfdMain,
            focusedContainerColor = Color.Black, unfocusedContainerColor = Color.Black,
            focusedIndicatorColor = Colors.VfdMain, unfocusedIndicatorColor = Colors.BorderColor
        )
    )
}