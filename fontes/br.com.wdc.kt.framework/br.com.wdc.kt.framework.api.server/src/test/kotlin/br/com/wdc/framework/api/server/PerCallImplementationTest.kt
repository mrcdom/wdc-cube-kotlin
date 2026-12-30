package br.com.wdc.framework.api.server

import br.com.wdc.framework.commons.concurrent.ProgressSink
import br.com.wdc.framework.commons.locale.ClientLocale
import br.com.wdc.framework.domain.transaction.TransactionContext
import br.com.wdc.framework.domain.transaction.TransactionService
import java.lang.ref.WeakReference
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Instant

/**
 * An implementation made for each call, in the lambda it is registered with: the object keeps what belongs to the
 * call in its fields — the context, and what it makes of it —, its steps read them, and nothing keeps it after the
 * call.
 */
class PerCallImplementationTest {

    /** What one call saw, kept apart from the call itself, so the call can go. */
    private data class Seen(
        val caller: String,
        val language: String,
        val today: LocalDate,
        val insideTheTransaction: Boolean,
    )

    private val seen = ArrayList<Seen>()
    private val made = ArrayList<WeakReference<ImportCall>>()

    /** The implementation of one call of [ItemImport]: the caller and the sink in its fields, two steps over them. */
    private inner class ImportCall(private val context: ApiContext<String>, private val action: ItemImport) {
        private val caller = context.requireCaller()
        private val progress = context.progress(action)
        private val total = action.rows ?: 0
        private val insideTheTransaction = Counting.open > 0

        init {
            made += WeakReference(this)
        }

        fun run(): Long {
            for (row in 1..total) report(row)
            seen += Seen(caller, context.language, context.today(), insideTheTransaction)
            return total.toLong()
        }

        private fun report(row: Int) = progress.report(ItemImport.Done(row, total))
    }

    /** A service that counts the transactions open, to tell where the call was made. */
    private object Counting : TransactionService {
        @Volatile
        var open = 0

        private val context = object : TransactionContext {
            override fun setRollbackOnly() {}
            override fun isRollbackOnly() = false
            override fun isActive() = open > 0
        }

        override suspend fun <T> required(work: suspend (TransactionContext) -> T): T {
            open++
            try {
                return work(context)
            } finally {
                open--
            }
        }

        override suspend fun <T> requiresNew(work: suspend (TransactionContext) -> T): T = required(work)
        override suspend fun <T> mandatory(work: suspend (TransactionContext) -> T): T = required(work)
        override suspend fun <T> supports(work: suspend (TransactionContext) -> T): T = work(context)
        override suspend fun <T> notSupported(work: suspend (TransactionContext) -> T): T = work(context)
        override suspend fun <T> never(work: suspend (TransactionContext) -> T): T = work(context)
        override suspend fun afterCommit(task: suspend () -> Unit) = task()
    }

    private val registry = ApiRegistry<String>().apply {
        register(ItemImport) { action -> ImportCall(this, action).run() }
        requireExactly(listOf(ItemImport))
    }

    private val june1 = object : Clock {
        override fun now(): Instant = Instant.parse("2026-06-01T12:00:00Z")
    }

    private val invoker = ApiInvoker(registry) { Counting }.apply {
        locales = ApiLocales.of("en-US", "pt-BR").withClock(june1)
    }

    @Test
    fun eachCall_hasAnObjectOfItsOwn_withItsCallersContext() = runBlocking<Unit> {
        val janes = ArrayList<ItemImport.Done>()
        val johns = ArrayList<ItemImport.Done>()
        invoker.invoke(
            ItemImport, ItemImport(2), "jane", null, ClientLocale("pt-BR", "America/Sao_Paulo"),
            ProgressSink { janes += it as ItemImport.Done },
        )
        invoker.invoke(
            ItemImport, ItemImport(1), "john", null, ClientLocale("en-US", "Pacific/Kiritimati"),
            ProgressSink { johns += it as ItemImport.Done },
        )
        assertEquals(
            listOf(
                Seen("jane", "pt-BR", LocalDate(2026, 6, 1), insideTheTransaction = true),
                // 14 hours ahead of UTC, the call's own day is already the next
                Seen("john", "en-US", LocalDate(2026, 6, 2), insideTheTransaction = true),
            ),
            seen,
        )
        assertEquals(listOf(ItemImport.Done(1, 2), ItemImport.Done(2, 2)), janes)
        assertEquals(listOf(ItemImport.Done(1, 1)), johns)
        assertEquals(2, made.size, "one object for each call")
    }

    @Test
    fun aWritesObject_isMadeInsideItsTransaction() = runBlocking<Unit> {
        invoker.invoke(ItemImport, ItemImport(0), "jane", null)
        assertTrue(seen.single().insideTheTransaction, "made in the lambda, which the invoker runs in the transaction")
        assertEquals(0, Counting.open)
    }

    @Test
    fun aWriteThatOpensItsOwn_makesItsObjectOutsideAnyTransaction() = runBlocking<Unit> {
        val own = ApiRegistry<String>().apply {
            register(ItemImport, ownTransactions = true) { action -> ImportCall(this, action).run() }
            requireExactly(listOf(ItemImport))
        }
        ApiInvoker(own) { Counting }.invoke(ItemImport, ItemImport(1), "jane", null)
        assertEquals(false, seen.single().insideTheTransaction)
    }

    @Test
    fun theObject_isReleasedAfterTheCall() = runBlocking<Unit> {
        invoker.invoke(ItemImport, ItemImport(3), "jane", null)
        val call = made.single()
        // nothing of the registry, the invoker or the context keeps it: a collection takes it
        for (attempt in 1..50) {
            if (call.get() == null) break
            System.gc()
            Thread.sleep(20)
        }
        assertNull(call.get(), "the object of a call outlived it")
    }
}
