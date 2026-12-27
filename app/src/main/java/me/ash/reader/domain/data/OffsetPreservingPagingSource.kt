package me.ash.reader.domain.data

import androidx.paging.PagingSource
import androidx.paging.PagingState

internal class OffsetPreservingPagingSource<Value : Any>(
    private val delegate: PagingSource<Int, Value>,
    private val fallbackInitialKey: Int? = null,
) : PagingSource<Int, Value>() {

    private val onDelegateInvalidated: () -> Unit = {
        if (!invalid) {
            invalidate()
        }
    }

    init {
        delegate.registerInvalidatedCallback(onDelegateInvalidated)
        registerInvalidatedCallback {
            delegate.unregisterInvalidatedCallback(onDelegateInvalidated)
            if (!delegate.invalid) {
                delegate.invalidate()
            }
        }
    }

    override val jumpingSupported: Boolean
        get() = delegate.jumpingSupported

    override val keyReuseSupported: Boolean
        get() = delegate.keyReuseSupported

    override suspend fun load(params: LoadParams<Int>): LoadResult<Int, Value> =
        delegate.load(params)

    override fun getRefreshKey(state: PagingState<Int, Value>): Int? =
        resolveOffsetPreservingRefreshKey(
            state = state,
            fallbackInitialKey = fallbackInitialKey,
        )
}

internal fun <Value : Any> resolveOffsetPreservingRefreshKey(
    state: PagingState<Int, Value>,
    fallbackInitialKey: Int? = null,
): Int? {
    val nonEmptyPages = state.pages.filter { it.data.isNotEmpty() }
    if (nonEmptyPages.isEmpty()) {
        return fallbackInitialKey?.coerceAtLeast(0)
    }

    val halfInitialLoad = state.config.initialLoadSize / 2
    val anchorPosition =
        state.anchorPosition
            ?: return maxOf(0, nonEmptyPages.first().startOffsetOrZero() - halfInitialLoad)

    val leadingPlaceholderCount =
        if (state.config.enablePlaceholders) {
            state.pages
                .first()
                .itemsBefore
                .takeIf { it != PagingSource.LoadResult.Page.COUNT_UNDEFINED }
                ?.coerceAtLeast(0) ?: 0
        } else {
            0
        }
    var remaining = (anchorPosition - leadingPlaceholderCount).coerceAtLeast(0)
    for (page in nonEmptyPages) {
        if (remaining < page.data.size) {
            return maxOf(0, page.startOffsetOrZero() + remaining - halfInitialLoad)
        }
        remaining -= page.data.size
    }

    val lastPage = nonEmptyPages.last()
    val lastAbsoluteOffset = lastPage.startOffsetOrZero() + (lastPage.data.size - 1).coerceAtLeast(0)
    return maxOf(0, lastAbsoluteOffset - halfInitialLoad)
}

private fun <Value : Any> PagingSource.LoadResult.Page<Int, Value>.startOffsetOrZero(): Int =
    when {
        itemsBefore != PagingSource.LoadResult.Page.COUNT_UNDEFINED -> itemsBefore.coerceAtLeast(0)
        prevKey != null -> prevKey!!.coerceAtLeast(0)
        else -> 0
    }
