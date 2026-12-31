// SPDX-License-Identifier: AGPL-3.0-or-later
// SPDX-FileCopyrightText: 2026 Orivaldo de Holanda Gama

package app.concat.editor.ui.editor

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.concat.editor.R
import app.concat.editor.agent.AgentChat
import app.concat.editor.agent.ChatClient
import app.concat.editor.agent.ProviderStore
import app.concat.editor.agent.Usage
import app.concat.editor.concat
import app.concat.editor.ui.Palette
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch

/** One line in the chat: the user, the agent, a tool it ran, or a note. */
private data class ChatLine(val kind: Kind, val text: String) {
    enum class Kind { User, Agent, Tool, Note }
}

/**
 * The in-app agent's chat (Fase 2), as an editor panel: ask in words,
 * the chosen provider edits through the same tool catalogue the MCP
 * remote control serves. Destructive tools wait for an explicit yes
 * here; token/cost usage is shown when the provider reports it.
 */
@Composable
fun AgentChatPanel(projectPath: String, onClose: () -> Unit) {
    val context = LocalContext.current
    val app = context.concat
    val store = remember { ProviderStore(context) }
    val chat = remember(projectPath) { AgentChat(app.engineBridge, store, projectPath) }
    val scope = rememberCoroutineScope()
    val lines = remember { mutableStateListOf<ChatLine>() }
    var draft by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var approval by remember { mutableStateOf<Pair<String, CompletableDeferred<Boolean>>?>(null) }
    val listState = rememberLazyListState()
    val provider = store.provider
    val noKey = !store.hasKey(provider)
    val noKeyText = stringResource(R.string.phoneAi_noKey)
    val cancelledText = stringResource(R.string.phoneAi_cancelled)
    val tooManyText = stringResource(R.string.phoneAi_tooManyRounds)
    val refusedText = stringResource(R.string.phoneAi_refused)
    val usageText = stringResource(R.string.phoneAi_usage)
    val usageCostText = stringResource(R.string.phoneAi_usageCost)

    LaunchedEffect(lines.size, lines.lastOrNull()?.text?.length) {
        if (lines.isNotEmpty()) listState.animateScrollToItem(lines.lastIndex)
    }

    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
            .background(Palette.surface).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(Modifier.fillMaxWidth()) {
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.phoneAi_chatTitle), color = Palette.text, fontSize = 15.sp)
                Text(
                    "${provider.label} · ${store.model(provider)}",
                    color = Palette.muted, fontSize = 12.sp,
                )
            }
            TextButton(onClick = onClose) { Text(stringResource(R.string.phoneAi_close)) }
        }
        if (noKey) Text(noKeyText, color = Palette.muted, fontSize = 13.sp)
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxWidth().heightIn(min = 120.dp, max = 320.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            items(lines) { line ->
                Text(
                    line.text,
                    color = Palette.text,
                    fontSize = if (line.kind == ChatLine.Kind.Tool) 11.sp else 13.sp,
                )
            }
        }
        approval?.let { (summary, decision) ->
            Column(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp))
                    .background(Palette.raised).padding(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    stringResource(R.string.phoneAi_approveQuestion, summary),
                    color = Palette.text, fontSize = 13.sp,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = {
                        approval = null
                        decision.complete(true)
                    }) { Text(stringResource(R.string.phoneAgent_allow)) }
                    OutlinedButton(onClick = {
                        approval = null
                        decision.complete(false)
                    }) { Text(stringResource(R.string.phoneAgent_deny)) }
                }
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
                value = draft,
                onValueChange = { draft = it },
                modifier = Modifier.weight(1f),
                placeholder = { Text(stringResource(R.string.phoneAi_askPlaceholder)) },
                enabled = !busy && !noKey,
            )
            if (busy) {
                OutlinedButton(onClick = { chat.cancel() }) {
                    Text(stringResource(R.string.phoneAi_stop))
                }
            } else {
                Button(
                    enabled = draft.isNotBlank() && !noKey,
                    onClick = {
                        val text = draft.trim()
                        draft = ""
                        lines += ChatLine(ChatLine.Kind.User, text)
                        busy = true
                        var agentIndex = -1
                        scope.launch {
                            chat.send(
                                text,
                                object : AgentChat.Listener {
                                    override fun onToken(piece: String) {
                                        if (agentIndex < 0) {
                                            lines += ChatLine(ChatLine.Kind.Agent, piece)
                                            agentIndex = lines.lastIndex
                                        } else {
                                            val old = lines[agentIndex]
                                            lines[agentIndex] = old.copy(text = old.text + piece)
                                        }
                                    }

                                    override fun onTool(name: String, summary: String) {
                                        lines += ChatLine(ChatLine.Kind.Tool, "⚙ $summary")
                                        agentIndex = -1
                                    }

                                    override fun onToolDone(name: String, ok: Boolean) {
                                        if (!ok) lines += ChatLine(ChatLine.Kind.Note, refusedText)
                                    }

                                    override fun onUsage(usage: Usage) {
                                        val tokens = usage.promptTokens + usage.completionTokens
                                        lines += ChatLine(
                                            ChatLine.Kind.Note,
                                            if (usage.costUsd != null) {
                                                usageCostText.format(tokens, usage.costUsd)
                                            } else {
                                                usageText.format(tokens)
                                            },
                                        )
                                    }

                                    override fun onError(message: String) {
                                        lines += ChatLine(
                                            ChatLine.Kind.Note,
                                            when (message) {
                                                AgentChat.NO_KEY -> noKeyText
                                                ChatClient.CANCELLED -> cancelledText
                                                AgentChat.TOO_MANY_ROUNDS -> tooManyText
                                                else -> message
                                            },
                                        )
                                    }

                                    override fun onDone() {
                                        busy = false
                                    }
                                },
                            ) { _, summary ->
                                val decision = CompletableDeferred<Boolean>()
                                approval = summary to decision
                                decision.await()
                            }
                        }
                    },
                ) { Text(stringResource(R.string.phoneAi_send)) }
            }
        }
    }
}
