package app.mangaweave.rule

import org.jsoup.Jsoup
import java.net.URI

/**
 * 从「一个网址 + 首页 HTML」启发式生成一份可用规则。
 * 目标不是覆盖所有站点，而是让用户少填字段、马上看到预览，再手动微调。
 */
object RuleGenerator {

    data class Generated(
        val ruleJson: String,
        val site: SiteDef,
        val itemSelector: String,
        val itemCount: Int,
        val notes: List<String>,
    )

    private val ITEM_CANDIDATES = listOf(
        "article.product_pod",
        "li.book-li",
        ".manga-item",
        ".book-item",
        ".comic-item",
        ".list-item",
        "li:has(a):has(img)",
        "a:has(img)",
    )

    fun generate(indexUrl: String, html: String): Generated {
        val doc = Jsoup.parse(html, indexUrl)
        val origin = originOf(indexUrl)
        val domain = domainOf(indexUrl)
        val notes = mutableListOf<String>()

        val presetJson = SitePresets.match(domain)
        if (presetJson != null) {
            val parsed = RuleParser.parse(presetJson).resolve(0)
            val site = parsed.copy(
                domain = domain,
                indexUrl = "$origin/",
                latestUrl = "$origin/",
                searchUrl = "$origin/s/?q={keyword:}",
            )
            val selector = site.indexRule?.item?.selector.orEmpty()
            val count = runCatching { doc.select(selector).size }.getOrDefault(0)
            notes.add("命中内置站点预设「${site.name}」，使用站点专用接口规则")
            return Generated(
                ruleJson = RuleParser.siteToJson(site),
                site = site,
                itemSelector = selector,
                itemCount = count,
                notes = notes,
            )
        }

        val chosen = ITEM_CANDIDATES
            .map { it to doc.select(it) }
            .firstOrNull { (_, elements) -> elements.size >= 3 && elements.any { it.select("img").isNotEmpty() || it.select("a[href]").isNotEmpty() } }
            ?: ITEM_CANDIDATES.map { it to doc.select(it) }.firstOrNull { (_, elements) -> elements.size >= 3 }

        val isAnchorItem = chosen?.first?.startsWith("a") == true
        val itemSelector = chosen?.first ?: "a:has(img)"
        notes.add("列表项选择器：$itemSelector（识别到 ${chosen?.second?.size ?: 0} 项）")

        val itemRule = if (isAnchorItem) {
            ListRule(
                item = SelectorDef(itemSelector),
                title = SelectorDef("this", "attr,text", "title"),
                cover = SelectorDef("img", "attr", "data-src,src,data-original"),
                url = SelectorDef("this", "attr", "href"),
            )
        } else {
            ListRule(
                item = SelectorDef(itemSelector),
                title = SelectorDef("a", "attr,text", "title"),
                cover = SelectorDef("img", "attr", "data-src,src,data-original"),
                url = SelectorDef("a", "attr", "href"),
            )
        }

        // 从第一条详情链接推导 detailUrl 模板与 idCode 正则
        val firstHref = chosen?.second?.firstOrNull()?.let { el ->
            if (isAnchorItem) el.attr("href").ifBlank { el.selectFirst("a[href]")?.attr("href") }
            else el.selectFirst("a[href]")?.attr("href")
        }.orEmpty()
        var detailUrl: String? = null
        var idRule: SelectorDef? = null
        if (firstHref.isNotBlank()) {
            val digits = Regex("(\\d+)").findAll(firstHref).lastOrNull()
            if (digits != null) {
                val number = digits.value
                val templatePath = firstHref.replaceRange(digits.range, "{idCode:}")
                val template = Placeholders.absoluteUrl(templatePath, indexUrl)
                if (template.contains("{idCode:}")) {
                    detailUrl = template
                    idRule = SelectorDef("a", "attr", "href", "(\\d+)", "$1")
                    if (isAnchorItem) idRule = SelectorDef("this", "attr", "href", "(\\d+)", "$1")
                    notes.add("详情地址模板：$template")
                }
            }
        }

        val detailRule = DetailRule(
            title = SelectorDef("h1", "text"),
            cover = SelectorDef(".book-cover img, .detail-cover img, .cover img, #product_gallery img, article img, .book-cover, .cover, .detail-cover", "attr", "data-src,src"),
            author = SelectorDef(".author a, .authorname a, .book-author, .author, .authorname", "text"),
            category = SelectorDef(".tags a, .tag-small, .breadcrumb li:nth-child(3) a", "text"),
            description = SelectorDef(".description, .summary, .intro, .book-desc, #product_description p", "text"),
            chapterRule = ChapterRule(
                item = SelectorDef(".chapters a, #chapter-list a, ul.chapter-list a, .chapter-list a, a[href*=chapter], a[href*=read]"),
                title = SelectorDef("this", "text"),
                url = SelectorDef("this", "attr", "href"),
            ),
            tagRule = ChapterRule(
                item = SelectorDef(".tags a, .tag-list a"),
                title = SelectorDef("this", "text"),
            ),
        )

        val galleryRule = GalleryRule(
            item = SelectorDef("img.page-image, .reader img, .gallery img, #content img, .chapter-content img"),
            image = SelectorDef("this", "attr", "data-src,data-original,src"),
            nextPage = null,
        )

        val searchUrl = guessSearchUrl(doc, indexUrl)
        if (searchUrl != null) notes.add("搜索地址：$searchUrl") else notes.add("未发现搜索表单，可在规则里补充 searchUrl")

        val site = SiteDef(
            name = doc.title().ifBlank { domain.ifBlank { "新建源" } }.take(40),
            domain = domain,
            displayMode = "collection",
            indexUrl = indexUrl,
            latestUrl = indexUrl,
            detailUrl = detailUrl,
            searchUrl = searchUrl,
            galleryUrl = null,
            headers = mapOf(
                "user-agent" to
                    "Mozilla/5.0 (Linux; Android 13; Pixel 7) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/122.0.0.0 Mobile Safari/537.36",
                "accept-language" to "zh-CN,zh;q=0.9",
            ),
            indexRule = itemRule.copy(idCode = idRule),
            detailRule = detailRule,
            galleryRule = galleryRule,
        )

        return Generated(
            ruleJson = RuleParser.siteToJson(site),
            site = site,
            itemSelector = itemSelector,
            itemCount = chosen?.second?.size ?: 0,
            notes = notes,
        )
    }

