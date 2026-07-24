package me.ash.reader.ui.ext

import androidx.compose.runtime.Composable
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlin.coroutines.CoroutineContext

/**
 * Collects a StateFlow with lifecycle awareness so DB/WorkManager-backed flows stop
 * observing while the host is backgrounded, instead of continuing to collect (and drain
 * battery) via the plain collectAsState alias used previously.
 */
@Composable
fun <T> StateFlow<T>.collectAsStateValue(): T = collectAsStateWithLifecycle().value

@Composable
fun <T : R, R> Flow<T>.collectAsStateValue(initial: R): R =
    collectAsStateWithLifecycle(initial).value

/**
 * Source-compatible overloads that accept (and ignore) a [CoroutineContext]. Previous callers
 * could pass Dispatchers.Default to force collection off the main thread; with
 * collectAsStateWithLifecycle collection is driven by the composition lifecycle and the
 * context is no longer meaningful, so it is deliberately ignored.
 */
@Composable
fun <T> StateFlow<T>.collectAsStateValue(
    @Suppress("UNUSED_PARAMETER") context: CoroutineContext,
): T = collectAsStateWithLifecycle().value

@Composable
fun <T : R, R> Flow<T>.collectAsStateValue(
    initial: R,
    @Suppress("UNUSED_PARAMETER") context: CoroutineContext,
): R = collectAsStateWithLifecycle(initial).value
