package me.ash.reader.infrastructure.android

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import me.ash.reader.domain.model.ai.DailyBriefRecord

const val DAILY_BRIEF_CACHE_MAX_ENTRIES = 30
private const val DAILY_BRIEF_CACHE_FILE_NAME = "daily_brief_cache.json"

object DailyBriefCacheCodec {
    private val json = Json { ignoreUnknownKeys = true }

    fun decode(raw: String?): List<DailyBriefRecord> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching { json.decodeFromString<List<DailyBriefRecord>>(raw) }
            .getOrDefault(emptyList())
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
    private val cacheFile: File
        get() = File(context.filesDir, DAILY_BRIEF_CACHE_FILE_NAME)

    suspend fun get(cacheKey: String): DailyBriefRecord? =
        withContext(Dispatchers.IO) {
            mutex.withLock {
                val records = readRecordsLocked()
                DailyBriefCacheCodec.find(records, cacheKey)
            }
        }

    suspend fun put(record: DailyBriefRecord) =
        withContext(Dispatchers.IO) {
            mutex.withLock {
                val updated = DailyBriefCacheCodec.upsert(readRecordsLocked(), record)
                writeRecordsLocked(updated)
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

    private fun readRecordsLocked(): List<DailyBriefRecord> {
        val file = cacheFile
        if (!file.exists()) return emptyList()
        val raw = runCatching { file.readText(Charsets.UTF_8) }.getOrNull()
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
