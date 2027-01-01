package com.ardronewars.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ardronewars.camera.CameraFovInfo
import com.ardronewars.camera.CameraPreviewLayer
import com.ardronewars.game.ArrowDirection
import com.ardronewars.game.DroneSimulation
import com.ardronewars.game.GameHudState
import com.ardronewars.game.GamePhase
import com.ardronewars.game.OffscreenArrow
import com.ardronewars.gl.GlOverlayView
import com.ardronewars.gl.ParticleSystem
import com.ardronewars.sensor.OrientationTracker
import com.ardronewars.sensor.SensorStatus
import kotlinx.coroutines.delay
import java.util.Locale
import kotlin.math.roundToInt

@Composable
fun GameScreen(
    hasCameraPermission: Boolean,
    permanentlyDenied: Boolean,
    supportsGlEs3: Boolean,
    orientationTracker: OrientationTracker,
    onRetryPermission: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    if (!supportsGlEs3) {
        StatusCardScreen(
            title = "OpenGL ES 3.0 Required",
            body = "This device does not report OpenGL ES 3.0 support, which is required to render the 3D drone scene.",
            primaryLabel = null,
            onPrimaryClick = null,
            secondaryLabel = null,
            onSecondaryClick = null,
        )
        return
    }

    if (!hasCameraPermission) {
        StatusCardScreen(
            title = "Camera Permission Needed",
            body = if (permanentlyDenied) {
                "Camera access is permanently denied. Open App Settings, tap Permissions, allow Camera, then return here."
            } else {
                "AR Drone Wars renders world-locked 3D drones directly over the back camera. Grant Camera access to play Phase 2."
            },
            primaryLabel = "Retry",
            onPrimaryClick = onRetryPermission,
            secondaryLabel = if (permanentlyDenied) "Open App Settings" else null,
            onSecondaryClick = if (permanentlyDenied) onOpenSettings else null,
        )
        return
    }

    val particleSystem = remember { ParticleSystem() }
    val simulation = remember(particleSystem) { DroneSimulation(particleSystem) }

    var fovInfo by remember { mutableStateOf(CameraFovInfo.UNINITIALIZED) }
    var cameraError by remember { mutableStateOf<String?>(null) }
    var sensorStatus by remember { mutableStateOf(orientationTracker.snapshot.status) }
    var hud by remember { mutableStateOf(GameHudState()) }

    // Poll simulation HUD snapshot at ~25 Hz without affecting the OpenGL render thread.
    LaunchedEffect(orientationTracker, simulation) {
        while (true) {
            sensorStatus = orientationTracker.snapshot.status
            hud = simulation.hudState
            delay(40L)
        }
    }

    Box(modifier = Modifier.fillMaxSize().background(Color.Black)) {
        // Layer 1: Full-screen CameraX back camera preview
        CameraPreviewLayer(
            modifier = Modifier.fillMaxSize(),
            onFovUpdated = { fovInfo = it },
            onCameraError = { cameraError = it },
        )

        // Layer 2: Transparent OpenGL ES 3.0 drone & particle renderer above camera
        GlOverlayView(
            orientationTracker = orientationTracker,
            simulation = simulation,
            particleSystem = particleSystem,
            verticalFovDeg = fovInfo.verticalFovDeg,
            modifier = Modifier.fillMaxSize(),
        )

        // Layer 3: Red damage vignette flash
        if (hud.hurtFlashAlpha > 0.01f) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.radialGradient(
                            colors = listOf(
                                Color.Transparent,
                                Color(0xFFE3261A).copy(alpha = (hud.hurtFlashAlpha * 0.58f).coerceIn(0f, 0.65f)),
                            )
                        )
                    )
            )
        }

        // Layer 4: Projected floating damage numbers
        BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
            val wPx = constraints.maxWidth.toFloat()
            val hPx = constraints.maxHeight.toFloat()
            for (popup in hud.damagePopups) {
                val frac = (popup.ageSec / popup.maxLifeSec).coerceIn(0f, 1f)
                val x = (popup.screenNormX * wPx).roundToInt() - 18
                val y = (popup.screenNormY * hPx - frac * 68f).roundToInt() - 24
                Text(
                    text = "${popup.damage}",
                    color = Color(0xFFFFD23F).copy(alpha = (1f - frac).coerceIn(0f, 1f)),
                    fontSize = 20.sp,
                    fontWeight = FontWeight.Bold,
                    fontFamily = FontFamily.Monospace,
                    modifier = Modifier.offset { IntOffset(x, y) },
                )
            }

            // Off-screen unseen drone indicator arrow
            val arrow = hud.arrow
            if (arrow != null && hud.phase == GamePhase.PLAYING && sensorStatus is SensorStatus.Active) {
                UnseenArrowIndicator(arrow = arrow, widthPx = wPx, heightPx = hPx)
            }
        }

        // Layer 5: Minimal Phase 2 HUD
        Box(
            modifier = Modifier
                .fillMaxSize()
                .safeDrawingPadding()
                .padding(14.dp),
        ) {
            // Center crosshair with hit marker flash
            if (hud.phase == GamePhase.PLAYING) {
                CrosshairReticle(
                    hit = hud.hitMarkerActive,
                    modifier = Modifier.align(Alignment.Center),
                )
            }

            // Top-left: Ammo + Reload state
            AmmoPanel(
                hud = hud,
                modifier = Modifier.align(Alignment.TopStart),
            )

            // Top-center: Wave / Score / Kills / Sector status
            TopStatusStrip(
                hud = hud,
                fov = fovInfo,
                modifier = Modifier.align(Alignment.TopCenter),
            )

            // Top-right: Player HP bar
            HpPanel(
                hp = hud.hp,
                maxHp = hud.maxHp,
                modifier = Modifier.align(Alignment.TopEnd),
            )

            // Wave / status announcement banner
            if (hud.bannerMessage.isNotEmpty() && hud.phase == GamePhase.PLAYING) {
                Text(
                    text = hud.bannerMessage,
                    color = TacticalText,
                    fontSize = 24.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .padding(top = 64.dp),
                )
            }

            // Bottom-left: Reload + Recenter + tracking note
            if (hud.phase == GamePhase.PLAYING) {
                Row(
                    modifier = Modifier.align(Alignment.BottomStart),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.Bottom,
                ) {
                    OutlinedButton(
                        onClick = { simulation.requestReload() },
                        enabled = !hud.reloading && hud.mag < hud.maxMag && hud.spare > 0,
                        border = BorderStroke(1.dp, TacticalBorder),
                        colors = ButtonDefaults.outlinedButtonColors(
                            containerColor = TacticalPanel,
                            contentColor = TacticalText,
                            disabledContainerColor = TacticalPanel.copy(alpha = 0.45f),
                            disabledContentColor = TacticalMuted.copy(alpha = 0.6f),
                        ),
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier.height(48.dp),
                    ) {
                        Text(
                            text = if (hud.reloading) "Reloading..." else "Reload",
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 14.sp,
                        )
                    }

                    OutlinedButton(
                        onClick = { orientationTracker.recenter() },
                        enabled = sensorStatus is SensorStatus.Active,
                        border = BorderStroke(1.dp, TacticalBorder),
                        colors = ButtonDefaults.outlinedButtonColors(
                            containerColor = TacticalPanel,
                            contentColor = TacticalText,
                        ),
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier.height(48.dp),
                    ) {
                        Text(
                            text = "Recenter",
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 14.sp,
                        )
                    }
                }

                // Bottom-right: Multi-touch safe Fire button (tap = 1 shot, hold = auto 0.32 s)
                FireButton(
                    enabled = sensorStatus is SensorStatus.Active,
                    onFireDown = { simulation.setFireHeld(true) },
                    onFireUp = { simulation.setFireHeld(false) },
                    modifier = Modifier.align(Alignment.BottomEnd),
                )
            }

            // Explicit blocking error overlay if no hardware gyroscope is present
            if (sensorStatus is SensorStatus.NoGyroscope) {
                ErrorBanner(
                    title = "No Gyroscope Available",
                    message = (sensorStatus as SensorStatus.NoGyroscope).reason,
                    modifier = Modifier.align(Alignment.Center),
                )
            } else if (cameraError != null) {
                ErrorBanner(
                    title = "Camera Error",
                    message = cameraError!!,
                    modifier = Modifier.align(Alignment.Center),
                )
            }
        }

        // Layer 6: Game Over overlay with Restart (full menus arrive in Phase 4)
        if (hud.phase == GamePhase.GAME_OVER) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color(0xD80D110D)),
                contentAlignment = Alignment.Center,
            ) {
                Column(
                    modifier = Modifier
                        .widthIn(max = 460.dp)
                        .background(TacticalPanel, RoundedCornerShape(12.dp))
                        .border(1.dp, TacticalBorder, RoundedCornerShape(12.dp))
                        .padding(28.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(
                        text = "Drone Swarm Won",
                        color = TacticalText,
                        fontSize = 26.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        text = "Score ${hud.score} · ${hud.kills} drones destroyed · Wave ${hud.wave}",
                        color = TacticalMuted,
                        fontSize = 14.sp,
                        fontFamily = FontFamily.Monospace,
                        textAlign = TextAlign.Center,
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Button(
                        onClick = { simulation.requestRestart() },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = TacticalAmber,
                            contentColor = Color(0xFF1A1205),
                        ),
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier.height(48.dp).width(180.dp),
                    ) {
                        Text("Restart", fontWeight = FontWeight.Bold, fontSize = 16.sp)
                    }
                }
            }
        }
    }
}

