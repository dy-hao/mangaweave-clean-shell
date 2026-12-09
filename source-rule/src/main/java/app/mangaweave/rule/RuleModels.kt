package app.mangaweave.rule

import com.google.gson.JsonElement
import com.google.gson.annotations.SerializedName

/**
 * 与 Yealico SiteRule 对齐的规则模型。
 * 数据类全部使用可空字段 + 默认值，保证 Gson 反序列化对缺省字段宽容。
 */
data class SiteRuleFile(
    val schemaVersion: Int = 1,
    val site: SiteDef? = null,
)

data class SiteDef(
    val name: String? = null,
    val domain: String? = null,
    val displayMode: String? = null,
    val indexUrl: String? = null,
    /** 首页“最新更新”列表；缺省时回退到 indexUrl */
    val latestUrl: String? = null,
    val detailUrl: String? = null,
    val searchUrl: String? = null,
    /**
     * 同一站点的镜像域名。主域返回 Cloudflare 挑战(403)/429/5xx 或连接失败时，
     * 引擎会换这些域名重试同一路径（只替换域名，不改路径与参数）。
     */
    val mirrors: List<String>? = null,
    /** 搜索结果页的列表规则；缺省回退 indexRule。 */
    val searchRule: ListRule? = null,
    /**
     * 搜索前先访问的页面与需要提取的令牌（如会话级 code/hash）。
     * 提取结果以 `{key}` 形式注入 searchUrl。
     */
    val searchPrepare: SearchPrepareDef? = null,
    val galleryUrl: String? = null,
    val headers: Map<String, String>? = null,
    /**
     * 只对**图片**请求强制 HTTP/1.1：部分站点的图片 CDN 在 HTTP/2 下读 body 会挂起。
     * 页面请求不受影响——有些站点的 WAF 会拦 HTTP/1.1，必须保留 HTTP/2。
     */
    val http1Only: Boolean? = null,
    val indexRule: ListRule? = null,
    val listRules: List<ListRule>? = null,
    val seriesRules: List<ListRule>? = null,
    /** 源内分类：分类总览页 → 分类项 → 分类下作品列表（可翻页）。 */
    val category: CategoryDef? = null,
    val detailRule: DetailRule? = null,
    val galleryRule: GalleryRule? = null,
    val pages: List<JsonElement>? = null,
    val flags: JsonElement? = null,
    val ext: ExtDef? = null,
)

data class SearchPrepareDef(
    val url: String? = null,
    val headers: Map<String, String>? = null,
    /** 变量名 → 从 prepare 页面提取值的选择器。 */
    val params: Map<String, SelectorDef>? = null,
)

data class ExtDef(
    val id: String? = null,
    val version: Int? = null,
    val mirrors: List<String>? = null,
    val imageHeaders: Map<String, String>? = null,
    val rateLimitMs: Long? = null,
    val note: String? = null,
    /** 站点确实没有可用的站内搜索时写明原因；聚合搜索会据此标注「不支持搜索」。 */
    val searchUnavailable: String? = null,
    /** 该源可能出现人机验证，App 据此显示「验证这个源」入口；不代表每次请求都需要。 */
    val manualVerification: Boolean? = null,
    /** 该源在部分网络下必须走代理才能访问；发现页据此把源按钮分到「需要代理」组。 */
    val requiresProxy: Boolean? = null,
    @SerializedName("createdAt") val createdAt: Long? = null,
    /** 需要在规则之外补一次 JSON 接口请求的站点（如章节/图片由 JS 异步加载）。 */
    val chapterApi: ChapterApiDef? = null,
)

/**
 * 章节与图片接口描述。用于「列表/详情是静态 HTML，但章节或图片来自异步接口」的站点。
 * 模板支持 {id} {origin} {domain} {slug} {chapterSlug} {cid} {mid}。
 */