    private fun guessSearchUrl(doc: org.jsoup.nodes.Document, indexUrl: String): String? {
        for (form in doc.select("form[action]")) {
            val input = form.selectFirst("input[type=text][name], input[type=search][name], input[name=q], input[name=keyword], input[name=wd]")
                ?: continue
            val name = input.attr("name").ifBlank { "q" }
            val action = form.attr("action").ifBlank { indexUrl }
            val base = Placeholders.absoluteUrl(action, indexUrl)
            val separator = if (base.contains('?')) "&" else "?"
            return "$base$separator$name={keyword:}"
        }
        return null
    }

    fun originOf(url: String): String {
        val uri = runCatching { URI(url) }.getOrNull() ?: return url
        val scheme = uri.scheme ?: "https"
        val host = uri.host ?: return url
        return if (uri.port > 0) "$scheme://$host:${uri.port}" else "$scheme://$host"
    }

    fun domainOf(url: String): String {
        val uri = runCatching { URI(url) }.getOrNull() ?: return ""
        val host = uri.host ?: return ""
        return if (uri.port > 0) "$host:${uri.port}" else host
    }
}

/** 在本地 HTML 上试跑规则，返回字段级诊断，供加源向导第 2 步展示。 */
object RuleProbe {

    data class FieldStatus(val label: String, val ok: Boolean, val value: String)

    data class Result(
        val ruleValid: Boolean,
        val itemCount: Int,
        val fields: List<FieldStatus>,
        val samples: List<ListItem>,
        val notes: List<String>,
    )

