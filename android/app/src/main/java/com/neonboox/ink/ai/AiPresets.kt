package com.neonboox.ink.ai

/**
 * Free and bring-your-own-key AI options shown by the setup wizard.
 *
 * Most free services speak the OpenAI chat-completions protocol, so they all run through one
 * generic provider id ([COMPAT_PROVIDER]) with a preset (base URL + default models). Google's
 * free tier uses the existing native "gemini" client and local Ollama uses the existing "local"
 * client. The paid providers (Claude, GPT, DeepSeek, Qwen, Gemini) are unchanged.
 *
 * Facts (URLs, limits, data use) were checked against each provider's own docs on 2026-11-30.
 * Free tiers change: recheck them there before relying on these notes. Model ids drift: when one is
 * retired, change it here (users can also type an override in AI & models).
 */
enum class DataUse {
    /** The free tier's terms allow training on prompts or human review. */
    MAY_TRAIN,
    /** Provider says prompts are not used for training. */
    NOT_TRAINED,
    /** Depends on the upstream model host (OpenRouter routing). */
    VARIES,
    /** Never leaves your own network. */
    LOCAL_ONLY,
}

data class AiPreset(
    val id: String,
    val label: String,
    /** Provider id the request runs through: [COMPAT_PROVIDER], "gemini" or "local". */
    val provider: String,
    /** OpenAI-compatible base ending in /v1 (or equivalent). `{account}` is replaced by the account id. */
    val baseUrl: String,
    val textModel: String,
    /** Model to use when the page carries images; null = this preset cannot read images. */
    val visionModel: String?,
    val keyUrl: String,
    val cardRequired: Boolean,
    val dataUse: DataUse,
    val privacyNote: String,
    val limitsNote: String,
    val needsKey: Boolean = true,
    val needsAccountId: Boolean = false,
) {
    val supportsVision: Boolean get() = visionModel != null

    fun resolvedBaseUrl(accountId: String): String = baseUrl.replace("{account}", accountId.trim())

    fun chatCompletionsUrl(accountId: String = ""): String =
        resolvedBaseUrl(accountId).trimEnd('/') + "/chat/completions"

    fun modelFor(hasImages: Boolean, override: String = ""): String = when {
        override.isNotBlank() -> override.trim()
        hasImages && visionModel != null -> visionModel
        else -> textModel
    }
}

/** A paid provider the user brings a key for. These are the original, unchanged providers. */
data class PaidOption(val provider: String, val label: String, val keyUrl: String, val note: String)

const val COMPAT_PROVIDER = "compat"

object AiPresets {
    // Checked 2026-11-30. Left out on purpose: Cerebras (now needs a card), Mistral (free mode has
    // no API access) and NVIDIA build (trial terms: evaluation only, may train on content).
    val free: List<AiPreset> = listOf(
        AiPreset(
            id = "groq",
            label = "Groq",
            provider = COMPAT_PROVIDER,
            baseUrl = "https://api.groq.com/openai/v1",
            textModel = "openai/gpt-oss-120b",
            visionModel = "qwen/qwen3.8-27b",
            keyUrl = "https://console.groq.com/keys",
            cardRequired = false,
            dataUse = DataUse.NOT_TRAINED,
            privacyNote = "Groq's contract says it may not train on what you send. It can keep logs up to 30 days for abuse checks (you can turn that off in its Data Controls).",
            limitsNote = "Free plan, no card. Daily request and token limits per model. Photo reading uses a preview model.",
        ),
        AiPreset(
            id = "cloudflare",
            label = "Cloudflare Workers AI",
            provider = COMPAT_PROVIDER,
            baseUrl = "https://api.cloudflare.com/client/v4/accounts/{account}/ai/v1",
            textModel = "@cf/google/gemma-4-26b-a4b-it",
            visionModel = "@cf/google/gemma-4-26b-a4b-it",
            keyUrl = "https://dash.cloudflare.com/profile/api-tokens",
            cardRequired = false,
            dataUse = DataUse.NOT_TRAINED,
            privacyNote = "Cloudflare says it does not train on your prompts or keep them for normal requests.",
            limitsNote = "Free Cloudflare account. 10,000 'neurons' a day. Needs your account id and an API token with Workers AI access.",
            needsAccountId = true,
        ),
        AiPreset(
            id = "openrouter_free",
            label = "OpenRouter (free models)",
            provider = COMPAT_PROVIDER,
            baseUrl = "https://openrouter.ai/api/v1",
            textModel = "google/gemma-4-31b-it:free",
            visionModel = "google/gemma-4-31b-it:free",
            keyUrl = "https://openrouter.ai/keys",
            cardRequired = false,
            dataUse = DataUse.VARIES,
            privacyNote = "Free models are run by other companies, which may log or train on what you send. Don't use it for personal pages.",
            limitsNote = "50 free requests a day, 20 a minute (1,000 a day after a one-off purchase of 10 credits).",
        ),
        AiPreset(
            id = "gemini_free",
            label = "Google Gemini (free tier)",
            provider = "gemini",
            baseUrl = "https://generativelanguage.googleapis.com/v1beta",
            textModel = "gemini-3.5-flash-lite",
            visionModel = "gemini-3.5-flash-lite",
            keyUrl = "https://aistudio.google.com/apikey",
            cardRequired = false,
            dataUse = DataUse.MAY_TRAIN,
            privacyNote = "Free tier: Google uses what you send to improve its products and people may read it. Not offered in the EU, Switzerland or UK, and only for adults. Turn on billing for paid terms.",
            limitsNote = "Google account. Daily limits shown in AI Studio. Reads handwriting photos.",
        ),
        AiPreset(
            id = "ollama",
            label = "Ollama on your Mac (local)",
            provider = "local",
            baseUrl = "http://your-mac.local:11434/v1",
            textModel = "qwen3.8:27b",
            visionModel = "qwen3.8:27b",
            keyUrl = "https://ollama.com/download",
            cardRequired = false,
            dataUse = DataUse.LOCAL_ONLY,
            privacyNote = "Runs on your own Mac. Nothing leaves your network.",
            limitsNote = "Free, no account. Needs Ollama on the Mac with the model pulled and OLLAMA_HOST=0.0.0.0 so the tablet can reach it.",
            needsKey = false,
        ),
    )

