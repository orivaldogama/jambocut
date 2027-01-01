// SPDX-License-Identifier: AGPL-3.0-or-later
// SPDX-FileCopyrightText: 2026 Orivaldo de Holanda Gama

package app.concat.editor.ui.editor

import android.content.Context
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.concat.editor.R
import app.concat.editor.agent.AgentChat
import app.concat.editor.agent.AgentMemoryStore
import app.concat.editor.agent.ChatClient
import app.concat.editor.agent.ChatEntry
import app.concat.editor.agent.FabStatus
import app.concat.editor.agent.ProviderModel
import app.concat.editor.agent.ProviderStore
import app.concat.editor.agent.Usage
import app.concat.editor.agent.fabStatus
import app.concat.editor.concat
import app.concat.editor.ui.Generation
import app.concat.editor.ui.Palette
import app.concat.editor.ui.ProjectUiState
import app.concat.editor.ui.components.ModelDropdown
import app.concat.editor.ui.icons.ConcatIcons
import app.concat.editor.ui.theme.ConcatColors
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** One entry in the chat: a bubble, a tool card, or a note. */
sealed interface ChatLine {
    data class User(val text: String) : ChatLine
    data class Agent(val text: String, val streaming: Boolean = false) : ChatLine
    data class Tool(
        val name: String,
        val summary: String,
        val state: ToolState,
        val expanded: Boolean = false,
    ) : ChatLine
    data class Note(val text: String, val isError: Boolean = false) : ChatLine

    enum class ToolState { Running, Done, Failed, Refused }
}

private fun ChatLine.toEntry(): ChatEntry? = when (this) {
    is ChatLine.User -> ChatEntry("user", text)
    is ChatLine.Agent -> if (streaming) null else ChatEntry("agent", text)
    is ChatLine.Tool -> ChatEntry("tool", name, state.name.lowercase())
    is ChatLine.Note -> ChatEntry("note", text, if (isError) "error" else "")
}

private fun ChatEntry.toLine(): ChatLine = when (role) {
    "user" -> ChatLine.User(text)
    "agent" -> ChatLine.Agent(text)
    "tool" -> ChatLine.Tool(
        text, "",
        when (state) {
            "done" -> ChatLine.ToolState.Done
            "refused" -> ChatLine.ToolState.Refused
            else -> ChatLine.ToolState.Failed
        },
    )
    else -> ChatLine.Note(text, isError = state == "error")
}

/**
 * The project agent's state, hoisted out of the chat surface so the
 * floating button, its toasts and the modal/side panel all read the
 * same turn. One chat per project, persisted in the project folder;
 * hiding the chat never stops the agent, and every tool it runs
 * refreshes the editor at once through [onEdited].
 */
