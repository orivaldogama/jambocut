// SPDX-License-Identifier: AGPL-3.0-or-later
// SPDX-FileCopyrightText: 2026 Jareer Abdullah
// SPDX-FileCopyrightText: 2026 Orivaldo de Holanda Gama

package app.concat.editor.ui.theme

import android.content.Context
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.concat.editor.api.ClipKind
import app.concat.editor.ui.ThemeMode

/*
 * JamboCut's identity: the terminal design Orivaldo chose (DESIGN_3,
 * OpenCode's system) with our purple primary (#7C3AED). Everything
 * monospaced, flat surfaces, hairline rules, 4dp radius on anything
 * interactive and square containers, ASCII markers instead of
 * ornament. Light is warm cream (#fdfcfc) on ink (#201d1d); dark is
 * the same system inverted. Only the video area stays dark in both.
 */

/** One palette; [ConcatColors] swaps between the two as a whole. */
private class PaletteTokens(
    val page: Color, val launchPanel: Color, val launchRaised: Color,
    val launchField: Color, val fieldActive: Color, val panel: Color,
    val raised: Color, val well: Color, val line: Color, val lineStrong: Color,
    val fg: Color, val fgMuted: Color, val fgDim: Color, val fgHot: Color,
)

private val LightTokens = PaletteTokens(
    page = Color(0xFFFDFCFC),
    launchPanel = Color(0xFFF8F7F7),
    launchRaised = Color(0xFFF1EEEE),
    launchField = Color(0xFFF8F7F7),
    fieldActive = Color(0xFFEDE7F7),
    panel = Color(0xFFF8F7F7),
    raised = Color(0xFFF1EEEE),
    well = Color(0xFFF1EEEE),
    line = Color(0x1F0F0000),
    lineStrong = Color(0xFF646262),
    fg = Color(0xFF201D1D),
    fgMuted = Color(0xFF424245),
    fgDim = Color(0xFF646262),
    fgHot = Color(0xFF0F0000),
)

private val DarkTokens = PaletteTokens(
    page = Color(0xFF201D1D),
    launchPanel = Color(0xFF302C2C),
    launchRaised = Color(0xFF3A3535),
    launchField = Color(0xFF302C2C),
    fieldActive = Color(0xFF453A5C),
    panel = Color(0xFF282424),
    raised = Color(0xFF302C2C),
    well = Color(0xFF171414),
    line = Color(0x24FDFCFC),
    lineStrong = Color(0xFF9A9898),
    fg = Color(0xFFFDFCFC),
    fgMuted = Color(0xFFC9C4C4),
    fgDim = Color(0xFF9A9898),
    fgHot = Color(0xFFFFFFFF),
)

/**
 * Surfaces, text, accent and status. The token set is state, so
 * switching appearance recomposes every screen that reads it.
 */
object ConcatColors {
    private var tokens by mutableStateOf(DarkTokens)
    var dark by mutableStateOf(true)
        private set

    fun apply(darkTheme: Boolean) {
        dark = darkTheme
        tokens = if (darkTheme) DarkTokens else LightTokens
    }

    val page get() = tokens.page
    val launchPanel get() = tokens.launchPanel
    val launchRaised get() = tokens.launchRaised
    val launchField get() = tokens.launchField
    val fieldActive get() = tokens.fieldActive
    val panel get() = tokens.panel
    val raised get() = tokens.raised
    val well get() = tokens.well
    val line get() = tokens.line
    val lineStrong get() = tokens.lineStrong
    val fg get() = tokens.fg
    val fgMuted get() = tokens.fgMuted
    val fgDim get() = tokens.fgDim
    val fgHot get() = tokens.fgHot

    /** The purple primary, the same in both themes. */
    val accent = Color(0xFF7C3AED)
    val accentHover = Color(0xFF8B5CF6)
    val accentSoft = Color(0x337C3AED)
    val onAccent = Color(0xFFFFFFFF)

    // Semantic states only (the design's Apple ramp).
    val green = Color(0xFF30D158)
    val warn = Color(0xFFFF9F0A)
    val danger = Color(0xFFFF3B30)
    val meterLow = Color(0xFF34C759)
    val meterMid = Color(0xFFFFD60A)
    val meterHigh = Color(0xFFFF453A)
}

/** Appearance choice, persisted; read by the theme, set in Settings. */
object Appearance {
    private const val PREFS = "jambocut-appearance"
    private const val KEY_MODE = "theme-mode"

