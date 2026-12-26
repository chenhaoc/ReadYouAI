package me.ash.reader.ui.component.base

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.unit.Velocity
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

class BottomSheetUpwardOverscrollConnectionTest {

    private val connection = BottomSheetUpwardOverscrollConnection()

    @Test
    fun onPostScroll_consumesOnlyNegativeVerticalOverscroll() {
        val upward =
            connection.onPostScroll(
                consumed = Offset.Zero,
                available = Offset(x = 12f, y = -48f),
                source = NestedScrollSource.UserInput,
            )
        assertEquals(Offset(x = 0f, y = -48f), upward)

        val downward =
            connection.onPostScroll(
                consumed = Offset.Zero,
                available = Offset(x = 12f, y = 48f),
                source = NestedScrollSource.UserInput,
            )
        assertEquals(Offset.Zero, downward)
    }

    @Test
    fun onPostFling_consumesOnlyNegativeVerticalVelocity() = runTest {
        val upward =
            connection.onPostFling(
                consumed = Velocity.Zero,
                available = Velocity(x = 100f, y = -1200f),
            )
        assertEquals(Velocity(x = 0f, y = -1200f), upward)

        val downward =
            connection.onPostFling(
                consumed = Velocity.Zero,
                available = Velocity(x = 100f, y = 1200f),
            )
        assertEquals(Velocity.Zero, downward)
    }
}
