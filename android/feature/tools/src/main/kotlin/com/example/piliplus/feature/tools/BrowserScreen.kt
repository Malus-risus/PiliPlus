package com.example.piliplus.feature.tools

import android.annotation.SuppressLint
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.URLUtil
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.example.piliplus.core.designsystem.AlertDialog
import com.example.piliplus.core.network.BiliApiClient
import java.io.ByteArrayInputStream
import java.net.URI
import java.net.URLDecoder
import java.util.Locale
import org.json.JSONObject

@SuppressLint("SetJavaScriptEnabled")
@Suppress("DEPRECATION")
@Composable
internal fun BrowserScreen(
    args: Map<String, String>, navigate: (String, Map<String, String>) -> Unit,
    webViewCookies: (() -> List<String>)?, webViewSession: Pair<String, Long>?,
) {
    val context = LocalContext.current
    val dispatcher = LocalOnBackPressedDispatcherOwner.current?.onBackPressedDispatcher
    val navigateLatest by rememberUpdatedState(navigate)
    val cookieSupplier by rememberUpdatedState(webViewCookies)
    val initial = remember(args["url"]) { runCatching { browserInitialUrl(args["url"] ?: "https://www.bilibili.com") } }
    val history = rememberSaveable(args["url"]) { Bundle() }
    var address by rememberSaveable(args["url"]) { mutableStateOf(initial.getOrDefault(args["url"].orEmpty())) }
    var title by remember(args["pageTitle"], address) { mutableStateOf(args["pageTitle"]?.takeIf(String::isNotBlank) ?: address) }
    var progress by remember { mutableStateOf(100) }
    var error by remember { mutableStateOf(initial.exceptionOrNull()?.message.orEmpty()) }
    var external by remember { mutableStateOf<String?>(null) }
    var download by remember { mutableStateOf<BrowserDownload?>(null) }
    var menu by remember { mutableStateOf(false) }
    var view by remember { mutableStateOf<WebView?>(null) }
    var closing by remember { mutableStateOf(false) }
    var replacement by remember { mutableStateOf<DeepLinkTarget?>(null) }
    var routed by remember { mutableStateOf(false) }
    val snackbar = remember { SnackbarHostState() }

    fun synchronizeCookies() {
        val supplier = cookieSupplier ?: return
        val cookies = CookieManager.getInstance()
        listOf("SESSDATA", "bili_jct", "DedeUserID", "DedeUserID__ckMd5", "sid").forEach { name ->
            cookies.setCookie("https://www.bilibili.com", "$name=; Max-Age=0; Domain=.bilibili.com; Path=/")
        }
        supplier().forEach { cookies.setCookie("https://www.bilibili.com", it) }
        cookies.flush()
    }
    var syncedSession by remember { mutableStateOf(webViewSession) }
    LaunchedEffect(webViewSession) {
        if (syncedSession != webViewSession && view != null) {
            try {
                synchronizeCookies()
            } catch (_: RuntimeException) {
                // The page stays open and the existing manual sync action can retry.
                return@LaunchedEffect
            }
        }
        syncedSession = webViewSession
    }
    fun launchExternal(url: String) {
        runCatching {
            require(browserCanOpenExternally(url)) { "无法打开此链接" }
            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addCategory(Intent.CATEGORY_BROWSABLE))
        }.onFailure { Toast.makeText(context, it.message ?: "没有能够打开此链接的应用", Toast.LENGTH_SHORT).show() }
    }
    fun openNative(url: String): Boolean {
        if (args["inApp"] == "true") return false
        val target = DeepLinkParser.parse(url)?.takeIf { it.route != "/webview" } ?: return false
        if (!routed) {
            routed = true
            progress = 100
            if (args["off"] == "true" || args["resolveShortLink"] == "true") { replacement = target; closing = true }
            else navigateLatest(target.route, target.arguments)
        }
        return true
    }
    BackHandler(!closing && view?.canGoBack() == true) { view?.goBack() }
    LaunchedEffect(closing) {
        if (closing) {
            dispatcher?.onBackPressed()
            replacement?.let { navigateLatest(it.route, it.arguments) }
        }
    }
    LaunchedEffect(external) {
        val url = external ?: return@LaunchedEffect
        if (snackbar.showSnackbar("当前网页将要打开外部链接，是否打开", actionLabel = "打开", withDismissAction = true, duration = SnackbarDuration.Short) == SnackbarResult.ActionPerformed) launchExternal(url)
        external = null
    }
    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize()) {
            Row(Modifier.fillMaxWidth().padding(start = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(title.ifEmpty { address }, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium)
                Box {
                    IconButton(onClick = { menu = true }) { Icon(Icons.Default.MoreVert, "显示菜单") }
                    DropdownMenu(menu, onDismissRequest = { menu = false }) {
                        listOf("刷新", "复制链接", "浏览器中打开", "清除缓存", "重新设置Cookie", "返回").forEachIndexed { index, item ->
                            if (index == 5) HorizontalDivider()
                            DropdownMenuItem(text = { Text(item, color = if (index == 5) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface) }, onClick = {
                                menu = false
                                when (index) {
                                    0 -> view?.reload()
                                    1 -> {
                                        (context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText(title, view?.url ?: address))
                                        Toast.makeText(context, "已复制", Toast.LENGTH_SHORT).show()
                                    }
                                    2 -> launchExternal(view?.url ?: address)
                                    3 -> runCatching { view?.clearCache(true); view?.clearHistory() }
                                        .onSuccess { Toast.makeText(context, "已清理", Toast.LENGTH_SHORT).show() }
                                        .onFailure { Toast.makeText(context, it.message, Toast.LENGTH_SHORT).show() }
                                    4 -> runCatching { synchronizeCookies() }
                                        .onSuccess { Toast.makeText(context, "设置成功，刷新或重新打开网页", Toast.LENGTH_SHORT).show() }
                                        .onFailure { Toast.makeText(context, it.message, Toast.LENGTH_SHORT).show() }
                                    5 -> if (view?.canGoBack() == true) view?.goBack() else { closing = true }
                                }
                            })
                        }
                    }
                }
            }
            if (progress < 100) LinearProgressIndicator(progress = { progress / 100f }, modifier = Modifier.fillMaxWidth())
            if (error.isNotBlank()) ToolMessage(error, error = true)
            AndroidView(
                factory = { ctx -> WebView(ctx).apply {
                    view = this
                    clearCache(true)
                    settings.javaScriptEnabled = true
                    settings.domStorageEnabled = true
                    settings.allowFileAccess = false
                    settings.allowContentAccess = false
                    settings.mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
                    settings.userAgentString = browserUserAgent(args["uaType"])
                    if (Build.VERSION.SDK_INT >= 33) settings.isAlgorithmicDarkeningAllowed = true
                    else if (Build.VERSION.SDK_INT >= 29) settings.forceDark = WebSettings.FORCE_DARK_AUTO
                    CookieManager.getInstance().setAcceptCookie(true)
                    synchronizeCookies()
                    addJavascriptInterface(BrowserCallbacks(
                        finish = { post { if (browserNotePage(url.orEmpty())) closing = true } },
                        info = { post {
                            if (browserNotePage(url.orEmpty())) Uri.parse(url).getQueryParameter("oid")?.toLongOrNull()?.takeIf { it > 0 }
                                ?.let { navigateLatest("/videoV", mapOf("aid" to it.toString())) }
                        } },
                    ), "PiliPlus")
                    webChromeClient = object : WebChromeClient() {
                        override fun onProgressChanged(view: WebView?, value: Int) { progress = value.coerceIn(0, 100) }
                        override fun onReceivedTitle(view: WebView?, value: String?) { title = value.orEmpty() }
                        override fun onCloseWindow(window: WebView?) { closing = true }
                    }
                    webViewClient = object : WebViewClient() {
                        override fun onPageStarted(webView: WebView?, url: String?, favicon: Bitmap?) {
                            address = url ?: address
                            progress = 0
                            error = ""
                            if (args["resolveShortLink"] == "true" && url != null && openNative(url)) webView?.stopLoading()
                        }
                        override fun onReceivedError(view: WebView?, request: WebResourceRequest?, failure: WebResourceError?) {
                            if (request?.isForMainFrame == true) { error = failure?.description?.toString() ?: "网页加载失败"; ToolLog.add("WebView", error) }
                        }
                        override fun shouldInterceptRequest(view: WebView?, request: WebResourceRequest?): WebResourceResponse? {
                            if (request != null && browserBlocksPassportRequest(request.url.toString())) {
                                view?.post { progress = 100 }
                                return WebResourceResponse("text/plain", "utf-8", ByteArrayInputStream(byteArrayOf()))
                            }
                            return null
                        }
                        override fun shouldOverrideUrlLoading(webView: WebView?, request: WebResourceRequest?): Boolean {
                            if (request?.isForMainFrame != true) return false
                            val url = request.url.toString()
                            if (openNative(url)) return true
                            if (request.url.scheme?.lowercase(Locale.ROOT) in setOf("http", "https", "about")) return false
                            progress = 100
                            if (browserCanOpenExternally(url)) external = url
                            return true
                        }
                        override fun onPageFinished(webView: WebView?, url: String?) {
                            progress = 100
                            browserPageScript(url.orEmpty(), args["title"])?.let { webView?.evaluateJavascript(it, null) }
                            webView?.saveState(history)
                            CookieManager.getInstance().flush()
                        }
                    }
                    setDownloadListener { url, _, disposition, mime, size ->
                        val guessed = URLUtil.guessFileName(url, disposition, mime)
                        val name = runCatching { URLDecoder.decode(guessed.replace("+", "%2B"), "UTF-8") }.getOrDefault(guessed)
                        download = BrowserDownload(url, name, size)
                        progress = 100
                    }
                    initial.onSuccess { if (restoreState(history) == null) loadUrl(address) }
                } },
                modifier = Modifier.fillMaxWidth().weight(1f),
                onRelease = { webView -> webView.saveState(history); webView.stopLoading(); webView.removeJavascriptInterface("PiliPlus"); webView.webChromeClient = null; webView.destroy(); view = null },
            )
        }
        SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter))
    }
    download?.let { file ->
        AlertDialog(
            onDismissRequest = { download = null }, title = { Text("下载文件: ${file.name} ?") }, text = { SelectionContainer { Text(file.url) } },
            confirmButton = { TextButton(onClick = { download = null; launchExternal(file.url) }) { Text("确定 (${browserFileSize(file.size)})") } },
            dismissButton = { TextButton(onClick = { download = null }) { Text("取消") } },
        )
    }
}

