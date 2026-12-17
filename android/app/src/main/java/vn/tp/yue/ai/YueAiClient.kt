package vn.tp.yue.ai

import android.content.Context
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import vn.tp.yue.nativecore.YueNative
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/**
 * Multi-Service Auto-Failover AI & Hermes-inspired Agent Client:
 * - Cross-provider failover across user-configured keys (Gemini -> Groq -> OpenRouter :free -> NVIDIA -> Mistral -> DeepSeek)
 * - Gemma 4 adapter (folds systemInstruction into user prompt + XML <tool_call> fallback)
 * - Progressive toolsets (tool pruning) + free web_search tool replacing paid googleSearch
 * - Key pool rotation with 429 (60s) & 401/403 (10m) cooldowns + 3m degraded-model cooldowns
 */
object YueAiClient {
    private const val TAG = "YueAiClient"
    private const val DEGRADED_MODEL_COOLDOWN_MS = 10 * 60 * 1000L
    private const val KEY_QUOTA_COOLDOWN_MS = 60 * 1000L
    private const val KEY_INVALID_COOLDOWN_MS = 10 * 60 * 1000L
    private const val CONNECT_TIMEOUT_MS = 5_000
    private const val READ_TIMEOUT_MS = 22_000
    private const val MAX_AGENT_STEPS = 4

    private val keyPoolIndex = AtomicInteger(0)
    private val keyCooldownUntil = ConcurrentHashMap<String, Long>()
    private val degradedModels = ConcurrentHashMap<String, Long>()
    private val stickyGeminiByTier = ConcurrentHashMap<AiModelTier, String>()

    data class StreamCallbacks(
        val onDelta: suspend (String) -> Unit,
        val onModelSelected: (String) -> Unit = {},
        val onToolStatus: suspend (String) -> Unit = {},
        val onActionCard: suspend (AgentActionCard) -> Unit = {},
        val onSuppressTts: () -> Unit = {}
    )

    private data class StepOutput(
        val text: String,
        val toolCalls: List<YueAgentTools.ToolCall>,
        val modelUsed: String
    )

    class AiException(val statusCode: Int, message: String) : Exception(message)

    suspend fun streamChat(
        ctx: Context,
        prompt: String,
        history: List<AiMessage>,
        systemPrompt: String,
        callbacks: StreamCallbacks
    ): String = streamAgentChat(ctx, prompt, history, systemPrompt, null, enableTools = false, callbacks = callbacks)

    suspend fun streamAgentChat(
        ctx: Context,
        prompt: String,
        history: List<AiMessage>,
        systemPrompt: String,
        imageBase64: String? = null,
        enableTools: Boolean = true,
        currentSessionId: Long = -1L,
        callbacks: StreamCallbacks
    ): String = withContext(Dispatchers.IO) {
        val poolProviders = YueAiKeyStore.getConfiguredPoolProviders(ctx)
        val hasAnyConfigured = poolProviders.any { it == AiProvider.CUSTOM || YueAiKeyStore.hasAnyKey(ctx, it) }
        if (!hasAnyConfigured) {
            throw AiException(401, "NO_API_KEY")
        }

        val isVi = Locale.getDefault().language.equals("vi", ignoreCase = true)
        var lastError: Exception? = null

        for ((idx, provider) in poolProviders.withIndex()) {
            if (!currentCoroutineContext().isActive) throw AiException(499, "CANCELLED")
            val keys = YueAiKeyStore.getKeyPool(ctx, provider)
            if (keys.isEmpty() && provider != AiProvider.CUSTOM) continue
            val effectiveKeys = if (keys.isNotEmpty()) keys else listOf("")
            val candidates = orderHealthyKeys(effectiveKeys)

            if (idx > 0) {
                callbacks.onToolStatus(
                    if (isVi) "Đang chuyển dự phòng sang ${provider.displayName}..."
                    else "Switching failover to ${provider.displayName}..."
                )
            }

            for (key in candidates) {
                if (!currentCoroutineContext().isActive) throw AiException(499, "CANCELLED")
                try {
                    val reply = if (provider == AiProvider.GEMINI) {
                        runGeminiAgent(ctx, key, prompt, history, systemPrompt, imageBase64, enableTools, currentSessionId, callbacks)
                    } else {
                        runOpenAiAgent(ctx, provider, key, prompt, history, systemPrompt, imageBase64, enableTools, currentSessionId, callbacks)
                    }
                    if (key.isNotEmpty()) keyCooldownUntil.remove(key)
                    return@withContext reply
                } catch (e: AiException) {
                    lastError = e
                    Log.w(TAG, "Provider=${provider.id} failed status=${e.statusCode}: ${e.message}")
                    if (e.statusCode == 499 || !currentCoroutineContext().isActive) throw e
                    if (e.statusCode == 429 && key.isNotEmpty()) {
                        keyCooldownUntil[key] = System.currentTimeMillis() + KEY_QUOTA_COOLDOWN_MS
                    } else if ((e.statusCode == 401 || e.statusCode == 403) && key.isNotEmpty()) {
                        keyCooldownUntil[key] = System.currentTimeMillis() + KEY_INVALID_COOLDOWN_MS
                    } else {
                        // Network/model error on this provider -> break key loop and try next provider in pool
                        break
                    }
                } catch (e: Exception) {
                    lastError = e
                    if (!currentCoroutineContext().isActive) throw AiException(499, "CANCELLED")
                    break
                }
            }
        }
        throw lastError ?: AiException(500, "All configured AI providers failed")
    }

