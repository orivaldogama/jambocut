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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.concat.editor.BuildConfig
import app.concat.editor.R
import app.concat.editor.agent.Updater
import app.concat.editor.ui.Palette
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * JamboCut updates from the fork's GitHub releases. Checks when Settings
 * opens and on demand; downloads and installs only on the user's tap. Its
 * words are locale keys like the rest of the interface (phoneUpdate.*).
 */
@Composable
fun UpdateSection() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var state by remember { mutableStateOf<Updater.Check?>(null) }
    var checking by remember { mutableStateOf(false) }
    var progress by remember { mutableStateOf<Float?>(null) }
    // The downloaded APK, bound to the release tag it came from: a
    // newer release found by a recheck never installs the old file.
    var downloaded by remember { mutableStateOf<Pair<String, File>?>(null) }
    var downloadJob by remember { mutableStateOf<Job?>(null) }
    var error by remember { mutableStateOf<String?>(null) }

    fun verify() {
        if (checking || progress != null) return
        checking = true
        error = null
        scope.launch {
            val result = Updater.check()
            state = result
            val tag = (result as? Updater.Check.Available)?.release?.tag
            if (downloaded?.first != tag) downloaded = null
            checking = false
        }
    }

    LaunchedEffect(Unit) { verify() }

    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(4.dp)).background(Palette.surface).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            stringResource(R.string.phoneUpdate_installedVersion, BuildConfig.VERSION_NAME),
            color = Palette.muted,
            fontSize = 13.sp,
        )
        when {
            checking ->
                Text(
                    stringResource(R.string.phoneUpdate_checking),
                    color = Palette.muted,
                    fontSize = 13.sp,
                )
            state is Updater.Check.UpToDate ->
                Text(
                    stringResource(R.string.phoneUpdate_upToDate),
                    color = Palette.text,
                    fontSize = 14.sp,
                )
            state is Updater.Check.Failed -> {
                val failed = state as Updater.Check.Failed
                Text(
                    stringResource(failed.messageRes) +
                        (failed.cause?.let { ": $it" } ?: ""),
                    color = Palette.muted,
                    fontSize = 13.sp,
                )
            }
            state is Updater.Check.Available -> {
                val release = (state as Updater.Check.Available).release
                Text(
                    stringResource(R.string.phoneUpdate_newVersion, release.name),
                    color = Palette.text,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 15.sp,
                )
                if (release.notes.isNotBlank()) {
                    Text(release.notes, color = Palette.muted, fontSize = 13.sp)
                }
                val mb = release.apkSize / (1024 * 1024)
                if (mb > 0)
                    Text(
                        stringResource(R.string.phoneUpdate_downloadSize, mb),
                        color = Palette.muted,
                        fontSize = 12.sp,
                    )
                progress?.let {
                    LinearProgressIndicator(progress = { it }, modifier = Modifier.fillMaxWidth())
                    Text(
                        stringResource(R.string.phoneUpdate_downloading, (it * 100).toInt()),
                        color = Palette.muted,
                        fontSize = 12.sp,
                    )
                }
                val ready = downloaded?.takeIf { it.first == release.tag }?.second
                Row(verticalAlignment = Alignment.CenterVertically) {
                    when {
                        ready != null -> OutlinedButton(shape = RoundedCornerShape(4.dp), onClick = {
                            if (Updater.canInstall(context)) {
                                context.startActivity(Updater.installIntent(context, ready))
                            } else {
                                context.startActivity(Updater.installPermissionIntent(context))
                            }
                        }) {
                            Text(
                                stringResource(
                                    if (Updater.canInstall(context)) {
                                        R.string.phoneUpdate_installUpdate
                                    } else {
                                        R.string.phoneUpdate_allowInstallAndUpdate
                                    },
                                ),
                            )
                        }
                        progress == null -> OutlinedButton(shape = RoundedCornerShape(4.dp), onClick = {
                            if (downloadJob?.isActive == true) return@OutlinedButton
                            error = null
                            progress = 0f
                            downloadJob = scope.launch {
                                try {
                                    val file = Updater.download(context, release) { progress = it }
                                    downloaded = release.tag to file
                                } catch (cancelled: CancellationException) {
                                    throw cancelled
                                } catch (failure: Exception) {
                                    error = context.getString(R.string.phoneUpdate_downloadFailed) +
                                        (failure.message?.let { ": $it" } ?: "")
                                } finally {
                                    progress = null
                                }
                            }
                        }) { Text(stringResource(R.string.phoneUpdate_downloadUpdate)) }
                    }
                }
                if (ready != null && !Updater.canInstall(context)) {
                    Text(
                        stringResource(R.string.phoneUpdate_installPermissionNote),
                        color = Palette.muted,
                        fontSize = 12.sp,
                    )
                }
            }
        }
        error?.let { Text(it, color = Palette.muted, fontSize = 13.sp) }
        Spacer(Modifier.height(2.dp))
        OutlinedButton(shape = RoundedCornerShape(4.dp), onClick = { verify() }, enabled = !checking && progress == null) {
            Text(stringResource(R.string.phoneUpdate_checkForUpdate))
        }
    }
}
