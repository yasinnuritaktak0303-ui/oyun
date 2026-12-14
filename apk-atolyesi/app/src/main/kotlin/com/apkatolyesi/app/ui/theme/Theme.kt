package com.apkatolyesi.app.ui.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext

private val LightColors = lightColorScheme(
    primary = Color(0xFF3949AB),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFDDE1FF),
    onPrimaryContainer = Color(0xFF001257),
    secondary = Color(0xFF00897B),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFB2DFDB),
    onSecondaryContainer = Color(0xFF00201C),
    tertiary = Color(0xFFF57C00),
    error = Color(0xFFBA1A1A),
)

private val DarkColors = darkColorScheme(
    primary = Color(0xFFB9C3FF),
    onPrimary = Color(0xFF0E2185),
    primaryContainer = Color(0xFF2B3A9A),
    onPrimaryContainer = Color(0xFFDDE1FF),
    secondary = Color(0xFF80CBC4),
    onSecondary = Color(0xFF003731),
    secondaryContainer = Color(0xFF00504A),
    onSecondaryContainer = Color(0xFFB2DFDB),
    tertiary = Color(0xFFFFB74D),
    error = Color(0xFFFFB4AB),
)

/** Koyu/açık tema ve Android 12+ dinamik renk desteği. */
@Composable
fun ApkAtolyesiTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    dynamicColor: Boolean = true,
    content: @Composable () -> Unit,
) {
    val colors = when {
        dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
            val context = LocalContext.current
            if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        }
        darkTheme -> DarkColors
        else -> LightColors
    }
    MaterialTheme(colorScheme = colors, content = content)
}

object CodeColors {
    val tag = 0xFF1565C0.toInt()
    val attribute = 0xFF6A1B9A.toInt()
    val string = 0xFF2E7D32.toInt()
    val comment = 0xFF757575.toInt()
    val keyword = 0xFFC62828.toInt()
    val number = 0xFFEF6C00.toInt()
    val cssProperty = 0xFF00838F.toInt()

    val tagDark = 0xFF82B1FF.toInt()
    val attributeDark = 0xFFCE93D8.toInt()
    val stringDark = 0xFFA5D6A7.toInt()
    val commentDark = 0xFF9E9E9E.toInt()
    val keywordDark = 0xFFFF8A80.toInt()
    val numberDark = 0xFFFFCC80.toInt()
    val cssPropertyDark = 0xFF80DEEA.toInt()
}
