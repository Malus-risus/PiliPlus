package com.example.piliplus.feature.tools

import android.content.Intent
import android.net.Uri
import android.os.SystemClock
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.outlined.OpenInBrowser
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewModelScope
import com.example.piliplus.core.data.SessionRepository
import com.example.piliplus.core.network.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject

private data class LoginQrState(
    val url: String = "", val seconds: Int = 180, val status: String = "",
    val loading: Boolean = true, val error: String? = null, val success: Boolean = false,
)

internal fun qrSeconds(elapsedMs: Long) = (180L - elapsedMs.coerceAtLeast(0) / 1000).coerceAtLeast(0).toInt()

internal fun loginQrUrl(value: String): String {
    val url = ToolsHttp.httpUri(value)
    require(url.scheme == "https" && url.host == "passport.bilibili.com" && url.port in setOf(-1, 443) &&
        value.length <= 1024 && value.toByteArray().size <= 2048)
    return value
}

private class QrLoginRepository(private val sessions: SessionRepository, repository: BiliRepository) {
    private val pending = sessions.newLoginSession()
    private val api = BiliApiClient(pending, repository.api.httpClient.newBuilder().followRedirects(false).build())

    suspend fun create(): Pair<String, String> {
        val fields = mapOf("local_id" to "0", "platform" to "android", "mobi_app" to "android_hd")
        val data = api.post(BiliEndpoints.getTVCode, query = AppSigner.sign(fields, System.currentTimeMillis() / 1000))
        val code = data.string("auth_code")
        require(code.isNotBlank())
        return code to loginQrUrl(data.string("url"))
    }

    suspend fun poll(code: String): JsonObject {
        val fields = mapOf("auth_code" to code, "local_id" to "0")
        return api.postEnvelope(BiliEndpoints.qrcodePoll, query = AppSigner.sign(fields, System.currentTimeMillis() / 1000))
    }

    suspend fun complete(data: JsonObject) {
        val cookies = data.obj("cookie_info").array("cookies").map { it.asObject() }
        val header = cookies.joinToString("; ") {
            val name = it.string("name")
            val value = it.string("value")
            require(name.matches(Regex("[A-Za-z0-9_-]+")) && value.none { ch -> ch == ';' || ch.isISOControl() })
            "$name=$value"
        }
        pending.importCookieHeader(header)
        val profile = BiliRepository(api).nav()
        val mid = profile.long("mid")
        require(profile.boolean("isLogin") && mid > 0)
        cookies.firstOrNull { it.string("name") == "DedeUserID" }?.let { require(it.long("value") == mid) }
        currentCoroutineContext().ensureActive()
        sessions.completeLogin(pending, profile, data.string("access_token").ifBlank { null }, data.string("refresh_token").ifBlank { null })
    }
}

private class QrLoginModel(private val sessions: SessionRepository, private val repository: BiliRepository) : ViewModel() {
    private val mutable = MutableStateFlow(LoginQrState())
    val state = mutable.asStateFlow()
    private var job: Job? = null
    private var timer: Job? = null
    private var visible = false
    private var completing = false
    private var issued = 0L

    fun resume() {
        visible = true
        val current = state.value
        if (!current.success && !completing && (job == null || current.seconds == 0)) refresh()
    }

    fun pause() { visible = false }

    fun refresh() {
        if (completing || mutable.value.success) return
        job?.cancel()
        timer?.cancel()
        mutable.value = LoginQrState()
        job = viewModelScope.launch {
            try {
                val repo = QrLoginRepository(sessions, repository)
                val (code, url) = repo.create()
                issued = SystemClock.elapsedRealtime()
                mutable.value = LoginQrState(url = url, loading = false)
                timer = viewModelScope.launch {
                    while (isActive) {
                        delay(1000)
                        val left = qrSeconds(SystemClock.elapsedRealtime() - issued)
                        if (left == 0) {
                            mutable.update { it.copy(seconds = 0, status = "二维码已过期，请刷新") }
                            job?.cancel()
                            break
                        }
                        mutable.update { it.copy(seconds = left) }
                    }
                }
                while (isActive) {
                    delay(1000)
                    if (!visible || qrSeconds(SystemClock.elapsedRealtime() - issued) == 0) continue
                    val response = try { repo.poll(code) }
                    catch (e: CancellationException) { throw e }
                    catch (_: Exception) { mutable.update { it.copy(status = "请求失败，请稍后重试") }; continue }
                    ensureActive()
                    when (response.int("code")) {
                        0 -> {
                            timer?.cancel()
                            completing = true
                            repo.complete(response.obj("data"))
                            mutable.update { it.copy(status = "扫码成功", success = true, url = "") }
                            break
                        }
                        86038 -> {
                            timer?.cancel()
                            mutable.update { it.copy(seconds = 0, status = "二维码已过期，请刷新") }
                            break
                        }
                        else -> mutable.update { it.copy(status = response.string("message")) }
                    }
                }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) {
                timer?.cancel()
                mutable.value = LoginQrState(loading = false, error = "请求失败，请稍后重试")
            } finally { completing = false }
        }
    }

