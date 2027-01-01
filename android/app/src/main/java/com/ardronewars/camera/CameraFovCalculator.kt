package com.ardronewars.camera

import android.content.Context
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.util.Size
import kotlin.math.atan

data class CameraFovInfo(
    val cameraId: String,
    val verticalFovDeg: Float,
    val horizontalFovDeg: Float,
    val focalLengthMm: Float,
    val activeSensorWidthMm: Float,
    val activeSensorHeightMm: Float,
    val visibleSensorWidthMm: Float,
    val visibleSensorHeightMm: Float,
    val streamResolution: Size?,
    val viewWidthPx: Int,
    val viewHeightPx: Int,
    val relativeRotationDeg: Int,
    val exactIntrinsics: Boolean,
    val sourceNote: String,
) {
    companion object {
        val UNINITIALIZED = CameraFovInfo(
            cameraId = "?",
            verticalFovDeg = 55f,
            horizontalFovDeg = 85f,
            focalLengthMm = 0f,
            activeSensorWidthMm = 0f,
            activeSensorHeightMm = 0f,
            visibleSensorWidthMm = 0f,
            visibleSensorHeightMm = 0f,
            streamResolution = null,
            viewWidthPx = 0,
            viewHeightPx = 0,
            relativeRotationDeg = 0,
            exactIntrinsics = false,
            sourceNote = "Waiting for camera intrinsics",
        )
    }
}

/**
 * Computes the virtual OpenGL vertical & horizontal FOV matching the real back camera
 * preview after accounting for:
 *  1. Active array crop within the physical image sensor.
 *  2. Relative orientation between sensor buffer and display orientation.
 *  3. CameraX Preview stream aspect ratio crop inside the active sensor.
 *  4. PreviewView FILL_CENTER crop to the on-screen viewport aspect ratio.
 */
object CameraFovCalculator {

    fun calculate(
        context: Context,
        cameraId: String,
        displayRotationDegrees: Int,
        viewWidthPx: Int,
        viewHeightPx: Int,
        streamBufferSize: Size?,
        streamBufferRotationDeg: Int?,
        liveFocalLengthMm: Float?,
    ): CameraFovInfo {
        if (viewWidthPx <= 0 || viewHeightPx <= 0) {
            return CameraFovInfo.UNINITIALIZED.copy(
                cameraId = cameraId,
                sourceNote = "Waiting for viewport layout",
            )
        }

        val cameraManager = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
        val characteristics = try {
            cameraManager.getCameraCharacteristics(cameraId)
        } catch (_: Exception) {
            return fallback(cameraId, viewWidthPx, viewHeightPx, "CameraCharacteristics unavailable")
        }

        val physicalSize = characteristics.get(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE)
        val availableFocalLengths =
            characteristics.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)
        val focalLengthMm = when {
            liveFocalLengthMm != null && liveFocalLengthMm > 0f -> liveFocalLengthMm
            availableFocalLengths != null && availableFocalLengths.isNotEmpty() -> availableFocalLengths[0]
            else -> 0f
        }

        if (physicalSize == null || physicalSize.width <= 0f || physicalSize.height <= 0f || focalLengthMm <= 0f) {
            return fallback(
                cameraId,
                viewWidthPx,
                viewHeightPx,
                "Missing physical sensor size or focal length",
            )
        }

        // Step 1: Account for active pixel array crop relative to the full pixel array.
        val pixelArray = characteristics.get(CameraCharacteristics.SENSOR_INFO_PIXEL_ARRAY_SIZE)
        val activeArray = characteristics.get(CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE)
        val activeRatioW = if (pixelArray != null && activeArray != null && pixelArray.width > 0) {
            (activeArray.width().toFloat() / pixelArray.width.toFloat()).coerceIn(0.1f, 1f)
        } else {
            1f
        }
        val activeRatioH = if (pixelArray != null && activeArray != null && pixelArray.height > 0) {
            (activeArray.height().toFloat() / pixelArray.height.toFloat()).coerceIn(0.1f, 1f)
        } else {
            1f
        }

        val sensorW = physicalSize.width * activeRatioW
        val sensorH = physicalSize.height * activeRatioH

        // Step 2: Align sensor physical axes with the displayed view orientation.
        val sensorOrientation =
            characteristics.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 90
        val relativeRotationDeg =
            ((sensorOrientation - displayRotationDegrees) % 360 + 360) % 360
        val swapSensorAxes = relativeRotationDeg == 90 || relativeRotationDeg == 270
        val orientedSensorW = if (swapSensorAxes) sensorH else sensorW
        val orientedSensorH = if (swapSensorAxes) sensorW else sensorH
        val sensorAspect = orientedSensorW / orientedSensorH