class AgentChatController(
    private val context: Context,
    private val scope: CoroutineScope,
    val projectPath: String,
    private val onEdited: () -> Unit,
) {
    val store = ProviderStore(context)
    val memory = AgentMemoryStore(context, projectPath)
    private val uiState = ProjectUiState(context)
    private val chat = AgentChat(context.concat.engineBridge, store, projectPath, memory)

    val lines = mutableStateListOf<ChatLine>().apply {
        addAll(memory.loadHistory().map { it.toLine() })
    }
    var busy by mutableStateOf(false)
        private set
    var approval by mutableStateOf<Pair<String, CompletableDeferred<Boolean>>?>(null)
        private set
    var unread by mutableIntStateOf(0)
    var toast by mutableStateOf<String?>(null)
        private set
    var visible by mutableStateOf(false)
    private var lastSent: String? = null
    var canRetry by mutableStateOf(false)
        private set
    /** The draft and the model catalogue live here, not in the surface: hiding the modal keeps both. */
    var draft by mutableStateOf(uiState.chatDraft(projectPath))
        private set
    var models by mutableStateOf<List<ProviderModel>>(emptyList())
        private set
    var loadingModels by mutableStateOf(false)
        private set
    private val generation = Generation()
    private var turnJob: Job? = null

    fun updateDraft(text: String) {
        draft = text
        uiState.setChatDraft(projectPath, text)
    }

    fun fetchModels() {
        if (models.isNotEmpty() || loadingModels) return
        val key = store.key(provider) ?: return
        loadingModels = true
        scope.launch {
            try {
                models = withContext(Dispatchers.IO) {
                    runCatching { ChatClient().listModels(provider, key) }
                        .getOrDefault(emptyList())
                }
            } finally {
                loadingModels = false
            }
        }
    }

    val provider get() = store.provider
    val noKey get() = !store.hasKey(provider)
    val status: FabStatus get() = fabStatus(busy, approval != null, unread)

    private fun persist() {
        memory.saveHistory(lines.mapNotNull { it.toEntry() })
    }

    private fun sayToast(text: String) {
        if (!visible) {
            toast = text
            unread++
        }
    }

    fun dismissToast() {
        toast = null
    }

    fun show() {
        visible = true
        unread = 0
        toast = null
    }

    fun hide() {
        visible = false
    }

    fun decide(allowed: Boolean) {
        val pending = approval ?: return
        approval = null
        pending.second.complete(allowed)
    }

    /**
     * Clearing mid-turn: the turn is stopped, a pending approval is
     * refused, and the generation bump makes every late callback of
     * the old turn a no-op — nothing crashes on a stale index and
     * nothing resurrects into the cleared chat or its history file.
     */
    fun clear() {
        generation.invalidate()
        val oldTurn = turnJob
        turnJob = null
        oldTurn?.cancel()
        // Busy until the old turn actually stops, so a new turn never
        // overlaps the one being torn down.
        oldTurn?.invokeOnCompletion { if (turnJob == null) busy = false }
        if (oldTurn == null) busy = false
        approval?.second?.complete(false)
        approval = null
        lines.clear()
        chat.clearHistory()
        memory.saveHistory(emptyList())
        canRetry = false
        lastSent = null
        unread = 0
        toast = null
    }

    /** The editor is gone: no turn, approval or toast outlives it. */
    fun dispose() {
        generation.invalidate()
        turnJob?.cancel()
        turnJob = null
        approval?.second?.complete(false)
        approval = null
        busy = false
        chat.cancel()
    }

    fun retry() {
        lastSent?.let { send(it) }
    }

    fun stop() = chat.cancel()

    fun send(text: String) {
        if (busy || noKey || text.isBlank()) return
        lastSent = text
        canRetry = false
        lines += ChatLine.User(text)
        persist()
        busy = true
        var agentIndex = -1
        var refusedNext = false
        val turn = generation.current
        fun alive() = generation.isCurrent(turn)
        turnJob = scope.launch {
            chat.send(
                text,
                object : AgentChat.Listener {
                    override fun onToken(piece: String) {
                        if (!alive()) return
                        val current = lines.getOrNull(agentIndex) as? ChatLine.Agent
                        if (current == null) {
                            lines += ChatLine.Agent(piece, streaming = true)
                            agentIndex = lines.lastIndex
                        } else {
                            lines[agentIndex] = current.copy(text = current.text + piece)
                        }
                    }

                    override fun onTool(name: String, summary: String) {
                        if (!alive()) return
                        finishStreaming(agentIndex)
                        agentIndex = -1
                        lines += ChatLine.Tool(name, summary, ChatLine.ToolState.Running)
                        sayToast(context.getString(R.string.phoneAi_toastRunning, name))
                    }

                    override fun onToolDone(name: String, ok: Boolean) {
                        if (!alive()) return
                        val index = lines.indexOfLast {
                            it is ChatLine.Tool && it.name == name &&
                                it.state == ChatLine.ToolState.Running
                        }
                        if (index >= 0) {
                            val tool = lines[index] as ChatLine.Tool
                            lines[index] = tool.copy(
                                state = when {
                                    ok -> ChatLine.ToolState.Done
                                    refusedNext -> ChatLine.ToolState.Refused
                                    else -> ChatLine.ToolState.Failed
                                },
                            )
                        }
                        refusedNext = false
                        // The edit shows on the timeline/preview now,
                        // whether the chat is open or hidden.
                        if (ok) onEdited()
                        persist()
                    }

                    override fun onUsage(usage: Usage) {
                        if (!alive()) return
                        val tokens = usage.promptTokens + usage.completionTokens
                        lines += ChatLine.Note(
                            if (usage.costUsd != null) {
                                context.getString(
                                    R.string.phoneAi_usageCost, tokens, usage.costUsd,
                                )
                            } else {
                                context.getString(R.string.phoneAi_usage, tokens)
                            },
                        )
                    }

                    override fun onError(message: String) {
                        if (!alive()) return
                        finishStreaming(agentIndex)
                        agentIndex = -1
                        for (i in lines.indices) {
                            val line = lines[i]
                            if (line is ChatLine.Tool &&
                                line.state == ChatLine.ToolState.Running
                            ) {
                                lines[i] = line.copy(state = ChatLine.ToolState.Failed)
                            }
                        }
                        canRetry = message != AgentChat.NO_KEY &&
                            message != ChatClient.CANCELLED
                        val shown = when (message) {
                            AgentChat.NO_KEY -> context.getString(R.string.phoneAi_noKey)
                            ChatClient.CANCELLED -> context.getString(R.string.phoneAi_cancelled)
                            AgentChat.TOO_MANY_ROUNDS ->
                                context.getString(R.string.phoneAi_tooManyRounds)
                            else -> message
                        }
                        lines += ChatLine.Note(
                            shown, isError = message != ChatClient.CANCELLED,
                        )
                        sayToast(shown)
                        persist()
                    }

                    override fun onDone() {
                        if (!alive()) return
                        finishStreaming(agentIndex)
                        agentIndex = -1
                        busy = false
                        persist()
                        sayToast(context.getString(R.string.phoneAi_toastDone))
                    }
                },
            ) { _, summary ->
                if (!alive()) return@send false
                val decision = CompletableDeferred<Boolean>()
                approval = summary to decision
                sayToast(context.getString(R.string.phoneAi_approveTitle))
                val allowed = try {
                    decision.await()
                } catch (error: CancellationException) {
                    if (approval?.second === decision) approval = null
                    throw error
                }
                if (!alive()) return@send false
                refusedNext = !allowed
                allowed
            }
        }
    }

    private fun finishStreaming(index: Int) {
        if (index in lines.indices) {
            val line = lines[index]
            if (line is ChatLine.Agent && line.streaming) {
                lines[index] = line.copy(streaming = false)
            }
        }
    }
}

