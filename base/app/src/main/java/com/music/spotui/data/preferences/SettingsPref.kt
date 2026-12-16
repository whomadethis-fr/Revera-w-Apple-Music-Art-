package com.music.spotui.data.preferences

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue

// Trimmed from Spotui: stream quality, YouTube and web-playback settings are gone (the Web
// Player engine streams Spotify's own audio). Crossfade is ours: a fade, not an overlap.

private const val PREF = "settings_prefs"
private const val KEY_LIBRARY_GRID = "library_grid_view"
private const val KEY_LYRIC_TRANSLATE_LANG = "lyric_translate_lang"
private const val KEY_LYRICS_EXTRA = "lyrics_extra_sources"
private const val KEY_CROSSFADE = "crossfade_seconds"

/** Extra lyrics sources (NetEase, Genius) when Spotify and LRCLIB have none. On by default: more songs have words. */
fun isLyricsExtraSources(c: Context): Boolean = prefs(c).getBoolean(KEY_LYRICS_EXTRA, true)
fun setLyricsExtraSources(c: Context, v: Boolean) = prefs(c).edit().putBoolean(KEY_LYRICS_EXTRA, v).apply()
/** The extra sources were turned off by hand (never touched: Genius is still the last resort). */
fun isLyricsExtraSourcesOff(c: Context): Boolean = prefs(c).let { it.contains(KEY_LYRICS_EXTRA) && !it.getBoolean(KEY_LYRICS_EXTRA, false) }

/** Lyrics timed word by word first (karaoke); off: line by line, Spotify's first. */
fun isLyricsWordSync(c: Context): Boolean = prefs(c).getBoolean("lyrics_word_sync", true)
fun setLyricsWordSync(c: Context, v: Boolean) = prefs(c).edit().putBoolean("lyrics_word_sync", v).apply()

private fun prefs(c: Context) = c.getSharedPreferences(PREF, Context.MODE_PRIVATE)

/**
 * Genius (on by default): what a song means and the notes on its lines, and Genius's plain-text
 * lyrics as a last resort. Off: nothing is asked of genius.com and the Genius parts (the light
 * bulb, the underlined lines, the "Meaning" row, Genius among the lyrics sources) are gone. Read as
 * state by both looks; read off the main thread by GeniusMeaning and LyricsApi (true before the
 * app is set up, in tests).
 */
object GeniusPref {
    private const val KEY = "genius"
    var on by androidx.compose.runtime.mutableStateOf(
        runCatching { prefs(com.music.spotui.di.Graph.app).getBoolean(KEY, true) }.getOrDefault(true))
        private set

    fun set(c: Context, value: Boolean) {
        on = value
        prefs(c).edit().putBoolean(KEY, value).apply()
        if (!value) com.music.spotui.data.api.GeniusMeaning.forget()
        // Lyrics read from Genius before are not kept: the song is read again from the others.
        com.music.spotui.data.api.LyricsApi.forgetAll()
    }
}

/**
 * "Show romanization" under the lyrics' lines (the song in Latin letters), offered when the lyrics
 * carry one. Off by default; read as state by both looks, so the menu and the lines agree.
 */
object LyricsRomanizationPref {
    private const val KEY = "lyrics_romanization"
    var on by androidx.compose.runtime.mutableStateOf(prefs(com.music.spotui.di.Graph.app).getBoolean(KEY, false))
        private set

    fun set(c: Context, value: Boolean) {
        on = value
        prefs(c).edit().putBoolean(KEY, value).apply()
    }
}

/** Blur inactive lyrics in the Immersive player. Read as state so changes apply immediately. */
object LyricsBlurPref {
    private const val KEY = "lyrics_blur"
    var on by androidx.compose.runtime.mutableStateOf(prefs(com.music.spotui.di.Graph.app).getBoolean(KEY, true))
        private set

    fun set(c: Context, value: Boolean) {
        on = value
        prefs(c).edit().putBoolean(KEY, value).apply()
    }
}

object LyricsTranslateButtonPref {
    private const val KEY = "lyrics_translate_button_visible"
    var on by androidx.compose.runtime.mutableStateOf(prefs(com.music.spotui.di.Graph.app).getBoolean(KEY, true))
        private set

    fun set(c: Context, value: Boolean) {
        on = value
        prefs(c).edit().putBoolean(KEY, value).apply()
    }
}

/** The bottom bar: fading into the list (the default), or solid black. Read by the bar as state. */
object SolidNavBar {
    private const val KEY = "solid_nav_bar"
    var on by androidx.compose.runtime.mutableStateOf(prefs(com.music.spotui.di.Graph.app).getBoolean(KEY, false))
        private set

    fun set(c: Context, value: Boolean) {
        on = value
        prefs(c).edit().putBoolean(KEY, value).apply()
    }
}

/** Best effort only: Android and the current audio route still control whether media is audible. */
object MusicDuringCallsPref {
    private const val KEY = "music_during_calls"
    var on by androidx.compose.runtime.mutableStateOf(prefs(com.music.spotui.di.Graph.app).getBoolean(KEY, false))
        private set

    fun set(c: Context, value: Boolean) {
        if (on == value) return
        on = value
        prefs(c).edit().putBoolean(KEY, value).apply()
        com.music.spotui.di.SongPlayer.refreshCallPolicy()
    }
}

/** "When your music ends, keep playing similar songs" (on by default). Read by the player. */
object AutoplayPref {
    private const val KEY = "autoplay_similar"
    var on by androidx.compose.runtime.mutableStateOf(prefs(com.music.spotui.di.Graph.app).getBoolean(KEY, true))
        private set

    fun set(c: Context, value: Boolean) {
        on = value
        prefs(c).edit().putBoolean(KEY, value).apply()
    }
}

/** YTM's optional radio after a playlist, independent of single-track radio. */
object YtmPlaylistAutoplayPref {
    private const val KEY = "ytm_continue_after_playlist"
    var on by androidx.compose.runtime.mutableStateOf(prefs(com.music.spotui.di.Graph.app).getBoolean(KEY, false))
        private set
    fun set(c: Context, value: Boolean) {
        on = value
        prefs(c).edit().putBoolean(KEY, value).apply()
    }
}

/**
 * "Myspoti shuffle" (on by default: Spotify's replayed songs before the end of the list, reported): with shuffle on, a list plays every one of its songs once, in
 * an order Myspoti draws, before it starts over, instead of Spotify's shuffle (see
 * [com.music.spotui.di.AppShuffle]). Off: Spotify shuffles, as before.
 */
object AppShufflePref {
    private const val KEY = "myspoti_shuffle"
    var on by androidx.compose.runtime.mutableStateOf(prefs(com.music.spotui.di.Graph.app).getBoolean(KEY, true))
        private set

    fun set(c: Context, value: Boolean) {
        on = value
        prefs(c).edit().putBoolean(KEY, value).apply()
        if (!value) com.music.spotui.di.AppShuffle.forget()
    }
}

