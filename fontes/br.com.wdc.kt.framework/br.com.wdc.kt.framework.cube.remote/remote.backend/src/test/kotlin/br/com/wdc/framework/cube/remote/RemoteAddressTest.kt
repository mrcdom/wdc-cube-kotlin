package br.com.wdc.framework.cube.remote

import br.com.wdc.framework.cube.EmptyScope
import br.com.wdc.framework.commons.log.Log
import br.com.wdc.framework.commons.serialization.JsonInputFactory
import br.com.wdc.framework.commons.serialization.JsonOutputFactory
import br.com.wdc.framework.commons.serialization.installCommon
import br.com.wdc.framework.cube.AbstractCubePresenter
import br.com.wdc.framework.cube.CubeApplication
import br.com.wdc.framework.cube.CubeIntent
import br.com.wdc.framework.cube.CubeTreePlace
import br.com.wdc.framework.cube.Scope
import com.google.gson.JsonParser
import kotlinx.coroutines.runBlocking
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The browser view's keep-alive (its event 2): a request, answered like any other. */
private const val KEEP_ALIVE = "${RemoteBrowserPresenter.BROWSER_VSID}:2"

/** A remote application with two places, each showing the book its address names. */
internal class LibraryApplication(id: String) : CubeApplication(listOf(ROOT, SHELF, BOOK)), RemoteApplication {

    class PageScope : Scope() {
        companion object {
            const val CLASS_ID = "ad0123456789"
        }

        var showing: String? by prop(null)

        /** Derived from [showing], once per paint cycle. */
        var title: String? by prop(null)
    }

    private class PlacePresenter(app: LibraryApplication, private val name: String) :
        AbstractCubePresenter<LibraryApplication, EmptyScope>(app, EmptyScope()) {

        private var book: Long? = null

        override suspend fun applyParameters(intent: CubeIntent, initialization: Boolean, deepest: Boolean): Boolean {
            book = intent.getParameterAsLong("bk-id")
            app.applied++
            app.page.showing = if (book == null) name else "$name $book"
            return true
        }

        override fun publishParameters(intent: CubeIntent) {
            intent.setParameter(
                name = "bk-id",
                value = book,
            )
        }

        override fun commitComputedState() {
            app.page.title = app.page.showing?.uppercase()
        }
    }

    /** The root: it shows nothing, and hands every navigation on. */
    private class Root(app: LibraryApplication) : AbstractCubePresenter<LibraryApplication, EmptyScope>(app, EmptyScope())

    companion object {
        val ROOT = CubeTreePlace.root("library") { app: LibraryApplication -> Root(app) }
        val SHELF = ROOT.child("shelf") { app: LibraryApplication ->
            PlacePresenter(
                app = app,
                name = "shelf",
            )
        }
        val BOOK = ROOT.child("book") { app: LibraryApplication ->
            PlacePresenter(
                app = app,
                name = "book",
            )
        }

        const val PAGE = "ad0123456789:1"
    }

    val page = PageScope()

    /** How many times a place took an address. */
    var applied = 0

    override val remote = RemoteApplicationSupport(
        id = id,
        app = this,
        content = page,
        security = TEST_SECURITY,
    )

    override fun alertUnexpectedError(logger: Log, message: String, e: Throwable) {
        remote.browser.alertUnexpectedError(logger, message, e)
    }

    override fun updateHistory() = remote.updateHistory()

    override fun release() {
        remote.release()
        super.release()
    }
}

/** The address a remote client shows: signed by the host, and followed back only with that signature. */
class RemoteAddressTest {

    init {
        JsonOutputFactory.installCommon()
        JsonInputFactory.installCommon()
    }

    private val registry = RemoteApplicationRegistry(TEST_SECURITY, ::LibraryApplication)
    private val sent = ArrayList<String>()
    private val app = registry.getOrCreate("address-test", emptyMap()) as LibraryApplication
    private var requests = 0

    init {
        app.remote.wsSession = object : WebSocketConnection {
            override fun close(code: Int, reason: String) {}
            override fun sendText(text: String) {
                sent += text
            }
        }
        app.remote.sendResponse(
            mapOf(
                "requestId" to 0.0,
                "protocol" to RemoteProtocol.VERSION,
                "clientKey" to newClientKey(),
            ),
        )
    }

    @AfterTest
    fun release() = app.release()

