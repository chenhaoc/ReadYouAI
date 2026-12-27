package me.ash.reader.infrastructure.preference

import android.content.Context
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import java.util.Locale
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import me.ash.reader.domain.model.group.GroupWithFeed
import me.ash.reader.ui.ext.DataStoreKey
import me.ash.reader.ui.ext.dataStore

const val DAILY_BRIEF_IMPOSSIBLE_SOURCE_ID = "__daily_brief_no_match__"

private val dailyBriefSourceFilterJson = Json { ignoreUnknownKeys = true }

@Serializable
private data class StoredDailyBriefSourceFilter(
    val mode: Int = DailyBriefSourceFilterMode.All.value,
    val groupIds: List<String> = emptyList(),
    val feedIds: List<String> = emptyList(),
)

sealed interface ResolvedDailyBriefFeedFilter {
    data object All : ResolvedDailyBriefFeedFilter
    data object Empty : ResolvedDailyBriefFeedFilter
    data class IncludeFeeds(val feedIds: List<String>) : ResolvedDailyBriefFeedFilter
    data class ExcludeFeeds(val feedIds: List<String>) : ResolvedDailyBriefFeedFilter
}

enum class DailyBriefSourceFilterMode(val value: Int) {
    All(0),
    Include(1),
    Exclude(2);

    companion object {
        fun fromValue(value: Int): DailyBriefSourceFilterMode =
            entries.firstOrNull { it.value == value } ?: All

        @Suppress("UNCHECKED_CAST")
        fun fromPreferences(preferences: Preferences): DailyBriefSourceFilterMode {
            val key =
                DataStoreKey.keys[DataStoreKey.dailyBriefSourceFilterMode]?.key
                    as? Preferences.Key<Int>
                    ?: return All
            return fromValue(preferences[key] ?: All.value)
        }
    }
}

data class DailyBriefSourceFilter(
    val mode: DailyBriefSourceFilterMode = DailyBriefSourceFilterMode.All,
    val groupIds: Set<String> = emptySet(),
    val feedIds: Set<String> = emptySet(),
) {
    val isActive: Boolean
        get() =
            mode != DailyBriefSourceFilterMode.All &&
                (groupIds.isNotEmpty() || feedIds.isNotEmpty())

    fun signature(): String {
        if (!isActive) return ""
        val groups = groupIds.sorted().joinToString(",")
        val feeds = feedIds.sorted().joinToString(",")
        return "m=${mode.value}|g=$groups|f=$feeds"
    }

    fun scopedToAccount(
        accountGroupIds: Set<String>,
        accountFeedIds: Set<String>,
    ): DailyBriefSourceFilter =
        copy(
            groupIds = groupIds.intersect(accountGroupIds),
            feedIds = feedIds.intersect(accountFeedIds),
        )

    fun sqlGroupIds(): List<String> =
        groupIds.sorted().ifEmpty { listOf(DAILY_BRIEF_IMPOSSIBLE_SOURCE_ID) }

    fun sqlFeedIds(): List<String> =
        feedIds.sorted().ifEmpty { listOf(DAILY_BRIEF_IMPOSSIBLE_SOURCE_ID) }
}

val Settings.dailyBriefSourceFilter: DailyBriefSourceFilter
    get() =
        DailyBriefSourceFilter(
            mode = dailyBriefSourceFilterMode,
            groupIds = decodeDailyBriefSourceIdSet(dailyBriefSourceGroupIds),
            feedIds = decodeDailyBriefSourceIdSet(dailyBriefSourceFeedIds),
        )

fun decodeDailyBriefSourceFiltersByAccount(rawJson: String): Map<Int, DailyBriefSourceFilter> {
    if (rawJson.isBlank()) return emptyMap()
    val decoded =
        runCatching {
            dailyBriefSourceFilterJson.decodeFromString<Map<String, StoredDailyBriefSourceFilter>>(
                rawJson
            )
        }.getOrNull() ?: return emptyMap()
    val result = linkedMapOf<Int, DailyBriefSourceFilter>()
    decoded.forEach { (key, stored) ->
        val accountId = key.toIntOrNull() ?: return@forEach
        result[accountId] =
            DailyBriefSourceFilter(
                mode = DailyBriefSourceFilterMode.fromValue(stored.mode),
                groupIds = stored.groupIds.map(String::trim).filter(String::isNotEmpty).toSet(),
                feedIds = stored.feedIds.map(String::trim).filter(String::isNotEmpty).toSet(),
            )
    }
    return result
}

