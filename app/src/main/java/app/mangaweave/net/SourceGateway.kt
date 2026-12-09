package app.mangaweave.net

import android.content.Context
import app.mangaweave.data.ChapterPageCache
import app.mangaweave.data.Chapter
import app.mangaweave.data.SourceInfo
import app.mangaweave.data.SourceRepository
import app.mangaweave.data.WorkRepository
import app.mangaweave.rule.CachedGalleryPage
import app.mangaweave.rule.DetailItem
import app.mangaweave.rule.FetchRequest
import app.mangaweave.rule.GalleryPage
import app.mangaweave.rule.GalleryPageStore
import app.mangaweave.rule.ListPage
import app.mangaweave.rule.ParsedRule
import app.mangaweave.rule.RuleEngine
import app.mangaweave.rule.RuleException
import app.mangaweave.rule.SiteDef
import app.mangaweave.rule.VerificationRequiredException
import okhttp3.OkHttpClient
import java.util.concurrent.ConcurrentHashMap

/**
 * 把数据库里的规则源包装成可调用的领域接口。
 * 每个源持有独立的 OkHttpClient 与 CookieJar。
 */
class SourceGateway(
    private val context: Context,
    private val sources: SourceRepository,
    private val pageCache: ChapterPageCache,
    private val works: WorkRepository,
) {
    private val parsedCache = ConcurrentHashMap<String, ParsedRule>()
    private val clientCache = ConcurrentHashMap<String, OkHttpClient>()
    private val imageClientCache = ConcurrentHashMap<String, OkHttpClient>()
    private val jarCache = ConcurrentHashMap<String, PrefsCookieJar>()
    private val versionCache = ConcurrentHashMap<String, String>()
    /** 验证刚恢复的源：下一次章节解析必须绕过可能仍持有旧签名地址的页缓存。 */
    private val forceGalleryRefresh = ConcurrentHashMap.newKeySet<String>()
    val verification = SourceVerificationStore(context, sources)
    private val defaultClient by lazy { OkHttpFetcher.newClient() }
    /** 自有更新服务器固定直连，不继承系统代理。 */
    private val updateClient by lazy {
        OkHttpFetcher.newClient().newBuilder().proxy(java.net.Proxy.NO_PROXY).build()
    }

    /**
     * 全源共用一个渲染器：WebView 仅能跑在主线程，跨 gallery 复用可避免重复创建。
     * Cookie 在渲染前后按 host 与所有源的 Cookie 仓双向同步（不同源域名基本不重叠）。
     */
    private val renderer by lazy { WebViewRenderer(context) { jarCache.values } }

    /** 规则版本（规则 JSON 的短哈希）：规则一变，旧的页地址缓存自动失效。 */
    fun ruleVersion(sourceId: String): String = versionCache.getOrPut(sourceId) {
        val json = sources.get(sourceId)?.ruleJson.orEmpty()
        val digest = java.security.MessageDigest.getInstance("SHA-256").digest(json.toByteArray())
        digest.joinToString("") { "%02x".format(it) }.take(12)
    }

    fun parsed(sourceId: String): ParsedRule? {
        parsedCache[sourceId]?.let { return it }
        val source = sources.get(sourceId) ?: return null
        return runCatching { ParsedRule.parse(source.ruleJson) }
            .onSuccess { parsedCache[sourceId] = it }
            .getOrNull()
    }

    fun invalidate(sourceId: String) {
        parsedCache.remove(sourceId)
        clientCache.remove(sourceId)
        imageClientCache.remove(sourceId)
        jarCache.remove(sourceId)
        versionCache.remove(sourceId)
    }

    fun client(sourceId: String): OkHttpClient =
        clientCache.getOrPut(sourceId) {
            OkHttpFetcher.newClient(jar(sourceId))
        }

    /**
     * 图片专用 client。规则里的 http1Only 只作用于图片：
     * 页面请求走 HTTP/2（部分站点 WAF 会拦 h1），图片 CDN 则可能需要 h1 才能读完 body。
     */
    fun imageClient(sourceId: String?): OkHttpClient {
        if (sourceId == null) return defaultClient
        if (parsed(sourceId)?.site?.http1Only != true) return client(sourceId)
        return imageClientCache.getOrPut(sourceId) {
            OkHttpFetcher.newClient(jar(sourceId), http1Only = true)
        }
    }

    private fun jar(sourceId: String): PrefsCookieJar =
        jarCache.getOrPut(sourceId) { PrefsCookieJar(context, sourceId) }

    fun imageHeaders(sourceId: String?, imageUrl: String? = null): Map<String, String> {
        if (sourceId == null) return emptyMap()
        val site = parsed(sourceId)?.site
        val headers = LinkedHashMap<String, String>()
        site?.ext?.imageHeaders?.forEach { (k, v) -> headers[k] = v }
        if (headers.keys.none { it.equals("referer", true) }) {
            // indexUrl 常带 {page:0} 之类的占位符，java.net.URI 会直接抛异常，
            // 之前会静默丢掉 Referer，导致图片 CDN 的热链保护返回 403。
            val origin = site?.indexUrl?.let { originOf(it) }
                ?: site?.headers?.entries?.firstOrNull { it.key.equals("referer", true) }?.value
                    ?.let { originOf(it) }
                ?: sources.get(sourceId)?.domain?.takeIf { it.isNotBlank() }
                    ?.let { domain -> originOf("https://$domain/") }
            if (origin != null) headers["referer"] = "$origin/"
        }
        val ua = verification.userAgent(sourceId)
        if (ua.isNotBlank()) {
            headers.keys.removeAll { it.equals("user-agent", true) }
            headers["user-agent"] = ua
        } else if (headers.keys.none { it.equals("user-agent", true) }) {
            headers["user-agent"] = DEFAULT_UA
        }
        // CookieJar 会按请求 URL 自动附加匹配的 Cookie；这里同时显式写入，
        // 覆盖图片 CDN 与页面不同 host、以及调用方拿 headers 自行发起请求的路径。
        val jar = jar(sourceId)
        val sourceDomain = sources.get(sourceId)?.domain.orEmpty()
        val cookieUrl = imageUrl?.takeIf { it.isNotBlank() }?.let {
            if (it.startsWith("//")) "https:$it" else it
        }
        val imageHost = cookieUrl?.let { runCatching { java.net.URI(it).host.orEmpty() }.getOrDefault("") }.orEmpty()
        val sameSite = imageHost.isBlank() || sourceDomain.isBlank() ||
            app.mangaweave.rule.VerificationSnapshot.sameSite(imageHost, sourceDomain)
        // 不把源站 cf_clearance 显式发给第三方图片 CDN；CDN 自己的 Cookie 仍按 URL 匹配。
        val sourceCookie = if (sameSite && sourceDomain.isNotBlank()) {
            jar.cookieHeader("https://$sourceDomain/")
        } else {
            null
        }
        // 验证材料属于「该源请求头」的一部分：按需求对该源图片请求统一附带，
        // 即使图片位于独立 CDN；OkHttp CookieJar 中按域名保存的其他 Cookie 仍只发给匹配域。
        val verifiedCookie = if (verificationState(sourceId).verified) verification.cookie(sourceId) else ""
        val imageCookie = cookieUrl?.let { jar.cookieHeader(it) }
        val declaredCookie = headers.entries.firstOrNull { it.key.equals("cookie", true) }?.value
        headers.keys.removeAll { it.equals("cookie", true) }
        // 顺序：规则声明 < 旧验证快照 < CookieJar（包含 WebView/Set-Cookie 的最新值）。
        // 验证失效时不注入旧快照；Jar 中过期的同名 Cookie 由 challenge 恢复流程清除。
        val baseCookie = app.mangaweave.rule.RequestGuard.mergeCookieHeaders(declaredCookie, verifiedCookie)
        val mergedCookie = app.mangaweave.rule.RequestGuard.mergeCookieHeaders(
            baseCookie,
            app.mangaweave.rule.RequestGuard.mergeCookieHeaders(sourceCookie, imageCookie),
        )
        if (!mergedCookie.isNullOrBlank()) headers["cookie"] = mergedCookie
        return headers
    }

    /** 等待共享验证结果；同源并发页面/图片请求只会触发一次提示。 */
    suspend fun awaitVerification(sourceId: String, url: String, reason: String): Boolean {
        verification.invalidateSessionMaterial(sourceId, jar(sourceId))
        return verification.awaitChallenge(sourceId, url, reason)
    }

    fun requestVerification(sourceId: String, url: String = "", reason: String = "") {
        verification.request(sourceId, url, reason)
    }

    fun importVerificationCookies(sourceId: String, url: String) {
        verification.importWebViewCookies(url, jar(sourceId))
    }

    /** 打开验证 WebView 前，把该源已持久化的 Cookie 灌回系统 CookieManager。 */
    fun installVerificationCookies(sourceId: String, url: String) {
        val manager = android.webkit.CookieManager.getInstance()
        manager.setAcceptCookie(true)
        jar(sourceId).cookieHeader(url)?.split("; ")?.forEach { pair ->
            if (pair.isNotBlank()) manager.setCookie(url, "$pair; Path=/")
        }
        manager.flush()
    }

    fun verificationState(sourceId: String) = verification.state(sourceId)

    fun sessionHeaders(sourceId: String): Map<String, String> {
        // 已标记失效的 UA 可能与旧 cf_clearance 绑定；继续覆盖规则 UA 会让自动恢复也失败。
        val ua = if (verificationState(sourceId).verified) verification.userAgent(sourceId) else ""
        return if (ua.isBlank()) emptyMap() else mapOf("user-agent" to ua)
    }

    /** 验证成功后调用：丢弃旧 client（连接池/Cookie 引用），并强制下一次 gallery 重新解析。 */
    fun onVerificationSucceeded(sourceId: String) {
        forceGalleryRefresh.add(sourceId)
        invalidate(sourceId)
    }

    fun siteOf(sourceId: String): SiteDef? = parsed(sourceId)?.site

    fun supportsManualVerification(sourceId: String): Boolean =
        parsed(sourceId)?.site?.ext?.manualVerification == true

    /** 规则里的列表地址是否带 {page} 占位符；不带则说明该源不支持翻页，只能取首页。 */
    fun supportsPaging(sourceId: String): Boolean {
        val site = parsed(sourceId)?.site ?: return false
        return listOfNotNull(site.latestUrl, site.indexUrl).any { it.contains("{page", ignoreCase = true) }
    }

    /** 章节是否需要多页合并（章内分页），用于阅读器加载提示。 */
    fun supportsChapterPaging(sourceId: String): Boolean {
        val gallery = parsed(sourceId)?.site?.galleryRule ?: return false
        return !gallery.chapterPageUrl.isNullOrBlank() ||
            gallery.nextPage != null ||
            gallery.totalPages != null
    }

    suspend fun fetchRaw(url: String, headers: Map<String, String> = emptyMap(), charset: String? = null): String {
        val response = OkHttpFetcher(defaultClient).fetch(
            FetchRequest(url = url, headers = headers, charset = charset),
        )
        if (response.status >= 400) throw RuleException("fetch", null, "HTTP ${response.status}：$url")
        return response.body
    }

    /** 收藏更新检测：向自有服务器发合并 JSON 请求，不经过任何源的 Cookie/规则。 */
    suspend fun postJson(
        url: String,
        json: String,
        headers: Map<String, String> = emptyMap(),
        timeoutMs: Long = 18_000,
    ): String {
        val response = OkHttpFetcher(updateClient).fetch(
            FetchRequest(
                url = url,
                method = "POST",
                headers = headers + mapOf(
                    "content-type" to "application/json; charset=utf-8",
                    "accept" to "application/json",
                ),
                body = json,
                bodyType = "json",
                timeoutMs = timeoutMs,
            ),
        )
        if (response.status >= 400) throw RuleException("fetch", null, "HTTP ${response.status}：$url")
        return response.body
    }

    suspend fun fetchRawFor(sourceId: String, url: String, headers: Map<String, String> = emptyMap()): String {
        val response = OkHttpFetcher(client(sourceId)).fetch(
            FetchRequest(url = url, headers = headers),
        )
        if (app.mangaweave.rule.RequestGuard.isVerificationChallenge(response.status, response.headers)) {
            throw VerificationRequiredException(url = response.finalUrl.ifBlank { url })
        }
        if (response.status >= 400) throw RuleException("fetch", null, "HTTP ${response.status}：$url")
        return response.body
    }

    suspend fun list(sourceId: String, page: Int = 1, verifyProbe: Boolean = false): ListPage =
        guarded(sourceId, awaitVerification = !verifyProbe) { engine -> engine.list(page) }

    suspend fun latest(sourceId: String, page: Int = 1): ListPage = guarded(sourceId) { engine ->
        engine.latest(page)
    }

    suspend fun search(sourceId: String, keyword: String, page: Int = 1): ListPage = guarded(sourceId) { engine ->
        engine.search(keyword, page)
    }

    /** 规则是否声明了源内分类（静态分类列表，或分类总览地址 + 分类项解析）。 */
    fun supportsCategories(sourceId: String): Boolean {
        val category = parsed(sourceId)?.site?.category ?: return false
        if (category.items.orEmpty().any { it.title.isNotBlank() && it.url.isNotBlank() }) return true
        return !category.url.isNullOrBlank() && category.rule?.item != null
    }

    /**
     * 某分类下是否还能继续翻页：规则声明了带 {page} 的列表模板，或分类地址本身带页占位符。
     * 没有声明时界面应直接显示「已到底」，避免反复请求同一页。
     */
    fun supportsCategoryPaging(sourceId: String, categoryUrl: String): Boolean {
        val category = parsed(sourceId)?.site?.category ?: return false
        return category.listUrl?.contains("{page", ignoreCase = true) == true ||
            categoryUrl.contains("{page", ignoreCase = true)
    }

    /** 分类总览。分类读取失败不影响源健康状态（属于可选能力，不能因此把正常源标成异常）。 */
    suspend fun categories(sourceId: String, page: Int = 1): ListPage = quiet(sourceId) { engine ->
        engine.categories(page)
    }

    suspend fun categoryList(sourceId: String, categoryUrl: String, page: Int = 1): ListPage = guarded(sourceId) { engine ->
        engine.categoryList(categoryUrl, page)
    }

    suspend fun detail(sourceId: String, url: String): DetailItem = guarded(sourceId) { engine ->
        engine.detail(url)
    }

    suspend fun gallery(
        sourceId: String,
        url: String,
        focusPage: Int = 0,
        focusProvider: (() -> Int)? = null,
        onProgress: ((List<String>, Int?) -> Unit)? = null,
        forceRefresh: Boolean = false,
    ): GalleryPage {
        val verifiedRefresh = forceGalleryRefresh.remove(sourceId)
        var verificationRetry = false
        var succeeded = false
        return try {
            val result = guarded(
                sourceId,
                onVerificationRetry = { verificationRetry = true },
            ) { engine ->
                engine.gallery(
                    url,
                    focusPage = focusPage,
                    focusProvider = focusProvider,
                    onProgress = onProgress,
                    forceRefresh = forceRefresh || verifiedRefresh || verificationRetry,
                )
            }
            succeeded = true
            result
        } finally {
            if (succeeded) {
                // 包括 guarded 内部验证重试时新加入的标记：本次已强制绕过缓存。
                forceGalleryRefresh.remove(sourceId)
            } else if (verifiedRefresh) {
                forceGalleryRefresh.add(sourceId)
            }
        }
    }

    /** 读取作品详情并同步章节；URL 变化时保留原 chapter id 和阅读进度。 */
    suspend fun refreshChapters(
        sourceId: String,
        entryId: Long,
        entryRemoteUrl: String,
    ): List<Chapter> {
        val detail = detail(sourceId, entryRemoteUrl)
        works.syncChapters(entryId, detail.chapters)
        return works.chapters(entryId)
    }

    /** 单页增量缓存适配器：key 含规则版本，规则变更后自动失效。 */
    private fun pageStore(sourceId: String): GalleryPageStore {
        val version = ruleVersion(sourceId)
        return object : GalleryPageStore {
            override suspend fun load(chapterUrl: String, page: Int): CachedGalleryPage? {
                val entry = pageCache.getPage(sourceId, chapterUrl, version, page) ?: return null
                return CachedGalleryPage(entry.images, entry.totalPages)
            }

            override suspend fun save(
                chapterUrl: String,
                page: Int,
                images: List<String>,
                totalPages: Int?,
            ) {
                pageCache.putPage(sourceId, chapterUrl, version, page, images, totalPages)
            }
        }
    }

    private suspend fun <T> guarded(
        sourceId: String,
        awaitVerification: Boolean = true,
        recordHealth: Boolean = true,
        onVerificationRetry: () -> Unit = {},
        block: suspend (RuleEngine) -> T,
    ): T {
        val source = sources.get(sourceId) ?: throw RuleException("source", null, "源不存在或已删除")
        var attemptedVerificationRetry = false
        while (true) {
            val engine = engineFor(sourceId)
            try {
                val result = block(engine)
                if (recordHealth && source.health != "ok") sources.setHealth(sourceId, "ok", "")
                return result
            } catch (c: kotlinx.coroutines.CancellationException) {
                throw c
            } catch (v: VerificationRequiredException) {
                val url = v.url.orEmpty()
                val reason = v.message.orEmpty()
                if (!attemptedVerificationRetry) {
                    verification.invalidateSessionMaterial(sourceId, jar(sourceId))
                }
                val verified = awaitVerification && !attemptedVerificationRetry &&
                    awaitVerification(sourceId, url, reason)
                if (verified && !attemptedVerificationRetry) {
                    attemptedVerificationRetry = true
                    onVerificationSucceeded(sourceId)
                    onVerificationRetry()
                    continue
                }
                if (recordHealth) sources.recordEvent(sourceId, "fail", reason)
                throw v
            } catch (t: RuleException) {
                if (recordHealth && t.stage == "fetch") sources.recordEvent(sourceId, "fail", t.message.orEmpty())
                throw t
            } catch (t: Throwable) {
                if (recordHealth) sources.recordEvent(sourceId, "fail", t.message ?: t.javaClass.simpleName)
                throw RuleException("engine", null, t.message ?: "规则执行失败", t)
            }
        }
    }

    /** 不改变源健康状态的执行（用于分类这类可选能力），但共享同一验证会话。 */
    private suspend fun <T> quiet(sourceId: String, block: suspend (RuleEngine) -> T): T =
        guarded(sourceId, recordHealth = false, block = block)

    private fun engineFor(sourceId: String): RuleEngine {
        val source = sources.get(sourceId) ?: throw RuleException("source", null, "源不存在或已删除")
        val parsed = parsedCache[sourceId] ?: runCatching { ParsedRule.parse(source.ruleJson) }.getOrElse {
            throw RuleException("parse", null, "规则解析失败：${it.message}")
        }.also { parsedCache[sourceId] = it }
        val jar = jarCache.getOrPut(sourceId) { PrefsCookieJar(context, sourceId) }
        val cookie = source.domain.takeIf { it.isNotBlank() }?.let { jar.cookieHeader("https://$it/") }
        // 验证时 CookieManager 可能返回 www/挑战跳转域的 Cookie；与主域 Jar 合并，
        // OkHttp 自身仍会按每个请求 URL 再过滤一次，不会无条件发送给所有 host。
        val verifiedCookie = if (verification.state(sourceId).verified) verification.cookie(sourceId) else ""
        return RuleEngine(
            parsed = parsed,
            fetcher = OkHttpFetcher(client(sourceId)),
            renderer = renderer,
            cookie = app.mangaweave.rule.RequestGuard.mergeCookieHeaders(cookie, verifiedCookie),
            pageStore = pageStore(sourceId),
            sessionHeaders = sessionHeaders(sourceId),
        )
    }

    /** 规则是否声明了搜索地址：决定发现页卡片显示「可搜索」还是「不可搜索」。 */
    fun supportsSearch(sourceId: String): Boolean =
        parsed(sourceId)?.site?.searchUrl?.isNotBlank() == true

    fun clearCache(sourceId: String) = invalidate(sourceId)

    companion object {
        fun originOf(url: String): String? = runCatching {
            // 去掉 {page:1}、{keyword:} 等模板占位符，否则 URI 解析失败会返回 null。
            val cleaned = url.replace(Regex("\\{[^}]*\\}"), "")
            val uri = java.net.URI(cleaned)
            val scheme = uri.scheme ?: "https"
            val host = uri.host ?: return null
            if (uri.port > 0) "$scheme://$host:${uri.port}" else "$scheme://$host"
        }.getOrNull()
    }
}
