// SPDX-License-Identifier: AGPL-3.0-or-later
// SPDX-FileCopyrightText: 2026 Jareer Abdullah

package app.concat.editor.ui.settings

import android.app.Activity
import android.app.Application
import android.content.ClipData
import android.content.Context
import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import app.concat.editor.BuildConfig
import app.concat.editor.R
import app.concat.editor.ui.ThemeMode
import app.concat.editor.ui.theme.Appearance
import app.concat.editor.agent.AiProvider
import app.concat.editor.agent.ProviderStore
import app.concat.editor.api.ModelInfo
import app.concat.editor.api.VersionInfo
import app.concat.editor.concat
import app.concat.editor.models.sizeLabel
import app.concat.editor.ui.Palette
import app.concat.editor.ui.editor.ModelFacts
import app.concat.editor.ui.icons.ConcatIcons
import java.io.File
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

class SettingsViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application.concat
    val models = app.models
    val fake get() = app.api.engine.isFake
    private val _version = MutableStateFlow<VersionInfo?>(null)
    val version: StateFlow<VersionInfo?> = _version

    fun load() {
        models.refresh()
        viewModelScope.launch {
            _version.value = try {
                app.api.version()
            } catch (_: Exception) {
                null
            }
        }
    }
}

/** The settings pages: one category, one page, a clear way back. */
private enum class SettingsPage { Home, Appearance, Keys, Agent, Models, Updates, About }

/**
 * Settings by category, each with its own page - no endless single
 * page to scroll: third-party keys, agent and connection, social
 * networks, models and language, updates, about. The content of
 * each page is the section that used to sit in the long list,
 * moved, not rewritten.
 */