    suspend fun testConnection(ctx: Context, targetProvider: AiProvider = YueAiKeyStore.getProvider(ctx)): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val keys = YueAiKeyStore.getKeyPool(ctx, targetProvider)
            if (keys.isEmpty() && targetProvider != AiProvider.CUSTOM) throw AiException(401, "NO_API_KEY")
            val key = keys.firstOrNull().orEmpty()
            var usedModel = ""
            val cb = StreamCallbacks(onDelta = {}, onModelSelected = { usedModel = it })
            if (targetProvider == AiProvider.GEMINI) {
                val contents = JSONArray().put(
                    JSONObject().put("role", "user").put("parts", JSONArray().put(JSONObject().put("text", "OK")))
                )
                streamGeminiStepWithFallback(ctx, key, contents, "Reply OK", emptySet(), cb)
            } else {
                val msgs = JSONArray().put(JSONObject().put("role", "user").put("content", "OK"))
                val base = if (targetProvider == AiProvider.CUSTOM) YueAiKeyStore.getCustomBaseUrl(ctx) else targetProvider.defaultBaseUrl
                streamOpenAiStepWithFallback(ctx, targetProvider, base, key, msgs, emptySet(), cb)
            }
            usedModel.ifBlank { targetProvider.displayName }
        }
    }

    suspend fun testAllConfiguredProviders(ctx: Context): List<Pair<AiProvider, Result<String>>> = withContext(Dispatchers.IO) {
        val list = ArrayList<Pair<AiProvider, Result<String>>>()
        for (p in AiProvider.entries) {
            if (p == AiProvider.CUSTOM && YueAiKeyStore.getCustomBaseUrl(ctx).isBlank()) continue
            if (p != AiProvider.CUSTOM && !YueAiKeyStore.hasAnyKey(ctx, p)) continue
            list.add(p to testConnection(ctx, p))
        }
        list
    }

    private fun orderHealthyKeys(keys: List<String>): List<String> {
        if (keys.size <= 1) return keys
        val now = System.currentTimeMillis()
        val start = Math.floorMod(keyPoolIndex.getAndIncrement(), keys.size)
        val healthy = ArrayList<String>(keys.size)
        val cooled = ArrayList<Pair<String, Long>>()
        for (i in keys.indices) {
            val k = keys[(start + i) % keys.size]
            val until = keyCooldownUntil[k]
            if (until != null && until > now) cooled.add(k to until)
            else {
                if (until != null) keyCooldownUntil.remove(k)
                healthy.add(k)
            }
        }
        if (healthy.isNotEmpty()) return healthy.take(4)
        cooled.sortBy { it.second }
        return listOf(cooled.first().first)
    }

    private fun deprioritizeDegraded(models: List<String>): List<String> {
        val now = System.currentTimeMillis()
        val healthy = ArrayList<String>()
        val degraded = ArrayList<String>()
        for (m in models) {
            val until = degradedModels[m]
            if (until != null && until > now) degraded.add(m)
            else {
                if (until != null) degradedModels.remove(m)
                healthy.add(m)
            }
        }
        return healthy + degraded
    }

    private fun effectiveIntentQuery(prompt: String, history: List<AiMessage>): String {
        val trimmed = prompt.trim()
        if (trimmed.length >= 45) return trimmed
        val prevUser = history.lastOrNull { it.role == "user" && it.content.isNotBlank() }?.content?.take(140)
            ?: return trimmed
        return "$prevUser $trimmed"
    }

    private fun markModelDegraded(model: String) {
        degradedModels[model] = System.currentTimeMillis() + DEGRADED_MODEL_COOLDOWN_MS
    }

    private val COMPLEX_PROMPT_RE = Regex(
        "(?i)\\b(code|lập trình|lap trinh|kotlin|python|rust|java|typescript|sql|debug|lỗi|loi|error|crash|kiến trúc|kien truc|architecture|so sánh|so sanh|phân tích|phan tich|chiến lược|chien luoc|kế hoạch|ke hoach|tổng hợp|tong hop|viết bài|viet bai|giải thích sâu|giai thich sau|tối ưu|toi uu|tóm tắt|tom tat|dịch|dich|changelog|nhật ký|nhat ky|có gì mới|co gi moi)\\b"
    )

    private fun resolveStepTier(
        configuredTier: AiModelTier,
        prompt: String,
        hasImage: Boolean,
        hasPageContext: Boolean
    ): AiModelTier = when (configuredTier) {
        AiModelTier.FAST -> AiModelTier.FAST
        AiModelTier.SMART -> AiModelTier.SMART
        AiModelTier.AUTO -> {
            val p = prompt.trim()
            val needsDeep = hasImage ||
                hasPageContext ||
                p.length >= 100 ||
                COMPLEX_PROMPT_RE.containsMatchIn(p) ||
                p.count { it == '?' || it == '\n' } >= 2
            if (needsDeep) AiModelTier.SMART else AiModelTier.FAST
        }
    }

    private fun shouldSuppressTtsForNhacQuan(action: String, argsJson: String, resJson: org.json.JSONObject): Boolean {
        val act = action.trim().lowercase(Locale.ROOT)
        if (resJson.optBoolean("playing", false)) return true
        if (act == "queue") {
            val idx = runCatching { JSONObject(argsJson).optInt("index", -1) }.getOrDefault(-1)
            return idx > 0
        }
        return act !in setOf("get_status", "status", "set_eq", "eq", "audio_fx", "navigate", "toggle_favorite", "favorite", "fav", "sleep_timer", "timer")
    }

    private suspend fun runGeminiAgent(
        ctx: Context,
        apiKey: String,
        prompt: String,
        history: List<AiMessage>,
        systemPrompt: String,
        imageBase64: String?,
        enableTools: Boolean,
        currentSessionId: Long,
        callbacks: StreamCallbacks
    ): String {
        val configuredTier = YueAiKeyStore.getTier(ctx)
        val hasImage = !imageBase64.isNullOrBlank()
        val hasPageContext = systemPrompt.contains("<untrusted_screen_context>")
        val effectiveTier = resolveStepTier(configuredTier, prompt, hasImage, hasPageContext)
        if (prompt.contains("nhạc quán", ignoreCase = true) ||
            prompt.contains("nhac quan", ignoreCase = true) ||
            prompt.contains("tri âm", ignoreCase = true) ||
            prompt.contains("tri am", ignoreCase = true) ||
            prompt.contains("chiếu âm", ignoreCase = true) ||
            prompt.contains("chieu am", ignoreCase = true) ||
            prompt.contains("chiếu ảnh", ignoreCase = true) ||
            prompt.contains("chieu anh", ignoreCase = true)
        ) {
            kotlinx.coroutines.CoroutineScope(Dispatchers.IO).launch {
                YueEcosystemBridge.warmup(ctx)
            }
        }
        val historyLimit = if (effectiveTier == AiModelTier.SMART) 8 else 6
        val contents = JSONArray()
        for (m in history.takeLast(historyLimit)) {
            if (m.content.isBlank()) continue
            val compact = if (m.content.length > 650) m.content.take(650) + "..." else m.content
            contents.put(
                JSONObject()
                    .put("role", if (m.role == "assistant") "model" else "user")
                    .put("parts", JSONArray().put(JSONObject().put("text", compact)))
            )
        }
        val userParts = JSONArray().put(JSONObject().put("text", prompt))
        if (!imageBase64.isNullOrBlank()) {
            userParts.put(
                JSONObject().put("inlineData", JSONObject().put("mimeType", "image/jpeg").put("data", imageBase64))
            )
        }
        contents.put(JSONObject().put("role", "user").put("parts", userParts))

        val isVi = Locale.getDefault().language.equals("vi", ignoreCase = true)
        val webSearchForced = YueAiKeyStore.isSearchGroundingEnabled(ctx)
        var toolGroups = if (enableTools) {
            YueAgentTools.selectRelevantGroups(
                effectiveIntentQuery(prompt, history),
                webSearchForced,
                effectiveTier == AiModelTier.SMART
            )
        } else emptySet()

        val accumulatedText = StringBuilder()

        for (step in 0 until MAX_AGENT_STEPS) {
            val stepTier = effectiveTier
            val out = try {
                streamGeminiStepWithFallback(ctx, apiKey, contents, systemPrompt, toolGroups, callbacks, stepTier)
            } catch (e: AiException) {
                if (toolGroups.isNotEmpty() && e.statusCode == 400 && step == 0) {
                    toolGroups = emptySet()
                    streamGeminiStepWithFallback(ctx, apiKey, contents, systemPrompt, emptySet(), callbacks, stepTier)
                } else {
                    throw e
                }
            }

            val xmlCalls = if (out.toolCalls.isEmpty() && toolGroups.isNotEmpty() && YueNative.ensureLoaded()) {
                parseXmlCallsFromText(out.text)
            } else null

            val effectiveCalls = if (out.toolCalls.isNotEmpty()) out.toolCalls else xmlCalls?.second.orEmpty()
            val visibleStepText = xmlCalls?.first ?: out.text
            if (visibleStepText.isNotEmpty()) accumulatedText.append(visibleStepText)
            if (effectiveCalls.isEmpty()) break

            if (out.toolCalls.isNotEmpty()) {
                val modelParts = JSONArray()
                for (tc in out.toolCalls) {
                    val partObj = JSONObject().put(
                        "functionCall",
                        JSONObject()
                            .put("name", tc.name)
                            .put("args", runCatching { JSONObject(tc.argsJson) }.getOrElse { JSONObject() })
                    )
                    if (tc.thoughtSignature.isNotBlank()) partObj.put("thoughtSignature", tc.thoughtSignature)
                    modelParts.put(partObj)
                }
                contents.put(JSONObject().put("role", "model").put("parts", modelParts))

                val respParts = JSONArray()
                var leafDirectReply: String? = null
                for (tc in out.toolCalls) {
                    callbacks.onToolStatus(YueAgentTools.statusLabelFor(tc.name, isVi))
                    val exec = YueAgentTools.execute(ctx, tc, currentSessionId)
                    exec.card?.let { callbacks.onActionCard(it) }
                    respParts.put(
                        JSONObject().put("functionResponse", JSONObject().put("name", tc.name).put("response", exec.json))
                    )
                    if (out.toolCalls.size == 1 && tc.name == "nhacquan_bridge" && exec.json.optBoolean("ok", false)) {
                        val nqAction = runCatching { JSONObject(tc.argsJson).optString("action") }.getOrDefault("")
                        if (shouldSuppressTtsForNhacQuan(nqAction, tc.argsJson, exec.json)) {
                            callbacks.onSuppressTts()
                        }
                        leafDirectReply = exec.json.optString("message").trim().takeIf { it.isNotEmpty() }
                    }
                }
                if (leafDirectReply != null) {
                    if (accumulatedText.isEmpty()) {
                        callbacks.onDelta(leafDirectReply)
                        accumulatedText.append(leafDirectReply)
                    }
                    break
                }
                contents.put(JSONObject().put("role", "user").put("parts", respParts))
            } else {
                // XML tool call roundtrip (for Gemma 4 or models without native functionCalling)
                contents.put(JSONObject().put("role", "model").put("parts", JSONArray().put(JSONObject().put("text", out.text))))
                val obs = StringBuilder("Kết quả công cụ:\n")
                var leafDirectReply: String? = null
                for (tc in effectiveCalls) {
                    callbacks.onToolStatus(YueAgentTools.statusLabelFor(tc.name, isVi))
                    val exec = YueAgentTools.execute(ctx, tc, currentSessionId)
                    exec.card?.let { callbacks.onActionCard(it) }
                    obs.append("[").append(tc.name).append("]: ").append(exec.json.toString()).append('\n')
                    if (effectiveCalls.size == 1 && tc.name == "nhacquan_bridge" && exec.json.optBoolean("ok", false)) {
                        val nqAction = runCatching { JSONObject(tc.argsJson).optString("action") }.getOrDefault("")
                        if (shouldSuppressTtsForNhacQuan(nqAction, tc.argsJson, exec.json)) {
                            callbacks.onSuppressTts()
                        }
                        leafDirectReply = exec.json.optString("message").trim().takeIf { it.isNotEmpty() }
                    }
                }
                if (leafDirectReply != null) {
                    callbacks.onDelta(leafDirectReply)
                    accumulatedText.append(leafDirectReply)
                    break
                }
                contents.put(JSONObject().put("role", "user").put("parts", JSONArray().put(JSONObject().put("text", obs.toString()))))
            }
        }
        callbacks.onToolStatus("")
        return accumulatedText.toString()
    }

    private suspend fun streamGeminiStepWithFallback(
        ctx: Context,
        apiKey: String,
        contents: JSONArray,
        systemPrompt: String,
        toolGroups: Set<YueAgentTools.ToolGroup>,
        callbacks: StreamCallbacks,
        tier: AiModelTier = YueAiKeyStore.getTier(ctx)
    ): StepOutput {
        val customModel = if (YueAiKeyStore.getProvider(ctx) == AiProvider.GEMINI) YueAiKeyStore.getCustomModel(ctx) else ""
        val sticky = if (customModel.isBlank()) stickyGeminiByTier[tier].orEmpty() else ""
        val baseModels = buildList {
            if (customModel.isNotBlank()) add(customModel)
            if (sticky.isNotBlank() && !contains(sticky)) add(sticky)
            for (m in YueAiEcosystemKnowledge.recommendedModels(ctx, AiProvider.GEMINI, tier)) {
                if (!contains(m)) add(m)
            }
        }
        var modelsToTry = deprioritizeDegraded(baseModels)
        var lastErr: AiException? = null
        var saw404 = false

        for (attempt in 0..1) {
            for (model in modelsToTry) {
                if (!currentCoroutineContext().isActive) throw AiException(499, "CANCELLED")
                try {
                    callbacks.onModelSelected(model)
                    val out = executeGeminiSse(ctx, apiKey, model, contents, systemPrompt, toolGroups, callbacks, tier)
                    if (customModel.isBlank()) stickyGeminiByTier[tier] = model
                    return out
                } catch (e: AiException) {
                    if (sticky == model) stickyGeminiByTier.remove(tier, model)
                    lastErr = e
                    Log.w(TAG, "Gemini model=$model failed status=${e.statusCode}")
                    if (e.statusCode == 499 || e.statusCode == 401 || e.statusCode == 403) throw e
                    if (e.statusCode == 404) saw404 = true
                    if (e.statusCode == 429 || e.statusCode == 404 || e.statusCode == 503 || e.statusCode == 400) {
                        markModelDegraded(model)
                    }
                } catch (e: Exception) {
                    if (!currentCoroutineContext().isActive) throw AiException(499, "CANCELLED")
                    Log.w(TAG, "Gemini model=$model netErr=${e.message}")
                    markModelDegraded(model)
                    lastErr = AiException(504, e.message ?: "Network timeout")
                }
            }
            val shouldDiscover = attempt == 0 && (
                saw404 ||
                    lastErr?.statusCode == 429 ||
                    lastErr?.statusCode == 503 ||
                    lastErr?.statusCode == 504
                )
            if (shouldDiscover) {
                val discovered = discoverGeminiFallbackModels(apiKey, modelsToTry)
                if (discovered.isNotEmpty()) {
                    modelsToTry = discovered
                    continue
                }
            }
            break
        }
        throw lastErr ?: AiException(500, "Gemini request failed")
    }

    private fun buildThinkingConfig(modelName: String, tier: AiModelTier): JSONObject? {
        if (modelName.contains("flash-lite", ignoreCase = true) || modelName.startsWith("gemma-", ignoreCase = true)) {
            return null
        }
        if (modelName.startsWith("gemini-4", ignoreCase = true) || modelName.startsWith("gemini-3", ignoreCase = true)) {
            // Reasoning models such as gemini-4-hydrogen / -pro reject MINIMAL and require >= LOW
            val supportsMinimal = modelName.contains("flash", ignoreCase = true)
            val level = if (tier == AiModelTier.SMART || !supportsMinimal) "low" else "minimal"
            return JSONObject().put("thinkingLevel", level)
        }
        return JSONObject().put("thinkingBudget", 0)
    }

    private suspend fun executeGeminiSse(
        ctx: Context,
        apiKey: String,
        model: String,
        contents: JSONArray,
        systemPrompt: String,
        toolGroups: Set<YueAgentTools.ToolGroup>,
        callbacks: StreamCallbacks,
        tier: AiModelTier = YueAiKeyStore.getTier(ctx)
    ): StepOutput {
        val url = "${AiProvider.GEMINI.defaultBaseUrl}/v1beta/models/$model:streamGenerateContent?alt=sse&key=$apiKey"
        val isGemma = model.startsWith("gemma-", ignoreCase = true)

        val genConfig = JSONObject()
            .put("temperature", 0.7)
            .put("maxOutputTokens", if (tier == AiModelTier.SMART) 2048 else 1024)
        buildThinkingConfig(model, tier)?.let { genConfig.put("thinkingConfig", it) }

        val effectiveContents: JSONArray
        val body = JSONObject().put("generationConfig", genConfig)

        if (isGemma) {
            // Gemma models reject systemInstruction & JSON tools; fold instructions + XML tools into first user turn
            effectiveContents = JSONArray(contents.toString())
            val firstObj = effectiveContents.optJSONObject(0)
            if (firstObj != null && firstObj.optString("role") == "user") {
                val firstParts = firstObj.optJSONArray("parts")
                val origText = firstParts?.optJSONObject(0)?.optString("text").orEmpty()
                val xmlSpec = YueAgentTools.xmlToolInstructions(toolGroups)
                val prefix = if (xmlSpec.isNotBlank()) "$systemPrompt\n\n$xmlSpec" else systemPrompt
                firstParts?.optJSONObject(0)?.put("text", "$prefix\n\n$origText")
            }
            body.put("contents", effectiveContents)
        } else {
            effectiveContents = contents
            body.put("contents", effectiveContents)
            body.put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", systemPrompt))))
            if (toolGroups.isNotEmpty()) {
                val decls = YueAgentTools.geminiFunctionDeclarations(toolGroups)
                if (decls.length() > 0) {
                    body.put("tools", JSONArray().put(JSONObject().put("functionDeclarations", decls)))
                }
            }
        }

        return try {
            sendGeminiSseRequest(url, model, body, callbacks)
        } catch (e: AiException) {
            // Retry once without thinkingConfig if the target model rejects our thinkingConfig hint
            if (e.statusCode == 400 && genConfig.has("thinkingConfig") &&
                (e.message?.contains("thinking", ignoreCase = true) == true)
            ) {
                genConfig.remove("thinkingConfig")
                sendGeminiSseRequest(url, model, body, callbacks)
            } else {
                throw e
            }
        }
    }

    private suspend fun sendGeminiSseRequest(
        url: String,
        model: String,
        body: JSONObject,
        callbacks: StreamCallbacks
    ): StepOutput {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = CONNECT_TIMEOUT_MS
            readTimeout = READ_TIMEOUT_MS
            doOutput = true
            setRequestProperty("Content-Type", "application/json; charset=utf-8")
        }

        val fullText = StringBuilder()
        val toolCalls = ArrayList<YueAgentTools.ToolCall>()
        try {
            conn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            val code = conn.responseCode
            if (code !in 200..299) {
                val errBody = runCatching { conn.errorStream?.bufferedReader()?.use { it.readText() } ?: "" }.getOrDefault("")
                throw AiException(code, "$model ($code): ${errBody.take(180)}")
            }
            BufferedReader(InputStreamReader(conn.inputStream, Charsets.UTF_8)).use { reader ->
                while (currentCoroutineContext().isActive) {
                    val line = reader.readLine() ?: break
                    val trimmed = line.trim()
                    if (!trimmed.startsWith("data:")) continue
                    val jsonStr = trimmed.removePrefix("data:").trim()
                    if (jsonStr.isEmpty() || jsonStr == "[DONE]") continue
                    val evRaw = if (YueNative.ensureLoaded()) YueNative.nativeAiParseSseEvent("gemini", jsonStr) else ""
                    if (evRaw.isEmpty()) continue
                    val events = runCatching { JSONObject(evRaw).optJSONArray("events") }.getOrNull() ?: continue
                    for (ei in 0 until events.length()) {
                        val ev = events.optJSONObject(ei) ?: continue
                        when (ev.optString("type")) {
                            "text" -> {
                                val t = ev.optString("text")
                                if (t.isNotEmpty()) {
                                    fullText.append(t)
                                    // Avoid streaming raw <tool_call> tags when XML tool calling triggers
                                    if (!fullText.contains("<tool_call>")) callbacks.onDelta(t)
                                }
                            }
                            "tool_call" -> {
                                val name = ev.optString("name")
                                if (name.isNotEmpty()) {
                                    toolCalls.add(
                                        YueAgentTools.ToolCall(
                                            id = ev.optString("id"),
                                            name = name,
                                            argsJson = ev.optString("args_chunk", "{}"),
                                            thoughtSignature = ev.optString("thought_sig", "")
                                        )
                                    )
                                }
                            }
                        }
                    }
                }
            }
        } finally {
            conn.disconnect()
        }
        return StepOutput(fullText.toString(), toolCalls, model)
    }

    private fun discoverGeminiFallbackModels(apiKey: String, alreadyTried: List<String>): List<String> {
        val url = "${AiProvider.GEMINI.defaultBaseUrl}/v1beta/models?key=$apiKey"
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(url).openConnection() as HttpURLConnection).apply {
                connectTimeout = 6_000
                readTimeout = 8_000
            }
            if (conn.responseCode != 200) return emptyList()
            val body = conn.inputStream.bufferedReader().use { it.readText() }
            val arr = JSONObject(body).optJSONArray("models") ?: return emptyList()
            val out = ArrayList<String>()
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val name = obj.optString("name").removePrefix("models/")
                val methods = obj.optJSONArray("supportedGenerationMethods")?.toString() ?: ""
                if ((name.startsWith("gemini-") || name.startsWith("gemma-4")) &&
                    methods.contains("generateContent") &&
                    !alreadyTried.contains(name) &&
                    !name.startsWith("gemini-2.0") &&
                    !name.startsWith("gemini-2.5") &&
                    name != "gemini-flash-latest" &&
                    name != "gemini-pro-latest" &&
                    !name.contains("embedding", ignoreCase = true) &&
                    !name.contains("-tts", ignoreCase = true) &&
                    !name.contains("-image", ignoreCase = true) &&
                    !name.contains("customtools", ignoreCase = true)
                ) {
                    out.add(name)
                }
            }
            out.sortedBy {
                when {
                    it.contains("3.5-flash-lite", ignoreCase = true) -> 0
                    it.contains("flash-lite-latest", ignoreCase = true) -> 1
                    it.contains("flash-lite", ignoreCase = true) -> 2
                    else -> 3
                }
            }.take(4)
        } catch (_: Exception) {
            emptyList()
        } finally {
            conn?.disconnect()
        }
    }

    private suspend fun runOpenAiAgent(
        ctx: Context,
        provider: AiProvider,
        apiKey: String,
        prompt: String,
        history: List<AiMessage>,
        systemPrompt: String,
        imageBase64: String?,
        enableTools: Boolean,
        currentSessionId: Long,
        callbacks: StreamCallbacks
    ): String {
        val baseUrl = if (provider == AiProvider.CUSTOM) {
            YueAiKeyStore.getCustomBaseUrl(ctx).ifBlank { throw AiException(400, "MISSING_CUSTOM_URL") }
        } else {
            provider.defaultBaseUrl
        }
        if (!baseUrl.startsWith("https://") &&
            !(provider == AiProvider.CUSTOM && (baseUrl.startsWith("http://127.0.0.1") || baseUrl.startsWith("http://localhost")))
        ) {
            throw AiException(400, "HTTPS_REQUIRED")
        }

        val configuredTier = YueAiKeyStore.getTier(ctx)
        val hasImage = !imageBase64.isNullOrBlank()
        val hasPageContext = systemPrompt.contains("<untrusted_screen_context>")
        val tier = resolveStepTier(configuredTier, prompt, hasImage, hasPageContext)
        if (prompt.contains("nhạc quán", ignoreCase = true) ||
            prompt.contains("nhac quan", ignoreCase = true) ||
            prompt.contains("tri âm", ignoreCase = true) ||
            prompt.contains("tri am", ignoreCase = true) ||
            prompt.contains("chiếu âm", ignoreCase = true) ||
            prompt.contains("chieu am", ignoreCase = true) ||
            prompt.contains("chiếu ảnh", ignoreCase = true) ||
            prompt.contains("chieu anh", ignoreCase = true)
        ) {
            kotlinx.coroutines.CoroutineScope(Dispatchers.IO).launch {
                YueEcosystemBridge.warmup(ctx)
            }
        }
        val historyLimit = if (tier == AiModelTier.SMART) 8 else 6
        val webSearchForced = YueAiKeyStore.isSearchGroundingEnabled(ctx)
        var toolGroups = if (enableTools) {
            YueAgentTools.selectRelevantGroups(
                effectiveIntentQuery(prompt, history),
                webSearchForced,
                tier == AiModelTier.SMART
            )
        } else emptySet()

        val xmlSpec = if (toolGroups.isNotEmpty()) YueAgentTools.xmlToolInstructions(toolGroups) else ""
        val messages = JSONArray()
        messages.put(JSONObject().put("role", "system").put("content", if (xmlSpec.isNotBlank()) "$systemPrompt\n\n$xmlSpec" else systemPrompt))
        for (m in history.takeLast(historyLimit)) {
            if (m.content.isBlank()) continue
            val compact = if (m.content.length > 650) m.content.take(650) + "..." else m.content
            messages.put(JSONObject().put("role", m.role).put("content", compact))
        }
        if (!imageBase64.isNullOrBlank()) {
            val contentArr = JSONArray()
                .put(JSONObject().put("type", "text").put("text", prompt))
                .put(JSONObject().put("type", "image_url").put("image_url", JSONObject().put("url", "data:image/jpeg;base64,$imageBase64")))
            messages.put(JSONObject().put("role", "user").put("content", contentArr))
        } else {
            messages.put(JSONObject().put("role", "user").put("content", prompt))
        }

        val isVi = Locale.getDefault().language.equals("vi", ignoreCase = true)
        val accumulatedText = StringBuilder()

        for (step in 0 until MAX_AGENT_STEPS) {
            val out = try {
                streamOpenAiStepWithFallback(ctx, provider, baseUrl, apiKey, messages, toolGroups, callbacks, tier)
            } catch (e: AiException) {
                if (toolGroups.isNotEmpty() && e.statusCode == 400 && step == 0) {
                    toolGroups = emptySet()
                    streamOpenAiStepWithFallback(ctx, provider, baseUrl, apiKey, messages, emptySet(), callbacks, tier)
                } else {
                    throw e
                }
            }

            val xmlCalls = if (out.toolCalls.isEmpty() && toolGroups.isNotEmpty() && YueNative.ensureLoaded()) {
                parseXmlCallsFromText(out.text)
            } else null

            val effectiveCalls = if (out.toolCalls.isNotEmpty()) out.toolCalls else xmlCalls?.second.orEmpty()
            val visibleText = xmlCalls?.first ?: out.text
            if (visibleText.isNotEmpty()) accumulatedText.append(visibleText)
            if (effectiveCalls.isEmpty()) break

            if (out.toolCalls.isNotEmpty()) {
                val tcArr = JSONArray()
                for (tc in out.toolCalls) {
                    tcArr.put(
                        JSONObject().put("id", tc.id).put("type", "function")
                            .put("function", JSONObject().put("name", tc.name).put("arguments", tc.argsJson))
                    )
                }
                messages.put(JSONObject().put("role", "assistant").put("content", JSONObject.NULL).put("tool_calls", tcArr))
                for (tc in out.toolCalls) {
                    callbacks.onToolStatus(YueAgentTools.statusLabelFor(tc.name, isVi))
                    val exec = YueAgentTools.execute(ctx, tc, currentSessionId)
                    exec.card?.let { callbacks.onActionCard(it) }
                    messages.put(JSONObject().put("role", "tool").put("tool_call_id", tc.id).put("content", exec.json.toString()))
                }
            } else {
                messages.put(JSONObject().put("role", "assistant").put("content", out.text))
                val obs = StringBuilder("Kết quả công cụ:\n")
                for (tc in effectiveCalls) {
                    callbacks.onToolStatus(YueAgentTools.statusLabelFor(tc.name, isVi))
                    val exec = YueAgentTools.execute(ctx, tc, currentSessionId)
                    exec.card?.let { callbacks.onActionCard(it) }
                    obs.append("[").append(tc.name).append("]: ").append(exec.json.toString()).append('\n')
                }
                messages.put(JSONObject().put("role", "user").put("content", obs.toString()))
            }
        }
        callbacks.onToolStatus("")
        return accumulatedText.toString()
    }

    private suspend fun streamOpenAiStepWithFallback(
        ctx: Context,
        provider: AiProvider,
        baseUrl: String,
        apiKey: String,
        messages: JSONArray,
        toolGroups: Set<YueAgentTools.ToolGroup>,
        callbacks: StreamCallbacks,
        tier: AiModelTier = YueAiKeyStore.getTier(ctx)
    ): StepOutput {
        val customModel = if (YueAiKeyStore.getProvider(ctx) == provider) YueAiKeyStore.getCustomModel(ctx) else ""
        val models = deprioritizeDegraded(
            buildList {
                if (customModel.isNotBlank()) add(customModel)
                for (m in YueAiEcosystemKnowledge.recommendedModels(ctx, provider, tier)) {
                    if (!contains(m)) add(m)
                }
            }
        )
        if (models.isEmpty()) throw AiException(400, "MISSING_MODEL")

        var lastErr: AiException? = null
        for (model in models) {
            if (!currentCoroutineContext().isActive) throw AiException(499, "CANCELLED")
            try {
                callbacks.onModelSelected("${provider.displayName} / $model")
                return executeOpenAiSse(ctx, baseUrl, apiKey, model, messages, toolGroups, callbacks, tier)
            } catch (e: AiException) {
                lastErr = e
                Log.w(TAG, "OpenAI provider=${provider.id} model=$model failed status=${e.statusCode}")
                if (e.statusCode == 499 || e.statusCode == 401 || e.statusCode == 403) throw e
                if (e.statusCode == 429 || e.statusCode == 404 || e.statusCode == 503 || e.statusCode == 400) {
                    markModelDegraded(model)
                }
            } catch (e: Exception) {
                if (!currentCoroutineContext().isActive) throw AiException(499, "CANCELLED")
                markModelDegraded(model)
                lastErr = AiException(504, e.message ?: "Network timeout")
            }
        }
        throw lastErr ?: AiException(500, "AI request failed")
    }

    private suspend fun executeOpenAiSse(
        ctx: Context,
        baseUrl: String,
        apiKey: String,
        model: String,
        messages: JSONArray,
        toolGroups: Set<YueAgentTools.ToolGroup>,
        callbacks: StreamCallbacks,
        tier: AiModelTier = YueAiKeyStore.getTier(ctx)
    ): StepOutput {
        val endpoint = if (baseUrl.endsWith("/chat/completions")) baseUrl else "${baseUrl.trimEnd('/')}/chat/completions"
        val body = JSONObject()
            .put("model", model)
            .put("messages", messages)
            .put("temperature", 0.7)
            .put("max_tokens", if (tier == AiModelTier.SMART) 2048 else 1024)
            .put("stream", true)
        if (toolGroups.isNotEmpty()) {
            val toolsArr = YueAgentTools.openAiToolsArray(toolGroups)
            if (toolsArr.length() > 0) body.put("tools", toolsArr)
        }

        val conn = (URL(endpoint).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = CONNECT_TIMEOUT_MS
            readTimeout = READ_TIMEOUT_MS
            doOutput = true
            setRequestProperty("Content-Type", "application/json; charset=utf-8")
            if (apiKey.isNotEmpty()) setRequestProperty("Authorization", "Bearer $apiKey")
        }

        val fullText = StringBuilder()
        val tcIds = HashMap<Int, String>()
        val tcNames = HashMap<Int, String>()
        val tcArgs = HashMap<Int, StringBuilder>()

        try {
            conn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            val code = conn.responseCode
            if (code !in 200..299) {
                val errBody = runCatching { conn.errorStream?.bufferedReader()?.use { it.readText() } ?: "" }.getOrDefault("")
                throw AiException(code, "$model ($code): ${errBody.take(180)}")
            }
            BufferedReader(InputStreamReader(conn.inputStream, Charsets.UTF_8)).use { reader ->
                while (currentCoroutineContext().isActive) {
                    val line = reader.readLine() ?: break
                    val trimmed = line.trim()
                    if (!trimmed.startsWith("data:")) continue
                    val jsonStr = trimmed.removePrefix("data:").trim()
                    if (jsonStr.isEmpty() || jsonStr == "[DONE]") break
                    val evRaw = if (YueNative.ensureLoaded()) YueNative.nativeAiParseSseEvent("openai", jsonStr) else ""
                    if (evRaw.isEmpty()) continue
                    val events = runCatching { JSONObject(evRaw).optJSONArray("events") }.getOrNull() ?: continue
                    for (ei in 0 until events.length()) {
                        val ev = events.optJSONObject(ei) ?: continue
                        when (ev.optString("type")) {
                            "text" -> {
                                val t = ev.optString("text")
                                if (t.isNotEmpty()) {
                                    fullText.append(t)
                                    if (!fullText.contains("<tool_call>")) callbacks.onDelta(t)
                                }
                            }
                            "tool_call" -> {
                                val idx = ev.optInt("index", 0)
                                val id = ev.optString("id")
                                val name = ev.optString("name")
                                val chunk = ev.optString("args_chunk")
                                if (id.isNotEmpty()) tcIds[idx] = id
                                if (name.isNotEmpty()) tcNames[idx] = name
                                if (chunk.isNotEmpty()) tcArgs.getOrPut(idx) { StringBuilder() }.append(chunk)
                            }
                        }
                    }
                }
            }
        } finally {
            conn.disconnect()
        }

        val calls = tcNames.keys.sorted().mapNotNull { idx ->
            val name = tcNames[idx].orEmpty()
            if (name.isEmpty()) null else YueAgentTools.ToolCall(
                id = tcIds[idx].orEmpty().ifEmpty { "call_$idx" },
                name = name,
                argsJson = tcArgs[idx]?.toString().orEmpty().ifBlank { "{}" }
            )
        }
        return StepOutput(fullText.toString(), calls, model)
    }

    /**
     * Direct cloud STT fallback when device SpeechRecognizer is frozen/unavailable (e.g. Honor PowerGenie):
     * prefers Groq Whisper-large-v3-turbo if configured, otherwise Gemini Flash-Lite inlineData audio/wav.
     */
    suspend fun transcribeAudio(ctx: Context, wavBytes: ByteArray, langTag: String): String = withContext(Dispatchers.IO) {
        if (wavBytes.isEmpty()) return@withContext ""
        val langShort = if (langTag.startsWith("vi", ignoreCase = true)) "vi" else "en"

        // 1. Try Groq Whisper if user configured a Groq key
        val groqKey = orderHealthyKeys(YueAiKeyStore.getKeyPool(ctx, AiProvider.GROQ)).firstOrNull().orEmpty()
        if (groqKey.isNotEmpty()) {
            val groqTxt = runCatching { transcribeWithGroqWhisper(groqKey, wavBytes, langShort) }.getOrDefault("")
            if (groqTxt.isNotBlank()) return@withContext groqTxt
        }

        // 2. Fallback to Gemini Flash-Lite / Flash inlineData audio/wav
        val gemKeys = orderHealthyKeys(YueAiKeyStore.getKeyPool(ctx, AiProvider.GEMINI))
        if (gemKeys.isEmpty()) return@withContext ""
        val b64 = android.util.Base64.encodeToString(wavBytes, android.util.Base64.NO_WRAP)
        val prompt = "Transcribe ONLY the spoken words in this audio verbatim ($langTag). Output plain text only, no quotes or commentary. If there is no clear speech, return an empty string."
        val models = deprioritizeDegraded(listOf("gemini-3.5-flash-lite", "gemini-flash-lite-latest", "gemini-3.1-flash-lite-preview"))

        for (key in gemKeys) {
            for (m in models) {
                val res = runCatching {
                    val url = "${AiProvider.GEMINI.defaultBaseUrl}/v1beta/models/$m:generateContent?key=$key"
                    val payload = JSONObject()
                        .put(
                            "contents",
                            JSONArray().put(
                                JSONObject().put("role", "user").put(
                                    "parts",
                                    JSONArray()
                                        .put(JSONObject().put("inlineData", JSONObject().put("mimeType", "audio/wav").put("data", b64)))
                                        .put(JSONObject().put("text", prompt))
                                )
                            )
                        )
                        .put("generationConfig", JSONObject().put("temperature", 0.0).put("maxOutputTokens", 80))
                    val conn = (URL(url).openConnection() as HttpURLConnection).apply {
                        requestMethod = "POST"
                        connectTimeout = 7_000
                        readTimeout = 12_000
                        doOutput = true
                        setRequestProperty("Content-Type", "application/json; charset=utf-8")
                    }
                    try {
                        conn.outputStream.use { it.write(payload.toString().toByteArray(Charsets.UTF_8)) }
                        if (conn.responseCode !in 200..299) {
                            if (conn.responseCode == 429) markModelDegraded(m)
                            return@runCatching ""
                        }
                        val json = JSONObject(conn.inputStream.bufferedReader().use { it.readText() })
                        val parts = json.optJSONArray("candidates")?.optJSONObject(0)?.optJSONObject("content")?.optJSONArray("parts")
                        val sb = StringBuilder()
                        if (parts != null) {
                            for (i in 0 until parts.length()) {
                                val p = parts.optJSONObject(i) ?: continue
                                if (p.optBoolean("thought", false)) continue
                                sb.append(p.optString("text"))
                            }
                        }
                        sb.toString().trim().trim('"', '\'')
                    } finally {
                        conn.disconnect()
                    }
                }.getOrDefault("")
                if (res.isNotBlank()) return@withContext res
            }
        }
        ""
    }

    private fun transcribeWithGroqWhisper(apiKey: String, wavBytes: ByteArray, langShort: String): String {
        val boundary = "----YueBoundary${System.currentTimeMillis()}"
        val url = "${AiProvider.GROQ.defaultBaseUrl}/audio/transcriptions"
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 7_000
            readTimeout = 12_000
            doOutput = true
            setRequestProperty("Authorization", "Bearer $apiKey")
            setRequestProperty("Content-Type", "multipart/form-data; boundary=$boundary")
        }
        return try {
            conn.outputStream.use { out ->
                fun writeField(name: String, value: String) {
                    out.write("--$boundary\r\nContent-Disposition: form-data; name=\"$name\"\r\n\r\n$value\r\n".toByteArray())
                }
                writeField("model", "whisper-large-v3-turbo")
                writeField("language", langShort)
                out.write("--$boundary\r\nContent-Disposition: form-data; name=\"file\"; filename=\"voice.wav\"\r\nContent-Type: audio/wav\r\n\r\n".toByteArray())
                out.write(wavBytes)
                out.write("\r\n--$boundary--\r\n".toByteArray())
            }
            if (conn.responseCode !in 200..299) return ""
            val obj = JSONObject(conn.inputStream.bufferedReader().use { it.readText() })
            obj.optString("text").trim()
        } finally {
            conn.disconnect()
        }
    }

    private fun parseXmlCallsFromText(text: String): Pair<String, List<YueAgentTools.ToolCall>>? {
        val raw = YueNative.nativeAiExtractXmlToolCalls(text)
        if (raw.isEmpty()) return null
        return runCatching {
            val obj = JSONObject(raw)
            val cleanText = obj.optString("clean_text", "")
            val arr = obj.optJSONArray("calls") ?: return null
            val calls = ArrayList<YueAgentTools.ToolCall>()
            for (i in 0 until arr.length()) {
                val c = arr.optJSONObject(i) ?: continue
                val name = c.optString("name")
                if (name.isNotBlank()) {
                    calls.add(YueAgentTools.ToolCall("xml_$i", name, c.optString("args_json", "{}")))
                }
            }
            if (calls.isEmpty()) null else cleanText to calls
        }.getOrNull()
    }
}
