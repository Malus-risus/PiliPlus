package com.example.piliplus.feature.browse

import android.content.ClipboardManager
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.HighlightOff
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.example.piliplus.core.data.AppPreferences
import com.example.piliplus.core.designsystem.AlertDialog
import com.example.piliplus.core.designsystem.RootFeedbackState
import com.example.piliplus.core.network.BiliEndpoints
import com.example.piliplus.core.network.BiliHttp
import com.example.piliplus.core.network.BiliRepository
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject

internal data class DynamicCheck(val id: String, val text: String, val visible: Boolean)

// These two requests must survive dismissal of the share sheet and its originating page.
class DynamicPublications(
    private val repository: BiliRepository, private val preferences: StateFlow<AppPreferences>, private val mid: Long?,
    internal val isCurrent: () -> Boolean,
) : ViewModel() {
    private val newItems = MutableStateFlow<List<BrowseItem>>(emptyList())
    internal val pending = newItems.asStateFlow()
    private val checks = MutableStateFlow<List<DynamicCheck>>(emptyList())
    internal val results = checks.asStateFlow()

    internal fun created(author: Long, id: String, text: String, checkVisibility: Boolean = true) {
        if (mid != author || !isCurrent()) return
        val client = try {
            repository.api.boundTo(BiliEndpoints.createDynamic)
        } catch (_: IOException) {
            return // The MAIN role changed before the request could bind.
        }
        val account = browseAccountMetadata(client.session, BiliHttp.apiBaseUrl + BiliEndpoints.createDynamic)
        if (!account.loggedIn || account.mid != author) return
        viewModelScope.launch {
            delay(450)
            if (!isCurrent()) return@launch
            try {
                val item = repository.dynamicDetail(id)["item"] as? JsonObject ?: return@launch
                val row = BrowseParsers.dynamic(item)
                if (isCurrent()) newItems.update { listOf(row) + it }
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                // A later feed refresh can pick up a post whose details are not yet available.
            }
        }
        if (!checkVisibility || !preferences.value.bool("enableCreateDynAntifraud")) return
        viewModelScope.launch {
            delay(5_000)
            if (!isCurrent()) return@launch
            val visible = try {
                repository.isDynamicPublic(id)
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                return@launch
            }
            if (isCurrent()) checks.update { it + DynamicCheck(id, text, visible) }
        }
    }

    internal fun insertInto(feed: BrowseViewModel) {
        // Both delivery and the delayed detail callbacks run on Main. Read the queue at delivery time.
        val items = newItems.value
        if (mid != null && items.isNotEmpty() && isCurrent() && feed.insertPublishedDynamics(mid, items)) {
            newItems.value = emptyList()
        }
    }

    internal fun dismiss(check: DynamicCheck) = checks.update { it - check }
}

@Composable
fun DynamicVisibilityDialog(
    publications: DynamicPublications, preferences: AppPreferences, feedback: RootFeedbackState,
    navigate: (String, Map<String, String>) -> Unit,
) {
    val check = publications.results.collectAsStateWithLifecycle().value.firstOrNull() ?: return
    val colors = MaterialTheme.colorScheme
    val color = if (check.visible) colors.primary else colors.error
    val description = if (check.visible) "无账号状态下找到了你的动态，动态正常！" else "你的动态被shadow ban（仅自己可见）！"
    val theme = replyWebTheme(preferences)
    val clipboard = LocalContext.current.getSystemService(ClipboardManager::class.java)
    AlertDialog(
        onDismissRequest = { publications.dismiss(check) },
        properties = DialogProperties(dismissOnClickOutside = false),
        title = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(if (check.visible) Icons.Outlined.CheckCircle else Icons.Outlined.HighlightOff,
                    null, Modifier.size(22.dp), tint = color)
                Text(" 动态检查结果", color = color)
            }
        },
        text = {
            SelectionContainer { Text("$description \n\n动态内容: ${check.text}", Modifier.verticalScroll(rememberScrollState())) }
        },
        confirmButton = {
            TextButton(onClick = { publications.dismiss(check) }) { Text("关闭", color = colors.outline) }
        },
        dismissButton = {
            if (!check.visible) TextButton(onClick = {
                publications.dismiss(check)
                try {
                    clipboard?.copyBrowseText("https://www.bilibili.com/opus/${check.id}", feedback::showNotice)
                } catch (_: RuntimeException) {
                    feedback.showNotice("复制失败")
                }
                navigate("webview", mapOf("url" to "https://www.bilibili.com/h5/comment/appeal?$theme"))
            }) { Text("申诉") }
        },
    )
}
