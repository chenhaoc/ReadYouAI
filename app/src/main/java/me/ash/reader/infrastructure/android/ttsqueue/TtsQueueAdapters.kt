package me.ash.reader.infrastructure.android.ttsqueue

import android.content.Context
import androidx.datastore.preferences.core.stringPreferencesKey
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.serialization.encodeToString
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json
import me.ash.reader.domain.model.article.ArticleWithFeed
import me.ash.reader.domain.repository.ArticleDao
import me.ash.reader.domain.repository.buildDailyBriefTtsHtml
import me.ash.reader.domain.repository.convertDailyBriefRecordForDisplay
import me.ash.reader.domain.repository.formatDailyBriefTtsDateLabel
import me.ash.reader.domain.service.AccountService
import me.ash.reader.domain.service.RssService
import me.ash.reader.domain.service.formatDailyBriefTtsTitle
import me.ash.reader.infrastructure.android.AzureTtsPlaybackClient
import me.ash.reader.infrastructure.android.DailyBriefCacheStore
import me.ash.reader.infrastructure.android.EmbeddedAudioPlayer
import me.ash.reader.infrastructure.android.TextToSpeechManager
import me.ash.reader.infrastructure.android.htmlSegmentCharCounts
import me.ash.reader.infrastructure.html.TraditionalChineseConverter
import me.ash.reader.infrastructure.html.VideoNoiseCleaner
import me.ash.reader.infrastructure.preference.SettingsProvider
import me.ash.reader.infrastructure.preference.TraditionalChineseConversionPreference
import me.ash.reader.ui.ext.DataStoreKey
import me.ash.reader.ui.ext.dataStore
import me.ash.reader.ui.ext.put
import dagger.hilt.android.qualifiers.ApplicationContext

@Singleton
class DataStoreTtsQueueSnapshotStore
@Inject
constructor(
    @ApplicationContext private val context: Context,
) : TtsQueueSnapshotStore {
    private val json = Json { ignoreUnknownKeys = true }

    override suspend fun readSnapshot(): TtsQueueSnapshot? {
        val raw = context.dataStore.data.first()[stringPreferencesKey(DataStoreKey.ttsQueueSnapshot)]
            ?: return null
        if (raw.isBlank()) return null
        return runCatching { json.decodeFromString<TtsQueueSnapshot>(raw) }.getOrNull()
    }

    override suspend fun writeSnapshot(snapshot: TtsQueueSnapshot?) {
        val compactSnapshot =
            snapshot?.copy(
                dailyBriefItems =
                    snapshot.dailyBriefItems.map { item ->
                        if (item.contentType == TtsQueueContentType.DailyBrief) {
                            item.copy(summaryHtmlContent = null)
                        } else {
                            item
                        }
                    }
            )
        context.dataStore.put(
            DataStoreKey.ttsQueueSnapshot,
            compactSnapshot?.let(json::encodeToString).orEmpty(),
        )
    }
}

