package com.example.piliplus.feature.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.NotificationsNone
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.piliplus.core.designsystem.PiliPlusTheme

@Composable
internal fun ThemePreview() {
    val colors = MaterialTheme.colorScheme
    val block = colors.inverseOnSurface
    Box(Modifier.fillMaxWidth().clearAndSetSemantics {}, contentAlignment = Alignment.Center) {
        Column(Modifier.widthIn(max = 420.dp).fillMaxWidth()) {
            Row(Modifier.padding(14.dp, 8.dp, 14.dp, 0.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f).height(44.dp).background(colors.onSecondaryContainer.copy(alpha = 0.05f), CircleShape),
                    contentAlignment = Alignment.CenterStart) {
                    Icon(Icons.Outlined.Search, null, Modifier.padding(start = 14.dp), tint = colors.onSecondaryContainer)
                }
                Spacer(Modifier.width(4.dp))
                Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) { Icon(Icons.Outlined.NotificationsNone, null) }
                Spacer(Modifier.width(8.dp))
                Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
                    Box(Modifier.size(40.dp).background(block, CircleShape), contentAlignment = Alignment.Center) {
                        Icon(Icons.Rounded.Person, null, Modifier.size(22.dp), tint = colors.primary)
                    }
                }
            }
            Row(Modifier.height(42.dp)) {
                BarSettingKind.HOME_TABS.labels.forEachIndexed { index, label ->
                    Box(Modifier.weight(1f).fillMaxHeight(), contentAlignment = Alignment.Center) {
                        Text(label, color = if (index == 1) colors.primary else colors.onSurfaceVariant,
                            style = MaterialTheme.typography.titleSmall, maxLines = 1)
                        if (index == 1) {
                            Spacer(Modifier.align(Alignment.BottomCenter).size(28.dp, 3.dp)
                                .background(colors.primary, RoundedCornerShape(topStart = 3.dp, topEnd = 3.dp)))
                        }
                    }
                }
            }
            Row(Modifier.padding(horizontal = 12.dp, vertical = 5.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                repeat(2) {
                    Surface(
                        modifier = Modifier.weight(1f).height(200.dp).padding(4.dp),
                        shape = RoundedCornerShape(12.dp),
                        color = PiliPlusTheme.surfaces.cardColor,
                        shadowElevation = 1.dp,
                    ) {
                        Column {
                            Spacer(Modifier.fillMaxWidth().aspectRatio(1.6f)
                                .background(block, RoundedCornerShape(topStart = 10.dp, topEnd = 10.dp)))
                            PreviewLines(vertical = true, modifier = Modifier.weight(1f).padding(4.dp, 5.dp, 6.dp, 6.dp))
                        }
                    }
                }
            }
            repeat(2) {
                Row(Modifier.height(110.dp).padding(horizontal = 12.dp, vertical = 5.dp)) {
                    Spacer(Modifier.width(160.dp).fillMaxHeight().background(block, RoundedCornerShape(10.dp)))
                    PreviewLines(vertical = false, modifier = Modifier.weight(1f).padding(10.dp, 4.dp, 6.dp, 4.dp))
                }
            }
            Spacer(Modifier.height(5.dp))
            Row(Modifier.height(80.dp).background(PiliPlusTheme.surfaces.navigationBarBackgroundColor)) {
                BarSettingKind.NAVIGATION.labels.forEachIndexed { index, label ->
                    Column(Modifier.weight(1f).fillMaxHeight(), horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center) {
                        Box(Modifier.size(64.dp, 32.dp).background(if (index == 0) colors.secondaryContainer
                            else androidx.compose.ui.graphics.Color.Transparent, CircleShape), contentAlignment = Alignment.Center) {
                            when (index) {
                                0 -> Icon(Icons.Outlined.Home, null, tint = colors.onSecondaryContainer)
                                1 -> SettingsCustomIcon('\uE80B', colors.onSurfaceVariant)
                                else -> Icon(Icons.Outlined.Person, null, tint = colors.onSurfaceVariant)
                            }
                        }
                        Spacer(Modifier.height(4.dp))
                        Text(label, fontSize = 12.sp, style = MaterialTheme.typography.labelMedium,
                            color = if (index == 0) colors.onSurface else colors.onSurfaceVariant)
                    }
                }
            }
        }
    }
}

@Composable
private fun PreviewLines(vertical: Boolean, modifier: Modifier) {
    val block = MaterialTheme.colorScheme.inverseOnSurface
    Column(modifier.fillMaxHeight()) {
        Spacer(Modifier.size(200.dp, 13.dp).background(block))
        Spacer(Modifier.height(5.dp))
        Spacer(Modifier.size(if (vertical) 140.dp else 150.dp, 13.dp).background(block))
        Spacer(Modifier.weight(1f))
        if (!vertical) {
            Spacer(Modifier.size(100.dp, 13.dp).background(block))
            Spacer(Modifier.height(5.dp))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            repeat(2) { Spacer(Modifier.size(40.dp, if (vertical) 11.dp else 13.dp).background(block)) }
        }
        if (vertical) {
            Spacer(Modifier.height(5.dp))
            Spacer(Modifier.size(75.dp, 11.dp).background(block))
        }
    }
}
