package app.mangaweave.ui.screens

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowBack
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import app.mangaweave.rule.VerificationSnapshot
import app.mangaweave.ui.components.rememberApp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.suspendCancellableCoroutine
import org.json.JSONObject
import kotlin.coroutines.resume

/**
 * 人工验证页：使用系统 WebView 的真实环境，不自动点击、不改指纹。
 * 用户自行完成验证码/登录后，由「完成并保存」做页面状态检查并保存 Cookie 与 UA。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SourceVerificationScreen(
    sourceId: String,
    initialUrl: String,
    sessionHost: String = "",
    onBack: (cancelled: Boolean) -> Unit,
    onToast: (String) -> Unit,
) {
    val app = rememberApp()
    val scope = rememberCoroutineScope()
    val source = remember(sourceId) { app.container.sourceRepository.get(sourceId) }
    val startUrl = remember(sourceId, initialUrl) {
        initialUrl.ifBlank {
            source?.domain?.let { domain ->
                val clean = domain.substringBefore('/')
                if (clean.startsWith("http")) clean else "https://$clean/"
            } ?: "https://"
        }
    }
    var webView by remember { mutableStateOf<WebView?>(null) }
    var progress by remember { mutableIntStateOf(0) }
    var checking by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("请在下方页面中自行完成验证；看到站点正常内容后，再点「完成并保存」。") }
    var lastPrecheckDetail by remember { mutableStateOf("") }
    var canGoBack by remember { mutableStateOf(false) }
    var pageUrl by remember { mutableStateOf(startUrl) }
    var pageLoading by remember { mutableStateOf(true) }

    DisposableEffect(Unit) {
        onDispose {
            webView?.let { view ->
                runCatching {
                    view.stopLoading()
                    view.destroy()
                }
            }
            webView = null
        }
    }

    BackHandler(enabled = true) {
        val view = webView
        if (view?.canGoBack() == true) view.goBack() else onBack(true)
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .navigationBarsPadding(),
    ) {
        TopAppBar(
            title = {
                Column {
                    Text("验证 ${source?.name.orEmpty()}", style = MaterialTheme.typography.titleMedium)
                    Text(
                        if (pageLoading && progress < 100) "正在打开站点… $progress%" else pageUrl,
                        style = MaterialTheme.typography.labelSmall,
                        maxLines = 1,
                    )
                }
            },
            navigationIcon = {
                IconButton(onClick = { onBack(true) }) { Icon(Icons.Rounded.ArrowBack, contentDescription = "返回") }
            },
            actions = {
                IconButton(onClick = { webView?.reload() }) {
                    Icon(Icons.Rounded.Refresh, contentDescription = "刷新页面")
                }
            },
        )
        if (pageLoading && progress < 100) {
            LinearProgressIndicator(progress = { progress / 100f }, modifier = Modifier.fillMaxWidth())
        }
        Text(
            message,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp),
        )
        AndroidView(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            factory = { context ->
                WebView(context).apply {
                    layoutParams = ViewGroup.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT,
                    )
                    settings.javaScriptEnabled = true
                    settings.domStorageEnabled = true
                    settings.loadsImagesAutomatically = true
                    settings.useWideViewPort = true
                    settings.loadWithOverviewMode = true
                    settings.javaScriptCanOpenWindowsAutomatically = false
                    settings.setSupportMultipleWindows(false)
                    CookieManager.getInstance().setAcceptCookie(true)
                    CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
                    app.container.gateway.installVerificationCookies(sourceId, startUrl)
                    webViewClient = object : WebViewClient() {
                        override fun shouldOverrideUrlLoading(
                            view: WebView?,
                            request: WebResourceRequest?,
                        ): Boolean {
                            val scheme = request?.url?.scheme?.lowercase().orEmpty()
                            // 验证流程必须留在本 App 的 WebView：跳到 Chrome 后 Cookie 不共享，
                            // 也无法替用户保存。http(s) 由当前 WebView 继续加载；
                            // intent://、market:// 等外部协议不拉起其他应用。
                            return scheme != "http" && scheme != "https"
                        }

                        override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                            pageLoading = true
                            url?.let { pageUrl = it }
                            canGoBack = view?.canGoBack() == true
                        }

                        override fun onPageFinished(view: WebView?, url: String?) {
                            pageLoading = false
                            url?.let { pageUrl = it }
                            canGoBack = view?.canGoBack() == true
                            CookieManager.getInstance().flush()
                            url?.let { app.container.gateway.importVerificationCookies(sourceId, it) }
                        }

                        override fun onReceivedHttpError(
                            view: WebView?,
                            request: WebResourceRequest?,
                            errorResponse: WebResourceResponse?,
                        ) {
                            if (request?.isForMainFrame == true && (errorResponse?.statusCode ?: 0) == 403) {
                                message = "站点返回 HTTP 403。请在页面中完成验证，不要关闭本页。"
                            }
                        }

                        override fun onReceivedError(
                            view: WebView?,
                            request: WebResourceRequest?,
                            error: WebResourceError?,
                        ) {
                            if (request?.isForMainFrame == true) {
                                message = "页面加载失败：${error?.description ?: "网络错误"}。可点右上角刷新重试。"
                            }
                        }
                    }
                    webChromeClient = object : WebChromeClient() {
                        override fun onProgressChanged(view: WebView?, newProgress: Int) {
                            progress = newProgress
                            if (newProgress >= 100) pageLoading = false
                        }
                    }
                    loadUrl(startUrl)
                    webView = this
                }
            },
            update = {},
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            OutlinedButton(
                onClick = { onBack(true) },
                enabled = !checking,
                modifier = Modifier.weight(1f).height(48.dp),
            ) { Text("暂不保存") }
            Button(
                onClick = {
                    val view = webView ?: return@Button
                    scope.launch {
                        checking = true
                        val result = inspectAndSave(app, sourceId, view, pageUrl) { detail ->
                            lastPrecheckDetail = detail
                        }
                        checking = false
                        when (result) {
                            VerifySaveResult.SUCCESS -> {
                                app.container.gateway.verification.completeChallenge(
                                    sourceId,
                                    sessionHost,
                                    success = true,
                                )
                                onToast("验证成功，列表请求已通过")
                                onBack(false)
                            }
                            VerifySaveResult.SAVED_BUT_BLOCKED -> {
                                app.container.gateway.verification.completeChallenge(
                                    sourceId,
                                    sessionHost,
                                    success = false,
                                )
                                message = "页面已离开验证态，但 App 的真实列表请求仍失败。" +
                                    "本次等待中的请求已按失败处理；可返回后在「保存并测试」查看原因。"
                            }
                            VerifySaveResult.STILL_CHALLENGE -> {
                                message = "仍检测到验证页或尚未取得站点 Cookie。请先在页面中完成验证，再试一次。" +
                                    "（$lastPrecheckDetail）"
                            }
                        }
                    }
                },
                enabled = !checking,
                modifier = Modifier.weight(1.4f).height(48.dp),
            ) {
                if (checking) {
                    CircularProgressIndicator(modifier = Modifier.height(18.dp).width(18.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(8.dp))
                } else {
                    Icon(Icons.Rounded.CheckCircle, contentDescription = null)
                    Spacer(Modifier.width(6.dp))
                }
                Text("完成并保存")
            }
        }
    }
}

private enum class VerifySaveResult { SUCCESS, SAVED_BUT_BLOCKED, STILL_CHALLENGE }

/**
 * 验证页起始地址：把列表模板整理成可直接打开的第一页。
 *
 * 这里必须转义右花括号：JVM 接受 `\{[^}]*}`，Android ICU 正则会在运行时抛
 * PatternSyntaxException。占位符只是文本，直接按花括号清理也可避免平台正则差异。
 */
