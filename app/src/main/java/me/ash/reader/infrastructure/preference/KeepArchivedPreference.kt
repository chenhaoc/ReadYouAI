package me.ash.reader.infrastructure.preference

import android.content.Context
import me.ash.reader.R
import me.ash.reader.ui.page.settings.accounts.AccountViewModel

sealed class KeepArchivedPreference(
    val value: Long,
) {

    object Always : KeepArchivedPreference(0L)
    object For1Day : KeepArchivedPreference(86400000L)
    object For2Days : KeepArchivedPreference(172800000L)
    object For3Days : KeepArchivedPreference(259200000L)
    object For1Week : KeepArchivedPreference(604800000L)
    object For2Weeks : KeepArchivedPreference(1209600000L)
    object For1Month : KeepArchivedPreference(2592000000L)
    object For2Months : KeepArchivedPreference(5184000000L)
    object For3Months : KeepArchivedPreference(7776000000L)
    object For6Months : KeepArchivedPreference(15552000000L)
    object For1Year : KeepArchivedPreference(31536000000L)

    fun put(accountId: Int, viewModel: AccountViewModel) {
        viewModel.update(accountId) { copy(keepArchived = this@KeepArchivedPreference) }
    }

    fun toDesc(context: Context): String =
        when (this) {
            Always -> context.getString(R.string.always)
            For1Day -> context.getString(R.string.for_1_day)
            For2Days -> context.getString(R.string.for_2_days)
            For3Days -> context.getString(R.string.for_3_days)
            For1Week -> context.getString(R.string.for_1_week)
            For2Weeks -> context.getString(R.string.for_2_weeks)
            For1Month -> context.getString(R.string.for_1_month)
            For2Months -> context.getString(R.string.for_2_months)
            For3Months -> context.getString(R.string.for_3_months)
            For6Months -> context.getString(R.string.for_6_months)
            For1Year -> context.getString(R.string.for_1_year)
        }

    companion object {

        val default: KeepArchivedPreference
            get() = For1Month
        val values: List<KeepArchivedPreference> by lazy {
            listOf(
                Always,
                For1Day,
                For2Days,
                For3Days,
                For1Week,
                For2Weeks,
                For1Month,
                For2Months,
                For3Months,
                For6Months,
                For1Year,
            )
        }
    }
}
