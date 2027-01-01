package com.ardronewars.sensor

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.hardware.display.DisplayManager
import android.os.Handler
import android.os.Looper
import android.view.Display
import android.view.Surface
import com.ardronewars.core.Quaternion
import com.ardronewars.core.Vec3
import kotlin.math.PI
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.hypot

sealed interface SensorStatus {
    data object Initializing : SensorStatus
    data object Active : SensorStatus
    data class NoGyroscope(val reason: String) : SensorStatus
}

data class TrackingSnapshot(
    val status: SensorStatus,
    val cameraToWorld: Quaternion,
    val viewQuaternion: Quaternion,
    val displayRotation: Int,
    val yawDeg: Float,
    val pitchDeg: Float,
    val rollDeg: Float,
    val timestampNs: Long,
) {
    companion object {
        val INITIAL = TrackingSnapshot(
            status = SensorStatus.Initializing,
            cameraToWorld = Quaternion.IDENTITY,
            viewQuaternion = Quaternion.IDENTITY,
            displayRotation = Surface.ROTATION_90,
            yawDeg = 0f,
            pitchDeg = 0f,
            rollDeg = 0f,
            timestampNs = 0L,
        )
    }
}

/**
 * Tracks 3-DOF phone rotation using Sensor.TYPE_GAME_ROTATION_VECTOR as a quaternion.
 * Properly remaps for display rotation (ROTATION_0 / 90 / 180 / 270) and converts from
 * Android's Z-up world frame into OpenGL's Y-up right-handed world frame (-Z forward).
 *
 * Strictly checks hardware gyroscope availability and never fakes tracking without one.
 */
class OrientationTracker(context: Context) : SensorEventListener {

    private val appContext = context.applicationContext
    private val sensorManager =
        appContext.getSystemService(Context.SENSOR_SERVICE) as SensorManager
    private val displayManager =
        appContext.getSystemService(Context.DISPLAY_SERVICE) as DisplayManager
    private val mainHandler = Handler(Looper.getMainLooper())

    private val gyroscope: Sensor? = sensorManager.getDefaultSensor(Sensor.TYPE_GYROSCOPE)
    private val gameRotationVector: Sensor? =
        sensorManager.getDefaultSensor(Sensor.TYPE_GAME_ROTATION_VECTOR)

    @Volatile
    private var currentSnapshot: TrackingSnapshot = initialStatusSnapshot()

    @Volatile
    private var displayRotation: Int = readDisplayRotation()

    @Volatile
    private var yawOffset: Quaternion = Quaternion.IDENTITY

    @Volatile
    private var needsRecenter: Boolean = true

    @Volatile
    private var lastRawCamToGlWorld: Quaternion = Quaternion.IDENTITY

    private var registered = false

