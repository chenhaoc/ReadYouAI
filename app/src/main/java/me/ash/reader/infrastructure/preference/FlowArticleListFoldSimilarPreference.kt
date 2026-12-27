package me.ash.reader.infrastructure.preference

import android.content.Context
import androidx.compose.runtime.compositionLocalOf
import androidx.datastore.preferences.core.Preferences
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import me.ash.reader.ui.ext.DataStoreKey
import me.ash.reader.ui.ext.DataStoreKey.Companion.flowArticleListFoldSimilar
import me.ash.reader.ui.ext.dataStore
import me.ash.reader.ui.ext.put

val LocalFlowArticleListFoldSimilar =
    compositionLocalOf<FlowArticleListFoldSimilarPreference> {
        FlowArticleListFoldSimilarPreference.default
    }

sealed class FlowArticleListFoldSimilarPreference(val value: Boolean) : Preference() {
    data object ON : FlowArticleListFoldSimilarPreference(true)
    data object OFF : FlowArticleListFoldSimilarPreference(false)

    operator fun not(): FlowArticleListFoldSimilarPreference = if (value) OFF else ON

    override fun put(context: Context, scope: CoroutineScope) {
        scope.launch {
            context.dataStore.put(flowArticleListFoldSimilar, value)
        }
    }

    companion object {
        val default: FlowArticleListFoldSimilarPreference
            get() = ON

        @Suppress("UNCHECKED_CAST")
        fun fromPreferences(preferences: Preferences): FlowArticleListFoldSimilarPreference {
            val key =
                DataStoreKey.keys[flowArticleListFoldSimilar]?.key as? Preferences.Key<Boolean>
                    ?: return default
            return when (preferences[key]) {
                true -> ON
                false -> OFF
                null -> default
            }
        }
    }
}
