package com.music.spotui.ui.theme

import android.app.Activity
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat

/**
 * Spotify's dark palette, so the Material components that read the scheme (switches,
 * sliders, dialogs, spinners, text fields, menus) look like the official app: accent
 * green on black, #121212 background, #1F1F1F/#282828 raised surfaces, #B3B3B3
 * secondary text, and no tonal tint on elevated surfaces.
 */
private fun spotifyColorScheme(accent: Color) = darkColorScheme(
    primary = accent,
    onPrimary = Color.Black,
    primaryContainer = accent,
    onPrimaryContainer = Color.Black,
    secondary = Color.White,
    onSecondary = Color.Black,
    secondaryContainer = Color(0xFF2A2A2A),
    onSecondaryContainer = Color.White,
    tertiary = accent,
    onTertiary = Color.Black,
    background = AppBackground,
    onBackground = Color.White,
    surface = AppBackground,
    onSurface = Color.White,
    surfaceVariant = Color(0xFF2A2A2A),
    onSurfaceVariant = Color(0xFFB3B3B3),
    surfaceTint = Color.Transparent,
    surfaceDim = AppBackground,
    surfaceBright = Color(0xFF2A2A2A),
    surfaceContainerLowest = AppBackground,
    surfaceContainerLow = Color(0xFF181818),
    surfaceContainer = Color(0xFF1F1F1F),
    surfaceContainerHigh = Color(0xFF282828),
    surfaceContainerHighest = Color(0xFF3E3E3E),
    inverseSurface = Color.White,
    inverseOnSurface = Color.Black,
    inversePrimary = accent,
    outline = Color(0xFF727272),
    outlineVariant = Color(0xFF3E3E3E),
    error = Color(0xFFF3727F),
    onError = Color.Black,
    scrim = Color.Black,
)

/** Clean Apple-Music-style light palette used when Immersive Light Mode is enabled. */
private fun immersiveLightColorScheme(accent: Color) = lightColorScheme(
    primary = accent,
    onPrimary = Color.White,
    primaryContainer = accent.copy(alpha = 0.14f),
    onPrimaryContainer = accent,
    secondary = Color(0xFF111114),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFEBEBF0),
    onSecondaryContainer = Color(0xFF111114),
    tertiary = accent,
    onTertiary = Color.White,
    background = Color(0xFFF5F5F7),
    onBackground = Color(0xFF111114),
    surface = Color.White,
    onSurface = Color(0xFF111114),
    surfaceVariant = Color(0xFFEEEEF3),
    onSurfaceVariant = Color(0xFF5C5C66),
    surfaceTint = Color.Transparent,
    surfaceDim = Color(0xFFE8E8ED),
    surfaceBright = Color.White,
    surfaceContainerLowest = Color.White,
    surfaceContainerLow = Color(0xFFF7F7FA),
    surfaceContainer = Color(0xFFF2F2F7),
    surfaceContainerHigh = Color(0xFFEAEAF0),
    surfaceContainerHighest = Color(0xFFE0E0E8),
    inverseSurface = Color(0xFF1C1C1E),
    inverseOnSurface = Color.White,
    inversePrimary = accent,
    outline = Color(0xFFC7C7CC),
    outlineVariant = Color(0xFFE5E5EA),
    error = Color(0xFFD93025),
    onError = Color.White,
    scrim = Color.Black,
)