    /** Paid providers Ink already supported before the wizard. Never remove one from this list. */
    val paid: List<PaidOption> = listOf(
        PaidOption("anthropic", "Claude (Anthropic)", "https://console.anthropic.com/settings/keys", "reads photos · tools"),
        PaidOption("openai", "GPT (OpenAI)", "https://platform.openai.com/api-keys", "reads photos · tools · artwork"),
        PaidOption("deepseek", "DeepSeek", "https://platform.deepseek.com/api_keys", "text only · low cost"),
        PaidOption("qwen", "Qwen (Alibaba)", "https://bailian.console.alibabacloud.com/", "reads photos"),
        PaidOption("gemini", "Gemini (paid)", "https://aistudio.google.com/apikey", "reads photos"),
    )

    fun byId(id: String): AiPreset? = free.firstOrNull { it.id == id }

    fun dataUseLabel(d: DataUse): String = when (d) {
        DataUse.MAY_TRAIN -> "may train on what you send"
        DataUse.NOT_TRAINED -> "says it does not train on it"
        DataUse.VARIES -> "depends on the model host"
        DataUse.LOCAL_ONLY -> "stays on your Mac"
    }
}

/** Which provider a request should use when the user chose a free default plus a paid key. */
object AiRouting {
    fun supportsVision(cfg: GatewayConfig, provider: String): Boolean = when (provider) {
        "deepseek" -> false
        COMPAT_PROVIDER -> AiPresets.byId(cfg.compatPresetId)?.supportsVision ?: true
        else -> true
    }

    private fun hasPartner(cfg: GatewayConfig): Boolean =
        cfg.heavyProvider.isNotBlank() && cfg.heavyProvider != cfg.preferredProvider

    /** Coding mode goes to the partner only when it is a paid cloud provider, never to a Local Mac / free one. */
    fun routesCoding(cfg: GatewayConfig): Boolean = hasPartner(cfg) && ProviderModels.isCloud(cfg.heavyProvider)

    /** Pages with images go to the partner when the default cannot read them and the partner can. */
    fun routesPhotos(cfg: GatewayConfig): Boolean =
        hasPartner(cfg) && !supportsVision(cfg, cfg.preferredProvider) && supportsVision(cfg, cfg.heavyProvider)

    /**
     * The default provider handles everything, except that a separate "heavy" partner (if set)
     * takes Coding mode (when it is a paid provider) and any page with images the default cannot read.
     */
    fun providerFor(cfg: GatewayConfig, mode: String, hasImages: Boolean): String = when {
        mode == "coding" && routesCoding(cfg) -> cfg.heavyProvider
        hasImages && routesPhotos(cfg) -> cfg.heavyProvider
        else -> cfg.preferredProvider
    }

    private fun isFreeOrLocal(provider: String): Boolean = provider == "local" || provider == COMPAT_PROVIDER

    /**
     * The partner after the model switcher makes [picked] the default. Picking any other default
     * keeps the partner. Picking the partner itself swaps the two when the other side is the Local
     * Mac or a free service: back on Local/free, the paid provider takes Coding again; on a paid
     * text-only provider, the Local/free default keeps reading photos. Otherwise the partner rests
     * until another default is picked.
     */
    fun heavyAfterPick(cfg: GatewayConfig, picked: String): String {
        val heavy = cfg.heavyProvider
        val prev = cfg.preferredProvider
        if (heavy.isBlank() || picked != heavy || prev == picked) return heavy
        return when {
            isFreeOrLocal(picked) && ProviderModels.isCloud(prev) -> prev
            isFreeOrLocal(prev) && !supportsVision(cfg, picked) && supportsVision(cfg, prev) -> prev
            else -> heavy
        }
    }

    /**
     * Config to run a request with: a routed provider never inherits the default's model override;
     * it runs its own remembered model (or its default).
     */
    fun effectiveConfig(cfg: GatewayConfig, mode: String, hasImages: Boolean): GatewayConfig {
        val p = providerFor(cfg, mode, hasImages)
        if (p == cfg.preferredProvider) return cfg
        val slots = ProviderModels.slotsForSave(cfg)
        return cfg.copy(
            preferredProvider = p,
            directModel = ProviderModels.activeModel(slots, p),
            compatModel = if (p == COMPAT_PROVIDER) cfg.compatModel else "",
        )
    }
}
