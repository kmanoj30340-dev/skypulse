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
        .readTimeout(15, TimeUnit.SECONDS)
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

    fun cancelAll() {
        activeJob?.cancel()
        armedApp = null
        onStatus("● Ready")
    }

    // Fast partial-speech reflex (fires while user is still speaking!)
    fun onPartialSpeech(partial: String) {
        val t = partial.lowercase().trim()
        if (t.isEmpty()) return
        if (cancelWords.any { t.contains(it) }) {
            cancelAll()
            return
        }
        val detected = detectApp(t)
        if (detected != null && openWords.none { t.contains(it) } && t.split(" ").size <= 4) {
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

        // 2. Brain 1 — 0ms Local Reflexes (zero AI call)
        val wordCount = t.split(Regex("\\s+")).size
        if (wordCount <= 4) {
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
            if (app != null && !wantsOpen && !t.contains("search") && !t.contains("सर्च") && !t.contains("profile") && !t.contains("प्रोफाइल")) {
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

        // 3. Brain 2 — Multi-Step Autonomous Screen-Aware Agent (Groq + Gemini Hybrid)
        activeJob?.cancel()
        activeJob = scope.launch {
            runAgentLoop(cmd, acc)
        }
    }

    private suspend fun runAgentLoop(goal: String, acc: SkyAccessibilityService) {
        val prefs = context.getSharedPreferences("skypulse_prefs", Context.MODE_PRIVATE)
        val groqKey = prefs.getString("groq_key", "")?.trim().orEmpty()
        val geminiKey = prefs.getString("gemini_key", "")?.trim().orEmpty()

        if (groqKey.isEmpty() && geminiKey.isEmpty()) {
            onStatus("⚠️ Add Groq/Gemini Key")
            return
        }

        val history = mutableListOf<String>()
        for (step in 1..7) {
            if (!currentCoroutineContext().isActive) return
            onStatus("⚡ Step $step...")
            val screen = acc.captureScreenMap()
            val actionJson = queryHybridBrain(goal, screen, history, groqKey, geminiKey)
            if (actionJson == null) {
                onStatus("⚠️ AI Error")
                return
            }

            val act = actionJson.optString("action", "done").lowercase()
            val reason = actionJson.optString("reason", act)
            history.add("Step $step: $act ($reason)")

            when (act) {
                "open_app" -> {
                    val target = actionJson.optString("target", "")
                    onStatus("⚡ Open $target")
                    acc.openApp(target)
                    delay(1100)
                }
                "tap" -> {
                    val x = actionJson.optInt("x", -1)
                    val y = actionJson.optInt("y", -1)
                    if (x >= 0 && y >= 0) {
                        onStatus("⚡ Tap $reason")
                        acc.tap(x, y)
                        delay(750)
                    }
                }
                "type" -> {
                    val text = actionJson.optString("text", "")
                    val submit = actionJson.optBoolean("submit", true)
                    onStatus("⚡ Type: $text")
                    acc.typeText(text, submit)
                    delay(900)
                }
                "swipe" -> {
                    acc.swipe(actionJson.optString("dir", "up"))
                    delay(500)
                }
                "home" -> {
                    acc.pressHome(); delay(450)
                }
                "back" -> {
                    acc.pressBack(); delay(450)
                }
                "wait" -> {
                    delay(actionJson.optLong("ms", 700).coerceIn(200, 2000))
                }
                "done" -> {
                    onStatus("✓ ${actionJson.optString("status", "Done").take(26)}")
                    return
                }
            }
        }
        onStatus("● Ready")
    }

    private fun queryHybridBrain(
        goal: String,
        screen: String,
        history: List<String>,
        groqKey: String,
        geminiKey: String
    ): JSONObject? {
        val sysPrompt = """
You are SkyPulse, an ultra-fast Android screen-control agent. Return ONLY 1 strict JSON object for the NEXT single action.
Rules:
- If user says ONLY "search karo X", type X and submit search, then return {"action":"done","status":"Searched"} — do NOT open a profile.
- If user says "X ka profile kholo", search X, check live screen for BLUE_TICK / Verified official account, tap it, then done.
- If user says "pehla/dusra number click kar" (1st/2nd result), tap the matching item's @(x,y) on screen.
- Actions allowed:
  {"action":"open_app","target":"instagram|whatsapp|youtube|ytmusic|chrome|google|telegram|maps|settings"}
  {"action":"tap","x":500,"y":300,"reason":"short label"}
  {"action":"type","text":"exact query","submit":true}
  {"action":"swipe","dir":"up|down"}
  {"action":"home"} or {"action":"back"} or {"action":"wait","ms":700}
  {"action":"done","status":"short status"}
        """.trimIndent()

        val userPrompt = "GOAL: $goal\nPAST STEPS: ${history.joinToString(" -> ")}\nLIVE SCREEN:\n$screen"

        // Fast primary: Groq (~0.3s)
        if (groqKey.isNotEmpty()) {
            val res = callGroq(groqKey, sysPrompt, userPrompt)
            if (res != null) return res
        }
        // Fallback / Vision-ready secondary: Gemini Flash
        if (geminiKey.isNotEmpty()) {
            return callGemini(geminiKey, "$sysPrompt\n\n$userPrompt")
        }
        return null
    }

    private fun callGroq(apiKey: String, sys: String, usr: String): JSONObject? {
        val models = listOf("openai/gpt-oss-120b", "llama-3.3-70b-versatile")
        for (model in models) {
            try {
                val body = JSONObject().apply {
                    put("model", model)
                    put("temperature", 0.1)
                    put("max_tokens", 180)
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

    private fun callGemini(apiKey: String, prompt: String): JSONObject? {
        return try {
            val body = JSONObject().apply {
                put("contents", JSONArray().put(
                    JSONObject().put("parts", JSONArray().put(JSONObject().put("text", prompt)))
                ))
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
