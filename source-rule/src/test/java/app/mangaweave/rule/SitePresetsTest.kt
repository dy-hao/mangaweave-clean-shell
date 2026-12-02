package app.mangaweave.rule

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SitePresetsTest {

    @Test
    fun `gmh 图片载荷可以解码出全部图片且顺序正确`() {
        val payload = javaClass.getResourceAsStream("/gmh-payload.txt")!!
            .bufferedReader()
            .readText()
        val urls = ImagePayloadDecoder.decode("gmh", payload)
        assertEquals(21, urls.size)
        assertTrue(urls.first().startsWith("/jianfaleishu/"))
        assertTrue(urls.first().endsWith(".webp"))
        assertTrue(urls.all { it.endsWith(".webp") })
    }

    @Test
    fun `gmh 加密串头尾不合法时给出明确错误`() {
        val error = runCatching { ImagePayloadDecoder.decode("gmh", "J7rbad") }.exceptionOrNull()
        assertTrue(error is RuleException)
        assertTrue(error!!.message!!.contains("gmh"))
    }

    @Test
    fun `g社域名命中预设，其他域名不命中`() {
        assertTrue(SitePresets.match("m.g-mh.org") != null)
        assertTrue(SitePresets.match("m.baozimh.org") != null)
        assertTrue(SitePresets.match("example.com") == null)
    }

    @Test
    fun `预设规则可以序列化并回读，章节接口配置保留`() {
        val json = SitePresets.gmh().let { RuleParser.siteToJson(it) }
        val site = RuleParser.parse(json).resolve(0)
        assertEquals("G社漫画", site.name)
        assertEquals("https://v2.apikk.top/api/v2/manga/get?mid={id}&mode=all", site.ext?.chapterApi?.url)
        assertEquals("gmh", site.ext?.chapterApi?.pageDecoder)
        assertEquals("$.data.chapters", site.ext?.chapterApi?.items)
        assertEquals("a:has(.cardtitle)", site.searchRule?.item?.selector)
    }

    @Test
    fun `规则生成器遇到g社域名直接返回预设规则`() {
        val cards = (1..6).joinToString("") {
            """<div><a href="/manga/x$it"><div class="text-center"><img class="card" src="/c$it.jpg"><h3 class="cardtitle">作品$it</h3></div></a></div>"""
        }
        val html = """<html><body><div class="md:grid-cols-6 grid-cols-3 cardlist">$cards</div></body></html>"""
        val generated = RuleGenerator.generate("https://m.g-mh.org/dayup/page/1", html)
        assertEquals(".cardlist > div", generated.itemSelector)
        assertEquals(6, generated.itemCount)
        assertEquals("G社漫画", generated.site.name)
        assertTrue(generated.notes.any { it.contains("预设") })
    }
}