@Singleton
class ArticleDaoTtsQueueArticleRepository(
    private val articleDao: ArticleDao,
    private val accountService: AccountService,
    private val rssService: RssService,
    private val dailyBriefCacheStore: DailyBriefCacheStore? = null,
    private val conversionModeProvider: () -> TraditionalChineseConversionPreference = {
        TraditionalChineseConversionPreference.default
    },
    private val segmentCharCountsProvider: (String) -> List<Int> = ::htmlSegmentCharCounts,
) : TtsQueueArticleRepository {
    @Inject
    constructor(
        articleDao: ArticleDao,
        accountService: AccountService,
        rssService: RssService,
        dailyBriefCacheStore: DailyBriefCacheStore,
        settingsProvider: SettingsProvider,
    ) : this(
        articleDao = articleDao,
        accountService = accountService,
        rssService = rssService,
        dailyBriefCacheStore = dailyBriefCacheStore,
        conversionModeProvider = { settingsProvider.settings.readingTraditionalChineseConversion },
    )

    override suspend fun get(item: TtsQueueItem): TtsQueuePlayableArticle? {
        if (item.contentType == TtsQueueContentType.DailyBrief) {
            val conversionMode = conversionModeProvider()
            if (dailyBriefCacheStore != null && isSyntheticDailyBriefArticleId(item.articleId)) {
                val cacheKey = item.articleId.removePrefix(DAILY_BRIEF_TTS_ID_PREFIX)
                val cachedRecord = dailyBriefCacheStore.get(cacheKey) ?: return null
                val effectiveRecord = convertDailyBriefRecordForDisplay(cachedRecord, conversionMode)
                val dateLabel = formatDailyBriefTtsDateLabel(effectiveRecord.dateMillis)
                val freshHtml =
                    buildDailyBriefTtsHtml(record = effectiveRecord, dateLabel = dateLabel)
                val displayScope = effectiveRecord.displayScopeLabel()
                val freshTitle =
                    formatDailyBriefTtsTitle(
                        dateMillis = effectiveRecord.dateMillis,
                        headline = effectiveRecord.headline,
                        scopeLabel = displayScope,
                    )
                val segmentCounts = segmentCharCountsProvider(freshHtml)
                return TtsQueuePlayableArticle(
                    item =
                        item.copy(
                            title = freshTitle,
                            feedName = displayScope,
                            publishedAtMillis = effectiveRecord.dateMillis,
                            summaryHtmlContent = freshHtml,
                            estimatedDurationMs = charsToMs(segmentCounts.sum()),
                        ),
                    htmlContent = freshHtml,
                    segmentCharCounts = segmentCounts,
                )
            }
            val rawPlayableHtml = item.summaryHtmlContent?.takeIf { it.isNotBlank() } ?: return null
            val shouldConvert =
                conversionMode != TraditionalChineseConversionPreference.Off &&
                    TraditionalChineseConverter.shouldConvert(item.title, rawPlayableHtml, item.feedName)
            val finalTitle =
                if (shouldConvert) {
                    TraditionalChineseConverter.convertPlainTextForced(item.title, conversionMode)
                } else {
                    item.title
                }
            val finalFeedName =
                if (shouldConvert) {
                    TraditionalChineseConverter.convertPlainTextForced(item.feedName, conversionMode)
                } else {
                    item.feedName
                }
            val finalHtml =
                if (shouldConvert) {
                    TraditionalChineseConverter.convertHtmlForced(rawPlayableHtml, conversionMode)
                } else {
                    rawPlayableHtml
                }
            return TtsQueuePlayableArticle(
                item = item.copy(title = finalTitle, feedName = finalFeedName),
                htmlContent = finalHtml,
                segmentCharCounts = segmentCharCountsProvider(finalHtml),
            )
        }

        if (item.contentType == TtsQueueContentType.EmbeddedAudio) {
            val articleWithFeed = articleDao.queryById(item.articleId) ?: return null
            val audioUrl = item.audioUrl?.takeIf { it.isNotBlank() } ?: return null
            return TtsQueuePlayableArticle(
                item =
                    item.copy(
                        feedName = item.feedName.ifBlank { articleWithFeed.feed.name },
                        publishedAtMillis = item.publishedAtMillis ?: articleWithFeed.article.date.time,
                        imageUrl = item.imageUrl ?: articleWithFeed.article.img,
                        audioUrl = audioUrl,
                        audioReferer =
                            item.audioReferer ?: articleWithFeed.article.link.takeIf { it.isNotBlank() },
                    ),
                htmlContent = "",
                segmentCharCounts = emptyList(),
            )
        }

        if (item.contentType == TtsQueueContentType.AiSummary) {
            val articleWithFeed = articleDao.queryById(item.articleId) ?: return null
            val rawPlayableHtml = item.summaryHtmlContent?.takeIf { it.isNotBlank() } ?: return null
            val conversionMode = conversionModeProvider()
            val shouldConvert =
                conversionMode != TraditionalChineseConversionPreference.Off &&
                    TraditionalChineseConverter.shouldConvert(
                        articleWithFeed.article.title,
                        rawPlayableHtml,
                        articleWithFeed.feed.name,
                    )
            val finalTitle =
                if (shouldConvert) {
                    TraditionalChineseConverter.convertPlainTextForced(item.title, conversionMode)
                } else {
                    item.title
                }
            val finalHtml =
                if (shouldConvert) {
                    TraditionalChineseConverter.convertHtmlForced(rawPlayableHtml, conversionMode)
                } else {
                    rawPlayableHtml
                }
            return TtsQueuePlayableArticle(
                item =
                    item.copy(
                        title = finalTitle,
                        publishedAtMillis = item.publishedAtMillis ?: articleWithFeed.article.date.time,
                    ),
                htmlContent = finalHtml,
                segmentCharCounts = segmentCharCountsProvider(finalHtml),
            )
        }

        return articleDao.queryById(item.articleId)?.let { articleWithFeed ->
            val playableHtml =
                resolvePlayableHtmlContent(
                    rawDescription = articleWithFeed.article.rawDescription,
                    shortDescription = articleWithFeed.article.shortDescription,
                    title = articleWithFeed.article.title,
                ) ?: item.htmlContent ?: return null
            buildPlayableArticle(articleWithFeed, playableHtml)
        }
    }

    override suspend fun getById(articleId: String): TtsQueuePlayableArticle? {
        return articleDao.queryById(articleId)?.let { articleWithFeed ->
            val playableHtml =
                resolvePlayableHtmlContent(
                    rawDescription = articleWithFeed.article.rawDescription,
                    shortDescription = articleWithFeed.article.shortDescription,
                    title = articleWithFeed.article.title,
                ) ?: return null
            buildPlayableArticle(articleWithFeed, playableHtml)
        }
    }

    private fun buildPlayableArticle(
        articleWithFeed: ArticleWithFeed,
        playableHtml: String,
    ): TtsQueuePlayableArticle {
        val mode = conversionModeProvider()
        val shouldConvert =
            mode != TraditionalChineseConversionPreference.Off &&
                TraditionalChineseConverter.shouldConvert(
                    articleWithFeed.article.title,
                    playableHtml,
                    articleWithFeed.feed.name,
                )
        val convertedHtml =
            if (shouldConvert) {
                TraditionalChineseConverter.convertHtmlForced(playableHtml, mode)
            } else {
                playableHtml
            }
        val queueItem = articleWithFeed.toQueueItem()
        val finalItem =
            if (shouldConvert) {
                queueItem.copy(
                    title = TraditionalChineseConverter.convertPlainTextForced(queueItem.title, mode),
                    htmlContent = convertedHtml,
                )
            } else {
                queueItem
            }
        return TtsQueuePlayableArticle(
            item = finalItem,
            htmlContent = convertedHtml,
            segmentCharCounts = htmlSegmentCharCounts(convertedHtml),
        )
    }

    override suspend fun isUnread(articleId: String): Boolean {
        if (isSyntheticDailyBriefArticleId(articleId)) return false
        return articleDao.queryIsUnreadByArticleId(articleId) ?: false
    }

    override suspend fun markAsRead(articleId: String) {
        if (isSyntheticDailyBriefArticleId(articleId)) return
        rssService.get().markAsRead(
            groupId = null,
            feedId = null,
            articleId = articleId,
            before = null,
            isUnread = false,
        )
    }

    override fun observeIsStarred(articleId: String): Flow<Boolean> {
        if (isSyntheticDailyBriefArticleId(articleId)) return flowOf(false)
        return articleDao.queryIsStarredByArticleId(articleId).map { it == true }
    }

    override suspend fun markAsStarred(articleId: String, isStarred: Boolean) {
        if (isSyntheticDailyBriefArticleId(articleId)) return
        rssService.get().markAsStarred(articleId = articleId, isStarred = isStarred)
    }
}

