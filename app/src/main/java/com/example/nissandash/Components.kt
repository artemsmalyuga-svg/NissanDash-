package com.example.nissandash

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.abs
import kotlin.math.ceil

/**
 * "Утопленное" окно со значением (общий стиль для всех цифр на приборке).
 */
@Composable
fun InsetBox(
    modifier: Modifier = Modifier,
    width: Dp? = null,
    height: Dp? = null,
    borderColor: Color = Colors.BorderColor,
    content: @Composable () -> Unit
) {
    val sizeModifier = if (width != null && height != null) Modifier.size(width, height) else modifier
    Box(
        modifier = sizeModifier
            .background(Colors.InsetBg, UI.Shape)
            .border(1.dp, borderColor, UI.Shape)
            .padding(4.dp),
        contentAlignment = Alignment.Center
    ) { content() }
}

/**
 * Вертикальный сегментированный датчик (топливо, температура, вольтаж).
 * @param value 0.0..1.0 — заполненность
 * @param titleColor цвет заголовка (для предупреждений)
 */
@Composable
fun VerticalGauge(
    title: String,
    value: Float,
    color: Color,
    modifier: Modifier = Modifier,
    titleColor: Color = Color.LightGray
) {
    val segments = 10
    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = modifier) {
        Text(
            title, color = titleColor, fontSize = 11.sp, fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(bottom = 4.dp)
        )
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxHeight()) {
            Column(
                modifier = Modifier
                    .width(26.dp)
                    .fillMaxHeight()
                    .background(Colors.InsetBg, UI.Shape)
                    .border(1.dp, Colors.BorderColor, UI.Shape)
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
                            .background(
                                if (isActive) color else Colors.LedOff,
                                RoundedCornerShape(1.dp)
                            )
                    )
                }
            }
        }
    }
}

/**
 * Кнопка демо-режима (ХОЛ / ГАЗ / ДВИЖ).
 */
@Composable
fun DemoButton(text: String, isActive: Boolean, onClick: () -> Unit) {
    Text(
        text = text,
        color = if (isActive) Color.Black else Color.Gray,
        fontSize = 12.sp,
        modifier = Modifier
            .background(if (isActive) Colors.VfdMain else Colors.LedOff, UI.Shape)
            .border(1.dp, if (isActive) Colors.VfdMain else Color.DarkGray, UI.Shape)
            .clickable { onClick() }
            .padding(horizontal = 12.dp, vertical = 6.dp)
    )
}

/**
 * Тахометр — ступенчатая шкала с градиентом от зелёного к красному.
 */
@Composable
fun TachCanvas(rpm: Float, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier) {
        val segments = 30
        val segWidth = size.width / segments
        val activeSegments = (rpm / 8000f * segments).toInt().coerceIn(0, segments)
        for (i in 0 until segments) {
            val hFactor = 0.1f + (i.toFloat() / (segments - 1)) * 0.9f
            val segHeight = size.height * hFactor
            val color = if (i < activeSegments) {
                val f = i.toFloat() / segments
                Color(red = f.coerceIn(0f, 1f), green = (1f - f).coerceIn(0f, 1f), blue = 0f)
            } else Colors.LedIdle
            drawRect(
                color = color,
                topLeft = Offset(i * segWidth, size.height - segHeight),
                size = Size(segWidth - 2f, segHeight)
            )
        }
    }
}

/**
 * Расчёт текущей передачи по скорости, оборотам и настройкам КПП/колёс.
 */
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
        if (diff < 0.15f && diff < minDiff) {
            minDiff = diff
            closestGear = (i + 1).toString()
        }
    }
    return closestGear
}