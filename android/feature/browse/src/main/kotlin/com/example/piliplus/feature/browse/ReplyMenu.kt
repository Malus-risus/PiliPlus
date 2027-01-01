package com.example.piliplus.feature.browse

import android.content.ClipboardManager
import android.content.pm.ApplicationInfo
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.CopyAll
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.SaveAlt
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material.icons.outlined.VerticalAlignTop
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.piliplus.core.data.AppPreferences
import com.example.piliplus.core.data.AccountRole
import com.example.piliplus.core.data.SessionRepository
import com.example.piliplus.core.data.SettingsRepository
import com.example.piliplus.core.designsystem.AlertDialog
import com.example.piliplus.core.designsystem.RootFeedbackState
import com.example.piliplus.core.network.ApiException
import com.example.piliplus.core.network.BiliApiClient
import com.example.piliplus.core.network.BiliEndpoints
import com.example.piliplus.core.network.BiliRepository
import com.example.piliplus.core.network.ReplyVisibility
import com.example.piliplus.core.network.checkReply
import com.example.piliplus.feature.tools.DeepLinkParser
import com.example.piliplus.feature.tools.ReplyPoster
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

internal data class ReplyMenuPermissions(
    val delete: Boolean, val block: Boolean, val report: Boolean, val pin: Boolean, val check: Boolean,
)

internal fun replyId(raw: kotlinx.serialization.json.JsonObject, fallback: String = "") =
    raw.number("rpid_str", raw.number("id", raw.number("rpid", fallback.toLongOrNull() ?: 0L)))
internal fun replyId(item: BrowseItem) = replyId(item.raw, item.id)

internal fun replyMenuPermissions(item: BrowseItem, mid: Long?, upMid: Long, main: Boolean, debug: Boolean = false) =
    ReplyMenuPermissions(
        delete = mid != null && mid > 0 && (mid == upMid || mid == item.raw.obj("member").number("mid", item.raw.number("mid"))),
        block = mid == null || mid == 0L, report = mid != null && mid != 0L,
        pin = main && mid != null && mid > 0 && mid == upMid,
        check = debug || mid != null && mid > 0 && mid == item.raw.obj("member").number("mid", item.raw.number("mid")),
    )

internal fun replyTopParameters(item: BrowseItem, pinned: Boolean): Map<String, Any> {
    val oid = item.raw.number("oid", item.arguments["oid"]?.toLongOrNull() ?: 0L)
    val type = item.raw.number("type", item.arguments["type"]?.toLongOrNull() ?: 0L)
    val id = replyId(item)
    require(oid > 0 && type in 1..Int.MAX_VALUE.toLong() && id > 0) { "评论标识缺失" }
    return mapOf("oid" to oid, "type" to type.toInt(), "rpid" to id, "action" to if (pinned) 0 else 1)
}

internal fun replyCheckParameters(item: BrowseItem, main: Boolean): Map<String, Any> {
    val oid = item.raw.number("oid", item.arguments["oid"]?.toLongOrNull() ?: 0L)
    val type = item.raw.number("type", item.arguments["type"]?.toLongOrNull() ?: 0L)
    val id = replyId(item)
    val fallbackRoot = item.arguments["root"]?.toLongOrNull()?.takeUnless { main || it == id } ?: 0L
    val root = item.raw.number("root_str", item.raw.number("root", fallbackRoot))
    require(oid > 0 && type in 1..Int.MAX_VALUE.toLong() && id > 0 && root >= 0) { "评论标识缺失" }
    return mapOf("oid" to oid, "type" to type.toInt(), "rpid" to id, "root" to root)
}

internal fun replyPosterUri(rows: List<BrowseItem>, origin: Map<String, String> = emptyMap()): String {
    val row = requireNotNull(rows.firstOrNull()) { "评论链为空" }
    val params = replyCheckParameters(row, row.id == row.arguments["root"])
    val root = params.getValue("root") as Long
    val id = params.getValue("rpid") as Long
    val type = params.getValue("type") as Int
    val oid = params.getValue("oid") as Long
    val target = if (root > 0) root else id
    val episode = origin["videoEpisode"]?.toLongOrNull()?.takeIf { it > 0 }
    if (type == 1 && episode == null && origin.isNotEmpty()) {
        val part = origin["videoPart"]?.toIntOrNull() ?: 1
        return "https://www.bilibili.com/video/av$oid?comment_on=1&comment_root_id=$target" +
            (if (root > 0) "&comment_secondary_id=$id" else "") + (if (part > 1) "&p=$part" else "")
    }
    val source = origin["enterUri"]?.takeIf { DeepLinkParser.commentSource(it) != null }
    val article = origin["articleRouteId"]?.toLongOrNull()?.takeIf { it > 0 }
    val query = buildList {
        if (root > 0) add("anchor=$id")
        when {
            episode != null -> add("enterUri=bilibili://pgc/season/ep/$episode")
            article != null -> add("enterUri=bilibili://following/detail/$article")
            source != null -> add("enterUri=" + java.net.URLEncoder.encode(source, "UTF-8"))
            type in setOf(11, 12, 17) -> add("enterUri=bilibili://following/detail/$oid")
        }
    }
    return "bilibili://comment/detail/$type/$oid/$target/" + if (query.isEmpty()) "" else query.joinToString("&", "?")
}

