package me.ash.reader.infrastructure.preference

import android.content.Context
import androidx.compose.runtime.compositionLocalOf
import androidx.datastore.preferences.core.Preferences
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import me.ash.reader.ui.ext.DataStoreKey
import me.ash.reader.ui.ext.DataStoreKey.Companion.aiValueScoreCriteria
import me.ash.reader.ui.ext.dataStore
import me.ash.reader.ui.ext.put
import me.ash.reader.ui.page.home.reading.resolveAiValueScoreCriteria

val LocalAiValueScoreCriteria = compositionLocalOf { AiValueScoreCriteriaPreference.default }

data class AiValueScoreCriteriaPreference(val value: String) : Preference() {

    override fun put(context: Context, scope: CoroutineScope) {
        scope.launch {
            context.dataStore.put(aiValueScoreCriteria, value)
        }
    }

    fun toDesc(@Suppress("UNUSED_PARAMETER") context: Context): String =
        resolveAiValueScoreCriteria(value)
            .lineSequence()
            .firstOrNull { it.isNotBlank() }
            ?.trim()
            .orEmpty()

    companion object {
        val default: AiValueScoreCriteriaPreference
            get() = AiValueScoreCriteriaPreference("")

        @Suppress("UNCHECKED_CAST")
        fun fromPreferences(preferences: Preferences): AiValueScoreCriteriaPreference {
            val key =
                DataStoreKey.keys[aiValueScoreCriteria]?.key as? Preferences.Key<String>
                    ?: return default
            return AiValueScoreCriteriaPreference(preferences[key] ?: default.value)
        }
    }
}
