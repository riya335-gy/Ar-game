package com.ardronewars.gl

import android.opengl.GLES30
import com.ardronewars.game.GameParticleSink
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import kotlin.math.max
import kotlin.math.tan
import kotlin.random.Random

/**
 * Pooled GPU point-sprite particle system (1200 slots, ring buffer, zero per-frame allocations).
 * Handles warp-in bursts, smoke below half HP, eye telegraph charge sparks, tracers,
 * enemy projectile trails, hit sparks, and multi-layer explosions.
 */
class ParticleSystem : GameParticleSink {

    private val rng = Random(System.nanoTime())

    private val px = FloatArray(MAX_PARTICLES)
    private val py = FloatArray(MAX_PARTICLES)
    private val pz = FloatArray(MAX_PARTICLES)
    private val vx = FloatArray(MAX_PARTICLES)
    private val vy = FloatArray(MAX_PARTICLES)
    private val vz = FloatArray(MAX_PARTICLES)
    private val cr = FloatArray(MAX_PARTICLES)
    private val cg = FloatArray(MAX_PARTICLES)
    private val cb = FloatArray(MAX_PARTICLES)
    private val baseSize = FloatArray(MAX_PARTICLES)
    private val life = FloatArray(MAX_PARTICLES)
    private val maxLife = FloatArray(MAX_PARTICLES)
    private val gravity = FloatArray(MAX_PARTICLES)

    private var cursor = 0
    private var aliveHint = 0
    private var lastVpHeight = -1
    private var lastFovDeg = -1f
    private var cachedPointScale = 1f

    // Interleaved GPU vertex buffer: pos3 + tint3 + size1 = 7 floats per particle.
    private val vertexData = FloatArray(MAX_PARTICLES * FLOATS_PER_PARTICLE)
    private val vertexBuffer: FloatBuffer =
        ByteBuffer.allocateDirect(vertexData.size * Float.SIZE_BYTES)
            .order(ByteOrder.nativeOrder())
            .asFloatBuffer()

    private var programId = 0
    private var vaoId = 0
    private var vboId = 0
    private var uVpLoc = -1
    private var uScaleLoc = -1

