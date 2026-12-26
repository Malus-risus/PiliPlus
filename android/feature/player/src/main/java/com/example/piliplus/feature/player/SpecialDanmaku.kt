package com.example.piliplus.feature.player

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import kotlinx.serialization.json.*
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.roundToLong

internal data class SpecialPoint(val x: Float, val y: Float)
internal data class SpecialFrame(val point: SpecialPoint, val opacity: Float)

internal data class SpecialDanmaku(
    val content: String,
    val duration: Long,
    val startAlpha: Float,
    val endAlpha: Float,
    val path: List<SpecialPoint>,
    val delay: Long,
    val movement: Long,
    val rotateZ: Float,
    val rotateY: Float,
    val outline: Boolean,
    val font: String?,
    val linear: Boolean,
) {
    private val distances = path.zipWithNext { a, b -> hypot(a.x - b.x, a.y - b.y) }
    private val length = distances.sum()

    fun frame(elapsed: Long): SpecialFrame {
        val time = if (elapsed < delay) 0f else if (movement == 0L) 1f
            else ((elapsed - delay).toFloat() / movement).coerceIn(0f, 1f)
        var remaining = length * if (linear) time else time * (2f - time)
        val alpha = startAlpha + (endAlpha - startAlpha) * (elapsed.toFloat() / duration).coerceIn(0f, 1f)
        for ((i, distance) in distances.withIndex()) {
            if (distance > 0 && remaining < distance) {
                val a = path[i]
                val b = path[i + 1]
                val t = remaining / distance
                return SpecialFrame(SpecialPoint(a.x + (b.x - a.x) * t, a.y + (b.y - a.y) * t), alpha)
            }
            remaining -= distance
        }
        return SpecialFrame(path.last(), alpha)
    }
}

private fun coordinate(value: String?, dimension: Float): Float {
    val number = requireNotNull(value?.trim()?.toFloatOrNull())
    require(number.isFinite() && number in -100000f..100000f)
    return if (number in 0f..1f) number else number / dimension
}

internal fun specialDanmaku(raw: String): SpecialDanmaku? {
    if (raw.length !in 2..65536) return null
    return try {
        val data = Json.parseToJsonElement(raw.replace("\n", "\\n")).jsonArray
        fun field(i: Int) = (data.getOrNull(i) as? JsonPrimitive)?.contentOrNull
        fun float(i: Int, default: Float = 0f) = field(i)?.toFloatOrNull()?.takeIf { it.isFinite() } ?: default
        fun point(x: String?, y: String?) = SpecialPoint(coordinate(x, 672f), coordinate(y, 438f))
        val content = field(4)?.takeIf(String::isNotBlank) ?: return null
        val duration = (float(3) * 1000).roundToLong().takeIf { it > 0 } ?: return null
        val opacity = field(2)?.split('-')?.map { it.toFloat().also { a -> require(a.isFinite()) }.coerceIn(0f, 1f) } ?: return null
        val start = point(field(0), field(1))
        val path = field(14)?.takeIf { it.startsWith("M") }?.drop(1)?.split('L')?.map {
            val xy = it.split(',')
            require(xy.size == 2)
            point(xy[0], xy[1])
        } ?: if (data.size >= 9) listOf(start, point(field(7), field(8))) else listOf(start)
        SpecialDanmaku(content, duration, opacity.first(), opacity.last(), path,
            float(10).roundToLong().coerceAtLeast(0), float(9, duration.toFloat()).roundToLong().coerceAtLeast(0),
            float(5), float(6), field(11) !in listOf("false", "0"), field(12)?.takeIf(String::isNotBlank),
            field(13) !in listOf("false", "0"))
    } catch (_: IllegalArgumentException) { null }
}

internal fun Canvas.drawSpecialDanmaku(item: Danmaku, segment: SpecialDanmaku, elapsed: Long, width: Float, height: Float, paint: Paint, stroke: Paint) {
    val frame = segment.frame(elapsed)
    val color = item.color or (0xff shl 24)
    val alpha = (frame.opacity * 255).roundToInt().coerceIn(0, 255)
    val font = segment.font?.let { Typeface.create(it, Typeface.NORMAL) } ?: paint.typeface
    val savedFont = paint.typeface
    val savedSize = paint.textSize
    val saved = save()
    try {
        translate(frame.point.x * width, frame.point.y * height)
        rotate(-segment.rotateZ)
        if (segment.rotateY != 0f) android.graphics.Camera().apply {
            rotateY(-segment.rotateY)
            applyToCanvas(this@drawSpecialDanmaku)
        }
        paint.textSize = item.fontSize.coerceIn(1, 512) * width / 672f
        stroke.textSize = paint.textSize
        paint.typeface = font
        stroke.typeface = font
        paint.color = color
        paint.alpha = alpha
        stroke.alpha = alpha
        var y = -paint.ascent()
        for (line in segment.content.lines()) {
            if (segment.outline && stroke.strokeWidth > 0) drawText(line, 0f, y, stroke)
            drawText(line, 0f, y, paint)
            y += paint.fontSpacing
        }
    } finally {
        restoreToCount(saved)
        paint.typeface = savedFont
        stroke.typeface = savedFont
        paint.textSize = savedSize
        stroke.textSize = savedSize
        paint.alpha = 255
        stroke.alpha = 255
    }
}
