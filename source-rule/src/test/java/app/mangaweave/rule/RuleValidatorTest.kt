package app.mangaweave.rule

import org.junit.Assert.assertTrue
import org.junit.Test

class RuleValidatorTest {

    private fun galleryIssues(galleryRule: String): List<String> {
        val json = """
            {
              "schemaVersion": 1,
              "site": {
                "name": "样例站",
                "domain": "example.test",
                "indexUrl": "https://example.test/{pageFormat:{page:1}}",
                "indexRule": {"item": {"selector": ".item"}},
                "detailRule": {},
                "galleryRule": $galleryRule
              }
            }
        """.trimIndent()
        return RuleValidator.validate(ParsedRule.parse(json))
            .map { it.message }
            .filter { it.contains("galleryRule") }
    }

    @Test
    fun `单图规则没有 item 时不报错`() {
        val issues = galleryIssues(
            """{"image":{"selector":"img.main","function":"attr","param":"src"},"chapterPageUrl":"https://example.test/d/{urlPath:2}/{page:1}"}""",
        )
        assertTrue("单图规则不应报 galleryRule 错误：$issues", issues.isEmpty())
    }

    @Test
    fun `item 与 image 同时为空时报错`() {
        val issues = galleryIssues("{}")
        assertTrue("缺少 item 和 image 应报错：$issues", issues.any { it.contains("均为空") })
    }

    @Test
    fun `item 与 image 都存在时不报错`() {
        val issues = galleryIssues(
            """{"item":{"selector":".pages"},"image":{"selector":"this","function":"attr","param":"src"}}""",
        )
        assertTrue("正常规则不应报 galleryRule 错误：$issues", issues.isEmpty())
    }
}
