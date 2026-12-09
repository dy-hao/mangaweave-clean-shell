package app.mangaweave.rule

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RuleEngineTest {

    private class FakeFetcher(private val pages: Map<String, String>) : HttpFetcher {
        val requested = mutableListOf<String>()
        override suspend fun fetch(request: FetchRequest): FetchResponse {
            requested.add(request.url)
            val body = pages[request.url]
                ?: throw IllegalStateException("未预置页面：${request.url}")
            return FetchResponse(finalUrl = request.url, status = 200, body = body, contentType = "text/html")
        }
    }

    private class FakeRenderer(
        private val html: String,
        private val finalUrl: String? = null,
    ) : WebRenderer {
        var calls = 0
        override suspend fun render(url: String, headers: Map<String, String>, scrollToEnd: Boolean): String {
            calls++
            return html
        }

        override suspend fun renderPage(
            url: String,
            headers: Map<String, String>,
            scrollToEnd: Boolean,
            waitSelector: String?,
        ): RenderResult {
            calls++
            return RenderResult(html, finalUrl ?: url)
        }

        override suspend fun renderGalleryPage(
            url: String,
            headers: Map<String, String>,
            waitSelector: String?,
        ): RenderResult {
            calls++
            return RenderResult(html, finalUrl ?: url)
        }
    }

    private val indexHtml = """
        <html><body>
        <main>
          <div class="item"><a href="/detail/1.html" title="海边的书店"><img data-src="/img/1.png"></a></div>
          <div class="item"><a href="/detail/2.html" title="夜行列车"><img data-src="/img/2.png"></a></div>
          <div class="item"><a href="/detail/3.html" title="纸上的星星"><img data-src="/img/3.png"></a></div>
        </main>
        </body></html>
    """.trimIndent()

    private val detailHtml = """
        <html><body>
          <h1>海边的书店</h1>
          <div class="cover"><img src="/img/1.png"></div>
          <div class="author">山田 太郎</div>
          <div class="desc">一个关于旧书店的故事。</div>
          <div class="chapters">
            <a href="/read/1/1.html">第 1 话</a>
            <a href="/read/1/2.html">第 2 话</a>
          </div>
        </body></html>
    """.trimIndent()

    private val chapterHtml = """
        <html><body>
          <div class="pages">
            <img data-src="/img/p1.png">
            <img src="/img/p2.png">
          </div>
        </body></html>
    """.trimIndent()

    private val searchHtml = """
        <html><body><main>
          <div class="item"><a href="/detail/7.html" title="测试漫画"><img data-src="/img/7.png"></a></div>
        </main></body></html>
    """.trimIndent()

    private fun ruleJson() = """
        {
          "schemaVersion": 1,
          "site": {
            "name": "Fixture",
            "domain": "fixture.test",
            "indexUrl": "http://fixture.test/",
            "detailUrl": "http://fixture.test/detail/{idCode:}.html",
            "searchUrl": "http://fixture.test/search.html?q={keyword:}",
            "headers": {"user-agent": "MangaWeaveTest"},
            "indexRule": {
              "item": {"selector": ".item"},
              "idCode": {"selector": "a", "function": "attr", "param": "href", "regex": "(\\d+)"},
              "title": {"selector": "a", "function": "attr", "param": "title"},
              "cover": {"selector": "img", "function": "attr", "param": "data-src,src"},
              "url": {"selector": "a", "function": "attr", "param": "href"}
            },
            "detailRule": {
              "title": {"selector": "h1", "function": "text"},
              "cover": {"selector": ".cover img", "function": "attr", "param": "src"},
              "author": {"selector": ".author", "function": "text"},
              "description": {"selector": ".desc", "function": "text"},
              "chapterRule": {
                "item": {"selector": ".chapters a"},
                "title": {"selector": "this", "function": "text"},
                "url": {"selector": "this", "function": "attr", "param": "href"}
              }
            },
            "galleryRule": {
              "item": {"selector": ".pages img"},
              "image": {"selector": "this", "function": "attr", "param": "data-src,src"}
            }
          }
        }
    """.trimIndent()

    private fun engine(): Pair<RuleEngine, FakeFetcher> {
        val fetcher = FakeFetcher(
            mapOf(
                "http://fixture.test/" to indexHtml,
                "http://fixture.test/detail/1.html" to detailHtml,
                "http://fixture.test/read/1/1.html" to chapterHtml,
                "http://fixture.test/search.html?q=%E6%B5%8B%E8%AF%95" to searchHtml,
            ),
        )
        val parsed = RuleParser.parse(ruleJson())
        return RuleEngine(parsed, fetcher) to fetcher
    }

    @Test
    fun `list 解析出标题封面与绝对链接`() = runBlocking {
        val (engine, _) = engine()
        val page = engine.list()
        assertEquals(3, page.items.size)
        val first = page.items.first()
        assertEquals("海边的书店", first.title)
        assertEquals("http://fixture.test/img/1.png", first.cover)
        assertEquals("http://fixture.test/detail/1.html", first.url)
        assertEquals("1", first.idCode)
    }

    @Test
    fun `封面跳过懒加载占位图并补全协议相对地址`() = runBlocking {
        val html = """
            <html><body>
              <div class="item">
                <a href="/detail/1.html" title="懒加载测试">
                  <img src="/themes/thumbnail.png" data-src="//cdn.test/cover/1.webp">
                </a>
              </div>
            </body></html>
        """.trimIndent()
        val rule = """
            {
              "schemaVersion": 1,
              "site": {
                "name": "Lazy",
                "domain": "fixture.test",
                "indexUrl": "http://fixture.test/",
                "indexRule": {
                  "item": {"selector": ".item"},
                  "title": {"selector": "a", "function": "attr", "param": "title"},
                  "cover": {"selector": "img", "function": "attr", "param": "src"},
                  "url": {"selector": "a", "function": "attr", "param": "href"}
                }
              }
            }
        """.trimIndent()
        val fetcher = FakeFetcher(mapOf("http://fixture.test/" to html))
        val page = RuleEngine(RuleParser.parse(rule), fetcher).list()
        assertEquals("http://cdn.test/cover/1.webp", page.items.first().cover)
    }

    @Test
    fun `detail 解析章节并补全绝对地址`() = runBlocking {
        val (engine, _) = engine()
        val detail = engine.detail("http://fixture.test/detail/1.html")
        assertEquals("海边的书店", detail.title)
        assertEquals("山田 太郎", detail.author)
        assertEquals(2, detail.chapters.size)
        assertEquals("http://fixture.test/read/1/1.html", detail.chapters[0].url)
        assertEquals("第 1 话", detail.chapters[0].title)
    }

    @Test
    fun `gallery 取 data-src 与 src 两种图片`() = runBlocking {
        val (engine, _) = engine()
        val gallery = engine.gallery("http://fixture.test/read/1/1.html")
        assertEquals(listOf("http://fixture.test/img/p1.png", "http://fixture.test/img/p2.png"), gallery.images)
    }

    @Test
    fun `search 对关键词做百分号编码`() = runBlocking {
        val (engine, _) = engine()
        val page = engine.search("测试")
        assertEquals(1, page.items.size)
        assertEquals("测试漫画", page.items[0].title)
    }

    @Test
    fun `缺少 searchUrl 时给出明确错误`() {
        val minimal = """{"site":{"name":"x","indexUrl":"http://x.test/","indexRule":{"item":{"selector":"li"}}}}"""
        val broken = RuleEngine(RuleParser.parse(minimal), FakeFetcher(emptyMap()))
        val error = runCatching { runBlocking { broken.search("x") } }.exceptionOrNull()
        assertTrue(error is RuleException)
    }

    @Test
    fun `JSONPath 列表规则可解析`() = runBlocking {
        val json = """
            {"data":{"items":[
              {"t":"Alpha","img":"/a.png","link":"/d/1"},
              {"t":"Beta","img":"/b.png","link":"/d/2"}
            ]}}
        """.trimIndent()
        val rule = """
            {
              "site": {
                "name": "JsonSite",
                "domain": "json.test",
                "indexUrl": "http://json.test/list.json",
                "indexRule": {
                  "item": {"selector": "${'$'}.data.items[*]"},
                  "title": {"selector": "${'$'}.t"},
                  "cover": {"selector": "${'$'}.img"},
                  "url": {"selector": "${'$'}.link"}
                }
              }
            }
        """.trimIndent()
        val parsed = RuleParser.parse(rule)
        val fetcher = FakeFetcher(mapOf("http://json.test/list.json" to json))
        val page = RuleEngine(parsed, fetcher).list()
        assertEquals(2, page.items.size)
        assertEquals("Alpha", page.items[0].title)
        assertEquals("http://json.test/a.png", page.items[0].cover)
        assertEquals("http://json.test/d/1", page.items[0].url)
    }

    @Test
    fun `函数链 text 与 replace 生效`() {
        val doc = org.jsoup.Jsoup.parse("<div class='a'>  Hello , World  </div>")
        val ctx = EvalContext(document = doc)
        val def = SelectorDef(".a", "text.replace(Hello,Hi)")
        val value = SelectorEngine.extract(def, ctx)
        assertEquals("Hi , World", value)
    }

    @Test
    fun `主域被 WAF 拦时自动换镜像域名重试`() = runBlocking {
        val rule = """
            {
              "site": {
                "name": "Mirror",
                "domain": "main.test",
                "mirrors": ["mirror.test"],
                "indexUrl": "http://main.test/list/{page:1}",
                "indexRule": {
                  "item": {"selector": ".item"},
                  "title": {"selector": "a", "function": "attr", "param": "title"},
                  "url": {"selector": "a", "function": "attr", "param": "href"}
                }
              }
            }
        """.trimIndent()
        val blocked = object : HttpFetcher {
            val requested = mutableListOf<String>()
            override suspend fun fetch(request: FetchRequest): FetchResponse {
                requested.add(request.url)
                return if (request.url.contains("main.test")) {
                    FetchResponse(finalUrl = request.url, status = 403, body = "<title>Just a moment...</title>", contentType = "text/html")
                } else {
                    FetchResponse(finalUrl = request.url, status = 200, body = indexHtml, contentType = "text/html")
                }
            }
        }
        val page = RuleEngine(RuleParser.parse(rule), blocked).list(page = 2)
        assertEquals(listOf("http://main.test/list/2", "http://mirror.test/list/2"), blocked.requested)
        assertEquals(3, page.items.size)
    }

    @Test
    fun `404 不触发镜像，按没有更多处理`() = runBlocking {
        val rule = """
            {
              "site": {
                "name": "Mirror404",
                "domain": "main.test",
                "mirrors": ["mirror.test"],
                "indexUrl": "http://main.test/list/{page:1}",
                "indexRule": {"item": {"selector": ".item"}}
              }
            }
        """.trimIndent()
        val notFound = object : HttpFetcher {
            val requested = mutableListOf<String>()
            override suspend fun fetch(request: FetchRequest): FetchResponse {
                requested.add(request.url)
                return FetchResponse(finalUrl = request.url, status = 404, body = "", contentType = "text/html")
            }
        }
        val page = RuleEngine(RuleParser.parse(rule), notFound).list(page = 101)
        assertEquals(listOf("http://main.test/list/101"), notFound.requested)
        assertTrue(page.items.isEmpty())
    }

    // ---------------- WebView 整页渲染兜底 ----------------

    @Test
    fun `403 挑战页自动交给渲染层并解析出条目`() = runBlocking {
        val blocked = object : HttpFetcher {
            override suspend fun fetch(request: FetchRequest) = FetchResponse(
                finalUrl = request.url,
                status = 403,
                body = "<html><title>Just a moment...</title><body>Checking your browser</body></html>",
                contentType = "text/html",
            )
        }
        val renderer = FakeRenderer(indexHtml)
        val page = RuleEngine(RuleParser.parse(ruleJson()), blocked, renderer = renderer).list()
        assertEquals(3, page.items.size)
        assertEquals(1, renderer.calls)
    }

    @Test
    fun `静态列表为空时自动渲染一次`() = runBlocking {
        val fetcher = FakeFetcher(mapOf("http://fixture.test/" to "<html><body><div id='app'></div></body></html>"))
        val renderer = FakeRenderer(indexHtml)
        val page = RuleEngine(RuleParser.parse(ruleJson()), fetcher, renderer = renderer).list()
        assertEquals(3, page.items.size)
        assertEquals(1, renderer.calls)
    }

    @Test
    fun `已渲染但首页为空时再渲染一次`() = runBlocking {
        var calls = 0
        val renderer = object : WebRenderer {
            override suspend fun render(url: String, headers: Map<String, String>, scrollToEnd: Boolean): String = ""

            override suspend fun renderPage(
                url: String,
                headers: Map<String, String>,
                scrollToEnd: Boolean,
                waitSelector: String?,
            ): RenderResult {
                calls++
                return RenderResult(if (calls == 1) "<html><body><div id='root'></div></body></html>" else indexHtml, url)
            }
        }
        val rule = ruleJson().replace(
            "\"name\": \"Fixture\",",
            "\"name\": \"Fixture\", \"flags\": [\"jsNeededIndex\"],",
        )
        val page = RuleEngine(RuleParser.parse(rule), FakeFetcher(emptyMap()), renderer = renderer).list()
        assertEquals(3, page.items.size)
        assertEquals(2, calls)
    }

    @Test
    fun `渲染后的最终地址作为相对链接基准`() = runBlocking {
        val shell = FakeFetcher(mapOf("http://fixture.test/" to "<html><body></body></html>"))
        val rendered = """
            <html><body><main>
              <div class="item"><a href="detail/9.html" title="跳转后的书"><img src="img/9.png"></a></div>
            </main></body></html>
        """.trimIndent()
        val renderer = FakeRenderer(rendered, finalUrl = "http://fixture.test/deep/page.html")
        val page = RuleEngine(RuleParser.parse(ruleJson()), shell, renderer = renderer).list()
        assertEquals("http://fixture.test/deep/detail/9.html", page.items.single().url)
        assertEquals("http://fixture.test/deep/img/9.png", page.items.single().cover)
    }

    // ---------------- 章内分页 ----------------

    private class ChapterFetcher(
        private val pages: Map<String, String>,
        private val failures: Set<String> = emptySet(),
    ) : HttpFetcher {
        val requested = mutableListOf<String>()
        override suspend fun fetch(request: FetchRequest): FetchResponse {
            requested.add(request.url)
            if (request.url in failures) {
                throw RuleException("fetch", null, "HTTP 500：${request.url}")
            }
            val body = pages[request.url]
                ?: throw RuleException("fetch", null, "HTTP 404：${request.url}")
            return FetchResponse(finalUrl = request.url, status = 200, body = body, contentType = "text/html")
        }
    }

    private fun chapterPage(images: List<String>, counter: String = ""): String {
        val body = images.joinToString("") { "<img data-src=\"$it\">" }
        return "<html><body><div class='count'>$counter</div><div class='pages'>$body</div></body></html>"
    }

    private fun pagingRule(withTotal: Boolean = true, withNextLink: Boolean = false): String {
        val totalField = if (withTotal) {
            ""","totalPages":{"selector":".count","function":"text","regex":"/(\\d+)\\s*${'$'}","replacement":"${'$'}1"}"""
        } else {
            ""
        }
        val pagingField = if (withNextLink) {
            ""","nextPage":{"selector":".next a","function":"attr","param":"href"}"""
        } else {
            ""","chapterPageUrl":"http://fixture.test/read/{chapterSlug}-p{page:2}/""""
        }
        return """
            {
              "site": {
                "name": "Paged",
                "domain": "fixture.test",
                "indexUrl": "http://fixture.test/",
                "indexRule": {"item": {"selector": ".item"}},
                "galleryRule": {
                  "item": {"selector": ".pages img"},
                  "image": {"selector": "this", "function": "attr", "param": "data-src,src"}$totalField$pagingField
                }
              }
            }
        """.trimIndent()
    }

    @Test
    fun `章内分页按模板合并多页并按总页数停止`() = runBlocking {
        val fetcher = ChapterFetcher(
            mapOf(
                "http://fixture.test/read/9/" to chapterPage(listOf("/img/1.png"), "1/4"),
                "http://fixture.test/read/9-p2/" to chapterPage(listOf("/img/2.png", "/img/3.png"), "2/4"),
                "http://fixture.test/read/9-p3/" to chapterPage(listOf("/img/3.png", "/img/4.png"), "3/4"),
                "http://fixture.test/read/9-p4/" to chapterPage(listOf("/img/5.png"), "4/4"),
            ),
        )
        val gallery = RuleEngine(RuleParser.parse(pagingRule()), fetcher)
            .gallery("http://fixture.test/read/9/")
        assertEquals(
            listOf(1, 2, 3, 4, 5).map { "http://fixture.test/img/$it.png" },
            gallery.images,
        )
        assertEquals(4, fetcher.requested.size)
        assertTrue(gallery.warning == null)
    }

    @Test
    fun `重复页会停止翻页且不拼出重复图片`() = runBlocking {
        val fetcher = ChapterFetcher(
            mapOf(
                "http://fixture.test/read/9/" to chapterPage(listOf("/img/1.png")),
                "http://fixture.test/read/9-p2/" to chapterPage(listOf("/img/2.png")),
                "http://fixture.test/read/9-p3/" to chapterPage(listOf("/img/1.png")),
                "http://fixture.test/read/9-p4/" to chapterPage(listOf("/img/9.png")),
            ),
        )
        val gallery = RuleEngine(RuleParser.parse(pagingRule(withTotal = false)), fetcher)
            .gallery("http://fixture.test/read/9/")
        assertEquals(
            listOf("http://fixture.test/img/1.png", "http://fixture.test/img/2.png"),
            gallery.images,
        )
        assertEquals(3, fetcher.requested.size)
    }

    @Test
    fun `翻页失败保留已取到的页并返回可读提示`() = runBlocking {
        val fetcher = ChapterFetcher(
            mapOf(
                "http://fixture.test/read/9/" to chapterPage(listOf("/img/1.png"), "1/5"),
                "http://fixture.test/read/9-p2/" to chapterPage(listOf("/img/2.png"), "2/5"),
                "http://fixture.test/read/9-p4/" to chapterPage(listOf("/img/4.png"), "4/5"),
            ),
            failures = setOf("http://fixture.test/read/9-p3/"),
        )
        val gallery = RuleEngine(RuleParser.parse(pagingRule()), fetcher)
            .gallery("http://fixture.test/read/9/")
        assertEquals(
            listOf("http://fixture.test/img/1.png", "http://fixture.test/img/2.png"),
            gallery.images,
        )
        assertTrue(gallery.warning.orEmpty().contains("第 3 页加载失败"))
        assertTrue(gallery.warning.orEmpty().contains("已保留前 2 页"))
    }

    @Test
    fun `重试只请求缺失页，已缓存页不再联网`() = runBlocking {
        val fetcher = FakeFetcher(
            mapOf("http://fixture.test/read/9-p5/" to chapterPage(listOf("/img/5.png"), "5/5")),
        )
        val store = object : GalleryPageStore {
            private val cached = (1..4).associateWith { listOf("http://fixture.test/img/$it.png") }
            override suspend fun load(chapterUrl: String, page: Int): CachedGalleryPage? =
                cached[page]?.let { CachedGalleryPage(it, if (page == 1) 5 else null) }

            override suspend fun save(
                chapterUrl: String,
                page: Int,
                images: List<String>,
                totalPages: Int?,
            ) = Unit
        }
        val gallery = RuleEngine(RuleParser.parse(pagingRule()), fetcher, pageStore = store)
            .gallery("http://fixture.test/read/9/")
        assertEquals(listOf("http://fixture.test/read/9-p5/"), fetcher.requested)
        assertEquals((1..5).map { "http://fixture.test/img/$it.png" }, gallery.images)
        assertEquals(emptyList<Int>(), gallery.failedPages)
        assertEquals(1, gallery.networkRequests)
        assertEquals(4, gallery.cacheHits)
    }

    @Test
    fun `章节首屏 404 标记为地址失效而不是网络错误`() = runBlocking {
        val fetcher = ChapterFetcher(emptyMap())
        val error = try {
            RuleEngine(RuleParser.parse(pagingRule(withTotal = false)), fetcher)
                .gallery("http://fixture.test/read/missing/")
            null
        } catch (t: Throwable) {
            t
        }
        assertTrue("expected StaleChapterException, was $error", error is StaleChapterException)
        assertTrue(RequestGuard.isStaleAddressError(error!!))
    }

    @Test
    fun `强制刷新跳过首屏和后续页缓存并重新请求`() = runBlocking {
        val fetcher = ChapterFetcher(
            mapOf(
                "http://fixture.test/read/9/" to chapterPage(listOf("/img/new-1.png"), "1/2"),
                "http://fixture.test/read/9-p2/" to chapterPage(listOf("/img/new-2.png"), "2/2"),
            ),
        )
        var loads = 0
        val store = object : GalleryPageStore {
            override suspend fun load(chapterUrl: String, page: Int): CachedGalleryPage? {
                loads++
                return CachedGalleryPage(
                    images = listOf("http://fixture.test/img/old-$page.png"),
                    totalPages = if (page == 1) 2 else null,
                )
            }

            override suspend fun save(
                chapterUrl: String,
                page: Int,
                images: List<String>,
                totalPages: Int?,
            ) = Unit
        }
        val gallery = RuleEngine(RuleParser.parse(pagingRule()), fetcher, pageStore = store)
            .gallery("http://fixture.test/read/9/", forceRefresh = true)
        assertEquals(0, loads)
        assertEquals(2, fetcher.requested.size)
        assertEquals(
            listOf(
                "http://fixture.test/img/new-1.png",
                "http://fixture.test/img/new-2.png",
            ),
            gallery.images,
        )
    }

    @Test
    fun `末页之后的 404 视为正常结束`() = runBlocking {
        val fetcher = ChapterFetcher(
            mapOf(
                "http://fixture.test/read/9/" to chapterPage(listOf("/img/1.png")),
                "http://fixture.test/read/9-p2/" to chapterPage(listOf("/img/2.png")),
            ),
        )
        val gallery = RuleEngine(RuleParser.parse(pagingRule(withTotal = false)), fetcher)
            .gallery("http://fixture.test/read/9/")
        assertEquals(
            listOf("http://fixture.test/img/1.png", "http://fixture.test/img/2.png"),
            gallery.images,
        )
        assertTrue(gallery.warning == null)
    }

    @Test
    fun `下一页链接也能合并多页`() = runBlocking {
        val fetcher = ChapterFetcher(
            mapOf(
                "http://fixture.test/read/9/" to
                    "<html><body><div class='pages'><img data-src='/img/1.png'></div><div class='next'><a href='/read/9-p2/'>下一页</a></div></body></html>",
                "http://fixture.test/read/9-p2/" to
                    "<html><body><div class='pages'><img data-src='/img/2.png'></div></body></html>",
            ),
        )
        val gallery = RuleEngine(RuleParser.parse(pagingRule(withTotal = false, withNextLink = true)), fetcher)
            .gallery("http://fixture.test/read/9/")
        assertEquals(
            listOf("http://fixture.test/img/1.png", "http://fixture.test/img/2.png"),
            gallery.images,
        )
    }

    @Test
    fun `正则替换支持捕获组与回退原文`() {
        val doc = org.jsoup.Jsoup.parse("<div class='a'>封面：abc-123</div>")
        val ctx = EvalContext(document = doc)
        val def = SelectorDef(".a", "text", regex = "abc-(\\d+)", replacement = "NO-$1")
        assertEquals("NO-123", SelectorEngine.extract(def, ctx))

        val fallback = SelectorDef(".a", "text", regex = "zzz-(\\d+)", replacement = "{source:}")
        assertEquals("封面：abc-123", SelectorEngine.extract(fallback, ctx))
    }
}