@Composable
fun SettingsScreen(onBack: () -> Unit, model: SettingsViewModel = viewModel()) {
    val models by model.models.state.collectAsStateWithLifecycle()
    val version by model.version.collectAsStateWithLifecycle()
    var deleting by remember { mutableStateOf<ModelInfo?>(null) }
    var page by remember { mutableStateOf(SettingsPage.Home) }
    LaunchedEffect(Unit) { model.load() }
    val goBack = { if (page == SettingsPage.Home) onBack() else page = SettingsPage.Home }
    BackHandler(onBack = goBack)

    Column(Modifier.fillMaxSize().background(Palette.background).safeDrawingPadding().imePadding()) {
        Row(
            Modifier.fillMaxWidth().height(52.dp).padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = goBack) {
                Icon(
                    ConcatIcons.ChevronLeft,
                    contentDescription = stringResource(R.string.phoneCommon_back),
                    tint = Palette.text,
                )
            }
            Text(
                stringResource(
                    when (page) {
                        SettingsPage.Home -> R.string.common_settings
                        SettingsPage.Appearance -> R.string.phoneSettings_appearance
                        SettingsPage.Keys -> R.string.phoneSettings_thirdPartyKeys
                        SettingsPage.Agent -> R.string.phoneSettings_agentConnection
                        SettingsPage.Models -> R.string.phoneSettings_modelsAndLanguage
                        SettingsPage.Updates -> R.string.phoneUpdate_heading
                        SettingsPage.About -> R.string.settings_about
                    },
                ),
                color = Palette.text, fontWeight = FontWeight.SemiBold, fontSize = 18.sp,
            )
        }
        val window = app.concat.editor.ui.windowClass(
            androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp,
        )
        val twoPane = app.concat.editor.ui.settingsTwoPane(window)
        if (twoPane) {
            Row(Modifier.fillMaxSize()) {
                Column(
                    Modifier.width(320.dp).padding(horizontal = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    CategoryList { page = it }
                }
                Box(
                    Modifier.width(1.dp).fillMaxSize()
                        .background(app.concat.editor.ui.theme.ConcatColors.line),
                )
                SettingsDetail(
                    page, model, models, version,
                    onDeleteModel = { deleting = it },
                    modifier = Modifier.weight(1f),
                )
            }
        } else {
        LazyColumn(
            Modifier.fillMaxSize().padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            when (page) {
                SettingsPage.Home -> item { CategoryList { page = it } }
                SettingsPage.Appearance -> item { AppearanceSection() }
                SettingsPage.Keys -> item { ThirdPartyKeysSection() }
                SettingsPage.Agent -> item {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        SoulSection()
                        AgentConnectionSection()
                    }
                }
                SettingsPage.Updates -> item { UpdateSection() }
                SettingsPage.Models -> {
                    item { Heading(stringResource(R.string.settings_language)) }
                    item { LanguageRow() }
                    item { Heading(stringResource(R.string.phoneSettings_captionsModels)) }
                    items(models.info.transcribers, key = { "t-${it.id}" }) { info ->
                        ModelRow(
                            info, models.downloads[info.id]?.fraction,
                            onDownload = { model.models.download(info) },
                            onDelete = { deleting = info },
                        )
                    }
                    item { Heading(stringResource(R.string.phoneSettings_readAloudModels)) }
                    items(models.info.speech, key = { "s-${it.id}" }) { info ->
                        ModelRow(
                            info, models.downloads[info.id]?.fraction,
                            onDownload = { model.models.download(info) },
                            onDelete = { deleting = info },
                        )
                    }
                    if (!models.loaded) {
                        item {
                            Text(
                                stringResource(R.string.phoneCommon_loading),
                                color = Palette.muted, fontSize = 12.sp,
                            )
                        }
                    }
                }
                SettingsPage.About -> {
                    item {
                        Column(
                            Modifier.fillMaxWidth().padding(vertical = 8.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            About(
                                stringResource(R.string.phoneSettings_app),
                                "${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})",
                            )
                            // What a bug report needs, kept off the screen: copied whole.
                            val context = LocalContext.current
                            var copied by remember { mutableStateOf(false) }
                            TextButton(onClick = {
                                val details = listOf(
                                    "Concat ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})",
                                    "Engine ${version?.concat ?: "?"}, API ${version?.apiVersion ?: "?"}" +
                                        if (model.fake) ", in memory" else "",
                                    "${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL}, " +
                                        "Android ${android.os.Build.VERSION.RELEASE} " +
                                        "(API ${android.os.Build.VERSION.SDK_INT})",
                                    "ABI ${android.os.Build.SUPPORTED_ABIS.firstOrNull() ?: "?"}",
                                ).joinToString("\n")
                                context.getSystemService(android.content.ClipboardManager::class.java)
                                    .setPrimaryClip(ClipData.newPlainText("Concat", details))
                                copied = true
                            }) {
                                Text(
                                    stringResource(
                                        if (copied) R.string.phoneSettings_copied
                                        else R.string.phoneSettings_copyDetails,
                                    ),
                                )
                            }
                        }
                    }
                    item {
                        val context = LocalContext.current
                        var noLog by remember { mutableStateOf(false) }
                        OutlinedButton(shape = RoundedCornerShape(4.dp), onClick = { noLog = !shareLatestLog(context) },
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(stringResource(R.string.phoneSettings_shareLog))
                        }
                        if (noLog) {
                            Text(
                                stringResource(R.string.phoneSettings_noLog),
                                color = Palette.muted, fontSize = 12.sp,
                            )
                        }
                    }
                }
            }
            item { Spacer(Modifier.height(24.dp)) }
        }
        }
    }

    deleting?.let { info ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            confirmButton = {
                TextButton(onClick = {
                    model.models.delete(info)
                    deleting = null
                }) { Text(stringResource(R.string.common_delete)) }
            },
            dismissButton = {
                TextButton(onClick = { deleting = null }) {
                    Text(stringResource(R.string.phoneSettings_keep))
                }
            },
            text = {
                Text(
                    stringResource(
                        R.string.phoneSettings_deleteModel,
                        info.label, sizeLabel(info.sizeBytes),
                    ),
                )
            },
        )
    }
    models.error?.let { message ->
        AlertDialog(
            onDismissRequest = model.models::dismissError,
            confirmButton = {
                TextButton(onClick = model.models::dismissError) {
                    Text(stringResource(R.string.phoneCommon_ok))
                }
            },
            text = { Text(message) },
        )
    }
}

