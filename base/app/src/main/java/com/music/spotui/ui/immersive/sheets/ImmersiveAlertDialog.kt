package com.music.spotui.ui.immersive.sheets

import androidx.compose.foundation.border
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.music.spotui.ui.immersive.Immersive
import com.music.spotui.ui.immersive.shell.immersiveGlassSurface

/** The corners of an Immersive dialog. */
val ImmersiveDialogShape = RoundedCornerShape(28.dp)

/**
 * A Material alert on glass, the dialog of the Immersive look: the same title, text and buttons
 * as [AlertDialog], the container drawn with the shared `immersiveGlassSurface` (as the sheets)
 * instead of an opaque fill.
 */
@Composable
fun ImmersiveAlertDialog(
    onDismissRequest: () -> Unit,
    confirmButton: @Composable () -> Unit,
    dismissButton: (@Composable () -> Unit)? = null,
    icon: (@Composable () -> Unit)? = null,
    title: (@Composable () -> Unit)? = null,
    text: (@Composable () -> Unit)? = null,
) {
    val rimBrush = if (Immersive.isLight) {
        Brush.verticalGradient(
            0f to Color.White.copy(alpha = 0.72f),
            0.4f to Color.Black.copy(alpha = 0.08f),
            1f to Color.Black.copy(alpha = 0.12f),
        )
    } else {
        Brush.verticalGradient(
            0f to Color.White.copy(alpha = 0.26f),
            0.35f to Color.White.copy(alpha = 0.09f),
            1f to Color.White.copy(alpha = 0.14f),
        )
    }
    AlertDialog(
        onDismissRequest = onDismissRequest,
        confirmButton = confirmButton,
        modifier = Modifier
            .immersiveGlassSurface(ImmersiveDialogShape)
            .clip(ImmersiveDialogShape)
            .border(0.85.dp, rimBrush, ImmersiveDialogShape),
        dismissButton = dismissButton,
        icon = icon,
        title = title,
        text = text,
        shape = ImmersiveDialogShape,
        containerColor = Color.Transparent,
        titleContentColor = Immersive.Text,
        textContentColor = Immersive.TextSecondary,
        tonalElevation = 0.dp,
    )
}
