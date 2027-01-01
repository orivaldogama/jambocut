// SPDX-License-Identifier: AGPL-3.0-or-later
// SPDX-FileCopyrightText: 2026 Jareer Abdullah

package app.concat.editor.ui.editor

import android.app.Application
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.res.stringResource
import app.concat.editor.R
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.AndroidExternalSurface
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import app.concat.editor.agent.SocialPresets
import app.concat.editor.api.Clip
import app.concat.editor.api.ClipKind
import app.concat.editor.api.ProjectView
import app.concat.editor.concat
import app.concat.editor.ui.components.AccentButton
import app.concat.editor.ui.components.ConcatIcon
import app.concat.editor.ui.components.IconAction
import app.concat.editor.ui.components.ToolButton
import app.concat.editor.ui.icons.ConcatIcons
import app.concat.editor.ui.shortTimecode
import app.concat.editor.ui.theme.ConcatColors
import app.concat.editor.ui.theme.ConcatType
import app.concat.editor.ui.theme.Dimens
import app.concat.editor.ui.theme.Motion
import app.concat.editor.ui.theme.Radii
import app.concat.editor.ui.theme.Spacing
import app.concat.editor.ui.ChatArrangement
import app.concat.editor.ui.ProjectUiState
import app.concat.editor.ui.chatArrangement
import app.concat.editor.ui.resolveSavedFormat
import app.concat.editor.ui.windowClass
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items as gridItems
import kotlinx.coroutines.delay

/** Which row of tools shows when nothing is selected. */
private enum class Menu { Root, Audio, Text }

/** A tool's options, open above the toolbar. */
private enum class Panel { Speed, Volume, Opacity, Fade, Crop, Mask, Animation, TextNew, TextEdit, Effects, Filters, Transitions, Aspect, Background, Captions, Speech, Voiceover, Stickers, Cover, Social, Assets }

/** The panels that belong to the selected clip, closed when it is let go. */
private val CLIP_PANELS = setOf(Panel.Speed, Panel.Volume, Panel.Opacity, Panel.Fade, Panel.Crop, Panel.Mask, Panel.Animation, Panel.TextEdit, Panel.Effects, Panel.Filters)

/** One tool of the bottom toolbar. */
private class Tool(val icon: ImageVector, val label: String, val enabled: Boolean = true, val active: Boolean = false, val onClick: () -> Unit)

