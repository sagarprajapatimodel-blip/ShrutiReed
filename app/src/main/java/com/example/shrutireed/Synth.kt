package com.example.shrutireed

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.os.Process
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tanh

/** One instrument voice, built from harmonic amplitudes. */
class Inst(
    val name: String,
    val amps: DoubleArray,
    val attackScale: Double,   // multiplies the user's Fade In time
    val tau: Double,           // natural decay (seconds at ~262 Hz) while held; 0 = sustained
    val vibHz: Double,
    val vibDepth: Double,
    val breath: Double,
    val bend: Double,          // small pitch drop right after the note starts
    val level: Double,
    val phaseSpread: Double
)

val instruments: List<Inst> = listOf(
    Inst("Harmonium", doubleArrayOf(1.0, .62, .34, .20, .12, .075, .045), 1.0, 0.0, 0.0, 0.0, 0.0, 0.0, 1.0, 0.13),
    Inst("Piano", doubleArrayOf(1.0, .85, .60, .42, .30, .22, .15, .11, .08, .06, .04, .03), 0.1, 0.9, 0.0, 0.0, 0.0, 0.0, 1.0, 0.0),
    Inst("Violin", doubleArrayOf(1.0, .85, .72, .55, .5, .38, .3, .27, .22, .18, .14, .12, .1, .08), 3.0, 0.0, 5.5, 0.004, 0.0, 0.0, 0.9, 0.0),
    Inst("Flute", doubleArrayOf(1.0, .22, .10, .05, .02, .01), 2.5, 0.0, 5.0, 0.002, 0.006, 0.0, 1.1, 0.0),
    Inst("Guitar", doubleArrayOf(1.0, .8, .6, .4, .28, .18, .12, .08, .05, .04, .03), 0.1, 0.6, 0.0, 0.0, 0.0, 0.003, 1.0, 0.0),
    Inst("Sitar", doubleArrayOf(.6, 1.0, .9, .85, .8, .7, .65, .6, .5, .45, .4, .35, .3, .25, .2, .15), 0.2, 2.0, 0.0, 0.0, 0.0, 0.010, 0.85, 0.0),
    Inst("Trumpet", doubleArrayOf(.8, 1.0, .9, .75, .55, .4, .28, .2, .14, .1, .07, .05), 1.8, 0.0, 5.0, 0.002, 0.018, 0.0, 0.85, 0.0),
    Inst("Organ", doubleArrayOf(1.0, .7, .05, .45, .02, .3, .02, .2), 1.0, 0.0, 0.0, 0.0, 0.0, 0.0, 1.0, 0.0),
    Inst("Pure Sine", doubleArrayOf(1.0), 1.0, 0.0, 0.0, 0.0, 0.0, 0.0, 1.2, 0.0)
)

private const val TBL = 2048
private val bandMaxHz = doubleArrayOf(250.0, 1000.0, 3000.0, 9000.0)

private fun buildTables(): Array<Array<FloatArray>> = Array(instruments.size) { ii ->
    val inst = instruments[ii]
    Array(bandMaxHz.size) { b ->
        val maxH = maxOf(1, (18000.0 / bandMaxHz[b]).toInt())
        val nh = minOf(inst.amps.size, maxH)
        val t = DoubleArray(TBL)
        for (h in 0 until nh) {
            val a = inst.amps[h]
            for (i in 0 until TBL) {
                t[i] += a * sin(2.0 * PI * (h + 1) * i / TBL + h * inst.phaseSpread)
            }
        }
        var sum = 0.0
        for (v in t) sum += v * v
        val rms = sqrt(sum / TBL)
        val scale = if (rms > 1e-9) 0.30 / rms else 0.0
        FloatArray(TBL) { (t[it] * scale).toFloat() }
    }
}

class Biquad {
    private var b0 = 1.0
    private var b1 = 0.0
    private var b2 = 0.0
    private var a1 = 0.0
    private var a2 = 0.0
    private var x1 = 0.0
    private var x2 = 0.0
    private var y1 = 0.0
    private var y2 = 0.0

    private fun set(nb0: Double, nb1: Double, nb2: Double, na0: Double, na1: Double, na2: Double) {
        b0 = nb0 / na0
        b1 = nb1 / na0
        b2 = nb2 / na0
        a1 = na1 / na0
        a2 = na2 / na0
    }

