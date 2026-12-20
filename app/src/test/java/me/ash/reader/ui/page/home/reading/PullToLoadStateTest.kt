package me.ash.reader.ui.page.home.reading

import androidx.compose.animation.core.spring
import androidx.compose.runtime.mutableStateOf
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PullToLoadStateTest {

    private fun createState(
        threshold: Float = 100f,
        requireFreshPullAtEdge: Boolean = false,
        edgeScrollSlopPx: Float = 12f,
        onLoadPrevious: (() -> Unit)? = null,
        onLoadNext: (() -> Unit)? = null,
    ): PullToLoadState =
        PullToLoadState(
            animationScope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined),
            onLoadPrevious = mutableStateOf(onLoadPrevious),
            onLoadNext = mutableStateOf(onLoadNext),
            snapAnimationSpec = spring(),
            threshold = threshold,
            requireFreshPullAtEdge = requireFreshPullAtEdge,
            edgeScrollSlopPx = edgeScrollSlopPx,
        )

    @Test
    fun defaultModeAllowsOverscrollAfterContentScroll() {
        var nextCalls = 0
        val state =
            createState(
                requireFreshPullAtEdge = false,
                onLoadNext = { nextCalls++ },
            )

        state.onPostScroll(consumedY = -50f, availableY = 0f)
        state.onPostScroll(consumedY = 0f, availableY = -120f)

        assertEquals(PullToLoadState.Status.PulledUp, state.status)
        state.onRelease()
        assertEquals(1, nextCalls)
    }

    @Test
    fun freshPullModeBlocksSameGestureOverscrollThenAllowsNextGesture() {
        var nextCalls = 0
        val state =
            createState(
                requireFreshPullAtEdge = true,
                edgeScrollSlopPx = 12f,
                onLoadNext = { nextCalls++ },
            )

        state.onPostScroll(consumedY = -50f, availableY = 0f)
        val blocked = state.onPostScroll(consumedY = -10f, availableY = -150f)

        assertEquals(0f, blocked, 0f)
        assertEquals(PullToLoadState.Status.Idle, state.status)
        state.onRelease()
        assertEquals(0, nextCalls)
        assertTrue(state.isSettled)

        state.onPostScroll(consumedY = 0f, availableY = -120f)
        assertEquals(PullToLoadState.Status.PulledUp, state.status)
        state.onRelease()
        assertEquals(1, nextCalls)
    }

    @Test
    fun freshPullModeToleratesSubSlopConsumedScroll() {
        var nextCalls = 0
        val state =
            createState(
                requireFreshPullAtEdge = true,
                edgeScrollSlopPx = 12f,
                onLoadNext = { nextCalls++ },
            )

        state.onPostScroll(consumedY = -2f, availableY = -120f)

        assertEquals(PullToLoadState.Status.PulledUp, state.status)
        state.onRelease()
        assertEquals(1, nextCalls)
    }

    @Test
    fun freshPullModeBlocksAfterPullingBackIntoContent() {
        var nextCalls = 0
        val state =
            createState(
                requireFreshPullAtEdge = true,
                edgeScrollSlopPx = 12f,
                onLoadNext = { nextCalls++ },
            )

        state.onPostScroll(consumedY = 0f, availableY = -40f)
        state.onPullBack(40f)
        state.onPostScroll(consumedY = 30f, availableY = 0f)
        val blocked = state.onPostScroll(consumedY = 0f, availableY = -150f)

        assertEquals(0f, blocked, 0f)
        assertEquals(PullToLoadState.Status.Idle, state.status)
        state.onRelease()
        assertEquals(0, nextCalls)
    }

    @Test
    fun freshPullModeProtectsTopEdgeSymmetrically() {
        var previousCalls = 0
        val state =
            createState(
                requireFreshPullAtEdge = true,
                edgeScrollSlopPx = 12f,
                onLoadPrevious = { previousCalls++ },
            )

        state.onPostScroll(consumedY = 60f, availableY = 0f)
        val blocked = state.onPostScroll(consumedY = 0f, availableY = 150f)

        assertEquals(0f, blocked, 0f)
        assertEquals(PullToLoadState.Status.Idle, state.status)
        state.onRelease()
        assertEquals(0, previousCalls)

        state.onPostScroll(consumedY = 0f, availableY = 120f)
        assertEquals(PullToLoadState.Status.PulledDown, state.status)
        state.onRelease()
        assertEquals(1, previousCalls)
    }

    @Test
    fun freshPullModeCancelsActiveSnapBackSoOvershootCannotBypassGuard() {
        var previousCalls = 0
        val state =
            PullToLoadState(
                animationScope = CoroutineScope(SupervisorJob() + kotlinx.coroutines.Dispatchers.Default),
                onLoadPrevious = mutableStateOf({ previousCalls++ }),
                onLoadNext = mutableStateOf(null),
                snapAnimationSpec = spring(dampingRatio = 0.5f, stiffness = 50f),
                threshold = 100f,
                requireFreshPullAtEdge = true,
                edgeScrollSlopPx = 12f,
            )

        state.onPostScroll(consumedY = 0f, availableY = 30f)
        state.onRelease() // launches snap-back animation
        state.onPostScroll(consumedY = 50f, availableY = 0f)
        val blocked = state.onPostScroll(consumedY = 0f, availableY = 150f)

        assertEquals(0f, blocked, 0f)
        assertEquals(PullToLoadState.Status.Idle, state.status)
        state.onRelease()
        assertEquals(0, previousCalls)
    }
}
