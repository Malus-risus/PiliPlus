package com.example.piliplus.feature.tools

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ViewColumn
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.piliplus.core.data.AppPreferences
import com.example.piliplus.core.data.SettingsRepository
import com.example.piliplus.core.designsystem.Dialog
import java.util.Locale
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonPrimitive

private const val RATIO_KEY = "dynamicDetailRatioV2"

private class DetailRatioViewModel : ViewModel() {
    fun save(settings: SettingsRepository, generation: Long, percent: Int, done: (Boolean) -> Unit) {
        viewModelScope.launch {
            try {
                // Leaving the detail page must not cancel a completed drag.
                withContext(NonCancellable) {
                    settings.setAll(mapOf(RATIO_KEY to JsonPrimitive(percent / 100.0)), generation = generation)
                }
                done(true)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                done(false)
            }
        }
    }
}

class DetailRatio internal constructor(
    val value: Float,
    internal val generation: Long,
    internal val onChange: (Float) -> Unit,
    internal val onFinish: () -> Unit,
)

@Composable
fun rememberDetailRatio(settings: SettingsRepository?, fallback: AppPreferences? = null): DetailRatio {
    val saved = settings?.preferences?.collectAsStateWithLifecycle()?.value ?: fallback
    val generation = settings?.settingsGeneration?.collectAsStateWithLifecycle()?.value ?: 0L
    val model = viewModel<DetailRatioViewModel> { DetailRatioViewModel() }
    val context = LocalContext.current.applicationContext
    var draft by remember(settings, generation) { mutableStateOf<Int?>(null) }
    val value = draft?.div(100f) ?: (saved?.double(RATIO_KEY, .6) ?: .6).coerceIn(.1, .9).toFloat()
    return DetailRatio(value, generation, { draft = (it * 100).roundToInt().coerceIn(10, 90) }) {
        val percent = draft
        if (settings != null && percent != null) {
            model.save(settings, generation, percent) { success ->
                if (draft == percent) draft = null
                if (!success) context.notice("保存失败")
            }
        }
    }
}

@Composable
fun DetailRatioButton(ratio: DetailRatio) {
    var visible by remember(ratio.generation) { mutableStateOf(false) }
    IconButton(onClick = { visible = true }) {
        Icon(Icons.Outlined.ViewColumn, "页面比例调节", Modifier.size(19.dp))
    }
    if (visible) Dialog(onDismissRequest = { visible = false }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(Modifier.fillMaxSize()) {
            Box(Modifier.matchParentSize().clickable(indication = null, interactionSource = null,
                onClickLabel = "关闭") { visible = false })
            Box(Modifier.align(Alignment.TopEnd).offset(x = (-16).dp, y = 56.dp).fillMaxWidth(.25f).height(32.dp)) {
                val source = remember { MutableInteractionSource() }
                val dragging by source.collectIsDraggedAsState()
                Slider(value = ratio.value, onValueChange = ratio.onChange, onValueChangeFinished = ratio.onFinish,
                    modifier = Modifier.fillMaxWidth().semantics { contentDescription = "页面比例" },
                    valueRange = 0.1f..0.9f, steps = 79, interactionSource = source)
                if (dragging) {
                    val colors = MaterialTheme.colorScheme
                    Text(String.format(Locale.ROOT, "%.2f", ratio.value),
                        Modifier.align(BiasAlignment((ratio.value - .5f) / .4f, 0f)).offset(y = (-30).dp)
                            .background(colors.inverseSurface, CircleShape).padding(horizontal = 8.dp, vertical = 3.dp),
                        color = colors.inverseOnSurface, fontSize = 12.sp)
                }
            }
        }
    }
}
