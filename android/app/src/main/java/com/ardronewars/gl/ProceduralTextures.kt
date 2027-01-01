package com.ardronewars.gl

import android.opengl.GLES30
import java.nio.ByteBuffer
import kotlin.math.floor
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Generates procedural PBR textures (noise/grime, brushed steel roughness, normal map,
 * knurled rubber grip normal map, skin/cloth noise, desert sky IBL strip, radial glow sprite)
 * purely in Kotlin OpenGL ES 3.0 with zero external image assets.
 */
class ProceduralTextures {

    var grimeTexId: Int = 0; private set
    var brushedRoughTexId: Int = 0; private set
    var metalNormalTexId: Int = 0; private set
    var knurlNormalTexId: Int = 0; private set
    var organicNoiseTexId: Int = 0; private set
    var skyEnvTexId: Int = 0; private set
    var muzzleGlowTexId: Int = 0; private set

    fun initGl() {
        val n = 128

        grimeTexId = uploadRgba(n, n, repeat = true) { x, y ->
            val v = (140f + fbm(x / 12f, y / 12f, 0f) * 115f).toInt().coerceIn(0, 255)
            intArrayOf(v, v, v, 255)
        }

        brushedRoughTexId = uploadRgba(n, n, repeat = true) { x, y ->
            val v = (105f + fbm(x / 40f, y / 1.5f, 7f) * 145f).toInt().coerceIn(0, 255)
            intArrayOf(v, v, v, 255)
        }

        metalNormalTexId = uploadRgba(n, n, repeat = true) { x, y ->
            val hC = fbm(x / 12f, y / 12f, 0f)
            val hR = fbm((x + 1f) / 12f, y / 12f, 0f)
            val hD = fbm(x / 12f, (y + 1f) / 12f, 0f)
            val nx = (128f + (hC - hR) * 700f).toInt().coerceIn(0, 255)
            val ny = (128f + (hD - hC) * 700f).toInt().coerceIn(0, 255)
            intArrayOf(nx, ny, 255, 255)
        }

        knurlNormalTexId = uploadRgba(n, n, repeat = true) { x, y ->
            val nx = if ((x + y) % 8 < 4) 80 else 176
            val ny = if ((x - y + 256) % 8 < 4) 80 else 176
            intArrayOf(nx, ny, 230, 255)
        }

        organicNoiseTexId = uploadRgba(n, n, repeat = true) { x, y ->
            val v = (160f + hash(x.toFloat(), y.toFloat(), 3f) * 95f).toInt().coerceIn(0, 255)
            intArrayOf(v, v, v, 255)
        }

        // Procedural desert sky gradient strip for metallic PBR reflections.
        skyEnvTexId = uploadRgba(64, 64, repeat = false) { _, y ->
            val t = y / 63f
            val r: Int; val g: Int; val b: Int
            if (t < 0.5f) {
                val k = t * 2f
                r = lerp(93f, 255f, k)
                g = lerp(128f, 227f, k)
                b = lerp(184f, 176f, k)
            } else {
                val k = (t - 0.5f) * 2f
                r = lerp(255f, 90f, k)
                g = lerp(227f, 59f, k)
                b = lerp(176f, 32f, k)
            }
            intArrayOf(r, g, b, 255)
        }

        // Radial muzzle flash starburst texture.
        muzzleGlowTexId = uploadRgba(64, 64, repeat = false) { x, y ->
            val dx = (x - 31.5f) / 31.5f
            val dy = (y - 31.5f) / 31.5f
            val d = sqrt(dx * dx + dy * dy).coerceIn(0f, 1f)
            val a = ((1f - d) * (1f - d)).coerceIn(0f, 1f)
            val r = 255
            val g = if (d < 0.3f) 255 else lerp(255f, 130f, (d - 0.3f) / 0.7f)
            val b = if (d < 0.22f) lerp(255f, 150f, d / 0.22f) else lerp(150f, 0f, (d - 0.22f) / 0.78f)
            intArrayOf(r, g, b, (a * 255f).toInt())
        }
    }

    private fun uploadRgba(
        w: Int,
        h: Int,
        repeat: Boolean,
        pixel: (Int, Int) -> IntArray,
    ): Int {
        val buf = ByteBuffer.allocateDirect(w * h * 4)
        for (y in 0 until h) {
            for (x in 0 until w) {
                val rgba = pixel(x, y)
                buf.put(rgba[0].toByte())
                buf.put(rgba[1].toByte())
                buf.put(rgba[2].toByte())
                buf.put(rgba[3].toByte())
            }
        }
        buf.position(0)

        val ids = IntArray(1)
        GLES30.glGenTextures(1, ids, 0)
        val texId = ids[0]
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, texId)
        GLES30.glTexImage2D(
            GLES30.GL_TEXTURE_2D, 0, GLES30.GL_RGBA, w, h, 0,
            GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, buf,
        )
        val wrap = if (repeat) GLES30.GL_MIRRORED_REPEAT else GLES30.GL_CLAMP_TO_EDGE
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, wrap)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_T, wrap)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR_MIPMAP_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
        GLES30.glGenerateMipmap(GLES30.GL_TEXTURE_2D)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, 0)
        return texId
    }

    private fun hash(x: Float, y: Float, z: Float): Float {
        val s = sin(x * 127.1f + y * 311.7f + z * 74.7f) * 43758.5453f
        return s - floor(s)
    }

    private fun valueNoise(x: Float, y: Float, z: Float): Float {
        val i = floor(x); val j = floor(y); val k = floor(z)
        fun e(t: Float) = t * t * (3f - 2f * t)
        val u = e(x - i); val v = e(y - j); val w = e(z - k)
        fun l(a: Float, b: Float, t: Float) = a + (b - a) * t
        fun h(dx: Int, dy: Int, dz: Int) = hash(i + dx, j + dy, k + dz)
        val x00 = l(h(0, 0, 0), h(1, 0, 0), u)
        val x10 = l(h(0, 1, 0), h(1, 1, 0), u)
        val x01 = l(h(0, 0, 1), h(1, 0, 1), u)
        val x11 = l(h(0, 1, 1), h(1, 1, 1), u)
        return l(l(x00, x10, v), l(x01, x11, v), w)
    }

    private fun fbm(x: Float, y: Float, z: Float): Float =
        valueNoise(x, y, z) * 0.55f +
            valueNoise(x * 2.3f, y * 2.3f, z * 2.3f) * 0.30f +
            valueNoise(x * 5.1f, y * 5.1f, z * 5.1f) * 0.15f

    private fun lerp(a: Float, b: Float, t: Float): Int =
        (a + (b - a) * t).toInt().coerceIn(0, 255)
}
