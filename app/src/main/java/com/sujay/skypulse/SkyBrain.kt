package com.sujay.skypulse

import android.content.Context
import kotlinx.coroutines.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

class SkyBrain(private val context: Context, private val onStatus: (String) -> Unit) {

    private val client = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .build()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var activeJob: Job? = null

    @Volatile
    var armedApp: String? = null

    private val appKeywords = mapOf(
        "instagram" to listOf("instagram", "insta", "इंस्टाग्राम", "इंस्टा"),
        "whatsapp" to listOf("whatsapp", "व्हाट्सएप", "वाट्सएप"),
        "youtube" to listOf("youtube", "यूट्यूब"),
        "ytmusic" to listOf("youtube music", "yt music", "gaana", "गाना"),
        "chrome" to listOf("chrome", "क्रोम"),
        "google" to listOf("google", "गूगल"),
        "telegram" to listOf("telegram", "टेलीग्राम"),
        "maps" to listOf("maps", "मैप"),
        "settings" to listOf("settings", "सेटिंग"),
        "freefire" to listOf("free fire", "freefire", "फ्री फायर")
    )

    private val openWords = listOf("kholo", "khol", "open", "chalu", "launch", "खोलो", "खोल", "ओपन", "चालू")
    private val cancelWords = listOf("ruko", "stop", "cancel", "band", "रुको", "स्टॉप", "कैंसल")
    private val sendOnlyWords = listOf("message bhej do", "bhej do", "bhej de", "send karo", "send kar", "send message", "मैसेज भेज दो", "भेज दो", "भेज दे", "सेंड करो")

    fun cancelAll() {
        activeJob?.cancel()
        armedApp = null
        SkyAccessibilityService.overlay?.clear()
        onStatus("● Ready")
    }

    fun onPartialSpeech(partial: String) {
        val t = partial.lowercase().trim()
        if (t.isEmpty()) return
        if (cancelWords.any { t == it || t.startsWith("$it ") }) {
            cancelAll()
            return
        }
        val detected = detectApp(t)
        if (detected != null && openWords.none { t.contains(it) } && t.split(" ").size <= 3) {
            armedApp = detected
            onStatus("⚡ Armed: $detected")
        }
    }

    fun executeCommand(rawCmd: String) {
        val cmd = rawCmd.trim()
        if (cmd.isEmpty()) return
        val t = cmd.lowercase()
        val acc = SkyAccessibilityService.instance
        if (acc == null) {
            onStatus("⚠️ Enable Accessibility")
            return
        }

        // 1. Instant Stop
        if (cancelWords.any { t == it || t.startsWith("$it ") }) {
            cancelAll()
            return
        }

        // 2. Instant 0ms Send Button Reflex ("message bhej do" / "bhej de")
        if (sendOnlyWords.any { t == it || t.endsWith(it) } && t.split(" ").size <= 4) {
            if (acc.tapSendButton()) {
                onStatus("✓ Sent!")
                return
            }
        }

        // 3. Brain 1 — 0ms Local Reflexes
        val wordCount = t.split(Regex("\\s+")).size
        if (wordCount <= 3) {
            if (listOf("home", "होम").any { t.contains(it) }) {
                acc.pressHome(); onStatus("⚡ Home"); return
            }
            if (listOf("back", "peeche", "बैक", "पीछे").any { t.contains(it) }) {
                acc.pressBack(); onStatus("⚡ Back"); return
            }
            if (listOf("scroll", "next", "neeche", "नीचे", "अगला").any { t.contains(it) } && !t.contains("upar") && !t.contains("ऊपर")) {
                acc.swipe("up"); onStatus("⚡ Next"); return
            }
            if (listOf("upar", "previous", "ऊपर", "पिछला").any { t.contains(it) }) {
                acc.swipe("down"); onStatus("⚡ Up"); return
            }
            val app = detectApp(t)
            val wantsOpen = openWords.any { t.contains(it) }
            if (app != null && !wantsOpen) {
                armedApp = app
                onStatus("⚡ Armed: $app")
                return
            }
            if (app != null && wantsOpen) {
                armedApp = null
                acc.openApp(app)
                onStatus("⚡ $app")
                return
            }
            if (wantsOpen && armedApp != null) {
                val target = armedApp!!
                armedApp = null
                acc.openApp(target)
                onStatus("⚡ $target")
                return
            }
        }

        // 4. Brain 2 — Full Multimodal Vision + UI Tree Agent (Gemini Vision Primary + Groq Fallback)
        activeJob?.cancel()
        activeJob = scope.launch {
            runVisionAgentLoop(cmd, acc)
        }
    }