    fun probe(site: SiteDef, indexUrl: String, html: String): Result {
        val notes = mutableListOf<String>()
        val doc = Jsoup.parse(html, indexUrl)
        val ctx = EvalContext(document = doc, site = site, pageUrl = indexUrl)
        val rule = site.indexRule
        val itemRule = rule?.item

        if (itemRule == null) {
            notes.add("缺少 indexRule.item，无法定位列表")
            return Result(false, 0, emptyFields(), emptyList(), notes)
        }

        val nodes = SelectorEngine.extractAll(itemRule, ctx)
        notes.add("列表项：${nodes.size} 个")
        val samples = nodes.take(6).mapNotNull { node ->
            val itemCtx = ctx.copy(scope = (node as? NodeRef.Html)?.element, jsonScope = (node as? NodeRef.Json)?.value)
            val title = runCatching { SelectorEngine.extract(rule.title ?: rule.name ?: SelectorDef(), itemCtx) }.getOrDefault("")
            val cover = runCatching { SelectorEngine.extract(rule.cover ?: rule.thumbnail ?: SelectorDef(), itemCtx) }.getOrDefault("")
            val url = runCatching { SelectorEngine.extract(rule.url ?: rule.link ?: SelectorDef(), itemCtx) }.getOrDefault("")
            if (title.isBlank() && cover.isBlank() && url.isBlank()) return@mapNotNull null
            ListItem(
                title = title,
                cover = Placeholders.absoluteUrl(cover, indexUrl),
                url = Placeholders.absoluteUrl(url, indexUrl),
            )
        }

        val first = samples.firstOrNull()
        val chapterApi = site.ext?.chapterApi
        val chapterValue = when {
            !site.detailRule?.chapterRule?.item?.selector.isNullOrBlank() ->
                site.detailRule?.chapterRule?.item?.selector.orEmpty()
            chapterApi?.url != null -> "接口提供 · ${chapterApi.items.orEmpty()}"
            else -> ""
        }
        val imageRule = site.galleryRule?.image
        val imageValue = when {
            imageRule == null -> ""
            !imageRule.param.isNullOrBlank() -> "${imageRule.selector.orEmpty().ifBlank { "this" }} · ${imageRule.param}"
            else -> imageRule.selector.orEmpty()
        }
        val category = site.category
        val categoryReady = !category?.url.isNullOrBlank() && category?.rule?.item != null
        val categoryValue = when {
            category == null -> "未配置（可选，源内显示「无分类」）"
            categoryReady -> buildString {
                append(category?.url.orEmpty())
                if (category?.listUrl != null) append(" · 分类内可分页") else append(" · 分类内不分页")
            }
            else -> "配置不完整：需要 category.url 与 category.rule.item"
        }
        val fields = listOf(
            FieldStatus("标题", first != null && first.title.isNotBlank(), first?.title.orEmpty()),
            FieldStatus("封面", first != null && first.cover.isNotBlank(), first?.cover.orEmpty()),
            FieldStatus("详情链接", first != null && first.url.isNotBlank(), first?.url.orEmpty()),
            FieldStatus("章节规则", chapterValue.isNotBlank(), chapterValue),
            FieldStatus("图片规则", imageValue.isNotBlank() || chapterApi?.pageApi != null, imageValue.ifBlank { if (chapterApi?.pageApi != null) "接口提供" else "" }),
            FieldStatus("搜索地址", !site.searchUrl.isNullOrBlank(), site.searchUrl.orEmpty()),
            FieldStatus("分类", categoryReady, categoryValue),
        )
        if (samples.isEmpty()) notes.add("没有提取到条目，请修改 indexRule.item 的选择器")
        if (first != null && first.cover.isBlank()) notes.add("封面为空，可能是懒加载：检查 data-src / data-original")

        return Result(true, samples.size, fields, samples, notes)
    }

    private fun emptyFields(): List<FieldStatus> = listOf(
        FieldStatus("标题", false, ""),
        FieldStatus("封面", false, ""),
        FieldStatus("详情链接", false, ""),
    )
}