@Composable
fun rememberAgentChat(projectPath: String, onEdited: () -> Unit): AgentChatController {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    return remember(projectPath) {
        AgentChatController(context.applicationContext, scope, projectPath, onEdited)
    }
}

/**
 * The floating button: round, purple, icon only, with a status badge
 * (working ring, ! awaiting permission, count of news). Toasts sit
 * beside it while the chat is hidden, including Allow/Deny for the
 * actions that need approval - approval is never skipped.
 */
@Composable
fun AgentFab(controller: AgentChatController, modifier: Modifier = Modifier) {
    val toast = controller.toast
    LaunchedEffect(toast, controller.approval) {
        if (toast != null && controller.approval == null && !controller.busy) {
            delay(6000)
            controller.dismissToast()
        }
    }
    Row(
        modifier,
        verticalAlignment = Alignment.Bottom,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (!controller.visible && (toast != null || controller.approval != null)) {
            Column(
                Modifier.widthIn(max = 280.dp).clip(RoundedCornerShape(4.dp))
                    .background(ConcatColors.launchRaised)
                    .border(1.dp, ConcatColors.lineStrong, RoundedCornerShape(4.dp))
                    .clickable { controller.show() }
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    controller.approval?.first?.let {
                        stringResource(R.string.phoneAi_approveQuestion, it)
                    } ?: toast.orEmpty(),
                    color = Palette.text, fontSize = 13.sp,
                )
                if (controller.busy && controller.approval == null) {
                    CircularProgressIndicator(
                        Modifier.size(16.dp), color = Palette.accent,
                    )
                }
                controller.approval?.let {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(shape = RoundedCornerShape(4.dp), onClick = { controller.decide(true) },
                            modifier = Modifier.weight(1f),
                        ) { Text(stringResource(R.string.phoneAgent_allow)) }
                        OutlinedButton(shape = RoundedCornerShape(4.dp), onClick = { controller.decide(false) },
                            modifier = Modifier.weight(1f),
                        ) { Text(stringResource(R.string.phoneAgent_deny)) }
                    }
                }
            }
        }
        Box {
            Box(
                Modifier.size(56.dp).clip(CircleShape).background(Palette.accent)
                    .clickable(
                        onClickLabel = stringResource(R.string.phoneAi_chatTitle),
                    ) {
                        if (controller.visible) controller.hide() else controller.show()
                    },
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    ConcatIcons.Sparkle, contentDescription = null,
                    tint = ConcatColors.onAccent, modifier = Modifier.size(26.dp),
                )
            }
            when (controller.status) {
                FabStatus.Working -> CircularProgressIndicator(
                    Modifier.size(56.dp).align(Alignment.Center),
                    color = ConcatColors.onAccent, strokeWidth = 2.dp,
                )
                FabStatus.AwaitingApproval -> Badge("!", ConcatColors.warn)
                FabStatus.Done -> Badge(
                    if (controller.unread > 9) "9+" else controller.unread.toString(),
                    ConcatColors.green,
                )
                FabStatus.Idle -> Unit
            }
        }
    }
}