/** The categories, each saying where it stands before you open it. */
@Composable
private fun CategoryList(onOpen: (SettingsPage) -> Unit) {
    val context = LocalContext.current
    val app = context.concat
    val store = remember { ProviderStore(context) }
    val mcpStatus by app.mcp.status.collectAsStateWithLifecycle()
    val configured = AiProvider.entries.count { store.hasKey(it) } +
        if (store.hasPixabayKey()) 1 else 0
    val total = AiProvider.entries.size + 1

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        CategoryRow(
            icon = ConcatIcons.Eye,
            title = stringResource(R.string.phoneSettings_appearance),
            subtitle = stringResource(
                when (Appearance.mode) {
                    ThemeMode.System -> R.string.phoneSettings_themeSystem
                    ThemeMode.Light -> R.string.phoneSettings_themeLight
                    ThemeMode.Dark -> R.string.phoneSettings_themeDark
                },
            ),
        ) { onOpen(SettingsPage.Appearance) }
        CategoryRow(
            icon = ConcatIcons.Lock,
            title = stringResource(R.string.phoneSettings_thirdPartyKeys),
            subtitle = stringResource(
                R.string.phoneSettings_keysSummary, configured, total,
            ) + " · " + store.provider.label,
        ) { onOpen(SettingsPage.Keys) }
        CategoryRow(
            icon = ConcatIcons.Sparkle,
            title = stringResource(R.string.phoneSettings_agentConnection),
            subtitle = stringResource(
                if (mcpStatus.running) R.string.phoneSettings_agentOn
                else R.string.phoneSettings_agentOff,
            ),
        ) { onOpen(SettingsPage.Agent) }
        CategoryRow(
            icon = ConcatIcons.Sliders,
            title = stringResource(R.string.phoneSettings_modelsAndLanguage),
            subtitle = stringResource(R.string.phoneSettings_modelsAndLanguageNote),
        ) { onOpen(SettingsPage.Models) }
        CategoryRow(
            icon = ConcatIcons.ArrowUpRight,
            title = stringResource(R.string.phoneUpdate_heading),
            subtitle = stringResource(
                R.string.phoneUpdate_installedVersion, BuildConfig.VERSION_NAME,
            ),
        ) { onOpen(SettingsPage.Updates) }
        CategoryRow(
            icon = ConcatIcons.Info,
            title = stringResource(R.string.settings_about),
            subtitle = "JamboCut ${BuildConfig.VERSION_NAME}",
        ) { onOpen(SettingsPage.About) }
    }
}

