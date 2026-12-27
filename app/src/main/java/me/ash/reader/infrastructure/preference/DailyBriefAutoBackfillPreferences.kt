package me.ash.reader.infrastructure.preference

import android.content.Context
import androidx.compose.runtime.compositionLocalOf
import androidx.datastore.preferences.core.Preferences
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import me.ash.reader.ui.ext.DataStoreKey
import me.ash.reader.ui.ext.DataStoreKey.Companion.dailyBriefAutoBackfill
import me.ash.reader.ui.ext.DataStoreKey.Companion.dailyBriefAutoBackfillDays
import me.ash.reader.ui.ext.dataStore
import me.ash.reader.ui.ext.put

val LocalDailyBriefAutoBackfill =
    compositionLocalOf<DailyBriefAutoBackfillPreference> {
        DailyBriefAutoBackfillPreference.default
    }

val LocalDailyBriefAutoBackfillDays =
    compositionLocalOf<DailyBriefAutoBackfillDaysPreference> {
        DailyBriefAutoBackfillDaysPreference.default
    }

sealed class DailyBriefAutoBackfillPreference(val value: Boolean) : Preference() {
    data object ON : DailyBriefAutoBackfillPreference(true)
    data object OFF : DailyBriefAutoBackfillPreference(false)

    operator fun not(): DailyBriefAutoBackfillPreference = if (value) OFF else ON

    override fun put(context: Context, scope: CoroutineScope) {
        scope.launch {
            context.dataStore.put(dailyBriefAutoBackfill, value)
        }
    }

    companion object {
        val default: DailyBriefAutoBackfillPreference
            get() = OFF

        @Suppress("UNCHECKED_CAST")
        fun fromPreferences(preferences: Preferences): DailyBriefAutoBackfillPreference {
            val key =
                DataStoreKey.keys[dailyBriefAutoBackfill]?.key as? Preferences.Key<Boolean>
                    ?: return default
            return if (preferences[key] == true) ON else OFF
        }
    }
}

sealed class DailyBriefAutoBackfillDaysPreference(val days: Int) : Preference() {
    data object OneDay : DailyBriefAutoBackfillDaysPreference(1)
    data object ThreeDays : DailyBriefAutoBackfillDaysPreference(3)
    data object SevenDays : DailyBriefAutoBackfillDaysPreference(7)

    override fun put(context: Context, scope: CoroutineScope) {
        scope.launch {
            context.dataStore.put(dailyBriefAutoBackfillDays, days)
        }
    }

    companion object {
        val default: DailyBriefAutoBackfillDaysPreference
            get() = ThreeDays

        val values: List<DailyBriefAutoBackfillDaysPreference> by lazy {
            listOf(OneDay, ThreeDays, SevenDays)
        }

        fun fromDays(days: Int): DailyBriefAutoBackfillDaysPreference =
            values.firstOrNull { it.days == days } ?: default

        @Suppress("UNCHECKED_CAST")
        fun fromPreferences(preferences: Preferences): DailyBriefAutoBackfillDaysPreference {
            val key =
                DataStoreKey.keys[dailyBriefAutoBackfillDays]?.key as? Preferences.Key<Int>
                    ?: return default
            return fromDays(preferences[key] ?: default.days)
        }
    }
}
