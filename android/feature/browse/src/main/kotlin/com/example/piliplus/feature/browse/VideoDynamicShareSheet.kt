package com.example.piliplus.feature.browse

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CheckBox
import androidx.compose.material.icons.outlined.CheckBoxOutlineBlank
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.piliplus.core.designsystem.RootFeedbackState
import com.example.piliplus.core.network.BiliRepository
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.TimeSource
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

@Composable
fun VideoDynamicShareSheet(
    repository: BiliRepository,
    mid: Long,
    rid: Long,
    dynType: Int,
    picture: String?,
    title: String,
    author: String?,
    authorMid: Long?,
    commentAid: Long,
    navigate: (String, Map<String, String>) -> Unit,
    publications: DynamicPublications,
    feedback: RootFeedbackState,
    onDismiss: () -> Unit,
) {
    val owner = remember(repository, mid, rid, dynType, commentAid, publications) {
        object : ViewModelStoreOwner { override val viewModelStore = ViewModelStore() }
    }
    DisposableEffect(owner) { onDispose { owner.viewModelStore.clear() } }
    val model: VideoDynamicShareViewModel = viewModel(viewModelStoreOwner = owner) {
        VideoDynamicShareViewModel(BrowseDynamicSource(repository), publications, mid, rid, dynType, commentAid)
    }
    val state by key(model) { model.state.collectAsStateWithLifecycle() }
    val busy = state.publishing || state.published
    LaunchedEffect(state.published) { if (state.published) onDismiss() }
    val topMention = if (dynType == 8 && authorMid != null && authorMid > 0 && !author.isNullOrEmpty()) {
        ReplyMention(author, authorMid)
    } else null

    key(owner) {
        CompositionLocalProvider(LocalViewModelStoreOwner provides owner) {
            DynamicShareEditor(
                picture = picture?.let(::secureImage), title = title, author = author, draft = state.draft,
                api = repository.api, navigate = navigate, busy = busy,
                update = model::edit, publish = { model.publish(feedback) }, onDismiss = onDismiss, topMention = topMention,
                toolbarEnd = {
                    val color = if (state.comment) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline
                    Row(
                        Modifier.height(36.dp).toggleable(state.comment, enabled = !busy,
                            role = Role.Checkbox, onValueChange = model::toggleComment),
                        horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(if (state.comment) Icons.Outlined.CheckBox else Icons.Outlined.CheckBoxOutlineBlank,
                            null, Modifier.size(20.dp), tint = color)
                        Text("同时评论", color = color)
                    }
                },
            )
        }
    }
}

private data class VideoDynamicShareState(
    val draft: ReplyDraft = ReplyDraft(),
    val comment: Boolean = false,
    val publishing: Boolean = false,
    val published: Boolean = false,
)

private class VideoDynamicShareViewModel(
    private val source: BrowseDynamicSource,
    private val publications: DynamicPublications,
    private val mid: Long,
    private val rid: Long,
    private val dynType: Int,
    private val commentAid: Long,
) : ViewModel() {
    private val mutable = MutableStateFlow(VideoDynamicShareState())
    val state = mutable.asStateFlow()

    fun edit(draft: ReplyDraft) {
        val current = mutable.value
        if (!current.publishing && !current.published) mutable.value = current.copy(draft = draft)
    }

    fun toggleComment(checked: Boolean) {
        val current = mutable.value
        if (!current.publishing && !current.published) mutable.value = current.copy(comment = checked)
    }

    fun publish(feedback: RootFeedbackState) {
        val current = mutable.value
        if (current.publishing || current.published || !publications.isCurrent()) return
        mutable.value = current.copy(publishing = true)
        // The optional comment can finish after the successful share closes this sheet.
        publications.viewModelScope.launch {
            val finishLoading = feedback.beginRemoteLoading()
            var noticeTime: TimeSource.Monotonic.ValueTimeMark? = null
            try {
                source.shareVideo(mid, rid, dynType, current.draft, commentAid.takeIf { current.comment },
                    onPublished = published@{ result ->
                        if (!publications.isCurrent()) return@published
                        finishLoading()
                        if (result.isSuccess) {
                            feedback.showNotice("转发成功")
                            mutable.value = current.copy(published = true)
                            result.getOrNull()?.let { publications.created(mid, it, current.draft.message) }
                        } else {
                            feedback.showNotice(result.exceptionOrNull()?.message ?: "转发失败")
                            mutable.value = current
                        }
                        noticeTime = TimeSource.Monotonic.markNow()
                    },
                    onCommentFailure = { error ->
                        // Root feedback replaces the active toast. Let the publish result finish first.
                        noticeTime?.let { delay((2_300.milliseconds - it.elapsedNow()).coerceAtLeast(0.milliseconds)) }
                        if (publications.isCurrent()) feedback.showNotice("评论失败: ${error.message ?: "请求失败"}")
                    })
            } finally {
                if (noticeTime == null) finishLoading()
            }
        }
    }
}
