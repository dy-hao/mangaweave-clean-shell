package app.mangaweave.rule

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VerificationSnapshotTest {

    @Test
    fun `verification snapshot requires clearance cookie and UA`() {
        val snapshot = VerificationSnapshot(
            cookie = "cf_clearance=abc; other=1",
            userAgent = "Mozilla/5.0 Real",
            verifiedAt = 100L,
        )
        assertTrue(snapshot.hasClearance())
        assertTrue(snapshot.usableAt(now = 200L, ttlMs = 1000L))
        assertFalse(snapshot.usableAt(now = 1300L, ttlMs = 1000L))
        assertFalse(
            VerificationSnapshot(cookie = "other=1", userAgent = "UA", verifiedAt = 1)
                .hasClearance(),
        )
        assertFalse(
            VerificationSnapshot(cookie = "cf_clearance=abc", userAgent = " ", verifiedAt = 1)
                .isComplete,
        )
    }

    @Test
    fun `domain matching includes subdomains but not lookalike hosts`() {
        assertTrue(VerificationSnapshot.matchesDomain("m.example.test", "example.test"))
        assertTrue(VerificationSnapshot.matchesDomain("example.test", "m.example.test"))
        assertFalse(VerificationSnapshot.matchesDomain("evil-example.test", "example.test"))
        assertFalse(VerificationSnapshot.matchesDomain("other.test", "example.test"))
        assertFalse(VerificationSnapshot.matchesDomain("", "example.test"))
        assertTrue(VerificationSnapshot.sameSite("www.example.test", "m.example.test"))
        assertFalse(VerificationSnapshot.sameSite("img.cdn.test", "m.example.test"))
    }
}
