package me.ash.reader.infrastructure.android

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import me.ash.reader.domain.model.ai.DailyBriefRecord
import me.ash.reader.domain.repository.parseDailyBriefCacheKey
import me.ash.reader.domain.repository.repairDailyBriefRecord

const val DAILY_BRIEF_CACHE_MAX_ENTRIES = 200
private const val DAILY_BRIEF_CACHE_FILE_NAME = "daily_brief_cache.json"
private const val UNREAD_FILTER_INDEX = 1
private const val MILLIS_PER_DAY = 86_400_000L

object DailyBriefCacheCodec {
    private val json = Json { ignoreUnknownKeys = true }

    fun decode(raw: String?): List<DailyBriefRecord> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching {
            json.decodeFromString<List<DailyBriefRecord>>(raw).map(::repairDailyBriefRecord)
        }.getOrDefault(emptyList())
    }

    fun encode(records: List<DailyBriefRecord>): String = json.encodeToString(records)

    fun upsert(
        existing: List<DailyBriefRecord>,
        record: DailyBriefRecord,
        maxEntries: Int = DAILY_BRIEF_CACHE_MAX_ENTRIES,
    ): List<DailyBriefRecord> {
        val normalizedMax = maxEntries.coerceAtLeast(1)
        return buildList {
            add(record)
            existing.forEach { current ->
                if (current.cacheKey != record.cacheKey) {
                    add(current)
                }
            }
        }.take(normalizedMax)
    }

    fun pruneExpired(
        records: List<DailyBriefRecord>,
        nowMillis: Long,
        globalRetentionDays: Int,
        unreadRetentionDays: Int,
        maxEntries: Int = DAILY_BRIEF_CACHE_MAX_ENTRIES,
    ): List<DailyBriefRecord> {
        val normalizedMax = maxEntries.coerceAtLeast(1)
        return records
            .filter { record ->
                val isUnreadScope =
                    parseDailyBriefCacheKey(record.cacheKey)?.filterIndex == UNREAD_FILTER_INDEX
                val effectiveDays =
                    if (isUnreadScope && unreadRetentionDays >= 0) {
                        unreadRetentionDays
                    } else {
                        globalRetentionDays
                    }
                if (effectiveDays <= 0) {
                    true
                } else {
                    nowMillis - record.generatedAtMillis <= effectiveDays * MILLIS_PER_DAY
                }
            }
            .take(normalizedMax)
    }

    fun find(existing: List<DailyBriefRecord>, cacheKey: String): DailyBriefRecord? =
        existing.firstOrNull { it.cacheKey == cacheKey }
}

