package me.ash.reader.ui.component.base

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.unit.Velocity

/**
 * Prevents leftover upward scroll/fling deltas (negative Y) from bubbling out of
 * scrollable children into Material 3's ModalBottomSheet nested scroll connection,
 * which can trigger spring bounce/oscillation when already expanded (Material 3 1.4.x).
 * Downward deltas (positive Y) pass through untouched so swipe-down-to-dismiss works normally.
 */
internal class BottomSheetUpwardOverscrollConnection : NestedScrollConnection {
    override fun onPostScroll(
        consumed: Offset,
        available: Offset,
        source: NestedScrollSource,
    ): Offset = if (available.y < 0f) Offset(x = 0f, y = available.y) else Offset.Zero

    override suspend fun onPostFling(
        consumed: Velocity,
        available: Velocity,
    ): Velocity = if (available.y < 0f) Velocity(x = 0f, y = available.y) else Velocity.Zero
}

@Composable
fun Modifier.consumeBottomSheetUpwardOverscroll(): Modifier {
    val connection = remember { BottomSheetUpwardOverscrollConnection() }
    return this.nestedScroll(connection)
}