/**
 * The editor: a top bar, the preview (at most about 42% of
 * the height: the timeline is the product), the transport, the timeline,
 * and a scrollable toolbar whose tools open their options in a panel
 * above it. [startTool] opens a panel at once ("captions", "speech").
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun EditorScreen(path: String, session: Int, onClosed: () -> Unit, startTool: String? = null) {
    val application = LocalContext.current.applicationContext as Application
    val model: EditorViewModel = viewModel(
        key = "$path#$session",
        factory = viewModelFactory { initializer { EditorViewModel(application, path) } },
    )
    // The panels' own models, one each per open project: their jobs outlive the panel.
    val captions: CaptionsViewModel = viewModel(
        key = "$path#$session#captions",
        factory = viewModelFactory { initializer { CaptionsViewModel(application, path) } },
    )
    val speech: SpeechViewModel = viewModel(
        key = "$path#$session#speech",
        factory = viewModelFactory { initializer { SpeechViewModel(application, path) } },
    )
    val voiceover: VoiceoverViewModel = viewModel(
        key = "$path#$session#voiceover",
        factory = viewModelFactory { initializer { VoiceoverViewModel(application) } },
    )
    val catalogue: CatalogueViewModel = viewModel(
        key = "catalogue",
        factory = viewModelFactory { initializer { CatalogueViewModel(application) } },
    )
    val ui by model.ui.collectAsStateWithLifecycle()
    val haptics = LocalHapticFeedback.current
    var menu by remember { mutableStateOf(Menu.Root) }
    var panel by remember {
        mutableStateOf(
            when (startTool) {
                "captions" -> Panel.Captions
                "speech" -> Panel.Speech
                else -> null
            },
        )
    }
    var shownPanel by remember { mutableStateOf(panel) }
    if (panel != null) shownPanel = panel
    var catalogueShelf by remember { mutableStateOf<Shelf?>(null) }
    var catalogueAdjust by remember { mutableStateOf(false) }
    var exporting by remember { mutableStateOf(false) }
    // Social safe-area guides over the preview: off until a preset is picked
    // in the Redes panel, and only a guide — the export is untouched.
    // The preset is the project's own: the one it was born with, or
    // the last one picked in Redes for it.
    val projectUiState = remember { ProjectUiState(application) }
    var socialPreset by remember {
        mutableStateOf(
            SocialPresets.all.firstOrNull {
                it.id == resolveSavedFormat(
                    projectUiState.socialPresetId(path) ?: projectUiState.formatId(path),
                    SocialPresets.all.map { preset -> preset.id }.toSet(),
                    bySizeId = null,
                )
            } ?: SocialPresets.all.first(),
        )
    }
    var socialGuides by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf(false) }
    var allTools by remember { mutableStateOf(false) }
    // The project agent: one chat, floating over the editor; every
    // tool it runs refreshes the timeline and preview at once.
    val agent = rememberAgentChat(path) { model.refreshAfterAgentEdit() }
    DisposableEffect(agent) {
        onDispose { agent.dispose() }
    }
    var fullscreen by remember { mutableStateOf(false) }
    var inlineEdit by remember { mutableStateOf<String?>(null) }

    // Pause when the app is covered; save when it is no longer seen.
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle, model) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_PAUSE -> model.pause()
                Lifecycle.Event.ON_STOP -> model.stopped()
                Lifecycle.Event.ON_START -> model.started()
                else -> Unit
            }
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    BackHandler {
        when {
            agent.visible -> agent.hide()
            inlineEdit != null -> inlineEdit = null
            fullscreen -> fullscreen = false
            // Back stops a voiceover take instead of leaving it
            // recording behind a closed panel.
            panel == Panel.Voiceover -> {
                voiceover.discard()
                panel = null
            }
            panel != null -> panel = null
            ui.selected != null -> model.select(null)
            menu != Menu.Root -> menu = Menu.Root
            else -> model.close(onClosed)
        }
    }

    val pickVisual = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(50)) { uris ->
        model.import(uris, audio = false)
    }
    val pickOverlay = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(10)) { uris ->
        model.importOverlay(uris)
    }
    val pickAudio = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        model.import(uris, audio = true)
    }
    val pickReplacement = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        model.replace(uri)
    }
    val pickCover = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        model.setCoverPicture(uri)
    }
    val pickReplacementSound = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        model.replace(uri)
    }
    fun addMedia() = pickVisual.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo))

    val view = ui.view
    // Opened for captions on a project with nothing in it to caption (the
    // home's Auto captions): the video is asked for first, then the
    // captions open on it. Cancelling the pick still opens the captions.
    var askedForVideo by remember { mutableStateOf(startTool != "captions") }
    val pickForCaptions = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) model.import(listOf(uri), audio = false)
        panel = Panel.Captions
    }
    LaunchedEffect(view != null) {
        if (askedForVideo || view == null) return@LaunchedEffect
        askedForVideo = true
        if (view.clips.none { it.kind.hasSound }) {
            panel = null
            pickForCaptions.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly))
        }
    }
    val coverImage = remember(ui.cover) { ui.cover?.asImageBitmap() }
    val selected = view?.clip(ui.selected)
    val mainTrackId = view?.let { v -> v.tracks.getOrNull(mainTrackIndex(v))?.id }

    // A clip's panels go when the clip does.
    LaunchedEffect(selected?.id) {
        if (selected == null && panel in CLIP_PANELS) panel = null
        if (selected != null && panel == Panel.TextNew) panel = null
    }

            val tools = toolsFor(
                selected = selected,
                menu = menu,
                mainTrackId = mainTrackId,
                panel = panel,
                actions = ToolActions(
                    openPanel = { panel = if (panel == it) null else it },
                    setMenu = { menu = it },
                    deselect = {
                        model.select(null)
                        panel = null
                    },
                    addMedia = ::addMedia,
                    addOverlay = { pickOverlay.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo)) },
                    addAudio = { pickAudio.launch(arrayOf("audio/*")) },
                    replace = { sound ->
                        if (sound) pickReplacementSound.launch(arrayOf("audio/*"))
                        else pickReplacement.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo))
                    },
                    reversing = ui.reversing,
                    view = view,
                    selectMain = { model.selectAtPlayhead(mainTrackId) },
                    split = {
                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                        model.split()
                    },
                    catalogue = { shelf, adjust ->
                        catalogueAdjust = adjust
                        catalogueShelf = shelf
                    },
                    model = model,
                ),
            )

    Box(Modifier.fillMaxSize().background(ConcatColors.page).safeDrawingPadding()) {
        val imeVisible = WindowInsets.isImeVisible
        val shape = editorShape()
        EditorFrame(
            shape = shape,
            fullscreen = fullscreen,
            typing = imeVisible,
            panelOpen = panel != null,
            top = {
                TopBar(
                name = view?.name ?: "",
                resolution = view?.let { resolutionLabel(it) } ?: "",
                canExport = view != null && view.clips.isNotEmpty() && !ui.busy && !ui.closing,
                onClose = { model.close(onClosed) },
                onRename = { renaming = true },
                onExport = { exporting = true },
              )
            },
            // The preview, letterboxed on the page.
            preview = {
              BoxWithConstraints(
                Modifier.fillMaxSize().padding(vertical = 6.dp),
                contentAlignment = Alignment.Center,
              ) {
                if (view != null) {
                    val aspect = if (view.height > 0) view.width.toFloat() / view.height else 9f / 16f
                    val roomW = maxWidth - 24.dp
                    val roomH = maxHeight
                    val (w, h) = if (roomW / roomH > aspect) Pair(roomH * aspect, roomH) else Pair(roomW, roomW / aspect)
                    Box(Modifier.size(w, h).background(Color.Black)) {
                        PreviewSurface(model, Modifier.fillMaxSize())
                        if (socialGuides) SafeAreaGuides(socialPreset, Modifier.fillMaxSize())
                        if (ui.previewSlower) SlowerPreviewNote(Modifier.align(Alignment.BottomCenter))
                        PreviewOverlay(
                            view = view,
                            position = ui.position,
                            selected = if (inlineEdit != null) null else ui.selected,
                            mainTrackId = mainTrackId,
                            bounds = ui.bounds,
                            onSelect = {
                                model.select(it)
                                if (it != null) menu = Menu.Root
                            },
                            onCommit = { id, p -> model.setTransform(id, p.scale, p.offsetX, p.offsetY, p.rotation) },
                            onEditText = {
                                model.pause()
                                inlineEdit = it
                            },
                            liveResetKey = ui.editFailures,
                        )
                        inlineEdit?.let { id ->
                            view.clip(id)?.let { clip ->
                                InlineTextEditor(clip, w, h, onDone = { content ->
                                    val style = clip.text
                                    model.saveText(
                                        clip.id, content,
                                        style?.optDouble("fontSize", 0.07) ?: 0.07,
                                        style?.optString("color", "#ffffff") ?: "#ffffff",
                                    )
                                    inlineEdit = null
                                })
                            }
                        }
                    }
                }
                if (view == null) {
                    // Restored or opened onto a project that would not
                    // open: the cause and a way to try again, not a
                    // blank editor.
                    Column(
                        Modifier.align(Alignment.Center).padding(horizontal = Spacing.xl),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(Spacing.md),
                    ) {
                        Text(
                            ui.openError ?: stringResource(R.string.phoneCommon_loading),
                            style = ConcatType.body,
                            color = ConcatColors.fgMuted,
                            textAlign = TextAlign.Center,
                        )
                        if (ui.openError != null) {
                            AccentButton(
                                stringResource(R.string.phoneAi_retry),
                                model::retryOpen,
                            )
                        }
                    }
                }
                // What the editor has to say, for a moment, over the bottom of the preview.
                ui.message?.let { message ->
                    LaunchedEffect(message) {
                        delay(3500)
                        model.dismissMessage()
                    }
                    Box(
                        Modifier.align(Alignment.BottomCenter).padding(horizontal = Spacing.xl, vertical = Spacing.sm)
                            .clip(RoundedCornerShape(Radii.lg)).background(ConcatColors.raised).clickable { model.dismissMessage() }
                            .padding(horizontal = Spacing.lg, vertical = 10.dp),
                    ) { Text(message, style = ConcatType.label, color = ConcatColors.fg, textAlign = TextAlign.Center) }
                }
              }
            },
            transport = {
              Transport(
                position = ui.position,
                duration = view?.duration ?: 0.0,
                playing = ui.playing,
                canUndo = view?.canUndo == true && !ui.busy && !ui.closing,
                canRedo = view?.canRedo == true && !ui.busy && !ui.closing,
                keyframe = selected?.takeIf { it.placeable }?.let { clip ->
                    val at = ((ui.position - clip.start) / clip.duration.coerceAtLeast(1e-6)).coerceIn(0.0, 1.0)
                    clip.keyedAt(at, 0.5 / ((view?.fps ?: 30.0) * clip.duration.coerceAtLeast(1e-6)))
                },
                fullscreen = fullscreen,
                onPlay = model::togglePlay,
                onUndo = model::undo,
                onRedo = model::redo,
                onKeyframe = { if (!ui.busy && !ui.closing) model.toggleKeyframe() },
                onFullscreen = { fullscreen = !fullscreen },
              )
            },
            timeline = {
                    if (view != null) {
                        Timeline(
                            view = view,
                            projectPath = path,
                            media = application.concat.media,
                            position = ui.position,
                            selected = ui.selected,
                            onScrub = model::scrubTo,
                            onSelect = {
                                model.select(it)
                                if (it != null) menu = Menu.Root
                            },
                            onMove = model::move,
                            onTrim = model::trim,
                            onAddMedia = ::addMedia,
                            onTransition = { next ->
                                model.select(next)
                                panel = Panel.Transitions
                            },
                            onMuteTrack = model::setTrackSoundMuted,
                            onCover = {
                                model.select(null)
                                panel = Panel.Cover
                            },
                            cover = coverImage,
                        )
                    }
            },
            panel = {
                // Clipped, so a panel sliding up never draws over the toolbar.
                Box(Modifier.fillMaxSize().clipToBounds()) {
                    PanelSlot(visible = panel != null, modifier = Modifier.align(Alignment.BottomCenter)) {
                        Box(Modifier.fillMaxWidth()) {
                            val close = { panel = null }
                            when (shownPanel) {
                                Panel.Speed -> selected?.let { SpeedPanel(it, model::setSpeed, close, syncKey = ui.editFailures) }
                                Panel.Volume -> selected?.let { VolumePanel(it, model::setVolume, model::toggleMute, close, syncKey = ui.editFailures) }
                                Panel.Opacity -> selected?.let { OpacityPanel(it, model::setOpacity, close, syncKey = ui.editFailures) }
                                Panel.Fade -> selected?.let { FadePanel(it, model::setFades, close, syncKey = ui.editFailures) }
                                Panel.Crop -> selected?.let { CropPanel(it, { patch -> model.setLook(R.string.clipInspector_crop, patch) }, close, syncKey = ui.editFailures) }
                                Panel.Mask -> selected?.let { MaskPanel(it, { patch -> model.setLook(R.string.mask_title, patch) }, close, syncKey = ui.editFailures) }
                                Panel.Animation -> selected?.let { AnimationPanel(it, { patch -> model.setLook(R.string.phoneClipLook_animation, patch) }, close, syncKey = ui.editFailures) }
                                Panel.TextNew -> TextPanel(null, { c, s, col, wt -> model.saveText(null, c, s, col, wt) }, close)
                                Panel.TextEdit -> selected?.let { clip ->
                                    TextPanel(
                                        clip,
                                        { c, s, col, wt -> model.saveText(clip.id, c, s, col, wt) },
                                        close,
                                        caption = view?.tracks?.firstOrNull { it.id == clip.trackId }?.captions != null,
                                    )
                                }
                                Panel.Effects -> PackagePanel(Shelf.Effects, catalogue, model, onMore = {
                                    catalogueAdjust = false
                                    catalogueShelf = Shelf.Effects
                                }, onClose = close)
                                Panel.Filters -> PackagePanel(Shelf.Filters, catalogue, model, onMore = {
                                    catalogueAdjust = false
                                    catalogueShelf = Shelf.Filters
                                }, onClose = close)
                                Panel.Transitions -> PackagePanel(Shelf.Transitions, catalogue, model, onMore = {
                                    catalogueAdjust = false
                                    catalogueShelf = Shelf.Transitions
                                }, onClose = close)
                                Panel.Aspect -> view?.let { v ->
                                    AspectPanel(v, {
                                        model.setAspect(
                                            it.width, it.height,
                                            app.concat.editor.agent.ProjectFormats
                                                .bySize(it.width, it.height)?.id,
                                        )
                                    }, close)
                                }
                                Panel.Background -> BackgroundPanel(model::setBackground, close)
                                Panel.Cover -> CoverPanel(
                                    ui.cover,
                                    named = view?.cover != null,
                                    onFrame = model::setCoverFrame,
                                    onPicture = { pickCover.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
                                    onReset = model::resetCover,
                                    onClose = close,
                                )
                                Panel.Social -> SocialPanel(
                                    projectPath = path,
                                    preset = socialPreset,
                                    onPreset = {
                                        socialPreset = it
                                        socialGuides = true
                                        projectUiState.setSocialPresetId(path, it.id)
                                    },
                                    guides = socialGuides,
                                    onGuides = { socialGuides = it },
                                    cover = ui.cover,
                                    coverLabel = coverLabel(view?.cover),
                                    onCoverFrame = model::setCoverFrame,
                                    onCoverPicture = { pickCover.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
                                    onCoverReset = if (view?.cover != null) model::resetCover else null,
                                    onClose = close,
                                )
                                Panel.Assets -> AssetsPanel(path, model, close)
                                Panel.Stickers -> StickersPanel(ui.stickers, { card -> model.addSticker(card, stickerName(application, card)) }, close)
                                Panel.Captions -> CaptionsSheet(captions, model, preferClip = selected?.id, onDismiss = close)
                                Panel.Speech -> SpeechSheet(speech, model, onDismiss = close)
                                Panel.Voiceover -> VoiceoverSheet(voiceover, model, onDismiss = close)
                                null -> Unit
                            }
                        }
                    }
                }
            },
            tools = {
                    // While an edit lands, repeated taps do not queue
                    // the same action again.
                    val shownTools = if (ui.busy || ui.closing) {
                        tools.map { tool ->
                            Tool(tool.icon, tool.label, enabled = false, active = tool.active, onClick = tool.onClick)
                        }
                    } else {
                        tools
                    }
                    Toolbar(shownTools, key = "${selected?.kind}-${selected != null}-$menu", onAll = { allTools = true })
            },
        )
        // The agent floats over the editor: icon button and toasts
        // while hidden, a modal (phone) or side panel (tablet and
        // wider) while open, video and timeline always in view.
        val arrangement = chatArrangement(
            windowClass(LocalConfiguration.current.screenWidthDp),
        )
        if (agent.visible) {
            Box(
                Modifier.fillMaxSize().padding(12.dp),
                contentAlignment = if (arrangement == ChatArrangement.SidePanel) {
                    Alignment.CenterEnd
                } else {
                    Alignment.BottomCenter
                },
            ) {
                AgentChatSurface(agent, sidePanel = arrangement == ChatArrangement.SidePanel)
            }
        }
        // Fullscreen hides the button, never an approval: Allow/Deny
        // stays reachable while the agent waits for it.
        if (!fullscreen || agent.approval != null || agent.visible) {
            AgentFab(
                agent,
                Modifier.align(Alignment.BottomEnd)
                    .padding(end = 16.dp, bottom = Dimens.toolbar + 16.dp),
            )
        }
    }

    if (allTools) {
        val dialogTools = tools.filter { it.label.isNotEmpty() }.let { list ->
            if (ui.busy || ui.closing) {
                list.map { Tool(it.icon, it.label, enabled = false, active = it.active, onClick = it.onClick) }
            } else {
                list
            }
        }
        AllToolsDialog(dialogTools) { allTools = false }
    }
    catalogueShelf?.let { shelf ->
        CatalogueSheet(shelf, catalogue, model, catalogueAdjust, onDismiss = { catalogueShelf = null })
    }
    if (exporting) ExportSheet(model, onDismiss = { exporting = false })
    if (renaming && view != null) {
        RenameDialog(view.name, onDismiss = { renaming = false }) {
            model.rename(it)
            renaming = false
        }
    }
}

/** How the editor's parts sit in the window. */
private enum class EditorShape {
    /** Upright: the preview over the timeline, a panel over the timeline. */
    Stacked,

