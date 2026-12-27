package me.ash.reader.infrastructure.preference

import android.content.Context
import androidx.compose.runtime.compositionLocalOf
import androidx.datastore.preferences.core.Preferences
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import me.ash.reader.ui.ext.DataStoreKey
import me.ash.reader.ui.ext.DataStoreKey.Companion.dailyBriefGlobalRetentionDays
import me.ash.reader.ui.ext.DataStoreKey.Companion.dailyBriefUnreadRetentionDays
import me.ash.reader.ui.ext.dataStore
import me.ash.reader.ui.ext.put

val LocalDailyBriefGlobalRetention =
    compositionLocalOf<DailyBriefGlobalRetentionPreference> {
        DailyBriefGlobalRetentionPreference.default
    }

val LocalDailyBriefUnreadRetention =
    compositionLocalOf<DailyBriefUnreadRetentionPreference> {
        DailyBriefUnreadRetentionPreference.default
    }

sealed class DailyBriefGlobalRetentionPreference(val days: Int) : Preference() {
    data object SevenDays : DailyBriefGlobalRetentionPreference(7)
    data object ThirtyDays : DailyBriefGlobalRetentionPreference(30)
    data object NinetyDays : DailyBriefGlobalRetentionPreference(90)
    data object Forever : DailyBriefGlobalRetentionPreference(0)

    override fun put(context: Context, scope: CoroutineScope) {
        scope.launch {
            context.dataStore.put(dailyBriefGlobalRetentionDays, days)
        }
    }

    companion object {
        val default: DailyBriefGlobalRetentionPreference
            get() = ThirtyDays

        val values: List<DailyBriefGlobalRetentionPreference> by lazy {
            listOf(SevenDays, ThirtyDays, NinetyDays, Forever)
        }

        fun fromDays(days: Int): DailyBriefGlobalRetentionPreference =
            values.firstOrNull { it.days == days } ?: default

        @Suppress("UNCHECKED_CAST")
        fun fromPreferences(preferences: Preferences): DailyBriefGlobalRetentionPreference {
            val key =
                DataStoreKey.keys[dailyBriefGlobalRetentionDays]?.key as? Preferences.Key<Int>
                    ?: return default
            return fromDays(preferences[key] ?: default.days)
        }
    }
}

sealed class DailyBriefUnreadRetentionPreference(val days: Int) : Preference() {
    data object OneDay : DailyBriefUnreadRetentionPreference(1)
    data object ThreeDays : DailyBriefUnreadRetentionPreference(3)
    data object SevenDays : DailyBriefUnreadRetentionPreference(7)
    data object FollowGlobal : DailyBriefUnreadRetentionPreference(-1)

    override fun put(context: Context, scope: CoroutineScope) {
        scope.launch {
            context.dataStore.put(dailyBriefUnreadRetentionDays, days)
        }
    }

    companion object {
        val default: DailyBriefUnreadRetentionPreference
            get() = SevenDays

        val values: List<DailyBriefUnreadRetentionPreference> by lazy {
            listOf(OneDay, ThreeDays, SevenDays, FollowGlobal)
        }

        fun fromDays(days: Int): DailyBriefUnreadRetentionPreference =
            values.firstOrNull { it.days == days } ?: default

        @Suppress("UNCHECKED_CAST")
        fun fromPreferences(preferences: Preferences): DailyBriefUnreadRetentionPreference {
            val key =
                DataStoreKey.keys[dailyBriefUnreadRetentionDays]?.key as? Preferences.Key<Int>
                    ?: return default
            return fromDays(preferences[key] ?: default.days)
        }
    }
}
