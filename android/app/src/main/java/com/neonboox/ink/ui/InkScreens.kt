package com.neonboox.ink.ui

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.neonboox.ink.data.NotebookEntity
import com.neonboox.ink.epd.BooxEpdController
import com.neonboox.ink.data.NotebookKind
import com.neonboox.ink.reminders.ReminderResilience
import com.neonboox.ink.reminders.ReminderResilienceStatus
import com.neonboox.ink.reminders.ReminderScheduler
import com.neonboox.ink.riddle.RiddleMemoryStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.temporal.TemporalAdjusters
import java.util.Date
import java.util.Locale

enum class InkRoute {
    HOME,
    PAPER,
    RIDDLE_DIARY,
    NOTEBOOKS,
    CODING,
    RESEARCH,
    PLANNER,
    MEMORY,
    AI_PRIVACY,
    SETTINGS,
    STYLE,
    GESTURES,
    SETUP,
}

/** Underlined handwritten link with a full 48 dp touch target, so pen and finger taps land. */
@Composable
fun UnderlinedLink(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    fontSizeSp: Float = 17f,
    /** One line, cut with "…" when it does not fit. */
    singleLine: Boolean = false,
) {
    Box(
        modifier = modifier
            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
            .clickable(onClick = onClick)
            .padding(horizontal = 6.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = text,
            fontFamily = InkFonts.HandPrint,
            fontSize = fontSizeSp.sp,
            color = InkPalette.InkBlack,
            textDecoration = TextDecoration.Underline,
            maxLines = if (singleLine) 1 else Int.MAX_VALUE,
            overflow = if (singleLine) TextOverflow.Ellipsis else TextOverflow.Clip
        )
    }
}

/**
 * Quick e-ink refresh for text screens: one forced full (flashing) refresh of the whole window,
 * which clears ghosting left by partial updates. Icon plus word, 48 dp touch target.
 */
@Composable
fun EInkRefreshLink(modifier: Modifier = Modifier, fontSizeSp: Float = 18f) {
    val view = androidx.compose.ui.platform.LocalView.current
    Row(
        modifier = modifier
            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
            .clickable { BooxEpdController.userFullRefresh(view) }
            .padding(horizontal = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Icon(InkIcons.Refresh, contentDescription = null, tint = InkPalette.InkBlack, modifier = Modifier.size((fontSizeSp + 2f).dp))
        Text(
            text = "refresh",
            fontFamily = InkFonts.HandPrint,
            fontSize = fontSizeSp.sp,
            color = InkPalette.InkBlack,
            textDecoration = TextDecoration.Underline
        )
    }
}

@Composable
fun ScreenBackHeader(title: String, onBack: () -> Unit, trailing: @Composable (() -> Unit)? = null) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(
            text = title,
            fontFamily = InkFonts.HandPrint,
            fontSize = 42.sp,
            fontWeight = FontWeight.Medium,
            color = InkPalette.InkBlack
        )
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            trailing?.invoke()
            EInkRefreshLink()
            UnderlinedLink("back", onClick = onBack, fontSizeSp = 18f)
        }
    }
}

// 1. HOME SCREEN (Home.png)
@Composable
fun HomeScreen(
    state: InkUiState,
    onContinue: () -> Unit,
    onOpenInkwell: () -> Unit,
    onOpenDiary: () -> Unit,
    onNewPage: () -> Unit,
    onNavigate: (InkRoute) -> Unit,
    onToggleReminder: (com.neonboox.ink.data.ReminderEntity) -> Unit,
    onOpenModelSwitcher: () -> Unit = {},
) {
    val today = remember { LocalDate.now() }
    val dayOfWeek = remember { today.format(DateTimeFormatter.ofPattern("EEEE", Locale.getDefault())) }
    val dayMonth = remember { today.format(DateTimeFormatter.ofPattern("d MMMM", Locale.getDefault())) }
    val userName = state.config?.userName.orEmpty()
    val greeting = if (userName.isNotBlank()) "Good day, $userName. Where shall we begin?" else "Where shall we begin?"

    Box(modifier = Modifier.fillMaxSize().background(InkPalette.Paper)) {
        // Top-right navy bookmark ribbon
        Canvas(modifier = Modifier.align(Alignment.TopEnd).padding(end = 36.dp).size(width = 24.dp, height = 56.dp)) {
            val path = Path().apply {
                moveTo(0f, 0f); lineTo(size.width, 0f); lineTo(size.width, size.height)
                lineTo(size.width / 2f, size.height - 14f); lineTo(0f, size.height); close()
            }
            drawPath(path, color = InkPalette.InkBlue)
        }

        Column(
            modifier = Modifier.fillMaxSize().padding(horizontal = 36.dp, vertical = 28.dp)
        ) {
            Text(dayOfWeek, fontFamily = InkFonts.HandPrint, fontSize = 18.sp, color = InkPalette.InkMuted)
            Text(dayMonth, fontFamily = InkFonts.HandPrint, fontSize = 60.sp, color = InkPalette.InkBlack)
            Canvas(modifier = Modifier.width(340.dp).height(8.dp)) {
                drawLine(InkPalette.InkBlack, Offset(0f, 4f), Offset(size.width, 1f), strokeWidth = 4f)
            }
            Spacer(Modifier.height(16.dp))
            Text(
                text = greeting,
                fontFamily = InkFonts.HandPrint,
                fontStyle = FontStyle.Italic,
                fontSize = 24.sp,
                color = InkPalette.InkBlue
            )

            Spacer(Modifier.height(28.dp))
            HomeActionRow(
                icon = InkIcons.MenuBook,
                title = "Continue",
                subtitle = "${state.activeNotebook?.title ?: "Notebook"} · page ${state.activePage?.pageNumber ?: 1}",
                onClick = onContinue
            )
            DottedDivider()
            HomeActionRow(
                icon = InkIcons.WaterDrop,
                title = "The Inkwell",
                subtitle = "a blank page, waiting",
                onClick = onOpenInkwell
            )
            DottedDivider()
            HomeActionRow(
                icon = InkIcons.AutoStories,
                title = "The Diary",
                subtitle = "write, pause — the page drinks your ink and answers",
                onClick = onOpenDiary
            )
            DottedDivider()
            HomeActionRow(
                icon = InkIcons.Create,
                title = "New page",
                subtitle = "begin with the pen",
                onClick = onNewPage
            )

            Spacer(Modifier.height(26.dp))
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                UnderlinedLink("Today", onClick = { onNavigate(InkRoute.PLANNER) }, fontSizeSp = 22f)
                Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    UnderlinedLink("Coding", onClick = { onNavigate(InkRoute.CODING) }, fontSizeSp = 17f)
                    UnderlinedLink("Research", onClick = { onNavigate(InkRoute.RESEARCH) }, fontSizeSp = 17f)
                }
            }
            Spacer(Modifier.height(8.dp))

            val activeRems = state.reminders.take(4)
            if (activeRems.isEmpty()) {
                Text(
                    "Nothing scheduled yet. Tap Today to add a reminder.",
                    fontFamily = InkFonts.HandPrint,
                    fontSize = 18.sp,
                    color = InkPalette.InkMuted,
                    modifier = Modifier.clickable { onNavigate(InkRoute.PLANNER) }
                )
            } else {
                activeRems.forEach { rem ->
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 3.dp)) {
                        Checkbox(
                            checked = rem.completed,
                            onCheckedChange = { onToggleReminder(rem) },
                            colors = CheckboxDefaults.colors(checkedColor = InkPalette.InkBlack, uncheckedColor = InkPalette.InkBlack)
                        )
                        Text(rem.title, fontFamily = InkFonts.HandPrint, fontSize = 21.sp, color = InkPalette.InkBlack)
                        Spacer(Modifier.width(10.dp))
                        Text(com.neonboox.ink.reminders.ReminderParser.describe(rem.recurrenceRule, rem.triggerAtEpochMs, rem.zoneId, rem.snoozedUntilMs), fontFamily = InkFonts.HandPrint, fontSize = 15.sp, color = InkPalette.InkMuted)
                    }
                }
            }

            Spacer(Modifier.weight(1f))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                UnderlinedLink("Notebooks", onClick = { onNavigate(InkRoute.NOTEBOOKS) }, fontSizeSp = 19f)
                // "AI: <model>" opens the one-tap model switcher. The status takes only the width the
                // links leave and is cut with "…", so a long local model id never squeezes them.
                Row(
                    modifier = Modifier.weight(1f, fill = false).padding(horizontal = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "all saved · ",
                        fontFamily = InkFonts.HandPrint,
                        fontSize = 16.sp,
                        color = InkPalette.InkMuted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    val aiName = state.config?.let { com.neonboox.ink.ai.ModelSwitcher.shortLabel(it) } ?: "not set up"
                    val offline = !state.healthChecking && !state.gatewayHealth.reachable
                    UnderlinedLink(
                        text = "AI: $aiName" + if (offline) " (offline)" else "",
                        onClick = onOpenModelSwitcher,
                        modifier = Modifier.weight(1f, fill = false),
                        fontSizeSp = 19f,
                        singleLine = true
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    EInkRefreshLink(fontSizeSp = 19f)
                    UnderlinedLink("Style", onClick = { onNavigate(InkRoute.STYLE) }, fontSizeSp = 19f)
                    UnderlinedLink("Settings", onClick = { onNavigate(InkRoute.SETTINGS) }, fontSizeSp = 19f)
                }
            }
        }
    }
}