    /** A phone on its side: too short to stack, so the preview is beside the timeline. */
    Beside,

    /** A tablet on its side: the timeline the whole width, a panel beside the preview. */
    Desk,
}

/** By the window, not by the room left in it, so the keyboard coming up does not turn the editor. */
@Composable
private fun editorShape(): EditorShape {
    val window = LocalConfiguration.current
    return when {
        window.screenWidthDp <= window.screenHeightDp || window.screenWidthDp < Dimens.WIDE_FROM -> EditorShape.Stacked
        window.screenHeightDp < Dimens.TALL_FROM -> EditorShape.Beside
        else -> EditorShape.Desk
    }
}

/**
 * The editor's six parts, placed for the window's shape. One layout that
 * places the same parts elsewhere, so that turning the device keeps what
 * each was doing: words half typed, a take being recorded, the timeline's
 * scroll and zoom.
 */
@Composable
private fun EditorFrame(
    shape: EditorShape,
    fullscreen: Boolean,
    typing: Boolean,
    panelOpen: Boolean,
    top: @Composable () -> Unit,
    preview: @Composable () -> Unit,
    transport: @Composable () -> Unit,
    timeline: @Composable () -> Unit,
    panel: @Composable () -> Unit,
    tools: @Composable () -> Unit,
) {
    Layout(contents = listOf(top, preview, transport, timeline, panel, tools), modifier = Modifier.fillMaxSize()) { parts, room ->
        val width = room.maxWidth
        val height = room.maxHeight
        // On its side a phone has no height to spare for the bar once the
        // picture has the screen, or the keyboard has half of it.
        val bar = if (shape == EditorShape.Beside && (fullscreen || typing)) 0 else Dimens.topBar.roundToPx()
        val controls = Dimens.transport.roundToPx()
        val toolbar = if (fullscreen || typing) 0 else Dimens.toolbar.roundToPx()
        val none = IntRect.Zero
        val areas: List<IntRect> = when {
            fullscreen -> {
                val under = (height - controls).coerceAtLeast(bar)
                listOf(IntRect(0, 0, width, bar), IntRect(0, bar, width, under), IntRect(0, under, width, height), none, none, none)
            }
            shape == EditorShape.Beside -> {
                val split = (width * Dimens.BESIDE_SHARE).toInt()
                val under = (height - controls).coerceAtLeast(bar)
                val foot = (height - toolbar).coerceAtLeast(bar)
                val work = IntRect(split, bar, width, foot)
                listOf(IntRect(0, 0, width, bar), IntRect(0, bar, split, under), IntRect(0, under, split, height), work, work, IntRect(split, foot, width, height))
            }
            else -> {
                val desk = shape == EditorShape.Desk
                val under = bar + (height * (if (desk) Dimens.DESK_PREVIEW_SHARE else Dimens.PREVIEW_SHARE)).toInt()
                val foot = (height - toolbar).coerceAtLeast(under + controls)
                val work = IntRect(0, under + controls, width, foot)
                val side = if (desk && panelOpen) width - Dimens.sidePanel.roundToPx() else width
                listOf(
                    IntRect(0, 0, width, bar),
                    IntRect(0, bar, side, under),
                    IntRect(0, under, side, under + controls),
                    work,
                    // Typing in a panel, it has the height the keyboard left.
                    if (desk) IntRect(width - Dimens.sidePanel.roundToPx(), bar, width, if (typing) foot else under + controls) else work,
                    IntRect(0, foot, width, height),
                )
            }
        }
        val placed = parts.zip(areas).map { (part, area) ->
            // A part with no room is left out, and so neither drawn nor touched.
            val shown = if (area.width > 0 && area.height > 0) part else emptyList()
            area to shown.map { it.measure(Constraints.fixed(area.width, area.height)) }
        }
        layout(width, height) {
            for ((area, part) in placed) part.forEach { it.placeRelative(area.left, area.top) }
        }
    }
}

