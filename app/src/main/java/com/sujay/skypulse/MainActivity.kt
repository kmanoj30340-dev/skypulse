package com.sujay.skypulse

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.widget.*
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat

class MainActivity : AppCompatActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val prefs = getSharedPreferences("skypulse_prefs", Context.MODE_PRIVATE)

        val root = ScrollView(this).apply {
            setBackgroundColor(Color.parseColor("#0B0F19"))
        }
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(56, 96, 56, 72)
        }

        val title = TextView(this).apply {
            text = "⚡ SkyPulse"
            textSize = 28f
            setTextColor(Color.parseColor("#00E5FF"))
            setPadding(0, 0, 0, 8)
        }
        val sub = TextView(this).apply {
            text = "Skydive-Style Instant Screen Control (Hybrid Groq + Gemini)"
            textSize = 13f
            setTextColor(Color.parseColor("#9AA4B2"))
            setPadding(0, 0, 0, 44)
        }

        val groqInput = makeInput("Groq API Key (gsk_...)", prefs.getString("groq_key", "") ?: "")
        val geminiInput = makeInput("Gemini API Key (optional, AIza...)", prefs.getString("gemini_key", "") ?: "")

        val saveBtn = makeBtn("💾 Save API Keys", "#1E293B", "#FFFFFF") {
            prefs.edit()
                .putString("groq_key", groqInput.text.toString().trim())
                .putString("gemini_key", geminiInput.text.toString().trim())
                .apply()
            Toast.makeText(this, "Keys Saved!", Toast.LENGTH_SHORT).show()
        }

        val micPermBtn = makeBtn("1. Allow Microphone", "#1E293B", "#00FF9D") {
            ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.RECORD_AUDIO), 10)
        }

        val overlayPermBtn = makeBtn("2. Allow Floating Overlay", "#1E293B", "#00E5FF") {
            if (!Settings.canDrawOverlays(this)) {
                startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
            } else {
                Toast.makeText(this, "Overlay Already Allowed!", Toast.LENGTH_SHORT).show()
            }
        }

        val accPermBtn = makeBtn("3. Enable Accessibility (SkyPulse)", "#1E293B", "#FFD166") {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }

        val launchBtn = makeBtn("🚀 LAUNCH SKYPULSE BAR", "#00E5FF", "#0B0F19") {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                Toast.makeText(this, "Pehle Mic allow karo!", Toast.LENGTH_SHORT).show()
                return@makeBtn
            }
            if (!Settings.canDrawOverlays(this)) {
                Toast.makeText(this, "Pehle Floating Overlay allow karo!", Toast.LENGTH_SHORT).show()
                return@makeBtn
            }
            ContextCompat.startForegroundService(this, Intent(this, FloatingSkyService::class.java))
            moveTaskToBack(true)
        }

        listOf(title, sub, groqInput, geminiInput, saveBtn, micPermBtn, overlayPermBtn, accPermBtn, launchBtn)
            .forEach { box.addView(it) }

        root.addView(box)
        setContentView(root)
    }

    private fun makeInput(hintText: String, initial: String): EditText {
        return EditText(this).apply {
            hint = hintText
            setText(initial)
            setTextColor(Color.WHITE)
            setHintTextColor(Color.parseColor("#64748B"))
            setPadding(34, 28, 34, 28)
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#131B2E"))
                cornerRadius = 24f
                setStroke(2, Color.parseColor("#24324E"))
            }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(0, 0, 0, 24) }
        }
    }

    private fun makeBtn(label: String, bgHex: String, txtHex: String, onClick: () -> Unit): Button {
        return Button(this).apply {
            text = label
            isAllCaps = false
            textSize = 15f
            gravity = Gravity.CENTER
            setTextColor(Color.parseColor(txtHex))
            setPadding(24, 28, 24, 28)
            background = GradientDrawable().apply {
                setColor(Color.parseColor(bgHex))
                cornerRadius = 28f
            }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(0, 0, 0, 22) }
            setOnClickListener { onClick() }
        }
    }
}