@Composable
private fun HomeActionRow(icon: ImageVector, title: String, subtitle: String, onClick: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 16.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier.size(56.dp).border(2.dp, InkPalette.InkBlack, CircleShape),
            contentAlignment = Alignment.Center
        ) {
            Icon(icon, contentDescription = title, tint = InkPalette.InkBlack, modifier = Modifier.size(26.dp))
        }
        Spacer(Modifier.width(18.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(title, fontFamily = InkFonts.HandPrint, fontSize = 30.sp, color = InkPalette.InkBlack)
            Text(subtitle, fontFamily = InkFonts.HandPrint, fontSize = 17.sp, color = InkPalette.InkMuted)
        }
        Icon(InkIcons.ArrowForward, contentDescription = null, tint = InkPalette.InkBlack, modifier = Modifier.size(26.dp))
    }
}

// 2. NOTEBOOKS GRID (Notebooks.png)
@Composable
fun NotebooksScreen(
    state: InkUiState,
    vm: InkViewModel,
    onOpenNotebook: (NotebookEntity) -> Unit,
    onOpenPage: (com.neonboox.ink.data.PageEntity) -> Unit,
    onNavigate: (InkRoute) -> Unit,
    onBack: () -> Unit,
) {
    var searchQuery by remember { mutableStateOf("") }
    var showNewDialog by remember { mutableStateOf(false) }
    var newTitle by remember { mutableStateOf("") }

    Column(modifier = Modifier.fillMaxSize().background(InkPalette.Paper).padding(horizontal = 32.dp, vertical = 24.dp)) {
        ScreenBackHeader("Notebooks", onBack = onBack)
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            Icon(InkIcons.Search, contentDescription = null, tint = InkPalette.InkMuted, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(8.dp))
            OutlinedTextField(
                value = searchQuery,
                onValueChange = {
                    searchQuery = it
                    vm.searchNotebooks(it)
                },
                placeholder = { Text("search handwriting…", fontFamily = InkFonts.HandPrint, fontSize = 19.sp) },
                modifier = Modifier.fillMaxWidth()
            )
        }
        Spacer(Modifier.height(16.dp))

        if (searchQuery.isNotBlank()) {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.weight(1f)) {
                items(state.searchResults, key = { it.id }) { p ->
                    Row(
                        modifier = Modifier.fillMaxWidth().border(1.dp, InkPalette.InkBlack, RoundedCornerShape(8.dp))
                            .clickable { onOpenPage(p) }.padding(14.dp)
                    ) {
                        Text("${p.title} · page ${p.pageNumber}", fontFamily = InkFonts.HandPrint, fontSize = 21.sp)
                    }
                }
            }
        } else {
            LazyVerticalGrid(
                columns = GridCells.Fixed(2),
                horizontalArrangement = Arrangement.spacedBy(16.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
                modifier = Modifier.weight(1f)
            ) {
                items(state.allNotebooks, key = { it.id }) { nb ->
                    val count = state.notebookPageCounts[nb.id] ?: 1
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(200.dp)
                            .border(2.dp, InkPalette.InkBlack, RoundedCornerShape(12.dp))
                            .clickable { onOpenNotebook(nb) }
                            .padding(18.dp),
                        verticalArrangement = Arrangement.SpaceBetween
                    ) {
                        Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = when (nb.kind) {
                                    "INKWELL" -> InkIcons.WaterDrop
                                    "SKETCHBOOK" -> InkIcons.Create
                                    else -> InkIcons.MenuBook
                                },
                                contentDescription = null,
                                tint = InkPalette.InkBlue,
                                modifier = Modifier.size(56.dp)
                            )
                        }
                        Column {
                            Text(nb.title, fontFamily = InkFonts.HandPrint, fontSize = 24.sp, color = InkPalette.InkBlack)
                            Text(if (count == 1) "1 page" else "$count pages", fontFamily = InkFonts.HandPrint, fontSize = 17.sp, color = InkPalette.InkSecondary)
                        }
                    }
                }
                item {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(200.dp)
                            .dashedBorder(InkPalette.InkBlack, 12.dp)
                            .clickable { showNewDialog = !showNewDialog },
                        contentAlignment = Alignment.Center
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text("+", fontSize = 28.sp, color = InkPalette.InkBlack)
                            Text("new notebook", fontFamily = InkFonts.HandPrint, fontSize = 20.sp, color = InkPalette.InkBlack)
                        }
                    }
                }
            }
        }

        if (showNewDialog) {
            Spacer(Modifier.height(10.dp))
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(value = newTitle, onValueChange = { newTitle = it }, label = { Text("Notebook title") }, modifier = Modifier.weight(1f))
                OutlinedButton(onClick = {
                    vm.createCustomNotebook(newTitle, NotebookKind.NOTEBOOK)
                    newTitle = ""
                    showNewDialog = false
                    onNavigate(InkRoute.PAPER)
                }) { Text("Create") }
            }
        }

        Spacer(Modifier.height(8.dp))
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("${state.allNotebooks.size} notebooks · all saved", fontFamily = InkFonts.HandPrint, fontSize = 16.sp, color = InkPalette.InkMuted)
            UnderlinedLink("Style", onClick = { onNavigate(InkRoute.STYLE) }, fontSizeSp = 18f)
        }
    }
}