/** Where a tool's panel slides up from the toolbar, and back down. */
@Composable
private fun PanelSlot(visible: Boolean, modifier: Modifier, content: @Composable () -> Unit) {
    AnimatedVisibility(
        visible = visible,
        modifier = modifier,
        enter = slideInVertically(Motion.tweenMedium()) { it } + fadeIn(Motion.tweenShort()),
        exit = slideOutVertically(Motion.tweenShort()) { it } + fadeOut(Motion.tweenShort()),
    ) { content() }
}

private fun resolutionLabel(view: ProjectView): String = when (minOf(view.width, view.height)) {
    in 2000..Int.MAX_VALUE -> "4K"
    in 1300..1999 -> "2K"
    in 1000..1299 -> "1080P"
    in 700..999 -> "720P"
    else -> "${minOf(view.width, view.height)}P"
}

@Composable
private fun TopBar(
    name: String,
    resolution: String,
    canExport: Boolean,
    onClose: () -> Unit,
    onRename: () -> Unit,
    onExport: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().height(Dimens.topBar).padding(horizontal = Spacing.xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconAction(ConcatIcons.ChevronLeft, stringResource(R.string.phoneEditor_saveAndClose), onClose)
        Box(Modifier.weight(1f).fillMaxHeight().clickable(onClickLabel = stringResource(R.string.phoneCommon_rename), onClick = onRename), contentAlignment = Alignment.CenterStart) {
            Text(name, style = ConcatType.heading, color = ConcatColors.fg, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(horizontal = Spacing.sm))
        }
        AccentButton(stringResource(R.string.common_export), onExport, enabled = canExport, height = 32.dp, modifier = Modifier.padding(end = Spacing.xs))
    }
}

