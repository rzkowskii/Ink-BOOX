package com.neonboox.ink.ai

import org.json.JSONObject

/**
 * Per-provider model memory. Each cloud provider keeps its own model override ("" = the code's
 * default for that provider), so switching provider never sends one provider's model to another.
 *
 * [GatewayConfig.directModel] stays "the active provider's model" for GatewayClient: it mirrors
 * the slot of [GatewayConfig.preferredProvider] and wins over that slot when the two differ (screens
 * edit directModel). Local Mac keeps [GatewayConfig.localModelName] and the free preset keeps
 * [GatewayConfig.compatModel]; neither uses a slot. Pure code so it can be unit-tested.
 */
object ProviderModels {
    /** Providers whose model override lives in a per-provider slot. */
    val CLOUD: List<String> = listOf("anthropic", "openai", "deepseek", "qwen", "gemini")

    /** The single shared override written by versions before per-provider memory. */
    const val LEGACY_KEY = "direct_model"

    /** Recently picked local model names, newest first, one per line. */
    const val RECENT_LOCAL_KEY = "recent_local_models"
    const val MAX_RECENT_LOCAL = 5

    /** Placeholder the local server falls back to; never worth remembering. */
    const val LOCAL_PLACEHOLDER_MODEL = "local-model"

    fun slotKey(provider: String): String = "model_$provider"

    fun isCloud(provider: String): Boolean = provider in CLOUD

    /** Providers the tablet reaches itself ("Straight from this tablet"), without the Mac gateway. */
    val DIRECT: Set<String> = (CLOUD + listOf("local", COMPAT_PROVIDER)).toSet()

    fun canRunDirect(provider: String): Boolean = provider in DIRECT

    /**
     * [provider] as the tablet itself runs it: the gateway's "ollama" is a model server on the Mac,
     * which direct mode reaches as Local Mac. Any other name direct mode cannot run is kept as it
     * is, and GatewayClient refuses it instead of sending pages to a service the user did not pick.
     */
    fun forDirect(provider: String): String = if (provider == "ollama") "local" else provider

    /** [cfg] with a provider its connection mode can run (see [forDirect]). */
    fun forMode(cfg: GatewayConfig): GatewayConfig =
        if (cfg.connectionMode == "direct" && !canRunDirect(cfg.preferredProvider)) {
            cfg.copy(preferredProvider = forDirect(cfg.preferredProvider))
        } else cfg

    fun defaultModel(provider: String): String = when (provider) {
        "anthropic" -> GatewayClient.DEFAULT_CLAUDE_MODEL
        "openai" -> "gpt-4.1"
        "deepseek" -> "deepseek-chat"
        "qwen" -> "qwen-plus"
        "gemini" -> "gemini-2.5-flash"
        else -> ""
    }

    /** The model a request to [provider] actually uses for the override [override]. */
    fun effectiveModel(provider: String, override: String): String {
        val o = override.trim()
        return when (provider) {
            // Every Claude id starts with "claude-"; anything else would only fail.
            "anthropic" -> o.takeIf { it.startsWith("claude-") } ?: defaultModel(provider)
            else -> o.ifBlank { defaultModel(provider) }
        }
    }

    /** The remembered override for [provider] ("" = default). */
    fun modelFor(cfg: GatewayConfig, provider: String): String =
        if (provider == cfg.preferredProvider && isCloud(provider)) cfg.directModel.trim()
        else cfg.providerModels[provider].orEmpty().trim()

    /** All slots as they should be stored: the active cloud provider's slot comes from directModel. */
    fun slotsForSave(cfg: GatewayConfig): Map<String, String> {
        val slots = cfg.providerModels
            .filterKeys { isCloud(it) }
            .mapValues { it.value.trim() }
            .toMutableMap()
        if (isCloud(cfg.preferredProvider)) slots[cfg.preferredProvider] = cfg.directModel.trim()
        return slots.filterValues { it.isNotBlank() }
    }

