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
    private val file: File
        get() = File(context.filesDir, FILE_NAME)

    fun load(): List<String> =
        synchronized(lock) {
            runCatching {
                val target = file
                if (!target.isFile) return@runCatching emptyList()
                val type = object : TypeToken<List<String>>() {}.type
                gson.fromJson<List<String>>(target.readText(), type).orEmpty()
            }.getOrDefault(emptyList())
        }

    fun record(query: String): List<String> =
        synchronized(lock) {
            val updated = addSearchHistoryItem(load(), query)
            saveInternal(updated)
            updated
        }

    fun remove(query: String): List<String> =
        synchronized(lock) {
            val updated = removeSearchHistoryItem(load(), query)
            saveInternal(updated)
            updated
        }

    fun clear(): List<String> =
        synchronized(lock) {
            saveInternal(emptyList())
            emptyList()
        }

    private fun saveInternal(items: List<String>) {
        runCatching {
            file.parentFile?.mkdirs()
            file.writeText(gson.toJson(items))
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
