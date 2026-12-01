package com.neonboox.ink.ui

import android.graphics.Bitmap
import android.net.Uri
import android.util.Base64
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.neonboox.ink.InkApplication
import com.neonboox.ink.ai.AiRouting
import com.neonboox.ink.ai.CancellableRequest
import com.neonboox.ink.ai.EInkStreamBuffer
import com.neonboox.ink.ai.Fetched
import com.neonboox.ink.ai.GatewayConfig
import com.neonboox.ink.ai.GatewayHealth
import com.neonboox.ink.ai.ModelChoice
import com.neonboox.ink.ai.ModelSwitcher
import com.neonboox.ink.ai.ReplySpeech
import com.neonboox.ink.ai.StreamEvent
import com.neonboox.ink.ai.VoiceController
import com.neonboox.ink.data.AgentTaskEntity
import com.neonboox.ink.data.ContentBlockEntity
import com.neonboox.ink.data.InkwellMemoryEntity
import com.neonboox.ink.data.NotebookEntity
import com.neonboox.ink.data.NotebookKind
import com.neonboox.ink.data.PageEntity
import com.neonboox.ink.data.ReminderEntity
import com.neonboox.ink.data.SaveState
import com.neonboox.ink.ink.StrokeCommand
import com.neonboox.ink.ink.ToolMode
import com.neonboox.ink.ink.UndoRedoStack
import com.neonboox.ink.ink.VectorStroke
import com.neonboox.ink.reminders.ParsedReminder
import com.neonboox.ink.reminders.ReminderParser
import com.neonboox.ink.reminders.ReminderScheduler
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

data class SentAuditEntry(
    val timeLabel: String,
    val provider: String,
    val detail: String,
)

/** What the one-tap model switcher shows: its rows, and whether the Mac is still being asked. */
data class ModelSwitcherUi(
    val entries: List<ModelChoice> = emptyList(),
    val checking: Boolean = false,
)

data class InkUiState(
    val activeKind: NotebookKind = NotebookKind.NOTEBOOK,
    val activeNotebook: NotebookEntity? = null,
    val activePage: PageEntity? = null,
    /** Page a turn is heading to while it loads; display only (activePage and loadedStrokes change together). */
    val pendingPageId: String? = null,
    val allNotebooks: List<NotebookEntity> = emptyList(),
    val notebookPageCounts: Map<String, Int> = emptyMap(),
    val pagesInNotebook: List<PageEntity> = emptyList(),
    val loadedStrokes: List<VectorStroke> = emptyList(),
    val contentBlocks: List<ContentBlockEntity> = emptyList(),
    val toolMode: ToolMode = ToolMode.DEFAULT_PEN,
    val strokeWidth: Float = 3.2f,
    val penColor: Int? = null,
    val allowFingerDrawing: Boolean = false,
    val pendingTranscript: String = "",
    val showTranscriptBar: Boolean = false,
    val recognitionStatus: String = "",
    val selectedAttachment: ContentBlockEntity? = null,
    val awaitingPhotoSendConfirm: Boolean = false,
    val streamingReplyText: String = "",
    val activeTaskId: String? = null,
    val recoverableTaskId: String? = null,
    val activeToolActivity: String = "",
    val statusNotice: String = "",
    val config: GatewayConfig? = null,
    val gatewayHealth: GatewayHealth = GatewayHealth(false),
    /** True while the connection check for the current settings is running. */
    val healthChecking: Boolean = false,
    val modelSwitcher: ModelSwitcherUi = ModelSwitcherUi(),
    val saveState: SaveState = SaveState.SAVED,
    val searchResults: List<PageEntity> = emptyList(),
    val memories: List<InkwellMemoryEntity> = emptyList(),
    val reminders: List<ReminderEntity> = emptyList(),
    val recentTasks: List<AgentTaskEntity> = emptyList(),
    val auditLog: List<SentAuditEntry> = emptyList(),
    val reminderPreview: ParsedReminder? = null,
    val selectedStrokesForAction: List<VectorStroke> = emptyList(),
    val canUndo: Boolean = false,
    val canRedo: Boolean = false,
    val penPathLabel: String = "standard pen",
    val codingFiles: Map<String, String> = mapOf(
        "hello.py" to "def is_prime(n):\n    if n < 2: return False\n    for i in range(2, int(n**0.5) + 1):\n        if n % i == 0: return False\n    return True\n\nprint([n for n in range(20) if is_prime(n)])",
        "linux.sh" to "ls -la"
    ),
    val activeCodingFile: String = "hello.py",
    val codingOutput: String = "",
    val codingExplanation: String = "",
)