    var mode by mutableStateOf(ThemeMode.System)
        private set

    fun load(context: Context) {
        mode = ThemeMode.byId(
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_MODE, null),
        )
    }

    fun pick(context: Context, picked: ThemeMode) {
        mode = picked
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString(KEY_MODE, picked.id).apply()
    }
}

/** A clip kind's colour and the darker well its body sits in. */
data class KindColor(val color: Color, val well: Color)

object KindColors {
    val video = KindColor(Color(0xFF3373D1), Color(0xFF142238))
    val audio = KindColor(Color(0xFF34C46F), Color(0xFF12301C))
    val image = KindColor(Color(0xFF9F63D6), Color(0xFF2A1E34))
    val text = KindColor(Color(0xFFCF5A99), Color(0xFF321C29))
    val filter = KindColor(Color(0xFF6D63E8), Color(0xFF23204A))
    val effect = KindColor(Color(0xFFF2674F), Color(0xFF3D1913))
    val adjustment = KindColor(Color(0xFFD153E0), Color(0xFF36173B))
    val transition = KindColor(Color(0xFF8FC23A), Color(0xFF24300F))
    val shape = KindColor(Color(0xFFD4A24B), Color(0xFF3A2D14))

    fun of(kind: ClipKind): KindColor = when (kind) {
        ClipKind.Video -> video
        ClipKind.Audio -> audio
        ClipKind.Image -> image
        ClipKind.Text -> text
        ClipKind.Shape -> shape
        ClipKind.Layer -> adjustment
        ClipKind.SoundLayer -> filter
        ClipKind.Transition -> transition
        ClipKind.Other -> shape
    }
}

/**
 * The one face: monospace everywhere. Berkeley Mono is paid, so the
 * system mono carries the design until a bundled JetBrains Mono is
 * worth its weight.
 */
val Mono = FontFamily.Monospace

/** Kept name for the timeline's import; it is the mono face now. */
val Inter = Mono

/** The type scale, all mono, line height 1.5 as the design asks. */
object ConcatType {
    val display = TextStyle(fontFamily = Mono, fontWeight = FontWeight.Bold, fontSize = 28.sp, lineHeight = 42.sp)
    val title = TextStyle(fontFamily = Mono, fontWeight = FontWeight.Bold, fontSize = 16.sp, lineHeight = 24.sp)
    val heading = TextStyle(fontFamily = Mono, fontWeight = FontWeight.Bold, fontSize = 15.sp, lineHeight = 22.sp)
    val body = TextStyle(fontFamily = Mono, fontWeight = FontWeight.Normal, fontSize = 14.sp, lineHeight = 21.sp)
    val label = TextStyle(fontFamily = Mono, fontWeight = FontWeight.Medium, fontSize = 12.sp, lineHeight = 18.sp)
    val caption = TextStyle(fontFamily = Mono, fontWeight = FontWeight.Normal, fontSize = 11.sp, lineHeight = 16.sp)
    val badge = TextStyle(fontFamily = Mono, fontWeight = FontWeight.Bold, fontSize = 10.sp, lineHeight = 14.sp)
    val timecode = TextStyle(fontFamily = Mono, fontWeight = FontWeight.Medium, fontSize = 12.sp)
}

/** Spacing on a 4dp grid. */
object Spacing {
    val xxs = 2.dp
    val xs = 4.dp
    val sm = 8.dp
    val md = 12.dp
    val lg = 16.dp
    val xl = 24.dp
    val xxl = 32.dp
}

/** One radius for anything interactive; containers stay square. */
object Radii {
    val xs = 4.dp
    val sm = 4.dp
    val md = 4.dp
    val lg = 4.dp
    val xl = 4.dp
}

/** The editor's fixed measurements. */
object Dimens {
    val topBar = 48.dp
    val transport = 44.dp
    val toolbar = 72.dp
    val mainTrack = 56.dp
    val overlayLane = 32.dp
    val emptyLane = 20.dp
    val ruler = 28.dp
    const val PREVIEW_SHARE = 0.42f

    // On its side: from this wide, and a tablet rather than a phone from this tall.
    const val WIDE_FROM = 600
    const val TALL_FROM = 600
    const val BESIDE_SHARE = 0.45f
    const val DESK_PREVIEW_SHARE = 0.46f
    val sidePanel = 400.dp
}

