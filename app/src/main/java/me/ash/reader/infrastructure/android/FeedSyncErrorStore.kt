package me.ash.reader.infrastructure.android

import android.content.Context
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

data class FeedSyncErrorRecord(
    val accountId: Int,
    val feedId: String,
    val consecutiveFailures: Int,
    val lastFailedAtMillis: Long,
    val lastErrorMessage: String,
)

@Singleton
class FeedSyncErrorStore
@Inject
constructor(
    @ApplicationContext private val context: Context,
) {
    private val gson = Gson()
    private val lock = Any()
    private var cachedRecords: MutableList<FeedSyncErrorRecord>? = null
    private val file: File
        get() = File(context.filesDir, FILE_NAME)

    fun loadForAccount(accountId: Int): Map<String, FeedSyncErrorRecord> =
        synchronized(lock) {
            getOrLoadLocked()
                .filter { it.accountId == accountId }
                .associateBy { it.feedId }
        }

    fun recordFailure(
        accountId: Int,
        feedId: String,
        errorMessage: String,
        nowMillis: Long = System.currentTimeMillis(),
    ) {
        synchronized(lock) {
            val all = getOrLoadLocked()
            val existingIdx = all.indexOfFirst { it.accountId == accountId && it.feedId == feedId }
            val nextCount =
                if (existingIdx >= 0) all[existingIdx].consecutiveFailures + 1 else 1
            val updated =
                FeedSyncErrorRecord(
                    accountId = accountId,
                    feedId = feedId,
                    consecutiveFailures = nextCount,
                    lastFailedAtMillis = nowMillis,
                    lastErrorMessage = errorMessage.trim().ifBlank { "Sync failed" }.take(200),
                )
            if (existingIdx >= 0) {
                all[existingIdx] = updated
            } else {
                all.add(updated)
            }
            saveAllInternal(all)
        }
    }

    fun clearFailure(accountId: Int, feedId: String) {
        synchronized(lock) {
            val all = getOrLoadLocked()
            if (all.removeAll { it.accountId == accountId && it.feedId == feedId }) {
                saveAllInternal(all)
            }
        }
    }

    fun clearFailures(accountId: Int, feedIds: Collection<String>) {
        if (feedIds.isEmpty()) return
        val idSet = feedIds.toSet()
        synchronized(lock) {
            val all = getOrLoadLocked()
            if (all.removeAll { it.accountId == accountId && it.feedId in idSet }) {
                saveAllInternal(all)
            }
        }
    }

    fun clearAllForAccount(accountId: Int) {
        synchronized(lock) {
            val all = getOrLoadLocked()
            if (all.removeAll { it.accountId == accountId }) {
                saveAllInternal(all)
            }
        }
    }

    private fun getOrLoadLocked(): MutableList<FeedSyncErrorRecord> {
        cachedRecords?.let { return it }
        return loadAllInternal().toMutableList().also { cachedRecords = it }
    }

    private fun loadAllInternal(): List<FeedSyncErrorRecord> =
        runCatching {
            val target = file
            if (!target.isFile) return@runCatching emptyList()
            val type = object : TypeToken<List<FeedSyncErrorRecord>>() {}.type
            gson.fromJson<List<FeedSyncErrorRecord>>(target.readText(), type).orEmpty()
        }.getOrDefault(emptyList())

    private fun saveAllInternal(records: List<FeedSyncErrorRecord>) {
        runCatching {
            val target = file
            target.parentFile?.mkdirs()
            val tmp = File(target.parentFile, "$FILE_NAME.tmp")
            tmp.writeText(gson.toJson(records))
            if (!tmp.renameTo(target)) {
                target.writeText(tmp.readText())
                tmp.delete()
            }
        }
    }

    companion object {
        private const val FILE_NAME = "feed_sync_errors.json"
    }
}