/**
 * "Count extension plays on your music account": a song an extension streams live is played by the
 * chosen account provider's web player too ([AccountProviderPref]: Spotify's Web Player, YouTube
 * Music's web app), unheard, so the provider counts it (and Spotify Connect sees and controls it; see
 * [com.music.spotui.di.AccountSync]). Off: the extension's stream alone. Off for a new install; an
 * install from before this default keeps what it had (on, the earlier default, when never changed),
 * and the value read the first time is stored so a later update keeps it. Downloads are never
 * synced (the earlier "Sync downloaded songs with Spotify" key, `download_spotify_sync`, is no
 * longer read).
 */
object ConnectMirrorPref {
    private const val KEY = "connect_mirror"
    var on by androidx.compose.runtime.mutableStateOf(initial(com.music.spotui.di.Graph.app))
        private set

    private fun initial(c: Context): Boolean {
        val p = prefs(c)
        if (p.contains(KEY)) return p.getBoolean(KEY, false)
        // Never set: an update of an older install or a TV had it on by default, a new phone install starts off.
        val updated = com.music.spotui.ui.tv.Tv.isTv(c) ||
            runCatching { c.packageManager.getPackageInfo(c.packageName, 0).let { it.lastUpdateTime > it.firstInstallTime } }
                .getOrDefault(false)
        p.edit().putBoolean(KEY, updated).apply()
        return updated
    }

    fun set(c: Context, value: Boolean) {
        on = value
        prefs(c).edit().putBoolean(KEY, value).apply()
        com.music.spotui.di.AccountSync.listen.refresh()
    }
}

/**
 * The automatic update check at launch (on by default: the app behaved that way before this
 * option existed). Off means no check when the app starts — a check asked for in Settings still
 * works, it reads the same release list.
 */
object AutoUpdateCheckPref {
    private const val KEY = "auto_update_check"
    var on by androidx.compose.runtime.mutableStateOf(prefs(com.music.spotui.di.Graph.app).getBoolean(KEY, true))
        private set

    fun set(c: Context, value: Boolean) {
        on = value
        prefs(c).edit().putBoolean(KEY, value).apply()
    }
}

/** Screen rotation: portrait (the default), automatic (follows the system), or landscape. */
object OrientationPref {
    private const val KEY = "screen_orientation"
    const val PORTRAIT = "portrait"
    const val AUTO = "auto"
    const val LANDSCAPE = "landscape"
    var mode by androidx.compose.runtime.mutableStateOf(prefs(com.music.spotui.di.Graph.app).getString(KEY, PORTRAIT) ?: PORTRAIT)
        private set

    fun set(c: Context, value: String) {
        mode = value
        prefs(c).edit().putString(KEY, value).apply()
    }

    /** The [android.content.pm.ActivityInfo] value for the chosen mode. */
    fun requested(): Int = when (mode) {
        AUTO -> android.content.pm.ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        LANDSCAPE -> android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        else -> android.content.pm.ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
    }
}

/** Library layout: false = rows (default), true = Spotify-style 3-column grid. */
fun isLibraryGridView(c: Context): Boolean = prefs(c).getBoolean(KEY_LIBRARY_GRID, false)
fun setLibraryGridView(c: Context, v: Boolean) = prefs(c).edit().putBoolean(KEY_LIBRARY_GRID, v).apply()

/**
 * Crossfade length in seconds, 0 = off (the default: nothing changes unless asked for).
 *
 * It is a fade, not an overlap: the page plays one media element, so the next song cannot
 * start before this one ends. The song fades out over its last N seconds, the next one fades
 * in. The value is Compose state, so the settings row redraws when it changes.
 */
object CrossfadePref {
    const val MAX = 12
    var seconds by androidx.compose.runtime.mutableStateOf(
        prefs(com.music.spotui.di.Graph.app).getInt(KEY_CROSSFADE, 0).coerceIn(0, MAX),
    )
        private set

    /** Saves it and hands it to the player: the change applies to the song playing now. */
    fun set(c: Context, value: Int) {
        val v = value.coerceIn(0, MAX)
        seconds = v
        prefs(c).edit().putInt(KEY_CROSSFADE, v).apply()
        applyCrossfade(v)
    }
}

/**
 * How the local player's songs follow each other: one choice over [CrossfadePref] and AutoMix,
 * which never run together (AutoMix on, the crossfade's length is kept for later but unused).
 * Spotify songs, which AutoMix cannot mix (the app never has the Web Player's audio), then change
 * with a short fade of [SPOTIFY_FADE_SECONDS] rather than with that kept length (up to 12 s).
 */
object TransitionPref {
    enum class Mode { OFF, CROSSFADE, AUTOMIX }

    /** The Spotify songs' fade while AutoMix is on, seconds. */
    const val SPOTIFY_FADE_SECONDS = 3

    val mode: Mode get() = when {
        com.music.spotui.automix.AutoMix.on -> Mode.AUTOMIX
        CrossfadePref.seconds > 0 -> Mode.CROSSFADE
        else -> Mode.OFF
    }

    fun set(c: Context, mode: Mode) {
        val automix = mode == Mode.AUTOMIX
        if (automix != com.music.spotui.automix.AutoMix.on) {
            com.music.spotui.automix.AutoMix.set(automix)
            com.music.spotui.di.LocalPlayer.autoMixChanged(automix)
        }
        when (mode) {
            Mode.OFF -> CrossfadePref.set(c, 0)
            // Back to the crossfade: its last length, 6 s the first time.
            Mode.CROSSFADE -> if (CrossfadePref.seconds == 0) CrossfadePref.set(c, 6)
            Mode.AUTOMIX -> Unit
        }
    }
}

object AppleArtworkPref {
    private const val KEY = "apple_artwork_enabled"
    var on by androidx.compose.runtime.mutableStateOf(prefs(com.music.spotui.di.Graph.app).getBoolean(KEY, true))
        private set

    fun set(c: Context, value: Boolean) {
        on = value
        prefs(c).edit().putBoolean(KEY, value).apply()
    }
}

/**
 * Unified artwork & motion style for Now Playing and Album views.
 * Cleanly separates Square-style motion effects from full-cover artwork geometry so users can
 * pick a clear visual mode from a single menu instead of juggling overlapping toggles.
 */