data class ChapterApiDef(
    /** 从详情页提取站点内部 id 的 CSS 选择器。 */
    val idSelector: String? = null,
    /** 取哪个属性，默认 data-mid。 */
    val idAttr: String? = null,
    /** 对属性值再做一次正则提取，如 (\d+)。 */
    val idRegex: String? = null,
    /** 章节列表接口地址模板。 */
    val url: String? = null,
    /** 章节数组的 JSON 路径，如 $.data.chapters。 */
    val items: String? = null,
    /** 章节标题（相对单个章节的 JSON 路径）。 */
    val title: String? = null,
    /** 章节 URL 片段（相对路径）。 */
    val chapterSlug: String? = null,
    /** 章节唯一 id（相对路径）。 */
    val chapterId: String? = null,
    /** 章节完整 URL 模板。 */
    val chapterUrl: String? = null,
    /** 作品简介（相对根节点）。 */
    val desc: String? = null,
    /** 图片接口地址模板。 */
    val pageApi: String? = null,
    /** 图片数据在响应里的 JSON 路径（可能是一段加密字符串）。 */
    val pageItems: String? = null,
    /** 图片数据解码器名称，如 gmh；为空表示明文 JSON 数组。 */
    val pageDecoder: String? = null,
    /** 图片 CDN 前缀，解码结果通常是相对路径。 */
    val imageBase: String? = null,
)

/**
 * 源内分类配置。
 *
 * 两段式：`url + rule` 从分类总览页解析出「分类名 + 分类地址」，
 * `listUrl + listRule` 描述进入某个分类后作品列表如何翻页与解析。
 * 分类地址与列表模板都支持占位符（`{page:1}`、`{urlPath:n}`、`{domain}` 等）。
 */
data class CategoryDef(
    /** 分类总览页地址；若带 `{page}` 则分类索引本身也可翻页。 */
    val url: String? = null,
    /** 分类索引第 2 页起的地址模板；缺省时用 url 自带的页占位符。 */
    val pageUrl: String? = null,
    /** 分类项解析：item 为分类节点，title/name 取名称，url/link 取地址。 */
    val rule: ListRule? = null,
    /**
     * 静态分类列表：站点导航是 JS 生成、无法用选择器解析时直接写死。
     * 每项 url 可自带 `{page:1}` 占位符，这样分类内翻页照常工作。
     */
    val items: List<CategoryItem>? = null,
    /**
     * 分类下作品列表第 2 页起的地址模板，必须含 `{page:1}`。
     * 缺省时若分类地址本身含页占位符则直接替换，否则该分类只取第 1 页。
     */
    val listUrl: String? = null,
    /** 分类下作品列表的解析规则；缺省回退 indexRule。 */
    val listRule: ListRule? = null,
)

/** 静态分类项：名称 + 地址（地址可含 `{page:1}`）。 */
data class CategoryItem(
    val title: String = "",
    val url: String = "",
)

/** 五参数选择器：selector + function + param + regex + replacement */
data class SelectorDef(
    val selector: String? = null,
    val function: String? = null,
    val param: String? = null,
    val regex: String? = null,
    val replacement: String? = null,
)

data class ListRule(
    val item: SelectorDef? = null,
    val idCode: SelectorDef? = null,
    val title: SelectorDef? = null,
    val name: SelectorDef? = null,
    val cover: SelectorDef? = null,
    val thumbnail: SelectorDef? = null,
    val author: SelectorDef? = null,
    val category: SelectorDef? = null,
    val url: SelectorDef? = null,
    val link: SelectorDef? = null,
    val rating: SelectorDef? = null,
    val published: SelectorDef? = null,
    val status: SelectorDef? = null,
    val totalImages: SelectorDef? = null,
    val text: SelectorDef? = null,
    val headers: Map<String, String>? = null,
)

data class ChapterRule(
    val item: SelectorDef? = null,
    val idCode: SelectorDef? = null,
    val title: SelectorDef? = null,
    val name: SelectorDef? = null,
    val url: SelectorDef? = null,
    val link: SelectorDef? = null,
    val datetime: SelectorDef? = null,
)

data class DetailRule(
    val title: SelectorDef? = null,
    val name: SelectorDef? = null,
    val cover: SelectorDef? = null,
    val thumbnail: SelectorDef? = null,
    val author: SelectorDef? = null,
    val category: SelectorDef? = null,
    val description: SelectorDef? = null,
    val status: SelectorDef? = null,
    val photoAlbumLink: SelectorDef? = null,
    val chapterRule: ChapterRule? = null,
    val tagRule: ChapterRule? = null,
    val totalImages: SelectorDef? = null,
    val headers: Map<String, String>? = null,
)

