package me.ash.reader.infrastructure.preference

import android.content.Context
import me.ash.reader.R
import me.ash.reader.ui.page.settings.accounts.AccountViewModel

sealed class AutoMarkReadPreference(
    val value: Long,
) {

    object Never : AutoMarkReadPreference(0L)
    object For1Day : AutoMarkReadPreference(86_400_000L)
    object For2Days : AutoMarkReadPreference(172_800_000L)
    object For3Days : AutoMarkReadPreference(259_200_000L)
    object For1Week : AutoMarkReadPreference(604_800_000L)
    object For2Weeks : AutoMarkReadPreference(1_209_600_000L)
    object For1Month : AutoMarkReadPreference(2_592_000_000L)
    object For2Months : AutoMarkReadPreference(5_184_000_000L)
    object For3Months : AutoMarkReadPreference(7_776_000_000L)
    object For6Months : AutoMarkReadPreference(15_552_000_000L)
    object For1Year : AutoMarkReadPreference(31_536_000_000L)

    fun put(accountId: Int, viewModel: AccountViewModel) {
        viewModel.update(accountId) { copy(autoMarkRead = this@AutoMarkReadPreference) }
    }

    fun toDesc(context: Context): String =
        when (this) {
            Never -> context.getString(R.string.never)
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

        val default: AutoMarkReadPreference
            get() = Never
        val values: List<AutoMarkReadPreference> by lazy {
            listOf(
                Never,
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
