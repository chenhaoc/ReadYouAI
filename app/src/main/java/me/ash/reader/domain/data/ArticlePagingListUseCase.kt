package me.ash.reader.domain.data

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.paging.ItemSnapshotList
import androidx.paging.Pager
import androidx.paging.PagingConfig
import androidx.paging.PagingData
import androidx.paging.PagingDataEvent
import androidx.paging.PagingDataPresenter
import androidx.paging.cachedIn
import java.util.concurrent.atomic.AtomicLong
import javax.inject.Inject
import kotlin.text.trim
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import me.ash.reader.domain.model.article.ArticleFlowItem
import me.ash.reader.domain.model.article.mapPagingFlowItem
import me.ash.reader.domain.service.AccountService
import me.ash.reader.domain.service.RssService
import me.ash.reader.infrastructure.android.AndroidStringsHelper
import me.ash.reader.infrastructure.di.ApplicationScope
import me.ash.reader.infrastructure.di.IODispatcher
import me.ash.reader.infrastructure.preference.SettingsProvider

class ArticlePagingListUseCase
@Inject
constructor(
    private val rssService: RssService,
    private val androidStringsHelper: AndroidStringsHelper,
    @ApplicationScope private val applicationScope: CoroutineScope,
    @IODispatcher private val ioDispatcher: CoroutineDispatcher,
    private val settingsProvider: SettingsProvider,
    private val filterStateUseCase: FilterStateUseCase,
    private val accountService: AccountService,
) {
    private data class DateJumpRequest(
        val version: Long = 0L,
        val initialKey: Int? = null,
    )

    private val nextJumpVersion = AtomicLong(0L)
    private val jumpRequestFlow = MutableStateFlow(DateJumpRequest())
    private var lastAppliedJumpVersion = 0L

    private val mutablePagerFlow =
        MutableStateFlow<PagerData>(
            PagerData(filterState = filterStateUseCase.filterStateFlow.value)
        )
    val pagerFlow: StateFlow<PagerData> = mutablePagerFlow

    var itemSnapshotList by
        mutableStateOf(
            ItemSnapshotList<ArticleFlowItem>(
                placeholdersBefore = 0,
                placeholdersAfter = 0,
                items = emptyList(),
            )
        )
        private set

    val pagingDataPresenter =
        object : PagingDataPresenter<ArticleFlowItem>() {
            override suspend fun presentPagingDataEvent(event: PagingDataEvent<ArticleFlowItem>) {
                itemSnapshotList = snapshot()
            }
        }

    init {
        applicationScope.launch(ioDispatcher) {
            filterStateUseCase.filterStateFlow
                .combine(accountService.currentAccountIdFlow) { filterState, accountId ->
                    filterState
                }
                .combine(jumpRequestFlow) { filterState, jumpRequest ->
                    filterState to jumpRequest
                }
                .collect { (filterState, jumpRequest) ->
                    val searchContent = filterState.searchContent
                    val isNewJumpRequest = jumpRequest.version != lastAppliedJumpVersion
                    val initialKey = if (isNewJumpRequest) jumpRequest.initialKey else null
                    val dateJumpToken = if (isNewJumpRequest) jumpRequest.version else 0L
                    if (isNewJumpRequest) {
                        lastAppliedJumpVersion = jumpRequest.version
                    }

                    mutablePagerFlow.value =
                        PagerData(
                            pager =
                                Pager(
                                        config =
                                            PagingConfig(pageSize = 50, enablePlaceholders = false),
                                        initialKey = initialKey,
                                    ) {
                                        val source =
                                            if (filterState.onlyHighValue) {
                                                rssService
                                                    .get()
                                                    .pullHighValueArticles(
                                                        groupId = filterState.group?.id,
                                                        feedId = filterState.feed?.id,
                                                        isStarred = filterState.filter.isStarred(),
                                                        isUnread = filterState.filter.isUnread(),
                                                        searchContent = searchContent,
                                                    )
                                            } else if (!searchContent.isNullOrBlank()) {
                                                rssService
                                                    .get()
                                                    .searchArticles(
                                                        content = searchContent.trim(),
                                                        groupId = filterState.group?.id,
                                                        feedId = filterState.feed?.id,
                                                        isStarred = filterState.filter.isStarred(),
                                                        isUnread = filterState.filter.isUnread(),
                                                        sortAscending =
                                                            settingsProvider.settings
                                                                .flowSortUnreadArticles
                                                                .value,
                                                    )
                                            } else {
                                                rssService
                                                    .get()
                                                    .pullArticles(
                                                        groupId = filterState.group?.id,
                                                        feedId = filterState.feed?.id,
                                                        isStarred = filterState.filter.isStarred(),
                                                        isUnread = filterState.filter.isUnread(),
                                                        sortAscending =
                                                            settingsProvider.settings
                                                                .flowSortUnreadArticles
                                                                .value,
                                                    )
                                            }
                                        OffsetPreservingPagingSource(
                                            delegate = source,
                                            fallbackInitialKey = initialKey,
                                        )
                                    }
                                    .flow
                                    .map { it.mapPagingFlowItem(androidStringsHelper) }
                                    .cachedIn(applicationScope),
                            filterState = filterState,
                            dateJumpToken = dateJumpToken,
                        )
                }
        }
        applicationScope.launch {
            pagerFlow.collectLatest { (pager, _) ->
                pager.collectLatest { pagingDataPresenter.collectFrom(it) }
            }
        }
    }

    fun requestDateJump(initialKey: Int): Long {
        val version = nextJumpVersion.incrementAndGet()
        jumpRequestFlow.value = DateJumpRequest(version = version, initialKey = initialKey)
        return version
    }

    fun resetToTop(): Long {
        val version = nextJumpVersion.incrementAndGet()
        jumpRequestFlow.value = DateJumpRequest(version = version, initialKey = null)
        return version
    }
}

data class PagerData(
    val pager: Flow<PagingData<ArticleFlowItem>> = emptyFlow(),
    val filterState: FilterState = FilterState(),
    val dateJumpToken: Long = 0L,
)