@Composable
private fun AmmoPanel(
    hud: GameHudState,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .background(TacticalPanel, RoundedCornerShape(8.dp))
            .border(1.dp, TacticalBorder, RoundedCornerShape(8.dp))
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(2.dp),
            modifier = Modifier.height(16.dp),
            verticalAlignment = Alignment.Bottom,
        ) {
            for (i in 0 until hud.maxMag) {
                Box(
                    modifier = Modifier
                        .width(3.dp)
                        .fillMaxHeight(if (i < hud.mag) 1f else 0.3f)
                        .background(
                            color = if (i < hud.mag) TacticalAmber else Color(0xFF333B46),
                            shape = RoundedCornerShape(topStart = 2.dp, topEnd = 2.dp),
                        )
                )
            }
        }
        Text(
            text = if (hud.reloading) {
                String.format(Locale.US, "Reloading %d%%", (hud.reloadProgress * 100f).roundToInt())
            } else {
                "${hud.mag} / ${hud.spare} spare"
            },
            color = TacticalText,
            fontSize = 12.sp,
            fontFamily = FontFamily.Monospace,
            fontWeight = FontWeight.SemiBold,
        )
    }
}

@Composable
private fun TopStatusStrip(
    hud: GameHudState,
    fov: CameraFovInfo,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .background(TacticalPanel, RoundedCornerShape(8.dp))
            .border(1.dp, TacticalBorder, RoundedCornerShape(8.dp))
            .padding(horizontal = 14.dp, vertical = 7.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = "Wave ${hud.wave} · Score ${hud.score} · Kills ${hud.kills}",
            color = TacticalText,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            fontFamily = FontFamily.Monospace,
        )
        Text(
            text = String.format(
                Locale.US,
                "Sec %d/6 · %d vis / %d left · VFOV %.0f°",
                hud.viewSector + 1,
                hud.visibleCount,
                hud.aliveCount,
                fov.verticalFovDeg,
            ),
            color = TacticalMuted,
            fontSize = 10.sp,
            fontFamily = FontFamily.Monospace,
        )
    }
}

