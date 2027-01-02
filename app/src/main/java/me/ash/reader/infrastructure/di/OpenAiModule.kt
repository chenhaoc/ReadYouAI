package me.ash.reader.infrastructure.di

import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import me.ash.reader.domain.repository.AiChatRepository
import me.ash.reader.domain.repository.AiDailyBriefRepository
import me.ash.reader.domain.repository.AiSummaryRepository
import me.ash.reader.domain.repository.AiTranslationRepository
import me.ash.reader.infrastructure.android.AiUsageStatsStore
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object OpenAiModule {
    @Provides
    @Singleton
    fun provideAiSummaryRepository(
        usageStatsStore: AiUsageStatsStore,
    ): AiSummaryRepository = AiSummaryRepository(usageStatsStore)

    @Provides
    @Singleton
    fun provideAiTranslationRepository(
        usageStatsStore: AiUsageStatsStore,
    ): AiTranslationRepository = AiTranslationRepository(usageStatsStore)

    @Provides
    @Singleton
    fun provideAiChatRepository(
        usageStatsStore: AiUsageStatsStore,
    ): AiChatRepository = AiChatRepository(usageStatsStore)

    @Provides
    @Singleton
    fun provideAiDailyBriefRepository(
        usageStatsStore: AiUsageStatsStore,
    ): AiDailyBriefRepository = AiDailyBriefRepository(usageStatsStore)
}