@Composable
private fun Transport(
    position: Double,
    duration: Double,
    playing: Boolean,
    canUndo: Boolean,
    canRedo: Boolean,
    keyframe: Boolean?,
    fullscreen: Boolean,
    onPlay: () -> Unit,
    onUndo: () -> Unit,
    onRedo: () -> Unit,
    onKeyframe: () -> Unit,
    onFullscreen: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().height(Dimens.transport).padding(horizontal = Spacing.md),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size(44.dp).clip(RoundedCornerShape(4.dp))
                .background(if (duration > 0) ConcatColors.accent else ConcatColors.raised)
                .clickable(enabled = duration > 0, onClick = onPlay),
            contentAlignment = Alignment.Center,
        ) {
            ConcatIcon(
                if (playing) ConcatIcons.Pause else ConcatIcons.Play,
                tint = ConcatColors.onAccent, size = 22.dp,
                label = stringResource(if (playing) R.string.previewPane_pause else R.string.previewPane_play),
            )
        }
        Spacer(Modifier.width(Spacing.md))
        Text(
            buildAnnotatedString {
                withStyle(SpanStyle(color = ConcatColors.fg)) { append(shortTimecode(position)) }
                withStyle(SpanStyle(color = ConcatColors.fgDim)) { append(" / " + shortTimecode(duration)) }
            },
            style = ConcatType.timecode,
            modifier = Modifier.weight(1f),
        )
        Row(Modifier.weight(1f), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
            if (keyframe != null) {
                IconAction(
                    if (keyframe) ConcatIcons.KeyframeFilled else ConcatIcons.Keyframe,
                    stringResource(R.string.phoneEditor_keyframe),
                    onKeyframe,
                    tint = if (keyframe) ConcatColors.accent else ConcatColors.fg,
                    size = 18.dp,
                    box = 36.dp,
                )
            }
            IconAction(ConcatIcons.Undo, stringResource(R.string.studio_undo), onUndo, enabled = canUndo, size = 20.dp, box = 36.dp)
            IconAction(ConcatIcons.Redo, stringResource(R.string.studio_redo), onRedo, enabled = canRedo, size = 20.dp, box = 36.dp)
            IconAction(ConcatIcons.Maximize, stringResource(if (fullscreen) R.string.phoneEditor_leaveFullScreen else R.string.phoneEditor_fullScreen), onFullscreen, size = 18.dp, box = 36.dp,
                tint = if (fullscreen) ConcatColors.accent else ConcatColors.fg)
        }
    }
}

