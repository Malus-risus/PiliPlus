package com.example.piliplus.feature.player

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory
import java.io.StringReader

/** Wire fields mirror lib/grpc/bilibili/community/service/dm/v1.pb.dart. Unknown fields are skipped. */
internal object DanmakuCodec {
    internal class Reader(private val bytes: ByteArray) {
        var position = 0
        val finished get() = position >= bytes.size
        fun varint(): Long {
            var result = 0L
            for (shift in 0..63 step 7) {
                require(position < bytes.size) { "截断的弹幕数据" }
                val next = bytes[position++].toInt() and 0xff
                require(shift < 63 || next and 0x7e == 0) { "弹幕字段超过64位" }
                result = result or ((next and 0x7f).toLong() shl shift)
                if (next and 0x80 == 0) return result
            }
            error("弹幕字段超过64位")
        }
        fun bytes(): ByteArray {
            val count = varint()
            require(count in 0..(bytes.size - position).toLong()) { "弹幕字段长度错误" }
            return bytes.copyOfRange(position, position + count.toInt()).also { position += count.toInt() }
        }
        fun skip(wire: Int) {
            when (wire) { 0 -> varint(); 1 -> position += 8; 2 -> bytes(); 5 -> position += 4; else -> error("不支持的protobuf字段") }
            require(position <= bytes.size) { "截断的弹幕字段" }
        }
    }
    fun protobuf(bytes: ByteArray): List<Danmaku> {
        val reply = Reader(bytes)
        val entries = ArrayList<Danmaku>()
        while (!reply.finished) {
            val tag = reply.varint().toInt()
            if (tag ushr 3 != 1 || tag and 7 != 2) { reply.skip(tag and 7); continue }
            val element = Reader(reply.bytes())
            var id = 0L; var progress = 0L; var mode = 1; var size = 25; var color = 0xffffff; var content = ""; var weight = 0
            var midHash = ""
            while (!element.finished) {
                val field = element.varint().toInt()
                when {
                    field == 8 -> id = element.varint()
                    field == 16 -> progress = element.varint()
                    field == 24 -> mode = element.varint().toInt()
                    field == 32 -> size = element.varint().toInt()
                    field == 40 -> color = element.varint().toInt()
                    field == 50 -> midHash = element.bytes().decodeToString()
                    field == 58 -> content = element.bytes().decodeToString()
                    field == 72 -> weight = element.varint().toInt()
                    else -> element.skip(field and 7)
                }
            }
            if (content.isNotBlank() && mode in 1..7) entries += Danmaku(id, progress, mode, color, content, size, weight, midHash)
            require(entries.size <= 100_000) { "弹幕分段过大" }
        }
        return entries
    }
    fun xml(bytes: ByteArray): List<Danmaku> {
        val parser = XmlPullParserFactory.newInstance().newPullParser().apply { setInput(StringReader(bytes.decodeToString())) }
        val entries = ArrayList<Danmaku>()
        while (parser.eventType != XmlPullParser.END_DOCUMENT) {
            if (parser.eventType == XmlPullParser.START_TAG && parser.name == "d") {
                val fields = parser.getAttributeValue(null, "p").orEmpty().split(',')
                val text = parser.nextText()
                val mode = fields.getOrNull(1)?.toIntOrNull() ?: 1
                if (text.isNotBlank() && mode in 1..7) entries += Danmaku(
                    fields.getOrNull(7)?.toLongOrNull() ?: entries.size.toLong(),
                    ((fields.firstOrNull()?.toDoubleOrNull() ?: 0.0) * 1000).toLong(), mode,
                    fields.getOrNull(3)?.toIntOrNull() ?: 0xffffff, text, fields.getOrNull(2)?.toIntOrNull() ?: 25,
                    fields.getOrNull(8)?.toIntOrNull() ?: 0,
                    midHash = fields.getOrNull(6).orEmpty(),
                )
            }
            parser.next()
            require(entries.size <= 100_000) { "弹幕文件过大" }
        }
        return entries
    }
}

internal fun danmakuDuration(item: Danmaku, preferences: PlayerPreferences): Long = when {
    item.mode == 7 -> specialDanmaku(item.text)?.duration ?: 0L
    !preferences.danmakuStaticToScroll && item.mode in 4..5 -> preferences.danmakuStaticDurationMs
    else -> preferences.danmakuDurationMs
}

internal fun danmakuVisible(item: Danmaku, positionMs: Long, preferences: PlayerPreferences,
    special: SpecialDanmaku? = if (item.mode == 7) specialDanmaku(item.text) else null): Boolean {
    val type = when (item.mode) { 4 -> 4; 5 -> 5; 7 -> 7; else -> 2 }
    val duration = if (type == 7) special?.duration ?: return false else danmakuDuration(item, preferences)
    return preferences.danmakuArea > 0 && type !in preferences.danmakuBlockTypes &&
        item.timeMs >= 0 && positionMs >= item.timeMs && item.weight >= preferences.danmakuWeight && positionMs - item.timeMs in 0 until duration
}

internal fun danmakuColor(item: Danmaku, preferences: PlayerPreferences): Int =
    (if (6 in preferences.danmakuBlockTypes && item.mode != 7) 0xffffff else item.color) or (0xff shl 24)

