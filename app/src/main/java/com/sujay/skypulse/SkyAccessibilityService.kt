package com.sujay.skypulse

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Intent
import android.graphics.Path
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

class SkyAccessibilityService : AccessibilityService() {

    companion object {
        @Volatile
        var instance: SkyAccessibilityService? = null
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // Live tree is queried on-demand in ~20ms for zero background lag
    }

    override fun onInterrupt() {}

    override fun onDestroy() {
        instance = null
        super.onDestroy()
    }

    fun getScreenMetrics(): Pair<Int, Int> {
        val dm = resources.displayMetrics
        return Pair(dm.widthPixels, dm.heightPixels)
    }

    fun captureScreenMap(): String {
        val root = rootInActiveWindow ?: return "NO_SCREEN"
        val pkg = root.packageName?.toString() ?: "unknown"
        val sb = StringBuilder("APP: $pkg\n")
        val items = mutableListOf<String>()

        fun walk(node: AccessibilityNodeInfo?, depth: Int) {
            if (node == null || items.size >= 85) return
            val text = node.text?.toString()?.trim()?.replace("\n", " ") ?: ""
            val desc = node.contentDescription?.toString()?.trim()?.replace("\n", " ") ?: ""
            val resId = node.viewIdResourceName?.substringAfterLast("/") ?: ""
            val editable = node.isEditable
            val clickable = node.isClickable

            if (text.isNotEmpty() || desc.isNotEmpty() || editable || (clickable && resId.isNotEmpty())) {
                val r = Rect()
                node.getBoundsInScreen(r)
                if (r.width() > 5 && r.height() > 5 && r.top >= 0) {
                    val cx = (r.left + r.right) / 2
                    val cy = (r.top + r.bottom) / 2
                    val tags = buildList {
                        if (editable) add("INPUT")
                        if (clickable) add("CLICK")
                        if (desc.contains("verified", true) || resId.contains("verified", true)) add("BLUE_TICK")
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

    fun tap(x: Int, y: Int) {
        val path = Path().apply { moveTo(x.toFloat(), y.toFloat()) }
        val stroke = GestureDescription.StrokeDescription(path, 0, 35)
        dispatchGesture(GestureDescription.Builder().addStroke(stroke).build(), null, null)
    }

    fun swipe(direction: String) {
        val (w, h) = getScreenMetrics()
        val cx = w / 2f
        val (y1, y2) = when (direction.lowercase()) {
            "down" -> Pair(h * 0.25f, h * 0.78f)
            else -> Pair(h * 0.78f, h * 0.22f) // "up" = scroll down / next reel
        }
        val path = Path().apply {
            moveTo(cx, y1)
            lineTo(cx, y2)
        }
        val stroke = GestureDescription.StrokeDescription(path, 0, 170)
        dispatchGesture(GestureDescription.Builder().addStroke(stroke).build(), null, null)
    }

    fun typeText(text: String, submit: Boolean = true): Boolean {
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
