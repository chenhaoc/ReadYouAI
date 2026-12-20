package me.ash.reader.ui.page.home.reading

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.automirrored.rounded.PlaylistAdd
import androidx.compose.material.icons.automirrored.rounded.PlaylistAddCheck
import androidx.compose.material.icons.rounded.FastForward
import androidx.compose.material.icons.rounded.FastRewind
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.height
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import me.ash.reader.R
import me.ash.reader.infrastructure.android.ttsqueue.TtsQueuePlaybackState
import me.ash.reader.infrastructure.android.ttsqueue.TtsSleepTimerOption
import me.ash.reader.infrastructure.android.ttsqueue.TtsSleepTimerState
import me.ash.reader.infrastructure.html.EmbeddedAudioHtmlProcessor
import me.ash.reader.ui.page.home.reading.queue.AudioPlaybackTimelineRow
import me.ash.reader.ui.page.home.reading.queue.AudioSpeedDropdown
import me.ash.reader.ui.page.home.reading.queue.TtsSleepTimerDropdown

@Composable
fun EmbeddedAudioCard(
    tracks: List<EmbeddedAudioHtmlProcessor.EmbeddedAudioTrack>,
    selectedTrackIndex: Int,
    onSelectTrack: (Int) -> Unit,
    playbackState: TtsQueuePlaybackState,
    isActiveTrack: Boolean,
    isInPlaylist: Boolean,
    positionMs: Long,
    durationMs: Long,
    playbackSpeed: Float,
    sleepTimer: TtsSleepTimerState = TtsSleepTimerState(),
    onTogglePlay: () -> Unit,
    onSeekToMs: (Long) -> Unit,
    onSkipBackward: () -> Unit,
    onSkipForward: () -> Unit,
    onSelectSpeed: (Float) -> Unit,
    onSelectSleepTimer: (TtsSleepTimerOption) -> Unit = {},
    onAddToPlaylist: () -> Unit,
    onOpenAudioSource: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val safeIndex = selectedTrackIndex.coerceIn(0, (tracks.size - 1).coerceAtLeast(0))
    val selectedTrack = tracks.getOrNull(safeIndex) ?: return
    val effectivePlaybackState = if (isActiveTrack) playbackState else TtsQueuePlaybackState.Idle
    val isPreparing = effectivePlaybackState == TtsQueuePlaybackState.Preparing
    val isPlaying = effectivePlaybackState == TtsQueuePlaybackState.Reading
    val isError = effectivePlaybackState == TtsQueuePlaybackState.Error

    DisableSelection {
        Surface(
            modifier = modifier.fillMaxWidth().padding(top = 12.dp),
            shape = MaterialTheme.shapes.extraLarge,
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            tonalElevation = 1.dp,
        ) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.GraphicEq,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(20.dp),
                    )
                    Spacer(modifier = Modifier.width(10.dp))
                    Text(
                        text =
                            selectedTrack.title
                                ?: if (tracks.size > 1) {
                                    stringResource(id = R.string.embedded_audio_track_index, safeIndex + 1)
                                } else {
                                    stringResource(id = R.string.embedded_audio)
                                },
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    IconButton(
                        onClick = onAddToPlaylist,
                        modifier = Modifier.size(40.dp),
                    ) {
                        Icon(
                            imageVector =
                                if (isInPlaylist) {
                                    Icons.AutoMirrored.Rounded.PlaylistAddCheck
                                } else {
                                    Icons.AutoMirrored.Rounded.PlaylistAdd
                                },
                            contentDescription =
                                stringResource(
                                    id =
                                        if (isInPlaylist) {
                                            R.string.embedded_audio_already_in_playlist
                                        } else {
                                            R.string.embedded_audio_added_to_playlist
                                        },
                                ),
                            tint =
                                if (isInPlaylist) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                            modifier = Modifier.size(20.dp),
                        )
                    }
                    IconButton(
                        onClick = { onOpenAudioSource(selectedTrack.url) },
                        modifier = Modifier.size(40.dp),
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.OpenInNew,
                            contentDescription = stringResource(id = R.string.embedded_audio_open_source),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(19.dp),
                        )
                    }
                }

                if (tracks.size > 1) {
                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        tracks.forEachIndexed { index, track ->
                            FilterChip(
                                selected = index == safeIndex,
                                onClick = { onSelectTrack(index) },
                                label = {
                                    Text(
                                        text =
                                            track.title
                                                ?: stringResource(
                                                    id = R.string.embedded_audio_track_index,
                                                    index + 1,
                                                ),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                },
                            )
                        }
                    }
                }

                AudioPlaybackTimelineRow(
                    positionMs = positionMs,
                    durationMs = durationMs,
                    onSeekToMs = onSeekToMs,
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    AudioSpeedDropdown(
                        speed = playbackSpeed,
                        onSelectSpeed = onSelectSpeed,
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    TtsSleepTimerDropdown(
                        sleepTimer = sleepTimer,
                        enabled = isActiveTrack,
                        onSelect = onSelectSleepTimer,
                    )
                }

                val rewindDesc = stringResource(id = R.string.embedded_audio_rewind_15s)
                val forwardDesc = stringResource(id = R.string.embedded_audio_forward_15s)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    OutlinedButton(
                        onClick = onSkipBackward,
                        enabled = positionMs > 0L,
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                        modifier = Modifier.height(44.dp).semantics { contentDescription = rewindDesc },
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.FastRewind,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(text = "-15s", style = MaterialTheme.typography.labelLarge)
                    }
                    Spacer(modifier = Modifier.width(20.dp))
                    FilledIconButton(
                        onClick = onTogglePlay,
                        modifier = Modifier.size(56.dp),
                    ) {
                        if (isPreparing) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(24.dp),
                                strokeWidth = 2.5.dp,
                                color = MaterialTheme.colorScheme.onPrimary,
                            )
                        } else {
                            Icon(
                                imageVector = if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                                contentDescription =
                                    stringResource(
                                        id = if (isPlaying) R.string.tts_action_pause else R.string.tts_action_play,
                                    ),
                                modifier = Modifier.size(30.dp),
                            )
                        }
                    }
                    Spacer(modifier = Modifier.width(20.dp))
                    OutlinedButton(
                        onClick = onSkipForward,
                        enabled = durationMs <= 0L || positionMs < durationMs,
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                        modifier = Modifier.height(44.dp).semantics { contentDescription = forwardDesc },
                    ) {
                        Text(text = "+15s", style = MaterialTheme.typography.labelLarge)
                        Spacer(modifier = Modifier.width(4.dp))
                        Icon(
                            imageVector = Icons.Rounded.FastForward,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }

                if (isError) {
                    Text(
                        text = stringResource(id = R.string.embedded_audio_playback_failed),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        }
    }
}
