// SPDX-License-Identifier: AGPL-3.0-or-later
// SPDX-FileCopyrightText: 2026 Jareer Abdullah
// SPDX-FileCopyrightText: 2026 Orivaldo de Holanda Gama

package app.concat.editor

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import app.concat.editor.engine.Wakefulness
import app.concat.editor.ui.EngineFailedScreen
import app.concat.editor.ui.editor.EditorScreen
import app.concat.editor.ui.icons.ConcatIcons
import app.concat.editor.ui.projects.ProjectsScreen
import app.concat.editor.ui.settings.AppLanguage
import app.concat.editor.ui.settings.SettingsScreen
import app.concat.editor.ui.theme.Appearance
import app.concat.editor.ui.theme.ConcatColors
import app.concat.editor.ui.theme.ConcatTheme
import kotlinx.coroutines.launch

/**
 * One [ViewModelStore] per editor session, held by an activity
 * ViewModel so rotation keeps the session and closing the editor
 * clears it: session ViewModels (editor, captions, speech,
 * voiceover, catalogue) never pile up in the activity's store,
 * leaking a preview and scopes per project opened.
 */
class EditorSessionsViewModel : ViewModel() {
    private val stores = mutableMapOf<String, ViewModelStore>()

    fun owner(key: String): ViewModelStoreOwner {
        val store = stores.getOrPut(key) { ViewModelStore() }
        return object : ViewModelStoreOwner {
            override val viewModelStore: ViewModelStore get() = store
        }
    }

    fun clear(key: String) {
        stores.remove(key)?.clear()
    }

    override fun onCleared() {
        stores.values.forEach { it.clear() }
        stores.clear()
    }
}

/**
 * Projects and settings, with a bottom bar between them; each
 * project opens its own editor. No editor tab opening some random
 * project, and no agent button on the cards.
 */
class MainActivity : ComponentActivity() {
    override fun attachBaseContext(newBase: Context) = super.attachBaseContext(AppLanguage.wrap(newBase))

    /** A project asked for while the activity already runs (adb, a relaunch). */
    private var pendingOpen by mutableStateOf<Pair<String, String?>?>(null)

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        val opening = intent.getStringExtra("open") ?: return
        pendingOpen = opening to intent.getStringExtra("tool")
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        Appearance.load(this)
        // For a run driven over adb: --es open <project folder> [--es tool captions|speech]
        val opening = intent.getStringExtra("open")
        val openingTool = intent.getStringExtra("tool")
        val failure = concat.engineFailure
        if (failure != null) {
            setContent { ConcatTheme { EngineFailedScreen(failure) } }
            return
        }
        Smoke.run(concat)
        // The screen stays on while the engine runs a job (#695).
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                Wakefulness.held.collect { held ->
                    if (held) {
                        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                    } else {
                        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                    }
                }
            }
        }
        val sessions = ViewModelProvider(this)[EditorSessionsViewModel::class.java]
        setContent {
            ConcatTheme {
                var open by rememberSaveable { mutableStateOf(opening) }
                var tool by rememberSaveable { mutableStateOf(openingTool) }
                // A new editor each time a project opens, even the same one again.
                var session by rememberSaveable { mutableIntStateOf(0) }
                var settings by rememberSaveable { mutableStateOf(false) }
                var creatingProject by rememberSaveable { mutableStateOf(false) }
                // A new intent while running opens its project in a
                // fresh session, clearing the old one's ViewModels.
                val pending = pendingOpen
                LaunchedEffect(pending) {
                    if (pending != null) {
                        open?.let { sessions.clear("$it#$session") }
                        session += 1
                        tool = pending.second
                        open = pending.first
                        settings = false
                        pendingOpen = null
                    }
                }
                val path = open
                if (path != null) {
                    val sessionKey = "$path#$session"
                    CompositionLocalProvider(
                        LocalViewModelStoreOwner provides sessions.owner(sessionKey),
                    ) {
                        EditorScreen(path, session, onClosed = {
                            open = null
                            tool = null
                            sessions.clear(sessionKey)
                        }, startTool = tool)
                    }
                } else {
                    Column(Modifier.fillMaxSize().background(ConcatColors.page)) {
                        Box(Modifier.weight(1f)) {
                            if (settings) {
                                SettingsScreen(onBack = { settings = false })
                            } else {
                                ProjectsScreen(
                                    onOpen = { project, startTool ->
                                        session += 1
                                        tool = startTool
                                        open = project
                                    },
                                    onSettings = { settings = true },
                                    onCreatingChange = { creatingProject = it },
                                )
                            }
                        }
                        BottomBar(
                            settings = settings,
                            // The new-project screen is not abandoned
                            // by the bottom bar while it is up.
                            enabled = !creatingProject,
                            onProjects = { settings = false },
                            onSettings = { settings = true },
                        )
                    }
                }
            }
        }
    }
}

/** Projetos | Config, hairline above, purple on the chosen one. */
@Composable
private fun BottomBar(
    settings: Boolean,
    enabled: Boolean = true,
    onProjects: () -> Unit,
    onSettings: () -> Unit,
) {
    Column(Modifier.fillMaxWidth().background(ConcatColors.launchPanel).navigationBarsPadding()) {
        Box(Modifier.fillMaxWidth().height(1.dp).background(ConcatColors.line))
        Row(Modifier.fillMaxWidth().height(60.dp)) {
            BottomTab(
                label = stringResource(R.string.phoneProjects_projects),
                icon = ConcatIcons.Rows,
                chosen = !settings,
                enabled = enabled,
                onClick = onProjects,
                modifier = Modifier.weight(1f),
            )
            BottomTab(
                label = stringResource(R.string.common_settings),
                icon = ConcatIcons.Settings,
                chosen = settings,
                enabled = enabled,
                onClick = onSettings,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun BottomTab(
    label: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    chosen: Boolean,
    enabled: Boolean = true,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val tint = if (chosen) ConcatColors.accent else ConcatColors.fgDim
    Column(
        modifier.clickable(enabled = enabled, onClick = onClick).padding(vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Icon(icon, contentDescription = label, tint = tint, modifier = Modifier.size(22.dp))
        Text(
            label, color = tint, fontSize = 12.sp,
            fontWeight = if (chosen) FontWeight.Bold else FontWeight.Normal,
        )
    }
}
