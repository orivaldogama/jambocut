// SPDX-License-Identifier: AGPL-3.0-or-later
// SPDX-FileCopyrightText: 2026 Orivaldo de Holanda Gama

package app.concat.editor.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.concat.editor.R
import app.concat.editor.agent.AssetException
import app.concat.editor.agent.AssetsClient
import app.concat.editor.agent.ProviderStore
import app.concat.editor.ui.Palette
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The Pixabay key for the editor's Assets panel: the user's own free
 * key (BYOK), encrypted with the Android Keystore like the AI
 * providers' keys. Openverse sound and pictures need no key and keep
 * working without this one; Pixabay adds its pictures and videos.
 */
@Composable
fun AssetsSection() {
    val context = LocalContext.current
    val store = remember { ProviderStore(context) }
    val scope = rememberCoroutineScope()
    var keyText by remember { mutableStateOf("") }
    var hasKey by remember { mutableStateOf(store.hasPixabayKey()) }
    var status by remember { mutableStateOf<String?>(null) }
    var testing by remember { mutableStateOf(false) }
    val keySaved = stringResource(R.string.phoneAi_keySaved)
    val keyWorks = stringResource(R.string.phoneAi_keyWorks)
    val keyRemoved = stringResource(R.string.phoneAi_keyRemoved)

    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
            .background(Palette.surface).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(stringResource(R.string.phoneAssets_pixabayNote), color = Palette.muted, fontSize = 12.sp)
        Text(
            stringResource(R.string.phoneAi_keyWhere, "pixabay.com/api/docs/"),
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
                    store.setPixabayKey(keyText)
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
                            val key = store.pixabayKey()
                            if (key.isNullOrBlank()) {
                                keyRemoved
                            } else {
                                withContext(Dispatchers.IO) {
                                    AssetsClient.testPixabay(key, context.cacheDir)
                                }
                                keyWorks
                            }
                        } catch (error: AssetException) {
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
                        store.removePixabayKey()
                        hasKey = false
                        status = keyRemoved
                    },
                ) { Text(stringResource(R.string.phoneAi_removeKey)) }
            }
        }
        status?.let { Text(it, color = Palette.muted, fontSize = 12.sp) }
    }
}
