package com.ardronewars.gl

import android.opengl.GLES30
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Uploaded immutable triangle mesh (interleaved pos3 + normal3) with its own VAO/VBO.
 */
class GpuMesh(
    val vaoId: Int,
    private val vboId: Int,
    val vertexCount: Int,
) {
    fun draw() {
        GLES30.glBindVertexArray(vaoId)
        GLES30.glDrawArrays(GLES30.GL_TRIANGLES, 0, vertexCount)
    }

    fun release() {
        GLES30.glDeleteVertexArrays(1, intArrayOf(vaoId), 0)
        GLES30.glDeleteBuffers(1, intArrayOf(vboId), 0)
    }
}

/**
 * Pure Kotlin procedural geometry generators for drones, rings, rotors, rails, and health bars.
 * All triangle winding is counter-clockwise (CCW) outward.
 */
object MeshLibrary {

    private fun uploadInterleaved(data: FloatArray): GpuMesh {
        val fb: FloatBuffer = ByteBuffer.allocateDirect(data.size * Float.SIZE_BYTES)
            .order(ByteOrder.nativeOrder())
            .asFloatBuffer()
            .put(data)
        fb.position(0)

        val vaos = IntArray(1)
        val vbos = IntArray(1)
        GLES30.glGenVertexArrays(1, vaos, 0)
        GLES30.glGenBuffers(1, vbos, 0)

        val stride = 6 * Float.SIZE_BYTES
        GLES30.glBindVertexArray(vaos[0])
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, vbos[0])
        GLES30.glBufferData(
            GLES30.GL_ARRAY_BUFFER,
            data.size * Float.SIZE_BYTES,
            fb,
            GLES30.GL_STATIC_DRAW,
        )

        // location 0: position (vec3)
        GLES30.glEnableVertexAttribArray(0)
        GLES30.glVertexAttribPointer(0, 3, GLES30.GL_FLOAT, false, stride, 0)

