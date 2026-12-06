package app.mangaweave.net

import android.content.Context
import android.util.Log
import app.mangaweave.data.ChapterPageCache
import app.mangaweave.data.SourceInfo
import app.mangaweave.data.SourceRepository
import app.mangaweave.rule.CachedGalleryPage
import app.mangaweave.rule.DetailItem
import app.mangaweave.rule.FetchRequest
import app.mangaweave.rule.GalleryPage
import app.mangaweave.rule.GalleryPageStore
import app.mangaweave.rule.ListItem
import app.mangaweave.rule.ListPage
import app.mangaweave.rule.ParsedRule
import app.mangaweave.rule.RuleEngine
import app.mangaweave.rule.RuleException
import app.mangaweave.rule.SiteDef
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/** 源的线路实测结果：直连可用 / 仅系统代理可用 / 直连和代理都不通 / 未测。 */
enum class SourceRoute(val key: String) {
    DIRECT("direct"),
    PROXY("proxy"),
    UNREACHABLE("fail"),
    UNKNOWN("unknown"),
}

/** 一次「搜索 → 详情 → 章节 → 图片地址」的端到端检测结果。 */
data class SourceProbeReport(
    val summary: String,
    val searchNote: String,
    val chapters: Int,
    val images: Int,
    val imageUrl: String?,
)

/**
 * 把数据库里的规则源包装成可调用的领域接口。
 * 每个源持有独立的 OkHttpClient 与 CookieJar。
 */
