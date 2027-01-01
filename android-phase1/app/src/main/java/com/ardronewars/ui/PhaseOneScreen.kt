package com.ardronewars.ui

import android.view.Surface
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ardronewars.camera.CameraFovInfo
import com.ardronewars.camera.CameraPreviewLayer
import com.ardronewars.gl.CubeTelemetry
import com.ardronewars.gl.GlOverlayView
import com.ardronewars.sensor.OrientationTracker
import com.ardronewars.sensor.SensorStatus
import com.ardronewars.sensor.TrackingSnapshot
import kotlinx.coroutines.delay
import java.util.Locale

@Composable
fun PhaseOneScreen(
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
            body = "This device does not report OpenGL ES 3.0 support, which is required to render the 3D scene.",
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
                "AR Drone Wars renders world-locked 3D objects directly over the back camera. Grant Camera access to start Phase 1 testing."
            },
            primaryLabel = "Retry",
            onPrimaryClick = onRetryPermission,
            secondaryLabel = if (permanentlyDenied) "Open App Settings" else null,
            onSecondaryClick = if (permanentlyDenied) onOpenSettings else null,
        )
        return
    }

    var fovInfo by remember { mutableStateOf(CameraFovInfo.UNINITIALIZED) }
    var cameraError by remember { mutableStateOf<String?>(null) }
    var tracking by remember { mutableStateOf(orientationTracker.snapshot) }
    var cubeTelemetry by remember { mutableStateOf<CubeTelemetry?>(null) }

    LaunchedEffect(orientationTracker) {
        while (true) {
            tracking = orientationTracker.snapshot
            delay(80L)
        }
    }

    Box(modifier = Modifier.fillMaxSize().background(Color.Black)) {
        CameraPreviewLayer(
            modifier = Modifier.fillMaxSize(),
            onFovUpdated = { fovInfo = it },
            onCameraError = { cameraError = it },
        )

        GlOverlayView(
            orientationTracker = orientationTracker,
            verticalFovDeg = fovInfo.verticalFovDeg,
            onTelemetry = { cubeTelemetry = it },
            modifier = Modifier.fillMaxSize(),
        )

        Box(
            modifier = Modifier
                .fillMaxSize()
                .safeDrawingPadding()
                .padding(14.dp),
        ) {
            CenterCrosshair(modifier = Modifier.align(Alignment.Center))

            FovReadoutPanel(
                fov = fovInfo,
                modifier = Modifier.align(Alignment.TopStart),
            )

            SensorReadoutPanel(
                snapshot = tracking,
                cube = cubeTelemetry,
                modifier = Modifier.align(Alignment.TopEnd),
            )

            Text(
                text = "Phase 1 · Rotation-only tracking (cannot handle walking)",
                color = TacticalText.copy(alpha = 0.85f),
                fontSize = 11.sp,
                fontFamily = FontFamily.Monospace,
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .background(TacticalPanel, RoundedCornerShape(6.dp))
                    .padding(horizontal = 10.dp, vertical = 6.dp),
            )

            Button(
                onClick = { orientationTracker.recenter() },
                enabled = tracking.status is SensorStatus.Active,
                colors = ButtonDefaults.buttonColors(
                    containerColor = TacticalAmber,
                    contentColor = Color(0xFF1A1205),
                    disabledContainerColor = TacticalPanel,
                    disabledContentColor = TacticalMuted,
                ),
                shape = RoundedCornerShape(8.dp),
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .height(48.dp),
            ) {
                Text(text = "Recenter", fontWeight = FontWeight.Bold, fontSize = 14.sp)
            }

            val sensorStatus = tracking.status
            if (sensorStatus is SensorStatus.NoGyroscope) {
                ErrorBanner(
                    title = "No Gyroscope Available",
                    message = sensorStatus.reason,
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
    }
}

@Composable
private fun CenterCrosshair(modifier: Modifier = Modifier) {
    Canvas(modifier = modifier.size(24.dp)) {
        val cx = size.width / 2f
        val cy = size.height / 2f
        val arm = 8.dp.toPx()
        val gap = 3.dp.toPx()
        val stroke = 1.5.dp.toPx()
        val col = Color.White.copy(alpha = 0.78f)
        drawLine(col, Offset(cx - arm, cy), Offset(cx - gap, cy), stroke)
        drawLine(col, Offset(cx + gap, cy), Offset(cx + arm, cy), stroke)
        drawLine(col, Offset(cx, cy - arm), Offset(cx, cy - gap), stroke)
        drawLine(col, Offset(cx, cy + gap), Offset(cx, cy + arm), stroke)
        drawCircle(TacticalAmber, radius = 1.8.dp.toPx(), center = Offset(cx, cy))
    }
}

@Composable
private fun FovReadoutPanel(fov: CameraFovInfo, modifier: Modifier = Modifier) {
    val streamText = fov.streamResolution?.let { "${it.width}x${it.height}" } ?: "pending"
    Column(
        modifier = modifier
            .background(TacticalPanel, RoundedCornerShape(8.dp))
            .border(1.dp, TacticalBorder, RoundedCornerShape(8.dp))
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(
            text = "Camera FOV (cam ${fov.cameraId})",
            color = TacticalAmber,
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
        )
        Text(
            text = String.format(Locale.US, "VFOV %.1f° · HFOV %.1f°", fov.verticalFovDeg, fov.horizontalFovDeg),
            color = TacticalText,
            fontSize = 12.sp,
            fontFamily = FontFamily.Monospace,
        )
        Text(
            text = if (fov.focalLengthMm > 0f) {
                String.format(Locale.US, "f=%.2fmm · vis %.2fx%.2fmm", fov.focalLengthMm, fov.visibleSensorWidthMm, fov.visibleSensorHeightMm)
            } else {
                fov.sourceNote
            },
            color = TacticalMuted,
            fontSize = 10.sp,
            fontFamily = FontFamily.Monospace,
        )
        Text(
            text = "Stream $streamText · View ${fov.viewWidthPx}x${fov.viewHeightPx}",
            color = TacticalMuted,
            fontSize = 10.sp,
            fontFamily = FontFamily.Monospace,
        )
    }
}

@Composable
private fun SensorReadoutPanel(snapshot: TrackingSnapshot, cube: CubeTelemetry?, modifier: Modifier = Modifier) {
    val statusText = when (snapshot.status) {
        SensorStatus.Active -> "Active (GameRotVec)"
        SensorStatus.Initializing -> "Initializing..."
        is SensorStatus.NoGyroscope -> "No Gyroscope"
    }
    val statusColor = when (snapshot.status) {
        SensorStatus.Active -> TacticalAmber
        SensorStatus.Initializing -> TacticalMuted
        is SensorStatus.NoGyroscope -> TacticalDanger
    }
    val rotDeg = when (snapshot.displayRotation) {
        Surface.ROTATION_90 -> 90
        Surface.ROTATION_180 -> 180
        Surface.ROTATION_270 -> 270
        else -> 0
    }

    Column(
        modifier = modifier
            .background(TacticalPanel, RoundedCornerShape(8.dp))
            .border(1.dp, TacticalBorder, RoundedCornerShape(8.dp))
            .padding(horizontal = 12.dp, vertical = 8.dp),
        horizontalAlignment = Alignment.End,
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(text = "$statusText · ${rotDeg}°", color = statusColor, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
        Text(
            text = String.format(Locale.US, "Y %+5.1f°  P %+5.1f°  R %+5.1f°", snapshot.yawDeg, snapshot.pitchDeg, snapshot.rollDeg),
            color = TacticalText,
            fontSize = 12.sp,
            fontFamily = FontFamily.Monospace,
        )
        if (cube != null && snapshot.status is SensorStatus.Active) {
            val side = if (cube.inFront) "front" else "behind"
            Text(
                text = String.format(Locale.US, "Cube %.1fm (%s) · %+.1f°, %+.1f°", cube.distanceMeters, side, cube.azimuthFromCenterDeg, cube.elevationFromCenterDeg),
                color = TacticalMuted,
                fontSize = 10.sp,
                fontFamily = FontFamily.Monospace,
            )
        }
    }
}

@Composable
private fun ErrorBanner(title: String, message: String, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier
            .widthIn(max = 460.dp)
            .background(TacticalDangerBg, RoundedCornerShape(10.dp))
            .border(1.dp, TacticalDanger, RoundedCornerShape(10.dp))
            .padding(20.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(text = title, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 18.sp)
        Text(text = message, color = TacticalText, fontSize = 13.sp, textAlign = TextAlign.Center, lineHeight = 19.sp)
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
        modifier = Modifier.fillMaxSize().background(TacticalBg).safeDrawingPadding().padding(24.dp),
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
            Text(text = "AR DRONE WARS", color = TacticalAmber, fontSize = 12.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.6.sp)
            Spacer(modifier = Modifier.height(10.dp))
            Text(text = title, color = TacticalText, fontSize = 22.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
            Spacer(modifier = Modifier.height(10.dp))
            Text(text = body, color = TacticalMuted, fontSize = 14.sp, textAlign = TextAlign.Center, lineHeight = 20.sp)
            if (primaryLabel != null && onPrimaryClick != null) {
                Spacer(modifier = Modifier.height(20.dp))
                Row(
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Button(
                        onClick = onPrimaryClick,
                        colors = ButtonDefaults.buttonColors(containerColor = TacticalAmber, contentColor = Color(0xFF1A1205)),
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
