package com.example.piliplus.feature.player

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.piliplus.core.network.ApiException
import com.example.piliplus.core.network.BiliEndpoints
import com.example.piliplus.core.network.BiliRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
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
internal fun favoriteResource(episodeId: Long?, aid: Long, audioOid: Long?): Pair<Long, Int> =
    when {
        episodeId != null -> episodeId to 24
        audioOid != null -> audioOid to 12
        else -> aid to 2
    }

internal data class FavoriteChoice(
    val id: Long, val title: String, val selected: Boolean, val attr: Long = 0, val mediaCount: Long = 0,
)
internal fun favoriteFolderIsFull(attr: Long, count: Long): Boolean =
    count >= (if (attr and 2L == 0L) 50_000 else 1_000)

internal data class FavoriteDraft(
    val mid: Long, val rid: Long, val type: Int, val added: Set<Long>, val removed: Set<Long>,
    val owner: String?,
) : java.io.Serializable {
    fun targets(state: VideoActionsState) = owner == state.folderOwner && mid > 0 && state.resource == (rid to type)

    fun matches(state: VideoActionsState) = targets(state) && mid == state.accountMid

    fun restore(state: VideoActionsState, raw: String?): VideoActionsState {
        if (!matches(state)) return state
        var restored = state
        for (id in added - state.selectedFolderIds) restored = restored.toggleFavoriteFolder(id)
        for (id in removed.intersect(state.selectedFolderIds)) restored = restored.toggleFavoriteFolder(id)
        return if (raw == null) restored else restored.withCreatedFolder(raw)
    }
}

internal fun VideoActionsState.toggleFavoriteFolder(id: Long): VideoActionsState {
    val folder = folders.orEmpty().firstOrNull { it.id == id } ?: return this
    val selected = id in selectedFolderIds
    if (!selected && favoriteFolderIsFull(folder.attr, folder.mediaCount)) return this
    return copy(
        selectedFolderIds = if (selected) selectedFolderIds - id else selectedFolderIds + id,
        folders = folders?.map { item ->
            if (item.id != id) item else item.copy(mediaCount = (item.mediaCount + if (selected) -1 else 1).coerceAtLeast(0))
        },
    )
}

internal data class VideoActionsState(
    val bvid: String = "",
    val aid: Long = 0,
    val copyright: Int = 1,
    val accountMid: Long = 0,
    val navError: String? = null,
    val folderOwner: String? = null,
    val liked: Boolean = false,
    val paidCoins: Int = 0,
    val favorited: Boolean = false,
    val initiallyFavorited: Boolean = false,
    val loadingFolders: Boolean = false,
    val folderError: String? = null,
    val balance: Double? = null,
    val loading: Boolean = true,
    val busy: Boolean = false,
    val coinDialog: Any? = null,
    val folders: List<FavoriteChoice>? = null,
    val selectedFolderIds: Set<Long> = emptySet(),
    val message: String = "",
    val danmakuMode: Int = 1,
    val danmakuFontSize: Int = 25,
    val danmakuColor: Int = 0xffffff,
    val sentDanmaku: Danmaku? = null,
    val notice: String? = null,
    val au: AuItem? = null,
    val auStat: JsonObject? = null,
    val episodeId: Long? = null,
    val repost: String? = null,
    // Copies keep this binding. Returning to the same song starts a new one.
    val binding: Any = Any(),
) {
    val hasTriple: Boolean get() = liked && paidCoins > 0 && favorited
    val loggedIn: Boolean get() = accountMid > 0
    val resource get() = favoriteResource(episodeId, aid, au?.oid)
    fun favoriteDraft(): FavoriteDraft {
        val added = linkedSetOf<Long>()
        val removed = linkedSetOf<Long>()
        for (folder in folders.orEmpty()) {
            val selected = folder.id in selectedFolderIds
            if (selected && !folder.selected) added += folder.id
            if (!selected && folder.selected) removed += folder.id
        }
        val (rid, type) = resource
        return FavoriteDraft(accountMid, rid, type, added, removed, folderOwner)
    }
    fun favoriteCount(count: Long, audio: Boolean = false): String {
        val initial = if (initiallyFavorited && !audio) count.coerceAtLeast(1) else count
        return mediaCount(initial + (if (favorited) 1 else 0) - (if (initiallyFavorited) 1 else 0))
    }
    val coinCounts: List<Int> get() = availableCoinCounts(copyright, paidCoins, balance)

    fun withCreatedFolder(raw: String): VideoActionsState {
        val current = folders ?: return this
        val folder = (runCatching { Json.parseToJsonElement(raw) }.getOrNull() as? JsonObject) ?: return this
        val id = folder.number("id", folder.number("media_id"))
        if (id <= 0 || id in selectedFolderIds) return this
        if (current.any { it.id == id }) return toggleFavoriteFolder(id)
        val updated = current.toMutableList()
        updated.add(minOf(1, updated.size), FavoriteChoice(
            id, folder.text("title"), selected = false, attr = folder.number("attr"), mediaCount = 1,
        ))
        return copy(folders = updated, selectedFolderIds = selectedFolderIds + id)
    }
}

