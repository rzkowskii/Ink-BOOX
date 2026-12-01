package com.neonboox.ink

import com.neonboox.ink.ai.AiRouting
import com.neonboox.ink.ai.COMPAT_PROVIDER
import com.neonboox.ink.ai.Fetched
import com.neonboox.ink.ai.GatewayConfig
import com.neonboox.ink.ai.ModelChoice
import com.neonboox.ink.ai.ModelSwitcher
import com.neonboox.ink.ai.ProviderModels
import com.neonboox.ink.ai.SetupChoice
import com.neonboox.ink.ai.SetupPath
import com.neonboox.ink.ai.SetupWizard
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class ModelSwitcherUnitTests {

    private fun fresh() = GatewayConfig(
        connectionMode = "direct", baseUrl = "", pairingCode = "", preferredProvider = "anthropic",
        openAiApiKey = "", anthropicApiKey = "", deepSeekApiKey = "", qwenApiKey = "", geminiApiKey = "",
        localServerUrl = "http://your-mac.local:1234/v1", localModelName = "", directModel = "",
        handwritingStyle = "cursive", replyInkColor = "black", paperTemplate = "lined", writeSendAutoSubmit = false,
        fontSizeSp = 22f, lineSpacingMult = 1.38f, instantReveal = false, inkwellTone = "calm",
        inkwellNeverSent = false, askBeforeSendingPhotos = true, monthlyBudgetUsd = 20.0, dailyLimitMinutes = 0,
        userName = "",
    )

    /** A typical setup: Gemma on a local server plus a DeepSeek key. */
    private val gemmaAndDeepSeek = fresh().copy(
        preferredProvider = "local",
        localServerUrl = "http://studio.local:1234/v1",
        localModelName = "gemma-4-26b-a4b",
        deepSeekApiKey = "d-key",
    )

    private fun labels(rows: List<ModelChoice>) = rows.map { it.label }
    private fun active(rows: List<ModelChoice>) = rows.filter { it.active }

    // ---- Per-provider model slots ----

    @Test
    fun activeCloudSlotComesFromDirectModel() {
        val cfg = fresh().copy(
            preferredProvider = "deepseek",
            directModel = " deepseek-reasoner ",
            providerModels = mapOf("deepseek" to "stale", "anthropic" to "claude-opus-5", "local" to "ignored"),
        )
        assertEquals(
            mapOf("deepseek" to "deepseek-reasoner", "anthropic" to "claude-opus-5"),
            ProviderModels.slotsForSave(cfg)
        )
        // A local or free default has no slot and never stashes directModel anywhere.
        val local = cfg.copy(preferredProvider = "local", directModel = "x")
        assertEquals(mapOf("deepseek" to "stale", "anthropic" to "claude-opus-5"), ProviderModels.slotsForSave(local))
    }

    @Test
    fun loadFillsDirectModelFromActiveSlotOnly() {
        val slots = mapOf("deepseek" to "deepseek-reasoner", "openai" to "gpt-5")
        assertEquals("deepseek-reasoner", ProviderModels.activeModel(slots, "deepseek"))
        assertEquals("", ProviderModels.activeModel(slots, "anthropic"))
        assertEquals("", ProviderModels.activeModel(slots, "local"))
        assertEquals("", ProviderModels.activeModel(slots, COMPAT_PROVIDER))
    }

    @Test
    fun saveThenLoadRoundTripsEveryProvidersModel() {
        val edited = fresh().copy(
            preferredProvider = "openai",
            directModel = "gpt-5",
            providerModels = mapOf("deepseek" to "deepseek-reasoner"),
        )
        val stored = ProviderModels.slotsForSave(edited)
        // What load() rebuilds from those slots.
        val reloaded = edited.copy(providerModels = stored, directModel = ProviderModels.activeModel(stored, "openai"))
        assertEquals("gpt-5", reloaded.directModel)
        assertEquals("deepseek-reasoner", ProviderModels.modelFor(reloaded, "deepseek"))
        assertEquals("gpt-5", ProviderModels.modelFor(reloaded, "openai"))
        assertEquals("", ProviderModels.modelFor(reloaded, "qwen"))
    }

    @Test
    fun switchingProviderNeverCarriesAnotherProvidersModel() {
        for (from in ProviderModels.CLOUD) {
            for (to in ProviderModels.CLOUD - from) {
                val cfg = fresh().copy(preferredProvider = from, directModel = "model-for-$from")
                val switched = ProviderModels.switchTo(cfg, to)
                assertEquals("$from -> $to", "", switched.directModel)
                assertEquals(ProviderModels.defaultModel(to), ProviderModels.effectiveModel(to, switched.directModel))
                // ...and the old provider still remembers its own model.
                assertEquals("model-for-$from", ProviderModels.modelFor(switched, from))
                assertEquals("model-for-$from", ProviderModels.switchTo(switched, from).directModel)
            }
        }
    }

    @Test
    fun switchingBackAndForthKeepsEachModel() {
        var cfg = fresh().copy(anthropicApiKey = "a", deepSeekApiKey = "d", preferredProvider = "anthropic", directModel = "claude-opus-5")
        cfg = ProviderModels.switchTo(cfg, "deepseek").copy(directModel = "deepseek-reasoner")
        cfg = ProviderModels.switchTo(cfg, "local")
        assertEquals("", cfg.directModel)
        cfg = ProviderModels.switchTo(cfg, "anthropic")
        assertEquals("claude-opus-5", cfg.directModel)
        cfg = ProviderModels.switchTo(cfg, "deepseek")
        assertEquals("deepseek-reasoner", cfg.directModel)
    }

    @Test
    fun legacySharedModelMovesToTheProviderItWasSavedFor() {
        assertEquals(mapOf("deepseek" to "deepseek-reasoner"), ProviderModels.migrateLegacy("deepseek-reasoner", "deepseek", emptyMap()))
        // A name typed for another provider leaked in: it goes back to its owner.
        assertEquals(mapOf("deepseek" to "deepseek-chat"), ProviderModels.migrateLegacy("deepseek-chat", "anthropic", emptyMap()))
        // An unknown name stays with the active cloud provider.
        assertEquals(mapOf("qwen" to "my-finetune"), ProviderModels.migrateLegacy(" my-finetune ", "qwen", emptyMap()))
        // Saved while Local Mac or a free service was active: owner by name, or dropped.
        assertEquals(mapOf("openai" to "gpt-5"), ProviderModels.migrateLegacy("gpt-5", "local", emptyMap()))
        assertEquals(mapOf("openai" to "o4-mini"), ProviderModels.migrateLegacy("o4-mini", COMPAT_PROVIDER, emptyMap()))
        assertEquals(emptyMap<String, String>(), ProviderModels.migrateLegacy("mystery", "local", emptyMap()))
        assertEquals(emptyMap<String, String>(), ProviderModels.migrateLegacy("", "deepseek", emptyMap()))
        assertEquals(emptyMap<String, String>(), ProviderModels.migrateLegacy(null, "deepseek", emptyMap()))
    }

    @Test
    fun legacyMigrationNeverOverwritesAndIsIdempotent() {
        val existing = mapOf("deepseek" to "deepseek-chat")
        assertEquals(existing, ProviderModels.migrateLegacy("deepseek-reasoner", "deepseek", existing))
        val once = ProviderModels.migrateLegacy("claude-opus-5", "anthropic", existing)
        val twice = ProviderModels.migrateLegacy("claude-opus-5", "anthropic", once)
        assertEquals(mapOf("deepseek" to "deepseek-chat", "anthropic" to "claude-opus-5"), once)
        assertEquals(once, twice)
    }

    @Test
    fun claudeOnlyRunsClaudeIds() {
        assertEquals("claude-opus-5", ProviderModels.effectiveModel("anthropic", " claude-opus-5 "))
        assertEquals(ProviderModels.defaultModel("anthropic"), ProviderModels.effectiveModel("anthropic", "deepseek-chat"))
        assertEquals("deepseek-chat", ProviderModels.effectiveModel("deepseek", ""))
        assertEquals("gpt-4.1", ProviderModels.effectiveModel("openai", " "))
    }

    @Test
    fun recentLocalModelsAreNewestFirstWithoutDuplicates() {
        var recent = emptyList<String>()
        listOf("gemma-4-26b-a4b", "qwen3.8:27b", "gemma-4-26b-a4b", " ", "local-model", "a", "b", "c", "d")
            .forEach { recent = ProviderModels.rememberLocal(recent, it) }
        assertEquals(listOf("d", "c", "b", "a", "gemma-4-26b-a4b"), recent)
        assertEquals(recent, ProviderModels.decodeRecent(ProviderModels.encodeRecent(recent)))
        assertEquals(emptyList<String>(), ProviderModels.decodeRecent(null))
    }

    @Test
    fun setupWizardKeepsTheOldProvidersModelInItsSlot() {
        val start = fresh().copy(anthropicApiKey = "a", preferredProvider = "anthropic", directModel = "claude-opus-5")
        val out = SetupWizard.apply(start, SetupChoice(SetupPath.OWN_KEY, paidProvider = "deepseek", paidKey = "d"))
        assertEquals("", out.directModel)
        assertEquals("claude-opus-5", ProviderModels.modelFor(out, "anthropic"))
        assertEquals("claude-opus-5", ProviderModels.switchTo(out, "anthropic").directModel)
    }

    @Test
    fun routedHeavyProviderRunsItsOwnRememberedModel() {
        val cfg = fresh().copy(
            preferredProvider = "deepseek", directModel = "deepseek-reasoner", deepSeekApiKey = "d",
            anthropicApiKey = "a", heavyProvider = "anthropic", providerModels = mapOf("anthropic" to "claude-opus-5"),
        )
        val coding = AiRouting.effectiveConfig(cfg, "coding", hasImages = false)
        assertEquals("anthropic", coding.preferredProvider)
        assertEquals("claude-opus-5", coding.directModel)
        val photo = AiRouting.effectiveConfig(cfg, "notebook", hasImages = true)
        assertEquals("claude-opus-5", photo.directModel)
        assertSame(cfg, AiRouting.effectiveConfig(cfg, "notebook", hasImages = false))
    }

    // ---- Switcher list ----

    @Test
    fun onlyProvidersWithAKeyAreListed() {
        assertTrue(ModelSwitcher.build(fresh()).isEmpty())
        val cfg = fresh().copy(
            preferredProvider = "deepseek", deepSeekApiKey = "d", anthropicApiKey = "a",
            providerModels = mapOf("anthropic" to "claude-opus-5"),
        )
        val rows = ModelSwitcher.build(cfg)
        assertEquals(listOf("Claude · claude-opus-5", "DeepSeek · deepseek-chat"), labels(rows))
        assertEquals(listOf("deepseek"), active(rows).map { it.provider })
        assertFalse(rows.any { it.provider in setOf("openai", "qwen", "gemini", "local", COMPAT_PROVIDER) })
    }

    @Test
    fun localGemmaPlusDeepSeekListsBothWithGemmaActive() {
        val rows = ModelSwitcher.build(
            gemmaAndDeepSeek,
            local = Fetched.Listed(listOf("gemma-4-26b-a4b", "text-embedding-nomic-embed-text-v1.5", "qwen3-reranker-4b", "qwen3.8:27b")),
        )
        assertEquals(
            listOf("DeepSeek · deepseek-chat", "Local Mac · gemma-4-26b-a4b", "Local Mac · qwen3.8:27b"),
            labels(rows)
        )
        assertEquals(listOf("Local Mac · gemma-4-26b-a4b"), labels(active(rows)))
    }

    @Test
    fun localFallsBackToRememberedNamesWhenTheMacIsAway() {
        val cfg = gemmaAndDeepSeek.copy(recentLocalModels = listOf("gemma-4-26b-a4b", "qwen3.8:27b"))
        val away = ModelSwitcher.build(cfg, local = Fetched.Unreachable).filter { it.provider == "local" }
        assertEquals(
            listOf("Local Mac · gemma-4-26b-a4b (not reachable)", "Local Mac · qwen3.8:27b (not reachable)"),
            labels(away)
        )
        assertTrue(away.none { it.reachable })
        assertTrue(away.first().active)
        // Before the Mac has been asked, the same names show without the warning.
        val notAsked = ModelSwitcher.build(cfg).filter { it.provider == "local" }
        assertEquals(listOf("Local Mac · gemma-4-26b-a4b", "Local Mac · qwen3.8:27b"), labels(notAsked))
        assertTrue(notAsked.all { it.reachable })
    }

    @Test
    fun currentLocalModelStaysVisibleWhenTheServerNoLongerListsIt() {
        val rows = ModelSwitcher.build(gemmaAndDeepSeek, local = Fetched.Listed(listOf("qwen3.8:27b")))
            .filter { it.provider == "local" }
        assertEquals(listOf("Local Mac · qwen3.8:27b", "Local Mac · gemma-4-26b-a4b (not listed)"), labels(rows))
        assertEquals("gemma-4-26b-a4b", active(rows).single().model)
    }

    @Test
    fun unsetLocalServerIsNotOffered() {
        val cfg = fresh().copy(deepSeekApiKey = "d", preferredProvider = "deepseek")
        assertFalse(ModelSwitcher.localConfigured(cfg))
        assertFalse(ModelSwitcher.shouldFetchLocal(cfg))
        assertTrue(ModelSwitcher.build(cfg, local = Fetched.Unreachable).none { it.provider == "local" })
        assertTrue(ModelSwitcher.shouldFetchLocal(gemmaAndDeepSeek))
        assertFalse(ModelSwitcher.shouldFetchLocal(gemmaAndDeepSeek.copy(connectionMode = "gateway")))
    }

    @Test
    fun freePresetIsListedOnlyWhenReady() {
        val groq = fresh().copy(compatPresetId = "groq", compatKeys = mapOf("groq" to "g"), preferredProvider = COMPAT_PROVIDER)
        val row = ModelSwitcher.build(groq).single()
        assertEquals("Groq · openai/gpt-oss-120b", row.label)
        assertTrue(row.active)
        assertEquals("groq", row.presetId)
        assertTrue(ModelSwitcher.build(groq.copy(compatKeys = emptyMap())).isEmpty())
        val cf = fresh().copy(compatPresetId = "cloudflare", compatKeys = mapOf("cloudflare" to "t"))
        assertTrue(ModelSwitcher.build(cf).isEmpty())
        assertEquals(1, ModelSwitcher.build(cf.copy(compatAccountId = "acc")).size)
    }

    @Test
    fun gatewayModeListsOnlyWhatTheMacHolds() {
        val cfg = gemmaAndDeepSeek.copy(connectionMode = "gateway", baseUrl = "http://studio.local:8787", preferredProvider = "anthropic")
        val rows = ModelSwitcher.build(
            cfg,
            local = Fetched.Listed(listOf("gemma-4-26b-a4b")),
            gateway = Fetched.Listed(linkedMapOf("anthropic" to "claude-sonnet-5-5", "local" to "")),
        )
        assertEquals(listOf("Claude · claude-sonnet-5-5 via Mac", "Local Mac via Mac"), labels(rows))
        assertTrue(rows.all { it.viaGateway })
        assertEquals(listOf("anthropic"), active(rows).map { it.provider })
        // The tablet's own DeepSeek key is not usable through the Mac, so it is not offered.
        assertTrue(rows.none { it.provider == "deepseek" })

        val away = ModelSwitcher.build(cfg, gateway = Fetched.Unreachable).single()
        assertEquals("Claude via Mac (Mac not reachable)", away.label)
        assertTrue(away.active)
        assertTrue(ModelSwitcher.shouldFetchGateway(cfg))
        assertFalse(ModelSwitcher.shouldFetchGateway(gemmaAndDeepSeek))
    }

    // ---- Picking a row ----

    @Test
    fun pickingDeepSeekFromGemmaKeepsGemmaForLater() {
        val rows = ModelSwitcher.build(gemmaAndDeepSeek, local = Fetched.Listed(listOf("gemma-4-26b-a4b")))
        val deepSeek = ModelSwitcher.apply(gemmaAndDeepSeek, rows.first { it.provider == "deepseek" })
        assertEquals("deepseek", deepSeek.preferredProvider)
        assertEquals("", deepSeek.directModel)
        assertEquals("deepseek-chat", ProviderModels.effectiveModel("deepseek", deepSeek.directModel))
        assertEquals("gemma-4-26b-a4b", deepSeek.localModelName)
        assertEquals("d-key", deepSeek.deepSeekApiKey)
        assertEquals("DeepSeek · deepseek-chat", ModelSwitcher.currentLabel(deepSeek))

        val back = ModelSwitcher.apply(deepSeek, ModelSwitcher.build(deepSeek, local = Fetched.Listed(listOf("gemma-4-26b-a4b"))).first { it.provider == "local" })
        assertEquals("local", back.preferredProvider)
        assertEquals("gemma-4-26b-a4b", back.localModelName)
        assertEquals("Local Mac · gemma-4-26b-a4b", ModelSwitcher.currentLabel(back))
    }

    @Test
    fun pickingALocalModelRemembersItAndLeavesCloudModelsAlone() {
        val cfg = gemmaAndDeepSeek.copy(preferredProvider = "deepseek", directModel = "deepseek-reasoner")
        val out = ModelSwitcher.apply(cfg, ModelChoice("local", "qwen3.8:27b", "Local Mac · qwen3.8:27b", active = false))
        assertEquals("local", out.preferredProvider)
        assertEquals("qwen3.8:27b", out.localModelName)
        assertEquals("qwen3.8:27b", out.recentLocalModels.first())
        assertEquals("", out.directModel)
        assertEquals("deepseek-reasoner", ProviderModels.modelFor(out, "deepseek"))
    }

    @Test
    fun pickingAProviderWithoutAKeyChangesNothing() {
        val cfg = gemmaAndDeepSeek
        val out = ModelSwitcher.apply(cfg, ModelChoice("anthropic", "claude-sonnet-5-5", "Claude", active = false))
        assertSame(cfg, out)
        assertEquals("", out.anthropicApiKey)
    }

    @Test
    fun pickingThroughTheMacOnlyChangesTheProvider() {
        val cfg = gemmaAndDeepSeek.copy(connectionMode = "gateway", preferredProvider = "local")
        val out = ModelSwitcher.apply(cfg, ModelChoice("anthropic", "claude-sonnet-5-5", "Claude via Mac", active = false, viaGateway = true))
        assertEquals("anthropic", out.preferredProvider)
        assertEquals("gateway", out.connectionMode)
        assertEquals("gemma-4-26b-a4b", out.localModelName)
        assertEquals("", out.anthropicApiKey)
        assertEquals("Claude via Mac", ModelSwitcher.currentLabel(out))
    }

    @Test
    fun switchingFreePresetClearsItsOldOverride() {
        val cfg = fresh().copy(compatPresetId = "groq", compatModel = "custom", preferredProvider = "deepseek", deepSeekApiKey = "d")
        val same = ModelSwitcher.apply(cfg, ModelChoice(COMPAT_PROVIDER, "custom", "Groq", active = false, presetId = "groq"))
        assertEquals(COMPAT_PROVIDER, same.preferredProvider)
        assertEquals("custom", same.compatModel)
        val other = ModelSwitcher.apply(cfg, ModelChoice(COMPAT_PROVIDER, "x", "OpenRouter", active = false, presetId = "openrouter_free"))
        assertEquals("openrouter_free", other.compatPresetId)
        assertEquals("", other.compatModel)
    }

    @Test
    fun screenCopiesKeepTheirOwnSettingsButTakeTheStoredModel() {
        val diaryCopy = gemmaAndDeepSeek.copy(riddleVoice = "custom", riddlePaperTemplate = "lined")
        val stored = ModelSwitcher.apply(gemmaAndDeepSeek, ModelSwitcher.build(gemmaAndDeepSeek).first { it.provider == "deepseek" })
        val merged = ModelSwitcher.withRoutingFrom(diaryCopy.copy(riddlePaperTemplate = "dot"), stored)
        assertEquals("deepseek", merged.preferredProvider)
        assertEquals("dot", merged.riddlePaperTemplate)
        assertEquals("custom", merged.riddleVoice)
        assertEquals("gemma-4-26b-a4b", merged.localModelName)
    }

    @Test
    fun aRowForTheOtherConnectionModeOrAMacOnlyNameIsRefused() {
        // A "via Mac" row still on screen after switching to direct mode changes nothing.
        val viaMac = ModelChoice("ollama", "qwen2.5:14b", "Ollama · qwen2.5:14b via Mac", active = false, viaGateway = true)
        assertSame(gemmaAndDeepSeek, ModelSwitcher.apply(gemmaAndDeepSeek, viaMac))
        // ...and a direct row in gateway mode too.
        val gateway = gemmaAndDeepSeek.copy(connectionMode = "gateway")
        assertSame(gateway, ModelSwitcher.apply(gateway, ModelChoice("deepseek", "deepseek-chat", "DeepSeek", active = false)))
        // A name only the Mac can run is never stored for direct mode.
        assertSame(gemmaAndDeepSeek, ModelSwitcher.apply(gemmaAndDeepSeek, ModelChoice("ollama", "", "Ollama", active = false)))
        // Through the Mac, its Ollama can be picked.
        assertEquals("ollama", ModelSwitcher.apply(gateway, viaMac).preferredProvider)
    }

    @Test
    fun theMacsOllamaBecomesLocalMacInDirectMode() {
        val gateway = gemmaAndDeepSeek.copy(connectionMode = "gateway", preferredProvider = "ollama")
        assertSame(gateway, ProviderModels.forMode(gateway))
        val direct = ProviderModels.forMode(gateway.copy(connectionMode = "direct"))
        assertEquals("local", direct.preferredProvider)
        assertEquals("gemma-4-26b-a4b", direct.localModelName)
        for (p in ProviderModels.DIRECT) assertEquals(p, ProviderModels.forDirect(p))
        assertFalse(ProviderModels.canRunDirect("ollama"))
    }

    @Test
    fun thePlaceholderLocalAddressIsNeverAsked() {
        val placeholder = gemmaAndDeepSeek.copy(localServerUrl = "http://your-mac.local:11434/v1")
        assertTrue(ModelSwitcher.localConfigured(placeholder))
        assertFalse(ModelSwitcher.shouldFetchLocal(placeholder))
    }

    // ---- Picking with a partner provider (setup "Both") ----

    /** Setup "Both": Gemma on the Mac by default, DeepSeek as the paid partner. */
    private val bothGemmaDeepSeek = gemmaAndDeepSeek.copy(heavyProvider = "deepseek")

    @Test
    fun pickingTheTextOnlyPartnerKeepsGemmaForPhotos() {
        assertEquals("deepseek", AiRouting.providerFor(bothGemmaDeepSeek, "coding", hasImages = false))
        assertEquals("local", AiRouting.providerFor(bothGemmaDeepSeek, "notebook", hasImages = true))
        assertEquals("Local Mac · gemma-4-26b-a4b · coding → DeepSeek", ModelSwitcher.currentLabel(bothGemmaDeepSeek))

        val deepSeek = ModelSwitcher.apply(bothGemmaDeepSeek, ModelChoice("deepseek", "deepseek-chat", "DeepSeek", active = false))
        assertEquals("deepseek", deepSeek.preferredProvider)
        assertEquals("local", deepSeek.heavyProvider)
        // Photos go to Gemma, which reads them; coding and text stay on DeepSeek.
        assertEquals("local", AiRouting.providerFor(deepSeek, "notebook", hasImages = true))
        assertEquals("deepseek", AiRouting.providerFor(deepSeek, "coding", hasImages = false))
        assertEquals("deepseek", AiRouting.providerFor(deepSeek, "notebook", hasImages = false))
        assertEquals("DeepSeek · deepseek-chat · photos → Local Mac", ModelSwitcher.currentLabel(deepSeek))

        // Back on Gemma, DeepSeek takes Coding again.
        val back = ModelSwitcher.apply(deepSeek, ModelChoice("local", "gemma-4-26b-a4b", "Local Mac · gemma-4-26b-a4b", active = false))
        assertEquals("local", back.preferredProvider)
        assertEquals("deepseek", back.heavyProvider)
        assertEquals("deepseek", AiRouting.providerFor(back, "coding", hasImages = false))
    }

    @Test
    fun pickingAnotherDefaultKeepsThePartnerAndSaysSo() {
        val cfg = bothGemmaDeepSeek.copy(anthropicApiKey = "a")
        val claude = ModelSwitcher.apply(cfg, ModelChoice("anthropic", "", "Claude", active = false))
        assertEquals("deepseek", claude.heavyProvider)
        assertEquals("Claude · claude-sonnet-5-5 · coding → DeepSeek", ModelSwitcher.currentLabel(claude))
        // A pick without a partner stays a single route.
        val single = ModelSwitcher.apply(gemmaAndDeepSeek, ModelChoice("deepseek", "", "DeepSeek", active = false))
        assertEquals("", single.heavyProvider)
        assertEquals("DeepSeek · deepseek-chat", ModelSwitcher.currentLabel(single))
    }

    @Test
    fun aLocalOrFreePartnerNeverTakesCoding() {
        val cfg = gemmaAndDeepSeek.copy(preferredProvider = "deepseek", heavyProvider = "local")
        assertEquals("deepseek", AiRouting.providerFor(cfg, "coding", hasImages = false))
        assertEquals("local", AiRouting.providerFor(cfg, "notebook", hasImages = true))
        // A coding page with a photo still goes where the photo can be read.
        assertEquals("local", AiRouting.providerFor(cfg, "coding", hasImages = true))
        // A free service as partner only reads photos as well.
        val free = cfg.copy(heavyProvider = COMPAT_PROVIDER, compatPresetId = "groq", compatKeys = mapOf("groq" to "g"))
        assertEquals("deepseek", AiRouting.providerFor(free, "coding", hasImages = false))
        assertEquals(COMPAT_PROVIDER, AiRouting.providerFor(free, "notebook", hasImages = true))
    }

    @Test
    fun rerunningSetupKeepsTheChosenLocalModel() {
        val out = SetupWizard.apply(
            gemmaAndDeepSeek.copy(deepSeekApiKey = ""),
            SetupChoice(SetupPath.BOTH, freePresetId = "ollama", localUrl = "http://studio.local:11434/v1", paidProvider = "deepseek", paidKey = "d")
        )
        assertEquals("gemma-4-26b-a4b", out.localModelName)
        assertEquals("deepseek", out.heavyProvider)
        assertEquals("d", out.deepSeekApiKey)
        // A placeholder name is still replaced by the preset's.
        val fromPlaceholder = SetupWizard.apply(fresh().copy(localModelName = "local-model"), SetupChoice(SetupPath.FREE, freePresetId = "ollama"))
        assertEquals("qwen3.8:27b", fromPlaceholder.localModelName)
    }

    @Test
    fun homeLabelNamesTheModelBriefly() {
        assertEquals("gemma-4-26b-a4b-it-4bit", ModelSwitcher.shortLabel(gemmaAndDeepSeek.copy(localModelName = "mlx-community/gemma-4-26b-a4b-it-4bit")))
        assertEquals("Local Mac", ModelSwitcher.shortLabel(gemmaAndDeepSeek.copy(localModelName = "local-model")))
        assertEquals("DeepSeek", ModelSwitcher.shortLabel(gemmaAndDeepSeek.copy(preferredProvider = "deepseek")))
        assertEquals("Ollama via Mac", ModelSwitcher.shortLabel(gemmaAndDeepSeek.copy(connectionMode = "gateway", preferredProvider = "ollama")))
    }

    // ---- Server replies ----

    @Test
    fun parsesModelListsAndGatewayProviders() {
        val models = """{"object":"list","data":[{"id":"gemma-4-26b-a4b"},{"id":" "},{"id":"text-embedding-x"},{"id":"gemma-4-26b-a4b"}]}"""
        assertEquals(listOf("gemma-4-26b-a4b", "text-embedding-x"), ModelSwitcher.parseModelIds(models))
        assertEquals(emptyList<String>(), ModelSwitcher.parseModelIds("not json"))
        assertTrue(ModelSwitcher.isEmbeddingModel("text-embedding-x"))
        assertTrue(ModelSwitcher.isEmbeddingModel("Qwen3-Reranker-4B"))
        assertFalse(ModelSwitcher.isEmbeddingModel("gemma-4-26b-a4b"))

        val health = """{"status":"ok","providers":{
            "anthropic":{"configured":true,"model":"claude-sonnet-5-5"},
            "openai":{"configured":false,"model":"gpt-4.1"},
            "local":{"configured":true,"model":"local-model"}}}"""
        assertEquals(
            mapOf("anthropic" to "claude-sonnet-5-5", "local" to "local-model"),
            ModelSwitcher.parseGatewayProviders(health)
        )
        assertEquals(emptyMap<String, String>(), ModelSwitcher.parseGatewayProviders("{}"))
    }

    @Test
    fun labelsNameTheProviderAndModel() {
        assertEquals("Local Mac", ModelSwitcher.currentLabel(fresh().copy(preferredProvider = "local")))
        assertEquals("Claude · claude-sonnet-5-5", ModelSwitcher.currentLabel(fresh()))
        assertEquals("Free AI (not set up)", ModelSwitcher.currentLabel(fresh().copy(preferredProvider = COMPAT_PROVIDER)))
        assertNull(ProviderModels.providerForModelName("mystery"))
        assertEquals("gemini", ProviderModels.providerForModelName("Gemini-3.5-flash-lite"))
    }
}
