package com.example.internalaudiosaver

import android.Manifest
import android.content.Intent
import android.media.projection.MediaProjectionManager
import android.os.Bundle
import android.text.InputType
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
    private lateinit var bpmInput: EditText
    private lateinit var chordsInput: EditText

    private val captureLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == RESULT_OK && result.data != null) {
            val serviceIntent = Intent(this, AudioCaptureService::class.java).apply {
                action = AudioCaptureService.ACTION_START
                putExtra(AudioCaptureService.EXTRA_RESULT_CODE, result.resultCode)
                putExtra(AudioCaptureService.EXTRA_RESULT_DATA, result.data)
                putExtra(AudioCaptureService.EXTRA_FILE_NAME, songNameInput.text.toString())
                putExtra(AudioCaptureService.EXTRA_BPM, bpmInput.text.toString().toIntOrNull() ?: 80)
                putExtra(AudioCaptureService.EXTRA_CHORDS, chordsInput.text.toString())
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

        fun label(text: String) = TextView(this).apply {
            this.text = text
            textSize = 15f
            setPadding(0, 24, 0, 8)
        }

        songNameInput = EditText(this).apply {
            hint = "ဥပမာ - My Guitar Song"
            setSingleLine(true)
        }
        bpmInput = EditText(this).apply {
            hint = "BPM ဥပမာ 80"
            setText("80")
            inputType = InputType.TYPE_CLASS_NUMBER
            setSingleLine(true)
        }
        chordsInput = EditText(this).apply {
            hint = "Chord ဥပမာ G C D Em (မထည့်ရင် တီးလုံးမပါ)"
            setText("G C D Em")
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
            text = "Stop & Save WAV (Enhance + Backing)"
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
            setPadding(48, 48, 48, 48)
            addView(label("သီချင်းနာမည် (မထည့်လည်းရသည်)"))
            addView(songNameInput)
            addView(label("Tempo (BPM)"))
            addView(bpmInput)
            addView(label("Chords (တစ်ခန်းကို Chord တစ်ခု)"))
            addView(chordsInput)
            addView(startBtn)
            addView(stopBtn)
        }
        setContentView(layout)
    }
}