package me.ash.reader.infrastructure.preference

import android.content.Context
import androidx.compose.runtime.Stable
import androidx.compose.runtime.compositionLocalOf
import androidx.datastore.preferences.core.Preferences
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import me.ash.reader.R
import me.ash.reader.ui.ext.DataStoreKey
import me.ash.reader.ui.ext.DataStoreKey.Companion.readingTraditionalChineseConversion
import me.ash.reader.ui.ext.dataStore
import me.ash.reader.ui.ext.put

val LocalReadingTraditionalChineseConversion =
    compositionLocalOf<TraditionalChineseConversionPreference> {
        TraditionalChineseConversionPreference.default
    }

sealed class TraditionalChineseConversionPreference(val value: Int) : Preference() {
    data object Off : TraditionalChineseConversionPreference(0)
    data object SimplifiedCharacters : TraditionalChineseConversionPreference(1)
    data object MainlandPhrases : TraditionalChineseConversionPreference(2)

    override fun put(context: Context, scope: CoroutineScope) {
        scope.launch {
            context.dataStore.put(DataStoreKey.readingTraditionalChineseConversion, value)
        }
    }

    @Stable
    fun toDesc(context: Context): String =
        when (this) {
            Off -> context.getString(R.string.traditional_chinese_conversion_off)
            SimplifiedCharacters ->
                context.getString(R.string.traditional_chinese_conversion_characters)
            MainlandPhrases ->
                context.getString(R.string.traditional_chinese_conversion_mainland_phrases)
        }

    companion object {
        val default: TraditionalChineseConversionPreference
            get() = MainlandPhrases
        val values: List<TraditionalChineseConversionPreference> by lazy {
            listOf(Off, SimplifiedCharacters, MainlandPhrases)
        }

        fun fromPreferences(preferences: Preferences): TraditionalChineseConversionPreference =
            when (
                preferences[
                    DataStoreKey.keys[readingTraditionalChineseConversion]?.key
                        as Preferences.Key<Int>
                ]
            ) {
                0 -> Off
                1 -> SimplifiedCharacters
                2 -> MainlandPhrases
                else -> default
            }
    }
}
