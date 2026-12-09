package app.mangaweave.data

import org.junit.Assert.assertEquals
import org.junit.Test

class ReaderAutoTurnIntervalTest {

    @Test
    fun sliderMapsSecondsToTenthsOfSecond() {
        assertEquals(30, readerAutoTurnIntervalTenths(3_000))
        assertEquals(55, readerAutoTurnIntervalTenths(5_500))
        assertEquals(300, readerAutoTurnIntervalTenths(30_000))
        assertEquals(5_500, readerAutoTurnIntervalMs(55))
    }

    @Test
    fun arbitraryValuesAreClampedAndRoundedToOneDecimal() {
        assertEquals(3_000, normalizeAutoTurnIntervalMs(0))
        assertEquals(30_000, normalizeAutoTurnIntervalMs(99_000))
        assertEquals(5_500, normalizeAutoTurnIntervalMs(5_540))
        assertEquals(5_600, normalizeAutoTurnIntervalMs(5_560))
        assertEquals(7_300, normalizeAutoTurnIntervalMs(7_300))
    }

    @Test
    fun legacyPresetValuesRemainValid() {
        listOf(3, 5, 8, 10).forEach { seconds ->
            assertEquals(seconds * 1_000, normalizeAutoTurnIntervalMs(seconds * 1_000))
        }
    }

    @Test
    fun missingPreferenceUsesFiveSecondsInsteadOfLegacyDefaultMigration() {
        assertEquals(5_000, decodeAutoTurnIntervalMs(raw = null, schema = 1))
    }

    @Test
    fun storageDistinguishesLegacySecondsAndCurrentMilliseconds() {
        assertEquals(8_000, decodeAutoTurnIntervalMs(raw = 8, schema = 1))
        assertEquals(7_300, decodeAutoTurnIntervalMs(raw = 7_300, schema = 2))
        assertEquals(5_000, decodeAutoTurnIntervalMs(raw = 5_000, schema = 1))
        assertEquals(30_000, decodeAutoTurnIntervalMs(raw = 30, schema = 1))
    }
}
