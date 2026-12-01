package com.neonboox.ink.riddle

import android.graphics.Bitmap
import android.os.SystemClock
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.ui.draw.clip
import androidx.compose.material3.OutlinedTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import com.neonboox.ink.ui.InkIcons
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.neonboox.ink.InkApplication
import com.neonboox.ink.ai.SettingsStore
import com.neonboox.ink.ink.InkPoint
import com.neonboox.ink.ink.VectorStroke
import com.neonboox.ink.ui.InkFonts
import com.neonboox.ink.ui.InkPalette
import com.neonboox.ink.ui.UnderlinedLink
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID

/**
 * Riddle Diary screen for BOOX Tab Ultra C Pro inspired by MaximeRivest/riddle.
 * Keeps a clean, non-overlapping paper header & minimal bottom bar outside the SurfaceView
 * so menus and ONYX TouchHelper raw pen drawing never conflict.
 */
@Composable
fun RiddleDiaryScreen(
    app: InkApplication,
    allowFingerDrawing: Boolean,
    paperColorMode: String = SettingsStore.PAPER_MODE_WARM,
    onOpenSettings: () -> Unit,
    onExit: () -> Unit,
    /** Shown in the "…" menu as "AI model: <label>". */
    aiModelLabel: String = "",
    /** Opens AI & privacy (keys and models). */
    onOpenAiSettings: () -> Unit = {},
    /** The one-tap model switcher panel; null hides the "AI model" row. */
    modelSwitcher: (@Composable (onClose: () -> Unit, onManage: () -> Unit, modifier: Modifier) -> Unit)? = null,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    val synthesizer = remember(context) { RiddleHandwritingSynthesizer(context) }
    val memoryStore = remember(context) { RiddleMemoryStore(context) }
    val oracle = remember(app) { RiddleOracle(app.gatewayClient, app.settingsStore) }

    var surfaceRef by remember { mutableStateOf<RiddleDiarySurfaceView?>(null) }
    var idleTimerJob by remember { mutableStateOf<Job?>(null) }
    var sentenceConsumerJob by remember { mutableStateOf<Job?>(null) }
    var activeOracleRequest by remember { mutableStateOf<com.neonboox.ink.ai.CancellableRequest?>(null) }
    var streamFinished by remember { mutableStateOf(false) }
    var currentPhase by remember { mutableStateOf(DiarySurfacePhase.WRITING) }
    var hasInkOnPage by remember { mutableStateOf(false) }
    // A short plain message shown in the header (for example why a page could not be sent).
    var diaryNotice by remember { mutableStateOf<String?>(null) }
    // The page that was sent and is still waiting for its answer; kept if the user leaves meanwhile.
    var inFlightStrokes by remember { mutableStateOf<List<VectorStroke>>(emptyList()) }
    // Diary settings shown in its menu (paper ruling, who answers); saved off the main thread.
    var diaryCfg by remember { mutableStateOf(app.settingsStore.load()) }
    var menuOpen by remember { mutableStateOf(false) }
    var switcherOpen by remember { mutableStateOf(false) }
    // True when the menu or the model switcher stopped a pending idle auto-send; it restarts on close.
    var idleSendPaused by remember { mutableStateOf(false) }
    var customDraft by remember { mutableStateOf(diaryCfg.riddleCustomPrompt) }

    fun updateDiaryCfg(change: (com.neonboox.ink.ai.GatewayConfig) -> com.neonboox.ink.ai.GatewayConfig) {
        // The AI choice comes from the stored settings, so a model picked in the switcher is never
        // written back over; the Diary's own settings come from its copy (its saves run off the main thread).
        val next = com.neonboox.ink.ai.ModelSwitcher.withRoutingFrom(change(diaryCfg), app.settingsStore.load())
        diaryCfg = next
        scope.launch(Dispatchers.IO) { app.settingsStore.save(next) }
    }

    // Hardware ink stays paused while the menu or the model switcher covers the page.
    fun setMenu(open: Boolean) {
        menuOpen = open
        surfaceRef?.setMenuOpen(menuOpen || switcherOpen)
    }

    fun setSwitcher(open: Boolean) {
        switcherOpen = open
        if (open) menuOpen = false
        surfaceRef?.setMenuOpen(menuOpen || switcherOpen)
    }

    /** Keeps whatever page the user would otherwise lose by leaving now. Call before pauseForExit. */
    fun keepUnansweredPage() {
        val view = surfaceRef ?: return
        app.diaryDraftStrokes = when (view.phase) {
            DiarySurfacePhase.WRITING, DiarySurfacePhase.DRINKING -> view.pageStrokesForDraft()
            else -> inFlightStrokes
        }
    }

    fun cancelActiveWork() {
        idleTimerJob?.cancel()
        idleTimerJob = null
        sentenceConsumerJob?.cancel()
        sentenceConsumerJob = null
        activeOracleRequest?.cancel()
        activeOracleRequest = null
    }

    fun exitDiary() {
        keepUnansweredPage()
        cancelActiveWork()
        surfaceRef?.pauseForExit()
        onExit()
    }

    BackHandler {
        when {
            switcherOpen -> setSwitcher(false)
            menuOpen -> setMenu(false)
            else -> exitDiary()
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            if (app.diaryDraftStrokes.isEmpty()) keepUnansweredPage()
            cancelActiveWork()
            surfaceRef?.pauseForExit()
        }
    }

    fun showBuiltInGuide(view: RiddleDiarySurfaceView) {
        val w = view.width.coerceAtLeast(600)
        val h = view.height.coerceAtLeast(800)
        scope.launch {
            val guideText = """
                The Diary

                Write anywhere, then rest your pen. The page will drink your ink and answer in a flowing hand.

                Write "show me what I wrote about ..." to conjure a remembered page in your own handwriting.

                Write "what do you remember?" for an index of past moments.

                Flip your pen to erase. Draw a large ? for this guide. Tap five fingers at once to leave.

                Touch your pen anywhere to begin.
            """.trimIndent()

            val ruled = view.ruledLineSpacing()
            val block = withContext(Dispatchers.Default) {
                synthesizer.synthesize(
                    text = guideText,
                    pageWidth = w,
                    pageHeight = h,
                    startY = view.snapToRuledBaseline((h * 0.14f).coerceIn(90f, 160f)),
                    textSizePx = ruled?.let { it * RULED_TEXT_FRACTION * 0.8f } ?: (w * 0.036f).coerceIn(30f, 48f),
                    strokeWidth = InkPalette.effectiveSynthesizedStrokeWidth(2.4f, paperColorMode),
                    lineHeightPx = ruled,
                )
            }
            view.enqueueReplyPaths(
                paths = block.paths,
                color = RiddleDiarySurfaceView.guideInkColorFor(paperColorMode),
                targetPhase = DiarySurfacePhase.GUIDE,
                clearPaperFirst = true,
                stepDelayMs = RiddleDiarySurfaceView.DEFAULT_REPLAY_STEP_DELAY_MS,
                segmentsPerTick = 22,
            )
        }
    }

    fun conjureMemoryPage(view: RiddleDiarySurfaceView, query: String) {
        val w = view.width.coerceAtLeast(600)
        val h = view.height.coerceAtLeast(800)
        scope.launch {
            val match = withContext(Dispatchers.IO) { memoryStore.searchBestMatch(query) }
            if (match == null) {
                val notFound = withContext(Dispatchers.Default) {
                    synthesizer.synthesize(
                        text = "I searched my pages, yet found nothing about \"$query\". Touch the pen to write anew.",
                        pageWidth = w,
                        pageHeight = h,
                        startY = (h * 0.22f).coerceIn(120f, 200f),
                        strokeWidth = InkPalette.effectiveSynthesizedStrokeWidth(2.7f, paperColorMode),
                    )
                }
                view.enqueueReplyPaths(
                    paths = notFound.paths,
                    color = RiddleDiarySurfaceView.memoryInkColorFor(paperColorMode),
                    targetPhase = DiarySurfacePhase.CONJURED,
                    clearPaperFirst = true,
                )
                return@launch
            }

            val conjuredPaths = withContext(Dispatchers.Default) {
                val combined = ArrayList<SynthesizedPath>()
                val topY = (h * 0.11f).coerceIn(80f, 130f)
                val dateBlock = synthesizer.synthesize(
                    text = match.dateLabel,
                    pageWidth = w,
                    pageHeight = h,
                    startY = topY,
                    textSizePx = (w * 0.032f).coerceIn(28f, 42f),
                    strokeWidth = InkPalette.effectiveSynthesizedStrokeWidth(2.2f, paperColorMode),
                )
                combined.addAll(dateBlock.paths)

                val userMaxY = if (match.strokes.isNotEmpty()) {
                    val scaleX = if (match.canvasWidth > 0) w.toFloat() / match.canvasWidth.toFloat() else 1f
                    val scaleY = if (match.canvasHeight > 0) h.toFloat() / match.canvasHeight.toFloat() else 1f
                    val fitScale = minOf(scaleX, scaleY, 0.85f)

                    var minY = Float.MAX_VALUE
                    for (s in match.strokes) {
                        for (p in s.points) {
                            if (p.y < minY) minY = p.y
                        }
                    }
                    val targetTop = dateBlock.nextBaselineY + 18f
                    val shiftY = targetTop - (minY * fitScale)
                    var lowestMappedY = targetTop

                    for (s in match.strokes) {
                        val mappedPts = s.points.map { pt ->
                            val my = pt.y * fitScale + shiftY
                            if (my > lowestMappedY) lowestMappedY = my
                            InkPoint(pt.x * fitScale, my, pt.pressure, pt.timestamp, pt.tiltX, pt.tiltY)
                        }
                        combined.add(
                            SynthesizedPath(
                                mappedPts,
                                strokeWidth = InkPalette.effectiveSynthesizedStrokeWidth(
                                    (s.strokeWidth * 0.85f).coerceAtLeast(2.0f),
                                    paperColorMode
                                )
                            )
                        )
                    }
                    lowestMappedY + 56f
                } else {
                    val transcriptBlock = synthesizer.synthesize(
                        text = match.transcript,
                        pageWidth = w,
                        pageHeight = h,
                        startY = dateBlock.nextBaselineY + 24f,
                        textSizePx = (w * 0.038f).coerceIn(32f, 50f),
                        strokeWidth = InkPalette.effectiveSynthesizedStrokeWidth(2.3f, paperColorMode),
                    )
                    combined.addAll(transcriptBlock.paths)
                    transcriptBlock.nextBaselineY + 32f
                }

                if (match.reply.isNotBlank() && userMaxY < h - 120f) {
                    val replyBlock = synthesizer.synthesize(
                        text = match.reply,
                        pageWidth = w,
                        pageHeight = h,
                        startY = userMaxY.coerceAtMost(h * 0.62f),
                        textSizePx = (w * 0.038f).coerceIn(32f, 52f),
                        strokeWidth = InkPalette.effectiveSynthesizedStrokeWidth(2.4f, paperColorMode),
                    )
                    combined.addAll(replyBlock.paths)
                }
                combined
            }

            view.enqueueReplyPaths(
                paths = conjuredPaths,
                color = RiddleDiarySurfaceView.memoryInkColorFor(paperColorMode),
                targetPhase = DiarySurfacePhase.CONJURED,
                clearPaperFirst = true,
                stepDelayMs = RiddleDiarySurfaceView.DEFAULT_REPLAY_STEP_DELAY_MS,
                segmentsPerTick = 20,
            )
        }
    }

    fun writeMemoryIndex(view: RiddleDiarySurfaceView) {
        val w = view.width.coerceAtLeast(600)
        val h = view.height.coerceAtLeast(800)
        scope.launch {
            val indexText = withContext(Dispatchers.IO) { memoryStore.formatMemoryIndex(limit = 8) }
            val block = withContext(Dispatchers.Default) {
                synthesizer.synthesize(
                    text = indexText,
                    pageWidth = w,
                    pageHeight = h,
                    startY = (h * 0.14f).coerceIn(90f, 160f),
                    textSizePx = (w * 0.038f).coerceIn(30f, 50f),
                    strokeWidth = InkPalette.effectiveSynthesizedStrokeWidth(2.4f, paperColorMode),
                )
            }
            view.enqueueReplyPaths(
                paths = block.paths,
                color = RiddleDiarySurfaceView.replyInkColorFor(paperColorMode),
                targetPhase = DiarySurfacePhase.CONJURED,
                clearPaperFirst = true,
                stepDelayMs = RiddleDiarySurfaceView.DEFAULT_REPLAY_STEP_DELAY_MS,
                segmentsPerTick = 20,
            )
        }
    }

    fun commitCurrentPage(view: RiddleDiarySurfaceView) {
        // Guard before cancelling: on the timer path the cancel would cancel this very call.
        if (view.phase != DiarySurfacePhase.WRITING) return
        diaryNotice = null
        idleTimerJob?.cancel()
        val strokesSnapshot = view.getUserStrokesSnapshot()
        if (strokesSnapshot.isEmpty()) return
        hasInkOnPage = false
        inFlightStrokes = strokesSnapshot

        val canvasW = view.width.coerceAtLeast(600)
        val canvasH = view.height.coerceAtLeast(800)
        val cfg = app.settingsStore.load()
        val needsVisionPng = cfg.connectionMode != "direct" ||
            com.neonboox.ink.ai.AiRouting.supportsVision(cfg, com.neonboox.ink.ai.AiRouting.providerFor(cfg, "riddle_diary", hasImages = true))
        val pageBitmap: Bitmap? = if (needsVisionPng) view.captureGrayscalePageBitmap() else null

        // Start drinking ink immediately while ML Kit & the LLM run in parallel!
        val drinkingFinished = kotlinx.coroutines.CompletableDeferred<Unit>()
        view.startDrinkingInk {
            drinkingFinished.complete(Unit)
        }

        idleTimerJob = scope.launch(Dispatchers.Default) {
            val recognized = app.digitalInkEngine.recognize(strokesSnapshot)
                .getOrNull()
                ?.firstOrNull()
                ?.trim()
                .orEmpty()

            val intent = RiddleIntentDetector.detect(recognized, strokesSnapshot)

            when (intent) {
                is RiddleIntent.HelpGuide -> {
                    pageBitmap?.recycle()
                    drinkingFinished.await()
                    withContext(Dispatchers.Main) { showBuiltInGuide(view) }
                }
                is RiddleIntent.ListMemories -> {
                    pageBitmap?.recycle()
                    drinkingFinished.await()
                    withContext(Dispatchers.Main) { writeMemoryIndex(view) }
                }
                is RiddleIntent.RecallPage -> {
                    pageBitmap?.recycle()
                    drinkingFinished.await()
                    withContext(Dispatchers.Main) { conjureMemoryPage(view, intent.query) }
                }
                is RiddleIntent.NormalEntry -> {
                    streamFinished = false
                    val sentenceChannel = Channel<String>(Channel.UNLIMITED)
                    val recentMems = if (cfg.riddleMemoryEnabled) memoryStore.recent(5) else emptyList()

                    // Fire the LLM request immediately — do NOT wait for drinking animation to finish!
                    withContext(Dispatchers.Main) {
                        sentenceConsumerJob?.cancel()
                        sentenceConsumerJob = scope.launch {
                            // On ruled paper the reply is written on the lines, one line per ruling.
                            val ruled = view.ruledLineSpacing()
                            var baselineY = view.snapToRuledBaseline((canvasH * 0.16f).coerceIn(100f, 180f))
                            for (sentence in sentenceChannel) {
                                val block = withContext(Dispatchers.Default) {
                                    synthesizer.synthesize(
                                        text = sentence,
                                        pageWidth = canvasW,
                                        pageHeight = canvasH,
                                        startY = baselineY,
                                        textSizePx = ruled?.let { it * RULED_TEXT_FRACTION } ?: (canvasW * 0.044f).coerceIn(36f, 64f),
                                        strokeWidth = InkPalette.effectiveSynthesizedStrokeWidth(2.7f, paperColorMode),
                                        lineHeightPx = ruled,
                                    )
                                }
                                baselineY = if (ruled != null) block.nextBaselineY else block.nextBaselineY + 10f
                                // Wait until the drinking fade finishes before drawing the first reply stroke
                                drinkingFinished.await()
                                view.enqueueReplyPaths(
                                    paths = block.paths,
                                    color = RiddleDiarySurfaceView.replyInkColorFor(paperColorMode),
                                    targetPhase = DiarySurfacePhase.REPLYING,
                                    clearPaperFirst = false,
                                )
                            }
                            streamFinished = true
                            drinkingFinished.await()
                            if (view.isReplayIdle() && view.phase == DiarySurfacePhase.REPLYING) {
                                view.scheduleReplyFadeOut(lingerMs = 6500L)
                            }
                        }

                        activeOracleRequest?.cancel()
                        try {
                            activeOracleRequest = oracle.ask(
                                taskId = UUID.randomUUID().toString(),
                                pagePngBitmap = pageBitmap,
                                mlKitTranscript = recognized,
                                recentMemories = recentMems,
                                onSentenceReady = { sentence ->
                                    sentenceChannel.trySend(sentence)
                                },
                                onComplete = { fullReply ->
                                    sentenceChannel.close()
                                    scope.launch { inFlightStrokes = emptyList() }
                                    if (cfg.riddleMemoryEnabled && fullReply.isNotBlank()) {
                                        scope.launch(Dispatchers.IO) {
                                            memoryStore.save(
                                                RiddleMemoryEntry(
                                                    transcript = recognized,
                                                    reply = fullReply,
                                                    strokes = strokesSnapshot,
                                                    canvasWidth = canvasW,
                                                    canvasHeight = canvasH,
                                                )
                                            )
                                        }
                                    }
                                },
                                onError = { friendlyMsg ->
                                    sentenceChannel.close()
                                    streamFinished = true
                                    // Never lose the page: put the writing back and say what went wrong.
                                    // The user can send again with the Send link once the problem is fixed.
                                    scope.launch {
                                        drinkingFinished.await()
                                        inFlightStrokes = emptyList()
                                        view.restoreUserStrokes(strokesSnapshot)
                                        hasInkOnPage = true
                                        diaryNotice = "not sent: $friendlyMsg"
                                    }
                                }
                            )
                        } finally {
                            if (pageBitmap != null && !pageBitmap.isRecycled) {
                                pageBitmap.recycle()
                            }
                        }
                    }
                }
            }
        }
    }

    /**
     * Sends the page once the pen has rested for the idle delay. [restartClock] counts the delay
     * from now as well (used when a menu closes, so the page is not sent the moment it does).
     */
    fun scheduleIdleCommit(view: RiddleDiarySurfaceView, currentStrokes: List<VectorStroke>, restartClock: Boolean = false) {
        idleTimerJob?.cancel()
        hasInkOnPage = currentStrokes.isNotEmpty()
        if (currentStrokes.isEmpty()) return
        val idleMs = app.settingsStore.load().riddleIdleDelayMs.coerceIn(1200L, 6000L)
        val startedAt = SystemClock.uptimeMillis()
        diaryNotice = null
        // Idle means idleMs since the pen last touched the page, with the pen up: a stroke in
        // progress (or one that starts just before the deadline) keeps the page.
        idleTimerJob = scope.launch {
            while (true) {
                if (view.phase != DiarySurfacePhase.WRITING) return@launch
                // Never send under the menu or the model switcher: the AI may be about to change.
                if (menuOpen || switcherOpen) {
                    idleSendPaused = true
                    return@launch
                }
                val sincePen = view.msSinceLastPenContact()
                val idleFor = if (restartClock) minOf(sincePen, SystemClock.uptimeMillis() - startedAt) else sincePen
                val wait = if (view.isPenDown()) 120L else idleMs - idleFor
                if (wait <= 0L) break
                delay(wait.coerceAtLeast(40L))
            }
            commitCurrentPage(view)
        }
    }

    // The idle auto-send waits while the menu or the model switcher is open, so a page is never sent
    // to the AI that was in use before the user picked another one. It starts again once both close.
    LaunchedEffect(menuOpen, switcherOpen) {
        val view = surfaceRef ?: return@LaunchedEffect
        if (menuOpen || switcherOpen) {
            if (view.phase == DiarySurfacePhase.WRITING && idleTimerJob?.isActive == true) {
                idleTimerJob?.cancel()
                idleTimerJob = null
                idleSendPaused = true
            }
        } else if (idleSendPaused) {
            idleSendPaused = false
            val strokes = view.getUserStrokesSnapshot()
            if (view.phase == DiarySurfacePhase.WRITING && strokes.isNotEmpty()) {
                scheduleIdleCommit(view, strokes, restartClock = true)
            }
        }
    }

    val phaseLabel = when (currentPhase) {
        DiarySurfacePhase.WRITING -> diaryNotice ?: if (hasInkOnPage) "pause to send…" else "ready"
        DiarySurfacePhase.DRINKING -> "drinking ink…"
        DiarySurfacePhase.THINKING -> "thinking…"
        DiarySurfacePhase.REPLYING -> "answering…"
        DiarySurfacePhase.LINGERING -> "touch pen to write"
        DiarySurfacePhase.FADING_REPLY -> "fading…"
        DiarySurfacePhase.CONJURED -> "remembered · touch pen to return"
        DiarySurfacePhase.GUIDE -> "guide · touch pen to write"
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(RiddleDiarySurfaceView.backgroundColorFor(paperColorMode)))
    ) {
        // Header with the same controls as the notebook page: round icon buttons and a "…" menu.
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                DiaryHeaderIcon(InkIcons.Home, "Home") { exitDiary() }
                Text(
                    text = "The Diary",
                    fontFamily = InkFonts.HandPrint,
                    fontSize = 26.sp,
                    fontWeight = FontWeight.Medium,
                    color = InkPalette.InkBlack
                )
                UnderlinedLink(
                    DiaryVoices.byId(diaryCfg.riddleVoice).name.lowercase(),
                    onClick = { setMenu(true) },
                    fontSizeSp = 19f
                )
                UnderlinedLink("memories", onClick = { surfaceRef?.let { writeMemoryIndex(it) } }, fontSizeSp = 19f)
                UnderlinedLink("clear", onClick = {
                    cancelActiveWork()
                    hasInkOnPage = false
                    surfaceRef?.resetToBlankWritingPage(triggerFullRefresh = true, showHint = true)
                }, fontSizeSp = 19f)
                Text(
                    text = phaseLabel,
                    fontFamily = InkFonts.HandPrint,
                    fontSize = 18.sp,
                    color = InkPalette.InkSecondary
                )
            }

            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                DiaryHeaderIcon(InkIcons.HelpOutline, "Guide") { surfaceRef?.let { showBuiltInGuide(it) } }
                DiaryHeaderIcon(InkIcons.Refresh, "Refresh") { surfaceRef?.forceEpdRefresh() }
                DiaryHeaderIcon(InkIcons.MoreHoriz, "Diary menu", active = menuOpen) {
                    switcherOpen = false
                    setMenu(!menuOpen)
                }
            }
        }

        HorizontalDivider(thickness = 0.5.dp, color = InkPalette.Hairline)

        // Dedicated parchment SurfaceView strictly bounded between top and bottom bars
        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { ctx ->
                    RiddleDiarySurfaceView(ctx).apply {
                        this.allowFingerDrawing = allowFingerDrawing
                        this.paperColorMode = paperColorMode
                        onPhaseChanged = { p -> currentPhase = p }
                        onUserStrokeCommitted = { _, allStrokes ->
                            scheduleIdleCommit(this, allStrokes)
                        }
                        onUserStrokesErased = { remaining ->
                            hasInkOnPage = remaining.isNotEmpty()
                            if (remaining.isEmpty()) idleTimerJob?.cancel()
                            else scheduleIdleCommit(this, remaining)
                        }
                        onPenWakeFromOverlay = {
                            cancelActiveWork()
                            hasInkOnPage = false
                        }
                        onCancelDrinking = {
                            cancelActiveWork()
                            val restored = getUserStrokesSnapshot()
                            hasInkOnPage = restored.isNotEmpty()
                            if (restored.isNotEmpty()) {
                                scheduleIdleCommit(this, restored)
                            }
                        }
                        onExitGesture = {
                            exitDiary()
                        }
                        onReplyQueueDrained = {
                            if (streamFinished && phase == DiarySurfacePhase.REPLYING) {
                                scheduleReplyFadeOut(lingerMs = 6500L)
                            }
                        }
                        surfaceRef = this
                        // A page left behind earlier (unsent, or sent but unanswered) comes back as writing.
                        val kept = app.diaryDraftStrokes
                        if (kept.isNotEmpty()) {
                            app.diaryDraftStrokes = emptyList()
                            seedUserStrokes(kept)
                            hasInkOnPage = true
                            diaryNotice = "your last page is back; rest the pen or tap Send"
                        }
                    }
                },
                update = { view ->
                    view.allowFingerDrawing = allowFingerDrawing
                    view.paperColorMode = paperColorMode
                    view.paperTemplate = diaryCfg.riddlePaperTemplate
                }
            )

            if (menuOpen) {
                DiaryMenu(
                    paper = diaryCfg.riddlePaperTemplate,
                    voice = diaryCfg.riddleVoice,
                    customDraft = customDraft,
                    onPaper = { tpl -> updateDiaryCfg { it.copy(riddlePaperTemplate = tpl) } },
                    onVoice = { id -> updateDiaryCfg { it.copy(riddleVoice = id) } },
                    onCustomDraft = { customDraft = it },
                    onSaveCustom = { updateDiaryCfg { it.copy(riddleVoice = DiaryVoices.CUSTOM_ID, riddleCustomPrompt = customDraft.trim()) } },
                    aiModelLabel = if (modelSwitcher != null) aiModelLabel else null,
                    onAiModel = { setSwitcher(true) },
                    onMemories = {
                        setMenu(false)
                        surfaceRef?.let { writeMemoryIndex(it) }
                    },
                    onSettings = {
                        setMenu(false)
                        keepUnansweredPage()
                        cancelActiveWork()
                        surfaceRef?.pauseForExit()
                        onOpenSettings()
                    },
                    onClose = { setMenu(false) },
                    modifier = Modifier.align(Alignment.TopEnd).padding(top = 6.dp, end = 16.dp)
                )
            }

            if (switcherOpen && modelSwitcher != null) {
                modelSwitcher(
                    { setSwitcher(false) },
                    {
                        setSwitcher(false)
                        keepUnansweredPage()
                        cancelActiveWork()
                        surfaceRef?.pauseForExit()
                        onOpenAiSettings()
                    },
                    Modifier.align(Alignment.TopEnd).padding(top = 6.dp, end = 16.dp)
                )
            }
        }

        // Minimal bottom bar outside the SurfaceView
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.End
        ) {
            Spacer(Modifier.weight(1f))

            // Optional 1-tap Answer button (in addition to automatic 2.8s pause)
            Row(
                modifier = Modifier
                    .height(52.dp)
                    .background(
                        if (hasInkOnPage) InkPalette.InkBlack else InkPalette.InkMuted,
                        RoundedCornerShape(26.dp)
                    )
                    .clickable(enabled = hasInkOnPage) {
                        surfaceRef?.let { commitCurrentPage(it) }
                    }
                    .padding(horizontal = 22.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = "Send",
                    fontFamily = InkFonts.UiSans,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = InkPalette.Paper
                )
                Icon(
                    imageVector = InkIcons.Send,
                    contentDescription = "Send to Diary",
                    tint = InkPalette.Paper,
                    modifier = Modifier.size(20.dp)
                )
            }
        }
    }
}