@Composable
private fun CategoryRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    onClick: () -> Unit,
) {
    Column {
        Row(
            Modifier.fillMaxWidth().clickable(onClick = onClick)
                .padding(vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Icon(icon, contentDescription = null, tint = Palette.accent, modifier = Modifier.size(20.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(title, color = Palette.text, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                Text(subtitle, color = Palette.muted, fontSize = 12.sp)
            }
            Text(">", color = Palette.muted, fontSize = 14.sp)
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(app.concat.editor.ui.theme.ConcatColors.line))
    }
}

@Composable
private fun LanguageRow() {
    val context = LocalContext.current
    val activity = context as? Activity ?: return
    val tags = stringArrayResource(R.array.concat_language_tags)
    val names = stringArrayResource(R.array.concat_language_names)
    val phone = stringResource(R.string.settings_phoneLanguage)
    var choosing by remember { mutableStateOf(false) }
    val picked = AppLanguage.picked(context)
    val shown = picked?.let { tag -> tags.indexOfFirst { it.equals(tag, ignoreCase = true) }.takeIf { it >= 0 }?.let { names[it] } } ?: phone
    Row(
        Modifier.fillMaxWidth().clickable { choosing = true }.padding(vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(shown, color = Palette.text, fontSize = 14.sp, modifier = Modifier.weight(1f))
        Icon(ConcatIcons.ChevronRight, contentDescription = null, tint = Palette.muted)
    }
    if (choosing) {
        AlertDialog(
            onDismissRequest = { choosing = false },
            confirmButton = {},
            title = { Text(stringResource(R.string.settings_language)) },
            text = {
                LazyColumn {
                    item { LanguageChoice(phone, picked == null) { choosing = false; AppLanguage.pick(activity, null) } }
                    items(tags.indices.toList()) { i ->
                        LanguageChoice(names[i], picked.equals(tags[i], ignoreCase = true)) {
                            choosing = false
                            AppLanguage.pick(activity, tags[i])
                        }
                    }
                }
            },
        )
    }
}

@Composable
private fun LanguageChoice(name: String, chosen: Boolean, onClick: () -> Unit) =
    Text(
        name,
        color = if (chosen) Palette.accent else Palette.text,
        fontSize = 15.sp,
        fontWeight = if (chosen) FontWeight.SemiBold else FontWeight.Normal,
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 12.dp),
    )

@Composable
private fun Heading(text: String) =
    Text(text, color = Palette.muted, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 16.dp, bottom = 4.dp))

@Composable
private fun About(label: String, value: String) {
    Row {
        Text(label, color = Palette.muted, fontSize = 13.sp, modifier = Modifier.width(88.dp))
        Text(value, color = Palette.text, fontSize = 13.sp)
    }
}

@Composable
private fun ModelRow(info: ModelInfo, progress: Float?, onDownload: () -> Unit, onDelete: () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(info.label, color = Palette.text, fontWeight = FontWeight.Medium)
                ModelFacts(info)
            }
            when {
                progress != null -> Text("${(progress * 100).toInt()}%", color = Palette.accent, fontSize = 12.sp)
                info.downloaded && info.sizeBytes > 0 -> OutlinedButton(shape = RoundedCornerShape(4.dp), onClick = onDelete) { Text(stringResource(R.string.common_delete)) }
                info.downloaded -> Text(stringResource(R.string.phoneSettings_ready), color = Palette.muted, fontSize = 12.sp)
                else -> OutlinedButton(shape = RoundedCornerShape(4.dp), onClick = onDownload) { Text(stringResource(R.string.settings_download)) }
            }
        }
        if (progress != null) {
            Spacer(Modifier.height(8.dp))
            LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
        }
    }
}

/**
 * Hands this run's log - the newest file in the engine's log folder - to
 * the share sheet, for a bug report. False when there is none.
 */
