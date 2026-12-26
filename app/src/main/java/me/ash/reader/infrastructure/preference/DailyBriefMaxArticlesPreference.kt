package me.ash.reader.infrastructure.preference

import android.content.Context
import androidx.compose.runtime.compositionLocalOf
import androidx.datastore.preferences.core.Preferences
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import me.ash.reader.ui.ext.DataStoreKey
import me.ash.reader.ui.ext.DataStoreKey.Companion.dailyBriefMaxArticles
import me.ash.reader.ui.ext.dataStore
import me.ash.reader.ui.ext.put

val LocalDailyBriefMaxArticles =
    compositionLocalOf<DailyBriefMaxArticlesPreference> {
        DailyBriefMaxArticlesPreference.default
    }

sealed class DailyBriefMaxArticlesPreference(val count: Int) : Preference() {
    data object Sixty : DailyBriefMaxArticlesPreference(60)
    data object OneFifty : DailyBriefMaxArticlesPreference(150)
    data object TwoHundred : DailyBriefMaxArticlesPreference(200)
    data object ThreeHundred : DailyBriefMaxArticlesPreference(300)

    override fun put(context: Context, scope: CoroutineScope) {
        scope.launch {
            context.dataStore.put(dailyBriefMaxArticles, count)
        }
    }

    companion object {
        val default: DailyBriefMaxArticlesPreference
            get() = TwoHundred

        val values: List<DailyBriefMaxArticlesPreference> by lazy {
            listOf(Sixty, OneFifty, TwoHundred, ThreeHundred)
        }

        fun fromCount(count: Int): DailyBriefMaxArticlesPreference =
            values.firstOrNull { it.count == count } ?: default

        @Suppress("UNCHECKED_CAST")
        fun fromPreferences(preferences: Preferences): DailyBriefMaxArticlesPreference {
            val key =
                DataStoreKey.keys[dailyBriefMaxArticles]?.key as? Preferences.Key<Int>
                    ?: return default
            return fromCount(preferences[key] ?: default.count)
        }
    }
}