@Composable
private fun Badge(text: String, color: androidx.compose.ui.graphics.Color) {
    Box(
        Modifier.size(20.dp).clip(CircleShape).background(color),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, color = ConcatColors.onAccent, fontSize = 11.sp, fontWeight = FontWeight.Bold)
    }
}

/**
 * The chat surface itself: a floating modal over the editor on a
 * phone, a docked side panel on tablet/desktop widths. The old
 * header is a menu: model dropdown, project memory, clear chat.
 */
@Composable
fun AgentChatSurface(controller: AgentChatController, sidePanel: Boolean) {
    val context = LocalContext.current
    var menuOpen by remember { mutableStateOf(false) }
    var editingMemory by remember { mutableStateOf(false) }
    var confirmingClear by remember { mutableStateOf(false) }
    var modelTick by remember { mutableIntStateOf(0) }
    // Draft and catalogue belong to the controller: hiding the modal
    // disposes this surface, not them.
    val draft = controller.draft
    val models = controller.models
    val loadingModels = controller.loadingModels
    val listState = rememberLazyListState()
    val lines = controller.lines
    @Suppress("UNUSED_EXPRESSION")
    modelTick

    LaunchedEffect(lines.size) {
        if (lines.isNotEmpty()) listState.animateScrollToItem(lines.lastIndex)
    }
    val tailLength = (lines.lastOrNull() as? ChatLine.Agent)?.text?.length ?: 0
    LaunchedEffect(tailLength) {
        if (controller.busy && lines.isNotEmpty()) {
            listState.scrollToItem(lines.lastIndex)
        }
    }
    // Keep the persisted history in step with what is on screen.
    LaunchedEffect(controller) {
        snapshotFlow { lines.mapNotNull { it.toEntry() } }.collect {
            controller.memory.saveHistory(it)
        }
    }

    Column(
        Modifier
            .then(
                if (sidePanel) {
                    Modifier.width(380.dp).fillMaxHeight()
                } else {
                    Modifier.fillMaxWidth().heightIn(max = 520.dp)
                },
            )
            .clip(RoundedCornerShape(4.dp))
            .background(ConcatColors.page)
            .border(1.dp, ConcatColors.lineStrong, RoundedCornerShape(4.dp))
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(
                    stringResource(R.string.phoneAi_chatTitle),
                    color = Palette.text, fontSize = 15.sp, fontWeight = FontWeight.Bold,
                )
            }
            Box {
                IconButton(onClick = { menuOpen = true }) {
                    Icon(
                        ConcatIcons.More,
                        contentDescription = stringResource(R.string.phoneAi_menu),
                        tint = Palette.text,
                    )
                }
                DropdownMenu(
                    expanded = menuOpen,
                    onDismissRequest = { menuOpen = false },
                    modifier = Modifier.widthIn(min = 260.dp, max = 360.dp)
                        .background(ConcatColors.launchRaised),
                ) {
                    Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
                        Text(
                            stringResource(R.string.phoneAi_model),
                            color = Palette.muted, fontSize = 11.sp,
                        )
                        Spacer(Modifier.size(6.dp))
                        ModelDropdown(
                            currentModel = controller.store.model(controller.provider),
                            models = models,
                            loading = loadingModels,
                            onOpen = controller::fetchModels,
                            onChoose = { model ->
                                controller.store.setModel(controller.provider, model)
                                modelTick++
                                menuOpen = false
                            },
                        )
                    }
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.phoneAi_projectMemory)) },
                        onClick = {
                            menuOpen = false
                            editingMemory = true
                        },
                    )
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.phoneAi_clearChat)) },
                        onClick = {
                            menuOpen = false
                            confirmingClear = true
                        },
                    )
                }
            }
            IconButton(onClick = { controller.hide() }) {
                Icon(
                    ConcatIcons.ChevronDown,
                    contentDescription = stringResource(R.string.phoneAi_hideChat),
                    tint = Palette.text,
                )
            }
        }

        if (lines.isEmpty()) {
            EmptyChat(noKey = controller.noKey, onExample = { controller.updateDraft(it) })
        } else {
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxWidth()
                    .then(if (sidePanel) Modifier.weight(1f) else Modifier.heightIn(min = 160.dp, max = 320.dp)),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                itemsIndexed(lines) { index, line ->
                    when (line) {
                        is ChatLine.User -> Bubble(line.text, mine = true)
                        is ChatLine.Agent -> Bubble(line.text, mine = false, streaming = line.streaming)
                        is ChatLine.Tool -> ToolCard(line) {
                            lines[index] = line.copy(expanded = !line.expanded)
                        }
                        is ChatLine.Note -> NoteLine(line)
                    }
                }
                if (controller.busy && lines.lastOrNull() !is ChatLine.Agent &&
                    lines.lastOrNull() !is ChatLine.Tool
                ) {
                    item { ThinkingLine() }
                }
            }
        }

        controller.approval?.let { (summary, _) ->
            Column(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(4.dp))
                    .border(1.dp, ConcatColors.warn, RoundedCornerShape(4.dp)).padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        ConcatIcons.Alert, contentDescription = null,
                        tint = Palette.accent, modifier = Modifier.size(20.dp),
                    )
                    Spacer(Modifier.size(8.dp))
                    Text(
                        stringResource(R.string.phoneAi_approveTitle),
                        color = Palette.text, fontSize = 14.sp, fontWeight = FontWeight.Bold,
                    )
                }
                Text(
                    stringResource(R.string.phoneAi_approveQuestion, summary),
                    color = Palette.text, fontSize = 13.sp,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(shape = RoundedCornerShape(4.dp), onClick = { controller.decide(true) },
                        modifier = Modifier.weight(1f),
                    ) { Text(stringResource(R.string.phoneAgent_allow)) }
                    OutlinedButton(shape = RoundedCornerShape(4.dp), onClick = { controller.decide(false) },
                        modifier = Modifier.weight(1f),
                    ) { Text(stringResource(R.string.phoneAgent_deny)) }
                }
            }
        }

        if (controller.canRetry && !controller.busy) {
            OutlinedButton(shape = RoundedCornerShape(4.dp), onClick = { controller.retry() },
                modifier = Modifier.fillMaxWidth(),
            ) { Text(stringResource(R.string.phoneAi_retry)) }
        }

        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            OutlinedTextField(
                value = draft,
                onValueChange = { controller.updateDraft(it) },
                modifier = Modifier.weight(1f),
                placeholder = { Text(stringResource(R.string.phoneAi_askPlaceholder)) },
                enabled = !controller.busy && !controller.noKey,
                maxLines = 4,
            )
            if (controller.busy) {
                Button(shape = RoundedCornerShape(4.dp), onClick = { controller.stop() }) {
                    Icon(
                        ConcatIcons.Stop, contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )

                }
            } else {
                Button(
                    enabled = draft.isNotBlank() && !controller.noKey,
                    onClick = {
                        val text = draft.trim()
                        controller.updateDraft("")
                        controller.send(text)
                    },
                ) { Icon(ConcatIcons.ArrowUpRight, contentDescription = stringResource(R.string.phoneAi_send), modifier = Modifier.size(18.dp)) }
            }
        }
    }

    if (editingMemory) {
        val uiState = remember { ProjectUiState(context) }
        var memoryText by remember {
            mutableStateOf(
                uiState.soulDraft(controller.projectPath).ifBlank { controller.memory.projectMemory() },
            )
        }
        AlertDialog(
            onDismissRequest = { editingMemory = false },
            title = { Text(stringResource(R.string.phoneAi_projectMemory)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = memoryText,
                        onValueChange = {
                            memoryText = it
                            uiState.setSoulDraft(controller.projectPath, it)
                        },
                        modifier = Modifier.fillMaxWidth().heightIn(min = 140.dp),
                        placeholder = {
                            Text(stringResource(R.string.phoneAi_projectMemoryHint))
                        },
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    controller.memory.saveProjectMemory(memoryText)
                    uiState.setSoulDraft(controller.projectPath, "")
                    editingMemory = false
                }) { Text(stringResource(R.string.phoneCommon_save)) }
            },
            dismissButton = {
                TextButton(onClick = { editingMemory = false }) {
                    Text(stringResource(R.string.common_cancel))
                }
            },
        )
    }
    if (confirmingClear) {
        AlertDialog(
            onDismissRequest = { confirmingClear = false },
            title = { Text(stringResource(R.string.phoneAi_clearChat)) },
            text = { Text(stringResource(R.string.phoneAi_clearChatQuestion)) },
            confirmButton = {
                TextButton(onClick = {
                    confirmingClear = false
                    controller.clear()
                }) { Text(stringResource(R.string.phoneAi_clearChat)) }
            },
            dismissButton = {
                TextButton(onClick = { confirmingClear = false }) {
                    Text(stringResource(R.string.common_cancel))
                }
            },
        )
    }
    @Suppress("UNUSED_EXPRESSION")
    context
}

