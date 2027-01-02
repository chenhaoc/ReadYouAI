package me.ash.reader.domain.service

import android.content.Context
import androidx.room.withTransaction
import coil.ImageLoader
import coil.annotation.ExperimentalCoilApi
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import me.ash.reader.domain.data.DiffMapHolder
import me.ash.reader.domain.data.SyncLogger
import me.ash.reader.domain.model.article.ArchivedArticle
import me.ash.reader.domain.repository.AiSummaryRunDao
import me.ash.reader.domain.repository.ArticleDao
import me.ash.reader.domain.repository.FeedDao
import me.ash.reader.domain.repository.ReadArticleCleanupCandidate
import me.ash.reader.infrastructure.db.AndroidDatabase
import me.ash.reader.infrastructure.di.IODispatcher
import me.ash.reader.infrastructure.rss.ReaderCacheHelper
import me.ash.reader.ui.ext.getLatestApk
import okhttp3.OkHttpClient
import timber.log.Timber

data class StorageUsageSummary(
    val imageCacheBytes: Long = 0L,
    val fullContentCacheBytes: Long = 0L,
    val httpCacheBytes: Long = 0L,
    val onlineTtsCacheBytes: Long = 0L,
    val tempAndLogsBytes: Long = 0L,
    val databaseBytes: Long = 0L,
    val readArticlesCount: Int = 0,
    val aiSummaryRunsCount: Int = 0,
) {
    val totalCacheBytes: Long
        get() =
            imageCacheBytes +
                fullContentCacheBytes +
                httpCacheBytes +
                onlineTtsCacheBytes +
                tempAndLogsBytes

    val totalMeasuredBytes: Long
        get() = totalCacheBytes + databaseBytes
}

private const val RETENTION_DAY_MILLIS = 24L * 60L * 60L * 1000L

enum class OldReadArticleRetentionWindow(val ageMillis: Long?) {
    OLDER_THAN_7_DAYS(7L * RETENTION_DAY_MILLIS),
    OLDER_THAN_30_DAYS(30L * RETENTION_DAY_MILLIS),
    OLDER_THAN_90_DAYS(90L * RETENTION_DAY_MILLIS),
    ALL_READ(null),
}

data class StorageCleanupResult(
    val freedBytes: Long = 0L,
    val deletedArticlesCount: Int = 0,
    val deletedRunsCount: Int = 0,
)

