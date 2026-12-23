package com.sujay.skypulse

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.WindowManager

class SkyCanvasOverlay(private val context: Context) {

    private val wm = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val mainHandler = Handler(Looper.getMainLooper())
    private var view: DrawView? = null

    @Volatile private var cursorX = -1f
    @Volatile private var cursorY = -1f
    @Volatile private var circleX = -1f
    @Volatile private var circleY = -1f
    @Volatile private var circleLabel = ""

    fun attach() {
        mainHandler.post {
            if (view != null) return@post
            val v = DrawView(context)
            val params = WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                    WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT
            )
            try {
                wm.addView(v, params)
                view = v
            } catch (_: Exception) {}
        }
    }

    fun showTapCursor(x: Int, y: Int, label: String = "") {
        mainHandler.post {
            cursorX = x.toFloat()
            cursorY = y.toFloat()
            circleX = x.toFloat()
            circleY = y.toFloat()
            circleLabel = label
            view?.invalidate()
            mainHandler.removeCallbacks(clearRunnable)
            mainHandler.postDelayed(clearRunnable, 1300)
        }
    }

    fun showHighlight(x: Int, y: Int, label: String) {
        mainHandler.post {
            circleX = x.toFloat()
            circleY = y.toFloat()
            circleLabel = label
            view?.invalidate()
            mainHandler.removeCallbacks(clearRunnable)
            mainHandler.postDelayed(clearRunnable, 3500)
        }
    }

    fun clear() {
        mainHandler.post {
            cursorX = -1f; cursorY = -1f
            circleX = -1f; circleY = -1f
            circleLabel = ""
            view?.invalidate()
        }
    }

    private val clearRunnable = Runnable { clear() }

    fun detach() {
        mainHandler.post {
            view?.let { try { wm.removeView(it) } catch (_: Exception) {} }
            view = null
        }
    }

    private inner class DrawView(ctx: Context) : View(ctx) {
        private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#00E5FF")
            style = Paint.Style.STROKE
            strokeWidth = 7f
        }
        private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#4400E5FF")
            style = Paint.Style.FILL
        }
        private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#00FF9D")
            style = Paint.Style.FILL
        }
        private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#DD0B0F19")
            style = Paint.Style.FILL
        }
        private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 34f
            isFakeBoldText = true
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            if (circleX >= 0 && circleY >= 0) {
                canvas.drawCircle(circleX, circleY, 54f, glowPaint)
                canvas.drawCircle(circleX, circleY, 54f, ringPaint)
                if (cursorX >= 0 && cursorY >= 0) {
                    canvas.drawCircle(cursorX, cursorY, 12f, dotPaint)
                }
                if (circleLabel.isNotBlank()) {
                    val tw = textPaint.measureText(circleLabel)
                    val bx = (circleX - tw / 2f).coerceIn(24f, width - tw - 48f)
                    val by = (circleY - 76f).coerceAtLeast(120f)
                    canvas.drawRoundRect(bx - 16f, by - 40f, bx + tw + 16f, by + 12f, 18f, 18f, bgPaint)
                    canvas.drawText(circleLabel, bx, by - 4f, textPaint)
                }
            }
        }
    }
}