fun encodeDailyBriefSourceFiltersByAccount(
    filtersByAccount: Map<Int, DailyBriefSourceFilter>,
): String {
    if (filtersByAccount.isEmpty()) return ""
    val normalized = linkedMapOf<String, StoredDailyBriefSourceFilter>()
    filtersByAccount.toSortedMap().forEach { (accountId, filter) ->
        normalized[accountId.toString()] =
            StoredDailyBriefSourceFilter(
                mode = filter.mode.value,
                groupIds = filter.groupIds.sorted(),
                feedIds = filter.feedIds.sorted(),
            )
    }
    return dailyBriefSourceFilterJson.encodeToString(normalized)
}

fun Settings.dailyBriefSourceFilterForAccount(accountId: Int?): DailyBriefSourceFilter {
    if (accountId != null) {
        val byAccount = decodeDailyBriefSourceFiltersByAccount(dailyBriefSourceFiltersByAccount)
        byAccount[accountId]?.let { return it }
    }
    return dailyBriefSourceFilter
}

fun resolveEffectiveDailyBriefFeedFilter(
    filter: DailyBriefSourceFilter,
    groupsWithFeeds: List<GroupWithFeed>,
): ResolvedDailyBriefFeedFilter {
    if (!filter.isActive) return ResolvedDailyBriefFeedFilter.All
    val allFeedIds = linkedSetOf<String>()
    val matchedFeedIds = linkedSetOf<String>()
    groupsWithFeeds.forEach { gwf ->
        val groupSelected = gwf.group.id in filter.groupIds
        gwf.feeds.forEach { feed ->
            allFeedIds += feed.id
            if (groupSelected || feed.id in filter.feedIds) {
                matchedFeedIds += feed.id
            }
        }
    }
    if (allFeedIds.isEmpty()) {
        return if (filter.mode == DailyBriefSourceFilterMode.Include) {
            ResolvedDailyBriefFeedFilter.Empty
        } else {
            ResolvedDailyBriefFeedFilter.All
        }
    }
    val includedFeedIds =
        when (filter.mode) {
            DailyBriefSourceFilterMode.Include -> matchedFeedIds
            DailyBriefSourceFilterMode.Exclude -> allFeedIds - matchedFeedIds
            DailyBriefSourceFilterMode.All -> return ResolvedDailyBriefFeedFilter.All
        }
    if (includedFeedIds.isEmpty()) return ResolvedDailyBriefFeedFilter.Empty
    val excludedFeedIds = allFeedIds - includedFeedIds
    if (excludedFeedIds.isEmpty()) return ResolvedDailyBriefFeedFilter.All
    return if (includedFeedIds.size <= excludedFeedIds.size) {
        ResolvedDailyBriefFeedFilter.IncludeFeeds(includedFeedIds.sorted())
    } else {
        ResolvedDailyBriefFeedFilter.ExcludeFeeds(excludedFeedIds.sorted())
    }
}

fun decodeDailyBriefSourceIdSet(raw: String): Set<String> =
    raw.split('\n')
        .map(String::trim)
        .filter(String::isNotEmpty)
        .toSet()

fun encodeDailyBriefSourceIdSet(ids: Set<String>): String =
    ids.sorted().joinToString(separator = "\n")

fun mergeAccountDailyBriefSourceIds(
    storedAllIds: Set<String>,
    accountAllIds: Set<String>,
    updatedAccountSelectedIds: Set<String>,
): Set<String> = (storedAllIds - accountAllIds) + updatedAccountSelectedIds

fun toggleDailyBriefSourceGroup(
    selectedGroupIds: Set<String>,
    selectedFeedIds: Set<String>,
    groupId: String,
    groupFeedIds: List<String>,
): Pair<Set<String>, Set<String>> {
    val childSet = groupFeedIds.toSet()
    val isFullySelected =
        groupId in selectedGroupIds ||
            (groupFeedIds.isNotEmpty() && groupFeedIds.all { it in selectedFeedIds })
    return if (isFullySelected) {
        (selectedGroupIds - groupId) to (selectedFeedIds - childSet)
    } else {
        (selectedGroupIds + groupId) to (selectedFeedIds - childSet)
    }
}

