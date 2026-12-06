package app.mangaweave.rule

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 源内分类：分类总览解析 + 分类下作品列表翻页 + 未声明分页时不再重复请求。
 */
class CategoryRuleTest {

    private class FakeFetcher(private val pages: Map<String, String>) : HttpFetcher {
        val requested = mutableListOf<String>()
        override suspend fun fetch(request: FetchRequest): FetchResponse {
            requested.add(request.url)
            val body = pages[request.url]
                ?: throw IllegalStateException("未预置页面：${request.url}")
            return FetchResponse(finalUrl = request.url, status = 200, body = body, contentType = "text/html")
        }
    }

    private val categoryIndexHtml = """
        <html><body>
          <dl>
            <dt>题材</dt>
            <dd class="swiper">
              <a class="swiper-slide" href="/category/theme/aiqing">爱情</a>
              <a class="swiper-slide" href="/category/theme/xiaoyuan">校园</a>
            </dd>
          </dl>
        </body></html>
    """.trimIndent()

    private fun listHtml(vararg titles: String) = buildString {
        append("<html><body><ul>")
        titles.forEachIndexed { index, title ->
            append("""<li class="dm-item"><a href="/${index + 1}"><img data-original="/c$index.webp"></a>""")
            append("""<p class="dm-bn">$title</p></li>""")
        }
        append("</ul></body></html>")
    }

    private fun ruleJson(listUrl: String? = "https://site.test/category/theme/{urlPath:3}/page/{page:1}") = """
        {
          "schemaVersion": 1,
          "site": {
            "name": "CategoryFixture",
            "domain": "site.test",
            "indexUrl": "https://site.test/",
            "indexRule": {
              "item": {"selector": "li.dm-item"},
              "title": {"selector": "p.dm-bn", "function": "text"},
              "cover": {"selector": "img", "function": "attr", "param": "data-original"},
              "url": {"selector": "a", "function": "attr", "param": "href"}
            },
            "category": {
              "url": "https://site.test/category",
              "rule": {
                "item": {"selector": "dd.swiper a.swiper-slide"},
                "title": {"selector": "this", "function": "text"},
                "url": {"selector": "this", "function": "attr", "param": "href"}
              }${if (listUrl != null) ""","listUrl": "$listUrl"""" else ""}
            },
            "detailRule": {
              "title": {"selector": "h1", "function": "text"},
              "chapterRule": {
                "item": {"selector": ".chapters a"},
                "title": {"selector": "this", "function": "text"},
                "url": {"selector": "this", "function": "attr", "param": "href"}
              }
            },
            "galleryRule": {"item": {"selector": ".pages img"}, "image": {"selector": "this", "function": "attr", "param": "src"}}
          }
        }
    """.trimIndent()

    private fun engine(fetcher: FakeFetcher, json: String = ruleJson()): RuleEngine =
        RuleEngine(ParsedRule.parse(json), fetcher)

    @Test
    fun `分类总览解析出名称与地址`() = runBlocking {
        val fetcher = FakeFetcher(mapOf("https://site.test/category" to categoryIndexHtml))
        val page = engine(fetcher).categories()
        assertEquals(listOf("爱情", "校园"), page.items.map { it.title })
        assertEquals("https://site.test/category/theme/aiqing", page.items[0].url)
        assertEquals("https://site.test/category/theme/xiaoyuan", page.items[1].url)
    }

    @Test
    fun `分类下第2页使用列表模板并保留分类地址上下文`() = runBlocking {
        val fetcher = FakeFetcher(
            mapOf(
                "https://site.test/category/theme/aiqing" to listHtml("一", "二"),
                "https://site.test/category/theme/aiqing/page/2" to listHtml("三", "四"),
            ),
        )
        val engine = engine(fetcher)
        val first = engine.categoryList("https://site.test/category/theme/aiqing", 1)
        val second = engine.categoryList("https://site.test/category/theme/aiqing", 2)
        assertEquals(listOf("一", "二"), first.items.map { it.title })
        assertEquals(listOf("三", "四"), second.items.map { it.title })
        assertEquals(
            listOf(
                "https://site.test/category/theme/aiqing",
                "https://site.test/category/theme/aiqing/page/2",
            ),
            fetcher.requested,
        )
    }

    @Test
    fun `未声明分类内分页时第2页直接结束且不再请求`() = runBlocking {
        val fetcher = FakeFetcher(mapOf("https://site.test/category/theme/aiqing" to listHtml("一")))
        val engine = engine(fetcher, ruleJson(listUrl = null))
        val second = engine.categoryList("https://site.test/category/theme/aiqing", 2)
        assertTrue(second.items.isEmpty())
        assertTrue(fetcher.requested.isEmpty())
    }

    @Test
    fun `没有分类配置时不支持分类`() {
        val json = """{"schemaVersion":1,"site":{"name":"X","domain":"x.test","indexUrl":"https://x.test/"}}"""
        val engine = RuleEngine(ParsedRule.parse(json), FakeFetcher(emptyMap()))
        assertFalse(engine.hasCategories())
    }
}
