package me.ash.reader.domain.model.filter

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import java.util.Date
import java.util.UUID

@Entity(
    tableName = "filter_rule",
    indices = [Index(value = ["accountId"])],
)
data class FilterRule(
    @PrimaryKey
    val id: String = UUID.randomUUID().toString(),
    @ColumnInfo
    val accountId: Int,
    @ColumnInfo
    val name: String,
    @ColumnInfo
    val pattern: String,
    @ColumnInfo
    val isRegex: Boolean = false,
    @ColumnInfo
    val ignoreCase: Boolean = true,
    @ColumnInfo
    val targetField: Int = TARGET_TITLE,
    @ColumnInfo
    val scopeType: Int = SCOPE_GLOBAL,
    @ColumnInfo
    val scopeId: String? = null,
    @ColumnInfo
    val action: Int = ACTION_MARK_READ,
    @ColumnInfo
    val isEnabled: Boolean = true,
    @ColumnInfo
    val createdAt: Date = Date(),
) {
    companion object {
        const val TARGET_TITLE = 0
        const val TARGET_TITLE_AND_CONTENT = 1
        const val TARGET_AUTHOR = 2

        const val SCOPE_GLOBAL = 0
        const val SCOPE_GROUP = 1
        const val SCOPE_FEED = 2

        const val ACTION_MARK_READ = 0
        const val ACTION_HIDE = 1
        const val ACTION_HIGHLIGHT = 2
    }
}