@Composable
private fun HpPanel(
    hp: Int,
    maxHp: Int,
    modifier: Modifier = Modifier,
) {
    val ratio = (hp.toFloat() / maxHp.coerceAtLeast(1).toFloat()).coerceIn(0f, 1f)
    val fillCol = when {
        ratio > 0.5f -> Color(0xFF65C84A)
        ratio > 0.25f -> Color(0xFFE8A020)
        else -> TacticalDanger
    }

    Column(
        modifier = modifier
            .width(164.dp)
            .background(TacticalPanel, RoundedCornerShape(8.dp))
            .border(1.dp, TacticalBorder, RoundedCornerShape(8.dp))
            .padding(horizontal = 12.dp, vertical = 8.dp),
        horizontalAlignment = Alignment.End,
        verticalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Text(
            text = "HP $hp / $maxHp",
            color = TacticalText,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            fontFamily = FontFamily.Monospace,
        )
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(10.dp)
                .background(Color(0x99000000), RoundedCornerShape(3.dp))
                .border(1.dp, TacticalText.copy(alpha = 0.65f), RoundedCornerShape(3.dp)),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(ratio)
                    .fillMaxHeight()
                    .background(fillCol, RoundedCornerShape(2.dp)),
            )
        }
    }
}

@Composable
private fun FireButton(
    enabled: Boolean,
    onFireDown: () -> Unit,
    onFireUp: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var pressed by remember { mutableStateOf(false) }

    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .size(96.dp)
            .alpha(if (enabled) 1f else 0.4f)
            .clip(CircleShape)
            .background(if (pressed) Color(0xFFE03A24) else Color(0xCCC6331F))
            .border(2.5.dp, Color(0xFFF6EAD2), CircleShape)
            .pointerInput(enabled) {
                if (!enabled) return@pointerInput
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    pressed = true
                    onFireDown()
                    try {
                        waitForUpOrCancellation()
                    } finally {
                        pressed = false
                        onFireUp()
                    }
                }
            },
    ) {
        Text(
            text = "FIRE",
            color = TacticalText,
            fontWeight = FontWeight.Bold,
            fontSize = 19.sp,
            letterSpacing = 1.sp,
        )
    }
}

