// SPDX-License-Identifier: AGPL-3.0-or-later
// SPDX-FileCopyrightText: 2026 Orivaldo de Holanda Gama

package app.concat.editor.ui.settings

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.concat.editor.R
import app.concat.editor.agent.AiProvider
import app.concat.editor.agent.AssetException
import app.concat.editor.agent.AssetsClient
import app.concat.editor.agent.ChatClient
import app.concat.editor.agent.KeyFlow
import app.concat.editor.agent.KeyFlowEvent
import app.concat.editor.agent.KeyFlowState
import app.concat.editor.agent.ProviderException
import app.concat.editor.agent.ProviderModels
import app.concat.editor.agent.ProviderStore
import app.concat.editor.concat
import app.concat.editor.ui.Palette
import app.concat.editor.ui.components.ModelDropdown
import app.concat.editor.ui.icons.ConcatIcons
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Third-party keys, one list with visible state: the five AI
 * providers, Pixabay, and the paired agents. Tapping one opens its
 * own page. A provider key is pasted, validated against the provider
 * (which answers with the account's models), and saved as a
 * consequence of choosing a model - no loose save button, and a key
 * that fails is never stored. Same encrypted store as before, so
 * keys saved by older versions keep working.
 */
@Composable
fun ThirdPartyKeysSection() {
    var page by remember { mutableStateOf<KeysPage>(KeysPage.List) }
    var refresh by remember { mutableIntStateOf(0) }
    BackHandler(enabled = page != KeysPage.List) { page = KeysPage.List }
    when (val current = page) {
        KeysPage.List -> KeysList(refresh) { page = it }
        is KeysPage.Provider -> ProviderKeyPage(current.provider) {
            refresh++
            page = KeysPage.List
        }
        KeysPage.Pixabay -> PixabayKeyPage {
            refresh++
            page = KeysPage.List
        }
    }
}

private sealed interface KeysPage {
    data object List : KeysPage
    data class Provider(val provider: AiProvider) : KeysPage
    data object Pixabay : KeysPage
}

@Composable
private fun KeysList(refresh: Int, onOpen: (KeysPage) -> Unit) {
    val context = LocalContext.current
    val app = context.concat
    val store = remember { ProviderStore(context) }
    val pairedClients by app.mcp.pairedClients.collectAsStateWithLifecycle()
    // Reading `refresh` re-reads the store after a detail page saves.
    @Suppress("UNUSED_EXPRESSION")
    refresh
    val active = store.provider

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Heading(stringResource(R.string.phoneAi_heading))
        for (provider in AiProvider.entries) {
            val hasKey = store.hasKey(provider)
            KeyRow(
                title = provider.label,
                subtitle = if (hasKey) {
                    stringResource(R.string.phoneAi_keyConfigured) +
                        (store.savedModel(provider)?.let { " · " + it } ?: "")
                } else {
                    stringResource(R.string.phoneAi_noKeyYet)
                },
                badge = if (hasKey && provider == active) {
                    stringResource(R.string.phoneAi_inUse)
                } else {
                    null
                },
                onClick = { onOpen(KeysPage.Provider(provider)) },
            )
        }
        Heading(stringResource(R.string.phoneAssets_heading))
        KeyRow(
            title = "Pixabay",
            subtitle = if (store.hasPixabayKey()) {
                stringResource(R.string.phoneAi_keyConfigured)
            } else {
                stringResource(R.string.phoneAi_noKeyYet)
            },
            badge = null,
            onClick = { onOpen(KeysPage.Pixabay) },
        )
        Heading(stringResource(R.string.phoneAgent_pairedAgents))
        if (pairedClients.isEmpty()) {
            Text(
                stringResource(R.string.phoneAi_noPairedAgents),
                color = Palette.muted, fontSize = 13.sp,
            )
        } else {
            pairedClients.forEach { client ->
                Row(
                    Modifier.fillMaxWidth().padding(vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(client.name, color = Palette.text, fontSize = 14.sp)
                        Text(
                            stringResource(R.string.phoneAi_pairedAgent),
                            color = Palette.muted, fontSize = 12.sp,
                        )
                    }
                    TextButton(onClick = { app.mcp.revokeClient(client.id) }) {
                        Text(stringResource(R.string.phoneAgent_revoke))
                    }
                }
            }
        }
    }
}