    fun process(x: Double): Double {
        val y = b0 * x + b1 * x1 + b2 * x2 - a1 * y1 - a2 * y2
        x2 = x1
        x1 = x
        y2 = y1
        y1 = y
        return y
    }

    fun lowShelf(fs: Double, f0: Double, db: Double) {
        val a = 10.0.pow(db / 40.0)
        val w0 = 2.0 * PI * f0 / fs
        val cw = cos(w0)
        val sw = sin(w0)
        val alpha = sw / 2.0 * sqrt(2.0)
        val sq = 2.0 * sqrt(a) * alpha
        set(
            a * ((a + 1) - (a - 1) * cw + sq),
            2.0 * a * ((a - 1) - (a + 1) * cw),
            a * ((a + 1) - (a - 1) * cw - sq),
            (a + 1) + (a - 1) * cw + sq,
            -2.0 * ((a - 1) + (a + 1) * cw),
            (a + 1) + (a - 1) * cw - sq
        )
    }

    fun highShelf(fs: Double, f0: Double, db: Double) {
        val a = 10.0.pow(db / 40.0)
        val w0 = 2.0 * PI * f0 / fs
        val cw = cos(w0)
        val sw = sin(w0)
        val alpha = sw / 2.0 * sqrt(2.0)
        val sq = 2.0 * sqrt(a) * alpha
        set(
            a * ((a + 1) + (a - 1) * cw + sq),
            -2.0 * a * ((a - 1) + (a + 1) * cw),
            a * ((a + 1) + (a - 1) * cw - sq),
            (a + 1) - (a - 1) * cw + sq,
            2.0 * ((a - 1) - (a + 1) * cw),
            (a + 1) - (a - 1) * cw - sq
        )
    }

    fun peaking(fs: Double, f0: Double, db: Double, q: Double) {
        val a = 10.0.pow(db / 40.0)
        val w0 = 2.0 * PI * f0 / fs
        val cw = cos(w0)
        val alpha = sin(w0) / (2.0 * q)
        set(1.0 + alpha * a, -2.0 * cw, 1.0 - alpha * a, 1.0 + alpha / a, -2.0 * cw, 1.0 - alpha / a)
    }
}

class Reverb {
    private val combLens = intArrayOf(1116, 1188, 1277, 1356)
    private val combBufs = Array(4) { FloatArray(combLens[it]) }
    private val combIdx = IntArray(4)
    private val combFilt = FloatArray(4)
    private val apLens = intArrayOf(556, 441)
    private val apBufs = Array(2) { FloatArray(apLens[it]) }
    private val apIdx = IntArray(2)

    fun process(x: Float): Float {
        var sum = 0f
        for (c in 0 until 4) {
            val buf = combBufs[c]
            val idx = combIdx[c]
            val out = buf[idx]
            combFilt[c] = out * 0.6f + combFilt[c] * 0.4f
            buf[idx] = x + combFilt[c] * 0.82f
            combIdx[c] = if (idx + 1 >= buf.size) 0 else idx + 1
            sum += out
        }
        var y = sum * 0.25f
        for (a in 0 until 2) {
            val buf = apBufs[a]
            val idx = apIdx[a]
            val b = buf[idx]
            val out = -y + b
            buf[idx] = y + b * 0.5f
            apIdx[a] = if (idx + 1 >= buf.size) 0 else idx + 1
            y = out
        }
        return y
    }
}

class Voice(val id: Int, f: Double, val inst: Int) {
    @Volatile var freq: Double = f
    @Volatile var held: Boolean = true
    var phase: Double = 0.0
    var gain: Double = 0.0
    var env: Double = 1.0
    var t: Long = 0L
    var bend: Double = 0.0
    var vibPhase: Double = 0.0
    var decayMul: Double = 1.0
}

/** Polyphonic synth engine: any number of keys, several instruments, tone controls, reverb, optional recording tap. */
class ReedEngine(context: Context) {
    /** The phone's own output rate and buffer size, so Android can use its fast low-latency audio path. */
    val sampleRate: Int
    private val blockSize: Int

