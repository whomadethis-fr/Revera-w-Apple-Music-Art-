package com.music.spotui.ui.components

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import app.myspoti.engine.R
import com.music.spotui.data.api.LyricsApi
import com.music.spotui.data.api.SpicyLyrics
import com.music.spotui.data.preferences.SpicyLyricsPref
import com.music.spotui.ui.immersive.sheets.ImmersiveAlertDialog

/** Where the listener pastes their own Spicy Lyrics publishable key (empty: Spicy Lyrics off). */
@Composable
fun SpicyKeyDialog(immersive: Boolean, onDismiss: () -> Unit) {
    val context = LocalContext.current
    var key by remember { mutableStateOf(SpicyLyricsPref.key) }
    val ok = key.isBlank() || SpicyLyrics.usableKey(key)
    val confirm: @Composable () -> Unit = {
        TextButton(enabled = ok, onClick = {
            SpicyLyricsPref.set(context, key)
            LyricsApi.forgetAll()
            onDismiss()
        }) { Text(stringResource(android.R.string.ok)) }
    }
    val cancel: @Composable () -> Unit = { TextButton(onClick = onDismiss) { Text(stringResource(android.R.string.cancel)) } }
    val title: @Composable () -> Unit = { Text(stringResource(R.string.spicy_title)) }
    val body: @Composable () -> Unit = {
        Column {
            Text(stringResource(R.string.spicy_help))
            OutlinedTextField(
                value = key, onValueChange = { key = it.trim() }, singleLine = true, isError = !ok,
                label = { Text(stringResource(R.string.spicy_key_label)) },
            )
        }
    }
    if (immersive) ImmersiveAlertDialog(onDismiss, confirm, cancel, title = title, text = body)
    else AlertDialog(onDismissRequest = onDismiss, confirmButton = confirm, dismissButton = cancel, title = title, text = body)
}
