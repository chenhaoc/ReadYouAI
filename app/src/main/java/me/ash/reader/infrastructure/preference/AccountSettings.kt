package me.ash.reader.infrastructure.preference

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import me.ash.reader.domain.service.AccountService
import me.ash.reader.ui.ext.collectAsStateValue

// Accounts
val LocalSyncInterval =
    compositionLocalOf<SyncIntervalPreference> { SyncIntervalPreference.default }
val LocalSyncOnStart = compositionLocalOf<SyncOnStartPreference> { SyncOnStartPreference.default }
val LocalSyncOnlyOnWiFi =
    compositionLocalOf<SyncOnlyOnWiFiPreference> { SyncOnlyOnWiFiPreference.default }
val LocalSyncOnlyWhenCharging =
    compositionLocalOf<SyncOnlyWhenChargingPreference> { SyncOnlyWhenChargingPreference.default }
val LocalKeepArchived =
    compositionLocalOf<KeepArchivedPreference> { KeepArchivedPreference.default }
val LocalAutoMarkRead =
    compositionLocalOf<AutoMarkReadPreference> { AutoMarkReadPreference.default }
val LocalMaxArticlesPerFeed =
    compositionLocalOf<MaxArticlesPerFeedPreference> { MaxArticlesPerFeedPreference.default }
val LocalSyncBlockList = compositionLocalOf { SyncBlockListPreference.default }

@Composable
fun AccountSettingsProvider(accountService: AccountService, content: @Composable () -> Unit) {
    val currentAccount = accountService.currentAccountFlow.collectAsStateValue(null)

    CompositionLocalProvider(
        // Accounts
        LocalSyncInterval provides (currentAccount?.syncInterval ?: SyncIntervalPreference.default),
        LocalSyncOnStart provides (currentAccount?.syncOnStart ?: SyncOnStartPreference.default),
        LocalSyncOnlyOnWiFi provides
            (currentAccount?.syncOnlyOnWiFi ?: SyncOnlyOnWiFiPreference.default),
        LocalSyncOnlyWhenCharging provides
            (currentAccount?.syncOnlyWhenCharging ?: SyncOnlyWhenChargingPreference.default),
        LocalKeepArchived provides (currentAccount?.keepArchived ?: KeepArchivedPreference.default),
        LocalAutoMarkRead provides (currentAccount?.autoMarkRead ?: AutoMarkReadPreference.default),
        LocalMaxArticlesPerFeed provides
            (currentAccount?.maxArticlesPerFeed ?: MaxArticlesPerFeedPreference.default),
        LocalSyncBlockList provides
            (currentAccount?.syncBlockList ?: SyncBlockListPreference.default),
    ) {
        content()
    }
}
