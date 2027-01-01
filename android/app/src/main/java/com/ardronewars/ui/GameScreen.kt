package com.ardronewars.ui

import android.os.SystemClock
import androidx.activity.compose.BackHandler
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
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ardronewars.audio.Haptics
import com.ardronewars.audio.SoundEngine
import com.ardronewars.camera.CameraFovInfo
import com.ardronewars.camera.CameraPreviewLayer
import com.ardronewars.game.ArrowDirection
import com.ardronewars.game.DroneKind
import com.ardronewars.game.DroneSimulation
import com.ardronewars.game.GameAudioSink
import com.ardronewars.game.GameHudState
import com.ardronewars.game.GamePhase
import com.ardronewars.game.OffscreenArrow
import com.ardronewars.gl.GlOverlayView
import com.ardronewars.gl.ParticleSystem
import com.ardronewars.sensor.OrientationTracker
import com.ardronewars.sensor.SensorStatus
import com.ardronewars.settings.GameSettings
import kotlinx.coroutines.delay
import java.util.Locale
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

@Composable
fun GameScreen(
    hasCameraPermission: Boolean,
    permanentlyDenied: Boolean,
    supportsGlEs3: Boolean,
    orientationTracker: OrientationTracker,
    soundEngine: SoundEngine,
    haptics: Haptics,
    settings: GameSettings,
    settingsOpen: Boolean,
    onRetryPermission: () -> Unit,
    onOpenAppSettings: () -> Unit,
    onOpenSettings: () -> Unit,
    onToggleSound: () -> Unit,
    onGoHome: () -> Unit,
) {
    if (!supportsGlEs3) {
        StatusCardScreen(
            title = "OpenGL ES 3.0 Required",
            body = "This device does not report OpenGL ES 3.0 support, which is required to render the 3D drone scene.",
            primaryLabel = "Home",
            onPrimaryClick = onGoHome,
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
                "AR Drone Wars renders world-locked 3D drones and your weapon directly over the back camera. Grant Camera access to play."
            },
            primaryLabel = "Retry",
            onPrimaryClick = onRetryPermission,
            secondaryLabel = if (permanentlyDenied) "Open App Settings" else "Home",
            onSecondaryClick = if (permanentlyDenied) onOpenAppSettings else onGoHome,
        )
        return
    }

    val audioSink = remember(soundEngine, haptics) {
        object : GameAudioSink {
            override fun onGunshot() {
                soundEngine.playGunshot()
                haptics.shot()
            }

            override fun onEmptyClick() {
                soundEngine.playEmptyClick()
            }
            override fun onReloadStart() = soundEngine.playReloadSequence()
            override fun onScopeChanged(scoped: Boolean) = soundEngine.playScope(scoped)
            override fun onHit() {
                soundEngine.playHit()
            }
            override fun onEnemyFire() {
                soundEngine.playDroneFire()
            }
            override fun onNearMiss() {
                soundEngine.playNearMiss()
            }
            override fun onExplosion() {
                soundEngine.playExplosion()
            }
            override fun onHurt() = haptics.hurt()
            override fun onGameOver() {
                soundEngine.playGameOver()
            }
            override fun onBossCharge(level: Float, pan: Float) = soundEngine.updateBossCharge(level, pan)
            override fun onSpatialBuzz(gainByKind: Map<DroneKind, Pair<Float, Float>>) {
                soundEngine.updateSpatialBuzz(gainByKind)
            }
            override fun onSpatialBuzzArrays(gains: FloatArray, pans: FloatArray) {
                soundEngine.updateSpatialBuzzArrays(gains, pans)
            }
        }
    }

    val particleSystem = remember { ParticleSystem() }
    val simulation = remember(particleSystem, audioSink) { DroneSimulation(particleSystem, audioSink) }

    var fovInfo by remember { mutableStateOf(CameraFovInfo.UNINITIALIZED) }
    var cameraError by remember { mutableStateOf<String?>(null) }
    var sensorStatus by remember { mutableStateOf(orientationTracker.snapshot.status) }
    var hud by remember { mutableStateOf(GameHudState()) }

    // Poll simulation HUD snapshot at 20 Hz without affecting the OpenGL render thread.
    LaunchedEffect(orientationTracker, simulation) {
        while (true) {
            sensorStatus = orientationTracker.snapshot.status
            hud = simulation.hudState
            delay(50L)
        }
    }

    // Silence drone buzz when paused or game over.
    LaunchedEffect(hud.phase, soundEngine) {
        soundEngine.setBuzzMuted(hud.phase != GamePhase.PLAYING)
    }

    // Hardware back button toggles pause or returns Home from Game Over.
    BackHandler(enabled = !settingsOpen) {
        when (hud.phase) {
            GamePhase.PLAYING -> simulation.setPaused(true)
            GamePhase.PAUSED -> simulation.setPaused(false)
            GamePhase.GAME_OVER -> onGoHome()
        }
    }

    Box(modifier = Modifier.fillMaxSize().background(Color.Black)) {
        // Layer 1: Full-screen CameraX back camera preview (scales in lockstep with 2.5x OpenGL zoom)
        CameraPreviewLayer(
            modifier = Modifier.fillMaxSize(),
            zoomRatio = hud.zoomRatio,
            onFovUpdated = { fovInfo = it },
            onCameraError = { cameraError = it },
        )

        // Layer 2: Transparent OpenGL ES 3.0 drone, particle & 3D weapon renderer above camera
        GlOverlayView(
            orientationTracker = orientationTracker,
            simulation = simulation,
            particleSystem = particleSystem,
            verticalFovDeg = fovInfo.verticalFovDeg,
            fovTrimDeg = settings.fovTrimDeg,
            modifier = Modifier.fillMaxSize(),
        )

        // Layer 2b: Smooth 0.55 s cinematic machined metal scope ring (camera stays visible outside ring)
        if (hud.scopeProgress > 0.01f && hud.phase == GamePhase.PLAYING) {
            ScopeRingOverlay(
                scopeProgress = hud.scopeProgress,
                recoil = hud.recoilAmount,
                modifier = Modifier.fillMaxSize(),
            )
        }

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

        // Layer 3b: Subtle EVADED micro-feedback on the side where a missed shot streaked past
        if (hud.evadedFlashAlpha > 0.04f && hud.phase == GamePhase.PLAYING) {
            val evAlign = when {
                hud.evadedSide < -0.2f -> Alignment.CenterStart
                hud.evadedSide > 0.2f -> Alignment.CenterEnd
                else -> Alignment.TopCenter
            }
            Text(
                text = "EVADED",
                color = Color(0xFF7BE8FF).copy(alpha = (hud.evadedFlashAlpha * 0.85f).coerceIn(0f, 0.9f)),
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                fontFamily = FontFamily.Monospace,
                letterSpacing = 1.6.sp,
                modifier = Modifier
                    .align(evAlign)
                    .safeDrawingPadding()
                    .padding(horizontal = 24.dp, vertical = 72.dp),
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

        // Layer 5: Tactical HUD
        Box(
            modifier = Modifier
                .fillMaxSize()
                .safeDrawingPadding()
                .padding(14.dp),
        ) {
            // Center crosshair smoothly crossfades out as red-dot scope ring fades in
            val crosshairAlpha = if (hud.hitMarkerActive) 1f else (1f - hud.scopeProgress).coerceIn(0f, 1f)
            if (hud.phase == GamePhase.PLAYING && crosshairAlpha > 0.02f) {
                CrosshairReticle(
                    hit = hud.hitMarkerActive,
                    modifier = Modifier
                        .align(Alignment.Center)
                        .alpha(crosshairAlpha),
                )
            }

            // Top-left: Ammo + Pause button
            Row(
                modifier = Modifier.align(Alignment.TopStart),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.Top,
            ) {
                AmmoPanel(hud = hud)
                if (hud.phase == GamePhase.PLAYING) {
                    OutlinedButton(
                        onClick = { simulation.setPaused(true) },
                        border = BorderStroke(1.dp, TacticalBorder),
                        colors = ButtonDefaults.outlinedButtonColors(
                            containerColor = TacticalPanel,
                            contentColor = TacticalText,
                        ),
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier.height(44.dp),
                    ) {
                        Text("Pause", fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                    }
                }
            }

            // Top-center: Wave / Score / Kills / Sector status
            TopStatusStrip(
                hud = hud,
                fov = fovInfo,
                fovTrimDeg = settings.fovTrimDeg,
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

            // Bottom-left: Reload (scaled) + Recenter + Sound toggle
            if (hud.phase == GamePhase.PLAYING) {
                val reloadScale = settings.reloadButtonScale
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
                        modifier = Modifier
                            .height((48f * reloadScale).dp)
                            .widthIn(min = (92f * reloadScale).dp),
                    ) {
                        Text(
                            text = if (hud.reloading) "Reloading..." else "Reload",
                            fontWeight = FontWeight.SemiBold,
                            fontSize = (13f + reloadScale * 1.5f).sp,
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

                    OutlinedButton(
                        onClick = onToggleSound,
                        border = BorderStroke(1.dp, if (!settings.soundEnabled) TacticalDanger else TacticalBorder),
                        colors = ButtonDefaults.outlinedButtonColors(
                            containerColor = TacticalPanel,
                            contentColor = if (!settings.soundEnabled) Color(0xFFFF8F85) else TacticalText,
                        ),
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier.height(48.dp),
                    ) {
                        Text(
                            text = if (settings.soundEnabled) "Sound on" else "Sound off",
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 14.sp,
                        )
                    }
                }

                // Bottom-right: Multi-touch safe Scope + Fire buttons (scales from Settings)
                Row(
                    modifier = Modifier.align(Alignment.BottomEnd),
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                    verticalAlignment = Alignment.Bottom,
                ) {
                    ScopeButton(
                        enabled = sensorStatus is SensorStatus.Active,
                        isScoped = hud.scoped,
                        buttonScale = settings.scopeButtonScale,
                        getCurrentlyScoped = { simulation.isScoped() },
                        onSetScoped = { simulation.setScoped(it) },
                    )
                    FireButton(
                        enabled = sensorStatus is SensorStatus.Active,
                        buttonScale = settings.fireButtonScale,
                        onFireDown = { simulation.setFireHeld(true) },
                        onFireUp = { simulation.setFireHeld(false) },
                    )
                }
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

        // Layer 6: Pause overlay (Resume, Restart, Settings, Home)
        if (hud.phase == GamePhase.PAUSED && !settingsOpen) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color(0xC80B0E12)),
                contentAlignment = Alignment.Center,
            ) {
                Column(
                    modifier = Modifier
                        .widthIn(max = 420.dp)
                        .fillMaxWidth()
                        .background(TacticalPanel, RoundedCornerShape(12.dp))
                        .border(1.dp, TacticalBorder, RoundedCornerShape(12.dp))
                        .padding(26.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(
                        text = "Paused",
                        color = TacticalText,
                        fontSize = 26.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        text = "Wave ${hud.wave} · Score ${hud.score} · Kills ${hud.kills}",
                        color = TacticalMuted,
                        fontSize = 13.sp,
                        fontFamily = FontFamily.Monospace,
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Button(
                        onClick = { simulation.setPaused(false) },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = TacticalAmber,
                            contentColor = Color(0xFF1A1205),
                        ),
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier.fillMaxWidth().height(48.dp),
                    ) {
                        Text("Resume", fontWeight = FontWeight.Bold, fontSize = 16.sp)
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        OutlinedButton(
                            onClick = { simulation.requestRestart() },
                            border = BorderStroke(1.dp, TacticalBorder),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = TacticalText),
                            shape = RoundedCornerShape(8.dp),
                            modifier = Modifier.weight(1f).height(46.dp),
                        ) {
                            Text("Restart", fontWeight = FontWeight.SemiBold)
                        }
                        OutlinedButton(
                            onClick = onOpenSettings,
                            border = BorderStroke(1.dp, TacticalBorder),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = TacticalText),
                            shape = RoundedCornerShape(8.dp),
                            modifier = Modifier.weight(1f).height(46.dp),
                        ) {
                            Text("Settings", fontWeight = FontWeight.SemiBold)
                        }
                    }
                    OutlinedButton(
                        onClick = onGoHome,
                        border = BorderStroke(1.dp, TacticalBorder),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = TacticalMuted),
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier.fillMaxWidth().height(44.dp),
                    ) {
                        Text("Home", fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }

        // Layer 7: Game Over overlay (Restart, Home)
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
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Button(
                            onClick = { simulation.requestRestart() },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = TacticalAmber,
                                contentColor = Color(0xFF1A1205),
                            ),
                            shape = RoundedCornerShape(8.dp),
                            modifier = Modifier.height(48.dp).width(150.dp),
                        ) {
                            Text("Restart", fontWeight = FontWeight.Bold, fontSize = 16.sp)
                        }
                        OutlinedButton(
                            onClick = onGoHome,
                            border = BorderStroke(1.dp, TacticalBorder),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = TacticalText),
                            shape = RoundedCornerShape(8.dp),
                            modifier = Modifier.height(48.dp).width(130.dp),
                        ) {
                            Text("Home", fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
                        }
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
    fovTrimDeg: Float,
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
                (fov.verticalFovDeg + fovTrimDeg).coerceIn(15f, 150f),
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
    buttonScale: Float,
    onFireDown: () -> Unit,
    onFireUp: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var pressed by remember { mutableStateOf(false) }

    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .size((96f * buttonScale).dp)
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
            fontSize = (18f * buttonScale.coerceIn(0.75f, 1.45f)).sp,
            letterSpacing = 1.sp,
        )
    }
}

@Composable
private fun ScopeButton(
    enabled: Boolean,
    isScoped: Boolean,
    buttonScale: Float,
    getCurrentlyScoped: () -> Boolean,
    onSetScoped: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    var pressed by remember { mutableStateOf(false) }

    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .size((78f * buttonScale).dp)
            .alpha(if (enabled) 1f else 0.4f)
            .clip(CircleShape)
            .background(
                when {
                    pressed -> Color(0xD8E8A020)
                    isScoped -> Color(0xCC2C4A3B)
                    else -> Color(0xCC18202A)
                }
            )
            .border(
                width = 2.dp,
                color = if (isScoped || pressed) TacticalAmber else Color(0xFFF6EAD2),
                shape = CircleShape,
            )
            .pointerInput(enabled) {
                if (!enabled) return@pointerInput
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    val wasScoped = getCurrentlyScoped()
                    val downAtMs = SystemClock.elapsedRealtime()
                    pressed = true
                    // Immediately zoom in on touch-down so hold feels instant.
                    onSetScoped(true)
                    try {
                        val up = waitForUpOrCancellation()
                        if (up != null) {
                            val heldMs = SystemClock.elapsedRealtime() - downAtMs
                            if (heldMs < 250L) {
                                // Short tap toggles scope state.
                                onSetScoped(!wasScoped)
                            } else {
                                // Hold (>= 250 ms) is momentary while pressed.
                                onSetScoped(false)
                            }
                        } else {
                            onSetScoped(false)
                        }
                    } finally {
                        pressed = false
                    }
                }
            },
    ) {
        Text(
            text = "SCOPE",
            color = if (pressed) Color(0xFF1A1205) else TacticalText,
            fontWeight = FontWeight.Bold,
            fontSize = 13.sp,
            letterSpacing = 0.8.sp,
        )
    }
}