    private val displayListener = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(displayId: Int) = Unit
        override fun onDisplayRemoved(displayId: Int) = Unit
        override fun onDisplayChanged(displayId: Int) {
            displayRotation = readDisplayRotation()
        }
    }

    val snapshot: TrackingSnapshot
        get() = currentSnapshot

    val hasRequiredSensors: Boolean
        get() = gyroscope != null && gameRotationVector != null

    fun start() {
        if (registered) return
        displayRotation = readDisplayRotation()
        if (gyroscope == null) {
            currentSnapshot = currentSnapshot.copy(
                status = SensorStatus.NoGyroscope(
                    "No hardware gyroscope detected on this device. World-locked tracking cannot run and will not be faked."
                )
            )
            return
        }
        val rotSensor = gameRotationVector
        if (rotSensor == null) {
            currentSnapshot = currentSnapshot.copy(
                status = SensorStatus.NoGyroscope(
                    "Gyroscope found, but Sensor.TYPE_GAME_ROTATION_VECTOR is unavailable on this device. World-locked tracking cannot run."
                )
            )
            return
        }
        displayManager.registerDisplayListener(displayListener, mainHandler)
        registered = sensorManager.registerListener(
            this,
            rotSensor,
            SensorManager.SENSOR_DELAY_GAME,
        )
        if (!registered) {
            displayManager.unregisterDisplayListener(displayListener)
            currentSnapshot = currentSnapshot.copy(
                status = SensorStatus.NoGyroscope(
                    "Failed to register TYPE_GAME_ROTATION_VECTOR listener."
                )
            )
        }
    }

    fun stop() {
        if (!registered) return
        sensorManager.unregisterListener(this)
        displayManager.unregisterDisplayListener(displayListener)
        registered = false
    }

    /**
     * Aligns horizontal heading (yaw around gravity +Y axis) so the current aim direction
     * points toward OpenGL world -Z while keeping the horizon locked to gravity.
     */
    fun recenter() {
        val raw = lastRawCamToGlWorld
        if (raw == Quaternion.IDENTITY && currentSnapshot.status != SensorStatus.Active) {
            needsRecenter = true
            return
        }
        applyYawOffsetFrom(raw)
        needsRecenter = false
    }

    private fun applyYawOffsetFrom(rawCamToGlWorld: Quaternion) {
        val forward = rawCamToGlWorld.rotate(Vec3(0f, 0f, -1f))
        val horizLen = hypot(forward.x.toDouble(), forward.z.toDouble())
        if (horizLen > 1e-3) {
            val yawRad = atan2(forward.x.toDouble(), -forward.z.toDouble()).toFloat()
            yawOffset = Quaternion.fromAxisAngle(0f, 1f, 0f, yawRad)
        }
    }

    override fun onSensorChanged(event: SensorEvent) {
        if (event.sensor.type != Sensor.TYPE_GAME_ROTATION_VECTOR) return

        val qDeviceToSensorWorld = Quaternion.fromGameRotationVector(event.values)
        val rot = displayRotation
        val qScreenToDevice = screenToDeviceQuaternion(rot)

        // Convert screen-frame camera pose -> device frame -> Android Z-up world -> OpenGL Y-up world.
        val rawCamToGlWorld = (Q_SENSOR_WORLD_TO_GL_WORLD * qDeviceToSensorWorld * qScreenToDevice)
            .normalized()
        lastRawCamToGlWorld = rawCamToGlWorld

        if (needsRecenter) {
            applyYawOffsetFrom(rawCamToGlWorld)
            needsRecenter = false
        }

        val camToWorld = (yawOffset * rawCamToGlWorld).normalized()
        val viewQuat = camToWorld.conjugate()

        // Compute readable heading/pitch/roll for Phase 1 diagnostics.
        val forward = camToWorld.rotate(Vec3(0f, 0f, -1f))
        val right = camToWorld.rotate(Vec3(1f, 0f, 0f))
        val yawDeg = Math.toDegrees(atan2(forward.x.toDouble(), -forward.z.toDouble())).toFloat()
        val pitchDeg = Math.toDegrees(asin(forward.y.coerceIn(-1f, 1f).toDouble())).toFloat()
        val up = camToWorld.rotate(Vec3(0f, 1f, 0f))
        val rollDeg = Math.toDegrees(atan2(right.y.toDouble(), up.y.toDouble())).toFloat()

        currentSnapshot = TrackingSnapshot(
            status = SensorStatus.Active,
            cameraToWorld = camToWorld,
            viewQuaternion = viewQuat,
            displayRotation = rot,
            yawDeg = yawDeg,
            pitchDeg = pitchDeg,
            rollDeg = rollDeg,
            timestampNs = event.timestamp,
        )
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit

    private fun initialStatusSnapshot(): TrackingSnapshot {
        return when {
            gyroscope == null -> TrackingSnapshot.INITIAL.copy(
                status = SensorStatus.NoGyroscope(
                    "No hardware gyroscope detected on this device. World-locked tracking cannot run and will not be faked."
                )
            )
            gameRotationVector == null -> TrackingSnapshot.INITIAL.copy(
                status = SensorStatus.NoGyroscope(
                    "Gyroscope found, but Sensor.TYPE_GAME_ROTATION_VECTOR is unavailable on this device."
                )
            )
            else -> TrackingSnapshot.INITIAL
        }
    }

    private fun readDisplayRotation(): Int {
        return displayManager.getDisplay(Display.DEFAULT_DISPLAY)?.rotation
            ?: Surface.ROTATION_90
    }

    companion object {
        /**
         * Maps Android world coordinates (X East, Y North, Z Up) into OpenGL world coordinates
         * (X East, Y Up, Z South / -Z North): -90 degrees around +X.
         */
        private val Q_SENSOR_WORLD_TO_GL_WORLD =
            Quaternion.fromAxisAngle(1f, 0f, 0f, (-PI * 0.5).toFloat())

        /**
         * Rotates a vector defined in current display screen axes (+X right, +Y up, +Z out)
         * into the device's natural portrait hardware frame.
         */
        fun screenToDeviceQuaternion(displayRotation: Int): Quaternion = when (displayRotation) {
            Surface.ROTATION_90 -> Quaternion.fromAxisAngle(0f, 0f, 1f, (-PI * 0.5).toFloat())
            Surface.ROTATION_180 -> Quaternion.fromAxisAngle(0f, 0f, 1f, PI.toFloat())
            Surface.ROTATION_270 -> Quaternion.fromAxisAngle(0f, 0f, 1f, (PI * 0.5).toFloat())
            else -> Quaternion.IDENTITY
        }
    }
}