enum class ArtworkDisplayMode(
    val id: String,
    val title: String,
    val summary: String,
    val fullCoverArtwork: Boolean,
    val squareMotionEnabled: Boolean,
    val tallMotionEnabled: Boolean,
    /**
     * Square sleeve by default, full-screen only where the album has a tall Apple Music motion
     * cover: regular albums stay still and square, motion albums open edge-to-edge.
     */
    val adaptiveFullscreenMotion: Boolean = false,
) {
    SQUARE_MOTION(
        id = "square_motion",
        title = "Square Motion",
        summary = "Framed sleeve with animated 1:1 square artwork, Spotify Canvas support, and blurred album backdrop",
        fullCoverArtwork = false,
        squareMotionEnabled = true,
        tallMotionEnabled = false,
    ),
    FULL_COVER_MOTION(
        id = "full_cover_motion",
        title = "Full-Screen Motion",
        summary = "Edge-to-edge full-cover artwork with animated motion covers and Spotify Canvas support",
        fullCoverArtwork = true,
        squareMotionEnabled = true,
        tallMotionEnabled = true,
    ),
    SQUARE_WITH_FULLSCREEN_MOTION(
        id = "square_with_fullscreen_motion",
        title = "Square + Full-Screen Motion",
        summary = "Regular albums keep the square framed sleeve; albums with an Apple Music motion cover open full-screen",
        fullCoverArtwork = false,
        squareMotionEnabled = false,
        tallMotionEnabled = true,
        adaptiveFullscreenMotion = true,
    ),
    FULL_COVER_STILL(
        id = "full_cover_still",
        title = "Full-Screen Cover",
        summary = "Clean edge-to-edge still album artwork with Spotify Canvas support",
        fullCoverArtwork = true,
        squareMotionEnabled = false,
        tallMotionEnabled = false,
    ),
    FRAMED_CLASSIC(
        id = "framed_classic",
        title = "Framed Classic",
        summary = "Standard framed album sleeve with Spotify Canvas when available",
        fullCoverArtwork = false,
        squareMotionEnabled = false,
        tallMotionEnabled = false,
    );

    companion object {
        fun fromId(id: String?): ArtworkDisplayMode? = entries.firstOrNull { it.id == id }
    }
}

object ArtworkDisplayPref {
    private const val KEY = "artwork_display_mode_v1"
    private val store get() = prefs(com.music.spotui.di.Graph.app)

    private fun resolveInitial(): ArtworkDisplayMode {
        ArtworkDisplayMode.fromId(store.getString(KEY, null))?.let { return it }
        val legacyFullCover = store.getBoolean("immersive_player_cover_fullscreen_v2", true)
        val legacyFullMotion = store.getBoolean("fullscreen_motion_covers_enabled", true)
        val legacySquare = store.getBoolean("prefer_square_motion_before_canvas", true)
        return when {
            legacyFullCover && legacyFullMotion -> ArtworkDisplayMode.FULL_COVER_MOTION
            legacyFullCover -> ArtworkDisplayMode.FULL_COVER_STILL
            legacySquare -> ArtworkDisplayMode.SQUARE_MOTION
            else -> ArtworkDisplayMode.FRAMED_CLASSIC
        }
    }

    var mode by androidx.compose.runtime.mutableStateOf(resolveInitial())
        private set

    /** Whether Now Playing uses edge-to-edge full-cover artwork framing. */
    val fullCoverArtwork: Boolean get() = mode.fullCoverArtwork

    /** Whether Square-style 1:1 animated covers & motion presentation are enabled (independent of full-cover). */
    val squareMotionEnabled: Boolean get() = mode.squareMotionEnabled

    /** Whether tall full-bleed motion artwork is allowed in full-cover modes. */
    val tallMotionEnabled: Boolean get() = mode.tallMotionEnabled

    /** Square sleeve for regular albums, full-screen only for albums that have tall motion. */
    val adaptiveFullscreenMotion: Boolean get() = mode.adaptiveFullscreenMotion

    /** Whether the tall Apple Music motion cover is looked up at all (full-cover or adaptive modes). */
    val tallMotionLookup: Boolean get() = mode.tallMotionEnabled && (mode.fullCoverArtwork || mode.adaptiveFullscreenMotion)

    fun set(c: Context, value: ArtworkDisplayMode) {
        mode = value
        prefs(c).edit().putString(KEY, value.id).apply()
        ImmersivePlayerCoverPref.syncFromMode(c, value.fullCoverArtwork)
    }

    /** The layout half of [mode]: how the cover is framed. */
    val layout: CoverLayout
        get() = when {
            mode.adaptiveFullscreenMotion -> CoverLayout.AUTO
            mode.fullCoverArtwork -> CoverLayout.FULL_SCREEN
            else -> CoverLayout.SQUARE
        }

    /** The motion half of [mode]: whether Apple Music's animated covers play. */
    val appleMotion: Boolean get() = mode.squareMotionEnabled || mode.tallMotionEnabled

    /** Picks the layout, keeping the animated-covers choice. Auto needs animated covers, so it turns them on. */
    fun setLayout(c: Context, value: CoverLayout) = set(c, modeOf(value, appleMotion || value == CoverLayout.AUTO))

    /** Turns Apple Music's animated covers on or off, keeping the layout (Auto becomes Square when off). */
    fun setAppleMotion(c: Context, on: Boolean) = set(c, modeOf(layout, on))

    private fun modeOf(layout: CoverLayout, motion: Boolean): ArtworkDisplayMode = when (layout) {
        CoverLayout.SQUARE -> if (motion) ArtworkDisplayMode.SQUARE_MOTION else ArtworkDisplayMode.FRAMED_CLASSIC
        CoverLayout.FULL_SCREEN -> if (motion) ArtworkDisplayMode.FULL_COVER_MOTION else ArtworkDisplayMode.FULL_COVER_STILL
        CoverLayout.AUTO -> if (motion) ArtworkDisplayMode.SQUARE_WITH_FULLSCREEN_MOTION else ArtworkDisplayMode.FRAMED_CLASSIC
    }
}

/**
 * How Now Playing frames the cover, the layout half of the Artwork setting (the other half is whether
 * Apple Music's animated covers play). The five stored [ArtworkDisplayMode]s are the combinations.
 */
enum class CoverLayout(val label: Int, val detail: Int) {
    AUTO(app.myspoti.engine.R.string.cover_layout_auto, app.myspoti.engine.R.string.cover_layout_auto_detail),
    SQUARE(app.myspoti.engine.R.string.cover_layout_square, app.myspoti.engine.R.string.cover_layout_square_detail),
    FULL_SCREEN(app.myspoti.engine.R.string.cover_layout_full, app.myspoti.engine.R.string.cover_layout_full_detail),
}

/**
 * Compatibility facade backed by [ArtworkDisplayPref] so all screens consistently respect the
 * unified Artwork & Motion mode without a separate "Full-screen motion cover" toggle.
 */
object FullscreenMotionCoverPref {
    val on: Boolean get() = ArtworkDisplayPref.tallMotionEnabled

    val effectiveFullscreen: Boolean
        get() = ArtworkDisplayPref.tallMotionEnabled &&
            (LookPref.look != Look.IMMERSIVE || ArtworkDisplayPref.fullCoverArtwork || ArtworkDisplayPref.adaptiveFullscreenMotion)