        // location 1: normal (vec3)
        GLES30.glEnableVertexAttribArray(1)
        GLES30.glVertexAttribPointer(1, 3, GLES30.GL_FLOAT, false, stride, 3 * Float.SIZE_BYTES)

        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, 0)
        GLES30.glBindVertexArray(0)

        return GpuMesh(vaos[0], vbos[0], data.size / 6)
    }

    private fun pushVert(
        out: ArrayList<Float>,
        px: Float, py: Float, pz: Float,
        nx: Float, ny: Float, nz: Float,
    ) {
        out.add(px); out.add(py); out.add(pz)
        out.add(nx); out.add(ny); out.add(nz)
    }

    /** Deterministic pseudo-noise matching armored drone hull sculpting. */
    private fun hash(x: Float, y: Float, z: Float): Float {
        val s = sin(x * 127.1f + y * 311.7f + z * 74.7f) * 43758.5453f
        return s - floor(s)
    }

    private fun valueNoise(x: Float, y: Float, z: Float): Float {
        val i = floor(x)
        val j = floor(y)
        val k = floor(z)
        fun ease(t: Float) = t * t * (3f - 2f * t)
        val u = ease(x - i)
        val v = ease(y - j)
        val w = ease(z - k)
        fun lerp(a: Float, b: Float, t: Float) = a + (b - a) * t
        fun h(dx: Int, dy: Int, dz: Int) = hash(i + dx, j + dy, k + dz)
        val x00 = lerp(h(0, 0, 0), h(1, 0, 0), u)
        val x10 = lerp(h(0, 1, 0), h(1, 1, 0), u)
        val x01 = lerp(h(0, 0, 1), h(1, 0, 1), u)
        val x11 = lerp(h(0, 1, 1), h(1, 1, 1), u)
        return lerp(lerp(x00, x10, v), lerp(x01, x11, v), w)
    }

    private fun fbm(x: Float, y: Float, z: Float): Float =
        valueNoise(x, y, z) * 0.55f +
            valueNoise(x * 2.3f, y * 2.3f, z * 2.3f) * 0.30f +
            valueNoise(x * 5.1f, y * 5.1f, z * 5.1f) * 0.15f

    /** UV sphere with optional radial noise displacement (for armored drone hull). */
    fun createSphere(
        radius: Float,
        slices: Int,
        stacks: Int,
        noiseScale: Float = 0f,
    ): GpuMesh {
        val out = ArrayList<Float>(slices * stacks * 36)
        fun evalPoint(u: Float, v: Float): FloatArray {
            val theta = u * (2.0 * PI)
            val phi = v * PI
            val sp = sin(phi).toFloat()
            val cp = cos(phi).toFloat()
            val ct = cos(theta).toFloat()
            val st = sin(theta).toFloat()
            var r = radius
            if (noiseScale > 0f) {
                val n = fbm(sp * ct * radius * 14f, cp * radius * 14f, sp * st * radius * 14f)
                r *= 1f + (n - 0.5f) * noiseScale
            }
            return floatArrayOf(sp * ct * r, cp * r, sp * st * r, sp * ct, cp, sp * st)
        }

        for (j in 0 until stacks) {
            val v0 = j.toFloat() / stacks
            val v1 = (j + 1).toFloat() / stacks
            for (i in 0 until slices) {
                val u0 = i.toFloat() / slices
                val u1 = (i + 1).toFloat() / slices
                val a = evalPoint(u0, v0)
                val b = evalPoint(u0, v1)
                val c = evalPoint(u1, v1)
                val d = evalPoint(u1, v0)
                // CCW outward
                pushVert(out, a[0], a[1], a[2], a[3], a[4], a[5])
                pushVert(out, c[0], c[1], c[2], c[3], c[4], c[5])
                pushVert(out, b[0], b[1], b[2], b[3], b[4], b[5])

                pushVert(out, a[0], a[1], a[2], a[3], a[4], a[5])
                pushVert(out, d[0], d[1], d[2], d[3], d[4], d[5])
                pushVert(out, c[0], c[1], c[2], c[3], c[4], c[5])
            }
        }
        return uploadInterleaved(out.toFloatArray())
    }

    /** Torus oriented in the XY plane around the Z axis (matching Three.js TorusGeometry). */
    fun createTorus(majorR: Float, tubeR: Float, radialSegs: Int, tubularSegs: Int): GpuMesh {
        val out = ArrayList<Float>(radialSegs * tubularSegs * 36)
        fun eval(u: Float, v: Float): FloatArray {
            val cu = cos(u); val su = sin(u)
            val cv = cos(v); val sv = sin(v)
            val x = (majorR + tubeR * cv) * cu
            val y = (majorR + tubeR * cv) * su
            val z = tubeR * sv
            val nx = cv * cu
            val ny = cv * su
            val nz = sv
            return floatArrayOf(x, y, z, nx, ny, nz)
        }
        for (i in 0 until tubularSegs) {
            val u0 = (i.toFloat() / tubularSegs) * (2.0 * PI).toFloat()
            val u1 = ((i + 1).toFloat() / tubularSegs) * (2.0 * PI).toFloat()
            for (j in 0 until radialSegs) {
                val v0 = (j.toFloat() / radialSegs) * (2.0 * PI).toFloat()
                val v1 = ((j + 1).toFloat() / radialSegs) * (2.0 * PI).toFloat()
                val a = eval(u0, v0)
                val b = eval(u1, v0)
                val c = eval(u1, v1)
                val d = eval(u0, v1)
                pushVert(out, a[0], a[1], a[2], a[3], a[4], a[5])
                pushVert(out, b[0], b[1], b[2], b[3], b[4], b[5])
                pushVert(out, c[0], c[1], c[2], c[3], c[4], c[5])

                pushVert(out, a[0], a[1], a[2], a[3], a[4], a[5])
                pushVert(out, c[0], c[1], c[2], c[3], c[4], c[5])
                pushVert(out, d[0], d[1], d[2], d[3], d[4], d[5])
            }
        }
        return uploadInterleaved(out.toFloatArray())
    }

    /** Unit box centered at origin with crisp flat normals. */
    fun createBox(w: Float, h: Float, d: Float): GpuMesh {
        val hx = w * 0.5f; val hy = h * 0.5f; val hz = d * 0.5f
        val out = ArrayList<Float>(36 * 6)
        fun face(
            p0: FloatArray, p1: FloatArray, p2: FloatArray, p3: FloatArray,
            nx: Float, ny: Float, nz: Float,
        ) {
            pushVert(out, p0[0], p0[1], p0[2], nx, ny, nz)
            pushVert(out, p1[0], p1[1], p1[2], nx, ny, nz)
            pushVert(out, p2[0], p2[1], p2[2], nx, ny, nz)
            pushVert(out, p0[0], p0[1], p0[2], nx, ny, nz)
            pushVert(out, p2[0], p2[1], p2[2], nx, ny, nz)
            pushVert(out, p3[0], p3[1], p3[2], nx, ny, nz)
        }
        face(floatArrayOf(-hx, -hy, hz), floatArrayOf(hx, -hy, hz), floatArrayOf(hx, hy, hz), floatArrayOf(-hx, hy, hz), 0f, 0f, 1f)
        face(floatArrayOf(hx, -hy, -hz), floatArrayOf(-hx, -hy, -hz), floatArrayOf(-hx, hy, -hz), floatArrayOf(hx, hy, -hz), 0f, 0f, -1f)
        face(floatArrayOf(hx, -hy, hz), floatArrayOf(hx, -hy, -hz), floatArrayOf(hx, hy, -hz), floatArrayOf(hx, hy, hz), 1f, 0f, 0f)
        face(floatArrayOf(-hx, -hy, -hz), floatArrayOf(-hx, -hy, hz), floatArrayOf(-hx, hy, hz), floatArrayOf(-hx, hy, -hz), -1f, 0f, 0f)
        face(floatArrayOf(-hx, hy, hz), floatArrayOf(hx, hy, hz), floatArrayOf(hx, hy, -hz), floatArrayOf(-hx, hy, -hz), 0f, 1f, 0f)
        face(floatArrayOf(-hx, -hy, -hz), floatArrayOf(hx, -hy, -hz), floatArrayOf(hx, -hy, hz), floatArrayOf(-hx, -hy, hz), 0f, -1f, 0f)
        return uploadInterleaved(out.toFloatArray())
    }

    /** Vertical cone centered at origin (base at -h/2, apex at +h/2) for Boss spire. */
    fun createCone(radius: Float, height: Float, segments: Int): GpuMesh {
        val out = ArrayList<Float>(segments * 36)
        val halfH = height * 0.5f
        val slopeY = radius / sqrt(radius * radius + height * height)
        val slopeR = height / sqrt(radius * radius + height * height)

        for (i in 0 until segments) {
            val a0 = (i.toFloat() / segments) * (2.0 * PI).toFloat()
            val a1 = ((i + 1).toFloat() / segments) * (2.0 * PI).toFloat()
            val c0 = cos(a0); val s0 = sin(a0)
            val c1 = cos(a1); val s1 = sin(a1)
            val am = (a0 + a1) * 0.5f
            // Side triangle
            pushVert(out, radius * c0, -halfH, radius * s0, c0 * slopeR, slopeY, s0 * slopeR)
            pushVert(out, 0f, halfH, 0f, cos(am) * slopeR, slopeY, sin(am) * slopeR)
            pushVert(out, radius * c1, -halfH, radius * s1, c1 * slopeR, slopeY, s1 * slopeR)
            // Bottom cap
            pushVert(out, 0f, -halfH, 0f, 0f, -1f, 0f)
            pushVert(out, radius * c0, -halfH, radius * s0, 0f, -1f, 0f)
            pushVert(out, radius * c1, -halfH, radius * s1, 0f, -1f, 0f)
        }
        return uploadInterleaved(out.toFloatArray())
    }

    /** Flat XY quad of width 1, height 1 centered at origin (for billboard health bars). */
    fun createUnitQuad(): GpuMesh {
        val data = floatArrayOf(
            -0.5f, -0.5f, 0f, 0f, 0f, 1f,
            0.5f, -0.5f, 0f, 0f, 0f, 1f,
            0.5f, 0.5f, 0f, 0f, 0f, 1f,
            -0.5f, -0.5f, 0f, 0f, 0f, 1f,
            0.5f, 0.5f, 0f, 0f, 0f, 1f,
            -0.5f, 0.5f, 0f, 0f, 0f, 1f,
        )
        return uploadInterleaved(data)
    }
}
