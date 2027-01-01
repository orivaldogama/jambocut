// SPDX-License-Identifier: AGPL-3.0-or-later
// SPDX-FileCopyrightText: 2026 Orivaldo de Holanda Gama

package app.concat.editor.ui.editor

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.concat.editor.R
import app.concat.editor.agent.AssetCredits
import app.concat.editor.agent.AssetItem
import app.concat.editor.agent.AssetKind
import app.concat.editor.agent.AssetsClient
import app.concat.editor.agent.ProviderStore
import app.concat.editor.concat
import app.concat.editor.ui.Generation
import app.concat.editor.ui.Palette
import app.concat.editor.ui.ProjectUiState
import app.concat.editor.ui.errorCause
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The free asset libraries as an editor panel: sound and pictures
 * from Openverse (CC0 / CC BY, no key) and pictures and videos from
 * Pixabay (the user's own free key, in Settings). Adding one
 * downloads its file into the app's media folder, imports it onto
 * the timeline the way a picked file lands, and records its credit
 * in the project's credits.json, ready to copy into a description.
 */
@Composable
fun AssetsPanel(projectPath: String, model: EditorViewModel, onClose: () -> Unit) {
    val context = LocalContext.current
    val app = context.concat
    val store = remember { ProviderStore(context) }
    val uiState = remember { ProjectUiState(context) }
    val scope = rememberCoroutineScope()
    // The query and tab are the project's own, kept across panels and launches.
    var kind by remember {
        mutableStateOf(
            AssetKind.entries.firstOrNull { it.name == uiState.assetsKind(projectPath) }
                ?: AssetKind.Audio,
        )
    }
    var query by remember { mutableStateOf(uiState.assetsQuery(projectPath)) }
    val results = remember { mutableStateListOf<AssetItem>() }
    var searched by remember { mutableStateOf(false) }
    var searching by remember { mutableStateOf(false) }
    var adding by remember { mutableStateOf<String?>(null) }
    var status by remember { mutableStateOf<String?>(null) }
    val hasPixabayKey = store.hasPixabayKey()
    val noResultsText = stringResource(R.string.phoneAssets_noResults)
    val addedText = stringResource(R.string.phoneAssets_added)
    val creditsCopiedText = stringResource(R.string.phoneAssets_creditsCopied)
    val noCreditsText = stringResource(R.string.phoneAssets_noCredits)
    val searchErrorText = stringResource(R.string.phoneAssets_searchError)
    val downloadErrorText = stringResource(R.string.phoneAssets_downloadError)
    val addLabel = stringResource(R.string.phoneAssets_add)

    val generation = remember { Generation() }
    var searchJob by remember { mutableStateOf<Job?>(null) }

    fun chooseKind(next: AssetKind) {
        if (next == kind) return
        // Another tab is another search: the old tab's results, status
        // and in-flight reply do not carry over.
        generation.invalidate()
        searchJob?.cancel()
        searchJob = null
        kind = next
        uiState.setAssetsKind(projectPath, next.name)
        results.clear()
        searched = false
        searching = false
        status = null
    }

    fun search() {
        val text = query.trim()
        if (text.isEmpty() || searching) return
        val searchedKind = kind
        val turn = generation.current
        searching = true
        status = null
        searchJob = scope.launch {
            val found = mutableListOf<AssetItem>()
            var failure: String? = null
            try {
                withContext(Dispatchers.IO) {
                    if (searchedKind != AssetKind.Video) {
                        runCatching { AssetsClient.searchOpenverse(searchedKind, text) }
                            .onSuccess { found += it }
                            .onFailure { failure = errorCause(it, searchErrorText.format("").trim()) }
                    }
                    if (searchedKind != AssetKind.Audio) {
                        val key = store.pixabayKey()
                        if (!key.isNullOrBlank()) {
                            runCatching {
                                AssetsClient.searchPixabay(searchedKind, text, key, context.cacheDir)
                            }.onSuccess { found += it }
                                .onFailure {
                                    if (failure == null) {
                                        failure = errorCause(it, searchErrorText.format("").trim())
                                    }
                                }
                        }
                    }
                }
            } catch (error: CancellationException) {
                throw error
            }
            if (!generation.isCurrent(turn)) return@launch
            results.clear()
            results += found
            searched = true
            searching = false
            status = when {
                found.isNotEmpty() && failure == null -> null
                found.isEmpty() && failure == null -> noResultsText
                else -> failure
            }
        }
    }

    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(4.dp))
            .background(Palette.surface).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(Modifier.fillMaxWidth()) {
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.phoneAssets_title), color = Palette.text, fontSize = 15.sp)
                Text(
                    stringResource(R.string.phoneAssets_note),
                    color = Palette.muted, fontSize = 12.sp,
                )
            }
            TextButton(onClick = onClose) { Text(stringResource(R.string.phoneAi_close)) }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            FilterChip(
                selected = kind == AssetKind.Audio,
                onClick = { chooseKind(AssetKind.Audio) },
                label = { Text(stringResource(R.string.phoneAssets_tabAudio)) },
            )
            FilterChip(
                selected = kind == AssetKind.Image,
                onClick = { chooseKind(AssetKind.Image) },
                label = { Text(stringResource(R.string.phoneAssets_tabImages)) },
            )
            FilterChip(
                selected = kind == AssetKind.Video,
                onClick = { chooseKind(AssetKind.Video) },
                label = { Text(stringResource(R.string.phoneAssets_tabVideos)) },
            )
        }
        if (!hasPixabayKey && kind != AssetKind.Audio) {
            Text(
                stringResource(R.string.phoneAssets_pixabayNoKey),
                color = Palette.muted, fontSize = 12.sp,
            )
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
                value = query,
                onValueChange = {
                    query = it
                    uiState.setAssetsQuery(projectPath, it)
                },
                modifier = Modifier.weight(1f),
                singleLine = true,
                placeholder = { Text(stringResource(R.string.phoneAssets_searchPlaceholder)) },
                enabled = !searching,
            )
            Button(enabled = query.isNotBlank() && !searching, onClick = { search() }) {
                Text(
                    if (searching) {
                        stringResource(R.string.phoneAssets_searching)
                    } else {
                        stringResource(R.string.phoneAssets_search)
                    },
                )
            }
        }
        if (searched || results.isNotEmpty()) {
            LazyColumn(
                modifier = Modifier.fillMaxWidth().heightIn(min = 80.dp, max = 320.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                items(results, key = { "${it.source}:${it.id}:${it.downloadUrl}" }) { item ->
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(4.dp))
                            .background(Palette.raised).padding(8.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (item.kind != AssetKind.Audio) AssetThumb(item.thumbnailUrl)
                        Column(Modifier.weight(1f)) {
                            Text(item.title, color = Palette.text, fontSize = 13.sp, maxLines = 2)
                            Text(
                                listOfNotNull(
                                    item.source,
                                    item.author.ifBlank { null },
                                    item.license,
                                    item.durationSeconds?.let { durationLabel(it) },
                                ).joinToString(" · "),
                                color = Palette.muted, fontSize = 11.sp, maxLines = 2,
                            )
                        }
                        OutlinedButton(
                            enabled = adding == null,
                            onClick = {
                                adding = item.id
                                status = null
                                scope.launch {
                                    try {
                                        val file = withContext(Dispatchers.IO) {
                                            AssetsClient.download(item, app.mediaDir)
                                        }
                                        // "Added" and the credit only once
                                        // the file is on the timeline.
                                        model.placeFile(
                                            file.absolutePath,
                                            audio = item.kind == AssetKind.Audio,
                                            label = addLabel,
                                        ) { landed, cause ->
                                            if (landed) {
                                                AssetCredits.record(projectPath, item, file.name)
                                                status = addedText.format(item.title)
                                            } else {
                                                status = downloadErrorText.format(
                                                    cause ?: downloadErrorText.format("").trim(),
                                                )
                                            }
                                            adding = null
                                        }
                                    } catch (error: CancellationException) {
                                        adding = null
                                        throw error
                                    } catch (error: Exception) {
                                        status = downloadErrorText.format(
                                            errorCause(error, downloadErrorText.format("").trim()),
                                        )
                                        adding = null
                                    }
                                }
                            },
                        ) {
                            Text(
                                if (adding == item.id) {
                                    stringResource(R.string.phoneAssets_adding)
                                } else {
                                    addLabel
                                },
                            )
                        }
                    }
                }
            }
        }
        status?.let { Text(it, color = Palette.muted, fontSize = 12.sp) }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(shape = RoundedCornerShape(4.dp), onClick = {
                val credits = AssetCredits.text(projectPath)
                if (credits.isBlank()) {
                    status = noCreditsText
                } else {
                    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE)
                        as ClipboardManager
                    clipboard.setPrimaryClip(ClipData.newPlainText("credits", credits))
                    status = creditsCopiedText
                }
            }) { Text(stringResource(R.string.phoneAssets_copyCredits)) }
        }
        Text(
            stringResource(R.string.phoneAssets_madeWith),
            color = Palette.muted, fontSize = 11.sp,
        )
    }
}

/** A result's picture, fetched once; a blank box while it travels. */
@Composable
private fun AssetThumb(url: String?) {
    var bitmap by remember(url) { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(url) {
        if (url != null) {
            bitmap = withContext(Dispatchers.IO) {
                AssetsClient.thumbnail(url)?.let { bytes ->
                    BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()
                }
            }
        }
    }
    Box(
        Modifier.size(width = 64.dp, height = 48.dp)
            .clip(RoundedCornerShape(4.dp)).background(Palette.surface),
    ) {
        bitmap?.let {
            Image(
                bitmap = it,
                contentDescription = null,
                modifier = Modifier.size(width = 64.dp, height = 48.dp),
                contentScale = ContentScale.Crop,
            )
        }
    }
}

private fun durationLabel(seconds: Double): String {
    val total = seconds.toInt()
    return "%d:%02d".format(total / 60, total % 60)
}