    fun set(c: Context, value: Boolean) {
        val next = when {
            value && ArtworkDisplayPref.fullCoverArtwork -> ArtworkDisplayMode.FULL_COVER_MOTION
            value -> ArtworkDisplayMode.SQUARE_MOTION
            ArtworkDisplayPref.fullCoverArtwork -> ArtworkDisplayMode.FULL_COVER_STILL
            else -> ArtworkDisplayMode.FRAMED_CLASSIC
        }
        ArtworkDisplayPref.set(c, next)
    }
}

/**
 * Compatibility facade backed by [ArtworkDisplayPref] for Square-style 1:1 motion preference.
 */
object SquareMotionBeforeCanvasPref {
    val on: Boolean get() = ArtworkDisplayPref.squareMotionEnabled

    fun set(c: Context, value: Boolean) {
        val next = when {
            value && ArtworkDisplayPref.fullCoverArtwork -> ArtworkDisplayMode.FULL_COVER_MOTION
            value -> ArtworkDisplayMode.SQUARE_MOTION
            ArtworkDisplayPref.fullCoverArtwork -> ArtworkDisplayMode.FULL_COVER_STILL
            else -> ArtworkDisplayMode.FRAMED_CLASSIC
        }
        ArtworkDisplayPref.set(c, next)
    }
}

/**
 * "Music videos": the video button in the player, the lookup behind it and a clip that starts
 * by itself on the next song. On by default; off, the player is audio (and Canvas) only.
 */
object MusicVideoPref {
    private const val KEY = "music_video_enabled"
    var on by androidx.compose.runtime.mutableStateOf(prefs(com.music.spotui.di.Graph.app).getBoolean(KEY, true))
        private set

    fun set(c: Context, value: Boolean) {
        on = value
        prefs(c).edit().putBoolean(KEY, value).apply()
        if (!value) {
            com.music.spotui.video.MusicVideoController.setOn(false)
        }
    }
}

/** Video-queue-only mode removed; kept as a disabled compatibility stub for controller references. */
object VideoQueuePref {
    val enabled: Boolean get() = false
    val fallbackMode: com.music.spotui.video.MusicVideoFallbackMode
        get() = com.music.spotui.video.MusicVideoFallbackMode.SKIP_TO_NEXT
    val wifiOnly: Boolean get() = false
}

/**
 * "Hide the DJ" on Home (off by default): Spotify's DJ, which comes in the home feed as a
 * playlist card, leaves the shelves. Read by both Home screens as state.
 */
object HideDjPref {
    private const val KEY = "hide_dj"
    var on by androidx.compose.runtime.mutableStateOf(prefs(com.music.spotui.di.Graph.app).getBoolean(KEY, false))
        private set

    /** Hidden here or by an extension's look (`home.dj`). */
    val hidden: Boolean get() = on || com.music.spotui.extensions.ExtensionLook.hides(app.myspoti.extensions.UiPart.HOME_DJ)

    fun set(c: Context, value: Boolean) {
        on = value
        prefs(c).edit().putBoolean(KEY, value).apply()
    }
}

object HidePodcastsPref {
    private const val KEY = "hide_podcasts"
    var on by androidx.compose.runtime.mutableStateOf(
        runCatching { prefs(com.music.spotui.di.Graph.app).getBoolean(KEY, false) }.getOrDefault(false)
    )
        private set

    fun set(c: Context, value: Boolean) {
        on = value
        prefs(c).edit().putBoolean(KEY, value).apply()
    }
}

object HideAudiobooksPref {
    private const val KEY = "hide_audiobooks_home"
    var on by androidx.compose.runtime.mutableStateOf(
        runCatching { prefs(com.music.spotui.di.Graph.app).getBoolean(KEY, false) }.getOrDefault(false)
    )
        private set

    fun set(c: Context, value: Boolean) {
        on = value
        prefs(c).edit().putBoolean(KEY, value).apply()
    }
}

fun getCrossfadeSeconds(c: Context): Int =
    prefs(c).getInt(KEY_CROSSFADE, 0).coerceIn(0, CrossfadePref.MAX)

/** Gives the saved length to the player (at start, and at every change); 0 stops a fade at once. */
fun applyCrossfade(seconds: Int) {
    // The local player: its audio offload is allowed only without a crossfade, its fade timer follows.
    com.music.spotui.di.LocalPlayer.crossfadeChanged()
    val albumInOrder = com.music.spotui.di.SongPlayer.isInOrderAlbumPlaying()
    val effSeconds = if (albumInOrder) 0 else seconds
    val effAutoMix = com.music.spotui.automix.AutoMix.on && !albumInOrder
    com.music.spotui.soloist.SoloistEngine.syncCrossfadeConfig(
        seconds = effSeconds,
        autoMixOn = effAutoMix,
    )
    val runtime = app.myspoti.host.android.MyspotiRuntime
    if (!runtime.isStarted) return
    // AutoMix on: the crossfade length is only kept for later, the Spotify songs get a short fade.
    runtime.spotify.player.crossfadeSeconds = if (effAutoMix) TransitionPref.SPOTIFY_FADE_SECONDS else effSeconds
}

fun getLyricTranslateLang(c: Context): String =
    prefs(c).getString(KEY_LYRIC_TRANSLATE_LANG, "").orEmpty()

fun setLyricTranslateLang(c: Context, code: String) =
    prefs(c).edit().putString(KEY_LYRIC_TRANSLATE_LANG, code.trim()).apply()

/** Quality presets for Revera's Liquid Glass engine. */
enum class LiquidGlassPreset(val id: String) {
    LIGHTWEIGHT("lightweight"),
    BALANCED("balanced"),
    FULL("full"),
    CUSTOM("custom");

    companion object {
        fun of(id: String?): LiquidGlassPreset = entries.firstOrNull { it.id == id } ?: BALANCED
    }
}

/** Lens refraction rendering styles for Liquid Glass. */
enum class GlassRefractionStyle(val id: String) {
    NONE("none"),
    SUBTLE("subtle"),
    LENS("lens"),
    PRISMATIC("prismatic");

    companion object {
        fun of(id: String?): GlassRefractionStyle = entries.firstOrNull { it.id == id } ?: LENS
    }
}

/** Glass tint palettes over the refracted backdrop. */
enum class GlassTintMode(val id: String) {
    NEUTRAL("neutral"),
    CHARCOAL("charcoal"),
    ADAPTIVE("adaptive"),
    COOL("cool"),
    WARM("warm");

    companion object {
        fun of(id: String?): GlassTintMode = entries.firstOrNull { it.id == id } ?: CHARCOAL
    }
}

/**
 * Square-inspired customizable Liquid Glass settings.
 * OFF by default — users explicitly enable it, and performance adaptation caps expensive effects
 * on low-RAM devices, older Android versions, and Battery Saver.
 */
