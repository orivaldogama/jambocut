// SPDX-License-Identifier: AGPL-3.0-or-later

package app.concat.editor.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.concat.editor.BuildConfig
import app.concat.editor.agent.Updater
import app.concat.editor.ui.Palette
import java.io.File
import kotlinx.coroutines.launch

/**
 * JamboCut updates from the fork's GitHub releases. Checks when Settings
 * opens and on demand; downloads and installs only on the user's tap.
 * Labels are pt-BR for now, like the agent section.
 */
@Composable
fun UpdateSection() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var state by remember { mutableStateOf<Updater.Check?>(null) }
    var checking by remember { mutableStateOf(false) }
    var progress by remember { mutableStateOf<Float?>(null) }
    var downloaded by remember { mutableStateOf<File?>(null) }
    var error by remember { mutableStateOf<String?>(null) }

    fun verify() {
        if (checking) return
        checking = true
        error = null
        scope.launch {
            state = Updater.check()
            checking = false
        }
    }

    LaunchedEffect(Unit) { verify() }

    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Palette.surface).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            "Versão instalada: ${BuildConfig.VERSION_NAME}",
            color = Palette.muted,
            fontSize = 13.sp,
        )
        when {
            checking -> Text("Verificando atualização…", color = Palette.muted, fontSize = 13.sp)
            state is Updater.Check.UpToDate ->
                Text("Você já está na versão mais nova.", color = Palette.text, fontSize = 14.sp)
            state is Updater.Check.Failed ->
                Text((state as Updater.Check.Failed).message, color = Palette.muted, fontSize = 13.sp)
            state is Updater.Check.Available -> {
                val release = (state as Updater.Check.Available).release
                Text(
                    "Versão nova: ${release.name}",
                    color = Palette.text,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 15.sp,
                )
                if (release.notes.isNotBlank()) {
                    Text(release.notes, color = Palette.muted, fontSize = 13.sp)
                }
                val mb = release.apkSize / (1024 * 1024)
                if (mb > 0) Text("Download de $mb MB.", color = Palette.muted, fontSize = 12.sp)
                progress?.let {
                    LinearProgressIndicator(progress = { it }, modifier = Modifier.fillMaxWidth())
                    Text("Baixando… ${(it * 100).toInt()}%", color = Palette.muted, fontSize = 12.sp)
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    when {
                        downloaded != null -> OutlinedButton(onClick = {
                            if (Updater.canInstall(context)) {
                                context.startActivity(Updater.installIntent(context, downloaded!!))
                            } else {
                                context.startActivity(Updater.installPermissionIntent(context))
                            }
                        }) {
                            Text(
                                if (Updater.canInstall(context)) "Instalar atualização"
                                else "Permitir instalar e atualizar",
                            )
                        }
                        progress == null -> OutlinedButton(onClick = {
                            error = null
                            progress = 0f
                            scope.launch {
                                try {
                                    downloaded = Updater.download(context, release) { progress = it }
                                } catch (_: Exception) {
                                    error = "O download falhou. Confira a internet e tente de novo."
                                }
                                progress = null
                            }
                        }) { Text("Baixar atualização") }
                    }
                }
                if (downloaded != null && !Updater.canInstall(context)) {
                    Text(
                        "O Android vai pedir permissão para o JamboCut instalar a atualização. " +
                            "Depois de permitir, volte aqui e toque em instalar.",
                        color = Palette.muted,
                        fontSize = 12.sp,
                    )
                }
            }
        }
        error?.let { Text(it, color = Palette.muted, fontSize = 13.sp) }
        Spacer(Modifier.height(2.dp))
        OutlinedButton(onClick = { verify() }, enabled = !checking && progress == null) {
            Text("Verificar atualização")
        }
    }
}
