package br.com.wdc.store.test.hostile

import br.com.wdc.framework.cube.remote.RemoteProtocol
import br.com.wdc.framework.cube.remote.javalin.DispatcherController
import br.com.wdc.store.domain.StoreConfig
import br.com.wdc.store.presentation.presenter.open.login.LoginScope
import br.com.wdc.store.presentation.presenter.restricted.home.HomeScope
import br.com.wdc.store.test.util.HostErrorLog
import br.com.wdc.store.test.util.REMOTE_APPS
import br.com.wdc.store.test.util.RemoteChannelClient
import br.com.wdc.store.test.util.RemoteChannelClient.Companion.BROWSER
import br.com.wdc.store.test.util.TestEnvironment
import br.com.wdc.store.test.util.TestEnvironmentExtension
import io.javalin.Javalin
import io.kotest.property.Arb
import io.kotest.property.PropTestConfig
import io.kotest.property.arbitrary.arbitrary
import io.kotest.property.arbitrary.boolean
import io.kotest.property.arbitrary.choice
import io.kotest.property.arbitrary.choose
import io.kotest.property.arbitrary.constant
import io.kotest.property.arbitrary.element
import io.kotest.property.arbitrary.filter
import io.kotest.property.arbitrary.int
import io.kotest.property.arbitrary.list
import io.kotest.property.arbitrary.long
import io.kotest.property.arbitrary.map
import io.kotest.property.arbitrary.orNull
import io.kotest.property.checkAll
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.RegisterExtension
import java.util.concurrent.TimeUnit
import kotlin.test.fail
import kotlinx.coroutines.runBlocking

/**
 * The remote channel after a valid handshake, sent messages no client of this project writes — request ids of any
 * type, events for views that exist and views that do not, with codes out of range, form data of any shape (the real
 * parameter names, with values of any type, ciphered with the connection's key too), and text that is no object or no
 * JSON: the session still answers a valid navigation, and the host logs no error. A handshake the host cannot take (a
 * version it does not speak, a key it cannot read) closes the socket with a code of the protocol, and a new socket of
 * the same id reaches the session.
 */
class RemoteHostileInputProperties {

    companion object {
        private val limitBefore = StoreConfig.authRequestsPerMinute

        init {
            // without the per-address limit: the remote view's sign-ins count against its client's address, and the
            // suites of one run all sign in from this machine's
            StoreConfig.Internals.setAuthRequestsPerMinute(0)
        }

        private val env = TestEnvironment("wedocode-store-hostile-remote")

        @JvmField
        @RegisterExtension
        val envExtension = TestEnvironmentExtension(env)

        private lateinit var host: Javalin
        private val errors = HostErrorLog()

        @JvmStatic
        @BeforeAll
        fun startHost() {
            host = Javalin.create { config -> DispatcherController.configure(config, REMOTE_APPS) }.start("127.0.0.1", 0)
            errors.start()
        }

        @JvmStatic
        @AfterAll
        fun stopHost() {
            StoreConfig.Internals.setAuthRequestsPerMinute(limitBefore)
            errors.stop()
            host.stop()
        }

        /** The codes the host closes a hostile client's socket with: a key it cannot read, a version it does not speak. */
        private val REFUSALS = setOf(RemoteProtocol.CLOSE_SESSION_INVALID, RemoteProtocol.CLOSE_UNSUPPORTED_PROTOCOL)

        private val VIEW = Regex("\\\$V(\\d+)")
        private val CIPHER = Regex("\\\$CIPHER:([a-z0-9]*)")

        private val PARAMS = listOf(
            "p.path", "p.productId", "p.quantity", "p.price", "p.capacity", "p.page", "p.purchaseId", "p.userName", "p.password", "p.label",
            "p", "", "__proto__",
        )

        private val PATHS = listOf(
            "", "home", "login", "cart", "product?pr-id=1", "product?pr-id=abc", "product?pr-id=1&sign=AAAA",
            "receipt?rc-id=1", "../../x", "?", "&&&", "%zz", "product?pr-id=${Long.MAX_VALUE}", "home?hm-page=-1",
            "home?hm-page=0", "a".repeat(5000),
        )
    }