data class GalleryRule(
    val item: SelectorDef? = null,
    val image: SelectorDef? = null,
    /** 章内总页数（从第 1 页提取，如 "1/27" 里的 27）。用于确定翻页终点。 */
    val totalPages: SelectorDef? = null,
    /**
     * 章内分页 URL 模板（第 1 页始终使用章节原始地址，本模板用于第 2 页及以后）。
     * 支持 {page:start:step} 与 {chapterSlug} {chapterUrl} {idCode:} {cidCode:} {domain}；
     * 例：`https://example.test/{chapterSlug}-p{page:2}/`。
     */
    val chapterPageUrl: String? = null,
    /**
     * 多条章内分页模板：按章节 URL 特征选择（`match` 为正则，空表示兜底）。
     * 用于同一源下番外/不同目录前缀等形态各异的章节，无需写死站点。
     */
    val chapterPageUrls: List<ChapterPageTemplate>? = null,
    val secondLevelPageUrl: SelectorDef? = null,
    /** 章内「下一页」链接选择器；与 chapterPageUrl 二选一。 */
    val nextPage: SelectorDef? = null,
    /**
     * 图集类站点：从首张图推导整组图片地址（如 1.webp → 2.webp …），
     * 不必逐页渲染/翻页。总数可从当前页选择器读取，也可写死。
     */
    val imageSequence: ImageSequenceDef? = null,
    /** 章节正文没有完整 <img>，但脚本里有 `var xxx = ["..."]` 字符串数组时，直接取全部 URL。 */
    val scriptImages: ScriptImagesDef? = null,
    val headers: Map<String, String>? = null,
)

data class ScriptImagesDef(
    /** JS 变量名，如 chapterImages。 */
    val variable: String = "",
)

data class ImageSequenceDef(
    /** 总张数选择器（从当前页提取，如详情页的「图片总数: 239」）。 */
    val total: SelectorDef? = null,
    /** 固定总张数；与 [total] 二选一。 */
    val totalCount: Int? = null,
    /** 匹配首图地址的正则，如 `/1\.webp$`。 */
    val regex: String? = null,
    /** 替换模板，支持 {page:起始值}，如 `/{page:1}.webp`。 */
    val replacement: String? = null,
    /** 起始序号，默认 1。 */
    val start: Int? = null,
)

data class ChapterPageTemplate(
    /** 章节目录/URL 的正则；null 或空表示兜底模板。 */
    val match: String? = null,
    val url: String,
)

// ---------------- 引擎输出 ----------------

data class ListItem(
    val idCode: String = "",
    val title: String = "",
    val cover: String = "",
    val url: String = "",
    val author: String = "",
    val category: String = "",
    val rating: String = "",
    val published: String = "",
)

data class ChapterItem(
    val idCode: String = "",
    val title: String = "",
    val url: String = "",
    val datetime: String = "",
)

data class DetailItem(
    val url: String = "",
    val title: String = "",
    val cover: String = "",
    val author: String = "",
    val category: String = "",
    val description: String = "",
    val status: String = "",
    val chapters: List<ChapterItem> = emptyList(),
    val tags: List<String> = emptyList(),
)

data class ListPage(
    val url: String = "",
    val page: Int = 1,
    val items: List<ListItem> = emptyList(),
)

data class GalleryPage(
    val url: String = "",
    val images: List<String> = emptyList(),
    /** 非致命提示：章内翻页中途失败时保留已取到的图片，并把原因带回界面。 */
    val warning: String? = null,
    /** 站点声明的总页数（未声明时为 null）；与 images 的条数不是同一个概念。 */
    val totalPages: Int? = null,
    /**
     * 逐页解析结果，键为页号（从 1 开始）。包含失败页之后的页，
     * 供阅读器「断点续抓 / 后台补齐整话」按页合并，不必重新解析已取到的页。
     */
    val pageResults: Map<Int, List<String>> = emptyMap(),
    /** 本次没有取到的页号（升序，可直接用于「重试缺失页」）。 */
    val failedPages: List<Int> = emptyList(),
    /** 本次实际发起的网络请求数（不含命中缓存/页缓存的页）。 */
    val networkRequests: Int = 0,
    /** 本次直接复用页缓存、没有联网的页数。 */
    val cacheHits: Int = 0,
)