@Composable
private fun Toolbar(tools: List<Tool>, key: String, onAll: () -> Unit) {
    Column(Modifier.fillMaxWidth().background(ConcatColors.page)) {
        Box(Modifier.fillMaxWidth().height(1.dp).background(ConcatColors.line))
        Row(
            Modifier.fillMaxWidth().padding(horizontal = Spacing.md, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                "[+] " + stringResource(R.string.phoneEditor_manualTools).uppercase(),
                style = ConcatType.label, color = ConcatColors.fg,
                modifier = Modifier.weight(1f),
            )
            Text(
                stringResource(R.string.phoneEditor_toolsCount, tools.size),
                style = ConcatType.caption, color = ConcatColors.fgDim,
            )
        }
        Row(Modifier.fillMaxWidth().height(Dimens.toolbar), verticalAlignment = Alignment.CenterVertically) {
            Crossfade(targetState = key, animationSpec = Motion.tweenShort(), label = "toolbar", modifier = Modifier.weight(1f)) { _ ->
                Row(
                    Modifier.fillMaxSize().horizontalScroll(rememberScrollState()).padding(horizontal = Spacing.xs, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    for ((i, tool) in tools.withIndex()) {
                        if (i == 0 && tool.label.isEmpty()) {
                            Box(
                                Modifier.width(44.dp).fillMaxHeight().clip(RoundedCornerShape(Radii.md)).clickable(onClickLabel = stringResource(R.string.phoneCommon_back), onClick = tool.onClick),
                                contentAlignment = Alignment.Center,
                            ) { ConcatIcon(tool.icon, size = 22.dp, label = stringResource(R.string.phoneCommon_back)) }
                            Box(Modifier.width(1.dp).height(32.dp).background(ConcatColors.lineStrong))
                            Spacer(Modifier.width(Spacing.xs))
                        } else {
                            ToolButton(tool.icon, tool.label, tool.onClick, active = tool.active, enabled = tool.enabled)
                        }
                    }
                }
            }
            Column(
                Modifier.width(64.dp).fillMaxHeight()
                    .background(ConcatColors.accentSoft)
                    .border(1.dp, ConcatColors.accent, RoundedCornerShape(4.dp))
                    .clickable(onClickLabel = stringResource(R.string.phoneEditor_allTools), onClick = onAll)
                    .padding(vertical = 8.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                ConcatIcon(ConcatIcons.Rows, tint = ConcatColors.accent, size = 20.dp)
                Text(stringResource(R.string.phoneEditor_allTools), style = ConcatType.label, color = ConcatColors.accent)
            }
        }
    }
}

/** All manual tools as a grid; choosing one runs it and closes. */
@Composable
private fun AllToolsDialog(tools: List<Tool>, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.phoneEditor_allTools), style = ConcatType.title) },
        text = {
            LazyVerticalGrid(
                columns = GridCells.Fixed(4),
                modifier = Modifier.fillMaxWidth().heightIn(max = 480.dp),
                horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
                verticalArrangement = Arrangement.spacedBy(Spacing.sm),
            ) {
                gridItems(tools) { tool ->
                    Column(
                        Modifier.clip(RoundedCornerShape(4.dp))
                            .background(if (tool.active) ConcatColors.accentSoft else ConcatColors.raised)
                            .clickable(enabled = tool.enabled) {
                                onDismiss()
                                tool.onClick()
                            }
                            .padding(vertical = 10.dp, horizontal = 4.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        ConcatIcon(tool.icon, size = 22.dp)
                        Text(
                            tool.label, style = ConcatType.caption,
                            color = ConcatColors.fg, maxLines = 2,
                            textAlign = TextAlign.Center,
                        )
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = {
            androidx.compose.material3.TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.common_cancel))
            }
        },
    )
}

private class ToolActions(
    val openPanel: (Panel) -> Unit,
    val setMenu: (Menu) -> Unit,
    val deselect: () -> Unit,
    val addMedia: () -> Unit,
    val addOverlay: () -> Unit,
    val addAudio: () -> Unit,
    /** A file picked to stand in for the selected clip's: a sound file when true. */
    val replace: (Boolean) -> Unit,
    /** The clip a reverse is being written for, and how far it is. */
    val reversing: Pair<String, Float>?,
    /** The project as it stands: which files are a template's slots. */
    val view: ProjectView?,
    val selectMain: () -> Unit,
    val split: () -> Unit,
    val catalogue: (Shelf, Boolean) -> Unit,
    val model: EditorViewModel,
)