    private suspend fun runVisionAgentLoop(goal: String, acc: SkyAccessibilityService) {
        val prefs = context.getSharedPreferences("skypulse_prefs", Context.MODE_PRIVATE)
        val geminiKey = prefs.getString("gemini_key", "")?.trim().orEmpty()
        val groqKey = prefs.getString("groq_key", "")?.trim().orEmpty()

        if (geminiKey.isEmpty() && groqKey.isEmpty()) {
            onStatus("⚠️ Add Gemini/Groq Key")
            return
        }

        val history = mutableListOf<String>()
        for (step in 1..8) {
            if (!currentCoroutineContext().isActive) return
            onStatus("👁️ Looking ($step)...")

            val screenMap = acc.captureScreenMap()
            val screenshotB64 = if (geminiKey.isNotEmpty()) acc.captureScreenBase64() else null

            val plan = queryVisionBrain(goal, screenMap, screenshotB64, history, geminiKey, groqKey)
            if (plan == null) {
                onStatus("⚠️ AI Error")
                return
            }

            // Support BOTH single {"action":...} and fast batched {"actions":[...]}
            val actionList = mutableListOf<JSONObject>()
            val arr = plan.optJSONArray("actions")
            if (arr != null && arr.length() > 0) {
                for (i in 0 until arr.length()) {
                    arr.optJSONObject(i)?.let { actionList.add(it) }
                }
            } else {
                actionList.add(plan)
            }

            for (actObj in actionList) {
                if (!currentCoroutineContext().isActive) return
                val act = actObj.optString("action", "done").lowercase()
                val reason = actObj.optString("reason", act)
                history.add("S$step:$act($reason)")

                when (act) {
                    "open_app" -> {
                        val target = actObj.optString("target", "")
                        onStatus("⚡ Open $target")
                        acc.openApp(target)
                        delay(1100)
                    }
                    "tap" -> {
                        val x = actObj.optInt("x", -1)
                        val y = actObj.optInt("y", -1)
                        if (x >= 0 && y >= 0) {
                            onStatus("⚡ $reason")
                            acc.tap(x, y, reason)
                            delay(650)
                        }
                    }
                    "type" -> {
                        val text = actObj.optString("text", "")
                        val submit = actObj.optBoolean("submit", false)
                        onStatus("⚡ Type: ${text.take(18)}")
                        acc.typeText(text, submit)
                        delay(450)
                    }
                    "tap_send" -> {
                        onStatus("⚡ Sending...")
                        if (!acc.tapSendButton()) {
                            val x = actObj.optInt("x", -1)
                            val y = actObj.optInt("y", -1)
                            if (x >= 0 && y >= 0) acc.tap(x, y, "Send")
                        }
                        delay(500)
                    }
                    "highlight" -> {
                        val x = actObj.optInt("x", -1)
                        val y = actObj.optInt("y", -1)
                        val lbl = actObj.optString("label", "Here")
                        if (x >= 0 && y >= 0) {
                            SkyAccessibilityService.overlay?.showHighlight(x, y, lbl)
                            onStatus("🎯 $lbl")
                        }
                        return
                    }
                    "swipe" -> {
                        acc.swipe(actObj.optString("dir", "up"))
                        delay(450)
                    }
                    "home" -> { acc.pressHome(); delay(450) }
                    "back" -> { acc.pressBack(); delay(450) }
                    "wait" -> { delay(actObj.optLong("ms", 650).coerceIn(200, 2000)) }
                    "done" -> {
                        onStatus("✓ ${actObj.optString("status", "Done").take(26)}")
                        return
                    }
                }
            }
        }
        onStatus("● Ready")
    }