object LiquidGlassPref {
    private const val KEY_ON = "immersive_liquid_glass_v2_on"
    private const val KEY_PRESET = "lg_preset"
    private const val KEY_BLUR = "lg_blur"
    private const val KEY_TRANSPARENCY = "lg_transparency"
    private const val KEY_REFRACTION = "lg_refraction"
    private const val KEY_REFRACTION_STYLE = "lg_refraction_style"
    private const val KEY_TINT_MODE = "lg_tint_mode"
    private const val KEY_TINT_STRENGTH = "lg_tint_strength"
    private const val KEY_HIGHLIGHT = "lg_highlight"
    private const val KEY_REFLECTION = "lg_reflection"
    private const val KEY_RIM = "lg_rim"

    private val store get() = prefs(com.music.spotui.di.Graph.app)

    /** Disabled by default so users opt in explicitly. */
    var on by androidx.compose.runtime.mutableStateOf(store.getBoolean(KEY_ON, false))
        private set

    var preset by androidx.compose.runtime.mutableStateOf(
        LiquidGlassPreset.of(store.getString(KEY_PRESET, recommendedPreset(com.music.spotui.di.Graph.app).id)),
    )
        private set

    var blurIntensity by androidx.compose.runtime.mutableFloatStateOf(store.getFloat(KEY_BLUR, 0.58f).coerceIn(0f, 1f))
        private set

    /** 0 = opaque charcoal, 1 = airy transparent frost. */
    var transparency by androidx.compose.runtime.mutableFloatStateOf(store.getFloat(KEY_TRANSPARENCY, 0.52f).coerceIn(0f, 1f))
        private set

    var refractionStrength by androidx.compose.runtime.mutableFloatStateOf(store.getFloat(KEY_REFRACTION, 0.48f).coerceIn(0f, 1f))
        private set

    var refractionStyle by androidx.compose.runtime.mutableStateOf(
        GlassRefractionStyle.of(store.getString(KEY_REFRACTION_STYLE, GlassRefractionStyle.LENS.id)),
    )
        private set

    var tintMode by androidx.compose.runtime.mutableStateOf(
        GlassTintMode.of(store.getString(KEY_TINT_MODE, GlassTintMode.CHARCOAL.id)),
    )
        private set

    var tintStrength by androidx.compose.runtime.mutableFloatStateOf(store.getFloat(KEY_TINT_STRENGTH, 0.46f).coerceIn(0f, 1f))
        private set

    var highlightIntensity by androidx.compose.runtime.mutableFloatStateOf(store.getFloat(KEY_HIGHLIGHT, 0.60f).coerceIn(0f, 1f))
        private set

    var reflectionIntensity by androidx.compose.runtime.mutableFloatStateOf(store.getFloat(KEY_REFLECTION, 0.50f).coerceIn(0f, 1f))
        private set

    var rimIntensity by androidx.compose.runtime.mutableFloatStateOf(store.getFloat(KEY_RIM, 0.68f).coerceIn(0f, 1f))
        private set

    fun isLowPerformanceDevice(c: Context): Boolean {
        val am = c.getSystemService(Context.ACTIVITY_SERVICE) as? android.app.ActivityManager
        val lowRam = am?.isLowRamDevice == true
        val memClass = am?.memoryClass ?: 256
        return lowRam || memClass < 192 || android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.TIRAMISU
    }

    fun recommendedPreset(c: Context): LiquidGlassPreset =
        if (isLowPerformanceDevice(c)) LiquidGlassPreset.LIGHTWEIGHT else LiquidGlassPreset.BALANCED

    fun set(c: Context, value: Boolean) {
        on = value
        prefs(c).edit().putBoolean(KEY_ON, value).apply()
    }

    fun applyPreset(c: Context, target: LiquidGlassPreset) {
        preset = target
        when (target) {
            LiquidGlassPreset.LIGHTWEIGHT -> {
                blurIntensity = 0.28f
                transparency = 0.34f
                refractionStrength = 0f
                refractionStyle = GlassRefractionStyle.NONE
                tintStrength = 0.62f
                highlightIntensity = 0.28f
                reflectionIntensity = 0.18f
                rimIntensity = 0.35f
            }
            LiquidGlassPreset.BALANCED -> {
                blurIntensity = 0.58f
                transparency = 0.52f
                refractionStrength = 0.48f
                refractionStyle = GlassRefractionStyle.LENS
                tintStrength = 0.46f
                highlightIntensity = 0.60f
                reflectionIntensity = 0.50f
                rimIntensity = 0.68f
            }
            LiquidGlassPreset.FULL -> {
                blurIntensity = 0.88f
                transparency = 0.66f
                refractionStrength = 0.88f
                refractionStyle = GlassRefractionStyle.PRISMATIC
                tintStrength = 0.38f
                highlightIntensity = 0.92f
                reflectionIntensity = 0.85f
                rimIntensity = 0.95f
            }
            LiquidGlassPreset.CUSTOM -> Unit
        }
        persistAll(c)
    }

    fun setBlur(c: Context, value: Float) {
        blurIntensity = value.coerceIn(0f, 1f)
        preset = LiquidGlassPreset.CUSTOM
        persistAll(c)
    }

    fun setTransparency(c: Context, value: Float) {
        transparency = value.coerceIn(0f, 1f)
        preset = LiquidGlassPreset.CUSTOM
        persistAll(c)
    }

    fun setRefraction(c: Context, value: Float) {
        refractionStrength = value.coerceIn(0f, 1f)
        preset = LiquidGlassPreset.CUSTOM
        persistAll(c)
    }

    fun setRefractionStyle(c: Context, style: GlassRefractionStyle) {
        refractionStyle = style
        preset = LiquidGlassPreset.CUSTOM
        persistAll(c)
    }

    fun setTintMode(c: Context, mode: GlassTintMode) {
        tintMode = mode
        preset = LiquidGlassPreset.CUSTOM
        persistAll(c)
    }

    fun setTintStrength(c: Context, value: Float) {
        tintStrength = value.coerceIn(0f, 1f)
        preset = LiquidGlassPreset.CUSTOM
        persistAll(c)
    }

    fun setHighlight(c: Context, value: Float) {
        highlightIntensity = value.coerceIn(0f, 1f)
        preset = LiquidGlassPreset.CUSTOM
        persistAll(c)
    }

    fun setReflection(c: Context, value: Float) {
        reflectionIntensity = value.coerceIn(0f, 1f)
        preset = LiquidGlassPreset.CUSTOM
        persistAll(c)
    }

    fun setRim(c: Context, value: Float) {
        rimIntensity = value.coerceIn(0f, 1f)
        preset = LiquidGlassPreset.CUSTOM
        persistAll(c)
    }

