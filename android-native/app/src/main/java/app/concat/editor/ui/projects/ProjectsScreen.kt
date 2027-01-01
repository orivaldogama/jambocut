// SPDX-License-Identifier: AGPL-3.0-or-later
// SPDX-FileCopyrightText: 2026 Jareer Abdullah

package app.concat.editor.ui.projects

import android.app.Application
import app.concat.editor.R
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import android.graphics.BitmapFactory
import android.text.format.DateUtils
import android.text.format.Formatter
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import app.concat.editor.api.ProjectInfo
import app.concat.editor.concat
import app.concat.editor.ui.ProjectUiState
import app.concat.editor.ui.errorCause
import app.concat.editor.ui.components.ChoiceChip
import app.concat.editor.ui.components.ConcatIcon
import app.concat.editor.ui.components.IconAction
import app.concat.editor.ui.icons.ConcatIcons
import app.concat.editor.ui.secondsLabel
import app.concat.editor.ui.theme.ConcatColors
import app.concat.editor.ui.theme.ConcatType
import app.concat.editor.ui.theme.Radii
import app.concat.editor.ui.theme.Spacing
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

/** One project's card: its recents entry, its frame and its length when the editor left them, and what its folder takes on the phone. */
data class ProjectCard(val info: ProjectInfo, val thumbnail: ImageBitmap?, val duration: Double?, val bytes: Long)

data class ProjectsUi(
    val projects: List<ProjectCard> = emptyList(),
    val loading: Boolean = true,
    val message: String? = null,
    val fake: Boolean = false,
    /** Projects with a rename/duplicate/delete in flight: their actions stay disabled. */
    val busyPaths: Set<String> = emptySet(),
)

/** The aspect choices for a new project, as frame sizes. */
enum class Aspect(val label: String, val width: Int, val height: Int) {
    Portrait("9:16", 1080, 1920),
    Feed("4:5", 1080, 1350),
    Landscape("16:9", 1920, 1080),
    Square("1:1", 1080, 1080),
}

private const val THUMBNAIL = ".concat-thumb.png"
private const val CARD = ".concat-card.json"

class ProjectsViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application.concat
    private val _ui = MutableStateFlow(ProjectsUi())
    val ui: StateFlow<ProjectsUi> = _ui

    fun reload() {
        viewModelScope.launch {
            try {
                val list = app.api.listProjects()
                val cards = withContext(Dispatchers.IO) {
                    list.filter { File(it.path).isDirectory }.map { info -> card(info) }
                }
                _ui.update { it.copy(projects = cards, loading = false, fake = app.api.engine.isFake) }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                _ui.update {
                    it.copy(
                        loading = false,
                        message = errorCause(
                            error,
                            getApplication<Application>().getString(R.string.phoneJobs_didNotWork),
                        ),
                    )
                }
            }
        }
    }

    /** The frame the editor left in the folder; the in-memory engine paints one on asking. */
    private suspend fun card(info: ProjectInfo): ProjectCard {
        val folder = File(info.path)
        val thumb = File(folder, THUMBNAIL)
        if (!thumb.exists() && app.api.engine.isFake) {
            try {
                app.api.previewFrameTo(info.path, 0.5, thumb.absolutePath, 270, (270.0 * info.height / info.width.coerceAtLeast(1)).toInt())
            } catch (_: Exception) {
            }
        }
        val image = if (thumb.exists()) {
            try {
                BitmapFactory.decodeFile(thumb.absolutePath)?.asImageBitmap()
            } catch (_: Exception) {
                null
            }
        } else {
            null
        }
        val duration = try {
            File(folder, CARD).takeIf { it.exists() }?.let { JSONObject(it.readText()).optDouble("duration").takeIf { d -> !d.isNaN() && d > 0 } }
        } catch (_: Exception) {
            null
        }
        val bytes = folder.walkTopDown().filter { it.isFile }.sumOf { it.length() }
        return ProjectCard(info, image, duration, bytes)
    }

    fun create(
        name: String,
        aspect: Aspect,
        formatId: String? = null,
        onOpen: (String) -> Unit,
        onError: (String) -> Unit = { message ->
            _ui.update { it.copy(message = message) }
        },
    ) {
        viewModelScope.launch {
            try {
                val path = app.api.createProject(app.projectsDir.absolutePath, name.trim(), aspect.width, aspect.height, 30)
                // Reels and TikTok share a size: the chosen format is
                // remembered for this project, not guessed from size.
                if (formatId != null) {
                    ProjectUiState(getApplication()).setFormatId(path, formatId)
                    ProjectUiState(getApplication()).setSocialPresetId(path, formatId)
                }
                reload()
                onOpen(path)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                // The create screen stays up with the cause shown; the
                // user is never trapped on a dead screen.
                onError(
                    errorCause(
                        error,
                        getApplication<Application>().getString(R.string.phoneProjects_createFailed),
                    ),
                )
            }
        }
    }

    private fun markBusy(path: String): Boolean {
        if (path in _ui.value.busyPaths) return false
        _ui.update { it.copy(busyPaths = it.busyPaths + path) }
        return true
    }

    private fun unmarkBusy(path: String) {
        _ui.update { it.copy(busyPaths = it.busyPaths - path) }
    }

    private fun fail(error: Exception, fallbackRes: Int) {
        _ui.update {
            it.copy(
                message = errorCause(
                    error,
                    getApplication<Application>().getString(fallbackRes),
                ),
            )
        }
    }

    /** A new name: open, `project.save` with the name, close — closed even when the rename fails. */
    fun rename(project: ProjectInfo, name: String) {
        if (!markBusy(project.path)) return
        viewModelScope.launch {
            try {
                app.api.open(project.path)
                try {
                    app.api.rename(project.path, name.trim())
                } finally {
                    runCatching { app.api.close(project.path, save = false) }
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                fail(error, R.string.phoneProjects_renameFailed)
            } finally {
                unmarkBusy(project.path)
                reload()
            }
        }
    }

    /** The folder copied beside itself, then renamed as a project of its own. */
    fun duplicate(project: ProjectInfo) {
        if (!markBusy(project.path)) return
        viewModelScope.launch {
            var target: File? = null
            try {
                val source = File(project.path)
                val name = uniqueName(getApplication<Application>().getString(R.string.phoneProjects_copyName, project.name))
                val folder = File(source.parentFile, name.replace(Regex("[^A-Za-z0-9 _.-]"), "_"))
                target = folder
                withContext(Dispatchers.IO) { source.copyRecursively(folder, overwrite = false) }
                app.api.open(folder.absolutePath)
                try {
                    app.api.rename(folder.absolutePath, name)
                } finally {
                    runCatching { app.api.close(folder.absolutePath, save = false) }
                }
                // The copy keeps the original's format and Redes preset.
                val uiState = ProjectUiState(getApplication())
                uiState.formatId(project.path)?.let { uiState.setFormatId(folder.absolutePath, it) }
                uiState.socialPresetId(project.path)?.let {
                    uiState.setSocialPresetId(folder.absolutePath, it)
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                // A half-made copy does not stay behind as a broken project.
                target?.let { folder ->
                    runCatching { app.api.close(folder.absolutePath, save = false) }
                    withContext(Dispatchers.IO) { runCatching { folder.deleteRecursively() } }
                }
                fail(error, R.string.phoneProjects_copyFailed)
            } finally {
                unmarkBusy(project.path)
                reload()
            }
        }
    }

    /** The project packed into a template, as the window's Save as template does: open, `template.save`, close. */
    fun saveTemplate(project: ProjectInfo) {
        if (!markBusy(project.path)) return
        viewModelScope.launch {
            val context = getApplication<Application>()
            try {
                app.api.open(project.path)
                val saved = try {
                    app.api.saveTemplate(project.path, project.name)
                } finally {
                    runCatching { app.api.close(project.path, save = false) }
                }
                _ui.update {
                    it.copy(
                        message = if (saved.slots.isEmpty()) context.getString(R.string.phoneTemplates_savedNoSlots, saved.name)
                        else context.getString(R.string.studio_savedTemplate, saved.name),
                    )
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                fail(error, R.string.phoneJobs_didNotWork)
            } finally {
                unmarkBusy(project.path)
            }
        }
    }

    private fun uniqueName(base: String): String {
        val taken = _ui.value.projects.map { it.info.name }.toSet()
        if (base !in taken) return base
        var n = 2
        while ("$base $n" in taken) n++
        return "$base $n"
    }

    fun delete(project: ProjectInfo) {
        if (!markBusy(project.path)) return
        viewModelScope.launch {
            try {
                runCatching { app.api.close(project.path, save = false) }
                val gone = withContext(Dispatchers.IO) {
                    val folder = File(project.path)
                    folder.deleteRecursively() && !folder.exists()
                }
                if (!gone) {
                    _ui.update {
                        it.copy(
                            message = getApplication<Application>()
                                .getString(R.string.phoneProjects_deleteFailed),
                        )
                    }
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                fail(error, R.string.phoneProjects_deleteFailed)
            } finally {
                unmarkBusy(project.path)
                reload()
            }
        }
    }

    fun dismissMessage() = _ui.update { it.copy(message = null) }
}

/** Two project cards on a phone, three or four on a tablet, more beyond. */
@Composable
private fun tileColumns() =
    app.concat.editor.ui.projectColumns(LocalConfiguration.current.screenWidthDp)

/**
 * Home: a big New project card, quick actions, and the projects as a grid
 * of cards with their frames, lengths and dates. A long press on a card
 * renames, duplicates or deletes it.
 */
@Composable
fun ProjectsScreen(
    onOpen: (path: String, tool: String?) -> Unit,
    onSettings: () -> Unit = {},
    /** The new-project screen is up: the bottom bar must not abandon it. */
    onCreatingChange: (Boolean) -> Unit = {},
    model: ProjectsViewModel = viewModel(),
) {
    val ui by model.ui.collectAsStateWithLifecycle()
    var query by rememberSaveable { mutableStateOf("") }
    var searching by rememberSaveable { mutableStateOf(false) }
    var creating by remember { mutableStateOf<String?>(null) }
    var templates by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf<ProjectInfo?>(null) }
    var deleting by remember { mutableStateOf<ProjectInfo?>(null) }
    LaunchedEffect(Unit) { model.reload() }
    LaunchedEffect(creating) { onCreatingChange(creating != null) }
    val shown = ui.projects.filter { query.isBlank() || it.info.name.contains(query.trim(), ignoreCase = true) }

    val windowDp = LocalConfiguration.current.screenWidthDp
    val contentCap = app.concat.editor.ui.contentMaxWidthDp(
        app.concat.editor.ui.windowClass(windowDp),
    )
    val sidePadding = if (windowDp > contentCap) {
        ((windowDp - contentCap) / 2).dp
    } else {
        Spacing.lg
    }
    LazyVerticalGrid(
        columns = GridCells.Fixed(if (windowDp < 600) 1 else tileColumns()),
        modifier = Modifier.fillMaxSize().background(ConcatColors.page).safeDrawingPadding(),
        contentPadding = PaddingValues(horizontal = sidePadding, vertical = Spacing.md),
        horizontalArrangement = Arrangement.spacedBy(Spacing.md),
        verticalArrangement = Arrangement.spacedBy(0.dp),
    ) {
        item(span = { GridItemSpan(maxLineSpan) }) {
            Column {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("JamboCut", style = ConcatType.display, color = ConcatColors.fg, modifier = Modifier.weight(1f))
                }
                if (ui.fake) {
                    Text(stringResource(R.string.phoneProjects_inMemory), style = ConcatType.caption, color = ConcatColors.fgDim)
                }
            }
        }
        item(span = { GridItemSpan(maxLineSpan) }) { NewProjectCard { creating = "" } }
        item(span = { GridItemSpan(maxLineSpan) }) {
            Row(Modifier.padding(top = Spacing.sm), verticalAlignment = Alignment.CenterVertically) {
                Text("[+] " + stringResource(R.string.phoneProjects_projects).uppercase(), style = ConcatType.label, color = ConcatColors.fg)
                if (ui.projects.isNotEmpty()) {
                    Text("  ${ui.projects.size}", style = ConcatType.label, color = ConcatColors.fgDim)
                }
                Spacer(Modifier.weight(1f))
                IconAction(ConcatIcons.Shapes, stringResource(R.string.mediaPane_templates), {
                    templates = true
                }, size = 20.dp)
                IconAction(if (searching) ConcatIcons.Close else ConcatIcons.Search, stringResource(if (searching) R.string.phoneProjects_stopSearching else R.string.phoneCommon_search), {
                    searching = !searching
                    if (!searching) query = ""
                }, size = 20.dp)
            }
        }
        if (searching) {
            item(span = { GridItemSpan(maxLineSpan) }) { SearchField(query) { query = it } }
        }
        if (!ui.loading && shown.isEmpty()) {
            item(span = { GridItemSpan(maxLineSpan) }) {
                Text(
                    if (ui.projects.isEmpty()) stringResource(R.string.phoneProjects_none) else stringResource(R.string.phoneProjects_noMatch, query),
                    style = ConcatType.body,
                    color = ConcatColors.fgMuted,
                    modifier = Modifier.padding(vertical = Spacing.xl),
                )
            }
        }
        items(shown, key = { it.info.path }) { card ->
            ProjectTile(
                card,
                busy = card.info.path in ui.busyPaths,
                onOpen = { onOpen(card.info.path, null) },
                onRename = { renaming = card.info },
                onDuplicate = { model.duplicate(card.info) },
                onSaveTemplate = { model.saveTemplate(card.info) },
                onDelete = { deleting = card.info },
            )
        }
    }

    creating?.let { tool ->
        NewProjectScreen(
            onDismiss = { creating = null },
            onCreate = { name, aspect, formatId, onError ->
                model.create(name, aspect, formatId, { path ->
                    creating = null
                    onOpen(path, tool.ifEmpty { null })
                }, onError)
            },
        )
    }
    renaming?.let { project ->
        NameDialog(stringResource(R.string.phoneProjects_renameProject), project.name, stringResource(R.string.phoneCommon_rename), onDismiss = { renaming = null }) {
            model.rename(project, it)
            renaming = null
        }
    }
    deleting?.let { project ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            containerColor = ConcatColors.launchRaised,
            title = { Text(stringResource(R.string.phoneProjects_deleteTitle, project.name), style = ConcatType.title) },
            text = { Text(stringResource(R.string.phoneProjects_deleteBody), style = ConcatType.body, color = ConcatColors.fgMuted) },
            confirmButton = {
                TextButton(onClick = {
                    model.delete(project)
                    deleting = null
                }) { Text(stringResource(R.string.common_delete), color = ConcatColors.danger) }
            },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text(stringResource(R.string.common_cancel)) } },
        )
    }
    if (templates) {
        TemplatesSheet(onDismiss = { templates = false }, onOpen = { path ->
            templates = false
            model.reload()
            onOpen(path, null)
        })
    }
    ui.message?.let { message ->
        AlertDialog(
            onDismissRequest = model::dismissMessage,
            containerColor = ConcatColors.launchRaised,
            confirmButton = { TextButton(onClick = model::dismissMessage) { Text(stringResource(R.string.phoneCommon_ok)) } },
            text = { Text(message) },
        )
    }
}