    fun consumed() {
        job = null
        mutable.value = LoginQrState()
    }
}

/** Mount inside the account page's active 扫码 tab. Credentials stay in the isolated login session. */
@Composable
fun QrLoginPanel(sessions: SessionRepository, repository: BiliRepository, onSignedIn: () -> Unit) {
    val model = viewModel<QrLoginModel> { QrLoginModel(sessions, repository) }
    val state by model.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    LifecycleResumeEffect(model) {
        model.resume()
        onPauseOrDispose { model.pause() }
    }
    LaunchedEffect(state.success) {
        if (state.success) { model.consumed(); context.notice("登录成功"); onSignedIn() }
    }
    val layer = rememberGraphicsLayer()
    val action = imageAction("login", "PiliPlus_loginQRCode_${state.url.hashCode().toUInt().toString(16)}.png") { layer.toImageBitmap() }
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        Spacer(Modifier.height(20.dp))
        Text("使用 bilibili 官方 App 扫码登录")
        Spacer(Modifier.height(20.dp))
        Text("剩余有效时间: ${state.seconds} 秒", color = MaterialTheme.colorScheme.primaryFixedDim)
        Spacer(Modifier.height(5.dp))
        Row(horizontalArrangement = Arrangement.Center) {
            TextButton(onClick = model::refresh) { Icon(Icons.Default.Refresh, null); Text("刷新二维码") }
            TextButton(onClick = { action(false) }, enabled = state.url.isNotEmpty()) { Icon(Icons.Default.Save, null); Text("保存至相册") }
            TextButton(onClick = {
                val uri = Uri.parse("bilibili://browser").buildUpon().appendQueryParameter("url", state.url).build()
                runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, uri).setPackage("tv.danmaku.bili")) }
                    .recoverCatching { context.startActivity(Intent(Intent.ACTION_VIEW, uri)) }
                    .onFailure { context.notice("没有能够打开此链接的应用") }
            }, enabled = state.url.isNotEmpty()) { Icon(Icons.Outlined.OpenInBrowser, null); Text("其他应用打开") }
        }
        val failure = state.error
        when {
            state.loading -> Box(Modifier.size(200.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            failure != null -> ToolError(failure, retry = model::refresh)
            state.url.isNotEmpty() -> key(state.url) {
                ToolQr(state.url, Modifier.size(200.dp).semantics { contentDescription = "哔哩哔哩登录二维码" }.drawWithContent {
                    layer.record { this@drawWithContent.drawContent() }
                    drawLayer(layer)
                }.background(Color.White).padding(8.dp), Color.Black.copy(alpha = .87f))
            }
        }
        Spacer(Modifier.height(10.dp))
        Text(state.status, color = MaterialTheme.colorScheme.secondaryFixedDim)
        val hint = MaterialTheme.colorScheme.onSurface.copy(alpha = .4f)
        Text(state.url, Modifier.clickable(enabled = state.url.isNotEmpty()) {
            if (context.copyToolText(state.url, toast = false)) context.notice("已复制到剪贴板，可粘贴至已登录的app私信处发送，然后点击已发送的链接打开")
        }.padding(20.dp), style = MaterialTheme.typography.labelSmall, color = hint)
        Text("请务必在 PiliPlus 开源仓库等可信渠道下载安装。", Modifier.padding(horizontal = 20.dp),
            style = MaterialTheme.typography.labelSmall, color = hint)
    }
}
