package com.neonboox.ink.ai

/** What the user picked on the first wizard page. */
enum class SetupPath { FREE, OWN_KEY, BOTH, SKIP }

data class SetupChoice(
    val path: SetupPath,
    val freePresetId: String = "",
    val freeKey: String = "",
    val accountId: String = "",
    val localUrl: String = "",
    val paidProvider: String = "",
    val paidKey: String = "",
)

/**
 * Pure rules for the AI setup wizard: when to show it, what is still missing, and how a choice
 * becomes settings. The paid providers' keys are only ever added or kept, never cleared.
 */
object SetupWizard {
    /** Show the wizard on launch only for a fresh install with nothing set up. */
    fun shouldShowOnLaunch(cfg: GatewayConfig): Boolean = !cfg.setupDone && !cfg.hasAnyAiConfigured

    fun existingPaidKey(cfg: GatewayConfig, provider: String): String = when (provider) {
        "anthropic" -> cfg.anthropicApiKey
        "openai" -> cfg.openAiApiKey
        "deepseek" -> cfg.deepSeekApiKey
        "qwen" -> cfg.qwenApiKey
        "gemini" -> cfg.geminiApiKey
        else -> ""
    }

    fun existingFreeKey(cfg: GatewayConfig, preset: AiPreset): String = when (preset.provider) {
        "gemini" -> cfg.geminiApiKey
        COMPAT_PROVIDER -> cfg.compatKeys[preset.id].orEmpty()
        else -> ""
    }

    /** Paid options that make sense next to [freePresetId] (no "Gemini free + Gemini paid"). */
    fun paidOptionsFor(path: SetupPath, freePresetId: String): List<PaidOption> {
        val freeProvider = AiPresets.byId(freePresetId)?.provider
        return if (path == SetupPath.BOTH) AiPresets.paid.filter { it.provider != freeProvider } else AiPresets.paid
    }

    /** The reason the choice cannot be saved yet, or null when it is complete. */
    fun missing(choice: SetupChoice): String? {
        if (choice.path == SetupPath.SKIP) return null
        if (choice.path == SetupPath.FREE || choice.path == SetupPath.BOTH) {
            val preset = AiPresets.byId(choice.freePresetId) ?: return "Pick a free service."
            if (preset.needsKey && choice.freeKey.isBlank()) return "Paste the key from ${preset.label}."
            if (preset.needsAccountId && choice.accountId.isBlank()) return "Add your ${preset.label} account id."
        }
        if (choice.path == SetupPath.OWN_KEY || choice.path == SetupPath.BOTH) {
            if (choice.paidProvider.isBlank()) return "Pick the service you pay for."
            if (AiPresets.paid.none { it.provider == choice.paidProvider }) return "Pick the service you pay for."
            if (choice.path == SetupPath.BOTH && AiPresets.byId(choice.freePresetId)?.provider == choice.paidProvider) {
                return "Pick a different paid service from the free one."
            }
            if (choice.paidKey.isBlank()) return "Paste your API key."
        }
        return null
    }

    fun apply(cfg: GatewayConfig, choice: SetupChoice): GatewayConfig {
        if (choice.path == SetupPath.SKIP) return cfg.copy(setupDone = true)
        require(missing(choice) == null) { "incomplete setup choice" }
        var out = cfg.copy(connectionMode = "direct", setupDone = true, heavyProvider = "")

        if (choice.path == SetupPath.OWN_KEY || choice.path == SetupPath.BOTH) {
            out = withPaidKey(out, choice.paidProvider, choice.paidKey)
        }
        when (choice.path) {
            SetupPath.FREE -> out = withFree(out, choice)
            SetupPath.OWN_KEY -> out = out.copy(preferredProvider = choice.paidProvider)
            SetupPath.BOTH -> out = withFree(out, choice).copy(heavyProvider = choice.paidProvider)
            SetupPath.SKIP -> Unit
        }
        // A model override typed for the old provider would be wrong for the new one: the old one
        // stays in its own slot and the new provider brings its own remembered model (or none).
        if (out.preferredProvider != cfg.preferredProvider) {
            val slots = ProviderModels.slotsForSave(cfg)
            out = out.copy(providerModels = slots, directModel = ProviderModels.activeModel(slots, out.preferredProvider))
        }
        // Gemini's free tier runs on the native client, which reads its model from directModel.
        val freePreset = AiPresets.byId(choice.freePresetId)
        if (choice.path != SetupPath.OWN_KEY && freePreset?.provider == "gemini") {
            out = out.copy(directModel = freePreset.textModel)
        }
        return out
    }

    private fun withPaidKey(cfg: GatewayConfig, provider: String, key: String): GatewayConfig {
        val k = key.trim()
        return when (provider) {
            "anthropic" -> cfg.copy(anthropicApiKey = k)
            "openai" -> cfg.copy(openAiApiKey = k)
            "deepseek" -> cfg.copy(deepSeekApiKey = k)
            "qwen" -> cfg.copy(qwenApiKey = k)
            "gemini" -> cfg.copy(geminiApiKey = k)
            else -> cfg
        }
    }

    private fun withFree(cfg: GatewayConfig, choice: SetupChoice): GatewayConfig {
        val preset = AiPresets.byId(choice.freePresetId) ?: return cfg
        return when (preset.provider) {
            "gemini" -> cfg.copy(preferredProvider = "gemini", geminiApiKey = choice.freeKey.trim())
            "local" -> cfg.copy(
                preferredProvider = "local",
                localServerUrl = choice.localUrl.ifBlank { preset.baseUrl },
                // A model already picked (for example in the switcher) is kept; the preset only fills a blank.
                localModelName = cfg.localModelName.trim()
                    .takeUnless { it.isBlank() || it == ProviderModels.LOCAL_PLACEHOLDER_MODEL }
                    ?: preset.textModel,
            )
            else -> cfg.copy(
                preferredProvider = COMPAT_PROVIDER,
                compatPresetId = preset.id,
                compatModel = if (cfg.compatPresetId == preset.id) cfg.compatModel else "",
                compatKeys = cfg.compatKeys + (preset.id to choice.freeKey.trim()),
                compatAccountId = if (preset.needsAccountId) choice.accountId.trim() else cfg.compatAccountId,
            )
        }
    }
}
