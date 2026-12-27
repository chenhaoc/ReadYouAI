package me.ash.reader.domain.data

import androidx.paging.PagingConfig
import androidx.paging.PagingSource
import androidx.paging.PagingState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class OffsetPreservingPagingSourceTest {

    private val defaultConfig = PagingConfig(pageSize = 50, enablePlaceholders = false)

    @Test
    fun getRefreshKeyUsesAbsoluteOffsetWhenPlaceholdersDisabled() {
        val state =
            PagingState(
                pages = listOf(page(start = 499, count = 150, prevKey = 499, nextKey = 649)),
                anchorPosition = 1,
                config = defaultConfig,
                leadingPlaceholderCount = 0,
            )

        assertEquals(425, resolveOffsetPreservingRefreshKey(state, fallbackInitialKey = 499))
    }

    @Test
    fun getRefreshKeyTracksAbsoluteOffsetAfterMultiplePrepends() {
        val state =
            PagingState(
                pages =
                    listOf(
                        page(start = 449, count = 50, prevKey = 449, nextKey = 499),
                        page(start = 499, count = 150, prevKey = 499, nextKey = 649),
                    ),
                anchorPosition = 51,
                config = defaultConfig,
                leadingPlaceholderCount = 0,
            )

        assertEquals(425, resolveOffsetPreservingRefreshKey(state, fallbackInitialKey = 499))
    }

    @Test
    fun getRefreshKeyUsesFirstLoadedPageStartWhenAnchorPositionIsNull() {
        val state =
            PagingState(
                pages = listOf(page(start = 499, count = 150, prevKey = 499, nextKey = 649)),
                anchorPosition = null,
                config = defaultConfig,
                leadingPlaceholderCount = 0,
            )

        assertEquals(424, resolveOffsetPreservingRefreshKey(state, fallbackInitialKey = 499))
    }

    @Test
    fun getRefreshKeyFallsBackToInitialKeyWhenPagesAreEmpty() {
        val state =
            PagingState<Int, Int>(
                pages = emptyList(),
                anchorPosition = null,
                config = defaultConfig,
                leadingPlaceholderCount = 0,
            )

        assertEquals(499, resolveOffsetPreservingRefreshKey(state, fallbackInitialKey = 499))
    }

    @Test
    fun getRefreshKeyReturnsZeroAfterScrollingBackToTop() {
        val state =
            PagingState(
                pages = listOf(page(start = 0, count = 150, prevKey = null, nextKey = 150)),
                anchorPosition = 5,
                config = defaultConfig,
                leadingPlaceholderCount = 0,
            )

        assertEquals(0, resolveOffsetPreservingRefreshKey(state, fallbackInitialKey = 499))
    }

    @Test
    fun getRefreshKeyRespectsLeadingPlaceholdersWhenEnabled() {
        val state =
            PagingState(
                pages = listOf(page(start = 499, count = 150, prevKey = 499, nextKey = 649)),
                anchorPosition = 500,
                config = PagingConfig(pageSize = 50, enablePlaceholders = true),
                leadingPlaceholderCount = 499,
            )

        assertEquals(425, resolveOffsetPreservingRefreshKey(state, fallbackInitialKey = 499))
    }

    @Test
    fun getRefreshKeyFallsBackToPrevKeyWhenItemsBeforeIsUndefined() {
        val state =
            PagingState(
                pages =
                    listOf(
                        PagingSource.LoadResult.Page(
                            data = List(150) { 499 + it },
                            prevKey = 499,
                            nextKey = 649,
                        )
                    ),
                anchorPosition = 1,
                config = defaultConfig,
                leadingPlaceholderCount = 0,
            )

        assertEquals(425, resolveOffsetPreservingRefreshKey(state, fallbackInitialKey = 499))
    }

    @Test
    fun invalidationPropagatesBidirectionallyWithoutRecursion() {
        val delegateA = FakePagingSource()
        val wrapperA = OffsetPreservingPagingSource(delegateA, fallbackInitialKey = 100)
        delegateA.invalidate()
        assertTrue(delegateA.invalid)
        assertTrue(wrapperA.invalid)

        val delegateB = FakePagingSource()
        val wrapperB = OffsetPreservingPagingSource(delegateB, fallbackInitialKey = 100)
        wrapperB.invalidate()
        assertTrue(wrapperB.invalid)
        assertTrue(delegateB.invalid)
    }

    private fun page(
        start: Int,
        count: Int,
        prevKey: Int?,
        nextKey: Int?,
    ): PagingSource.LoadResult.Page<Int, Int> =
        PagingSource.LoadResult.Page(
            data = List(count) { start + it },
            prevKey = prevKey,
            nextKey = nextKey,
            itemsBefore = start,
            itemsAfter = 0,
        )

    private class FakePagingSource : PagingSource<Int, Int>() {
        override fun getRefreshKey(state: PagingState<Int, Int>): Int? = null

        override suspend fun load(params: LoadParams<Int>): LoadResult<Int, Int> =
            LoadResult.Page(data = emptyList(), prevKey = null, nextKey = null)
    }
}
