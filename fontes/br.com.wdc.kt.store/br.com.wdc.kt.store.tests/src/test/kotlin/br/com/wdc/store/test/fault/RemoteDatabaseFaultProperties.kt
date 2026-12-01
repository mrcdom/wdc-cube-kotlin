package br.com.wdc.store.test.fault

import br.com.wdc.framework.persistence.transaction.RemoteTransactionCoordinatorImpl
import br.com.wdc.framework.persistence.transaction.RemoteTransactionOptions
import br.com.wdc.store.domain.product.Product
import br.com.wdc.store.domain.product.ProductCriteria
import br.com.wdc.store.domain.product.ProductRepository
import br.com.wdc.store.persistence.client.HttpProductRepository
import br.com.wdc.store.persistence.client.RestTransactionService
import br.com.wdc.store.persistence.rest.RemoteTransactions
import br.com.wdc.store.test.hostile.HostileJson
import br.com.wdc.store.test.util.RestTestEnvironment
import br.com.wdc.store.test.util.TestEnvironmentExtension
import io.kotest.property.Arb
import io.kotest.property.PropTestConfig
import io.kotest.property.arbitrary.boolean
import io.kotest.property.arbitrary.int
import io.kotest.property.checkAll
import java.util.concurrent.atomic.AtomicLong
import kotlin.test.fail
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.RegisterExtension

/**
 * Writes through the REST API, in remote transactions and outside them, with the server's database failing at one JDBC
 * operation ([FaultyDataSource]): what the client was told is what the database holds, and once the request is over no
 * connection is left borrowed and no remote transaction left open.
 */
class RemoteDatabaseFaultProperties {

    companion object {
        private lateinit var faulty: FaultyDataSource
        private val env = RestTestEnvironment(
            "wedocode-store-fault-remote-db",
            remoteTransactionOptions = RemoteTransactionOptions(idleTimeoutMs = 0),
            wrapDataSource = { FaultyDataSource(it).also { wrapped -> faulty = wrapped } },
        )

        @JvmField
        @RegisterExtension
        val envExtension = TestEnvironmentExtension(env)

        private val names = AtomicLong()
    }

    @Test
    fun whatTheClientWasTold_isWhatTheDatabaseHolds() {
        runBlocking {
            checkAll(PropTestConfig(iterations = HostileJson.TRIES), Arb.boolean(), Arb.int(1..3), Arb.int(0..30)) { inTransaction, writes, failAt ->
                val transactions = RestTransactionService(env.transport)
                val products = HttpProductRepository(env.transport)
                val rows = List(if (inTransaction) writes else 1) { "remote-db-fault-${names.incrementAndGet()}" }
                faulty.failAt(failAt)
                val told = try {
                    if (inTransaction) transactions.required { rows.forEach { insert(products, it) } } else insert(products, rows.first())
                    "ok"
                } catch (failed: Exception) {
                    "failed: $failed"
                } finally {
                    faulty.disarm()
                }
                val trace = faulty.trace()
                Thread.sleep(2)
                val coordinator = RemoteTransactions.COORDINATOR.get() as RemoteTransactionCoordinatorImpl
                coordinator.reapExpired()
                val problems = ArrayList<String>()
                val counts = rows.map { ProductRepository.BEAN.get().count(ProductCriteria().also { c -> c.name.eq(it) }).toInt() }
                val expected = if (told == "ok") 1 else 0
                if (counts.any { it != expected }) problems += "the client was told '$told' but the database holds $counts of $rows"
                val open = coordinator.stats().openNow
                if (open != 0) problems += "$open remote transaction(s) left open"
                if (faulty.open() != 0) problems += "${faulty.open()} connection(s) left borrowed"
                if (problems.isNotEmpty()) {
                    fail(problems.joinToString("\n") + "\ntold: $told\nin a transaction: $inTransaction, writes: $writes, failAt: $failAt\nJDBC operations:\n  " + trace.joinToString("\n  "))
                }
            }
        }
    }

    private suspend fun insert(products: HttpProductRepository, name: String) {
        products.insert(Product().also { it.name = name; it.price = 1.5; it.description = "written while the server's database fails" })
    }
}
