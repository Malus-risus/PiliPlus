package com.example.piliplus.feature.browse

import android.content.ClipboardManager
import android.content.Intent
import android.content.res.Configuration
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.filled.ForwardToInbox
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.OpenInBrowser
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.StarBorder
import androidx.compose.material.icons.outlined.ThumbUp
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.ThumbUp
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import coil3.compose.AsyncImage
import com.example.piliplus.core.data.SettingsRepository
import com.example.piliplus.core.designsystem.RootFeedbackState
import com.example.piliplus.core.network.BiliApiClient
import com.example.piliplus.core.network.BiliRepository
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.roundToInt
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.longOrNull

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ArticleScreen(
    repository: BiliRepository,
    replyApi: BiliApiClient,
    args: Map<String, String>,
    replySource: BrowseDataSource,
    sessionKey: String,
    settings: SettingsRepository,
    feedback: RootFeedbackState,
    currentMid: Long?,
    historyApi: () -> BiliApiClient?,
    navigate: (String, Map<String, String>) -> Unit,
    onBack: () -> Unit,
    shareToMessage: @Composable (JsonObject, () -> Unit) -> Unit,
    publications: DynamicPublications,
) {
    val id = articleRouteId(args)
    val type = args["type"]?.trim()?.lowercase()?.ifEmpty { "read" } ?: "read"
    val context = LocalContext.current
    val clipboard = remember(context) { context.getSystemService(ClipboardManager::class.java) }
    val preferences by settings.preferences.collectAsStateWithLifecycle()
    val source = remember(repository, settings) {
        BrowseArticleSource(repository, showDynActionBar = { settings.preferences.value.bool("showDynActionBar", true) },
            historyApi = historyApi)
    }
    val vm = if (id != null && type in setOf("read", "opus")) {
        viewModel<ArticleViewModel>(key = "article:$type:$id:$sessionKey") { ArticleViewModel(source, id, type, settings) }
    } else null
    val state = vm?.state?.collectAsStateWithLifecycle()?.value ?: ArticleState(error = "专栏链接无效")
    val page = state.page
    val url = id?.let { articleUrl(page?.resolvedId ?: it, page?.resolvedType ?: type) }
    val portrait = LocalConfiguration.current.orientation != Configuration.ORIENTATION_LANDSCAPE
    val jumpToComments = "viewComment" in args || "rootRpId" in args || "comment_root_id" in args
    val headerState = rememberLazyListState(if (portrait && jumpToComments) 1 else 0)
    val listState = key(portrait) { rememberLazyListState() }
    var titleHidden by remember(page?.title, portrait) { mutableStateOf(false) }
    var showMenu by remember { mutableStateOf(false) }
    var showRatio by rememberSaveable { mutableStateOf(false) }
    var ratio by rememberSaveable { mutableFloatStateOf(preferences.double("dynamicDetailRatioV2", .6).toFloat().coerceIn(.1f, .9f)) }
    var preview by remember { mutableStateOf<Pair<List<String>, Int>?>(null) }
    var repost by remember { mutableStateOf(false) }
    val openLink: (String) -> Unit = { value ->
        replyLink(value)?.let { navigate(it.route.removePrefix("/"), it.arguments) }
    }

    LaunchedEffect(state.notice) {
        state.notice?.let { feedback.showNotice(it); vm?.clearNotice() }
    }
    LaunchedEffect(portrait) {
        // Flutter clears the comment center when the two panes separate.
        if (!portrait) headerState.requestScrollToItem(0)
    }

    Scaffold(
        topBar = {
            TopAppBar(
                expandedHeight = 56.dp,
                title = {
                    val show = titleHidden || portrait && headerState.firstVisibleItemIndex > 0
                    if (show && page != null && !page.usesOps) {
                        page.title?.let { Text(it, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                    }
                },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "返回") } },
                actions = {
                    if (!portrait) IconButton(onClick = { showRatio = true }) {
                        Icon(Icons.Filled.Tune, "页面比例调节", Modifier.size(19.dp))
                    }
                    if (url != null) {
                        IconButton(onClick = { navigate("webview", mapOf("url" to url, "inApp" to "true")) }) {
                            Icon(Icons.Outlined.OpenInBrowser, "浏览器打开", Modifier.size(19.dp))
                        }
                        Box {
                            IconButton(onClick = { showMenu = true }) { Icon(Icons.Outlined.MoreVert, "更多", Modifier.size(19.dp)) }
                            DropdownMenu(expanded = showMenu, onDismissRequest = { showMenu = false }) {
                                ArticleMenuItem("分享", Icons.Outlined.Share) {
                                    showMenu = false
                                    try {
                                        context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND)
                                            .setType("text/plain").putExtra(Intent.EXTRA_TEXT, url), null))
                                    } catch (error: RuntimeException) {
                                        feedback.showNotice(error.message ?: "分享失败")
                                    }
                                }
                                ArticleMenuItem("复制链接", Icons.Outlined.ContentCopy) {
                                    showMenu = false
                                    clipboard?.copyBrowseText(url, feedback::showNotice)
                                }
                                if (page?.canShareToMessage == true) ArticleMenuItem("分享至消息", Icons.Filled.ForwardToInbox) {
                                    showMenu = false
                                    vm?.shareToMessage()
                                }
                            }
                        }
                    }
                },
            )
        },
        bottomBar = {
            page?.stats?.let { stats ->
                Surface {
                    Column(Modifier.navigationBarsPadding()) {
                        HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = .08f))
                        Row(Modifier.fillMaxWidth()) {
                            ArticleStatButton("转发", Icons.Outlined.Share, stats.forward, Modifier.weight(1f)) {
                                if (articleDynamicId(page).isNullOrBlank()) feedback.showNotice("err: ${page.resolvedId}")
                                else repost = true
                            }
                            ArticleStatButton("收藏", if (stats.favorite?.status == true) Icons.Filled.Star else Icons.Outlined.StarBorder,
                                stats.favorite, Modifier.weight(1f), !state.favoritePending) { vm?.toggleFavorite() }
                            ArticleStatButton("评论", Icons.Outlined.ChatBubbleOutline, stats.comment, Modifier.weight(1f)) {
                                if (portrait) {
                                    headerState.requestScrollToItem(1)
                                    listState.requestScrollToItem(0)
                                }
                            }
                            ArticleStatButton("点赞", if (stats.like?.status == true) Icons.Filled.ThumbUp else Icons.Outlined.ThumbUp,
                                stats.like, Modifier.weight(1f), !state.likePending) { vm?.toggleLike() }
                        }
                    }
                }
            }
        },
    ) { padding ->
        BoxWithConstraints(Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding)) {
            if (page == null) {
                val error = state.error
                if (error == null) CircularProgressIndicator(Modifier.align(Alignment.Center))
                else Column(Modifier.align(Alignment.Center).padding(12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(error)
                    if (vm != null) TextButton(onClick = vm::retry) { Text("重试") }
                }
            } else {
                val replyArgs = remember(
                    args, page.resolvedId, page.resolvedType, page.commentId, page.commentType,
                    page.author?.mid, page.author?.name, page.author?.face,
                ) {
                    articleReplyArgs(args, page)
                }
                val body: @Composable () -> Unit = {
                    CompositionLocalProvider(LocalArticleImageQuality provides preferences.int("defaultPicQa", 10)) {
                        ArticleBody(page, onTitleHidden = { titleHidden = it }, openLink = openLink,
                            openImage = { images, index -> preview = images to index }, navigate = navigate)
                    }
                }
                val sidePadding = (maxWidth / 2 - preferences.double("smallCardWidth", 240.0).toFloat().dp).coerceAtLeast(0.dp)
                val replies: @Composable (Modifier) -> Unit = { modifier ->
                    BrowseScreen("reply", replyArgs, navigate, replyApi, currentMid, modifier,
                        sessionKey = sessionKey,
                        replyOrigin = articleReplyOrigin(args, replyArgs),
                        dataSource = replySource, showTopBar = false, showRouteLinks = false, showRefreshControl = false,
                        listState = listState, searchSettings = settings, searchFeedback = feedback,
                        replyPreamble = if (portrait) ({
                            body()
                            HorizontalDivider(Modifier.padding(vertical = 4.dp), thickness = 8.dp,
                                color = MaterialTheme.colorScheme.outline.copy(alpha = .05f))
                        }) else null,
                        replyHeaderState = headerState.takeIf { portrait },
                        locateMainReply = true,
                    )
                }
                if (portrait) replies(Modifier.fillMaxSize().padding(horizontal = sidePadding))
                else Row(Modifier.fillMaxSize().padding(horizontal = sidePadding / 4)) {
                    Column(Modifier.weight(ratio).fillMaxHeight().verticalScroll(rememberScrollState())) { body() }
                    replies(Modifier.weight(1f - ratio).fillMaxHeight())
                }
            }
        }
        if (showRatio && !portrait) Box(Modifier.fillMaxSize().padding(padding)) {
            Box(Modifier.matchParentSize().clickable(indication = null, interactionSource = null) { showRatio = false })
            Slider(value = ratio, onValueChange = { ratio = (it * 100).roundToInt() / 100f },
                modifier = Modifier.align(Alignment.TopEnd).padding(end = 16.dp).fillMaxWidth(.25f).height(32.dp),
                valueRange = 0.1f..0.9f, steps = 79, onValueChangeFinished = { vm?.saveRatio(ratio) })
            androidx.activity.compose.BackHandler { showRatio = false }
        }
    }
    state.message?.let { message -> shareToMessage(message) { vm?.dismissMessage() } }
    preview?.let { (images, index) -> BrowseImagePreview(images, index) { preview = null } }
    if (page != null && repost) ArticleRepostSheet(repository, currentMid ?: 0L, page, navigate, publications, feedback,
        onPublished = { vm?.reposted() }, onDismiss = { repost = false })
}