internal suspend fun <T> replyMenuAction(action: suspend () -> T, success: (T) -> Unit) = success(action())
internal fun replyMenuShouldDismiss(completed: Boolean, dismissOnSuccess: Boolean) = !completed || dismissOnSuccess

val LocalOnReplyReportStarted = compositionLocalOf<((Job) -> Unit)?> { null }

/** One open report per BrowseViewModel, retained while its navigation entry is covered. */
internal class ReplyReportState {
    internal class Form(val item: BrowseItem, val api: BiliApiClient, val ownsMain: () -> Boolean) {
        val saveKey: String = UUID.randomUUID().toString()
    }

    var form by mutableStateOf<Form?>(null)
        private set
    val item: BrowseItem? get() = form?.item
    fun open(item: BrowseItem, api: BiliApiClient, sessionKey: String?): Boolean {
        val sessions = api.session as? SessionRepository ?: return false
        val role = AccountRole.MAIN
        val owner = sessions.accountFor(role)?.takeUnless { it.needsLogin } ?: return false
        val dynamicKey = sessionKey?.takeUnless { it == owner.roleKey }
        if (!sessions.ownsPage(owner.roleKey, dynamicKey = dynamicKey)) return false
        val bound = api.boundTo(BiliEndpoints.replyReport)
        val ownsMain = { sessions.isCurrent(bound.session, role) && sessions.ownsPage(owner.roleKey, dynamicKey = dynamicKey) }
        if (!ownsMain()) return false
        form = Form(item, bound, ownsMain)
        return true
    }

    fun isCurrent(form: Form): Boolean = this.form === form && form.ownsMain()

    fun close(form: Form) {
        if (this.form === form) this.form = null
    }
}

internal class ReplyMenuViewModel(api: BiliApiClient, private val settings: SettingsRepository, sessionKey: String? = null) : ViewModel() {
    private val api = if (sessionKey != null && api.session is SessionRepository) {
        BiliApiClient((api.session as SessionRepository).requestsWhileMain(sessionKey), api.httpClient)
    } else api
    private val repository = BiliRepository(this.api)
    private var reportJob: Job? = null
    private var reportIsCurrent: (() -> Boolean)? = null

    private fun <T> act(notice: (String) -> Unit, dismiss: () -> Unit, dismissOnSuccess: Boolean = true, success: (T) -> Unit = {}, action: suspend () -> T) {
        viewModelScope.launch {
            var completed = false
            try { replyMenuAction(action, success); completed = true }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (error: Exception) { notice("操作失败：" + error.message.orEmpty()) }
            finally { if (replyMenuShouldDismiss(completed, dismissOnSuccess)) dismiss() }
        }
    }

    fun block(item: BrowseItem, notice: (String) -> Unit, dismiss: () -> Unit, remove: () -> Unit) = act(notice, dismiss, success = { _ ->
        remove(); notice("屏蔽成功")
    }) {
        val mid = item.raw.obj("member").number("mid", item.raw.number("mid"))
        settings.blockUser(mid)
    }

