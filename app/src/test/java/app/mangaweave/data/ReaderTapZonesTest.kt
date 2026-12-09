package app.mangaweave.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReaderTapZonesTest {

    @Test
    fun defaultNineZoneLayoutMatchesSuppliedDiagram() {
        val zones = ReaderTapZones()

        assertEquals(ReaderTapAction.PREV, zones.tapAt(50f, 200f, 1000f, 2000f))
        assertEquals(ReaderTapAction.PREV, zones.tapAt(500f, 200f, 1000f, 2000f))
        assertEquals(ReaderTapAction.NEXT, zones.tapAt(950f, 200f, 1000f, 2000f))

        assertEquals(ReaderTapAction.PREV, zones.tapAt(50f, 1000f, 1000f, 2000f))
        assertEquals(ReaderTapAction.TOGGLE_CHROME, zones.tapAt(500f, 1000f, 1000f, 2000f))
        assertEquals(ReaderTapAction.NEXT, zones.tapAt(950f, 1000f, 1000f, 2000f))

        assertEquals(ReaderTapAction.PREV, zones.tapAt(50f, 1800f, 1000f, 2000f))
        assertEquals(ReaderTapAction.NEXT, zones.tapAt(500f, 1800f, 1000f, 2000f))
        assertEquals(ReaderTapAction.NEXT, zones.tapAt(950f, 1800f, 1000f, 2000f))
    }

    @Test
    fun longPressOnlyCenterOpensMenuAndOtherZonesDoNothing() {
        val zones = ReaderTapZones()

        assertEquals(ReaderLongPressAction.NONE, zones.longPressAt(50f, 200f, 1000f, 2000f))
        assertEquals(ReaderLongPressAction.NONE, zones.longPressAt(500f, 200f, 1000f, 2000f))
        assertEquals(ReaderLongPressAction.NONE, zones.longPressAt(950f, 200f, 1000f, 2000f))
        assertEquals(ReaderLongPressAction.NONE, zones.longPressAt(50f, 1000f, 1000f, 2000f))
        assertEquals(ReaderLongPressAction.SHOW_MENU, zones.longPressAt(500f, 1000f, 1000f, 2000f))
        assertEquals(ReaderLongPressAction.NONE, zones.longPressAt(950f, 1000f, 1000f, 2000f))
        assertEquals(ReaderLongPressAction.NONE, zones.longPressAt(50f, 1800f, 1000f, 2000f))
        assertEquals(ReaderLongPressAction.NONE, zones.longPressAt(500f, 1800f, 1000f, 2000f))
        assertEquals(ReaderLongPressAction.NONE, zones.longPressAt(950f, 1800f, 1000f, 2000f))
    }

    @Test
    fun rtlMirrorsPhysicalColumnsAndCenterLongPressStaysInCenter() {
        val rtl = ReaderTapZones().effective(ReadingDirection.RTL)

        assertEquals(ReaderTapAction.NEXT, rtl.tapAt(50f, 200f, 1000f, 2000f))
        assertEquals(ReaderTapAction.PREV, rtl.tapAt(500f, 200f, 1000f, 2000f))
        assertEquals(ReaderTapAction.PREV, rtl.tapAt(950f, 200f, 1000f, 2000f))
        assertEquals(ReaderTapAction.NEXT, rtl.tapAt(50f, 1000f, 1000f, 2000f))
        assertEquals(ReaderTapAction.TOGGLE_CHROME, rtl.tapAt(500f, 1000f, 1000f, 2000f))
        assertEquals(ReaderTapAction.PREV, rtl.tapAt(950f, 1000f, 1000f, 2000f))
        assertEquals(ReaderTapAction.NEXT, rtl.tapAt(50f, 1800f, 1000f, 2000f))
        assertEquals(ReaderTapAction.NEXT, rtl.tapAt(500f, 1800f, 1000f, 2000f))
        assertEquals(ReaderTapAction.PREV, rtl.tapAt(950f, 1800f, 1000f, 2000f))
        assertEquals(
            ReaderLongPressAction.SHOW_MENU,
            rtl.longPressAt(500f, 1000f, 1000f, 2000f),
        )
    }

    @Test
    fun legacyThreeColumnCustomMappingStillAppliesToAllRows() {
        val customized = ReaderTapZones(
            left = ReaderTapAction.NEXT,
            center = ReaderTapAction.NONE,
            right = ReaderTapAction.PREV,
            customized = true,
        ).effective(ReadingDirection.RTL)

        assertTrue(customized.customized)
        assertEquals(ReaderTapAction.NEXT, customized.tapAt(50f, 200f, 1000f, 2000f))
        assertEquals(ReaderTapAction.NEXT, customized.tapAt(50f, 1800f, 1000f, 2000f))
        assertEquals(ReaderTapAction.NONE, customized.tapAt(500f, 200f, 1000f, 2000f))
        assertEquals(ReaderTapAction.NONE, customized.tapAt(500f, 1000f, 1000f, 2000f))
        assertEquals(ReaderTapAction.NONE, customized.tapAt(500f, 1800f, 1000f, 2000f))
        assertEquals(ReaderTapAction.PREV, customized.tapAt(950f, 200f, 1000f, 2000f))
        assertEquals(ReaderTapAction.PREV, customized.tapAt(950f, 1800f, 1000f, 2000f))
    }

    @Test
    fun oldFourArgumentConstructorAndThreeZoneEditorRemainCompatible() {
        @Suppress("DEPRECATION")
        val legacy = ReaderTapZones(
            ReaderTapAction.PREV,
            ReaderTapAction.TOGGLE_CHROME,
            ReaderTapAction.NEXT,
            false,
        )

        assertEquals(ReaderTapAction.PREV, legacy.actionFor(ReaderTapZone.LEFT))
        assertEquals(ReaderTapAction.TOGGLE_CHROME, legacy.actionFor(ReaderTapZone.CENTER))
        assertEquals(ReaderTapAction.NEXT, legacy.actionFor(ReaderTapZone.RIGHT))
        assertEquals(ReaderTapAction.NONE, ReaderTapAction.NONE)
        assertFalse(legacy.customized)
    }
}
