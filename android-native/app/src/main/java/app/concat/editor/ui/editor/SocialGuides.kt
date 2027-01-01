// SPDX-License-Identifier: AGPL-3.0-or-later
// SPDX-FileCopyrightText: 2026 Orivaldo de Holanda Gama

package app.concat.editor.ui.editor

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.concat.editor.R
import app.concat.editor.concat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import app.concat.editor.agent.SocialPreset
import app.concat.editor.agent.SocialPresets
import app.concat.editor.ui.ProjectUiState
import app.concat.editor.ui.exportBelongsTo
import app.concat.editor.ui.components.AccentButton
import app.concat.editor.ui.components.ChoiceChip
import app.concat.editor.ui.components.GhostButton
import app.concat.editor.ui.components.PanelLabel
import app.concat.editor.ui.components.ToolPanel
import app.concat.editor.ui.icons.ConcatIcons
import app.concat.editor.ui.theme.ConcatColors
import app.concat.editor.ui.theme.ConcatType
import app.concat.editor.ui.theme.Radii
import app.concat.editor.ui.theme.Spacing

/**
 * Safe-area guides for a social preset, drawn over the preview: the bands
 * the network's own interface covers are dimmed and the safe rectangle is
 * outlined dashed. A guide only — it never crops, moves or exports
 * anything, and it sits under the preview's touch overlay.
 */
@Composable
fun SafeAreaGuides(preset: SocialPreset, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val top = size.height * preset.insets.top
        val bottom = size.height * preset.insets.bottom
        val right = size.width * preset.insets.right
        val dim = Color.Black.copy(alpha = 0.45f)
        if (top > 0f) drawRect(dim, Offset.Zero, Size(size.width, top))
        if (bottom > 0f) drawRect(dim, Offset(0f, size.height - bottom), Size(size.width, bottom))
        if (right > 0f) drawRect(dim, Offset(size.width - right, top), Size(right, size.height - top - bottom))
        drawRect(
            color = ConcatColors.warn,
            topLeft = Offset(1f, top + 1f),
            size = Size(size.width - right - 2f, size.height - top - bottom - 2f),
            style = Stroke(width = 2f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 8f))),
        )
    }
}

/**
 * The Redes panel: pick a social preset to see its safe-area guides on the
 * preview, and choose the cover (frame inicial) with the project's own
 * `setCover` — the frame under the playhead or a picture from the phone.
 * Nothing here publishes; sharing stays in Configurações, after export.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SocialPanel(
    projectPath: String,
    preset: SocialPreset,
    onPreset: (SocialPreset) -> Unit,
    guides: Boolean,
    onGuides: (Boolean) -> Unit,
    cover: Bitmap?,
    coverLabel: String,
    onCoverFrame: () -> Unit,
    onCoverPicture: () -> Unit,
    onCoverReset: (() -> Unit)?,
    onClose: () -> Unit,
) {
    ToolPanel(stringResource(R.string.phoneAgent_socialPanelTitle), onClose = onClose, onConfirm = onClose) {
        Column(verticalArrangement = Arrangement.spacedBy(Spacing.md)) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
                verticalArrangement = Arrangement.spacedBy(Spacing.sm),
            ) {
                SocialPresets.all.forEach { option ->
                    ChoiceChip(stringResource(option.labelRes), selected = option.id == preset.id, onClick = { onPreset(option) })
                }
            }
            PanelLabel("${preset.width}×${preset.height} · ${preset.fps} fps · ${stringResource(preset.safeAreaRes)}")
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.phoneAgent_safeAreaGuides), style = ConcatType.label, color = ConcatColors.fg)
                    Text(
                        stringResource(R.string.phoneAgent_safeAreaGuidesNote),
                        style = ConcatType.caption,
                        color = ConcatColors.fgMuted,
                    )
                }
                Switch(checked = guides, onCheckedChange = onGuides)
            }
            Row(
                horizontalArrangement = Arrangement.spacedBy(Spacing.md),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    Modifier.size(72.dp).clip(RoundedCornerShape(Radii.sm)).background(ConcatColors.raised),
                    contentAlignment = Alignment.Center,
                ) {
                    val image = remember(cover) { cover?.asImageBitmap() }
                    if (image != null) {
                        Image(image, contentDescription = stringResource(R.string.phoneAgent_coverCurrent), contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                    }
                }
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                    PanelLabel(coverLabel)
                    Row(horizontalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                        AccentButton(stringResource(R.string.phoneAgent_coverUseCurrentFrame), onCoverFrame, icon = ConcatIcons.Frame)
                        GhostButton(stringResource(R.string.phoneAgent_coverPhoto), onCoverPicture, icon = ConcatIcons.Image)
                    }
                    if (onCoverReset != null) {
                        GhostButton(stringResource(R.string.phoneAgent_coverBackToStart), onCoverReset, icon = ConcatIcons.Reset)
                    }
                }
            }
            PanelLabel(stringResource(R.string.phoneAgent_coverNote))
            // Caption and sharing live with the project now, not in
            // Settings: copy the caption, share the last export
            // through Android's sheet. Nothing publishes itself.
            val context = androidx.compose.ui.platform.LocalContext.current
            val uiState = androidx.compose.runtime.remember { ProjectUiState(context) }
            val export by context.concat.exports.state
                .collectAsStateWithLifecycle()
            // The caption draft is the project's own, kept across
            // panels, editors and launches.
            var caption by androidx.compose.runtime.remember {
                androidx.compose.runtime.mutableStateOf(uiState.captionDraft(projectPath))
            }
            var copied by androidx.compose.runtime.remember {
                androidx.compose.runtime.mutableStateOf(false)
            }
            androidx.compose.material3.OutlinedTextField(
                value = caption,
                onValueChange = {
                    caption = it
                    uiState.setCaptionDraft(projectPath, it)
                },
                label = {
                    Text(stringResource(R.string.phoneAgent_captionAndHashtags))
                },
                modifier = Modifier.fillMaxWidth(),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                GhostButton(
                    stringResource(
                        if (copied) R.string.phoneAgent_captionCopied
                        else R.string.phoneAgent_copyCaption
                    ),
                    {
                        context.getSystemService(
                            android.content.ClipboardManager::class.java,
                        ).setPrimaryClip(
                            android.content.ClipData.newPlainText("caption", caption),
                        )
                        copied = true
                    },
                )
                // Only this project's own finished export can be shared from here.
                val done = (export as? app.concat.editor.export.ExportState.Done)
                    ?.takeIf { exportBelongsTo(uiState.exportOwnerPath, projectPath) }
                AccentButton(
                    stringResource(R.string.phoneAgent_shareLastVideo),
                    {
                        if (done != null) {
                            context.startActivity(
                                SocialPresets.shareIntent(context, done, caption),
                            )
                        }
                    },
                    enabled = done != null,
                )
            }
            PanelLabel(stringResource(R.string.phoneAgent_nothingPublishes))
        }
    }
}