    private fun newClientKey(): String {
        val pair = java.security.KeyPairGenerator.getInstance("EC")
            .apply { initialize(java.security.spec.ECGenParameterSpec("secp256r1")) }.generateKeyPair()
        return java.util.Base64.getEncoder().encodeToString(pair.public.encoded)
    }

    /** A message that is always answered (a keep-alive), with [more] in it. */
    private fun send(more: Map<String, Any?> = emptyMap()) {
        requests++
        app.remote.sendResponse(mapOf("requestId" to requests.toDouble(), "event" to listOf(KEEP_ALIVE)) + more)
    }

    /** The browser went back or forward to [address]: -2 on the browser's view. */
    private fun historyChangedTo(address: String) {
        val browser = RemoteBrowserPresenter.BROWSER_VSID
        send(mapOf("event" to listOf("$browser:-2"), browser to mapOf("p.path" to address)))
    }

    private fun goTo(address: String) {
        runBlocking { app.flip(address) }
    }

    private fun lastAnswer() = JsonParser.parseString(sent.last()).asJsonObject

    private fun addressOfTheLastAnswer(): String = lastAnswer()["uri"].asString

    @Test
    fun anAddressTheHostSigned_isFollowed_whenTheBrowserGoesBackToIt() {
        goTo("book?bk-id=7")
        send()
        val bookAddress = addressOfTheLastAnswer()
        assertTrue(bookAddress.startsWith("book?bk-id=7&sign="), bookAddress)
        goTo("shelf")
        send()
        assertEquals("shelf", app.page.showing)
        assertTrue(addressOfTheLastAnswer().startsWith("shelf?sign="), addressOfTheLastAnswer())

        historyChangedTo(bookAddress)

        assertEquals("book 7", app.page.showing)
        assertEquals(bookAddress, addressOfTheLastAnswer())
    }

    @Test
    fun theMessageTheSessionIsMadeFrom_goesWhereItsAddressSays_once_thoughItCarriesThePagesStart() {
        val browser = RemoteBrowserPresenter.BROWSER_VSID
        val shelf = "shelf?sign=" + TEST_SECURITY.signAddress("shelf")

        send(mapOf("event" to listOf("$browser:-1"), browser to mapOf("p.path" to shelf)))

        assertEquals("shelf", app.page.showing)
        assertEquals(1, app.applied, "the start event of that message would navigate again")
        assertTrue(addressOfTheLastAnswer().startsWith("shelf?sign="), addressOfTheLastAnswer())
    }

    @Test
    fun anAddressTheHostDidNotSign_isNotFollowed_andTheClientGetsBackTheOneItIsAt() {
        goTo("book?bk-id=7")
        send()
        val bookAddress = addressOfTheLastAnswer()
        val signature = bookAddress.substringAfter("sign=")

        // made up, with none, with another book under this address's signature, and another place under it
        for (forged in listOf("shelf?sign=forged", "shelf", "book?bk-id=8&sign=$signature", "shelf?sign=$signature")) {
            historyChangedTo(forged)

            assertEquals("book 7", app.page.showing, forged)
            assertEquals(bookAddress, addressOfTheLastAnswer(), forged)
        }
    }

    @Test
    fun theDerivedFields_areComputedBeforeTheScopesGoOut() {
        goTo("book?bk-id=7")
        send()

        val page = lastAnswer()["scopes"].asJsonArray.map { it.asJsonObject }
            .first { it["#"].asString == LibraryApplication.PAGE }
        assertEquals("book 7", page["showing"].asString)
        assertEquals("BOOK 7", page["title"].asString, "of this very paint cycle")
    }

    @Test
    fun aViewChangedByADerivedField_goesOutOnce_notAgainInTheNextAnswer() {
        goTo("book?bk-id=7")
        send()
        val withThePage = lastAnswer()["scopes"].asJsonArray.any { it.asJsonObject["#"].asString == LibraryApplication.PAGE }
        assertEquals(true, withThePage)

        // nothing changed since: the page must not come again (the derived field marked it dirty while it was
        // already taken for the answer before, and it stayed marked)
        send()
        val again = lastAnswer()["scopes"]?.asJsonArray?.any { it.asJsonObject["#"].asString == LibraryApplication.PAGE } ?: false
        assertEquals(false, again)
    }
}
