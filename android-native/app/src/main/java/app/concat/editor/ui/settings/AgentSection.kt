// SPDX-License-Identifier: AGPL-3.0-or-later
// SPDX-FileCopyrightText: 2026 Orivaldo de Holanda Gama

package app.concat.editor.ui.settings

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.concat.editor.R
import app.concat.editor.agent.McpService
import app.concat.editor.agent.needsNotificationPermission
import app.concat.editor.agent.rememberNotificationPermissionRequester
import app.concat.editor.agent.PairingQr
import app.concat.editor.concat
import app.concat.editor.ui.Palette
import app.concat.editor.ui.icons.ConcatIcons
import app.concat.editor.ui.components.ConcatIcon
import app.concat.editor.ui.theme.ConcatColors

/**
 * Agent and connection, as approved: connection row, state, paired
 * agents, pair a new one. No wall of explanation; the QR and the
 * endpoint only appear inside the pairing sheet the user opens.
 */
@Composable
fun AgentConnectionSection() {
    val context = LocalContext.current
    val app = context.concat
    val status by app.mcp.status.collectAsStateWithLifecycle()
    val pendingPair by app.mcp.pendingPair.collectAsStateWithLifecycle()
    val pairedClients by app.mcp.pairedClients.collectAsStateWithLifecycle()
    var pairing by remember { mutableStateOf(false) }
    var copied by remember { mutableStateOf(false) }
    // Read fresh when the pairing sheet opens: the network (and with
    // it the address) may have changed since the server started.
    var pairingEndpoint by remember { mutableStateOf<String?>(null) }

    val askNotifications = rememberNotificationPermissionRequester { }
    fun setRunning(on: Boolean) {
        if (on) {
            // Pairing approval arrives as a notification; ask before
            // it is needed, but start either way (the in-app card works).
            if (needsNotificationPermission(context)) askNotifications()
            ContextCompat.startForegroundService(context, Intent(context, McpService::class.java))
        } else {
            pairing = false
            copied = false
            context.startService(Intent(context, McpService::class.java).setAction(McpService.ACTION_STOP))
        }
    }

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(0.dp)) {
        // Connection row: [x] when on, tap toggles.
        Row(
            Modifier.fillMaxWidth().clickable { setRunning(!status.running) }
                .padding(vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(
                Modifier.size(40.dp).clip(RoundedCornerShape(4.dp))
                    .background(ConcatColors.raised),
                contentAlignment = Alignment.Center,
            ) {
                ConcatIcon(ConcatIcons.Waveform, tint = Palette.accent, size = 20.dp)
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(stringResource(R.string.phoneAgent_remoteControl), color = Palette.text, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                Text(
                    stringResource(
                        if (status.running) R.string.phoneSettings_agentOn
                        else R.string.phoneSettings_agentOff,
                    ),
                    color = Palette.muted, fontSize = 12.sp,
                )
            }
            Text(
                if (status.running) "[x]" else "[ ]",
                color = Palette.accent, fontWeight = FontWeight.Bold, fontSize = 15.sp,
                modifier = Modifier.border(1.dp, Palette.accent, RoundedCornerShape(4.dp))
                    .padding(horizontal = 10.dp, vertical = 6.dp),
            )
        }
        Hairline()
        status.error?.let {
            Text(it, color = ConcatColors.danger, fontSize = 12.sp, modifier = Modifier.padding(vertical = 8.dp))
        }
        // State row.
        Row(
            Modifier.fillMaxWidth().padding(vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(stringResource(R.string.phoneAgent_state), color = Palette.text, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                Text(
                    status.lastMethod?.let {
                        stringResource(R.string.phoneAgent_requestsServedLast, status.requests, it)
                    } ?: stringResource(R.string.phoneAgent_requestsServed, status.requests),
                    color = Palette.muted, fontSize = 12.sp,
                )
            }
            Text(
                if (status.running) "■ " + stringResource(R.string.phoneAgent_online)
                else stringResource(R.string.phoneAgent_offline),
                color = if (status.running) ConcatColors.green else Palette.muted,
                fontSize = 12.sp, fontWeight = FontWeight.Bold,
                modifier = Modifier.clip(RoundedCornerShape(4.dp))
                    .background(ConcatColors.raised)
                    .padding(horizontal = 8.dp, vertical = 4.dp),
            )
        }
        Hairline()

        pendingPair?.let { pending ->
            Column(Modifier.fillMaxWidth().padding(vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.phoneAgent_pairQuestion, pending.client), color = Palette.text, fontSize = 14.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(shape = RoundedCornerShape(4.dp), onClick = { app.mcp.decidePair(pending.id, true) }, modifier = Modifier.weight(1f)) {
                        Text(stringResource(R.string.phoneAgent_allow))
                    }
                    OutlinedButton(shape = RoundedCornerShape(4.dp), onClick = { app.mcp.decidePair(pending.id, false) }, modifier = Modifier.weight(1f)) {
                        Text(stringResource(R.string.phoneAgent_deny))
                    }
                }
            }
            Hairline()
        }

        Spacer(Modifier.height(16.dp))
        Text(
            "[+] " + stringResource(R.string.phoneAgent_pairedAgents).uppercase(),
            color = Palette.text, fontSize = 12.sp, fontWeight = FontWeight.Bold,
        )
        if (pairedClients.isEmpty()) {
            Text(
                stringResource(R.string.phoneAgent_nonePaired),
                color = Palette.muted, fontSize = 12.sp,
                modifier = Modifier.padding(vertical = 12.dp),
            )
        }
        pairedClients.forEach { client ->
            Row(
                Modifier.fillMaxWidth().padding(vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Box(
                    Modifier.size(40.dp).clip(RoundedCornerShape(4.dp)).background(Palette.accent),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(client.name.take(1).uppercase(), color = ConcatColors.onAccent, fontWeight = FontWeight.Bold)
                }
                Text(client.name, color = Palette.text, fontSize = 14.sp, modifier = Modifier.weight(1f))
                TextButton(onClick = { app.mcp.revokeClient(client.id) }) {
                    Text(stringResource(R.string.phoneAgent_revoke), color = ConcatColors.danger)
                }
            }
            Hairline()
        }

        Spacer(Modifier.height(16.dp))
        Row(
            Modifier.fillMaxWidth().height(52.dp)
                .border(1.dp, ConcatColors.lineStrong, RoundedCornerShape(4.dp))
                .clickable {
                    if (!status.running) setRunning(true)
                    pairing = !pairing
                    if (pairing) pairingEndpoint = app.mcp.endpoint()
                },
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center,
        ) {
            Text("+ " + stringResource(R.string.phoneAgent_pairNew), color = Palette.text, fontSize = 14.sp)
        }

        if (pairing && status.running) {
            val endpoint = pairingEndpoint ?: status.endpoint
            Column(
                Modifier.fillMaxWidth().padding(vertical = 16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                if (endpoint == null) {
                    Text(stringResource(R.string.phoneAgent_noLocalNetwork), color = Palette.muted, fontSize = 12.sp)
                } else {
                    Text(endpoint, color = Palette.text, fontSize = 13.sp, fontFamily = FontFamily.Monospace)
                    val qr = remember(endpoint) { PairingQr.bitmap(PairingQr.payload(endpoint)) }
                    if (qr != null) {
                        Image(
                            bitmap = qr.asImageBitmap(),
                            contentDescription = stringResource(R.string.phoneAgent_qrDescription),
                            modifier = Modifier.size(192.dp).clip(RoundedCornerShape(4.dp))
                                .background(Color.White).padding(8.dp),
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(shape = RoundedCornerShape(4.dp), onClick = {
                            context.getSystemService(ClipboardManager::class.java)
                                .setPrimaryClip(ClipData.newPlainText("token", app.mcp.token()))
                            copied = true
                        }) {
                            Text(stringResource(if (copied) R.string.phoneAgent_tokenCopied else R.string.phoneAgent_copyToken))
                        }
                        OutlinedButton(shape = RoundedCornerShape(4.dp), onClick = {
                            // Revoke stops the server and its service;
                            // the sheet and copied state go with it.
                            pairing = false
                            copied = false
                            app.mcp.revoke()
                        }) {
                            Text(stringResource(R.string.phoneAgent_revokeToken))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun Hairline() {
    Box(Modifier.fillMaxWidth().height(1.dp).background(ConcatColors.line))
}
