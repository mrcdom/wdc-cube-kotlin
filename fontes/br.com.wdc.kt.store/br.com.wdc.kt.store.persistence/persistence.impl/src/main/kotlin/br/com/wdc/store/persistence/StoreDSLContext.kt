package br.com.wdc.store.persistence

import br.com.wdc.framework.commons.util.AtomicRef
import kotlinx.coroutines.asContextElement
import kotlinx.coroutines.runBlocking
import org.jooq.DSLContext

/**
 * Holder of the Store application's [DSLContext] (jOOQ).
 *
 * It belongs to the application — not to the framework — so that several applications in the same backend can
 * point to different databases without clashing in a global holder. `framework-jooq` receives this context by
 * injection (`JsonQueryBuilder.setDSLContextSupplier`).
 */
object StoreDSLContext {
    val BEAN = AtomicRef<DSLContext>()

    /** The context [over] gives its work, on the thread its coroutine runs; none elsewhere. */
    private val OVER = ThreadLocal<DSLContext?>()

    /**
     * The context the repositories write with: the one [over] gives, inside its work, and otherwise the module's
     * ([BEAN]).
     */
    fun current(): DSLContext = OVER.get() ?: BEAN.get()

    /**
     * Runs [work], blocking, with the repositories writing through [dsl]. The context is the work's own (a
     * thread-local carried by its coroutine): a call on another thread meanwhile, such as a sign-out of a released
     * application, still goes through [BEAN].
     */
    internal fun <T> over(dsl: DSLContext, work: suspend () -> T): T = runBlocking(OVER.asContextElement(dsl)) { work() }
}
