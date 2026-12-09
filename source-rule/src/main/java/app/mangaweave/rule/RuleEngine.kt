package app.mangaweave.rule

import com.google.gson.Gson
import com.google.gson.JsonElement
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import app.mangaweave.rule.sched.PageFetchScheduler
import org.jsoup.Jsoup
import kotlin.random.Random

/**
 * 规则执行引擎：把一份 SiteRule 变成可调用的 list/search/detail/gallery。
 * 只依赖 HttpFetcher 抽象，因此可以在纯 JVM 单测里跑。
 */
class RuleEngine(
    private val parsed: ParsedRule,
    private val fetcher: HttpFetcher,
    private val renderer: WebRenderer? = null,
    private val cookie: String? = null,
    private val pageStore: GalleryPageStore? = null,
    /** 人工验证后从系统 WebView 取得的真实 UA 等会话请求头，优先级高于规则 UA。 */
    private val sessionHeaders: Map<String, String> = emptyMap(),
) {
    private val gson = Gson()

    val siteName: String get() = parsed.site.name.orEmpty()
    val site: SiteDef get() = parsed.site

    suspend fun list(page: Int = 1, pageIndex: Int = 0): ListPage {
        val config = parsed.resolve(pageIndex)
        val rule = config.indexRule ?: config.listRules?.firstOrNull() ?: config.seriesRules?.firstOrNull()
            ?: throw RuleException("list", null, "该源没有列表规则（indexRule）")
        val url = config.indexUrl ?: throw RuleException("list", null, "该源没有 indexUrl")
        return runList(config, rule, url, page, pageIndex, null)
    }

    suspend fun latest(page: Int = 1, pageIndex: Int = 0): ListPage {
        val config = parsed.resolve(pageIndex)
        val rule = config.indexRule ?: config.listRules?.firstOrNull() ?: config.seriesRules?.firstOrNull()
            ?: throw RuleException("latest", null, "该源没有列表规则（indexRule）")
        val latestUrl = config.latestUrl?.takeIf { it.isNotBlank() }
        val indexUrl = config.indexUrl?.takeIf { it.isNotBlank() }
        // 最新更新地址不是分页模板（如 dm5 的 manhua-new 已改为 JS 无限滚动、静态页仅几条）时，
        // 回退到可分页的 indexUrl，保证继续下滑拿到的是下一页而不是重复第 1 页。
        val useIndex = indexUrl != null && indexUrl.contains("{page", ignoreCase = true) &&
            (latestUrl == null || !latestUrl.contains("{page", ignoreCase = true))
        val url = (if (useIndex) indexUrl else latestUrl)
            ?: indexUrl
            ?: throw RuleException("latest", null, "该源没有 latestUrl / indexUrl")
        return runList(config, rule, url, page, pageIndex, null)
    }

    suspend fun search(keyword: String, page: Int = 1, pageIndex: Int = 0): ListPage {
        val config = parsed.resolve(pageIndex)
        val rule = config.searchRule ?: config.indexRule ?: config.listRules?.firstOrNull()
            ?: throw RuleException("search", null, "该源没有搜索用的列表规则")
        val url = config.searchUrl ?: throw RuleException("search", null, "该源没有配置 searchUrl")
        val extra = loadSearchPrepareVars(config, keyword, page)
        return runList(config, rule, url, page, pageIndex, keyword, extra = extra)
    }

    /**
     * 部分站点的搜索结果页要求同一次会话内从搜索页带出 code/hash。
     * 先抓 prepare 页提取令牌，再注入 searchUrl 的 `{code}` / `{hash}`。
     */
    private suspend fun loadSearchPrepareVars(
        config: SiteDef,
        keyword: String,
        page: Int,
    ): Map<String, String> {
        val prepare = config.searchPrepare ?: return emptyMap()
        val prepareUrl = prepare.url?.trim().orEmpty()
        if (prepareUrl.isBlank()) return emptyMap()
        val loaded = load(
            config,
            prepareUrl,
            "SearchPrepare",
            page = page,
            keyword = keyword,
            baseUrl = prepareUrl,
        )
        val ctx = buildContext(loaded, config, loaded.finalUrl)
        return prepare.params.orEmpty().mapNotNull { (key, def) ->
            extractField(def, ctx).takeIf { it.isNotBlank() }?.let { key to it }
        }.toMap()
    }

    /** 规则是否声明了源内分类。 */
    fun hasCategories(pageIndex: Int = 0): Boolean {
        val category = parsed.resolve(pageIndex).category ?: return false
        val static = category.items.orEmpty().any { it.title.isNotBlank() && it.url.isNotBlank() }
        return static || (category.url?.isNotBlank() == true && category.rule?.item != null)
    }

    /** 分类总览：返回「分类名 + 分类地址」，按站点顺序。 */
    suspend fun categories(page: Int = 1, pageIndex: Int = 0): ListPage {
        val config = parsed.resolve(pageIndex)
        val category = config.category ?: throw RuleException("category", null, "该源没有分类配置（category）")
        // 静态分类（站点导航由 JS 生成）不需要发请求，第 2 页直接为空。
        val static = category.items.orEmpty().filter { it.title.isNotBlank() && it.url.isNotBlank() }
        if (static.isNotEmpty()) {
            if (page > 1) return ListPage(url = "", page = page)
            return ListPage(
                url = category.url.orEmpty(),
                page = 1,
                items = static.map { ListItem(title = it.title.trim(), url = it.url.trim()) },
            )
        }
        val rule = category.rule
            ?: throw RuleException("category", null, "分类缺少解析规则（category.rule）")
        val firstUrl = category.url?.takeIf { it.isNotBlank() }
            ?: throw RuleException("category", null, "分类缺少总览地址（category.url）")
        // 分类索引自身要翻页时才继续请求；否则第 2 页直接返回空页，避免对同一地址反复请求。
        val template = when {
            page <= 1 -> firstUrl
            category.pageUrl?.contains("{page", ignoreCase = true) == true -> category.pageUrl
            firstUrl.contains("{page", ignoreCase = true) -> firstUrl
            else -> return ListPage(url = firstUrl, page = page)
        }
        return runList(config, rule, template, page, pageIndex, null, "Category", baseUrl = firstUrl)
    }

    /**
     * 某个分类下的作品列表。
     * 第 1 页直接请求分类地址；第 2 页起使用 category.listUrl 模板（含 `{page:1}`）。
     * 未声明分类内翻页时，第 2 页直接返回空页，不再重复请求同一地址。
     */
    suspend fun categoryList(categoryUrl: String, page: Int = 1, pageIndex: Int = 0): ListPage {
        if (categoryUrl.isBlank()) throw RuleException("category", null, "分类地址为空")
        val config = parsed.resolve(pageIndex)
        val category = config.category
            ?: throw RuleException("category", null, "该源没有分类配置（category）")
        val rule = category.listRule ?: config.indexRule ?: config.listRules?.firstOrNull()
            ?: throw RuleException("category", null, "分类下没有可用的列表规则")
        val template = when {
            page <= 1 -> categoryUrl
            category.listUrl?.contains("{page", ignoreCase = true) == true -> category.listUrl
            categoryUrl.contains("{page", ignoreCase = true) -> categoryUrl
            else -> return ListPage(url = categoryUrl, page = page)
        }
        return runList(config, rule, template, page, pageIndex, null, "CategoryList", baseUrl = categoryUrl)
    }

    suspend fun detail(url: String, pageIndex: Int = 0): DetailItem {
        if (url.isBlank()) throw RuleException("detail", null, "详情地址为空")
        val config = parsed.resolve(pageIndex)
        val rule = config.detailRule ?: throw RuleException("detail", null, "该源没有 detailRule")
        var loaded = load(config, url, "Detail", page = 1, baseUrl = url)
        var ctx = buildContext(loaded, config, url)
        var base = loaded.finalUrl

        val result = DetailItem(url = base)
        var title = extractField(rule.title ?: rule.name, ctx)
        var cover = extractField(rule.cover ?: rule.thumbnail, ctx)
        var author = extractField(rule.author, ctx)
        var category = extractField(rule.category, ctx)
        var description = extractField(rule.description, ctx)
        var status = extractField(rule.status, ctx)

        // 两级页面：详情页拿不到章节时跳到 photoAlbumLink 指向的页面
        if (rule.photoAlbumLink != null) {
            val albumUrl = Placeholders.absoluteUrl(extractField(rule.photoAlbumLink, ctx), base)
            if (albumUrl.isNotBlank()) {
                try {
                    val album = load(config, albumUrl, "DetailPhotoAlbum", page = 1, baseUrl = base)
                    ctx = buildContext(album, config, albumUrl)
                    base = album.finalUrl
                    loaded = album
                } catch (t: Throwable) {
                    // 二级页失败不阻断详情主体，保留已取到的字段
                }
            }
        }

        var chapters = extractChapters(rule.chapterRule, ctx, base)
        // 静态 HTML 没有章节（首屏由 JS 注入 / 刚被 WAF 挑战页替换 / 站点间歇性 502）：
        // 自动用 WebView 渲染当前详情页再解析一次，而不是把「0 话」交给用户手动重试。
        if (chapters.isEmpty() && !loaded.rendered && renderer != null &&
            rule.chapterRule?.item != null
        ) {
            loaded = load(config, base, "Detail", page = 1, baseUrl = base, forceRender = true)
            ctx = buildContext(loaded, config, loaded.finalUrl)
            base = loaded.finalUrl
            title = extractField(rule.title ?: rule.name, ctx)
            cover = extractField(rule.cover ?: rule.thumbnail, ctx)
            author = extractField(rule.author, ctx)
            category = extractField(rule.category, ctx)
            description = extractField(rule.description, ctx)
            status = extractField(rule.status, ctx)
            chapters = extractChapters(rule.chapterRule, ctx, base)
        }

        val tags = mutableListOf<String>()
        rule.tagRule?.item?.let { itemDef ->
            for (node in SelectorEngine.extractAll(itemDef, ctx)) {
                val value = extractField(rule.tagRule.title ?: rule.tagRule.name, itemContext(ctx, node))
                if (value.isNotBlank()) tags.add(value)
            }
        }

        var finalDescription = description
        var apiChapters: List<ChapterItem> = emptyList()
        val api = config.ext?.chapterApi
        if (api?.url != null) {
            val result2 = loadChapterApi(config, ctx, base, api)
            apiChapters = result2.first
            if (finalDescription.isBlank()) finalDescription = result2.second
        }

        return result.copy(
            url = base,
            title = title,
            cover = Placeholders.absoluteUrl(cover, base),
            author = author,
            category = category,
            description = finalDescription,
            status = status,
            chapters = (chapters + apiChapters).distinctBy { it.url },
            tags = tags.distinct(),
        )
    }

    /** 详情页里找不到章节时，按 ext.chapterApi 再请求一次 JSON 接口。 */
    private suspend fun loadChapterApi(
        config: SiteDef,
        ctx: EvalContext,
        base: String,
        api: ChapterApiDef,
    ): Pair<List<ChapterItem>, String> {
        val document = ctx.document ?: return emptyList<ChapterItem>() to ""
        val idAttr = api.idAttr ?: "data-mid"
        val rawId = document.select(api.idSelector ?: "#bookmarkData").firstOrNull()?.attr(idAttr).orEmpty()
        if (rawId.isBlank()) return emptyList<ChapterItem>() to ""
        val id = if (api.idRegex != null) {
            Regex(api.idRegex).find(rawId)?.value ?: rawId
        } else {
            rawId
        }
        val origin = RuleGenerator.originOf(base)
        val slug = runCatching { java.net.URI(base).path }
            .getOrNull().orEmpty().trimEnd('/').substringAfterLast('/')
        val url = (api.url ?: return emptyList<ChapterItem>() to "")
            .replace("{id}", id)
            .replace("{origin}", origin)
            .replace("{domain}", config.domain.orEmpty())
            .replace("{slug}", slug)
        val loaded = try {
            load(config, url, "ChapterApi", page = 1, baseUrl = base)
        } catch (t: Throwable) {
            return emptyList<ChapterItem>() to ""
        }
        val root = runCatching { gson.fromJson(loaded.body, JsonElement::class.java) }.getOrNull()
            ?: return emptyList<ChapterItem>() to ""
        val list = ImagePayloadDecoder.readJsonPath(root, api.items ?: "$.data.chapters")
        if (list == null || !list.isJsonArray) return emptyList<ChapterItem>() to ""

        val chapters = list.asJsonArray.mapNotNull { element ->
            val title = ImagePayloadDecoder.readJsonPath(element, api.title ?: "$.attributes.title")
                ?.takeIf { it.isJsonPrimitive }?.asString.orEmpty()
            val chapterSlug = ImagePayloadDecoder.readJsonPath(element, api.chapterSlug ?: "$.attributes.slug")
                ?.takeIf { it.isJsonPrimitive }?.asString.orEmpty()
            val cid = ImagePayloadDecoder.readJsonPath(element, api.chapterId ?: "$.id")
                ?.takeIf { it.isJsonPrimitive }?.asString.orEmpty()
            val chapterUrl = (api.chapterUrl ?: "")
                .replace("{origin}", origin)
                .replace("{slug}", slug)
                .replace("{id}", id)
                .replace("{chapterSlug}", chapterSlug)
                .replace("{cid}", cid)
            if (chapterUrl.isBlank()) return@mapNotNull null
            ChapterItem(
                idCode = cid,
                title = title.ifBlank { "第 ${list.asJsonArray.indexOf(element) + 1} 话" },
                url = chapterUrl,
            )
        }
        val desc = ImagePayloadDecoder.readJsonPath(root, api.desc)
            ?.takeIf { it.isJsonPrimitive }?.asString.orEmpty()
        return chapters to desc
    }

    /** 章节图片来自异步接口时，直接按 ext.chapterApi.pageApi 取图。 */
    private suspend fun galleryFromApi(
        config: SiteDef,
        url: String,
        page: Int,
        api: ChapterApiDef,
    ): GalleryPage {
        val params = queryParams(url)
        val mid = params["mid"].orEmpty()
        val cid = params["cid"].orEmpty()
        if (mid.isBlank() || cid.isBlank()) {
            throw RuleException("gallery", null, "章节地址缺少 mid/cid 参数，无法请求图片接口")
        }
        val apiUrl = api.pageApi.orEmpty()
            .replace("{mid}", mid)
            .replace("{cid}", cid)
            .replace("{origin}", RuleGenerator.originOf(url))
        val loaded = try {
            load(config, apiUrl, "PageApi", page = page, baseUrl = url)
        } catch (t: Throwable) {
            if (RequestGuard.isStaleAddressError(t)) throw StaleChapterException(url = url, cause = t)
            throw t
        }
        val root = runCatching { gson.fromJson(loaded.body, JsonElement::class.java) }.getOrNull()
            ?: throw RuleException("gallery", null, "图片接口返回不是合法 JSON")
        val node = ImagePayloadDecoder.readJsonPath(root, api.pageItems ?: "$.data.info.images.images")
            ?: throw RuleException("gallery", null, "图片接口返回中没有找到图片数据")
        val payload = when {
            node.isJsonPrimitive -> node.asString
            node.isJsonArray -> node.toString()
            else -> ""
        }
        val paths = ImagePayloadDecoder.decode(api.pageDecoder, payload)
        if (paths.isEmpty()) throw RuleException("gallery", null, "图片接口没有返回任何图片")
        val imageBase = api.imageBase.orEmpty().trimEnd('/')
        val images = paths.map { path ->
            when {
                path.startsWith("http://") || path.startsWith("https://") -> path
                imageBase.isBlank() -> Placeholders.absoluteUrl(path, url)
                path.startsWith("/") -> imageBase + path
                else -> "$imageBase/$path"
            }
        }
        return GalleryPage(url = url, images = images)
    }

    private fun queryParams(url: String): Map<String, String> {
        val raw = runCatching { java.net.URI(url).rawQuery }.getOrNull().orEmpty()
        if (raw.isBlank()) return emptyMap()
        return raw.split('&').mapNotNull { pair ->
            val at = pair.indexOf('=')
            if (at <= 0) return@mapNotNull null
            val key = java.net.URLDecoder.decode(pair.substring(0, at), "UTF-8")
            val value = java.net.URLDecoder.decode(pair.substring(at + 1), "UTF-8")
            key to value
        }.toMap()
    }

    /**
     * 章节图片。支持三种章内翻页方式（可组合，优先级从高到低）：
     * 1) chapterPageUrl：页码模板（dm5 的 `-p{page}` 等）；
     * 2) nextPage：页面里的「下一页」链接；
     * 3) 无翻页声明：只取当前页。
     * totalPages 用于提前确定终点；模板站点缺省时也可靠 404/空页/重复页自然结束。
     */
    suspend fun gallery(
        url: String,
        page: Int = 1,
        pageIndex: Int = 0,
        idCode: String = "",
        cidCode: String = "",
        /** 阅读位置（0 基）。并发抓页时优先抓它往后 5 页。 */
        focusPage: Int = 0,
        /** 页面加载期间的实时阅读位置；用于快速连翻时抢占/取消队列中远处的页。 */
        focusProvider: (() -> Int)? = null,
        onProgress: ((List<String>, Int?) -> Unit)? = null,
        /** 凭证/章节地址失效后的恢复请求：跳过旧页地址缓存，强制重新请求并解析。 */
        forceRefresh: Boolean = false,
    ): GalleryPage {
        if (url.isBlank()) throw RuleException("gallery", null, "章节地址为空")
        val config = parsed.resolve(pageIndex)
        val api = config.ext?.chapterApi
        if (api?.pageApi != null) {
            return galleryFromApi(config, url, page, api).also { onProgress?.invoke(it.images, null) }
        }
        // 回调需要回到调用方线程（阅读器在 Main 上更新 Compose 状态）
        val callbackContext = currentCoroutineContext()
        val rule = config.galleryRule ?: throw RuleException("gallery", null, "该源没有 galleryRule")
        val template = chapterTemplate(rule, url)
        println(
            "[gallery] start url=$url template=${template?.take(100)} totalPagesRule=${rule.totalPages != null} " +
                "nextPage=${rule.nextPage != null}",
        )
        val images = mutableListOf<String>()
        val seenImages = HashSet<String>()
        val visitedPages = HashSet<String>()
        val pageResults = sortedMapOf<Int, List<String>>()
        val notFoundPages = sortedSetOf<Int>()
        val stats = FetchStats()
        var currentUrl = url
        var pageNo = 0
        var total: Int? = null
        var warning: String? = null
        var reason = "unknown"

        // 第 1 页命中增量缓存：直接出首屏，并带着已知总页数进入并发抓取
        val store = pageStore
        if (store != null && template != null && !forceRefresh) {
            val first = runCatching { store.load(url, 1) }.getOrNull()
            if (first != null && first.images.isNotEmpty() && (first.totalPages ?: 0) > 1) {
                first.images.forEach { if (seenImages.add(it)) images.add(it) }
                pageResults[1] = first.images
                stats.cacheHits++
                total = first.totalPages
                onProgress?.invoke(images.toList(), total)
                println("[gallery] page1-cache n=${images.size} total=$total")
                return galleryPagesParallel(
                    config, rule, url, total!!, page, idCode, cidCode,
                    images, seenImages, onProgress, callbackContext, focusPage, focusProvider, pageStore,
                    pageResults, stats, forceRefresh,
                )
            }
        }

        while (true) {
            pageNo++
            if (pageNo > MAX_GALLERY_PAGES) {
                warning = "章节超过 $MAX_GALLERY_PAGES 页，已停止翻页"
                reason = "max-pages"
                break
            }
            if (!visitedPages.add(normalizePageKey(currentUrl))) {
                reason = "visited-loop"
                break
            }

            val pageStartedAt = System.nanoTime()
            val fetchStartedAt = System.nanoTime()
            stats.networkRequests++
            val loaded = try {
                load(
                    config, currentUrl, "Gallery", page = page,
                    idCode = idCode, cidCode = cidCode, baseUrl = currentUrl,
                )
            } catch (t: Throwable) {
                if (pageNo == 1) {
                    if (RequestGuard.isStaleAddressError(t)) {
                        throw StaleChapterException(url = currentUrl, cause = t)
                    }
                    throw t
                }
                val message = t.message.orEmpty()
                // 末页之后通常 404/410，这是正常的「没有更多」
                val notFound = message.contains("HTTP 404") || message.contains("HTTP 410")
                if (notFound) {
                    notFoundPages.add(pageNo)
                } else {
                    warning = "第 $pageNo 页加载失败（${message.ifBlank { "网络错误" }}），已保留前 ${pageNo - 1} 页"
                }
                reason = if (notFound) "http-404" else "page-error"
                break
            }

            val fetchMs = (System.nanoTime() - fetchStartedAt) / 1_000_000
            val parseStartedAt = System.nanoTime()
            var parsedLoaded = loaded
            var ctx = buildContext(parsedLoaded, config, parsedLoaded.finalUrl)
            var pageImages = extractGalleryImages(
                config, rule, ctx, parsedLoaded.finalUrl, page, idCode, cidCode,
            )
            // 阅读页首屏由 JS 注入、静态 HTML 里没有图片时，用内置浏览器渲染同一页再解析一次。
            if (pageImages.isEmpty() && pageNo == 1 && !parsedLoaded.rendered && renderer != null) {
                val retried = runCatching {
                    load(
                        config, currentUrl, "Gallery", page = page,
                        idCode = idCode, cidCode = cidCode, baseUrl = currentUrl,
                        forceRender = true,
                    )
                }.getOrNull()
                if (retried != null && retried.body.isNotBlank()) {
                    parsedLoaded = retried
                    ctx = buildContext(retried, config, retried.finalUrl)
                    pageImages = extractGalleryImages(
                        config, rule, ctx, retried.finalUrl, page, idCode, cidCode,
                    )
                }
            }
            // 图集类站点：一页里只放首图，站点另有「图片总数」。按首图地址规律直接展开整组，
            // 常见于把 1.webp…N.webp 摆在同目录、却不给全部链接的站点。
            val sequence = rule.imageSequence
            if (pageNo == 1 && sequence != null && pageImages.isNotEmpty()) {
                val seqTotal = sequence.totalCount
                    ?: sequence.total?.let { parseImageCount(extractField(it, ctx)) }
                val firstImage = pageImages.first()
                val seqRegex = sequence.regex
                val seqReplacement = sequence.replacement
                if (seqTotal != null && seqTotal > 0 &&
                    !seqRegex.isNullOrBlank() && !seqReplacement.isNullOrBlank()
                ) {
                    val start = sequence.start ?: 1
                    val expanded = (start..seqTotal).mapNotNull { n ->
                        val replacement = Placeholders.resolve(
                            seqReplacement,
                            page = n,
                            idCode = idCode,
                            cidCode = cidCode,
                            domain = config.domain.orEmpty(),
                        ).url
                        runCatching { Regex(seqRegex).replace(firstImage, replacement) }
                            .getOrNull()?.takeIf { it.isNotBlank() }
                    }.distinct().take(MAX_GALLERY_IMAGES)
                    if (expanded.size > 1) {
                        println("[gallery] sequence total=$seqTotal got=${expanded.size} base=$firstImage")
                        onProgress?.invoke(expanded, expanded.size)
                        return GalleryPage(
                            url = url,
                            images = expanded,
                            totalPages = expanded.size,
                            pageResults = mapOf(1 to expanded),
                        )
                    }
                }
            }
            if (pageNo == 1 && rule.totalPages != null) {
                total = parsePageTotal(extractField(rule.totalPages, ctx))
            }
            val parseMs = (System.nanoTime() - parseStartedAt) / 1_000_000
            // 增量落缓存：每一页解析成功就落盘，即使整话最终失败，已解析页下次也能复用
            if (pageImages.isNotEmpty()) {
                pageResults[pageNo] = pageImages
                store?.let { runCatching { it.save(url, pageNo, pageImages, if (pageNo == 1) total else null) } }
            }

            var added = 0
            for (image in pageImages) {
                if (seenImages.add(image)) {
                    images.add(image)
                    added++
                    println("[gallery] page=$pageNo image=$image")
                } else {
                    println("[gallery] page=$pageNo duplicate=$image")
                }
            }
            println(
                "[gallery] page=$pageNo total=$total got=${pageImages.size} added=$added " +
                    "ms=${(System.nanoTime() - pageStartedAt) / 1_000_000} " +
                    "fetchMs=$fetchMs parseMs=$parseMs html=${parsedLoaded.body.length}B ${timingText(parsedLoaded.timing)}",
            )
            if (added > 0) onProgress?.invoke(images.toList(), total)
            if (pageNo > 1 && pageImages.isEmpty()) {
                if (total != null && pageNo < total) {
                    warning = "第 $pageNo 页没有解析到图片，已保留前 ${pageNo - 1} 页"
                }
                reason = "empty-page"
                break
            }
            if (pageNo > 1 && added == 0) {
                if (total != null && pageNo < total) {
                    warning = "第 $pageNo 页与上一页重复，后续页已跳过"
                }
                reason = "duplicate-page"
                break
            }
            if (images.size >= MAX_GALLERY_IMAGES) {
                warning = "图片超过 $MAX_GALLERY_IMAGES 张，已停止翻页"
                reason = "max-images"
                break
            }
            if (total != null && pageNo >= total) {
                reason = "total-reached"
                break
            }

            // 模板 + 已知总页数：第 1 页拿到后其余页可并发抓取，首屏不必逐页串行等待
            if (pageNo == 1 && chapterTemplate(rule, url) != null && total != null && total > 1) {
                return galleryPagesParallel(
                    config, rule, url, total, page, idCode, cidCode,
                    images, seenImages, onProgress, callbackContext, focusPage, focusProvider, pageStore,
                    pageResults, stats, forceRefresh,
                )
            }

            // 模板始终以章节原始地址为基准，避免把第 2 页的地址再套一次模板
            val nextUrl = nextGalleryUrl(
                config, rule, ctx, loaded.finalUrl, url, pageNo + 1, idCode, cidCode,
            )
            if (nextUrl == null) {
                reason = "no-next"
                break
            }
            println("[gallery] next=$nextUrl")
            if (normalizePageKey(nextUrl) == normalizePageKey(currentUrl)) {
                reason = "next-same"
                break
            }
            currentUrl = nextUrl
        }

        if (images.size <= 1 && total != null && total > 1 && warning == null) {
            warning = "仅解析到 1 页（站点显示共 $total 页），可重试"
        }
        // 串行翻页（无模板）无法按页跳抓：不提供「缺失页」清单，交给 warning + 整章重试，
        // 避免按钮承诺只补缺页、实际却要重新走一遍 DOM 翻页。
        println(
            "[gallery] finish pages=${images.size} lastPage=$pageNo total=$total reason=$reason " +
                "network=${stats.networkRequests} cacheHits=${stats.cacheHits} " +
                "failed= warning=${warning.orEmpty()}",
        )
        return GalleryPage(
            url = currentUrl,
            images = images,
            warning = warning,
            totalPages = total,
            pageResults = pageResults,
            failedPages = emptyList(),
            networkRequests = stats.networkRequests,
            cacheHits = stats.cacheHits,
        )
    }

    /** 一次 gallery 会话的请求计数：用于「只补缺失页」的验收口径。 */
    private class FetchStats(var networkRequests: Int = 0, var cacheHits: Int = 0)

    /**
     * 第 1 页已确定总页数且使用页码模板时，2..total 页并发抓取。
     * - 并发按总页数自适应（[galleryConcurrency]），每页带抖动，单 host 由 Semaphore 限流；
     * - 抓取顺序按阅读位置优先（当前位置后 5 页 → 末页 → 其余），末页提前拿到便于章尾判定；
     * - 某页完成且「页序连续前缀」齐了就立刻回调，阅读器不用等整话；
     * - 单页结果可增量落缓存，整话失败也能复用已解析页。
     */
    private suspend fun galleryPagesParallel(
        config: SiteDef,
        rule: GalleryRule,
        chapterUrl: String,
        total: Int,
        page: Int,
        idCode: String,
        cidCode: String,
        images: MutableList<String>,
        seenImages: MutableSet<String>,
        onProgress: ((List<String>, Int?) -> Unit)?,
        callbackContext: kotlin.coroutines.CoroutineContext,
        focusPage: Int,
        focusProvider: (() -> Int)?,
        store: GalleryPageStore?,
        pageResults: MutableMap<Int, List<String>>,
        stats: FetchStats,
        forceRefresh: Boolean = false,
    ): GalleryPage = coroutineScope {
        val results = java.util.concurrent.ConcurrentHashMap<Int, List<String>>()
        val failures = java.util.concurrent.ConcurrentHashMap<Int, String>()
        val emitLock = Mutex()
        var nextEmit = 2
        var stopAt = total + 1

        // 只有 2..k 全部就绪才推进到 k+1，保证阅读器拿到的顺序与站点页序一致
        suspend fun flushProgress() {
            emitLock.withLock {
                var changed = false
                while (nextEmit <= total && nextEmit < stopAt) {
                    if (failures.containsKey(nextEmit)) {
                        stopAt = minOf(stopAt, nextEmit)
                        break
                    }
                    val list = results[nextEmit] ?: break
                    var added = 0
                    for (image in list) {
                        if (seenImages.add(image)) {
                            images.add(image)
                            added++
                        }
                    }
                    if (added == 0) {
                        stopAt = minOf(stopAt, nextEmit)
                        break
                    }
                    nextEmit++
                    changed = true
                }
                if (changed && onProgress != null) {
                    val snapshot = images.toList()
                    withContext(callbackContext) { onProgress(snapshot, total) }
                }
            }
        }

        // 按 host 自适应的优先队列调度：队列有界、同页单飞、连翻时抢占远处待抓页
        val host = runCatching { java.net.URI(chapterUrl).host }.getOrNull() ?: "unknown"
        val scheduler = PageFetchScheduler(
            host = host,
            scope = this,
            total = total,
            focusProvider = focusProvider,
        )
        for (pageNo in galleryOrder(total, focusPage)) {
            val cached = if (forceRefresh) null else store?.let { runCatching { it.load(chapterUrl, pageNo) }.getOrNull() }
            if (cached != null && cached.images.isNotEmpty()) {
                results[pageNo] = cached.images
                pageResults[pageNo] = cached.images
                stats.cacheHits++
                println("[gallery] page=$pageNo cached=1 n=${cached.images.size} total=$total")
                flushProgress()
                continue
            }
            scheduler.submit(pageNo) {
                // 抖动：避免多个请求同一时刻打到同一 host
                delay(Random.nextLong(20, 110))
                val pageUrl = pageUrlFromTemplate(
                    config, rule, chapterUrl, pageNo, idCode, cidCode,
                ) ?: run {
                    failures[pageNo] = "模板为空"
                    flushProgress()
                    return@submit true
                }
                val startedAt = System.nanoTime()
                stats.networkRequests++
                val fetchStartedAt = System.nanoTime()
                var success = true
                try {
                    val loaded = load(
                        config, pageUrl, "Gallery", page = page,
                        idCode = idCode, cidCode = cidCode, baseUrl = pageUrl,
                    )
                    val fetchMs = (System.nanoTime() - fetchStartedAt) / 1_000_000
                    val parseStartedAt = System.nanoTime()
                    val ctx = buildContext(loaded, config, loaded.finalUrl)
                    val list = extractGalleryImages(
                        config, rule, ctx, loaded.finalUrl, page, idCode, cidCode,
                    )
                    val parseMs = (System.nanoTime() - parseStartedAt) / 1_000_000
                    println(
                        "[gallery] page=$pageNo total=$total got=${list.size} " +
                            "ms=${(System.nanoTime() - startedAt) / 1_000_000} " +
                            "fetchMs=$fetchMs parseMs=$parseMs html=${loaded.body.length}B " +
                            "${timingText(loaded.timing)}",
                    )
                    if (store != null && list.isNotEmpty()) {
                        runCatching { store.save(chapterUrl, pageNo, list, null) }
                    }
                    results[pageNo] = list
                    if (list.isNotEmpty()) pageResults[pageNo] = list
                } catch (c: kotlinx.coroutines.CancellationException) {
                    throw c
                } catch (t: Throwable) {
                    val message = t.message.orEmpty()
                    failures[pageNo] = message
                    // 404/410 是「章节到头」的正常结束，不算触发回落的失败
                    success = message.contains("HTTP 404") || message.contains("HTTP 410")
                    println("[gallery] page=$pageNo failed $message total=$total")
                }
                flushProgress()
                success
            }
        }
        scheduler.join()
        val snap = scheduler.snapshot()
        println(
            "[sched] host=${snap.host} limit=${snap.limit} queue=${snap.queued} running=${snap.running} " +
                "deferred=${snap.deferred} cancelled=${snap.cancelled} dup=${snap.duplicates} " +
                "avgMs=${snap.avgMs} fallbacks=${snap.fallbacks} cooldown=${snap.cooldownLeftMs}ms " +
                "cacheHits=${stats.cacheHits} completed=${snap.completed}",
        )

        flushProgress()
        val stoppedAt = stopAt
        // 404/410 视为章节到头：把总页数收敛到它前面，避免把「不存在」的页当成可重试的缺失页
        val notFoundPages = failures.filterValues {
            it.contains("HTTP 404") || it.contains("HTTP 410")
        }.keys
        val notFoundMin = notFoundPages.minOrNull()
        val effectiveTotal = if (notFoundMin != null && notFoundMin in 2..total) notFoundMin - 1 else total
        val failedPages = (1..effectiveTotal).filter { p ->
            p !in notFoundPages && pageResults[p].isNullOrEmpty()
        }
        val firstFailed = failedPages.firstOrNull()
        val warning = if (firstFailed != null) {
            val message = failures[firstFailed].orEmpty()
            "第 $firstFailed 页加载失败（${message.ifBlank { "网络错误" }}），已保留前 ${firstFailed - 1} 页"
        } else {
            null
        }
        println(
            "[gallery] finish pages=${images.size} total=$total effective=$effectiveTotal " +
                "reason=${if (stoppedAt <= total) "parallel-stop@$stoppedAt" else "total-reached"} " +
                "network=${stats.networkRequests} cacheHits=${stats.cacheHits} " +
                "failed=${failedPages.joinToString(",")} warning=${warning.orEmpty()}",
        )
        GalleryPage(
            url = chapterUrl,
            images = images,
            warning = warning,
            totalPages = effectiveTotal,
            pageResults = pageResults.toSortedMap(),
            failedPages = failedPages,
            networkRequests = stats.networkRequests,
            cacheHits = stats.cacheHits,
        )
    }

    /** 初始提交顺序：当前位置后 5 页 → 末页 → 其余页（升序）；实际顺序由调度器优先队列决定。 */
    private fun galleryOrder(total: Int, focusPage: Int): List<Int> {
        if (total < 2) return emptyList()
        val order = LinkedHashSet<Int>()
        val focusStart = (focusPage + 1).coerceIn(2, total)
        for (n in focusStart until focusStart + 5) {
            if (n in 2..total) order.add(n)
        }
        order.add(total)
        for (n in 2..total) order.add(n)
        return order.toList()
    }

    /** 取单页图片；secondLevelPageUrl 表示图片在二级页里。 */
    private suspend fun extractGalleryImages(
        config: SiteDef,
        rule: GalleryRule,
        ctx: EvalContext,
        base: String,
        page: Int,
        idCode: String,
        cidCode: String,
    ): List<String> {
        val images = mutableListOf<String>()
        rule.scriptImages?.variable?.trim()?.takeIf { it.isNotEmpty() }?.let { variable ->
            val html = ctx.document?.outerHtml().orEmpty()
            images.addAll(extractScriptImageUrls(html, variable, base))
        }
        if (rule.item != null && rule.image != null) {
            for (node in SelectorEngine.extractAll(rule.item, ctx)) {
                var imageCtx = itemContext(ctx, node)
                var imageBase = base
                if (rule.secondLevelPageUrl != null) {
                    val link = Placeholders.absoluteUrl(
                        extractField(rule.secondLevelPageUrl, imageCtx), base,
                    )
                    if (link.isNotBlank()) {
                        val second = load(
                            config, link, "GallerySecondLevel", page = page,
                            idCode = idCode, cidCode = cidCode, baseUrl = base,
                        )
                        imageCtx = buildContext(second, config, link)
                        imageBase = second.finalUrl
                    }
                }
                val raw = extractField(rule.image, imageCtx)
                val image = normalizeImageUrl(raw, imageBase)
                if (image.isNotBlank()) images.add(image)
            }
        } else if (rule.image != null) {
            val raw = extractField(rule.image, ctx)
            val image = normalizeImageUrl(raw, base)
            if (image.isNotBlank()) images.add(image)
        }
        return images
    }

    /**
     * 提取 `var chapterImages = ["https:\/\/...jpg", ...]` 这类 JS 字符串数组。
     * 只接受 http(s)、协议相对、/ 或相对图片路径，避免把脚本里的普通文本当图片。
     */
    private fun extractScriptImageUrls(html: String, variable: String, base: String): List<String> {
        val pattern = Regex(
            "(?s)(?:var|let|const)?\\s*${Regex.escape(variable)}\\s*=\\s*\\[(.*?)]",
            RegexOption.IGNORE_CASE,
        )
        val body = pattern.find(html)?.groupValues?.getOrNull(1) ?: return emptyList()
        val out = mutableListOf<String>()
        Regex("\"((?:\\\\.|[^\"\\\\])*)\"|'((?:\\\\.|[^'\\\\])*)'").findAll(body).forEach { match ->
            val raw = (match.groupValues[1].ifEmpty { match.groupValues[2] })
                .replace("\\/", "/")
                .replace("\\u002F", "/", ignoreCase = true)
                .replace("\\u003A", ":", ignoreCase = true)
                .replace("\\\\", "\\")
            if (raw.isBlank() || raw.startsWith("data:")) return@forEach
            val normalized = normalizeImageUrl(raw, base)
            if (normalized.isNotBlank()) out.add(normalized)
        }
        return out
    }

    /** 计算章内下一页地址；模板优先于「下一页」链接。 */
    private fun nextGalleryUrl(
        config: SiteDef,
        rule: GalleryRule,
        ctx: EvalContext,
        base: String,
        chapterUrl: String,
        nextPageNo: Int,
        idCode: String,
        cidCode: String,
    ): String? {
        val template = chapterTemplate(rule, chapterUrl)?.trim().orEmpty()
        if (template.isNotEmpty()) {
            val expanded = template
                .replace("{chapterUrl}", chapterUrl)
                .replace("{chapterSlug}", chapterSlug(chapterUrl))
            val resolved = Placeholders.resolve(
                expanded,
                page = nextPageNo,
                idCode = idCode,
                cidCode = cidCode,
                domain = config.domain.orEmpty(),
                baseUrl = chapterUrl,
            ).url
            return Placeholders.absoluteUrl(resolved, chapterUrl).takeIf { it.isNotBlank() }
        }
        val nextRule = rule.nextPage ?: return null
        return Placeholders.absoluteUrl(extractField(nextRule, ctx), base).takeIf { it.isNotBlank() }
    }

    /** 仅展开 chapterPageUrl 模板（并发抓页时不依赖当前页 DOM）。 */
    private fun pageUrlFromTemplate(
        config: SiteDef,
        rule: GalleryRule,
        chapterUrl: String,
        nextPageNo: Int,
        idCode: String,
        cidCode: String,
    ): String? {
        val template = chapterTemplate(rule, chapterUrl)?.trim().orEmpty()
        if (template.isEmpty()) return null
        val slug = chapterSlug(chapterUrl)
        val expanded = template
            .replace("{chapterUrl}", chapterUrl)
            .replace("{chapterSlugBase}", slug.substringBeforeLast('.'))
            .replace("{chapterSlug}", slug)
        val resolved = Placeholders.resolve(
            expanded,
            page = nextPageNo,
            idCode = idCode,
            cidCode = cidCode,
            domain = config.domain.orEmpty(),
            baseUrl = chapterUrl,
        ).url
        return Placeholders.absoluteUrl(resolved, chapterUrl).takeIf { it.isNotBlank() }
    }

    /** 选择章内分页模板：先按 `chapterPageUrls[].match` 正则匹配章节 URL，再退到无 match 的兜底模板。 */
    private fun chapterTemplate(rule: GalleryRule, chapterUrl: String): String? {
        val list = rule.chapterPageUrls
        if (!list.isNullOrEmpty()) {
            val hit = list.firstOrNull { t ->
                val m = t.match
                !m.isNullOrBlank() && runCatching { Regex(m).containsMatchIn(chapterUrl) }.getOrDefault(false)
            } ?: list.firstOrNull { it.match.isNullOrBlank() }
            if (hit != null) return hit.url
        }
        return rule.chapterPageUrl
    }

    private fun chapterSlug(url: String): String {
        val path = runCatching { java.net.URI(url).path }.getOrNull().orEmpty()
        return path.trimEnd('/').substringAfterLast('/')
    }

    /** 从 "1/27"、"共 27 页" 里取总页数。 */
    private fun parsePageTotal(text: String): Int? {
        val value = text.trim()
        if (value.isEmpty()) return null
        val tail = if (value.contains('/')) value.substringAfterLast('/') else value
        return Regex("\\d+").find(tail)?.value?.toIntOrNull()?.takeIf { it in 1..MAX_GALLERY_PAGES }
    }

    /** 图集总张数：允许超过「章内页数」上限（200），但不超过图片总数上限。 */
    private fun parseImageCount(text: String): Int? {
        if (text.isBlank()) return null
        return Regex("\\d+").find(text)?.value?.toIntOrNull()?.takeIf { it in 1..MAX_GALLERY_IMAGES }
    }

    private fun normalizePageKey(url: String): String = url.trim().trimEnd('/').lowercase()

    /** 把分段网络耗时压成一行，便于 logcat 统计。 */
    private fun timingText(timing: FetchTiming?): String {
        if (timing == null) return "net=n/a"
        return "dns=${timing.dnsMs ?: "hit"} connect=${timing.connectMs ?: "reuse"} " +
            "tls=${timing.tlsMs ?: "reuse"} ttfb=${timing.ttfbMs}ms total=${timing.totalMs}ms " +
            "reuse=${if (timing.reused) 1 else 0} proto=${timing.protocol}"
    }

    // ---------------- 内部实现 ----------------

    private suspend fun runList(
        config: SiteDef,
        rule: ListRule,
        template: String,
        page: Int,
        pageIndex: Int,
        keyword: String?,
        tag: String = if (keyword != null) "Search" else "Index",
        baseUrl: String = "",
        extra: Map<String, String> = emptyMap(),
    ): ListPage {
        var loaded = try {
            load(
                config, template,
                tag,
                page = page,
                keyword = keyword ?: "",
                baseUrl = baseUrl.ifBlank { template },
                extra = extra,
            )
        } catch (t: RuleException) {
            // 静态分页站点翻过最后一页通常返回 404/410，这是「没有更多」而不是加载失败；
            // 首页的 404 仍然按错误抛出，避免掩盖规则问题。
            val message = t.message.orEmpty()
            val notFound = message.contains("HTTP 404") || message.contains("HTTP 410")
            if (page > 1 && notFound) {
                return ListPage(url = Placeholders.resolve(template, page = page, baseUrl = baseUrl.ifBlank { template }).url, page = page)
            }
            throw t
        }
        var base = loaded.finalUrl
        var ctx = buildContext(loaded, config, base)

        if (rule.text != null) {
            val text = extractField(rule.text, ctx)
            ctx = reparse(text, ctx)
        }

        val itemRule = rule.item ?: return ListPage(url = base, page = page)
        var items = parseListItems(rule, ctx, config, base)

        // 静态 HTML 解析为空、且不是规则明确要求渲染的页面：用内置浏览器再跑一次。
        // 覆盖「首屏由 JS 注入 / 挑战页刚刚通过」的站点，避免用户必须手写 jsNeededIndex。
        // 已渲染但仍为空时只在首页重试：部分单页应用冷启动时入口 JS 可能还没下载完，
        // WebView 已到截止时间却只拿到空壳 DOM；第二次渲染命中缓存即可拿到条目。
        val retryEmptyRender = items.isEmpty() && renderer != null && (!loaded.rendered || page <= 1)
        if (retryEmptyRender) {
            val retried = runCatching {
                load(
                    config, template, tag,
                    page = page,
                    keyword = keyword ?: "",
                    baseUrl = baseUrl.ifBlank { template },
                    forceRender = true,
                    extra = extra,
                )
            }.getOrNull()
            if (retried != null && retried.body.isNotBlank()) {
                loaded = retried
                base = retried.finalUrl
                ctx = buildContext(retried, config, base)
                if (rule.text != null) {
                    ctx = reparse(extractField(rule.text, ctx), ctx)
                }
                items = parseListItems(rule, ctx, config, base)
            }
        }
        println("[list] page=$page url=$base got=${items.size} rendered=${loaded.rendered}")
        return ListPage(url = base, page = page, items = items)
    }

    private fun parseListItems(
        rule: ListRule,
        ctx: EvalContext,
        config: SiteDef,
        base: String,
    ): List<ListItem> {
        val itemRule = rule.item ?: return emptyList()
        return SelectorEngine.extractAll(itemRule, ctx).take(500).mapNotNull { node ->
            val itemCtx = itemContext(ctx, node)
            val idCode = extractField(rule.idCode, itemCtx)
            var url = extractField(rule.url ?: rule.link, itemCtx)
            if (url.isBlank() && idCode.isNotBlank() && !config.detailUrl.isNullOrBlank()) {
                url = Placeholders.resolve(
                    config.detailUrl,
                    idCode = idCode,
                    domain = config.domain.orEmpty(),
                ).url
            }
            val title = extractField(rule.title ?: rule.name, itemCtx)
            val cover = Placeholders.absoluteUrl(extractField(rule.cover ?: rule.thumbnail, itemCtx), base)
            val absoluteUrl = Placeholders.absoluteUrl(url, base)
            if (title.isBlank() && absoluteUrl.isBlank()) return@mapNotNull null
            ListItem(
                idCode = idCode,
                title = title,
                cover = cover,
                url = absoluteUrl,
                author = extractField(rule.author, itemCtx),
                category = extractField(rule.category, itemCtx),
                rating = extractField(rule.rating, itemCtx),
                published = extractField(rule.published, itemCtx),
            )
        }
    }

    private fun extractChapters(rule: ChapterRule?, ctx: EvalContext, base: String): List<ChapterItem> {
        val itemDef = rule?.item ?: return emptyList()
        val chapters = mutableListOf<ChapterItem>()
        for (node in SelectorEngine.extractAll(itemDef, ctx)) {
            val itemCtx = itemContext(ctx, node)
            val chapterUrl = Placeholders.absoluteUrl(
                extractField(rule.url ?: rule.link, itemCtx),
                base,
            )
            if (chapterUrl.isBlank()) continue
            val chapterTitle = extractField(rule.title ?: rule.name, itemCtx)
            val idCode = extractField(rule.idCode, itemCtx)
            val datetime = extractField(rule.datetime, itemCtx)
            chapters.add(
                ChapterItem(
                    idCode = idCode,
                    title = chapterTitle.ifBlank { "第 ${chapters.size + 1} 话" },
                    url = chapterUrl,
                    datetime = datetime,
                ),
            )
        }
        return chapters
    }

    private fun extractField(def: SelectorDef?, ctx: EvalContext): String {
        if (def == null) return ""
        return try {
            SelectorEngine.extract(def, ctx).trim()
        } catch (t: RuleException) {
            throw t
        } catch (t: Throwable) {
            ""
        }
    }

    private fun normalizeImageUrl(raw: String, base: String): String {
        var value = raw.trim()
        if (value.startsWith("web:", ignoreCase = true)) value = value.substring(4)
        return Placeholders.absoluteUrl(value, base)
    }

    private fun itemContext(ctx: EvalContext, node: NodeRef): EvalContext = when (node) {
        is NodeRef.Html -> ctx.copy(scope = node.element, jsonScope = null)
        is NodeRef.Json -> ctx.copy(document = null, scope = null, jsonScope = node.value)
    }

    private fun buildContext(response: FetchResponse, site: SiteDef, pageUrl: String): EvalContext {
        val text = response.body
        val looksJson = response.contentType?.contains("json", ignoreCase = true) == true ||
            text.trimStart().startsWith("{") || text.trimStart().startsWith("[")
        if (looksJson) {
            try {
                val data = gson.fromJson(text, Any::class.java)
                return EvalContext(rootJson = data, jsonScope = data, site = site, pageUrl = pageUrl)
            } catch (t: Throwable) {
                // 当作 HTML 处理
            }
        }
        val document = Jsoup.parse(text, pageUrl)
        return EvalContext(document = document, site = site, pageUrl = pageUrl)
    }

    private fun reparse(text: String, ctx: EvalContext): EvalContext {
        val trimmed = text.trim()
        if (trimmed.startsWith("{") || trimmed.startsWith("[")) {
            return try {
                val data = gson.fromJson(trimmed, Any::class.java)
                ctx.copy(document = null, rootJson = data, jsonScope = data, scope = null)
            } catch (t: Throwable) {
                ctx.copy(document = Jsoup.parse(trimmed), scope = null)
            }
        }
        return ctx.copy(document = Jsoup.parse(trimmed), scope = null)
    }

    private fun flagsOf(site: SiteDef): Set<String> {
        val out = mutableSetOf<String>()
        val flags = site.flags ?: return out
        mergeFlags(flags, out)
        return out
    }

    private fun mergeFlags(element: JsonElement, out: MutableSet<String>) {
        when {
            element.isJsonNull -> Unit
            element.isJsonArray -> element.asJsonArray.forEach { if (it.isJsonPrimitive) out.add(it.asString) }
            element.isJsonObject -> element.asJsonObject.entrySet().forEach { (key, value) ->
                val enabled = runCatching { value.asBoolean }.getOrDefault(false)
                if (enabled) out.add(key)
            }
            element.isJsonPrimitive -> out.add(element.asString)
        }
    }

    private fun headersOf(site: SiteDef, ruleHeaders: Map<String, String>?): Map<String, String> {
        val headers = LinkedHashMap<String, String>()
        site.headers?.forEach { (k, v) -> headers[k] = v }
        ruleHeaders?.forEach { (k, v) -> headers[k] = v }
        // 规则里写死的 Cookie 是部分站点识别客户端的一部分，
        // 不能被 CookieJar 里的会话 Cookie 整段覆盖，否则站点会退回「只给 JS 空壳页」。
        val declaredCookie = headers.entries.firstOrNull { it.key.equals("cookie", true) }?.value
        headers.keys.removeAll { it.equals("cookie", true) }
        RequestGuard.mergeCookieHeaders(declaredCookie, cookie)?.let { headers["cookie"] = it }
        // 人工验证得到的 UA 必须与通过挑战的浏览器一致；规则 UA 与它冲突时以会话为准。
        sessionHeaders.forEach { (key, value) ->
            if (value.isNotBlank()) {
                headers.keys.removeAll { it.equals(key, true) }
                headers[key] = value
            }
        }
        return headers
    }

    /**
     * 按页面类型取该规则自己的 headers（覆盖站点级）。
     *
     * 有站点对 PC 版和阅读页要求不同 UA（例如列表必须桌面 UA 才返回 HTML，
     * 阅读页图片只有手机 UA 才注入 DOM）。规则级 headers 之前被忽略，这里补上。
     */
    /**
     * 渲染完成判定用的目标选择器：页面里真正出现列表项/章节项才算渲染完成。
     * 只传标准 CSS（Jsoup 的 `:contains` / `:eq` 等扩展在 WebView 里会报错）。
     */
    private fun waitSelectorFor(site: SiteDef, tag: String): String? {
        val selector = when (tag) {
            "Detail", "DetailPhotoAlbum" -> site.detailRule?.chapterRule?.item?.selector
            "List", "Latest" -> site.indexRule?.item?.selector
            "Search" -> site.searchRule?.item?.selector ?: site.indexRule?.item?.selector
            "Category" -> site.category?.rule?.item?.selector
            "CategoryList" -> site.category?.listRule?.item?.selector
                ?: site.indexRule?.item?.selector
            // 阅读页不能用 item 选择器当等待条件：图片节点通常一开始就在 DOM 里，
            // 但 src 还是占位符/懒加载。等选择器命中会提前收工，反而拿不到解密后的图片。
            else -> null
        }?.trim()
        if (selector.isNullOrEmpty() || selector == "this") return null
        if (listOf(":contains(", ":eq(", ":gt(", ":lt(", ":has(").any { selector.contains(it) }) {
            return null
        }
        return selector
    }

    private fun headersForTag(site: SiteDef, tag: String): Map<String, String>? = when (tag) {
        "List", "Latest" -> site.indexRule?.headers
        "Search" -> site.searchRule?.headers
        "SearchPrepare" -> site.searchPrepare?.headers
        "Category" -> site.category?.rule?.headers
        "CategoryList" -> site.category?.listRule?.headers ?: site.indexRule?.headers
        "Detail", "DetailPhotoAlbum" -> site.detailRule?.headers
        "Gallery" -> site.galleryRule?.headers
        else -> null
    }

    private suspend fun load(
        site: SiteDef,
        template: String,
        tag: String,
        page: Int,
        keyword: String = "",
        idCode: String = "",
        cidCode: String = "",
        baseUrl: String = "",
        /** 跳过 OkHttp，直接用 WebView 整页渲染（用于静态抓取拿不到内容的兜底）。 */
        forceRender: Boolean = false,
        /** 规则在请求前动态取得的变量（如搜索令牌），替换 `{key}`。 */
        extra: Map<String, String> = emptyMap(),
    ): FetchResponse {
        val flags = flagsOf(site)
        val resolved = Placeholders.resolve(
            template,
            page = page,
            keyword = keyword,
            idCode = idCode,
            cidCode = cidCode,
            domain = site.domain.orEmpty(),
            baseUrl = baseUrl,
            rawKeyword = false,
            extra = extra,
        )

        val needsJs = "jsNeededAll" in flags || "jsNeeded$tag" in flags
        if (needsJs || forceRender) {
            if (renderer == null) {
                throw RuleException("fetch", null, "该页面需要 WebView 渲染（jsNeeded$tag），当前版本未启用渲染兜底")
            }
            val pageHeaders = headersOf(site, headersForTag(site, tag))
            val rendered = renderPage(
                url = resolved.url,
                tag = tag,
                headers = pageHeaders,
                scrollToEnd = "scroll$tag" in flags,
                waitSelector = waitSelectorFor(site, tag),
            ) ?: throw RuleException("fetch", null, "WebView 渲染失败（页面空白）：${resolved.url}")
            if (looksLikeVerificationPage(rendered)) {
                throw VerificationRequiredException(
                    "站点要求人工验证，请在源设置中完成验证后重试",
                    url = rendered.finalUrl.ifBlank { resolved.url },
                )
            }
            return rendered
        }

        val forcePost = "postAll" in flags || "post$tag" in flags
        var url = resolved.url
        var body = resolved.body
        var bodyType = resolved.bodyType
        if (forcePost && body == null) {
            val queryIndex = url.indexOf('?')
            if (queryIndex >= 0) {
                body = url.substring(queryIndex + 1)
                bodyType = "form"
                url = url.substring(0, queryIndex)
            }
        }

        var charset: String? = null
        if ("gbkCharset$tag" in flags) charset = "gbk"
        else if ("big5Charset$tag" in flags) charset = "big5"
        if ("gbkUrlEncodingAll" in flags) url = Placeholders.encodeUrlGbk(url)

        val headers = headersOf(site, headersForTag(site, tag)).toMutableMap()
        if ("userAgentMobile" in flags && headers.keys.none { it.equals("user-agent", true) }) {
            headers["user-agent"] =
                "Mozilla/5.0 (Linux; Android 13; Pixel 7) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/122.0.0.0 Mobile Safari/537.36"
        }

        var lastError: Throwable? = null
        var cookieRetried = false
        var serverRetried = false
        val waitSelector = waitSelectorFor(site, tag)
        val attempts = mirrorAttempts(site, url)
        attempts.forEachIndexed { index, attempt ->
            val fetchRequest = FetchRequest(
                url = attempt,
                method = if (body != null) "POST" else "GET",
                headers = headers,
                body = body,
                bodyType = bodyType,
                charset = charset,
            )
            val response = try {
                fetcher.fetch(fetchRequest)
            } catch (c: kotlinx.coroutines.CancellationException) {
                throw c
            } catch (t: Throwable) {
                lastError = t
                if (index == attempts.lastIndex) throw t
                return@forEachIndexed
            }

            if (response.status < 400) {
                // 200 也可能是 Cloudflare/JS 挑战页：交给 WebView 真正跑一遍脚本再取 DOM。
                val cfChallenge = RequestGuard.isVerificationChallenge(response.status, response.headers)
                if (cfChallenge || challengeMarker(response.body) != null) {
                    val rendered = renderPage(attempt, tag, headers, "scroll$tag" in flags, waitSelector)
                    if (rendered != null && !looksLikeVerificationPage(rendered)) return rendered
                    if (cfChallenge) throw verificationRequired(response)
                }
                return response
            }
            val error = RuleException("fetch", null, "HTTP ${response.status}：${response.finalUrl}")
            lastError = error
            // 部分站点首访返回一个只做 window.location 跳转的 403 + Set-Cookie，
            // 带着刚拿到的 Cookie 原地址重试一次就能拿到正文，比整页渲染快得多。
            if (response.status == 403 && !cookieRetried && isCookieRedirect(response)) {
                cookieRetried = true
                kotlinx.coroutines.delay(200)
                val retry = runCatching { fetcher.fetch(fetchRequest) }.getOrNull()
                if (retry != null && retry.status < 400) {
                    val marker = challengeMarker(retry.body)
                    if (marker == null) return retry
                    val rendered = renderPage(attempt, tag, headers, "scroll$tag" in flags, waitSelector)
                    if (rendered != null && challengeMarker(rendered.body) == null) return rendered
                    return retry
                }
            }
            // 502/503/504 多为站点瞬时抖动：先原样重试一次，比直接开 WebView 快得多。
            // 部分详情页会间歇性返回极短的 502 响应。
            if (response.status in setOf(500, 502, 503, 504) && !serverRetried &&
                fetchRequest.method == "GET"
            ) {
                serverRetried = true
                kotlinx.coroutines.delay(400)
                val retry = runCatching { fetcher.fetch(fetchRequest) }.getOrNull()
                if (retry != null && retry.status < 400 && challengeMarker(retry.body) == null) return retry
            }
            // 403/429/5xx 通常是 WAF 挑战或站点抖动：先换镜像域名，仍失败则用浏览器整页渲染。
            val transient = response.status == 403 || response.status == 429 || response.status >= 500
            if (transient) {
                val rendered = renderPage(attempt, tag, headers, "scroll$tag" in flags, waitSelector)
                if (rendered != null && !looksLikeVerificationPage(rendered)) return rendered
            }
            if (RequestGuard.isVerificationChallenge(response.status, response.headers) &&
                index == attempts.lastIndex
            ) {
                throw verificationRequired(response)
            }
            if (!transient || index == attempts.lastIndex) throw error
        }
        throw (lastError ?: RuleException("fetch", null, "请求失败：$url"))
    }

    private fun looksLikeVerificationPage(response: FetchResponse): Boolean =
        RequestGuard.isVerificationChallenge(response.status, response.headers) ||
            challengeMarker(response.body) != null

    private fun verificationRequired(response: FetchResponse): VerificationRequiredException =
        VerificationRequiredException(
            "站点要求人工验证（HTTP ${response.status}），请在源设置中完成验证后重试",
            url = response.finalUrl,
        )

    /** 用 WebView 整页渲染一个地址；渲染失败返回 null，由调用方决定回退或报错。 */
    private suspend fun renderPage(
        url: String,
        tag: String,
        headers: Map<String, String>,
        scrollToEnd: Boolean,
        waitSelector: String? = null,
    ): FetchResponse? {
        val engineRenderer = renderer ?: return null
        return try {
            val result = if (tag == "Gallery") {
                engineRenderer.renderGalleryPage(url, headers, waitSelector)
            } else {
                engineRenderer.renderPage(url, headers, scrollToEnd, waitSelector)
            }
            if (result.html.isBlank()) return null
            FetchResponse(
                finalUrl = result.finalUrl.ifBlank { url },
                status = 200,
                body = result.html,
                contentType = "text/html",
                rendered = true,
            )
        } catch (c: kotlinx.coroutines.CancellationException) {
            throw c
        } catch (v: VerificationRequiredException) {
            throw v
        } catch (t: Throwable) {
            println("[render] fallback failed url=$url err=${t.message}")
            null
        }
    }

    /** 首访 403 + Set-Cookie + 纯 JS 跳转的页面：带 Cookie 重试一次即可通过。 */
    private fun isCookieRedirect(response: FetchResponse): Boolean {
        if (response.body.length > 3000) return false
        val body = response.body.lowercase()
        return body.contains("window.location.href") ||
            body.contains("window.location.replace") ||
            body.contains("location.replace(") ||
            body.contains("location.href =")
    }

    /** 识别 WAF/JS 挑战页；返回命中的特征，便于给出可读错误。 */
    private fun challengeMarker(body: String): String? {
        if (body.isBlank()) return null
        val head = body.take(40_000).lowercase()
        for (marker in CHALLENGE_MARKERS) {
            if (head.contains(marker)) return marker
        }
        return null
    }

    /** 主域被 WAF 拦或连接失败时的镜像尝试列表；只替换域名，路径与参数保持不变。 */
    private fun mirrorAttempts(site: SiteDef, url: String): List<String> {
        val mirrors = site.mirrors
            ?.map { it.trim() }
            ?.filter { it.isNotEmpty() }
            ?.takeIf { it.isNotEmpty() }
            ?: return listOf(url)
        val host = runCatching { java.net.URI(url).host }.getOrNull()
        if (host.isNullOrBlank()) return listOf(url)
        val domain = site.domain.orEmpty().lowercase()
        val hostLower = host.lowercase()
        val sameSite = domain.isNotBlank() && (hostLower == domain || hostLower.endsWith(".$domain"))
        if (!sameSite) return listOf(url)
        val list = mutableListOf(url)
        mirrors.forEach { mirror ->
            if (mirror.lowercase() != hostLower) list.add(url.replace("://$host", "://$mirror"))
        }
        return list
    }

    private companion object {
        /** 章内翻页上限，防止规则写错时无限请求。 */
        const val MAX_GALLERY_PAGES = 200
        const val MAX_GALLERY_IMAGES = 4000

        /**
         * 常见 WAF/JS 挑战页特征。命中后不再把拦截页当成正常 HTML 交给选择器，
         * 而是先用 WebView 跑完脚本再取 DOM。
         */
        val CHALLENGE_MARKERS = listOf(
            "just a moment",
            "cf-challenge",
            "challenge-platform",
            "checking your browser",
            "attention required",
            "enable javascript and cookies to continue",
            "verifying you are human",
            "you are unable to access",
            "cf-error-details",
            "ddos protection by",
            "cf_chl_opt",
            "请稍候…",
            "请稍候...",
            "正在进行安全验证",
            "安全检查",
        )
    }
}
