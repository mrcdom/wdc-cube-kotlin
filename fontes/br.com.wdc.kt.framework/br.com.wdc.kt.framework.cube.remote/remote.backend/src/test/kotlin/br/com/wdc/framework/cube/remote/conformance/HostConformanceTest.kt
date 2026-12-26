package br.com.wdc.framework.cube.remote.conformance

import br.com.wdc.framework.commons.serialization.JsonInputFactory
import br.com.wdc.framework.commons.serialization.JsonOutputFactory
import br.com.wdc.framework.commons.serialization.installCommon
import br.com.wdc.framework.cube.AbstractPresenter
import br.com.wdc.framework.cube.AbstractCubePresenter
import br.com.wdc.framework.cube.CubeApplication
import br.com.wdc.framework.cube.CubeIntent
import br.com.wdc.framework.cube.CubeKeys
import br.com.wdc.framework.cube.CubeTreePlace
import br.com.wdc.framework.cube.EmptyScope
import br.com.wdc.framework.cube.FormParam
import br.com.wdc.framework.cube.Scope
import br.com.wdc.framework.cube.remote.RemoteApplication
import br.com.wdc.framework.cube.remote.RemoteApplicationRegistry
import br.com.wdc.framework.cube.remote.RemoteApplicationSupport
import br.com.wdc.framework.cube.remote.RemoteDispatcher
import br.com.wdc.framework.cube.remote.TEST_SECURITY
import br.com.wdc.framework.cube.remote.TestConnection
import br.com.wdc.framework.cube.remote.newClientKey
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.fail
import org.junit.jupiter.api.DynamicTest
import org.junit.jupiter.api.TestFactory

/**
 * The conformance application (`conformance/README.md`): a counter, and rows that can be added and removed. Event `3`
 * shows the client's language and time zone in `locale`. Events `4`
 * and `5` go to the tab `p.tab` (`ct-tab` in the address), the second in the place of the history's current entry; the
 * tab `moved` goes on to `there`.
 */
internal class ConformanceApplication(id: String) : CubeApplication(listOf(ROOT)), RemoteApplication {

    companion object {
        /** The application's one place: its presenter reads and publishes the tab the counter shows. */
        val ROOT = CubeTreePlace.root("conformance") { app: ConformanceApplication -> TabPresenter(app) }
    }

    /** The counter's place and its one name, the tab it shows (`ct-tab`). */
    class CounterKeys(app: ConformanceApplication, intent: CubeIntent? = null) : CubeKeys<ConformanceApplication>(app, intent, ROOT) {
        var tab: String?
            get() = intent.getParameterAsString("ct-tab")
            set(value) {
                intent.setParameter("ct-tab", value)
            }
    }

    class CounterScope : Scope() {
        companion object {
            const val CLASS_ID = "c0ffee000001"
        }

        var count: Int by prop(0)
        var rows: List<RowScope> by scopes()
        var tab: String? by prop(null)
        var locale: String? by prop(null)
        val onIncrement = event(1)
        val onAddRow = eventOf(2, FormParam.asString("p.label"))
        val onShowLocale = event(3)
        val onOpenTab = eventOf(4, FormParam.asString("p.tab"))
        val onReplaceTab = eventOf(5, FormParam.asString("p.tab"))
    }

    class RowScope : Scope() {
        companion object {
            const val CLASS_ID = "c0ffee000002"
        }

        var label: String? by prop(null)
        val onRemove = event(1)
    }

    private class CounterPresenter(app: ConformanceApplication) : AbstractPresenter<ConformanceApplication, CounterScope>(app, CounterScope()) {

        init {
            scope.onIncrement.bind { onIncrement() }
            scope.onAddRow.bind { onAddRow(it) }
            scope.onShowLocale.bind {
                val told = app.clientLocale
                scope.locale = "${told.language} ${told.timeZone}"
            }
            scope.onOpenTab.bind { CounterKeys(app).apply { tab = it }.flip() }
            scope.onReplaceTab.bind { CounterKeys(app).apply { tab = it }.flipReplacing() }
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

    /** Reads the tab from the address, and writes it back. */
    private class TabPresenter(app: ConformanceApplication) : AbstractCubePresenter<ConformanceApplication, EmptyScope>(app, EmptyScope()) {

        override suspend fun applyParameters(intent: CubeIntent, initialization: Boolean, deepest: Boolean): Boolean {
            val keys = CounterKeys(app, intent)
            if (keys.tab == "moved") {
                // a tab that moved: the navigation goes on to where it is now
                keys.tab = "there"
                keys.flip()
                return false
            }
            app.counter.scope.tab = keys.tab
            return true
        }

        override fun publishParameters(intent: CubeIntent) {
            val tab = app.counter.scope.tab ?: return
            CounterKeys(app, intent).tab = tab
        }
    }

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

    /** Through the host's [RemoteDispatcher], on a connection the test holds, as a WebSocket route hands it over. */
    private fun run(fixture: JsonObject) {
        val registry = RemoteApplicationRegistry(TEST_SECURITY, ::ConformanceApplication)
        val dispatcher = RemoteDispatcher(registry)
        val appId = TEST_SECURITY.newSessionId()
        val connection = TestConnection()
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
        if (obj["clientKey"]?.asString == "\$clientKey") obj.addProperty("clientKey", newClientKey())
        return obj
    }
}
