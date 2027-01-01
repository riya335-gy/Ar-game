package com.ardronewars.gl

import android.graphics.PixelFormat
import android.opengl.GLSurfaceView
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.ardronewars.game.DroneSimulation
import com.ardronewars.sensor.OrientationTracker

/**
 * Transparent OpenGL ES 3.0 GLSurfaceView hosted in Jetpack Compose AndroidView.
 * Uses setZOrderMediaOverlay(true) so it renders cleanly ABOVE CameraX PreviewView
 * while allowing Jetpack Compose HUD controls to remain cleanly ABOVE OpenGL.
 */
@Composable
fun GlOverlayView(
    orientationTracker: OrientationTracker,
    simulation: DroneSimulation,
    particleSystem: ParticleSystem,
    verticalFovDeg: Float,
    fovTrimDeg: Float = 0f,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    val renderer = remember(orientationTracker, simulation, particleSystem) {
        DroneWorldRenderer(
            orientationTracker = orientationTracker,
            simulation = simulation,
            particleSystem = particleSystem,
        )
    }

    LaunchedEffect(verticalFovDeg) {
        renderer.setVerticalFovDegrees(verticalFovDeg)
    }

    LaunchedEffect(fovTrimDeg) {
        renderer.setFovTrimDegrees(fovTrimDeg)
    }

    val glSurfaceView = remember(context, renderer) {
        GLSurfaceView(context).apply {
            setEGLContextClientVersion(3)
            setEGLConfigChooser(8, 8, 8, 8, 16, 0)
            holder.setFormat(PixelFormat.TRANSLUCENT)
            setZOrderMediaOverlay(true)
            setRenderer(renderer)
            renderMode = GLSurfaceView.RENDERMODE_CONTINUOUSLY
            preserveEGLContextOnPause = true
        }
    }

    DisposableEffect(lifecycleOwner, glSurfaceView) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> glSurfaceView.onResume()
                Lifecycle.Event.ON_PAUSE -> glSurfaceView.onPause()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            glSurfaceView.onPause()
        }
    }

    AndroidView(
        modifier = modifier,
        factory = { glSurfaceView },
    )
}
