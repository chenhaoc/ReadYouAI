package me.ash.reader.ui.page.home.reading.queue

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowDropDown
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import me.ash.reader.R
import me.ash.reader.infrastructure.android.ttsqueue.TtsSleepTimerOption
import me.ash.reader.infrastructure.android.ttsqueue.TtsSleepTimerState

@Composable
fun TtsSleepTimerDropdown(
    sleepTimer: TtsSleepTimerState,
    enabled: Boolean,
    onSelect: (TtsSleepTimerOption) -> Unit,
    modifier: Modifier = Modifier,
    contentColor: Color = Color.Unspecified,
    onExpandedChange: (Boolean) -> Unit = {},
) {
    var expanded by remember { mutableStateOf(false) }
    val setExpanded: (Boolean) -> Unit = { next ->
        if (expanded != next) {
            expanded = next
            onExpandedChange(next)
        }
    }
    val nowMillis by produceState(initialValue = System.currentTimeMillis(), sleepTimer.endTimeMillis) {
        value = System.currentTimeMillis()
        if (sleepTimer.endTimeMillis != null) {
            while (true) {
                delay(1_000)
                value = System.currentTimeMillis()
            }
        }
    }

    Box(modifier = modifier) {
        val baseColor =
            if (contentColor != Color.Unspecified) {
                contentColor
            } else {
                MaterialTheme.colorScheme.primary
            }
        val effectiveColor = if (enabled) baseColor else baseColor.copy(alpha = 0.38f)
        Row(
            modifier =
                Modifier.heightIn(min = 36.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .clickable(enabled = enabled, role = Role.Button) { setExpanded(true) }
                    .padding(start = 6.dp, end = 2.dp, top = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = triggerLabel(sleepTimer, nowMillis),
                style = MaterialTheme.typography.labelLarge,
                color = effectiveColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.widthIn(max = 96.dp),
            )
            Icon(
                imageVector = Icons.Rounded.ArrowDropDown,
                contentDescription = null,
                tint = effectiveColor,
                modifier = Modifier.size(18.dp),
            )
        }
        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { setExpanded(false) },
        ) {
            TtsSleepTimerOption.entries.forEach { option ->
                DropdownMenuItem(
                    text = { Text(text = optionLabel(option)) },
                    onClick = {
                        setExpanded(false)
                        onSelect(option)
                    },
                )
            }
        }
    }
}

@Composable
private fun triggerLabel(sleepTimer: TtsSleepTimerState, nowMillis: Long): String =
    when (sleepTimer.option) {
        TtsSleepTimerOption.Off -> stringResource(id = R.string.sleep_timer)
        TtsSleepTimerOption.CurrentArticleEnd -> stringResource(id = R.string.sleep_timer_current_audio_end_short)
        else -> formatRemainingTime((sleepTimer.endTimeMillis ?: nowMillis) - nowMillis)
    }

@Composable
private fun optionLabel(option: TtsSleepTimerOption): String =
    when (option) {
        TtsSleepTimerOption.Off -> stringResource(id = R.string.sleep_timer_off)
        TtsSleepTimerOption.FiveMinutes -> stringResource(id = R.string.sleep_timer_minutes, 5)
        TtsSleepTimerOption.TenMinutes -> stringResource(id = R.string.sleep_timer_minutes, 10)
        TtsSleepTimerOption.FifteenMinutes -> stringResource(id = R.string.sleep_timer_minutes, 15)
        TtsSleepTimerOption.ThirtyMinutes -> stringResource(id = R.string.sleep_timer_minutes, 30)
        TtsSleepTimerOption.CurrentArticleEnd -> stringResource(id = R.string.sleep_timer_current_audio_end)
    }

private fun formatRemainingTime(remainingMillis: Long): String {
    val totalSeconds = (remainingMillis.coerceAtLeast(0L) / 1_000)
    val minutes = totalSeconds / 60
    val seconds = totalSeconds % 60
    return "%d:%02d".format(minutes, seconds)
}
