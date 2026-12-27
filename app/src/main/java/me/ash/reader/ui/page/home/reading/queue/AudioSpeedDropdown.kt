package me.ash.reader.ui.page.home.reading.queue

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import me.ash.reader.R
import me.ash.reader.infrastructure.android.ttsqueue.TtsQueueController

@Composable
fun AudioSpeedDropdown(
    speed: Float,
    onSelectSpeed: (Float) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    var expanded by remember { mutableStateOf(false) }
    val description = stringResource(id = R.string.embedded_audio_speed)

    Box(modifier = modifier) {
        val textColor =
            if (enabled) {
                MaterialTheme.colorScheme.primary
            } else {
                MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f)
            }
        Box(
            modifier =
                Modifier.heightIn(min = 36.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .clickable(enabled = enabled, role = Role.Button) { expanded = true }
                    .padding(horizontal = 6.dp, vertical = 4.dp)
                    .semantics { contentDescription = description },
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = formatPlaybackSpeed(speed),
                style = MaterialTheme.typography.labelLarge,
                color = textColor,
                maxLines = 1,
                softWrap = false,
            )
        }
        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
        ) {
            TtsQueueController.AUDIO_SPEED_PRESETS.forEach { preset ->
                val isSelected = abs(preset - speed) < 0.01f
                DropdownMenuItem(
                    text = {
                        Text(
                            text = formatPlaybackSpeed(preset),
                            color =
                                if (isSelected) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.onSurface
                                },
                        )
                    },
                    onClick = {
                        expanded = false
                        onSelectSpeed(preset)
                    },
                )
            }
        }
    }
}

internal fun formatPlaybackSpeed(speed: Float): String {
    val normalized =
        if (abs(speed - speed.toInt()) < 0.01f) {
            "${speed.toInt()}.0"
        } else {
            val rounded = ((speed * 100f).toInt() / 100f).toString()
            rounded.trimEnd('0').trimEnd('.')
        }
    return "${normalized}x"
}
