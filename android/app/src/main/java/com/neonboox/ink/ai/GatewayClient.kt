package com.neonboox.ink.ai

import android.util.Base64
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.sse.EventSource
import okhttp3.sse.EventSourceListener
import okhttp3.sse.EventSources
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

sealed interface StreamEvent {
    data class Started(val taskId: String, val provider: String, val accessLevel: String) : StreamEvent
    data class Delta(val text: String) : StreamEvent
    data class ToolStart(val tool: String, val argsJson: String) : StreamEvent
    data class ToolResult(val tool: String, val summary: String) : StreamEvent
    data class Done(val taskId: String, val fullText: String, val inputTokens: Int, val outputTokens: Int) : StreamEvent
    data class Failed(val message: String) : StreamEvent
    data object Cancelled : StreamEvent
}

data class GatewayHealth(
    val reachable: Boolean,
    val accessLevel: String = "direct",
    val configuredProviders: List<String> = emptyList(),
    val detectedLocalModel: String? = null,
    val error: String? = null,
)

data class RecoveredGatewayTask(
    val taskId: String,
    val status: String,
    val responseText: String,
    val inputTokens: Int = 0,
    val outputTokens: Int = 0,
    val error: String? = null,
)

interface CancellableRequest {
    fun cancel()
}

class GatewayClient(private val settingsStore: SettingsStore) {
    companion object {
        private const val TAG = "InkGatewayClient"
        /** Default Claude model for direct API use. Claude ids retire over time; keep this current. */
        const val DEFAULT_CLAUDE_MODEL = "claude-sonnet-5-5"
    }

