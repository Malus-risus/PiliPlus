package com.example.piliplus.feature.player

import android.content.Context
import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.outlined.StarBorder
import androidx.compose.material.icons.outlined.IosShare
import androidx.compose.material.icons.outlined.Timer
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaController
import com.example.piliplus.core.data.PreferenceBox
import com.example.piliplus.core.data.SettingsRepository
import com.example.piliplus.core.designsystem.PiliDarkColors
import com.example.piliplus.core.designsystem.PiliPlusTheme
import com.example.piliplus.core.network.BiliApiClient
import com.example.piliplus.core.network.BiliEndpoints
import com.example.piliplus.core.network.BiliRepository
import com.example.piliplus.core.network.avToBv
import kotlinx.coroutines.*
import kotlinx.serialization.json.*

// A member page can take the video out of composition while the thread stays open.
private class VideoThreadOwner : ViewModel(), ViewModelStoreOwner {
    override val viewModelStore = ViewModelStore()
    var ugcReplyArgs by mutableStateOf<Pair<String, Map<String, String>>?>(null)
    override fun onCleared() = viewModelStore.clear()
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@UnstableApi
@Composable
fun VideoScreen(
    repository: BiliRepository,
    bvid: String,
    settingsRepository: SettingsRepository,
    videoDanmaku: VideoDanmakuRepository,
    onManageDanmaku: () -> Unit,
    onBack: () -> Unit = {},
    onHome: () -> Unit,
    onVideo: (String) -> Unit = {},
    onUploader: (Long) -> Unit = {},
    replies: @Composable (Map<String, String>, LazyListState, (Int) -> Unit, () -> Long, suspend () -> android.graphics.Bitmap?, (Map<String, String>) -> Unit) -> Unit,
    replyThread: @Composable (Map<String, String>, Map<String, String>, () -> Long, () -> Unit) -> Unit,
    episodeId: Long? = null,
    cid: Long? = null,
    page: Int? = null,
    startMs: Long? = null,
    aid: Long? = null,
    progressStore: PlaybackProgressStore? = null,
    onAudio: (String, Long, Long?) -> Unit = { _, _, _ -> },
    preferences: PlayerPreferences = PlayerPreferences(),
    modifier: Modifier = Modifier,
    seasonId: Long? = null,
    pugvAid: Long? = null,
    pugv: Boolean? = null,
    mediaCover: @Composable (JsonObject, () -> Unit, () -> Unit) -> Unit,
    mediaArguments: Map<String, String> = emptyMap(),
    mediaQueueApi: BiliApiClient? = null,
    onNotice: (String) -> Unit = {},
    accountId: String? = null,
    onCreateFavoriteFolder: (() -> Unit)? = null,
    folderResult: Map<String, String>? = null,
    onFolderResultConsumed: () -> Unit = {},
    seasonAccounts: SeasonAccounts = SeasonAccounts(accountId, accountId),
    folderOwner: String? = seasonAccounts.mainKey,
    ownsMain: (String?) -> Boolean = { it == null },
    apiWhileMain: (String?) -> BiliApiClient = { repository.api.boundTo(BiliEndpoints.addFavPugv) },
    shareToMessage: (@Composable (JsonObject, () -> Unit) -> Unit)? = null,
    shareToDynamic: (@Composable (VideoDynamicShare, () -> Unit) -> Unit)? = null,
    courseImage: @Composable (String, Modifier, Boolean) -> Unit = { url, imageModifier, _ ->
        coil3.compose.AsyncImage(https(url), null, imageModifier, contentScale = androidx.compose.ui.layout.ContentScale.Crop)
    },
) {
    val context = LocalContext.current
    val settingsModel: PlayerSettingsViewModel = viewModel(key = "player-settings", factory = PlayerSettingsViewModel.factory(settingsRepository))
    val savedSettings by settingsModel.state.collectAsStateWithLifecycle()
    val settingsReady by settingsModel.ready.collectAsStateWithLifecycle()
    val savedVoiceBalance = (savedSettings.value("audioNormalization") as? JsonPrimitive)?.contentOrNull?.let { it != "0" }
    val savedPreferences = preferences.withSettings(savedSettings).copy(voiceBalance = savedVoiceBalance ?: preferences.voiceBalance)
    val panel by settingsModel.panel.collectAsStateWithLifecycle()
    val resolvedPreferences = remember(savedPreferences, panel) { panel?.preview(savedPreferences) ?: savedPreferences }
    val settingsError by settingsModel.error.collectAsStateWithLifecycle()
    val model: VideoPlaybackViewModel = viewModel(key = "video-$bvid-$aid-$episodeId-$seasonId-$pugvAid-$pugv", factory = VideoPlaybackViewModel.factory(repository, resolvedPreferences.autoPlay))
    val mainKey = seasonAccounts.mainKey
    val actionsModel = viewModel(key = "video-actions-$mainKey-$bvid-$aid-$episodeId-$seasonId-$pugvAid-$pugv") {
        VideoActionsViewModel(BiliRepository(apiWhileMain(mainKey)), folderOwner) { ownsMain(mainKey) }
    }
    val actions = key(actionsModel) { actionsModel.state.collectAsStateWithLifecycle() }.value
    val downloadModel: VideoDownloadViewModel = viewModel(key = "video-download-$bvid-$aid-$episodeId-$seasonId-$pugvAid-$pugv", factory = VideoDownloadViewModel.factory(context, repository, videoDanmaku))
    val downloadState by downloadModel.state.collectAsStateWithLifecycle()
    val ownershipToken = remember(model) { java.util.UUID.randomUUID().toString() }
    var ownsCurrentMedia by remember(model) { mutableStateOf(model.lastOwnershipToken != null && PlaybackTransport.ownerToken == model.lastOwnershipToken) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val backgroundPlayback = remember(ownershipToken) { BackgroundPlayback() }
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    var controller by remember(ownershipToken) { mutableStateOf<MediaController?>(null) }
    var playing by remember { mutableStateOf(false) }
    val ui by model.state.collectAsStateWithLifecycle()
    val activeOwner by PlaybackTransport.owners.collectAsStateWithLifecycle()
    var source by remember(bvid, aid, episodeId) { mutableStateOf<PlaybackSource?>(null) }
    var activeBvid by rememberSaveable(bvid, aid, episodeId) { mutableStateOf(bvid) }
    var activeEpisodeId by rememberSaveable(bvid, aid, episodeId) { mutableStateOf(episodeId) }
    var selectedCid by rememberSaveable(bvid, aid, episodeId, cid, page) { mutableStateOf(cid ?: 0L) }
    var quality by remember(bvid, aid, episodeId) { mutableIntStateOf(resolvedPreferences.videoQuality) }
    var audioQuality by remember(bvid, aid, episodeId) { mutableIntStateOf(resolvedPreferences.audioQuality) }
    var preferredCodecs by remember(bvid, aid, episodeId) { mutableStateOf(resolvedPreferences.preferredCodecs) }
    var reload by remember { mutableIntStateOf(0) }
    var appliedReload by remember { mutableIntStateOf(0) }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var background by remember { mutableStateOf(resolvedPreferences.backgroundPlay) }
    val visibility by settingsModel.danmakuVisibility.collectAsStateWithLifecycle()
    val showDanmaku = visibility ?: resolvedPreferences.showDanmaku
    val currentShowDanmaku by rememberUpdatedState(showDanmaku)
    fun toggleDanmaku() = settingsModel.setDanmakuVisibility(!showDanmaku, live = false)
    var tripling by remember { mutableStateOf(false) }
    var position by remember { mutableLongStateOf(0) }
    var selectedSubtitle by remember(selectedCid) { mutableIntStateOf(-1) }
    var qualityMenu by remember { mutableStateOf(false) }
    var audioMenu by remember { mutableStateOf(false) }
    var codecMenu by remember { mutableStateOf(false) }
    var repeatMenu by remember { mutableStateOf(false) }
    var subtitleMenu by remember { mutableStateOf(false) }
    var sendOptions by remember { mutableStateOf(false) }
    var shootDanmaku by remember { mutableStateOf(false) }
    val view = LocalView.current
    var playerBounds by remember { mutableStateOf(Rect.Zero) }
    val related = ui.related
    val configuration = LocalConfiguration.current
    val pip = context.activity()?.isInPictureInPictureMode == true
    var expanded by remember { mutableStateOf(false) }
    val horizontalScreen = savedSettings.bool(
        "horizontalScreen",
        configuration.smallestScreenWidthDp >= 600,
    )
    val horizontalLayout = videoUsesHorizontalLayout(horizontalScreen, configuration.screenWidthDp, configuration.screenHeightDp)
    val fullPlayer = pip || expanded
    val landscapePanels = horizontalLayout && !fullPlayer
    val ugc = activeEpisodeId == null && seasonId == null && pugvAid == null && pugv != true
    val metadataAccounts = seasonAccounts.takeUnless { ugc }
    val detail = ui.detail.takeIf { ui.seasonAccounts == metadataAccounts }
    val course = !ugc && (pugv == true || pugvAid != null || ui.isPugv)
    val courseId = ui.pugvSeasonId.takeIf { detail != null && course }
    val courseFavorites = if (course) viewModel<PugvFavoriteViewModel>(
        key = "course-favorite-$bvid-$aid-$episodeId-$seasonId-$pugvAid-$pugv",
        factory = PugvFavoriteViewModel.factory(ownsMain, apiWhileMain),
    ) else null
    val favorite = courseFavorites?.state?.collectAsStateWithLifecycle()?.value
    val favored = (detail?.obj("user_status")?.get("favored") as? JsonPrimitive)?.longOrNull
    val boundFavorite = favorite?.takeIf {
        courseId != null && it.seasonId == courseId && it.mainKey == seasonAccounts.mainKey
    }
    if (courseFavorites != null) {
        LaunchedEffect(courseFavorites, courseId, metadataAccounts, favored) {
            courseFavorites.bind(courseId, seasonAccounts.mainKey, favored)
        }
        LaunchedEffect(courseFavorites, boundFavorite?.mainKey, boundFavorite?.notice) {
            boundFavorite?.notice?.let {
                if (ownsMain(boundFavorite.mainKey)) onNotice(it)
                courseFavorites.clearNotice()
            }
        }
    }
    val showRelatedContent = ugc && savedSettings.bool("showRelatedVideo", true)
    val showRelatedTab = horizontalLayout && showRelatedContent
    val episode = if (ugc) null else detail?.findPgcEpisode(activeEpisodeId, course, pugvAid)
    val actionBvid = (episode ?: detail)?.text("bvid")?.takeIf(String::isNotBlank) ?: activeBvid
    val actionAid = episode?.number("aid")?.takeIf { it > 0 } ?: detail?.number("aid") ?: 0
    val actionEpisode = if (ugc || course) null
        else ui.source?.episodeId?.takeIf { it > 0 && (activeEpisodeId == null || it == activeEpisodeId) }
    val share = remember(detail, course, ugc, activeBvid, bvid, aid, activeEpisodeId, selectedCid, page) {
        when {
            detail == null || course -> null
            ugc -> ugcVideoShare(detail, activeBvid, aid.takeIf { activeBvid == bvid }, selectedCid, page)
            else -> pgcVideoShare(detail, activeEpisodeId, selectedCid)
        }
    }
    var shareDialog by remember(share?.url) { mutableStateOf(false) }
    var sharePosition by remember(share?.url) { mutableStateOf<Long?>(null) }
    var shareMessage by remember(share?.url, seasonAccounts.main) { mutableStateOf<JsonObject?>(null) }
    var shareDynamic by remember(share?.url, seasonAccounts.main) { mutableStateOf<VideoDynamicShare?>(null) }
    val openShare = {
        runOnMain {
            sharePosition = source?.takeIf { share?.matches(it) == true }?.let { media ->
                controller?.takeIf {
                    ownsCurrentMedia && PlaybackTransport.ownerToken == ownershipToken &&
                        isPlaybackMedia(it.currentMediaItem?.mediaId, media.downloadId)
                }?.let { media.globalPositionMs(it.currentMediaItemIndex, it.currentPosition) }
            }
            shareDialog = share != null
        }
    }
    val ugcSource = ui.source?.takeIf { ugc && it.episodeId == null }
    val replyBvid = activeBvid.ifBlank { ugcSource?.bvid.orEmpty() }
    val metadataBvid = detail?.text("bvid").orEmpty()
    val knownUgcAid = actionAid.takeIf { ugc && it > 0 && replyBvid.isNotBlank() &&
        (metadataBvid == replyBvid || metadataBvid.isBlank() && it < (1L shl 51) && avToBv(it) == replyBvid)
    }
    val replyCid = detail?.let { selectVideoCid(it, selectedCid, page) } ?: selectedCid
    val resolvedReplyTarget = if (ugc) {
        if (ui.loading || ui.error != null || replyCid <= 0) null
        else videoReplyTarget(ugcSource, knownUgcAid, null, replyBvid, replyCid)
    } else videoReplyTarget(ui.source, actionAid, activeEpisodeId, activeBvid, selectedCid)
    var threadTarget by rememberSaveable(replyBvid, aid, activeEpisodeId, selectedCid.takeUnless { ugc }, seasonId, pugvAid) { mutableStateOf<Map<String, String>?>(null) }
    val threadOwner = viewModel(key = "video-thread-$bvid-$aid-$episodeId-$seasonId-$pugvAid-$pugv") { VideoThreadOwner() }
    val dismissThread = {
        threadTarget = null
        threadOwner.viewModelStore.clear()
    }
    val showReplies = savedSettings.bool(if (ugc) "showVideoReply" else "showBangumiReply", true)
    val rootReply = mediaArguments["rootRpId"] ?: mediaArguments["comment_root_id"]
    val childReply = mediaArguments["secondRpId"] ?: mediaArguments["comment_secondary_id"] ?: mediaArguments["anchor"]
    var originalVideo by rememberSaveable(model) { mutableStateOf(true) }
    val previousReplyArgs = threadOwner.ugcReplyArgs?.takeIf { ugc && it.first == replyBvid }?.second
    val changedCommentRoot = previousReplyArgs != null && knownUgcAid != null && previousReplyArgs["oid"] != knownUgcAid.toString()
    val sameRootArgs = previousReplyArgs.takeUnless { changedCommentRoot }
    val keepReplyAnchor = originalVideo && !changedCommentRoot
    val videoPart = if (knownUgcAid != null && replyCid > 0) {
        detail?.objects("pages")?.indexOfFirst { it.number("cid") == replyCid }
            ?.takeIf { it >= 0 }?.let { (it + 1).toString() }
    } else null
    val replyArgs = remember(resolvedReplyTarget, sameRootArgs, videoPart, detail, keepReplyAnchor, rootReply, childReply, ugc, ui.source?.episodeId, activeEpisodeId) {
        // The poster follows the selected part while that part's stream is loading or unavailable.
        if (sameRootArgs != null) {
            if (videoPart == null) sameRootArgs else sameRootArgs + ("videoPart" to videoPart)
        } else if (resolvedReplyTarget == null) null else {
            val (oid, type) = resolvedReplyTarget
            buildMap {
                put("oid", oid.toString())
                put("type", type.toString())
                if (ugc) put("videoPart", videoPart ?: "1")
                else (ui.source?.episodeId ?: activeEpisodeId)?.let { put("videoEpisode", it.toString()) }
                if (keepReplyAnchor && rootReply != null) {
                    put("rootRpId", rootReply)
                    if (childReply != null) put("secondRpId", childReply)
                }
                if (ugc && detail != null) {
                    put("intro", detail.text("desc").trim())
                    val owner = detail.obj("owner")
                    if (owner.number("mid") > 0) {
                        put("uploaderMid", owner.number("mid").toString())
                        put("uploaderName", owner.text("name"))
                        put("uploaderFace", owner.text("face"))
                    }
                }
            }
        }
    }

    if (ugc) SideEffect {
        if (changedCommentRoot) {
            originalVideo = false
            dismissThread()
        }
        threadOwner.ugcReplyArgs = replyArgs?.let { replyBvid to it }
    }
    val replyTarget = replyArgs?.let { it["oid"] to it["type"] }
    val introList = rememberLazyListState()
    val commentList = key(replyTarget) { rememberLazyListState() }
    val relatedList = rememberLazyListState()
    val playlistList = rememberLazyListState()
    var commentCount by remember(replyTarget) { mutableStateOf<Long?>(null) }
    val count = commentCount ?: if (ugc) detail?.obj("stat")?.number("reply", -1) else null
    val playlist = if (!ugc && !course) {
        detail?.takeIf { episode != null }?.pgcVideoPlaylist(actionBvid).orEmpty()
    } else videoPlaylist(detail, source)
    val horizontalSeasonPanel = savedSettings.bool(
        "horizontalSeasonPanel",
        horizontalScreen,
    )
    val showPlaylistTab = horizontalLayout && horizontalSeasonPanel && playlist.size > 1
    val tabLabels = buildList {
        if (!horizontalLayout) add("简介") else if (showRelatedTab) add("相关视频")
        if (showReplies) add(if (count == null || count < 0) "评论" else "评论 ${mediaCount(count)}")
        if (showPlaylistTab) add("播放列表")
    }
    val replyTab = if (!horizontalLayout || showRelatedTab) 1 else 0
    val playlistTab = replyTab + if (showReplies) 1 else 0
    val showCommentInitially = showReplies && (rootReply != null || savedSettings.bool("defaultShowComment"))
    val pager = if (settingsReady) rememberPagerState(
        initialPage = if (showCommentInitially) replyTab else 0,
    ) { tabLabels.size.coerceAtLeast(1) } else null
    val selectedPage = pager?.currentPage?.coerceIn(0, tabLabels.lastIndex.coerceAtLeast(0)) ?: 0
    val queueModel: MediaQueueViewModel = viewModel(key = "media-$bvid-$aid-$episodeId-$mediaArguments") {
        MediaQueueViewModel(MediaQueue.from(mediaArguments), mediaQueueApi)
    }
    val queue = if (mediaQueueApi == null) {
        SideEffect { queueModel.retire() }
        null
    } else key(queueModel) { queueModel.state.collectAsStateWithLifecycle().value }
    var showQueue by rememberSaveable { mutableStateOf(false) }
    val playback = remember(queue, actionBvid, playlist, detail) {
        val parts = if (detail?.objects("pages").orEmpty().size > 1) playlist else emptyList()
        queuePlayback(queue, actionBvid, parts).ifEmpty { playlist }
    }

    fun action(block: suspend () -> Unit) {
        scope.launch {
            try { block() }
            catch (exception: Exception) { if (exception is CancellationException) throw exception; snackbar.showSnackbar(exception.message ?: "操作失败") }
        }
    }

    fun selectPlayback(item: VideoPlaylistItem) {
        val current = source
        val player = controller
        if (current != null && player != null && ownsCurrentMedia && PlaybackTransport.ownerToken == ownershipToken &&
            isPlaybackMedia(player.currentMediaItem?.mediaId, current.downloadId) &&
            (current.cid != item.cid || current.bvid != item.bvid || current.episodeId != item.episodeId)) {
            player.pause()
            if (player.playbackState != Player.STATE_ENDED) player.recordProgress { clock, progress ->
                clock.leave(progress.positionMs, progress.durationMs)
            }
        }
        val changesWork = item.bvid != replyBvid || item.episodeId != activeEpisodeId
        if (changesWork || (!ugc && item.cid != selectedCid)) {
            dismissThread()
            threadOwner.ugcReplyArgs = null
        }
        if (changesWork) originalVideo = false
        activeBvid = item.bvid
        activeEpisodeId = item.episodeId
        selectedCid = item.cid
    }
    LaunchedEffect(queue?.pending) {
        queue?.pending?.let { selectPlayback(it); queueModel.consumed() }
    }
    LaunchedEffect(queue?.notice) {
        queue?.notice?.let { onNotice(it); queueModel.clearNotice() }
    }
    LaunchedEffect(actionBvid, queue?.entries) {
        val entries = queue?.entries.orEmpty()
        val index = entries.indexOfFirst { it.video?.bvid == actionBvid }
        if (index >= 0 && index >= entries.size - 2) queueModel.load()
    }
    fun movePlayback(direction: Int) {
        val index = playback.indexOfFirst { it.cid == source?.cid }
        val target = adjacentPlaybackIndex(index, playback.size, direction, resolvedPreferences.repeatMode == 3)
        if (target != null) selectPlayback(playback[target])
        else scope.launch { snackbar.showSnackbar(if (direction < 0) "已经是第一集了" else "已经是最后一集了") }
    }
    fun completePlayback() {
        runOnMain {
            val player = controller ?: return@runOnMain
            val media = source ?: return@runOnMain
            if (!ownsCurrentMedia || PlaybackTransport.ownerToken != ownershipToken || !isPlaybackMedia(player.currentMediaItem?.mediaId, media.downloadId)) return@runOnMain
            val result = playbackCompletion(resolvedPreferences.repeatMode, playback.indexOfFirst { it.cid == media.cid }, playback.size, allowRelated = activeEpisodeId == null)
            when {
                result.replay -> { if (!player.seekPlaybackPosition(0)) player.seekTo(0, 0); player.play() }
                result.index != null -> selectPlayback(playback[result.index])
                result.related -> {
                    val nextVideo = related.firstOrNull()
                    if (nextVideo != null) selectPlayback(VideoPlaylistItem(nextVideo.text("bvid"), nextVideo.number("cid"), nextVideo.text("title")))
                    else scope.launch { snackbar.showSnackbar("暂无相关视频，停止连播") }
                }
            }
        }
    }
    val currentCompletion by rememberUpdatedState({ completePlayback() })

    DisposableEffect(ownershipToken) {
        model.onPlaybackAttached(ownershipToken)
        PlaybackTransport.ownerToken = ownershipToken
        onDispose {
            runOnMain {
                val player = controller
                val current = source ?: model.configuredSource
                if (player != null && current != null && ownsCurrentMedia && PlaybackTransport.ownerToken == ownershipToken && isPlaybackMedia(player.currentMediaItem?.mediaId, current.downloadId)) {
                    val wasPlaying = player.playWhenReady
                    val keepPlaying = background || context.activity()?.isInPictureInPictureMode == true
                    val ended = player.playbackState == Player.STATE_ENDED
                    player.recordProgress(saveLocal = true) { clock, progress ->
                        if (ended) null
                        else clock.leave(progress.positionMs, progress.durationMs, continuePlaying = keepPlaying)
                    }
                    if (!keepPlaying) {
                        player.pause()
                        // A still-connected service must not resave the closed video's position after deletion.
                        PlaybackTransport.history = null
                    }
                    model.playbackIntent.onDetached(wasPlaying)
                }
                player?.release()
            }
        }
    }
    LaunchedEffect(ownershipToken, reload) {
        if (controller != null || PlaybackTransport.ownerToken != ownershipToken) return@LaunchedEffect
        withContext(Dispatchers.Main.immediate) {
            try {
                val connected = mediaController(context)
                if (PlaybackTransport.ownerToken == ownershipToken) controller = connected else connected.release()
            }
            catch (exception: Exception) { if (exception is CancellationException) throw exception; error = exception.message ?: "播放器连接失败" }
        }
    }
    DisposableEffect(controller, lifecycle, background) {
        val player = controller
        val observer = LifecycleEventObserver { _, event ->
            runOnMain {
                val media = source ?: model.configuredSource
                val owner = player != null && media != null && ownsCurrentMedia && PlaybackTransport.ownerToken == ownershipToken && isPlaybackMedia(player.currentMediaItem?.mediaId, media.downloadId)
                if (event == Lifecycle.Event.ON_STOP && backgroundPlayback.stop(player?.isPlaying == true, background, context.activity()?.isInPictureInPictureMode == true, owner)) player?.pause()
                if (event == Lifecycle.Event.ON_START && backgroundPlayback.start(owner)) player?.play()
            }
        }
        lifecycle.addObserver(observer)
        val listener = object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) { playing = isPlaying }
            override fun onPlayerError(exception: PlaybackException) {
                runOnMain { if (PlaybackTransport.ownerToken == ownershipToken) error = "播放失败：${exception.errorCodeName} · ${exception.message.orEmpty()}" }
            }
            override fun onPlaybackStateChanged(playbackState: Int) {
                runOnMain {
                    if (playbackState == Player.STATE_ENDED && player != null && player.currentMediaItemIndex == player.mediaItemCount - 1) currentCompletion()
                }
            }
            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                runOnMain {
                    val media = model.configuredSource
                    if (player != null && media != null && ownsCurrentMedia && PlaybackTransport.ownerToken == ownershipToken && isPlaybackMedia(player.currentMediaItem?.mediaId, media.downloadId)) model.playbackIntent.onPlayWhenReadyChanged(playWhenReady)
                }
            }
        }
        runOnMain {
            playing = player?.isPlaying == true
            player?.addListener(listener)
        }
        onDispose { runOnMain { lifecycle.removeObserver(observer); player?.removeListener(listener) } }
    }
    LaunchedEffect(activeBvid, aid, activeEpisodeId, selectedCid, quality, reload, page, startMs, seasonId, pugvAid, pugv, resolvedPreferences.voiceBalance, metadataAccounts) {
        model.load(activeBvid, activeEpisodeId, selectedCid, quality, force = reload != appliedReload, page = page, startMs = startMs, initialCid = cid, aid = aid.takeIf { activeBvid == bvid }, seasonId = seasonId, pugvAid = pugvAid, pugv = pugv, voiceBalance = resolvedPreferences.voiceBalance, seasonAccounts = metadataAccounts)
        appliedReload = reload
    }
    LaunchedEffect(resolvedPreferences.videoQuality) { quality = resolvedPreferences.videoQuality }
    LaunchedEffect(resolvedPreferences.audioQuality) { audioQuality = resolvedPreferences.audioQuality }
    LaunchedEffect(resolvedPreferences.preferredCodecs) { preferredCodecs = resolvedPreferences.preferredCodecs }
    LaunchedEffect(resolvedPreferences.backgroundPlay) { background = resolvedPreferences.backgroundPlay }
    LaunchedEffect(controller, resolvedPreferences.speed, resolvedPreferences.repeatMode) {
        withContext(Dispatchers.Main.immediate) {
            val media = source ?: model.configuredSource
            if (!ownsCurrentMedia || PlaybackTransport.ownerToken != ownershipToken || media == null || !isPlaybackMedia(controller?.currentMediaItem?.mediaId, media.downloadId)) return@withContext
            controller?.setPlaybackSpeed(resolvedPreferences.speed)
            controller?.repeatMode = Player.REPEAT_MODE_OFF
        }
    }
    LaunchedEffect(controller, ui.source, ui.seasonAccounts, metadataAccounts, ui.loading, selectedCid, quality, audioQuality, preferredCodecs, reload) {
        val media = ui.source ?: return@LaunchedEffect
        if (ui.seasonAccounts != metadataAccounts) return@LaunchedEffect
        if (ui.loading || ui.error != null || PlaybackTransport.ownerToken != ownershipToken || selectedCid > 0 && media.cid != selectedCid ||
            activeEpisodeId != null && media.episodeId != activeEpisodeId ||
            ugc && activeBvid.isNotBlank() && media.bvid != activeBvid) return@LaunchedEffect
        withContext(Dispatchers.Main.immediate) {
        val player = controller ?: return@withContext
        loading = true; error = null
        try {
            val configuration = VideoPlaybackConfiguration(media.downloadId, quality, audioQuality, preferredCodecs)
            model.playbackIntent.onConfigurationRequested(configuration)
            val previous = source ?: model.configuredSource
            val previousMatches = ownsCurrentMedia && previous != null && isPlaybackMedia(player.currentMediaItem?.mediaId, previous.downloadId)
            if (previousMatches) player.recordProgress(saveLocal = true)?.await()
            if (PlaybackTransport.ownerToken != ownershipToken) return@withContext
            val (baseItem, headers) = withContext(Dispatchers.IO) { BiliMediaSources.mediaItem(context, repository, media, quality, audioQuality, preferredCodecs) }
            if (PlaybackTransport.ownerToken != ownershipToken) return@withContext
            val previousPosition = previous?.takeIf {
                previousMatches && it.downloadId == media.downloadId && isPlaybackMedia(player.currentMediaItem?.mediaId, it.downloadId)
            }?.globalPositionMs(player.currentMediaItemIndex, player.currentPosition)
            val history = PlaybackHistory(progressStore, repository.takeIf { model.reportPlayback }, player.continuingHistory(previousPosition))
            val item = history.tag(baseItem)
            PlaybackTransport.headers = headers; PlaybackTransport.offlineOnly = false; PlaybackTransport.history = history
            PlaybackTransport.stopAtMs = 0
            val resume = model.resolveStartPosition(history.pausedMs ?: previousPosition, media)
            val multipleParts = media.video.isEmpty() && media.progressive.size > 1
            val seekPosition = media.seekPosition(resume)
            val shouldPlay = model.playbackIntent.shouldPlay(configuration, player.currentMediaItem?.mediaId.takeIf { ownsCurrentMedia }, player.playWhenReady)
            if (multipleParts) {
                check(player.isCommandAvailable(Player.COMMAND_CHANGE_MEDIA_ITEMS)) { "播放器不支持设置分段列表" }
                val items = media.progressive.mapIndexed { i, url -> item.buildUpon().setUri(url).setMediaId("${media.downloadId}-$i").build().withPlaybackTimeline(media.playbackTimeline(), i) }
                player.setMediaItems(items, seekPosition?.mediaItemIndex ?: 0, seekPosition?.positionMs ?: 0L)
            } else {
                check(player.isCommandAvailable(Player.COMMAND_SET_MEDIA_ITEM)) { "播放器不支持设置播放流" }
                player.setMediaItem(item, seekPosition?.positionMs ?: 0L)
            }
            val warning = if (seekPosition == null) {
                "缺少分段时长，无法定位到指定时间，将从首段加载"
            } else null
            player.setPlaybackSpeed(resolvedPreferences.speed); player.repeatMode = Player.REPEAT_MODE_OFF
            model.onMediaConfigured(media, configuration, positionAccepted = seekPosition != null, playWhenReady = shouldPlay)
            position = seekPosition?.let { media.globalPositionMs(it.mediaItemIndex, it.positionMs) } ?: 0L
            // Flutter seeds the current segment once, then follows only playing position events.
            if (currentShowDanmaku && source?.cid != media.cid) {
                model.requestDanmaku(media.cid, danmakuSegmentIndex(position), videoDanmaku::segment)
            }
            source = media
            ownsCurrentMedia = true
            player.playWhenReady = shouldPlay
            player.prepare()
            warning?.let { text -> scope.launch { snackbar.showSnackbar(text) } }
        } catch (exception: Exception) { if (exception is CancellationException) throw exception; error = exception.message ?: "播放流加载失败" }
        finally { loading = false }
        }
    }
    LaunchedEffect(selectedSubtitle, source?.cid) { model.requestSubtitle(source?.subtitles?.getOrNull(selectedSubtitle)) }
    LaunchedEffect(source?.cid, resolvedPreferences.showSeekPreview) {
        source?.takeIf { resolvedPreferences.showSeekPreview && it.bvid.isNotBlank() }?.let { model.requestSeekPreview(it.bvid, it.cid) }
    }
    LaunchedEffect(actionsModel, actionBvid, actionAid, ugc, actionEpisode) {
        if (ugc && actionAid > 0 || actionEpisode != null) actionsModel.bind(
            actionBvid, actionAid, detail?.number("copyright", 1)?.toInt() ?: 1, episodeId = actionEpisode,
        )
    }
    LaunchedEffect(ui.notice) { ui.notice?.let { snackbar.showSnackbar(it); model.clearNotice() } }
    LaunchedEffect(actionsModel, actions.notice) {
        actions.notice?.let { if (actionsModel.ownsMain()) snackbar.showSnackbar(it); actionsModel.clearNotice() }
    }
    LaunchedEffect(actions.sentDanmaku) {
        actions.sentDanmaku?.let { shootDanmaku = false; model.addSentDanmaku(it) }
    }
    fun sendingDanmakuClosed(): Boolean {
        if (!ui.danmakuSendingClosed) return false
        scope.launch { snackbar.showSnackbar("UP主已关闭弹幕") }
        return true
    }
    LaunchedEffect(downloadState.notice) { downloadState.notice?.let { snackbar.showSnackbar(it); downloadModel.clearNotice() } }
    LaunchedEffect(settingsError) { settingsError?.let { snackbar.showSnackbar(it); settingsModel.clearError() } }
    fun changeFullscreen(value: Boolean) { expanded = value }
    val requestedThread = threadTarget
    val openThread = requestedThread?.takeIf {
        replyArgs != null && (!ugc || it["oid"] == replyArgs["oid"] && it["type"] == replyArgs["type"])
    }
    if (requestedThread != null && replyArgs != null && openThread == null) SideEffect {
        if (threadTarget == requestedThread) dismissThread()
    }
    val threadVisible = !fullPlayer && showReplies && openThread != null
    val dispatcher = LocalOnBackPressedDispatcherOwner.current?.onBackPressedDispatcher
    val backFromPane = if (threadVisible) ({ dispatcher?.onBackPressed() ?: dismissThread() }) else onBack
    BackHandler(threadVisible, onBack = dismissThread)
    BackHandler(fullPlayer && !pip) {
        changeFullscreen(false)
        fullscreenExitOrientation(resolvedPreferences.fullscreenMode)?.let { context.activity()?.requestedOrientation = it }
    }

    @Composable
    fun streamControls() {
        queue?.let { list ->
            val ready = list.entries.isNotEmpty()
            TextButton(
                onClick = { if (ready) showQueue = true else queueModel.load() },
                modifier = Modifier.testTag(if (ready) "media-queue-open" else "media-queue-load"),
            ) { Text(list.title) }
        }
        Box {
            val tracks = source?.let { BiliMediaSources.videoTracks(it, quality, preferredCodecs) }.orEmpty()
            val actualQuality = tracks.firstOrNull()?.id ?: quality
            TextButton(onClick = { qualityMenu = true }, enabled = source?.video?.isNotEmpty() == true) { Text(source?.qualityNames?.get(actualQuality) ?: "画质 $actualQuality") }
            DropdownMenu(qualityMenu, { qualityMenu = false }) {
                (source?.qualityNames?.keys.orEmpty() + source?.video?.map(DashTrack::id).orEmpty()).distinct().sortedDescending().forEach { code ->
                    DropdownMenuItem(text = { Text(source?.qualityNames?.get(code) ?: code.toString()) }, enabled = source?.video?.any { it.id == code } == true,
                        onClick = { if (code != actualQuality) quality = code; qualityMenu = false })
                }
            }
        }
        Box {
            TextButton(onClick = { audioMenu = true }, enabled = source?.audio?.isNotEmpty() == true) { Text(audioQualityLabel(source?.let { selectAudioTrack(it.audio, audioQuality)?.id } ?: audioQuality)) }
            DropdownMenu(audioMenu, { audioMenu = false }) {
                source?.audio?.map(DashTrack::id)?.distinct()?.sortedDescending()?.forEach { code ->
                    DropdownMenuItem(text = { Text(audioQualityLabel(code)) }, onClick = { audioQuality = code; audioMenu = false })
                }
            }
        }
        Box {
            val tracks = source?.let { BiliMediaSources.videoTracks(it, quality, preferredCodecs) }.orEmpty()
            TextButton(onClick = { codecMenu = true }, enabled = source?.video?.isNotEmpty() == true) { Text(tracks.firstOrNull()?.let(::videoCodecFamily) ?: "编码") }
            DropdownMenu(codecMenu, { codecMenu = false }) {
                source?.video?.map(::videoCodecFamily)?.distinct()?.forEach { codec ->
                    DropdownMenuItem(text = { Text(codec) }, onClick = {
                        preferredCodecs = listOf(codec) + preferredCodecs.filterNot { it == codec }
                        settingsModel.set("preferCodecs", JsonArray(preferredCodecs.map(::JsonPrimitive)))
                        codecMenu = false
                    })
                }
            }
        }
        Box {
            TextButton(onClick = { repeatMenu = true }) { Text(PlaybackRepeatMode.from(resolvedPreferences.repeatMode).label) }
            DropdownMenu(repeatMenu, { repeatMenu = false }) {
                PlaybackRepeatMode.entries.forEach { mode ->
                    DropdownMenuItem(text = { Text(mode.label) }, onClick = { settingsModel.set("playRepeat", JsonPrimitive(mode.ordinal), PreferenceBox.VIDEO); repeatMenu = false })
                }
            }
        }
        Box {
            TextButton(onClick = { subtitleMenu = true }, enabled = source?.subtitles?.isNotEmpty() == true) { Text(source?.subtitles?.getOrNull(selectedSubtitle)?.name ?: "字幕") }
            DropdownMenu(subtitleMenu, { subtitleMenu = false }) {
                DropdownMenuItem(text = { Text("关闭") }, onClick = { selectedSubtitle = -1; subtitleMenu = false })
                source?.subtitles?.forEachIndexed { i, track -> DropdownMenuItem(text = { Text(track.name) }, onClick = { selectedSubtitle = i; subtitleMenu = false }) }
            }
        }
        if (!fullPlayer) TextButton(onClick = settingsModel::openDanmaku) { Text("弹幕设置") }
        FilterChip(selected = background, onClick = { background = !background; settingsModel.set("continuePlayInBackground", JsonPrimitive(background)) }, label = { Text("后台播放") })
        TextButton(onClick = { source?.let { downloadModel.show(it, playlist, resolvedPreferences, savedSettings.bool("cachePlayInfo", true)) } }, enabled = source != null) { Text("缓存") }
        TextButton(onClick = {
            runOnMain {
                source?.let { current ->
                    val start = controller?.takeIf { ownsCurrentMedia && PlaybackTransport.ownerToken == ownershipToken && isPlaybackMedia(it.currentMediaItem?.mediaId, current.downloadId) }
                        ?.let { current.globalPositionMs(it.currentMediaItemIndex, it.currentPosition) }
                    onAudio(current.bvid, current.cid, start)
                }
            }
        }, enabled = ugc && source?.audio?.isNotEmpty() == true) { Text("听视频") }
    }

    @Composable
    fun introContent() {
        LazyColumn(Modifier.fillMaxSize(), state = introList,
            contentPadding = if (course) PaddingValues(12.dp, 12.dp, 12.dp, 62.dp) else PaddingValues(12.dp),
            verticalArrangement = Arrangement.spacedBy(if (course) 6.dp else 12.dp)) {
            if (loading || ui.loading) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
            (error ?: ui.error)?.let { text -> item { Text(text, color = MaterialTheme.colorScheme.error); TextButton(onClick = { reload++ }) { Text("重试") } } }
            if (course) {
                if (detail != null) item {
                    PugvIntroduction(detail, boundFavorite?.favorited ?: (favored == 1L),
                        if (boundFavorite != null && courseFavorites != null) ({ courseFavorites.toggle(boundFavorite) }) else null,
                        onUploader, courseImage)
                }
            } else item {
                Text(source?.title ?: detail?.text("title") ?: bvid, style = MaterialTheme.typography.titleLarge)
                val owner = detail?.obj("owner")
                TextButton(onClick = { owner?.number("mid")?.let(onUploader) }, enabled = owner?.number("mid") != null && owner.number("mid") > 0) { Text(owner?.text("name") ?: "UP主") }
                Text(detail?.text("desc").orEmpty(), style = MaterialTheme.typography.bodyMedium)
            }
            item {
                Row(Modifier.horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically) { streamControls() }
            }
            if (!course) item {
                Row(Modifier.horizontalScroll(rememberScrollState())) {
                    val ready = !ui.loading && !actions.busy && !actions.loading &&
                        actions.episodeId == actionEpisode && actions.aid == actionAid && actions.bvid == actionBvid
                    TripleLikeButton(actionsModel, actions, ugc && ready) { tripling = it }
                    key(actions.binding) {
                        TextButton(onClick = { actionsModel.forMedia(actions)?.showCoins() }, enabled = ugc && ready) { Text("投币") }
                        val quick = savedSettings.bool("enableQuickFav")
                        Box(Modifier.combinedClickable(
                            enabled = (ugc && actionAid > 0 || actionEpisode != null) && ready,
                            onClick = {
                                actionsModel.forMedia(actions)?.showFavorites(quick, savedSettings.long("quickFavId").takeIf { it > 0 },
                                    settingsModel.onInvalidQuickFavorite(actionsModel.ownsMain))
                            },
                            onLongClick = if (quick) ({ actionsModel.forMedia(actions)?.showFavorites() }) else null,
                        ).padding(horizontal = 12.dp)) {
                            val color = if (actions.favorited) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Icon(if (actions.favorited) Icons.Filled.Star else Icons.Outlined.StarBorder, "收藏", tint = color)
                                Text(actions.favoriteCount(detail?.obj("stat")?.number("favorite") ?: 0), color = color,
                                    style = MaterialTheme.typography.labelMedium)
                            }
                        }
                    }
                    if (share != null) Column(
                        Modifier.clickable(role = androidx.compose.ui.semantics.Role.Button, onClick = openShare)
                            .padding(horizontal = 12.dp), horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        val color = MaterialTheme.colorScheme.onSurfaceVariant
                        Icon(Icons.Outlined.IosShare, if (ugc) "分享" else "转发", tint = color)
                        Text(mediaCount(share.count), color = color, style = MaterialTheme.typography.labelMedium)
                    }
                }
            }
            if (!showPlaylistTab && playlist.size > 1) item { Text(if (!ugc) "选集" else if (detail?.objects("pages").orEmpty().size > 1) "分P" else "合集", style = MaterialTheme.typography.titleMedium) }
            if (!showPlaylistTab) items(playlist, key = { "playlist-" + it.cid }) { item ->
                if (playlist.size > 1) OutlinedButton(onClick = { selectPlayback(item) }, modifier = Modifier.fillMaxWidth()) { Text(item.title + if (source?.cid == item.cid) " · 正在播放" else "") }
            }
            if (!showRelatedTab && showRelatedContent && related.isNotEmpty()) item { Text("相关推荐", style = MaterialTheme.typography.titleMedium) }
            if (!showRelatedTab && showRelatedContent) items(related, key = { "related-${it.text("bvid")}" }) { item ->
                OutlinedCard(onClick = { onVideo(item.text("bvid")) }, modifier = Modifier.fillMaxWidth()) { Column(Modifier.padding(12.dp)) { Text(item.text("title")); Text(item.obj("owner").text("name"), style = MaterialTheme.typography.bodySmall) } }
            }
        }
    }

    val metadata = ui.source
    val track = metadata?.video?.firstOrNull()?.takeIf { it.width > 0 && it.height > 0 }
    val dimension = if (ugc && track == null) detail?.objects("pages")
        ?.firstOrNull { it.number("cid") == (metadata?.cid ?: selectedCid) }?.obj("dimension") else null
    val width = dimension?.number("width") ?: 0L
    val height = dimension?.number("height") ?: 0L
    val initialWidth = mediaArguments["dimensionWidth"]?.toLongOrNull() ?: 0L
    val initialHeight = mediaArguments["dimensionHeight"]?.toLongOrNull() ?: 0L
    val ratio = when {
        track != null -> track.width.toFloat() / track.height
        width > 0 && height > 0 -> if (dimension?.number("rotate") == 1L) height.toFloat() / width else width.toFloat() / height
        initialWidth > 0 && initialHeight > 0 -> initialWidth.toFloat() / initialHeight
        mediaArguments["isVertical"] == "true" -> 9f / 16f
        else -> 16f / 9f
    }
    val header = remember(model) { VideoHeaderScroll(0f, ratio) }
    SideEffect { header.updateRatio(ratio, fullPlayer) }
    Scaffold(
        modifier = modifier,
        snackbarHost = { SnackbarHost(snackbar) },
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
    ) { padding ->
        BoxWithConstraints(Modifier.fillMaxSize().padding(padding)) {
            val safeArea = if (!fullPlayer && !savedSettings.bool("removeSafeArea")) WindowInsets.safeDrawing.asPaddingValues() else PaddingValues(0.dp)
            val leftInset = safeArea.calculateLeftPadding(LocalLayoutDirection.current)
            val rightInset = safeArea.calculateRightPadding(LocalLayoutDirection.current)
            val topInset = safeArea.calculateTopPadding()
            val leftWidth = if (landscapePanels) videoLeftPanelWidth(maxWidth.value, maxHeight.value).dp else maxWidth
            val playerWidth = if (landscapePanels) (leftWidth - leftInset).coerceAtLeast(0.dp) else maxWidth
            val availableHeight = (maxHeight - topInset).coerceAtLeast(0.dp)
            val shortSide = minOf(maxWidth, maxHeight)
            val longSide = maxOf(maxWidth, maxHeight)
            val normalHeight = shortSide / (16f / 9f)
            val expandedHeight = when {
                fullPlayer -> maxHeight
                landscapePanels -> playerWidth / (16f / 9f)
                else -> portraitVideoHeight(shortSide.value, longSide.value, ratio).dp
            }.coerceAtMost(availableHeight)
            val pinnedHeight = if (playing) normalHeight else 56.dp
            val density = LocalDensity.current
            val collapsible = !fullPlayer && !landscapePanels
            val limit = with(density) { (expandedHeight - pinnedHeight).toPx().coerceAtLeast(0f) }
            val shouldExpand = playing && header.collapsed > 0f && collapsedVideoOverlaps(
                expandedHeight.value, pinnedHeight.value, with(density) { header.collapsed.toDp().value },
            )
            if (collapsible) SideEffect { header.updateLimit(limit, shouldExpand) }
            val collapsed = if (!collapsible || shouldExpand) 0f else header.collapsed.coerceAtMost(limit)
            val playerHeight = expandedHeight - with(density) { collapsed.toDp() }
            val playerModifier = Modifier.absoluteOffset(x = if (landscapePanels) leftInset else 0.dp, y = topInset)
                .size(playerWidth, playerHeight)
            if (topInset > 0.dp) Box(Modifier.fillMaxWidth().height(topInset).background(Color.Black))
            val player = controller
            if (player != null && ownsCurrentMedia && activeOwner == ownershipToken) PlayerSurface(player,
                modifier = playerModifier
                    .onGloballyPositioned { playerBounds = it.boundsInWindow() },
                danmaku = ui.danmaku, showDanmaku = showDanmaku, subtitles = ui.subtitleCues, preferences = resolvedPreferences, ownershipToken = ownershipToken,
                onPosition = { sample ->
                    val media = source
                    if (media != null && PlaybackTransport.ownerToken == ownershipToken &&
                        isPlaybackMedia(player.currentMediaItem?.mediaId, media.downloadId)) {
                        if (showDanmaku) model.onDanmakuPosition(media.cid, sample, player.isPlaying, videoDanmaku::segment)
                        position = sample
                    }
                }, fullscreen = fullPlayer && !pip, onFullscreen = ::changeFullscreen,
                fullscreenVideoIsVertical = ratio < 1f, error = error ?: ui.error, onRetry = { reload++ },
                onPip = { if (enterPlayerPip(context)) background = true else action { snackbar.showSnackbar("此设备无法进入画中画") } },
                seekPreview = ui.seekPreview, onSpeed = { settingsModel.set("playSpeedDefault", JsonPrimitive(it), PreferenceBox.VIDEO) },
                onPrevious = if (playback.size > 1) ({ movePlayback(-1) }) else null,
                onNext = if (playback.size > 1) ({ movePlayback(1) }) else null,
                interactionActive = tripling, onBack = backFromPane, onHome = onHome,
                onShare = openShare.takeIf { share != null && savedSettings.bool("showFSActionItem", true) },
                danmakuControls = {
                    val showSwitch = fullPlayer || configuration.screenWidthDp > configuration.screenHeightDp
                    PlayerDanmakuControls(showDanmaku, if (showSwitch) ::toggleDanmaku else null, settingsModel::openDanmaku)
                },
                extraControls = { if (fullPlayer) streamControls() })
            else Box(playerModifier, contentAlignment = Alignment.Center) {
                if (!pip) IconButton(backFromPane, Modifier.align(Alignment.TopStart)) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, "返回")
                }
                if (error == null && ui.error == null) CircularProgressIndicator()
                else Column { Text(error ?: ui.error.orEmpty()); TextButton(onClick = { reload++ }) { Text("重试") } }
            }
            if (landscapePanels) {
                Box(Modifier.absoluteOffset(x = leftInset, y = topInset + playerHeight)
                    .size(playerWidth, (maxHeight - topInset - playerHeight).coerceAtLeast(0.dp))) {
                    introContent()
                }
            }
            if (!fullPlayer) Box(
                (if (landscapePanels) Modifier.absoluteOffset(x = leftWidth, y = topInset)
                    .size((maxWidth - leftWidth - rightInset).coerceAtLeast(0.dp), (maxHeight - topInset).coerceAtLeast(0.dp))
                else Modifier.offset(y = topInset + playerHeight).size(maxWidth, (availableHeight - playerHeight).coerceAtLeast(0.dp))
                    .nestedScroll(header)).clipToBounds(),
            ) {
                Column(Modifier.fillMaxSize().then(if (threadVisible) Modifier.clearAndSetSemantics { hideFromAccessibility() } else Modifier)) {
                    if (pager != null) {
                        VideoTabs(tabLabels, selectedPage, showDanmaku,
                            onSelect = { index ->
                                scope.launch {
                                    if (selectedPage != index) pager.animateScrollToPage(index)
                                    else {
                                        if (!landscapePanels) header.expand()
                                        when {
                                            showReplies && index == replyTab -> commentList
                                            showPlaylistTab && index == playlistTab -> playlistList
                                            showRelatedTab -> relatedList
                                            else -> introList
                                        }.animateScrollToItem(0)
                                    }
                                }
                            },
                            onShoot = { if (!sendingDanmakuClosed()) shootDanmaku = true },
                            onToggle = ::toggleDanmaku,
                        )
                        if (tabLabels.isNotEmpty()) HorizontalPager(pager, Modifier.fillMaxWidth().weight(1f), verticalAlignment = Alignment.Top) { tab ->
                            if (!landscapePanels && tab == 0) {
                                introContent()
                                return@HorizontalPager
                            }
                            if (showRelatedTab && tab == 0) {
                                LazyColumn(Modifier.fillMaxSize(), state = relatedList, contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                    items(related, key = { "related-tab-${it.text("bvid")}" }) { item ->
                                        OutlinedCard(onClick = { onVideo(item.text("bvid")) }, modifier = Modifier.fillMaxWidth()) {
                                            Column(Modifier.padding(12.dp)) { Text(item.text("title")); Text(item.obj("owner").text("name"), style = MaterialTheme.typography.bodySmall) }
                                        }
                                    }
                                }
                                return@HorizontalPager
                            }
                            if (showPlaylistTab && tab == playlistTab) {
                                LazyColumn(Modifier.fillMaxSize(), state = playlistList, contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    items(playlist, key = { "playlist-tab-${it.cid}" }) { item ->
                                        OutlinedButton(onClick = { selectPlayback(item) }, modifier = Modifier.fillMaxWidth()) { Text(item.title + if (source?.cid == item.cid) " · 正在播放" else "") }
                                    }
                                }
                                return@HorizontalPager
                            }
                            if (showReplies && tab == replyTab) {
                                if (replyArgs != null) {
                                    replies(replyArgs, commentList, { commentCount = it.toLong() }, { position }, {
                                        if (PlaybackTransport.ownerToken == ownershipToken && source?.downloadId == ui.source?.downloadId)
                                            captureVideoFrame(view, playerBounds) else null
                                    }, { threadTarget = it })
                                } else Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                    val failure = ui.error
                                    if (failure == null) CircularProgressIndicator()
                                    else Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                        Text(failure)
                                        TextButton(onClick = { reload++ }) { Text("重试") }
                                    }
                                }
                                return@HorizontalPager
                            }
                        }
                    } else if (!landscapePanels) {
                        introContent()
                    }
                }
                if (threadVisible && openThread != null && replyArgs != null) {
                    CompositionLocalProvider(LocalViewModelStoreOwner provides threadOwner) {
                        replyThread(openThread, replyArgs, { position }, dismissThread)
                    }
                }
            }
        }
    }
    if (shareDialog && share != null) {
        val timedUrl = videoShareTime(share.url, sharePosition)
        val url = if (ugc) share.url else timedUrl
        val copy = { value: String -> shareDialog = false; context.copyPlayerText(value); onNotice("已复制") }
        Dialog(onDismissRequest = { shareDialog = false }) {
            Surface(shape = MaterialTheme.shapes.extraLarge, color = PiliPlusTheme.surfaces.dialogBackgroundColor) {
                Column(Modifier.widthIn(min = 280.dp).width(IntrinsicSize.Max).padding(vertical = 12.dp)) {
                    VideoShareOption("复制链接", dense = ugc, trailing = if (ugc && timedUrl != url) ({
                        IconButton(onClick = { copy(timedUrl) }) { Icon(Icons.Outlined.Timer, "精确分享") }
                    }) else null) { copy(url) }
                    VideoShareOption("其它app打开", dense = ugc) {
                        shareDialog = false
                        context.openPlayerExternalUrl(url)?.let(onNotice)
                    }
                    VideoShareOption("分享视频", dense = ugc) {
                        shareDialog = false
                        context.sharePlayerText(if (ugc) share.text else "${share.text} - $url")
                    }
                    if (shareToDynamic != null && seasonAccounts.main != null && share.dynamic != null) {
                        VideoShareOption("分享至动态", dense = ugc) { shareDialog = false; shareDynamic = share.dynamic }
                    }
                    if (shareToMessage != null && seasonAccounts.main != null && share.message != null) {
                        VideoShareOption("分享至消息", dense = ugc) { shareDialog = false; shareMessage = share.message }
                    }
                }
            }
        }
    }
    shareMessage?.let { content -> shareToMessage?.invoke(content) { shareMessage = null } }
    shareDynamic?.let { content -> shareToDynamic?.invoke(content) { shareDynamic = null } }
    if (shootDanmaku) ModalBottomSheet(onDismissRequest = { shootDanmaku = false }, dragHandle = null) {
        Row(Modifier.fillMaxWidth().imePadding().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(value = actions.message, onValueChange = actionsModel::setMessage, placeholder = { Text("发送弹幕") }, singleLine = true, modifier = Modifier.weight(1f))
            TextButton(onClick = { sendOptions = !sendOptions }) { Text("样式") }
            TextButton(onClick = { if (!sendingDanmakuClosed()) source?.let { actionsModel.sendDanmaku(it.cid, position, it.bvid) } },
                enabled = actions.message.isNotBlank() && source?.bvid?.isNotBlank() == true && !actions.busy) { Text("发送") }
        }
        if (sendOptions) DanmakuSendOptions(actions, actionsModel::setDanmakuMode, actionsModel::setDanmakuFontSize, actionsModel::setDanmakuColor)
    }
    VideoActionsDialogs(actionsModel, actions, resolvedPreferences.coinWithLike, savedSettings.feedBackEnable,
        onCreateFavoriteFolder, folderResult, onFolderResultConsumed) {
        settingsModel.set("coinWithLike", JsonPrimitive(it))
    }
    @Composable
    fun danmakuOptions() {
        val ruleCount = if (panel != null) settingsModel.ruleCount.collectAsStateWithLifecycle(0).value else 0
        DanmakuSettingsDialog(
            panel?.visible == true, resolvedPreferences, savedSettings.feedBackEnable,
            onPreview = { settingsModel.previewDanmaku(savedPreferences, it) },
            onDismiss = settingsModel::closeDanmaku,
            ruleCount = ruleCount,
            onManage = { settingsModel.closeDanmaku(); onManageDanmaku() },
        )
    }
    if (savedSettings.darkVideoPage) {
        PiliDarkColors(savedSettings.dynamicColor, savedSettings.customColor,
            savedSettings.int("schemeVariant", 10).takeIf { it in 0..20 } ?: 10, savedSettings.pureBlack) { danmakuOptions() }
    } else danmakuOptions()
    if (showQueue) queue?.let { list ->
        MediaQueueSheet(list, actionBvid, queueModel, onNotice, mediaCover, onDismiss = { showQueue = false },
            onSelect = { showQueue = false; selectPlayback(it) })
    }
    VideoDownloadDialog(downloadModel, downloadState, source, { settingsModel.set("cachePlayInfo", JsonPrimitive(it)) }) {
        action { context.startActivity(Intent("com.example.piliplus.SHORTCUT", android.net.Uri.parse("piliplus://download")).setPackage(context.packageName)) }
    }
}

