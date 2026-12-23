package com.sujay.skypulse

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Path
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.util.Base64
import android.view.Display
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import java.io.ByteArrayOutputStream

class SkyAccessibilityService : AccessibilityService() {

    companion object {
        @Volatile
        var instance: SkyAccessibilityService? = null

        @Volatile
        var overlay: SkyCanvasOverlay? = null
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}
    override fun onInterrupt() {}

    override fun onDestroy() {
        instance = null
        super.onDestroy()
    }

    fun getScreenMetrics(): Pair<Int, Int> {
        val dm = resources.displayMetrics
        return Pair(dm.widthPixels, dm.heightPixels)
    }

    // Silent Live Pixel Vision (Android 11+ / ColorOS 17 native — zero popup!)
    suspend fun captureScreenBase64(): String? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null
        val deferred = CompletableDeferred<String?>()
        try {
            takeScreenshot(
                Display.DEFAULT_DISPLAY,
                mainExecutor,
                object : TakeScreenshotCallback {
                    override fun onSuccess(screenshot: ScreenshotResult) {
                        try {
                            val hw = Bitmap.wrapHardwareBuffer(screenshot.hardwareBuffer, screenshot.colorSpace)
                            val sw = hw?.copy(Bitmap.Config.ARGB_8888, false)
                            screenshot.hardwareBuffer.close()
                            if (sw == null) {
                                deferred.complete(null)
                                return
                            }
                            val targetW = 360
                            val targetH = (sw.height * targetW / sw.width.coerceAtLeast(1)).coerceAtLeast(1)
                            val scaled = Bitmap.createScaledBitmap(sw, targetW, targetH, true)
                            sw.recycle()
                            val baos = ByteArrayOutputStream()
                            scaled.compress(Bitmap.CompressFormat.JPEG, 55, baos)
                            scaled.recycle()
                            deferred.complete(Base64.encodeToString(baos.toByteArray(), Base64.NO_WRAP))
                        } catch (_: Exception) {
                            deferred.complete(null)
                        }
                    }

                    override fun onFailure(errorCode: Int) {
                        deferred.complete(null)
                    }
                }
            )
        } catch (_: Exception) {
            deferred.complete(null)
        }
        return withTimeoutOrNull(1800) { deferred.await() }
    }

    fun captureScreenMap(): String {
        val root = rootInActiveWindow ?: return "NO_SCREEN"
        val (w, h) = getScreenMetrics()
        val pkg = root.packageName?.toString() ?: "unknown"
        val sb = StringBuilder("APP: $pkg | SCREEN: ${w}x${h}\n")
        val items = mutableListOf<String>()

        fun walk(node: AccessibilityNodeInfo?, depth: Int) {
            if (node == null || items.size >= 95) return
            val text = node.text?.toString()?.trim()?.replace("\n", " ") ?: ""
            val desc = node.contentDescription?.toString()?.trim()?.replace("\n", " ") ?: ""
            val resId = node.viewIdResourceName?.substringAfterLast("/") ?: ""
            val editable = node.isEditable
            val clickable = node.isClickable

            if (text.isNotEmpty() || desc.isNotEmpty() || editable || (clickable && resId.isNotEmpty())) {
                val r = Rect()
                node.getBoundsInScreen(r)
                if (r.width() > 5 && r.height() > 5 && r.top >= 0 && r.bottom <= h + 50) {
                    val cx = (r.left + r.right) / 2
                    val cy = (r.top + r.bottom) / 2
                    val tags = buildList {
                        if (editable) add("INPUT")
                        if (clickable) add("CLICK")
                        if (desc.contains("verified", true) || resId.contains("verified", true)) add("BLUE_TICK")
                        if (desc.contains("send", true) || resId.contains("send", true)) add("SEND_BTN")
                    }.joinToString(",")
                    val label = listOf(text, desc).filter { it.isNotEmpty() }.distinct().joinToString(" | ").take(65)
                    val idPart = if (resId.isNotEmpty()) " #$resId" else ""
                    items.add("${items.size + 1}. [$tags] \"$label\"$idPart @($cx,$cy)")
                }
            }
            for (i in 0 until node.childCount) {
                walk(node.getChild(i), depth + 1)
            }
        }

        walk(root, 0)
        items.forEach { sb.append(it).append('\n') }
        return sb.toString()
    }

    fun tap(x: Int, y: Int, label: String = "") {
        overlay?.showTapCursor(x, y, label)
        val path = Path().apply { moveTo(x.toFloat(), y.toFloat()) }
        val stroke = GestureDescription.StrokeDescription(path, 0, 35)
        dispatchGesture(GestureDescription.Builder().addStroke(stroke).build(), null, null)
    }

    fun swipe(direction: String) {
        val (w, h) = getScreenMetrics()
        val cx = w / 2f
        val (y1, y2) = when (direction.lowercase()) {
            "down" -> Pair(h * 0.25f, h * 0.78f)
            else -> Pair(h * 0.78f, h * 0.22f)
        }
        val path = Path().apply {
            moveTo(cx, y1)
            lineTo(cx, y2)
        }
        val stroke = GestureDescription.StrokeDescription(path, 0, 160)
        dispatchGesture(GestureDescription.Builder().addStroke(stroke).build(), null, null)
    }

    fun typeText(text: String, submit: Boolean = false): Boolean {
        val root = rootInActiveWindow ?: return false
        var target: AccessibilityNodeInfo? = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)

        if (target == null || !target.isEditable) {
            fun findEditable(n: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
                if (n == null) return null
                if (n.isEditable && n.isVisibleToUser) return n
                for (i in 0 until n.childCount) {
                    val f = findEditable(n.getChild(i))
                    if (f != null) return f
                }
                return null
            }
            target = findEditable(root)
        }

        if (target != null) {
            target.performAction(AccessibilityNodeInfo.ACTION_CLICK)
            target.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
            val args = Bundle().apply {
                putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
            }
            target.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
            if (submit && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                target.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id)
            }
            return true
        }
        return false
    }

    fun tapSendButton(): Boolean {
        val root = rootInActiveWindow ?: return false
        fun findSend(n: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
            if (n == null) return null
            val desc = n.contentDescription?.toString()?.lowercase() ?: ""
            val resId = n.viewIdResourceName?.lowercase() ?: ""
            if (n.isVisibleToUser && (desc == "send" || desc.contains("send") || resId.endsWith("/send"))) {
                return n
            }
            for (i in 0 until n.childCount) {
                val f = findSend(n.getChild(i))
                if (f != null) return f
            }
            return null
        }
        val btn = findSend(root) ?: return false
        val r = Rect()
        btn.getBoundsInScreen(r)
        tap((r.left + r.right) / 2, (r.top + r.bottom) / 2, "Send")
        return true
    }

    fun pressHome() = performGlobalAction(GLOBAL_ACTION_HOME)
    fun pressBack() = performGlobalAction(GLOBAL_ACTION_BACK)

    fun openApp(nameOrPkg: String): Boolean {
        val key = nameOrPkg.lowercase().trim()
        val map = mapOf(
            "instagram" to listOf("com.instagram.android"),
            "insta" to listOf("com.instagram.android"),
            "whatsapp" to listOf("com.whatsapp", "com.whatsapp.w4b"),
            "youtube" to listOf("app.morphe.android.youtube", "com.google.android.youtube"),
            "ytmusic" to listOf("com.google.android.apps.youtube.music"),
            "youtube music" to listOf("com.google.android.apps.youtube.music"),
            "chrome" to listOf("com.android.chrome"),
            "google" to listOf("com.google.android.googlequicksearchbox"),
            "telegram" to listOf("org.telegram.messenger"),
            "maps" to listOf("com.google.android.apps.maps"),
            "settings" to listOf("com.android.settings"),
            "camera" to listOf("com.oplus.camera", "com.android.camera"),
            "freefire" to listOf("com.garena.game.ffi", "com.dts.freefiremax"),
            "playstore" to listOf("com.android.vending")
        )
        val candidates = map[key] ?: listOf(nameOrPkg)
        for (pkg in candidates) {
            val intent = packageManager.getLaunchIntentForPackage(pkg)
            if (intent != null) {
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                startActivity(intent)
                return true
            }
        }
        return false
    }
}