@Singleton
class StorageCleanupService
@Inject
constructor(
    @ApplicationContext private val context: Context,
    @IODispatcher private val ioDispatcher: CoroutineDispatcher,
    private val imageLoader: ImageLoader,
    private val okHttpClient: OkHttpClient,
    private val readerCacheHelper: ReaderCacheHelper,
    private val syncLogger: SyncLogger,
    private val accountService: AccountService,
    private val articleDao: ArticleDao,
    private val feedDao: FeedDao,
    private val aiSummaryRunDao: AiSummaryRunDao,
    private val androidDatabase: AndroidDatabase,
    private val diffMapHolder: DiffMapHolder,
) {
    private val imageCacheDir: File
        get() = context.cacheDir.resolve("images")

    private val fullContentCacheDir: File
        get() = context.cacheDir.resolve("readability")

    private val httpCacheDir: File
        get() = context.cacheDir.resolve("http")

    private val exportsCacheDir: File
        get() = context.cacheDir.resolve("exports")

    private val azureTtsCacheDir: File
        get() = context.cacheDir.resolve("azure_tts")

    private val syncLogsDir: File
        get() = syncLogger.logDir

    private val latestApkFile: File
        get() = context.getLatestApk()

    suspend fun inspectUsage(): StorageUsageSummary =
        withContext(ioDispatcher) {
            diffMapHolder.commitDiffsToDbAndAwait()
            val accountId = accountService.getCurrentAccountId()
            StorageUsageSummary(
                imageCacheBytes = directorySizeBytes(imageCacheDir),
                fullContentCacheBytes = directorySizeBytes(fullContentCacheDir),
                httpCacheBytes = directorySizeBytes(httpCacheDir),
                onlineTtsCacheBytes = directorySizeBytes(azureTtsCacheDir),
                tempAndLogsBytes = computeTempAndLogsBytes(),
                databaseBytes = computeDatabaseBytes(),
                readArticlesCount = articleDao.countReadNonStarred(accountId),
                aiSummaryRunsCount = aiSummaryRunDao.countDeletableTerminalRuns(accountId),
            )
        }

    suspend fun clearAllCaches(): StorageCleanupResult =
        withContext(ioDispatcher) {
            val before =
                directorySizeBytes(imageCacheDir) +
                    directorySizeBytes(fullContentCacheDir) +
                    directorySizeBytes(httpCacheDir) +
                    directorySizeBytes(azureTtsCacheDir) +
                    computeTempAndLogsBytes()

            clearImageCacheInternal()
            readerCacheHelper.clearAllAccountsCache()
            clearHttpCacheInternal()
            deleteDirectoryContents(azureTtsCacheDir)
            clearTempAndLogsInternal()

            val after =
                directorySizeBytes(imageCacheDir) +
                    directorySizeBytes(fullContentCacheDir) +
                    directorySizeBytes(httpCacheDir) +
                    directorySizeBytes(azureTtsCacheDir) +
                    computeTempAndLogsBytes()
            StorageCleanupResult(freedBytes = (before - after).coerceAtLeast(0L))
        }

    suspend fun clearImageCache(): StorageCleanupResult =
        withContext(ioDispatcher) {
            val before = directorySizeBytes(imageCacheDir)
            clearImageCacheInternal()
            val after = directorySizeBytes(imageCacheDir)
            StorageCleanupResult(freedBytes = (before - after).coerceAtLeast(0L))
        }

    suspend fun clearFullContentCache(): StorageCleanupResult =
        withContext(ioDispatcher) {
            val before = directorySizeBytes(fullContentCacheDir)
            readerCacheHelper.clearAllAccountsCache()
            val after = directorySizeBytes(fullContentCacheDir)
            StorageCleanupResult(freedBytes = (before - after).coerceAtLeast(0L))
        }

    suspend fun clearHttpCache(): StorageCleanupResult =
        withContext(ioDispatcher) {
            val before = directorySizeBytes(httpCacheDir)
            clearHttpCacheInternal()
            val after = directorySizeBytes(httpCacheDir)
            StorageCleanupResult(freedBytes = (before - after).coerceAtLeast(0L))
        }

    suspend fun clearOnlineTtsCache(): StorageCleanupResult =
        withContext(ioDispatcher) {
            val before = directorySizeBytes(azureTtsCacheDir)
            deleteDirectoryContents(azureTtsCacheDir)
            val after = directorySizeBytes(azureTtsCacheDir)
            StorageCleanupResult(freedBytes = (before - after).coerceAtLeast(0L))
        }

    suspend fun clearTempAndLogs(): StorageCleanupResult =
        withContext(ioDispatcher) {
            val before = computeTempAndLogsBytes()
            clearTempAndLogsInternal()
            val after = computeTempAndLogsBytes()
            StorageCleanupResult(freedBytes = (before - after).coerceAtLeast(0L))
        }

    suspend fun clearOldReadArticles(
        window: OldReadArticleRetentionWindow,
        nowMillis: Long = System.currentTimeMillis(),
    ): StorageCleanupResult =
        withContext(ioDispatcher) {
            diffMapHolder.commitDiffsToDbAndAwait()
            val accountId = accountService.getCurrentAccountId()
            val beforeBytes = computeDatabaseBytes() + directorySizeBytes(fullContentCacheDir)
            val candidates = articleDao.queryReadNonStarredCleanupCandidates(accountId)
            val selected = selectReadArticlesForCleanup(candidates, window, nowMillis)
            if (selected.isEmpty()) {
                return@withContext StorageCleanupResult(freedBytes = 0L, deletedArticlesCount = 0)
            }

            var deletedCount = 0
            selected.chunked(CLEANUP_DB_CHUNK_SIZE).forEach { chunk ->
                val chunkIds = chunk.map { it.id }.toSet()
                val deletedChunk =
                    androidDatabase.withTransaction {
                        val eligibleIds = articleDao.queryEligibleArchivedIds(accountId, chunkIds).toSet()
                        if (eligibleIds.isEmpty()) {
                            emptyList()
                        } else {
                            val removed = articleDao.deleteArchivedByIdSet(accountId, eligibleIds)
                            if (removed <= 0) {
                                emptyList()
                            } else {
                                val matched = chunk.filter { it.id in eligibleIds }
                                insertArchivedArticlesDedup(
                                    matched.map {
                                        ArchivedArticle(feedId = it.feedId, link = it.link, articleId = it.id)
                                    }
                                )
                                matched
                            }
                        }
                    }
                deletedChunk.forEach { readerCacheHelper.deleteCacheFor(it.id, accountId) }
                deletedCount += deletedChunk.size
            }

            if (deletedCount > 0) {
                compactDatabaseInternal(throwOnFailure = false)
            }

            val afterBytes = computeDatabaseBytes() + directorySizeBytes(fullContentCacheDir)
            StorageCleanupResult(
                freedBytes = (beforeBytes - afterBytes).coerceAtLeast(0L),
                deletedArticlesCount = deletedCount,
            )
        }

    suspend fun clearAiSummaryRunHistory(): StorageCleanupResult =
        withContext(ioDispatcher) {
            val accountId = accountService.getCurrentAccountId()
            val beforeBytes = computeDatabaseBytes()
            val deletedRuns = aiSummaryRunDao.deleteDeletableTerminalRuns(accountId)
            if (deletedRuns > 0) {
                compactDatabaseInternal()
            }
            val afterBytes = computeDatabaseBytes()
            StorageCleanupResult(
                freedBytes = (beforeBytes - afterBytes).coerceAtLeast(0L),
                deletedRunsCount = deletedRuns,
            )
        }

    suspend fun compactDatabase(): StorageCleanupResult =
        withContext(ioDispatcher) {
            val beforeBytes = computeDatabaseBytes()
            compactDatabaseInternal(throwOnFailure = true)
            val afterBytes = computeDatabaseBytes()
            StorageCleanupResult(freedBytes = (beforeBytes - afterBytes).coerceAtLeast(0L))
        }

    @OptIn(ExperimentalCoilApi::class)
    private fun clearImageCacheInternal() {
        runCatching { imageLoader.memoryCache?.clear() }
            .onFailure { Timber.w(it, "Failed to clear Coil memory cache") }
        val diskCache = imageLoader.diskCache
        if (diskCache != null) {
            runCatching { diskCache.clear() }
                .onFailure { Timber.w(it, "Failed to clear Coil disk cache") }
        } else {
            deleteDirectoryContents(imageCacheDir)
        }
    }

    private fun clearHttpCacheInternal() {
        val cache = okHttpClient.cache
        if (cache != null) {
            runCatching { cache.evictAll() }
                .onFailure { Timber.w(it, "Failed to evict OkHttp cache") }
        } else {
            deleteDirectoryContents(httpCacheDir)
        }
    }

    private suspend fun clearTempAndLogsInternal() {
        deleteDirectoryContents(exportsCacheDir)
        runCatching { syncLogger.clear() }
            .onFailure { Timber.w(it, "Failed to clear sync logs") }
        runCatching {
            val apk = latestApkFile
            if (apk.exists()) apk.delete()
        }.onFailure { Timber.w(it, "Failed to delete cached APK") }
    }

    private suspend fun insertArchivedArticlesDedup(items: List<ArchivedArticle>) {
        if (items.isEmpty()) return
        val nonNullIds = items.mapNotNull { it.articleId }.toSet()
        val existingIds =
            if (nonNullIds.isNotEmpty()) {
                feedDao.queryExistingArchivedArticleIds(nonNullIds).toSet()
            } else {
                emptySet()
            }
        val toInsert =
            items
                .filter { it.articleId == null || it.articleId !in existingIds }
                .distinctBy { it.articleId?.let { id -> "${it.feedId}:$id" } ?: it }
        if (toInsert.isNotEmpty()) {
            feedDao.insertArchivedArticles(toInsert)
        }
    }

    private fun compactDatabaseInternal(throwOnFailure: Boolean = false) {
        val result =
            runCatching {
                val db = androidDatabase.openHelper.writableDatabase
                db.query("PRAGMA wal_checkpoint(TRUNCATE)").use { cursor -> cursor.moveToFirst() }
                db.execSQL("VACUUM")
                db.query("PRAGMA wal_checkpoint(TRUNCATE)").use { cursor -> cursor.moveToFirst() }
            }
        result.onFailure { Timber.w(it, "Failed to compact Reader database") }
        if (throwOnFailure) {
            result.getOrThrow()
        }
    }

    private fun computeTempAndLogsBytes(): Long {
        val exportsBytes = directorySizeBytes(exportsCacheDir)
        val logsBytes = directorySizeBytes(syncLogsDir)
        val apkBytes = latestApkFile.takeIf { it.isFile }?.length() ?: 0L
        return exportsBytes + logsBytes + apkBytes
    }

    private fun computeDatabaseBytes(): Long {
        val dbFile = context.getDatabasePath(DATABASE_NAME)
        val parent = dbFile.parentFile ?: return if (dbFile.isFile) dbFile.length() else 0L
        val candidates =
            listOf(
                dbFile,
                File(parent, "$DATABASE_NAME-wal"),
                File(parent, "$DATABASE_NAME-shm"),
                File(parent, "$DATABASE_NAME-journal"),
            )
        return candidates.sumOf { file -> if (file.isFile) file.length() else 0L }
    }

    companion object {
        private const val DATABASE_NAME = "Reader"
        private const val CLEANUP_DB_CHUNK_SIZE = 500
    }
}