    private fun persistAll(c: Context) {
        prefs(c).edit()
            .putString(KEY_PRESET, preset.id)
            .putFloat(KEY_BLUR, blurIntensity)
            .putFloat(KEY_TRANSPARENCY, transparency)
            .putFloat(KEY_REFRACTION, refractionStrength)
            .putString(KEY_REFRACTION_STYLE, refractionStyle.id)
            .putString(KEY_TINT_MODE, tintMode.id)
            .putFloat(KEY_TINT_STRENGTH, tintStrength)
            .putFloat(KEY_HIGHLIGHT, highlightIntensity)
            .putFloat(KEY_REFLECTION, reflectionIntensity)
            .putFloat(KEY_RIM, rimIntensity)
            .apply()
    }
}

/** Independent font options for Headers and Body text throughout Revera. */
enum class ReveraFont(val id: String) {
    DEFAULT("default"),
    SYSTEM("system"),
    APPLE_SERIF("apple_serif"),
    CLEAN_SANS("clean_sans"),
    CLASSIC_SERIF("classic_serif"),
    MONOSPACE("monospace");

    companion object {
        fun of(id: String?): ReveraFont = entries.firstOrNull { it.id == id } ?: DEFAULT
    }
}

/**
 * Independent Header and Body typography preferences.
 * Preserves custom Apple Music artist logos while letting users style headings and body text independently.
 */
object TypographyPref {
    private const val KEY_HEADER = "typography_header_font"
    private const val KEY_BODY = "typography_body_font"
    private val store get() = prefs(com.music.spotui.di.Graph.app)

    var headerFont by androidx.compose.runtime.mutableStateOf(
        ReveraFont.of(store.getString(KEY_HEADER, if (AppFontPref.system) ReveraFont.SYSTEM.id else ReveraFont.DEFAULT.id)),
    )
        private set

    var bodyFont by androidx.compose.runtime.mutableStateOf(
        ReveraFont.of(store.getString(KEY_BODY, if (AppFontPref.system) ReveraFont.SYSTEM.id else ReveraFont.DEFAULT.id)),
    )
        private set

    fun setHeader(c: Context, font: ReveraFont) {
        headerFont = font
        prefs(c).edit().putString(KEY_HEADER, font.id).apply()
    }

    fun setBody(c: Context, font: ReveraFont) {
        bodyFont = font
        prefs(c).edit().putString(KEY_BODY, font.id).apply()
    }

    fun reset(c: Context) {
        headerFont = ReveraFont.DEFAULT
        bodyFont = ReveraFont.DEFAULT
        prefs(c).edit().putString(KEY_HEADER, ReveraFont.DEFAULT.id).putString(KEY_BODY, ReveraFont.DEFAULT.id).apply()
    }
}

/** Full Karaoke Mode & vocal-removal slider preferences for full-screen lyrics. */
object KaraokePref {
    private const val KEY_MODE = "lyrics_full_karaoke_mode"
    private const val KEY_VOCAL_ON = "lyrics_vocal_removal_enabled"
    private const val KEY_VOCAL_LEVEL = "lyrics_vocal_removal_level"
    private val store get() = prefs(com.music.spotui.di.Graph.app)

    var fullKaraoke by androidx.compose.runtime.mutableStateOf(store.getBoolean(KEY_MODE, false))
        private set

    var vocalRemovalEnabled by androidx.compose.runtime.mutableStateOf(store.getBoolean(KEY_VOCAL_ON, false))
        private set

    /** 0f = Original vocals, 0.33f = Reduced, 0.66f = Minimal, 1f = Instrumental / no vocals. */
    var vocalRemovalLevel by androidx.compose.runtime.mutableFloatStateOf(store.getFloat(KEY_VOCAL_LEVEL, 0f).coerceIn(0f, 1f))
        private set

    fun setFullKaraoke(c: Context, enabled: Boolean) {
        fullKaraoke = enabled
        prefs(c).edit().putBoolean(KEY_MODE, enabled).apply()
    }

    fun setVocalRemovalEnabled(c: Context, enabled: Boolean) {
        vocalRemovalEnabled = enabled
        prefs(c).edit().putBoolean(KEY_VOCAL_ON, enabled).apply()
    }

    fun setVocalRemovalLevel(c: Context, level: Float) {
        val clamped = level.coerceIn(0f, 1f)
        vocalRemovalLevel = clamped
        prefs(c).edit().putFloat(KEY_VOCAL_LEVEL, clamped).apply()
    }
}

/**
 * "Lyrics preview in the player" (Settings > Display, Classic look): the lyrics card under the
 * player. On by default; off, the lyrics still open with a flick up on the cover.
 */
object PlayerLyricsCardPref {
    private const val KEY = "player_lyrics_card"
    var on by androidx.compose.runtime.mutableStateOf(prefs(com.music.spotui.di.Graph.app).getBoolean(KEY, true))
        private set

    /** Shown: on here and not hidden by an extension's look (`player.lyrics-card`). */
    val shown: Boolean get() = on && !com.music.spotui.extensions.ExtensionLook.hides(app.myspoti.extensions.UiPart.PLAYER_LYRICS_CARD)

    fun set(c: Context, value: Boolean) {
        on = value
        prefs(c).edit().putBoolean(KEY, value).apply()
    }
}

object PlayerLyricsPreviewLinesPref {
    private const val KEY = "player_lyrics_preview_lines"
    var lines by androidx.compose.runtime.mutableIntStateOf(
        prefs(com.music.spotui.di.Graph.app).getInt(KEY, 1).coerceIn(1, 3)
    )
        private set

    fun set(c: Context, value: Int) {
        val clamped = value.coerceIn(1, 3)
        lines = clamped
        prefs(c).edit().putInt(KEY, clamped).apply()
    }
}

/**
 * "Source and quality in the player" (Settings > Display, both looks): the line that says what
 * plays and how (under the title in the Immersive look, under the device in the Classic one). On
 * by default; off, the player's menu has the Sound quality row (and Stats for nerds) instead.
 */
object ArtworkLoopPref {
    private const val KEY = "artwork_loop"
    var on by androidx.compose.runtime.mutableStateOf(prefs(com.music.spotui.di.Graph.app).getBoolean(KEY, false))
        private set
    fun set(c: Context, value: Boolean) {
        on = value
        prefs(c).edit().putBoolean(KEY, value).apply()
    }
}

object ImmersiveChromePref {
    private val store get() = prefs(com.music.spotui.di.Graph.app)
    var handle by androidx.compose.runtime.mutableStateOf(store.getBoolean("player_handle_visible", true))
        private set
    var stats by androidx.compose.runtime.mutableStateOf(store.getBoolean("player_stats_shortcut", false))
        private set

    /** Built-in behavior: Canvas tap-to-focus / unobtrusive chrome is always available without a setting toggle. */
    val canvas: Boolean get() = true

    fun handle(value: Boolean) { handle = value; store.edit().putBoolean("player_handle_visible", value).apply() }
    fun stats(value: Boolean) { stats = value; store.edit().putBoolean("player_stats_shortcut", value).apply() }
    fun canvas(@Suppress("UNUSED_PARAMETER") value: Boolean) {}
}

