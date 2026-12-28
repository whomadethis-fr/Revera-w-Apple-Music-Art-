/*
 * Adapted from BitChord (https://github.com/kushagrasinghx/BitChord), GPL-3.0-or-later,
 * app/src/main/java/com/music/bitchord/ui/screens/DetailScreen.kt (ArtistShelfGridPage, the
 * page's section headings) at edc1e6f. Modified for Myspoti / Revera.
 */
package com.music.spotui.ui.immersive.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Album
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavController
import app.myspoti.engine.R
import com.music.spotui.data.api.Response
import com.music.spotui.data.entity.AlbumsModel
import com.music.spotui.ui.immersive.Immersive
import com.music.spotui.ui.immersive.components.ImmersiveCover
import com.music.spotui.ui.immersive.components.ImmersiveShimmerBox
import com.music.spotui.ui.immersive.components.SectionHeader
import com.music.spotui.ui.immersive.components.immersiveClickable
import com.music.spotui.ui.immersive.shell.ImmersiveTopBar
import com.music.spotui.ui.immersive.shell.immersiveChromeScroll
import com.music.spotui.ui.immersive.shell.immersiveHazeSource
import com.music.spotui.ui.immersive.shell.immersiveLargeTitle
import com.music.spotui.ui.immersive.shell.immersiveTopContentPadding
import com.music.spotui.ui.navigation.albumRoute
import com.music.spotui.ui.viewmodel.ArtistViewModel

/**
 * All of an artist's releases in a 1:1 Apple Music 2-column album grid on phones (expanding
 * adaptively on tablets), with filter chips (Albums, Singles & EPs, Featured On) over the
 * latest release and releases grouped by kind, newest first.
 */
@Composable
fun ImmersiveArtistReleasesScreen(navController: NavController, artistName: String, artistId: String) {
    val artistViewModel: ArtistViewModel = viewModel()
    val overview by artistViewModel.overview.collectAsStateWithLifecycle()

    LaunchedEffect(artistName, artistId) { artistViewModel.loadArtistOverview(artistName, artistId) }

    val data = (overview as? Response.Success)?.data
    val releases = data?.popularReleases ?: emptyList()
    val featuredOn = data?.appearsOn ?: emptyList()
    // Releases grouped by kind. The catalogue names the kinds in capitals ("ALBUM", "SINGLE"…):
    // compared without case.
    val albums = releases.filter { it.type.lowercase() == "album" || it.type.lowercase() == "compilation" }
    val singles = releases.filter { it.type.lowercase() == "single" || it.type.lowercase() == "ep" }
    val untyped = releases.filter { it.type.lowercase() !in setOf("album", "compilation", "single", "ep") }
    val latest = releases.maxByOrNull { it.time }
    var filter by rememberSaveable { mutableStateOf("") } // "" | "albums" | "singles" | "featured"
    val listState = rememberLazyListState()
    val releasesTitle = stringResource(R.string.releases_title)
    val columns = com.music.spotui.ui.components.windowSize().columns(2, 180.dp)

    fun openAlbum(album: AlbumsModel) {
        navController.navigate(albumRoute(album.name, album.artists.ifBlank { artistName }, album.spotifyId))
    }

    Box(Modifier.fillMaxSize().background(Immersive.PageFill)) {
        LazyColumn(
            state = listState,
            flingBehavior = com.music.spotui.ui.immersive.motion.rememberKineticFlingBehavior(),
            contentPadding = PaddingValues(top = immersiveTopContentPadding(), bottom = Immersive.BottomChrome),
            modifier = Modifier.fillMaxSize().immersiveHazeSource().immersiveChromeScroll(),
        ) {
            immersiveLargeTitle(title = releasesTitle, subtitle = data?.name?.ifBlank { artistName } ?: artistName)
            item(key = "chips") {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = Immersive.Gutter)
                        .padding(top = 4.dp, bottom = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    ReleaseFilterChip(stringResource(R.string.artist_releases_albums), filter == "albums") {
                        filter = if (filter == "albums") "" else "albums"
                    }
                    ReleaseFilterChip(stringResource(R.string.artist_releases_singles), filter == "singles") {
                        filter = if (filter == "singles") "" else "singles"
                    }
                    if (featuredOn.isNotEmpty()) {
                        ReleaseFilterChip(stringResource(R.string.immersive_detail_featured_on), filter == "featured") {
                            filter = if (filter == "featured") "" else "featured"
                        }
                    }
                }
            }
            if (overview is Response.Loading) {
                items(3, key = { "skeleton:release-row:$it" }) {
                    ReleaseGridSkeletonRow(columns)
                }
            }
            when (filter) {
                "albums" -> releaseGrid("albums", albums, columns, ::openAlbum)
                "singles" -> releaseGrid("singles", singles, columns, ::openAlbum)
                "featured" -> releaseGrid("featured", featuredOn, columns, ::openAlbum)
                else -> {
                    latest?.let {
                        item(key = "latest-header") { SectionHeader(stringResource(R.string.latest_release_title)) }
                        releaseGrid("latest", listOf(it), columns, ::openAlbum)
                    }
                    if (albums.isNotEmpty()) {
                        item(key = "albums-header") { SectionHeader(stringResource(R.string.artist_releases_albums)) }
                        releaseGrid("all-albums", albums, columns, ::openAlbum)
                    }
                    if (singles.isNotEmpty()) {
                        item(key = "singles-header") { SectionHeader(stringResource(R.string.artist_releases_singles)) }
                        releaseGrid("all-singles", singles, columns, ::openAlbum)
                    }
                    if (untyped.isNotEmpty()) {
                        if (albums.isEmpty() && singles.isEmpty()) {
                            item(key = "untyped-header") { SectionHeader(stringResource(R.string.popular_releases_section_title)) }
                        }
                        releaseGrid("untyped", untyped, columns, ::openAlbum)
                    }
                }
            }
        }
        ImmersiveTopBar(
            title = releasesTitle,
            listState = listState,
            onBack = { navController.navigateUp() },
        )
    }
}

