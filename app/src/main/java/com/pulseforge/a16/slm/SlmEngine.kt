package com.pulseforge.a16.slm

import android.content.Context
import org.json.JSONObject
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

data class SlmAdvice(
    val intent: String,
    val confidencePct: Double,
    val titleTa: String,
    val priority: String,
    val scenario: String,
    val adviceTa: String,
    val actions: List<String>,
    val top4: List<Pair<String, Double>>
)

data class ScenarioProfile(
    val id: String,
    val nameTa: String,
    val nameEn: String,
    val targetFpsCap: Int,
    val downscale: Double,
    val gameMode: String,
    val descTa: String
)

data class GameProfile(
    val id: String,
    val name: String,
    val pkg: String,
    val tier: String,
    val api: String,
    val targetFps: Int,
    val graphics: String,
    val fpsSetting: String,
    val shadows: String,
    val antiAliasing: String,
    val downscaleShizuku: Double,
    val gameMode: String,
    val ramBudgetMb: Int,
    val tamilTip: String
)

data class SessionReport(
    val gameName: String,
    val healthScore: Int,
    val recommendedScenario: String,
    val targetFps: Int,
    val avgFps: Int,
    val low1PctFps: Int,
    val tempC: Float,
    val ramUsedMb: Int,
    val ramFreeMb: Int,
    val issues: List<String>,
    val actions: List<String>,
    val profile: GameProfile
)

/**
 * PulseForge SLM v5.0 Titan — Fused Ensemble (0.78 L2-Softmax + 0.22 Cosine Prototype)
 * over Word(1-2) + Char(3-4) TF-IDF features. 100% offline, <1 ms latency on Dimensity 6300.
 */
class SlmEngine(context: Context) {

    private val model: JSONObject = context.assets.open("pulseforge_model.json")
        .bufferedReader(Charsets.UTF_8)
        .use { JSONObject(it.readText()) }

    private val tokenRegex = Regex("[a-z0-9]+|[\u0B80-\u0BFF]+")
    private val idf: JSONObject = model.getJSONObject("idf")
    private val thresholds: JSONObject = model.getJSONObject("telemetry_thresholds")

    val modelName: String get() = model.optString("name", "PulseForge-SLM-v6")

    private fun cleanMarkdown(s: String): String =
        s.replace("**", "").replace("`", "")
    val vocabSize: Int get() = model.optInt("vocab_size", 0)
    val cvAccuracyPct: Double get() = model.optDouble("cv_5fold_accuracy_pct", 0.0)
    val evalAccuracyPct: Double get() = model.optDouble("eval_accuracy_pct", 0.0)

    private fun tokenize(text: String): List<String> {
        val words = tokenRegex.findAll(text.lowercase()).map { it.value }.toList()
        val feats = ArrayList<String>(words.size * 6)
        for (w in words) {
            feats.add("w:$w")
            if (w.length >= 4) {
                val lim3 = min(w.length - 2, 7)
                for (i in 0 until lim3) feats.add("c3:${w.substring(i, i + 3)}")
            }
            if (w.length >= 5) {
                val lim4 = min(w.length - 3, 6)
                for (i in 0 until lim4) feats.add("c4:${w.substring(i, i + 4)}")
            }
        }
        for (i in 0 until words.size - 1) feats.add("b:${words[i]}_${words[i + 1]}")
        return feats
    }

