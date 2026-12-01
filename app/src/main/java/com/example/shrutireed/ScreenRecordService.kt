package com.example.shrutireed

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.MediaRecorder
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import java.io.File

/** Foreground service that records the screen (video only, or video + microphone). */
class ScreenRecordService : Service() {
    private var projection: MediaProjection? = null
    private var display: VirtualDisplay? = null
    private var recorder: MediaRecorder? = null
    private var outFile: File? = null
    private var recording = false
    private val main = Handler(Looper.getMainLooper())

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val action = intent?.action
        if (action == ACTION_START && intent != null) {
            startRecording(intent)
        } else if (action == ACTION_STOP) {
            stopRecording()
        } else {
            stopSelf()
        }
        return START_NOT_STICKY
    }

    private fun showForeground() {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL, "Screen recording", NotificationManager.IMPORTANCE_LOW)
        )
        val n = Notification.Builder(this, CHANNEL)
            .setContentTitle("22 Shruti Harmonium & Keys")
            .setContentText("Recording the screen")
            .setSmallIcon(android.R.drawable.ic_media_play)
            .build()
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
        } else {
            startForeground(NOTIF_ID, n)
        }
    }

    private fun startRecording(intent: Intent) {
        showForeground()
        try {
            val code = intent.getIntExtra("code", 0)
            val data = intent.getParcelableExtra<Intent>("data") ?: throw IllegalStateException("no permission data")
            val w = intent.getIntExtra("w", 1280)
            val h = intent.getIntExtra("h", 720)
            val dpi = intent.getIntExtra("dpi", 320)
            val mic = intent.getBooleanExtra("mic", false)

            val mpm = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            val proj = mpm.getMediaProjection(code, data)
            projection = proj
            proj.registerCallback(object : MediaProjection.Callback() {
                override fun onStop() {
                    stopRecording()
                }
            }, main)

            val file = File(cacheDir, "screen_" + System.currentTimeMillis() + ".mp4")
            val rec: MediaRecorder = if (Build.VERSION.SDK_INT >= 31) MediaRecorder(this) else MediaRecorder()
            if (mic) rec.setAudioSource(MediaRecorder.AudioSource.MIC)
            rec.setVideoSource(MediaRecorder.VideoSource.SURFACE)
            rec.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            rec.setOutputFile(file.absolutePath)
            rec.setVideoEncoder(MediaRecorder.VideoEncoder.H264)
            if (mic) {
                rec.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
                rec.setAudioEncodingBitRate(128000)
                rec.setAudioSamplingRate(44100)
            }
            rec.setVideoSize(w, h)
            rec.setVideoFrameRate(30)
            rec.setVideoEncodingBitRate(6000000)
            rec.prepare()
            recorder = rec
            outFile = file
            display = proj.createVirtualDisplay(
                "shruti-rec", w, h, dpi,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, rec.surface, null, null
            )
            rec.start()
            recording = true
            main.post { onStarted?.invoke() }
        } catch (e: Exception) {
            cleanup()
            val msg = e.message ?: "unknown error"
            main.post { onError?.invoke(msg) }
            stopSelf()
        }
    }

    private fun cleanup() {
        try { recorder?.release() } catch (_: Exception) {}
        try { display?.release() } catch (_: Exception) {}
        try { projection?.stop() } catch (_: Exception) {}
        recorder = null
        display = null
        projection = null
        stopForeground(true)
    }

    private fun stopRecording() {
        if (!recording) {
            stopSelf()
            return
        }
        recording = false
        var ok = true
        try { recorder?.stop() } catch (e: Exception) { ok = false }
        try { recorder?.release() } catch (_: Exception) {}
        try { display?.release() } catch (_: Exception) {}
        try { projection?.stop() } catch (_: Exception) {}
        recorder = null
        display = null
        projection = null
        val f = outFile
        stopForeground(true)
        stopSelf()
        main.post { onFinished?.invoke(if (ok) f else null) }
    }

    companion object {
        const val ACTION_START = "com.example.shrutireed.START_SCREEN"
        const val ACTION_STOP = "com.example.shrutireed.STOP_SCREEN"
        private const val CHANNEL = "screen_rec"
        private const val NOTIF_ID = 77

        @Volatile var onStarted: (() -> Unit)? = null
        @Volatile var onError: ((String) -> Unit)? = null
        @Volatile var onFinished: ((File?) -> Unit)? = null
    }
}
