package me.ash.reader.infrastructure.preference

import android.content.Context
import androidx.compose.runtime.compositionLocalOf
import androidx.datastore.preferences.core.Preferences
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import me.ash.reader.ui.ext.DataStoreKey
import me.ash.reader.ui.ext.DataStoreKey.Companion.aiValueScoreEnabled
import me.ash.reader.ui.ext.dataStore
import me.ash.reader.ui.ext.put

val LocalAiValueScoreEnabled =
    compositionLocalOf<AiValueScoreEnabledPreference> {
        AiValueScoreEnabledPreference.default
    }

sealed class AiValueScoreEnabledPreference(val value: Boolean) : Preference() {
    data object ON : AiValueScoreEnabledPreference(true)
    data object OFF : AiValueScoreEnabledPreference(false)

    override fun put(context: Context, scope: CoroutineScope) {
        scope.launch {
            context.dataStore.put(aiValueScoreEnabled, value)
        }
    }

    companion object {
        val default: AiValueScoreEnabledPreference
            get() = ON

        val values: List<AiValueScoreEnabledPreference> by lazy {
            listOf(ON, OFF)
        }

        @Suppress("UNCHECKED_CAST")
        fun fromPreferences(preferences: Preferences): AiValueScoreEnabledPreference {
            val key =
                DataStoreKey.keys[aiValueScoreEnabled]?.key as? Preferences.Key<Boolean>
                    ?: return default
            return when (preferences[key]) {
                true -> ON
                false -> OFF
                else -> default
            }
        }
    }
}

operator fun AiValueScoreEnabledPreference.not(): AiValueScoreEnabledPreference =
    when (this) {
        AiValueScoreEnabledPreference.ON -> AiValueScoreEnabledPreference.OFF
        AiValueScoreEnabledPreference.OFF -> AiValueScoreEnabledPreference.ON
    }