@Composable
private fun CrosshairReticle(
    hit: Boolean,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier.size(28.dp)) {
        val cx = size.width * 0.5f
        val cy = size.height * 0.5f
        val col = if (hit) Color(0xFFFF3B30) else Color.White.copy(alpha = 0.85f)
        val stroke = if (hit) 2.4.dp.toPx() else 1.6.dp.toPx()

        drawCircle(
            color = col,
            radius = 9.dp.toPx(),
            center = Offset(cx, cy),
            style = androidx.compose.ui.graphics.drawscope.Stroke(width = stroke),
        )
        if (hit) {
            val d1 = 4.dp.toPx()
            val d2 = 12.dp.toPx()
            drawLine(col, Offset(cx - d2, cy - d2), Offset(cx - d1, cy - d1), stroke)
            drawLine(col, Offset(cx + d1, cy - d1), Offset(cx + d2, cy - d2), stroke)
            drawLine(col, Offset(cx - d2, cy + d2), Offset(cx - d1, cy + d1), stroke)
            drawLine(col, Offset(cx + d1, cy + d1), Offset(cx + d2, cy + d2), stroke)
        } else {
            drawCircle(color = TacticalAmber, radius = 2.dp.toPx(), center = Offset(cx, cy))
        }
    }
}

@Composable
private fun UnseenArrowIndicator(
    arrow: OffscreenArrow,
    widthPx: Float,
    heightPx: Float,
) {
    val glyph = when (arrow.direction) {
        ArrowDirection.LEFT -> "◀"
        ArrowDirection.RIGHT -> "▶"
        ArrowDirection.UP -> "▲"
        ArrowDirection.DOWN -> "▼"
    }
    val x = (arrow.normX * widthPx).roundToInt() - 28
    val y = (arrow.normY * heightPx).roundToInt() - 28
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier.offset { IntOffset(x, y) },
    ) {
        Text(
            text = glyph,
            color = Color(0xFFFF5A3A),
            fontSize = 36.sp,
            fontWeight = FontWeight.Bold,
        )
        Text(
            text = "${arrow.unseenCount}",
            color = TacticalText,
            fontSize = 11.sp,
            fontFamily = FontFamily.Monospace,
            fontWeight = FontWeight.Bold,
            modifier = Modifier
                .background(TacticalPanel, RoundedCornerShape(4.dp))
                .padding(horizontal = 5.dp, vertical = 1.dp),
        )
    }
}

@Composable
private fun ErrorBanner(
    title: String,
    message: String,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .widthIn(max = 460.dp)
            .background(TacticalDangerBg, RoundedCornerShape(10.dp))
            .border(1.dp, TacticalDanger, RoundedCornerShape(10.dp))
            .padding(20.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = title,
            color = Color.White,
            fontWeight = FontWeight.Bold,
            fontSize = 18.sp,
        )
        Text(
            text = message,
            color = TacticalText,
            fontSize = 13.sp,
            textAlign = TextAlign.Center,
            lineHeight = 19.sp,
        )
    }
}

@Composable
private fun StatusCardScreen(
    title: String,
    body: String,
    primaryLabel: String?,
    onPrimaryClick: (() -> Unit)?,
    secondaryLabel: String?,
    onSecondaryClick: (() -> Unit)?,
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(TacticalBg)
            .safeDrawingPadding()
            .padding(24.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = 520.dp)
                .background(TacticalPanel, RoundedCornerShape(12.dp))
                .border(1.dp, TacticalBorder, RoundedCornerShape(12.dp))
                .padding(28.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                text = "AR DRONE WARS",
                color = TacticalAmber,
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 1.6.sp,
            )
            Spacer(modifier = Modifier.height(10.dp))
            Text(
                text = title,
                color = TacticalText,
                fontSize = 22.sp,
                fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center,
            )
            Spacer(modifier = Modifier.height(10.dp))
            Text(
                text = body,
                color = TacticalMuted,
                fontSize = 14.sp,
                textAlign = TextAlign.Center,
                lineHeight = 20.sp,
            )
            if (primaryLabel != null && onPrimaryClick != null) {
                Spacer(modifier = Modifier.height(20.dp))
                Row(
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Button(
                        onClick = onPrimaryClick,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = TacticalAmber,
                            contentColor = Color(0xFF1A1205),
                        ),
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier.weight(1f).height(48.dp),
                    ) {
                        Text(primaryLabel, fontWeight = FontWeight.Bold)
                    }
                    if (secondaryLabel != null && onSecondaryClick != null) {
                        OutlinedButton(
                            onClick = onSecondaryClick,
                            border = BorderStroke(1.dp, TacticalBorder),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = TacticalText),
                            shape = RoundedCornerShape(8.dp),
                            modifier = Modifier.weight(1f).height(48.dp),
                        ) {
                            Text(secondaryLabel, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            }
        }
    }
}