internal fun articleRouteId(args: Map<String, String>): Long? =
    listOfNotNull(args["id"], args["cvid"], args["cvId"]).firstOrNull { it.isNotBlank() }
        ?.trim()?.let { if (it.startsWith("cv", ignoreCase = true)) it.drop(2) else it }
        ?.toLongOrNull()?.takeIf { it > 0 }

internal fun articleUrl(id: Long, type: String) =
    if (type == "opus") "https://www.bilibili.com/opus/$id" else "https://www.bilibili.com/read/cv$id"

internal fun articleDynamicId(page: BrowseArticlePage): String? = page.opus?.idStr ?: page.read?.dynIdStr

internal fun articleVoteArgs(voteId: Long) = mapOf("id" to voteId.toString())

internal fun articleRepostMention(page: BrowseArticlePage): ReplyMention? {
    val author = page.author ?: return null
    val mid = author.mid?.takeIf { it > 0 } ?: return null
    val name = author.name?.takeIf(String::isNotBlank) ?: return null
    return ReplyMention(name, mid, secureImage(author.face.orEmpty()))
}

// Embedded posters refer to the original route. Standalone details keep the resolved source button.
internal fun articleReplyOrigin(args: Map<String, String>, replies: Map<String, String>) =
    replies + ("articleRouteId" to requireNotNull(articleRouteId(args)).toString())

