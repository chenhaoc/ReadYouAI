package me.ash.reader.infrastructure.android

import android.content.Context
import com.google.gson.Gson
import com.google.gson.JsonParser
import com.google.gson.reflect.TypeToken
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton
import me.ash.reader.ui.page.home.assistant.DEFAULT_GLOBAL_AI_MAX_ARTICLES
import me.ash.reader.ui.page.home.assistant.GlobalAiCitedArticle
import me.ash.reader.ui.page.home.assistant.GlobalAiMessage
import me.ash.reader.ui.page.home.assistant.GlobalAiQuickPrompt
import me.ash.reader.ui.page.home.assistant.GlobalAiRetrievalMeta
import me.ash.reader.ui.page.home.assistant.GlobalAiScope
import me.ash.reader.ui.page.home.assistant.GlobalAiSession
import me.ash.reader.ui.page.home.assistant.normalizeGlobalAiMaxArticles

data class GlobalAiAssistantPrefs(
    val scope: GlobalAiScope = GlobalAiScope.TODAY,
    val selectedGroupId: String? = null,
    val webSearchEnabled: Boolean = false,
    val thinkingEnabled: Boolean = false,
    val maxContextArticles: Int = DEFAULT_GLOBAL_AI_MAX_ARTICLES,
    val autoExpandScope: Boolean = true,
    val autoDeepReadFollowUp: Boolean = true,
    val customQuickPrompts: List<GlobalAiQuickPrompt> = emptyList(),
)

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

    private val prefsFile: File
        get() = File(context.filesDir, PREFS_FILE_NAME)

    fun loadPrefs(): GlobalAiAssistantPrefs =
        synchronized(lock) {
            runCatching {
                val rawJson = readTextWithBackupFallback(prefsFile) ?: return@runCatching GlobalAiAssistantPrefs()
                val jsonObj = JsonParser.parseString(rawJson).takeIf { it.isJsonObject }?.asJsonObject
                val loaded =
                    gson.fromJson(rawJson, GlobalAiAssistantPrefs::class.java)
                        ?: GlobalAiAssistantPrefs()
                val hasAutoExpand = jsonObj?.has("autoExpandScope") == true
                val hasAutoDeepRead = jsonObj?.has("autoDeepReadFollowUp") == true
                val safeScope =
                    @Suppress("USELESS_ELVIS")
                    (loaded.scope ?: GlobalAiScope.TODAY)
                val safePrompts =
                    @Suppress("USELESS_ELVIS")
                    (loaded.customQuickPrompts ?: emptyList()).mapNotNull { item ->
                        if (item == null) return@mapNotNull null
                        val id = @Suppress("USELESS_ELVIS") (item.id ?: "")
                        val prompt = @Suppress("USELESS_ELVIS") (item.prompt ?: "")
                        if (id.isBlank() || prompt.isBlank()) null else item
                    }
                loaded.copy(
                    scope = safeScope,
                    maxContextArticles = normalizeGlobalAiMaxArticles(loaded.maxContextArticles),
                    autoExpandScope = if (hasAutoExpand) loaded.autoExpandScope else true,
                    autoDeepReadFollowUp = if (hasAutoDeepRead) loaded.autoDeepReadFollowUp else true,
                    customQuickPrompts = safePrompts,
                )
            }.getOrDefault(GlobalAiAssistantPrefs())
        }

    fun savePrefs(prefs: GlobalAiAssistantPrefs) {
        synchronized(lock) {
            writeTextAtomically(prefsFile, gson.toJson(prefs))
        }
    }

    fun loadSessions(accountId: Int): List<GlobalAiSession> =
        synchronized(lock) {
            loadAllInternal()
                .filter { it.accountId == accountId }
                .sortedByDescending { it.updatedAtMillis }
        }

    fun upsertSession(session: GlobalAiSession): List<GlobalAiSession> =
        synchronized(lock) {
            val compacted = compactSessionForStorage(session)
            val all = loadAllInternal()
            val others = all.filterNot { it.id == compacted.id }
            val forAccount =
                (listOf(compacted) + others.filter { it.accountId == compacted.accountId })
                    .sortedByDescending { it.updatedAtMillis }
                    .take(MAX_SESSIONS_PER_ACCOUNT)
            val otherAccounts = others.filter { it.accountId != compacted.accountId }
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
            val rawJson = readTextWithBackupFallback(file) ?: return@runCatching emptyList()
            val type = object : TypeToken<List<GlobalAiSession>>() {}.type
            val rawList = gson.fromJson<List<GlobalAiSession?>>(rawJson, type).orEmpty()
            rawList.mapNotNull { sanitizeSession(it) }
        }.getOrDefault(emptyList())

    private fun saveAllInternal(sessions: List<GlobalAiSession>) {
        writeTextAtomically(file, gson.toJson(sessions))
    }

    private fun compactSessionForStorage(session: GlobalAiSession): GlobalAiSession {
        val boundedMessages = session.messages.takeLast(MAX_MESSAGES_PER_SESSION)
        val lastAssistantIndex = boundedMessages.indexOfLast { !it.isUser }
        val compactedMessages =
            boundedMessages.mapIndexed { idx, msg ->
                val meta = msg.retrievalMeta
                if (meta != null && idx != lastAssistantIndex && meta.candidates.isNotEmpty()) {
                    msg.copy(retrievalMeta = meta.copy(candidates = emptyList()))
                } else {
                    msg
                }
            }
        return session.copy(messages = compactedMessages)
    }

    private fun sanitizeSession(session: GlobalAiSession?): GlobalAiSession? {
        if (session == null) return null
        val id = @Suppress("USELESS_ELVIS") (session.id ?: "").trim()
        if (id.isEmpty()) return null
        val safeTitle = @Suppress("USELESS_ELVIS") (session.title ?: "")
        val safeScope = @Suppress("USELESS_ELVIS") (session.scope ?: GlobalAiScope.TODAY)
        val rawMessages = @Suppress("USELESS_ELVIS") (session.messages ?: emptyList())
        val safeMessages =
            rawMessages.mapNotNull { msg ->
                if (msg == null) return@mapNotNull null
                val msgId = @Suppress("USELESS_ELVIS") (msg.id ?: "")
                val msgContent = @Suppress("USELESS_ELVIS") (msg.content ?: "")
                val rawCited = @Suppress("USELESS_ELVIS") (msg.citedArticles ?: emptyList())
                val safeCited = rawCited.mapNotNull(::sanitizeCitedArticle)
                val safeMeta = msg.retrievalMeta?.let(::sanitizeRetrievalMeta)
                msg.copy(
                    id = msgId.ifBlank { id },
                    content = msgContent,
                    citedArticles = safeCited,
                    retrievalMeta = safeMeta,
                )
            }
        return session.copy(
            id = id,
            title = safeTitle,
            scope = safeScope,
            messages = safeMessages,
        )
    }

    private fun sanitizeCitedArticle(cited: GlobalAiCitedArticle?): GlobalAiCitedArticle? {
        if (cited == null) return null
        val articleId = @Suppress("USELESS_ELVIS") (cited.articleId ?: "")
        if (articleId.isBlank()) return null
        return cited.copy(
            articleId = articleId,
            title = @Suppress("USELESS_ELVIS") (cited.title ?: ""),
            feedName = @Suppress("USELESS_ELVIS") (cited.feedName ?: ""),
        )
    }

    private fun sanitizeRetrievalMeta(meta: GlobalAiRetrievalMeta): GlobalAiRetrievalMeta {
        val rawCandidates = @Suppress("USELESS_ELVIS") (meta.candidates ?: emptyList())
        return meta.copy(
            dateRangeLabel = @Suppress("USELESS_ELVIS") (meta.dateRangeLabel ?: ""),
            scopeLabel = @Suppress("USELESS_ELVIS") (meta.scopeLabel ?: ""),
            candidates = rawCandidates.mapNotNull(::sanitizeCitedArticle),
        )
    }

    private fun readTextWithBackupFallback(target: File): String? {
        if (target.isFile) {
            val primary = runCatching { target.readText() }.getOrNull()
            if (!primary.isNullOrBlank()) return primary
        }
        val backup = File(target.parentFile, "${target.name}.bak")
        if (backup.isFile) {
            return runCatching { backup.readText() }.getOrNull()?.takeIf { it.isNotBlank() }
        }
        return null
    }

    private fun writeTextAtomically(target: File, content: String) {
        runCatching {
            val parent = target.parentFile
            parent?.mkdirs()
            val backup = File(parent, "${target.name}.bak")
            if (target.isFile && target.length() > 0L) {
                runCatching { target.copyTo(backup, overwrite = true) }
            }
            val tmp = File(parent, "${target.name}.tmp")
            tmp.writeText(content)
            if (!tmp.renameTo(target)) {
                target.writeText(content)
                tmp.delete()
            }
        }
    }

    companion object {
        private const val FILE_NAME = "global_ai_assistant_sessions.json"
        private const val PREFS_FILE_NAME = "global_ai_assistant_prefs.json"
        private const val MAX_SESSIONS_PER_ACCOUNT = 30
        private const val MAX_MESSAGES_PER_SESSION = 60
    }
}