@Singleton
class TextToSpeechQueuePlaybackClient
@Inject
constructor(
    private val textToSpeechManager: TextToSpeechManager,
) : TtsQueuePlaybackClient {
    override val events: Flow<TtsPlaybackEvent> =
        textToSpeechManager.events.map { event ->
            when (event) {
                TextToSpeechManager.Event.Completed -> TtsPlaybackEvent.Completed
                is TextToSpeechManager.Event.Progress ->
                    TtsPlaybackEvent.Progress(current = event.current, total = event.total)
                is TextToSpeechManager.Event.Failed -> TtsPlaybackEvent.Failed
            }
        }

    override suspend fun play(article: TtsQueuePlayableArticle, startSegmentIndex: Int) {
        textToSpeechManager.readHtml(
            htmlContent = article.htmlContent,
            startSegmentIndex = startSegmentIndex,
        )
    }

    override suspend fun play(
        article: TtsQueuePlayableArticle,
        startSegmentIndex: Int,
        speed: Float,
    ) {
        textToSpeechManager.setSpeechRate(speed)
        textToSpeechManager.readHtml(
            htmlContent = article.htmlContent,
            startSegmentIndex = startSegmentIndex,
        )
    }

    override fun setTtsSpeed(speed: Float) {
        textToSpeechManager.setSpeechRate(speed)
    }

    override fun stop() {
        textToSpeechManager.stop()
    }
}