private data class BrowserDownload(val url: String, val name: String, val size: Long)

private class BrowserCallbacks(private val finish: () -> Unit, private val info: () -> Unit) {
    @JavascriptInterface fun finishButtonClicked() = finish()
    @JavascriptInterface fun infoBarClicked() = info()
}

internal fun browserInitialUrl(value: String): String {
    val raw = value.trim()
    val normalized = when {
        raw.startsWith("//") -> "https:$raw"
        URI(raw).scheme == null -> "https://$raw"
        raw.startsWith("http://", ignoreCase = true) -> "https://" + raw.drop(7)
        else -> raw
    }
    ToolsHttp.httpUri(normalized)
    return normalized
}

internal fun browserUserAgent(type: String?): String = if (type == "pc")
    "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/15.2 Safari/605.1.15"
else BiliApiClient.BROWSER_USER_AGENT

internal fun browserNotePage(url: String): Boolean = runCatching {
    URI(url).let { it.scheme.equals("https", true) && it.host == "www.bilibili.com" && it.path.orEmpty().startsWith("/h5/note-app") }
}.getOrDefault(false)

internal fun browserBlocksPassportRequest(url: String): Boolean = runCatching {
    URI(url).let { it.scheme.equals("https", true) && it.host == "passport.bilibili.com" && it.path.orEmpty().startsWith("/x/passport-login/web") }
}.getOrDefault(false)

