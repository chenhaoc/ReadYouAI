package me.ash.reader.infrastructure.android

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.util.Date
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import me.ash.reader.domain.model.ai.AiChatMessage

const val DAILY_BRIEF_CHAT_MAX_SESSIONS = 60
const val DAILY_BRIEF_CHAT_MAX_MESSAGES_PER_SESSION = 60
private const val DAILY_BRIEF_CHAT_CACHE_FILE_NAME = "daily_brief_chat_cache.json"

@Serializable
data class DailyBriefChatMessageRecord(
    val id: Long,
    val role: String,
    val content: String,
    val contextType: String = "manual",
    val createdAtMillis: Long,
)

@Serializable
data class DailyBriefChatSessionRecord(
    val cacheKey: String,
    val updatedAtMillis: Long,
    val messages: List<DailyBriefChatMessageRecord> = emptyList(),
)

object DailyBriefChatCodec {
    private val json = Json { ignoreUnknownKeys = true }

    fun decode(raw: String?): List<DailyBriefChatSessionRecord> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching { json.decodeFromString<List<DailyBriefChatSessionRecord>>(raw) }
            .getOrDefault(emptyList())
    }

    fun encode(sessions: List<DailyBriefChatSessionRecord>): String = json.encodeToString(sessions)

    fun appendMessage(
        existing: List<DailyBriefChatSessionRecord>,
        cacheKey: String,
        role: String,
        content: String,
        contextType: String = "manual",
        nowMillis: Long = System.currentTimeMillis(),
        maxSessions: Int = DAILY_BRIEF_CHAT_MAX_SESSIONS,
        maxMessagesPerSession: Int = DAILY_BRIEF_CHAT_MAX_MESSAGES_PER_SESSION,
    ): Pair<List<DailyBriefChatSessionRecord>, DailyBriefChatMessageRecord> {
        val currentSession = existing.firstOrNull { it.cacheKey == cacheKey }
        val nextId = (currentSession?.messages?.maxOfOrNull { it.id } ?: 0L) + 1L
        val message =
            DailyBriefChatMessageRecord(
                id = nextId,
                role = role,
                content = content,
                contextType = contextType,
                createdAtMillis = nowMillis,
            )
        val updatedMessages =
            (currentSession?.messages.orEmpty() + message).takeLast(maxMessagesPerSession.coerceAtLeast(1))
        val updatedSession =
            DailyBriefChatSessionRecord(
                cacheKey = cacheKey,
                updatedAtMillis = nowMillis,
                messages = updatedMessages,
            )
        val updatedSessions =
            buildList {
                add(updatedSession)
                existing.forEach { session ->
                    if (session.cacheKey != cacheKey) {
                        add(session)
                    }
                }
            }.sortedByDescending { it.updatedAtMillis }
                .take(maxSessions.coerceAtLeast(1))
        return updatedSessions to message
    }

    fun clearSession(
        existing: List<DailyBriefChatSessionRecord>,
        cacheKey: String,
    ): List<DailyBriefChatSessionRecord> = existing.filterNot { it.cacheKey == cacheKey }

    fun toAiChatMessages(
        cacheKey: String,
        records: List<DailyBriefChatMessageRecord>,
    ): List<AiChatMessage> =
        records.map { record ->
            AiChatMessage(
                id = record.id,
                articleId = cacheKey,
                role = record.role,
                content = record.content,
                contextType = record.contextType,
                createdAt = Date(record.createdAtMillis),
            )
        }
}

@Singleton
class DailyBriefChatStore
@Inject
constructor(
    @ApplicationContext private val context: Context,
) {
    private val mutex = Mutex()
    private val cacheFile: File
        get() = File(context.filesDir, DAILY_BRIEF_CHAT_CACHE_FILE_NAME)

    suspend fun getMessages(cacheKey: String): List<AiChatMessage> =
        withContext(Dispatchers.IO) {
            mutex.withLock {
                val session = readSessionsLocked().firstOrNull { it.cacheKey == cacheKey }
                DailyBriefChatCodec.toAiChatMessages(
                    cacheKey = cacheKey,
                    records = session?.messages.orEmpty(),
                )
            }
        }

    suspend fun appendMessage(
        cacheKey: String,
        role: String,
        content: String,
        contextType: String = "manual",
    ): AiChatMessage =
        withContext(Dispatchers.IO) {
            mutex.withLock {
                val existing = readSessionsLocked(throwOnIoError = true)
                val (updatedSessions, record) =
                    DailyBriefChatCodec.appendMessage(
                        existing = existing,
                        cacheKey = cacheKey,
                        role = role,
                        content = content,
                        contextType = contextType,
                    )
                writeSessionsLocked(updatedSessions)
                DailyBriefChatCodec.toAiChatMessages(cacheKey, listOf(record)).first()
            }
        }

    suspend fun clearMessages(cacheKey: String) =
        withContext(Dispatchers.IO) {
            mutex.withLock {
                val existing = readSessionsLocked(throwOnIoError = true)
                val updated = DailyBriefChatCodec.clearSession(existing, cacheKey)
                if (updated.size != existing.size) {
                    writeSessionsLocked(updated)
                }
            }
        }

    suspend fun removeSessions(cacheKeys: Set<String>) {
        if (cacheKeys.isEmpty()) return
        withContext(Dispatchers.IO) {
            mutex.withLock {
                val existing = readSessionsLocked(throwOnIoError = true)
                val updated = existing.filterNot { it.cacheKey in cacheKeys }
                if (updated.size != existing.size) {
                    writeSessionsLocked(updated)
                }
            }
        }
    }

    suspend fun clearByAccountId(accountId: Int) =
        withContext(Dispatchers.IO) {
            mutex.withLock {
                val existing = readSessionsLocked(throwOnIoError = true)
                val prefix = "acc=$accountId|"
                val updated = existing.filterNot { it.cacheKey.startsWith(prefix) }
                if (updated.size != existing.size) {
                    writeSessionsLocked(updated)
                }
            }
        }

    suspend fun clearAll() =
        withContext(Dispatchers.IO) {
            mutex.withLock {
                if (cacheFile.exists()) {
                    cacheFile.delete()
                }
            }
        }

    private fun readSessionsLocked(throwOnIoError: Boolean = false): List<DailyBriefChatSessionRecord> {
        val file = cacheFile
        if (!file.exists()) return emptyList()
        val raw =
            if (throwOnIoError) {
                file.readText(Charsets.UTF_8)
            } else {
                runCatching { file.readText(Charsets.UTF_8) }.getOrNull()
            }
        return DailyBriefChatCodec.decode(raw)
    }

    private fun writeSessionsLocked(sessions: List<DailyBriefChatSessionRecord>) {
        val target = cacheFile
        target.parentFile?.mkdirs()
        val temp = File(target.parentFile, "${target.name}.tmp")
        val encoded = DailyBriefChatCodec.encode(sessions)
        temp.writeText(encoded, Charsets.UTF_8)
        if (!temp.renameTo(target)) {
            target.writeText(encoded, Charsets.UTF_8)
            temp.delete()
        }
    }
}