@Composable
private fun Bubble(text: String, mine: Boolean, streaming: Boolean = false) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = if (mine) Arrangement.End else Arrangement.Start) {
        Box(
            Modifier.fillMaxWidth(0.85f)
                .clip(RoundedCornerShape(4.dp))
                .background(if (mine) Palette.accent else Palette.raised)
                .padding(horizontal = 12.dp, vertical = 8.dp),
        ) {
            Row {
                Text(
                    text,
                    color = if (mine) ConcatColors.onAccent else Palette.text,
                    fontSize = 14.sp,
                )
                if (streaming) StreamingCaret()
            }
        }
    }
}

@Composable
private fun StreamingCaret() {
    val transition = rememberInfiniteTransition(label = "caret")
    val alpha by transition.animateFloat(
        initialValue = 1f,
        targetValue = 0.15f,
        animationSpec = infiniteRepeatable(tween(450), RepeatMode.Reverse),
        label = "caretAlpha",
    )
    Text(" ▍", color = Palette.accent, fontSize = 14.sp, modifier = Modifier.alpha(alpha))
}

@Composable
private fun ThinkingLine() {
    Row(verticalAlignment = Alignment.CenterVertically) {
        CircularProgressIndicator(Modifier.size(16.dp), color = Palette.accent)
        Spacer(Modifier.size(8.dp))
        Text(
            stringResource(R.string.phoneAi_thinking),
            color = Palette.muted, fontSize = 13.sp,
        )
    }
}