@Composable
private fun ScopeRingOverlay(
    scopeProgress: Float,
    recoil: Float,
    modifier: Modifier = Modifier,
) {
    Canvas(
        modifier = modifier.graphicsLayer {
            alpha = scopeProgress.coerceIn(0f, 1f)
            translationY = -recoil * 16.dp.toPx()
            val settle = 1.18f - 0.18f * scopeProgress.coerceIn(0f, 1f)
            val sc = settle + recoil * 0.04f
            scaleX = sc
            scaleY = sc
        }
    ) {
        val cx = size.width * 0.5f
        val cy = size.height * 0.5f
        val minDim = min(size.width, size.height)
        val innerR = minDim * 0.34f
        val ringW = minDim * 0.036f
        val outerR = innerR + ringW

        // Faint cyan-tinted glass interior (NO black masking outside the ring!)
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(
                    Color(0x0664D2FF),
                    Color(0x143FA8E0),
                    Color(0x281B5E86),
                ),
                center = Offset(cx, cy),
                radius = innerR,
            ),
            radius = innerR,
            center = Offset(cx, cy),
        )

        // Subtle diagonal glass glare arc
        drawLine(
            color = Color.White.copy(alpha = 0.09f),
            start = Offset(cx - innerR * 0.58f, cy - innerR * 0.52f),
            end = Offset(cx + innerR * 0.16f, cy - innerR * 0.82f),
            strokeWidth = 3.dp.toPx(),
        )

        // Outer machined metal bezel (transparent outside!)
        drawCircle(
            brush = Brush.linearGradient(
                colors = listOf(
                    Color(0xFF3E454E),
                    Color(0xFF181C21),
                    Color(0xFF565F6B),
                    Color(0xFF1D2228),
                ),
                start = Offset(cx - outerR, cy - outerR),
                end = Offset(cx + outerR, cy + outerR),
            ),
            radius = innerR + ringW * 0.5f,
            center = Offset(cx, cy),
            style = Stroke(width = ringW),
        )

        // Thin bright chamfer edges
        drawCircle(
            color = Color(0xAA9DA8B6),
            radius = outerR,
            center = Offset(cx, cy),
            style = Stroke(width = 1.4.dp.toPx()),
        )
        drawCircle(
            color = Color(0xCC0C0F13),
            radius = innerR,
            center = Offset(cx, cy),
            style = Stroke(width = 2.dp.toPx()),
        )
        drawCircle(
            color = Color(0x554CC2FF),
            radius = innerR - 1.5.dp.toPx(),
            center = Offset(cx, cy),
            style = Stroke(width = 1.dp.toPx()),
        )

        // Radial knurling tick marks around bezel
        val tickCount = 36
        for (i in 0 until tickCount) {
            val angle = i * (2.0 * PI / tickCount)
            val isMajor = i % 9 == 0
            val r0 = innerR + ringW * (if (isMajor) 0.12f else 0.28f)
            val r1 = outerR - ringW * (if (isMajor) 0.12f else 0.28f)
            val ca = cos(angle).toFloat()
            val sa = sin(angle).toFloat()
            drawLine(
                color = if (isMajor) Color(0xCCDCE4EE) else Color(0x667B8694),
                start = Offset(cx + ca * r0, cy + sa * r0),
                end = Offset(cx + ca * r1, cy + sa * r1),
                strokeWidth = if (isMajor) 2.dp.toPx() else 1.dp.toPx(),
            )
        }

        // Precision optical crosshair lines with clear center gap
        val lineCol = Color.White.copy(alpha = 0.42f)
        val lineW = 1.dp.toPx()
        val gap = innerR * 0.12f
        val end = innerR * 0.92f
        drawLine(lineCol, Offset(cx - end, cy), Offset(cx - gap, cy), lineW)
        drawLine(lineCol, Offset(cx + gap, cy), Offset(cx + end, cy), lineW)
        drawLine(lineCol, Offset(cx, cy - end), Offset(cx, cy - gap), lineW)
        drawLine(lineCol, Offset(cx, cy + gap), Offset(cx, cy + end), lineW)

        // Glowing red dot sight reticle
        drawCircle(
            color = Color(0x44FF2D20),
            radius = 9.dp.toPx(),
            center = Offset(cx, cy),
        )
        drawCircle(
            color = Color(0xAAFF3B30),
            radius = 5.dp.toPx(),
            center = Offset(cx, cy),
            style = Stroke(width = 1.dp.toPx()),
        )
        drawCircle(
            color = Color(0xFFFF261A),
            radius = 2.6.dp.toPx(),
            center = Offset(cx, cy),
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