fun toggleDailyBriefSourceFeed(
    selectedGroupIds: Set<String>,
    selectedFeedIds: Set<String>,
    groupId: String,
    feedId: String,
    groupFeedIds: List<String>,
): Pair<Set<String>, Set<String>> =
    when {
        groupId in selectedGroupIds -> {
            (selectedGroupIds - groupId) to (selectedFeedIds + (groupFeedIds.toSet() - feedId))
        }
        feedId in selectedFeedIds -> {
            selectedGroupIds to (selectedFeedIds - feedId)
        }
        else -> {
            selectedGroupIds to (selectedFeedIds + feedId)
        }
    }

fun isDailyBriefFeedSelected(
    selectedGroupIds: Set<String>,
    selectedFeedIds: Set<String>,
    groupId: String,
    feedId: String,
): Boolean = groupId in selectedGroupIds || feedId in selectedFeedIds

fun countDailyBriefSelectedFeedsInGroup(
    selectedGroupIds: Set<String>,
    selectedFeedIds: Set<String>,
    groupId: String,
    groupFeedIds: List<String>,
): Int =
    if (groupId in selectedGroupIds) {
        groupFeedIds.size
    } else {
        groupFeedIds.count { it in selectedFeedIds }
    }

fun formatDailyBriefSourceFilterBadgeText(
    filter: DailyBriefSourceFilter,
    locale: Locale = Locale.getDefault(),
): String? {
    if (!filter.isActive) return null
    val g = filter.groupIds.size
    val f = filter.feedIds.size
    val isChinese = locale.language.startsWith("zh", ignoreCase = true)
    return if (isChinese) {
        val prefix =
            when (filter.mode) {
                DailyBriefSourceFilterMode.Include -> "仅"
                DailyBriefSourceFilterMode.Exclude -> "排除"
                DailyBriefSourceFilterMode.All -> return null
            }
        when {
            g > 0 && f > 0 -> "$prefix $g 组 $f 源"
            g > 0 -> "$prefix $g 分组"
            else -> "$prefix $f 源"
        }
    } else {
        val prefix =
            when (filter.mode) {
                DailyBriefSourceFilterMode.Include -> "Only"
                DailyBriefSourceFilterMode.Exclude -> "Excl."
                DailyBriefSourceFilterMode.All -> return null
            }
        when {
            g > 0 && f > 0 -> "$prefix ${g}g ${f}f"
            g > 0 -> "$prefix $g grp"
            else -> "$prefix $f src"
        }
    }
}

@Suppress("UNCHECKED_CAST")
suspend fun saveDailyBriefSourceFilter(
    context: Context,
    accountId: Int? = null,
    mode: DailyBriefSourceFilterMode,
    groupIds: Set<String>,
    feedIds: Set<String>,
) {
    val byAccountKey =
        DataStoreKey.keys[DataStoreKey.dailyBriefSourceFiltersByAccount]?.key
            as? Preferences.Key<String>
    val modeKey =
        DataStoreKey.keys[DataStoreKey.dailyBriefSourceFilterMode]?.key as? Preferences.Key<Int>
    val groupKey =
        DataStoreKey.keys[DataStoreKey.dailyBriefSourceGroupIds]?.key as? Preferences.Key<String>
    val feedKey =
        DataStoreKey.keys[DataStoreKey.dailyBriefSourceFeedIds]?.key as? Preferences.Key<String>
    context.dataStore.edit { preferences ->
        if (accountId != null && byAccountKey != null) {
            val currentMap =
                decodeDailyBriefSourceFiltersByAccount(preferences[byAccountKey].orEmpty())
                    .toMutableMap()
            currentMap[accountId] =
                DailyBriefSourceFilter(
                    mode = mode,
                    groupIds = groupIds,
                    feedIds = feedIds,
                )
            preferences[byAccountKey] = encodeDailyBriefSourceFiltersByAccount(currentMap)
        } else {
            modeKey?.let { preferences[it] = mode.value }
            groupKey?.let { preferences[it] = encodeDailyBriefSourceIdSet(groupIds) }
            feedKey?.let { preferences[it] = encodeDailyBriefSourceIdSet(feedIds) }
        }
    }
}