@Composable
private fun ToolCard(tool: ChatLine.Tool, onToggle: () -> Unit) {
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(4.dp)).background(Palette.raised)
            .clickable(onClick = onToggle).padding(horizontal = 10.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                when (tool.state) {
                    ChatLine.ToolState.Running -> "[>]"
                    ChatLine.ToolState.Done -> "[x]"
                    ChatLine.ToolState.Failed, ChatLine.ToolState.Refused -> "[-]"
                },
                color = Palette.accent, fontSize = 13.sp, fontWeight = FontWeight.Bold,
            )
            Spacer(Modifier.size(8.dp))
            Text(
                tool.name,
                color = Palette.text, fontSize = 13.sp, fontWeight = FontWeight.Medium,
                modifier = Modifier.weight(1f),
            )
            Text(
                stringResource(
                    when (tool.state) {
                        ChatLine.ToolState.Running -> R.string.phoneAi_toolRunning
                        ChatLine.ToolState.Done -> R.string.phoneAi_toolDone
                        ChatLine.ToolState.Failed -> R.string.phoneAi_toolFailed
                        ChatLine.ToolState.Refused -> R.string.phoneAi_toolRefused
                    },
                ),
                color = Palette.muted, fontSize = 11.sp,
            )
            Icon(
                if (tool.expanded) ConcatIcons.ChevronUp else ConcatIcons.ChevronDown,
                contentDescription = null, tint = Palette.muted,
                modifier = Modifier.size(16.dp),
            )
        }
        if (tool.expanded && tool.summary.isNotEmpty()) {
            Text(tool.summary, color = Palette.muted, fontSize = 12.sp)
        }
    }
}