    /** directModel for [provider] given stored [slots]: its own slot, or "" for non-cloud providers. */
    fun activeModel(slots: Map<String, String>, provider: String): String =
        if (isCloud(provider)) slots[provider].orEmpty() else ""

    /** Makes [provider] active: the old provider's model is kept in its slot, the new one's is loaded. */
    fun switchTo(cfg: GatewayConfig, provider: String): GatewayConfig {
        val slots = slotsForSave(cfg)
        return cfg.copy(preferredProvider = provider, providerModels = slots, directModel = activeModel(slots, provider))
    }

    /** Which provider an old shared override most likely belongs to, by its name; null if unknown. */
    fun providerForModelName(model: String): String? {
        val m = model.trim().lowercase()
        return when {
            m.isEmpty() -> null
            m.startsWith("claude") -> "anthropic"
            m.startsWith("gpt") || m.startsWith("chatgpt") || Regex("^o\\d").containsMatchIn(m) -> "openai"
            m.startsWith("deepseek") -> "deepseek"
            m.startsWith("qwen") || m.startsWith("qwq") -> "qwen"
            m.startsWith("gemini") -> "gemini"
            else -> null
        }
    }

    /**
     * The owner of the old single override: the provider that was active when it was saved, unless the
     * name plainly belongs to another provider (it leaked in from an earlier switch) or the active
     * provider was not a cloud one. Null = drop it.
     */
    fun legacyOwner(model: String, activeProvider: String): String? {
        if (model.isBlank()) return null
        val byName = providerForModelName(model)
        return when {
            isCloud(activeProvider) && (byName == null || byName == activeProvider) -> activeProvider
            else -> byName
        }
    }

    /** One-time move of the old override into a slot. Never overwrites a slot that already exists. */
    fun migrateLegacy(legacyModel: String?, activeProvider: String, slots: Map<String, String>): Map<String, String> {
        val model = legacyModel?.trim().orEmpty()
        val owner = legacyOwner(model, activeProvider) ?: return slots
        if (!slots[owner].isNullOrBlank()) return slots
        return slots + (owner to model)
    }

    /** Puts [name] first in the recent local models, without duplicates or placeholders. */
    fun rememberLocal(recent: List<String>, name: String, max: Int = MAX_RECENT_LOCAL): List<String> {
        val n = name.trim()
        val cleaned = recent.map { it.trim() }.filter { it.isNotBlank() && it != LOCAL_PLACEHOLDER_MODEL }
        if (n.isBlank() || n == LOCAL_PLACEHOLDER_MODEL) return cleaned.distinct().take(max)
        return (listOf(n) + cleaned.filter { it != n }).distinct().take(max)
    }

    fun encodeRecent(list: List<String>): String = list.joinToString("\n")

    fun decodeRecent(raw: String?): List<String> =
        raw.orEmpty().split('\n').map { it.trim() }.filter { it.isNotBlank() }
}

/** Something fetched from the network for the switcher: not asked yet, not reachable, or the list. */
sealed interface Fetched<out T> {
    data object NotChecked : Fetched<Nothing>
    data object Unreachable : Fetched<Nothing>
    data class Listed<T>(val value: T) : Fetched<T>
}

/** One row of the model switcher. */
data class ModelChoice(
    /** "anthropic" | "openai" | "deepseek" | "qwen" | "gemini" | "local" | [COMPAT_PROVIDER] | a gateway name. */
    val provider: String,
    /** The model this row runs ("" = the provider's own default). Informational for gateway rows. */
    val model: String,
    val label: String,
    val active: Boolean,
    /** False when the local server could not be reached and this is a remembered name. */
    val reachable: Boolean = true,
    /** Free preset id for [COMPAT_PROVIDER] rows. */
    val presetId: String = "",
    /** True in "Through my Mac" mode: only the provider is chosen, the Mac picks the model. */
    val viaGateway: Boolean = false,
)

/**
 * The one-tap model switcher: which choices to offer and how picking one changes the settings.
 * Only routes that are ready to use are listed; nothing here ever asks for or changes a key.
 */
