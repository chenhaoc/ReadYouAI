package me.ash.reader.infrastructure.preference

import android.content.Context
import androidx.compose.runtime.compositionLocalOf
import androidx.datastore.preferences.core.Preferences
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import me.ash.reader.ui.ext.DataStoreKey
import me.ash.reader.ui.ext.DataStoreKey.Companion.feedsDailyBriefBanner
import me.ash.reader.ui.ext.dataStore
import me.ash.reader.ui.ext.put

val LocalFeedsDailyBriefBanner =
    compositionLocalOf<FeedsDailyBriefBannerPreference> {
        FeedsDailyBriefBannerPreference.default
    }

sealed class FeedsDailyBriefBannerPreference(val value: Boolean) : Preference() {
    data object ON : FeedsDailyBriefBannerPreference(true)
    data object OFF : FeedsDailyBriefBannerPreference(false)

    override fun put(context: Context, scope: CoroutineScope) {
        scope.launch {
            context.dataStore.put(feedsDailyBriefBanner, value)
        }
    }

    companion object {
        val default: FeedsDailyBriefBannerPreference
            get() = OFF

        val values: List<FeedsDailyBriefBannerPreference> by lazy {
            listOf(ON, OFF)
        }

        @Suppress("UNCHECKED_CAST")
        fun fromPreferences(preferences: Preferences): FeedsDailyBriefBannerPreference {
            val key = DataStoreKey.keys[feedsDailyBriefBanner]?.key as? Preferences.Key<Boolean>
                ?: return default
            return when (preferences[key]) {
                true -> ON
                false -> OFF
                else -> default
            }
        }
    }
}

operator fun FeedsDailyBriefBannerPreference.not(): FeedsDailyBriefBannerPreference =
    when (this) {
        FeedsDailyBriefBannerPreference.ON -> FeedsDailyBriefBannerPreference.OFF
        FeedsDailyBriefBannerPreference.OFF -> FeedsDailyBriefBannerPreference.ON
    }
