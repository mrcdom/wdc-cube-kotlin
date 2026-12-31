package br.com.wdc.store.test.fault

import br.com.wdc.framework.commons.concurrent.ThreadScheduledExecutor
import br.com.wdc.framework.commons.util.Defer
import br.com.wdc.framework.cube.remote.javalin.DispatcherController
import br.com.wdc.store.domain.StoreConfig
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
import br.com.wdc.store.test.util.REMOTE_APPS
import br.com.wdc.store.test.util.RemoteChannelClient
import br.com.wdc.store.test.util.RemoteChannelClient.Companion.BROWSER
import br.com.wdc.store.test.util.TestEnvironment
import br.com.wdc.store.test.util.TestEnvironmentExtension
import io.javalin.Javalin
import io.kotest.property.Arb
import io.kotest.property.PropTestConfig
import io.kotest.property.arbitrary.boolean
import io.kotest.property.arbitrary.enum
import io.kotest.property.arbitrary.int
import io.kotest.property.arbitrary.list
import io.kotest.property.checkAll
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.RegisterExtension
import kotlin.test.fail
import kotlinx.coroutines.runBlocking

/**
 * A signed-in user opens a product, adds it to the cart and buys it, while the connection drops right after a step is
 * sent. The client does what the browser does: it reconnects to the same session and sends the step again, with the
 * same request id. Each step takes effect once — the purchase is made once, with the quantity asked — the session
 * stays signed in, and the host logs no error. The page that reconnects may be one no answer ever reached: it tells the
 * host it saw none, and that it is not a new page, and the host tells it what ran.
 */
class RemoteChannelFaultProperties {

    companion object {
        private val limitBefore = StoreConfig.authRequestsPerMinute

        init {
            // without the per-address limit: the remote view's sign-ins count against its client's address, and the
            // suites of one run all sign in from this machine's
            StoreConfig.Internals.setAuthRequestsPerMinute(0)
        }

        private val env = TestEnvironment("wedocode-store-fault-remote-channel")

        @JvmField
        @RegisterExtension
        val envExtension = TestEnvironmentExtension(env)

        private lateinit var host: Javalin
        private val errors = HostErrorLog()

        /** The registry's background work, while the host serves. */
        private val SCHEDULER = ThreadScheduledExecutor.ofVirtualThreads("test-registry")
        private val registryWork = Defer()

        @JvmStatic
        @BeforeAll
        fun startHost() {
            host = Javalin.create { config -> DispatcherController.configure(config, REMOTE_APPS) }.start("127.0.0.1", 0)
            // as in the backend: what changes outside a request (a load off the turn) is pushed
            REMOTE_APPS.init(SCHEDULER, registryWork)
            errors.start()
        }

        @JvmStatic
        @AfterAll
        fun stopHost() {
            StoreConfig.Internals.setAuthRequestsPerMinute(limitBefore)
            errors.stop()
            registryWork.run()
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
    fun aPageWhoseSocketDropsBeforeAnyAnswerReachedIt_isToldWhatRan_andItsRequestsAreNotRunAgain() {
        errors.take()
        var client = RemoteChannelClient(host.port())
        val sessionId = client.sessionId
        try {
            client.hello()
            client.send("""{"requestId":0,"event":["$BROWSER:-1"],"$BROWSER":{"p.path":""}}""")
            val login = client.awaitView(LoginScope.CLASS_ID) ?: fail("the login never came")
            // signed in, the session outlives its connection (an anonymous one waits only a moment for it)
            val signIn = """{"requestId":1,"event":["$login:1"],"$login":{"p.userName":"jdoe","p.password":"${client.cipher("jdoe")}"}}"""
            client.send(signIn)
            client.awaitView(ProductsPanelScope.CLASS_ID) ?: fail("the home never came: ${errors.take()}")
            // and its products, which come off the turn after it (ADR 0050): a later push names the last request too
            if (!client.awaitField(ProductsPanelScope.CLASS_ID, "products")) fail("the products never came: ${errors.take()}")
            // the host ran both (the test sees it); the page is taken to have lost every answer with its socket
            client.close()

            client = RemoteChannelClient(host.port(), sessionId)
            val welcome = client.hello(
                lastSeen = -1,
                newPage = false,
            )
            if (welcome["requestId"].asLong != 1L) fail("the page was not told its requests ran: $welcome")

            // a request that runs is always answered: sent again, this one is not (the password, ciphered for the
            // socket that dropped, would not even decipher on this one)
            client.send(signIn)
            // what the page keeps comes again, as to a page that kept nothing (ADR 0114): that is no answer to it
            generateSequence { client.answerTo(requestId = 1, seconds = 1) }
                .firstOrNull { message -> message.keySet().any { it != "requestId" && it != "storage" } }
                ?.let { fail("the request ran again: $it") }
            val logged = errors.take()
            if (logged.isNotEmpty()) fail("the host logged errors: $logged")
        } finally {
            client.close()
            REMOTE_APPS.get(sessionId)?.release()
        }
    }

    @Test
    fun eachStepTakesEffectOnce() {
        runBlocking {
            // a run opens several sockets and waits for views: a fraction of the cases of the other properties
            val tries = maxOf(20, HostileJson.TRIES / 5)
            // sawAnswers: whether the page that reconnects names the last answer it saw, or says no answer reached it
            checkAll(
                PropTestConfig(iterations = tries),
                Arb.list(Arb.enum<Drop>(), 3..3),
                Arb.int(1..5),
                Arb.int(0..15),
                Arb.boolean(),
            ) { drops, quantity, lateMillis, sawAnswers ->
                errors.take()
                val productId = ProductRepository.BEAN.get().fetch(ProductCriteria(), 0, 1).first().id
                val purchasesBefore = PurchaseRepository.BEAN.get().fetch(PurchaseCriteria()).mapNotNull { it.id }.toSet()
                val story = ArrayList<String>()

                var client = RemoteChannelClient(host.port())
                val sessionId = client.sessionId
                try {
                    client.hello()
                    var requestId = 0L
                    client.send("""{"requestId":$requestId,"event":["$BROWSER:-1"],"$BROWSER":{"p.path":""}}""")
                    val login = client.awaitView(LoginScope.CLASS_ID) ?: fail("the login never came")
                    requestId++
                    client.send(
                        """{"requestId":$requestId,"event":["$login:1"],"$login":{"p.userName":"jdoe","p.password":"${client.cipher("jdoe")}"}}""",
                    )
                    client.awaitView(ProductsPanelScope.CLASS_ID) ?: fail("the home never came: ${errors.take()}")
                    if (!client.awaitField(ProductsPanelScope.CLASS_ID, "products")) fail("the products never came: ${errors.take()}")

                    val steps = listOf(
                        Step("open the product", ProductsPanelScope.CLASS_ID, 1, """{"p.productId":$productId}""", ProductScope.CLASS_ID),
                        Step("add $quantity to the cart", ProductScope.CLASS_ID, 2, """{"p.quantity":$quantity}""", CartScope.CLASS_ID),
                        Step("buy", CartScope.CLASS_ID, 1, "{}", ReceiptScope.CLASS_ID),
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
                            val welcome = client.hello(
                                lastSeen = if (sawAnswers) answered else -1,
                                newPage = false,
                            )
                            // the last request the host ran: the one before the step, or the step
                            val ran = welcome["requestId"].asLong
                            if (ran != answered && ran != requestId) {
                                fail("the handshake after '${step.name}' was answered with request $ran, not $answered or $requestId\nsteps: $story")
                            }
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
                    REMOTE_APPS.get(sessionId)?.release()
                }
            }
        }
    }
}
