package me.ash.reader.ui.component.base

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp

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

private val SharedBottomSheetUpwardOverscrollConnection = BottomSheetUpwardOverscrollConnection()

fun Modifier.consumeBottomSheetUpwardOverscroll(): Modifier =
    this.nestedScroll(SharedBottomSheetUpwardOverscrollConnection)

@Composable
fun rememberBottomSheetMaxHeight(
    fraction: Float = 0.82f,
    fallback: Dp = 560.dp,
): Dp {
    val containerHeightPx = LocalWindowInfo.current.containerSize.height
    return with(LocalDensity.current) {
        if (containerHeightPx > 0) {
            (containerHeightPx * fraction).toDp()
        } else {
            fallback
        }
    }
}
