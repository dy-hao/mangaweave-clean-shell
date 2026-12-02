package app.mangaweave.net

import android.content.Context
import app.mangaweave.data.ChapterPageCache
import app.mangaweave.data.SourceInfo
import app.mangaweave.data.SourceRepository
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
) {
    private val parsedCache = ConcurrentHashMap<String, ParsedRule>()
    private val clientCache = ConcurrentHashMap<String, OkHttpClient>()
    private val imageClientCache = ConcurrentHashMap<String, OkHttpClient>()
    private val jarCache = ConcurrentHashMap<String, PrefsCookieJar>()
    private val versionCache = ConcurrentHashMap<String, String>()
    private val defaultClient by lazy { OkHttpFetcher.newClient() }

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
     * 用户主动检测：列表页能解析出条目、详情页能解析出章节才算「能用」。
     * 只读校验，不落作品/章节表；成功与失败都会写入健康事件。
     */
    suspend fun probeSource(sourceId: String): String {
        val page = guarded(sourceId) { it.list(1) }
        val first = page.items.firstOrNull() ?: run {
            sources.recordEvent(sourceId, "fail", "列表解析为空")
            throw RuleException("list", null, "列表解析为空")
        }
        val detail = guarded(sourceId) { it.detail(first.url) }
        if (detail.chapters.isEmpty()) {
            sources.recordEvent(sourceId, "fail", "章节解析为空")
            throw RuleException("detail", null, "章节解析为空")
        }
        sources.recordEvent(sourceId, "ok", "检测通过")
        return "条目与章节解析正常"
    }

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
