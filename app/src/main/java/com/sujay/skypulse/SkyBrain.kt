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
        .connectTimeout(6, TimeUnit.SECONDS)
        .readTimeout(18, TimeUnit.SECONDS)
        .build()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var activeJob: Job? = null
    @Volatile private var lastErr = "AI Error"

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
        if (cancelWords.any { t == it || t.startsWith("$it ") }) { cancelAll(); return }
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
        if (acc == null) { onStatus("⚠️ Enable Accessibility"); return }

        if (cancelWords.any { t == it || t.startsWith("$it ") }) { cancelAll(); return }

        if (sendOnlyWords.any { t == it || t.endsWith(it) } && t.split(" ").size <= 4) {
            if (acc.tapSendButton()) { onStatus("✓ Sent!"); return }
        }

        val wordCount = t.split(Regex("\\s+")).size
        if (wordCount <= 3) {
            if (listOf("home", "होम").any { t.contains(it) }) { acc.pressHome(); onStatus("⚡ Home"); return }
            if (listOf("back", "peeche", "बैक", "पीछे").any { t.contains(it) }) { acc.pressBack(); onStatus("⚡ Back"); return }
            if (listOf("scroll", "next", "neeche", "नीचे", "अगला").any { t.contains(it) } && !t.contains("upar") && !t.contains("ऊपर")) { acc.swipe("up"); onStatus("⚡ Next"); return }
            if (listOf("upar", "previous", "ऊपर", "पिछला").any { t.contains(it) }) { acc.swipe("down"); onStatus("⚡ Up"); return }

            val app = detectApp(t)
            val wantsOpen = openWords.any { t.contains(it) }
            if (app != null && !wantsOpen) { armedApp = app; onStatus("⚡ Armed: $app"); return }
            if (app != null && wantsOpen) { armedApp = null; acc.openApp(app); onStatus("⚡ $app"); return }
            if (wantsOpen && armedApp != null) {
                val target = armedApp!!; armedApp = null; acc.openApp(target); onStatus("⚡ $target"); return
            }
        }

        activeJob?.cancel()
        activeJob = scope.launch { runVisionAgentLoop(cmd, acc) }
    }

    private suspend fun runVisionAgentLoop(goal: String, acc: SkyAccessibilityService) {
        val prefs = context.getSharedPreferences("skypulse_prefs", Context.MODE_PRIVATE)
        val geminiKey = prefs.getString("gemini_key", "")?.trim().orEmpty()
        val groqKey = prefs.getString("groq_key", "")?.trim().orEmpty()
        val apinexKey = prefs.getString("apinex_key", "")?.trim().orEmpty()

        if (geminiKey.isEmpty() && groqKey.isEmpty() && apinexKey.isEmpty()) {
            onStatus("⚠️ Add API Key"); return
        }

        val history = mutableListOf<String>()
        for (step in 1..8) {
            if (!currentCoroutineContext().isActive) return
            onStatus("⚡ Step $step...")

            val screenMap = acc.captureScreenMap()
            val screenshotB64 = if (geminiKey.isNotEmpty() || apinexKey.isNotEmpty()) acc.captureScreenBase64() else null

            val plan = queryTripleBrain(goal, screenMap, screenshotB64, history, geminiKey, groqKey, apinexKey)
            if (plan == null) { onStatus("⚠️ $lastErr"); return }

            val actionList = mutableListOf<JSONObject>()
            val arr = plan.optJSONArray("actions")
            if (arr != null && arr.length() > 0) {
                for (i in 0 until arr.length()) arr.optJSONObject(i)?.let { actionList.add(it) }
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
                        delay(900)
                    }
                    "tap" -> {
                        val x = actObj.optInt("x", -1); val y = actObj.optInt("y", -1)
                        if (x >= 0 && y >= 0) {
                            onStatus("⚡ $reason")
                            acc.tap(x, y, reason)
                            delay(550)
                        }
                    }
                    "type" -> {
                        val text = actObj.optString("text", "")
                        val submit = actObj.optBoolean("submit", false)
                        onStatus("⚡ Type: ${text.take(18)}")
                        acc.typeText(text, submit)
                        delay(350)
                    }
                    "tap_send" -> {
                        onStatus("⚡ Sending...")
                        if (!acc.tapSendButton()) {
                            val x = actObj.optInt("x", -1); val y = actObj.optInt("y", -1)
                            if (x >= 0 && y >= 0) acc.tap(x, y, "Send")
                        }
                        delay(400)
                    }
                    "highlight" -> {
                        val x = actObj.optInt("x", -1); val y = actObj.optInt("y", -1)
                        val lbl = actObj.optString("label", "Here")
                        if (x >= 0 && y >= 0) {
                            SkyAccessibilityService.overlay?.showHighlight(x, y, lbl)
                            onStatus("🎯 $lbl")
                        }
                        return
                    }
                    "swipe" -> { acc.swipe(actObj.optString("dir", "up")); delay(400) }
                    "home" -> { acc.pressHome(); delay(350) }
                    "back" -> { acc.pressBack(); delay(350) }
                    "wait" -> { delay(actObj.optLong("ms", 500).coerceIn(200, 1800)) }
                    "done" -> {
                        onStatus("✓ ${actObj.optString("status", "Done").take(26)}")
                        return
                    }
                }
            }
        }
        onStatus("● Ready")
    }

    private fun queryTripleBrain(
        goal: String,
        screenMap: String,
        screenshotB64: String?,
        history: List<String>,
        geminiKey: String,
        groqKey: String,
        apinexKey: String
    ): JSONObject? {
        val sysPrompt = """
You are SkyPulse v2 (ultra-fast Android Skydive Agent). You SEE the live screen AND exact UI @(x,y) coordinates.
Understand casual Hindi, Hinglish, Bhojpuri-Hindi, and English:
- "u pehla number pe hai na" / "pehla chat kholo" / "1st" = tap 1st actual chat/result row below top search bar.
- "isko message bhej ki Hi" / "Hi bhej de" = batch [type "Hi", tap_send, done] if inside a chat!
- "message bhej do" / "bhej de" = tap_send!
- "sirf search karo X" = type X with submit:true, then done (DO NOT open profile).
- "X ka profile kholo" = search X, check BLUE_TICK / Verified official account, tap it, then done.
- "dikhao kahan hai" = highlight action (draws circle without clicking).

Return ONLY strict JSON:
{"actions": [
  {"action":"open_app","target":"instagram|whatsapp|youtube|ytmusic|chrome|google|telegram|maps|settings"},
  {"action":"tap","x":540,"y":420,"reason":"1st chat"},
  {"action":"type","text":"Hi","submit":false},
  {"action":"tap_send"},
  {"action":"highlight","x":540,"y":420,"label":"Here"},
  {"action":"swipe","dir":"up|down"},
  {"action":"home"}, {"action":"back"}, {"action":"wait","ms":500},
  {"action":"done","status":"Done"}
]}
Only batch actions on the CURRENT screen. Stop batch after open_app or screen-changing tap.
        """.trimIndent()

        val userPrompt = "CMD: $goal\nHISTORY: ${history.joinToString("->")}\nUI:\n$screenMap"

        if (geminiKey.isNotEmpty()) {
            callGeminiVision(geminiKey, "$sysPrompt\n\n$userPrompt", screenshotB64)?.let { return it }
        }
        if (groqKey.isNotEmpty()) {
            callOpenAICompat("https://api.groq.com/openai/v1/chat/completions", groqKey, listOf("llama-3.3-70b-versatile", "openai/gpt-oss-120b"), sysPrompt, userPrompt, null, "Q")?.let { return it }
        }
        if (apinexKey.isNotEmpty()) {
            callOpenAICompat("https://api.apinex.bond/v1/chat/completions", apinexKey, listOf("free/kimi-k3", "free/drex-v2.0"), sysPrompt, userPrompt, screenshotB64, "A")?.let { return it }
        }
        return null
    }

    private fun callGeminiVision(apiKey: String, prompt: String, b64Jpeg: String?): JSONObject? {
        val models = listOf(Pair("gemini-2.5-flash", true), Pair("gemini-2.0-flash", false))
        for ((model, disableThinking) in models) {
            try {
                val parts = JSONArray().apply {
                    put(JSONObject().put("text", prompt))
                    if (!b64Jpeg.isNullOrEmpty()) {
                        put(JSONObject().put("inline_data", JSONObject().apply {
                            put("mime_type", "image/jpeg")
                            put("data", b64Jpeg)
                        }))
                    }
                }
                val genCfg = JSONObject().apply {
                    put("temperature", 0.1)
                    put("maxOutputTokens", 600)
                    put("responseMimeType", "application/json")
                    if (disableThinking) put("thinkingConfig", JSONObject().put("thinkingBudget", 0))
                }
                val body = JSONObject().apply {
                    put("contents", JSONArray().put(JSONObject().put("parts", parts)))
                    put("generationConfig", genCfg)
                }
                val req = Request.Builder()
                    .url("https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent")
                    .header("x-goog-api-key", apiKey)
                    .post(body.toString().toRequestBody("application/json".toMediaType()))
                    .build()
                client.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) { lastErr = "G:${resp.code}"; return@use }
                    val txt = JSONObject(resp.body?.string() ?: "")
                        .getJSONArray("candidates").getJSONObject(0)
                        .getJSONObject("content").getJSONArray("parts")
                        .getJSONObject(0).getString("text")
                    parseJsonObj(txt)?.let { return it }
                    lastErr = "G:JSON"
                }
            } catch (_: Exception) { lastErr = "G:NET" }
        }
        return null
    }

    private fun callOpenAICompat(
        url: String,
        apiKey: String,
        models: List<String>,
        sys: String,
        usr: String,
        b64Jpeg: String?,
        tag: String
    ): JSONObject? {
        for (model in models) {
            try {
                val userMsg = JSONObject().put("role", "user")
                if (!b64Jpeg.isNullOrEmpty() && model.contains("kimi")) {
                    userMsg.put("content", JSONArray().apply {
                        put(JSONObject().put("type", "text").put("text", usr))
                        put(JSONObject().put("type", "image_url").put("image_url", JSONObject().put("url", "data:image/jpeg;base64,$b64Jpeg")))
                    })
                } else {
                    userMsg.put("content", usr)
                }
                val body = JSONObject().apply {
                    put("model", model)
                    put("temperature", 0.1)
                    put("max_tokens", 350)
                    put("messages", JSONArray().apply {
                        put(JSONObject().put("role", "system").put("content", sys))
                        put(userMsg)
                    })
                }
                val req = Request.Builder()
                    .url(url)
                    .header("Authorization", "Bearer $apiKey")
                    .post(body.toString().toRequestBody("application/json".toMediaType()))
                    .build()
                client.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) { lastErr = "$tag:${resp.code}"; return@use }
                    val txt = JSONObject(resp.body?.string() ?: "")
                        .getJSONArray("choices").getJSONObject(0)
                        .getJSONObject("message").getString("content")
                    parseJsonObj(txt)?.let { return it }
                    lastErr = "$tag:JSON"
                }
            } catch (_: Exception) { lastErr = "$tag:NET" }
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
