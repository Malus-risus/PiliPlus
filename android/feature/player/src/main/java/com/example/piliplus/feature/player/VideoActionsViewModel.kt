package com.example.piliplus.feature.player

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.piliplus.core.network.BiliRepository
import com.example.piliplus.core.network.BiliEndpoints
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.json.*

internal fun JsonObject.flag(key: String): Boolean =
    (get(key) as? JsonPrimitive)?.booleanOrNull ?: (number(key) != 0L)

internal fun parseDanmakuColor(value: String): Int? =
    value.takeIf { it.length == 6 && it.all { digit -> digit in '0'..'9' || digit.lowercaseChar() in 'a'..'f' } }?.toIntOrNull(16)

internal fun coinLimit(copyright: Int): Int = if (copyright == 2) 1 else 2
internal fun availableCoinCounts(copyright: Int, paid: Int, balance: Double?): List<Int> =
    (1..(coinLimit(copyright) - paid.coerceAtLeast(0)).coerceAtLeast(0)).filter { balance == null || balance >= it }

internal data class FavoriteChoice(val id: Long, val title: String, val selected: Boolean)
internal data class FavoriteChanges(val added: List<Long>, val removed: List<Long>)
internal fun favoriteChanges(original: Set<Long>, selected: Set<Long>): FavoriteChanges =
    FavoriteChanges((selected - original).sorted(), (original - selected).sorted())

internal data class VideoActionsState(
    val bvid: String = "",
    val aid: Long = 0,
    val copyright: Int = 1,
    val accountMid: Long = 0,
    val liked: Boolean = false,
    val paidCoins: Int = 0,
    val favorited: Boolean = false,
    val balance: Double? = null,
    val loading: Boolean = true,
    val busy: Boolean = false,
    val coinDialog: Boolean = false,
    val folders: List<FavoriteChoice>? = null,
    val originalFolderIds: Set<Long> = emptySet(),
    val selectedFolderIds: Set<Long> = emptySet(),
    val createFolder: Boolean = false,
    val folderTitle: String = "",
    val privateFolder: Boolean = false,
    val message: String = "",
    val danmakuMode: Int = 1,
    val danmakuFontSize: Int = 25,
    val danmakuColor: Int = 0xffffff,
    val sentDanmaku: Danmaku? = null,
    val notice: String? = null,
    val au: AuItem? = null,
    val repost: String? = null,
) {
    val hasTriple: Boolean get() = liked && paidCoins > 0 && favorited
    val loggedIn: Boolean get() = accountMid > 0
    val coinCounts: List<Int> get() = availableCoinCounts(copyright, paidCoins, balance)
}

internal class VideoActionsViewModel(private val repository: BiliRepository) : ViewModel() {
    private val mutableState = MutableStateFlow(VideoActionsState())
    val state = mutableState.asStateFlow()
    private var loadJob: Job? = null
    private var actionJob: Job? = null
    private var listener: AudioListenerRepository? = null

