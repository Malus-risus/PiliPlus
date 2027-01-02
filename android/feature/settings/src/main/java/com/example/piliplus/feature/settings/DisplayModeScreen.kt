package com.example.piliplus.feature.settings

import android.view.Window
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle

internal data class ScreenMode(val id: Int, val width: Int, val height: Int, val hz: Float) {
    val storageValue: String = "#$id ${width}x$height @ ${hz.toInt()}Hz"

    fun label(activeId: Int): String = when {
        id == 0 -> "自动"
        id == activeId -> "$storageValue  [系统]"
        else -> storageValue
    }

    companion object {
        val Auto = ScreenMode(0, 0, 0, 0f)
    }
}

internal data class DisplayModeState(
    val modes: List<ScreenMode> = emptyList(),
    val preferred: ScreenMode = ScreenMode.Auto,
    val activeId: Int = 0,
)

internal fun List<ScreenMode>.restoreMode(value: String): ScreenMode =
    firstOrNull { it.storageValue == value } ?: ScreenMode.Auto

internal fun Window.screenModes(): List<ScreenMode> = listOf(ScreenMode.Auto) +
    decorView.display.supportedModes
        .filter { it.modeId != 0 }
        .distinctBy { Triple(it.physicalWidth, it.physicalHeight, it.refreshRate.toInt()) }
        .map { ScreenMode(it.modeId, it.physicalWidth, it.physicalHeight, it.refreshRate) }

internal fun Window.requestMode(mode: ScreenMode) {
    attributes = attributes.apply { preferredDisplayModeId = mode.id }
}

internal fun Window.displayState(modes: List<ScreenMode>): DisplayModeState {
    val active = decorView.display.mode
    val activeId = modes.firstOrNull {
        it.id != 0 && it.width == active.physicalWidth && it.height == active.physicalHeight && it.hz.toInt() == active.refreshRate.toInt()
    }?.id ?: active.modeId
    return DisplayModeState(
        modes,
        modes.firstOrNull { it.id == attributes.preferredDisplayModeId } ?: ScreenMode.Auto,
        activeId,
    )
}

/** Call after the activity window is attached and initial preferences are available. */
fun restoreDisplayMode(window: Window, saved: String) {
    window.requestMode(window.screenModes().restoreMode(saved))
}

@Composable
internal fun DisplayModeScreen(model: SettingsViewModel, onBack: () -> Unit, modifier: Modifier = Modifier) {
    val window = LocalActivity.current?.window
    val state by model.state.collectAsStateWithLifecycle()
    val display = state.display
    LaunchedEffect(window) { if (window != null) model.selectDisplayMode(window) }
    Scaffold(modifier = modifier, topBar = { SettingsAppBar("屏幕帧率设置", onBack) }) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            Text("没有生效？重启app试试", Modifier.padding(start = 25.dp, top = 10.dp, bottom = 5.dp),
                color = MaterialTheme.colorScheme.outline, style = MaterialTheme.typography.bodyMedium)
            LazyColumn(Modifier.fillMaxWidth().navigationBarsPadding().selectableGroup()) {
                items(display.modes, key = { it.id }) { mode ->
                    val checked = mode == display.preferred
                    ListItem(
                        headlineContent = { Text(mode.label(display.activeId)) },
                        leadingContent = { RadioButton(selected = checked, onClick = null) },
                        modifier = Modifier.selectable(checked, role = Role.RadioButton) {
                            if (window != null && !checked) model.selectDisplayMode(window, mode)
                        },
                    )
                }
            }
        }
    }
}