    private val jsonMedia = "application/json; charset=utf-8".toMediaType()
    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        // Streams send tokens or keep-alive pings well inside this; a silent socket is a dead one.
        .readTimeout(180, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .build()

    private fun withBearer(builder: Request.Builder, secret: String): Request.Builder {
        if (secret.isNotBlank()) {
            builder.header("Authorization", "Bearer $secret")
        }
        return builder
    }

    private fun normalizeOpenAiBase(raw: String): String {
        val trimmed = raw.trim().trimEnd('/')
        return when {
            trimmed.endsWith("/v1") -> trimmed
            trimmed.contains("/compatible-mode/v1") -> trimmed
            else -> "$trimmed/v1"
        }
    }

    /** Checks the connection for [cfg] (the stored settings unless given). */
    suspend fun checkHealth(cfg: GatewayConfig = settingsStore.load()): GatewayHealth = withContext(Dispatchers.IO) {
        if (cfg.connectionMode == "direct") {
            val configured = buildList {
                if (cfg.anthropicApiKey.isNotBlank()) add("anthropic")
                if (cfg.openAiApiKey.isNotBlank()) add("openai")
                if (cfg.deepSeekApiKey.isNotBlank()) add("deepseek")
                if (cfg.qwenApiKey.isNotBlank()) add("qwen")
                if (cfg.geminiApiKey.isNotBlank()) add("gemini")
                if (cfg.localServerUrl.isNotBlank()) add("local")
                if (cfg.compatApiKey.isNotBlank()) add(COMPAT_PROVIDER)
            }

            when (cfg.preferredProvider) {
                "anthropic" -> {
                    if (cfg.anthropicApiKey.isBlank()) {
                        return@withContext GatewayHealth(false, accessLevel = "Claude", error = "Add your Claude API key")
                    }
                    return@withContext runCatching {
                        val req = Request.Builder()
                            .url("https://api.anthropic.com/v1/models")
                            .header("x-api-key", cfg.anthropicApiKey)
                            .header("anthropic-version", "2023-06-01")
                            .get()
                            .build()
                        client.newCall(req).execute().use { resp ->
                            if (resp.isSuccessful) GatewayHealth(true, accessLevel = "Claude verified", configuredProviders = configured)
                            else GatewayHealth(false, accessLevel = "Claude", error = "Claude HTTP ${resp.code} (check key)")
                        }
                    }.getOrElse {
                        GatewayHealth(false, accessLevel = "Claude", error = it.message ?: "Claude unreachable")
                    }
                }
                "openai" -> {
                    if (cfg.openAiApiKey.isBlank()) {
                        return@withContext GatewayHealth(false, accessLevel = "GPT", error = "Add your OpenAI API key")
                    }
                    val model = ProviderModels.effectiveModel("openai", cfg.directModel)
                    return@withContext runCatching {
                        val req = withBearer(
                            Request.Builder().url("https://api.openai.com/v1/models/$model").get(),
                            cfg.openAiApiKey
                        ).build()
                        client.newCall(req).execute().use { resp ->
                            if (resp.isSuccessful) GatewayHealth(true, accessLevel = "GPT verified ($model)", configuredProviders = configured)
                            else GatewayHealth(false, accessLevel = "GPT", error = "OpenAI HTTP ${resp.code} (check key/model)")
                        }
                    }.getOrElse {
                        GatewayHealth(false, accessLevel = "GPT", error = it.message ?: "OpenAI unreachable")
                    }
                }
                "deepseek" -> {
                    if (cfg.deepSeekApiKey.isBlank()) {
                        return@withContext GatewayHealth(false, accessLevel = "DeepSeek", error = "Add your DeepSeek API key")
                    }
                    return@withContext runCatching {
                        val req = withBearer(Request.Builder().url("https://api.deepseek.com/models").get(), cfg.deepSeekApiKey).build()
                        client.newCall(req).execute().use { resp ->
                            if (resp.isSuccessful) GatewayHealth(true, accessLevel = "DeepSeek verified", configuredProviders = configured)
                            else GatewayHealth(false, accessLevel = "DeepSeek", error = "DeepSeek HTTP ${resp.code} (check key)")
                        }
                    }.getOrElse {
                        GatewayHealth(false, accessLevel = "DeepSeek", error = it.message ?: "DeepSeek unreachable")
                    }
                }
                "qwen" -> {
                    if (cfg.qwenApiKey.isBlank()) {
                        return@withContext GatewayHealth(false, accessLevel = "Qwen", error = "Add your Qwen API key")
                    }
                    return@withContext runCatching {
                        val req = withBearer(
                            Request.Builder().url("https://dashscope-intl.aliyuncs.com/compatible-mode/v1/models").get(),
                            cfg.qwenApiKey
                        ).build()
                        client.newCall(req).execute().use { resp ->
                            if (resp.isSuccessful) GatewayHealth(true, accessLevel = "Qwen verified", configuredProviders = configured)
                            else GatewayHealth(false, accessLevel = "Qwen", error = "Qwen HTTP ${resp.code} (check key)")
                        }
                    }.getOrElse {
                        GatewayHealth(false, accessLevel = "Qwen", error = it.message ?: "Qwen unreachable")
                    }
                }
                "gemini" -> {
                    if (cfg.geminiApiKey.isBlank()) {
                        return@withContext GatewayHealth(false, accessLevel = "Gemini", error = "Add your Gemini API key")
                    }
                    val model = ProviderModels.effectiveModel("gemini", cfg.directModel)
                    return@withContext runCatching {
                        val req = Request.Builder()
                            .url("https://generativelanguage.googleapis.com/v1beta/models/$model")
                            .header("x-goog-api-key", cfg.geminiApiKey)
                            .get()
                            .build()
                        client.newCall(req).execute().use { resp ->
                            if (resp.isSuccessful) GatewayHealth(true, accessLevel = "Gemini verified ($model)", configuredProviders = configured)
                            else GatewayHealth(false, accessLevel = "Gemini", error = "Gemini HTTP ${resp.code} (check key/model)")
                        }
                    }.getOrElse {
                        GatewayHealth(false, accessLevel = "Gemini", error = it.message ?: "Gemini unreachable")
                    }
                }
                COMPAT_PROVIDER -> {
                    val preset = AiPresets.byId(cfg.compatPresetId)
                        ?: return@withContext GatewayHealth(false, accessLevel = "Free AI", error = "Pick a free AI service in AI setup")
                    if (cfg.compatApiKey.isBlank()) {
                        return@withContext GatewayHealth(false, accessLevel = preset.label, error = "Add your ${preset.label} key")
                    }
                    if (preset.needsAccountId && cfg.compatAccountId.isBlank()) {
                        return@withContext GatewayHealth(false, accessLevel = preset.label, error = "Add your ${preset.label} account id")
                    }
                    val modelsUrl = preset.resolvedBaseUrl(cfg.compatAccountId).trimEnd('/') + "/models"
                    return@withContext runCatching {
                        val req = withBearer(Request.Builder().url(modelsUrl).get(), cfg.compatApiKey).build()
                        client.newCall(req).execute().use { resp ->
                            if (resp.isSuccessful) GatewayHealth(true, accessLevel = "${preset.label} verified", configuredProviders = configured)
                            else GatewayHealth(false, accessLevel = preset.label, error = "${preset.label} HTTP ${resp.code} (check key)")
                        }
                    }.getOrElse {
                        GatewayHealth(false, accessLevel = preset.label, error = it.message ?: "${preset.label} unreachable")
                    }
                }
                "local" -> {
                    if (cfg.localServerUrl.isBlank()) {
                        return@withContext GatewayHealth(false, accessLevel = "local Mac", error = "Enter LM Studio / llama.cpp / oMLX URL")
                    }
                    val base = normalizeOpenAiBase(cfg.localServerUrl)
                    return@withContext runCatching {
                        val req = withBearer(Request.Builder().url("$base/models").get(), cfg.pairingCode).build()
                        client.newCall(req).execute().use { resp ->
                            val body = resp.body?.string().orEmpty()
                            if (!resp.isSuccessful) {
                                return@withContext GatewayHealth(false, accessLevel = "local Mac", error = "Local server HTTP ${resp.code} at $base/models")
                            }
                            // First model that can write replies (LM Studio often lists an embedding model first).
                            val firstModel = ModelSwitcher.parseModelIds(body)
                                .firstOrNull { !ModelSwitcher.isEmbeddingModel(it) }
                            val chosen = cfg.localModelName.takeUnless { it.isBlank() || it == ProviderModels.LOCAL_PLACEHOLDER_MODEL }
                            if (!firstModel.isNullOrBlank() && chosen == null) {
                                // Fill only the name, and only if Local Mac is still in use without one:
                                // settings saved since this check began (a new pick, a key) are kept.
                                settingsStore.update { now ->
                                    val unnamed = now.localModelName.isBlank() || now.localModelName == ProviderModels.LOCAL_PLACEHOLDER_MODEL
                                    if (now.connectionMode == "direct" && now.preferredProvider == "local" && unnamed) {
                                        now.copy(localModelName = firstModel)
                                    } else null
                                }
                            }
                            val shown = chosen ?: firstModel
                            GatewayHealth(
                                reachable = true,
                                accessLevel = if (!shown.isNullOrBlank()) "local: $shown" else "local Mac ready",
                                configuredProviders = configured,
                                detectedLocalModel = firstModel
                            )
                        }
                    }.getOrElse {
                        GatewayHealth(false, accessLevel = "local Mac", error = "Cannot reach $base (${it.message})")
                    }
                }
                // A name the tablet cannot run itself is never reported as working (see streamAsk).
                else -> return@withContext if (configured.isEmpty()) {
                    GatewayHealth(false, accessLevel = "direct", error = "Add an API key or Local Mac URL in AI & privacy")
                } else {
                    GatewayHealth(false, accessLevel = "direct", configuredProviders = configured, error = "Pick a model in AI & privacy")
                }
            }
        }

        if (cfg.baseUrl.isBlank()) {
            return@withContext GatewayHealth(false, error = "Gateway URL not configured")
        }
        runCatching {
            val healthReq = Request.Builder().url("${cfg.baseUrl}/health").get().build()
            client.newCall(healthReq).execute().use { resp ->
                if (!resp.isSuccessful) return@withContext GatewayHealth(false, error = "HTTP ${resp.code}")
                val obj = JSONObject(resp.body?.string() ?: "{}")
                val providersObj = obj.optJSONObject("providers")
                val configured = mutableListOf<String>()
                providersObj?.keys()?.forEach { k ->
                    if (providersObj.optJSONObject(k)?.optBoolean("configured") == true) configured.add(k)
                }
                // Verify bearer pairing secret against authenticated /v1/capabilities endpoint
                val capReq = withBearer(Request.Builder().url("${cfg.baseUrl}/v1/capabilities").get(), cfg.pairingCode).build()
                client.newCall(capReq).execute().use { capResp ->
                    if (capResp.code == 401) {
                        return@withContext GatewayHealth(false, error = "Gateway reachable, but pairing secret was rejected (401)")
                    }
                    if (!capResp.isSuccessful) {
                        return@withContext GatewayHealth(false, error = "Gateway capabilities HTTP ${capResp.code}")
                    }
                }
                GatewayHealth(
                    reachable = true,
                    accessLevel = obj.optString("accessLevel", "isolated"),
                    configuredProviders = configured
                )
            }
        }.getOrElse {
            GatewayHealth(false, error = it.message ?: "Offline")
        }
    }

    /** Short timeouts for the model switcher, which waits on these while its panel is open. */
    private val listClient: OkHttpClient by lazy {
        client.newBuilder()
            .connectTimeout(3, TimeUnit.SECONDS)
            .readTimeout(5, TimeUnit.SECONDS)
            .callTimeout(6, TimeUnit.SECONDS)
            .build()
    }

    /**
     * Model ids the Local Mac server lists at <localServerUrl>/models (embedding models included;
     * the switcher hides them), or null when the server cannot be reached.
     */
    suspend fun fetchLocalModels(cfg: GatewayConfig = settingsStore.load()): List<String>? = withContext(Dispatchers.IO) {
        if (cfg.localServerUrl.isBlank()) return@withContext null
        val base = normalizeOpenAiBase(cfg.localServerUrl)
        // The model list needs no credential. The pairing secret goes along only while Local Mac
        // is the AI in use, exactly as its health check and chat requests already send it.
        val secret = if (cfg.preferredProvider == "local") cfg.pairingCode else ""
        runCatching {
            val req = withBearer(Request.Builder().url("$base/models").get(), secret).build()
            listClient.newCall(req).execute().use { resp ->
                if (resp.isSuccessful) ModelSwitcher.parseModelIds(resp.body?.string().orEmpty()) else null
            }
        }.getOrNull()
    }

    /**
     * Providers the Mac gateway holds keys for (name -> model it runs), from its /health reply, or
     * null when the gateway cannot be reached.
     */
    suspend fun fetchGatewayProviders(cfg: GatewayConfig = settingsStore.load()): Map<String, String>? = withContext(Dispatchers.IO) {
        if (cfg.baseUrl.isBlank()) return@withContext null
        runCatching {
            val req = Request.Builder().url("${cfg.baseUrl.trimEnd('/')}/health").get().build()
            listClient.newCall(req).execute().use { resp ->
                if (resp.isSuccessful) ModelSwitcher.parseGatewayProviders(resp.body?.string().orEmpty()) else null
            }
        }.getOrNull()
    }

    fun streamAsk(
        taskId: String,
        mode: String,
        systemPrompt: String,
        messages: List<Pair<String, String>>,
        imagesBase64: List<Pair<String, String>> = emptyList(),
        enableTools: Boolean = true,
        onEvent: (StreamEvent) -> Unit,
    ): CancellableRequest {
        val stored = settingsStore.load()
        // Free default + paid key: Coding mode and unreadable photos go to the paid provider.
        val cfg = if (stored.connectionMode == "direct") {
            AiRouting.effectiveConfig(stored, mode, imagesBase64.isNotEmpty())
        } else stored
        return if (cfg.connectionMode == "direct") {
            when (cfg.preferredProvider) {
                COMPAT_PROVIDER -> {
                    val preset = AiPresets.byId(cfg.compatPresetId)
                    if (preset == null || preset.provider != COMPAT_PROVIDER) {
                        onEvent(StreamEvent.Failed("No free AI service chosen. Open Settings -> AI setup."))
                        object : CancellableRequest { override fun cancel() {} }
                    } else if (preset.needsAccountId && cfg.compatAccountId.isBlank()) {
                        onEvent(StreamEvent.Failed("${preset.label} needs your account id. Open Settings -> AI setup."))
                        object : CancellableRequest { override fun cancel() {} }
                    } else {
                        if (!preset.supportsVision) noticeImagesNotSent(preset.label, imagesBase64, onEvent)
                        streamOpenAiCompatible(
                            endpointUrl = preset.chatCompletionsUrl(cfg.compatAccountId),
                            apiKey = cfg.compatApiKey,
                            providerLabel = preset.label,
                            model = preset.modelFor(imagesBase64.isNotEmpty(), cfg.compatModel),
                            supportsVision = preset.supportsVision,
                            taskId = taskId,
                            systemPrompt = systemPrompt,
                            messages = messages,
                            imagesBase64 = if (preset.supportsVision) imagesBase64 else emptyList(),
                            onEvent = onEvent
                        )
                    }
                }
                "anthropic" -> streamDirectAnthropic(cfg, taskId, systemPrompt, messages, imagesBase64, onEvent)
                "gemini" -> callDirectGemini(cfg, taskId, systemPrompt, messages, imagesBase64, onEvent)
                "deepseek" -> {
                    noticeImagesNotSent("DeepSeek", imagesBase64, onEvent)
                    streamOpenAiCompatible(
                        endpointUrl = "https://api.deepseek.com/chat/completions",
                        apiKey = cfg.deepSeekApiKey,
                        providerLabel = "DeepSeek",
                        model = ProviderModels.effectiveModel("deepseek", cfg.directModel),
                        supportsVision = false,
                        taskId = taskId,
                        systemPrompt = systemPrompt,
                        messages = messages,
                        imagesBase64 = emptyList(),
                        onEvent = onEvent
                    )
                }
                "qwen" -> streamOpenAiCompatible(
                    endpointUrl = "https://dashscope-intl.aliyuncs.com/compatible-mode/v1/chat/completions",
                    apiKey = cfg.qwenApiKey,
                    providerLabel = "Qwen",
                    model = ProviderModels.effectiveModel("qwen", cfg.directModel),
                    supportsVision = true,
                    taskId = taskId,
                    systemPrompt = systemPrompt,
                    messages = messages,
                    imagesBase64 = imagesBase64,
                    onEvent = onEvent
                )
                "local" -> {
                    val base = normalizeOpenAiBase(cfg.localServerUrl)
                    streamOpenAiCompatible(
                        endpointUrl = "$base/chat/completions",
                        apiKey = cfg.pairingCode,
                        providerLabel = "Local Mac",
                        model = cfg.localModelName.ifBlank { "local-model" },
                        supportsVision = true,
                        taskId = taskId,
                        systemPrompt = systemPrompt,
                        messages = messages,
                        imagesBase64 = imagesBase64,
                        onEvent = onEvent,
                        allowEmptyKey = true
                    )
                }
                "openai" -> streamOpenAiCompatible(
                    endpointUrl = "https://api.openai.com/v1/chat/completions",
                    apiKey = cfg.openAiApiKey,
                    providerLabel = "GPT",
                    model = ProviderModels.effectiveModel("openai", cfg.directModel),
                    supportsVision = true,
                    taskId = taskId,
                    systemPrompt = systemPrompt,
                    messages = messages,
                    imagesBase64 = imagesBase64,
                    onEvent = onEvent
                )
                // Never fall back to another service (and its key) for a name the tablet cannot run.
                else -> {
                    onEvent(StreamEvent.Failed("No AI model is picked for this tablet. Pick one in Settings -> AI & models."))
                    object : CancellableRequest { override fun cancel() {} }
                }
            }
        } else {
            streamViaGateway(cfg, taskId, mode, systemPrompt, messages, imagesBase64, enableTools, onEvent)
        }
    }

    /** Says so when a provider that cannot read images drops them, as the Mac gateway does. */
    private fun noticeImagesNotSent(label: String, imagesBase64: List<Pair<String, String>>, onEvent: (StreamEvent) -> Unit) {
        if (imagesBase64.isEmpty()) return
        onEvent(StreamEvent.ToolResult("notice", "$label cannot read images, so the attachment was not sent."))
    }

    private fun streamOpenAiCompatible(
        endpointUrl: String,
        apiKey: String,
        providerLabel: String,
        model: String,
        supportsVision: Boolean,
        taskId: String,
        systemPrompt: String,
        messages: List<Pair<String, String>>,
        imagesBase64: List<Pair<String, String>>,
        onEvent: (StreamEvent) -> Unit,
        allowEmptyKey: Boolean = false,
    ): CancellableRequest {
        if (!allowEmptyKey && apiKey.isBlank()) {
            onEvent(StreamEvent.Failed("$providerLabel API key is empty. Add it under Settings -> AI & models."))
            return object : CancellableRequest { override fun cancel() {} }
        }
        val apiMessages = JSONArray()
        if (systemPrompt.isNotBlank()) {
            apiMessages.put(JSONObject().put("role", "system").put("content", systemPrompt))
        }
        messages.forEachIndexed { idx, (role, content) ->
            if (supportsVision && idx == messages.lastIndex && role == "user" && imagesBase64.isNotEmpty()) {
                val parts = JSONArray().put(JSONObject().put("type", "text").put("text", content))
                imagesBase64.forEach { (mime, b64) ->
                    parts.put(
                        JSONObject()
                            .put("type", "image_url")
                            .put("image_url", JSONObject().put("url", "data:$mime;base64,$b64"))
                    )
                }
                apiMessages.put(JSONObject().put("role", "user").put("content", parts))
            } else {
                apiMessages.put(JSONObject().put("role", role).put("content", content))
            }
        }

        val body = JSONObject()
            .put("model", model)
            .put("messages", apiMessages)
            .put("stream", true)

        val req = withBearer(
            Request.Builder()
                .url(endpointUrl)
                .header("Accept", "text/event-stream")
                .post(body.toString().toRequestBody(jsonMedia)),
            apiKey
        ).build()

        Log.i(TAG, "Starting $providerLabel stream -> $endpointUrl (model=$model)")
        onEvent(StreamEvent.Started(taskId, "$providerLabel ($model)", if (allowEmptyKey) "local Mac" else "direct API"))
        val full = StringBuilder()
        var inTok = 0
        var outTok = 0
        val finished = AtomicBoolean(false)
        val cancelled = AtomicBoolean(false)

        val es = EventSources.createFactory(client).newEventSource(req, object : EventSourceListener() {
            override fun onEvent(eventSource: EventSource, id: String?, type: String?, data: String) {
                if (finished.get() || cancelled.get()) return
                if (data.trim() == "[DONE]") {
                    if (finished.compareAndSet(false, true)) {
                        Log.i(TAG, "$providerLabel stream completed (${full.length} chars)")
                        onEvent(StreamEvent.Done(taskId, full.toString(), inTok, outTok))
                    }
                    eventSource.cancel()
                    return
                }
                val obj = runCatching { JSONObject(data) }.getOrNull() ?: return
                obj.optJSONObject("usage")?.let { u ->
                    inTok = u.optInt("prompt_tokens", inTok)
                    outTok = u.optInt("completion_tokens", outTok)
                }
                val deltaObj = obj.optJSONArray("choices")?.optJSONObject(0)?.optJSONObject("delta")
                val delta = if (deltaObj != null && !deltaObj.isNull("content")) deltaObj.optString("content", "") else ""
                if (delta.isNotEmpty()) {
                    full.append(delta)
                    onEvent(StreamEvent.Delta(delta))
                }
            }

            override fun onClosed(eventSource: EventSource) {
                if (cancelled.get()) return
                if (finished.compareAndSet(false, true)) {
                    if (full.isNotEmpty()) {
                        onEvent(StreamEvent.Done(taskId, full.toString(), inTok, outTok))
                    } else {
                        onEvent(StreamEvent.Failed("$providerLabel closed stream with empty reply"))
                    }
                }
            }

            override fun onFailure(eventSource: EventSource, t: Throwable?, response: Response?) {
                if (cancelled.get() || finished.get()) return
                if (full.isNotEmpty()) {
                    // Stream already delivered text before EOF/reset
                    if (finished.compareAndSet(false, true)) {
                        onEvent(StreamEvent.Done(taskId, full.toString(), inTok, outTok))
                    }
                    return
                }
                if (finished.compareAndSet(false, true)) {
                    val errBody = runCatching { response?.body?.string()?.take(240) }.getOrNull()
                    val msg = when {
                        !errBody.isNullOrBlank() -> "$providerLabel HTTP ${response?.code}: $errBody"
                        response?.isSuccessful == true -> t?.message ?: "$providerLabel connection lost"
                        response != null -> "$providerLabel HTTP ${response.code}: ${response.message}"
                        else -> t?.message ?: "$providerLabel connection failed"
                    }
                    Log.e(TAG, "$providerLabel failure: $msg", t)
                    onEvent(StreamEvent.Failed(msg))
                }
            }
        })
        return object : CancellableRequest {
            override fun cancel() {
                cancelled.set(true)
                es.cancel()
            }
        }
    }

    private fun streamDirectAnthropic(
        cfg: GatewayConfig,
        taskId: String,
        systemPrompt: String,
        messages: List<Pair<String, String>>,
        imagesBase64: List<Pair<String, String>>,
        onEvent: (StreamEvent) -> Unit,
    ): CancellableRequest {
        if (cfg.anthropicApiKey.isBlank()) {
            onEvent(StreamEvent.Failed("Claude API key is empty. Add it under Settings -> AI & models."))
            return object : CancellableRequest { override fun cancel() {} }
        }
        // directModel is Claude's own remembered override; anything that is not a Claude id falls back.
        val model = ProviderModels.effectiveModel("anthropic", cfg.directModel)
        val apiMessages = JSONArray()
        messages.forEachIndexed { idx, (role, content) ->
            val mappedRole = if (role == "assistant") "assistant" else "user"
            if (idx == messages.lastIndex && mappedRole == "user" && imagesBase64.isNotEmpty()) {
                val blocks = JSONArray()
                imagesBase64.forEach { (mime, b64) ->
                    blocks.put(
                        JSONObject().put("type", "image").put(
                            "source",
                            JSONObject().put("type", "base64").put("media_type", mime).put("data", b64)
                        )
                    )
                }
                blocks.put(JSONObject().put("type", "text").put("text", content))
                apiMessages.put(JSONObject().put("role", "user").put("content", blocks))
            } else {
                apiMessages.put(JSONObject().put("role", mappedRole).put("content", content))
            }
        }

        val body = JSONObject()
            .put("model", model)
            .put("max_tokens", 4096)
            .put("messages", apiMessages)
            .put("stream", true)
        if (systemPrompt.isNotBlank()) body.put("system", systemPrompt)

        val req = Request.Builder()
            .url("https://api.anthropic.com/v1/messages")
            .header("x-api-key", cfg.anthropicApiKey)
            .header("anthropic-version", "2023-06-01")
            .header("Accept", "text/event-stream")
            .post(body.toString().toRequestBody(jsonMedia))
            .build()

        onEvent(StreamEvent.Started(taskId, "Claude ($model)", "direct API"))
        val full = StringBuilder()
        var inTok = 0
        var outTok = 0
        val finished = AtomicBoolean(false)
        val cancelled = AtomicBoolean(false)

        val es = EventSources.createFactory(client).newEventSource(req, object : EventSourceListener() {
            override fun onEvent(eventSource: EventSource, id: String?, type: String?, data: String) {
                if (finished.get() || cancelled.get()) return
                val obj = runCatching { JSONObject(data) }.getOrNull() ?: return
                when (obj.optString("type")) {
                    "message_start" -> inTok = obj.optJSONObject("message")?.optJSONObject("usage")?.optInt("input_tokens", 0) ?: 0
                    "content_block_delta" -> {
                        val delta = obj.optJSONObject("delta")?.optString("text", "") ?: ""
                        if (delta.isNotEmpty()) {
                            full.append(delta)
                            onEvent(StreamEvent.Delta(delta))
                        }
                    }
                    "message_delta" -> outTok = obj.optJSONObject("usage")?.optInt("output_tokens", outTok) ?: outTok
                    "message_stop" -> {
                        if (finished.compareAndSet(false, true)) {
                            onEvent(StreamEvent.Done(taskId, full.toString(), inTok, outTok))
                        }
                        eventSource.cancel()
                    }
                    // Claude can end a stream with an error event (for example when overloaded).
                    "error" -> {
                        if (finished.compareAndSet(false, true)) {
                            if (full.isNotEmpty()) {
                                onEvent(StreamEvent.Done(taskId, full.toString(), inTok, outTok))
                            } else {
                                val err = obj.optJSONObject("error")?.optString("message").orEmpty()
                                onEvent(StreamEvent.Failed("Claude: ${err.ifBlank { "stream error" }}"))
                            }
                        }
                        eventSource.cancel()
                    }
                }
            }

            override fun onClosed(eventSource: EventSource) {
                if (cancelled.get()) return
                if (finished.compareAndSet(false, true)) {
                    if (full.isNotEmpty()) {
                        onEvent(StreamEvent.Done(taskId, full.toString(), inTok, outTok))
                    } else {
                        onEvent(StreamEvent.Failed("Claude closed the stream with an empty reply"))
                    }
                }
            }

            override fun onFailure(eventSource: EventSource, t: Throwable?, response: Response?) {
                if (cancelled.get() || finished.get()) return
                if (full.isNotEmpty()) {
                    // The connection dropped after text arrived: keep what was written.
                    if (finished.compareAndSet(false, true)) {
                        onEvent(StreamEvent.Done(taskId, full.toString(), inTok, outTok))
                    }
                    return
                }
                if (finished.compareAndSet(false, true)) {
                    val errBody = runCatching { response?.body?.string()?.take(240) }.getOrNull()
                    val msg = when {
                        !errBody.isNullOrBlank() -> "Claude HTTP ${response?.code}: $errBody"
                        response?.isSuccessful == true -> t?.message ?: "Claude connection lost"
                        response != null -> "Claude HTTP ${response.code}: ${response.message}"
                        else -> t?.message ?: "Claude connection failed"
                    }
                    onEvent(StreamEvent.Failed(msg))
                }
            }
        })
        return object : CancellableRequest {
            override fun cancel() {
                cancelled.set(true)
                es.cancel()
            }
        }
    }

    private fun callDirectGemini(
        cfg: GatewayConfig,
        taskId: String,
        systemPrompt: String,
        messages: List<Pair<String, String>>,
        imagesBase64: List<Pair<String, String>>,
        onEvent: (StreamEvent) -> Unit,
    ): CancellableRequest {
        if (cfg.geminiApiKey.isBlank()) {
            onEvent(StreamEvent.Failed("Gemini API key is empty. Add it under Settings -> AI & models."))
            return object : CancellableRequest { override fun cancel() {} }
        }
        val model = ProviderModels.effectiveModel("gemini", cfg.directModel)
        val contents = JSONArray()
        messages.forEachIndexed { idx, (role, content) ->
            val parts = JSONArray().put(JSONObject().put("text", content))
            if (idx == messages.lastIndex && role == "user" && imagesBase64.isNotEmpty()) {
                imagesBase64.forEach { (mime, b64) ->
                    parts.put(
                        JSONObject().put(
                            "inline_data",
                            JSONObject().put("mime_type", mime).put("data", b64)
                        )
                    )
                }
            }
            contents.put(JSONObject().put("role", if (role == "assistant") "model" else "user").put("parts", parts))
        }
        val body = JSONObject().put("contents", contents)
        if (systemPrompt.isNotBlank()) {
            body.put("system_instruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", systemPrompt))))
        }

        val req = Request.Builder()
            .url("https://generativelanguage.googleapis.com/v1beta/models/$model:streamGenerateContent?alt=sse")
            .header("x-goog-api-key", cfg.geminiApiKey)
            .header("Accept", "text/event-stream")
            .post(body.toString().toRequestBody(jsonMedia))
            .build()

        Log.i(TAG, "Starting Gemini SSE stream -> model=$model")
        onEvent(StreamEvent.Started(taskId, "Gemini ($model)", "direct API"))
        val full = StringBuilder()
        var inTok = 0
        var outTok = 0
        val finished = AtomicBoolean(false)
        val cancelled = AtomicBoolean(false)

        val es = EventSources.createFactory(client).newEventSource(req, object : EventSourceListener() {
            override fun onEvent(eventSource: EventSource, id: String?, type: String?, data: String) {
                if (finished.get() || cancelled.get()) return
                val obj = runCatching { JSONObject(data) }.getOrNull() ?: return
                obj.optJSONObject("usageMetadata")?.let { usage ->
                    inTok = usage.optInt("promptTokenCount", inTok)
                    outTok = usage.optInt("candidatesTokenCount", outTok)
                }
                val parts = obj.optJSONArray("candidates")?.optJSONObject(0)
                    ?.optJSONObject("content")?.optJSONArray("parts")
                if (parts != null) {
                    val delta = buildString {
                        for (i in 0 until parts.length()) {
                            append(parts.optJSONObject(i)?.optString("text", "") ?: "")
                        }
                    }
                    if (delta.isNotEmpty()) {
                        full.append(delta)
                        onEvent(StreamEvent.Delta(delta))
                    }
                }
            }

            override fun onClosed(eventSource: EventSource) {
                if (cancelled.get()) return
                if (finished.compareAndSet(false, true)) {
                    if (full.isNotEmpty()) {
                        onEvent(StreamEvent.Done(taskId, full.toString(), inTok, outTok))
                    } else {
                        onEvent(StreamEvent.Failed("Gemini closed stream with empty reply"))
                    }
                }
            }

            override fun onFailure(eventSource: EventSource, t: Throwable?, response: Response?) {
                if (cancelled.get() || finished.get()) return
                if (full.isNotEmpty()) {
                    if (finished.compareAndSet(false, true)) {
                        onEvent(StreamEvent.Done(taskId, full.toString(), inTok, outTok))
                    }
                    return
                }
                if (finished.compareAndSet(false, true)) {
                    val errBody = runCatching { response?.body?.string()?.take(240) }.getOrNull()
                    val msg = when {
                        !errBody.isNullOrBlank() -> "Gemini HTTP ${response?.code}: $errBody"
                        response?.isSuccessful == true -> t?.message ?: "Gemini connection lost"
                        response != null -> "Gemini HTTP ${response.code}: ${response.message}"
                        else -> t?.message ?: "Gemini connection failed"
                    }
                    onEvent(StreamEvent.Failed(msg))
                }
            }
        })
        return object : CancellableRequest {
            override fun cancel() {
                cancelled.set(true)
                es.cancel()
            }
        }
    }

    private fun streamViaGateway(
        cfg: GatewayConfig,
        taskId: String,
        mode: String,
        systemPrompt: String,
        messages: List<Pair<String, String>>,
        imagesBase64: List<Pair<String, String>>,
        enableTools: Boolean,
        onEvent: (StreamEvent) -> Unit,
    ): CancellableRequest {
        val payload = JSONObject().apply {
            put("taskId", taskId)
            put("provider", cfg.preferredProvider)
            put("mode", mode)
            put("systemPrompt", systemPrompt)
            put("enableTools", enableTools)
            put("messages", JSONArray().apply {
                messages.forEach { (role, content) ->
                    put(JSONObject().put("role", role).put("content", content))
                }
            })
            if (imagesBase64.isNotEmpty()) {
                put("images", JSONArray().apply {
                    imagesBase64.forEach { (mime, b64) ->
                        put(JSONObject().put("mimeType", mime).put("base64", b64))
                    }
                })
            }
        }

        val req = withBearer(
            Request.Builder()
                .url("${cfg.baseUrl}/v1/ask")
                .header("Idempotency-Key", taskId)
                .header("Accept", "text/event-stream")
                .post(payload.toString().toRequestBody(jsonMedia)),
            cfg.pairingCode
        ).build()

        val finished = AtomicBoolean(false)
        val cancelled = AtomicBoolean(false)
        val es = EventSources.createFactory(client).newEventSource(req, object : EventSourceListener() {
            override fun onEvent(eventSource: EventSource, id: String?, type: String?, data: String) {
                if (finished.get() || cancelled.get()) return
                val obj = runCatching { JSONObject(data) }.getOrElse { JSONObject() }
                when (type) {
                    "started" -> onEvent(
                        StreamEvent.Started(
                            obj.optString("taskId", taskId),
                            obj.optString("provider", cfg.preferredProvider),
                            obj.optString("accessLevel", "isolated")
                        )
                    )
                    "delta", "reconciled" -> {
                        val t = obj.optString("text", "")
                        if (t.isNotEmpty()) onEvent(StreamEvent.Delta(t))
                    }
                    "tool_start" -> onEvent(
                        StreamEvent.ToolStart(
                            obj.optString("tool", "tool"),
                            obj.optJSONObject("args")?.toString() ?: "{}"
                        )
                    )
                    "tool_result" -> onEvent(
                        StreamEvent.ToolResult(
                            obj.optString("tool", "tool"),
                            obj.optString("summary", "")
                        )
                    )
                    "done" -> {
                        if (finished.compareAndSet(false, true)) {
                            val usage = obj.optJSONObject("usage")
                            onEvent(
                                StreamEvent.Done(
                                    taskId = obj.optString("taskId", taskId),
                                    fullText = obj.optString("responseText", ""),
                                    inputTokens = usage?.optInt("inputTokens", 0) ?: 0,
                                    outputTokens = usage?.optInt("outputTokens", 0) ?: 0
                                )
                            )
                        }
                        eventSource.cancel()
                    }
                    "cancelled" -> {
                        if (finished.compareAndSet(false, true)) onEvent(StreamEvent.Cancelled)
                    }
                    "error" -> {
                        if (finished.compareAndSet(false, true)) onEvent(StreamEvent.Failed(obj.optString("error", "Gateway error")))
                    }
                }
            }

            override fun onClosed(eventSource: EventSource) {
                if (cancelled.get()) return
                // Stays a failure (not a partial Done) so the reply can still be recovered from the Mac.
                if (finished.compareAndSet(false, true)) {
                    onEvent(StreamEvent.Failed("Gateway closed the stream without a result"))
                }
            }

            override fun onFailure(eventSource: EventSource, t: Throwable?, response: Response?) {
                if (finished.get() || cancelled.get()) return
                if (finished.compareAndSet(false, true)) {
                    val detail = when {
                        response?.isSuccessful == true -> t?.message ?: "Connection to Mac gateway lost"
                        response != null -> "HTTP ${response.code}: ${response.message}"
                        t != null -> t.message ?: "Connection lost"
                        else -> "Unknown network failure"
                    }
                    onEvent(StreamEvent.Failed(detail))
                }
            }
        })
        return object : CancellableRequest {
            override fun cancel() {
                cancelled.set(true)
                es.cancel()
            }
        }
    }

    suspend fun recoverGatewayTask(taskId: String): Result<RecoveredGatewayTask> = withContext(Dispatchers.IO) {
        runCatching {
            val cfg = settingsStore.load()
            if (cfg.connectionMode != "gateway" || cfg.baseUrl.isBlank()) {
                error("Recover reply needs the Mac gateway connection.")
            }
            val req = withBearer(
                Request.Builder().url("${cfg.baseUrl}/v1/tasks/$taskId").get(),
                cfg.pairingCode
            ).build()
            client.newCall(req).execute().use { resp ->
                val raw = resp.body?.string() ?: "{}"
                if (!resp.isSuccessful) error("HTTP ${resp.code}: ${raw.take(200)}")
                val obj = JSONObject(raw)
                val usage = obj.optJSONObject("usage")
                RecoveredGatewayTask(
                    taskId = obj.optString("taskId", taskId),
                    status = obj.optString("status", "unknown"),
                    responseText = obj.optString("responseText", ""),
                    inputTokens = usage?.optInt("inputTokens", 0) ?: 0,
                    outputTokens = usage?.optInt("outputTokens", 0) ?: 0,
                    error = obj.optString("error").takeIf { it.isNotBlank() }
                )
            }
        }
    }

    suspend fun cancelRemoteTask(taskId: String) = withContext(Dispatchers.IO) {
        val cfg = settingsStore.load()
        if (cfg.connectionMode == "direct") return@withContext
        runCatching {
            val req = withBearer(
                Request.Builder()
                    .url("${cfg.baseUrl}/v1/tasks/$taskId/cancel")
                    .post("{}".toRequestBody(jsonMedia)),
                cfg.pairingCode
            ).build()
            client.newCall(req).execute().close()
        }
    }

    suspend fun generateSketchArtwork(prompt: String): Result<ByteArray> = withContext(Dispatchers.IO) {
        runCatching {
            val cfg = settingsStore.load()
            if (cfg.connectionMode == "direct") {
                if (cfg.openAiApiKey.isBlank()) error("Add an OpenAI API key in AI & privacy to generate artwork.")
                val body = JSONObject().put("model", "gpt-image-1").put("prompt", prompt).put("size", "1024x1024")
                    .toString().toRequestBody(jsonMedia)
                val req = withBearer(
                    Request.Builder().url("https://api.openai.com/v1/images/generations").post(body),
                    cfg.openAiApiKey
                ).build()
                client.newCall(req).execute().use { resp ->
                    val text = resp.body?.string() ?: "{}"
                    if (!resp.isSuccessful) error("OpenAI Image HTTP ${resp.code}: ${text.take(240)}")
                    val b64 = JSONObject(text).getJSONArray("data").getJSONObject(0).getString("b64_json")
                    Base64.decode(b64, Base64.DEFAULT)
                }
            } else {
                val body = JSONObject().put("prompt", prompt).toString().toRequestBody(jsonMedia)
                val req = withBearer(
                    Request.Builder().url("${cfg.baseUrl}/v1/sketch/generate").post(body),
                    cfg.pairingCode
                ).build()
                client.newCall(req).execute().use { resp ->
                    val text = resp.body?.string() ?: "{}"
                    if (!resp.isSuccessful) error("HTTP ${resp.code}: $text")
                    val b64 = JSONObject(text).getString("base64")
                    Base64.decode(b64, Base64.DEFAULT)
                }
            }
        }
    }
}