@Composable
private fun VideoShareOption(
    label: String, dense: Boolean, trailing: (@Composable () -> Unit)? = null, action: () -> Unit,
) {
    if (!dense) {
        PlayerShareOption(label, action)
        return
    }
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(role = Role.Button, onClick = action)
        .padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f), fontSize = 14.sp)
        trailing?.invoke()
    }
}

@Composable
private fun VideoTabs(
    labels: List<String>, selected: Int, showDanmaku: Boolean,
    onSelect: (Int) -> Unit, onShoot: () -> Unit, onToggle: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth().height(45.dp).padding(end = 14.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.weight(1f)) {
            if (labels.isNotEmpty()) PrimaryTabRow(selectedTabIndex = selected, modifier = Modifier.widthIn(max = (96 * labels.size).dp),
                divider = {}, indicator = {
                    if (labels.size > 1) TabRowDefaults.PrimaryIndicator(Modifier.tabIndicatorOffset(selected, matchContentSize = true))
                }) {
                labels.forEachIndexed { index, label ->
                    Tab(selected == index, onClick = { onSelect(index) }, modifier = Modifier.height(45.dp),
                        selectedContentColor = if (labels.size == 1) colors.onSurface else colors.primary,
                        unselectedContentColor = colors.onSurfaceVariant) {
                        Text(label, fontSize = 13.sp, maxLines = 1, softWrap = false)
                    }
                }
            }
        }
        TextButton(onShoot, modifier = Modifier.height(32.dp), contentPadding = PaddingValues(0.dp)) {
            Text("发弹幕", fontSize = 12.sp, color = colors.onSurfaceVariant)
        }
        IconButton(onToggle, Modifier.size(38.dp).semantics { contentDescription = if (showDanmaku) "关闭弹幕" else "开启弹幕" }) {
            val icons = remember { FontFamily(Font(com.example.piliplus.core.designsystem.R.font.custom_icon)) }
            Text(if (showDanmaku) "\ue802" else "\ue801", fontFamily = icons, fontSize = 22.sp,
                color = if (showDanmaku) colors.secondary else colors.outline)
        }
    }
    HorizontalDivider(color = colors.outlineVariant.copy(alpha = .1f))
}