@Composable
private fun NewProjectCard(onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().height(52.dp)
            .border(1.dp, ConcatColors.lineStrong, RoundedCornerShape(4.dp))
            .clickable(onClickLabel = stringResource(R.string.start_newProject), onClick = onClick)
            .padding(horizontal = Spacing.lg),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        Text("+ " + stringResource(R.string.start_newProject), style = ConcatType.body, color = ConcatColors.fg)
    }
}

@Composable
private fun SearchField(query: String, onChange: (String) -> Unit) {
    BasicTextField(
        value = query,
        onValueChange = onChange,
        singleLine = true,
        textStyle = ConcatType.body.copy(color = ConcatColors.fg),
        cursorBrush = SolidColor(ConcatColors.accent),
        decorationBox = { field ->
            Row(
                Modifier.fillMaxWidth().height(40.dp).clip(RoundedCornerShape(Radii.md)).background(ConcatColors.launchField).padding(horizontal = Spacing.md),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ConcatIcon(ConcatIcons.Search, tint = ConcatColors.fgDim, size = 18.dp)
                Spacer(Modifier.width(Spacing.sm))
                Box(Modifier.weight(1f)) {
                    if (query.isEmpty()) Text(stringResource(R.string.start_searchProjects), style = ConcatType.body, color = ConcatColors.fgDim)
                    field()
                }
            }
        },
    )
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ProjectTile(card: ProjectCard, busy: Boolean, onOpen: () -> Unit, onRename: () -> Unit, onDuplicate: () -> Unit, onSaveTemplate: () -> Unit, onDelete: () -> Unit) {
    var menu by remember { mutableStateOf(false) }
    val haptics = LocalHapticFeedback.current
    val project = card.info
    Column {
        Row(
            Modifier.fillMaxWidth().combinedClickable(
                onClick = onOpen,
                onLongClick = {
                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                    menu = true
                },
                onLongClickLabel = stringResource(R.string.trackHeader_more),
            ).padding(vertical = Spacing.md),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Spacing.md),
        ) {
            Box(
                Modifier.size(width = 54.dp, height = 72.dp)
                    .clip(RoundedCornerShape(4.dp)).background(ConcatColors.accent),
                contentAlignment = Alignment.Center,
            ) {
                if (card.thumbnail != null) {
                    Image(card.thumbnail, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                } else {
                    ConcatIcon(ConcatIcons.Film, tint = Color.White.copy(alpha = 0.7f), size = 22.dp)
                }
                card.duration?.let {
                    Text(
                        secondsLabel(it),
                        style = ConcatType.badge, color = Color.White,
                        modifier = Modifier.align(Alignment.BottomStart).padding(4.dp)
                            .clip(RoundedCornerShape(4.dp)).background(Color.Black.copy(alpha = 0.6f))
                            .padding(horizontal = 4.dp, vertical = 1.dp),
                    )
                }
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(project.name, style = ConcatType.body, color = ConcatColors.fg, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(
                    listOfNotNull(
                        aspectLabel(project.width, project.height),
                        openedLabel(project.openedAt).ifEmpty { null },
                        Formatter.formatShortFileSize(LocalContext.current, card.bytes),
                    ).joinToString(" · "),
                    style = ConcatType.caption, color = ConcatColors.fgDim,
                )
            }
            Box {
                IconAction(ConcatIcons.More, stringResource(R.string.trackHeader_more), { menu = true }, tint = ConcatColors.fgDim, size = 18.dp, box = 36.dp)
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }, containerColor = ConcatColors.launchRaised) {
                    DropdownMenuItem(text = { Text(stringResource(R.string.phoneCommon_rename)) }, enabled = !busy, onClick = { menu = false; onRename() })
                    DropdownMenuItem(text = { Text(stringResource(R.string.studio_duplicate)) }, enabled = !busy, onClick = { menu = false; onDuplicate() })
                    DropdownMenuItem(text = { Text(stringResource(R.string.phoneTemplates_saveAs)) }, enabled = !busy, onClick = { menu = false; onSaveTemplate() })
                    DropdownMenuItem(text = { Text(stringResource(R.string.common_delete), color = ConcatColors.danger) }, enabled = !busy, onClick = { menu = false; onDelete() })
                }
            }
            Text(">", style = ConcatType.body, color = ConcatColors.fgDim)
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(ConcatColors.line))
    }
}