    init {
        val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        sampleRate = am.getProperty(AudioManager.PROPERTY_OUTPUT_SAMPLE_RATE)?.toIntOrNull()
            ?.takeIf { it in 8000..96000 } ?: 48000
        blockSize = (am.getProperty(AudioManager.PROPERTY_OUTPUT_FRAMES_PER_BUFFER)?.toIntOrNull() ?: 256)
            .coerceIn(128, 512)
    }

    private val lock = Any()
    private val voices = ArrayList<Voice>()
    private var alive = false
    private val tables: Array<Array<FloatArray>> = buildTables()

    @Volatile private var instrument: Int = 0
    @Volatile private var fadeIn: Double = 0.03
    @Volatile private var fadeOut: Double = 0.05
    @Volatile private var tone: IntArray = IntArray(5)
    @Volatile private var version: Int = 0
    @Volatile var tee: PcmTee? = null

    /** tone = volume, bass, treble, sharp, reverb (each -10..10, 0 = neutral). */
    fun configure(inst: Int, fadeInSec: Double, fadeOutSec: Double, toneValues: List<Int>) {
        instrument = inst.coerceIn(0, instruments.size - 1)
        fadeIn = fadeInSec.coerceIn(0.0, 10.0)
        fadeOut = fadeOutSec.coerceIn(0.0, 10.0)
        tone = IntArray(5) { toneValues.getOrElse(it) { 0 } }
        version = version + 1
    }

    private fun setup(v: Voice) {
        val ins = instruments[v.inst]
        v.env = 1.0
        v.t = 0L
        v.bend = ins.bend
        v.decayMul = if (ins.tau > 0.0) {
            val tauEff = (ins.tau * (261.6 / v.freq).pow(0.55)).coerceIn(0.25, 6.0)
            exp(-1.0 / (tauEff * sampleRate))
        } else 1.0
    }

    fun noteOn(id: Int, hz: Double) {
        synchronized(lock) {
            val existing = voices.firstOrNull { it.id == id }
            if (existing != null) {
                existing.freq = hz
                existing.held = true
                setup(existing)
            } else {
                if (voices.size >= 12) voices.removeAt(0)
                val v = Voice(id, hz, instrument)
                setup(v)
                voices.add(v)
            }
            ensureRunning()
        }
    }

    private fun ensureRunning() {
        if (!alive) {
            alive = true
            val t = Thread { runLoop() }
            t.isDaemon = true
            t.start()
        }
    }

    /** Starts the audio stream right away so the first key press has no start-up delay. */
    fun start() {
        synchronized(lock) { ensureRunning() }
    }

    fun noteOff(id: Int) {
        synchronized(lock) { voices.firstOrNull { it.id == id }?.held = false }
    }

    fun release() {
        synchronized(lock) {
            voices.clear()
            alive = false
        }
    }

    private fun isAlive(): Boolean = synchronized(lock) { alive }