// 3. CODING MODE (Coding mode.png)
@Composable
fun CodingModeScreen(state: InkUiState, vm: InkViewModel, onBack: () -> Unit) {
    val activeCode = state.codingFiles[state.activeCodingFile].orEmpty()
    Column(modifier = Modifier.fillMaxSize().background(InkPalette.Paper).padding(horizontal = 32.dp, vertical = 22.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Box(
                modifier = Modifier.border(1.3.dp, InkPalette.InkBlack, RoundedCornerShape(8.dp)).padding(horizontal = 14.dp, vertical = 6.dp)
            ) {
                Text("coding mode", fontFamily = InkFonts.HandPrint, fontSize = 20.sp, color = InkPalette.InkBlack)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
                state.codingFiles.keys.forEach { fname ->
                    Text(
                        text = fname,
                        fontFamily = InkFonts.HandPrint,
                        fontSize = 19.sp,
                        textDecoration = if (fname == state.activeCodingFile) TextDecoration.Underline else TextDecoration.None,
                        color = InkPalette.InkBlack,
                        modifier = Modifier.clickable { vm.selectCodingFile(fname) }
                    )
                }
                Text("+", fontSize = 22.sp, modifier = Modifier.clickable { vm.addCodingFile("snippet_${state.codingFiles.size + 1}.py") })
                Spacer(Modifier.width(8.dp))
                EInkRefreshLink()
                UnderlinedLink("back", onClick = onBack, fontSizeSp = 18f)
            }
        }
        Spacer(Modifier.height(14.dp))
        OutlinedTextField(
            value = activeCode,
            onValueChange = { vm.updateCodingSource(it) },
            textStyle = androidx.compose.ui.text.TextStyle(fontFamily = FontFamily.Monospace, fontSize = 14.sp),
            modifier = Modifier.fillMaxWidth().height(200.dp)
        )
        Spacer(Modifier.height(12.dp))
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .background(InkPalette.InkBlack)
                    .clickable { vm.runOrExplainCoding("run") }
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(InkIcons.PlayArrow, contentDescription = "Run", tint = InkPalette.Paper, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(4.dp))
                Text("run", fontFamily = InkFonts.HandPrint, fontSize = 19.sp, color = InkPalette.Paper)
            }
            UnderlinedLink("explain", onClick = { vm.runOrExplainCoding("explain") }, fontSizeSp = 21f)
            UnderlinedLink("review", onClick = { vm.runOrExplainCoding("review") }, fontSizeSp = 21f)
            Spacer(Modifier.weight(1f))
            Text(
                if (state.config?.connectionMode == "gateway") "runs in a remote sandbox" else "traces via AI",
                fontFamily = InkFonts.HandPrint,
                fontSize = 16.sp,
                color = InkPalette.InkMuted
            )
        }
        Spacer(Modifier.height(12.dp))
        if (state.codingOutput.isNotBlank()) {
            Box(
                modifier = Modifier.fillMaxWidth().border(1.2.dp, InkPalette.InkBlack, RoundedCornerShape(8.dp)).padding(12.dp)
            ) {
                Text(">>> ${state.codingOutput}", fontFamily = FontFamily.Monospace, fontSize = 13.sp, color = InkPalette.InkBlack)
            }
            Spacer(Modifier.height(10.dp))
        }
        if (state.codingExplanation.isNotBlank()) {
            RegalReadingModeEffect()
        }
        LazyColumn(modifier = Modifier.weight(1f)) {
            if (state.codingExplanation.isNotBlank()) {
                item {
                    HandwrittenReplyBlock(
                        text = state.codingExplanation,
                        styleMode = state.config?.handwritingStyle ?: "cursive",
                        fontSizeSp = state.config?.fontSizeSp ?: 22f,
                        lineSpacingMult = state.config?.lineSpacingMult ?: 1.35f,
                        replyInkColor = state.config?.replyInkColor ?: "blue"
                    )
                }
            }
        }
    }
}

// 4. RESEARCH SCREEN (Research.png)
@Composable
fun ResearchScreen(state: InkUiState, vm: InkViewModel, onBack: () -> Unit) {
    RegalReadingModeEffect()
    var question by remember { mutableStateOf("") }

    Column(modifier = Modifier.fillMaxSize().background(InkPalette.Paper).padding(horizontal = 32.dp, vertical = 22.dp)) {
        ScreenBackHeader("Research", onBack = onBack)
        OutlinedTextField(
            value = question,
            onValueChange = { question = it },
            placeholder = { Text("Ask a research question…", fontFamily = InkFonts.HandPrint, fontSize = 20.sp) },
            modifier = Modifier.fillMaxWidth()
        )
        Spacer(Modifier.height(12.dp))
        // Honest about what happens: one request to the chosen model, no web browsing.
        Text(
            "Ink asks your AI model for a short, structured answer. It does not browse the web, so check any source it names before you rely on it.",
            fontFamily = InkFonts.HandPrint,
            fontSize = 19.sp,
            color = InkPalette.InkSecondary
        )
        Spacer(Modifier.height(10.dp))
        Row(
            modifier = Modifier.fillMaxWidth().border(1.2.dp, InkPalette.InkBlack, RoundedCornerShape(8.dp)).padding(14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                "Ready to research. Tick to go on, or cross to clear.",
                fontFamily = InkFonts.HandPrint,
                fontSize = 20.sp,
                color = InkPalette.InkBlue,
                modifier = Modifier.weight(1f)
            )
            Box(
                modifier = Modifier.size(38.dp).border(1.2.dp, InkPalette.InkBlack, CircleShape).clickable {
                    if (question.isNotBlank()) {
                        vm.submitPromptToAi(
                            overridePrompt = "Give a concise, well-structured answer to this research question. " +
                                "Name sources only when you are confident they exist, and say plainly when you are unsure " +
                                "rather than inventing a citation: $question"
                        )
                    }
                },
                contentAlignment = Alignment.Center
            ) { Icon(InkIcons.Check, contentDescription = "Go on", tint = InkPalette.InkBlack) }
            Spacer(Modifier.width(10.dp))
            Box(
                modifier = Modifier.size(38.dp).border(1.2.dp, InkPalette.InkBlack, CircleShape).clickable { question = "" },
                contentAlignment = Alignment.Center
            ) { Icon(InkIcons.Close, contentDescription = "Clear", tint = InkPalette.InkBlack) }
        }
        Spacer(Modifier.height(14.dp))
        Text("So far", fontFamily = InkFonts.HandPrint, fontSize = 22.sp, textDecoration = TextDecoration.Underline)
        LazyColumn(modifier = Modifier.weight(1f)) {
            val latestReply = state.streamingReplyText.ifBlank {
                state.contentBlocks.lastOrNull { it.blockType == "ai_reply" }?.textContent.orEmpty()
            }
            if (latestReply.isNotBlank()) {
                item {
                    HandwrittenReplyBlock(
                        text = latestReply,
                        styleMode = state.config?.handwritingStyle ?: "cursive",
                        fontSizeSp = state.config?.fontSizeSp ?: 22f,
                        lineSpacingMult = state.config?.lineSpacingMult ?: 1.35f,
                        replyInkColor = state.config?.replyInkColor ?: "blue"
                    )
                }
            }
        }
        HorizontalDivider(thickness = 1.dp, color = InkPalette.InkBlack)
        Spacer(Modifier.height(6.dp))
        Text(
            "sent to model: ${state.config?.preferredProvider ?: "claude"} · ${state.auditLog.size} logged requests",
            fontFamily = InkFonts.HandPrint,
            fontSize = 15.sp,
            color = InkPalette.InkMuted
        )
    }
}

@Composable
private fun rememberReminderResilienceStatus(): Pair<ReminderResilienceStatus, () -> Unit> {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    var status by remember { mutableStateOf(ReminderResilience.checkStatus(context)) }

    val refresh: () -> Unit = {
        val updated = ReminderResilience.checkStatus(context)
        val improved = (!status.exactAlarmsAllowed && updated.exactAlarmsAllowed) ||
            (!status.notificationsGranted && updated.notificationsGranted)
        status = updated
        if (improved) {
            scope.launch(Dispatchers.IO) {
                ReminderScheduler.restoreSchedules(context)
            }
        }
    }

    DisposableEffect(lifecycleOwner, context) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                refresh()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    return status to refresh
}