class SourceGateway(
    private val context: Context,
    private val sources: SourceRepository,
    private val pageCache: ChapterPageCache,
) {
    private val parsedCache = ConcurrentHashMap<String, ParsedRule>()
    private val clientCache = ConcurrentHashMap<String, OkHttpClient>()
    private val imageClientCache = ConcurrentHashMap<String, OkHttpClient>()
    private val jarCache = ConcurrentHashMap<String, PrefsCookieJar>()
    private val versionCache = ConcurrentHashMap<String, String>()
    private val probeLocks = ConcurrentHashMap<String, Mutex>()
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

    /** 线路实测的轻量客户端：直连强制 NO_PROXY，代理走系统 ProxySelector。 */
    private val directProbeClient by lazy {
        OkHttpFetcher.newClient().newBuilder()
            .proxy(java.net.Proxy.NO_PROXY)
            .callTimeout(12, TimeUnit.SECONDS)
            .build()
    }
    private val proxyProbeClient by lazy {
        OkHttpFetcher.newClient().newBuilder()
            .callTimeout(12, TimeUnit.SECONDS)
            .build()
    }

    /** 线路实测结果落盘（sourceId → "direct|proxy|fail@时间戳"），重启后仍按实测分组。 */
    private val routePrefs = context.getSharedPreferences("source_routes", Context.MODE_PRIVATE)
    private val _routes = MutableStateFlow(loadRoutes())

    /** 旧版本把「任意 HTTP 响应」都算直连；升级后一次清空，绝不沿用旧的错误结论。 */
    private fun loadRoutes(): Map<String, String> {
        val schema = routePrefs.getInt(KEY_ROUTE_SCHEMA, 0)
        if (schema < ROUTE_SCHEMA_VERSION) {
            routePrefs.edit()
                .clear()
                .putInt(KEY_ROUTE_SCHEMA, ROUTE_SCHEMA_VERSION)
                .apply()
            return emptyMap()
        }
        return routePrefs.all.entries.mapNotNull { entry ->
            if (entry.key == KEY_ROUTE_SCHEMA) return@mapNotNull null
            (entry.value as? String)?.substringBefore('@')?.let { entry.key to it }
        }.toMap()
    }

    val routes: StateFlow<Map<String, String>> = _routes.asStateFlow()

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

    fun imageHeaders(sourceId: String?): Map<String, String> {
        if (sourceId == null) return emptyMap()
        val site = parsed(sourceId)?.site ?: return emptyMap()
        val headers = LinkedHashMap<String, String>()
        site.ext?.imageHeaders?.forEach { (k, v) -> headers[k] = v }
        if (headers.keys.none { it.equals("referer", true) }) {
            // indexUrl 常带 {page:0} 之类的占位符，java.net.URI 会直接抛异常，
            // 之前会静默丢掉 Referer，导致图片 CDN 的热链保护返回 403。
            val origin = site.indexUrl?.let { originOf(it) }
                ?: site.headers?.get("referer")?.let { originOf(it) }
            if (origin != null) headers["referer"] = "$origin/"
        }
        if (headers.keys.none { it.equals("user-agent", true) }) headers["user-agent"] = DEFAULT_UA
        return headers
    }

    fun siteOf(sourceId: String): SiteDef? = parsed(sourceId)?.site

    /** 最近一次实测线路；没测过返回 null。 */
    fun measuredRoute(sourceId: String): String? = _routes.value[sourceId]

    fun measuredRouteAt(sourceId: String): Long =
        routePrefs.getString(sourceId, null)?.substringAfter('@', "")?.toLongOrNull() ?: 0L

    /**
     * 发现页分组口径：只认实测结果。
     * 没测过的源一律 UNKNOWN，不再按规则里的 requiresProxy 猜成直连/代理，
     * 否则会把「其实直连不通」的源错标成直连。
     */
    fun routeOf(sourceId: String): SourceRoute =
        SourceRoute.entries.firstOrNull { it.key == measuredRoute(sourceId) } ?: SourceRoute.UNKNOWN

    /**
     * 线路结果的保鲜期：直连过期快一些；已确认需代理/不可达的源不每轮重测，
     * 避免批量检测反复打本来就直连不了的站。
     */
    private fun routeTtl(measured: String?): Long = when (measured) {
        SourceRoute.DIRECT.key -> DIRECT_TTL_MS
        SourceRoute.PROXY.key, SourceRoute.UNREACHABLE.key -> STICKY_TTL_MS
        else -> 0L
    }

    /** 该源是否需要重新探测（从未测过，或结果已过期）。 */
    fun routeNeedsProbe(sourceId: String): Boolean {
        val measured = measuredRoute(sourceId) ?: return true
        val at = measuredRouteAt(sourceId)
        return at <= 0L || System.currentTimeMillis() - at >= routeTtl(measured)
    }

    /** 同一源只允许一个探测在跑：自动补测与批量检测同时触发时合流。 */
    private fun probeLock(sourceId: String): Mutex =
        probeLocks.getOrPut(sourceId) { Mutex() }

    /**
     * 实测一条源能不能直连：先强制 NO_PROXY 请求首页，只有真正拿到 2xx
     * 才算直连可用；失败后再看系统是否配置了代理，有代理才走代理复测。
     * 探测失败绝不缓存成直连。
     */
    suspend fun probeRoute(sourceId: String, force: Boolean = false): SourceRoute =
        probeLock(sourceId).withLock {
            withContext(Dispatchers.IO) {
                if (!force && !routeNeedsProbe(sourceId)) return@withContext routeOf(sourceId)
                val site = parsed(sourceId)?.site
                val url = concreteUrl(site?.indexUrl ?: site?.latestUrl, site?.domain)
                    ?: return@withContext SourceRoute.UNKNOWN
                val headers = site?.headers.orEmpty()
                // 带上该源自己的 Cookie：部分站点对裸请求返回 403，但有挑战 Cookie 后能直连。
                val direct = directProbeClient.newBuilder().cookieJar(jar(sourceId)).build()
                val viaProxy = proxyProbeClient.newBuilder().cookieJar(jar(sourceId)).build()
                val proxy = hasSystemProxy(url)
                val route = when {
                    ping(direct, url, headers) -> SourceRoute.DIRECT
                    proxy && ping(viaProxy, url, headers) -> SourceRoute.PROXY
                    else -> SourceRoute.UNREACHABLE
                }
                saveRoute(sourceId, route)
                Log.i(TAG_ROUTE, "[route] source=$sourceId url=$url proxy=$proxy => ${route.key}")
                route
            }
        }

    /**
     * 批量补测：调用方应只传未确认/过期的源；最多 3 并发，按完成数回调进度。
     * 协程被取消后不再启动新探测，返回已完成的条数。
     */
    suspend fun probeRoutes(
        sourceIds: List<String>,
        concurrency: Int = 3,
        onProgress: (done: Int, total: Int, id: String, route: SourceRoute?) -> Unit = { _, _, _, _ -> },
    ): Int = coroutineScope {
        val gate = Semaphore(concurrency.coerceAtLeast(1))
        val done = AtomicInteger(0)
        val total = sourceIds.size
        sourceIds.map { id ->
            launch(Dispatchers.IO) {
                ensureActive()
                gate.withPermit {
                    ensureActive()
                    // 取消要原样抛出：runCatching 会把 CancellationException 吞掉，
                    // 导致「取消」后仍继续跑完剩余源。
                    val route = try {
                        probeRoute(id)
                    } catch (c: kotlinx.coroutines.CancellationException) {
                        throw c
                    } catch (t: Throwable) {
                        null
                    }
                    ensureActive()
                    onProgress(done.incrementAndGet(), total, id, route)
                }
            }
        }.joinAll()
        done.get()
    }

    /** 进入发现页时的后台补测：只处理未确认/过期的线路。 */
    suspend fun probeStaleRoutes(sourceIds: List<String>) {
        probeRoutes(sourceIds.filter { routeNeedsProbe(it) })
    }

    private fun saveRoute(sourceId: String, route: SourceRoute) {
        routePrefs.edit()
            .putString(sourceId, "${route.key}@${System.currentTimeMillis()}")
            .apply()
        _routes.value = _routes.value + (sourceId to route.key)
    }

    /** 只有 2xx 才算这条线路真的可用；403/5xx 之类一律视为探测失败。 */
    private fun ping(client: OkHttpClient, url: String, headers: Map<String, String>): Boolean =
        runCatching {
            val builder = Request.Builder().url(url)
            headers.forEach { (key, value) -> if (key.isNotBlank() && value.isNotBlank()) builder.header(key, value) }
            if (headers.keys.none { it.equals("user-agent", true) }) builder.header("user-agent", DEFAULT_UA)
            client.newCall(builder.build()).execute().use { it.isSuccessful }
        }.getOrDefault(false)

    private fun hasSystemProxy(url: String): Boolean = runCatching {
        java.net.ProxySelector.getDefault()?.select(java.net.URI(url))
            ?.any { it.type() != java.net.Proxy.Type.DIRECT } == true
    }.getOrDefault(false)

    /** 把 {page:1}、{keyword:} 之类的模板占位符去掉，得到可真实请求的首页地址。 */
    private fun concreteUrl(raw: String?, domain: String?): String? {
        val base = raw?.takeIf { it.isNotBlank() }
            ?: domain?.takeIf { it.isNotBlank() }?.let { "https://$it/" }
            ?: return null
        // 页码占位符要替换成默认页，而不是直接删掉：92mh 的 list_{page:1}/ 删掉后会变成
        // 无效的 list_/，可能触发站点 WAF，反过来把正常的检测请求也带崩。
        var cleaned = base
            .replace(Regex("\\{page:([^:{},]+)(?::[^{}]*)?\\}"), "$1")
            .replace(Regex("\\{pageFormat:([^{}]+)\\}"), "$1")
        while (cleaned.contains(Regex("\\{[^{}]*\\}"))) {
            cleaned = cleaned.replace(Regex("\\{[^{}]*\\}"), "")
        }
        cleaned = cleaned.replace("{", "").replace("}", "").trim()
        return when {
            cleaned.startsWith("http://") || cleaned.startsWith("https://") -> cleaned
            cleaned.startsWith("//") -> "https:$cleaned"
            else -> "https://$cleaned"
        }
    }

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

    /** 收藏更新检测：向自有服务器发一条合并 JSON 请求。不经过任何源的 Cookie/规则。 */
    suspend fun postJson(
        url: String,
        json: String,
        headers: Map<String, String> = emptyMap(),
        timeoutMs: Long = 18_000,
    ): String {
        // 自有服务器固定直连：不继承系统代理（模拟器/桌面代理经常是死的），
        // 否则代理源检测会在第一步就失败，永远走不到本地回退。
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
        if (response.status >= 400) throw RuleException("fetch", null, "HTTP ${response.status}：$url")
        return response.body
    }

    suspend fun list(sourceId: String, page: Int = 1): ListPage = guarded(sourceId) { engine ->
        engine.list(page)
    }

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
    ): GalleryPage = guarded(sourceId) { engine ->
        engine.gallery(url, focusPage = focusPage, focusProvider = focusProvider, onProgress = onProgress)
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

    private suspend fun <T> guarded(sourceId: String, block: suspend (RuleEngine) -> T): T {
        val engine = engineFor(sourceId)
        val source = sources.get(sourceId) ?: throw RuleException("source", null, "源不存在或已删除")
        return try {
            val result = block(engine)
            if (source.health != "ok") sources.setHealth(sourceId, "ok", "")
            result
        } catch (c: kotlinx.coroutines.CancellationException) {
            throw c
        } catch (t: RuleException) {
            if (t.stage == "fetch") sources.recordEvent(sourceId, "fail", t.message.orEmpty())
            throw t
        } catch (t: Throwable) {
            sources.recordEvent(sourceId, "fail", t.message ?: t.javaClass.simpleName)
            throw RuleException("engine", null, t.message ?: "规则执行失败", t)
        }
    }

    /** 不改变源健康状态的执行（用于分类这类可选能力，失败只影响该功能本身）。 */
    private suspend fun <T> quiet(sourceId: String, block: suspend (RuleEngine) -> T): T {
        val engine = engineFor(sourceId)
        return try {
            block(engine)
        } catch (c: kotlinx.coroutines.CancellationException) {
            throw c
        } catch (t: RuleException) {
            throw t
        } catch (t: Throwable) {
            throw RuleException("engine", null, t.message ?: "规则执行失败", t)
        }
    }

    private fun engineFor(sourceId: String): RuleEngine {
        val source = sources.get(sourceId) ?: throw RuleException("source", null, "源不存在或已删除")
        val parsed = parsedCache[sourceId] ?: runCatching { ParsedRule.parse(source.ruleJson) }.getOrElse {
            throw RuleException("parse", null, "规则解析失败：${it.message}")
        }.also { parsedCache[sourceId] = it }
        val jar = jarCache.getOrPut(sourceId) { PrefsCookieJar(context, sourceId) }
        val cookie = source.domain.takeIf { it.isNotBlank() }?.let { jar.cookieHeader("https://$it/") }
        return RuleEngine(
            parsed = parsed,
            fetcher = OkHttpFetcher(client(sourceId)),
            renderer = renderer,
            cookie = cookie,
            pageStore = pageStore(sourceId),
        )
    }

    /** 规则是否声明了搜索地址：决定发现页卡片显示「可搜索」还是「不可搜索」。 */
    fun supportsSearch(sourceId: String): Boolean =
        parsed(sourceId)?.site?.searchUrl?.isNotBlank() == true

    /** 不支持搜索时的具体原因（规则可写 ext.searchUnavailable），用于聚合搜索明确标注。 */
    fun searchUnavailableReason(sourceId: String): String =
        parsed(sourceId)?.site?.ext?.searchUnavailable?.takeIf { it.isNotBlank() }
            ?: "该源没有配置站内搜索"

    /**
     * 完整链路检测：列表 →（有搜索时）搜索 → 详情出章节 → 阅读页出图片地址。
     * 只读校验，不落作品/章节表；图片能否真正解码由调用方用 ImageLoader 再验证。
     */
    suspend fun probeSource(sourceId: String): SourceProbeReport {
        // 92mh 这类源偶发首次 403（Cookie 挑战/瞬时限流），稍等重试一次即可拿到正文。
        val page = try {
            guarded(sourceId) { it.list(1) }
        } catch (t: RuleException) {
            if (t.stage == "fetch" && t.message?.contains("403") == true) {
                kotlinx.coroutines.delay(1500)
                guarded(sourceId) { it.list(1) }
            } else {
                throw t
            }
        }
        val listed = page.items
        val first = listed.firstOrNull() ?: run {
            sources.recordEvent(sourceId, "fail", "列表解析为空")
            throw RuleException("list", null, "列表解析为空")
        }
        var searchHits: List<ListItem> = emptyList()
        var searchNote = "规则未配置站内搜索"
        if (supportsSearch(sourceId)) {
            val keyword = probeKeyword(first.title)
            if (keyword.isNotBlank()) {
                val found = runCatching { guarded(sourceId) { it.search(keyword, 1) } }.getOrNull()
                if (found != null && found.items.isNotEmpty()) {
                    searchHits = found.items
                    searchNote = "搜索「$keyword」命中 ${found.items.size} 条"
                } else {
                    searchNote = "搜索「$keyword」无结果"
                }
            }
        }
        Log.i(TAG_E2E, "[probe] $sourceId 列表=${listed.size} $searchNote")

        // 多候选：Kemono 等站点存在无附件的纯文字帖，第一个作品没图不代表源坏了。
        // 列表作品优先，搜索命中作为补充，最多试 6 个。
        val candidates = (listed.take(5) + searchHits.take(5)).distinctBy { it.url }.take(6)
        var lastError: Throwable? = null
        candidates.forEachIndexed { index, candidate ->
            val detail = try {
                quiet(sourceId) { it.detail(candidate.url) }
            } catch (t: Throwable) {
                lastError = t
                return@forEachIndexed
            }
            val chapter = detail.chapters.firstOrNull() ?: return@forEachIndexed
            val gallery = try {
                quiet(sourceId) { it.gallery(chapter.url) }
            } catch (t: Throwable) {
                lastError = t
                return@forEachIndexed
            }
            if (gallery.images.isEmpty()) {
                Log.i(TAG_E2E, "[probe] $sourceId 候选#${index + 1} 0 图，换下一个")
                return@forEachIndexed
            }
            sources.recordEvent(sourceId, "ok", "全链路检测通过")
            Log.i(TAG_E2E, "[probe] $sourceId 章=${detail.chapters.size} 图=${gallery.images.size} 候选#${index + 1}")
            return SourceProbeReport(
                summary = "详情出 ${detail.chapters.size} 章 · 阅读页 ${gallery.images.size} 图（候选 ${index + 1}）",
                searchNote = searchNote,
                chapters = detail.chapters.size,
                images = gallery.images.size,
                imageUrl = gallery.images.first(),
            )
        }
        val reason = lastError?.message ?: "连续 ${candidates.size} 个作品都没有解析到阅读图片"
        sources.recordEvent(sourceId, "fail", reason)
        val known = lastError as? RuleException
        if (known != null) throw known
        throw RuleException("gallery", null, reason)
    }

    /** 从列表第一条标题里取一个足够短、可命中的搜索词。 */
    private fun probeKeyword(title: String): String {
        val text = title.trim()
        if (text.isEmpty()) return ""
        val cjk = text.takeWhile { it.code in 0x4E00..0x9FFF }
        if (cjk.length >= 2) return cjk.take(4)
        return text.split(Regex("\\s+")).firstOrNull()?.take(16) ?: text.take(8)
    }

    fun clearCache(sourceId: String) = invalidate(sourceId)

    companion object {
        private const val TAG_ROUTE = "MangaWeave/Route"
        private const val TAG_E2E = "MW_E2E"

        /** 直连结果的保鲜期：6 小时内切回发现页不重复探测。 */
        private const val DIRECT_TTL_MS = 6 * 3600_000L

        /** 已确认需代理/不可达的源：24 小时内不在批量检测里反复重测。 */
        private const val STICKY_TTL_MS = 24 * 3600_000L

        /** 线路结论口径版本：v1 是「任意响应算可达」，v2 起只认 2xx + NO_PROXY 实测。 */
        private const val ROUTE_SCHEMA_VERSION = 2
        private const val KEY_ROUTE_SCHEMA = "schema_version"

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
