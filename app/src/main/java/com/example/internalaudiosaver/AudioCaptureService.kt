package com.example.internalaudiosaver

import android.annotation.SuppressLint
import android.app.Activity
import android.app.Notification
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
    private var recordThread: Thread? = null

    private val sampleRate = 44100
    private val channelCount = 2
    private val bitsPerSample = 16

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> {
                pendingFileName = intent.getStringExtra(EXTRA_FILE_NAME)
                val resultCode = intent.getIntExtra(EXTRA_RESULT_CODE, Activity.RESULT_CANCELED)
                val data = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableExtra(EXTRA_RESULT_DATA, Intent::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableExtra(EXTRA_RESULT_DATA)
                }
                if (resultCode == Activity.RESULT_OK && data != null) {
                    startAsForeground()
                    val mpManager = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
                    mediaProjection = mpManager.getMediaProjection(resultCode, data)
                    mediaProjection?.let { startPlaybackCapture(it) }
                }
            }
            ACTION_STOP -> {
                intent.getStringExtra(EXTRA_FILE_NAME)?.let { name ->
                    if (name.isNotBlank()) pendingFileName = name
                }
                stopPlaybackCapture()
                stopSelf()
            }
        }
        return START_NOT_STICKY
    }

    private fun startAsForeground() {
        val channelId = "audio_capture_channel"
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(channelId, "Audio Capture", NotificationManager.IMPORTANCE_LOW)
        )
        val notification: Notification = NotificationCompat.Builder(this, channelId)
            .setContentTitle("အတွင်းသံ ဖမ်းယူနေပါသည်")
            .setContentText("ရပ်ရန် အက်ပ်ထဲပြန်ဝင်ပြီး Stop နှိပ်ပါ")
            .setSmallIcon(R.drawable.ic_launcher)
            .build()

        startForeground(101, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
    }

    @SuppressLint("MissingPermission")
    private fun startPlaybackCapture(projection: MediaProjection) {
        val config = AudioPlaybackCaptureConfiguration.Builder(projection)
            .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
            .build()

        val audioFormat = AudioFormat.Builder()
            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
            .setSampleRate(sampleRate)
            .setChannelMask(AudioFormat.CHANNEL_IN_STEREO)
            .build()

        val minBuffer = AudioRecord.getMinBufferSize(
            sampleRate,
            AudioFormat.CHANNEL_IN_STEREO,
            AudioFormat.ENCODING_PCM_16BIT
        )

        audioRecord = AudioRecord.Builder()
            .setAudioFormat(audioFormat)
            .setBufferSizeInBytes(minBuffer * 2)
            .setAudioPlaybackCaptureConfig(config)
            .build()

        val pcmData = ByteArrayOutputStream()
        isRecording = true
        audioRecord?.startRecording()

        recordThread = thread(start = true) {
            val buffer = ByteArray(minBuffer)
            while (isRecording) {
                val read = audioRecord?.read(buffer, 0, buffer.size) ?: 0
                if (read > 0) {
                    pcmData.write(buffer, 0, read)
                }
            }
            val trimmed = trimSilence(pcmData.toByteArray())
            saveWavToMusic(trimmed)
        }
    }

    private fun stopPlaybackCapture() {
        isRecording = false
        recordThread?.join(2000)
        audioRecord?.stop()
        audioRecord?.release()
        audioRecord = null
        mediaProjection?.stop()
        mediaProjection = null
    }

    private fun trimSilence(pcmBytes: ByteArray): ByteArray {
        val frameSize = channelCount * (bitsPerSample / 8)
        val totalFrames = pcmBytes.size / frameSize
        if (totalFrames == 0) return pcmBytes

        val threshold = 320
        val paddingFrames = (sampleRate * 0.15).toInt()
        val buf = ByteBuffer.wrap(pcmBytes).order(ByteOrder.LITTLE_ENDIAN)

        var firstSound = -1
        var lastSound = -1

        for (frame in 0 until totalFrames) {
            val offset = frame * frameSize
            val left = abs(buf.getShort(offset).toInt())
            val right = abs(buf.getShort(offset + 2).toInt())
            if (left > threshold || right > threshold) {
                if (firstSound == -1) firstSound = frame
                lastSound = frame
            }
        }

        if (firstSound == -1 || lastSound <= firstSound) return pcmBytes

        val startFrame = (firstSound - paddingFrames).coerceAtLeast(0)
        val endFrame = (lastSound + paddingFrames).coerceAtMost(totalFrames - 1)
        val startByte = startFrame * frameSize
        val endByte = (endFrame + 1) * frameSize
        return pcmBytes.copyOfRange(startByte, endByte)
    }

    private fun buildSafeFileName(): String {
        val raw = pendingFileName?.trim().orEmpty()
        val cleaned = raw.replace(Regex("[\\\\/:*?\"<>|]"), "_").trim()
        val base = if (cleaned.isNotEmpty()) cleaned else "captured_${System.currentTimeMillis()}"
        return if (base.endsWith(".wav", ignoreCase = true)) base else "$base.wav"
    }

    private fun saveWavToMusic(pcmBytes: ByteArray) {
        val fileName = buildSafeFileName()
        val values = ContentValues().apply {
            put(MediaStore.Audio.Media.DISPLAY_NAME, fileName)
            put(MediaStore.Audio.Media.MIME_TYPE, "audio/wav")
            put(MediaStore.Audio.Media.RELATIVE_PATH, Environment.DIRECTORY_MUSIC)
        }
        val uri = contentResolver.insert(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, values) ?: return
        contentResolver.openOutputStream(uri)?.use { out ->
            writeWavHeader(out, pcmBytes.size.toLong())
            out.write(pcmBytes)
        }
    }

    private fun writeWavHeader(out: OutputStream, pcmLength: Long) {
        val totalDataLen = pcmLength + 36
        val byteRate = (sampleRate * channelCount * bitsPerSample / 8).toLong()
        val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)

        header.put("RIFF".toByteArray())
        header.putInt(totalDataLen.toInt())
        header.put("WAVE".toByteArray())
        header.put("fmt ".toByteArray())
        header.putInt(16)
        header.putShort(1)
        header.putShort(channelCount.toShort())
        header.putInt(sampleRate)
        header.putInt(byteRate.toInt())
        header.putShort((channelCount * bitsPerSample / 8).toShort())
        header.putShort(bitsPerSample.toShort())
        header.put("data".toByteArray())
        header.putInt(pcmLength.toInt())

        out.write(header.array())
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        const val ACTION_START = "ACTION_START"
        const val ACTION_STOP = "ACTION_STOP"
        const val EXTRA_RESULT_CODE = "EXTRA_RESULT_CODE"
        const val EXTRA_RESULT_DATA = "EXTRA_RESULT_DATA"
        const val EXTRA_FILE_NAME = "EXTRA_FILE_NAME"
    }
}
