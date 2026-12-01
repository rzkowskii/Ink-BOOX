package com.neonboox.ink.ui

import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.graphics.Rect
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.boundsInParent
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.viewmodel.compose.viewModel
import com.neonboox.ink.InkApplication
import com.neonboox.ink.data.NotebookKind
import com.neonboox.ink.docs.ArtifactSandboxView
import com.neonboox.ink.epd.BooxEpdController
import com.neonboox.ink.epd.SurfaceInkView
import com.neonboox.ink.ink.ToolMode
import com.neonboox.ink.riddle.RiddleDiaryScreen
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.roundToInt

@Composable
fun InkApp(app: InkApplication) {
    val vm: InkViewModel = viewModel(factory = InkViewModel.factory(app))
    val state by vm.uiState.collectAsState()
    val voiceState by vm.voiceController.state.collectAsState()
    val speechState by vm.replySpeech.state.collectAsState()
    val context = LocalContext.current
    val rootView = LocalView.current

    var route by remember { mutableStateOf(InkRoute.HOME) }
    var styleReturnRoute by remember { mutableStateOf(InkRoute.SETTINGS) }
    // First run: offer AI setup once, before the first page, when nothing is configured.
    var setupFromLaunch by remember { mutableStateOf(false) }
    var setupChecked by remember { mutableStateOf(false) }
    LaunchedEffect(state.config) {
        val cfg = state.config ?: return@LaunchedEffect
        if (!setupChecked) {
            setupChecked = true
            if (com.neonboox.ink.ai.SetupWizard.shouldShowOnLaunch(cfg) && route == InkRoute.HOME) {
                setupFromLaunch = true
                route = InkRoute.SETUP
            }
        }
    }
    var inkViewRef by remember { mutableStateOf<SurfaceInkView?>(null) }
    var showPaperMenu by remember { mutableStateOf(false) }
    var replyExpanded by remember { mutableStateOf(false) }
    // One-tap AI model switcher (Home status text, page "…" menu); the Diary keeps its own.
    var showModelSwitcher by remember { mutableStateOf(false) }
    // Where Back from AI & privacy goes: Settings, or the screen whose switcher opened it.
    var aiReturnRoute by remember { mutableStateOf(InkRoute.SETTINGS) }
    val aiModelLabel = state.config?.let { com.neonboox.ink.ai.ModelSwitcher.currentLabel(it) } ?: "not set up"
    val modelSwitcherPanel: @Composable (onClose: () -> Unit, onManage: () -> Unit, modifier: Modifier) -> Unit =
        { onClose, onManage, modifier ->
            ModelSwitcherPanel(
                ui = state.modelSwitcher,
                currentLabel = aiModelLabel,
                onOpen = { vm.loadModelChoices() },
                onPick = { vm.switchModel(it) },
                onManage = onManage,
                onClose = onClose,
                modifier = modifier,
            )
        }
    fun openAiSettingsFrom(from: InkRoute) {
        showModelSwitcher = false
        aiReturnRoute = from
        route = InkRoute.AI_PRIVACY
    }

    fun selectTool(mode: ToolMode) {
        vm.setToolMode(mode)
        // A stylus can reach the surface before Compose applies the dock update.
        inkViewRef?.currentTool = mode
    }

    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) vm.importDocument(uri)
        inkViewRef?.setOverlayOpen(false)
    }

    val recordAudioPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            vm.voiceController.startListening()
        } else {
            vm.voiceController.permissionDenied()
            inkViewRef?.setOverlayOpen(false)
        }
    }

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (!granted) {
            vm.notifyStatus("Notification permission denied — reminder alerts may be hidden.")
        }
    }

    val ensureNotificationPermission: () -> Unit = {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    // Trigger a clean debounced GC refresh when switching screens so no ghosting carries over
    val activePaperColorMode = state.config?.paperColorMode ?: remember(app) { app.settingsStore.loadPaperColorMode() }
    LaunchedEffect(activePaperColorMode) {
        InkPalette.setPaperMode(activePaperColorMode)
        val windowPaperColor = InkPalette.colorsFor(activePaperColorMode).paperArgb
        (context as? Activity)?.window?.let { win ->
            win.decorView.setBackgroundColor(windowPaperColor)
            @Suppress("DEPRECATION")
            win.statusBarColor = windowPaperColor
            @Suppress("DEPRECATION")
            win.navigationBarColor = windowPaperColor
        }
    }

    // E-ink refresh policy for navigation: a full (flashing) refresh only when leaving a writing
    // surface, where ink ghosts are likely, and on every sixth text-screen change. Writing surfaces
    // refresh themselves once their page is drawn. Text screens otherwise update without a flash.
    var previousRoute by remember { mutableStateOf<InkRoute?>(null) }
    var textNavigations by remember { mutableStateOf(0) }
    DisposableEffect(rootView) {
        BooxEpdController.applyRootReadingMode(rootView)
        onDispose { }
    }
    LaunchedEffect(route) {
        showPaperMenu = false
        showModelSwitcher = false
        replyExpanded = false
        val from = previousRoute
        previousRoute = route
        val isCanvas = { r: InkRoute -> r == InkRoute.PAPER || r == InkRoute.RIDDLE_DIARY }
        // REGAL is the slow, clean text waveform: right for reading screens, too slow for the dock
        // of a writing page, where every tap would lag.
        if (isCanvas(route)) BooxEpdController.setPartialDrawingMode(rootView)
        else BooxEpdController.applyRootReadingMode(rootView)
        when {
            from == null || isCanvas(route) -> Unit
            isCanvas(from) -> BooxEpdController.fullRefresh(rootView)
            ++textNavigations % 6 == 0 -> BooxEpdController.fullRefresh(rootView)
            else -> Unit
        }
    }

    // Exit expanded reading when changing pages
    LaunchedEffect(state.activePage?.id) {
        replyExpanded = false
    }

    BackHandler(enabled = route != InkRoute.HOME || state.showTranscriptBar || showPaperMenu || showModelSwitcher || replyExpanded) {
        when {
            showModelSwitcher -> showModelSwitcher = false
            showPaperMenu -> showPaperMenu = false
            replyExpanded -> replyExpanded = false
            state.showTranscriptBar -> vm.dismissTranscriptBar()
            route == InkRoute.STYLE -> route = styleReturnRoute
            route == InkRoute.AI_PRIVACY -> route = aiReturnRoute
            route == InkRoute.GESTURES || route == InkRoute.SETUP -> route = InkRoute.SETTINGS
            route != InkRoute.HOME -> route = InkRoute.HOME
        }
    }

    val fullModalOverlay = route != InkRoute.PAPER ||
        state.showTranscriptBar ||
        showPaperMenu ||
        showModelSwitcher ||
        replyExpanded ||
        voiceState.isListening ||
        voiceState.finalTranscript.isNotBlank()

    LaunchedEffect(fullModalOverlay, inkViewRef) {
        inkViewRef?.setOverlayOpen(fullModalOverlay)
    }

    // Text screens are read at arm's length on a 300 ppi panel: scale their type up to the
    // mockups. Writing surfaces keep their own sizes so the canvas and dock layout do not move.
    val baseDensity = androidx.compose.ui.platform.LocalDensity.current
    val readingDensity = remember(baseDensity) {
        androidx.compose.ui.unit.Density(baseDensity.density, baseDensity.fontScale * TEXT_SCREEN_FONT_SCALE)
    }
    androidx.compose.runtime.CompositionLocalProvider(
        androidx.compose.ui.platform.LocalDensity provides
            if (route == InkRoute.PAPER || route == InkRoute.RIDDLE_DIARY) baseDensity else readingDensity
    ) {
    when (route) {
        InkRoute.HOME -> Box(modifier = Modifier.fillMaxSize()) {
            HomeScreen(
                state = state,
                onContinue = { route = InkRoute.PAPER },
                onOpenInkwell = {
                    vm.switchMode(NotebookKind.INKWELL)
                    route = InkRoute.PAPER
                },
                onOpenDiary = { route = InkRoute.RIDDLE_DIARY },
                onNewPage = {
                    vm.createNewPage()
                    route = InkRoute.PAPER
                },
                onNavigate = { target ->
                    if (target == InkRoute.STYLE) styleReturnRoute = InkRoute.HOME
                    route = target
                },
                onToggleReminder = { vm.toggleReminderComplete(it) },
                onOpenModelSwitcher = { showModelSwitcher = !showModelSwitcher }
            )
            if (showModelSwitcher) {
                modelSwitcherPanel(
                    { showModelSwitcher = false },
                    { openAiSettingsFrom(InkRoute.HOME) },
                    Modifier.align(Alignment.BottomCenter).padding(bottom = 84.dp)
                )
            }
        }

        InkRoute.RIDDLE_DIARY -> RiddleDiaryScreen(
            app = app,
            allowFingerDrawing = state.allowFingerDrawing,
            paperColorMode = activePaperColorMode,
            onOpenSettings = {
                styleReturnRoute = InkRoute.RIDDLE_DIARY
                route = InkRoute.STYLE
            },
            aiModelLabel = aiModelLabel,
            onOpenAiSettings = { openAiSettingsFrom(InkRoute.RIDDLE_DIARY) },
            modelSwitcher = modelSwitcherPanel,
            onExit = { route = InkRoute.HOME }
        )

        InkRoute.NOTEBOOKS -> NotebooksScreen(
            state = state,
            vm = vm,
            onOpenNotebook = { nb ->
                vm.openNotebook(nb)
                route = InkRoute.PAPER
            },
            onOpenPage = { page ->
                val owningNb = state.allNotebooks.firstOrNull { it.id == page.notebookId } ?: state.activeNotebook
                if (owningNb != null) vm.openPage(owningNb, page)
                route = InkRoute.PAPER
            },
            onNavigate = { target ->
                if (target == InkRoute.STYLE) styleReturnRoute = InkRoute.NOTEBOOKS
                route = target
            },
            onBack = { route = InkRoute.HOME }
        )

        InkRoute.CODING -> CodingModeScreen(state = state, vm = vm, onBack = { route = InkRoute.HOME })
        InkRoute.RESEARCH -> ResearchScreen(state = state, vm = vm, onBack = { route = InkRoute.HOME })
        InkRoute.PLANNER -> PlannerScreen(
            state = state,
            vm = vm,
            onRequestNotificationPermission = ensureNotificationPermission,
            onBack = { route = InkRoute.HOME }
        )
        InkRoute.MEMORY -> InkwellMemoryScreen(state = state, vm = vm, onBack = { route = InkRoute.HOME })
        InkRoute.AI_PRIVACY -> AiPrivacyScreen(state = state, vm = vm, onBack = { route = aiReturnRoute })
        InkRoute.SETTINGS -> SettingsHubScreen(
            state = state,
            vm = vm,
            onNavigate = { target ->
                if (target == InkRoute.STYLE) styleReturnRoute = InkRoute.SETTINGS
                if (target == InkRoute.AI_PRIVACY) aiReturnRoute = InkRoute.SETTINGS
                route = target
            },
            onBack = { route = InkRoute.HOME }
        )
        InkRoute.STYLE -> StyleSettingsScreen(state = state, vm = vm, onBack = { route = styleReturnRoute })
        InkRoute.GESTURES -> PenGesturesScreen(onBack = { route = InkRoute.SETTINGS })
        InkRoute.SETUP -> SetupWizardScreen(state = state, vm = vm, onFinish = {
            route = if (setupFromLaunch) InkRoute.HOME else InkRoute.SETTINGS
            setupFromLaunch = false
        })

        // CONVERSATION + MARGIN PAPER SCREEN
        InkRoute.PAPER -> {
            var isStylusHovering by remember { mutableStateOf(false) }
            var viewportState by remember { mutableStateOf(SurfaceInkView.Viewport()) }
            val excludeMap = remember { mutableStateMapOf<String, Rect>() }
            val hasReplies = state.contentBlocks.isNotEmpty() || state.streamingReplyText.isNotBlank()
            // The reply panel can be put away so the whole page is free for writing; a new reply brings it back.
            var replyHidden by remember { mutableStateOf(false) }
            val isStreaming = state.streamingReplyText.isNotBlank()
            LaunchedEffect(isStreaming) { if (isStreaming) replyHidden = false }
            val showReplyPane = hasReplies && !replyHidden
            val showReplyTab = hasReplies && replyHidden
            val showStatus = state.statusNotice.isNotBlank() || state.activeToolActivity.isNotBlank() || state.recoverableTaskId != null
            val showLassoBar = state.selectedStrokesForAction.isNotEmpty()
            val showVoiceBar = voiceState.isListening || voiceState.finalTranscript.isNotBlank() || voiceState.error != null
            val isZoomed = viewportState.scale != 1f || viewportState.panX != 0f || viewportState.panY != 0f
            // Zoom tools float on the page, so the dock below always fits on one row. They step aside
            // only for overlays that cover the page from edge to edge (expanded replies, transcript).
            val showZoomBar = (state.activeKind == NotebookKind.SKETCHBOOK || isZoomed) &&
                !(showReplyPane && replyExpanded) && !state.showTranscriptBar

            // Clear stale exclusion rects when overlays hide or when inkViewRef attaches
            LaunchedEffect(inkViewRef, showReplyPane, showReplyTab, showStatus, showLassoBar, showVoiceBar, showZoomBar, state.showTranscriptBar) {
                if (!showReplyPane) excludeMap.remove("replies")
                if (!showReplyTab) excludeMap.remove("replyTab")
                if (!showStatus) excludeMap.remove("status")
                if (!showLassoBar) excludeMap.remove("lasso")
                if (!showVoiceBar) excludeMap.remove("voice")
                if (!showZoomBar) excludeMap.remove("zoom")
                if (!state.showTranscriptBar) excludeMap.remove("transcript")
                inkViewRef?.setExcludeRects(excludeMap.values.toList())
            }

            fun updateExclude(key: String, bounds: androidx.compose.ui.geometry.Rect) {
                val r = Rect(
                    bounds.left.toInt(),
                    bounds.top.toInt(),
                    bounds.right.toInt(),
                    bounds.bottom.toInt()
                )
                if (excludeMap[key] != r) {
                    excludeMap[key] = r
                    inkViewRef?.setExcludeRects(excludeMap.values.toList())
                }
            }

            Column(modifier = Modifier.fillMaxSize().background(InkPalette.Paper)) {
                // Calm top header: Home + title on left, Diary / Inkwell / Notebooks / overflow menu on right
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        PaperHeaderIcon(
                            icon = InkIcons.Home,
                            contentDescription = "Home",
                            onClick = { route = InkRoute.HOME }
                        )
                        Text(
                            text = state.activeNotebook?.title ?: "Notebook",
                            fontFamily = InkFonts.HandPrint,
                            fontSize = 26.sp,
                            fontWeight = FontWeight.Medium,
                            color = InkPalette.InkBlack
                        )
                        if (state.activeKind == NotebookKind.INKWELL) {
                            UnderlinedLink(
                                if (state.activePage?.isPrivate == true) "private" else "memory",
                                onClick = { route = InkRoute.MEMORY },
                                fontSizeSp = 15f
                            )
                        }
                        if (state.activePage?.isPrivate == true && state.activeKind != NotebookKind.INKWELL) {
                            // Private pages are never sent to AI: say so where the user is writing.
                            Row(
                                modifier = Modifier
                                    .border(1.5.dp, InkPalette.InkBlack, RoundedCornerShape(16.dp))
                                    .padding(horizontal = 10.dp, vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Icon(InkIcons.Lock, contentDescription = null, tint = InkPalette.InkBlack, modifier = Modifier.size(16.dp))
                                Text("private", fontFamily = InkFonts.UiSans, fontSize = 14.sp, color = InkPalette.InkBlack)
                            }
                        }
                        Spacer(Modifier.width(12.dp))
                        UnderlinedLink(
                            if (state.activeKind == NotebookKind.SKETCHBOOK) "notebook" else "sketch",
                            onClick = { vm.switchMode(if (state.activeKind == NotebookKind.SKETCHBOOK) NotebookKind.NOTEBOOK else NotebookKind.SKETCHBOOK) },
                            fontSizeSp = 19f
                        )
                        UnderlinedLink(
                            if (voiceState.isListening) "stop mic" else "voice",
                            onClick = {
                                if (voiceState.isListening) {
                                    vm.voiceController.stopListening()
                                } else if (ContextCompat.checkSelfPermission(
                                        context,
                                        Manifest.permission.RECORD_AUDIO
                                    ) == PackageManager.PERMISSION_GRANTED
                                ) {
                                    vm.voiceController.startListening()
                                } else {
                                    inkViewRef?.setOverlayOpen(true)
                                    recordAudioPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                                }
                            },
                            fontSizeSp = 19f
                        )
                        UnderlinedLink(
                            "attach",
                            onClick = {
                                inkViewRef?.setOverlayOpen(true)
                                importLauncher.launch(arrayOf("application/pdf", "image/*", "text/*"))
                            },
                            fontSizeSp = 19f
                        )
                        UnderlinedLink("type", onClick = { vm.recognizeInkForReview() }, fontSizeSp = 19f)
                    }

                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        val pagesCount = state.pagesInNotebook.size.coerceAtLeast(1)
                        // Show the page being turned to at once; the canvas follows when it has loaded.
                        val currentPageIdx = state.pagesInNotebook.indexOfFirst { it.id == (state.pendingPageId ?: state.activePage?.id) }.coerceAtLeast(0)
                        PaperHeaderIcon(
                            icon = InkIcons.ChevronLeft,
                            contentDescription = "Previous page",
                            enabled = currentPageIdx > 0,
                            onClick = { vm.navigatePageDelta(-1) }
                        )
                        Text(
                            text = "page ${currentPageIdx + 1} of $pagesCount",
                            fontFamily = InkFonts.HandPrint,
                            fontSize = 20.sp,
                            color = InkPalette.InkBlack
                        )
                        PaperHeaderIcon(
                            icon = InkIcons.ChevronRight,
                            contentDescription = "Next page",
                            enabled = currentPageIdx < pagesCount - 1,
                            onClick = { vm.navigatePageDelta(1) }
                        )
                        UnderlinedLink("+ new page", onClick = { vm.createNewPage() }, fontSizeSp = 19f)
                        Spacer(Modifier.width(16.dp))
                        PaperHeaderIcon(
                            icon = InkIcons.AutoStories,
                            contentDescription = "The Diary",
                            onClick = { route = InkRoute.RIDDLE_DIARY }
                        )
                        PaperHeaderIcon(
                            icon = InkIcons.WaterDrop,
                            contentDescription = "The Inkwell",
                            active = state.activeKind == NotebookKind.INKWELL,
                            onClick = {
                                vm.switchMode(if (state.activeKind == NotebookKind.INKWELL) NotebookKind.NOTEBOOK else NotebookKind.INKWELL)
                            }
                        )
                        PaperHeaderIcon(
                            icon = InkIcons.MenuBook,
                            contentDescription = "Notebooks",
                            onClick = { route = InkRoute.NOTEBOOKS }
                        )
                        PaperHeaderIcon(
                            icon = InkIcons.MoreHoriz,
                            contentDescription = "Paper menu",
                            active = showPaperMenu,
                            onClick = {
                                showPaperMenu = !showPaperMenu
                                showModelSwitcher = false
                            }
                        )
                    }
                }

                HorizontalDivider(thickness = 0.5.dp, color = InkPalette.Hairline)

                // FIXED-SIZE writing surface: overlays sit inside this Box and register TouchHelper exclusion rects
                // so the SurfaceView NEVER resizes or shifts during streaming, voice, or lasso selection.
                BoxWithConstraints(modifier = Modifier.weight(1f).fillMaxWidth()) {
                    val isLandscape = maxWidth > maxHeight

                    AndroidView(
                        modifier = Modifier.fillMaxSize(),
                        factory = { ctx ->
                            SurfaceInkView(ctx).apply {
                                onStrokeCommitted = { stroke -> vm.onStrokeCommitted(stroke) }
                                onStrokesErased = { erased, gestureId -> vm.onStrokesErased(erased, gestureId) }
                                onLassoCompleted = { selected -> vm.onLassoSelected(selected) }
                                onLassoMoved = { ids, dx, dy -> vm.onLassoMoved(ids, dx, dy) }
                                onPenPathChanged = { label -> vm.updatePenPathLabel(label) }
                                onViewportChanged = { vp -> viewportState = vp }
                                onStylusHoverChanged = { hovering -> isStylusHovering = hovering }
                                inkViewRef = this
                            }
                        },
                        update = { view ->
                            view.currentTool = vm.uiState.value.toolMode
                            view.strokeWidth = state.strokeWidth
                            view.strokeColor = state.penColor ?: InkPalette.colorsFor(activePaperColorMode).inkBlackArgb
                            view.allowFingerDrawing = state.allowFingerDrawing
                            view.paperColorMode = activePaperColorMode
                            view.paperTemplate = state.config?.paperTemplate ?: "lined"
                            view.showMarginGuide = state.activeKind == NotebookKind.NOTEBOOK && !hasReplies
                            val activePageId = state.activePage?.id ?: ""
                            view.syncPage(activePageId, state.loadedStrokes)
                        }
                    )

                    // Quiet margin label when on Notebook with no replies
                    if (state.activeKind == NotebookKind.NOTEBOOK && !hasReplies) {
                        Text(
                            text = "margin",
                            fontFamily = InkFonts.UiSans,
                            fontSize = 12.sp,
                            color = InkPalette.InkMuted,
                            modifier = Modifier.align(Alignment.TopEnd).padding(top = 10.dp, end = 24.dp)
                        )
                    }

                    // Top status overlay (does NOT push the SurfaceView down)
                    if (showStatus) {
                        Row(
                            modifier = Modifier
                                .align(Alignment.TopCenter)
                                .fillMaxWidth()
                                .background(InkPalette.Paper)
                                .border(1.5.dp, InkPalette.InkBlack)
                                .onGloballyPositioned { coords -> updateExclude("status", coords.boundsInParent()) }
                                .padding(horizontal = 20.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = state.activeToolActivity.ifBlank { state.statusNotice },
                                fontFamily = InkFonts.UiSans,
                                fontSize = 16.sp,
                                color = InkPalette.InkBlack,
                                modifier = Modifier.weight(1f)
                            )
                            if (state.activeTaskId != null) {
                                UnderlinedLink("cancel", onClick = { vm.cancelActiveTask() }, fontSizeSp = 19f)
                            } else if (state.recoverableTaskId != null) {
                                UnderlinedLink("recover reply", onClick = { vm.recoverLastFailedTask() }, fontSizeSp = 19f)
                            } else {
                                UnderlinedLink("dismiss", onClick = { vm.clearStatusNotice(state.statusNotice) }, fontSizeSp = 19f)
                            }
                        }
                    }

                    // A notice that is not tracking a running request clears itself, so it never sits over the page.
                    LaunchedEffect(state.statusNotice, state.activeTaskId) {
                        val notice = state.statusNotice
                        if (notice.isNotBlank() && state.activeTaskId == null) {
                            kotlinx.coroutines.delay(6000L)
                            vm.clearStatusNotice(notice)
                        }
                    }

                    // Zoom tools (Sketchbook, or any zoomed page): a small bar at the bottom left, lifted
                    // above any full-width bar at the bottom (portrait replies, lasso, voice) so Move,
                    // Zoom and Fit stay visible and tappable.
                    if (showZoomBar) {
                        val zoomBarBottom = when {
                            showReplyPane && !isLandscape -> maxHeight * 0.34f + 12.dp
                            showLassoBar || showVoiceBar -> 84.dp
                            else -> 12.dp
                        }
                        Row(
                            modifier = Modifier
                                .align(Alignment.BottomStart)
                                .padding(start = 16.dp, bottom = zoomBarBottom)
                                .background(InkPalette.Paper, RoundedCornerShape(16.dp))
                                .border(1.5.dp, InkPalette.InkBlack, RoundedCornerShape(16.dp))
                                .onGloballyPositioned { coords -> updateExclude("zoom", coords.boundsInParent()) }
                                .padding(horizontal = 8.dp, vertical = 6.dp),
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            DockButton(InkIcons.OpenWith, "Move", selected = state.toolMode == ToolMode.PAN_ZOOM) { selectTool(ToolMode.PAN_ZOOM) }
                            DockButton(InkIcons.ZoomOut, "Zoom out") { inkViewRef?.zoomBy(0.8f) }
                            DockButton(InkIcons.ZoomIn, "${(viewportState.scale * 100).roundToInt()}%") { inkViewRef?.zoomBy(1.25f) }
                            if (isZoomed) DockButton(InkIcons.FitPage, "Fit") { inkViewRef?.resetZoom() }
                        }
                    }

                    // Hidden reply panel: a small tab at the bottom right brings it back.
                    if (showReplyTab) {
                        Row(
                            modifier = Modifier
                                .align(Alignment.BottomEnd)
                                .padding(end = 16.dp, bottom = 12.dp)
                                .background(InkPalette.Paper, RoundedCornerShape(24.dp))
                                .border(2.dp, InkPalette.InkBlack, RoundedCornerShape(24.dp))
                                .onGloballyPositioned { coords -> updateExclude("replyTab", coords.boundsInParent()) }
                                .clickable { replyHidden = false }
                                .defaultMinSize(minHeight = 48.dp)
                                .padding(horizontal = 18.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "show replies (${state.contentBlocks.count { it.blockType == "ai_reply" }})",
                                fontFamily = InkFonts.HandPrint,
                                fontSize = 20.sp,
                                color = InkPalette.InkBlack
                            )
                        }
                    }

                    // Reply pane overlay: side margin column in landscape, bottom sheet in portrait, or full-pane when expanded
                    if (showReplyPane) {
                        val cfg = state.config
                        val replyListState = rememberLazyListState()
                        val scope = rememberCoroutineScope()
                        val totalItems = state.contentBlocks.size + if (state.streamingReplyText.isNotBlank()) 1 else 0

                        // The reply pane shares the writing page's root view, so it stays in GU (REGAL would
                        // slow every dock tap); fast mode while scrolling, a clean repaint on settle.
                        DisposableEffect(Unit) {
                            onDispose { BooxEpdController.endFast("replies") }
                        }
                        LaunchedEffect(replyListState.isScrollInProgress, inkViewRef) {
                            if (replyListState.isScrollInProgress) BooxEpdController.beginFast("replies") else BooxEpdController.endFast("replies")
                            if (!replyListState.isScrollInProgress) {
                                BooxEpdController.setPartialDrawingMode(rootView)
                                inkViewRef?.let { BooxEpdController.setPartialDrawingMode(it) }
                            }
                        }

                        // Auto-follow new replies/stream chunks if user is near the bottom
                        LaunchedEffect(totalItems, state.streamingReplyText.length) {
                            if (totalItems > 0) {
                                val lastVisible = replyListState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
                                if (lastVisible >= (totalItems - 2).coerceAtLeast(0)) {
                                    replyListState.scrollToItem(totalItems - 1)
                                }
                            }
                        }

                        val paneModifier = when {
                            replyExpanded -> Modifier
                                .fillMaxSize()
                                .background(InkPalette.Paper)
                            isLandscape -> Modifier
                                .align(Alignment.CenterEnd)
                                .fillMaxHeight()
                                .fillMaxWidth(0.32f)
                                .background(InkPalette.Paper)
                                .border(1.dp, InkPalette.InkBlack)
                            else -> Modifier
                                .align(Alignment.BottomCenter)
                                .fillMaxWidth()
                                .fillMaxHeight(0.34f)
                                .background(InkPalette.Paper)
                                .border(1.dp, InkPalette.InkBlack)
                        }

                        Column(
                            modifier = paneModifier.onGloballyPositioned { coords ->
                                updateExclude("replies", coords.boundsInParent())
                            }
                        ) {
                            // Reply pane header with expand/collapse and jump-to-latest
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(InkPalette.Paper)
                                    .padding(horizontal = 16.dp, vertical = 2.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = if (state.streamingReplyText.isNotBlank()) "replying…" else "replies (${state.contentBlocks.count { it.blockType == "ai_reply" }})",
                                    fontFamily = InkFonts.UiSans,
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = InkPalette.InkBlack
                                )
                                Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
                                    if (totalItems > 1) {
                                        UnderlinedLink(
                                            "latest",
                                            onClick = { scope.launch { replyListState.scrollToItem(totalItems - 1) } },
                                            fontSizeSp = 19f
                                        )
                                    }
                                    UnderlinedLink(
                                        if (replyExpanded) "smaller" else "full page",
                                        onClick = { replyExpanded = !replyExpanded },
                                        fontSizeSp = 19f
                                    )
                                    UnderlinedLink(
                                        "hide",
                                        onClick = {
                                            replyExpanded = false
                                            replyHidden = true
                                        },
                                        fontSizeSp = 19f
                                    )
                                }
                            }
                            HorizontalDivider(thickness = 1.5.dp, color = InkPalette.InkBlack)

                            LazyColumn(
                                state = replyListState,
                                userScrollEnabled = !isStylusHovering,
                                modifier = Modifier.fillMaxSize().padding(horizontal = 20.dp, vertical = 8.dp)
                            ) {
                                items(state.contentBlocks, key = { it.id }) { block ->
                                    when (block.blockType) {
                                        "ai_reply" -> HandwrittenReplyBlock(
                                            text = block.textContent,
                                            styleMode = cfg?.handwritingStyle ?: "cursive",
                                            fontSizeSp = cfg?.fontSizeSp ?: 22f,
                                            lineSpacingMult = cfg?.lineSpacingMult ?: 1.38f,
                                            replyInkColor = cfg?.replyInkColor ?: "black",
                                            isSpeaking = speechState.replyId == block.id,
                                            onSpeakToggle = {
                                                if (speechState.replyId == block.id) vm.replySpeech.stop()
                                                else vm.replySpeech.speak(block.id, block.textContent)
                                            },
                                            onQuickAction = { act, excerpt -> vm.sendQuickAction(act, excerpt) }
                                        )
                                        "user_prompt", "voice_transcript" -> Text(
                                            text = block.textContent,
                                            fontFamily = InkFonts.HandPrint,
                                            fontSize = 19.sp,
                                            color = InkPalette.InkBlack,
                                            modifier = Modifier.padding(vertical = 3.dp)
                                        )
                                        "tool_activity" -> Text(
                                            text = "tool · ${block.textContent}",
                                            fontFamily = FontFamily.Monospace,
                                            fontSize = 11.sp,
                                            color = InkPalette.InkMuted
                                        )
                                        "image", "pdf_page" -> {
                                            val imgFile = block.assetPath?.let { File(context.filesDir, it) }
                                            Column(modifier = Modifier.padding(vertical = 6.dp)) {
                                                Text(block.textContent, fontFamily = InkFonts.UiSans, fontSize = 13.sp, color = InkPalette.InkMuted)
                                                if (imgFile != null) {
                                                    AsyncSampledImage(
                                                        file = imgFile,
                                                        contentDescription = block.textContent,
                                                        modifier = Modifier.fillMaxWidth().heightIn(max = 220.dp)
                                                    )
                                                }
                                                if (state.activePage?.isPrivate != true) {
                                                    Spacer(Modifier.height(4.dp))
                                                    UnderlinedLink("Ask about this", onClick = { vm.selectAttachmentForQuestion(block) }, fontSizeSp = 14f)
                                                }
                                            }
                                        }
                                        "text_file" -> {
                                            Column(modifier = Modifier.padding(vertical = 6.dp)) {
                                                Text(
                                                    block.textContent.take(320),
                                                    fontFamily = FontFamily.Monospace,
                                                    fontSize = 12.sp,
                                                    color = InkPalette.InkSecondary
                                                )
                                                if (state.activePage?.isPrivate != true) {
                                                    Spacer(Modifier.height(4.dp))
                                                    UnderlinedLink("Ask about this", onClick = { vm.selectAttachmentForQuestion(block) }, fontSizeSp = 14f)
                                                }
                                            }
                                        }
                                        "html_artifact" -> ArtifactSandboxView(block.textContent, "Interactive HTML artifact")
                                        else -> Text(block.textContent, fontFamily = InkFonts.UiSans, fontSize = 13.sp, color = InkPalette.InkSecondary)
                                    }
                                }
                                if (state.streamingReplyText.isNotBlank()) {
                                    // Key matches the saved ContentBlockEntity id (= activeTaskId) for zero reflow on Done
                                    item(key = state.activeTaskId ?: "streaming") {
                                        HandwrittenReplyBlock(
                                            text = state.streamingReplyText,
                                            styleMode = cfg?.handwritingStyle ?: "cursive",
                                            fontSizeSp = cfg?.fontSizeSp ?: 22f,
                                            lineSpacingMult = cfg?.lineSpacingMult ?: 1.38f,
                                            replyInkColor = cfg?.replyInkColor ?: "black"
                                        )
                                    }
                                }
                            }
                        }
                    }

                    // Lasso selection bar overlay
                    if (showLassoBar) {
                        Row(
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .fillMaxWidth()
                                .background(InkPalette.PaperElevated)
                                .border(1.dp, InkPalette.InkBlack)
                                .onGloballyPositioned { coords -> updateExclude("lasso", coords.boundsInParent()) }
                                .padding(horizontal = 20.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                "${state.selectedStrokesForAction.size} selected · drag to move",
                                fontFamily = InkFonts.UiSans,
                                fontSize = 14.sp,
                                color = InkPalette.InkBlack
                            )
                            Spacer(Modifier.weight(1f))
                            UnderlinedLink("ask", onClick = { vm.recognizeInkForReview(state.selectedStrokesForAction) }, fontSizeSp = 16f)
                            Spacer(Modifier.width(14.dp))
                            UnderlinedLink("erase", onClick = {
                                vm.onStrokesErased(state.selectedStrokesForAction)
                                vm.clearLassoSelection()
                                inkViewRef?.clearSelection()
                            }, fontSizeSp = 16f)
                            Spacer(Modifier.width(14.dp))
                            UnderlinedLink("dismiss", onClick = {
                                vm.clearLassoSelection()
                                inkViewRef?.clearSelection()
                            }, fontSizeSp = 15f)
                        }
                    }

                    // Voice capture bar overlay
                    if (showVoiceBar) {
                        Row(
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .fillMaxWidth()
                                .background(InkPalette.PaperElevated)
                                .border(1.2.dp, InkPalette.InkBlack)
                                .onGloballyPositioned { coords -> updateExclude("voice", coords.boundsInParent()) }
                                .padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = when {
                                    voiceState.error != null -> "Voice: ${voiceState.error}"
                                    voiceState.isListening -> "Listening: ${voiceState.partialTranscript.ifBlank { "…" }}"
                                    else -> voiceState.finalTranscript
                                },
                                fontFamily = InkFonts.HandPrint,
                                fontSize = 19.sp,
                                modifier = Modifier.weight(1f)
                            )
                            if (voiceState.isListening) {
                                UnderlinedLink("stop", onClick = { vm.voiceController.stopListening() })
                            } else if (voiceState.finalTranscript.isNotBlank()) {
                                UnderlinedLink("send", onClick = { vm.keepVoiceTranscript(voiceState.finalTranscript, submitToAi = true) })
                                Spacer(Modifier.width(12.dp))
                                UnderlinedLink("keep", onClick = { vm.keepVoiceTranscript(voiceState.finalTranscript, submitToAi = false) })
                                Spacer(Modifier.width(12.dp))
                                UnderlinedLink("discard", onClick = { vm.voiceController.discardTranscript() })
                            } else {
                                UnderlinedLink("close", onClick = { vm.voiceController.discardTranscript() })
                            }
                        }
                    }

                    // Inspect & Correct Transcript modal strip overlay
                    if (state.showTranscriptBar) {
                        Column(
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .fillMaxWidth()
                                .background(InkPalette.PaperElevated)
                                .border(1.4.dp, InkPalette.InkBlack)
                                .onGloballyPositioned { coords -> updateExclude("transcript", coords.boundsInParent()) }
                                .padding(14.dp)
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    state.recognitionStatus.ifBlank { "Inspect or edit before sending" },
                                    fontFamily = InkFonts.UiSans,
                                    fontSize = 13.sp,
                                    color = InkPalette.InkSecondary,
                                    modifier = Modifier.weight(1f)
                                )
                                Box(
                                    modifier = Modifier.size(44.dp).clickable { vm.dismissTranscriptBar() },
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(InkIcons.Close, contentDescription = "Close", tint = InkPalette.InkBlack)
                                }
                            }
                            if (state.selectedAttachment != null || state.awaitingPhotoSendConfirm) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(bottom = 8.dp)
                                        .background(InkPalette.Paper, RoundedCornerShape(6.dp))
                                        .border(1.dp, InkPalette.Hairline, RoundedCornerShape(6.dp))
                                        .padding(horizontal = 10.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    val attachment = state.selectedAttachment
                                    val badgeLabel = when {
                                        state.awaitingPhotoSendConfirm && attachment != null ->
                                            "Confirm image send: ${attachment.textContent.lineSequence().firstOrNull()?.take(42) ?: "attachment"}"
                                        state.awaitingPhotoSendConfirm -> "Confirm sending sketch image to AI"
                                        else -> "Attached: ${attachment?.textContent?.lineSequence()?.firstOrNull()?.take(48) ?: attachment?.blockType.orEmpty()}"
                                    }
                                    Text(
                                        badgeLabel,
                                        fontFamily = InkFonts.UiSans,
                                        fontSize = 12.sp,
                                        color = InkPalette.InkBlack,
                                        modifier = Modifier.weight(1f)
                                    )
                                    UnderlinedLink("remove", onClick = { vm.clearSelectedAttachment() }, fontSizeSp = 13f)
                                }
                            }
                            OutlinedTextField(
                                value = state.pendingTranscript,
                                onValueChange = { vm.updatePendingTranscript(it) },
                                placeholder = { Text("Recognized handwriting or typed prompt…") },
                                modifier = Modifier.fillMaxWidth()
                            )
                            Spacer(Modifier.height(8.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                OutlinedButton(onClick = { vm.submitPromptToAi(confirmPhotoSend = true) }) {
                                    Text(if (state.awaitingPhotoSendConfirm) "Confirm & Send" else "Send", color = InkPalette.InkBlack)
                                }
                                if (state.activeKind == NotebookKind.SKETCHBOOK) {
                                    OutlinedButton(onClick = {
                                        vm.submitPromptToAi(
                                            attachedBitmap = inkViewRef?.renderFullPageBitmap(),
                                            confirmPhotoSend = true
                                        )
                                    }) { Text("Interpret Sketch", color = InkPalette.InkBlack) }
                                    OutlinedButton(onClick = {
                                        vm.generateSketchVersion(state.pendingTranscript.ifBlank { "Clean ink illustration of this sketch" })
                                        vm.dismissTranscriptBar()
                                    }) { Text("Generate Art", color = InkPalette.InkBlack) }
                                }
                            }
                        }
                    }

                    // Overflow paper menu (Paper template, bookmark, privacy, settings). Refresh lives in the dock.
                    if (showPaperMenu) {
                        Column(
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .padding(top = 6.dp, end = 16.dp)
                                .width(230.dp)
                                .background(InkPalette.Paper, RoundedCornerShape(8.dp))
                                .border(1.4.dp, InkPalette.InkBlack, RoundedCornerShape(8.dp))
                                .padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text("Paper", fontFamily = InkFonts.UiSans, fontSize = 12.sp, fontWeight = FontWeight.Bold, color = InkPalette.InkMuted)
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                                val currentTpl = state.config?.paperTemplate ?: "lined"
                                listOf("lined", "blank", "grid", "dot").forEach { tpl ->
                                    val selected = currentTpl == tpl
                                    Box(
                                        modifier = Modifier
                                            .weight(1f)
                                            .defaultMinSize(minHeight = 36.dp)
                                            .background(if (selected) InkPalette.InkBlack else InkPalette.Paper, RoundedCornerShape(4.dp))
                                            .border(1.dp, InkPalette.InkBlack, RoundedCornerShape(4.dp))
                                            .clickable {
                                                val cfg = state.config ?: app.settingsStore.load()
                                                vm.saveSettings(cfg.copy(paperTemplate = tpl))
                                                showPaperMenu = false
                                            },
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text(
                                            tpl,
                                            fontFamily = InkFonts.UiSans,
                                            fontSize = 11.sp,
                                            color = if (selected) InkPalette.Paper else InkPalette.InkBlack
                                        )
                                    }
                                }
                            }
                            HorizontalDivider(thickness = 0.5.dp, color = InkPalette.Hairline)
                            PaperMenuItem(if (state.activePage?.isBookmarked == true) "Remove bookmark" else "Bookmark page") {
                                vm.toggleBookmark()
                                showPaperMenu = false
                            }
                            PaperMenuItem(if (state.activePage?.isPrivate == true) "Clear private flag" else "Mark page private") {
                                vm.togglePrivatePage()
                                showPaperMenu = false
                            }
                            PaperMenuItem("AI model: $aiModelLabel") {
                                // Opened in the same frame the menu closes, so hardware ink stays paused.
                                showPaperMenu = false
                                showModelSwitcher = true
                            }
                            PaperMenuItem("Settings") {
                                showPaperMenu = false
                                route = InkRoute.SETTINGS
                            }
                        }
                    }

                    if (showModelSwitcher) {
                        modelSwitcherPanel(
                            { showModelSwitcher = false },
                            { openAiSettingsFrom(InkRoute.PAPER) },
                            Modifier.align(Alignment.TopEnd).padding(top = 6.dp, end = 16.dp)
                        )
                    }
                }

                HorizontalDivider(thickness = 0.5.dp, color = InkPalette.Hairline)

                // Dock: tools | ink colour and width | undo, redo | page navigation | Send.
                // Every control has a label, and disabled controls stay visible.
                val defaultInk = InkPalette.colorsFor(activePaperColorMode).inkBlackArgb
                val effectivePenColor = state.penColor ?: defaultInk
                val inkTool = state.toolMode.isInk

                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                        DockButton(InkIcons.Create, "Pen", selected = state.toolMode == ToolMode.BALLPOINT) { selectTool(ToolMode.BALLPOINT) }
                        DockButton(InkIcons.Pencil, "Pencil", selected = state.toolMode == ToolMode.PENCIL) { selectTool(ToolMode.PENCIL) }
                        DockButton(InkIcons.Eraser, "Eraser", selected = state.toolMode == ToolMode.ERASER) { selectTool(ToolMode.ERASER) }
                        DockButton(InkIcons.Lasso, "Select", selected = state.toolMode == ToolMode.LASSO) { selectTool(ToolMode.LASSO) }
                    }

                    // Ink colour and width are always visible; choosing one also picks the pen.
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                        listOf(
                            "Black" to 0xFF000000.toInt(),
                            // Fully saturated: Kaleido 3's colour filter mutes colour a lot, so dark or
                            // dusty tones look grey on the panel.
                            "Blue" to 0xFF0046FF.toInt(),
                            "Red" to 0xFFE0001B.toInt(),
                            "Green" to 0xFF00A040.toInt(),
                        ).forEach { (name, argb) ->
                            val isDefault = argb == 0xFF000000.toInt()
                            InkColorDot(
                                color = Color(argb),
                                label = name,
                                selected = inkTool && (effectivePenColor == argb || (isDefault && state.penColor == null)),
                            ) {
                                vm.setPenColor(if (isDefault) null else argb)
                                if (!inkTool) selectTool(ToolMode.BALLPOINT)
                            }
                        }
                        Spacer(Modifier.width(8.dp))
                        listOf("Fine" to 2.4f, "Medium" to 3.4f, "Bold" to 5.0f).forEach { (name, widthPx) ->
                            InkWidthDot(
                                widthDp = when (name) { "Fine" -> 3.dp; "Medium" -> 6.dp; else -> 10.dp },
                                label = name,
                                selected = inkTool && kotlin.math.abs(state.strokeWidth - widthPx) < 0.45f,
                            ) {
                                vm.setStrokeWidth(widthPx)
                                if (!inkTool) selectTool(ToolMode.BALLPOINT)
                            }
                        }
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                        DockButton(InkIcons.Undo, "Undo", enabled = state.canUndo) { vm.undo() }
                        DockButton(InkIcons.Redo, "Redo", enabled = state.canRedo) { vm.redo() }
                        // E-ink: one tap clears ghosting with a full flash. Always visible.
                        DockButton(InkIcons.Refresh, "Refresh") { inkViewRef?.quickRefresh() ?: BooxEpdController.userFullRefresh(rootView) }
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                        val isSending = state.activeTaskId != null
                        Row(
                            modifier = Modifier
                                .height(52.dp)
                                .background(InkPalette.InkBlack, RoundedCornerShape(26.dp))
                                .clickable {
                                    if (isSending) vm.cancelActiveTask()
                                    else vm.sendHandwritingDirectly(
                                        attachedBitmap = if (state.activeKind == NotebookKind.SKETCHBOOK) inkViewRef?.renderFullPageBitmap() else null
                                    )
                                }
                                .padding(horizontal = 22.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = if (isSending) "Stop" else "Ask Ink",
                                fontFamily = InkFonts.UiSans,
                                fontSize = 17.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = InkPalette.Paper
                            )
                            Icon(
                                imageVector = if (isSending) InkIcons.Stop else InkIcons.Send,
                                contentDescription = null,
                                tint = InkPalette.Paper,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                }
            }
        }
    }
    }
}