@Composable
fun SpotuiTheme(
    content: @Composable () -> Unit
) {
    val energy by app.myspoti.power.EnergySettings.state.collectAsStateWithLifecycle()
    val policy = energy.policy
    androidx.compose.runtime.LaunchedEffect(policy.videoMaxHeight, policy.allowBackgroundLookups) {
        com.music.spotui.video.MusicVideoController.onEnergyPolicyChanged()
    }
    // A new wallpaper recreates the activity: its accent is read again (Material You, see DynamicColorPref).
    val configuration = androidx.compose.ui.platform.LocalConfiguration.current
    androidx.compose.runtime.remember(configuration) { com.music.spotui.data.preferences.DynamicColorPref.refresh() }
    val systemDark = androidx.compose.foundation.isSystemInDarkTheme()
    com.music.spotui.data.preferences.ImmersiveLightModePref.updateSystemDark(systemDark)
    val immersiveLight = com.music.spotui.ui.navigation.isImmersive() &&
        com.music.spotui.data.preferences.ImmersiveLightModePref.on
    val playerOpen = com.music.spotui.ui.navigation.PlayerSheet.open.value
    val visualScheme: ColorScheme = if (immersiveLight) {
        immersiveLightColorScheme(com.music.spotui.ui.immersive.Immersive.Accent)
    } else {
        spotifyColorScheme(AppAccent)
    }
    val view = LocalView.current
    if (!view.isInEditMode) {
        androidx.compose.runtime.LaunchedEffect(policy.displayRefreshCap, policy.preferHighRefresh, view.display?.displayId) {
            val activity = view.context as? Activity ?: return@LaunchedEffect
            val window = activity.window
            val display = view.display
            val modeId = if (display == null) 0 else {
                val m = display.mode
                app.myspoti.power.DisplayModes.pick(
                    display.supportedModes.map { app.myspoti.power.DisplayModeInfo(it.modeId, it.physicalWidth, it.physicalHeight, it.refreshRate) },
                    app.myspoti.power.DisplayModeInfo(m.modeId, m.physicalWidth, m.physicalHeight, m.refreshRate),
                    policy.displayRefreshCap, policy.preferHighRefresh,
                )
            }
            val attrs = window.attributes
            if (attrs.preferredRefreshRate != policy.displayRefreshCap || attrs.preferredDisplayModeId != modeId) {
                window.attributes = attrs.apply { preferredRefreshRate = policy.displayRefreshCap; preferredDisplayModeId = modeId }
            }
        }
        SideEffect {
            val window = (view.context as Activity).window
            // Dark system icons on Immersive Light Mode pages; white icons on dark mode and full-screen Now Playing.
            val lightBars = immersiveLight && !playerOpen
            window.statusBarColor = Color.Transparent.toArgb()
            WindowCompat.getInsetsController(window, view).isAppearanceLightStatusBars = lightBars
            window.navigationBarColor = Color.Transparent.toArgb()
            // Without this Android lays its own translucent scrim on a transparent bar (API 29+),
            // which showed as a differently coloured strip under the full-screen Canvas.
            window.isNavigationBarContrastEnforced = false
            WindowCompat.getInsetsController(window, view).isAppearanceLightNavigationBars = lightBars
            // Behind the first frame and under overscroll: the palette's page colour.
            val windowBg = if (immersiveLight) Color(0xFFF5F5F7) else AppBackground
            window.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(windowBg.toArgb()))
        }
    }

    MaterialTheme(
        colorScheme = visualScheme,
        typography = Typography,
    ) {
        // Bare Text() uses LocalTextStyle, which MaterialTheme does NOT derive
        // from the typography — so provide Montserrat as the global default so
        // every screen picks it up without touching each Text call.
        // An extension's look may make the text a little smaller or larger (ui.styles.text.scale).
        val density = androidx.compose.ui.platform.LocalDensity.current
        val scale = com.music.spotui.extensions.ExtensionLook.textScale
        androidx.compose.runtime.CompositionLocalProvider(
            androidx.compose.ui.platform.LocalDensity provides
                if (scale == 1f) density else androidx.compose.ui.unit.Density(density.density, density.fontScale * scale),
        ) {
            androidx.compose.material3.ProvideTextStyle(
                value = androidx.compose.material3.LocalTextStyle.current.copy(
                    fontFamily = Montserrat,
                    letterSpacing = (-0.2).sp,
                ),
                content = content,
            )
        }
    }
}
