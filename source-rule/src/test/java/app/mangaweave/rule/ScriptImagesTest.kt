package app.mangaweave.rule

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

class ScriptImagesTest {

    @Test
    fun `gallery images can be extracted from a javascript string array`() = runBlocking {
        val html = """
            <html><body><div id="images"></div>
            <script>var chapterImages = ["http:\/\/cdn.test\/a.jpg","http:\/\/cdn.test\/b.jpg"];</script>
            </body></html>
        """.trimIndent()
        val fetcher = object : HttpFetcher {
            override suspend fun fetch(request: FetchRequest): FetchResponse =
                FetchResponse(request.url, 200, html)
        }
        val engine = RuleEngine(RuleParser.parse(ruleJson), fetcher)

        val page = engine.gallery("https://m.test/manhua/x/1.html")

        assertEquals(
            listOf("http://cdn.test/a.jpg", "http://cdn.test/b.jpg"),
            page.images,
        )
    }

    private val ruleJson = """
        {
          "schemaVersion": 1,
          "site": {
            "name": "ScriptImages",
            "domain": "m.test",
            "galleryRule": {
              "scriptImages": {
                "variable": "chapterImages"
              }
            }
          }
        }
    """.trimIndent()
}
