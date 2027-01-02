package me.ash.reader.infrastructure.android

import android.content.Context
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class GlobalSearchHistoryStore
@Inject
constructor(
    @ApplicationContext private val context: Context,
) {
    private val gson = Gson()
    private val lock = Any()
    private fun fileForAccount(accountId: Int?): File =
        if (accountId != null) {
            File(context.filesDir, "global_search_history_$accountId.json")
        } else {
            File(context.filesDir, FILE_NAME)
        }

    fun load(accountId: Int? = null): List<String> =
        synchronized(lock) {
            runCatching {
                val target = fileForAccount(accountId)
                val source =
                    if (target.isFile) {
                        target
                    } else if (accountId != null) {
                        File(context.filesDir, FILE_NAME).takeIf { it.isFile }
                    } else {
                        null
                    }
                if (source == null || !source.isFile) return@runCatching emptyList()
                val type = object : TypeToken<List<String>>() {}.type
                gson.fromJson<List<String>>(source.readText(), type).orEmpty()
            }.getOrDefault(emptyList())
        }

    fun record(query: String, accountId: Int? = null): List<String> =
        synchronized(lock) {
            val updated = addSearchHistoryItem(load(accountId), query)
            saveInternal(updated, accountId)
            updated
        }

    fun remove(query: String, accountId: Int? = null): List<String> =
        synchronized(lock) {
            val updated = removeSearchHistoryItem(load(accountId), query)
            saveInternal(updated, accountId)
            updated
        }

    fun clear(accountId: Int? = null): List<String> =
        synchronized(lock) {
            saveInternal(emptyList(), accountId)
            emptyList()
        }

    private fun saveInternal(items: List<String>, accountId: Int? = null) {
        runCatching {
            val target = fileForAccount(accountId)
            target.parentFile?.mkdirs()
            val tmp = File(target.parentFile, "${target.name}.tmp")
            tmp.writeText(gson.toJson(items))
            if (!tmp.renameTo(target)) {
                target.writeText(tmp.readText())
                tmp.delete()
            }
        }
    }

    companion object {
        private const val FILE_NAME = "global_search_history.json"
    }
}

internal fun addSearchHistoryItem(
    existing: List<String>,
    query: String,
    maxItems: Int = 15,
): List<String> {
    val trimmed = query.trim()
    if (trimmed.isEmpty()) return existing
    return (listOf(trimmed) + existing.filterNot { it.equals(trimmed, ignoreCase = true) })
        .take(maxItems.coerceAtLeast(1))
}

internal fun removeSearchHistoryItem(
    existing: List<String>,
    query: String,
): List<String> = existing.filterNot { it == query }
