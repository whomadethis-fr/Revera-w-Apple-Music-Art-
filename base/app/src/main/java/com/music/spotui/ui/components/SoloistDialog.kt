package com.music.spotui.ui.components

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.music.spotui.soloist.SoloistDownload
import com.music.spotui.soloist.SoloistEngine
import com.music.spotui.soloist.SoloistRuntime
import kotlinx.coroutines.launch

/** Soloist setup: the listener's own key, the download from Spotify's CDN, start/stop, and its log. */
@Composable
fun SoloistDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var key by remember { mutableStateOf(SoloistRuntime.key(context)) }
    val state by SoloistEngine.state.collectAsState()
    val progress by SoloistDownload.progress.collectAsState()
    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(android.R.string.ok)) } },
        title = { Text("Soloist") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(
                    if (SoloistEngine.supported()) "Spotify's own player, with your Soloist key (Spotify for Developers, Premium)."
                    else "Soloist needs a 64-bit ARM phone.",
                )
                OutlinedTextField(
                    value = key, onValueChange = { key = it.trim() }, singleLine = true,
                    label = { Text("Soloist key") },
                )
                TextButton(onClick = { SoloistRuntime.setKey(context, key) }) { Text("Save key") }
                TextButton(onClick = { scope.launch { SoloistDownload.fetch(context, force = true) } }) {
                    Text(if (SoloistRuntime.isInstalled(context)) "Update Soloist" else "Download Soloist")
                }
                Text("Download: $progress")
                TextButton(onClick = { if (state.running) SoloistEngine.stop() else SoloistEngine.start(context) }) {
                    Text(if (state.running) "Stop" else "Start")
                }
                state.error?.let { Text("Error: $it") }
                state.account?.let { Text("Signed in as $it") }
                state.expiresInDays?.let { Text("Build expires in $it days") }
                val clipboard = androidx.compose.ui.platform.LocalClipboardManager.current
                TextButton(onClick = {
                    clipboard.setText(androidx.compose.ui.text.AnnotatedString(state.log.joinToString("\n")))
                }) { Text("Copy log (${state.log.size} lines)") }
                androidx.compose.foundation.text.selection.SelectionContainer {
                    Text(state.log.takeLast(60).joinToString("\n"), style = androidx.compose.material3.MaterialTheme.typography.bodySmall)
                }
            }
        },
    )
}
