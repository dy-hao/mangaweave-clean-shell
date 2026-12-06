package app.mangaweave.rule

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

/**
 * 用本地 fixture 站点（fixture/siteA、siteB）跑「网址→规则→详情」的真实 HTML 回归，
 * 防止生成器与选择器在真实 DOM 上退化。fixture 不存在时跳过。
 */
class FixtureSiteTest {

    private class FilesFetcher(private val root: File, private val origin: String) : HttpFetcher {
        override suspend fun fetch(request: FetchRequest): FetchResponse {
            val path = request.url.removePrefix(origin).substringBefore('?').ifBlank { "/" }
            val direct = if (path == "/" || path.isEmpty()) File(root, "index.html") else File(root, path.trimStart('/'))
            val file = if (direct.isFile) direct else File(direct.path + ".html")
            if (!file.isFile) throw IllegalStateException("未找到 fixture 文件：${file.path}")
            return FetchResponse(request.url, 200, file.readText(), "text/html; charset=utf-8")
        }
    }

    private fun fixtureRoot(site: String): File {
        val candidates = listOf(File("../fixture/$site"), File("fixture/$site"))
        return candidates.firstOrNull { it.isDirectory } ?: File("../fixture/$site")
    }

    @Test
    fun `siteA 首页生成规则后详情封面标题作者章节可用`() = runBlocking {
        val root = fixtureRoot("siteA")
        assumeTrue("需要 fixture 目录：${root.absolutePath}", root.isDirectory)
        val origin = "http://127.0.0.1:8080"
        val indexHtml = File(root, "index.html").readText()
        val generated = RuleGenerator.generate("$origin/", indexHtml)
        val engine = RuleEngine(RuleParser.parse(generated.ruleJson), FilesFetcher(root, origin))

        val list = engine.list()
        assertEquals(6, list.items.size)
        assertEquals("http://127.0.0.1:8080/img/cover1.jpg", list.items.first().cover)

        val detail = engine.detail("$origin/book/1001.html")
        assertEquals("星海拾荒者", detail.title)
        assertEquals("星尘工作室", detail.author)
        assertEquals("http://127.0.0.1:8080/img/cover1.jpg", detail.cover)
        assertTrue(detail.description.contains("废弃的轨道带"))
        assertEquals(5, detail.chapters.size)
    }

    @Test
    fun `siteB 首页生成规则后详情字段可用`() = runBlocking {
        val root = fixtureRoot("siteB")
        assumeTrue("需要 fixture 目录：${root.absolutePath}", root.isDirectory)
        val origin = "http://127.0.0.1:8081"
        val indexHtml = File(root, "index.html").readText()
        val generated = RuleGenerator.generate("$origin/", indexHtml)
        val engine = RuleEngine(RuleParser.parse(generated.ruleJson), FilesFetcher(root, origin))

        val list = engine.list()
        assertEquals(6, list.items.size)
        val first = list.items.first()
        val detail = engine.detail(first.url)
        assertEquals("星海拾荒者", detail.title)
        assertTrue(detail.cover.isNotBlank())
        assertEquals(5, detail.chapters.size)
    }
}