    fun initGl() {
        programId = ShaderUtils.buildProgram(PARTICLE_VERT, PARTICLE_FRAG)
        uVpLoc = GLES30.glGetUniformLocation(programId, "uVp")
        uScaleLoc = GLES30.glGetUniformLocation(programId, "uPointScale")

        val vaos = IntArray(1)
        val vbos = IntArray(1)
        GLES30.glGenVertexArrays(1, vaos, 0)
        GLES30.glGenBuffers(1, vbos, 0)
        vaoId = vaos[0]
        vboId = vbos[0]

        val stride = FLOATS_PER_PARTICLE * Float.SIZE_BYTES
        GLES30.glBindVertexArray(vaoId)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, vboId)
        GLES30.glBufferData(
            GLES30.GL_ARRAY_BUFFER,
            vertexData.size * Float.SIZE_BYTES,
            null,
            GLES30.GL_STREAM_DRAW,
        )
        GLES30.glEnableVertexAttribArray(0)
        GLES30.glVertexAttribPointer(0, 3, GLES30.GL_FLOAT, false, stride, 0)
        GLES30.glEnableVertexAttribArray(1)
        GLES30.glVertexAttribPointer(1, 3, GLES30.GL_FLOAT, false, stride, 3 * Float.SIZE_BYTES)
        GLES30.glEnableVertexAttribArray(2)
        GLES30.glVertexAttribPointer(2, 1, GLES30.GL_FLOAT, false, stride, 6 * Float.SIZE_BYTES)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, 0)
        GLES30.glBindVertexArray(0)
    }

    override fun emit(
        px: Float, py: Float, pz: Float,
        vx: Float, vy: Float, vz: Float,
        r: Float, g: Float, b: Float,
        size: Float, life: Float, gravity: Float,
    ) {
        val i = cursor
        cursor = (cursor + 1) % MAX_PARTICLES
        this.px[i] = px; this.py[i] = py; this.pz[i] = pz
        this.vx[i] = vx; this.vy[i] = vy; this.vz[i] = vz
        this.cr[i] = r; this.cg[i] = g; this.cb[i] = b
        this.baseSize[i] = size
        this.life[i] = life
        this.maxLife[i] = max(0.01f, life)
        this.gravity[i] = gravity
        if (aliveHint < MAX_PARTICLES) aliveHint++
    }

    override fun burst(
        x: Float, y: Float, z: Float,
        r: Float, g: Float, b: Float,
        count: Int, size: Float, life: Float,
        spread: Float, gravity: Float,
    ) {
        for (n in 0 until count) {
            val l = life * (0.4f + rng.nextFloat() * 0.6f)
            val vx = (rng.nextFloat() * 2f - 1f) * spread
            val vy = (rng.nextFloat() * 2f - 1f) * spread
            val vz = (rng.nextFloat() * 2f - 1f) * spread
            emit(x, y, z, vx, vy, vz, r, g, b, size, l, gravity)
        }
    }

    override fun clear() {
        for (i in 0 until MAX_PARTICLES) {
            life[i] = 0f
        }
        aliveHint = 0
    }

    fun updateAndDraw(dt: Float, vpMatrix: FloatArray, viewportHeight: Int, vFovDeg: Float) {
        if (aliveHint <= 0) return
        var activeCount = 0
        val drag = max(0f, 1f - 1.2f * dt)

        for (i in 0 until MAX_PARTICLES) {
            val rem = life[i]
            if (rem <= 0f) continue
            val nextRem = rem - dt
            life[i] = nextRem
            if (nextRem <= 0f) continue

            val nvx = vx[i] * drag
            val nvy = (vy[i] - gravity[i] * dt) * drag
            val nvz = vz[i] * drag
            vx[i] = nvx; vy[i] = nvy; vz[i] = nvz

            val nx = px[i] + nvx * dt
            val ny = py[i] + nvy * dt
            val nz = pz[i] + nvz * dt
            px[i] = nx; py[i] = ny; pz[i] = nz

            val f = (nextRem / maxLife[i]).coerceIn(0f, 1f)
            val off = activeCount * FLOATS_PER_PARTICLE
            vertexData[off] = nx
            vertexData[off + 1] = ny
            vertexData[off + 2] = nz
            vertexData[off + 3] = cr[i] * f
            vertexData[off + 4] = cg[i] * f
            vertexData[off + 5] = cb[i] * f
            vertexData[off + 6] = baseSize[i] * (0.3f + 0.7f * f)
            activeCount++
        }

        aliveHint = activeCount
        if (activeCount == 0) return

        vertexBuffer.position(0)
        vertexBuffer.put(vertexData, 0, activeCount * FLOATS_PER_PARTICLE)
        vertexBuffer.position(0)

        GLES30.glEnable(GLES30.GL_BLEND)
        GLES30.glBlendFunc(GLES30.GL_SRC_ALPHA, GLES30.GL_ONE)
        GLES30.glDepthMask(false)

        if (viewportHeight != lastVpHeight || vFovDeg != lastFovDeg) {
            lastVpHeight = viewportHeight
            lastFovDeg = vFovDeg
            cachedPointScale = viewportHeight * 0.5f / tan(Math.toRadians(vFovDeg * 0.5)).toFloat().coerceAtLeast(0.05f)
        }
        val pointScale = cachedPointScale

        GLES30.glUseProgram(programId)
        GLES30.glUniformMatrix4fv(uVpLoc, 1, false, vpMatrix, 0)
        GLES30.glUniform1f(uScaleLoc, pointScale)

        GLES30.glBindVertexArray(vaoId)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, vboId)
        GLES30.glBufferSubData(
            GLES30.GL_ARRAY_BUFFER,
            0,
            activeCount * FLOATS_PER_PARTICLE * Float.SIZE_BYTES,
            vertexBuffer,
        )
        GLES30.glDrawArrays(GLES30.GL_POINTS, 0, activeCount)
        GLES30.glBindVertexArray(0)

        GLES30.glDepthMask(true)
        GLES30.glDisable(GLES30.GL_BLEND)
    }

    companion object {
        private const val MAX_PARTICLES = 1200
        private const val FLOATS_PER_PARTICLE = 7

        private const val PARTICLE_VERT = """#version 300 es
precision highp float;

layout(location = 0) in vec3 aPos;
layout(location = 1) in vec3 aTint;
layout(location = 2) in float aSize;

uniform mat4 uVp;
uniform float uPointScale;

out vec3 vTint;

void main() {
    vTint = aTint;
    vec4 clipPos = uVp * vec4(aPos, 1.0);
    float dist = max(0.25, clipPos.w);
    gl_PointSize = clamp(aSize * uPointScale / dist, 1.5, 68.0);
    gl_Position = clipPos;
}
"""

        private const val PARTICLE_FRAG = """#version 300 es
precision mediump float;

in vec3 vTint;
out vec4 fragColor;

void main() {
    float d = length(gl_PointCoord - vec2(0.5));
    if (d > 0.5) discard;
    float alpha = 1.0 - smoothstep(0.0, 0.5, d);
    fragColor = vec4(vTint, alpha);
}
"""
    }
}

object ShaderUtils {
    fun buildProgram(vertexSrc: String, fragmentSrc: String): Int {
        val vs = compile(GLES30.GL_VERTEX_SHADER, vertexSrc)
        val fs = compile(GLES30.GL_FRAGMENT_SHADER, fragmentSrc)
        val program = GLES30.glCreateProgram()
        GLES30.glAttachShader(program, vs)
        GLES30.glAttachShader(program, fs)
        GLES30.glLinkProgram(program)
        val status = IntArray(1)
        GLES30.glGetProgramiv(program, GLES30.GL_LINK_STATUS, status, 0)
        if (status[0] == 0) {
            val log = GLES30.glGetProgramInfoLog(program)
            GLES30.glDeleteProgram(program)
            throw IllegalStateException("OpenGL ES 3.0 link failed: $log")
        }
        GLES30.glDeleteShader(vs)
        GLES30.glDeleteShader(fs)
        return program
    }

    private fun compile(type: Int, source: String): Int {
        val shader = GLES30.glCreateShader(type)
        GLES30.glShaderSource(shader, source)
        GLES30.glCompileShader(shader)
        val status = IntArray(1)
        GLES30.glGetShaderiv(shader, GLES30.GL_COMPILE_STATUS, status, 0)
        if (status[0] == 0) {
            val log = GLES30.glGetShaderInfoLog(shader)
            GLES30.glDeleteShader(shader)
            throw IllegalStateException("OpenGL ES 3.0 shader compile failed: $log")
        }
        return shader
    }
}