    fun report(item: BrowseItem, reason: Int, description: String?, blacklist: Boolean,
        notice: (String) -> Unit, dismiss: () -> Unit, remove: () -> Unit, onLoading: (Boolean) -> Unit,
        reportApi: BiliApiClient = api.boundTo(BiliEndpoints.replyReport), isCurrent: () -> Boolean = { true },
    ): Job? {
        if (!isCurrent() || reportJob?.isActive == true && reportIsCurrent?.invoke() == true) return null
        return viewModelScope.launch(start = CoroutineStart.LAZY) {
            if (!isCurrent()) return@launch
            try {
                try {
                    onLoading(true)
                    val oid = item.raw.number("oid", item.arguments["oid"]?.toLongOrNull() ?: 0L)
                    val id = replyId(item)
                    require(oid > 0 && id > 0) { "评论标识缺失" }
                    BiliRepository(reportApi).reportReply(oid, id, reason, description, blacklist)
                } finally {
                    onLoading(false)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: ApiException) {
                if (isCurrent()) notice(error.message.orEmpty())
                return@launch
            } catch (error: Exception) {
                if (isCurrent()) notice("提交失败：" + error.message.orEmpty())
                return@launch
            }
            if (!isCurrent()) return@launch
            remove()
            notice("举报成功")
            dismiss()
        }.also {
            reportIsCurrent = isCurrent
            reportJob = it
            it.start()
        }
    }

    fun pin(item: BrowseItem, currentlyPinned: Boolean, notice: (String) -> Unit, dismiss: () -> Unit,
        pinned: (Boolean) -> Unit) = act(notice, dismiss, success = { _ ->
        pinned(!currentlyPinned); notice(if (currentlyPinned) "取消置顶成功" else "置顶成功")
    }) { api.post(BiliEndpoints.replyTop, replyTopParameters(item, currentlyPinned)) }

    fun check(item: BrowseItem, main: Boolean, notice: (String) -> Unit, dismiss: () -> Unit, result: (ReplyVisibility) -> Unit) = act(notice, dismiss, dismissOnSuccess = false, success = {
        result(it)
    }) {
        val parameters = replyCheckParameters(item, main)
        repository.checkReply(parameters.getValue("oid") as Long, parameters.getValue("type") as Int,
            parameters.getValue("rpid") as Long, parameters.getValue("root") as Long)
    }

    fun addFilter(before: String, selected: String, notice: (String) -> Unit, dismiss: () -> Unit) = act(notice, dismiss, success = { _ ->
        notice("已保存")
    }) { settings.addReplyFilter(before, selected) }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ReplyMenu(
    item: BrowseItem, mid: Long?, upMid: Long, main: Boolean, chain: List<BrowseItem>, origin: Map<String, String>, api: BiliApiClient,
    settings: SettingsRepository, preferences: AppPreferences, navigate: (String, Map<String, String>) -> Unit,
    dismiss: () -> Unit, remove: () -> Unit, deleted: () -> Unit, pinned: (Boolean) -> Unit, notice: (String) -> Unit,
    report: ReplyReportState, reportApi: BiliApiClient, feedback: RootFeedbackState?, sessionKey: String?,
) {
    val vm: ReplyMenuViewModel = viewModel(key = "reply-menu-$sessionKey-${item.id}") { ReplyMenuViewModel(api, settings, sessionKey) }
    val context = LocalContext.current
    val theme = replyWebTheme(preferences)
    val clipboard = remember(context) { context.getSystemService(ClipboardManager::class.java) }
    fun copy(value: String) {
        try { clipboard?.copyBrowseText(value, notice) }
        catch (_: RuntimeException) { notice("复制失败") }
    }
    val permission = replyMenuPermissions(item, mid, upMid, main, context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0)
    val message = item.raw.textAt("content", "message")
    val member = item.raw.obj("member")
    var dialog by remember { mutableStateOf("") }
    val form = report.form
    val reportFields = rememberSaveableStateHolder()
    var checkResult by remember { mutableStateOf<ReplyVisibility?>(null) }
    var showMenu by remember { mutableStateOf(true) }
    var poster by remember { mutableStateOf<Pair<String, List<BrowseItem>>?>(null) }
    fun save(rows: List<BrowseItem>) {
        showMenu = false
        try {
            poster = replyPosterUri(rows, origin) to rows
        } catch (error: IllegalArgumentException) {
            notice(error.message ?: "评论标识缺失")
            dismiss()
        }
    }
    if (showMenu && form == null) ModalBottomSheet(onDismissRequest = dismiss) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(bottom = 16.dp)) {
            if (permission.delete) ListItem({ Text("删除", color = MaterialTheme.colorScheme.error) },
                Modifier.clickable { showMenu = false; dialog = "delete" },
                leadingContent = { Icon(Icons.Outlined.Delete, null, tint = MaterialTheme.colorScheme.error) })
            if (permission.block) ListItem({ Text("屏蔽", color = MaterialTheme.colorScheme.error) }, Modifier.clickable {
                showMenu = false
                vm.block(item, notice, dismiss, remove)
            }, leadingContent = { Icon(Icons.Outlined.ErrorOutline, null, tint = MaterialTheme.colorScheme.error) })
            if (permission.report) ListItem({ Text("举报", color = MaterialTheme.colorScheme.error) },
                Modifier.clickable {
                    if (report.open(item, reportApi, sessionKey)) {
                        showMenu = false
                        dismiss()
                    }
                },
                leadingContent = { Icon(Icons.Outlined.ErrorOutline, null, tint = MaterialTheme.colorScheme.error) })
            if (permission.pin) {
                val isPinned = item.raw.obj("reply_control").flag("is_up_top") == true
                ListItem({ Text(if (isPinned) "取消置顶" else "置顶") }, Modifier.clickable {
                    showMenu = false
                    vm.pin(item, isPinned, notice, dismiss, pinned)
                }, leadingContent = { Icon(Icons.Outlined.VerticalAlignTop, null) })
            }
            ListItem({ Text("复制全部") }, Modifier.clickable { dismiss(); copy(message) },
                leadingContent = { Icon(Icons.Outlined.CopyAll, null) })
            ListItem({ Text("自由复制") }, Modifier.clickable { showMenu = false; dialog = "copy" },
                leadingContent = { Icon(Icons.Outlined.ContentCopy, null) })
            ListItem({ Text("保存评论") }, Modifier.clickable { save(listOf(item)) },
                leadingContent = { Icon(Icons.Outlined.SaveAlt, null) })
            if (chain.isNotEmpty()) ListItem({ Text("保存评论链") }, Modifier.clickable { save(chain) },
                leadingContent = { Icon(Icons.Outlined.SaveAlt, null) })
            if (permission.check) ListItem({ Text("检查评论") }, Modifier.clickable {
                showMenu = false
                vm.check(item, main, notice, dismiss) { checkResult = it }
            }, leadingContent = { Icon(Icons.Outlined.Shield, null) })
        }
    }
    when (dialog) {
        "delete" -> AlertDialog(onDismissRequest = { dialog = ""; dismiss() }, title = { Text("删除评论") },
            text = { Text(buildAnnotatedString {
                append("确定删除这条评论吗？\n\n")
                if (mid != member.number("mid", item.raw.number("mid"))) {
                    withStyle(SpanStyle(color = MaterialTheme.colorScheme.primary)) { append("@" + member.str("uname", member.str("name"))) }
                    append(":\n")
                }
                append(message)
            }) },
            dismissButton = { TextButton({ dialog = ""; dismiss() }) { Text("取消", color = MaterialTheme.colorScheme.outline) } },
            confirmButton = { TextButton({ dialog = ""; dismiss(); deleted() }) { Text("确定") } })
        "copy" -> MyReplyCopyDialog(item.raw.obj("content"), preferences, { dialog = ""; dismiss() }, navigate,
            { before, selected -> vm.addFilter(before, selected, notice, dismiss) }, notice)
    }
    if (form != null) {
        val sessions = reportApi.session as? SessionRepository
        val roles = sessions?.roleAccounts?.collectAsStateWithLifecycle()?.value
        fun closeReport() {
            if (report.form !== form) return
            reportFields.removeState(form.saveKey)
            report.close(form)
            dismiss()
        }
        LaunchedEffect(form, roles?.get(AccountRole.MAIN)?.roleKey) {
            if (!report.isCurrent(form)) closeReport()
        }
        DisposableEffect(form) {
            onDispose { if (report.form !== form) reportFields.removeState(form.saveKey) }
        }
        if (LocalBrowsePageActive.current && report.isCurrent(form)) reportFields.SaveableStateProvider(form.saveKey) {
            val onReportStarted = LocalOnReplyReportStarted.current
            MyReplyReport(dismiss = ::closeReport, web = {
                val oid = form.item.raw.number("oid", form.item.arguments["oid"]?.toLongOrNull() ?: 0L)
                val type = form.item.raw.number("type", form.item.arguments["type"]?.toLongOrNull() ?: 0L)
                val url = "https://www.bilibili.com/h5/comment/report?oid=$oid&pageType=$type&rpid=${replyId(form.item)}&platform=android&build=8430300&$theme"
                if (report.isCurrent(form)) navigate("webview", mapOf("url" to url))
            }, block = {
                if (report.isCurrent(form)) {
                    closeReport()
                    vm.block(form.item, notice, {}, remove)
                }
            }) { reason, description, blacklist ->
                var finishLoading: (() -> Unit)? = null
                val job = vm.report(form.item, reason, description, blacklist, notice, ::closeReport, remove,
                    { visible ->
                        if (visible) finishLoading = feedback?.beginRemoteLoading() else finishLoading?.invoke()
                    }, form.api, { report.isCurrent(form) })
                if (job != null) onReportStarted?.invoke(job)
            }
        }
    }
    poster?.let { (uri, rows) ->
        ReplyPoster(uri, dismiss) { rows.forEach { MyReplyItem(it.raw, preferences, navigate) } }
    }
    checkResult?.let { result ->
        ReplyCheckDialog(item.raw, result, theme, ::copy, navigate, dismiss, item.arguments)
    }
}
