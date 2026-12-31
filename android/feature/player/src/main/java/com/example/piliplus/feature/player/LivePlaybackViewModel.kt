package com.example.piliplus.feature.player

import androidx.lifecycle.ViewModel
import androidx.compose.ui.text.input.TextFieldValue
import androidx.lifecycle.viewModelScope
import com.example.piliplus.core.data.Account
import com.example.piliplus.core.data.AccountRole
import com.example.piliplus.core.data.AppPreferences
import com.example.piliplus.core.network.BiliApiClient
import com.example.piliplus.core.network.BiliRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.json.*
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

internal data class LiveStream(val uri: String, val format: String, val codec: String, val quality: Int, val qualities: List<Int>, val protocol: String = "") {
    val key: String get() = "$protocol/$format/$codec"
}

internal fun liveQualityLabel(quality: Int): String = when (quality) {
    80 -> "流畅"; 150 -> "高清"; 250 -> "超清"; 400 -> "蓝光"; 10000 -> "原画"
    15000 -> "2K"; 20000 -> "4K"; 25000 -> "4K 原画"; 30000 -> "杜比"; else -> quality.toString()
}

internal fun liveStreams(response: JsonObject): List<LiveStream> =
    response.obj("playurl_info").obj("playurl").objects("stream").flatMap { stream ->
        stream.objects("format").filter { it.text("format_name") in listOf("ts", "fmp4", "flv") }.flatMap { format ->
            format.objects("codec").flatMap { codec ->
                val quality = codec.number("current_qn").toInt()
                codec.objects("url_info").mapNotNull { host ->
                    if (host.text("host").isBlank() || codec.text("base_url").isBlank()) return@mapNotNull null
                    val uri = https(host.text("host") + codec.text("base_url") + host.text("extra"))
                    if (uri.toHttpUrlOrNull()?.scheme != "https") null else LiveStream(
                        uri, format.text("format_name"), codec.text("codec_name"), quality,
                        ((codec["accept_qn"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.intOrNull }.orEmpty() + quality).filter { it > 0 }.distinct(),
                        stream.text("protocol_name"),
                    )
                }
            }
        }
    }.distinctBy { it.key to it.uri }

internal data class LivePlaybackState(
    val info: JsonObject? = null,
    val roomId: Long = 0,
    val anchorId: Long = 0,
    val vertical: Boolean = false,
    val liveTime: Long? = null,
    val streams: List<LiveStream> = emptyList(),
    val qualityNames: Map<Int, String> = emptyMap(),
    val loading: Boolean = true,
    val error: String? = null,
    val chats: List<LiveRoomMessage> = emptyList(),
    val superChats: List<LiveSuperChat> = emptyList(),
    val fullscreenChat: LiveSuperChat? = null,
    val medal: JsonObject? = null,
    val hasMedal: Boolean = false,
    val pickingMedal: Boolean = false,
    val danmaku: List<Danmaku> = emptyList(),
    val draft: LiveMessageDraft = LiveMessageDraft(),
    val editorOpen: Boolean = false,
    val editorEmotes: Boolean = false,
    val sending: Boolean = false,
    val mainRoleKey: String? = null,
    val watchRoleKey: String? = null,
    val likeClicks: Int = 0,
    val report: LiveRoomMessage? = null,
    val reporting: Boolean = false,
    val emotes: List<JsonObject> = emptyList(),
    val emotesLoading: Boolean = false,
    val emotesError: String? = null,
    val title: String = "",
    val watched: String = "",
    val onlineCount: Long? = null,
    val notice: String? = null,
) {
    val signedIn get() = mainRoleKey != null
}

internal class LivePlaybackViewModel(
    private val repository: BiliRepository,
    private val roles: StateFlow<Map<AccountRole, Account?>>,
    private val apiForRole: (AccountRole, String?) -> BiliApiClient,
) : ViewModel() {
    private val mutableState = MutableStateFlow(LivePlaybackState())
    val state = mutableState.asStateFlow()
    private var request: Job? = null
    private var metadataRoomId = 0L
    private var chatJob: Job? = null
    private var chatToken: JsonObject? = null
    private var viewerJob: Job? = null
    private var medalJob: Job? = null
    private var historyJob: Job? = null
    private var expiryJob: Job? = null
    private val expired = mutableSetOf<LiveSuperChat>()
    private var options = AppPreferences()
    private var fullscreen = false
    private var visible = true
    private var oldestVisibleIndexFromEnd = 0
    private var sendJob: Job? = null
    private var shieldJob: Job? = null
    private var reportJob: Job? = null
    private var emotesJob: Job? = null
    private var likeTimer: Job? = null
    private var likeRequest: Job? = null
    private var mainMid = 0L
    private var watchMid = 0L
    var mainRepository: BiliRepository? = null
        private set
    private var returningFromMedals = false
    private var heartbeatRepository: BiliRepository? = null
    private var positionMs = 0L
    private var blockedWords: List<String> = emptyList()
    private var blockedUids: Set<Long> = emptySet()

    private val superChatEnabled get() = options.int("superChatType") != 2

    fun configure(preferences: AppPreferences, fullPlayer: Boolean, foreground: Boolean) {
        val wasEnabled = superChatEnabled
        options = preferences
        visible = foreground
        fullscreen = fullPlayer && preferences.bool("enableFullScreenSC", true)
        if (!superChatEnabled && wasEnabled) {
            historyJob?.cancel()
            expiryJob?.cancel()
            expired.clear()
            mutableState.update { it.copy(superChats = emptyList(), fullscreenChat = null,
                chats = it.chats.filterIsInstance<LiveChat>()) }
        } else if (superChatEnabled && !wasEnabled && chatJob != null) {
            loadSuperChats(state.value.roomId)
        }
        if (!fullscreen && state.value.fullscreenChat != null) mutableState.update { it.copy(fullscreenChat = null) }
        if (!visible && state.value.danmaku.isNotEmpty()) mutableState.update { it.copy(danmaku = emptyList()) }
    }

    init {
        viewModelScope.launch {
            roles.collect { accounts ->
                bindRoles(accounts[AccountRole.MAIN]?.takeUnless { it.needsLogin },
                    accounts[AccountRole.HEARTBEAT]?.takeUnless { it.needsLogin })
            }
        }
    }

    private fun bindRoles(main: Account?, watch: Account?) {
        val mainChanged = main?.roleKey != state.value.mainRoleKey
        val heartbeatChanged = watch?.roleKey != state.value.watchRoleKey
        if (!mainChanged && !heartbeatChanged && heartbeatRepository != null) return
        viewerJob?.cancel()
        medalJob?.cancel()
        likeTimer?.cancel()
        likeTimer = null
        likeRequest?.cancel()
        if (heartbeatChanged || heartbeatRepository == null) {
            watchMid = watch?.mid ?: 0L
            heartbeatRepository = BiliRepository(apiForRole(AccountRole.HEARTBEAT, watch?.roleKey))
        }
        blockedWords = emptyList()
        blockedUids = emptySet()
        mutableState.update { it.copy(watchRoleKey = watch?.roleKey, medal = null, hasMedal = false,
            pickingMedal = false, likeClicks = 0) }
        if (heartbeatChanged && state.value.roomId > 0) {
            val streaming = chatJob != null
            clearChat()
            if (streaming) onStreamPlaybackChanged(true)
        }
        if (!mainChanged) {
            if (state.value.roomId > 0) loadViewer(state.value.roomId)
            return
        }
        sendJob?.cancel()
        shieldJob?.cancel()
        reportJob?.cancel()
        emotesJob?.cancel()
        returningFromMedals = false
        mainMid = main?.mid ?: 0L
        mainRepository = main?.let { BiliRepository(apiForRole(AccountRole.MAIN, it.roleKey)) }
        mutableState.update {
            it.copy(mainRoleKey = main?.roleKey, likeClicks = 0, draft = LiveMessageDraft(), editorOpen = false,
                editorEmotes = false, sending = false, report = null, reporting = false, notice = null,
                emotes = emptyList(), emotesLoading = false, emotesError = null)
        }
        if (state.value.roomId > 0) loadViewer(state.value.roomId)
    }

    fun load(roomId: Long, quality: Int, force: Boolean = false, preferredStream: List<String> = emptyList(), onlyAudio: Boolean = false) {
        // The screen owns one model per room. Refreshes and quality changes are not new visits.
        if (request == null && roomId > 0) viewModelScope.launch { repository.reportLiveEntry(roomId) }
        request?.cancel()
        request = viewModelScope.launch {
            mutableState.update { it.copy(loading = true, error = null) }
            try {
                require(roomId > 0) { "直播链接缺少有效的直播间编号" }
                val info = state.value.info?.takeIf { roomId == metadataRoomId && !force } ?: try { repository.liveInfo(roomId) }
                    catch (cancelled: CancellationException) { throw cancelled }
                    catch (failure: Exception) { mutableState.update { it.copy(notice = failure.message ?: "直播信息加载失败") }; null }
                val resolved = info?.obj("room_info")?.number("room_id")?.takeIf { it > 0 } ?: roomId
                val response = repository.livePlayInfo(resolved, quality, onlyAudio)
                require(response.number("live_status", 1) == 1L) { "当前直播间未开播" }
                val streams = liveStreams(response).sortedBy { if (preferredStream.size == 3 &&
                    it.protocol == preferredStream[0] && it.format == preferredStream[1] && it.codec == preferredStream[2]) 0 else 1 }
                require(streams.isNotEmpty()) { "无法获取播放地址" }
                val actualRoom = response.number("room_id").takeIf { it > 0 } ?: resolved
                val names = response.obj("playurl_info").obj("playurl").objects("g_qn_desc").associate { it.number("qn").toInt() to it.text("desc") }
                if (info != null) metadataRoomId = roomId
                val anchor = response.number("uid").takeIf { it > 0 } ?: info?.obj("room_info")?.number("uid") ?: 0
                val changedRoom = actualRoom != state.value.roomId
                if (changedRoom) clearChat()
                mutableState.update { it.copy(info = info, roomId = actualRoom, anchorId = anchor, streams = streams, qualityNames = names,
                    vertical = (response["is_portrait"] as? JsonPrimitive)?.booleanOrNull == true,
                    liveTime = (response["live_time"] as? JsonPrimitive)?.longOrNull,
                    title = info?.obj("room_info")?.text("title").orEmpty(), watched = info?.obj("watched_show")?.text("text_large").orEmpty(), loading = false, error = null) }
                if (changedRoom) loadViewer(actualRoom, initial = true)
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (failure: Exception) { mutableState.update { it.copy(loading = false, error = failure.message ?: "直播地址加载失败") } }
        }
    }

    private fun stopChat() {
        chatJob?.cancel()
        chatJob = null
    }

    fun onRoomCovered() {
        stopChat()
        mutableState.update { it.copy(danmaku = emptyList()) }
    }

    private fun clearChat() {
        stopChat()
        chatToken = null
        medalJob?.cancel()
        historyJob?.cancel()
        expiryJob?.cancel()
        expired.clear()
        oldestVisibleIndexFromEnd = 0
        mutableState.update { it.copy(chats = emptyList(), danmaku = emptyList(), superChats = emptyList(), fullscreenChat = null) }
    }

    fun onStreamPlaybackChanged(playing: Boolean) {
        if (!playing) return stopChat()
        val roomId = state.value.roomId
        if (roomId <= 0 || chatJob != null) return
        val reader = heartbeatRepository ?: return
        val owner = state.value.watchRoleKey
        fun current() = roles.value[AccountRole.HEARTBEAT]?.takeUnless { it.needsLogin }?.roleKey == owner
        val connection = LiveDanmakuClient(reader, roomId, watchMid, ::current)
        val prefetch = state.value.chats.isEmpty()
        if (prefetch && superChatEnabled && state.value.superChats.isEmpty()) loadSuperChats(roomId)
        chatJob = viewModelScope.launch {
            coroutineScope {
                launch(start = CoroutineStart.UNDISPATCHED) { connection.events.collect { if (current()) onLiveEvent(it) } }
                launch {
                    if (prefetch) try {
                        val history = liveHistory(reader.liveDanmakuHistory(roomId)).filterNot(::blocked)
                        ensureActive()
                        if (current()) mutableState.update { it.copy(chats = it.chats + history) }
                    } catch (cancelled: CancellationException) { throw cancelled }
                    catch (_: Exception) { }
                }
                val token = chatToken ?: try {
                    reader.liveDanmakuToken(roomId).also {
                        ensureActive()
                        if (!current()) return@coroutineScope
                        chatToken = it
                    }
                } catch (cancelled: CancellationException) { throw cancelled }
                catch (_: Exception) { return@coroutineScope }
                connection.connect(token)?.let { failure ->
                    ensureActive()
                    if (current()) mutableState.update { it.copy(notice = failure) }
                }
            }
        }
    }

    private fun loadSuperChats(roomId: Long) {
        historyJob?.cancel()
        val reader = heartbeatRepository ?: return
        historyJob = viewModelScope.launch {
            try {
                val history = reader.liveSuperChatHistory(roomId, options.bool("showMedal", true))
                ensureActive()
                mutableState.update { it.copy(superChats = it.superChats + history) }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { /* Flutter leaves the live stream running when history is unavailable. */ }
        }
    }

    fun onLiveEvent(message: JsonObject, now: Long = System.currentTimeMillis() / 1000) {
        when (message.text("cmd")) {
            "DANMU_MSG" -> liveChat(message)?.let(::addChat)
            "ROOM_CHANGE" -> mutableState.update { it.copy(title = message.obj("data").text("title", it.title)) }
            "WATCHED_CHANGE" -> mutableState.update { it.copy(watched = message.obj("data").text("text_large", it.watched)) }
            "ONLINE_RANK_COUNT" -> mutableState.update { it.copy(onlineCount = message.obj("data").number("count")) }
            "SUPER_CHAT_MESSAGE" -> {
                if (!superChatEnabled || state.value.roomId <= 0) return
                val item = liveSuperChat(message, state.value.roomId, options.bool("showMedal", true)) ?: return
                mutableState.update {
                    it.copy(chats = appendChat(it.chats, item), superChats = listOf(item) + it.superChats,
                        fullscreenChat = if (fullscreen && visible) item.copy(endTime = minOf(item.endTime, now + 10))
                            else it.fullscreenChat)
                }
            }
            "MESSAGEBOX_USER_MEDAL_CHANGE" -> {
                if (mainRepository == null) return
                val medal = message.obj("data")["uinfo_medal"] as? JsonObject ?: return
                val target = state.value.medal?.number("ruid") ?: state.value.anchorId
                if (target > 0 && medal.number("ruid") == target) mutableState.update { it.copy(medal = medal) }
            }
        }
    }

    fun expireSuperChat(item: LiveSuperChat) {
        if (options.int("superChatType") != 0) return
        expired += item
        expiryJob?.cancel()
        expiryJob = viewModelScope.launch {
            delay(300)
            if (options.int("superChatType") == 0) mutableState.update { it.copy(superChats = it.superChats - expired) }
            expired.clear()
        }
    }

    fun dismissFullscreenChat(item: LiveSuperChat) {
        mutableState.update { if (it.fullscreenChat === item) it.copy(fullscreenChat = null) else it }
    }

    private fun viewerRolesCurrent(): Boolean {
        val accounts = roles.value
        return accounts[AccountRole.MAIN]?.takeUnless { it.needsLogin }?.roleKey == state.value.mainRoleKey &&
            accounts[AccountRole.HEARTBEAT]?.takeUnless { it.needsLogin }?.roleKey == state.value.watchRoleKey
    }

    private fun loadViewer(roomId: Long, initial: Boolean = false) {
        viewerJob?.cancel()
        if (mainRepository == null) return
        val bound = heartbeatRepository ?: return
        viewerJob = viewModelScope.launch {
            try {
                val info = bound.liveViewerInfo(roomId)
                ensureActive()
                if (!viewerRolesCurrent()) return@launch
                (info["medal"] as? JsonObject)?.let { applyViewerMedal(it, initial) }
                val shield = info.obj("shield_info")
                blockedWords = (shield["keyword_list"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.orEmpty()
                blockedUids = shield.objects("shield_user_list").map { it.number("uid") }.toSet()
                mutableState.update {
                    val blockedIds = it.chats.filterIsInstance<LiveChat>().filter(::blocked).map(LiveChat::id).toSet()
                    it.copy(chats = it.chats.filterNot { chat -> chat is LiveChat && blocked(chat) },
                        danmaku = it.danmaku.filterNot { dm -> dm.id in blockedIds || blockedWords.any { word -> word.isNotBlank() && dm.text.contains(word) } })
                }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { }
        }
    }

    private fun applyViewerMedal(data: JsonObject, initial: Boolean) {
        val bound = mainRepository ?: return
        val current = data["curr_show"] as? JsonObject
        val lookup = data["lookup_v2"] as? JsonObject
        val worn = data["curr_weared_v2"] as? JsonObject
        val available = data["up_medal"]?.let { it != JsonNull } == true
        val autoWear = initial && options.bool("autoWearMedal") && lookup != null && lookup["ruid"] != worn?.get("ruid")
        mutableState.update { it.copy(hasMedal = available, medal = if (autoWear) it.medal else current) }
        if (!autoWear || lookup == null) return
        medalJob?.cancel()
        medalJob = viewModelScope.launch {
            val selected = try {
                val candidate = if (lookup.number("id") != 0L) lookup else {
                    bound.liveUserMedal(mainMid, state.value.anchorId).obj("lookup_v2")
                }
                ensureActive()
                if (!viewerRolesCurrent()) return@launch
                val id = candidate.number("id")
                if (id > 0) {
                    bound.wearFansMedal(id)
                    candidate
                } else current
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { current }
            ensureActive()
            if (viewerRolesCurrent()) mutableState.update { it.copy(medal = selected) }
        }
    }

    fun refreshMedal(requestedId: Long? = null) {
        val bound = mainRepository ?: return
        val anchor = state.value.anchorId
        if (mainMid <= 0 || anchor <= 0) return
        medalJob?.cancel()
        medalJob = viewModelScope.launch {
            try {
                val data = bound.liveUserMedal(mainMid, anchor)
                ensureActive()
                val current = data["curr_show"] as? JsonObject
                val mismatch = requestedId != null && current != null && current.number("id") != requestedId
                mutableState.update { it.copy(medal = current, hasMedal = data["up_medal"]?.let { value -> value != JsonNull } == true,
                    notice = if (mismatch) "该直播间不支持展示其他粉丝牌" else it.notice) }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { /* Keep the last displayed medal. */ }
        }
    }

    fun openMedals() {
        if (mainRepository == null) return
        refreshMedal()
        mutableState.update { it.copy(pickingMedal = true) }
    }

    fun closeMedals() = mutableState.update { it.copy(pickingMedal = false) }

    fun manageMedals() { returningFromMedals = true }

    fun onResume() {
        if (returningFromMedals) {
            returningFromMedals = false
            refreshMedal()
        }
    }

    private fun blocked(chat: LiveChat): Boolean = chat.uid in blockedUids || blockedWords.any { it.isNotBlank() && chat.text.contains(it) }
    fun onChatViewport(oldest: Int) { oldestVisibleIndexFromEnd = oldest }

    private fun appendChat(chats: List<LiveRoomMessage>, item: LiveRoomMessage): List<LiveRoomMessage> {
        val canTrim = chats.size > 550 && 500 - 1 - oldestVisibleIndexFromEnd > 200
        return (if (canTrim) chats.takeLast(500) else chats) + item
    }

    private fun addChat(chat: LiveChat) {
        if (blocked(chat)) return
        val row = chat.copy(id = chat.id.takeIf { it > 0 } ?: System.nanoTime())
        val entry = Danmaku(row.id, positionMs, chat.mode, chat.color, chat.text)
        mutableState.update { it.copy(chats = appendChat(it.chats, row),
            danmaku = if (visible) (it.danmaku + entry).takeLast(500) else it.danmaku) }
    }
    fun onPosition(value: Long) { positionMs = value }

    fun likePress(): Boolean {
        if (mainRepository == null) {
            mutableState.update { it.copy(notice = "账号未登录") }
            return false
        }
        likeTimer?.cancel()
        likeTimer = null
        mutableState.update { it.copy(likeClicks = it.likeClicks + 1) }
        return true
    }

    fun likeRelease() {
        if (state.value.likeClicks == 0 || likeTimer?.isActive == true) return
        likeTimer = viewModelScope.launch {
            delay(800)
            likeRequest?.join()
            likeTimer = null
            val current = state.value
            val bound = heartbeatRepository
            if (mainRepository == null || bound == null || current.roomId <= 0 || mainMid <= 0) {
                mutableState.update { it.copy(likeClicks = 0) }
                return@launch
            }
            val mid = mainMid
            val anchor = current.info?.obj("room_info")?.number("uid")?.takeIf { it > 0 }
            likeRequest = viewModelScope.launch {
                val notice = try {
                    bound.likeLiveRoom(current.roomId, mid, anchor, current.likeClicks)
                    "点赞成功"
                } catch (cancelled: CancellationException) { throw cancelled }
                catch (failure: Exception) { failure.message ?: "点赞失败" }
                ensureActive()
                if (heartbeatRepository === bound) mutableState.update {
                    it.copy(likeClicks = it.likeClicks - current.likeClicks, notice = notice)
                }
            }
        }
    }

    fun openEditor(emotes: Boolean = false) {
        if (mainRepository == null) {
            mutableState.update { it.copy(notice = "账号未登录") }
            return
        }
        refreshMedal()
        mutableState.update { it.copy(editorOpen = true, editorEmotes = emotes) }
        if (emotes) loadEmotes()
    }

    fun closeEditor() {
        emotesJob?.cancel()
        mutableState.update { it.copy(editorOpen = false, editorEmotes = false,
            emotes = emptyList(), emotesLoading = false, emotesError = null) }
    }

    fun showEmotes(show: Boolean) {
        mutableState.update { it.copy(editorEmotes = show) }
        if (show) loadEmotes()
    }

    fun loadEmotes() {
        val bound = mainRepository ?: return
        val current = state.value
        if (!current.editorOpen || current.roomId <= 0 || current.emotesLoading || current.emotes.isNotEmpty()) return
        mutableState.update { it.copy(emotesLoading = true, emotesError = null) }
        emotesJob = viewModelScope.launch {
            try {
                val packages = bound.liveEmoticons(current.roomId).objects("data")
                ensureActive()
                mutableState.update { it.copy(emotes = packages, emotesLoading = false) }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (failure: Exception) {
                ensureActive()
                mutableState.update { it.copy(emotesLoading = false, emotesError = failure.message ?: "表情加载失败") }
            }
        }
    }

    fun replyTo(chat: LiveChat) {
        if (mainRepository == null || chat.menuUserId == 0L) return
        mutableState.update { it.copy(draft = LiveMessageDraft.replyingTo(chat)) }
        openEditor()
    }

    fun editDraft(value: TextFieldValue) = mutableState.update { it.copy(draft = it.draft.edit(value)) }
    fun addEmote(emote: JsonObject) = mutableState.update { it.copy(draft = it.draft.insertEmote(emote)) }
    fun clearDraft() = mutableState.update { it.copy(draft = LiveMessageDraft()) }

    fun sendDanmaku() = send(state.value.draft.message, uniqueEmote = false)

    fun sendUniqueEmote(emote: JsonObject) = send(emote.text("emoticon_unique"), uniqueEmote = true)

    private fun send(message: String, uniqueEmote: Boolean) {
        val bound = mainRepository ?: return
        val current = state.value
        if (current.sending || current.roomId <= 0 || (if (uniqueEmote) message.isEmpty() else !current.draft.canSend)) return
        val reply = current.draft.reply.takeUnless { uniqueEmote }
        mutableState.update { it.copy(sending = true) }
        sendJob = viewModelScope.launch {
            try {
                bound.sendLiveDanmaku(current.roomId, message, reply?.menuUserId ?: 0L, reply?.extra?.text("id").orEmpty(), uniqueEmote)
                ensureActive()
                closeEditor()
                mutableState.update { it.copy(draft = LiveMessageDraft(), notice = "发送成功") }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (failure: Exception) { ensureActive(); mutableState.update { it.copy(notice = failure.message ?: "发送失败") } }
            finally { if (mainRepository === bound) mutableState.update { it.copy(sending = false) } }
        }
    }

    fun shieldSender(chat: LiveChat) {
        val bound = mainRepository ?: return
        val roomId = state.value.roomId
        if (roomId <= 0 || chat.menuUserId == 0L || shieldJob?.isActive == true) return
        shieldJob = viewModelScope.launch {
            try {
                bound.shieldLiveSender(roomId, chat.menuUserId)
                ensureActive()
                mutableState.update { it.copy(notice = "屏蔽成功") }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (failure: Exception) { ensureActive(); mutableState.update { it.copy(notice = failure.message ?: "屏蔽失败") } }
        }
    }

    fun openReport(chat: LiveRoomMessage) {
        if (mainRepository == null) {
            mutableState.update { it.copy(notice = "账号未登录") }
            return
        }
        if (chat is LiveChat && chat.menuUserId == 0L || chat is LiveSuperChat && chat.roomId != state.value.roomId) return
        if (!state.value.reporting) mutableState.update { it.copy(report = chat) }
    }

    fun closeReport() = mutableState.update { if (it.reporting) it else it.copy(report = null) }

    fun report(reasonId: Int) {
        val bound = mainRepository ?: return
        val current = state.value
        val chat = current.report ?: return
        val reason = liveReportReasons[reasonId] ?: return
        if (current.roomId <= 0 || current.reporting) return
        mutableState.update { it.copy(reporting = true) }
        reportJob = viewModelScope.launch {
            try {
                when (chat) {
                    is LiveChat -> bound.reportLiveDanmaku(current.roomId, chat.text, chat.extra, reasonId, reason)
                    is LiveSuperChat -> bound.reportLiveSuperChat(current.roomId, chat.id, chat.uid, chat.message, reason, chat.ts, chat.token)
                }
                ensureActive()
                mutableState.update { it.copy(report = null, notice = "举报成功") }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (failure: Exception) { ensureActive(); mutableState.update { it.copy(notice = failure.message ?: "举报失败") } }
            finally { if (mainRepository === bound) mutableState.update { it.copy(reporting = false) } }
        }
    }
    fun clearNotice() = mutableState.update { it.copy(notice = null) }
    fun dismissError() = mutableState.update { it.copy(error = null) }

    override fun onCleared() { stopChat(); super.onCleared() }
}

internal val liveReportReasons = linkedMapOf(
    1 to "违法违规", 2 to "低俗色情", 3 to "垃圾广告", 4 to "辱骂引战", 5 to "政治敏感", 6 to "青少年不良信息", 0 to "其他",
)
