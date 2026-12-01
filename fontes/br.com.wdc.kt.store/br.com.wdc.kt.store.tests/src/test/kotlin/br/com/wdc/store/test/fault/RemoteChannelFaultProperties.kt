package br.com.wdc.store.test.fault

import br.com.wdc.framework.cube.remote.javalin.DispatcherController
import br.com.wdc.store.domain.product.ProductCriteria
import br.com.wdc.store.domain.product.ProductRepository
import br.com.wdc.store.domain.purchase.PurchaseCriteria
import br.com.wdc.store.domain.purchase.PurchaseRepository
import br.com.wdc.store.domain.purchaseitem.PurchaseItemCriteria
import br.com.wdc.store.domain.purchaseitem.PurchaseItemRepository
import br.com.wdc.store.presentation.presenter.open.login.LoginScope
import br.com.wdc.store.presentation.presenter.restricted.cart.CartScope
import br.com.wdc.store.presentation.presenter.restricted.home.ProductsPanelScope
import br.com.wdc.store.presentation.presenter.restricted.products.ProductScope
import br.com.wdc.store.presentation.presenter.restricted.receipt.ReceiptScope
import br.com.wdc.store.test.hostile.HostileJson
import br.com.wdc.store.test.util.HostErrorLog
import br.com.wdc.store.test.util.RemoteChannelClient
import br.com.wdc.store.test.util.RemoteChannelClient.Companion.BROWSER
import br.com.wdc.store.test.util.TestEnvironment
import br.com.wdc.store.test.util.TestEnvironmentExtension
import br.com.wdc.store.view.remote.RemoteRootPresenter
import io.javalin.Javalin
import io.kotest.property.Arb
import io.kotest.property.PropTestConfig
import io.kotest.property.arbitrary.enum
import io.kotest.property.arbitrary.int
import io.kotest.property.arbitrary.list
import io.kotest.property.checkAll
import kotlin.test.fail
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.RegisterExtension

/**
 * A signed-in user opens a product, adds it to the cart and buys it, while the connection drops right after a step is
 * sent. The client does what the browser does: it reconnects to the same session and sends the step again, with the
 * same request id. Each step takes effect once — the purchase is made once, with the quantity asked — the session
 * stays signed in, and the host logs no error.
 */
class RemoteChannelFaultProperties {

    companion object {
        private val env = TestEnvironment("wedocode-store-fault-remote-channel")

        @JvmField
        @RegisterExtension
        val envExtension = TestEnvironmentExtension(env)

        private lateinit var host: Javalin
        private val errors = HostErrorLog()

        @JvmStatic
        @BeforeAll
        fun startHost() {
            host = Javalin.create { config -> DispatcherController.configure(config, RemoteRootPresenter.REGISTRY) }.start("127.0.0.1", 0)
            errors.start()
        }

        @JvmStatic
        @AfterAll
        fun stopHost() {
            errors.stop()
            host.stop()
        }
    }

    enum class Drop {
        /** The step goes and its answer comes back. */
        NONE,

        /** The connection drops as soon as the step is sent. */
        AT_ONCE,

        /** The connection drops a moment after the step is sent, while the host may be carrying it out. */
        A_MOMENT_LATER,
    }

    private class Step(val name: String, val target: String, val code: Int, val form: String, val expect: String)

    @Test
    fun eachStepTakesEffectOnce() {
        runBlocking {
            // a run opens several sockets and waits for views: a fraction of the cases of the other properties
            val tries = maxOf(20, HostileJson.TRIES / 5)
            checkAll(PropTestConfig(iterations = tries), Arb.list(Arb.enum<Drop>(), 3..3), Arb.int(1..5), Arb.int(0..15)) { drops, quantity, lateMillis ->
                errors.take()
                val productId = ProductRepository.BEAN.get().fetch(ProductCriteria(), limit = 1).first().id
                val purchasesBefore = PurchaseRepository.BEAN.get().fetch(PurchaseCriteria()).mapNotNull { it.id }.toSet()
                val story = ArrayList<String>()

                var client = RemoteChannelClient(host.port())
                val sessionId = client.sessionId
                try {
                    client.hello()
                    var requestId = 0L
                    client.send("""{"requestId":$requestId,"event":["$BROWSER:-1"],"$BROWSER":{"p.path":""}}""")
                    val login = client.awaitView(LoginScope.VID) ?: fail("the login never came")
                    requestId++
                    client.send(
                        """{"requestId":$requestId,"event":["$login:1"],"$login":{"userName":"fulano","password":"${client.cipher("fulano")}"}}""",
                    )
                    client.awaitView(ProductsPanelScope.VID) ?: fail("the home never came: ${errors.take()}")

                    val steps = listOf(
                        Step("open the product", ProductsPanelScope.VID, 1, """{"p.productId":$productId}""", ProductScope.VID),
                        Step("add $quantity to the cart", ProductScope.VID, 2, """{"p.quantity":$quantity}""", CartScope.VID),
                        Step("buy", CartScope.VID, 1, "{}", ReceiptScope.VID),
                    )
                    for ((i, step) in steps.withIndex()) {
                        val drop = drops[i]
                        val view = client.awaitView(step.target) ?: fail("no view of ${step.target} before '${step.name}'\nsteps: $story\nviews: ${client.views}")
                        val answered = requestId
                        requestId++
                        val message = """{"requestId":$requestId,"event":["$view:${step.code}"],"$view":${step.form}}"""
                        story += "${step.name} (drop: $drop)"
                        client.send(message)
                        if (drop != Drop.NONE) {
                            if (drop == Drop.A_MOMENT_LATER) Thread.sleep(lateMillis.toLong())
                            client.close()
                            client = RemoteChannelClient(host.port(), sessionId)
                            client.hello(lastSeen = answered)
                            client.send(message) // what the browser does with a step it got no answer to
                        }
                        client.awaitView(step.expect)
                            ?: fail("after '${step.name}' no view of ${step.expect} came\nsteps: $story\nviews: ${client.views}\nhost errors: ${errors.take()}")
                    }

                    val problems = ArrayList<String>()
                    val made = PurchaseRepository.BEAN.get().fetch(PurchaseCriteria()).mapNotNull { it.id }.filter { it !in purchasesBefore }
                    if (made.size != 1) {
                        problems += "${made.size} purchases made, not 1"
                    } else {
                        val bought = PurchaseItemRepository.BEAN.get().fetch(PurchaseItemCriteria().withPurchaseId(made.single())).sumOf { it.amount ?: 0 }
                        if (bought != quantity) problems += "bought $bought, not $quantity"
                    }
                    val logged = errors.take()
                    if (logged.isNotEmpty()) problems += "the host logged errors: $logged"
                    if (problems.isNotEmpty()) fail(problems.joinToString("\n") + "\nsteps: $story")
                } finally {
                    client.close()
                    RemoteRootPresenter.REGISTRY.get(sessionId)?.release()
                }
            }
        }
    }
}