/** Round header button, the same as the notebook page header's. */
@Composable
private fun DiaryHeaderIcon(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, active: Boolean = false, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .size(48.dp)
            .clip(CircleShape)
            .background(if (active) InkPalette.InkBlack else InkPalette.Paper)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Icon(icon, contentDescription = label, tint = if (active) InkPalette.Paper else InkPalette.InkBlack, modifier = Modifier.size(24.dp))
    }
}

/** The Diary's "…" menu, styled exactly like the notebook page's menu. */
@Composable
private fun DiaryMenu(
    paper: String,
    voice: String,
    customDraft: String,
    onPaper: (String) -> Unit,
    onVoice: (String) -> Unit,
    onCustomDraft: (String) -> Unit,
    onSaveCustom: () -> Unit,
    aiModelLabel: String?,
    onAiModel: () -> Unit,
    onMemories: () -> Unit,
    onSettings: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .width(300.dp)
            .heightIn(max = 760.dp)
            .background(InkPalette.Paper, RoundedCornerShape(8.dp))
            .border(1.4.dp, InkPalette.InkBlack, RoundedCornerShape(8.dp))
            .verticalScroll(rememberScrollState())
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        MenuHeading("Paper")
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
            listOf("blank", "lined", "grid", "dot").forEach { tpl ->
                val selected = paper == tpl
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .defaultMinSize(minHeight = 36.dp)
                        .background(if (selected) InkPalette.InkBlack else InkPalette.Paper, RoundedCornerShape(4.dp))
                        .border(1.dp, InkPalette.InkBlack, RoundedCornerShape(4.dp))
                        .clickable { onPaper(tpl) },
                    contentAlignment = Alignment.Center
                ) {
                    Text(tpl, fontFamily = InkFonts.UiSans, fontSize = 11.sp, color = if (selected) InkPalette.Paper else InkPalette.InkBlack)
                }
            }
        }
        HorizontalDivider(thickness = 0.5.dp, color = InkPalette.Hairline)
        MenuHeading("Who answers")
        DiaryVoices.all.forEach { v ->
            val selected = voice == v.id
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 44.dp)
                    .background(if (selected) InkPalette.InkBlack else InkPalette.Paper, RoundedCornerShape(4.dp))
                    .clickable { onVoice(v.id) }
                    .padding(horizontal = 8.dp, vertical = 6.dp),
                verticalArrangement = Arrangement.Center
            ) {
                Text(v.name, fontFamily = InkFonts.UiSans, fontSize = 14.sp, fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal, color = if (selected) InkPalette.Paper else InkPalette.InkBlack)
                Text(v.blurb, fontFamily = InkFonts.UiSans, fontSize = 11.sp, color = if (selected) InkPalette.Paper else InkPalette.InkSecondary)
            }
        }
        if (voice == DiaryVoices.CUSTOM_ID) {
            OutlinedTextField(
                value = customDraft,
                onValueChange = onCustomDraft,
                placeholder = { Text("Who answers? e.g. \"You are my grandmother, writing from her kitchen in 1962…\"") },
                modifier = Modifier.fillMaxWidth().heightIn(min = 110.dp)
            )
            DiaryMenuItem("Save my voice", onSaveCustom)
        }
        HorizontalDivider(thickness = 0.5.dp, color = InkPalette.Hairline)
        if (aiModelLabel != null) DiaryMenuItem("AI model: $aiModelLabel", onAiModel)
        DiaryMenuItem("Memories", onMemories)
        DiaryMenuItem("Settings", onSettings)
        DiaryMenuItem("Close", onClose)
    }
}

/** A full-width menu row, the same as the notebook menu's. */
@Composable
private fun DiaryMenuItem(label: String, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 44.dp)
            .clickable(onClick = onClick)
            .padding(horizontal = 4.dp, vertical = 8.dp),
        contentAlignment = Alignment.CenterStart
    ) {
        Text(label, fontFamily = InkFonts.UiSans, fontSize = 14.sp, color = InkPalette.InkBlack)
    }
}

@Composable
private fun MenuHeading(text: String) {
    Text(text, fontFamily = InkFonts.UiSans, fontSize = 12.sp, fontWeight = FontWeight.Bold, color = InkPalette.InkMuted)
}

// Ruled replies: text height as a share of the line spacing, so writing fits between the lines.
private const val RULED_TEXT_FRACTION = 0.72f
