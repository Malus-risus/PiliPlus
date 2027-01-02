package com.example.piliplus

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.piliplus.core.network.BiliRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

private class FollowingTitleViewModel(repository: BiliRepository, mid: Long) : ViewModel() {
    private val mutableName = MutableStateFlow<String?>(null)
    val name = mutableName.asStateFlow()

    init {
        viewModelScope.launch {
            try {
                val card = repository.memberCard(mid)["card"] as? JsonObject
                mutableName.value = (card?.get("name") as? JsonPrimitive)?.contentOrNull
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                // A missing title must not prevent loading the list.
            }
        }
    }
}

@Composable
internal fun followingTitle(graph: AppGraph, mid: Long, suppliedName: String?, roleKey: String): String {
    if (suppliedName != null) return "${suppliedName}的关注"
    val model: FollowingTitleViewModel = viewModel(key = "followingTitle:$mid:$roleKey") {
        FollowingTitleViewModel(graph.replyRepository(roleKey), mid)
    }
    val name by model.name.collectAsStateWithLifecycle()
    return name?.let { "${it}的关注" }.orEmpty()
}

@Composable
internal fun FollowListActions(open: (String) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    IconButton(onClick = { open("followSearch") }) { Icon(Icons.Outlined.Search, "搜索") }
    Box {
        IconButton(onClick = { expanded = true }) { Icon(Icons.Filled.MoreVert, "更多") }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            DropdownMenuItem(
                text = { Text("黑名单管理") },
                leadingIcon = { Icon(Icons.Filled.Block, null, Modifier.size(19.dp)) },
                onClick = {
                    expanded = false
                    open("blacklist")
                },
            )
        }
    }
    Spacer(Modifier.width(6.dp))
}