internal fun browserCanOpenExternally(url: String): Boolean = runCatching {
    val uri = URI(url)
    val scheme = uri.scheme?.lowercase(Locale.ROOT) ?: return@runCatching false
    if (scheme in setOf("http", "https")) ToolsHttp.httpUri(url)
    scheme !in setOf("javascript", "file", "content", "data", "blob", "about")
}.getOrDefault(false)

internal fun browserFileSize(bytes: Long): String {
    val units = listOf("B", "K", "M", "G", "T", "P")
    var value = bytes.toDouble()
    var index = 0
    while (value >= 1_024 && index < units.lastIndex) { value /= 1_024; index++ }
    return String.format(Locale.ROOT, "%.2f%s", value, units[index])
}

internal fun browserPageScript(url: String, noteTitle: String?): String? {
    if (browserNotePage(url)) {
        val title = noteTitle?.let(JSONObject::quote) ?: "null"
        return """
            (function() {
              if (window.__piliNote) return;
              window.__piliNote = true;
              document.addEventListener('click', function(e) {
                if (e.target && e.target.closest && e.target.closest('.finish-btn')) window.PiliPlus.finishButtonClicked();
                if (e.target && e.target.closest && e.target.closest('.info-bar')) window.PiliPlus.infoBarClicked();
              }, true);
              var title = $title;
              if (title === null) return;
              var open = XMLHttpRequest.prototype.open, send = XMLHttpRequest.prototype.send;
              XMLHttpRequest.prototype.open = function(method, url) { this.__piliUrl = String(url); return open.apply(this, arguments); };
              XMLHttpRequest.prototype.send = function(data) {
                if (typeof data === 'string' && /^(?:https?:)?\/\/api\.bilibili\.com\/x\/note\/add/.test(this.__piliUrl || ''))
                  data = data.replace('&title=--&', '&title=' + encodeURIComponent(title) + '&');
                return send.call(this, data);
              };
            })();
        """.trimIndent()
    }
    val live = runCatching { URI(url).let { it.scheme.equals("https", true) && it.host == "live.bilibili.com" } }.getOrDefault(false)
    return if (live) """
        (function() {
          if (document.getElementById('pili-live-style')) return;
          var style = document.createElement('style'); style.id = 'pili-live-style';
          style.textContent = 'div.open-app-btn.bili-btn-warp {display:none !important;} #app__display-area > div.control-panel {display:none !important;}';
          (document.head || document.documentElement).appendChild(style);
        })();
    """.trimIndent() else null
}