    @Test
    fun theSessionSurvives_andNothingFailsOnTheHost() {
        runBlocking {
            checkAll(PropTestConfig(iterations = HostileJson.TRIES), Arb.boolean(), messages) { signedIn, hostile ->
                env.resetDatabase()
                errors.take()
                val client = RemoteChannelClient(host.port())
                var reconnected: RemoteChannelClient? = null
                try {
                    client.hello()
                    var requestId = 0L
                    client.send("""{"requestId":$requestId,"event":["$BROWSER:-1"],"$BROWSER":{"p.path":""}}""")
                    val login = client.awaitView(LoginScope.CLASS_ID) ?: fail("the login never came")
                    if (signedIn) {
                        requestId++
                        client.send(
                            """{"requestId":$requestId,"event":["$login:1"],"$login":{"p.userName":"jdoe","p.password":"${client.cipher("jdoe")}"}}""",
                        )
                        client.awaitView(HomeScope.CLASS_ID) ?: fail("the home never came: ${errors.take()}")
                    }

                    for (message in hostile) {
                        if (client.closed.isDone) break
                        try {
                            client.send(resolve(message, client, ++requestId))
                        } catch (_: Exception) {
                            // the host closed the socket under it: told below
                            break
                        }
                    }

                    // a handshake the host cannot take closes the socket with a code of the protocol: a version it does
                    // not speak (4002), or a key it cannot read (4001). The session stands, and a new socket reaches it
                    if (client.closed.isDone || hostile.any { "clientKey" in it || "protocol" in it }) {
                        val code = runCatching { client.closed.get(200, TimeUnit.MILLISECONDS) }.getOrNull()
                        if (code != null && code !in REFUSALS) fail("the host closed the socket with $code\n" + shown(hostile))
                    }
                    val line = if (client.closed.isDone) {
                        RemoteChannelClient(host.port(), client.sessionId).also {
                            reconnected = it
                            it.hello()
                        }
                    } else {
                        client
                    }

                    // a new handshake (a hostile one may have left the session refusing this client), then a navigation
                    val last = 1_000_000_000_000L
                    val key = newClientKey()
                    val appId = line.sessionId
                    line.send("""{"requestId":${last - 1},"clientKey":"$key","appId":"$appId","protocol":3}""")
                    line.send("""{"requestId":$last,"event":["$BROWSER:-1"],"$BROWSER":{"p.path":""}}""")
                    val answer = line.answerTo(last)
                        ?: fail("the session no longer answers" + (if (line.closed.isDone) " (closed: ${line.closed.get()})" else "") + "\n" + shown(hostile))
                    if (answer.has("error")) fail("the session refuses its client: $answer\n${shown(hostile)}")
                    val logged = errors.take()
                    if (logged.isNotEmpty()) fail("the host logged errors: $logged\n${shown(hostile)}")
                } finally {
                    reconnected?.close()
                    client.close()
                    REMOTE_APPS.get(client.sessionId)?.release()
                }
            }
        }
    }

    private fun shown(messages: List<String>): String =
        messages.joinToString("\n") { "  " + if (it.length > 400) it.substring(0, 400) + "…(${it.length})" else it }

    private fun newClientKey(): String {
        val pair = java.security.KeyPairGenerator.getInstance("EC").apply { initialize(java.security.spec.ECGenParameterSpec("secp256r1")) }.generateKeyPair()
        return java.util.Base64.getEncoder().encodeToString(pair.public.encoded)
    }

    /**
     * The placeholders of a generated message, at the moment it goes: `$V<n>` is the n-th view the host sent so far,
     * `$R` the next request id, `$CIPHER:<text>` the text ciphered with the connection's key.
     */
    private fun resolve(message: String, client: RemoteChannelClient, requestId: Long): String {
        val views = client.views.toList()
        val withViews = VIEW.replace(message) { m -> if (views.isEmpty()) "none:0" else views[m.groupValues[1].toInt() % views.size] }
        val withCiphers = CIPHER.replace(withViews) { m -> client.cipher(m.groupValues[1]) }
        return withCiphers.replace("\$R", requestId.toString())
    }