@Composable
private fun ReminderResilienceCard(
    status: ReminderResilienceStatus,
    onStatusChanged: () -> Unit,
    onDismiss: (() -> Unit)? = null,
) {
    val context = LocalContext.current
    var notifPromptAttempted by remember { mutableStateOf(false) }
    val notifPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        onStatusChanged()
        if (!granted && notifPromptAttempted) {
            ReminderResilience.launchSettingsSafely(
                context,
                ReminderResilience.notificationSettingsIntent(context)
            )
        }
        notifPromptAttempted = true
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(InkPalette.PaperElevated, RoundedCornerShape(8.dp))
            .border(1.2.dp, InkPalette.InkBlack, RoundedCornerShape(8.dp))
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = if (status.allGood) "Reminders & battery · all set" else "Keep reminders reliable on BOOX",
                fontFamily = InkFonts.HandPrint,
                fontSize = 20.sp,
                fontWeight = FontWeight.Medium,
                color = InkPalette.InkBlack
            )
            if (onDismiss != null) {
                UnderlinedLink("dismiss", onClick = onDismiss, fontSizeSp = 16f)
            }
        }

        // 1. POST_NOTIFICATIONS
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "${if (status.notificationsGranted) "✓" else "○"} Notifications",
                    fontFamily = InkFonts.HandPrint,
                    fontSize = 18.sp,
                    color = if (status.notificationsGranted) InkPalette.InkMuted else InkPalette.InkBlack
                )
                if (!status.notificationsGranted) {
                    Text(
                        text = "Let Ink show reminder alerts",
                        fontSize = 12.sp,
                        color = InkPalette.InkMuted
                    )
                }
            }
            if (!status.notificationsGranted) {
                UnderlinedLink(
                    text = "Allow",
                    onClick = {
                        if (ReminderResilience.requiresNotificationRuntimePermission()) {
                            notifPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                        } else {
                            ReminderResilience.launchSettingsSafely(
                                context,
                                ReminderResilience.notificationSettingsIntent(context)
                            )
                        }
                    },
                    fontSizeSp = 17f
                )
            }
        }

        // 2. AlarmManager.canScheduleExactAlarms()
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "${if (status.exactAlarmsAllowed) "✓" else "○"} Exact alarms",
                    fontFamily = InkFonts.HandPrint,
                    fontSize = 18.sp,
                    color = if (status.exactAlarmsAllowed) InkPalette.InkMuted else InkPalette.InkBlack
                )
                if (!status.exactAlarmsAllowed) {
                    Text(
                        text = "Allow exact alarm timing so reminders fire on the minute",
                        fontSize = 12.sp,
                        color = InkPalette.InkMuted
                    )
                }
            }
            if (!status.exactAlarmsAllowed) {
                UnderlinedLink(
                    text = "Enable",
                    onClick = {
                        ReminderResilience.launchSettingsSafely(
                            context,
                            ReminderResilience.exactAlarmSettingsIntent(context)
                        )
                    },
                    fontSizeSp = 17f
                )
            }
        }

        // 3. Doze / BOOX App Optimization / Battery Unrestricted
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "${if (status.ignoringBatteryOptimizations) "✓" else "○"} Battery: Unrestricted",
                    fontFamily = InkFonts.HandPrint,
                    fontSize = 18.sp,
                    color = if (status.ignoringBatteryOptimizations) InkPalette.InkMuted else InkPalette.InkBlack
                )
                if (!status.ignoringBatteryOptimizations) {
                    Text(
                        text = "Set Ink's battery use to Unrestricted and turn off BOOX App Freeze, or reminders can arrive late",
                        fontSize = 12.sp,
                        color = InkPalette.InkMuted
                    )
                }
            }
            if (!status.ignoringBatteryOptimizations) {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    UnderlinedLink(
                        text = "App info",
                        onClick = {
                            ReminderResilience.launchSettingsSafely(
                                context,
                                ReminderResilience.batteryUnrestrictedSettingsIntent(context),
                                ReminderResilience.batteryOptimizationListIntent()
                            )
                        },
                        fontSizeSp = 17f
                    )
                    UnderlinedLink(
                        text = "Battery",
                        onClick = {
                            ReminderResilience.launchSettingsSafely(
                                context,
                                ReminderResilience.batteryOptimizationListIntent(),
                                ReminderResilience.batteryUnrestrictedSettingsIntent(context)
                            )
                        },
                        fontSizeSp = 17f
                    )
                }
            }
        }
    }
}

// 5. PLANNER SCREEN (Planner.png)
@Composable
fun PlannerScreen(
    state: InkUiState,
    vm: InkViewModel,
    onRequestNotificationPermission: () -> Unit = {},
    onBack: () -> Unit,
) {
    val today = remember { LocalDate.now() }
    val monday = remember { today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)) }
    val weekLabel = remember { "week of ${monday.format(DateTimeFormatter.ofPattern("d MMMM", Locale.getDefault()))}" }
    var reminderInput by remember { mutableStateOf("") }
    val (resilienceStatus, refreshResilience) = rememberReminderResilienceStatus()
    val cfg = state.config
    val showResiliencePrompt = resilienceStatus.shouldShowOneTimePrompt(
        dismissed = cfg?.reminderResiliencePromptDismissed == true
    )

    Column(modifier = Modifier.fillMaxSize().background(InkPalette.Paper).padding(horizontal = 32.dp, vertical = 22.dp)) {
        ScreenBackHeader("Planner", onBack = onBack)
        if (showResiliencePrompt) {
            ReminderResilienceCard(
                status = resilienceStatus,
                onStatusChanged = refreshResilience,
                onDismiss = {
                    cfg?.let { vm.saveSettings(it.copy(reminderResiliencePromptDismissed = true)) }
                }
            )
            Spacer(Modifier.height(12.dp))
        }
        Text(weekLabel, fontFamily = InkFonts.HandPrint, fontSize = 18.sp, color = InkPalette.InkMuted)
        Spacer(Modifier.height(12.dp))
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            val letters = listOf("M", "T", "W", "T", "F", "S", "S")
            for (i in 0..6) {
                val d = monday.plusDays(i.toLong())
                val isToday = d == today
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier
                        .then(if (isToday) Modifier.border(1.4.dp, InkPalette.InkBlack, RoundedCornerShape(22.dp)) else Modifier)
                        .padding(horizontal = 12.dp, vertical = 6.dp)
                ) {
                    Text(letters[i], fontFamily = InkFonts.HandPrint, fontSize = 20.sp, color = InkPalette.InkBlack)
                    Text("${d.dayOfMonth}", fontFamily = InkFonts.HandPrint, fontSize = 18.sp, color = InkPalette.InkBlack)
                }
            }
        }
        Spacer(Modifier.height(16.dp))
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
                value = reminderInput,
                onValueChange = {
                    reminderInput = it
                    if (it.length >= 6) vm.previewReminder(it)
                },
                placeholder = { Text("Remind me to take the bins out every Wednesday at 7 pm", fontFamily = InkFonts.HandPrint, fontSize = 18.sp) },
                modifier = Modifier.weight(1f)
            )
            OutlinedButton(
                onClick = {
                    onRequestNotificationPermission()
                    vm.savePreviewedReminder()
                    reminderInput = ""
                },
                enabled = state.reminderPreview != null
            ) { Text("Save") }
        }
        state.reminderPreview?.let { prev ->
            Spacer(Modifier.height(4.dp))
            Text("${prev.title} — ${prev.humanSummary}", fontFamily = InkFonts.HandPrint, fontSize = 17.sp, color = InkPalette.InkBlue)
        }
        Spacer(Modifier.height(14.dp))
        Text("Today & Lists", fontFamily = InkFonts.HandPrint, fontSize = 22.sp, textDecoration = TextDecoration.Underline)
        Spacer(Modifier.height(6.dp))
        LazyColumn(modifier = Modifier.weight(1f)) {
            items(state.reminders, key = { it.id }) { rem ->
                Row(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Checkbox(checked = rem.completed, onCheckedChange = { vm.toggleReminderComplete(rem) })
                    Column(modifier = Modifier.weight(1f)) {
                        Text(rem.title, fontFamily = InkFonts.HandPrint, fontSize = 22.sp, color = InkPalette.InkBlack)
                        Text(com.neonboox.ink.reminders.ReminderParser.describe(rem.recurrenceRule, rem.triggerAtEpochMs, rem.zoneId, rem.snoozedUntilMs), fontFamily = InkFonts.HandPrint, fontSize = 15.sp, color = InkPalette.InkMuted)
                    }
                    UnderlinedLink("snooze", onClick = { vm.snoozeReminder(rem, 15) }, fontSizeSp = 16f)
                    Spacer(Modifier.width(12.dp))
                    UnderlinedLink("remove", onClick = { vm.deleteReminder(rem.id) }, fontSizeSp = 16f)
                }
                DottedDivider()
            }
        }
        Text(
            "Write a reminder anywhere and I will file it here. Quiet by default.",
            fontFamily = InkFonts.HandPrint,
            fontSize = 16.sp,
            color = InkPalette.InkMuted
        )
    }
}