object ModelSwitcher {
    fun providerName(provider: String, cfg: GatewayConfig? = null): String = when (provider) {
        "anthropic" -> "Claude"
        "openai" -> "GPT"
        "deepseek" -> "DeepSeek"
        "qwen" -> "Qwen"
        "gemini" -> "Gemini"
        "local" -> "Local Mac"
        "ollama" -> "Ollama"
        COMPAT_PROVIDER -> cfg?.let { AiPresets.byId(it.compatPresetId)?.label } ?: "Free AI"
        else -> provider.replaceFirstChar { it.uppercase() }
    }

    fun keyFor(cfg: GatewayConfig, provider: String): String = when (provider) {
        "anthropic" -> cfg.anthropicApiKey
        "openai" -> cfg.openAiApiKey
        "deepseek" -> cfg.deepSeekApiKey
        "qwen" -> cfg.qwenApiKey
        "gemini" -> cfg.geminiApiKey
        else -> ""
    }

    /** Embedding and reranker models cannot write replies, so they are never offered. */
    fun isEmbeddingModel(id: String): Boolean {
        val l = id.lowercase()
        return "embed" in l || "rerank" in l
    }

    private fun isPlaceholderUrl(url: String): Boolean = "your-mac.local" in url.lowercase()

    /** True when Local Mac has been set up (or is in use), so its models are worth offering. */
    fun localConfigured(cfg: GatewayConfig): Boolean =
        cfg.localServerUrl.isNotBlank() && (
            cfg.preferredProvider == "local" ||
                cfg.localModelName.isNotBlank() ||
                cfg.recentLocalModels.isNotEmpty() ||
                !isPlaceholderUrl(cfg.localServerUrl)
            )

    /**
     * Whether opening the switcher should ask the local server for its models. Never while the
     * address is still the app's placeholder: that host was not chosen by the user.
     */
    fun shouldFetchLocal(cfg: GatewayConfig): Boolean =
        cfg.connectionMode == "direct" && localConfigured(cfg) && !isPlaceholderUrl(cfg.localServerUrl)

    /** Whether opening the switcher should ask the Mac gateway which providers it holds keys for. */
    fun shouldFetchGateway(cfg: GatewayConfig): Boolean = cfg.connectionMode == "gateway" && cfg.baseUrl.isNotBlank()

    /**
     * Short name of what answers now, e.g. "DeepSeek · deepseek-chat" or "Claude via Mac", with any
     * requests that go elsewhere ("Local Mac · gemma · coding → DeepSeek").
     */
    fun currentLabel(cfg: GatewayConfig): String {
        val p = cfg.preferredProvider
        if (cfg.connectionMode == "gateway") return "${providerName(p, cfg)} via Mac"
        val main = when (p) {
            "local" -> cfg.localModelName.trim().takeIf { it.isNotBlank() }?.let { "Local Mac · $it" } ?: "Local Mac"
            COMPAT_PROVIDER -> AiPresets.byId(cfg.compatPresetId)
                ?.let { "${it.label} · ${it.modelFor(hasImages = false, override = cfg.compatModel)}" }
                ?: "Free AI (not set up)"
            else -> "${providerName(p, cfg)} · ${ProviderModels.effectiveModel(p, ProviderModels.modelFor(cfg, p))}"
        }
        return routingNote(cfg)?.let { "$main · $it" } ?: main
    }

    /** Which requests go to the partner provider instead of the default, e.g. "coding → DeepSeek"; null if none. */
    fun routingNote(cfg: GatewayConfig): String? {
        if (cfg.connectionMode != "direct") return null
        val coding = AiRouting.routesCoding(cfg)
        val photos = AiRouting.routesPhotos(cfg)
        val what = when {
            coding && photos -> "coding & photos"
            coding -> "coding"
            photos -> "photos"
            else -> return null
        }
        return "$what → ${providerName(cfg.heavyProvider, cfg)}"
    }

