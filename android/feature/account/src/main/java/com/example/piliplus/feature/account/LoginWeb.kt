package com.example.piliplus.feature.account

import android.annotation.SuppressLint
import android.graphics.Color
import android.os.Build
import android.webkit.CookieManager
import android.webkit.JsPromptResult
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.DialogProperties
import com.example.piliplus.core.designsystem.Dialog
import com.example.piliplus.core.network.BiliApiClient
import org.json.JSONObject

private const val CAPTCHA_PAGE = "https://login.piliplus.invalid/"

private fun captchaHtml(captcha: Captcha): String {
    val callback = "geetest_${System.currentTimeMillis()}"
    return """
        <!doctype html><html><head><meta name="viewport" content="width=device-width"></head>
        <body><script>
        var config,loaded,widget;
        function send(name,value){window.prompt(name,JSON.stringify(value||{}))}
        function fail(){send('error')}
        function start(){
          if(!config || !loaded || widget) return;
          try {
            widget=Geetest(config).onSuccess(()=>send('success',widget.getValidate()))
              .onError(fail).onClose(()=>send('close'));
            widget.onReady(()=>widget.verify());
          } catch(e){fail()}
        }
        function $callback(d){
          if(!d || d.status!='success'){fail();return}
          config=Object.assign({gt:"${captcha.gt}",challenge:"${captcha.challenge}",offline:false,
            new_captcha:true,product:"bind",width:"100%",https:true,protocol:"https://"},d.data);
          start()
        }
        </script>
        <script src="https://static.geetest.com/static/js/fullpage.0.0.0.js" onload="loaded=true;start()" onerror="fail()"></script>
        <script src="https://api.geetest.com/gettype.php?gt=${captcha.gt}&amp;callback=$callback" onerror="fail()"></script>
        </body></html>
    """.trimIndent()
}

@SuppressLint("SetJavaScriptEnabled")
private fun WebView.configureLoginBrowser() {
    settings.javaScriptEnabled = true
    settings.allowFileAccess = false
    settings.allowContentAccess = false
    settings.setGeolocationEnabled(false)
    settings.mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
    settings.userAgentString = BiliApiClient.BROWSER_USER_AGENT
    settings.cacheMode = WebSettings.LOAD_NO_CACHE
    CookieManager.getInstance().setAcceptThirdPartyCookies(this, false)
    if (Build.VERSION.SDK_INT >= 33) settings.isAlgorithmicDarkeningAllowed = true
}

@Composable
internal fun GeetestDialog(captcha: Captcha, result: (CaptchaAnswer?, Boolean) -> Unit) {
    val close = { result(null, false) }
    Dialog(onDismissRequest = close, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(Modifier.fillMaxSize()) {
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { context ->
                    WebView(context).apply {
                        configureLoginBrowser()
                        setBackgroundColor(Color.TRANSPARENT)
                        isVerticalScrollBarEnabled = false
                        isHorizontalScrollBarEnabled = false
                        webViewClient = object : WebViewClient() {
                            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) = true
                        }
                        webChromeClient = object : WebChromeClient() {
                            override fun onJsPrompt(
                                view: WebView, url: String, message: String, defaultValue: String?, reply: JsPromptResult,
                            ): Boolean {
                                reply.cancel()
                                if (url != CAPTCHA_PAGE || view.url != CAPTCHA_PAGE) return true
                                val answer = if (message == "success") runCatching {
                                    val data = JSONObject(defaultValue.orEmpty())
                                    CaptchaAnswer(data.optString("geetest_challenge"), data.optString("geetest_validate"),
                                        data.optString("geetest_seccode"))
                                }.getOrNull() else null
                                when {
                                    message == "close" -> view.post { result(null, false) }
                                    answer != null -> view.post { result(answer, false) }
                                }
                                return true
                            }
                        }
                        loadDataWithBaseURL(CAPTCHA_PAGE, captchaHtml(captcha), "text/html", "UTF-8", null)
                    }
                },
                onReset = null,
                onRelease = { it.stopLoading(); it.destroy() },
            )
            IconButton(onClick = close, modifier = Modifier.padding(8.dp)) { Icon(Icons.Filled.Close, "关闭") }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun RecoveryPage(args: Map<String, String>, close: () -> Unit) {
    Dialog(onDismissRequest = close, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Scaffold(topBar = {
            TopAppBar(
                title = { Text("忘记密码") },
                navigationIcon = { IconButton(onClick = close) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "返回") } },
                expandedHeight = 56.dp,
            )
        }) { padding ->
            AndroidView(
                modifier = Modifier.fillMaxSize().padding(padding),
                factory = { context ->
                    WebView(context).apply {
                        configureLoginBrowser()
                        settings.domStorageEnabled = true
                        if (args["uaType"] == "pc") {
                            settings.userAgentString = "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/15.2 Safari/605.1.15"
                        }
                        webViewClient = object : WebViewClient() {
                            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                                val host = request.url.host.orEmpty()
                                return request.url.scheme != "https" || !(host == "bilibili.com" || host.endsWith(".bilibili.com"))
                            }
                        }
                        loadUrl(args.getValue("url"))
                    }
                },
                onReset = null,
                onRelease = { it.stopLoading(); it.destroy() },
            )
        }
    }
}
