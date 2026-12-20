package me.ash.reader.infrastructure.android

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@Serializable
data class MediaPlaybackProgressEntry(
    val positionMs: Long,
    val durationMs: Long,
    val updatedAtMillis: Long,
)

fun mediaProgressKey(articleId: String?, mediaUrl: String): String =
    "${articleId.orEmpty().trim()}|${mediaUrl.trim()}"

class MediaPlaybackProgressCache(
    private val maxEntries: Int = DEFAULT_MAX_ENTRIES,
) {
    private val entries = LinkedHashMap<String, MediaPlaybackProgressEntry>()

    fun load(initial: Map<String, MediaPlaybackProgressEntry>) {
        entries.clear()
        entries.putAll(initial)
        trimToMaxEntries()
    }

    fun snapshot(): Map<String, MediaPlaybackProgressEntry> = LinkedHashMap(entries)

    fun getEntry(articleId: String?, mediaUrl: String): MediaPlaybackProgressEntry? {
        if (mediaUrl.isBlank()) return null
        return entries[mediaProgressKey(articleId, mediaUrl)]
    }

    fun getPositionMs(articleId: String?, mediaUrl: String): Long =
        getEntry(articleId, mediaUrl)?.positionMs?.coerceAtLeast(0L) ?: 0L

    fun record(
        articleId: String?,
        mediaUrl: String,
        positionMs: Long,
        durationMs: Long,
        nowMillis: Long = System.currentTimeMillis(),
    ): Boolean {
        if (mediaUrl.isBlank()) return false
        val key = mediaProgressKey(articleId, mediaUrl)
        val safePositionMs = positionMs.coerceAtLeast(0L)
        val safeDurationMs = durationMs.coerceAtLeast(0L)

        if (isNearCompletion(safePositionMs, safeDurationMs)) {
            return entries.remove(key) != null
        }
        if (safePositionMs < MIN_RESUME_POSITION_MS) {
            return false
        }

        entries[key] =
            MediaPlaybackProgressEntry(
                positionMs = safePositionMs,
                durationMs = safeDurationMs,
                updatedAtMillis = nowMillis,
            )
        trimToMaxEntries()
        return true
    }

    fun clear(articleId: String?, mediaUrl: String): Boolean {
        if (mediaUrl.isBlank()) return false
        return entries.remove(mediaProgressKey(articleId, mediaUrl)) != null
    }

    private fun trimToMaxEntries() {
        if (entries.size <= maxEntries) return
        val keysToRemove =
            entries.entries
                .sortedBy { it.value.updatedAtMillis }
                .take(entries.size - maxEntries)
                .map { it.key }
        keysToRemove.forEach(entries::remove)
    }

    companion object {
        const val DEFAULT_MAX_ENTRIES = 200
        const val MIN_RESUME_POSITION_MS = 3_000L
        const val COMPLETION_MIN_DURATION_MS = 20_000L
        const val COMPLETION_TAIL_THRESHOLD_MS = 10_000L
        const val COMPLETION_RATIO_THRESHOLD = 0.95f

        private fun isNearCompletion(positionMs: Long, durationMs: Long): Boolean {
            if (durationMs <= COMPLETION_MIN_DURATION_MS) return false
            return positionMs >= durationMs - COMPLETION_TAIL_THRESHOLD_MS ||
                positionMs.toFloat() / durationMs.toFloat() >= COMPLETION_RATIO_THRESHOLD
        }
    }
}

@Singleton
class MediaPlaybackProgressStore
@Inject
constructor(
    @ApplicationContext context: Context,
) {
    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val json = Json { ignoreUnknownKeys = true }
    private val lock = Any()
    private val cache = MediaPlaybackProgressCache()

    init {
        val raw = prefs.getString(KEY_PROGRESS_MAP, null)
        if (!raw.isNullOrBlank()) {
            val loaded =
                runCatching {
                    json.decodeFromString<Map<String, MediaPlaybackProgressEntry>>(raw)
                }.getOrDefault(emptyMap())
            cache.load(loaded)
        }
    }

    fun getEntry(articleId: String?, mediaUrl: String): MediaPlaybackProgressEntry? =
        synchronized(lock) { cache.getEntry(articleId, mediaUrl) }

    fun getPositionMs(articleId: String?, mediaUrl: String): Long =
        synchronized(lock) { cache.getPositionMs(articleId, mediaUrl) }

    fun record(
        articleId: String?,
        mediaUrl: String,
        positionMs: Long,
        durationMs: Long,
        nowMillis: Long = System.currentTimeMillis(),
    ) {
        val serialized =
            synchronized(lock) {
                val changed = cache.record(articleId, mediaUrl, positionMs, durationMs, nowMillis)
                if (!changed) return
                json.encodeToString(cache.snapshot())
            }
        prefs.edit().putString(KEY_PROGRESS_MAP, serialized).apply()
    }

    fun clear(articleId: String?, mediaUrl: String) {
        val serialized =
            synchronized(lock) {
                val changed = cache.clear(articleId, mediaUrl)
                if (!changed) return
                json.encodeToString(cache.snapshot())
            }
        prefs.edit().putString(KEY_PROGRESS_MAP, serialized).apply()
    }

    fun getVideoPlaybackSpeed(): Float =
        prefs.getFloat(KEY_VIDEO_PLAYBACK_SPEED, DEFAULT_SPEED).coerceIn(MIN_SPEED, MAX_SPEED)

    fun setVideoPlaybackSpeed(speed: Float) {
        val clamped = speed.coerceIn(MIN_SPEED, MAX_SPEED)
        prefs.edit().putFloat(KEY_VIDEO_PLAYBACK_SPEED, clamped).apply()
    }

    companion object {
        private const val PREFS_NAME = "media_playback_state"
        private const val KEY_PROGRESS_MAP = "progress_map"
        private const val KEY_VIDEO_PLAYBACK_SPEED = "video_playback_speed"
        private const val DEFAULT_SPEED = 1.0f
        private const val MIN_SPEED = 0.5f
        private const val MAX_SPEED = 3.0f
    }
}