/** Contained cover size and full-screen cover geometry synced with [ArtworkDisplayPref]. */
object ImmersivePlayerCoverPref {
    private const val SIZE = "immersive_player_cover_scale"
    private const val FULLSCREEN = "immersive_player_cover_fullscreen_v2"
    private const val LEGACY_SIZE = "immersive_player_cover_size"
    private val store get() = prefs(com.music.spotui.di.Graph.app)
    var size by androidx.compose.runtime.mutableStateOf(
        store.getFloat(SIZE, if (store.contains(LEGACY_SIZE)) PlayerCoverSizing.migrateSize(store.getFloat(LEGACY_SIZE, 0f)) else 1f).coerceIn(0f, 1f)
    )
        private set
    val fullScreen: Boolean
        get() = ArtworkDisplayPref.fullCoverArtwork

    internal fun syncFromMode(c: Context, full: Boolean) {
        prefs(c).edit().putBoolean(FULLSCREEN, full).apply()
    }

    fun previewSize(value: Float) { size = value.coerceIn(0f, 1f) }
    fun saveSize(c: Context) { prefs(c).edit().putFloat(SIZE, size).apply() }
    fun setFullScreen(c: Context, value: Boolean) {
        val next = when {
            value && ArtworkDisplayPref.squareMotionEnabled -> ArtworkDisplayMode.FULL_COVER_MOTION
            value -> ArtworkDisplayMode.FULL_COVER_STILL
            ArtworkDisplayPref.squareMotionEnabled -> ArtworkDisplayMode.SQUARE_MOTION
            else -> ArtworkDisplayMode.FRAMED_CLASSIC
        }
        ArtworkDisplayPref.set(c, next)
    }
}

object PlayerSourceLinePref {
    private const val KEY = "player_source_line"
    var on by androidx.compose.runtime.mutableStateOf(prefs(com.music.spotui.di.Graph.app).getBoolean(KEY, true))
        private set

    /** Shown: on here and not hidden by an extension's look (`player.source`). */
    val shown: Boolean get() = on && !com.music.spotui.extensions.ExtensionLook.hides(app.myspoti.extensions.UiPart.PLAYER_SOURCE)

    fun set(c: Context, value: Boolean) {
        on = value
        prefs(c).edit().putBoolean(KEY, value).apply()
    }
}

/**
 * "Capsule in the player" (Settings > Display, Immersive look): the capsule at the bottom of the
 * player (devices, with shuffle and repeat when [PlayerModesPref] is on). On by default; off, the
 * player's menu has a Listen on row for the devices.
 */
object PlayerCapsulePref {
    private const val KEY = "immersive_player_capsule"
    var on by androidx.compose.runtime.mutableStateOf(prefs(com.music.spotui.di.Graph.app).getBoolean(KEY, true))
        private set

    /** Shown: on here and not hidden by an extension's look (`player.capsule`). */
    val shown: Boolean get() = on && !com.music.spotui.extensions.ExtensionLook.hides(app.myspoti.extensions.UiPart.PLAYER_CAPSULE)

    fun set(c: Context, value: Boolean) {
        on = value
        prefs(c).edit().putBoolean(KEY, value).apply()
    }
}

/**
 * "Shuffle and repeat in the player" (Settings > Display, Immersive look): on, the player's
 * bottom capsule holds shuffle, repeat and devices (2.2); off, only devices, as in 2.1.0 (the
 * queue panel keeps shuffle and repeat). Off by default: the owner's call, and asked on Discord.
 */
object PlayerModesPref {
    private const val KEY = "immersive_player_modes"
    var on by androidx.compose.runtime.mutableStateOf(prefs(com.music.spotui.di.Graph.app).getBoolean(KEY, false))
        private set

    fun set(c: Context, value: Boolean) {
        on = value
        prefs(c).edit().putBoolean(KEY, value).apply()
    }
}

/**
 * "Volume bar in the player" (Settings > Display, Immersive look): the volume slider under the
 * transport. On by default; off, the phone's volume keys still do it, and the bottom row moves up
 * into its place while the cover and the other controls stay where they are (#186).
 */
object PlayerVolumePref {
    private const val KEY = "immersive_player_volume"
    var on by androidx.compose.runtime.mutableStateOf(prefs(com.music.spotui.di.Graph.app).getBoolean(KEY, true))
        private set

    fun set(c: Context, value: Boolean) {
        on = value
        prefs(c).edit().putBoolean(KEY, value).apply()
    }
}

/**
 * "Keep the screen on with lyrics" (Settings > Playback, both looks): while the lyrics are open
 * the screen does not go dark, so the lines can be followed, for 10 minutes after the last touch
 * (no limit while charging). On by default. Read as state by the lyrics of both looks.
 */
object LyricsKeepAwakePref {
    private const val KEY = "lyrics_keep_screen_on"
    var on by androidx.compose.runtime.mutableStateOf(prefs(com.music.spotui.di.Graph.app).getBoolean(KEY, true))
        private set

    fun set(c: Context, value: Boolean) {
        on = value
        prefs(c).edit().putBoolean(KEY, value).apply()
    }
}

/**
 * "Picture-in-picture" (Settings > Display, both looks): leaving the app while a song plays opens
 * a small window with its cover, the line being sung and previous, play/pause and next buttons
 * ([com.music.spotui.ui.components.SongPip]). Off by default: asked for on Discord, and "keep it
 * optional" there too. A music video keeps its own window whatever this says.
 */
object SongPipPref {
    private const val KEY = "song_pip"
    var on by androidx.compose.runtime.mutableStateOf(prefs(com.music.spotui.di.Graph.app).getBoolean(KEY, false))
        private set

    fun set(c: Context, value: Boolean) {
        on = value
        prefs(c).edit().putBoolean(KEY, value).apply()
    }
}

/**
 * User-configurable 1–9 lyrics source priority order, per-source enable/disable toggles, and
 * whether word-by-word synced sources take precedence over higher-ranked line-synced sources.
 * Changing any setting clears [com.music.spotui.data.api.LyricsApi]'s cache so the next lookup
 * immediately honors the new tier list.
 */
object LyricsSourceOrderPref {
    private const val KEY_ORDER = "lyrics_source_order_v1"
    private const val KEY_DISABLED = "lyrics_source_disabled_v1"
    private const val KEY_WORD_PRIORITY = "lyrics_source_prioritize_word_sync_v1"

    val DEFAULT_ORDER: List<String> = listOf(
        "spotify",
        "amll",
        "betterlyrics",
        "lyricsplus",
        "lrcred",
        "kugou",
        "lrclib",
        "netease",
        "genius",
    )

    private fun appPrefs(): android.content.SharedPreferences? =
        runCatching { prefs(com.music.spotui.di.Graph.app) }.getOrNull()

