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

        val root = ScrollView(this).apply { setBackgroundColor(Color.parseColor("#0B0F19")) }
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(52, 84, 52, 64)
        }

        val title = TextView(this).apply {
            text = "⚡ SkyPulse v2"
            textSize = 27f
            setTextColor(Color.parseColor("#00E5FF"))
            setPadding(0, 0, 0, 6)
        }
        val sub = TextView(this).apply {
            text = "Triple-Engine Skydive (Gemini Vision + Groq + APInex)"
            textSize = 13f
            setTextColor(Color.parseColor("#9AA4B2"))
            setPadding(0, 0, 0, 36)
        }

        val geminiInput = makeInput("Gemini API Key (AIza... — Live Vision)", prefs.getString("gemini_key", "") ?: "")
        val groqInput = makeInput("Groq API Key (gsk_... — Fast Backup)", prefs.getString("groq_key", "") ?: "")
        val apinexInput = makeInput("APInex API Key (sk-apx... — Free Backup)", prefs.getString("apinex_key", "") ?: "")

        val saveBtn = makeBtn("💾 Save API Keys", "#1E293B", "#FFFFFF") {
            prefs.edit()
                .putString("gemini_key", geminiInput.text.toString().trim())
                .putString("groq_key", groqInput.text.toString().trim())
                .putString("apinex_key", apinexInput.text.toString().trim())
                .apply()
            Toast.makeText(this, "All Keys Saved!", Toast.LENGTH_SHORT).show()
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

        listOf(title, sub, geminiInput, groqInput, apinexInput, saveBtn, micPermBtn, overlayPermBtn, accPermBtn, launchBtn)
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
            setPadding(30, 24, 30, 24)
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#131B2E"))
                cornerRadius = 22f
                setStroke(2, Color.parseColor("#24324E"))
            }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(0, 0, 0, 18) }
        }
    }

    private fun makeBtn(label: String, bgHex: String, txtHex: String, onClick: () -> Unit): Button {
        return Button(this).apply {
            text = label
            isAllCaps = false
            textSize = 15f
            gravity = Gravity.CENTER
            setTextColor(Color.parseColor(txtHex))
            setPadding(24, 24, 24, 24)
            background = GradientDrawable().apply {
                setColor(Color.parseColor(bgHex))
                cornerRadius = 26f
            }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(0, 0, 0, 18) }
            setOnClickListener { onClick() }
        }
    }
}