internal fun verificationStartUrl(indexUrl: String?): String {
    val raw = indexUrl?.trim().orEmpty()
    if (raw.isEmpty()) return ""
    return raw.replace("{page:1}", "1")
        .replace(Regex("\\{[^}]*\\}"), "")
}

/** 页面离开挑战态且拿到 Cookie 后保存；是否真正可用由一次真实列表请求确认。 */
private suspend fun inspectAndSave(
    app: app.mangaweave.MangaWeaveApp,
    sourceId: String,
    webView: WebView,
    currentUrl: String,
    onDetail: (String) -> Unit,
): VerifySaveResult {
    val precheck = pagePrecheck(webView, currentUrl)
    onDetail(precheck.second)
    if (!precheck.first) return VerifySaveResult.STILL_CHALLENGE

    val gateway = app.container.gateway
    val source = app.container.sourceRepository.get(sourceId)
    val url = withContext(Dispatchers.Main) { webView.url?.takeIf { it.startsWith("http") } ?: currentUrl }
    val host = runCatching { java.net.URI(url).host.orEmpty() }.getOrDefault("")
    val ua = withContext(Dispatchers.Main) { webView.settings.userAgentString.orEmpty() }
    if (host.isBlank() || ua.isBlank()) return VerifySaveResult.STILL_CHALLENGE

    withContext(Dispatchers.Main) { CookieManager.getInstance().flush() }
    gateway.importVerificationCookies(sourceId, url)
    gateway.importVerificationCookies(sourceId, "https://$host/")
    val sourceDomain = source?.domain.orEmpty()
    if (sourceDomain.isNotBlank()) {
        gateway.importVerificationCookies(sourceId, "https://$sourceDomain/")
    }
    // 保存当前挑战域与源域的 Cookie；不能只保存 WebView 当前 URL 下的一小段。
    // 若挑战跳转到了无关域名，不把该域 Cookie 合并进源会话。
    val cookie = listOf(url, "https://$host/", "https://$sourceDomain/")
        .distinct()
        .filter { candidate ->
            candidate.isNotBlank() && (
                sourceDomain.isBlank() ||
                    VerificationSnapshot.sameSite(
                        runCatching { java.net.URI(candidate).host.orEmpty() }.getOrDefault(""),
                        sourceDomain,
                    )
                )
        }
        .mapNotNull { runCatching { CookieManager.getInstance().getCookie(it) }.getOrNull() }
        .joinToString("; ")
    if (cookie.isBlank()) return VerifySaveResult.STILL_CHALLENGE

    val previous = gateway.verificationState(sourceId)
    val now = java.text.SimpleDateFormat("MM-dd HH:mm", java.util.Locale.getDefault())
        .format(java.util.Date())
    val saved = gateway.verification.markVerified(
        sourceId = sourceId,
        cookie = cookie,
        userAgent = ua,
        message = "已于 $now 完成人工验证",
    )
    if (!saved) return VerifySaveResult.STILL_CHALLENGE
    gateway.onVerificationSucceeded(sourceId)

    val test = runCatching { gateway.list(sourceId, 1, verifyProbe = true) }
    val page = test.getOrNull()
    if (page != null && page.items.isNotEmpty()) return VerifySaveResult.SUCCESS

    gateway.verification.restore(previous)
    gateway.onVerificationSucceeded(sourceId)
    return VerifySaveResult.SAVED_BUT_BLOCKED
}