@Singleton
class DailyBriefCacheStore
@Inject
constructor(
    @ApplicationContext private val context: Context,
) {
    private val mutex = Mutex()
    private val _cacheVersion = MutableStateFlow(0L)
    val cacheVersion: StateFlow<Long> = _cacheVersion.asStateFlow()
    private val cacheFile: File
        get() = File(context.filesDir, DAILY_BRIEF_CACHE_FILE_NAME)

    suspend fun get(cacheKey: String): DailyBriefRecord? =
        withContext(Dispatchers.IO) {
            mutex.withLock {
                val records = readRecordsLocked()
                DailyBriefCacheCodec.find(records, cacheKey)
            }
        }

    suspend fun put(
        record: DailyBriefRecord,
        globalRetentionDays: Int = 30,
        unreadRetentionDays: Int = 7,
    ): Set<String> =
        withContext(Dispatchers.IO) {
            mutex.withLock {
                val existing = readRecordsLocked(throwOnIoError = true)
                val upserted =
                    DailyBriefCacheCodec.upsert(
                        existing = existing,
                        record = record,
                        maxEntries = Int.MAX_VALUE,
                    )
                val pruned =
                    DailyBriefCacheCodec.pruneExpired(
                        records = upserted,
                        nowMillis = System.currentTimeMillis(),
                        globalRetentionDays = globalRetentionDays,
                        unreadRetentionDays = unreadRetentionDays,
                        maxEntries = DAILY_BRIEF_CACHE_MAX_ENTRIES,
                    )
                val keptKeys = pruned.mapTo(hashSetOf()) { it.cacheKey }
                val removedKeys =
                    upserted
                        .map { it.cacheKey }
                        .filterNotTo(linkedSetOf()) { it in keptKeys }
                writeRecordsLocked(pruned)
                _cacheVersion.update { it + 1L }
                removedKeys
            }
        }

    suspend fun pruneExpired(
        globalRetentionDays: Int,
        unreadRetentionDays: Int,
    ): Int =
        pruneExpiredReturningRemovedKeys(
            globalRetentionDays = globalRetentionDays,
            unreadRetentionDays = unreadRetentionDays,
        ).size

    suspend fun pruneExpiredReturningRemovedKeys(
        globalRetentionDays: Int,
        unreadRetentionDays: Int,
    ): Set<String> =
        withContext(Dispatchers.IO) {
            mutex.withLock {
                val existing = readRecordsLocked(throwOnIoError = true)
                if (existing.isEmpty()) return@withLock emptySet()
                val pruned =
                    DailyBriefCacheCodec.pruneExpired(
                        records = existing,
                        nowMillis = System.currentTimeMillis(),
                        globalRetentionDays = globalRetentionDays,
                        unreadRetentionDays = unreadRetentionDays,
                    )
                val keptKeys = pruned.mapTo(hashSetOf()) { it.cacheKey }
                val removedKeys =
                    existing
                        .map { it.cacheKey }
                        .filterNotTo(linkedSetOf()) { it in keptKeys }
                if (removedKeys.isNotEmpty()) {
                    writeRecordsLocked(pruned)
                    _cacheVersion.update { it + 1L }
                }
                removedKeys
            }
        }

    suspend fun clearByAccountId(accountId: Int): Set<String> =
        withContext(Dispatchers.IO) {
            mutex.withLock {
                val existing = readRecordsLocked(throwOnIoError = true)
                if (existing.isEmpty()) return@withLock emptySet()
                val prefix = "acc=$accountId|"
                val removedKeys =
                    existing
                        .filter { it.cacheKey.startsWith(prefix) }
                        .mapTo(linkedSetOf()) { it.cacheKey }
                if (removedKeys.isNotEmpty()) {
                    val remaining = existing.filterNot { it.cacheKey in removedKeys }
                    writeRecordsLocked(remaining)
                    _cacheVersion.update { it + 1L }
                }
                removedKeys
            }
        }

    suspend fun clearAll(): Int =
        withContext(Dispatchers.IO) {
            mutex.withLock {
                val existingCount = readRecordsLocked().size
                if (cacheFile.exists()) {
                    cacheFile.delete()
                }
                if (existingCount > 0) {
                    _cacheVersion.update { it + 1L }
                }
                existingCount
            }
        }

    suspend fun count(): Int =
        withContext(Dispatchers.IO) {
            mutex.withLock { readRecordsLocked().size }
        }

    suspend fun updateReadState(cacheKey: String, isRead: Boolean): Boolean =
        withContext(Dispatchers.IO) {
            mutex.withLock {
                val existing = readRecordsLocked(throwOnIoError = true)
                var changed = false
                val updated =
                    existing.map { record ->
                        if (record.cacheKey == cacheKey && record.isRead != isRead) {
                            changed = true
                            record.copy(isRead = isRead)
                        } else {
                            record
                        }
                    }
                if (changed) {
                    writeRecordsLocked(updated)
                    _cacheVersion.update { it + 1L }
                }
                changed
            }
        }

    suspend fun cachedKeys(): Set<String> =
        withContext(Dispatchers.IO) {
            mutex.withLock {
                readRecordsLocked().mapTo(hashSetOf()) { it.cacheKey }
            }
        }

    suspend fun listAll(): List<DailyBriefRecord> =
        withContext(Dispatchers.IO) {
            mutex.withLock { readRecordsLocked() }
        }

    private fun readRecordsLocked(throwOnIoError: Boolean = false): List<DailyBriefRecord> {
        val file = cacheFile
        if (!file.exists()) return emptyList()
        val raw =
            if (throwOnIoError) {
                file.readText(Charsets.UTF_8)
            } else {
                runCatching { file.readText(Charsets.UTF_8) }.getOrNull()
            }
        return DailyBriefCacheCodec.decode(raw)
    }

    private fun writeRecordsLocked(records: List<DailyBriefRecord>) {
        val target = cacheFile
        target.parentFile?.mkdirs()
        val temp = File(target.parentFile, "${target.name}.tmp")
        temp.writeText(DailyBriefCacheCodec.encode(records), Charsets.UTF_8)
        if (!temp.renameTo(target)) {
            target.writeText(DailyBriefCacheCodec.encode(records), Charsets.UTF_8)
            temp.delete()
        }
    }
}