/** The toolbar for what is selected (or the menu open when nothing is): only what the engine does. */
@Composable
private fun toolsFor(selected: Clip?, menu: Menu, mainTrackId: String?, panel: Panel?, actions: ToolActions): List<Tool> {
    val a = actions
    val m = a.model
    fun open(which: Panel) = { a.openPanel(which) }
    if (selected == null) {
        return when (menu) {
            Menu.Root -> listOf(
                Tool(ConcatIcons.Razor, stringResource(R.string.titleBar_edit), onClick = a.selectMain),
                Tool(ConcatIcons.Music, stringResource(R.string.common_audio)) { a.setMenu(Menu.Audio) },
                Tool(ConcatIcons.TextMark, stringResource(R.string.common_text)) { a.setMenu(Menu.Text) },
                Tool(ConcatIcons.Sticker, stringResource(R.string.mediaPane_stickers), active = panel == Panel.Stickers, onClick = open(Panel.Stickers)),
                Tool(ConcatIcons.Image, stringResource(R.string.phoneEditor_overlay), onClick = a.addOverlay),
                Tool(ConcatIcons.Sparkle, stringResource(R.string.common_effects), active = panel == Panel.Effects) {
                    a.selectMain()
                    a.openPanel(Panel.Effects)
                },
                Tool(ConcatIcons.Filter, stringResource(R.string.mediaPane_filters), active = panel == Panel.Filters) {
                    a.selectMain()
                    a.openPanel(Panel.Filters)
                },
                Tool(ConcatIcons.Rows, stringResource(R.string.captions_captions), active = panel == Panel.Captions, onClick = open(Panel.Captions)),
                Tool(ConcatIcons.Transition, stringResource(R.string.mediaPane_transitions), active = panel == Panel.Transitions, onClick = open(Panel.Transitions)),
                Tool(ConcatIcons.Fit, stringResource(R.string.phoneEditor_aspect), active = panel == Panel.Aspect, onClick = open(Panel.Aspect)),
                Tool(ConcatIcons.Slot, stringResource(R.string.clipInspector_background), active = panel == Panel.Background, onClick = open(Panel.Background)),
                Tool(ConcatIcons.Frame, stringResource(R.string.phoneAgent_socialTool), active = panel == Panel.Social, onClick = open(Panel.Social)),
                Tool(ConcatIcons.Image, stringResource(R.string.phoneAssets_tool), active = panel == Panel.Assets, onClick = open(Panel.Assets)),
                Tool(ConcatIcons.Sliders, stringResource(R.string.common_adjust)) {
                    a.selectMain()
                    a.catalogue(Shelf.Effects, true)
                },
                Tool(ConcatIcons.Import, stringResource(R.string.common_media), onClick = a.addMedia),
            )
            Menu.Audio -> listOf(
                Tool(ConcatIcons.ChevronLeft, "") { a.setMenu(Menu.Root) },
                Tool(ConcatIcons.Import, stringResource(R.string.sounds_sounds), onClick = a.addAudio),
                Tool(ConcatIcons.Mic, stringResource(R.string.voiceover_title), active = panel == Panel.Voiceover, onClick = open(Panel.Voiceover)),
                Tool(ConcatIcons.Waveform, stringResource(R.string.speech_textToSpeech), active = panel == Panel.Speech, onClick = open(Panel.Speech)),
                Tool(ConcatIcons.Rows, stringResource(R.string.captions_captions), active = panel == Panel.Captions, onClick = open(Panel.Captions)),
            )
            Menu.Text -> listOf(
                Tool(ConcatIcons.ChevronLeft, "") { a.setMenu(Menu.Root) },
                Tool(ConcatIcons.Plus, stringResource(R.string.phonePanels_addText), active = panel == Panel.TextNew, onClick = open(Panel.TextNew)),
                Tool(ConcatIcons.Rows, stringResource(R.string.mediaPane_autoCaptions), active = panel == Panel.Captions, onClick = open(Panel.Captions)),
                Tool(ConcatIcons.Waveform, stringResource(R.string.speech_textToSpeech), active = panel == Panel.Speech, onClick = open(Panel.Speech)),
            )
        }
    }
    val back = Tool(ConcatIcons.ChevronLeft, "", onClick = a.deselect)
    if (selected.kind == ClipKind.Transition) {
        return listOf(
            back,
            Tool(ConcatIcons.Transition, stringResource(R.string.phoneEditor_change), active = panel == Panel.Transitions, onClick = open(Panel.Transitions)),
            Tool(ConcatIcons.Sliders, stringResource(R.string.common_adjust)) { a.catalogue(Shelf.Transitions, true) },
            Tool(ConcatIcons.Copy, stringResource(R.string.studio_duplicate), onClick = m::duplicate),
            Tool(ConcatIcons.Trash, stringResource(R.string.common_delete), onClick = m::delete),
        )
    }
    val picture = selected.kind == ClipKind.Video || selected.kind == ClipKind.Image
    val sound = selected.kind == ClipKind.Video || selected.kind == ClipKind.Audio
    val moved = selected.scale != 1.0 || selected.offsetX != 0.0 || selected.offsetY != 0.0 || selected.rotation != 0.0
    return buildList {
        add(back)
        if (selected.kind == ClipKind.Text) add(Tool(ConcatIcons.TextMark, stringResource(R.string.titleBar_edit), active = panel == Panel.TextEdit, onClick = open(Panel.TextEdit)))
        add(Tool(ConcatIcons.Split, stringResource(R.string.phoneEditor_split), onClick = a.split))
        if (selected.kind != ClipKind.Text) add(Tool(ConcatIcons.SpeedConstant, stringResource(R.string.common_speed), active = panel == Panel.Speed, onClick = open(Panel.Speed)))
        if (sound) add(Tool(ConcatIcons.Volume, stringResource(R.string.phoneCommon_volume), active = panel == Panel.Volume, onClick = open(Panel.Volume)))
        if (sound) add(Tool(ConcatIcons.Curves, stringResource(R.string.motion_fade), active = panel == Panel.Fade, onClick = open(Panel.Fade)))
        add(Tool(ConcatIcons.Trash, stringResource(R.string.common_delete), onClick = m::delete))
        add(Tool(ConcatIcons.Copy, stringResource(R.string.studio_duplicate), onClick = m::duplicate))
        add(Tool(ConcatIcons.Sparkle, stringResource(R.string.common_effects), active = panel == Panel.Effects, onClick = open(Panel.Effects)))
        if (selected.kind != ClipKind.Audio) add(Tool(ConcatIcons.Filter, stringResource(R.string.mediaPane_filters), active = panel == Panel.Filters, onClick = open(Panel.Filters)))
        add(Tool(ConcatIcons.Sliders, stringResource(R.string.common_adjust)) { a.catalogue(Shelf.Effects, true) })
        if (selected.kind != ClipKind.Audio) add(Tool(ConcatIcons.Eye, stringResource(R.string.common_opacity), active = panel == Panel.Opacity, onClick = open(Panel.Opacity)))
        if (picture) add(Tool(ConcatIcons.FlipH, stringResource(R.string.motion_flip), active = selected.flipH, onClick = m::flip))
        if (selected.placeable) add(Tool(ConcatIcons.Wand, stringResource(R.string.phoneClipLook_animation), active = panel == Panel.Animation, onClick = open(Panel.Animation)))
        if (picture) add(Tool(ConcatIcons.Frame, stringResource(R.string.clipInspector_crop), active = panel == Panel.Crop, onClick = open(Panel.Crop)))
        if (picture) add(Tool(ConcatIcons.MaskCircle, stringResource(R.string.mask_title), active = panel == Panel.Mask, onClick = open(Panel.Mask)))
        if (picture) add(Tool(ConcatIcons.Pause, stringResource(R.string.timelinePane_freeze), onClick = m::freeze))
        if (selected.kind == ClipKind.Video || selected.kind == ClipKind.Audio) {
            val running = a.reversing
            when {
                running?.first == selected.id ->
                    add(Tool(ConcatIcons.Reverse, stringResource(R.string.phoneEditor_reversing, (running.second * 100).toInt()), active = true, onClick = m::cancelReverse))
                else -> add(Tool(ConcatIcons.Reverse, stringResource(R.string.common_reverse), enabled = running == null, onClick = m::reverse))
            }
        }
        if (picture || selected.kind == ClipKind.Audio) add(Tool(ConcatIcons.Import, stringResource(R.string.export_replace)) { a.replace(selected.kind == ClipKind.Audio) })
        // A file the template asks a person for, when this project is saved as one.
        if (picture || selected.kind == ClipKind.Audio) {
            val slot = a.view?.media?.firstOrNull { it.id == selected.mediaId }?.placeholder == true
            add(Tool(ConcatIcons.Slot, stringResource(R.string.phoneTemplates_slot), active = slot, onClick = m::toggleSlot))
        }
        if (selected.kind == ClipKind.Video) add(Tool(if (selected.muted) ConcatIcons.VolumeOff else ConcatIcons.Volume, stringResource(if (selected.muted) R.string.phoneEditor_unmute else R.string.studio_mute), onClick = m::toggleMute))
        if (selected.placeable) add(Tool(ConcatIcons.Reset, stringResource(R.string.phoneCommon_reset), enabled = moved, onClick = m::resetTransform))
        if (selected.kind.hasSound) add(Tool(ConcatIcons.Rows, stringResource(R.string.captions_captions), active = panel == Panel.Captions, onClick = open(Panel.Captions)))
        if (picture && selected.trackId == mainTrackId) add(Tool(ConcatIcons.Transition, stringResource(R.string.clipInspector_transition), active = panel == Panel.Transitions, onClick = open(Panel.Transitions)))
    }
}

