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

    /** Interleaved pos3 + normal3 + uv2 upload for textured PBR weapon meshes. */
    private fun uploadInterleavedUv(data: FloatArray): GpuMesh {
        val fb: FloatBuffer = ByteBuffer.allocateDirect(data.size * Float.SIZE_BYTES)
            .order(ByteOrder.nativeOrder())
            .asFloatBuffer()
            .put(data)
        fb.position(0)

        val vaos = IntArray(1)
        val vbos = IntArray(1)
        GLES30.glGenVertexArrays(1, vaos, 0)
        GLES30.glGenBuffers(1, vbos, 0)

        val stride = 8 * Float.SIZE_BYTES
        GLES30.glBindVertexArray(vaos[0])
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, vbos[0])
        GLES30.glBufferData(
            GLES30.GL_ARRAY_BUFFER,
            data.size * Float.SIZE_BYTES,
            fb,
            GLES30.GL_STATIC_DRAW,
        )
        GLES30.glEnableVertexAttribArray(0)
        GLES30.glVertexAttribPointer(0, 3, GLES30.GL_FLOAT, false, stride, 0)
        GLES30.glEnableVertexAttribArray(1)
        GLES30.glVertexAttribPointer(1, 3, GLES30.GL_FLOAT, false, stride, 3 * Float.SIZE_BYTES)
        GLES30.glEnableVertexAttribArray(2)
        GLES30.glVertexAttribPointer(2, 2, GLES30.GL_FLOAT, false, stride, 6 * Float.SIZE_BYTES)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, 0)
        GLES30.glBindVertexArray(0)
        return GpuMesh(vaos[0], vbos[0], data.size / 8)
    }

    private fun pushVertUv(
        out: ArrayList<Float>,
        px: Float, py: Float, pz: Float,
        nx: Float, ny: Float, nz: Float,
        u: Float, v: Float,
    ) {
        out.add(px); out.add(py); out.add(pz)
        out.add(nx); out.add(ny); out.add(nz)
        out.add(u); out.add(v)
    }

    /** UV-mapped box centered at origin. */
    fun createBoxUv(w: Float, h: Float, d: Float): GpuMesh {
        val hx = w * 0.5f; val hy = h * 0.5f; val hz = d * 0.5f
        val out = ArrayList<Float>(36 * 8)
        fun face(p0: FloatArray, p1: FloatArray, p2: FloatArray, p3: FloatArray, n: FloatArray) {
            pushVertUv(out, p0[0], p0[1], p0[2], n[0], n[1], n[2], 0f, 0f)
            pushVertUv(out, p1[0], p1[1], p1[2], n[0], n[1], n[2], 1f, 0f)
            pushVertUv(out, p2[0], p2[1], p2[2], n[0], n[1], n[2], 1f, 1f)
            pushVertUv(out, p0[0], p0[1], p0[2], n[0], n[1], n[2], 0f, 0f)
            pushVertUv(out, p2[0], p2[1], p2[2], n[0], n[1], n[2], 1f, 1f)
            pushVertUv(out, p3[0], p3[1], p3[2], n[0], n[1], n[2], 0f, 1f)
        }
        face(floatArrayOf(-hx, -hy, hz), floatArrayOf(hx, -hy, hz), floatArrayOf(hx, hy, hz), floatArrayOf(-hx, hy, hz), floatArrayOf(0f, 0f, 1f))
        face(floatArrayOf(hx, -hy, -hz), floatArrayOf(-hx, -hy, -hz), floatArrayOf(-hx, hy, -hz), floatArrayOf(hx, hy, -hz), floatArrayOf(0f, 0f, -1f))
        face(floatArrayOf(hx, -hy, hz), floatArrayOf(hx, -hy, -hz), floatArrayOf(hx, hy, -hz), floatArrayOf(hx, hy, hz), floatArrayOf(1f, 0f, 0f))
        face(floatArrayOf(-hx, -hy, -hz), floatArrayOf(-hx, -hy, hz), floatArrayOf(-hx, hy, hz), floatArrayOf(-hx, hy, -hz), floatArrayOf(-1f, 0f, 0f))
        face(floatArrayOf(-hx, hy, hz), floatArrayOf(hx, hy, hz), floatArrayOf(hx, hy, -hz), floatArrayOf(-hx, hy, -hz), floatArrayOf(0f, 1f, 0f))
        face(floatArrayOf(-hx, -hy, -hz), floatArrayOf(hx, -hy, -hz), floatArrayOf(hx, -hy, hz), floatArrayOf(-hx, -hy, hz), floatArrayOf(0f, -1f, 0f))
        return uploadInterleavedUv(out.toFloatArray())
    }

    /** UV-mapped sphere with CCW outward winding. */
    fun createSphereUv(radius: Float, slices: Int, stacks: Int): GpuMesh {
        val out = ArrayList<Float>(slices * stacks * 48)
        fun pt(u: Float, v: Float): FloatArray {
            val theta = u * (2.0 * PI)
            val phi = v * PI
            val sp = sin(phi).toFloat(); val cp = cos(phi).toFloat()
            val ct = cos(theta).toFloat(); val st = sin(theta).toFloat()
            return floatArrayOf(sp * ct * radius, cp * radius, sp * st * radius, sp * ct, cp, sp * st, u, v)
        }
        for (j in 0 until stacks) {
            val v0 = j.toFloat() / stacks; val v1 = (j + 1).toFloat() / stacks
            for (i in 0 until slices) {
                val u0 = i.toFloat() / slices; val u1 = (i + 1).toFloat() / slices
                val a = pt(u0, v0); val b = pt(u0, v1); val c = pt(u1, v1); val d = pt(u1, v0)
                pushVertUv(out, a[0], a[1], a[2], a[3], a[4], a[5], a[6], a[7])
                pushVertUv(out, c[0], c[1], c[2], c[3], c[4], c[5], c[6], c[7])
                pushVertUv(out, b[0], b[1], b[2], b[3], b[4], b[5], b[6], b[7])
                pushVertUv(out, a[0], a[1], a[2], a[3], a[4], a[5], a[6], a[7])
                pushVertUv(out, d[0], d[1], d[2], d[3], d[4], d[5], d[6], d[7])
                pushVertUv(out, c[0], c[1], c[2], c[3], c[4], c[5], c[6], c[7])
            }
        }
        return uploadInterleavedUv(out.toFloatArray())
    }

    /** UV-mapped torus in XY plane around Z axis. */
    fun createTorusUv(majorR: Float, tubeR: Float, radialSegs: Int, tubularSegs: Int): GpuMesh {
        val out = ArrayList<Float>(radialSegs * tubularSegs * 48)
        fun eval(u: Float, v: Float): FloatArray {
            val ua = u * (2.0 * PI).toFloat(); val va = v * (2.0 * PI).toFloat()
            val cu = cos(ua); val su = sin(ua); val cv = cos(va); val sv = sin(va)
            return floatArrayOf((majorR + tubeR * cv) * cu, (majorR + tubeR * cv) * su, tubeR * sv, cv * cu, cv * su, sv, u * 3f, v)
        }
        for (i in 0 until tubularSegs) {
            val u0 = i.toFloat() / tubularSegs; val u1 = (i + 1).toFloat() / tubularSegs
            for (j in 0 until radialSegs) {
                val v0 = j.toFloat() / radialSegs; val v1 = (j + 1).toFloat() / radialSegs
                val a = eval(u0, v0); val b = eval(u1, v0); val c = eval(u1, v1); val d = eval(u0, v1)
                pushVertUv(out, a[0], a[1], a[2], a[3], a[4], a[5], a[6], a[7])
                pushVertUv(out, b[0], b[1], b[2], b[3], b[4], b[5], b[6], b[7])
                pushVertUv(out, c[0], c[1], c[2], c[3], c[4], c[5], c[6], c[7])
                pushVertUv(out, a[0], a[1], a[2], a[3], a[4], a[5], a[6], a[7])
                pushVertUv(out, c[0], c[1], c[2], c[3], c[4], c[5], c[6], c[7])
                pushVertUv(out, d[0], d[1], d[2], d[3], d[4], d[5], d[6], d[7])
            }
        }
        return uploadInterleavedUv(out.toFloatArray())
    }

    /** UV-mapped closed cylinder aligned along Y axis from -length/2 to +length/2. */
    fun createCylinderUv(radius: Float, length: Float, segments: Int): GpuMesh {
        val out = ArrayList<Float>(segments * 96)
        val hh = length * 0.5f
        for (i in 0 until segments) {
            val u0 = i.toFloat() / segments; val u1 = (i + 1).toFloat() / segments
            val a0 = u0 * (2.0 * PI).toFloat(); val a1 = u1 * (2.0 * PI).toFloat()
            val c0 = cos(a0); val s0 = sin(a0); val c1 = cos(a1); val s1 = sin(a1)
            val x0 = radius * c0; val z0 = radius * s0
            val x1 = radius * c1; val z1 = radius * s1
            // Side wall (CCW outward)
            pushVertUv(out, x0, -hh, z0, c0, 0f, s0, u0, 0f)
            pushVertUv(out, x0, hh, z0, c0, 0f, s0, u0, 1f)
            pushVertUv(out, x1, hh, z1, c1, 0f, s1, u1, 1f)
            pushVertUv(out, x0, -hh, z0, c0, 0f, s0, u0, 0f)
            pushVertUv(out, x1, hh, z1, c1, 0f, s1, u1, 1f)
            pushVertUv(out, x1, -hh, z1, c1, 0f, s1, u1, 0f)
            // Top cap (+Y)
            pushVertUv(out, 0f, hh, 0f, 0f, 1f, 0f, 0.5f, 0.5f)
            pushVertUv(out, x1, hh, z1, 0f, 1f, 0f, 0.5f + c1 * 0.5f, 0.5f + s1 * 0.5f)
            pushVertUv(out, x0, hh, z0, 0f, 1f, 0f, 0.5f + c0 * 0.5f, 0.5f + s0 * 0.5f)
            // Bottom cap (-Y)
            pushVertUv(out, 0f, -hh, 0f, 0f, -1f, 0f, 0.5f, 0.5f)
            pushVertUv(out, x0, -hh, z0, 0f, -1f, 0f, 0.5f + c0 * 0.5f, 0.5f + s0 * 0.5f)
            pushVertUv(out, x1, -hh, z1, 0f, -1f, 0f, 0.5f + c1 * 0.5f, 0.5f + s1 * 0.5f)
        }
        return uploadInterleavedUv(out.toFloatArray())
    }

    /** Flat XY disc of given radius centered at origin (for optical red-dot glass lens). */
    fun createDiscUv(radius: Float, segments: Int): GpuMesh {
        val out = ArrayList<Float>(segments * 24)
        for (i in 0 until segments) {
            val a0 = (i.toFloat() / segments) * (2.0 * PI).toFloat()
            val a1 = ((i + 1).toFloat() / segments) * (2.0 * PI).toFloat()
            val c0 = cos(a0); val s0 = sin(a0); val c1 = cos(a1); val s1 = sin(a1)
            pushVertUv(out, 0f, 0f, 0f, 0f, 0f, 1f, 0.5f, 0.5f)
            pushVertUv(out, radius * c0, radius * s0, 0f, 0f, 0f, 1f, 0.5f + c0 * 0.5f, 0.5f + s0 * 0.5f)
            pushVertUv(out, radius * c1, radius * s1, 0f, 0f, 0f, 1f, 0.5f + c1 * 0.5f, 0.5f + s1 * 0.5f)
        }
        return uploadInterleavedUv(out.toFloatArray())
    }

    /** UV-mapped XY quad of width 1, height 1 (for muzzle flash starburst billboard). */
    fun createUnitQuadUv(): GpuMesh {
        val data = floatArrayOf(
            -0.5f, -0.5f, 0f, 0f, 0f, 1f, 0f, 0f,
            0.5f, -0.5f, 0f, 0f, 0f, 1f, 1f, 0f,
            0.5f, 0.5f, 0f, 0f, 0f, 1f, 1f, 1f,
            -0.5f, -0.5f, 0f, 0f, 0f, 1f, 0f, 0f,
            0.5f, 0.5f, 0f, 0f, 0f, 1f, 1f, 1f,
            -0.5f, 0.5f, 0f, 0f, 0f, 1f, 0f, 1f,
        )
        return uploadInterleavedUv(data)
    }

    /**
     * Extrudes a CCW 2D side-view polygon (forward, up) laterally to total `width`
     * aligned down OpenGL -Z forward (matches Desert Eagle profile conventions).
     */
    fun createExtrudedProfileUv(pts: Array<FloatArray>, width: Float, uvScale: Float = 5f): GpuMesh {
        // Guarantee CCW winding in (forward, up) so face & side normals always point outward.
        var signedArea = 0f
        for (i in pts.indices) {
            val a = pts[i]
            val b = pts[(i + 1) % pts.size]
            signedArea += (a[0] * b[1] - b[0] * a[1])
        }
        val poly = if (signedArea < 0f) pts.reversedArray() else pts

        val n = poly.size
        val hw = width * 0.5f
        val out = ArrayList<Float>(n * 96)

        // Compute fan centroid (all Desert Eagle profiles are star-convex).
        var cx = 0f; var cy = 0f
        for (p in poly) { cx += p[0]; cy += p[1] }
        cx /= n; cy /= n

        for (i in 0 until n) {
            val p0 = poly[i]
            val p1 = poly[(i + 1) % n]
            val z0 = -p0[0]; val y0 = p0[1]
            val z1 = -p1[0]; val y1 = p1[1]
            val zc = -cx; val yc = cy
            // Right (+X): CCW viewed from +X
            pushVertUv(out, hw, yc, zc, 1f, 0f, 0f, cx * uvScale, cy * uvScale)
            pushVertUv(out, hw, y0, z0, 1f, 0f, 0f, p0[0] * uvScale, p0[1] * uvScale)
            pushVertUv(out, hw, y1, z1, 1f, 0f, 0f, p1[0] * uvScale, p1[1] * uvScale)
            // Left (-X): CCW viewed from -X
            pushVertUv(out, -hw, yc, zc, -1f, 0f, 0f, cx * uvScale, cy * uvScale)
            pushVertUv(out, -hw, y1, z1, -1f, 0f, 0f, p1[0] * uvScale, p1[1] * uvScale)
            pushVertUv(out, -hw, y0, z0, -1f, 0f, 0f, p0[0] * uvScale, p0[1] * uvScale)

            // Side wall connecting p0 -> p1 (CCW outward)
            val df = p1[0] - p0[0]
            val dy = p1[1] - p0[1]
            val segLen = sqrt(df * df + dy * dy).coerceAtLeast(1e-5f)
            val outNy = -df / segLen
            val outNz = -dy / segLen
            val uSeg = segLen * uvScale
            val uW = width * uvScale
            pushVertUv(out, -hw, y0, z0, 0f, outNy, outNz, 0f, 0f)
            pushVertUv(out, -hw, y1, z1, 0f, outNy, outNz, uSeg, 0f)
            pushVertUv(out, hw, y1, z1, 0f, outNy, outNz, uSeg, uW)
            pushVertUv(out, -hw, y0, z0, 0f, outNy, outNz, 0f, 0f)
            pushVertUv(out, hw, y1, z1, 0f, outNy, outNz, uSeg, uW)
            pushVertUv(out, hw, y0, z0, 0f, outNy, outNz, 0f, uW)
        }
        return uploadInterleavedUv(out.toFloatArray())
    }
}
