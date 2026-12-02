package app.mangaweave.net

import android.annotation.SuppressLint
import android.content.Context
import android.util.Base64
import android.webkit.CookieManager
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import app.mangaweave.rule.RenderResult
import app.mangaweave.rule.WebRenderer
import com.google.gson.JsonParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.security.MessageDigest
import kotlin.coroutines.resume

/**
 * jsNeeded* 规则的渲染兜底：用系统 WebView 真正打开页面，等 DOM 就绪后导出 outerHTML。
 *
 * 用于两类站点：
 * 1) 内容由 JS 注入（纯 CSR）；
 * 2) WAF 按 TLS/协议指纹识别非浏览器客户端，直接返回拦截页（请求头伪装无效）。
 *
 * 不使用 onPageFinished（广告/统计资源会让它长时间不回调），改为轮询 document.readyState。
 */
class WebViewRenderer(
    private val context: Context,
    /** 与规则源共用的 OkHttp Cookie 仓；按页面 host 匹配，渲染前后双向同步。 */
    private val cookieJars: () -> Collection<PrefsCookieJar> = { emptyList() },
) : WebRenderer {

    @SuppressLint("SetJavaScriptEnabled")
    override suspend fun render(url: String, headers: Map<String, String>, scrollToEnd: Boolean): String =
        renderInternal(url, headers, scrollToEnd, quick = false).html

    /**
     * 阅读页渲染：只要图片地址，图片出现并连续 3 轮（约 0.6s）不变即可收工。
     * 旧实现每页固定等满 3s + 0.9s 稳定，8 页并发时整章解析要多花十几秒。
     */
    override suspend fun renderGallery(url: String, headers: Map<String, String>): String =
        renderInternal(url, headers, scrollToEnd = false, quick = true).html

    override suspend fun renderPage(
        url: String,
        headers: Map<String, String>,
        scrollToEnd: Boolean,
    ): RenderResult = renderInternal(url, headers, scrollToEnd, quick = false)

    override suspend fun renderGalleryPage(url: String, headers: Map<String, String>): RenderResult =
        renderInternal(url, headers, scrollToEnd = false, quick = true)

    private suspend fun renderInternal(
        url: String,
        headers: Map<String, String>,
        scrollToEnd: Boolean,
        quick: Boolean,
    ): RenderResult =
        withContext(Dispatchers.Main) {
            val web = WebView(context)
            try {
                web.settings.javaScriptEnabled = true
                web.settings.domStorageEnabled = true
                web.settings.loadsImagesAutomatically = true
                web.settings.useWideViewPort = true
                web.settings.loadWithOverviewMode = true
                // 92mh 等站点正文图片仍是 http，页面本身是 https；不放开混合内容会白屏。
                web.settings.mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
                web.settings.javaScriptCanOpenWindowsAutomatically = false
                web.settings.setSupportMultipleWindows(false)
                // 页面内的 XHR/fetch 用的是 WebSettings 的 UA，而不是 loadUrl 的附加头；
                // SPA 站点（Kemono）的接口会校验 UA，必须把规则 UA 同步进去。
                headers.entries.firstOrNull { it.key.equals("user-agent", true) }
                    ?.value?.takeIf { it.isNotBlank() }
                    ?.let { web.settings.userAgentString = it }
                // 脱离窗口的 WebView 默认布局为 0×0，IntersectionObserver 型懒加载
                // （腾讯动漫按可视区域分批注入图片）只会加载前 2~3 张。先给一个手机尺寸。
                web.layout(0, 0, 1080, 1920)
                headers["user-agent"]?.takeIf { it.isNotBlank() }?.let { web.settings.userAgentString = it }

                val extra = headers.filterKeys {
                    !it.equals("user-agent", true) && !it.equals("cookie", true)
                }
                // 把 OkHttp 侧已存的 Cookie 灌进 WebView，再让 WebView 自己处理 Set-Cookie/挑战。
                val cookieManager = CookieManager.getInstance()
                cookieManager.setAcceptCookie(true)
                cookieManager.setAcceptThirdPartyCookies(web, true)
                installCookies(url)

                var navGeneration = 0
                var finalUrl = url
                // 部分站点（漫画100）解码出 blob 图后立刻 revokeObjectURL，等页面加载完再取就失效了。
                // 必须在页面脚本执行前挂钩，保存 createObjectURL 的 Blob 引用并拦截 revoke。
                web.webViewClient = object : WebViewClient() {
                    override fun onPageStarted(view: WebView?, u: String?, favicon: android.graphics.Bitmap?) {
                        if (!u.isNullOrBlank()) finalUrl = u
                        navGeneration++
                        installBlobHook(view ?: return)
                    }

                    override fun onPageFinished(view: WebView?, u: String?) {
                        if (!u.isNullOrBlank()) finalUrl = u
                    }
                }

                web.loadUrl(url, extra)
                installBlobHook(web)

                // 阅读页首次冷加载时，站点脚本（解密/懒加载/XHR）还没跑完，图片数会短暂为 0。
                // 旧实现按「所有 <img>」判断完成，站点头像/logo 会让它误判成「已有图」而提前收工，
                // 结果是空页面交给规则层 →「没有解析到图片」，手动重试（资源已缓存）才出图。
                // 现在：只统计真实阅读图；首轮一张都没有就整页重载再等一轮。
                val attempts = if (scrollToEnd) 2 else 1
                var result = ""
                var challengeSeen = false
                for (attempt in 0 until attempts) {
                    if (attempt > 0) {
                        web.loadUrl(url, extra)
                        installBlobHook(web)
                    }
                    // 用「截止时间」而不是固定轮数：单轮 evaluateJavascript 有开销，
                    // 固定 300 轮会吃满超时，导致后面的懒加载兜底与 blob 转存永远执行不到。
                    val deadlineMs = when {
                        scrollToEnd -> 45_000L
                        quick -> 25_000L
                        else -> 35_000L
                    }
                    val deadline = System.currentTimeMillis() + deadlineMs
                    // 阅读页轮询放宽到 200ms：8 页并发时每轮是 8 次 JS 往返，太密会拖慢主线程。
                    val pollMs = if (quick) 200L else 150L
                    // 阅读页至少 6 轮（约 1.2s）、连续 3 轮无新增即收工；普通页 3 秒 + 0.9 秒稳定。
                    val minRounds = if (scrollToEnd) 40 else if (quick) 6 else 20
                    val stableNeed = if (scrollToEnd) 30 else if (quick) 3 else 6
                    var lastImages = -1
                    var stableRounds = 0
                    var round = 0
                    var injected = 0
                    var deadTip = ""
                    var lastNav = -1
                    var navStable = 0
                    while (System.currentTimeMillis() < deadline) {
                        delay(pollMs)
                        round++
                        // 动态图源（crypto-js + XHR blob）：解密后的图片地址可以直接交给
                        // OkHttp 下载（带 Referer、并发/缓存/重试），不必等页面自己的 5 并发 XHR。
                        // 页面已明说「图片不存在」时立即失败，避免空等 20 秒后误报规则问题。
                        if (quick) {
                            val step = eval(web, XHR_GALLERY_STEP_JS)
                            if (step.startsWith("inject:")) {
                                injected = step.removePrefix("inject:").toIntOrNull() ?: 0
                                println("[render] inject=$injected url=$url")
                                break
                            }
                            if (step.startsWith("dead:")) {
                                deadTip = step.removePrefix("dead:")
                                break
                            }
                        }
                        if (scrollToEnd) {
                            // 逐屏下滑：个别站点用 IntersectionObserver 懒加载/懒解密，
                            // 直接跳到页底会跳过中间屏，导致中间页始终不加载。
                            web.evaluateJavascript(
                                "window.scrollBy(0, Math.max(600, Math.floor(window.innerHeight * 0.8)));",
                            ) { }
                        }
                        val state = eval(web, "document.readyState")
                        if (state != "interactive" && state != "complete") continue
                        // 页面可能先渲染挑战页再 JS 跳到正文；跳转期间不要把中间页当成最终结果。
                        val nav = navGeneration
                        if (nav == lastNav) navStable++ else { lastNav = nav; navStable = 0 }
                        val challenging = eval(web, CHALLENGE_JS) == "1"
                        if (challenging) challengeSeen = true
                        val images = eval(web, READABLE_IMAGES_JS).toIntOrNull() ?: 0
                        // 阅读页一张图都没有时：有的站点把真图放在 data-src / 视口外懒加载。
                        // 先补 src 再逐屏下滑，让它真正开始加载（否则会误报「没有解析到图片」）。
                        if (quick && images == 0 && round >= 4 && round % 4 == 0) {
                            web.evaluateJavascript(LAZY_SRC_JS) { }
                            web.evaluateJavascript(
                                "window.scrollBy(0, Math.max(600, Math.floor(window.innerHeight * 0.8)));",
                            ) { }
                        }
                        // 章节图往往分批注入：图片数连续多轮不变才认为渲染完成。
                        if (images == lastImages) stableRounds++ else { lastImages = images; stableRounds = 0 }
                        if (images > 0 && stableRounds >= stableNeed && round >= minRounds &&
                            navStable >= 2 && !challenging
                        ) break
                        // 一张有效图都没有：确认 DOM 已经展开再收工，避免把还没渲染的空白页交出去。
                        // 挑战页会一直等到截止时间，给 Cloudflare/JS 验证留出完成时间。
                        // 不再每轮序列化整页 outerHTML（8 页并发时是主要的主线程开销）。
                        // 普通页也等到约 15s：Kemono 这类 SPA 的首屏由接口返回后才注入，
                        // 6s 时 DOM 里只有骨架，过早收工会误判成空列表。
                        val noImageRounds = 100
                        if (!challenging && !scrollToEnd && images == 0 && round >= noImageRounds) {
                            val nodes = eval(web, NODE_COUNT_JS).toIntOrNull() ?: 0
                            if (nodes > 30 && navStable >= 2) break
                        }
                    }
                    if (deadTip.isNotEmpty()) {
                        println("[render] dead=$deadTip url=$url")
                        throw IllegalStateException("源站该话图片不存在（404），该话可能已下架，请换源或换章节")
                    }
                    // 兜底：把仍带 data-original/data-src 的懒加载图补上 src
                    web.evaluateJavascript(LAZY_SRC_JS) { }
                    // 阅读图由页面 JS 解密后以 blob: URL 呈现（如漫画100 的 crypto-js）。
                    // blob 无法交给 OkHttp 下载，先转存成本地文件并把 img.src 改成 file://。
                    // 已把解密出的真实地址注入 img.src 时无需再等 blob。
                    val converted = if (injected > 0) 0 else withTimeoutOrNull(if (quick) 60_000 else 150_000) {
                        convertBlobImages(web)
                    } ?: 0
                    var finalHtml = eval(web, "document.documentElement.outerHTML")
                    if (finalHtml.length <= 1000) {
                        // 页面可能刚好在替换 DOM，稍等再取一次
                        delay(250)
                        finalHtml = eval(web, "document.documentElement.outerHTML")
                    }
                    val usableImages = eval(web, READABLE_IMAGES_JS).toIntOrNull() ?: 0
                    println("[render] attempt=${attempt + 1} images=$usableImages converted=$converted injected=$injected quick=$quick url=$url")
                    if (usableImages == 0 && injected == 0) {
                        // 动态图源失败时留证据：页面到底停在哪一步（钩子/解密/懒加载/CORS）。
                        println("[render] diag=${eval(web, DIAG_JS)}")
                        println("[render] params=${eval(web, PARAMS_JS)}")
                        runCatching {
                            File(context.filesDir, "render_debug.html").writeText(finalHtml)
                            println("[render] debugHtml=${File(context.filesDir, "render_debug.html").absolutePath}")
                        }
                    }
                    if (finalHtml.isNotBlank()) result = finalHtml
                    // 阅读页首轮一张有效图都没有 → 自动重载再试一次；有图或普通页面则结束。
                    if (usableImages > 0 || injected > 0 || !scrollToEnd) break
                }
                if (result.isBlank()) throw IllegalStateException("WebView 渲染超时：$url")
                finalUrl = web.url ?: finalUrl
                // 挑战页没通过时 web.url 会停在 /cdn-cgi/challenge-platform 之类的地址，
                // 不能拿它当正文页的基准地址，否则相对链接全部解析错。
                if (challengeSeen && eval(web, CHALLENGE_JS) == "1") finalUrl = url
                saveCookies(finalUrl)
                RenderResult(html = result, finalUrl = finalUrl)
            } finally {
                runCatching { web.stopLoading(); web.destroy() }
            }
        }

    /** 把 OkHttp 侧已存的 Cookie 写进 WebView（Path=/），让渲染页带着登录态/挑战凭证。 */
    private fun installCookies(url: String) {
        val manager = CookieManager.getInstance()
        for (jar in cookieJars()) {
            val header = runCatching { jar.cookieHeader(url) }.getOrNull()
                ?.takeIf { it.isNotBlank() } ?: continue
            header.split("; ").forEach { pair ->
                if (pair.isNotBlank()) manager.setCookie(url, "$pair; Path=/")
            }
        }
        manager.flush()
    }

    /** 把 WebView 渲染后拿到的 Cookie 回写 OkHttp Cookie 仓，供后续规则请求复用。 */
    private fun saveCookies(url: String) {
        val raw = runCatching { CookieManager.getInstance().getCookie(url) }.getOrNull()
        if (raw.isNullOrBlank()) return
        for (jar in cookieJars()) {
            runCatching { jar.saveCookieHeader(url, raw) }
        }
    }

    /** 页面脚本前注入：留住 createObjectURL 的 Blob，并阻止 revoke。 */
    private fun installBlobHook(web: WebView) {
        web.evaluateJavascript(
            """
            (function(){
              if (window.__mwHooked) return 1;
              window.__mwHooked = 1;
              window.__mwCreated = [];
              try {
                var o = URL.createObjectURL;
                URL.createObjectURL = function(b){
                  var u = o.call(URL, b);
                  try { window.__mwCreated.push({u: u, b: b}); } catch (e) {}
                  return u;
                };
                URL.revokeObjectURL = function(u){ /* 保留给导出阶段使用 */ };
              } catch (e) {}
              return 1;
            })()
            """.trimIndent(),
            null,
        )
    }

    /**
     * 把页面里的 blob: 图片转存成本地文件，并回写 img.src。
     *
     * 部分中文站的阅读图由 JS 解密后生成 blob URL（crypto-js + FileReader），
     * 纯 CSS 选择器拿到的只是 blob:https://…，规则引擎与 OkHttp 都无法下载。
     * 这里在同一个 WebView 上下文里把 Blob 读成 dataURL → 落盘，最后把 DOM 改成 file://，
     * 规则仍按普通 img[src] 解析，阅读器按本地文件加载。
     */
    private suspend fun convertBlobImages(web: WebView): Int {
        val total = eval(
            web,
            """
            (function(){
              window.__mwB = {n:0,d:{},e:{},t:[]};
              var imgs = Array.prototype.slice.call(document.images || []);
              function findImg(u){
                for (var i = 0; i < imgs.length; i++) {
                  var s = imgs[i].currentSrc || imgs[i].src || '';
                  if (s === u) return imgs[i];
                }
                return null;
              }
              var pairs = [];
              var seen = [];
              var created = window.__mwCreated || [];
              for (var j = 0; j < created.length; j++) {
                var im = findImg(created[j].u);
                if (im) { pairs.push({img: im, blob: created[j].b}); seen.push(im); }
              }
              // 钩子挂载前创建的 blob（少見）：退回 fetch；已失效的会在 catch 里跳过。
              for (var k = 0; k < imgs.length; k++) {
                var src = imgs[k].currentSrc || imgs[k].src || '';
                if (src.indexOf('blob:') === 0 && seen.indexOf(imgs[k]) < 0) {
                  pairs.push({img: imgs[k], blob: null, url: src});
                }
              }
              window.__mwB.t = [];
              for (var p = 0; p < pairs.length; p++) window.__mwB.t.push(pairs[p].img);
              window.__mwB.n = pairs.length;
              pairs.forEach(function(pair, i){
                var job = pair.blob ? Promise.resolve(pair.blob)
                  : fetch(pair.url).then(function(r){ return r.blob(); });
                job.then(function(b){
                  return new Promise(function(res){
                    var fr = new FileReader();
                    fr.onload = function(){ res(String(fr.result || '')); };
                    fr.onerror = function(){ res(''); };
                    fr.readAsDataURL(b);
                  });
                }).then(function(d){ window.__mwB.d[i] = d; })
                  .catch(function(e){ window.__mwB.e[i] = String(e); });
              });
              return pairs.length;
            })()
            """.trimIndent(),
        ).toIntOrNull() ?: 0
        println("[render] blobTargets=$total created=${eval(web, "(window.__mwCreated||[]).length")}")
        if (total <= 0) return 0

        val dir = File(context.filesDir, "gallery").apply { mkdirs() }
        pruneOldFiles(dir)
        var converted = 0
        for (i in 0 until total) {
            // 等当前这张解码完成（单张最多 20s）
            var len = -1
            val deadline = System.currentTimeMillis() + 20_000
            while (System.currentTimeMillis() < deadline) {
                val state = eval(
                    web,
                    "(function(){var d=window.__mwB.d[$i]; if(d!=null) return d.length; " +
                        "if(window.__mwB.e[$i]!=null) return -2; return -1;})()",
                ).toIntOrNull() ?: -1
                if (state == -2) break
                if (state >= 0) { len = state; break }
                delay(120)
            }
            if (len <= 0) continue

            val sb = StringBuilder(len)
            var offset = 0
            var broken = false
            while (offset < len) {
                val size = minOf(CHUNK, len - offset)
                val chunk = eval(web, "window.__mwB.d[$i].substr($offset, $size)")
                if (chunk.isEmpty()) { broken = true; break }
                sb.append(chunk)
                offset += chunk.length
            }
            if (broken) continue

            val dataUrl = sb.toString()
            val comma = dataUrl.indexOf(',')
            if (comma <= 5 || !dataUrl.substring(0, comma).contains("base64")) continue
            val mime = dataUrl.substring(5, comma).substringBefore(';')
            val ext = mime.substringAfter('/', "jpg").let { if (it == "jpeg") "jpg" else it.take(5) }
            val bytes = runCatching { Base64.decode(dataUrl.substring(comma + 1), Base64.DEFAULT) }
                .getOrNull() ?: continue
            if (bytes.isEmpty()) continue

            val file = File(dir, md5(bytes) + "." + ext)
            if (!file.exists()) runCatching { file.writeBytes(bytes) }.getOrNull() ?: continue
            val localUrl = "file://" + file.absolutePath
            eval(
                web,
                "(function(){var im=window.__mwB.t[$i]; if(!im) return 0;" +
                    "im.removeAttribute('srcset'); im.removeAttribute('data-src');" +
                    "im.removeAttribute('data-original'); im.src=${jsString(localUrl)}; return 1;})()",
            )
            converted++
        }
        return converted
    }

    private fun pruneOldFiles(dir: File) {
        val cutoff = System.currentTimeMillis() - 7L * 24 * 60 * 60 * 1000
        runCatching {
            dir.listFiles()?.forEach { f ->
                if (f.isFile && f.lastModified() < cutoff) f.delete()
            }
        }
    }

    private fun md5(bytes: ByteArray): String =
        MessageDigest.getInstance("MD5").digest(bytes).joinToString("") { "%02x".format(it) }

    private fun jsString(value: String): String = "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"") + "\""

    private suspend fun eval(web: WebView, js: String): String =
        suspendCancellableCoroutine { cont ->
            web.evaluateJavascript(js) { result ->
                if (cont.isActive) cont.resume(unescape(result))
            }
        }

    /** evaluateJavascript 返回 JSON 字符串字面量，需要还原转义。 */
    private fun unescape(raw: String?): String {
        if (raw.isNullOrBlank() || raw == "null") return ""
        return runCatching { JsonParser.parseString(raw).asString }.getOrDefault(raw)
    }

    private companion object {
        /** 单次 evaluateJavascript 回传的 base64 分片大小，避免超大字符串跨 JS 桥。 */
        const val CHUNK = 120_000

        /**
         * 统计「真正的阅读图」：blob/file 本地图，或已解码且宽高都 ≥200 的图。
         * 站点头像/logo 也是 <img>，按节点数统计会在解密/懒加载开始前误判为「已有图」而提前收工。
         */
        const val READABLE_IMAGES_JS =
            "(function(){var n=0;var a=document.images||[];" +
                "for(var i=0;i<a.length;i++){var s=a[i].currentSrc||a[i].src||'';" +
                "if(s.indexOf('blob:')===0||s.indexOf('file:')===0||" +
                "(s.length>10&&a[i].naturalWidth>=200&&a[i].naturalHeight>=200))n++;}" +
                "return n;})()"

        /** 轻量「DOM 是否已展开」判断，避免每轮把整页序列化成字符串。 */
        const val NODE_COUNT_JS = "document.getElementsByTagName('*').length"

        /**
         * 判断当前页面是否还是 WAF/JS 挑战页。
         * 只认可见的挑战容器与标题文案，避免把正文里恰好出现的 "cloudflare" 当成挑战。
         */
        val CHALLENGE_JS = """
            (function(){
              try{
                var t=(document.title||'').toLowerCase();
                var m=['just a moment','attention required','checking your browser',
                       'you are unable to access','verifying you are human','安全验证','请稍候'];
                for(var i=0;i<m.length;i++){ if(t.indexOf(m[i])>=0) return '1'; }
                if(document.querySelector('#challenge-form,#challenge-stage,#challenge-running,.cf-browser-verification')) return '1';
                var b=document.body?(document.body.innerText||'').slice(0,200).toLowerCase():'';
                if(b.indexOf('checking your browser')>=0||b.indexOf('verifying you are human')>=0) return '1';
                return '0';
              }catch(e){return '0';}
            })()
        """.trimIndent()

        /** 动态图源失败诊断：钩子、解密、容器、提示文案与脚本加载情况。 */
        const val DIAG_JS =
            "(function(){var c=document.querySelector('.chapter-images');" +
                "var s=[];var sc=document.scripts||[];" +
                "for(var i=0;i<Math.min(sc.length,20);i++){if(sc[i].src)s.push(sc[i].src.split('/').pop());}" +
                "return JSON.stringify({rs:document.readyState,hooked:!!window.__mwHooked," +
                "created:(window.__mwCreated||[]).length,cfg:document.querySelectorAll('.chapter-images').length," +
                "child:c?c.children.length:-1,imgs:document.querySelectorAll('.chapter-images img,.chapter-image').length," +
                "tips:(c?c.innerText:'').slice(0,120),cms:typeof CMS,params:typeof params," +
                "crypto:typeof CryptoJS,scripts:s});})()"

        /** 解密后的 params 关键字段与站点 JS 实际拼出的前 3 个图片 URL。 */
        const val PARAMS_JS =
            "(function(){try{var p=(typeof params==='object'&&params)?params:{};" +
                "var n=p.images_domain||(p.images_hosts||[])[0]||p.cdnurl||'';" +
                "function u(t){if(!t)return '';if(/^(?:[a-z][a-z0-9+.-]*:|\\/\\/)/i.test(t))return t;" +
                "var e=p.images_base64?btoa(unescape(encodeURIComponent(t))):t;" +
                "return String(n).replace(/\\/+$/,'')+'/'+String(e).replace(/^\\/+/,'');}" +
                "return JSON.stringify({xhr:!!p.xhr_mode,hosts:p.images_hosts,domain:p.images_domain," +
                "cdn:p.cdnurl,b64:p.images_base64,imgs:(p.chapter_images||[]).slice(0,3)," +
                "local:(p.chapter_local_images||[]).slice(0,3),urls:(p.chapter_images||[]).slice(0,3).map(u)});" +
                "}catch(e){return 'ERR:'+e;}})()"

        /**
         * 动态图源（crypto-js 解密 + XHR blob）快速通道：
         * 页面解密出 params.chapter_images 后，直接把真实图片 URL 写回 img.src，
         * 交给 OkHttp 下载（带 Referer，支持并发/缓存/重试），不再等页面自己 5 并发的 XHR。
         * 返回 inject:<n> 已注入；dead:<提示> 源站已明确 404；wait:<created>/<total> 继续等。
         */
        val XHR_GALLERY_STEP_JS = """
            (function(){
              try{
                var p=(typeof params==='object'&&params)?params:null;
                var boxes=document.querySelectorAll('.chapter-images .chapter-image');
                var total=boxes.length;
                if(!p||!total)return 'wait:0/0';
                var list=p.chapter_images||[];
                if(!list.length)return 'wait:0/'+total;
                var created=(window.__mwCreated||[]).length;
                var dead=0,tip='';
                for(var i=0;i<total;i++){
                  var t=boxes[i].innerText||'';
                  if(t.indexOf('图片不存在')>=0||t.indexOf('图片错误')>=0){
                    dead++;if(!tip)tip=t.replace(/\s+/g,' ').slice(0,30);
                  }
                }
                if(dead>0&&created===0){
                  if(!window.__mwDeadAt)window.__mwDeadAt=Date.now();
                  // 至少 3 张、且持续 2.5 秒都没有任何一张成功，才判定整话失效：
                  // 避免个别图 404、其余图只是慢时误杀整章。
                  if(dead>=3&&Date.now()-window.__mwDeadAt>2500)return 'dead:'+tip;
                  return 'wait:0/'+total;
                }
                window.__mwDeadAt=0;
                if(!window.__mwT0)window.__mwT0=Date.now();
                if(created===0&&Date.now()-window.__mwT0<9000)return 'wait:0/'+total;
                var n=p.images_domain||(p.images_hosts||[])[0]||p.cdnurl||'';
                function v(a,b){return a?String(a).replace(/\/+$/,'')+'/'+String(b).replace(/^\/+/,''):b;}
                function b64(s){try{return btoa(unescape(encodeURIComponent(s)));}catch(e){return s;}}
                function g(t){
                  if(!t)return '';
                  if(/^(?:[a-z][a-z0-9+.-]*:|\/\/)/i.test(t))return t;
                  if(!n)return t;
                  return p.images_base64?v(n,b64(t)):v(n,t);
                }
                var count=0;
                for(var j=0;j<boxes.length&&j<list.length;j++){
                  var im=boxes[j].querySelector('img');
                  if(!im)continue;
                  var u=g(list[j]);
                  if(!u)continue;
                  im.removeAttribute('srcset');
                  im.removeAttribute('data-original');
                  im.removeAttribute('data-src');
                  im.src=u;
                  count++;
                }
                return 'inject:'+count;
              }catch(e){return 'wait:0/0';}
            })()
        """.trimIndent()

        /** 把懒加载图（data-original / data-src）补成真正的 src。 */
        const val LAZY_SRC_JS =
            "(function(){var a=document.querySelectorAll('img[data-original],img[data-src]');" +
                "for(var i=0;i<a.length;i++){var im=a[i];if(!im.src){" +
                "im.src=im.getAttribute('data-original')||im.getAttribute('data-src');}}})()"
    }
}