    /** A few words for Home naming the AI in use, e.g. "DeepSeek", "gemma-4-26b-a4b" or "Claude via Mac". */
    fun shortLabel(cfg: GatewayConfig): String {
        val p = cfg.preferredProvider
        if (cfg.connectionMode == "gateway") return "${providerName(p, cfg)} via Mac"
        if (p != "local") return providerName(p, cfg)
        // A local id such as "mlx-community/gemma-4-26b-a4b-it-4bit" is shown without its publisher.
        return cfg.localModelName.trim()
            .takeUnless { it.isBlank() || it == ProviderModels.LOCAL_PLACEHOLDER_MODEL }
            ?.substringAfterLast('/')
            ?: "Local Mac"
    }

    fun build(
        cfg: GatewayConfig,
        local: Fetched<List<String>> = Fetched.NotChecked,
        gateway: Fetched<Map<String, String>> = Fetched.NotChecked,
    ): List<ModelChoice> =
        if (cfg.connectionMode == "gateway") buildGateway(cfg, gateway) else buildDirect(cfg, local)

    private fun buildDirect(cfg: GatewayConfig, local: Fetched<List<String>>): List<ModelChoice> {
        val out = mutableListOf<ModelChoice>()
        for (p in ProviderModels.CLOUD) {
            if (keyFor(cfg, p).isBlank()) continue
            val model = ProviderModels.effectiveModel(p, ProviderModels.modelFor(cfg, p))
            out += ModelChoice(p, model, "${providerName(p)} · $model", active = cfg.preferredProvider == p)
        }

        val preset = AiPresets.byId(cfg.compatPresetId)
        if (preset != null && preset.provider == COMPAT_PROVIDER && cfg.compatApiKey.isNotBlank() &&
            (!preset.needsAccountId || cfg.compatAccountId.isNotBlank())
        ) {
            val model = preset.modelFor(hasImages = false, override = cfg.compatModel)
            out += ModelChoice(
                provider = COMPAT_PROVIDER,
                model = model,
                label = "${preset.label} · $model",
                active = cfg.preferredProvider == COMPAT_PROVIDER,
                presetId = preset.id,
            )
        }

        val listed = (local as? Fetched.Listed)?.value
            ?.map { it.trim() }
            ?.filter { it.isNotBlank() && !isEmbeddingModel(it) }
            ?.distinct()
            .orEmpty()
        if (localConfigured(cfg) || listed.isNotEmpty()) out += localChoices(cfg, local, listed)
        return out
    }

    private fun localChoices(cfg: GatewayConfig, local: Fetched<List<String>>, listed: List<String>): List<ModelChoice> {
        val current = cfg.localModelName.trim()
        val localActive = cfg.preferredProvider == "local"
        fun choice(id: String, suffix: String = "", reachable: Boolean = true) = ModelChoice(
            provider = "local",
            model = id,
            label = (if (id.isBlank()) "Local Mac" else "Local Mac · $id") + suffix,
            active = localActive && id == current,
            reachable = reachable,
        )

        if (listed.isNotEmpty()) {
            val rows = listed.map { choice(it) }
            // Keep the model in use visible (and marked) even if the server no longer lists it.
            val missingCurrent = localActive && current.isNotBlank() &&
                current != ProviderModels.LOCAL_PLACEHOLDER_MODEL && current !in listed
            return if (missingCurrent) rows + choice(current, " (not listed)") else rows
        }

        val remembered = (listOf(current) + cfg.recentLocalModels)
            .map { it.trim() }
            .filter { it.isNotBlank() && it != ProviderModels.LOCAL_PLACEHOLDER_MODEL && !isEmbeddingModel(it) }
            .distinct()
        val unreachable = local is Fetched.Unreachable
        val suffix = if (unreachable) " (not reachable)" else ""
        if (remembered.isEmpty()) {
            // No name known yet: one row that uses whatever model the server has loaded.
            val row = choice("", suffix, reachable = !unreachable)
            return listOf(row.copy(active = localActive))
        }
        return remembered.map { choice(it, suffix, reachable = !unreachable) }
    }

