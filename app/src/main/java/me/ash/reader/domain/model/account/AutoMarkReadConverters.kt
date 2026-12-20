package me.ash.reader.domain.model.account

import androidx.room.TypeConverter
import me.ash.reader.infrastructure.preference.AutoMarkReadPreference

/**
 * Provide [TypeConverter] of [AutoMarkReadPreference] for [RoomDatabase].
 */
class AutoMarkReadConverters {

    @TypeConverter
    fun toAutoMarkRead(autoMarkRead: Long): AutoMarkReadPreference {
        return AutoMarkReadPreference.values.find { it.value == autoMarkRead } ?: AutoMarkReadPreference.default
    }

    @TypeConverter
    fun fromAutoMarkRead(autoMarkRead: AutoMarkReadPreference): Long {
        return autoMarkRead.value
    }
}