    fun bind(bvid: String, aid: Long, copyright: Int, au: AuItem? = null, audio: AudioListenerRepository? = null) {
        if (bvid == state.value.bvid && aid == state.value.aid && au == state.value.au) return
        loadJob?.cancel(); actionJob?.cancel()
        listener = audio
        val stat = au?.detail?.obj("stat")
        mutableState.value = VideoActionsState(bvid = bvid, aid = aid, copyright = copyright, au = au,
            liked = stat?.flag("hasLike") == true, favorited = stat?.flag("hasFav") == true,
            paidCoins = if (stat?.flag("hasCoin") == true) 2 else 0)
        loadJob = viewModelScope.launch {
            try {
                val account = repository.nav()
                val mid = account.number("mid")
                mutableState.update { it.copy(accountMid = mid, balance = account["money"]?.let { _ -> account.decimal("money") }) }
                if (mid > 0 && au == null) {
                    val relation = repository.videoRelation(bvid)
                    mutableState.update { it.copy(liked = relation.flag("like"), paidCoins = relation.number("coin").toInt(), favorited = relation.flag("favorite")) }
                }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { /* Anonymous playback does not depend on account endpoints. */ }
            finally { mutableState.update { it.copy(loading = false) } }
        }
    }

    private fun action(block: suspend () -> Unit) {
        if (state.value.busy) return
        if (!state.value.loggedIn) { notice("账号未登录"); return }
        mutableState.update { it.copy(busy = true, notice = null) }
        actionJob = viewModelScope.launch {
            try { block() }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (failure: Exception) { notice(failure.message ?: "操作失败") }
            finally { mutableState.update { it.copy(busy = false) } }
        }
    }

    fun like() = action {
        val current = state.value
        val liked = !current.liked
        val message = if (current.au != null) requireNotNull(listener).like(current.au, liked) else {
            repository.likeVideo(current.bvid, liked)
            if (liked) "点赞成功" else "取消赞"
        }
        mutableState.update { it.copy(liked = liked, notice = message.takeIf(String::isNotEmpty)) }
    }

    fun showCoins() {
        val current = state.value
        if (!current.loggedIn) { notice("账号未登录"); return }
        if (current.paidCoins >= coinLimit(current.copyright)) { notice("达到投币上限啦~"); return }
        mutableState.update { it.copy(coinDialog = true, notice = if (it.balance != null && it.balance < 1) "硬币不足" else null) }
    }
    fun dismissCoins() = mutableState.update { it.copy(coinDialog = false) }
    fun payCoin(count: Int, alsoLike: Boolean) {
        if (count !in state.value.coinCounts) return
        dismissCoins()
        action {
            val current = state.value
            if (current.au != null) requireNotNull(listener).coin(current.au, count, alsoLike)
            else repository.coinVideo(current.bvid, count, alsoLike)
            mutableState.update { it.copy(
                paidCoins = it.paidCoins + count, liked = it.liked || alsoLike,
                balance = it.balance?.minus(count), notice = "投币成功",
            ) }
        }
    }
    fun triple() {
        if (state.value.hasTriple) { notice("已三连"); return }
        action {
            val current = state.value
            val response = if (current.au == null) repository.triple(current.bvid) else null
            val coinOk = response?.flag("coin") ?: requireNotNull(listener).triple(requireNotNull(current.au))
            val paid = if (coinOk && current.paidCoins == 0) 2 else current.paidCoins
            mutableState.update { it.copy(
                liked = it.liked || response?.flag("like") != false, favorited = it.favorited || response?.flag("fav") != false,
                paidCoins = paid, balance = it.balance?.minus(paid - current.paidCoins),
                notice = if (paid > 0) "三连成功" else "投币失败",
            ) }
        }
    }

    private suspend fun folders(current: VideoActionsState) =
        if (current.au == null) repository.favoriteFolderChoices(current.accountMid, current.aid)
        else repository.api.get(BiliEndpoints.favFolder, mapOf("up_mid" to current.accountMid, "rid" to current.au.oid, "type" to 12))

    private suspend fun favorite(current: VideoActionsState, add: List<Long>, remove: List<Long>) {
        if (current.au == null) repository.favorite(current.aid, add, remove)
        else repository.api.post(BiliEndpoints.favVideo, mapOf("resources" to "${current.au.oid}:12",
            "add_media_ids" to add.joinToString(","), "del_media_ids" to remove.joinToString(","), "platform" to "web"))
    }

    fun showFavorites(quick: Boolean = false, quickId: Long? = null) = action {
        val current = state.value
        val folders = folders(current).objects("list")
            .map { FavoriteChoice(it.number("id"), it.text("title"), it.number("fav_state") == 1L) }
        val original = folders.filter(FavoriteChoice::selected).map(FavoriteChoice::id).toSet()
        if (quick) {
            val target = folders.firstOrNull { it.id == quickId } ?: folders.firstOrNull()
            requireNotNull(target) { "暂无收藏夹" }
            favorite(current, if (current.favorited) emptyList() else listOf(target.id), if (current.favorited) original.toList() else emptyList())
            mutableState.update { it.copy(favorited = !current.favorited, notice = if (current.favorited) "取消收藏成功" else "收藏成功") }
        } else mutableState.update { it.copy(folders = folders, originalFolderIds = original, selectedFolderIds = original) }
    }

    fun toggleFolder(id: Long) = mutableState.update {
        if (it.busy || it.folders.orEmpty().none { folder -> folder.id == id }) it
        else it.copy(selectedFolderIds = if (id in it.selectedFolderIds) it.selectedFolderIds - id else it.selectedFolderIds + id)
    }
    fun dismissFavorites() = mutableState.update { it.copy(folders = null) }
    fun confirmFavorites() = action {
        val current = state.value
        val changes = favoriteChanges(current.originalFolderIds, current.selectedFolderIds)
        favorite(current, changes.added, changes.removed)
        val favorited = current.selectedFolderIds.isNotEmpty()
        mutableState.update { it.copy(folders = null, favorited = favorited, notice = if (favorited) "收藏成功" else "取消收藏成功") }
    }
    fun showCreateFolder() = mutableState.update { it.copy(createFolder = true, folderTitle = "", privateFolder = false) }
    fun dismissCreateFolder() = mutableState.update { it.copy(createFolder = false) }
    fun setFolderTitle(title: String) = mutableState.update { it.copy(folderTitle = title) }
    fun setPrivateFolder(private: Boolean) = mutableState.update { it.copy(privateFolder = private) }
    fun createFolder() = action {
        val current = state.value
        require(current.folderTitle.isNotBlank()) { "请输入收藏夹标题" }
        repository.addFavoriteFolder(current.folderTitle.trim(), isPrivate = current.privateFolder)
        val folders = folders(current).objects("list")
            .map { FavoriteChoice(it.number("id"), it.text("title"), it.number("fav_state") == 1L) }
        mutableState.update { it.copy(createFolder = false, folders = folders, notice = "新建成功") }
    }

    fun setMessage(message: String) = mutableState.update { it.copy(message = message) }

    fun setDanmakuMode(mode: Int) = mutableState.update { if (mode in listOf(1, 4, 5)) it.copy(danmakuMode = mode) else it }
    fun setDanmakuFontSize(size: Int) = mutableState.update { if (size in listOf(18, 25)) it.copy(danmakuFontSize = size) else it }
    fun setDanmakuColor(color: Int) = mutableState.update { if (color in 0..0xffffff) it.copy(danmakuColor = color) else it }
    fun sendDanmaku(cid: Long, positionMs: Long, bvid: String) = action {
        val current = state.value
        require(current.message.isNotBlank()) { "请输入弹幕" }
        val response = repository.sendDanmaku(cid, current.message, positionMs, bvid, current.danmakuColor, current.danmakuMode, current.danmakuFontSize)
        val sent = Danmaku(response.number("dmid").takeIf { it > 0 } ?: System.nanoTime(), positionMs, current.danmakuMode, current.danmakuColor, current.message, current.danmakuFontSize)
        mutableState.update { it.copy(message = "", sentDanmaku = sent, notice = "发送成功") }
    }
    fun showRepost() {
        if (!state.value.loggedIn) { notice("账号未登录"); return }
        mutableState.update { it.copy(repost = "") }
    }
    fun editRepost(text: String?) = mutableState.update { it.copy(repost = text) }
    fun repost() = action {
        val current = state.value
        val text = current.repost?.trim().orEmpty().ifEmpty { "转发动态" }
        val rid = current.au?.oid ?: current.aid
        val dynType = if (current.au != null) 256 else 8
        require(rid > 0) { "无法转发当前内容" }
        val body = buildJsonObject {
            putJsonObject("dyn_req") {
                putJsonObject("content") {
                    putJsonArray("contents") {
                        addJsonObject {
                            put("raw_text", text)
                            put("type", 1)
                            put("biz_id", "")
                        }
                    }
                }
                put("scene", 5)
            }
            putJsonObject("web_repost_src") {
                putJsonObject("revs_id") {
                    put("dyn_type", dynType)
                    put("rid", rid)
                }
            }
        }
        repository.api.postJson(
            BiliEndpoints.createDynamic,
            body,
            mapOf(
                "platform" to "web",
                "x-bili-device-req-json" to "{\"platform\":\"web\",\"device\":\"pc\"}",
                "x-bili-web-req-json" to "{\"spm_id\":\"333.999\"}",
            ),
        )
        mutableState.update { it.copy(repost = null, notice = "转发成功") }
    }
    fun clearNotice() = mutableState.update { it.copy(notice = null) }
    private fun notice(message: String) = mutableState.update { it.copy(notice = message) }

    companion object {
        fun factory(repository: BiliRepository): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T = VideoActionsViewModel(repository) as T
        }
    }
}
