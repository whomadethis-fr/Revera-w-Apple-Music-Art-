package com.music.spotui.data.local

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.myspoti.engine.R
import java.text.Collator

/** How the songs of Local Files are ordered (list and play queue alike). */
enum class LocalSort(val id: String, val label: Int) {
    TITLE("title", R.string.track_sort_title),
    ARTIST("artist", R.string.track_sort_artist),
    ALBUM("album", R.string.track_sort_album),
    DURATION("duration", R.string.track_sort_duration),
    FOLDER("folder", R.string.local_files_sort_folder);

    /** [tracks] in this order: accents and case ignored, songs without the sorted tag last. */
    fun apply(tracks: List<LocalTrack>): List<LocalTrack> {
        // One collator per call: they are not thread-safe, and sorting runs only when the order changes.
        val text = Collator.getInstance().apply { strength = Collator.PRIMARY }
        fun cmp(a: String, b: String): Int = when {
            a.isBlank() && b.isBlank() -> 0
            a.isBlank() -> 1
            b.isBlank() -> -1
            else -> text.compare(a, b)
        }
        return when (this) {
            TITLE -> tracks.sortedWith { a, b -> cmp(a.title, b.title) }
            ARTIST -> tracks.sortedWith { a, b ->
                cmp(a.artist, b.artist).takeIf { it != 0 } ?: cmp(a.album, b.album).takeIf { it != 0 }
                    ?: a.trackNo.compareTo(b.trackNo).takeIf { it != 0 } ?: cmp(a.title, b.title)
            }
            ALBUM -> tracks.sortedWith { a, b ->
                cmp(a.album, b.album).takeIf { it != 0 } ?: a.trackNo.compareTo(b.trackNo).takeIf { it != 0 }
                    ?: cmp(a.title, b.title)
            }
            DURATION -> tracks.sortedWith { a, b -> a.durationMs.compareTo(b.durationMs).takeIf { it != 0 } ?: cmp(a.title, b.title) }
            FOLDER -> tracks.sortedWith { a, b -> cmp(a.folder, b.folder).takeIf { it != 0 } ?: cmp(a.title, b.title) }
        }
    }

    companion object {
        fun of(id: String?): LocalSort = entries.firstOrNull { it.id == id } ?: TITLE
    }
}

/** The chosen order of Local Files, kept across launches (Title until the user picks another). */
object LocalSortPref {
    private const val PREF = "library_prefs"
    private const val KEY = "local_files_sort"

    var sort by mutableStateOf(
        LocalSort.of(com.music.spotui.di.Graph.app.getSharedPreferences(PREF, Context.MODE_PRIVATE).getString(KEY, null)),
    )
        private set

    fun set(context: Context, value: LocalSort) {
        sort = value
        context.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit().putString(KEY, value.id).apply()
    }
}
