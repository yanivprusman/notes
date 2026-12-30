package com.automatelinux.notes

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color

data class Tones(
    val bg: Color, val card: Color, val ink: Color, val ink2: Color, val ink3: Color, val line: Color, val soft: Color,
    val accent: Color, val link: Color, val found: Color, val pages: Map<String, Color>,
)

private val Light = Tones(
    Color(0xFFFCFCFC), Color.White, Color(0xFF101010), Color(0xFF5C5C5F), Color(0xFF8A8A8E), Color(0xFFE6E6E8), Color(0xFFEDEDEF),
    Color(0xFFE3302B), Color(0xFF1F63D6), Color(0xFFFFE08A),
    mapOf("" to Color.White, "red" to Color(0xFFFDEAEA), "orange" to Color(0xFFFDF0E2), "yellow" to Color(0xFFFDF8DC), "green" to Color(0xFFE8F5E6), "blue" to Color(0xFFE5F0FC), "purple" to Color(0xFFF1E9FA), "gray" to Color(0xFFEEEEEF)),
)
private val Dark = Tones(
    Color(0xFF101012), Color(0xFF1D1D20), Color(0xFFF4F4F5), Color(0xFFB4B4B9), Color(0xFF8C8C92), Color(0xFF303034), Color(0xFF2A2A2E),
    Color(0xFFFF6A60), Color(0xFF7FB0FF), Color(0xFF7A5B00),
    mapOf("" to Color(0xFF1D1D20), "red" to Color(0xFF3A2223), "orange" to Color(0xFF3A2B1D), "yellow" to Color(0xFF36321B), "green" to Color(0xFF20321F), "blue" to Color(0xFF1C2C3F), "purple" to Color(0xFF2E2440), "gray" to Color(0xFF2B2B2E)),
)

val LocalTones = staticCompositionLocalOf { Light }

@Composable
fun AppTheme(content: @Composable () -> Unit) {
    val dark = isSystemInDarkTheme()
    val t = if (dark) Dark else Light
    val base = if (dark) darkColorScheme() else lightColorScheme()
    val scheme = base.copy(
        primary = t.link, background = t.bg, surface = t.bg, onSurface = t.ink, onBackground = t.ink, onSurfaceVariant = t.ink2,
        surfaceContainer = if (dark) Color(0xFF2A2A2E) else Color.White, surfaceContainerHigh = if (dark) Color(0xFF2A2A2E) else Color.White,
        surfaceContainerLow = if (dark) Color(0xFF19191B) else t.bg, outline = t.ink3, outlineVariant = t.line,
    )
    CompositionLocalProvider(LocalTones provides t) {
        MaterialTheme(colorScheme = scheme) { CompositionLocalProvider(LocalContentColor provides t.ink, content = content) }
    }
}
