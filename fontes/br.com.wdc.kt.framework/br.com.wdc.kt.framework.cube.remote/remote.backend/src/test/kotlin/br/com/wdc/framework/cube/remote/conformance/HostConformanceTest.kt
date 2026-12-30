package br.com.wdc.framework.cube.remote.conformance

import br.com.wdc.framework.commons.serialization.JsonInputFactory
import br.com.wdc.framework.commons.serialization.JsonOutputFactory
import br.com.wdc.framework.commons.serialization.installCommon
import br.com.wdc.framework.cube.AbstractPresenter
import br.com.wdc.framework.cube.AbstractCubePresenter
import br.com.wdc.framework.cube.ChosenFile
import br.com.wdc.framework.cube.ClientFileException
import br.com.wdc.framework.cube.CubeApplication
import br.com.wdc.framework.cube.CubeIntent
import br.com.wdc.framework.cube.CubeKeys
import br.com.wdc.framework.cube.CubeTreePlace
import br.com.wdc.framework.cube.Download
import br.com.wdc.framework.cube.EmptyScope
import br.com.wdc.framework.cube.FormParam
import br.com.wdc.framework.cube.Scope
import br.com.wdc.framework.cube.remote.RemoteAppSecurity
import br.com.wdc.framework.cube.remote.RemoteApplication
import br.com.wdc.framework.cube.remote.RemoteDispatcher
import br.com.wdc.framework.cube.remote.RemoteHosting
import br.com.wdc.framework.cube.remote.TEST_SECURITY
import br.com.wdc.framework.cube.remote.TestConnection
import br.com.wdc.framework.cube.remote.newClientKey
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.io.File
import java.nio.ByteBuffer
import java.nio.charset.StandardCharsets
import java.util.Base64
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.fail
import org.junit.jupiter.api.DynamicTest
import org.junit.jupiter.api.TestFactory

/**
 * The conformance application (`conformance/README.md`): a counter, and rows that can be added and removed. Event `3`
 * shows the client's language and time zone in `locale`. Events `4`
 * and `5` go to the tab `p.tab` (`ct-tab` in the address), the second in the place of the history's current entry; the
 * tab `moved` goes on to `there`. Event `9` goes to the tab `p.tab` in the place of the entries under the place
 * `record`, whose child is `dialog`; the place `other` is beside `record`. No event goes to those three. The form
 * field `note` goes with the next event, and event `11` copies it into `saved`; the form field `amount` goes at once,
 * as event `10`, kept at most 100, and `doubled` follows it.
 */