@Composable
private fun KeyRow(title: String, subtitle: String, badge: String?, onClick: () -> Unit) {
    Column {
        Row(
            Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(title, color = Palette.text, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                    badge?.let {
                        Spacer(Modifier.size(8.dp))
                        Text(
                            it, color = Palette.accent, fontSize = 11.sp, fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.clip(RoundedCornerShape(4.dp))
                                .background(Palette.raised)
                                .padding(horizontal = 8.dp, vertical = 2.dp),
                        )
                    }
                }
                Text(subtitle, color = Palette.muted, fontSize = 12.sp)
            }
            Text(">", color = Palette.muted, fontSize = 14.sp)
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(app.concat.editor.ui.theme.ConcatColors.line))
    }
}

@Composable
private fun Heading(text: String) = Text(
    "[+] " + text.uppercase(),
    color = Palette.text, fontSize = 12.sp, fontWeight = FontWeight.Bold,
    modifier = Modifier.padding(top = 16.dp, bottom = 2.dp),
)

/** One provider's page: paste -> validate -> choose a model -> saved. */
@Composable
private fun ProviderKeyPage(provider: AiProvider, onDone: () -> Unit) {
    val context = LocalContext.current
    val store = remember { ProviderStore(context) }
    val scope = rememberCoroutineScope()
    val client = remember { ChatClient() }
    var state by remember(provider) {
        mutableStateOf(KeyFlow.initial(store.hasKey(provider), store.savedModel(provider)))
    }
    var keyText by remember(provider) { mutableStateOf("") }
    var showKey by remember(provider) { mutableStateOf(false) }
    var manualModel by remember(provider) { mutableStateOf("") }
    var justSaved by remember(provider) { mutableStateOf(false) }
    var removed by remember(provider) { mutableStateOf(false) }
    var confirmingRemove by remember(provider) { mutableStateOf(false) }
    var testingSaved by remember(provider) { mutableStateOf(false) }
    var testStatus by remember(provider) { mutableStateOf<String?>(null) }
    var job by remember(provider) { mutableStateOf<Job?>(null) }
    var tick by remember(provider) { mutableIntStateOf(0) }
    // The key being validated, held only in memory: it reaches the
    // encrypted store when a model is chosen, never before.
    var pendingKey by remember(provider) { mutableStateOf<String?>(null) }
    // Which validation is current: a cancelled or superseded fetch
    // must not land its result (or its error) on a newer attempt.
    var validationGen by remember(provider) { mutableIntStateOf(0) }
    val keyWorks = stringResource(R.string.phoneAi_keyWorks)
    val removedText = stringResource(R.string.phoneAi_keyRemoved)
    // Reading `tick` re-reads the store after "use in the agent".
    @Suppress("UNUSED_EXPRESSION")
    tick

    fun dispatch(event: KeyFlowEvent) {
        state = KeyFlow.reduce(state, event)
    }

    fun fetchModels(key: String) {
        pendingKey = key
        val gen = ++validationGen
        job = scope.launch {
            try {
                val models = withContext(Dispatchers.IO) { client.listModels(provider, key) }
                if (gen != validationGen) return@launch
                // Validated: persist now, checked, before any model choice.
                if (!store.setKey(provider, key)) {
                    dispatch(KeyFlowEvent.ValidationFailed("key store write failed"))
                    return@launch
                }
                justSaved = true
                dispatch(KeyFlowEvent.ValidationSucceeded(models))
            } catch (error: CancellationException) {
                // Cancelling is not an error: the cancel action already
                // returned the flow to where it came from.
                throw error
            } catch (error: ProviderException) {
                if (gen != validationGen) return@launch
                if (error.message == ChatClient.CANCELLED) {
                    dispatch(KeyFlowEvent.CancelValidation)
                } else if (store.hasKey(provider)) {
                    // A failed fetch never demotes a saved key.
                    state = KeyFlow.initial(true, store.savedModel(provider))
                    testStatus = error.message
                } else {
                    dispatch(KeyFlowEvent.ValidationFailed(error.message ?: "provider"))
                }
            } catch (error: Exception) {
                if (gen != validationGen) return@launch
                if (store.hasKey(provider)) {
                    state = KeyFlow.initial(true, store.savedModel(provider))
                    testStatus = error.message
                } else {
                    dispatch(KeyFlowEvent.ValidationFailed(error.message ?: "network"))
                }
            }
        }
    }

    fun cancelValidation() {
        validationGen++
        client.cancel()
        job?.cancel()
        pendingKey = null
        dispatch(KeyFlowEvent.CancelValidation)
    }

    fun validatePasted() {
        val key = keyText.trim()
        dispatch(KeyFlowEvent.SubmitKey(blank = key.isEmpty()))
        if (state is KeyFlowState.Validating) fetchModels(key)
    }

    fun choose(modelId: String, manual: Boolean) {
        dispatch(
            if (manual) KeyFlowEvent.ChooseManualModel(modelId)
            else KeyFlowEvent.ChooseModel(modelId),
        )
        val saved = state as? KeyFlowState.Saved ?: return
        if (!store.setModel(provider, saved.model)) {
            testStatus = "model store write failed"
            return
        }
        store.provider = provider
        pendingKey = null
        keyText = ""
        justSaved = true
        removed = false
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        TextButton(onClick = onDone) {
            Icon(ConcatIcons.ChevronLeft, contentDescription = null, tint = Palette.accent)
            Text(stringResource(R.string.phoneCommon_back))
        }
        Text(
            stringResource(R.string.phoneAi_providers).uppercase(),
            color = Palette.muted, fontSize = 11.sp, fontWeight = FontWeight.SemiBold,
        )
        Text(provider.label, color = Palette.text, fontSize = 20.sp, fontWeight = FontWeight.SemiBold)

        when (val current = state) {
            KeyFlowState.NoKey, is KeyFlowState.Invalid -> {
                if (current is KeyFlowState.Invalid) {
                    ErrorCard(current.message)
                    Text(
                        stringResource(R.string.phoneAi_invalidHint),
                        color = Palette.muted, fontSize = 12.sp,
                    )
                }
                if (removed) {
                    Text(
                        stringResource(R.string.phoneAi_keyRemoved),
                        color = Palette.muted, fontSize = 13.sp,
                    )
                }
                if (store.hasKey(provider)) {
                    Text(
                        stringResource(R.string.phoneAi_replacingNote),
                        color = Palette.muted, fontSize = 12.sp,
                    )
                }
                Text(
                    stringResource(R.string.phoneAi_keyWhere, provider.keyPage),
                    color = Palette.muted, fontSize = 12.sp,
                )
                OutlinedTextField(
                    value = keyText,
                    onValueChange = { keyText = it },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    visualTransformation = if (showKey) {
                        VisualTransformation.None
                    } else {
                        PasswordVisualTransformation()
                    },
                    placeholder = { Text(stringResource(R.string.phoneAi_keyPlaceholder)) },
                    trailingIcon = {
                        IconButton(onClick = { showKey = !showKey }) {
                            Icon(
                                if (showKey) ConcatIcons.EyeOff else ConcatIcons.Eye,
                                contentDescription = stringResource(
                                    if (showKey) R.string.phoneAi_hideKey else R.string.phoneAi_showKey,
                                ),
                                tint = Palette.muted,
                            )
                        }
                    },
                )
                Button(
                    enabled = keyText.isNotBlank(),
                    onClick = ::validatePasted,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        stringResource(
                            if (current is KeyFlowState.Invalid) {
                                R.string.phoneAi_retry
                            } else {
                                R.string.phoneAi_validateAndFetch
                            },
                        ),
                    )
                }
                Text(
                    stringResource(R.string.phoneAi_validateNote),
                    color = Palette.muted, fontSize = 12.sp,
                )
                SuggestedModels(provider, emptySet(), onChoose = null)
            }
            is KeyFlowState.Validating -> {
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(4.dp))
                        .background(Palette.surface).padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    CircularProgressIndicator(Modifier.size(22.dp), color = Palette.accent)
                    Text(
                        stringResource(R.string.phoneAi_validating, provider.label),
                        color = Palette.text, fontSize = 14.sp,
                        modifier = Modifier.weight(1f),
                    )
                    OutlinedButton(shape = RoundedCornerShape(4.dp), onClick = {
                        cancelValidation()
                        state = KeyFlow.initial(store.hasKey(provider), store.savedModel(provider))
                    }) { Text(stringResource(R.string.common_cancel)) }
                }
            }
            is KeyFlowState.Valid -> {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        ConcatIcons.Check, contentDescription = null,
                        tint = Palette.accent, modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.size(6.dp))
                    Text(
                        stringResource(R.string.phoneAi_keyValidModels, current.models.size),
                        color = Palette.text, fontSize = 14.sp,
                    )
                }
                Text(
                    stringResource(R.string.phoneAi_model),
                    color = Palette.muted, fontSize = 12.sp,
                )
                if (current.keySaved) {
                    Text(
                        stringResource(R.string.phoneAi_keySaved),
                        color = Palette.accent, fontSize = 13.sp,
                    )
                }
                SuggestedModels(provider, current.models.map { it.id }.toSet()) {
                    choose(it, manual = false)
                }
                ModelDropdown(
                    currentModel = store.savedModel(provider)
                        ?.takeIf { id -> current.models.any { it.id == id } } ?: "",
                    models = current.models,
                    onChoose = { choose(it, manual = false) },
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    stringResource(R.string.phoneAi_manualModel),
                    color = Palette.muted, fontSize = 12.sp,
                )
                OutlinedTextField(
                    value = manualModel,
                    onValueChange = { manualModel = it },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    placeholder = { Text(stringResource(R.string.phoneAi_model)) },
                )
                OutlinedButton(
                    enabled = manualModel.isNotBlank(),
                    onClick = { choose(manualModel, manual = true) },
                    modifier = Modifier.fillMaxWidth(),
                ) { Text(stringResource(R.string.phoneAi_useThisModel)) }
            }
            KeyFlowState.KeySaved -> {
                Text(
                    stringResource(R.string.phoneAi_keySaved),
                    color = Palette.accent, fontSize = 14.sp,
                    fontWeight = FontWeight.Medium,
                )
                testStatus?.let { Text(it, color = Palette.muted, fontSize = 12.sp) }
                Button(
                    shape = RoundedCornerShape(4.dp),
                    onClick = {
                        dispatch(KeyFlowEvent.FetchModels)
                        if (state == KeyFlowState.Validating) {
                            store.key(provider)?.let { fetchModels(it) }
                                ?: dispatch(KeyFlowEvent.ValidationFailed(removedText))
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) { Text(stringResource(R.string.phoneAi_changeModel)) }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(onClick = { dispatch(KeyFlowEvent.ReplaceKey) }) {
                        Text(stringResource(R.string.phoneAi_replaceKey))
                    }
                    TextButton(onClick = { confirmingRemove = true }) {
                        Text(stringResource(R.string.phoneAi_removeKey))
                    }
                }
            }
            is KeyFlowState.Saved -> {
                Column(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(4.dp))
                        .background(Palette.surface).padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            ConcatIcons.Check, contentDescription = null,
                            tint = Palette.accent, modifier = Modifier.size(18.dp),
                        )
                        Spacer(Modifier.size(6.dp))
                        Text(
                            stringResource(
                                if (justSaved) R.string.phoneAi_keySaved
                                else R.string.phoneAi_keyConfigured,
                            ),
                            color = Palette.text, fontSize = 14.sp,
                            fontWeight = FontWeight.Medium,
                        )
                        if (store.provider == provider) {
                            Spacer(Modifier.size(8.dp))
                            Text(
                                stringResource(R.string.phoneAi_inUse),
                                color = Palette.accent, fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.clip(RoundedCornerShape(4.dp))
                                    .background(Palette.raised)
                                    .padding(horizontal = 8.dp, vertical = 2.dp),
                            )
                        }
                    }
                    Text(
                        stringResource(R.string.phoneAi_currentModel, current.model),
                        color = Palette.muted, fontSize = 13.sp,
                    )
                }
                if (store.provider != provider) {
                    Button(shape = RoundedCornerShape(4.dp), onClick = {
                            store.provider = provider
                            tick++ // the badge moves to this provider
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text(stringResource(R.string.phoneAi_useInAgent)) }
                }
                ModelDropdown(
                    currentModel = current.model,
                    models = emptyList(),
                    onOpen = {
                        justSaved = false
                        testStatus = null
                        dispatch(KeyFlowEvent.FetchModels)
                        if (state is KeyFlowState.Validating) {
                            store.key(provider)?.let { fetchModels(it) }
                                ?: dispatch(KeyFlowEvent.ValidationFailed(removedText))
                        }
                    },
                    onChoose = { choose(it, manual = false) },
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(shape = RoundedCornerShape(4.dp), onClick = {
                        justSaved = false
                        testStatus = null
                        dispatch(KeyFlowEvent.FetchModels)
                        if (state is KeyFlowState.Validating) {
                            store.key(provider)?.let { fetchModels(it) }
                                ?: dispatch(KeyFlowEvent.ValidationFailed(removedText))
                        }
                    }) { Text(stringResource(R.string.phoneAi_changeModel)) }
                    OutlinedButton(
                        enabled = !testingSaved,
                        onClick = {
                            testingSaved = true
                            testStatus = null
                            scope.launch {
                                testStatus = try {
                                    val key = store.key(provider)
                                    if (key.isNullOrBlank()) {
                                        removedText
                                    } else {
                                        withContext(Dispatchers.IO) {
                                            ChatClient().test(provider, key, current.model)
                                        }
                                        keyWorks
                                    }
                                } catch (error: CancellationException) {
                                    throw error
                                } catch (error: Exception) {
                                    error.message
                                } finally {
                                    testingSaved = false
                                }
                            }
                        },
                    ) {
                        Text(
                            stringResource(
                                if (testingSaved) R.string.phoneAi_testing
                                else R.string.phoneAi_testKey,
                            ),
                        )
                    }
                }
                testStatus?.let { Text(it, color = Palette.muted, fontSize = 12.sp) }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(onClick = {
                        justSaved = false
                        testStatus = null
                        dispatch(KeyFlowEvent.ReplaceKey)
                    }) { Text(stringResource(R.string.phoneAi_replaceKey)) }
                    TextButton(onClick = { confirmingRemove = true }) {
                        Text(stringResource(R.string.phoneAi_removeKey))
                    }
                }
            }
        }
    }

    if (confirmingRemove) {
        AlertDialog(
            onDismissRequest = { confirmingRemove = false },
            confirmButton = {
                TextButton(onClick = {
                    confirmingRemove = false
                    store.removeKey(provider)
                    dispatch(KeyFlowEvent.RemoveKey)
                    justSaved = false
                    removed = true
                }) { Text(stringResource(R.string.phoneAi_removeKey)) }
            },
            dismissButton = {
                TextButton(onClick = { confirmingRemove = false }) {
                    Text(stringResource(R.string.common_cancel))
                }
            },
            text = { Text(stringResource(R.string.phoneAi_removeQuestion, provider.label)) },
        )
    }
}

