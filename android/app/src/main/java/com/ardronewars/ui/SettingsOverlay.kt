package com.ardronewars.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ardronewars.settings.GameSettings
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Shared persistent Settings modal accessible from both Home and Pause screens.
 */
@Composable
fun SettingsOverlay(
    settings: GameSettings,
    onSettingsChanged: (GameSettings) -> Unit,
    onResetDefaults: () -> Unit,
    onClose: () -> Unit,
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xD00B0E12))
            .safeDrawingPadding()
            .padding(20.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = 560.dp)
                .fillMaxWidth()
                .background(TacticalPanel, RoundedCornerShape(12.dp))
                .border(1.dp, TacticalBorder, RoundedCornerShape(12.dp))
                .padding(horizontal = 24.dp, vertical = 18.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "Settings",
                    color = TacticalText,
                    fontSize = 22.sp,
                    fontWeight = FontWeight.Bold,
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = if (settings.soundEnabled) "Sound on" else "Sound off",
                        color = TacticalMuted,
                        fontSize = 13.sp,
                        fontFamily = FontFamily.Monospace,
                    )
                    Switch(
                        checked = settings.soundEnabled,
                        onCheckedChange = { onSettingsChanged(settings.copy(soundEnabled = it)) },
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = Color(0xFF1A1205),
                            checkedTrackColor = TacticalAmber,
                            uncheckedThumbColor = TacticalMuted,
                            uncheckedTrackColor = Color(0xFF232B36),
                        ),
                    )
                }
            }

            SettingSliderRow(
                label = "Volume",
                valueLabel = "${(settings.volume * 100f).roundToInt()}%",
                value = settings.volume,
                range = 0f..1f,
                onValueChange = { onSettingsChanged(settings.copy(volume = it)) },
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(18.dp),
            ) {
                Box(modifier = Modifier.weight(1f)) {
                    SettingSliderRow(
                        label = "Fire button",
                        valueLabel = String.format(Locale.US, "%.1f×", settings.fireButtonScale),
                        value = settings.fireButtonScale,
                        range = GameSettings.MIN_BTN_SCALE..GameSettings.MAX_BTN_SCALE,
                        onValueChange = { onSettingsChanged(settings.copy(fireButtonScale = it)) },
                    )
                }
                Box(modifier = Modifier.weight(1f)) {
                    SettingSliderRow(
                        label = "Scope button",
                        valueLabel = String.format(Locale.US, "%.1f×", settings.scopeButtonScale),
                        value = settings.scopeButtonScale,
                        range = GameSettings.MIN_BTN_SCALE..GameSettings.MAX_BTN_SCALE,
                        onValueChange = { onSettingsChanged(settings.copy(scopeButtonScale = it)) },
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(18.dp),
            ) {
                Box(modifier = Modifier.weight(1f)) {
                    SettingSliderRow(
                        label = "Reload button",
                        valueLabel = String.format(Locale.US, "%.1f×", settings.reloadButtonScale),
                        value = settings.reloadButtonScale,
                        range = GameSettings.MIN_BTN_SCALE..GameSettings.MAX_BTN_SCALE,
                        onValueChange = { onSettingsChanged(settings.copy(reloadButtonScale = it)) },
                    )
                }
                Box(modifier = Modifier.weight(1f)) {
                    val trimSign = if (settings.fovTrimDeg > 0.05f) "+" else ""
                    SettingSliderRow(
                        label = "FOV trim",
                        valueLabel = String.format(Locale.US, "%s%.0f°", trimSign, settings.fovTrimDeg),
                        value = settings.fovTrimDeg,
                        range = GameSettings.MIN_FOV_TRIM_DEG..GameSettings.MAX_FOV_TRIM_DEG,
                        onValueChange = { onSettingsChanged(settings.copy(fovTrimDeg = it)) },
                    )
                }
            }

            Spacer(modifier = Modifier.height(2.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                OutlinedButton(
                    onClick = onResetDefaults,
                    border = BorderStroke(1.dp, TacticalBorder),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = TacticalText),
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier.weight(1f).height(46.dp),
                ) {
                    Text("Reset defaults", fontWeight = FontWeight.SemiBold)
                }
                Button(
                    onClick = onClose,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = TacticalAmber,
                        contentColor = Color(0xFF1A1205),
                    ),
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier.weight(1f).height(46.dp),
                ) {
                    Text("Done", fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

@Composable
private fun SettingSliderRow(
    label: String,
    valueLabel: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    onValueChange: (Float) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(0.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(text = label, color = TacticalText, fontSize = 13.sp, fontWeight = FontWeight.Medium)
            Text(
                text = valueLabel,
                color = TacticalAmber,
                fontSize = 13.sp,
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.SemiBold,
            )
        }
        Slider(
            value = value,
            onValueChange = onValueChange,
            valueRange = range,
            colors = SliderDefaults.colors(
                thumbColor = TacticalAmber,
                activeTrackColor = TacticalAmber,
                inactiveTrackColor = Color(0xFF28323E),
            ),
            modifier = Modifier.height(30.dp),
        )
    }
}