// 6. INKWELL MEMORY SCREEN (Inkwell memory.png)
@Composable
fun InkwellMemoryScreen(state: InkUiState, vm: InkViewModel, onBack: () -> Unit) {
    val dateFmt = remember { SimpleDateFormat("d MMM", Locale.getDefault()) }
    // Forgetting cannot be undone, so each one asks for a second tap.
    var confirmForgetId by remember { mutableStateOf<String?>(null) }
    var confirmWipe by remember { mutableStateOf(false) }
    Column(modifier = Modifier.fillMaxSize().background(InkPalette.Paper).padding(horizontal = 32.dp, vertical = 22.dp)) {
        Text("the inkwell", fontFamily = InkFonts.HandPrint, fontSize = 17.sp, color = InkPalette.InkMuted)
        ScreenBackHeader("Memory", onBack = onBack)
        Text(
            "Everything I remember about you. It stays on this device. Change or forget anything.",
            fontFamily = InkFonts.HandPrint,
            fontSize = 21.sp,
            color = InkPalette.InkBlue
        )
        Spacer(Modifier.height(16.dp))
        RegalReadingModeEffect()
        if (state.memories.isEmpty()) {
            Text(
                "Nothing yet. When you write about yourself in the Inkwell, what Ink learns appears here.",
                fontFamily = InkFonts.HandPrint,
                fontSize = 20.sp,
                color = InkPalette.InkSecondary,
                modifier = Modifier.padding(vertical = 12.dp)
            )
        }
        LazyColumn(modifier = Modifier.weight(1f)) {
            items(state.memories, key = { it.id }) { mem ->
                Row(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            "${dateFmt.format(Date(mem.createdAt))} · ${if (mem.sourceKind == "user_statement") "from an entry" else "noted"}",
                            fontFamily = InkFonts.HandPrint,
                            fontSize = 15.sp,
                            color = InkPalette.InkMuted
                        )
                        Text(mem.summary, fontFamily = InkFonts.HandPrint, fontSize = 22.sp, color = InkPalette.InkBlue)
                    }
                    UnderlinedLink(
                        if (mem.pinned) "kept ✓" else "keep",
                        onClick = { vm.updateMemory(mem.copy(pinned = !mem.pinned)) },
                        fontSizeSp = 19f
                    )
                    Spacer(Modifier.width(8.dp))
                    UnderlinedLink(
                        if (confirmForgetId == mem.id) "tap again to forget" else "forget",
                        onClick = {
                            if (confirmForgetId == mem.id) {
                                confirmForgetId = null
                                vm.deleteMemory(mem.id)
                            } else {
                                confirmForgetId = mem.id
                            }
                        },
                        fontSizeSp = 19f
                    )
                }
                DottedDivider()
            }
        }
        Spacer(Modifier.height(8.dp))
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            UnderlinedLink("back up notebooks", onClick = { vm.exportBackup() }, fontSizeSp = 19f)
            Text(if (state.memories.size == 1) "1 memory" else "${state.memories.size} memories", fontFamily = InkFonts.HandPrint, fontSize = 17.sp, color = InkPalette.InkSecondary)
            if (state.memories.isNotEmpty()) {
                UnderlinedLink(
                    if (confirmWipe) "tap again to forget all ${state.memories.size}" else "forget all",
                    onClick = {
                        if (confirmWipe) {
                            confirmWipe = false
                            vm.wipeAllMemories()
                        } else {
                            confirmWipe = true
                        }
                    },
                    fontSizeSp = 19f
                )
            }
        }
    }
}

