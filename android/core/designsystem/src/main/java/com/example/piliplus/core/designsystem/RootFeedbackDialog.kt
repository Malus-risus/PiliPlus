package com.example.piliplus.core.designsystem

import android.view.View
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.AlertDialogDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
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
    ComposeDialog(onDismissRequest = onDismissRequest, properties = properties) {
        content()
        if (registry != null) BindNativeDialog(registry)
    }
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
    MaterialAlertDialog(
        onDismissRequest = onDismissRequest,
        confirmButton = {
            confirmButton()
            if (registry != null) BindNativeDialog(registry)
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
}

/** ModalBottomSheet can host its content in a separate Android window. */
@Composable
fun BindModalSheetFeedback() {
    val registry = LocalRootFeedbackRegistry.current ?: return
    val window = (LocalView.current.parent as? DialogWindowProvider)?.window ?: return
    BindNativeDialog(registry, window)
}

@Composable
private fun BindNativeDialog(
    registry: RootFeedbackWindowRegistry,
    window: android.view.Window = checkNotNull((LocalView.current.parent as? DialogWindowProvider)?.window),
) {
    val view = LocalView.current
    RootLoadingBackHandler(registry.state, window)
    DisposableEffect(view, window, registry) {
        // The dialog's ViewRoot must finish attaching before the overlay can move above it.
        val announce = Runnable { if (view.isAttachedToWindow) registry.nativeDialogShown(window) }
        val attachment = object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(view: View) {
                view.post(announce)
            }

            override fun onViewDetachedFromWindow(view: View) {
                view.removeCallbacks(announce)
                registry.nativeDialogDisposed(window)
            }
        }
        view.addOnAttachStateChangeListener(attachment)
        if (view.isAttachedToWindow) view.post(announce)
        onDispose {
            view.removeOnAttachStateChangeListener(attachment)
            view.removeCallbacks(announce)
            registry.nativeDialogDisposed(window)
        }
    }
}
