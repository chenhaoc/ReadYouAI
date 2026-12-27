package me.ash.reader.infrastructure.di

import android.content.Context
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.CoroutineScope
import me.ash.reader.domain.repository.AccountDao
import me.ash.reader.domain.repository.AiSummaryRunDao
import me.ash.reader.domain.repository.ArticleDao
import me.ash.reader.domain.repository.FeedDao
import me.ash.reader.domain.repository.FilterRuleDao
import me.ash.reader.domain.repository.GroupDao
import me.ash.reader.domain.service.AccountService
import me.ash.reader.domain.service.RssService
import me.ash.reader.infrastructure.android.DailyBriefCacheStore
import me.ash.reader.infrastructure.android.DailyBriefChatStore
import me.ash.reader.infrastructure.preference.SettingsProvider
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object AccountServiceModule {
    @Provides
    @Singleton
    fun provideAccountService(
        @ApplicationContext context: Context,
        accountDao: AccountDao,
        groupDao: GroupDao,
        feedDao: FeedDao,
        articleDao: ArticleDao,
        aiSummaryRunDao: AiSummaryRunDao,
        filterRuleDao: FilterRuleDao,
        dailyBriefCacheStore: DailyBriefCacheStore,
        dailyBriefChatStore: DailyBriefChatStore,
        @ApplicationScope coroutineScope: CoroutineScope,
        settingsProvider: SettingsProvider,
    ): AccountService {
        return AccountService(
            context = context,
            accountDao = accountDao,
            groupDao = groupDao,
            feedDao = feedDao,
            articleDao = articleDao,
            aiSummaryRunDao = aiSummaryRunDao,
            filterRuleDao = filterRuleDao,
            dailyBriefCacheStore = dailyBriefCacheStore,
            dailyBriefChatStore = dailyBriefChatStore,
            coroutineScope = coroutineScope,
            settingsProvider = settingsProvider,
        )
    }
}