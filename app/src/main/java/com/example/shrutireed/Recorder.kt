package com.example.shrutireed

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.media.MediaRecorder
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

enum class RecKind { AUDIO_INSIDE, AUDIO_OUTSIDE, VIDEO_INSIDE, VIDEO_OUTSIDE }

/** Receives a copy of everything the synth plays and writes it to a raw 16-bit PCM file, keeping silences. */
class PcmTee(val file: File, private val rate: Int) {
    private val out = BufferedOutputStream(FileOutputStream(file), 1 shl 16)
    private val startNs = System.nanoTime()
    private var samples = 0L
    private var closed = false
    private val zeros = ByteArray(8192)

    @Synchronized
    fun push(buf: ShortArray, n: Int) {
        if (closed) return
        val expected = (System.nanoTime() - startNs) * rate / 1_000_000_000L
        val gap = expected - samples - n
        if (gap > 0) writeZeros(gap)
        val bytes = ByteArray(n * 2)
        for (i in 0 until n) {
            val s = buf[i].toInt()
            bytes[2 * i] = (s and 0xFF).toByte()
            bytes[2 * i + 1] = ((s shr 8) and 0xFF).toByte()
        }
        out.write(bytes)
        samples += n
    }

    private fun writeZeros(count: Long) {
        var left = count * 2
        while (left > 0) {
            val c = minOf(left, zeros.size.toLong()).toInt()
            out.write(zeros, 0, c)
            left -= c
        }
        samples += count
    }

    @Synchronized
    fun finish(): Long {
        if (!closed) {
            val expected = (System.nanoTime() - startNs) * rate / 1_000_000_000L
            if (expected > samples) writeZeros(expected - samples)
            out.flush()
            out.close()
            closed = true
        }
        return samples
    }
}

object Wav {
    fun pcmToWav(pcm: File, wav: File, rate: Int) {
        val dataLen = pcm.length()
        val h = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
        h.put("RIFF".toByteArray(Charsets.US_ASCII))
        h.putInt((36 + dataLen).toInt())
        h.put("WAVE".toByteArray(Charsets.US_ASCII))
        h.put("fmt ".toByteArray(Charsets.US_ASCII))
        h.putInt(16)
        h.putShort(1.toShort())
        h.putShort(1.toShort())
        h.putInt(rate)
        h.putInt(rate * 2)
        h.putShort(2.toShort())
        h.putShort(16.toShort())
        h.put("data".toByteArray(Charsets.US_ASCII))
        h.putInt(dataLen.toInt())
        FileOutputStream(wav).use { o ->
            o.write(h.array())
            FileInputStream(pcm).use { it.copyTo(o) }
        }
    }
}

object Saver {
    /** Copies a finished file into the phone's public Music / Movies folder. Returns a readable location. */
    fun save(context: Context, src: File, displayName: String, mime: String, video: Boolean): String {
        if (Build.VERSION.SDK_INT >= 29) {
            val folder = if (video) Environment.DIRECTORY_MOVIES else Environment.DIRECTORY_MUSIC
            val values = ContentValues()
            values.put(MediaStore.MediaColumns.DISPLAY_NAME, displayName)
            values.put(MediaStore.MediaColumns.MIME_TYPE, mime)
            values.put(MediaStore.MediaColumns.RELATIVE_PATH, folder + "/22 Shruti Harmonium")
            values.put(MediaStore.MediaColumns.IS_PENDING, 1)
            val collection = if (video) MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
            else MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
            val resolver = context.contentResolver
            val uri = resolver.insert(collection, values) ?: throw IllegalStateException("Could not create file")
            val stream = resolver.openOutputStream(uri) ?: throw IllegalStateException("Could not open file")
            stream.use { o -> FileInputStream(src).use { it.copyTo(o) } }
            val done = ContentValues()
            done.put(MediaStore.MediaColumns.IS_PENDING, 0)
            resolver.update(uri, done, null, null)
            return folder + "/22 Shruti Harmonium/" + displayName
        } else {
            val dir = context.getExternalFilesDir(if (video) Environment.DIRECTORY_MOVIES else Environment.DIRECTORY_MUSIC)
                ?: context.filesDir
            val dst = File(dir, displayName)
            src.copyTo(dst, overwrite = true)
            return dst.absolutePath
        }
    }
}

object Mux {
    private fun fill(input: InputStream, buf: ByteArray, len: Int): Int {
        var total = 0
        while (total < len) {
            val r = input.read(buf, total, len - total)
            if (r < 0) break
            total += r
        }
        return total
    }

