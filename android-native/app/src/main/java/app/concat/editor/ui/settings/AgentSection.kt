// SPDX-License-Identifier: AGPL-3.0-or-later
// SPDX-FileCopyrightText: 2026 Orivaldo de Holanda Gama

package app.concat.editor.ui.settings

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.concat.editor.agent.McpService
import app.concat.editor.agent.PairingQr
import app.concat.editor.agent.SocialPresets
import app.concat.editor.concat
import app.concat.editor.export.ExportState
import app.concat.editor.ui.Palette

/**
 * JamboCut's agent section: the MCP remote control (opt-in, token pairing,
 * revocation) and the social export presets with Android sharing. Labels
 * are the fork's own, in Portuguese, until they join the locale files.
 */
@Composable
fun AgentSection() {
    val context = LocalContext.current
    val app = context.concat
    val status by app.mcp.status.collectAsStateWithLifecycle()
    val pendingPair by app.mcp.pendingPair.collectAsStateWithLifecycle()
    val pairedClients by app.mcp.pairedClients.collectAsStateWithLifecycle()
    val export by app.exports.state.collectAsStateWithLifecycle()
    var caption by remember { mutableStateOf("") }
    var copied by remember { mutableStateOf<String?>(null) }

    fun copy(label: String, value: String) {
        context.getSystemService(ClipboardManager::class.java)
            .setPrimaryClip(ClipData.newPlainText(label, value))
        copied = label
    }

    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Palette.surface).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Controle remoto (MCP)", color = Palette.text, fontSize = 15.sp)
                Text(
                    "Um agente (Muse, Claude, Codex…) edita aqui pelo token. Desligado por padrão.",
                    color = Palette.muted,
                    fontSize = 12.sp,
                )
            }
            Switch(
                checked = status.running,
                onCheckedChange = { on ->
                    if (on) {
                        ContextCompat.startForegroundService(
                            context,
                            Intent(context, McpService::class.java),
                        )
                    } else {
                        context.startService(
                            Intent(context, McpService::class.java).setAction(McpService.ACTION_STOP),
                        )
                    }
                },
            )
        }
        status.error?.let { Text(it, color = Palette.muted, fontSize = 12.sp) }
        if (status.running) {
            val endpoint = status.endpoint ?: app.mcp.endpoint()
            Text(
                endpoint ?: "Sem rede local: conecte no Wi-Fi ou no Tailscale.",
                color = Palette.text,
                fontSize = 13.sp,
                fontFamily = FontFamily.Monospace,
            )
            Text(
                "Pedidos atendidos: ${status.requests}" +
                    (status.lastMethod?.let { " · último: $it" } ?: ""),
                color = Palette.muted,
                fontSize = 12.sp,
            )
            Text(
                "HTTP puro na rede local: alcance de fora só por túnel/Tailscale, nunca exponha direto.",
                color = Palette.muted,
                fontSize = 12.sp,
            )
            val qr = remember(endpoint) {
                endpoint?.let { PairingQr.bitmap(PairingQr.payload(it)) }
            }
            if (qr != null) {
                Text("Parear pelo QR", color = Palette.text, fontSize = 14.sp)
                Image(
                    bitmap = qr.asImageBitmap(),
                    contentDescription = "QR code de pareamento do JamboCut",
                    modifier = Modifier
                        .align(Alignment.CenterHorizontally)
                        .size(192.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(Color.White)
                        .padding(8.dp),
                )
                Text(
                    "Aponte a câmera do cliente/agente para o QR: ele só aprende " +
                        "onde pedir o pareamento neste aparelho.",
                    color = Palette.muted,
                    fontSize = 12.sp,
                )
                Text(
                    "O QR não dá acesso e não contém token. O pareamento só " +
                        "vale depois que você aprovar aqui no aparelho.",
                    color = Palette.muted,
                    fontSize = 12.sp,
                )
            }
        }
        pendingPair?.let { pending ->
            Text(
                "Permitir que ${pending.client} controle o JamboCut?",
                color = Palette.text,
                fontSize = 14.sp,
            )
            Text(
                "Só permita se foi você que pediu o pareamento. O pedido expira em 2 minutos.",
                color = Palette.muted,
                fontSize = 12.sp,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { app.mcp.decidePair(true) }) { Text("Permitir") }
                OutlinedButton(onClick = { app.mcp.decidePair(false) }) { Text("Negar") }
            }
        }
        if (pairedClients.isNotEmpty()) {
            Text("Agentes pareados", color = Palette.text, fontSize = 14.sp)
            pairedClients.forEach { client ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(client.name, color = Palette.text, fontSize = 13.sp, modifier = Modifier.weight(1f))
                    TextButton(onClick = { app.mcp.revokeClient(client.id) }) { Text("Revogar") }
                }
            }
        }
        Text(
            "Pareamento: o agente pede acesso e você aprova aqui ou na notificação, sem copiar token.",
            color = Palette.muted,
            fontSize = 12.sp,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { copy("token", app.mcp.token()) }) {
                Text(if (copied == "token") "Token copiado" else "Copiar token")
            }
            OutlinedButton(onClick = { app.mcp.revoke() }) {
                Text("Revogar token")
            }
        }
        Text(
            "Revogar troca o token e desliga o servidor; agentes antigos perdem o acesso.",
            color = Palette.muted,
            fontSize = 12.sp,
        )
    }

    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Palette.surface).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text("Exportar para redes sociais", color = Palette.text, fontSize = 15.sp)
        SocialPresets.all.forEach { preset ->
            Column {
                Text(
                    "${preset.label} · ${preset.width}×${preset.height} · ${preset.fps} fps",
                    color = Palette.text,
                    fontSize = 13.sp,
                )
                Text(preset.safeArea, color = Palette.muted, fontSize = 12.sp)
            }
        }
        OutlinedTextField(
            value = caption,
            onValueChange = { caption = it },
            label = { Text("Legenda e hashtags") },
            modifier = Modifier.fillMaxWidth(),
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(
                onClick = { copy("legenda", caption) },
                enabled = caption.isNotBlank(),
            ) {
                Text(if (copied == "legenda") "Legenda copiada" else "Copiar legenda")
            }
            val done = export as? ExportState.Done
            OutlinedButton(
                onClick = {
                    if (done != null) {
                        context.startActivity(SocialPresets.shareIntent(context, done, caption))
                    }
                },
                enabled = done != null,
            ) {
                Text("Compartilhar último vídeo")
            }
        }
        Text(
            "Nada publica sozinho: você confirma a postagem no app da rede.",
            color = Palette.muted,
            fontSize = 12.sp,
        )
        TextButton(onClick = { caption = "" }, enabled = caption.isNotBlank()) {
            Text("Limpar legenda")
        }
    }
}