        // Step 3: Crop sensor area to match CameraX Preview stream buffer aspect ratio.
        val orientedStreamSize = if (streamBufferSize != null && streamBufferSize.width > 0 && streamBufferSize.height > 0) {
            val rot = ((streamBufferRotationDeg ?: relativeRotationDeg) % 360 + 360) % 360
            if (rot == 90 || rot == 270) {
                Size(streamBufferSize.height, streamBufferSize.width)
            } else {
                streamBufferSize
            }
        } else {
            null
        }

        val streamAspect = if (orientedStreamSize != null && orientedStreamSize.height > 0) {
            orientedStreamSize.width.toFloat() / orientedStreamSize.height.toFloat()
        } else {
            sensorAspect
        }

        val streamCropW: Float
        val streamCropH: Float
        if (streamAspect > sensorAspect) {
            // Stream is wider than sensor -> ISP crops top/bottom.
            streamCropW = orientedSensorW
            streamCropH = orientedSensorW / streamAspect
        } else {
            // Stream is taller than sensor -> ISP crops left/right.
            streamCropH = orientedSensorH
            streamCropW = orientedSensorH * streamAspect
        }

        // Step 4: Match PreviewView.ScaleType.FILL_CENTER crop onto viewWidthPx x viewHeightPx.
        val viewAspect = viewWidthPx.toFloat() / viewHeightPx.toFloat()
        val visibleW: Float
        val visibleH: Float
        if (viewAspect > streamAspect) {
            // View is wider than stream -> FILL_CENTER matches width and crops top/bottom.
            visibleW = streamCropW
            visibleH = streamCropW / viewAspect
        } else {
            // View is taller than stream -> FILL_CENTER matches height and crops left/right.
            visibleH = streamCropH
            visibleW = streamCropH * viewAspect
        }

        val vFovDeg = Math.toDegrees(2.0 * atan((visibleH / (2.0 * focalLengthMm)))).toFloat()
            .coerceIn(10f, 150f)
        val hFovDeg = Math.toDegrees(2.0 * atan((visibleW / (2.0 * focalLengthMm)))).toFloat()
            .coerceIn(10f, 150f)

        val note = if (orientedStreamSize != null) {
            if (liveFocalLengthMm != null) "Exact (live focal + stream crop)" else "Exact (characteristics + stream crop)"
        } else {
            "Sensor only (awaiting stream size)"
        }

        return CameraFovInfo(
            cameraId = cameraId,
            verticalFovDeg = vFovDeg,
            horizontalFovDeg = hFovDeg,
            focalLengthMm = focalLengthMm,
            activeSensorWidthMm = orientedSensorW,
            activeSensorHeightMm = orientedSensorH,
            visibleSensorWidthMm = visibleW,
            visibleSensorHeightMm = visibleH,
            streamResolution = orientedStreamSize,
            viewWidthPx = viewWidthPx,
            viewHeightPx = viewHeightPx,
            relativeRotationDeg = relativeRotationDeg,
            exactIntrinsics = orientedStreamSize != null,
            sourceNote = note,
        )
    }

    private fun fallback(
        cameraId: String,
        viewWidthPx: Int,
        viewHeightPx: Int,
        reason: String,
    ): CameraFovInfo {
        val defaultVfov = 55f
        val aspect = viewWidthPx.toFloat() / viewHeightPx.toFloat()
        val hFov = Math.toDegrees(
            2.0 * atan(kotlin.math.tan(Math.toRadians(defaultVfov * 0.5)) * aspect)
        ).toFloat()
        return CameraFovInfo(
            cameraId = cameraId,
            verticalFovDeg = defaultVfov,
            horizontalFovDeg = hFov,
            focalLengthMm = 0f,
            activeSensorWidthMm = 0f,
            activeSensorHeightMm = 0f,
            visibleSensorWidthMm = 0f,
            visibleSensorHeightMm = 0f,
            streamResolution = null,
            viewWidthPx = viewWidthPx,
            viewHeightPx = viewHeightPx,
            relativeRotationDeg = 0,
            exactIntrinsics = false,
            sourceNote = "Fallback 55° VFOV: $reason",
        )
    }
}
