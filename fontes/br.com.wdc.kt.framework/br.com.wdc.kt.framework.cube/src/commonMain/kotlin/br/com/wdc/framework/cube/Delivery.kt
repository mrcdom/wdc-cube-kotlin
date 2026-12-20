package br.com.wdc.framework.cube

import kotlin.concurrent.atomics.AtomicLong
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlin.concurrent.atomics.incrementAndFetch

/**
 * A call that runs off the turn of the actions — a load from the server — and whose answer comes back in a turn of its
 * own, to the presenter that started it. Made by the presenter ([AbstractCubePresenter.delivery]), once, in a field,
 * and started as often as the screen needs: `purchasesLoad.start { app.fetchPurchases(page, size) }`.
 *
 * While the call runs, the screen keeps answering: the other actions, Back, another start. The answer is applied as
 * an action is — guarded, one at a time with the others ([CubeApplication.runAction]), the address republished — and
 * only when it is still wanted:
 *
 * - a start inside a navigation runs once the navigation is accepted ([CubeApplication.afterCommit]): a navigation
 *   that fails starts nothing;
 * - a later start, or [cancel], makes the earlier answers stale: only the last start's answer is applied (the page
 *   asked last, not the one that came last);
 * - once the presenter is released, no answer is applied.
 *
 * What the call needs of the screen is read when it is started, not inside the call: the call runs off the turn,
 * while the actions change the screen. What the answer reads of the screen is the screen as it is when it comes.
 *
 * The calls of one application run at most [CubeApplication.MAX_DELIVERIES_RUNNING] at a time; the others wait off
 * the turn. Where a call runs is the application's choice ([CubeApplication.startOffTurn]).
 */
@OptIn(ExperimentalAtomicApi::class)
class Delivery<T> internal constructor(
    private val owner: AbstractCubePresenter<*, *>,
    private val done: suspend (T) -> Unit,
    private val failed: suspend (Exception) -> Unit,
) {

    /** The token of the last start: a counter that only goes up, never brought back by a failed navigation. */
    private val lastStart = AtomicLong(0)

    /** Starts [call]; the answer of any earlier start is no longer applied. */
    fun start(call: suspend () -> T) {
        val token = lastStart.incrementAndFetch()
        owner.app.afterCommit {
            owner.app.deliver(call) { value, failure -> answer(token, value, failure) }
        }
    }

    /** No answer of the starts so far is applied. */
    fun cancel() {
        lastStart.incrementAndFetch()
    }

    /** Waits for a turn of the actions; applies the answer only if it is still wanted. */
    private suspend fun answer(token: Long, value: T?, failure: Exception?) = owner.app.runAction {
        if (token != lastStart.load() || !owner.app.isLive(owner)) return@runAction
        owner.guard {
            @Suppress("UNCHECKED_CAST")
            if (failure == null) done(value as T) else failed(failure)
        }
    }
}