/** A title's words edited where they sit: the keyboard up, the words over a dimmed frame. */
@Composable
private fun InlineTextEditor(clip: Clip, frameWidth: Dp, frameHeight: Dp, onDone: (String) -> Unit) {
    var content by remember(clip.id) { mutableStateOf(clip.text?.optString("content") ?: clip.name) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(clip.id) { focus.requestFocus() }
    val colour = colourOf(clip.text?.optString("color", "#ffffff") ?: "#ffffff")
    val size = ((clip.text?.optDouble("fontSize", 0.07) ?: 0.07) * frameHeight.value * clip.scale).coerceIn(14.0, 40.0)
    Box(
        Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.72f))
            .clickable(remember { MutableInteractionSource() }, indication = null) { onDone(content) },
    ) {
        BasicTextField(
            value = content,
            onValueChange = { content = it },
            textStyle = ConcatType.title.copy(color = colour, fontSize = size.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center),
            cursorBrush = SolidColor(ConcatColors.accent),
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
            // Where the title sits on the frame, upright, so the words are edited in place.
            modifier = Modifier.align(Alignment.Center)
                .offset(x = frameWidth * clip.offsetX.toFloat(), y = frameHeight * clip.offsetY.toFloat())
                .fillMaxWidth().padding(horizontal = Spacing.lg).focusRequester(focus),
        )
        Box(
            Modifier.align(Alignment.TopEnd).padding(Spacing.sm).size(34.dp).clip(CircleShape).background(ConcatColors.accent)
                .clickable(onClickLabel = stringResource(R.string.phoneCommon_done)) { onDone(content) },
            contentAlignment = Alignment.Center,
        ) { ConcatIcon(ConcatIcons.Check, tint = ConcatColors.onAccent, size = 20.dp, label = stringResource(R.string.phoneCommon_done)) }
    }
}

@Composable
private fun RenameDialog(current: String, onDismiss: () -> Unit, onRename: (String) -> Unit) {
    var name by remember { mutableStateOf(current) }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = ConcatColors.launchRaised,
        title = { Text(stringResource(R.string.phoneProjects_renameProject), style = ConcatType.title) },
        text = { OutlinedTextField(value = name, onValueChange = { name = it }, singleLine = true) },
        confirmButton = { TextButton(onClick = { onRename(name) }, enabled = name.isNotBlank()) { Text(stringResource(R.string.phoneCommon_rename)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.common_cancel)) } },
    )
}

/**
 * Said over the preview once it draws the slower way: this phone's graphics
 * failed under it, so playback may stutter. Exports are not affected.
 */
@Composable
private fun SlowerPreviewNote(modifier: Modifier) {
    Text(
        stringResource(R.string.phoneEditor_slowerPreview),
        modifier = modifier
            .padding(6.dp)
            .background(Color.Black.copy(alpha = 0.6f), RoundedCornerShape(4.dp))
            .padding(horizontal = 8.dp, vertical = 4.dp),
        style = ConcatType.caption,
        color = ConcatColors.fgMuted,
    )
}

/** The engine's picture: a SurfaceView it draws on, attached and detached with the surface's life. */
@Composable
private fun PreviewSurface(model: EditorViewModel, modifier: Modifier) {
    // Before Android 12 a SurfaceView makes its hole in the window by
    // clearing the whole clip it is drawn under, and Compose does not clip a
    // view to its own bounds: the hole took in the top bar, which then took
    // taps while showing nothing (#924). Clipped, the hole is the preview's.
    AndroidExternalSurface(modifier = modifier.clipToBounds()) {
        onSurface { surface, width, height ->
            model.surfaceChanged(surface, width, height)
            surface.onChanged { w, h -> model.surfaceChanged(this, w, h) }
            surface.onDestroyed { model.surfaceDestroyed() }
        }
    }
}

/** The chosen cover in words: a frame's time, a picture, or the edit's own first frame. */
@Composable
private fun coverLabel(cover: org.json.JSONObject?): String = when (cover?.optString("kind")) {
    "frame" -> stringResource(
        R.string.phoneAgent_coverFrameAt,
        "%.1f".format(cover?.optDouble("time", 0.0) ?: 0.0),
    )
    "picture" -> stringResource(R.string.phoneAgent_coverPicture)
    else -> stringResource(R.string.phoneAgent_coverStart)
}