    private fun buildGateway(cfg: GatewayConfig, gateway: Fetched<Map<String, String>>): List<ModelChoice> {
        if (gateway is Fetched.Listed) {
            return gateway.value.map { (p, model) ->
                val name = providerName(p)
                ModelChoice(
                    provider = p,
                    model = model,
                    label = if (model.isNotBlank()) "$name · $model via Mac" else "$name via Mac",
                    active = cfg.preferredProvider == p,
                    viaGateway = true,
                )
            }
        }
        // Until the Mac answers, only the current route is shown: nothing the Mac might refuse.
        val unreachable = gateway is Fetched.Unreachable
        return listOf(
            ModelChoice(
                provider = cfg.preferredProvider,
                model = "",
                label = "${providerName(cfg.preferredProvider, cfg)} via Mac" + if (unreachable) " (Mac not reachable)" else "",
                active = true,
                reachable = !unreachable,
                viaGateway = true,
            )
        )
    }

    /**
     * Settings after picking [choice]. The provider's own remembered model comes with it; the
     * previous provider's model stays in its own slot. Refused (settings unchanged): a cloud
     * provider without a key, a provider the tablet cannot run itself, and a row built for the
     * other connection mode. The partner provider follows [AiRouting.heavyAfterPick].
     */
    fun apply(cfg: GatewayConfig, choice: ModelChoice): GatewayConfig {
        val p = choice.provider
        if (p.isBlank()) return cfg
        if (choice.viaGateway != (cfg.connectionMode == "gateway")) return cfg
        if (choice.viaGateway) return ProviderModels.switchTo(cfg, p)
        if (!ProviderModels.canRunDirect(p)) return cfg
        if (ProviderModels.isCloud(p) && keyFor(cfg, p).isBlank()) return cfg
        val switched = ProviderModels.switchTo(cfg, p).copy(heavyProvider = AiRouting.heavyAfterPick(cfg, p))
        return when (p) {
            "local" -> {
                val name = choice.model.trim()
                if (name.isBlank()) switched
                else switched.copy(
                    localModelName = name,
                    recentLocalModels = ProviderModels.rememberLocal(switched.recentLocalModels, name),
                )
            }
            COMPAT_PROVIDER ->
                if (choice.presetId.isNotBlank() && choice.presetId != cfg.compatPresetId) {
                    switched.copy(compatPresetId = choice.presetId, compatModel = "")
                } else switched
            else -> switched
        }
    }

    /**
     * [target] with the AI choice (provider and models) taken from [source]: for screens that keep
     * their own copy of the settings, so saving it never undoes a model picked in the switcher.
     */
    fun withRoutingFrom(target: GatewayConfig, source: GatewayConfig): GatewayConfig = target.copy(
        preferredProvider = source.preferredProvider,
        directModel = source.directModel,
        providerModels = source.providerModels,
        localModelName = source.localModelName,
        recentLocalModels = source.recentLocalModels,
        compatPresetId = source.compatPresetId,
        compatModel = source.compatModel,
    )

    /** Model ids from an OpenAI-style /models reply ({"data":[{"id":…}]}). */
    fun parseModelIds(json: String): List<String> {
        val arr = runCatching { JSONObject(json).optJSONArray("data") }.getOrNull() ?: return emptyList()
        return (0 until arr.length())
            .mapNotNull { i -> arr.optJSONObject(i)?.optString("id")?.trim()?.takeIf { it.isNotBlank() } }
            .distinct()
    }

    /** Providers the Mac gateway holds keys for, with the model each runs, from its /health reply. */
    fun parseGatewayProviders(json: String): Map<String, String> {
        val providers = runCatching { JSONObject(json).optJSONObject("providers") }.getOrNull() ?: return emptyMap()
        val out = LinkedHashMap<String, String>()
        val keys = providers.keys()
        while (keys.hasNext()) {
            val name = keys.next()
            val info = providers.optJSONObject(name) ?: continue
            if (info.optBoolean("configured")) out[name] = info.optString("model").trim()
        }
        return out
    }
}
