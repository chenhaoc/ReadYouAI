package me.ash.reader.infrastructure.preference

import android.content.Context
import androidx.compose.runtime.compositionLocalOf
import androidx.datastore.preferences.core.Preferences
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import me.ash.reader.domain.repository.resolveAiDailyBriefPrompt
import me.ash.reader.ui.ext.DataStoreKey
import me.ash.reader.ui.ext.DataStoreKey.Companion.aiDailyBriefPrompt
import me.ash.reader.ui.ext.dataStore
import me.ash.reader.ui.ext.put

val LocalAiDailyBriefPrompt = compositionLocalOf { AiDailyBriefPromptPreference.default }

data class AiDailyBriefPromptPreference(val value: String) : Preference() {

    override fun put(context: Context, scope: CoroutineScope) {
        scope.launch {
            context.dataStore.put(aiDailyBriefPrompt, value)
        }
    }

    fun toDesc(@Suppress("UNUSED_PARAMETER") context: Context): String =
        resolveAiDailyBriefPrompt(value)
            .lineSequence()
            .firstOrNull { it.isNotBlank() }
            ?.trim()
            .orEmpty()

    companion object {
        val default: AiDailyBriefPromptPreference
            get() = AiDailyBriefPromptPreference("")

        @Suppress("UNCHECKED_CAST")
        fun fromPreferences(preferences: Preferences): AiDailyBriefPromptPreference {
            val key =
                DataStoreKey.keys[aiDailyBriefPrompt]?.key as? Preferences.Key<String>
                    ?: return default
            return AiDailyBriefPromptPreference(preferences[key] ?: default.value)
        }
    }
}
