package com.example.piliplus.feature.player

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.unit.Velocity
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

class FavoriteSheetTest {
    @Test fun portraitExpandsBeforeScrollingAndShrinksOnlyAfterTheListReachesTheTop() = runBlocking {
        val sheet = FavoriteSheetScroll(1000f, landscape = false, minFling = 50f)
        val drag = NestedScrollSource.UserInput
        assertEquals(700f, sheet.height, 0f)
        assertEquals(Offset(0f, -300f), sheet.onPreScroll(Offset(15f, -350f), drag))
        assertEquals(1000f, sheet.height, 0f)
        assertEquals(Velocity.Zero, sheet.onPreFling(Velocity(0f, -200f)))
        assertEquals(Offset.Zero, sheet.onPreScroll(Offset(0f, 250f), drag))
        assertEquals(Offset(0f, 200f), sheet.onPostScroll(Offset(0f, 50f), Offset(0f, 200f), drag))
        sheet.onPostFling(Velocity.Zero, Velocity.Zero)
        assertEquals(700f, sheet.target)
    }

    @Test fun flingSnapsInTheDragDirectionAndCanDismissBelowSeventyPercent() = runBlocking {
        val sheet = FavoriteSheetScroll(1000f, landscape = false, minFling = 50f)
        sheet.drag(-40f)
        assertEquals(Velocity(0f, -200f), sheet.onPreFling(Velocity(12f, -200f)))
        sheet.onPostFling(Velocity.Zero, Velocity.Zero)
        assertEquals(1000f, sheet.target)
        sheet.drag(80f)
        sheet.settle(200f)
        assertEquals(0f, sheet.target)
    }

    @Test fun landscapeHasOnlyFullAndClosedStops() {
        val sheet = FavoriteSheetScroll(1000f, landscape = true, minFling = 50f)
        assertEquals(1000f, sheet.height, 0f)
        sheet.drag(300f)
        sheet.settle(0f)
        assertEquals(1000f, sheet.target)
        sheet.drag(300f)
        sheet.settle(0f)
        assertEquals(0f, sheet.target)
    }
}
