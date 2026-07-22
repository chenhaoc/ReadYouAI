package me.ash.reader.infrastructure.di

import android.content.Context
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import me.ash.reader.domain.repository.AccountDao
import me.ash.reader.domain.repository.AiChatDao
import me.ash.reader.domain.repository.AiSummaryRunDao
import me.ash.reader.domain.repository.AiSummaryTaskDao
import me.ash.reader.domain.repository.ArticleDao
import me.ash.reader.domain.repository.FeedDao
import me.ash.reader.domain.repository.GroupDao
import me.ash.reader.domain.repository.PendingAiSummaryTaskDao
import me.ash.reader.infrastructure.db.AndroidDatabase
import javax.inject.Singleton

/**
 * Provides Data Access Objects for database.
 *
 * - [ArticleDao]
 * - [FeedDao]
 * - [GroupDao]
 * - [AccountDao]
 */
@Module
@InstallIn(SingletonComponent::class)
object DatabaseModule {

    @Provides
    @Singleton
    fun provideArticleDao(androidDatabase: AndroidDatabase): ArticleDao =
        androidDatabase.articleDao()

    @Provides
    @Singleton
    fun provideFeedDao(androidDatabase: AndroidDatabase): FeedDao =
        androidDatabase.feedDao()

    @Provides
    @Singleton
    fun provideGroupDao(androidDatabase: AndroidDatabase): GroupDao =
        androidDatabase.groupDao()

    @Provides
    @Singleton
    fun provideAccountDao(androidDatabase: AndroidDatabase): AccountDao =
        androidDatabase.accountDao()

    @Provides
    @Singleton
    fun provideAiChatDao(androidDatabase: AndroidDatabase): AiChatDao =
        androidDatabase.aiChatDao()

    @Provides
    @Singleton
    fun provideAiSummaryTaskDao(androidDatabase: AndroidDatabase): AiSummaryTaskDao =
        androidDatabase.aiSummaryTaskDao()

    @Provides
    @Singleton
    fun provideAiSummaryRunDao(androidDatabase: AndroidDatabase): AiSummaryRunDao =
        androidDatabase.aiSummaryRunDao()

    @Provides
    @Singleton
    fun providePendingAiSummaryTaskDao(
        aiSummaryTaskDao: AiSummaryTaskDao,
    ): PendingAiSummaryTaskDao = PendingAiSummaryTaskDao(aiSummaryTaskDao)

    @Provides
    @Singleton
    fun provideReaderDatabase(@ApplicationContext context: Context): AndroidDatabase =
        AndroidDatabase.getInstance(context)
}
