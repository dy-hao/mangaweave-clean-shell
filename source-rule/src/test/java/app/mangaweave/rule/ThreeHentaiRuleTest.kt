package app.mangaweave.rule

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

/**
 * 3hentai.net 规则的真实 HTML 回归。
 *
 * fixture 来自站点实际响应（通过中性 SNI 抓取，见 probe/3hentai.siterule.json 的说明）；
 * 覆盖：首页排除 Popular 区块、页内/页间不重复、详情单章节、章内 36 页并发取全、第 37 页 404 收尾。
 */
class ThreeHentaiRuleTest {

    private val origin = "https://3hentai.net"
    private val galleryId = 802400

    private class FixtureFetcher(
        private val root: File,
        private val galleryId: Int,
    ) : HttpFetcher {
        override suspend fun fetch(request: FetchRequest): FetchResponse {
            val url = request.url
            val body: String? = when {
                url == "https://3hentai.net/" || url == "https://3hentai.net" -> File(root, "index.html").readText()
                url == "https://3hentai.net/2" -> File(root, "page-2.html").readText()
                url == "https://3hentai.net/search?q=test&page=1" -> File(root, "search.html").readText()
                url == "https://3hentai.net/d/$galleryId" -> File(root, "detail.html").readText()
                url == "https://3hentai.net/d/$galleryId/1" -> File(root, "reader-1.html").readText()
                else -> {
                    val match = Regex("^https://3hentai\\.net/d/$galleryId/(\\d+)$").find(url)
                    if (match == null) null else {
                        val page = match.groupValues[1].toInt()
                        if (page in 2..36) {
                            """<html><body><div class="reader-image">""" +
                                """<img class="js-main-img" src="https://s1.3hentai.net/d2525820/$page.jpg" />""" +
                                """</div></body></html>"""
                        } else null
                    }
                }
            }
            return if (body == null) {
                FetchResponse(url, 404, "not found", "text/html")
            } else {
                FetchResponse(url, 200, body, "text/html; charset=utf-8")
            }
        }
    }

    private fun root(): File {
        val candidates = listOf(File("../fixture/3hentai"), File("fixture/3hentai"))
        return candidates.firstOrNull { it.isDirectory } ?: candidates.first()
    }

    private fun engine(): RuleEngine {
        val root = root()
        assumeTrue("需要 fixture 目录：${root.absolutePath}", root.isDirectory)
        val rule = File(root, "rule.json").readText()
        return RuleEngine(RuleParser.parse(rule), FixtureFetcher(root, galleryId))
    }

    @Test
    fun `latest 排除首页 Popular 区块且页内不重复`() = runBlocking {
        val page = engine().latest(1)
        assertEquals(25, page.items.size)
        assertEquals(25, page.items.map { it.url }.toSet().size)
        assertTrue(page.items.first().url.endsWith("/d/802645"))
        assertTrue(page.items.last().url.endsWith("/d/802450"))
        assertTrue(page.items.all { it.title.isNotBlank() })
        assertTrue(page.items.all { it.cover.startsWith("https://s1.3hentai.net/") })
    }

    @Test
    fun `第 2 页与第 1 页无重复且连续`() = runBlocking {
        val engine = engine()
        val first = engine.latest(1).items.map { it.url }
        val second = engine.latest(2).items.map { it.url }
        assertEquals(25, second.size)
        assertEquals(25, second.toSet().size)
        val overlap = first.toSet().intersect(second.toSet())
        assertTrue("overlap=$overlap firstHead=${first.take(3)} secondHead=${second.take(3)}", overlap.isEmpty())
        assertTrue("second head=${second.take(3)}", second.first().endsWith("/d/802445"))
    }

    @Test
    fun `详情页只有一个章节且字段完整`() = runBlocking {
        val detail = engine().detail("$origin/d/$galleryId")
        assertTrue(detail.title.startsWith("[Tousyoku]"))
        assertTrue(detail.cover.endsWith("/cover.jpg"))
        assertEquals("doujinshi", detail.category)
        assertTrue(detail.description.isNotBlank())
        assertEquals(9, detail.tags.size)
        assertEquals(1, detail.chapters.size)
        assertTrue(detail.chapters.first().url.endsWith("/d/$galleryId/1"))
    }

    @Test
    fun `章内 36 页全部取到且图片互不相同`() = runBlocking {
        val engine = engine()
        val chapter = engine.detail("$origin/d/$galleryId").chapters.first()
        val gallery = engine.gallery(chapter.url)
        assertEquals(36, gallery.images.size)
        assertEquals(36, gallery.images.toSet().size)
        assertTrue(gallery.images.first().endsWith("/1.jpg"))
        assertTrue(gallery.images.last().endsWith("/36.jpg"))
        assertFalse(gallery.images.any { it.contains("37") })
        assertTrue(gallery.warning == null)
    }

    @Test
    fun `搜索页复用列表规则`() = runBlocking {
        val page = engine().search("test")
        assertEquals(25, page.items.size)
        assertTrue(page.items.first().url.startsWith("$origin/d/"))
    }

    @Test
    fun `交付分享码可被 App 解码`() {
        val root = root()
        val shareFile = listOf(File("../probe/3hentai.share.txt"), File("probe/3hentai.share.txt"))
            .firstOrNull { it.isFile }
        assumeTrue("需要先生成 probe/3hentai.share.txt", shareFile != null)
        val json = File(root, "rule.json").readText()
        val code = shareFile!!.readText().trim()
        assertEquals(json, ShareCode.decode(code))
        assertEquals(json, ShareCode.decode("mangaweave://import?d=$code"))
    }
}
