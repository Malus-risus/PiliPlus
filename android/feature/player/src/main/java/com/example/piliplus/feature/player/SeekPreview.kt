package com.example.piliplus.feature.player

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull

internal data class SeekPreviewTile(val url: String, val columns: Int, val rows: Int, val column: Int, val row: Int)

internal data class SeekPreviewData(val images: List<String>, val timesSeconds: List<Long>, val columns: Int, val rows: Int) {
    fun at(positionMs: Long): SeekPreviewTile? {
        if (columns <= 0 || rows <= 0 || timesSeconds.isEmpty()) return null
        val index = timesSeconds.indexOfLast { it <= positionMs / 1000 }.coerceAtLeast(0)
        val perImage = columns.toLong() * rows
        val url = images.getOrNull((index / perImage).toInt()) ?: return null
        val tile = (index % perImage).toInt()
        return SeekPreviewTile(url, columns, rows, tile % columns, tile / columns)
    }

    companion object {
        fun parse(value: JsonObject): SeekPreviewData = SeekPreviewData(
            (value["image"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.let(::https) }.orEmpty(),
            (value["index"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.longOrNull }.orEmpty(),
            value.number("img_x_len").toInt(), value.number("img_y_len").toInt(),
        )
    }
}

@Composable
internal fun SeekPreviewImage(tile: SeekPreviewTile) {
    val width = with(LocalDensity.current) { 160.dp.toPx() }
    val height = with(LocalDensity.current) { 90.dp.toPx() }
    Box(Modifier.width(160.dp).height(90.dp).clipToBounds()) {
        AsyncImage(
            tile.url, contentDescription = null, contentScale = ContentScale.FillBounds,
            modifier = Modifier.matchParentSize().graphicsLayer {
                transformOrigin = TransformOrigin(0f, 0f)
                scaleX = tile.columns.toFloat()
                scaleY = tile.rows.toFloat()
                translationX = -tile.column * width
                translationY = -tile.row * height
            },
        )
    }
}
