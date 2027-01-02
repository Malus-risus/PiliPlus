package com.example.piliplus.feature.browse

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.piliplus.core.data.ShareContact
import com.example.piliplus.core.data.ShareGrpc
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject

internal data class MessageShareState(
    val recipients: List<ShareContact> = emptyList(),
    val selected: Set<Long> = emptySet(),
    val message: String = "",
    val loading: Boolean = true,
    val contactsOpen: Boolean = false,
    val sending: Boolean = false,
    val notice: String? = null,
    val sent: Boolean = false,
)

internal class MessageShareViewModel(
    recent: suspend () -> List<ShareContact>,
    private val deliver: suspend (Long, String) -> Boolean,
) : ViewModel() {
    constructor(service: ShareGrpc, mid: Long, content: JsonObject) :
        this(service::recent, { receiver, message -> service.share(mid, receiver, content, message) })

    private val mutable = MutableStateFlow(MessageShareState())
    val state = mutable.asStateFlow()

    init {
        viewModelScope.launch {
            val users = try {
                recent()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                emptyList()
            }
            mutable.update { it.copy(recipients = users, loading = false, contactsOpen = users.isEmpty()) }
        }
    }

    fun openContacts() = mutable.update { it.copy(contactsOpen = true) }

    fun closeContacts(user: ShareContact?) = mutable.update { state ->
        if (user == null) state.copy(contactsOpen = false)
        else state.copy(
            contactsOpen = false,
            recipients = listOf(user) + state.recipients.filterNot { it.mid == user.mid },
            selected = state.selected + user.mid,
        )
    }

    fun toggle(mid: Long) = mutable.update {
        val selected = if (mid in it.selected) it.selected - mid else it.selected + mid
        it.copy(selected = selected)
    }

    fun edit(message: String) = mutable.update { it.copy(message = message.limitInputCharacters(100)) }
    fun clearNotice() = mutable.update { it.copy(notice = null) }

    fun send() {
        val current = state.value
        if (current.loading || current.sending || current.sent || current.contactsOpen) return
        val recipients = current.recipients.filter { it.mid in current.selected }
        if (recipients.isEmpty()) {
            mutable.update { it.copy(notice = "请选择分享的用户") }
            return
        }
        mutable.update { it.copy(sending = true, notice = null) }
        viewModelScope.launch {
            val results = recipients.map { user ->
                async { deliver(user.mid, current.message) }
            }.awaitAll()
            val sent = results.all { it }
            val notice = when {
                sent -> "分享成功"
                results.none { it } -> "分享失败"
                else -> "部分分享失败"
            }
            mutable.update { it.copy(sending = false, notice = notice, sent = sent) }
        }
    }
}
