package com.example.piliplus.feature.browse

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp

// Coordinates and LED segments from common/widgets/svg/level_icon.dart.
@Composable
fun UserLevelBadge(level: Int, senior: Boolean, height: Dp) {
    val right = if (senior) 1250f else 930f
    val color = when (level) {
        0, 1 -> Color(0xffc0c0c0)
        2 -> Color(0xff8bd29b)
        3 -> Color(0xff7bcdef)
        4 -> Color(0xfffebb8b)
        5 -> Color(0xffee672a)
        else -> Color(0xfff04c49)
    }
    Box(Modifier.size(height * (right / 466f), height).semantics {
        contentDescription = (if (senior) "硬核" else "") + "${level}级"
    }) {
        Canvas(Modifier.matchParentSize()) {
            scale(size.height / 466f, pivot = Offset.Zero) {
                fun block(l: Int, t: Int, r: Int, b: Int, corners: Int = 15, background: Boolean = false) {
                    val radius = if (background) 27f else 20f
                    fun corner(bit: Int) = androidx.compose.ui.geometry.CornerRadius(if ((corners and bit) != 0) radius else 0f)
                    drawPath(Path().apply {
                        addRoundRect(androidx.compose.ui.geometry.RoundRect(
                            l.toFloat(), t.toFloat(), r.toFloat(), b.toFloat(), corner(1), corner(2), corner(4), corner(8),
                        ))
                    }, if (background) color else Color.White)
                }
                block(0, 48, right.toInt(), 466, 13, true)
                block(576, 0, right.toInt(), 49, 3, true)
                block(56, 106, 123, 415, 11)
                block(122, 347, 256, 415, 6)
                block(296, 106, 363, 283, 3)
                block(476, 106, 543, 283, 3)
                drawPath(Path().apply {
                    moveTo(296f, 282f)
                    lineTo(296f, 292f)
                    quadraticTo(296f, 303f, 300f, 313f)
                    lineTo(395f, 408f)
                    quadraticTo(419.5f, 421f, 444f, 408f)
                    lineTo(539f, 313f)
                    quadraticTo(543f, 303f, 543f, 292f)
                    lineTo(543f, 282f)
                    lineTo(476f, 282f)
                    lineTo(419.5f, 340f)
                    lineTo(363f, 282f)
                    close()
                }, Color.White)
                if (level == 1) {
                    block(673, 347, 833, 415)
                    block(673, 55, 787, 123, 11)
                    block(719, 123, 787, 347, 0)
                } else {
                    val bits = listOf(0x7e, 0, 0x6d, 0x79, 0x33, 0x5b, 0x5f, 0x70, 0x7f, 0x7b).getOrElse(level) { 0x4f }
                    fun lit(bit: Int) = (bits and bit) != 0
                    fun horizontal(bit: Int, top: Int, above: Int, below: Int) {
                        if (!lit(bit)) return
                        var corners = 15
                        if (lit(above)) corners = corners and 14
                        if (lit(when (above) { 2 -> 32; 4 -> 16; else -> 0 })) corners = corners and 13
                        if (lit(below)) corners = corners and 7
                        if (lit(when (below) { 2 -> 32; 4 -> 16; else -> 0 })) corners = corners and 11
                        block(629, top, 877, top + 68, corners)
                    }
                    horizontal(64, 55, 0, 2)
                    horizontal(1, 201, 2, 4)
                    horizontal(8, 347, 4, 0)
                    fun vertical(left: Int, upper: Int, lower: Int) {
                        if (lit(upper)) block(left, if (lit(64)) 122 else 54, left + 68,
                            if (lit(1)) 202 else if (lit(lower)) 236 else 270,
                            (if (lit(64)) 0 else 3) + (if (lit(1) || lit(lower)) 0 else 12))
                        if (lit(lower)) block(left, if (lit(1)) 268 else if (lit(upper)) 234 else 200, left + 68,
                            if (lit(8)) 348 else 416,
                            (if (lit(1) || lit(upper)) 0 else 3) + (if (lit(8)) 0 else 12))
                    }
                    vertical(629, 2, 4)
                    vertical(809, 32, 16)
                }
            }
        }
        if (senior) Icon(Icons.Rounded.Bolt, null, Modifier.offset(height * 1.803f, height * .011f).size(height * .987f), tint = Color.White)
    }
}