internal class ConformanceApplication(id: String, private val hosting: RemoteHosting<ConformanceApplication>) :
    CubeApplication(listOf(ROOT, RECORD, DIALOG, OTHER)), RemoteApplication {

    companion object {
        /** The application's one place: its presenter reads and publishes the tab the counter shows. */
        val ROOT = CubeTreePlace.root("conformance") { app: ConformanceApplication -> TabPresenter(app) }

        /** A place under the root whose entries a history replace may name, and its child; [OTHER] is beside it. */
        val RECORD = ROOT.child("record") { app: ConformanceApplication -> LeafPresenter(app) }
        val DIALOG = RECORD.child("dialog") { app: ConformanceApplication -> LeafPresenter(app) }
        val OTHER = ROOT.child("other") { app: ConformanceApplication -> LeafPresenter(app) }

        /** The sessions of the conformance application, signed with [TEST_SECURITY]. */
        fun hosting(): RemoteHosting<ConformanceApplication> {
            lateinit var hosting: RemoteHosting<ConformanceApplication>
            hosting = RemoteHosting(TEST_SECURITY) { id -> ConformanceApplication(id, hosting) }
            return hosting
        }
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
        var files: String? by prop(null)
        var download: Download? by downloadProp()
        val onReadFiles = eventOf(6, FormParam.files("p.files"))
        val onReadHead = eventOf(7, FormParam.file("p.file"))
        val onOfferDownload = event(8)
        val onReplaceUpToRecord = eventOf(9, FormParam.asString("p.tab"))

        /** A field of the form that goes with the next event; event `11` copies it into [saved]. */
        var note: String? by field(FormParam.asString("note"), null)
        var saved: String? by prop(null)
        val onSaveNote = event(11)

        /** A field of the form that goes at once, as event `10`: kept at most 100, and [doubled] follows it. */
        var amount: Int? by liveField(10, FormParam.asInt("amount"), null)
        var doubled: Int? by prop(null)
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
            scope.onReplaceUpToRecord.bind { CounterKeys(app).apply { tab = it }.flipReplacing(RECORD) }
            scope.onReadFiles.bind { chosen ->
                val calls = chosen.map { it to app.clientFile(it, 8) }
                reads.start { calls.map { (file, call) -> shown(file, call, "=") }.joinToString(",") }
            }
            scope.onReadHead.bind { file ->
                val call = app.clientFileHead(file, 2)
                reads.start { shown(file, call, "^") }
            }
            scope.onOfferDownload.bind { scope.download = Download.of("hello.txt", "text/plain", "hello".encodeToByteArray()) }
            scope.onSaveNote.bind { scope.saved = scope.note }
            scope.onInput(scope::amount) { amount ->
                scope.amount = amount?.coerceAtMost(100)
                scope.doubled = scope.amount?.let { it * 2 }
            }
        }

        /** The files read, as `files` shows them. */
        private val reads = delivery<String> { scope.files = it }

        /** `<name><mark><content>`, or `<name>:<reason>` when the file could not be read. */
        private suspend fun shown(file: ChosenFile, call: suspend () -> ByteArray, mark: String): String = try {
            file.name + mark + call().decodeToString()
        } catch (e: ClientFileException) {
            "${file.name}:${e.reason}"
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

    /** A place no event goes to: it is only there to be under, or beside, the place a history replace names. */
    private class LeafPresenter(app: ConformanceApplication) :
        AbstractCubePresenter<ConformanceApplication, EmptyScope>(app, EmptyScope())

    override val remote = hosting.attach(this, id, content = counter.scope)

    init {
        useHost(remote.clientHost())
    }

    override fun release() = hosting.release(this) { super.release() }
}

/**
 * A binary frame of a file's piece: four bytes (big-endian) with the length of the header, the header and the piece
 * (`"base64"`, none when absent).
 */
internal fun frameOf(binary: JsonObject): ByteBuffer {
    val header = binary["header"].toString().toByteArray(StandardCharsets.UTF_8)
    val piece = binary["base64"]?.let { Base64.getDecoder().decode(it.asString) } ?: ByteArray(0)
    return ByteBuffer.allocate(4 + header.size + piece.size).putInt(header.size).put(header).put(piece).flip()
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
        val registry = ConformanceApplication.hosting().registry()
        val dispatcher = RemoteDispatcher(registry)
        val appId = TEST_SECURITY.newSessionId()
        val route = RemoteAppSecurity.routeOf(appId)!!
        val connection = TestConnection()
        dispatcher.connected(route, connection)
        val matcher = FixtureMatcher()
        try {
            fixture["steps"].asJsonArray.forEachIndexed { index, element ->
                val step = element.asJsonObject
                val sentBefore = connection.sent.size
                val closesBefore = connection.closes.size
                var fetched: JsonObject? = null
                when {
                    step.has("send") ->
                        dispatcher.received(
                            route, connection, withClientKey(matcher.substitute(step["send"]), appId).toString(),
                        )
                    step.has("sendBinary") ->
                        dispatcher.receivedBinary(
                            route, connection, frameOf(matcher.substitute(step["sendBinary"]).asJsonObject),
                        )
                    step.has("fetch") -> fetched = fetch(registry.get(appId), matcher.substitute(step["fetch"]).asString)
                }
                var answers = connection.sent.drop(sentBefore)
                try {
                    when {
                        step.has("expect") -> {
                            if (answers.size != 1) fail("expected one answer, got ${answers.size}: $answers")
                            matcher.match(step["expect"], JsonParser.parseString(answers.single()))
                        }
                        step.has("expectNothing") -> if (answers.isNotEmpty()) fail("expected no answer, got $answers")
                    }
                    if (step.has("expectPushed")) {
                        // a message the host sends on its own (a load answered): its flush, which the registry's loop
                        // runs on a host, is run here until it comes
                        val deadline = System.currentTimeMillis() + 5000
                        while (answers.isEmpty() && System.currentTimeMillis() < deadline) {
                            registry.get(appId)?.remote?.flushDirtyViews()
                            answers = connection.sent.drop(sentBefore)
                            if (answers.isEmpty()) Thread.sleep(10)
                        }
                        if (answers.size != 1) fail("expected one message pushed, got ${answers.size}: $answers")
                        matcher.match(step["expectPushed"], JsonParser.parseString(answers.single()))
                    }
                    if (step.has("expectFetched")) matcher.match(step["expectFetched"], fetched!!)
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

    /**
     * Fetches a download's address (`download/<n>?exp=…&sig=…`) as the host's route does: `{"status": 200, "type",
     * "base64"}`, or `{"status": 404}` for one the session does not serve.
     */
    private fun fetch(app: RemoteApplication?, url: String): JsonObject {
        val out = JsonObject()
        val id = url.substring("download/".length, url.indexOf('?'))
        val query = url.substringAfter('?').split('&').associate { it.substringBefore('=') to it.substringAfter('=') }
        val download = app?.remote?.findDownload(id, query["exp"] ?: "", query["sig"] ?: "")
        if (app == null || download == null) {
            out.addProperty("status", 404)
            return out
        }
        out.addProperty("status", 200)
        out.addProperty("type", download.type)
        out.addProperty("base64", Base64.getEncoder().encodeToString(app.remote.downloadContent(download)))
        app.remote.downloadFetched(download)
        return out
    }

    /**
     * `"$clientKey"`: a new P-256 public key, as a client makes one for its handshake; `"$appId"`: the session id the
     * socket proves its session with.
     */
    private fun withClientKey(message: JsonElement, appId: String): JsonElement {
        val obj = message.asJsonObject
        if (obj["appId"]?.takeIf { it.isJsonPrimitive }?.asString == "\$appId") obj.addProperty("appId", appId)
        if (obj["clientKey"]?.asString == "\$clientKey") obj.addProperty("clientKey", newClientKey())
        return obj
    }
}