@Composable
private fun NoteLine(note: ChatLine.Note) {
    if (note.isError) {
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(4.dp))
                .background(Palette.raised).padding(10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text("[-]", color = Palette.accent, fontWeight = FontWeight.Bold)
            Column(Modifier.weight(1f)) {
                Text(
                    stringResource(R.string.phoneAi_errorTitle),
                    color = Palette.text, fontSize = 13.sp, fontWeight = FontWeight.Bold,
                )
                Text(note.text, color = Palette.muted, fontSize = 12.sp)
            }
        }
    } else {
        Text(note.text, color = Palette.muted, fontSize = 11.sp)
    }
}

@Composable
private fun EmptyChat(noKey: Boolean, onExample: (String) -> Unit) {
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(4.dp))
            .background(Palette.raised).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text("[+]", color = Palette.accent, fontWeight = FontWeight.Bold, fontSize = 16.sp)
        Text(
            stringResource(R.string.phoneAi_emptyTitle),
            color = Palette.text, fontSize = 15.sp, fontWeight = FontWeight.Bold,
        )
        Text(
            stringResource(if (noKey) R.string.phoneAi_noKey else R.string.phoneAi_emptyNote),
            color = Palette.muted, fontSize = 13.sp,
        )
        if (!noKey) {
            listOf(
                R.string.phoneAi_example1,
                R.string.phoneAi_example2,
                R.string.phoneAi_example3,
            ).forEach { example ->
                val text = stringResource(example)
                Text(
                    "[>] $text",
                    color = Palette.accent, fontSize = 13.sp,
                    modifier = Modifier.clip(RoundedCornerShape(4.dp))
                        .background(ConcatColors.page)
                        .clickable { onExample(text) }
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                )
            }
        }
    }
}
