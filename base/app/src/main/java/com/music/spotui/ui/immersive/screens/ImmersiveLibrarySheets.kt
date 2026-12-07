/*
 * Adapted from BitChord (https://github.com/kushagrasinghx/BitChord), GPL-3.0-or-later,
 * app/src/main/java/com/music/bitchord/ui/screens/LibraryPhoneParts.kt at edc1e6f.
 * The sheets' rows and actions are those of Myspoti's Classic Library screen. Modified for Myspoti, 2026-10.
 */
package com.music.spotui.ui.immersive.screens

import com.music.spotui.ui.immersive.sheets.ImmersiveGlassSheet
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.navigation.NavController
import androidx.compose.material.icons.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.sp
import com.music.spotui.ui.immersive.sheets.ImmersivePopoverMenu
import com.music.spotui.ui.immersive.sheets.ImmersivePopoverRow
import com.music.spotui.ui.immersive.sheets.ImmersivePopoverSeparator
import com.music.spotui.ui.immersive.sheets.LocalImmersivePopoverLight
import com.music.spotui.ui.immersive.sheets.LocalPopoverDismiss
import app.myspoti.engine.R
import com.music.spotui.data.api.ProfileCache
import com.music.spotui.data.entity.AccountModel
import com.music.spotui.data.local.LibraryOrder
import com.music.spotui.di.Graph
import com.music.spotui.ui.immersive.Immersive
import com.music.spotui.ui.navigation.Routes
import com.music.spotui.ui.navigation.profileRoute
import com.music.spotui.ui.screens.AccountBrowser

/** The label of a library sort order. */
internal fun libraryOrderLabel(sort: LibraryOrder.Sort): Int = when (sort) {
    LibraryOrder.Sort.CUSTOM -> R.string.your_library_sort_order_custom
    LibraryOrder.Sort.RECENTS -> R.string.library_sort_recents
    LibraryOrder.Sort.RECENTLY_ADDED -> R.string.library_sort_recently_added
    LibraryOrder.Sort.ALPHABETICAL -> R.string.your_library_sort_order_alphabetical
    LibraryOrder.Sort.CREATOR -> R.string.your_library_sort_order_creator
}

/** "Sort by": custom order (moved by hand), recents, alphabetical or by creator, and a reset. */
@Composable
internal fun ImmersiveLibrarySortSheet(onDismiss: () -> Unit) {
    ImmersivePopoverMenu(onDismiss = onDismiss, anchorTop = true) {
        val closePopover = LocalPopoverDismiss.current
        val headerColor = if (LocalImmersivePopoverLight.current) Color(0xFF111114).copy(alpha = 0.56f) else Color.White.copy(alpha = 0.56f)
        Text(
            text = stringResource(R.string.filter_and_sort_sort_section_title),
            style = Immersive.Caption.copy(color = headerColor),
            modifier = Modifier.padding(horizontal = 22.dp, vertical = 8.dp),
        )
        for (sort in LibraryOrder.Sort.entries) {
            val selected = LibraryOrder.sort == sort
            ImmersivePopoverRow(
                icon = if (selected) Icons.Rounded.Check else null,
                label = stringResource(libraryOrderLabel(sort)),
                tint = if (selected) Immersive.Accent else null,
            ) {
                LibraryOrder.choose(sort)
                closePopover(onDismiss)
            }
        }
        ImmersivePopoverSeparator()
        ImmersivePopoverRow(
            icon = Icons.Rounded.RestartAlt,
            label = stringResource(R.string.immersive_screens_reset_order),
            subtitle = stringResource(R.string.library_reorder_hint),
        ) {
            LibraryOrder.reset()
            closePopover(onDismiss)
        }
    }
}

/** The account behind the avatar: who is signed in, the profile, settings and the account page. */
@Composable
internal fun ImmersiveAccountSheet(
    account: AccountModel,
    navController: NavController,
    onDismiss: () -> Unit,
) {
    ImmersivePopoverMenu(onDismiss = onDismiss, coverUrl = account.imageUrl, anchorTop = true) {
        val closePopover = LocalPopoverDismiss.current
        val primaryInk = if (LocalImmersivePopoverLight.current) Color(0xFF111114) else Color.White
        val secondaryInk = primaryInk.copy(alpha = 0.62f)
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth().padding(16.dp, 10.dp, 16.dp, 6.dp),
        ) {
            AvatarDisc(
                url = account.imageUrl,
                initial = account.name.trim().firstOrNull()?.uppercase() ?: "•",
                contentDescription = stringResource(R.string.account_title),
                onClick = null,
                size = 44.dp,
            )
            Column(Modifier.padding(start = 12.dp)) {
                Text(
                    text = account.name.ifBlank { stringResource(R.string.immersive_screens_account) },
                    style = Immersive.Headline.copy(fontSize = 16.sp, color = primaryInk),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (account.email.isNotBlank()) {
                    Text(account.email, style = Immersive.Caption.copy(color = secondaryInk), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                if (account.plan.isNotBlank()) {
                    Text(account.plan, style = Immersive.Caption.copy(color = Immersive.Accent))
                }
            }
        }
        ImmersivePopoverSeparator()
        ProfileCache.id?.let { myId ->
            ImmersivePopoverRow(Icons.Rounded.Person, stringResource(R.string.view_profile)) {
                closePopover {
                    onDismiss()
                    navController.navigate(profileRoute(myId, account.name))
                }
            }
        }
        ImmersivePopoverRow(Icons.Rounded.Settings, stringResource(R.string.settings_title)) {
            closePopover {
                onDismiss()
                navController.navigate(Routes.Settings.route)
            }
        }
        ImmersivePopoverRow(Icons.Rounded.OpenInNew, stringResource(R.string.immersive_screens_account_page)) {
            closePopover {
                onDismiss()
                AccountBrowser.open(Graph.app, AccountBrowser.ACCOUNT_URL)
            }
        }
    }
}

