package com.neonboox.ink.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.neonboox.ink.ai.AiPresets
import com.neonboox.ink.ai.DataUse
import com.neonboox.ink.ai.SetupChoice
import com.neonboox.ink.ai.SetupPath
import com.neonboox.ink.ai.SetupWizard

private enum class WizardStep { CHOOSE, FREE, PAID, DONE }

/**
 * First-run AI setup: free service, own key, both, or skip. Re-run from Settings -> AI setup.
 * E-ink: large type, 48 dp targets, outlined/filled states instead of colour, no animation.
 */
@Composable
fun SetupWizardScreen(state: InkUiState, vm: InkViewModel, onFinish: () -> Unit) {
    val cfg = state.config ?: return
    val uri = LocalUriHandler.current
    var step by remember { mutableStateOf(WizardStep.CHOOSE) }
    var path by remember { mutableStateOf(SetupPath.FREE) }
    var presetId by remember { mutableStateOf(cfg.compatPresetId.ifBlank { "groq" }) }
    var freeKey by remember { mutableStateOf("") }
    var accountId by remember { mutableStateOf(cfg.compatAccountId) }
    var localUrl by remember { mutableStateOf("") }
    // The partner can be a Local Mac / free fallback after a switcher pick; only a paid one is offered here.
    var paidProvider by remember {
        mutableStateOf(cfg.heavyProvider.takeIf { com.neonboox.ink.ai.ProviderModels.isCloud(it) } ?: "anthropic")
    }
    var paidKey by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }

    fun choice() = SetupChoice(path, presetId, freeKey, accountId, localUrl, paidProvider, paidKey)

    fun finish() {
        val c = choice()
        val why = SetupWizard.missing(c)
        if (why != null) { error = why; return }
        vm.saveSettings(SetupWizard.apply(cfg, c))
        step = WizardStep.DONE
    }

    // Back steps through the wizard. Leaving from the first page counts as "Not now", so the
    // first-run wizard does not come back on every launch.
    fun goBack() {
        when (step) {
            WizardStep.CHOOSE -> {
                if (!cfg.setupDone) vm.saveSettings(SetupWizard.apply(cfg, SetupChoice(SetupPath.SKIP)))
                onFinish()
            }
            WizardStep.DONE -> onFinish()
            WizardStep.FREE -> step = WizardStep.CHOOSE
            WizardStep.PAID -> step = if (path == SetupPath.BOTH) WizardStep.FREE else WizardStep.CHOOSE
        }
        error = null
    }
    androidx.activity.compose.BackHandler { goBack() }

    fun selectPreset(id: String) {
        presetId = id
        val p = AiPresets.byId(id) ?: return
        freeKey = SetupWizard.existingFreeKey(cfg, p)
        if (p.provider == "local") localUrl = cfg.localServerUrl.takeIf { it.contains(":11434") } ?: p.baseUrl
        error = null
    }

    fun selectPaid(id: String) {
        paidProvider = id
        paidKey = SetupWizard.existingPaidKey(cfg, id)
        error = null
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize().background(InkPalette.Paper).padding(horizontal = 32.dp, vertical = 22.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item {
            ScreenBackHeader("AI setup", onBack = { goBack() })
        }

        when (step) {
            WizardStep.CHOOSE -> {
                item { WizardBody("How should Ink think? You can change this any time in Settings → AI setup.") }
                val options = listOf(
                    Triple(SetupPath.FREE, "Free AI", "No card. A free service with daily limits."),
                    Triple(SetupPath.OWN_KEY, "My own API key", "Claude, GPT, DeepSeek, Qwen or Gemini. You pay the provider."),
                    Triple(SetupPath.BOTH, "Both", "Free for everyday pages; your paid key for Coding and photos the free one can't read."),
                    Triple(SetupPath.SKIP, "Not now", "Write offline. Notebooks, search and reminders still work."),
                )
                items(options) { (p, title, hint) ->
                    WizardOption(title, hint, selected = path == p) { path = p; error = null }
                }
                item {
                    WizardButton("Next") {
                        error = null
                        when (path) {
                            SetupPath.SKIP -> { vm.saveSettings(SetupWizard.apply(cfg, SetupChoice(SetupPath.SKIP))); onFinish() }
                            SetupPath.OWN_KEY -> { selectPaid(paidProvider); step = WizardStep.PAID }
                            else -> { selectPreset(presetId); step = WizardStep.FREE }
                        }
                    }
                }
            }

            WizardStep.FREE -> {
                item { WizardBody("Pick a free service. Pages you mark Private are never sent to any AI.") }
                items(AiPresets.free) { p ->
                    val tags = buildList {
                        add(if (p.supportsVision) "reads photos" else "text only")
                        add(if (p.cardRequired) "card needed" else "no card")
                        add(AiPresets.dataUseLabel(p.dataUse))
                    }.joinToString(" · ")
                    WizardOption(p.label, tags, selected = presetId == p.id) { selectPreset(p.id) }
                }
                AiPresets.byId(presetId)?.let { p ->
                    item {
                        Column(
                            modifier = Modifier.fillMaxWidth()
                                .border(2.dp, InkPalette.InkBlack, RoundedCornerShape(8.dp))
                                .padding(16.dp)
                        ) {
                            Text(p.label, fontFamily = InkFonts.HandPrint, fontSize = 24.sp, fontWeight = FontWeight.SemiBold, color = InkPalette.InkBlack)
                            val warn = p.dataUse == DataUse.MAY_TRAIN || p.dataUse == DataUse.VARIES
                            Text(
                                "Privacy: " + p.privacyNote,
                                fontFamily = InkFonts.UiSans,
                                fontSize = 17.sp,
                                fontWeight = if (warn) FontWeight.SemiBold else FontWeight.Normal,
                                color = InkPalette.InkBlack
                            )
                            Spacer(Modifier.height(6.dp))
                            Text("Limits: " + p.limitsNote, fontFamily = InkFonts.UiSans, fontSize = 17.sp, color = InkPalette.InkSecondary)
                            if (p.needsKey) {
                                Spacer(Modifier.height(4.dp))
                                UnderlinedLink("get a free key: ${p.keyUrl}", onClick = { runCatching { uri.openUri(p.keyUrl) } }, fontSizeSp = 18f)
                            } else {
                                UnderlinedLink("install: ${p.keyUrl}", onClick = { runCatching { uri.openUri(p.keyUrl) } }, fontSizeSp = 18f)
                            }
                        }
                    }
                    if (p.needsKey) {
                        item {
                            OutlinedTextField(
                                value = freeKey,
                                onValueChange = { freeKey = it; error = null },
                                label = { Text(if (p.needsAccountId) "API token (kept in secure storage)" else "API key (kept in secure storage)") },
                                visualTransformation = PasswordVisualTransformation(),
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                    }
                    if (p.needsAccountId) {
                        item {
                            OutlinedTextField(
                                value = accountId,
                                onValueChange = { accountId = it; error = null },
                                label = { Text("Account id (Cloudflare dashboard → Workers AI)") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                    }
                    if (p.provider == "local") {
                        item {
                            OutlinedTextField(
                                value = localUrl,
                                onValueChange = { localUrl = it; error = null },
                                label = { Text("Ollama address on your Mac (model: ${p.textModel})") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                    }
                }
                item {
                    WizardButton(if (path == SetupPath.BOTH) "Next: paid key" else "Save") {
                        if (path == SetupPath.BOTH) {
                            val partial = SetupWizard.missing(choice().copy(path = SetupPath.FREE))
                            if (partial != null) { error = partial } else {
                                val allowed = SetupWizard.paidOptionsFor(path, presetId)
                                if (allowed.none { it.provider == paidProvider }) paidProvider = allowed.first().provider
                                selectPaid(paidProvider)
                                step = WizardStep.PAID
                            }
                        } else finish()
                    }
                }
            }

            WizardStep.PAID -> {
                item {
                    WizardBody(
                        if (path == SetupPath.BOTH) "Your paid service handles Coding mode and photo pages the free one can't read."
                        else "Pick the service you have a key for. Requests go straight from this tablet to it."
                    )
                }
                items(SetupWizard.paidOptionsFor(path, presetId)) { o ->
                    WizardOption(o.label, o.note, selected = paidProvider == o.provider) { selectPaid(o.provider) }
                }
                AiPresets.paid.firstOrNull { it.provider == paidProvider }?.let { o ->
                    item { UnderlinedLink("get a key: ${o.keyUrl}", onClick = { runCatching { uri.openUri(o.keyUrl) } }, fontSizeSp = 18f) }
                }
                item {
                    OutlinedTextField(
                        value = paidKey,
                        onValueChange = { paidKey = it; error = null },
                        label = { Text("API key (kept in secure storage, never in backups)") },
                        visualTransformation = PasswordVisualTransformation(),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                item { WizardButton("Save") { finish() } }
            }

            WizardStep.DONE -> {
                item {
                    WizardBody(
                        if (state.gatewayHealth.reachable) "Ready: ${state.gatewayHealth.accessLevel}."
                        else "Saved. Checking the connection… ${state.gatewayHealth.error.orEmpty()}"
                    )
                }
                item { WizardBody("Fine-tune models and privacy in Settings → AI & models.") }
                item { WizardButton("Start writing") { onFinish() } }
            }
        }

        error?.let { msg ->
            item { Text(msg, fontFamily = InkFonts.UiSans, fontSize = 18.sp, fontWeight = FontWeight.SemiBold, color = InkPalette.InkBlack) }
        }
    }
}

@Composable
private fun WizardBody(text: String) {
    Text(text, fontFamily = InkFonts.UiSans, fontSize = 19.sp, color = InkPalette.InkBlack)
}

/** A whole-row choice: filled black when selected, outlined otherwise. 64 dp tall minimum. */
@Composable
private fun WizardOption(title: String, hint: String, selected: Boolean, onClick: () -> Unit) {
    val fg = if (selected) InkPalette.Paper else InkPalette.InkBlack
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 64.dp)
            .background(if (selected) InkPalette.InkBlack else InkPalette.Paper, RoundedCornerShape(8.dp))
            .border(2.dp, InkPalette.InkBlack, RoundedCornerShape(8.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 18.dp, vertical = 10.dp)
    ) {
        Text(title, fontFamily = InkFonts.HandPrint, fontSize = 24.sp, fontWeight = FontWeight.SemiBold, color = fg)
        Text(hint, fontFamily = InkFonts.UiSans, fontSize = 16.sp, color = fg)
    }
}

@Composable
private fun WizardButton(label: String, onClick: () -> Unit) {
    Row {
        Box(
            modifier = Modifier
                .defaultMinSize(minWidth = 160.dp, minHeight = 56.dp)
                .background(InkPalette.InkBlack, RoundedCornerShape(28.dp))
                .clickable(onClick = onClick)
                .padding(horizontal = 28.dp, vertical = 14.dp),
        ) {
            Text(label, fontFamily = InkFonts.UiSans, fontSize = 20.sp, fontWeight = FontWeight.SemiBold, color = InkPalette.Paper)
        }
    }
}