    private fun normalizeOrder(raw: String?): List<String> {
        val parsed = raw.orEmpty()
            .split(',')
            .map { it.trim() }
            .filter { it in DEFAULT_ORDER }
            .distinct()
        return parsed + DEFAULT_ORDER.filter { it !in parsed }
    }

    private fun parseDisabled(raw: String?): Set<String> {
        val parsed = raw.orEmpty()
            .split(',')
            .map { it.trim() }
            .filter { it in DEFAULT_ORDER }
            .toSet()
        // Never allow all 9 sources to be disabled at once.
        return if (parsed.size >= DEFAULT_ORDER.size) emptySet() else parsed
    }

    var order by androidx.compose.runtime.mutableStateOf(
        normalizeOrder(appPrefs()?.getString(KEY_ORDER, null)),
    )
        private set

    var disabled by androidx.compose.runtime.mutableStateOf(
        parseDisabled(appPrefs()?.getString(KEY_DISABLED, null)),
    )
        private set

    var prioritizeWordSync by androidx.compose.runtime.mutableStateOf(
        appPrefs()?.getBoolean(KEY_WORD_PRIORITY, true) ?: true,
    )
        private set

    fun isEnabled(id: String): Boolean = id !in disabled

    fun enabledOrder(): List<String> = order.filter { it !in disabled }.ifEmpty { DEFAULT_ORDER }

    fun rankOf(id: String): Int = order.indexOf(id).let { if (it >= 0) it else DEFAULT_ORDER.size }

    fun move(c: Context, from: Int, to: Int) {
        val current = order
        if (from !in current.indices || to !in current.indices || from == to) return
        val next = current.toMutableList().apply { add(to, removeAt(from)) }
        order = next
        prefs(c).edit().putString(KEY_ORDER, next.joinToString(",")).apply()
        runCatching { com.music.spotui.data.api.LyricsApi.forgetAll() }
    }

    fun setEnabled(c: Context, id: String, on: Boolean) {
        if (id !in DEFAULT_ORDER) return
        val next = if (on) disabled - id else {
            val candidate = disabled + id
            if (candidate.size >= DEFAULT_ORDER.size) return
            candidate
        }
        disabled = next
        prefs(c).edit().putString(KEY_DISABLED, next.joinToString(",")).apply()
        runCatching { com.music.spotui.data.api.LyricsApi.forgetAll() }
    }

    fun setPrioritizeWordSync(c: Context, on: Boolean) {
        prioritizeWordSync = on
        prefs(c).edit().putBoolean(KEY_WORD_PRIORITY, on).apply()
        runCatching { com.music.spotui.data.api.LyricsApi.forgetAll() }
    }

    fun reset(c: Context) {
        order = DEFAULT_ORDER
        disabled = emptySet()
        prioritizeWordSync = true
        prefs(c).edit()
            .remove(KEY_ORDER)
            .remove(KEY_DISABLED)
            .putBoolean(KEY_WORD_PRIORITY, true)
            .apply()
        runCatching { com.music.spotui.data.api.LyricsApi.forgetAll() }
    }

    fun displayName(id: String): String = when (id) {
        "spotify" -> "Spotify"
        "amll" -> "AMLL TTML DB"
        "betterlyrics" -> "BetterLyrics"
        "lyricsplus" -> "LyricsPlus"
        "lrcred" -> "lrc.red"
        "kugou" -> "Kugou"
        "lrclib" -> "LRCLIB"
        "netease" -> "NetEase"
        "genius" -> "Genius"
        else -> id
    }

    fun summaryTopThree(): String = enabledOrder()
        .take(3)
        .mapIndexed { idx, id -> "${idx + 1}. ${displayName(id)}" }
        .joinToString(" · ")
}

/**
 * Appearance mode for the Immersive look:
 * - [SYSTEM] follows Android's system Light / Dark theme automatically.
 * - [LIGHT] forces crisp light surfaces across Immersive pages.
 * - [DARK] forces dark surfaces (or AMOLED Black when enabled).
 */
enum class ImmersiveThemeMode(val key: String) {
    SYSTEM("system"),
    LIGHT("light"),
    DARK("dark"),
    ;

    companion object {
        fun fromKey(raw: String?): ImmersiveThemeMode? = entries.firstOrNull { it.key == raw }
    }
}

/**
 * Theme preference for the Immersive look: supports automatic switching with Android's system
 * Light / Dark theme ([ImmersiveThemeMode.SYSTEM]), manual [ImmersiveThemeMode.LIGHT], or manual
 * [ImmersiveThemeMode.DARK].
 */
object ImmersiveLightModePref {
    private const val KEY = "immersive_light_mode"
    private const val KEY_MODE = "immersive_theme_mode"

    private fun readSystemDark(): Boolean = runCatching {
        (com.music.spotui.di.Graph.app.resources.configuration.uiMode and
            android.content.res.Configuration.UI_MODE_NIGHT_MASK) ==
            android.content.res.Configuration.UI_MODE_NIGHT_YES
    }.getOrDefault(true)

    private fun loadInitialMode(): ImmersiveThemeMode = runCatching {
        val sp = prefs(com.music.spotui.di.Graph.app)
        val saved = ImmersiveThemeMode.fromKey(sp.getString(KEY_MODE, null))
        saved ?: if (sp.getBoolean(KEY, false)) ImmersiveThemeMode.LIGHT else ImmersiveThemeMode.DARK
    }.getOrDefault(ImmersiveThemeMode.DARK)

    var mode by androidx.compose.runtime.mutableStateOf(loadInitialMode())
        private set

    var systemDark by androidx.compose.runtime.mutableStateOf(readSystemDark())
        private set

    /** True whenever Immersive should currently render its Light appearance. */
    val on: Boolean
        get() = when (mode) {
            ImmersiveThemeMode.LIGHT -> true
            ImmersiveThemeMode.DARK -> false
            ImmersiveThemeMode.SYSTEM -> !systemDark
        }

    fun setMode(c: Context, next: ImmersiveThemeMode) {
        mode = next
        prefs(c).edit()
            .putString(KEY_MODE, next.key)
            .putBoolean(KEY, next == ImmersiveThemeMode.LIGHT)
            .apply()
        if (next == ImmersiveThemeMode.LIGHT) {
            runCatching { app.myspoti.power.EnergySettings.setBlackBackground(false) }
        }
    }

    fun set(c: Context, value: Boolean) {
        setMode(c, if (value) ImmersiveThemeMode.LIGHT else ImmersiveThemeMode.DARK)
    }

    /** Called from [com.music.spotui.ui.theme.SpotuiTheme] so [ImmersiveThemeMode.SYSTEM] reacts live. */
    fun updateSystemDark(dark: Boolean) {
        if (systemDark != dark) {
            systemDark = dark
        }
    }
}



