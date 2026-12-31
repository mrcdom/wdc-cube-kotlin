package br.com.wdc.framework.api.server

import br.com.wdc.framework.api.Api
import br.com.wdc.framework.api.ApiException
import br.com.wdc.framework.commons.concurrent.ProgressSink
import br.com.wdc.framework.commons.locale.ClientLocale
import br.com.wdc.framework.domain.transaction.TransactionContext
import br.com.wdc.framework.domain.transaction.TransactionService
import java.lang.reflect.Modifier
import java.util.IdentityHashMap
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Instant

/**
 * Every implementation is an object made for each call, by the factory it is registered with: the object keeps what
 * belongs to the call in its fields — what it makes of the context —, its steps read them, it is made before the
 * call's transaction and runs in it, and nothing of the registry or the invoker keeps it after the call.
 */
class PerCallImplementationTest {

    /** What one call saw, kept apart from the call itself. */
    private data class Seen(
        val caller: String?,
        val language: String,
        val today: LocalDate,
        val madeInATransaction: Boolean,
        val ranInATransaction: Boolean,
    )

    private val seen = ArrayList<Seen>()

    /** The objects made, one for each call. */
    private val made = ArrayList<ApiCall<*, *>>()

    /** A service that counts the transactions open, and those opened, to tell where the call was made and ran. */
    private val counting = object : TransactionService {
        var open = 0
        var opened = 0

        private val context = object : TransactionContext {
            override fun setRollbackOnly() {}
            override fun isRollbackOnly() = false
            override fun isActive() = open > 0
        }

        override suspend fun <T> required(work: suspend (TransactionContext) -> T): T {
            open++
            opened++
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

    /**
     * The implementation of one call of [ItemImport]: the caller, the language and the day in its fields, made of
     * the context, and two steps over them. A caller named "refused" is refused by the constructor.
     */
    private inner class ItemImportImpl(private val context: ApiContext) : ApiCall<ItemImport, Long> {
        private val caller = context.requireUser().userName
        private val language = context.language
        private val today = context.today()
        private val madeInATransaction = counting.open > 0

        init {
            if (caller == "refused") throw ApiException(Api.Error.INVALID_INPUT, "refused as it was made")
            made += this
        }

        override suspend fun run(action: ItemImport): Long {
            val total = action.rows ?: 0
            for (row in 1..total) report(action, row, total)
            seen += Seen(caller, language, today, madeInATransaction, ranInATransaction = counting.open > 0)
            return total.toLong()
        }

        private fun report(action: ItemImport, row: Int, total: Int) =
            context.progress(action).report(ItemImport.Done(row, total))
    }

    /** The customer [name], as the invoker is told it from the session's token. */
    private fun customer(name: String) = Customers.resolve(Customers.tokenOf(name))

    private val june1 = object : Clock {
        override fun now(): Instant = Instant.parse("2026-06-01T12:00:00Z")
    }

    private fun invoker(ownTransactions: Boolean = false): ApiInvoker {
        val registry = ApiRegistry({ counting }, Customers)
        if (ownTransactions) {
            registry.registerOwnTransactions(ItemImport, ::ItemImportImpl)
        } else {
            registry.register(ItemImport, ::ItemImportImpl)
        }
        registry.requireExactly(listOf(ItemImport))
        return registry.invoker().apply { locales = ApiLocales.of("en-US", "pt-BR").withClock(june1) }
    }

    @Test
    fun eachCall_hasAnObjectOfItsOwn_withItsCallersContext() = runBlocking<Unit> {
        val invoker = invoker()
        val janes = ArrayList<ItemImport.Done>()
        val johns = ArrayList<ItemImport.Done>()
        invoker.invoke(
            ItemImport, ItemImport(2), customer("jane"), null, ClientLocale("pt-BR", "America/Sao_Paulo"),
            ProgressSink { janes += it as ItemImport.Done },
        )
        invoker.invoke(
            ItemImport, ItemImport(1), customer("john"), null, ClientLocale("en-US", "Pacific/Kiritimati"),
            ProgressSink { johns += it as ItemImport.Done },
        )
        assertEquals(
            listOf(
                Seen("jane", "pt-BR", LocalDate(2026, 6, 1), madeInATransaction = false, ranInATransaction = true),
                // 14 hours ahead of UTC, the call's own day is already the next
                Seen("john", "en-US", LocalDate(2026, 6, 2), madeInATransaction = false, ranInATransaction = true),
            ),
            seen,
        )
        assertEquals(listOf(ItemImport.Done(1, 2), ItemImport.Done(2, 2)), janes)
        assertEquals(listOf(ItemImport.Done(1, 1)), johns)
        assertEquals(2, made.size, "one object for each call")
        assertTrue(made[0] !== made[1], "each call its own object")
    }

    @Test
    fun aWritesObject_isMadeBeforeItsTransaction_andRunsInIt() = runBlocking<Unit> {
        invoker().invoke(ItemImport, ItemImport(0), customer("jane"), null)
        val call = seen.single()
        assertFalse(call.madeInATransaction, "the constructor reads nothing: it runs before the transaction")
        assertTrue(call.ranInATransaction)
        assertEquals(1, counting.opened)
        assertEquals(0, counting.open)
    }

    @Test
    fun aWriteThatOpensItsOwn_makesAndRunsItsObjectOutsideAnyTransaction() = runBlocking<Unit> {
        invoker(ownTransactions = true).invoke(ItemImport, ItemImport(1), customer("jane"), null)
        val call = seen.single()
        assertFalse(call.madeInATransaction)
        assertFalse(call.ranInATransaction)
        assertEquals(0, counting.opened)
    }

    @Test
    fun aConstructorThatRefusesTheCall_refusesItBeforeAnyTransactionOpens() = runBlocking<Unit> {
        val refused = assertFailsWith<ApiException> { invoker().invoke(ItemImport, ItemImport(1), customer("refused"), null) }
        assertEquals(Api.Error.INVALID_INPUT, refused.error, "the constructor's failure leaves as any other")
        assertEquals(0, counting.opened)
        assertTrue(seen.isEmpty())
    }

    @Test
    fun theObject_isKeptByNothingOfTheRegistryOrTheInvoker() = runBlocking<Unit> {
        val invoker = invoker()
        invoker.invoke(ItemImport, ItemImport(3), customer("jane"), null)
        invoker.invoke(ItemImport, ItemImport(1), customer("john"), null)
        assertEquals(2, made.size)
        // every object the invoker reaches, its registry, the entries and their factories included: none is a call's.
        // The test itself is not followed, as it keeps the objects to look for
        val reached = reachableFrom(invoker, boundary = this@PerCallImplementationTest)
        assertTrue(reached.size > 3, "the walk went past the invoker: ${reached.size} objects")
        for (call in made) assertFalse(reached.containsKey(call), "the invoker or its registry kept a call's object")
    }

    /**
     * Every object [root] reaches by its instance fields, the elements of its arrays, collections and maps, but
     * through [boundary]. The fields of the JDK's own classes are not followed, but for those containers.
     */
    private fun reachableFrom(root: Any, boundary: Any): IdentityHashMap<Any, Unit> {
        val reached = IdentityHashMap<Any, Unit>()
        val pending = ArrayDeque<Any>().apply { add(root) }
        while (pending.isNotEmpty()) {
            val next = pending.removeFirst()
            if (next === boundary || reached.put(next, Unit) != null) continue
            when (next) {
                is Array<*> -> next.filterNotNullTo(pending)
                is Collection<*> -> next.filterNotNullTo(pending)
                is Map<*, *> -> next.forEach { (key, value) -> key?.let(pending::add); value?.let(pending::add) }
                else -> if (!next.javaClass.name.startsWith("java.")) {
                    var type: Class<*>? = next.javaClass
                    while (type != null && !type.name.startsWith("java.")) {
                        for (field in type.declaredFields) {
                            if (Modifier.isStatic(field.modifiers) || field.type.isPrimitive) continue
                            if (!runCatching { field.isAccessible = true }.isSuccess) continue
                            field.get(next)?.let(pending::add)
                        }
                        type = type.superclass
                    }
                }
            }
        }
        return reached
    }
}