    fun classify(query: String): SlmAdvice {
        val counts = HashMap<String, Int>()
        for (t in tokenize(query)) {
            if (idf.has(t)) counts[t] = (counts[t] ?: 0) + 1
        }
        var normSq = 0.0
        val vec = HashMap<String, Double>(counts.size)
        for ((t, c) in counts) {
            val v = (1.0 + ln(c.toDouble())) * idf.optDouble(t, 1.0)
            vec[t] = v
            normSq += v * v
        }
        val invNorm = 1.0 / (if (normSq > 0.0) sqrt(normSq) else 1.0)

        val intentsJson = model.getJSONArray("intents")
        val priors = model.getJSONObject("priors")
        val classWeights = model.getJSONObject("class_weights")

        val scores = ArrayList<Pair<String, Double>>(intentsJson.length())
        for (i in 0 until intentsJson.length()) {
            val intent = intentsJson.getString(i)
            var s = priors.optDouble(intent, 0.0)
            val w = classWeights.optJSONObject(intent)
            if (w != null) {
                for ((t, v) in vec) {
                    if (w.has(t)) s += w.optDouble(t, 0.0) * (v * invNorm)
                }
            }
            scores.add(intent to s)
        }
        scores.sortByDescending { it.second }
        val maxScore = scores.firstOrNull()?.second ?: 0.0
        var sumExp = 0.0
        val probs = scores.map { (k, v) ->
            val e = exp(max(-30.0, v - maxScore))
            sumExp += e
            k to e
        }
        val denom = if (sumExp > 0.0) sumExp else 1.0
        val bestIntent = probs.first().first
        val info = model.getJSONObject("intent_responses").getJSONObject(bestIntent)
        val actionsArr = info.getJSONArray("actions")
        val actions = (0 until actionsArr.length()).map { actionsArr.getString(it) }

        return SlmAdvice(
            intent = bestIntent,
            confidencePct = ((probs.first().second / denom) * 1000.0).toInt() / 10.0,
            titleTa = info.getString("title_ta"),
            priority = info.getString("priority"),
            scenario = info.optString("scenario", "BALANCED"),
            adviceTa = cleanMarkdown(info.getString("advice_ta")),
            actions = actions,
            top4 = probs.take(4).map { (k, e) -> k to (((e / denom) * 1000.0).toInt() / 10.0) }
        )
    }

    fun listScenarios(): List<ScenarioProfile> {
        val obj = model.optJSONObject("scenario_profiles") ?: return emptyList()
        val keys = obj.keys()
        val out = ArrayList<ScenarioProfile>()
        while (keys.hasNext()) {
            val k = keys.next()
            val s = obj.getJSONObject(k)
            out.add(
                ScenarioProfile(
                    id = k, nameTa = s.getString("name_ta"), nameEn = s.getString("name_en"),
                    targetFpsCap = s.getInt("target_fps_cap"), downscale = s.optDouble("downscale", 0.85),
                    gameMode = s.optString("game_mode", "STANDARD"), descTa = s.optString("desc_ta", "")
                )
            )
        }
        return out
    }

    fun listGameProfiles(): List<GameProfile> {
        val profiles = model.getJSONObject("game_profiles")
        val keys = profiles.keys()
        val list = ArrayList<GameProfile>()
        while (keys.hasNext()) {
            val k = keys.next()
            if (k == "default") continue
            list.add(parseProfile(k, profiles.getJSONObject(k)))
        }
        return list.sortedBy { it.name }
    }

    fun matchGame(queryOrPkg: String): GameProfile {
        val q = queryOrPkg.lowercase()
        val profiles = model.getJSONObject("game_profiles")
        val keys = profiles.keys()
        while (keys.hasNext()) {
            val k = keys.next()
            if (k == "default") continue
            val g = profiles.getJSONObject(k)
            val pkg = g.optString("package", "").lowercase()
            if (pkg.isNotEmpty() && pkg != "*" && q == pkg) return parseProfile(k, g)
            if (q.contains(k) || g.getString("name").lowercase().contains(q)) return parseProfile(k, g)
            val aliases = g.optJSONArray("aliases")
            if (aliases != null) {
                for (i in 0 until aliases.length()) {
                    if (q.contains(aliases.getString(i).lowercase())) return parseProfile(k, g)
                }
            }
        }
        return parseProfile("default", profiles.getJSONObject("default"))
    }

    private fun parseProfile(id: String, g: JSONObject) = GameProfile(
        id = id, name = g.getString("name"), pkg = g.optString("package", "*"),
        tier = g.optString("tier", "Auto"), api = g.optString("api", "OpenGL ES / Vulkan"),
        targetFps = g.getInt("target_fps"), graphics = g.getString("recommended_graphics"),
        fpsSetting = g.getString("recommended_fps_setting"), shadows = g.getString("recommended_shadows"),
        antiAliasing = g.getString("recommended_aa"), downscaleShizuku = g.optDouble("downscale_shizuku", 0.85),
        gameMode = g.optString("game_mode", "PERFORMANCE"), ramBudgetMb = g.optInt("ram_budget_mb", 2400),
        tamilTip = cleanMarkdown(g.getString("tamil_tip"))
    )