private fun shareLatestLog(context: Context): Boolean {
    val folder = File(context.filesDir, "app.concat.editor/logs")
    val newest = folder.listFiles { file -> file.isFile && file.name.endsWith(".log") }
        ?.maxByOrNull { it.lastModified() }
        ?: return false
    val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", newest)
    val send = Intent(Intent.ACTION_SEND)
        .setType("text/plain")
        .putExtra(Intent.EXTRA_STREAM, uri)
        .putExtra(Intent.EXTRA_SUBJECT, context.getString(R.string.phoneSettings_logSubject, newest.name))
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    // The chooser reads the file too, for its preview; the grant reaches
    // it through the clip.
    send.clipData = ClipData.newRawUri(newest.name, uri)
    context.startActivity(Intent.createChooser(send, context.getString(R.string.phoneSettings_shareLog)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    return true
}

/** Appearance: system, light or dark, one theme for the whole app. */
@Composable
private fun AppearanceSection() {
    val context = LocalContext.current
    val mode = app.concat.editor.ui.theme.Appearance.mode
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        for (option in ThemeMode.entries) {
            Row(
                Modifier.fillMaxWidth()
                    .clickable {
                        app.concat.editor.ui.theme.Appearance.pick(context, option)
                    }
                    .padding(14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    if (option == mode) "[x]" else "[ ]",
                    color = Palette.accent, fontWeight = FontWeight.Bold,
                )
                Icon(
                    when (option) {
                        ThemeMode.System -> ConcatIcons.Eye
                        ThemeMode.Light -> ConcatIcons.Sun
                        ThemeMode.Dark -> ConcatIcons.Moon
                    },
                    contentDescription = null, tint = Palette.accent,
                    modifier = Modifier.size(20.dp),
                )
                Text(
                    stringResource(
                        when (option) {
                            ThemeMode.System ->
                                R.string.phoneSettings_themeSystem
                            ThemeMode.Light ->
                                R.string.phoneSettings_themeLight
                            ThemeMode.Dark ->
                                R.string.phoneSettings_themeDark
                        },
                    ),
                    color = Palette.text, fontSize = 15.sp,
                )
            }
        }
    }
}

/**
 * The agent's soul: standing instructions for every project, edited
 * here, read into the system prompt before the project's MEMORIA.md.
 */
@Composable
private fun SoulSection() {
    val context = LocalContext.current
    val memory = remember {
        app.concat.editor.agent.AgentMemoryStore(context, null)
    }
    var soul by remember { mutableStateOf(memory.soul) }
    var saved by remember { mutableStateOf(false) }
    var open by remember { mutableStateOf(false) }
    Column(
        Modifier.fillMaxWidth().padding(vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            Modifier.fillMaxWidth().clickable { open = !open }.padding(vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(if (open) "[-]" else "[+]", color = Palette.accent, fontWeight = FontWeight.Bold)
            Spacer(Modifier.width(8.dp))
            Text(
                stringResource(R.string.phoneAi_soul),
                color = Palette.text, fontSize = 15.sp, fontWeight = FontWeight.Bold,
                modifier = Modifier.weight(1f),
            )
            Text(
                if (soul.isBlank()) stringResource(R.string.phoneAi_soulEmpty)
                else stringResource(R.string.phoneAi_soulSet),
                color = Palette.muted, fontSize = 12.sp,
            )
        }
        if (!open) return@Column
        androidx.compose.material3.OutlinedTextField(
            value = soul,
            onValueChange = {
                soul = it
                saved = false
            },
            modifier = Modifier.fillMaxWidth()
                .heightIn(min = 100.dp),
            placeholder = { Text(stringResource(R.string.phoneAi_soulHint)) },
        )
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            androidx.compose.material3.Button(shape = RoundedCornerShape(4.dp), onClick = {
                memory.soul = soul
                saved = true
            }) { Text(stringResource(R.string.phoneCommon_save)) }
            if (saved) {
                Text(
                    stringResource(R.string.phoneAi_soulSaved),
                    color = Palette.muted, fontSize = 12.sp,
                )
            }
        }
    }
}

/** The detail half of the expanded two-pane settings. */
@Composable
private fun SettingsDetail(
    page: SettingsPage,
    model: SettingsViewModel,
    models: app.concat.editor.models.ModelsState,
    version: VersionInfo?,
    onDeleteModel: (ModelInfo) -> Unit,
    modifier: Modifier = Modifier,
) {
    LazyColumn(
        modifier.fillMaxSize().padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        when (page) {
            SettingsPage.Home, SettingsPage.Appearance ->
                item { AppearanceSection() }
            SettingsPage.Keys -> item { ThirdPartyKeysSection() }
            SettingsPage.Agent -> item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    SoulSection()
                    AgentConnectionSection()
                }
            }
            SettingsPage.Updates -> item { UpdateSection() }
            SettingsPage.Models -> {
                item { Heading(stringResource(R.string.settings_language)) }
                item { LanguageRow() }
                item { Heading(stringResource(R.string.phoneSettings_captionsModels)) }
                items(models.info.transcribers, key = { "t-${it.id}" }) { info ->
                    ModelRow(
                        info, models.downloads[info.id]?.fraction,
                        onDownload = { model.models.download(info) },
                        onDelete = { onDeleteModel(info) },
                    )
                }
                item { Heading(stringResource(R.string.phoneSettings_readAloudModels)) }
                items(models.info.speech, key = { "s-${it.id}" }) { info ->
                    ModelRow(
                        info, models.downloads[info.id]?.fraction,
                        onDownload = { model.models.download(info) },
                        onDelete = { onDeleteModel(info) },
                    )
                }
            }
            SettingsPage.About -> item {
                Column(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(4.dp))
                        .background(Palette.surface).padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    About(
                        stringResource(R.string.phoneSettings_app),
                        "${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})",
                    )
                    About(
                        "Engine",
                        "${version?.concat ?: "?"}, API ${version?.apiVersion ?: "?"}",
                    )
                }
            }
        }
        item { Spacer(Modifier.height(24.dp)) }
    }
}
