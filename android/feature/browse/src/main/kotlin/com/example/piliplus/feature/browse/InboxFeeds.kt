package com.example.piliplus.feature.browse

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Message
import androidx.compose.material.icons.outlined.AlternateEmail
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.NotificationsNone
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
internal fun InboxFeeds(unread: Map<String, Long>, vm: BrowseViewModel, navigate: (String, Map<String, String>) -> Unit) {
    @Composable fun Entry(key: String, route: String, title: String, icon: ImageVector) {
        val disabled = key == "like" && vm.replySettings.bool("disableLikeMsg")
        val count = unread[key] ?: 0L
        Column(Modifier.clickable(role = Role.Button) {
            if (disabled) vm.replyNotice("已禁用") else {
                vm.clearUnread(key)
                navigate(route, emptyMap())
            }
        }.padding(10.dp), horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp)) {
            BadgedBox(badge = { if (!disabled && count > 0) Badge { Text(" $count ") } }) {
                Icon(icon, null, Modifier.size(44.dp).background(MaterialTheme.colorScheme.inverseOnSurface, CircleShape)
                    .padding(12.dp), tint = MaterialTheme.colorScheme.primary)
            }
            Text(title, fontSize = 13.sp)
        }
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
        Entry("reply", "/replyMe", "回复我的", Icons.Outlined.Message)
        Entry("at", "/atMe", "@我", Icons.Outlined.AlternateEmail)
        Entry("like", "/likeMe", "收到的赞", Icons.Outlined.FavoriteBorder)
        Entry("sys_msg", "/sysMsg", "系统通知", Icons.Outlined.NotificationsNone)
    }
}
