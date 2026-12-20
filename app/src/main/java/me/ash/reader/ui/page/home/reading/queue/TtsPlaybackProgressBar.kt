package me.ash.reader.ui.page.home.reading.queue

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

internal fun canSeekSegments(segmentCharCounts: List<Int>): Boolean = segmentCharCounts.size > 1

internal fun weightedProgressFraction(
    currentSegmentIndex: Int,
    segmentCharCounts: List<Int>,
    currentSegmentProgressFraction: Float = 0f,
): Float {
    if (!canSeekSegments(segmentCharCounts)) return 0f
    val totalChars = segmentCharCounts.sum().coerceAtLeast(1)
    val consumedChars = segmentCharCounts.take(currentSegmentIndex.coerceAtLeast(0)).sum()
    val currentSegmentChars = segmentCharCounts.getOrElse(currentSegmentIndex.coerceAtLeast(0)) { 0 }
    val currentChars = currentSegmentChars * currentSegmentProgressFraction.coerceIn(0f, 1f)
    return (consumedChars.toFloat() + currentChars) / totalChars.toFloat()
}

internal fun weightedSegmentIndexFromFraction(
    fraction: Float,
    segmentCharCounts: List<Int>,
): Int {
    if (!canSeekSegments(segmentCharCounts)) return 0
    val totalChars = segmentCharCounts.sum().coerceAtLeast(1)
    val targetChars = (fraction.coerceIn(0f, 1f) * totalChars).roundToInt()
    var accumulated = 0
    segmentCharCounts.forEachIndexed { index, count ->
        accumulated += count
        if (targetChars <= accumulated) return index
    }
    return segmentCharCounts.lastIndex
}

@Composable
internal fun PlaybackScrubBar(
    fraction: Float,
    enabled: Boolean,
    onSeekFraction: (Float) -> Unit,
    modifier: Modifier = Modifier,
    onDragFractionChange: ((Float?) -> Unit)? = null,
    trackHeight: Dp = 4.dp,
    thumbSize: Dp = 14.dp,
    touchHeight: Dp = 32.dp,
) {
    var isDragging by remember { mutableStateOf(false) }
    var draftFraction by remember { mutableFloatStateOf(0f) }
    var trackWidthPx by remember { mutableFloatStateOf(0f) }
    val clampedFraction = fraction.coerceIn(0f, 1f)
    val thumbRadiusPx = with(LocalDensity.current) { (thumbSize / 2).roundToPx() }

    LaunchedEffect(clampedFraction, isDragging) {
        if (!isDragging) draftFraction = clampedFraction
    }

    val displayedFraction = if (isDragging) draftFraction else clampedFraction
    val thumbOffsetPx =
        ((displayedFraction * trackWidthPx).roundToInt() - thumbRadiusPx)
            .coerceIn(0, (trackWidthPx.roundToInt() - thumbRadiusPx * 2).coerceAtLeast(0))
    val activeAlpha = if (enabled) 1f else 0.5f

    Box(
        modifier =
            modifier
                .fillMaxWidth()
                .height(touchHeight)
                .onSizeChanged { trackWidthPx = it.width.toFloat() }
                .pointerInput(enabled, trackWidthPx, onSeekFraction) {
                    if (!enabled || trackWidthPx <= 0f) return@pointerInput
                    detectTapGestures { offset: Offset ->
                        val target = (offset.x / trackWidthPx).coerceIn(0f, 1f)
                        onSeekFraction(target)
                    }
                }
                .draggable(
                    state =
                        rememberDraggableState { delta ->
                            if (!enabled || trackWidthPx <= 0f) return@rememberDraggableState
                            if (!isDragging) {
                                isDragging = true
                                draftFraction = clampedFraction
                            }
                            draftFraction = (draftFraction + delta / trackWidthPx).coerceIn(0f, 1f)
                            onDragFractionChange?.invoke(draftFraction)
                        },
                    orientation = Orientation.Horizontal,
                    enabled = enabled,
                    onDragStopped = {
                        val finalFraction = draftFraction.coerceIn(0f, 1f)
                        isDragging = false
                        onDragFractionChange?.invoke(null)
                        onSeekFraction(finalFraction)
                    },
                ),
        contentAlignment = Alignment.CenterStart,
    ) {
        Box(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .height(trackHeight)
                    .clip(RoundedCornerShape(999.dp))
                    .background(MaterialTheme.colorScheme.outlineVariant),
        )
        Box(
            modifier =
                Modifier
                    .fillMaxWidth(displayedFraction.coerceIn(0f, 1f))
                    .height(trackHeight)
                    .clip(RoundedCornerShape(999.dp))
                    .background(MaterialTheme.colorScheme.primary.copy(alpha = activeAlpha)),
        )
        Box(
            modifier =
                Modifier
                    .offset {
                        IntOffset(
                            x = thumbOffsetPx,
                            y = 0,
                        )
                    }
                    .size(thumbSize)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.primary.copy(alpha = activeAlpha))
                    .align(Alignment.CenterStart),
        )
    }
}

@Composable
internal fun TtsPlaybackProgressBar(
    currentSegmentIndex: Int,
    segmentCharCounts: List<Int>,
    onSeekToSegment: (Int) -> Unit,
    modifier: Modifier = Modifier,
    currentSegmentProgressFraction: Float = 0f,
) {
    val actualFraction =
        weightedProgressFraction(
            currentSegmentIndex = currentSegmentIndex,
            segmentCharCounts = segmentCharCounts,
            currentSegmentProgressFraction = currentSegmentProgressFraction,
        )
    PlaybackScrubBar(
        fraction = actualFraction,
        enabled = canSeekSegments(segmentCharCounts),
        onSeekFraction = { fraction ->
            onSeekToSegment(
                weightedSegmentIndexFromFraction(
                    fraction = fraction,
                    segmentCharCounts = segmentCharCounts,
                ),
            )
        },
        modifier = modifier,
        trackHeight = 4.dp,
        thumbSize = 12.dp,
        touchHeight = 24.dp,
    )
}