@Singleton
class CompositeQueuePlaybackClient
@Inject
constructor(
    private val ttsClient: TextToSpeechQueuePlaybackClient,
    private val azureTtsClient: AzureTtsPlaybackClient,
    private val audioPlayer: EmbeddedAudioPlayer,
    private val settingsProvider: SettingsProvider,
) : TtsQueuePlaybackClient {
    override val events: Flow<TtsPlaybackEvent> =
        merge(ttsClient.events, azureTtsClient.events, audioPlayer.events)

    override suspend fun play(article: TtsQueuePlayableArticle, startSegmentIndex: Int) {
        play(article = article, startSegmentIndex = startSegmentIndex, speed = 1.0f)
    }

    override suspend fun play(
        article: TtsQueuePlayableArticle,
        startSegmentIndex: Int,
        speed: Float,
    ) {
        audioPlayer.stop()
        val settings = settingsProvider.settings
        val azureConfig = settings.azureTtsConfig
        val aiPresets = settings.aiConfigPresets
        if (azureConfig.appliesTo(article.item.contentType, aiPresets)) {
            ttsClient.stop()
            azureTtsClient.play(
                article = article,
                startSegmentIndex = startSegmentIndex,
                speed = speed,
                config = azureConfig,
                aiPresets = aiPresets,
                onFallbackToSystemTts = { fallbackArticle, fallbackIndex, fallbackSpeed ->
                    ttsClient.play(fallbackArticle, fallbackIndex, fallbackSpeed)
                },
            )
        } else {
            azureTtsClient.stop()
            ttsClient.play(article, startSegmentIndex, speed)
        }
    }

    override fun setTtsSpeed(speed: Float) {
        ttsClient.setTtsSpeed(speed)
        azureTtsClient.setSpeechRate(speed)
    }

    override suspend fun playAudio(
        article: TtsQueuePlayableArticle,
        startPositionMs: Long,
        speed: Float,
    ) {
        ttsClient.stop()
        azureTtsClient.stop()
        val audioUrl = article.item.audioUrl?.takeIf { it.isNotBlank() } ?: return
        audioPlayer.play(
            url = audioUrl,
            referer = article.item.audioReferer,
            startPositionMs = startPositionMs,
            speed = speed,
        )
    }

    override fun pause() {
        ttsClient.stop()
        azureTtsClient.stop()
        audioPlayer.pause()
    }

    override fun seekAudio(positionMs: Long) {
        audioPlayer.seekTo(positionMs)
    }

    override fun setAudioSpeed(speed: Float) {
        audioPlayer.setSpeed(speed)
    }

    override fun stop() {
        ttsClient.stop()
        azureTtsClient.stop()
        audioPlayer.stop()
    }
}

const val DAILY_BRIEF_TTS_ID_PREFIX = "daily-brief:"

fun isSyntheticDailyBriefArticleId(articleId: String): Boolean =
    articleId.startsWith(DAILY_BRIEF_TTS_ID_PREFIX)

fun ArticleWithFeed.toQueueItem(): TtsQueueItem =
    TtsQueueItem(
        articleId = article.id,
        title = article.title,
        feedName = feed.name,
        publishedAtMillis = article.date.time,
        imageUrl = article.img,
        htmlContent =
            resolvePlayableHtmlContent(
                rawDescription = article.rawDescription,
                shortDescription = article.shortDescription,
                title = article.title,
            ),
    )

fun ArticleWithFeed.toAudioQueueItem(
    audioUrl: String,
    audioTitle: String? = null,
): TtsQueueItem =
    TtsQueueItem(
        articleId = article.id,
        title = audioTitle?.takeIf { it.isNotBlank() } ?: article.title,
        feedName = feed.name,
        publishedAtMillis = article.date.time,
        imageUrl = article.img,
        contentType = TtsQueueContentType.EmbeddedAudio,
        audioUrl = audioUrl,
        audioReferer = article.link.takeIf { it.isNotBlank() },
    )

fun ArticleWithFeed.toSummaryQueueItem(summaryHtmlContent: String, estimatedDurationMs: Long): TtsQueueItem =
    TtsQueueItem(
        articleId = article.id,
        title = article.title,
        feedName = feed.name,
        publishedAtMillis = article.date.time,
        imageUrl = article.img,
        contentType = TtsQueueContentType.AiSummary,
        summaryHtmlContent = summaryHtmlContent,
        estimatedDurationMs = estimatedDurationMs,
    )

fun buildSummaryHtmlContent(title: String, feedName: String, summary: String): String =
    listOf(title, feedName, summary)
        .filter { it.isNotBlank() }
        .joinToString(separator = "。")
        .let { "<p>${it.escapeHtml()}</p>" }

private fun String.escapeHtml(): String =
    replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")

internal fun resolvePlayableHtmlContent(
    rawDescription: String,
    shortDescription: String,
    title: String,
): String? {
    val preferred =
        rawDescription.takeIf { it.isNotBlank() }
            ?: shortDescription.takeIf { it.isNotBlank() }?.let { "<p>$it</p>" }
            ?: title.takeIf { it.isNotBlank() }?.let { "<p>$it</p>" }
    return preferred?.takeIf { it.isNotBlank() }?.let(VideoNoiseCleaner::cleanHtml)
}
