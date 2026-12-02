package app.mangaweave.rule

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaceholdersTest {

    @Test
    fun `分页占位符按 step 展开`() {
        val page2 = Placeholders.resolve("http://x.test/list?p={page:1:1}", page = 2)
        assertEquals("http://x.test/list?p=2", page2.url)
    }

    @Test
    fun `pageFormat 在起始页之前输出空串`() {
        val first = Placeholders.resolve("http://x.test/{pageFormat:{page:2}}a.jpg")
        assertEquals("http://x.test/a.jpg", first.url)
        val third = Placeholders.resolve("http://x.test/{pageFormat:{page:2}}a.jpg", page = 3)
        assertEquals("http://x.test/3a.jpg", third.url)
    }

    @Test
    fun `关键词默认编码`() {
        val resolved = Placeholders.resolve("http://x.test/s?q={keyword:}", keyword = "测试 漫画")
        assertEquals("http://x.test/s?q=%E6%B5%8B%E8%AF%95%20%E6%BC%AB%E7%94%BB", resolved.url)
    }

    @Test
    fun `urlPath 与 urlHost 取值`() {
        val url = "http://a.test:8080/detail/12.html"
        assertEquals("detail", Placeholders.resolve("{urlPath:1}", baseUrl = url).url)
        assertEquals("12.html", Placeholders.resolve("{urlPath:-1}", baseUrl = url).url)
        assertEquals("a.test", Placeholders.resolve("{urlHost}", baseUrl = url).url)
        assertEquals("8080", Placeholders.resolve("{urlPort}", baseUrl = url).url)
    }

    @Test
    fun `urlQuery 取值与默认值`() {
        val url = "http://a.test/list?page=3&tag=hot"
        assertEquals("3", Placeholders.resolve("{urlQuery:page}", baseUrl = url).url)
        assertEquals("none", Placeholders.resolve("{urlQuery:miss|none}", baseUrl = url).url)
    }

    @Test
    fun `POST 体提取`() {
        val resolved = Placeholders.resolve("http://x.test/api{post:id=3&page={page:1}}")
        assertEquals("http://x.test/api", resolved.url)
        assertEquals("id=3&page=1", resolved.body)
        assertEquals("form", resolved.bodyType)
    }

    @Test
    fun `JSON 体提取`() {
        val resolved = Placeholders.resolve("http://x.test/api{json:{\"id\":\"{idCode:}\"}}", idCode = "9")
        assertEquals("http://x.test/api", resolved.url)
        assertEquals("{\"id\":\"9\"}", resolved.body)
        assertEquals("json", resolved.bodyType)
    }

    @Test
    fun `相对地址补全`() {
        assertEquals("http://x.test/detail/1.html", Placeholders.absoluteUrl("/detail/1.html", "http://x.test/list/"))
        assertEquals("https://cdn.test/a.png", Placeholders.absoluteUrl("https://cdn.test/a.png", "http://x.test/"))
        assertEquals("http://x.test/a.png", Placeholders.absoluteUrl("a.png", "http://x.test/"))
    }

    @Test
    fun `算术表达式求值`() {
        assertEquals("116", SelectorEngine.applyRegex("id=115", SelectorDef("x", regex = "id=(\\d+)", replacement = "$1+1")))
    }

    @Test
    fun `百分比编码保留非保留字符`() {
        assertEquals("a-b_c.d~e", Placeholders.percentEncode("a-b_c.d~e"))
        assertEquals("%E4%B8%AD", Placeholders.percentEncode("中"))
    }

    @Test
    fun `bilibili 风格规则可被解析`() {
        val sample = """
            {
              "site": {
                "name": "样例站",
                "domain": "example.test",
                "indexUrl": "https://example.test/list/{page:1:1}.html",
                "indexRule": {
                  "item": {"selector": ".book-list li"},
                  "title": {"selector": "a", "function": "text"},
                  "cover": {"selector": "img", "function": "attr", "param": "data-src"},
                  "url": {"selector": "a", "function": "attr", "param": "href"}
                },
                "detailRule": {
                  "title": {"selector": "h1", "function": "text"},
                  "chapterRule": {
                    "item": {"selector": "#chapter-list a"},
                    "title": {"selector": "this", "function": "text"},
                    "url": {"selector": "this", "function": "attr", "param": "href"}
                  }
                },
                "galleryRule": {
                  "item": {"selector": ".comic-page img"},
                  "image": {"selector": "this", "function": "attr", "param": "src"}
                },
                "flags": {"userAgentMobile": true}
              }
            }
        """.trimIndent()
        val parsed = RuleParser.parse(sample)
        assertEquals("样例站", parsed.site.name)
        assertTrue(RuleValidator.validate(parsed).isNotEmpty())
    }
}
