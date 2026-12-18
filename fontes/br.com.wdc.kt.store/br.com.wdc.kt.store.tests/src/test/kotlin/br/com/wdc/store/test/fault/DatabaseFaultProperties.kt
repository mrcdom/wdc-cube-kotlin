package br.com.wdc.store.test.fault

import br.com.wdc.store.persistence.security.SessionEvents
import br.com.wdc.framework.persistence.transaction.TransactionScope
import br.com.wdc.store.domain.StoreTransactions
import br.com.wdc.store.domain.product.Product
import br.com.wdc.store.domain.product.ProductCriteria
import br.com.wdc.store.domain.product.ProductRepository
import br.com.wdc.store.test.hostile.HostileJson
import br.com.wdc.store.test.util.TestEnvironment
import br.com.wdc.store.test.util.TestEnvironmentExtension
import io.kotest.property.Arb
import io.kotest.property.PropTestConfig
import io.kotest.property.arbitrary.enum
import io.kotest.property.arbitrary.int
import io.kotest.property.checkAll
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.cancellation.CancellationException
import kotlin.test.fail
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.RegisterExtension

/**
 * Writes in process, with the database failing at one JDBC operation ([FaultyDataSource]): what returned committed all
 * of its writes, what failed committed none, a `requiresNew` block stands on its own outcome — and no connection is
 * left borrowed, nor a transaction left bound to the thread.
 */
class DatabaseFaultProperties {

    companion object {
        private lateinit var faulty: FaultyDataSource
        private val env = TestEnvironment(
            "wedocode-store-fault-db",
            wrapDataSource = { FaultyDataSource(it).also { wrapped -> faulty = wrapped } },
            // on PostgreSQL the session events would keep a connection of the faulty source listening
            sessionEvents = SessionEvents.LOCAL,
        )

        @JvmField
        @RegisterExtension
        val envExtension = TestEnvironmentExtension(env)

        private val names = AtomicLong()
    }

    enum class Shape {
        /** One insert outside a transaction (autocommit). */
        SOLO,

        /** Inserts in one transaction. */
        TX,

        /** An insert, an inner `requiresNew` insert whose failure is caught, another insert. */
        TX_WITH_INNER,
    }

    @Test
    fun whatReturned_isWhatTheDatabaseHolds() {
        runBlocking {
            checkAll(PropTestConfig(iterations = HostileJson.TRIES), Arb.enum<Shape>(), Arb.int(1..3), Arb.int(0..24)) { shape, writes, failAt ->
                val outer = names(if (shape == Shape.SOLO) 1 else writes)
                val inner = names(if (shape == Shape.TX_WITH_INNER) 1 else 0)
                val repo = ProductRepository.BEAN.get()
                val tx = StoreTransactions.BEAN.get()
                var innerOk = false
                faulty.failAt(failAt)
                val told = try {
                    when (shape) {
                        Shape.SOLO -> insert(repo, outer.first())
                        Shape.TX -> tx.required { outer.forEach { insert(repo, it) } }
                        Shape.TX_WITH_INNER -> tx.required {
                            insert(repo, outer.first())
                            try {
                                tx.requiresNew { insert(repo, inner.first()) }
                                innerOk = true
                            } catch (cancelled: CancellationException) {
                                throw cancelled
                            } catch (_: Exception) {
                                // the inner block is on its own: the outer one carries on
                            }
                            outer.drop(1).forEach { insert(repo, it) }
                        }
                    }
                    "ok"
                } catch (failed: Exception) {
                    "failed: $failed"
                } finally {
                    faulty.disarm()
                }
                val trace = faulty.trace()
                val problems = ArrayList<String>()
                val outerCounts = outer.map { count(it) }
                val expectOuter = if (told == "ok") 1 else 0
                if (outerCounts.any { it != expectOuter }) {
                    problems += "the block was told '$told' but the database holds $outerCounts of $outer"
                }
                if (inner.isNotEmpty() && count(inner.first()) != (if (innerOk) 1 else 0)) {
                    problems += "the inner block ${if (innerOk) "returned" else "failed"} but the database holds ${count(inner.first())} of $inner"
                }
                if (faulty.open() != 0) problems += "${faulty.open()} connection(s) left borrowed"
                if (TransactionScope.current() != null) problems += "a transaction left bound to the thread"
                if (problems.isNotEmpty()) {
                    fail(problems.joinToString("\n") + "\nshape: $shape, writes: $writes, failAt: $failAt\nJDBC operations:\n  " + trace.joinToString("\n  "))
                }
            }
        }
    }

    private fun names(n: Int): List<String> = List(n) { "db-fault-${names.incrementAndGet()}" }

    private suspend fun insert(repo: ProductRepository, name: String) {
        repo.insert(Product().also { it.name = name; it.price = 1.5; it.description = "written while the database fails" })
    }

    private suspend fun count(name: String): Int = ProductRepository.BEAN.get().count(ProductCriteria().also { it.name.eq(name) }).toInt()
}
