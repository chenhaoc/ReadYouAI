package me.ash.reader.infrastructure.android

import android.content.Context
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton
import me.ash.reader.ui.page.home.assistant.GlobalAiSession

@Singleton
class GlobalAiAssistantStore
@Inject
constructor(
    @ApplicationContext private val context: Context,
) {
    private val gson = Gson()
    private val lock = Any()
    private val file: File
        get() = File(context.filesDir, FILE_NAME)

    fun loadSessions(accountId: Int): List<GlobalAiSession> =
        synchronized(lock) {
            loadAllInternal()
                .filter { it.accountId == accountId }
                .sortedByDescending { it.updatedAtMillis }
        }

    fun upsertSession(session: GlobalAiSession): List<GlobalAiSession> =
        synchronized(lock) {
            val all = loadAllInternal()
            val others = all.filterNot { it.id == session.id }
            val forAccount =
                (listOf(session) + others.filter { it.accountId == session.accountId })
                    .sortedByDescending { it.updatedAtMillis }
                    .take(MAX_SESSIONS_PER_ACCOUNT)
            val otherAccounts = others.filter { it.accountId != session.accountId }
            saveAllInternal(forAccount + otherAccounts)
            forAccount
        }

    fun deleteSession(accountId: Int, sessionId: String): List<GlobalAiSession> =
        synchronized(lock) {
            val updatedAll = loadAllInternal().filterNot { it.id == sessionId }
            saveAllInternal(updatedAll)
            updatedAll
                .filter { it.accountId == accountId }
                .sortedByDescending { it.updatedAtMillis }
        }

    private fun loadAllInternal(): List<GlobalAiSession> =
        runCatching {
            val target = file
            if (!target.isFile) return@runCatching emptyList()
            val type = object : TypeToken<List<GlobalAiSession>>() {}.type
            gson.fromJson<List<GlobalAiSession>>(target.readText(), type).orEmpty()
        }.getOrDefault(emptyList())

    private fun saveAllInternal(sessions: List<GlobalAiSession>) {
        runCatching {
            file.parentFile?.mkdirs()
            file.writeText(gson.toJson(sessions))
        }
    }

    companion object {
        private const val FILE_NAME = "global_ai_assistant_sessions.json"
        private const val MAX_SESSIONS_PER_ACCOUNT = 30
    }
}