/** The Pixabay key's page: paste, validate, saved by the validation. */
@Composable
private fun PixabayKeyPage(onDone: () -> Unit) {
    val context = LocalContext.current
    val store = remember { ProviderStore(context) }
    val scope = rememberCoroutineScope()
    var hasKey by remember { mutableStateOf(store.hasPixabayKey()) }
    var keyText by remember { mutableStateOf("") }
    var showKey by remember { mutableStateOf(false) }
    var validating by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var justSaved by remember { mutableStateOf(false) }
    var removed by remember { mutableStateOf(false) }
    var confirmingRemove by remember { mutableStateOf(false) }
    var validationGen by remember { mutableIntStateOf(0) }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        TextButton(onClick = onDone) {
            Icon(ConcatIcons.ChevronLeft, contentDescription = null, tint = Palette.accent)
            Text(stringResource(R.string.phoneCommon_back))
        }
        Text(
            stringResource(R.string.phoneAssets_heading).uppercase(),
            color = Palette.muted, fontSize = 11.sp, fontWeight = FontWeight.SemiBold,
        )
        Text("Pixabay", color = Palette.text, fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
        Text(
            stringResource(R.string.phoneAssets_pixabayNote),
            color = Palette.muted, fontSize = 13.sp,
        )
        if (hasKey && keyText.isEmpty() && !validating) {
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(4.dp))
                    .background(Palette.surface).padding(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    ConcatIcons.Check, contentDescription = null,
                    tint = Palette.accent, modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.size(6.dp))
                Text(
                    stringResource(
                        if (justSaved) R.string.phoneAi_keySaved
                        else R.string.phoneAi_keyConfigured,
                    ),
                    color = Palette.text, fontSize = 14.sp, fontWeight = FontWeight.Medium,
                )
            }
        }
        if (removed) {
            Text(
                stringResource(R.string.phoneAi_keyRemoved),
                color = Palette.muted, fontSize = 13.sp,
            )
        }
        error?.let { ErrorCard(it) }
        Text(
            stringResource(R.string.phoneAi_keyWhere, "pixabay.com/api/docs/"),
            color = Palette.muted, fontSize = 12.sp,
        )
        OutlinedTextField(
            value = keyText,
            onValueChange = { keyText = it },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            enabled = !validating,
            visualTransformation = if (showKey) {
                VisualTransformation.None
            } else {
                PasswordVisualTransformation()
            },
            placeholder = {
                Text(
                    stringResource(
                        if (hasKey) R.string.phoneAi_replaceKeyPlaceholder
                        else R.string.phoneAi_keyPlaceholder,
                    ),
                )
            },
            trailingIcon = {
                IconButton(onClick = { showKey = !showKey }) {
                    Icon(
                        if (showKey) ConcatIcons.EyeOff else ConcatIcons.Eye,
                        contentDescription = stringResource(
                            if (showKey) R.string.phoneAi_hideKey else R.string.phoneAi_showKey,
                        ),
                        tint = Palette.muted,
                    )
                }
            },
        )
        Button(
            enabled = keyText.isNotBlank() && !validating,
            onClick = {
                val key = keyText.trim()
                validating = true
                error = null
                val gen = ++validationGen
                scope.launch {
                    try {
                        withContext(Dispatchers.IO) {
                            AssetsClient.testPixabay(key, context.cacheDir)
                        }
                        if (gen != validationGen) return@launch
                        // Saved as a consequence of validating, like the
                        // providers: a key that fails is never stored.
                        store.setPixabayKey(key)
                        hasKey = true
                        keyText = ""
                        justSaved = true
                        removed = false
                    } catch (failure: CancellationException) {
                        throw failure
                    } catch (failure: AssetException) {
                        if (gen == validationGen) error = failure.message
                    } catch (failure: Exception) {
                        if (gen == validationGen) error = failure.message
                    } finally {
                        if (gen == validationGen) validating = false
                    }
                }
            },
            modifier = Modifier.fillMaxWidth(),
        ) {
            if (validating) {
                CircularProgressIndicator(Modifier.size(18.dp), color = Palette.text)
                Spacer(Modifier.size(8.dp))
            }
            Text(
                stringResource(
                    if (validating) R.string.phoneAi_validatingPixabay
                    else R.string.phoneAi_validateAndSave,
                ),
            )
        }
        if (hasKey) {
            TextButton(
                enabled = !validating,
                onClick = { confirmingRemove = true },
            ) { Text(stringResource(R.string.phoneAi_removeKey)) }
        }
    }

    if (confirmingRemove) {
        AlertDialog(
            onDismissRequest = { confirmingRemove = false },
            confirmButton = {
                TextButton(onClick = {
                    confirmingRemove = false
                    store.removePixabayKey()
                    hasKey = false
                    justSaved = false
                    removed = true
                }) { Text(stringResource(R.string.phoneAi_removeKey)) }
            },
            dismissButton = {
                TextButton(onClick = { confirmingRemove = false }) {
                    Text(stringResource(R.string.common_cancel))
                }
            },
            text = { Text(stringResource(R.string.phoneAi_removeQuestion, "Pixabay")) },
        )
    }
}