    // :: Generators

    private val vsids: Arb<String> = Arb.choose(
        6 to Arb.int(0..40).map { "\$V$it" },
        1 to Arb.choice(
            Arb.element(BROWSER, "7b32e816a191:1", "a1b2c3d4e5f6:1", "a1b2c3d4e5f6:2", "b3c4d5e6f7a8:5", "c0ffee000001:3"),
            Arb.list(Arb.element("0123456789abcdef:".toList()), 0..20).map { it.joinToString("") },
            Arb.element("", ":", "::", "x:y:z", "7b32e816a191", "7b32e816a191:", ":0"),
        ),
    )

    private val codes: Arb<String> = Arb.choice(
        Arb.int(-3..6).map(Int::toString),
        Arb.element("", "abc", "1.5", "99999999999", "-99999999999", "0x1", " 1"),
    )

    private val formData: Arb<String> = Arb.choice(
        Arb.list(
            arbitrary {
                val value = Arb.choose(
                    2 to Arb.element(PATHS).map(HostileJson::quote),
                    1 to Arb.list(Arb.element("abcdefghijklmnopqrstuvwxyz0123456789".toList()), 0..10).map { "\"\$CIPHER:${it.joinToString("")}\"" },
                    5 to HostileJson.values(2),
                ).bind()
                HostileJson.quote(Arb.element(PARAMS).bind()) + ":" + value
            },
            0..4,
        ).map { it.joinToString(",", "{", "}") },
        HostileJson.values(1),
    )

    private val requestIds: Arb<String> = Arb.choose(
        6 to Arb.constant("\$R"),
        1 to Arb.long(0L..50L).map(Long::toString),
        1 to Arb.element("-1", "null", "\"7\"", "1.5", "true", "[]", "{}", "1e3", "1e20", "99999999999999999999", "9007199254740992"),
    )

    private val structured: Arb<String> = arbitrary {
        val id = requestIds.orNull(0.2).bind()
        val events = Arb.choice(
            Arb.list(arbitrary { HostileJson.quote(vsids.bind() + ":" + codes.bind()) }, 0..3).map { it.joinToString(",", "[", "]") },
            Arb.element("null", "\"x\"", "1", "[1,2]", "[null]", "{}", "[[]]"),
        ).orNull(0.1).bind()
        val forms = Arb.list(arbitrary { HostileJson.quote(vsids.bind()) + ":" + formData.bind() }, 0..2).bind()
        val extra = Arb.element(
            "", "", "", "\"protocol\":3,\"clientKey\":\"AAAA\"", "\"protocol\":1",
            "\"protocol\":1,\"clientKey\":\"AAAA\"", "\"clientKey\":5", "\"path\":{}", "\"path\":\"home?sign=x\"",
            "\"newPage\":true", "\"newPage\":\"yes\"", "\"protocol\":3,\"clientKey\":\"AAAA\",\"newPage\":false",
            "\"protocol\":3,\"clientKey\":\"AAAA\",\"newPage\":1", "\"appId\":5",
            "\"protocol\":3,\"clientKey\":\"AAAA\",\"appId\":\"forged.id\"",
        ).bind()
        val parts = ArrayList<String>()
        if (id != null) parts += "\"requestId\":$id"
        if (events != null) parts += "\"event\":$events"
        parts += forms
        if (extra.isNotEmpty()) parts += extra
        parts.joinToString(",", "{", "}")
    }

    // within the socket's message size: above it the connection closes (1009), as the protocol has it
    private val messages: Arb<List<String>> = Arb.list(
        Arb.choose(8 to structured, 1 to HostileJson.notJson, 1 to HostileJson.values(1))
            .filter { it.toByteArray(Charsets.UTF_8).size < 60_000 },
        1..6,
    )
}
