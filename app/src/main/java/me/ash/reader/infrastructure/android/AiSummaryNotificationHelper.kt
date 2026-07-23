package me.ash.reader.infrastructure.android

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import me.ash.reader.R
import me.ash.reader.domain.model.ai.AiSummaryRun
import me.ash.reader.domain.model.ai.AiSummaryRunItem
import me.ash.reader.domain.model.ai.AiSummaryRunStatus
import me.ash.reader.ui.page.common.ExtraName
import me.ash.reader.ui.page.common.NotificationGroupName

internal fun shouldNotifyAutomaticRun(attempted: Int, completed: Boolean): Boolean =
    attempted > 0 && completed

class AiSummaryNotificationHelper
@Inject
constructor(@param:ApplicationContext private val context: Context) {

    fun canNotify(): Boolean = NotificationManagerCompat.from(context).areNotificationsEnabled()

    fun notify(run: AiSummaryRun, items: List<AiSummaryRunItem>) {
        val attempted = items.count { it.requestStartedAt != null }
        val completed =
            run.status == AiSummaryRunStatus.COMPLETED ||
                run.status == AiSummaryRunStatus.SUPERSEDED
        if (!shouldNotifyAutomaticRun(attempted, completed) || !canNotify()) return

        ensureChannel()
        val succeeded = items.count { it.state == "SUCCEEDED" }
        val failed = items.count { it.state == "FAILED" }
        val skipped = items.count { it.state == "SKIPPED" }
        val intent =
            Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
                putExtra(ExtraName.AI_SUMMARY_RUN_ID, run.id)
            }
        val pendingIntent =
            PendingIntent.getActivity(
                context,
                run.id.hashCode(),
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
        val notification =
            NotificationCompat.Builder(context, NotificationGroupName.AI_SUMMARY_RESULT)
                .setSmallIcon(R.drawable.ic_notification)
                .setContentTitle(context.getString(R.string.ai_summary_notification_title))
                .setContentText(
                    context.getString(
                        R.string.ai_summary_notification_text,
                        succeeded,
                        failed,
                        skipped,
                    )
                )
                .setContentIntent(pendingIntent)
                .setAutoCancel(true)
                .setOnlyAlertOnce(true)
                .build()
        try {
            NotificationManagerCompat.from(context).notify(run.id.hashCode(), notification)
        } catch (_: SecurityException) {
            // Notification permission can be revoked between the capability check and notify().
        }
    }

    private fun ensureChannel() {
        if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.O) return
        val channel =
            NotificationChannel(
                NotificationGroupName.AI_SUMMARY_RESULT,
                context.getString(R.string.ai_summary_notification_channel),
                NotificationManager.IMPORTANCE_DEFAULT,
            )
        context.getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
    }
}
