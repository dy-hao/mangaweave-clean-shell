package app.mangaweave.rule

/** HTTP 抽象：规则引擎不直接依赖 OkHttp，便于 JVM 单测与 Android 实现解耦。 */
interface HttpFetcher {
    suspend fun fetch(request: FetchRequest): FetchResponse
}

data class FetchRequest(
    val url: String,
    val method: String = "GET",
    val headers: Map<String, String> = emptyMap(),
    val body: String? = null,
    val bodyType: String? = null,
    val charset: String? = null,
    val timeoutMs: Long = 20_000,
)

data class FetchResponse(
    val finalUrl: String,
    val status: Int,
    val body: String,
    val contentType: String? = null,
    /** 响应头（键名大小写不敏感由使用方处理）；用于识别 cf-mitigated: challenge。 */
    val headers: Map<String, String> = emptyMap(),
    /** 分段网络计时（仅 Android 的 OkHttp 实现填充，单测里为 null）。 */
    val timing: FetchTiming? = null,
    /** 该响应是否来自 WebView 整页渲染（用于避免重复渲染同一个页面）。 */
    val rendered: Boolean = false,
)

/** 一次整页渲染的结果：DOM 序列化后的 HTML 与浏览器实际停留的最终地址。 */
data class RenderResult(
    val html: String,
    val finalUrl: String,
)

/** 一次请求的分段耗时，用于「先量化再优化」。 */
data class FetchTiming(
    /** DNS 解析耗时；null 表示命中 DNS 缓存。 */
    val dnsMs: Long? = null,
    /** TCP 建连耗时；null 表示复用了连接池中的连接。 */
    val connectMs: Long? = null,
    /** TLS 握手耗时；null 表示复用连接或非 HTTPS。 */
    val tlsMs: Long? = null,
    /** 从发起到收到响应头的 TTFB。 */
    val ttfbMs: Long = 0,
    val totalMs: Long = 0,
    val bytes: Long = 0,
    val reused: Boolean = false,
    val protocol: String = "",
    val host: String = "",
)

/** 单页解析结果的增量缓存：整话未完成时也能复用已解析的页。 */
data class CachedGalleryPage(
    val images: List<String>,
    /** 仅第 1 页可能带总页数；其余页为 null。 */
    val totalPages: Int? = null,
)

interface GalleryPageStore {
    suspend fun load(chapterUrl: String, page: Int): CachedGalleryPage?
    suspend fun save(chapterUrl: String, page: Int, images: List<String>, totalPages: Int? = null)
}

/** jsNeeded* 标记的 WebView 渲染兜底；MVP 中未接线，传入 null 时会给出明确报错。 */
fun interface WebRenderer {
    suspend fun render(url: String, headers: Map<String, String>, scrollToEnd: Boolean): String

    /**
     * 阅读页渲染：只需要拿到图片地址，页面图片出现后很早就可收工。
     * 默认回落到 [render]，由具体实现决定是否采用更短的稳定窗口。
     */
    suspend fun renderGallery(url: String, headers: Map<String, String>): String = render(url, headers, false)

    /**
     * 普通页面渲染，并带回浏览器最终地址（跟随 meta/JS 跳转后）。
     * [waitSelector] 为目标内容的 CSS 选择器：页面真正出现该节点才收工，
     * 既避免固定等待浪费的时间，也避免把只有骨架/封面的半成品 DOM 当成最终页面。
     * 默认实现拿不到最终地址与就绪信号，回退到请求地址；Android 实现会覆盖它。
     */
    suspend fun renderPage(
        url: String,
        headers: Map<String, String>,
        scrollToEnd: Boolean,
        waitSelector: String? = null,
    ): RenderResult = RenderResult(render(url, headers, scrollToEnd), url)

    /** 阅读页渲染，并带回最终地址。 */
    suspend fun renderGalleryPage(
        url: String,
        headers: Map<String, String>,
        waitSelector: String? = null,
    ): RenderResult = RenderResult(renderGallery(url, headers), url)
}
