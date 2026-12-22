package br.com.wdc.framework.cube.remote.conformance

import br.com.wdc.framework.commons.serialization.JsonInputFactory
import br.com.wdc.framework.commons.serialization.JsonOutputFactory
import br.com.wdc.framework.commons.serialization.installCommon
import br.com.wdc.framework.cube.AbstractPresenter
import br.com.wdc.framework.cube.CubeApplication
import br.com.wdc.framework.cube.FormParam
import br.com.wdc.framework.cube.Scope
import br.com.wdc.framework.cube.remote.RemoteApplication
import br.com.wdc.framework.cube.remote.RemoteApplicationRegistry
import br.com.wdc.framework.cube.remote.RemoteApplicationSupport
import br.com.wdc.framework.cube.remote.RemoteDispatcher
import br.com.wdc.framework.cube.remote.TEST_ROOT
import br.com.wdc.framework.cube.remote.TEST_SECURITY
import br.com.wdc.framework.cube.remote.WebSocketConnection
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.io.File
import java.security.KeyPairGenerator
import java.security.spec.ECGenParameterSpec
import java.util.Base64
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.fail
import org.junit.jupiter.api.DynamicTest
import org.junit.jupiter.api.TestFactory

/** The conformance application (`conformance/README.md`): a counter, and rows that can be added and removed. */
internal class ConformanceApplication(id: String) : CubeApplication(listOf(TEST_ROOT)), RemoteApplication {

    class CounterScope : Scope() {
        companion object {
            const val CLASS_ID = "c0ffee000001"
        }

        var count: Int by field(0)
        var rows: List<RowScope> by scopes()
        val onIncrement = event(1)
        val onAddRow = eventOf(2, FormParam.string("p.label"))
    }

    class RowScope : Scope() {
        companion object {
            const val CLASS_ID = "c0ffee000002"
        }

        var label: String? by field(null)
        val onRemove = event(1)
    }

    private class CounterPresenter(app: ConformanceApplication) : AbstractPresenter<ConformanceApplication, CounterScope>(app, CounterScope()) {

        init {
            scope.onIncrement.bind { onIncrement() }
            scope.onAddRow.bind { onAddRow(it) }
        }

        private fun onIncrement() {
            scope.count++
        }

        private fun onAddRow(label: String?) {
            val row = RowScope()
            row.label = label
            row.onRemove.bind { onRemove(row) }
            scope.rows = scope.rows + row
        }

        private fun onRemove(row: RowScope) {
            scope.rows = scope.rows - row
        }
    }

    private val counter = CounterPresenter(this)

    override val remote = RemoteApplicationSupport(
        id,
        this,
        content = counter.scope,
        security = TEST_SECURITY,
    )

    override fun updateHistory() = remote.updateHistory()

    override fun release() {
        remote.release()
        super.release()
    }
}

/** Runs every host fixture of `conformance/host/` against this host and the conformance application. */
class HostConformanceTest {

    init {
        JsonOutputFactory.installCommon()
        JsonInputFactory.installCommon()
    }

    @TestFactory
    fun hostFixtures(): List<DynamicTest> {
        val dir = File(System.getProperty("conformance.dir") ?: fail("conformance.dir is not set"), "host")
        val files = dir.listFiles { f -> f.name.endsWith(".json") }?.sortedBy { it.name }.orEmpty()
        assertTrue(files.isNotEmpty(), "no host fixtures in $dir")
        return files.map { file -> DynamicTest.dynamicTest(file.name) { run(JsonParser.parseString(file.readText()).asJsonObject) } }
    }

    /** The socket of the session: what the host sends is recorded, and so is how it closed it. */
    private class FakeConnection : WebSocketConnection {
        val sent = ArrayList<String>()
        val closes = ArrayList<Int>()

        @Synchronized
        override fun sendText(text: String) {
            sent += text
        }

        @Synchronized
        override fun close(code: Int, reason: String) {
            closes += code
        }
    }

    /** Through the host's [RemoteDispatcher], on a connection the test holds, as a WebSocket route hands it over. */
    private fun run(fixture: JsonObject) {
        val registry = RemoteApplicationRegistry(TEST_SECURITY, ::ConformanceApplication)
        val dispatcher = RemoteDispatcher(registry)
        val appId = TEST_SECURITY.newSessionId()
        val connection = FakeConnection()
        dispatcher.connected(appId, connection)
        val matcher = FixtureMatcher()
        try {
            fixture["steps"].asJsonArray.forEachIndexed { index, element ->
                val step = element.asJsonObject
                val sentBefore = connection.sent.size
                val closesBefore = connection.closes.size
                dispatcher.received(appId, connection, withClientKey(matcher.substitute(step["send"])).toString())
                val answers = connection.sent.drop(sentBefore)
                try {
                    when {
                        step.has("expect") -> {
                            if (answers.size != 1) fail("expected one answer, got ${answers.size}: $answers")
                            matcher.match(step["expect"], JsonParser.parseString(answers.single()))
                        }
                        step.has("expectNothing") -> if (answers.isNotEmpty()) fail("expected no answer, got $answers")
                    }
                    if (step.has("expectClosed")) {
                        assertEquals(listOf(step["expectClosed"].asInt), connection.closes.drop(closesBefore), "the close codes")
                    }
                } catch (e: AssertionError) {
                    throw AssertionError("step ${index + 1}: ${e.message}", e)
                }
            }
        } finally {
            registry.get(appId)?.release()
        }
    }

    /** `"$clientKey"`: a new P-256 public key, as a client makes one for its handshake. */
    private fun withClientKey(message: JsonElement): JsonElement {
        val obj = message.asJsonObject
        if (obj["clientKey"]?.asString == "\$clientKey") {
            val pair = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }.generateKeyPair()
            obj.addProperty("clientKey", Base64.getEncoder().encodeToString(pair.public.encoded))
        }
        return obj
    }
}
