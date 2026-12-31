// SPDX-License-Identifier: AGPL-3.0-or-later
// SPDX-FileCopyrightText: 2026 Orivaldo de Holanda Gama

package app.concat.editor.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.concat.editor.R
import app.concat.editor.agent.AiProvider
import app.concat.editor.agent.ChatClient
import app.concat.editor.agent.ProviderException
import app.concat.editor.agent.ProviderStore
import app.concat.editor.ui.Palette
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * JamboCut's AI providers (Fase 2): pick Grok, OpenAI, OpenRouter,
 * Gemini or NVIDIA, paste your own API key (BYOK, encrypted with the Android
 * Keystore), choose the model and test the key with one small call.
 * A consumer subscription is not API credit; the note says so.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ProvidersSection() {
    val context = LocalContext.current
    val store = remember { ProviderStore(context) }
    val scope = rememberCoroutineScope()
    var provider by remember { mutableStateOf(store.provider) }
    var model by remember(provider) { mutableStateOf(store.model(provider)) }
    var keyText by remember(provider) { mutableStateOf("") }
    var hasKey by remember(provider) { mutableStateOf(store.hasKey(provider)) }
    var status by remember(provider) { mutableStateOf<String?>(null) }
    var testing by remember { mutableStateOf(false) }
    val keySaved = stringResource(R.string.phoneAi_keySaved)
    val keyWorks = stringResource(R.string.phoneAi_keyWorks)
    val keyRemoved = stringResource(R.string.phoneAi_keyRemoved)

    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
            .background(Palette.surface).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(stringResource(R.string.phoneAi_providers), color = Palette.text, fontSize = 15.sp)
        Text(stringResource(R.string.phoneAi_byokNote), color = Palette.muted, fontSize = 12.sp)
        for (candidate in AiProvider.entries) {
            Row(
                Modifier.fillMaxWidth().clickable {
                    provider = candidate
                    store.provider = candidate
                },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                RadioButton(
                    selected = provider == candidate,
                    onClick = {
                        provider = candidate
                        store.provider = candidate
                    },
                )
                Text(candidate.label, color = Palette.text, fontSize = 14.sp)
                if (store.hasKey(candidate)) {
                    Text(
                        "  " + stringResource(R.string.phoneAi_keyConfigured),
                        color = Palette.muted, fontSize = 12.sp,
                    )
                }
            }
        }
        Text(stringResource(R.string.phoneAi_model), color = Palette.muted, fontSize = 12.sp)
        OutlinedTextField(
            value = model,
            onValueChange = {
                model = it
                store.setModel(provider, it)
            },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
        )
        // Model ids can be long (NVIDIA's especially): wrap, don't squeeze.
        FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            for (suggested in provider.models) {
                TextButton(onClick = {
                    model = suggested
                    store.setModel(provider, suggested)
                }) { Text(suggested, fontSize = 11.sp) }
            }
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
            visualTransformation = PasswordVisualTransformation(),
            placeholder = {
                Text(
                    if (hasKey) {
                        stringResource(R.string.phoneAi_keyConfigured)
                    } else {
                        stringResource(R.string.phoneAi_keyPlaceholder)
                    },
                )
            },
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(
                enabled = keyText.isNotBlank() && !testing,
                onClick = {
                    store.setKey(provider, keyText)
                    keyText = ""
                    hasKey = true
                    status = keySaved
                },
            ) { Text(stringResource(R.string.phoneAi_saveKey)) }
            OutlinedButton(
                enabled = hasKey && !testing,
                onClick = {
                    testing = true
                    status = null
                    scope.launch {
                        status = try {
                            val key = store.key(provider)
                            if (key.isNullOrBlank()) {
                                keyRemoved
                            } else {
                                withContext(Dispatchers.IO) {
                                    ChatClient().test(provider, key, model.trim())
                                }
                                keyWorks
                            }
                        } catch (error: ProviderException) {
                            error.message
                        } catch (error: Exception) {
                            error.message
                        } finally {
                            testing = false
                        }
                    }
                },
            ) {
                Text(
                    if (testing) {
                        stringResource(R.string.phoneAi_testing)
                    } else {
                        stringResource(R.string.phoneAi_testKey)
                    },
                )
            }
            if (hasKey) {
                TextButton(
                    enabled = !testing,
                    onClick = {
                        store.removeKey(provider)
                        hasKey = false
                        status = keyRemoved
                    },
                ) { Text(stringResource(R.string.phoneAi_removeKey)) }
            }
        }
        status?.let { Text(it, color = Palette.muted, fontSize = 12.sp) }
    }
}
