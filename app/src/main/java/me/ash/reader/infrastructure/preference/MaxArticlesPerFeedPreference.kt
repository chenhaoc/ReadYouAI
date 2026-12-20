package me.ash.reader.infrastructure.preference

import android.content.Context
import me.ash.reader.R
import me.ash.reader.ui.page.settings.accounts.AccountViewModel

sealed class MaxArticlesPerFeedPreference(
    val value: Int,
) {

    object Unlimited : MaxArticlesPerFeedPreference(0)
    object Max20 : MaxArticlesPerFeedPreference(20)
    object Max50 : MaxArticlesPerFeedPreference(50)
    object Max100 : MaxArticlesPerFeedPreference(100)
    object Max200 : MaxArticlesPerFeedPreference(200)
    object Max300 : MaxArticlesPerFeedPreference(300)
    object Max500 : MaxArticlesPerFeedPreference(500)
    object Max1000 : MaxArticlesPerFeedPreference(1000)
    object Max2000 : MaxArticlesPerFeedPreference(2000)

    fun put(accountId: Int, viewModel: AccountViewModel) {
        viewModel.update(accountId) { copy(maxArticlesPerFeed = this@MaxArticlesPerFeedPreference) }
    }

    fun toDesc(context: Context): String =
        when (this) {
            Unlimited -> context.getString(R.string.unlimited)
            else -> context.getString(R.string.max_articles_per_feed_count, value)
        }

    companion object {

        val default: MaxArticlesPerFeedPreference
            get() = Unlimited
        val values: List<MaxArticlesPerFeedPreference> by lazy {
            listOf(
                Unlimited,
                Max20,
                Max50,
                Max100,
                Max200,
                Max300,
                Max500,
                Max1000,
                Max2000,
            )
        }
    }
}
