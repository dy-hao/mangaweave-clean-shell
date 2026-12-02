package app.mangaweave.rule

/**
 * 已知站点的内置规则预设。
 * 当用户粘贴的网址命中这些站点时直接使用预设规则，避免启发式识别漏掉
 * 「章节 / 图片由异步接口返回」这类静态 HTML 看不出来的结构。
 */
object SitePresets {

    /** 同一套 G 社接口的镜像域名。 */
    private val GMH_HOSTS = listOf(
        "g-mh.org",
        "baozimh.org",
        "baozimh.one",
        "bzmh.org",
        "godamh.com",
        "manhuafree.com",
    )

    fun match(host: String?): String? {
        val value = host.orEmpty().lowercase()
        if (value.isBlank()) return null
        val hit = GMH_HOSTS.any { value == it || value.endsWith(".$it") }
        return if (hit) RuleParser.siteToJson(gmh()) else null
    }

    fun matchUrl(url: String): String? = match(RuleGenerator.domainOf(url).substringBefore(':'))

    fun gmh(): SiteDef = SiteDef(
        // 用 baozimh.org 主站：g-mh.org 镜像经常 30s+ 不返回，列表分页会长期转圈。
        name = "G社漫画",
        domain = "m.baozimh.org",
        displayMode = "collection",
        indexUrl = "https://m.baozimh.org/dayup/page/{page:1}",
        latestUrl = "https://m.baozimh.org/dayup/page/{page:1}",
        searchUrl = "https://m.baozimh.org/s/?q={keyword:}",
        // 部分 /dayup/page/N 会被 Cloudflare 挑战(403)，换镜像域名同一路径基本能过。
        mirrors = listOf("m.g-mh.org"),
        searchRule = ListRule(
            item = SelectorDef("a:has(.cardtitle)"),
            title = SelectorDef(".cardtitle", "text"),
            cover = SelectorDef("img", "attr", "data-src,src"),
            url = SelectorDef("this", "attr", "href"),
        ),
        headers = mapOf(
            "user-agent" to
                "Mozilla/5.0 (Linux; Android 13; Pixel 7) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/122.0.0.0 Mobile Safari/537.36",
            "accept-language" to "zh-CN,zh;q=0.9",
            "referer" to "https://m.baozimh.org/",
        ),
        indexRule = ListRule(
            // /dayup/page/N 是站点自己的「热门更新」分页（每页 18 部，共 100 页；101 起 404）。
            item = SelectorDef(".cardlist > div"),
            title = SelectorDef(".cardtitle", "text"),
            cover = SelectorDef("img.card", "attr", "data-src,src"),
            url = SelectorDef("a", "attr", "href"),
        ),
        detailRule = DetailRule(
            title = SelectorDef(
                "h1",
                "text",
                regex = "^(.*?)\\s+(?:連載中|已完結|休載中|已下架)$|^(.+)$",
                replacement = "$1$2",
            ),
            cover = SelectorDef("#bookmarkData", "attr", "data-cover"),
            author = SelectorDef("a[href^=/manga-author]", "text"),
            category = SelectorDef("a[href^=/manga-genre]", "text"),
            status = SelectorDef("h1 span", "text"),
            description = SelectorDef(
                "meta[name=description]",
                "attr",
                "content",
                "^(?:第\\S+?话\\s*)?([\\s\\S]*)$",
                "$1",
            ),
            tagRule = ChapterRule(
                item = SelectorDef("a[href^=/manga-tag]"),
                title = SelectorDef("this", "text"),
            ),
        ),
        galleryRule = GalleryRule(
            item = SelectorDef("img"),
            image = SelectorDef("this", "attr", "data-src,src"),
        ),
        ext = ExtDef(
            note = "章节列表与阅读图片由 v2.apikk.top 接口异步返回，静态 HTML 里没有。",
            chapterApi = ChapterApiDef(
                idSelector = "#bookmarkData",
                idAttr = "data-mid",
                idRegex = "(\\d+)",
                url = "https://v2.apikk.top/api/v2/manga/get?mid={id}&mode=all",
                items = "$.data.chapters",
                title = "$.attributes.title",
                chapterSlug = "$.attributes.slug",
                chapterId = "$.id",
                chapterUrl = "{origin}/manga/{slug}/{chapterSlug}?mid={id}&cid={cid}",
                desc = "$.data.desc",
                pageApi = "https://v2.apikk.top/api/v2/chapter/getinfo?m={mid}&c={cid}",
                pageItems = "$.data.info.images.images",
                pageDecoder = "gmh",
                imageBase = "https://c-nd3-1.6wm.top",
            ),
        ),
    )
}
