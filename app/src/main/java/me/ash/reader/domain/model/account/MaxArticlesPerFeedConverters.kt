package me.ash.reader.domain.model.account

import androidx.room.TypeConverter
import me.ash.reader.infrastructure.preference.MaxArticlesPerFeedPreference

/**
 * Provide [TypeConverter] of [MaxArticlesPerFeedPreference] for [RoomDatabase].
 */
class MaxArticlesPerFeedConverters {

    @TypeConverter
    fun toMaxArticlesPerFeed(maxArticlesPerFeed: Int): MaxArticlesPerFeedPreference {
        return MaxArticlesPerFeedPreference.values.find { it.value == maxArticlesPerFeed }
            ?: MaxArticlesPerFeedPreference.default
    }

    @TypeConverter
    fun fromMaxArticlesPerFeed(maxArticlesPerFeed: MaxArticlesPerFeedPreference): Int {
        return maxArticlesPerFeed.value
    }
}