@Composable
internal fun DanmakuOverlay(entries: List<Danmaku>, positionMs: Long, enabled: Boolean, modifier: Modifier = Modifier, preferences: PlayerPreferences = PlayerPreferences(), fullscreen: Boolean = false) {
    if (!enabled || preferences.danmakuArea <= 0) return
    val specials = remember(entries) {
        entries.mapNotNull { item -> if (item.mode == 7) specialDanmaku(item.text)?.let { item to it } else null }
    }
    val danmakuTypeface = remember(preferences.danmakuFontWeight) {
        if (android.os.Build.VERSION.SDK_INT >= 28) android.graphics.Typeface.create(android.graphics.Typeface.DEFAULT, (preferences.danmakuFontWeight.coerceIn(0, 8) + 1) * 100, false)
        else android.graphics.Typeface.defaultFromStyle(if (preferences.danmakuFontWeight >= 5) android.graphics.Typeface.BOLD else android.graphics.Typeface.NORMAL)
    }
    val paint = remember { android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { typeface = android.graphics.Typeface.DEFAULT_BOLD } }
    val shadow = remember { android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { color = android.graphics.Color.BLACK; style = android.graphics.Paint.Style.STROKE; strokeWidth = 3f; typeface = android.graphics.Typeface.DEFAULT_BOLD } }
    val ownBorder = remember { android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xff4caf50.toInt()
        style = android.graphics.Paint.Style.STROKE
    } }
    paint.typeface = danmakuTypeface; shadow.typeface = danmakuTypeface
    Canvas(modifier.alpha(preferences.danmakuOpacity.coerceIn(0f, 1f))) {
        val scale = (if (fullscreen) preferences.danmakuFullscreenFontScale else preferences.danmakuFontScale).coerceIn(0.5f, 2.5f)
        val rowHeight = 15 * density * scale * preferences.danmakuLineHeight.coerceAtLeast(1f)
        val lanes = (size.height * preferences.danmakuArea.coerceIn(0f, 1f) / rowHeight).toInt().coerceAtLeast(1)
        val drawn = Array(3) { LongArray(lanes) { Long.MIN_VALUE } }
        shadow.strokeWidth = preferences.danmakuStrokeWidth.coerceAtLeast(0f) * density
        ownBorder.strokeWidth = shadow.strokeWidth
        entries.asSequence().filter { it.mode != 7 && danmakuVisible(it, positionMs, preferences) }
            .take(if (preferences.danmakuMassive) 600 else 120).forEach { item ->
                val duration = danmakuDuration(item, preferences).coerceAtLeast(1)
                val elapsed = (positionMs - item.timeMs).toFloat() / duration
                val lane = ((item.id xor item.timeMs).and(Long.MAX_VALUE) % lanes).toInt()
                val kind = when { !preferences.danmakuStaticToScroll && item.mode == 4 -> 1; !preferences.danmakuStaticToScroll && item.mode == 5 -> 2; else -> 0 }
                val occupied = drawn[kind]
                if (!item.isSelf && !preferences.danmakuMassive && occupied[lane] != Long.MIN_VALUE && (kind != 0 || item.timeMs - occupied[lane] < 900)) return@forEach
                occupied[lane] = item.timeMs
                val textSize = 15 * density * scale
                val prefix = if (item.count > 1) "(${item.count})" else null
                val prefixWidth = if (prefix == null) 0f else {
                    paint.textSize = textSize * 0.6f
                    paint.measureText(prefix)
                }
                paint.textSize = textSize
                shadow.textSize = paint.textSize
                paint.color = danmakuColor(item, preferences)
                val inset = if (item.isSelf) 2 * density else 0f
                val width = paint.measureText(item.text) + prefixWidth + 2 * inset + shadow.strokeWidth
                val mode = if (preferences.danmakuStaticToScroll && item.mode in 4..5) 1 else item.mode
                val travel = if (preferences.danmakuFixedVelocity) size.width + 200 * density else size.width + width
                val x = when (mode) { 4, 5 -> (size.width - width) / 2; else -> size.width - travel * elapsed }
                val y = if (mode == 4) size.height - (lane + 1) * rowHeight else (lane + 1) * rowHeight
                drawIntoCanvas { canvas ->
                    val start = x + inset + shadow.strokeWidth / 2
                    val native = canvas.nativeCanvas
                    if (prefix != null) {
                        paint.textSize = textSize * 0.6f
                        shadow.textSize = paint.textSize
                        native.drawText(prefix, start, y, shadow)
                        native.drawText(prefix, start, y, paint)
                        paint.textSize = textSize
                        shadow.textSize = textSize
                    }
                    native.drawText(item.text, start + prefixWidth, y, shadow)
                    native.drawText(item.text, start + prefixWidth, y, paint)
                    if (item.isSelf) {
                        val stroke = shadow.strokeWidth / 2
                        native.drawRect(x, y + paint.ascent() - stroke, x + width, y + paint.descent() + stroke, ownBorder)
                    }
                }
            }
        for ((item, special) in specials) {
            if (danmakuVisible(item, positionMs, preferences, special)) drawIntoCanvas { canvas ->
                canvas.nativeCanvas.drawSpecialDanmaku(item, special, positionMs - item.timeMs, size.width, size.height, paint, shadow)
            }
        }
    }
}
