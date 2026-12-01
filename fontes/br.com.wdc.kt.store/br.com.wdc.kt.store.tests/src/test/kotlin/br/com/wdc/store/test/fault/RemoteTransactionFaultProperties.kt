package br.com.wdc.store.test.fault

import br.com.wdc.framework.persistence.transaction.RemoteTransactionCoordinatorImpl
import br.com.wdc.framework.persistence.transaction.RemoteTransactionOptions
import br.com.wdc.store.domain.product.Product
import br.com.wdc.store.domain.product.ProductCriteria
import br.com.wdc.store.domain.product.ProductRepository
import br.com.wdc.store.persistence.client.HttpProductRepository
import br.com.wdc.store.persistence.client.OkHttpTransport
import br.com.wdc.store.persistence.client.RestTransactionService
import br.com.wdc.store.persistence.rest.RemoteTransactions
import br.com.wdc.store.test.fault.FaultProxy.Fault
import br.com.wdc.store.test.hostile.HostileJson
import br.com.wdc.store.test.util.RestTestEnvironment
import br.com.wdc.store.test.util.TestEnvironmentExtension
import io.kotest.property.Arb
import io.kotest.property.PropTestConfig
import io.kotest.property.arbitrary.boolean
import io.kotest.property.arbitrary.choose
import io.kotest.property.arbitrary.constant
import io.kotest.property.arbitrary.int
import io.kotest.property.arbitrary.list
import io.kotest.property.arbitrary.map
import io.kotest.property.checkAll
import java.util.concurrent.atomic.AtomicLong
import kotlin.test.fail
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.RegisterExtension

/**
 * Writes through the REST API, in remote transactions and outside them, over a network that loses requests and
 * responses, delivers a request twice, or answers in the server's place ([FaultProxy]). What the client was told must
 * be what the database holds:
 * - a block that returned committed all of its writes, each once;
 * - a block that failed with an answer from the server committed none;
 * - a block that failed for lack of an answer (the connection dropped, or a proxy answered 502) committed all or
 *   none — never a part, never a write twice;
 * - and no remote transaction is left holding a connection once the abandoned ones are swept.
 */
class RemoteTransactionFaultProperties {

    companion object {
        // abandoned at once: the next begin sweeps what a lost response left open, so the run ends with none open. (A
        // begin delivered twice then sweeps the transaction its first copy opened, and is refused as finished: the
        // block fails, with nothing written — never so with the real idle timeout.)
        private val env = RestTestEnvironment(
            "wedocode-store-fault-remote-tx",
            remoteTransactionOptions = RemoteTransactionOptions(idleTimeoutMs = 0),
        )

        @JvmField
        @RegisterExtension
        val envExtension = TestEnvironmentExtension(env)

        private lateinit var proxy: FaultProxy
        private val names = AtomicLong()

        @JvmStatic
        @BeforeAll
        fun startProxy() {
            proxy = FaultProxy(env.port)
        }

        @JvmStatic
        @AfterAll
        fun stopProxy() = proxy.close()
    }

    /** A block of writes the client runs: in a remote transaction, or a single write outside one. */
    private data class Action(val inTransaction: Boolean, val writes: Int) {
        override fun toString() = if (inTransaction) "tx($writes inserts)" else "insert"
    }

    @Test
    fun whatTheClientWasTold_isWhatTheDatabaseHolds() {
        runBlocking {
            checkAll(PropTestConfig(iterations = HostileJson.TRIES), actions, faults, Arb.boolean()) { actions, faults, keepAlive ->
                val transport = OkHttpTransport(proxy.baseUrl)
                val transactions = RestTransactionService(transport)
                val products = HttpProductRepository(transport)
                proxy.keepAlive = keepAlive
                proxy.plan(faults)
                val story = arrayListOf(if (keepAlive) "(connections kept alive)" else "(a connection per request)")
                for (action in actions) {
                    val rows = List(action.writes) { "fault-${names.incrementAndGet()}" }
                    val told = try {
                        if (action.inTransaction) {
                            transactions.required { rows.forEach { insert(products, it) } }
                        } else {
                            insert(products, rows.first())
                        }
                        "ok"
                    } catch (failed: Exception) {
                        if (noAnswer(failed)) "no answer" else "failed: ${failed::class.simpleName}: ${failed.message}"
                    }
                    story += "$action -> $told"
                    val counts = rows.map { ProductRepository.BEAN.get().count(ProductCriteria().also { c -> c.name.eq(it) }) }
                    val expected = when (told) {
                        "ok" -> counts.all { it == 1 }
                        "no answer" -> counts.all { it == 0 } || counts.all { it == 1 }
                        else -> counts.all { it == 0 }
                    }
                    if (!expected) {
                        fail(
                            "the client was told '$told' but the database holds $counts of $rows\nactions: $story\nrequests:\n  " +
                                proxy.log().joinToString("\n  "),
                        )
                    }
                }
                Thread.sleep(2)
                val coordinator = RemoteTransactions.COORDINATOR.get() as RemoteTransactionCoordinatorImpl
                coordinator.reapExpired()
                val open = coordinator.stats().openNow
                if (open != 0) {
                    fail("$open remote transaction(s) still open after the sweep\nactions: $story\nrequests:\n  " + proxy.log().joinToString("\n  "))
                }
            }
        }
    }

    /** No answer of the server: the connection failed, or something in between answered in its place (502, 503, 504). */
    private fun noAnswer(failed: Exception): Boolean {
        val message = failed.message ?: return false
        return message.startsWith("Network error") || Regex("^HTTP 50[234]\\b").containsMatchIn(message)
    }

    private suspend fun insert(products: HttpProductRepository, name: String) {
        products.insert(Product().also { it.name = name; it.price = 1.5; it.description = "written under faults" })
    }

    private val actions: Arb<List<Action>> = Arb.list(
        Arb.choose(3 to Arb.int(1..3).map { Action(true, it) }, 1 to Arb.constant(Action(false, 1))),
        1..4,
    )

    private val faults: Arb<List<Fault>> = Arb.list(
        Arb.choose(
            6 to Arb.constant(Fault.PASS),
            1 to Arb.constant(Fault.DROP_REQUEST),
            1 to Arb.constant(Fault.DROP_RESPONSE),
            1 to Arb.constant(Fault.DUPLICATE),
            1 to Arb.constant(Fault.BAD_GATEWAY),
        ),
        0..12,
    )
}
