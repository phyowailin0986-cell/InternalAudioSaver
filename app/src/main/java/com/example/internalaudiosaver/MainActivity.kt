package com.example.internalaudiosaver

import android.Manifest
import android.content.Intent
import android.media.projection.MediaProjectionManager
import android.os.Bundle
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat

class MainActivity : AppCompatActivity() {

    private lateinit var projectionManager: MediaProjectionManager
    private lateinit var songNameInput: EditText

    private val captureLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == RESULT_OK && result.data != null) {
            val serviceIntent = Intent(this, AudioCaptureService::class.java).apply {
                action = AudioCaptureService.ACTION_START
                putExtra(AudioCaptureService.EXTRA_RESULT_CODE, result.resultCode)
                putExtra(AudioCaptureService.EXTRA_RESULT_DATA, result.data)
                putExtra(AudioCaptureService.EXTRA_FILE_NAME, songNameInput.text.toString())
            }
            ContextCompat.startForegroundService(this, serviceIntent)
        }
    }

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        captureLauncher.launch(projectionManager.createScreenCaptureIntent())
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        projectionManager = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager

        val title = TextView(this).apply {
            text = "သီချင်းနာမည် (မထည့်လည်းရသည်)"
            textSize = 15f
            setPadding(0, 0, 0, 16)
        }

        songNameInput = EditText(this).apply {
            hint = "ဥပမာ - My Guitar Song"
            setSingleLine(true)
        }

        val startBtn = Button(this).apply {
            text = "Start Recording"
            setOnClickListener {
                permissionLauncher.launch(
                    arrayOf(
                        Manifest.permission.RECORD_AUDIO,
                        Manifest.permission.POST_NOTIFICATIONS
                    )
                )
            }
        }

        val stopBtn = Button(this).apply {
            text = "Stop & Save WAV (Auto Trim)"
            setOnClickListener {
                val stopIntent = Intent(this@MainActivity, AudioCaptureService::class.java).apply {
                    action = AudioCaptureService.ACTION_STOP
                    putExtra(AudioCaptureService.EXTRA_FILE_NAME, songNameInput.text.toString())
                }
                startService(stopIntent)
            }
        }

        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 96, 48, 48)
            addView(title)
            addView(songNameInput)
            addView(startBtn)
            addView(stopBtn)
        }
        setContentView(layout)
    }
}