/** 2-column Apple Music album grid rows (adaptive on wide screens) inside the releases LazyColumn. */
private fun LazyListScope.releaseGrid(
    sectionKey: String,
    releases: List<AlbumsModel>,
    columns: Int,
    onOpen: (AlbumsModel) -> Unit,
) {
    val rows = releases.chunked(columns)
    items(
        items = rows,
        key = { row -> "$sectionKey:${row.joinToString("|") { it.spotifyId.ifBlank { it.name } }}" },
    ) { row ->
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = Immersive.Gutter)
                .padding(bottom = 20.dp),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            row.forEach { album ->
                ReleaseGridCard(
                    album = album,
                    onClick = { onOpen(album) },
                    modifier = Modifier.weight(1f),
                )
            }
            repeat(columns - row.size) {
                Spacer(Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun ReleaseGridCard(
    album: AlbumsModel,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.immersiveClickable(onClick = onClick),
    ) {
        ImmersiveCover(
            url = album.coverUri,
            modifier = Modifier.fillMaxWidth().aspectRatio(1f),
            shape = Immersive.CoverMedium,
            placeholderIcon = Icons.Rounded.Album,
            decodeSize = 180.dp,
        )
        Spacer(Modifier.height(8.dp))
        Text(
            text = album.name,
            style = Immersive.Subhead.copy(
                fontSize = 15.sp,
                lineHeight = 19.sp,
                color = Immersive.Text,
                fontWeight = FontWeight.Medium,
            ),
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        val detail = releaseDetail(album).ifBlank { album.artists }
        if (detail.isNotBlank()) {
            Spacer(Modifier.height(2.dp))
            Text(
                text = detail,
                style = Immersive.Caption.copy(fontSize = 13.sp, lineHeight = 17.sp),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun ReleaseGridSkeletonRow(columns: Int) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = Immersive.Gutter)
            .padding(bottom = 20.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        repeat(columns) {
            Column(Modifier.weight(1f)) {
                ImmersiveShimmerBox(Modifier.fillMaxWidth().aspectRatio(1f), Immersive.CoverMedium)
                Spacer(Modifier.height(8.dp))
                ImmersiveShimmerBox(Modifier.fillMaxWidth(0.75f).height(14.dp), Immersive.CoverSmall)
                Spacer(Modifier.height(6.dp))
                ImmersiveShimmerBox(Modifier.fillMaxWidth(0.45f).height(12.dp), Immersive.CoverSmall)
            }
        }
    }
}

/** A filter pill: the accent when it is on, the raised grey when it is not. */
@Composable
private fun ReleaseFilterChip(label: String, selected: Boolean, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .immersiveClickable(onClick = onClick)
            .clip(CircleShape)
            .background(if (selected) Immersive.Accent else Immersive.Raised)
            .padding(horizontal = 14.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            style = Immersive.Subhead.copy(
                color = if (selected) androidx.compose.ui.graphics.Color.White else Immersive.Text,
                fontWeight = FontWeight.SemiBold,
            ),
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
