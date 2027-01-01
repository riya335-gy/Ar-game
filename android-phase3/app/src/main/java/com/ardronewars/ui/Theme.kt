package com.ardronewars.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

val TacticalBg = Color(0xFF0E1216)
val TacticalPanel = Color(0xCC11161C)
val TacticalBorder = Color(0x55C9A86A)
val TacticalAmber = Color(0xFFE8A020)
val TacticalText = Color(0xFFF6EAD2)
val TacticalMuted = Color(0xFFB7C0CB)
val TacticalDanger = Color(0xFFE5484D)
val TacticalDangerBg = Color(0xE62A0F12)

private val DarkPalette = darkColorScheme(
    primary = TacticalAmber,
    onPrimary = Color(0xFF1A1205),
    background = TacticalBg,
    onBackground = TacticalText,
    surface = TacticalPanel,
    onSurface = TacticalText,
    error = TacticalDanger,
    onError = Color.White,
)

@Composable
fun ArDroneWarsTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = DarkPalette,
        content = content,
    )
}
