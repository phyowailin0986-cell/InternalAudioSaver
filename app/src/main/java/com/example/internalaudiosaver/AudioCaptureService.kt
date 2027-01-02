package com.example.internalaudiosaver

import android.annotation.SuppressLint
import android.app.Activity
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.ContentValues
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioPlaybackCaptureConfiguration
import android.media.AudioRecord
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Environment
import android.os.IBinder
import android.provider.MediaStore
import androidx.core.app.NotificationCompat
import java.io.ByteArrayOutputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.concurrent.thread
import kotlin.math.abs

class AudioCaptureService : Service() {
    private var mediaProjection: MediaProjection? = null
    private var audioRecord: AudioRecord? = null
    @Volatile private var isRecording = false
    @Volatile private var pendingFileName: String? = null
    @Volatile private var pendingBpm = 80
    @Volatile private var pendingChords = ""
    private val sampleRate = 44100

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent == null) return START_NOT_STICKY
        when (intent.action) {
            ACTION_START -> {
                pendingFileName = intent.getStringExtra(EXTRA_FILE_NAME)
                pendingBpm = intent.getIntExtra(EXTRA_BPM, 80)
                pendingChords = intent.getStringExtra(EXTRA_CHORDS).orEmpty()
                val resultCode = intent.getIntExtra(EXTRA_RESULT_CODE, Activity.RESULT_CANCELED)
                val data = if (Build.VERSION.SDK_INT >= 33) {
                    intent.getParcelableExtra(EXTRA_RESULT_DATA, Intent::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableExtra<Intent>(EXTRA_RESULT_DATA)
                }
                if (resultCode == Activity.RESULT_OK && data != null) {
                    startAsForeground()
                    val manager = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
                    mediaProjection = manager.getMediaProjection(resultCode, data)
                    mediaProjection?.let { startCapture(it) }
                }
            }
            ACTION_STOP -> {
                intent.getStringExtra(EXTRA_FILE_NAME)?.let {
                    if (it.isNotBlank()) pendingFileName = it
                }
                stopCapture()
            }
        }
        return START_NOT_STICKY
    }

    private fun startAsForeground() {
        val channelId = "audio_capture_channel"
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(channelId, "Audio Capture", NotificationManager.IMPORTANCE_LOW)
        )
        val notification = NotificationCompat.Builder(this, channelId)
            .setContentTitle("အတွင်းသံ ဖမ်းယူနေပါသည်")
            .setContentText("ရပ်ရန် အက်ပ်ထဲပြန်ဝင်ပြီး Stop နှိပ်ပါ")
            .setSmallIcon(R.drawable.ic_launcher)
            .build()
        startForeground(101, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
    }

    @SuppressLint("MissingPermission")
    private fun startCapture(projection: MediaProjection) {
        val config = AudioPlaybackCaptureConfiguration.Builder(projection)
            .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
            .build()
        val format = AudioFormat.Builder()
            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
            .setSampleRate(sampleRate)
            .setChannelMask(AudioFormat.CHANNEL_IN_STEREO)
            .build()
        val minBuffer = AudioRecord.getMinBufferSize(
            sampleRate, AudioFormat.CHANNEL_IN_STEREO, AudioFormat.ENCODING_PCM_16BIT
        )
        audioRecord = AudioRecord.Builder()
            .setAudioFormat(format)
            .setBufferSizeInBytes(minBuffer * 2)
            .setAudioPlaybackCaptureConfig(config)
            .build()
        val pcm = ByteArrayOutputStream()
        isRecording = true
        audioRecord?.startRecording()
        thread(start = true) {
            val buffer = ByteArray(minBuffer)
            while (isRecording) {
                val read = audioRecord?.read(buffer, 0, buffer.size) ?: 0
                if (read > 0) pcm.write(buffer, 0, read)
            }
            val processed = AudioProcessor.enhanceAndMix(
                trimSilence(pcm.toByteArray()), sampleRate, pendingBpm, pendingChords, 0.5f
            )
            saveWavToMusic(processed)
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
    }

    private fun stopCapture() {
        isRecording = false
        try { audioRecord?.stop() } catch (e: Exception) {}
        audioRecord?.release()
        audioRecord = null
        mediaProjection?.stop()
        mediaProjection = null
    }

    private fun trimSilence(bytes: ByteArray): ByteArray {
        val frameSize = 4
        val frames = bytes.size / frameSize
        if (frames == 0) return bytes
        val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        var first = -1
        var last = -1
        for (i in 0 until frames) {
            val o = i * frameSize
            if (abs(buf.getShort(o).toInt()) > 320 || abs(buf.getShort(o + 2).toInt()) > 320) {
                if (first == -1) first = i
                last = i
            }
        }
        if (first == -1 || last <= first) return bytes
        val pad = (sampleRate * 0.15).toInt()
        val start = (first - pad).coerceAtLeast(0)
        val end = (last + pad).coerceAtMost(frames - 1)
        return bytes.copyOfRange(start * frameSize, (end + 1) * frameSize)
    }

    private fun fileName(): String {
        val cleaned = pendingFileName?.trim().orEmpty()
            .replace(Regex("[\\\\/:*?\"<>|]"), "_").trim()
        val base = cleaned.ifEmpty { "captured_${System.currentTimeMillis()}" }
        return if (base.endsWith(".wav", true)) base else "$base.wav"
    }

    private fun saveWavToMusic(pcm: ByteArray) {
        val values = ContentValues().apply {
            put(MediaStore.Audio.Media.DISPLAY_NAME, fileName())
            put(MediaStore.Audio.Media.MIME_TYPE, "audio/wav")
            put(MediaStore.Audio.Media.RELATIVE_PATH, Environment.DIRECTORY_MUSIC)
        }
        val uri = contentResolver.insert(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, values) ?: return
        contentResolver.openOutputStream(uri)?.use { out ->
            writeWavHeader(out, pcm.size)
            out.write(pcm)
        }
    }

    private fun writeWavHeader(out: OutputStream, dataSize: Int) {
        val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
        header.put("RIFF".toByteArray())
        header.putInt(36 + dataSize)
        header.put("WAVE".toByteArray())
        header.put("fmt ".toByteArray())
        header.putInt(16)
        header.putShort(1)
        header.putShort(2)
        header.putInt(sampleRate)
        header.putInt(sampleRate * 4)
        header.putShort(4)
        header.putShort(16)
        header.put("data".toByteArray())
        header.putInt(dataSize)
        out.write(header.array())
    }

    companion object {
        const val ACTION_START = "com.example.internalaudiosaver.START"
        const val ACTION_STOP = "com.example.internalaudiosaver.STOP"
        const val EXTRA_RESULT_CODE = "result_code"
        const val EXTRA_RESULT_DATA = "result_data"
        const val EXTRA_FILE_NAME = "file_name"
        const val EXTRA_BPM = "bpm"
        const val EXTRA_CHORDS = "chords"
    }
}