class InkViewModel(private val app: InkApplication) : ViewModel() {
    companion object {
        private val SEND_COMMAND_REGEX = Regex("""(?i)(?:\s|^)(send|ask!)\.?$""")
        private const val THIRTY_DAYS_MS = 30L * 24L * 60L * 60L * 1000L

        internal fun estimateMonthlySpendUsd(tasks: List<AgentTaskEntity>, nowMs: Long = System.currentTimeMillis()): Double {
            val cutoff = nowMs - THIRTY_DAYS_MS
            var input = 0L
            var output = 0L
            for (task in tasks) {
                if (task.createdAt >= cutoff) {
                    input += task.inputTokens.coerceAtLeast(0)
                    output += task.outputTokens.coerceAtLeast(0)
                }
            }
            // Conservative blended estimate ($3/1M input, $15/1M output)
            return (input * 3.0 + output * 15.0) / 1_000_000.0
        }

        fun factory(app: InkApplication): ViewModelProvider.Factory =
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T {
                    if (modelClass.isAssignableFrom(InkViewModel::class.java)) {
                        return InkViewModel(app) as T
                    }
                    throw IllegalArgumentException("Unknown ViewModel class: ${modelClass.name}")
                }
            }
    }

    private val _uiState = MutableStateFlow(InkUiState())
    val uiState: StateFlow<InkUiState> = _uiState.asStateFlow()

    val voiceController = VoiceController(app.applicationContext)
    val replySpeech = ReplySpeech(app.applicationContext)
    private val undoStack = UndoRedoStack()
    private var defaultBindings: Map<NotebookKind, Pair<NotebookEntity, PageEntity>> = emptyMap()
    private var activeRequest: CancellableRequest? = null
    private var activeStreamBuffer: EInkStreamBuffer? = null
    private var writeSendDebounceJob: Job? = null
    private var pageLoadJob: Job? = null
    private val strokeWriteMutex = Mutex()
    private val submittedStrokeIds = HashSet<String>()
    private var pendingPhotoBitmap: Bitmap? = null
    // Set from the tap that starts a send until the request is running (activeTaskId set) or abandoned.
    @Volatile private var sendStarting = false
    private val sessionStartedMs: Long = System.currentTimeMillis()

    init {
        viewModelScope.launch {
            val loadedCfg = withContext(Dispatchers.IO) { app.settingsStore.load() }
            _uiState.update { it.copy(config = loadedCfg) }
            defaultBindings = app.repository.ensureDefaultNotebooks()
            val (nb, page) = defaultBindings[NotebookKind.NOTEBOOK] ?: return@launch
            openPage(nb, page)
            refreshGatewayHealth()
        }
        viewModelScope.launch {
            app.repository.observeNotebooks().collect { nbs ->
                val counts = app.repository.getPageCountsByNotebook()
                _uiState.update { it.copy(allNotebooks = nbs, notebookPageCounts = counts) }
            }
        }
        viewModelScope.launch {
            app.repository.saveState.collect { st -> _uiState.update { it.copy(saveState = st) } }
        }
        viewModelScope.launch {
            app.repository.observeMemories().collect { mems -> _uiState.update { it.copy(memories = mems) } }
        }
        viewModelScope.launch {
            app.repository.observeReminders().collect { rems -> _uiState.update { it.copy(reminders = rems) } }
        }
        viewModelScope.launch {
            app.repository.observeAgentTasks().collect { tasks ->
                val fmt = SimpleDateFormat("HH:mm", Locale.getDefault())
                val audit = tasks.take(15).map { t ->
                    SentAuditEntry(
                        timeLabel = fmt.format(Date(t.createdAt)),
                        provider = t.provider.replaceFirstChar { it.uppercase() },
                        detail = if (t.prompt.length > 32) "${t.prompt.take(32)}…" else t.prompt.ifBlank { "1 note" }
                    )
                }
                _uiState.update { it.copy(recentTasks = tasks, auditLog = audit) }
            }
        }
    }

    fun switchMode(kind: NotebookKind) {
        viewModelScope.launch {
            val pair = defaultBindings[kind] ?: app.repository.ensureDefaultNotebooks()[kind] ?: return@launch
            val pages = app.repository.getPages(pair.first.id)
            val targetPage = pages.lastOrNull() ?: pair.second
            _uiState.update { it.copy(activeKind = kind) }
            openPage(pair.first, targetPage)
        }
    }

    fun openNotebook(notebook: NotebookEntity) {
        viewModelScope.launch {
            val pages = app.repository.getPages(notebook.id)
            val target = pages.lastOrNull() ?: app.repository.createPage(notebook.id)
            openPage(notebook, target)
        }
    }

    fun createCustomNotebook(title: String, kind: NotebookKind = NotebookKind.NOTEBOOK) {
        if (title.isBlank()) return
        viewModelScope.launch {
            val (nb, page) = app.repository.createNotebook(title.trim(), kind)
            openPage(nb, page)
        }
    }

    fun openPage(notebook: NotebookEntity, page: PageEntity) {
        pageLoadJob?.cancel()
        pageLoadJob = viewModelScope.launch {
            // Wait for any in-flight stroke persistence before loading target page
            strokeWriteMutex.withLock {}
            undoStack.clear()
            submittedStrokeIds.clear()
            clearPendingPhotoBitmap()
            val pages = app.repository.getPages(notebook.id)
            val strokes = app.repository.loadStrokes(page.id)
            val blocks = app.repository.getBlocks(page.id)
            val kind = runCatching { NotebookKind.valueOf(notebook.kind) }.getOrDefault(NotebookKind.NOTEBOOK)
            _uiState.update {
                it.copy(
                    activeKind = kind,
                    activeNotebook = notebook,
                    activePage = page,
                    pendingPageId = null,
                    pagesInNotebook = pages,
                    loadedStrokes = strokes,
                    contentBlocks = blocks,
                    selectedStrokesForAction = emptyList(),
                    selectedAttachment = null,
                    awaitingPhotoSendConfirm = false,
                    // Text read from the previous page never follows you to this one (it may be private).
                    pendingTranscript = "",
                    showTranscriptBar = false,
                    recoverableTaskId = null,
                    canUndo = false,
                    canRedo = false
                )
            }
        }
    }

    fun createNewPage() {
        val nb = _uiState.value.activeNotebook ?: return
        viewModelScope.launch {
            val page = app.repository.createPage(nb.id)
            openPage(nb, page)
        }
    }

    fun navigatePageDelta(delta: Int) {
        val state = _uiState.value
        val nb = state.activeNotebook ?: return
        val pages = state.pagesInNotebook
        // Count from the page already being turned to, so rapid taps accumulate.
        val idx = pages.indexOfFirst { it.id == (state.pendingPageId ?: state.activePage?.id) }
        val nextIdx = (idx + delta).coerceIn(0, (pages.size - 1).coerceAtLeast(0))
        if (nextIdx in pages.indices && nextIdx != idx) {
            _uiState.update { it.copy(pendingPageId = pages[nextIdx].id) }
            openPage(nb, pages[nextIdx])
        }
    }

    fun setToolMode(mode: ToolMode) = _uiState.update { it.copy(toolMode = mode) }
    fun setStrokeWidth(width: Float) = _uiState.update { it.copy(strokeWidth = width) }
    fun setPenColor(colorArgb: Int?) = _uiState.update { it.copy(penColor = colorArgb) }
    fun toggleFingerDrawing() = _uiState.update { it.copy(allowFingerDrawing = !it.allowFingerDrawing) }
    fun updatePenPathLabel(label: String) = _uiState.update { it.copy(penPathLabel = label) }

    private fun clearPendingPhotoBitmap() {
        val old = pendingPhotoBitmap
        pendingPhotoBitmap = null
        if (old != null && !old.isRecycled) old.recycle()
    }

    fun selectAttachmentForQuestion(block: ContentBlockEntity) {
        val state = _uiState.value
        val cfg = state.config ?: app.settingsStore.load()
        if (state.activePage?.isPrivate == true || (state.activeNotebook?.kind == "INKWELL" && cfg.inkwellNeverSent)) {
            _uiState.update { it.copy(pendingTranscript = "", statusNotice = "Blocked by Privacy settings (Inkwell/Page is local-only).") }
            return
        }
        val label = block.textContent.lineSequence().firstOrNull()?.take(48)?.ifBlank { block.blockType } ?: block.blockType
        _uiState.update {
            it.copy(
                selectedAttachment = block,
                awaitingPhotoSendConfirm = false,
                showTranscriptBar = true,
                recognitionStatus = "Asking about: $label — type a question or tap Send for a summary."
            )
        }
    }

    fun clearSelectedAttachment() {
        clearPendingPhotoBitmap()
        _uiState.update { it.copy(selectedAttachment = null, awaitingPhotoSendConfirm = false) }
    }

    fun cyclePaperTemplate() {
        val cfg = _uiState.value.config ?: app.settingsStore.load()
        val order = listOf("lined", "blank", "grid", "dot")
        val next = order[(order.indexOf(cfg.paperTemplate) + 1) % order.size]
        saveSettings(cfg.copy(paperTemplate = next))
    }

    fun toggleBookmark() {
        val page = _uiState.value.activePage ?: return
        val updated = page.copy(isBookmarked = !page.isBookmarked)
        viewModelScope.launch {
            app.repository.setPageBookmarked(page.id, updated.isBookmarked)
            _uiState.update { it.copy(activePage = updated) }
        }
    }

    fun togglePrivatePage() {
        val page = _uiState.value.activePage ?: return
        val updated = page.copy(isPrivate = !page.isPrivate)
        viewModelScope.launch {
            app.repository.setPagePrivate(page.id, updated.isPrivate)
            _uiState.update {
                it.copy(
                    activePage = updated,
                    statusNotice = if (updated.isPrivate) "Page marked Private (never sent to AI)." else "Page privacy cleared."
                )
            }
        }
    }

    fun onStrokeCommitted(stroke: VectorStroke) {
        undoStack.record(StrokeCommand.Add(stroke))
        _uiState.update {
            it.copy(
                loadedStrokes = it.loadedStrokes + stroke,
                canUndo = undoStack.canUndo(),
                canRedo = undoStack.canRedo()
            )
        }
        viewModelScope.launch(Dispatchers.IO) {
            strokeWriteMutex.withLock {
                app.repository.saveStrokes(listOf(stroke))
            }
        }

        // Frictionless "write send" auto-detection: after a 1.3s pause, check if the user wrote "send" at the end
        val cfg = _uiState.value.config ?: app.settingsStore.load()
        if (cfg.writeSendAutoSubmit && _uiState.value.activeTaskId == null) {
            writeSendDebounceJob?.cancel()
            writeSendDebounceJob = viewModelScope.launch {
                delay(1300L)
                checkForHandwrittenSendCommand()
            }
        }
    }

    private suspend fun checkForHandwrittenSendCommand() {
        val unsubmitted = _uiState.value.loadedStrokes.filterNot { it.id in submittedStrokeIds }
        if (unsubmitted.size < 2) return
        val result = app.digitalInkEngine.recognize(unsubmitted)
        val recognized = result.getOrNull()?.firstOrNull()?.trim() ?: return
        if (SEND_COMMAND_REGEX.containsMatchIn(recognized)) {
            val cleanedPrompt = recognized.replace(SEND_COMMAND_REGEX, "").trim()
            if (cleanedPrompt.isNotBlank()) {
                unsubmitted.forEach { submittedStrokeIds.add(it.id) }
                _uiState.update { it.copy(pendingTranscript = cleanedPrompt, statusNotice = "Heard handwritten 'send' — asking AI…") }
                submitPromptToAi()
            }
        }
    }

    fun onStrokesErased(erased: List<VectorStroke>, gestureId: Long = 0L) {
        if (erased.isEmpty()) return
        undoStack.record(StrokeCommand.Remove(erased), mergeKey = gestureId)
        val erasedIds = erased.map { it.id }.toSet()
        _uiState.update {
            it.copy(
                loadedStrokes = it.loadedStrokes.filterNot { s -> s.id in erasedIds },
                canUndo = undoStack.canUndo(),
                canRedo = undoStack.canRedo()
            )
        }
        viewModelScope.launch(Dispatchers.IO) {
            strokeWriteMutex.withLock {
                app.repository.deleteStrokes(erasedIds.toList())
            }
        }
    }

    fun onLassoMoved(movedIds: Set<String>, dx: Float, dy: Float) {
        if (movedIds.isEmpty()) return
        val current = _uiState.value.loadedStrokes
        val before = current.filter { it.id in movedIds }
        if (before.isEmpty()) {
            clearLassoSelection()
            return
        }
        val after = before.map { stroke ->
            stroke.copy(
                points = stroke.points.map { pt ->
                    pt.copy(x = pt.x + dx, y = pt.y + dy)
                }
            )
        }
        val afterById = after.associateBy { it.id }
        undoStack.record(StrokeCommand.Move(before, after))
        _uiState.update { state ->
            state.copy(
                loadedStrokes = state.loadedStrokes.map { s -> afterById[s.id] ?: s },
                selectedStrokesForAction = emptyList(),
                canUndo = undoStack.canUndo(),
                canRedo = undoStack.canRedo()
            )
        }
        viewModelScope.launch(Dispatchers.IO) {
            strokeWriteMutex.withLock {
                app.repository.saveStrokes(after)
            }
        }
    }

    fun undo() {
        val cmd = undoStack.popUndo() ?: return
        viewModelScope.launch {
            strokeWriteMutex.withLock {
                when (cmd) {
                    is StrokeCommand.Add -> {
                        app.repository.deleteStrokes(listOf(cmd.stroke.id))
                        _uiState.update { it.copy(loadedStrokes = it.loadedStrokes.filterNot { s -> s.id == cmd.stroke.id }, canUndo = undoStack.canUndo(), canRedo = undoStack.canRedo()) }
                    }
                    is StrokeCommand.Remove -> {
                        app.repository.saveStrokes(cmd.strokes)
                        _uiState.update { it.copy(loadedStrokes = it.loadedStrokes + cmd.strokes, canUndo = undoStack.canUndo(), canRedo = undoStack.canRedo()) }
                    }
                    is StrokeCommand.Move -> {
                        val beforeById = cmd.before.associateBy { it.id }
                        app.repository.saveStrokes(cmd.before)
                        _uiState.update { it.copy(loadedStrokes = it.loadedStrokes.map { s -> beforeById[s.id] ?: s }, canUndo = undoStack.canUndo(), canRedo = undoStack.canRedo()) }
                    }
                }
            }
        }
    }

    fun redo() {
        val cmd = undoStack.popRedo() ?: return
        viewModelScope.launch {
            strokeWriteMutex.withLock {
                when (cmd) {
                    is StrokeCommand.Add -> {
                        app.repository.saveStrokes(listOf(cmd.stroke))
                        _uiState.update { it.copy(loadedStrokes = it.loadedStrokes + cmd.stroke, canUndo = undoStack.canUndo(), canRedo = undoStack.canRedo()) }
                    }
                    is StrokeCommand.Remove -> {
                        val ids = cmd.strokes.map { it.id }
                        app.repository.deleteStrokes(ids)
                        _uiState.update { it.copy(loadedStrokes = it.loadedStrokes.filterNot { s -> s.id in ids.toSet() }, canUndo = undoStack.canUndo(), canRedo = undoStack.canRedo()) }
                    }
                    is StrokeCommand.Move -> {
                        val afterById = cmd.after.associateBy { it.id }
                        app.repository.saveStrokes(cmd.after)
                        _uiState.update { it.copy(loadedStrokes = it.loadedStrokes.map { s -> afterById[s.id] ?: s }, canUndo = undoStack.canUndo(), canRedo = undoStack.canRedo()) }
                    }
                }
            }
        }
    }

    fun onLassoSelected(selected: List<VectorStroke>) = _uiState.update { it.copy(selectedStrokesForAction = selected) }
    fun clearLassoSelection() = _uiState.update { it.copy(selectedStrokesForAction = emptyList()) }

    /**
     * 1-tap intentional Send: immediately recognizes unsubmitted (or lasso-selected) ink strokes
     * on-device and sends them straight to AI without an extra confirmation modal.
     * If there are no new strokes, opens the transcript bar so the user can type.
     */
    fun sendHandwritingDirectly(attachedBitmap: Bitmap? = null) {
        if (_uiState.value.activeTaskId != null) {
            cancelActiveTask()
            return
        }
        val selected = _uiState.value.selectedStrokesForAction
        val unsubmitted = if (selected.isNotEmpty()) {
            selected
        } else {
            _uiState.value.loadedStrokes.filterNot { it.id in submittedStrokeIds }
        }
        if (unsubmitted.isEmpty()) {
            _uiState.update {
                it.copy(
                    showTranscriptBar = true,
                    recognitionStatus = "Write with the pen and tap Send, or type below."
                )
            }
            return
        }
        if (sendStarting) return
        sendStarting = true
        viewModelScope.launch {
            _uiState.update { it.copy(statusNotice = "Reading handwriting…") }
            val result = try {
                app.digitalInkEngine.recognize(unsubmitted)
            } finally {
                sendStarting = false
            }
            result.onSuccess { candidates ->
                val best = candidates.firstOrNull()?.trim().orEmpty()
                if (best.isBlank()) {
                    _uiState.update {
                        it.copy(
                            showTranscriptBar = true,
                            recognitionStatus = "Could not read handwriting — edit or type below."
                        )
                    }
                } else {
                    unsubmitted.forEach { submittedStrokeIds.add(it.id) }
                    _uiState.update {
                        it.copy(
                            pendingTranscript = best,
                            selectedStrokesForAction = emptyList(),
                            statusNotice = ""
                        )
                    }
                    submitPromptToAi(attachedBitmap = attachedBitmap, overridePrompt = best)
                }
            }.onFailure { err ->
                _uiState.update {
                    it.copy(
                        showTranscriptBar = true,
                        recognitionStatus = "Recognition unavailable (${err.message}). Type below."
                    )
                }
            }
        }
    }

    fun recognizeInkForReview(strokesOverride: List<VectorStroke>? = null) {
        val strokes = strokesOverride ?: _uiState.value.selectedStrokesForAction.ifEmpty { _uiState.value.loadedStrokes }
        if (strokes.isEmpty()) {
            _uiState.update { it.copy(showTranscriptBar = true, recognitionStatus = "Write with the stylus (end with 'send') or type below.") }
            return
        }
        viewModelScope.launch {
            _uiState.update { it.copy(showTranscriptBar = true, recognitionStatus = "Recognizing handwriting on-device…") }
            val result = app.digitalInkEngine.recognize(strokes)
            result.onSuccess { candidates ->
                val best = candidates.firstOrNull().orEmpty()
                _uiState.update {
                    it.copy(
                        pendingTranscript = best,
                        recognitionStatus = if (best.isBlank()) "No text detected; edit below." else "Inspect or correct before sending."
                    )
                }
            }.onFailure { err ->
                _uiState.update { it.copy(recognitionStatus = "Recognition model unavailable (${err.message}). Edit below.") }
            }
        }
    }

    fun updatePendingTranscript(text: String) = _uiState.update { it.copy(pendingTranscript = text) }
    fun dismissTranscriptBar() {
        clearPendingPhotoBitmap()
        _uiState.update {
            it.copy(
                showTranscriptBar = false,
                recognitionStatus = "",
                selectedAttachment = null,
                awaitingPhotoSendConfirm = false
            )
        }
    }

    fun sendQuickAction(action: String, excerpt: String) {
        if (action == "save") {
            val nb = _uiState.value.activeNotebook ?: return
            val page = _uiState.value.activePage ?: return
            viewModelScope.launch {
                app.repository.upsertMemory(
                    InkwellMemoryEntity(
                        id = UUID.randomUUID().toString(),
                        summary = excerpt.take(180),
                        sourceKind = "user_statement",
                        sourcePageId = page.id,
                        sourceNotebookId = nb.id,
                        pinned = true
                    )
                )
                _uiState.update { it.copy(statusNotice = "Saved excerpt to Memory.") }
            }
            return
        }
        val prompt = when (action) {
            "explain" -> "Explain this clearly and concisely:\n$excerpt"
            "shorten" -> "Shorten this into 2 crisp sentences:\n$excerpt"
            "translate" -> "Translate this into clear natural English (or French if already English):\n$excerpt"
            else -> excerpt
        }
        _uiState.update { it.copy(pendingTranscript = prompt) }
        submitPromptToAi()
    }

    fun submitPromptToAi(
        attachedBitmap: Bitmap? = null,
        overridePrompt: String? = null,
        confirmPhotoSend: Boolean = false,
    ) {
        // A second tap while a request is starting or running must not send again.
        if (sendStarting || _uiState.value.activeTaskId != null) return
        val state = _uiState.value
        val nb = state.activeNotebook ?: return
        val page = state.activePage ?: return
        val cfg = app.settingsStore.load()
        val selectedAttachment = state.selectedAttachment
        val effectiveBitmap = attachedBitmap ?: pendingPhotoBitmap
        val rawPrompt = (overridePrompt ?: state.pendingTranscript).trim()
        val promptText = when {
            rawPrompt.isNotBlank() -> rawPrompt
            selectedAttachment != null -> "Summarize and explain this attachment clearly."
            effectiveBitmap != null -> "Interpret this sketch."
            else -> ""
        }
        if (promptText.isEmpty()) return

        if (page.isPrivate || (nb.kind == "INKWELL" && cfg.inkwellNeverSent)) {
            if (attachedBitmap != null && attachedBitmap !== pendingPhotoBitmap && !attachedBitmap.isRecycled) {
                attachedBitmap.recycle()
            }
            // Keep nothing read from a private page in the typing box, so it can't be sent later.
            _uiState.update { it.copy(pendingTranscript = "", statusNotice = "Blocked by Privacy settings (Inkwell/Page is local-only).") }
            return
        }

        if (cfg.monthlyBudgetUsd > 0.0) {
            val spentUsd = estimateMonthlySpendUsd(state.recentTasks)
            if (spentUsd >= cfg.monthlyBudgetUsd) {
                if (attachedBitmap != null && attachedBitmap !== pendingPhotoBitmap && !attachedBitmap.isRecycled) {
                    attachedBitmap.recycle()
                }
                _uiState.update {
                    it.copy(
                        statusNotice = String.format(
                            Locale.US,
                            "Monthly AI budget cap ($%.2f) reached — raise it in AI & privacy to continue.",
                            cfg.monthlyBudgetUsd
                        )
                    )
                }
                return
            }
        }

        if (cfg.dailyLimitMinutes > 0) {
            val elapsedMinutes = ((System.currentTimeMillis() - sessionStartedMs) / 60_000L).toInt()
            if (elapsedMinutes >= cfg.dailyLimitMinutes) {
                if (attachedBitmap != null && attachedBitmap !== pendingPhotoBitmap && !attachedBitmap.isRecycled) {
                    attachedBitmap.recycle()
                }
                _uiState.update {
                    it.copy(statusNotice = "Daily session limit (${cfg.dailyLimitMinutes}m) reached — adjust it in AI & privacy.")
                }
                return
            }
        }

        val hasVisualPayload = effectiveBitmap != null ||
            (selectedAttachment != null && (selectedAttachment.blockType == "image" || selectedAttachment.blockType == "pdf_page"))
        if (hasVisualPayload && cfg.askBeforeSendingPhotos && !confirmPhotoSend) {
            if (effectiveBitmap != null && effectiveBitmap !== pendingPhotoBitmap) {
                clearPendingPhotoBitmap()
                pendingPhotoBitmap = effectiveBitmap
            }
            _uiState.update {
                it.copy(
                    pendingTranscript = rawPrompt,
                    awaitingPhotoSendConfirm = true,
                    showTranscriptBar = true,
                    recognitionStatus = "Confirm before sending photo/sketch — tap Send to proceed."
                )
            }
            return
        }

        if (effectiveBitmap === pendingPhotoBitmap) {
            pendingPhotoBitmap = null
        }

        if (promptText.lowercase().startsWith("remind me")) {
            previewReminder(promptText)
            _uiState.update { it.copy(statusNotice = "Reminder parsed — open Planner to confirm.") }
        }

        val taskId = UUID.randomUUID().toString()
        sendStarting = true
        viewModelScope.launch {
            val images = mutableListOf<Pair<String, String>>()
            if (effectiveBitmap != null) {
                val encoded = withContext(Dispatchers.Default) {
                    try {
                        val maxDim = 1280
                        val scaled = if (effectiveBitmap.width > maxDim || effectiveBitmap.height > maxDim) {
                            val scale = maxDim.toFloat() / maxOf(effectiveBitmap.width, effectiveBitmap.height).toFloat()
                            Bitmap.createScaledBitmap(
                                effectiveBitmap,
                                (effectiveBitmap.width * scale).toInt().coerceAtLeast(1),
                                (effectiveBitmap.height * scale).toInt().coerceAtLeast(1),
                                true
                            )
                        } else effectiveBitmap
                        try {
                            val baos = ByteArrayOutputStream()
                            scaled.compress(Bitmap.CompressFormat.JPEG, 88, baos)
                            "image/jpeg" to Base64.encodeToString(baos.toByteArray(), Base64.NO_WRAP)
                        } finally {
                            if (scaled !== effectiveBitmap && !scaled.isRecycled) scaled.recycle()
                        }
                    } finally {
                        if (!effectiveBitmap.isRecycled) effectiveBitmap.recycle()
                    }
                }
                images.add(encoded)
            }

            var modelUserPrompt = promptText
            if (selectedAttachment != null) {
                when (selectedAttachment.blockType) {
                    "image", "pdf_page" -> {
                        val path = selectedAttachment.assetPath
                        if (!path.isNullOrBlank()) {
                            runCatching { app.documentImporter.prepareVisionAttachment(path) }
                                .onSuccess { images.add(it) }
                                .onFailure { err ->
                                    _uiState.update { it.copy(statusNotice = "Could not attach image: ${err.message}") }
                                    return@launch
                                }
                        }
                    }
                    "text_file" -> {
                        val excerpt = selectedAttachment.textContent.take(65_536)
                        modelUserPrompt = "[Attached file]\n$excerpt\n\n[Question]\n$promptText"
                    }
                }
            }

            val promptBlock = ContentBlockEntity(
                id = UUID.randomUUID().toString(),
                pageId = page.id,
                blockType = "user_prompt",
                textContent = promptText
            )
            app.repository.upsertBlock(promptBlock)
            val updatedPage = page.copy(
                recognizedTranscript = listOf(page.recognizedTranscript, promptText).filter { it.isNotBlank() }.joinToString("\n")
            )
            app.repository.appendPublicTranscript(page.id, promptText)
            app.memoryEngine.captureCandidateMemories(nb, updatedPage, promptText)

            val ctx = app.memoryEngine.buildContextForPrompt(nb, updatedPage, promptText, cfg.inkwellTone)
            val messages = ctx.recentTurns + ("user" to modelUserPrompt)

            // The provider that actually gets this page: Coding mode and photos may go to the partner.
            val sentProvider = if (cfg.connectionMode == "direct") {
                AiRouting.providerFor(cfg, nb.kind.lowercase(), hasImages = images.isNotEmpty())
            } else cfg.preferredProvider

            app.repository.upsertTask(
                AgentTaskEntity(taskId = taskId, pageId = page.id, prompt = promptText, provider = sentProvider, status = "running")
            )

            _uiState.update {
                it.copy(
                    activePage = updatedPage,
                    contentBlocks = app.repository.getBlocks(page.id),
                    showTranscriptBar = false,
                    pendingTranscript = "",
                    selectedAttachment = null,
                    awaitingPhotoSendConfirm = false,
                    recoverableTaskId = null,
                    activeTaskId = taskId,
                    streamingReplyText = "",
                    activeToolActivity = if (cfg.connectionMode == "direct") "Writing with $sentProvider…" else "Connecting to Mac gateway…",
                    statusNotice = ""
                )
            }

            val buffer = EInkStreamBuffer(
                scope = viewModelScope,
                instantReveal = cfg.instantReveal,
                onFlush = { acc -> _uiState.update { it.copy(streamingReplyText = acc) } }
            )
            activeStreamBuffer = buffer

            activeRequest = app.gatewayClient.streamAsk(
                taskId = taskId,
                mode = nb.kind.lowercase(),
                systemPrompt = ctx.systemPrompt,
                messages = messages,
                imagesBase64 = images,
                enableTools = true
            ) { ev ->
                when (ev) {
                    is StreamEvent.Started -> _uiState.update { it.copy(activeToolActivity = "${ev.provider} · ${ev.accessLevel}") }
                    is StreamEvent.Delta -> buffer.append(ev.text)
                    is StreamEvent.ToolStart -> _uiState.update { it.copy(activeToolActivity = "Running ${ev.tool}…") }
                    is StreamEvent.ToolResult -> {
                        viewModelScope.launch {
                            app.repository.upsertBlock(
                                ContentBlockEntity(id = UUID.randomUUID().toString(), pageId = page.id, blockType = "tool_activity", textContent = "${ev.tool}: ${ev.summary}")
                            )
                            _uiState.update { it.copy(contentBlocks = app.repository.getBlocks(page.id)) }
                        }
                    }
                    is StreamEvent.Done -> {
                        buffer.flushNow()
                        viewModelScope.launch {
                            val finalText = ev.fullText.ifBlank { _uiState.value.streamingReplyText }
                            if (finalText.isNotBlank()) {
                                app.repository.upsertBlock(
                                    ContentBlockEntity(id = taskId, pageId = page.id, blockType = "ai_reply", textContent = finalText)
                                )
                            }
                            app.repository.upsertTask(
                                AgentTaskEntity(
                                    taskId = taskId, pageId = page.id, prompt = promptText, provider = sentProvider,
                                    status = "completed", responsePreview = finalText.take(160),
                                    inputTokens = ev.inputTokens, outputTokens = ev.outputTokens
                                )
                            )
                            _uiState.update {
                                it.copy(
                                    contentBlocks = app.repository.getBlocks(page.id),
                                    activeTaskId = null,
                                    recoverableTaskId = null,
                                    streamingReplyText = "",
                                    activeToolActivity = ""
                                )
                            }
                        }
                    }
                    is StreamEvent.Cancelled -> {
                        buffer.cancel()
                        _uiState.update { it.copy(activeTaskId = null, recoverableTaskId = null, activeToolActivity = "", statusNotice = "Cancelled.") }
                    }
                    is StreamEvent.Failed -> {
                        buffer.cancel()
                        viewModelScope.launch {
                            app.repository.upsertTask(
                                AgentTaskEntity(taskId = taskId, pageId = page.id, prompt = promptText, provider = sentProvider, status = "failed", responsePreview = ev.message)
                            )
                            _uiState.update {
                                it.copy(
                                    activeTaskId = null,
                                    recoverableTaskId = if (cfg.connectionMode == "gateway") taskId else null,
                                    activeToolActivity = "",
                                    statusNotice = "AI unavailable: ${ev.message}"
                                )
                            }
                        }
                    }
                }
            }
        }.invokeOnCompletion { sendStarting = false }
    }

    fun recoverLastFailedTask() {
        val taskId = _uiState.value.recoverableTaskId ?: return
        val page = _uiState.value.activePage ?: return
        val cfg = _uiState.value.config ?: app.settingsStore.load()
        viewModelScope.launch {
            _uiState.update { it.copy(statusNotice = "Checking Mac gateway for completed reply…") }
            // Keep the provider the page was sent to, even if another model was picked since.
            val sentProvider = app.repository.getTask(taskId)?.provider?.takeIf { it.isNotBlank() } ?: cfg.preferredProvider
            app.gatewayClient.recoverGatewayTask(taskId).onSuccess { recovered ->
                when {
                    recovered.status == "completed" && recovered.responseText.isNotBlank() -> {
                        app.repository.upsertBlock(
                            ContentBlockEntity(
                                id = taskId,
                                pageId = page.id,
                                blockType = "ai_reply",
                                textContent = recovered.responseText
                            )
                        )
                        app.repository.upsertTask(
                            AgentTaskEntity(
                                taskId = taskId,
                                pageId = page.id,
                                prompt = "Recovered gateway reply",
                                provider = sentProvider,
                                status = "completed",
                                responsePreview = recovered.responseText.take(160),
                                inputTokens = recovered.inputTokens,
                                outputTokens = recovered.outputTokens
                            )
                        )
                        _uiState.update {
                            it.copy(
                                contentBlocks = app.repository.getBlocks(page.id),
                                recoverableTaskId = null,
                                statusNotice = "Recovered reply from Mac gateway."
                            )
                        }
                    }
                    recovered.status == "running" -> {
                        _uiState.update { it.copy(statusNotice = "Gateway is still running that task — tap recover reply again in a moment.") }
                    }
                    else -> {
                        _uiState.update {
                            it.copy(
                                recoverableTaskId = null,
                                statusNotice = recovered.error ?: "Gateway task status: ${recovered.status}."
                            )
                        }
                    }
                }
            }.onFailure { err ->
                _uiState.update { it.copy(statusNotice = "Recovery failed: ${err.message}") }
            }
        }
    }

    fun cancelActiveTask() {
        val taskId = _uiState.value.activeTaskId ?: return
        activeRequest?.cancel()
        activeRequest = null
        activeStreamBuffer?.cancel()
        activeStreamBuffer = null
        _uiState.update { it.copy(activeTaskId = null, activeToolActivity = "", statusNotice = "Cancelled.") }
        viewModelScope.launch { app.gatewayClient.cancelRemoteTask(taskId) }
    }

    // Coding mode helpers
    fun selectCodingFile(name: String) = _uiState.update { it.copy(activeCodingFile = name) }
    fun updateCodingSource(code: String) {
        val cur = _uiState.value.activeCodingFile
        _uiState.update { it.copy(codingFiles = it.codingFiles + (cur to code)) }
    }
    fun addCodingFile(name: String) {
        val clean = name.trim().ifBlank { "script_${_uiState.value.codingFiles.size + 1}.py" }
        _uiState.update { it.copy(codingFiles = it.codingFiles + (clean to ""), activeCodingFile = clean) }
    }
    fun runOrExplainCoding(mode: String) {
        val fname = _uiState.value.activeCodingFile
        val code = _uiState.value.codingFiles[fname].orEmpty()
        val prompt = when (mode) {
            "run" -> "Run this code using the run_python tool if available, or trace its exact output concisely, and give a one-sentence explanation:\n```$fname\n$code\n```"
            "explain" -> "Explain this code clearly in 2-3 sentences:\n```$fname\n$code\n```"
            else -> "Review this code for bugs or improvements concisely:\n```$fname\n$code\n```"
        }
        val taskId = UUID.randomUUID().toString()
        _uiState.update { it.copy(codingOutput = "Running…", codingExplanation = "") }
        val acc = StringBuilder()
        activeRequest = app.gatewayClient.streamAsk(
            taskId = taskId,
            mode = "coding",
            systemPrompt = "You are Ink Coding Mode. Show concise output first, then a brief 1-2 sentence explanation.",
            messages = listOf("user" to prompt),
            enableTools = true
        ) { ev ->
            when (ev) {
                is StreamEvent.Delta -> {
                    acc.append(ev.text)
                    _uiState.update { it.copy(codingExplanation = acc.toString()) }
                }
                is StreamEvent.ToolResult -> _uiState.update { it.copy(codingOutput = ev.summary) }
                is StreamEvent.Done -> _uiState.update {
                    it.copy(
                        codingOutput = it.codingOutput.takeIf { o -> o != "Running…" } ?: "Completed",
                        codingExplanation = ev.fullText.ifBlank { acc.toString() }
                    )
                }
                is StreamEvent.Failed -> _uiState.update { it.copy(codingOutput = "Error: ${ev.message}") }
                else -> Unit
            }
        }
    }

    fun generateSketchVersion(prompt: String) {
        val state = _uiState.value
        val page = state.activePage ?: return
        val cfg = state.config ?: app.settingsStore.load()
        // Private pages (and the Inkwell when set to local-only) never go to AI, artwork included.
        if (page.isPrivate || (state.activeNotebook?.kind == "INKWELL" && cfg.inkwellNeverSent)) {
            _uiState.update { it.copy(pendingTranscript = "", statusNotice = "Blocked by Privacy settings (Inkwell/Page is local-only).") }
            return
        }
        viewModelScope.launch {
            _uiState.update { it.copy(activeToolActivity = "Generating visual variation…") }
            app.gatewayClient.generateSketchArtwork(prompt).onSuccess { bytes ->
                val relPath = app.documentImporter.saveGeneratedImageBytes(bytes, "sketch-ai")
                app.repository.upsertBlock(
                    ContentBlockEntity(id = UUID.randomUUID().toString(), pageId = page.id, blockType = "image", textContent = "AI visual result (original preserved): $prompt", assetPath = relPath)
                )
                _uiState.update { it.copy(contentBlocks = app.repository.getBlocks(page.id), activeToolActivity = "", statusNotice = "Artwork saved alongside original.") }
            }.onFailure { err ->
                _uiState.update { it.copy(activeToolActivity = "", statusNotice = "Artwork failed: ${err.message}") }
            }
        }
    }

    fun keepVoiceTranscript(transcript: String, submitToAi: Boolean) {
        val page = _uiState.value.activePage ?: return
        if (transcript.isBlank()) return
        voiceController.discardTranscript()
        viewModelScope.launch {
            app.repository.upsertBlock(ContentBlockEntity(id = UUID.randomUUID().toString(), pageId = page.id, blockType = "voice_transcript", textContent = transcript))
            _uiState.update { it.copy(contentBlocks = app.repository.getBlocks(page.id), pendingTranscript = if (submitToAi) transcript else it.pendingTranscript) }
            if (submitToAi) submitPromptToAi()
        }
    }

    fun importDocument(uri: Uri) {
        val page = _uiState.value.activePage ?: return
        viewModelScope.launch {
            app.documentImporter.importUri(uri).onSuccess { assets ->
                for (a in assets) {
                    app.repository.upsertBlock(
                        ContentBlockEntity(id = UUID.randomUUID().toString(), pageId = page.id, blockType = a.blockType, textContent = a.extractedText.ifBlank { a.label }, assetPath = a.relativePath)
                    )
                }
                _uiState.update { it.copy(contentBlocks = app.repository.getBlocks(page.id), statusNotice = "Imported ${assets.size} item(s).") }
            }.onFailure { err ->
                _uiState.update { it.copy(statusNotice = "Import failed: ${err.message}") }
            }
        }
    }

    fun deleteBlock(blockId: String) {
        val page = _uiState.value.activePage ?: return
        viewModelScope.launch {
            app.repository.deleteBlock(blockId)
            _uiState.update { it.copy(contentBlocks = app.repository.getBlocks(page.id)) }
        }
    }

    fun updateMemory(memory: InkwellMemoryEntity) {
        viewModelScope.launch { app.repository.upsertMemory(memory.copy(updatedAt = System.currentTimeMillis())) }
    }

    fun deleteMemory(memoryId: String) {
        viewModelScope.launch { app.memoryEngine.forgetMemory(memoryId) }
    }

    fun wipeAllMemories() {
        viewModelScope.launch {
            val current = _uiState.value.memories
            for (m in current) app.memoryEngine.forgetMemory(m.id)
            _uiState.update { it.copy(statusNotice = "All local memories wiped.") }
        }
    }

    fun previewReminder(text: String) {
        _uiState.update { it.copy(reminderPreview = ReminderParser.parse(text)) }
    }

    fun savePreviewedReminder() {
        val parsed = _uiState.value.reminderPreview ?: return
        val entity = ReminderEntity(
            id = UUID.randomUUID().toString(),
            title = parsed.title,
            triggerAtEpochMs = parsed.nextTrigger.toInstant().toEpochMilli(),
            zoneId = parsed.zoneId.id,
            recurrenceRule = parsed.recurrenceRule,
            isExact = true,
            sourcePageId = _uiState.value.activePage?.id
        )
        viewModelScope.launch {
            app.repository.upsertReminder(entity)
            ReminderScheduler.schedule(app.applicationContext, entity)
            _uiState.update { it.copy(reminderPreview = null, statusNotice = "Scheduled: ${parsed.humanSummary}") }
        }
    }

    fun toggleReminderComplete(reminder: ReminderEntity) {
        val updated = reminder.copy(completed = !reminder.completed)
        viewModelScope.launch {
            app.repository.upsertReminder(updated)
            ReminderScheduler.schedule(app.applicationContext, updated)
        }
    }

    fun snoozeReminder(reminder: ReminderEntity, minutes: Long = 15) {
        val updated = reminder.copy(snoozedUntilMs = System.currentTimeMillis() + minutes * 60_000L)
        viewModelScope.launch {
            app.repository.upsertReminder(updated)
            ReminderScheduler.schedule(app.applicationContext, updated)
        }
    }

    fun deleteReminder(id: String) {
        viewModelScope.launch {
            ReminderScheduler.cancel(app.applicationContext, id)
            app.repository.deleteReminder(id)
        }
    }

    fun searchNotebooks(query: String) {
        viewModelScope.launch {
            val res = if (query.isBlank()) emptyList() else app.repository.searchPages(query)
            _uiState.update { it.copy(searchResults = res) }
        }
    }

    fun saveSettings(config: GatewayConfig) {
        val saved = app.settingsStore.save(config)
        _uiState.update { it.copy(config = saved, statusNotice = "Saved.") }
        refreshGatewayHealth()
    }

    // Last lists the model switcher got from the Mac, reused while it asks again.
    private var switcherLocal: Fetched<List<String>> = Fetched.NotChecked
    private var switcherGateway: Fetched<Map<String, String>> = Fetched.NotChecked
    private var switcherJob: Job? = null

    /**
     * Fills the model switcher: at once from saved settings, then again once the local server (or
     * the Mac gateway) has said which models it has. Network calls run off the main thread.
     */
    fun loadModelChoices() {
        switcherJob?.cancel()
        switcherJob = viewModelScope.launch {
            val cfg = withContext(Dispatchers.IO) { app.settingsStore.load() }
            val fetchLocal = ModelSwitcher.shouldFetchLocal(cfg)
            val fetchGateway = ModelSwitcher.shouldFetchGateway(cfg)
            _uiState.update {
                it.copy(
                    config = cfg,
                    modelSwitcher = ModelSwitcherUi(
                        entries = ModelSwitcher.build(cfg, switcherLocal, switcherGateway),
                        checking = fetchLocal || fetchGateway,
                    )
                )
            }
            if (fetchLocal) {
                switcherLocal = app.gatewayClient.fetchLocalModels(cfg)
                    ?.let { Fetched.Listed(it) } ?: Fetched.Unreachable
            }
            if (fetchGateway) {
                switcherGateway = app.gatewayClient.fetchGatewayProviders(cfg)
                    ?.let { Fetched.Listed(it) } ?: Fetched.Unreachable
            }
            // Settings may have changed while the Mac was answering.
            val latest = withContext(Dispatchers.IO) { app.settingsStore.load() }
            _uiState.update {
                it.copy(modelSwitcher = ModelSwitcherUi(ModelSwitcher.build(latest, switcherLocal, switcherGateway), checking = false))
            }
        }
    }

    /** Makes [choice] the AI in one tap: saves it, then checks the connection so the status updates. */
    fun switchModel(choice: ModelChoice) {
        viewModelScope.launch {
            // Start from what is stored, not the screen's copy: the Diary saves its own settings.
            val saved = withContext(Dispatchers.IO) {
                val base = app.settingsStore.load()
                val next = ModelSwitcher.apply(base, choice)
                if (next == base) base else app.settingsStore.save(next)
            }
            _uiState.update {
                it.copy(
                    config = saved,
                    statusNotice = "AI model: ${ModelSwitcher.currentLabel(saved)}",
                    modelSwitcher = it.modelSwitcher.copy(entries = ModelSwitcher.build(saved, switcherLocal, switcherGateway)),
                )
            }
            refreshGatewayHealth()
        }
    }

    private var healthJob: Job? = null

    /**
     * Checks the connection for the settings stored now. A newer check replaces an older one, and
     * a result for a provider or connection mode that changed meanwhile is dropped (and checked
     * again), so the status never names an AI that is no longer in use.
     */
    fun refreshGatewayHealth() {
        healthJob?.cancel()
        _uiState.update { it.copy(healthChecking = true) }
        healthJob = viewModelScope.launch {
            val cfg = withContext(Dispatchers.IO) { app.settingsStore.load() }
            val health = app.gatewayClient.checkHealth(cfg)
            val now = withContext(Dispatchers.IO) { app.settingsStore.load() }
            if (now.preferredProvider != cfg.preferredProvider || now.connectionMode != cfg.connectionMode) {
                refreshGatewayHealth()
                return@launch
            }
            _uiState.update { it.copy(gatewayHealth = health, healthChecking = false) }
        }
    }

    fun suggestedBackupFilename(): String = app.backupManager.suggestedFilename()

    fun exportBackupToUri(uri: Uri) {
        viewModelScope.launch {
            runCatching { app.backupManager.exportFullBackup(uri) }.onSuccess { res ->
                _uiState.update { it.copy(statusNotice = "Exported backup (${res.pageCount} pages, ${res.strokeCount} strokes).") }
            }.onFailure { err ->
                _uiState.update { it.copy(statusNotice = "Backup failed: ${err.message}") }
            }
        }
    }

    fun restoreBackupFromUri(uri: Uri) {
        viewModelScope.launch {
            runCatching {
                val res = app.backupManager.restoreFromBackup(uri)
                ReminderScheduler.restoreSchedules(app.applicationContext)
                res
            }.onSuccess { res ->
                _uiState.update { it.copy(statusNotice = "Restored ${res.pageCount} page(s) and rescheduled reminders.") }
                val firstPage = res.firstPage
                val nbs = app.repository.getNotebooks()
                val nb = firstPage?.let { fp -> nbs.firstOrNull { it.id == fp.notebookId } } ?: _uiState.value.activeNotebook ?: nbs.firstOrNull()
                if (nb != null) {
                    val target = firstPage ?: app.repository.getPages(nb.id).firstOrNull()
                    if (target != null) openPage(nb, target)
                }
            }.onFailure { err ->
                _uiState.update { it.copy(statusNotice = "Restore failed: ${err.message}") }
            }
        }
    }

    fun exportBackup() {
        viewModelScope.launch {
            val exportsDir = File(app.filesDir, "exports").apply { mkdirs() }
            val outFile = File(exportsDir, app.backupManager.suggestedFilename())
            runCatching { app.backupManager.exportFullBackup(Uri.fromFile(outFile)) }.onSuccess { res ->
                _uiState.update { it.copy(statusNotice = "Exported ${outFile.name} (${res.pageCount} pages, ${res.strokeCount} strokes).") }
            }.onFailure { err ->
                _uiState.update { it.copy(statusNotice = "Backup failed: ${err.message}") }
            }
        }
    }

    fun restoreLatestBackup() {
        viewModelScope.launch {
            runCatching {
                val res = app.backupManager.restoreLatestLocalBackup()
                ReminderScheduler.restoreSchedules(app.applicationContext)
                res
            }.onSuccess { res ->
                _uiState.update { it.copy(statusNotice = "Restored ${res.pageCount} page(s) and rescheduled reminders.") }
                _uiState.value.activeNotebook?.let { nb ->
                    app.repository.getPages(nb.id).firstOrNull()?.let { openPage(nb, it) }
                }
            }.onFailure { err ->
                _uiState.update { it.copy(statusNotice = "Restore failed: ${err.message}") }
            }
        }
    }

    fun notifyStatus(message: String) = _uiState.update { it.copy(statusNotice = message) }

    /** Clears the status notice if it still shows [expected] (a newer notice is left alone). */
    fun clearStatusNotice(expected: String) =
        _uiState.update { if (it.statusNotice == expected) it.copy(statusNotice = "") else it }

    override fun onCleared() {
        clearPendingPhotoBitmap()
        writeSendDebounceJob?.cancel()
        writeSendDebounceJob = null
        activeRequest?.cancel()
        activeRequest = null
        activeStreamBuffer?.cancel()
        activeStreamBuffer = null
        voiceController.discardTranscript()
        replySpeech.close()
        super.onCleared()
    }
}