    private fun copyVideo(extractor: MediaExtractor, muxer: MediaMuxer, track: Int) {
        val buf = ByteBuffer.allocate(2 * 1024 * 1024)
        val info = MediaCodec.BufferInfo()
        while (true) {
            buf.clear()
            val size = extractor.readSampleData(buf, 0)
            if (size < 0) break
            val flags = if ((extractor.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC) != 0)
                MediaCodec.BUFFER_FLAG_KEY_FRAME else 0
            info.set(0, size, extractor.sampleTime, flags)
            muxer.writeSampleData(track, buf, info)
            extractor.advance()
        }
    }

    /** Adds the raw app-sound track (16-bit mono PCM) to a silent screen video. */
    fun addAudio(video: File, pcm: File, rate: Int, out: File) {
        val extractor = MediaExtractor()
        extractor.setDataSource(video.absolutePath)
        var vTrack = -1
        for (i in 0 until extractor.trackCount) {
            val mime = extractor.getTrackFormat(i).getString(MediaFormat.KEY_MIME) ?: ""
            if (mime.startsWith("video/")) { vTrack = i; break }
        }
        if (vTrack < 0) { extractor.release(); throw IllegalStateException("no video track") }
        val vFormat = extractor.getTrackFormat(vTrack)
        extractor.selectTrack(vTrack)

        val muxer = MediaMuxer(out.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        val vIdx = muxer.addTrack(vFormat)

        val codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
        val af = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, rate, 1)
        af.setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
        af.setInteger(MediaFormat.KEY_BIT_RATE, 128000)
        af.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16384)
        codec.configure(af, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        codec.start()

        val input = BufferedInputStream(FileInputStream(pcm))
        val info = MediaCodec.BufferInfo()
        val chunk = ByteArray(4096)
        var ptsUs = 0L
        var inputDone = false
        var outputDone = false
        var aIdx = -1
        var started = false
        try {
            while (!outputDone) {
                if (!inputDone) {
                    val ii = codec.dequeueInputBuffer(10000)
                    if (ii >= 0) {
                        val buf = codec.getInputBuffer(ii)!!
                        buf.clear()
                        val want = minOf(chunk.size, buf.remaining()) and 1.inv()
                        val read = if (want > 0) fill(input, chunk, want) else 0
                        if (read <= 1) {
                            codec.queueInputBuffer(ii, 0, 0, ptsUs, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputDone = true
                        } else {
                            buf.put(chunk, 0, read)
                            codec.queueInputBuffer(ii, 0, read, ptsUs, 0)
                            ptsUs += (read / 2).toLong() * 1_000_000L / rate
                        }
                    }
                }
                val oi = codec.dequeueOutputBuffer(info, 10000)
                if (oi == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    aIdx = muxer.addTrack(codec.outputFormat)
                    muxer.start()
                    started = true
                    copyVideo(extractor, muxer, vIdx)
                } else if (oi >= 0) {
                    val ob = codec.getOutputBuffer(oi)!!
                    if ((info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0) info.size = 0
                    if (info.size > 0 && started) {
                        ob.position(info.offset)
                        ob.limit(info.offset + info.size)
                        muxer.writeSampleData(aIdx, ob, info)
                    }
                    codec.releaseOutputBuffer(oi, false)
                    if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) outputDone = true
                }
            }
        } finally {
            try { input.close() } catch (_: Exception) {}
            try { codec.stop() } catch (_: Exception) {}
            try { codec.release() } catch (_: Exception) {}
            try { if (started) muxer.stop() } catch (_: Exception) {}
            try { muxer.release() } catch (_: Exception) {}
            try { extractor.release() } catch (_: Exception) {}
        }
        if (!started) throw IllegalStateException("audio encoder produced no output")
    }
}

/** Controls audio / screen recording. All results are saved under Music or Movies / 22 Shruti Harmonium. */
class AppRecorder(private val context: Context, private val engine: ReedEngine) {
    private val main = Handler(Looper.getMainLooper())
    private var kind: RecKind? = null
    private var tee: PcmTee? = null
    private var teeFile: File? = null
    private var mic: MediaRecorder? = null
    private var micFile: File? = null

    private fun stamp(): String = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())

    private fun newMediaRecorder(): MediaRecorder =
        if (Build.VERSION.SDK_INT >= 31) MediaRecorder(context) else MediaRecorder()

    private fun beginTee() {
        val f = File(context.cacheDir, "inside_" + System.currentTimeMillis() + ".pcm")
        val t = PcmTee(f, engine.sampleRate)
        teeFile = f
        tee = t
        engine.tee = t
    }

    fun startAudioInside(): Boolean {
        return try {
            beginTee()
            kind = RecKind.AUDIO_INSIDE
            true
        } catch (e: Exception) {
            false
        }
    }

