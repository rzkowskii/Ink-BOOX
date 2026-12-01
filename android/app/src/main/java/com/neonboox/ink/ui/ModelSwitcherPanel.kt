package com.neonboox.ink.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.neonboox.ink.ai.ModelChoice

/**
 * One-tap AI model switcher, styled like the notebook page's "…" menu. It lists only routes that
 * are ready (a saved key, the free service, the Local Mac's models) and never asks for a key.
 * The caller pauses hardware ink while it is open, as for the page menus.
 */
@Composable
fun ModelSwitcherPanel(
    ui: ModelSwitcherUi,
    currentLabel: String,
    onOpen: () -> Unit,
    onPick: (ModelChoice) -> Unit,
    onManage: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    LaunchedEffect(Unit) { onOpen() }
    Column(
        modifier = modifier
            .width(320.dp)
            .heightIn(max = 640.dp)
            .background(InkPalette.Paper, RoundedCornerShape(8.dp))
            .border(1.4.dp, InkPalette.InkBlack, RoundedCornerShape(8.dp))
            .verticalScroll(rememberScrollState())
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Text("AI model", fontFamily = InkFonts.UiSans, fontSize = 12.sp, fontWeight = FontWeight.Bold, color = InkPalette.InkMuted)
        Text("now: $currentLabel", fontFamily = InkFonts.UiSans, fontSize = 12.sp, color = InkPalette.InkSecondary)
        if (ui.entries.isEmpty() && !ui.checking) {
            Text(
                "No AI is ready yet. Add a key or your Mac in AI & keys.",
                fontFamily = InkFonts.UiSans,
                fontSize = 12.sp,
                color = InkPalette.InkSecondary
            )
        }
        ui.entries.forEach { choice ->
            ModelSwitcherRow(choice) {
                if (!choice.active) onPick(choice)
                onClose()
            }
        }
        if (ui.checking) {
            Text("asking your Mac for its models…", fontFamily = InkFonts.UiSans, fontSize = 11.sp, color = InkPalette.InkMuted)
        }
        HorizontalDivider(thickness = 0.5.dp, color = InkPalette.Hairline)
        SwitcherMenuItem("Manage AI & keys…", onManage)
        SwitcherMenuItem("Close", onClose)
    }
}

/** A choice row: filled black when it is the one in use, like the Diary's "Who answers" rows. */
@Composable
private fun ModelSwitcherRow(choice: ModelChoice, onClick: () -> Unit) {
    val active = choice.active
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 48.dp)
            .background(if (active) InkPalette.InkBlack else InkPalette.Paper, RoundedCornerShape(4.dp))
            .border(1.dp, if (active) InkPalette.InkBlack else InkPalette.Hairline, RoundedCornerShape(4.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 6.dp),
        contentAlignment = Alignment.CenterStart
    ) {
        Text(
            text = if (active) "✓ ${choice.label}" else choice.label,
            fontFamily = InkFonts.UiSans,
            fontSize = 14.sp,
            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
            color = when {
                active -> InkPalette.Paper
                choice.reachable -> InkPalette.InkBlack
                else -> InkPalette.InkMuted
            }
        )
    }
}

@Composable
private fun SwitcherMenuItem(label: String, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 48.dp)
            .clickable(onClick = onClick)
            .padding(horizontal = 4.dp, vertical = 8.dp),
        contentAlignment = Alignment.CenterStart
    ) {
        Text(label, fontFamily = InkFonts.UiSans, fontSize = 14.sp, color = InkPalette.InkBlack)
    }
}