private const val TEXT_SCREEN_FONT_SCALE = 1.4f

/** Big round dock control with its name underneath. Filled black = active tool; faded = unavailable. */
@Composable
private fun DockButton(
    icon: ImageVector,
    label: String,
    selected: Boolean = false,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    val ink = if (enabled) InkPalette.InkBlack else InkPalette.InkMuted
    Column(
        modifier = Modifier
            .defaultMinSize(minWidth = 56.dp)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(vertical = 2.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(
            modifier = Modifier
                .size(48.dp)
                .clip(CircleShape)
                .background(if (selected) InkPalette.InkBlack else InkPalette.Paper)
                .border(if (enabled) 2.dp else 1.5.dp, ink, CircleShape),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = if (selected) InkPalette.Paper else ink,
                modifier = Modifier.size(24.dp)
            )
        }
        Text(
            text = label,
            fontFamily = InkFonts.UiSans,
            fontSize = 13.sp,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
            color = ink,
            maxLines = 1
        )
    }
}

/** Pen colour choice: a filled circle, ringed in black when it is the current ink. */
@Composable
private fun InkColorDot(color: Color, label: String, selected: Boolean, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .size(48.dp)
            .clickable(onClickLabel = label, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .size(40.dp)
                .clip(CircleShape)
                .border(if (selected) 3.dp else 0.dp, if (selected) InkPalette.InkBlack else Color.Transparent, CircleShape)
                .padding(if (selected) 6.dp else 6.dp)
                .clip(CircleShape)
                .background(color)
        )
    }
}