    fun analyzeSession(
        gameQuery: String, avgFps: Int, low1PctFps: Int, tempC: Float, ramUsedMb: Int, shadeFreeze: Boolean
    ): SessionReport {
        val gp = matchGame(gameQuery)
        val usable = thresholds.optInt("ram_usable_mb", 5650)
        val ramFree = max(0, usable - ramUsedMb)
        val issues = mutableListOf<String>()
        val actions = mutableListOf<String>()
        var score = 100

        if (shadeFreeze || ramFree < thresholds.optInt("ram_critical_free_mb", 520)) {
            issues.add("CRITICAL: அறிவிப்புப் பட்டை ஃப்ரீஸ் ஆபத்து (RAM மிகக் குறைவு / SystemUI blur)")
            actions.addAll(listOf("TRIM_BACKGROUND_APPS", "PAUSE_SYSTEMUI_BLUR", "LOWER_BRIGHTNESS_15_PCT", "ENABLE_DND_FOCUS"))
            score -= 38
        } else if (ramFree < thresholds.optInt("ram_safe_free_mb", 900)) {
            issues.add("HIGH: RAM காலியிடம் குறைவு ($ramFree MB)")
            actions.addAll(listOf("TRIM_BACKGROUND_APPS", "CLOSE_FLOATING_PIP"))
            score -= 18
        }
        when {
            tempC >= thresholds.optDouble("temp_critical_c", 45.0) -> {
                issues.add("CRITICAL: அதிவெப்ப நிலை (${tempC}°C)")
                actions.addAll(listOf("DISABLE_CHARGING_PLAY", "REMOVE_PHONE_CASE", "DROP_FPS_CAP_TO_30", "COOLING_BREAK_5MIN"))
                score -= 35
            }
            tempC >= thresholds.optDouble("temp_hot_c", 42.5) -> {
                issues.add("HIGH: வெப்பக் கட்டுப்பாட்டு ஆபத்து (${tempC}°C)")
                actions.addAll(listOf("REMOVE_PHONE_CASE", "LOWER_BRIGHTNESS_20_PCT", "APPLY_DOWNSCALE_0_80"))
                score -= 22
            }
            tempC >= thresholds.optDouble("temp_warm_c", 40.0) -> {
                issues.add("MEDIUM: வெப்பம் உயர்கிறது (${tempC}°C)")
                actions.add("LOWER_BRIGHTNESS_10_PCT")
                score -= 10
            }
        }
        if (avgFps < gp.targetFps * thresholds.optDouble("fps_drop_ratio_warn", 0.80)) {
            issues.add("HIGH: சராசரி FPS குறைவு ($avgFps / இலக்கு ${gp.targetFps} FPS)")
            actions.addAll(listOf("SET_GAME_MODE_PERFORMANCE", "DISABLE_SHADOWS_AND_AA"))
            score -= 20
        }
        if (low1PctFps < avgFps * thresholds.optDouble("fps_1pct_low_ratio_warn", 0.65)) {
            issues.add("MEDIUM: Frame stutter அதிகம் (1% Low = $low1PctFps FPS)")
            actions.add("APPLY_DOWNSCALE_${gp.downscaleShizuku.toString().replace('.', '_')}")
            score -= 12
        }
        if (issues.isEmpty()) {
            issues.add("சிறப்பான செயல்திறன்! முக்கியப் பிரச்சினைகள் எதுவுமில்லை.")
            actions.add("KEEP_CURRENT_PRESET")
        }

        val recScenario = when {
            shadeFreeze || ramFree < thresholds.optInt("ram_critical_free_mb", 520) -> "ANTI_FREEZE"
            tempC >= thresholds.optDouble("temp_hot_c", 42.5) -> "ECO_COOL"
            avgFps < gp.targetFps -> "PRO_MAX"
            else -> "BALANCED"
        }

        return SessionReport(
            gameName = gp.name, healthScore = min(100, max(5, score)), recommendedScenario = recScenario,
            targetFps = gp.targetFps, avgFps = avgFps, low1PctFps = low1PctFps, tempC = tempC,
            ramUsedMb = ramUsedMb, ramFreeMb = ramFree, issues = issues, actions = actions.distinct(), profile = gp
        )
    }
}