private suspend fun pagePrecheck(webView: WebView, currentUrl: String): Pair<Boolean, String> =
    withContext(Dispatchers.Main) {
        val url = webView.url?.takeIf { it.startsWith("http") } ?: currentUrl
        val title = webView.title.orEmpty()
        var parseError = ""
        val challenge = withTimeoutOrNull(4_000) {
            suspendCancellableCoroutine<Boolean> { cont ->
                webView.evaluateJavascript(VERIFY_PAGE_JS) { raw ->
                    val result = runCatching {
                        val text = raw ?: "null"
                        // evaluateJavascript 会把 JS 返回的 JSON 字符串再编码成 JSON 字符串字面量，
                        // 例如 "\"{\\\"challenge\\\":false}\""，必须先解一层。
                        val value = org.json.JSONTokener(text).nextValue()
                        val json = when (value) {
                            is JSONObject -> value
                            is String -> JSONObject(value)
                            else -> null
                        }
                        json?.optBoolean("challenge", true) ?: true
                    }
                    parseError = result.exceptionOrNull()?.javaClass?.simpleName.orEmpty()
                    if (cont.isActive) cont.resume(result.getOrDefault(true))
                }
            }
        }
        val rawCookies = CookieManager.getInstance().getCookie(url).orEmpty()
        val host = runCatching { java.net.URI(url).host.orEmpty() }.getOrDefault("")
        val cookieCount = rawCookies.split(';').count { it.contains('=') }
        val detail = "title=${title.take(40)}, host=$host, cookies=$cookieCount" +
            if (parseError.isNotBlank()) ", parse=$parseError" else ""
        val ok = challenge == false && cookieCount > 0 && host.isNotBlank()
        ok to detail
    }

private const val VERIFY_PAGE_JS = """
(function(){
  try {
    var t=(document.title||'').toLowerCase();
    var markers=['just a moment','attention required','checking your browser',
      'verifying you are human','you are unable to access','安全验证','请稍候'];
    for (var i=0;i<markers.length;i++) if(t.indexOf(markers[i])>=0) return JSON.stringify({challenge:true});
    if(document.querySelector('#challenge-form,#challenge-stage,#challenge-running,.cf-browser-verification')) {
      return JSON.stringify({challenge:true});
    }
    var b=document.body?(document.body.innerText||'').slice(0,600).toLowerCase():'';
    if(b.indexOf('checking your browser')>=0 || b.indexOf('verifying you are human')>=0 ||
       b.indexOf('请完成安全验证')>=0) return JSON.stringify({challenge:true});
    return JSON.stringify({challenge:false});
  } catch(e) { return JSON.stringify({challenge:true}); }
})()
"""
