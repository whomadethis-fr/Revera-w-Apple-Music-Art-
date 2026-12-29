package com.music.spotui.ui.components

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.SheetState
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.music.spotui.ui.immersive.sheets.ImmersivePopoverMenu
import com.music.spotui.ui.immersive.sheets.LocalInPopover
import com.music.spotui.ui.navigation.isImmersive

/**
 * A three-dot menu: in the Immersive look the floating glass popover of the player's own menu,
 * in Classic the bottom sheet as before. [anchorTop] for a button in a page's top bar.
 * Put the rows in a [MenuColumn]: the popover scrolls by itself.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LookMenu(
    onDismissRequest: () -> Unit,
    containerColor: Color,
    coverUrl: String? = null,
    anchorTop: Boolean = false,
    anchorBounds: androidx.compose.ui.geometry.Rect? = null,
    sheetState: SheetState = rememberModalBottomSheetState(),
    content: @Composable ColumnScope.() -> Unit,
) {
    if (isImmersive()) ImmersivePopoverMenu(onDismiss = onDismissRequest, coverUrl = coverUrl, anchorTop = anchorTop, anchorBounds = anchorBounds, content = content)
    else LookSheet(onDismissRequest = onDismissRequest, sheetState = sheetState, containerColor = containerColor, content = content)
}

/**
 * The rows of a [LookMenu]. A second vertical scroll inside the popover's own would crash
 * (unbounded height), so [scroll] and the sheet's bottom insets apply to the sheet only.
 */
@Composable
fun MenuColumn(scroll: Boolean = false, content: @Composable ColumnScope.() -> Unit) {
    if (LocalInPopover.current) Column(content = content)
    else Column(
        Modifier.navigationBarsPadding()
            .then(if (scroll) Modifier.verticalScroll(rememberScrollState()) else Modifier)
            .padding(bottom = 12.dp),
        content = content,
    )
}
