package app.mangaweave.rule

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ShareCodeTest {
    private val json = """{"schemaVersion":1,"site":{"name":"示例站","domain":"example.com","indexUrl":"https://example.com/latest/{page}"}}"""

    @Test
    fun roundTripShareCode() {
        val code = ShareCode.encode(json)
        assertTrue(code.startsWith(ShareCode.PREFIX))
        assertEquals(json, ShareCode.decode(code))
        assertEquals(json, ShareCode.decode("  $code  "))
    }

    @Test
    fun decodeDeepLink() {
        val code = ShareCode.encode(json)
        assertEquals(json, ShareCode.decode("mangaweave://import?d=$code"))
        assertEquals(json, ShareCode.decode("https://example.org/import?d=$code"))
    }

    @Test
    fun decodeRawJson() {
        assertEquals(json, ShareCode.decode(json))
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsGarbage() {
        ShareCode.decode("not-a-rule")
    }
}