/** 200-250ms standard easing; springs for the playhead knob. */
object Motion {
    val standard = CubicBezierEasing(0.2f, 0f, 0f, 1f)
    const val SHORT = 200
    const val MEDIUM = 240
    fun <T> tweenShort(): FiniteAnimationSpec<T> = tween(SHORT, easing = standard)
    fun <T> tweenMedium(): FiniteAnimationSpec<T> = tween(MEDIUM, easing = standard)
    fun <T> knob(): FiniteAnimationSpec<T> = spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMedium)
}

private val typography = Typography().let { base ->
    Typography(
        displaySmall = ConcatType.display,
        headlineSmall = ConcatType.title.copy(fontSize = 20.sp),
        titleLarge = ConcatType.title,
        titleMedium = ConcatType.heading,
        titleSmall = ConcatType.label.copy(fontSize = 13.sp),
        bodyLarge = ConcatType.body.copy(fontSize = 15.sp),
        bodyMedium = ConcatType.body,
        bodySmall = ConcatType.label,
        labelLarge = ConcatType.label.copy(fontSize = 14.sp, fontWeight = FontWeight.Bold),
        labelMedium = ConcatType.label,
        labelSmall = ConcatType.caption,
        displayLarge = base.displayLarge.copy(fontFamily = Mono),
        displayMedium = base.displayMedium.copy(fontFamily = Mono),
        headlineLarge = base.headlineLarge.copy(fontFamily = Mono),
        headlineMedium = base.headlineMedium.copy(fontFamily = Mono),
    )
}

private val shapes = Shapes(
    extraSmall = RoundedCornerShape(4.dp),
    small = RoundedCornerShape(4.dp),
    medium = RoundedCornerShape(4.dp),
    large = RoundedCornerShape(4.dp),
    extraLarge = RoundedCornerShape(4.dp),
)

@Composable
fun ConcatTheme(content: @Composable () -> Unit) {
    val context = LocalContext.current
    androidx.compose.runtime.LaunchedEffect(Unit) { Appearance.load(context) }
    val dark = Appearance.mode.isDark(isSystemInDarkTheme())
    ConcatColors.apply(dark)
    val scheme = if (dark) {
        darkColorScheme(
            primary = ConcatColors.accent,
            onPrimary = ConcatColors.onAccent,
            primaryContainer = ConcatColors.accentSoft,
            onPrimaryContainer = ConcatColors.fg,
            secondary = ConcatColors.accent,
            onSecondary = ConcatColors.onAccent,
            secondaryContainer = ConcatColors.raised,
            onSecondaryContainer = ConcatColors.fg,
            tertiary = ConcatColors.accent,
            background = ConcatColors.page,
            onBackground = ConcatColors.fg,
            surface = ConcatColors.launchPanel,
            onSurface = ConcatColors.fg,
            surfaceVariant = ConcatColors.raised,
            onSurfaceVariant = ConcatColors.fgMuted,
            surfaceContainerLowest = ConcatColors.page,
            surfaceContainerLow = ConcatColors.launchPanel,
            surfaceContainer = ConcatColors.panel,
            surfaceContainerHigh = ConcatColors.launchRaised,
            surfaceContainerHighest = ConcatColors.raised,
            outline = ConcatColors.lineStrong,
            outlineVariant = ConcatColors.line,
            error = ConcatColors.danger,
        )
    } else {
        lightColorScheme(
            primary = ConcatColors.accent,
            onPrimary = ConcatColors.onAccent,
            primaryContainer = ConcatColors.accentSoft,
            onPrimaryContainer = ConcatColors.fg,
            secondary = ConcatColors.accent,
            onSecondary = ConcatColors.onAccent,
            secondaryContainer = ConcatColors.raised,
            onSecondaryContainer = ConcatColors.fg,
            tertiary = ConcatColors.accent,
            background = ConcatColors.page,
            onBackground = ConcatColors.fg,
            surface = ConcatColors.launchPanel,
            onSurface = ConcatColors.fg,
            surfaceVariant = ConcatColors.raised,
            onSurfaceVariant = ConcatColors.fgMuted,
            surfaceContainerLowest = ConcatColors.page,
            surfaceContainerLow = ConcatColors.launchPanel,
            surfaceContainer = ConcatColors.panel,
            surfaceContainerHigh = ConcatColors.launchRaised,
            surfaceContainerHighest = ConcatColors.raised,
            outline = ConcatColors.lineStrong,
            outlineVariant = ConcatColors.line,
            error = ConcatColors.danger,
        )
    }
    MaterialTheme(colorScheme = scheme, typography = typography, shapes = shapes, content = content)
}
