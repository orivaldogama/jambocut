// SPDX-License-Identifier: AGPL-3.0-or-later
// SPDX-FileCopyrightText: 2026 Orivaldo de Holanda Gama

package app.concat.editor.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.concat.editor.R
import app.concat.editor.agent.ProviderModel
import app.concat.editor.agent.ProviderModels
import app.concat.editor.ui.Palette
import app.concat.editor.ui.icons.ConcatIcons
import app.concat.editor.ui.theme.ConcatColors

/**
 * Model selection as the approved dropdown: a field with the current
 * model and a chevron, an opaque menu anchored to it (never
 * translucent, never clipped by a sheet), search inside the menu
 * over the provider's whole catalogue, the current model checked,
 * and choosing closes and applies at once. The menu is capped in
 * width so wide windows do not stretch it.
 */
@Composable
fun ModelDropdown(
    currentModel: String,
    models: List<ProviderModel>,
    enabled: Boolean = true,
    loading: Boolean = false,
    onOpen: () -> Unit = {},
    onChoose: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    var open by remember { mutableStateOf(false) }
    // Fixed menu width measured from the anchor: DropdownMenu measures
    // intrinsically, and a LazyColumn with widthIn inside it throws
    // IllegalStateException when the menu opens with models loaded.
    var anchorWidth by remember { mutableStateOf(320.dp) }
    val density = LocalDensity.current
    var search by remember { mutableStateOf("") }
    val shown = ProviderModels.filter(models, search)
    val listState = rememberLazyListState()
    // Open already scrolled to the current model, checked in place.
    LaunchedEffect(open, models) {
        if (open) {
            val index = shown.indexOfFirst { it.id == currentModel }
            if (index > 0) listState.scrollToItem(index)
        }
    }
    Box(modifier.onSizeChanged { anchorWidth = with(density) { it.width.toDp() } }) {
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(4.dp))
                .background(Palette.surface)
                .border(1.dp, ConcatColors.lineStrong, RoundedCornerShape(4.dp))
                .clickable(enabled = enabled) {
                    search = ""
                    onOpen()
                    open = true
                }
                .padding(horizontal = 12.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                currentModel.ifBlank { stringResource(R.string.phoneAi_model) },
                color = Palette.text, fontSize = 14.sp,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Icon(
                ConcatIcons.ChevronDown, contentDescription = null,
                tint = Palette.muted, modifier = Modifier.size(18.dp),
            )
        }
        DropdownMenu(
            expanded = open,
            onDismissRequest = { open = false },
            modifier = Modifier.width(anchorWidth.coerceIn(280.dp, 420.dp))
                .background(ConcatColors.launchRaised),
        ) {
            Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
                Text(
                    stringResource(R.string.phoneAi_modelCount, models.size),
                    color = Palette.muted, fontSize = 11.sp,
                )
                Spacer(Modifier.size(8.dp))
                OutlinedTextField(
                    value = search,
                    onValueChange = { search = it },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    placeholder = { Text(stringResource(R.string.phoneAi_searchModels)) },
                    leadingIcon = {
                        Icon(ConcatIcons.Search, contentDescription = null, tint = Palette.muted)
                    },
                )
            }
            if (loading) {
                Text(
                    stringResource(R.string.phoneCommon_loading),
                    color = Palette.muted, fontSize = 13.sp,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                )
            } else if (shown.isEmpty()) {
                Text(
                    stringResource(R.string.phoneAi_noModelsFound),
                    color = Palette.muted, fontSize = 13.sp,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                )
            } else {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxWidth().heightIn(max = 360.dp),
                ) {
                    items(shown, key = { it.id }) { model ->
                        Row(
                            Modifier.fillMaxWidth()
                                .background(
                                    if (model.id == currentModel) {
                                        ConcatColors.accentSoft
                                    } else {
                                        ConcatColors.launchRaised
                                    },
                                )
                                .clickable {
                                    open = false
                                    onChoose(model.id)
                                }
                                .padding(horizontal = 16.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(
                                    model.label, color = Palette.text, fontSize = 14.sp,
                                    fontWeight = if (model.id == currentModel) {
                                        FontWeight.Bold
                                    } else {
                                        FontWeight.Normal
                                    },
                                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                                )
                                if (model.label != model.id) {
                                    Text(
                                        model.id, color = Palette.muted, fontSize = 11.sp,
                                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                            if (model.id == currentModel) {
                                Icon(
                                    ConcatIcons.Check, contentDescription = null,
                                    tint = Palette.accent, modifier = Modifier.size(18.dp),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
