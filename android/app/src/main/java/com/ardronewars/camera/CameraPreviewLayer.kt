package com.ardronewars.camera

import android.content.Context
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.CaptureResult
import android.hardware.camera2.TotalCaptureResult
import android.util.Size
import android.view.Surface
import androidx.annotation.OptIn
import androidx.camera.camera2.interop.Camera2CameraInfo
import androidx.camera.camera2.interop.Camera2Interop
import androidx.camera.camera2.interop.ExperimentalCamera2Interop
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlin.math.abs

/**
 * Full-screen CameraX back camera preview using PreviewView (FILL_CENTER).
 * Scales smoothly via graphicsLayer in mathematical lockstep with the OpenGL virtual FOV
 * during 2.5x scoping so camera imagery and 3D drones stay pixel-locked with zero lens-switch lag.
 */
@OptIn(ExperimentalCamera2Interop::class)
@Composable
fun CameraPreviewLayer(
    modifier: Modifier = Modifier,
    zoomRatio: Float = 1f,
    onFovUpdated: (CameraFovInfo) -> Unit,
    onCameraError: (String) -> Unit,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    val previewView = remember {
        PreviewView(context).apply {
            implementationMode = PreviewView.ImplementationMode.PERFORMANCE
            scaleType = PreviewView.ScaleType.FILL_CENTER
        }
    }

    var activeCamera by remember { mutableStateOf<Camera?>(null) }
    var activePreview by remember { mutableStateOf<Preview?>(null) }
    var activeCameraId by remember { mutableStateOf<String?>(null) }
    var liveFocalMm by remember { mutableStateOf<Float?>(null) }

    fun recomputeFov(focalOverride: Float? = liveFocalMm) {
        val camId = activeCameraId ?: return
        val w = previewView.width
        val h = previewView.height
        if (w <= 0 || h <= 0) return

        val surfaceRot = currentSurfaceRotation(context)
        val displayDeg = surfaceRotationToDegrees(surfaceRot)
        val resInfo = activePreview?.resolutionInfo
        val streamSize: Size? = resInfo?.resolution
        val streamRotDeg: Int? = resInfo?.rotationDegrees

        val info = CameraFovCalculator.calculate(
            context = context,
            cameraId = camId,
            displayRotationDegrees = displayDeg,
            viewWidthPx = w,
            viewHeightPx = h,
            streamBufferSize = streamSize,
            streamBufferRotationDeg = streamRotDeg,
            liveFocalLengthMm = focalOverride,
        )
        onFovUpdated(info)
    }

    DisposableEffect(lifecycleOwner, previewView) {
        val mainExecutor = ContextCompat.getMainExecutor(context)
        val cameraProviderFuture = ProcessCameraProvider.getInstance(context)
        var disposed = false
        var lastReportedFocal = -1f

        val displayManager =
            context.getSystemService(Context.DISPLAY_SERVICE) as android.hardware.display.DisplayManager
        val displayListener = object : android.hardware.display.DisplayManager.DisplayListener {
            override fun onDisplayAdded(displayId: Int) = Unit
            override fun onDisplayRemoved(displayId: Int) = Unit
            override fun onDisplayChanged(displayId: Int) {
                if (!disposed) {
                    activePreview?.targetRotation = currentSurfaceRotation(context)
                    recomputeFov()
                }
            }
        }
        displayManager.registerDisplayListener(displayListener, android.os.Handler(android.os.Looper.getMainLooper()))

        val layoutListener = android.view.View.OnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            activePreview?.targetRotation = currentSurfaceRotation(context)
            recomputeFov()
        }
        previewView.addOnLayoutChangeListener(layoutListener)

        cameraProviderFuture.addListener({
            if (disposed) return@addListener
            try {
                val cameraProvider = cameraProviderFuture.get()
                val previewBuilder = Preview.Builder()
                    .setTargetRotation(currentSurfaceRotation(context))

                // Read live autofocus/zoom focal length from Camera2 capture results.
                Camera2Interop.Extender(previewBuilder).setSessionCaptureCallback(
                    object : CameraCaptureSession.CaptureCallback() {
                        override fun onCaptureCompleted(
                            session: CameraCaptureSession,
                            request: CaptureRequest,
                            result: TotalCaptureResult,
                        ) {
                            val focal = result.get(CaptureResult.LENS_FOCAL_LENGTH) ?: return
                            if (focal > 0f && abs(focal - lastReportedFocal) > 0.01f) {
                                lastReportedFocal = focal
                                mainExecutor.execute {
                                    if (!disposed) {
                                        liveFocalMm = focal
                                        recomputeFov(focal)
                                    }
                                }
                            }
                        }
                    }
                )

                val preview = previewBuilder.build().also {
                    it.setSurfaceProvider(previewView.surfaceProvider)
                }

                cameraProvider.unbindAll()
                val camera = cameraProvider.bindToLifecycle(
                    lifecycleOwner,
                    CameraSelector.DEFAULT_BACK_CAMERA,
                    preview,
                )

                activePreview = preview
                activeCamera = camera
                activeCameraId = Camera2CameraInfo.from(camera.cameraInfo).cameraId
                recomputeFov()

                // Re-run once preview frames begin flowing so resolutionInfo is populated.
                previewView.previewStreamState.observe(lifecycleOwner) { streamState ->
                    if (!disposed && streamState == PreviewView.StreamState.STREAMING) {
                        recomputeFov()
                    }
                }
            } catch (e: Exception) {
                onCameraError(e.message ?: "Unable to start back camera preview.")
            }
        }, mainExecutor)

        onDispose {
            disposed = true
            displayManager.unregisterDisplayListener(displayListener)
            previewView.removeOnLayoutChangeListener(layoutListener)
            try {
                if (cameraProviderFuture.isDone) {
                    cameraProviderFuture.get().unbindAll()
                }
            } catch (_: Exception) {
                // Ignore teardown exceptions if camera was already released.
            }
            activeCamera = null
            activePreview = null
            activeCameraId = null
        }
    }

    AndroidView(
        modifier = modifier.graphicsLayer {
            val s = zoomRatio.coerceIn(1f, 3.5f)
            scaleX = s
            scaleY = s
        },
        factory = { previewView },
    )
}

private fun currentSurfaceRotation(context: Context): Int {
    val dm = context.getSystemService(Context.DISPLAY_SERVICE) as android.hardware.display.DisplayManager
    return dm.getDisplay(android.view.Display.DEFAULT_DISPLAY)?.rotation ?: Surface.ROTATION_90
}

private fun surfaceRotationToDegrees(rotation: Int): Int = when (rotation) {
    Surface.ROTATION_90 -> 90
    Surface.ROTATION_180 -> 180
    Surface.ROTATION_270 -> 270
    else -> 0
}
