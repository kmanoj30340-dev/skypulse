package com.sujay.skypulse

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.app.NotificationCompat

class FloatingSkyService : Service() {

    private lateinit var wm: WindowManager
    private var pillView: LinearLayout? = null
    private lateinit var statusTv: TextView
    private lateinit var micBtn: TextView
    private lateinit var brain: SkyBrain

    private var recognizer: SpeechRecognizer? = null
    private val mainHandler = Handler(Looper.getMainLooper())
    private var isListening = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        startSilentForeground()

        brain = SkyBrain(this) { status ->
            mainHandler.post {
                if (::statusTv.isInitialized) statusTv.text = status
            }
        }

        wm = getSystemService(WINDOW_SERVICE) as WindowManager
        setupFloatingPill()
        initSpeech()
        startListeningLoop()
    }

    private fun startSilentForeground() {
        val chId = "skypulse_channel"
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(chId, "SkyPulse Live", NotificationManager.IMPORTANCE_LOW)
        )
        val notif = NotificationCompat.Builder(this, chId)
            .setContentTitle("SkyPulse Active")
            .setContentText("Floating Skydive bar running")
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setOngoing(true)
            .build()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            startForeground(101, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
        } else {
            startForeground(101, notif)
        }
    }

    private fun setupFloatingPill() {
        val pill = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(28, 16, 24, 16)
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#E610141E"))
                cornerRadius = 90f
                setStroke(3, Color.parseColor("#00E5FF"))
            }
            elevation = 16f
        }

        micBtn = TextView(this).apply {
            text = "●"
            textSize = 16f
            setTextColor(Color.parseColor("#00FF9D"))
            setPadding(4, 0, 16, 0)
            setOnClickListener {
                if (isListening) stopListeningLoop() else startListeningLoop()
            }
        }

        statusTv = TextView(this).apply {
            text = "● Listening..."
            textSize = 13f
            setTextColor(Color.WHITE)
            maxLines = 1
            setPadding(0, 0, 20, 0)
        }

        val stopBtn = TextView(this).apply {
            text = "■"
            textSize = 14f
            setTextColor(Color.parseColor("#FF5252"))
            setPadding(12, 0, 14, 0)
            setOnClickListener { brain.cancelAll() }
        }

        val closeBtn = TextView(this).apply {
            text = "✕"
            textSize = 14f
            setTextColor(Color.parseColor("#9AA4B2"))
            setPadding(10, 0, 6, 0)
            setOnClickListener { stopSelf() }
        }

        pill.addView(micBtn)
        pill.addView(statusTv)
        pill.addView(stopBtn)
        pill.addView(closeBtn)

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            y = 110
        }

        // Smooth drag anywhere on screen
        pill.setOnTouchListener(object : View.OnTouchListener {
            var initX = 0; var initY = 0; var touchX = 0f; var touchY = 0f
            override fun onTouch(v: View, e: MotionEvent): Boolean {
                when (e.action) {
                    MotionEvent.ACTION_DOWN -> {
                        initX = params.x; initY = params.y
                        touchX = e.rawX; touchY = e.rawY
                        return false
                    }
                    MotionEvent.ACTION_MOVE -> {
                        params.x = initX + (e.rawX - touchX).toInt()
                        params.y = initY + (e.rawY - touchY).toInt()
                        wm.updateViewLayout(pill, params)
                        return true
                    }
                }
                return false
            }
        })

        wm.addView(pill, params)
        pillView = pill
    }

    private fun initSpeech() {
        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            statusTv.text = "⚠️ No Speech Engine"
            return
        }
        recognizer = SpeechRecognizer.createSpeechRecognizer(this).apply {
            setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) {
                    micBtn.setTextColor(Color.parseColor("#00FF9D"))
                }
                override fun onBeginningOfSpeech() {}
                override fun onRmsChanged(rmsdB: Float) {}
                override fun onBufferReceived(buffer: ByteArray?) {}
                override fun onEndOfSpeech() {}

                override fun onPartialResults(partial: Bundle?) {
                    val text = partial?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()
                    if (!text.isNullOrBlank()) {
                        brain.onPartialSpeech(text)
                    }
                }

                override fun onResults(results: Bundle?) {
                    val text = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()
                    if (!text.isNullOrBlank()) {
                        brain.executeCommand(text)
                    }
                    scheduleNextListen(220)
                }

                override fun onError(error: Int) {
                    scheduleNextListen(350)
                }

                override fun onEvent(eventType: Int, params: Bundle?) {}
            })
        }
    }

    private fun startListeningLoop() {
        isListening = true
        micBtn.setTextColor(Color.parseColor("#00FF9D"))
        statusTv.text = "● Listening..."
        scheduleNextListen(50)
    }

    private fun stopListeningLoop() {
        isListening = false
        mainHandler.removeCallbacksAndMessages(null)
        try { recognizer?.cancel() } catch (_: Exception) {}
        micBtn.setTextColor(Color.parseColor("#FF5252"))
        statusTv.text = "● Paused"
    }

    private fun scheduleNextListen(delayMs: Long) {
        if (!isListening) return
        mainHandler.removeCallbacksAndMessages(null)
        mainHandler.postDelayed({
            if (!isListening) return@postDelayed
            try {
                val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE, "en-IN")
                    putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                    putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
                }
                recognizer?.startListening(intent)
            } catch (_: Exception) {
                scheduleNextListen(800)
            }
        }, delayMs)
    }

    override fun onDestroy() {
        stopListeningLoop()
        brain.cancelAll()
        try { recognizer?.destroy() } catch (_: Exception) {}
        pillView?.let { try { wm.removeView(it) } catch (_: Exception) {} }
        super.onDestroy()
    }
}
