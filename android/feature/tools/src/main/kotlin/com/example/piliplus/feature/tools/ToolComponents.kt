package com.example.piliplus.feature.tools

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.flow.Flow

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ToolBar(onBack: (() -> Unit)?, title: @Composable () -> Unit, actions: @Composable RowScope.() -> Unit = {}) {
    val dispatcher = LocalOnBackPressedDispatcherOwner.current?.onBackPressedDispatcher
    TopAppBar(
        title = title,
        navigationIcon = {
            IconButton(onClick = { if (onBack != null) onBack() else dispatcher?.onBackPressed() }) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, "返回")
            }
        },
        actions = { actions(); Spacer(Modifier.width(6.dp)) },
    )
}

@Composable
internal fun ToolError(message: String = "没有数据", button: String = "点击重试", retry: (() -> Unit)? = null) {
    Column(Modifier.fillMaxWidth().padding(vertical = 40.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Image(painterResource(R.drawable.tools_http_error), null, Modifier.height(200.dp))
        Spacer(Modifier.height(30.dp))
        SelectionContainer {
            Text(message, Modifier.padding(horizontal = 16.dp, vertical = 5.dp), textAlign = TextAlign.Center,
                style = MaterialTheme.typography.titleSmall)
        }
        if (retry != null) FilledTonalButton(onClick = retry, colors = ButtonDefaults.filledTonalButtonColors(
            containerColor = MaterialTheme.colorScheme.primary.copy(alpha = 20 / 255f),
            contentColor = MaterialTheme.colorScheme.primary,
        )) { Text(button) }
    }
}

@Composable
internal fun <T> ToolEvents(events: Flow<T>, handle: (T) -> Unit) {
    val owner = LocalLifecycleOwner.current
    val current by rememberUpdatedState(handle)
    LaunchedEffect(owner, events) {
        owner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) { events.collect { current(it) } }
    }
}

internal fun Context.notice(text: String) = Toast.makeText(this, text, Toast.LENGTH_SHORT).show()

internal fun Context.copyToolText(text: String, toast: Boolean = true): Boolean = try {
    requireNotNull(getSystemService(ClipboardManager::class.java)).setPrimaryClip(ClipData.newPlainText("PiliPlus", text))
    if (toast) notice("已复制")
    true
} catch (_: RuntimeException) {
    notice("复制失败")
    false
}
