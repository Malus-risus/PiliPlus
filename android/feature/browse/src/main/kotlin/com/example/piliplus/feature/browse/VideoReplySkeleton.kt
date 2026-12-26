package com.example.piliplus.feature.browse

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp

@Composable
internal fun VideoReplySkeleton() {
    val transition = rememberInfiniteTransition(label = "video-reply-skeleton")
    val phase by transition.animateFloat(
        -.5f, 1.5f, infiniteRepeatable(tween(1000, easing = LinearEasing)),
        label = "video-reply-skeleton-phase",
    )
    val color = MaterialTheme.colorScheme.inverseOnSurface
    val highlight = MaterialTheme.colorScheme.surface.copy(alpha = 10f / 255)
    Column(Modifier.graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }.drawWithContent {
        drawContent()
        drawRect(Brush.linearGradient(
            .1f to Color.Transparent, .3f to highlight, .5f to highlight, .7f to Color.Transparent,
            start = Offset(size.width * phase, size.height * .35f),
            end = Offset(size.width * (phase + 1), size.height * .95f),
        ), blendMode = BlendMode.SrcAtop)
    }) {
        Row(Modifier.padding(start = 12.dp, top = 8.dp, end = 8.dp, bottom = 2.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(34.dp).clip(CircleShape).background(color))
            Box(Modifier.width(80.dp).height(13.dp).background(color))
        }
        Column(Modifier.padding(start = 57.dp, top = 4.dp, end = 6.dp, bottom = 6.dp)) {
            Box(Modifier.width(300.dp).height(14.dp).background(color))
            Spacer(Modifier.height(4.dp))
            Box(Modifier.width(180.dp).height(14.dp).background(color))
            Spacer(Modifier.height(10.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.padding(bottom = 4.dp).width(40.dp).height(14.dp).background(color))
                Spacer(Modifier.weight(1f))
                Box(Modifier.padding(bottom = 4.dp).width(30.dp).height(14.dp).background(color))
                Spacer(Modifier.width(8.dp))
                Box(Modifier.padding(bottom = 4.dp).width(30.dp).height(14.dp).background(color))
                Spacer(Modifier.width(8.dp))
            }
        }
    }
}
