package com.ardronewars.audio

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.Handler
import android.os.Looper
import com.ardronewars.game.DroneKind
import java.util.concurrent.Executors
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.tanh
import kotlin.random.Random

/**
 * 100% procedural offline audio engine built purely on Android AudioTrack.
 * Zero external audio assets: synthesizes gunshot, 3-stage reload, empty click,
 * scope in/out, hit marker, drone fire, explosion, game over, ambient wind loop,
 * and 4 spatialized stereo drone buzz channels (one per drone type).
 */
class SoundEngine {

    private val mainHandler = Handler(Looper.getMainLooper())
    private val synthExecutor = Executors.newSingleThreadExecutor()

    private val gameAudioAttrs = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_GAME)
        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
        .build()

    private val monoFormat = AudioFormat.Builder()
        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
        .setSampleRate(SAMPLE_RATE)
        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
        .build()

    private val stereoFormat = AudioFormat.Builder()
        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
        .setSampleRate(SAMPLE_RATE)
        .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO)
        .build()

    @Volatile private var masterVolume: Float = 0.70f
    @Volatile private var muted: Boolean = false
    @Volatile private var buzzMuted: Boolean = false
    @Volatile private var released: Boolean = false
    @Volatile private var active: Boolean = false
    @Volatile private var initialized: Boolean = false
    private val lastLeft = FloatArray(DroneKind.entries.size) { -1f }
    private val lastRight = FloatArray(DroneKind.entries.size) { -1f }

    // One-shot banks (small round-robin pools for overlap without clipping).
    private var shotPool: TrackPool? = null
    private var magOutPool: TrackPool? = null
    private var magInPool: TrackPool? = null
    private var rackPool: TrackPool? = null
    private var emptyPool: TrackPool? = null
    private var scopeInPool: TrackPool? = null
    private var scopeOutPool: TrackPool? = null
    private var hitPool: TrackPool? = null
    private var droneFirePool: TrackPool? = null
    private var boomPool: TrackPool? = null
    private var gameOverPool: TrackPool? = null
    private var nearMissPool: TrackPool? = null

    // Continuous looping ambient wind, Boss charge hum & spatialized per-type drone buzz tracks.
    private var windTrack: AudioTrack? = null
    private var bossChargeTrack: AudioTrack? = null
    private val buzzTracks = HashMap<DroneKind, AudioTrack>(4)
    private var lastChargeLeft = -1f
    private var lastChargeRight = -1f
    private var lastChargeRate = -1

    init {
        synthExecutor.execute {
            if (released) return@execute
            buildAllSounds()
        }
    }

    private fun buildAllSounds() {
        val rng = Random(1337)
        try {
            val shotPcm = synthMono(0.80f, rng) { t, n, lp ->
                val raw = n * env(t, 40f) +
                    lp * 3.0f * env(t, 10f) +
                    sine(45f + 60f * env(t, 18f), t) * env(t, 9f) +
                    lp * 1.5f * env(t - 0.11f, 12f)
                (tanh((3.5f * raw).toDouble()) * 0.85).toFloat()
            }
            val magOutPcm = synthMono(0.25f, rng) { t, n, _ ->
                click(t, 1900f, n) * 0.7f + click(t - 0.07f, 900f, n) * 0.6f
            }
            val magInPcm = synthMono(0.25f, rng) { t, n, _ ->
                click(t, 700f, n) + sine(140f, t) * env(t, 30f) + click(t - 0.05f, 2400f, n) * 0.6f
            }
            val rackPcm = synthMono(0.35f, rng) { t, n, lp ->
                click(t, 1500f, n) * 0.8f + lp * 2.0f * env(t - 0.02f, 25f) + click(t - 0.13f, 2600f, n)
            }
            val emptyPcm = synthMono(0.06f, rng) { t, n, _ ->
                (n * 0.5f + sine(3200f, t) * 0.3f) * env(t, 90f)
            }
            val scopeInPcm = synthMono(0.20f, rng) { t, n, _ ->
                sine(500f + 2200f * t, t) * env(t, 14f) * 0.35f + click(t - 0.10f, 3200f, n) * 0.35f
            }
            val scopeOutPcm = synthMono(0.20f, rng) { t, n, _ ->
                sine(max(120f, 900f - 1500f * t), t) * env(t, 14f) * 0.35f + click(t - 0.08f, 2000f, n) * 0.3f
            }
            val hitPcm = synthMono(0.11f, rng) { t, _, _ ->
                val f = 1500f * exp(-t * 14f)
                triangle(f.coerceAtLeast(280f), t) * env(t, 28f) * 0.45f
            }
            val droneFirePcm = synthMono(0.42f, rng) { t, _, _ ->
                val f = 900f * exp(-t * 3.8f)
                saw(f.coerceAtLeast(160f), t) * env(t, 6f) * 0.30f
            }
            val boomPcm = synthMono(1.55f, rng) { t, n, lp ->
                val raw = lp * 5.0f * env(t, 3.5f) +
                    n * env(t, 25f) +
                    sine(40f + 40f * env(t, 6f), t) * env(t, 3.0f)
                (tanh(raw.toDouble()) * 0.90).toFloat()
            }
            val gameOverPcm = synthMono(1.80f, rng) { t, _, _ ->
                val f = 320f * exp(-t * 1.05f)
                saw(f.coerceAtLeast(48f), t) * env(t, 1.3f) * 0.48f
            }
            val nearMissPcm = synthMono(0.28f, rng) { t, n, lp ->
                val sweep = sin(PI * (t / 0.28f).coerceIn(0f, 1f)).toFloat()
                (lp * 2.8f + n * 0.28f * sweep) * sweep * 0.65f
            }

            // Ambient desert wind loop & harmonic Boss energy charge hum loop.
            val windPcm = synthLoopNoise(durationSec = 2.0f, rng = rng)
            val chargePcm = synthStereoChargeHum(durationSec = 1.0f)

            val buzzByKind = HashMap<DroneKind, ShortArray>(4)
            for (kind in DroneKind.entries) {
                val baseHz = when (kind) {
                    DroneKind.NORMAL -> 180f
                    DroneKind.GUARD -> 240f
                    DroneKind.HEXA -> 130f
                    DroneKind.BOSS -> 90f
                }
                buzzByKind[kind] = synthStereoBuzz(durationSec = 1.0f, freqHz = baseHz)
            }

            if (released) return@buildAllSounds

            shotPool = TrackPool(shotPcm, polyphony = 3)
            magOutPool = TrackPool(magOutPcm, polyphony = 1)
            magInPool = TrackPool(magInPcm, polyphony = 1)
            rackPool = TrackPool(rackPcm, polyphony = 1)
            emptyPool = TrackPool(emptyPcm, polyphony = 2)
            scopeInPool = TrackPool(scopeInPcm, polyphony = 1)
            scopeOutPool = TrackPool(scopeOutPcm, polyphony = 1)
            hitPool = TrackPool(hitPcm, polyphony = 2)
            droneFirePool = TrackPool(droneFirePcm, polyphony = 2)
            boomPool = TrackPool(boomPcm, polyphony = 2)
            gameOverPool = TrackPool(gameOverPcm, polyphony = 1)
            nearMissPool = TrackPool(nearMissPcm, polyphony = 2)

            windTrack = createLoopingTrack(windPcm, stereo = false)
            bossChargeTrack = createLoopingTrack(chargePcm, stereo = true)
            for ((kind, pcm) in buzzByKind) {
                buzzTracks[kind] = createLoopingTrack(pcm, stereo = true)
            }

            initialized = true
            if (active) {
                startLoopsInternal()
            }
        } catch (_: Exception) {
            // Gracefully degrade on restricted emulators with no audio sink.
        }
    }

    fun start() {
        active = true
        if (initialized) {
            startLoopsInternal()
        }
    }

    fun pause() {
        active = false
        try {
            windTrack?.pause()
            bossChargeTrack?.pause()
            for (track in buzzTracks.values) {
                track.pause()
            }
        } catch (_: Exception) {
        }
    }

    fun release() {
        released = true
        active = false
        mainHandler.removeCallbacksAndMessages(null)
        synthExecutor.shutdownNow()
        try {
            shotPool?.release()
            magOutPool?.release()
            magInPool?.release()
            rackPool?.release()
            emptyPool?.release()
            scopeInPool?.release()
            scopeOutPool?.release()
            hitPool?.release()
            droneFirePool?.release()
            boomPool?.release()
            gameOverPool?.release()
            nearMissPool?.release()
            windTrack?.release()
            bossChargeTrack?.release()
            for (track in buzzTracks.values) {
                track.release()
            }
            buzzTracks.clear()
        } catch (_: Exception) {
        }
    }

    fun setMasterVolume(volume: Float) {
        masterVolume = volume.coerceIn(0f, 1f)
        applyAmbientVolumes()
    }

    fun setMuted(isMuted: Boolean) {
        muted = isMuted
        applyAmbientVolumes()
    }

    fun isMuted(): Boolean = muted

    fun setBuzzMuted(isBuzzMuted: Boolean) {
        buzzMuted = isBuzzMuted
        if (isBuzzMuted) {
            try {
                for (i in DroneKind.entries.indices) {
                    val kind = DroneKind.entries[i]
                    buzzTracks[kind]?.let { setTrackStereoGain(it, 0f, 0f) }
                    lastLeft[i] = 0f
                    lastRight[i] = 0f
                }
                bossChargeTrack?.let { setTrackStereoGain(it, 0f, 0f) }
                lastChargeLeft = 0f
                lastChargeRight = 0f
            } catch (_: Exception) {
            }
        }
    }

    fun playGunshot() {
        shotPool?.play(effectiveGain(0.95f))
    }

    fun playEmptyClick() {
        emptyPool?.play(effectiveGain(0.65f))
    }

    fun playReloadSequence() {
        if (!initialized || muted) return
        magOutPool?.play(effectiveGain(0.75f))
        mainHandler.postDelayed({
            if (!released && active) magInPool?.play(effectiveGain(0.80f))
        }, 350L)
        mainHandler.postDelayed({
            if (!released && active) rackPool?.play(effectiveGain(0.85f))
        }, 600L)
    }

    fun playScope(zoomedIn: Boolean) {
        if (zoomedIn) scopeInPool?.play(effectiveGain(0.65f))
        else scopeOutPool?.play(effectiveGain(0.60f))
    }

    fun playHit() {
        hitPool?.play(effectiveGain(0.68f))
    }

    fun playDroneFire() {
        droneFirePool?.play(effectiveGain(0.50f))
    }

    fun playNearMiss() {
        nearMissPool?.play(effectiveGain(0.58f))
    }

    fun playExplosion() {
        boomPool?.play(effectiveGain(0.95f))
    }

    fun playGameOver() {
        gameOverPool?.play(effectiveGain(0.85f))
    }

    /** Drives the escalating stereo energy-charge hum while a Boss charges its 3-6 s volley. */
    fun updateBossCharge(level: Float, pan: Float) {
        if (!initialized || !active || released) return
        val track = bossChargeTrack ?: return
        val master = if (muted || buzzMuted) 0f else effectiveGain(1f)
        val clamped = level.coerceIn(0f, 1f)
        val left: Float
        val right: Float
        if (clamped <= 0.005f || master <= 0.001f) {
            left = 0f
            right = 0f
        } else {
            val vol = (master * (0.16f + 0.48f * clamped * clamped)).coerceIn(0f, 1f)
            val p = pan.coerceIn(-1f, 1f)
            left = vol * (if (p > 0f) 1f - p * 0.72f else 1f)
            right = vol * (if (p < 0f) 1f + p * 0.72f else 1f)
        }
        try {
            if (kotlin.math.abs(left - lastChargeLeft) > 0.015f ||
                kotlin.math.abs(right - lastChargeRight) > 0.015f
            ) {
                lastChargeLeft = left
                lastChargeRight = right
                setTrackStereoGain(track, left, right)
            }
            val targetRate = (SAMPLE_RATE * (0.72f + 1.05f * clamped)).toInt()
            if (clamped > 0.01f && kotlin.math.abs(targetRate - lastChargeRate) > 350) {
                lastChargeRate = targetRate
                track.playbackRate = targetRate
            }
        } catch (_: Exception) {
        }
    }

    /**
     * Updates spatial stereo buzz for each drone type based on nearest visible drone.
     * @param gainByKind Map of DroneKind -> Pair(volume01, panMinus1To1).
     */
    fun updateSpatialBuzz(gainByKind: Map<DroneKind, Pair<Float, Float>>) {
        if (!initialized || !active || released) return
        val master = if (muted || buzzMuted) 0f else effectiveGain(1f)
        try {
            for (kind in DroneKind.entries) {
                val idx = kind.ordinal
                val track = buzzTracks[kind] ?: continue
                val pair = gainByKind[kind]
                val left: Float
                val right: Float
                if (pair == null || master <= 0.001f) {
                    left = 0f
                    right = 0f
                } else {
                    val vol = (pair.first * master * 0.42f).coerceIn(0f, 1f)
                    val pan = pair.second.coerceIn(-1f, 1f)
                    left = vol * (if (pan > 0f) 1f - pan * 0.72f else 1f)
                    right = vol * (if (pan < 0f) 1f + pan * 0.72f else 1f)
                }
                if (kotlin.math.abs(left - lastLeft[idx]) > 0.015f ||
                    kotlin.math.abs(right - lastRight[idx]) > 0.015f
                ) {
                    lastLeft[idx] = left
                    lastRight[idx] = right
                    setTrackStereoGain(track, left, right)
                }
            }
        } catch (_: Exception) {
            // Ignore race if Activity destroys AudioTracks while GL thread completes final frame.
        }
    }

    /** Zero-allocation spatial buzz update called every frame from the simulation loop. */
    fun updateSpatialBuzzArrays(gains: FloatArray, pans: FloatArray) {
        if (!initialized || !active || released) return
        val master = if (muted || buzzMuted) 0f else effectiveGain(1f)
        try {
            for (kind in DroneKind.entries) {
                val idx = kind.ordinal
                val track = buzzTracks[kind] ?: continue
                val g = gains[idx]
                val left: Float
                val right: Float
                if (g <= 0.001f || master <= 0.001f) {
                    left = 0f
                    right = 0f
                } else {
                    val vol = (g * master * 0.42f).coerceIn(0f, 1f)
                    val pan = pans[idx].coerceIn(-1f, 1f)
                    left = vol * (if (pan > 0f) 1f - pan * 0.72f else 1f)
                    right = vol * (if (pan < 0f) 1f + pan * 0.72f else 1f)
                }
                if (kotlin.math.abs(left - lastLeft[idx]) > 0.015f ||
                    kotlin.math.abs(right - lastRight[idx]) > 0.015f
                ) {
                    lastLeft[idx] = left
                    lastRight[idx] = right
                    setTrackStereoGain(track, left, right)
                }
            }
        } catch (_: Exception) {
        }
    }

    private fun startLoopsInternal() {
        try {
            windTrack?.let {
                if (it.playState != AudioTrack.PLAYSTATE_PLAYING) it.play()
            }
            bossChargeTrack?.let {
                if (it.playState != AudioTrack.PLAYSTATE_PLAYING) it.play()
            }
            for (track in buzzTracks.values) {
                if (track.playState != AudioTrack.PLAYSTATE_PLAYING) track.play()
            }
            applyAmbientVolumes()
        } catch (_: Exception) {
        }
    }

    private fun applyAmbientVolumes() {
        val wGain = effectiveGain(0.14f)
        try {
            windTrack?.setVolume(wGain)
            if (muted) {
                bossChargeTrack?.let { setTrackStereoGain(it, 0f, 0f) }
                for (track in buzzTracks.values) {
                    setTrackStereoGain(track, 0f, 0f)
                }
            }
        } catch (_: Exception) {
        }
    }

    private fun effectiveGain(scale: Float): Float = if (muted) 0f else (masterVolume * scale).coerceIn(0f, 1f)

    private fun setTrackStereoGain(track: AudioTrack, left: Float, right: Float) {
        @Suppress("DEPRECATION")
        track.setStereoVolume(left, right)
    }

    private fun createLoopingTrack(pcm: ShortArray, stereo: Boolean): AudioTrack {
        val bytes = pcm.size * 2
        val track = AudioTrack.Builder()
            .setAudioAttributes(gameAudioAttrs)
            .setAudioFormat(if (stereo) stereoFormat else monoFormat)
            .setBufferSizeInBytes(bytes)
            .setTransferMode(AudioTrack.MODE_STATIC)
            .build()
        track.write(pcm, 0, pcm.size)
        val frameCount = if (stereo) pcm.size / 2 else pcm.size
        track.setLoopPoints(0, frameCount, -1)
        if (stereo) setTrackStereoGain(track, 0f, 0f) else track.setVolume(0f)
        return track
    }

    private inner class TrackPool(
        pcm: ShortArray,
        polyphony: Int,
    ) {
        private val tracks = Array(polyphony) {
            val bytes = pcm.size * 2
            AudioTrack.Builder()
                .setAudioAttributes(gameAudioAttrs)
                .setAudioFormat(monoFormat)
                .setBufferSizeInBytes(bytes)
                .setTransferMode(AudioTrack.MODE_STATIC)
                .build()
                .also { it.write(pcm, 0, pcm.size) }
        }
        private var cursor = 0

        fun play(gain: Float) {
            if (released || gain <= 0.001f) return
            val track = tracks[cursor]
            cursor = (cursor + 1) % tracks.size
            try {
                if (track.playState == AudioTrack.PLAYSTATE_PLAYING) {
                    track.stop()
                }
                track.reloadStaticData()
                track.setVolume(gain)
                track.play()
            } catch (_: Exception) {
            }
        }

        fun release() {
            for (t in tracks) {
                try {
                    t.release()
                } catch (_: Exception) {
                }
            }
        }
    }

    private fun synthMono(
        durationSec: Float,
        rng: Random,
        fn: (t: Float, noise: Float, lowpass: Float) -> Float,
    ): ShortArray {
        val count = max(1, (SAMPLE_RATE * durationSec).toInt())
        val out = ShortArray(count)
        var lp = 0f
        for (i in 0 until count) {
            val n = rng.nextFloat() * 2f - 1f
            lp += (n - lp) * 0.10f
            val sample = fn(i.toFloat() / SAMPLE_RATE, n, lp).coerceIn(-1f, 1f)
            out[i] = (sample * Short.MAX_VALUE).toInt().toShort()
        }
        return out
    }

    private fun synthLoopNoise(durationSec: Float, rng: Random): ShortArray {
        val count = max(1, (SAMPLE_RATE * durationSec).toInt())
        val raw = FloatArray(count)
        var lp = 0f
        for (i in 0 until count) {
            val n = rng.nextFloat() * 2f - 1f
            lp += (n - lp) * 0.055f
            raw[i] = lp * 1.9f
        }
        // Crossfade tail into head for a seamless wind loop.
        val fade = min(count / 8, SAMPLE_RATE / 4)
        for (i in 0 until fade) {
            val a = i.toFloat() / fade
            raw[i] = raw[i] * a + raw[count - fade + i] * (1f - a)
        }
        val out = ShortArray(count - fade)
        for (i in out.indices) {
            out[i] = (raw[i].coerceIn(-1f, 1f) * Short.MAX_VALUE).toInt().toShort()
        }
        return out
    }

    private fun synthStereoBuzz(durationSec: Float, freqHz: Float): ShortArray {
        val frames = max(1, (SAMPLE_RATE * durationSec).toInt())
        val out = ShortArray(frames * 2)
        for (i in 0 until frames) {
            val t = i.toFloat() / SAMPLE_RATE
            val buzz = (saw(freqHz, t) + saw(freqHz + 2f, t) + saw(freqHz * 2f, t) * 0.5f) *
                (0.65f + 0.35f * sine(28f, t)) * 0.22f
            val sample = (buzz.coerceIn(-1f, 1f) * Short.MAX_VALUE).toInt().toShort()
            out[i * 2] = sample
            out[i * 2 + 1] = sample
        }
        return out
    }

    private fun synthStereoChargeHum(durationSec: Float): ShortArray {
        val frames = max(1, (SAMPLE_RATE * durationSec).toInt())
        val out = ShortArray(frames * 2)
        for (i in 0 until frames) {
            val t = i.toFloat() / SAMPLE_RATE
            val mod = 0.72f + 0.28f * sine(14f, t)
            val hum = (sine(110f, t) * 0.45f + triangle(220f, t) * 0.30f + saw(165f, t) * 0.16f + sine(330f, t) * 0.12f) * mod * 0.55f
            val sample = (hum.coerceIn(-1f, 1f) * Short.MAX_VALUE).toInt().toShort()
            out[i * 2] = sample
            out[i * 2 + 1] = sample
        }
        return out
    }

    private fun env(t: Float, decay: Float): Float = if (t < 0f) 0f else exp(-t * decay)
    private fun sine(freq: Float, t: Float): Float = sin(2.0 * PI * freq * t).toFloat()
    private fun saw(freq: Float, t: Float): Float {
        val p = (freq * t) % 1f
        return p * 2f - 1f
    }

    private fun triangle(freq: Float, t: Float): Float {
        val p = (freq * t) % 1f
        return 1f - 4f * kotlin.math.abs(p - 0.5f)
    }

    private fun click(t: Float, freq: Float, noise: Float): Float {
        if (t < 0f) return 0f
        return (sine(freq, t) * 0.5f + sine(freq * 1.7f, t) * 0.3f + noise * 0.6f) * env(t, 70f)
    }

    companion object {
        private const val SAMPLE_RATE = 22050
    }
}
