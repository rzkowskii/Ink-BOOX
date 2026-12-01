package com.neonboox.ink.ai

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import java.security.KeyStore

data class GatewayConfig(
    val connectionMode: String,       // "direct" | "gateway"
    val baseUrl: String,              // Mac gateway URL
    val pairingCode: String,
    val preferredProvider: String,    // "anthropic" | "openai" | "deepseek" | "qwen" | "gemini" | "local"
    val openAiApiKey: String,
    val anthropicApiKey: String,
    val deepSeekApiKey: String,
    val qwenApiKey: String,
    val geminiApiKey: String,
    val localServerUrl: String,       // LM Studio (:1234/v1), llama.cpp (:8080/v1), Ollama (:11434/v1)
    val localModelName: String,
    /** The active provider's model override ("" = its default); mirrors its slot in [providerModels]. */
    val directModel: String,
    val handwritingStyle: String,     // "cursive" | "print"
    val replyInkColor: String,        // "blue" | "black"
    val paperTemplate: String,        // "lined" | "blank" | "grid" | "dot"
    val writeSendAutoSubmit: Boolean, // Write "send" with pen to submit automatically
    val fontSizeSp: Float,
    val lineSpacingMult: Float,
    val instantReveal: Boolean,
    val inkwellTone: String,
    val inkwellNeverSent: Boolean,
    val askBeforeSendingPhotos: Boolean,
    val monthlyBudgetUsd: Double,
    val dailyLimitMinutes: Int,       // 0 = off
    val userName: String,
    val riddleIdleDelayMs: Long = SettingsStore.DEFAULT_RIDDLE_IDLE_DELAY_MS,
    val riddleMemoryEnabled: Boolean = true,
    // Diary: who answers (see DiaryVoices), the writer's own pre-prompt for "custom", and the page ruling.
    val riddleVoice: String = "mysterious",
    val riddleCustomPrompt: String = "",
    val riddlePaperTemplate: String = "blank",
    val paperColorMode: String = SettingsStore.PAPER_MODE_WARM, // "warm" | "pure_white"
    val reminderResiliencePromptDismissed: Boolean = false,
    // Free / OpenAI-compatible presets (provider id "compat"); see AiPresets.
    val compatPresetId: String = "",
    val compatModel: String = "",                  // optional override for the preset's model
    val compatKeys: Map<String, String> = emptyMap(), // preset id -> key (secure storage)
    val compatAccountId: String = "",              // Cloudflare account id (not secret)
    /** Provider for Coding mode and photo pages the default cannot read; "" = always the default. */
    val heavyProvider: String = "",
    /** True once the AI setup wizard was finished or skipped. */
    val setupDone: Boolean = false,
    /** Model override remembered per cloud provider (see [ProviderModels]); not secret. */
    val providerModels: Map<String, String> = emptyMap(),
    /** Local model names picked recently, newest first. */
    val recentLocalModels: List<String> = emptyList(),
) {
    /** The key for the selected free preset, or "" if none. */
    val compatApiKey: String get() = compatKeys[compatPresetId].orEmpty()

    /** True if any AI route is configured (used to decide whether to show the first-run wizard). */
    val hasAnyAiConfigured: Boolean
        get() = connectionMode == "gateway" ||
            listOf(openAiApiKey, anthropicApiKey, deepSeekApiKey, qwenApiKey, geminiApiKey).any { it.isNotBlank() } ||
            compatKeys.values.any { it.isNotBlank() } ||
            preferredProvider == "local"
}

class SettingsStore(context: Context) {
    companion object {
        private const val PREFS_NAME = "ink_local_settings"
        private const val SECURE_PREFS_NAME = "ink_secure_credentials"
        const val DEFAULT_BASE_URL = "http://your-mac.local:8787"
        const val DEFAULT_LOCAL_SERVER_URL = "http://your-mac.local:1234/v1"
        const val DEFAULT_RIDDLE_IDLE_DELAY_MS = 2800L
        const val PAPER_MODE_WARM = "warm"
        const val PAPER_MODE_PURE_WHITE = "pure_white"

        private const val COMPAT_KEY_PREFIX = "compat_credential_"

        private val SECRET_KEYS = listOf(
            "gateway_pairing",
            "openai_credential",
            "anthropic_credential",
            "deepseek_credential",
            "qwen_credential",
            "gemini_credential",
        )
    }

