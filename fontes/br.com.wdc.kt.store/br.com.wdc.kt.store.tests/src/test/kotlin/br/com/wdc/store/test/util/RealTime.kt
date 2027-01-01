package br.com.wdc.store.test.util

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout

/**
 * Runs [block], a wait for what runs off the test's own coroutine (the application's scope, another thread), for
 * [timeoutMs] at most, in the time of the clock: under `runTest` a `delay` and a `withTimeout` count virtual time, which
 * passes at once while the test has nothing else to run.
 */
suspend fun <T> inRealTime(timeoutMs: Long = 5_000, block: suspend CoroutineScope.() -> T): T =
    withContext(Dispatchers.Default) { withTimeout(timeoutMs, block) }
