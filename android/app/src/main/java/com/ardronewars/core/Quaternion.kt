package com.ardronewars.core

import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Immutable unit-quaternion math helpers used for sensor aiming and OpenGL transforms.
 * Convention: Hamilton product, (x, y, z) vector part, w scalar part.
 */
data class Vec3(
    val x: Float,
    val y: Float,
    val z: Float,
)

data class Quaternion(
    val x: Float,
    val y: Float,
    val z: Float,
    val w: Float,
) {
    operator fun times(other: Quaternion): Quaternion = Quaternion(
        x = w * other.x + x * other.w + y * other.z - z * other.y,
        y = w * other.y - x * other.z + y * other.w + z * other.x,
        z = w * other.z + x * other.y - y * other.x + z * other.w,
        w = w * other.w - x * other.x - y * other.y - z * other.z,
    )

    fun conjugate(): Quaternion = Quaternion(-x, -y, -z, w)

    fun normalized(): Quaternion {
        val lenSq = x * x + y * y + z * z + w * w
        if (lenSq < 1e-12f) return IDENTITY
        val invLen = 1f / sqrt(lenSq)
        return Quaternion(x * invLen, y * invLen, z * invLen, w * invLen)
    }

    /** Rotates a vector v by this unit quaternion: q * (v, 0) * q^-1. */
    fun rotate(v: Vec3): Vec3 {
        val qx = x
        val qy = y
        val qz = z
        val qw = w
        // t = 2 * cross(q.xyz, v)
        val tx = 2f * (qy * v.z - qz * v.y)
        val ty = 2f * (qz * v.x - qx * v.z)
        val tz = 2f * (qx * v.y - qy * v.x)
        return Vec3(
            x = v.x + qw * tx + (qy * tz - qz * ty),
            y = v.y + qw * ty + (qz * tx - qx * tz),
            z = v.z + qw * tz + (qx * ty - qy * tx),
        )
    }

    /** Zero-allocation vector rotation into a 3-element float array. */
    fun rotateInto(vx: Float, vy: Float, vz: Float, out: FloatArray) {
        val qx = x; val qy = y; val qz = z; val qw = w
        val tx = 2f * (qy * vz - qz * vy)
        val ty = 2f * (qz * vx - qx * vz)
        val tz = 2f * (qx * vy - qy * vx)
        out[0] = vx + qw * tx + (qy * tz - qz * ty)
        out[1] = vy + qw * ty + (qz * tx - qx * tz)
        out[2] = vz + qw * tz + (qx * ty - qy * tx)
    }

    /** Zero-allocation inverse rotation (by conjugate) into a 3-element float array. */
    fun conjugateRotateInto(vx: Float, vy: Float, vz: Float, out: FloatArray) {
        val qx = -x; val qy = -y; val qz = -z; val qw = w
        val tx = 2f * (qy * vz - qz * vy)
        val ty = 2f * (qz * vx - qx * vz)
        val tz = 2f * (qx * vy - qy * vx)
        out[0] = vx + qw * tx + (qy * tz - qz * ty)
        out[1] = vy + qw * ty + (qz * tx - qx * tz)
        out[2] = vz + qw * tz + (qx * ty - qy * tx)
    }

    /**
     * Writes a column-major 4x4 OpenGL rotation matrix equivalent to this unit quaternion.
     */
    fun toRotationMatrix4(out: FloatArray) {
        val xx = x * x
        val yy = y * y
        val zz = z * z
        val xy = x * y
        val xz = x * z
        val yz = y * z
        val wx = w * x
        val wy = w * y
        val wz = w * z

        // Column 0
        out[0] = 1f - 2f * (yy + zz)
        out[1] = 2f * (xy + wz)
        out[2] = 2f * (xz - wy)
        out[3] = 0f

        // Column 1
        out[4] = 2f * (xy - wz)
        out[5] = 1f - 2f * (xx + zz)
        out[6] = 2f * (yz + wx)
        out[7] = 0f

        // Column 2
        out[8] = 2f * (xz + wy)
        out[9] = 2f * (yz - wx)
        out[10] = 1f - 2f * (xx + yy)
        out[11] = 0f

        // Column 3
        out[12] = 0f
        out[13] = 0f
        out[14] = 0f
        out[15] = 1f
    }

    companion object {
        val IDENTITY = Quaternion(0f, 0f, 0f, 1f)

        fun fromAxisAngle(ax: Float, ay: Float, az: Float, angleRad: Float): Quaternion {
            val len = sqrt(ax * ax + ay * ay + az * az)
            if (len < 1e-12f) return IDENTITY
            val half = angleRad * 0.5f
            val s = sin(half) / len
            return Quaternion(ax * s, ay * s, az * s, cos(half)).normalized()
        }

        /**
         * Builds a unit quaternion from Android's Sensor.TYPE_GAME_ROTATION_VECTOR values.
         * values[0..2] = (x, y, z) * sin(theta/2); values[3] (optional) = cos(theta/2).
         */
        fun fromGameRotationVector(values: FloatArray): Quaternion {
            val x = values[0]
            val y = values[1]
            val z = values[2]
            val w = if (values.size >= 4) {
                values[3]
            } else {
                val remainder = 1f - (x * x + y * y + z * z)
                if (remainder > 0f) sqrt(remainder) else 0f
            }
            return Quaternion(x, y, z, w).normalized()
        }
    }
}
