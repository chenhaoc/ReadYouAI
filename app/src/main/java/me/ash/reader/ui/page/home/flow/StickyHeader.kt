package me.ash.reader.ui.page.home.flow

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import me.ash.reader.R
import me.ash.reader.ui.ext.surfaceColorAtElevation
import me.ash.reader.ui.theme.palette.onDark

@Composable
fun StickyHeader(
    dateString: String,
    isShowFeedIcon: Boolean,
    articleListTonalElevation: Int,
    hasCachedDailyBrief: Boolean = false,
    isGeneratingDailyBrief: Boolean = false,
    generatingDailyBriefArticleCount: Int = 0,
    onDailyBriefClick: (() -> Unit)? = null,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(
                MaterialTheme.colorScheme.surfaceColorAtElevation(articleListTonalElevation.dp)
                        onDark MaterialTheme.colorScheme.surface
            )
            .padding(end = 16.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            modifier = Modifier
                .padding(
                    start = if (isShowFeedIcon) 54.dp else 24.dp,
                )
                .padding(top = 8.dp, bottom = 4.dp),
            text = dateString,
            color = MaterialTheme.colorScheme.primary,
            style = MaterialTheme.typography.labelLarge,
        )
        if (onDailyBriefClick != null) {
            Spacer(modifier = Modifier.weight(1f))
            val isHighlighted = hasCachedDailyBrief || isGeneratingDailyBrief
            val tint =
                if (isHighlighted) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.85f)
                }
            Row(
                modifier =
                    Modifier.padding(top = 4.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(
                            if (isHighlighted) {
                                MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)
                            } else {
                                MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.7f)
                            }
                        )
                        .clickable(enabled = !isGeneratingDailyBrief, onClick = onDailyBriefClick)
                        .padding(horizontal = 8.dp, vertical = 3.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                if (isGeneratingDailyBrief) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(12.dp),
                        strokeWidth = 1.6.dp,
                        color = tint,
                    )
                } else {
                    Icon(
                        imageVector = Icons.Rounded.AutoAwesome,
                        contentDescription = null,
                        tint = tint,
                        modifier = Modifier.size(13.dp),
                    )
                }
                Text(
                    text =
                        when {
                            isGeneratingDailyBrief && generatingDailyBriefArticleCount > 0 ->
                                stringResource(
                                    R.string.daily_brief_generating_short_count,
                                    generatingDailyBriefArticleCount,
                                )
                            isGeneratingDailyBrief ->
                                stringResource(R.string.daily_brief_generating_short)
                            hasCachedDailyBrief ->
                                stringResource(R.string.sticky_header_view_daily_brief)
                            else ->
                                stringResource(R.string.sticky_header_daily_brief)
                        },
                    style = MaterialTheme.typography.labelSmall,
                    color = tint,
                )
            }
        }
    }
}
