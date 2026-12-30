package com.inboxiq.app.ui

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.onEach

/**
 * Wraps the inbox's database flow so a failed read becomes a visible "couldn't load" state instead of an exception that
 * escapes `stateIn` and crashes the app (unresponsive-tap audit 2026-12-29, row #27). Pure, so it is unit-tested.
 */
object InboxLoad {
    /** [onLoaded] on every emission, [onFailed] once when [source] throws; the flow then ends quietly (Retry re-subscribes). */
    fun <T> guarded(source: Flow<T>, onFailed: (Throwable) -> Unit, onLoaded: () -> Unit): Flow<T> =
        source.onEach { onLoaded() }.catch { e -> onFailed(e) }
}
