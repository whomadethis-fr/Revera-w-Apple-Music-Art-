/*
 * Adapted from BitChord (https://github.com/kushagrasinghx/BitChord), GPL-3.0-or-later,
 * sharedUi/src/jvmSharedMain/kotlin/com/music/bitchord/ui/components/SearchField.kt at edc1e6f. Modified for Myspoti, 2026-10.
 */
package com.music.spotui.ui.immersive.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.myspoti.engine.R
import com.music.spotui.ui.immersive.Immersive

/**
 * The search field of the Immersive look: a [Immersive.Raised] capsule with a magnifier that
 * doubles as the submit button, a hint that gives way to the typed text, and a clear button once
 * there is something to clear. Stateless: keep [query] in the caller (the Search view model).
 *
 * When [selectAllToken] increments while [query] is populated (e.g. re-tapping the Search tab),
 * the field focuses, selects the entire query (`0..query.length`), and opens the keyboard without
 * wiping the current results until the user types or clears.
 */
@Composable
fun ImmersiveSearchField(
    query: String,
    onQueryChange: (String) -> Unit,
    onSubmit: () -> Unit,
    modifier: Modifier = Modifier,
    focusRequester: FocusRequester = remember { FocusRequester() },
    placeholder: String = stringResource(R.string.immersive_shell_search_hint),
    selectAllToken: Int = 0,
) {
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    var tfv by remember { mutableStateOf(TextFieldValue(query, TextRange(query.length))) }
    if (tfv.text != query) {
        tfv = TextFieldValue(query, TextRange(query.length))
    }
    LaunchedEffect(selectAllToken) {
        if (selectAllToken > 0) {
            if (query.isNotEmpty()) {
                tfv = TextFieldValue(text = query, selection = TextRange(0, query.length))
            }
            runCatching { focusRequester.requestFocus() }
            keyboardController?.show()
        }
    }
    // Both ways of saying "search this" do the same two things, so they are written once here.
    val submit = {
        onSubmit()
        focusManager.clearFocus()
    }
    Row(
        modifier = modifier
            .fillMaxWidth()
            // Fixed height prevents the row from growing when text is entered.
            .height(46.dp)
            .background(Immersive.Raised, Immersive.Button)
            // Asymmetric: the magnifier is a button and wants a real touch target, so it is given
            // the room by pulling the field's own start padding in.
            .padding(start = 8.dp, end = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            Icons.Rounded.Search,
            contentDescription = stringResource(R.string.immersive_shell_search_hint),
            tint = Immersive.TextSecondary,
            modifier = Modifier
                .size(32.dp)
                .clip(CircleShape)
                .clickable(enabled = query.isNotBlank(), role = Role.Button, onClick = submit)
                .padding(6.dp),
        )
        Spacer(Modifier.width(4.dp))
        Box(Modifier.weight(1f)) {
            if (query.isEmpty()) {
                Text(
                    text = placeholder,
                    style = Immersive.Body.copy(color = Immersive.TextSecondary),
                    // A narrow field must cut the hint short, not wrap it out of the capsule.
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            BasicTextField(
                value = tfv,
                onValueChange = { updated ->
                    tfv = updated
                    if (updated.text != query) onQueryChange(updated.text)
                },
                singleLine = true,
                textStyle = Immersive.Body,
                cursorBrush = SolidColor(Immersive.Accent),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { submit() }),
                modifier = Modifier
                    .fillMaxWidth()
                    .focusRequester(focusRequester),
            )
        }
        // Emptying the field is also how the recent searches are got back to: one tap.
        if (query.isNotEmpty()) {
            Box(
                modifier = Modifier
                    .size(28.dp)
                    .clip(CircleShape)
                    .clickable(role = Role.Button) {
                        tfv = TextFieldValue("")
                        onQueryChange("")
                        // Clearing is an edit, not a dismissal: leave the user ready to type (if the
                        // field is still there: a detached requester throws, see SearchClearButton).
                        runCatching { focusRequester.requestFocus() }
                        keyboardController?.show()
                    },
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    Icons.Rounded.Close,
                    contentDescription = stringResource(R.string.immersive_shell_search_clear),
                    tint = Immersive.TextSecondary,
                    modifier = Modifier.size(18.dp),
                )
            }
        }
    }
}