internal fun articleReplyArgs(args: Map<String, String>, page: BrowseArticlePage): Map<String, String> = buildMap {
    putAll(args.filterKeys { it in setOf("rootRpId", "secondRpId", "viewComment", "comment_root_id", "comment_secondary_id", "anchor") })
    put("oid", page.commentId.toString())
    put("type", page.commentType.toString())
    val author = page.author
    author?.mid?.let { mid ->
        put("upMid", mid.toString())
        if (mid > 0L) {
            put("uploaderMid", mid.toString())
            put("uploaderName", author.name.orEmpty())
            put("uploaderFace", author.face.orEmpty())
        }
    }
    put("enterUri", articleUrl(page.resolvedId, page.resolvedType))
}

private val BrowseArticlePage.usesOps get() =
    opus?.paragraphs == null && read?.paragraphs == null && opus?.blocked == null && read?.content != null && read.type == 3

@Composable
private fun ArticleBody(
    page: BrowseArticlePage,
    onTitleHidden: (Boolean) -> Unit,
    openLink: (String) -> Unit,
    openImage: (List<String>, Int) -> Unit,
    navigate: (String, Map<String, String>) -> Unit,
) {
    val paragraphs = page.opus?.paragraphs ?: page.read?.paragraphs
    val blocked = page.opus?.blocked
    val read = page.read
    val openVote: (Long) -> Unit = { navigate("vote", articleVoteArgs(it)) }
    Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp)) {
        if (page.usesOps) {
            ArticleOpsContent(read?.ops,
                openArticle = { navigate("article", mapOf("id" to it, "type" to "read")) },
                openVideo = { openLink("https://www.bilibili.com/video/$it") }, openVote = openVote)
        } else {
            ArticleOpusTop(page.opus?.topPics, openImage)
            page.title?.let { title ->
                SelectionContainer {
                    Text(title, Modifier.onGloballyPositioned { onTitleHidden(it.boundsInWindow().isEmpty) },
                        fontSize = 17.sp, fontWeight = FontWeight.Bold)
                }
            }
            val author = page.author
            val mid = author?.mid
            val publication = (page.opus?.author?.raw?.get("pub_ts") as? JsonPrimitive)?.longOrNull
                ?.takeIf { it > 0 } ?: read?.publishTime
            Row(Modifier.then(if (mid == null) Modifier else Modifier.clickable { navigate("member", mapOf("mid" to mid.toString())) })
                .padding(vertical = 10.dp), horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically) {
                AsyncImage(author?.face?.let(::secureImage), null, Modifier.size(40.dp).clip(CircleShape), contentScale = ContentScale.Crop)
                Column {
                    Text(author?.name.orEmpty())
                    publication?.takeIf { it in 1..253402300799L }?.let {
                        Text(remember(it) { ARTICLE_DATE.format(Instant.ofEpochSecond(it).atZone(ZoneId.systemDefault())) },
                            fontSize = 11.sp, color = MaterialTheme.colorScheme.outline)
                    }
                }
            }
            ArticleOpusMetadata(page.opus?.tribees, page.opus?.collection, openLink)
            when {
                paragraphs != null -> ArticleOpusParagraphs(paragraphs, page.resolvedId, openLink, openImage, openVote)
                blocked != null -> ArticleBlockedContent(blocked, openLink)
                read?.content != null -> ArticleHtmlContent(read.content, openLink, openImage)
                else -> SelectionContainer { Text("NULL") }
            }
        }
    }
}

private val ARTICLE_DATE = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")

@Composable
private fun ArticleMenuItem(label: String, icon: ImageVector, onClick: () -> Unit) {
    DropdownMenuItem(text = { Text(label) }, leadingIcon = { Icon(icon, null, Modifier.size(19.dp)) }, onClick = onClick)
}

@Composable
internal fun ArticleStatButton(
    label: String, icon: ImageVector, stat: ArticleStatCount?, modifier: Modifier,
    enabled: Boolean = true, onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    TextButton(onClick = onClick, modifier = modifier, enabled = enabled, contentPadding = PaddingValues(horizontal = 4.dp),
        colors = ButtonDefaults.textButtonColors(contentColor = if (stat?.status == true) colors.primary else colors.outline)) {
        val count = stat?.count
        Icon(icon, if (count == null) null else label, Modifier.size(16.dp))
        Spacer(Modifier.width(8.dp))
        Text(count?.let(::shortCount) ?: label, maxLines = 1)
    }
}