    fun startAudioOutside(): Boolean {
        return try {
            val f = File(context.cacheDir, "outside_" + System.currentTimeMillis() + ".m4a")
            val rec = newMediaRecorder()
            rec.setAudioSource(MediaRecorder.AudioSource.MIC)
            rec.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            rec.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            rec.setAudioEncodingBitRate(128000)
            rec.setAudioSamplingRate(44100)
            rec.setOutputFile(f.absolutePath)
            rec.prepare()
            rec.start()
            mic = rec
            micFile = f
            kind = RecKind.AUDIO_OUTSIDE
            true
        } catch (e: Exception) {
            try { mic?.release() } catch (_: Exception) {}
            mic = null
            false
        }
    }

    fun startVideo(
        inside: Boolean, resultCode: Int, data: Intent, w: Int, h: Int, dpi: Int,
        onStarted: () -> Unit, onError: (String) -> Unit
    ) {
        kind = if (inside) RecKind.VIDEO_INSIDE else RecKind.VIDEO_OUTSIDE
        ScreenRecordService.onStarted = {
            if (inside) {
                try { beginTee() } catch (_: Exception) {}
            }
            onStarted()
        }
        ScreenRecordService.onError = { msg ->
            kind = null
            onError(msg)
        }
        val i = Intent(context, ScreenRecordService::class.java)
        i.action = ScreenRecordService.ACTION_START
        i.putExtra("code", resultCode)
        i.putExtra("data", data)
        i.putExtra("w", w)
        i.putExtra("h", h)
        i.putExtra("dpi", dpi)
        i.putExtra("mic", !inside)
        context.startForegroundService(i)
    }

    fun stop(onDone: (String) -> Unit) {
        val k = kind ?: return
        kind = null
        val done: (String) -> Unit = { msg -> main.post { onDone(msg) } }
        if (k == RecKind.AUDIO_INSIDE) {
            Thread {
                val msg = try { finishInsideAudio() } catch (e: Exception) { "Recording failed: " + e.message }
                done(msg)
            }.start()
        } else if (k == RecKind.AUDIO_OUTSIDE) {
            Thread {
                val msg = try { finishMic() } catch (e: Exception) { "Recording failed: " + e.message }
                done(msg)
            }.start()
        } else {
            val inside = k == RecKind.VIDEO_INSIDE
            ScreenRecordService.onFinished = { file ->
                Thread {
                    val msg = try { finishVideo(file, inside) } catch (e: Exception) { "Recording failed: " + e.message }
                    done(msg)
                }.start()
            }
            val i = Intent(context, ScreenRecordService::class.java)
            i.action = ScreenRecordService.ACTION_STOP
            context.startService(i)
        }
    }

    private fun finishInsideAudio(): String {
        engine.tee = null
        val t = tee ?: return "Nothing recorded"
        val pcm = teeFile ?: return "Nothing recorded"
        tee = null
        t.finish()
        val wav = File(context.cacheDir, "rec_" + System.currentTimeMillis() + ".wav")
        Wav.pcmToWav(pcm, wav, engine.sampleRate)
        val where = Saver.save(context, wav, "22Shruti_" + stamp() + ".wav", "audio/x-wav", false)
        pcm.delete()
        wav.delete()
        return "Saved: $where"
    }

    private fun finishMic(): String {
        val rec = mic
        mic = null
        val f = micFile
        try {
            rec?.stop()
        } catch (e: Exception) {
            try { rec?.release() } catch (_: Exception) {}
            f?.delete()
            return "Recording was too short, not saved"
        }
        try { rec?.release() } catch (_: Exception) {}
        if (f == null) return "Nothing recorded"
        val where = Saver.save(context, f, "22Shruti_" + stamp() + ".m4a", "audio/mp4", false)
        f.delete()
        return "Saved: $where"
    }

    private fun finishVideo(file: File?, inside: Boolean): String {
        engine.tee = null
        val t = tee
        tee = null
        val pcm = teeFile
        if (file == null || !file.exists()) {
            try { t?.finish() } catch (_: Exception) {}
            return "Screen recording failed"
        }
        val name = "22Shruti_" + stamp() + ".mp4"
        if (inside && t != null && pcm != null) {
            t.finish()
            val muxed = File(context.cacheDir, "muxed_" + System.currentTimeMillis() + ".mp4")
            val ok = try { Mux.addAudio(file, pcm, engine.sampleRate, muxed); true } catch (e: Exception) { false }
            val finalFile = if (ok) muxed else file
            val where = Saver.save(context, finalFile, name, "video/mp4", true)
            file.delete()
            muxed.delete()
            pcm.delete()
            return if (ok) "Saved video: $where" else "Saved video (without app sound): $where"
        }
        val where = Saver.save(context, file, name, "video/mp4", true)
        file.delete()
        return "Saved video: $where"
    }
}
