package me.ash.reader.infrastructure.preference

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.res.stringResource
import androidx.datastore.preferences.core.Preferences
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import me.ash.reader.R
import me.ash.reader.ui.ext.DataStoreKey
import me.ash.reader.ui.ext.DataStoreKey.Companion.flowArticleListAiSummary
import me.ash.reader.ui.ext.dataStore
import me.ash.reader.ui.ext.put

val LocalFlowArticleListAiSummary =
    compositionLocalOf<FlowArticleListAiSummaryPreference> { FlowArticleListAiSummaryPreference.default }

sealed class FlowArticleListAiSummaryPreference(val value: Int) : Preference() {
    data object Off : FlowArticleListAiSummaryPreference(0)
    data object ReplaceDesc : FlowArticleListAiSummaryPreference(1)
    data object SeparateLine : FlowArticleListAiSummaryPreference(2)

    override fun put(context: Context, scope: CoroutineScope) {
        scope.launch {
            context.dataStore.put(flowArticleListAiSummary, value)
        }
    }

    @Composable
    fun description(): String =
        when (this) {
            Off -> stringResource(R.string.flow_article_list_ai_summary_off)
            ReplaceDesc -> stringResource(R.string.flow_article_list_ai_summary_replace)
            SeparateLine -> stringResource(R.string.flow_article_list_ai_summary_separate)
        }

    companion object {
        val default: FlowArticleListAiSummaryPreference
            get() = ReplaceDesc

        val values: List<FlowArticleListAiSummaryPreference>
            get() = listOf(Off, ReplaceDesc, SeparateLine)

        fun fromValue(value: Int): FlowArticleListAiSummaryPreference =
            when (value) {
                Off.value -> Off
                ReplaceDesc.value -> ReplaceDesc
                SeparateLine.value -> SeparateLine
                else -> default
            }

        fun fromPreferences(preferences: Preferences): FlowArticleListAiSummaryPreference {
            val raw = preferences[DataStoreKey.keys[flowArticleListAiSummary]?.key as Preferences.Key<Int>]
                ?: return default
            return fromValue(raw)
        }
    }
}