internal class VideoActionsViewModel(
    private val repository: BiliRepository,
    private val folderOwner: String?,
    val ownsMain: () -> Boolean,
) : ViewModel() {
    private val mutableState = MutableStateFlow(VideoActionsState())
    val state = mutableState.asStateFlow()
    private var loadJob: Job? = null
    private var actionJob: Job? = null
    private var listener: AudioListenerRepository? = null
    private data class AuActions(val stat: JsonObject, val liked: Boolean, val coins: Int, val favorite: Boolean)
    private val songs = mutableMapOf<Long, AuActions?>()

    fun forMedia(rendered: VideoActionsState): VideoActionsViewModel? {
        val current = state.value
        return takeIf { rendered.binding === current.binding && rendered.coinDialog === current.coinDialog && ownsMain() }
    }

    fun bind(bvid: String, aid: Long, copyright: Int, au: AuItem? = null, audio: AudioListenerRepository? = null,
        episodeId: Long? = null, auOwned: Boolean = false) {
        val old = state.value
        if (!ownsMain()) return
        val same = bvid == old.bvid && aid == old.aid && au == old.au && episodeId == old.episodeId
        if (same && (old.loading || old.busy || old.folders != null)) return
        if (same && old.navError == null && (au == null || old.auStat != null)) return
        if (old.au != null && old.auStat != null) {
            // Cancelling a write cannot tell us whether it reached the server. Recheck before the next action.
            songs[old.au.oid] = if (old.busy) null else AuActions(old.auStat, old.liked, old.paidCoins, old.favorited)
        }
        loadJob?.cancel(); actionJob?.cancel()
        listener = audio
        mutableState.value = if (same && old.navError != null) old.copy(loading = true, navError = null)
            else VideoActionsState(bvid = bvid, aid = aid, copyright = copyright, au = au, episodeId = episodeId,
                folderOwner = folderOwner)
        loadJob = viewModelScope.launch {
            try {
                val account = repository.nav()
                if (!isActive || !ownsMain()) return@launch
                val mid = account.number("mid")
                mutableState.update { it.copy(accountMid = mid, balance = account["money"]?.let { _ -> account.decimal("money") }) }
                if (mid > 0 && au != null) {
                    // Playback survives a role switch. Only the new MAIN can supply its own interaction flags.
                    val saved = songs[au.oid]
                    val initial = au.stat.takeIf { auOwned && au.oid !in songs }
                    val stat = saved?.stat ?: initial
                        ?: requireNotNull(audio).playlist(au.oid, null, 1).items.firstOrNull { it.oid == au.oid }?.stat
                        ?: error("播放列表中未找到该音频")
                    if (!isActive || !ownsMain()) return@launch
                    mutableState.update { it.copy(
                        auStat = stat, liked = saved?.liked ?: stat.flag("hasLike"),
                        paidCoins = saved?.coins ?: if (stat.flag("hasCoin")) 2 else 0,
                        favorited = saved?.favorite ?: stat.flag("hasFav"), initiallyFavorited = stat.flag("hasFav"),
                    ) }
                } else if (mid > 0) {
                    val relation = if (episodeId == null) repository.videoRelation(bvid)
                        else repository.api.get(BiliEndpoints.pgcLikeCoinFav, mapOf("ep_id" to episodeId))
                    if (!isActive || !ownsMain()) return@launch
                    val favorite = relation.flag("favorite")
                    mutableState.update { it.copy(
                        liked = relation.flag("like"), favorited = favorite, initiallyFavorited = favorite,
                        paidCoins = relation.number(if (episodeId == null) "coin" else "coin_number").toInt(),
                    ) }
                }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (failure: Exception) {
                if (!isActive || !ownsMain()) return@launch
                if (!state.value.loggedIn && (failure as? ApiException)?.code != -101) {
                    mutableState.update { it.copy(navError = failure.message ?: "加载失败") }
                } else if (au != null && state.value.loggedIn) notice(failure.message ?: "播放列表加载失败")
            }
            finally { if (isActive) mutableState.update { it.copy(loading = false) } }
        }
    }

    private fun canAct(requireAuStat: Boolean = true): Boolean {
        val current = state.value
        if (!ownsMain() || current.busy || current.au != null && current.loading) return false
        if (!current.loggedIn) { notice("账号未登录"); return false }
        if (requireAuStat && current.au != null && current.auStat == null) {
            bind(current.bvid, current.aid, current.copyright, current.au, listener)
            return false
        }
        return true
    }

    private fun action(requireAuStat: Boolean = true, block: suspend () -> Unit) {
        if (!canAct(requireAuStat)) return
        mutableState.update { it.copy(busy = true, notice = null) }
        actionJob = viewModelScope.launch {
            try { block() }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (failure: Exception) { if (ownsMain()) notice(failure.message ?: "操作失败") }
            finally { if (isActive) mutableState.update { it.copy(busy = false) } }
        }
    }

    fun like() = action {
        val current = state.value
        val liked = !current.liked
        val message = if (current.au != null) requireNotNull(listener).like(current.au, liked) else {
            repository.likeVideo(current.bvid, liked)
            if (liked) "点赞成功" else "取消赞"
        }
        if (ownsMain()) mutableState.update { it.copy(liked = liked, notice = message.takeIf(String::isNotEmpty)) }
    }

    fun showCoins() {
        val current = state.value
        if (!canAct()) return
        if (current.paidCoins >= coinLimit(current.copyright)) { notice("达到投币上限啦~"); return }
        mutableState.update { it.copy(coinDialog = Any(), notice = if (it.balance != null && it.balance < 1) "硬币不足" else null) }
    }
    fun dismissCoins() = mutableState.update { it.copy(coinDialog = null) }
    fun payCoin(count: Int, alsoLike: Boolean) {
        val dialog = state.value
        if (dialog.coinDialog == null || count !in dialog.coinCounts) return
        dismissCoins()
        action {
            val current = state.value
            if (current.au != null) requireNotNull(listener).coin(current.au, count, alsoLike)
            else repository.coinVideo(current.bvid, count, alsoLike)
            if (!ownsMain()) return@action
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
            if (!ownsMain()) return@action
            val paid = if (coinOk && current.paidCoins == 0) 2 else current.paidCoins
            mutableState.update { it.copy(
                liked = it.liked || response?.flag("like") != false, favorited = it.favorited || response?.flag("fav") != false,
                paidCoins = paid, balance = it.balance?.minus(paid - current.paidCoins),
                notice = if (paid > 0) "三连成功" else "投币失败",
            ) }
        }
    }

    fun showFavorites(quick: Boolean = false, quickId: Long? = null, clearInvalidId: (Long) -> Unit = {}) = action(requireAuStat = false) {
        val current = state.value
        val (rid, type) = current.resource
        if (!quick) mutableState.update { it.copy(folders = emptyList(), loadingFolders = true, folderError = null) }
        val folders = try {
            repository.favoriteFolderChoices(current.accountMid, rid, type).objects("list").map {
                FavoriteChoice(it.number("id"), it.text("title"), it.number("fav_state") == 1L,
                    it.number("attr"), it.number("media_count"))
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            if (!currentCoroutineContext().isActive || !ownsMain()) return@action
            if (quick) throw failure
            mutableState.update { it.copy(loadingFolders = false, folderError = failure.message ?: "加载失败") }
            return@action
        }
        if (!currentCoroutineContext().isActive || !ownsMain()) return@action
        if (quick) {
            // An AU playlist can outlive MAIN. Its cached star cannot decide a new account's write.
            val wasFavorite = if (current.au == null) current.favorited else folders.any(FavoriteChoice::selected)
            if (wasFavorite) repository.unfavoriteAll(rid, type)
            else {
                val target = folders.firstOrNull { it.id == quickId }
                if (quickId != null && target == null) clearInvalidId(quickId)
                val folder = requireNotNull(target ?: folders.firstOrNull()) { "暂无收藏夹" }
                repository.favorite(rid, listOf(folder.id), type = type)
            }
            if (ownsMain()) mutableState.update { it.copy(favorited = !wasFavorite, notice = if (wasFavorite) "取消收藏成功" else "收藏成功") }
        } else {
            mutableState.update { it.copy(folders = folders, loadingFolders = false,
                selectedFolderIds = folders.filter(FavoriteChoice::selected).mapTo(mutableSetOf(), FavoriteChoice::id)) }
        }
    }

    fun toggleFolder(id: Long) = mutableState.update {
        if (it.busy) it else it.toggleFavoriteFolder(id)
    }
    fun dismissFavorites() {
        if (state.value.loadingFolders) actionJob?.cancel()
        mutableState.update { it.copy(folders = null, busy = it.busy && !it.loadingFolders,
            loadingFolders = false, folderError = null) }
    }
    fun confirmFavorites() = action(requireAuStat = false) {
        val current = state.value
        if (current.folders == null || current.folderError != null) return@action
        val draft = current.favoriteDraft()
        repository.favorite(draft.rid, draft.added.toList(), draft.removed.toList(), draft.type)
        if (!ownsMain()) return@action
        val favorited = current.selectedFolderIds.isNotEmpty()
        mutableState.update { it.copy(folders = null, favorited = favorited, notice = if (favorited) "收藏成功" else "取消收藏成功") }
    }
    fun retryFavorites() {
        val current = state.value
        if (current.navError != null) {
            bind(current.bvid, current.aid, current.copyright, current.au, listener, current.episodeId)
        } else if (current.folderError != null) showFavorites()
    }

    // Consume a return only after restoring it or establishing that it belongs elsewhere.
    fun applyCreatedFolder(raw: String?, draft: FavoriteDraft): Boolean {
        val current = state.value
        if (!ownsMain() || current.loading || current.busy) return false
        if (!draft.targets(current)) return true
        if (current.navError != null) return false
        if (!draft.matches(current)) return true
        if (current.folderError != null) return false
        if (current.folders == null) {
            showFavorites()
            return false
        }
        mutableState.update { draft.restore(it, raw) }
        return true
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
}
