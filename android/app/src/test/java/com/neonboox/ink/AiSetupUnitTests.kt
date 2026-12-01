package com.neonboox.ink

import com.neonboox.ink.ai.AiPresets
import com.neonboox.ink.ai.AiRouting
import com.neonboox.ink.ai.COMPAT_PROVIDER
import com.neonboox.ink.ai.DataUse
import com.neonboox.ink.ai.GatewayConfig
import com.neonboox.ink.ai.SetupChoice
import com.neonboox.ink.ai.SetupPath
import com.neonboox.ink.ai.SetupWizard
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AiSetupUnitTests {

    private fun fresh() = GatewayConfig(
        connectionMode = "direct", baseUrl = "", pairingCode = "", preferredProvider = "anthropic",
        openAiApiKey = "", anthropicApiKey = "", deepSeekApiKey = "", qwenApiKey = "", geminiApiKey = "",
        localServerUrl = "http://your-mac.local:1234/v1", localModelName = "", directModel = "",
        handwritingStyle = "cursive", replyInkColor = "black", paperTemplate = "lined", writeSendAutoSubmit = false,
        fontSizeSp = 22f, lineSpacingMult = 1.38f, instantReveal = false, inkwellTone = "calm",
        inkwellNeverSent = false, askBeforeSendingPhotos = true, monthlyBudgetUsd = 20.0, dailyLimitMinutes = 0,
        userName = "",
    )

    private val paidKeys = fresh().copy(
        anthropicApiKey = "a-key", openAiApiKey = "o-key", deepSeekApiKey = "d-key",
        qwenApiKey = "q-key", geminiApiKey = "g-key", directModel = "claude-sonnet-5-5",
    )

    @Test
    fun allOriginalPaidProvidersAreStillOffered() {
        val ids = AiPresets.paid.map { it.provider }.toSet()
        assertEquals(setOf("anthropic", "openai", "deepseek", "qwen", "gemini"), ids)
    }

    @Test
    fun presetsHaveUniqueIdsHttpsUrlsAndKnownProviders() {
        val ids = AiPresets.free.map { it.id }
        assertEquals(ids.size, ids.toSet().size)
        AiPresets.free.forEach { p ->
            assertTrue(p.id, p.provider in setOf(COMPAT_PROVIDER, "gemini", "local"))
            assertTrue(p.id, p.keyUrl.startsWith("https://"))
            if (p.provider == COMPAT_PROVIDER) assertTrue(p.id, p.baseUrl.startsWith("https://"))
            assertFalse(p.id, p.cardRequired)
            assertTrue(p.id, p.privacyNote.isNotBlank())
        }
        // Services that may train on free-tier data must say so.
        assertEquals(DataUse.MAY_TRAIN, AiPresets.byId("gemini_free")!!.dataUse)
        assertEquals(DataUse.LOCAL_ONLY, AiPresets.byId("ollama")!!.dataUse)
    }

    @Test
    fun cloudflareUrlFillsAccountId() {
        val cf = AiPresets.byId("cloudflare")!!
        assertEquals(
            "https://api.cloudflare.com/client/v4/accounts/abc123/ai/v1/chat/completions",
            cf.chatCompletionsUrl(" abc123 ")
        )
    }

    @Test
    fun presetPicksVisionModelOnlyForImages() {
        val groq = AiPresets.byId("groq")!!
        assertEquals(groq.textModel, groq.modelFor(hasImages = false))
        assertEquals(groq.visionModel, groq.modelFor(hasImages = true))
        assertEquals("my-model", groq.modelFor(hasImages = true, override = " my-model "))
        val textOnly = groq.copy(visionModel = null)
        assertFalse(textOnly.supportsVision)
        assertEquals(textOnly.textModel, textOnly.modelFor(hasImages = true))
    }

    @Test
    fun servicesWithoutAFreeNoCardApiAreNotOffered() {
        listOf("cerebras", "mistral", "nvidia").forEach { assertNull(it, AiPresets.byId(it)) }
    }

    @Test
    fun wizardShowsOnlyOnFreshInstalls() {
        assertTrue(SetupWizard.shouldShowOnLaunch(fresh()))
        assertFalse(SetupWizard.shouldShowOnLaunch(fresh().copy(anthropicApiKey = "k")))
        assertFalse(SetupWizard.shouldShowOnLaunch(fresh().copy(connectionMode = "gateway")))
        assertFalse(SetupWizard.shouldShowOnLaunch(fresh().copy(setupDone = true)))
        assertFalse(SetupWizard.shouldShowOnLaunch(fresh().copy(compatKeys = mapOf("groq" to "k"))))
    }

    @Test
    fun skipKeepsEverythingAndMarksDone() {
        val out = SetupWizard.apply(paidKeys, SetupChoice(SetupPath.SKIP))
        assertEquals(paidKeys.copy(setupDone = true), out)
    }

    @Test
    fun freeChoiceKeepsEveryPaidKey() {
        val out = SetupWizard.apply(paidKeys, SetupChoice(SetupPath.FREE, freePresetId = "groq", freeKey = " gsk "))
        assertEquals(COMPAT_PROVIDER, out.preferredProvider)
        assertEquals("groq", out.compatPresetId)
        assertEquals("gsk", out.compatApiKey)
        assertEquals("", out.heavyProvider)
        assertEquals("", out.directModel)
        assertTrue(out.setupDone)
        listOf(out.anthropicApiKey, out.openAiApiKey, out.deepSeekApiKey, out.qwenApiKey, out.geminiApiKey)
            .zip(listOf("a-key", "o-key", "d-key", "q-key", "g-key"))
            .forEach { (got, want) -> assertEquals(want, got) }
    }

    @Test
    fun geminiFreeUsesNativeGeminiProvider() {
        val out = SetupWizard.apply(fresh(), SetupChoice(SetupPath.FREE, freePresetId = "gemini_free", freeKey = "AIza"))
        assertEquals("gemini", out.preferredProvider)
        assertEquals("AIza", out.geminiApiKey)
        assertEquals("gemini-3.5-flash-lite", out.directModel)
    }

    @Test
    fun ollamaNeedsNoKeyAndUsesLocalProvider() {
        val c = SetupChoice(SetupPath.FREE, freePresetId = "ollama")
        assertNull(SetupWizard.missing(c))
        val out = SetupWizard.apply(fresh(), c)
        assertEquals("local", out.preferredProvider)
        assertEquals("http://your-mac.local:11434/v1", out.localServerUrl)
        assertEquals("qwen3.8:27b", out.localModelName)
    }

    @Test
    fun missingExplainsWhatIsNeeded() {
        assertNotNull(SetupWizard.missing(SetupChoice(SetupPath.FREE)))
        assertNotNull(SetupWizard.missing(SetupChoice(SetupPath.FREE, freePresetId = "groq")))
        assertNotNull(SetupWizard.missing(SetupChoice(SetupPath.FREE, freePresetId = "cloudflare", freeKey = "t")))
        assertNull(SetupWizard.missing(SetupChoice(SetupPath.FREE, freePresetId = "cloudflare", freeKey = "t", accountId = "a")))
        assertNotNull(SetupWizard.missing(SetupChoice(SetupPath.OWN_KEY, paidProvider = "openai")))
        assertNotNull(SetupWizard.missing(SetupChoice(SetupPath.OWN_KEY, paidProvider = "nope", paidKey = "k")))
        assertNotNull(
            SetupWizard.missing(SetupChoice(SetupPath.BOTH, "gemini_free", "k", paidProvider = "gemini", paidKey = "k"))
        )
        assertFalse(SetupWizard.paidOptionsFor(SetupPath.BOTH, "gemini_free").any { it.provider == "gemini" })
        assertEquals(5, SetupWizard.paidOptionsFor(SetupPath.OWN_KEY, "gemini_free").size)
    }

    @Test
    fun bothRoutesCodingAndUnreadablePhotosToPaid() {
        val out = SetupWizard.apply(
            fresh(),
            SetupChoice(SetupPath.BOTH, freePresetId = "groq", freeKey = "g", paidProvider = "anthropic", paidKey = "sk-ant")
        )
        assertEquals(COMPAT_PROVIDER, out.preferredProvider)
        assertEquals("anthropic", out.heavyProvider)
        assertEquals("sk-ant", out.anthropicApiKey)

        assertEquals(COMPAT_PROVIDER, AiRouting.providerFor(out, "notebook", hasImages = false))
        assertEquals("anthropic", AiRouting.providerFor(out, "coding", hasImages = false))
        // Groq reads images itself, so photo pages stay free.
        assertEquals(COMPAT_PROVIDER, AiRouting.providerFor(out, "notebook", hasImages = true))

        // A text-only default (DeepSeek) hands photo pages to the paid vision provider.
        val ds = out.copy(preferredProvider = "deepseek", deepSeekApiKey = "d")
        assertEquals("anthropic", AiRouting.providerFor(ds, "notebook", hasImages = true))
        assertEquals("deepseek", AiRouting.providerFor(ds, "notebook", hasImages = false))

        val routed = AiRouting.effectiveConfig(out.copy(directModel = "x", compatModel = "y"), "coding", false)
        assertEquals("anthropic", routed.preferredProvider)
        assertEquals("", routed.directModel)
    }

    @Test
    fun ownKeyMakesPaidTheDefaultAndClearsStaleOverride() {
        val start = paidKeys.copy(heavyProvider = "openai")
        val out = SetupWizard.apply(start, SetupChoice(SetupPath.OWN_KEY, paidProvider = "deepseek", paidKey = "new"))
        assertEquals("deepseek", out.preferredProvider)
        assertEquals("new", out.deepSeekApiKey)
        assertEquals("", out.heavyProvider)
        assertEquals("", out.directModel)
        assertEquals("a-key", out.anthropicApiKey)
    }

    @Test
    fun deepSeekStillTextOnly() {
        assertFalse(AiRouting.supportsVision(fresh(), "deepseek"))
        assertTrue(AiRouting.supportsVision(fresh(), "anthropic"))
    }
}