// 7. AI & PRIVACY SCREEN (AI & privacy.png) — Includes Claude, GPT, DeepSeek, Qwen, Gemini, Local LM Studio / llama.cpp, and Mac Gateway!
@Composable
fun AiPrivacyScreen(state: InkUiState, vm: InkViewModel, onBack: () -> Unit) {
    val cfg = state.config ?: return
    var connMode by remember(cfg) { mutableStateOf(cfg.connectionMode) }
    var provider by remember(cfg) { mutableStateOf(cfg.preferredProvider) }
    var claudeKey by remember(cfg) { mutableStateOf(cfg.anthropicApiKey) }
    var gptKey by remember(cfg) { mutableStateOf(cfg.openAiApiKey) }
    var deepSeekKey by remember(cfg) { mutableStateOf(cfg.deepSeekApiKey) }
    var qwenKey by remember(cfg) { mutableStateOf(cfg.qwenApiKey) }
    var geminiKey by remember(cfg) { mutableStateOf(cfg.geminiApiKey) }
    var localUrl by remember(cfg) { mutableStateOf(cfg.localServerUrl) }
    var localModel by remember(cfg) { mutableStateOf(cfg.localModelName) }
    // Each cloud provider keeps its own model: choosing another provider shows that provider's model.
    var modelByProvider by remember(cfg) {
        mutableStateOf(com.neonboox.ink.ai.ProviderModels.CLOUD.associateWith { com.neonboox.ink.ai.ProviderModels.modelFor(cfg, it) })
    }
    var gatewayUrl by remember(cfg) { mutableStateOf(cfg.baseUrl) }
    var gatewaySecret by remember(cfg) { mutableStateOf(cfg.pairingCode) }
    var monthlyCap by remember(cfg) { mutableStateOf(cfg.monthlyBudgetUsd.toFloat()) }
    var inkwellNeverSent by remember(cfg) { mutableStateOf(cfg.inkwellNeverSent) }
    var askBeforePhotos by remember(cfg) { mutableStateOf(cfg.askBeforeSendingPhotos) }

    val modelOptions = listOf(
        Triple("anthropic", "Claude", "vision · tools"),
        Triple("openai", "GPT", "vision · tools"),
        Triple("deepseek", "DeepSeek", "text only"),
        Triple("qwen", "Qwen", "vision · tools"),
        Triple("gemini", "Gemini", "vision · tools"),
        Triple("local", "Local Mac (LM Studio / llama.cpp)", "LAN · private"),
        Triple(com.neonboox.ink.ai.COMPAT_PROVIDER, "Free AI: " + (com.neonboox.ink.ai.AiPresets.byId(cfg.compatPresetId)?.label ?: "choose in AI setup"), "free tier"),
    )
    var compatModel by remember(cfg) { mutableStateOf(cfg.compatModel) }

    LazyColumn(
        modifier = Modifier.fillMaxSize().background(InkPalette.Paper).padding(horizontal = 32.dp, vertical = 22.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        item { ScreenBackHeader("AI & privacy", onBack = onBack) }
        item {
            SettingHeading("How Ink reaches the AI")
            ChoiceRow(listOf("direct" to "Straight from this tablet", "gateway" to "Through my Mac"), connMode) {
                connMode = it
                // The Mac's Ollama becomes Local Mac here, so a model on the Mac stays on the Mac.
                if (it == "direct") provider = com.neonboox.ink.ai.ProviderModels.forDirect(provider)
            }
            SettingHint(
                if (connMode == "direct") "Ink talks to the AI service with your key, or to a model running on your Mac."
                else "Ink sends requests to the Ink gateway on your Mac, which holds the keys."
            )
        }
        item { SettingHeading("Model") }
        items(modelOptions) { (id, label, caps) ->
            Row(
                modifier = Modifier.fillMaxWidth().clickable { provider = id }.padding(vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                RadioButton(
                    selected = provider == id,
                    onClick = { provider = id },
                    colors = RadioButtonDefaults.colors(selectedColor = InkPalette.InkBlack)
                )
                Text(label, fontFamily = InkFonts.HandPrint, fontSize = 22.sp, color = InkPalette.InkBlack, modifier = Modifier.weight(1f))
                Text(caps, fontFamily = InkFonts.HandPrint, fontSize = 17.sp, color = InkPalette.InkSecondary)
            }
        }

        if (connMode == "direct") {
            if (provider == com.neonboox.ink.ai.COMPAT_PROVIDER) {
                item {
                    Text(
                        "Change the free service or its key in Settings → AI setup.",
                        fontFamily = InkFonts.UiSans, fontSize = 16.sp, color = InkPalette.InkSecondary
                    )
                }
                item {
                    OutlinedTextField(
                        value = compatModel,
                        onValueChange = { compatModel = it },
                        label = { Text("Model override (optional; blank uses the service's default)") },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            } else if (provider == "local") {
                item {
                    OutlinedTextField(
                        value = localUrl,
                        onValueChange = { localUrl = it },
                        label = { Text("LM Studio / llama.cpp / Ollama URL (e.g. http://your-mac.local:1234/v1)") },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                item {
                    OutlinedTextField(
                        value = localModel,
                        onValueChange = { localModel = it },
                        label = { Text("Local model name (as shown in LM Studio or llama-server)") },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                val recentLocal = cfg.recentLocalModels.filter { it != localModel.trim() }
                if (recentLocal.isNotEmpty()) {
                    item { SettingHint("Recently used on your Mac (tap to use):") }
                    items(recentLocal) { name ->
                        UnderlinedLink(name, onClick = { localModel = name }, fontSizeSp = 18f)
                    }
                }
            } else {
                item {
                    val keyVal = when (provider) {
                        "anthropic" -> claudeKey
                        "deepseek" -> deepSeekKey
                        "qwen" -> qwenKey
                        "gemini" -> geminiKey
                        else -> gptKey
                    }
                    OutlinedTextField(
                        value = keyVal,
                        onValueChange = { v ->
                            when (provider) {
                                "anthropic" -> claudeKey = v
                                "deepseek" -> deepSeekKey = v
                                "qwen" -> qwenKey = v
                                "gemini" -> geminiKey = v
                                else -> gptKey = v
                            }
                        },
                        label = { Text("API key (kept encrypted on this tablet)") },
                        visualTransformation = PasswordVisualTransformation(),
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                item {
                    val cloudProvider = if (com.neonboox.ink.ai.ProviderModels.isCloud(provider)) provider else "openai"
                    OutlinedTextField(
                        value = modelByProvider[cloudProvider].orEmpty(),
                        onValueChange = { v -> modelByProvider = modelByProvider + (cloudProvider to v) },
                        label = {
                            Text(
                                "${com.neonboox.ink.ai.ModelSwitcher.providerName(cloudProvider)} model (optional; empty uses " +
                                    com.neonboox.ink.ai.ProviderModels.defaultModel(cloudProvider) + ")"
                            )
                        },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        } else {
            item {
                OutlinedTextField(value = gatewayUrl, onValueChange = { gatewayUrl = it }, label = { Text("Gateway address on your Mac") }, modifier = Modifier.fillMaxWidth())
            }
            item {
                OutlinedTextField(
                    value = gatewaySecret,
                    onValueChange = { gatewaySecret = it },
                    label = { Text("Pairing code from the gateway") },
                    visualTransformation = PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }

        item {
            SettingHeading("Monthly spending limit")
            StepperRow(
                value = if (monthlyCap <= 0f) "no limit" else "$" + monthlyCap.toInt(),
                onMinus = { monthlyCap = (monthlyCap - 5f).coerceAtLeast(0f) },
                onPlus = { monthlyCap = (monthlyCap + 5f).coerceAtMost(200f) }
            )
            SettingHint("Ink stops sending when its estimate of this month's AI cost reaches the limit.")
        }
        item { SettingHeading("What the AI may read") }
        item {
            ToggleRow("Keep the Inkwell on this tablet", "On: nothing in the Inkwell is ever sent to an AI.", inkwellNeverSent) { inkwellNeverSent = it }
        }
        item {
            ToggleRow("Ask before sending pictures", "On: Ink checks with you before a sketch or photo leaves the tablet.", askBeforePhotos) { askBeforePhotos = it }
        }
        item {
            SettingHint("Pages marked private are never sent, whatever these settings say.")
        }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedButton(onClick = {
                    vm.saveSettings(
                        cfg.copy(
                            connectionMode = connMode,
                            preferredProvider = if (connMode == "direct") com.neonboox.ink.ai.ProviderModels.forDirect(provider) else provider,
                            anthropicApiKey = claudeKey,
                            openAiApiKey = gptKey,
                            deepSeekApiKey = deepSeekKey,
                            qwenApiKey = qwenKey,
                            geminiApiKey = geminiKey,
                            localServerUrl = localUrl,
                            localModelName = localModel,
                            providerModels = modelByProvider.mapValues { it.value.trim() }.filterValues { it.isNotBlank() },
                            directModel = if (com.neonboox.ink.ai.ProviderModels.isCloud(provider)) modelByProvider[provider].orEmpty() else "",
                            compatModel = compatModel,
                            baseUrl = gatewayUrl,
                            pairingCode = gatewaySecret,
                            monthlyBudgetUsd = monthlyCap.toDouble(),
                            inkwellNeverSent = inkwellNeverSent,
                            askBeforeSendingPhotos = askBeforePhotos
                        )
                    )
                }) { Text("Save and test connection", color = InkPalette.InkBlack) }
                Text(
                    if (state.gatewayHealth.reachable) "✓ ${state.gatewayHealth.accessLevel}" else state.gatewayHealth.error.orEmpty(),
                    fontFamily = InkFonts.HandPrint,
                    fontSize = 17.sp,
                    color = InkPalette.InkBlue,
                    modifier = Modifier.align(Alignment.CenterVertically)
                )
            }
        }
        item {
            Spacer(Modifier.height(6.dp))
            SettingHeading("Recently sent to an AI")
        }
        items(state.auditLog.take(6)) { entry ->
            Text(
                "${entry.timeLabel} · ${entry.provider} · ${entry.detail}",
                fontFamily = FontFamily.Monospace,
                fontSize = 13.sp,
                color = InkPalette.InkSecondary
            )
        }
        item {
            Spacer(Modifier.height(10.dp))
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("daily AI time limit: " + (if (cfg.dailyLimitMinutes == 0) "none" else "${cfg.dailyLimitMinutes} min"), fontFamily = InkFonts.HandPrint, fontSize = 18.sp)
                UnderlinedLink("back up notebooks", onClick = { vm.exportBackup() }, fontSizeSp = 18f)
            }
        }
    }
}

// 8. SETTINGS HUB (Settings.png) & STYLE SUB-SCREEN
@Composable
fun SettingsHubScreen(
    state: InkUiState,
    vm: InkViewModel,
    onNavigate: (InkRoute) -> Unit,
    onBack: () -> Unit,
) {
    val cfg = state.config
    val (resilienceStatus, refreshResilience) = rememberReminderResilienceStatus()
    var showResilienceDetails by remember { mutableStateOf(false) }
    var showBackupOptions by remember { mutableStateOf(false) }
    val exportBackupLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/zip")
    ) { uri ->
        if (uri != null) vm.exportBackupToUri(uri)
    }
    val restoreBackupLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) vm.restoreBackupFromUri(uri)
    }
    val showOneTimePrompt = resilienceStatus.shouldShowOneTimePrompt(
        dismissed = cfg?.reminderResiliencePromptDismissed == true
    )
    val paperModeLabel = if (InkPalette.isPureWhite(cfg?.paperColorMode ?: com.neonboox.ink.ai.SettingsStore.PAPER_MODE_WARM)) "pure white" else "warm"
    val rows = listOf(
        Triple("Style", "${cfg?.handwritingStyle ?: "cursive"} · ${cfg?.replyInkColor ?: "blue"} ink · ${cfg?.paperTemplate ?: "lined"} · $paperModeLabel", InkRoute.STYLE),
        Triple("AI setup", "free AI or your own key", InkRoute.SETUP),
        Triple("AI & models", cfg?.let { com.neonboox.ink.ai.ModelSwitcher.currentLabel(it) } ?: "Claude", InkRoute.AI_PRIVACY),
        Triple("Pen & screen", state.penPathLabel, InkRoute.STYLE),
        Triple("Pen help", "what the pen can do", InkRoute.GESTURES),
        Triple("Privacy & locks", if (cfg?.inkwellNeverSent == true) "inkwell locked" else "standard", InkRoute.AI_PRIVACY),
        Triple("Notebooks", "${state.allNotebooks.size} notebooks", InkRoute.NOTEBOOKS),
        Triple("Memory", "${state.memories.size} saved", InkRoute.MEMORY),
        Triple("Planner", "${state.reminders.size} reminders", InkRoute.PLANNER),
    )

    Column(modifier = Modifier.fillMaxSize().background(InkPalette.Paper).padding(horizontal = 32.dp, vertical = 22.dp)) {
        ScreenBackHeader("Settings", onBack = onBack)
        LazyColumn(modifier = Modifier.weight(1f)) {
            if (showOneTimePrompt) {
                item {
                    ReminderResilienceCard(
                        status = resilienceStatus,
                        onStatusChanged = refreshResilience,
                        onDismiss = {
                            cfg?.let { vm.saveSettings(it.copy(reminderResiliencePromptDismissed = true)) }
                        }
                    )
                    Spacer(Modifier.height(10.dp))
                }
            }
            items(rows) { (title, meta, route) ->
                Row(
                    modifier = Modifier.fillMaxWidth().clickable { onNavigate(route) }.padding(vertical = 13.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(title, fontFamily = InkFonts.HandPrint, fontSize = 24.sp, color = InkPalette.InkBlack, modifier = Modifier.weight(1f))
                    Text("$meta  →", fontFamily = InkFonts.HandPrint, fontSize = 18.sp, color = InkPalette.InkMuted)
                }
                DottedDivider()
            }
            item {
                val batteryMeta = if (resilienceStatus.allGood) {
                    "all set"
                } else {
                    "${resilienceStatus.missingCount} action${if (resilienceStatus.missingCount == 1) "" else "s"} needed"
                }
                Row(
                    modifier = Modifier.fillMaxWidth().clickable { showResilienceDetails = !showResilienceDetails }.padding(vertical = 13.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Reminders & battery", fontFamily = InkFonts.HandPrint, fontSize = 24.sp, color = InkPalette.InkBlack, modifier = Modifier.weight(1f))
                    Text("$batteryMeta  →", fontFamily = InkFonts.HandPrint, fontSize = 18.sp, color = InkPalette.InkMuted)
                }
                if (showResilienceDetails) {
                    Spacer(Modifier.height(6.dp))
                    ReminderResilienceCard(
                        status = resilienceStatus,
                        onStatusChanged = refreshResilience,
                        onDismiss = null
                    )
                    Spacer(Modifier.height(10.dp))
                }
                DottedDivider()
            }
            item {
                Row(
                    modifier = Modifier.fillMaxWidth().clickable { showBackupOptions = !showBackupOptions }.padding(vertical = 13.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Backup & sync", fontFamily = InkFonts.HandPrint, fontSize = 24.sp, color = InkPalette.InkBlack, modifier = Modifier.weight(1f))
                    Text(if (showBackupOptions) "hide  ↑" else "ZIP export / restore  →", fontFamily = InkFonts.HandPrint, fontSize = 18.sp, color = InkPalette.InkMuted)
                }
                if (showBackupOptions) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(bottom = 10.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        OutlinedButton(onClick = { exportBackupLauncher.launch(vm.suggestedBackupFilename()) }) {
                            Text("Export ZIP…", fontFamily = InkFonts.UiSans, color = InkPalette.InkBlack)
                        }
                        OutlinedButton(onClick = { restoreBackupLauncher.launch(arrayOf("application/zip", "application/octet-stream")) }) {
                            Text("Restore ZIP…", fontFamily = InkFonts.UiSans, color = InkPalette.InkBlack)
                        }
                        OutlinedButton(onClick = { vm.restoreLatestBackup() }) {
                            Text("Restore local", fontFamily = InkFonts.UiSans, color = InkPalette.InkBlack)
                        }
                    }
                    if (state.statusNotice.isNotBlank()) {
                        Text(
                            state.statusNotice,
                            fontFamily = InkFonts.UiSans,
                            fontSize = 13.sp,
                            color = InkPalette.InkSecondary,
                            modifier = Modifier.padding(bottom = 8.dp)
                        )
                    }
                }
                DottedDivider()
            }
            item {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 13.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("About", fontFamily = InkFonts.HandPrint, fontSize = 24.sp, color = InkPalette.InkBlack, modifier = Modifier.weight(1f))
                    Text("Ink v${com.neonboox.ink.BuildConfig.VERSION_NAME}", fontFamily = InkFonts.HandPrint, fontSize = 18.sp, color = InkPalette.InkMuted)
                }
            }
        }
        Text(
            "everything stays on this device unless you say so",
            fontFamily = InkFonts.HandPrint,
            fontSize = 16.sp,
            color = InkPalette.InkMuted
        )
    }
}

@Composable
fun StyleSettingsScreen(state: InkUiState, vm: InkViewModel, onBack: () -> Unit) {
    val cfg = state.config ?: return
    val context = LocalContext.current
    val riddleStore = remember(context) { RiddleMemoryStore(context) }
    var style by remember(cfg) { mutableStateOf(cfg.handwritingStyle) }
    var inkColor by remember(cfg) { mutableStateOf(cfg.replyInkColor) }
    var paper by remember(cfg) { mutableStateOf(cfg.paperTemplate) }
    var paperColorMode by remember(cfg) { mutableStateOf(cfg.paperColorMode) }
    var writeSend by remember(cfg) { mutableStateOf(cfg.writeSendAutoSubmit) }
    var fontSize by remember(cfg) { mutableStateOf(cfg.fontSizeSp) }
    var instant by remember(cfg) { mutableStateOf(cfg.instantReveal) }
    var userName by remember(cfg) { mutableStateOf(cfg.userName) }
    var riddleIdleSec by remember(cfg) { mutableStateOf(cfg.riddleIdleDelayMs / 1000f) }
    var riddleMemory by remember(cfg) { mutableStateOf(cfg.riddleMemoryEnabled) }
    var riddleMemCount by remember { mutableStateOf(0) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(riddleStore) {
        riddleMemCount = withContext(Dispatchers.IO) { riddleStore.count() }
    }

    val pureWhite = com.neonboox.ink.ai.SettingsStore.PAPER_MODE_PURE_WHITE
    val warm = com.neonboox.ink.ai.SettingsStore.PAPER_MODE_WARM
    var confirmClearDiary by remember { mutableStateOf(false) }

    LazyColumn(
        modifier = Modifier.fillMaxSize().background(InkPalette.Paper).padding(horizontal = 32.dp, vertical = 22.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item { ScreenBackHeader("Style & paper", onBack = onBack) }
        item {
            SettingHeading("Paper")
            ChoiceRow(listOf("lined" to "Lined", "blank" to "Blank", "grid" to "Grid", "dot" to "Dots"), paper) { paper = it }
        }
        item {
            SettingHeading("Paper colour")
            ChoiceRow(listOf(warm to "Warm cream", pureWhite to "Pure white"), if (paperColorMode == pureWhite) pureWhite else warm) { paperColorMode = it }
            SettingHint("Pure white is crisper on this colour screen, especially without the front light, and draws slightly bolder ink.")
        }
        item {
            SettingHeading("How Ink writes its replies")
            ChoiceRow(listOf("cursive" to "Cursive", "print" to "Neat print"), style) { style = it }
            Spacer(Modifier.height(8.dp))
            ChoiceRow(listOf("blue" to "Blue ink", "black" to "Black ink"), inkColor) { inkColor = it }
        }
        item {
            SettingHeading("Reply text size")
            StepperRow(
                value = "${fontSize.toInt()}",
                onMinus = { fontSize = (fontSize - 2f).coerceAtLeast(16f) },
                onPlus = { fontSize = (fontSize + 2f).coerceAtMost(32f) }
            )
        }
        item {
            ToggleRow("Send by writing \"send\"", "Finish a note with the word send and Ink sends it. The Ask Ink button always works.", writeSend) { writeSend = it }
        }
        item {
            ToggleRow("Show replies word by word", "Off: replies appear a sentence at a time, which is calmer on e-ink.", instant) { instant = it }
        }
        item {
            ToggleRow("Draw with a finger too", "Off: only the pen draws, so a resting hand leaves no marks.", state.allowFingerDrawing) { vm.toggleFingerDrawing() }
        }
        item {
            SettingHeading("The Diary")
            Text("Pause before the page answers", fontFamily = InkFonts.HandPrint, fontSize = 20.sp, color = InkPalette.InkBlack)
            StepperRow(
                value = "${String.format(Locale.US, "%.1f", riddleIdleSec)} s",
                onMinus = { riddleIdleSec = (riddleIdleSec - 0.5f).coerceAtLeast(1.5f) },
                onPlus = { riddleIdleSec = (riddleIdleSec + 0.5f).coerceAtMost(5.0f) }
            )
        }
        item {
            ToggleRow("Keep diary pages", "Stores up to 400 pages on this tablet ($riddleMemCount kept) so the Diary can recall them.", riddleMemory) { riddleMemory = it }
        }
        if (riddleMemCount > 0) {
            item {
                UnderlinedLink(
                    if (confirmClearDiary) "tap again to delete $riddleMemCount diary pages for good" else "delete kept diary pages ($riddleMemCount)",
                    onClick = {
                        if (!confirmClearDiary) {
                            confirmClearDiary = true
                        } else {
                            confirmClearDiary = false
                            scope.launch {
                                withContext(Dispatchers.IO) { riddleStore.clearAll() }
                                riddleMemCount = 0
                            }
                        }
                    },
                    fontSizeSp = 19f
                )
            }
        }
        item {
            SettingHeading("Your name")
            OutlinedTextField(value = userName, onValueChange = { userName = it }, placeholder = { Text("Used in the Home greeting (optional)") }, modifier = Modifier.fillMaxWidth())
        }
        item {
            Box(
                modifier = Modifier
                    .padding(top = 6.dp)
                    .height(52.dp)
                    .background(InkPalette.InkBlack, RoundedCornerShape(26.dp))
                    .clickable {
                        vm.saveSettings(
                            cfg.copy(
                                handwritingStyle = style,
                                replyInkColor = inkColor,
                                paperTemplate = paper,
                                paperColorMode = paperColorMode,
                                writeSendAutoSubmit = writeSend,
                                fontSizeSp = fontSize,
                                instantReveal = instant,
                                userName = userName,
                                riddleIdleDelayMs = (riddleIdleSec * 1000f).toLong().coerceIn(1500L, 5000L),
                                riddleMemoryEnabled = riddleMemory
                            )
                        )
                        onBack()
                    }
                    .padding(horizontal = 32.dp),
                contentAlignment = Alignment.Center
            ) {
                Text("Save", fontFamily = InkFonts.UiSans, fontSize = 18.sp, fontWeight = FontWeight.SemiBold, color = InkPalette.Paper)
            }
        }
    }
}

@Composable
private fun SettingHeading(text: String) {
    Text(text, fontFamily = InkFonts.HandPrint, fontSize = 24.sp, fontWeight = FontWeight.SemiBold, color = InkPalette.InkBlack)
    Spacer(Modifier.height(6.dp))
}

@Composable
private fun SettingHint(text: String) {
    Spacer(Modifier.height(6.dp))
    Text(text, fontFamily = InkFonts.UiSans, fontSize = 15.sp, color = InkPalette.InkSecondary)
}

/** One-of-N choice: the chosen option is filled black, the others are outlined. */
@Composable
private fun ChoiceRow(options: List<Pair<String, String>>, selected: String, onSelect: (String) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        options.forEach { (value, label) ->
            val on = value == selected
            Box(
                modifier = Modifier
                    .defaultMinSize(minWidth = 96.dp, minHeight = 48.dp)
                    .background(if (on) InkPalette.InkBlack else InkPalette.Paper, RoundedCornerShape(24.dp))
                    .border(2.dp, InkPalette.InkBlack, RoundedCornerShape(24.dp))
                    .clickable { onSelect(value) }
                    .padding(horizontal = 18.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(label, fontFamily = InkFonts.UiSans, fontSize = 17.sp, fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal, color = if (on) InkPalette.Paper else InkPalette.InkBlack)
            }
        }
    }
}

/** Minus / value / plus: exact steps instead of a slider, which is hard to set on e-ink. */
@Composable
private fun StepperRow(value: String, onMinus: () -> Unit, onPlus: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        listOf("−" to onMinus, "+" to onPlus).forEachIndexed { i, (sign, action) ->
            if (i == 1) Text(value, fontFamily = InkFonts.UiSans, fontSize = 20.sp, fontWeight = FontWeight.Medium, color = InkPalette.InkBlack, modifier = Modifier.defaultMinSize(minWidth = 64.dp), textAlign = androidx.compose.ui.text.style.TextAlign.Center)
            Box(
                modifier = Modifier.size(48.dp).border(2.dp, InkPalette.InkBlack, CircleShape).clip(CircleShape).clickable(onClick = action),
                contentAlignment = Alignment.Center
            ) {
                Text(sign, fontFamily = InkFonts.UiSans, fontSize = 24.sp, color = InkPalette.InkBlack)
            }
        }
    }
}

@Composable
private fun ToggleRow(title: String, hint: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().clickable { onChange(!checked) }.padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(title, fontFamily = InkFonts.HandPrint, fontSize = 22.sp, color = InkPalette.InkBlack)
            Text(hint, fontFamily = InkFonts.UiSans, fontSize = 15.sp, color = InkPalette.InkSecondary)
        }
        Spacer(Modifier.width(16.dp))
        // On = filled black with the word, off = outlined: readable without colour.
        Box(
            modifier = Modifier
                .defaultMinSize(minWidth = 72.dp, minHeight = 44.dp)
                .background(if (checked) InkPalette.InkBlack else InkPalette.Paper, RoundedCornerShape(22.dp))
                .border(2.dp, InkPalette.InkBlack, RoundedCornerShape(22.dp))
                .padding(horizontal = 14.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(if (checked) "On" else "Off", fontFamily = InkFonts.UiSans, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = if (checked) InkPalette.Paper else InkPalette.InkBlack)
        }
    }
}

// 9. PEN GESTURES GUIDE (Pen gestures.png)
@Composable
fun PenGesturesScreen(onBack: () -> Unit) {
    // Only what the app really does today. Add an entry here when a new gesture ships.
    val gestures = listOf(
        Triple("✎", "Write", "Pen for steady ink, Pencil for graphite. Tilt the pencil to shade."),
        Triple("⌫", "Erase", "Rub with the back of the pen, hold the side button while writing, or pick the Eraser tool."),
        Triple("◯", "Select", "Pick Select (or hold the second side button) and draw round some ink. Then ask about it, erase it, or drag it to move."),
        Triple("↶", "Undo", "Undo and Redo in the dock. One erase gesture is one undo step."),
        Triple("➤", "Ask Ink", "Tap Ask Ink to send what you wrote. Writing the word \"send\" also works if it is turned on in Settings."),
        Triple("?", "In the Diary", "Rest the pen and the page answers. Draw a big ? for the guide."),
    )
    Column(modifier = Modifier.fillMaxSize().background(InkPalette.Paper).padding(horizontal = 32.dp, vertical = 22.dp)) {
        ScreenBackHeader("Pen help", onBack = onBack)
        Text("What the pen can do in Ink.", fontFamily = InkFonts.HandPrint, fontSize = 18.sp, color = InkPalette.InkSecondary)
        Spacer(Modifier.height(12.dp))
        LazyColumn {
            items(gestures) { (glyph, name, desc) ->
                Row(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(modifier = Modifier.width(72.dp), contentAlignment = Alignment.Center) {
                        Text(glyph, fontFamily = InkFonts.HandPrint, fontSize = 24.sp, color = InkPalette.InkBlack)
                    }
                    Column {
                        Text(name, fontFamily = InkFonts.HandPrint, fontSize = 23.sp, color = InkPalette.InkBlack)
                        Text(desc, fontFamily = InkFonts.HandPrint, fontSize = 17.sp, color = InkPalette.InkSecondary)
                    }
                }
                DottedDivider()
            }
        }
    }
}

/** Dashed outline for "add" placeholders, as in the Notebooks mockup. */
private fun Modifier.dashedBorder(color: Color, corner: androidx.compose.ui.unit.Dp): Modifier = drawBehind {
    val stroke = 2.dp.toPx()
    drawRoundRect(
        color = color,
        topLeft = Offset(stroke / 2f, stroke / 2f),
        size = androidx.compose.ui.geometry.Size(size.width - stroke, size.height - stroke),
        cornerRadius = androidx.compose.ui.geometry.CornerRadius(corner.toPx()),
        style = androidx.compose.ui.graphics.drawscope.Stroke(
            width = stroke,
            pathEffect = androidx.compose.ui.graphics.PathEffect.dashPathEffect(floatArrayOf(10f, 8f), 0f)
        ),
    )
}