private fun aspectLabel(width: Int, height: Int): String = when {
    width <= 0 || height <= 0 -> ""
    width * 16 == height * 9 -> "9:16"
    width * 5 == height * 4 -> "4:5"
    width == height -> "1:1"
    width * 9 == height * 16 -> "16:9"
    else -> "${width}×${height}"
}

/** When it was last opened: recents give milliseconds (the in-memory engine) or seconds (the engine). */
private fun openedLabel(openedAt: Long): String {
    if (openedAt <= 0) return ""
    val ms = if (openedAt < 100_000_000_000L) openedAt * 1000 else openedAt
    return DateUtils.getRelativeTimeSpanString(ms, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS).toString()
}

/**
 * New project as its own screen, as approved: name, the format this
 * video is born with, Criar. Failure stays here with the cause shown;
 * success opens the project. No dialog, no nested lazy grid.
 */
@Composable
private fun NewProjectScreen(
    onDismiss: () -> Unit,
    onCreate: (String, Aspect, String, (String) -> Unit) -> Unit,
) {
    val initial = stringResource(R.string.phoneProjects_defaultName, SimpleDateFormat("MMM d HH.mm", Locale.getDefault()).format(Date()))
    val untitled = stringResource(R.string.phoneProjects_untitled)
    var name by remember { mutableStateOf(initial) }
    var format by remember { mutableStateOf(app.concat.editor.agent.ProjectFormats.all.first()) }
    var creating by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    // Back while creating stays here: the create either lands or
    // fails with its cause; it never abandons the screen mid-flight.
    BackHandler { if (!creating) onDismiss() }
    Column(
        Modifier.fillMaxSize().background(ConcatColors.page).safeDrawingPadding()
            // A screen of its own: touches do not fall through to the
            // project list behind it.
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
            ) {}
            .padding(horizontal = Spacing.lg, vertical = Spacing.md),
        verticalArrangement = Arrangement.spacedBy(Spacing.md),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconAction(
                ConcatIcons.ChevronLeft, stringResource(R.string.phoneCommon_back),
                onDismiss, enabled = !creating,
            )
            Text(stringResource(R.string.start_newProject), style = ConcatType.title, color = ConcatColors.fg)
        }
        OutlinedTextField(
            value = name, onValueChange = { name = it }, singleLine = true,
            label = { Text(stringResource(R.string.common_name)) },
            modifier = Modifier.fillMaxWidth(),
            enabled = !creating,
        )
        Text("[+] " + stringResource(R.string.phoneProjects_format).uppercase(), style = ConcatType.label, color = ConcatColors.fg)
        Column(Modifier.weight(1f).fillMaxWidth()) {
            for (option in app.concat.editor.agent.ProjectFormats.all) {
                val preset = app.concat.editor.agent.SocialPresets.all.firstOrNull { it.id == option.id }
                val picked = format.id == option.id
                Row(
                    Modifier.fillMaxWidth()
                        .background(if (picked) ConcatColors.accentSoft else Color.Transparent)
                        .clickable(enabled = !creating) { format = option }
                        .padding(vertical = Spacing.md, horizontal = Spacing.sm),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
                ) {
                    Text(if (picked) "[x]" else "[ ]", style = ConcatType.label, color = ConcatColors.accent)
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            if (preset != null) stringResource(preset.labelRes)
                            else stringResource(R.string.phoneAgent_presetYoutube),
                            style = ConcatType.body, color = ConcatColors.fg,
                        )
                        Text(
                            "${option.width}×${option.height} · ${option.fps} fps" +
                                (preset?.let { " · " + stringResource(it.safeAreaRes) } ?: ""),
                            style = ConcatType.caption, color = ConcatColors.fgDim,
                        )
                    }
                    Text(
                        option.aspectLabel, style = ConcatType.badge, color = ConcatColors.accent,
                        modifier = Modifier.border(1.dp, ConcatColors.accent, RoundedCornerShape(4.dp))
                            .padding(horizontal = 6.dp, vertical = 2.dp),
                    )
                }
                Box(Modifier.fillMaxWidth().height(1.dp).background(ConcatColors.line))
            }
        }
        error?.let {
            Text(it, style = ConcatType.body, color = ConcatColors.danger)
        }
        Row(
            Modifier.fillMaxWidth().height(52.dp)
                .clip(RoundedCornerShape(4.dp))
                .background(if (creating) ConcatColors.raised else ConcatColors.accent)
                .clickable(enabled = !creating) {
                    creating = true
                    error = null
                    val aspect = Aspect.entries.first { it.width == format.width && it.height == format.height }
                    onCreate(name.ifBlank { untitled }, aspect, format.id) { message ->
                        creating = false
                        error = message
                    }
                },
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center,
        ) {
            Text(
                if (creating) stringResource(R.string.phoneCommon_loading)
                else stringResource(R.string.start_create),
                style = ConcatType.body, color = ConcatColors.onAccent,
            )
        }
    }
}

@Composable
private fun NameDialog(title: String, current: String, action: String, onDismiss: () -> Unit, onDone: (String) -> Unit) {
    var name by remember { mutableStateOf(current) }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = ConcatColors.launchRaised,
        title = { Text(title, style = ConcatType.title) },
        text = { OutlinedTextField(value = name, onValueChange = { name = it }, singleLine = true) },
        confirmButton = { TextButton(onClick = { onDone(name) }, enabled = name.isNotBlank()) { Text(action) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.common_cancel)) } },
    )
}
