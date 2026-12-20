package me.ash.reader.domain.model.feed

import androidx.room.*
import me.ash.reader.domain.model.group.Group

/**
 * TODO: Add class description
 */
@Entity(
    tableName = "feed",
    foreignKeys = [ForeignKey(
        entity = Group::class,
        parentColumns = ["id"],
        childColumns = ["groupId"],
        onDelete = ForeignKey.CASCADE,
        onUpdate = ForeignKey.CASCADE,
    )],
)
data class Feed(
    @PrimaryKey
    val id: String,
    @ColumnInfo
    val name: String,
    @ColumnInfo
    val icon: String? = null,
    @ColumnInfo
    val url: String,
    @ColumnInfo(index = true)
    var groupId: String,
    @ColumnInfo(index = true)
    val accountId: Int,
    @ColumnInfo
    val isNotification: Boolean = false,
    @ColumnInfo
    val isFullContent: Boolean = false,
    @ColumnInfo(defaultValue = "0")
    val isBrowser: Boolean = false,
    @ColumnInfo(defaultValue = "0")
    val isTranslationEnabled: Boolean = false,
    @ColumnInfo(defaultValue = "0")
    val isAutoTranslate: Boolean = false,
    @ColumnInfo(defaultValue = "0")
    val isAutoSummary: Boolean = false,
    @ColumnInfo
    val keepArchivedOverrideMillis: Long? = null,
    @ColumnInfo
    val autoMarkReadOverrideMillis: Long? = null,
    @ColumnInfo
    val maxArticlesPerFeedOverride: Int? = null,
    @Ignore val important: Int = 0
) {
    constructor(
        id: String,
        name: String,
        icon: String?,
        url: String,
        groupId: String,
        accountId: Int,
        isNotification: Boolean,
        isFullContent: Boolean,
        isBrowser: Boolean,
        isTranslationEnabled: Boolean,
        isAutoTranslate: Boolean,
        isAutoSummary: Boolean = false,
        keepArchivedOverrideMillis: Long? = null,
        autoMarkReadOverrideMillis: Long? = null,
        maxArticlesPerFeedOverride: Int? = null,
    ) : this(
        id = id,
        name = name,
        icon = icon,
        url = url,
        groupId = groupId,
        accountId = accountId,
        isNotification = isNotification,
        isFullContent = isFullContent,
        isBrowser = isBrowser,
        isTranslationEnabled = isTranslationEnabled,
        isAutoTranslate = isAutoTranslate,
        isAutoSummary = isAutoSummary,
        keepArchivedOverrideMillis = keepArchivedOverrideMillis,
        autoMarkReadOverrideMillis = autoMarkReadOverrideMillis,
        maxArticlesPerFeedOverride = maxArticlesPerFeedOverride,
        important = 0
    )
}
