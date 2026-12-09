package app.mangaweave.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ReaderTapCellCustomizationTest {

    private val width = 1080f
    private val height = 1800f

    private fun x(cell: ReaderTapCell): Float = cell.column * width / 3f + width / 6f
    private fun y(cell: ReaderTapCell): Float = cell.row * height / 3f + height / 6f

    @Test
    fun everyCellRunsItsOwnTapAndLongPressAction() {
        var zones = ReaderTapZones()
        val taps = ReaderTapCell.entries.associateWith { cell ->
            ReaderTapAction.entries[cell.ordinal % ReaderTapAction.entries.size]
        }
        ReaderTapCell.entries.forEach { cell ->
            zones = zones.withCellTap(cell, taps.getValue(cell))
        }
        ReaderTapCell.entries.forEach { cell ->
            val longPress = if (cell == ReaderTapCell.TOP_LEFT) {
                ReaderLongPressAction.NONE
            } else {
                ReaderLongPressAction.SHOW_MENU
            }
            zones = zones.withCellLongPress(cell, longPress)
        }

        assertTrue(zones.customized)
        ReaderTapCell.entries.forEach { cell ->
            assertEquals(taps.getValue(cell), zones.tapAt(x(cell), y(cell), width, height))
            val expectedLong = if (cell == ReaderTapCell.TOP_LEFT) {
                ReaderLongPressAction.NONE
            } else {
                ReaderLongPressAction.SHOW_MENU
            }
            assertEquals(expectedLong, zones.longPressAt(x(cell), y(cell), width, height))
        }
    }

    @Test
    fun firstEditFreezesTheCurrentlyMirroredRtlLayout() {
        val rtlDefault = ReaderTapZones().effective(ReadingDirection.RTL)
        val edited = rtlDefault
            .withCellTap(ReaderTapCell.TOP_LEFT, ReaderTapAction.NONE)
            .withCellLongPress(ReaderTapCell.TOP_RIGHT, ReaderLongPressAction.SHOW_MENU)

        assertTrue(edited.customized)
        val reproducedAfterAnotherRtlPass = edited.effective(ReadingDirection.RTL)
        assertEquals(ReaderTapAction.NONE, reproducedAfterAnotherRtlPass.cellActions(ReaderTapCell.TOP_LEFT).tap)
        assertEquals(ReaderTapAction.PREV, reproducedAfterAnotherRtlPass.cellActions(ReaderTapCell.TOP_RIGHT).tap)
        assertEquals(ReaderTapAction.NEXT, reproducedAfterAnotherRtlPass.cellActions(ReaderTapCell.BOTTOM_LEFT).tap)
        assertEquals(
            ReaderLongPressAction.SHOW_MENU,
            reproducedAfterAnotherRtlPass.cellActions(ReaderTapCell.TOP_RIGHT).longPress,
        )
    }

    @Test
    fun legacyThreeColumnValuesExpandToAllThreeRowsWithoutLoss() {
        val migrated = ReaderTapZones.migrateLegacy(
            left = ReaderTapAction.NEXT,
            center = ReaderTapAction.NONE,
            right = ReaderTapAction.PREV,
        )

        assertTrue(migrated.customized)
        listOf(ReaderTapCell.TOP_LEFT, ReaderTapCell.MIDDLE_LEFT, ReaderTapCell.BOTTOM_LEFT).forEach {
            assertEquals(ReaderTapAction.NEXT, migrated.cellActions(it).tap)
        }
        listOf(ReaderTapCell.TOP_CENTER, ReaderTapCell.MIDDLE_CENTER, ReaderTapCell.BOTTOM_CENTER).forEach {
            assertEquals(ReaderTapAction.NONE, migrated.cellActions(it).tap)
        }
        listOf(ReaderTapCell.TOP_RIGHT, ReaderTapCell.MIDDLE_RIGHT, ReaderTapCell.BOTTOM_RIGHT).forEach {
            assertEquals(ReaderTapAction.PREV, migrated.cellActions(it).tap)
        }
        assertEquals(
            ReaderLongPressAction.SHOW_MENU,
            migrated.cellActions(ReaderTapCell.MIDDLE_CENTER).longPress,
        )
    }

    @Test
    fun cellAtUsesRowAndColumnThirds() {
        assertEquals(ReaderTapCell.TOP_LEFT, ReaderTapCell.at(50f, 50f, width, height))
        assertEquals(ReaderTapCell.TOP_CENTER, ReaderTapCell.at(540f, 50f, width, height))
        assertEquals(ReaderTapCell.TOP_RIGHT, ReaderTapCell.at(1030f, 50f, width, height))
        assertEquals(ReaderTapCell.MIDDLE_LEFT, ReaderTapCell.at(50f, 900f, width, height))
        assertEquals(ReaderTapCell.MIDDLE_CENTER, ReaderTapCell.at(540f, 900f, width, height))
        assertEquals(ReaderTapCell.MIDDLE_RIGHT, ReaderTapCell.at(1030f, 900f, width, height))
        assertEquals(ReaderTapCell.BOTTOM_LEFT, ReaderTapCell.at(50f, 1750f, width, height))
        assertEquals(ReaderTapCell.BOTTOM_CENTER, ReaderTapCell.at(540f, 1750f, width, height))
        assertEquals(ReaderTapCell.BOTTOM_RIGHT, ReaderTapCell.at(1030f, 1750f, width, height))
    }
}
