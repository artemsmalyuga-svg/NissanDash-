package com.example.nissandash.ui.theme

import android.app.Activity
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat

// Жестко заданная темная схема (Никаких динамических цветов Android 12+)
private val StrictDarkColorScheme = darkColorScheme(
    primary = Color.White,
    onPrimary = Color.Black,
    secondary = Color.Gray,
    onSecondary = Color.Black,
    background = Color.Black,   // Убиваем градиент
    onBackground = Color.White,
    surface = Color.Black,      // Убиваем градиент на панелях
    onSurface = Color.White
)

@Composable
fun NissanDashTheme(
    content: @Composable () -> Unit
) {
    val colorScheme = StrictDarkColorScheme
    val view = LocalView.current

    if (!view.isInEditMode) {
        SideEffect {
            val window = (view.context as Activity).window
            // Делаем статус-бар и панель навигации тоже черными
            window.statusBarColor = Color.Black.toArgb()
            window.navigationBarColor = Color.Black.toArgb()

            // Убираем светлые иконки в статус-баре (делаем их белыми для темного фона)
            val windowInsetsController = WindowCompat.getInsetsController(window, view)
            windowInsetsController.isAppearanceLightStatusBars = false
            windowInsetsController.isAppearanceLightNavigationBars = false
        }
    }

    MaterialTheme(
        colorScheme = colorScheme,
        content = content
    )
}