    private val appContext: Context = context.applicationContext

    private val prefs: SharedPreferences =
        appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val securePrefs: SharedPreferences by lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        createSecurePrefs(appContext).also { secure ->
            migratePlaintextSecretsIfNeeded(secure)
        }
    }

    @Volatile
    private var cachedConfig: GatewayConfig? = null

    /**
     * Fast non-secret lookup used by MainActivity before the first frame so cold launch
     * never blocks on Android Keystore / EncryptedSharedPreferences IPC.
     */
    fun loadPaperColorMode(): String =
        cachedConfig?.paperColorMode
            ?: prefs.getString("paper_color_mode", PAPER_MODE_WARM)
            ?: PAPER_MODE_WARM

    /** Pre-initializes EncryptedSharedPreferences and caches config on a background thread. */
    fun warmUp() {
        load()
    }

    private fun createSecurePrefs(context: Context): SharedPreferences {
        fun build(): SharedPreferences {
            val masterKey = MasterKey.Builder(context)
                .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
                .build()
            return EncryptedSharedPreferences.create(
                context,
                SECURE_PREFS_NAME,
                masterKey,
                EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
            )
        }
        return try {
            build()
        } catch (_: Exception) {
            // Recover cleanly if the encrypted keyset or Keystore entry became unreadable
            runCatching {
                val ks = KeyStore.getInstance("AndroidKeyStore")
                ks.load(null)
                ks.deleteEntry(MasterKey.DEFAULT_MASTER_KEY_ALIAS)
            }
            context.deleteSharedPreferences(SECURE_PREFS_NAME)
            build()
        }
    }

    private fun migratePlaintextSecretsIfNeeded(targetSecurePrefs: SharedPreferences) {
        val plainEditor = prefs.edit()
        val secureEditor = targetSecurePrefs.edit()
        var migrated = false
        for (key in SECRET_KEYS) {
            if (prefs.contains(key)) {
                val legacyValue = prefs.getString(key, "").orEmpty()
                if (legacyValue.isNotBlank() && targetSecurePrefs.getString(key, "").isNullOrBlank()) {
                    secureEditor.putString(key, legacyValue)
                }
                plainEditor.remove(key)
                migrated = true
            }
        }
        if (migrated && secureEditor.commit()) {
            plainEditor.apply()
        }
    }

    /**
     * One-time move of the old shared "direct_model" override into the slot of the provider it was
     * saved for. The old key is removed afterwards, and an existing slot is never overwritten.
     */
    private fun migrateLegacyDirectModel() {
        if (!prefs.contains(ProviderModels.LEGACY_KEY)) return
        val legacy = prefs.getString(ProviderModels.LEGACY_KEY, "")
        val active = prefs.getString("provider", "anthropic") ?: "anthropic"
        val before = readModelSlots()
        val after = ProviderModels.migrateLegacy(legacy, active, before)
        val editor = prefs.edit()
        after.forEach { (provider, model) ->
            if (before[provider] != model) editor.putString(ProviderModels.slotKey(provider), model)
        }
        editor.remove(ProviderModels.LEGACY_KEY).commit()
    }

    private fun readModelSlots(): Map<String, String> =
        ProviderModels.CLOUD
            .associateWith { prefs.getString(ProviderModels.slotKey(it), "").orEmpty().trim() }
            .filterValues { it.isNotBlank() }

    fun load(): GatewayConfig {
        cachedConfig?.let { return it }
        return synchronized(this) {
            cachedConfig?.let { return@synchronized it }
            migrateLegacyDirectModel()
            val connectionMode = prefs.getString("connection_mode", "direct") ?: "direct"
            val storedProvider = prefs.getString("provider", "anthropic") ?: "anthropic"
            val provider = if (connectionMode == "direct") ProviderModels.forDirect(storedProvider) else storedProvider
            val modelSlots = readModelSlots()
            val loaded = GatewayConfig(
                connectionMode = connectionMode,
                baseUrl = prefs.getString("base_url", DEFAULT_BASE_URL) ?: DEFAULT_BASE_URL,
                pairingCode = securePrefs.getString("gateway_pairing", "") ?: "",
                preferredProvider = provider,
                openAiApiKey = securePrefs.getString("openai_credential", "") ?: "",
                anthropicApiKey = securePrefs.getString("anthropic_credential", "") ?: "",
                deepSeekApiKey = securePrefs.getString("deepseek_credential", "") ?: "",
                qwenApiKey = securePrefs.getString("qwen_credential", "") ?: "",
                geminiApiKey = securePrefs.getString("gemini_credential", "") ?: "",
                localServerUrl = prefs.getString("local_server_url", DEFAULT_LOCAL_SERVER_URL) ?: DEFAULT_LOCAL_SERVER_URL,
                localModelName = prefs.getString("local_model_name", "") ?: "",
                directModel = ProviderModels.activeModel(modelSlots, provider),
                handwritingStyle = prefs.getString("handwriting_style", "cursive") ?: "cursive",
                replyInkColor = prefs.getString("reply_ink_color", "black") ?: "black",
                paperTemplate = prefs.getString("paper_template", "lined") ?: "lined",
                writeSendAutoSubmit = prefs.getBoolean("write_send_auto", false),
                fontSizeSp = prefs.getFloat("font_size_sp", 22f),
                lineSpacingMult = prefs.getFloat("line_spacing", 1.38f),
                instantReveal = prefs.getBoolean("instant_reveal", false),
                inkwellTone = prefs.getString("inkwell_tone", "calm, direct, reflective") ?: "calm, direct, reflective",
                inkwellNeverSent = prefs.getBoolean("inkwell_never_sent", false),
                askBeforeSendingPhotos = prefs.getBoolean("ask_before_photos", true),
                monthlyBudgetUsd = prefs.getString("monthly_budget", "20.0")?.toDoubleOrNull() ?: 20.0,
                dailyLimitMinutes = prefs.getInt("daily_limit_min", 0),
                userName = prefs.getString("user_name", "") ?: "",
                riddleIdleDelayMs = prefs.getLong("riddle_idle_delay_ms", DEFAULT_RIDDLE_IDLE_DELAY_MS),
                riddleMemoryEnabled = prefs.getBoolean("riddle_memory_enabled", true),
                riddleVoice = prefs.getString("riddle_voice", "mysterious") ?: "mysterious",
                riddleCustomPrompt = prefs.getString("riddle_custom_prompt", "") ?: "",
                riddlePaperTemplate = prefs.getString("riddle_paper_template", "blank") ?: "blank",
                paperColorMode = prefs.getString("paper_color_mode", PAPER_MODE_WARM) ?: PAPER_MODE_WARM,
                reminderResiliencePromptDismissed = prefs.getBoolean("reminder_resilience_prompt_dismissed", false),
                compatPresetId = prefs.getString("compat_preset", "") ?: "",
                compatModel = prefs.getString("compat_model", "") ?: "",
                compatKeys = securePrefs.all
                    .filterKeys { it.startsWith(COMPAT_KEY_PREFIX) }
                    .mapNotNull { (k, v) -> (v as? String)?.takeIf { it.isNotBlank() }?.let { k.removePrefix(COMPAT_KEY_PREFIX) to it } }
                    .toMap(),
                compatAccountId = prefs.getString("compat_account_id", "") ?: "",
                heavyProvider = prefs.getString("heavy_provider", "") ?: "",
                setupDone = prefs.getBoolean("setup_done", false),
                providerModels = modelSlots,
                recentLocalModels = ProviderModels.decodeRecent(prefs.getString(ProviderModels.RECENT_LOCAL_KEY, "")),
            )
            cachedConfig = loaded
            loaded
        }
    }

    /**
     * Applies [change] to the stored settings and saves the result, all under the store's lock, so
     * a slow background task never writes back an old copy over newer settings. [change] returns
     * null to leave everything as it is. Returns the settings as stored.
     */
    fun update(change: (GatewayConfig) -> GatewayConfig?): GatewayConfig = synchronized(this) {
        val current = load()
        val next = change(current)
        if (next == null || next == current) current else save(next)
    }

    /**
     * Saves [requested] and returns it as stored (trimmed, model slots and recent local models filled
     * in, and in direct mode a provider the tablet can run; see [ProviderModels.forMode]).
     */
    fun save(requested: GatewayConfig): GatewayConfig {
        val config = ProviderModels.forMode(requested)
        val slots = ProviderModels.slotsForSave(config)
        val normalized = config.copy(
            baseUrl = config.baseUrl.trim().trimEnd('/'),
            pairingCode = config.pairingCode.trim(),
            openAiApiKey = config.openAiApiKey.trim(),
            anthropicApiKey = config.anthropicApiKey.trim(),
            deepSeekApiKey = config.deepSeekApiKey.trim(),
            qwenApiKey = config.qwenApiKey.trim(),
            geminiApiKey = config.geminiApiKey.trim(),
            localServerUrl = config.localServerUrl.trim().trimEnd('/'),
            localModelName = config.localModelName.trim(),
            directModel = ProviderModels.activeModel(slots, config.preferredProvider),
            userName = config.userName.trim(),
            compatModel = config.compatModel.trim(),
            compatKeys = config.compatKeys.mapValues { it.value.trim() },
            compatAccountId = config.compatAccountId.trim(),
            providerModels = slots,
            recentLocalModels = ProviderModels.rememberLocal(config.recentLocalModels, config.localModelName),
        )
        synchronized(this) {
            cachedConfig = normalized
            securePrefs.edit()
                .putString("gateway_pairing", normalized.pairingCode)
                .putString("openai_credential", normalized.openAiApiKey)
                .putString("anthropic_credential", normalized.anthropicApiKey)
                .putString("deepseek_credential", normalized.deepSeekApiKey)
                .putString("qwen_credential", normalized.qwenApiKey)
                .putString("gemini_credential", normalized.geminiApiKey)
                .also { editor ->
                    // Drop keys for presets that were cleared, then write the current ones.
                    securePrefs.all.keys
                        .filter { it.startsWith(COMPAT_KEY_PREFIX) && normalized.compatKeys[it.removePrefix(COMPAT_KEY_PREFIX)].isNullOrBlank() }
                        .forEach { editor.remove(it) }
                    normalized.compatKeys.forEach { (id, key) ->
                        if (key.isNotBlank()) editor.putString(COMPAT_KEY_PREFIX + id, key)
                    }
                }
                .apply()

            prefs.edit()
                .putString("connection_mode", normalized.connectionMode)
                .putString("base_url", normalized.baseUrl)
                .putString("provider", normalized.preferredProvider)
                .putString("local_server_url", normalized.localServerUrl)
                .putString("local_model_name", normalized.localModelName)
                .also { editor ->
                    ProviderModels.CLOUD.forEach { p ->
                        val model = normalized.providerModels[p].orEmpty()
                        if (model.isBlank()) editor.remove(ProviderModels.slotKey(p))
                        else editor.putString(ProviderModels.slotKey(p), model)
                    }
                }
                .putString(ProviderModels.RECENT_LOCAL_KEY, ProviderModels.encodeRecent(normalized.recentLocalModels))
                .putString("handwriting_style", normalized.handwritingStyle)
                .putString("reply_ink_color", normalized.replyInkColor)
                .putString("paper_template", normalized.paperTemplate)
                .putBoolean("write_send_auto", normalized.writeSendAutoSubmit)
                .putFloat("font_size_sp", normalized.fontSizeSp)
                .putFloat("line_spacing", normalized.lineSpacingMult)
                .putBoolean("instant_reveal", normalized.instantReveal)
                .putString("inkwell_tone", normalized.inkwellTone)
                .putBoolean("inkwell_never_sent", normalized.inkwellNeverSent)
                .putBoolean("ask_before_photos", normalized.askBeforeSendingPhotos)
                .putString("monthly_budget", normalized.monthlyBudgetUsd.toString())
                .putInt("daily_limit_min", normalized.dailyLimitMinutes)
                .putString("user_name", normalized.userName)
                .putLong("riddle_idle_delay_ms", normalized.riddleIdleDelayMs)
                .putBoolean("riddle_memory_enabled", normalized.riddleMemoryEnabled)
                .putString("riddle_voice", normalized.riddleVoice)
                .putString("riddle_custom_prompt", normalized.riddleCustomPrompt.take(2000))
                .putString("riddle_paper_template", normalized.riddlePaperTemplate)
                .putString("paper_color_mode", normalized.paperColorMode)
                .putBoolean("reminder_resilience_prompt_dismissed", normalized.reminderResiliencePromptDismissed)
                .putString("compat_preset", normalized.compatPresetId)
                .putString("compat_model", normalized.compatModel)
                .putString("compat_account_id", normalized.compatAccountId)
                .putString("heavy_provider", normalized.heavyProvider)
                .putBoolean("setup_done", normalized.setupDone)
                .apply()
        }
        return normalized
    }
}