@Composable
private fun ErrorCard(message: String) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(4.dp))
            .background(Palette.raised).padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(
            ConcatIcons.Alert, contentDescription = null,
            tint = Palette.accent, modifier = Modifier.size(20.dp),
        )
        Text(message, color = Palette.text, fontSize = 13.sp, modifier = Modifier.weight(1f))
    }
}

/** Suggested models, visible before choosing; tappable once validated. */
@Composable
private fun SuggestedModels(
    provider: AiProvider,
    available: Set<String>,
    onChoose: ((String) -> Unit)?,
) {
    Text(
        stringResource(R.string.phoneAi_model),
        color = Palette.muted, fontSize = 12.sp,
    )
    for (id in provider.models) {
        val enabled = onChoose != null && id in available
        Row(
            Modifier.fillMaxWidth()
                .clickable(enabled = enabled) { onChoose?.invoke(id) }
                .padding(vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                id,
                color = if (enabled || onChoose == null) Palette.text else Palette.muted,
                fontSize = 13.sp, modifier = Modifier.weight(1f),
            )
            if (enabled) Text(">", color = Palette.muted, fontSize = 13.sp)
        }
        Box(
            Modifier.fillMaxWidth().height(1.dp)
                .background(app.concat.editor.ui.theme.ConcatColors.line),
        )
    }
}
