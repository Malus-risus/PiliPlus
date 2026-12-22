package com.example.piliplus.core.designsystem

import android.view.Window
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.AlertDialogDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.compose.material3.AlertDialog as MaterialAlertDialog
import androidx.compose.ui.window.Dialog as ComposeDialog

/** Preserve stock Dialog content and parameters while keeping root feedback above its window. */
@Composable
fun Dialog(
    onDismissRequest: () -> Unit,
    properties: DialogProperties = DialogProperties(),
    content: @Composable () -> Unit,
) {
    val registry = LocalRootFeedbackRegistry.current
    val capture = remember { NativeDialogCapture() }
    ComposeDialog(onDismissRequest = onDismissRequest, properties = properties) {
        val window = checkNotNull((LocalView.current.parent as? DialogWindowProvider)?.window)
        capture.window = window
        content()
        if (registry != null) RootLoadingBackHandler(registry.state, window)
    }
    NativeDialogLifecycle(capture, registry)
}

/** The mandatory confirmButton slot captures the native window without adding layout nodes. */
@Composable
fun AlertDialog(
    onDismissRequest: () -> Unit,
    confirmButton: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    dismissButton: (@Composable () -> Unit)? = null,
    icon: (@Composable () -> Unit)? = null,
    title: (@Composable () -> Unit)? = null,
    text: (@Composable () -> Unit)? = null,
    shape: Shape = AlertDialogDefaults.shape,
    containerColor: Color = PiliPlusTheme.surfaces.dialogBackgroundColor,
    iconContentColor: Color = AlertDialogDefaults.iconContentColor,
    titleContentColor: Color = AlertDialogDefaults.titleContentColor,
    textContentColor: Color = AlertDialogDefaults.textContentColor,
    tonalElevation: Dp = AlertDialogDefaults.TonalElevation,
    properties: DialogProperties = DialogProperties(),
) {
    val registry = LocalRootFeedbackRegistry.current
    val capture = remember { NativeDialogCapture() }
    MaterialAlertDialog(
        onDismissRequest = onDismissRequest,
        confirmButton = {
            val window = checkNotNull((LocalView.current.parent as? DialogWindowProvider)?.window)
            capture.window = window
            confirmButton()
            if (registry != null) RootLoadingBackHandler(registry.state, window)
        },
        modifier = modifier.widthIn(min = 280.dp, max = 420.dp),
        dismissButton = dismissButton,
        icon = icon,
        title = if (title == null) null else {
            {
                ProvideTextStyle(MaterialTheme.typography.titleLarge.copy(fontSize = 18.sp)) {
                    title()
                }
            }
        },
        text = text,
        shape = shape,
        containerColor = containerColor,
        iconContentColor = iconContentColor,
        titleContentColor = titleContentColor,
        textContentColor = textContentColor,
        tonalElevation = tonalElevation,
        properties = properties,
    )
    NativeDialogLifecycle(capture, registry)
}

private class NativeDialogCapture {
    var window by mutableStateOf<Window?>(null)
    var announcedWindow: Window? = null
}

@Composable
private fun NativeDialogLifecycle(
    capture: NativeDialogCapture,
    registry: RootFeedbackWindowRegistry?,
) {
    if (registry == null) return
    val window = capture.window
    DisposableEffect(capture, registry) {
        onDispose {
            capture.announcedWindow?.let(registry::nativeDialogDisposed)
            capture.announcedWindow = null
        }
    }
    SideEffect {
        if (window != null && capture.announcedWindow !== window) {
            capture.announcedWindow?.let(registry::nativeDialogDisposed)
            capture.announcedWindow = window
            // Outer effects run after stock Dialog's show RememberObserver.
            registry.nativeDialogShown(window)
        }
    }
}
