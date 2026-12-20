package me.ash.reader.infrastructure.preference

import android.content.Context
import androidx.compose.runtime.compositionLocalOf
import androidx.datastore.preferences.core.Preferences
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import me.ash.reader.ui.ext.DataStoreKey
import me.ash.reader.ui.ext.DataStoreKey.Companion.aiSummaryMinLength
import me.ash.reader.ui.ext.dataStore
import me.ash.reader.ui.ext.put

val LocalAiSummaryMinLength = compositionLocalOf { AiSummaryMinLengthPreference.default }

sealed class AiSummaryMinLengthPreference(val value: Int) : Preference() {
    data object Unlimited : AiSummaryMinLengthPreference(0)
    data object Short : AiSummaryMinLengthPreference(400)
    data object Medium : AiSummaryMinLengthPreference(600)
    data object Standard : AiSummaryMinLengthPreference(800)
    data object Long : AiSummaryMinLengthPreference(1000)
    data object ExtraLong : AiSummaryMinLengthPreference(1400)

    override fun put(context: Context, scope: CoroutineScope) {
        scope.launch { context.dataStore.put(aiSummaryMinLength, value) }
    }

    companion object {
        val default: AiSummaryMinLengthPreference
            get() = Long

        val values: List<AiSummaryMinLengthPreference>
            get() = listOf(Unlimited, Short, Medium, Standard, Long, ExtraLong)

        fun fromValue(value: Int): AiSummaryMinLengthPreference =
            when (value) {
                Unlimited.value -> Unlimited
                Short.value -> Short
                Medium.value -> Medium
                Standard.value -> Standard
                Long.value -> Long
                ExtraLong.value -> ExtraLong
                else -> default
            }

        fun fromPreferences(preferences: Preferences): AiSummaryMinLengthPreference {
            return fromValue(
                preferences[DataStoreKey.keys[aiSummaryMinLength]?.key as Preferences.Key<Int>]
                    ?: return default
            )
        }
    }
}
