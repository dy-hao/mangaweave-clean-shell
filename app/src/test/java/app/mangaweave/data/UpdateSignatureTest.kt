package app.mangaweave.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class UpdateSignatureTest {

    private fun previous(
        entryId: Long = 1L,
        via: String = "server",
        ruleVersion: Long = 10L,
        count: Int = 100,
        signature: String = "sig-100",
        newCount: Int = 0,
    ) = WorkUpdateRow(
        workId = "w1",
        entryId = entryId,
        chapterCount = count,
        signature = signature,
        ruleVersion = ruleVersion,
        newCount = newCount,
        via = via,
    )

    @Test
    fun signatureIsStableAndSensitive() {
        val first = UpdateSignature.of(10, listOf("a", "b", "c"))
        assertEquals(first, UpdateSignature.of(10, listOf("a", "b", "c")))
        assertNotEquals(first, UpdateSignature.of(11, listOf("a", "b", "c")))
        assertNotEquals(first, UpdateSignature.of(10, listOf("a", "b", "d")))
    }

    @Test
    fun firstCheckOnlyBuildsBaseline() {
        assertEquals(
            0,
            UpdateSignature.delta(null, 1L, "server", 10L, 100, "sig-100"),
        )
    }

    @Test
    fun switchedEntryOrChannelDoesNotReportUpdate() {
        assertEquals(0, UpdateSignature.delta(previous(entryId = 2L), 1L, "server", 10L, 120, "sig-120"))
        assertEquals(0, UpdateSignature.delta(previous(via = "local"), 1L, "server", 10L, 120, "sig-120"))
        assertEquals(0, UpdateSignature.delta(previous(ruleVersion = 9L), 1L, "server", 10L, 120, "sig-120"))
    }

    @Test
    fun countIncreaseReportsDelta() {
        assertEquals(5, UpdateSignature.delta(previous(), 1L, "server", 10L, 105, "sig-105"))
    }

    @Test
    fun sameCountDifferentSignatureReportsOne() {
        assertEquals(1, UpdateSignature.delta(previous(), 1L, "server", 10L, 100, "sig-new"))
    }

    @Test
    fun unchangedReportsZero() {
        assertEquals(0, UpdateSignature.delta(previous(), 1L, "server", 10L, 100, "sig-100"))
    }
}