internal fun selectReadArticlesForCleanup(
    candidates: List<ReadArticleCleanupCandidate>,
    window: OldReadArticleRetentionWindow,
    nowMillis: Long,
): List<ReadArticleCleanupCandidate> {
    val ageMillis = window.ageMillis ?: return candidates
    val cutoffMillis = nowMillis - ageMillis
    return candidates.filter { candidate ->
        val effectiveMillis = (candidate.updateAt ?: candidate.date).time
        effectiveMillis < cutoffMillis
    }
}

internal fun directorySizeBytes(root: File): Long {
    if (!root.exists()) return 0L
    if (root.isFile) return root.length()
    var total = 0L
    root.walkTopDown().forEach { file ->
        if (file.isFile) {
            total += file.length()
        }
    }
    return total
}

internal fun deleteDirectoryContents(root: File) {
    if (!root.exists()) return
    root.listFiles()?.forEach { child ->
        runCatching { child.deleteRecursively() }
    }
}

internal fun formatStorageSize(bytes: Long): String {
    val safeBytes = bytes.coerceAtLeast(0L)
    if (safeBytes < 1024L) return "$safeBytes B"
    val kb = safeBytes / 1024.0
    if (kb < 1024.0) return String.format(Locale.US, "%.1f KB", kb)
    val mb = kb / 1024.0
    if (mb < 1024.0) return String.format(Locale.US, "%.1f MB", mb)
    val gb = mb / 1024.0
    return String.format(Locale.US, "%.2f GB", gb)
}
