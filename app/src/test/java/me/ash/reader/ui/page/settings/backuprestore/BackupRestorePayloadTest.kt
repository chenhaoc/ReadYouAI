package me.ash.reader.ui.page.settings.backuprestore

import com.google.gson.Gson
import me.ash.reader.domain.model.account.Account
import me.ash.reader.domain.model.account.AccountType
import me.ash.reader.infrastructure.preference.AutoMarkReadPreference
import me.ash.reader.infrastructure.preference.KeepArchivedPreference
import me.ash.reader.infrastructure.preference.MaxArticlesPerFeedPreference
import me.ash.reader.infrastructure.preference.SyncIntervalPreference
import me.ash.reader.infrastructure.preference.SyncOnStartPreference
import me.ash.reader.infrastructure.preference.SyncOnlyOnWiFiPreference
import me.ash.reader.infrastructure.preference.SyncOnlyWhenChargingPreference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BackupRestorePayloadTest {

    private val gson = Gson()

    @Test
    fun roundTripsConcreteBackupDtos() {
        val payload =
            BackupRestorePayload(
                exportedAt = "2026-04-10 12:00:00",
                settingsJson = "{}",
                selectedAccountId = 7,
                selectedAccountType = AccountType.Feedly.id,
                accounts =
                    listOf(
                        Account(
                            id = 7,
                            name = "Feedly",
                            type = AccountType.Feedly,
                            lastArticleId = "article-9",
                            syncInterval = SyncIntervalPreference.Every1Hour,
                            syncOnStart = SyncOnStartPreference.On,
                            syncOnlyOnWiFi = SyncOnlyOnWiFiPreference.On,
                            syncOnlyWhenCharging = SyncOnlyWhenChargingPreference.Off,
                            keepArchived = KeepArchivedPreference.For3Months,
                            autoMarkRead = AutoMarkReadPreference.For2Weeks,
                            maxArticlesPerFeed = MaxArticlesPerFeedPreference.Max200,
                            syncBlockList = listOf("ads"),
                            securityKey = "k",
                        ).toBackupPayload()
                    ),
                groups =
                    listOf(
                        BackupRestoreGroupPayload(
                            id = "g",
                            name = "All",
                            accountId = 7,
                            keepArchivedOverrideMillis = KeepArchivedPreference.For1Week.value,
                            autoMarkReadOverrideMillis = AutoMarkReadPreference.For2Days.value,
                            maxArticlesPerFeedOverride = MaxArticlesPerFeedPreference.Max500.value,
                        )
                    ),
                feeds =
                    listOf(
                        BackupRestoreFeedPayload(
                            id = "f",
                            name = "Example",
                            url = "https://example.com/rss",
                            groupId = "g",
                            accountId = 7,
                            isNotification = true,
                            isAutoSummary = true,
                            keepArchivedOverrideMillis = KeepArchivedPreference.Always.value,
                            autoMarkReadOverrideMillis = AutoMarkReadPreference.Never.value,
                            maxArticlesPerFeedOverride = MaxArticlesPerFeedPreference.Max20.value,
                        )
                    ),
            )

        val parsed = gson.fromJson(gson.toJson(payload), BackupRestorePayload::class.java)
        val account = parsed.accounts.single().toAccount()
        val group = parsed.groups.single().toGroup()
        val feed = parsed.feeds.single().toFeed()

        assertEquals(BackupRestorePayload.CURRENT_VERSION, parsed.version)
        assertEquals(7, parsed.selectedAccountId)
        assertEquals(AccountType.Feedly.id, parsed.selectedAccountType)
        assertEquals(AccountType.Feedly.id, account.type.id)
        assertEquals(SyncIntervalPreference.Every1Hour.value, account.syncInterval.value)
        assertEquals(SyncOnStartPreference.On.value, account.syncOnStart.value)
        assertEquals(SyncOnlyOnWiFiPreference.On.value, account.syncOnlyOnWiFi.value)
        assertEquals(SyncOnlyWhenChargingPreference.Off.value, account.syncOnlyWhenCharging.value)
        assertEquals(KeepArchivedPreference.For3Months.value, account.keepArchived.value)
        assertEquals(AutoMarkReadPreference.For2Weeks.value, account.autoMarkRead.value)
        assertEquals(MaxArticlesPerFeedPreference.Max200.value, account.maxArticlesPerFeed.value)
        assertEquals(KeepArchivedPreference.For1Week.value, group.keepArchivedOverrideMillis)
        assertEquals(AutoMarkReadPreference.For2Days.value, group.autoMarkReadOverrideMillis)
        assertEquals(MaxArticlesPerFeedPreference.Max500.value, group.maxArticlesPerFeedOverride)
        assertEquals(KeepArchivedPreference.Always.value, feed.keepArchivedOverrideMillis)
        assertEquals(AutoMarkReadPreference.Never.value, feed.autoMarkReadOverrideMillis)
        assertEquals(MaxArticlesPerFeedPreference.Max20.value, feed.maxArticlesPerFeedOverride)
        assertEquals(listOf("ads"), account.syncBlockList)
        assertEquals("k", account.securityKey)
        assertEquals(true, feed.isAutoSummary)
        assertTrue(gson.toJson(parsed).contains("\"typeId\":5"))
        assertTrue(gson.toJson(parsed).contains("\"isAutoSummary\":true"))
    }

    @Test
    fun legacyAccountPayload_defaults_new_retention_fields() {
        val json = """{"name":"FreshRSS","typeId":4,"keepArchivedMillis":604800000}"""
        val account = gson.fromJson(json, BackupRestoreAccountPayload::class.java).toAccount()

        assertEquals(KeepArchivedPreference.For1Week, account.keepArchived)
        assertEquals(AutoMarkReadPreference.Never, account.autoMarkRead)
        assertEquals(MaxArticlesPerFeedPreference.Unlimited, account.maxArticlesPerFeed)

        val legacyGroup = gson.fromJson("""{"id":"g","name":"G","accountId":1}""", BackupRestoreGroupPayload::class.java).toGroup()
        assertEquals(null, legacyGroup.keepArchivedOverrideMillis)
        assertEquals(null, legacyGroup.autoMarkReadOverrideMillis)
        assertEquals(null, legacyGroup.maxArticlesPerFeedOverride)

        val legacyFeed = gson.fromJson("""{"id":"f","name":"F","url":"https://x","groupId":"g","accountId":1}""", BackupRestoreFeedPayload::class.java).toFeed()
        assertEquals(null, legacyFeed.keepArchivedOverrideMillis)
        assertEquals(null, legacyFeed.autoMarkReadOverrideMillis)
        assertEquals(null, legacyFeed.maxArticlesPerFeedOverride)
    }
}
