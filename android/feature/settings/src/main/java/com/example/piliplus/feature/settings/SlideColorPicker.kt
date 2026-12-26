package com.example.piliplus.feature.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialogDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.SliderState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.piliplus.core.designsystem.AlertDialog
import com.example.piliplus.core.designsystem.Dialog
import com.example.piliplus.core.designsystem.PiliPlusTheme
import kotlin.math.roundToInt
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.longOrNull

internal fun hexColor(rgb: Int): String = (rgb and 0xffffff).toString(16).uppercase().padStart(6, '0')
internal fun colorInput(text: String): String = text.take(6).filter { it.digitToIntOrNull(16) != null && it.code < 128 }.uppercase()
internal fun replaceChannel(rgb: Int, shift: Int, value: Int): Int =
    (rgb and (255 shl shift).inv()) or (value shl shift)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SlideColorPicker(initial: Int, onDismiss: () -> Unit, onConfirm: (Long) -> Unit) {
    var rgb by rememberSaveable { mutableIntStateOf(initial and 0xffffff) }
    var text by rememberSaveable { mutableStateOf(hexColor(rgb)) }
    val colors = MaterialTheme.colorScheme
    val density = LocalDensity.current
    Dialog(onDismissRequest = onDismiss) {
        Surface(Modifier.widthIn(min = 280.dp, max = 420.dp), shape = AlertDialogDefaults.shape,
            color = PiliPlusTheme.surfaces.dialogBackgroundColor) {
            Column(Modifier.verticalScroll(rememberScrollState()).padding(bottom = 16.dp)) {
                Text("Color Picker", Modifier.padding(24.dp, 24.dp, 24.dp, 16.dp),
                    style = MaterialTheme.typography.titleLarge, fontSize = 18.sp)
                Spacer(Modifier.fillMaxWidth().height(100.dp).background(Color(rgb or 0xff000000.toInt())))
                Spacer(Modifier.height(10.dp))
                Column(Modifier.align(Alignment.CenterHorizontally)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("#")
                        BasicTextField(
                            value = text,
                            onValueChange = {
                                text = colorInput(it)
                                if (text.length == 6) rgb = text.toInt(16)
                            },
                            textStyle = MaterialTheme.typography.bodyLarge.copy(color = colors.onSurface),
                            cursorBrush = SolidColor(colors.primary),
                            singleLine = true,
                            modifier = Modifier.width(with(density) { 72.sp.toDp() })
                                .semantics { contentDescription = "RGB" },
                        )
                    }
                    Spacer(Modifier.width(with(density) { 82.sp.toDp() }).height(1.dp).background(colors.outline))
                }
                "RGB".forEachIndexed { index, channel ->
                    val shift = (2 - index) * 8
                    val value = (rgb shr shift) and 255
                    Row(Modifier.padding(start = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(channel.toString(), Modifier.width(with(density) { 16.sp.toDp() }))
                        Spacer(Modifier.width(12.dp))
                        val sliderState = remember(channel) {
                            SliderState(value = value.toFloat(), steps = 254, trackRange = 0f..255f)
                        }
                        sliderState.value = value.toFloat()
                        Slider(
                            state = sliderState,
                            onValueChange = {
                                rgb = replaceChannel(rgb, shift, it.roundToInt())
                                text = hexColor(rgb)
                            },
                            modifier = Modifier.weight(1f).semantics { contentDescription = channel.toString() },
                            thumb = { Box(Modifier.size(4.dp, 25.dp).background(colors.primary, RoundedCornerShape(2.dp))) },
                            track = { SliderDefaults.Track(sliderState = it, modifier = Modifier.height(10.dp)) },
                        )
                        Spacer(Modifier.width(12.dp))
                        Text(value.toString(), Modifier.width(with(density) { 25.sp.toDp() } + 16.dp))
                    }
                }
                Row(Modifier.padding(end = 16.dp)) {
                    Spacer(Modifier.weight(1f))
                    TextButton(onClick = onDismiss) { Text("取消", color = colors.outline) }
                    TextButton(onClick = { onConfirm(0xff000000L or rgb.toLong()) }) { Text("确定") }
                }
            }
        }
    }
}

@Composable
internal fun ImageOverlayPicker(value: JsonElement?, onDismiss: () -> Unit, onSave: (JsonElement) -> Unit, onReset: () -> Unit) {
    val original = (value as? JsonPrimitive)?.longOrNull?.takeUnless { it == 0xffffffffL }
    var pending by rememberSaveable { mutableStateOf<Long?>(null) }
    val dark = pending
    if (dark == null) {
        SlideColorPicker(original?.toInt() ?: -1, onDismiss) { color ->
            when {
                original == color -> onDismiss()
                color == 0xffffffffL -> onReset()
                Color(color).luminance() < 0.2f -> pending = color
                else -> onSave(JsonPrimitive(color))
            }
        }
    } else {
        AlertDialog(
            onDismissRequest = onDismiss,
            title = { Text("确认使用#${hexColor(dark.toInt())}？") },
            text = { Text("所选颜色过于昏暗，可能会影响图片观看") },
            dismissButton = { TextButton(onClick = onDismiss) { Text("取消", color = MaterialTheme.colorScheme.outline) } },
            confirmButton = { TextButton(onClick = { onSave(JsonPrimitive(dark)) }) { Text("确认") } },
        )
    }
}