    private fun queryVisionBrain(
        goal: String,
        screenMap: String,
        screenshotB64: String?,
        history: List<String>,
        geminiKey: String,
        groqKey: String
    ): JSONObject? {
        val sysPrompt = """
You are SkyPulse v2 (Android Skydive Agent). You can SEE the live phone screenshot AND read exact UI @(x,y) coordinates.
You understand casual Hindi, Hinglish, Bhojpuri-mixed Hindi, and English fluently:
- "u pehla number pe hai na" / "pehla chat kholo" / "1st result" = tap the 1st actual chat/item row visually below top headers/search bar.
- "isko message bhej ki Hi" / "Hi bhej de" = batch [type "Hi", tap_send, done] if inside a chat! If input box isn't open, tap it first.
- "message bhej do" / "bhej de" = tap_send!
- "sirf search karo X" = type X with submit:true, then done (DO NOT open profile).
- "X ka profile kholo" = search X, visually check BLUE_TICK / Verified official account, tap it, then done.
- "dikhao kahan hai" / "show me where" = use highlight action (draws neon circle without clicking).

Return ONLY strict JSON (no markdown):
Single or batched:
{"actions": [
  {"action":"open_app","target":"instagram|whatsapp|youtube|ytmusic|chrome|google|telegram|maps|settings"},
  {"action":"tap","x":540,"y":420,"reason":"1st chat"},
  {"action":"type","text":"Hi","submit":false},
  {"action":"tap_send"},
  {"action":"highlight","x":540,"y":420,"label":"Click here"},
  {"action":"swipe","dir":"up|down"},
  {"action":"home"}, {"action":"back"}, {"action":"wait","ms":650},
  {"action":"done","status":"Short status"}
]}
Only batch actions that work on the CURRENT screen (e.g. type + tap_send + done). After open_app or tapping a new screen, stop the batch so you see the fresh screen next step!
        """.trimIndent()

        val userPrompt = "USER COMMAND: $goal\nPAST STEPS: ${history.joinToString(" -> ")}\nLIVE UI TREE:\n$screenMap"

        // Primary: Gemini 2.5 Flash WITH Live Screenshot Vision (true Skydive eyes!)
        if (geminiKey.isNotEmpty()) {
            val res = callGeminiVision(geminiKey, "$sysPrompt\n\n$userPrompt", screenshotB64)
            if (res != null) return res
        }
        // Fallback: Ultra-fast Groq (~0.3s)
        if (groqKey.isNotEmpty()) {
            return callGroq(groqKey, sysPrompt, userPrompt)
        }
        return null
    }

    private fun callGeminiVision(apiKey: String, prompt: String, b64Jpeg: String?): JSONObject? {
        return try {
            val parts = JSONArray().apply {
                put(JSONObject().put("text", prompt))
                if (!b64Jpeg.isNullOrEmpty()) {
                    put(JSONObject().put("inline_data", JSONObject().apply {
                        put("mime_type", "image/jpeg")
                        put("data", b64Jpeg)
                    }))
                }
            }
            val body = JSONObject().apply {
                put("contents", JSONArray().put(JSONObject().put("parts", parts)))
                put("generationConfig", JSONObject().apply {
                    put("temperature", 0.1)
                    put("maxOutputTokens", 300)
                })
            }
            val req = Request.Builder()
                .url("https://generativelanguage.googleapis.com/v1beta/models/gemini-2.5-flash:generateContent?key=$apiKey")
                .post(body.toString().toRequestBody("application/json".toMediaType()))
                .build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return null
                val txt = JSONObject(resp.body?.string() ?: "")
                    .getJSONArray("candidates").getJSONObject(0)
                    .getJSONObject("content").getJSONArray("parts")
                    .getJSONObject(0).getString("text")
                parseJsonObj(txt)
            }
        } catch (_: Exception) { null }
    }

    private fun callGroq(apiKey: String, sys: String, usr: String): JSONObject? {
        val models = listOf("openai/gpt-oss-120b", "llama-3.3-70b-versatile")
        for (model in models) {
            try {
                val body = JSONObject().apply {
                    put("model", model)
                    put("temperature", 0.1)
                    put("max_tokens", 250)
                    put("messages", JSONArray().apply {
                        put(JSONObject().put("role", "system").put("content", sys))
                        put(JSONObject().put("role", "user").put("content", usr))
                    })
                }
                val req = Request.Builder()
                    .url("https://api.groq.com/openai/v1/chat/completions")
                    .header("Authorization", "Bearer $apiKey")
                    .post(body.toString().toRequestBody("application/json".toMediaType()))
                    .build()
                client.newCall(req).execute().use { resp ->
                    if (resp.isSuccessful) {
                        val txt = JSONObject(resp.body?.string() ?: "")
                            .getJSONArray("choices").getJSONObject(0)
                            .getJSONObject("message").getString("content")
                        return parseJsonObj(txt)
                    }
                }
            } catch (_: Exception) {}
        }
        return null
    }

    private fun parseJsonObj(raw: String): JSONObject? {
        val s = raw.indexOf('{')
        val e = raw.lastIndexOf('}')
        if (s == -1 || e <= s) return null
        return try { JSONObject(raw.substring(s, e + 1)) } catch (_: Exception) { null }
    }

    private fun detectApp(t: String): String? {
        for ((k, aliases) in appKeywords) {
            if (aliases.any { t.contains(it) }) return k
        }
        return null
    }
}
