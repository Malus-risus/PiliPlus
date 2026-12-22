package com.example.piliplus.feature.player

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.example.piliplus.core.designsystem.AlertDialog

internal fun audioQualityLabel(quality: Int): String = when (quality) {
    30216 -> "64K"
    30232 -> "132K"
    30280 -> "192K"
    30250, 30255 -> "杜比全景声"
    30251 -> "Hi-Res无损"
    else -> quality.toString()
}

@Composable
internal fun VideoDownloadDialog(
    model: VideoDownloadViewModel, state: VideoDownloadState, source: PlaybackSource?,
    onCachePlayInfo: (Boolean) -> Unit, onViewDownloads: () -> Unit,
) {
    var qualityMenu by remember { mutableStateOf(false) }
    var audioMenu by remember { mutableStateOf(false) }
    if (state.open) AlertDialog(
        onDismissRequest = model::dismiss,
        title = { Text("缓存") },
        text = {
            Column {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("画质")
                    androidx.compose.foundation.layout.Box {
                        TextButton(onClick = { qualityMenu = true }) { Text(source?.qualityNames?.get(state.quality) ?: state.quality.toString()) }
                        DropdownMenu(qualityMenu, { qualityMenu = false }) {
                            (source?.qualityNames?.keys.orEmpty() + listOf(127, 126, 125, 120, 116, 112, 80, 74, 64, 32, 16)).distinct().sortedDescending().forEach { quality ->
                                DropdownMenuItem(text = { Text(source?.qualityNames?.get(quality) ?: quality.toString()) }, onClick = { model.setQuality(quality); qualityMenu = false })
                            }
                        }
                    }
                    Text("音质")
                    androidx.compose.foundation.layout.Box {
                        TextButton(onClick = { audioMenu = true }) { Text(audioQualityLabel(state.audioQuality)) }
                        DropdownMenu(audioMenu, { audioMenu = false }) {
                            listOf(30251, 30255, 30250, 30280, 30232, 30216).forEach { quality -> DropdownMenuItem(text = { Text(audioQualityLabel(quality)) }, onClick = { model.setAudioQuality(quality); audioMenu = false }) }
                        }
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(state.cachePlayInfo, { model.setCachePlayInfo(it); onCachePlayInfo(it) })
                    Text("缓存字幕/分段")
                }
                LazyColumn(Modifier.heightIn(max = 400.dp)) {
                    items(state.items, key = { it.cid }) { item ->
                        TextButton(onClick = { model.enqueue(item) }, enabled = item.cid !in state.busyCids && item.cid !in state.cachedCids) {
                            Text(item.title + if (item.cid in state.cachedCids) " · 已缓存" else "")
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = model::requestAll) { Text("缓存全部") } },
        dismissButton = { TextButton(onClick = { model.dismiss(); onViewDownloads() }) { Text("查看缓存") } },
    )
    if (state.confirmAll) AlertDialog(
        onDismissRequest = model::cancelAll, title = { Text("确定缓存全部？") },
        confirmButton = { TextButton(onClick = model::confirmAll) { Text("确定") } },
        dismissButton = { TextButton(onClick = model::cancelAll) { Text("取消") } },
    )
}