/** Pen width choice drawn as a dot of that thickness, ringed in black when current. */
@Composable
private fun InkWidthDot(widthDp: androidx.compose.ui.unit.Dp, label: String, selected: Boolean, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .size(48.dp)
            .clickable(onClickLabel = label, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .size(40.dp)
                .border(if (selected) 3.dp else 1.5.dp, if (selected) InkPalette.InkBlack else InkPalette.InkMuted, CircleShape),
            contentAlignment = Alignment.Center
        ) {
            Box(Modifier.size(widthDp + 4.dp).clip(CircleShape).background(InkPalette.InkBlack))
        }
    }
}

@Composable
private fun PaperHeaderIcon(
    icon: ImageVector,
    contentDescription: String,
    active: Boolean = false,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .size(48.dp)
            .clip(CircleShape)
            .background(if (active) InkPalette.InkBlack else InkPalette.Paper)
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = when {
                active -> InkPalette.Paper
                enabled -> InkPalette.InkBlack
                else -> InkPalette.Hairline
            },
            modifier = Modifier.size(24.dp)
        )
    }
}

@Composable
private fun PaperMenuItem(label: String, onClick: () -> Unit) {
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

/**
 * Decodes imported photos/PDF pages off the main thread with inSampleSize downsampling
 * so large images never cause main-thread jank or OOM on the BOOX.
 */
@Composable
private fun AsyncSampledImage(
    file: File,
    contentDescription: String,
    modifier: Modifier = Modifier,
) {
    val imageBitmap by produceState<ImageBitmap?>(initialValue = null, key1 = file.absolutePath) {
        value = withContext(Dispatchers.IO) {
            if (!file.exists()) return@withContext null
            runCatching {
                val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(file.absolutePath, opts)
                val maxTarget = 1024
                var sample = 1
                while (opts.outWidth / sample > maxTarget || opts.outHeight / sample > maxTarget) {
                    sample *= 2
                }
                val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sample }
                BitmapFactory.decodeFile(file.absolutePath, decodeOpts)?.asImageBitmap()
            }.getOrNull()
        }
    }
    val bmp = imageBitmap
    if (bmp != null) {
        Image(bitmap = bmp, contentDescription = contentDescription, modifier = modifier)
    }
}
