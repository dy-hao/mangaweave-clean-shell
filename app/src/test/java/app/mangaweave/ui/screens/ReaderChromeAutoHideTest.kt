package app.mangaweave.ui.screens

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReaderChromeAutoHideTest {

    @Test
    fun onlyExplicitInteractionResetsIdleDeadline() {
        val deadline = readerChromeDeadline(
            now = 1_000L,
            previousDeadline = 0L,
            reset = true,
            timeoutMs = 5_000L,
        )
        assertEquals(6_000L, deadline)
        assertEquals(
            6_000L,
            readerChromeDeadline(now = 2_000L, previousDeadline = deadline, reset = false),
        )
        assertEquals(
            7_000L,
            readerChromeDeadline(now = 2_000L, previousDeadline = deadline, reset = true),
        )
    }

    @Test
    fun hidesOnlyOnceAtDeadlineAndOnlyWhileVisible() {
        assertTrue(readerChromeShouldHide(now = 6_000L, deadline = 6_000L, chromeVisible = true))
        assertFalse(readerChromeShouldHide(now = 5_999L, deadline = 6_000L, chromeVisible = true))
        assertFalse(readerChromeShouldHide(now = 7_000L, deadline = 6_000L, chromeVisible = false))
    }

    @Test
    fun autoHideTimeoutIsFiveSeconds() {
        assertEquals(5_000L, READER_CHROME_AUTO_HIDE_MS)
    }

    @Test
    fun topInsetUsesLargestRealCutoutStatusAndRoundedCornerValue() {
        assertEquals(96, readerTopSafeInsetPx(statusBar = 72, cutout = 80, roundedCorner = 96))
        assertEquals(80, readerTopSafeInsetPx(statusBar = 72, cutout = 80, roundedCorner = 40))
    }

    @Test
    fun topInsetFallsBackThroughEveryRealSource() {
        assertEquals(72, readerTopSafeInsetPx(statusBar = 72, cutout = 0, roundedCorner = 0))
        assertEquals(80, readerTopSafeInsetPx(statusBar = 0, cutout = 80, roundedCorner = 0))
        assertEquals(96, readerTopSafeInsetPx(statusBar = 0, cutout = 0, roundedCorner = 96))
    }

    @Test
    fun systemStatusBarFollowsImmersiveModeOrAutoHiddenChrome() {
        assertTrue(readerStatusBarHidden(immersive = true, autoHideChrome = false, chromeVisible = true))
        assertTrue(readerStatusBarHidden(immersive = false, autoHideChrome = true, chromeVisible = false))
        assertFalse(readerStatusBarHidden(immersive = false, autoHideChrome = true, chromeVisible = true))
        assertFalse(readerStatusBarHidden(immersive = false, autoHideChrome = false, chromeVisible = false))
    }

    @Test
    fun overlayOnlyAddsInsetNotAlreadyAppliedByContentLayer() {
        assertEquals(0, readerTopOverlayAdjustmentPx(target = 72, alreadyApplied = 72))
        assertEquals(24, readerTopOverlayAdjustmentPx(target = 96, alreadyApplied = 72))
        assertEquals(0, readerTopOverlayAdjustmentPx(target = 72, alreadyApplied = 96))
    }
}
