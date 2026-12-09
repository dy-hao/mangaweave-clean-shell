package app.mangaweave.ui.screens

import org.junit.Assert.assertEquals
import org.junit.Test

class VerifyStartUrlTest {

    @Test
    fun `page one placeholder becomes a real first page url`() {
        assertEquals(
            "https://example.test/list/1/",
            verificationStartUrl("https://example.test/list/{page:1}/"),
        )
    }

    @Test
    fun `other placeholders are removed with android icu compatible regex`() {
        assertEquals(
            "https://example.test/a//b",
            verificationStartUrl("https://example.test/a/{keyword}/b"),
        )
        assertEquals("", verificationStartUrl(null))
        assertEquals("", verificationStartUrl("  "))
    }
}