    private fun runLoop() {
        var track: AudioTrack? = null
        try {
            try { Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO) } catch (_: Exception) {}
            val rate = sampleRate
            val min = AudioTrack.getMinBufferSize(rate, AudioFormat.CHANNEL_OUT_MONO,
                AudioFormat.ENCODING_PCM_16BIT)
            val t = AudioTrack.Builder()
                .setAudioAttributes(AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
                .setAudioFormat(AudioFormat.Builder().setSampleRate(rate)
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
                .setBufferSizeInBytes(min)
                .setTransferMode(AudioTrack.MODE_STREAM)
                .setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY)
                .build()
            track = t
            t.play()

            val n = blockSize
            val idleLimit = rate * 600 / n
            val mix = DoubleArray(n)
            val out = ShortArray(n)
            val lowS = Biquad()
            val highS = Biquad()
            val pres = Biquad()
            val reverb = Reverb()
            val fs = rate.toDouble()
            var seenVersion = -1
            var masterGain = 1.0
            var wet = 0.0
            var tail = 0
            var idle = 0
            var seed = 12345

            while (isAlive()) {
                if (seenVersion != version) {
                    seenVersion = version
                    val tv = tone
                    masterGain = 10.0.pow(tv[0] * 0.9 / 20.0)
                    lowS.lowShelf(fs, 200.0, tv[1] * 1.2)
                    highS.highShelf(fs, 3000.0, tv[2] * 1.2)
                    pres.peaking(fs, 2200.0, tv[3] * 1.0, 0.9)
                    wet = if (tv[4] <= -10) 0.0 else (0.15 * 2.0.pow(tv[4] / 3.0)).coerceAtMost(0.9)
                }

                val list = synchronized(lock) { ArrayList(voices) }
                if (list.isEmpty()) {
                    if (tail <= 0) {
                        idle++
                        if (idle > idleLimit) {
                            val stop = synchronized(lock) {
                                if (voices.isEmpty()) { alive = false; true } else false
                            }
                            if (stop) break
                            idle = 0
                        }
                        // keep the stream running with silence so a key press never waits for start-up
                        java.util.Arrays.fill(out, 0.toShort())
                        val tq = tee
                        if (tq != null) tq.push(out, n)
                        t.write(out, 0, n)
                        continue
                    }
                    tail -= n
                } else {
                    idle = 0
                    tail = if (wet > 0.0) rate * 3 else 0
                }

                java.util.Arrays.fill(mix, 0.0)
                val fIn = fadeIn
                val fOut = fadeOut
                for (v in list) {
                    val ins = instruments[v.inst]
                    val fBase = v.freq.coerceIn(20.0, 10000.0)
                    val band = if (fBase < 250.0) 0 else if (fBase < 1000.0) 1 else if (fBase < 3000.0) 2 else 3
                    val tbl = tables[v.inst][band]
                    val atk = 1.0 / (maxOf(0.001, fIn * ins.attackScale) * rate)
                    val rel = 1.0 / (maxOf(0.001, fOut) * rate)
                    val vibInc = 2.0 * PI * ins.vibHz / rate
                    val vibRamp = 0.15 * rate
                    val dm = v.decayMul
                    val lvl = ins.level * 0.6
                    val up = v.held
                    var ph = v.phase
                    var g = v.gain
                    var env = v.env
                    var tt = v.t
                    var bend = v.bend
                    var vp = v.vibPhase
                    for (i in 0 until n) {
                        if (up) {
                            if (g < 1.0) g = minOf(1.0, g + atk)
                        } else {
                            g = maxOf(0.0, g - rel)
                        }
                        var vib = 0.0
                        if (ins.vibDepth > 0.0) {
                            val ramp = minOf(1.0, tt / vibRamp)
                            vib = sin(vp) * ins.vibDepth * ramp
                            vp += vibInc
                            if (vp > 2.0 * PI) vp -= 2.0 * PI
                        }
                        ph += fBase * (1.0 + vib + bend) / rate
                        if (ph >= 1.0) ph -= 1.0
                        val pos = ph * TBL
                        val idx = pos.toInt()
                        val frac = (pos - idx).toFloat()
                        val a = tbl[idx and (TBL - 1)]
                        val b = tbl[(idx + 1) and (TBL - 1)]
                        var s = (a + (b - a) * frac).toDouble()
                        if (ins.breath > 0.0) {
                            seed = seed * 1664525 + 1013904223
                            s += ((seed ushr 9).toFloat() / 4194304f - 1f) * ins.breath
                        }
                        mix[i] += s * g * env * lvl
                        env *= dm
                        bend *= 0.9993
                        tt++
                    }
                    v.phase = ph
                    v.gain = g
                    v.env = env
                    v.t = tt
                    v.bend = bend
                    v.vibPhase = vp
                }

                for (i in 0 until n) {
                    var x = mix[i]
                    x = lowS.process(x)
                    x = highS.process(x)
                    x = pres.process(x)
                    x *= masterGain
                    if (wet > 0.0) x += reverb.process(x.toFloat()) * wet
                    out[i] = (tanh(x) * 0.95 * 32767.0).toInt().coerceIn(-32768, 32767).toShort()
                }

                val tp = tee
                if (tp != null) tp.push(out, n)

                t.write(out, 0, n)
                synchronized(lock) { voices.removeAll { !it.held && it.gain <= 0.0005 } }
            }
        } catch (_: Exception) {
            synchronized(lock) { alive = false }
        } finally {
            try { track?.pause(); track?.flush(); track?.stop() } catch (_: Exception) {}
            try { track?.release() } catch (_: Exception) {}
        }
    }
}
