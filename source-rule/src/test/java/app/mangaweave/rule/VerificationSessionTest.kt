package app.mangaweave.rule

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VerificationSessionTest {

    @Test
    fun `challenge detection treats any 403 and cf-mitigated challenge as verification required`() {
        assertTrue(RequestGuard.isVerificationChallenge(401, emptyMap()))
        assertTrue(RequestGuard.isVerificationChallenge(403, emptyMap()))
        assertTrue(
            RequestGuard.isVerificationChallenge(
                200,
                mapOf("cf-mitigated" to "challenge"),
            ),
        )
        assertTrue(
            RequestGuard.isVerificationChallenge(
                200,
                mapOf("CF-Mitigated" to "challenge; ray=abc"),
            ),
        )
        assertFalse(RequestGuard.isVerificationChallenge(200, emptyMap()))
        assertFalse(
            RequestGuard.isVerificationChallenge(
                200,
                mapOf("cf-mitigated" to "managed"),
            ),
        )
        assertFalse(RequestGuard.isVerificationChallenge(404, emptyMap()))
    }

    @Test
    fun `cookie merge keeps declared session cookies and lets verified values win`() {
        assertEquals(
            "night=0; cf_clearance=new; other=2",
            RequestGuard.mergeCookieHeaders(
                "night=0; cf_clearance=old",
                "cf_clearance=new; other=2",
            ),
        )
        assertEquals(null, RequestGuard.mergeCookieHeaders(null, " "))
    }

    @Test
    fun `engine sends verified UA and merged cookie on list requests`() = runBlocking {
        val fetcher = CapturingFetcher()
        val engine = RuleEngine(
            parsed = RuleParser.parse(ruleJson),
            fetcher = fetcher,
            cookie = "cf_clearance=from-jar",
            sessionHeaders = mapOf(
                "user-agent" to "Mozilla/5.0 (Linux; Android 13) RealWebView/139",
            ),
        )

        engine.list(1)

        val request = fetcher.requests.single()
        assertEquals(
            "Mozilla/5.0 (Linux; Android 13) RealWebView/139",
            request.headers["user-agent"],
        )
        assertEquals(
            "night=0; cf_clearance=from-jar",
            request.headers["cookie"],
        )
    }

    @Test
    fun `engine raises verification exception on 403 when browser fallback cannot pass`() = runBlocking {
        val engine = RuleEngine(
            parsed = RuleParser.parse(ruleJson),
            fetcher = object : HttpFetcher {
                override suspend fun fetch(request: FetchRequest): FetchResponse =
                    FetchResponse(request.url, 403, "<html>just a moment</html>")
            },
        )

        val error = try {
            engine.list(1)
            null
        } catch (t: Throwable) {
            t
        }

        assertTrue("expected VerificationRequiredException, was $error", error is VerificationRequiredException)
        assertEquals("verify", (error as RuleException).stage)
    }

    @Test
    fun `engine raises verification exception for cf-mitigated challenge header on 200`() = runBlocking {
        val engine = RuleEngine(
            parsed = RuleParser.parse(ruleJson),
            fetcher = object : HttpFetcher {
                override suspend fun fetch(request: FetchRequest): FetchResponse =
                    FetchResponse(
                        finalUrl = request.url,
                        status = 200,
                        body = "<html>just a moment</html>",
                        headers = mapOf("cf-mitigated" to "challenge"),
                    )
            },
        )

        val error = try {
            engine.list(1)
            null
        } catch (t: Throwable) {
            t
        }

        assertTrue("expected VerificationRequiredException, was $error", error is VerificationRequiredException)
    }

    private class CapturingFetcher : HttpFetcher {
        val requests = mutableListOf<FetchRequest>()

        override suspend fun fetch(request: FetchRequest): FetchResponse {
            requests += request
            return FetchResponse(
                finalUrl = request.url,
                status = 200,
                body = """
                    <html><body><div class="item">
                      <a href="/detail/1.html" title="测试">
                        <img src="/img/1.png">
                      </a>
                    </div></body></html>
                """.trimIndent(),
                contentType = "text/html",
            )
        }
    }

    private val ruleJson = """
        {
          "schemaVersion": 1,
          "site": {
            "name": "VerifyFixture",
            "domain": "fixture.test",
            "indexUrl": "https://fixture.test/list/{page:1}/",
            "headers": {"user-agent": "RuleUA", "cookie": "night=0"},
            "indexRule": {
              "item": {"selector": ".item"},
              "title": {"selector": "a", "function": "attr", "param": "title"},
              "cover": {"selector": "img", "function": "attr", "param": "src"},
              "url": {"selector": "a", "function": "attr", "param": "href"}
            }
          }
        }
    """.trimIndent()
}
